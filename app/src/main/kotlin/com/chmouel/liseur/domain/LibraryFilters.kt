package com.chmouel.liseur.domain

import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.DownloadState

/**
 * The axis a filter narrows.
 *
 * Options in the same group answer the same question, so they are
 * combined with *or*: ticking every option on an axis says no more than
 * ticking none of them. Different groups are combined with *and*, which
 * is what lets the reader ask for a downloaded book they have not
 * finished — the one thing the old row of exclusive chips could not say.
 */
enum class FilterGroup {
    /** Whether the file is on the device. */
    AVAILABILITY,
    AUDIOBOOK,
    PERSONAL,

    /** How far into the book the reader is. */
    READING,

    /**
     * Not a narrowing of the shelf but a different shelf. Held apart
     * because archived books are out of every other view: the point of
     * putting a book away is not to meet it again while looking for
     * something else.
     */
    PLACE,
}

/** One tickable way of narrowing the library. */
enum class LibraryFilterOption(
    val id: String,
    val group: FilterGroup,
) {
    RATED("rated", FilterGroup.PERSONAL),
    UNRATED("unrated", FilterGroup.PERSONAL),
    DOWNLOADED("downloaded", FilterGroup.AVAILABILITY),
    NOT_DOWNLOADED("not_downloaded", FilterGroup.AVAILABILITY),
    HAS_AUDIOBOOK("has_audiobook", FilterGroup.AUDIOBOOK),
    AUDIOBOOK_DOWNLOADED("audiobook_downloaded", FilterGroup.AUDIOBOOK),

    /** Not opened far enough to leave a trace, and not marked read. */
    UNREAD("unread", FilterGroup.READING),

    /** Started and not finished. */
    IN_PROGRESS("in_progress", FilterGroup.READING),
    FINISHED("finished", FilterGroup.READING),
    WANT_TO_READ("want_to_read", FilterGroup.READING),
    PAUSED("paused", FilterGroup.READING),
    DID_NOT_FINISH("did_not_finish", FilterGroup.READING),

    /** The books archived. */
    ARCHIVED("archived", FilterGroup.PLACE),
    ;

    companion object {
        fun fromId(id: String?): LibraryFilterOption? = entries.firstOrNull { it.id == id }
    }
}

/**
 * How much of a book has to be read before it counts as started, when
 * nothing is known about how long the book is. Roughly a page of a
 * novel, which is the shape of most of a library.
 */
private const val DEFAULT_STARTED_PROGRESSION = 0.01

/**
 * The band a length-derived threshold is held inside.
 *
 * A four-page pamphlet would otherwise have to be a third read before it
 * counted as started, and a thousand-page omnibus would count after two
 * paragraphs. Both are the arithmetic being right and the answer being
 * useless.
 */
private const val MIN_STARTED_PROGRESSION = 0.002
private const val MAX_STARTED_PROGRESSION = 0.05

/**
 * How much of a book has to be read before it counts as started.
 *
 * A locator is written the moment a book is opened, so *any* progress at
 * all would move a book out of Unread for having been glanced at. What
 * counts as a glance depends on the book: one page of a short story is a
 * twentieth of it, and one page of a novel is a rounding error, so the
 * threshold is a page of *this* book wherever its length is known.
 *
 * Only Komga counts pages, so most books fall back to
 * [DEFAULT_STARTED_PROGRESSION]. That is a fair guess for a novel, and
 * the case it is wrong about — a short story in a loose file — is the
 * case where being wrong costs a card in the wrong list for one tap.
 */
fun startedAfter(pageCount: Int?): Double {
    val onePage =
        pageCount?.takeIf { it > 0 }?.let { 1.0 / it }
            ?: return DEFAULT_STARTED_PROGRESSION
    return onePage.coerceIn(MIN_STARTED_PROGRESSION, MAX_STARTED_PROGRESSION)
}

/**
 * Which shelf bucket a book is in, from the three things that decide it.
 *
 * The one rule the shelf filter, the series piles and the book's own
 * page all ask, so a book marked unread cannot be Unread in one place
 * and Started in another. [progression] is how far in the reader got,
 * and [override] is what someone said by hand, which wins over it: a
 * mark is an act, a percentage is a consequence.
 */
fun shelfStateFor(
    book: Book,
    progression: Double?,
    override: FinishedOverride = FinishedOverride.NONE,
): LibraryFilterOption =
    when {
        book.finished -> LibraryFilterOption.FINISHED
        override == FinishedOverride.UNREAD || override == FinishedOverride.WANT_TO_READ -> LibraryFilterOption.UNREAD
        override == FinishedOverride.READING || override == FinishedOverride.PAUSED ||
            override == FinishedOverride.DID_NOT_FINISH -> LibraryFilterOption.IN_PROGRESS
        (progression ?: 0.0) >= startedAfter(book.remotePageCount) -> LibraryFilterOption.IN_PROGRESS
        else -> LibraryFilterOption.UNREAD
    }

/**
 * Everything narrowing the library at once.
 *
 * [groupBySeries] is not one of the [options] because it is a view mode
 * rather than a narrowing: what it changes is not how many cards are on
 * the shelf but what one card stands for.
 */
data class LibraryFilters(
    val options: Set<LibraryFilterOption> = emptySet(),
    val groupBySeries: Boolean = false,
) {
    /** Whether the archive is being looked at rather than the shelf. */
    val archived: Boolean get() = LibraryFilterOption.ARCHIVED in options

    /** Whether anything at all is narrowing the shelf. */
    val isEmpty: Boolean get() = options.isEmpty() && !groupBySeries

    /**
     * Whether finished books are being kept off the shelf by nothing
     * more than the reader not having asked for them.
     *
     * The one place the menu's arithmetic is not what it looks like, so
     * the screens that have to explain themselves ask here rather than
     * working it out again.
     */
    val hidesFinished: Boolean
        get() = !archived && options.none { it.group == FilterGroup.READING || it.group == FilterGroup.AUDIOBOOK }

    fun forHomeShelf(selection: Set<LibraryFilterOption>): LibraryFilters {
        if (LibraryFilterOption.HAS_AUDIOBOOK in selection) return copy(options = selection)
        val kept = options.filterTo(mutableSetOf()) { it.group != FilterGroup.READING && it.group != FilterGroup.AUDIOBOOK }
        return copy(options = kept + selection)
    }

    fun toggle(option: LibraryFilterOption): LibraryFilters {
        if (option in options) return copy(options = options - option)
        // Downloaded audio is a subset of all recordings. Switching between them narrows or widens the shelf.
        val kept = if (option.group == FilterGroup.AUDIOBOOK) {
            options.filterTo(mutableSetOf()) { it.group != FilterGroup.AUDIOBOOK }
        } else options
        return copy(options = kept + option)
    }

    fun acceptsAudio(book: Book, audioDownloaded: Boolean): Boolean = when {
        LibraryFilterOption.AUDIOBOOK_DOWNLOADED in options -> audioDownloaded
        LibraryFilterOption.HAS_AUDIOBOOK in options -> book.hasAudiobook || audioDownloaded
        else -> true
    }

    private fun group(group: FilterGroup): Set<LibraryFilterOption> = options.filterTo(mutableSetOf()) { it.group == group }

    /**
     * Whether a book belongs in this view.
     *
     * [progression] is how far through the book the reader is, which the
     * book row does not know: it lives in the progress table, and the
     * caller has it in hand.
     *
     * With nothing ticked this is every book on the shelf *except* the
     * finished ones — see [hidesFinished].
     */
    fun accepts(
        book: Book,
        progression: Double? = null,
        override: FinishedOverride = FinishedOverride.NONE,
        rated: Boolean = false,
        audioDownloaded: Boolean = false,
    ): Boolean {
        // A book taken off the shelf is off it, whatever else is ticked
        // — including the archived box, which is a different wish.
        // Settings -> Hidden books is the one place it appears, and that
        // list does not come through here.
        if (book.hidden) return false
        // Checked before anything else, and never as one condition among
        // the rest: an archived book is out of every view but its own,
        // however well it matches the others.
        if (book.archived != archived) return false
        if (!acceptsAudio(book, audioDownloaded)) return false

        val personal = group(FilterGroup.PERSONAL)
        if (personal.isNotEmpty() && (if (rated) LibraryFilterOption.RATED else LibraryFilterOption.UNRATED) !in personal) return false

        val availability = group(FilterGroup.AVAILABILITY)
        if (availability.isNotEmpty()) {
            val onDevice =
                book.openableUrl != null ||
                    book.downloadState == DownloadState.DOWNLOADED
            val wanted =
                if (onDevice) {
                    LibraryFilterOption.DOWNLOADED
                } else {
                    LibraryFilterOption.NOT_DOWNLOADED
                }
            if (wanted !in availability) return false
        }

        val state = shelfStateFor(book, progression, override)
        val reading = group(FilterGroup.READING)
        if (reading.isNotEmpty()) {
            val resolved = readingStatusFor(null, override)
            val special = when (override) {
                FinishedOverride.WANT_TO_READ -> LibraryFilterOption.WANT_TO_READ
                FinishedOverride.PAUSED -> LibraryFilterOption.PAUSED
                FinishedOverride.DID_NOT_FINISH -> LibraryFilterOption.DID_NOT_FINISH
                else -> null
            }
            val baseMatch = state in reading &&
                (state != LibraryFilterOption.IN_PROGRESS || resolved.isNextUp())
            if (!baseMatch && special !in reading) return false
        } else if (hidesFinished && state == LibraryFilterOption.FINISHED) {
            // The one asymmetry in the menu, and a deliberate one. An
            // untouched axis narrows nothing everywhere else, but a
            // library is mostly books that have been read, and a shelf
            // led by them is a shelf where what you are reading now is
            // three rows down. So a finished book leaves by itself, the
            // way an archived one does, and the box that brings it back
            // is right there in the menu.
            //
            // Not in the archive, though: a book is usually archived
            // *because* it was finished, and a room emptied by the rule
            // that filled it would be a locked door.
            return false
        }

        return true
    }

    /**
     * The options as one string, for storing.
     *
     * Sorted by declaration order rather than by set order, so the same
     * selection always writes the same string and a rewrite of an
     * unchanged filter does not wake every reader of the settings flow.
     */
    fun serialise(): String {
        val ids = LibraryFilterOption.entries.filter { it in options }.map { it.id }
        val reading = options.filter { it.group == FilterGroup.READING }.toSet()
        // Distinguish an explicit selection from the older all-states filter
        return (ids + if (reading == LEGACY_ALL_READING) listOf("reading_v2") else emptyList()).joinToString(",")
    }

    companion object {
        val None = LibraryFilters()
        private val LEGACY_ALL_READING = setOf(LibraryFilterOption.UNREAD, LibraryFilterOption.IN_PROGRESS, LibraryFilterOption.FINISHED)

        /**
         * Reads back what [serialise] wrote, dropping anything it does
         * not recognise. A filter written by a newer version has to
         * degrade into a wider shelf, never into a crash.
         */
        fun parse(stored: String?): Set<LibraryFilterOption> {
            val options = stored?.split(",")
                ?.mapNotNullTo(mutableSetOf()) { LibraryFilterOption.fromId(it.trim()) }
                ?: mutableSetOf()
            val reading = options.filter { it.group == FilterGroup.READING }.toSet()
            if (reading == LEGACY_ALL_READING && "reading_v2" !in stored.orEmpty().split(",")) {
                options += setOf(LibraryFilterOption.WANT_TO_READ, LibraryFilterOption.PAUSED, LibraryFilterOption.DID_NOT_FINISH)
            }
            return options
        }
    }
}
