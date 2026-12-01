package com.chmouel.liseur.domain

import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.DownloadState

/** The orders the library grid can be arranged in. */
enum class LibrarySort(val id: String) {
    /** Reading, then on the device, then everything else. */
    RECENT("recent"),
    TITLE("title"),
    AUTHOR("author"),

    /** When the book joined the library. */
    ADDED("added"),

    /**
     * By series, then by number within it. Books that belong to no
     * series come last: they are not a series of one, and scattering
     * them between the series would undo the point of the order.
     */
    SERIES("series"),
    ;

    companion object {
        val Default = RECENT

        fun fromId(id: String?): LibrarySort = entries.firstOrNull { it.id == id } ?: Default
    }
}

/**
 * Articles that should not decide where a book files.
 *
 * English and French, which is what the app is translated into; a book
 * called *The Whale* belongs under W, the way it would on a shelf.
 */
private val ARTICLES = setOf(
    "the", "a", "an",
    "le", "la", "les", "un", "une", "des", "du", "de",
)

private val ELIDED = listOf("l'", "l\u2019", "d'", "d\u2019")

/**
 * The string a title or an author actually files under: case and accents
 * folded, trimmed, and without a leading article.
 */
fun sortKey(text: String?): String = elided(text).foldForSort()

/**
 * [text] trimmed and lowercased, without the leading article that does not
 * decide where it files.
 *
 * Only a *leading* article goes, and only when something follows it, so a
 * book called *The* still files under T rather than vanishing to the top of
 * the list.
 */
internal fun elided(text: String?): String {
    val trimmed = text?.trim()?.lowercase().orEmpty()
    if (trimmed.isEmpty()) return ""

    ELIDED.firstOrNull { trimmed.startsWith(it) }?.let { elision ->
        val rest = trimmed.removePrefix(elision).trimStart()
        return rest.ifEmpty { trimmed }
    }

    val space = trimmed.indexOf(' ')
    if (space <= 0) return trimmed
    val first = trimmed.substring(0, space)
    if (first !in ARTICLES) return trimmed
    val rest = trimmed.substring(space + 1).trimStart()
    return rest.ifEmpty { trimmed }
}

/**
 * How near the top of the shelf a book sits in [LibrarySort.RECENT]:
 * something you are part way through, then something you could open right
 * now, then everything else.
 *
 * A book with a reading position counts as started even if it has never
 * been opened on this device, which is how a book picked up on another
 * phone finds its way to the front of this one's shelf.
 */
internal fun Book.recentRank(readAt: Long?): Int = when {
    lastOpenedAt != null || readAt != null -> 0
    downloadState == DownloadState.DOWNLOADED -> 1
    else -> 2
}

/**
 * The moment a book was last worth looking at, for [LibrarySort.RECENT].
 *
 * Opening a book here and reading it elsewhere are both reasons for it
 * to rise, so the later of the two wins. Opening without reading still
 * counts, and so does reading without ever having opened it here.
 */
internal fun Book.recentAt(readAt: Long?): Long {
    val opened = lastOpenedAt
    val read = readAt
    return when {
        opened != null && read != null -> maxOf(opened, read)
        else -> opened ?: read ?: downloadedAt ?: addedAt
    }
}

/**
 * A book with the strings it files under, folded once.
 *
 * The fold is a normalise pass and a scan of the string: cheap once, and
 * expensive n log n times. A comparator that folded on every comparison
 * spent most of a large library's sort folding the same titles again.
 */
private class FiledBook(
    val book: Book,
    val title: String,
    val author: String = "",
    val series: String = "",
    val rank: Int = 0,
    val at: Long = 0L,
)

/**
 * Puts the library in the asked-for order.
 *
 * [reversed] flips whichever direction the order reads in naturally:
 * newest first for dates, A to Z for names. Every order finishes on the
 * title and permanent book identity, so two books that are otherwise
 * equal keep the same places between launches instead of swapping about.
 *
 * A book with no author files last whichever way round the list is: an
 * unknown author is not a name, and pretending it sorts before A only
 * buries the books that do have one.
 */
fun List<Book>.arrangedBy(
    sort: LibrarySort,
    reversed: Boolean = false,
    readAt: Map<String, Long> = emptyMap(),
): List<Book> {
    val filed = when (sort) {
        LibrarySort.TITLE, LibrarySort.ADDED ->
            map { FiledBook(it, title = sortKey(it.title)) }

        LibrarySort.AUTHOR ->
            map { FiledBook(it, title = sortKey(it.title), author = sortKey(it.author)) }

        LibrarySort.SERIES ->
            map { FiledBook(it, title = sortKey(it.title), series = seriesKey(it.seriesName)) }

        LibrarySort.RECENT ->
            map {
                FiledBook(
                    it,
                    title = sortKey(it.title),
                    rank = it.recentRank(readAt[it.url]),
                    at = it.recentAt(readAt[it.url]),
                )
            }
    }

    val byTitle = compareBy<FiledBook>({ it.title }, { it.book.url })

    val comparator = when (sort) {
        LibrarySort.RECENT -> compareBy<FiledBook> { it.rank }
            .thenByDescending { it.at }
            .let { if (reversed) it.reversed() else it }
            .then(byTitle)

        LibrarySort.TITLE ->
            (if (reversed) byTitle.reversed() else byTitle)

        LibrarySort.AUTHOR -> {
            val named = compareBy<FiledBook> { it.author }
            val ordered = if (reversed) named.reversed() else named
            compareBy<FiledBook> { if (it.book.author.isNullOrBlank()) 1 else 0 }
                .then(ordered)
                .then(byTitle)
        }

        LibrarySort.ADDED -> compareByDescending<FiledBook> { it.book.addedAt }
            .let { if (reversed) it.reversed() else it }
            .then(byTitle)

        LibrarySort.SERIES -> {
            val bySeriesName = compareBy<FiledBook> { it.series }
            val ordered = (if (reversed) bySeriesName.reversed() else bySeriesName)
                // Within a series the numbers are the order, and
                // reversing the shelf must not read a series backwards:
                // book 3 before book 2 is not a useful view of anything.
                .thenBy { it.book.seriesIndex == null }
                .thenBy { it.book.seriesIndex ?: 0.0 }
            compareBy<FiledBook> { if (it.book.seriesName.isNullOrBlank()) 1 else 0 }
                .then(ordered)
                .then(byTitle)
        }
    }

    return filed.sortedWith(comparator).map { it.book }
}
