package com.chmouel.liseur.audiobook

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import org.jsoup.select.NodeVisitor

/** Shared across all XHTML documents of one recording. Unmapped clips still play. */
internal class OverlayQuoteBudget(private var remaining: Int = 4 * 1024 * 1024) {
    fun reserve(length: Int): Boolean {
        if (length > remaining) return false
        remaining -= length
        return true
    }
}

/** Raw UTF-16 offsets match Range.toString() in the reader, including whitespace and notes. */
internal class OverlayText(bytes: ByteArray, private val budget: OverlayQuoteBudget = OverlayQuoteBudget()) {
    private val quotes = mutableMapOf<String, String>()
    private val text = StringBuilder()
    private val ranges = mutableMapOf<String, IntRange>()

    init {
        val document = Jsoup.parse(bytes.inputStream(), null, "", Parser.xmlParser())
        val active = mutableMapOf<String, Element>()
        val body = document.getAllElements().firstOrNull { it.tagName().substringAfter(':') == "body" }
        body?.traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                if (node is TextNode) text.append(node.wholeText.replace("\r\n", "\n").replace('\r', '\n'))
                if (node is Element && node.id().isNotEmpty() && node.id() !in ranges) {
                    active[node.id()] = node
                    ranges[node.id()] = text.length..text.length
                }
            }

            override fun tail(node: Node, depth: Int) {
                if (node is Element && active[node.id()] === node) {
                    active.remove(node.id())
                    ranges[node.id()] = ranges.getValue(node.id()).first until text.length
                }
            }
        })
    }

    fun hasGaps(passages: List<AudioPassage>): Boolean {
        var covered = 0
        for (cue in passages.sortedBy { it.start }) {
            if ((covered until cue.start).any { text[it].isLetterOrDigit() }) return true
            covered = maxOf(covered, cue.end)
        }
        return (covered until text.length).any { text[it].isLetterOrDigit() }
    }

    fun passage(cue: OverlayCue, href: String): AudioPassage? {
        val id = cue.target?.fragment?.takeIf { it.length <= 1024 } ?: return null
        val range = ranges[id] ?: return null
        val quote = quotes.getOrPut(id) {
            if (!budget.reserve(range.last + 1 - range.first)) return null
            text.substring(range).takeUnless { it.isBlank() }.orEmpty()
        }
        if (quote.isEmpty()) return null
        return AudioPassage(href, quote, range.first, range.last + 1, cue.begin, cue.finish,
            range.first.toDouble() / text.length, fragment = id)
    }
}
