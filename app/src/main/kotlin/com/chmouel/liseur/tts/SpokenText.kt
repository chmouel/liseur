package com.chmouel.liseur.tts

import com.chmouel.liseur.reader.footnotes.NoteVocabulary
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.readium.r2.shared.publication.Locator
import java.util.IdentityHashMap

/** Locates speech in the original resource and removes only text known to be silent. */
internal class SpokenText(html: String) {
    private val document = Jsoup.parse(html)
    private val notesResource: Boolean
    private val resourceFlat: String
    private data class Prefix(val length: Int, val trailingSpace: Boolean)
    private val prefixes = IdentityHashMap<Element, Prefix>()
    private data class Block(
        val flat: String,
        val excluded: List<Boolean>,
        val precedingEnd: Int,
        val precedingEndsWithSpace: Boolean,
        val leadingSpace: Boolean,
    )
    private val blocks = java.util.concurrent.ConcurrentHashMap<String, Block>()

    init {
        val body = document.body()
        val total = body.text().length
        val noteCount = body.select("*").filter { isNoteBody(it) || isNotesContainer(it) }
            .filter { element -> element.parents().none { isNoteBody(it) || isNotesContainer(it) } }
            .sumOf { it.text().length }
        notesResource = total > 0 && noteCount * 2 >= total

        val flat = StringBuilder()
        var trailingSpace = false
        fun index(node: Node) {
            if (node is TextNode) {
                val value = node.getWholeText()
                if (value.isBlank()) return
                for (char in value) {
                    if (char == '\u200B' || char == '\u00AD') continue
                    if (char.isWhitespace()) {
                        if (flat.isNotEmpty()) trailingSpace = true
                    } else {
                        if (trailingSpace) {
                            flat.append(' ')
                            trailingSpace = false
                        }
                        flat.append(char)
                    }
                }
                return
            }
            if (node !is Element) return
            prefixes[node] = Prefix(flat.length, trailingSpace)
            node.childNodes().forEach(::index)
        }
        index(body)
        resourceFlat = flat.toString()
    }

    fun resolve(text: String, locator: Locator): String {
        val selector = locator.locations.otherLocations["cssSelector"] as? String ?: return text
        val block = blocks[selector] ?: buildBlock(selector)?.also { blocks.putIfAbsent(selector, it) } ?: return text
        val target = flatten(text)
        if (target.isBlank()) return text
        val starts = block.flat.indices.filter { block.flat.regionMatches(it, target, 0, target.length) }
        val highlight = locator.text.highlight?.let(::flatten).orEmpty()
        val highlighted = if (highlight.length > target.length && target in highlight) {
            val spans = block.flat.indices.filter { block.flat.regionMatches(it, highlight, 0, highlight.length) }
            starts.filter { start -> spans.any { start >= it && start + target.length <= it + highlight.length } }
                .ifEmpty { starts }
        } else starts
        val before = locator.text.before?.let(::flatten)
        val matching = highlighted.filter { start ->
            before.isNullOrBlank() || matchesBefore(block, start, before, exact = false)
        }
        val exact = matching.filter { start ->
            !before.isNullOrBlank() && matchesBefore(block, start, before, exact = true)
        }
        val placed = when {
            exact.size == 1 -> exact
            matching.size == 1 -> matching
            highlighted.size == 1 -> highlighted
            else -> return text
        }
        val start = placed.single()
        val spoken = StringBuilder()
        for (index in start until start + target.length) {
            if (!block.excluded[index]) spoken.append(block.flat[index])
        }
        return spoken.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun matchesBefore(block: Block, start: Int, before: String, exact: Boolean): Boolean {
        val blockPrefix = block.flat.substring(0, start).trimEnd()
        val sep = if (block.precedingEnd > 0 && blockPrefix.isNotEmpty() &&
            (block.precedingEndsWithSpace || block.leadingSpace)
        ) " " else ""
        val totalLength = block.precedingEnd + sep.length + blockPrefix.length
        if (exact) {
            if (totalLength != before.length) return false
        } else if (before.length > totalLength) {
            return false
        }
        val needFromResource = (before.length - sep.length - blockPrefix.length).coerceAtLeast(0)
        val tail = resourceFlat.substring(block.precedingEnd - needFromResource, block.precedingEnd) + sep + blockPrefix
        return if (exact) tail == before else tail.endsWith(before)
    }

    private fun buildBlock(selector: String): Block? {
        val element = try { document.select(selector).singleOrNull() } catch (_: IllegalArgumentException) { null } ?: return null
        val raw = StringBuilder()
        val rawExcluded = ArrayList<Boolean>()
        var leadingSpace: Boolean? = null
        fun append(node: Node, skip: Boolean) {
            if (node is TextNode) {
                val value = node.getWholeText()
                // Readium omits whitespace-only nodes before joining its text runs.
                if (value.isBlank()) return
                if (leadingSpace == null) {
                    leadingSpace = value.firstOrNull { it != '\u200B' && it != '\u00AD' }?.isWhitespace()
                }
                raw.append(value)
                repeat(value.length) { rawExcluded.add(skip) }
                return
            }
            if (node !is Element) return
            val hidden = skip || isExcluded(node)
            if (node.tagName() == "br") {
                raw.append(' ')
                rawExcluded.add(hidden)
            }
            node.childNodes().forEach { append(it, hidden) }
        }
        append(element, element.parents().any(::isExcluded))
        val (flat, excluded) = flattenWithExcluded(raw.toString(), rawExcluded)
        val prefix = prefixes[element] ?: Prefix(0, false)
        return Block(
            flat = flat,
            excluded = excluded,
            precedingEnd = prefix.length,
            precedingEndsWithSpace = prefix.trailingSpace,
            leadingSpace = leadingSpace == true,
        )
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

    private fun flatten(value: String): String {
        val result = StringBuilder()
        for (char in value) {
            if (char == '\u200B' || char == '\u00AD') continue
            if (char.isWhitespace()) {
                if (result.isNotEmpty() && result.last() != ' ') result.append(' ')
            } else {
                result.append(char)
            }
        }
        if (result.lastOrNull() == ' ') result.deleteCharAt(result.lastIndex)
        return result.toString()
    }

    private fun flattenWithExcluded(value: String, rawExcluded: List<Boolean>): Pair<String, List<Boolean>> {
        val result = StringBuilder()
        val excluded = ArrayList<Boolean>()
        value.forEachIndexed { index, char ->
            if (char == '\u200B' || char == '\u00AD') return@forEachIndexed
            if (char.isWhitespace()) {
                if (result.isNotEmpty()) {
                    if (result.last() != ' ') {
                        result.append(' ')
                        excluded.add(rawExcluded[index])
                    } else if (!rawExcluded[index]) {
                        // Keep the collapsed space visible when any whitespace character in the run is visible.
                        excluded[excluded.lastIndex] = false
                    }
                }
            } else {
                result.append(char)
                excluded.add(rawExcluded[index])
            }
        }
        if (result.lastOrNull() == ' ') {
            result.deleteCharAt(result.lastIndex)
            excluded.removeAt(excluded.lastIndex)
        }
        return result.toString() to excluded
    }
}
