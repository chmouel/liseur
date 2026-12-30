package com.chmouel.liseur.tts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UtterancePrefetcherTest {
    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() = scopes.forEach { it.cancel() }

    private class FakeSynth {
        val calls = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        val replies = mutableMapOf<String, CompletableDeferred<SpeechAudio>>()
        var active = 0
        var maxActive = 0

        fun reply(text: String) = replies.getOrPut(text) { CompletableDeferred() }

        suspend fun synthesize(text: String): SpeechAudio {
            calls += text
            active++
            maxActive = maxOf(maxActive, active)
            try {
                return reply(text).await()
            } catch (e: CancellationException) {
                cancelled += text
                throw e
            } finally {
                active--
            }
        }
    }

    private fun audio() = SpeechAudio(ByteArray(4))

    private fun cursor(vararg items: Pair<String, String?>) = object : UtteranceCursor {
        val rest = ArrayDeque(items.map { UtteranceText(it.first, it.second) })
        override suspend fun next() = rest.removeFirstOrNull()
    }

    private fun cursor(vararg texts: String) = cursor(*texts.map { it to null }.toTypedArray())

    private fun TestScope.setUp(
        synth: FakeSynth,
        cursors: Map<String, () -> UtteranceCursor>,
    ): Pair<SpeechCache, UtterancePrefetcher<String>> {
        // Not backgroundScope: advanceUntilIdle() does not wait for it.
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        scopes += scope
        val cache = SpeechCache(scope, synth::synthesize)
        return cache to UtterancePrefetcher(scope, cache, { cursors.getValue(it)() })
    }

    @Test
    fun aCursorFailureWhileSeekingDoesNotEscapeAndTheNextJumpCanPrefetch() = runTest {
        val errors = mutableListOf<Throwable>()
        val scope = CoroutineScope(
            StandardTestDispatcher(testScheduler) + SupervisorJob() +
                CoroutineExceptionHandler { _, error -> errors += error },
        )
        scopes += scope
        val cache = SpeechCache(scope, { audio() })
        val prefetcher = UtterancePrefetcher<String>(scope, cache, { place ->
            if (place == "broken") UtteranceCursor { throw IllegalStateException("Unreadable content") }
            else cursor("A", "B")
        })

        prefetcher.onUtterance("A", null, "broken")
        advanceUntilIdle()
        assertTrue(errors.isEmpty())
        prefetcher.onUtterance("A", null, "working")
        advanceUntilIdle()
        assertEquals(4L, cache.cachedBytes)
    }

    @Test
    fun aClaimedOldVoiceFailureDoesNotHaltTheNewVoice() = runTest {
        val synth = FakeSynth()
        val (cache, _) = setUp(synth, emptyMap())
        val claimed = cache.claim("old")
        advanceUntilIdle()
        cache.swap { _: String -> audio() }
        synth.reply("old").completeExceptionally(SpeechError.InvalidVoice())
        advanceUntilIdle()

        assertTrue(claimed.isCancelled)
        assertFalse(cache.halted)
        cache.prefetch("new")
        advanceUntilIdle()
        assertEquals(4L, cache.cachedBytes)
    }

    @Test
    fun aTranslationServiceFailureWhileResolvingAPrefetchKeyDoesNotEscape() = runTest {
        val errors = mutableListOf<Throwable>()
        val scope = CoroutineScope(
            StandardTestDispatcher(testScheduler) + SupervisorJob() +
                CoroutineExceptionHandler { _, error -> errors += error },
        )
        scopes += scope
        val cache = SpeechCache(scope, { audio() })
        var available = false
        val prefetcher = UtterancePrefetcher<String>(scope, cache, { cursor("A", "B") }, keyOf = {
            if (!available) throw com.chmouel.liseur.translate.TranslationError.NotSetUp()
            SpeechKey(it.text)
        })

        prefetcher.onUtterance("A", null, "p")
        advanceUntilIdle()
        assertTrue(errors.isEmpty())
        assertEquals(0, cache.requestsMade)
        available = true
        prefetcher.onUtterance("A", null, "q")
        advanceUntilIdle()
        assertEquals(4L, cache.cachedBytes)
    }

    @Test
    fun readsAheadTwoAtATimeAndSlidesOn() = runTest {
        val synth = FakeSynth()
        val (cache, prefetcher) = setUp(synth, mapOf("p1" to { cursor("A", "B", "C", "D", "E", "F") }))

        prefetcher.onUtterance("A", null, "p1")
        advanceUntilIdle()
        assertEquals(listOf("B", "C"), synth.calls)

        synth.reply("B").complete(audio())
        advanceUntilIdle()
        assertEquals(listOf("B", "C", "D"), synth.calls)

        prefetcher.onUtterance("B", null, "p1")
        assertEquals(audio().pcm.size, cache.claim("B").await().pcm.size)
        synth.reply("C").complete(audio())
        advanceUntilIdle()
        assertEquals(listOf("B", "C", "D", "E"), synth.calls)
        assertEquals(1, prefetcher.restarts)
        assertEquals(2, synth.maxActive)
    }

    @Test
    fun foregroundPreparationAndRetryKeepPriorityOnSerialEngines() = runTest {
        val calls = mutableListOf<String>()
        val cache = SpeechCache(backgroundScope, { text: String ->
            calls += text
            if (calls.size == 1) throw SpeechError.Service(503)
            audio()
        }, maxConcurrent = 1, nowMillis = { testScheduler.currentTime }, prepare = { key, _ ->
            if (key.text == "A") delay(100)
            listOf(key.text)
        })
        val ahead = UtterancePrefetcher<String>(backgroundScope, cache, { cursor("A", "B") })
        val first = cache.claim("A")
        ahead.onUtterance("A", null, "p")
        first.await()
        runCurrent()
        assertEquals(listOf("A", "A", "B"), calls)
    }

    @Test
    fun foregroundQuotaErrorStopsWaitingSpeculation() = runTest {
        val calls = mutableListOf<String>()
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        scopes += scope
        val cache = SpeechCache(scope, { text: String ->
            calls += text
            delay(50)
            if (text == "A") throw SpeechError.RateLimited(429)
            audio()
        }, maxConcurrent = 1)
        val ahead = UtterancePrefetcher<String>(backgroundScope, cache, { cursor("A", "B") })
        val first = cache.claim("A")
        ahead.onUtterance("A", null, "p")
        assertTrue(runCatching { first.await() }.exceptionOrNull() is SpeechError.RateLimited)
        runCurrent()
        assertEquals(listOf("A"), calls)
    }

    @Test
    fun skipDropsUnheardAudioAndHistorySurvivesNavigationOnly() = runTest {
        val calls = mutableListOf<String>()
        val cache = SpeechCache(backgroundScope, { text: String ->
            calls += text
            delay(10)
            SpeechAudio(ByteArray(if (text == "B") 15 * 48000 else 48000))
        }, nowMillis = { testScheduler.currentTime })
        val ahead = UtterancePrefetcher<String>(backgroundScope, cache, { cursor("A", "B", "C", "D") })
        ahead.onUtterance("A", null, "p")
        delay(50)
        val c = cache.claim("C").await()
        ahead.onUtterance("C", null, "p")
        delay(50)
        assertEquals(listOf("B", "C", "D"), calls)
        cache.remember(SpeechKey("C"), c)
        ahead.suspend()
        assertTrue(cache.claim("C").await() === c)
        cache.swap { audio() }
        assertFalse(cache.claim("C").await() === c)
    }

    @Test
    fun timerAndChapterLimitSpeculationWithoutConsumingTheNextPassage() = runTest {
        val calls = mutableListOf<String>()
        val cache = SpeechCache(backgroundScope, { text: String ->
            calls += text
            SpeechAudio(ByteArray(48000))
        }, maxConcurrent = 1, nowMillis = { testScheduler.currentTime })
        val ahead = UtterancePrefetcher<String>(backgroundScope, cache, { cursor("A", "B", "C", "D") })
        ahead.timeLeft = { 900 }
        ahead.allowed = { it.text != "D" }
        ahead.onUtterance("A", null, "p")
        runCurrent()
        assertEquals(listOf("B"), calls)
        ahead.timeLeft = { Long.MAX_VALUE }
        ahead.refill()
        runCurrent()
        assertEquals(listOf("B", "C"), calls)
        ahead.allowed = { true }
        ahead.refill()
        runCurrent()
        assertEquals(listOf("B", "C", "D"), calls)
    }

    @Test
    fun oldAudioFinishingAfterAVoiceSwapCannotBeReplayed() = runTest {
        val cache = SpeechCache(backgroundScope, { _: String -> audio() })
        val key = SpeechKey("A")
        val old = cache.claim(key).await()
        cache.swap { SpeechAudio(ByteArray(20)) }
        cache.remember(key, old)
        cache.moved()
        assertEquals(20, cache.claim(key).await().pcm.size)
    }

    @Test
    fun twoHoursOfSimulatedPlaybackKeepsHistoryAndReadAheadBounded() = runTest {
        val pcm = ByteArray(48000 * 10) { 32 }
        var i = 0
        val cache = SpeechCache(backgroundScope, { _: String ->
            delay(100)
            SpeechAudio(pcm)
        }, maxConcurrent = 1, nowMillis = { testScheduler.currentTime })
        val ahead = UtterancePrefetcher<String>(backgroundScope, cache, {
            UtteranceCursor { UtteranceText((i++).toString(), null) }
        })
        repeat(720) { n ->
            val key = SpeechKey(n.toString())
            val started = testScheduler.currentTime
            val audio = cache.claim(key).await()
            if (n > 0) assertEquals(started, testScheduler.currentTime)
            ahead.onUtterance(key.text, null, "p")
            delay(10000)
            cache.remember(key, audio)
            assertTrue(cache.cachedBytes <= SpeechCache.MAX_BYTES)
        }
        ahead.suspend()
        val before = cache.requestsMade
        cache.claim("714").await()
        assertEquals(before, cache.requestsMade)
        cache.claim("713").await()
        assertEquals(before + 1, cache.requestsMade)
        ahead.close()
    }

    @Test
    fun shortDialogueFillsMoreOfTheWindowAtHigherSpeed() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        scopes += scope
        var speed = 1f
        val cache = SpeechCache(
            scope,
            { _: String -> SpeechAudio(ByteArray(SpeechAudio.SAMPLE_RATE * 2 * 5)) },
            maxConcurrent = 1,
            nowMillis = { testScheduler.currentTime },
        )
        val prefetcher = UtterancePrefetcher<String>(
            scope, cache, { cursor("A", "B", "C", "D", "E", "F", "G", "H", "I", "J") },
            speed = { speed },
        )
        prefetcher.onUtterance("A", null, "p")
        advanceUntilIdle()
        assertEquals(3, cache.requestsMade)
        speed = 2f
        cache.claim("B").await()
        prefetcher.onUtterance("B", null, "p")
        advanceUntilIdle()
        assertEquals(7, cache.requestsMade)
    }

    @Test
    fun slowSynthesisExtendsTheTimeTargetButBoundsPaidRequests() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        scopes += scope
        val cache = SpeechCache(
            scope,
            { _: String ->
                delay(12_000)
                SpeechAudio(ByteArray(SpeechAudio.SAMPLE_RATE * 2 * 4))
            },
            maxConcurrent = 1,
            nowMillis = { testScheduler.currentTime },
        )
        val prefetcher = UtterancePrefetcher<String>(scope, cache, {
            cursor("A", "B", "C", "D", "E", "F", "G", "H", "I", "J")
        })
        prefetcher.onUtterance("A", null, "p")
        runCurrent()
        assertEquals(1, cache.requestsMade)
        prefetcher.pause()
        advanceUntilIdle()
        assertEquals(1, cache.requestsMade)
        prefetcher.resume()
        prefetcher.onUtterance("A", null, "p")
        advanceUntilIdle()
        assertEquals(8, cache.requestsMade)
    }

    @Test
    fun pauseDuringKeyLookupKeepsTheNextSentenceUntilResume() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        scopes += scope
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val cache = SpeechCache(scope, { text: String ->
            calls += text
            audio()
        })
        val prefetcher = UtterancePrefetcher<String>(scope, cache, { cursor("A", "B", "C") }, keyOf = {
            gate.await()
            SpeechKey(it.text)
        })

        prefetcher.onUtterance("A", null, "p")
        runCurrent()
        prefetcher.pause()
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(calls.isEmpty())
        prefetcher.resume()
        prefetcher.onUtterance("A", null, "p")
        advanceUntilIdle()
        assertEquals(listOf("B", "C"), calls)
        assertEquals(1, prefetcher.restarts)
    }

    @Test
    fun shortUtterancesCannotRunPastTheRequestLimit() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        scopes += scope
        val cache = SpeechCache(scope, { _: String -> audio() })
        val prefetcher = UtterancePrefetcher<String>(scope, cache, {
            cursor("A", "B", "C", "D", "E", "F", "G", "H", "I", "J")
        })
        prefetcher.onUtterance("A", null, "p")
        advanceUntilIdle()
        assertEquals(8, cache.requestsMade)
    }

    @Test
    fun aNewVoiceDropsWhatTheOldOneFetched() = runTest {
        val old = FakeSynth()
        val new = FakeSynth()
        val (cache, prefetcher) = setUp(old, mapOf("p1" to { cursor("A", "B", "C") }))
        prefetcher.onUtterance("A", null, "p1")
        advanceUntilIdle()
        old.reply("B").complete(audio())
        advanceUntilIdle()

        cache.swap(new::synthesize)
        val taken = CoroutineScope(StandardTestDispatcher(testScheduler)).launch { cache.claim("B").await() }
        advanceUntilIdle()
        assertEquals(listOf("C"), old.cancelled)
        assertEquals(listOf("B"), new.calls)
        new.reply("B").complete(audio())
        advanceUntilIdle()
        assertTrue(taken.isCompleted)
    }

    @Test
    fun aJumpDropsTheSpeculativeWork() = runTest {
        val synth = FakeSynth()
        val (_, prefetcher) = setUp(
            synth,
            mapOf("p1" to { cursor("A", "B", "C", "D") }, "p9" to { cursor("X", "Y", "Z") }),
        )
        prefetcher.onUtterance("A", null, "p1")
        advanceUntilIdle()

        prefetcher.onUtterance("X", null, "p9")
        advanceUntilIdle()
        assertEquals(listOf("B", "C"), synth.cancelled)
        assertEquals(listOf("B", "C", "Y", "Z"), synth.calls)
        assertEquals(2, prefetcher.restarts)
    }

    @Test
    fun aRepeatedSentenceIsFoundByTheTextBeforeIt() = runTest {
        val synth = FakeSynth()
        val (_, prefetcher) = setUp(
            synth,
            mapOf("p" to { cursor("Again." to "x", "First." to "x Again.", "Again." to "y", "Second." to "y Again.") }),
        )
        prefetcher.onUtterance("Again.", "y", "p")
        advanceUntilIdle()
        assertEquals(listOf("Second."), synth.calls)
    }

    @Test
    fun skippingBackToAnEarlierRepeatedSentenceStartsAgainFromThere() = runTest {
        val synth = FakeSynth()
        val (_, prefetcher) = setUp(
            synth,
            mapOf("p" to { cursor("Again." to "a", "B." to "a Again.", "Again." to "b", "C." to "b Again.") }),
        )
        prefetcher.onUtterance("Again.", "a", "p")
        advanceUntilIdle()
        prefetcher.onUtterance("B.", "a Again.", "p")
        advanceUntilIdle()
        assertEquals(1, prefetcher.restarts)

        prefetcher.onUtterance("Again.", "a", "p")
        advanceUntilIdle()
        assertEquals(2, prefetcher.restarts)
    }

    @Test
    fun audioThatComesBackAtOnceIsKept() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        scopes += scope
        val cache = SpeechCache(scope, { audio() })
        cache.prefetch("A")
        advanceUntilIdle()
        assertEquals(4L, cache.cachedBytes)
        cache.claim("A").await()
        assertEquals(1, cache.requestsMade)
    }

    @Test
    fun takingAPrefetchedSentenceDoesNotAskAgain() = runTest {
        val synth = FakeSynth()
        val (cache, prefetcher) = setUp(synth, mapOf("p" to { cursor("A", "B") }))
        prefetcher.onUtterance("A", null, "p")
        advanceUntilIdle()
        synth.reply("B").complete(audio())
        cache.claim("B").await()
        assertEquals(listOf("B"), synth.calls)
        assertEquals(1, cache.requestsMade)
    }

    @Test
    fun audioArrivingOverTheBudgetIsDroppedAndAskedForAgain() = runTest {
        val synth = FakeSynth()
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        scopes += scope
        val cache = SpeechCache(scope, synth::synthesize, maxBytes = 6)
        cache.prefetch("A")
        cache.prefetch("B")
        synth.reply("A").complete(audio())
        synth.reply("B").complete(audio())
        advanceUntilIdle()
        assertEquals(4L, cache.cachedBytes)

        cache.claim("B").await()
        assertEquals(listOf("A", "B", "B"), synth.calls)
    }

    @Test
    fun aClaimIsTheCallersToCancel() = runTest {
        val synth = FakeSynth()
        val (cache, _) = setUp(synth, emptyMap())
        val claimed = cache.claim("Z")
        advanceUntilIdle()
        cache.restart()
        advanceUntilIdle()
        assertTrue(synth.cancelled.isEmpty())
        claimed.cancel()
        advanceUntilIdle()
        assertEquals(listOf("Z"), synth.cancelled)
    }

    @Test
    fun aQuotaErrorStopsReadingAheadUntilTheNextJump() = runTest {
        val synth = FakeSynth()
        val (cache, prefetcher) = setUp(
            synth,
            mapOf("p" to { cursor("A", "B", "C", "D", "E") }, "q" to { cursor("Q", "R") }),
        )
        prefetcher.onUtterance("A", null, "p")
        advanceUntilIdle()
        synth.reply("B").completeExceptionally(SpeechError.RateLimited(429))
        advanceUntilIdle()
        assertTrue(cache.halted)
        prefetcher.onUtterance("B", null, "p")
        advanceUntilIdle()
        assertEquals(listOf("B", "C"), synth.calls)

        prefetcher.onUtterance("Q", null, "q")
        advanceUntilIdle()
        assertEquals(listOf("B", "C", "R"), synth.calls)
    }

    @Test
    fun unacceptedTermsStopReadingAhead() = runTest {
        val synth = FakeSynth()
        val (cache, prefetcher) = setUp(synth, mapOf("p" to { cursor("A", "B", "C", "D", "E") }))
        prefetcher.onUtterance("A", null, "p")
        advanceUntilIdle()
        synth.reply("B").completeExceptionally(SpeechError.TermsRequired(400))
        advanceUntilIdle()
        assertTrue(cache.halted)
        prefetcher.onUtterance("B", null, "p")
        advanceUntilIdle()
        assertEquals(listOf("B", "C"), synth.calls)
    }

    @Test
    fun aServerWithoutSpeechStopsReadingAhead() = runTest {
        val synth = FakeSynth()
        val (cache, prefetcher) = setUp(synth, mapOf("p" to { cursor("A", "B", "C", "D", "E") }))
        prefetcher.onUtterance("A", null, "p")
        advanceUntilIdle()
        synth.reply("B").completeExceptionally(SpeechError.NoSpeech(404))
        advanceUntilIdle()
        assertTrue(cache.halted)
        prefetcher.onUtterance("B", null, "p")
        advanceUntilIdle()
        assertEquals(listOf("B", "C"), synth.calls)
    }

    @Test
    fun suspendingCancelsAndStaysQuiet() = runTest {
        val synth = FakeSynth()
        val (_, prefetcher) = setUp(synth, mapOf("p" to { cursor("A", "B", "C") }))
        prefetcher.onUtterance("A", null, "p")
        advanceUntilIdle()
        prefetcher.suspend()
        prefetcher.onUtterance("B", null, "p")
        advanceUntilIdle()
        assertEquals(listOf("B", "C"), synth.cancelled)
        assertEquals(listOf("B", "C"), synth.calls)
    }

    @Test
    fun pausingKeepsWhatWasFetchedAndPlayingOnReadsAheadFromThere() = runTest {
        val synth = FakeSynth()
        val (cache, prefetcher) = setUp(synth, mapOf("p" to { cursor("A", "B", "C", "D", "E") }))
        prefetcher.onUtterance("A", null, "p")
        advanceUntilIdle()
        synth.reply("B").complete(audio())
        advanceUntilIdle()
        assertEquals(listOf("B", "C", "D"), synth.calls)

        prefetcher.pause()
        prefetcher.onUtterance("B", null, "p")
        advanceUntilIdle()
        prefetcher.resume()
        prefetcher.onUtterance("A", null, "p")
        advanceUntilIdle()
        assertTrue(synth.cancelled.isEmpty())
        assertEquals(listOf("B", "C", "D"), synth.calls)
        assertEquals(1, prefetcher.restarts)

        prefetcher.onUtterance("B", null, "p")
        assertEquals(audio().pcm.size, cache.claim("B").await().pcm.size)
        synth.reply("C").complete(audio())
        advanceUntilIdle()
        assertEquals(listOf("B", "C", "D", "E"), synth.calls)
        assertEquals(1, prefetcher.restarts)
    }

    @Test
    fun theSameSentenceInAnotherElementIsAJumpNotPlayingOn() = runTest {
        val synth = FakeSynth()
        val (_, prefetcher) = setUp(
            synth,
            mapOf("p" to { cursor("Chapter.", "B") }, "q" to { cursor("Chapter.", "Y") }),
        )
        prefetcher.onUtterance("Chapter.", null, "p")
        advanceUntilIdle()
        prefetcher.onUtterance("Chapter.", null, "q")
        advanceUntilIdle()
        assertEquals(2, prefetcher.restarts)
        assertEquals("Y", synth.calls.last())
    }

    @Test
    fun prefetchingASilentKeySkipsPreparationAndSynthesisWhileVisibleTextStillCaches() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        scopes += scope
        val prepared = mutableListOf<SpeechKey>()
        val synthesized = mutableListOf<String>()
        val cache = SpeechCache(
            scope = scope,
            synthesize = { text ->
                synthesized += text
                audio()
            },
            prepare = { key, _ ->
                prepared += key
                listOf(key.text)
            },
        )
        val silent = SpeechKey("Same words.", silent = true)
        val visible = SpeechKey("Same words.", silent = false)

        cache.prefetch(silent)
        advanceUntilIdle()
        assertTrue(prepared.isEmpty())
        assertTrue(synthesized.isEmpty())
        assertEquals(0, cache.requestsMade)
        assertEquals(0L, cache.cachedBytes)

        cache.prefetch(visible)
        advanceUntilIdle()
        assertEquals(listOf(visible), prepared)
        assertEquals(listOf("Same words."), synthesized)
        assertEquals(1, cache.requestsMade)
        assertEquals(4L, cache.cachedBytes)
        assertEquals(4, cache.claim(visible).await().pcm.size)
        assertEquals(1, cache.requestsMade)
    }

    @Test
    fun prefetchingASilentKeyAfterVisibleTextSkipsWorkWithoutDisturbingCachedAudio() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        scopes += scope
        val prepared = mutableListOf<SpeechKey>()
        val synthesized = mutableListOf<String>()
        val cache = SpeechCache(
            scope = scope,
            synthesize = { text ->
                synthesized += text
                audio()
            },
            prepare = { key, _ ->
                prepared += key
                listOf(key.text)
            },
        )
        val visible = SpeechKey("Same words.", silent = false)
        val silent = SpeechKey("Same words.", silent = true)

        cache.prefetch(visible)
        advanceUntilIdle()
        assertEquals(listOf(visible), prepared)
        assertEquals(listOf("Same words."), synthesized)
        assertEquals(1, cache.requestsMade)
        assertEquals(4L, cache.cachedBytes)

        cache.prefetch(silent)
        advanceUntilIdle()
        assertEquals(listOf(visible), prepared)
        assertEquals(listOf("Same words."), synthesized)
        assertEquals(1, cache.requestsMade)
        assertEquals(4L, cache.cachedBytes)
        assertEquals(4, cache.claim(visible).await().pcm.size)
        assertEquals(1, cache.requestsMade)
    }
}
