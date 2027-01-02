package com.chmouel.liseur.companion

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.PersonSearch
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.data.settings.COMPANION_LANGUAGE_APP
import com.chmouel.liseur.data.settings.CompanionDetail
import com.chmouel.liseur.data.settings.MAX_COMPANION_INSTRUCTIONS
import com.chmouel.liseur.data.settings.ServerList
import com.chmouel.liseur.providers.ServiceRow
import com.chmouel.liseur.providers.ServiceSheet
import com.chmouel.liseur.translate.LanguagePicker
import com.chmouel.liseur.translate.OptionField
import com.chmouel.liseur.translate.TranslationLanguages
import com.chmouel.liseur.ui.LiseurModalBottomSheet
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.navigation.Route
import com.chmouel.liseur.ui.settings.ChipRow
import com.chmouel.liseur.ui.settings.ConnectionRow
import com.chmouel.liseur.ui.settings.NestedPage
import com.chmouel.liseur.ui.settings.PaneBackButton
import com.chmouel.liseur.ui.settings.RowDivider
import com.chmouel.liseur.ui.settings.SettingsExpandableGroup
import com.chmouel.liseur.ui.settings.SwitchRow
import com.chmouel.liseur.ui.settings.search.ExpandForSettingsFocus
import com.chmouel.liseur.ui.settings.search.SettingsEntries
import com.chmouel.liseur.ui.settings.search.settingsAnchor
import com.chmouel.liseur.ui.windowWidth
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The reading companion's row in Settings: the service and model it uses. */
@Composable
internal fun CompanionSettingsEntry(server: CompanionServer, onClick: () -> Unit) {
    val codex by server.codexEnabled.collectAsState(initial = true)
    val service by remember { server.selected }.collectAsState(initial = null)
    ConnectionRow(
        icon = { Icon(Icons.Outlined.PersonSearch, contentDescription = null) },
        title = stringResource(R.string.companion_settings_title),
        subtitle = service?.summary() ?: if (codex) stringResource(R.string.codex_settings_available) else stringResource(R.string.read_aloud_settings_entry_missing),
        onClick = onClick,
    )
}

/**
 * The reading companion's own screen: which service and model describe
 * characters, and whether chapters are recapped in the background. Kept
 * apart from translation's, so each can use a different model.
 * [servicesPage] is the Services page, opened in place.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CompanionSettingsScreen(
    server: CompanionServer,
    store: CompanionStore,
    onBack: () -> Unit,
    servicesPage: @Composable (onBack: () -> Unit) -> Unit,
) {
    var managing by rememberSaveable { mutableStateOf(false) }
    if (managing) {
        BackHandler { managing = false }
        NestedPage { servicesPage { managing = false } }
        return
    }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val selected by remember { server.selected }.collectAsState(initial = server.server)
    val offered by remember { server.offered }.collectAsState(initial = listOf(server.server))
    val servers by server.server.servers.collectAsState(initial = ServerList.Empty)
    val codex by server.codexEnabled.collectAsState(initial = true)
    val unset by remember { server.choice.map { it == null } }.collectAsState(initial = false)
    val recaps by remember { server.recapsEnabled }.collectAsState(initial = false)
    val storyAuto by remember { server.storyAutoOk }.collectAsState(initial = false)
    val detail by remember { server.detail }.collectAsState(initial = CompanionDetail.Default)
    val instructions by server.companionInstructions.collectAsState(initial = "")
    val container = LocalContext.current.container
    val appSettings by container.appSettings.settings.collectAsState(initial = null)
    val translationTarget = appSettings?.translationTarget
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf(false) }
    var advancedOpen by remember { mutableStateOf(false) }
    ExpandForSettingsFocus(Route.ReadingCompanion) { advancedOpen = true }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.companion_settings_title)) },
                navigationIcon = { PaneBackButton(onBack) },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = contentWidthCap(windowWidth()))
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
            ) {
                Text(
                    stringResource(R.string.companion_settings_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (unset) {
                    Box(Modifier.padding(top = 16.dp)) {
                        StoryCard {
                            Text(stringResource(R.string.codex_ai_hint_title), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.codex_ai_hint), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                // With only servers to choose from, the row names a server, as before there were other services.
                val many = offered.size > 1
                val title = stringResource(if (many) R.string.companion_settings_service else R.string.companion_settings_server)
                val heading = selected?.heading()
                ServiceRow(
                    icon = heading?.icon ?: Icons.Outlined.Dns,
                    overline = title,
                    headline = heading?.headline ?: stringResource(R.string.companion_settings_server_none),
                    supporting = heading?.supporting ?: stringResource(R.string.companion_settings_server_none_detail),
                    changeLabel = stringResource(if (many) R.string.companion_settings_service_change else R.string.companion_settings_server_change),
                    onClick = { picking = true },
                )
                if (picking) {
                    ServiceSheet(
                        title = title,
                        options = offered.flatMap { service ->
                            key(service.id) {
                                service.options(inUse = service.id == selected?.id) { choose ->
                                    picking = false
                                    scope.launch { choose() }
                                }
                            }
                        },
                        manageDetail = if (servers.readable.isNullOrEmpty()) stringResource(R.string.companion_settings_manage_detail) else null,
                        onManage = {
                            picking = false
                            managing = true
                        },
                        onDismiss = { picking = false },
                    )
                }
                selected?.SettingsRows(onManageServices = { managing = true })
                ChipRow(
                    title = stringResource(R.string.companion_settings_detail),
                    subtitle = stringResource(R.string.companion_settings_detail_summary),
                    options = CompanionDetail.entries,
                    selected = detail,
                    label = { option ->
                        stringResource(
                            when (option) {
                                CompanionDetail.BRIEF -> R.string.companion_settings_detail_brief
                                CompanionDetail.NORMAL -> R.string.companion_settings_detail_normal
                                CompanionDetail.DETAILED -> R.string.companion_settings_detail_detailed
                            },
                        )
                    },
                    onSelected = { option -> scope.launch { server.setDetail(option) } },
                    modifier = Modifier.settingsAnchor(SettingsEntries.CompanionDetail),
                )
                AnswerLanguageRow(
                    server = server,
                    translationTarget = translationTarget,
                    modifier = Modifier.settingsAnchor(SettingsEntries.CompanionLanguage),
                )
                SettingsExpandableGroup(
                    title = stringResource(R.string.settings_advanced),
                    expanded = advancedOpen,
                    onExpandedChange = { advancedOpen = it },
                ) {
                    OptionField(
                        title = stringResource(R.string.companion_settings_instructions),
                        detail = stringResource(R.string.companion_settings_instructions_detail),
                        placeholder = stringResource(R.string.companion_settings_instructions_hint),
                        stored = instructions,
                        singleLine = false,
                        maxLength = MAX_COMPANION_INSTRUCTIONS,
                        valid = { it.length <= MAX_COMPANION_INSTRUCTIONS },
                        onSave = { text -> container.launchAppWide { server.setCompanionInstructions(text.orEmpty()) } },
                        modifier = Modifier.settingsAnchor(SettingsEntries.CompanionInstructions),
                    )
                    Text(
                        text = stringResource(R.string.companion_settings_recaps_group),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp),
                    )
                    SwitchRow(
                        title = stringResource(R.string.companion_settings_recaps),
                        subtitle = stringResource(R.string.companion_settings_recaps_summary),
                        checked = recaps,
                        onCheckedChange = { on -> scope.launch { server.setRecaps(on, store) } },
                        modifier = Modifier.settingsAnchor(SettingsEntries.CompanionRecaps),
                    )
                    RowDivider()
                    SwitchRow(
                        title = stringResource(R.string.companion_settings_story_auto),
                        subtitle = stringResource(R.string.companion_settings_story_auto_summary),
                        checked = storyAuto,
                        onCheckedChange = { on -> scope.launch { server.setStoryAutoOk(on) } },
                        modifier = Modifier.settingsAnchor(SettingsEntries.CompanionStoryAuto),
                    )
                    RowDivider()
                    SwitchRow(
                        title = stringResource(R.string.codex_settings_enabled),
                        subtitle = stringResource(R.string.codex_settings_summary),
                        checked = codex,
                        onCheckedChange = { on -> scope.launch { server.setCodexEnabled(on) } },
                        modifier = Modifier.settingsAnchor(SettingsEntries.CompanionCodex),
                    )
                }
                Text(
                    stringResource(selected?.privacy ?: R.string.companion_settings_privacy),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        }
    }
}

/**
 * The language the companion writes answers in, from the book's language
 * (the default), the app's language, or a chosen one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AnswerLanguageRow(server: CompanionServer, translationTarget: String?, modifier: Modifier = Modifier) {
    val ui = LocalConfiguration.current.locales[0]
    val scope = rememberCoroutineScope()
    val stored by server.companionLanguage.collectAsState(initial = "")
    var picking by remember { mutableStateOf(false) }
    val appTag = TranslationLanguages.of(ui.toLanguageTag())
    val appLabel = appTag?.let { stringResource(R.string.companion_answer_language_app_named, TranslationLanguages.name(it, ui)) }
        ?: stringResource(R.string.companion_answer_language_app)
    Column(
        modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) { picking = true }
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            text = stringResource(R.string.companion_answer_language),
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            text = when (stored) {
                "" -> stringResource(R.string.companion_answer_language_book)
                COMPANION_LANGUAGE_APP -> appLabel
                else -> TranslationLanguages.name(stored, ui)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
    if (!picking) return
    val pick = { tag: String ->
        scope.launch { server.setCompanionLanguage(tag) }
        picking = false
    }
    LiseurModalBottomSheet(
        onDismissRequest = { picking = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        LanguagePicker(
            title = stringResource(R.string.companion_answer_language),
            languages = remember { TranslationLanguages.all() },
            pinned = listOfNotNull(appTag, TranslationLanguages.of(translationTarget)),
            selected = stored.takeIf { it.isNotEmpty() && it != COMPANION_LANGUAGE_APP },
            needsDownload = emptySet(),
            onPick = pick,
            onBack = { picking = false },
            header = {
                AnswerLanguageChoice(
                    label = stringResource(R.string.companion_answer_language_book),
                    selected = stored == "",
                    onClick = { pick("") },
                )
                AnswerLanguageChoice(
                    label = appLabel,
                    selected = stored == COMPANION_LANGUAGE_APP,
                    onClick = { pick(COMPANION_LANGUAGE_APP) },
                )
            },
        )
    }
}

/** One of the answer-language picker's choices above its languages. */
@Composable
private fun AnswerLanguageChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = {
            Text(label, color = if (selected) MaterialTheme.colorScheme.primary else Color.Unspecified)
        },
        trailingContent = if (selected) {
            { Icon(Icons.Outlined.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
        } else {
            null
        },
    )
}
