package com.chmouel.liseur.tts

import com.chmouel.liseur.reader.footnotes.NoteVocabulary
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.readium.r2.shared.publication.Locator

/** Locates speech in the original resource and removes only text known to be silent. */
internal class SpokenText(html: String) {
    private val document = Jsoup.parse(html)
    private val notesResource: Boolean
    private data class Block(val flat: String, val offsets: List<Int>, val excluded: List<Boolean>)
    private val blocks = java.util.concurrent.ConcurrentHashMap<String, Block>()

    init {
        val body = document.body()
        val total = body.text().length
        val noteCount = body.select("*").filter { isNoteBody(it) || isNotesContainer(it) }
            .filter { element -> element.parents().none { isNoteBody(it) || isNotesContainer(it) } }
            .sumOf { it.text().length }
        notesResource = total > 0 && noteCount * 2 >= total
    }

    fun resolve(text: String, locator: Locator): String {
        val selector = locator.locations.otherLocations["cssSelector"] as? String ?: return text
        val block = blocks[selector] ?: buildBlock(selector)?.also { blocks.putIfAbsent(selector, it) } ?: return text
        val (flat, offsets, excluded) = block
        val target = flatten(text).first
        if (target.isBlank()) return text
        val starts = flat.indices.filter { flat.regionMatches(it, target, 0, target.length) }
        val highlight = locator.text.highlight?.let { flatten(it).first }.orEmpty()
        val highlighted = if (highlight.length > target.length && target in highlight) {
            val spans = flat.indices.filter { flat.regionMatches(it, highlight, 0, highlight.length) }
            starts.filter { start -> spans.any { start >= it && start + target.length <= it + highlight.length } }
                .ifEmpty { starts }
        } else starts
        val before = locator.text.before?.let { flatten(it).first }
        val matching = highlighted.filter { start ->
            before.isNullOrBlank() || flat.substring(0, start).trimEnd().endsWith(before.trim())
        }
        val exact = matching.filter { start -> before != null && flat.substring(0, start).trimEnd() == before.trim() }
        val placed = when {
            exact.size == 1 -> exact
            matching.size == 1 -> matching
            highlighted.size == 1 -> highlighted
            else -> return text
        }
        val start = placed.single()
        val spoken = StringBuilder()
        for (index in start until start + target.length) {
            if (!excluded[offsets[index]]) spoken.append(flat[index])
        }
        return spoken.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun buildBlock(selector: String): Block? {
        val element = try { document.select(selector).singleOrNull() } catch (_: IllegalArgumentException) { null } ?: return null
        val raw = StringBuilder()
        val excluded = ArrayList<Boolean>()
        fun append(node: Node, skip: Boolean) {
            if (node is TextNode) {
                val value = node.getWholeText()
                // Readium omits whitespace-only nodes before joining its text runs.
                if (value.isBlank()) return
                raw.append(value)
                repeat(value.length) { excluded.add(skip) }
                return
            }
            if (node !is Element) return
            val hidden = skip || isExcluded(node)
            if (node.tagName() == "br") {
                raw.append(' ')
                excluded.add(hidden)
            }
            node.childNodes().forEach { append(it, hidden) }
        }
        append(element, element.parents().any(::isExcluded))
        val (flat, offsets) = flatten(raw.toString())
        return Block(flat, offsets, excluded)
    }

    private fun isExcluded(element: Element): Boolean {
        if (element.tagName() in setOf("rt", "rp", "rtc")) return true
        if (element.hasAttr("hidden") || element.attr("aria-hidden").equals("true", true)) return true
        if (Regex("(?:^|;)\\s*display\\s*:\\s*none\\b", RegexOption.IGNORE_CASE).containsMatchIn(element.attr("style"))) return true
        if (NoteVocabulary.isNoteRef(element.attr("epub:type"), element.attr("role"))) return true
        if (element.tagName() == "a" && NoteMarks.isMark(element)) return true
        if (element.tagName() == "sup" && element.select("a").any(NoteMarks::isMark) &&
            NoteMarks.isMarkText(element.text())) return true
        return !notesResource && isNoteBody(element)
    }

    private fun isNoteBody(element: Element): Boolean =
        NoteVocabulary.isNote(element.attr("epub:type"), element.attr("role"), "")

    private fun isNotesContainer(element: Element): Boolean =
        element.attr("epub:type").split(Regex("\\s+")).any { it.substringAfterLast(':') in setOf("footnotes", "endnotes", "rearnotes") } ||
            element.attr("role").split(Regex("\\s+")).any { it.substringAfterLast(':') == "doc-endnotes" }

    private fun flatten(value: String): Pair<String, List<Int>> {
        val result = StringBuilder()
        val offsets = ArrayList<Int>()
        value.forEachIndexed { index, char ->
            if (char == '\u200B' || char == '\u00AD') return@forEachIndexed
            if (char.isWhitespace()) {
                if (result.isNotEmpty() && result.last() != ' ') {
                    result.append(' ')
                    offsets.add(index)
                }
            } else {
                result.append(char)
                offsets.add(index)
            }
        }
        if (result.lastOrNull() == ' ') {
            result.deleteCharAt(result.lastIndex)
            offsets.removeAt(offsets.lastIndex)
        }
        return result.toString() to offsets
    }
}
