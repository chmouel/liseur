package com.chmouel.liseur.sync

import com.chmouel.liseur.data.remote.BookSyncMode
import com.chmouel.liseur.data.remote.PositionSync
import com.chmouel.liseur.data.remote.PreviewOutcome
import com.chmouel.liseur.data.remote.ResolveOutcome
import com.chmouel.liseur.data.remote.SyncFailure
import com.chmouel.liseur.data.remote.SyncIdentity
import com.chmouel.liseur.data.remote.SyncOutcome
import com.chmouel.liseur.data.remote.SyncPreview
import com.chmouel.liseur.data.remote.SyncSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ordering rules that decide whether a request may be answered by
 * work already in progress.
 *
 * These matter because getting them wrong is invisible: the wrong answer
 * still reads as "synced", just without having synced anything the
 * reader asked about. That is the exact bug pull-to-refresh once had.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PositionSyncCoordinatorTest {
    @Test
    fun `reports each sync outcome without letting reporting failures break sync`() = runTest {
        val sync = FakeSync()
        val observed = mutableListOf<SyncOutcome>()
        val coordinator = PositionSyncCoordinator(sync, onOutcome = {
            observed += it
            throw IllegalStateException("reporting unavailable")
        })
        assertEquals(SyncOutcome.Success, coordinator.request(SyncScope.Full))
        sync.outcome = SyncOutcome.Partial(SyncFailure.Offline)
        assertEquals(sync.outcome, coordinator.request(SyncScope.Book("book")))
        assertEquals(listOf(SyncOutcome.Success, sync.outcome), observed)
    }

    @Test
    fun `stats refresh failure does not strand sync callers or prevent subsequent sync`() = runTest {
        val sync = FakeSync()
        val coordinator = PositionSyncCoordinator(sync, onSynced = {
            throw IllegalStateException("Widget scheduling failed")
        })
        withTimeout(1_000) {
            assertEquals(SyncOutcome.Success, coordinator.request(SyncScope.Full))
            sync.outcome = SyncOutcome.Incomplete
            assertEquals(SyncOutcome.Incomplete, coordinator.request(SyncScope.Book("book")))
        }
    }

    @Test
    fun `successful sync notifies the stats refresh but failed sync does not`() = runTest {
        val sync = FakeSync()
        var refreshes = 0
        val coordinator = PositionSyncCoordinator(sync, onSynced = { refreshes++ })
        assertEquals(SyncOutcome.Success, coordinator.request(SyncScope.Full))
        assertEquals(1, refreshes)
        sync.outcome = SyncOutcome.Failure(SyncFailure.Forbidden)
        coordinator.request(SyncScope.Book("book"))
        assertEquals(1, refreshes)
    }
    private val liveIdentity = com.chmouel.liseur.data.remote.LiveIdentity(
        "account", "http://localhost", com.chmouel.liseur.data.remote.ServerKind.LISEUR_SYNC,
        "cipher", "device",
    )

    @Test
    fun `later events stay owed and failed topics retry without another event`() = runTest {
        val coordinator = PositionSyncCoordinator(FakeSync())
        val position = com.chmouel.liseur.data.remote.LiveTopic.POSITIONS
        val annotations = com.chmouel.liseur.data.remote.LiveTopic.ANNOTATIONS
        coordinator.liveAccount(liveIdentity)
        coordinator.invalidate(liveIdentity, setOf(position, annotations))
        val gate = CompletableDeferred<Unit>()
        val first = async {
            coordinator.refreshLive(liveIdentity) { _, topics ->
                assertEquals(setOf(position, annotations), topics)
                gate.await()
                com.chmouel.liseur.data.remote.LiveRefresh(setOf(position))
            }
        }
        runCurrent()
        coordinator.invalidate(liveIdentity, setOf(position))
        gate.complete(Unit)
        first.await()
        assertTrue(coordinator.hasLiveWork(liveIdentity))
        coordinator.refreshLive(liveIdentity) { _, topics ->
            assertEquals(setOf(position, annotations), topics)
            com.chmouel.liseur.data.remote.LiveRefresh(topics)
        }
        assertTrue(!coordinator.hasLiveWork(liveIdentity))
    }

    @Test
    fun `refresh waits for ordinary sync and never invokes syncAll itself`() = runTest {
        val sync = FakeSync().apply { gate = CompletableDeferred() }
        val coordinator = PositionSyncCoordinator(sync)
        val ordinary = async { coordinator.request(SyncScope.Book("book")) }
        runCurrent()
        coordinator.liveAccount(liveIdentity)
        coordinator.invalidate(liveIdentity, setOf(com.chmouel.liseur.data.remote.LiveTopic.INSIGHTS))
        var refreshed = false
        val live = async {
            coordinator.refreshLive(liveIdentity) { _, topics ->
                refreshed = true
                com.chmouel.liseur.data.remote.LiveRefresh(topics)
            }
        }
        runCurrent()
        assertTrue(!refreshed)
        sync.gate!!.complete(Unit)
        ordinary.await()
        live.await()
        assertTrue(refreshed)
        assertEquals(listOf(SyncScope.Book("book")), sync.started)
    }

    @Test
    fun `an old account run cannot pay a new account or return book work`() = runTest {
        val coordinator = PositionSyncCoordinator(FakeSync())
        val topic = com.chmouel.liseur.data.remote.LiveTopic.POSITIONS
        coordinator.liveAccount(liveIdentity)
        coordinator.invalidate(liveIdentity, setOf(topic))
        val gate = CompletableDeferred<Unit>()
        val run = async {
            coordinator.refreshLive(liveIdentity) { _, topics ->
                gate.await()
                com.chmouel.liseur.data.remote.LiveRefresh(topics, mapOf("old-book" to BookSyncMode.PROGRESS))
            }
        }
        runCurrent()
        coordinator.liveAccount(null)
        coordinator.liveAccount(liveIdentity)
        coordinator.invalidate(liveIdentity, setOf(topic))
        gate.complete(Unit)
        assertTrue(run.await().owedBooks.isEmpty())
        assertTrue(coordinator.hasLiveWork(liveIdentity))
    }

    /**
     * A sync that does nothing until it is told to, so a test can hold a
     * run open and make a second request arrive in the middle of it.
     */
    @Test
    fun `a run with more to do asks to be carried on, whoever asked for it`() = runTest {
        // Connecting an account from Settings has as much right to
        // finish itself as pulling to refresh does, and neither of them
        // is the worker. So the carrying on lives here rather than in
        // any one caller.
        val sync = FakeSync()
        sync.outcome = SyncOutcome.Incomplete
        var carried = 0
        val coordinator = PositionSyncCoordinator(sync, carryOn = { carried++ })

        assertEquals(SyncOutcome.Incomplete, coordinator.request(SyncScope.Full))
        advanceUntilIdle()

        assertEquals(1, carried)
    }

    @Test
    fun `a run that is done does not ask to be carried on`() = runTest {
        val sync = FakeSync()
        var carried = 0
        val coordinator = PositionSyncCoordinator(sync, carryOn = { carried++ })

        coordinator.request(SyncScope.Full)
        advanceUntilIdle()

        assertEquals(0, carried)
    }

    @Test
    fun `unresolved report continues independently and forwards the follow up flag`() = runTest {
        val sync = FakeSync()
        val result = SyncOutcome.Partial(
            com.chmouel.liseur.data.remote.SyncFailure.PositionUnresolved, continuation = true,
        )
        sync.outcome = result
        var carried = 0
        val coordinator = PositionSyncCoordinator(sync, carryOn = { carried++ })
        assertEquals(result, coordinator.request(SyncScope.Full))
        advanceUntilIdle()
        assertEquals(1, carried)
        sync.outcome = result.copy(continuation = false)
        assertEquals(sync.outcome, coordinator.request(SyncScope.Full, carryingOn = true))
        advanceUntilIdle()
        assertEquals(1, carried)
        assertEquals(listOf(false, true), sync.continuations)
    }

    @Test
    fun `carrying on gives up rather than running for ever`() = runTest {
        // The run only asks when it got somewhere and still owes work,
        // so it should stop by itself. If it ever does not, this is
        // what stops a sync every fifteen seconds for as long as the
        // phone is on.
        val sync = FakeSync()
        sync.outcome = SyncOutcome.Incomplete
        var carried = 0
        val coordinator = PositionSyncCoordinator(sync, carryOn = { carried++ })

        repeat(200) {
            coordinator.request(
                SyncScope.Full,
                requestedAt = System.currentTimeMillis() + it,
                carryingOn = true,
            )
            advanceUntilIdle()
        }

        assertTrue(carried in 1..50)
    }

    @Test
    fun `somebody asking for a sync themselves starts the count over`() = runTest {
        // The cap is a guard against a run that keeps asking for itself.
        // A reader pulling to refresh long after such a chain gave up is
        // not spending somebody else's budget.
        val sync = FakeSync()
        sync.outcome = SyncOutcome.Incomplete
        var carried = 0
        val coordinator = PositionSyncCoordinator(sync, carryOn = { carried++ })
        repeat(200) {
            coordinator.request(
                SyncScope.Full,
                requestedAt = System.currentTimeMillis() + it,
                carryingOn = true,
            )
            advanceUntilIdle()
        }
        val spent = carried

        coordinator.request(SyncScope.Full, requestedAt = System.currentTimeMillis() + 1_000)
        advanceUntilIdle()

        assertEquals(spent + 1, carried)
    }

    @Test
    fun `a run that finishes clears the way for the next connection to catch up`() = runTest {
        val sync = FakeSync()
        var carried = 0
        val coordinator = PositionSyncCoordinator(sync, carryOn = { carried++ })
        sync.outcome = SyncOutcome.Incomplete
        repeat(200) {
            coordinator.request(
                SyncScope.Full,
                requestedAt = System.currentTimeMillis() + it,
                carryingOn = true,
            )
            advanceUntilIdle()
        }
        val spent = carried

        // Somebody connects a second account later on. The tally that
        // stopped the last one must not be what stops this one.
        sync.outcome = SyncOutcome.Success
        coordinator.request(SyncScope.Full, requestedAt = System.currentTimeMillis() + 1_000)
        advanceUntilIdle()
        sync.outcome = SyncOutcome.Incomplete
        coordinator.request(SyncScope.Full, requestedAt = System.currentTimeMillis() + 2_000)
        advanceUntilIdle()

        assertEquals(spent + 1, carried)
    }

    private class FakeSync : PositionSync {
        val started = mutableListOf<SyncScope>()
        var gate: CompletableDeferred<Unit>? = null
        var outcome: SyncOutcome = SyncOutcome.Success
        var thrown: Throwable? = null
        var syncable = true
        var automaticSyncSkipsBooks = false
        var capabilityGate: CompletableDeferred<Unit>? = null
        var preview: PreviewOutcome = PreviewOutcome.NotSynced
        var conflict: SyncPreview? = null
        val resolved = mutableListOf<Pair<String, Boolean>>()
        val conflictsAskedFor = mutableListOf<String?>()
        val peersResolved = mutableListOf<String?>()

        val snapshots = mutableListOf<SyncSnapshot?>()
        val continuations = mutableListOf<Boolean>()

        override suspend fun dialledAddress(): String? = null

        override suspend fun syncAll(snapshot: SyncSnapshot?): SyncOutcome {
            snapshots += snapshot
            return run(SyncScope.Full)
        }

        override suspend fun syncAll(snapshot: SyncSnapshot?, carryingOn: Boolean): SyncOutcome {
            continuations += carryingOn
            return syncAll(snapshot)
        }

        override suspend fun syncManually(snapshot: SyncSnapshot?): SyncOutcome =
            run(SyncScope.Manual)

        override suspend fun automaticSyncMaySkipBooks(): Boolean {
            capabilityGate?.await()
            return automaticSyncSkipsBooks
        }

        override suspend fun syncBook(bookUrl: String): SyncOutcome =
            run(SyncScope.Book(bookUrl))

        override suspend fun syncBook(bookUrl: String, mode: BookSyncMode): SyncOutcome =
            run(SyncScope.Book(bookUrl, mode))

        private suspend fun run(scope: SyncScope): SyncOutcome {
            started += scope
            gate?.await()
            thrown?.let { throw it }
            return outcome
        }

        override suspend fun canSync(bookUrl: String) = syncable

        override suspend fun refreshUnresolved() = Unit

        override suspend fun identity(): SyncIdentity? = null

        override suspend fun previewBook(bookUrl: String) = preview

        override suspend fun preservedConflict(bookUrl: String, peerId: String?): SyncPreview? {
            conflictsAskedFor += peerId
            return conflict
        }

        override suspend fun takeRemotePosition(
            bookUrl: String,
            atRevision: Long,
            peerId: String?,
            expectedAccountKey: String?,
        ): ResolveOutcome {
            resolved += bookUrl to true
            peersResolved += peerId
            return ResolveOutcome.Done
        }

        override suspend fun keepLocalPosition(bookUrl: String, peerId: String?): ResolveOutcome {
            resolved += bookUrl to false
            peersResolved += peerId
            return ResolveOutcome.Done
        }
    }

    @Test
    fun `a request made after the running sync started gets its own run`() = runTest {
        // The bug this whole design exists for: a background sync that
        // began before the reader pulled to refresh cannot possibly have
        // seen what they just did, so answering with it would be a lie.
        val sync = FakeSync()
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        val coordinator = PositionSyncCoordinator(sync)

        val first = async { coordinator.request(SyncScope.Full, requestedAt = 0) }
        advanceUntilIdle()
        val second = async { coordinator.request(SyncScope.Full, requestedAt = Long.MAX_VALUE) }
        advanceUntilIdle()

        assertEquals(1, sync.started.size)
        sync.gate = null
        gate.complete(Unit)
        first.await()
        second.await()
        assertEquals(2, sync.started.size)
    }

    @Test
    fun `a request the running sync has already seen joins it`() = runTest {
        val sync = FakeSync()
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        val coordinator = PositionSyncCoordinator(sync)

        val first = async { coordinator.request(SyncScope.Full, requestedAt = 0) }
        advanceUntilIdle()
        val second = async { coordinator.request(SyncScope.Full, requestedAt = 0) }
        advanceUntilIdle()

        gate.complete(Unit)
        assertEquals(SyncOutcome.Success, first.await())
        assertEquals(SyncOutcome.Success, second.await())
        assertEquals(1, sync.started.size)
    }

    @Test
    fun `two identical requests waiting together share one run`() = runTest {
        val sync = FakeSync()
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        val coordinator = PositionSyncCoordinator(sync)

        // One run holds the turn; the two behind it are the same request
        // and must not do the same work twice in a row.
        val running = async { coordinator.request(SyncScope.Full, requestedAt = 0) }
        advanceUntilIdle()
        val a = async { coordinator.request(SyncScope.Book("b"), requestedAt = Long.MAX_VALUE) }
        val b = async { coordinator.request(SyncScope.Book("b"), requestedAt = Long.MAX_VALUE) }
        advanceUntilIdle()

        sync.gate = null
        gate.complete(Unit)
        running.await()
        a.await()
        b.await()

        assertEquals(listOf(SyncScope.Full, SyncScope.Book("b")), sync.started)
    }

    @Test
    fun `a caller that stops waiting does not stop the run it asked for`() = runTest {
        // Giving up on an answer is not revoking the question. Opening a
        // book bounds how long it waits here, and that bound only works
        // if walking away actually returns -- the run itself makes
        // blocking network calls that outlive any caller's patience, so
        // it belongs to nobody's deadline. And the run is still wanted:
        // whatever positions it reconciles are read from disk on the
        // next open regardless of who was listening when it finished.
        val sync = FakeSync()
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        val coordinator = PositionSyncCoordinator(sync)

        val running = async { coordinator.request(SyncScope.Full, requestedAt = 0) }
        advanceUntilIdle()
        val abandoned = async {
            coordinator.request(SyncScope.Book("book"), requestedAt = Long.MAX_VALUE)
        }
        advanceUntilIdle()
        abandoned.cancelAndJoin()

        sync.gate = null
        gate.complete(Unit)
        running.await()
        advanceUntilIdle()

        // The abandoned request's run still happened, exactly once.
        assertEquals(listOf(SyncScope.Full, SyncScope.Book("book")), sync.started)

        // And nothing was left stranded: a fresh request is answered
        // with a fresh run, not parked behind a ghost.
        assertEquals(
            SyncOutcome.Success,
            coordinator.request(SyncScope.Book("book"), requestedAt = Long.MAX_VALUE),
        )
        assertEquals(3, sync.started.size)
    }

    @Test
    fun `a full request will not settle for a book run`() = runTest {
        val sync = FakeSync()
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        val coordinator = PositionSyncCoordinator(sync)

        val book = async { coordinator.request(SyncScope.Book("b"), requestedAt = 0) }
        advanceUntilIdle()
        val full = async { coordinator.request(SyncScope.Full, requestedAt = 0) }
        advanceUntilIdle()

        assertEquals(1, sync.started.size)
        sync.gate = null
        gate.complete(Unit)
        book.await()
        full.await()
        assertEquals(listOf(SyncScope.Book("b"), SyncScope.Full), sync.started)
    }

    @Test
    fun `a book request settles for a full run that has seen it`() = runTest {
        val sync = FakeSync()
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        val coordinator = PositionSyncCoordinator(sync)

        val full = async { coordinator.request(SyncScope.Full, requestedAt = 0) }
        advanceUntilIdle()
        val book = async { coordinator.request(SyncScope.Book("b"), requestedAt = 0) }
        advanceUntilIdle()

        gate.complete(Unit)
        full.await()
        book.await()
        assertEquals(listOf<SyncScope>(SyncScope.Full), sync.started)
    }

    @Test
    fun `a book request waits for its own lookup after an automatic run`() = runTest {
        val sync = FakeSync()
        sync.automaticSyncSkipsBooks = true
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        val coordinator = PositionSyncCoordinator(sync)

        val full = async { coordinator.request(SyncScope.Full, requestedAt = 0) }
        advanceUntilIdle()
        val book = async { coordinator.request(SyncScope.Book("b"), requestedAt = 0) }
        advanceUntilIdle()

        gate.complete(Unit)
        full.await()
        book.await()
        assertEquals(listOf(SyncScope.Full, SyncScope.Book("b")), sync.started)
    }

    @Test
    fun `a book lookup still runs if the reader times out during another run's capability check`() = runTest {
        val sync = FakeSync()
        sync.automaticSyncSkipsBooks = true
        val capabilityGate = CompletableDeferred<Unit>()
        sync.capabilityGate = capabilityGate
        val coordinator = PositionSyncCoordinator(sync)
        val book = SyncScope.Book("b")

        val full = async { coordinator.request(SyncScope.Full, requestedAt = 0) }
        advanceUntilIdle()

        assertNull(withTimeoutOrNull(2_500) { coordinator.request(book, requestedAt = 0) })
        assertTrue(sync.started.isEmpty())

        capabilityGate.complete(Unit)
        full.await()
        advanceUntilIdle()
        assertEquals(listOf(SyncScope.Full, book), sync.started)
    }

    @Test
    fun `a background send can join a queued fresh lookup for the same book`() = runTest {
        val sync = FakeSync()
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        val coordinator = PositionSyncCoordinator(sync)
        val earlier = SyncScope.Book("a")
        val fresh = SyncScope.Book("b")

        val running = async { coordinator.request(earlier, requestedAt = 0) }
        advanceUntilIdle()
        val waiting = async { coordinator.request(fresh, requestedAt = 0) }
        advanceUntilIdle()
        val background = async { coordinator.request(fresh.copy(mode = BookSyncMode.AUTOMATIC), requestedAt = 0) }
        advanceUntilIdle()

        gate.complete(Unit)
        running.await()
        waiting.await()
        background.await()
        assertEquals(listOf(earlier, fresh), sync.started)
    }

    @Test
    fun `a fresh book request upgrades a queued background send`() = runTest {
        val sync = FakeSync()
        sync.automaticSyncSkipsBooks = true
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        val coordinator = PositionSyncCoordinator(sync)
        val earlier = SyncScope.Book("a")
        val fresh = SyncScope.Book("b")

        val running = async { coordinator.request(earlier, requestedAt = 0) }
        advanceUntilIdle()
        val background = async { coordinator.request(fresh.copy(mode = BookSyncMode.AUTOMATIC), requestedAt = 0) }
        advanceUntilIdle()
        val waiting = async { coordinator.request(fresh, requestedAt = 0) }
        advanceUntilIdle()

        gate.complete(Unit)
        assertEquals(SyncOutcome.Success, running.await())
        assertEquals(SyncOutcome.Success, background.await())
        assertEquals(SyncOutcome.Success, waiting.await())
        assertEquals(listOf(earlier, fresh), sync.started)
    }

    @Test
    fun `an edit waits for a book sync when only progress is in flight`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val sync = FakeSync().apply { this.gate = gate }
        val coordinator = PositionSyncCoordinator(sync)
        val progress = SyncScope.Book("b", BookSyncMode.PROGRESS)
        val edit = SyncScope.Book("b", BookSyncMode.AUTOMATIC)

        val running = async { coordinator.request(progress, requestedAt = 0) }
        advanceUntilIdle()
        val waiting = async { coordinator.request(edit, requestedAt = 0) }
        advanceUntilIdle()

        gate.complete(Unit)
        running.await()
        waiting.await()
        assertEquals(listOf(progress, edit), sync.started)
    }

    @Test
    fun `a fresh book request cannot join a cacheable lookup for the same book`() = runTest {
        val sync = FakeSync()
        sync.automaticSyncSkipsBooks = true
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        val coordinator = PositionSyncCoordinator(sync)
        val background = SyncScope.Book("b", mode = BookSyncMode.AUTOMATIC)
        val fresh = SyncScope.Book("b")

        val running = async { coordinator.request(background, requestedAt = 0) }
        advanceUntilIdle()
        val waiting = async { coordinator.request(fresh, requestedAt = 0) }
        advanceUntilIdle()

        gate.complete(Unit)
        running.await()
        waiting.await()
        assertEquals(listOf(background, fresh), sync.started)
    }

    @Test
    fun `a manual request waits for a fresh lookup after an automatic run`() = runTest {
        val sync = FakeSync()
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        val coordinator = PositionSyncCoordinator(sync)

        val full = async { coordinator.request(SyncScope.Full, requestedAt = 0) }
        advanceUntilIdle()
        val manual = async { coordinator.request(SyncScope.Manual, requestedAt = 0) }
        advanceUntilIdle()

        gate.complete(Unit)
        full.await()
        manual.await()
        assertEquals(listOf(SyncScope.Full, SyncScope.Manual), sync.started)
    }

    @Test
    fun `a different book does not settle for another book's run`() = runTest {
        val sync = FakeSync()
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        val coordinator = PositionSyncCoordinator(sync)

        val one = async { coordinator.request(SyncScope.Book("one"), requestedAt = 0) }
        advanceUntilIdle()
        val two = async { coordinator.request(SyncScope.Book("two"), requestedAt = 0) }
        advanceUntilIdle()

        sync.gate = null
        gate.complete(Unit)
        one.await()
        two.await()
        assertEquals(listOf(SyncScope.Book("one"), SyncScope.Book("two")), sync.started)
    }

    @Test
    fun `a failed run does not leave the coordinator stuck`() = runTest {
        // A run that throws must clear itself away, or every later
        // request waits on a turn that will never be given up.
        val sync = FakeSync()
        sync.thrown = IllegalStateException("boom")
        val coordinator = PositionSyncCoordinator(sync)

        val failed = runCatching { coordinator.request(SyncScope.Full, requestedAt = 0) }
        assertTrue(failed.exceptionOrNull() is IllegalStateException)

        sync.thrown = null
        assertEquals(SyncOutcome.Success, coordinator.request(SyncScope.Full, requestedAt = 0))
    }

    @Test
    fun `a joined request sees the failure too`() = runTest {
        val sync = FakeSync()
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        sync.thrown = IllegalStateException("boom")
        val outcomes = mutableListOf<SyncOutcome?>()
        val coordinator = PositionSyncCoordinator(sync, onRun = { { outcome -> outcomes += outcome } })

        val first = async { runCatching { coordinator.request(SyncScope.Full, requestedAt = 0) } }
        advanceUntilIdle()
        val joined = async { runCatching { coordinator.request(SyncScope.Full, requestedAt = 0) } }
        advanceUntilIdle()

        gate.complete(Unit)
        assertTrue(first.await().isFailure)
        assertTrue(joined.await().isFailure)
        assertEquals(1, sync.started.size)
        assertEquals(listOf(null), outcomes)
        sync.thrown = null
        sync.gate = null
        assertEquals(SyncOutcome.Success, coordinator.request(SyncScope.Full, requestedAt = 0))
        assertEquals(listOf(null, SyncOutcome.Success), outcomes)
    }

    @Test
    fun `the outcome of a run is handed to everyone joining it`() = runTest {
        val sync = FakeSync()
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        val partial = SyncOutcome.Partial(SyncFailure.Offline)
        sync.outcome = partial
        val coordinator = PositionSyncCoordinator(sync)

        val first = async { coordinator.request(SyncScope.Full, requestedAt = 0) }
        advanceUntilIdle()
        val joined = async { coordinator.request(SyncScope.Full, requestedAt = 0) }
        advanceUntilIdle()

        gate.complete(Unit)
        assertSame(partial, first.await())
        assertSame(partial, joined.await())
    }

    @Test
    fun `reading a preserved conflict waits for a run in progress`() = runTest {
        // Reading a position out from under a run that is halfway
        // through writing one would show the reader a torn answer.
        val sync = FakeSync()
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        val coordinator = PositionSyncCoordinator(sync)

        val running = async { coordinator.request(SyncScope.Full, requestedAt = 0) }
        advanceUntilIdle()
        val asked = async { coordinator.preservedConflict("b") }
        runCurrent()
        assertTrue(asked.isActive)

        gate.complete(Unit)
        running.await()
        assertNull(asked.await())
    }

    @Test
    fun `a caller that gave up on a run does not queue behind it`() = runTest {
        // A run against a server it cannot reach holds its turn for as
        // long as the sockets take to give up, and a book on a loading
        // screen must not be held there with it. Answering "nothing to
        // settle" is safe: the disagreement stays preserved and is put
        // to the reader on the next open, which is what preserving it
        // was for.
        val sync = FakeSync()
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        sync.conflict = SyncPreview(local = 0.2, remote = 0.8, remoteAt = null)
        val coordinator = PositionSyncCoordinator(sync)

        val running = async { coordinator.request(SyncScope.Full, requestedAt = 0) }
        advanceUntilIdle()

        assertNull(coordinator.preservedConflict("b", abandonedRun = true))

        gate.complete(Unit)
        running.await()
    }

    @Test
    fun `a caller that gave up still reads the conflict when no run holds the turn`() = runTest {
        // Having given up on a run is not a reason to skip the answer.
        // Only a turn that is actually held is, and once the run is done
        // there is nothing to wait for.
        val sync = FakeSync()
        val conflict = SyncPreview(local = 0.2, remote = 0.8, remoteAt = null)
        sync.conflict = conflict
        val coordinator = PositionSyncCoordinator(sync)

        assertSame(conflict, coordinator.preservedConflict("b", abandonedRun = true))
    }

    @Test
    fun `previewing waits for a run in progress`() = runTest {
        val sync = FakeSync()
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        val coordinator = PositionSyncCoordinator(sync)

        val running = async { coordinator.request(SyncScope.Full, requestedAt = 0) }
        advanceUntilIdle()
        val asked = async { coordinator.preview("b") }
        advanceUntilIdle()
        assertTrue(asked.isActive)

        gate.complete(Unit)
        running.await()
        assertEquals(PreviewOutcome.NotSynced, asked.await())
    }

    @Test
    fun `resolving sends the choice that was made`() = runTest {
        val sync = FakeSync()
        val coordinator = PositionSyncCoordinator(sync)

        coordinator.resolve("b", takeRemote = true, atRevision = 3)
        coordinator.resolve("b", takeRemote = false, atRevision = 3)

        assertEquals(listOf("b" to true, "b" to false), sync.resolved)
    }

    /** The server's answer as a dialog would have shown it. */
    private fun shown() = SyncPreview(
        local = 0.2,
        remote = 0.8,
        remoteAt = 1_000,
        peerId = "catalog",
        accountKey = "https://books.example|alice",
        remoteStatus = "reading",
        remoteLocatorJson = """{"href":"/ch3.xhtml"}""",
    )

    @Test
    fun `a choice about the answer still on disk goes through`() = runTest {
        val sync = FakeSync()
        sync.conflict = shown()
        val coordinator = PositionSyncCoordinator(sync)

        val outcome = coordinator.resolve(
            "b",
            takeRemote = true,
            atRevision = 3,
            expecting = shown().fingerprint(),
            peerId = "catalog",
        )

        assertEquals(ResolveOutcome.Done, outcome)
        assertEquals(listOf("b" to true), sync.resolved)
    }

    @Test
    fun `a server position that moved while the question was up is superseded`() = runTest {
        val sync = FakeSync()
        // A background run landed a newer position from the server. The
        // local revision guard says nothing about that: nothing here
        // changed.
        sync.conflict = shown().copy(remote = 0.9)
        val coordinator = PositionSyncCoordinator(sync)

        val outcome = coordinator.resolve(
            "b",
            takeRemote = true,
            atRevision = 3,
            expecting = shown().fingerprint(),
        )

        assertEquals(ResolveOutcome.Superseded, outcome)
        assertTrue(sync.resolved.isEmpty())
    }

    @Test
    fun `a different anchor at the same percentage is superseded`() = runTest {
        val sync = FakeSync()
        // Same percentage, same timestamp, same everything a progression
        // can see — and a different place in the book.
        sync.conflict = shown().copy(remoteLocatorJson = """{"href":"/ch9.xhtml"}""")
        val coordinator = PositionSyncCoordinator(sync)

        val outcome = coordinator.resolve(
            "b",
            takeRemote = true,
            atRevision = 3,
            expecting = shown().fingerprint(),
        )

        assertEquals(ResolveOutcome.Superseded, outcome)
    }

    @Test
    fun `a status that moved on its own is superseded`() = runTest {
        val sync = FakeSync()
        sync.conflict = shown().copy(remoteStatus = "finished")
        val coordinator = PositionSyncCoordinator(sync)

        val outcome = coordinator.resolve(
            "b",
            takeRemote = true,
            atRevision = 3,
            expecting = shown().fingerprint(),
        )

        assertEquals(ResolveOutcome.Superseded, outcome)
    }

    @Test
    fun `a newer server timestamp on the same page is superseded`() = runTest {
        val sync = FakeSync()
        sync.conflict = shown().copy(remoteAt = 2_000)
        val coordinator = PositionSyncCoordinator(sync)

        val outcome = coordinator.resolve(
            "b",
            takeRemote = true,
            atRevision = 3,
            expecting = shown().fingerprint(),
        )

        assertEquals(ResolveOutcome.Superseded, outcome)
    }

    @Test
    fun `an account switched while the question was up is superseded`() = runTest {
        val sync = FakeSync()
        sync.conflict = shown().copy(accountKey = "https://books.example|bob")
        val coordinator = PositionSyncCoordinator(sync)

        val outcome = coordinator.resolve(
            "b",
            takeRemote = true,
            atRevision = 3,
            expecting = shown().fingerprint(),
        )

        // Bob's page is not Alice's page, however alike the numbers look.
        assertEquals(ResolveOutcome.Superseded, outcome)
    }

    @Test
    fun `another peer answering is superseded`() = runTest {
        val sync = FakeSync()
        sync.conflict = shown().copy(peerId = "kosync")
        val coordinator = PositionSyncCoordinator(sync)

        val outcome = coordinator.resolve(
            "b",
            takeRemote = true,
            atRevision = 3,
            expecting = shown().fingerprint(),
        )

        assertEquals(ResolveOutcome.Superseded, outcome)
    }

    @Test
    fun `a disagreement settled while the question was up is superseded`() = runTest {
        val sync = FakeSync()
        sync.conflict = null
        val coordinator = PositionSyncCoordinator(sync)

        val outcome = coordinator.resolve(
            "b",
            takeRemote = false,
            atRevision = 3,
            expecting = shown().fingerprint(),
        )

        assertEquals(ResolveOutcome.Superseded, outcome)
        assertTrue(sync.resolved.isEmpty())
    }

    @Test
    fun `the peer a question was about is the one asked and acted on`() = runTest {
        val sync = FakeSync()
        sync.conflict = shown()
        val coordinator = PositionSyncCoordinator(sync)

        coordinator.resolve(
            "b",
            takeRemote = false,
            atRevision = 3,
            expecting = shown().fingerprint(),
            peerId = "catalog",
        )

        assertEquals(listOf("catalog"), sync.conflictsAskedFor)
        assertEquals(listOf("catalog"), sync.peersResolved)
    }

    @Test
    fun `an unguarded resolve reads no conflict at all`() = runTest {
        // The automatic paths decide and act inside one turn, so there is
        // nothing to revalidate and no extra read to pay for.
        val sync = FakeSync()
        sync.conflict = shown()
        val coordinator = PositionSyncCoordinator(sync)

        coordinator.resolve("b", takeRemote = true, atRevision = 3)

        assertTrue(sync.conflictsAskedFor.isEmpty())
    }

    @Test
    fun `asking whether a book can sync does not take the turn`() = runTest {
        // Opening a book asks this while a sync may well be running, and
        // waiting on the network to answer it would stall the reader.
        val sync = FakeSync()
        val gate = CompletableDeferred<Unit>()
        sync.gate = gate
        val coordinator = PositionSyncCoordinator(sync)

        val running = async { coordinator.request(SyncScope.Full, requestedAt = 0) }
        advanceUntilIdle()

        assertTrue(coordinator.canSync("b"))

        gate.complete(Unit)
        running.await()
    }
}
