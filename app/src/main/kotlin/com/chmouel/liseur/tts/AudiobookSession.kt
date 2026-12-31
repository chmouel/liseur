package com.chmouel.liseur.tts

import com.chmouel.liseur.insights.UsageEvent
import com.chmouel.liseur.insights.listeningUsage
import android.app.Application
import android.content.Intent
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import com.chmouel.liseur.audiobook.AudioPassage
import com.chmouel.liseur.audiobook.AudioPlayback
import com.chmouel.liseur.audiobook.AudioStart
import com.chmouel.liseur.audiobook.AudioWord
import com.chmouel.liseur.container
import com.chmouel.liseur.data.remote.RecordingSource
import com.chmouel.liseur.readaloud.ListeningCheckpoints
import com.chmouel.liseur.readaloud.PlayerSize
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.reader.OpenBookHandle
import com.chmouel.liseur.reader.ResourceAddress
import com.chmouel.liseur.reader.progress.ExactLocatorAnchor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.mediatype.MediaType

internal interface NarrationSession {
    val handle: OpenBookHandle
    val reader: Intent
    val ui: StateFlow<ReadAloudUi>
    val players: Flow<Player?>
    val listeningMoves: ListeningMoves
    fun pause()
    fun resume()
    fun stop()

    /** [stop], for a book being forgotten: the heard place is not saved. */
    fun stopWithoutSaving()
    fun putAway()
    fun skipForward()
    fun skipBackward()
    fun skipChapter(forward: Boolean)
    fun selectChapter(index: Int)
    fun stopAtChapterEnd(enabled: Boolean)
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class AudiobookSession(
    application: Application,
    override val handle: OpenBookHandle,
    override val reader: Intent,
    private val request: AudioStart,
    private val checkpoints: ListeningCheckpoints,
    private val speed: StateFlow<Float>,
    private val onChapterEnded: () -> Unit,
    private val onFailure: () -> Unit,
    private val onEnded: (AudiobookSession) -> Unit,
    onResized: (PlayerSize) -> Unit = {},
) : NarrationSession, Player.Listener {
    private val container = application.container
    private val scope = MainScope()
    override val listeningMoves = ListeningMoves(scope)
    private val recording = request.recording
    private val report = container.usageReporting.beginSession()
    private var highlighted = false
    private val usage = container.usageReporting.listeningUsage(
        UsageEvent.AUDIOBOOK_STARTED, UsageEvent.AUDIOBOOK_SESSION,
        mapOf("source" to when (recording.source) {
            RecordingSource.STREAM -> "streamed"
            RecordingSource.DOWNLOAD -> "downloaded"
            RecordingSource.EMBEDDED -> "embedded"
        }, "sample" to if (handle.isSample) "enabled" else "disabled"),
        SystemClock::elapsedRealtime,
        onStarted = { if (handle.isSample) report(UsageEvent.SAMPLE_PLAYED) },
    )
    private val failureReports = listOf("network", "auth", "service", "other").associateWith {
        container.usageReporting.beginSession(mapOf("outcome" to it))
    }
    private val tracks = recording.tracks
    private val chapters = recording.chapterStarts
    private val position = MutableStateFlow(request.time)
    private val passage = MutableStateFlow<AudioPassage?>(null)
    private val word = MutableStateFlow<AudioWord?>(null)
    private val seeks = MutableStateFlow(0L)
    private var seekPending = false
    private val playback = AudioPlayback(
        request, position, passage, word, seeks, ::seek, ::followVisible, ::update, onResized,
    )
    override val ui = MutableStateFlow(ReadAloudUi(handle.bookId, false, null, preparing = true,
        chapters = chapters.size > 1, audiobook = playback, player = playback.player))
    private val resources = handle.publication.readingOrder.associateBy { ResourceAddress.canonicalPath(it.url().toString()) }
    private val player = ExoPlayer.Builder(application)
        .setWakeMode(if (recording.source == RecordingSource.STREAM) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL)
        .setLoadControl(DefaultLoadControl.Builder()
            .setBufferDurationsMsForStreaming(30_000, 180_000, 1_500, 3_000)
            .build())
        .build()
    override val players = flowOf(player)
    private var ended = false
    private var wasPlaying = false
    private var verifiedTrack: Int? = null
    private val precise get() = verifiedTrack == player.currentMediaItemIndex
    private var generation: Long? = null
    private var following = false
    private var clock: Job? = null
    private var resuming: Job? = null
    private var lastSave = SystemClock.elapsedRealtime()
    private val chapterEnd = AudiobookChapterEnd(chapters, tracks.duration)
    private var lastCheckpoint: Locator? = null

    fun start() {
        val (index, local) = tracks.position(request.time)
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
        player.setHandleAudioBecomingNoisy(true)
        player.setMediaSources(recording.media(), index, local)
        player.addListener(this)
        scope.launch { speed.collect { player.setPlaybackSpeed(it) } }
        scope.launch {
            recording.valid.first { !it }
            finish(save = false)
        }
        player.prepare()
        if (request.play) resume() else update()
    }

    private fun time() = tracks.absolute(player.currentMediaItemIndex, player.currentPosition)

    private fun update() {
        if (ended) return
        val now = time()
        position.value = now
        val cue = request.timeline.at(now)?.takeIf { precise && it.path in resources }
        if (following && player.isPlaying && cue != null && !highlighted) {
            highlighted = true
            report(UsageEvent.AUDIOBOOK_HIGHLIGHTING_USED)
        }
        // The reader follows the sentence and finds the word itself. A new place
        // for every word would restart following before a page turn could land.
        if (passage.value !== cue) {
            passage.value = cue
            val link = resources[cue?.path]
            val locator = if (cue != null && link != null) {
                Locator(
                    href = link.url(), mediaType = link.mediaType ?: MediaType.XHTML,
                    locations = Locator.Locations(progression = cue.progression, fragments = listOfNotNull(cue.fragment)),
                    text = Locator.Text(highlight = cue.locatorQuote()),
                )
            } else null
            ui.value = ui.value.copy(utterance = locator, utteranceText = locator?.text?.highlight)
        }
        word.value = cue?.wordAt(now)
        ui.value = ui.value.copy(
            playing = player.playWhenReady,
            transcript = request.timeline.takeIf { precise && it.passages.isNotEmpty() },
            preparing = resuming?.isActive == true || player.playbackState == Player.STATE_BUFFERING,
        )
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (ended) return
        if (!playWhenReady && wasPlaying &&
            player.playbackState != Player.STATE_ENDED &&
            player.playerError == null &&
            (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)
        ) {
            listeningMoves.paused()
        }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (ended) return
        usage.playing(player.isPlaying)
        if (player.playbackState == Player.STATE_ENDED) {
            if (usage.hasPlayed) report(UsageEvent.AUDIOBOOK_COMPLETED)
            stop()
            return
        }
        if (player.playbackState == Player.STATE_READY && player.duration > 0) {
            val i = player.currentMediaItemIndex
            val expected = (tracks.starts.getOrNull(i + 1) ?: tracks.duration) - tracks.starts[i]
            verifiedTrack = i.takeIf { trackInStep(recording.source == RecordingSource.EMBEDDED, player.duration, expected) }
        }
        if (player.playWhenReady && generation == null) generation = handle.claimForListening()
        if (player.isPlaying && !wasPlaying) container.audioStorage.markListened(handle.bookId)
        if (player.isPlaying) listeningMoves.moved()
        wasPlaying = player.isPlaying
        update()
        // On a cross-track seek the new duration and cue are only reliable
        // after buffering. A paused reader needs the seek signal then too.
        if (seekPending && player.playbackState == Player.STATE_READY) {
            seekPending = false
            if (passage.value != null) seeks.value++
        }
        if (!player.playWhenReady) settle()
        restartClock()
    }

    private fun followVisible(visible: Boolean) {
        if (ended || following == visible) return
        following = visible
        if (visible) update()
        restartClock()
    }

    private fun restartClock() {
        clock?.cancel()
        if (ended || !player.isPlaying) return
        clock = scope.launch {
            while (player.isPlaying) {
                update()
                val now = position.value
                if (chapterEnd.reached(now)) {
                    onChapterEnded()
                    pause()
                    break
                }
                if (SystemClock.elapsedRealtime() - lastSave >= CHECKPOINT_MS) save(false)
                delay(audiobookTickDelay(
                    now, player.playbackParameters.speed, chapterEnd.target,
                    if (following) request.timeline.nextBoundary(now) else null,
                    if (following) 250L else CHECKPOINT_MS - (SystemClock.elapsedRealtime() - lastSave),
                ))
            }
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        if (ended) return
        onFailure()
        usage.playing(false)
        val http = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        val category = when {
            http == 401 || http == 403 -> "auth"
            http != null -> "service"
            error.errorCode in 2000..2999 -> "network"
            else -> "other"
        }
        failureReports.getValue(category)(UsageEvent.AUDIOBOOK_FAILED)
        if (error.errorCode in PlaybackException.ERROR_CODE_IO_UNSPECIFIED..PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE && (http == null || http !in 400..499)) {
            putAway()
        } else {
            stop()
        }
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (ended || reason != Player.DISCONTINUITY_REASON_SEEK) return
        // Lock screen and notification seeks reach the player directly and outrank a paused page move.
        playback.clearPausedTarget()
        listeningMoves.moved()
        clearCapture()
        update()
        chapterEnd.onDiscontinuity(reason, position.value)
        seekPending = true
        save(false)
    }

    private fun seek(ms: Long) {
        if (ended) return
        playback.clearPausedTarget()
        val from = time()
        listeningMoves.moved()
        if (from == ms.coerceIn(0, tracks.duration)) return
        listeningMoves.offer { seekDirect(from) }
        seekDirect(ms)
    }

    private fun seekDirect(ms: Long) {
        if (ended) return
        val (index, local) = tracks.position(ms)
        player.seekTo(index, local)
    }

    private fun skip(forward: Boolean) {
        val now = time()
        val adjacent = if (precise) request.timeline.adjacent(now, forward) else null
        seek(adjacent ?: (now + if (forward) 15000 else -15000))
    }

    override fun skipForward() = skip(true)
    override fun skipBackward() = skip(false)

    override fun selectChapter(index: Int) {
        chapters.getOrNull(index)?.let(::seek)
    }

    override fun skipChapter(forward: Boolean) {
        val now = time()
        if (forward) chapters.firstOrNull { it > now }?.let(::seek)
        else seek(chapters.lastOrNull { it < now - 1500 } ?: 0L)
    }

    override fun stopAtChapterEnd(enabled: Boolean) {
        chapterEnd.setEnabled(enabled, time())
        restartClock()
    }

    override fun resume() {
        if (ended || player.playWhenReady || resuming?.isActive == true) return
        resuming = scope.launch {
            val current = try {
                recording.revalidate()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            resuming = null
            if (!current) {
                failureReports.getValue("other")(UsageEvent.AUDIOBOOK_FAILED)
                onFailure()
                finish(save = false)
                return@launch
            }
            val target = playback.pausedTarget
            if (target != null) {
                playback.clearPausedTarget()
                seekDirect(target)
            } else if (listeningMoves.shouldRewind()) {
                val now = time()
                val start = chapters.lastOrNull { it <= now } ?: 0L
                val target = (now - 5000).coerceAtLeast(start)
                if (target < now) seekDirect(target)
            }
            listeningMoves.moved()
            if (generation == null) generation = handle.claimForListening()
            player.play()
            update()
        }
        update()
    }

    override fun pause() {
        if (ended) return
        resuming?.cancel()
        if (player.isPlaying) listeningMoves.paused()
        player.pause()
        update()
        settle()
    }

    // Checkpoints keep the word being spoken, so the book reopens on it.
    private fun heardPlace(): Locator? {
        val place = ui.value.utterance ?: return null
        val cue = passage.value ?: return place
        val spoken = word.value ?: return place
        val fragment = spoken.fragment ?: return place
        return place.copy(
            locations = place.locations.copy(progression = spoken.progression ?: cue.progression, fragments = listOf(fragment)),
            text = cue.locatorText(spoken),
        )
    }

    private fun save(share: Boolean) {
        lastSave = SystemClock.elapsedRealtime()
        val at = position.value
        val heard = heardPlace()
        val held = generation
        if (held != null && heard != null) {
            if (checkpoints.save(handle, held, heard, System.currentTimeMillis(), share, recording.partial)) lastCheckpoint = heard
        }
        val book = handle.bookId
        container.readingPositions.afterQueuedWrites {
            if (recording.valid.first()) {
                val revision = container.database.readingProgressDao().get(book)?.positionRevision
                container.audioStorage.save(recording, at, revision, heard?.toJSON()?.toString(), book)
            }
        }
    }

    private fun settle() {
        val held = generation ?: return
        if (ui.value.utterance == null) clearCapture()
        save(true)
        handle.handBack(held)
        generation = null
    }

    override fun stop() {
        if (ended) return
        finish(true)
        container.readingPositions.afterQueuedWrites { container.audioStorage.dismiss() }
    }

    override fun stopWithoutSaving() {
        if (ended) return
        finish(false)
        container.readingPositions.afterQueuedWrites { container.audioStorage.dismiss() }
    }

    override fun putAway() = finish(save = true)

    private fun clearCapture() {
        if (lastCheckpoint != null && handle.lastHeard === lastCheckpoint) handle.awaitingPageCapture = false
        lastCheckpoint = null
    }

    private fun finish(save: Boolean) {
        if (ended) return
        update()
        ended = true
        usage.close()
        if (save) settle() else generation?.let(handle::handBack)
        // The TTS capture fallback has no offsets to disambiguate repeated passages.
        clearCapture()
        scope.cancel()
        player.removeListener(this)
        onEnded(this)
        player.release()
        handle.release()
    }
}

// An overlay can name a whole chapter. Keep checkpoints and bookmarks small.
internal fun AudioPassage.locatorQuote(word: AudioWord? = null): String {
    if (fragment == null) return quote
    val target = if (word?.fragment != null) quote.substring(word.start - start, word.end - start) else quote
    return target.trimStart().take(1024).dropLastWhile { it.isHighSurrogate() }
}

// Without the words around it, a word reopens at its first match in the chapter.
internal fun AudioPassage.locatorText(word: AudioWord?): Locator.Text {
    val highlight = locatorQuote(word)
    if (fragment == null || word?.fragment == null) return Locator.Text(highlight = highlight)
    val at = quote.indexOf(highlight, word.start - start)
    return Locator.Text(
        before = quote.substring(0, at).takeLast(ExactLocatorAnchor.MAX_BEFORE)
            .dropWhile { it.isLowSurrogate() }.ifEmpty { null },
        highlight = highlight,
        after = quote.substring(at + highlight.length).take(ExactLocatorAnchor.MAX_AFTER)
            .dropLastWhile { it.isHighSurrogate() }.ifEmpty { null },
    )
}

// An EPUB clip can claim more audio than its file holds. The player stops at the
// file's end and the cues before it stay in step, so only a longer track is suspect.
internal fun trackInStep(embedded: Boolean, durationMs: Long, expectedMs: Long): Boolean =
    durationMs - expectedMs <= 1000 && (embedded || expectedMs - durationMs <= 1000)

private const val CHECKPOINT_MS = 10_000L

// Cue and chapter times are media time. The checkpoint deadline is wall time.
internal fun audiobookTickDelay(
    position: Long,
    speed: Float,
    chapterEnd: Long?,
    cue: Long?,
    maxWait: Long,
): Long {
    val boundary = minOf(chapterEnd ?: Long.MAX_VALUE, cue ?: Long.MAX_VALUE)
    return minOf(maxWait, ((boundary - position) / speed).toLong()).coerceAtLeast(12L)
}

internal class AudiobookChapterEnd(
    private val chapters: List<Long>,
    private val duration: Long,
) {
    var target: Long? = null
        private set

    fun setEnabled(enabled: Boolean, positionMs: Long) {
        target = if (enabled) nextEnd(positionMs) else null
    }

    fun onDiscontinuity(reason: Int, positionMs: Long) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK && target != null) {
            target = nextEnd(positionMs)
        }
    }

    fun reached(positionMs: Long): Boolean {
        val limit = target ?: return false
        if (positionMs < limit) return false
        target = null
        return true
    }

    private fun nextEnd(positionMs: Long): Long =
        chapters.firstOrNull { it > positionMs } ?: duration
}
