package com.chmouel.liseur.tts

import org.jsoup.Jsoup
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteMarksTest {
    private fun link(body: String) = checkNotNull(Jsoup.parse("<html><body>$body</body></html>").selectFirst("a"))

    @Test
    fun `recognizes marks labelled as note references`() {
        assertTrue(NoteMarks.isMark(link("""<p>procession.<a href="#n1" epub:type="noteref">1</a> Grant it</p>""")))
        assertTrue(NoteMarks.isMark(link("""<p>a<a href="#n2" role="doc-noteref">2</a> b</p>""")))
    }

    @Test
    fun `recognizes bare superscript links as marks`() {
        assertTrue(NoteMarks.isMark(link("""<p>text<sup>[<a href="#n3">3</a>]</sup> more</p>""")))
        assertTrue(NoteMarks.isMark(link("""<p>text<a href="#n4"><sup>*</sup></a> more</p>""")))
    }

    @Test
    fun `rejects links that are not note marks`() {
        assertFalse(NoteMarks.isMark(link("""<p>E = mc<sup>2</sup>, see <a href="#c2">chapter two</a></p>""")))
        assertFalse(NoteMarks.isMark(link("""<p>see <sup><a href="#c2">chapter two</a></sup></p>""")))
        assertFalse(NoteMarks.isMark(link("""<p>item <a href="#n1">1</a></p>""")))
    }

    @Test
    fun `matches only bare note mark text`() {
        assertTrue(NoteMarks.isMarkText("1"))
        assertTrue(NoteMarks.isMarkText("[3]"))
        assertTrue(NoteMarks.isMarkText(" (12) "))
        assertTrue(NoteMarks.isMarkText("*"))
        assertTrue(NoteMarks.isMarkText("\u2020"))
        assertTrue(NoteMarks.isMarkText("iv"))
        assertTrue(NoteMarks.isMarkText("a"))
        assertFalse(NoteMarks.isMarkText("chapter two"))
        assertFalse(NoteMarks.isMarkText("note"))
        assertFalse(NoteMarks.isMarkText(""))
    }
}
