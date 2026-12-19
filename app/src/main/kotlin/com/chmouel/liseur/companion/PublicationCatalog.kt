package com.chmouel.liseur.companion

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.content
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.use

/**
 * The open book's passages and chapters, walked from the start as far as
 * a lookup needs and kept for the rest of the reading session.
 */
@OptIn(ExperimentalReadiumApi::class)
class PublicationCatalog(private val publication: Publication) : BookCatalog<Locator> {
    private val readingOrder = publication.readingOrder.map { it.url().path() }
    override val map: ChapterMap = ChapterMap.of(readingOrder, publication.tableOfContents.map(::node))
    private val builder = PassageCatalogBuilder<Locator>(map, readingOrder, html = ::html)
    private val walked = mutableListOf<Passage<Locator>>()
    private val lock = Mutex()
    private var elements: Content.Iterator? = null
    private var finished = false

    override suspend fun scopeOf(place: Locator, translated: Boolean): AskingScope? = withContext(Dispatchers.IO) {
        val path = place.href.toString().path()
        val listed = readingOrder.indices.filter { readingOrder[it] == path }
        val resource = listed.firstOrNull() ?: return@withContext null
        val selector = place.locations.otherLocations[CSS_SELECTOR] as? String
        // A translated page, or a file listed twice, cannot place the selection inside its file.
        val located = selector.takeUnless { translated || listed.size > 1 }
        lock.withLock {
            val range = builder.rangeOf(resource, selector.takeUnless { translated })
            AskingScope(range.lo, map.chapterCount, ReadPoint(resource, builder.startOf(resource, located)), hi = range.hi)
        }
    }

    override suspend fun passagesBefore(scope: AskingScope): List<Passage<Locator>> = withContext(Dispatchers.IO) {
        lock.withLock {
            val through = scope.until?.resource ?: -1
            while (!finished && (builder.current < 0 || map.floorFrom(builder.current) < scope.lo || builder.current <= through)) {
                val iterator = elements ?: checkNotNull(publication.content()) { "No content service" }.iterator()
                    .also { elements = it }
                val element = iterator.nextOrNull()
                if (element == null) {
                    finished = true
                    break
                }
                source(element)?.let { walked += builder.add(it) }
            }
            walked.filter { Eligibility.allows(scope, it) }
        }
    }

    /**
     * The chapters numbered below [scope]'s `lo` that surely start before
     * the place it was asked from, in contents order, each with where it
     * starts when the book can be opened there: a file listed once, and
     * its anchor, if any, found in it.
     */
    suspend fun chaptersBefore(scope: AskingScope): List<EarlierChapter<Locator>> = withContext(Dispatchers.IO) {
        lock.withLock {
            val until = scope.until
            val units = 0 until minOf(scope.lo, map.chapterCount)
            val anchors = until?.let { asked ->
                val fragments = units.mapNotNull(map::startOf)
                    .filter { it.resource == asked.resource }
                    .mapNotNullTo(mutableSetOf()) { it.fragment }
                builder.anchorsAt(asked.resource, fragments)
            } ?: emptyMap()
            units.filter { map.startsBefore(it, until, anchors) }.map { EarlierChapter(it, startOf(it)) }
        }
    }

    // Called holding [lock].
    private suspend fun startOf(unit: Int): Locator? {
        val start = map.startOf(unit) ?: return null
        if (map.occurrencesOf(start.resource).size > 1) return null
        val link = publication.readingOrder.getOrNull(start.resource) ?: return null
        val top = publication.locatorFromLink(link) ?: return null
        val fragment = start.fragment ?: return top
        if (builder.anchorsAt(start.resource, setOf(fragment)).isEmpty()) return null
        return top.copyWithLocations(fragments = listOf(fragment), progression = null)
    }

    override suspend fun passagesOf(unit: Int): List<Passage<Locator>> =
        passagesBefore(AskingScope(unit + 1, map.chapterCount)).filter { it.range.hi == unit }

    private fun source(element: Content.Element): SourceElement<Locator>? {
        val text = when (element) {
            is Content.TextElement -> element.segments.joinToString("") { it.text }
            is Content.TextualElement -> element.text
            else -> null
        }?.takeIf { it.any(Char::isLetterOrDigit) } ?: return null
        val locator = element.locator
        return SourceElement(
            href = locator.href.toString().path(),
            selector = locator.locations.otherLocations[CSS_SELECTOR] as? String,
            text = text,
            place = locator,
        )
    }

    private suspend fun html(resource: Int): String? = withContext(Dispatchers.IO) {
        val link = publication.readingOrder.getOrNull(resource) ?: return@withContext null
        publication.get(link)?.use { it.read().getOrNull()?.decodeToString() }
    }

    private fun node(link: Link): TocNode {
        val url = link.url().toString()
        val fragment = url.substringAfter('#', "")
        return TocNode(
            href = url.path() + if (fragment.isNotBlank()) "#$fragment" else "",
            children = link.children.map(::node),
            title = link.title,
        )
    }

    private companion object {
        const val CSS_SELECTOR = "cssSelector"

        fun Url.path(): String = toString().path()

        fun String.path(): String = substringBefore('#').substringBefore('?')
    }
}

/** A chapter before the place asked from, and where it starts when the book can be opened there. */
data class EarlierChapter<P>(val unit: Int, val start: P?)

/** A book's passages and chapters, as the lookup and the recaps see them. */
interface BookCatalog<P> {
    val map: ChapterMap

    /** The chapters a lookup asked at [place] may draw on; [translated] when the page shows a translation. */
    suspend fun scopeOf(place: P, translated: Boolean): AskingScope?

    /** Every passage eligible for [scope], in reading order. */
    suspend fun passagesBefore(scope: AskingScope): List<Passage<P>>

    /**
     * Every passage whose highest possible chapter is [unit]: the text a
     * recap of that chapter covers, including any stretch that may also
     * belong to the chapter before it.
     */
    suspend fun passagesOf(unit: Int): List<Passage<P>>
}
