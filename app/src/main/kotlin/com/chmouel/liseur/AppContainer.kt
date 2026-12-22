package com.chmouel.liseur

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.room.withTransaction
import com.chmouel.liseur.audiobook.CompiledNarrations
import com.chmouel.liseur.audiobook.NarrationOptions
import com.chmouel.liseur.audiobook.NarrationStore
import com.chmouel.liseur.audiobook.OverlayCache
import com.chmouel.liseur.audiobook.OverlayState
import com.chmouel.liseur.audiobook.audioEdition
import com.chmouel.liseur.audiobook.embeddedNarration
import com.chmouel.liseur.companion.CompanionDatabase
import com.chmouel.liseur.companion.CompanionStore
import com.chmouel.liseur.data.AndroidNetworkAvailability
import com.chmouel.liseur.data.DownloadNetwork
import com.chmouel.liseur.data.DownloadWork
import com.chmouel.liseur.data.MobileDownloadPrompt
import com.chmouel.liseur.data.onCellular
import com.chmouel.liseur.data.onPreferredNetwork
import com.chmouel.liseur.data.calibre.BookDownloadRepository
import com.chmouel.liseur.data.calibre.BulkDownloadStore
import com.chmouel.liseur.data.calibre.CalibreCatalogClient
import com.chmouel.liseur.data.calibre.CalibreFileSource
import com.chmouel.liseur.data.calibre.KoboSyncRepository
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.komga.KomgaCatalogClient
import com.chmouel.liseur.data.komga.KomgaFileSource
import com.chmouel.liseur.data.komga.KomgaSyncRepository
import com.chmouel.liseur.data.kosync.KosyncAccountRepository
import com.chmouel.liseur.data.kosync.KosyncPositionSync
import com.chmouel.liseur.data.kosync.KosyncProgressPointer
import com.chmouel.liseur.data.library.AnnotationBackupRepository
import com.chmouel.liseur.data.library.BookExportRepository
import com.chmouel.liseur.data.library.BookFingerprintStore
import com.chmouel.liseur.data.library.BookRemoval
import com.chmouel.liseur.data.library.CompanionBackupRepository
import com.chmouel.liseur.data.library.FinishedState
import com.chmouel.liseur.data.library.LocalLibraryRepository
import com.chmouel.liseur.data.library.ReadingPositionBackupRepository
import com.chmouel.liseur.data.library.ReadingSessionManager
import com.chmouel.liseur.data.library.SettingsBackupRepository
import com.chmouel.liseur.data.library.openableUri
import com.chmouel.liseur.data.library.permissionSafeAssetRetriever
import com.chmouel.liseur.data.liseursync.LiseurSyncAnnotations
import com.chmouel.liseur.data.liseursync.LiseurSyncCatalogClient
import com.chmouel.liseur.data.liseursync.LiseurSyncDeleteClient
import com.chmouel.liseur.data.liseursync.LiseurSyncFileSource
import com.chmouel.liseur.data.liseursync.LiseurSyncInsights
import com.chmouel.liseur.data.liseursync.LiseurSyncLive
import com.chmouel.liseur.data.liseursync.LiseurSyncPositionSync
import com.chmouel.liseur.data.liseursync.LiseurSyncSeriesClient
import com.chmouel.liseur.data.liseursync.LiseurSyncServerSetup
import com.chmouel.liseur.data.liseursync.LiseurSyncSettings
import com.chmouel.liseur.data.liseursync.LiseurSyncSnapshots
import com.chmouel.liseur.data.liseursync.LiseurSyncTranslations
import com.chmouel.liseur.data.liseursync.LiseurSyncUploadClient
import com.chmouel.liseur.data.liseursync.RemoteStatsCache
import com.chmouel.liseur.data.liseursync.RemoteStatsRefresh
import com.chmouel.liseur.data.liseursync.WorkResolver
import com.chmouel.liseur.data.remote.AndroidLocalNetworkAccess
import com.chmouel.liseur.data.remote.BookUploadRepository
import com.chmouel.liseur.data.remote.BrowseCatalogRepository
import com.chmouel.liseur.data.remote.CompositePositionSync
import com.chmouel.liseur.data.remote.DeviceIdentityRepository
import com.chmouel.liseur.data.remote.LiveIdentity
import com.chmouel.liseur.data.remote.LiveRefresh
import com.chmouel.liseur.data.remote.LiveTopic
import com.chmouel.liseur.data.remote.LocalNetworkGuardedSync
import com.chmouel.liseur.data.remote.Recording
import com.chmouel.liseur.data.remote.RemoteAccountRepository
import com.chmouel.liseur.data.remote.RemoteCatalogRepository
import com.chmouel.liseur.data.remote.RemoteRouter
import com.chmouel.liseur.data.remote.RoutedPositionSync
import com.chmouel.liseur.data.remote.SeriesExtrasRepository
import com.chmouel.liseur.data.remote.ServerKind
import com.chmouel.liseur.data.remote.SyncReporting
import com.chmouel.liseur.data.remote.UploadPrompts
import com.chmouel.liseur.data.settings.AppSettingsRepository
import com.chmouel.liseur.data.settings.ReaderPreferencesRepository
import com.chmouel.liseur.data.settings.ReadingPaceRepository
import com.chmouel.liseur.data.settings.SessionStateRepository
import com.chmouel.liseur.data.settings.SettingsSyncRepository
import com.chmouel.liseur.data.settings.UserFontRepository
import com.chmouel.liseur.data.settings.syncableSettings
import com.chmouel.liseur.providers.LibrarySyncBackendFactory
import com.chmouel.liseur.providers.ServerConnections
import com.chmouel.liseur.providers.ReadingTracker
import com.chmouel.liseur.providers.ServiceAccounts
import com.chmouel.liseur.readaloud.ListeningCheckpoints
import com.chmouel.liseur.readaloud.ReadAloudFeature
import com.chmouel.liseur.readaloud.ReadAloudFeatureFactory
import com.chmouel.liseur.reader.OpenBookHandles
import com.chmouel.liseur.reader.ReaderPresence
import com.chmouel.liseur.sync.LatestPositionSync
import com.chmouel.liseur.sync.LibrarySyncBackend
import com.chmouel.liseur.sync.LibrarySyncSwitchCoordinator
import com.chmouel.liseur.sync.LiveSyncConnector
import com.chmouel.liseur.sync.PositionSyncCoordinator
import com.chmouel.liseur.sync.PositionSyncWorker
import com.chmouel.liseur.sync.ReadingPositionPublisher
import com.chmouel.liseur.sync.SyncScope
import com.chmouel.liseur.translate.AccountTranslationClears
import com.chmouel.liseur.translate.PageTranslationCache
import com.chmouel.liseur.translate.PageTranslationModes
import com.chmouel.liseur.translate.SavedTranslations
import com.chmouel.liseur.translate.TranslateFeature
import com.chmouel.liseur.translate.TranslateFeatureFactory
import com.chmouel.liseur.translate.TranslationCacheDatabase
import com.chmouel.liseur.tts.ServerKeys
import com.chmouel.liseur.ui.eink.EInkDisplay
import com.chmouel.liseur.ui.eink.OnyxEInkDisplay
import com.chmouel.liseur.ui.widget.WidgetUpdater
import com.chmouel.liseur.ui.widget.widgetInputs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEmpty
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import java.io.File

/**
 * Manual composition root: shared Readium services and app-wide
 * dependencies. Reachable from any Context via [container].
 */
class AppContainer(
    context: Context,
) {
    private val appContext = context.applicationContext
    val networkAvailability = AndroidNetworkAvailability(appContext)

    /**
     * The maker's screen controller, if this device turns out to have
     * one. Bound once, lazily, because the answer cannot change while
     * the process lives and looking is a handful of failed class loads
     * on every device that is not an e-reader.
     */
    val eInkDisplay: EInkDisplay by lazy { OnyxEInkDisplay.bind() }

    private val httpClient = DefaultHttpClient()

    /**
     * The app scope, for work that outlives the screen and whose result the
     * caller reads back; [launchAppWide] answers only a [Job].
     */
    internal val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Hands work to the app scope, which outlives the screen that started it:
     * a reader leaving the book must not cancel an upload it just accepted.
     */
    fun launchAppWide(block: suspend CoroutineScope.() -> Unit): Job = applicationScope.launch(block = block)

    val assetRetriever = permissionSafeAssetRetriever(context.contentResolver, httpClient)

    val publicationOpener =
        PublicationOpener(
            publicationParser =
                DefaultPublicationParser(
                    context,
                    httpClient = httpClient,
                    assetRetriever = assetRetriever,
                    pdfFactory = null,
                ),
        )

    internal val translationPublicationOpener by lazy {
        com.chmouel.liseur.translate
            .TranslationPublicationOpener(context)
    }

    val database =
        Room
            .databaseBuilder(context, LiseurDatabase::class.java, "liseur.db")
            .addMigrations(*LiseurDatabase.MIGRATIONS)
            .build()

    init {
        applicationScope.launch {
            database.widgetInputs().collect { WidgetUpdater.schedule(context.applicationContext) }
        }
    }

    val readingSessions =
        ReadingSessionManager(
            dao = database.readingSessionDao(),
            scope = applicationScope,
            onStarted = {
                val report = usageReporting.beginSession()
                val finish: (Long) -> Unit = { duration -> report(com.chmouel.liseur.insights.readingSessionEvent(duration)) }
                finish
            },
        )

    val bookRemoval =
        BookRemoval(
            bookDao = database.bookDao(),
            sessionDao = database.readingSessionDao(),
            peerStateDao = database.syncPeerStateDao(),
            identityDao = database.workIdentityDao(),
            progressDao = database.readingProgressDao(),
            annotationDao = database.annotationDao(),
            evaluationDao = database.bookEvaluationDao(),
            metadataOverrideDao = database.bookMetadataOverrideDao(),
            annotationSyncDao = database.annotationSyncDao(),
            inTransaction = { work -> database.withTransaction { work() } },
            bookOrbitBindings = database.bookOrbitBindingDao(),
            bookOrbitAnnotationAgreementDao = database.bookOrbitAnnotationAgreementDao(),
            remoteStatsDao = database.remoteStatsDao(),
            uploadRefusalDao = database.uploadRefusalDao(),
            aiPreferencesDao = database.bookAiPreferencesDao(),
            metadataDao = database.bookMetadataDao(),
            glossaryDao = database.glossaryDao(),
            onBooksForgetting = { readingTracker.forgettingBooks(it) },
            onBooksForgotten = { urls, committed ->
                readingTracker.forgotBooks(urls, committed)
                if (committed) {
                    // Non-cancellable: the database commit already happened, so splitting the cleanup risks resurrecting the book.
                    withContext(NonCancellable) {
                        // Each step is isolated: one failure must not strand the others, and the commit already happened.
                        // Anyone mid-listen on a forgotten book goes with it, so no late playback callback can re-mark it.
                        runCatching {
                            // Stops happen on the main thread: the audio session talks to ExoPlayer there, and the place heard is not saved.
                            openedReadAloud.value?.let { feature ->
                                withContext(Dispatchers.Main.immediate) { feature.stopWithoutSavingIfReading(urls) }
                            }
                        }.onFailure { android.util.Log.e("book-removal", "Could not stop listening session", it) }
                        // Queued behind any checkpoint save the stop made, so a late save cannot resurrect the book.
                        try {
                            readingPositions.inOrder {
                                withContext(Dispatchers.IO) { audioStorage.forgetBooks(urls) }
                                // After queued pause writes have drained, so a stale pause cannot survive the forget.
                                urls.forEach { pausedListening.forgetNow(it) }
                            }
                        } catch (e: Exception) {
                            // The publisher went away, or the clear failed; nothing will run later, so clearing directly is the safest left.
                            android.util.Log.e("book-removal", "Ordered cleanup failed, clearing directly", e)
                            runCatching { withContext(Dispatchers.IO) { audioStorage.forgetBooks(urls) } }
                                .onFailure { android.util.Log.e("book-removal", "Could not forget the audio history", it) }
                            urls.forEach { url ->
                                runCatching { pausedListening.forgetNow(url) }
                                    .onFailure { android.util.Log.e("book-removal", "Could not forget the paused read-aloud", it) }
                            }
                        }
                    }
                }
            },
            trackerKeeps = { readingTracker.keeps(it) },
        )

    private val savedTranslationsFile = context.getDatabasePath(TranslationCacheDatabase.NAME)
    private val savedTranslationsOpened = MutableStateFlow(false)

    private val savedTranslationsOpening =
        lazy {
            val name = TranslationCacheDatabase.NAME
            val path = context.getDatabasePath(name)
            SavedTranslations(
                database =
                    Room
                        .databaseBuilder(context, TranslationCacheDatabase::class.java, name)
                        .addMigrations(*TranslationCacheDatabase.MIGRATIONS)
                        .build(),
                present = { urls -> database.bookDao().presentUrls(urls) },
                files = { listOf(path, File("$path-wal"), File("$path-shm")) },
                scope = applicationScope,
            ).also { saved ->
                savedTranslationsOpened.value = true
                applicationScope.launch { saved.tidy() }
            }
        }

    /** Sentences page translation translated, kept apart from the library and its backups. */
    val savedTranslations: SavedTranslations by savedTranslationsOpening

    /** Which clears of the account's translations a reader's request comes to (ADR-0050). */
    val accountTranslationClears =
        AccountTranslationClears(
            serverDao = database.remoteServerDao(),
            identityDao = database.workIdentityDao(),
        )

    /**
     * Clears [bookUrl]'s saved translations here and, under the work
     * name the account knows it by, on the account (ADR-0050); the
     * book's next sync sends the clear. A phone that never translated
     * anything and has no account clear to record opens no store.
     */
    suspend fun clearBookTranslations(bookUrl: String) {
        val clears = accountTranslationClears.forBook(bookUrl)
        if (clears.isEmpty() && !savedTranslationsOpening.isInitialized() && !savedTranslationsFile.exists()) return
        wholeBookTranslations.pause(bookUrl)
        wholeBookTranslations.invalidatePreparation(bookUrl)
        savedTranslations.clearBook(bookUrl, clears)
        if (clears.isNotEmpty()) requestBookSync(bookUrl)
    }

    /** [clearBookTranslations] for the reader's menu, carried on past the screen that asked. */
    fun clearBookTranslationsLater(bookUrl: String) {
        applicationScope.launch {
            try {
                clearBookTranslations(bookUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("translations", "Could not clear a book's translations: ${e.javaClass.simpleName}")
            }
        }
    }

    /**
     * Resumes a whole-book job a passing trouble paused, when the app
     * comes to the front; a phone that never translated opens no store.
     */
    suspend fun resumeWholeBookTranslations() {
        if (!savedTranslationsOpening.isInitialized() && !savedTranslationsFile.exists()) return
        wholeBookTranslations.resumeInterrupted()
    }

    // Told before a key or server address changes, which an automatic resume would not ask about.
    private fun requireWholeBookChecks() {
        applicationScope.launch {
            if (!savedTranslationsOpening.isInitialized() && !savedTranslationsFile.exists()) return@launch
            try {
                savedTranslations.requireCheck()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("translations", "Could not hold paused translations: ${e.javaClass.simpleName}")
            }
        }
    }

    /**
     * Records the account's clear of [bookUrl]'s translations, leaving
     * this device's where they are but never to be pushed again, for a
     * book about to leave the shelf. Taken before it goes: the work
     * name goes with it.
     */
    suspend fun requestAccountTranslationClear(bookUrl: String): Boolean {
        val clears = accountTranslationClears.forBook(bookUrl)
        if (clears.isEmpty()) return false
        savedTranslations.requestAccountClears(clears, bookUrl)
        return true
    }

    /** Finishing a book clears its translations, when the reader left that on. */
    private suspend fun clearTranslationsOnFinish(bookUrl: String) {
        try {
            if (!appSettings.current().clearTranslationsOnFinish) return
            if (accountTranslationClears.peer() == null) return
            clearBookTranslations(bookUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("translations", "Could not clear a finished book's translations: ${e.javaClass.simpleName}")
        }
    }

    init {
        // Once at start, then after each change to the library once it has
        // committed: a removal inside a caller's transaction only shows then.
        val saved = context.getDatabasePath(TranslationCacheDatabase.NAME)
        applicationScope.launch {
            database.invalidationTracker.createFlow("books").conflate().collect {
                if (savedTranslationsOpening.isInitialized() || saved.exists()) savedTranslations.sweep()
                delay(SWEEP_SPACING_MS)
            }
        }
    }

    private val companionStoreOpening =
        lazy {
            CompanionStore(
                database =
                    Room
                        .databaseBuilder(context, CompanionDatabase::class.java, CompanionDatabase.NAME)
                        .addMigrations(*CompanionDatabase.MIGRATIONS)
                        .build(),
                present = { urls -> database.bookDao().presentUrls(urls) },
            ).also { store -> applicationScope.launch { store.tidy() } }
        }

    /** The reading companion's chapter recaps, kept apart from the library database. */
    val companionStore: CompanionStore by companionStoreOpening

    private val companionStoreFile = context.getDatabasePath(CompanionDatabase.NAME)

    /** Whether recaps may exist, without creating a store for a phone that never used the companion. */
    internal fun companionStoreExists() = companionStoreOpening.isInitialized() || companionStoreFile.exists()

    init {
        applicationScope.launch {
            database.invalidationTracker.createFlow("books").conflate().collect {
                if (companionStoreExists()) companionStore.sweep()
                delay(SWEEP_SPACING_MS)
            }
        }
    }

    internal val translationAdmissions =
        com.chmouel.liseur.translate
            .TranslationAdmissions()

    private val quoteDatabase by lazy {
        Room
            .databaseBuilder(context, com.chmouel.liseur.data.quotes.QuoteDatabase::class.java, com.chmouel.liseur.data.quotes.QuoteDatabase.NAME)
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
    }

    private val homeQuotesOpening =
        lazy {
            com.chmouel.liseur.data.quotes.HomeQuotes(
                context = context,
                database = database,
                store = { quoteDatabase.quotes() },
                opener = { translationPublicationOpener },
                scope = applicationScope,
            )
        }

    /** Quotes for Home from what has been read; built only once Home asks. */
    val homeQuotes by homeQuotesOpening

    init {
        val quotesFile = context.getDatabasePath(com.chmouel.liseur.data.quotes.QuoteDatabase.NAME)
        applicationScope.launch {
            database.invalidationTracker.createFlow("books").conflate().collect {
                if (homeQuotesOpening.isInitialized() || quotesFile.exists()) {
                    runCatching {
                        homeQuotes.sweep { urls ->
                            database.bookDao().worksByUrl(urls).associate { it.url to it.workId }
                        }
                    }
                }
                delay(SWEEP_SPACING_MS)
            }
        }
    }

    /** [bookUrl]'s saved page translations, the store opened only once a page is translated. */
    fun pageTranslations(bookUrl: String): PageTranslationCache =
        object : PageTranslationCache {
            private val book by lazy { savedTranslations.forBook(bookUrl) }

            override suspend fun get(key: String) = book.get(key)

            override suspend fun put(
                key: String,
                value: String,
                stamp: Long,
            ) = book.put(key, value, stamp)

            override suspend fun <T> request(
                identity: String,
                work: suspend () -> T,
            ): T = translationAdmissions.reader(bookUrl, identity, work)
        }

    /**
     * Whether [bookUrl] is left translated. A phone that never translated
     * a page has no store to look in, and none is made just to say so.
     */
    fun pageTranslationMode(bookUrl: String): PageTranslationModes {
        val stored = savedTranslationsFile
        return object : PageTranslationModes {
            private val book by lazy { savedTranslations.modeFor(bookUrl) }

            // Every change goes through the store, so one not yet opened has none pending.
            override suspend fun saved() =
                if (savedTranslationsOpening.isInitialized() || stored.exists()) {
                    book.saved()
                } else {
                    null
                }

            override fun remember(mode: PageTranslationModes.Mode) = book.remember(mode)

            override fun forget(onFailed: () -> Unit) = book.forget(onFailed)
        }
    }

    /**
     * What a book's file hashes to, worked out on demand.
     *
     * Lazily, and never during a library scan: hashing a large EPUB on a
     * memory card is slow enough to be felt, and nothing needs the
     * answer until a book is named to a server.
     */
    val bookFingerprints =
        BookFingerprintStore(
            context = context.applicationContext,
            dao = database.workIdentityDao(),
        )

    val libraryRepository =
        LocalLibraryRepository(
            context = context.applicationContext,
            assetRetriever = assetRetriever,
            publicationOpener = publicationOpener,
            bookDao = database.bookDao(),
            folderDao = database.libraryFolderDao(),
            bookRemoval = bookRemoval,
            fingerprints = bookFingerprints,
            scope = applicationScope,
            onAudiobookNetwork = { transfer ->
                if (mobileDownloadPrompt.forRequest() == DownloadNetwork.ONCE) transfer()
                else appContext.onPreferredNetwork(transfer)
            },
        )

    /** Highlights and notes written to a file, and read back on another device. */
    val annotationBackup =
        AnnotationBackupRepository(
            context = context.applicationContext,
            annotationDao = database.annotationDao(),
            bookDao = database.bookDao(),
            requestBookSync = ::requestBookSync,
        )

    /** The one answer to whether a book is read, shared by everything that asks. */
    val finishedState: FinishedState =
        FinishedState(
            bookDao = database.bookDao(),
            progressDao = database.readingProgressDao(),
            inTransaction = { work -> database.withTransaction { work() } },
            // Awaited, so the clear is recorded before finishing returns; the
            // sync that sends it is only signalled.
            onFinished = { clearTranslationsOnFinish(it) },
            beginFinish = {
                val capture = usageReporting.beginSession()
                val report: () -> Unit = { capture(com.chmouel.liseur.insights.UsageEvent.BOOK_FINISHED) }
                report
            },
            // Written in the position queue, so a page turn accepted after the
            // tap is ordered after the choice instead of under it.
            inWriteOrder = { action -> readingPositions.inOrder(action) },
            hasPendingStatus = { database.syncPeerStateDao().hasPendingStatusForBook(it) },
            onStatusChosen = { readingTracker.bookChanged(it) },
        )

    val readerPreferences = ReaderPreferencesRepository(context.applicationContext)

    val userFonts = UserFontRepository(context.applicationContext, applicationScope)

    /** What the app has learned about how fast this reader reads. */
    val readingPace = ReadingPaceRepository(context.applicationContext)

    val usageReporting = com.chmouel.liseur.insights.createUsageReporting(context.applicationContext)
    internal val vocabulary by lazy {
        com.chmouel.liseur.vocabulary.VocabularyRepository(
            database = database,
            report = usageReporting::capture,
            onChanged = {
                applicationScope.launch {
                    if (remoteRouter.supportsVocabularySync()) requestFullSync()
                }
            },
        )
    }

    val appSettings = AppSettingsRepository(context.applicationContext)
    internal val mobileDownloads = com.chmouel.liseur.data.settings.MobileDownloadSetting(context.applicationContext)
    internal val mobileDownloadPrompt = MobileDownloadPrompt(
        mobileDownloads,
        cellular = context.applicationContext::onCellular,
        enableQueued = { launchAppWide { syncDownloadNetwork() } },
    )

    internal suspend fun syncDownloadNetwork() {
        DownloadWork.updateNetwork(appContext) { mobileDownloads.current() ?: false }
    }

    internal suspend fun setMobileDownloads(enabled: Boolean) {
        mobileDownloads.set(enabled)
        syncDownloadNetwork()
    }

    val metadataOverrides by lazy {
        com.chmouel.liseur.data.library.BookMetadataOverrideRepository(
            bookDao = database.bookDao(),
            overrideDao = database.bookMetadataOverrideDao(),
            coversDir = File(context.applicationContext.filesDir, "covers"),
            inTransaction = { work -> database.withTransaction { work() } },
            requestSync = ::requestBookSync,
        )
    }

    val settingsBackup =
        SettingsBackupRepository(
            context = context.applicationContext,
            appSettings = appSettings,
            readerPreferences = readerPreferences,
            userFonts = userFonts,
            annotations = annotationBackup,
            positions =
                ReadingPositionBackupRepository(
                    database.readingProgressDao(),
                    database.bookDao(),
                    ::requestBookSync,
                    finishedState = finishedState,
                    inTransaction = { work -> database.withTransaction { work() } },
                ),
            companion = CompanionBackupRepository({ companionStore }, database.bookDao(), ::companionStoreExists),
            translations =
                com.chmouel.liseur.data.library
                    .TranslationBackupRepository({ savedTranslations }, database.bookDao()),
            sessions =
                com.chmouel.liseur.data.library.ReadingSessionBackupRepository(
                    database.readingSessionDao(),
                    database.bookDao(),
                    database.sessionImportSourceDao(),
                    inTransaction = { work -> database.withTransaction { work() } },
                ),
            books =
                com.chmouel.liseur.data.library.BookBackupRepository(
                    context.applicationContext,
                    database.bookDao(),
                    libraryRepository::importBackupBook,
                ),
            metadataOverrides =
                com.chmouel.liseur.data.library.BookMetadataOverrideBackupRepository(
                    database.bookDao(),
                    metadataOverrides,
                ),
            restoreAppSettings = { values -> serverConnections.restore(values) { appSettings.restoreBackupValues(values) } },
            exportConnections = { connectionBackup.export() },
            prepareConnectionRestore = { payload, values -> connectionBackup.prepareRestore(payload, values) },
        )

    private val connectionBackup by lazy {
        com.chmouel.liseur.data.library.ConnectionBackupRepository(
            remoteAccount,
            kosyncAccount,
            appSettings,
            serverConnections,
            serviceAccounts,
            beforeReplace = { bookDownloads.cancelAll(com.chmouel.liseur.data.calibre.BulkStopReason.ACCOUNT_CHANGED) },
            exportTrackers = { readingTracker.backup(it) },
            prepareTrackers = { readingTracker.prepareRestore(it) },
        )
    }

    val bookExport = BookExportRepository(context.applicationContext, database.bookDao())

    val sessionState = SessionStateRepository(context.applicationContext)

    /** The one bulk download that is running, or was last. */
    val bulkDownloads = BulkDownloadStore(context.applicationContext)

    val settingsSyncState = SettingsSyncRepository(context.applicationContext)

    /**
     * BookOrbit's session: the one place its access token is minted and
     * renewed. Built here rather than inside a client so that the
     * catalog, the download worker and the cover loader all reach the
     * same one, and a renewal done for any of them is seen by the rest.
     */
    val bookOrbitSession =
        com.chmouel.liseur.data.bookorbit.BookOrbitSession(
            serverDao = database.remoteServerDao(),
        )

    private val bookOrbitHttp =
        com.chmouel.liseur.data.bookorbit
            .BookOrbitHttp(bookOrbitSession)
    private val bookOrbitSources =
        com.chmouel.liseur.data.bookorbit.BookOrbitAdoptedSource(
            context.applicationContext,
        )
    val bookOrbitCfis =
        com.chmouel.liseur.data.bookorbit
            .BookOrbitCfiRepository(
                database,
                bookOrbitSources,
                java.io.File(context.applicationContext.cacheDir, "bookorbit-opened"),
            ).also { cfis -> applicationScope.launch(Dispatchers.IO) { cfis.sweepSpools() } }
    val bookOrbitProgress =
        com.chmouel.liseur.data.bookorbit.BookOrbitProgressClient(
            bookOrbitHttp,
            bookOrbitCfis,
        )
    val bookOrbitAnnotations =
        com.chmouel.liseur.data.bookorbit.BookOrbitAnnotationClient(
            bookOrbitHttp,
            bookOrbitCfis,
        )
    val bookOrbitAnnotationSync =
        com.chmouel.liseur.data.bookorbit.BookOrbitAnnotationSync(
            database = database,
            client = bookOrbitAnnotations,
            cfis = bookOrbitCfis,
            onLocalChanged = ::requestBookSync,
        )
    val bookOrbitAgreement =
        com.chmouel.liseur.data.bookorbit.BookOrbitPositionAgreementRepository(
            database,
            bookOrbitProgress,
            com.chmouel.liseur.data.bookorbit
                .BookOrbitProgressMutationTransport(bookOrbitHttp, bookOrbitCfis),
            bookOrbitSources,
        )
    val bookOrbitExchange =
        com.chmouel.liseur.data.bookorbit.BookOrbitPositionExchange(
            bookOrbitCfis,
            bookOrbitProgress,
            bookOrbitAgreement,
        )
    private val bookOrbitStatusSync =
        com.chmouel.liseur.data.bookorbit.BookOrbitStatusSync(
            database,
            com.chmouel.liseur.data.bookorbit
                .BookOrbitStatusClient(bookOrbitHttp, bookOrbitCfis),
            finishedState,
            bookOrbitSources,
        )
    val bookOrbitEpubInfo =
        com.chmouel.liseur.data.bookorbit.BookOrbitEpubInfoClient(
            bookOrbitHttp,
            bookOrbitCfis,
        )

    private val serverSetups =
        mapOf(
            ServerKind.CALIBRE to
                com.chmouel.liseur.data.calibre
                    .CalibreSetupClient(),
            ServerKind.KOMGA to
                com.chmouel.liseur.data.komga
                    .KomgaSetupClient(),
            ServerKind.LISEUR_SYNC to
                LiseurSyncServerSetup(
                    deviceName = { deviceIdentity.current().name },
                ),
            ServerKind.BOOKORBIT to
                com.chmouel.liseur.data.bookorbit.BookOrbitSetupClient(
                    deviceLabel = { deviceIdentity.current().name },
                    session = bookOrbitSession,
                ),
            ServerKind.CUSTOM to
                com.chmouel.liseur.data.opds
                    .OpdsSetupClient(),
        )

    private val librarySyncSwitchCoordinator = LibrarySyncSwitchCoordinator()

    val audioStorage = com.chmouel.liseur.audiobook.AudioStorage(context.applicationContext).also { storage ->
        database.readingProgressDao().remotePullObserver =
            object : com.chmouel.liseur.data.db.ReadingProgressDao.RemotePullObserver {
                override fun onRemotePull(bookUrl: String, beforeRevision: Long?, adoptedRevision: Long) {
                    storage.recordRemotePull(bookUrl, beforeRevision, adoptedRevision)
                }

                override fun onLocalMove(bookUrl: String) {
                    storage.clearRemotePull(bookUrl)
                }
            }
        launchAppWide {
            storage.files.pruneAbandonedDownloads { key ->
                com.chmouel.liseur.audiobook.AudiobookDownloadWorker.observe(context.applicationContext, key)
                    .firstOrNull()?.state?.isFinished == false
            }
        }
    }

    val remoteAccount =
        RemoteAccountRepository(
            furthestDao = database.furthestPositionDao(),
            dao = database.remoteServerDao(),
            bookDao = database.bookDao(),
            progressDao = database.readingProgressDao(),
            bookRemoval = bookRemoval,
            seriesExtraDao = database.seriesExtraDao(),
            peerStateDao = database.syncPeerStateDao(),
            identityDao = database.workIdentityDao(),
            sessionDao = database.readingSessionDao(),
            annotationSyncDao = database.annotationSyncDao(),
            evaluationDao = database.bookEvaluationDao(),
            metadataOverrideDao = database.bookMetadataOverrideDao(),
            uploadRefusalDao = database.uploadRefusalDao(),
            sessionRefusalDao = database.sessionRefusalDao(),
            sessionTransmissionDao = database.sessionTransmissionDao(),
            vocabularyDao = database.vocabularyDao(),
            vocabularySyncDao = database.vocabularySyncDao(),
            remoteStatsDao = database.remoteStatsDao(),
            starterProgressDao = database.starterCatalogProgressDao(),
            settingsSyncState = settingsSyncState,
            forgetTranslationPeer = { peerId ->
                if (savedTranslationsOpening.isInitialized() || savedTranslationsFile.exists()) {
                    savedTranslations.forgetPeer(peerId)
                }
            },
            rekeyTranslationPeer = { from, to ->
                if (savedTranslationsOpening.isInitialized() || savedTranslationsFile.exists()) {
                    savedTranslations.rekeyPeer(from, to)
                }
            },
            // Declared later in this file, so it is reached through the
            // lambda rather than held: the pairing is only ever touched
            // after a connection has landed, never while one is being built.
            kosync = { kosyncAccount },
            bookOrbit = bookOrbitSession,
            bookOrbitBindingDao = database.bookOrbitBindingDao(),
            uploadStillHeld = { url, sha256 ->
                val source =
                    database
                        .bookDao()
                        .getByUrl(url)
                        ?.openableUri()
                        ?.let(android.net.Uri::parse)
                source != null && bookOrbitSources.holds(url, source, sha256)
            },
            bookOrbitCfiDao = database.bookOrbitCfiDao(),
            bookOrbitLocalCfiDao = database.bookOrbitLocalCfiDao(),
            bookOrbitPositionAgreementDao = database.bookOrbitPositionAgreementDao(),
            bookOrbitPositionTraversalDao = database.bookOrbitPositionTraversalDao(),
            bookOrbitStatusAgreementDao = database.bookOrbitStatusAgreementDao(),
            bookOrbitAnnotationAgreementDao = database.bookOrbitAnnotationAgreementDao(),
            setups = serverSetups,
            inTransaction = { work -> bookRemoval.together(work) },
            forgetAudio = audioStorage::forget,
            rekeyAudio = audioStorage::rekey,
            beforeMainServerChange = { librarySync.deactivate() },
            switchCoordinator = librarySyncSwitchCoordinator,
            cancelAccountDownloads = { DownloadWork.cancelAccount(appContext, it) },
        )

    val bookDownloads =
        BookDownloadRepository(
            context = context.applicationContext,
            bookDao = database.bookDao(),
            bookRemoval = bookRemoval,
            scope = applicationScope,
            bulkStore = bulkDownloads,
            accountKey = { database.remoteServerDao().get()?.accountKey },
            mainServer = { database.remoteServerDao().get() },
            browseServer = { id -> database.remoteServerDao().get(id) },
            inTransaction = { work -> bookRemoval.together(work) },
            externalDownload = { book -> librarySync.enqueueDownload(book) },
            externalCancel = { book -> librarySync.cancelDownload(book) },
            externalCanRemoveDownload = { book -> !librarySync.ownsBook(book) || librarySync.canDownloadAgain(book) },
        )

    val bookUploads = BookUploadRepository(context.applicationContext)

    /** Which books have already been asked about this run. */
    val uploadPrompts = UploadPrompts()

    /** This device, as the servers that record who saved a position see it. */
    val deviceIdentity = DeviceIdentityRepository(context.applicationContext)

    /**
     * One account is connected, so there is one answer to how the last
     * sync went. Both implementations report here rather than each
     * keeping their own, so the settings screen never has to ask which
     * kind of server it is looking at.
     */
    val syncReporting = SyncReporting()

    /**
     * What the phone will and will not let the app reach, and the way
     * to ask it for more.
     */
    val localNetwork = AndroidLocalNetworkAccess(context)

    val koboSync =
        KoboSyncRepository(
            serverDao = database.remoteServerDao(),
            bookDao = database.bookDao(),
            progressDao = database.readingProgressDao(),
            finishedState = finishedState,
            reporting = syncReporting,
            networkAvailability = networkAvailability,
            // What the server reported and the token that stops it being
            // reported again have to land together or not at all.
            inTransaction = { work -> database.withTransaction { work() } },
        )

    val komgaSync =
        KomgaSyncRepository(
            serverDao = database.remoteServerDao(),
            bookDao = database.bookDao(),
            progressDao = database.readingProgressDao(),
            finishedState = finishedState,
            device = deviceIdentity,
            reporting = syncReporting,
            networkAvailability = networkAvailability,
            inTransaction = { work -> database.withTransaction { work() } },
        )

    /** What a liseur-sync server calls each book, cached per account. */
    val workResolver =
        WorkResolver(
            dao = database.workIdentityDao(),
            fingerprints = bookFingerprints,
        )

    /** The KOReader kosync partner paired alongside a Custom catalog. */
    val kosyncAccount =
        KosyncAccountRepository(
            dao = database.kosyncPeerDao(),
            peerStateDao = database.syncPeerStateDao(),
            reporting = syncReporting,
            inTransaction = { work -> database.withTransaction { work() } },
        )

    val kosyncSync =
        KosyncPositionSync(
            kosyncDao = database.kosyncPeerDao(),
            bookDao = database.bookDao(),
            progressDao = database.readingProgressDao(),
            peerStateDao = database.syncPeerStateDao(),
            missingDocumentDao = database.kosyncMissingDocumentDao(),
            fingerprints = bookFingerprints,
            device = { deviceIdentity.current() },
            finishedState = finishedState,
            connectedServer = { database.remoteServerDao().get() },
            externalLibrarySyncActive = { librarySync.isActive() },
            pointers = KosyncProgressPointer(database.bookDao()),
            reporting = syncReporting,
            networkAvailability = networkAvailability,
            inTransaction = { work -> database.withTransaction { work() } },
        )

    /**
     * liseur-sync's position sync: the append-only op log, bound to the
     * catalog account like the other kinds' syncs are.
     */

    /** Highlights, notes and bookmarks across devices (ADR-0028). */
    private val liseurSyncAnnotations =
        LiseurSyncAnnotations(
            serverDao = database.remoteServerDao(),
            annotationDao = database.annotationDao(),
            syncDao = database.annotationSyncDao(),
            identityDao = database.workIdentityDao(),
            openableUrls = database.bookDao()::openableUrls,
            inTransaction = { work -> database.withTransaction { work() } },
        )

    private val syncableSettings = syncableSettings(appSettings, readerPreferences)

    private val evaluationWriter = com.chmouel.liseur.data.liseursync.EvaluationWriterIdentity(context)

    private val liseurSyncSettings =
        LiseurSyncSettings(
            syncState = settingsSyncState,
            settings = syncableSettings,
        )

    /** The sentence translation cache across devices (ADR-0052). */
    private val liseurSyncTranslations =
        LiseurSyncTranslations(
            serverDao = database.remoteServerDao(),
            identityDao = database.workIdentityDao(),
            openableUrls = database.bookDao()::openableUrls,
            // Reached lazily: the pass opens the store on its first run,
            // which is the point on a phone that has translated nothing —
            // the pull fills the cache before the reader asks a service.
            saved = { savedTranslations },
        )

    val liseurSync =
        LiseurSyncPositionSync(
            furthestDao = database.furthestPositionDao(),
            serverDao = database.remoteServerDao(),
            bookDao = database.bookDao(),
            progressDao = database.readingProgressDao(),
            peerStateDao = database.syncPeerStateDao(),
            identityDao = database.workIdentityDao(),
            sessionDao = database.readingSessionDao(),
            sessionRefusalDao = database.sessionRefusalDao(),
            sessionTransmissionDao = database.sessionTransmissionDao(),
            supportsMeasuredSessions = { syncSnapshots.supportsMeasuredSessions() },
            works = workResolver,
            deviceKey = { deviceIdentity.current().id },
            finishedState = finishedState,
            reporting = syncReporting,
            networkAvailability = networkAvailability,
            annotations = liseurSyncAnnotations,
            translations = liseurSyncTranslations,
            evaluations = com.chmouel.liseur.data.liseursync.LiseurSyncEvaluations(
                database.remoteServerDao(), database.workIdentityDao(), database.bookDao(), database.bookEvaluationDao(),
                works = workResolver,
                inTransaction = { work -> database.withTransaction { work() } },
                writerId = evaluationWriter::current,
            ),
            metadataOverrides = com.chmouel.liseur.data.liseursync.LiseurSyncMetadataOverrides(
                servers = database.remoteServerDao(),
                identities = database.workIdentityDao(),
                books = database.bookDao(),
                overrides = database.bookMetadataOverrideDao(),
                repository = metadataOverrides,
                inTransaction = { work -> database.withTransaction { work() } },
                writerId = evaluationWriter::current,
            ),
            vocabulary = com.chmouel.liseur.data.liseursync.LiseurSyncVocabulary(
                servers = database.remoteServerDao(),
                identities = database.workIdentityDao(),
                vocabularyDao = database.vocabularyDao(),
                syncDao = database.vocabularySyncDao(),
                inTransaction = { work -> database.withTransaction { work() } },
            ),
            settingsSync = liseurSyncSettings,
            readerIsOpen = { ReaderPresence.isOpen },
            inTransaction = { work -> database.withTransaction { work() } },
            localNetwork = localNetwork,
        )

    /**
     * Which implementation each request goes to, decided by the kind of
     * server that is connected. Everything above this line is written
     * once and works for all three.
     */
    val remoteRouter =
        RemoteRouter(
            audiobooks = mapOf(
                ServerKind.LISEUR_SYNC to com.chmouel.liseur.data.liseursync.LiseurSyncAudiobooks(
                    database.remoteServerDao(), database.bookDao(), workResolver, bookFingerprints, audioStorage,
                    refreshOnNetwork = { transfer -> appContext.onPreferredNetwork(transfer) },
                ) { !localNetwork.blocks(it) },
            ),
            serverDao = database.remoteServerDao(),
            catalogs =
                mapOf(
                    ServerKind.CALIBRE to CalibreCatalogClient(),
                    ServerKind.KOMGA to KomgaCatalogClient(),
                    ServerKind.LISEUR_SYNC to LiseurSyncCatalogClient(),
                    ServerKind.CUSTOM to
                        com.chmouel.liseur.data.opds
                            .OpdsCatalogClient(),
                    ServerKind.BOOKORBIT to
                        com.chmouel.liseur.data.bookorbit.BookOrbitCatalogClient(
                            bindings = database.bookOrbitBindingDao(),
                            serverDao = database.remoteServerDao(),
                            http = bookOrbitHttp,
                            inTransaction = { work -> database.withTransaction { work() } },
                            localUrls = { ids ->
                                // The saved catalogs the merge may promote, so a
                                // promoted book is bound under the URL it keeps.
                                val servers = database.remoteServerDao()
                                val main = servers.get()
                                val promotable =
                                    servers
                                        .browseServers()
                                        .filter { main != null && it.kind == main.kind && it.accountKey == main.accountKey }
                                        .map { it.id }
                                com.chmouel.liseur.data.bookorbit.heldBookUrls(
                                    database.bookDao().byRemoteUuidsWithin(ids, promotable),
                                )
                            },
                        ),
                ),
            files =
                mapOf(
                    ServerKind.CALIBRE to CalibreFileSource(),
                    ServerKind.KOMGA to KomgaFileSource(),
                    ServerKind.LISEUR_SYNC to LiseurSyncFileSource(),
                    ServerKind.CUSTOM to
                        com.chmouel.liseur.data.opds
                            .OpdsFileSource(),
                    ServerKind.BOOKORBIT to
                        com.chmouel.liseur.data.bookorbit.BookOrbitFileSource(
                            session = bookOrbitSession,
                        ),
                ),
            // Custom has no entry because OPDS has no notion of a reading
            // position. It keeps a place through the KOReader pairing
            // instead, which is a peer of its own alongside the catalog.
            positions =
                buildMap {
                    put(ServerKind.CALIBRE, koboSync)
                    put(ServerKind.KOMGA, komgaSync)
                    put(ServerKind.LISEUR_SYNC, liseurSync)
                    if (com.chmouel.liseur.data.bookorbit.BookOrbitPositionSync.AUTOMATIC_SYNC_ENABLED) {
                        put(
                            ServerKind.BOOKORBIT,
                            com.chmouel.liseur.data.bookorbit.BookOrbitPositionSync(
                                database,
                                bookOrbitExchange,
                                accountSync = true,
                                automaticPush = true,
                                statusSync =
                                    if (
                                        com.chmouel.liseur.data.bookorbit.BookOrbitStatusSync.AUTOMATIC_SYNC_ENABLED
                                    ) {
                                        bookOrbitStatusSync
                                    } else {
                                        null
                                    },
                            ),
                        )
                    }
                },
            seriesClaims =
                mapOf(
                    ServerKind.LISEUR_SYNC to LiseurSyncSeriesClient(),
                ),
            // Komga has no entry: deleting a file there is an
            // administrator's job, and the action stays hidden rather than
            // offered and failed. liseur-sync deletes only what it could
            // have written — a book in a folder marked as accepting uploads
            // (ADR-0025) — and says so per book, so the entry here is a
            // promise the route exists, not that any given book will go.
            // BookOrbit deletes the whole book, for an account holding
            // `library_delete_books`.
            deleters =
                mapOf(
                    ServerKind.CALIBRE to
                        com.chmouel.liseur.data.calibre
                            .CalibreBookDeleter(),
                    ServerKind.LISEUR_SYNC to LiseurSyncDeleteClient(),
                    ServerKind.BOOKORBIT to
                        com.chmouel.liseur.data.bookorbit.BookOrbitDeleteClient(
                            http = bookOrbitHttp,
                            serverDao = database.remoteServerDao(),
                            bindings = database.bookOrbitBindingDao(),
                        ),
                ),
            // liseur-sync takes a book only into a folder an administrator
            // marked (ADR-0023); BookOrbit into a library, for an account
            // holding `library_upload`. Komga and calibre-web have upload
            // routes of their own; they are not wired here because the app
            // has nothing to say to them yet, and an entry in this map is a
            // promise that the action works.
            uploaders =
                mapOf(
                    ServerKind.LISEUR_SYNC to LiseurSyncUploadClient(),
                    ServerKind.BOOKORBIT to
                        com.chmouel.liseur.data.bookorbit.BookOrbitUploadClient(
                            http = bookOrbitHttp,
                            serverDao = database.remoteServerDao(),
                            bindings = database.bookOrbitBindingDao(),
                        ),
                ),
            live =
                mapOf(
                    ServerKind.LISEUR_SYNC to
                        LiseurSyncLive(
                            refreshTopics = { identity, topics ->
                                val readingTopics = topics - LiveTopic.INSIGHTS
                                val result =
                                    if (readingTopics.isEmpty()) {
                                        LiveRefresh()
                                    } else {
                                        liseurSync.refresh(identity, readingTopics)
                                    }
                                if (LiveTopic.INSIGHTS in topics &&
                                    database.remoteServerDao().get()?.let(LiveIdentity::from) == identity
                                ) {
                                    _insightInvalidations.value += 1
                                    result.copy(completed = result.completed + LiveTopic.INSIGHTS)
                                } else {
                                    result
                                }
                            },
                        ),
                ),
            externalLibrarySync = { librarySync },
        )

    /**
     * Flavor-registered automatic library-sync backend, built with narrow
     * dependencies before [positionSync] so the eager composite can attach
     * its peer without depending back on [AppContainer].
     */
    val librarySync: LibrarySyncBackend by lazy {
        LibrarySyncBackendFactory.create(
            context = context.applicationContext,
            database = database,
            remoteAccount = remoteAccount,
            bookRemoval = bookRemoval,
            switchCoordinator = librarySyncSwitchCoordinator,
            beforeServerDisconnect = {
                bookDownloads.cancelAll(com.chmouel.liseur.data.calibre.BulkStopReason.ACCOUNT_CHANGED)
            },
        )
    }

    /**
     * Every partner reading positions are kept in step with.
     *
     * The catalog server first — it is the one whose own interface shows
     * the position too — and the kosync partner after it. The composite
     * runs them in turn, so the coordinator's ordering rules hold across
     * both without being written twice.
     *
     * Each is wrapped against a phone that is blocking the network its
     * server lives on, separately rather than together: a public
     * catalog and a kosync server on the LAN is an ordinary pairing,
     * and one of them being out of reach is no reason to stop syncing
     * with the other.
     */
    val positionSync =
        PositionSyncCoordinator(
            CompositePositionSync(
                listOfNotNull(
                    LocalNetworkGuardedSync(
                        delegate =
                            RoutedPositionSync(remoteRouter) { url ->
                                database.bookDao().getByUrl(url)?.browseServerId != null
                            },
                        access = localNetwork,
                        reporting = syncReporting,
                    ),
                    LocalNetworkGuardedSync(
                        delegate = kosyncSync,
                        access = localNetwork,
                        reporting = syncReporting,
                    ),
                    librarySync.positionPeer,
                ),
            ),
            carryOn = { PositionSyncWorker.continueBootstrap(context.applicationContext) },
            onRun = {
                val capture = usageReporting.beginSession()
                capture(com.chmouel.liseur.insights.UsageEvent.POSITION_SYNC_STARTED)
                val report: (com.chmouel.liseur.data.remote.SyncOutcome?) -> Unit = { outcome ->
                    val event = when (outcome) {
                        null -> com.chmouel.liseur.insights.UsageEvent.POSITION_SYNC_OTHER_FAILED
                        com.chmouel.liseur.data.remote.SyncOutcome.Success -> com.chmouel.liseur.insights.UsageEvent.POSITION_SYNC_SUCCEEDED
                        com.chmouel.liseur.data.remote.SyncOutcome.Incomplete -> com.chmouel.liseur.insights.UsageEvent.POSITION_SYNC_INCOMPLETE
                        com.chmouel.liseur.data.remote.SyncOutcome.NotApplicable -> com.chmouel.liseur.insights.UsageEvent.POSITION_SYNC_NOT_APPLICABLE
                        is com.chmouel.liseur.data.remote.SyncOutcome.Failure, is com.chmouel.liseur.data.remote.SyncOutcome.Partial -> {
                            val reason = when (outcome) {
                                is com.chmouel.liseur.data.remote.SyncOutcome.Failure -> outcome.reason
                                is com.chmouel.liseur.data.remote.SyncOutcome.Partial -> outcome.reason
                            }
                            when (reason) {
                                com.chmouel.liseur.data.remote.SyncFailure.Offline, com.chmouel.liseur.data.remote.SyncFailure.Timeout,
                                com.chmouel.liseur.data.remote.SyncFailure.LocalNetworkBlocked -> com.chmouel.liseur.insights.UsageEvent.POSITION_SYNC_NETWORK_FAILED
                                com.chmouel.liseur.data.remote.SyncFailure.Unauthorised, com.chmouel.liseur.data.remote.SyncFailure.Forbidden -> com.chmouel.liseur.insights.UsageEvent.POSITION_SYNC_AUTH_FAILED
                                is com.chmouel.liseur.data.remote.SyncFailure.ServerError -> com.chmouel.liseur.insights.UsageEvent.POSITION_SYNC_SERVER_FAILED
                                else -> com.chmouel.liseur.insights.UsageEvent.POSITION_SYNC_OTHER_FAILED
                            }
                        }
                    }
                    capture(event)
                }
                report
            },
        )

    private val latestPositionSync =
        LatestPositionSync(
            scope = applicationScope,
            request = { positionSync.request(it) },
            pageTurnWindowMs = { remoteRouter.positionSync()?.pageTurnWindowMs ?: 0L },
            scheduleRetry = { PositionSyncWorker.retryBook(context.applicationContext, it) },
            onError = { message, error -> Log.e("position-sync", message, error) },
        )

    fun requestBookSync(bookId: String): Unit = latestPositionSync.signal(bookId)

    /** A full sync, for work that is not one book's: an account-wide clear, a book that has left the shelf. */
    suspend fun requestFullSync() {
        positionSync.request(SyncScope.Full)
    }

    /** In-process token proving a Continue-listening reader intent came from this process. */
    val resumeListeningToken: String = java.util.UUID.randomUUID().toString()

    /** Books open in the reader or being read aloud, shared between them. */
    val openBookHandles = OpenBookHandles()

    private val _insightInvalidations = MutableStateFlow(0L)
    val insightInvalidations = _insightInvalidations.asStateFlow()

    val liveSync =
        LiveSyncConnector(
            scope = applicationScope,
            accounts = database.remoteServerDao().observe(),
            sourceFor = { server ->
                // A live connection is one more socket to the same machine
                // the position sync dials, so it answers to the same block:
                // opening it while the permission is refused buys a retry
                // loop of timeouts and no events. It reports nothing —
                // the guarded sync already says the account is blocked —
                // and the next connection picks up a grant.
                remoteRouter
                    .liveFor(server.kind)
                    .takeIf { server.credentials != null }
                    ?.takeIf { !localNetwork.blocks(server.baseUrl) }
            },
            coordinator = positionSync,
            reconnectOn = localNetwork.grants,
            requestBook = latestPositionSync::signalLive,
            reportFailure = { identity, reason ->
                if (database.remoteServerDao().get()?.let(LiveIdentity::from) == identity) {
                    syncReporting.report(
                        com.chmouel.liseur.data.remote.PositionSyncStatus
                            .Failed(reason),
                    )
                }
            },
        )

    val readingPositions =
        ReadingPositionPublisher(
            scope = applicationScope,
            overrideFor = { database.readingProgressDao().get(it)?.override ?: com.chmouel.liseur.domain.FinishedOverride.NONE },
            persist = com.chmouel.liseur.data.bookorbit
                .BookOrbitLocalPositionWriter(database)::save,
            refreshFinished = finishedState::refreshFromProgress,
            markFinished = { finishedState.recordFinished(it) },
            beginCompletionReport = {
                val capture = usageReporting.beginSession()
                val report: () -> Unit = { capture(com.chmouel.liseur.insights.UsageEvent.BOOK_FINISHED) }
                report
            },
            markFinishedWithReport = { book, report -> finishedState.recordFinished(book, report) },
            latestSync = latestPositionSync,
            scheduleClose = {
                PositionSyncWorker.pushBook(context.applicationContext, it)
                readingTracker.bookChanged(it)
            },
            onError = { message, error -> Log.e("reading-position", message, error) },
        )

    private val overlayCache by lazy { OverlayCache(File(appContext.cacheDir, "epub-audio")) }
    private val compiledNarrations = CompiledNarrations(NarrationStore(File(appContext.cacheDir, "epub-narration")))

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun recordings(bookId: String, playback: Boolean): Flow<NarrationOptions> {
        val rows = database.bookDao().observeByUrl(bookId)
        val local = rows.distinctUntilChangedBy { it?.audioEdition() }.flatMapLatest { book ->
            val url = book?.openableUri()?.let { AbsoluteUrl(it) }
                ?: return@flatMapLatest flowOf(NarrationOptions(OverlayState.ABSENT))
            // Nothing comes before the outcome or slow work, so a resume keeps the last recording on screen.
            flow {
                bookRemoval.awaitCleanup(bookId)
                val handle = openBookHandles.acquire(bookId)
                val publication = handle?.publication ?: run {
                    emit(NarrationOptions(OverlayState.CHECKING))
                    val asset = assetRetriever.retrieve(url).getOrElse { error("Unavailable EPUB") }
                    publicationOpener.open(asset, allowUserInteraction = false).getOrElse {
                        asset.close()
                        error("Cannot open EPUB")
                    }
                }
                try {
                    val recording = publication.embeddedNarration(
                        book, rows, bookFingerprints, handle, playback, compiledNarrations, overlayCache,
                        appContext.getString(R.string.audio_included),
                    ) { emit(NarrationOptions(OverlayState.PREPARING)) }
                    if (recording == null) emit(NarrationOptions(OverlayState.ABSENT))
                    else emit(NarrationOptions(OverlayState.READY, listOf(recording)))
                } finally {
                    if (handle != null) handle.release() else publication.close()
                }
            }.catch {
                if (it is CancellationException) throw it
                emit(NarrationOptions(OverlayState.FAILED))
            }
        }
        val remote = remoteRecordings(bookId, playback)
            .map<List<Recording>, List<Recording>?> { it }.onStart { emit(null) }
        return local.combine(remote) { embedded, recordings ->
            embedded.copy(recordings = embedded.recordings + recordings.orEmpty(), remotePending = recordings == null)
        }.flowOn(Dispatchers.IO)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun remoteRecordings(bookId: String, playback: Boolean): Flow<List<Recording>> =
        database.remoteServerDao().observe()
            .distinctUntilChangedBy { it?.let { row -> Triple(LiveIdentity.from(row), row.addedAt, row.canDownload) } }
            .combine(audioStorage.files.changes) { server, _ -> server }
            .flatMapLatest { server ->
                val source = server?.let { remoteRouter.audiobooksFor(it.kind) }
                if (source == null) return@flatMapLatest flowOf(emptyList())
                database.bookDao().observeByUrl(bookId)
                    .distinctUntilChangedBy { it?.let { row -> Triple(row.id, row.remoteUuid, row.linkGeneration) } }
                    .flatMapLatest { book ->
                        if (book == null) flowOf(emptyList())
                        else {
                            bookRemoval.awaitCleanup(bookId)
                            source.recordings(server, book, playback)
                                .catch { if (it is CancellationException) throw it }
                                .onEmpty { emit(emptyList()) }
                        }
                    }
            }.flowOn(Dispatchers.IO)

    internal suspend fun recordingToDownload(bookId: String, key: String): Recording? {
        val server = database.remoteServerDao().get() ?: return null
        val source = remoteRouter.audiobooksFor(server.kind) ?: return null
        val book = database.bookDao().getByUrl(bookId) ?: return null
        bookRemoval.awaitCleanup(bookId)
        return source.recordings(server, book, playback = false)
            .firstOrNull { list -> list.any { it.downloadKey == key } }?.first { it.downloadKey == key }
    }

    internal suspend fun restoreRecording(
        bookId: String,
        recording: Recording,
        pull: com.chmouel.liseur.audiobook.AudioPull?,
    ): Long? {
        var time: Long? = null
        readingPositions.inOrder {
            time = audioStorage.restore(recording, database.readingProgressDao().get(bookId)?.positionRevision, pull)
        }
        return time
    }

    val listeningCheckpoints = ListeningCheckpoints(readingPositions, networkAvailability)

    /** The book left paused while read aloud, put back when it reopens after the app closed. */
    val pausedListening =
        com.chmouel.liseur.readaloud.PausedListening(
            store =
                com.chmouel.liseur.readaloud
                    .DataStorePausedReadAloudStore(context.applicationContext),
            queue = readingPositions::afterQueuedWrites,
            saved = { book ->
                database.readingProgressDao().get(book)?.let {
                    com.chmouel.liseur.readaloud
                        .SavedPlace(it.positionRevision, it.locatorJson)
                }
            },
        )

    /** The servers and keys on the Services page, shared by every feature that reaches one. */
    internal val serverConnections: ServerConnections by lazy {
        ServerConnections(appSettings, ServerKeys(context.applicationContext), localNetwork)
            .also { it.addListener { requireWholeBookChecks() } }
    }

    /** The service and model the reading companion uses: a listed server, and in the Play build Gemini too. */
    internal val companionServer: com.chmouel.liseur.companion.CompanionServer by lazy {
        com.chmouel.liseur.companion.CompanionFeatureFactory
            .create(context.applicationContext, this)
    }

    /** The build's own accounts on the Services page, such as the Play build's Gemini key. */
    internal val serviceAccounts: ServiceAccounts by lazy {
        ServiceAccounts(context.applicationContext, serverConnections)
    }

    /** Where reading is reported beyond the library's own servers: Hardcover in the Play build, nowhere in the F-Droid one. */
    internal val readingTracker: ReadingTracker by lazy {
        ReadingTracker(context.applicationContext, database)
    }

    // Observing launcher availability must not initialize a voice engine at startup.
    private val openedReadAloud = MutableStateFlow<ReadAloudFeature?>(null)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    internal val listeningBookId = openedReadAloud.flatMapLatest { it?.session ?: flowOf(null) }
        .map { it?.bookId }.distinctUntilChanged()

    val readAloud: ReadAloudFeature by lazy {
        ReadAloudFeatureFactory.create(context.applicationContext, this).also { openedReadAloud.value = it }
    }

    /** Translating a selected passage: the phone's translator, or a service from the Services page. */
    val translate: TranslateFeature by lazy {
        TranslateFeatureFactory.create(context.applicationContext, this)
    }

    internal val wholeBookTranslations by lazy {
        com.chmouel.liseur.translate
            .WholeBookTranslations(context.applicationContext, this, applicationScope)
    }

    /** Whole-book jobs, empty without opening translation storage until there is some. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    internal val wholeBookRecords: Flow<List<com.chmouel.liseur.translate.KeptTranslation>> =
        savedTranslationsOpened
            .map { opened -> opened || savedTranslationsFile.exists() }
            .distinctUntilChanged()
            .flatMapLatest { stored -> if (stored) wholeBookTranslations.records else flowOf(emptyList()) }
            .flowOn(Dispatchers.IO)

    /** Reading added up across every device, when a server keeps it. */
    val syncInsights =
        LiseurSyncInsights(
            serverDao = database.remoteServerDao(),
            identityDao = database.workIdentityDao(),
        )

    val syncSnapshots =
        LiseurSyncSnapshots(
            database.remoteServerDao(),
            database.readingSessionDao(),
            database.sessionTransmissionDao(),
            database.workIdentityDao(),
            deviceKey = { deviceIdentity.current().id },
        )

    /** Other devices' reading from the last proven snapshot, for the widgets. */
    val remoteStatsCache =
        RemoteStatsCache(
            database.remoteStatsDao(),
            database.remoteServerDao(),
            inTransaction = { work -> database.withTransaction { work() } },
        )

    val remoteStatsRefresh =
        RemoteStatsRefresh(
            source = syncSnapshots,
            sessions = database.readingSessionDao(),
            cache = remoteStatsCache,
            canAccess = {
                database.remoteServerDao().get()?.let { !localNetwork.blocks(it.baseUrl) } == true
            },
        )

    val remoteCatalog =
        RemoteCatalogRepository(
            router = remoteRouter,
            serverDao = database.remoteServerDao(),
            bookDao = database.bookDao(),
            bookRemoval = bookRemoval,
            inTransaction = { work -> bookRemoval.together(work) },
            networkAvailability = networkAvailability,
            localNetwork = localNetwork,
            metadataDao = database.bookMetadataDao(),
            identityDao = database.workIdentityDao(),
            fingerprintOf = { bookFingerprints.of(it) },
        )

    private val browseOrbitSessions = mutableMapOf<Long, com.chmouel.liseur.data.bookorbit.BookOrbitSession>()

    fun browseOrbitSession(serverId: Long): com.chmouel.liseur.data.bookorbit.BookOrbitSession =
        synchronized(browseOrbitSessions) {
            browseOrbitSessions.getOrPut(serverId) {
                com.chmouel.liseur.data.bookorbit.BookOrbitSession(
                    database.remoteServerDao(),
                    serverId = serverId,
                )
            }
        }

    fun browseOrbitFile(serverId: Long): com.chmouel.liseur.data.bookorbit.BookOrbitFileSource =
        com.chmouel.liseur.data.bookorbit
            .BookOrbitFileSource(browseOrbitSession(serverId))

    val browseCatalog =
        BrowseCatalogRepository(
            servers = database.remoteServerDao(),
            books = database.bookDao(),
            orbitBindings = database.bookOrbitBindingDao(),
            removal = bookRemoval,
            downloads = bookDownloads,
            router = remoteRouter,
            setups = serverSetups,
            orbitCatalog = { id ->
                com.chmouel.liseur.data.bookorbit.BookOrbitCatalogClient(
                    bindings = database.bookOrbitBindingDao(),
                    serverDao = database.remoteServerDao(),
                    http =
                        com.chmouel.liseur.data.bookorbit
                            .BookOrbitHttp(browseOrbitSession(id)),
                    inTransaction = { work -> database.withTransaction { work() } },
                    serverId = id,
                    bookUrlFor = { remoteId -> BrowseCatalogRepository.bookUrl(id, ServerKind.BOOKORBIT, remoteId) },
                    persistCatalogBindings = false,
                )
            },
            closeOrbit = { server ->
                try {
                    browseOrbitSession(server.id).close(server)
                } finally {
                    synchronized(browseOrbitSessions) { browseOrbitSessions.remove(server.id) }
                }
            },
            inTransaction = { work -> bookRemoval.together(work) },
            metadata = database.bookMetadataDao(),
            observedBooks = libraryRepository.books,
        )

    val seriesExtras =
        SeriesExtrasRepository(
            account = remoteAccount,
            dao = database.seriesExtraDao(),
            networkAvailability = networkAvailability,
        )
}

// Between sweeps of saved translations while the library keeps changing, as through a scan.
private const val SWEEP_SPACING_MS = 1_000L

val Context.container: AppContainer
    get() = (applicationContext as LiseurApplication).container
