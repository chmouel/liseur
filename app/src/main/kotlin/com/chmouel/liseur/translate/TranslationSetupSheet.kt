package com.chmouel.liseur.translate

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.ServerSettings
import com.chmouel.liseur.ui.BusyIndicator
import com.chmouel.liseur.ui.LiseurModalBottomSheet
import com.chmouel.liseur.ui.Segment
import com.chmouel.liseur.ui.SegmentedChoiceRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The service the setup sheet turns on: the first of [candidates], in the
 * build's order, that can translate on this phone. Each is asked in turn,
 * so the phone's translator is only passed over once the system has said
 * it has none. Listed servers are never candidates: they are chosen by name.
 */
internal suspend fun setupDefault(candidates: List<Pair<String, Flow<Boolean>>>): String? =
    candidates.firstOrNull { (id, configured) -> id != ServerSettings.SERVER_PROVIDER && configured.first() }?.first

internal suspend fun pageSetupServices(candidates: List<Pair<String, Flow<Boolean>>>): List<String> =
    candidates.filter { (id, configured) ->
        (id == DeviceTranslationService.ID || id == ML_KIT_PROVIDER) && configured.first()
    }.map { it.first }

@Composable
internal fun PageTranslationSetup(
    feature: ServiceTranslate,
    enabled: Boolean,
    onPick: () -> Unit,
    onSettings: () -> Unit,
) {
    val services by produceState<List<TranslationService>>(emptyList(), feature) {
        val ids = pageSetupServices(feature.services.map { it.id to it.configured })
        value = feature.services.filter { it.id in ids }
    }
    var selected by remember { mutableStateOf<TranslationService?>(null) }
    val service = selected ?: services.firstOrNull()
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.reader_menu_translate_detail), style = MaterialTheme.typography.titleMedium)
        if (service == null) {
            BusyIndicator(Modifier.size(24.dp))
        } else {
            if (services.size == 1) {
                Text(stringResource(service.label), style = MaterialTheme.typography.labelLarge)
            } else {
                SegmentedChoiceRow(Modifier.fillMaxWidth()) {
                    services.forEachIndexed { index, option ->
                        Segment(index, services.size, option == service, onClick = { selected = option }, enabled = enabled) {
                            Text(stringResource(option.label))
                        }
                    }
                }
            }
            Text(
                stringResource(service.consent ?: service.summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = {
                    scope.launch {
                        feature.choose(service)
                        onPick()
                    }
                },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.translation_enable_and_choose)) }
        }
        TextButton(onClick = onSettings, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.translation_choose_service))
        }
    }
}

@Composable
internal fun PageLanguagePicker(
    feature: ServiceTranslate,
    declared: List<String>,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onStart: (PageTranslationModes.Mode) -> Unit,
    shortcuts: Boolean = false,
) {
    val service by feature.service.collectAsState(initial = null)
    val current = service ?: return
    val locales = LocalConfiguration.current.locales
    val ui = locales[0]
    val stored by feature.target.collectAsState(initial = null)
    var source by remember(current, declared) { mutableStateOf(TranslationLanguages.source(declared)) }
    val from = source
    if (from == null && !current.detectsLanguage) {
        SourcePicker(current, null, TranslationLanguages.declared(declared), { source = it }, onBack)
        return
    }

    var pairs by remember(current, from) { mutableStateOf<Map<String, PairState>?>(null) }
    var download by remember(current, from) { mutableStateOf<String?>(null) }
    var canDownload by remember(current) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch {
            current.refresh()
            canDownload = current.hasDownloads()
            pairs = current.targets(from) ?: TranslationLanguages.all().associateWith { PairState.Ready }
        }
    }
    fun start(tag: String) {
        scope.launch {
            feature.setTarget(tag)
            onStart(PageTranslationModes.Mode(from, tag))
        }
    }
    val targets = pairs?.filterValues { it != PairState.Unsupported }
    val languages = targets?.let { TranslationLanguages.targets(it.keys, from) }
    val missing = targets.orEmpty().filterValues { it == PairState.NeedsDownload }.keys
    val ready = if (missing.isEmpty()) emptyList() else targets.orEmpty().keys - missing
    val alternatives = remember(from, locales, pairs) {
        TranslationLanguages.alternatives(from, locales.toLanguageTags().split(','), pairs.orEmpty())
    }
    fun pick(tag: String) {
        if (tag in missing) download = tag else start(tag)
    }
    val pinned = listOfNotNull(stored, TranslationLanguages.of(ui.toLanguageTag())) + alternatives + ready
    if (shortcuts) {
        val choices = pinned.distinct().filter { it in languages.orEmpty() }
        if (choices.isNotEmpty()) {
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                choices.take(3).forEach { tag ->
                    AssistChip(
                        onClick = { pick(tag) },
                        label = { Text(TranslationLanguages.name(tag, ui)) },
                        leadingIcon = if (tag in missing) {
                            { Icon(Icons.Outlined.Download, stringResource(R.string.translation_picker_needs_download), Modifier.size(18.dp)) }
                        } else null,
                    )
                }
            }
        }
    } else LanguagePicker(
        title = stringResource(R.string.translation_settings_target),
        languages = languages,
        pinned = pinned,
        selected = stored,
        needsDownload = missing,
        onPick = ::pick,
        onBack = onBack,
        header = {
            if (languages?.isEmpty() == true) {
                TextButton(onClick = onSettings, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(stringResource(R.string.translation_choose_service))
                }
            } else {
                Text(
                    stringResource(current.pageAction),
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        },
    )
    download?.let { tag ->
        if (canDownload) {
            current.Downloads(from, tag, onReady = { start(tag) }, onDismiss = { download = null })
        } else {
            AlertDialog(
                onDismissRequest = { download = null },
                text = {
                    Text(
                        stringResource(
                            R.string.translation_not_downloaded_system,
                            from?.let { TranslationLanguages.name(it, ui) }.orEmpty(),
                            TranslationLanguages.name(tag, ui),
                        ),
                    )
                },
                confirmButton = { TextButton(onClick = { download = null }) { Text(stringResource(R.string.back)) } },
            )
        }
    }
}

/**
 * Turning translation on from the library in one tap: the service this
 * phone can use, what agreeing to it means, and the language passages go
 * into, all filled in. Turning it on is choosing the service, so a
 * service that asks for agreement shows its terms here first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TranslationSetupSheet(feature: ServiceTranslate, onDismiss: () -> Unit, onMore: () -> Unit) {
    val ui = LocalConfiguration.current.locales[0]
    val scope = rememberCoroutineScope()
    val default by produceState<TranslationService?>(null) {
        val id = setupDefault(feature.services.map { it.id to it.configured })
        value = feature.services.firstOrNull { it.id == id }
    }
    val stored by feature.target.collectAsState(initial = null)
    var picking by rememberSaveable { mutableStateOf(false) }
    val app = TranslationLanguages.of(ui.toLanguageTag()) ?: TranslationLanguages.target(null, ui)
    LiseurModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        val service = default
        if (picking && service != null) {
            // A service that asks for agreement is not asked anything before it.
            val offered by produceState<Collection<String>?>(null, service) {
                value = service.takeIf { it.consent == null }?.targets(null)?.keys ?: TranslationLanguages.all()
            }
            LanguagePicker(
                title = stringResource(R.string.translation_settings_target),
                languages = offered,
                pinned = listOf(app),
                selected = stored,
                needsDownload = emptySet(),
                onPick = {
                    scope.launch { feature.setTarget(it) }
                    picking = false
                },
                onBack = { picking = false },
                header = {
                    FollowAppRow(selected = stored == null) {
                        scope.launch { feature.setTarget(null) }
                        picking = false
                    }
                },
            )
            return@LiseurModalBottomSheet
        }
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.translation_setup_title), style = MaterialTheme.typography.titleLarge)
            if (service == null) {
                // Asking the phone's translator takes a moment at most.
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    BusyIndicator(modifier = Modifier.size(24.dp))
                }
            } else {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = { Icon(service.icon, contentDescription = null) },
                    overlineContent = { Text(stringResource(R.string.translation_settings_provider)) },
                    headlineContent = { Text(stringResource(service.label)) },
                    supportingContent = { Text(stringResource(service.summary)) },
                )
                service.consent?.let {
                    Text(
                        stringResource(it),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val target = stored ?: app
                ListItem(
                    modifier = Modifier.clickable(role = Role.Button) { picking = true },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    overlineContent = { Text(stringResource(R.string.translation_settings_target)) },
                    headlineContent = { LanguageLabel(target) },
                    supportingContent = if (stored == null) {
                        { Text(stringResource(R.string.translation_settings_target_follow)) }
                    } else {
                        null
                    },
                )
                Button(
                    onClick = {
                        scope.launch {
                            feature.choose(service)
                            onDismiss()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.translation_setup_turn_on)) }
            }
            TextButton(
                onClick = {
                    onDismiss()
                    onMore()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.translation_setup_choose_service)) }
        }
    }
}

/** The flag and language name, with the flag kept out of accessibility speech. */
@Composable
internal fun LanguageLabel(
    tag: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val ui = LocalConfiguration.current.locales[0]
    val flag = TranslationLanguages.flag(tag)
    androidx.compose.foundation.layout.Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (flag != null) Text(flag, modifier = Modifier.clearAndSetSemantics { })
        Text(
            TranslationLanguages.name(tag, ui),
            modifier = Modifier.weight(1f, fill = false),
            color = color,
            maxLines = maxLines,
            overflow = overflow,
        )
    }
}

/** The list's first row, which leaves the language to follow the app's. */
@Composable
internal fun FollowAppRow(selected: Boolean, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = {
            Text(
                stringResource(R.string.translation_settings_target_follow),
                color = if (selected) MaterialTheme.colorScheme.primary else Color.Unspecified,
            )
        },
        trailingContent = if (selected) {
            { Icon(Icons.Outlined.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
        } else {
            null
        },
    )
}
