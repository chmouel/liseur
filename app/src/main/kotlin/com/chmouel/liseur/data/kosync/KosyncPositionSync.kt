package com.chmouel.liseur.data.kosync

import android.util.Log
import com.chmouel.liseur.data.NetworkAvailability
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookDao
import com.chmouel.liseur.data.db.KosyncPeer
import com.chmouel.liseur.data.db.KosyncPeerDao
import com.chmouel.liseur.data.db.KosyncMissingDocumentDao
import com.chmouel.liseur.data.db.ReadingProgress
import com.chmouel.liseur.data.db.ReadingProgressDao
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.db.SyncPeerState
import com.chmouel.liseur.data.db.SyncPeerStateDao
import com.chmouel.liseur.data.library.BookFingerprintStore
import com.chmouel.liseur.data.library.FinishedState
import com.chmouel.liseur.data.remote.BookSyncMode
import com.chmouel.liseur.data.remote.DeviceIdentity
import com.chmouel.liseur.data.remote.PeerPositionSync
import com.chmouel.liseur.data.remote.PositionSyncStatus
import com.chmouel.liseur.data.remote.PreviewOutcome
import com.chmouel.liseur.data.remote.RemoteResult
import com.chmouel.liseur.data.remote.ResolveOutcome
import com.chmouel.liseur.data.remote.ServerKind
import com.chmouel.liseur.data.remote.SyncFailure
import com.chmouel.liseur.data.remote.SyncIdentity
import com.chmouel.liseur.data.remote.SyncMove
import com.chmouel.liseur.data.remote.SyncOutcome
import com.chmouel.liseur.data.remote.SyncPreview
import com.chmouel.liseur.data.remote.SyncReport
import com.chmouel.liseur.data.remote.SyncReporting
import com.chmouel.liseur.data.remote.SyncSnapshot
import com.chmouel.liseur.domain.FinishedOverride
import com.chmouel.liseur.domain.ReadingBaseline
import com.chmouel.liseur.domain.ReadingState
import com.chmouel.liseur.domain.ReadingStatus
import com.chmouel.liseur.domain.SyncDecision
import com.chmouel.liseur.domain.needsReconciling
import com.chmouel.liseur.domain.readingStatusFor
import com.chmouel.liseur.domain.reconcileReadingState
import kotlinx.coroutines.CancellationException

/** What one book's reconciliation did, and why it stopped if it did. */
private data class BookOutcome(
    val moved: SyncMove? = null,
    val failure: SyncFailure? = null,
    /** Set when the server said nothing at all — the cue to stop the run. */
    val unreachable: SyncFailure? = null,
)

/**
 * The exact place a push can name a book by, when one can be derived
 * from [locatorJson]: a CRe XPath for [document], or null for the
 * percentage.
 */
fun interface KosyncPointerSource {
    suspend fun pointer(book: Book, document: String, locatorJson: String?): String?
}

/**
 * Keeps reading positions in step with a kosync server (issue #95).
 *
 * A partner alongside a Custom catalog, not a kind of server itself.
 * The two are configured separately and this peer runs after the
 * catalog's position sync in `CompositePositionSync`.
 *
 * It runs only where [ServerKind.hostsKosyncPeer] says the pairing
 * belongs. Where a server carries positions itself, a second source for
 * the same book is a conflict the reader can neither see nor resolve,
 * so a peer that outlived the server it was paired with stays quiet
 * rather than syncing on its own authority. With nothing connected at
 * all the same question is asked of the external library-sync backend
 * (ADR-0078): Drive keeps the pairing it found and carries no
 * positions of its own for kosync's documents to disagree with.
 *
 * kosync names a book by KOReader's partial MD5 of the file, so only a
 * book whose bytes are on this device can be spoken about, and the same
 * book downloaded from somewhere else is a different document. The
 * percentage says how far through a book the reader is; when the stored
 * row carries an exact anchor, [KosyncProgressPointer] derives the CRe
 * XPath KOReader opens instead of landing at the nearest page.
 *
 * KOReader has no change feed. Automatic runs remember empty lookups for
 * a day, while a manual refresh or a request for one book checks immediately.
 *
 * Agreements live in `sync_peer_state` under this account's key, so the
 * catalog server's baselines and this partner's cannot overwrite each
 * other. The merge itself is `reconcileReadingState`, unchanged: a
 * fourth kind of partner is not a fourth set of rules.
 */
class KosyncPositionSync(
    private val kosyncDao: KosyncPeerDao,
    private val bookDao: BookDao,
    private val progressDao: ReadingProgressDao,
    private val peerStateDao: SyncPeerStateDao,
    private val missingDocumentDao: KosyncMissingDocumentDao,
    private val fingerprints: BookFingerprintStore,
    private val device: suspend () -> DeviceIdentity,
    private val finishedState: FinishedState,
    /**
     * The server the library is connected to right now, or null when
     * nothing is connected.
     *
     * Read on every run rather than captured once: an account switch
     * does not rebuild this object, and a peer that outlived the server
     * it was paired with must go quiet the moment the switch lands.
     *
     * Two things are asked of it, and both have to be asked at the same
     * moment: whether that kind of server may host a pairing at all,
     * and whether it lists books — which decides what the pairing is
     * responsible for.
     */
    private val connectedServer: suspend () -> RemoteServer?,
    /**
     * Whether a flavor-provided library-sync backend is the active
     * source.
     *
     * Asked only when no server is connected: switching to Drive retires
     * the Custom row and keeps the pairing, which is still the reader's.
     */
    private val externalLibrarySyncActive: suspend () -> Boolean = { false },
    private val client: KosyncClient = KosyncClient(),
    private val pointers: KosyncPointerSource = KosyncPointerSource { _, _, _ -> null },
    private val reporting: SyncReporting = SyncReporting(),
    private val networkAvailability: NetworkAvailability = NetworkAvailability { true },
    private val now: () -> Long = System::currentTimeMillis,
    private val inTransaction: suspend (suspend () -> Unit) -> Unit = { it() },
) : PeerPositionSync {

    override val peerId: String get() = PeerPositionSync.KOSYNC

    /**
     * The pairing's address, and only when a run would use it.
     * [account] is the same test [run] opens with, so an ineligible
     * server or a credential this Keystore cannot open answers null
     * here exactly as it answers "not applicable" there.
     */
    override suspend fun dialledAddress(): String? = account()?.baseUrl

    override suspend fun syncAll(snapshot: SyncSnapshot?): SyncOutcome = run(book = null)

    override suspend fun syncManually(snapshot: SyncSnapshot?): SyncOutcome = run(book = null, forceLookup = true)

    override suspend fun automaticSyncMaySkipBooks(): Boolean = kosyncDao.get() != null

    override suspend fun syncBook(bookUrl: String): SyncOutcome = syncBook(bookUrl, BookSyncMode.LOOKUP)

    override suspend fun syncBook(bookUrl: String, mode: BookSyncMode): SyncOutcome =
        run(book = bookUrl, forceLookup = mode == BookSyncMode.LOOKUP)

    override suspend fun canSync(bookUrl: String): Boolean {
        val account = account() ?: return false
        val book = bookDao.getByUrl(bookUrl) ?: return false
        return book.isCandidate(account.hasCatalog)
    }

    override suspend fun previewBook(bookUrl: String): PreviewOutcome = previewBook(bookUrl, forceLookup = true)

    override suspend fun previewBook(bookUrl: String, forceLookup: Boolean): PreviewOutcome {
        val account = account() ?: return PreviewOutcome.NotSynced
        val book = bookDao.getByUrl(bookUrl)?.takeIf { it.isCandidate(account.hasCatalog) }
            ?: return PreviewOutcome.NotSynced
        val document = fingerprints.of(book)?.partialMd5 ?: return PreviewOutcome.NotSynced
        if (!networkAvailability.isAvailable()) return PreviewOutcome.Failed(SyncFailure.Offline)
        if (!forceLookup && hasCachedMiss(account, bookUrl, document)) return PreviewOutcome.NotSynced

        val remote = when (val asked = client.getProgress(account.baseUrl, account.credentials, document)) {
            is RemoteResult.Failed -> return PreviewOutcome.Failed(asked.reason)
            is RemoteResult.Ok -> asked.value
        }
        if (remote != null) {
            forAccount(account) {
                missingDocumentDao.clear(account.peerId, document)
                peerStateDao.persistPending(
                    bookUrl = bookUrl,
                    peerId = account.peerId,
                    progression = remote.percentage,
                    status = ReadingStatus.forProgression(remote.percentage).wireName,
                    remoteUpdatedAt = remote.timestamp,
                )
            }
        }
        val stored = progressDao.get(bookUrl)
        if (remote == null && canCacheMiss(stored, peerStateDao.get(bookUrl, account.peerId))) {
            forAccount(account) { missingDocumentDao.mark(account.peerId, document, now()) }
        }
        return PreviewOutcome.Ready(
            SyncPreview(
                local = stored?.totalProgression,
                remote = remote?.percentage,
                remoteAt = remote?.timestamp?.takeIf { it > 0 },
                accountKey = account.peerId,
                remoteStatus = remote?.percentage
                    ?.let { ReadingStatus.forProgression(it).wireName },
                localRevision = stored?.localRevision,
            ),
        )
    }

    // One partner already, so there is no peer to narrow to.
    override suspend fun preservedConflict(
        bookUrl: String,
        peerId: String?,
    ): SyncPreview? {
        val account = account() ?: return null
        val state = peerStateDao.get(bookUrl, account.peerId) ?: return null
        if (!state.hasPending) return null
        val there = state.pendingProgression ?: return null
        val stored = progressDao.get(bookUrl)
        return SyncPreview(
            local = stored?.totalProgression,
            remote = there,
            remoteAt = state.remoteUpdatedAt?.takeIf { it > 0 },
            accountKey = account.peerId,
            remoteStatus = state.pendingStatus,
            localRevision = stored?.localRevision,
            localUnreadResetPending = stored?.hasPendingUnreadReset(state.ackedRevision) == true,
        ).takeIf { !it.agrees }
    }

    override suspend fun takeRemotePosition(
        bookUrl: String,
        atRevision: Long,
        peerId: String?,
        expectedAccountKey: String?,
    ): ResolveOutcome {
        val account = account() ?: return if (expectedAccountKey != null) {
            ResolveOutcome.Superseded
        } else {
            ResolveOutcome.Done
        }
        if (expectedAccountKey != null && account.peerId != expectedAccountKey) {
            return ResolveOutcome.Superseded
        }
        val state = peerStateDao.get(bookUrl, account.peerId) ?: return if (expectedAccountKey != null) {
            ResolveOutcome.Superseded
        } else {
            ResolveOutcome.Done
        }
        val progression = state.pendingProgression ?: return if (expectedAccountKey != null) {
            ResolveOutcome.Superseded
        } else {
            ResolveOutcome.Done
        }
        val status = ReadingStatus.fromWire(state.pendingStatus)
        var applied = false
        var accountMatches = false
        inTransaction {
            if (!sameAccount(account)) return@inTransaction
            accountMatches = true
            applied = progressDao.applyPeerPull(
                bookUrl = bookUrl,
                expectedRevision = atRevision,
                progression = progression,
                status = status.wireName,
                now = now(),
                remoteUpdatedAt = state.pendingUpdatedAt,
            )
            if (applied) {
                peerStateDao.settle(
                    bookUrl = bookUrl,
                    peerId = account.peerId,
                    ackedRevision = atRevision + 1,
                    progression = progression,
                    status = status.wireName,
                    now = now(),
                )
            }
        }
        if (!accountMatches) return ResolveOutcome.Superseded
        if (!applied) return ResolveOutcome.Superseded
        finishedState.refreshFromProgress(bookUrl)
        return ResolveOutcome.Done
    }

    /**
     * Keeps what is here, and makes the server agree.
     *
     * Clearing the disagreement is not enough on its own. kosync has no
     * feed, so every run asks the server outright and gets the same
     * answer back; with the old agreement still standing, both sides
     * still read as having moved and the reader is asked the same
     * question on every sync until they happen to turn a page.
     *
     * So the answer that was just rejected is written down as the place
     * the two sides last agreed on. The revision is deliberately left
     * where it was: this device has not sent anything, so the book is
     * still owed to the server. Next run the server looks still and this
     * side looks moved, which is the ordinary shape of a push.
     */
    override suspend fun keepLocalPosition(
        bookUrl: String,
        peerId: String?,
    ): ResolveOutcome {
        val account = account() ?: return ResolveOutcome.Done
        var accountMatches = false
        inTransaction {
            if (!sameAccount(account)) return@inTransaction
            accountMatches = true
            val state = peerStateDao.get(bookUrl, account.peerId) ?: return@inTransaction
            peerStateDao.settle(
                bookUrl = bookUrl,
                peerId = account.peerId,
                ackedRevision = state.ackedRevision,
                progression = state.pendingProgression ?: state.agreedProgression,
                status = state.pendingStatus ?: state.agreedStatus,
                now = now(),
            )
        }
        return if (accountMatches) ResolveOutcome.Done else ResolveOutcome.Superseded
    }

    override suspend fun refreshUnresolved() {
        val account = account() ?: return
        reporting.reportUnresolved(peerStateDao.countPending(account.peerId), peerId)
    }

    override suspend fun identity(): SyncIdentity? {
        val account = account() ?: return null
        // Nothing is stranded by a kosync account change: agreements are
        // per account already, and the reading itself was never stamped.
        return SyncIdentity(login = account.login, strandedBooks = 0)
    }

    // -- The account ------------------------------------------------------

    /** The paired kosync partner, as one run saw it. */
    private class Account(
        val baseUrl: String,
        val credentials: KosyncCredentials,
        /** The key this partner's per-book agreements are stored under. */
        val peerId: String,
        val connectionStamp: Long,
        val login: String,
        /** Whether the connected server also lists books. See [candidates]. */
        val hasCatalog: Boolean,
    )

    private suspend fun account(): Account? {
        val server = connectedServer()
        if (!hostsPairing(server)) return null
        val peer = kosyncDao.get() ?: return null
        val credentials = peer.credentials ?: return null
        return Account(
            baseUrl = peer.baseUrl,
            credentials = credentials,
            peerId = peer.accountKey,
            connectionStamp = peer.addedAt,
            login = peer.username,
            hasCatalog = server?.catalogUrl != null,
        )
    }

    /**
     * Whether what is connected may host this pairing. Nothing
     * connected answers for the backend that took its place, if one
     * did.
     */
    private suspend fun hostsPairing(server: RemoteServer?): Boolean =
        if (server == null) externalLibrarySyncActive() else server.kind.hostsKosyncPeer

    // -- The run ----------------------------------------------------------

    private suspend fun run(book: String?, forceLookup: Boolean = false): SyncOutcome {
        val server = connectedServer()
        if (!hostsPairing(server)) {
            reporting.report(PositionSyncStatus.Idle, peerId)
            return SyncOutcome.NotApplicable
        }
        val peer = kosyncDao.get() ?: run {
            reporting.report(PositionSyncStatus.Idle, peerId)
            return SyncOutcome.NotApplicable
        }
        val credentials = peer.credentials ?: run {
            // The key cannot be read back: a database restored onto
            // another phone arrives with ciphertext this Keystore
            // cannot open.
            reporting.report(PositionSyncStatus.Unavailable, peerId)
            return SyncOutcome.NotApplicable
        }
        if (!networkAvailability.isAvailable()) {
            reporting.report(PositionSyncStatus.Failed(SyncFailure.Offline), peerId)
            return SyncOutcome.Failure(SyncFailure.Offline)
        }
        val account = Account(
            baseUrl = peer.baseUrl,
            credentials = credentials,
            peerId = peer.accountKey,
            connectionStamp = peer.addedAt,
            login = peer.username,
            hasCatalog = server?.catalogUrl != null,
        )

        reporting.report(PositionSyncStatus.Syncing, peerId)
        val identity = device()
        val books = candidates(book, account.hasCatalog)

        var firstFailure: SyncFailure? = null
        var unreachable: SyncFailure? = null
        var pulled = 0
        var pushed = 0
        for (candidate in books) {
            val outcome = reconcileBook(account, identity, candidate, forceLookup)
            when (outcome.moved) {
                SyncMove.PULLED -> pulled++
                SyncMove.PUSHED -> pushed++
                SyncMove.UNRESOLVED, null -> Unit
            }
            if (outcome.failure != null && firstFailure == null) firstFailure = outcome.failure
            // Nothing more is learned by asking the next book of a
            // server that has stopped answering, and each question
            // costs a whole connect timeout.
            unreachable = outcome.unreachable
            if (unreachable != null) {
                Log.i(TAG, "Stopping the run early: ${unreachable.label}")
                break
            }
        }

        val at = now()
        reporting.report(
            SyncReport(
                at = at,
                pulled = pulled,
                pushed = pushed,
                // Counted from disk: a disagreement outlives the run
                // that found it.
                unresolved = peerStateDao.countPending(account.peerId),
            ),
            peerId,
        )
        val failure = unreachable ?: firstFailure
        return if (failure == null) {
            forAccount(account) { kosyncDao.setPositionSyncedAt(at) }
            reporting.report(PositionSyncStatus.Synced(at), peerId)
            SyncOutcome.Success
        } else {
            Log.i(TAG, "Some positions did not settle: ${failure.label}")
            reporting.report(PositionSyncStatus.Failed(failure), peerId)
            if (pulled > 0 || pushed > 0) SyncOutcome.Partial(failure) else SyncOutcome.Failure(failure)
        }
    }

    private suspend fun reconcileBook(
        account: Account,
        identity: DeviceIdentity,
        book: Book,
        forceLookup: Boolean,
    ): BookOutcome {
        // A book whose file cannot be read has no name here; that is
        // not a failure, there is simply nothing to say.
        val document = fingerprints.of(book)?.partialMd5 ?: return BookOutcome()

        if (!forceLookup && hasCachedMiss(account, book.url, document)) return BookOutcome()

        val remote = when (val asked = client.getProgress(account.baseUrl, account.credentials, document)) {
            is RemoteResult.Failed -> return BookOutcome(
                failure = asked.reason,
                unreachable = asked.unreachable,
            )
            is RemoteResult.Ok -> asked.value
        }
        if (remote != null) {
            forAccount(account) {
                missingDocumentDao.clear(account.peerId, document)
                peerStateDao.persistPending(
                    bookUrl = book.url,
                    peerId = account.peerId,
                    progression = remote.percentage,
                    status = ReadingStatus.forProgression(remote.percentage).wireName,
                    remoteUpdatedAt = remote.timestamp,
                )
            }
        }

        val stored = progressDao.get(book.url)
        val state = peerStateDao.get(book.url, account.peerId)
        if (remote == null && canCacheMiss(stored, state)) {
            forAccount(account) { missingDocumentDao.mark(account.peerId, document, now()) }
            return BookOutcome()
        }
        val agreed = state?.isDirty(stored?.localRevision ?: 0)
            ?: ((stored?.localRevision ?: 0) > 0)

        // A server that answers with nothing about a book it has already
        // agreed a position for has lost the record: reset, evicted,
        // restored from an older backup. Left alone, this device would
        // sit on a position the server does not have until the reader
        // happened to turn a page, and every other device would pull
        // nothing meanwhile.
        //
        // That is precisely what dirty means — something here the server
        // lacks — so it is said that way, and `reconcileReadingState`
        // pushes for the same reason it pushes anything else.
        val forgotten = remote == null &&
            state?.hasPending != true &&
            state?.baseline() != null &&
            stored != null
        val dirty = agreed || forgotten

        if (!needsReconciling(remote != null, state?.hasPending == true, dirty)) return BookOutcome()

        val decision = reconcileReadingState(
            local = stored?.asReadingState(),
            remote = state?.pendingState(),
            baseline = state?.baseline(),
            localDirty = dirty,
            localUnreadOverride = stored?.override == FinishedOverride.UNREAD,
            unreadResetUndelivered = stored?.hasPendingUnreadReset(state?.ackedRevision ?: 0) == true,
        )
        return act(account, identity, book, document, stored, state, decision)
    }

    private suspend fun hasCachedMiss(account: Account, bookUrl: String, document: String): Boolean {
        val checkedAt = missingDocumentDao.checkedAt(account.peerId, document) ?: return false
        return now() - checkedAt in 0 until MISSING_DOCUMENT_TTL_MS &&
            canCacheMiss(progressDao.get(bookUrl), peerStateDao.get(bookUrl, account.peerId))
    }

    private fun canCacheMiss(progress: ReadingProgress?, peer: SyncPeerState?): Boolean =
        (progress?.totalProgression == null || progress.localRevision <= (peer?.ackedRevision ?: 0L)) &&
            peer?.baseline() == null && peer?.hasPending != true

    private suspend fun act(
        account: Account,
        identity: DeviceIdentity,
        book: Book,
        document: String,
        stored: ReadingProgress?,
        state: SyncPeerState?,
        decision: SyncDecision,
    ): BookOutcome {
        val at = now()
        when (decision) {
            SyncDecision.InSync -> {
                // Agreeing is worth writing down: it is what later tells
                // a deliberate reread apart from the other device having
                // moved on.
                forAccount(account) {
                    peerStateDao.settle(
                        bookUrl = book.url,
                        peerId = account.peerId,
                        ackedRevision = stored?.localRevision ?: 0,
                        progression = stored?.totalProgression,
                        status = stored?.statusOrDerived()?.wireName,
                        now = at,
                    )
                }
                return BookOutcome()
            }

            is SyncDecision.Pull -> {
                val progression = decision.state.progression ?: return BookOutcome()
                val expected = stored?.localRevision ?: 0
                var applied = false
                forAccount(account) {
                    applied = progressDao.applyUnattendedPeerPull(
                        bookUrl = book.url,
                        expectedRevision = expected,
                        progression = progression,
                        status = decision.state.status.wireName,
                        now = at,
                        remoteUpdatedAt = state?.pendingUpdatedAt,
                    )
                    if (applied) {
                        peerStateDao.settle(
                            bookUrl = book.url,
                            peerId = account.peerId,
                            ackedRevision = expected + 1,
                            progression = progression,
                            status = decision.state.status.wireName,
                            now = at,
                        )
                    }
                }
                if (!applied) {
                    // A page was turned here while this was being
                    // decided: a disagreement rather than a handover.
                    // What the server said stays on disk.
                    return BookOutcome()
                }
                finishedState.refreshFromProgress(book.url)
                return BookOutcome(moved = SyncMove.PULLED)
            }

            is SyncDecision.AdoptStatus -> {
                var adopted = false
                forAccount(account) {
                    adopted = progressDao.adoptPeerStatus(book.url, decision.status.wireName, at)
                    if (adopted) peerStateDao.clearPending(book.url, account.peerId)
                }
                if (adopted) finishedState.refreshFromProgress(book.url)
                return BookOutcome(moved = if (adopted) SyncMove.PULLED else SyncMove.UNRESOLVED)
            }


            is SyncDecision.Push -> {
                val revision = stored?.localRevision ?: return BookOutcome()
                val progression = decision.state.progression ?: return BookOutcome()
                // Settled before the account recheck: deriving is a read of
                // this device's own file and has no bearing on whose account
                // the push belongs to.
                val progress = exactPointer(book, document, stored.locatorJson)
                if (!sameAccount(account)) return BookOutcome()
                val sent = client.putProgress(
                    rootUrl = account.baseUrl,
                    credentials = account.credentials,
                    document = document,
                    percentage = progression,
                    progress = progress,
                    device = identity.name,
                    deviceId = identity.id,
                    // From the stored row, never from the clock, so a
                    // retry says the same thing it said the first time.
                    timestampMs = stored.updatedAt,
                )
                return when (sent) {
                    is RemoteResult.Failed -> BookOutcome(
                        failure = sent.reason,
                        unreachable = sent.unreachable,
                    )
                    is RemoteResult.Ok -> {
                        var acked = false
                        forAccount(account) {
                            missingDocumentDao.clear(account.peerId, document)
                            peerStateDao.settle(
                                bookUrl = book.url,
                                peerId = account.peerId,
                                // Exactly the revision that was compared:
                                // a page turned since was never weighed
                                // against the partner, so the book stays
                                // owed rather than quietly settled.
                                ackedRevision = revision,
                                progression = progression,
                                status = decision.state.status.wireName,
                                now = now(),
                            )
                            acked = true
                        }
                        BookOutcome(moved = if (acked) SyncMove.PUSHED else null)
                    }
                }
            }
        }
    }

    /**
     * The exact place to upload, or null to upload the percentage.
     *
     * A derivation is a convenience riding along with the push, so nothing
     * it does may cost the reader their sync: every failure is swallowed
     * here as well as inside the converter, and only cancellation, which is
     * the run being called off, is let through.
     */
    private suspend fun exactPointer(book: Book, document: String, locatorJson: String?): String? =
        try {
            pointers.pointer(book, document, locatorJson)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.i(TAG, "Uploading a percentage: no exact position for this book", e)
            null
        }

    /**
     * Writes only while [account] is still the paired partner, in one
     * go. The request already left — that side effect is the network's —
     * but nothing lands against an account that was replaced while it
     * was in the air.
     */
    private suspend fun forAccount(account: Account, work: suspend () -> Unit) {
        inTransaction {
            if (sameAccount(account)) work()
        }
    }

    private suspend fun sameAccount(account: Account): Boolean =
        kosyncDao.get()?.let {
            it.accountKey == account.peerId && it.addedAt == account.connectionStamp
        } == true

    /**
     * Which books this pairing is responsible for.
     *
     * One function, because the two questions it answers used to be
     * asked in two places — a DAO query that fetched the possibilities
     * and a predicate that narrowed them — and a query asking for a
     * `remote_uuid` had already thrown away every sideloaded book
     * before any predicate could speak for it.
     *
     * With a catalog beside it, the pairing covers that catalog's
     * books: what was downloaded from the connected server. With no
     * catalog at all — a Custom connection that is only a sync address
     * — it covers what is on the phone, which is the only library there
     * is.
     *
     * Named [book] narrows to that one row rather than filtering the
     * whole set down to it. kosync has no list endpoint, so syncing a
     * single book never had a reason to read the shelf.
     */
    private suspend fun candidates(book: String?, catalogued: Boolean): List<Book> {
        val found = if (book == null) {
            if (catalogued) bookDao.allRemote() else bookDao.allOpenable()
        } else {
            listOfNotNull(bookDao.getByUrl(book))
        }
        return found.filter { it.isCandidate(catalogued) }
    }


    /**
     * Whether kosync can speak about this book at all: its bytes are on
     * this device to hash, it does not belong to a saved browse catalog,
     * and when a catalog server is connected alongside kosync it came
     * from that connected catalog server.
     *
     * The URL check is what holds the confirmed scope when [catalogued]
     * is true: a locally added book *adopted* after an upload to
     * liseur-sync also carries a `remoteUuid`, but keeps its own local
     * `url` by design — its positions already travel natively, and
     * kosync leaves it alone. A book from a saved browse catalog came
     * from another server, not the connected one, and its reading place
     * is promised to stay put.
     */
    private fun Book.isCandidate(catalogued: Boolean): Boolean =
        openableUrl != null && browseServerId == null &&
            (!catalogued || (remoteUuid != null && ServerKind.isRemoteUrl(url)))

    private fun ReadingProgress.statusOrDerived(): ReadingStatus =
        status?.let { ReadingStatus.fromWire(it) }
            ?: readingStatusFor(totalProgression, override)

    private fun ReadingProgress.asReadingState() = ReadingState(
        progression = totalProgression,
        status = statusOrDerived(),
        updatedAt = updatedAt,
    )

    private fun SyncPeerState.pendingState(): ReadingState? {
        if (!hasPending) return null
        return ReadingState(
            progression = pendingProgression,
            status = ReadingStatus.fromWire(pendingStatus),
            updatedAt = pendingUpdatedAt ?: 0L,
        )
    }

    private fun SyncPeerState.baseline(): ReadingBaseline? {
        if (agreedProgression == null && agreedStatus == null) return null
        return ReadingBaseline(
            progression = agreedProgression,
            status = ReadingStatus.fromWire(agreedStatus),
        )
    }

    private companion object {
        const val TAG = "kosync"
        const val MISSING_DOCUMENT_TTL_MS = 24 * 60 * 60 * 1000L
    }
}
