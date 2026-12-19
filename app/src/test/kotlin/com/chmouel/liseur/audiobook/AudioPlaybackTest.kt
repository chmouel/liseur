package com.chmouel.liseur.audiobook

import androidx.compose.runtime.snapshots.Snapshot
import com.chmouel.liseur.data.remote.Recording
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.reader.suspendsReading
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioPlaybackTest {
    private val cue = AudioPassage("chapter.xhtml", "Text", 0, 4, 10_000, 30_000, 0.6)
    private val position = MutableStateFlow(12_000L)
    private val seeks = mutableListOf<Long>()

    private fun playback(mapped: Boolean, play: Boolean = true, aligned: Boolean = mapped): AudioPlayback {
        val timeline = Timeline(if (mapped) listOf(cue) else emptyList())
        val recording = Recording(
            title = "Book", sourceLabel = "Local", tracks = AudioTracks(listOf(0L), 60_000),
            chapters = listOf(0L, 15_000L, 40_000L), checkpointKey = "key", snapshot = "snapshot",
            aligned = aligned, load = { timeline }, media = { emptyList() },
            valid = flowOf(true), revalidate = { true },
        )
        val start = AudioStart(recording, timeline, position.value, play)
        return AudioPlayback(
            start, position, MutableStateFlow(timeline.at(position.value)), MutableStateFlow(null),
            MutableStateFlow(0L), seeks::add, {},
        )
    }

    @Test
    fun `collapse keeps read along following and restores either presentation without seeking`() = runTest {
        val audio = playback(mapped = true)
        val reading = audio.presentation
        audio.collapse()
        assertTrue(audio.presentation.collapsed)
        assertTrue(audio.presentation.followsText)
        audio.expand { error("Read along keeps the page") }
        assertEquals(reading, audio.presentation)

        var captures = 0
        audio.expand(listenOnly = true) {
            assertEquals(reading, audio.presentation)
            captures++
        }
        audio.presentation = audio.presentation.copy(wholeBook = true)
        val listening = audio.presentation
        assertTrue(listening.fullScreen)
        audio.collapse()
        assertFalse(audio.presentation.fullScreen)
        assertFalse(audio.presentation.followsText)
        position.value = 25_000
        audio.expand {
            assertTrue(audio.presentation.collapsed)
            captures++
        }
        assertEquals(2, captures)
        assertEquals(listening, audio.presentation)
        audio.expand(listenOnly = false) { error("No page to capture") }
        assertTrue(audio.presentation.followsText)
        assertEquals(25_000L, audio.position.value)
        assertTrue(seeks.isEmpty())
    }

    @Test
    fun `without a transcript playback opens in listen only and a paused restore leaves the reader visible`() = runTest {
        assertTrue(playback(mapped = false).presentation.fullScreen)
        val restored = playback(mapped = false, play = false)
        assertTrue(restored.presentation.collapsed)
        restored.expand {}
        assertTrue(restored.presentation.fullScreen)
        restored.expand(listenOnly = false) {}
        assertFalse(restored.presentation.fullScreen)
        assertEquals(null, restored.passage.value)
        assertTrue(seeks.isEmpty())
    }

    @Test
    fun `fifteen second buttons cross audio chapters independently of mapped passages and clamp at both ends`() = runTest {
        val audio = playback(mapped = true)
        audio.skipSeconds(true)
        audio.skipSeconds(false)
        audio.expand(listenOnly = true) {}
        position.value = 50_000
        audio.skipSeconds(true)
        audio.skipSeconds(false)
        assertEquals(listOf(27_000L, 0L, 60_000L, 35_000L), seeks)
    }

    @Test
    fun `choosing a skip duration jumps once without changing the next tap`() {
        val audio = playback(mapped = false)
        audio.skipSeconds(forward = false, seconds = 5)
        audio.skipSeconds(forward = true, seconds = 30)
        audio.skipSeconds(forward = true, seconds = 60)
        audio.skipSeconds(forward = false, seconds = 60)
        audio.skipSeconds(forward = true)
        assertEquals(listOf(7_000L, 42_000L, 60_000L, 0L, 27_000L), seeks)
    }

    @Test
    fun `a recovered transcript replaces playback opened without one for the same snapshot`() {
        val audio = playback(mapped = false, aligned = true)
        val missing = AudioStart(audio.recording, Timeline(emptyList()), 0)
        val recovered = AudioStart(audio.recording, Timeline(listOf(cue)), 0)
        assertTrue(audio.canReuse(missing))
        assertFalse(audio.canReuse(recovered))
        assertTrue(playback(mapped = true).canReuse(recovered))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a paused player suspends reading only while hiding this book`() = runTest {
        val audio = playback(mapped = false)
        val playing = ReadAloudUi("book", playing = true, utterance = null, audiobook = audio)
        val session = MutableStateFlow<ReadAloudUi?>(playing)
        val suspended = mutableListOf<Boolean>()
        backgroundScope.launch { session.suspendsReading("book").toList(suspended) }
        runCurrent()
        session.value = playing.copy(playing = false)
        runCurrent()
        assertEquals(listOf(true), suspended)

        audio.collapse()
        Snapshot.sendApplyNotifications()
        runCurrent()
        assertEquals(listOf(true, false), suspended)
        audio.expand {}
        Snapshot.sendApplyNotifications()
        runCurrent()
        assertEquals(listOf(true, false, true), suspended)

        session.value = playing.copy(bookId = "other")
        runCurrent()
        assertEquals(listOf(true, false, true, false), suspended)
    }
}
