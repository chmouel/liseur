package com.chmouel.liseur.audiobook

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.chmouel.liseur.data.remote.Recording
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow

class AudioStart(val recording: Recording, timeline: Timeline, val time: Long, val play: Boolean = true) {
    var timeline = timeline
        internal set
    val presentation = AudioPresentation(listenOnly = timeline.passages.isEmpty(), collapsed = !play)
}

class AudioPlayback(
    private val start: AudioStart,
    val position: StateFlow<Long>,
    val passage: StateFlow<AudioPassage?>,
    val word: StateFlow<AudioWord?>,
    val seeks: StateFlow<Long>,
    val seek: (Long) -> Unit,
    val followVisible: (Boolean) -> Unit,
    private val onTimelineChanged: () -> Unit = {},
) {
    var recording = start.recording
        private set

    suspend fun refreshTranscript(recordings: List<Recording>) {
        if (recording.offlineBytes == null) return
        val updated = recordings.firstOrNull {
            it.offlineBytes != null && it.aligned && it.downloadKey == recording.downloadKey &&
                it.mapSnapshot != recording.mapSnapshot
        } ?: return
        val timeline = try {
            updated.load()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The download may have been removed during playback.
            return
        }
        if (timeline.passages.isEmpty()) return
        start.timeline = timeline
        recording = updated
        onTimelineChanged()
    }

    // Belongs to the live recording, including when its reader is recreated.
    var presentation by mutableStateOf(start.presentation)

    // The same snapshot may have opened without its transcript after a failed download.
    fun canReuse(start: AudioStart): Boolean =
        recording.checkpointKey == start.recording.checkpointKey &&
            recording.snapshot == start.recording.snapshot &&
            recording.aligned == start.recording.aligned &&
            recording.offlineBytes == start.recording.offlineBytes &&
            recording.mapSnapshot == start.recording.mapSnapshot &&
            this.start.timeline.passages.isNotEmpty() == start.timeline.passages.isNotEmpty()

    fun collapse() {
        presentation = presentation.copy(collapsed = true)
    }

    suspend fun expand(listenOnly: Boolean = presentation.listenOnly, settlePlace: suspend () -> Unit) {
        // Entering Listen only disposes the navigator and its pending scroll capture.
        if (listenOnly) settlePlace()
        presentation = presentation.copy(listenOnly = listenOnly, collapsed = false)
    }

    fun skipSeconds(forward: Boolean, seconds: Int = DEFAULT_SKIP_SECONDS) {
        require(seconds > 0)
        val delta = seconds * if (forward) 1_000L else -1_000L
        seek((position.value + delta).coerceIn(0L, recording.tracks.duration))
    }

    companion object {
        const val DEFAULT_SKIP_SECONDS = 15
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
