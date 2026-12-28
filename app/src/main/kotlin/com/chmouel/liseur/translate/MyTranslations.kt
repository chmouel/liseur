package com.chmouel.liseur.translate

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.library.openableUri
import com.chmouel.liseur.domain.displayAuthor
import com.chmouel.liseur.domain.displayTitle
import com.chmouel.liseur.reader.BookEditions
import com.chmouel.liseur.reader.EditionInventory
import com.chmouel.liseur.reader.EditionSheet
import com.chmouel.liseur.reader.LocalEditionProgress
import com.chmouel.liseur.reader.ReaderActivity
import com.chmouel.liseur.reader.rememberEditionMenu
import com.chmouel.liseur.ui.library.BookFileTransferViewModel
import com.chmouel.liseur.ui.library.rememberBookFileActions
import com.chmouel.liseur.ui.settings.PaneBackButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal data class TranslationItem(val book: Book, val copy: EditionInventory?, val job: KeptTranslation?, val checking: Boolean) {
    val group get() = when (job?.state) {
        "running" -> 0
        "paused" -> 1
        else -> if (checking) 2 else 3
    }
    val updated get() = maxOf(job?.updatedAt ?: 0L, copy?.modified ?: 0L)
}

internal class MyTranslationsModel(app: Application) : AndroidViewModel(app) {
    private val jobs = app.container.wholeBookTranslations
    private val changes = callbackFlow {
        val prefs = app.getSharedPreferences("editions", Context.MODE_PRIVATE)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key.endsWith("-revision")) trySend(Unit)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(Unit)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.conflate()

    // Progress changes must not scan the filesystem once per translated passage.
    private val copies = combine(app.container.libraryRepository.books, changes) { books, _ ->
        val owners = app.getSharedPreferences("editions", Context.MODE_PRIVATE).all
            .filterKeys { it.endsWith("-owner") }.values.toSet()
        books.map { it to if (it.url in owners) BookEditions.inventory(app, it) else null }
    }.flowOn(Dispatchers.IO)

    val items = combine(copies, jobs.records, jobs.analysis) { books, records, task ->
        val byUrl = records.associateBy { it.bookUrl }
        books.mapNotNull { (book, copy) ->
            val job = byUrl[book.url]
            if (copy == null && (job == null || job.state == "done") && task?.bookUrl != book.url) null
            else TranslationItem(book, copy, job, task?.bookUrl == book.url)
        }.sortedWith(compareBy<TranslationItem> { it.group }.thenByDescending { it.updated })
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
}

@Composable
internal fun TranslationSummary(items: List<TranslationItem>) {
    val bytes = items.sumOf { (it.copy?.localBytes ?: 0L) + (it.copy?.serverBytes ?: 0L) }
    Text(pluralStringResource(R.plurals.library_book_count, items.size, items.size) +
        if (bytes > 0) " · " + Formatter.formatShortFileSize(LocalContext.current, bytes) else "")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MyTranslations(items: List<TranslationItem>, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val snackbar = remember { SnackbarHostState() }
    val transfers = viewModel<BookFileTransferViewModel>(key = "edition-files")
    val files = rememberBookFileActions(snackbar, transfers)
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var review by rememberSaveable { mutableStateOf(false) }
    var manage by rememberSaveable { mutableStateOf<String?>(null) }
    val groups = items.filter {
        it.book.displayTitle.contains(query, true) || it.book.displayAuthor.orEmpty().contains(query, true)
    }.groupBy { it.group }
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.edition_mine)) }, navigationIcon = { PaneBackButton(onBack) }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.search_books)) })
            }
            if (groups.isEmpty()) item {
                Text(stringResource(if (query.isBlank()) R.string.edition_none else R.string.no_books_match))
            }
            groups.forEach { (group, rows) ->
                item {
                    Text(stringResource(when (group) {
                        0 -> R.string.whole_book_running
                        1 -> R.string.whole_book_paused
                        2 -> R.string.edition_translate_book
                        else -> R.string.edition_ready
                    }), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                }
                items(rows, key = { it.book.url }) { item ->
                    val book = item.book
                    val expanded = selected == book.url
                    val copy = item.copy
                    val locale = LocalConfiguration.current.locales[0]
                    val tags = if (copy == null) emptySet() else copy.local + copy.server
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                            supportingContent = {
                                Text(listOfNotNull(book.displayAuthor, tags.takeIf { it.isNotEmpty() }?.joinToString {
                                    TranslationLanguages.name(it, locale)
                                }).joinToString(" · "))
                            },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (copy != null) Text(Formatter.formatShortFileSize(LocalContext.current, copy.localBytes + copy.serverBytes))
                                    Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                                }
                            },
                            modifier = Modifier.clickable { selected = if (expanded) null else book.url },
                        ) { Text(book.displayTitle) }
                        if (item.group < 3 || expanded) Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                            if (item.group < 2) LocalEditionProgress(checkNotNull(item.job), showTitle = false) {
                                review = true
                                manage = book.url
                            }
                            if (item.checking) {
                                val jobs = LocalContext.current.container.wholeBookTranslations
                                val analysis by jobs.analysis.collectAsStateWithLifecycle()
                                analysis?.takeIf { it.bookUrl == book.url }?.let { task ->
                                    val progress by task.progress.collectAsStateWithLifecycle()
                                    Text(progress.ifEmpty { stringResource(R.string.whole_book_scanning) })
                                    TextButton(onClick = { review = true; manage = book.url }) {
                                        Text(stringResource(R.string.edition_translate_book))
                                    }
                                    TextButton(onClick = { jobs.cancelAnalysis(task) }) { Text(stringResource(R.string.cancel)) }
                                }
                            }
                            if (expanded) {
                                HorizontalDivider()
                                TextButton(onClick = { review = false; manage = book.url }) { Text(stringResource(R.string.edition_languages)) }
                                if (copy != null) EditionFiles(item, copy, files, snackbar)
                            }
                        }
                    }
                }
            }
            if (items.isNotEmpty()) item { TranslationSummary(items) }
        }
    }
    val snackbarMessage = stringResource(R.string.book_not_downloaded)
    items.firstOrNull { it.book.url == manage }?.let { row ->
        val menu = rememberEditionMenu(row.book)
        if (menu != null) EditionSheet(menu, reviewOnOpen = review, onPage = { manage = null; onBack() }, onDismiss = { manage = null })
        else LaunchedEffect(row.book.url) {
            manage = null
            snackbar.showSnackbar(snackbarMessage)
        }
    }
}

@Composable
private fun EditionFiles(
    item: TranslationItem, copy: EditionInventory, files: com.chmouel.liseur.ui.library.BookFileActions,
    snackbar: SnackbarHostState,
) {
    val book = item.book
    val context = LocalContext.current
    val reader = LocalActivity.current as? ReaderActivity
    val openFailure = stringResource(R.string.edition_failed)
    val storageFailure = stringResource(R.string.whole_book_reason_storage)
    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0]
    val playback by context.container.readAloud.session.collectAsStateWithLifecycle()
    val listening = playback?.bookId == book.url
    var deleting by remember(copy, item.job?.generation) { mutableStateOf(false) }
    var inUse by remember { mutableStateOf(false) }
    val jobs = context.container.wholeBookTranslations
    val analysis by jobs.analysis.collectAsStateWithLifecycle()
    fun languages(tags: Set<String>) = tags.joinToString { TranslationLanguages.name(it, locale) }
    fun open(tag: String) {
        scope.launch {
            try {
                val current = BookEditions.forBook(context, book)
                check(current.key == copy.key)
                if (tag in copy.local && tag !in copy.server) check(current.hasLocal)
                if (reader?.reading(book.url) == true) reader.switchEdition(current, tag)
                else {
                    val url = checkNotNull(book.openableUri())
                    val launch = {
                        current.selectLanguage(tag)
                        context.startActivity(ReaderActivity.intent(context, url, book.url))
                    }
                    if (reader != null) reader.leaveForEdition(book.url, launch) else launch()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                snackbar.showSnackbar(openFailure)
            }
        }
    }
    if (listening) Text(stringResource(R.string.edition_stop_audio))
    for (tag in listOfNotNull(copy.original) + (copy.local + copy.server)) {
        val labels = listOfNotNull(
            if (tag == copy.original) stringResource(R.string.book_translation_original) else null,
            if (tag in copy.local) stringResource(R.string.state_on_device) else null,
            if (tag in copy.server) stringResource(R.string.server_kind_liseur_sync) else null,
        )
        TextButton(onClick = { open(tag) }, enabled = !listening) {
            Text(stringResource(R.string.read_book) + " · " + TranslationLanguages.name(tag, locale) + " · " + labels.joinToString(" / "))
        }
    }
    TextButton(onClick = { files.save(book) }) { Text(stringResource(R.string.book_actions_save_copy)) }
    TextButton(onClick = { files.share(book) }) { Text(stringResource(R.string.book_actions_share_epub)) }
    if (copy.localRevision == null) return
    if (inUse) {
        Text(stringResource(R.string.edition_in_use))
        if (listening) TextButton(onClick = {
            if (context.container.readAloud.session.value?.bookId == book.url) context.container.readAloud.stop()
        }) { Text(stringResource(R.string.read_aloud_stop)) }
        if (reader?.reading(book.url) == true) TextButton(onClick = {
            scope.launch { reader.closeForRemoval() }
        }) { Text(stringResource(R.string.close)) }
    }
    TextButton(enabled = item.group == 3 && analysis?.bookUrl != book.url, onClick = { deleting = true }) {
        Text(stringResource(R.string.edition_remove_local), color = MaterialTheme.colorScheme.error)
    }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text(book.displayTitle) },
        text = { Text(stringResource(R.string.edition_remove_body, languages(copy.local),
            Formatter.formatShortFileSize(context, copy.localBytes))) },
        confirmButton = {
            TextButton(onClick = {
                deleting = false
                scope.launch {
                    try {
                        inUse = !jobs.removeLocal(book.url, copy, item.job?.generation)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        snackbar.showSnackbar(storageFailure)
                    }
                }
            }) { Text(stringResource(R.string.delete)) }
        },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.cancel)) } },
    )
}
