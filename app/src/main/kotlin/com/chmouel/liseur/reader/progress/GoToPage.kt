package com.chmouel.liseur.reader.progress

import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator

/** Which page number the go-to-page dialog asks the reader for. */
enum class PageNumbering {
    PRINTED,
    POSITION,
}

/** The wording, accepted endpoints and starting point of a go-to dialog. */
data class GoToPagePrompt(
    val numbering: PageNumbering,
    val firstLabel: String,
    val lastLabel: String,
    val currentLabel: String,
)

/** A valid destination together with the page and chapter the sheet can preview. */
data class GoToDestination(
    val locator: Locator,
    val chapterTitle: String?,
    /** The footer's page the destination lands on. */
    val position: Int? = null,
)

/** Everything the go-to sheet asks the book, from where the reader is now. */
class GoToQuestions(
    val prompt: GoToPagePrompt,
    val currentPercent: Int,
    val currentPosition: Int,
    val totalPositions: Int,
    val resolve: (String) -> GoToDestination?,
    val chaptersFor: (String) -> List<BookChapter>,
    val chapterDestination: (BookChapter) -> GoToDestination?,
    val pageLabelAt: (Int) -> String,
)

/**
 * Resolves the page labels a reader can type.
 *
 * An EPUB page list is deliberately kept as labels: roman numerals,
 * missing numbers and repeated labels are all valid. When labels repeat,
 * the first page with that label wins, matching the order of the book.
 */
class GoToPageResolver(
    pageList: List<Link>,
    private val positions: BookPositions,
    private val locatorFromLink: (Link) -> Locator?,
) {
    private val orderedPrintedPages: List<Pair<String, Link>> = pageList.mapNotNull { link ->
        link.title?.trim()?.takeIf(String::isNotEmpty)?.let { it to link }
    }
    private val printedPages: Map<String, Link> = buildMap {
        orderedPrintedPages.forEach { (label, link) -> putIfAbsent(label, link) }
    }

    /**
     * Where each printed page falls in the book, in reading order.
     *
     * Built on first use: a page list runs to a mark per printed page and
     * every one of them costs a locator resolution, which is worth paying
     * once the reader opens the dialog and not on every book that is
     * merely opened. Marks sharing a position keep the earliest label, so
     * a chapter whose marks all land on its first position reads as the
     * page it starts on rather than the page it ends on.
     */
    private val printedPagesByPosition: List<Pair<Int, String>> by lazy {
        orderedPrintedPages
            .mapNotNull { (label, link) ->
                locatorFromLink(link)
                    ?.let(positions::resolve)
                    ?.position
                    ?.let { it to label }
            }
            .sortedBy { it.first }
            .distinctBy { it.first }
    }

    /**
     * A page list none of whose marks land anywhere in the book is not a
     * numbering, whatever it declares: every label it offers would be
     * refused. Such a book is asked for the page the footer shows, which
     * it can always answer.
     */
    private val numbering: PageNumbering
        get() = if (printedPagesByPosition.isEmpty()) {
            PageNumbering.POSITION
        } else {
            PageNumbering.PRINTED
        }

    // The endpoints are the ones the book lists, in the order it lists
    // them. A page list is not sorted by position -- front matter in
    // roman numerals is the ordinary case -- so the ends of the range are
    // read off the document, not off the index.
    private val firstLabel: String
        get() = if (numbering == PageNumbering.PRINTED) orderedPrintedPages.first().first else "1"
    private val lastLabel: String
        get() = if (numbering == PageNumbering.PRINTED) {
            orderedPrintedPages.last().first
        } else {
            positions.totalPositions.toString()
        }

    /** The dialog to show for a reader currently on [position]. */
    fun promptAt(position: Int): GoToPagePrompt = GoToPagePrompt(
        numbering = numbering,
        firstLabel = firstLabel,
        lastLabel = lastLabel,
        currentLabel = labelAt(position),
    )

    /**
     * The page the reader is on, in the numbering the dialog asks for.
     *
     * A printed page list rarely starts at the first position — a cover
     * and a title page are before page one is printed — so a reader ahead
     * of no mark at all is told the first page the book prints.
     */
    fun labelAt(position: Int): String = when (numbering) {
        PageNumbering.POSITION ->
            position.coerceIn(1, positions.totalPositions.coerceAtLeast(1)).toString()

        PageNumbering.PRINTED ->
            printedPagesByPosition.lastOrNull { it.first <= position }?.second ?: firstLabel
    }

    /** The chapters the go-to sheet lists, in reading order. */
    val chapters: List<BookChapter> get() = positions.namedChapters

    /**
     * Resolves whatever a reader typed into the go-to field, from
     * [position]: a page, a percentage, a move of so many pages, or the
     * start of a chapter, read as described by [parseGoTo].
     */
    fun resolveAnswer(answer: String, position: Int): GoToDestination? =
        when (val parsed = parseGoTo(answer)) {
            null -> null
            is GoToAnswer.Page -> resolve(parsed.label)
            is GoToAnswer.Percent -> goToPercent(parsed.answer, positions)
            is GoToAnswer.Relative -> goToRelative(parsed.pages, position, positions)
            is GoToAnswer.Text -> resolve(parsed.text)
                ?: chaptersMatching(parsed.text).firstOrNull()?.let(::destinationOf)
        }

    /**
     * The chapters to list under [answer]: all of them, unless the answer
     * is words that name no page, which then filter the list by title.
     */
    fun chaptersFor(answer: String): List<BookChapter> {
        val text = (parseGoTo(answer) as? GoToAnswer.Text)?.text ?: return chapters
        if (resolve(text) != null) return chapters
        return chaptersMatching(text)
    }

    /** The start of [chapter], as a destination. */
    fun destinationOf(chapter: BookChapter): GoToDestination? =
        positions.locatorAt(chapter.firstPosition)?.let(positions::destinationAt)

    private fun chaptersMatching(text: String): List<BookChapter> =
        chapters.filter { it.title.orEmpty().contains(text, ignoreCase = true) }

    /** Returns null when [answer] is not a page this book declares. */
    fun resolve(answer: String): GoToDestination? {
        val label = answer.trim()
        val locator = when (numbering) {
            PageNumbering.PRINTED -> printedPages[label]?.let(locatorFromLink)
            PageNumbering.POSITION -> {
                val position = label.toIntOrNull()
                    ?.takeIf { it in 1..positions.totalPositions }
                    ?: return null
                positions.locatorAt(position)
            }
        } ?: return null
        return positions.destinationAt(locator)
    }
}

/**
 * Resolves a whole percentage of the book a reader can type.
 *
 * The answer is the *first* position the footer would call that
 * percentage, which is the one promise worth keeping here: type the
 * number the footer is showing and the footer still shows it. Rounding
 * the other way lands a page short of the mark, and since the footer
 * truncates, typing 70 would leave 69% on screen — an answer a reader
 * can only read as a refusal, and retype forever.
 *
 * It is also the conservative direction for the prefilled answer.
 * Confirming it untouched goes to where that percentage begins, which is
 * at or a little before where the reader already is, never past it.
 *
 * Decimals are refused: on a five hundred page book a tenth of a percent
 * is half a page, and that precision is what the page dialog is for.
 */
fun goToPercent(answer: String, positions: BookPositions): GoToDestination? {
    val percent = answer.trim().toIntOrNull()?.takeIf { it in 0..100 } ?: return null
    val total = positions.totalPositions
    if (total < 1) return null
    // Integer arithmetic, because the boundary is the whole point: 7% of
    // a hundred steps is 7.000000000000001 in binary floating point, and
    // rounding that up steps a page past the page being asked for.
    val steps = (percent * (total - 1) + 99) / 100
    val locator = positions.locatorAt(1 + steps) ?: return null
    return positions.destinationAt(locator)
}

/** What a go-to answer asks for, before it is looked up in a book. */
sealed interface GoToAnswer {
    /** A page number, or a printed label made only of digits. */
    data class Page(val label: String) : GoToAnswer

    /** A percentage, as typed before its percent sign. */
    data class Percent(val answer: String) : GoToAnswer

    /** So many pages forward, or back when negative. */
    data class Relative(val pages: Int) : GoToAnswer

    /** Anything else: a printed label such as "iv", or words from a chapter title. */
    data class Text(val text: String) : GoToAnswer
}

private val RELATIVE = Regex("""^([+-])\s*(\d{1,6})$""")

/**
 * Reads a go-to answer. A bare number is a page, as everywhere else a
 * reader types one; a percentage carries its sign, and a move carries
 * its direction. Null for a blank answer.
 */
fun parseGoTo(answer: String): GoToAnswer? {
    val text = answer.trim().takeIf(String::isNotEmpty) ?: return null
    if (text.endsWith('%')) return GoToAnswer.Percent(text.dropLast(1).trim())
    RELATIVE.matchEntire(text)?.let { match ->
        val pages = match.groupValues[2].toInt()
        return GoToAnswer.Relative(if (match.groupValues[1] == "-") -pages else pages)
    }
    if (text.all(Char::isDigit)) return GoToAnswer.Page(text)
    return GoToAnswer.Text(text)
}

/**
 * Moves [pages] of the footer's pages from [position], stopping at either
 * end of the book rather than refusing: "+50" ten pages from the end
 * means the end.
 */
fun goToRelative(pages: Int, position: Int, positions: BookPositions): GoToDestination? {
    if (!positions.isUsable) return null
    val target = (position.toLong() + pages).coerceIn(1L, positions.totalPositions.toLong()).toInt()
    return positions.locatorAt(target)?.let(positions::destinationAt)
}

private fun BookPositions.destinationAt(locator: Locator): GoToDestination {
    val position = resolve(locator)?.position
    // A printed page-list link names an anchor and nothing else, so it
    // resolves to its file's first page: right for the chapter, wrong
    // as the page to show.
    val pinned = locator.locations.position != null || locator.locations.progression != null
    return GoToDestination(
        locator = locator,
        chapterTitle = position?.let { chapterAt(it) }?.title,
        position = position.takeIf { pinned },
    )
}
