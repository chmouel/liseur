package com.chmouel.liseur.ui.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.library.BookCache
import com.chmouel.liseur.data.library.BookCacheItem
import com.chmouel.liseur.domain.displayTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

@Composable
internal fun BookCacheDialog(book: Book, canRemoveCopy: Boolean, onDismiss: () -> Unit, onCleared: () -> Unit) {
    val app = LocalContext.current.container
    val scope = rememberCoroutineScope()
    var cache by remember(book.url) { mutableStateOf<BookCache?>(null) }
    var selected by remember(book.url) { mutableStateOf(emptySet<BookCacheItem>()) }
    var clearing by remember(book.url) { mutableStateOf(false) }
    var failed by remember(book.url) { mutableStateOf(false) }
    LaunchedEffect(book.url, canRemoveCopy) {
        if (clearing) return@LaunchedEffect
        failed = false
        try {
            val inspected = app.bookCaches.inspect(book, canRemoveCopy)
            if (clearing) return@LaunchedEffect
            cache = inspected
            selected = selected.intersect(inspected.items)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (!clearing) failed = true
        }
    }

    val snapshot = cache
    val empty = snapshot?.items?.isEmpty() == true
    val requiresEditions = snapshot != null &&
        BookCacheItem.Download in selected && snapshot.editions != null && BookCacheItem.Editions !in selected
    AlertDialog(
        onDismissRequest = { if (!clearing) onDismiss() },
        title = { Text(stringResource(R.string.book_cache_clear)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(book.displayTitle, style = MaterialTheme.typography.titleSmall)
                when {
                    failed -> Text(
                        stringResource(R.string.book_cache_failed),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    snapshot == null || clearing -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 16.dp))
                    empty -> Text(stringResource(R.string.book_cache_empty), modifier = Modifier.padding(top = 8.dp))
                    else -> {
                        Text(stringResource(R.string.book_cache_detail), modifier = Modifier.padding(vertical = 8.dp))
                        snapshot.items.forEach { item ->
                            val checked = item in selected
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .toggleable(checked, role = Role.Checkbox) { selected = if (it) selected + item else selected - item },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked, onCheckedChange = null)
                                Text(stringResource(item.label()), modifier = Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp))
                            }
                        }
                        if (requiresEditions) {
                            Text(stringResource(R.string.book_cache_requires_editions), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!clearing && (failed || empty)) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
            } else {
                TextButton(
                    enabled = !clearing && snapshot?.canClear(selected) == true,
                    onClick = {
                        if (snapshot == null || clearing) return@TextButton
                        clearing = true
                        val selection = selected
                        val work = app.applicationScope.async { app.bookCaches.clear(book, snapshot, selection) }
                        scope.launch {
                            try {
                                work.await()
                                onCleared()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failed = true
                            } finally {
                                clearing = false
                            }
                        }
                    },
                ) { Text(stringResource(R.string.clear)) }
            }
        },
        dismissButton = {
            if (clearing || (!failed && !empty)) {
                TextButton(onClick = onDismiss, enabled = !clearing) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

private fun BookCacheItem.label() = when (this) {
    BookCacheItem.Recaps -> R.string.book_cache_recaps
    BookCacheItem.Pages -> R.string.book_cache_pages
    BookCacheItem.Audiobooks -> R.string.book_cache_audio
    BookCacheItem.Scans -> R.string.book_cache_scans
    BookCacheItem.Editions -> R.string.book_cache_editions
    BookCacheItem.Download -> R.string.book_cache_download
}
