package com.chmouel.liseur.reader.focus

import android.os.SystemClock
import com.chmouel.liseur.data.settings.AppSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication

data class FocusReadingState(
    val sentence: String,
    val locator: Locator,
    val autoAdvance: Boolean,
    val playing: Boolean,
    val wpm: Int,
    val atEnd: Boolean = false,
)

/**
 * Standalone controller for Focus Reading mode.
 *
 * Manages sentence stepping via [FocusReadingCursor] and runs a lightweight
 * coroutine timer loop for auto-advance using [FocusReadingSpeed.durationMs]
 * with live WPM rescaling. Auto-advance always starts paused on [start] and
 * when switching from Manual to Auto ([setAutoAdvance]).
 */
class FocusReadingController(
    private val scope: CoroutineScope,
    private val appSettings: AppSettingsRepository? = null,
    initialWpm: Int = FocusReadingSpeed.DEFAULT_WPM,
    initialAutoAdvance: Boolean = false,
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
    private val sleep: suspend (Long) -> Unit = ::delay,
) {
    private val mutableWpm = MutableStateFlow(FocusReadingSpeed.of(initialWpm))
    val wpm: StateFlow<Int> = mutableWpm.asStateFlow()

    private val mutableAutoAdvance = MutableStateFlow(initialAutoAdvance)
    val autoAdvance: StateFlow<Boolean> = mutableAutoAdvance.asStateFlow()

    private val mutableState = MutableStateFlow<FocusReadingState?>(null)
    val state: StateFlow<FocusReadingState?> = mutableState.asStateFlow()

    private var cursor: FocusReadingCursor? = null
    private var timerJob: Job? = null
    private var stepJob: Job? = null
    private var sessionGeneration = 0L
    private var playRequested = false
    private var pendingWpmWrites = 0
    private var pendingAutoWrites = 0

    init {
        if (appSettings != null) {
            scope.launch {
                appSettings.settings
                    .map { FocusReadingSpeed.of(it.focusReadingWpm) }
                    .distinctUntilChanged()
                    .collect { persistedWpm ->
                        if (pendingWpmWrites == 0 && mutableWpm.value != persistedWpm) {
                            mutableWpm.value = persistedWpm
                        }
                    }
            }
            scope.launch {
                appSettings.settings
                    .map { it.focusReadingAutoAdvance }
                    .distinctUntilChanged()
                    .collect { persistedAuto ->
                        if (pendingAutoWrites == 0 && mutableAutoAdvance.value != persistedAuto) {
                            mutableAutoAdvance.value = persistedAuto
                        }
                    }
            }
        }
        scope.launch {
            mutableWpm.collect { currentWpm ->
                mutableState.value?.let { current ->
                    if (current.wpm != currentWpm) {
                        mutableState.value = current.copy(wpm = currentWpm)
                    }
                }
            }
        }
        scope.launch {
            mutableAutoAdvance.collect { currentAuto ->
                val current = mutableState.value ?: return@collect
                if (current.autoAdvance != currentAuto) {
                    playRequested = false
                    timerJob?.cancel()
                    timerJob = null
                    mutableState.value = current.copy(
                        autoAdvance = currentAuto,
                        playing = false,
                    )
                }
            }
        }
    }

    suspend fun start(publication: Publication, startLocator: Locator): Boolean {
        val generation = ++sessionGeneration
        playRequested = false
        timerJob?.cancel()
        timerJob = null
        stepJob?.cancel()
        stepJob = null

        val opened = FocusReadingCursor.open(publication, startLocator)
        if (generation != sessionGeneration) return false
        val first = opened?.current() ?: run {
            cursor = null
            mutableState.value = null
            return false
        }
        cursor = opened
        mutableState.value = FocusReadingState(
            sentence = first.text,
            locator = first.locator,
            autoAdvance = autoAdvance.value,
            playing = false,
            wpm = wpm.value,
            atEnd = false,
        )
        return true
    }

    fun startWithCursor(opened: FocusReadingCursor): Boolean {
        ++sessionGeneration
        playRequested = false
        timerJob?.cancel()
        timerJob = null
        stepJob?.cancel()
        stepJob = null

        val first = opened.current() ?: run {
            cursor = null
            mutableState.value = null
            return false
        }
        cursor = opened
        mutableState.value = FocusReadingState(
            sentence = first.text,
            locator = first.locator,
            autoAdvance = autoAdvance.value,
            playing = false,
            wpm = wpm.value,
            atEnd = false,
        )
        return true
    }

    fun stop(): Locator? {
        ++sessionGeneration
        playRequested = false
        timerJob?.cancel()
        timerJob = null
        stepJob?.cancel()
        stepJob = null
        val exitLocator = mutableState.value?.locator
        cursor = null
        mutableState.value = null
        return exitLocator
    }

    fun play() {
        val current = mutableState.value ?: return
        if (!current.autoAdvance) return
        if (current.playing && timerJob?.isActive == true) return
        if (current.atEnd) return
        playRequested = true
        mutableState.value = current.copy(playing = true)
        if (stepJob?.isActive != true) {
            restartTimerLoop()
        }
    }

    fun pause() {
        playRequested = false
        timerJob?.cancel()
        timerJob = null
        val current = mutableState.value ?: return
        if (current.playing) {
            mutableState.value = current.copy(playing = false)
        }
    }

    fun pauseForBackground() = pause()

    fun setAutoAdvance(enabled: Boolean) {
        playRequested = false
        timerJob?.cancel()
        timerJob = null
        mutableAutoAdvance.value = enabled
        mutableState.value?.let { current ->
            mutableState.value = current.copy(
                autoAdvance = enabled,
                playing = false,
            )
        }
        if (appSettings != null) {
            pendingAutoWrites++
            scope.launch {
                try {
                    appSettings.setFocusReadingAutoAdvance(enabled)
                } finally {
                    pendingAutoWrites--
                }
            }
        }
    }

    fun setWpm(targetWpm: Int) {
        val snapped = FocusReadingSpeed.of(targetWpm)
        mutableWpm.value = snapped
        mutableState.value?.let { current ->
            if (current.wpm != snapped) {
                mutableState.value = current.copy(wpm = snapped)
            }
        }
        if (appSettings != null) {
            pendingWpmWrites++
            scope.launch {
                try {
                    appSettings.setFocusReadingWpm(snapped)
                } finally {
                    pendingWpmWrites--
                }
            }
        }
    }

    fun stepWpm(delta: Int) {
        val currentWpm = mutableState.value?.wpm ?: wpm.value
        setWpm(FocusReadingSpeed.step(currentWpm, delta))
    }

    fun next() {
        step(forward = true)
    }

    fun previous() {
        step(forward = false)
    }

    fun step(forward: Boolean) {
        val activeCursor = cursor ?: return
        mutableState.value ?: return
        val generation = sessionGeneration
        timerJob?.cancel()
        timerJob = null
        stepJob?.cancel()
        stepJob = scope.launch {
            val moved = if (forward) activeCursor.next() else activeCursor.previous()
            if (generation != sessionGeneration || cursor !== activeCursor) return@launch
            val latest = mutableState.value ?: return@launch
            val keepPlaying = playRequested && latest.autoAdvance
            if (moved != null) {
                mutableState.value = latest.copy(
                    sentence = moved.text,
                    locator = moved.locator,
                    playing = keepPlaying,
                    atEnd = false,
                )
                if (keepPlaying) {
                    restartTimerLoop()
                }
            } else if (forward) {
                playRequested = false
                mutableState.value = latest.copy(
                    playing = false,
                    atEnd = true,
                )
            } else {
                if (latest.playing != keepPlaying) {
                    mutableState.value = latest.copy(playing = keepPlaying)
                }
                if (keepPlaying) {
                    restartTimerLoop()
                }
            }
        }
    }

    private fun restartTimerLoop() {
        timerJob?.cancel()
        val generation = sessionGeneration
        val activeCursor = cursor ?: return
        timerJob = scope.launch {
            while (true) {
                val current = mutableState.value ?: return@launch
                if (!playRequested || !current.playing || !current.autoAdvance || generation != sessionGeneration) return@launch
                awaitSentenceDuration(current.sentence)
                val afterWait = mutableState.value ?: return@launch
                if (!playRequested || !afterWait.playing || !afterWait.autoAdvance || generation != sessionGeneration) return@launch
                val nextSentence = activeCursor.next()
                if (generation != sessionGeneration || cursor !== activeCursor) return@launch
                val latest = mutableState.value ?: return@launch
                if (nextSentence == null) {
                    playRequested = false
                    mutableState.value = latest.copy(
                        playing = false,
                        atEnd = true,
                    )
                    return@launch
                }
                val keepPlaying = playRequested && latest.autoAdvance
                mutableState.value = latest.copy(
                    sentence = nextSentence.text,
                    locator = nextSentence.locator,
                    playing = keepPlaying,
                    atEnd = false,
                )
                if (!keepPlaying) return@launch
            }
        }
    }

    private suspend fun awaitSentenceDuration(text: String) {
        var progress = 0.0
        while (progress < 1.0) {
            val currentWpm = mutableWpm.value
            val totalMs = FocusReadingSpeed.durationMs(text, currentWpm)
            val remainingMs = ((1.0 - progress) * totalMs).toLong().coerceAtLeast(1L)
            val startedAt = nowMs()
            val completed = coroutineScope {
                val sleeper = async { sleep(remainingMs) }
                val watcher = async { mutableWpm.first { it != currentWpm } }
                try {
                    select<Boolean> {
                        sleeper.onAwait { true }
                        watcher.onAwait { false }
                    }
                } finally {
                    sleeper.cancel()
                    watcher.cancel()
                }
            }
            if (completed) {
                progress = 1.0
            } else {
                val elapsed = (nowMs() - startedAt).coerceAtLeast(0L)
                progress = (progress + elapsed.toDouble() / totalMs).coerceIn(0.0, 1.0)
            }
        }
    }
}
