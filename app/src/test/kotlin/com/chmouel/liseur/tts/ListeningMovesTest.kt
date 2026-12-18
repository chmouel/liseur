package com.chmouel.liseur.tts

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ListeningMovesTest {
    @Test
    fun `only the first resume after a long uninterrupted pause rewinds`() = runTest {
        val moves = ListeningMoves(this) { testScheduler.currentTime }
        assertFalse(moves.shouldRewind())
        moves.paused()
        advanceTimeBy(59_999)
        assertFalse(moves.shouldRewind())
        moves.paused()
        advanceTimeBy(60_000)
        assertTrue(moves.shouldRewind())
        // Cancelling the resource check leaves the pause in place until playback actually moves.
        assertTrue(moves.shouldRewind())
        moves.moved()
        assertFalse(moves.shouldRewind())
        moves.paused()
        advanceTimeBy(70_000)
        moves.moved()
        assertFalse(moves.shouldRewind())
    }

    @Test
    fun `undo uses only the newest target and expires independently of a later pause`() = runTest {
        val moves = ListeningMoves(this) { testScheduler.currentTime }
        val landed = mutableListOf<Int>()
        moves.offer { landed.add(1) }
        advanceTimeBy(8000)
        moves.offer { landed.add(2) }
        advanceTimeBy(3000)
        assertTrue(moves.canUndo.value)
        moves.undo()
        moves.undo()
        assertEquals(listOf(2), landed)
        moves.offer { landed.add(3) }
        moves.paused()
        advanceTimeBy(60_000)
        moves.undo()
        assertFalse(moves.canUndo.value)
        assertEquals(listOf(2), landed)
        assertTrue(moves.shouldRewind())
    }
}
