package com.chmouel.liseur.reader

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkManager
import androidx.work.await
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.remote.EditionStatus
import com.chmouel.liseur.translate.TranslationLanguages
import com.chmouel.liseur.translate.LanguagePicker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun EditionMenu(book: Book, enabled: Boolean = true) {
    if (book.openableUrl == null) return
    key(book.url, book.source, book.localUri, book.remoteUuid, book.browseServerId,
        book.linkGeneration, book.downloadedAt, book.fileModifiedAt) {
        EditionOptions(book, enabled)
    }
}

@Composable
private fun EditionOptions(book: Book, enabled: Boolean) {
    val context = LocalContext.current
    val activity = LocalActivity.current as? ReaderActivity
    val locale = LocalConfiguration.current.locales[0]
    val scope = rememberCoroutineScope()
    var edition by remember { mutableStateOf<BookEditions?>(null) }
    var tags by remember { mutableStateOf(emptyList<String>()) }
    var status by remember { mutableStateOf<EditionStatus?>(null) }
    var open by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<String?>(null) }
    var quality by remember { mutableStateOf("literary") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var downloadFailed by remember { mutableStateOf(false) }
    var declared by remember { mutableStateOf(emptyList<String>()) }

    LaunchedEffect(refresh) {
        downloadFailed = false
        try {
            val current = BookEditions.forBook(context, book)
            edition = current
            suspend fun local() {
                tags = withContext(Dispatchers.IO) { current.languages(context.container.assetRetriever) }
            }
            val loaded = current.revision
            local()
            val server = current.server ?: return@LaunchedEffect
            val source = current.source ?: return@LaunchedEffect
            if (server.credentials == null || context.container.localNetwork.blocks(server.baseUrl)) return@LaunchedEffect
            declared = context.container.database.bookMetadataDao().forBook(book.url)
                .flatMap { it.toSnapshot().languages }
            var scheduled = false
            var finished = false
            while (true) {
                val result = source.edition(server, current.id)
                status = result
                if (!result.active && (result.revision == null || current.revision == result.revision)) {
                    if (loaded != current.revision) local()
                    break
                }
                if (finished) {
                    downloadFailed = true
                    break
                }
                if (!scheduled) {
                    if (!withContext(Dispatchers.IO) { current.matches(result.source) }) {
                        downloadFailed = true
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
            if (status != null || open) downloadFailed = true
        }
    }

    val current = edition ?: return
    val info = status
    if (tags.size < 2 && info?.available != true && info?.active != true && info?.revision == null && !open) return
    val label = stringResource(R.string.edition_language)
    TextButton(onClick = { open = true }, enabled = enabled) { Text(label) }
    if (!open) return
    val playback = context.container.readAloud.session
    val session by playback.collectAsStateWithLifecycle()
    val language = target
    fun dismiss() {
        open = false
        adding = false
        target = null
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
                refresh++
                busy = false
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text(language?.let { TranslationLanguages.name(it, locale) } ?: label) },
        text = {
            Column {
                if (failed || info?.state == "failed") Text(stringResource(R.string.edition_failed), color = MaterialTheme.colorScheme.error)
                when {
                    language != null -> {
                        Text(stringResource(R.string.edition_paid))
                        listOf("fast" to R.string.edition_fast, "standard" to R.string.edition_standard,
                            "literary" to R.string.edition_literary).forEach { (value, title) ->
                            TextButton(onClick = { quality = value }, enabled = !busy) {
                                Text((if (quality == value) "✓ " else "") + stringResource(title))
                            }
                        }
                    }
                    adding -> {
                        val targets = remember(tags, declared, info) {
                            editionTargets(tags + declared + info?.languages.orEmpty())
                        }
                        LanguagePicker(
                            title = stringResource(R.string.edition_add),
                            languages = targets,
                            pinned = emptyList(),
                            selected = null,
                            needsDownload = emptySet(),
                            onPick = { target = it },
                            onBack = { adding = false },
                        )
                    }
                    else -> {
                        LazyColumn(Modifier.heightIn(max = 280.dp)) {
                            items(tags) { tag ->
                                val selected = tag == (current.chosen ?: tags.first())
                                TextButton(onClick = {
                                    if (busy || playback.value?.bookId == book.url) return@TextButton
                                    if (activity == null) {
                                        current.choose(tag)
                                        dismiss()
                                    } else {
                                        busy = true
                                        scope.launch {
                                            try {
                                                activity.switchEdition(current, tag)
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    }
                                }, enabled = !selected && !busy && session?.bookId != book.url) {
                                    Text((if (selected) "✓ " else "") + TranslationLanguages.name(tag, locale))
                                }
                            }
                        }
                        if (downloadFailed) {
                            Text(stringResource(R.string.audiobook_download_failed), color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { refresh++ }, enabled = !busy) {
                                Text(stringResource(R.string.book_details_retry_download))
                            }
                        } else if (info?.active == true) {
                            Text(stringResource(R.string.whole_book_running) + " · " + info.target.orEmpty() +
                                (info.progress?.let { " $it%" } ?: ""))
                            if (info.job != null && current.server?.canManageLibrary == true) {
                                TextButton(enabled = !busy && info.state != "cancelling", onClick = {
                                    submit { current.source!!.cancelEdition(current.server, current.id, info.job) }
                                }) { Text(stringResource(R.string.edition_cancel_all)) }
                            }
                        } else if (info?.revision != null && info.revision != current.revision) {
                            Text(stringResource(R.string.state_downloading))
                        } else if (info?.available == true) {
                            TextButton(onClick = { adding = true }, enabled = !busy) { Text(stringResource(R.string.edition_add)) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (language != null && info != null) {
                TextButton(enabled = !busy, onClick = {
                    submit {
                        check(withContext(Dispatchers.IO) { current.matches(info.source) })
                        current.source!!.translate(current.server!!, current.id, info.source, language, quality)
                    }
                }) { Text(stringResource(R.string.whole_book_confirm)) }
            }
        },
        dismissButton = { TextButton(onClick = { dismiss() }, enabled = !busy) { Text(stringResource(R.string.close)) } },
    )
}

internal fun editionTargets(included: List<String>): List<String> {
    val spoken = TranslationLanguages.declared(included)
    return TranslationLanguages.all().filter { tag -> spoken.none { TranslationLanguages.same(it, tag) } }
}
