package com.chmouel.liseur.reader.chrome

import androidx.compose.ui.unit.IntRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderSidePaneTest {

    @Test
    fun `compact phone width 411dp disables side pane`() {
        val metrics = resolveReaderSidePane(windowWidthDp = 411f)
        assertFalse(metrics.enabled)
        assertEquals(411f, metrics.paneWidthDp, 0.01f)
    }

    @Test
    fun `narrow medium width 578dp disables side pane`() {
        val metrics = resolveReaderSidePane(windowWidthDp = 578f)
        assertFalse(metrics.enabled)
        assertEquals(578f, metrics.paneWidthDp, 0.01f)
    }

    @Test
    fun `760dp window enables side pane capped by 44 percent fraction`() {
        val metrics = resolveReaderSidePane(windowWidthDp = 760f)
        assertTrue(metrics.enabled)
        assertEquals(334.4f, metrics.paneWidthDp, 0.01f)
    }

    @Test
    fun `960dp window enables side pane capped at 380dp`() {
        val metrics = resolveReaderSidePane(windowWidthDp = 960f)
        assertTrue(metrics.enabled)
        assertEquals(SIDE_PANE_WIDTH_DP, metrics.paneWidthDp, 0.01f)
    }

    @Test
    fun `Book posture sizes side pane to right leaf width`() {
        val book = ReaderFoldPosture.Book(
            hingeBoundsPx = IntRect(880, 0, 920, 2200),
            isHalfOpened = true,
        )
        val metrics = resolveReaderSidePane(
            windowWidthDp = 900f,
            foldPosture = book,
            density = 2f,
        )
        assertTrue(metrics.enabled)
        assertEquals(440f, metrics.paneWidthDp, 0.01f)
    }

    @Test
    fun `Book posture falls back to full screen when the right leaf is too narrow`() {
        val book = ReaderFoldPosture.Book(
            hingeBoundsPx = IntRect(1400, 0, 1440, 2200),
            isHalfOpened = true,
        )
        val metrics = resolveReaderSidePane(
            windowWidthDp = 800f,
            foldPosture = book,
            density = 2f,
        )
        assertFalse(metrics.enabled)
        assertEquals(800f, metrics.paneWidthDp, 0.01f)
    }

    @Test
    fun `Book posture with non-positive density falls through to window width rule`() {
        val book = ReaderFoldPosture.Book(
            hingeBoundsPx = IntRect(880, 0, 920, 2200),
            isHalfOpened = true,
        )
        val wideFallback = resolveReaderSidePane(
            windowWidthDp = 760f,
            foldPosture = book,
            density = 0f,
        )
        assertTrue(wideFallback.enabled)
        assertEquals(334.4f, wideFallback.paneWidthDp, 0.01f)

        val compactFallback = resolveReaderSidePane(
            windowWidthDp = 500f,
            foldPosture = book,
            density = -1f,
        )
        assertFalse(compactFallback.enabled)
        assertEquals(500f, compactFallback.paneWidthDp, 0.01f)
    }

    @Test
    fun `touch blocking follows the measured pane edge on either side`() {
        val rightPane = ReaderSidePaneBounds(left = 620f, right = 1080f)
        assertTrue(rightPane.contains(620f))
        assertTrue(rightPane.contains(1079f))
        assertFalse(rightPane.contains(619f))
        assertFalse(rightPane.contains(1080f))

        val leftPane = ReaderSidePaneBounds(left = 0f, right = 380f)
        assertTrue(leftPane.contains(0f))
        assertTrue(leftPane.contains(379f))
        assertFalse(leftPane.contains(380f))
        assertFalse(leftPane.contains(1080f))
    }
}
