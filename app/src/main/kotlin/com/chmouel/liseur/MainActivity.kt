package com.chmouel.liseur

import com.chmouel.liseur.data.settings.ReaderAction

import com.chmouel.liseur.companion.CompanionSettingsEntry
import com.chmouel.liseur.companion.CompanionSettingsScreen
import com.chmouel.liseur.data.bookorbit.BookOrbitCfiContext
import android.app.ActivityOptions
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import com.chmouel.liseur.ui.library.DownloadPrompts
import com.chmouel.liseur.ui.library.BrowserDownloadDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.adaptive.navigation.BackNavigationBehavior
import androidx.compose.material3.adaptive.navigation3.ListDetailSceneStrategy
import androidx.compose.material3.adaptive.navigation3.rememberListDetailSceneStrategy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalLocale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.lifecycleScope
import androidx.activity.compose.rememberLauncherForActivityResult
import com.chmouel.liseur.domain.FinishedOverride
import com.chmouel.liseur.domain.ResumeCandidate
import com.chmouel.liseur.domain.shouldResume
import com.chmouel.liseur.providers.ServicesEntry
import com.chmouel.liseur.providers.ServicesScreen
import com.chmouel.liseur.insights.LocalCrashPrompt
import com.chmouel.liseur.insights.hasPendingCrashReport
import com.chmouel.liseur.reader.ListeningRequest
import com.chmouel.liseur.reader.ReaderActivity
import com.chmouel.liseur.ui.launchPicker
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.chmouel.liseur.domain.displayTitle
import com.chmouel.liseur.domain.localeWeekStart
import com.chmouel.liseur.ui.reading.FineTypographyActions
import com.chmouel.liseur.ui.reading.orientationLockHonoured
import com.chmouel.liseur.ui.library.LibraryNotesScreen
import com.chmouel.liseur.ui.library.SamplePicker
import com.chmouel.liseur.ui.library.listeningRequestFor
import com.chmouel.liseur.ui.stats.BookReadingStatsScreen
import com.chmouel.liseur.vocabulary.VocabularyScreen
import com.chmouel.liseur.vocabulary.VocabularyOccurrence
import com.chmouel.liseur.vocabulary.VocabularyWordMenu
import com.chmouel.liseur.vocabulary.VocabularyWordEditor
import com.chmouel.liseur.ui.stats.ReadingStatsScreen
import com.chmouel.liseur.ui.stats.ReadingStatsViewModel
import com.chmouel.liseur.ui.library.BookActionsSheet
import com.chmouel.liseur.ui.library.BookFileActions
import com.chmouel.liseur.ui.library.BookFileTransferViewModel
import com.chmouel.liseur.ui.library.BookDetailsScreen
import com.chmouel.liseur.ui.library.BookDetailsUiState
import com.chmouel.liseur.ui.library.BookDetailsViewModel
import com.chmouel.liseur.ui.library.canDownload
import com.chmouel.liseur.ui.library.BrowseLibrariesRoute
import com.chmouel.liseur.ui.library.ConfirmLocalDeleteDialog
import com.chmouel.liseur.ui.library.ConfirmRemoveDownloadDialog
import com.chmouel.liseur.ui.library.ConfirmRemoveFromLibraryDialog
import com.chmouel.liseur.ui.library.ConfirmServerDeleteDialog
import com.chmouel.liseur.ui.library.LibraryScreen
import com.chmouel.liseur.ui.library.RatingPrompt
import com.chmouel.liseur.ui.library.ratingAction
import com.chmouel.liseur.ui.library.rememberBookFileActions
import com.chmouel.liseur.ui.library.SeriesPickerSheet
import com.chmouel.liseur.ui.library.SeriesScreen
import com.chmouel.liseur.ui.library.LibraryViewModel
import com.chmouel.liseur.ui.settings.ServerAccountScreen
import com.chmouel.liseur.ui.settings.ServerAccountViewModel
import com.chmouel.liseur.ui.settings.ServerProviderChoice
import com.chmouel.liseur.ui.settings.AboutScreen
import com.chmouel.liseur.ui.settings.SupportScreen
import com.chmouel.liseur.ui.settings.AppLocales
import com.chmouel.liseur.ui.settings.LicencesScreen
import com.chmouel.liseur.ui.settings.SettingsPagePlaceholder
import com.chmouel.liseur.ui.settings.SettingsScreen
import com.chmouel.liseur.ui.settings.SettingsBackupScreen
import com.chmouel.liseur.ui.settings.SelectionToolbarScreen
import com.chmouel.liseur.ui.settings.VocabularySettingsScreen
import com.chmouel.liseur.ui.settings.NestedPage
import com.chmouel.liseur.ui.settings.PageTapsScreen
import com.chmouel.liseur.ui.settings.ReadingAppearanceScreen
import com.chmouel.liseur.ui.settings.HiddenBooksScreen
import com.chmouel.liseur.ui.settings.ReadingNavigationScreen
import com.chmouel.liseur.ui.settings.RowDivider
import com.chmouel.liseur.ui.settings.MissingBooksScreen
import com.chmouel.liseur.ui.settings.WatchedFoldersScreen
import com.chmouel.liseur.ui.settings.rememberSettingsZipBackup
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.ProvideEInk
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.data.settings.ReaderPrefs
import com.chmouel.liseur.ui.theme.LiseurTheme
import com.chmouel.liseur.ui.theme.SystemBarIcons
import com.chmouel.liseur.ui.theme.dynamicColorAvailable
import com.chmouel.liseur.ui.theme.isDark
import android.net.Uri
import androidx.core.net.toUri
import androidx.compose.runtime.collectAsState
import com.chmouel.liseur.data.library.openableUri
import com.chmouel.liseur.domain.SeriesShelf
import com.chmouel.liseur.ui.launch.LaunchRequests
import com.chmouel.liseur.ui.launch.LaunchTarget
import com.chmouel.liseur.ui.launch.LaunchResolution
import com.chmouel.liseur.ui.launch.LaunchRequest
import com.chmouel.liseur.ui.launch.LaunchViewModel
import androidx.activity.viewModels
import kotlinx.coroutines.Job
import java.io.IOException
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.Snapshot
import com.chmouel.liseur.ui.navigation.TabPager
import com.chmouel.liseur.ui.navigation.swipeIndex
import com.chmouel.liseur.ui.navigation.swipeTabAt
import com.chmouel.liseur.ui.navigation.swipeableTabs
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.navigation3.ui.defaultPopTransitionSpec
import androidx.navigation3.ui.defaultPredictivePopTransitionSpec
import androidx.navigation3.ui.defaultTransitionSpec
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import com.chmouel.liseur.ui.navigation.launchTab
import com.chmouel.liseur.ui.navigation.MainTab
import com.chmouel.liseur.ui.navigation.MainTabBar
import com.chmouel.liseur.ui.navigation.MainTabsState
import com.chmouel.liseur.ui.navigation.mainTab
import com.chmouel.liseur.ui.navigation.mainTabBarSpace
import com.chmouel.liseur.ui.navigation.rememberMainTabsState
import com.chmouel.liseur.ui.navigation.selectTab
import com.chmouel.liseur.ui.navigation.Route
import com.chmouel.liseur.ui.navigation.RouteBackStackSaver
import com.chmouel.liseur.ui.navigation.closeSettings
import com.chmouel.liseur.ui.navigation.contentKey
import com.chmouel.liseur.ui.navigation.isSettingsPage
import com.chmouel.liseur.ui.navigation.isSettingsTree
import com.chmouel.liseur.ui.navigation.launchStack
import com.chmouel.liseur.ui.navigation.openDetail
import com.chmouel.liseur.ui.navigation.pop
import com.chmouel.liseur.ui.navigation.push
import com.chmouel.liseur.ui.navigation.restoreSettingsParent
import com.chmouel.liseur.ui.navigation.tag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import com.chmouel.liseur.data.settings.DefinitionTarget
import com.chmouel.liseur.providers.flavorSettingsEntries
import com.chmouel.liseur.ui.navigation.openSettingsResult
import com.chmouel.liseur.ui.widthClass
import com.chmouel.liseur.ui.settings.search.SearchContext
import com.chmouel.liseur.ui.settings.search.SettingsEntries
import com.chmouel.liseur.ui.settings.search.SettingsFocus
import com.chmouel.liseur.ui.settings.search.SettingsSearchScreen
import com.chmouel.liseur.ui.settings.search.settingsAnchor

internal const val PLATFORM_FRAGMENTS_STATE_KEY = "android:fragments"

internal fun stripPlatformFragments(savedInstanceState: Bundle?) {
    savedInstanceState?.remove(PLATFORM_FRAGMENTS_STATE_KEY)
}

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppLocales.overrideConfiguration(newBase)?.let(::applyOverrideConfiguration)
    }

    /**
     * Whether we still have to decide between the library and the book you
     * were reading. The splash screen stays up while we do, which takes one
     * small database read, so nobody sees the library flash past.
     */
    private var deciding = true
    private var resumeJob: Job? = null
    private var lastRouteTag: String = Route.Library.tag
    private val launchModel: LaunchViewModel by viewModels { LaunchViewModel.Factory(container) }

    private var editionJob by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // Activity extras seed SavedStateHandle. Only restored state may supply a pending playback request.
        intent.removeExtra(LaunchViewModel.PENDING_ACTION)
        // Drop platform Fragment state before super.onCreate: MainActivity has no platform
        // fragments of its own, and ReportFragment (re-injected by ComponentActivity on
        // API < 29) may be stored under an obfuscated class name from an older release.
        stripPlatformFragments(savedInstanceState)
        val splash = installSplashScreen()
        splash.setKeepOnScreenCondition { deciding || launchModel.resolving.value }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            acceptShortcut(intent)
            editionJob = notificationBook(intent)
            if (editionJob != null) deciding = false
        }
        // Restore an unfinished shortcut before deciding whether ordinary startup may resume.
        launchModel

        // Only a genuinely cold start resumes a book: coming back from the
        // reader must land on the library, not bounce straight back in.
        if (savedInstanceState != null) deciding = false
        if (LaunchRequests.shared.pending.value != null) deciding = false

        setContent {
            val settingsState = container.appSettings.settings
                .collectAsState(initial = AppSettings())
            val settings by settingsState
            val appIsDark = settings.themeMode.isDark()
            // enableEdgeToEdge() above picked the icon colour from the
            // configuration this activity was created in and will not be
            // asked again, so a theme switched in Settings would otherwise
            // leave dark icons on a dark bar until something recreated us.
            SystemBarIcons(dark = appIsDark)
            ProvideEInk(settings.eInkMode) {
                LiseurTheme(
                    darkTheme = appIsDark,
                    // E-paper needs stable colours rather than a palette
                    // lifted from the wallpaper. The central e-ink policy
                    // below therefore takes precedence over dynamic colour.
                    dynamicColor = settings.dynamicColor,
                    eInk = LocalEInk.current,
                    colorEInk = settings.colorEInk,
                ) {
                    LocalCrashPrompt()
                    // A task being replaced can still be STARTED when the new activity posts its shortcut.
                    val resolution by launchModel.ready.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
                    LiseurApp(
                        settingsState,
                        editionJob = editionJob,
                        onDismissEditionJob = { editionJob = null },
                        launch = resolution,
                        onLaunchHandled = launchModel::handled,
                        onScreenChanged = { tag ->
                            lastRouteTag = tag
                            container.usageReporting.setScreen(tag)
                        },
                    )
                }
            }
        }

        lifecycleScope.launch {
            LaunchRequests.shared.pending.collect { request ->
                if (request != null) {
                    resumeJob?.cancel()
                    deciding = false
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.removeExtra(LaunchViewModel.PENDING_ACTION)
        setIntent(intent)
        editionJob = notificationBook(intent)
        acceptShortcut(intent)
    }

    private fun notificationBook(intent: Intent): String? =
        intent.getStringExtra("edition_job")?.takeIf { it == container.wholeBookTranslations.activeBookUrl() }

    private fun acceptShortcut(intent: Intent) {
        LaunchTarget.fromAction(intent.action)?.let {
            resumeJob?.cancel()
            deciding = false
            LaunchRequests.shared.shortcut(it)
        }
    }

    override fun onStart() {
        super.onStart()
        container.usageReporting.setScreen(lastRouteTag)
        lifecycleScope.launch {
            val leftFromReader = container.sessionState.enterLibrary()
            if (deciding && resumeJob == null) {
                resumeJob = launch {
                    try {
                        resumeLastBook(leftFromReader)
                    } finally {
                        deciding = false
                    }
                }
            }
        }
        // Android allows starting the foreground job only while the app is in front.
        lifecycleScope.launch { container.resumeWholeBookTranslations() }
    }

    private suspend fun resumeLastBook(leftFromReader: Boolean) {
        val container = container
        if (!container.appSettings.current().resumeLastBook) return
        // Reopening the same book could crash again before the report can be reviewed.
        if (hasPendingCrashReport()) return
        val book = container.database.bookDao().mostRecentlyOpened()
        val stored = book?.let { container.database.readingProgressDao().get(it.url) }
        val candidate = book?.openableUri()?.let { fileUrl ->
            ResumeCandidate(
                identity = book.url,
                fileUrl = fileUrl,
                totalProgression = stored?.totalProgression,
                finished = book.finished,
                partialCoverage = stored?.partialCoverage == true,
                override = stored?.override ?: FinishedOverride.NONE,
            )
        }
        if (!shouldResume(candidate, leftFromReader) || candidate == null ||
            LaunchRequests.shared.pending.value != null
        ) return
        // No animation: as far as the reader is concerned the app simply
        // opened on their book, and a cross-fade from a library they never
        // asked for would give the game away.
        startActivity(
            ReaderActivity.intent(this, candidate.fileUrl, candidate.identity),
            ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle(),
        )
    }
}

private const val SOURCE_URL = "https://github.com/chmouel/liseur"
private const val SPONSOR_URL = "https://github.com/sponsors/chmouel"

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
private fun LiseurApp(
    settingsState: State<AppSettings>,
    editionJob: String?,
    onDismissEditionJob: () -> Unit,
    launch: LaunchResolution? = null,
    onLaunchHandled: (LaunchRequest) -> Unit = {},
    onScreenChanged: (String) -> Unit = {},
) {
    // Read through the State, not passed in as a value: NavDisplay keeps
    // each entry's content, so a plain value would leave every screen
    // showing the settings as they were when it opened.
    val settings by settingsState
    // The screens open, library at the bottom. Back closes the top one, so
    // the server screen returns to whichever screen opened it, and book
    // statistics to the shelf, the series or the overall statistics.
    val backStack = rememberSaveable(saver = RouteBackStackSaver) {
        mutableStateListOf<Route>(Route.Library)
    }
    var pendingEditDetailsUrl by rememberSaveable { mutableStateOf<String?>(null) }
    val topRouteTag = backStack.lastOrNull()?.tag ?: Route.Library.tag
    LaunchedEffect(topRouteTag) {
        onScreenChanged(topRouteTag)
    }
    LaunchedEffect(backStack.size, backStack.lastOrNull(), pendingEditDetailsUrl) {
        val pending = pendingEditDetailsUrl ?: return@LaunchedEffect
        if (backStack.none { it is Route.BookDetails && it.bookUrl == pending }) {
            pendingEditDetailsUrl = null
        }
    }
    var libraryLaunchId by rememberSaveable { mutableStateOf(0L) }
    var openFreeCatalogs by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    editionJob?.let { url ->
        val jobBook by remember(url) { context.container.database.bookDao().observeByUrl(url) }
            .collectAsStateWithLifecycle(initialValue = null)
        jobBook?.let { book ->
            com.chmouel.liseur.reader.rememberEditionMenu(book)?.let { menu ->
                LaunchedEffect(menu) { menu.open = true }
                if (menu.open) com.chmouel.liseur.reader.EditionSheet(
                    menu,
                    onPage = {
                        onDismissEditionJob()
                        backStack.push(Route.Translation)
                    },
                    onDismiss = onDismissEditionJob,
                )
            }
        }
    }
    val bookFileSnackbar = remember { SnackbarHostState() }
    val bookFileModel: BookFileTransferViewModel = viewModel()
    val bookFiles = rememberBookFileActions(bookFileSnackbar, bookFileModel)
    val scope = rememberCoroutineScope()
    val repository = remember(context) { context.container.appSettings }
    val openVocabularyPassage: (VocabularyOccurrence) -> Unit = { source ->
        scope.launch {
            val file = context.container.database.bookDao().getByUrl(source.bookUrl)?.openableUri()
            if (file == null || source.locator == null) {
                android.widget.Toast.makeText(
                    context, R.string.vocabulary_book_unavailable, android.widget.Toast.LENGTH_SHORT,
                ).show()
            } else {
                context.startActivity(ReaderActivity.intent(context, file, source.bookUrl, at = source.locator))
            }
        }
    }
    val readerPreferences = remember(context) { context.container.readerPreferences }
    val readerPrefs by readerPreferences.prefs.collectAsStateWithLifecycle(ReaderPrefs())
    val appIsDark = settings.themeMode.isDark()
    // The settings search opens over the page, which keeps working under it.
    val settingsZipBackup by rememberUpdatedState(rememberSettingsZipBackup(
        active = backStack.lastOrNull { it != Route.SettingsSearch } == Route.SettingsBackup,
    ))
    // Closing the backup screen first cancels whatever it was doing, the
    // same whether it is closed by its arrow or by Back.
    val back: () -> Unit = {
        if (backStack.lastOrNull() == Route.SettingsBackup) settingsZipBackup.close()
        backStack.pop()
    }
    // A page chosen from Settings takes the place of the one open beside it.
    val openPage: (Route) -> Unit = { page ->
        if (backStack.lastOrNull() == Route.SettingsBackup && page != Route.SettingsBackup) {
            settingsZipBackup.close()
        }
        backStack.openDetail(page)
    }
    // Settings' own arrow leaves Settings, page beside it and all.
    val closeSettings: () -> Unit = {
        if (Route.SettingsBackup in backStack) settingsZipBackup.close()
        backStack.closeSettings()
    }
    val eInk = LocalEInk.current
    // Settings beside its pages on a wide window. Back pops one route at a
    // time: the default would skip Settings, whose list-and-placeholder
    // layout looks the same to the scaffold as list-and-page.
    val scaffoldDirective = calculatePaneScaffoldDirective(currentWindowAdaptiveInfoV2())
    val listDetail = rememberListDetailSceneStrategy<Route>(
        backNavigationBehavior = BackNavigationBehavior.PopLatest,
        directive = scaffoldDirective,
    )
    // NavDisplay's transitions do not reach the panes, which animate on
    // their own; on e-paper they are told not to.
    val paneMotion = if (eInk) {
        ListDetailSceneStrategy.paneAnimation(
            enterTransition = EnterTransition.None,
            exitTransition = ExitTransition.None,
            boundsAnimationSpec = snap(),
        )
    } else {
        emptyMap()
    }

    // The bottom bar. Home, Library and Series are views of the library
    // screen, told apart by its own state; Stats and Settings are routes.
    val tabs = rememberMainTabsState()
    val library: LibraryViewModel = viewModel(factory = LibraryViewModel.Factory)
    val libraryState by library.state.collectAsStateWithLifecycle()
    DownloadPrompts()
    val libraryLayout = libraryState.layout
    val libraryTab = when {
        tabs.pickedHome ?: libraryLayout.startOnHome -> MainTab.HOME
        libraryState.seriesView && (libraryState.loading || libraryState.series.isNotEmpty()) -> MainTab.SERIES
        else -> MainTab.LIBRARY
    }
    LaunchedEffect(libraryState.loading, libraryState.seriesView, libraryState.series.isEmpty()) {
        if (!libraryState.loading && libraryState.seriesView && libraryState.series.isEmpty()) {
            library.showSeries(false)
        }
    }

    // Swipe pager state. On single-pane screens, the pager includes Stats
    // and Settings inside Route.Library so every bottom-bar tab is swipeable.
    // On multi-pane (tablet) layouts, swiping is disabled so Route.Settings
    // keeps its two-pane list-detail layout.
    val hasSeries = libraryState.series.isNotEmpty()
    val pagerActive = libraryLayout.tabs && scaffoldDirective.maxHorizontalPartitions == 1
    var swipeTabOverride by rememberSaveable { mutableStateOf<MainTab?>(null) }
    val currentSwipeTab = swipeTabOverride ?: libraryTab
    val currentSwipeTabState = rememberUpdatedState(currentSwipeTab)
    val hasSeriesState = rememberUpdatedState(hasSeries)
    val pagerActiveState = rememberUpdatedState(pagerActive)
    val swipePageCount by rememberUpdatedState(swipeableTabs(hasSeries).size)
    val pagerState = androidx.compose.runtime.key(libraryLaunchId) {
        rememberPagerState(
            initialPage = currentSwipeTab.swipeIndex(hasSeries).coerceAtLeast(0),
        ) { swipePageCount }
    }

    val currentPagerState = rememberUpdatedState(pagerState)
    LaunchedEffect(hasSeries) {
        if (!hasSeries && currentSwipeTab == MainTab.SERIES) {
            swipeTabOverride = MainTab.LIBRARY
        }
    }
    // If a layout change leaves Route.Stats or Route.Settings
    // on top while the pager is active, absorb it into the pager instead.
    LaunchedEffect(pagerActive, backStack.toList()) {
        if (!pagerActive) return@LaunchedEffect
        when (backStack.toList()) {
            listOf(Route.Library, Route.Stats) -> {
                swipeTabOverride = MainTab.STATS
                Snapshot.withMutableSnapshot { backStack.pop() }
            }
            listOf(Route.Library, Route.Settings) -> {
                swipeTabOverride = MainTab.SETTINGS
                Snapshot.withMutableSnapshot { backStack.pop() }
            }
        }
    }
    // Keep the user on Stats or Settings if the pager turns off (e.g. unfolding
    // into two-pane or disabling bottom tabs from inside Settings). Saved, so a
    // rotation that recreates the activity still hands over. A Settings page
    // open in the pager is rebuilt beside Settings, as the wide layout shows it.
    var wasPagerActive by rememberSaveable { mutableStateOf(pagerActive) }
    LaunchedEffect(pagerActive) {
        val turningOff = wasPagerActive && !pagerActive
        wasPagerActive = pagerActive
        if (!turningOff) return@LaunchedEffect
        val top = backStack.lastOrNull()
        Snapshot.withMutableSnapshot {
            when {
                top == null || top == Route.Library -> when (currentSwipeTabState.value) {
                    MainTab.STATS -> backStack.push(Route.Stats)
                    MainTab.SETTINGS -> backStack.push(Route.Settings)
                    else -> Unit
                }
                top == Route.SettingsSearch -> {
                    while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
                    backStack.push(Route.Settings)
                }
                // Only pages reached from the pager's Settings tab get Settings
                // underneath. The same page opened from the library keeps the
                // library as its way back.
                top != null && top.isSettingsTree && currentSwipeTabState.value == MainTab.SETTINGS ->
                    backStack.restoreSettingsParent()
            }
        }
    }

    val showLibraryTab: (MainTab) -> Unit = { tab ->
        library.leaveArchive()
        when (tab) {
            MainTab.HOME -> tabs.pickedHome = true
            MainTab.LIBRARY -> {
                tabs.pickedHome = false
                library.showSeries(false)
            }
            MainTab.SERIES -> {
                tabs.pickedHome = false
                library.setReadingFilter(com.chmouel.liseur.ui.library.ALL_READING_STATES)
                library.showSeries(true)
            }
            else -> Unit
        }
    }
    LaunchedEffect(launch?.request?.id) {
        val resolved = launch ?: return@LaunchedEffect
        val request = resolved.request
        if (!LaunchRequests.shared.owns(request)) return@LaunchedEffect
        val stack = launchStack(request.target, pagerActive)
        showLibraryTab(MainTab.LIBRARY)
        swipeTabOverride = request.target.launchTab
        // In one step, so the display never sees an empty stack.
        Snapshot.withMutableSnapshot {
            backStack.clear()
            backStack.addAll(stack)
        }
        libraryLaunchId++
        openFreeCatalogs = false
        if (resolved.error != null) {
            android.widget.Toast.makeText(context, resolved.error, android.widget.Toast.LENGTH_LONG).show()
        }
        if (resolved.fileUrl != null && resolved.book != null) {
            context.startActivity(ReaderActivity.intent(context, resolved.fileUrl, resolved.book.url, listening = resolved.listening))
        }
        if (request.bookUrl == null) onLaunchHandled(request)
    }
    val onSwipeTabChanged: (MainTab) -> Unit = { tab ->
        swipeTabOverride = tab
        if (tab != MainTab.STATS && tab != MainTab.SETTINGS) showLibraryTab(tab)
    }

    val atLibraryRoot = backStack.toList() == listOf(Route.Library)
    if (atLibraryRoot && launch == null && !libraryState.loading && !libraryState.libraryIsEmpty &&
        !libraryState.isSearchActive && !libraryState.filters.archived && libraryState.pendingUploads.isEmpty() &&
        (!pagerActive || currentSwipeTab == MainTab.HOME || currentSwipeTab == MainTab.LIBRARY)
    ) {
        RatingPrompt()
    }
    val shownTab = when {
        pagerActive && atLibraryRoot -> {
            // Stats and Settings have no LibraryScreen to set libraryBar, so always
            // show the bar on those pages (also survives process death).
            if (currentSwipeTab == MainTab.STATS || currentSwipeTab == MainTab.SETTINGS || tabs.libraryBar) {
                currentSwipeTab
            } else {
                null
            }
        }
        else -> backStack.mainTab(libraryTab)?.takeIf {
            libraryLayout.tabs && (it != libraryTab || tabs.libraryBar)
        }
    }
    val selectTab: (MainTab) -> Unit = { tab ->
        if (tab == shownTab) {
            // Only the library screen scrolls back up; Stats and Settings stay put.
            if (tab != MainTab.STATS && tab != MainTab.SETTINGS) tabs.topRequest++
        } else {
            if (tab != MainTab.STATS && tab != MainTab.SETTINGS) showLibraryTab(tab)
            if (Route.SettingsBackup in backStack) settingsZipBackup.close()
            // Remembered even without the pager, so reactivating it shows the
            // tab the user picked last.
            swipeTabOverride = tab
            if (pagerActive) {
                Snapshot.withMutableSnapshot { backStack.selectTab(MainTab.HOME) }
            } else {
                Snapshot.withMutableSnapshot { backStack.selectTab(tab) }
            }
        }
    }
    val backOrHome: () -> Unit = {
        if (pagerActive && atLibraryRoot && (currentSwipeTab == MainTab.STATS || currentSwipeTab == MainTab.SETTINGS)) {
            onSwipeTabChanged(MainTab.HOME)
        } else if (shownTab == MainTab.STATS || shownTab == MainTab.SETTINGS) {
            selectTab(MainTab.HOME)
        } else {
            back()
        }
    }
    val settingsRouteContent: @Composable (Boolean) -> Unit = { inPager ->
        val activity = LocalActivity.current
        val mobileDownloads = context.container.mobileDownloads.enabled
            .collectAsState(initial = null).value == true
        SettingsScreen(
            settings = settings,
            readingThemeChoice = readerPrefs.themeChoice,
            dynamicColorAvailable = dynamicColorAvailable,
            onThemeMode = { scope.launch { repository.setThemeMode(it) } },
            onDynamicColor = { scope.launch { repository.setDynamicColor(it) } },
            onLibraryLayout = library::setLayout,
            onMobileDownloads = { enabled ->
                context.container.launchAppWide {
                    context.container.setMobileDownloads(enabled)
                }
            },
            mobileDownloads = mobileDownloads,
            books = libraryState.books,
            onLibraryScope = { chosen ->
                library.setLayout(settings.libraryLayout.copy(scope = chosen))
            },
            appLanguage = remember { AppLocales.current(context) },
            onAppLanguage = { language -> activity?.let { AppLocales.apply(it, language) } },
            onOpenAccount = { openPage(Route.ServerAccount) },
            onOpenReadingAppearance = { openPage(Route.ReadingAppearance) },
            onOpenReadingNavigation = { openPage(Route.ReadingNavigation) },
            onOpenWatchedFolders = { openPage(Route.WatchedFolders) },
            onOpenSettingsBackup = { openPage(Route.SettingsBackup) },
            onOpenHiddenBooks = { openPage(Route.HiddenBooks) },
            libraryFolders = library.libraryFolders,
            hiddenBooks = library.hidden,
            server = context.container.remoteAccount.server,
            onOpenAbout = { openPage(Route.About) },
            onOpenSupport = { openPage(Route.Support) },
            onBack = if (inPager) null else closeSettings.takeIf { shownTab == null },
            bottomBarSpace = if (inPager || shownTab != null) mainTabBarSpace() else 0.dp,
            onOpenSearch = { backStack.push(Route.SettingsSearch) },
            flavorReadingRows = {
                RowDivider()
                Column(Modifier.settingsAnchor(SettingsEntries.ReadAloud)) {
                    context.container.readAloud.SettingsEntry(onClick = { openPage(Route.ReadAloud) })
                }
            },
            serverSyncStatus = context.container.syncReporting.status,
            kosyncPeer = context.container.kosyncAccount.peer,
            intelligenceRows = {
                Column(Modifier.settingsAnchor(SettingsEntries.Translation)) {
                    context.container.translate.SettingsEntry(onClick = { openPage(Route.Translation) })
                }
                RowDivider()
                Column(Modifier.settingsAnchor(SettingsEntries.Companion)) {
                    CompanionSettingsEntry(
                        context.container.companionServer,
                        onClick = { openPage(Route.ReadingCompanion) },
                    )
                }
                RowDivider()
                Column(Modifier.settingsAnchor(SettingsEntries.Services)) {
                    ServicesEntry(onClick = { openPage(Route.Services) })
                }
            },
        )
    }

    Box(Modifier.fillMaxSize()) {
    NavDisplay(
        backStack = backStack,
        onBack = backOrHome,
        sceneStrategies = listOf(listDetail),
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberTopEntryBackDecorator(backStack),
        ),
        // E-paper repaints every frame of an animation; screens there
        // change in one step, as they always have.
        transitionSpec = if (eInk) {
            { NoTransition }
        } else {
            defaultTransitionSpec()
        },
        popTransitionSpec = if (eInk) {
            { NoTransition }
        } else {
            defaultPopTransitionSpec()
        },
        predictivePopTransitionSpec = if (eInk) {
            { _ -> NoTransition }
        } else {
            defaultPredictivePopTransitionSpec()
        },
        entryProvider = { route ->
            val below = backStack.getOrNull(backStack.indexOf(route) - 1)
            val pane = when {
                route == Route.Settings -> ListDetailSceneStrategy.listPane(
                    detailPlaceholder = { SettingsPagePlaceholder() },
                ) + paneMotion
                // The server, Drive, Hardcover and translation screens are also opened from
                // the library or book details, and there they are screens of their own.
                route == Route.VocabularySettings && below == Route.Vocabulary -> emptyMap()
                route.isSettingsPage &&
                    ((route != Route.ServerAccount && route != Route.GoogleDrive && route != Route.Hardcover && route != Route.Translation) || below == Route.Settings) ->
                    ListDetailSceneStrategy.detailPane() + paneMotion
                else -> emptyMap()
            }
            NavEntry(route, contentKey = route.contentKey, metadata = pane) {
                when (route) {
                    Route.Library -> androidx.compose.runtime.key(libraryLaunchId) {
                        val pagerActiveNow = pagerActiveState.value
                        val currentSwipeTabNow = currentSwipeTabState.value
                        val hasSeriesNow = hasSeriesState.value
                        val bookServer by context.container.remoteAccount.server
                            .collectAsStateWithLifecycle(initialValue = null)
                        val libraryRouteContent: @Composable (MainTab?) -> Unit = { forcedView ->
                            LibraryRoute(
                                bookFiles = bookFiles,
                                widgetRequest = launch?.request?.takeIf { !it.shortcut && it.bookUrl != null },
                                onWidgetHandled = { launch?.request?.let(onLaunchHandled) },
                                onOpenSettings = {
                                    if (pagerActiveNow) {
                                        swipeTabOverride = MainTab.SETTINGS
                                    } else {
                                        backStack.push(Route.Settings)
                                    }
                                },
                                onOpenNotes = { backStack.push(Route.Notes) },
                                onOpenStats = {
                                    if (pagerActiveNow) {
                                        swipeTabOverride = MainTab.STATS
                                    } else {
                                        backStack.push(Route.Stats)
                                    }
                                },
                                onOpenVocabulary = { backStack.push(Route.Vocabulary) },
                                onReviewVocabulary = { backStack.push(Route.VocabularyReview) },
                                onOpenVocabularyPassage = openVocabularyPassage,
                                onOpenTranslation = { backStack.push(Route.Translation) },
                                onSyncNow = {
                                    context.container.positionSync.request(com.chmouel.liseur.sync.SyncScope.Manual)
                                },
                                onOpenBookStats = { book ->
                                    backStack.push(Route.BookStats(book.url, book.displayTitle))
                                },
                                onOpenBookDetails = { book ->
                                    if (pendingEditDetailsUrl == book.url) pendingEditDetailsUrl = null
                                    backStack.push(Route.BookDetails(book.url))
                                },
                                onEditBookDetails = { book ->
                                    pendingEditDetailsUrl = book.url
                                    backStack.push(Route.BookDetails(book.url))
                                },
                                onConnectServer = { backStack.push(Route.ServerAccount) },
                                onConnectEmptyLibrary = { backStack.push(Route.ServerAccount) },
                                onOpenSyncSettings = {
                                    if (bookServer != null || !context.container.librarySync.supportsBookServerOption) {
                                        backStack.push(Route.ServerAccount)
                                    } else {
                                        backStack.push(Route.GoogleDrive)
                                    }
                                },
                                onBrowseLibraries = { backStack.push(Route.BrowseLibraries) },
                                onStartWithFreeBooks = {
                                    openFreeCatalogs = true
                                    backStack.push(Route.BrowseLibraries)
                                },
                                onRestoreBackup = { backStack.push(Route.SettingsBackup) },
                                tabs = tabs,
                                forcedView = forcedView,
                                onNavigateToTab = if (forcedView != null) onSwipeTabChanged else null,
                            )
                        }
                        if (pagerActiveNow) {
                            val sharedVm: LibraryViewModel = viewModel(factory = LibraryViewModel.Factory)
                            val pagerLifecycleOwner = LocalLifecycleOwner.current
                            val pagerNavGen = remember { LaunchRequests.shared.latestId }
                            var pagerReaderStarts by remember { mutableLongStateOf(LaunchRequests.shared.readerStarts) }
                            DisposableEffect(pagerLifecycleOwner) {
                                val observer = LifecycleEventObserver { _, event ->
                                    when (event) {
                                        Lifecycle.Event.ON_START -> pagerReaderStarts = LaunchRequests.shared.readerStarts
                                        Lifecycle.Event.ON_RESUME -> sharedVm.refreshIfStale()
                                        Lifecycle.Event.ON_STOP -> sharedVm.forgetPendingOpen()
                                        else -> Unit
                                    }
                                }
                                pagerLifecycleOwner.lifecycle.addObserver(observer)
                                onDispose {
                                    pagerLifecycleOwner.lifecycle.removeObserver(observer)
                                    sharedVm.forgetPendingOpen()
                                }
                            }
                            val openImported by sharedVm.openImported.collectAsStateWithLifecycle()
                            LaunchedEffect(openImported) {
                                val open = openImported ?: return@LaunchedEffect
                                sharedVm.openImportedHandled()
                                context.startActivity(
                                    ReaderActivity.intent(context, open.url, open.bookUrl ?: open.url),
                                )
                            }
                            LaunchedEffect(sharedVm, pagerLifecycleOwner) {
                                pagerLifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                                    sharedVm.openRequests.collect { request ->
                                        sharedVm.forgetPendingOpen()
                                        if (LaunchRequests.shared.latestId != pagerNavGen) return@collect
                                        if (LaunchRequests.shared.readerStarts != pagerReaderStarts) return@collect
                                        val book = request.book
                                        book.openableUri()?.let {
                                            context.startActivity(
                                                ReaderActivity.intent(
                                                    context,
                                                    it,
                                                    book.url,
                                                    listening = ListeningRequest.Resume.takeIf { request.resumeListening },
                                                ),
                                            )
                                        }
                                    }
                                }
                            }
                            BackHandler(currentSwipeTabNow != MainTab.HOME) {
                                onSwipeTabChanged(MainTab.HOME)
                            }
                            TabPager(
                                pagerState = currentPagerState.value,
                                currentTab = currentSwipeTabNow,
                                hasSeries = hasSeriesNow,
                                eInk = eInk,
                                onTabChanged = onSwipeTabChanged,
                                userScrollEnabled = currentSwipeTabNow == MainTab.STATS ||
                                    currentSwipeTabNow == MainTab.SETTINGS ||
                                    tabs.libraryBar,
                                modifier = Modifier.fillMaxSize(),
                            ) { tab ->
                                when (tab) {
                                    MainTab.HOME, MainTab.LIBRARY, MainTab.SERIES ->
                                        libraryRouteContent(tab)
                                    MainTab.STATS -> {
                                        val model: ReadingStatsViewModel = viewModel(
                                            factory = ReadingStatsViewModel.factory(),
                                        )
                                        val weekStart = localeWeekStart(LocalLocale.current.platformLocale)
                                        LaunchedEffect(model, weekStart) { model.setWeekStart(weekStart) }
                                        LiveStatsEffect(model)
                                        val statsState by model.state.collectAsStateWithLifecycle()
                                        ReadingStatsScreen(
                                            state = statsState,
                                            onOpenBook = { book ->
                                                book.bookUrl?.let { url ->
                                                    backStack.push(Route.BookStats(url, book.title))
                                                }
                                            },
                                            onBack = null,
                                            onSelectRange = model::selectRange,
                                            onSetWeeklyGoalMinutes = model::setWeeklyGoalMinutes,
                                            onRetry = model::refreshServerInsights,
                                            bottomBarSpace = mainTabBarSpace(),
                                        )
                                    }
                                    MainTab.SETTINGS -> settingsRouteContent(true)
                                }
                            }
                        } else {
                            libraryRouteContent(null)
                        }
                    }

                    Route.BrowseLibraries -> BrowseLibrariesRoute(
                        onExit = back,
                        openFreeCatalogs = openFreeCatalogs,
                        onFreeCatalogsOpened = { openFreeCatalogs = false },
                    )

                    Route.Vocabulary, Route.VocabularyReview -> VocabularyScreen(
                        repository = context.container.vocabulary,
                        onBack = back,
                        reviewOnly = route == Route.VocabularyReview,
                        onOpenSettings = { backStack.push(Route.VocabularySettings) },
                        onOpenPassage = openVocabularyPassage,
                    )

                    Route.Notes -> {
                        val notes by remember(context) { context.container.database.annotationDao().observeLibraryNotes() }
                            .collectAsStateWithLifecycle(initialValue = null)
                        LibraryNotesScreen(
                            notes = notes,
                            onBack = back,
                            dark = appIsDark,
                            palette = settings.highlightPalette,
                            onSave = { note, body, tint ->
                                scope.launch {
                                    val now = System.currentTimeMillis()
                                    val dao = context.container.database.annotationDao()
                                    val sync = context.container.bookOrbitAnnotationSync
                                    val change = { current: com.chmouel.liseur.data.db.BookAnnotation ->
                                        if (body.isBlank()) {
                                            if (current.kind == com.chmouel.liseur.data.db.AnnotationKind.BOOK_NOTE.name) {
                                                null
                                            } else {
                                                com.chmouel.liseur.reader.annotations.NoteText.cleared(current, tint)
                                                    .copy(updatedAt = now * 1000)
                                            }
                                        } else {
                                            val stamps = com.chmouel.liseur.reader.annotations.NoteText.stamps(current, body, now)
                                            current.copy(
                                                kind = if (current.kind == com.chmouel.liseur.data.db.AnnotationKind.BOOK_NOTE.name) {
                                                    current.kind
                                                } else {
                                                    com.chmouel.liseur.data.db.AnnotationKind.NOTE.name
                                                },
                                                note = body,
                                                tint = tint?.name ?: current.tint,
                                                noteCreatedAt = stamps.createdAt,
                                                noteUpdatedAt = stamps.updatedAt,
                                                updatedAt = now * 1000,
                                            )
                                        }
                                    }
                                    // The binding is resolved before the write, so a mark linked
                                    // to BookOrbit commits its local change and its queued push in
                                    // one transaction, from the stored binding since the notebook
                                    // has no open EPUB. The push is flushed after that.
                                    val ctx = bookOrbitBindingOf(context.container, note.bookId)
                                    val bookId = if (ctx != null) {
                                        sync.editOrDeleteWithPendingOp(ctx, note.id, note, change)
                                    } else {
                                        dao.editOrDelete(note.id, change)
                                    }
                                    if (bookId != null) {
                                        context.container.requestBookSync(bookId)
                                        if (ctx != null) sync.flushPending(ctx, note.id)
                                    }
                                }
                            },
                            onOpen = { note ->
                                scope.launch {
                                    val file = context.container.database.bookDao().getByUrl(note.bookId)?.openableUri()
                                    if (file == null) {
                                        android.widget.Toast.makeText(
                                            context, R.string.vocabulary_book_unavailable, android.widget.Toast.LENGTH_SHORT,
                                        ).show()
                                    } else {
                                        context.startActivity(ReaderActivity.intent(context, file, note.bookId, at = note.locatorJson))
                                    }
                                }
                            },
                            onDelete = { note ->
                                scope.launch {
                                    val sync = context.container.bookOrbitAnnotationSync
                                    // Resolved before the write for the same reason as an edit:
                                    // BookOrbit keeps the row until the queued delete reaches it,
                                    // so both writes commit together or not at all.
                                    val ctx = bookOrbitBindingOf(context.container, note.bookId)
                                    if (ctx != null) {
                                        sync.editOrDeleteWithPendingOp(ctx, note.id) { null }
                                    } else {
                                        context.container.database.annotationDao().deleteById(note.id)
                                    }
                                    context.container.requestBookSync(note.bookId)
                                    ctx?.let { sync.flushPending(it, note.id) }
                                }
                            },
                        )
                    }

                    Route.Stats -> {
                        val model: ReadingStatsViewModel = viewModel(
                            factory = ReadingStatsViewModel.factory(),
                        )
                        // The view model outlives the configuration change that a
                        // language switch is, so the week's first day is pushed in
                        // from here, where the locale is observable state.
                        val weekStart = localeWeekStart(LocalLocale.current.platformLocale)
                        LaunchedEffect(model, weekStart) { model.setWeekStart(weekStart) }
                        LiveStatsEffect(model)
                        val statsState by model.state.collectAsStateWithLifecycle()
                        ReadingStatsScreen(
                            state = statsState,
                            onOpenBook = { book ->
                                // Only a book this device has can be opened. A row
                                // the server counted and this library has no file
                                // for carries no tap target at all (ADR-0021), so
                                // this is belt and braces rather than a path taken.
                                book.bookUrl?.let { url ->
                                    backStack.push(Route.BookStats(url, book.title))
                                }
                            },
                            onBack = back.takeIf { shownTab == null },
                            onSelectRange = model::selectRange,
                            onSetWeeklyGoalMinutes = model::setWeeklyGoalMinutes,
                            onRetry = model::refreshServerInsights,
                            bottomBarSpace = if (shownTab != null) mainTabBarSpace() else 0.dp,
                        )
                    }

                    is Route.BookStats -> {
                        run {
                            val target = route
                            val model: ReadingStatsViewModel = viewModel(
                                factory = ReadingStatsViewModel.factory(),
                            )
                            val weekStart = localeWeekStart(LocalLocale.current.platformLocale)
                            LaunchedEffect(model, weekStart) { model.setWeekStart(weekStart) }
                            LiveStatsEffect(model)
                            val bookStatsState by remember(model, target.bookUrl) { model.forBook(target.bookUrl) }
                                .collectAsStateWithLifecycle()
                            val serverInsights by remember(model, target.bookUrl) {
                                model.serverEstimateFor(target.bookUrl)
                            }.collectAsStateWithLifecycle()
                            val statsRange by model.range.collectAsStateWithLifecycle()
                            BookReadingStatsScreen(
                                title = target.title,
                                state = bookStatsState,
                                onBack = back,
                                serverInsights = serverInsights,
                                range = statsRange,
                                onRetry = model::refreshServerInsights,
                            )
                        }
                    }

                    is Route.BookDetails -> {
                        val target = route
                        val model: BookDetailsViewModel = viewModel(factory = BookDetailsViewModel.factory())
                        val stats: ReadingStatsViewModel = viewModel(factory = ReadingStatsViewModel.factory())
                        LiveStatsEffect(stats)
                        val detailsState by remember(model, target.bookUrl) { model.details(target.bookUrl) }
                            .collectAsStateWithLifecycle()
                        val serverInsights by remember(stats, target.bookUrl) {
                            stats.serverEstimateFor(target.bookUrl)
                        }.collectAsStateWithLifecycle()
                        val library: LibraryViewModel = viewModel(factory = LibraryViewModel.Factory)
                        val libraryState by library.state.collectAsStateWithLifecycle()
                        val browserDownloads by library.browserDownloads.collectAsStateWithLifecycle()
                        browserDownloads.firstOrNull()?.let { BrowserDownloadDialog(it, library::dismissBrowserDownload) }
                        val detailsBook = (detailsState as? BookDetailsUiState.Ready)?.details?.book
                        val context = LocalContext.current
                        val audio by remember(target.bookUrl) {
                            context.container.recordings(target.bookUrl, playback = false).map { it.recordings }
                        }.collectAsStateWithLifecycle(emptyList())
                        BookDetailsScreen(
                            state = detailsState,
                            etaSeconds = serverInsights?.etaSeconds,
                            canDownload = detailsBook?.let { libraryState.canDownload(it) } ?: false,
                            download = libraryState.downloads[target.bookUrl],
                            onBack = back,
                            recordings = audio,
                            onOpen = { request ->
                                detailsBook?.openableUri()?.let {
                                    context.startActivity(ReaderActivity.intent(context, it, detailsBook.url, listening = request))
                                }
                            },
                            onDownload = { detailsBook?.let(library::download) },
                            onOpenStats = {
                                (detailsState as? BookDetailsUiState.Ready)?.details?.book?.let { book ->
                                    backStack.push(Route.BookStats(book.url, book.displayTitle))
                                }
                            },
                            onChooseFormat = { format -> detailsBook?.let { model.chooseFormat(it, format) } },
                            onSetReadingChoice = { choice, reset -> detailsBook?.let { library.setReadingChoice(it, choice, reset) } },
                            onSetEvaluation = { field, value -> detailsBook?.let { model.setEvaluation(it, field, value) } },
                            seriesOptions = libraryState.seriesOptions,
                            canResetSharedSeries = libraryState.canResetSharedSeries,
                            onSetSeries = library::setBookSeries,
                            onResetSeries = library::resetBookSeries,
                            onResetSharedSeries = library::resetBookSharedSeries,
                            onSaveMetadataEdits = { book, title, author, description, cover ->
                                model.saveMetadataEdits(book, title, author, description, cover)
                            },
                            onResetAllMetadataOverrides = { book ->
                                model.resetAllMetadataOverrides(book)
                                if (book.seriesOverridden || book.indexOverridden) {
                                    library.resetBookSeries(book)
                                }
                            },
                            editInitially = pendingEditDetailsUrl == target.bookUrl,
                            onInitialEditConsumed = {
                                if (pendingEditDetailsUrl == target.bookUrl) {
                                    pendingEditDetailsUrl = null
                                }
                            },
                            reviewPublicNote = { context.container.readingTracker.reviewPublicNote(target.bookUrl) },
                            extraSection = { section ->
                                context.container.readingTracker.BookDetailsSection(
                                    bookUrl = target.bookUrl,
                                    modifier = section,
                                    onOpenSettings = { backStack.push(Route.Hardcover) },
                                )
                            },
                        )
                    }

                    Route.Settings -> settingsRouteContent(false)

                    Route.SettingsSearch -> {
                        val hardcoverConnected by remember(context) {
                            context.container.readingTracker.connected
                        }.collectAsStateWithLifecycle(initialValue = false)
                        val searchContext = SearchContext(
                            columnsAvailable = widthClass().isAtLeastMedium,
                            dynamicColorAvailable = dynamicColorAvailable,
                            eInk = eInk,
                            vendorRefresh = context.container.eInkDisplay.vendor != null,
                            builtInDictionary = settings.definitionTarget == DefinitionTarget.BUILT_IN,
                            dictionaryLookup = settings.dictionaryLookupEnabled,
                            orientationLock = orientationLockHonoured(),
                            hardcoverConnected = hardcoverConnected,
                        )
                        SettingsSearchScreen(
                            entries = remember { SettingsEntries.all(flavorSettingsEntries) },
                            context = searchContext,
                            onOpen = { entry ->
                                if (backStack.lastOrNull { it != Route.SettingsSearch } == Route.SettingsBackup &&
                                    entry.page != Route.SettingsBackup
                                ) {
                                    settingsZipBackup.close()
                                }
                                SettingsFocus.key = entry.key
                                backStack.openSettingsResult(entry.page)
                            },
                            onBack = back,
                        )
                    }

                    Route.WatchedFolders -> {
                        // Through the ViewModel so that removing a folder, which
                        // walks SAF and can take a while, is not cancelled by a
                        // rotation part-way through.
                        val library: LibraryViewModel = viewModel(factory = LibraryViewModel.Factory)
                        val folders by library.libraryFolders.collectAsStateWithLifecycle(emptyList())
                        val folderPicker = rememberLauncherForActivityResult(
                            contract = ActivityResultContracts.OpenDocumentTree(),
                        ) { uri ->
                            if (uri != null) library.addFolder(uri)
                        }
                        val context = LocalContext.current
                        val unreachable by library.unreachableFolders.collectAsStateWithLifecycle()
                        val refreshing by library.foldersRefreshing.collectAsStateWithLifecycle()
                        WatchedFoldersScreen(
                            folders = folders,
                            onAddFolder = { folderPicker.launchPicker(context, null) },
                            onRemoveFolder = { library.removeFolder(it) },
                            onBack = back,
                            unreachable = unreachable,
                            refreshing = refreshing,
                            onRefresh = library::refreshFolders,
                            onOpenMissingBooks = { backStack.push(Route.MissingBooks) },
                        )
                    }

                    Route.MissingBooks -> {
                        val library: LibraryViewModel = viewModel(factory = LibraryViewModel.Factory)
                        val state by library.missingBooks.collectAsStateWithLifecycle()
                        MissingBooksScreen(
                            state = state,
                            cleanupResults = library.cleanupResults,
                            onFind = library::findMissingBooks,
                            onCleanUp = library::cleanUpMissingBooks,
                            onBack = back,
                        )
                    }

                    Route.ReadAloud -> {
                        context.container.readAloud.SettingsScreen(onBack = back)
                    }

                    Route.Translation -> {
                        context.container.translate.SettingsScreen(onBack = back)
                    }

                    Route.ReadingCompanion -> {
                        CompanionSettingsScreen(
                            server = context.container.companionServer,
                            store = context.container.companionStore,
                            onBack = back,
                            servicesPage = { leave ->
                                ServicesScreen(
                                    context.container.serverConnections,
                                    context.container.serviceAccounts,
                                    leave,
                                )
                            },
                        )
                    }

                    Route.Services -> {
                        ServicesScreen(
                            connections = context.container.serverConnections,
                            accounts = context.container.serviceAccounts,
                            onBack = back,
                        )
                    }

                    Route.SettingsBackup -> {
                        SettingsBackupScreen(
                            backup = settingsZipBackup,
                            onBack = back,
                        )
                    }

                    Route.HiddenBooks -> {
                        val library: LibraryViewModel = viewModel(factory = LibraryViewModel.Factory)
                        val hidden by library.hidden.collectAsStateWithLifecycle(emptyList())
                        HiddenBooksScreen(
                            hidden = hidden,
                            onUnhide = { library.unhide(it.url) },
                            onBack = back,
                        )
                    }

                    Route.ReadingNavigation -> {
                        ReadingNavigationScreen(
                            settings = settings,
                            pageTurnStyle = readerPrefs.pageTurnStyle,
                            vendorName = context.container.eInkDisplay.vendor,
                            onVolumeKeyMode = { scope.launch { repository.setVolumeKeyMode(it) } },
                            onOpenPageTaps = { backStack.push(Route.PageTaps) },
                            onOpenSelectionToolbar = { backStack.push(Route.SelectionToolbar) },
                            onPinchToResize = { scope.launch { repository.setPinchToResize(it) } },
                            onEdgeBrightness = { scope.launch { repository.setEdgeBrightness(it) } },
                            onReaderOrientation = { scope.launch { repository.setReaderOrientation(it) } },
                            onPageTurnStyle = { scope.launch { readerPreferences.setPageTurnStyle(it) } },
                            onResumeLastBook = { scope.launch { repository.setResumeLastBook(it) } },
                            onScrollMode = { scope.launch { repository.setScrollMode(it) } },
                            onKeepScreenOn = { scope.launch { repository.setKeepScreenOn(it) } },
                            onEInkMode = { scope.launch { repository.setEInkMode(it) } },
                            onColorEInk = { scope.launch { repository.setColorEInk(it) } },
                            onVendorRefresh = { scope.launch { repository.setVendorRefresh(it) } },
                            onDefinitionTarget = {
                                scope.launch { repository.setDefinitionTarget(it) }
                            },
                            onOpenVocabulary = { backStack.push(Route.VocabularySettings) },
                            onDictionaryOnLongPress = {
                                scope.launch { repository.setDictionaryOnLongPress(it) }
                            },
                            onDictionaryLookup = {
                                scope.launch { repository.setDictionaryLookupEnabled(it) }
                            },
                            onDictionaryBaseUrl = {
                                scope.launch { repository.setDictionaryBaseUrl(it) }
                            },
                            onDictionaryAltLanguage = {
                                scope.launch { repository.setDictionaryAltLanguage(it) }
                            },
                            onBack = back,
                        )
                    }

                    Route.ReadingAppearance -> {
                        ReadingAppearanceScreen(
                            prefs = readerPrefs,
                            appIsDark = appIsDark,
                            onTheme = { scope.launch { readerPreferences.setTheme(it) } },
                            onLightTheme = { scope.launch { readerPreferences.setLightTheme(it) } },
                            onDarkTheme = { scope.launch { readerPreferences.setDarkTheme(it) } },
                            onAutoNightMode = { scope.launch { readerPreferences.setAutoNightMode(it) } },
                            onNightSchedule = { start, end ->
                                scope.launch { readerPreferences.setNightSchedule(start, end) }
                            },
                            onCustomAccent = { scope.launch { readerPreferences.setCustomAccent(it) } },
                            onDimImagesInDark = {
                                scope.launch { readerPreferences.setDimImagesInDark(it) }
                            },
                            onFont = { scope.launch { readerPreferences.setFont(it) } },
                            onFontSize = { scope.launch { readerPreferences.setFontSize(it) } },
                            onLineHeight = { scope.launch { readerPreferences.setLineHeight(it) } },
                            onPageMargins = { scope.launch { readerPreferences.setPageMargins(it) } },
                            onTopMargin = { scope.launch { readerPreferences.setTopMargin(it) } },
                            onBottomMargin = { scope.launch { readerPreferences.setBottomMargin(it) } },
                            onVerticalMargins = { scope.launch { readerPreferences.setVerticalMargins(it) } },
                            onSyncVerticalMargins = {
                                scope.launch { readerPreferences.setSyncVerticalMargins(it) }
                            },
                            onBrightness = { slot, value ->
                                scope.launch { readerPreferences.setBrightness(slot, value) }
                            },
                            onBrightnessTimeout = {
                                scope.launch { readerPreferences.setBrightnessTimeout(it) }
                            },
                            onExpireBrightnessIfNeeded = {
                                scope.launch { readerPreferences.expireBrightnessIfNeeded() }
                            },
                            onColumnMode = { scope.launch { readerPreferences.setColumnMode(it) } },
                            onFooterMode = { scope.launch { readerPreferences.setFooterMode(it) } },
                            onFooterField = { slot, field ->
                                scope.launch { readerPreferences.setFooterField(slot, field) }
                            },
                            fineTypography = FineTypographyActions(
                                onTextAlignChanged = { scope.launch { readerPreferences.setTextAlign(it) } },
                                onHyphensChanged = { scope.launch { readerPreferences.setHyphens(it) } },
                                onFontWeightChanged = { scope.launch { readerPreferences.setFontWeight(it) } },
                                onLetterSpacingChanged = {
                                    scope.launch { readerPreferences.setLetterSpacing(it) }
                                },
                                onWordSpacingChanged = {
                                    scope.launch { readerPreferences.setWordSpacing(it) }
                                },
                                onParagraphSpacingChanged = {
                                    scope.launch { readerPreferences.setParagraphSpacing(it) }
                                },
                            ),
                            onBack = back,
                        )
                    }

                    Route.PageTaps -> {
                        NestedPage {
                            PageTapsScreen(
                                corners = settings.corners,
                                footerTap = settings.footerTap,
                                onFooterTap = { scope.launch { repository.setFooterTap(it); if (it != ReaderAction.DEFAULT && it != ReaderAction.DISABLED) context.container.usageReporting.capture(com.chmouel.liseur.insights.UsageEvent.READER_SHORTCUT_CONFIGURED, mapOf("surface" to "footer")) } },
                                onCorner = { corner, action -> scope.launch { repository.setCorner(corner, action); if (action != ReaderAction.DEFAULT && action != ReaderAction.DISABLED) context.container.usageReporting.capture(com.chmouel.liseur.insights.UsageEvent.READER_SHORTCUT_CONFIGURED, mapOf("surface" to "corner")) } },
                                onSize = { scope.launch { repository.setCornerSize(it) } },
                                onReset = { scope.launch { repository.resetReaderShortcuts() } },
                                tapZones = settings.tapZones,
                                tapSideWidth = settings.tapSideWidth,
                                onTapZones = { scope.launch { repository.setTapZones(it) } },
                                onTapSideWidth = { scope.launch { repository.setTapSideWidth(it) } },
                                onBack = back,
                            )
                        }
                    }

                    Route.VocabularySettings -> {
                        NestedPage {
                            VocabularySettingsScreen(settings, repository, onBack = back)
                        }
                    }

                    Route.SelectionToolbar -> {
                        NestedPage {
                            SelectionToolbarScreen(
                                layout = settings.selectionActionLayout,
                                onChanged = { change -> scope.launch { repository.updateSelectionActionLayout(change) } },
                                highlightPalette = settings.highlightPalette,
                                onHighlightTintToggled = { scope.launch { repository.toggleHighlightTint(it) } },
                                onHighlightDefaultTintChanged = {
                                    scope.launch { repository.setHighlightDefaultTint(it) }
                                },
                                onBack = back,
                            )
                        }
                    }

                    Route.ServerAccount -> {
                        ServerAccountRoute(onBack = back)
                    }

                    Route.GoogleDrive -> {
                        ServerAccountRoute(
                            onBack = back,
                            initialProvider = ServerProviderChoice.Flavor("google_drive"),
                        )
                    }

                    Route.Hardcover -> {
                        ServerAccountRoute(
                            onBack = back,
                            initialProvider = ServerProviderChoice.Flavor("hardcover"),
                        )
                    }

                    Route.About -> {
                        AboutScreen(
                            onBack = back,
                            onOpenSource = { context.openLink(SOURCE_URL.toUri()) },
                            onOpenSupport = { backStack.push(Route.Support) },
                            onOpenLicences = { backStack.push(Route.Licences) },
                        )
                    }

                    Route.Support -> {
                        val books by remember(context) {
                            context.container.libraryRepository.books
                        }.collectAsStateWithLifecycle(initialValue = emptyList())
                        val reading by remember(context) {
                            context.container.database.readingSessionDao().observeSupportReading()
                        }.collectAsStateWithLifecycle(initialValue = emptyList())
                        val shareText = stringResource(R.string.support_share_text, SOURCE_URL)
                        SupportScreen(
                            books = books,
                            reading = reading,
                            cardStamp = settingsState.value.cardStamp,
                            onCardStamp = { stamp -> scope.launch { repository.setCardStamp(stamp) } },
                            onBack = back,
                            nested = below == Route.About,
                            onSponsor = { context.openLink(SPONSOR_URL.toUri()) },
                            onStar = { context.openLink(SOURCE_URL.toUri()) },
                            onShare = {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                }
                                runCatching { context.startActivity(Intent.createChooser(send, null)) }
                            },
                            onReport = { context.openLink("$SOURCE_URL/issues/new/choose".toUri()) },
                            onRate = ratingAction(context),
                        )
                    }

                    Route.Licences -> {
                        LicencesScreen(onBack = back)
                    }
                }
            }
        },
    )
    shownTab?.let { tab ->
        // targetPage stays on the edge tab during overscroll
        val selected = if (pagerActive && atLibraryRoot) {
            swipeTabAt(pagerState.targetPage, hasSeries)
        } else {
            tab
        }
        MainTabBar(
            selected = selected,
            onSelect = selectTab,
            hasSeries = hasSeries,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
    SnackbarHost(
        hostState = bookFileSnackbar,
        modifier = Modifier.align(Alignment.BottomCenter).then(
            if (shownTab != null) Modifier.padding(bottom = mainTabBarSpace()) else Modifier.navigationBarsPadding(),
        ),
    )
    }
}

/** A screen change with no animation, for e-paper. */
private val NoTransition: ContentTransform = EnterTransition.None togetherWith ExitTransition.None

/**
 * Lets only the screen on top answer Back.
 *
 * Screens below the top one are still composed while a transition or a
 * predictive-back preview runs, and their own Back handlers — the library's
 * search, a series in reorder mode, the catalog browser's folders — would
 * otherwise still be listening. Each entry gets a child dispatcher that is
 * switched off unless that entry is the top of the stack, and `BackHandler`
 * finds its dispatcher through the same composition local.
 */
@Composable
private fun rememberTopEntryBackDecorator(backStack: List<Route>): NavEntryDecorator<Route> =
    remember(backStack) {
        NavEntryDecorator { entry ->
            val onTop = entry.contentKey == backStack.lastOrNull()?.contentKey
            val owner = rememberNavigationEventDispatcherOwner(enabled = onTop)
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner) {
                entry.Content()
            }
        }
    }


/** Opening a link must never take the app down with it. */
private fun android.content.Context.openLink(uri: Uri) {
    runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
}

@Composable
private fun LiveStatsEffect(model: ReadingStatsViewModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    DisposableEffect(model, context, lifecycle) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) model.clockChanged()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    LaunchedEffect(model, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            model.observeLiveInsights()
        }
    }
}

@Composable
private fun ServerAccountRoute(
    onBack: () -> Unit,
    initialProvider: ServerProviderChoice? = null,
    viewModel: ServerAccountViewModel = viewModel(factory = ServerAccountViewModel.Factory),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()

    ServerAccountScreen(
        state = state,
        librarySync = context.container.librarySync,
        initialProvider = initialProvider,
        onKindChange = viewModel::setKind,
        onUrlChange = viewModel::setUrl,
        onUsernameChange = viewModel::setUsername,
        onPasswordChange = viewModel::setPassword,
        onApiKeyChange = viewModel::setApiKey,
        onLiseurSyncSignInChange = viewModel::setLiseurSyncSignIn,
        onDeviceTokenChange = viewModel::setDeviceToken,
        onConnect = viewModel::connect,
        onRetryCapabilities = viewModel::retryCapabilities,
        onKoboToken = viewModel::setKoboToken,
        onSetUploadPolicy = viewModel::setUploadPolicy,
        onDisconnect = viewModel::disconnect,
        onSyncNow = viewModel::syncPositions,
        onAnswerConfirmation = viewModel::answerConfirmation,
        onAskDownloadAll = viewModel::askToDownloadAll,
        onDismissDownloadAll = viewModel::dismissDownloadAll,
        onDownloadAll = viewModel::downloadAll,
        onEditAddress = viewModel::editAddress,
        onCancelEditAddress = viewModel::cancelEditAddress,
        onCancelDownloadAll = viewModel::cancelDownloadAll,
        onDismissBatch = viewModel::dismissBatch,
        onKosyncUrlChange = viewModel::setKosyncUrl,
        onKosyncUsernameChange = viewModel::setKosyncUsername,
        onKosyncPasswordChange = viewModel::setKosyncPassword,
        onKosyncRegisterChange = viewModel::setKosyncRegister,
        onKosyncConnect = viewModel::connectKosync,
        onKosyncDisconnect = viewModel::disconnectKosync,
        onLocalNetworkRequestLaunched = viewModel::onLocalNetworkRequestLaunched,
        onLocalNetworkResult = viewModel::onLocalNetworkResult,
        onAskLocalNetworkAgain = viewModel::askLocalNetworkAgain,
        onRefreshLocalNetworkAccess = viewModel::refreshLocalNetworkAccess,
        onBack = onBack,
    )
}


@Composable
private fun LibraryRoute(
    bookFiles: BookFileActions,
    onOpenVocabulary: () -> Unit,
    onReviewVocabulary: () -> Unit,
    onOpenVocabularyPassage: (VocabularyOccurrence) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenNotes: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenTranslation: () -> Unit,
    onSyncNow: suspend () -> com.chmouel.liseur.data.remote.SyncOutcome,
    onOpenBookStats: (com.chmouel.liseur.data.db.Book) -> Unit,
    onOpenBookDetails: (com.chmouel.liseur.data.db.Book) -> Unit,
    onEditBookDetails: (com.chmouel.liseur.data.db.Book) -> Unit,
    onConnectServer: () -> Unit,
    onConnectEmptyLibrary: () -> Unit = onConnectServer,
    onOpenSyncSettings: () -> Unit = onConnectServer,
    onBrowseLibraries: () -> Unit,
    onStartWithFreeBooks: () -> Unit,
    onRestoreBackup: () -> Unit = {},
    tabs: MainTabsState,
    forcedView: MainTab? = null,
    onNavigateToTab: ((MainTab) -> Unit)? = null,
    widgetRequest: LaunchRequest? = null,
    onWidgetHandled: () -> Unit = {},
    viewModel: LibraryViewModel = viewModel(factory = LibraryViewModel.Factory),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigationGeneration = remember { LaunchRequests.shared.latestId }
    var readerStartsSeen by remember { mutableLongStateOf(LaunchRequests.shared.readerStarts) }
    var widgetShelfBook by remember { mutableStateOf<com.chmouel.liseur.data.db.Book?>(null) }
    LaunchedEffect(widgetRequest?.id) {
        // Drop the previous tap's book so only this request can reach the shelf.
        widgetShelfBook = null
        val request = widgetRequest ?: return@LaunchedEffect
        val url = request.bookUrl ?: return@LaunchedEffect
        val book = context.container.database.bookDao().getByUrl(url)
        if (!LaunchRequests.shared.owns(request)) return@LaunchedEffect
        if (book != null && !book.hidden && !book.archived) {
            widgetShelfBook = book
        } else {
            onWidgetHandled()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val listenScope = rememberCoroutineScope()
    val listening = remember { object { var job: Job? = null } }
    if (forcedView == null) {
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> readerStartsSeen = LaunchRequests.shared.readerStarts
                    Lifecycle.Event.ON_RESUME -> viewModel.refreshIfStale()
                    Lifecycle.Event.ON_STOP -> viewModel.forgetPendingOpen()
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                viewModel.forgetPendingOpen()
            }
        }
    }

    val openBook = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            // The reader is not opened here any more. What was picked
            // may be a book the library already has under the other
            // spelling SAF gives one file, and opening the URI that was
            // picked recorded the reading against an entry the shelf
            // could not show (issue #147). The answer comes back below.
            viewModel.importBook(uri)
        }
    }

    if (forcedView == null) {
        val openImported by viewModel.openImported.collectAsStateWithLifecycle()
        LaunchedEffect(openImported) {
            val open = openImported ?: return@LaunchedEffect
            viewModel.openImportedHandled()
            context.startActivity(
                ReaderActivity.intent(context, open.url, open.bookUrl ?: open.url),
            )
        }
    }

    val browserDownloads by viewModel.browserDownloads.collectAsStateWithLifecycle()
    browserDownloads.firstOrNull()?.let { BrowserDownloadDialog(it, viewModel::dismissBrowserDownload) }

    val snackbarHost = remember { SnackbarHostState() }
    val downloadFailed by rememberUpdatedState(stringResource(R.string.download_failed_open))
    LaunchedEffect(viewModel, snackbarHost) {
        viewModel.failedOpens.collect { book ->
            snackbarHost.showSnackbar(downloadFailed.format(book.title))
        }
    }

    val pickedWebPage by viewModel.pickedWebPage.collectAsStateWithLifecycle()
    if (pickedWebPage) {
        AlertDialog(
            onDismissRequest = viewModel::dismissPickedWebPage,
            text = { Text(stringResource(R.string.import_web_page)) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissPickedWebPage) { Text(stringResource(android.R.string.ok)) }
            },
        )
    }

    val alreadyShelved by viewModel.alreadyShelved.collectAsStateWithLifecycle()
    alreadyShelved?.let { book ->
        AlertDialog(
            onDismissRequest = { viewModel.alreadyShelvedHandled() },
            title = { Text(stringResource(R.string.already_shelved_title)) },
            text = { Text(stringResource(R.string.already_shelved_message, book.title)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.alreadyShelvedHandled()
                    book.openableUri()?.let {
                        context.startActivity(ReaderActivity.intent(context, it, book.url))
                    }
                }) {
                    Text(stringResource(R.string.already_shelved_open))
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.alreadyShelvedHandled() }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    val addFolder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) viewModel.addFolder(uri)
    }

    if (forcedView == null) {
        LaunchedEffect(viewModel, lifecycleOwner) {
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.openRequests.collect { request ->
                    viewModel.forgetPendingOpen()
                    if (LaunchRequests.shared.latestId != navigationGeneration) return@collect
                    if (LaunchRequests.shared.readerStarts != readerStartsSeen) return@collect
                    val book = request.book
                    book.openableUri()?.let {
                        context.startActivity(
                            ReaderActivity.intent(
                                context,
                                it,
                                book.url,
                                listening = ListeningRequest.Resume.takeIf { request.resumeListening },
                            ),
                        )
                    }
                }
            }
        }
    }
    // Which series is open, if any. Kept here rather than on the back
    // stack because it is a step inside the library rather than away from
    // it: the same view model, the same books, one level down.
    var openSeriesKey by rememberSaveable { mutableStateOf<String?>(null) }
    val liveSeries = openSeriesKey?.let { key -> state.series.firstOrNull { it.key == key } }
    val reorder by viewModel.reorder.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val renamingSeries by viewModel.renamingSeries.collectAsStateWithLifecycle()

    // A rename moves the shelf: it is keyed by name, so the old key
    // stops matching the moment the catalog refresh lands. Following it
    // is the difference between renaming a series and being thrown out
    // of it.
    LaunchedEffect(viewModel) {
        viewModel.renamedSeries.collect { key ->
            if (openSeriesKey != null) openSeriesKey = key
        }
    }

    // The lookup is by name, so a catalog refresh that renames the
    // series — or the last volume being refiled out of it — turns it
    // null and takes the screen with it. Harmless while reading; with an
    // unsaved draft on it, that is losing the reader's work without a
    // word. So the last shelf seen is held while the mode is open.
    val pinnedSeries = remember { mutableStateOf<SeriesShelf?>(null) }
    if (liveSeries != null) pinnedSeries.value = liveSeries
    // Pinned through a rename too: between the request and the refresh
    // that answers it, no shelf has either name.
    val openSeries = liveSeries
        ?: pinnedSeries.value?.takeIf { reorder != null || renamingSeries }

    LaunchedEffect(liveSeries == null, reorder != null, openSeriesKey) {
        if (openSeriesKey != null && liveSeries == null && reorder != null) {
            viewModel.seriesWentAway()
            openSeriesKey = null
        }
    }

    var seriesSheetBook by remember { mutableStateOf<com.chmouel.liseur.data.db.Book?>(null) }
    var seriesServerDelete by remember { mutableStateOf<com.chmouel.liseur.data.db.Book?>(null) }
    var seriesLocalDelete by remember { mutableStateOf<com.chmouel.liseur.data.db.Book?>(null) }
    var seriesRemoveDownload by remember { mutableStateOf<com.chmouel.liseur.data.db.Book?>(null) }
    var seriesRemoveFromLibrary by remember {
        mutableStateOf<com.chmouel.liseur.data.db.Book?>(null)
    }
    var seriesSheetRefile by remember { mutableStateOf<com.chmouel.liseur.data.db.Book?>(null) }
    val seriesExtras by viewModel.openSeriesExtras.collectAsStateWithLifecycle()

    if (openSeries != null) {
        if (forcedView != null) SideEffect { tabs.libraryBar = false }
        // Yields to reorder mode's own handler, which cancels the draft
        // before anything leaves the screen.
        BackHandler(enabled = reorder == null) { openSeriesKey = null }
        SeriesScreen(
            snackbarHost = snackbarHost,
            shelf = openSeries,
            downloads = state.downloads,
            extras = seriesExtras,
            deleteFailures = viewModel.deleteFailures,
            canDownload = state.canDownload,
            onBack = { openSeriesKey = null },
            onVolumeSelected = { book ->
                val local = book.openableUri()
                if (local != null) {
                    context.startActivity(ReaderActivity.intent(context, local, book.url))
                } else {
                    viewModel.downloadAndOpen(book)
                }
            },
            onVolumeLongPress = { seriesSheetBook = it },
            onDownloadMissing = { viewModel.downloadMissing(openSeries) },
            onMarkSeriesRead = { viewModel.setSeriesFinished(openSeries, true) },
            onSetSeriesStatus = { viewModel.setSeriesReadingChoice(openSeries, it) },
            onArchiveSeries = {
                viewModel.setSeriesArchived(openSeries, true)
                openSeriesKey = null
            },
            reorder = reorder,
            onStartReorder = { viewModel.startReorder(openSeries) },
            onMoveVolume = viewModel::moveVolume,
            onCommitReorder = viewModel::commitReorder,
            onCancelReorder = viewModel::cancelReorder,
            hasCustomNumbers = openSeries.volumes.any { it.book.indexOverridden },
            onClearCustomNumbers = { viewModel.clearCustomVolumeNumbers(openSeries) },
            canRename = state.canRenameSeries &&
                openSeries.volumes.all { it.book.seriesId != null },
            onRenameSeries = { name -> viewModel.renameSeries(openSeries, name) },
            onResetSeriesName = { viewModel.resetSeriesName(openSeries) },
            notice = notice,
            onNoticeShown = viewModel::noticeShown,
        )
        seriesSheetBook?.let { book ->
            BookActionsSheet(
                book = book,
                progress = state.readingProgress[book.url],
                downloading = book.url in state.downloads,
                canDownload = state.canDownload,
                canDeleteFromServer = state.canDeleteFromServer,
                serverDeleteNeedsReconnect = state.serverDeleteNeedsReconnect,
                canUploadToServer = state.canUploadToServer,
                uploading = book.url in state.uploading,
                uploadHeld = book.url in state.uploadHeld,
                refusal = state.refusedUploads[book.url],
                onDismiss = { seriesSheetBook = null },
                onDownload = { viewModel.download(book); seriesSheetBook = null },
                onCancelDownload = { viewModel.cancelDownload(book); seriesSheetBook = null },
                onRemoveDownload = { seriesRemoveDownload = book; seriesSheetBook = null },
                onSetReadingChoice = { choice, reset -> viewModel.setReadingChoice(book, choice, reset) },
                onSetArchived = { viewModel.setArchived(book, it); seriesSheetBook = null },
                onOpenStats = { onOpenBookStats(book); seriesSheetBook = null },
                onOpenDetails = { onOpenBookDetails(book); seriesSheetBook = null },
                onEditDetails = { onEditBookDetails(book); seriesSheetBook = null },
                onTranslationSettings = onOpenTranslation,
                onShareFile = { bookFiles.share(book); seriesSheetBook = null },
                onSaveCopy = { bookFiles.save(book); seriesSheetBook = null },
                // Refiling from inside a series is chiefly how a volume
                // that landed on the wrong shelf gets off it, so it is
                // offered here as well as on the shelf.
                onEditSeries = { seriesSheetRefile = book; seriesSheetBook = null },
                onDeleteLocal = { seriesLocalDelete = book; seriesSheetBook = null },
                onRemoveFromLibrary = {
                    seriesRemoveFromLibrary = book
                    seriesSheetBook = null
                },
                // The same warning the shelf puts in front of it. An
                // action offered here and answered nowhere would be a
                // button that quietly does nothing.
                onDeleteFromServer = {
                    seriesServerDelete = book
                    seriesSheetBook = null
                },
                onUploadToServer = {
                    viewModel.uploadToServer(book)
                    seriesSheetBook = null
                },
            )
        }
        seriesSheetRefile?.let { book ->
            SeriesPickerSheet(
                book = book,
                options = state.seriesOptions,
                canResetSharedSeries = state.canResetSharedSeries,
                onConfirm = { name, index ->
                    viewModel.setBookSeries(book, name, index)
                    seriesSheetRefile = null
                },
                onReset = {
                    viewModel.resetBookSeries(book)
                    seriesSheetRefile = null
                },
                onResetShared = {
                    viewModel.resetBookSharedSeries(book)
                    seriesSheetRefile = null
                },
                onDismiss = { seriesSheetRefile = null },
            )
        }
        seriesServerDelete?.let { book ->
            ConfirmServerDeleteDialog(
                book = book,
                canForgetReading = state.canForgetServerReading,
                deletesWholeBook = state.serverDeletesWholeBook,
                onConfirm = { forgetReading ->
                    viewModel.deleteFromServer(book, forgetReading)
                    seriesServerDelete = null
                },
                onDismiss = { seriesServerDelete = null },
            )
        }
        seriesLocalDelete?.let { book ->
            ConfirmLocalDeleteDialog(
                book = book,
                onConfirm = {
                    viewModel.deleteLocalBook(book)
                    seriesLocalDelete = null
                },
                onDismiss = { seriesLocalDelete = null },
            )
        }
        seriesRemoveFromLibrary?.let { book ->
            ConfirmRemoveFromLibraryDialog(
                book = book,
                onConfirm = {
                    viewModel.removeFromLibrary(book)
                    seriesRemoveFromLibrary = null
                },
                onDismiss = { seriesRemoveFromLibrary = null },
            )
        }
        seriesRemoveDownload?.let { book ->
            ConfirmRemoveDownloadDialog(
                book = book,
                onConfirm = {
                    viewModel.removeDownload(book)
                    seriesRemoveDownload = null
                },
                onDismiss = { seriesRemoveDownload = null },
            )
        }
        return
    }

    // Until translation works, the Play build offers to turn it on from here.
    val translate = context.container.translate
    val translateReady by translate.ready.collectAsStateWithLifecycle()
    val translationChosen by translate.chosen.collectAsStateWithLifecycle()
    var settingUpTranslation by rememberSaveable { mutableStateOf(false) }
    if (settingUpTranslation) {
        translate.SetupSheet(onDismiss = { settingUpTranslation = false }, onMore = onOpenTranslation)
    }

    val pulse by viewModel.pulse.collectAsStateWithLifecycle()
    val heroDetail by viewModel.heroDetail.collectAsStateWithLifecycle()
    val homeQuote by viewModel.homeQuote.collectAsStateWithLifecycle()
    val homeVocabulary by viewModel.homeVocabulary.collectAsStateWithLifecycle()
    val sampleEntries by viewModel.sampleCatalog.collectAsStateWithLifecycle()
    val sampleProgress by viewModel.sampleProgress.collectAsStateWithLifecycle()
    val sampleFailed by viewModel.sampleFailed.collectAsStateWithLifecycle()
    val sampleOpened by viewModel.sampleOpened.collectAsStateWithLifecycle()
    var editingVocabularyId by rememberSaveable { mutableStateOf<Long?>(null) }
    editingVocabularyId?.let { id ->
        VocabularyWordEditor(context.container.vocabulary, id) { editingVocabularyId = null }
    }
    LibraryScreen(
        state = state,
        pulse = pulse,
        heroDetail = heroDetail,
        homeQuote = homeQuote,
        onOpenQuote = { quote ->
            quote.book.openableUri()?.let {
                context.startActivity(ReaderActivity.intent(context, it, quote.book.url, at = quote.locatorJson))
            }
        },
        onEditQuoteNote = { quote ->
            quote.book.openableUri()?.let {
                context.startActivity(
                    ReaderActivity.intent(
                        context = context,
                        url = it,
                        id = quote.book.url,
                        at = quote.locatorJson,
                        editAnnotationId = quote.annotationId,
                    ),
                )
            }
        },
        onAnotherQuote = viewModel::anotherQuote,
        homeVocabulary = homeVocabulary,
        onReviewVocabulary = onReviewVocabulary,
        onRateVocabulary = viewModel::rateHomeVocabulary,
        vocabularyMenu = { id, expanded, onDismiss ->
            VocabularyWordMenu(
                context.container.vocabulary, id, expanded, onDismiss, onOpenVocabularyPassage,
                onEdit = { editingVocabularyId = it },
            )
        },
        onTranslationSettings = onOpenTranslation,
        onSetUpTranslation = { settingUpTranslation = true }.takeIf {
            com.chmouel.liseur.translate.shouldOfferTranslationSetup(
                translate.offersSetup,
                translationChosen,
                translateReady,
            )
        },
        onAddBook = { openBook.launchPicker(context, arrayOf("application/epub+zip")) },
        onAddFolder = { addFolder.launchPicker(context, null) },
        onBookSelected = { book ->
            book.openableUri()?.let {
                context.startActivity(ReaderActivity.intent(context, it, book.url))
            }
        },
        onResumeListening = { book ->
            book.openableUri()?.let {
                context.startActivity(
                    ReaderActivity.intent(
                        context,
                        it,
                        book.url,
                        listening = ListeningRequest.Resume,
                    ),
                )
            }
        },
        onListen = { book ->
            val uri = book.openableUri()
            if (uri != null && listening.job?.isActive != true) {
                val readerStarts = LaunchRequests.shared.readerStarts
                listening.job = listenScope.launch {
                    val request = context.container.listeningRequestFor(book.url)
                    // The reader may have been opened another way while the recordings were looked up.
                    if (LaunchRequests.shared.readerStarts == readerStarts &&
                        lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                    ) {
                        context.startActivity(ReaderActivity.intent(context, uri, book.url, listening = request))
                    }
                }
            }
        },
        onOpenSettings = onOpenSettings,
        onOpenNotes = onOpenNotes,
        onOpenStats = onOpenStats,
        onOpenVocabulary = onOpenVocabulary,
        onOpenBookStats = onOpenBookStats,
        onOpenBookDetails = onOpenBookDetails,
        onEditBookDetails = onEditBookDetails,
        onShareBookFile = bookFiles.share,
        onSaveBookCopy = bookFiles.save,
        onConnectServer = onConnectServer,
        onConnectEmptyLibrary = onConnectEmptyLibrary,
        onOpenSyncSettings = onOpenSyncSettings,
        onBrowseLibraries = onBrowseLibraries,
        onStartWithFreeBooks = onStartWithFreeBooks,
        samples = SamplePicker(
            sampleEntries,
            sampleProgress,
            sampleFailed,
            viewModel::openSample,
            viewModel::cancelSample,
            sampleOpened,
        ),
        onRestoreBackup = onRestoreBackup,
        onDownload = viewModel::download,
        onCancelDownload = viewModel::cancelDownload,
        onRemoveDownload = viewModel::removeDownload,
        onSetReadingChoice = viewModel::setReadingChoice,
        onSetArchived = viewModel::setArchived,
        onDeleteLocal = viewModel::deleteLocalBook,
        onRemoveFromLibrary = viewModel::removeFromLibrary,
        onUnhide = viewModel::unhide,
        hiddenBooks = viewModel.hiddenBooks,
        onDeleteFromServer = viewModel::deleteFromServer,
        onUploadToServer = viewModel::uploadToServer,
        onUploadPending = viewModel::uploadPending,
        onUploadPendingAlways = viewModel::uploadPendingAlways,
        onDismissUploadPrompt = viewModel::dismissUploadPrompt,
        onDismissCatalogPartial = viewModel::dismissCatalogPartial,
        deleteFailures = viewModel.deleteFailures,
        onRefresh = viewModel::refreshAll,
        onSyncNow = onSyncNow,
        onSetSort = viewModel::setSort,
        onToggleSortDirection = viewModel::toggleSortDirection,
        onDownloadAndOpen = { book, resumeListening -> viewModel.downloadAndOpen(book, resumeListening) },
        snackbarHost = snackbarHost,
        sentUp = viewModel.sentUp,
        uploadRefusals = viewModel.uploadRefusals,
        onRefusalShown = viewModel::refusalSeen,
        onPendingOpenHandled = viewModel::forgetPendingOpen,
        onSearchQueryChange = viewModel::setSearchQuery,
        onToggleFilter = viewModel::toggleFilter,
        onSetGroupBySeries = viewModel::setGroupBySeries,
        onShowSeries = viewModel::showSeries,
        onSetShelfGrouping = viewModel::setShelfGrouping,
        onSetReadingFilter = viewModel::setReadingFilter,
        onSetHomeFilter = viewModel::setHomeFilter,
        onSetLayout = viewModel::setLayout,
        tabs = tabs,
        forcedView = forcedView,
        onNavigateToTab = onNavigateToTab,
        onClearFilters = viewModel::clearFilters,
        onSetSearchActive = viewModel::setSearchActive,
        onSeriesSelected = { shelf ->
            viewModel.openSeries(shelf)
            openSeriesKey = shelf.key
        },
        notice = notice,
        onNoticeShown = viewModel::noticeShown,
        widgetBook = widgetShelfBook?.takeIf { book ->
            widgetRequest?.let { it.bookUrl == book.url && LaunchRequests.shared.owns(it) } == true
        },
        onWidgetBookHandled = {
            widgetShelfBook = null
            // A newer tap may have arrived after this book was composed; only the current one may open.
            val current = widgetRequest?.let(LaunchRequests.shared::owns) == true
            if (current) onWidgetHandled()
            current
        },
    )
}

/**
 * The BookOrbit binding of [bookUrl], without opening the book: the notebook edits
 * and deletes marks it has no EPUB context for. Null when this device has no binding.
 */
private suspend fun bookOrbitBindingOf(container: AppContainer, bookUrl: String): BookOrbitCfiContext? =
    try {
        container.bookOrbitCfis.capture(bookUrl)
    } catch (error: IOException) {
        null
    }
