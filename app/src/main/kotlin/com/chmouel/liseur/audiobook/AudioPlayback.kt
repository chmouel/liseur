package com.chmouel.liseur.audiobook

import com.chmouel.liseur.data.remote.Recording
import com.chmouel.liseur.readaloud.ListeningPlayerState
import com.chmouel.liseur.readaloud.PlayerSize
import com.chmouel.liseur.readaloud.opening
import com.chmouel.liseur.reader.ResourceAddress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow

class AudioStart(
    val recording: Recording,
    timeline: Timeline,
    val time: Long,
    val play: Boolean = true,
    size: PlayerSize = PlayerSize.Default,
) {
    var timeline = timeline
        internal set
    val presentation = size.opening(listenOnly = timeline.passages.isEmpty())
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
    private val onResized: (PlayerSize) -> Unit = {},
) {
    var recording = start.recording
        private set

    internal var pausedMoveRevision = 0L
        private set

    internal var pausedTarget: Long? = null
        private set

    internal fun movedWhilePaused(href: String, first: Int, last: Int) {
        if (start.timeline.embedded) {
            // A page still showing the paused word, or its sentence between words, resumes where it stopped.
            val cue = passage.value?.takeIf { it.path == ResourceAddress.canonicalPath(href) }
            val spoken = word.value
            val shown = cue != null && (spoken?.start ?: cue.start) <= last && (spoken?.end ?: cue.end) > first
            pausedTarget = if (shown) null else start.timeline.target(href, first, last, position.value)?.time
        }
    }

    internal fun followSyncedPage(
        href: String,
        first: Int,
        last: Int,
        rawFirst: Int = first,
        rawLast: Int = last,
    ): Boolean {
        val timeline = start.timeline
        if (timeline.passages.isEmpty()) return false
        val textlessStart = rawFirst == -1 && rawLast == -1
        val startOffset = if (timeline.embedded) rawFirst else first
        val endOffset = if (timeline.embedded) rawLast else last
        if (!textlessStart && (startOffset < 0 || endOffset < startOffset)) return false

        clearPausedTarget()
        val cue = passage.value?.takeIf { it.path == ResourceAddress.canonicalPath(href) }
        val spoken = word.value
        if (cue != null && !textlessStart &&
            (spoken?.start ?: cue.start) <= endOffset && (spoken?.end ?: cue.end) > startOffset
        ) return false

        seek(timeline.syncedTime(href, startOffset, endOffset, textlessStart) ?: return false)
        return true
    }

    internal fun clearPausedTarget() {
        // A viewport lookup started before an exact seek or return must not undo it.
        pausedMoveRevision++
        pausedTarget = null
    }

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

    // Belongs to the live recording, including when its reader is recreated
    // Without a transcript it can only be full page, which says nothing about the size the listener wants.
    val player = ListeningPlayerState(
        initial = start.presentation,
        forceListenOnly = { start.timeline.passages.isEmpty() },
    ) { if (start.timeline.passages.isNotEmpty()) onResized(it) }

    // The same snapshot may have opened without its transcript after a failed download.
    fun canReuse(start: AudioStart): Boolean =
        recording.checkpointKey == start.recording.checkpointKey &&
            recording.snapshot == start.recording.snapshot &&
            recording.aligned == start.recording.aligned &&
            recording.offlineBytes == start.recording.offlineBytes &&
            recording.mapSnapshot == start.recording.mapSnapshot &&
            this.start.timeline.passages.isNotEmpty() == start.timeline.passages.isNotEmpty()

    fun skipSeconds(forward: Boolean, seconds: Int = DEFAULT_SKIP_SECONDS) {
        require(seconds > 0)
        val delta = seconds * if (forward) 1_000L else -1_000L
        seek((position.value + delta).coerceIn(0L, recording.tracks.duration))
    }

    companion object {
        const val DEFAULT_SKIP_SECONDS = 15
    }
}


// A textless opening may use the first cue anywhere in this chapter, never a later chapter.
internal fun Timeline.syncedTime(href: String, first: Int, last: Int, textlessStart: Boolean): Long? {
    val target = if (textlessStart) target(href, 0, Int.MAX_VALUE) else target(href, first, last)
    return target?.takeUnless { it.nextOnly }?.time
}
