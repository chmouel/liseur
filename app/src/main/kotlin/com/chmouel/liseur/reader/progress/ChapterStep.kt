package com.chmouel.liseur.reader.progress

/**
 * The chapters chapter navigation stops at: the ones the book names.
 *
 * [BookPositions.of] opens a nameless chapter on a cover or a title
 * page, and gives a book with no table of contents a single nameless
 * one. Neither is a chapter a reader asked to skip to, for the same
 * reason [pagesLeftInChapter] does not count to their end.
 */
val BookPositions.namedChapters: List<BookChapter>
    get() = chapters.filterNot { it.title.isNullOrBlank() }

/**
 * Where a previous or next chapter button sends a reader on [position],
 * or null when there is no chapter that way.
 *
 * Back works like a music player's: anywhere past a chapter's first page
 * returns to that first page, and only from the first page does it go to
 * the chapter before. That makes "start this chapter again" one tap, and
 * "the chapter before" two, which is the order they are wanted in.
 */
fun chapterStep(chapters: List<BookChapter>, position: Int, forward: Boolean): Int? {
    if (forward) return chapters.firstOrNull { it.firstPosition > position }?.firstPosition
    val current = chapters.lastOrNull { it.firstPosition <= position } ?: return null
    if (position > current.firstPosition) return current.firstPosition
    return chapters.lastOrNull { it.firstPosition < position }?.firstPosition
}

/** The 1-based number of the named chapter holding [position], or null outside all of them. */
fun chapterNumberAt(chapters: List<BookChapter>, position: Int): Int? =
    chapters.indexOfFirst { position in it.firstPosition..it.lastPosition }
        .takeIf { it >= 0 }
        ?.plus(1)

/**
 * Where the next chapter step should count from while an earlier one is
 * still on its way.
 *
 * A jump takes a moment to be reported, and until it is the reader's
 * position is still the one the step left from. Two quick taps on
 * Previous would otherwise both restart the same chapter. Until the
 * reader [reported] anywhere else, the next step counts from where the
 * last one was going; a jump that never arrives stops counting after
 * [patienceMillis].
 */
class PendingChapterStep(private val patienceMillis: Long = 2_000) {
    private var from = -1
    private var to = -1
    private var sentAt = 0L

    fun baseline(reported: Int, now: Long): Int {
        if (from >= 0 && reported == from && now - sentAt < patienceMillis) return to
        from = -1
        return reported
    }

    /** The reader is on [position]; a step that left from elsewhere has landed. */
    fun reported(position: Int) {
        if (position != from) from = -1
    }

    fun sent(from: Int, to: Int, now: Long) {
        this.from = from
        this.to = to
        sentAt = now
    }
}
