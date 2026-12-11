package com.chmouel.liseur.tts

import com.chmouel.liseur.translate.TranslationError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.readium.navigator.media.tts.TtsEngine
import org.readium.r2.shared.ExperimentalReadiumApi
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalReadiumApi::class)
class SilentTtsEngineTest {
    private val mainExecutor = Executors.newSingleThreadExecutor { Thread(it, "main") }
    private val main = mainExecutor.asCoroutineDispatcher()
    private val uncaught = LinkedBlockingQueue<Throwable>()
    private val scope = CoroutineScope(
        SupervisorJob() + main + CoroutineExceptionHandler { _, error -> uncaught.put(error) },
    )

    private val wpm = MutableStateFlow(300)
    private val autoAdvance = MutableStateFlow(true)
    private val fakeClock = AtomicLong(1_000L)
    private val sleeps = LinkedBlockingQueue<Pair<Long, CompletableDeferred<Unit>>>()
    private val events = LinkedBlockingQueue<String>()
    private val observerEvents = LinkedBlockingQueue<String>()

    @Volatile private var manualSkips = 0
    @Volatile private var allowSpeak = true
    @Volatile private var keyFailure: TranslationError? = null
    @Volatile private var returnNullKey = false

    private fun createEngine(
        prepare: (suspend (SpeechKey, String?) -> String)? = null,
    ): SilentTtsEngine = SilentTtsEngine(
        scope = scope,
        wpm = wpm,
        autoAdvance = autoAdvance,
        publicationLanguage = null,
        initialPreferences = SpeechTtsPreferences(),
        observer = object : SpeechObserver {
            override val skips get() = manualSkips

            override fun onSpeak(requestId: TtsEngine.RequestId, text: String): Boolean {
                observerEvents.put("speak:${requestId.value}:$text")
                return allowSpeak
            }

            override suspend fun keyFor(
                requestId: TtsEngine.RequestId,
                text: String,
                reusingHeldAudio: Boolean,
            ): SpeechKey? {
                keyFailure?.let { throw it }
                if (returnNullKey) return null
                return SpeechKey(text)
            }

            override fun onPlaying(requestId: TtsEngine.RequestId) {
                observerEvents.put("playing:${requestId.value}")
            }

            override fun onWaiting(requestId: TtsEngine.RequestId, waiting: Boolean) {
                observerEvents.put("waiting:${requestId.value}:$waiting")
            }

            override fun onFailure(requestId: TtsEngine.RequestId, error: SpeechTtsEngine.Error) {
                observerEvents.put("failure:${requestId.value}:${error::class.simpleName}")
            }
        },
        prepare = prepare,
        nowMs = fakeClock::get,
        sleep = { ms ->
            val gate = CompletableDeferred<Unit>()
            sleeps.put(ms to gate)
            gate.await()
        },
    ).apply {
        setListener(
            object : TtsEngine.Listener<SpeechTtsEngine.Error> {
                private fun record(kind: String, id: TtsEngine.RequestId) {
                    assertTrue(
                        "Expected main thread, got ${Thread.currentThread().name}",
                        Thread.currentThread().name.startsWith("main"),
                    )
                    events.put("$kind:${id.value}")
                }

                override fun onStart(requestId: TtsEngine.RequestId) = record("start", requestId)
                override fun onRange(requestId: TtsEngine.RequestId, range: IntRange) = Unit
                override fun onDone(requestId: TtsEngine.RequestId) = record("done", requestId)
                override fun onInterrupted(requestId: TtsEngine.RequestId) = record("interrupted", requestId)
                override fun onFlushed(requestId: TtsEngine.RequestId) = record("flushed", requestId)
                override fun onError(requestId: TtsEngine.RequestId, error: SpeechTtsEngine.Error) =
                    record("error:${error::class.simpleName}", requestId)
            },
        )
    }

    @After
    fun tearDown() = runBlocking {
        scope.coroutineContext.job.cancelAndJoin()
        main.close()
        mainExecutor.shutdownNow()
        assertNull("Uncaught exception", uncaught.poll())
    }

    private fun nextEvent(): String = events.poll(2, TimeUnit.SECONDS)
        ?: error("Timed out waiting for listener event")

    private fun nextSleep(): Pair<Long, CompletableDeferred<Unit>> = sleeps.poll(2, TimeUnit.SECONDS)
        ?: error("Timed out waiting for sleep")

    @Test
    fun manualModeHoldsTheSentenceUntilTimedAdvanceIsEnabled() = runBlocking {
        autoAdvance.value = false
        val engine = createEngine()
        val text = "Wait for the reader to move on."

        withContext(main) { engine.speak(TtsEngine.RequestId("manual"), text, null) }

        assertEquals("start:manual", nextEvent())
        assertNull("Manual mode must not start a timer", sleeps.poll(100, TimeUnit.MILLISECONDS))
        assertNull("Manual mode must keep the current sentence", events.poll(100, TimeUnit.MILLISECONDS))

        autoAdvance.value = true
        val (durationMs, gate) = nextSleep()
        assertEquals(FocusReadingSpeed.durationMs(text, 300), durationMs)
        gate.complete(Unit)
        assertEquals("done:manual", nextEvent())
        engine.close()
    }

    @Test
    fun `advances sentence after computed WPM duration without voice synthesis`() = runBlocking {
        val engine = createEngine()
        val text = "One two three four five six."
        val expectedMs = FocusReadingSpeed.durationMs(text, 300)

        withContext(main) { engine.speak(TtsEngine.RequestId("1"), text, null) }

        assertEquals("start:1", nextEvent())
        val (durationMs, gate) = nextSleep()
        assertEquals(expectedMs, durationMs)
        gate.complete(Unit)
        assertEquals("done:1", nextEvent())
        engine.close()
    }

    @Test
    fun `stop interrupts active sentence cleanly and resume restarts it`() = runBlocking {
        val engine = createEngine()
        val text = "Pause and resume this sentence cleanly."

        withContext(main) { engine.speak(TtsEngine.RequestId("1"), text, null) }
        assertEquals("start:1", nextEvent())
        nextSleep()

        withContext(main) { engine.stop() }
        assertEquals("interrupted:1", nextEvent())

        // Resume speaks the same sentence again
        withContext(main) { engine.speak(TtsEngine.RequestId("2"), text, null) }
        assertEquals("start:2", nextEvent())
        val (_, gate) = nextSleep()
        gate.complete(Unit)
        assertEquals("done:2", nextEvent())
        engine.close()
    }

    @Test
    fun `rapid navigation interrupts previous request and completes only latest`() = runBlocking {
        val engine = createEngine()

        withContext(main) {
            engine.speak(TtsEngine.RequestId("1"), "First sentence here.", null)
            engine.speak(TtsEngine.RequestId("2"), "Second sentence here.", null)
            engine.speak(TtsEngine.RequestId("3"), "Third sentence here.", null)
        }

        assertEquals("interrupted:1", nextEvent())
        assertEquals("interrupted:2", nextEvent())
        assertEquals("start:3", nextEvent())
        val (_, gate) = nextSleep()
        gate.complete(Unit)
        assertEquals("done:3", nextEvent())
        engine.close()
    }

    @Test
    fun `a manual step at the deadline gives the replacement sentence its full duration`() = runBlocking {
        val engine = createEngine()
        val next = "Give this whole sentence time to be read."
        withContext(main) { engine.speak(TtsEngine.RequestId("old"), "First sentence.", null) }
        assertEquals("start:old", nextEvent())
        val (oldDuration, oldDeadline) = nextSleep()
        fakeClock.addAndGet(oldDuration)
        withContext(main) {
            manualSkips++
            oldDeadline.complete(Unit)
        }
        // The navigator has received the tap but has yet to replace the old request.
        nextSleep()
        withContext(main) { engine.speak(TtsEngine.RequestId("next"), next, null) }
        assertEquals("interrupted:old", nextEvent())
        assertEquals("start:next", nextEvent())
        val (duration, nextDeadline) = nextSleep()
        assertEquals(FocusReadingSpeed.durationMs(next, 300), duration)
        nextDeadline.complete(Unit)
        assertEquals("done:next", nextEvent())
        engine.close()
    }

    @Test
    fun `changing WPM mid-sentence rescales remaining duration immediately`() = runBlocking {
        val engine = createEngine()
        val text = "One two three four five six seven eight nine ten."
        val initialMs = FocusReadingSpeed.durationMs(text, 300)

        withContext(main) { engine.speak(TtsEngine.RequestId("1"), text, null) }
        assertEquals("start:1", nextEvent())
        val (firstSleepMs, _) = nextSleep()
        assertEquals(initialMs, firstSleepMs)

        // Advance clock halfway through the sentence, then double WPM to 600
        fakeClock.addAndGet(initialMs / 2)
        wpm.value = 600

        val (rescaledMs, gate) = nextSleep()
        val fasterFullMs = FocusReadingSpeed.durationMs(text, 600)
        val expectedRemainingMs = fasterFullMs / 2
        assertTrue(
            "Expected rescaled remaining ($rescaledMs) within ±2ms of $expectedRemainingMs",
            kotlin.math.abs(rescaledMs - expectedRemainingMs) <= 2L,
        )
        assertNull("done:1 must not fire before gate completes", events.poll(100, TimeUnit.MILLISECONDS))
        gate.complete(Unit)
        assertEquals("done:1", nextEvent())
        engine.close()
    }

    @Test
    fun `observer rejecting onSpeak interrupts immediately for chapter end`() = runBlocking {
        allowSpeak = false
        val engine = createEngine()

        withContext(main) { engine.speak(TtsEngine.RequestId("1"), "Next chapter.", null) }
        assertEquals("interrupted:1", nextEvent())
        assertNull(sleeps.poll(100, TimeUnit.MILLISECONDS))
        engine.close()
    }

    @Test
    fun `prepare callback supplies translated text duration and surfaces TranslationError`() = runBlocking {
        val translated = "This is a significantly longer translated sentence with many more words."
        val engine = createEngine(prepare = { _, _ -> translated })

        withContext(main) { engine.speak(TtsEngine.RequestId("1"), "Short.", null) }
        assertEquals("start:1", nextEvent())
        val (durationMs, gate) = nextSleep()
        assertEquals(FocusReadingSpeed.durationMs(translated, 300), durationMs)
        gate.complete(Unit)
        assertEquals("done:1", nextEvent())
        engine.close()

        val failing = createEngine(prepare = { _, _ -> throw TranslationError.Network(java.io.IOException("offline")) })
        withContext(main) { failing.speak(TtsEngine.RequestId("2"), "Short.", null) }
        assertEquals("error:Translation:2", nextEvent())
        failing.close()
    }
}
