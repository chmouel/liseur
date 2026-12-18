package com.chmouel.liseur.data.liseursync

import android.util.Log
import com.chmouel.liseur.data.NetworkAvailability
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookDao
import com.chmouel.liseur.data.db.FurthestPosition
import com.chmouel.liseur.data.db.FurthestPositionDao
import com.chmouel.liseur.data.db.PeakDelivery
import com.chmouel.liseur.data.db.ReadingProgress
import com.chmouel.liseur.data.db.ReadingProgressDao
import com.chmouel.liseur.data.db.ReadingSessionDao
import com.chmouel.liseur.data.db.SessionRefusal
import com.chmouel.liseur.data.db.SessionRefusalDao
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.db.RemoteServerDao
import com.chmouel.liseur.data.db.SyncPeerState
import com.chmouel.liseur.data.db.SyncPeerStateDao
import com.chmouel.liseur.data.db.WorkAlias
import com.chmouel.liseur.data.db.WorkIdentityDao
import com.chmouel.liseur.data.library.FinishedState
import com.chmouel.liseur.data.remote.BookSyncMode
import com.chmouel.liseur.data.remote.failureForCode
import com.chmouel.liseur.data.remote.PositionSync
import com.chmouel.liseur.data.remote.FurthestDestination
import com.chmouel.liseur.data.remote.LiveIdentity
import com.chmouel.liseur.data.remote.LiveRefresh
import com.chmouel.liseur.data.remote.LiveTopic
import com.chmouel.liseur.data.remote.PositionSyncStatus
import com.chmouel.liseur.data.remote.PreviewOutcome
import com.chmouel.liseur.data.remote.LocalNetworkAccess
import com.chmouel.liseur.data.remote.RemoteCredentials
import com.chmouel.liseur.data.remote.RemoteHttpFailure
import com.chmouel.liseur.data.remote.serverAnswered
import com.chmouel.liseur.data.remote.ResolveOutcome
import com.chmouel.liseur.data.remote.ResumeConfidence
import com.chmouel.liseur.data.remote.ServerKind
import com.chmouel.liseur.data.remote.SyncFailure
import com.chmouel.liseur.data.remote.SyncIdentity
import com.chmouel.liseur.data.remote.SyncOutcome
import com.chmouel.liseur.data.remote.SyncPreview
import com.chmouel.liseur.data.remote.SyncReport
import com.chmouel.liseur.data.remote.SyncReporting
import com.chmouel.liseur.data.remote.SyncSnapshot
import com.chmouel.liseur.domain.FinishedOverride
import com.chmouel.liseur.domain.NarrativeCoverage
import com.chmouel.liseur.domain.ReadingBaseline
import com.chmouel.liseur.domain.ReadingState
import com.chmouel.liseur.domain.ReadingStatus
import com.chmouel.liseur.domain.ReadingStatusChoice
import com.chmouel.liseur.domain.SyncDecision
import com.chmouel.liseur.domain.needsReconciling
import com.chmouel.liseur.domain.readingStatusFor
import kotlinx.coroutines.CancellationException
import com.chmouel.liseur.domain.reconcileReadingState
import com.chmouel.liseur.reader.progress.ExactLocatorAnchor
import com.chmouel.liseur.reader.progress.ResourceAnchor
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

/**
 * Keeps reading positions in step with a liseur-sync server.
 *
 * The shape is different from the other catalog servers'. calibre-web
 * and Komga each hold one current position per book and answer "where
 * am I"; this one holds an append-only log and answers "what has
 * happened since `seq`". That is what lets several devices talk to it
 * without any of them being authoritative, and it is why the cursor is
 * the only piece of state that must never be wrong: everything else can
 * be asked for again, but reading that arrived while the cursor moved
 * past it is gone.
 *
 * So the rule throughout is that the cursor advances in the same
 * transaction that writes what the page contained, and never before.
 *
 * The reconciliation itself is `reconcileReadingState`, unchanged and
 * shared with the other servers. What is decided about a reader's place
 * is subtle enough to be worth having in exactly one place, and a third
 * kind of server is not a third set of rules.
 */
class LiseurSyncPositionSync(
    private val serverDao: RemoteServerDao,
    private val bookDao: BookDao,
    private val progressDao: ReadingProgressDao,
    private val peerStateDao: SyncPeerStateDao,
    private val furthestDao: FurthestPositionDao? = null,
    private val identityDao: WorkIdentityDao,
    private val sessionDao: ReadingSessionDao,
    private val sessionRefusalDao: SessionRefusalDao,
    private val sessionTransmissionDao: com.chmouel.liseur.data.db.SessionTransmissionDao? = null,
    private val supportsMeasuredSessions: suspend () -> Boolean = { false },
    private val works: WorkResolver,
    private val deviceKey: suspend () -> String,
    private val finishedState: FinishedState,
    private val reporting: SyncReporting = SyncReporting(),
    private val networkAvailability: NetworkAvailability = NetworkAvailability { true },
    private val http: LiseurSyncHttp = LiseurSyncHttp(),
    /** Book edits share the ordinary sync worker and its retry policy. */
    private val annotations: LiseurSyncAnnotations? = null,
    /**
     * The sentence translation pass (ADR-0052), folded in for the same
     * reason the annotation pass is. Null in tests that are only about
     * positions and marks.
     */
    private val translations: LiseurSyncTranslations? = null,
    private val evaluations: LiseurSyncEvaluations? = null,
    private val metadataOverrides: LiseurSyncMetadataOverrides? = null,
    private val vocabulary: LiseurSyncVocabulary? = null,
    private val settingsSync: LiseurSyncSettings? = null,
    /**
     * Whether a book is on screen right now.
     *
     * The sync layer has no idea what the reader is doing, and pulling a
     * font size or a margin while a book is open reflows the page under
     * whoever is reading it. Same rule as an incoming position, which
     * waits for resume rather than turning an open book's page.
     */
    private val readerIsOpen: () -> Boolean = { false },
    private val now: () -> Long = System::currentTimeMillis,
    private val inTransaction: suspend (suspend () -> Unit) -> Unit = { it() },
    private val localNetwork: LocalNetworkAccess = LocalNetworkAccess.Unrestricted,
) : PositionSync {
    override val pageTurnWindowMs = 2_000L
    override val supportsVocabularySync: Boolean get() = vocabulary != null

    /**
     * The server's address, and only while its token can still be read
     * back. See [com.chmouel.liseur.data.calibre.KoboSyncRepository.dialledAddress].
     */
    override suspend fun dialledAddress(): String? =
        server()?.takeIf { it.credentials != null }?.baseUrl

    private inline fun <T> timedStage(name: String, work: () -> T): T {
        val start = android.os.SystemClock.elapsedRealtime()
        try {
            return work()
        } finally {
            Log.i("LiseurRefresh", "$name ended after ${android.os.SystemClock.elapsedRealtime() - start} ms")
        }
    }

    override suspend fun syncAll(snapshot: SyncSnapshot?): SyncOutcome = run(book = null)

    override suspend fun syncBook(bookUrl: String): SyncOutcome = run(book = bookUrl)

    override suspend fun syncBook(bookUrl: String, mode: BookSyncMode): SyncOutcome =
        run(book = bookUrl, progressOnly = mode == BookSyncMode.PROGRESS)

    /** Imports a Spotify bookmark before the opening sync reads this account's latest position. */
    suspend fun refreshSpotifyOnOpen(bookUrl: String) {
        val book = bookDao.getByUrl(bookUrl) ?: return
        val serverId = book.browseServerId ?: RemoteServer.SINGLE_ID
        val server = serverDao.get(serverId)?.takeIf { it.kind == ServerKind.LISEUR_SYNC } ?: return
        val account = account(server) ?: return
        val id = book.remoteUuid ?: works.catalogIdOf(book) ?: return
        val localRevision = progressDao.get(bookUrl)?.localRevision ?: 0L
        val ackedRevision = peerStateDao.get(bookUrl, account.peerId)?.ackedRevision ?: 0L
        if (localRevision > ackedRevision || !networkAvailability.isAvailable() || localNetwork.blocks(server.baseUrl)) return
        val deadline = android.os.SystemClock.elapsedRealtime() + SPOTIFY_OPEN_BUDGET_MS
        val refreshTimeout = remainingSpotifyOpenTimeout(deadline) ?: return

        try {
            http.post(
                LiseurSyncApi.spotify(server.baseUrl, id),
                account.credentials,
                JSONObject().put("action", "refresh"),
                timeoutMillis = minOf(SPOTIFY_OPEN_TIMEOUT_MS, refreshTimeout),
            )
            if (serverId != RemoteServer.SINGLE_ID) {
                pullSpotifyPositionOnOpen(book, id, account, deadline)
            }
        } catch (_: IOException) {
            // This book may have no Spotify link, or the server may be older.
        }
    }

    /** Pulls one browsed book from the same saved account that refreshed Spotify. */
    private suspend fun pullSpotifyPositionOnOpen(
        book: Book,
        catalogId: String,
        account: Account,
        deadline: Long,
    ) {
        if (!sameAccount(account) || !hasNoUnsentPosition(book.url, account)) return
        val resolveTimeout = remainingSpotifyOpenTimeout(deadline) ?: return
        val alias = when (
            val resolution = works.resolveCatalogBook(
                book = book,
                catalogBookId = catalogId,
                peerId = account.peerId,
                baseUrl = account.baseUrl,
                credentials = account.credentials,
                timeoutMillis = resolveTimeout,
            )
        ) {
            is WorkResolution.Named -> resolution.alias
            else -> return
        }
        if (!sameAccount(account) || !currentBrowseBookMatches(book, catalogId, alias, account)) return
        val positionsTimeout = remainingSpotifyOpenTimeout(deadline) ?: return
        val window = try {
            latestWindow(account, alias.workId, positionsTimeout)
        } catch (_: IOException) {
            return
        }
        if (!sameAccount(account) || !currentBrowseBookMatches(book, catalogId, alias, account)) return

        window.status?.let { status ->
            if (status.shouldLandStatus(account)) {
                forAccount(account) {
                    if (hasNoUnsentPosition(book.url, account) &&
                        currentBrowseBookMatches(book, catalogId, alias, account)
                    ) land(account, book.url, status)
                }
            }
        }
        window.op?.let { position ->
            if (position.deviceId == null || position.deviceId != account.deviceId) {
                forAccount(account) {
                    if (hasNoUnsentPosition(book.url, account) &&
                        currentBrowseBookMatches(book, catalogId, alias, account)
                    ) land(account, book.url, position)
                }
            }
        }
        if (!sameAccount(account) || !hasNoUnsentPosition(book.url, account) ||
            !currentBrowseBookMatches(book, catalogId, alias, account)
        ) return
        val currentBook = bookDao.getByUrl(book.url) ?: return
        val currentAlias = works.cached(currentBook, account.peerId)
            ?.takeIf { it.usable && it.workId == alias.workId } ?: return
        reconcile(account, currentBook to currentAlias)
    }

    private suspend fun currentBrowseBookMatches(
        book: Book,
        catalogId: String,
        alias: WorkAlias,
        account: Account,
    ): Boolean {
        val currentBook = bookDao.getByUrl(book.url) ?: return false
        if (!currentBook.sameGeneration(book) || currentBook.browseServerId != account.serverId ||
            currentBook.remoteUuid != catalogId
        ) return false
        val currentAlias = works.cached(currentBook, account.peerId) ?: return false
        return currentAlias.usable && currentAlias.workId == alias.workId
    }

    private fun remainingSpotifyOpenTimeout(deadline: Long): Long? =
        (deadline - android.os.SystemClock.elapsedRealtime()).takeIf { it > 0L }

    private suspend fun hasNoUnsentPosition(bookUrl: String, account: Account): Boolean {
        val localRevision = progressDao.get(bookUrl)?.localRevision ?: 0L
        val ackedRevision = peerStateDao.get(bookUrl, account.peerId)?.ackedRevision ?: 0L
        return localRevision <= ackedRevision
    }

    /** Topic reads never name files, upload sessions, or claim a full sync. */
    suspend fun refresh(identity: LiveIdentity, topics: Set<LiveTopic>): LiveRefresh {
        val server = server()?.takeIf { LiveIdentity.from(it) == identity } ?: return LiveRefresh()
        val account = account() ?: return LiveRefresh()
        if (serverDao.get()?.let(LiveIdentity::from) != identity ||
            account.accountKey != identity.account || account.credentials != server.credentials
        ) return LiveRefresh()
        val completed = mutableSetOf<LiveTopic>()
        val owed = mutableMapOf<String, BookSyncMode>()
        val failures = mutableMapOf<LiveTopic, SyncFailure>()
        if (LiveTopic.POSITIONS in topics) {
            val trouble = Trouble()
            val caughtUp = pull(account, trouble)
            trouble.first?.let { failures[LiveTopic.POSITIONS] = it }
            if (trouble.first == SyncFailure.Unauthorised) {
                return LiveRefresh(completed, owed, failures)
            }
            val aliases = if (!caughtUp || trouble.first?.worthRetrying == false) {
                emptyList()
            } else {
                identityDao.aliasesFor(account.peerId).filter { it.usable }
            }
            val candidates = if (aliases.isEmpty()) emptySet()
                else progressDao.positionSyncCandidates(account.peerId).toSet()
            for (alias in aliases) {
                if (alias.seeded && alias.bookUrl !in candidates) continue
                val book = bookDao.getByUrl(alias.bookUrl) ?: continue
                // An alias can be confirmed after an earlier page skipped it.
                // Leave that seed to a book run instead of hashing or naming here.
                // A book whose place is settled can still owe a choice: a
                // status push that failed is not retried by an unrelated
                // sync, so this is what puts it back in the queue.
                val statusOwed = owedStatus(account, book.url, alias) != null
                val positionOwed = reconcile(account, book to alias) is Reconciled.Owed
                when {
                    !alias.seeded || statusOwed -> owed[book.url] = BookSyncMode.AUTOMATIC
                    positionOwed -> owed[book.url] = BookSyncMode.PROGRESS
                }
            }
            if (caughtUp && trouble.first == null) completed += LiveTopic.POSITIONS
        }
        if (LiveTopic.ANNOTATIONS in topics && serverDao.get()?.let(LiveIdentity::from) == identity) {
            val outcome = annotations?.sync(
                LiseurSyncAnnotations.Peer(
                    account.baseUrl, account.credentials, account.peerId,
                    account.accountKey, server.annotationCursorSeq,
                ),
                book = null,
            )
            outcome?.reresolve?.forEach { (book, stale) ->
                forAccount(account) { identityDao.deleteAliasIfStale(book, account.peerId, stale) }
                owed[book] = BookSyncMode.AUTOMATIC
            }
            outcome?.failure?.let { failures[LiveTopic.ANNOTATIONS] = it }
            if (outcome == null || (outcome.failure == null && !outcome.hasMore)) {
                completed += LiveTopic.ANNOTATIONS
            }
        }
        if (LiveTopic.VOCABULARY in topics && serverDao.get()?.let(LiveIdentity::from) == identity) {
            try {
                val more = vocabulary?.pullOnly(server) == true
                if (!more) completed += LiveTopic.VOCABULARY
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                failures[LiveTopic.VOCABULARY] = reasonFor(e)
            } catch (e: Exception) {
                Log.w(TAG, "Vocabulary live refresh failed: ${e.javaClass.simpleName}")
            }
        }
        return LiveRefresh(completed, owed, failures)
    }

    override suspend fun canSync(bookUrl: String): Boolean {
        val account = account() ?: return false
        // Every book can, in principle: the server resolves a file by
        // its hashes and does not care where the file came from, which
        // is what makes it the one account a side-loaded book can sync
        // against too. The only question is whether the book is here.
        return bookDao.getByUrl(bookUrl) != null
    }

    /**
     * Asks the server outright where it thinks the reader is in one book,
     * and reports both positions without acting on either.
     *
     * The server's answer is written down before returning. Acting on it
     * goes through `takeRemotePosition`/`keepLocalPosition`, which are
     * only ever routed here with a disagreement on disk — an answer that
     * was merely returned would make the choice that follows a no-op.
     */
    override suspend fun previewBook(bookUrl: String): PreviewOutcome {
        val account = account() ?: return PreviewOutcome.NotSynced
        val book = bookDao.getByUrl(bookUrl) ?: return PreviewOutcome.NotSynced
        val alias = works.cached(book, account.peerId) ?: return PreviewOutcome.NotSynced
        if (!networkAvailability.isAvailable()) {
            val known = knownPreview(account, bookUrl, alias)
            return if (known is PreviewOutcome.Ready) known else PreviewOutcome.Failed(SyncFailure.Offline)
        }

        val window = try {
            latestWindow(account, alias.workId)
        } catch (e: IOException) {
            if (reasonFor(e) != SyncFailure.Offline) return PreviewOutcome.Failed(reasonFor(e))
            val known = knownPreview(account, bookUrl, alias)
            return if (known is PreviewOutcome.Ready) known else PreviewOutcome.Failed(reasonFor(e))
        }
        // A choice lands before any place is looked for. A book marked
        // read before it was ever opened has an act and no position, and
        // returning on the missing place would drop what it says.
        window.status?.let { status ->
            if (status.shouldLandStatus(account)) {
                forAccount(account) { land(account, bookUrl, status) }
            }
        }
        val head = window.op ?: return knownPreview(account, bookUrl, alias, window.seen)

        // This device's own op is an echo, not news: landing it would
        // file our own last push as another device's reading. Nothing is
        // preserved, so there is nothing to choose either.
        val ours = head.deviceId != null && head.deviceId == account.deviceId
        if (!ours) {
            forAccount(account) { land(account, bookUrl, head) }
        }

        val stored = progressDao.get(bookUrl)
        val exact = head.locatorJson.takeIf {
            sameEdition(head.editionSha, alias) && ExactLocatorAnchor.isExactJson(it)
        }
        // What the reader is *told* comes from the exact anchor; where
        // they are actually put comes from the ladder. A peer that named
        // the chapter but not the passage is an approximate answer, and
        // it is still a far better one than a percentage.
        val restorable = restorableLocator(head.locatorJson, head.editionSha, alias)
        return PreviewOutcome.Ready(
            SyncPreview(
                local = stored?.totalProgression,
                remote = head.progression,
                remoteAt = head.clientTs.takeIf { it > 0 },
                excerpt = ExactLocatorAnchor.excerpt(exact),
                confidence = if (exact != null) {
                    ResumeConfidence.EXACT
                } else {
                    ResumeConfidence.APPROXIMATE
                },
                exactPositionAgreement = ExactLocatorAnchor.agreement(
                    stored?.locatorJson,
                    exact,
                ),
                accountKey = account.peerId,
                remoteStatus = head.progression
                    .let { ReadingStatus.forProgression(it).wireName },
                remoteLocatorJson = restorable,
                localRevision = stored?.localRevision,
                resolvable = !ours,
                furthest = destination(account, bookUrl, alias),
                localLocatorJson = stored?.locatorJson,
                furthestUptoSeq = maxOf(window.seen, knownSeq(account, alias)),
            ),
        )
    }

    override suspend fun previewKnownBook(bookUrl: String): PreviewOutcome {
        val account = account() ?: return PreviewOutcome.NotSynced
        val book = bookDao.getByUrl(bookUrl) ?: return PreviewOutcome.NotSynced
        val alias = works.cached(book, account.peerId) ?: return PreviewOutcome.NotSynced
        return knownPreview(account, bookUrl, alias)
    }

    private suspend fun knownPreview(
        account: Account, bookUrl: String, alias: WorkAlias, seen: Long = 0,
    ): PreviewOutcome {
        val stored = progressDao.get(bookUrl)
        val destination = destination(account, bookUrl, alias)
            ?: return PreviewOutcome.NotSynced
        return PreviewOutcome.Ready(SyncPreview(
            local = stored?.totalProgression, remote = null, remoteAt = null,
            accountKey = account.peerId, localRevision = stored?.localRevision,
            resolvable = false, furthest = destination,
            localLocatorJson = stored?.locatorJson,
            furthestUptoSeq = maxOf(seen, knownSeq(account, alias)),
        ))
    }

    /** The newest server record this device holds for a work, floor included. */
    private suspend fun knownSeq(account: Account, alias: WorkAlias): Long = maxOf(
        furthestDao?.forWork(account.peerId, alias.workId).orEmpty().maxOfOrNull { it.seq } ?: 0L,
        identityDao.furthestFloor(account.peerId, alias.workId) ?: 0L,
    )

    private fun localPeak(
        account: Account, stored: ReadingProgress, alias: WorkAlias,
        includeObserved: Boolean = false,
    ): SyncOp? {
        val progression = stored.peakProgression ?: return null
        val revision = stored.peakRevision ?: if (includeObserved) 0L else return null
        val at = stored.peakAt ?: return null
        if (stored.peakEdition != null && stored.peakEdition != alias.editionSha) return null
        val edition = stored.peakEdition ?: alias.editionSha
        return SyncOp(
            opId = SyncOps.opIdFor(
                "${account.deviceKey}|${account.deviceId}|peak|${stored.bookUrl}|$edition",
                alias.workId, revision,
            ),
            workId = alias.workId, editionSha = edition,
            clientTs = at, progression = progression, locatorJson = stored.peakLocator,
            coverage = stored.peakNarrativeCoverage,
        )
    }

    private suspend fun destination(
        account: Account, bookUrl: String, alias: WorkAlias,
    ): FurthestDestination? {
        val candidates = furthestDao?.forWork(account.peerId, alias.workId).orEmpty()
            .mapNotNull { SyncOps.fromJson(JSONObject(it.payload)) }.toMutableList()
        val stored = progressDao.get(bookUrl)
        stored?.let { localPeak(account, it, alias, includeObserved = true) }?.let(candidates::add)
        val peak = candidates.sortedWith(
            compareByDescending<SyncOp> { it.progression }.thenBy { it.seq }.thenBy { it.opId },
        ).firstOrNull() ?: return null
        val local = peak.originalJson == null
        val locator = restorableLocator(peak.locatorJson, peak.editionSha, alias, local)
        return FurthestDestination(
            accountKey = account.peerId, workId = alias.workId, localEdition = alias.editionSha,
            candidateId = peak.opId, progression = peak.progression, locatorJson = locator,
            at = peak.clientTs,
            coverage = peak.coverage,
            confidence = if ((local || sameEdition(peak.editionSha, alias)) &&
                ExactLocatorAnchor.isExactJson(locator)
            ) ResumeConfidence.EXACT else ResumeConfidence.APPROXIMATE,
            locallyAuthored = if (local) stored?.peakRevision?.let { true } else false,
        )
    }

    override suspend fun takeFurthestPosition(
        bookUrl: String, atRevision: Long,
        destination: FurthestDestination, peerId: String?,
    ): ResolveOutcome {
        val account = account() ?: return ResolveOutcome.Superseded
        var applied = false
        inTransaction {
            if (!sameAccount(account) || destination.accountKey != account.peerId) return@inTransaction
            val alias = identityDao.alias(bookUrl, account.peerId)?.takeIf { it.usable }
                ?: return@inTransaction
            if (alias.workId != destination.workId || alias.editionSha != destination.localEdition ||
                destination(account, bookUrl, alias) != destination
            ) return@inTransaction
            applied = progressDao.applyPeerPull(
                bookUrl, atRevision, destination.progression,
                readingStatusFor(
                    destination.progression,
                    partialCoverage = destination.coverage == NarrativeCoverage.PARTIAL,
                ).wireName,
                now(),
                destination.locatorJson, destination.at,
                coverage = destination.coverage?.wireName,
            )
            if (applied) peerStateDao.clearPending(bookUrl, account.peerId)
        }
        if (!applied) return ResolveOutcome.Superseded
        finishedState.refreshFromProgress(bookUrl)
        return ResolveOutcome.Done
    }

    /**
     * Asks the server to forget every furthest position up to [uptoSeq],
     * then does the same here.
     *
     * The server goes first and nothing here changes until it has
     * answered: a furthest forgotten only on this phone would come back
     * with the next snapshot. The floor it answers with may be higher
     * than asked, when another device forgot further already.
     */
    override suspend fun forgetFurthestPosition(
        bookUrl: String, destination: FurthestDestination, uptoSeq: Long, peerId: String?,
    ): ResolveOutcome {
        val account = account() ?: return ResolveOutcome.Superseded
        if (!sameAccount(account) || destination.accountKey != account.peerId) return ResolveOutcome.Superseded
        val alias = identityDao.alias(bookUrl, account.peerId)?.takeIf { it.usable }
            ?: return ResolveOutcome.Superseded
        if (alias.workId != destination.workId || alias.editionSha != destination.localEdition ||
            destination(account, bookUrl, alias) != destination
        ) return ResolveOutcome.Superseded
        if (!networkAvailability.isAvailable()) return ResolveOutcome.Failed(SyncFailure.Offline)

        val answer = try {
            http.post(
                LiseurSyncApi.forgetFurthest(account.baseUrl, alias.workId), account.credentials,
                JSONObject().put("upto_seq", uptoSeq),
            )
        } catch (e: IOException) {
            Log.i(TAG, "Could not forget the furthest position", e)
            return ResolveOutcome.Failed(reasonFor(e))
        }
        val floor = answer.optLong("furthest_floor", -1)
        if (floor < 0) return ResolveOutcome.Failed(SyncFailure.Malformed)
        var applied = false
        forAccount(account) {
            learnFloor(account, alias.workId, floor, forcedBook = bookUrl)
            applied = true
        }
        return if (applied) ResolveOutcome.Done else ResolveOutcome.Superseded
    }

    /**
     * Takes in a floor below which the furthest is forgotten.
     *
     * Only a floor that rises does anything, except on the device that
     * pressed Forget ([forcedBook]), which starts its own peak over
     * whatever the server says. Elsewhere a peak is started over only
     * when the server already holds it — then it sits under the floor
     * and is gone from every device. A peak never sent is newer reading
     * than the forget and is kept, to be sent and counted.
     *
     * Runs inside the caller's transaction.
     */
    private suspend fun learnFloor(account: Account, workId: String, floor: Long, forcedBook: String? = null) {
        val raised = floor > 0 && identityDao.raiseFurthestFloor(account.peerId, workId, floor) > 0
        if (!raised && forcedBook == null) return
        furthestDao?.deleteUpTo(account.peerId, workId, floor)
        for (alias in identityDao.aliasesFor(account.peerId).filter { it.workId == workId }) {
            val stored = progressDao.get(alias.bookUrl) ?: continue
            val delivery = furthestDao?.delivered(account.peerId, alias.bookUrl, workId)
            val held = delivery?.acknowledged == true && delivery.revision == stored.peakRevision
            if (alias.bookUrl != forcedBook && stored.peakRevision != null && !held) continue
            progressDao.resetPeak(alias.bookUrl, alias.editionSha)
            furthestDao?.deleteDelivery(account.peerId, alias.bookUrl, workId)
        }
    }

    /** The floors a positions, heads or changes answer carries; see [learnFloor]. */
    private suspend fun learnFloors(account: Account, response: JSONObject, workId: String?) {
        if (workId != null) {
            if (response.has("furthest_floor")) learnFloor(account, workId, response.optLong("furthest_floor"))
            return
        }
        val floors = response.optJSONObject("furthest_floors") ?: return
        for (work in floors.keys()) learnFloor(account, work, floors.optLong(work))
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
        val alias = identityDao.alias(bookUrl, account.peerId)
        val exact = state.exactLocatorFor(alias)
        return SyncPreview(
            local = stored?.totalProgression,
            remote = there,
            remoteAt = state.remoteUpdatedAt?.takeIf { it > 0 },
            excerpt = ExactLocatorAnchor.excerpt(exact),
            confidence = if (exact != null) {
                ResumeConfidence.EXACT
            } else {
                ResumeConfidence.APPROXIMATE
            },
            exactPositionAgreement = ExactLocatorAnchor.agreement(
                stored?.locatorJson,
                exact,
            ),
            accountKey = account.peerId,
            remoteStatus = state.pendingStatus,
            remoteLocatorJson = state.restorableLocatorFor(alias),
            localRevision = stored?.localRevision,
            localUnreadResetPending = stored?.hasPendingUnreadReset(state.ackedRevision) == true,
        ).takeIf { !it.agrees }
    }

    /**
     * Takes the position the server reported, because someone said to.
     *
     * The locator the other device recorded comes with it, which is what
     * this server can do that calibre-web cannot: the book reopens on
     * the word it was left on rather than at roughly the right place.
     */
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
        if (expectedAccountKey != null && account.accountKey != expectedAccountKey) {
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

        val alias = bookDao.getByUrl(bookUrl)
            ?.let { works.cached(it, account.peerId) }
        val locator = state.restorableLocatorFor(alias)

        var applied = false
        var accountMatches = false
        // The place a partner left is resolved against the coverage that
        // came with it, or a partial recording finishes the ebook.
        val partial = state.pendingCoverage == NarrativeCoverage.PARTIAL.wireName
        val status = readingStatusFor(progression, partialCoverage = partial)
        inTransaction {
            if (!sameAccount(account)) return@inTransaction
            accountMatches = true
            applied = progressDao.applyPeerPull(
                bookUrl = bookUrl,
                expectedRevision = atRevision,
                progression = progression,
                status = status.wireName,
                now = now(),
                locatorJson = locator,
                remoteUpdatedAt = state.pendingUpdatedAt,
                coverage = state.pendingCoverage,
            )
            if (applied) {
                peerStateDao.settle(
                    bookUrl = bookUrl,
                    peerId = account.peerId,
                    ackedRevision = atRevision + 1,
                    locatorJson = locator,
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
     * Keeps what is here and stops the server's answer being offered
     * again.
     *
     * Nothing is sent from here. Clearing the disagreement leaves the
     * book dirty, so the next run pushes the position that is actually
     * on the device — including any page turned while the question was
     * on screen.
     */
    override suspend fun keepLocalPosition(
        bookUrl: String,
        peerId: String?,
    ): ResolveOutcome {
        val account = account() ?: return ResolveOutcome.Done
        peerStateDao.clearPending(bookUrl, account.peerId)
        return ResolveOutcome.Done
    }

    override suspend fun refreshUnresolved() {
        val account = account() ?: return
        reporting.reportUnresolved(peerStateDao.countPending(account.peerId))
    }

    override suspend fun identity(): SyncIdentity? {
        val account = account() ?: return null
        // Every book here can be named to this server, by its hashes if
        // not by a catalog id, so nothing is ever stranded.
        return SyncIdentity(login = account.login, strandedBooks = 0)
    }

    // -- The account ------------------------------------------------------

    /**
     * The connected liseur-sync account, as a sync run saw it.
     *
     * Read once from `remote_server` and carried through the run, so a
     * sign-out landing mid-run cannot split it between two accounts.
     * Every write checks the row again, in the same transaction.
     */
    private class Account(
        val serverId: Long,
        val baseUrl: String,
        val credentials: RemoteCredentials,
        /** The key this account's per-book agreements are stored under. */
        val peerId: String,
        /** The server's own name for this device, when it said one. */
        val deviceId: String?,
        /** The local connection stamp used to reject replies from before a restore. */
        val connectionStamp: Long,
        /**
         * This device, as this device knows itself.
         *
         * Part of every op id, so that two phones sitting at the same
         * revision of the same book do not name the same op and silence
         * each other. It is the local identity rather than the server's
         * precisely so that it exists before the server has said
         * anything.
         */
        val deviceKey: String,
        /** How far through the op log this device has reconciled. */
        val cursorSeq: Long,
        /** Who is signed in, for telling accounts apart in the UI. */
        val login: String,
        /** The whole row's identity stamp, for the mid-run change guard. */
        val accountKey: String,
    )

    /**
     * The connected account, or null when there is none or it is not
     * liseur-sync's.
     *
     * A row whose token cannot be read back — a backup restored onto
     * another phone — reports as [PositionSyncStatus.Unavailable] only
     * from [run]; the quieter callers simply answer "not synced".
     */
    private suspend fun server(serverId: Long = RemoteServer.SINGLE_ID): RemoteServer? =
        serverDao.get(serverId)?.takeIf { it.kind == ServerKind.LISEUR_SYNC }

    private suspend fun account(): Account? {
        val server = server() ?: return null
        return account(server)
    }

    private suspend fun account(server: RemoteServer): Account? {
        val credentials = server.credentials ?: return null
        return Account(
            serverId = server.id,
            baseUrl = server.baseUrl,
            credentials = credentials,
            peerId = server.accountKey,
            deviceId = server.accountId,
            connectionStamp = server.addedAt,
            deviceKey = deviceKey(),
            cursorSeq = server.syncCursorSeq,
            login = server.username?.takeIf { it.isNotBlank() } ?: "liseur-sync",
            accountKey = server.accountKey,
        )
    }

    // -- The run ----------------------------------------------------------

    private suspend fun run(book: String?, progressOnly: Boolean = false): SyncOutcome {
        val server = server() ?: run {
            reporting.report(PositionSyncStatus.Idle)
            return SyncOutcome.NotApplicable
        }
        val credentials = server.credentials ?: run {
            // The token cannot be read back: a database restored onto
            // another phone arrives with ciphertext this Keystore cannot
            // open, and there is nothing to do about it here.
            reporting.report(PositionSyncStatus.Unavailable)
            return SyncOutcome.NotApplicable
        }
        if (!networkAvailability.isAvailable()) {
            reporting.report(PositionSyncStatus.Failed(SyncFailure.Offline))
            return SyncOutcome.Failure(SyncFailure.Offline)
        }
        val account = Account(
            serverId = server.id,
            baseUrl = server.baseUrl,
            credentials = credentials,
            peerId = server.accountKey,
            deviceId = server.accountId,
            connectionStamp = server.addedAt,
            deviceKey = deviceKey(),
            cursorSeq = server.syncCursorSeq,
            login = server.username?.takeIf { it.isNotBlank() } ?: "liseur-sync",
            accountKey = server.accountKey,
        )

        reporting.report(PositionSyncStatus.Syncing)

        // Settings first: lightweight and best-effort. A failure here
        // never blocks positions or annotations.
        //
        // Only on a full sync. Settings belong to the device rather
        // than to a book, so a book-scoped run has nothing to say about
        // them — and
        // those runs fire from the reader on every annotation edit and
        // position disagreement, which is precisely when a book is on
        // screen to be reflowed.
        if (book == null) {
            try {
                settingsSync?.sync(
                    accountKey = account.accountKey,
                    baseUrl = account.baseUrl,
                    credentials = account.credentials,
                    canApplyReaderSettings = { !readerIsOpen() },
                    stillConnected = { sameAccount(account) },
                    deviceId = account.deviceId,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Settings sync failed, continuing: ${e.message}")
            }
        }

        val books = if (book == null) {
            bookDao.allOnce()
        } else {
            listOfNotNull(bookDao.getByUrl(book))
        }

        val trouble = Trouble()

        // Names first: an op is about a work id, so a book with no name
        // can neither receive what arrived nor send what is owed.
        val named = name(account, books, single = book != null, trouble)
        val aliases = named.aliases

        /**
         * Gives up when the server has stopped answering.
         *
         * Each remaining stage waits out its own connect timeout for
         * nothing, so the run ends here and the next scheduled one finds
         * the network back. This reads the network verdict rather than
         * the first failure: a book the server refused says nothing
         * about whether the server is still there.
         */
        fun giveUp(): SyncOutcome? {
            val reason = trouble.unreachable ?: return null
            Log.i(TAG, "Stopping the run early: ${reason.label}")
            reporting.report(PositionSyncStatus.Failed(reason))
            return SyncOutcome.Failure(reason)
        }

        giveUp()?.let { return it }

        val caughtUp = pull(account, trouble)

        var pulled = 0
        val pushes = mutableListOf<PendingPush>()
        // A later page may carry an own echo superseding the pending remote position
        if (caughtUp && aliases.isNotEmpty()) {
            val candidates = if (book == null) progressDao.positionSyncCandidates(account.peerId).toSet() else setOf(book)
            for (candidate in aliases) {
                if (candidate.first.url !in candidates) continue
                when (val outcome = reconcile(account, candidate)) {
                    is Reconciled.Pulled -> {
                        pulled++
                        pendingPeak(account, candidate.first.url, candidate.second)?.let(pushes::add)
                    }
                    is Reconciled.Owed -> pushes += outcome.push
                    Reconciled.Nothing ->
                        pendingPeak(account, candidate.first.url, candidate.second)?.let(pushes::add)
                    // A page turn landed under this book's pass, so nothing
                    // it decided can be sent or settled. It stays owed for
                    // the next run, which reads the row as it now stands.
                    Reconciled.Abandoned -> continue
                }
                owedStatus(account, candidate.first.url, candidate.second)?.let(pushes::add)
            }
        }

        // Books whose name was refreshed after the server disowned it,
        // once each. A second refusal for the same book in the same run
        // is left for the next scheduled sync rather than chased.
        val recovered = mutableSetOf<String>()

        // The later stages are skipped rather than returned from, so
        // that whatever the run did manage is still counted and
        // reported. Each is dropped once the server has gone quiet, for
        // the same reason the run gives up above.
        val pushed = if (trouble.unreachable == null) {
            push(account, pushes, recovered, trouble)
        } else {
            0
        }

        // A page turn only owes reading state. Edits, opening, closing and
        // full syncs still run the other passes, each of which can hit the network.
        fun canSyncExtras() = !progressOnly && trouble.unreachable == null

        // After the positions, because where the reader is now matters
        // more than how long they took to get there, and a run cut short
        // by a dead network should have spent what it had on the former.
        if (canSyncExtras()) {
            uploadSessions(account, recovered, trouble)
        }

        // Highlights last (ADR-0028). They are the least urgent of the
        // three — a mark nobody is looking at can wait a run — and they
        // are the only one that benefits from the names the stages above
        // have just been fixing.
        val marked = if (canSyncExtras()) {
            syncAnnotations(account, server.annotationCursorSeq, book, trouble)
        } else {
            0
        }

        var moreEvaluations = false
        if (canSyncExtras()) {
            try {
                moreEvaluations = timedStage("evaluations") { evaluations?.sync(server, book) == true }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                trouble.failed(e, reasonFor(e))
            } catch (e: Exception) {
                Log.w(TAG, "Evaluation sync failed: ${e.javaClass.simpleName}")
            }
        }

        var moreMetadataOverrides = false
        if (canSyncExtras()) {
            try {
                moreMetadataOverrides = timedStage("metadata") { metadataOverrides?.sync(server, book) == true }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                trouble.failed(e, reasonFor(e))
            } catch (e: Exception) {
                Log.w(TAG, "Metadata override sync failed: ${e.javaClass.simpleName}")
            }
        }

        var moreVocabulary = false
        if (book == null && trouble.unreachable == null) {
            try {
                moreVocabulary = vocabulary?.sync(server) == true
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                trouble.failed(e, reasonFor(e))
            } catch (e: Exception) {
                Log.w(TAG, "Vocabulary sync failed: ${e.javaClass.simpleName}")
            }
        }

        // The sentence translation cache after them (ADR-0052): a cached
        // sentence can wait a run like a mark can, and it asks nothing of
        // the names the stages above fixed — it only uses them.
        val translated = if (canSyncExtras()) {
            timedStage("translations") { syncTranslations(account, book, trouble) }
        } else {
            0
        }

        // A server that went quiet outranks anything it managed to say
        // earlier. The first failure may well be a 404 on one book, which
        // is nobody's fault and not worth retrying; if the connection then
        // died with positions still unsent, reporting that 404 would tell
        // WorkManager there is nothing to come back for.
        val firstFailure = trouble.unreachable ?: trouble.first
        val at = now()
        reporting.report(
            SyncReport(
                at = at,
                pulled = pulled,
                pushed = pushed,
                // Counted from disk: a disagreement outlives the run that
                // found it, and a restart must not make it look settled.
                unresolved = peerStateDao.countPending(account.peerId),
            ),
        )

        return if (firstFailure == null) {
            // A fresh stamp would hold off the foreground sync that finishes the catch-up
            val allCaughtUp = caughtUp && !moreEvaluations && !moreMetadataOverrides && !moreVocabulary
            if (allCaughtUp && !progressOnly) forAccount(account) { serverDao.setPositionSyncedAt(at, account.serverId) }
            reporting.report(PositionSyncStatus.Synced(at))
            if (allCaughtUp) named.outcome() else SyncOutcome.Incomplete
        } else {
            Log.i(TAG, "Some positions did not settle: ${firstFailure.label}")
            reporting.report(PositionSyncStatus.Failed(firstFailure))
            when {
                // A refusal that will still be a refusal in an hour
                // must not take the rest of the library down with it.
                // One stale book among six hundred is exactly the
                // shape of this: nothing is going to come of retrying
                // it, and the other five hundred and ninety-nine are
                // still owed a name. The reader has already been told
                // what failed — that is the report just above, not the
                // outcome — so carrying on costs them nothing.
                !firstFailure.worthRetrying && named.owing > 0 && named.done > 0 ->
                    SyncOutcome.Incomplete

                pulled > 0 || pushed > 0 || marked > 0 || translated > 0 -> SyncOutcome.Partial(firstFailure)
                else -> SyncOutcome.Failure(firstFailure)
            }
        }
    }

    /**
     * Runs the annotation pass, if this build wired one.
     *
     * Its trouble is folded into the run's, so a server that stops
     * answering here still cuts the run short and still tells
     * WorkManager to come back — but a highlight the server refused
     * never fails a position sync that worked. What it asks for in
     * return is a re-resolve: an annotation refused for naming a work
     * the server does not hold is the same stale name the op log
     * recovers from, and the cure is to forget it and let the next run
     * ask afresh.
     */
    private suspend fun syncAnnotations(
        account: Account,
        cursorSeq: Long,
        book: String?,
        trouble: Trouble,
    ): Int {
        val pass = annotations ?: return 0
        val outcome = pass.sync(
            LiseurSyncAnnotations.Peer(
                baseUrl = account.baseUrl,
                credentials = account.credentials,
                peerId = account.peerId,
                accountKey = account.accountKey,
                cursorSeq = cursorSeq,
            ),
            book = book,
        )
        for ((bookUrl, staleWorkId) in outcome.reresolve) {
            // Against the id it was actually refused under. Reading the
            // name back here and deleting whatever it says would throw
            // away a good one, since the pass itself may already have
            // repaired it.
            forAccount(account) {
                identityDao.deleteAliasIfStale(bookUrl, account.peerId, staleWorkId)
            }
        }
        outcome.failure?.let { trouble.refused(it) }
        outcome.unreachable?.let { trouble.refused(it) }
        return outcome.pulled + outcome.pushed
    }

    /**
     * Runs the sentence translation pass, if this build wired one.
     *
     * Folded into the run's trouble like the annotation pass: a server
     * that stops answering here still cuts the run short, while a
     * translation the server refused never fails a position sync that
     * worked. The re-resolve it asks for is the same stale work name
     * everything else recovers from.
     *
     * Storage failures are contained rather than propagated: the
     * cache's own contract makes every one of them a miss or a skipped
     * save, so a corrupt or full `translations.db` is a cache that
     * stops helping, not a reason to fail the positions and marks the
     * same run already did. The class is logged and nothing else: the
     * message of a store failure can quote what was being written,
     * and a sentence is the one thing this feature never says out
     * loud.
     */
    private suspend fun syncTranslations(
        account: Account,
        book: String?,
        trouble: Trouble,
    ): Int {
        val pass = translations ?: return 0
        return try {
            val outcome = pass.sync(
                LiseurSyncTranslations.Peer(
                    baseUrl = account.baseUrl,
                    credentials = account.credentials,
                    peerId = account.peerId,
                    accountKey = account.accountKey,
                ),
                book = book,
            )
            // The pass's own verdict reaches the run's trouble first:
            // it does not depend on the re-resolution below, and a
            // storage failure in that loop must not swallow a server
            // that went quiet.
            outcome.failure?.let { trouble.refused(it) }
            outcome.unreachable?.let { trouble.refused(it) }
            for ((bookUrl, staleWorkId) in outcome.reresolve) {
                forAccount(account) {
                    identityDao.deleteAliasIfStale(bookUrl, account.peerId, staleWorkId)
                }
            }
            outcome.pulled + outcome.pushed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Translation sync failed, continuing: ${e.javaClass.simpleName}")
            0
        }
    }

    /**
     * What went wrong over a run, and whether the server stopped
     * answering at all.
     *
     * The two are worth telling apart. [first] is what the run reports,
     * because the earliest thing to go wrong usually explains the rest.
     * [unreachable] decides whether there is any point carrying on:
     * every further request to a server whose packets go nowhere waits
     * out a whole connect timeout and comes back knowing nothing, and a
     * reader opening a book is waiting on this run to let go of its
     * turn. A refusal is not that — it says something about the one
     * book, and the next question is still worth asking.
     */
    private class Trouble {
        var first: SyncFailure? = null
            private set

        var unreachable: SyncFailure? = null
            private set

        /** Notes something the server said itself. */
        fun refused(reason: SyncFailure) {
            first = first ?: reason
        }

        /** Notes a call that failed, and whether it ever got an answer. */
        fun failed(cause: IOException, reason: SyncFailure) {
            first = first ?: reason
            if (!cause.serverAnswered()) unreachable = unreachable ?: reason
        }
    }

    /**
     * Makes sure the books of interest have a name on this server.
     *
     * Resolving costs a request, and for a book this server does not
     * catalog it also costs reading the whole file to hash it. So the
     * two are rationed apart: a full run hashes only a handful of files,
     * newest reading first, and the rest catch up over the following
     * runs — while a book the server already holds is named freely,
     * since the server reads the identifiers off its own record and
     * nothing here has to be opened.
     *
     * That distinction is what lets a fresh device finish. Every book on
     * one connected to liseur-sync came from its catalog, and rationing
     * those to a handful a run is what made the shelf arrive in batches.
     * Where the server takes a batch resolve, they cost one request
     * between them and the ration never comes into it.
     *
     * Asking about one book on purpose resolves that book whatever it
     * costs, because somebody is waiting.
     */
    private suspend fun name(
        account: Account,
        books: List<Book>,
        single: Boolean,
        trouble: Trouble,
    ): Named {
        // Name the catalog in one request first, where the server can.
        // What comes back is filed as aliases and laid over the ones
        // already read, so the pass below finds them there and spends
        // nothing on them; a server too old to have the route leaves it
        // to do exactly what it did before, one book at a time out of
        // the budget.
        val onFile = identityDao.aliasesFor(account.peerId).associateBy { it.bookUrl }
        val known = if (single) {
            onFile
        } else {
            onFile + works.prefetchCatalog(
                books,
                onFile,
                account.peerId,
                account.baseUrl,
                account.credentials,
            )
        }
        // A book whose question is already on file. That question may be
        // filed on its own, as an ambiguity, or as a name the server was
        // not sure enough of to use — either way the reader has already
        // been asked, and asking again is not getting anywhere. Read
        // after the batch, never before: naming a book clears the
        // ambiguity that stood against it, and a cleared one still in
        // this set would send the book to the back of the queue for a
        // question nobody is being asked any more.
        val asked = buildSet {
            identityDao.ambiguitiesFor(account.peerId).mapTo(this) { it.bookUrl }
            known.values.filter { it.awaitingAnswer }.mapTo(this) { it.bookUrl }
        }
        val out = mutableListOf<Pair<Book, WorkAlias>>()
        // Books that have just been given a name and have yet to be told
        // where they stand. Collected rather than asked about one at a
        // time: on a fresh device that is every book in the library, and
        // one request can answer for all of them.
        val owed = mutableListOf<Pair<Book, WorkAlias>>()
        var files = if (single) books.size else MAX_FILE_RESOLVES_PER_RUN
        var catalogued = if (single) books.size else MAX_CATALOG_RESOLVES_PER_RUN
        var deferred = 0
        var fresh = 0

        /** Notes why something could not be had, and whether it was the network. */
        fun note(cause: IOException?) {
            val reason = cause?.let(::reasonFor) ?: return
            trouble.failed(cause, reason)
        }

        /**
         * Whether there is still room to ask about [book], spending it
         * if so. Which purse it comes out of is the file's: hashing one
         * is the cost worth rationing, and a catalog book has none.
         */
        fun afford(book: Book): Boolean {
            val catalog = works.catalogIdOf(book) != null
            val left = if (catalog) catalogued else files
            if (left <= 0) {
                deferred++
                return false
            }
            if (catalog) catalogued-- else files--
            return true
        }

        // Newest reading first, wherever it was done. Before there was a
        // read time to sort on this used the last time the book was
        // opened here, which on a fresh device is null for every book —
        // so the promise of "newest first" was really title order.
        val readAt = progressDao.readAtOnce().associate { it.bookUrl to it.readAt }
        // A book the server has already failed to place goes last. It
        // is still worth asking about — another device may have named
        // it since — but not out of the same purse as a book nobody has
        // asked about at all, or a library with more open questions than
        // budget would spend every run repeating them and never reach
        // the books behind them.
        val ordered = books.sortedWith(
            compareBy<Book> { it.url in asked }
                .thenByDescending { maxOf(readAt[it.url] ?: 0, it.lastOpenedAt ?: 0) },
        )
        for (candidate in ordered) {
            if (trouble.unreachable != null) break
            val cached = known[candidate.url]
            if (cached != null && cached.usable) {
                var alias = cached
                // A name that predates the catalog-id identifier owes
                // the server one re-resolve, so the next fresh install
                // can match on the catalog entry instead of asking the
                // reader. Failing is fine: the cached name still works,
                // and the debt stands until it is paid.
                if (works.owesSource(cached, candidate) && afford(candidate)) {
                    val refreshed =
                        works.resolve(candidate, account.peerId, account.baseUrl, account.credentials)
                    if (refreshed is WorkResolution.Named) {
                        alias = refreshed.alias
                        // Paying that debt is getting somewhere, and it
                        // can only be paid once: the next run finds
                        // nothing owed and asks nothing. A re-resolve
                        // that left the debt standing is not, or a
                        // server that keeps saying no would look like
                        // progress for ever.
                        if (!works.owesSource(alias, candidate)) fresh++
                    } else {
                        note((refreshed as? WorkResolution.Unresolved)?.cause)
                    }
                }
                out += candidate to alias
                // A name that arrived without the one-off question —
                // a doubtful match confirmed by hand — still owes
                // it: whatever the server heard before the name was
                // usable is behind the cursor.
                if (!alias.seeded) owed += candidate to alias
                continue
            }
            // A guess the file or the catalog id could settle is worth
            // asking about again; any other unusable alias has asked
            // its question and waits for the answer.
            if (cached != null && !works.retryable(cached, candidate)) continue
            if (!afford(candidate)) continue
            when (
                val resolved =
                    works.resolve(candidate, account.peerId, account.baseUrl, account.credentials)
            ) {
                is WorkResolution.Named -> {
                    out += candidate to resolved.alias
                    fresh++
                    // Everything that happened to this book before it had
                    // a name is behind the cursor, so it has to be asked
                    // for outright rather than waited for.
                    owed += candidate to resolved.alias
                }

                // Not a name, but an answer, and one that is written
                // down — as an alias awaiting confirmation, or as an
                // ambiguity: the reader is now being asked about this
                // book rather than nothing being known about it. That
                // counts as getting somewhere the *first* time it
                // happens and never again. A question this run merely
                // repeated leaves the next run facing exactly what this
                // one faced, and calling that progress is how a chain
                // of runs would never end.
                is WorkResolution.NeedsConfirming, is WorkResolution.Ambiguous ->
                    if (cached == null && candidate.url !in asked) fresh++
                is WorkResolution.Unresolved -> note(resolved.cause)
            }
        }
        val seeded = seedAll(account, owed, single, trouble)
        return Named(
            aliases = out,
            done = fresh + seeded.done,
            owing = deferred + seeded.owing,
        )
    }

    /**
     * What a naming pass managed, and what it left for the next one.
     *
     * Together these are what let a fresh connection finish by itself.
     * [owing] is what is still to do — a book with no name, or one named
     * but not yet told where it stands; either leaves the shelf
     * incomplete. [done] is what this run actually got through, and
     * requiring it is what makes the chain stop: a run that achieved
     * nothing would only achieve nothing again, however much is owed.
     *
     * Both count work finished rather than work attempted, so a step
     * that keeps failing cannot pass for progress.
     */
    private data class Named(
        val aliases: List<Pair<Book, WorkAlias>>,
        val done: Int,
        val owing: Int,
    ) {
        /**
         * Whether a run that went well has reason to ask for another.
         *
         * Both halves matter. Something owed without anything done
         * would be a run repeating itself for as long as the phone is
         * on; something done without anything owed is simply finished.
         */
        fun outcome(): SyncOutcome =
            if (owing > 0 && done > 0) SyncOutcome.Incomplete else SyncOutcome.Success
    }

    /** What a seeding pass got through, and what it left owed. */
    private data class Seeded(val done: Int, val owing: Int)

    /** What the account's heads answered, and what it answered unreadably. */
    private data class Heads(
        val newest: Map<String, SyncOp>,
        /** The newest status act per work, kept beside the position. */
        val newestStatus: Map<String, SyncOp>,
        val unreadable: Set<String>,
    )

    /**
     * Tells every newly named book where it stands.
     *
     * `GET /v1/heads` answers for the whole account at once — the newest
     * position per work — which is exactly the shape of this question
     * when a fresh device has just named its entire library. Asking per
     * book instead would be one request each, and the run would be
     * rationed all over again by a limit that was only ever about
     * hashing files.
     *
     * The cursor is deliberately not moved. A seed is not a pull: the
     * snapshot the heads were read from says nothing about the pages
     * this device has reconciled, and the cursor only ever advances in
     * the transaction that writes the page it covers.
     *
     * Falling back to the per-book route matters for a server too old to
     * have heads and for the single-book run, where one answer is all
     * that is wanted and somebody is waiting for it.
     */
    private suspend fun seedAll(
        account: Account,
        owed: List<Pair<Book, WorkAlias>>,
        single: Boolean,
        trouble: Trouble,
    ): Seeded {
        if (owed.isEmpty()) return Seeded(done = 0, owing = 0)
        if (trouble.unreachable != null) return Seeded(done = 0, owing = owed.size)

        if (!single && owed.size > 1) {
            val heads = try {
                headOps(account)
            } catch (e: IOException) {
                Log.i(TAG, "Could not read the account's heads; seeding one by one", e)
                // Not handed to Trouble as a failure: the per-book route
                // below is about to ask the same question, and its
                // answer is the one worth reporting.
                null
            }
            if (heads != null) {
                // A work whose newest record could not be read is asked
                // about on its own below. Heads carries only the newest,
                // and an older op behind an unreadable one may still
                // hold a position this device can use — which is the
                // window the per-book route already scans. Sealing an
                // empty answer over one of those would lose a reading
                // that was there to be had, and `markSeeded` is not
                // asked twice.
                val (doubtful, plain) = owed.partition { (_, alias) ->
                    alias.workId in heads.unreadable
                }
                forAccount(account) {
                    for ((book, alias) in plain) {
                        heads.newest[alias.workId]?.let { land(account, book.url, it) }
                        heads.newestStatus[alias.workId]?.let {
                            // An act that names no device is nobody's
                            // echo: a choice this device has no name on
                            // is still news, exactly as it is when a
                            // single book is seeded or previewed.
                            if (it.shouldLandStatus(account)) {
                                land(account, book.url, it)
                            }
                        }
                        // An empty answer is still an answer, exactly as
                        // it is for a single seed: the server has heard
                        // nothing about this work.
                        identityDao.markSeeded(book.url, account.peerId)
                    }
                }
                if (doubtful.isEmpty()) return Seeded(done = owed.size, owing = 0)
                val rest = seedEach(account, doubtful, single, trouble)
                return Seeded(done = plain.size + rest.done, owing = rest.owing)
            }
        }

        return seedEach(account, owed, single, trouble)
    }

    /**
     * Tells newly named books where they stand, one request each.
     *
     * The route for a server too old to have heads, for the single-book
     * run where somebody is waiting on one answer, and for the work
     * whose head came back unreadable — that last one because this asks
     * for a window of ops rather than only the newest, and so can find
     * a position behind a record this device cannot read.
     */
    private suspend fun seedEach(
        account: Account,
        owed: List<Pair<Book, WorkAlias>>,
        single: Boolean,
        trouble: Trouble,
    ): Seeded {
        // One at a time, and rationed, because each is a request. What
        // is left over is owed rather than forgotten: a book that has a
        // name but has never asked where it stands will not find out
        // from the delta pull, whose cursor has long since passed the
        // answer.
        var done = 0
        var budget = if (single) owed.size else MAX_SEEDS_PER_RUN
        for ((index, entry) in owed.withIndex()) {
            val (book, alias) = entry
            if (trouble.unreachable != null || budget-- <= 0) {
                return Seeded(done = done, owing = owed.size - index)
            }
            val failure = seed(account, book, alias)
            if (failure == null) done++ else trouble.failed(failure, reasonFor(failure))
        }
        return Seeded(done = done, owing = owed.size - done)
    }

    /**
     * The newest position the account holds for each of its works, and
     * the works whose newest record could not be read.
     *
     * Those are kept apart rather than dropped. Heads answers with the
     * newest op per work and device, so a work whose head is unreadable
     * has nothing left in this answer to fall back on, and treating it
     * as "the server has heard nothing" would seal an empty seed over a
     * position an older op still holds.
     */
    private suspend fun headOps(account: Account): Heads {
        val response = http.get(LiseurSyncApi.heads(account.baseUrl), account.credentials)
        observeResponse(account, response)
        val array = response.optJSONArray("ops")
        val newest = mutableMapOf<String, SyncOp>()
        // A status act is one of the newest ops per work and device too,
        // so the snapshot carries both kinds and neither may stand in
        // for the other.
        val newestStatus = mutableMapOf<String, SyncOp>()
        val unreadable = mutableSetOf<String>()
        for (index in 0 until (array?.length() ?: 0)) {
            val json = array?.optJSONObject(index) ?: continue
            val op = SyncOps.fromJson(json)
            if (op == null) {
                // The work is named at the top of the record, so which
                // book to ask about again is known even when the
                // position inside it is not.
                json.optString("work_id").takeIf { it.isNotEmpty() }?.let(unreadable::add)
                continue
            }
            val held = if (op.isStatus) newestStatus[op.workId] else newest[op.workId]
            if (held == null || op.seq > held.seq) {
                if (op.isStatus) newestStatus[op.workId] = op else newest[op.workId] = op
            }
        }
        return Heads(newest = newest, newestStatus = newestStatus, unreadable = unreadable)
    }

    /**
     * Fetches where a newly named book stands, once.
     *
     * Everything the server knows about it happened before this device
     * had a name for it, which means it sits behind the cursor and the
     * ordinary delta pull will never mention it. Without this, a book
     * read on another phone and then added here would stay at page one
     * until somebody happened to read it on the other phone again.
     */
    private suspend fun seed(
        account: Account,
        book: Book,
        alias: WorkAlias,
    ): IOException? {
        val window = try {
            latestWindow(account, alias.workId)
        } catch (e: IOException) {
            // Not marked seeded: the question was asked and never
            // answered, so it is still owed. Handed back rather than
            // only logged, because a seed costs the same connect
            // timeout a resolve does and the caller is counting them.
            Log.i(TAG, "Could not fetch a newly named book's position", e)
            return e
        }
        forAccount(account) {
            window.op?.let { land(account, book.url, it) }
            window.status?.let {
                if (it.shouldLandStatus(account)) land(account, book.url, it)
            }
            // An empty answer is still an answer: the server has heard
            // nothing about this book, and there is nothing to recover.
            identityDao.markSeeded(book.url, account.peerId)
        }
        return null
    }

    /**
     * Reads everything that has happened since the cursor.
     *
     * Each page is written and the cursor advanced in one transaction:
     * a cursor that moved past a page whose contents were lost is
     * reading nobody will ever see again, and unlike everything else
     * here it cannot be asked for a second time.
     */
    private suspend fun pull(account: Account, trouble: Trouble): Boolean {
        var cursor = account.cursorSeq
        var guard = MAX_PAGES
        while (guard-- > 0) {
            if (!sameAccount(account)) return false
            val page = try {
                http.get(
                    LiseurSyncApi.changes(account.baseUrl, since = cursor, limit = PAGE),
                    account.credentials,
                    expected = setOf(LiseurSyncHttp.GONE),
                )
            } catch (gone: LiseurSyncRejection) {
                return resync(account, trouble)
            } catch (e: IOException) {
                Log.i(TAG, "Could not read what changed", e)
                trouble.failed(e, reasonFor(e))
                return false
            }

            val items = feed(page.optJSONArray("ops"))
            val highWater = page.optLong("high_water", cursor)
            val next = items.maxOfOrNull { it.seq }?.coerceAtLeast(cursor) ?: highWater

            // Forgetting appends no op, so the floor only travels here.
            forAccount(account) { learnFloors(account, page, workId = null) }
            apply(account, items.mapNotNull(SyncFeedItem::op), next)
            cursor = next

            if (!page.optBoolean("has_more", false)) return true
        }
        // A server that always says there is more would otherwise keep
        // this run going forever. Stopping is safe: the cursor is
        // durable and the next run carries on from it.
        Log.i(TAG, "Stopped reading changes after $MAX_PAGES pages")
        return false
    }

    /**
     * Rebuilds from the server's snapshot after the cursor fell too far
     * behind.
     *
     * The server compacts its log, and a device that has been away long
     * enough is told its cursor is worthless rather than being handed a
     * partial history. The snapshot is the newest position per book and
     * per device, which is exactly the baseline to start again from.
     */
    private suspend fun resync(account: Account, trouble: Trouble): Boolean {
        Log.i(TAG, "The cursor fell behind the server's horizon; starting from a snapshot")
        val snapshot = try {
            http.get(LiseurSyncApi.url(account.baseUrl, LiseurSyncApi.HEADS), account.credentials)
        } catch (e: IOException) {
            trouble.failed(e, reasonFor(e))
            return false
        }
        forAccount(account) { learnFloors(account, snapshot, workId = null) }
        apply(
            account,
            feed(snapshot.optJSONArray("ops")).mapNotNull(SyncFeedItem::op),
            snapshot.optLong("snapshot_seq"),
            feed(snapshot.optJSONArray("furthest")).mapNotNull(SyncFeedItem::op),
            completeFurthest(snapshot),
        )
        return true
    }

    /** Lands a page and moves the cursor, together or not at all. */
    private suspend fun apply(
        account: Account, ops: List<SyncOp>, cursor: Long, historical: List<SyncOp> = emptyList(),
        authoritative: Boolean = false,
    ) {
        inTransaction {
            if (!sameAccount(account)) return@inTransaction
            if (authoritative) furthestDao?.deleteObservations(account.peerId)
            ops.forEach { observe(account, it) }
            historical.forEach { observe(account, it, retained = true) }
            val byWork = identityDao.aliasesFor(account.peerId).filter { it.usable }.groupBy { it.workId }
            for (op in newest(ops, status = false)) {
                for (alias in byWork[op.workId].orEmpty()) {
                    if (op.deviceId != null && op.deviceId == account.deviceId) {
                        val pending = peerStateDao.get(alias.bookUrl, account.peerId)
                        val keepPending = if (pending?.pendingSeq != null) {
                            pending.pendingSeq >= op.seq
                        } else {
                            // Pending since before pending_seq existed: only its client time orders it
                            pending?.hasPending == true && (
                                pending.pendingProgression == op.progression &&
                                    pending.pendingLocatorJson == op.locatorJson &&
                                    pending.pendingEditionSha == op.editionSha &&
                                    pending.pendingUpdatedAt == op.clientTs.takeIf { it > 0 } ||
                                    op.clientTs > 0 && (pending.pendingUpdatedAt ?: 0) > op.clientTs
                                )
                        }
                        if (!keepPending) peerStateDao.clearPending(alias.bookUrl, account.peerId)
                    } else {
                        land(account, alias.bookUrl, op)
                    }
                }
            }
            // The status slot is a debt of its own: a page and a choice
            // arriving in the same page of the feed are both kept, and
            // neither stands in for the other.
            for (op in newest(ops, status = true)) {
                for (alias in byWork[op.workId].orEmpty()) {
                    if (!op.shouldLandStatus(account)) {
                        val pending = peerStateDao.get(alias.bookUrl, account.peerId)
                        // An equal-sequence pending act may have become readable after an upgrade
                        if (pending?.pendingStatusSeq == null ||
                            pending.pendingStatusSeq < op.seq
                        ) {
                            peerStateDao.clearPendingStatus(alias.bookUrl, account.peerId)
                        }
                    } else {
                        land(account, alias.bookUrl, op)
                    }
                }
            }
            serverDao.setSyncCursor(cursor, account.serverId)
        }
    }

    /** The newest op of one kind per work: the two kinds never compete. */
    private fun newest(ops: List<SyncOp>, status: Boolean): List<SyncOp> =
        ops.filter { it.isStatus == status }
            .groupBy(SyncOp::workId)
            .mapNotNull { (_, candidates) -> candidates.maxByOrNull(SyncOp::seq) }

    // Keep unknown choices sent by this device for a version that can adopt them
    private fun SyncOp.shouldLandStatus(account: Account): Boolean =
        rawReadingStatus != null || deviceId == null || deviceId != account.deviceId

    private suspend fun land(account: Account, bookUrl: String, op: SyncOp) {
        observe(account, op)
        val readingStatus = op.rawReadingStatus ?: op.readingStatus?.wireName
        if (readingStatus != null) {
            // A status act is not a move, so its progression is not
            // landed as one: the sender's place is theirs, not ours
            val pending = peerStateDao.get(bookUrl, account.peerId)
            if (pending?.pendingStatusSeq != null && pending.pendingStatusSeq > op.seq) return
            peerStateDao.persistPendingStatus(
                bookUrl = bookUrl,
                peerId = account.peerId,
                choice = readingStatus,
                remoteUpdatedAt = op.clientTs.takeIf { it > 0 },
                seq = op.seq,
            )
            return
        }
        val pending = peerStateDao.get(bookUrl, account.peerId)
        if (pending?.pendingSeq != null && pending.pendingSeq > op.seq) return
        peerStateDao.persistPending(
            bookUrl = bookUrl,
            peerId = account.peerId,
            progression = op.progression,
            status = readingStatusFor(op.progression, partialCoverage = op.partialCoverage).wireName,
            remoteUpdatedAt = op.clientTs.takeIf { it > 0 },
            locatorJson = op.locatorJson,
            editionSha = op.editionSha,
            seq = op.seq,
            coverage = op.coverage?.wireName,
        )
    }

    private val SyncOp.partialCoverage: Boolean
        get() = coverage == NarrativeCoverage.PARTIAL

    // -- Settling one book ------------------------------------------------

    private sealed interface Reconciled {
        data object Nothing : Reconciled
        data object Pulled : Reconciled
        data class Owed(val push: PendingPush) : Reconciled

        /**
         * The row moved under this pass, so nothing it read still
         * describes it. Nothing is settled: the book stays owed until a
         * run that reads the row it is working on.
         */
        data object Abandoned : Reconciled
    }

    /** A position this device owes the server, ready to be sent. */
    private data class PendingPush(
        val bookUrl: String,
        val alias: WorkAlias,
        val revision: Long,
        val op: SyncOp,
    )

    private suspend fun reconcile(
        account: Account,
        named: Pair<Book, WorkAlias>,
    ): Reconciled {
        val (book, alias) = named
        var stored = progressDao.get(book.url)
        val state = peerStateDao.get(book.url, account.peerId)
        val exactRemote = state?.exactLocatorFor(alias)
        val dirty = state?.isDirty(stored?.localRevision ?: 0)
            ?: ((stored?.localRevision ?: 0) > 0)

        val statusWaiting = state?.hasPendingStatusAct == true
        if (!needsReconciling(false, state?.hasPending == true || statusWaiting, dirty)) {
            return Reconciled.Nothing
        }

        // The explicit choice is weighed first and on its own: it is a
        // fact about the book, not about where the reader is, and
        // adopting one moves the row this re-reads below.
        val adopted = if (statusWaiting) {
            adoptWaitingStatus(
                account,
                book,
                stored,
                state,
                dirty,
            )
        } else {
            Reconciled.Nothing
        }
        // A page turned while the choice was being adopted. Every reading
        // this pass holds is now a reading of an older row, so it decides
        // nothing and settles nothing.
        if (adopted == Reconciled.Abandoned) return Reconciled.Abandoned
        val statusAdopted = adopted == Reconciled.Pulled
        if (statusAdopted) {
            val after = progressDao.get(book.url)
            // Adoption bumps the local revision exactly once. A larger
            // jump is a page turn that landed after the choice was
            // weighed, and acknowledging it here would mark an unsent
            // place as delivered.
            val expected = (stored?.localRevision ?: 0) + 1
            if (after != null && after.localRevision != expected) return Reconciled.Abandoned
            stored = after ?: stored
        }

        // Where the reader is and what they decided are two facts, and
        // this one comparison is about the place only: a choice rides in
        // its own slot above, so letting one colour the statuses here
        // would make a clean position look like a move.
        val agreedAnchor = state?.agreedLocatorJson
        val decision = reconcileReadingState(
            local = stored?.asReadingState(),
            remote = state?.pendingState(),
            baseline = state?.baseline(),
            localDirty = dirty,
            unreadResetUndelivered = stored?.hasPendingUnreadReset(state?.ackedRevision ?: 0) == true,
            localAtAgreedAnchor = ExactLocatorAnchor.agreement(stored?.locatorJson, agreedAnchor),
            remoteAtAgreedAnchor = ExactLocatorAnchor.agreement(exactRemote, agreedAnchor),
            exactPositionAgreement = ExactLocatorAnchor.agreement(
                stored?.locatorJson,
                exactRemote,
            ),
        )
        // The merge is decided on the exact anchor, which is the only
        // thing that can say two places are the same passage. What a
        // pull then *stores* is the ladder's answer, so a peer that
        // named only the chapter is still restored to it.
        val outcome = act(
            account,
            book,
            alias,
            stored,
            state,
            state?.restorableLocatorFor(alias),
            decision,
        )
        return if (statusAdopted && outcome == Reconciled.Nothing) Reconciled.Pulled else outcome
    }

    private suspend fun act(
        account: Account,
        book: Book,
        alias: WorkAlias,
        stored: ReadingProgress?,
        state: SyncPeerState?,
        restorableRemote: String?,
        decision: SyncDecision,
    ): Reconciled {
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
                        locatorJson = stored?.locatorJson,
                        progression = stored?.totalProgression,
                        status = stored?.positionStatus()?.wireName,
                        now = at,
                    )
                }
                return Reconciled.Nothing
            }

            is SyncDecision.Pull -> {
                // A pending position always carries the place it was
                // read at; a choice alone never lands as one.
                val progression = decision.state.progression ?: return Reconciled.Nothing
                val expected = stored?.localRevision ?: 0
                var applied = false
                forAccount(account) {
                    applied = progressDao.applyUnattendedPeerPull(
                        bookUrl = book.url,
                        expectedRevision = expected,
                        progression = progression,
                        status = decision.state.status.wireName,
                        now = at,
                        locatorJson = restorableRemote,
                        remoteUpdatedAt = state?.pendingUpdatedAt,
                        coverage = state?.pendingCoverage,
                    )
                    if (applied) {
                        peerStateDao.settle(
                            bookUrl = book.url,
                            peerId = account.peerId,
                            ackedRevision = expected + 1,
                            locatorJson = restorableRemote,
                            progression = progression,
                            status = decision.state.status.wireName,
                            now = at,
                        )
                    }
                }
                if (!applied) {
                    // A page was turned here while this was being
                    // decided, so it is a disagreement rather than a
                    // handover. What the server said stays on disk.
                    return Reconciled.Nothing
                }
                finishedState.refreshFromProgress(book.url)
                return Reconciled.Pulled
            }

            // A status arrives as a choice in its own slot and is
            // settled before this; there is nothing about a place to
            // decide here.
            is SyncDecision.AdoptStatus -> return Reconciled.Nothing


            is SyncDecision.Push -> {
                val revision = stored?.localRevision ?: return Reconciled.Nothing
                val progression = decision.state.progression ?: return Reconciled.Nothing
                return Reconciled.Owed(
                    PendingPush(
                        bookUrl = book.url,
                        alias = alias,
                        revision = revision,
                        op = SyncOp(
                            opId = SyncOps.opIdFor(account.deviceKey, alias.workId, revision),
                            workId = alias.workId,
                            editionSha = alias.editionSha,
                            // From the stored row, never from the clock:
                            // a retry has to produce the same payload or
                            // the server calls it a different op with a
                            // reused name.
                            clientTs = stored.updatedAt,
                            progression = progression.coerceIn(0.0, 1.0),
                            locatorJson = stored.locatorJson,
                            coverage = stored.narrativeCoverage,
                        ),
                    ),
                )
            }
        }
    }

    /**
     * Weighs the explicit choice a partner stated against this device's
     * own, adopting it when this device has nothing newer to say.
     *
     * An act made here and not yet delivered wins, whichever the two is
     * newer: it is appended afterwards, and the server orders acts by
     * `seq` (ADR-0066). The waiting act is therefore left on disk, to be
     * cleared by the pull that carries this device's own act back.
     */
    private suspend fun adoptWaitingStatus(
        account: Account,
        book: Book,
        stored: ReadingProgress?,
        state: SyncPeerState,
        hadPositionDebt: Boolean,
    ): Reconciled {
        val choice = state.pendingChoice() ?: return Reconciled.Nothing
        if (stored != null && !stored.statusRetired &&
            stored.statusRevision > state.ackedStatusRevision
        ) {
            return Reconciled.Nothing
        }
        return adopt(
            account,
            book,
            stored,
            choice.override,
            resolvedStatus(choice, stored),
            hadPositionDebt,
            finishedAt = state.pendingStatusUpdatedAt,
        )
    }

    /**
     * What a choice resolves to here. A withdrawal states nothing in
     * itself: the newest stored position and the coverage that came with
     * it decide again, never the act's own progression.
     */
    private fun resolvedStatus(choice: ReadingStatusChoice, stored: ReadingProgress?): ReadingStatus =
        when (choice) {
            ReadingStatusChoice.FINISHED -> ReadingStatus.FINISHED
            ReadingStatusChoice.UNREAD -> ReadingStatus.READY_TO_READ
            ReadingStatusChoice.WANT_TO_READ -> ReadingStatus.WANT_TO_READ
            ReadingStatusChoice.READING -> ReadingStatus.READING
            ReadingStatusChoice.PAUSED -> ReadingStatus.PAUSED
            ReadingStatusChoice.DID_NOT_FINISH -> ReadingStatus.DID_NOT_FINISH
            ReadingStatusChoice.AUTOMATIC ->
                readingStatusFor(
                    stored?.totalProgression,
                    FinishedOverride.NONE,
                    stored?.partialCoverage == true,
                )
        }

    /**
     * Writes a peer's status into the row as a choice of this device's
     * own.
     *
     * Written through the same guarded path a hand-made choice takes, so
     * "read at 0.4" survives: re-deriving it from the position afterwards
     * would undo it. The row is guarded on both counters: the status
     * revision, so a choice made here while this was being decided is what
     * stays, and the local revision, so a page turned meanwhile is not
     * acknowledged as if it had been weighed. A refusal for the latter
     * abandons the pass rather than settling it.
     */
    private suspend fun adopt(
        account: Account,
        book: Book,
        stored: ReadingProgress?,
        override: FinishedOverride,
        status: ReadingStatus,
        hadPositionDebt: Boolean,
        finishedAt: Long?,
    ): Reconciled {
        val expected = stored?.localRevision ?: 0
        var adopted = false
        var moved = false
        forAccount(account) {
            adopted = finishedState.adoptRemoteStatus(
                bookUrl = book.url,
                expectedStatusRevision = stored?.statusRevision ?: 0,
                account = account.peerId,
                override = override,
                status = status,
                finishedAt = finishedAt,
                expectedLocalRevision = expected,
                // A reset this device still owes the server is a position
                // debt: only its position acknowledgement may retire it.
                keepUnreadReset = true,
                // The peer is an accepted partner, so its act outranks the
                // library account that pulled the book before it.
                handOverOwnership = true,
            )
            if (adopted) {
                val after = progressDao.get(book.url)
                val settled = after?.statusRevision
                if (settled != null) {
                    peerStateDao.settleStatus(book.url, account.peerId, settled)
                }
                peerStateDao.clearPendingStatus(book.url, account.peerId)
                // Taking a status is not a move. What was clean stays
                // clean, and a book never opened here does not go on
                // owing a position it does not have.
                if (!hadPositionDebt && after != null) {
                    peerStateDao.settlePositionRevision(
                        book.url,
                        account.peerId,
                        after.localRevision,
                    )
                }
            } else {
                moved = (progressDao.get(book.url)?.localRevision ?: 0) != expected
            }
        }
        return when {
            adopted -> Reconciled.Pulled
            moved -> Reconciled.Abandoned
            else -> Reconciled.Nothing
        }
    }

    /**
     * Sends everything owed, in batches the server will accept.
     *
     * `duplicate` counts as success, and is the ordinary answer to a run
     * that was cut off after the server had already stored the op. That
     * is the whole reason the ids are derived rather than drawn.
     *
     * A batch the server refuses wholesale because it no longer holds
     * one of the works settles nothing: the stale name is refreshed and
     * the batch retried within the run, so a cleanup on the server side
     * never strands a position that was dirty when it happened.
     */
    private suspend fun push(
        account: Account,
        pushes: List<PendingPush>,
        recovered: MutableSet<String>,
        trouble: Trouble,
    ): Int {
        var pushed = 0
        val prepared = mutableListOf<PendingPush>()
        for (item in pushes) {
            if (!sameAccount(account)) return pushed
            if (item.op.isStatus) {
                prepared += item
                continue
            }
            val current = deliverPeak(account, item, trouble) ?: continue
            prepared += current
        }
        val queue = ArrayDeque(prepared.chunked(SyncOps.MAX_BATCH))
        var requests = 0
        while (queue.isNotEmpty()) {
            // A recovery in the middle of this may have discovered the
            // server has gone quiet. Retrying then costs another whole
            // connect timeout and learns nothing.
            if (trouble.unreachable != null) return pushed
            if (++requests > MAX_BATCH_REQUESTS) {
                trouble.refused(SyncFailure.ServerError(LiseurSyncHttp.BAD_REQUEST))
                return pushed
            }

            val batch = queue.removeFirst()
            rememberSent(account, batch)
            // A null answer means a recovery rebuilt the batch and it
            // goes back on the queue: nothing from the rejected request
            // is settled.
            val answer = try {
                if (!sameAccount(account)) return pushed
                http.post(
                    LiseurSyncApi.url(account.baseUrl, LiseurSyncApi.OPS),
                    account.credentials,
                    JSONObject().put(
                        "ops",
                        JSONArray().apply { batch.forEach { put(SyncOps.toJson(it.op)) } },
                    ),
                    expected = PUSH_REFUSALS,
                )
            } catch (rejection: LiseurSyncRejection) {
                when (val recovery = recoverPush(account, batch, rejection, recovered, trouble)) {
                    is PushRecovery.Retry -> {
                        recovery.batches.reversed()
                            .filter { it.isNotEmpty() }
                            .forEach(queue::addFirst)
                        null
                    }

                    PushRecovery.Exhausted -> {
                        trouble.refused(SyncFailure.StaleIdentity)
                        return pushed
                    }

                    PushRecovery.Ordinary -> {
                        Log.i(TAG, "The server refused a positions batch")
                        trouble.refused(SyncFailure.ServerError(rejection.code))
                        return pushed
                    }
                }
            } catch (e: IOException) {
                Log.i(TAG, "Could not send positions", e)
                trouble.failed(e, reasonFor(e))
                return pushed
            } ?: continue

            val statuses = statuses(answer, batch)
            for ((index, item) in batch.withIndex()) {
                when (val status = statuses[index]) {
                    in ACCEPTED -> {
                        pushed++
                        forAccount(account) {
                            if (item.op.isStatus) {
                                peerStateDao.settleStatus(
                                    item.bookUrl, account.peerId, item.revision,
                                )
                                return@forAccount
                            }
                            peerStateDao.settle(
                                bookUrl = item.bookUrl,
                                peerId = account.peerId,
                                ackedRevision = item.revision,
                                locatorJson = item.op.locatorJson,
                                progression = item.op.progression,
                                // The agreed status must be the one this
                                // position resolves to, coverage included:
                                // a partial recording at 0.998 is still
                                // reading, and calling it agreed-finished
                                // would manufacture a conflict later.
                                status = readingStatusFor(
                                    item.op.progression,
                                    partialCoverage = item.op.partialCoverage,
                                ).wireName,
                                now = now(),
                            )
                            val local = progressDao.get(item.bookUrl)
                            if (local != null && carriesPeak(local, item)) furthestDao?.acknowledge(PeakDelivery(
                                account.peerId, item.bookUrl, item.alias.workId, item.revision, true,
                            ))
                        }
                    }

                    CONFLICT -> {
                        // The server holds this id already, carrying
                        // something else — most often the same position
                        // sent from a credential since replaced. It will
                        // never take this id again, and sending the same
                        // one next run would only be refused again. So the
                        // revision moves on, which derives a fresh id for
                        // the same reading; conditionally, because a page
                        // turned since the send has done that already.
                        Log.i(TAG, "The server holds op ${item.op.opId} with a different payload; renaming it")
                        forAccount(account) {
                            if (item.op.isStatus) {
                                progressDao.renameStatusRevision(item.bookUrl, item.revision)
                                // The remembered bytes belong to the name
                                // just retired, so the fresh act derives
                                // its own payload.
                                peerStateDao.clearStatusSent(item.bookUrl, account.peerId)
                            } else {
                                progressDao.renameRevision(item.bookUrl, item.revision)
                            }
                        }
                        trouble.refused(SyncFailure.ServerError(LiseurSyncHttp.CONFLICT))
                    }

                    else -> {
                        // Left dirty and said so: the next run asks again
                        // with whatever it holds then.
                        Log.i(TAG, "The server would not take a position: ${status ?: "no answer for it"}")
                        trouble.refused(SyncFailure.Malformed)
                    }
                }
            }
        }
        return pushed
    }

    private fun carriesPeak(local: ReadingProgress, item: PendingPush) =
        !item.op.isStatus && local.peakRevision == item.revision &&
            local.peakProgression == item.op.progression &&
            local.peakLocator == item.op.locatorJson && local.peakAt == item.op.clientTs

    /**
     * Keeps the exact op for a current position that is also the peak,
     * before it is sent. If the answer is lost and the reader then moves
     * back, [deliverPeak] retries these bytes rather than a fresh peak id.
     */
    private suspend fun rememberSent(account: Account, batch: List<PendingPush>) {
        rememberStatusSent(account, batch)
        rememberPeaksSent(account, batch)
    }

    /**
     * Writes down each status act's exact bytes before they go up. An
     * answer that never arrives is retried from these bytes, so a page
     * turned in between cannot rebuild the act into a different payload.
     */
    private suspend fun rememberStatusSent(account: Account, batch: List<PendingPush>) {
        for (item in batch) {
            if (!item.op.isStatus) continue
            forAccount(account) {
                peerStateDao.rememberStatusSent(
                    bookUrl = item.bookUrl,
                    peerId = account.peerId,
                    revision = item.revision,
                    sentOp = SyncOps.toJson(item.op).toString(),
                )
            }
        }
    }

    private suspend fun rememberPeaksSent(account: Account, batch: List<PendingPush>) {
        val dao = furthestDao ?: return
        forAccount(account) {
            for (item in batch) {
                val local = progressDao.get(item.bookUrl) ?: continue
                if (!carriesPeak(local, item)) continue
                if (dao.delivered(account.peerId, item.bookUrl, item.alias.workId)?.revision == item.revision) continue
                dao.acknowledge(PeakDelivery(
                    account.peerId, item.bookUrl, item.alias.workId, item.revision,
                    sentOp = SyncOps.toJson(item.op).toString(),
                ))
            }
        }
    }

    /** Make current owed durably before a peak can become the server's latest op. */
    private suspend fun deliverPeak(account: Account, item: PendingPush, trouble: Trouble): PendingPush? {
        val dao = furthestDao ?: return item
        var stored = progressDao.get(item.bookUrl) ?: return item
        val peak = localPeak(account, stored, item.alias) ?: return item
        val revision = stored.peakRevision ?: return item
        if (revision == item.revision && stored.localRevision == item.revision) return item
        var delivery = dao.delivered(account.peerId, item.bookUrl, item.alias.workId)
        if (delivery?.revision != revision) {
            forAccount(account) {
                dao.acknowledge(PeakDelivery(
                    account.peerId, item.bookUrl, item.alias.workId, revision,
                ))
            }
            delivery = dao.delivered(account.peerId, item.bookUrl, item.alias.workId)
        }
        if (!sameAccount(account) || delivery?.revision != revision) return null
        if (!delivery.acknowledged) {
            forAccount(account) {
                val current = progressDao.get(item.bookUrl) ?: return@forAccount
                progressDao.renameRevision(item.bookUrl, current.localRevision)
            }
            if (!sameAccount(account)) return null
            // A peak that already went up as the current position is
            // retried under that op's id and bytes, never under a new one:
            // the server may hold it, under a floor since raised.
            val replay = delivery.sentOp?.let(::JSONObject)
            val sent = replay ?: SyncOps.toJson(peak)
            val opId = sent.optString("op_id")
            val answer = try {
                http.post(
                    LiseurSyncApi.url(account.baseUrl, LiseurSyncApi.OPS), account.credentials,
                    JSONObject().put("ops", JSONArray().put(sent)),
                    expected = PUSH_REFUSALS,
                )
            } catch (e: LiseurSyncRejection) {
                if (e.isStaleIdentity && e.workId == peak.workId && e.opId == opId) {
                    forAccount(account) {
                        identityDao.deleteAliasIfStale(item.bookUrl, account.peerId, peak.workId)
                        if (e.isUnknownEdition) {
                            dao.deleteDelivery(account.peerId, item.bookUrl, peak.workId)
                        }
                    }
                    trouble.refused(SyncFailure.StaleIdentity)
                } else {
                    trouble.failed(e, reasonFor(e))
                }
                return null
            } catch (e: IOException) {
                trouble.failed(e, reasonFor(e))
                return null
            }
            val result = answer.optJSONArray("results")?.optJSONObject(0)
            if (replay != null && result?.optString("op_id") == opId && result.optString("status") == CONFLICT) {
                // That id is taken by something else; the peak's own id is next.
                forAccount(account) { dao.acknowledge(delivery.copy(sentOp = null)) }
                trouble.refused(SyncFailure.ServerError(LiseurSyncHttp.CONFLICT))
                return null
            }
            if (result?.optString("op_id") != opId || result.optString("status") !in ACCEPTED) {
                trouble.refused(SyncFailure.Malformed)
                return null
            }
            val seq = result.optLong("seq")
            forAccount(account) {
                dao.acknowledge(delivery.copy(acknowledged = true, sentOp = null))
                // A retry whose first answer was lost can come back as a
                // duplicate of a peak another device has since forgotten.
                val floor = identityDao.furthestFloor(account.peerId, peak.workId) ?: 0
                if (seq in 1..floor && progressDao.get(item.bookUrl)?.peakRevision == revision) {
                    progressDao.resetPeak(item.bookUrl, item.alias.editionSha)
                    dao.deleteDelivery(account.peerId, item.bookUrl, peak.workId)
                }
            }
        }
        if (!sameAccount(account)) return null
        stored = progressDao.get(item.bookUrl) ?: return null
        if (stored.totalProgression == null) return null
        return currentPush(account, item.bookUrl, item.alias, stored)
    }

    private fun currentPush(account: Account, book: String, alias: WorkAlias, stored: ReadingProgress) =
        PendingPush(book, alias, stored.localRevision, SyncOp(
            opId = SyncOps.opIdFor(account.deviceKey, alias.workId, stored.localRevision),
            workId = alias.workId, editionSha = alias.editionSha, clientTs = stored.updatedAt,
            progression = requireNotNull(stored.totalProgression), locatorJson = stored.locatorJson,
            coverage = stored.narrativeCoverage,
        ))

    private suspend fun pendingPeak(account: Account, book: String, alias: WorkAlias): PendingPush? {
        val dao = furthestDao ?: return null
        val stored = progressDao.get(book) ?: return null
        if (stored.totalProgression == null || localPeak(account, stored, alias) == null ||
            peerStateDao.get(book, account.peerId)?.hasPending == true
        ) return null
        val delivery = dao.delivered(account.peerId, book, alias.workId)
        if (delivery?.revision == stored.peakRevision && delivery?.acknowledged == true) return null
        return currentPush(account, book, alias, stored)
    }

    /**
     * The explicit choice this device owes one partner, if it owes one.
     *
     * A status act is owed by the status revision and acknowledged on its
     * own, so a position sent later or retried never stands for it and a
     * stale position never overwrites a newer choice.
     *
     * The payload is written down before it is sent and replayed from
     * there until the partner answers. A retry after a page turn must go
     * up as the same bytes, or the server would take it for a different
     * op under a name it already holds. Only one act is tracked, never a
     * queue.
     *
     * A choice retired when an account was left is owed to nobody: its
     * revision sits at or below the retirement marker, so it is neither
     * sent to the next account nor rebuilt into a new op id.
     */
    private suspend fun owedStatus(
        account: Account,
        book: String,
        alias: WorkAlias,
    ): PendingPush? {
        val stored = progressDao.get(book) ?: return null
        val statusRevision = stored.statusRevision
        if (statusRevision <= 0 || stored.statusRetired) return null
        val state = peerStateDao.get(book, account.peerId)
        if (state != null && !state.owesStatus(statusRevision)) return null
        val replay = state?.statusSentOp
            ?.takeIf { state.statusSentRevision == statusRevision }
            ?.let { sent -> runCatching { SyncOps.fromJson(JSONObject(sent)) }.getOrNull() }
        if (replay != null) return PendingPush(book, alias, statusRevision, replay)
        return PendingPush(
            bookUrl = book,
            alias = alias,
            revision = statusRevision,
            op = SyncOp(
                opId = SyncOps.statusOpIdFor(account.deviceKey, alias.workId, statusRevision),
                workId = alias.workId,
                editionSha = alias.editionSha,
                clientTs = stored.updatedAt,
                progression = (stored.totalProgression ?: 0.0).coerceIn(0.0, 1.0),
                locatorJson = null,
                readingStatus = ReadingStatusChoice.forOverride(stored.override),
            ),
        )
    }

    /** What came of trying to recover a rejected ops batch. */
    private sealed interface PushRecovery {
        /** Send these in place of the rejected batch, in order. */
        data class Retry(val batches: List<List<PendingPush>>) : PushRecovery

        /** Not a refusal recovery answers; the caller fails the old way. */
        data object Ordinary : PushRecovery

        /** This run already refreshed the book once; stop asking. */
        data object Exhausted : PushRecovery
    }

    /**
     * Answers a batch the server refused for naming a deleted work, or
     * for one op's locator being bigger than it takes.
     *
     * Only the book the refusal names is refreshed, and only when the
     * refusal's `op_id` and `work_id` match an op this batch actually
     * sent — anything else is a malformed answer, not a stale identity,
     * and deletes nothing. The refreshed name is reseeded and the push
     * rebuilt from current stored state, so the retried op carries a
     * newly derived id under the new work. A book that comes back
     * unnameable, or whose reading now points the other way, is simply
     * dropped from the retry: its position stays dirty and loses
     * nothing.
     *
     * A locator too large is the other refusal with a move: the server's
     * bound is configurable and may be smaller than this app assumed.
     * The op goes again without its locator and under the same id — the
     * refused batch was never stored — so the other device reopens the
     * book at a percentage rather than not at all.
     *
     * A batch refused for its size is the third. The server's item
     * limit and its byte bound are both configurable and either may sit
     * below what this app sends, so the batch is cut — to the limit the
     * server named, or in half when it named none — and the pieces go
     * in its place. A lone op the server still will not take whole is
     * carrying its locator, which is the only part of an op with any
     * size to it, so it goes bare like a named locator refusal.
     */
    private suspend fun recoverPush(
        account: Account,
        batch: List<PendingPush>,
        rejection: LiseurSyncRejection,
        recovered: MutableSet<String>,
        trouble: Trouble,
    ): PushRecovery {
        if (rejection.code == LiseurSyncHttp.TOO_LARGE ||
            rejection.errorCode == LiseurSyncRejection.BATCH_TOO_LARGE
        ) {
            if (batch.size > 1) {
                // The named limit is always positive, and half of a
                // batch of two or more is at least one.
                val room = rejection.limit?.takeIf { it < batch.size } ?: (batch.size / 2)
                Log.i(TAG, "The server will not take ${batch.size} positions at once; sending $room at a time")
                return PushRecovery.Retry(batch.chunked(room))
            }
            val lone = batch.single()
            // Nothing else in an op has any size to it, so a lone op
            // still refused bare is a bound this app cannot get under.
            if (lone.op.locatorJson == null) return PushRecovery.Ordinary
            Log.i(TAG, "The server will not take op ${lone.op.opId} whole; sending the position alone")
            return PushRecovery.Retry(listOf(listOf(lone.copy(op = lone.op.copy(locatorJson = null)))))
        }
        if (rejection.errorCode == LiseurSyncRejection.LOCATOR_TOO_LARGE) {
            val heavy = batch.refused(rejection) ?: return PushRecovery.Ordinary
            // Already bare and still refused: not a size problem this
            // app can do anything about.
            if (heavy.op.locatorJson == null) return PushRecovery.Ordinary
            Log.i(TAG, "The server will not take op ${heavy.op.opId}'s locator (limit ${rejection.limit}); sending the position alone")
            return PushRecovery.Retry(
                listOf(batch.map { if (it === heavy) it.copy(op = it.op.copy(locatorJson = null)) else it }),
            )
        }
        if (!rejection.isStaleIdentity) return PushRecovery.Ordinary
        val opId = rejection.opId ?: return PushRecovery.Ordinary
        val workId = rejection.workId ?: return PushRecovery.Ordinary
        val stale = batch.refused(rejection)
            ?.takeIf { it.op.opId == opId && it.op.workId == workId && it.alias.workId == workId }
            ?: return PushRecovery.Ordinary

        if (!recovered.add(stale.bookUrl)) {
            // The name fetched in this very run was deleted again before
            // the retry landed. Forget it and stop: the next run names
            // the book afresh, with the position still dirty.
            forAccount(account) {
                identityDao.deleteAliasIfStale(stale.bookUrl, account.peerId, workId)
            }
            return PushRecovery.Exhausted
        }

        val replacement = when (val refreshed = refreshStaleIdentity(account, stale.bookUrl, workId, trouble)) {
            is IdentityRefresh.Refreshed -> rebuiltPush(account, refreshed.book, refreshed.alias)

            is IdentityRefresh.Failed -> {
                trouble.failed(refreshed.cause, reasonFor(refreshed.cause))
                emptyList()
            }

            IdentityRefresh.Unnameable -> emptyList()
        }
        // One rebuilt pair stands for every op of that book the batch
        // carried, however many kinds of debt it had.
        val rebuilt = mutableSetOf<String>()
        val retried = batch.flatMap { item ->
            when {
                item.bookUrl != stale.bookUrl -> listOf(item)
                rebuilt.add(item.bookUrl) -> replacement
                else -> emptyList()
            }
        }
        return PushRecovery.Retry(listOf(retried))
    }

    /**
     * What one book owes, derived again under the name the server has
     * just given it.
     *
     * A place and a choice are two debts with two slots, so both are
     * rebuilt and neither stands in for the other. The act the server
     * refused was written down in bytes that named the deleted work, and
     * replaying those would only refuse again: they are dropped first,
     * and the act derives its payload from stored state like any other.
     */
    private suspend fun rebuiltPush(
        account: Account,
        book: Book,
        alias: WorkAlias,
    ): List<PendingPush> {
        forAccount(account) {
            peerStateDao.clearStatusSent(book.url, account.peerId)
        }
        val position = (reconcile(account, book to alias) as? Reconciled.Owed)?.push
        return listOfNotNull(position) + listOfNotNull(owedStatus(account, book.url, alias))
    }

    /**
     * The op of this batch a refusal is about.
     *
     * The position the server named settles it, because two copies of
     * one book derive the same op id and only the position tells them
     * apart. An id that disagrees with the position is a malformed
     * answer and names nothing.
     */
    private fun List<PendingPush>.refused(rejection: LiseurSyncRejection): PendingPush? {
        val named = rejection.itemIndex?.let(::getOrNull)
            ?: return firstOrNull { it.op.opId == rejection.opId }
        return named.takeIf { rejection.opId == null || it.op.opId == rejection.opId }
    }

    /** What came of asking the server for a name to replace a stale one. */
    private sealed interface IdentityRefresh {
        /** A usable fresh name, already seeded. */
        data class Refreshed(val book: Book, val alias: WorkAlias) : IdentityRefresh

        /** The book cannot be named without the reader, or at all yet. */
        data object Unnameable : IdentityRefresh

        /** Asking failed; everything stays as it was and retried later. */
        data class Failed(val cause: IOException) : IdentityRefresh
    }

    /**
     * Forgets the name the server just disowned and asks for a fresh one.
     *
     * The delete is conditional on the stale work id, so a delayed
     * refusal cannot remove a name a faster recovery already wrote.
     * Resolution then goes the ordinary way — the catalog route for one
     * of this server's own books, the hashes and fingerprints for any
     * other — and a usable answer is seeded before it is used, because
     * everything the refreshed work heard before this device named it
     * sits behind the cursor, where the delta pull never looks.
     */
    private suspend fun refreshStaleIdentity(
        account: Account,
        bookUrl: String,
        staleWorkId: String,
        trouble: Trouble,
    ): IdentityRefresh {
        forAccount(account) {
            identityDao.deleteAliasIfStale(bookUrl, account.peerId, staleWorkId)
        }
        val book = bookDao.getByUrl(bookUrl) ?: return IdentityRefresh.Unnameable
        return when (
            val resolved = works.resolve(book, account.peerId, account.baseUrl, account.credentials)
        ) {
            is WorkResolution.Named -> {
                // Seeding costs the same unanswered wait a resolve does,
                // so a recovery must not quietly pay it and then go
                // straight back to the request that failed.
                seed(account, book, resolved.alias)?.let { trouble.failed(it, reasonFor(it)) }
                IdentityRefresh.Refreshed(book, resolved.alias)
            }

            is WorkResolution.NeedsConfirming, is WorkResolution.Ambiguous ->
                IdentityRefresh.Unnameable

            is WorkResolution.Unresolved ->
                resolved.cause?.let(IdentityRefresh::Failed) ?: IdentityRefresh.Unnameable
        }
    }

    // -- Sessions ---------------------------------------------------------

    /**
     * A session ready to send, with everything a retry needs.
     *
     * A refusal that names a stale work asks for the batch to be rebuilt
     * under the book's fresh name, which takes the stored row, the wire
     * id to match the refusal against, and the name this attempt used.
     */
    private data class PreparedSession(
        val localId: Long,
        val wireId: String,
        val bookUrl: String,
        val workId: String,
        val json: JSONObject,
        val payload: String = json.toString(),
        val transmission: com.chmouel.liseur.data.db.SessionTransmission? = null,
    )

    /**
     * Sends finished reading, once each.
     *
     * Only sessions for books this server already has a name for, and
     * only ones that know where in the book they happened; the rest
     * wait, which costs nothing because a session is a fact about the
     * past and is no less true next run. Both filters are in the query,
     * so a shelf of unnamed books cannot fill the window and stand in
     * front of everything behind it.
     *
     * The server takes a batch all or nothing, so a refusal means it
     * stored none of it — and only ever concerns one sitting. Nothing is
     * ever marked as sent on a refusal. Instead the batch is taken apart:
     * a stale work name has the book resolved afresh and its sittings
     * rebuilt; a sitting the server names as unacceptable is set aside,
     * for this server, in `session_refusal`, and the rest go again; a
     * body too big is halved; a refusal that names nothing is bisected
     * until it does. Each batch that lands is marked as sent at once, so
     * a run cut short keeps what it managed.
     *
     * Only the server's own no is treated this way. A credential
     * refused, a server error or no answer at all end the stage as they
     * always did, with everything still pending.
     */
    private suspend fun uploadSessions(
        account: Account,
        recovered: MutableSet<String>,
        trouble: Trouble,
    ) {
        val sessions = sessionDao.awaitingUploadTo(account.peerId, SessionUploads.MAX_BATCH)
        if (sessions.isEmpty()) return
        val byBook = identityDao.aliasesFor(account.peerId)
            .filter { it.usable }
            .associateBy { it.bookUrl }
        val retainedIds = sessionTransmissionDao?.forPeer(account.peerId).orEmpty().mapTo(mutableSetOf()) { it.sessionId }
        val measured = sessionTransmissionDao != null &&
            sessions.any { !it.legacyEvidenceUnknown && it.id !in retainedIds } &&
            sameAccount(account) && supportsMeasuredSessions()

        val first = sessions.mapNotNull { session ->
            val alias = byBook[session.bookUrl] ?: return@mapNotNull null
            val stored = sessionTransmissionDao?.get(account.peerId, session.id)
            val payload = stored?.payload ?: SessionUploads.toJson(
                session = session,
                deviceKey = account.deviceKey,
                workId = alias.workId,
                editionSha = alias.editionSha,
                measuredTime = measured,
            )?.toString() ?: return@mapNotNull null
            if (stored == null) {
                forAccount(account) {
                    sessionTransmissionDao?.insert(
                        com.chmouel.liseur.data.db.SessionTransmission(
                            account.peerId, session.id, account.deviceId.orEmpty(), payload,
                        ),
                    )
                }
            }
            val retained = sessionTransmissionDao?.get(account.peerId, session.id)
            val retainedPayload = retained?.payload ?: payload
            JSONObject(retainedPayload).let {
                PreparedSession(
                    localId = session.id,
                    wireId = it.getString("session_id"),
                    bookUrl = session.bookUrl,
                    workId = it.getString("work_id"),
                    json = it,
                    payload = retainedPayload,
                    transmission = retained,
                )
            }
        }
        if (first.isEmpty()) return

        val queue = ArrayDeque(listOf(first))
        var requests = 0
        while (queue.isNotEmpty()) {
            // As with the pushes: a recovery may have found the server
            // gone quiet, and going round again would only wait again.
            if (trouble.unreachable != null) return
            if (++requests > MAX_BATCH_REQUESTS) {
                trouble.refused(SyncFailure.ServerError(LiseurSyncHttp.BAD_REQUEST))
                return
            }
            val sending = queue.removeFirst()
            try {
                if (!sameAccount(account)) return
                val answer = http.postRaw(
                    LiseurSyncApi.url(account.baseUrl, LiseurSyncApi.SESSIONS),
                    account.credentials,
                    sending.joinToString(prefix = "{\"sessions\":[", postfix = "]}") { it.payload },
                    expected = SESSION_REFUSALS,
                )
                if (answer.nonnegativeCount("accepted") != sending.size) {
                    Log.i(TAG, "The server did not acknowledge the complete session batch")
                    trouble.refused(SyncFailure.Malformed)
                    return
                }
                forAccount(account) {
                    val acknowledged = mutableListOf<Long>()
                    for (entry in sending) {
                        val evidence = entry.transmission
                        if (sessionTransmissionDao != null &&
                            (evidence == null || sessionTransmissionDao.confirmDevice(
                                account.peerId, entry.localId, evidence.deviceId, entry.payload,
                                account.deviceId.orEmpty(),
                            ) != 1)
                        ) {
                            Log.i(TAG, "Session transmission changed while its acknowledgement was in flight")
                            trouble.refused(SyncFailure.StaleIdentity)
                            continue
                        }
                        acknowledged += entry.localId
                    }
                    if (acknowledged.isNotEmpty()) sessionDao.markUploaded(acknowledged, now())
                }
            } catch (rejection: LiseurSyncRejection) {
                when (val next = setAside(account, sending, rejection, recovered, trouble)) {
                    is SessionRecovery.Retry -> {
                        next.failure?.let(trouble::refused)
                        // The rebuilt or trimmed batch goes back to the
                        // front: it is the same sittings, one question
                        // further on.
                        if (next.sending.isNotEmpty()) queue.addFirst(next.sending)
                    }

                    is SessionRecovery.Split -> {
                        queue.addFirst(next.second)
                        queue.addFirst(next.first)
                    }

                    SessionRecovery.Exhausted -> {
                        trouble.refused(SyncFailure.StaleIdentity)
                        return
                    }

                    SessionRecovery.Ordinary -> {
                        // Left pending and reported: a refusal this app
                        // cannot place is not a licence to drop reading.
                        Log.i(TAG, "The server refused a batch of sessions in a way this app cannot place")
                        trouble.refused(failureForCode(rejection.code))
                        return
                    }
                }
            } catch (rejected: RemoteHttpFailure) {
                Log.i(TAG, "Could not send reading sessions", rejected)
                trouble.refused(rejected.reason)
                return
            } catch (e: IOException) {
                Log.i(TAG, "Could not send reading sessions", e)
                trouble.failed(e, reasonFor(e))
                return
            }
        }
    }

    /**
     * Decides what a refused session batch becomes.
     *
     * In order: a stale work name is recovered as before; a body the
     * server will not take whole is halved; a refusal that names one
     * sitting, by id or by position, sets that sitting aside for this
     * server and retries the rest, but only for a reason the server
     * calls permanent; one that names nothing is bisected, and a
     * singleton it still will not place is set aside if the server
     * called it permanent — a code this app knows, or the prose-only
     * refusal of an older server — and otherwise left pending and
     * reported, since a code this app has never seen is not proof the
     * sitting is at fault.
     */
    private suspend fun setAside(
        account: Account,
        sending: List<PreparedSession>,
        rejection: LiseurSyncRejection,
        recovered: MutableSet<String>,
        trouble: Trouble,
    ): SessionRecovery {
        if (rejection.isStaleIdentity) return recoverSessions(account, sending, rejection, recovered, trouble)
        if (rejection.code == LiseurSyncHttp.TOO_LARGE ||
            rejection.errorCode == LiseurSyncRejection.BATCH_TOO_LARGE
        ) {
            return if (sending.size > 1) split(sending) else refuse(account, sending.single(), rejection)
        }
        val code = rejection.errorCode
        // A code this app has never seen is not proof the sitting it
        // names is at fault, so naming one is not enough to set it
        // aside for ever: the reason has to be one the server documents
        // as permanent, or the prose-only refusal of a server too old to
        // give a code.
        val permanent = code == null || code in PERMANENT_SESSION_CODES
        val culprit = sending.firstOrNull { it.wireId == rejection.sessionId }
            ?: rejection.itemIndex?.let(sending::getOrNull)
        if (culprit != null) {
            if (!permanent) return SessionRecovery.Ordinary
            return refuse(account, culprit, rejection, rest = sending - culprit)
        }
        if (sending.size > 1) return split(sending)
        if (permanent) return refuse(account, sending.single(), rejection)
        return SessionRecovery.Ordinary
    }

    private fun split(sending: List<PreparedSession>): SessionRecovery.Split {
        val half = sending.size / 2
        return SessionRecovery.Split(sending.subList(0, half), sending.subList(half, sending.size))
    }

    /** Writes down that this server will not take [culprit], and moves on with [rest]. */
    private suspend fun refuse(
        account: Account,
        culprit: PreparedSession,
        rejection: LiseurSyncRejection,
        rest: List<PreparedSession> = emptyList(),
    ): SessionRecovery {
        Log.i(TAG, "The server will never take session ${culprit.wireId} (${rejection.errorCode ?: rejection.code}); setting it aside")
        forAccount(account) {
            sessionRefusalDao.record(
                SessionRefusal(
                    peerId = account.peerId,
                    sessionId = culprit.localId,
                    wireSessionId = culprit.wireId,
                    code = rejection.errorCode ?: rejection.code.toString(),
                    refusedAt = now(),
                ),
            )
        }
        return SessionRecovery.Retry(rest, failure = failureForCode(rejection.code))
    }

    /** What came of trying to recover a rejected session batch. */
    private sealed interface SessionRecovery {
        /**
         * Retry these instead of the rejected batch; [failure] is a
         * re-resolution that failed along the way, or a sitting set
         * aside — reported but not allowed to stop the rest.
         */
        data class Retry(val sending: List<PreparedSession>, val failure: SyncFailure? = null) :
            SessionRecovery

        /** Send these two halves instead, in order. */
        data class Split(val first: List<PreparedSession>, val second: List<PreparedSession>) :
            SessionRecovery

        /** Not a refusal this app can place; the batch stays pending. */
        data object Ordinary : SessionRecovery

        /** This run already refreshed the book once; stop asking. */
        data object Exhausted : SessionRecovery
    }

    /**
     * Answers a session batch the server refused for naming a deleted
     * work.
     *
     * Only the book the refusal names is refreshed, and only when the
     * refusal's `session_id` and `work_id` match an entry this batch
     * actually sent — anything else is a malformed answer, not a stale
     * identity, and deletes nothing. The affected payloads are rebuilt
     * from their stored rows under the fresh name; the wire session id
     * derives from the local row rather than the work, so it survives
     * as the idempotency key it was. A book that comes back unnameable
     * keeps its sessions pending while the rest of the batch is retried
     * without it.
     */
    private suspend fun recoverSessions(
        account: Account,
        sending: List<PreparedSession>,
        rejection: LiseurSyncRejection,
        recovered: MutableSet<String>,
        trouble: Trouble,
    ): SessionRecovery {
        if (!rejection.isStaleIdentity) return SessionRecovery.Ordinary
        val sessionId = rejection.sessionId ?: return SessionRecovery.Ordinary
        val workId = rejection.workId ?: return SessionRecovery.Ordinary
        val culprit = sending.firstOrNull { it.wireId == sessionId }
            ?.takeIf { it.workId == workId }
            ?: return SessionRecovery.Ordinary

        if (!recovered.add(culprit.bookUrl)) {
            // The name fetched in this very run was deleted again before
            // the retry landed. Forget it and stop: the sessions stay
            // pending for the next run.
            forAccount(account) {
                identityDao.deleteAliasIfStale(culprit.bookUrl, account.peerId, workId)
            }
            return SessionRecovery.Exhausted
        }

        val rest = sending.filter { it.bookUrl != culprit.bookUrl }
        val refreshed =
            when (val outcome = refreshStaleIdentity(account, culprit.bookUrl, workId, trouble)) {
                is IdentityRefresh.Refreshed -> outcome

                is IdentityRefresh.Failed -> {
                    // Recorded from the exception itself, so that a
                    // server which said nothing is remembered as silent
                    // rather than as one more thing it refused.
                    trouble.failed(outcome.cause, reasonFor(outcome.cause))
                    return SessionRecovery.Retry(rest)
                }

                IdentityRefresh.Unnameable -> return SessionRecovery.Retry(rest)
            }
        val rebuilt = sending.filter { it.bookUrl == culprit.bookUrl }.mapNotNull { entry ->
            val replacement = JSONObject(entry.json.toString()).apply {
                put("work_id", refreshed.alias.workId)
                remove("edition_sha")
                refreshed.alias.editionSha?.let { put("edition_sha", it) }
            }
            forAccount(account) {
                sessionTransmissionDao?.replaceRejected(
                    account.peerId, entry.localId, entry.payload, replacement.toString(),
                )
            }
            val retained = sessionTransmissionDao?.get(account.peerId, entry.localId)
            if (sessionTransmissionDao != null && retained?.payload != replacement.toString()) {
                Log.i(TAG, "Session transmission changed during stale-work recovery")
                trouble.refused(SyncFailure.StaleIdentity)
                return@mapNotNull null
            }
            entry.copy(
                workId = refreshed.alias.workId, json = replacement, payload = replacement.toString(),
                transmission = retained,
            )
        }
        return SessionRecovery.Retry(rest + rebuilt)
    }

    /**
     * The server's answer for each op of [batch], by position.
     *
     * Positional rather than keyed by id: two copies of one book on
     * this device are one work, so they derive the same op id, and a
     * map would hand both of them whichever answer came last — settling
     * a position the server refused, or moving the revision of one it
     * took. The server returns one result per item in the order they
     * were sent and names each one, so a result that does not name the
     * op at that position — or names nothing at all — is not an answer
     * this app can place and counts as none.
     */
    private fun statuses(answer: JSONObject, batch: List<PendingPush>): List<String?> {
        val results = answer.optJSONArray("results")
        return batch.mapIndexed { index, push ->
            val item = results?.optJSONObject(index) ?: return@mapIndexed null
            if (item.optString("op_id") != push.op.opId) return@mapIndexed null
            item.optString("status").takeIf { it.isNotEmpty() }
        }
    }

    // -- Odds and ends ----------------------------------------------------

    /**
     * The newest thing anybody said about one book, that this device
     * could actually read.
     *
     * A window rather than the single newest record, because the newest
     * record is exactly the one a misbehaving client is most likely to
     * have spoiled: an account has been seen with four unusable ops on
     * top of a perfectly good one. Answering `null` there would hide a
     * real position behind the corruption — telling the reader there is
     * nothing to catch up to, and leaving a newly named book unseeded —
     * which is the same harm as the phantom zero, only quieter.
     *
     * Null means the whole window was unreadable, never that the reader
     * is at the start of the book.
     */
    /**
     * The newest op of each kind, and the newest sequence anywhere in the
     * answer. The newest status act is kept apart from the newest
     * position: they are two facts, and one must never be dropped for the
     * other.
     */
    private data class LatestWindow(val op: SyncOp?, val status: SyncOp?, val seen: Long)

    private suspend fun latestWindow(
        account: Account,
        workId: String,
        timeoutMillis: Long? = null,
    ): LatestWindow {
        val response = http.get(
            LiseurSyncApi.positions(account.baseUrl, workId, limit = LATEST_WINDOW),
            account.credentials,
            timeoutMillis = timeoutMillis,
        )
        observeResponse(account, response, workId)
        val ops = feed(response.optJSONArray("ops"))
        val ours = ops.mapNotNull(SyncFeedItem::op).filter { it.workId == workId }
        // The newest status act travels in its own array, because the
        // server keeps status acts out of `ops`: a status act is not a
        // move (ADR-0066).
        val statusItems = feed(response.optJSONArray("status"))
        val acts = statusItems.mapNotNull(SyncFeedItem::op).filter { it.workId == workId }
        return LatestWindow(
            op = ours.filter { !it.isStatus }.maxByOrNull(SyncOp::seq),
            status = (ours + acts).filter { it.isStatus }.maxByOrNull(SyncOp::seq),
            seen = (ops + statusItems + feed(response.optJSONArray("furthest")))
                .maxOfOrNull(SyncFeedItem::seq) ?: 0L,
        )
    }

    private suspend fun observeResponse(account: Account, response: JSONObject, workId: String? = null) {
        forAccount(account) {
            learnFloors(account, response, workId)
            if (completeFurthest(response, workId)) {
                if (workId == null) furthestDao?.deleteObservations(account.peerId)
                else furthestDao?.deleteWork(account.peerId, workId)
            }
            feed(response.optJSONArray("ops"))
                .mapNotNull(SyncFeedItem::op).filter { workId == null || it.workId == workId }
                .forEach { observe(account, it) }
            feed(response.optJSONArray("furthest"))
                .mapNotNull(SyncFeedItem::op).filter { workId == null || it.workId == workId }
                .forEach { observe(account, it, retained = true) }
        }
    }

    private suspend fun observe(account: Account, op: SyncOp, retained: Boolean = false) {
        // A status act is not a move, so it is no candidate for the furthest
        if (op.isStatus) return
        // The recent window and a lagging cursor both still carry what was forgotten.
        val floor = identityDao.furthestFloor(account.peerId, op.workId) ?: 0L
        if (floor > 0 && op.seq <= floor) return
        val payload = op.originalJson ?: SyncOps.toJson(op).toString()
        furthestDao?.observe(FurthestPosition(
            peerId = account.peerId, workId = op.workId, edition = op.editionSha.orEmpty(),
            // Ownership groups are private to the server. Keep every snapshot candidate.
            origin = if (retained) "retained:${op.opId}" else "",
            progression = op.progression, seq = op.seq, payload = payload,
        ))
    }

    private fun completeFurthest(response: JSONObject, workId: String? = null): Boolean {
        val array = response.optJSONArray("furthest") ?: return false
        return (0 until array.length()).all { index ->
            val op = array.optJSONObject(index)?.let(SyncOps::fromJson)
            op != null && (workId == null || op.workId == workId)
        }
    }

    private fun feed(array: JSONArray?): List<SyncFeedItem> =
        (0 until (array?.length() ?: 0)).mapNotNull { index ->
            array?.optJSONObject(index)?.let(SyncOps::feedItemFrom)
        }

    /**
     * Runs a write only while this is still the connected account.
     *
     * Asking and writing in one transaction, so that disconnecting
     * halfway through a run cannot be undone by what the run had already
     * decided.
     */
    private suspend fun forAccount(account: Account, work: suspend () -> Unit) {
        inTransaction {
            if (sameAccount(account)) work()
        }
    }

    private suspend fun sameAccount(account: Account): Boolean = serverDao.get(account.serverId)?.let {
        it.accountKey == account.accountKey && it.credentials == account.credentials &&
            it.accountId == account.deviceId && it.addedAt == account.connectionStamp
    } == true

    /**
     * What to call a failure that stopped one request.
     *
     * Only something that never reached the server is [SyncFailure.Offline].
     * A refusal is the server talking, and calling that offline both reads
     * wrong to the reader and tells the retry machinery to come back for
     * something that will be refused again just as firmly.
     */
    private fun reasonFor(error: IOException): SyncFailure = when (error) {
        is RemoteHttpFailure -> error.reason
        is LiseurSyncRejection -> failureForCode(error.code)
        else -> SyncFailure.Offline
    }

    private fun ReadingProgress.asReadingState() = ReadingState(
        progression = totalProgression,
        status = positionStatus(),
        updatedAt = updatedAt,
    )

    /**
     * What the stored place implies, on its own.
     *
     * Never what someone said about the book: a choice is a separate
     * op with a separate slot, and reading it into a position
     * comparison would make a book whose place did not move look like
     * one that had.
     */
    private fun ReadingProgress.positionStatus(): ReadingStatus =
        readingStatusFor(totalProgression, partialCoverage = partialCoverage)

    private fun SyncPeerState.pendingState(): ReadingState? {
        if (!hasPending) return null
        return ReadingState(
            progression = pendingProgression,
            status = ReadingStatus.fromWire(pendingStatus),
            updatedAt = pendingUpdatedAt ?: 0,
        )
    }

    private fun SyncPeerState.baseline(): ReadingBaseline? {
        if (agreedProgression == null && agreedStatus == null) return null
        return ReadingBaseline(
            progression = agreedProgression,
            status = ReadingStatus.fromWire(agreedStatus),
        )
    }

    /** Exact placement is safe only for byte-identical editions. */
    private fun SyncPeerState.exactLocatorFor(alias: WorkAlias?): String? =
        pendingLocatorJson.takeIf {
            sameEdition(pendingEditionSha, alias) && ExactLocatorAnchor.isExactJson(it)
        }

    /**
     * The best place in the peer's locator this device can actually put
     * the reader — the exact passage where there is one, and the
     * resource with its own progression where there is not.
     *
     * Kept apart from [exactLocatorFor] because the two answer different
     * questions. That one asks "may the reader be told this is the exact
     * spot", and its answer drives the excerpt, the confidence and the
     * agreement test. This one asks "what is the best place to open at",
     * and its answer is what gets *stored*. Conflating them is what made
     * a percentage the only fallback: a peer that names the chapter and
     * how far through it the reader was had that thrown away, and the
     * position was rebuilt from a whole-book fraction the two clients
     * do not even compute the same way.
     *
     * Still bounded by the edition. A locator recorded against other
     * bytes names a resource this copy may not have, at an offset that
     * means nothing here, so it is no more restorable than an exact
     * anchor would be. See ADR-0028.
     */
    private fun SyncPeerState.restorableLocatorFor(alias: WorkAlias?): String? =
        restorableLocator(pendingLocatorJson, pendingEditionSha, alias)

    private companion object {
        const val SPOTIFY_OPEN_TIMEOUT_MS = 1_250L
        const val SPOTIFY_OPEN_BUDGET_MS = 2_500L

        /**
         * The answers to a session batch that say something about one
         * sitting rather than about the credential or the server.
         */
        val SESSION_REFUSALS = setOf(
            LiseurSyncHttp.BAD_REQUEST,
            LiseurSyncHttp.CONFLICT,
            LiseurSyncHttp.TOO_LARGE,
            LiseurSyncHttp.UNPROCESSABLE,
        )

        /**
         * The answers to a positions batch that say something about the
         * batch or one op in it rather than about the credential or the
         * server. A body over the byte bound is a 413 with no code, so
         * it has to be expected as well as the named 400s.
         */
        val PUSH_REFUSALS = setOf(
            LiseurSyncHttp.BAD_REQUEST,
            LiseurSyncHttp.TOO_LARGE,
        )

        /**
         * Refusal codes the server documents as permanent for that
         * payload: the sitting will never be taken as it stands, so it
         * is set aside rather than offered again. A code not in this set
         * is left pending and reported.
         */
        val PERMANENT_SESSION_CODES = setOf(
            "id_reused", "missing_field", "bad_time", "time_in_future",
            "progression_out_of_range", "idle_out_of_range", "active_out_of_range",
        )

        /**
         * The most requests one positions or sessions stage makes.
         * Taking a full batch apart one cut at a time is a few dozen at
         * the outside; past this the server is refusing everything and
         * the run should say so rather than keep asking.
         */
        const val MAX_BATCH_REQUESTS = 64

        const val TAG = "liseur-sync-positions"
        const val PAGE = 500
        const val MAX_PAGES = 200

        /**
         * How far back to look for a book's newest readable position.
         *
         * Small: this is a defence against a short run of spoiled ops on
         * top of a good one, not an attempt to reconstruct history.
         */
        const val LATEST_WINDOW = 20

        /**
         * How many files one run will open and hash to name their books.
         *
         * The cost being rationed is reading a whole book off the disk,
         * not the request that follows it.
         */
        const val MAX_FILE_RESOLVES_PER_RUN = 25

        /**
         * How many books this server already catalogs one run will name.
         *
         * Far higher, because the server reads the identifiers off its
         * own record and nothing here is opened: the cost is one small
         * request each. High enough that an ordinary library is named in
         * a single run, which is what stops a fresh device receiving its
         * shelf in batches — and still a limit, so a library of tens of
         * thousands does not turn one refresh into an afternoon.
         */
        const val MAX_CATALOG_RESOLVES_PER_RUN = 500

        /**
         * How many books one run will ask about individually when the
         * whole-account route is unavailable. Only the fallback path
         * spends this; a server with `/v1/heads` answers for every book
         * at once.
         */
        const val MAX_SEEDS_PER_RUN = 25
        val ACCEPTED = setOf("applied", "duplicate")
        const val CONFLICT = "conflict"
    }
}

/**
 * Whether a locator recorded against [editionSha] describes this copy.
 *
 * An unknown edition is not a matching one. A peer that did not say
 * which bytes it was reading may be reading a different translation
 * under the same work, and a resource path or an offset from that book
 * is not a place in this one.
 */
private fun sameEdition(editionSha: String?, alias: WorkAlias?): Boolean =
    editionSha != null && editionSha == alias?.editionSha

/**
 * The best place [locatorJson] can put the reader in this copy.
 *
 * The ladder, in one place so every caller descends it identically: the
 * exact passage, else the resource and how far through it the reader
 * was, else nothing — and "nothing" leaves the whole-book progression,
 * which travels beside the locator and is what the reader gets when
 * this copy and the peer's are not the same bytes.
 */
private fun restorableLocator(
    locatorJson: String?,
    editionSha: String?,
    alias: WorkAlias?,
    locallyAuthored: Boolean = false,
): String? {
    if (!locallyAuthored && !sameEdition(editionSha, alias)) return null
    if (ExactLocatorAnchor.isExactJson(locatorJson)) return locatorJson
    // Rebuilt rather than passed through: what arrives may carry a
    // quote that no longer resolves and a page number from another
    // client's pagination, and both would be read here as things they
    // are not.
    return ResourceAnchor.sanitize(locatorJson)?.toJSON()?.toString()
}
