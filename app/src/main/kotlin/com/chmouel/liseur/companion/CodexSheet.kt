package com.chmouel.liseur.companion

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import com.chmouel.liseur.R
import com.chmouel.liseur.ui.BusyBar
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.LiseurModalBottomSheet
import com.chmouel.liseur.ui.Segment
import com.chmouel.liseur.ui.SegmentedChoiceRow
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.windowWidth
import org.readium.r2.shared.publication.Locator
import java.text.Normalizer
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The companion's side of a character page: the lookup in front, if any,
 * whether a service is chosen to ask, and what the Profile pane can do.
 */
internal class CharacterProfiles(
    val lookup: CompanionPanel<Locator>?,
    val available: Boolean,
    /** This book's saved recaps, as Story reads them; notes and pairs are read from these, and again when they change. */
    val recaps: List<SavedRecap>,
    val ask: (String) -> Unit,
    /** What [recaps] already say of a name, or of a pair; read on the phone. */
    val notes: suspend (name: String, other: String?, recaps: List<SavedRecap>) -> List<RecapNote<Locator>>,
    /** For pairs of names, what [recaps] last say links each. */
    val pairs: suspend (List<Pair<String, String>>, recaps: List<SavedRecap>) -> Map<Pair<String, String>, RecapNote<Locator>>,
    val retry: () -> Unit,
    val cancel: () -> Unit,
    val choose: (Candidate<Locator>) -> Unit,
    val setUp: () -> Unit,
    /** Saves an answer as a note, where the lookup it came from says. */
    val saveNote: (String) -> Unit = {},
    /** Whether to say what a service would add, with no service chosen; dismissed for good by [dismissAiHint]. */
    val aiHint: Boolean = false,
    val dismissAiHint: () -> Unit = {},
)

/**
 * Codex, and with a companion service its Story tab and character
 * profiles. Without [scanEnabled] there are no names, relationships or
 * mentions, only what the companion gives; without a service it is the
 * local index alone, as it always was.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CodexSheet(
    panel: CodexPanel,
    progress: CodexProgress,
    controller: CodexViewModel,
    onSource: (Passage<Locator>) -> Unit,
    scanEnabled: Boolean = true,
    profiles: CharacterProfiles? = null,
    // Held by the caller: the sheet leaves the screen during a peek, and
    // Return should land where the reader was in the list.
    namesList: LazyListState = rememberLazyListState(),
    detailList: LazyListState = rememberLazyListState(),
    storyList: LazyListState = rememberLazyListState(),
    /** Whether there is a Story tab, and what it shows and does. */
    storyAvailable: Boolean = false,
    story: StoryView? = null,
    storyActions: StoryActions? = null,
    onChapter: (Locator) -> Unit = {},
    onChooseModel: () -> Unit = {},
) {
    val views = codexViews(serviceChosen = profiles?.available == true, scanEnabled = scanEnabled)
    // Story also needs the book's content identity and something to run it.
    val tabs = views.tabs.filter { it != CodexTab.STORY || storyAvailable && storyActions != null }
    val tab = panel.tab.takeIf { it in tabs } ?: tabs.firstOrNull()
    val search = panel.search
    val detail = panel.detail
    // A character page opened with nothing behind it closes with Back.
    val back = if (tabs.isEmpty()) controller::close else controller::back
    LaunchedEffect(detail == null, tab == null) { if (detail == null && tab == null) controller.close() }
    LiseurModalBottomSheet(
        onDismissRequest = controller::close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        onBack = if (detail != null) back else null,
    ) {
        Column(
            Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = contentWidthCap(windowWidth()))
                .fillMaxWidth()
                .fillMaxHeight(0.9f)
                .padding(horizontal = 20.dp)
                .imePadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val ceiling = panel.ceiling.takeUnless { panel.placing }
            CodexTopBar(
                title = detail?.let { it.other?.let { other -> stringResource(R.string.codex_pair, it.name, other) } ?: it.name },
                scope = ceiling,
                // A character page with nothing behind it closes instead.
                onBack = if (detail != null && tabs.isNotEmpty()) back else null,
                onClose = controller::close,
            )
            if (panel.placing || panel.ceiling == null) {
                if (scanEnabled) CodexScanProgress(progress, controller)
                if (panel.placing) BusyBar() else Text(stringResource(R.string.codex_unplaced))
            } else if (detail != null) {
                val panes = views.panes.filter { it != CharacterPane.PROFILE || profiles != null }
                val pane = detail.pane.takeIf { it in panes } ?: panes.firstOrNull()
                LazyColumn(Modifier.weight(1f), state = detailList, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    codexHeader(progress, controller, scanEnabled)
                    if (panes.size > 1) item(key = "codex:panes") {
                        SegmentedChoiceRow(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                            panes.forEachIndexed { index, each ->
                                Segment(
                                    index,
                                    panes.size,
                                    selected = pane == each,
                                    onClick = { controller.showPane(each) },
                                ) {
                                    Text(
                                        stringResource(
                                            when (each) {
                                                CharacterPane.PROFILE -> R.string.codex_pane_profile
                                                CharacterPane.MENTIONS -> R.string.codex_pane_mentions
                                            },
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    if (pane == CharacterPane.PROFILE && profiles != null) item(key = "codex:profile") {
                        val notes by produceState(emptyList<RecapNote<Locator>>(), detail.name, detail.other, panel.scope, profiles.available, profiles.recaps) {
                            value = profiles.notes(detail.name, detail.other, profiles.recaps)
                        }
                        CharacterProfile(
                            name = detail.name,
                            other = detail.other,
                            lookup = profiles.lookup?.takeIf { it.about(detail.name) },
                            notes = notes,
                            titles = panel.titles,
                            entry = if (scanEnabled) codexEntryFor(panel.entries, detail.name) else null,
                            knows = { scanEnabled && codexEntryFor(panel.entries, it) != null },
                            onAlias = controller::focus,
                            onSource = onSource,
                            onAsk = { profiles.ask(detail.name) },
                            onRetry = profiles.retry,
                            onCancel = profiles.cancel,
                            onChoose = profiles.choose,
                            onSetUp = profiles.setUp,
                            onChooseModel = onChooseModel,
                            onSaveNote = profiles.saveNote,
                        )
                    }
                    if (pane == CharacterPane.MENTIONS) mentions(detail, panel.titles, controller, onSource)
                }
            } else if (tab == CodexTab.STORY && storyActions != null) {
                LazyColumn(Modifier.weight(1f), state = storyList) {
                    codexHeader(progress, controller, scanEnabled)
                    codexTabs(tab, tabs, controller)
                    storyTab(story, storyActions, onChapter, onChooseModel, onCharacter = { controller.detail(it) })
                }
            } else if (tab == CodexTab.NAMES || tab == CodexTab.RELATIONSHIPS) {
                val connections = tab == CodexTab.RELATIONSHIPS
                val needle = remember(search) { PassageText.fold(search) }
                val entries = remember(panel.entries, needle) { panel.entries.filter { PassageText.fold(it.name).contains(needle) } }
                val graph = panel.graph
                val linked = graph?.let { graph.edges.map { graph.nodes[it.a].name to graph.nodes[it.b].name } }.orEmpty()
                val relations by produceState(emptyMap<Pair<String, String>, RecapNote<Locator>>(), connections, linked, panel.scope, profiles?.available, profiles?.recaps) {
                    value = profiles?.takeIf { connections && it.available && linked.isNotEmpty() }?.let { it.pairs(linked, it.recaps) }.orEmpty()
                }
                var mapOpen by rememberSaveable { mutableStateOf(false) }
                LazyColumn(Modifier.weight(1f), state = namesList, verticalArrangement = Arrangement.spacedBy(if (connections) 8.dp else 0.dp)) {
                    codexHeader(progress, controller, scanEnabled, profiles)
                    codexTabs(tab, tabs, controller)
                    item(key = "codex:search") {
                        OutlinedTextField(value = search, onValueChange = controller::search, singleLine = true,
                            label = { Text(stringResource(R.string.codex_search)) }, modifier = Modifier.fillMaxWidth())
                    }
                    item(key = "codex:filter") {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FilterChip(selected = !connections, onClick = controller::showNames, label = { Text(stringResource(R.string.codex_filter_all)) })
                            FilterChip(selected = connections, onClick = { if (!connections) controller.showGraph() },
                                label = { Text(stringResource(R.string.codex_filter_connections)) })
                            Spacer(Modifier.weight(1f))
                            if (connections && graph != null && graph.nodes.size >= 2 && graph.edges.isNotEmpty()) {
                                TextButton(onClick = { mapOpen = !mapOpen }) {
                                    Text(stringResource(if (mapOpen) R.string.codex_map_hide else R.string.codex_map_show), maxLines = 1)
                                }
                            }
                        }
                    }
                    if (!connections) {
                        if (entries.isEmpty()) item {
                            Text(stringResource(R.string.codex_empty), Modifier.padding(vertical = 16.dp))
                            // Only a finished scan with no names at all points at the script;
                            // a search matching nothing, or a scan just begun, does not.
                            if (panel.entries.isEmpty() && progress.stage == CodexStage.COMPLETE) {
                                Text(stringResource(R.string.codex_scripts), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        items(entries, key = { it.name }) { entry ->
                            ListItem(
                                headlineContent = { Text(entry.name) },
                                supportingContent = { Text(entryLine(entry.kind, entry.occurrences)) },
                                modifier = Modifier.clickable(role = Role.Button) { controller.detail(entry.name) },
                            )
                        }
                    } else if (panel.graphFailed) item {
                        Text(stringResource(R.string.codex_failed))
                        TextButton(onClick = { controller.showGraph() }) { Text(stringResource(R.string.companion_retry)) }
                    } else if (graph == null) item { BusyBar() }
                    else if (graph.nodes.size < 2 || graph.edges.isEmpty()) item { Text(stringResource(R.string.codex_graph_empty)) }
                    else {
                        if (mapOpen) item(key = "codex:map") { CodexMap(graph, controller::detail) }
                        val edges = graph.edges.filter { edge ->
                            PassageText.fold(graph.nodes[edge.a].name).contains(needle) || PassageText.fold(graph.nodes[edge.b].name).contains(needle)
                        }
                        if (edges.isEmpty()) item { Text(stringResource(R.string.codex_empty), Modifier.padding(vertical = 16.dp)) }
                        items(edges, key = { "${it.a}:${it.b}" }) { edge ->
                            val a = graph.nodes[edge.a].name
                            val b = graph.nodes[edge.b].name
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.codex_pair, a, b)) },
                                supportingContent = {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(stringResource(R.string.codex_shared, edge.weight))
                                        relations[a to b]?.let { relation ->
                                            Text(relation.text, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                            Text(
                                                stringResource(R.string.companion_as_of, chapterLabel(ChapterRange(relation.unit, relation.unit), panel.titles)),
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                            relation.sources.forEach { source ->
                                                Row(
                                                    Modifier.fillMaxWidth().clickable(
                                                        onClickLabel = stringResource(R.string.companion_source_open),
                                                        role = Role.Button,
                                                    ) { onSource(source) }.padding(vertical = 4.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    Text(source.text, modifier = Modifier.weight(1f), maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                                                        fontStyle = FontStyle.Italic)
                                                    Icon(Icons.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                                }
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.clickable(role = Role.Button) { controller.detail(a, b) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Where the book names a character, or a pair together, up to the ceiling; [CodexDetail.focus] narrows them to an alias. */
private fun LazyListScope.mentions(
    detail: CodexDetail,
    titles: List<String?>,
    controller: CodexViewModel,
    onSource: (Passage<Locator>) -> Unit,
) {
    detail.focus?.let { focus ->
        item(key = "codex:focus") {
            InputChip(
                selected = true,
                onClick = { controller.focus(null) },
                label = { Text(stringResource(R.string.codex_mentions_of, focus)) },
                trailingIcon = { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.codex_mentions_all)) },
            )
        }
    }
    items(detail.passages, key = { it.ref }) { passage ->
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { onSource(passage) }.padding(vertical = 12.dp)) {
            val chapter = chapterLabel(ChapterRange(passage.range.hi, passage.range.hi), titles)
            Text(chapter, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(
                highlightedExcerpt(
                    passage.text,
                    listOfNotNull(detail.term, detail.other),
                    SpanStyle(
                        background = MaterialTheme.colorScheme.secondaryContainer,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        fontWeight = FontWeight.SemiBold,
                    ),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        HorizontalDivider()
    }
    if (detail.loading) item { BusyBar() }
    if (detail.failed) item {
        Text(stringResource(R.string.codex_failed))
        TextButton(onClick = controller::loadMore) { Text(stringResource(R.string.companion_retry)) }
    }
    if (!detail.loading && !detail.failed && detail.passages.isEmpty()) item { Text(stringResource(R.string.codex_no_passages)) }
    if (detail.more && !detail.loading) item {
        TextButton(onClick = controller::loadMore) { Text(stringResource(R.string.codex_more)) }
    }
}

/**
 * One row over every view: the sheet's name with the chapter it stops
 * before, or on a character page Back, the name and that same scope.
 */
@Composable
private fun CodexTopBar(title: String?, scope: Int?, onBack: (() -> Unit)?, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        onBack?.let {
            IconButton(onClick = it) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back)) }
        }
        if (title != null) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                scope?.let {
                    Text(stringResource(R.string.codex_scope, it + 1), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.codex_title), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                scope?.let { ScopePill(it) }
            }
        }
        IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.close)) }
    }
}

@Composable
private fun ScopePill(ceiling: Int) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, if (LocalEInk.current) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Text(
            stringResource(R.string.codex_scope, ceiling + 1),
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

// The scan state, tabs and search scroll with the results, so a short
// window (a phone on its side, the keyboard up) still has room to show
// them.
private fun LazyListScope.codexHeader(
    progress: CodexProgress,
    controller: CodexViewModel,
    scanning: Boolean,
    profiles: CharacterProfiles? = null,
) {
    if (scanning && progress.stage != CodexStage.COMPLETE) item(key = "codex:progress") {
        Box(Modifier.padding(bottom = 10.dp)) { CodexScanProgress(progress, controller) }
    }
    if (profiles?.aiHint == true) item(key = "codex:ai-hint") {
        StoryCard {
            Text(stringResource(R.string.codex_ai_hint_title), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.codex_ai_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = profiles.setUp) { Text(stringResource(R.string.companion_setup_action)) }
                TextButton(onClick = profiles.dismissAiHint) { Text(stringResource(R.string.codex_ai_hint_dismiss)) }
            }
        }
    }
}

// Connections is a filter inside Names, so the row shows Story and Names
// only, and nothing when just one of them is available.
@OptIn(ExperimentalMaterial3Api::class)
private fun LazyListScope.codexTabs(tab: CodexTab, tabs: List<CodexTab>, controller: CodexViewModel) {
    val shown = tabs.filter { it != CodexTab.RELATIONSHIPS }
    if (shown.size < 2) return
    val selected = if (tab == CodexTab.RELATIONSHIPS) CodexTab.NAMES else tab
    item(key = "codex:tabs") {
        PrimaryTabRow(selectedTabIndex = shown.indexOf(selected), modifier = Modifier.padding(bottom = 10.dp)) {
            shown.forEach { each ->
                Tab(
                    selected = selected == each,
                    onClick = if (each == CodexTab.STORY) controller::showStory else controller::showNames,
                    text = {
                        Text(
                            stringResource(if (each == CodexTab.STORY) R.string.codex_story else R.string.codex_names),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }
    }
}

/**
 * Where [terms] occur in [text] as whole words, compared the way passage
 * lookup compares them ([PassageText.fold]), so O’Brien matches O'Brien,
 * a decomposed accent matches a composed one, and Ann does not light up
 * inside Anna. Ranges index the original [text].
 */
internal fun highlightRanges(text: String, terms: List<String>): List<IntRange> {
    val folded = StringBuilder(text.length)
    val starts = ArrayList<Int>(text.length)
    val ends = ArrayList<Int>(text.length)
    var space = true
    var i = 0
    while (i < text.length) {
        val next = i + Character.charCount(text.codePointAt(i))
        Normalizer.normalize(text.substring(i, next).lowercase(), Normalizer.Form.NFD).forEach { c ->
            val keep = when {
                Character.getType(c) == Character.NON_SPACING_MARK.toInt() -> null
                c.isLetterOrDigit() -> c.also { space = false }
                !space -> ' '.also { space = true }
                else -> null
            }
            if (keep != null) {
                folded.append(keep)
                starts.add(i)
                ends.add(next)
            }
        }
        i = next
    }
    return terms.flatMap { term ->
        val needle = PassageText.fold(term)
        if (needle.isEmpty()) return@flatMap emptyList()
        // Whole words, as passage lookup has it, except in scripts written without spaces.
        val spaced = PassageText.pattern(needle) != needle
        buildList {
            var from = 0
            while (true) {
                val match = folded.indexOf(needle, from)
                if (match < 0) break
                val stop = match + needle.length
                if (spaced && (match > 0 && folded[match - 1] != ' ' || stop < folded.length && folded[stop] != ' ')) {
                    from = match + 1
                    continue
                }
                var end = ends[stop - 1]
                // Combining accents after the last letter belong to it.
                while (end < text.length && Character.getType(text[end]) == Character.NON_SPACING_MARK.toInt()) end++
                add(starts[match] until end)
                from = stop
            }
        }
    }.sortedBy { it.first }
}

private fun highlightedExcerpt(text: String, terms: List<String>, style: SpanStyle): AnnotatedString {
    val matches = highlightRanges(text, terms)
    return buildAnnotatedString {
        var cursor = 0
        for (match in matches) {
            if (match.first < cursor) continue
            append(text.substring(cursor, match.first))
            withStyle(style) { append(text.substring(match.first, match.last + 1)) }
            cursor = match.last + 1
        }
        append(text.substring(cursor))
    }
}

/** "Person · Mentions: 21", or just the mentions when the kind is unknown. */
@Composable
internal fun entryLine(kind: CodexKind, occurrences: Int): String = when (kind) {
    CodexKind.PERSON -> stringResource(R.string.codex_entry, stringResource(R.string.codex_person), occurrences)
    CodexKind.PLACE -> stringResource(R.string.codex_entry, stringResource(R.string.codex_place), occurrences)
    CodexKind.FACTION -> stringResource(R.string.codex_entry, stringResource(R.string.codex_faction), occurrences)
    CodexKind.UNKNOWN -> stringResource(R.string.codex_entry_mentions, occurrences)
}

@Composable
private fun CodexScanProgress(progress: CodexProgress, controller: CodexViewModel) {
    if (progress.stage == CodexStage.COMPLETE) return
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(when (progress.stage) {
                    CodexStage.PREPARING -> R.string.codex_preparing
                    CodexStage.SCANNING -> R.string.codex_scanning
                    CodexStage.PAUSED -> R.string.codex_paused
                    else -> R.string.codex_failed
                }), style = MaterialTheme.typography.labelLarge)
                if (progress.total > 0) {
                    Text(stringResource(R.string.codex_progress, progress.completed, progress.total), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            when (progress.stage) {
                CodexStage.PREPARING, CodexStage.SCANNING -> TextButton(onClick = controller::pause) { Text(stringResource(R.string.codex_pause)) }
                CodexStage.PAUSED -> TextButton(onClick = controller::resume) { Text(stringResource(R.string.codex_resume)) }
                else -> TextButton(onClick = controller::resume) { Text(stringResource(R.string.companion_retry)) }
            }
        }
        if (progress.total > 0) {
            LinearProgressIndicator(progress = { progress.completed.toFloat() / progress.total }, modifier = Modifier.fillMaxWidth())
        } else if (progress.stage == CodexStage.PREPARING) BusyBar()
    }
}

@Composable
private fun CodexMap(graph: CodexGraph, onPair: (String, String?) -> Unit) {
    val positions = remember(graph) { codexLayout(graph) }
    // By name, so a graph rebuilt as the scan goes on keeps a half-chosen pair.
    var selectedName by remember { mutableStateOf<String?>(null) }
    fun selected(): Int? = selectedName?.let { name -> graph.nodes.indexOfFirst { it.name == name }.takeIf { it >= 0 } }
    val color = MaterialTheme.colorScheme.primary
    val textColor = MaterialTheme.colorScheme.onSurface
    // E-paper has few greys and rounds a faint line to white: lines are a
    // mid grey, a chosen name's links full ink and the rest dashed, and
    // labels are cut out of the lines crossing them.
    val eInk = LocalEInk.current
    val paper = MaterialTheme.colorScheme.surface
    val paint = remember(textColor) { Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = textColor.toArgb(); textAlign = Paint.Align.CENTER } }
    val density = LocalDensity.current
    fun labels(size: Size): Map<Int, Rect> = with(density) {
        paint.textSize = 11.sp.toPx()
        codexLabels(
            centers = positions.map { Offset(it.first * size.width, it.second * size.height) },
            widths = graph.nodes.map { paint.measureText(it.name.take(22)) },
            textHeight = paint.fontSpacing,
            gap = 10.dp.toPx(),
            dot = 9.dp.toPx(),
            bounds = size,
            order = codexLabelOrder(graph, selected()),
            force = selected(),
        )
    }
    fun choose(hit: Int?) {
        val previous = selected()
        if (hit != null && previous != null && hit != previous) {
            onPair(graph.nodes[previous].name, graph.nodes[hit].name)
            selectedName = null
        } else selectedName = hit.takeUnless { it == previous }?.let { graph.nodes[it].name }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().height(320.dp)) {
        Canvas(Modifier.matchParentSize().pointerInput(graph) {
            detectTapGestures { tap ->
                val canvas = Size(size.width.toFloat(), size.height.toFloat())
                val hit = labels(canvas).entries.firstOrNull { it.value.contains(tap) }?.key
                    ?: positions.indices.minByOrNull { i ->
                        (Offset(positions[i].first * canvas.width, positions[i].second * canvas.height) - tap).getDistanceSquared()
                    }?.takeIf { i -> (Offset(positions[i].first * canvas.width, positions[i].second * canvas.height) - tap).getDistance() <= 28.dp.toPx() }
                choose(hit)
            }
        }) {
            fun point(i: Int) = Offset(positions[i].first * size.width, positions[i].second * size.height)
            val focus = selected()
            graph.edges.forEach {
                val near = focus == null || it.a == focus || it.b == focus
                val alpha = when {
                    !eInk -> if (near) 0.3f else 0.1f
                    focus == null -> 0.5f
                    near -> 1f
                    else -> 0.3f
                }
                val dash = if (eInk && !near) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())) else null
                drawLine(color.copy(alpha = alpha), point(it.a), point(it.b), (1f + 3f * it.weight / graph.maxWeight).dp.toPx(), pathEffect = dash)
            }
            val placed = labels(size)
            graph.nodes.forEachIndexed { i, _ -> drawCircle(color, if (focus == i) 9.dp.toPx() else 5.dp.toPx(), point(i)) }
            drawIntoCanvas { canvas ->
                placed.forEach { (i, box) ->
                    val name = graph.nodes[i].name.take(22)
                    val baseline = box.top - paint.fontMetrics.ascent
                    if (eInk) {
                        val fill = paint.color
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = 4.dp.toPx()
                        paint.color = paper.toArgb()
                        canvas.nativeCanvas.drawText(name, box.center.x, baseline, paint)
                        paint.style = Paint.Style.FILL
                        paint.color = fill
                    }
                    canvas.nativeCanvas.drawText(name, box.center.x, baseline, paint)
                }
            }
        }
        // The dots are painted, so TalkBack and keyboards get a control over each
        // one that chooses it the way a tap does. Touch still reaches the map.
        graph.nodes.forEachIndexed { i, node ->
            key(node.name) {
                var focused by remember { mutableStateOf(false) }
                Box(
                    Modifier
                        // The canvas is not mirrored right to left, so neither are its buttons.
                        .align(AbsoluteAlignment.TopLeft)
                        .absoluteOffset(maxWidth * positions[i].first - 24.dp, maxHeight * positions[i].second - 24.dp)
                        .size(48.dp)
                        .onFocusChanged { focused = it.isFocused }
                        .then(if (focused) Modifier.border(2.dp, color, CircleShape) else Modifier)
                        .semantics {
                            contentDescription = node.name
                            role = Role.Button
                            selected = selectedName == node.name
                            onClick { choose(i); true }
                        }
                        .onKeyEvent { event ->
                            val press = event.type == KeyEventType.KeyUp &&
                                event.key in setOf(Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar)
                            if (press) choose(i)
                            press
                        }
                        .focusable(),
                )
            }
        }
    }
}

/** Labels in order of interest: the selected name, its connections by strength, then by frequency. */
internal fun codexLabelOrder(graph: CodexGraph, selected: Int?): List<Int> {
    if (selected == null) return graph.nodes.indices.toList()
    val neighbours = graph.edges.filter { it.a == selected || it.b == selected }
        .sortedByDescending { it.weight }
        .map { if (it.a == selected) it.b else it.a }
    return (listOf(selected) + neighbours + graph.nodes.indices).distinct()
}

/**
 * Where each label fits, below, above, right or left of its dot, inside
 * [bounds] and clear of earlier labels and other dots. A name with no room
 * stays a dot until selected; [force] is always labelled, over a dot if it
 * must.
 */
internal fun codexLabels(
    centers: List<Offset>,
    widths: List<Float>,
    textHeight: Float,
    gap: Float,
    dot: Float,
    bounds: Size,
    order: List<Int>,
    force: Int? = null,
): Map<Int, Rect> {
    val placed = LinkedHashMap<Int, Rect>()
    for (i in order) {
        val c = centers[i]
        val w = minOf(widths[i], bounds.width)
        fun box(left: Float, top: Float): Rect {
            val x = left.coerceIn(0f, bounds.width - w)
            val y = top.coerceIn(0f, maxOf(0f, bounds.height - textHeight))
            return Rect(x, y, x + w, y + textHeight)
        }
        val candidates = listOf(
            box(c.x - w / 2, c.y + gap),
            box(c.x - w / 2, c.y - gap - textHeight),
            box(c.x + gap, c.y - textHeight / 2),
            box(c.x - gap - w, c.y - textHeight / 2),
        )
        val clearOfLabels = candidates.filter { box -> placed.values.none { it.overlaps(box) } }
        val fits = clearOfLabels.firstOrNull { box -> centers.indices.none { j -> j != i && Rect(centers[j], dot).overlaps(box) } }
            ?: if (i == force) clearOfLabels.firstOrNull() ?: candidates.first() else null
        fits?.let { placed[i] = it }
    }
    return placed
}

/** Small deterministic spring layout; graph sizes are capped at 25 nodes. */
internal fun codexLayout(graph: CodexGraph): List<Pair<Float, Float>> {
    val n = graph.nodes.size
    if (n == 0) return emptyList()
    if (n == 1) return listOf(0.5f to 0.5f)
    val x = DoubleArray(n) { 0.5 + 0.35 * cos(2 * Math.PI * it / n) }
    val y = DoubleArray(n) { 0.5 + 0.35 * sin(2 * Math.PI * it / n) }
    val k = 0.8 / sqrt(n.toDouble())
    repeat(150) { iteration ->
        val dx = DoubleArray(n)
        val dy = DoubleArray(n)
        for (a in 0 until n) for (b in a + 1 until n) {
            val vx = x[a] - x[b]
            val vy = y[a] - y[b]
            val distance = maxOf(0.001, sqrt(vx * vx + vy * vy))
            val force = k * k / distance
            dx[a] += vx / distance * force; dy[a] += vy / distance * force
            dx[b] -= vx / distance * force; dy[b] -= vy / distance * force
        }
        for (edge in graph.edges) {
            val a = edge.a; val b = edge.b
            val vx = x[a] - x[b]; val vy = y[a] - y[b]
            val distance = maxOf(0.001, sqrt(vx * vx + vy * vy))
            val force = distance * distance / k * 0.3
            dx[a] -= vx / distance * force; dy[a] -= vy / distance * force
            dx[b] += vx / distance * force; dy[b] += vy / distance * force
        }
        val temperature = 0.08 * (1.0 - iteration / 150.0)
        for (i in 0 until n) {
            dx[i] += (0.5 - x[i]) * 0.1; dy[i] += (0.5 - y[i]) * 0.1
            val distance = maxOf(0.001, sqrt(dx[i] * dx[i] + dy[i] * dy[i]))
            val step = minOf(temperature, distance)
            x[i] += dx[i] / distance * step; y[i] += dy[i] / distance * step
        }
    }
    // Unconnected names would stretch the frame and crush the connected ones into a corner;
    // frame the connected ones and let the others settle at the edges.
    val linked = graph.edges.flatMap { listOf(it.a, it.b) }.toSet().takeIf { it.size >= 2 } ?: (0 until n).toSet()
    val left = linked.minOf { x[it] }; val top = linked.minOf { y[it] }
    val width = maxOf(0.001, linked.maxOf { x[it] } - left); val height = maxOf(0.001, linked.maxOf { y[it] } - top)
    for (i in 0 until n) {
        x[i] = (x[i] - left) / width * 0.72 + 0.14
        y[i] = (y[i] - top) / height * 0.76 + 0.08
    }
    // The spring layout can still stack dots; push close pairs apart so each stays tappable.
    // Clamping comes first, so dots pressed onto the same edge are checked before the loop ends.
    fun clamp() { for (i in 0 until n) { x[i] = x[i].coerceIn(0.06, 0.94); y[i] = y[i].coerceIn(0.05, 0.95) } }
    for (round in 0 until 100) {
        clamp()
        var moved = false
        for (a in 0 until n) for (b in a + 1 until n) {
            var vx = x[a] - x[b]
            var vy = y[a] - y[b]
            val distance = sqrt(vx * vx + vy * vy)
            if (distance >= MIN_NODE_GAP) continue
            if (distance < 1e-6) { vx = cos(a + b.toDouble()); vy = sin(a + b.toDouble()) } else { vx /= distance; vy /= distance }
            val push = (MIN_NODE_GAP - distance) / 2
            x[a] += vx * push; y[a] += vy * push
            x[b] -= vx * push; y[b] -= vy * push
            moved = true
        }
        if (!moved) break
    }
    clamp()
    return (0 until n).map { x[it].toFloat() to y[it].toFloat() }
}

/** Distance between dot centres, as a fraction of the map, that keeps each dot's tap target its own. */
internal const val MIN_NODE_GAP = 0.09
