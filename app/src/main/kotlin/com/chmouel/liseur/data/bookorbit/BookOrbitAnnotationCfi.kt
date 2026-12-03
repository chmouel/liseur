package com.chmouel.liseur.data.bookorbit

import java.text.Normalizer
import org.w3c.dom.Element
import org.w3c.dom.Node

/**
 * Range CFIs for annotations, checked against the passage they cover.
 *
 * A reading-position CFI only has to land near the right place. An
 * annotation has to cover exactly the passage the reader marked, so both
 * directions here also compare the text between the two endpoints with
 * the quote: a CFI that resolves, but onto different words (another
 * edition, a shifted file, the other copy of a repeated sentence), is
 * refused rather than drawn in the wrong place.
 */
object BookOrbitAnnotationCfi {
    data class Resolved(val range: BookOrbitCfiDom.Range, val text: String)

    /**
     * The range CFI for a live selection, or null unless it resolves back
     * to the same endpoints and the text between them is [selectedText].
     */
    fun capture(
        publication: BookOrbitEpubPackage,
        href: String,
        document: org.w3c.dom.Document,
        start: BookOrbitCfiDom.Position,
        end: BookOrbitCfiDom.Position,
        selectedText: String,
        skipWrapper: (Element) -> Boolean = { false },
    ): String? {
        val text = textOf(BookOrbitCfiDom.Range(start, end)) ?: return null
        if (!sameText(text, selectedText) || normalize(text).isEmpty()) return null
        val raw = BookOrbitCfiDom.capture(publication, href, document, start, end, skipWrapper) ?: return null
        val factored = factorParent(raw) ?: return null
        // The rewrite is string work; prove it still lands on the same characters.
        val resolved = resolve(publication, document, factored, selectedText, skipWrapper) ?: return null
        if (resolved.range.start != start || resolved.range.end != end) return null
        return factored
    }

    /**
     * Moves the endpoints' shared element steps into the range parent.
     *
     * [BookOrbitCfiDom.capture] writes `epubcfi(/6/2!,/4/8/1:22,/4/8/3:12)`;
     * the web reader writes the same range as `epubcfi(/6/2!/4/8,/1:22,/3:12)`.
     * Both are valid, but BookOrbit compares CFIs as strings in places
     * (bookmark dedupe, and any later match against a recorded create),
     * so Liseur sends the form the web reader would.
     */
    internal fun factorParent(raw: String): String? {
        if (!raw.startsWith("epubcfi(") || !raw.endsWith(")")) return null
        val body = raw.substring("epubcfi(".length, raw.length - 1)
        val parts = splitTopLevel(body, ',')
        if (parts.size != 3) return null
        val (parent, startPath, endPath) = parts
        val startSteps = splitTopLevel(startPath, '/').drop(1)
        val endSteps = splitTopLevel(endPath, '/').drop(1)
        if (startSteps.isEmpty() || endSteps.isEmpty()) return null
        var shared = 0
        while (shared < startSteps.size - 1 && shared < endSteps.size - 1 &&
            startSteps[shared] == endSteps[shared] && ':' !in startSteps[shared]
        ) shared++
        if (shared == 0) return raw
        fun join(steps: List<String>) = steps.joinToString("") { "/$it" }
        return "epubcfi($parent${join(startSteps.take(shared))}," +
            "${join(startSteps.drop(shared))},${join(endSteps.drop(shared))})"
    }

    /** Splits on [separator] outside `[...]` assertions, honouring `^` escapes. */
    private fun splitTopLevel(text: String, separator: Char): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var depth = 0
        var index = 0
        while (index < text.length) {
            val char = text[index]
            when {
                char == '^' && index + 1 < text.length -> {
                    current.append(char).append(text[index + 1])
                    index += 2
                    continue
                }
                char == '[' -> depth++
                char == ']' -> depth--
                char == separator && depth == 0 -> {
                    parts += current.toString()
                    current.clear()
                    index++
                    continue
                }
            }
            current.append(char)
            index++
        }
        parts += current.toString()
        return parts
    }

    /**
     * Places a remote annotation in [document], which must be the spine
     * item the CFI names. Null unless the CFI is a range whose text
     * matches [expectedText].
     */
    fun resolve(
        publication: BookOrbitEpubPackage,
        document: org.w3c.dom.Document,
        cfi: String,
        expectedText: String,
        skipWrapper: (Element) -> Boolean = { false },
    ): Resolved? {
        val parsed = try {
            BookOrbitCfi.parse(cfi)
        } catch (_: BookOrbitCfi.ParseException) {
            return null
        }
        val resource = BookOrbitCfiResource.locate(parsed, publication) ?: return null
        if (resource.end == null) return null
        val range = BookOrbitCfiDom.resolve(resource, document, skipWrapper) ?: return null
        val text = textOf(range) ?: return null
        if (!sameText(text, expectedText)) return null
        return Resolved(range, text)
    }

    /** The characters between two text positions, in document order. */
    fun textOf(range: BookOrbitCfiDom.Range): String? {
        val start = range.start
        val end = range.end
        if (!isText(start.node) || !isText(end.node)) return null
        if (start.node === end.node) {
            if (start.offset > end.offset) return null
            return start.node.nodeValue.substring(start.offset, end.offset)
        }
        val out = StringBuilder(start.node.nodeValue.substring(start.offset))
        var node: Node? = next(start.node)
        while (node != null && node !== end.node) {
            if (isText(node) && !insideScriptOrStyle(node)) out.append(node.nodeValue)
            node = next(node)
        }
        if (node == null) return null
        out.append(end.node.nodeValue.substring(0, end.offset))
        return out.toString()
    }

    /** Text around a passage, and where it starts in its document. */
    data class Surroundings(val before: String, val after: String, val progression: Double)

    /**
     * Up to [chars] characters of body text either side of [range], the
     * context a text-quote anchor needs to tell repeated quotes apart.
     */
    fun surroundings(document: org.w3c.dom.Document, range: BookOrbitCfiDom.Range, chars: Int = 64): Surroundings? {
        val body = document.getElementsByTagNameNS("*", "body").item(0)
            ?: document.getElementsByTagName("body").item(0) ?: return null
        val text = StringBuilder()
        var startAt = -1
        var endAt = -1
        var node: Node? = body.firstChild
        while (node != null) {
            if (isText(node) && !insideScriptOrStyle(node)) {
                if (node === range.start.node) startAt = text.length + range.start.offset
                if (node === range.end.node) endAt = text.length + range.end.offset
                text.append(node.nodeValue)
            }
            node = nextWithin(node, body)
        }
        if (startAt < 0 || endAt < startAt) return null
        return Surroundings(
            before = text.substring(maxOf(0, startAt - chars), startAt),
            after = text.substring(endAt, minOf(text.length, endAt + chars)),
            progression = if (text.isEmpty()) 0.0 else startAt.toDouble() / text.length,
        )
    }

    private fun nextWithin(node: Node, root: Node): Node? {
        node.firstChild?.let { return it }
        var cursor: Node? = node
        while (cursor != null && cursor !== root && cursor.nextSibling == null) cursor = cursor.parentNode
        return if (cursor == null || cursor === root) null else cursor.nextSibling
    }

    /**
     * Whether two quotes are the same passage.
     *
     * Readers differ in how they report whitespace across element
     * boundaries and in Unicode normalisation, never in the words
     * themselves, so only those two are folded.
     */
    fun sameText(a: String, b: String): Boolean = normalize(a) == normalize(b)

    private fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFC).replace(WHITESPACE, " ").trim()

    private val WHITESPACE = Regex("[\\s\\u00A0]+")

    private fun isText(node: Node) =
        node.nodeType == Node.TEXT_NODE || node.nodeType == Node.CDATA_SECTION_NODE

    private fun insideScriptOrStyle(node: Node): Boolean {
        var parent = node.parentNode
        while (parent is Element) {
            val name = parent.localName ?: parent.nodeName
            if (name.equals("script", true) || name.equals("style", true)) return true
            parent = parent.parentNode
        }
        return false
    }

    private fun next(node: Node): Node? {
        node.firstChild?.let { return it }
        var cursor: Node? = node
        while (cursor != null && cursor.nextSibling == null) cursor = cursor.parentNode
        return cursor?.nextSibling
    }
}
