package com.chmouel.liseur.audiobook

import com.chmouel.liseur.data.remote.Recording
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Test

class ListeningRangeTest {
    private val starts = listOf(0L, 10_000L, 40_000L)

    @Test
    fun `chapter and book time left follow fine speeds without adding a second at exact boundaries`() {
        val chapter = ListeningRange.chapter(starts, 60_000, 27_000)
        val book = ListeningRange(0, 60_000)
        assertEquals(10L, chapter.secondsLeft(27_000, 1.3f))
        assertEquals(26L, book.secondsLeft(27_000, 1.3f))
        assertEquals(6L, chapter.secondsLeft(27_000, 2.4f))
        assertEquals(14L, book.secondsLeft(27_000, 2.4f))
    }

    @Test
    fun `a boundary starts the next chapter and the recording ends in the last one`() {
        assertEquals(ListeningRange(0, 10_000), ListeningRange.chapter(starts, 60_000, 9_999))
        assertEquals(ListeningRange(10_000, 40_000), ListeningRange.chapter(starts, 60_000, 10_000))
        assertEquals(ListeningRange(40_000, 60_000), ListeningRange.chapter(starts, 60_000, 60_000))
    }

    @Test
    fun `scrubbing uses absolute media positions while remaining time follows playback speed`() {
        val chapter = ListeningRange.chapter(starts, 60_000, 25_000)
        assertEquals(0.5f, chapter.fraction(25_000))
        assertEquals(25_000L, chapter.time(0.5f))
        assertEquals(8L, chapter.secondsLeft(25_000, 2f))
        assertEquals(20L, chapter.secondsLeft(25_000, 0.75f))
        assertEquals(0L, chapter.secondsLeft(41_000, 1f))
    }

    @Test
    fun `negative times single-chapter recordings and out-of-range inputs clamp cleanly`() {
        assertEquals(ListeningRange(0, 10_000), ListeningRange.chapter(starts, 60_000, -500))
        assertEquals(ListeningRange(0, 60_000), ListeningRange.chapter(listOf(0L), 60_000, 15_000))
        assertEquals(ListeningRange(0, 60_000), ListeningRange.chapter(listOf(0L), 60_000, -1))

        val chapter = ListeningRange(10_000, 40_000)
        assertEquals(0f, chapter.fraction(-1_000))
        assertEquals(0f, chapter.fraction(9_999))
        assertEquals(1f, chapter.fraction(50_000))
        assertEquals(10_000L, chapter.time(-0.5f))
        assertEquals(40_000L, chapter.time(1.5f))
    }

    @Test
    fun `elapsedSeconds clamps to range bounds and truncates partial seconds`() {
        val chapter = ListeningRange(10_000, 40_000)
        assertEquals(0L, chapter.elapsedSeconds(-1_000))
        assertEquals(0L, chapter.elapsedSeconds(9_999))
        assertEquals(0L, chapter.elapsedSeconds(10_000))
        assertEquals(15L, chapter.elapsedSeconds(25_000))
        assertEquals(15L, chapter.elapsedSeconds(25_999))
        assertEquals(30L, chapter.elapsedSeconds(40_000))
        assertEquals(30L, chapter.elapsedSeconds(55_000))

        val book = ListeningRange(0, 60_000)
        assertEquals(0L, book.elapsedSeconds(-500))
        assertEquals(0L, book.elapsedSeconds(0))
        assertEquals(27L, book.elapsedSeconds(27_400))
        assertEquals(60L, book.elapsedSeconds(60_000))
        assertEquals(60L, book.elapsedSeconds(90_000))
    }

    @Test
    fun `recording chapterStarts falls back to tracks and normalizes starts`() {
        fun recording(tracks: AudioTracks, chapters: List<Long>) = Recording(
            title = "Book",
            sourceLabel = "Local",
            tracks = tracks,
            chapters = chapters,
            checkpointKey = "key",
            snapshot = "snap",
            aligned = true,
            load = { Timeline(emptyList()) },
            media = { emptyList() },
            valid = flowOf(true),
            revalidate = { true },
        )

        val fallback = recording(
            tracks = AudioTracks(listOf(0L, 20_000L, 45_000L), 60_000L),
            chapters = emptyList(),
        )
        assertEquals(listOf(0L, 20_000L, 45_000L), fallback.chapterStarts)

        val normalized = recording(
            tracks = AudioTracks(listOf(0L), 60_000L),
            chapters = listOf(35_000L, -5_000L, 0L, 12_000L, 35_000L, 60_000L, 90_000L),
        )
        assertEquals(listOf(0L, 12_000L, 35_000L), normalized.chapterStarts)

        val missingZero = recording(
            tracks = AudioTracks(listOf(0L), 60_000L),
            chapters = listOf(25_000L, 10_000L),
        )
        assertEquals(listOf(0L, 10_000L, 25_000L), missingZero.chapterStarts)
    }
}
