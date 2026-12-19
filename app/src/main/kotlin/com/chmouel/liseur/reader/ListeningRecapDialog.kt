package com.chmouel.liseur.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chmouel.liseur.R
import com.chmouel.liseur.companion.CompanionChoice
import com.chmouel.liseur.companion.CompanionError
import com.chmouel.liseur.companion.CompanionFailure
import com.chmouel.liseur.companion.ListeningRecap
import com.chmouel.liseur.companion.StoryController
import com.chmouel.liseur.companion.failureText
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.ui.BusyBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun listeningRecapAction(companion: ReaderCompanion, listening: ReadAloudUi): ((ReadAloudUi) -> Unit)? {
    val chosen = companion.choice.collectAsStateWithLifecycle().value ?: return null
    return key(chosen, listening.audiobook) {
        var prepare by remember { mutableStateOf<(suspend () -> ListeningRecap?)?>(null) }
        prepare?.let { ListeningRecapDialog(companion, chosen, it) { prepare = null } }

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

@Composable
private fun ListeningRecapDialog(
    companion: ReaderCompanion,
    chosen: CompanionChoice,
    prepare: suspend () -> ListeningRecap?,
    dismiss: () -> Unit,
) {
    var chapter by remember { mutableStateOf<ListeningRecap?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var confirmed by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<CompanionFailure?>(null) }
    val summaries = remember { mutableStateListOf<String>() }
    LaunchedEffect(attempt) {
        failure = null
        try {
            val current = chapter
            if (current == null) {
                chapter = prepare()
                if (chapter == null) failure = CompanionFailure.UNREADABLE
            } else if (confirmed) {
                companion.recap(chosen, current, summaries.size) { summaries += it }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = if (chapter == null) CompanionFailure.UNREADABLE else CompanionError.failureOf(e)
        }
    }

    val current = chapter
    val error = failure
    val asking = current != null && current.size > 0 && !confirmed
    val running = current != null && confirmed && summaries.size < current.size && error == null
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.listening_recap)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                summaries.forEach { Text(it) }
                when {
                    error != null -> Text(failureText(error))
                    current == null -> Text(stringResource(R.string.companion_loading_reading))
                    current.size == 0 -> Text(stringResource(R.string.story_where_empty))
                    asking -> Text(stringResource(R.string.listening_recap_send, StoryController.serviceName(chosen)))
                    running -> Text(
                        if (current.size > 1) stringResource(R.string.story_working_part, current.chapter + 1, summaries.size + 1, current.size)
                        else stringResource(R.string.story_working, current.chapter + 1),
                    )
                }
                if (running || (current == null && error == null)) BusyBar()
            }
        },
        confirmButton = {
            if (asking || error != null) {
                TextButton(onClick = { confirmed = current != null; attempt++ }) {
                    Text(stringResource(if (error != null) R.string.companion_retry else R.string.story_summarize))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = dismiss) {
                Text(stringResource(if (asking || running) R.string.cancel else R.string.close))
            }
        },
    )
}
