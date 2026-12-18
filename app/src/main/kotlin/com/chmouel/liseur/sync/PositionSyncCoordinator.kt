package com.chmouel.liseur.sync

import com.chmouel.liseur.data.remote.BookSyncMode
import com.chmouel.liseur.data.remote.PositionSync
import com.chmouel.liseur.data.remote.LiveIdentity
import com.chmouel.liseur.data.remote.LiveRefresh
import com.chmouel.liseur.data.remote.LiveTopic
import com.chmouel.liseur.data.remote.PreviewOutcome
import com.chmouel.liseur.data.remote.ResolveOutcome
import com.chmouel.liseur.data.remote.SyncFingerprint
import com.chmouel.liseur.data.remote.SyncOutcome
import com.chmouel.liseur.data.remote.SyncPreview
import com.chmouel.liseur.data.remote.SyncSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How much of the library a request wants reconciled. */
sealed interface SyncScope {
    /** Everything. */
    data object Full : SyncScope
    data object Manual : SyncScope

    /** One book, for when someone is waiting on that book in particular. */
    data class Book(val bookUrl: String, val mode: BookSyncMode = BookSyncMode.LOOKUP) : SyncScope
}

/**
 * Runs one reading-position sync at a time, and lets callers wait for
 * the answer.
 *
 * The old arrangement took a lock and, when it was already held, told
 * the caller there was nothing to do. That was a lie with consequences:
 * pulling to refresh while a background sync happened to be running
 * reported success without having synced anything the reader could see.
 *
 * So no request is ever turned away. A request may **join** work already
 * running, but only if that work started *after* the request was made.
 * A run that began earlier cannot have seen what prompted the request,
 * and telling the caller it is done would be the same lie in a nicer
 * shape. Such a request waits its turn and gets its own run.
 *
 * `Full` never settles for a `Book` run, since it is asking about more.
 * Two identical requests waiting at the same time share one run, because
 * otherwise they would do the same work twice in a row.
 */
class PositionSyncCoordinator(
    private val sync: PositionSync,
    /**
     * Asks for another run, for a connection that got somewhere and
     * still has work it knows how to do.
     *
     * Here rather than at the call sites because a fresh connection is
     * synced from half a dozen of them — app start, pull to refresh,
     * connecting an account, Settings' sync now — and every one of them
     * would otherwise have to remember to carry on, which one of them
     * eventually would not.
     */
    private val carryOn: () -> Unit = {},
    private val onSynced: suspend () -> Unit = {},
    private val onStarted: () -> Unit = {},
    private val onOutcome: (SyncOutcome) -> Unit = {},
    private val onRun: () -> (SyncOutcome?) -> Unit = { {} },
) {

    /** Re-counts unsettled disagreements without starting a run. */
    suspend fun refreshUnresolved() = sync.refreshUnresolved()

    /** Who positions on this device belong to, or null if nobody. */
    suspend fun identity() = sync.identity()

    /** Held for the duration of a run, so only one happens at a time. */
    private val turn = Mutex()

    /**
     * How many runs in a row have asked to be carried on.
     *
     * A run only asks when it got somewhere and still owes work, so in
     * principle the chain stops itself. This is the backstop for the day
     * that reasoning is wrong somewhere: a mistake in the accounting
     * would otherwise be a sync every fifteen seconds for as long as the
     * phone is on, which is somebody's battery and somebody's data.
     * Reaching the cap leaves the rest to the next app start or refresh,
     * exactly as it was before any of this existed — and either of those
     * starts the count over, since the cap is a guard against a run that
     * keeps asking for itself, not a limit on how much a reader may sync.
     */
    private var carriedOn = 0

    /** Guards the bookkeeping below, and is never held across a sync. */
    private val state = Mutex()

    private var inFlight: Running? = null
    // A queued page turn can be upgraded to cover an edit or a fresh lookup.
    private val SyncScope.queueKey: SyncScope
        get() = if (this is SyncScope.Book) SyncScope.Book(bookUrl) else this

    private val queued = mutableMapOf<SyncScope, Queued>()
    private var liveIdentity: LiveIdentity? = null
    private var liveAccountGeneration = 0L
    private var liveGeneration = 0L
    private val pendingTopics = mutableMapOf<LiveTopic, Long>()

    suspend fun liveAccount(identity: LiveIdentity?) = state.withLock {
        if (liveIdentity != identity) {
            liveIdentity = identity
            liveAccountGeneration++
            liveGeneration++
            pendingTopics.clear()
        }
    }

    suspend fun invalidate(identity: LiveIdentity, topics: Set<LiveTopic>) = state.withLock {
        if (liveIdentity == identity) {
            val generation = ++liveGeneration
            topics.forEach { pendingTopics[it] = generation }
        }
    }

    suspend fun hasLiveWork(identity: LiveIdentity, excluding: Set<LiveTopic> = emptySet()): Boolean = state.withLock {
        liveIdentity == identity && pendingTopics.keys.any { it !in excluding }
    }

    /** A completion only pays the notifications captured before this turn. */
    suspend fun refreshLive(
        identity: LiveIdentity,
        excluding: Set<LiveTopic> = emptySet(),
        refresh: suspend (LiveIdentity, Set<LiveTopic>) -> LiveRefresh,
    ): LiveRefresh = turn.withLock {
        val (generation, captured) = state.withLock {
            liveAccountGeneration to if (liveIdentity != identity) {
                emptyMap()
            } else {
                pendingTopics.filterKeys { it !in excluding }
            }
        }
        if (captured.isEmpty()) return@withLock LiveRefresh()
        val result = refresh(identity, captured.keys)
        state.withLock {
            if (liveIdentity != identity || liveAccountGeneration != generation) {
                return@withLock LiveRefresh()
            }
            result.completed.forEach { topic ->
                if (pendingTopics[topic] == captured[topic]) pendingTopics.remove(topic)
            }
            result
        }
    }

    private companion object {
        const val MAX_CARRY_ONS = 25
    }

    private class Running(
        val scope: SyncScope,
        val startedAt: Long,
        val maySkipBooks: Boolean,
        val result: CompletableDeferred<SyncOutcome>,
    )

    private class Queued(
        val result: CompletableDeferred<SyncOutcome>,
        var mode: BookSyncMode = BookSyncMode.PROGRESS,
    )

    /**
     * Reconciles [scope] and waits for the outcome.
     *
     * [requestedAt] is when the thing that prompted this happened — a
     * pull-to-refresh gesture, a book being opened. It is what decides
     * whether a run already under way is allowed to answer.
     *
     * [snapshot] is a catalog walk to reuse rather than repeat. It rides
     * along with this request only: a request that joins a run already
     * going leaves its snapshot behind, since that run is doing its own
     * fetching and is already known to have started late enough to
     * answer honestly.
     *
     * [carryingOn] marks the follow-up a previous run asked for. Only
     * those count against the cap on consecutive carry-ons: anything
     * else is somebody asking for a sync, and the chain starts over.
     */
    suspend fun request(
        scope: SyncScope,
        requestedAt: Long = System.currentTimeMillis(),
        snapshot: SyncSnapshot? = null,
        carryingOn: Boolean = false,
    ): SyncOutcome {
        val (work, isLeader) = state.withLock {
            inFlight?.let {
                if (canSatisfy(it, scope, requestedAt)) return@withLock Queued(it.result) to false
            }
            val mode = (scope as? SyncScope.Book)?.mode ?: BookSyncMode.PROGRESS
            val key = scope.queueKey
            queued[key]?.let {
                it.mode = maxOf(it.mode, mode)
                return@withLock it to false
            }
            val fresh = Queued(CompletableDeferred(), mode)
            queued[key] = fresh
            fresh to true
        }
        if (isLeader) {
            // Deliberately not run inside the caller. Opening a book bounds
            // how long it will wait here, and a bound is only a bound if
            // giving up actually returns: the run makes blocking network
            // calls that ignore cancellation, so a caller running the work
            // itself stays inside them for the full connect timeout no
            // matter what deadline it set. Detaching leaves the caller with
            // nothing to do but await, which it can stop doing at once.
            //
            // The dispatcher is the caller's, so nothing about where the
            // work happens changes; only the job does, which is what keeps
            // the run alive after the caller has walked away.
            CoroutineScope(currentCoroutineContext() + Job()).launch {
                lead(scope, snapshot, work, carryingOn)
            }
        }
        return work.result.await()
    }

    /** Takes the turn, runs [scope], and hands the answer to everyone waiting. */
    private suspend fun lead(
        scope: SyncScope,
        snapshot: SyncSnapshot?,
        work: Queued,
        carryingOn: Boolean = false,
    ) {
        try {
            turn.withLock {
                val maySkipBooks = (scope == SyncScope.Full || scope is SyncScope.Book && scope.mode != BookSyncMode.LOOKUP) &&
                    try {
                        sync.automaticSyncMaySkipBooks()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        true
                    }
                val actualScope = state.withLock {
                    queued.remove(scope.queueKey)
                    val selected = if (scope is SyncScope.Book) scope.copy(mode = work.mode) else scope
                    inFlight = Running(
                        selected,
                        System.currentTimeMillis(),
                        maySkipBooks && (selected !is SyncScope.Book || selected.mode != BookSyncMode.LOOKUP),
                        work.result,
                    )
                    if (!carryingOn) carriedOn = 0
                    selected
                }
                runCatching { onStarted() }
                val report = runCatching { onRun() }.getOrDefault({})
                val outcome = try {
                    when (actualScope) {
                        SyncScope.Manual -> sync.syncManually(snapshot)
                        SyncScope.Full -> sync.syncAll(snapshot, carryingOn)
                        is SyncScope.Book -> sync.syncBook(actualScope.bookUrl, actualScope.mode)
                    }
                } catch (e: Throwable) {
                    if (e !is CancellationException) runCatching { report(null) }
                    clearInFlight(work.result)
                    work.result.completeExceptionally(e)
                    return@withLock
                }
                clearInFlight(work.result)
                runCatching { onOutcome(outcome) }
                runCatching { report(outcome) }
                if (outcome == SyncOutcome.Success || outcome == SyncOutcome.Incomplete) {
                    try {
                        onSynced()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Widget refresh is best-effort; sync has already succeeded.
                    }
                }
                work.result.complete(outcome)
                if (!outcome.continuation) {
                    carriedOn = 0
                } else if (carriedOn++ < MAX_CARRY_ONS) {
                    carryOn()
                }
            }
        } catch (e: CancellationException) {
            // Only reachable if the run itself is stopped, which now takes
            // the whole app going away. Do not leave the deferred in queued
            // for a run that will never happen.
            withContext(NonCancellable) {
                state.withLock {
                    if (queued[scope.queueKey] === work) queued.remove(scope.queueKey)
                }
            }
            work.result.cancel(e)
            throw e
        }
    }

    /** Whether this book has anywhere to sync to. */
    suspend fun canSync(bookUrl: String): Boolean = sync.canSync(bookUrl)

    /**
     * Asks about one book on purpose, without deciding anything.
     *
     * Takes the same turn an ordinary sync does, so it cannot read a
     * position out from under a run that is halfway through writing one.
     */
    suspend fun preview(bookUrl: String, forceLookup: Boolean = true): PreviewOutcome =
        turn.withLock { sync.previewBook(bookUrl, forceLookup) }

    suspend fun takeFurthest(bookUrl: String, preview: com.chmouel.liseur.data.remote.SyncPreview): ResolveOutcome =
        turn.withLock {
            val target = preview.furthest ?: return@withLock ResolveOutcome.Superseded
            sync.takeFurthestPosition(bookUrl, preview.localRevision ?: 0, target, preview.peerId)
        }

    suspend fun forgetFurthest(bookUrl: String, preview: com.chmouel.liseur.data.remote.SyncPreview): ResolveOutcome =
        turn.withLock {
            val target = preview.furthest ?: return@withLock ResolveOutcome.Superseded
            sync.forgetFurthestPosition(bookUrl, target, preview.furthestUptoSeq, preview.peerId)
        }

    /**
     * Acts on what someone chose after being shown both positions.
     *
     * [atRevision] is the position the choice was made about. Taking the
     * server's position is refused if a page has been turned since, since
     * that page turn is newer than the decision being acted on.
     *
     * [expecting] is the server's side as it was shown. A choice can sit
     * on screen for as long as somebody looks at it, and the turn is not
     * held for any of that: a background run can land a different answer
     * in between without touching the local row, leaving the revision
     * guard satisfied and applying a page nobody was ever shown. So the
     * preserved disagreement is read again here, under the turn, and
     * anything but the same answer from the same partner and the same
     * account is `Superseded` — the question stands, and it is worth
     * asking again with what the server says now.
     *
     * [peerId] is the partner the choice was about. Without it, every
     * partner holding a disagreement acts, which is what the automatic
     * paths want and never what a dialog does.
     */
    suspend fun resolve(
        bookUrl: String,
        takeRemote: Boolean,
        atRevision: Long,
        expecting: SyncFingerprint? = null,
        peerId: String? = null,
    ): ResolveOutcome = turn.withLock {
        if (expecting != null) {
            val now = sync.preservedConflict(bookUrl, peerId)?.fingerprint()
            if (now == null || !expecting.matches(now)) return@withLock ResolveOutcome.Superseded
        }
        if (takeRemote) {
            sync.takeRemotePosition(
                bookUrl,
                atRevision,
                peerId,
                expectedAccountKey = expecting?.accountKey,
            )
        } else {
            sync.keepLocalPosition(bookUrl, peerId)
        }
    }

    /**
     * The disagreement an ordinary sync preserved rather than resolved,
     * if there is one. Reads what is already on disk and asks the server
     * nothing.
     *
     * Ordinarily it waits for a run in flight, so it cannot read a
     * position out from under one halfway through writing it.
     *
     * [abandonedRun] is for the one caller that has already stopped
     * waiting for that run: opening a book bounds its own sync and
     * carries on without it. Waiting on the turn afterwards would undo
     * that bound entirely — blocking network calls are not interrupted
     * by giving up on them, so a run against a server whose packets go
     * nowhere keeps the turn for as long as the sockets take to expire,
     * and the book stays on its loading screen for all of it. Told the
     * run was abandoned, this takes the turn if it is free and otherwise
     * answers "nothing to settle" at once.
     *
     * That answer is safe: the disagreement stays preserved on disk and
     * is put to the reader on the next open, which is what preserving it
     * was for. It is deliberately not a timeout — a run that is merely
     * slow but working is still worth waiting for, and only its own
     * caller knows whether it gave up on one.
     */
    suspend fun preservedConflict(
        bookUrl: String,
        abandonedRun: Boolean = false,
    ): SyncPreview? {
        if (!abandonedRun) return turn.withLock {
            sync.preservedConflict(bookUrl)?.takeUnless { it.localUnreadResetPending }
        }
        if (!turn.tryLock()) return null
        return try {
            sync.preservedConflict(bookUrl)?.takeUnless { it.localUnreadResetPending }
        } finally {
            turn.unlock()
        }
    }

    private suspend fun clearInFlight(result: CompletableDeferred<SyncOutcome>) {
        withContext(NonCancellable) {
            state.withLock {
                if (inFlight?.result === result) inFlight = null
            }
        }
    }

    /**
     * Whether a run already under way can answer this request.
     *
     * Only if it began after the request did. A run that started earlier
     * may have read the library before the thing being asked about ever
     * happened.
     */
    private fun canSatisfy(
        current: Running,
        scope: SyncScope,
        requestedAt: Long,
    ): Boolean {
        if (current.startedAt < requestedAt) return false
        return when (scope) {
            SyncScope.Manual -> current.scope == SyncScope.Manual
            SyncScope.Full -> current.scope == SyncScope.Full || current.scope == SyncScope.Manual
            is SyncScope.Book -> when (val running = current.scope) {
                SyncScope.Full -> scope.mode != BookSyncMode.LOOKUP || !current.maySkipBooks
                SyncScope.Manual -> true
                is SyncScope.Book -> running.bookUrl == scope.bookUrl &&
                    (running.mode != BookSyncMode.PROGRESS || scope.mode == BookSyncMode.PROGRESS) &&
                    (scope.mode != BookSyncMode.LOOKUP || !current.maySkipBooks)
            }
        }
    }

}
