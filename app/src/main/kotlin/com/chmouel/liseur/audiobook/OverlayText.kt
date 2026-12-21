package com.chmouel.liseur.audiobook

import java.text.BreakIterator
import java.util.Locale
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import org.jsoup.select.NodeVisitor

// Jsoup's XML parser does not mark XHTML tags as block elements.
private val blockTags = setOf(
    "p", "li", "div", "h1", "h2", "h3", "h4", "h5", "h6", "br", "section", "article", "aside",
    "blockquote", "pre", "dt", "dd", "td", "th", "figcaption", "header", "footer", "figure", "hr",
)

// Narration may skip notes, so they never count as unspoken text.
private val noteTypes = setOf("note", "footnote", "footnotes", "endnote", "endnotes", "rearnote", "rearnotes")

private fun Element.isNote() =
    "${attr("epub:type")} ${attr("role")}".split(' ', '\t', '\n', '\r').any { it.removePrefix("doc-") in noteTypes }

/** Shared across all XHTML documents of one recording. Unmapped clips still play. */
internal class OverlayQuoteBudget(private var remaining: Int = 4 * 1024 * 1024) {
    private var context = remaining
    var spent = false
        private set

    fun reserve(length: Int): Boolean {
        if (length > remaining) {
            spent = true
            return false
        }
        remaining -= length
        return true
    }

    // Sentence excerpts must never consume the budget for later publisher targets.
    fun reserveContext(length: Int): Boolean {
        if (length > context) return false
        context -= length
        return true
    }
}

/** Raw UTF-16 offsets match Range.toString() in the reader, including whitespace and notes. */
internal class OverlayText(
    bytes: ByteArray,
    private val budget: OverlayQuoteBudget = OverlayQuoteBudget(),
    language: Locale = Locale.ROOT,
) {
    private class Target(val start: Int, val block: Int) {
        var end = start
        var quote: String? = null
        var word = false
    }

    private val text = StringBuilder()
    private val targets = mutableMapOf<String, Target>()
    private val notes = mutableListOf<IntRange>()
    private val words: BreakIterator
    private val sentences: BreakIterator

    init {
        val document = Jsoup.parse(bytes.inputStream(), null, "", Parser.xmlParser())
        val html = document.selectFirst("html")
        val locale = html?.attr("xml:lang")?.ifBlank { html.attr("lang") }
            ?.takeIf { it.isNotBlank() }?.let(Locale::forLanguageTag) ?: language
        words = BreakIterator.getWordInstance(locale)
        sentences = BreakIterator.getSentenceInstance(locale)
        val active = mutableMapOf<String, Element>()
        var block = 0
        var note: Element? = null
        var noteStart = 0
        val body = document.getAllElements().firstOrNull { it.tagName().substringAfter(':') == "body" }
        body?.traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                if (node is TextNode) text.append(node.wholeText.replace("\r\n", "\n").replace('\r', '\n'))
                if (node !is Element) return
                if (node.normalName().substringAfter(':') in blockTags) block++
                if (note == null && node.isNote()) {
                    note = node
                    noteStart = text.length
                }
                if (node.id().isNotEmpty() && node.id() !in targets) {
                    active[node.id()] = node
                    targets[node.id()] = Target(text.length, block)
                }
            }

            override fun tail(node: Node, depth: Int) {
                if (node !is Element) return
                if (node.normalName().substringAfter(':') in blockTags) block++
                if (note === node) {
                    notes += noteStart until text.length
                    note = null
                }
                if (active[node.id()] === node) {
                    active.remove(node.id())
                    targets.getValue(node.id()).end = text.length
                }
            }
        })
    }

    private fun isWord(quote: String): Boolean {
        words.setText(quote)
        var found = false
        var start = words.first()
        var end = words.next()
        while (end != BreakIterator.DONE) {
            if ((start until end).any { Character.isLetterOrDigit(quote.codePointAt(it)) }) {
                if (found) return false
                found = true
            }
            start = end
            end = words.next()
        }
        return found
    }

    /** Letters and digits outside notes that none of [passages] covers. */
    fun unspoken(passages: List<AudioPassage>): Int {
        val sorted = passages.sortedBy { it.start }
        var next = 0
        var covered = 0
        var note = 0
        var count = 0
        for (i in text.indices) {
            while (note < notes.size && notes[note].last < i) note++
            if (note < notes.size && i >= notes[note].first) continue
            while (next < sorted.size && sorted[next].start <= i) covered = maxOf(covered, sorted[next++].end)
            if (i >= covered && Character.isLetterOrDigit(text.codePointAt(i))) count++
        }
        return count
    }

    fun letters() = unspoken(emptyList())

    fun passage(cue: OverlayCue, href: String): AudioPassage? {
        val id = cue.target?.fragment?.takeIf { it.length <= 1024 } ?: return null
        val target = targets[id] ?: return null
        if (target.quote == null) {
            if (!budget.reserve(target.end - target.start)) return null
            val quote = text.substring(target.start, target.end)
            target.quote = quote.takeUnless { it.isBlank() }.orEmpty()
            target.word = isWord(quote)
        }
        val quote = target.quote?.takeIf { it.isNotEmpty() } ?: return null
        return AudioPassage(href, quote, target.start, target.end, cue.begin, cue.finish,
            target.start.toDouble() / text.length, fragment = id)
    }

    private fun wordRunEnd(cues: List<AudioPassage>, start: Int): Int {
        val first = cues[start]
        val target = targets[first.fragment]?.takeIf { it.word } ?: return start + 1
        var limit = start + 1
        while (limit < cues.size) {
            val prev = cues[limit - 1]
            val next = cues[limit]
            val candidate = targets[next.fragment] ?: break
            if (!candidate.word || candidate.block != target.block || prev.finish != next.begin ||
                prev.end > next.start || next.end - first.start > 8192 ||
                (prev.end until next.start).any { Character.isLetterOrDigit(text.codePointAt(it)) }
            ) break
            limit++
        }
        return limit
    }

    // Sentence boundaries only define the surrounding highlight. Every word
    // keeps its own SMIL interval and ID. A lone cue could also be a heading.
    fun groupWords(cues: List<AudioPassage>): List<AudioPassage> = buildList {
        var i = 0
        while (i < cues.size) {
            val first = cues[i]
            val limit = wordRunEnd(cues, i)
            if (limit == i + 1) {
                add(first)
                i++
                continue
            }
            // Pretty-printed XHTML often has a line break between every word.
            sentences.setText(text.substring(first.start, cues[limit - 1].end).replace('\n', ' '))
            var boundary = sentences.next()
            while (i < limit) {
                val from = i
                val head = cues[i++]
                while (boundary != BreakIterator.DONE && first.start + boundary <= head.start) boundary = sentences.next()
                while (i < limit && (boundary == BreakIterator.DONE || cues[i].start < first.start + boundary)) i++
                val tail = cues[i - 1]
                if (head === tail || !budget.reserveContext(tail.end - head.start)) {
                    addAll(cues.subList(from, i))
                } else {
                    add(head.copy(
                        quote = text.substring(head.start, tail.end), end = tail.end, finish = tail.finish,
                        words = cues.subList(from, i).map {
                            AudioWord(it.start, it.end, it.begin, it.finish, it.fragment, it.progression)
                        },
                    ))
                }
            }
        }
    }
}
