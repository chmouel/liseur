package com.chmouel.liseur.audiobook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class TimelineTest {
    private val first = AudioPassage("one%20two.xhtml", "Go now", 0, 6, 100, 800, 0.0,
        listOf(AudioWord(0, 2, 100, 200), AudioWord(3, 6, 400, 800)))
    private val repeated = first.copy(start = 7, end = 13, begin = 900, finish = 1500, words = emptyList())
    private val timeline = Timeline(listOf(first, repeated))

    @Test fun followsHalfOpenIntervalsAndSilenceAfterSeeks() {
        assertNull(timeline.at(99))
        assertEquals(100L, timeline.nextBoundary(99))
        assertEquals(first, timeline.at(100))
        assertNull(first.wordAt(200))
        assertEquals(400L, timeline.nextBoundary(220))
        assertNull(timeline.at(800))
        assertEquals(900L, timeline.nextBoundary(800))
        assertEquals(repeated, timeline.at(900))
        assertNull(timeline.at(1500))
        assertNull(timeline.nextBoundary(1500))
        assertEquals(first.words.last(), timeline.at(400)?.wordAt(400))
    }

    @Test fun skipsBetweenPassagesAndAcrossGaps() {
        assertEquals(100L, timeline.adjacent(0, true))
        assertEquals(900L, timeline.adjacent(100, true))
        assertEquals(100L, timeline.adjacent(850, false))
        assertEquals(900L, timeline.adjacent(850, true))
        assertEquals(100L, timeline.adjacent(950, false))
        assertNull(timeline.adjacent(1500, true))
    }

    @Test fun mapsSelectionsByResourceAndOffset() {
        assertEquals(AudioTarget(400), timeline.target("/one two.xhtml", 3, 3))
        assertEquals(AudioTarget(900), timeline.target("one%20two.xhtml", 8, 8))
        assertEquals(AudioTarget(900, true), timeline.target("one two.xhtml", 6, 6))
        assertEquals(AudioTarget(900), timeline.target("one two.xhtml", 6, 8))
        assertNull(timeline.target("other.xhtml", 0, 6))
        assertNull(timeline.target("one two.xhtml", 14, 20))
    }

    @Test fun convertsSplitTrackPositionsAtJoins() {
        val tracks = AudioTracks(listOf(0L, 500L, 1250L), 2000L)
        assertEquals(1 to 0L, tracks.position(500))
        assertEquals(0 to 499L, tracks.position(499))
        assertEquals(1250L, tracks.absolute(1, 770))
        for (ms in 0L..2000L) {
            val (index, local) = tracks.position(ms)
            assertEquals(ms, tracks.absolute(index, local))
        }
    }

    @Test fun rejectsAmbiguousOrCorruptCues() {
        assertThrows(IllegalArgumentException::class.java) { Timeline(listOf(first, first)) }
        assertThrows(IllegalArgumentException::class.java) { repeated.copy(end = 11) }
        assertThrows(IllegalArgumentException::class.java) { first.copy(words = listOf(AudioWord(3, 6, 799, 900))) }
        assertThrows(IllegalArgumentException::class.java) { AudioTracks(listOf(0, 200, 200), 500) }
    }
}
