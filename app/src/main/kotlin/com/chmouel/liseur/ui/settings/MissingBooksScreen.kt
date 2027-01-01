package com.chmouel.liseur.ui.settings

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.data.library.CleanupResult
import com.chmouel.liseur.data.library.MissingBook
import com.chmouel.liseur.data.library.MissingReason
import com.chmouel.liseur.data.library.MissingReport
import com.chmouel.liseur.data.library.MovedBook
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.library.MissingBooksState
import com.chmouel.liseur.ui.windowWidth
import kotlinx.coroutines.flow.Flow

/**
 * Entries whose file is gone, with the moved files that look like the
 * same books, for the reader to confirm.
 *
 * Nothing here happens on its own. A move is offered already ticked,
 * because taking it keeps the reading; a plain removal is not, because
 * a memory card that is out looks exactly like books that are gone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MissingBooksScreen(
    state: MissingBooksState,
    cleanupResults: Flow<CleanupResult>,
    onFind: () -> Unit,
    onCleanUp: (moves: List<MovedBook>, removals: List<MissingBook>) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val find by rememberUpdatedState(onFind)

    LaunchedEffect(Unit) {
        if (state is MissingBooksState.Idle) find()
    }
    LaunchedEffect(cleanupResults) {
        cleanupResults.collect { result ->
            val res = context.resources
            val message = buildString {
                append(res.getQuantityString(R.plurals.missing_books_done, result.applied, result.applied))
                if (result.skipped > 0) {
                    append(" · ")
                    append(res.getQuantityString(R.plurals.missing_books_skipped, result.skipped, result.skipped))
                }
            }
            snackbar.showSnackbar(message)
        }
    }

    val report = (state as? MissingBooksState.Ready)?.report
    var selectedMoves by remember(report) {
        mutableStateOf<Set<String>>(report?.moves.orEmpty().mapTo(HashSet()) { it.missing.book.url })
    }
    var selectedRemovals by remember(report) { mutableStateOf(emptySet<String>()) }
    var confirming by remember { mutableStateOf(false) }

    if (confirming && report != null) {
        val moves = report.moves.filter { it.missing.book.url in selectedMoves }
        val removals = (report.missing + report.conflicts.map { it.missing })
            .filter { it.book.url in selectedRemovals }
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.missing_books_confirm_title)) },
            text = {
                Column {
                    if (moves.isNotEmpty()) {
                        Text(pluralStringResource(R.plurals.missing_books_confirm_moves, moves.size, moves.size))
                    }
                    if (removals.isNotEmpty()) {
                        Text(pluralStringResource(R.plurals.missing_books_confirm_removals, removals.size, removals.size))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onCleanUp(moves, removals)
                }) { Text(stringResource(R.string.missing_books_clean_up)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    val selectedCount = selectedMoves.size + selectedRemovals.size
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.missing_books)) },
                navigationIcon = { PaneBackButton(onBack) },
                actions = {
                    if (state !is MissingBooksState.Working) {
                        TextButton(onClick = onFind) { Text(stringResource(R.string.missing_books_rescan)) }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (report != null && !report.isEmpty) {
                Surface(tonalElevation = 3.dp) {
                    Box(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Button(onClick = { confirming = true }, enabled = selectedCount > 0) {
                            Text(stringResource(R.string.missing_books_clean_up))
                        }
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.widthIn(max = contentWidthCap(windowWidth())).fillMaxWidth(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
            ) {
                item(key = "hint") {
                    Text(
                        text = stringResource(R.string.missing_books_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 16.dp, bottom = 16.dp),
                    )
                }
                when {
                    state is MissingBooksState.Working || report == null -> item(key = "working") {
                        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(
                                stringResource(R.string.missing_books_scanning),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 12.dp),
                            )
                        }
                    }
                    report.isEmpty -> item(key = "none") {
                        Text(
                            stringResource(R.string.missing_books_none),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                    else -> reportItems(
                        report = report,
                        selectedMoves = selectedMoves,
                        selectedRemovals = selectedRemovals,
                        onToggleMove = { url -> selectedMoves = selectedMoves.toggle(url) },
                        onToggleRemoval = { url -> selectedRemovals = selectedRemovals.toggle(url) },
                        onSelectAllMissing = { all ->
                            val urls = report.missing.map { it.book.url }
                            selectedRemovals = if (all) selectedRemovals + urls else selectedRemovals - urls.toSet()
                        },
                    )
                }
            }
        }
    }
}

private fun LazyListScope.reportItems(
    report: MissingReport,
    selectedMoves: Set<String>,
    selectedRemovals: Set<String>,
    onToggleMove: (String) -> Unit,
    onToggleRemoval: (String) -> Unit,
    onSelectAllMissing: (Boolean) -> Unit,
) {
    if (report.moves.isNotEmpty()) {
        item(key = "moved-header") { SectionHeader(stringResource(R.string.missing_books_moved)) }
        items(report.moves, key = { "moved:${it.missing.book.url}" }) { move ->
            SelectableRow(
                title = move.missing.book.title,
                detail = stringResource(R.string.missing_books_moved_to, placeName(move.copy.source, move.copy.url)),
                checked = move.missing.book.url in selectedMoves,
                onToggle = { onToggleMove(move.missing.book.url) },
            )
        }
    }
    if (report.conflicts.isNotEmpty()) {
        item(key = "conflict-header") {
            Column {
                SectionHeader(stringResource(R.string.missing_books_conflicts))
                Text(
                    stringResource(R.string.missing_books_conflicts_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
        }
        items(report.conflicts, key = { "conflict:${it.missing.book.url}" }) { conflict ->
            SelectableRow(
                title = conflict.missing.book.title,
                detail = stringResource(R.string.missing_books_moved_to, placeName(conflict.copy.source, conflict.copy.url)),
                checked = conflict.missing.book.url in selectedRemovals,
                onToggle = { onToggleRemoval(conflict.missing.book.url) },
            )
        }
    }
    if (report.missing.isNotEmpty()) {
        item(key = "missing-header") {
            val allSelected = report.missing.all { it.book.url in selectedRemovals }
            Column {
                SectionHeader(stringResource(R.string.missing_books_missing))
                SelectableRow(
                    title = stringResource(R.string.missing_books_select_all),
                    detail = null,
                    checked = allSelected,
                    onToggle = { onSelectAllMissing(!allSelected) },
                )
            }
        }
        report.missing.groupBy { it.reason }.forEach { (reason, entries) ->
            item(key = "reason:$reason") {
                Text(
                    reasonText(reason),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (reason is MissingReason.FolderUnreachable) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                )
            }
            items(entries, key = { "missing:${it.book.url}" }) { entry ->
                SelectableRow(
                    title = entry.book.title,
                    detail = entry.book.author,
                    checked = entry.book.url in selectedRemovals,
                    onToggle = { onToggleRemoval(entry.book.url) },
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun SelectableRow(title: String, detail: String?, checked: Boolean, onToggle: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(role = Role.Checkbox, onClick = onToggle),
        headlineContent = { Text(title) },
        supportingContent = detail?.let { { Text(it) } },
        leadingContent = { Checkbox(checked = checked, onCheckedChange = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun reasonText(reason: MissingReason): String = when (reason) {
    is MissingReason.FolderUnreachable ->
        stringResource(R.string.missing_books_reason_unreachable, watchedFolderName(reason.folder))
    is MissingReason.NotInFolder ->
        stringResource(R.string.missing_books_reason_not_in_folder, watchedFolderName(reason.folder))
    MissingReason.FileGone -> stringResource(R.string.missing_books_reason_gone)
}

/** The folder a file now sits in, or the file's own name when it belongs to none. */
private fun placeName(folder: String?, fileUrl: String): String =
    folder?.let { watchedFolderName(it) }
        ?: Uri.parse(fileUrl).lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')
        ?: fileUrl

private fun Set<String>.toggle(url: String): Set<String> = if (url in this) this - url else this + url
