package com.chmouel.liseur.readaloud

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningPresentationTest {
    @Test
    fun `collapse from full returns read-along sessions to mini following text and expands to expanded`() = runTest {
        val player = ListeningPlayerState()
        val reading = player.presentation
        player.collapse()
        assertTrue(player.presentation.collapsed)
        assertTrue(player.presentation.followsText)
        player.expand { error("Read along keeps the page") }
        assertEquals(reading, player.presentation)

        var captures = 0
        player.expand(listenOnly = true) {
            assertEquals(reading, player.presentation)
            captures++
        }
        player.presentation = player.presentation.copy(wholeBook = true)
        assertTrue(player.presentation.fullScreen)
        player.collapse()
        assertFalse(player.presentation.fullScreen)
        assertTrue(player.presentation.collapsed)
        assertTrue(player.presentation.followsText)
        player.expand { error("Expanding to the middle player keeps the page") }
        assertEquals(1, captures)
        assertEquals(reading.copy(wholeBook = true), player.presentation)
        assertEquals(PlayerSize.EXPANDED, player.presentation.size)
        assertTrue(player.presentation.followsText)
    }

    @Test
    fun `forced listen-only keeps listen only across collapse and expands back to full screen`() = runTest {
        var captures = 0
        val player = ListeningPlayerState(
            initial = ListeningPresentation(listenOnly = true, collapsed = false),
            forceListenOnly = { true },
        )
        assertTrue(player.presentation.fullScreen)
        player.presentation = player.presentation.copy(wholeBook = true)
        val listening = player.presentation
        player.collapse()
        assertTrue(player.presentation.collapsed)
        assertFalse(player.presentation.fullScreen)
        assertFalse(player.presentation.followsText)
        player.expand {
            assertTrue(player.presentation.collapsed)
            captures++
        }
        assertEquals(1, captures)
        assertEquals(listening, player.presentation)
        assertTrue(player.presentation.fullScreen)
        player.expand(listenOnly = false) { error("No page to capture") }
        assertFalse(player.presentation.fullScreen)
        player.collapse()
        assertFalse(player.presentation.followsText)
        player.expand { captures++ }
        assertEquals(2, captures)
        assertTrue(player.presentation.fullScreen)
    }

    @Test
    fun `a remembered size opens in that size and listen-only forces listen only`() {
        for (size in PlayerSize.entries) {
            assertEquals(size, size.opening().size)
        }
        assertTrue(PlayerSize.MINI.opening().collapsed)
        assertTrue(PlayerSize.MINI.opening().followsText)
        assertFalse(PlayerSize.EXPANDED.opening().collapsed)
        assertTrue(PlayerSize.EXPANDED.opening().followsText)
        assertTrue(PlayerSize.FULL.opening().fullScreen)

        assertTrue(PlayerSize.EXPANDED.opening(listenOnly = true).fullScreen)
        assertTrue(PlayerSize.FULL.opening(listenOnly = true).fullScreen)
        val mini = PlayerSize.MINI.opening(listenOnly = true)
        assertTrue(mini.collapsed)
        assertFalse(mini.followsText)
    }

    @Test
    fun `only the listener's own collapse and expand are remembered`() = runTest {
        val sizes = mutableListOf<PlayerSize>()
        val player = ListeningPlayerState(onResized = sizes::add)
        player.presentation = player.presentation.copy(listenOnly = true, wholeBook = true)
        player.presentation = ListeningPresentation(collapsed = true)
        assertEquals(emptyList<PlayerSize>(), sizes)

        player.expand {}
        player.expand(listenOnly = true) {}
        player.collapse()
        player.expand {}
        assertEquals(listOf(PlayerSize.EXPANDED, PlayerSize.FULL, PlayerSize.MINI, PlayerSize.EXPANDED), sizes)
    }

    @Test
    fun `mini time mode cycles all modes with chapters and only chapter modes without`() {
        assertEquals(MiniTimeMode.ElapsedChapter, MiniTimeMode.RemainingChapter.next(hasChapters = true))
        assertEquals(MiniTimeMode.RemainingBook, MiniTimeMode.ElapsedChapter.next(hasChapters = true))
        assertEquals(MiniTimeMode.ElapsedBook, MiniTimeMode.RemainingBook.next(hasChapters = true))
        assertEquals(MiniTimeMode.RemainingChapter, MiniTimeMode.ElapsedBook.next(hasChapters = true))

        assertEquals(MiniTimeMode.ElapsedChapter, MiniTimeMode.RemainingChapter.next(hasChapters = false))
        assertEquals(MiniTimeMode.RemainingChapter, MiniTimeMode.ElapsedChapter.next(hasChapters = false))
        assertEquals(MiniTimeMode.ElapsedChapter, MiniTimeMode.RemainingBook.next(hasChapters = false))
        assertEquals(MiniTimeMode.RemainingChapter, MiniTimeMode.ElapsedBook.next(hasChapters = false))
    }

    @Test
    fun `mini time mode effective normalizes book modes when there are no chapters`() {
        for (mode in MiniTimeMode.entries) {
            assertEquals(mode, mode.effective(hasChapters = true))
        }
        assertEquals(MiniTimeMode.RemainingChapter, MiniTimeMode.RemainingChapter.effective(hasChapters = false))
        assertEquals(MiniTimeMode.ElapsedChapter, MiniTimeMode.ElapsedChapter.effective(hasChapters = false))
        assertEquals(MiniTimeMode.RemainingChapter, MiniTimeMode.RemainingBook.effective(hasChapters = false))
        assertEquals(MiniTimeMode.ElapsedChapter, MiniTimeMode.ElapsedBook.effective(hasChapters = false))

        assertFalse(MiniTimeMode.RemainingChapter.isBook)
        assertFalse(MiniTimeMode.ElapsedChapter.isBook)
        assertTrue(MiniTimeMode.RemainingBook.isBook)
        assertTrue(MiniTimeMode.ElapsedBook.isBook)
    }

    @Test
    fun `mini time mode survives collapse and expand within a session`() = runTest {
        val player = ListeningPlayerState()
        player.presentation = player.presentation.copy(miniTimeMode = MiniTimeMode.RemainingBook)
        player.collapse()
        assertEquals(MiniTimeMode.RemainingBook, player.presentation.miniTimeMode)
        player.expand(listenOnly = true) {}
        assertEquals(MiniTimeMode.RemainingBook, player.presentation.miniTimeMode)
        player.collapse()
        assertEquals(MiniTimeMode.RemainingBook, player.presentation.miniTimeMode)
    }
}
