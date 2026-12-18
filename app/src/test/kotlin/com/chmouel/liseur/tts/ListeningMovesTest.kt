package com.chmouel.liseur.tts

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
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
        // A repeated pause while already paused preserves the original timestamp.
        moves.paused()
        advanceTimeBy(1)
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

    @Test
    fun `undo stays available through 9999 ms and expires at 10000 ms`() = runTest {
        val moves = ListeningMoves(this) { testScheduler.currentTime }
        val landed = mutableListOf<Int>()

        moves.offer { landed.add(1) }
        advanceTimeBy(9_999)
        runCurrent()
        assertTrue(moves.canUndo.value)
        moves.undo()
        assertEquals(listOf(1), landed)

        moves.offer { landed.add(2) }
        advanceTimeBy(10_000)
        runCurrent()
        assertFalse(moves.canUndo.value)
        moves.undo()
        assertEquals(listOf(1), landed)
    }

    @Test
    fun `refresh expires undo after elapsed time passes during device sleep`() = runTest {
        var elapsed = 0L
        val moves = ListeningMoves(this) { elapsed }
        val landed = mutableListOf<Int>()

        moves.offer { landed.add(1) }
        elapsed = 10_000
        moves.refresh()
        assertFalse(moves.canUndo.value)
        moves.undo()
        assertEquals(emptyList<Int>(), landed)
    }

    @Test
    fun `undo checks elapsed deadline even before availability refreshes`() = runTest {
        var elapsed = 0L
        val moves = ListeningMoves(this) { elapsed }
        val landed = mutableListOf<Int>()

        moves.offer { landed.add(1) }
        elapsed = 10_001
        moves.undo()
        assertFalse(moves.canUndo.value)
        assertEquals(emptyList<Int>(), landed)
    }

    @Test
    fun `clear drops both rewind state and pending undo`() = runTest {
        val moves = ListeningMoves(this) { testScheduler.currentTime }
        val landed = mutableListOf<Int>()

        moves.paused()
        moves.offer { landed.add(1) }
        advanceTimeBy(60_000)
        assertTrue(moves.shouldRewind())

        moves.offer { landed.add(2) }
        assertTrue(moves.canUndo.value)

        moves.clear()
        assertFalse(moves.shouldRewind())
        assertFalse(moves.canUndo.value)
        moves.undo()
        assertEquals(emptyList<Int>(), landed)
    }
}
