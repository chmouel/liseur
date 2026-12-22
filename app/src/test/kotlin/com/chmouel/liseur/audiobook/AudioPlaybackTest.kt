package com.chmouel.liseur.audiobook

import androidx.compose.runtime.snapshots.Snapshot
import com.chmouel.liseur.data.remote.Recording
import com.chmouel.liseur.readaloud.PlayerSize
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.readaloud.size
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

    private fun playback(
        mapped: Boolean,
        play: Boolean = true,
        aligned: Boolean = mapped,
        timeline: Timeline = Timeline(if (mapped) listOf(cue) else emptyList()),
        word: AudioWord? = null,
    ): AudioPlayback {
        val recording = Recording(
            title = "Book", sourceLabel = "Local", tracks = AudioTracks(listOf(0L), 60_000),
            chapters = listOf(0L, 15_000L, 40_000L), checkpointKey = "key", snapshot = "snapshot",
            aligned = aligned, load = { timeline }, media = { emptyList() },
            valid = flowOf(true), revalidate = { true },
        )
        val start = AudioStart(recording, timeline, position.value, play)
        return AudioPlayback(
            start, position, MutableStateFlow(timeline.at(position.value)), MutableStateFlow(word),
            MutableStateFlow(0L), seeks::add, {},
        )
    }

    @Test
    fun `returning to the paused voice cancels the next page seek`() {
        val next = cue.copy(href = "next", begin = 30000, finish = 40000, fragment = "next")
        val timeline = Timeline.overlay(listOf(cue, next), listOf("chapter.xhtml", "next"))
        val audio = playback(mapped = true, play = false, timeline = timeline)
        audio.movedWhilePaused("next", 0, 3)
        assertEquals(30000L, audio.pausedTarget)
        val revision = audio.pausedMoveRevision
        audio.clearPausedTarget()
        assertEquals(null, audio.pausedTarget)
        assertTrue(revision != audio.pausedMoveRevision)
        assertEquals(12000L, audio.position.value)
    }

    @Test
    fun `a page still showing the paused sentence resumes where it stopped`() {
        val next = cue.copy(href = "next", begin = 30000, finish = 40000, fragment = "next")
        val audio = playback(mapped = true, play = false, timeline = Timeline.overlay(listOf(cue, next), listOf("chapter.xhtml", "next")))
        audio.movedWhilePaused("next", 0, 3)
        assertEquals(30000L, audio.pausedTarget)
        audio.movedWhilePaused("chapter.xhtml", 2, 40)
        assertEquals(null, audio.pausedTarget)
        audio.movedWhilePaused("chapter.xhtml", 4, 40)
        assertEquals(30000L, audio.pausedTarget)
        audio.movedWhilePaused("chapter.xhtml", -1, -1)
        assertEquals(10000L, audio.pausedTarget)
    }

    @Test
    fun `a page still showing the paused word resumes where it stopped`() {
        val words = listOf(AudioWord(0, 4, 10_000, 11_000), AudioWord(5, 9, 11_000, 30_000))
        val sentence = cue.copy(quote = "Text more", end = 9, words = words)
        val audio = playback(mapped = true, play = false, timeline = Timeline.overlay(listOf(sentence), listOf("chapter.xhtml")), word = words[1])
        audio.movedWhilePaused("chapter.xhtml", 5, 40)
        assertEquals(null, audio.pausedTarget)
        audio.movedWhilePaused("chapter.xhtml", 0, 4)
        assertEquals(10_000L, audio.pausedTarget)
    }

    @Test
    fun `a verified transcript allows recap in a gap while speech needs a sentence`() {
        position.value = 35_000L
        val audio = playback(mapped = true)
        assertEquals(null, audio.passage.value)
        val gap = ReadAloudUi("book", playing = true, utterance = null, audiobook = audio, transcript = Timeline(listOf(cue)))
        assertTrue(gap.canRecap)
        assertFalse(gap.copy(transcript = null).canRecap)
        assertFalse(ReadAloudUi("book", playing = true, utterance = null).canRecap)
    }

    @Test
    fun `changing presentation never seeks playback and unmapped start defaults to listen only`() = runTest {
        val audio = playback(mapped = true)
        audio.player.collapse()
        audio.player.expand(listenOnly = true) {}
        position.value = 25_000
        audio.player.collapse()
        assertTrue(audio.player.presentation.followsText)
        audio.player.expand {}
        assertEquals(PlayerSize.EXPANDED, audio.player.presentation.size)
        audio.player.expand(listenOnly = false) {}
        assertEquals(25_000L, audio.position.value)

        val unmapped = playback(mapped = false).player
        assertTrue(unmapped.presentation.collapsed && unmapped.presentation.listenOnly)
        unmapped.expand {}
        assertTrue(unmapped.presentation.fullScreen)
        unmapped.collapse()
        assertTrue(unmapped.presentation.collapsed && unmapped.presentation.listenOnly)
        unmapped.expand {}
        assertTrue(unmapped.presentation.fullScreen)
        val restored = playback(mapped = false, play = false)
        assertTrue(restored.player.presentation.collapsed && restored.player.presentation.listenOnly)
        assertEquals(null, restored.passage.value)
        assertTrue(seeks.isEmpty())
    }

    @Test
    fun `fifteen second buttons cross audio chapters independently of mapped passages and clamp at both ends`() = runTest {
        val audio = playback(mapped = true)
        audio.skipSeconds(true)
        audio.skipSeconds(false)
        audio.player.expand(listenOnly = true) {}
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

    @Test
    fun `an audiobook opens in the remembered size playing or paused while unmapped stays listen only`() {
        val recording = playback(mapped = true).recording
        val mapped = Timeline(listOf(cue))
        val unmapped = Timeline(emptyList())
        assertEquals(PlayerSize.MINI, AudioStart(recording, mapped, 0).presentation.size)
        for (size in PlayerSize.entries) {
            assertEquals(size, AudioStart(recording, mapped, 0, play = true, size = size).presentation.size)
            assertEquals(size, AudioStart(recording, mapped, 0, play = false, size = size).presentation.size)
        }
        assertTrue(AudioStart(recording, unmapped, 0, play = true, size = PlayerSize.EXPANDED).presentation.fullScreen)
        assertTrue(AudioStart(recording, unmapped, 0, play = false, size = PlayerSize.EXPANDED).presentation.fullScreen)
        assertTrue(AudioStart(recording, unmapped, 0, play = true, size = PlayerSize.FULL).presentation.fullScreen)
        assertTrue(AudioStart(recording, unmapped, 0, play = false, size = PlayerSize.FULL).presentation.fullScreen)
        val pausedMini = AudioStart(recording, unmapped, 0, play = false, size = PlayerSize.MINI).presentation
        assertTrue(pausedMini.collapsed && pausedMini.listenOnly)
    }

    @Test
    fun `a recording without a transcript leaves the remembered size alone and keeps full expand`() = runTest {
        val sizes = mutableListOf<PlayerSize>()
        fun audio(mapped: Boolean): AudioPlayback {
            val timeline = Timeline(if (mapped) listOf(cue) else emptyList())
            return AudioPlayback(
                AudioStart(playback(mapped).recording, timeline, 0), position, MutableStateFlow(null),
                MutableStateFlow(null), MutableStateFlow(0L), {}, {}, onResized = sizes::add,
            )
        }
        val unmapped = audio(mapped = false).player
        unmapped.collapse()
        unmapped.expand {}
        assertTrue(unmapped.presentation.fullScreen)
        unmapped.collapse()
        assertTrue(unmapped.presentation.collapsed && unmapped.presentation.listenOnly)
        unmapped.expand {}
        assertTrue(unmapped.presentation.fullScreen)
        assertEquals(emptyList<PlayerSize>(), sizes)

        val mapped = audio(mapped = true).player
        mapped.collapse()
        mapped.expand(listenOnly = true) {}
        assertTrue(mapped.presentation.fullScreen)
        mapped.collapse()
        assertTrue(mapped.presentation.collapsed && mapped.presentation.followsText)
        mapped.expand {}
        assertEquals(PlayerSize.EXPANDED, mapped.presentation.size)
        assertEquals(listOf(PlayerSize.MINI, PlayerSize.FULL, PlayerSize.MINI, PlayerSize.EXPANDED), sizes)
    }

    @Test
    fun `refreshing a transcript on an unmapped offline recording unlocks read-along presentation`() = runTest {
        fun offlineRecording(aligned: Boolean, mapSnapshot: String, timeline: Timeline) = Recording(
            title = "Book", sourceLabel = "Local", tracks = AudioTracks(listOf(0L), 60_000),
            chapters = listOf(0L, 15_000L, 40_000L), checkpointKey = "key", snapshot = "snapshot",
            aligned = aligned, load = { timeline }, media = { emptyList() },
            valid = flowOf(true), revalidate = { true }, offlineBytes = 1024L, mapSnapshot = mapSnapshot,
        )
        val mappedTimeline = Timeline(listOf(cue))
        val aligned = offlineRecording(aligned = true, mapSnapshot = "mapped", timeline = mappedTimeline)

        fun unmappedOffline(size: PlayerSize): AudioPlayback {
            val unmappedTimeline = Timeline(emptyList())
            val recording = offlineRecording(aligned = false, mapSnapshot = "snapshot", timeline = unmappedTimeline)
            return AudioPlayback(
                AudioStart(recording, unmappedTimeline, 0, size = size),
                position, MutableStateFlow(null), MutableStateFlow(null), MutableStateFlow(0L), {}, {},
            )
        }

        val full = unmappedOffline(PlayerSize.FULL)
        assertTrue(full.player.presentation.fullScreen)
        full.refreshTranscript(listOf(aligned))
        full.player.collapse()
        assertTrue(full.player.presentation.collapsed)
        assertTrue(full.player.presentation.followsText)
        full.player.expand { error("Expanding to the middle player keeps the page") }
        assertEquals(PlayerSize.EXPANDED, full.player.presentation.size)
        assertTrue(full.player.presentation.followsText)

        val mini = unmappedOffline(PlayerSize.MINI)
        assertTrue(mini.player.presentation.collapsed && mini.player.presentation.listenOnly)
        mini.refreshTranscript(listOf(aligned))
        mini.player.expand { error("Expanding from mini after transcript refresh opens expanded") }
        assertEquals(PlayerSize.EXPANDED, mini.player.presentation.size)
        assertTrue(mini.player.presentation.followsText)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a paused player suspends reading only while hiding this book`() = runTest {
        val audio = playback(mapped = false)
        audio.player.expand {}
        val playing = ReadAloudUi("book", playing = true, utterance = null, audiobook = audio, player = audio.player)
        val session = MutableStateFlow<ReadAloudUi?>(playing)
        val suspended = mutableListOf<Boolean>()
        backgroundScope.launch { session.suspendsReading("book").toList(suspended) }
        runCurrent()
        session.value = playing.copy(playing = false)
        runCurrent()
        assertEquals(listOf(true), suspended)

        audio.player.collapse()
        Snapshot.sendApplyNotifications()
        runCurrent()
        assertEquals(listOf(true, false), suspended)
        audio.player.expand {}
        Snapshot.sendApplyNotifications()
        runCurrent()
        assertEquals(listOf(true, false, true), suspended)

        session.value = playing.copy(bookId = "other")
        runCurrent()
        assertEquals(listOf(true, false, true, false), suspended)
    }

    @Test
    fun `following a synced page seeks aligned external audiobooks and skips already visible passages`() {
        val second = cue.copy(href = "chapter2.xhtml", start = 10, end = 14, begin = 35_000, finish = 45_000)
        val audio = playback(mapped = true, play = true, timeline = Timeline(listOf(cue, second)))

        // Already showing the current passage on screen: no seek.
        assertFalse(audio.followSyncedPage("chapter.xhtml", first = 0, last = 20))
        assertEquals(emptyList<Long>(), seeks)

        // Synced to another chapter: seeks immediately.
        assertTrue(audio.followSyncedPage("chapter2.xhtml", first = 10, last = 40))
        assertEquals(listOf(35_000L), seeks)

        // Textless chapter start falls back to the chapter's first passage.
        assertTrue(audio.followSyncedPage("chapter2.xhtml", first = -1, last = -1))
        assertEquals(listOf(35_000L, 35_000L), seeks)

        // Un-narrated chapter does nothing.
        assertFalse(audio.followSyncedPage("appendix.xhtml", first = 0, last = 100))
        assertEquals(listOf(35_000L, 35_000L), seeks)
    }

    @Test
    fun `following a synced page seeks embedded narration using raw offsets and clears paused target when visible`() {
        val next = cue.copy(href = "next.xhtml", start = 20, end = 24, begin = 30_000, finish = 40_000, fragment = "p2")
        val timeline = Timeline.overlay(listOf(cue, next), listOf("chapter.xhtml", "next.xhtml"))
        val audio = playback(mapped = true, play = false, timeline = timeline)

        audio.movedWhilePaused("next.xhtml", 20, 40)
        assertEquals(30_000L, audio.pausedTarget)

        // Already showing the current passage: clears stale pausedTarget without seeking.
        assertFalse(audio.followSyncedPage("chapter.xhtml", first = 0, last = 10, rawFirst = 0, rawLast = 10))
        assertEquals(null, audio.pausedTarget)
        assertEquals(emptyList<Long>(), seeks)

        // Synced to another chapter uses raw offsets.
        assertTrue(audio.followSyncedPage("next.xhtml", first = 0, last = 4, rawFirst = 20, rawLast = 40))
        assertEquals(listOf(30_000L), seeks)

        // Textless chapter start (-1, -1) seeks to the chapter's first cue.
        assertTrue(audio.followSyncedPage("next.xhtml", first = 0, last = 0, rawFirst = -1, rawLast = -1))
        assertEquals(listOf(30_000L, 30_000L), seeks)
    }

    @Test
    fun `a measured page before the first passage does not seek ahead`() {
        val later = cue.copy(href = "next.xhtml", start = 20, end = 24, begin = 30_000, finish = 40_000)
        val audio = playback(mapped = true, timeline = Timeline(listOf(cue, later)))

        assertFalse(audio.followSyncedPage("next.xhtml", first = 0, last = 10))
        assertTrue(seeks.isEmpty())
    }

    @Test
    fun `synced pages without narration discard a paused move and never follow a later chapter`() {
        val next = cue.copy(href = "next.xhtml", begin = 30_000, finish = 40_000, fragment = "p2")
        val timeline = Timeline.overlay(listOf(cue, next), listOf("chapter.xhtml", "plate.xhtml", "next.xhtml"))
        val audio = playback(mapped = true, play = false, timeline = timeline)

        audio.movedWhilePaused("next.xhtml", 0, 3)
        assertFalse(audio.followSyncedPage("plate.xhtml", first = 0, last = 10))
        assertEquals(null, audio.pausedTarget)
        assertFalse(audio.followSyncedPage("plate.xhtml", first = -1, last = -1))

        audio.movedWhilePaused("next.xhtml", 0, 3)
        assertEquals(30_000L, audio.pausedTarget)
        assertFalse(audio.followSyncedPage("next.xhtml", first = 10, last = 20))
        assertEquals(null, audio.pausedTarget)
        assertTrue(seeks.isEmpty())
    }

    @Test
    fun `following a synced page does nothing for unmapped recordings`() {
        val audio = playback(mapped = false)
        assertFalse(audio.followSyncedPage("chapter.xhtml", first = 0, last = 20))
        assertEquals(emptyList<Long>(), seeks)
    }
}
