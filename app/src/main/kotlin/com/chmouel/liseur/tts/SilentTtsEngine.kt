package com.chmouel.liseur.tts

import android.os.SystemClock
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import com.chmouel.liseur.translate.TranslationError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.yield
import org.readium.navigator.media.tts.TtsEngine
import org.readium.navigator.media.tts.TtsEngineProvider
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Language
import org.readium.r2.shared.util.Try

/**
 * A Readium [TtsEngine] that either waits for a manual sentence skip or
 * advances on a timer derived from [wpm] and sentence length, with no voice
 * synthesis or audio output. Reuses [SpeechTtsSettings],
 * [SpeechTtsPreferences], and [SpeechObserver] so [ReadAloudPlayback] and
 * [ReadAloudSession] work identically in voice and silent modes.
 */
@OptIn(ExperimentalReadiumApi::class)
class SilentTtsEngine(
    private val scope: CoroutineScope,
    private val wpm: StateFlow<Int>,
    private val autoAdvance: StateFlow<Boolean> = MutableStateFlow(true),
    private val publicationLanguage: Language?,
    initialPreferences: SpeechTtsPreferences,
    private val observer: SpeechObserver = SpeechObserver,
    private val prepare: (suspend (SpeechKey, String?) -> String)? = null,
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
    private val sleep: suspend (Long) -> Unit = ::delay,
) : TtsEngine<SpeechTtsSettings, SpeechTtsPreferences, SpeechTtsEngine.Error, SpeechTtsEngine.Voice> {

    override val voices: Set<SpeechTtsEngine.Voice> = setOf(SILENT_VOICE)

    private class Request(val id: TtsEngine.RequestId) {
        var job: Job? = null
        var finished = false
    }

    private var listener: TtsEngine.Listener<SpeechTtsEngine.Error>? = null
    private var current: Request? = null

    private val mutableSettings = MutableStateFlow(settingsFor(initialPreferences))
    override val settings: StateFlow<SpeechTtsSettings> = mutableSettings.asStateFlow()

    override fun submitPreferences(preferences: SpeechTtsPreferences) {
        mutableSettings.value = settingsFor(preferences)
    }

    private fun settingsFor(preferences: SpeechTtsPreferences) = SpeechTtsSettings(
        language = preferences.language ?: publicationLanguage,
        overrideContentLanguage = preferences.language != null,
    )

    override fun setListener(listener: TtsEngine.Listener<SpeechTtsEngine.Error>?) {
        this.listener = listener
    }

    override fun speak(requestId: TtsEngine.RequestId, text: String, language: Language?) {
        current?.let(::interrupt)
        val request = Request(requestId)
        current = request
        var skips = observer.skips
        request.job = scope.launch {
            // Readium maps the new utterance to its public location asynchronously.
            yield()
            if (!observer.onSpeak(requestId, text)) {
                finish(request) { onInterrupted(requestId) }
                return@launch
            }
            val key = try {
                observer.keyFor(requestId, text, reusingHeldAudio = false)
            } catch (e: TranslationError) {
                fail(request, SpeechTtsEngine.Error.Translation(e))
                return@launch
            }
            if (request.finished) return@launch
            if (key == null) {
                fail(request, SpeechTtsEngine.Error.Unplaced())
                return@launch
            }
            val displayText = if (prepare != null) {
                observer.onWaiting(requestId, true)
                try {
                    prepare.invoke(key, observer.previousOf(requestId))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: TranslationError) {
                    fail(request, SpeechTtsEngine.Error.Translation(e))
                    return@launch
                } finally {
                    observer.onWaiting(requestId, false)
                }
            } else {
                text
            }
            if (request.finished) return@launch
            observer.onPlaying(requestId)
            listener?.onStart(requestId)
            while (true) {
                awaitSentenceDuration(displayText)
                autoAdvance.first { it }
                // Readium queues skips. Its old request can still be live when the timer expires.
                if (observer.skips == skips) break
                skips = observer.skips
            }
            finish(request) { onDone(requestId) }
        }
    }

    /**
     * Waits for [text]'s reading duration at the live [wpm]. If [wpm] changes
     * mid-sentence, rescales the remaining fraction immediately.
     */
    private suspend fun awaitSentenceDuration(text: String) {
        var progress = 0.0
        while (progress < 1.0) {
            if (!autoAdvance.value) {
                autoAdvance.first { it }
                continue
            }
            val currentWpm = wpm.value
            val totalMs = FocusReadingSpeed.durationMs(text, currentWpm)
            val remainingMs = ((1.0 - progress) * totalMs).toLong().coerceAtLeast(1L)
            val startedAt = nowMs()
            val completed = coroutineScope {
                val sleeper = async { sleep(remainingMs) }
                val watcher = async { wpm.first { it != currentWpm } }
                val manual = async { autoAdvance.first { !it } }
                try {
                    select<Boolean> {
                        sleeper.onAwait { true }
                        watcher.onAwait { false }
                        manual.onAwait { false }
                    }
                } finally {
                    sleeper.cancel()
                    watcher.cancel()
                    manual.cancel()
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

    override fun stop() {
        current?.let(::interrupt)
    }

    override fun close() {
        listener = null
        current?.job?.cancel()
        current = null
    }

    private fun interrupt(request: Request) {
        request.job?.cancel()
        finish(request) { onInterrupted(request.id) }
    }

    private fun fail(request: Request, error: SpeechTtsEngine.Error) {
        if (request.finished) return
        observer.onFailure(request.id, error)
        finish(request) { onError(request.id, error) }
    }

    private inline fun finish(request: Request, report: TtsEngine.Listener<SpeechTtsEngine.Error>.() -> Unit) {
        if (request.finished) return
        request.finished = true
        if (current === request) current = null
        listener?.report()
    }

    companion object {
        const val SILENT_VOICE_ID = "__silent__"
        val SILENT_VOICE = SpeechTtsEngine.Voice(SILENT_VOICE_ID, Language("und"))
    }
}

@OptIn(ExperimentalReadiumApi::class)
class SilentTtsEngineProvider(
    private val scope: CoroutineScope,
    private val wpm: StateFlow<Int>,
    private val observer: SpeechObserver = SpeechObserver,
    private val prepare: (suspend (SpeechKey, String?) -> String)? = null,
    private val autoAdvance: StateFlow<Boolean> = MutableStateFlow(true),
) : TtsEngineProvider<
    SpeechTtsSettings,
    SpeechTtsPreferences,
    SpeechTtsPreferencesEditor,
    SpeechTtsEngine.Error,
    SpeechTtsEngine.Voice,
    > {

    override suspend fun createEngine(
        publication: Publication,
        initialPreferences: SpeechTtsPreferences,
    ): Try<SilentTtsEngine, org.readium.r2.shared.util.Error> = Try.success(
        SilentTtsEngine(
            scope = scope,
            wpm = wpm,
            autoAdvance = autoAdvance,
            publicationLanguage = publication.metadata.language,
            initialPreferences = initialPreferences,
            observer = observer,
            prepare = prepare,
        ),
    )

    override fun createPreferencesEditor(publication: Publication, initialPreferences: SpeechTtsPreferences) =
        SpeechTtsPreferencesEditor(initialPreferences)

    override fun createEmptyPreferences() = SpeechTtsPreferences()

    override fun getPlaybackParameters(settings: SpeechTtsSettings) = PlaybackParameters.DEFAULT

    override fun updatePlaybackParameters(
        previousPreferences: SpeechTtsPreferences,
        playbackParameters: PlaybackParameters,
    ) = previousPreferences

    @androidx.annotation.OptIn(UnstableApi::class)
    override fun mapEngineError(error: SpeechTtsEngine.Error): PlaybackException = PlaybackException(
        "Silent TTS: ${error::class.simpleName}",
        null,
        PlaybackException.ERROR_CODE_UNSPECIFIED,
    )
}

@OptIn(ExperimentalReadiumApi::class)
internal fun SpeechNavigator.disableSilentAudioFocus() {
    // Readium 3.4 ignores handleAudioFocus. Its signalling usage requests no focus gain.
    val attributes = androidx.media3.common.AudioAttributes.Builder()
        .setUsage(androidx.media3.common.C.USAGE_VOICE_COMMUNICATION_SIGNALLING)
        .build()
    asMedia3Player().setAudioAttributes(attributes, false)
}
