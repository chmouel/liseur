package com.chmouel.liseur.readaloud

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningPresentationTest {
    @Test
    fun `collapse keeps read along following and restores either presentation`() = runTest {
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
        val listening = player.presentation
        assertTrue(listening.fullScreen)
        player.collapse()
        assertFalse(player.presentation.fullScreen)
        assertFalse(player.presentation.followsText)
        player.expand {
            assertTrue(player.presentation.collapsed)
            captures++
        }
        assertEquals(2, captures)
        assertEquals(listening, player.presentation)
        player.expand(listenOnly = false) { error("No page to capture") }
        assertTrue(player.presentation.followsText)
    }

    @Test
    fun `listen only opens full screen when playing and leaves the reader visible on paused restore`() = runTest {
        assertTrue(ListeningPlayerState(ListeningPresentation(listenOnly = true, collapsed = false)).presentation.fullScreen)
        val restored = ListeningPlayerState(ListeningPresentation(listenOnly = true, collapsed = true))
        assertTrue(restored.presentation.collapsed)
        assertFalse(restored.presentation.fullScreen)
        restored.expand {}
        assertTrue(restored.presentation.fullScreen)
        restored.expand(listenOnly = false) {}
        assertFalse(restored.presentation.fullScreen)
    }
}
