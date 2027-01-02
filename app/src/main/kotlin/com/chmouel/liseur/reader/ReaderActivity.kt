package com.chmouel.liseur.reader

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.media.AudioManager
import android.view.KeyEvent
import android.widget.Toast
import java.util.concurrent.atomic.AtomicBoolean
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import com.chmouel.liseur.domain.MetadataSource
import com.chmouel.liseur.domain.resolveMetadata
import com.chmouel.liseur.companion.CharacterPane
import com.chmouel.liseur.companion.CompanionSettingsScreen
import com.chmouel.liseur.companion.CompanionViewModel
import com.chmouel.liseur.companion.CodexViewModel
import com.chmouel.liseur.companion.StoryActions
import com.chmouel.liseur.companion.codexViews
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.ui.settings.AppLocales
import com.chmouel.liseur.providers.ServicesScreen
import androidx.core.net.toUri
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.chmouel.liseur.reader.chrome.BookSyncDialog
import com.chmouel.liseur.reader.chrome.ExternalLinkDialog
import com.chmouel.liseur.reader.chrome.PageTurner
import com.chmouel.liseur.reader.chrome.effectiveFor
import com.chmouel.liseur.reader.chrome.rememberReaderFoldPosture
import androidx.lifecycle.lifecycleScope
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.data.db.Book
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.chmouel.liseur.data.library.openableUri
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.data.settings.UploadPolicy
import com.chmouel.liseur.data.settings.VolumeKeyMode
import com.chmouel.liseur.data.settings.readingCssFor
import com.chmouel.liseur.reader.footnotes.SameDocumentClicks
import com.chmouel.liseur.reader.footnotes.sameDocumentDestination
import com.chmouel.liseur.ui.reading.FineTypographyActions
import com.chmouel.liseur.ui.reading.rememberCurrentMinutesOfDay
import org.readium.r2.shared.publication.Layout
import org.readium.r2.shared.publication.ReadingProgression as PublicationReadingProgression
import com.chmouel.liseur.ui.UploadBookOfferDialog
import com.chmouel.liseur.ui.launch.LaunchRequests
import com.chmouel.liseur.ui.library.UploadDecision
import com.chmouel.liseur.ui.library.UploadDestination
import com.chmouel.liseur.ui.library.notOffered
import com.chmouel.liseur.ui.library.uploadDestination
import com.chmouel.liseur.ui.library.uploadOnOpen
import com.chmouel.liseur.ui.theme.LiseurTheme
import com.chmouel.liseur.ui.theme.SystemBarIcons
import com.chmouel.liseur.ui.theme.appAccent
import com.chmouel.liseur.ui.theme.isDark
import com.chmouel.liseur.ui.theme.loadingAccentOn
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.shared.ExperimentalReadiumApi
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.WidthClass
import com.chmouel.liseur.ui.widthClass
import com.chmouel.liseur.ui.ProvideEInk
import com.chmouel.liseur.ui.isEInkDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.toAbsoluteUrl

class ReaderActivity : FragmentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppLocales.overrideConfiguration(newBase)?.let(::applyOverrideConfiguration)
    }

    private var navigator: EpubNavigatorFragment? = null
    private var pageTurner: PageTurner? = null
    private var chromeVisible = false
    private var focusReadingActive = false

    /**
     * Read once and kept: the key handler runs on every press, and reading
     * it from DataStore there would be both slow and pointlessly async.
     */
    private var volumeKeyMode = VolumeKeyMode.Default

    /**
     * Whether a book is being read aloud, playing or paused. The volume
     * keys then set how loud it reads instead of turning pages.
     */
    private var readingAloud = false

    private val volumeKeysPage: Boolean
        get() = volumeKeyMode != VolumeKeyMode.OFF && !readingAloud

    private val viewModel: ReaderViewModel by viewModels {
        val open = checkNotNull(target)
        ReaderViewModel.factory(open.url, open.id, open.at, listening = open.listening)
    }

    private val companionViewModel: CompanionViewModel by viewModels {
        CompanionViewModel.factory(checkNotNull(target).id)
    }

    private val codexViewModel: CodexViewModel by viewModels {
        CodexViewModel.factory(checkNotNull(target).id)
    }

    /**
     * The book to open and the name its reading is filed under.
     *
     * Not always the URI the intent carried: a book handed over by
     * another app is shelved first, and may end up being read from the
     * copy that put it in the library. Resolving before the view model
     * exists is what keeps the reader's place attached to the shelf
     * entry — filing the book afterwards would strand the position
     * under a URI the library knows nothing about.
     */
    private data class OpenTarget(
        val url: AbsoluteUrl,
        val id: String,
        val at: String? = null,
        val listening: ListeningRequest? = null,
        val editAnnotationId: String? = null,
    )

    private var target by mutableStateOf<OpenTarget?>(null)

    /** A just-shelved book waiting for the reader to answer for it. */
    private var pendingOffer by mutableStateOf<Book?>(null)

    /** Where [pendingOffer] was asked about, so a later yes goes there or nowhere. */
    private var offerDestination: UploadDestination? = null

    /** The title of a book on its way up, while the note about it shows. */
    private var sendingNote by mutableStateOf<String?>(null)

    /** A link out of the book, waiting for the reader to allow it. */
    private var pendingExternalLink by mutableStateOf<AbsoluteUrl?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // The Publication doesn't survive process death, so saved navigator
        // fragment state can't be restored; drop it and reopen the book at
        // the persisted locator instead. Rotation is handled without
        // recreation via android:configChanges.
        super.onCreate(null)
        if (savedInstanceState == null) LaunchRequests.shared.supersede()
        val unsupportedShown = AtomicBoolean(false)
        supportFragmentManager.registerFragmentLifecycleCallbacks(
            UnservableRequests {
                if (unsupportedShown.compareAndSet(false, true)) {
                    runOnUiThread {
                        Toast.makeText(this, R.string.reader_unsupported_resource, Toast.LENGTH_LONG).show()
                    }
                }
            },
            true,
        )

        val fromLibrary = intent.getStringExtra(EXTRA_URL)
        val incoming = fromLibrary?.toUri() ?: intent.data
        val url = incoming?.toAbsoluteUrl()
        if (incoming == null || url == null) {
            finish()
            return
        }

        if (fromLibrary != null) {
            target = OpenTarget(
                url,
                intent.getStringExtra(EXTRA_ID) ?: url.toString(),
                // Only on a fresh open: after recreation the reader's own place wins.
                intent.getStringExtra(EXTRA_AT).takeIf { savedInstanceState == null },
                listeningRequest(intent, savedInstanceState == null, container.resumeListeningToken),
                intent.getStringExtra(EXTRA_EDIT_ANNOTATION_ID).takeIf { savedInstanceState == null },
            )
        } else {
            // Handed over by another app. Shelve it, then read the copy
            // the library settled on. If that cannot be done the book is
            // still opened from where it came: failing to file a book is
            // no reason to refuse to show it.
            lifecycleScope.launch {
                val shelved = container.libraryRepository.importExternalBook(incoming)
                val openable = shelved?.openableUri()?.toUri()?.toAbsoluteUrl()
                target = if (shelved != null) {
                    // Where the bytes are and what the reading is filed
                    // under are two questions. The library knowing this
                    // book settles the second one on its own: even a row
                    // with nothing openable behind it is still where this
                    // book's place, marks and time live, and reading it
                    // from the URI the sender handed over is no reason to
                    // start a second history under a URL no row has.
                    OpenTarget(openable ?: url, shelved.url)
                } else {
                    OpenTarget(url, url.toString())
                }
                // onResume has already come and gone with no book to
                // start, so the reader has to be started here instead.
                // Only when it is genuinely in front: any later resume
                // finds a settled target and does this itself, and the
                // recorder counts resumes rather than tolerating them.
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    viewModel.onReaderResumed()
                }
                if (shelved != null) decideUpload(shelved)
            }
        }

        enableEdgeToEdge()
        // Reading is what the app should come back to next time it opens.
        lifecycleScope.launch { container.sessionState.setLeftFromReader(true) }
        lifecycleScope.launch {
            container.appSettings.settings.collect { volumeKeyMode = it.volumeKeyMode }
        }
        lifecycleScope.launch {
            container.appSettings.settings.map { it.readerOrientation.requested }.distinctUntilChanged().collect {
                requestedOrientation = it
            }
        }
        lifecycleScope.launch {
            container.readAloud.session.map { it != null }.distinctUntilChanged().collect {
                readingAloud = it
                // Paused, nothing is playing, so the keys would otherwise set the ringer.
                volumeControlStream = if (it) AudioManager.STREAM_MUSIC else AudioManager.USE_DEFAULT_STREAM_TYPE
            }
        }
        setContent {
            val appSettings by container.appSettings.settings.collectAsState(initial = null)
            val readerPrefs by container.readerPreferences.prefs
                .collectAsStateWithLifecycle(initialValue = null)
            val settings = appSettings ?: AppSettings()
            val appIsDark = settings.themeMode.isDark()
            val eInkDevice = remember { isEInkDevice(packageManager) }
            val nowMinutes = rememberCurrentMinutesOfDay(readerPrefs?.autoNightMode == true)
            val readingPage = if (appSettings == null) {
                null
            } else {
                readerPrefs?.resolveTheme(
                    appIsDark = appIsDark,
                    nowMinutes = nowMinutes,
                    eInk = settings.eInkMode.resolve(eInkDevice),
                )
            }
            SystemBarIcons(dark = readingPage?.isDarkPage ?: appIsDark)
            LaunchedEffect(readingPage?.isDarkPage) { readingPage?.let(::showPagesAs) }
            ProvideEInk(settings.eInkMode) {
                LiseurTheme(
                    darkTheme = appIsDark,
                    dynamicColor = settings.dynamicColor,
                    eInk = LocalEInk.current,
                    colorEInk = settings.colorEInk,
                    readingPage = readingPage,
                    customAccent = readerPrefs?.customAccent,
                ) {
                    // One rule for both spinners below. They are the same
                    // wait seen from either side of the preferences
                    // landing, and answering it differently on each side is
                    // what turned one spinner from aquamarine to gold.
                    val loadingAccent = loadingAccent(
                        page = readingPage,
                        eInk = LocalEInk.current,
                        colorEInk = settings.colorEInk,
                        dynamicColor = settings.dynamicColor,
                    )
                    // Nothing may touch the view model until the book has a
                    // name, because building it is what fixes that name —
                    // nor until the page has a colour, or the first frame of
                    // the book is drawn in the wrong one.
                    if (target == null || readingPage == null) {
                        ReaderLoadingScreen(loadingAccent)
                        return@LiseurTheme
                    }
                    val state by viewModel.state.collectAsStateWithLifecycle()
                    // Hosted above the loading state so a question or a note
                    // about a manual sync can show over whatever screen the
                    // reader is on.
                    val bookSync by viewModel.bookSync.collectAsStateWithLifecycle()
                    BookSyncDialog(
                        state = bookSync,
                        onResolve = viewModel::resolveBookSync,
                        onDismiss = viewModel::dismissBookSync,
                        onFurthest = viewModel::resolveFurthest,
                        onForgetFurthest = viewModel::forgetFurthest,
                    )
                    var editionAsk by rememberSaveable { mutableStateOf<String?>(null) }
                    var editionAskPushes by rememberSaveable { mutableStateOf(false) }
                    val requestEdition: (String, Boolean) -> Unit = remember {
                        { bookUrl, push ->
                            editionAsk = bookUrl
                            editionAskPushes = push
                        }
                    }
                    val trackerPush = container.readingTracker.rememberReaderPushAction(
                        bookUrl = checkNotNull(target).id,
                        savePlace = viewModel::savePlaceNow,
                        requestEdition = requestEdition,
                    )
                    var pendingTrackerPush by remember { mutableStateOf(false) }
                    var sawServerSyncActive by remember { mutableStateOf(false) }
                    val latestTrackerPush by rememberUpdatedState(trackerPush)
                    LaunchedEffect(bookSync, pendingTrackerPush) {
                        if (!pendingTrackerPush) {
                            sawServerSyncActive = false
                            return@LaunchedEffect
                        }
                        val currentSync = bookSync
                        if (currentSync is ReaderViewModel.BookSync.Note &&
                            currentSync.messageRes == R.string.reader_position_not_saved
                        ) {
                            pendingTrackerPush = false
                            sawServerSyncActive = false
                        } else if (currentSync != ReaderViewModel.BookSync.Idle) {
                            sawServerSyncActive = true
                        } else if (sawServerSyncActive) {
                            pendingTrackerPush = false
                            sawServerSyncActive = false
                            // Server sync already saved or adopted the winning position;
                            // push it directly instead of re-capturing the WebView before
                            // any queued jump finishes.
                            latestTrackerPush?.invoke(false)
                        }
                    }
                    val storedDescription by remember(target?.id) {
                        container.database.bookMetadataDao().observe(checkNotNull(target).id).map { rows ->
                            rows
                                .mapNotNull { row -> MetadataSource.of(row.source)?.let { it to row.toSnapshot() } }
                                .toMap()
                                .let(::resolveMetadata)
                                ?.description
                        }
                    }.collectAsStateWithLifecycle(initialValue = null)
                    container.readingTracker.ReaderEditionPicker(
                        ask = editionAsk,
                        pushes = editionAskPushes,
                        onDone = {
                            editionAsk = null
                            editionAskPushes = false
                        },
                        savePlace = viewModel::savePlaceNow,
                    )
                    // Only over a book that is actually on screen. Asked
                    // during the spinner it would be a question about a
                    // book the reader has not seen yet.
                    if (state is ReaderViewModel.UiState.Ready) {
                        pendingOffer?.let { book ->
                            UploadBookOfferDialog(
                                title = book.title,
                                onSend = { sendUp(book, offerDestination); pendingOffer = null },
                                onAlways = { sendUpAlways(book); pendingOffer = null },
                                onDismiss = { declineUpload(book); pendingOffer = null },
                            )
                        }
                    }
                    Box(Modifier.fillMaxSize()) {
                        when (val s = state) {
                            ReaderViewModel.UiState.Loading ->
                                ReaderLoadingScreen(loadingAccent)

                            is ReaderViewModel.UiState.Failure ->
                                ReaderErrorScreen(
                                    message = s.messageRes?.let { stringResource(it) } ?: s.message,
                                    onBack = ::finish,
                                )

                            is ReaderViewModel.UiState.Ready -> {
                                // The factory must be installed before AndroidFragment
                                // instantiates the navigator, hence remember {} and
                                // not SideEffect {}.
                                //
                                // Column count is baked into the ReadiumCSS
                                // properties the navigator is built with, so it is
                                // also a key: changing it rebuilds the factory here
                                // and ReaderScreen rebuilds the fragment, which
                                // reopens at lastLocator so the reader stays put.
                                // Rotating a tablet into a narrow window is the
                                // same event, which is why the width goes through
                                // effectiveFor() rather than being read once.
                                //
                                // Scrolling is a key for the same reason: whether
                                // page turns are disabled is fixed when the
                                // navigator is configured, and turning scrolling on
                                // has to take the sideways chapter jumps with it.
                                val prefs by viewModel.prefs.collectAsStateWithLifecycle()
                                // The activity's answer, not a second one: the
                                // scheme the chrome is painted in and the page
                                // it sits on have to be the same theme.
                                val readingTheme = readingPage
                                val scrollMode by viewModel.scrollMode.collectAsStateWithLifecycle()
                                val foldPosture = rememberReaderFoldPosture()
                                val columnMode = prefs.columnMode.effectiveFor(widthClass(), foldPosture)
                                // A third key, for the same reason as the
                                // other two: a font family is declared when
                                // the navigator is configured, so a font
                                // imported while the book is open only
                                // reaches the page if the fragment is built
                                // again. The ids in order are the whole of
                                // what the declarations depend on.
                                val importedFonts by viewModel.importedFonts
                                    .collectAsStateWithLifecycle()
                                val fontKey = importedFonts.joinToString(",") { it.id }
                                val session by container.readAloud.session.collectAsStateWithLifecycle()
                                val listening = session?.takeIf { it.bookId == target?.id }
                                // Listen only removes the navigator. Rebuild at the latest page on return.
                                val audioOnly = listening?.player?.presentation?.fullScreen == true
                                // Read once, here, alongside the factory that is
                                // built from it, and handed to the screen as the
                                // point this navigator is being restored to.
                                // Reading it again later would not give the same
                                // answer: onLocatorChanged assigns lastLocator
                                // before it decides whether the position persists,
                                // so the navigator's own opening emissions move it.
                                val restoreTarget = remember(
                                    audioOnly,
                                    s.navigatorFactory,
                                    columnMode,
                                    scrollMode,
                                    fontKey,
                                ) {
                                    if (s.bookOrbitChoicePending || s.bookOrbitFallback != null) s.initialLocator
                                    else viewModel.lastLocator ?: s.initialLocator
                                }
                                // Every move the reader is sent on, counted
                                // where both the screen and the link listener
                                // below can say so. A tapped link is a jump
                                // like any other, and a layout change settling
                                // over it takes the reader back off the page
                                // they asked for. See IssuedMoves.
                                val moves = remember { IssuedMoves() }
                                // Every tapped link, whichever door it
                                // came in by, becomes its effect here: the
                                // navigator listener hands over what
                                // Readium recognised, the page script's
                                // bridge hands over the same-document
                                // anchors nothing else sees, and both meet
                                // in LinkTaps. The way back is announced
                                // only once the navigation accepts it — see
                                // followLink.
                                val linkTaps = remember(s.publication) {
                                    LinkTaps(
                                        scope = lifecycleScope,
                                        moves = moves,
                                        noteAt = viewModel::noteAt,
                                        onFootnote = { html, link, origin ->
                                            viewModel.showFootnote(html, link, origin)
                                        },
                                        onFollow = { link, origin ->
                                            navigator?.let { nav ->
                                                followLink(
                                                    link = link,
                                                    from = origin.place,
                                                    moves = moves,
                                                    nowMs = { SystemClock.elapsedRealtime() },
                                                    currentPlace = { nav.currentLocator.value },
                                                    destinationOf = {
                                                        s.publication.locatorFromLink(it)?.destination()
                                                    },
                                                    go = { nav.goIfShown(it) },
                                                    onJump = { from, mayFallbackToPublishedPlace ->
                                                        moves.readerNavigated()
                                                        viewModel.onJump(from, mayFallbackToPublishedPlace)
                                                    },
                                                    mayFallbackToPublishedPlace =
                                                        origin.mayFallbackToPublishedPlace,
                                                )
                                            }
                                        },
                                    )
                                }
                                // Click tokens shared between the page
                                // script's bridge and the reader screen's
                                // decoration listeners, so one tap cannot
                                // both open an annotation sheet and
                                // navigate.
                                val linkClicks = remember { SameDocumentClicks() }
                                // Kept as a value rather than computed
                                // inline, because ReaderScreen has to know
                                // exactly what this navigator was built
                                // with to tell an already-rendered
                                // preference from one still to submit.
                                // The same classification ReaderScreen
                                // makes, from the same publication:
                                // whether this book's stylesheet can
                                // honour the fine typography settings
                                // decides whether they are worth
                                // switching advanced styles on for, and
                                // the answer has to be the same in the
                                // preferences the navigator is built
                                // with as in the ones submitted later,
                                // or the book reflows once for nothing
                                // the moment it opens.
                                val reflowable = s.publication.metadata.layout != Layout.FIXED
                                val readingCss = remember(s.publication) {
                                    readingCssFor(
                                        reflowable = reflowable,
                                        language = s.publication.metadata.language?.code,
                                        metadataRtl =
                                            when (s.publication.metadata.readingProgression) {
                                                PublicationReadingProgression.RTL -> true
                                                PublicationReadingProgression.LTR -> false
                                                null -> null
                                            },
                                    )
                                }
                                val initialPreferences = remember(
                                    s.navigatorFactory,
                                    columnMode,
                                    scrollMode,
                                    fontKey,
                                    readingCss,
                                ) {
                                    prefs.toEpubPreferences(
                                        theme = readingTheme,
                                        columnMode = columnMode,
                                        scroll = scrollMode,
                                        css = readingCss,
                                    )
                                }
                                remember(
                                    s.navigatorFactory,
                                    columnMode,
                                    scrollMode,
                                    reflowable,
                                    fontKey,
                                    audioOnly,
                                ) {
                                    s.navigatorFactory.createFragmentFactory(
                                        initialLocator = restoreTarget,
                                        initialPreferences = initialPreferences,
                                        // Without a listener the navigator answers
                                        // every link the same way — go there — and
                                        // a footnote costs the reader their page.
                                        listener = ReaderNavigatorListener(
                                            linkTaps = linkTaps,
                                            onExternal = { pendingExternalLink = it },
                                        ),
                                        configuration = epubNavigatorConfiguration(
                                            columnMode = columnMode,
                                            scroll = scrollMode,
                                            reflowable = reflowable,
                                            userFonts = importedFonts,
                                            onTextSelected = viewModel::onTextSelected,
                                            onSelectionCleared = viewModel::onSelectionCleared,
                                            clicks = linkClicks,
                                            onSameDocumentLink = { resource, fragment ->
                                                val nav = navigator
                                                val href = resource.url()
                                                    .removeFragment().toString()
                                                // Best-effort staleness gate: the
                                                // navigator's published position
                                                // is documented to lag the shown
                                                // resource, and refusing is the
                                                // safe side — the same window
                                                // Readium's own async door has.
                                                // Defense in depth on the way in:
                                                // the payload is fragment-only and
                                                // resource-bound by construction,
                                                // and the publication says so
                                                // again before anything moves.
                                                val link = sameDocumentDestination(resource, fragment)
                                                if (nav != null && link != null &&
                                                    nav.currentLocator.value.href.toString() == href &&
                                                    s.publication.locatorFromLink(link) != null
                                                ) {
                                                    linkTaps.fromBridge(link, href)
                                                }
                                            },
                                        ),
                                    ).also { supportFragmentManager.fragmentFactory = it }
                                }
                                pendingExternalLink?.let { link ->
                                    ExternalLinkDialog(
                                        url = link.toString(),
                                        host = link.host ?: link.toString(),
                                        onOpen = { openExternally(it); pendingExternalLink = null },
                                        onDismiss = { pendingExternalLink = null },
                                    )
                                }
                                LaunchedEffect(viewModel) {
                                    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                                        viewModel.pendingOpen.collect { next ->
                                            if (next == null) return@collect
                                            val url = (next.availability as? NextVolumeAvailability.Ready)
                                                ?.fileUrl ?: return@collect
                                            viewModel.consumeOpenNext()
                                            startActivity(
                                                intent(this@ReaderActivity, url, next.id),
                                            )
                                            finish()
                                        }
                                    }
                                }
                                val companion = remember(s.publication) {
                                    companionViewModel.attach(s.publication)
                                    codexViewModel.attach(s.publication)
                                    readerCompanion()
                                }
                                LaunchedEffect(viewModel, companionViewModel) {
                                    viewModel.onPlaceShown = companionViewModel::shown
                                    viewModel.peek.map { it?.origin }.distinctUntilChanged()
                                        .collect(companionViewModel::peeking)
                                }
                                ReaderScreen(
                                    editionLanguage = viewModel.readingLanguage,
                                    googleCredit = viewModel.googleCredit,
                                    publication = s.publication,
                                    displayAuthors = s.displayAuthors,
                                    restoreTarget = restoreTarget,
                                    fontKey = fontKey,
                                    initialPreferences = initialPreferences,
                                    moves = moves,
                                    linkTaps = linkTaps,
                                    linkClicks = linkClicks,
                                    prefsFlow = viewModel.prefs,
                                    readingTheme = readingTheme,
                                    typographyIsOwnFlow = viewModel.typographyIsOwn,
                                    progressFlow = viewModel.progress,
                                    jumpBackFlow = viewModel.jumpBack,
                                    catchUpFlow = viewModel.catchUp,
                                    continuationFlow = viewModel.continuation,
                                    currentBookFlow = viewModel.currentBook,
                                    storedDescription = storedDescription,
                                    onContinueNext = viewModel::onContinueNext,
                                    onReachedEndpaper = viewModel::onReachedEndpaper,
                                    onLeftEndpaper = viewModel::onLeftEndpaper,
                                    onLocatorChanged = { locator, event ->
                                        viewModel.onLocatorChanged(locator, event)
                                    },
                                    onVerifiedLocatorChanged = { locator, event, candidate ->
                                        viewModel.onLocatorChanged(locator, event, candidate)
                                    },
                                    openedBookOrbit = s.openedBookOrbit,
                                    bookOrbitFallback = s.bookOrbitFallback
                                        ?.takeIf {
                                            s.bookOrbitChoicePending || restoreTarget == s.initialLocator
                                        },
                                    onBookOrbitOpeningVerified = viewModel::onBookOrbitOpeningVerified,
                                    onBookOrbitOpeningFailed = viewModel::onBookOrbitOpeningFailed,
                                    checkBookOrbitContext = container.bookOrbitCfis::check,
                                    originalBookOrbitDocument = { opened, href ->
                                        container.bookOrbitCfis.originalDocument(
                                            opened, href, container.bookDownloads::fileFor,
                                        )
                                    },
                                    onNavigatorChanged = {
                                        if (it == null && navigator != null) {
                                            viewModel.onBookOrbitNavigatorLost()
                                        }
                                        navigator = it
                                    },
                                    keepScreenOnFlow = viewModel.keepScreenOn,
                                    onKeepScreenOnChanged = viewModel::setKeepScreenOn,
                                    footerTapFlow = viewModel.footerTap,
                                    scrollModeFlow = viewModel.scrollMode,
                                    onScrollModeChanged = viewModel::setScrollMode,
                                    onScrollingChanged = viewModel::onScrollingChanged,
                                    tapLayoutFlow = viewModel.tapLayout,
                                    pinchToResizeFlow = viewModel.pinchToResize,
                                    screenHandlingFlow = viewModel.screenHandling,
                                    onEdgeBrightnessChanged = { viewModel.setEdgeBrightness(it) },
                                    selectionActionLayoutFlow = viewModel.selectionActionLayout,
                                    onSelectionActionLayoutChanged = viewModel::updateSelectionActionLayout,
                                    highlightPaletteFlow = viewModel.highlightPalette,
                                    onHighlightTintToggled =
                                        viewModel::toggleHighlightTint,
                                    onHighlightDefaultTintChanged =
                                        viewModel::setHighlightDefaultTint,
                                    // Dialogs of this activity's own,
                                    // drawn over the reader. The page
                                    // must not carry on scrolling under
                                    // a question nobody has answered.
                                    blockedByDialog = pendingExternalLink != null ||
                                        pendingOffer != null ||
                                        bookSync !is ReaderViewModel.BookSync.Idle,
                                    onPageTurnerChanged = { pageTurner = it },
                                    onChromeVisibleChanged = { chromeVisible = it },
                                    onFocusReadingActiveChanged = { focusReadingActive = it },
                                    focusReadingStateFlow = viewModel.focusReadingState,
                                    onFocusReadingAction = remember {
                                        ReaderFocusReadingActions(
                                            start = viewModel::startFocusReading,
                                            stop = viewModel::stopFocusReading,
                                            step = viewModel::stepFocusReading,
                                            play = viewModel::playFocusReading,
                                            pause = viewModel::pauseFocusReading,
                                            pauseForBackground = viewModel::pauseFocusReadingForBackground,
                                            setAutoAdvance = viewModel::setFocusReadingAutoAdvance,
                                            stepWpm = viewModel::stepFocusReadingWpm,
                                        )
                                    },
                                    onPrefsAction = remember {
                                        ReaderPrefsActions(
                                            setFont = viewModel::setFont,
                                            setFontSize = viewModel::setFontSize,
                                            setTheme = viewModel::setTheme,
                                            setLightTheme = viewModel::setLightTheme,
                                            setDarkTheme = viewModel::setDarkTheme,
                                            setAutoNightMode = viewModel::setAutoNightMode,
                                            setNightSchedule = viewModel::setNightSchedule,
                                            setCustomAccent = viewModel::setCustomAccent,
                                            setDimImagesInDark = viewModel::setDimImagesInDark,
                                            setLineHeight = viewModel::setLineHeight,
                                            setPageMargins = viewModel::setPageMargins,
                                            setTopMargin = viewModel::setTopMargin,
                                            setBottomMargin = viewModel::setBottomMargin,
                                            setVerticalMargins = viewModel::setVerticalMargins,
                                            setSyncVerticalMargins = viewModel::setSyncVerticalMargins,
                                            setBrightness = viewModel::setBrightness,
                                            commitBrightness = viewModel::commitBrightness,
                                            setBrightnessTimeout = viewModel::setBrightnessTimeout,
                                            expireBrightnessIfNeeded = viewModel::expireBrightnessIfNeeded,
                                            setPageTurnStyle = viewModel::setPageTurnStyle,
                                            setColumnMode = viewModel::setColumnMode,
                                            setAutoScrollSpeed = viewModel::setAutoScrollSpeed,
                                            nudgeAutoScrollSpeed = { viewModel.nudgeAutoScrollSpeed(it) },
                                            setTypographyIsOwn = viewModel::setTypographyIsOwn,
                                            setReaderOrientation = { viewModel.setReaderOrientation(it) },
                                            fineTypography = FineTypographyActions(
                                                onTextAlignChanged = viewModel::setTextAlign,
                                                onHyphensChanged = viewModel::setHyphens,
                                                onFontWeightChanged = viewModel::setFontWeight,
                                                onLetterSpacingChanged = viewModel::setLetterSpacing,
                                                onWordSpacingChanged = viewModel::setWordSpacing,
                                                onParagraphSpacingChanged =
                                                    viewModel::setParagraphSpacing,
                                            ),
                                        )
                                    },
                                    onProgressAction = remember {
                                        ReaderProgressActions(
                                            cycleFooterMode = viewModel::cycleFooterMode,
                                            setFooterMode = viewModel::setFooterMode,
                                            cycleFooterField = viewModel::cycleFooterField,
                                            setFooterField = viewModel::setFooterField,
                                            jumpFrom = viewModel::onJump,
                                            dismissJumpBack = viewModel::dismissJumpBack,
                                            takeJumpBack = viewModel::takeJumpBack,
                                            acceptCatchUp = viewModel::acceptCatchUp,
                                            dismissCatchUp = viewModel::dismissCatchUp,
                                            chapterTicks = viewModel::chapterTicks,
                                            chapterTitleAtPosition = viewModel::chapterTitleAtPosition,
                                            positionAtProgression = viewModel::positionAtProgression,
                                            locatorAtPosition = viewModel::locatorAtPosition,
                                            namedChapters = viewModel::namedChapters,
                                            positionNow = { viewModel.progress.value?.position },
                                            goToQuestions = viewModel::goToQuestions,
                                            locatorAtOrBeforeProgression =
                                                viewModel::locatorAtOrBeforeProgression,
                                            resourceTargetFor = viewModel::resourceTargetFor,
                                            prepareLocator = viewModel::prepareLocator,
                                            onApproximateResume = viewModel::onApproximateResume,
                                        )
                                    },
                                    annotationsFlow = viewModel.annotations,
                                    searchFlow = viewModel.search,
                                    bookmarkedFlow = viewModel.bookmarked,
                                    selectionEvents = viewModel.selectionEvents,
                                    onSelectionDismissed = viewModel::onSelectionCleared,
                                    eInkDisplay = container.eInkDisplay,
                                    vendorRefresh = settings.vendorRefresh,
                                    onAnnotationAction = remember {
                                        ReaderAnnotationActions(
                                            pinnedBookmarkId = viewModel.pinnedBookmarkId,
                                            togglePin = viewModel::toggleBookmarkPin,
                                            pinnedTarget = viewModel::pinnedBookmarkTarget,
                                            highlight = viewModel::highlight,
                                            pushAnnotationToBookOrbit = viewModel::pushAnnotationToBookOrbit,
                                            addNote = viewModel::addNote,
                                            saveBookNote = viewModel::saveBookNote,
                                            toggleBookmark = viewModel::toggleBookmark,
                                            bookmarkSpoken = viewModel::bookmarkSpoken,
                                            remove = viewModel::remove,
                                            notebookMarkdown = viewModel::notebookMarkdown,
                                        )
                                    },
                                    onSearchAction = remember {
                                        ReaderSearchActions(
                                            search = viewModel::search,
                                            clear = viewModel::clearSearch,
                                        )
                                    },
                                    syncableFlow = viewModel.syncable,
                                    dictionaryFlow = viewModel.dictionary,
                                    onEnableDictionary = viewModel::enableDictionary,
                                    footnoteFlow = viewModel.footnote,
                                    onDismissFootnote = viewModel::dismissFootnote,
                                    onBookSyncAction = remember(trackerPush != null, s.syncedOpening) {
                                        ReaderBookSyncActions(
                                            goTo = viewModel.goTo,
                                            syncedOpening = s.syncedOpening,
                                            start = {
                                                if (latestTrackerPush != null) {
                                                    pendingTrackerPush = true
                                                }
                                                viewModel.syncThisBook()
                                            },
                                            registerCapture = { viewModel.preparePositionAction = it },
                                            requestEdition = requestEdition,
                                            trackerOnlySync = if (trackerPush != null) {
                                                { latestTrackerPush?.invoke(true) }
                                            } else {
                                                null
                                            },
                                        )
                                    },
                                    onBack = ::finish,
                                    listening = listening,
                                    readAloud = remember(viewModel) {
                                        val open = checkNotNull(target)
                                        ReaderReadAloud(
                                            feature = container.readAloud,
                                            bookId = open.id,
                                            start = { locator, translation ->
                                                viewModel.startReadAloud(
                                                    locator,
                                                    intent(this@ReaderActivity, open.url.toString(), open.id),
                                                    translation,
                                                )
                                            },
                                            awaitingCapture = viewModel::listenedPlaceAwaitingCapture,
                                            captured = { locator ->
                                                viewModel.listenedPlaceCaptured(locator)
                                                val playing = container.readAloud.session.value
                                                val recording = playing?.takeIf { it.bookId == open.id }?.audiobook?.recording
                                                if (recording != null) {
                                                    val json = viewModel.prepareLocator(locator).toJSON().toString()
                                                    container.readingPositions.afterQueuedWrites {
                                                        container.database.readingProgressDao().get(open.id)
                                                            ?.takeIf { it.locatorJson == json }
                                                            ?.let { container.audioStorage.captured(recording, it.positionRevision) }
                                                    }
                                                }
                                            },
                                            continueListening = {
                                                viewModel.continueListening(
                                                    intent(this@ReaderActivity, open.url.toString(), open.id),
                                                )
                                            },
                                            unblocked = viewModel.readAloudUnblocked,
                                            listeningRequest = open.listening,
                                            recordings = { container.recordings(open.id, playback = true) },
                                            restoreTime = { container.restoreRecording(open.id, it, viewModel.openingAudioPull) },
                                            resumeTime = container.audioStorage::resume,
                                            startRecording = { start ->
                                                viewModel.startRecording(start, intent(this@ReaderActivity, open.url.toString(), open.id))
                                            },
                                        )
                                    },
                                    translate = container.translate,
                                    pageTranslations = remember(target?.id) {
                                        container.pageTranslations(checkNotNull(target).id)
                                    },
                                    pageTranslationModes = remember(target?.id) {
                                        container.pageTranslationMode(checkNotNull(target).id)
                                    },
                                    onClearTranslations = { target?.let { container.clearBookTranslationsLater(it.id) } },
                                    bookUrl = target?.id,
                                    companion = companion,
                                    foldPosture = foldPosture,
                                    initialEditAnnotationId = target?.editAnnotationId,
                                    onInitialEditAnnotationHandled = {
                                        target = target?.copy(editAnnotationId = null)
                                    },
                                )
                            }
                        }

                        SendingNote(
                            // Only once the book is up. Raised while the
                            // spinner is still turning, the note spends
                            // its few seconds behind a loading screen and
                            // is gone by the time anyone could read it.
                            title = sendingNote.takeIf {
                                state is ReaderViewModel.UiState.Ready
                            },
                            onDone = { sendingNote = null },
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
    }

    /**
     * Sends a newly shelved book to the server when the reader has
     * asked for that to happen by itself.
     *
     * The library does the same for books that arrive while it is on
     * screen, but a reader who only ever opens books from a file manager
     * may not go there for days. The verdict comes from the one place
     * that holds it, so this cannot drift from what the shelf would do.
     */
    private suspend fun decideUpload(book: Book) {
        val policy = container.appSettings.settings.first().uploadPolicy
        val server = container.remoteAccount.current()
        val libraryTarget =
            if (server == null) container.librarySync.uploadTarget.first() else null
        val destination = uploadDestination(server, container.remoteRouter, libraryTarget)
        // Offer nothing a destination would refuse: for Drive that is a book it
        // already has, is already getting, owns, or was added before the last
        // time the reader answered.
        val refused =
            when (destination) {
                is UploadDestination.LibrarySync ->
                    destination.target.notOffered(listOf(book), container.librarySync::ownsBook)
                else -> emptySet()
            }
        when (
            uploadOnOpen(
                book = book,
                policy = policy,
                canUpload = destination != null,
                alreadyAnswered = container.uploadPrompts.wasAnswered(book.url),
                refused = refused,
            )
        ) {
            UploadDecision.SEND ->
                // Automatic consent carries the cutoff it was decided under, so a
                // picker answer landing meanwhile still decides these bytes.
                sendUp(book, destination, (destination as? UploadDestination.LibrarySync)?.target?.offerSince)
            // Held rather than shown: the reader tapped a book to read
            // it, so the book gets the screen first. The composition
            // raises this once the publication is actually up.
            UploadDecision.ASK -> {
                offerDestination = destination
                pendingOffer = book
            }
            UploadDecision.NOTHING -> Unit
        }
    }

    private fun readerCompanion() = ReaderCompanion(
        codex = codexViewModel,
        panel = companionViewModel.panel,
        peek = viewModel.peek,
        open = { selection, place, translated, note ->
            lifecycleScope.launch {
                // With a service, or with no scan to list mentions, the page opens
                // on the profile and asks at once; otherwise on the mentions, as
                // Codex alone always has. Both place the selection the same way.
                val pane = codexViews(companionViewModel.hasChoice(), codexViewModel.enabled.value).opening
                companionViewModel.close()
                codexViewModel.openCharacter(place, translated, selection, pane, note)
                if (pane == CharacterPane.PROFILE && codexViewModel.panel.value != null) companionViewModel.open(selection, place, translated, note)
            }
        },
        saveNote = { text, target ->
            viewModel.saveCompanionNote(text, target)
            Toast.makeText(this, R.string.companion_note_saved, Toast.LENGTH_SHORT).show()
        },
        ask = companionViewModel::ask,
        notes = companionViewModel::notes,
        pairNotes = companionViewModel::pairNotes,
        retry = companionViewModel::retry,
        cancel = companionViewModel::cancel,
        choose = companionViewModel::choose,
        close = companionViewModel::close,
        storyAvailable = companionViewModel.storyAvailable,
        choice = companionViewModel.choice,
        spokenChapter = companionViewModel::spokenChapter,
        recap = companionViewModel::recap,
        recaps = companionViewModel.recaps,
        story = companionViewModel.story,
        showStory = companionViewModel::showStory,
        hideStory = companionViewModel::hideStory,
        storyActions = StoryActions(
            allow = { companionViewModel.allowStory() },
            decline = { companionViewModel.declineStory() },
            summarize = { companionViewModel.summarizeChapter(it) },
            summarizeMissing = { companionViewModel.summarizeMissing() },
            write = { companionViewModel.writeStory() },
            stop = { companionViewModel.stopStory() },
            whereWasI = { companionViewModel.whereWasI() },
            stopWhereWasI = { companionViewModel.stopWhereWasI() },
            saveNote = { text ->
                viewModel.saveCompanionNote(text, null)
                Toast.makeText(this, R.string.companion_note_saved, Toast.LENGTH_SHORT).show()
            },
        ),
        startPeek = viewModel::startPeek,
        onUserTurn = viewModel::onUserTurn,
        onUserMovementConfirmed = viewModel::onUserMovementConfirmed,
        endPeek = viewModel::endPeek,
        returnFromPeek = viewModel::returnFromPeek,
        returnAccepted = viewModel::returnAccepted,
        returnArrived = viewModel::returnArrived,
        returnFailed = viewModel::returnFailed,
        showsPlace = viewModel::showsPlace,
        showsSameOccurrence = viewModel::showsSameOccurrence,
        recapsHere = companionViewModel.recapsHere,
        setRecapsHere = companionViewModel::setRecapsHere,
        settings = { back ->
            CompanionSettingsScreen(
                container.companionServer,
                container.companionStore,
                back,
                servicesPage = { leave -> ServicesScreen(container.serverConnections, container.serviceAccounts, leave) },
            )
        },
    )

    /**
     * Sends [book] up, either because the policy asks for it by itself
     * ([expectedOfferSince] is then the cutoff that decision was made
     * under) or because the reader asked for this book by hand (null).
     */
    private fun sendUp(book: Book, destination: UploadDestination?, expectedOfferSince: Long? = null) {
        when (destination) {
            // The worker drops the job if another account is connected by
            // the time it runs.
            is UploadDestination.Server -> {
                container.bookUploads.enqueue(book, accountKey = destination.accountKey)
                container.uploadPrompts.answer(book.url)
                noteSentUp(book)
            }
            is UploadDestination.LibrarySync ->
                // On the app scope: leaving the book while it is being
                // fingerprinted must not cancel the write that holds the
                // answer the reader just gave.
                container.launchAppWide {
                    val queued = container.librarySync.enqueueUploads(
                        destination.target.accountKey,
                        listOf(book),
                        expectedOfferSince,
                    )
                    if (book.url !in queued) return@launchAppWide
                    container.uploadPrompts.answer(book.url)
                    withContext(Dispatchers.Main) {
                        if (!isFinishing && !isDestroyed) noteSentUp(book)
                    }
                }
            null -> Unit
        }
    }

    private fun noteSentUp(book: Book) {
        // "Sending", not "sent": this is queued work that may wait for a
        // network and may retry, and the note should not claim an
        // arrival it has no way of knowing about.
        sendingNote = book.title
    }

    private fun sendUpAlways(book: Book) {
        lifecycleScope.launch {
            container.appSettings.setUploadPolicy(UploadPolicy.ALWAYS)
        }
        sendUp(book, offerDestination)
    }

    private fun declineUpload(book: Book) {
        container.uploadPrompts.answer(book.url)
    }

    /**
     * Hands a link in a book to whatever the phone uses for links.
     *
     * Only ever reached through the dialog that named the host, so this is
     * the reader's decision being carried out and not the app's. A phone with
     * nothing to open it with says so rather than doing nothing.
     */
    private fun openExternally(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(this, R.string.reader_external_link_failed, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onStart() {
        super.onStart()
        // A book is on screen: settings sync must not apply a pulled
        // font size or margin under it. Unconditional, so it always
        // pairs with onStop even when the activity is finishing.
        ReaderPresence.opened()
        // Coming back to a reader skips the library, which resumes paused jobs too.
        lifecycleScope.launch { container.resumeWholeBookTranslations() }
    }

    override fun onStop() {
        if (target != null) codexViewModel.pause()
        ReaderPresence.closed()
        super.onStop()
    }

    internal val readingLanguage get() = viewModel.readingLanguage

    internal suspend fun closeForRemoval() {
        if (viewModel.savePlaceNow()) finish()
        else Toast.makeText(this, R.string.reader_position_not_saved, Toast.LENGTH_SHORT).show()
    }

    internal fun reading(bookId: String) = target?.id == bookId

    internal suspend fun leaveForEdition(bookId: String, open: () -> Unit) {
        if (target != null && !viewModel.savePlaceNow()) {
            Toast.makeText(this, R.string.reader_position_not_saved, Toast.LENGTH_SHORT).show()
            return
        }
        if (!isFinishing && !reading(bookId)) {
            open()
            finish()
        }
    }

    internal suspend fun switchEdition(edition: BookEditions, tag: String) {
        val open = target ?: return
        fun listening() = container.readAloud.session.value?.bookId == open.id
        if (listening() || open.id != edition.book.url) return
        if (!viewModel.savePlaceNow()) {
            Toast.makeText(this, R.string.reader_position_not_saved, Toast.LENGTH_SHORT).show()
            return
        }
        if (isFinishing || listening() || target != open) return
        edition.selectLanguage(tag)
        container.openBookHandles.detach(open.id)
        startActivity(intent(this, open.url.toString(), open.id))
        finish()
    }

    // Only the read-aloud notification reaches a reader already in front.
    // Its own book is this one, shown as it is; another book opens in a
    // reader of its own.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val url = intent.getStringExtra(EXTRA_URL) ?: return
        val id = intent.getStringExtra(EXTRA_ID) ?: url
        if (target?.id != id) {
            startActivity(
                intent(
                    this,
                    url,
                    id,
                    intent.getStringExtra(EXTRA_AT),
                    editAnnotationId = intent.getStringExtra(EXTRA_EDIT_ANNOTATION_ID),
                ),
            )
        }
    }

    override fun onResume() {
        super.onResume()
        container.usageReporting.setScreen("Reader")
        // Nothing was ever opened, or the book is still being shelved, so
        // there is no view model to ask — touching it here would build one
        // around a URL that is not settled yet. See onCreate, which has
        // already called finish() in the first case.
        if (target == null) return
        // The activity is in front of the reader. The recorder also
        // waits until the publication is ready, so loading and failures
        // do not become reading time.
        viewModel.onReaderResumed()
    }

    override fun onPause() {
        if (target != null) {
            // Mark the reader inactive before FragmentActivity pauses the
            // navigator. Readium can publish a layout/restoration locator
            // from inside that pause; it is not a page the reader turned.
            // This also stops the reading clock the moment the book stops
            // being looked at, rather than counting the interruption.
            viewModel.onReaderPaused()
        }
        super.onPause()
        // Leaving the book is the moment the position is worth sending:
        // it is settled, and the reader is likely to pick up elsewhere.
        // After super, so the held place the ON_PAUSE observers publish
        // is queued ahead of the push that carries it. Asked here rather
        // than in onStop because a process killed while paused never
        // gets there.
        if (target != null) viewModel.onReaderLeft()
    }

    /**
     * Hardware keys turn pages, like the Kindle app's optional setting.
     *
     * Volume is what an e-ink reader's page buttons send, and the setting
     * chooses their direction in both paginated and scrolling reading.
     * Media keys are deliberately not handled: a reader listening to
     * something while they read still wants the next track.
     *
     * The rest come from a keyboard, a cover or a D-pad, the things
     * tablets and e-ink readers get attached to, and are only taken on a
     * window at least [WidthClass.MEDIUM_MIN_DP] wide. A phone keeps the
     * keys it always had, whatever is plugged into it — arrows and Space
     * are how switch access and a keyboard move focus and press what
     * they land on, and that is not worth quietly taking over to save a
     * reader a tap.
     *
     * Even on a wide screen, arrows and Space are left alone whenever
     * the chrome is up and there is something to move focus between.
     *
     * Left and right follow the book rather than the screen, the same
     * way the tap zones do, so an RTL publication turns the way it reads.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val turner = pageTurner ?: return super.onKeyDown(keyCode, event)
        if (keyCode in VOLUME_KEYS) {
            if (!volumeKeysPage) return super.onKeyDown(keyCode, event)
            val forward = volumeKeyMode.forwardFor(
                isVolumeDown = keyCode == KeyEvent.KEYCODE_VOLUME_DOWN,
            ) ?: return super.onKeyDown(keyCode, event)
            if (focusReadingActive) {
                viewModel.stepFocusReading(forward)
            } else {
                turner.turn(forward)
            }
            return true
        } else if (!isWideEnoughForKeyboardPaging) {
            return super.onKeyDown(keyCode, event)
        }
        if (chromeVisible && keyCode in FOCUS_KEYS) {
            return super.onKeyDown(keyCode, event)
        }
        return when (keyCode) {
            in FORWARD_KEYS -> {
                if (focusReadingActive) {
                    viewModel.stepFocusReading(forward = true)
                } else {
                    turner.turn(forward = true)
                }
                true
            }

            in BACK_KEYS -> {
                if (focusReadingActive) {
                    viewModel.stepFocusReading(forward = false)
                } else {
                    turner.turn(forward = false)
                }
                true
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val forward = !isRtl
                if (focusReadingActive) {
                    viewModel.stepFocusReading(forward)
                } else {
                    turner.turn(forward)
                }
                true
            }

            KeyEvent.KEYCODE_DPAD_LEFT -> {
                val forward = isRtl
                if (focusReadingActive) {
                    viewModel.stepFocusReading(forward)
                } else {
                    turner.turn(forward)
                }
                true
            }

            else -> super.onKeyDown(keyCode, event)
        }
    }

    /**
     * Whether this window is wide enough to take over a keyboard's
     * navigation keys. Read from the configuration rather than
     * remembered, so folding, rotating or splitting the screen is
     * answered by the next key press.
     */
    private val isWideEnoughForKeyboardPaging: Boolean
        get() = resources.configuration.screenWidthDp >= WidthClass.MEDIUM_MIN_DP

    /** Whether the open book reads right to left. */
    @OptIn(ExperimentalReadiumApi::class)
    private val isRtl: Boolean
        get() = navigator?.overflow?.value?.readingProgression == ReadingProgression.RTL

    /**
     * Swallowed so the volume keys do not also ring up the volume panel
     * on the way back out. Only the volume keys need this; the others
     * have nothing behind them to suppress.
     */
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        when {
            navigator != null && volumeKeysPage && keyCode in VOLUME_KEYS -> true

            else -> super.onKeyUp(keyCode, event)
        }

    companion object {
        private const val EXTRA_URL = "url"
        private const val EXTRA_ID = "id"
        private const val EXTRA_AT = "at"
        private const val EXTRA_EDIT_ANNOTATION_ID = "edit_annotation_id"

        const val EXTRA_RESUME_LISTENING = "resume_listening"
        private const val EXTRA_START_LISTENING = "start_listening"
        private const val EXTRA_RECORDING = "recording"
        private const val EXTRA_RESUME_LISTENING_TOKEN = "resume_listening_token"

        private val VOLUME_KEYS = setOf(
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_UP,
        )

        /**
         * Keys a keyboard uses to move focus and press what it lands on.
         * Turning pages with them is only safe while nothing is focusable.
         */
        private val FOCUS_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_SPACE,
        )

        /** Keys that mean "on" whichever way the book reads. */
        private val FORWARD_KEYS = setOf(
            KeyEvent.KEYCODE_PAGE_DOWN,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_SPACE,
        )

        /** Keys that mean "back" whichever way the book reads. */
        private val BACK_KEYS = setOf(
            KeyEvent.KEYCODE_PAGE_UP,
            KeyEvent.KEYCODE_DPAD_UP,
        )

        /** [at] is a locator to open at for a look, leaving the saved place where it is. */
        fun intent(
            context: Context,
            url: String,
            id: String = url,
            at: String? = null,
            listening: ListeningRequest? = null,
            editAnnotationId: String? = null,
        ): Intent =
            Intent(context, ReaderActivity::class.java)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_ID, id)
                .apply { if (at != null) putExtra(EXTRA_AT, at) }
                .apply { if (editAnnotationId != null) putExtra(EXTRA_EDIT_ANNOTATION_ID, editAnnotationId) }
                .apply {
                    if (listening != null) {
                        putExtra(EXTRA_RESUME_LISTENING, true)
                        putExtra(EXTRA_RESUME_LISTENING_TOKEN, context.container.resumeListeningToken)
                        when (listening) {
                            ListeningRequest.Start -> putExtra(EXTRA_START_LISTENING, true)
                            is ListeningRequest.Audiobook -> putExtra(EXTRA_RECORDING, listening.downloadKey)
                            ListeningRequest.Resume -> Unit
                        }
                    }
                }

        private fun listeningRequest(intent: Intent, freshOpen: Boolean, expectedToken: String): ListeningRequest? {
            val trusted = honorsResumeListening(
                freshOpen, intent.getBooleanExtra(EXTRA_RESUME_LISTENING, false),
                intent.getStringExtra(EXTRA_RESUME_LISTENING_TOKEN), expectedToken,
            )
            if (!trusted) return null
            intent.getStringExtra(EXTRA_RECORDING)?.let { return ListeningRequest.Audiobook(it) }
            return if (intent.getBooleanExtra(EXTRA_START_LISTENING, false)) ListeningRequest.Start else ListeningRequest.Resume
        }
    }
}

/** ReaderActivity is exported, so only an intent carrying the current process token may start playback. */
internal fun honorsResumeListening(
    freshOpen: Boolean,
    requested: Boolean,
    intentToken: String?,
    expectedToken: String,
): Boolean = freshOpen && requested && intentToken != null && intentToken == expectedToken

/**
 * What the spinner is drawn in while a book is opening.
 *
 * Before the reader preferences land there is no page yet, so the activity
 * is still wearing the app's own theme and the accent in force is already
 * the right one. After they land the page is installed over `MaterialTheme`
 * and the app's accent has to be asked for by name.
 *
 * Both loading screens are handed whatever this returns, so within one
 * composition they cannot disagree. Across the preferences landing the
 * answer does change, because the page arrives and the tone is chosen at
 * the page's lightness rather than the app's. What stops changing is the
 * hue, for an accent that clears the guard; one that does not clear it
 * falls back to the page's own accent, which is the guard working. The
 * complaint is [#221](https://github.com/chmouel/liseur/issues/221).
 */
@Composable
private fun loadingAccent(
    page: ReaderTheme?,
    eInk: Boolean,
    colorEInk: Boolean,
    dynamicColor: Boolean,
): Color {
    val pageAccent = MaterialTheme.colorScheme.primary
    if (page == null) return pageAccent
    return loadingAccentOn(
        page = page,
        appAccent = appAccent(
            dark = page.isDarkPage,
            eInk = eInk,
            colorEInk = colorEInk,
            dynamicColor = dynamicColor,
        ),
        fallback = pageAccent,
    )
}
