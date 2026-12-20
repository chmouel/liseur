package com.chmouel.liseur.audiobook

import org.junit.Assert.*
import org.junit.Test

class OverlayTextTest {
    @Test fun repeatedFragmentsShareOneQuoteBudgetAcrossDocuments() {
        val budget = OverlayQuoteBudget(5)
        fun text() = OverlayText("""<body><p id="one">hello</p></body>""".toByteArray(), budget)
        val cue = OverlayCue(0, OverlayTarget("a", "one"), OverlayClip("audio", 0, 100000), 0, 100)
        val document = text()
        val first = requireNotNull(document.passage(cue, "a"))
        val repeat = requireNotNull(document.passage(cue.copy(begin = 100, finish = 200), "a"))
        assertSame(first.quote, repeat.quote)
        assertNull(text().passage(cue, "b"))
    }

    @Test fun exactTargetsAndRevisits() {
        val text = OverlayText("""<body><p id="a">é <span id="b">日😀</span></p><p id="c">日😀</p><p id="b">wrong</p></body>""".toByteArray())
        fun passage(i: Int, id: String, path: String = "one") = text.passage(
            OverlayCue(i, OverlayTarget(path, id), OverlayClip("audio", 0, 100000), i * 100L, i * 100L + 100), path)
        val timeline = Timeline.overlay(listOfNotNull(
            passage(0, "a"), passage(1, "b"), passage(2, "c", "two"), passage(3, "b"), passage(4, "missing"),
        ), listOf("/intro", "%6Fne", "two"))
        assertEquals(3, timeline.at(100)?.start)
        assertEquals("日😀", timeline.at(100)?.quote)
        assertEquals(AudioTarget(0, true), timeline.target("intro", 0, 3))
        assertEquals(AudioTarget(0), timeline.target("one", 3, 5))
        assertEquals(AudioTarget(300), timeline.target("one", 3, 5, 210))
        assertNull(timeline.at(410))
        assertTrue(text.hasGaps(timeline.passages))
        val full = OverlayText("""<body><p id="a">עִבְרִית</p></body>""".toByteArray())
        val cue = OverlayCue(0, OverlayTarget("one", "a"), OverlayClip("audio", 0, 100000), 0, 100)
        assertFalse(full.hasGaps(listOfNotNull(full.passage(cue, "one"))))
    }
}
