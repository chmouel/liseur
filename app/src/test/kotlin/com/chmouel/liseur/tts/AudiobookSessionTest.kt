package com.chmouel.liseur.tts

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudiobookSessionTest {
    private val chapters = listOf(0L, 60_000L, 120_000L)
    private val duration = 180_000L

    @Test
    fun `seek discontinuity forward across chapter boundaries rearms to new chapter end`() {
        val chapterEnd = AudiobookChapterEnd(chapters, duration)
        chapterEnd.setEnabled(true, positionMs = 15_000L)
        assertEquals(60_000L, chapterEnd.target)

        // Scrub forward into chapter 2: must not trigger old chapter 1 end.
        chapterEnd.onDiscontinuity(Player.DISCONTINUITY_REASON_SEEK, positionMs = 75_000L)
        assertEquals(120_000L, chapterEnd.target)
        assertFalse(chapterEnd.reached(75_000L))

        // Scrub forward into final chapter: rearms to track duration.
        chapterEnd.onDiscontinuity(Player.DISCONTINUITY_REASON_SEEK, positionMs = 150_000L)
        assertEquals(duration, chapterEnd.target)
        assertFalse(chapterEnd.reached(150_000L))
        assertTrue(chapterEnd.reached(duration))
        assertNull(chapterEnd.target)
    }

    @Test
    fun `seek discontinuity backward across chapter boundaries rearms to earlier chapter end`() {
        val chapterEnd = AudiobookChapterEnd(chapters, duration)
        chapterEnd.setEnabled(true, positionMs = 90_000L)
        assertEquals(120_000L, chapterEnd.target)

        // Scrub backward into chapter 1: stops at chapter 1's end instead of chapter 2's.
        chapterEnd.onDiscontinuity(Player.DISCONTINUITY_REASON_SEEK, positionMs = 20_000L)
        assertEquals(60_000L, chapterEnd.target)
        assertFalse(chapterEnd.reached(59_999L))
        assertTrue(chapterEnd.reached(60_000L))
        assertNull(chapterEnd.target)
    }

    @Test
    fun `seek discontinuity onto exact chapter start targets the end of that chapter`() {
        val chapterEnd = AudiobookChapterEnd(chapters, duration)
        chapterEnd.setEnabled(true, positionMs = 10_000L)

        chapterEnd.onDiscontinuity(Player.DISCONTINUITY_REASON_SEEK, positionMs = 60_000L)
        assertEquals(120_000L, chapterEnd.target)
        assertFalse(chapterEnd.reached(60_000L))
    }

    @Test
    fun `non-seek discontinuity does not rearm chapter end`() {
        val chapterEnd = AudiobookChapterEnd(chapters, duration)
        chapterEnd.setEnabled(true, positionMs = 59_000L)
        assertEquals(60_000L, chapterEnd.target)

        chapterEnd.onDiscontinuity(Player.DISCONTINUITY_REASON_AUTO_TRANSITION, positionMs = 60_000L)
        assertEquals(60_000L, chapterEnd.target)
        assertTrue(chapterEnd.reached(60_000L))
    }

    @Test
    fun `seek discontinuity leaves chapter end disarmed when disabled`() {
        val chapterEnd = AudiobookChapterEnd(chapters, duration)
        assertNull(chapterEnd.target)

        chapterEnd.onDiscontinuity(Player.DISCONTINUITY_REASON_SEEK, positionMs = 75_000L)
        assertNull(chapterEnd.target)
        assertFalse(chapterEnd.reached(120_000L))
    }
}
