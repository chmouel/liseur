package com.chmouel.liseur.reader

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.chmouel.liseur.companion.CompanionNotes
import com.chmouel.liseur.companion.NoteTarget
import com.chmouel.liseur.R
import com.chmouel.liseur.audiobook.AudioPull
import com.chmouel.liseur.container
import com.chmouel.liseur.readaloud.PausedListening
import com.chmouel.liseur.readaloud.ReadAloudFeature
import com.chmouel.liseur.reader.chrome.BookSyncChoice
import com.chmouel.liseur.reader.chrome.BookSyncVerdict
import com.chmouel.liseur.reader.chrome.SyncRelation
import com.chmouel.liseur.reader.focus.FocusReadingController
import com.chmouel.liseur.reader.focus.FocusReadingState
import com.chmouel.liseur.data.calibre.BookDownloadRepository
import com.chmouel.liseur.data.remote.PreviewOutcome
import com.chmouel.liseur.data.remote.RemoteAccountRepository
import com.chmouel.liseur.data.remote.ResolveOutcome
import com.chmouel.liseur.data.remote.ResumeConfidence
import com.chmouel.liseur.data.remote.SPOTIFY_ENABLED
import com.chmouel.liseur.data.remote.SeriesExtrasRepository
import com.chmouel.liseur.data.remote.SyncPreview
import com.chmouel.liseur.data.db.AnnotationKind
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookAnnotation
import com.chmouel.liseur.data.db.BookAnnotationDao
import com.chmouel.liseur.data.db.BookDao
import com.chmouel.liseur.data.bookorbit.BookOrbitAnnotationSync
import com.chmouel.liseur.data.bookorbit.BookOrbitApproximateOffer
import com.chmouel.liseur.data.bookorbit.BookOrbitCfiRepository
import com.chmouel.liseur.data.bookorbit.BookOrbitConflictPreview
import com.chmouel.liseur.data.bookorbit.BookOrbitEpubPackage
import com.chmouel.liseur.data.bookorbit.BookOrbitLocalCandidate
import com.chmouel.liseur.data.bookorbit.BookOrbitOpenedEpub
import com.chmouel.liseur.data.bookorbit.BookOrbitProgressClient
import com.chmouel.liseur.data.bookorbit.BookOrbitPositionAgreementRepository
import com.chmouel.liseur.data.bookorbit.BookOrbitPositionExchange
import com.chmouel.liseur.data.bookorbit.BookOrbitPullOffer
import com.chmouel.liseur.data.bookorbit.serverMovedAway
import com.chmouel.liseur.reader.progress.BookOrbitIncomingAnchor
import com.chmouel.liseur.reader.progress.BookOrbitOpening
import com.chmouel.liseur.reader.ResourceAddress
import com.chmouel.liseur.data.db.BookScreen
import com.chmouel.liseur.data.db.BookScreenDao
import com.chmouel.liseur.data.db.BookReadingMode
import com.chmouel.liseur.data.db.BookReadingModeDao
import com.chmouel.liseur.data.db.scrollsWith
import com.chmouel.liseur.data.db.keepsScreenOnWith
import com.chmouel.liseur.data.db.BookTypography
import com.chmouel.liseur.data.db.BookTypographyDao
import com.chmouel.liseur.data.db.withTypographyOf
import com.chmouel.liseur.data.db.ReadingProgress
import com.chmouel.liseur.data.db.ReadingProgressDao
import com.chmouel.liseur.data.library.primaryEpubAuthors
import com.chmouel.liseur.data.library.LocalLibraryRepository
import com.chmouel.liseur.data.library.shareLatest
import com.chmouel.liseur.data.library.ReadingSessionManager
import com.chmouel.liseur.data.settings.AppSettingsRepository
import com.chmouel.liseur.data.settings.BrightnessSlot
import com.chmouel.liseur.data.settings.BrightnessTimeout
import com.chmouel.liseur.data.settings.DefinitionTarget
import com.chmouel.liseur.data.settings.FooterField
import com.chmouel.liseur.data.settings.FooterMode
import com.chmouel.liseur.data.settings.ReaderAction
import com.chmouel.liseur.data.settings.FooterSlot
import com.chmouel.liseur.data.settings.ReadingFont
import com.chmouel.liseur.data.settings.ReaderPreferencesRepository
import com.chmouel.liseur.data.settings.ReadingPaceRepository
import com.chmouel.liseur.data.settings.UserFontRepository
import com.chmouel.liseur.data.settings.fonts.UserFont
import com.chmouel.liseur.sync.PositionSyncCoordinator
import com.chmouel.liseur.sync.SyncScope
import com.chmouel.liseur.sync.PositionUpdate
import com.chmouel.liseur.sync.ReadingPositionPublisher
import com.chmouel.liseur.tts.SpeechTranslation
import com.chmouel.liseur.data.settings.ColumnMode
import com.chmouel.liseur.data.settings.PageTurnStyle
import com.chmouel.liseur.data.settings.ReaderPrefs
import com.chmouel.liseur.data.settings.ReaderTextAlign
import com.chmouel.liseur.data.settings.ReaderThemeChoice
import com.chmouel.liseur.data.settings.EdgeBrightness
import com.chmouel.liseur.data.settings.ReaderOrientation
import com.chmouel.liseur.data.settings.ScreenHandling
import com.chmouel.liseur.data.settings.TapLayout
import com.chmouel.liseur.data.settings.TypographyRange
import com.chmouel.liseur.data.settings.syncedVerticalMargins
import com.chmouel.liseur.domain.EPSILON
import com.chmouel.liseur.domain.SeriesExtras
import com.chmouel.liseur.domain.seriesIdForExtras
import com.chmouel.liseur.domain.DictionaryUrl
import com.chmouel.liseur.domain.exportNotebookMarkdown
import com.chmouel.liseur.readaloud.isSpokenBookmark
import com.chmouel.liseur.reader.annotations.SelectionActionLayout
import com.chmouel.liseur.reader.annotations.BookOrbitAnnotationImport
import com.chmouel.liseur.reader.annotations.HighlightPalette
import com.chmouel.liseur.reader.annotations.HighlightTint
import com.chmouel.liseur.reader.annotations.NoteText
import com.chmouel.liseur.reader.annotations.highlightDestination
import com.chmouel.liseur.reader.annotations.highlightTranslation
import com.chmouel.liseur.reader.annotations.locator
import com.chmouel.liseur.ui.messageRes
import com.chmouel.liseur.reader.progress.BookPositions
import com.chmouel.liseur.reader.progress.ExactLocatorAnchor
import com.chmouel.liseur.reader.progress.BookChapter
import com.chmouel.liseur.reader.progress.GoToPageResolver
import com.chmouel.liseur.reader.progress.GoToQuestions
import com.chmouel.liseur.reader.progress.namedChapters
import com.chmouel.liseur.reader.progress.pagesLeftInChapter
import com.chmouel.liseur.reader.footnotes.FootnoteResolver
import com.chmouel.liseur.reader.progress.ReaderProgress
import com.chmouel.liseur.reader.progress.ReadingPace
import com.chmouel.liseur.reader.progress.ReadingSpeedEstimator
import com.chmouel.liseur.reader.progress.ResourceAnchor
import com.chmouel.liseur.reader.progress.StableBookProgress
import com.chmouel.liseur.reader.progress.namesItsPage
import com.chmouel.liseur.reader.progress.samePage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectIndexed
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.epub.pageList
import org.readium.r2.shared.publication.indexOfFirstWithHref
import org.readium.r2.shared.publication.services.isRestricted
import org.readium.r2.shared.publication.services.search.search
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.data.CompositeContainer
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.use
import org.readium.r2.streamer.PublicationOpener
import java.util.UUID
import java.io.IOException
import kotlin.coroutines.coroutineContext

// A source peek or an unverified BookOrbit proposal takes precedence over the stored sync position.
internal fun syncedOpeningTarget(
    lookTarget: Locator?,
    incoming: Locator?,
    approximateTarget: Locator?,
    syncedStoredTarget: Locator?,
): Locator? = if (lookTarget != null || incoming != null) null else approximateTarget ?: syncedStoredTarget

// Opening, catching up and going back use the same place. Only navigation
// uses a bare fragment. Progress calculations still need the fractions.
internal data class ReaderResume(val place: Locator, val paragraph: Locator?)

internal fun readerResume(
    saved: Locator?,
    progression: Double?,
    readingOrder: Collection<String>,
    alternate: Boolean,
    paragraphs: Map<String, Set<String>>,
    remote: Boolean,
    byProgression: (Double) -> Locator?,
): ReaderResume? {
    if (!alternate) ResourceAnchor.exactIn(saved, readingOrder)?.let { return ReaderResume(it, null) }
    if (paragraphs.isNotEmpty()) {
        val local = ResourceAnchor.passageIn(saved, readingOrder)
        val paragraph = local?.let { editionParagraph(it, paragraphs) }
        if (paragraph != null) {
            val place = ResourceAnchor.sanitize(local) ?: paragraph
            return ReaderResume(place, paragraph)
        }
    }
    val fallback = if (remote || alternate) {
        ResourceAnchor.approximateTarget(saved, progression, readingOrder, byProgression)
    } else {
        ResourceAnchor.resumeTarget(saved, progression, readingOrder, byProgression)
    }
    return fallback?.let { ReaderResume(it, null) }
}

class ReaderViewModel(
    private val bookUrl: AbsoluteUrl,
    /**
     * The book's permanent identity in the library, which for a book from
     * calibre-web is not the file it currently lives in — so where you got
     * to survives the download being removed and fetched again.
     */
    private val bookId: String,
    /** A passage to open at for a look, such as a quote from Home; the saved place stays put. */
    private val openAt: String? = null,
    private val assetRetriever: AssetRetriever,
    private val publicationOpener: PublicationOpener,
    private val progressDao: ReadingProgressDao,
    private val bookDao: BookDao,
    private val annotationDao: BookAnnotationDao,
    private val typographyDao: BookTypographyDao,
    private val bookScreenDao: BookScreenDao,
    private val readingModeDao: BookReadingModeDao,
    private val library: LocalLibraryRepository,
    private val prefsRepo: ReaderPreferencesRepository,
    private val readingPace: ReadingPaceRepository,
    private val positionSync: PositionSyncCoordinator,
    private val appSettings: AppSettingsRepository,
    private val positionPublisher: ReadingPositionPublisher,
    private val downloads: BookDownloadRepository,
    private val seriesExtras: SeriesExtrasRepository,
    private val remoteAccount: RemoteAccountRepository,
    private val bookOrbitCfis: BookOrbitCfiRepository? = null,
    private val bookOrbitProgress: BookOrbitProgressClient? = null,
    private val bookOrbitAgreement: BookOrbitPositionAgreementRepository? = null,
    private val bookOrbitExchange: BookOrbitPositionExchange? = null,
    private val bookOrbitAnnotationSync: BookOrbitAnnotationSync? = null,
    private val userFonts: UserFontRepository,
    sessionManager: ReadingSessionManager,
    private val requestBookSync: (String) -> Unit = {},
    private val refreshSpotifyOnOpen: suspend (String) -> Unit = {},
    private val openBookHandles: OpenBookHandles = OpenBookHandles(),
    private val editionContext: android.content.Context? = null,
    val usageReporting: com.chmouel.liseur.insights.UsageReporting? = null,
    val readAloud: ReadAloudFeature = ReadAloudFeature.None,
    private val pausedListening: PausedListening? = null,
    private val listening: ListeningRequest? = null,
    private val pendingRemotePull: (ReadingProgress) -> AudioPull? = { null },
) : ViewModel() {

    /**
     * The fonts the reader has imported, for the navigator to declare.
     *
     * All of them, not just the selected one — declaring the lot up front
     * is what makes switching between them as instant as it already is
     * for the bundled four. The web view only fetches the family the page
     * actually uses.
     */
    val importedFonts: StateFlow<List<UserFont>> = userFonts.fonts

    private val sessions = sessionManager.recorder(bookId)
    private val timeSpent = sessionManager.observeTotal(bookId)

    val focusReadingController = FocusReadingController(
        usageReporting = usageReporting,
        scope = viewModelScope,
        appSettings = appSettings,
    )
    val focusReadingState: StateFlow<FocusReadingState?> = focusReadingController.state

    /** Whether [open] got far enough to declare this book being read. */
    @Volatile
    private var readingDeclared = false
    internal var openingAudioPull: AudioPull? = null
        private set
    private val bookOrbitOpening = BookOrbitOpening()
    private var verifiedOpeningSettlementPending = false

    /** Opened at a percentage-only BookOrbit place; agreed on the first saved move. */
    private var approximateOpening: BookOrbitApproximateOffer? = null
    private var approximateOpeningSettlementPending = false
    private var approximateDeclinedPending: BookOrbitApproximateOffer? = null
    private var approximateWayBack: JumpBack? = null

    /** When this device saved the place a BookOrbit choice offers to keep. */
    private var bookOrbitChoiceLocalAt: Long? = null

    fun onBookOrbitOpeningVerified(locator: Locator) {
        // A choice being applied has already been verified and answered.
        if (bookOrbitOpening.chosen != null) return
        val ready = _state.value as? UiState.Ready
        bookOrbitOpening.verify(
            locator.toJSON().toString(), ready?.openedBookOrbit,
        )?.let { preview ->
            _bookSync.value = bookOrbitChoice(preview, bookOrbitOpening.choice?.second)
        }
        if (bookOrbitOpening.verifiedPull != null) {
            verifiedOpeningSettlementPending = true
            if (ready != null && ready.bookOrbitFallback != null && bookOrbitOpening.choice == null) {
                _state.value = ready.copy(bookOrbitFallback = null, syncedOpening = locator)
            }
        }
    }

    fun onBookOrbitOpeningFailed() {
        if (bookOrbitOpening.chosen != null || bookOrbitOpening.verifiedPull != null ||
            bookOrbitOpening.pull == null && bookOrbitOpening.choice == null
        ) return
        val wasFreshPull = bookOrbitOpening.pull?.fresh == true
        val retry = bookOrbitOpening.choice?.first?.takeIf { it.retryRequired && it.canKeepLocal }
        bookOrbitOpening.failed()
        verifiedOpeningSettlementPending = false
        (_state.value as? UiState.Ready)?.bookOrbitFallback?.let(::prepareLocator)?.let { fallback ->
            lastLocator = fallback
            _progress.value = progressAt(fallback)
            if (wasFreshPull && positionSaveBaseline == null) {
                updatePositionSaveBaseline(fallback)
            }
        }
        if (_bookSync.value == BookSync.Asking || _bookSync.value is BookSync.BookOrbitChoice) {
            _bookSync.value = BookSync.Idle
        }
        if (retry != null) {
            bookOrbitOpening.propose(null, retry to null)
            _bookSync.value = bookOrbitChoice(retry, offer = null)
        }
        clearBookOrbitChoicePending()
    }

    private fun clearBookOrbitChoicePending() {
        val ready = _state.value as? UiState.Ready ?: return
        if (ready.bookOrbitChoicePending || ready.bookOrbitFallback != null) {
            _state.value = ready.copy(bookOrbitChoicePending = false, bookOrbitFallback = null)
        }
    }

    /** Both places of a BookOrbit choice, in the terms the reader sees on the page. */
    private fun bookOrbitChoice(
        preview: BookOrbitConflictPreview,
        offer: BookOrbitPullOffer?,
    ): BookSync.BookOrbitChoice {
        fun locatorOf(json: String?) =
            json?.let { runCatching { Locator.fromJSON(JSONObject(it)) }.getOrNull() }
        val remotePercent = preview.remote.percentage / 100
        return BookSync.BookOrbitChoice(
            preview = preview,
            canTakeRemote = offer != null,
            here = pointAt(
                locatorOf(preview.localLocator), preview.localProgression ?: 0.0,
                bookOrbitChoiceLocalAt,
            ),
            there = pointAt(
                locatorOf(offer?.locatorJson), remotePercent,
                preview.remote.displayTime?.let {
                    runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
                },
            ),
        )
    }

    /** A verified place is exact; without one only the percentage is known. */
    private fun pointAt(locator: Locator?, progression: Double, at: Long?): SyncPoint {
        val shown = locator?.let(::progressAt)
            ?: return point(progression, at = at).copy(chapter = locator?.title)
        return SyncPoint(
            progression = progression,
            page = shown.position,
            totalPages = shown.totalPositions,
            at = at,
            chapter = shown.chapterTitle ?: locator?.title,
            confidence = ResumeConfidence.EXACT,
        )
    }

    fun onBookOrbitNavigatorLost() {
        bookOrbitOpening.navigatorLost()
        if (bookOrbitOpening.choice?.second != null && bookOrbitOpening.chosen == null) {
            _bookSync.value = BookSync.Asking
        }
    }

    /**
     * What the Define action needs before it opens a card or another app.
     *
     * @param target Where the Define action sends selected text.
     * @param enabled Whether the reader has agreed to online lookups.
     * @param baseUrl The dictionary site they chose.
     * @param altLanguage The alternative-language setting: a language, [com.chmouel.liseur.reader.dictionary.ALT_LANGUAGE_OFF], or null for automatic.
     */
    data class DictionarySettings(
        val target: DefinitionTarget = DefinitionTarget.Default,
        val enabled: Boolean = false,
        val baseUrl: String = DictionaryUrl.DEFAULT_BASE_URL,
        val altLanguage: String? = null,
        val onLongPress: Boolean = false,
    )

    /** The dictionary's opt-in state, watched so the card reacts to it. */
    val dictionary: StateFlow<DictionarySettings> = appSettings.settings
        .map {
            DictionarySettings(
                it.definitionTarget,
                it.dictionaryLookupEnabled,
                it.dictionaryBaseUrl,
                it.dictionaryAltLanguage,
                it.dictionaryOnLongPress,
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DictionarySettings())

    /** Turns online definitions on, from the card that asked for them. */
    fun enableDictionary() {
        viewModelScope.launch { appSettings.setDictionaryLookupEnabled(true) }
    }

    sealed interface UiState {
        data object Loading : UiState

        data class Ready(
            val publication: Publication,
            val displayAuthors: List<String>,
            val navigatorFactory: EpubNavigatorFactory,
            val initialLocator: Locator?,
            val syncedOpening: Locator? = null,
            val openedBookOrbit: BookOrbitOpenedEpub? = null,
            val bookOrbitFallback: Locator? = null,
            val bookOrbitChoicePending: Boolean = false,
        ) : UiState

        data class Failure(
            val message: String,
            @StringRes val messageRes: Int? = null,
        ) : UiState
    }
    private val _state = MutableStateFlow<UiState>(UiState.Loading)
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _progress = MutableStateFlow<ReaderProgress?>(null)

    /** Where the reader is in the book, once positions are computed. */
    val progress: StateFlow<ReaderProgress?> = _progress.asStateFlow()

    private val _jumpBack = MutableStateFlow<JumpBack?>(null)

    /** Offer to return to where reading was before the last jump. */
    val jumpBack: StateFlow<JumpBack?> = _jumpBack.asStateFlow()

    private val _peek = MutableStateFlow<SourcePeek?>(null)
    private var nextPeekReturnGeneration = 0

    /** A temporary visit to a source or a bookmark. */
    val peek: StateFlow<SourcePeek?> = _peek.asStateFlow()

    /**
     * Raised when the last page has been turned: the next volume, if
     * there is one, and how the series itself reads if there is not.
     *
     * Turning back off the endpaper withdraws the offer without undoing
     * that the book is finished.
     */
    private val endpaperReached = MutableStateFlow(false)
    private val continueAfterDownload = MutableStateFlow(false)
    private val _seriesExtras = MutableStateFlow<SeriesExtras?>(null)
    private val _pendingOpen = MutableStateFlow<NextUp?>(null)

    /**
     * The next volume to open once it is ready, kept until a resumed
     * reader takes it. A one-shot event would vanish during rotation
     * and fire while the activity is stopped.
     */
    val pendingOpen: StateFlow<NextUp?> = _pendingOpen.asStateFlow()

    private val canDownload: StateFlow<Boolean> = remoteAccount.server
        .map { it?.canDownload == true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val currentBook: StateFlow<com.chmouel.liseur.data.db.Book?> = bookDao.observeByUrl(bookId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val allBooks: Flow<List<com.chmouel.liseur.data.db.Book>> =
        library.books.shareLatest(viewModelScope)

    val continuation: StateFlow<EndpaperContinuation?> = combine(
        combine(
            // A book taken off the shelf is not offered as what to read
            // next: the reader put it away.
            allBooks.map { books -> books.filterNot { it.hidden } },
            progressDao.observeProgressions(),
            endpaperReached,
            downloads.progress,
        ) { books, progressions, endpaper, running ->
            ContinuationInputs(
                books = books,
                progressions = progressions
                    .mapNotNull { row -> row.totalProgression?.let { row.bookUrl to it } }
                    .toMap(),
                overrides = progressions.associate { it.bookUrl to it.override },
                endpaperReached = endpaper,
                downloads = running.mapValues { (_, progress) ->
                    DownloadSnapshot(
                        queued = progress.queued,
                        fraction = progress.fraction,
                        running = !progress.queued,
                    )
                },
            )
        },
        canDownload,
        _seriesExtras,
        timeSpent,
    ) { inputs, allowed, extras, totalMs ->
        val current = inputs.books.firstOrNull { it.url == bookId } ?: return@combine null
        endpaperContinuation(
            current = current,
            library = inputs.books,
            progressions = inputs.progressions,
            endpaperReached = inputs.endpaperReached,
            downloads = inputs.downloads,
            canDownload = allowed,
            extras = extras,
            timeSpentMs = totalMs,
            overrides = inputs.overrides,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The last page was turned past. The book is finished from here. */
    fun onReachedEndpaper() {
        endpaperReached.value = true
        sessions.checkpoint()
        positionPublisher.completeBook(bookId)
    }

    /**
     * The reader turned back, went to the library, or otherwise left
     * the endpaper. A download already started keeps running; it just
     * will not open itself.
     */
    fun onLeftEndpaper() {
        endpaperReached.value = false
        continueAfterDownload.value = false
        _pendingOpen.value = null
    }

    /**
     * The endpaper action was taken: open a file that is here, or fetch
     * one that is not. A download that cannot succeed is not started.
     */
    fun onContinueNext() {
        val next = continuation.value?.next ?: return
        when (next.availability) {
            is NextVolumeAvailability.Ready,
            NextVolumeAvailability.Queued,
            is NextVolumeAvailability.Downloading,
            -> {
                continueAfterDownload.value = true
            }
            NextVolumeAvailability.Remote, NextVolumeAvailability.Failed -> {
                if (!canDownload.value) return
                continueAfterDownload.value = true
                viewModelScope.launch {
                    val book = bookDao.getByUrl(next.id) ?: return@launch
                    downloads.enqueue(book)
                }
            }
            NextVolumeAvailability.Unavailable -> Unit
        }
    }

    /** The resumed reader opened the pending volume, so it is spent. */
    fun consumeOpenNext() {
        continueAfterDownload.value = false
        _pendingOpen.value = null
    }

    private data class ContinuationInputs(
        val books: List<Book>,
        val progressions: Map<String, Double>,
        val overrides: Map<String, com.chmouel.liseur.domain.FinishedOverride>,
        val endpaperReached: Boolean,
        val downloads: Map<String, DownloadSnapshot>,
    )

    private data class BookOrbitCatchUpFound(
        val pull: BookOrbitPullOffer,
        val excerpt: String?,
        val approximate: BookOrbitApproximateOffer?,
    )

    /** An offer to continue where another device has read further. */
    data class CatchUp(
        val progression: Double,
        val position: Int?,
        val excerpt: String?,
        val remoteAt: Long?,
        val confidence: ResumeConfidence,
        /** The generic sync's answer; null for a BookOrbit place. */
        val preview: SyncPreview?,
        /** A BookOrbit server place, already resolved to a passage in this book. */
        val bookOrbit: BookOrbitPullOffer? = null,
        /** Set when [bookOrbit] was saved without a CFI, so it is only a fraction of the book. */
        val bookOrbitApproximate: BookOrbitApproximateOffer? = null,
    ) {
        internal suspend fun resolve(bookId: String, coordinator: PositionSyncCoordinator): ResolveOutcome? {
            val preview = preview ?: return null
            return coordinator.resolve(
                bookUrl = bookId,
                takeRemote = true,
                atRevision = preview.localRevision ?: 0,
                expecting = preview.fingerprint(),
                peerId = preview.peerId,
            )
        }
    }

    private val _catchUp = MutableStateFlow<CatchUp?>(null)

    /** Raised when another device is further along than this page. */
    val catchUp: StateFlow<CatchUp?> = _catchUp.asStateFlow()

    val pinnedBookmarkId = appSettings.pinnedBookmark(bookId).distinctUntilChanged()

    fun toggleBookmarkPin(id: String) {
        viewModelScope.launch { appSettings.toggleBookmarkPin(bookId, id) }
    }

    suspend fun pinnedBookmarkTarget(): Locator? {
        val id = pinnedBookmarkId.first() ?: return null
        val paths = readingOrderPaths().ifEmpty { return null }
        val target = pinnedTarget(annotationDao.byId(id), bookId, paths, ::locatorAtOrBeforeProgression)
        if (target == null) appSettings.clearBookmarkPin(bookId, id)
        else usageReporting?.capture(com.chmouel.liseur.insights.UsageEvent.BOOKMARK_REVISITED)
        return target
    }

    /** Book notes first, then the anchored marks in reading order. */
    val annotations: StateFlow<List<BookAnnotation>> = annotationDao.observe(bookId)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * What the page has done with its selection, in the order it happened.
     *
     * The navigator knows where the selection is, so the screen picks the
     * details up from there rather than the view model carrying a
     * reference to it.
     *
     * One flow rather than two so that a selection being let go can
     * overtake and cancel the reading of the selection before it; see
     * [SelectionEvent]. Dropping the oldest of a burst rather than the
     * newest is the same argument: only the latest event still describes
     * the page, and the reader is never waiting on an earlier one.
     */
    private val _selectionEvents = MutableSharedFlow<SelectionEvent>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val selectionEvents: SharedFlow<SelectionEvent> = _selectionEvents.asSharedFlow()

    /**
     * Where syncing this one book has got to, when someone has asked
     * about it from the Navigate screen.
     */
    sealed interface BookSync {
        data object Idle : BookSync
        data object Asking : BookSync

        /**
         * Both positions, for the reader to choose between.
         *
         * Nothing has been applied by the time this appears: the server's
         * answer has been written down, but neither side has been
         * changed. It is raised whenever the two differ, the server being
         * *behind* included — that case is the reason the button exists,
         * since ordinary syncing has nothing to say about it and it is
         * exactly what happens after reading on a device that has not
         * caught up.
         */
        data class Choice(
            val here: SyncPoint,
            val there: SyncPoint,
            val relation: SyncRelation,
            /** The server's answer as it was shown, to act on or refuse. */
            val preview: SyncPreview,
            val furthest: SyncPoint? = null,
        ) : BookSync

        data class BookOrbitChoice(
            val preview: BookOrbitConflictPreview,
            val canTakeRemote: Boolean,
            val here: SyncPoint,
            val there: SyncPoint,
        ) : BookSync {
            init {
                require(canTakeRemote || preview.canKeepLocal)
            }
        }

        /** Nothing left to do: a message, and then out of the way. */
        data class Note(val messageRes: Int) : BookSync
    }

    /** One side's position, in the terms the reader sees on the page. */
    data class SyncPoint(
        val progression: Double,
        val page: Int?,
        val totalPages: Int?,
        /** When the server recorded it, if it said. */
        val at: Long? = null,
        /** A few words from around the anchor, when one travelled. */
        val excerpt: String? = null,
        val confidence: ResumeConfidence = ResumeConfidence.APPROXIMATE,
        /** The chapter the place is in, when it is known. */
        val chapter: String? = null,
    )

    private val _bookSync = MutableStateFlow<BookSync>(BookSync.Idle)
    val bookSync: StateFlow<BookSync> = _bookSync.asStateFlow()

    private val _bookOrbitApplyCount = MutableStateFlow(0)

    /** Changes when a BookOrbit opening choice or catch-up stops blocking read aloud. */
    val readAloudUnblocked: Flow<Unit> = combine(_bookSync, _bookOrbitApplyCount) { _, _ ->
        bookOrbitOpening.choice != null || bookOrbitCatchUpApplying != null
    }.distinctUntilChanged().filter { !it }.map { }

    internal sealed class PositionMove(val locator: Locator) {
        val event get() = when (this) {
            is Adopt -> NavigatorPositionEvent.REMOTE_ADOPTION
            is Restore, is BookOrbitCatchUp -> NavigatorPositionEvent.BOOKORBIT_RELOCATION
        }

        class Adopt(locator: Locator) : PositionMove(locator)
        class Restore(locator: Locator) : PositionMove(locator)

        // Verification and adoption belong to this particular move, even if a later offer names the same page.
        class BookOrbitCatchUp(locator: Locator) : PositionMove(locator) {
            val arrival = CompletableDeferred<Boolean>()
            val adopted = CompletableDeferred<Boolean>()

            suspend fun reportArrival(verified: Boolean, stillCurrent: () -> Boolean): Boolean {
                val landed = verified && stillCurrent()
                arrival.complete(landed)
                return landed && adopted.await() && stillCurrent()
            }
        }
    }

    private val _goTo = MutableSharedFlow<PositionMove>(extraBufferCapacity = 1)
    internal val goTo: SharedFlow<PositionMove> = _goTo.asSharedFlow()

    /**
     * A note to show over the page, its captured source, and the link to
     * where it actually lives for long notes or ones carrying a picture.
     */
    data class Footnote(
        val html: String,
        val link: Link,
        val origin: Locator?,
        val mayFallbackToPublishedPlace: Boolean,
    )

    private val _footnote = MutableStateFlow<Footnote?>(null)

    /** The note popped up over the page, if the reader tapped one. */
    val footnote: StateFlow<Footnote?> = _footnote.asStateFlow()

    internal fun showFootnote(html: String, link: Link, origin: LinkTaps.LinkOrigin) {
        _footnote.value = Footnote(
            html = html,
            link = link,
            origin = origin.place,
            mayFallbackToPublishedPlace = origin.mayFallbackToPublishedPlace,
        )
    }

    fun dismissFootnote() {
        _footnote.value = null
    }

    /**
     * The note [link] points at, if what it points at is a note.
     *
     * This is the half Readium does not do. It only recognises
     * `epub:type="noteref"` on the marker; every other spelling arrives here
     * with nothing but a link, so the target is fetched and judged on its own
     * content. Reading the resource blocks, so it is done off the main thread
     * inside the thing that blocks rather than at the call site.
     */
    suspend fun noteAt(link: Link): String? = withContext(Dispatchers.IO) {
        val publication = publication ?: return@withContext null
        val url = link.url()
        val fragment = url.fragment?.takeIf { it.isNotBlank() } ?: return@withContext null
        val resource = publication.get(url.removeFragment())
            ?: return@withContext null
        val html = resource.use { res ->
            res.read().getOrNull()?.decodeToString()
        } ?: return@withContext null
        FootnoteResolver.noteAt(html, fragment)
    }

    /** Whether this book can sync at all, so the action can stay hidden. */
    val syncable: StateFlow<Boolean> = flow { emit(positionSync.canSync(bookId)) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * Asks the server where this book was left, and puts both answers to
     * the reader.
     *
     * The one gesture in the app that is somebody asking on purpose, so
     * it is the one that asks back rather than deciding by distance. The
     * automatic paths — a book opening, the catch-up pill — still take
     * whichever side has read further, because nobody is there to answer
     * them.
     *
     * Nothing is pulled or pushed until the choice is made. Doing it the
     * other way round is the ordinary sync, which is exactly what has
     * already failed to help by the time this is pressed.
     */
    var preparePositionAction: suspend () -> Boolean = { false }

    /**
     * Told every place the reader is shown, and whether they got there by
     * reading on, so character recaps know which chapters are finished.
     * One attached after the book opened is told the place now shown.
     */
    var onPlaceShown: (Locator, Boolean) -> Unit = { _, _ -> }
        set(value) {
            field = value
            shownPlace?.let { value(it, false) }
        }
    private var shownPlace: Locator? = null

    private fun placeShown(place: Locator, movement: Boolean) {
        shownPlace = place
        onPlaceShown(place, movement)
    }

    /** Puts the place on screen on disk, for an action that reads it back; false when it could not be. */
    suspend fun savePlaceNow(): Boolean = preparePositionAction() && positionPublisher.flush(bookId)

    fun syncThisBook() {
        // A choice already on screen is the question being asked; a
        // second press behind it must not start a second one.
        if (_bookSync.value == BookSync.Asking) return
        if (_bookSync.value is BookSync.Choice) return
        if (_bookSync.value is BookSync.BookOrbitChoice) return
        _bookSync.value = BookSync.Asking
        viewModelScope.launch {
            // Every page turn already accepted has to be on disk before
            // the question is asked. Otherwise "keep this device's
            // position" offers a page no row holds — every provider reads
            // that row afresh — and the answer sends an older place, or
            // nothing at all.
            if (!preparePositionAction() || !positionPublisher.flush(bookId)) {
                _bookSync.value = BookSync.Note(R.string.reader_position_not_saved)
                return@launch
            }
            _bookSync.value = when (val outcome = positionSync.preview(bookId)) {
                PreviewOutcome.NotSynced -> BookSync.Note(R.string.reader_sync_book_not_synced)
                is PreviewOutcome.Failed -> BookSync.Note(outcome.reason.messageRes())
                is PreviewOutcome.Ready -> put(outcome.preview)
            }
        }
    }

    /** Turns a verdict into either a message or a question. */
    private suspend fun put(preview: SyncPreview): BookSync =
        when (val verdict = BookSyncChoice.decide(preview)) {
            BookSyncVerdict.NoRemote -> BookSync.Note(R.string.reader_sync_book_no_remote)
            BookSyncVerdict.InStep -> BookSync.Note(R.string.reader_sync_book_in_step)

            // Nothing to choose between: this device has no position at
            // all, so the server's is simply taken.
            BookSyncVerdict.NoLocal -> adoptRemote(preview)

            // The server is only behind on this device's own pushes.
            // There is one position, and sending it is the whole of it.
            BookSyncVerdict.Owed -> keptHere()

            is BookSyncVerdict.Ask -> BookSync.Choice(
                here = point(preview.local ?: 0.0, chapter = chapterOf(preview.localLocatorJson)),
                there = point(
                    progression = preview.remote ?: 0.0,
                    at = preview.remoteAt,
                    excerpt = preview.excerpt,
                    confidence = preview.confidence,
                    chapter = chapterOf(preview.remoteLocatorJson),
                ),
                relation = verdict.relation,
                preview = preview,
                furthest = preview.furthest?.takeIf { BookSyncChoice.offersFurthest(preview) }?.let {
                    point(
                        it.progression, it.at, ExactLocatorAnchor.excerpt(it.locatorJson), it.confidence,
                        chapter = chapterOf(it.locatorJson),
                    )
                },
            )
        }

    /** The chapter a stored place falls in, as this book names it. */
    private fun chapterOf(locatorJson: String?): String? {
        val locator = locatorJson
            ?.let { runCatching { Locator.fromJSON(JSONObject(it)) }.getOrNull() }
            ?: return null
        return progressAt(locator)?.chapterTitle ?: locator.title
    }

    /**
     * One side, said in pages where the book has been laid out and as a
     * percentage where it has not — a page number is what a reader can
     * place themselves by, but it is not known until the book has been
     * measured.
     */
    private fun point(
        progression: Double,
        at: Long? = null,
        excerpt: String? = null,
        confidence: ResumeConfidence = ResumeConfidence.APPROXIMATE,
        chapter: String? = null,
    ): SyncPoint {
        val positions = bookPositions?.takeIf { it.isUsable }
        val page = positions?.positionAtProgression(progression.toFloat())
        return SyncPoint(
            progression = progression,
            page = page,
            totalPages = positions?.totalPositions,
            at = at,
            // A stored place without a usable locator still falls in the
            // chapter of the page it is shown at.
            chapter = chapter ?: page?.let { positions?.chapterAt(it)?.title },
            excerpt = excerpt,
            confidence = confidence,
        )
    }

    /**
     * Acts on the choice.
     *
     * The server's answer is acted on as it was *shown*: the fingerprint
     * goes back with the decision, so a background run that landed a
     * different answer while the dialog sat there is refused rather than
     * silently applied. Taking the other device's position moves the
     * reader there straight away, because that is the whole point of
     * having asked.
     */
    fun resolveBookSync(takeRemote: Boolean) {
        val bookOrbit = _bookSync.value as? BookSync.BookOrbitChoice
        if (bookOrbit != null) {
            if (!bookOrbitOpening.choose(bookOrbit.preview, takeRemote)) {
                declineBookOrbitChoice(R.string.reader_sync_book_moved)
                return
            }

            applyBookOrbitChoice(bookOrbit.preview, takeRemote)
            return
        }
        val asked = _bookSync.value as? BookSync.Choice ?: return
        val preview = asked.preview
        _bookSync.value = BookSync.Asking
        viewModelScope.launch {
            val outcome = positionSync.resolve(
                bookUrl = bookId,
                takeRemote = takeRemote,
                // The revision the position on the dialog came from, not a
                // fresher read: a page turn that committed in between is
                // newer than the decision and must supersede it.
                atRevision = preview.localRevision ?: 0,
                expecting = preview.fingerprint(),
                peerId = preview.peerId,
            )
            _bookSync.value = when (outcome) {
                is ResolveOutcome.Failed -> BookSync.Note(outcome.reason.messageRes())
                ResolveOutcome.Superseded -> BookSync.Note(R.string.reader_sync_book_moved)
                ResolveOutcome.Done -> if (takeRemote) {
                    goToRemotePosition(preview)
                    BookSync.Idle
                } else {
                    keptHere()
                }
            }
        }
    }

    /**
     * Forgets the furthest position offered, then asks the question again
     * without it.
     *
     * Asked afresh rather than by dropping the card, because the server
     * has just been written to and this device's place may have been
     * saved on the way. If the two current positions still differ, that
     * choice is put straight back; otherwise the reader is told it is
     * done and an ordinary sync settles the rest.
     */
    fun forgetFurthest() {
        val preview = (_bookSync.value as? BookSync.Choice)?.preview ?: return
        if (preview.furthest == null) return
        _bookSync.value = BookSync.Asking
        viewModelScope.launch {
            if (!preparePositionAction() || !positionPublisher.flush(bookId)) {
                _bookSync.value = BookSync.Note(R.string.reader_position_not_saved)
                return@launch
            }
            when (val outcome = positionSync.forgetFurthest(bookId, preview)) {
                ResolveOutcome.Superseded -> _bookSync.value = BookSync.Note(R.string.reader_sync_book_moved)
                is ResolveOutcome.Failed -> _bookSync.value = BookSync.Note(outcome.reason.messageRes())
                ResolveOutcome.Done -> {
                    val again = (positionSync.preview(bookId) as? PreviewOutcome.Ready)?.preview
                    if (again != null && BookSyncChoice.decide(again) is BookSyncVerdict.Ask) {
                        _bookSync.value = put(again)
                    } else {
                        _bookSync.value = BookSync.Note(R.string.reader_sync_furthest_forgotten)
                        requestBookSync(bookId)
                    }
                }
            }
        }
    }

    fun resolveFurthest() {
        val preview = (_bookSync.value as? BookSync.Choice)?.preview ?: return
        val target = preview.furthest ?: return
        val beforeGeneration = readingGeneration
        _bookSync.value = BookSync.Asking
        viewModelScope.launch {
            if (!positionPublisher.flush(bookId)) {
                _bookSync.value = BookSync.Note(R.string.reader_position_not_saved)
                return@launch
            }
            val before = progressDao.get(bookId)
            if (!preparePositionAction() || !positionPublisher.flush(bookId)) {
                _bookSync.value = BookSync.Note(R.string.reader_position_not_saved)
                return@launch
            }
            val captured = preview.afterFurthestCapture(
                before, progressDao.get(bookId), readingGeneration - beforeGeneration, ::samePlaceAs,
            )
            if (captured == null) {
                _bookSync.value = BookSync.Note(R.string.reader_sync_book_moved)
                return@launch
            }
            val generation = readingGeneration
            _bookSync.value = when (val outcome = positionSync.takeFurthest(bookId, captured)) {
                ResolveOutcome.Superseded -> BookSync.Note(R.string.reader_sync_book_moved)
                is ResolveOutcome.Failed -> BookSync.Note(outcome.reason.messageRes())
                ResolveOutcome.Done -> {
                    if (readingGeneration != generation) {
                        _bookSync.value = BookSync.Note(R.string.reader_sync_book_moved)
                        return@launch
                    }
                    goToRemotePosition(preview.copy(
                        remote = target.progression, remoteAt = target.at,
                        remoteLocatorJson = target.locatorJson, confidence = target.confidence,
                        excerpt = ExactLocatorAnchor.excerpt(target.locatorJson),
                    ), fromSync = target.locallyAuthored == false)
                    requestBookSync(bookId)
                    BookSync.Idle
                }
            }
        }
    }

    /**
     * Applies a BookOrbit choice with the reader still open on it.
     *
     * The reader's own position writes stay paused until the choice has
     * landed or failed, which is what lets it write under the open book.
     * Keeping this device's place goes back there at once; taking the
     * server's stays on the verified page already shown, and returns to
     * this device's place only if the server moved meanwhile.
     */
    private fun applyBookOrbitChoice(preview: BookOrbitConflictPreview, takeRemote: Boolean) {
        val offer = bookOrbitOpening.choice?.second
        val opened = bookOrbitOpening.verifiedEpub
        _bookSync.value = BookSync.Asking
        if (!takeRemote && offer != null) returnToLocalPlace(preview)
        viewModelScope.launch {
            val saved = try {
                positionPublisher.flush(bookId) && withContext(Dispatchers.IO) {
                    withTimeoutOrNull(CHOICE_SYNC_TIMEOUT_MS) {
                        if (takeRemote) {
                            offer != null && opened != null &&
                                bookOrbitCfis?.originalDocument(opened, offer.href, downloads::fileFor) != null &&
                                bookOrbitAgreement?.adoptChosenVerifiedInReader(preview, offer) == true
                        } else {
                            bookOrbitExchange?.keepLocal(preview, inReader = true) ==
                                BookOrbitPositionExchange.Result.Pushed
                        }
                    } == true
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: IOException) {
                Log.w("bookorbit-position", "Could not apply the position choice", error)
                false
            } catch (error: BookOrbitEpubPackage.ParseException) {
                Log.w("bookorbit-position", "The original EPUB changed before applying the choice", error)
                false
            }
            if (!saved) {
                Log.w("bookorbit-position", "The position choice was not applied")
                if (takeRemote) returnToLocalPlace(preview)
            } else if (takeRemote && offer != null) {
                runCatching { Locator.fromJSON(JSONObject(offer.locatorJson)) }.getOrNull()?.let { locator ->
                    updatePositionSaveBaseline(prepareLocator(locator))
                    openingAudioPull = progressDao.get(bookId)
                        ?.takeIf { it.positionRevision == offer.expectedRevision + 1 }
                        ?.let(pendingRemotePull)
                    val ready = _state.value as? UiState.Ready
                    if (ready != null) _state.value = ready.copy(syncedOpening = locator)
                }
            }
            finishBookOrbitChoice(
                if (saved) R.string.reader_bookorbit_choice_saved else R.string.reader_bookorbit_choice_failed,
            )
        }
    }

    /** Leaves the choice unanswered and puts the reader back on this device's place. */
    private fun declineBookOrbitChoice(noteRes: Int?) {
        val preview = bookOrbitOpening.choice?.first
        if (preview != null && bookOrbitOpening.choice?.second != null) returnToLocalPlace(preview)
        finishBookOrbitChoice(noteRes)
    }

    private fun finishBookOrbitChoice(noteRes: Int?) {
        bookOrbitOpening.resolved()
        verifiedOpeningSettlementPending = false
        clearBookOrbitChoicePending()
        _bookSync.value = noteRes?.let { BookSync.Note(it) } ?: BookSync.Idle
    }

    /**
     * Moves off the server's preview back to where this device was. The
     * reader is told it is already there, so arriving is not a page turn.
     */
    private fun returnToLocalPlace(preview: BookOrbitConflictPreview) {
        val local = (_state.value as? UiState.Ready)?.bookOrbitFallback
            ?: runCatching { Locator.fromJSON(JSONObject(preview.localLocator)) }.getOrNull()
            ?: preview.localProgression?.let(::locatorAtOrBeforeProgression)
            ?: return
        val target = prepareLocator(local)
        lastLocator = target
        updatePositionSaveBaseline(target)
        _progress.value = progressAt(target)
        _goTo.tryEmit(PositionMove.Restore(target))
    }

    /**
     * Sends the position that was kept, and says only what it can see.
     *
     * Settling the disagreement is not sending: calibre-web and Komga
     * push inside that call, liseur-sync and kosync only clear what was
     * pending and leave the position owed. So a book sync follows — and
     * its outcome is still not proof, since with two partners it is the
     * two of them folded into one answer. Hence the wording: kept here,
     * and on its way.
     */
    private suspend fun keptHere(): BookSync {
        runCatching { positionSync.request(SyncScope.Book(bookId)) }
        return BookSync.Note(R.string.reader_sync_book_kept)
    }

    /**
     * Takes the server's position where there is nothing to weigh it
     * against, and moves the reader there.
     *
     * Guarded like a decision made in a dialog, because it is one made a
     * moment earlier: the turn was let go between the preview and this,
     * and what the preview saw must still be what the server says.
     */
    private suspend fun adoptRemote(preview: SyncPreview): BookSync {
        val outcome = positionSync.resolve(
            bookUrl = bookId,
            takeRemote = true,
            atRevision = preview.localRevision ?: 0,
            expecting = preview.fingerprint(),
            peerId = preview.peerId,
        )
        return when (outcome) {
            is ResolveOutcome.Failed -> BookSync.Note(outcome.reason.messageRes())
            ResolveOutcome.Superseded -> BookSync.Note(R.string.reader_sync_book_moved)
            ResolveOutcome.Done -> {
                goToRemotePosition(preview)
                BookSync.Idle
            }
        }
    }

    /** Puts the question away, leaving the server's answer on disk for later. */
    fun dismissBookSync() {
        if (_bookSync.value is BookSync.BookOrbitChoice) {
            declineBookOrbitChoice(null)
            return
        }
        _bookSync.value = BookSync.Idle
    }

    /**
     * Settles a disagreement an ordinary sync preserved, before the book
     * opens.
     *
     * The further side wins, so the book simply opens at the right page.
     * When that page came from the other device, the way-back pill is
     * raised over the first page shown: the announcement that the book
     * jumped ahead, and the one tap that undoes it for a reread.
     */
    private suspend fun settlePreservedConflict(
        publication: Publication,
        abandonedRun: Boolean,
    ) {
        val preview = positionSync.preservedConflict(bookId, abandonedRun) ?: return
        val there = preview.remote ?: return
        val here = preview.local ?: 0.0
        val takeRemote = there > here
        val localLocator = progressDao.get(bookId)?.locatorJson
            ?.let { runCatching { Locator.fromJSON(JSONObject(it)) }.getOrNull() }
        val outcome = positionSync.resolve(
            bookId,
            takeRemote,
            preview.localRevision ?: 0,
            expecting = preview.fingerprint(),
            peerId = preview.peerId,
        )
        // On failure the disagreement stays preserved and will be
        // settled on the next open; the book still opens now.
        if (outcome != ResolveOutcome.Done || !takeRemote) return
        positionsFor(publication)
        this@ReaderViewModel.publication = publication
        offerWayBack(localLocator, here, preview)
    }

    /**
     * Raises the way-back pill for a place the reader has not actually
     * been this session — the position this device held before a sync
     * moved it. [onJump] cannot do this: the book is not open yet, so
     * there is no last locator to remember.
     */
    private fun offerWayBack(
        exactLocal: Locator?,
        progression: Double,
        preview: SyncPreview,
    ) {
        val positions = bookPositions?.takeIf { it.isUsable } ?: return
        val resume = resumeAt(exactLocal, progression, positions) ?: return
        val prepared = prepareLocator(resume.place)
        val position = positions.resolve(prepared)?.position
        _jumpBack.value = JumpBack(
            locator = resume.paragraph ?: prepared,
            position = position,
            fromSync = true,
            excerpt = preview.excerpt.takeUnless { alternateLanguage },
            remoteAt = preview.remoteAt,
            confidence = if (alternateLanguage) ResumeConfidence.APPROXIMATE else preview.confidence,
            resumePosition = preview.remote?.let {
                positions.locatorAtOrBeforeProgression(it)
                    ?.let(positions::resolve)
                    ?.position
            },
        )
        jumpBackTimer?.cancel()
        jumpBackTimer = viewModelScope.launch {
            delay(JUMP_BACK_TIMEOUT_MS)
            _jumpBack.value = null
        }
    }

    /** The way back after opening at a percentage-only BookOrbit place instead of this device's own. */
    private fun offerBookOrbitWayBack(local: Locator, opened: Locator, remoteTime: String?) {
        val positions = bookPositions?.takeIf { it.isUsable } ?: return
        _jumpBack.value = JumpBack(
            locator = local,
            position = positions.resolve(local)?.position,
            fromSync = true,
            remoteAt = remoteTime?.let {
                runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
            },
            confidence = ResumeConfidence.APPROXIMATE,
            resumePosition = positions.resolve(opened)?.position,
        ).also { approximateWayBack = it }
        jumpBackTimer?.cancel()
        jumpBackTimer = viewModelScope.launch {
            delay(JUMP_BACK_TIMEOUT_MS)
            _jumpBack.value = null
        }
    }

    private fun resumeAt(saved: Locator?, progression: Double?, positions: BookPositions, remote: Boolean = false) =
        readerResume(
            saved, progression, readingOrderPaths(), alternateLanguage, bookHandle?.paragraphs.orEmpty(),
            remote, positions::locatorAtOrBeforeProgression,
        )

    /** Navigates to the position that was offered, not a later database snapshot. */
    private suspend fun goToRemotePosition(preview: SyncPreview, fromSync: Boolean = true) {
        val positions = positionsFor(publication ?: return)
        val remoteLocator = preview.remoteLocatorJson
            ?.let { runCatching { Locator.fromJSON(JSONObject(it)) }.getOrNull() }
        val resume = resumeAt(remoteLocator, preview.remote, positions, remote = true) ?: return
        val target = resume.place
        onJump()
        _jumpBack.value = _jumpBack.value?.copy(
            fromSync = fromSync,
            excerpt = preview.excerpt.takeUnless { alternateLanguage },
            remoteAt = preview.remoteAt,
            confidence = if (ExactLocatorAnchor.isExact(target)) {
                preview.confidence
            } else {
                ResumeConfidence.APPROXIMATE
            },
            resumePosition = positions.resolve(target)?.position,
        )
        pendingPositionEvent = NavigatorPositionEvent.REMOTE_ADOPTION
        lastLocator = prepareLocator(target)
        updatePositionSaveBaseline(lastLocator)
        _progress.value = progressAt(target)
        _goTo.emit(PositionMove.Adopt(resume.paragraph ?: lastLocator ?: target))
    }

    private var publication: Publication? = null
    private var bookPositions: BookPositions? = null
    private var readingOrderPaths: List<String>? = null
    private var goToPageResolver: GoToPageResolver? = null
    private var speed = ReadingSpeedEstimator()
    private var jumpBackTimer: Job? = null
    private var catchUpChecking = false
    private var catchUpDeclined: Double? = null
    private var bookOrbitCatchUpChecking = false
    private var bookOrbitWatch: Job? = null

    /** A BookOrbit catch-up being applied; the reader's own writes wait for it. */
    private var bookOrbitCatchUpApplying: BookOrbitPullOffer? = null

    /**
     * A BookOrbit catch-up just turned down, until the next page write
     * carries it: that write and the refusal then land together, before
     * the write's own sync can mistake the server's place for a conflict.
     */
    private var bookOrbitDeclinedPending: BookOrbitPullOffer? = null

    /**
     * Bumped whenever the reader answers a BookOrbit offer, so a check
     * already in the air cannot bring back the offer just answered.
     */
    private var bookOrbitOfferAnswers = 0

    /**
     * A percentage-only BookOrbit place followed from the catch-up pill, until
     * reading on agrees it. A jump away from it instead keeps this device's
     * place, as dismissing the pill would have.
     */
    private var approximateCatchUp: BookOrbitPullOffer? = null
    private var readerActive = false
    private var pendingPositionEvent: NavigatorPositionEvent? = null

    private val ownTypography: StateFlow<BookTypography?> = typographyDao.observe(bookId)
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Whether this book has been set apart from the shared settings. */
    val typographyIsOwn: StateFlow<Boolean> = ownTypography
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * How this book reads, exactly as it is stored.
     *
     * The font here may name an import whose file is no longer on the
     * device. That is deliberate and it is what [prefs] resolves; this is
     * the value that gets written back, so that deleting a font is a
     * font going missing and never a setting being lost.
     */
    private val rawPrefs: StateFlow<ReaderPrefs> = prefsRepo.prefs
        .combine(ownTypography) { shared, own -> shared.withTypographyOf(own) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ReaderPrefs())

    /** How this book reads, with a missing imported font resolved away. */
    val prefs: StateFlow<ReaderPrefs> = rawPrefs
        .combine(userFonts.fonts) { stored, available ->
            val registry = available.mapTo(HashSet()) { it.id }
            stored.copy(font = stored.font.effective(registry))
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ReaderPrefs())

    /**
     * Whether this book holds the screen awake: the app-wide setting,
     * unless the book has been answered for on its own.
     */
    val keepScreenOn: StateFlow<Boolean> = appSettings.settings
        .map { it.keepScreenOn }
        .combine(bookScreenDao.observe(bookId)) { global, own -> own.keepsScreenOnWith(global) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val footerTap: StateFlow<ReaderAction> = appSettings.settings
        .map { it.footerTap }.stateIn(viewModelScope, SharingStarted.Eagerly, ReaderAction.DISABLED)

    /**
     * Whether this book is read by scrolling: the app-wide setting,
     * unless the book has been answered for on its own.
     */
    val scrollMode: StateFlow<Boolean> = appSettings.settings
        .map { it.scrollMode }
        .combine(readingModeDao.observe(bookId)) { global, own -> own.scrollsWith(global) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _scrolling = MutableStateFlow(false)

    /**
     * Whether the book on screen is actually being scrolled, which is a
     * different question from whether the reader asked for scrolling.
     * A fixed-layout book is paginated whatever the setting says, and a
     * book whose lines run down the page is scrolled whatever it says.
     * `chromeScrolls` is where that is worked out; the screen reports
     * the answer here, because vertical text is only known once the
     * navigator has read the publication.
     */
    fun onScrollingChanged(scrolling: Boolean) {
        _scrolling.value = scrolling
    }

    /** Which side of the page turns forward and how wide each side is, app-wide. */
    val tapLayout: StateFlow<TapLayout> = appSettings.settings
        .map { TapLayout(it.tapZones, it.tapSideWidth, it.corners) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, TapLayout())

    /** Whether a two-finger pinch on the page resizes the text, app-wide. */
    val pinchToResize: StateFlow<Boolean> = appSettings.settings
        .map { it.pinchToResize }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** The brightness swipe edge and the orientation lock, app-wide. */
    val screenHandling: StateFlow<ScreenHandling> = appSettings.settings
        .map { ScreenHandling(it.edgeBrightness, it.readerOrientation) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ScreenHandling())

    fun setEdgeBrightness(edge: EdgeBrightness) = viewModelScope.launch { appSettings.setEdgeBrightness(edge) }

    fun setReaderOrientation(orientation: ReaderOrientation) =
        viewModelScope.launch { appSettings.setReaderOrientation(orientation) }

    /**
     * The colours a passage may be marked in, app-wide.
     *
     * Read eagerly because a mark can be made before anything has
     * collected it — the bar is drawn from the reader's first selection
     * — and because [annotation] and [addNote] take their new-mark colours
     * from its value rather than from constants.
     */
    val highlightPalette: StateFlow<HighlightPalette> = appSettings.settings
        .map { it.highlightPalette }
        .stateIn(viewModelScope, SharingStarted.Eagerly, HighlightPalette())

    val selectionActionLayout = appSettings.settings.map { it.selectionActionLayout }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SelectionActionLayout.default)

    fun updateSelectionActionLayout(change: (SelectionActionLayout) -> SelectionActionLayout) =
        viewModelScope.launch { appSettings.updateSelectionActionLayout(change) }

    private val _place = MutableStateFlow<Locator?>(null)

    /**
     * The place that need not be re-saved: the last one the publisher
     * accepted, or one already on disk when the book opened or a
     * remote place was adopted. The pause publish's same-position gate
     * compares against it, so a writer that moves the displayed place
     * without saving must leave the baseline behind — that is what
     * makes an unsaved place retryable — while a writer that puts the
     * place on disk itself must advance it.
     */
    private var positionSaveBaseline: Locator? = null
    private var positionSaveGeneration = 0L

    // The place of a settling save still being written, so the same
    // place is not queued twice before the first one lands.
    private var settlementInFlight: Locator? = null

    /** Most recent displayed position, also used to survive recreation. */
    var lastLocator: Locator?
        get() = _place.value
        private set(value) {
            _place.value = value
        }

    /**
     * Advances only on persisted local reading movement — never on a
     * non-persisting reflow or lifecycle callback, which can replace
     * [lastLocator] with a structurally different locator for the same
     * page. Catch-up guards compare this instead of [lastLocator] so
     * such a callback cannot masquerade as the reader having moved.
     */
    private var readingGeneration = 0L

    // Before the init below opens the book: a book already open for read
    // aloud is handed over at once, while this object is still being built.
    private val epubOwnership = Any()
    private var ownedEpub: BookOrbitOpenedEpub? = null
    private var epubsReleased = false
    private var bookHandle: OpenBookHandle? = null

    private fun updatePositionSaveBaseline(locator: Locator?) {
        positionSaveGeneration++
        positionSaveBaseline = locator
        settlementInFlight = null
    }

    init {
        viewModelScope.launch {
            positionPublisher.failures.collect { failedBook ->
                if (failedBook == bookId) {
                    _bookSync.value = BookSync.Note(R.string.reader_position_not_saved)
                    // A later save may already have landed over the failed one; then its own result stands.
                    val generation = positionSaveGeneration
                    if (!positionPublisher.flush(bookId) && positionSaveGeneration == generation) {
                        updatePositionSaveBaseline(null)
                    }
                }
            }
        }
        viewModelScope.launch {
            allBooks
                .map { books ->
                    val current = books.firstOrNull { it.url == bookId } ?: return@map null
                    // The book being read is what it is even if it has
                    // been taken off the shelf elsewhere; its siblings
                    // are only the ones still on it.
                    seriesIdForExtras(current, books.filterNot { it.hidden })
                }
                .distinctUntilChanged()
                .collect { seriesId ->
                    _seriesExtras.value = try {
                        seriesExtras.extras(seriesId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
        }
        viewModelScope.launch {
            combine(continuation, continueAfterDownload) { offer, auto ->
                readyToOpen(offer, auto)
            }.collect { next ->
                _pendingOpen.value = next
            }
        }
        open()
    }

    internal val readingLanguage get() = bookHandle?.readingLanguage
    internal val googleCredit get() = bookHandle?.googleCredit == true
    internal val alternateLanguage: Boolean get() = bookHandle?.alternateLanguage == true

    private fun open() {
        viewModelScope.launch {
            if (!positionPublisher.flush(bookId)) {
                _bookSync.value = BookSync.Note(R.string.reader_open_position_not_saved)
            }
            // Make sure saved preferences are loaded before the navigator is
            // created, so the book opens directly with the user's settings.
            prefsRepo.prefs.first()
            // And before the first font snapshot is taken. A book already
            // set to an imported font would otherwise open in the default
            // and rebuild its navigator the moment the scan landed — a
            // reflow nobody asked for, on the page they were reading.
            userFonts.awaitReady()
            // A book still being read aloud is already open; reading it
            // again shares that publication rather than opening a second.
            var selection: String? = null
            var alternate = false
            var credited = false
            var paragraphs = emptyMap<String, Set<String>>()
            var localEdition = false
            var verifiedEditions: BookEditions? = null
            suspend fun editionsForOpen(): BookEditions? {
                verifiedEditions?.let { return it }
                val context = editionContext ?: return null
                val book = bookDao.getByUrl(bookId) ?: return null
                return BookEditions.forBook(context, book).also { verifiedEditions = it }
            }
            val opened = openBookHandles.open(bookId, keep = ::holdOpened, onCreated = {
                it.localEdition = localEdition
                it.alternateLanguage = alternate
                it.googleCredit = alternate && credited
                it.readingLanguage = selection.takeIf { alternate }
                it.paragraphs = paragraphs
            }) {
                val editions = editionsForOpen()
                if (editions?.source != null) {
                    EditionWorker.schedule(checkNotNull(editionContext), editions)
                }
                selection = editions?.chosen
                val (openUrl, local) = editions?.url(bookUrl) ?: (bookUrl to false)
                localEdition = local
                val retrieved = assetRetriever.retrieve(openUrl).getOrElse {
                    _state.value = UiState.Failure(it.message)
                    return@open null
                }
                val asset = try {
                    withContext(Dispatchers.IO) {
                        val tags = editions?.languages(retrieved).orEmpty()
                        editions?.select(retrieved, tags, selection)?.also {
                            paragraphs = editions.paragraphs
                            credited = editions.googleCredit
                        } ?: retrieved
                    }
                } catch (e: CancellationException) {
                    retrieved.close()
                    throw e
                } catch (_: Exception) {
                    editions?.choose(null)
                    retrieved
                }
                alternate = asset !== retrieved
                // Off the main thread: a book whose own table of contents is
                // too small has its chapter files read here, before it opens.
                val openJob = coroutineContext[Job]
                var openedPublication: Publication? = null
                val openResult = try {
                    withContext(Dispatchers.IO) {
                        publicationOpener.open(
                            asset,
                            allowUserInteraction = false,
                            onCreatePublication = {
                                // Imported fonts are served as publication resources:
                                // Readium's asset host only ever reads the APK, so a
                                // font in private storage has to arrive this way. Ours
                                // goes first because it is registry-strict — it can
                                // only answer for a digest it holds, so it cannot
                                // shadow anything the book carries, whereas the book
                                // could otherwise shadow a font.
                                container = CompositeContainer(
                                    UserFontsContainer { userFonts.fonts.value },
                                    ReaderContainer(container),
                                )
                                headingTableOfContents(openJob)
                            },
                        )
                            .also { openedPublication = it.getOrNull() }
                    }
                } catch (e: CancellationException) {
                    // A cancelled scope drops the publication instead of
                    // returning it, and no handle holds it yet: nothing else
                    // would close it, nor the asset it opened.
                    val publication = openedPublication
                    if (publication != null) publication.close() else asset.close()
                    throw e
                }
                val publication = openResult.getOrElse {
                    asset.close()
                    // Readium reports a cancelled read as a read error; the
                    // cancellation must win.
                    coroutineContext.ensureActive()
                    _state.value = UiState.Failure(it.message)
                    return@open null
                }
                if (publication.isRestricted) {
                    publication.close()
                    _state.value = UiState.Failure("", R.string.reader_open_drm_protected)
                    return@open null
                }
                if (publication.readingOrder.isEmpty()) {
                    publication.close()
                    _state.value = UiState.Failure("")
                    return@open null
                }
                publication
            } ?: return@launch
            val publication = opened.publication
            val openedBookOrbit = try {
                bookOrbitCfis?.openedIfConnected(bookId, bookUrl.toString(), downloads::fileFor, ::ownEpub)
            } catch (error: IOException) {
                Log.w("bookorbit-position", "The opened EPUB cannot be matched to its selected file", error)
                null
            } catch (error: BookOrbitEpubPackage.ParseException) {
                Log.w("bookorbit-position", "The selected EPUB package could not be parsed", error)
                null
            }
            val beforeSync = progressDao.get(bookId)
            // Ask the server where this book was left before deciding
            // where to open it. Bounded, and the answer is optional: a slow
            // or absent server delays the book by a moment at most, never
            // stops it opening.
            val syncFinished = withTimeoutOrNull(OPEN_SYNC_TIMEOUT_MS) {
                if (openAt == null && listening == null) refreshSpotifyOnOpen(bookId)
                runCatching { positionSync.request(SyncScope.Book(bookId)) }
            } != null
            val afterSync = progressDao.get(bookId)
            val pulledAutomatically = afterSync?.takeIf { after ->
                val exactMoved = ExactLocatorAnchor.agreement(
                    beforeSync?.locatorJson,
                    after.locatorJson,
                ) == false
                val progressionMoved = beforeSync?.totalProgression?.let {
                    kotlin.math.abs(it - (after.totalProgression ?: it)) >= EPSILON
                } != false
                after.localRevision > (beforeSync?.localRevision ?: 0L) &&
                    after.totalProgression != null &&
                    (progressionMoved || exactMoved)
            }?.let { after ->
                val exact = after.locatorJson.takeIf(ExactLocatorAnchor::isExactJson)
                SyncPreview(
                    local = beforeSync?.totalProgression,
                    remote = after.totalProgression,
                    remoteAt = after.remoteUpdatedAt,
                    excerpt = ExactLocatorAnchor.excerpt(exact),
                    confidence = if (exact != null) {
                        ResumeConfidence.EXACT
                    } else {
                        ResumeConfidence.APPROXIMATE
                    },
                )
            }

            // Sync preserves a disagreement rather than guessing across
            // devices in the background. Settle it now, while the book is
            // still a loading screen, so it opens at the further position
            // instead of being yanked there after arriving.
            //
            // A sync that finished is waited for; one this already gave
            // up on above is not waited for a second time, or the bound
            // over it would mean nothing.
            settlePreservedConflict(publication, abandonedRun = !syncFinished)

            val stored = progressDao.get(bookId)
            speed = ReadingSpeedEstimator(
                learned = readingPace.pace(),
                bookPace = stored?.readingPace
                    ?: ReadingPace.Unknown,
            )
            val positions = positionsFor(publication)
            repairBookmarkPages(positions)
            this@ReaderViewModel.publication = publication
            if (pulledAutomatically != null) {
                val localLocator = beforeSync?.locatorJson
                    ?.let { runCatching { Locator.fromJSON(JSONObject(it)) }.getOrNull() }
                offerWayBack(
                    exactLocal = localLocator,
                    progression = beforeSync?.totalProgression ?: 0.0,
                    preview = pulledAutomatically,
                )
            }
            // Unmarked Readium text may describe the following synthetic
            // position, so it is not treated as exact. What is left of
            // such a locator is still the chapter and the place in it,
            // which is tried before the whole-book progression: that
            // last rung can land in a different chapter altogether when
            // the fraction was written down by the other client.
            suspend fun localTargetFor(progress: ReadingProgress?): Locator? {
                val saved = progress?.locatorJson
                    ?.let { runCatching { Locator.fromJSON(JSONObject(it)) }.getOrNull() }
                val anchored = if (alternateLanguage && saved != null) {
                    editionsForOpen()?.originalAnchor(saved)
                } else null
                val resume = resumeAt(anchored ?: saved, progress?.totalProgression, positions) ?: return null
                return resume.paragraph ?: prepareLocator(resume.place)
            }
            val localTarget = localTargetFor(stored)
            val safeFallback = localTarget ?: positions.locatorAtOrBeforeProgression(0.0)
            val freshBook = BookOrbitIncomingAnchor.mayOfferOnOpen(
                stored?.locatorJson, stored?.totalProgression,
            )
            var pullOffer: BookOrbitPullOffer? = null
            var choicePreview: BookOrbitConflictPreview? = null
            var approximate: BookOrbitApproximateOffer? = null
            var remoteHadSavedPlace = false
            val incoming = if (
                safeFallback != null && openedBookOrbit != null &&
                bookOrbitProgress != null && bookOrbitCfis != null
            ) {
                try {
                    withTimeoutOrNull(OPEN_SYNC_TIMEOUT_MS) {
                        withContext(Dispatchers.IO) {
                            val context = openedBookOrbit.context
                            bookOrbitAgreement?.readBackIfPending(context)
                            val remote = bookOrbitProgress.read(context)
                            remoteHadSavedPlace = remote.isSaved
                            val eligible = !freshBook && stored != null &&
                                bookOrbitAgreement?.canOfferPull(context, remote) == true
                            if (!freshBook) bookOrbitAgreement?.observe(context, remote)
                            if (!freshBook && !eligible) {
                                choicePreview = bookOrbitAgreement?.previewConflict(context)
                                    ?.takeIf { it.remote == remote }
                                if (choicePreview == null) {
                                    approximate = bookOrbitAgreement?.approximateOffer(context, remote)
                                    return@withContext null
                                }
                            }
                            val raw = remote.cfi?.takeIf { remote.isSaved } ?: run {
                                if (freshBook) {
                                    approximate = bookOrbitAgreement?.approximateOffer(context, remote)
                                }
                                return@withContext null
                            }
                            val (proposed, target) = locateBookOrbitPlace(openedBookOrbit, publication, raw)
                                ?: return@withContext null
                            if ((eligible || choicePreview != null) && stored != null) {
                                pullOffer = BookOrbitPullOffer(
                                    context, remote, stored.positionRevision, stored.locatorJson,
                                    proposed.toJSON().toString(),
                                    target.href,
                                )
                            } else if (freshBook) {
                                // Nothing of this device's own to weigh it
                                // against: the first move agrees the opened
                                // place and is pushed over it.
                                bookOrbitAgreement?.observe(context, remote)
                                pullOffer = BookOrbitPullOffer(
                                    context, remote, stored?.positionRevision ?: 0L,
                                    stored?.locatorJson.orEmpty(), proposed.toJSON().toString(),
                                    target.href, fresh = true,
                                )
                            }
                            proposed
                        }
                    }
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (error: IOException) {
                    Log.w("bookorbit-position", "Could not restore the selected file's progress", error)
                    null
                } catch (error: BookOrbitEpubPackage.ParseException) {
                    Log.w("bookorbit-position", "Could not verify the original EPUB document", error)
                    null
                } catch (error: com.chmouel.liseur.data.bookorbit.BookOrbitCfi.ParseException) {
                    Log.w("bookorbit-position", "Could not resolve the saved BookOrbit CFI", error)
                    null
                }
            } else null
            // Incoming progress is an opening proposal, not a local write.
            // A timed-out request must never move an already visible book.
            progressDao.openBooks.enter(bookId)
            readingDeclared = true
            val sample = library.isSample(bookId)
            bookHandle?.isSample = sample
            usageReporting?.capture(com.chmouel.liseur.insights.UsageEvent.BOOK_OPENED,
                mapOf("sample" to if (sample) "enabled" else "disabled",
                    "embedded_narration" to if (publication?.readingOrder?.any { link ->
                        link.alternates.any { it.mediaType.toString().substringBefore(';').trim().equals("application/smil+xml", true) }
                    } == true) "enabled" else "disabled"))
            if (sample) usageReporting?.capture(com.chmouel.liseur.insights.UsageEvent.SAMPLE_OPENED)
            if (localEdition || alternate) usageReporting?.capture(com.chmouel.liseur.insights.UsageEvent.TRANSLATED_BOOK_OPENED)
            val latestStored = progressDao.get(bookId)
            val stillCurrent = latestStored == stored
            // A percentage-only BookOrbit place has no passage to verify, so
            // it is opened like any whole-book fraction and agreed only once
            // the reader moves on from it.
            val approximateTarget = approximate
                ?.takeIf { stillCurrent && incoming == null && choicePreview == null }
                ?.let { positions.locatorAtOrBeforeProgression(it.progression) }
                ?.let(::prepareLocator)
            approximateOpening = approximate?.takeIf { approximateTarget != null }
            approximateOpeningSettlementPending = false
            val storedTarget = if (stillCurrent) localTarget else localTargetFor(latestStored)
            // A passage asked for is a look, like a profile's source:
            // the saved place is where Return goes and stays saved.
            //
            // The passage itself is kept whole rather than resumed to:
            // a quote's locator carries the words it was found by and
            // no app-owned anchor, and the resuming ladder would strip
            // them for the chapter's own progression — the top of a
            // chapter being a different page from the quoted line in a
            // long one. The ladder is still what answers when the book
            // no longer has that resource at all.
            // A quote asked for is why the book was opened, so it is
            // where the book opens: a position arriving from another
            // device is a proposal about where to carry on reading, and
            // this is not that. The peek below keeps the reader's own
            // place as the way back, and the settlement machinery is
            // left out of it so the quoted place is never taken for
            // something a server said.
            val requestedLookTarget = openAt
                ?.takeIf { stillCurrent && choicePreview == null }
                ?.let { json -> runCatching { Locator.fromJSON(JSONObject(json)) }.getOrNull() }
                ?.highlightDestination(highlightTranslation(readingLanguage, null))
                ?.let { asked ->
                    val chapters = readingOrderPaths()
                    ResourceAnchor.passageIn(asked, chapters)
                        ?: ResourceAnchor.resumeTarget(
                            saved = asked,
                            totalProgression = null,
                            readingOrder = chapters,
                            byProgression = positions::locatorAtOrBeforeProgression,
                        )
                }?.let(::prepareLocator)
            // Where Return goes. A book marked read before it was ever
            // opened has no saved place at all, and the passage is
            // still a passage: the beginning is the honest origin then
            // rather than refusing to open the quote.
            val lookOrigin = storedTarget ?: safeFallback
            // A quote without a returnable origin must not open as an
            // untracked peek. Repeated spine resources have no dependable
            // occurrence identity here, so use the ordinary opening ladder.
            val lookTarget = requestedLookTarget?.takeIf {
                lookOrigin != null && showsSameOccurrence(lookOrigin, lookOrigin)
            }
            // A peek is not a visit. An approximate place prepared for the
            // opening was prepared to be settled by the reading that
            // started from it, and nobody read from it: left standing,
            // the first page turn after the quote would agree a place the
            // reader never saw.
            if (lookTarget != null) approximateOpening = null
            val unverifiedRemoteOpening = freshBook && stillCurrent && remoteHadSavedPlace &&
                lookTarget == null && incoming == null && approximateTarget == null
            val unverifiedStart = safeFallback?.takeIf { unverifiedRemoteOpening }?.let(::prepareLocator)
            val incomingTarget = incoming?.takeIf { stillCurrent }?.let(::prepareLocator)
            val initialLocator = (lookTarget
                ?: incomingTarget
                ?: approximateTarget
                ?: storedTarget
                ?: unverifiedStart)?.let { if (alternateLanguage) ExactLocatorAnchor.coarse(it) else it }
            if (lookTarget != null && lookOrigin != null && showsSameOccurrence(lookOrigin, lookOrigin)) {
                _peek.value = SourcePeek(lookOrigin)
            }
            val openingPull = pullOffer?.takeIf {
                lookTarget == null && choicePreview == null && stillCurrent && incoming != null &&
                    initialLocator != null
            }?.copy(locatorJson = checkNotNull(initialLocator).toJSON().toString())
            val openingChoice = choicePreview?.takeIf { stillCurrent }?.let { preview ->
                val checkedOffer = pullOffer?.takeIf { lookTarget == null && incoming != null && initialLocator != null }
                    ?.copy(locatorJson = checkNotNull(initialLocator).toJSON().toString())
                if (checkedOffer != null || preview.retryRequired && preview.canKeepLocal) preview to checkedOffer else null
            }
            bookOrbitOpening.propose(openingPull, openingChoice)
            verifiedOpeningSettlementPending = false
            bookOrbitChoiceLocalAt = latestStored?.updatedAt
            val replaced = approximateOpening?.takeIf { it.replacesLocalPlace }
            if (replaced != null && localTarget != null && approximateTarget != null) {
                offerBookOrbitWayBack(localTarget, approximateTarget, replaced.remote.displayTime)
            }
            lastLocator = initialLocator
            // A BookOrbit place opened on is only proposed, not written,
            // so going to it on purpose must still save it. If a fresh
            // book's server place could not be verified, keep the start
            // of the book as the baseline so opening alone does not save 0%.
            updatePositionSaveBaseline(unverifiedStart ?: storedTarget)
            val primaryAuthors = primaryEpubAuthors(publication)
            if (primaryAuthors != null) library.refreshAuthor(bookId, primaryAuthors, publication)
            library.markOpened(bookId)
            val pull = latestStored?.let(pendingRemotePull)
            val syncedOpening = syncedOpeningTarget(
                lookTarget, incomingTarget, approximateTarget, storedTarget?.takeIf { pull != null },
            )
            openingAudioPull = pull?.takeIf { syncedOpening != null && approximateTarget == null }
            _state.value = UiState.Ready(
                publication = publication,
                displayAuthors = primaryAuthors ?: publication.metadata.authors.map { it.name },
                navigatorFactory = EpubNavigatorFactory(publication),
                initialLocator = initialLocator,
                syncedOpening = syncedOpening,
                openedBookOrbit = openedBookOrbit,
                bookOrbitFallback = safeFallback.takeIf { lookTarget == null && incoming != null && stillCurrent },
                bookOrbitChoicePending = bookOrbitOpening.choice?.second != null,
            )
            if (openingChoice != null && openingChoice.second == null) {
                _bookSync.value = bookOrbitChoice(openingChoice.first, offer = null)
            }
            openedBookOrbit?.let(::watchBookOrbitServer)
            openedBookOrbit?.let(::syncBookOrbitAnnotations)
            if (lookTarget != null) sessions.suspendForPeek()
            lastLocator?.let { _progress.value = progressAt(it) }
            (lastLocator ?: publication.readingOrder.firstOrNull()?.let { publication.locatorFromLink(it) })
                ?.let { placeShown(it, false) }
            viewModelScope.launch {
                focusReadingController.state
                    .map { state -> state?.locator?.let(positions::resolve)?.progression }
                    .distinctUntilChanged()
                    .filterNotNull()
                    .collect(sessions::onPageTurned)
            }
            viewModelScope.launch {
                // Listening is neither reading time nor reading pace, even
                // with the reader in front: the page turn that ends it must
                // not measure the distance listened from the page before.
                readAloud.session.suspendsReading(bookId)
                    .collectIndexed { index, suspended ->
                        if (suspended) {
                            endPeek()
                            speed.forgetLastPosition()
                            sessions.suspendForListening()
                        } else {
                            sessions.resumeAfterListening()
                        }
                        // A reader opening straight into Listen only must not start
                        // a reading session before the first playback state arrives.
                        if (index == 0) sessions.onReaderReady()
                    }
            }
        }
    }

    /**
     * Reads the book aloud from the sentence [selection] starts in.
     *
     * Listening from here settles a BookOrbit opening the way a jump
     * here would: an approximate opening and a catch-up offer are
     * declined, and a verified opening is accepted, by the first place
     * the session saves.
     */
    fun startReadAloud(selection: Locator, reader: Intent, translation: SpeechTranslation? = null) {
        focusReadingController.stop()
        val handle = prepareListeningStart(translation) ?: return
        readAloud.start(handle, selection, reader, translation)
    }

    fun startRecording(start: com.chmouel.liseur.audiobook.AudioStart, reader: Intent) {
        focusReadingController.stop()
        val handle = prepareListeningStart(null) ?: return
        readAloud.startRecording(handle, reader, start)
    }

    fun startFocusReading(selection: Locator) {
        val pub = publication ?: return
        readAloud.stop()
        viewModelScope.launch {
            focusReadingController.start(pub, selection)
        }
    }

    fun stopFocusReading(): Locator? = focusReadingController.stop()

    fun stepFocusReading(forward: Boolean) {
        focusReadingController.step(forward)
    }

    fun playFocusReading() = focusReadingController.play()

    fun pauseFocusReading() = focusReadingController.pause()

    fun pauseFocusReadingForBackground() = focusReadingController.pauseForBackground()

    fun setFocusReadingAutoAdvance(enabled: Boolean) = focusReadingController.setAutoAdvance(enabled)

    fun stepFocusReadingWpm(delta: Int) = focusReadingController.stepWpm(delta)

    private fun prepareListeningStart(translation: SpeechTranslation?): OpenBookHandle? {
        val handle = bookHandle
        if (handle == null || bookOrbitOpening.choice != null || bookOrbitCatchUpApplying != null) {
            // The hold on the translation was handed over with the start.
            translation?.translations?.release()
            return null
        }
        approximateOpening = null
        approximateCatchUp?.let { bookOrbitDeclinedPending = it }
        approximateCatchUp = null
        // A restart before the last session saved anything still owes its decline.
        val declined = _catchUp.value?.bookOrbit ?: bookOrbitDeclinedPending ?: handle.listeningSettles?.declined
        bookOrbitDeclinedPending = null
        _catchUp.value = null
        handle.listeningSettles = ListeningSettlement(bookOrbitOpening.verifiedPull, declined)
        return handle
    }

    private var pausedRestoreTried = false

    private var resumeListening = listening == ListeningRequest.Resume

    private val readAloudBlocked: Boolean
        get() = bookOrbitOpening.choice != null || bookOrbitCatchUpApplying != null

    /**
     * Carries on the book's paused listening once the page has landed, as
     * the shelf's Continue listening asks: the session still paused in this
     * book plays on, and otherwise the pause kept for it comes back to
     * play. Opening the book any other way leaves the pause paused.
     */
    suspend fun continueListening(reader: Intent) {
        continueListeningWhenUnblocked(
            blocked = readAloudBlocked,
            resumeRequested = resumeListening,
            consumeResume = { resumeListening = false },
            resumeIfPaused = { readAloud.resumeIfPaused(bookId) },
            restorePaused = { resume -> restorePausedReadAloud(reader, resumeAfterRestore = resume) },
        )
    }

    /**
     * Puts back the read-aloud session this book was paused in when the
     * app closed, paused on the sentence last heard, provided the book's
     * saved place is still the one that pause left, and plays it on when
     * the listener asked to carry on listening. Tried once per opening,
     * after the page has landed.
     */
    suspend fun restorePausedReadAloud(reader: Intent, resumeAfterRestore: Boolean = false) {
        if (pausedRestoreTried || readAloudBlocked) return
        val paused = pausedListening ?: return
        val handle = bookHandle ?: return
        val publication = publication ?: return
        if (readAloud.session.value != null) {
            pausedRestoreTried = true
            return
        }
        val record = paused.toRestore(bookId)
        if (record == null) {
            pausedRestoreTried = true
            return
        }
        val heard = runCatching { Locator.fromJSON(JSONObject(record.heardJson)) }.getOrNull()
        if (heard == null || publication.readingOrder.indexOfFirstWithHref(heard.href) == null) {
            pausedRestoreTried = true
            paused.forget(bookId)
            return
        }
        if (readAloud.session.value != null) {
            pausedRestoreTried = true
            return
        }
        if (readAloudBlocked) return
        pausedRestoreTried = true
        readAloud.restorePaused(handle, record, heard, reader, resumeAfterRestore)
    }

    /** The reader saved [locator] as the page showing the sentence heard. */
    fun listenedPlaceCaptured(locator: Locator) {
        pausedListening?.captured(bookId, prepareLocator(locator).toJSON().toString())
    }

    /**
     * The place listening saved last, while it is not yet an exact
     * anchor and has no BookOrbit CFI: both are only measured from the
     * page on screen, so the reader shows that place and saves it again
     * once listening has let go.
     */
    fun listenedPlaceAwaitingCapture(): Locator? = bookHandle
        ?.takeIf { it.awaitingPageCapture && !it.listeningOwnsPlace }
        ?.lastHeard

    /** Adds the layout-independent whole-book progression to a captured locator. */
    fun prepareLocator(locator: Locator): Locator = bookHandle?.prepareLocator(locator) ?: locator

    /**
     * Where a BookOrbit CFI points in this book, checked against the
     * original EPUB, as a Readium locator carrying the passage's text.
     */
    private suspend fun locateBookOrbitPlace(
        opened: BookOrbitOpenedEpub,
        publication: Publication,
        raw: String,
    ): Pair<Locator, BookOrbitIncomingAnchor.Target>? {
        val cfis = bookOrbitCfis ?: return null
        val context = opened.context
        cfis.retain(context, raw)
        val resource = com.chmouel.liseur.data.bookorbit.BookOrbitCfiResource.locate(
            com.chmouel.liseur.data.bookorbit.BookOrbitCfi.parse(raw), opened.publication,
        ) ?: return null
        val resourcePath = ResourceAddress.canonicalPath(resource.href) ?: return null
        val link = publication.readingOrder.singleOrNull {
            ResourceAddress.canonicalPath(it.url().toString()) == resourcePath
        } ?: return null
        val document = cfis.originalDocument(opened, resource.href, downloads::fileFor) ?: return null
        val target = BookOrbitIncomingAnchor.resolve(raw, opened.publication, document) ?: return null
        val base = publication.locatorFromLink(link) ?: return null
        val proposed = BookOrbitIncomingAnchor.mark(base, target)
        cfis.check(context)
        return proposed?.let { it to target }
    }

    fun onLocatorChanged(
        locator: Locator,
        event: NavigatorPositionEvent = NavigatorPositionEvent.READER_MOVEMENT,
        bookOrbitCfi: BookOrbitLocalCandidate? = null,
    ) {
        val effectiveEvent = if (event == NavigatorPositionEvent.READER_MOVEMENT) {
            pendingPositionEvent ?: event
        } else {
            event
        }
        pendingPositionEvent = null
        // Fragment pause/resume and a viewport reflow can publish a new
        // current locator without any reader action. Treating that as a
        // page turn makes this device dirty just as another device's
        // position arrives, manufacturing a sync conflict.
        if (!readerActive && effectiveEvent == NavigatorPositionEvent.READER_MOVEMENT) return
        // Verification already restored the original word, which can be mid-page.
        if (effectiveEvent == NavigatorPositionEvent.PEEK_RETURN && _peek.value == null) return
        val prepared = prepareLocator(locator)
        _peek.value?.let { peek ->
            val moved = lastLocator?.sameReadingPositionAs(prepared) != true
            if (peek.endedBy(effectiveEvent, moved)) {
                endPeek()
            } else {
                // A source on screen is shown, never saved: the saved
                // place stays where the reader asked.
                lastLocator = prepared
                _progress.value = progressAt(prepared)
                placeShown(prepared, false)
                return
            }
        }
        // After listening, the saved place is the sentence heard rather
        // than the page last reported, so the page is not yet saved.
        val sameAsSettlementInFlight = settlementInFlight?.sameReadingPositionAs(prepared) == true
        // The place a settlement is already saving keeps that choice, so its retry does not flip it.
        val settlesApproximate = !keepsApproximateOpening(effectiveEvent) && !sameAsSettlementInFlight
        val decliningApproximate = approximateOpening.takeIf { settlesApproximate }
        val acceptingApproximate = approximateOpening.takeIf { acceptsApproximateOpening(effectiveEvent) }
        val samePosition = shouldSkipPositionSave(
            sameAsBaseline = positionSaveBaseline?.sameReadingPositionAs(prepared) == true,
            awaitingPageCapture = bookHandle?.let { it.awaitingPageCapture && !it.listeningOwnsPlace } == true,
            settlementPending = verifiedOpeningSettlementPending || approximateDeclinedPending != null ||
                decliningApproximate != null || approximateOpeningSettlementPending ||
                acceptingApproximate != null,
            sameAsSettlementInFlight = sameAsSettlementInFlight,
        )
        lastLocator = prepared
        placeShown(prepared, effectiveEvent == NavigatorPositionEvent.READER_MOVEMENT)
        val stable = bookPositions?.resolve(prepared)
        _progress.value = progressAt(prepared, stable)
        // Readium recalculates totalProgression for a different viewport,
        // even when its stable resource position has not moved. Keep the
        // display current, but do not turn that layout detail into reading.
        // Checked before the same-page return: a jump that lands on the page
        // already shown still turns the opening down.
        if (settlesApproximate) {
            decliningApproximate?.let { approximateDeclinedPending = it }
            approximateOpening = null
            approximateCatchUp?.let { bookOrbitDeclinedPending = it }
            approximateCatchUp = null
        }
        if (samePosition || !effectiveEvent.persists || bookOrbitOpening.choice != null ||
            bookOrbitCatchUpApplying != null
        ) return
        bookHandle?.let { handle ->
            // Read-aloud saves the place while it plays. The reader may
            // browse meanwhile without stopping the voice, so moves of
            // the reader's own are not saved until the voice pauses.
            if (handle.listeningOwnsPlace) return
            handle.awaitingPageCapture = false
        }
        readingGeneration++
        // Reading on past a BookOrbit offer keeps this device's place.
        val declinedBookOrbit = _catchUp.value?.bookOrbit ?: bookOrbitDeclinedPending
        val declinedApproximate = approximateDeclinedPending
        // Paired with an approximate decline, it waits for the same save, so a retry still sends both.
        bookOrbitDeclinedPending = declinedBookOrbit.takeIf { declinedApproximate != null }
        _catchUp.value = null
        val totalProgression = stable?.progression ?: return
        if (effectiveEvent.teachesPace) {
            val sample = speed.record(
                position = stable.coordinate,
                atMillis = SystemClock.elapsedRealtime(),
            )
            // A page that was really read teaches this reader's pace to
            // every book, not just this one.
            if (sample != null) viewModelScope.launch { readingPace.record(sample) }
        } else {
            speed.forgetLastPosition()
        }
        // Capture the page's moment before suspendable position writes,
        // so database latency cannot become reading time.
        if (effectiveEvent.recordsReadingTime) sessions.onPageTurned(totalProgression)
        val locatorJson = prepared.toJSON().toString()
        val settlingVerifiedOpening = verifiedOpeningSettlementPending
        if (acceptingApproximate != null) approximateOpeningSettlementPending = true
        val settlingApproximateOpening = approximateOpeningSettlementPending
        val settlingApproximateOffer = approximateOpening
        val accepted = positionPublisher.publish(
            PositionUpdate(
                bookUrl = bookId,
                locatorJson = locatorJson,
                progression = totalProgression,
                coverage = bookHandle?.listeningCoverage?.takeIf { effectiveEvent == NavigatorPositionEvent.LISTENING_CAPTURE },
                readingSecondsPerPosition = speed.secondsPerPosition,
                readingPaceSamples = speed.pace.samples,
                readingPaceElapsedMs = speed.pace.elapsedMs,
                readingPaceEvidence = speed.pace.evidence,
                updatedAt = System.currentTimeMillis(),
                bookOrbitCfi = bookOrbitCfi?.takeIf {
                    it.context.bookUrl == bookId &&
                        it.href == prepared.href.toString() &&
                        it.locatorJson == locatorJson
                },
                // Every page turn carries the opening until one agrees it, so
                // a write that fails leaves it to the next; the agreement row
                // refuses it once agreed or once a sync has moved on.
                bookOrbitApproximate = approximateOpening,
                // Reading on from a verified server place accepts it; like
                // the approximate opening, every move carries it until one
                // agrees it, and the agreement refuses it afterwards.
                bookOrbitPull = bookOrbitOpening.verifiedPull,
                bookOrbitApproximateDeclined = declinedApproximate,
                bookOrbitDeclined = declinedBookOrbit,
                resumesReading = true,
            ),
        )
        val settling = settlingVerifiedOpening || settlingApproximateOpening || declinedApproximate != null
        if (accepted) {
            positionSaveGeneration++
            settlementInFlight = prepared.takeIf { settling }
        }
        val saveGeneration = positionSaveGeneration
        if (accepted && settling) {
            viewModelScope.launch {
                val saved = positionPublisher.flush(bookId)
                if (settlementInFlight === prepared) settlementInFlight = null
                if (saved && shouldApplyPositionSaveResult(saveGeneration, positionSaveGeneration)) {
                    if (settlingVerifiedOpening) verifiedOpeningSettlementPending = false
                    if (settlingApproximateOpening) {
                        approximateOpeningSettlementPending = false
                        if (approximateOpening === settlingApproximateOffer) approximateOpening = null
                    }
                    if (approximateDeclinedPending === declinedApproximate) {
                        approximateDeclinedPending = null
                        if (bookOrbitDeclinedPending === declinedBookOrbit) bookOrbitDeclinedPending = null
                    }
                    positionSaveBaseline = prepared
                }
            }
        } else if (accepted) {
            positionSaveBaseline = prepared
        }
        if (effectiveEvent == NavigatorPositionEvent.READER_MOVEMENT) approximateCatchUp = null
        // Reading on accepts the opening, so the way back to the old place
        // is withdrawn: taking it would push over the place just accepted.
        if (approximateWayBack != null) {
            if (_jumpBack.value === approximateWayBack) dismissJumpBack()
            approximateWayBack = null
        }
        if (!accepted) {
            _bookSync.value = BookSync.Note(R.string.reader_position_not_saved)
        }
    }

    /**
     * Called once the reader has been paused and its last place written.
     *
     * Queues the background push behind that write. The foreground push
     * has usually gone already on the page turn itself; this is the
     * backstop for a push still in the air when the process is killed.
     * It is asked at pause rather than at stop because a process killed
     * while paused never reaches stop, and because pause is when the
     * settled place is known: with the reader inactive no further page
     * is written.
     */
    fun onReaderLeft() {
        if (!positionPublisher.closeBook(bookId)) {
            _bookSync.value = BookSync.Note(R.string.reader_position_not_saved)
        }
    }

    /** Whether two locators name the same stable place within a resource. */
    private fun Locator.sameReadingPositionAs(other: Locator): Boolean =
        samePlaceAs(this, other)

    /**
     * Whether two locators name the same page of this book.
     *
     * [samePage] settles it from the locators themselves. The one thing
     * they cannot show is a reading order that lists the same file
     * twice: both copies carry that file's href and produce the same
     * text anchor, so a page in the first would read as the same page
     * as its twin in the second. Only the positions tell the copies
     * apart, exactly as they do for `BookPositions.resolve`, and they
     * are asked first.
     *
     * A scrolled place has no position to ask, since `scrolledPlace`
     * drops the navigator's as belonging to wherever it last stopped.
     * In a book with such a pair the question then has no answer, and
     * no answer counts as different: an unlit ribbon is a bookmark not
     * offered, while a wrong yes takes the reader's mark off the other
     * copy. A book that names each file once, which is nearly every
     * book, is never asked.
     */
    private fun samePlaceAs(place: Locator, here: Locator): Boolean =
        !differentCopies(place, here) && samePage(place, here)

    private fun differentCopies(place: Locator, here: Locator): Boolean {
        val positions = bookPositions ?: return false
        if (!positions.repeatsResourceOf(here)) return false
        val there = positions.occurrenceOf(place) ?: return true
        val screen = positions.occurrenceOf(here) ?: return true
        return there != screen
    }

    /**
     * Called when the reader stops being looked at.
     *
     * The gap over a pause is not reading time. Nothing about a book
     * left open on a table distinguishes it from a very slow page, so
     * the clock is stopped here rather than guessed at afterwards.
     */
    fun onReaderPaused() {
        focusReadingController.reportForeground(false)
        readerActive = false
        speed.forgetLastPosition()
        sessions.onPaused()
    }

    /**
     * Called when the reader comes back to the front.
     *
     * The counterpart to [onReaderPaused]. The recorder also waits for
     * [UiState.Ready], so loading and position-disagreement screens are
     * never counted merely because the activity is visible.
     */
    fun onReaderResumed() {
        focusReadingController.reportForeground(true)
        readerActive = true
        sessions.onResumed()
        maybeOfferCatchUp()
        maybeOfferBookOrbitCatchUp()
    }

    /**
     * Quietly asks, on coming back to the front, whether another device
     * has read further, and offers its page rather than jumping there.
     *
     * An offer, not a report: every failure is silence, and declining
     * one place is remembered so the same pill does not chase the
     * reader around. Accepting takes the further side outright — the
     * question the manual button asks belongs to a reader who went
     * looking for it, not to a pill that appeared on its own.
     */
    private fun maybeOfferCatchUp() {
        if (catchUpChecking || publication == null) return
        catchUpChecking = true
        _catchUp.value = null
        val offeredGeneration = readingGeneration
        viewModelScope.launch {
            try {
                if (!positionPublisher.flush(bookId)) return@launch
                val outcome = positionSync.preview(bookId, forceLookup = false)
                if (!readerActive || readingGeneration != offeredGeneration) return@launch
                val preview = (outcome as? PreviewOutcome.Ready)?.preview ?: return@launch
                val there = preview.remote ?: return@launch
                val here = preview.local
                    ?: lastLocator?.locations?.totalProgression
                    ?: 0.0
                if (preview.agrees || there <= here) return@launch
                // An answer nobody wrote down cannot be adopted, so
                // offering it would put up a pill that does nothing.
                if (!preview.resolvable) return@launch
                // Declining an offer declines that place; only reading
                // done elsewhere since brings the pill back.
                if (catchUpDeclined?.let { kotlin.math.abs(it - there) < EPSILON } == true) {
                    return@launch
                }
                val positions = bookPositions?.takeIf { it.isUsable }
                _catchUp.value = CatchUp(
                    progression = there,
                    position = positions?.positionAtProgression(there.toFloat()),
                    excerpt = preview.excerpt.takeUnless { alternateLanguage },
                    remoteAt = preview.remoteAt,
                    confidence = if (alternateLanguage) ResumeConfidence.APPROXIMATE else preview.confidence,
                    preview = preview,
                )
            } finally {
                catchUpChecking = false
            }
        }
    }

    /** Takes the offer: the further position wins, and the page turns. */
    fun acceptCatchUp(offered: CatchUp? = _catchUp.value) {
        val offer = offered ?: return
        _catchUp.value = null
        offer.bookOrbit?.let {
            val approximate = offer.bookOrbitApproximate
            if (approximate != null) followApproximateBookOrbitPlace(it, approximate) else acceptBookOrbitCatchUp(it)
            return
        }
        val acceptedGeneration = readingGeneration
        viewModelScope.launch {
            if (!positionPublisher.flush(bookId) || readingGeneration != acceptedGeneration) return@launch
            val outcome = offer.resolve(bookId, positionSync)
            // Anything but a clean adoption leaves the book where it is;
            // the offer will simply be made again if it still stands.
            if (outcome != ResolveOutcome.Done || readingGeneration != acceptedGeneration) return@launch
            goToRemotePosition(offer.preview ?: return@launch)
        }
    }

    /** Declines the offer, until the other device reads further still. */
    fun dismissCatchUp() {
        val offer = _catchUp.value
        _catchUp.value = null
        offer?.bookOrbit?.let {
            bookOrbitOfferAnswers++
            bookOrbitDeclinedPending = it
            declineBookOrbitCatchUp(it)
            return
        }
        catchUpDeclined = offer?.progression
    }

    /**
     * Two-way BookOrbit sync for highlights, passage notes, and bookmarks when
     * a bound EPUB opens. Pending local operations are settled/flushed first,
     * then remote changes are reconciled into the book.
     */
    private fun syncBookOrbitAnnotations(opened: BookOrbitOpenedEpub) {
        val sync = bookOrbitAnnotationSync ?: return
        val cfis = bookOrbitCfis ?: return
        val publication = publication ?: return
        viewModelScope.launch {
            val documents = HashMap<String, org.w3c.dom.Document?>()
            suspend fun documentFor(href: String): org.w3c.dom.Document? {
                if (!documents.containsKey(href)) {
                    documents[href] = withContext(Dispatchers.IO) {
                        cfis.originalDocument(opened, href, downloads::fileFor)
                    }
                }
                return documents[href]
            }
            try {
                sync.syncAnnotations(opened.context) { row ->
                    val cfi = row.cfi ?: return@syncAnnotations null
                    val href = BookOrbitAnnotationImport.hrefOf(opened.publication, cfi)
                        ?: return@syncAnnotations null
                    val document = documentFor(href) ?: return@syncAnnotations null
                    // Reading the chapter's text for the quote context is not work for the main thread.
                    val placed = withContext(Dispatchers.IO) {
                        BookOrbitAnnotationImport.place(opened.publication, row, document)
                    } ?: return@syncAnnotations null
                    val link = publication.readingOrder.firstOrNull {
                        ResourceAddress.canonicalPath(it.href.toString()) == ResourceAddress.canonicalPath(placed.href)
                    } ?: return@syncAnnotations null
                    val base = publication.locatorFromLink(link) ?: return@syncAnnotations null
                    val located = base.copy(
                        locations = base.locations.copy(progression = placed.progression),
                        text = Locator.Text(before = placed.before, highlight = placed.highlight, after = placed.after),
                    )
                    val locator = located.copy(
                        locations = located.locations.copy(
                            totalProgression = bookPositions?.resolve(located)?.progression,
                        ),
                    )
                    val now = System.currentTimeMillis()
                    annotation(locator, if (row.note != null) AnnotationKind.NOTE else AnnotationKind.HIGHLIGHT).copy(
                        id = BookOrbitAnnotationImport.localId(opened.context.request.accountKey, row.id),
                        tint = BookOrbitAnnotationImport.tintFor(row.color).name,
                        note = row.note,
                        noteCreatedAt = row.note?.let { now },
                        chapter = row.chapterTitle ?: locator.title,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("bookorbit-annotation", "annotation sync failed", error)
            }
            // Apart from the annotations pass, so a failure there still lets queued
            // bookmark writes drain rather than leaving them stuck until the next open.
            try {
                sync.syncBookmarks(opened.context) { row ->
                    val cfi = row.cfi ?: return@syncBookmarks null
                    val href = BookOrbitAnnotationImport.hrefOf(opened.publication, cfi)
                        ?: return@syncBookmarks null
                    val document = documentFor(href) ?: return@syncBookmarks null
                    val target = withContext(Dispatchers.IO) {
                        BookOrbitIncomingAnchor.resolve(cfi, opened.publication, document)
                    } ?: return@syncBookmarks null
                    val link = publication.readingOrder.firstOrNull {
                        ResourceAddress.canonicalPath(it.href.toString()) == ResourceAddress.canonicalPath(target.href)
                    } ?: return@syncBookmarks null
                    val base = publication.locatorFromLink(link) ?: return@syncBookmarks null
                    val marked = BookOrbitIncomingAnchor.mark(base, target)
                        ?: target.progression?.let { base.copy(locations = base.locations.copy(progression = it)) }
                        ?: base
                    val resolved = bookPositions?.resolve(marked)
                    val locator = marked.copy(
                        locations = marked.locations.copy(
                            position = resolved?.position ?: marked.locations.position,
                            totalProgression = resolved?.progression ?: marked.locations.totalProgression,
                        ),
                    )
                    annotation(locator, AnnotationKind.BOOKMARK).copy(
                        id = BookOrbitAnnotationImport.localBookmarkId(opened.context.request.accountKey, row.id),
                        chapter = row.title.takeIf { it.isNotBlank() } ?: locator.title,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("bookorbit-annotation", "bookmark sync failed", error)
            }
        }
    }

    /**
     * Watches this book's BookOrbit agreement while it is open. Every page
     * turn reads the server before sending, so a place saved elsewhere
     * shows up here as soon as the next page is turned.
     */
    private fun watchBookOrbitServer(opened: BookOrbitOpenedEpub) {
        val agreement = bookOrbitAgreement ?: return
        bookOrbitWatch?.cancel()
        bookOrbitWatch = viewModelScope.launch {
            agreement.observe(opened.context)
                .map { row -> row?.takeIf { it.serverMovedAway() }?.let { it.candidateCfi to it.candidatePercentage } }
                .distinctUntilChanged()
                .collect { moved -> if (moved != null) maybeOfferBookOrbitCatchUp() }
        }
    }

    /**
     * Offers the place BookOrbit holds when someone else moved it while
     * this book was open, as the pill that liseur-sync uses. A place saved
     * without a CFI is offered as an approximate page; every failure is
     * silence.
     */
    private fun maybeOfferBookOrbitCatchUp() {
        val opened = (_state.value as? UiState.Ready)?.openedBookOrbit ?: return
        val publication = publication ?: return
        if (bookOrbitCatchUpChecking || bookOrbitCatchUpApplying != null) return
        val agreement = bookOrbitAgreement ?: return
        bookOrbitCatchUpChecking = true
        val answers = bookOrbitOfferAnswers
        viewModelScope.launch {
            try {
                if (!readerActive || bookOrbitOpening.choice != null) return@launch
                if (!positionPublisher.flush(bookId)) return@launch
                val offer = withContext(Dispatchers.IO) {
                    withTimeoutOrNull(OPEN_SYNC_TIMEOUT_MS * 2) {
                        val remote = agreement.catchUpOffer(opened.context) ?: return@withTimeoutOrNull null
                        val raw = remote.cfi ?: run {
                            // Saved without a CFI: offered like an approximate
                            // opening, at the page that fraction of the book falls on.
                            val approximate = agreement.approximateCatchUp(opened.context, remote)
                                ?: return@withTimeoutOrNull null
                            val target = bookPositions?.takeIf { it.isUsable }
                                ?.locatorAtOrBeforeProgression(approximate.progression)
                                ?.let(::prepareLocator) ?: return@withTimeoutOrNull null
                            return@withTimeoutOrNull BookOrbitCatchUpFound(
                                BookOrbitPullOffer(
                                    opened.context, remote, approximate.localRevision ?: 0L,
                                    approximate.localLocator.orEmpty(), target.toJSON().toString(),
                                    target.href.toString(),
                                ),
                                excerpt = null, approximate = approximate,
                            )
                        }
                        // The page this reader opened at, not yet read past.
                        if (raw == bookOrbitOpening.verifiedPull?.remote?.cfi) return@withTimeoutOrNull null
                        val local = progressDao.get(bookId) ?: return@withTimeoutOrNull null
                        val (proposed, target) = locateBookOrbitPlace(opened, publication, raw)
                            ?: return@withTimeoutOrNull null
                        val locatorJson = prepareLocator(proposed).toJSON().toString()
                        BookOrbitCatchUpFound(
                            BookOrbitPullOffer(
                                opened.context, remote, local.positionRevision, local.locatorJson,
                                locatorJson, target.href,
                            ),
                            excerpt = ExactLocatorAnchor.excerpt(locatorJson)
                                ?: target.anchor.highlight.takeIf { it.isNotBlank() },
                            approximate = null,
                        )
                    }
                } ?: return@launch
                if (!readerActive || bookOrbitOpening.choice != null || bookOrbitCatchUpApplying != null ||
                    answers != bookOrbitOfferAnswers
                ) return@launch
                // The percentage-only place this book just opened at, not yet read past.
                if (offer.approximate != null && approximateOpening != null) return@launch
                val pull = offer.pull
                val locator = runCatching { Locator.fromJSON(JSONObject(pull.locatorJson)) }.getOrNull()
                    ?: return@launch
                if (lastLocator?.sameReadingPositionAs(locator) == true) return@launch
                val position = progressAt(locator)?.position
                if (offer.approximate != null && position != null &&
                    position == lastLocator?.let(::progressAt)?.position
                ) return@launch
                bookOrbitDeclinedPending = null
                _catchUp.value = CatchUp(
                    progression = pull.remote.percentage / 100,
                    position = position,
                    excerpt = offer.excerpt,
                    remoteAt = pull.remote.displayTime?.let {
                        runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
                    },
                    confidence = if (offer.approximate != null) ResumeConfidence.APPROXIMATE else ResumeConfidence.EXACT,
                    preview = null,
                    bookOrbit = pull,
                    bookOrbitApproximate = offer.approximate,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: IOException) {
                Log.w("bookorbit-position", "Could not check the server's place", error)
            } catch (error: BookOrbitEpubPackage.ParseException) {
                Log.w("bookorbit-position", "Could not verify the original EPUB document", error)
            } catch (error: com.chmouel.liseur.data.bookorbit.BookOrbitCfi.ParseException) {
                Log.w("bookorbit-position", "Could not resolve the server's BookOrbit CFI", error)
            } finally {
                bookOrbitCatchUpChecking = false
            }
        }
    }

    /**
     * Goes to a BookOrbit place saved without a CFI. There is no passage to
     * verify, so it is followed like an approximate opening: the page turn
     * that reads on from it agrees it and pushes the new page, and the way
     * back (or any other jump) keeps this device's place instead.
     */
    private fun followApproximateBookOrbitPlace(pull: BookOrbitPullOffer, offer: BookOrbitApproximateOffer) {
        if (bookOrbitCatchUpApplying != null) return
        val target = runCatching { Locator.fromJSON(JSONObject(pull.locatorJson)) }.getOrNull() ?: return
        bookOrbitOfferAnswers++
        bookOrbitDeclinedPending = null
        onJump()
        _jumpBack.value?.let { back ->
            _jumpBack.value = back.copy(
                fromSync = true,
                remoteAt = pull.remote.displayTime?.let {
                    runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
                },
                confidence = ResumeConfidence.APPROXIMATE,
                resumePosition = progressAt(target)?.position,
            ).also { approximateWayBack = it }
        }
        // The arrival is the server's place, not reading: it is neither
        // written nor allowed to turn the offer down.
        pendingPositionEvent = NavigatorPositionEvent.REMOTE_ADOPTION
        approximateOpening = offer
        approximateOpeningSettlementPending = false
        approximateCatchUp = pull
        lastLocator = target
        _progress.value = progressAt(target)
        _goTo.tryEmit(PositionMove.Adopt(target))
    }

    /**
     * Goes to the server's place, and adopts it once the passage is seen on
     * screen. This device's own writes wait meanwhile, so the place it had
     * is still the one the adoption replaces. Anything that does not land
     * goes back to it.
     */
    private fun acceptBookOrbitCatchUp(offered: BookOrbitPullOffer) {
        if (bookOrbitCatchUpApplying != null) return
        bookOrbitOfferAnswers++
        bookOrbitDeclinedPending = null
        val opened = (_state.value as? UiState.Ready)?.openedBookOrbit ?: return
        val from = lastLocator ?: return
        bookOrbitCatchUpApplying = offered
        _bookOrbitApplyCount.update { it + 1 }
        viewModelScope.launch {
            var adopted = false
            var move: PositionMove.BookOrbitCatchUp? = null
            try {
                if (!positionPublisher.flush(bookId)) return@launch
                val local = progressDao.get(bookId) ?: return@launch
                val offer = offered.copy(
                    expectedRevision = local.positionRevision, expectedLocator = local.locatorJson,
                )
                bookOrbitCatchUpApplying = offer
                val target = runCatching { Locator.fromJSON(JSONObject(offer.locatorJson)) }.getOrNull()
                    ?: return@launch
                val request = PositionMove.BookOrbitCatchUp(target)
                onJump(from)
                move = request
                lastLocator = target
                _progress.value = progressAt(target)
                _goTo.emit(request)
                val verified = withTimeoutOrNull(CHOICE_SYNC_TIMEOUT_MS) { request.arrival.await() } == true
                if (!verified) return@launch
                adopted = withContext(Dispatchers.IO) {
                    withTimeoutOrNull(CHOICE_SYNC_TIMEOUT_MS) {
                        bookOrbitCfis?.originalDocument(opened, offer.href, downloads::fileFor) != null &&
                            bookOrbitAgreement?.adoptCaughtUpInReader(offer) == true
                    } == true
                }
                if (adopted) updatePositionSaveBaseline(prepareLocator(target))
            } catch (error: CancellationException) {
                throw error
            } catch (error: IOException) {
                Log.w("bookorbit-position", "Could not follow the server's place", error)
            } catch (error: BookOrbitEpubPackage.ParseException) {
                Log.w("bookorbit-position", "The original EPUB changed before catching up", error)
            } finally {
                bookOrbitCatchUpApplying = null
                _bookOrbitApplyCount.update { it + 1 }
                move?.adopted?.complete(adopted)
                if (!adopted) {
                    if (move != null) {
                        dismissJumpBack()
                        lastLocator = from
                        _progress.value = progressAt(from)
                        _goTo.tryEmit(PositionMove.Restore(from))
                    }
                    _bookSync.value = BookSync.Note(R.string.reader_bookorbit_choice_failed)
                }
            }
        }
    }

    /** Keeps this device's place; its next move goes over the server's. */
    private fun declineBookOrbitCatchUp(offer: BookOrbitPullOffer) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { bookOrbitAgreement?.declineServerPlace(offer) }
                if (bookOrbitDeclinedPending === offer) bookOrbitDeclinedPending = null
            } catch (error: CancellationException) {
                throw error
            } catch (error: IOException) {
                Log.w("bookorbit-position", "Could not keep this device's place", error)
            }
        }
    }

    /**
     * Records a local jump and offers a way back when a suitable place is
     * available.
     *
     * [from] is the place to offer them back, for a caller that has to do
     * something to the page before it can navigate: by the time it does,
     * the layout has moved and the last position on hand is no longer the
     * one the reader was looking at. [mayFallbackToPublishedPlace] allows
     * callers without a captured origin to use the last published place.
     * Jump accounting still runs when no return place can be offered.
     */
    fun onJump(
        from: Locator? = null,
        mayFallbackToPublishedPlace: Boolean = true,
    ) {
        // Jumping on from a source is reading again, and the way back is
        // to where the reader asked, not to the source glanced at.
        val origin = _peek.value?.origin
        if (origin != null) endPeek()
        val given = (origin ?: from)?.let(::prepareLocator)
        val place = given ?: if (mayFallbackToPublishedPlace) lastLocator else null
        // The jump itself is not reading, and neither is finding your
        // way back, so it must not affect the speed estimate.
        speed.forgetLastPosition()
        pendingPositionEvent = NavigatorPositionEvent.LOCAL_JUMP
        jumpBackTimer?.cancel()
        jumpBackTimer = null
        if (place == null) {
            _jumpBack.value = null
            return
        }
        val progress = _progress.value
        _jumpBack.value = JumpBack(
            locator = place,
            // Resolved from the given place rather than read off the
            // progress on hand, which counted the page as it is now.
            position = given?.let { bookPositions?.resolve(it)?.position }
                ?: progress?.position,
        )
        jumpBackTimer = viewModelScope.launch {
            delay(JUMP_BACK_TIMEOUT_MS)
            _jumpBack.value = null
        }
    }

    fun dismissJumpBack() {
        jumpBackTimer?.cancel()
        _jumpBack.value = null
    }

    /**
     * Starts showing a character source or a pinned bookmark.
     *
     * The place the reader asked from is the one last shown, which the
     * screen settles before a pinned bookmark visit. An explicit captured
     * origin takes precedence over the last published place. A source
     * followed from another source keeps the first origin. Returns the
     * origin and whether this call began the peek, so a failed navigation
     * can undo just that; null when no place is known yet.
     */
    fun startPeek(bookmark: SourcePeek.BookmarkVisit?, originOverride: Locator? = null): Pair<Locator, Boolean>? {
        _peek.value?.let { current ->
            _peek.value = current.followingSource()
            return current.origin to false
        }
        val origin = originOverride ?: lastLocator ?: return null
        if (!showsSameOccurrence(origin, origin)) return null
        dismissJumpBack()
        speed.forgetLastPosition()
        sessions.suspendForPeek()
        _peek.value = SourcePeek(origin, bookmark = bookmark)
        return origin to true
    }

    /** The reader turned a page or scrolled; the move it makes ends a peek. */
    fun onUserTurn() {
        _peek.update { it?.turned() }
    }

    /** A page turn or scroll confirmed after a stalled Return takes over the page. */
    fun onUserMovementConfirmed() {
        _peek.update { it?.movementConfirmed() }
    }

    /** Ends a peek where the reader is: reading on, or a navigation that never left. */
    fun endPeek() {
        if (_peek.getAndUpdate { null } == null) return
        speed.forgetLastPosition()
        sessions.resumeAfterPeek()
    }

    /** Sets off back to where the reader asked; null when not peeking. */
    fun returnFromPeek(): Pair<Locator, Int>? {
        val generation = ++nextPeekReturnGeneration
        val returning = _peek.updateAndGet { it?.returningNow(generation) } ?: return null
        return returning.origin to returning.returning
    }

    /** The Return of [generation] was seen to arrive back where the reader asked. */
    fun returnArrived(generation: Int) {
        val peek = _peek.value ?: return
        if (!peek.returnedBy(generation)) return
        lastLocator = peek.origin
        _progress.value = progressAt(peek.origin)
        placeShown(peek.origin, false)
        endPeek()
    }

    /** A Return accepted by Readium remains non-persisting past its wait deadline. */
    fun returnAccepted(generation: Int) {
        _peek.update { it?.returnAccepted(generation) }
    }

    /** The Return of [generation] did not arrive; the source stays a peek. */
    fun returnFailed(generation: Int) {
        _peek.update { it?.returnFailed(generation) }
    }

    /** Whether [here] is the same page as [place], as bookmarks judge it. */
    fun showsPlace(place: Locator, here: Locator): Boolean = samePlaceAs(prepareLocator(place), prepareLocator(here))

    /** Whether two locators refer to the same entry in the reading order. */
    fun showsSameOccurrence(place: Locator, here: Locator): Boolean {
        val positions = bookPositions ?: return false
        return sameReadingOrderOccurrence(
            prepareLocator(place),
            prepareLocator(here),
            positions::repeatsResourceOf,
        )
    }

    /**
     * Going back from a percentage-only BookOrbit opening turns that place
     * down, so the move back must not be agreed with it and pushed over it.
     */
    fun takeJumpBack(target: JumpBack): Boolean {
        // A tap on a frame drawn before the pill was withdrawn: a page turn
        // may already have accepted the opening, so the way back is gone.
        if (_jumpBack.value !== target) return false
        if (approximateWayBack !== target) approximateOpening = null
        approximateWayBack = null
        dismissJumpBack()
        return true
    }

    /** The locator for a position on the scrubber, numbered from 1. */
    fun locatorAtPosition(position: Int): Locator? = bookPositions?.locatorAt(position)

    /** The go-to sheet's questions, answered from where the reader is now. */
    fun goToQuestions(): GoToQuestions? {
        val resolver = goToPageResolver ?: return null
        val positions = bookPositions?.takeIf { it.isUsable } ?: return null
        val progress = _progress.value
        val position = progress?.position ?: 1
        return GoToQuestions(
            prompt = resolver.promptAt(position),
            currentPercent = progress?.percent ?: 0,
            currentPosition = position,
            totalPositions = positions.totalPositions,
            resolve = { resolver.resolveAnswer(it, position) },
            chaptersFor = resolver::chaptersFor,
            chapterDestination = resolver::destinationOf,
            pageLabelAt = resolver::labelAt,
        )
    }

    /** The chapters the book names, for the scrubber's chapter buttons. */
    fun namedChapters(): List<BookChapter> = bookPositions?.namedChapters.orEmpty()

    fun locatorAtOrBeforeProgression(progression: Double): Locator? =
        bookPositions?.locatorAtOrBeforeProgression(progression)

    /**
     * The chapter a peer named, if this book has it.
     *
     * Offered to the reading chrome so that a quote which will not
     * verify falls back to the right chapter rather than straight to a
     * whole-book percentage, which can land in a different one.
     */
    fun resourceTargetFor(locator: Locator): Locator? {
        val target = ResourceAnchor.targetIn(locator, readingOrderPaths()) ?: return null
        val stable = bookPositions?.resolve(target) ?: return target
        return target.copy(
            locations = target.locations.copy(totalProgression = stable.progression),
        )
    }

    /** The opened publication's spine paths, computed once per book. */
    private fun readingOrderPaths(): List<String> {
        readingOrderPaths?.let { return it }
        val paths = publication?.readingOrder
            ?.map { ResourceAnchor.path(it.url().toString()) }
            ?: return emptyList()
        readingOrderPaths = paths
        return paths
    }

    fun onApproximateResume() {
        _jumpBack.value = _jumpBack.value?.copy(confidence = ResumeConfidence.APPROXIMATE)
    }

    /** The position matching a whole-book progression between 0 and 1. */
    fun positionAtProgression(progression: Float): Int =
        bookPositions?.positionAtProgression(progression) ?: 1

    /** The chapter title shown while dragging the scrubber. */
    fun chapterTitleAtPosition(position: Int): String? =
        bookPositions?.chapterAt(position)?.title

    /** Chapter starts as whole-book progressions, for the scrubber ticks. */
    fun chapterTicks(): List<Float> {
        val positions = bookPositions?.takeIf { it.isUsable } ?: return emptyList()
        val denominator = (positions.totalPositions - 1).coerceAtLeast(1).toFloat()
        return positions.chapters
            .map { (it.firstPosition - 1) / denominator }
            .filter { it > 0f }
    }

    /**
     * Brings old bookmarks' page numbers into line with the one on the
     * page.
     *
     * A mark used to be filed under Readium's raw integer position
     * while the footer counted the interpolated one, so a bookmark
     * could list a page the reader never saw it on. The row is
     * corrected in place, without restamping `updated_at`: liseur-sync
     * neither carries this number nor fingerprints it, and a new stamp
     * would push every bookmark in the book as an edit nobody made.
     * Only that one column is written, so a mark the sync pass changed
     * or deleted while this list was being walked is not written back
     * over from the stale copy.
     */
    private suspend fun repairBookmarkPages(positions: BookPositions) {
        if (!positions.isUsable) return
        annotationDao.forBook(bookId)
            .filter { it.kind == AnnotationKind.BOOKMARK.name }
            .forEach { mark ->
                val page = mark.locator()?.let { positions.resolve(it) }?.position ?: return@forEach
                if (page != mark.position) annotationDao.setPosition(mark.id, page)
            }
    }

    /** Builds the synthetic and printed-page indexes together, once per book. */
    private suspend fun positionsFor(publication: Publication): BookPositions {
        bookPositions?.let { return it }
        return (bookHandle?.positions() ?: BookPositions.of(publication)).also { positions ->
            bookPositions = positions
            goToPageResolver = GoToPageResolver(
                pageList = publication.pageList,
                positions = positions,
                locatorFromLink = publication::locatorFromLink,
            )
        }
    }

    private fun progressAt(
        locator: Locator,
        stable: StableBookProgress? = bookPositions?.resolve(locator),
    ): ReaderProgress? {
        val positions = bookPositions?.takeIf { it.isUsable } ?: return null
        val publication = publication ?: return null
        stable ?: return null
        val totalProgression = stable.progression.toFloat()
        val position = stable.position
        val chapter = positions.chapterFor(
            publication.readingOrder.indexOfFirstWithHref(locator.href),
            position,
        )
        val chapterEnd = chapter?.lastPosition ?: positions.totalPositions
        return ReaderProgress(
            position = position,
            totalPositions = positions.totalPositions,
            totalProgression = totalProgression,
            chapterTitle = chapter?.title,
            minutesLeftInChapter = speed.minutesFor(chapterEnd - stable.coordinate),
            minutesLeftInBook = speed.minutesFor(positions.totalPositions - stable.coordinate),
            positionsLeftInChapter = pagesLeftInChapter(chapter, position),
            isSpeedMeasured = speed.isMeasured,
            resource = stable.resource,
        )
    }

    /** How an in-book search is going. */
    sealed interface SearchState {
        data object Idle : SearchState

        data class Running(val query: String, val hits: List<Locator>) : SearchState

        data class Done(
            val query: String,
            val hits: List<Locator>,
            val truncated: Boolean = false,
        ) : SearchState

        data class Failure(val message: String, val query: String) : SearchState
    }

    private val _search = MutableStateFlow<SearchState>(SearchState.Idle)

    /** Results of searching inside the book. */
    val search: StateFlow<SearchState> = _search.asStateFlow()

    private var searchJob: Job? = null

    /**
     * Searches the whole book for [query].
     *
     * Results arrive resource by resource, so they are published as they
     * come in rather than after the last chapter has been read: on a long
     * book the first hits are usable well before the search finishes.
     */
    fun search(query: String) {
        searchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _search.value = SearchState.Idle
            return
        }
        val publication = publication ?: return
        searchJob = viewModelScope.launch {
            _search.value = SearchState.Running(trimmed, emptyList())
            // A publication without a search service cannot be searched;
            // the reader is told rather than left with an empty result.
            val iterator = publication.search(trimmed) ?: run {
                _search.value = SearchState.Failure("", trimmed)
                return@launch
            }
            val hits = mutableListOf<Locator>()
            try {
                while (true) {
                    val page = iterator.next().getOrElse {
                        _search.value = SearchState.Failure(it.message, trimmed)
                        return@launch
                    } ?: break
                    hits += page.locators
                    if (hits.size >= MAX_SEARCH_HITS) {
                        _search.value = SearchState.Done(
                            query = trimmed,
                            hits = hits.take(MAX_SEARCH_HITS),
                            truncated = true,
                        )
                        return@launch
                    }
                    _search.value = SearchState.Running(trimmed, hits.toList())
                }
                _search.value = SearchState.Done(trimmed, hits.toList())
            } finally {
                iterator.close()
            }
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        searchJob = null
        _search.value = SearchState.Idle
    }

    /** Called by the navigator when the reader has selected some text. */
    fun onTextSelected() {
        _selectionEvents.tryEmit(SelectionEvent.CHANGED)
    }

    /** Called by the navigator when the page's selection has gone. */
    fun onSelectionCleared() {
        _selectionEvents.tryEmit(SelectionEvent.CLEARED)
    }

    /** Marks a passage, or recolours a mark that is already there; answers the saved mark's id. */
    fun highlight(locator: Locator, tint: HighlightTint, existingId: String? = null): String {
        if (existingId != null) {
            val now = System.currentTimeMillis()
            val change: (BookAnnotation) -> BookAnnotation = { current ->
                current.copy(tint = tint.name, updatedAt = now * 1000)
            }
            val job = viewModelScope.launch {
                val opened = (_state.value as? UiState.Ready)?.openedBookOrbit
                val sync = bookOrbitAnnotationSync
                val saved = if (opened != null && sync != null) {
                    sync.updateWithPendingUpdate(opened.context, existingId, change)
                } else {
                    annotationDao.update(existingId, change)
                }
                if (saved != null) {
                    requestBookSync(saved.bookId)
                    if (opened != null && sync != null) sync.flushPending(opened.context, existingId)
                }
            }
            pendingAnnotationSaves[existingId] = job
            job.invokeOnCompletion { pendingAnnotationSaves.remove(existingId, job) }
            return existingId
        }
        val id = UUID.randomUUID().toString()
        save(
            annotation(locator, AnnotationKind.HIGHLIGHT).copy(
                id = id,
                tint = tint.name,
                createdAt = System.currentTimeMillis(),
                kind = AnnotationKind.HIGHLIGHT.name,
            ),
        )
        return id
    }

    /**
     * Attaches the reader's own words to a passage, in [tint] when one was
     * picked while writing. Saving no words over a note takes the note
     * off and leaves the highlight.
     */
    fun addNote(
        locator: Locator,
        note: String,
        existingId: String? = null,
        tint: HighlightTint? = null,
        openedNote: String? = null,
        openedTint: String? = null,
        bookOrbitCfi: String? = null,
    ): String? {
        val existing = existingId?.let { id -> annotations.value.firstOrNull { it.id == id } }
        val opened = (_state.value as? UiState.Ready)?.openedBookOrbit
        val sync = bookOrbitAnnotationSync
        if (existingId != null && existing == null && note == openedNote &&
            (tint == null || tint.name == openedTint)
        ) return null
        if (note.isBlank()) {
            if (existing == null) return null
            val cleared = NoteText.cleared(existing, tint)
            // Taking the note off is a note edit like any other: one imported while
            // the editor was open is kept as its own copy, not erased.
            if (opened != null && sync != null) {
                saveNoteForBookOrbit(opened, cleared, openedNote, openedTint)
            } else {
                save(cleared, bookOrbitUpdateId = existing.id)
            }
            return existing.id
        }
        val now = System.currentTimeMillis()
        val stamps = NoteText.stamps(existing, note, now)
        val id = existing?.id ?: UUID.randomUUID().toString()
        val mark = annotation(locator, AnnotationKind.NOTE).copy(
            id = id,
            note = note,
            noteCreatedAt = stamps.createdAt,
            noteUpdatedAt = stamps.updatedAt,
            tint = tint?.name ?: existing?.tint ?: highlightPalette.value.passageNoteTint.name,
            createdAt = existing?.createdAt ?: now,
        )
        if (existing != null && opened != null && sync != null) {
            saveNoteForBookOrbit(opened, mark, openedNote, openedTint)
        } else if (existing == null && bookOrbitCfi != null && opened != null && sync != null) {
            saveNewNoteForBookOrbit(opened, mark, bookOrbitCfi)
        } else {
            save(mark, bookOrbitUpdateId = existing?.id)
        }
        return id
    }

    /**
     * Writes an edited note and its queued BookOrbit update in the same Room
     * write, keeping a note that landed while the editor was open.
     */
    private fun saveNoteForBookOrbit(
        opened: BookOrbitOpenedEpub,
        mark: BookAnnotation,
        openedNote: String?,
        openedTint: String?,
    ) {
        val sync = bookOrbitAnnotationSync ?: return
        val stamped = mark.copy(updatedAt = System.currentTimeMillis() * 1000)
        val job = viewModelScope.launch {
            sync.saveNoteWithPendingUpdate(opened.context, stamped, openedNote, openedTint)
            requestBookSync(stamped.bookId)
            sync.flushPending(opened.context, stamped.id)
        }
        pendingAnnotationSaves[stamped.id] = job
        job.invokeOnCompletion { pendingAnnotationSaves.remove(stamped.id, job) }
    }

    /**
     * Writes a new passage note and its queued BookOrbit create in the same Room
     * write, so a reader that closes while the push is in flight still finds it
     * queued.
     */
    private fun saveNewNoteForBookOrbit(opened: BookOrbitOpenedEpub, mark: BookAnnotation, cfi: String) {
        val sync = bookOrbitAnnotationSync ?: return
        val stamped = mark.copy(updatedAt = System.currentTimeMillis() * 1000)
        val job = viewModelScope.launch {
            sync.saveWithPendingAnnotationCreate(opened.context, stamped, cfi)
            reportAnnotation(stamped)
            requestBookSync(stamped.bookId)
            sync.flushPending(opened.context, stamped.id)
        }
        pendingAnnotationSaves[stamped.id] = job
        job.invokeOnCompletion { pendingAnnotationSaves.remove(stamped.id, job) }
    }

    /**
     * Keeps a companion answer as a note: on [target]'s passage, after any
     * note the reader already wrote on its mark, or on the book without one.
     */
    fun saveCompanionNote(text: String, target: NoteTarget<Locator>?) {
        if (target == null) return saveBookNote(text)
        val id = target.annotationId ?: return run { addNote(target.place, text, bookOrbitCfi = target.bookOrbitCfi) }
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val opened = (_state.value as? UiState.Ready)?.openedBookOrbit
            val sync = bookOrbitAnnotationSync
            val change: (BookAnnotation) -> BookAnnotation = { current ->
                val earlier = current.note?.takeIf { it.isNotBlank() }
                current.copy(
                    kind = AnnotationKind.NOTE.name,
                    note = CompanionNotes.appended(current.note, text),
                    noteCreatedAt = current.noteCreatedAt ?: if (earlier == null) now else current.createdAt,
                    noteUpdatedAt = if (earlier == null) null else now * 1000,
                    updatedAt = now * 1000,
                )
            }
            val saved = if (opened != null && sync != null) {
                sync.updateWithPendingUpdate(opened.context, id, change)
            } else {
                annotationDao.update(id, change)
            }
            if (saved == null) {
                addNote(target.place, text)
            } else {
                requestBookSync(bookId)
                if (opened != null && sync != null) sync.flushPending(opened.context, id)
            }
        }
    }

    /**
     * Writes a thought about the book itself, without inventing a place
     * for it. Saving no words over one deletes it: a book note is nothing
     * but its words.
     */
    fun saveBookNote(note: String, existingId: String? = null) {
        val existing = existingId?.let { id -> annotations.value.firstOrNull { it.id == id } }
        if (note.isBlank()) {
            existing?.let(::remove)
            return
        }
        val now = System.currentTimeMillis()
        val stamps = NoteText.stamps(existing, note, now)
        save(
            BookAnnotation(
                id = existing?.id ?: UUID.randomUUID().toString(),
                bookId = bookId,
                kind = AnnotationKind.BOOK_NOTE.name,
                locatorJson = "",
                note = note,
                createdAt = existing?.createdAt ?: now,
                noteCreatedAt = stamps.createdAt,
                noteUpdatedAt = stamps.updatedAt,
            ),
        )
    }

    /** Adding a spoken passage must never remove a page bookmark at the same place. */
    fun bookmarkSpoken(place: Locator) {
        val prepared = bookHandle?.prepareLocator(place) ?: place
        val mark = annotation(prepared, AnnotationKind.BOOKMARK)
        val target = mark.locator() ?: prepared
        if (annotations.value.any { it.kind == mark.kind && it.locator() == target }) return
        if (!pendingSpokenBookmarks.add(target)) return
        val job = save(mark)
        job.invokeOnCompletion { failure ->
            if (failure != null) {
                pendingSpokenBookmarks.remove(target)
            } else {
                viewModelScope.launch {
                    annotations.first { marks -> marks.any { it.kind == mark.kind && it.locator() == target } }
                    pendingSpokenBookmarks.remove(target)
                }
            }
        }
    }

    /** Puts a bookmark on the current page, or takes it off again. */
    fun toggleBookmark(bookOrbitCfi: String? = null, place: Locator? = null) {
        val locator = place ?: lastLocator ?: return
        // Both branches act on the page [locator] names: the reader can turn the
        // page while a CFI is being captured, and the wrong mark would go.
        val existing = bookmarkForCurrentPage(locator)
        if (existing != null) {
            remove(existing)
        } else {
            val mark = annotation(locator, AnnotationKind.BOOKMARK)
            val opened = (_state.value as? UiState.Ready)?.openedBookOrbit
            val sync = bookOrbitAnnotationSync
            if (bookOrbitCfi != null && opened != null && sync != null) {
                saveBookmarkForBookOrbit(opened, mark, bookOrbitCfi)
            } else {
                save(mark)
            }
        }
    }

    /**
     * Writes [mark] and its queued BookOrbit create in the same Room write, so a
     * reader that closes while the push is in flight still finds it queued.
     */
    private fun saveBookmarkForBookOrbit(opened: BookOrbitOpenedEpub, mark: BookAnnotation, cfi: String) {
        val sync = bookOrbitAnnotationSync ?: return
        val stamped = mark.copy(updatedAt = System.currentTimeMillis() * 1000)
        val job = viewModelScope.launch {
            sync.saveWithPendingCreate(opened.context, stamped, cfi, stamped.chapter ?: "Bookmark")
            reportAnnotation(stamped)
            requestBookSync(stamped.bookId)
            sync.flushPending(opened.context, stamped.id)
        }
        pendingAnnotationSaves[stamped.id] = job
        job.invokeOnCompletion { pendingAnnotationSaves.remove(stamped.id, job) }
    }

    /**
     * Bookmarks with their locators already read back.
     *
     * The ribbon asks about every one of them on every page turn, and
     * parsing the stored JSON that often is work for nothing: the marks
     * change when the reader makes one, the page changes constantly.
     */
    private val bookmarkPlaces: StateFlow<List<Pair<BookAnnotation, Locator?>>> =
        annotations
            .map { marks ->
                marks
                    .filter { it.kind == AnnotationKind.BOOKMARK.name }
                    .map { it to it.locator() }
                    .filterNot { (_, place) -> place?.isSpokenBookmark == true }
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * True when the page on screen is already bookmarked. It has to watch
     * where the reader is as well as the marks, or the ribbon would stay
     * out for the rest of the book once a single page was bookmarked.
     */
    val bookmarked: StateFlow<Boolean> =
        combine(bookmarkPlaces, _place, _scrolling) { marks, here, scrolled ->
            marks.any { (mark, place) -> mark.isHere(place, here, scrolled) }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private fun bookmarkForCurrentPage(here: Locator?): BookAnnotation? {
        val scrolled = _scrolling.value
        return bookmarkPlaces.value
            .firstOrNull { (mark, place) -> mark.isHere(place, here, scrolled) }
            ?.first
    }

    /**
     * Whether this mark was made on the page now on screen.
     *
     * Decided by the two locators, which is the only way the answer can
     * agree with itself: the number stored alongside a mark is a page
     * number for the reader to read, rounded off Readium's positions,
     * and several screens in a row carry the same one. Testing against
     * that is what wrote a second bookmark on a page that already had
     * one, and what left the ribbon hanging out pages later.
     *
     * The whole-book percentage is the last resort, for a mark that
     * arrived from a server with nothing finer on it.
     */
    private fun BookAnnotation.isHere(
        place: Locator?,
        here: Locator?,
        scrolled: Boolean,
    ): Boolean {
        here ?: return false
        if (place != null && place.namesItsPage()) {
            if (differentCopies(place, here)) return false
            return if (scrolled) sameScreenful(place, here) else samePage(place, here)
        }
        val there = totalProgression ?: return false
        val progression = here.locations.totalProgression ?: return false
        return kotlin.math.abs(progression - there) < EPSILON
    }

    /**
     * The scrolled book's answer to the same question.
     *
     * Nothing here is a page. The anchor names the word at the top of
     * the screen and the progression is the scroll offset, so both move
     * with every line, and a ribbon that asked them would go out at the
     * first nudge of a finger. A Readium position is about a screenful
     * of text, which is the nearest thing a scrolled book has to the
     * page the reader means, and it is what the footer is counting.
     */
    private fun sameScreenful(place: Locator, here: Locator): Boolean {
        val positions = bookPositions ?: return samePage(place, here)
        val there = positions.resolve(place)?.position ?: return samePage(place, here)
        val screen = positions.resolve(here)?.position ?: return samePage(place, here)
        return there == screen
    }

    fun remove(annotation: BookAnnotation) {
        viewModelScope.launch {
            val opened = (_state.value as? UiState.Ready)?.openedBookOrbit
            val sync = bookOrbitAnnotationSync
            if (opened != null && sync != null) {
                sync.deleteWithPendingDelete(opened.context, annotation)
                requestBookSync(annotation.bookId)
                sync.flushPending(opened.context, annotation.id)
            } else {
                annotationDao.delete(annotation)
                requestBookSync(annotation.bookId)
            }
            if (annotation.kind == AnnotationKind.BOOKMARK.name) {
                appSettings.clearBookmarkPin(annotation.bookId, annotation.id)
            }
        }
    }

    /** The notebook as Markdown, ready to be shared. */
    fun notebookMarkdown(): String =
        exportNotebookMarkdown(
            title = publication?.metadata?.title.orEmpty(),
            author = (_state.value as? UiState.Ready)?.displayAuthors?.firstOrNull(),
            annotations = annotations.value,
        )

    private val pendingAnnotationSaves = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private val pendingSpokenBookmarks = java.util.concurrent.ConcurrentHashMap.newKeySet<Locator>()

    private fun reportAnnotation(mark: BookAnnotation) {
        val event = when (mark.kind) {
            AnnotationKind.HIGHLIGHT.name -> com.chmouel.liseur.insights.UsageEvent.HIGHLIGHT_CREATED
            AnnotationKind.NOTE.name, AnnotationKind.BOOK_NOTE.name -> com.chmouel.liseur.insights.UsageEvent.NOTE_CREATED
            AnnotationKind.BOOKMARK.name -> com.chmouel.liseur.insights.UsageEvent.BOOKMARK_CREATED
            else -> return
        }
        usageReporting?.capture(event)
    }

    /**
     * Writes a mark, stamping when it changed.
     *
     * The stamp is set here rather than at each caller because it is not
     * decoration: liseur-sync carries it as `client_ts` and recognises a
     * repeated write by comparing the whole payload, so a mark whose
     * stamp came off the clock at push time would never match itself and
     * every interrupted send would look like a conflict. Microseconds,
     * which is the precision the server compares at.
     */
    private fun save(annotation: BookAnnotation, bookOrbitUpdateId: String? = null): Job {
        val stamped = annotation.copy(updatedAt = System.currentTimeMillis() * 1000)
        val job = viewModelScope.launch {
            val opened = (_state.value as? UiState.Ready)?.openedBookOrbit
            val sync = bookOrbitAnnotationSync
            if (bookOrbitUpdateId != null && opened != null && sync != null) {
                sync.saveWithPendingUpdate(opened.context, stamped)
                requestBookSync(stamped.bookId)
                sync.flushPending(opened.context, bookOrbitUpdateId)
            } else {
                val created = annotationDao.byId(stamped.id) == null
                annotationDao.upsert(stamped)
                if (created) reportAnnotation(stamped)
                requestBookSync(stamped.bookId)
            }
        }
        // BookOrbit reads the local row when pushing it, so the push below waits
        // on this job to be sure the Room write has committed first.
        pendingAnnotationSaves[stamped.id] = job
        job.invokeOnCompletion { pendingAnnotationSaves.remove(stamped.id, job) }
        return job
    }

    internal fun pushAnnotationToBookOrbit(
        localId: String,
        cfi: String,
        text: String,
        tint: String?,
        note: String?,
        chapter: String?,
    ) {
        val opened = (_state.value as? UiState.Ready)?.openedBookOrbit ?: return
        val sync = bookOrbitAnnotationSync ?: return
        viewModelScope.launch {
            pendingAnnotationSaves[localId]?.join()
            sync.enqueueCreate(opened.context, localId, cfi, text, tint, note, chapter)
        }
    }

    private fun annotation(locator: Locator, kind: AnnotationKind): BookAnnotation {
        val progression = locator.locations.totalProgression
        // The page a mark is filed under has to be the page the reader
        // saw, and that is the one the footer counts: resolve()
        // interpolates between Readium's coarse positions, while the
        // integer on the locator is the coarse position itself.
        val position = bookPositions?.resolve(locator)?.position
            ?: locator.locations.position
            ?: progression?.let { bookPositions?.positionAtProgression(it.toFloat()) }
        return BookAnnotation(
            id = UUID.randomUUID().toString(),
            bookId = bookId,
            kind = kind.name,
            locatorJson = locator.toJSON().toString(),
            text = locator.text.highlight?.takeIf { it.isNotBlank() },
            tint = if (kind == AnnotationKind.BOOKMARK) {
                null
            } else {
                highlightPalette.value.default.name
            },
            chapter = position?.let { chapterTitleAtPosition(it) } ?: locator.title,
            position = position,
            totalProgression = progression,
            createdAt = System.currentTimeMillis(),
        )
    }

    private val bookTypographyMutex = Mutex()

    /**
     * Sends a typography change wherever this book's settings live: to
     * the book's own set when it has been set apart, to the shared ones
     * otherwise. Read afresh each time rather than from the cached flow,
     * so a change made while the sheet is open cannot land in the wrong
     * place.
     */
    private fun typography(
        shared: suspend () -> Unit,
        own: (BookTypography) -> BookTypography,
    ) = viewModelScope.launch {
        bookTypographyMutex.withLock {
            val current = typographyDao.get(bookId)
            if (current == null) shared() else typographyDao.upsert(own(current))
            reportAppearance()
        }
    }

    /**
     * Sets this book apart, or hands it back to the shared settings.
     *
     * Setting it apart starts from how the book reads right now, so
     * nothing moves on screen at the moment you ask for it.
     */
    fun setTypographyIsOwn(own: Boolean) = viewModelScope.launch {
        bookTypographyMutex.withLock {
            if (own) {
                typographyDao.upsert(BookTypography.from(bookId, rawPrefs.value))
            } else {
                typographyDao.clear(bookId)
            }
        }
    }

    fun setFont(font: ReadingFont) = typography(
        shared = { prefsRepo.setFont(font) },
        own = { it.copy(font = font.id) },
    )

    fun setFontSize(size: Double) = typography(
        shared = { prefsRepo.setFontSize(size) },
        own = { it.copy(fontSize = TypographyRange.FONT_SIZE.require(size)) },
    )

    private val appearanceUsage = com.chmouel.liseur.insights.DailyUsage()
    private fun reportAppearance(properties: Map<String, String> = emptyMap()) {
        if (!appearanceUsage.accept(properties["layout"] ?: "appearance")) return
        usageReporting?.capture(com.chmouel.liseur.insights.UsageEvent.READER_APPEARANCE_CHANGED, properties)
    }
    fun setTheme(theme: ReaderThemeChoice) = viewModelScope.launch { prefsRepo.setTheme(theme); reportAppearance() }

    fun setLightTheme(preset: com.chmouel.liseur.data.settings.ReaderTheme.Preset) =
        viewModelScope.launch { prefsRepo.setLightTheme(preset) }

    fun setDarkTheme(preset: com.chmouel.liseur.data.settings.ReaderTheme.Preset) =
        viewModelScope.launch { prefsRepo.setDarkTheme(preset) }

    fun setAutoNightMode(enabled: Boolean) =
        viewModelScope.launch { prefsRepo.setAutoNightMode(enabled) }

    fun setNightSchedule(startMinutes: Int, endMinutes: Int) =
        viewModelScope.launch { prefsRepo.setNightSchedule(startMinutes, endMinutes) }

    fun setCustomAccent(rgb: Int?) =
        viewModelScope.launch { prefsRepo.setCustomAccent(rgb) }

    fun setLineHeight(value: Double?) = typography(
        shared = { prefsRepo.setLineHeight(value) },
        own = { it.copy(lineHeight = TypographyRange.LINE_HEIGHT.sanitize(value)) },
    )

    fun setPageMargins(value: Double?) = typography(
        shared = { prefsRepo.setPageMargins(value) },
        own = { it.copy(pageMargins = TypographyRange.PAGE_MARGINS.sanitize(value)) },
    )

    fun setTopMargin(value: Double?) = typography(
        shared = { prefsRepo.setTopMargin(value) },
        own = { it.copy(topMargin = TypographyRange.VERTICAL_MARGINS.sanitize(value)) },
    )

    fun setBottomMargin(value: Double?) = typography(
        shared = { prefsRepo.setBottomMargin(value) },
        own = { it.copy(bottomMargin = TypographyRange.VERTICAL_MARGINS.sanitize(value)) },
    )

    fun setVerticalMargins(value: Double?) = typography(
        shared = { prefsRepo.setVerticalMargins(value) },
        own = {
            val safe = TypographyRange.VERTICAL_MARGINS.sanitize(value)
            it.copy(topMargin = safe, bottomMargin = safe)
        },
    )

    fun setSyncVerticalMargins(sync: Boolean) = typography(
        shared = { prefsRepo.setSyncVerticalMargins(sync) },
        own = {
            if (!sync) {
                it.copy(syncVerticalMargins = false)
            } else {
                val (top, bottom) = syncedVerticalMargins(it.topMargin, it.bottomMargin)
                it.copy(syncVerticalMargins = true, topMargin = top, bottomMargin = bottom)
            }
        },
    )

    /**
     * The fine typography settings, which go to the shared store even
     * for a book that has been set apart.
     *
     * Deliberately not routed through [typography]: `book_typography`
     * has four columns and these are not among them, and adding them
     * would be a schema migration in service of a distinction no reader
     * has asked for. Alignment, hyphenation, weight and spacing are
     * about how someone reads rather than about one book.
     */
    fun setTextAlign(align: ReaderTextAlign) =
        viewModelScope.launch { prefsRepo.setTextAlign(align) }

    fun setFontWeight(weight: Double?) =
        viewModelScope.launch { prefsRepo.setFontWeight(weight) }

    fun setHyphens(value: Boolean?) = viewModelScope.launch { prefsRepo.setHyphens(value) }

    fun setLetterSpacing(value: Double?) =
        viewModelScope.launch { prefsRepo.setLetterSpacing(value) }

    fun setWordSpacing(value: Double?) = viewModelScope.launch { prefsRepo.setWordSpacing(value) }

    fun setParagraphSpacing(value: Double?) =
        viewModelScope.launch { prefsRepo.setParagraphSpacing(value) }

    fun setBrightness(slot: BrightnessSlot, value: Float?) =
        viewModelScope.launch { prefsRepo.setBrightness(slot, value) }

    fun setBrightnessTimeout(timeout: BrightnessTimeout) =
        viewModelScope.launch { prefsRepo.setBrightnessTimeout(timeout) }

    fun expireBrightnessIfNeeded() =
        viewModelScope.launch { prefsRepo.expireBrightnessIfNeeded() }

    /**
     * Saves a brightness an edge swipe reached, and returns once it is
     * stored. The write belongs to the view model's scope, so the screen
     * going away in the middle of it does not take the value with it.
     */
    suspend fun commitBrightness(slot: BrightnessSlot, value: Float) {
        viewModelScope.async { prefsRepo.setBrightness(slot, value) }.await()
    }

    fun setDimImagesInDark(enabled: Boolean) =
        viewModelScope.launch { prefsRepo.setDimImagesInDark(enabled) }

    fun setPageTurnStyle(style: PageTurnStyle) =
        viewModelScope.launch { prefsRepo.setPageTurnStyle(style) }

    /**
     * Answers the screen question for this book alone.
     *
     * The answer is always written, even when it agrees with Settings
     * today: a switch flipped by hand is a decision about this book, and
     * a later change to the app-wide setting has no business undoing it.
     * It also means nothing is read from the other store on the way,
     * so what was asked for is what gets stored.
     */
    fun setKeepScreenOn(enabled: Boolean) = viewModelScope.launch {
        bookScreenDao.upsert(BookScreen(bookUrl = bookId, keepScreenOn = enabled))
    }

    /**
     * Answers the scrolling question for this book alone, for the same
     * reason [setKeepScreenOn] does: the switch is reached from inside a
     * book, so it is about that book, and a later change to the app-wide
     * setting has no business undoing it.
     */
    fun setScrollMode(enabled: Boolean) = viewModelScope.launch {
        readingModeDao.upsert(BookReadingMode(bookUrl = bookId, scroll = enabled))
        reportAppearance(mapOf("layout" to if (enabled) "scrolling" else "paginated"))
    }

    fun setColumnMode(mode: ColumnMode) =
        viewModelScope.launch { prefsRepo.setColumnMode(mode) }

    /** Offers a colour on the bar, or stops offering it, app-wide. */
    fun toggleHighlightTint(tint: HighlightTint) =
        viewModelScope.launch { appSettings.toggleHighlightTint(tint) }

    /** Which colour a plain Highlight, or an empty palette's Note, comes out in. */
    fun setHighlightDefaultTint(tint: HighlightTint) =
        viewModelScope.launch { appSettings.setHighlightDefaultTint(tint) }

    fun setAutoScrollSpeed(step: Float) =
        viewModelScope.launch { prefsRepo.setAutoScrollSpeed(step) }

    fun nudgeAutoScrollSpeed(by: Int) =
        viewModelScope.launch { prefsRepo.nudgeAutoScrollSpeed(by) }

    /**
     * Steps the middle of the footer on, telling [onChosen] what it
     * landed on so the note can name it. The choice is made inside the
     * write, so it holds even when a second tap is already on its way.
     */
    fun cycleFooterMode(onChosen: (FooterMode) -> Unit) = viewModelScope.launch {
        onChosen(prefsRepo.cycleFooterMode())
    }

    fun setFooterMode(mode: FooterMode) = viewModelScope.launch {
        prefsRepo.setFooterMode(mode)
    }

    /** Steps one edge of the footer on to the next figure in the catalog. */
    fun cycleFooterField(slot: FooterSlot, onChosen: (FooterField) -> Unit) =
        viewModelScope.launch { onChosen(prefsRepo.cycleFooterField(slot)) }

    fun setFooterField(slot: FooterSlot, field: FooterField) = viewModelScope.launch {
        prefsRepo.setFooterField(slot, field)
    }

    /** Keeps the opened book unless this ViewModel was cleared meanwhile. */
    private fun holdOpened(handle: OpenBookHandle): Boolean = synchronized(epubOwnership) {
        if (!epubsReleased) bookHandle = handle
        !epubsReleased
    }

    /**
     * Takes the opened EPUB as soon as it exists, on whichever thread
     * opened it. The open can still be under way, or its result lost to
     * cancellation, when this ViewModel is cleared; a copy arriving after
     * that is released at once.
     */
    private fun ownEpub(opened: BookOrbitOpenedEpub) {
        val late = synchronized(epubOwnership) {
            if (!epubsReleased) ownedEpub = opened
            epubsReleased
        }
        if (late) bookOrbitCfis?.release(opened)
    }

    override fun onCleared() {
        focusReadingController.stop()
        readAloud.cancelChoice(bookId)
        readAloud.readerClosed(bookId)
        // Reading on from the opened server place already agreed it with
        // the first move, so only an untouched opening is adopted on close.
        val closingPull = bookOrbitOpening.verifiedPull?.takeIf { readingGeneration == 0L && !it.fresh }
        val closingEpub = bookOrbitOpening.verifiedEpub
        // An uploaded book read from a document was parsed from a private
        // copy, which goes once nothing left here can still read it.
        val (owned, handle) = synchronized(epubOwnership) {
            epubsReleased = true
            ownedEpub to bookHandle
        }
        val openedBookOrbit = (_state.value as? UiState.Ready)?.openedBookOrbit
        val openedEpubs = listOfNotNull(openedBookOrbit, closingEpub, owned).distinct()
        // What closing does may wait for a read-aloud session to end, so
        // it captures what it needs rather than this ViewModel.
        val cfis = bookOrbitCfis
        val agreement = bookOrbitAgreement
        val files = downloads
        val fence = progressDao.openBooks
        val publisher = positionPublisher
        val bookId = bookId
        val requestBookSync = requestBookSync
        val readingDeclared = readingDeclared
        val choicePending = bookOrbitOpening.choice != null
        val releaseEpubs = {
            if (openedEpubs.isNotEmpty()) CoroutineScope(Dispatchers.IO).launch {
                openedEpubs.forEach { cfis?.release(it) }
            }
        }
        sessions.close()
        val close = close@{
            // Listening moved the place on from the opening, as reading on
            // would have.
            val closingPull = closingPull?.takeIf { handle?.listened != true }
            if (!readingDeclared) {
                releaseEpubs()
                return@close
            }
            // Through the position queue, not a scope of its own: a page
            // turned moments ago may still be in line to be written, and
            // dropping the fence ahead of it would let a background pull
            // land between that write and this — the very interleaving
            // the fence exists to prevent. The queue survives this
            // ViewModel, and the fallback covers a queue already closed.
            val queued = publisher.afterQueuedWrites {
                fence.leave(bookId)
                if (com.chmouel.liseur.data.bookorbit.BookOrbitPositionSync.AUTOMATIC_SYNC_ENABLED &&
                    openedBookOrbit != null && closingPull == null && !choicePending
                ) requestBookSync(bookId)
                if (closingPull != null && closingEpub != null) {
                    CoroutineScope(Dispatchers.IO).launch {
                        try {
                            adoptClosedBookOrbit(closingPull, closingEpub, cfis, agreement, files)
                        } finally {
                            releaseEpubs()
                        }
                    }
                } else {
                    releaseEpubs()
                }
            }
            if (!queued) {
                CoroutineScope(Dispatchers.Default).launch { fence.leave(bookId) }
                releaseEpubs()
            }
        }
        // The publication and the closing work outlast this ViewModel
        // while the book is still being read aloud.
        if (handle != null) handle.release(close) else close()
    }

    /** A place to return to after a jump, and the page it was on. */
    data class JumpBack(
        val locator: Locator,
        val position: Int?,
        val fromSync: Boolean = false,
        val excerpt: String? = null,
        val remoteAt: Long? = null,
        val confidence: ResumeConfidence = ResumeConfidence.EXACT,
        val resumePosition: Int? = null,
    )

    companion object {
        private const val JUMP_BACK_TIMEOUT_MS = 30_000L

        private suspend fun adoptClosedBookOrbit(
            offer: BookOrbitPullOffer,
            opened: BookOrbitOpenedEpub,
            cfis: BookOrbitCfiRepository?,
            agreement: BookOrbitPositionAgreementRepository?,
            downloads: BookDownloadRepository,
        ) {
            try {
                if (withTimeoutOrNull(OPEN_SYNC_TIMEOUT_MS) {
                    if (cfis?.originalDocument(opened, offer.href, downloads::fileFor) == null) {
                        Log.w("bookorbit-position", "The verified original EPUB is no longer available")
                        return@withTimeoutOrNull false
                    }
                    agreement?.adoptVerifiedClosed(offer)
                } == null) Log.w("bookorbit-position", "Timed out adopting the verified closed-book place")
            } catch (error: CancellationException) {
                throw error
            } catch (error: IOException) {
                Log.w("bookorbit-position", "Could not adopt the verified closed-book place", error)
            } catch (error: BookOrbitEpubPackage.ParseException) {
                Log.w("bookorbit-position", "The original EPUB changed before adoption", error)
            }
        }

        /**
         * How long opening a book will wait to hear where it was left
         * elsewhere. Long enough for a server on the same network, short
         * enough that a server which is not answering is not felt as the
         * app hanging.
         */
        private const val OPEN_SYNC_TIMEOUT_MS = 2_500L
        private const val CHOICE_SYNC_TIMEOUT_MS = 15_000L

        /**
         * Enough hits that no real search runs out, few enough that a
         * one-letter query on a long book does not fill memory.
         */
        private const val MAX_SEARCH_HITS = 500

        fun factory(
            bookUrl: AbsoluteUrl,
            bookId: String,
            openAt: String? = null,
            listening: ListeningRequest? = null,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val application = checkNotNull(this[APPLICATION_KEY])
                val container = application.container
                ReaderViewModel(
                    bookUrl = bookUrl,
                    bookId = bookId,
                    openAt = openAt,
                    assetRetriever = container.assetRetriever,
                    publicationOpener = container.publicationOpener,
                    progressDao = container.database.readingProgressDao(),
                    bookDao = container.database.bookDao(),
                    annotationDao = container.database.annotationDao(),
                    typographyDao = container.database.typographyDao(),
                    bookScreenDao = container.database.bookScreenDao(),
                    readingModeDao = container.database.bookReadingModeDao(),
                    library = container.libraryRepository,
                    prefsRepo = container.readerPreferences,
                    readingPace = container.readingPace,
                    positionSync = container.positionSync,
                    appSettings = container.appSettings,
                    positionPublisher = container.readingPositions,
                    downloads = container.bookDownloads,
                    seriesExtras = container.seriesExtras,
                    remoteAccount = container.remoteAccount,
                    bookOrbitCfis = container.bookOrbitCfis,
                    bookOrbitAnnotationSync = container.bookOrbitAnnotationSync,
                    bookOrbitProgress = container.bookOrbitProgress,
                    bookOrbitAgreement = container.bookOrbitAgreement,
                    bookOrbitExchange = container.bookOrbitExchange,
                    userFonts = container.userFonts,
                    sessionManager = container.readingSessions,
                    requestBookSync = container::requestBookSync,
                    refreshSpotifyOnOpen = if (SPOTIFY_ENABLED) container.liseurSync::refreshSpotifyOnOpen else { _ -> },
                    openBookHandles = container.openBookHandles,
                    editionContext = application,
                    usageReporting = container.usageReporting,
                    readAloud = container.readAloud,
                    pausedListening = container.pausedListening,
                    listening = listening,
                    pendingRemotePull = container.audioStorage::pendingRemotePull,
                )
            }
        }
    }
}

internal fun sameReadingOrderOccurrence(
    place: Locator,
    here: Locator,
    repeatsResource: (Locator) -> Boolean,
): Boolean {
    val placeResource = ResourceAddress.canonicalPath(place.href.toString()) ?: return false
    val hereResource = ResourceAddress.canonicalPath(here.href.toString()) ?: return false
    return placeResource == hereResource && !repeatsResource(place)
}
