package com.chmouel.liseur.reader

import android.Manifest
import android.content.pm.PackageManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.AlertDialog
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
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkManager
import androidx.work.await
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.remote.EditionStatus
import com.chmouel.liseur.translate.BookTranslationPreferencesEditor
import com.chmouel.liseur.translate.KeptTranslation
import com.chmouel.liseur.translate.LanguagePicker
import com.chmouel.liseur.translate.ML_KIT_PROVIDER
import com.chmouel.liseur.translate.RetryPending
import com.chmouel.liseur.translate.StaleEstimate
import com.chmouel.liseur.translate.WholeBookTranslations
import com.chmouel.liseur.translate.pageIdentityService
import com.chmouel.liseur.translate.PageLanguagePicker
import com.chmouel.liseur.translate.PageTranslationSetup
import com.chmouel.liseur.translate.PairState
import com.chmouel.liseur.translate.ServiceTranslate
import com.chmouel.liseur.translate.TranslationError
import com.chmouel.liseur.translate.TranslationLanguages
import com.chmouel.liseur.translate.WholeBookBusyException
import com.chmouel.liseur.translate.WholeBookPreview
import com.chmouel.liseur.translate.isLiteraryEdition
import com.chmouel.liseur.ui.Segment
import com.chmouel.liseur.ui.SegmentedChoiceRow
import com.chmouel.liseur.translate.stateFor
import com.chmouel.liseur.translate.wholeBookPauseReason
import com.chmouel.liseur.translate.wholeBookPauseCode
import com.chmouel.liseur.translate.retryDeadline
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

    var unavailable by mutableStateOf(false)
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
        menu.unavailable = false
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
            if (server.credentials == null || context.container.localNetwork.blocks(server.baseUrl)) {
                menu.unavailable = true
                return@LaunchedEffect
            }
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
            if (menu.status != null) menu.downloadFailed = true else menu.unavailable = true
        }
    }

    return menu
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditionSheet(
    menu: EditionMenuState,
    page: ReaderTranslateEntry? = null,
    onPage: (ReaderTranslateEntry) -> Unit = {},
    onDismiss: () -> Unit,
    bookLanguages: List<String> = emptyList(),
    reviewOnOpen: Boolean = false,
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
    var pickingPage by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<String?>(null) }
    var quality by remember { mutableStateOf("literary") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val language = target
    val jobs = context.container.wholeBookTranslations
    val records by jobs.records.collectAsStateWithLifecycle(initialValue = emptyList())
    val analysis by jobs.analysis.collectAsStateWithLifecycle()
    val task = analysis?.takeIf { it.bookUrl == current.book.url }
    val record = records.firstOrNull { it.bookUrl == current.book.url }
    val local = current.source == null
    val attempts by jobs.attempts.collectAsStateWithLifecycle()
    val attempt = attempts[current.book.url] ?: 0L
    var failure by remember(current.book.url, record?.generation, record?.state, record?.reason) {
        mutableStateOf<WholeBookTranslations.StartFailure?>(null)
    }
    LaunchedEffect(jobs, current.book.url, record?.generation, record?.state, record?.reason) {
        jobs.startFailures.collect {
            if (it.bookUrl == current.book.url && it.appliesTo(jobs.attempts.value[it.bookUrl] ?: 0L, record)) {
                failure = it
            }
        }
    }
    val feature = context.container.translate as? ServiceTranslate
    var from by remember { mutableStateOf<String?>(null) }
    var detected by remember { mutableStateOf(false) }
    var reviewRequested by remember { mutableStateOf(reviewOnOpen && page == null) }
    LaunchedEffect(record, task, local) {
        if (!reviewRequested || !local || record == null && task == null) return@LaunchedEffect
        reviewRequested = false
        if (task != null || record?.state == "paused") {
            from = task?.source ?: record?.source
            target = task?.target ?: record?.target
            detected = from != null
            adding = true
        }
    }
    LaunchedEffect(record?.state, local) {
        if (installedChoices == null && local && record?.state == "done") menu.refresh++
    }

    fun back() {
        if (busy) return
        when {
            pickingPage -> pickingPage = false
            target != null -> target = null
            adding -> { adding = false; detected = false; from = null }
            else -> { menu.open = false; if (page == null) onDismiss() }
        }
    }

    fun choose(tag: String) {
        if (busy || playback.value?.bookId == current.book.url || page == ReaderTranslateEntry.Stop) return
        if (activity == null || page == null && !activity.reading(current.book.url)) {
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
                pickingPage && feature != null -> PageLanguagePicker(
                    feature, bookLanguages, onBack = ::back,
                    onSettings = { onPage(ReaderTranslateEntry.SetUp) },
                    onStart = { onPage(ReaderTranslateEntry.Into(it)) },
                )
                adding && local && feature != null -> {
                    LaunchedEffect(current, detected) {
                        if (!detected) {
                            try {
                                from = jobs.language(current.book.url)
                                detected = true
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failed = true
                                adding = false
                            }
                        }
                    }
                    val source = from
                    when {
                        !detected -> Text(stringResource(R.string.whole_book_opening))
                        source == null -> LanguagePicker(
                            stringResource(R.string.translation_picker_source), TranslationLanguages.all(),
                            emptyList(), null, emptySet(), { from = it }, ::back,
                        )
                        else -> LocalEditionPicker(
                            current, feature, source, language, menu.tags, record,
                            resumeLiterary = task?.takeIf { it.target == language }?.literary
                                ?: (record?.target == language && record?.identity?.isLiteraryEdition() == true),
                            onPick = { target = it }, onBack = ::back, onStart = {
                                target = null
                                adding = false
                                failed = false
                            }, onSettings = { onPage(ReaderTranslateEntry.SetUp) },
                        )
                    }
                }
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
                    page = {
                        if (page != null) {
                            PageAction(page, feature, bookLanguages, !busy, onPick = { pickingPage = true }, onPage = onPage)
                            HorizontalDivider()
                        }
                    },
                ) {
                    val selected = if (page == null) current.chosen else activity?.readingLanguage
                    BookLanguages(menu.tags, selected, listening, page == ReaderTranslateEntry.Stop, busy, ::choose)
                    if (task != null && local) {
                        TextButton(onClick = {
                            from = task.source
                            target = task.target
                            detected = true
                            adding = true
                        }) { Text(stringResource(R.string.edition_translate_book) + " · " + TranslationLanguages.name(task.target, LocalConfiguration.current.locales[0])) }
                        TextButton(onClick = { jobs.cancelAnalysis(task) }) { Text(stringResource(R.string.cancel)) }
                    }
                    if (!local && (record?.state == "running" || record?.state == "paused")) {
                        Text(stringResource(R.string.whole_book_linked))
                        LocalEditionProgress(record)
                    }
                    if (local && feature != null) {
                        val ready by feature.ready.collectAsStateWithLifecycle()
                        val active = records.firstOrNull { it.state == "running" }
                        when {
                            record?.state == "paused" && active != null -> {
                                LocalEditionProgress(record)
                                Text(stringResource(R.string.whole_book_already_running))
                                LocalEditionProgress(active)
                            }
                            record?.state == "running" || record?.state == "paused" -> LocalEditionProgress(record) {
                                from = record.source
                                detected = true
                                target = record.target
                                adding = true
                            }
                            active != null -> {
                                Text(stringResource(R.string.whole_book_already_running))
                                LocalEditionProgress(active)
                            }
                            task != null -> Unit
                            !ready -> TextButton(onClick = { onPage(ReaderTranslateEntry.SetUp) }) {
                                Text(stringResource(R.string.translation_open_settings))
                            }
                            else -> TextButton(onClick = { adding = true }) {
                                Icon(Icons.Outlined.Add, null)
                                Text(stringResource(R.string.edition_add))
                            }
                        }
                        when (failure?.takeIf { it.appliesTo(attempt, record) }?.error) {
                            null -> if (failed) Text(stringResource(R.string.whole_book_scan_failed))
                            is RetryPending -> Unit // The pause banner shows the deadline.
                            is StaleEstimate, is TranslationError.SettingsChanged -> Text(stringResource(R.string.edition_stale))
                            else -> Text(stringResource(R.string.edition_failed))
                        }
                    } else EditionActions(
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
    page: @Composable () -> Unit,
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
                page()
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    languages()
                }
            }
        }
    }
}

internal fun editionTargets(included: List<String>, offered: Collection<String> = TranslationLanguages.all()): List<String> {
    val spoken = TranslationLanguages.declared(included)
    return offered.filter { tag -> spoken.none { TranslationLanguages.same(it, tag) } }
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
        menu.unavailable -> {
            Text(stringResource(R.string.edition_failed))
            TextButton(onClick = { menu.status = null; menu.refresh++ }) {
                Text(stringResource(R.string.whole_book_try_again))
            }
        }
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
private fun PageAction(
    page: ReaderTranslateEntry,
    feature: ServiceTranslate?,
    bookLanguages: List<String>,
    enabled: Boolean,
    onPick: () -> Unit,
    onPage: (ReaderTranslateEntry) -> Unit,
) {
    val stop = page == ReaderTranslateEntry.Stop
    val ready = feature?.ready?.collectAsStateWithLifecycle()?.value == true
    if (page == ReaderTranslateEntry.SetUp && feature != null && feature.offersSetup && !ready) {
        val chosen by feature.chosen.collectAsStateWithLifecycle()
        if (!chosen) {
            PageTranslationSetup(feature, enabled, onPick, onSettings = { onPage(page) })
            return
        }
    }
    val choose = page == ReaderTranslateEntry.SetUp && ready
    val locale = LocalConfiguration.current.locales[0]
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button) {
            if (choose) onPick() else onPage(page)
        }.padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (stop) Icons.Filled.Close else Icons.Outlined.Translate, null)
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(if (stop) R.string.translation_page_stop else R.string.reader_menu_translate_detail),
                style = MaterialTheme.typography.titleMedium,
            )
            val detail = when (page) {
                is ReaderTranslateEntry.Into -> {
                    val target = TranslationLanguages.name(page.languages.target, locale)
                    page.languages.source?.let {
                        stringResource(R.string.whole_book_languages, TranslationLanguages.name(it, locale), target)
                    } ?: target
                }
                ReaderTranslateEntry.SetUp -> stringResource(if (choose) R.string.translation_choose_language else R.string.translation_setup_turn_on)
                ReaderTranslateEntry.Stop -> null
            }
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (page is ReaderTranslateEntry.Into && feature != null) {
            IconButton(onClick = onPick, enabled = enabled) {
                Icon(Icons.Outlined.Edit, stringResource(R.string.translation_choose_language))
            }
        } else if (!stop) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (choose && enabled && feature != null) {
        val source = TranslationLanguages.source(bookLanguages)
        val app = TranslationLanguages.of(locale.toLanguageTag())
        if (source != null && app != null && TranslationLanguages.same(source, app)) {
            PageLanguagePicker(
                feature, bookLanguages, onBack = onPick, onSettings = { onPage(page) },
                onStart = { onPage(ReaderTranslateEntry.Into(it)) }, shortcuts = true,
            )
        }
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

@Composable
private fun RetryNotice(deadline: Long) {
    val time = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(deadline))
    Text(stringResource(R.string.edition_retry_at, time))
}

@Composable
private fun retryPending(deadline: Long): Boolean {
    var waiting by remember(deadline) { mutableStateOf(deadline > System.currentTimeMillis()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { waiting = deadline > System.currentTimeMillis() }
    LaunchedEffect(deadline, waiting) {
        while (waiting) {
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0) waiting = false else delay(remaining.coerceAtMost(60_000))
        }
    }
    return waiting
}

@Composable
internal fun LocalEditionProgress(record: KeptTranslation, showTitle: Boolean = true, review: (() -> Unit)? = null) {
    val context = LocalContext.current
    val jobs = context.container.wholeBookTranslations
    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0]
    val running = record.state == "running"
    val stage by jobs.stage.collectAsStateWithLifecycle()
    var confirm by remember(record.bookUrl, record.generation) { mutableStateOf(false) }
    val book by remember(record.bookUrl) { context.container.database.bookDao().observeByUrl(record.bookUrl) }
        .collectAsStateWithLifecycle(initialValue = null)
    val title = book?.takeIf { it.url == record.bookUrl }?.title
    if (showTitle) title?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
    Text(
        listOf(
            stringResource(if (running) stage ?: R.string.whole_book_running else wholeBookPauseReason(record.reason)),
            stringResource(if (record.identity.isLiteraryEdition()) R.string.edition_literary else R.string.edition_standard),
            record.source?.let { TranslationLanguages.name(it, locale) + " → " }.orEmpty() +
                TranslationLanguages.name(record.target, locale),
            "${record.done} / ${record.total}",
        ).joinToString(" · "),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    if (running) {
        androidx.compose.material3.LinearProgressIndicator(
            progress = { record.done.toFloat() / record.total.coerceAtLeast(1) },
            modifier = Modifier.fillMaxWidth(),
        )
        if (!androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            Text(stringResource(R.string.edition_background))
        }
    } else {
        wholeBookPauseCode(record.reason)?.takeIf { it > 0 }?.let { Text("HTTP $it") }
        val parts = record.reason.orEmpty().split('@')
        if (parts.size == 3) {
            Text(stringResource(R.string.edition_location, parts[1].toIntOrNull() ?: 0, parts[2]))
            val device = pageIdentityService(record.identity) == ML_KIT_PROVIDER
            Text(stringResource(if (device) R.string.edition_retry_local else R.string.edition_retry_remote))
        }
        val deadline = retryDeadline(record.reason)
        if (retryPending(deadline)) RetryNotice(deadline)
    }
    Row {
        if (running) {
            TextButton(onClick = { jobs.pause(record.bookUrl) }) { Text(stringResource(R.string.whole_book_pause)) }
        } else if (review != null) {
            TextButton(onClick = review) { Text(stringResource(R.string.whole_book_resume)) }
        }
        TextButton(enabled = title != null, onClick = { confirm = true }) { Text(stringResource(R.string.cancel)) }
    }
    if (confirm && title != null) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(title) },
            text = { Text(stringResource(R.string.whole_book_cancel_progress)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    scope.launch { jobs.delete(record) }
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.back)) }
            },
        )
    }
}

@Composable
private fun LocalEditionPicker(
    edition: BookEditions,
    feature: ServiceTranslate,
    source: String,
    target: String?,
    installed: List<String>,
    record: KeptTranslation?,
    resumeLiterary: Boolean,
    onPick: (String) -> Unit,
    onBack: () -> Unit,
    onStart: () -> Unit,
    onSettings: () -> Unit,
) {
    val jobs = LocalContext.current.container.wholeBookTranslations
    val service by feature.service.collectAsStateWithLifecycle(initialValue = null)
    val current = service ?: return
    val locale = LocalConfiguration.current.locales[0]
    var revision by remember { mutableIntStateOf(0) }
    var download by remember { mutableStateOf(false) }
    var pairs by remember { mutableStateOf<Map<String, PairState>?>(null) }
    var loaded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val analysis by jobs.analysis.collectAsStateWithLifecycle()
    var standardOnly by remember(current, target) { mutableStateOf(resumeLiterary && !current.supportsPinned) }
    var literary by remember(current, target) { mutableStateOf(resumeLiterary && current.supportsPinned) }
    var offersLiterary by remember(current, target) { mutableStateOf(resumeLiterary && current.supportsPinned) }
    var preview by remember(current, target, literary) { mutableStateOf<WholeBookPreview?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }
    val context = LocalContext.current
    var pending by remember { mutableStateOf<WholeBookPreview?>(null) }
    var starting by remember { mutableStateOf(false) }
    fun start(approved: WholeBookPreview) {
        starting = true
        scope.launch {
            try {
                jobs.approve(approved)
                onStart()
            } catch (e: CancellationException) {
                throw e
            } catch (_: RetryPending) {
                revision++
            } catch (_: TranslationError.SettingsChanged) {
                error = R.string.edition_stale
                preview = null
            } catch (_: WholeBookBusyException) {
                error = R.string.whole_book_already_running
            } catch (_: Exception) {
                error = R.string.edition_failed
            } finally {
                starting = false
            }
        }
    }
    val permissions = context.getSharedPreferences("edition-notifications", Context.MODE_PRIVATE)
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        pending?.let { start(it) }
        pending = null
    }
    fun approve(approved: WholeBookPreview) {
        if (Build.VERSION.SDK_INT >= 33 && !permissions.getBoolean("asked", false) &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pending = approved
            permissions.edit().putBoolean("asked", true).apply()
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            start(approved)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!current.supportsPinned) revision++
    }
    LaunchedEffect(current, source, target, revision, literary, record?.generation, record?.state, record?.reason) {
        loaded = false
        preview = null
        error = null
        try {
            current.refresh()
            pairs = current.targets(source)
            if (target != null) {
                when (pairs?.stateFor(target)) {
                    PairState.Unsupported -> error = R.string.translation_unsupported
                    PairState.NeedsDownload -> Unit
                    PairState.Ready, null -> {
                        if (literary) {
                            try {
                                feature.openPinned(source, target, bookUrl = edition.book.url, literary = true).close()
                            } catch (_: TranslationError.Unsupported) {
                                standardOnly = true
                                offersLiterary = false
                                literary = false
                                return@LaunchedEffect
                            }
                        }
                        val checked = jobs.prepare(edition.book.url, source, target, literary)
                        offersLiterary = checked.offersLiterary
                        preview = checked
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = when (e) {
                is TranslationError.Unsupported -> if (e.archive) R.string.whole_book_file_unsupported else R.string.translation_unsupported
                is java.util.zip.ZipException -> R.string.whole_book_file_unsupported
                is TranslationError.SettingsChanged -> R.string.whole_book_settings_changed
                is TranslationError.NotSetUp -> R.string.translation_open_settings
                else -> R.string.whole_book_scan_failed
            }
        } finally {
            loaded = true
        }
    }
    if (loaded && target == null && error == null) {
        val supported = pairs?.filterValues { it != PairState.Unsupported }?.keys
        LanguagePicker(
            title = stringResource(R.string.edition_add),
            languages = editionTargets(installed + source, supported ?: TranslationLanguages.all()),
            pinned = emptyList(), selected = null,
            needsDownload = pairs?.filterValues { it == PairState.NeedsDownload }?.keys.orEmpty(),
            onPick = onPick, onBack = onBack,
        )
        return
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) }
        if (target != null) Text(
            stringResource(R.string.whole_book_languages, TranslationLanguages.name(source, locale), TranslationLanguages.name(target, locale)),
            style = MaterialTheme.typography.titleLarge,
        )
        Text(stringResource(current.label))
        if (target != null && current.supportsPinned) {
            BookTranslationPreferencesEditor(context.container, edition.book.url, target) {
                preview = null
                revision++
            }
        }
        if (target != null && offersLiterary) {
            SegmentedChoiceRow(Modifier.fillMaxWidth()) {
                Segment(0, 2, !literary, onClick = { literary = false }, enabled = pending == null && !starting) {
                    Text(stringResource(R.string.edition_standard))
                }
                Segment(1, 2, literary, onClick = { literary = true }, enabled = pending == null && !starting) {
                    Text(stringResource(R.string.edition_literary))
                }
            }
            Text(stringResource(R.string.whole_book_literary_help), style = MaterialTheme.typography.bodySmall)
        }
        if (standardOnly) Text(stringResource(R.string.edition_standard_only))
        val checked = preview
        when {
            error != null -> {
                val message = if (error == R.string.translation_unsupported && target != null) {
                    stringResource(R.string.translation_unsupported,
                        TranslationLanguages.name(source, locale), TranslationLanguages.name(target, locale))
                } else stringResource(requireNotNull(error))
                Text(message, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { revision++ }) { Text(stringResource(R.string.whole_book_try_again)) }
                TextButton(onClick = onSettings) { Text(stringResource(R.string.translation_open_settings)) }
            }
            !loaded -> {
                Text(stringResource(R.string.whole_book_scanning))
                analysis?.takeIf { it.bookUrl == edition.book.url }?.let { task ->
                    val progress by task.progress.collectAsStateWithLifecycle()
                    androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(progress)
                    Text(stringResource(R.string.edition_background))
                    TextButton(onClick = { jobs.cancelAnalysis(task); onBack() }) { Text(stringResource(R.string.cancel)) }
                }
            }
            target != null && pairs?.stateFor(target) == PairState.NeedsDownload -> {
                Button(onClick = { download = true }) { Text(stringResource(R.string.translation_download)) }
                if (download) current.Downloads(source, target, { download = false; revision++ }, { download = false })
            }
            checked != null -> {
                Text(checked.title, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.edition_coverage, checked.total, checked.cached,
                    checked.total - checked.cached, checked.characters))
                val work = checked.literaryWork
                if (checked.cacheOnly) {
                    Text(stringResource(R.string.edition_no_send))
                    if (current.credited) current.Credit(MaterialTheme.colorScheme.surface, Modifier)
                } else if (work != null) {
                    Text(stringResource(R.string.edition_work,
                        stringResource(if (work.guideMissing) R.string.edition_guide_needed else R.string.edition_guide_saved),
                        work.drafts, work.reviews))
                } else if (checked.missing != null && (checked.cached > 0 || checked.missing < checked.total)) {
                    Text(stringResource(R.string.edition_unique, checked.missing))
                }
                if (!checked.cacheOnly && current.supportsPinned) {
                    checked.model?.let {
                        Text(listOfNotNull(checked.destination, it).joinToString(" · "), style = MaterialTheme.typography.labelLarge)
                    }
                    Text(stringResource(R.string.whole_book_consent, checked.destination ?: stringResource(current.label)))
                    val cost = checked.cost
                    if (cost == null) Text(stringResource(R.string.whole_book_price_unknown))
                    else {
                        val format = java.text.NumberFormat.getCurrencyInstance(locale).apply {
                            currency = java.util.Currency.getInstance("USD")
                            maximumFractionDigits = 4
                        }
                        Text(stringResource(R.string.whole_book_cost, format.format(cost.start), format.format(cost.endInclusive)))
                    }
                } else if (!checked.cacheOnly) {
                    Text(stringResource(current.summary))
                    if (current.credited) current.Credit(MaterialTheme.colorScheme.surface, Modifier)
                }
                var confirm by remember(checked) { mutableStateOf(false) }
                val action = stringResource(when {
                    checked.cacheOnly -> R.string.edition_rebuild
                    current.credited -> current.action
                    else -> R.string.whole_book_confirm
                })
                val deadline = checked.waitUntil(confirmed = true)
                val waiting = retryPending(deadline)
                if (waiting) {
                    RetryNotice(deadline)
                    TextButton(onClick = onSettings) { Text(stringResource(R.string.translation_choose_service)) }
                }
                Button(enabled = !waiting && pending == null && !starting, onClick = {
                    if (checked.replacesPaused) confirm = true else approve(checked)
                }) { Text(action) }
                if (confirm && !waiting) {
                    AlertDialog(
                        onDismissRequest = { confirm = false },
                        title = { Text(checked.title) },
                        text = { Text(stringResource(
                            if (checked.cacheOnly || !current.supportsPinned) R.string.edition_replace_local
                            else R.string.whole_book_replace_progress,
                        )) },
                        confirmButton = {
                            TextButton(onClick = {
                                confirm = false
                                approve(checked.copy(replacementConfirmed = true))
                            }) { Text(action) }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.back)) }
                        },
                    )
                }
            }
        }
    }
}
