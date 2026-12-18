package com.chmouel.liseur.audiobook

import org.junit.Assert.assertEquals
import org.junit.Test

class ListeningRangeTest {
    private val starts = listOf(0L, 10_000L, 40_000L)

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
}
