package com.chmouel.liseur.data.library

import com.chmouel.liseur.data.db.BookDao
import com.chmouel.liseur.data.db.ReadingProgressDao
import com.chmouel.liseur.data.db.readAtFor
import com.chmouel.liseur.domain.FinishedOverride
import com.chmouel.liseur.domain.ReadingStatus
import com.chmouel.liseur.domain.ReadingStatusChoice
import com.chmouel.liseur.domain.readingStatusFor

/**
 * The one thing that decides whether a book counts as read.
 *
 * Whether a book is finished used to be settled in three places at once —
 * the reader watching the last page go by, the library's own flag, and
 * whatever calibre-web happened to say — with two different thresholds
 * between them. A book could be read on the shelf and unread in sync, and
 * putting one back on the pile by hand was undone the moment it was
 * reopened.
 *
 * Now every one of those routes comes through here, and the library flag
 * is always derived from the same answer rather than kept in parallel.
 */
class FinishedState(
    private val bookDao: BookDao,
    private val progressDao: ReadingProgressDao,
    private val inTransaction: suspend (suspend () -> Unit) -> Unit = { it() },
    private val now: () -> Long = System::currentTimeMillis,
    /** Told of every book someone said they finished, once it is written. */
    private val onFinished: suspend (String) -> Unit = {},
    /** Runs a status choice in the same line as queued position writes. */
    private val inWriteOrder: suspend (suspend () -> Unit) -> Unit = { it() },
    private val hasPendingStatus: suspend (String) -> Boolean = { false },
    /** Told of every status written here by choice or by reaching the end, never of one a partner sent. */
    private val onStatusChosen: suspend (String) -> Unit = {},
    private val beginFinish: () -> () -> Unit = { {} },
) {

    /**
     * Someone said so outright, from the library or the reader.
     *
     * This counts as reading the server has not been told about, so it
     * travels to the other devices like a page turn does, and it takes
     * its place in that queue: a page turned before the tap is on disk
     * first, and one accepted after it lands after it rather than under
     * it.
     */
    fun finishReporter(): () -> Unit = beginFinish()

    suspend fun setFinished(bookUrl: String, finished: Boolean, report: () -> Unit = beginFinish()) {
        val override = if (finished) FinishedOverride.FINISHED else FinishedOverride.UNREAD
        inWriteOrder { writeStatus(bookUrl, override, resetPosition = !finished) }
        if (finished) {
            onFinished(bookUrl)
            runCatching { report() }
        }
        onStatusChosen(bookUrl)
    }

    suspend fun setReadingChoice(
        bookUrl: String,
        choice: ReadingStatusChoice,
        report: () -> Unit = beginFinish(),
        resetPosition: Boolean = choice == ReadingStatusChoice.UNREAD,
    ) {
        inWriteOrder { writeStatus(bookUrl, choice.override, resetPosition, keepUnreadReset = !resetPosition) }
        if (choice == ReadingStatusChoice.FINISHED) {
            onFinished(bookUrl)
            runCatching { report() }
        }
        onStatusChosen(bookUrl)
    }

    /**
     * The reader reached the end of the book, from inside the publisher's
     * own queue: writes straight away, because waiting for that queue
     * from within it would wait for ever. The finish is reported here for
     * the same reason it is reported by [setFinished].
     */
    suspend fun recordFinished(bookUrl: String, report: () -> Unit = beginFinish()) {
        var written = false
        inTransaction {
            val override = progressDao.get(bookUrl)?.override
            if (override == FinishedOverride.WANT_TO_READ || override == FinishedOverride.READING ||
                override == FinishedOverride.PAUSED || override == FinishedOverride.DID_NOT_FINISH ||
                hasPendingStatus(bookUrl)
            ) return@inTransaction
            writeStatus(bookUrl, FinishedOverride.FINISHED, resetPosition = false)
            written = true
        }
        if (written) {
            onFinished(bookUrl)
            runCatching { report() }
            onStatusChosen(bookUrl)
        }
    }

    /**
     * Applies a status from a partner as a new local state without moving the passage,
     * unless the row now belongs to another account.
     *
     * [finishedAt] is when the partner says the book was finished; without
     * it the book counts as finished now.
     *
     * [expectedLocalRevision] pins the whole row: a page turn that landed
     * since the caller looked makes this a refusal, because the reading it
     * would then settle was never weighed against the partner.
     *
     * [handOverOwnership] lets an accepted sync peer settle a status over
     * reading a library account did earlier, taking that account's place
     * as the owner. Without it a book first pulled from calibre-web or
     * Komga would refuse every act the peer sends.
     */
    suspend fun adoptRemoteStatus(
        bookUrl: String,
        expectedStatusRevision: Long,
        account: String,
        override: FinishedOverride,
        status: ReadingStatus,
        finishedAt: Long? = null,
        expectedLocalRevision: Long? = null,
        keepUnreadReset: Boolean = false,
        handOverOwnership: Boolean = false,
    ): Boolean {
        val at = now()
        var applied = false
        inTransaction {
            val progression = progressDao.get(bookUrl)?.totalProgression
            applied = progressDao.adoptFinishedOverride(
                bookUrl = bookUrl,
                expectedStatusRevision = expectedStatusRevision,
                account = account,
                override = override.ordinal,
                status = status.wireName,
                progression = progression,
                now = at,
                expectedLocalRevision = expectedLocalRevision,
                // An undelivered unread reset is a position debt, and only
                // a position acknowledgement retires it: taking a choice
                // from elsewhere must not silence the reset this device
                // still owes.
                keepUnreadReset = keepUnreadReset,
                handOverOwnership = handOverOwnership,
            )
            if (applied) applyFlag(bookUrl, status == ReadingStatus.FINISHED, readAtFor(finishedAt, at))
        }
        return applied
    }

    private suspend fun writeStatus(
        bookUrl: String,
        override: FinishedOverride,
        resetPosition: Boolean,
        keepUnreadReset: Boolean = false,
    ) {
        val at = now()
        inTransaction {
            val row = progressDao.get(bookUrl)
            val progression = if (resetPosition) 0.0 else row?.totalProgression
            val status = readingStatusFor(progression, override, row?.partialCoverage == true)
            progressDao.setFinishedOverride(
                bookUrl = bookUrl,
                override = override.ordinal,
                status = status.wireName,
                progression = progression,
                now = at,
                resetPosition = resetPosition,
                keepUnreadReset = keepUnreadReset,
            )
            applyFlag(bookUrl, status == ReadingStatus.FINISHED, at)
        }
    }

    /**
     * The position moved, so whatever it now implies stands — unless
     * someone has said otherwise, in which case they still have.
     *
     * A newly finished book is dated by when its reading happened, so a
     * book finished long ago on another device does not arrive as
     * finished on the day it synced.
     */
    suspend fun refreshFromProgress(bookUrl: String) {
        val at = now()
        inTransaction {
            val row = progressDao.get(bookUrl) ?: return@inTransaction
            val finished =
                readingStatusFor(row.totalProgression, row.override, row.partialCoverage) ==
                    ReadingStatus.FINISHED
            applyFlag(bookUrl, finished, readAtFor(row.readAt, at))
        }
    }

    /** Keeps the library flag where it was, if it is already right. */
    private suspend fun applyFlag(bookUrl: String, finished: Boolean, at: Long) {
        val book = bookDao.getByUrl(bookUrl) ?: return
        when {
            finished && book.finishedAt == null -> bookDao.setFinishedAt(bookUrl, at)
            !finished && book.finishedAt != null -> bookDao.setFinishedAt(bookUrl, null)
        }
    }
}
