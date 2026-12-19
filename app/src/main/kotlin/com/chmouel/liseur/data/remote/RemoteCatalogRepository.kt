package com.chmouel.liseur.data.remote

import android.util.Log
import com.chmouel.liseur.data.NetworkAvailability
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookDao
import com.chmouel.liseur.data.db.BookMetadataDao
import com.chmouel.liseur.data.db.CatalogMatchCandidate
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.db.RemoteServerDao
import com.chmouel.liseur.data.db.WorkIdentityDao
import com.chmouel.liseur.data.library.BookRemoval
import com.chmouel.liseur.domain.BookFingerprint
import com.chmouel.liseur.domain.SeriesMetadata
import com.chmouel.liseur.domain.SeriesOverride
import com.chmouel.liseur.domain.effectiveSeries
import com.chmouel.liseur.domain.mergeSeries
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How a catalog refresh is going, for the library to show. */
sealed interface CatalogStatus {
    data object Idle : CatalogStatus
    data object Refreshing : CatalogStatus

    /**
     * The last refresh did not finish, and why.
     *
     * Carrying the reason rather than a bare "offline" is the difference
     * between telling someone their wifi is down and telling them their
     * password was refused. Both used to come out as the former, because
     * the failure a rejected request throws is an [java.io.IOException]
     * like any other.
     */
    data class Failed(val reason: SyncFailure) : CatalogStatus

    /**
     * The refresh worked, but the walk did not reach the end of the
     * catalog.
     *
     * Usually because the catalog is bigger than one pass of it: a walk
     * stops at its request budget or its depth limit. It can also be a
     * feed that points back at itself, paging a client cannot make
     * sense of, entries it cannot read, or a link out of the catalog it
     * will not follow. Either way what it did read is real: the books
     * are there and the shelf is usable.
     *
     * What is not true is that this is the whole library, and until now
     * that was reported by falling through to [Idle] — a reader pointed
     * at a catalog of tens of thousands of books got a few hundred of
     * them and no explanation (#219). The notice says only that, and
     * names no cause, because every cause looks the same from here and
     * the advice is the same for all of them.
     *
     * Not a [Failed]: nothing went wrong and there is nothing to retry.
     * The same walk from the same root reads the same pages every time,
     * so the advice is to point Liseur at a narrower shelf rather than
     * to try again.
     */
    data object Partial : CatalogStatus

    /** The stored password could not be read, so the account must be set up again. */
    data object CredentialsLost : CatalogStatus
}

/**
 * Keeps a copy of the connected server's catalog in the library.
 *
 * Mirroring the catalog into the database rather than paging it live
 * means the whole library is there to browse, sort and search while
 * offline, and downloaded books sit next to ones that are still on the
 * server.
 *
 * Which server that is does not reach this far: the [router] hands over
 * whichever [CatalogSource] matches, and the books that come back are
 * already in the same shape whoever sent them.
 */
class RemoteCatalogRepository(
    private val router: RemoteRouter,
    private val serverDao: RemoteServerDao,
    private val bookDao: BookDao,
    private val bookRemoval: BookRemoval,
    /**
     * Whose account a book belongs to is only true until someone signs
     * out, so every write here checks and writes in one go. Anything
     * less and a disconnect landing mid-refresh leaves the new account
     * holding the old one's library.
     */
    private val inTransaction: suspend (suspend () -> Unit) -> Unit = { it() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val networkAvailability: NetworkAvailability = NetworkAvailability { true },
    private val localNetwork: LocalNetworkAccess = LocalNetworkAccess.Unrestricted,
    private val metadataDao: BookMetadataDao? = null,
    private val identityDao: WorkIdentityDao? = null,
    private val fingerprintOf: (suspend (Book) -> BookFingerprint?)? = null,
) {
    private val _status = MutableStateFlow<CatalogStatus>(CatalogStatus.Idle)
    val status: StateFlow<CatalogStatus> = _status.asStateFlow()
    private val refreshing = Mutex()

    /**
     * Starts a refresh that outlives the screen that asked for it.
     *
     * Connecting an account is a way of saying "show me these books",
     * and the settings screen is usually left the moment it turns green
     * — long before a catalog of any size has been read. Tying the fetch
     * to that screen's lifetime is how the library ends up empty until
     * the app is restarted.
     *
     * Waits for a walk already in flight rather than standing down, and
     * this is the one caller that may. An account that has just changed
     * is precisely when the old account's walk is still going, and it
     * will throw its own result away on noticing — so dropping this one
     * too leaves the new account's shelf empty until somebody pulls it
     * down by hand. Every other caller has a screen behind it that can
     * see a refresh is already running.
     */
    fun refreshDetached(andThen: suspend (CatalogRefresh) -> Unit = {}) {
        scope.launch {
            // Nothing on this errand has a screen behind it to catch a
            // surprise, and an uncaught one in a detached scope takes
            // the whole app down. IO troubles are already handled inside;
            // this is for the failure nobody predicted.
            val refreshed = try {
                refreshing.withLock { refreshLocked() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "The catalog refresh failed unexpectedly", e)
                CatalogRefresh.None
            }
            // Whatever follows a refresh -- reconciling where the new
            // account's books were read -- belongs to the same errand and
            // must outlive the screen just as the refresh itself does.
            runCatching { andThen(refreshed) }
        }
    }

    /** Pulls the catalog and folds it into the library. Safe to call often. */
    suspend fun refresh(): CatalogRefresh {
        if (!refreshing.tryLock()) return CatalogRefresh.None
        return try {
            refreshLocked()
        } finally {
            refreshing.unlock()
        }
    }

    /** The refresh itself, with the turn already taken. */
    private suspend fun refreshLocked(): CatalogRefresh {
        try {
            val server = serverDao.get() ?: run {
                _status.value = CatalogStatus.Idle
                return CatalogRefresh.None
            }
            // Everything about the request comes from the one row that
            // was read, so a sign-in landing now cannot have this send
            // the new account's secret to the old account's server.
            val credentials = server.credentials ?: run {
                _status.value = CatalogStatus.CredentialsLost
                return CatalogRefresh.None
            }
            val client = router.catalogFor(server.kind) ?: run {
                _status.value = CatalogStatus.Idle
                return CatalogRefresh.None
            }
            // A connection with no catalog is not a broken one. A
            // Custom server may be nothing but a KOReader sync address,
            // and there is simply nothing here to pull; saying so
            // quietly is the difference between that and a failure the
            // reader is asked to do something about.
            val catalogUrl = server.catalogUrl ?: run {
                _status.value = CatalogStatus.Idle
                return CatalogRefresh.None
            }
            // Said rather than attempted: the pull would end here anyway,
            // several stalled connections later, and a refresh that
            // reports nothing looks like a gesture that did not register.
            if (!networkAvailability.isAvailable()) {
                _status.value = CatalogStatus.Failed(SyncFailure.Offline)
                return CatalogRefresh.None
            }
            // Same reasoning, one rung further in: a server on a network
            // the phone is blocking swallows the connection rather than
            // refusing it, so a pull-to-refresh that is not stopped here
            // is fifteen seconds of spinner and a puzzling timeout.
            if (localNetwork.blocks(server.baseUrl)) {
                _status.value = CatalogStatus.Failed(SyncFailure.LocalNetworkBlocked)
                return CatalogRefresh.None
            }

            _status.value = CatalogStatus.Refreshing
            return try {
                // Before the catalog is read, not after: a claim made offline has to
                // reach the server first, or the pull it races would merge against a
                // personal layer the server has never been told about.
                retryPendingSeriesClaims(server, credentials)
                val changes = client.changes(catalogUrl, credentials, server.catalogCursor)
                val candidates = if (changes == null) emptyList() else matchCandidates(retryUnreadable = !changes.full)
                val localDigest = if (candidates.isEmpty()) null else {
                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                    candidates.forEach {
                        val row = org.json.JSONArray(listOf(it.id, it.url, it.modifiedAt, it.sha256)).toString()
                        digest.update(row.toByteArray(Charsets.UTF_8))
                    }
                    android.util.Base64.encodeToString(digest.digest(), android.util.Base64.NO_WRAP)
                }
                val changedShas = changes?.books.orEmpty().mapNotNull { it.sha256?.lowercase() }.toSet()
                val mightMatch = candidates.any { it.sha256?.lowercase() in changedShas }
                val hadOverlap = server.catalogLocalDigest?.startsWith("overlap:") == true
                // Liseur-sync replaces the catalog ID when the bytes change. A changed
                // row with a different SHA cannot break a previous match, but a removal can.
                val preservesMatches = changes != null && changes.removed.isEmpty() &&
                    (changes.books.isEmpty() || server.kind == ServerKind.LISEUR_SYNC &&
                        changes.books.none { it.sha256.isNullOrBlank() })
                if (changes != null && !changes.full && !bookDao.hasSuspectedCatalogRemovals() &&
                    localDigest == server.catalogLocalDigest?.removePrefix("overlap:") &&
                    !mightMatch && (!hadOverlap || preservesMatches)) {
                    val browseIds = serverDao.browseServers().filter {
                        it.kind == server.kind && it.accountKey == server.accountKey
                    }.mapTo(mutableSetOf()) { it.id }
                    forAccount(server) {
                        val ids = changes.books.map { it.remoteId }
                        val known = bookDao.byRemoteUuidsWithin(ids, browseIds.toList()) +
                            bookDao.getByUrls(ids.map(server.kind::remoteUrl))
                        store(KnownBooks(known.distinctBy { it.url }.sortedBy { it.browseServerId == null }),
                            server.kind, catalogUrl, changes.books, browseIds)
                        val removed = bookDao.byRemoteUuids(changes.removed)
                        removeConfirmed(removed, server.accountKey)
                        serverDao.finishCatalog(System.currentTimeMillis(), changes.cursor, server.catalogLocalDigest)
                    }
                    _status.value = CatalogStatus.Idle
                    return CatalogRefresh(completed = true, accountKey = server.accountKey, snapshot = null)
                }
                val seen = mutableSetOf<String>()
                // What is already known, read once. Doing it per book was
                // a query each against an unindexed column, so the cost of
                // folding a catalog in grew with the square of the shelf.
                val allKnown = bookDao.allOnce()
                val fingerprintsByUrl = identityDao?.freshFingerprints().orEmpty()
                    .associateTo(mutableMapOf()) { it.bookUrl to it.sha256.lowercase() }
                if (server.kind == ServerKind.LISEUR_SYNC && fingerprintOf != null) {
                    allKnown
                        .filter {
                            it.browseServerId == null &&
                                it.remoteUuid == null &&
                                it.openableUrl != null &&
                                !it.hidden &&
                                it.url !in fingerprintsByUrl
                        }
                        .forEach { book ->
                            fingerprintOf(book)?.sha256?.takeIf { it.isNotBlank() }?.let { sha ->
                                fingerprintsByUrl[book.url] = sha.lowercase()
                            }
                        }
                }
                val unlinkedLocalShas = uniqueUnlinkedLocalBySha(allKnown, fingerprintsByUrl).keys
                val browseServers = serverDao.browseServers().filter {
                    it.kind == server.kind && it.accountKey == server.accountKey
                }
                val promotableBrowseIds = browseServers.mapTo(mutableSetOf()) { it.id }
                // A saved catalog has its own URL for reading history. When
                // the same account becomes the connected catalog, its exact
                // remote id is enough to adopt that row and keep the URL.
                // Main-catalog rows go last so an existing main row remains
                // authoritative if a duplicate is already present.
                val known = KnownBooks(
                    allKnown.filter { it.browseServerId?.let(promotableBrowseIds::contains) == true } +
                        allKnown.filter { it.browseServerId == null },
                    sha256Hints = unlinkedLocalShas,
                )
                val deferredLegacy = mutableListOf<RemoteBook>()
                val deferredSha256 = mutableListOf<RemoteBook>()
                val dedupCandidates = mutableListOf<RemoteBook>()
                val remoteIdsBySha256 = mutableMapOf<String, MutableSet<String>>()
                val shasByRemoteId = mutableMapOf<String, MutableSet<String>>()
                val latestRemoteById = mutableMapOf<String, RemoteBook>()
                val walk = client.allBooks(catalogUrl, credentials) { page ->
                    page.forEach { remote ->
                        seen += remote.remoteId
                        latestRemoteById[remote.remoteId] = remote
                        remote.sha256?.takeIf { it.isNotBlank() }?.lowercase()?.let { sha ->
                            remoteIdsBySha256.getOrPut(sha) { mutableSetOf() }.add(remote.remoteId)
                            shasByRemoteId.getOrPut(remote.remoteId) { mutableSetOf() }.add(sha)
                        }
                    }
                    forAccount(server) {
                        store(
                            known = known,
                            kind = server.kind,
                            baseUrl = catalogUrl,
                            books = page,
                            promotableBrowseIds = promotableBrowseIds,
                            deferLegacy = server.kind == ServerKind.CUSTOM,
                            deferredLegacy = deferredLegacy,
                            deferredSha256 = deferredSha256,
                            dedupCandidates = dedupCandidates,
                        )
                    }
                }
                if (walk.complete && deferredLegacy.isNotEmpty()) {
                    val distinctDeferredLegacy = deferredLegacy.distinctBy { it.remoteId }
                    val uniqueLegacyKeys = distinctDeferredLegacy
                        .groupingBy { it.title to it.author }
                        .eachCount()
                        .filterValues { it == 1 }
                        .keys
                    forAccount(server) {
                        store(
                            known = known,
                            kind = server.kind,
                            baseUrl = catalogUrl,
                            books = distinctDeferredLegacy,
                            promotableBrowseIds = promotableBrowseIds,
                            legacyKeys = uniqueLegacyKeys,
                        )
                    }
                }
                if (walk.complete && (deferredSha256.isNotEmpty() || dedupCandidates.isNotEmpty())) {
                    val conflictingRemoteIds = shasByRemoteId
                        .filterValues { it.size > 1 }
                        .keys
                    val uniqueRemoteShas = remoteIdsBySha256
                        .filterValues { ids -> ids.size == 1 && ids.single() !in conflictingRemoteIds }
                        .keys
                    if (deferredSha256.isNotEmpty()) {
                        val latestDeferred = deferredSha256
                            .map { it.remoteId }
                            .distinct()
                            .mapNotNull { latestRemoteById[it] }
                        reconcileDeferredSha256(
                            server = server,
                            catalogUrl = catalogUrl,
                            known = known,
                            promotableBrowseIds = promotableBrowseIds,
                            deferred = latestDeferred,
                            uniqueRemoteShas = uniqueRemoteShas,
                            conflictingRemoteIds = conflictingRemoteIds,
                        )
                    }
                    if (dedupCandidates.isNotEmpty()) {
                        val latestCandidates = dedupCandidates
                            .map { it.remoteId }
                            .distinct()
                            .mapNotNull { latestRemoteById[it] }
                        cleanupSha256Duplicates(
                            server = server,
                            catalogUrl = catalogUrl,
                            known = known,
                            candidates = latestCandidates,
                            uniqueRemoteShas = uniqueRemoteShas,
                            conflictingRemoteIds = conflictingRemoteIds,
                        )
                    }
                }
                if (!walk.complete) {
                    // A walk that stopped short has not seen the whole
                    // library, so nothing may be removed for being absent
                    // from it and nothing may be told this is current.
                    //
                    // Through the account guard like every other write
                    // here, because the status is about a server: one
                    // signed out of while this was in flight must not
                    // leave its notice over the next account's shelf.
                    Log.i(TAG, "The catalog walk did not finish; keeping what is known")
                    forAccount(server) {
                        _status.value = CatalogStatus.Partial
                    }
                    return CatalogRefresh.None
                }
                // Someone may have disconnected or signed in elsewhere
                // while this was in flight. Writing now would delete the
                // new account's books, or bring the old account back from
                // the dead, so the whole answer is dropped instead.
                forAccount(server) {
                    if (server.shelfLimit == null) reconcileVanished(seen, server.accountKey)
                    val overlap = candidates.any { it.sha256?.lowercase() in remoteIdsBySha256 }
                    val savedDigest = if (overlap && localDigest != null) "overlap:$localDigest" else localDigest
                    serverDao.finishCatalog(System.currentTimeMillis(), changes?.cursor, savedDigest)
                }
                _status.value = CatalogStatus.Idle
                CatalogRefresh(
                    completed = true,
                    accountKey = server.accountKey,
                    snapshot = walk.snapshot,
                )
            } catch (e: AccountChanged) {
                Log.i(TAG, "The account changed while the catalog was being read; dropping it", e)
                _status.value = CatalogStatus.Idle
                CatalogRefresh.None
            } catch (e: RemoteHttpFailure) {
                // Already carries its meaning: a refused sign-in, a
                // server in trouble, an answer that was not a catalog.
                Log.i(TAG, "The server would not give up its catalog")
                _status.value = CatalogStatus.Failed(e.reason)
                CatalogRefresh.None
            } catch (e: SocketTimeoutException) {
                // Before the catch below, because this is one too. A
                // server that is answering slowly is not a server that
                // cannot be reached, and waiting is the right advice
                // where checking the address is not.
                Log.i(TAG, "The catalog took too long to arrive")
                _status.value = CatalogStatus.Failed(SyncFailure.Timeout)
                CatalogRefresh.None
            } catch (e: IOException) {
                Log.i(TAG, "Could not refresh the catalog", e)
                _status.value = CatalogStatus.Failed(SyncFailure.Offline)
                CatalogRefresh.None
            }
        } finally {
            // Cancellation and anything unforeseen both arrive here
            // still marked as refreshing. A spinner that never stops is
            // worse than any wrong message, so nothing leaves without a
            // settled answer. Idle rather than a failure: by far the
            // usual way to land here is the screen going away, which is
            // nobody's fault and should not accuse the server of
            // anything. A genuine surprise still travels on unswallowed.
            if (_status.value is CatalogStatus.Refreshing) {
                _status.value = CatalogStatus.Idle
            }
        }
    }

    private suspend fun matchCandidates(retryUnreadable: Boolean): List<CatalogMatchCandidate> {
        val candidates = bookDao.catalogMatchCandidates()
        if (!retryUnreadable || fingerprintOf == null) return candidates

        val missing = candidates.filter { it.sha256 == null }.map { it.url }
        var recovered = false
        missing.chunkedForSql { urls ->
            for (book in bookDao.getByUrls(urls)) {
                if (fingerprintOf(book) != null) recovered = true
            }
        }
        return if (recovered) bookDao.catalogMatchCandidates() else candidates
    }

    suspend fun search(query: String): List<RemoteBook> {
        if (!networkAvailability.isAvailable()) return emptyList()
        val server = serverDao.get() ?: return emptyList()
        val credentials = server.credentials ?: return emptyList()
        val client = router.catalogFor(server.kind) ?: return emptyList()
        // Nothing to search when there is no catalog. See `refresh`.
        val catalogUrl = server.catalogUrl ?: return emptyList()
        return try {
            client.search(catalogUrl, credentials, query)
        } catch (e: IOException) {
            Log.i(TAG, "Could not search the catalog", e)
            emptyList()
        }
    }

    /** Tries each durable local claim once; failures stay on the row for the next refresh. */
    suspend fun retryPendingSeriesClaims() {
        val server = serverDao.get()
        if (server == null) {
            // Nobody left to answer a claim raised before signing out.
            bookDao.discardPendingSeriesClaims()
            return
        }
        if (!networkAvailability.isAvailable()) return
        val credentials = server.credentials ?: return
        retryPendingSeriesClaims(server, credentials)
    }

    private suspend fun retryPendingSeriesClaims(server: RemoteServer, credentials: RemoteCredentials) {
        if (server.kind != ServerKind.LISEUR_SYNC || !server.canManageLibrary) {
            // Komga and calibre-web never speak this protocol, so a claim raised
            // against either would sit pending forever otherwise, freezing the
            // row's series fields at whatever they were when it was made.
            bookDao.discardPendingSeriesClaims()
            return
        }
        val claims = router.seriesClaimsFor(server.kind) ?: return
        // Snapshot first. A response may update the row and must not change this pass's work list.
        bookDao.pendingSeriesClaims().forEach { book ->
            val timestamp = book.userSeriesUpdatedAt ?: return@forEach
            try {
                val layers = if (book.seriesClaimReset) {
                    claims.resetPersonalSeries(server.baseUrl, credentials, book)
                } else {
                    // A book-level claim writes the same personal layer the shelf-order
                    // route writes, so it must carry the position too. Sending none would
                    // renumber a shelf that was dragged into order moments earlier.
                    val name = if (book.seriesOverridden) book.userSeriesName else book.seriesName
                    // Nothing to claim, and no name to hang a claim on. Pushing here would
                    // turn "this book has no series yet" into "this reader says it has none".
                    if (name == null && !book.seriesOverridden) return@forEach
                    val index = if (book.indexOverridden) book.userSeriesIndex else null
                    claims.setPersonalSeries(server.baseUrl, credentials, book, name, index)
                } ?: return@forEach
                // The response answers this account's request; a sign-out or
                // account switch that landed during it must not let it write.
                forAccount(server) {
                    when (layers.outcome) {
                        "stale" -> bookDao.updatePendingSeriesClaimRevision(
                            book.url, timestamp, layers.personalUpdatedAt,
                        )
                        "applied", "duplicate", null -> bookDao.acknowledgeSeriesClaim(
                            url = book.url,
                            expectedUserSeriesUpdatedAt = timestamp,
                            seriesId = layers.personal?.firstOrNull()?.id,
                            personalSeriesUpdatedAt = layers.personalUpdatedAt,
                        )
                    }
                }
            } catch (e: AccountChanged) {
                Log.i(TAG, "The account changed while a series claim was in flight; stopping the retry pass", e)
                return
            } catch (e: IOException) {
                Log.i(TAG, "Could not push the series claim", e)
            }
        }
    }

    private suspend fun store(
        known: KnownBooks,
        kind: ServerKind,
        baseUrl: String,
        books: List<RemoteBook>,
        promotableBrowseIds: Set<Long> = emptySet(),
        deferLegacy: Boolean = false,
        deferredLegacy: MutableList<RemoteBook>? = null,
        legacyKeys: Set<Pair<String, String?>> = emptySet(),
        deferredSha256: MutableList<RemoteBook>? = null,
        dedupCandidates: MutableList<RemoteBook>? = null,
    ) {
        val now = System.currentTimeMillis()
        // What is known was read once before the walk began, so a book
        // this device uploaded and linked while the walk was in flight
        // is missing from it — and the catalog would introduce it all
        // over again as a second row holding none of the reading. One
        // query a page, on the ids this page actually names, is what
        // keeps an upload that raced the catalog from doubling. Books
        // the snapshot already covers are left alone: their snapshot is
        // what the series write below checks itself against.
        val unknown = books.map { it.remoteId }
            .filter { known.findExact(it, kind.remoteUrl(it)) == null }
        // A saved catalog of this account can add a book mid-walk too,
        // and that row is this catalog's to adopt, as in the snapshot.
        if (unknown.isNotEmpty()) {
            val raced = if (promotableBrowseIds.isEmpty()) {
                bookDao.byRemoteUuids(unknown)
            } else {
                bookDao.byRemoteUuidsWithin(unknown, promotableBrowseIds.toList())
            }
            raced.forEach(known::remember)
        }
        // Keyed by URL so a feed that names the same book twice on one
        // page folds into one insert, rather than two rows racing for
        // the same unique URL and being refused.
        val inserts = LinkedHashMap<String, Book>()
        val updates = mutableListOf<CatalogUpdate>()
        val described = LinkedHashMap<String, CatalogRead>()
        books.forEach { remote ->
            val url = kind.remoteUrl(remote.remoteId)
            val normalizedSha = remote.sha256?.takeIf { it.isNotBlank() }?.lowercase()
            if (
                deferLegacy &&
                    deferredLegacy != null &&
                    known.hasLegacyCandidate(remote.remoteId, url, remote.title, remote.author)
            ) {
                deferredLegacy += remote
                return@forEach
            }
            val exact = known.findExact(remote.remoteId, url)
            if (
                exact == null &&
                    deferredSha256 != null &&
                    normalizedSha != null &&
                    known.hasSha256Hint(normalizedSha)
            ) {
                deferredSha256 += remote
                return@forEach
            }
            if (
                exact != null &&
                    dedupCandidates != null &&
                    normalizedSha != null &&
                    known.hasSha256Hint(normalizedSha) &&
                    exact.url == url &&
                    exact.localUri == null &&
                    exact.downloadState == DownloadState.REMOTE
            ) {
                dedupCandidates += remote
            }
            // A book first seen earlier in this walk was written without
            // its generated id coming back, so ask the database for it.
            // One seen earlier on this same page has not landed yet, and
            // the pending row itself is the answer.
            val existing = known.find(
                remote.remoteId,
                url,
                remote.title,
                remote.author,
                (remote.title to remote.author) in legacyKeys,
            )
                ?.let { pending ->
                    if (pending.id == 0L) bookDao.getByUrl(url) ?: pending else pending
                }
            // A row matched on its remote id alone — a local book that
            // was uploaded and linked — keeps its own URL, which is what
            // reading positions hang off; the catalog's spelling of the
            // identity belongs to rows the catalog itself introduced.
            // If the canonical URL is already held by a row linked to a
            // different remote id (e.g. an adopted old-id row), pick a
            // non-colliding remote URL so we never overwrite the adopted row.
            val rowUrl = existing?.takeIf { it.id != 0L }?.url
                ?: if (known.isUrlOccupiedByOther(url, remote.remoteId)) {
                    var suffix = 1
                    var candidate = "$url#catalog"
                    while (known.hasUrl(candidate) || candidate in inserts || bookDao.getByUrl(candidate) != null) {
                        suffix++
                        candidate = "$url#catalog-$suffix"
                    }
                    candidate
                } else {
                    url
                }
            val browseServerId = existing?.browseServerId?.takeIf { it in promotableBrowseIds }
            val catalogEntry = mergeCatalogEntry(remote, existing, rowUrl, baseUrl, now, kind)
            val merged = if (browseServerId != null) {
                catalogEntry.copy(browseServerId = null)
            } else {
                catalogEntry
            }
            known.remember(merged)
            // Before the equality check: a catalog that changed only a
            // description changes nothing on the book row.
            described[rowUrl] = CatalogRead(remote, existing?.linkGeneration ?: 0)
            // Nothing the catalog owns has moved, so writing the row back
            // would only tell the library to sort itself again.
            if (merged == existing) return@forEach
            if (merged.id == 0L) {
                inserts[rowUrl] = merged
            } else {
                updates += CatalogUpdate(
                    book = merged,
                    remote = remote,
                    snapshotUserSeriesUpdatedAt = existing?.userSeriesUpdatedAt,
                    snapshotRemoteUuid = existing?.remoteUuid,
                    snapshotLinkGeneration = existing?.linkGeneration ?: 0,
                    expectedBrowseServerId = browseServerId,
                )
            }
        }
        // Rows the library already has get a narrow update: catalog
        // columns always, and liseur-sync's effective personal-series
        // fields only while the snapshot is still current. What is known
        // was read once before the walk, so a full-row write would put
        // back any local change that happened while the network waited.
        updates.forEach { update ->
            val book = update.book
            val remote = update.remote
            bookDao.updateCatalogFields(
                url = book.url,
                title = remote.title,
                author = remote.author,
                remoteUuid = book.remoteUuid,
                remoteBookId = book.remoteBookId,
                coverUrl = book.coverUrl,
                downloadHref = book.downloadHref,
                downloadFormats = book.downloadFormats,
                remoteUpdatedAt = book.remoteUpdatedAt,
                remotePageCount = book.remotePageCount,
                hasAudiobook = book.hasAudiobook,
                catalogSeriesName = remote.seriesName,
                catalogSeriesIndex = remote.seriesIndex,
                catalogFolderId = remote.folderId,
                catalogSeriesSource = remote.seriesSource,
                userSeriesName = book.userSeriesName,
                userSeriesIndex = book.userSeriesIndex,
                seriesOverridden = book.seriesOverridden,
                indexOverridden = book.indexOverridden,
                userSeriesUpdatedAt = book.userSeriesUpdatedAt,
                expectedUserSeriesUpdatedAt = update.snapshotUserSeriesUpdatedAt,
                seriesId = book.seriesId,
                personalSeriesUpdatedAt = book.personalSeriesUpdatedAt,
                sizeBytes = book.sizeBytes,
                // A book whose content was replaced while the page was
                // in flight was cut loose from this server copy, and
                // must not be linked back to it.
                expectedRemoteUuid = update.snapshotRemoteUuid,
                expectedLinkGeneration = update.snapshotLinkGeneration,
                expectedBrowseServerId = update.expectedBrowseServerId,
                promoteBrowse = update.expectedBrowseServerId != null,
            )
        }
        if (inserts.isNotEmpty()) bookDao.upsertAll(inserts.values.toList())
        metadataDao?.storeCatalog(described)
    }

    private suspend fun reconcileDeferredSha256(
        server: RemoteServer,
        catalogUrl: String,
        known: KnownBooks,
        promotableBrowseIds: Set<Long>,
        deferred: List<RemoteBook>,
        uniqueRemoteShas: Set<String>,
        conflictingRemoteIds: Set<String>,
    ) {
        val adoptedRows = mutableListOf<Book>()
        forAccount(server) {
            val liveBooks = bookDao.allOnce()
            val liveFingerprints = identityDao?.freshFingerprints().orEmpty()
                .associate { it.bookUrl to it.sha256.lowercase() }
            val liveUniqueLocalBySha = uniqueUnlinkedLocalBySha(liveBooks, liveFingerprints)
                .toMutableMap()
            val liveByRemoteUuid = liveBooks
                .filter { it.browseServerId == null }
                .mapNotNull { b -> b.remoteUuid?.let { it to b } }
                .toMap()
            val liveByUrl = liveBooks.associateBy { it.url }
            val fallbackRemotes = mutableListOf<RemoteBook>()
            val now = System.currentTimeMillis()
            deferred.forEach { remote ->
                val url = server.kind.remoteUrl(remote.remoteId)
                val sha = remote.sha256?.takeIf { it.isNotBlank() }?.lowercase()
                val alreadyPresent = liveByRemoteUuid[remote.remoteId] != null || liveByUrl[url] != null
                if (alreadyPresent || remote.remoteId in conflictingRemoteIds || sha == null || sha !in uniqueRemoteShas) {
                    fallbackRemotes += remote
                } else {
                    val candidate = liveUniqueLocalBySha.remove(sha)
                    val adopted = candidate?.let {
                        adoptLocalRow(it, remote, server.kind, catalogUrl, now)
                    }
                    if (adopted != null) {
                        adoptedRows += adopted
                    } else {
                        fallbackRemotes += remote
                    }
                }
            }
            if (fallbackRemotes.isNotEmpty()) {
                store(
                    known = known,
                    kind = server.kind,
                    baseUrl = catalogUrl,
                    books = fallbackRemotes,
                    promotableBrowseIds = promotableBrowseIds,
                )
            }
        }
        adoptedRows.forEach(known::remember)
    }

    private suspend fun cleanupSha256Duplicates(
        server: RemoteServer,
        catalogUrl: String,
        known: KnownBooks,
        candidates: List<RemoteBook>,
        uniqueRemoteShas: Set<String>,
        conflictingRemoteIds: Set<String>,
    ) {
        val eligibleCandidates = candidates.filter { remote ->
            if (remote.remoteId in conflictingRemoteIds) return@filter false
            val sha = remote.sha256?.takeIf { it.isNotBlank() }?.lowercase() ?: return@filter false
            sha in uniqueRemoteShas
        }
        if (eligibleCandidates.isEmpty()) return

        // Enclose uniqueness validation, stub deletion, and local adoption in
        // one top-level BookRemoval transaction so a second local copy with
        // the same SHA cannot arrive between uniqueness check and adoption,
        // while still doing only a single O(N) scan for the entire batch.
        val committedUpdates = mutableListOf<Triple<String, String, Book>>()
        try {
            bookRemoval.together {
                val current = serverDao.get()
                if (current?.accountKey != server.accountKey || current.addedAt != server.addedAt) {
                    throw AccountChanged()
                }
                val liveBooks = bookDao.allOnce()
                val liveFingerprints = identityDao?.freshFingerprints().orEmpty()
                    .associate { it.bookUrl to it.sha256.lowercase() }
                val uniqueLocalBySha = uniqueUnlinkedLocalBySha(liveBooks, liveFingerprints)
                    .toMutableMap()
                val ownersByRemoteUuid = liveBooks
                    .filter { it.browseServerId == null && it.remoteUuid != null }
                    .groupBy { it.remoteUuid!! }

                val now = System.currentTimeMillis()
                eligibleCandidates.forEach { remote ->
                    val sha = remote.sha256!!.lowercase()
                    val stubUrl = server.kind.remoteUrl(remote.remoteId)
                    val local = uniqueLocalBySha[sha] ?: return@forEach
                    if (ownersByRemoteUuid[remote.remoteId]?.singleOrNull()?.url != stubUrl) {
                        return@forEach
                    }
                    if (!bookRemoval.dropCatalogStubForShaAdoption(
                            stubUrl = stubUrl,
                            remoteUuid = remote.remoteId,
                            currentPeerId = server.accountKey,
                        )
                    ) {
                        return@forEach
                    }
                    val merged = adoptLocalRow(local, remote, server.kind, catalogUrl, now)
                        ?: throw AdoptionAborted()
                    uniqueLocalBySha.remove(sha)
                    committedUpdates += Triple(stubUrl, remote.remoteId, merged)
                }
            }
        } catch (_: AdoptionAborted) {
            committedUpdates.clear()
        }
        committedUpdates.forEach { (stubUrl, remoteId, merged) ->
            known.forget(stubUrl, remoteId)
            known.remember(merged)
        }
    }

    /**
     * Links [remote] onto an already-validated unlinked [local] row inside an
     * active transaction. Returns the merged [Book] when the guarded update
     * touched the row, or `null` without mutating [KnownBooks] or metadata.
     */
    private suspend fun adoptLocalRow(
        local: Book,
        remote: RemoteBook,
        kind: ServerKind,
        baseUrl: String,
        now: Long,
    ): Book? {
        val merged = mergeCatalogEntry(
            remote = remote,
            existing = local,
            url = local.url,
            baseUrl = baseUrl,
            now = now,
            kind = kind,
            initialAdoption = true,
        )
        val rowsUpdated = bookDao.updateCatalogFields(
            url = local.url,
            title = remote.title,
            author = remote.author,
            remoteUuid = merged.remoteUuid,
            remoteBookId = merged.remoteBookId,
            coverUrl = merged.coverUrl,
            downloadHref = merged.downloadHref,
            downloadFormats = merged.downloadFormats,
            remoteUpdatedAt = merged.remoteUpdatedAt,
            remotePageCount = merged.remotePageCount,
            hasAudiobook = merged.hasAudiobook,
            catalogSeriesName = remote.seriesName,
            catalogSeriesIndex = remote.seriesIndex,
            catalogFolderId = remote.folderId,
            catalogSeriesSource = remote.seriesSource,
            userSeriesName = merged.userSeriesName,
            userSeriesIndex = merged.userSeriesIndex,
            seriesOverridden = merged.seriesOverridden,
            indexOverridden = merged.indexOverridden,
            userSeriesUpdatedAt = merged.userSeriesUpdatedAt,
            expectedUserSeriesUpdatedAt = local.userSeriesUpdatedAt,
            seriesId = merged.seriesId,
            personalSeriesUpdatedAt = merged.personalSeriesUpdatedAt,
            sizeBytes = merged.sizeBytes,
            expectedRemoteUuid = null,
            expectedLinkGeneration = local.linkGeneration,
            expectedBrowseServerId = null,
            promoteBrowse = false,
            markSeriesClaimPending = merged.seriesClaimPending && !local.seriesClaimPending,
        )
        if (rowsUpdated != 1) return null
        metadataDao?.storeCatalog(mapOf(local.url to CatalogRead(remote, local.linkGeneration)))
        return merged
    }

    /**
     * Decides what a finished walk means for the books it did not name.
     *
     * Not by removing them: a book absent from one walk is only
     * suspected of having gone. Every catalog here is read a page at a
     * time by offset, and a catalog edited between two of those requests
     * shifts under the offset, so a book still on the server is never
     * sent — while every check on the envelope passes, because a
     * deletion and an addition together leave the declared count exactly
     * where it was. Believing a single absence is how the reader loses a
     * book, and with it their place, their sittings and their history.
     *
     * So absence must be seen by two finished walks running. The first
     * marks; the second acts, and does what this always did — a book
     * with no file goes, one on the device keeps its file and loses its
     * link. A book the reader uploaded always keeps its entry and only
     * loses the link. Being named again at any point clears the mark, including by
     * a walk that never finished, which is done as the page is stored.
     *
     * The cost is that a book genuinely deleted on the server lingers
     * until the refresh after next. That is the right way round: an
     * extra refresh showing a book that has gone is a moment's
     * confusion, and the alternative is unrecoverable.
     */
    private suspend fun reconcileVanished(seenUuids: Set<String>, accountKey: String) {
        val remote = bookDao.allRemote()
        val gone = remote.filter { it.remoteUuid !in seenUuids }
        val (confirmed, suspected) = gone.partition { it.catalogMissingSince != null }
        removeConfirmed(confirmed, accountKey)
        val now = System.currentTimeMillis()
        suspected.map { it.url }.chunkedForSql { bookDao.markCatalogMissing(it, now) }
        // Storing a page already clears the mark on everything it names,
        // so this ought to find nothing. It stays because the invariant
        // it keeps -- named means unmarked -- is what stops a single
        // absence being fatal, and it should not depend on one write in
        // another file continuing to be unconditional.
        remote
            .filter { it.remoteUuid in seenUuids && it.catalogMissingSince != null }
            .map { it.url }
            .chunkedForSql { bookDao.clearCatalogMissing(it) }
    }

    private suspend fun removeConfirmed(confirmed: List<Book>, accountKey: String) {
        // Only rows the catalog itself introduced are the catalog's to
        // delete. A book of the reader's own that was uploaded and
        // linked is not one: its file is its URL rather than a
        // download, so the test below would read it as having nothing
        // to open, and deleting it would take every page ever read of
        // it. It keeps its entry and only loses the link. A walk that
        // began before the upload cannot have seen its id, which is
        // one more reason a single absence only marks it.
        val (catalogRows, uploaded) = confirmed.partition { ServerKind.isRemoteUrl(it.url) }
        uploaded.map { it.url }.chunkedForSql { bookRemoval.unlinkVanishedUploads(it, accountKey) }
        // Only a book with a file of its own is worth keeping. One that
        // was queued or failed has nothing to read, so it goes with the
        // rest rather than staying as a row that can never be opened.
        val (onDevice, noFile) = catalogRows.partition { it.localUri != null }
        noFile.map { it.url }.chunkedForSql { bookRemoval.deleteByUrls(it) }
        // A book that is here but no longer there keeps its file and loses
        // its link: syncing it would keep asking the server about an id it
        // has forgotten, and be told no every time.
        onDevice.map { it.url }.chunkedForSql { bookDao.unlinkFromRemote(it) }
    }

    /**
     * Runs [work] only if [server] is still the connected account, with
     * the check and the work in the same transaction so that nothing can
     * sign out in between.
     *
     * Checks `addedAt` alongside `accountKey`: a disconnect deletes the
     * row outright, so reconnecting the same catalog gets a fresh
     * `addedAt` even though the key string, built from the address and
     * username, comes out identical. Without this, an old walk still
     * running from before that disconnect would pass an accountKey-only
     * check and write its stale checkpoint into the new connection.
     */
    private suspend fun forAccount(server: RemoteServer, work: suspend () -> Unit) {
        var changed = false
        inTransaction {
            val current = serverDao.get()
            if (current?.accountKey != server.accountKey || current.addedAt != server.addedAt) {
                changed = true
            } else {
                work()
            }
        }
        if (changed) throw AccountChanged()
    }

    /** Thrown to abandon a run whose account is no longer the current one. */
    private class AccountChanged : IOException("The connected account changed")

    /** Thrown inside a per-candidate cleanup transaction to roll back stub deletion. */
    private class AdoptionAborted : RuntimeException()

    private companion object {
        const val TAG = "RemoteCatalog"
    }
}

/**
 * How many URLs to name in one statement.
 *
 * `IN (:urls)` binds a variable per book and SQLite refuses more than
 * 999 of them before API 31. A whole library can vanish from a catalog
 * at once — a misconfigured server, a library unshared — and the throw
 * would land in the middle of the reconciliation.
 */
private const val URL_CHUNK = 500

/** Runs [write] over the URLs in batches SQLite will accept, and not at all for none. */
private suspend fun List<String>.chunkedForSql(write: suspend (List<String>) -> Unit) {
    if (isEmpty()) return
    chunked(URL_CHUNK).forEach { write(it) }
}

/**
 * What a catalog refresh left behind.
 *
 * [completed] is what everything else hangs on: only a walk that reached
 * the end of the catalog has seen the whole library, and only such a
 * walk may be reused in place of asking the server again.
 */
data class CatalogRefresh(
    val completed: Boolean,
    val accountKey: String? = null,
    val snapshot: CatalogSnapshot? = null,
) {
    /**
     * The walk offered to a position sync, or null when there is nothing
     * worth offering. Refusing one from another account is the point:
     * reading progress belongs to whoever was signed in when it was read.
     */
    fun forSync(): SyncSnapshot? {
        if (!completed) return null
        val account = accountKey ?: return null
        return snapshot?.let { SyncSnapshot(account, it) }
    }

    companion object {
        /** Nothing was read, so nothing may be concluded from it. */
        val None = CatalogRefresh(completed = false)
    }
}

/**
 * The library as it stood when a refresh began, by both of the names a
 * catalog entry can be recognised by.
 *
 * Every book is here, not only the ones linked to a server: a downloaded
 * book that was unlinked when it vanished from the catalog has no UUID
 * left, and if it comes back it must attach to the row it already has
 * rather than collide with it over the URL.
 */
private fun uniqueUnlinkedLocalBySha(
    books: List<Book>,
    fingerprintsByUrl: Map<String, String>,
): Map<String, Book> =
    books
        .filter {
            it.browseServerId == null &&
                it.remoteUuid == null &&
                it.openableUrl != null &&
                !it.hidden
        }
        .mapNotNull { book -> fingerprintsByUrl[book.url]?.let { sha -> sha to book } }
        .groupBy({ it.first }, { it.second })
        .filterValues { it.size == 1 }
        .mapValues { it.value.single() }

private class KnownBooks(
    books: List<Book>,
    private val sha256Hints: Set<String> = emptySet(),
) {
    private val byUuid = books.mapNotNull { book -> book.remoteUuid?.let { it to book } }.toMap()
        .toMutableMap()
    private val byUrl = books.associateBy { it.url }.toMutableMap()
    private val legacyGrimmory = books
        .filter {
            it.url.startsWith("grimmory:") &&
                it.remoteUuid != null &&
                it.openableUrl != null
        }
        .groupBy { it.title to it.author }
        .filterValues { it.size == 1 }
        .mapValuesTo(mutableMapOf()) { it.value.single() }

    fun findExact(remoteId: String, url: String): Book? =
        byUuid[remoteId] ?: byUrl[url]?.takeIf { it.remoteUuid == null || it.remoteUuid == remoteId }

    fun hasUrl(url: String): Boolean = url in byUrl

    fun isUrlOccupiedByOther(url: String, remoteId: String): Boolean {
        val holder = byUrl[url] ?: return false
        return holder.remoteUuid != null && holder.remoteUuid != remoteId
    }

    /** Which remote books are already here, so a walk can skip them. */
    fun remoteIds(): Set<String> = byUuid.keys.toSet()

    fun hasSha256Hint(sha256: String): Boolean = sha256 in sha256Hints

    fun hasLegacyCandidate(remoteId: String, url: String, title: String, author: String?): Boolean =
        findExact(remoteId, url) == null &&
            url.startsWith("custom:") &&
            legacyGrimmory.containsKey(title to author)

    fun find(
        remoteId: String,
        url: String,
        title: String,
        author: String?,
        allowLegacy: Boolean,
    ): Book? =
        findExact(remoteId, url)
            ?: allowLegacy.takeIf { it }
                ?.let {
                    url.takeIf { it.startsWith("custom:") }
                }
                ?.let { legacyGrimmory.remove(title to author) }

    fun remember(book: Book) {
        book.remoteUuid?.let { byUuid[it] = book }
        byUrl[book.url] = book
        legacyGrimmory.remove(book.title to book.author)
    }

    fun forget(url: String, remoteUuid: String?) {
        byUrl.remove(url)
        if (remoteUuid != null && byUuid[remoteUuid]?.url == url) {
            byUuid.remove(remoteUuid)
        }
    }
}

/**
 * A catalog row ready to write, tied to the local series revision from
 * which it was calculated. Keeping the snapshot value named prevents a
 * future cleanup from accidentally comparing the database with the new
 * value and turning the optimistic-lock check into a tautology.
 */
private data class CatalogUpdate(
    val book: Book,
    val remote: RemoteBook,
    val snapshotUserSeriesUpdatedAt: Long?,
    val snapshotRemoteUuid: String?,
    val snapshotLinkGeneration: Long,
    val expectedBrowseServerId: Long?,
)


/**
 * Folds a catalog entry into what is already known about a book.
 *
 * The catalog's fields and liseur-sync's effective personal-series
 * claim are taken from the feed. Everything else — whether the book has
 * been downloaded and when, how far it was read, whether it was
 * finished — belongs to this device, and a routine refresh has no
 * business resetting it. The DAO still checks that the personal-series
 * snapshot is current before writing that part.
 */
internal fun mergeCatalogEntry(
    remote: RemoteBook,
    existing: Book?,
    url: String,
    baseUrl: String,
    now: Long,
    kind: ServerKind = ServerKind.KOMGA,
    initialAdoption: Boolean = false,
): Book {
    val book = existing ?: Book(
        url = url,
        title = remote.title,
        author = remote.author,
        // A downloaded book has a cover extracted from the file itself;
        // until then the catalog's cover URL is what gets shown.
        coverPath = null,
        source = null,
        addedAt = now,
        lastOpenedAt = null,
        downloadState = DownloadState.REMOTE,
    )
    // What the server says wins, and what it leaves out is filled in by
    // whatever the file itself said when it was indexed. A feed that
    // names a series without numbering it should not throw away a number
    // the EPUB was carrying all along.
    val series = mergeSeries(
        catalog = SeriesMetadata(remote.seriesName, remote.seriesIndex, remote.seriesId),
        file = SeriesMetadata(book.fileSeriesName, book.fileSeriesIndex),
    )
    // The catalog book timestamp is unrelated to the personal claim and may
    // come from another clock. Only its own revision decides what may be adopted.
    //
    // A book this device has already had acknowledged counts too, even when the
    // catalog now reports no claim at all: that is a withdrawal made on another
    // device, and reading it as "no news" would leave this shelf alone forever.
    val preserveLocalPersonalSeries = initialAdoption &&
        (book.seriesOverridden || book.indexOverridden) &&
        book.personalSeriesUpdatedAt == null
    val serverPersonalWins = kind == ServerKind.LISEUR_SYNC &&
        !preserveLocalPersonalSeries &&
        !book.seriesClaimPending &&
        (remote.seriesClaimUpdatedAt != null || book.personalSeriesUpdatedAt != null)
    val personalMembership = remote.series.firstOrNull { it.source == "personal" }
    val userSeriesName = when {
        serverPersonalWins && remote.seriesSource == "personal" -> personalMembership?.name
        serverPersonalWins -> null
        else -> book.userSeriesName
    }
    val userSeriesIndex = when {
        serverPersonalWins && remote.seriesSource == "personal" -> personalMembership?.position
        serverPersonalWins -> null
        else -> book.userSeriesIndex
    }
    val seriesOverridden = when {
        serverPersonalWins -> remote.seriesSource == "personal"
        else -> book.seriesOverridden
    }
    val indexOverridden = when {
        serverPersonalWins -> remote.seriesSource == "personal"
        else -> book.indexOverridden
    }
    val userSeriesUpdatedAt = when {
        preserveLocalPersonalSeries && kind == ServerKind.LISEUR_SYNC ->
            book.userSeriesUpdatedAt ?: now
        serverPersonalWins && remote.seriesSource == "personal" -> remote.seriesClaimUpdatedAt
        serverPersonalWins -> null
        else -> book.userSeriesUpdatedAt
    }
    // Work out the effective shelf from the refresh snapshot. The DAO
    // applies it only if that snapshot's local-series timestamp still
    // matches; otherwise the concurrent local edit remains effective.
    val filed = effectiveSeries(
        name = if (seriesOverridden) {
            SeriesOverride(userSeriesName, userSeriesIndex)
        } else {
            null
        },
        index = userSeriesIndex,
        indexOverridden = indexOverridden,
        source = series,
    )
    val effectiveTitle = book.userTitle?.takeIf { book.titleOverridden && it.isNotEmpty() } ?: remote.title
    val effectiveAuthor = if (book.authorOverridden) {
        book.userAuthor?.ifEmpty { null }
    } else {
        remote.author ?: book.fileAuthor
    }
    return book.copy(
        url = url,
        title = effectiveTitle,
        author = effectiveAuthor,
        catalogTitle = remote.title,
        catalogAuthor = remote.author,
        remoteUuid = remote.remoteId,
        remoteBookId = remote.calibreBookId,
        // A link out of a catalog Liseur has a client for is rebuilt
        // onto the address that answered, because a self-hosted server
        // behind a proxy advertises a host the phone cannot reach. A
        // plain OPDS catalog gets the opposite treatment: its links
        // were made absolute against the document they came out of, and
        // re-rooting one would point a cover on another host at this
        // one. See `ServerKind.linksAreAbsolute`.
        coverUrl = remote.coverHref?.let {
            if (kind.linksAreAbsolute) it else RemoteUrl.resolve(baseUrl, it)
        },
        downloadHref = remote.downloadHref,
        downloadFormats = DownloadFormats.encode(remote.formats),
        remoteUpdatedAt = remote.updatedAt,
        remotePageCount = remote.pageCount,
        hasAudiobook = remote.hasAudiobook,
        // A catalog page that leaves the size out should not erase a
        // figure an earlier one gave: only calibre-web's paged feed
        // carries it consistently, and losing it silently would make
        // the bulk-download estimate worse over time, not better.
        sizeBytes = remote.sizeBytes ?: book.sizeBytes,
        seriesName = filed.name,
        seriesIndex = filed.index,
        // A shelf id is what the reorder route speaks through, so losing one
        // costs the reader the ability to drag that shelf. Keep the id already
        // stored when this refresh carries no membership to replace it with.
        seriesId = when {
            preserveLocalPersonalSeries -> null
            seriesOverridden -> personalMembership?.id ?: book.seriesId
            else -> series.id
        },
        catalogSeriesName = remote.seriesName,
        catalogSeriesIndex = remote.seriesIndex,
        catalogFolderId = remote.folderId,
        catalogSeriesSource = remote.seriesSource,
        userSeriesName = userSeriesName,
        userSeriesIndex = userSeriesIndex,
        seriesOverridden = seriesOverridden,
        indexOverridden = indexOverridden,
        userSeriesUpdatedAt = userSeriesUpdatedAt,
        seriesClaimPending = if (preserveLocalPersonalSeries && kind == ServerKind.LISEUR_SYNC) {
            true
        } else {
            book.seriesClaimPending
        },
        // Verbatim when the server had the say, so that a withdrawal on another
        // device clears the revision instead of leaving one that keeps claiming
        // the personal layer still exists. A pending edit keeps its own.
        personalSeriesUpdatedAt = if (serverPersonalWins) {
            remote.seriesClaimUpdatedAt
        } else {
            book.personalSeriesUpdatedAt
        },
        // The catalog is naming this book, so whatever an earlier walk
        // failed to find, it was not this. Clearing it here rather than
        // only at the end of a walk is deliberate: an unfinished walk
        // still stores its pages, and a book it saw must not be left one
        // absence away from deletion. It also makes a row that differs
        // by nothing else fail the "unchanged, skip it" test in `store`,
        // which is what carries the clear as far as the database.
        catalogMissingSince = null,
    )
}
