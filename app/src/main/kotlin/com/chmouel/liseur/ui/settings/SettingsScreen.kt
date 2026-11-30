package com.chmouel.liseur.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SpaceDashboard
import androidx.compose.material.icons.outlined.TextFormat
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chmouel.liseur.BuildConfig
import com.chmouel.liseur.R
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.KosyncPeer
import com.chmouel.liseur.data.db.LibraryFolder
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.remote.PositionSyncStatus
import com.chmouel.liseur.data.remote.ServerKind
import com.chmouel.liseur.data.remote.SyncFailure
import com.chmouel.liseur.data.remote.SyncReport
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.data.settings.ReaderThemeChoice
import com.chmouel.liseur.data.settings.ThemeMode
import com.chmouel.liseur.domain.LibraryLayout
import com.chmouel.liseur.domain.LibraryScope
import com.chmouel.liseur.domain.LibraryStyle
import com.chmouel.liseur.ui.library.styles.LibraryStyleSheet
import com.chmouel.liseur.ui.library.styles.label
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.reading.label
import com.chmouel.liseur.ui.navigation.Route
import com.chmouel.liseur.ui.settings.search.ExpandForSettingsFocus
import com.chmouel.liseur.ui.settings.search.SettingsEntries
import com.chmouel.liseur.ui.settings.search.settingsAnchor
import com.chmouel.liseur.ui.windowWidth
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

private const val LISEUR_SYNC_REPO_URL = "https://github.com/chmouel/liseur-sync"

/** Everything about the app that is not about one particular book. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    readingThemeChoice: ReaderThemeChoice,
    dynamicColorAvailable: Boolean,
    onThemeMode: (ThemeMode) -> Unit,
    onDynamicColor: (Boolean) -> Unit,
    onLibraryScope: (LibraryScope) -> Unit = {},
    onLibraryLayout: (LibraryLayout) -> Unit = {},
    /** A few of the reader's books, whose covers fill the style previews. */
    books: List<Book> = emptyList(),
    appLanguage: AppLanguage = AppLanguage.SYSTEM,
    onAppLanguage: (AppLanguage) -> Unit = {},
    onOpenAccount: () -> Unit,
    onOpenReadingAppearance: () -> Unit,
    onOpenReadingNavigation: () -> Unit,
    onOpenWatchedFolders: () -> Unit = {},
    onOpenHiddenBooks: () -> Unit,
    libraryFolders: Flow<List<LibraryFolder>>,
    hiddenBooks: Flow<List<Book>> = emptyFlow(),
    onOpenSettingsBackup: () -> Unit,
    server: Flow<RemoteServer?>,
    onOpenAbout: () -> Unit,
    onOpenSupport: () -> Unit,
    /** Null when Settings is a tab of the bottom bar, which has no way back. */
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** The room the bottom bar covers, navigation bar included. */
    bottomBarSpace: Dp = 0.dp,
    onOpenSearch: () -> Unit = {},
    /** Rows a build flavor adds to Reading: read aloud, in both builds. */
    flavorReadingRows: @Composable () -> Unit = {},
    /** Rows for the AI features and the services they use: translation, the reading companion, servers and keys. */
    intelligenceRows: @Composable () -> Unit = {},
    serverSyncStatus: Flow<PositionSyncStatus> = flowOf(PositionSyncStatus.Idle),
    serverSyncReport: Flow<SyncReport> = flowOf(SyncReport()),
    kosyncPeer: Flow<KosyncPeer?> = flowOf(null),
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val folders by libraryFolders.collectAsStateWithLifecycle(emptyList())
    val hidden by hiddenBooks.collectAsStateWithLifecycle(emptyList())
    var choosingStyle by remember { mutableStateOf(false) }

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = stringResource(R.string.back),
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onOpenSearch) {
                        Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.settings_search))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    // widthIn must come before fillMaxWidth: fillMaxSize would
                    // pin the width to the window first, leaving the cap with a
                    // fixed constraint it cannot narrow.
                    .widthIn(max = contentWidthCap(windowWidth()))
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    // Settings rows are a column of sentences. Run across a
                    // tablet they become a column of sentences with a foot of
                    // nothing after each one, and the switch at the end is a
                    // reach away from the label that explains it.
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp + (bottomBarSpace - padding.calculateBottomPadding()).coerceAtLeast(0.dp)),
            ) {
                SettingsGroup(stringResource(R.string.settings_appearance)) {
                    ChipRow(
                        title = stringResource(R.string.settings_theme),
                        options = ThemeMode.entries,
                        selected = settings.themeMode,
                        label = { stringResource(it.label) },
                        onSelected = onThemeMode,
                        modifier = Modifier.settingsAnchor(SettingsEntries.Theme),
                        icon = { Icon(Icons.Outlined.Contrast, contentDescription = null) },
                    )
                    RowDivider()
                    ChipRow(
                        title = stringResource(R.string.settings_library_layout),
                        subtitle = stringResource(R.string.settings_library_layout_detail),
                        options = LibraryScope.entries,
                        selected = settings.libraryLayout.scope,
                        label = { stringResource(it.label) },
                        onSelected = onLibraryScope,
                        modifier = Modifier.settingsAnchor(SettingsEntries.LibraryScope),
                        icon = { Icon(Icons.Outlined.SpaceDashboard, contentDescription = null) },
                    )
                }

                SettingsGroup(stringResource(R.string.settings_reading)) {
                    // The theme above is the app's, and the page has one of
                    // its own; a reader who turns this screen dark and finds
                    // their books still white has nowhere to look unless
                    // this row says where. Naming the "Aa" button here is
                    // half of what it is for.
                    ConnectionRow(
                        icon = { Icon(Icons.Outlined.TextFormat, contentDescription = null) },
                        title = stringResource(R.string.settings_reading_appearance),
                        subtitle = stringResource(
                            R.string.settings_reading_appearance_current,
                            stringResource(readingThemeChoice.label),
                        ),
                        onClick = onOpenReadingAppearance,
                        modifier = Modifier.settingsAnchor(SettingsEntries.ReadingAppearance),
                    )
                    RowDivider()
                    // The section behind this row had grown to eight
                    // switches, a chip row and two rows that only some
                    // screens ever show, which is a list to be read
                    // through rather than a place to go. The dictionary
                    // went with it: looking a word up is something you
                    // do with a book open.
                    ConnectionRow(
                        icon = {
                            Icon(
                                Icons.AutoMirrored.Outlined.MenuBook,
                                contentDescription = null,
                            )
                        },
                        title = stringResource(R.string.settings_reading_navigation),
                        // Which side turns the page is nothing to a
                        // scrolled book, so a scrolling reader is told
                        // that instead of a side that does not apply.
                        subtitle = if (settings.scrollMode) {
                            stringResource(R.string.settings_reading_navigation_scrolling)
                        } else {
                            stringResource(
                                R.string.settings_reading_navigation_paged,
                                stringResource(settings.tapZones.label),
                            )
                        },
                        onClick = onOpenReadingNavigation,
                        modifier = Modifier.settingsAnchor(SettingsEntries.ReadingNavigation),
                    )
                    flavorReadingRows()
                }

                val showLibraryHelp = remember { mutableStateOf(false) }
                if (showLibraryHelp.value) {
                    val uriHandler = LocalUriHandler.current
                    val helpBody = stringResource(
                        R.string.settings_library_help_body,
                        LISEUR_SYNC_REPO_URL,
                    )
                    AlertDialog(
                        onDismissRequest = { showLibraryHelp.value = false },
                        title = { Text(stringResource(R.string.settings_library_help_title)) },
                        text = {
                            // The address is part of the sentence; mark it
                            // up after the fact so translations can move it.
                            val linkColor = MaterialTheme.colorScheme.primary
                            val annotated = remember(helpBody) {
                                buildAnnotatedString {
                                    append(helpBody)
                                    val start = helpBody.indexOf(LISEUR_SYNC_REPO_URL)
                                    if (start >= 0) {
                                        addLink(
                                            LinkAnnotation.Url(LISEUR_SYNC_REPO_URL),
                                            start,
                                            start + LISEUR_SYNC_REPO_URL.length,
                                        )
                                        addStyle(
                                            SpanStyle(color = linkColor),
                                            start,
                                            start + LISEUR_SYNC_REPO_URL.length,
                                        )
                                    }
                                }
                            }
                            ClickableText(
                                text = annotated,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                                onClick = { offset ->
                                    annotated
                                        .getLinkAnnotations(offset, offset)
                                        .firstOrNull()
                                        ?.let { uriHandler.openUri(LISEUR_SYNC_REPO_URL) }
                                },
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = { showLibraryHelp.value = false }) {
                                Text(stringResource(R.string.dismiss))
                            }
                        },
                    )
                }
                SettingsGroup(
                    title = stringResource(R.string.settings_library),
                    onHelp = { showLibraryHelp.value = true },
                    helpDescription = stringResource(R.string.settings_library_help_title),
                ) {
                    ConnectionRow(
                        icon = { Icon(Icons.Outlined.Dashboard, contentDescription = null) },
                        title = stringResource(R.string.library_style),
                        subtitle = stringResource(
                            R.string.settings_library_style_current,
                            stringResource(
                                (
                                    settings.libraryLayout.style.takeUnless { it == LibraryStyle.HOME }
                                        ?: LibraryStyle.CLASSIC
                                    ).label,
                            ),
                        ),
                        onClick = { choosingStyle = true },
                        modifier = Modifier.settingsAnchor(SettingsEntries.LibraryStyle),
                    )
                    RowDivider()
                    ConnectionRow(
                        icon = {
                            Icon(
                                Icons.Outlined.FolderOpen,
                                contentDescription = null,
                            )
                        },
                        title = stringResource(R.string.library_folders),
                        subtitle = if (folders.isEmpty()) {
                            stringResource(R.string.library_folders_empty)
                        } else {
                            pluralStringResource(
                                R.plurals.library_folders_count,
                                folders.size,
                                folders.size,
                            )
                        },
                        onClick = onOpenWatchedFolders,
                        modifier = Modifier.settingsAnchor(SettingsEntries.LibraryFolders),
                    )
                    RowDivider()
                    val catalog by server.collectAsStateWithLifecycle(null)
                    val syncStatus by serverSyncStatus.collectAsStateWithLifecycle(PositionSyncStatus.Idle)
                    val syncReport by serverSyncReport.collectAsStateWithLifecycle(SyncReport())
                    val peer by kosyncPeer.collectAsStateWithLifecycle(null)
                    val paired = peer != null && catalog?.kind?.hostsKosyncPeer == true
                    val rowState = resolveBookServerRowState(
                        server = catalog,
                        syncStatus = syncStatus,
                        syncReport = syncReport,
                        paired = paired,
                    )
                    val serverSummary = catalog?.let { current ->
                        val (labelRes, tone) = serverConnectionBadge(rowState)
                        ConnectedProviderSummary(
                            choice = ServerProviderChoice.Remote(current.kind),
                            title = stringResource(current.kind.labelRes()),
                            detailSubtitle = bookServerRowSubtitle(current, rowState, syncStatus, syncReport, paired),
                            badge = ProviderStatusBadge(
                                label = stringResource(labelRes),
                                tone = tone,
                            ),
                        )
                    }
                    val flavorSummaries = rememberFlavorConnectedProviders()
                    val resolvedRow = resolveUnifiedBookServerRow(
                        providers = listOfNotNull(serverSummary) + flavorSummaries,
                        disconnectedSubtitle = stringResource(R.string.settings_account_detail),
                    )
                    ConnectionRow(
                        icon = {
                            when (val choice = resolvedRow.primaryChoice) {
                                is ServerProviderChoice.Remote ->
                                    ServerKindLogo(choice.kind, Modifier.size(28.dp))
                                is ServerProviderChoice.Flavor ->
                                    FlavorProviderLogo(choice.providerId, Modifier.size(28.dp))
                                null ->
                                    Icon(Icons.Outlined.CloudDownload, contentDescription = null)
                            }
                        },
                        title = stringResource(R.string.server_account),
                        subtitle = resolvedRow.subtitle,
                        subtitleError = resolvedRow.subtitleError,
                        onClick = onOpenAccount,
                        badge = resolvedRow.badge?.let { badge ->
                            { ConnectionStatusBadge(label = badge.label, tone = badge.tone) }
                        },
                        modifier = Modifier.settingsAnchor(SettingsEntries.ServerAccount),
                    )
                }

                SettingsGroup(stringResource(R.string.settings_intelligence)) {
                    intelligenceRows()
                }

                // What most people set once or never, folded away so the
                // sections above stay short enough to take in at a glance.
                var advancedOpen by rememberSaveable { mutableStateOf(false) }
                ExpandForSettingsFocus(Route.Settings) { advancedOpen = true }
                SettingsExpandableGroup(
                    title = stringResource(R.string.settings_advanced),
                    expanded = advancedOpen,
                    onExpandedChange = { advancedOpen = it },
                ) {
                    if (dynamicColorAvailable) {
                        SwitchRow(
                            title = stringResource(R.string.settings_dynamic_color),
                            subtitle = stringResource(R.string.settings_dynamic_color_detail),
                            checked = settings.dynamicColor,
                            onCheckedChange = onDynamicColor,
                            modifier = Modifier.settingsAnchor(SettingsEntries.DynamicColor),
                        )
                        RowDivider()
                    }
                    AppLanguageRow(
                        selected = appLanguage,
                        onSelected = onAppLanguage,
                        modifier = Modifier.settingsAnchor(SettingsEntries.AppLanguage),
                    )
                    RowDivider()
                    ConnectionRow(
                        icon = {
                            Icon(
                                Icons.Outlined.VisibilityOff,
                                contentDescription = null,
                            )
                        },
                        title = stringResource(R.string.hidden_books),
                        subtitle = if (hidden.isEmpty()) {
                            stringResource(R.string.hidden_books_summary)
                        } else {
                            pluralStringResource(
                                R.plurals.library_book_count,
                                hidden.size,
                                hidden.size,
                            )
                        },
                        onClick = onOpenHiddenBooks,
                        modifier = Modifier.settingsAnchor(SettingsEntries.HiddenBooks),
                    )
                    RowDivider()
                    ConnectionRow(
                        icon = { Icon(Icons.Outlined.FileUpload, contentDescription = null) },
                        title = stringResource(R.string.settings_backup_title),
                        subtitle = stringResource(R.string.settings_backup_detail),
                        onClick = onOpenSettingsBackup,
                        modifier = Modifier.settingsAnchor(SettingsEntries.Backup),
                    )
                    com.chmouel.liseur.insights.UsageReportingSettings()
                }

                SettingsGroup(stringResource(R.string.settings_about)) {
                    ConnectionRow(
                        icon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                        title = stringResource(R.string.about_open),
                        subtitle = stringResource(
                            R.string.about_version,
                            BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE,
                        ),
                        onClick = onOpenAbout,
                        modifier = Modifier.settingsAnchor(SettingsEntries.About),
                    )
                    RowDivider()
                    ConnectionRow(
                        icon = { Icon(Icons.Outlined.FavoriteBorder, contentDescription = null) },
                        title = stringResource(R.string.about_sponsor),
                        subtitle = stringResource(R.string.support_settings_summary),
                        onClick = onOpenSupport,
                        modifier = Modifier.settingsAnchor(SettingsEntries.Support),
                    )
                }
            }
        }
    }

    // The one place a style can be judged: the library's own sheet, with
    // its previews and the options each style carries, rather than a row
    // of chips that only turns the style over.
    if (choosingStyle) {
        LibraryStyleSheet(
            layout = settings.libraryLayout,
            books = books,
            onChange = onLibraryLayout,
            onDismiss = { choosingStyle = false },
        )
    }
}

private val ThemeMode.label: Int
    get() = when (this) {
        ThemeMode.SYSTEM -> R.string.theme_system
        ThemeMode.LIGHT -> R.string.theme_light
        ThemeMode.DARK -> R.string.theme_dark
    }

@Composable
internal fun BackupActionRow(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String? = null,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        leadingContent = { Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { icon() } },
        colors = if (enabled) {
            ListItemDefaults.colors(containerColor = Color.Transparent)
        } else {
            ListItemDefaults.colors(
                containerColor = Color.Transparent,
                headlineColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                supportingColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                leadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            )
        },
        modifier = modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    )
}

internal fun resolveBookServerRowState(
    server: RemoteServer?,
    syncStatus: PositionSyncStatus,
    syncReport: SyncReport,
    paired: Boolean,
): ServerUiConnectionState {
    if (server == null) return ServerUiConnectionState.DISCONNECTED
    if (server.needsLiseurSyncPairing) return ServerUiConnectionState.PAUSED
    if (syncStatus == PositionSyncStatus.Syncing) return ServerUiConnectionState.SYNCING
    if (syncStatus is PositionSyncStatus.Failed || syncReport.unresolved > 0) return ServerUiConnectionState.ERROR
    if (server.kind == ServerKind.CUSTOM && !paired) return ServerUiConnectionState.PAUSED
    return resolveServerUiConnectionState(
        server = server,
        syncStatus = syncStatus,
        busy = false,
        paired = paired,
    )
}

@Composable
private fun bookServerRowSubtitle(
    server: RemoteServer?,
    state: ServerUiConnectionState,
    syncStatus: PositionSyncStatus,
    syncReport: SyncReport,
    paired: Boolean,
): String {
    if (server == null) return stringResource(R.string.settings_account_detail)
    val kindLabel = stringResource(server.kind.labelRes())
    val host = server.baseUrl.substringAfter("://").trimEnd('/')
    if (server.needsLiseurSyncPairing) {
        return stringResource(R.string.server_row_re_pair, kindLabel)
    }
    if (state == ServerUiConnectionState.ERROR) {
        val failed = (syncStatus as? PositionSyncStatus.Failed)?.reason
        return when {
            failed == SyncFailure.LocalNetworkBlocked ->
                stringResource(R.string.server_row_local_network, kindLabel)
            syncReport.unresolved > 0 ->
                pluralStringResource(
                    R.plurals.server_row_needs_review,
                    syncReport.unresolved,
                    kindLabel,
                    syncReport.unresolved,
                )
            else -> stringResource(R.string.server_row_sync_failed, kindLabel)
        }
    }
    if (server.kind == ServerKind.CUSTOM && !paired) {
        return stringResource(R.string.server_row_custom_catalog, kindLabel, host)
    }
    return stringResource(R.string.server_row_connected, kindLabel, host)
}

/**
 * A server row that says where it points once it points anywhere.
 *
 * The icon is the same family the account screens themselves use, so
 * the row reads as a door into them rather than a new kind of thing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ConnectionRow(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    /** What accessibility reads for [subtitle] when it shows more than words, such as a flag. */
    subtitleDescription: String? = null,
    subtitleError: Boolean = false,
    badge: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val largeFont = LocalDensity.current.fontScale >= 1.35f
    ListItem(
        headlineContent = {
            if (badge != null && largeFont) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(title)
                    badge()
                }
            } else {
                Text(title)
            }
        },
        supportingContent = {
            Text(
                subtitle,
                color = if (subtitleError) MaterialTheme.colorScheme.error else Color.Unspecified,
                modifier = subtitleDescription?.let { Modifier.semantics { contentDescription = it } } ?: Modifier,
            )
        },
        leadingContent = { Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { icon() } },
        trailingContent = {
            if (badge != null && !largeFont) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    badge()
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
                }
            } else {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.clickable(role = Role.Button, onClick = onClick),
    )
}
