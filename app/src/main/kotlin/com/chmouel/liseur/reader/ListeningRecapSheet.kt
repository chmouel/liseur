package com.chmouel.liseur.reader

import android.content.ClipData
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chmouel.liseur.R
import com.chmouel.liseur.companion.CompanionChoice
import com.chmouel.liseur.companion.CompanionError
import com.chmouel.liseur.companion.CompanionFailure
import com.chmouel.liseur.companion.ListeningRecap
import com.chmouel.liseur.companion.RecapSize
import com.chmouel.liseur.companion.StoryController
import com.chmouel.liseur.companion.failureText
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.reader.annotations.shareText
import com.chmouel.liseur.ui.BusyBar
import com.chmouel.liseur.ui.LiseurModalBottomSheet
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.windowWidth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun listeningRecapAction(companion: ReaderCompanion, listening: ReadAloudUi): ((ReadAloudUi) -> Unit)? {
    val chosen = companion.choice.collectAsStateWithLifecycle().value ?: return null
    return key(chosen, listening.audiobook) {
        var prepare by remember { mutableStateOf<(suspend () -> ListeningRecap?)?>(null) }
        prepare?.let { ListeningRecapSheet(companion, chosen, it) { prepare = null } }

        // Freeze the voice's place on pause. A later seek must not change what the listener agreed to send.
        val open: (ReadAloudUi) -> Unit = { paused ->
            val limit = chosen.limits.recapBatch
            val audio = paused.audiobook
            if (audio != null) {
                val time = audio.position.value
                val starts = audio.recording.chapterStarts
                prepare = {
                    withContext(Dispatchers.Default) {
                        paused.transcript?.let { ListeningRecap.recording(it, starts, time, limit) }
                    }
                }
            } else {
                prepare = { paused.utterance?.let { companion.spokenChapter(it, limit) } }
            }
        }
        open
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListeningRecapSheet(
    companion: ReaderCompanion,
    chosen: CompanionChoice,
    prepare: suspend () -> ListeningRecap?,
    dismiss: () -> Unit,
) {
    var chapter by remember { mutableStateOf<ListeningRecap?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    // Chosen with the button that agrees to send: null until then.
    var size by remember { mutableStateOf<RecapSize?>(null) }
    var failure by remember { mutableStateOf<CompanionFailure?>(null) }
    val summaries = remember { mutableStateListOf<String>() }
    LaunchedEffect(attempt) {
        failure = null
        try {
            val current = chapter
            val chosenSize = size
            if (current == null) {
                chapter = prepare()
                if (chapter == null) failure = CompanionFailure.UNREADABLE
            } else if (chosenSize != null) {
                companion.recap(chosen, current, summaries.size, chosenSize) { summaries += it }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = if (chapter == null) CompanionFailure.UNREADABLE else CompanionError.failureOf(e)
        }
    }

    val current = chapter
    val error = failure
    val recap = summaries.joinToString("\n\n")
    val asking = current != null && current.size > 0 && size == null
    val running = current != null && size != null && summaries.size < current.size && error == null
    val colors = MaterialTheme.colorScheme
    LiseurModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        Column(
            Modifier.align(Alignment.CenterHorizontally)
                .widthIn(max = contentWidthCap(windowWidth()))
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(28.dp), tint = colors.primary)
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.listening_recap),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (current != null) {
                        Text(
                            stringResource(R.string.companion_source_chapter, current.chapter + 1),
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = dismiss) {
                    Icon(Icons.Filled.Close, stringResource(if (asking || running) R.string.cancel else R.string.close))
                }
            }
            if (recap.isNotBlank()) {
                Column {
                    SelectionContainer {
                        Text(
                            recap,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    if (current != null && !running) {
                        RecapActions(
                            recap,
                            stringResource(R.string.listening_recap) + " · " +
                                stringResource(R.string.companion_source_chapter, current.chapter + 1),
                        )
                    }
                }
            }
            val status = when {
                error != null -> failureText(error)
                current == null -> stringResource(R.string.companion_loading_reading)
                current.size == 0 -> stringResource(R.string.story_where_empty)
                asking -> stringResource(R.string.listening_recap_send, StoryController.serviceName(chosen))
                running && current.size > 1 ->
                    stringResource(R.string.story_working_part, current.chapter + 1, summaries.size + 1, current.size)
                running -> stringResource(R.string.story_working, current.chapter + 1)
                else -> null
            }
            if (status != null) {
                Text(
                    status,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (error != null) colors.error else colors.onSurface,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (running || (current == null && error == null)) BusyBar()
            if (asking || error != null) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (error != null) {
                        Button(onClick = { attempt++ }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.companion_retry))
                        }
                    } else {
                        Row(
                            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RecapSize.entries.forEach { option ->
                                Button(
                                    onClick = {
                                        size = option
                                        attempt++
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                ) {
                                    Text(stringResource(option.label), textAlign = TextAlign.Center)
                                }
                            }
                        }
                    }
                    if (asking) {
                        TextButton(onClick = dismiss, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.cancel))
                        }
                    }
                }
            }
        }
    }
}

/** Quiet copy and share for a finished recap; [title] labels the clip and the shared subject. */
@Composable
private fun RecapActions(text: String, title: String) {
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val copied = stringResource(R.string.selection_copied)
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        IconButton(
            onClick = {
                scope.launch {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(title, text)))
                    // Android 13 confirms a copy itself.
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                    }
                }
            },
        ) {
            Icon(Icons.Outlined.ContentCopy, stringResource(R.string.selection_copy), Modifier.size(20.dp), tint = tint)
        }
        IconButton(onClick = { context.shareText(text, title) }) {
            Icon(Icons.Outlined.Share, stringResource(R.string.annotation_share), Modifier.size(20.dp), tint = tint)
        }
    }
}

private val RecapSize.label: Int
    get() = when (this) {
        RecapSize.LONG -> R.string.listening_recap_long
        RecapSize.NORMAL -> R.string.listening_recap_normal
        RecapSize.SHORT -> R.string.listening_recap_short
    }
