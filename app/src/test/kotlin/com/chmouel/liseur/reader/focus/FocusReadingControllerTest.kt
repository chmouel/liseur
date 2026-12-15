package com.chmouel.liseur.reader.focus

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.content
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.toUrl
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalReadiumApi::class)
@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class FocusReadingControllerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val mainExecutor = Executors.newSingleThreadExecutor { Thread(it, "focus-main") }
    private val main = mainExecutor.asCoroutineDispatcher()
    private val uncaught = LinkedBlockingQueue<Throwable>()
    private val scope = CoroutineScope(
        SupervisorJob() + main + CoroutineExceptionHandler { _, error -> uncaught.put(error) },
    )

    private val fakeClock = AtomicLong(1_000L)
    private val sleeps = LinkedBlockingQueue<Pair<Long, CompletableDeferred<Unit>>>()

    private lateinit var publication: Publication

    @Before
    fun setUp() = runBlocking {
        val epub = File(folder.root, "controller-book.epub").also(::writeEpub)
        val context = ApplicationProvider.getApplicationContext<Application>()
        val http = DefaultHttpClient()
        val assets = AssetRetriever(context.contentResolver, http)
        val asset = assets.retrieve(epub.toUrl(isDirectory = false)).getOrNull()!!
        publication = PublicationOpener(DefaultPublicationParser(context, http, assets, pdfFactory = null))
            .open(asset, allowUserInteraction = false).getOrNull()!!
    }

    @After
    fun tearDown() = runBlocking {
        publication.close()
        scope.coroutineContext.job.cancelAndJoin()
        main.close()
        mainExecutor.shutdownNow()
        assertNull("Uncaught exception", uncaught.poll())
    }

    private fun createController(
        initialWpm: Int = 300,
        initialAutoAdvance: Boolean = false,
    ): FocusReadingController = FocusReadingController(
        scope = scope,
        initialWpm = initialWpm,
        initialAutoAdvance = initialAutoAdvance,
        nowMs = fakeClock::get,
        sleep = { ms ->
            val gate = CompletableDeferred<Unit>()
            sleeps.put(ms to gate)
            gate.await()
        },
    )

    private fun nextSleep(): Pair<Long, CompletableDeferred<Unit>> =
        sleeps.poll(2, TimeUnit.SECONDS) ?: error("Timed out waiting for auto-advance timer")

    @Test
    fun `auto mode starts paused on enter and when switching from Manual to Auto`() = runBlocking {
        val start = publication.locatorFromLink(publication.readingOrder.first())!!

        // 1. Entering Focus Mode with autoAdvance = true MUST start paused
        val autoController = createController(initialWpm = 300, initialAutoAdvance = true)
        withContext(main) {
            assertTrue(autoController.start(publication, start))
        }
        val initialState = autoController.state.value
        assertNotNull(initialState)
        requireNotNull(initialState)
        assertTrue(initialState.autoAdvance)
        assertFalse("Auto mode must start paused on open", initialState.playing)
        assertNull("No timer should run while paused on open", sleeps.poll(80, TimeUnit.MILLISECONDS))

        // 2. Switching Manual -> Auto MUST also stay paused until explicit play()
        withContext(main) {
            autoController.setAutoAdvance(false)
            assertFalse(autoController.state.value!!.autoAdvance)
            assertFalse(autoController.state.value!!.playing)

            autoController.setAutoAdvance(true)
        }
        val afterSwitch = autoController.state.value!!
        assertTrue(afterSwitch.autoAdvance)
        assertFalse("Switching Manual -> Auto must start paused", afterSwitch.playing)
        assertNull("No timer should start before play() is tapped", sleeps.poll(80, TimeUnit.MILLISECONDS))
    }

    @Test
    fun `play advances sentences on timer and pauses on HUD raise or background`() = runBlocking {
        val start = publication.locatorFromLink(publication.readingOrder.first())!!
        val controller = createController(initialWpm = 300, initialAutoAdvance = true)
        withContext(main) {
            assertTrue(controller.start(publication, start))
            assertEquals(SENTENCE_1, controller.state.value?.sentence)
            controller.play()
            assertTrue(controller.state.value!!.playing)
        }

        val (firstDuration, firstGate) = nextSleep()
        assertEquals(FocusReadingSpeed.durationMs(SENTENCE_1, 300), firstDuration)
        firstGate.complete(Unit)

        val (secondDuration, _) = nextSleep()
        assertEquals(FocusReadingSpeed.durationMs(SENTENCE_2, 300), secondDuration)
        assertEquals(SENTENCE_2, controller.state.value?.sentence)

        // Raising HUD pauses auto-advance
        withContext(main) { controller.pause() }
        assertFalse(controller.state.value!!.playing)
        assertNull(sleeps.poll(50, TimeUnit.MILLISECONDS))

        // Play again, then background pause stops it
        withContext(main) {
            controller.play()
            assertTrue(controller.state.value!!.playing)
        }
        nextSleep()
        withContext(main) { controller.pauseForBackground() }
        assertFalse(controller.state.value!!.playing)
    }

    @Test
    fun `live WPM rescaling adjusts remaining sentence duration immediately`() = runBlocking {
        val start = publication.locatorFromLink(publication.readingOrder.first())!!
        val controller = createController(initialWpm = 300, initialAutoAdvance = true)
        withContext(main) {
            assertTrue(controller.start(publication, start))
            controller.play()
        }

        val initialMs = FocusReadingSpeed.durationMs(SENTENCE_1, 300)
        val (firstSleepMs, _) = nextSleep()
        assertEquals(initialMs, firstSleepMs)

        // Halfway through SENTENCE_1, double speed to 600 WPM
        fakeClock.addAndGet(initialMs / 2)
        withContext(main) { controller.setWpm(600) }

        val (rescaledMs, gate) = nextSleep()
        val fasterTotalMs = FocusReadingSpeed.durationMs(SENTENCE_1, 600)
        val expectedRemainingMs = fasterTotalMs / 2
        assertTrue(
            "Expected rescaled ($rescaledMs) within ±2ms of $expectedRemainingMs",
            kotlin.math.abs(rescaledMs - expectedRemainingMs) <= 2L,
        )
        gate.complete(Unit)

        val (secondSleepMs, _) = nextSleep()
        assertEquals(FocusReadingSpeed.durationMs(SENTENCE_2, 600), secondSleepMs)
        assertEquals(SENTENCE_2, controller.state.value?.sentence)
    }

    @Test
    fun `manual stepping moves forward and backward and marks atEnd at book completion`() = runBlocking {
        val start = publication.locatorFromLink(publication.readingOrder.first())!!
        val controller = createController(initialWpm = 300, initialAutoAdvance = false)
        withContext(main) {
            assertTrue(controller.start(publication, start))
            assertEquals(SENTENCE_1, controller.state.value?.sentence)
            controller.next()
        }
        assertEquals(SENTENCE_2, controller.state.first { it?.sentence == SENTENCE_2 }?.sentence)

        withContext(main) { controller.next() }
        val atThird = controller.state.first { it?.sentence == SENTENCE_3 }!!
        assertEquals(SENTENCE_3, atThird.sentence)
        assertFalse(atThird.atEnd)

        withContext(main) { controller.next() }
        val atEndState = controller.state.first { it?.atEnd == true }!!
        assertEquals(SENTENCE_3, atEndState.sentence)
        assertTrue(atEndState.atEnd)

        withContext(main) { controller.previous() }
        val backToSecond = controller.state.first { it?.sentence == SENTENCE_2 }!!
        assertEquals(SENTENCE_2, backToSecond.sentence)
        assertFalse(backToSecond.atEnd)

        val exitLocator = withContext(main) { controller.stop() }
        assertNotNull(exitLocator)
        assertNull(controller.state.value)
    }

    @Test
    fun `pending step does not restart playback after intervening pause or background pause`() = runBlocking {
        val start = publication.locatorFromLink(publication.readingOrder.first())!!
        val controller = createController(initialWpm = 300, initialAutoAdvance = true)

        for (pauseAction in listOf(FocusReadingController::pause, FocusReadingController::pauseForBackground)) {
            val stepStarted = CompletableDeferred<Unit>()
            val stepRelease = CompletableDeferred<Unit>()
            val realForward = publication.content(start)!!.iterator()
            val realBackward = publication.content(start)!!.iterator()
            var elementCalls = 0
            val forwardIterator = object : Content.Iterator {
                override suspend fun hasNext(): Boolean = realForward.hasNext()
                override fun next(): Content.Element = realForward.next()
                override suspend fun nextOrNull(): Content.Element? {
                    val callIndex = elementCalls++
                    if (callIndex == 1) {
                        stepStarted.complete(Unit)
                        stepRelease.await()
                    }
                    return realForward.nextOrNull()
                }
                override suspend fun hasPrevious(): Boolean = realForward.hasPrevious()
                override fun previous(): Content.Element = realForward.previous()
            }
            val cursor = FocusReadingCursor(
                backwardElements = realBackward,
                forwardElements = forwardIterator,
            )
            // Advance to the last sentence of chapter 1 (SENTENCE_2), so the next step() loads chapter 2 via nextOrNull()
            assertEquals(SENTENCE_1, cursor.next()?.text)
            assertEquals(SENTENCE_2, cursor.next()?.text)

            withContext(main) {
                assertTrue(controller.startWithCursor(cursor))
                controller.play()
                assertTrue(controller.state.value!!.playing)
            }
            nextSleep() // Initial timer started

            // Trigger next(), which suspends inside nextOrNull() while loading chapter 2
            withContext(main) { controller.next() }
            stepStarted.await()

            // Intervening pause() / pauseForBackground() while step() is suspended
            withContext(main) {
                pauseAction(controller)
                assertFalse(controller.state.value!!.playing)
            }

            // Let the pending step finish
            stepRelease.complete(Unit)
            val resolved = controller.state.first { it?.sentence == SENTENCE_3 }!!
            assertEquals(SENTENCE_3, resolved.sentence)
            assertFalse("Playback must stay paused after step resolves", resolved.playing)
            assertNull("Auto-advance timer must not restart after pause", sleeps.poll(80, TimeUnit.MILLISECONDS))
            withContext(main) { controller.stop() }
        }
    }

    @Test
    fun `previous at first sentence while Auto is playing keeps timer advancing`() = runBlocking {
        val start = publication.locatorFromLink(publication.readingOrder.first())!!
        val controller = createController(initialWpm = 300, initialAutoAdvance = true)
        withContext(main) {
            assertTrue(controller.start(publication, start))
            assertEquals(SENTENCE_1, controller.state.value?.sentence)
            controller.play()
            assertTrue(controller.state.value!!.playing)
        }

        // Initial timer is running for SENTENCE_1
        nextSleep()

        // Invoking previous() at the very first sentence returns null from cursor.previous()
        withContext(main) { controller.previous() }

        // Auto must restart the timer for the current sentence and keep advancing cleanly
        val (restartedDuration, restartedGate) = nextSleep()
        assertEquals(FocusReadingSpeed.durationMs(SENTENCE_1, 300), restartedDuration)
        assertTrue(controller.state.value!!.playing)
        assertEquals(SENTENCE_1, controller.state.value?.sentence)

        restartedGate.complete(Unit)
        val (secondDuration, _) = nextSleep()
        assertEquals(FocusReadingSpeed.durationMs(SENTENCE_2, 300), secondDuration)
        assertEquals(SENTENCE_2, controller.state.value?.sentence)
        assertTrue(controller.state.value!!.playing)
    }

    private fun writeEpub(target: File) {
        ZipOutputStream(target.outputStream()).use { zip ->
            val mimetype = "application/epub+zip".toByteArray()
            zip.setMethod(ZipOutputStream.STORED)
            zip.putNextEntry(
                ZipEntry("mimetype").apply {
                    size = mimetype.size.toLong()
                    compressedSize = mimetype.size.toLong()
                    crc = CRC32().apply { update(mimetype) }.value
                },
            )
            zip.write(mimetype)
            zip.closeEntry()
            zip.setMethod(ZipOutputStream.DEFLATED)
            fun put(name: String, body: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
            put(
                "META-INF/container.xml",
                """<?xml version="1.0" encoding="UTF-8"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>""",
            )
            put(
                "OEBPS/content.opf",
                """<?xml version="1.0" encoding="UTF-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id" xml:lang="en">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:identifier id="id">urn:uuid:focus-controller-test</dc:identifier>
                    <dc:title>Focus Controller Test</dc:title>
                    <dc:language>en</dc:language>
                    <meta property="dcterms:modified">2020-01-01T00:00:00Z</meta>
                  </metadata>
                  <manifest>
                    <item id="c1" href="one.xhtml" media-type="application/xhtml+xml"/>
                    <item id="c2" href="two.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine>
                    <itemref idref="c1"/>
                    <itemref idref="c2"/>
                  </spine>
                </package>""",
            )
            put(
                "OEBPS/one.xhtml",
                """<?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml">
                  <head><title>One</title></head>
                  <body>
                    <p>$SENTENCE_1 $SENTENCE_2</p>
                  </body>
                </html>""",
            )
            put(
                "OEBPS/two.xhtml",
                """<?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml">
                  <head><title>Two</title></head>
                  <body>
                    <p>$SENTENCE_3</p>
                  </body>
                </html>""",
            )
        }
    }

    private companion object {
        const val SENTENCE_1 = "One two three four five six seven eight nine ten."
        const val SENTENCE_2 = "Another sentence follows in chapter one."
        const val SENTENCE_3 = "Chapter two has one final sentence."
    }
}
