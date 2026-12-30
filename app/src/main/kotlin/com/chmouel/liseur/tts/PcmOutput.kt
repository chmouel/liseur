package com.chmouel.liseur.tts

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.math.roundToInt

internal data class SpeechClip(
    val from: Int,
    val end: Int,
    val pause: Int,
) {
    val frames get() = end - from

    // AudioTrack stretches the silence too. Keep breathing room in real time.
    private fun reserve(speed: Float) = if (pause == 0) 0 else (SpeechAudio.SAMPLE_RATE * 0.08f * speed).toInt()

    fun paddedFrames(minimum: Int, speed: Float): Int =
        maxOf(minimum, frames + maxOf((pause * speed).roundToInt(), reserve(speed)))

    fun handoff(paddedFrames: Int, speed: Float): Int = maxOf(frames, paddedFrames - reserve(speed))
}

/** Frame offsets always refer to the unmodified cache entry, including on resume. */
internal fun speechClip(
    pcm: ByteArray,
    fromFrame: Int,
    text: String?,
    boundaryMs: Int = 0,
    frames: Int = pcm.size / 2,
): SpeechClip {
    val from = fromFrame.coerceIn(0, frames)
    if (text == null) return SpeechClip(from, frames, 0)
    // A click in provider padding must not anchor the entire pause. Look for
    // sustained energy in 5 ms windows, then retain quiet consonants around it.
    fun quiet(start: Int, stop: Int): Boolean {
        var count = 0
        for (frame in start until stop) {
            val sample = (pcm[frame * 2 + 1].toInt() shl 8) or (pcm[frame * 2].toInt() and 0xff)
            if (sample !in -64..64 && ++count >= 3) return false
        }
        return true
    }
    val window = SpeechAudio.SAMPLE_RATE / 200
    var first = 0
    while (first < frames && quiet(first, minOf(first + window, frames))) first += window
    if (first >= frames) return SpeechClip(from, frames, 0)
    var end = frames
    while (end > first + window && quiet(maxOf(end - window, 0), end)) end -= window
    val guard = SpeechAudio.SAMPLE_RATE / 50
    val start = maxOf(from, first - guard)
    val stop = (end + guard).coerceIn(start, frames)
    val ending = text.trimEnd { it.isWhitespace() || it in "»›«”’“‘\"')]}」』】）" }
    val last = ending.lastOrNull() ?: ' '
    val pauseMs = when {
        ending.endsWith("…") || ending.endsWith("...") -> 500
        last in "!?！？؟" -> 330
        last in ".。．।॥۔" -> 300
        last in ",;:，；：" -> 130
        else -> 60
    }
    return SpeechClip(start, stop, (maxOf(pauseMs, boundaryMs) * SpeechAudio.SAMPLE_RATE / 1000 - (stop - end)).coerceAtLeast(0))
}

/** Where decoded speech is heard. */
interface PcmOutput {
    /**
     * Plays [pcm] (16-bit mono at [SpeechAudio.SAMPLE_RATE]) from frame
     * [fromFrame]. With [text], replace excess edge silence with a pause.
     * [onStart] runs on the caller's dispatcher once any previous pause has
     * passed. Returns after all speech has played. Cancellable.
     */
    suspend fun play(
        pcm: ByteArray,
        fromFrame: Int = 0,
        text: String? = null,
        onStart: () -> Unit = {},
    )

    /**
     * Silences at once and drops anything queued. Synchronous, idempotent,
     * safe on the main thread. Returns the frame of the clip being played
     * that had been heard, or null when none was playing.
     */
    fun halt(): Int?

    fun release()
}

class PcmOutputException(message: String) : Exception(message)

/**
 * The bytes to give the [AudioTrack] that plays up to [ReadAloudSpeed.MAX].
 *
 * The framework refuses a playback rate whose stretched audio would not fit
 * the track's buffer, and a stretched track spends the same audio in less
 * time, so what it needs is the minimum buffer scaled by the speed. Doubling
 * [AudioTrack.getMinBufferSize] (the earlier sizing) held up to 2×, which is
 * why faster speeds were refused outright. The tenth over leaves room for
 * rounding. [minimumBytes] is the mono 16-bit minimum, so two bytes a frame.
 */
internal fun speechBufferBytes(minimumBytes: Int): Int =
    ceil(minimumBytes / 2.0 * ReadAloudSpeed.MAX * BUFFER_SLACK).toInt() * 2

private const val BUFFER_SLACK = 1.1

/**
 * One [AudioTrack] reused for every sentence.
 *
 * Writes are non-blocking and made under a lock that [halt] also takes, so
 * a halt can never be followed by a stale chunk from the sentence it
 * stopped. Only the end of a punctuation pause can remain queued when
 * the next request takes over. Its speech starts behind those frames.
 *
 * [speed] is read as it plays, so a new speed is heard mid-sentence; the
 * track stretches time and keeps the pitch.
 */
class AudioTrackPcmOutput(
    private val speed: () -> Float = { 1f },
    private val writer: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) : PcmOutput {
    internal var boundary: () -> Int = { 0 }
    internal var stats: NarrationStats? = null
    private var underruns = 0
    private val lock = Any()
    private var track: AudioTrack? = null
    private var turn = 0L
    private var applied = 1f
    private var primingHead: Long? = null

    /** The clip of the current turn: where its frames start on the track's head, and its bounds. Under [lock]. */
    // Retain it through completion: a pause can precede the handoff back to the engine.
    private var clip: Clip? = null

    /** The speed the track plays at, set to [speed] first. Under [lock]. */
    private fun speedLocked(track: AudioTrack): Float {
        val wanted = speed()
        if (wanted != applied) {
            // A speed the device refuses leaves it as it was rather than failing the sentence.
            runCatching { track.playbackParams = track.playbackParams.setSpeed(wanted) }
                .onSuccess { applied = wanted }
        }
        return applied
    }

    private fun trackLocked(): AudioTrack =
        track ?: run {
            val minimum = AudioTrack.getMinBufferSize(
                SpeechAudio.SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minimum <= 0) throw PcmOutputException("No PCM output")
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SpeechAudio.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(speechBufferBytes(minimum))
                .build()
                .also {
                    if (it.state != AudioTrack.STATE_INITIALIZED) {
                        it.release()
                        throw PcmOutputException("PCM output did not initialise")
                    }
                    track = it
                    applied = 1f
                    underruns = 0
                }
        }

    override suspend fun play(pcm: ByteArray, fromFrame: Int, text: String?, onStart: () -> Unit) {
        playPart(pcm, fromFrame, text, onStart, null, false)
    }

    /** Feed only confirmed speech. The final pass applies pacing to the remaining tail. */
    internal suspend fun playPrefix(prefix: DeviceFeed.Prefix, from: Int, onStart: () -> Unit): Int =
        playPart(prefix.pcm, from, "", onStart, prefix.frames, from > 0)

    internal suspend fun finishStream(pcm: ByteArray, from: Int, text: String) {
        playPart(pcm, from, text, {}, null, true)
    }

    private suspend fun playPart(
        pcm: ByteArray,
        fromFrame: Int,
        text: String?,
        onStart: () -> Unit,
        prefixFrames: Int?,
        continuing: Boolean,
    ): Int {
        val caller = coroutineContext.minusKey(Job)
        val token = synchronized(lock) { turn }
        try {
            val boundaryMs = boundary()
            val clip = withContext(writer) {
                val bounds = speechClip(pcm, fromFrame, text, boundaryMs, prefixFrames ?: (pcm.size / 2))
                if (prefixFrames == null) bounds else {
                    val end = bounds.end - SpeechAudio.SAMPLE_RATE / 50
                    if (bounds.pause == 0 || end <= bounds.from) null else SpeechClip(bounds.from, end, 0)
                }
            } ?: return fromFrame
            write(pcm, clip, onStart, caller, token, prefixFrames != null, continuing)
            return clip.end
        } catch (e: Exception) {
            synchronized(lock) { if (turn == token) halt() }
            throw e
        }
    }

    private suspend fun write(
        pcm: ByteArray,
        speech: SpeechClip,
        onStart: () -> Unit,
        caller: kotlin.coroutines.CoroutineContext,
        token: Long,
        partial: Boolean,
        continuing: Boolean,
    ) {
        withContext(writer) {
            val (track, playing) = synchronized(lock) {
                coroutineContext.ensureActive()
                if (turn != token) return@withContext
                val track = trackLocked()
                val rate = speedLocked(track)
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    primingHead = track.playbackHeadPosition.toLong() and 0xffffffffL
                    track.play()
                }
                val head = track.playbackHeadPosition.toLong() and 0xffffffffL
                val base = maxOf(head, clip?.queuedEnd ?: head)
                val queued = (base - head).toInt()
                // A short prefix can be queued without starting the track. Complete
                // the startup buffer on the final write, including after a flush.
                if (head != primingHead) primingHead = null
                val minimum = if (queued == 0 || primingHead != null) {
                    (track.bufferSizeInFrames - queued).coerceAtLeast(0)
                } else {
                    0
                }
                val total = if (partial) speech.frames else speech.paddedFrames(minimum, rate)
                val origin = if (continuing) clip?.origin ?: speech.from else speech.from
                val playing = Clip(turn, base, speech.from, speech.end, base + total, origin)
                clip = playing
                track to playing
            }
            val total = (playing.queuedEnd - playing.base).toInt()
            val silence = ByteArray((total - speech.frames) * 2)
            var started = continuing
            fun announce(head: Long) {
                if (!started && head >= playing.base) {
                    started = true
                    stats?.started()
                    // A child preserves start-before-done ordering without stalling the writer.
                    launch(caller) {
                        if (synchronized(lock) { turn == playing.turn }) onStart()
                    }
                }
            }
            val frameMs = 1000.0 / SpeechAudio.SAMPLE_RATE
            // How long a track that stops moving is given: its whole buffer, at
            // the slowest speed, plus slack.
            val stallNanos =
                ((track.bufferSizeInFrames * frameMs / ReadAloudSpeed.MIN).toLong() + STALL_SLACK_MS) * 1_000_000
            var offset = 0
            var progressAt = System.nanoTime()
            while (offset < total * 2) {
                coroutineContext.ensureActive()
                val written = synchronized(lock) {
                    if (turn != playing.turn) return@withContext
                    speedLocked(track)
                    val speechBytes = speech.frames * 2
                    if (offset < speechBytes) {
                        track.write(pcm, speech.from * 2 + offset, speechBytes - offset, AudioTrack.WRITE_NON_BLOCKING)
                    } else {
                        val at = offset - speechBytes
                        track.write(silence, at, silence.size - at, AudioTrack.WRITE_NON_BLOCKING)
                    }
                }
                if (written < 0) throw PcmOutputException("PCM write failed: $written")
                offset += written
                if (!started) {
                    val head = synchronized(lock) {
                        if (turn != playing.turn) return@withContext
                        track.playbackHeadPosition.toLong() and 0xffffffffL
                    }
                    announce(head)
                }
                if (written > 0) {
                    progressAt = System.nanoTime()
                } else {
                    if (System.nanoTime() - progressAt > stallNanos) throw PcmOutputException("PCM output stalled")
                    delay(WRITE_WAIT_MS)
                }
            }

            val deadline = System.nanoTime() + stallNanos
            while (true) {
                coroutineContext.ensureActive()
                val (head, rate) = synchronized(lock) {
                    if (turn != playing.turn) return@withContext
                    val head = track.playbackHeadPosition.toLong() and 0xffffffffL
                    head to speedLocked(track)
                }
                announce(head)
                if (partial && started) return@withContext
                val target = playing.base + speech.handoff(total, rate)
                if (head >= target) {
                    synchronized(lock) {
                        if (turn == token && stats != null) {
                            val count = track.underrunCount
                            stats?.underruns((count - underruns).coerceAtLeast(0))
                            underruns = count
                            stats?.ending(
                                ((playing.queuedEnd - head) * frameMs / rate).toLong(),
                                ((total - speech.frames) * frameMs / rate).toLong(),
                            )
                        }
                    }
                    return@withContext
                }
                // Not heard to the end: the sentence fails rather than being skipped.
                if (System.nanoTime() > deadline) throw PcmOutputException("PCM output stalled")
                delay(((target - head) * frameMs / rate).toLong().coerceIn(1, POLL_MS))
            }
        }
    }

    override fun halt(): Int? = synchronized(lock) {
        stats?.interrupted()
        val playing = clip?.takeIf { it.turn == turn }
        clip = null
        turn++
        track?.run {
            // Read before the flush, which may move the head.
            val heard = playing?.let { c ->
                val head = playbackHeadPosition.toLong() and 0xffffffffL
                (c.from + head - c.base).coerceIn(c.origin.toLong(), c.frames.toLong()).toInt()
            }
            if (playState == AudioTrack.PLAYSTATE_PLAYING) pause()
            flush()
            heard
        }
    }

    override fun release() {
        synchronized(lock) {
            turn++
            clip = null
            track?.release()
            track = null
        }
    }

    private class Clip(val turn: Long, val base: Long, val from: Int, val frames: Int, val queuedEnd: Long, val origin: Int)

    private companion object {
        const val WRITE_WAIT_MS = 10L
        const val POLL_MS = 20L
        const val STALL_SLACK_MS = 2_000L
    }
}
