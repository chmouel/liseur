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
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.remote.EditionStatus
import com.chmouel.liseur.translate.TranslationLanguages
import com.chmouel.liseur.translate.LanguagePicker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun EditionMenu(book: Book, enabled: Boolean = true) {
    if (book.openableUrl == null) return
    val context = LocalContext.current
    val activity = LocalActivity.current as? ReaderActivity
    val locale = LocalConfiguration.current.locales[0]
    val scope = rememberCoroutineScope()
    var edition by remember(book) { mutableStateOf<BookEditions?>(null) }
    var tags by remember(book) { mutableStateOf(emptyList<String>()) }
    var status by remember(book) { mutableStateOf<EditionStatus?>(null) }
    var open by remember(book) { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<String?>(null) }
    var quality by remember { mutableStateOf("literary") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }

    LaunchedEffect(book, refresh) {
        try {
            val current = BookEditions.forBook(context, book)
            edition = current
            suspend fun local() {
                tags = withContext(Dispatchers.IO) { current.languages() }
            }
            local()
            val server = current.server ?: return@LaunchedEffect
            val source = current.source ?: return@LaunchedEffect
            if (server.credentials == null || context.container.localNetwork.blocks(server.baseUrl)) return@LaunchedEffect
            var scheduled = false
            while (true) {
                val result = source.edition(server, current.id)
                status = result
                if (result.job == null && (result.revision == null || current.revision == result.revision)) {
                    local()
                    break
                }
                if (!scheduled) {
                    if (!withContext(Dispatchers.IO) { current.matches(result.source) }) {
                        status = null
                        failed = true
                        break
                    }
                    EditionWorker.schedule(context, current)
                    scheduled = true
                }
                delay(4000)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            status = null
        }
    }

    val current = edition ?: return
    val info = status
    if (tags.size < 2 && info?.available != true && info?.job == null && info?.revision == null) return
    val label = stringResource(R.string.edition_language)
    TextButton(onClick = { open = true }, enabled = enabled) { Text(label) }
    if (!open) return
    val language = target
    fun dismiss() {
        open = false
        adding = false
        target = null
    }
    fun submit(action: suspend () -> Unit) {
        busy = true
        failed = false
        scope.launch {
            try {
                action()
                EditionWorker.schedule(context, current)
                adding = false
                target = null
                refresh++
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } finally {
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
                        val targets = remember(tags) {
                            TranslationLanguages.all().filter { tag -> tags.none { TranslationLanguages.same(it, tag) } }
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
                                    if (activity != null) activity.switchEdition(current, tag)
                                    else { current.choose(tag); dismiss() }
                                }, enabled = !selected && !busy) {
                                    Text((if (selected) "✓ " else "") + TranslationLanguages.name(tag, locale))
                                }
                            }
                        }
                        if (info?.job != null) {
                            Text(stringResource(R.string.whole_book_running) + " · " + info.target.orEmpty() +
                                (info.progress?.let { " $it%" } ?: ""))
                            TextButton(enabled = !busy && info.state != "cancelling", onClick = {
                                submit { current.source!!.cancelEdition(current.server!!, current.id, info.job) }
                            }) { Text(stringResource(R.string.edition_cancel_all)) }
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
