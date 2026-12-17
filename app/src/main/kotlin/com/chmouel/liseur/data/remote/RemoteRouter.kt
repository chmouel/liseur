package com.chmouel.liseur.data.remote

import com.chmouel.liseur.data.db.RemoteServerDao
import com.chmouel.liseur.sync.LibrarySyncBackend

/**
 * Sends a request to whichever implementation matches the connected
 * server.
 *
 * One server is connected at a time, so its [ServerKind] is the whole
 * decision. Keeping it in one place means the rest of the app — the
 * library, the download worker, the sync coordinator — never learns
 * that there is more than one kind of server.
 */
class RemoteRouter(
    private val serverDao: RemoteServerDao,
    private val catalogs: Map<ServerKind, CatalogSource>,
    private val files: Map<ServerKind, FileSource>,
    private val positions: Map<ServerKind, PositionSync>,
    private val seriesClaims: Map<ServerKind, SeriesClaimSync> = emptyMap(),
    /**
     * Which kinds can delete a book on the server at all. Absent from
     * the map means the action is never offered for that kind.
     */
    private val deleters: Map<ServerKind, BookDeleter> = emptyMap(),
    /**
     * Which kinds can be sent a book at all. Absent means the action is
     * never offered for that kind, the same rule [deleters] follows.
     */
    private val uploaders: Map<ServerKind, BookUploader> = emptyMap(),
    private val audiobooks: Map<ServerKind, AudiobookSource> = emptyMap(),
    private val live: Map<ServerKind, LiveChanges> = emptyMap(),
    /**
     * Flavor-registered automatic library-sync backend. While active,
     * main-server automatic position sync is suppressed while browse-only
     * catalog and file routes (`catalogFor`, `filesFor`) stay untouched.
     */
    private val externalLibrarySync: () -> LibrarySyncBackend = { LibrarySyncBackend.None },
) {
    private suspend fun kind(): ServerKind? = serverDao.get()?.kind

    /**
     * The catalog for a server already in hand.
     *
     * Reading the connected server again would be a second look at
     * something that may have changed in between, which is how the new
     * account's secret ends up being sent to the old account's host.
     */
    fun catalogFor(kind: ServerKind): CatalogSource? = catalogs[kind]

    /** The downloader for a server already in hand. See [catalogFor]. */
    fun filesFor(kind: ServerKind): FileSource? = files[kind]

    suspend fun positionSync(): PositionSync? {
        if (externalLibrarySync().isActive()) return null
        return kind()?.let(positions::get)
    }

    /** Whether the currently active sync backend supports Vocabulary Builder sync. */
    suspend fun supportsVocabularySync(): Boolean {
        val external = externalLibrarySync()
        if (external.isActive()) return external.positionPeer?.supportsVocabularySync == true
        return positionSync()?.supportsVocabularySync == true
    }

    /** liseur-sync can identify a downloaded book by its bytes, regardless of origin. */
    suspend fun maySyncBrowseBook(): Boolean {
        if (externalLibrarySync().isActive()) return false
        return kind() == ServerKind.LISEUR_SYNC
    }

    fun audiobooksFor(kind: ServerKind): AudiobookSource? = audiobooks[kind]

    fun liveFor(kind: ServerKind): LiveChanges? = live[kind]

    /** The deleter for a server already in hand, when the kind has one. */
    fun deleterFor(kind: ServerKind): BookDeleter? = deleters[kind]

    /** The uploader for a server already in hand, when the kind has one. */
    fun uploaderFor(kind: ServerKind): BookUploader? = uploaders[kind]

    /** The series-claim writer for a server already in hand, when it has one. */
    fun seriesClaimsFor(kind: ServerKind): SeriesClaimSync? = seriesClaims[kind]
}

/**
 * A [PositionSync] that is whichever one the connected server needs.
 *
 * This is what `PositionSyncCoordinator` wraps, so its ordering rules —
 * one run at a time, and never claiming a run that started too early —
 * hold across both kinds of server without being written twice.
 *
 * With nothing connected, or a server whose kind cannot sync, every call
 * answers "not applicable" rather than failing: there is nothing wrong,
 * there is simply nothing to do, and a retry would not change that.
 *
 * As a peer this is one partner among possibly several, and the one
 * whose reading positions the connected server shows in its own
 * interface.
 */
class RoutedPositionSync(
    private val router: RemoteRouter,
    private val isBrowseBook: suspend (String) -> Boolean = { false },
) : PeerPositionSync {

    override val peerId: String get() = PeerPositionSync.CATALOG

    override suspend fun dialledAddress(): String? = router.positionSync()?.dialledAddress()

    override suspend fun syncAll(snapshot: SyncSnapshot?): SyncOutcome =
        router.positionSync()?.syncAll(snapshot) ?: SyncOutcome.NotApplicable

    override suspend fun syncAll(snapshot: SyncSnapshot?, carryingOn: Boolean): SyncOutcome =
        router.positionSync()?.syncAll(snapshot, carryingOn) ?: SyncOutcome.NotApplicable

    override suspend fun syncManually(snapshot: SyncSnapshot?): SyncOutcome =
        router.positionSync()?.syncManually(snapshot) ?: SyncOutcome.NotApplicable

    override suspend fun automaticSyncMaySkipBooks(): Boolean =
        router.positionSync()?.automaticSyncMaySkipBooks() == true

    override suspend fun syncBook(bookUrl: String): SyncOutcome = syncBook(bookUrl, forceLookup = true)

    override suspend fun syncBook(bookUrl: String, forceLookup: Boolean): SyncOutcome =
        if (isBrowseBook(bookUrl) && !router.maySyncBrowseBook()) SyncOutcome.NotApplicable
        else router.positionSync()?.syncBook(bookUrl, forceLookup) ?: SyncOutcome.NotApplicable

    override suspend fun canSync(bookUrl: String): Boolean =
        (!isBrowseBook(bookUrl) || router.maySyncBrowseBook()) &&
            (router.positionSync()?.canSync(bookUrl) ?: false)

    override suspend fun previewBook(bookUrl: String): PreviewOutcome = previewBook(bookUrl, forceLookup = true)

    override suspend fun previewBook(bookUrl: String, forceLookup: Boolean): PreviewOutcome =
        if (isBrowseBook(bookUrl) && !router.maySyncBrowseBook()) PreviewOutcome.NotSynced
        else router.positionSync()?.previewBook(bookUrl, forceLookup) ?: PreviewOutcome.NotSynced

    override suspend fun preservedConflict(bookUrl: String, peerId: String?): SyncPreview? =
        if (isBrowseBook(bookUrl) && !router.maySyncBrowseBook()) null
        else router.positionSync()?.preservedConflict(bookUrl)

    override suspend fun previewKnownBook(bookUrl: String): PreviewOutcome =
        if (isBrowseBook(bookUrl) && !router.maySyncBrowseBook()) PreviewOutcome.NotSynced
        else router.positionSync()?.previewKnownBook(bookUrl) ?: PreviewOutcome.NotSynced

    override suspend fun takeRemotePosition(
        bookUrl: String,
        atRevision: Long,
        peerId: String?,
        expectedAccountKey: String?,
    ): ResolveOutcome =
        if (isBrowseBook(bookUrl) && !router.maySyncBrowseBook()) ResolveOutcome.Done
        else router.positionSync()?.takeRemotePosition(
            bookUrl,
            atRevision,
            peerId,
            expectedAccountKey,
        ) ?: if (expectedAccountKey != null) ResolveOutcome.Superseded else ResolveOutcome.Done

    override suspend fun keepLocalPosition(bookUrl: String, peerId: String?): ResolveOutcome =
        if (isBrowseBook(bookUrl) && !router.maySyncBrowseBook()) ResolveOutcome.Done
        else router.positionSync()?.keepLocalPosition(bookUrl) ?: ResolveOutcome.Done

    override suspend fun takeFurthestPosition(
        bookUrl: String, atRevision: Long, destination: FurthestDestination, peerId: String?,
    ): ResolveOutcome =
        if (isBrowseBook(bookUrl) && !router.maySyncBrowseBook()) ResolveOutcome.Superseded
        else router.positionSync()?.takeFurthestPosition(bookUrl, atRevision, destination, peerId)
            ?: ResolveOutcome.Superseded

    override suspend fun forgetFurthestPosition(
        bookUrl: String, destination: FurthestDestination, uptoSeq: Long, peerId: String?,
    ): ResolveOutcome =
        if (isBrowseBook(bookUrl) && !router.maySyncBrowseBook()) ResolveOutcome.Superseded
        else router.positionSync()?.forgetFurthestPosition(bookUrl, destination, uptoSeq, peerId)
            ?: ResolveOutcome.Superseded

    override suspend fun refreshUnresolved() {
        router.positionSync()?.refreshUnresolved()
    }

    override suspend fun identity(): SyncIdentity? = router.positionSync()?.identity()
}
