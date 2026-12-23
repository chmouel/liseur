package com.chmouel.liseur.reader

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.audiobook.AudioStorage
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.db.recordLocal
import com.chmouel.liseur.audiobook.AudioPassage
import com.chmouel.liseur.audiobook.AudioStart
import com.chmouel.liseur.audiobook.AudioPlayback
import com.chmouel.liseur.audiobook.AudioTracks
import com.chmouel.liseur.audiobook.Timeline
import com.chmouel.liseur.data.remote.Recording
import com.chmouel.liseur.readaloud.ListeningPlayerState
import com.chmouel.liseur.readaloud.ListeningPresentation
import com.chmouel.liseur.readaloud.PlayerSize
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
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

    private val chapterStart = Locator(
        href = Url("chapter.xhtml")!!,
        mediaType = MediaType.XHTML,
        locations = Locator.Locations(progression = 0.0),
    )

    private fun syncedStart(): AudioStart {
        val cue = AudioPassage("chapter.xhtml", "Text", 10, 14, 20_000, 30_000, 0.1)
        val timeline = Timeline.overlay(listOf(cue), listOf("chapter.xhtml"))
        return AudioStart(recording(), timeline, 0L, play = false)
    }

    private fun syncedPlayback(start: AudioStart = syncedStart(), seek: (Long) -> Unit): AudioPlayback {
        return AudioPlayback(
            start,
            MutableStateFlow(0L), MutableStateFlow(null), MutableStateFlow(null),
            MutableStateFlow(0L), seek, {},
        )
    }

    @Test
    fun `a cold pull restores the previously active recording and seeks to the adopted page only`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val storage = AudioStorage(context)
        val active = recording("recording-1") { syncedStart().timeline }
        val destination = chapterStart.copy(locations = Locator.Locations(progression = 0.6))
        val db = Room.inMemoryDatabaseBuilder(context, LiseurDatabase::class.java).build()
        try {
            val dao = db.readingProgressDao()
            suspend fun turn(at: Double, time: Long) = dao.recordLocal(
                "book", chapterStart.toJSON().toString(), at, readingSpeed = null, status = "Reading", updatedAt = time,
            )
            turn(0.0, 1000L)
            val before = requireNotNull(dao.get("book"))
            storage.save(active, 1000L, before.positionRevision, null, "book")
            assertTrue(dao.applyPull("book", before.localRevision, 0.6, "Reading", "account", 1500L, 2000L,
                destination.toJSON().toString()))
            val after = requireNotNull(dao.get("book"))
            val pull = requireNotNull(storage.pendingRemotePull(after))
            assertEquals(null, storage.restore(active, after.positionRevision))
            val reading = ReaderReadAloud(
                ReadAloudFeature.None, "book", start = { _, _ -> }, awaitingCapture = { null },
                restoreTime = { storage.restore(it, dao.get("book")?.positionRevision, pull) },
            )
            val start = requireNotNull(reading.openingAudio(listOf(recording("other"), active), null))
            assertSame(active, start.recording)
            val full = AudioStart(active, start.timeline, start.time, play = true, size = PlayerSize.FULL)
            val page = requireNotNull(syncedViewport(destination, { destination }, { false }, { true }) {
                AudioViewport("chapter.xhtml", 10, 20)
            })
            val aligned = requireNotNull(full.alignedTo(page))
            assertTrue(aligned.presentation.fullScreen && aligned.play)
            assertEquals(20_000L, aligned.time)
            assertEquals(null, full.alignedTo(AudioViewport("chapter.xhtml", 1, 4)))
            turn(0.2, 3000L)
            assertEquals(null, reading.openingAudio(listOf(active), null))
            assertEquals(null, dao.get("book")?.let(storage::pendingRemotePull))
        } finally {
            db.close()
        }
    }

    @Test
    fun `a BookOrbit choice extends a background pull back to the active recording`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val storage = AudioStorage(context)
        val active = recording("recording-choice") { syncedStart().timeline }
        val db = Room.inMemoryDatabaseBuilder(context, LiseurDatabase::class.java).build()
        try {
            val dao = db.readingProgressDao()
            dao.recordLocal("choice", chapterStart.toJSON().toString(), 0.0, null, "Reading", 1000L)
            val original = requireNotNull(dao.get("choice"))
            storage.save(active, 1000L, original.positionRevision, null, "choice")
            assertTrue(dao.applyPeerPull("choice", original.localRevision, 0.4, "Reading", 2000L))
            val offer = requireNotNull(dao.get("choice"))
            val target = chapterStart.copy(locations = Locator.Locations(progression = 0.8))
            assertEquals(1, dao.adoptBookOrbitPosition(
                "choice", offer.positionRevision, offer.locatorJson, target.toJSON().toString(), 0.8, 3000L,
            ))
            val adopted = requireNotNull(dao.get("choice"))
            val pull = requireNotNull(storage.pendingRemotePull(adopted))
            assertEquals(original.positionRevision, pull.before)
            assertEquals(1000L, storage.restore(active, adopted.positionRevision, pull))
        } finally {
            db.close()
        }
    }

    @Test
    fun `remote pull provenance survives multiple pulls, acks, and BookOrbit adoption, and clears on local turns`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val storage = AudioStorage(context)
        val active = recording("recording-bg") { syncedStart().timeline }
        val first = chapterStart.copy(locations = Locator.Locations(progression = 0.4))
        val second = chapterStart.copy(locations = Locator.Locations(progression = 0.6))
        val third = chapterStart.copy(locations = Locator.Locations(progression = 0.8))
        val db = Room.inMemoryDatabaseBuilder(context, LiseurDatabase::class.java).build()
        try {
            val dao = db.readingProgressDao()
            suspend fun turn(at: Double, time: Long) = dao.recordLocal(
                "book-bg", chapterStart.toJSON().toString(), at, readingSpeed = null, status = "Reading", updatedAt = time,
            )
            turn(0.0, 1000L)
            val before = requireNotNull(dao.get("book-bg"))
            storage.save(active, 1000L, before.positionRevision, null, "book-bg")
            assertEquals(null, storage.pendingRemotePull(before))

            // Two consecutive remote pulls followed by an ack keep the original checkpoint baseline.
            assertTrue(dao.applyPull("book-bg", before.localRevision, 0.4, "Reading", "account", 1500L, 2000L,
                first.toJSON().toString()))
            val mid = requireNotNull(dao.get("book-bg"))
            assertTrue(dao.applyPeerPull("book-bg", mid.localRevision, 0.6, "Reading", 2500L,
                second.toJSON().toString(), remoteUpdatedAt = 2400L))
            val pulled = requireNotNull(dao.get("book-bg"))
            dao.ackPush("book-bg", pulled.localRevision, 0.6, "Reading", "account", 2600L, second.toJSON().toString())
            val acked = requireNotNull(dao.get("book-bg"))
            val pull = requireNotNull(storage.pendingRemotePull(acked))
            assertEquals(before.positionRevision, pull.before)
            assertEquals(acked.positionRevision, pull.adopted)
            assertEquals(1000L, storage.restore(active, acked.positionRevision, pull))
            // Provenance survives until the checkpoint is rewritten at the adopted revision.
            assertEquals(pull, storage.pendingRemotePull(acked))

            // A new checkpoint midway through the chain becomes the next baseline.
            storage.save(active, 2000L, acked.positionRevision, null, "book-bg")
            assertEquals(null, storage.pendingRemotePull(acked))
            assertEquals(
                1,
                dao.adoptBookOrbitPosition(
                    "book-bg", acked.positionRevision, acked.locatorJson,
                    third.toJSON().toString(), 0.8, 3000L,
                ),
            )
            val bookOrbit = requireNotNull(dao.get("book-bg"))
            val boPull = requireNotNull(storage.pendingRemotePull(bookOrbit))
            assertEquals(acked.positionRevision, boPull.before)
            assertEquals(2000L, storage.restore(active, bookOrbit.positionRevision, boPull))

            // An intervening local turn invalidates the checkpoint before a later background pull.
            storage.save(active, 3000L, bookOrbit.positionRevision, null, "book-bg")
            turn(0.85, 3500L)
            val localTurn = requireNotNull(dao.get("book-bg"))
            assertEquals(null, storage.pendingRemotePull(localTurn))
            assertTrue(dao.applyPull("book-bg", localTurn.localRevision, 0.9, "Reading", "account", 3800L, 4000L,
                third.toJSON().toString()))
            val laterPulled = requireNotNull(dao.get("book-bg"))
            val laterPull = requireNotNull(storage.pendingRemotePull(laterPulled))
            assertEquals(null, storage.restore(active, laterPulled.positionRevision, laterPull))
        } finally {
            db.close()
        }
    }

    @Test
    fun `a superseded BookOrbit move reports failure even while the old passage is visible`() = runTest {
        val move = ReaderViewModel.PositionMove.BookOrbitCatchUp(chapterStart)
        val moves = IssuedMoves()
        val generation = moves.issue()
        moves.issue()
        assertFalse(move.reportArrival(true) { moves.generation() == generation })
        assertFalse(move.arrival.await())
    }

    @Test
    fun `BookOrbit verification waits for adoption before allowing audio to follow`() = runTest {
        val move = ReaderViewModel.PositionMove.BookOrbitCatchUp(chapterStart)
        assertEquals(NavigatorPositionEvent.BOOKORBIT_RELOCATION, move.event)
        val follow = async { move.reportArrival(verified = true) { true } }
        assertTrue(move.arrival.await())
        assertFalse(follow.isCompleted)
        move.adopted.complete(true)
        assertTrue(follow.await())

        val rejected = ReaderViewModel.PositionMove.BookOrbitCatchUp(chapterStart)
        rejected.adopted.complete(false)
        assertFalse(rejected.reportArrival(verified = true) { true })
        assertEquals(NavigatorPositionEvent.BOOKORBIT_RELOCATION, ReaderViewModel.PositionMove.Restore(chapterStart).event)
    }

    @Test
    fun `opening a source overrides a pulled position without moving the audiobook`() {
        val quote = chapterStart.copy(text = Locator.Text(highlight = "Quote"))
        assertEquals(null, syncedOpeningTarget(quote, null, null, chapterStart))
        assertEquals(null, syncedOpeningTarget(quote, null, chapterStart, null))
        assertSame(chapterStart, syncedOpeningTarget(null, null, null, chapterStart))
        assertSame(chapterStart, syncedOpeningTarget(null, null, chapterStart, null))
    }

    @Test
    fun `a chapter loading at the top is not the adopted passage`() = runTest {
        val target = chapterStart.copy(locations = Locator.Locations(progression = 0.6))
        var current = chapterStart
        launch {
            delay(180)
            current = target
        }
        val landed = awaitSyncedLocator(target, { current }) { current == target }
        assertEquals(target, landed)
    }

    @Test
    fun `a verified BookOrbit passage waits for the navigator to publish its chapter`() = runTest {
        val move = ReaderViewModel.PositionMove.BookOrbitCatchUp(chapterStart)
        var current = chapterStart.copy(href = Url("previous.xhtml")!!)
        launch {
            move.arrival.await()
            move.adopted.complete(true)
            delay(180)
            current = chapterStart
        }
        assertTrue(move.reportArrival(verified = true) { true })
        assertEquals(chapterStart, awaitSyncedLocator(move.locator, { current }) { true })
    }

    @Test
    fun `dragging during measurement cancels a seek before the native locator changes`() = runTest {
        val audio = syncedPlayback { error("Dragged page sought to $it") }
        var drag = 0L
        val current = IssuedMoves().syncedLocator({ drag }) { chapterStart }
        audio.followSyncedViewport(chapterStart, current, { false }, { audio }, { true }) {
            drag++
            AudioViewport("chapter.xhtml", 10, 20)
        }
        assertEquals(null, current())
    }

    @Test
    fun `a superseded move cannot follow a late verification`() = runTest {
        val audio = syncedPlayback {}
        var current: Locator? = chapterStart
        audio.followSyncedViewport(chapterStart, { current }, { false }, { audio }, {
            audio.movedWhilePaused("chapter.xhtml", 10, 13)
            delay(50)
            current = null
            true
        }) { error("Superseded") }
        assertEquals(20_000L, audio.pausedTarget)
    }

    @Test
    fun `timing out while verifying the adopted page discards a paused move`() = runTest {
        val audio = syncedPlayback { error("Unverified page sought to $it") }
        audio.movedWhilePaused("chapter.xhtml", 10, 13)
        assertEquals(20_000L, audio.pausedTarget)
        audio.followSyncedViewport(chapterStart, { chapterStart }, { false }, { audio }, { false }) { error("Unverified") }
        assertEquals(null, audio.pausedTarget)
    }

    @Test
    fun `an unmeasurable adopted page clears the previous paused target`() = runTest {
        val audio = syncedPlayback { error("Unmeasured page sought to $it") }
        audio.movedWhilePaused("chapter.xhtml", 10, 13)
        assertEquals(20_000L, audio.pausedTarget)
        val destination = chapterStart.copy(locations = Locator.Locations(progression = 0.6))
        audio.followSyncedViewport(destination, { destination }, { false }, { audio }, { true }) { null }
        assertEquals(null, audio.pausedTarget)
    }

    @Test
    fun `a synced seek precedes live resume and paused page capture in both player views`() = runTest {
        checkLiveResume(PlayerSize.FULL)
        checkLiveResume(PlayerSize.EXPANDED)
    }

    private suspend fun checkLiveResume(size: PlayerSize) {
        val start = syncedStart()
        val paused = AudioStart(start.recording, start.timeline, 0L, play = false, size = size)
        val events = mutableListOf<String>()
        val old = chapterStart.copy(href = Url("previous.xhtml")!!)
        var checkpoint: Locator? = old
        var shown = chapterStart
        val captureChecks = mutableListOf<Locator?>()
        val live = syncedPlayback(paused) {
            events += "seek $it"
            checkpoint = null
        }
        val listening = ReadAloudUi("book", playing = false, utterance = old, audiobook = live, player = live.player)
        val reading = ReaderReadAloud(
            ReadAloudFeature.None, "book", start = { _, _ -> }, awaitingCapture = { checkpoint },
            listeningRequest = ListeningRequest.Resume,
            continueListening = {
                live.clearPausedTarget()
                events += "resume"
            },
        )
        val opening = SyncedAudioOpening(chapterStart, live, readerMoves = 0)
        val pending = mutableStateOf<SyncedAudioOpening?>(opening)
        assertEquals(size == PlayerSize.FULL, live.player.presentation.fullScreen)
        assertFalse(opening.waitsForLivePlayback(live, ListeningRequest.Audiobook(start.recording.downloadKey)))
        assertFalse(opening.waitsForLivePlayback(syncedPlayback {}, ListeningRequest.Resume))
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            controller.get().setContent {
                ListeningAfterOpening(
                    reading, listening, pending.value?.takeIf { it.waitsForLivePlayback(live, reading.listeningRequest) },
                    capturePausedPage = {
                        LaunchedEffect(Unit) {
                            captureChecks += reading.awaitingCapture()?.also { shown = it }
                        }
                    },
                    restore = { error("Live playback should resume directly") },
                )
            }
            controller.visible()
            val main = shadowOf(Looper.getMainLooper())
            live.followSyncedViewport(chapterStart, { shown }, { false }, { live }, { true }) {
                main.idleFor(java.time.Duration.ofMillis(100))
                assertTrue(events.isEmpty())
                assertTrue(captureChecks.isEmpty())
                AudioViewport("chapter.xhtml", 10, 20)
            }
            pending.value = null
            main.idleFor(java.time.Duration.ofMillis(100))
            assertEquals(listOf("seek 20000", "resume"), events)
            assertEquals(if (size == PlayerSize.FULL) emptyList() else listOf(null), captureChecks)
            assertSame(chapterStart, shown)
        }
    }

    @Test
    fun `a pending opening follows only the original live player before a reader move`() {
        val live = syncedPlayback {}
        val opening = SyncedAudioOpening(chapterStart, live, readerMoves = 0)
        assertTrue(opening.accepts(live, 0))
        assertFalse(opening.accepts(syncedPlayback {}, 0))
        assertFalse(opening.accepts(live, 1))
    }

    @Test
    fun `a debounced locator during capture rechecks the passage and measures again`() = runTest {
        val sought = mutableListOf<Long>()
        val audio = syncedPlayback(seek = sought::add)
        val target = chapterStart.copy(locations = Locator.Locations(progression = 0.6))
        var current = chapterStart
        var checks = 0
        audio.followSyncedViewport(target, { current }, { false }, { audio }, {
            checks++
            true
        }) {
            if (current == chapterStart) {
                current = target
                AudioViewport("chapter.xhtml", 0, 3)
            } else AudioViewport("chapter.xhtml", 10, 20)
        }
        assertEquals(2, checks)
        assertEquals(listOf(20_000L), sought)
    }

    @Test
    fun `a locator change during the last query still allows a fresh measurement`() = runTest {
        val sought = mutableListOf<Long>()
        val audio = syncedPlayback(seek = sought::add)
        val target = chapterStart.copy(locations = Locator.Locations(progression = 0.6))
        var current = chapterStart
        var queries = 0
        audio.followSyncedViewport(target, { current }, { false }, { audio }, { true }) {
            when (++queries) {
                1, 2, 3 -> null
                4 -> {
                    current = target
                    null
                }
                else -> AudioViewport("chapter.xhtml", 10, 20)
            }
        }
        assertEquals(listOf(20_000L), sought)
    }

    @Test
    fun `sync retries a missing viewport and stops at the first successful measurement`() = runTest {
        val sought = mutableListOf<Long>()
        val audio = syncedPlayback(seek = sought::add)
        var queries = 0
        audio.followSyncedViewport(chapterStart, { chapterStart }, { false }, { audio }, { true }) {
            delay(50)
            if (++queries == 2) AudioViewport("chapter.xhtml", 10, 20) else null
        }
        assertEquals(2, queries)
        assertEquals(listOf(20_000L), sought)
    }

    @Test
    fun `leaving during the viewport query discards its answer`() = runTest {
        val audio = syncedPlayback { error("Stale viewport sought to $it") }
        var current = chapterStart
        audio.followSyncedViewport(chapterStart, { current }, { false }, { audio }, { current == chapterStart }) {
            delay(50)
            current = chapterStart.copy(locations = Locator.Locations(progression = 0.5))
            AudioViewport("chapter.xhtml", 10, 20)
        }
    }

    @Test
    fun `leaving during a retry cancels the textless chapter fallback`() = runTest {
        val audio = syncedPlayback { error("Stale chapter start sought to $it") }
        var current: Locator? = chapterStart
        var queries = 0
        launch {
            delay(50)
            current = null
        }
        audio.followSyncedViewport(chapterStart, { current }, { false }, { audio }, { true }) {
            queries++
            null
        }
        assertEquals(1, queries)
    }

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
    fun `Listen only from the intro plays an unmapped recording without a synced cue`() = runTest {
        val audio = recording(aligned = false)
        val reading = ReaderReadAloud(
            ReadAloudFeature.None, "book", start = { _, _ -> }, awaitingCapture = { null },
            resumeTime = { 25_000L },
        )
        val choice = NarrationIntro.LISTEN_ONLY
        val start = requireNotNull(reading.openingAudio(listOf(audio), choice))
        val resolved = requireNotNull(start.resolveOpening(null, choice) { error("No transcript to align") })
        assertEquals(0L, resolved.start.time)
        assertTrue(resolved.start.play && resolved.start.presentation.listenOnly)
        assertEquals(null, start.resolveOpening(null) { null })
    }

    @Test
    fun `an explicit unmapped recording keeps its checkpoint when the synced page has no cue`() = runTest {
        val audio = recording(aligned = false)
        val request = ListeningRequest.Audiobook(audio.downloadKey)
        val reading = ReaderReadAloud(
            ReadAloudFeature.None, "book", start = { _, _ -> }, awaitingCapture = { null },
            listeningRequest = request, resumeTime = { 25_000L },
        )
        val start = requireNotNull(reading.openingAudio(listOf(audio), null))
        val resumed = requireNotNull(start.resolveOpening(request) { error("No transcript to align") })
        assertEquals(25_000L, resumed.start.time)
        assertTrue(resumed.start.play && resumed.start.presentation.listenOnly && resumed.stillValid())
        assertEquals(null, start.resolveOpening(null) { it.alignedTo(AudioViewport("chapter.xhtml", 10, 20))?.let(::OpeningAudio) })
        assertEquals(null, start.resolveOpening(ListeningRequest.Audiobook("other")) { null })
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
