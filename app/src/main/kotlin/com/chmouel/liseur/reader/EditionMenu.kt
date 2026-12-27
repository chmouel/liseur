package com.chmouel.liseur.reader

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkManager
import androidx.work.await
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.remote.EditionStatus
import com.chmouel.liseur.translate.LanguagePicker
import com.chmouel.liseur.translate.TranslationLanguages
import com.chmouel.liseur.ui.LiseurModalBottomSheet
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.library.displayLanguageTag
import com.chmouel.liseur.ui.windowWidth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class EditionMenuState {
    var edition by mutableStateOf<BookEditions?>(null)
    var tags by mutableStateOf(emptyList<String>())
    var selected by mutableStateOf<String?>(null)
    var declared by mutableStateOf(emptyList<String>())
    var status by mutableStateOf<EditionStatus?>(null)
    var open by mutableStateOf(false)
    var refresh by mutableIntStateOf(0)
    var downloadFailed by mutableStateOf(false)

    val currentTag: String?
        get() = selected?.takeIf { it in tags } ?: tags.firstOrNull()

    val available: Boolean
        get() = tags.size > 1 || status?.available == true || status?.active == true || status?.revision != null
}

// Keep the raw tag for the reader, which uses it in the translated chapter filenames.
internal fun installedTags(tags: List<String>): List<String> {
    val seen = mutableSetOf<String>()
    // The reader uses the first rendition as the original even when its language is unknown.
    val installed = tags.filterIndexed { index, tag ->
        displayLanguageTag(tag)?.let(seen::add) ?: (index == 0)
    }
    return if (installed.size == 1 && seen.isEmpty()) emptyList() else installed
}

@Composable
internal fun rememberEditionMenu(book: Book?, installedOnly: Boolean = false): EditionMenuState? {
    if (book?.openableUrl == null) return null
    val context = LocalContext.current
    val menu = remember(
        installedOnly, book.url, book.source, book.localUri, book.remoteUuid, book.browseServerId,
        book.linkGeneration, book.downloadedAt, book.fileModifiedAt,
    ) { EditionMenuState() }
    LaunchedEffect(menu, menu.refresh) {
        menu.downloadFailed = false
        try {
            val current = BookEditions.forBook(context, book)
            menu.edition = current
            suspend fun local() {
                menu.tags = withContext(Dispatchers.IO) { current.languages(context.container.assetRetriever) }
            }
            if (installedOnly) {
                current.changes().collect { change ->
                    if (change == BookEditions.Change.FILE) {
                        menu.tags = try {
                            withContext(Dispatchers.IO) {
                                installedTags(current.languages(context.container.assetRetriever))
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                    menu.selected = current.chosen
                    if (menu.tags.size < 2) menu.open = false
                }
                return@LaunchedEffect
            }
            val loaded = current.revision
            local()
            val server = current.server ?: return@LaunchedEffect
            val source = current.source ?: return@LaunchedEffect
            if (server.credentials == null || context.container.localNetwork.blocks(server.baseUrl)) return@LaunchedEffect
            menu.declared = context.container.database.bookMetadataDao().forBook(book.url)
                .flatMap { it.toSnapshot().languages }
            var scheduled = false
            var finished = false
            while (true) {
                val result = source.edition(server, current.id)
                menu.status = result
                if (!result.active && (result.revision == null || current.revision == result.revision)) {
                    if (loaded != current.revision) local()
                    break
                }
                if (finished) {
                    menu.downloadFailed = true
                    break
                }
                if (!scheduled) {
                    if (!withContext(Dispatchers.IO) { current.matches(result.source) }) {
                        menu.downloadFailed = true
                        break
                    }
                    EditionWorker.schedule(context, current).await()
                    scheduled = true
                }
                // Recheck the revision after the last worker exits, including failed or cancelled chains.
                finished = WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(current.workName)
                    .first().all { it.state.isFinished }
                if (!finished) delay(4000)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (menu.status != null || menu.open) menu.downloadFailed = true
        }
    }

    return menu.takeIf { installedOnly || it.available || it.open }
}

@Composable
internal fun EditionMenu(book: Book) {
    val menu = rememberEditionMenu(book) ?: return
    TextButton(onClick = { menu.open = true }) { Text(stringResource(R.string.edition_language)) }
    if (menu.open) EditionSheet(menu, onDismiss = { menu.open = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditionSheet(
    menu: EditionMenuState,
    page: ReaderTranslateEntry? = null,
    onPage: (ReaderTranslateEntry) -> Unit = {},
    onDismiss: () -> Unit,
    installedChoices: (@Composable (listening: Boolean, choose: (String) -> Unit) -> Unit)? = null,
) {
    val current = menu.edition ?: return
    val info = menu.status
    val context = LocalContext.current
    val activity = LocalActivity.current as? ReaderActivity
    val scope = rememberCoroutineScope()
    val playback = context.container.readAloud.session
    val session by playback.collectAsStateWithLifecycle()
    val listening = session?.bookId == current.book.url
    var adding by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<String?>(null) }
    var quality by remember { mutableStateOf("literary") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val language = target

    fun back() {
        if (busy) return
        when {
            target != null -> target = null
            adding -> adding = false
            else -> menu.open = false
        }
    }

    fun choose(tag: String) {
        if (busy || playback.value?.bookId == current.book.url || page == ReaderTranslateEntry.Stop) return
        if (activity == null) {
            current.selectLanguage(tag)
            onDismiss()
            return
        }
        busy = true
        scope.launch {
            try {
                activity.switchEdition(current, tag)
            } finally {
                busy = false
            }
        }
    }

    fun submit(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } finally {
                // Sync can accept the job even when the response or the dialog was lost.
                EditionWorker.schedule(context, current)
                adding = false
                target = null
                menu.refresh++
                busy = false
            }
        }
    }

    LiseurModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            confirmValueChange = { !busy || it != SheetValue.Hidden },
        ),
        scrimColor = if (activity == null && installedChoices == null) Color.Transparent else BottomSheetDefaults.ScrimColor,
        onBack = ::back,
    ) {
        Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = contentWidthCap(windowWidth()))) {
            when {
                installedChoices != null -> installedChoices(listening, ::choose)
                language != null && info != null -> {
                    EditionConfirmation(
                        language, quality, busy, onQuality = { quality = it }, onBack = ::back,
                    ) {
                        submit {
                            check(withContext(Dispatchers.IO) { current.matches(info.source) })
                            current.source!!.translate(current.server!!, current.id, info.source, language, quality)
                        }
                    }
                }
                adding -> LanguagePicker(
                    title = stringResource(R.string.edition_add),
                    languages = remember(menu.tags, menu.declared, info) {
                        editionTargets(menu.tags + menu.declared + info?.languages.orEmpty())
                    },
                    pinned = emptyList(),
                    selected = null,
                    needsDownload = emptySet(),
                    onPick = { target = it },
                    onBack = ::back,
                )
                else -> EditionChoices(
                    title = stringResource(if (activity == null) R.string.edition_language else R.string.reader_menu_translate),
                    page = page, busy = busy, onPage = onPage,
                ) {
                    val selected = if (activity == null) current.chosen else activity.readingLanguage
                    BookLanguages(menu.tags, selected, listening, page == ReaderTranslateEntry.Stop, busy, ::choose)
                    EditionActions(
                        menu, current, busy, failed, onAdd = { adding = true },
                        onCancel = { job ->
                            submit { current.source!!.cancelEdition(current.server!!, current.id, job) }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun EditionChoices(
    title: String,
    page: ReaderTranslateEntry?,
    busy: Boolean,
    onPage: (ReaderTranslateEntry) -> Unit,
    languages: @Composable () -> Unit,
) {
    val eInk = LocalEInk.current
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (eInk) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    languages()
                }
                if (page != null) {
                    HorizontalDivider()
                    PageAction(page, !busy) { onPage(page) }
                }
            }
        }
    }
}

internal fun editionTargets(included: List<String>): List<String> {
    val spoken = TranslationLanguages.declared(included)
    return TranslationLanguages.all().filter { tag -> spoken.none { TranslationLanguages.same(it, tag) } }
}

@Composable
private fun BookLanguages(
    tags: List<String>,
    chosen: String?,
    listening: Boolean,
    translating: Boolean,
    busy: Boolean,
    onChoose: (String) -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val eInk = LocalEInk.current
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(Icons.Outlined.Language, null)
        Column {
            Text(stringResource(R.string.edition_languages), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(if (tags.size > 1) R.string.edition_included else R.string.whole_book_title),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
            )
        }
    }
    if (tags.size < 2) return
    val active = chosen?.takeIf { it in tags } ?: tags.first()
    FlowRow(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tags.forEach { tag ->
            val selected = tag == active
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (selected && !eInk) colors.primaryContainer else colors.surface,
                border = BorderStroke(
                    if (eInk && selected) 2.dp else 1.dp,
                    when {
                        eInk -> colors.outline
                        selected -> colors.primary
                        else -> colors.outlineVariant
                    },
                ),
                modifier = Modifier.selectable(
                    selected = selected, enabled = !busy && !listening && !translating,
                    role = Role.RadioButton, onClick = { if (!selected) onChoose(tag) },
                ),
            ) {
                Row(
                    Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selected) Icon(Icons.Filled.Check, null, Modifier.size(18.dp))
                    Text(TranslationLanguages.name(displayLanguageTag(tag) ?: tag, locale), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
    if (listening || translating) {
        Text(
            stringResource(if (listening) R.string.edition_stop_audio else R.string.edition_stop_page),
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun EditionActions(
    menu: EditionMenuState,
    current: BookEditions,
    busy: Boolean,
    failed: Boolean,
    onAdd: () -> Unit,
    onCancel: (String) -> Unit,
) {
    val info = menu.status
    val locale = LocalConfiguration.current.locales[0]
    if (failed || info?.state == "failed") {
        Text(stringResource(R.string.edition_failed), color = MaterialTheme.colorScheme.error)
    }
    when {
        menu.downloadFailed -> {
            Text(stringResource(R.string.audiobook_download_failed), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { menu.refresh++ }, enabled = !busy) {
                Text(stringResource(R.string.book_details_retry_download))
            }
        }
        info?.active == true -> {
            Text(
                listOfNotNull(
                    stringResource(R.string.whole_book_running),
                    info.target?.let { TranslationLanguages.name(it, locale) },
                    info.progress?.let { "$it%" },
                ).joinToString(" · "),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (info.job != null && current.server?.canManageLibrary == true) {
                TextButton(enabled = !busy && info.state != "cancelling", onClick = { onCancel(info.job) }) {
                    Text(stringResource(R.string.edition_cancel_all))
                }
            }
        }
        info?.revision != null && info.revision != current.revision -> Text(stringResource(R.string.state_downloading))
        info?.available == true -> TextButton(onClick = onAdd, enabled = !busy) {
            Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
            Text(stringResource(R.string.edition_add), Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun PageAction(page: ReaderTranslateEntry, enabled: Boolean, onClick: () -> Unit) {
    val stop = page == ReaderTranslateEntry.Stop
    val locale = LocalConfiguration.current.locales[0]
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (stop) Icons.Filled.Close else Icons.Outlined.Translate, null)
        Column(Modifier.weight(1f)) {
            Text(stringResource(if (stop) R.string.translation_page_stop else R.string.reader_menu_translate_detail))
            val detail = when (page) {
                is ReaderTranslateEntry.Into -> {
                    val target = TranslationLanguages.name(page.languages.target, locale)
                    page.languages.source?.let {
                        stringResource(R.string.whole_book_languages, TranslationLanguages.name(it, locale), target)
                    } ?: target
                }
                ReaderTranslateEntry.SetUp -> stringResource(R.string.translation_setup_turn_on)
                ReaderTranslateEntry.Stop -> null
            }
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!stop) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EditionConfirmation(
    language: String,
    quality: String,
    busy: Boolean,
    onQuality: (String) -> Unit,
    onBack: () -> Unit,
    onConfirm: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, enabled = !busy) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back))
            }
            Text(
                stringResource(R.string.reader_translate_into, TranslationLanguages.name(language, locale)),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Text(stringResource(R.string.edition_paid), Modifier.padding(8.dp), style = MaterialTheme.typography.bodyMedium)
        Column(Modifier.selectableGroup()) {
            listOf(
                "fast" to R.string.edition_fast, "standard" to R.string.edition_standard,
                "literary" to R.string.edition_literary,
            ).forEach { (value, label) ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                        selected = quality == value, enabled = !busy, role = Role.RadioButton,
                        onClick = { onQuality(value) },
                    ).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    RadioButton(selected = quality == value, enabled = !busy, onClick = null)
                    Text(stringResource(label))
                }
            }
        }
        Button(onClick = onConfirm, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(8.dp)) {
            Text(stringResource(R.string.whole_book_confirm))
        }
    }
}
