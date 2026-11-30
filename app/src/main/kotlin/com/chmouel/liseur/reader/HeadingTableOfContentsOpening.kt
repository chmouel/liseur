package com.chmouel.liseur.reader

import android.net.Uri
import com.chmouel.liseur.domain.HeadingEntry
import com.chmouel.liseur.domain.HeadingTableOfContents
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import org.readium.r2.shared.publication.Href
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.use
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Replaces the table of contents of a book whose own names almost none of
 * its chapter files with one built from the chapter headings, so contents,
 * positions, read aloud and translation all read the same one.
 *
 * Only a [Publication.Builder] can still amend a manifest, and the chapter
 * files are only read for a book that needs them. [job] is the caller's, so
 * a scan nobody waits for any more stops reading.
 */
internal fun Publication.Builder.headingTableOfContents(job: Job?) {
    val chapters = manifest.readingOrder.filter { it.mediaType in HTML }
    if (chapters.isEmpty()) return
    val hrefs = chapters.map { chapterKey(hrefOf(it)) }
    val byHref = hrefs.zip(chapters).toMap()
    val headings = HeadingTableOfContents.replacement(
        readingOrderHrefs = hrefs,
        tocHrefs = manifest.tableOfContents.flatMap(Link::flatten).map { chapterKey(hrefOf(it)) },
        cancelled = { job?.isActive == false },
    ) { href ->
        byHref[href]?.let { chapterText(it, job) }
    } ?: return
    job?.ensureActive()
    manifest = manifest.copy(tableOfContents = headings.mapNotNull { it.toLink(byHref) })
}

private val HTML = setOf(MediaType.XHTML, MediaType.HTML)

private fun hrefOf(link: Link): String = link.href.resolve().toString()

/**
 * One spelling for a resource href, so a table of contents naming
 * `Text/ch 1.xhtml` covers the reading order's `Text/ch%201.xhtml`.
 */
internal fun chapterKey(href: String): String {
    Url(href)?.let { return it.normalize().toString() }
    val encoded = percentEncodedPath(href)
    return Url(encoded)?.normalize()?.toString() ?: encoded
}

/** Percent-encodes the path of an href a manifest left literal. */
private fun percentEncodedPath(href: String): String {
    val end = href.indexOfFirst { it == '?' || it == '#' }.takeIf { it >= 0 } ?: href.length
    return Uri.encode(href.substring(0, end), "/") + href.substring(end)
}

private fun Link.flatten(): List<Link> = listOf(this) + children.flatMap(Link::flatten)

private fun Publication.Builder.chapterText(chapter: Link, job: Job?): String? =
    runBlocking(job ?: EmptyCoroutineContext) {
        container[chapter.href.resolve()]?.use { it.read().getOrNull()?.decodeToString() }
    }

private fun HeadingEntry.toLink(chapters: Map<String, Link>): Link? {
    val chapter = chapters[href.substringBefore('#')] ?: return null
    val url = Url(href) ?: return null
    return Link(
        href = Href(url),
        mediaType = chapter.mediaType,
        title = title,
        children = children.mapNotNull { it.toLink(chapters) },
    )
}
