package com.chmouel.liseur.data.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.bookorbit.BookOrbitLocalPositionWriter
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.db.ReadingProgress
import com.chmouel.liseur.data.remote.SyncOutcome
import com.chmouel.liseur.domain.FinishedOverride
import com.chmouel.liseur.domain.LibraryFilterOption
import com.chmouel.liseur.domain.NarrativeCoverage
import com.chmouel.liseur.domain.ReadingStatus
import com.chmouel.liseur.domain.ReadingStatusChoice
import com.chmouel.liseur.domain.shelfStateFor
import com.chmouel.liseur.readaloud.ListeningCheckpoints
import com.chmouel.liseur.reader.OpenBookHandle
import com.chmouel.liseur.reader.progress.BookPositions
import com.chmouel.liseur.sync.LatestPositionSync
import com.chmouel.liseur.sync.PositionUpdate
import com.chmouel.liseur.sync.ReadingPositionPublisher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.LocalizedString
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Manifest
import org.readium.r2.shared.publication.Metadata
import org.readium.r2.shared.publication.Publication
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class FinishedStateTest {
    private lateinit var db: LiseurDatabase
    private val finished = mutableListOf<String>()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LiseurDatabase::class.java).build()
    }

    @After fun close() = db.close()

    private fun state() = FinishedState(db.bookDao(), db.readingProgressDao(), onFinished = { finished += it })

    @Test
    fun `series finish actions use the reporter captured before any volume is written`() = runTest {
        val second = "$BOOK-2"
        for (url in listOf(BOOK, second)) {
            db.bookDao().upsert(Book(url = url, title = "Book", author = null, coverPath = null, source = null, addedAt = 0, lastOpenedAt = null))
        }
        var reporting = false
        var reports = 0
        val state = FinishedState(db.bookDao(), db.readingProgressDao(), beginFinish = {
            val enabledAtStart = reporting
            val report: () -> Unit = { if (enabledAtStart) reports++ }
            report
        })
        val finish = state.finishReporter()
        val choice = state.finishReporter()
        state.setFinished(BOOK, true, finish)
        state.setReadingChoice(BOOK, ReadingStatusChoice.FINISHED, choice)
        reporting = true
        state.setFinished(second, true, finish)
        state.setReadingChoice(second, ReadingStatusChoice.FINISHED, choice)
        assertEquals(0, reports)
        state.setFinished(second, true, state.finishReporter())
        assertEquals(1, reports)
    }

    @Test
    fun `automatic completion leaves explicit and pending choices alone`() = runTest {
        db.bookDao().upsert(
            Book(url = BOOK, title = "Book", author = null, coverPath = null, source = null, addedAt = 0, lastOpenedAt = null),
        )
        val progress = db.readingProgressDao()
        val state = FinishedState(
            db.bookDao(), progress,
            hasPendingStatus = { db.syncPeerStateDao().hasPendingStatusForBook(it) },
            onFinished = { finished += it },
        )
        for (choice in listOf(FinishedOverride.WANT_TO_READ, FinishedOverride.READING,
            FinishedOverride.PAUSED, FinishedOverride.DID_NOT_FINISH)) {
            val row = progress.get(BOOK)
            assertTrue(state.adoptRemoteStatus(BOOK, row?.statusRevision ?: 0, "peer", choice, ReadingStatus.READING))
            state.recordFinished(BOOK)
            assertEquals(choice, progress.get(BOOK)!!.override)
            assertNull(db.bookDao().getByUrl(BOOK)!!.finishedAt)
        }
        val row = progress.get(BOOK)!!
        assertTrue(state.adoptRemoteStatus(BOOK, row.statusRevision, "peer", FinishedOverride.NONE, ReadingStatus.READING))
        db.syncPeerStateDao().persistPendingStatus(BOOK, "peer", "future_choice", 1L, 1L)
        state.recordFinished(BOOK)
        assertEquals(FinishedOverride.NONE, progress.get(BOOK)!!.override)
        assertEquals(emptyList<String>(), finished)
    }

    @Test
    fun `statuses written here are reported, and a partner's is not`() = runTest {
        db.bookDao().upsert(
            Book(url = BOOK, title = "Book", author = null, coverPath = null, source = null, addedAt = 0, lastOpenedAt = null),
        )
        val chosen = mutableListOf<String>()
        val progress = db.readingProgressDao()
        val state = FinishedState(db.bookDao(), progress, onStatusChosen = { chosen += it })

        state.setReadingChoice(BOOK, ReadingStatusChoice.PAUSED)
        state.setFinished(BOOK, false)
        val row = progress.get(BOOK)!!
        assertTrue(state.adoptRemoteStatus(BOOK, row.statusRevision, "peer", FinishedOverride.DID_NOT_FINISH, ReadingStatus.READING))
        assertEquals(listOf(BOOK, BOOK), chosen)

        assertTrue(state.adoptRemoteStatus(BOOK, progress.get(BOOK)!!.statusRevision, "peer", FinishedOverride.NONE, ReadingStatus.READING))
        state.recordFinished(BOOK)
        assertEquals(listOf(BOOK, BOOK, BOOK), chosen)
    }

    @Test
    fun `choosing automatic records a withdrawal even when already automatic`() = runTest {
        db.bookDao().upsert(
            Book(url = BOOK, title = "Book", author = null, coverPath = null, source = null, addedAt = 0, lastOpenedAt = null),
        )
        val progress = db.readingProgressDao()
        progress.upsert(ReadingProgress(BOOK, "{}", null, updatedAt = 20))
        db.syncPeerStateDao().persistPendingStatus(BOOK, "peer", "future_choice", 1, 1)

        state().setReadingChoice(BOOK, ReadingStatusChoice.AUTOMATIC)

        val row = progress.get(BOOK)!!
        assertEquals(FinishedOverride.NONE, row.override)
        assertEquals(1L, row.statusRevision)
        assertEquals("future_choice", db.syncPeerStateDao().get(BOOK, "peer")!!.pendingStatusChoice)
    }

    @Test
    fun `leaving current reads and starting again can keep the exact saved passage`() = runTest {
        db.bookDao().upsert(
            Book(url = BOOK, title = "Book", author = null, coverPath = null, source = null, addedAt = 0, lastOpenedAt = null),
        )
        val progress = db.readingProgressDao()
        val state = state()
        progress.recordLocal(BOOK, """{"href":"a.xhtml"}""", 0.4, null, null, null, null, "Reading", 20)
        val before = progress.get(BOOK)!!

        state.setReadingChoice(BOOK, ReadingStatusChoice.UNREAD, resetPosition = false)
        val removed = progress.get(BOOK)!!
        assertEquals(FinishedOverride.UNREAD, removed.override)
        assertEquals(before.positionRevision, removed.positionRevision)
        assertNull(removed.unreadResetRevision)
        assertEquals(before.locatorJson, removed.locatorJson)
        assertEquals(before.totalProgression, removed.totalProgression)

        state.setReadingChoice(BOOK, ReadingStatusChoice.READING, resetPosition = false)
        val resumed = progress.get(BOOK)!!
        assertEquals(FinishedOverride.READING, resumed.override)
        assertEquals(before.locatorJson, resumed.locatorJson)
        assertEquals(before.totalProgression, resumed.totalProgression)
        assertEquals(before.positionRevision, resumed.positionRevision)
    }

    @Test
    fun `changing a choice leaves the place and unread reset debt intact`() = runTest {
        db.bookDao().upsert(
            Book(url = BOOK, title = "Book", author = null, coverPath = null, source = null, addedAt = 0, lastOpenedAt = null),
        )
        val progress = db.readingProgressDao()
        val state = state()
        state.setFinished(BOOK, false)
        val reset = progress.get(BOOK)!!.unreadResetRevision
        progress.recordLocal(BOOK, "{\"href\":\"a.xhtml\"}", 0.99, null, null, null, null, "Reading", 20, peakCoverage = "partial")
        val before = progress.get(BOOK)!!
        state.setReadingChoice(BOOK, ReadingStatusChoice.PAUSED)
        val paused = progress.get(BOOK)!!
        assertEquals(FinishedOverride.PAUSED, paused.override)
        assertEquals(before.locatorJson, paused.locatorJson)
        assertEquals(before.totalProgression, paused.totalProgression)
        assertEquals(reset, paused.unreadResetRevision)
        state.setReadingChoice(BOOK, ReadingStatusChoice.AUTOMATIC)
        val automatic = progress.get(BOOK)!!
        assertEquals(FinishedOverride.NONE, automatic.override)
        assertEquals("Reading", automatic.status)
        assertEquals(reset, automatic.unreadResetRevision)
        assertNull(db.bookDao().getByUrl(BOOK)!!.finishedAt)
    }

    @Test
    fun `an unread reset survives reading on and is dropped by marking finished`() =
        runTest {
            db.bookDao().upsert(
                Book(url = BOOK, title = "Book", author = null, coverPath = null, source = null, addedAt = 0, lastOpenedAt = null),
            )
            val progress = db.readingProgressDao()
            progress.recordLocal(BOOK, """{"href":"a.xhtml"}""", 0.8, null, null, null, null, "Reading", 10)
            state().setFinished(BOOK, false)
            val reset = progress.get(BOOK)!!
            assertEquals(reset.localRevision, reset.unreadResetRevision)

            progress.recordLocal(
                BOOK, """{"href":"a.xhtml"}""", 0.1, null, null, null, null, "Reading", 20,
                resumesReading = true,
            )
            val readOn = progress.get(BOOK)!!
            assertEquals(FinishedOverride.NONE, readOn.override)
            assertTrue(readOn.hasPendingUnreadReset())

            state().setFinished(BOOK, true)
            assertNull(progress.get(BOOK)!!.unreadResetRevision)
        }

    @Test
    fun `a delivered unread reset stops being owed even when a page turn raced the push`() =
        runTest {
            db.bookDao().upsert(
                Book(url = BOOK, title = "Book", author = null, coverPath = null, source = null, addedAt = 0, lastOpenedAt = null),
            )
            val progress = db.readingProgressDao()
            state().setFinished(BOOK, false)
            val sent = progress.get(BOOK)!!.localRevision
            progress.recordLocal(
                BOOK, """{"href":"a.xhtml"}""", 0.1, null, null, null, null, "Reading", 20,
                resumesReading = true,
            )

            progress.ackPush(BOOK, sent, 0.0, ReadingStatus.READY_TO_READ.wireName, "account", 30)

            val row = progress.get(BOOK)!!
            assertTrue(row.isDirty)
            assertFalse(row.hasPendingUnreadReset())
            // A per-peer partner that has not acknowledged it is still owed the reset.
            assertTrue(row.hasPendingUnreadReset(ackedRevision = 0))
        }

    @Test
    fun `only a book the reader finished is reported, not one put back or adopted`() =
        runTest {
            db.bookDao().upsert(
                Book(url = BOOK, title = "Book", author = null, coverPath = null, source = null, addedAt = 0, lastOpenedAt = null),
            )
            val state = state()

            state.setFinished(BOOK, false)
            val unread = db.readingProgressDao().get(BOOK)!!
            assertEquals(0.0, unread.totalProgression!!, 0.0)
            assertEquals("{}", unread.locatorJson)
            assertEquals(ReadingStatus.READY_TO_READ.wireName, unread.status)
            state.adoptRemoteStatus(
                BOOK,
                expectedStatusRevision = db.readingProgressDao().get(BOOK)!!.statusRevision,
                account = "",
                override = FinishedOverride.FINISHED,
                status = ReadingStatus.FINISHED,
            )
            assertEquals(emptyList<String>(), finished)

            state.setFinished(BOOK, true)
            assertEquals(listOf(BOOK), finished)
        }

    @Test
    fun `marking unread resets the current place but preserves reading history and sync baseline`() =
        runTest {
            for (progression in listOf(0.42, 1.0)) {
                db.bookDao().upsert(
                    Book(
                        url = BOOK,
                        title = "Book",
                        author = null,
                        coverPath = null,
                        source = null,
                        addedAt = 0,
                        lastOpenedAt = null,
                        finishedAt = 5,
                    ),
                )
                db.readingProgressDao().recordLocal(
                    bookUrl = BOOK,
                    locatorJson = """{"href":"chapter.xhtml"}""",
                    progression = progression,
                    readingSecondsPerPosition = null,
                    readingPaceSamples = null,
                    readingPaceElapsedMs = null,
                    readingPaceEvidence = null,
                    status = ReadingStatus.forProgression(progression).wireName,
                    updatedAt = 10L,
                )
                val recorded = db.readingProgressDao().get(BOOK)!!
                val before =
                    recorded.copy(
                        agreedProgression = progression,
                        agreedStatus = ReadingStatus.forProgression(progression).wireName,
                        ackedRevision = recorded.localRevision,
                    )
                db.readingProgressDao().upsert(before)
                val state = state()

                state.setFinished(BOOK, false)

                val projected =
                    db
                        .readingProgressDao()
                        .observeProgressions()
                        .first()
                        .single()
                assertEquals(BOOK, projected.bookUrl)
                assertEquals(0.0, projected.totalProgression!!, 0.0)
                assertEquals(FinishedOverride.UNREAD, projected.override)
                val after = db.readingProgressDao().get(BOOK)!!
                assertEquals("{}", after.locatorJson)
                assertEquals(ReadingStatus.READY_TO_READ.wireName, after.status)
                assertEquals(before.positionRevision + 1, after.positionRevision)
                assertEquals(before.statusRevision + 1, after.statusRevision)
                assertEquals(before.localRevision + 1, after.localRevision)
                assertEquals(before.ackedRevision, after.ackedRevision)
                assertEquals(before.agreedProgression, after.agreedProgression)
                assertEquals(before.agreedStatus, after.agreedStatus)
                assertEquals(before.readAt, after.readAt)
                assertEquals(before.peakProgression, after.peakProgression)
                assertEquals(before.peakLocator, after.peakLocator)
                assertEquals(before.peakRevision, after.peakRevision)
                assertTrue(after.isDirty)
                assertNull(db.bookDao().getByUrl(BOOK)?.finishedAt)
            }
        }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `unread waits for earlier queued saves retries and completion but permits later reading`() =
        runTest {
            db.bookDao().upsert(
                Book(url = BOOK, title = "Book", author = null, coverPath = null,
                    source = null, addedAt = 0, lastOpenedAt = null),
            )
            val release = CompletableDeferred<Unit>()
            lateinit var publisher: ReadingPositionPublisher
            val state =
                FinishedState(
                    db.bookDao(),
                    db.readingProgressDao(),
                    inWriteOrder = { publisher.inOrder(it) },
                )
            var attempts = 0
            publisher =
                ReadingPositionPublisher(
                    scope = backgroundScope,
                    overrideFor = { db.readingProgressDao().get(it)?.override ?: FinishedOverride.NONE },
                    persist = { update, status ->
                        if (attempts++ == 0) {
                            release.await()
                            error("temporary write failure")
                        }
                        BookOrbitLocalPositionWriter(db).save(update, status)
                    },
                    refreshFinished = state::refreshFromProgress,
                    markFinished = { state.recordFinished(it) },
                    latestSync = LatestPositionSync(backgroundScope, { SyncOutcome.Success }, {}, { _, _ -> }),
                    scheduleClose = {},
                    onError = { _, _ -> },
                )
            val update = PositionUpdate(
                BOOK, """{"href":"old.xhtml"}""", 0.42, null, null, null, null, 10,
                resumesReading = true,
            )
            assertTrue(publisher.publish(update))
            assertTrue(publisher.completeBook(BOOK))
            runCurrent()

            val marked = async { state.setFinished(BOOK, false) }
            runCurrent()
            assertTrue(marked.isActive)
            release.complete(Unit)
            marked.await()

            val reset = db.readingProgressDao().get(BOOK)!!
            assertEquals("{}", reset.locatorJson)
            assertEquals(0.0, reset.totalProgression!!, 0.0)
            assertEquals(FinishedOverride.UNREAD, reset.override)
            assertTrue(publisher.publish(update.copy(resumesReading = false)))
            assertTrue(publisher.flush(BOOK))
            assertEquals(FinishedOverride.UNREAD, db.readingProgressDao().get(BOOK)!!.override)
            assertEquals(reset.statusRevision, db.readingProgressDao().get(BOOK)!!.statusRevision)
            assertTrue(publisher.publish(update.copy(locatorJson = """{"href":"new.xhtml"}""", progression = 0.1)))
            assertTrue(publisher.flush(BOOK))
            val resumed = db.readingProgressDao().get(BOOK)!!
            assertEquals(0.1, resumed.totalProgression!!, 0.0)
            assertEquals(FinishedOverride.NONE, resumed.override)
            assertEquals(reset.statusRevision + 1, resumed.statusRevision)
            assertEquals(ReadingStatus.READING.wireName, resumed.status)
            assertEquals(
                LibraryFilterOption.IN_PROGRESS,
                shelfStateFor(db.bookDao().getByUrl(BOOK)!!, resumed.totalProgression, resumed.override),
            )
            assertTrue(publisher.publish(update.copy(progression = 0.2)))
            assertTrue(publisher.flush(BOOK))
            assertEquals(resumed.statusRevision, db.readingProgressDao().get(BOOK)!!.statusRevision)

            state.setFinished(BOOK, true)
            assertTrue(publisher.publish(update.copy(progression = 0.99)))
            assertTrue(publisher.flush(BOOK))
            val finished = db.readingProgressDao().get(BOOK)!!
            assertEquals(FinishedOverride.FINISHED, finished.override)
            assertEquals(ReadingStatus.FINISHED.wireName, finished.status)
        }

    @Test
    fun `marking read keeps the current passage`() =
        runTest {
            val before =
                ReadingProgress(
                    BOOK,
                    """{"href":"chapter.xhtml"}""",
                    0.42,
                    updatedAt = 10,
                    positionRevision = 3,
                )
            db.readingProgressDao().upsert(before)

            state().setFinished(BOOK, true)

            val after = db.readingProgressDao().get(BOOK)!!
            assertEquals(before.locatorJson, after.locatorJson)
            assertEquals(before.totalProgression, after.totalProgression)
            assertEquals(before.positionRevision, after.positionRevision)
            assertEquals(ReadingStatus.FINISHED.wireName, after.status)
        }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `reaching the last page reports the finish once`() =
        runTest {
            db.bookDao().upsert(
                Book(url = BOOK, title = "Book", author = null, coverPath = null,
                    source = null, addedAt = 0, lastOpenedAt = null),
            )
            val reported = mutableListOf<String>()
            lateinit var publisher: ReadingPositionPublisher
            val state =
                FinishedState(
                    db.bookDao(),
                    db.readingProgressDao(),
                    onFinished = { reported += it },
                    inWriteOrder = { publisher.inOrder(it) },
                )
            publisher = publisherFor(backgroundScope, state) { update, status ->
                BookOrbitLocalPositionWriter(db).save(update, status)
            }

            assertTrue(publisher.publish(PositionUpdate(BOOK, """{"href":"end.xhtml"}""", 0.99, null, null, null, null, 10)))
            assertTrue(publisher.completeBook(BOOK))
            assertTrue(publisher.flush(BOOK))
            assertEquals(listOf(BOOK), reported)
            assertEquals(FinishedOverride.FINISHED, db.readingProgressDao().get(BOOK)!!.override)

            // The same visit again is not a second finish.
            assertTrue(publisher.completeBook(BOOK))
            assertTrue(publisher.flush(BOOK))
            assertEquals(listOf(BOOK), reported)
        }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `a page turn accepted after the unread tap lands after the reset`() =
        runTest {
            db.bookDao().upsert(
                Book(url = BOOK, title = "Book", author = null, coverPath = null,
                    source = null, addedAt = 0, lastOpenedAt = null),
            )
            val release = CompletableDeferred<Unit>()
            lateinit var publisher: ReadingPositionPublisher
            val state =
                FinishedState(
                    db.bookDao(),
                    db.readingProgressDao(),
                    inWriteOrder = { publisher.inOrder(it) },
                )
            var held = false
            publisher = publisherFor(backgroundScope, state) { update, status ->
                if (!held) {
                    held = true
                    release.await()
                }
                BookOrbitLocalPositionWriter(db).save(update, status)
            }

            // A page turn is still being written when the reader taps unread.
            assertTrue(publisher.publish(PositionUpdate(BOOK, """{"href":"a.xhtml"}""", 0.42, null, null, null, null, 10)))
            runCurrent()
            // The reset queues behind it, and the reading after the tap behind the reset.
            val marked = async { state.setFinished(BOOK, false) }
            runCurrent()
            assertTrue(marked.isActive)
            assertTrue(
                publisher.publish(
                    PositionUpdate(BOOK, """{"href":"b.xhtml"}""", 0.5, null, null, null, null, 20, resumesReading = true),
                ),
            )
            release.complete(Unit)
            marked.await()
            assertTrue(publisher.flush(BOOK))

            val after = db.readingProgressDao().get(BOOK)!!
            assertEquals(0.5, after.totalProgression!!, 0.0)
            assertEquals(FinishedOverride.NONE, after.override)
            assertEquals(ReadingStatus.READING.wireName, after.status)
        }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `a queued status write that fails leaves the publisher running`() =
        runTest {
            var attempts = 0
            lateinit var publisher: ReadingPositionPublisher
            val state =
                FinishedState(
                    db.bookDao(),
                    db.readingProgressDao(),
                    inTransaction = { work ->
                        if (attempts++ == 0) error("disk full")
                        work()
                    },
                    inWriteOrder = { publisher.inOrder(it) },
                )
            publisher = publisherFor(backgroundScope, state) { update, status ->
                BookOrbitLocalPositionWriter(db).save(update, status)
            }

            val refused = runCatching { state.setFinished(BOOK, false) }
            assertNotNull(refused.exceptionOrNull())

            assertTrue(publisher.publish(PositionUpdate(BOOK, """{"href":"a.xhtml"}""", 0.42, null, null, null, null, 10)))
            assertTrue(publisher.flush(BOOK))
            assertEquals(0.42, db.readingProgressDao().get(BOOK)!!.totalProgression!!, 0.0)

            state.setFinished(BOOK, false)
            assertEquals(FinishedOverride.UNREAD, db.readingProgressDao().get(BOOK)!!.override)
        }

    @Test
    fun `a book finished on another device is dated by that reading, not by the sync`() =
        runTest {
            db.bookDao().upsert(
                Book(url = BOOK, title = "Book", author = null, coverPath = null, source = null, addedAt = 0, lastOpenedAt = null),
            )
            val state = FinishedState(db.bookDao(), db.readingProgressDao(), now = { 5_000 })

            db.readingProgressDao().applyPeerPull(
                bookUrl = BOOK,
                expectedRevision = 0,
                progression = 1.0,
                status = ReadingStatus.FINISHED.wireName,
                now = 5_000,
                remoteUpdatedAt = 1_000,
            )
            state.refreshFromProgress(BOOK)

            assertEquals(1_000L, db.bookDao().getByUrl(BOOK)!!.finishedAt)
        }

    @Test
    fun `a partner's finish date is kept, but never one from the future`() =
        runTest {
            for ((sent, kept) in listOf(1_000L to 1_000L, 9_000L to 5_000L, null to 5_000L)) {
                db.bookDao().upsert(
                    Book(url = BOOK, title = "Book", author = null, coverPath = null, source = null, addedAt = 0, lastOpenedAt = null),
                )
                val state = FinishedState(db.bookDao(), db.readingProgressDao(), now = { 5_000 })
                state.setFinished(BOOK, false)

                assertTrue(
                    state.adoptRemoteStatus(
                        BOOK,
                        expectedStatusRevision = db.readingProgressDao().get(BOOK)!!.statusRevision,
                        account = "",
                        override = FinishedOverride.FINISHED,
                        status = ReadingStatus.FINISHED,
                        finishedAt = sent,
                    ),
                )

                assertEquals(kept, db.bookDao().getByUrl(BOOK)!!.finishedAt)
            }
        }

    @Test
    fun `a book read to the end counts as finished`() = runTest {
        db.bookDao().upsert(
            Book(url = BOOK, title = "Book", author = null, coverPath = null, source = null, addedAt = 0, lastOpenedAt = null),
        )
        val progress = db.readingProgressDao()
        progress.recordLocal(BOOK, """{"href":"a.xhtml"}""", 1.0, null, null, null, null, "Reading", 10)

        state().refreshFromProgress(BOOK)

        assertTrue(db.bookDao().getByUrl(BOOK)!!.finished)
    }

    @Test
    fun `a book past the threshold counts as finished`() = runTest {
        db.bookDao().upsert(
            Book(url = BOOK, title = "Book", author = null, coverPath = null, source = null, addedAt = 0, lastOpenedAt = null),
        )
        db.readingProgressDao()
            .recordLocal(BOOK, """{"href":"a.xhtml"}""", 0.98, null, null, null, null, "Reading", 10)

        state().refreshFromProgress(BOOK)

        assertTrue(db.bookDao().getByUrl(BOOK)!!.finished)
    }

    /**
     * A recording that covers part of the narrative ends well before the
     * book does, so its last minute is not the last page.
     */
    @Test
    fun `a partial recording at the end of its range does not finish the book`() = runTest {
        db.bookDao().upsert(
            Book(url = BOOK, title = "Book", author = null, coverPath = null, source = null, addedAt = 0, lastOpenedAt = null),
        )
        val progress = db.readingProgressDao()
        progress.recordLocal(BOOK, """{"href":"a.xhtml"}""", 0.998, null, null, null, null, "Reading", 10)
        progress.upsert(progress.get(BOOK)!!.copy(coverage = NarrativeCoverage.PARTIAL.wireName))

        state().refreshFromProgress(BOOK)

        assertNull(db.bookDao().getByUrl(BOOK)!!.finishedAt)
    }

    @Test
    fun `a listening checkpoint withdraws an unread choice but leaves a finished one`() = runTest {
        db.bookDao().upsert(
            Book(
                url = BOOK, title = "Book", author = null, coverPath = null,
                source = null, addedAt = 0, lastOpenedAt = null,
            ),
        )
        val state = state()
        lateinit var publisher: ReadingPositionPublisher
        publisher = publisherFor(backgroundScope, state) { update, status ->
            BookOrbitLocalPositionWriter(db).save(update, status)
        }
        val checkpoints = ListeningCheckpoints(publisher, now = { 20 })
        val handle = listeningHandle()
        val heard = locator("one.xhtml", 0.2)

        state.setFinished(BOOK, false)
        val unread = db.readingProgressDao().get(BOOK)!!
        assertEquals(FinishedOverride.UNREAD, unread.override)
        assertTrue(checkpoints.save(handle, handle.claimForListening(), heard, spokenAt = 10, share = false))
        assertTrue(publisher.flush(BOOK))

        val afterUnread = db.readingProgressDao().get(BOOK)!!
        assertEquals(FinishedOverride.NONE, afterUnread.override)
        assertTrue(afterUnread.statusRevision > unread.statusRevision)

        state.setFinished(BOOK, true)
        val finished = db.readingProgressDao().get(BOOK)!!
        assertTrue(checkpoints.save(handle, handle.claimForListening(), heard, spokenAt = 30, share = false))
        assertTrue(publisher.flush(BOOK))

        val afterFinished = db.readingProgressDao().get(BOOK)!!
        assertEquals(FinishedOverride.FINISHED, afterFinished.override)
        assertEquals(finished.statusRevision, afterFinished.statusRevision)
    }

    private fun listeningHandle(): OpenBookHandle {
        val pages = listOf(
            listOf(locator("one.xhtml", 0.0, 1), locator("one.xhtml", 0.5, 2)),
            listOf(locator("two.xhtml", 0.0, 3), locator("two.xhtml", 0.75, 4)),
        )
        val positions = BookPositions(pages.flatten(), emptyList(), emptyMap(), pages)
        val publication =
            Publication(Manifest(metadata = Metadata(localizedTitle = LocalizedString("Book"))))
        return OpenBookHandle(BOOK, publication, positions) {}
    }

    private fun locator(href: String, progression: Double, position: Int? = null): Locator {
        val locations = JSONObject().put("progression", progression)
        position?.let { locations.put("position", it) }
        return requireNotNull(
            Locator.fromJSON(
                JSONObject()
                    .put("href", "https://example.com/$href")
                    .put("type", "application/xhtml+xml")
                    .put("locations", locations),
            ),
        )
    }

    private fun publisherFor(
        scope: CoroutineScope,
        state: FinishedState,
        persist: suspend (PositionUpdate, String?) -> Unit,
    ) = ReadingPositionPublisher(
        scope = scope,
        overrideFor = { db.readingProgressDao().get(it)?.override ?: FinishedOverride.NONE },
        persist = persist,
        refreshFinished = state::refreshFromProgress,
        markFinished = { state.recordFinished(it) },
        latestSync = LatestPositionSync(scope, { SyncOutcome.Success }, {}, { _, _ -> }),
        scheduleClose = {},
        onError = { _, _ -> },
    )

    private companion object {
        const val BOOK = "book"
    }
}
