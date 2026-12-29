package com.chmouel.liseur.reader.progress

import com.chmouel.liseur.reader.ResourceAddress
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.positionsByReadingOrder
import kotlin.math.floor
import kotlin.math.roundToInt

/** A chapter of the book and the range of positions it covers. */
data class BookChapter(
    val title: String?,
    val firstPosition: Int,
    val lastPosition: Int,
)

/**
 * How many pages remain before the next chapter, or null when there is
 * no chapter to count to.
 *
 * A nameless chapter counts as no chapter. [BookPositions.of] gives
 * every book at least one, by opening a chapter on the first resource
 * whether or not anything names it and folding each untitled resource
 * after it into the one before — which is what keeps a split chapter
 * whole. A book with no table of contents comes out of that as a
 * single nameless chapter spanning the whole text, and counting to the
 * end of it under a label reading "chapter" would be counting to the
 * end of the book. Its end is where the untitled run stops, not a
 * boundary the book declared.
 */
fun pagesLeftInChapter(chapter: BookChapter?, position: Int): Int? {
    chapter ?: return null
    if (chapter.title.isNullOrBlank()) return null
    if (position !in chapter.firstPosition..chapter.lastPosition) return null
    return chapter.lastPosition - position
}

/**
 * The page-like "positions" Readium computes for a book, grouped by
 * chapter. Positions are numbered from 1 and are stable for a given
 * book, whatever the font size, which makes them a good basis for
 * page numbers, the scrubber and time-left estimates.
 */
class BookPositions(
    private val locators: List<Locator>,
    val chapters: List<BookChapter>,
    private val chapterIndexByResource: Map<Int, Int>,
    positionsByResource: List<List<Locator>> = listOf(locators),
) {
    private val resources = positionsByResource.mapIndexedNotNull { index, positions ->
        positions.takeIf { it.isNotEmpty() }?.let {
            val following = positionsByResource
                .drop(index + 1)
                .firstNotNullOfOrNull { resource ->
                    resource.firstNotNullOfOrNull { locator -> locator.locations.position }
                }
            // A resource covers [firstPosition, endPosition), counting
            // from 1. The last one runs one past the book's last
            // position rather than up to it: a final resource holding a
            // single position is still a stretch of the book, and must
            // not come out as no stretch at all.
            ResourcePositions(
                index = index,
                positions = it,
                nextPosition = following ?: locators.size,
                endPosition = following ?: (locators.size + 1),
            )
        }
    }
    private val resourcesByHref = resources.mapNotNull { resource ->
        resource.canonicalHref?.let { it to resource }
    }.groupBy({ it.first }, { it.second })

    val totalPositions: Int get() = locators.size

    val isUsable: Boolean get() = locators.isNotEmpty()

    /** The chapter containing [position], or null when out of range. */
    fun chapterAt(position: Int): BookChapter? =
        chapters.firstOrNull { position in it.firstPosition..it.lastPosition }

    /** The chapter of the resource at [resourceIndex] in the reading order. */
    fun chapterOfResource(resourceIndex: Int): BookChapter? =
        chapterIndexByResource[resourceIndex]?.let(chapters::getOrNull)

    /** The chapter for [position], using the resource only when its range agrees. */
    fun chapterFor(resourceIndex: Int?, position: Int): BookChapter? {
        val resourceChapter = resourceIndex?.let(::chapterOfResource)
        return resourceChapter
            ?.takeIf { position in it.firstPosition..it.lastPosition }
            ?: chapterAt(position)
    }

    /** The locator to jump to for [position], numbered from 1. */
    fun locatorAt(position: Int): Locator? =
        locators.getOrNull(position.coerceIn(1, totalPositions) - 1)

    /**
     * A layout-independent fractional Readium position for [locator].
     *
     * Navigator pages are finer than Readium's integer positions, so the
     * resource progression is interpolated between the stable synthetic
     * locators. The integer position is only a fallback and a hint when an
     * EPUB contains the same href more than once in its reading order.
     */
    fun resolve(locator: Locator): StableBookProgress? {
        if (!isUsable) return null
        val href = ResourceAddress.canonicalPath(locator.href.toString())
        val candidates = href?.let(resourcesByHref::get).orEmpty()
        val resource = candidates.withAnchor(locator.locations.position)
            ?: return locator.locations.position
                ?.coerceIn(1, totalPositions)
                ?.toDouble()
                ?.let(::progressAtCoordinate)

        val progression = locator.locations.progression
            ?.takeIf { it.isFinite() }
            ?.coerceIn(0.0, 1.0)
        val coordinate = progression
            ?.let(resource::coordinateAt)
            ?: locator.locations.position?.toDouble()
            ?: resource.firstPosition.toDouble()
        return progressAtCoordinate(coordinate).copy(resource = resource.describe())
    }

    /**
     * Which occurrence of its resource [locator] falls in, for a book
     * whose reading order lists the same file more than once.
     *
     * Null for an ordinary book, whose reading order names each file
     * once, and null for a locator carrying no position to place it by.
     * Callers that compare two locators use it to keep the twin copies
     * of one file apart, which nothing in the locators themselves can
     * do: they share an href and produce the same text anchor.
     */
    fun occurrenceOf(locator: Locator): Int? {
        if (!isUsable) return null
        val href = ResourceAddress.canonicalPath(locator.href.toString()) ?: return null
        val candidates = resourcesByHref[href].orEmpty()
        if (candidates.size < 2) return null
        val position = locator.locations.position ?: return null
        return candidates.firstOrNull { position in it.firstPosition..it.lastPosition }?.index
    }

    /** Whether the reading order lists this locator's resource more than once. */
    fun repeatsResourceOf(locator: Locator): Boolean {
        if (!isUsable) return false
        val href = ResourceAddress.canonicalPath(locator.href.toString()) ?: return false
        return resourcesByHref[href].orEmpty().size > 1
    }

    /** The position matching a whole-book progression between 0 and 1. */
    fun positionAtProgression(progression: Float): Int {
        if (!isUsable) return 1
        if (totalPositions == 1) return 1
        return (1 + progression.coerceIn(0f, 1f) * (totalPositions - 1))
            .roundToInt()
            .coerceIn(1, totalPositions)
    }

    /**
     * An approximate resource locator at [progression], using the inverse of
     * [resolve]. Flooring the synthetic position alone can send most of a
     * two-position chapter back to its first paragraph.
     */
    fun locatorAtOrBeforeProgression(progression: Double): Locator? {
        if (!isUsable) return null
        val bounded = progression.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0
        val coordinate = 1.0 + bounded * (totalPositions - 1)
        val position = floor(coordinate).toInt().coerceIn(1, totalPositions)
        val resource = resources.lastOrNull { it.firstPosition <= coordinate }
            ?: return locatorAt(position)
        return resource.positions.first().copy(
            locations = Locator.Locations(
                progression = if (totalPositions == 1) bounded else resource.progressionAt(coordinate),
                position = position,
                totalProgression = bounded,
            ),
            text = Locator.Text(),
        )
    }

    private fun progressAtCoordinate(coordinate: Double): StableBookProgress {
        val bounded = coordinate
            .takeIf { it.isFinite() }
            ?.coerceIn(1.0, totalPositions.toDouble())
            ?: 1.0
        return StableBookProgress(
            coordinate = bounded,
            position = bounded.roundToInt().coerceIn(1, totalPositions),
            totalPositions = totalPositions,
            progression = progressionAtCoordinate(bounded),
        )
    }

    /** Where [coordinate] falls in the whole book, between 0 and 1. */
    private fun progressionAtCoordinate(coordinate: Double): Double {
        if (totalPositions <= 1) return 0.0
        val bounded = coordinate
            .takeIf { it.isFinite() }
            ?.coerceIn(1.0, totalPositions.toDouble())
            ?: 1.0
        return (bounded - 1) / (totalPositions - 1)
    }

    private fun List<ResourcePositions>.withAnchor(position: Int?): ResourcePositions? {
        if (isEmpty()) return null
        if (size == 1 || position == null) return first()
        return firstOrNull { position in it.firstPosition..it.lastPosition } ?: first()
    }

    private inner class ResourcePositions(
        val index: Int,
        val positions: List<Locator>,
        val nextPosition: Int,
        val endPosition: Int,
    ) {
        val href: String = positions.first().href.toString()
        val canonicalHref: String? = ResourceAddress.canonicalPath(href)

        /**
         * This resource's stretch of the book, from its share of the
         * positions rather than from the interpolated coordinate.
         *
         * Positions are counted, so every resource holding one gets a
         * positive share and consecutive resources tile the book
         * exactly. Reading the stretch off the coordinate instead left
         * a final one-position resource beginning and ending at 1.0.
         */
        fun describe(): BookResource = BookResource(
            index = index,
            href = href,
            start = if (totalPositions <= 0) 0.0 else (firstPosition - 1).toDouble() / totalPositions,
            end = if (totalPositions <= 0) 1.0 else (endPosition - 1).toDouble() / totalPositions,
        )
        val firstPosition: Int =
            positions.firstNotNullOfOrNull { it.locations.position } ?: 1
        val lastPosition: Int =
            positions.asReversed().firstNotNullOfOrNull { it.locations.position }
                ?: firstPosition

        private val anchors: List<Pair<Double, Double>> = buildList {
            add(0.0 to firstPosition.toDouble())
            positions.forEach { locator ->
                val progression = locator.locations.progression
                    ?.takeIf { it.isFinite() }
                    ?.coerceIn(0.0, 1.0)
                    ?: return@forEach
                val position = locator.locations.position
                    ?.coerceIn(1, totalPositions)
                    ?.toDouble()
                    ?: return@forEach
                add(progression to position)
            }
            add(1.0 to nextPosition.coerceIn(1, totalPositions).toDouble())
        }.sortedBy { it.first }
            .fold(mutableListOf()) { distinct, anchor ->
                if (distinct.lastOrNull()?.first == anchor.first) {
                    distinct[distinct.lastIndex] = anchor
                } else {
                    distinct += anchor
                }
                distinct
            }

        fun coordinateAt(progression: Double): Double {
            val upperIndex = anchors.indexOfFirst { it.first >= progression }
            if (upperIndex <= 0) return anchors.first().second
            if (upperIndex < 0) return anchors.last().second
            val lower = anchors[upperIndex - 1]
            val upper = anchors[upperIndex]
            val width = upper.first - lower.first
            if (width <= 0.0) return upper.second
            val fraction = (progression - lower.first) / width
            return lower.second + (upper.second - lower.second) * fraction
        }

        fun progressionAt(coordinate: Double): Double {
            val upperIndex = anchors.indexOfFirst { it.second >= coordinate }
            if (upperIndex < 0) return anchors.last().first
            if (upperIndex == 0) return anchors.first().first
            val lower = anchors[upperIndex - 1]
            val upper = anchors[upperIndex]
            val width = upper.second - lower.second
            if (width <= 0.0) return lower.first
            return lower.first + (upper.first - lower.first) * (coordinate - lower.second) / width
        }
    }

    companion object {
        suspend fun of(publication: Publication): BookPositions {
            val byResource = publication.positionsByReadingOrder()
            val titles = publication.chapterTitles()
            val chapters = mutableListOf<BookChapter>()
            val chapterIndexByResource = mutableMapOf<Int, Int>()
            byResource.forEachIndexed { resourceIndex, positions ->
                val first = positions.firstOrNull()?.locations?.position
                val last = positions.lastOrNull()?.locations?.position
                if (first == null || last == null) return@forEachIndexed
                val title = titles[resourceIndex]
                    ?: publication.readingOrder.getOrNull(resourceIndex)?.title
                // Resources without a heading continue the previous
                // chapter, as split chapters are common in EPUBs.
                val previous = chapters.lastOrNull()
                if (title == null && previous != null) {
                    chapters[chapters.lastIndex] = previous.copy(lastPosition = last)
                } else {
                    chapters += BookChapter(title, first, last)
                }
                chapterIndexByResource[resourceIndex] = chapters.lastIndex
            }
            return BookPositions(
                locators = byResource.flatten(),
                chapters = chapters,
                chapterIndexByResource = chapterIndexByResource,
                positionsByResource = byResource,
            )
        }

        /** Titles from the table of contents, keyed by reading order index. */
        private fun Publication.chapterTitles(): Map<Int, String> {
            // Contents entries often point inside a resource with a
            // #fragment, so resources are matched on their path alone.
            val indexByHref = readingOrder
                .mapIndexed { index, link -> link.resourcePath() to index }
                .toMap()
            return tableOfContents.flattenLinks()
                .mapNotNull { link ->
                    val title = link.title?.trim()?.takeIf(String::isNotEmpty)
                        ?: return@mapNotNull null
                    val index = indexByHref[link.resourcePath()] ?: return@mapNotNull null
                    index to title
                }
                // Several entries may point at the same resource; the
                // first one names the chapter.
                .reversed()
                .toMap()
        }

        private fun Link.resourcePath(): String =
            url().toString().substringBefore('#').substringBefore('?')

        private fun List<Link>.flattenLinks(): List<Link> =
            flatMap { listOf(it) + it.children.flattenLinks() }
    }
}

/**
 * Which reading-order resource a place falls in, and how much of the
 * book that resource is.
 *
 * [index] is the position in the reading order, so it tells apart the
 * two occurrences of a file listed twice, which [href] cannot. [start]
 * and [end] run from 0 to 1 and are derived from Readium's position
 * counts, so they do not move when the typography does: that is what
 * lets a count of screenfuls measured from one laid-out file be scaled
 * up to the book it is part of. Consecutive resources tile the book
 * exactly, and every resource holding at least one position has a
 * positive span.
 */
data class BookResource(
    val index: Int,
    val href: String,
    val start: Double,
    val end: Double,
) {
    /** The share of the whole book this resource holds. */
    val span: Double get() = (end - start).coerceAtLeast(0.0)
}

/**
 * A stable local coordinate derived from Readium's synthetic positions.
 *
 * [resource] is null when the place could not be tied to a reading-order
 * resource, which leaves anything scaled from it unanswerable rather
 * than wrong.
 */
data class StableBookProgress(
    val coordinate: Double,
    val position: Int,
    val totalPositions: Int,
    val progression: Double,
    val resource: BookResource? = null,
)

/**
 * Where the reader is in the book, and how much is left to read.
 *
 * [positionsLeftInChapter] is null when there is no chapter to count
 * to. The time estimates fall back to the end of the book in that
 * case, which is a fair guess for a figure that is a guess anyway; a
 * count labelled "in chapter" cannot do the same without quietly
 * counting something else. See [pagesLeftInChapter].
 */
data class ReaderProgress(
    val position: Int,
    val totalPositions: Int,
    val totalProgression: Float,
    val chapterTitle: String?,
    val minutesLeftInChapter: Int,
    val minutesLeftInBook: Int,
    val positionsLeftInChapter: Int?,
    val isSpeedMeasured: Boolean,
    val resource: BookResource? = null,
) {
    val percent: Int get() = (totalProgression * 100).toInt().coerceIn(0, 100)
}
