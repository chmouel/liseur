package com.chmouel.liseur.reader

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import com.chmouel.liseur.audiobook.AudioPassage
import com.chmouel.liseur.audiobook.AudioStart
import com.chmouel.liseur.audiobook.AudioPlayback
import com.chmouel.liseur.audiobook.AudioTracks
import com.chmouel.liseur.audiobook.Timeline
import com.chmouel.liseur.data.remote.Recording
import com.chmouel.liseur.readaloud.ListeningPlayerState
import com.chmouel.liseur.readaloud.ListeningPresentation
import com.chmouel.liseur.readaloud.ReadAloudFeature
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.readaloud.spokenBookmark
import com.chmouel.liseur.reader.progress.ExactLocatorAnchor
import com.chmouel.liseur.translate.BookFacts
import com.chmouel.liseur.translate.MemoryPageTranslationCache
import com.chmouel.liseur.translate.SentenceTranslations
import com.chmouel.liseur.translate.SentenceTranslator
import com.chmouel.liseur.translate.Translated
import com.chmouel.liseur.tts.SpeechTranslation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalReadiumApi::class)
@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class ReaderReadAloudTest {
    private class Translator : SentenceTranslator {
        override val source: String? = "fr"
        override val target = "en"
        override val destination: String? = null
        var closes = 0

        override suspend fun answering() = "test"

        override suspend fun translate(sentence: String, context: String?, identity: String, book: BookFacts?) =
            Translated(sentence, identity)

        override fun close() {
            closes++
        }
    }

    @Test
    fun `translated selection without a source match starts from a coarse locator`() {
        val selected = Locator(href = Url("chapter.xhtml")!!, mediaType = MediaType.XHTML).copy(
            locations = Locator.Locations(
                otherLocations = mapOf(
                    ExactLocatorAnchor.MARKER to 1,
                    ExactLocatorAnchor.CSS_SELECTOR to "p:nth-child(2)",
                ),
            ),
            text = Locator.Text(before = "before", highlight = "translated words", after = "after"),
        )

        val start = readAloudStartLocator(selected, original = null, translated = true)

        assertEquals(Locator.Text(), start.text)
        assertEquals(null, start.locations.otherLocations[ExactLocatorAnchor.MARKER])
        assertEquals(selected.href, start.href)
    }

    @Test
    fun `read aloud keeps a mapped source locator and ordinary selection text`() {
        val selected = Locator(href = Url("chapter.xhtml")!!, mediaType = MediaType.XHTML)
        val original = selected.copy(text = Locator.Text(highlight = "source words"))

        assertSame(original, readAloudStartLocator(selected, original, translated = true))
        assertSame(selected, readAloudStartLocator(selected, original = null, translated = false))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `speech that starts while docking follows the new page unless the reader moved`() = runTest {
        val player = ListeningPlayerState()
        val starting = ReadAloudUi("book", playing = false, utterance = null, player = player)
        val live = MutableStateFlow<ReadAloudUi?>(starting)
        val feature = object : ReadAloudFeature by ReadAloudFeature.None {
            override val session = live
        }
        val reading = ReaderReadAloud(feature, "book", start = { _, _ -> }, awaitingCapture = { null })
        val reflow = ReflowScope()
        var detached = false
        val following = reflow.within {
            val check = async { reading.shouldFollowAfterResize(reflow, { true }) { detached } }
            runCurrent()
            assertFalse(check.isCompleted)
            live.value = starting.copy(
                playing = true,
                utterance = Locator(href = Url("chapter.xhtml")!!, mediaType = MediaType.XHTML),
            )
            check
        }
        Snapshot.sendApplyNotifications()
        assertTrue(following.await())
        detached = true
        assertFalse(reading.shouldFollowAfterResize(reflow, { true }) { detached })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `undocking waits for the new reserve and the subsequent page restore`() = runTest {
        val reflow = ReflowScope()
        val reserve = mutableStateOf(120)
        val capture = async { reflow.awaitPlayerLayout { reserve.value == 0 } }
        runCurrent()
        assertFalse(capture.isCompleted)
        reflow.within {
            reserve.value = 0
            Snapshot.sendApplyNotifications()
            runCurrent()
            assertFalse(capture.isCompleted)
        }
        Snapshot.sendApplyNotifications()
        capture.await()
    }

    @Test
    fun `an ungated opening waits for a still page and retries until the scrolled place is measurable`() = runTest {
        val locator = Locator(href = Url("chapter.xhtml")!!, mediaType = MediaType.XHTML)
        val atRest = CompletableDeferred<Unit>()
        var attempts = 0
        val opening = async {
            awaitOpeningPlace(
                awaitRest = { atRest.await() },
                wanted = { true },
                capture = { locator.takeIf { ++attempts == 3 } },
                settle = { delay(32) },
            )
        }

        delay(100)
        assertEquals(0, attempts)
        atRest.complete(Unit)
        assertSame(locator, opening.await())
        assertEquals(3, attempts)
    }

    @Test
    fun `a translation change during opening capture invalidates the speech position`() = runTest {
        val captured = CompletableDeferred<Locator>()
        val capturing = CompletableDeferred<Unit>()
        var current = true
        val opening = async {
            awaitOpeningPlace(
                awaitRest = {},
                wanted = { current },
                capture = { capturing.complete(Unit); captured.await() },
                settle = { delay(32) },
            )
        }
        capturing.await()
        current = false
        captured.complete(Locator(href = Url("chapter.xhtml")!!, mediaType = MediaType.XHTML))
        assertEquals(null, opening.await())
    }

    @Test
    fun `page translation is handed to read aloud and stays open until the session releases it`() = runTest {
        val translator = Translator()
        val translations = SentenceTranslations(translator, MemoryPageTranslationCache())
        val locator = Locator(href = Url("chapter.xhtml")!!, mediaType = MediaType.XHTML)
        var receivedLocator: Locator? = null
        var receivedTranslation: SpeechTranslation? = null

        val handedOff = handoffPageTranslationToReadAloud(
            start = { place, speech ->
                receivedLocator = place
                receivedTranslation = speech
            },
            translations = translations,
            source = "fr",
            target = "en",
            startingPoint = { locator },
            isCurrent = { true },
        )

        assertTrue(handedOff)
        assertSame(locator, receivedLocator)
        val speech = requireNotNull(receivedTranslation)
        assertSame(translations, speech.translations)
        assertEquals("fr", speech.source)
        assertEquals("en", speech.target)

        translations.release()
        assertTrue(translations.open)
        assertEquals(0, translator.closes)
        speech.translations.release()
        assertFalse(translations.open)
        assertEquals(1, translator.closes)
    }

    @Test
    fun `failed start-place lookup releases the acquired page translation`() = runTest {
        val translator = Translator()
        val translations = SentenceTranslations(translator, MemoryPageTranslationCache())
        var started = false

        val failure = runCatching {
            handoffPageTranslationToReadAloud(
                start = { _, _ -> started = true },
                translations = translations,
                source = "fr",
                target = "en",
                startingPoint = { error("start place unavailable") },
                isCurrent = { true },
            )
        }

        assertEquals("start place unavailable", failure.exceptionOrNull()?.message)
        assertFalse(started)
        translations.release()
        assertEquals(1, translator.closes)
    }

    @Test
    fun `translation stopped while finding start place does not transfer its hold`() = runTest {
        val translator = Translator()
        val translations = SentenceTranslations(translator, MemoryPageTranslationCache())
        val locator = Locator(href = Url("chapter.xhtml")!!, mediaType = MediaType.XHTML)
        val atStartPlace = CompletableDeferred<Unit>()
        val finishStartPlace = CompletableDeferred<Locator>()
        var current = true
        var started = false

        val handoff = async {
            handoffPageTranslationToReadAloud(
                start = { _, _ -> started = true },
                translations = translations,
                source = "fr",
                target = "en",
                startingPoint = {
                    atStartPlace.complete(Unit)
                    finishStartPlace.await()
                },
                isCurrent = { current },
            )
        }

        atStartPlace.await()
        current = false
        finishStartPlace.complete(locator)

        assertFalse(handoff.await())
        assertFalse(started)
        translations.release()
        assertEquals(1, translator.closes)
    }

    @Test
    fun `new translation during fallback lookup does not start book speech`() = runTest {
        val locator = Locator(href = Url("chapter.xhtml")!!, mediaType = MediaType.XHTML)
        val atStartPlace = CompletableDeferred<Unit>()
        val finishStartPlace = CompletableDeferred<Locator>()
        var generation = 0
        var started = false

        val start = async {
            startReadAloudIfCurrent(
                startingPoint = {
                    atStartPlace.complete(Unit)
                    finishStartPlace.await()
                },
                isCurrent = { generation == 0 },
                start = { started = true },
            )
        }

        atStartPlace.await()
        generation++
        finishStartPlace.complete(locator)

        assertFalse(start.await())
        assertFalse(started)
    }

    @Test
    fun `resume listening honors only fresh intents carrying the current process token`() {
        val token = "process-token"

        assertTrue(
            honorsResumeListening(
                freshOpen = true,
                requested = true,
                intentToken = token,
                expectedToken = token,
            ),
        )
        assertFalse(
            honorsResumeListening(
                freshOpen = false,
                requested = true,
                intentToken = token,
                expectedToken = token,
            ),
        )
        assertFalse(
            honorsResumeListening(
                freshOpen = true,
                requested = false,
                intentToken = token,
                expectedToken = token,
            ),
        )
        assertFalse(
            honorsResumeListening(
                freshOpen = true,
                requested = true,
                intentToken = null,
                expectedToken = token,
            ),
        )
        assertFalse(
            honorsResumeListening(
                freshOpen = true,
                requested = true,
                intentToken = "forged-token",
                expectedToken = token,
            ),
        )
    }

    @Test
    fun `continue listening keeps the resume request pending while BookOrbit blocks it`() = runTest {
        var resumePending = true
        var resumedLive = 0
        val restoredWithResume = mutableListOf<Boolean>()

        continueListeningWhenUnblocked(
            blocked = true,
            resumeRequested = resumePending,
            consumeResume = { resumePending = false },
            resumeIfPaused = {
                resumedLive++
                true
            },
            restorePaused = { restoredWithResume += it },
        )

        assertTrue(resumePending)
        assertEquals(0, resumedLive)
        assertTrue(restoredWithResume.isEmpty())

        continueListeningWhenUnblocked(
            blocked = false,
            resumeRequested = resumePending,
            consumeResume = { resumePending = false },
            resumeIfPaused = {
                resumedLive++
                true
            },
            restorePaused = { restoredWithResume += it },
        )

        assertFalse(resumePending)
        assertEquals(1, resumedLive)
        assertTrue(restoredWithResume.isEmpty())

        continueListeningWhenUnblocked(
            blocked = false,
            resumeRequested = resumePending,
            consumeResume = { resumePending = false },
            resumeIfPaused = {
                resumedLive++
                true
            },
            restorePaused = { restoredWithResume += it },
        )

        assertEquals(1, resumedLive)
        assertEquals(listOf(false), restoredWithResume)
    }

    @Test
    fun `deferred continue listening falls back to restoring paused playback with resume`() = runTest {
        var resumePending = true
        val restoredWithResume = mutableListOf<Boolean>()

        continueListeningWhenUnblocked(
            blocked = true,
            resumeRequested = resumePending,
            consumeResume = { resumePending = false },
            resumeIfPaused = { false },
            restorePaused = { restoredWithResume += it },
        )

        assertTrue(resumePending)
        assertTrue(restoredWithResume.isEmpty())

        continueListeningWhenUnblocked(
            blocked = false,
            resumeRequested = resumePending,
            consumeResume = { resumePending = false },
            resumeIfPaused = { false },
            restorePaused = { restoredWithResume += it },
        )

        assertFalse(resumePending)
        assertEquals(listOf(true), restoredWithResume)
    }

    private fun recording(
        key: String = "key",
        aligned: Boolean = true,
        load: suspend () -> Timeline = { Timeline(emptyList()) },
    ) = Recording(
        title = "Audiobook",
        sourceLabel = "Local",
        tracks = AudioTracks(listOf(0L), 60_000L),
        chapters = emptyList(),
        checkpointKey = key,
        snapshot = "snap-1",
        aligned = aligned,
        load = load,
        media = { emptyList() },
        valid = flowOf(true),
        revalidate = { true },
    )

    @Test
    fun `both listening choices resume a later recording before starting the first at zero`() = runTest {
        val first = recording("embedded") { error("The active checkpoint belongs to another recording") }
        val saved = recording("server") {
            Timeline(listOf(AudioPassage("chapter.xhtml", "Read", 0, 4, 0, 30_000, 0.0)))
        }
        val reading = ReaderReadAloud(
            ReadAloudFeature.None, "book", start = { _, _ -> }, awaitingCapture = { null },
            restoreTime = { if (it == saved) 25_000L else null },
        )
        val options = listOf(first, saved)
        for (choice in listOf(NarrationIntro.LISTEN_ONLY, NarrationIntro.READ_ALONG)) {
            val start = requireNotNull(reading.openingAudio(options, choice))
            assertSame(saved, start.recording)
            assertEquals(25_000L, start.time)
            assertTrue(start.play)
            assertEquals(choice == NarrationIntro.LISTEN_ONLY, start.presentation.fullScreen)
            assertEquals(choice == NarrationIntro.READ_ALONG, start.presentation.collapsed)
        }
        assertEquals(null, reading.openingAudio(options, NarrationIntro.JUST_READ))
    }

    @Test
    fun `read along skips missing transcripts before falling back to zero`() = runTest {
        val plain = recording("plain", aligned = false) { error("No transcript") }
        val missing = recording("missing")
        val mapped = recording("mapped") {
            Timeline(listOf(AudioPassage("chapter.xhtml", "Read", 0, 4, 0, 30_000, 0.0)))
        }
        val reading = ReaderReadAloud(
            ReadAloudFeature.None, "book", start = { _, _ -> }, awaitingCapture = { null },
            restoreTime = { if (it == missing) 25_000L else null },
        )
        val options = listOf(plain, mapped, missing)
        val start = requireNotNull(reading.openingAudio(options, NarrationIntro.READ_ALONG))
        assertSame(mapped, start.recording)
        assertEquals(0L, start.time)
        assertTrue(start.presentation.followsText)
        assertEquals(null, reading.openingAudio(listOf(plain, missing), NarrationIntro.READ_ALONG))
        assertEquals(null, reading.openingAudio(listOf(mapped), null))
    }

    @Test
    fun `details resumes only the requested recording while a normal opening requires a restorable position`() = runTest {
        val audio = recording()
        val reading = ReaderReadAloud(
            feature = ReadAloudFeature.None,
            bookId = "book",
            start = { _, _ -> },
            awaitingCapture = { null },
            resumeTime = { 25_000L },
        )

        assertEquals(null, reading.openingTime(audio, null))
        assertEquals(null, reading.openingTime(audio, ListeningRequest.Audiobook("another")))
        assertEquals(25_000L, reading.openingTime(audio, ListeningRequest.Audiobook(audio.downloadKey)))
    }

    @Test
    fun `seekBookmark seeks only matching active audiobook bookmarks within recording duration`() {
        val sought = mutableListOf<Long>()
        val recording = recording()
        val position = MutableStateFlow(25_000L)
        val audio = AudioPlayback(
            start = AudioStart(recording, Timeline(emptyList()), position.value),
            position = position,
            passage = MutableStateFlow(null),
            word = MutableStateFlow(null),
            seeks = MutableStateFlow(0L),
            seek = { sought += it },
            followVisible = {},
        )
        val utterance = Locator(
            href = Url("chapter.xhtml")!!,
            mediaType = MediaType.XHTML,
            text = Locator.Text(highlight = "Spoken line."),
        )
        val sessionFlow = MutableStateFlow<ReadAloudUi?>(
            ReadAloudUi(
                bookId = "book-1",
                playing = true,
                utterance = utterance,
                utteranceText = "Spoken line.",
                audiobook = audio,
            ),
        )
        val feature = object : ReadAloudFeature by ReadAloudFeature.None {
            override val session = sessionFlow
        }
        val readAloud = ReaderReadAloud(
            feature = feature,
            bookId = "book-1",
            start = { _, _ -> },
            awaitingCapture = { null },
        )

        val validBookmark = sessionFlow.value!!.spokenBookmark()!!
        assertTrue(readAloud.seekBookmark(validBookmark))
        assertEquals(listOf(25_000L), sought)

        // Book ID mismatch
        val otherBook = ReaderReadAloud(
            feature = feature,
            bookId = "book-2",
            start = { _, _ -> },
            awaitingCapture = { null },
        )
        assertFalse(otherBook.seekBookmark(validBookmark))
        assertEquals(listOf(25_000L), sought)

        // Snapshot mismatch
        val mismatchedSnapshot = validBookmark.copy(
            locations = validBookmark.locations.copy(
                otherLocations = validBookmark.locations.otherLocations + ("liseurAudioSnapshot" to "snap-other"),
            ),
        )
        assertFalse(readAloud.seekBookmark(mismatchedSnapshot))
        assertEquals(listOf(25_000L), sought)

        // Time at or beyond duration
        val atDuration = validBookmark.copy(
            locations = validBookmark.locations.copy(
                otherLocations = validBookmark.locations.otherLocations + ("liseurAudioTimeMs" to 60_000L),
            ),
        )
        val beyondDuration = validBookmark.copy(
            locations = validBookmark.locations.copy(
                otherLocations = validBookmark.locations.otherLocations + ("liseurAudioTimeMs" to 75_000L),
            ),
        )
        assertFalse(readAloud.seekBookmark(atDuration))
        assertFalse(readAloud.seekBookmark(beyondDuration))
        assertEquals(listOf(25_000L), sought)

        // Non-spoken bookmark
        assertFalse(readAloud.seekBookmark(utterance))
        assertEquals(listOf(25_000L), sought)
    }

    @Test
    fun `paused spoken bookmark navigation persists its page position`() {
        val landing = spokenBookmarkNavigationEvent(alignedAudioCue = true, listeningPlaying = false)
        assertTrue(landing.persists)
        assertTrue(landing.localJump)
        assertFalse(landing.retargetsNarration)
        assertTrue(NavigatorPositionEvent.LOCAL_JUMP.retargetsNarration)
        assertTrue(NavigatorPositionEvent.READER_MOVEMENT.retargetsNarration)
        assertEquals(
            NavigatorPositionEvent.TTS_FOLLOW,
            spokenBookmarkNavigationEvent(alignedAudioCue = true, listeningPlaying = true),
        )
        assertEquals(
            NavigatorPositionEvent.AUDIO_BOOKMARK,
            spokenBookmarkNavigationEvent(alignedAudioCue = false, listeningPlaying = true),
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `paused tts suspends reading only while listen-only player is full screen`() = runTest {
        val player = ListeningPlayerState(ListeningPresentation(listenOnly = true, collapsed = false))
        val paused = ReadAloudUi("book", playing = false, utterance = null, player = player)
        val session = MutableStateFlow<ReadAloudUi?>(paused)
        val suspended = mutableListOf<Boolean>()
        backgroundScope.launch { session.suspendsReading("book").toList(suspended) }
        runCurrent()
        assertEquals(listOf(true), suspended)

        player.collapse()
        Snapshot.sendApplyNotifications()
        runCurrent()
        assertEquals(listOf(true, false), suspended)

        player.expand(listenOnly = false) {}
        Snapshot.sendApplyNotifications()
        runCurrent()
        assertEquals(listOf(true, false), suspended)

        player.expand(listenOnly = true) {}
        Snapshot.sendApplyNotifications()
        runCurrent()
        assertEquals(listOf(true, false, true), suspended)
    }
}
