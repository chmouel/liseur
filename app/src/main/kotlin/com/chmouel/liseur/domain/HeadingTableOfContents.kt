package com.chmouel.liseur.domain

import android.net.Uri
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/** A chapter heading, nested under the shallower heading above it. */
internal data class HeadingEntry(
    val title: String,
    val href: String,
    val level: Int,
    val children: List<HeadingEntry> = emptyList(),
) {
    fun flatten(): List<HeadingEntry> = listOf(this) + children.flatMap { it.flatten() }
}

/**
 * A table of contents built from the h1-h3 headings of the chapter files,
 * for books whose own names almost none of them.
 */
internal object HeadingTableOfContents {
    private const val MIN_READING_ORDER = 8
    private val HEADINGS = setOf("h1", "h2", "h3")

    /**
     * The table of contents to use instead of the book's own [tocHrefs], or
     * null to keep the book's own: a table naming fewer than a tenth of
     * [readingOrderHrefs] says less than the headings do, and only a longer
     * one is worth the swap.
     */
    fun replacement(
        readingOrderHrefs: List<String>,
        tocHrefs: List<String>,
        cancelled: () -> Boolean = { false },
        html: (String) -> String?,
    ): List<HeadingEntry>? {
        if (!isClearlyTooSmall(readingOrderHrefs, tocHrefs)) return null
        val headings = build(readingOrderHrefs, cancelled, html)
        return headings.takeIf { headings.sumOf { it.flatten().size } > tocHrefs.size }
    }

    fun isClearlyTooSmall(readingOrderHrefs: List<String>, tocHrefs: List<String>): Boolean {
        if (readingOrderHrefs.size < MIN_READING_ORDER) return false
        val chapters = readingOrderHrefs.toSet()
        val covered = tocHrefs.mapTo(mutableSetOf()) { it.substringBefore('#') }.count { it in chapters }
        return covered * 10 < readingOrderHrefs.size
    }

    /**
     * The headings of [readingOrderHrefs], read with [html] in order. A
     * cancelled read stops before the next file rather than half-reading it.
     */
    fun build(
        readingOrderHrefs: List<String>,
        cancelled: () -> Boolean = { false },
        html: (String) -> String?,
    ): List<HeadingEntry> {
        val roots = mutableListOf<Node>()
        val open = ArrayDeque<Node>()
        for (href in readingOrderHrefs) {
            if (cancelled()) break
            val chapter = html(href)?.let(Jsoup::parse) ?: continue
            for (element in chapter.getAllElements()) {
                if (element.tagName() !in HEADINGS) continue
                if (isHidden(element)) continue
                val title = element.text().trim()
                if (title.isEmpty()) continue
                val node = Node(title, targetOf(href, element), element.tagName().substring(1).toInt())
                while (open.isNotEmpty() && open.last().level >= node.level) open.removeLast()
                (open.lastOrNull()?.children ?: roots) += node
                open += node
            }
        }
        return roots.map(Node::freeze)
    }

    /** Where in its file a heading starts: an id near it, or the file itself. */
    private fun targetOf(href: String, heading: Element): String {
        val id = heading.id()
            .ifBlank { precedingAnchorId(heading) }
            .ifBlank { enclosingId(heading) }
        if (id.isEmpty()) return href
        // The id is a bare DOM id, so it is added as a fragment of its own:
        // an id already spelling an escape must not be read as one.
        return Uri.parse(href).buildUpon().fragment(id).build().toString()
    }

    /** Whether the heading, or anything around it, is not displayed. */
    private fun isHidden(heading: Element): Boolean =
        generateSequence(heading) { it.parent() }.any(::hides)

    private fun hides(element: Element): Boolean =
        element.hasAttr("hidden") || declaresDisplayNone(element.attr("style"))

    private fun declaresDisplayNone(style: String): Boolean =
        style.split(';').any { declaration ->
            val property = declaration.split(':', limit = 2)
            property.size == 2 &&
                property[0].trim().equals("display", ignoreCase = true) &&
                property[1].substringBefore('!').trim().equals("none", ignoreCase = true)
        }

    private fun precedingAnchorId(heading: Element): String =
        heading
            .previousElementSibling()
            ?.takeIf { it.normalName() == "a" }
            ?.let { it.id().ifBlank { it.attr("name") } }
            .orEmpty()

    private fun enclosingId(heading: Element): String =
        heading
            .parents()
            .takeWhile { it.normalName() != "body" }
            .firstNotNullOfOrNull { it.id().ifBlank { null } }
            .orEmpty()

    private class Node(val title: String, val href: String, val level: Int) {
        val children = mutableListOf<Node>()

        fun freeze(): HeadingEntry = HeadingEntry(title, href, level, children.map(Node::freeze))
    }
}
