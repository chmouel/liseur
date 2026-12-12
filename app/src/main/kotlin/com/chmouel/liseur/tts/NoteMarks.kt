package com.chmouel.liseur.tts

import com.chmouel.liseur.reader.footnotes.NoteVocabulary
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * The numbers and signs a book's text points at its notes with, which
 * read aloud skips: heard in the middle of a sentence, they are noise.
 */
internal object NoteMarks {

    // A bare note mark: a number, a footnote sign, a roman numeral or one letter, maybe bracketed.
    private val MARK = Regex("""^[\[(]?(\d+|[*\u2020\u2021\u00a7]+|[ivxlc]+|[a-z])[\])]?$""", RegexOption.IGNORE_CASE)

    fun isMarkText(text: String): Boolean = MARK.matches(text.trim())

    /** Whether link [a] is a reference to a note: labelled as one, or a mark set in superscript. */
    fun isMark(a: Element): Boolean {
        if (NoteVocabulary.isNoteRef(a.attr("epub:type"), a.attr("role"))) return true
        val raised = a.closest("sup") != null || a.selectFirst("sup") != null
        return raised && isMarkText(a.text())
    }

    /**
     * [html] with the text of every note mark taken out, and of the
     * superscript holding it when that holds nothing else. Elements stay
     * where they are, so the selectors of what is read still find it on
     * the page. [html] itself when it has no mark.
     */
    fun strip(html: String): String {
        val document = Jsoup.parse(html)
        val marks = document.select("a").filter(::isMark)
        if (marks.isEmpty()) return html
        for (a in marks) {
            val target = a.closest("sup")?.takeIf { MARK.matches(it.text().trim()) } ?: a
            for (element in target.select("*")) element.textNodes().forEach { it.remove() }
        }
        document.outputSettings().prettyPrint(false)
        return document.outerHtml()
    }

}
