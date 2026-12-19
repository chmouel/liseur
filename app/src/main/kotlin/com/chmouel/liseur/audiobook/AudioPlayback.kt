package com.chmouel.liseur.audiobook

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.chmouel.liseur.data.remote.Recording
import kotlinx.coroutines.flow.StateFlow

class AudioStart(val recording: Recording, val timeline: Timeline, val time: Long, val play: Boolean = true) {
    val presentation = AudioPresentation(listenOnly = timeline.passages.isEmpty(), collapsed = !play)
}

class AudioPlayback(
    start: AudioStart,
    val position: StateFlow<Long>,
    val passage: StateFlow<AudioPassage?>,
    val word: StateFlow<AudioWord?>,
    val seeks: StateFlow<Long>,
    val seek: (Long) -> Unit,
    val followVisible: (Boolean) -> Unit,
) {
    val recording = start.recording
    private val hasTranscript = start.timeline.passages.isNotEmpty()

    // Belongs to the live recording, including when its reader is recreated.
    var presentation by mutableStateOf(start.presentation)

    // The same snapshot may have opened without its transcript after a failed download.
    fun canReuse(start: AudioStart): Boolean =
        recording.checkpointKey == start.recording.checkpointKey &&
            recording.snapshot == start.recording.snapshot &&
            recording.aligned == start.recording.aligned &&
            recording.offlineBytes == start.recording.offlineBytes &&
            hasTranscript == start.timeline.passages.isNotEmpty()

    fun collapse() {
        presentation = presentation.copy(collapsed = true)
    }

    suspend fun expand(listenOnly: Boolean = presentation.listenOnly, settlePlace: suspend () -> Unit) {
        // Entering Listen only disposes the navigator and its pending scroll capture.
        if (listenOnly) settlePlace()
        presentation = presentation.copy(listenOnly = listenOnly, collapsed = false)
    }

    fun skipSeconds(forward: Boolean) {
        val delta = if (forward) 15_000L else -15_000L
        seek((position.value + delta).coerceIn(0L, recording.tracks.duration))
    }
}

data class AudioPresentation(
    val listenOnly: Boolean = false,
    val collapsed: Boolean = false,
    val wholeBook: Boolean = false,
) {
    val fullScreen get() = listenOnly && !collapsed
    val followsText get() = !listenOnly
}
