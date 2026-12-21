package com.chmouel.liseur.audiobook

import com.chmouel.liseur.tts.locatorQuote
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OverlayTextTest {
    @Test fun wordClipsKeepPublisherTargetsAndGiveWayToSentenceTiming() = runBlocking {
        val text = OverlayText("""
            <html xml:lang="en"><body><p><span id="a">Call</span>
                <span id="b"><i>me</i></span>
                <span id="c">Ishmael.</span>
                <span id="d">Some years ago…</span></p></body></html>
        """.trimIndent().toByteArray())
        val clips = listOf("29.268", "29.441", "29.640", "30.397", "44.783")
        val xml = clips.zipWithNext().mapIndexed { i, (from, to) ->
            """<par><text src="book#${'a' + i}"/><audio src="story.mp3" clipBegin="$from" clipEnd="$to"/></par>"""
        }.joinToString("", "<body>", "</body>")
        val schedule = requireNotNull(compileOverlays(mapOf("book" to "mo"), { xml.toByteArray() }, { true }, { 50_000_000L }))
        val mapped = schedule.cues.map { requireNotNull(text.passage(it, "book")) }
        assertEquals(0, text.unspoken(mapped))
        val timeline = Timeline.overlay(text.groupWords(mapped), listOf("book"))
        assertEquals(2, timeline.passages.size)
        val sentence = timeline.passages.first()
        assertEquals(listOf("a", "b", "c"), sentence.words.map { it.fragment })
        assertEquals("a", sentence.wordAt(172)?.fragment)
        assertEquals(173L, timeline.nextBoundary(0))
        val middle = requireNotNull(sentence.wordAt(173))
        assertEquals("me", sentence.locatorQuote(middle))
        assertEquals(mapped[1].progression, middle.progression)
        assertEquals(AudioTarget(173), timeline.target("book", middle.start, middle.end - 1))
        assertEquals(AudioTarget(173, true), timeline.target("book", middle.start - 1, middle.start - 1))
        assertEquals("c", sentence.wordAt(372)?.fragment)
        assertEquals(1129L, timeline.adjacent(173, true))
        assertTrue(timeline.at(1129)!!.words.isEmpty())
    }

    @Test fun groupingRespectsSentenceBreaksRevisitsGapsAndBlocks() {
        val text = OverlayText("""
            <body><p><span id="a">Café</span> <span id="b">ici.</span> <span id="c">Hello</span>
            <span id="d">there</span></p><p><span id="e">Again</span> skipped <span id="f">end</span></p></body>
        """.trimIndent().toByteArray())
        val cues = listOf("a", "b", "c", "d", "e", "f", "a", "b", "c", "missing", "d").mapIndexedNotNull { i, id ->
            text.passage(OverlayCue(i, OverlayTarget("book", id), OverlayClip("audio", 0, 100000),
                i * 100L, i * 100L + 100), "book")
        }
        val timeline = Timeline.overlay(text.groupWords(cues), listOf("book"))
        assertEquals(listOf("ab", "cd", "", "", "ab", "", ""), timeline.passages.map { cue ->
            cue.words.joinToString("") { it.fragment!! }
        })
        assertEquals(listOf("e", "f", "c", "d"), timeline.passages.filter { it.words.isEmpty() }.map { it.fragment })
        val b = cues[1].start
        assertEquals(AudioTarget(100), timeline.target("book", b, b))
        assertEquals(AudioTarget(700), timeline.target("book", b, b, 300))
        assertEquals(AudioTarget(100), timeline.target("book", b, b, 900))
        assertNull(timeline.at(925))
    }

    @Test fun standaloneHeadingsAndOneWordSentencesKeepPassageHighlighting() {
        val text = OverlayText("""<body><h1 id="h">Loomings</h1><p><span id="a">No.</span> <span id="b">Yes!</span></p></body>""".toByteArray())
        val cues = listOf("h", "a", "b").mapIndexed { i, id ->
            requireNotNull(text.passage(OverlayCue(i, OverlayTarget("book", id), OverlayClip("audio", 0, 100000),
                i * 100L, i * 100L + 100), "book"))
        }
        val grouped = text.groupWords(cues)
        assertEquals(cues, grouped)
        assertTrue(grouped.all { it.words.isEmpty() })
    }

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
        assertEquals(5, text.unspoken(timeline.passages))
        val full = OverlayText("""<body><p id="a">עִבְרִית</p></body>""".toByteArray())
        val cue = OverlayCue(0, OverlayTarget("one", "a"), OverlayClip("audio", 0, 100000), 0, 100)
        assertEquals(0, full.unspoken(listOfNotNull(full.passage(cue, "one"))))
    }

    @Test fun notesNeverCountAsUnspoken() {
        val text = OverlayText("""
            <body><p id="a">Call me Ishmael.<a epub:type="noteref">1</a></p><p>Unspoken.</p>
            <aside epub:type="footnote"><p>A whale of a note.</p></aside><div role="doc-endnotes">Later.</div></body>
        """.trimIndent().toByteArray())
        val cue = OverlayCue(0, OverlayTarget("book", "a"), OverlayClip("audio", 0, 100000), 0, 100)
        assertEquals(22, text.letters())
        assertEquals(8, text.unspoken(listOfNotNull(text.passage(cue, "book"))))
    }
}
