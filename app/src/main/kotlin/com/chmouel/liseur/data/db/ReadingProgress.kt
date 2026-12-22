package com.chmouel.liseur.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.chmouel.liseur.data.CanonicalJson
import com.chmouel.liseur.data.remote.OpenBooks
import com.chmouel.liseur.domain.FinishedOverride
import com.chmouel.liseur.domain.NarrativeCoverage
import com.chmouel.liseur.domain.readingStatusFor
import com.chmouel.liseur.reader.progress.ReadingPace

/**
 * Last reading position for a book, keyed by the book's URL
 * (a `content://` or `file://` URL until the library phase lands).
 * The position itself is a serialized Readium Locator.
 *
 * Three groups of columns exist purely so this can be reconciled with a
 * calibre-web server without guessing:
 *
 * - **Revisions.** [localRevision] counts genuinely local writes and is
 *   never set from remote data; [ackedRevision] only ever moves to a
 *   revision the server confirmed it received. A row is *dirty* — has
 *   reading the server has not seen — exactly when the first exceeds the
 *   second. Timestamps cannot do this job: wall clocks move backwards,
 *   and the server stamps its own.
 * - **Independent change counters.** [positionRevision] changes only
 *   when the passage changes; [statusRevision] changes only when someone
 *   changes reading status. Exact-position sync can therefore retain its
 *   verified CFI when a reader marks a book read. Marking unread resets
 *   the passage and changes both counters.
 * - **The baseline** ([agreedProgression], [agreedStatus]). The last
 *   state both sides agreed on. Without it, deliberately going back to
 *   reread is indistinguishable from the other device being further on.
 * - **The pending remote state.** The sync feed is incremental and its
 *   token is destructive: once the token moves past a change the server
 *   will never mention it again. So anything it reports is written here
 *   before the token is committed, and survives process death.
 */
@Entity(tableName = "reading_progress")
data class ReadingProgress(
    @PrimaryKey @ColumnInfo(name = "book_url") val bookUrl: String,
    @ColumnInfo(name = "locator_json") val locatorJson: String,
    @ColumnInfo(name = "total_progression") val totalProgression: Double?,
    /** Legacy v1 pace in positions per minute. Kept only for schema history. */
    @ColumnInfo(name = "reading_speed") val readingSpeed: Double? = null,
    @ColumnInfo(name = "reading_seconds_per_position")
    val readingSecondsPerPosition: Double? = null,
    @ColumnInfo(name = "reading_pace_samples", defaultValue = "0")
    val readingPaceSamples: Int = 0,
    @ColumnInfo(name = "reading_pace_elapsed_ms", defaultValue = "0")
    val readingPaceElapsedMs: Long = 0,
    @ColumnInfo(name = "reading_pace_evidence", defaultValue = "0")
    val readingPaceEvidence: Double = 0.0,
    /** When this device last touched the position. */
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /**
     * When the reading this position records actually happened, on
     * whichever device did it. Null when nothing better than
     * [updatedAt] is known.
     *
     * [updatedAt] is when this device last wrote the row, which for a
     * position taken from a server is when it heard about the reading
     * rather than when the reading happened. Ordering a shelf by that
     * files a year of imported history under "just now", and files it
     * again in a different order the next time a batch arrives. So a
     * pull records the other device's own timestamp here, and the shelf
     * reads this.
     */
    @ColumnInfo(name = "read_at") val readAt: Long? = null,
    /** Reading status as calibre-web's Kobo sync understands it. */
    @ColumnInfo(name = "status") val status: String? = null,
    /** When this position was last agreed with the server, if ever. */
    @ColumnInfo(name = "synced_at") val syncedAt: Long? = null,
    @ColumnInfo(name = "local_revision", defaultValue = "0")
    val localRevision: Long = 0,
    @ColumnInfo(name = "acked_revision", defaultValue = "0")
    val ackedRevision: Long = 0,
    @ColumnInfo(name = "agreed_locator_json") val agreedLocatorJson: String? = null,
    @ColumnInfo(name = "agreed_progression") val agreedProgression: Double? = null,
    @ColumnInfo(name = "agreed_status") val agreedStatus: String? = null,
    /** Which account the baseline was agreed with. */
    @ColumnInfo(name = "agreed_account") val agreedAccount: String? = null,
    @ColumnInfo(name = "pending_progression") val pendingProgression: Double? = null,
    /** Exact locator paired with [pendingProgression], when the peer supplied one. */
    @ColumnInfo(name = "pending_locator_json") val pendingLocatorJson: String? = null,
    @ColumnInfo(name = "pending_status") val pendingStatus: String? = null,
    @ColumnInfo(name = "pending_updated_at") val pendingUpdatedAt: Long? = null,
    /** Which account reported the pending state. */
    @ColumnInfo(name = "pending_account") val pendingAccount: String? = null,
    /** Which account this reading was last agreed with. Provenance. */
    @ColumnInfo(name = "owner_account") val ownerAccount: String? = null,
    /** The server's own timestamp, for display. Never compared with ours. */
    @ColumnInfo(name = "remote_updated_at") val remoteUpdatedAt: Long? = null,
    /**
     * Whether someone has said outright that this book is read or unread,
     * as opposed to its position implying it. Stored as the ordinal of
     * [com.chmouel.liseur.domain.FinishedOverride].
     */
    @ColumnInfo(name = "finished_override", defaultValue = "0")
    val finishedOverride: Int = 0,
    /** Changes only when someone explicitly changes the reading status. */
    @ColumnInfo(name = "status_revision", defaultValue = "0")
    val statusRevision: Long = 0,
    /** Changes only when the saved passage changes, not when status changes. */
    @ColumnInfo(name = "position_revision", defaultValue = "0")
    val positionRevision: Long = 0,
    /** Revision of the last move when subsequent checkpoints saved the same position. */
    @ColumnInfo(name = "last_move_revision") val lastMoveRevision: Long? = null,
    @ColumnInfo(name = "peak_progression") val peakProgression: Double? = null,
    @ColumnInfo(name = "peak_locator") val peakLocator: String? = null,
    @ColumnInfo(name = "peak_revision") val peakRevision: Long? = null,
    @ColumnInfo(name = "peak_at") val peakAt: Long? = null,
    @ColumnInfo(name = "peak_edition") val peakEdition: String? = null,
    /**
     * The local revision at which this device marked the book unread and
     * reset its place. Unlike the unread mark it survives reading on, so a
     * peer that has not acknowledged this revision still owes the reset.
     */
    @ColumnInfo(name = "unread_reset_revision") val unreadResetRevision: Long? = null,
    /**
     * Whether the recording [totalProgression] came from covers the whole
     * narrative. Null means unknown, which is every position read as an
     * ebook. A partial recording never finishes the book.
     */
    @ColumnInfo(name = "coverage") val coverage: String? = null,
    /**
     * Whether the recording the peak came from covered the whole
     * narrative.
     *
     * Kept apart from [coverage] because the two stop describing the same
     * reading as soon as the reader turns back: a peak of 0.998 forwarded
     * as a full recording finishes the book on whichever device takes it.
     */
    @ColumnInfo(name = "peak_coverage") val peakCoverage: String? = null,
    /**
     * The highest status revision this device no longer expects anybody
     * to hear.
     *
     * Retirement raises it to the choice in force and never lowers it, so
     * the revision itself stays monotonic: a status op id derives from it,
     * and reusing one would name an op the server may already hold. A
     * choice made after a retirement lands above it and is owed normally.
     */
    @ColumnInfo(name = "status_retired_revision", defaultValue = "0")
    val statusRetiredRevision: Long = 0,
) {
    val narrativeCoverage: NarrativeCoverage?
        get() = NarrativeCoverage.fromWire(coverage)

    val partialCoverage: Boolean
        get() = narrativeCoverage == NarrativeCoverage.PARTIAL

    val peakNarrativeCoverage: NarrativeCoverage?
        get() = NarrativeCoverage.fromWire(peakCoverage)

    /** True when this device has read on since the server last confirmed. */
    val isDirty: Boolean get() = localRevision > ackedRevision

    /** True when the choice in force was retired rather than delivered. */
    val statusRetired: Boolean get() = statusRevision <= statusRetiredRevision

    /** True when a remote state is waiting to be settled. */
    val hasPending: Boolean get() = pendingAccount != null

    fun hasPendingUnreadReset(ackedRevision: Long = this.ackedRevision): Boolean =
        unreadResetRevision != null && unreadResetRevision > ackedRevision

    /** What someone has said about this book being read, if anything. */
    val override: com.chmouel.liseur.domain.FinishedOverride
        get() =
            com.chmouel.liseur.domain.FinishedOverride
                .fromStored(finishedOverride)

    /** The versioned pace learned for this book, excluding legacy v1 data. */
    val readingPace: ReadingPace
        get() =
            ReadingPace.of(
                secondsPerPosition = readingSecondsPerPosition,
                samples = readingPaceSamples,
                elapsedMs = readingPaceElapsedMs,
                evidence = readingPaceEvidence,
            )

    val hasSavedPlace: Boolean
        get() = hasSavedPlace(locatorJson, totalProgression)

    companion object {
        const val EMPTY_LOCATOR = "{}"

        fun hasSavedPlace(locatorJson: String?, totalProgression: Double?): Boolean =
            (locatorJson != null && locatorJson != EMPTY_LOCATOR) || totalProgression != null
    }
}

/** When a book was last read, on this device or another one. */
data class BookReadAt(
    @ColumnInfo(name = "book_url") val bookUrl: String,
    @ColumnInfo(name = "read_at") val readAt: Long,
)

/** How far through a book the reader is, if anything is known. */
data class BookProgression(
    @ColumnInfo(name = "book_url") val bookUrl: String,
    @ColumnInfo(name = "total_progression") val totalProgression: Double?,
    @ColumnInfo(name = "finished_override") val finishedOverride: Int = 0,
    @ColumnInfo(name = "coverage") val coverage: String? = null,
) {
    val override: com.chmouel.liseur.domain.FinishedOverride
        get() =
            com.chmouel.liseur.domain.FinishedOverride
                .fromStored(finishedOverride)

    val partialCoverage: Boolean
        get() = NarrativeCoverage.fromWire(coverage) == NarrativeCoverage.PARTIAL
}

@Dao
abstract class ReadingProgressDao {
    /**
     * The books being read right now, shared with the reader.
     *
     * Room hands every caller the same instance of this DAO, so a
     * default here is one object app-wide without any wiring: the
     * reader tells it a book is open, and the unattended writes below
     * decline while it is.
     */
    val openBooks = OpenBooks()

    interface RemotePullObserver {
        fun onRemotePull(bookUrl: String, beforeRevision: Long?, adoptedRevision: Long)
        fun onLocalMove(bookUrl: String)
    }

    @Volatile
    var remotePullObserver: RemotePullObserver? = null

    @Query("SELECT position_revision FROM reading_progress WHERE book_url = :bookUrl")
    protected abstract suspend fun positionRevision(bookUrl: String): Long?

    /**
     * Throws away everything remembered about a book: where you were, the
     * baseline both sides agreed on, and anything the server reported.
     * For when the file at a path turns out to hold a different book, so
     * none of it describes anything that still exists.
     */
    @Query("SELECT locator_json FROM reading_progress WHERE book_url = :bookUrl AND total_progression IS :progression")
    protected abstract suspend fun storedLocator(bookUrl: String, progression: Double?): String?

    private suspend fun comparisonLocator(bookUrl: String, incoming: String?, progression: Double?): String =
        matchingLocator(storedLocator(bookUrl, progression), incoming ?: ReadingProgress.EMPTY_LOCATOR)

    @Query("DELETE FROM reading_progress WHERE book_url = :bookUrl")
    abstract suspend fun forget(bookUrl: String)

    @Query("SELECT * FROM reading_progress WHERE book_url = :bookUrl")
    abstract suspend fun get(bookUrl: String): ReadingProgress?

    /**
     * Starts the furthest over from where this device is now, as if
     * nothing further had ever been read. The current place keeps its
     * revision, so it is still an authored peak if the reader goes back.
     */
    @Query(
        """
        UPDATE reading_progress SET
            peak_progression = total_progression,
            peak_locator = CASE WHEN total_progression IS NULL THEN NULL ELSE locator_json END,
            peak_at = CASE WHEN total_progression IS NULL THEN NULL ELSE updated_at END,
            peak_revision = CASE WHEN total_progression IS NULL THEN NULL ELSE local_revision END,
            peak_edition = CASE WHEN total_progression IS NULL THEN NULL ELSE :edition END,
            peak_coverage = CASE WHEN total_progression IS NULL THEN NULL ELSE coverage END
        WHERE book_url = :bookUrl
        """,
    )
    abstract suspend fun resetPeak(
        bookUrl: String,
        edition: String?,
    )

    @Query(
        """
        UPDATE reading_progress SET
            locator_json = :locatorJson,
            total_progression = :progression,
            coverage = NULL,
            updated_at = :now,
            local_revision = local_revision + 1,
            last_move_revision = CASE
                WHEN locator_json = :comparisonLocator AND total_progression IS :progression
                THEN COALESCE(last_move_revision, position_revision) ELSE NULL END,
            position_revision = position_revision + 1
        WHERE book_url = :bookUrl AND position_revision = :expectedRevision
            AND locator_json = :expectedLocator
        """,
    )
    protected abstract suspend fun adoptBookOrbitPositionIfUnchanged(
        bookUrl: String,
        expectedRevision: Long,
        expectedLocator: String,
        locatorJson: String,
        progression: Double,
        now: Long,
        comparisonLocator: String = matchingLocator(expectedLocator, locatorJson),
    ): Int

    open suspend fun adoptBookOrbitPosition(
        bookUrl: String,
        expectedRevision: Long,
        expectedLocator: String,
        locatorJson: String,
        progression: Double,
        now: Long,
        comparisonLocator: String = matchingLocator(expectedLocator, locatorJson),
    ): Int {
        val changed = adoptBookOrbitPositionIfUnchanged(
            bookUrl = bookUrl,
            expectedRevision = expectedRevision,
            expectedLocator = expectedLocator,
            locatorJson = locatorJson,
            progression = progression,
            now = now,
            comparisonLocator = comparisonLocator,
        )
        if (changed > 0) remotePullObserver?.onRemotePull(bookUrl, expectedRevision, expectedRevision + 1L)
        return changed
    }

    @Query("SELECT * FROM reading_progress WHERE book_url = :bookUrl")
    abstract fun observe(bookUrl: String): kotlinx.coroutines.flow.Flow<ReadingProgress?>

    @Query("SELECT * FROM reading_progress")
    abstract suspend fun getAll(): List<ReadingProgress>

    @Query(
        """
        SELECT p.book_url FROM reading_progress p
        LEFT JOIN sync_peer_state s ON s.book_url = p.book_url AND s.peer_id = :peerId
        WHERE p.local_revision > COALESCE(s.acked_revision, 0)
           OR (p.status_revision > p.status_retired_revision AND p.status_revision > COALESCE(s.acked_status_revision, 0))
           OR (p.total_progression IS NOT NULL AND p.peak_revision IS NOT NULL
               AND p.peak_progression IS NOT NULL AND p.peak_at IS NOT NULL)
        UNION
        SELECT book_url FROM sync_peer_state
        WHERE peer_id = :peerId AND (has_pending = 1 OR has_pending_status = 1)
        """,
    )
    abstract suspend fun positionSyncCandidates(peerId: String): List<String>

    @Query("SELECT * FROM reading_progress ORDER BY book_url LIMIT 32")
    abstract suspend fun firstBackupPage(): List<ReadingProgress>

    @Query("SELECT * FROM reading_progress WHERE book_url > :lastUrl ORDER BY book_url LIMIT 32")
    abstract suspend fun nextBackupPage(lastUrl: String): List<ReadingProgress>

    @Query("UPDATE reading_progress SET read_at = :readAt WHERE book_url = :bookUrl")
    abstract suspend fun restoreBackupReadAt(
        bookUrl: String,
        readAt: Long,
    )

    @Transaction
    open suspend fun restoreBackupPosition(
        bookUrl: String,
        locatorJson: String,
        progression: Double?,
        readAt: Long,
        now: Long,
        coverage: String? = null,
    ) {
        val previous = get(bookUrl)
        val partial = NarrativeCoverage.fromWire(coverage) == NarrativeCoverage.PARTIAL
        val status =
            com.chmouel.liseur.domain
                .readingStatusFor(
                    progression,
                    previous?.override ?: com.chmouel.liseur.domain.FinishedOverride.NONE,
                    partialCoverage = partial,
                ).wireName
        recordLocal(bookUrl, locatorJson, progression, null, null, null, null, status, now, peakCoverage = coverage)
        restoreBackupReadAt(bookUrl, readAt.coerceAtMost(now))
    }

    /**
     * When each book was last read. The position is written both by
     * turning a page here and by taking one from the server, so this is
     * the last time a book was read anywhere, not just on this device.
     *
     * It is the reading's own time, not the time this device wrote it
     * down: a position pulled from another phone keeps the timestamp
     * that phone recorded, so importing old reading reproduces the
     * order it was read in instead of inventing one from the moment the
     * sync happened to run.
     *
     * A row with neither a progression nor a locator is left out. Such a
     * row records no reading — it is made to exist by a pull that then
     * declined to apply, or by a remote state waiting to be settled —
     * and reporting one would tell the shelf the book is being read.
     */
    @Query(
        """
        SELECT book_url, COALESCE(read_at, updated_at) AS read_at
        FROM reading_progress
        WHERE total_progression IS NOT NULL OR locator_json != '{}'
        """,
    )
    abstract fun observeReadAt(): kotlinx.coroutines.flow.Flow<List<BookReadAt>>

    /** [observeReadAt], asked once, for deciding what to sync first. */
    @Query(
        """
        SELECT book_url, COALESCE(read_at, updated_at) AS read_at
        FROM reading_progress
        WHERE total_progression IS NOT NULL OR locator_json != '{}'
        """,
    )
    abstract suspend fun readAtOnce(): List<BookReadAt>

    /**
     * How far through each book the reader is, watched.
     *
     * Only the two columns the statistics need. A whole
     * [ReadingProgress] row per book would carry every sync column with
     * it and make the dashboard rebuild whenever a token moved.
     */
    @Query("SELECT book_url, total_progression, finished_override, coverage FROM reading_progress")
    abstract fun observeProgressions(): kotlinx.coroutines.flow.Flow<List<BookProgression>>

    @Upsert
    abstract suspend fun upsert(progress: ReadingProgress)

    /**
     * Records a position read on this device, bumping the revision in the
     * same statement.
     *
     * Never reading the row into Kotlin is the point. Reading it back and
     * writing it whole lets two page turns interleave, and lets a stale
     * `synced_at` be carried back over a fresh acknowledgement. Everything
     * to do with the server — the baseline, the pending state, the
     * acknowledgement — is deliberately left alone here.
     *
     * It is an update followed, only if the book has never been opened, by
     * an insert, rather than the single upsert this used to be. Upserts
     * need SQLite 3.24, which arrived in Android 10; on anything older the
     * statement failed and every page turn raised "the reading position
     * could not be saved". The two statements share one transaction, so
     * they are still indivisible.
     *
     * [peakCoverage] is the coverage of the recording this place came
     * from, and rides on the peak when this place becomes one. A page
     * turned here is an ebook's and says nothing, so it defaults to none.
     */
    @Query(
        """
        UPDATE reading_progress SET
            locator_json = :locatorJson,
            total_progression = :progression,
            reading_seconds_per_position =
                COALESCE(:readingSecondsPerPosition, reading_seconds_per_position),
            reading_pace_samples = COALESCE(:readingPaceSamples, reading_pace_samples),
            reading_pace_elapsed_ms =
                COALESCE(:readingPaceElapsedMs, reading_pace_elapsed_ms),
            reading_pace_evidence =
                COALESCE(:readingPaceEvidence, reading_pace_evidence),
            updated_at = :updatedAt,
            read_at = :readAt,
            status = :status,
            coverage = :peakCoverage,
            peak_locator = CASE WHEN :progression BETWEEN 0 AND 1 AND
                (peak_progression IS NULL OR :progression > peak_progression)
                THEN :locatorJson ELSE peak_locator END,
            peak_revision = CASE WHEN :progression BETWEEN 0 AND 1 AND
                (peak_progression IS NULL OR :progression > peak_progression)
                THEN local_revision + 1 ELSE peak_revision END,
            peak_at = CASE WHEN :progression BETWEEN 0 AND 1 AND
                (peak_progression IS NULL OR :progression > peak_progression)
                THEN :updatedAt ELSE peak_at END,
            peak_edition = CASE WHEN :progression BETWEEN 0 AND 1 AND
                (peak_progression IS NULL OR :progression > peak_progression)
                THEN COALESCE(
                    (SELECT sha256 FROM book_fingerprint WHERE book_url = :bookUrl),
                    (SELECT MIN(edition_sha) FROM work_alias WHERE book_url = :bookUrl
                        AND (confirmed = 1 OR confidence = 'high')
                        GROUP BY book_url HAVING COUNT(DISTINCT edition_sha) = 1))
                ELSE peak_edition END,
            peak_progression = CASE WHEN :progression BETWEEN 0 AND 1 AND
                (peak_progression IS NULL OR :progression > peak_progression)
                THEN :progression ELSE peak_progression END,
            peak_coverage = CASE WHEN :progression BETWEEN 0 AND 1 AND
                (peak_progression IS NULL OR :progression > peak_progression)
                THEN :peakCoverage ELSE peak_coverage END,
            local_revision = local_revision + 1,
            last_move_revision = CASE
                WHEN locator_json = :comparisonLocator AND total_progression IS :progression
                THEN COALESCE(last_move_revision, position_revision) ELSE NULL END,
            position_revision = position_revision + 1
        WHERE book_url = :bookUrl
        """,
    )
    abstract suspend fun updateLocal(
        bookUrl: String,
        locatorJson: String,
        progression: Double?,
        readingSecondsPerPosition: Double?,
        readingPaceSamples: Int?,
        readingPaceElapsedMs: Long?,
        readingPaceEvidence: Double?,
        status: String?,
        updatedAt: Long,
        readAt: Long,
        peakCoverage: String? = null,
        comparisonLocator: String = locatorJson,
    ): Int

    @Query(
        """
        INSERT OR IGNORE INTO reading_progress (
            book_url, locator_json, total_progression, reading_speed,
            reading_seconds_per_position, reading_pace_samples,
            reading_pace_elapsed_ms, reading_pace_evidence,
            updated_at, read_at, status, synced_at, local_revision, acked_revision,
            position_revision, peak_progression, peak_locator, peak_revision, peak_at, peak_edition,
            coverage, peak_coverage
        )
        VALUES (:bookUrl, :locatorJson, :progression, NULL,
                :readingSecondsPerPosition, COALESCE(:readingPaceSamples, 0),
                COALESCE(:readingPaceElapsedMs, 0), COALESCE(:readingPaceEvidence, 0),
                :updatedAt, :readAt, :status, NULL, 1, 0, 1,
                CASE WHEN :progression BETWEEN 0 AND 1 THEN :progression END,
                CASE WHEN :progression BETWEEN 0 AND 1 THEN :locatorJson END,
                CASE WHEN :progression BETWEEN 0 AND 1 THEN 1 END,
                CASE WHEN :progression BETWEEN 0 AND 1 THEN :updatedAt END,
                COALESCE(
                    (SELECT sha256 FROM book_fingerprint WHERE book_url = :bookUrl),
                    (SELECT MIN(edition_sha) FROM work_alias WHERE book_url = :bookUrl
                        AND (confirmed = 1 OR confidence = 'high')
                        GROUP BY book_url HAVING COUNT(DISTINCT edition_sha) = 1)),
                :peakCoverage, CASE WHEN :progression BETWEEN 0 AND 1 THEN :peakCoverage END)
        """,
    )
    abstract suspend fun insertLocal(
        bookUrl: String,
        locatorJson: String,
        progression: Double?,
        readingSecondsPerPosition: Double?,
        readingPaceSamples: Int?,
        readingPaceElapsedMs: Long?,
        readingPaceEvidence: Double?,
        status: String?,
        updatedAt: Long,
        readAt: Long,
        peakCoverage: String? = null,
    )

    @Query(
        """
        UPDATE reading_progress SET finished_override = 0, status_revision = status_revision + 1
        WHERE book_url = :bookUrl AND finished_override = 2
        """,
    )
    protected abstract suspend fun clearUnreadOverride(bookUrl: String)

    @Transaction
    open suspend fun recordLocal(
        bookUrl: String,
        locatorJson: String,
        progression: Double?,
        readingSecondsPerPosition: Double?,
        readingPaceSamples: Int?,
        readingPaceElapsedMs: Long?,
        readingPaceEvidence: Double?,
        status: String?,
        updatedAt: Long,
        // When the reading happened, if not when it is written.
        readAt: Long = updatedAt,
        resumesReading: Boolean = false,
        peakCoverage: String? = null,
    ) {
        val savedStatus = if (resumesReading) {
            clearUnreadOverride(bookUrl)
            readingStatusFor(
                progression,
                FinishedOverride.fromStored(overrideFor(bookUrl)),
                partialCoverage = NarrativeCoverage.fromWire(peakCoverage) == NarrativeCoverage.PARTIAL,
            ).wireName
        } else status
        val updated =
            updateLocal(
                bookUrl = bookUrl,
                comparisonLocator = comparisonLocator(bookUrl, locatorJson, progression),
                locatorJson = locatorJson,
                progression = progression,
                readingSecondsPerPosition = readingSecondsPerPosition,
                readingPaceSamples = readingPaceSamples,
                readingPaceElapsedMs = readingPaceElapsedMs,
                readingPaceEvidence = readingPaceEvidence,
                status = savedStatus,
                updatedAt = updatedAt,
                readAt = readAt,
                peakCoverage = peakCoverage,
            )
        if (updated == 0) {
            insertLocal(
                bookUrl = bookUrl,
                locatorJson = locatorJson,
                progression = progression,
                readingSecondsPerPosition = readingSecondsPerPosition,
                readingPaceSamples = readingPaceSamples,
                readingPaceElapsedMs = readingPaceElapsedMs,
                readingPaceEvidence = readingPaceEvidence,
                status = savedStatus,
                updatedAt = updatedAt,
                readAt = readAt,
                peakCoverage = peakCoverage,
            )
        }
        remotePullObserver?.onLocalMove(bookUrl)
    }

    // -- The pending remote state, and the feed's durability ---------------

    /**
     * Lands a state the server reported. Called before the sync token is
     * committed, so nothing the server said can be lost by the token
     * moving past it.
     */
    @Query(
        """
        UPDATE reading_progress SET
            pending_progression = :progression,
            pending_locator_json = :locatorJson,
            pending_status = :status,
            pending_updated_at = :remoteUpdatedAt,
            pending_account = :account
        WHERE book_url = :bookUrl
        """,
    )
    abstract suspend fun updatePending(
        bookUrl: String,
        progression: Double?,
        status: String?,
        remoteUpdatedAt: Long?,
        account: String,
        locatorJson: String? = null,
    ): Int

    @Query(
        """
        INSERT OR IGNORE INTO reading_progress (
            book_url, locator_json, total_progression, updated_at,
            local_revision, acked_revision,
            pending_progression, pending_locator_json,
            pending_status, pending_updated_at, pending_account
        )
        VALUES (:bookUrl, '{}', NULL, :now, 0, 0,
                :progression, :locatorJson, :status, :remoteUpdatedAt, :account)
        """,
    )
    abstract suspend fun insertPending(
        bookUrl: String,
        progression: Double?,
        status: String?,
        remoteUpdatedAt: Long?,
        account: String,
        now: Long,
        locatorJson: String? = null,
    )

    @Transaction
    open suspend fun persistPending(
        bookUrl: String,
        progression: Double?,
        status: String?,
        remoteUpdatedAt: Long?,
        account: String,
        now: Long,
        locatorJson: String? = null,
    ) {
        val updated =
            updatePending(
                bookUrl = bookUrl,
                progression = progression,
                status = status,
                remoteUpdatedAt = remoteUpdatedAt,
                account = account,
                locatorJson = locatorJson,
            )
        if (updated == 0) {
            insertPending(
                bookUrl = bookUrl,
                progression = progression,
                status = status,
                remoteUpdatedAt = remoteUpdatedAt,
                account = account,
                now = now,
                locatorJson = locatorJson,
            )
        }
    }

    /** Every row still holding an unsettled state from this account. */
    @Query("SELECT * FROM reading_progress WHERE pending_account = :account")
    abstract suspend fun pendingFor(account: String): List<ReadingProgress>

    @Query(
        """
        UPDATE reading_progress SET
            pending_progression = NULL, pending_locator_json = NULL, pending_status = NULL,
            pending_updated_at = NULL, pending_account = NULL
        WHERE book_url = :bookUrl
        """,
    )
    abstract suspend fun clearPending(bookUrl: String)

    // -- Settling a book --------------------------------------------------

    /**
     * Takes the server's position, but only if this device has not read on
     * in the meantime.
     *
     * A page turn can land between reconciliation reading the row and this
     * write. Applying anyway would both overwrite that page turn and mark
     * it acknowledged, losing it with no trace. So the write is conditional
     * on the revision that was inspected, and the caller treats a refusal
     * as what it now is: a conflict, with the remote state still on disk.
     *
     * [locatorJson] is the exact place the server was left at, for the
     * servers that keep one. A percentage can only reopen a book roughly
     * where it was; a locator reopens it on the right word. Servers that
     * have nothing so precise to offer pass null, which invalidates the
     * old locator so it cannot be mistaken for the newly adopted place.
     *
     * The revision goes up, and the acknowledgement goes up with it, so
     * this partner still counts as in step while every *other* partner
     * sees new local reading to be told about. A pull that left the
     * counter alone would be invisible to them, and a position that
     * arrived from one server would never reach the next.
     *
     * Returns false when the row moved on and nothing was applied.
     */
    @Transaction
    open suspend fun applyPull(
        bookUrl: String,
        expectedRevision: Long,
        progression: Double,
        status: String,
        account: String,
        remoteUpdatedAt: Long?,
        now: Long,
        locatorJson: String? = null,
    ): Boolean {
        val before = positionRevision(bookUrl)
        val applied =
            applyPullIfUnchanged(
                bookUrl = bookUrl,
                comparisonLocator = comparisonLocator(bookUrl, locatorJson, progression),
                expectedRevision = expectedRevision,
                progression = progression,
                status = status,
                account = account,
                remoteUpdatedAt = remoteUpdatedAt,
                now = now,
                readAt = readAtFor(remoteUpdatedAt, now),
                locatorJson = locatorJson,
            )
        if (applied > 0) {
            clearPending(bookUrl)
            remotePullObserver?.onRemotePull(bookUrl, before, (before ?: 0L) + 1L)
        }
        return applied > 0
    }

    @Query(
        """
        UPDATE reading_progress SET
            total_progression = :progression,
            locator_json = COALESCE(:locatorJson, '{}'),
            status = :status,
            coverage = NULL,
            updated_at = :now,
            read_at = :readAt,
            synced_at = :now,
            remote_updated_at = :remoteUpdatedAt,
            agreed_progression = :progression,
            agreed_locator_json = :locatorJson,
            agreed_status = :status,
            agreed_account = :account,
            owner_account = :account,
            local_revision = local_revision + 1,
            last_move_revision = CASE
                WHEN locator_json = :comparisonLocator AND total_progression IS :progression
                THEN COALESCE(last_move_revision, position_revision) ELSE NULL END,
            position_revision = position_revision + 1,
            acked_revision = local_revision + 1
        WHERE book_url = :bookUrl AND local_revision = :expectedRevision
        """,
    )
    protected abstract suspend fun applyPullIfUnchanged(
        bookUrl: String,
        expectedRevision: Long,
        progression: Double,
        status: String,
        account: String,
        remoteUpdatedAt: Long?,
        now: Long,
        readAt: Long,
        locatorJson: String?,
        comparisonLocator: String,
    ): Int

    /**
     * Records that the server accepted a position.
     *
     * The baseline becomes exactly what was sent, unconditionally: the
     * server holds it now, whatever has happened here since. The
     * acknowledgement moves only to the revision that was sent — if a
     * page turn landed while the request was in flight, it stays behind
     * that page turn and the row is still dirty for the next run. Two different conditions, deliberately, but
     * one transaction: a half-written row here is a lost position.
     */
    @Transaction
    open suspend fun ackPush(
        bookUrl: String,
        sentRevision: Long,
        progression: Double?,
        status: String,
        account: String,
        now: Long,
        locatorJson: String? = null,
    ) {
        setBaseline(bookUrl, progression, status, account, now, locatorJson)
        ackRevision(bookUrl, sentRevision)
        clearPending(bookUrl)
    }

    @Query(
        """
        UPDATE reading_progress SET
            agreed_progression = :progression,
            agreed_locator_json = :locatorJson,
            agreed_status = :status,
            agreed_account = :account,
            owner_account = :account,
            synced_at = :now
        WHERE book_url = :bookUrl
        """,
    )
    protected abstract suspend fun setBaseline(
        bookUrl: String,
        progression: Double?,
        status: String,
        account: String,
        now: Long,
        locatorJson: String? = null,
    )

    /**
     * Acknowledges the revision that was sent, never one after it, so a
     * page turn made while the request was in flight stays dirty. What
     * was sent, such as an unread reset, still counts as delivered.
     */
    @Query(
        """
        UPDATE reading_progress
        SET acked_revision = :sentRevision
        WHERE book_url = :bookUrl AND acked_revision < :sentRevision
            AND local_revision >= :sentRevision
        """,
    )
    protected abstract suspend fun ackRevision(
        bookUrl: String,
        sentRevision: Long,
    )

    /**
     * Records that both sides already agree, without claiming a push or a
     * pull happened. Establishes the baseline the first time a book is
     * seen by a given account.
     */
    @Transaction
    open suspend fun settleAgreed(
        bookUrl: String,
        inspectedRevision: Long,
        progression: Double?,
        status: String,
        account: String,
        now: Long,
        locatorJson: String? = null,
    ) {
        setBaseline(bookUrl, progression, status, account, now, locatorJson)
        // Only the revision that was actually compared can be called
        // settled. A page turned since then was never weighed against
        // the server, so the row stays dirty and is sent next time.
        ackRevision(bookUrl, inspectedRevision)
        if (currentRevision(bookUrl) == inspectedRevision) clearPending(bookUrl)
    }

    @Query("SELECT local_revision FROM reading_progress WHERE book_url = :bookUrl")
    abstract suspend fun currentRevision(bookUrl: String): Long?

    /**
     * Moves a book's revision on without a page having turned, and only
     * while it is still the revision that was sent.
     *
     * For a position the server has refused for good under this
     * revision's derived id: it holds that id already, carrying
     * something else. Sending the same id again would only be refused
     * again, so the reading is given a fresh revision and with it a
     * fresh id. Conditional, because a page turned since the send has
     * already done that, and an unconditional bump would invent a
     * revision nobody read to.
     */
    @Query(
        """
        UPDATE reading_progress SET local_revision = local_revision + 1
        WHERE book_url = :bookUrl AND local_revision = :sentRevision
        """,
    )
    abstract suspend fun renameRevision(
        bookUrl: String,
        sentRevision: Long,
    ): Int

    /**
     * [renameRevision] for a status act, whose op id derives from the
     * status revision instead.
     */
    @Query(
        """
        UPDATE reading_progress SET status_revision = status_revision + 1
        WHERE book_url = :bookUrl AND status_revision = :sentRevision
        """,
    )
    abstract suspend fun renameStatusRevision(
        bookUrl: String,
        sentRevision: Long,
    ): Int

    /**
     * Takes a status the server reported on its own, leaving the position
     * alone — someone marked the book read elsewhere without opening it.
     *
     * The revisions are untouched on purpose. Nothing was said about the
     * position, so a position this device has not yet sent is still owed
     * to the server after this.
     *
     * A status said outright on this device is never overwritten: the
     * update stops at a row carrying an override, and the pending state is
     * left in place so the disagreement is still there to be settled.
     */
    @Transaction
    open suspend fun adoptStatus(
        bookUrl: String,
        status: String,
        account: String,
        now: Long,
    ): Boolean {
        if ((overrideFor(bookUrl) ?: 0) != 0) return false
        setStatusOnly(bookUrl, status, account, now)
        clearPending(bookUrl)
        return true
    }

    @Query(
        """
        UPDATE reading_progress SET
            status = :status,
            agreed_status = :status,
            agreed_account = :account,
            owner_account = :account,
            remote_updated_at = :now
        WHERE book_url = :bookUrl
        """,
    )
    protected abstract suspend fun setStatusOnly(
        bookUrl: String,
        status: String,
        account: String,
        now: Long,
    )

    /**
     * [applyPull] for a sync run with nobody waiting on it.
     *
     * The reader reads a position once, when the book opens, and shows
     * it for the rest of the session. A pull landing after that read is
     * invisible — until the next page turn quietly writes over it. So a
     * run acting on its own declines while the book is open, and what
     * the server said stays pending on disk, put to the reader on the
     * next open instead. Nothing about the revisions moves on a refusal.
     *
     * A pull someone is waiting on — opening the book, or answering the
     * conflict dialog — goes through [applyPull] and [applyPeerPull]
     * directly: the reader is present for those, which is the whole
     * difference.
     */
    open suspend fun applyUnattendedPull(
        bookUrl: String,
        expectedRevision: Long,
        progression: Double,
        status: String,
        account: String,
        remoteUpdatedAt: Long?,
        now: Long,
        locatorJson: String? = null,
    ): Boolean =
        openBooks.unlessOpen(bookUrl) {
            applyPull(
                bookUrl = bookUrl,
                expectedRevision = expectedRevision,
                progression = progression,
                status = status,
                account = account,
                remoteUpdatedAt = remoteUpdatedAt,
                now = now,
                locatorJson = locatorJson,
            )
        } ?: false

    /** [applyPeerPull] for a sync run with nobody waiting on it. */
    open suspend fun applyUnattendedPeerPull(
        bookUrl: String,
        expectedRevision: Long,
        progression: Double,
        status: String,
        now: Long,
        locatorJson: String? = null,
        remoteUpdatedAt: Long? = null,
        coverage: String? = null,
    ): Boolean =
        openBooks.unlessOpen(bookUrl) {
            applyPeerPull(
                bookUrl = bookUrl,
                expectedRevision = expectedRevision,
                progression = progression,
                status = status,
                now = now,
                locatorJson = locatorJson,
                remoteUpdatedAt = remoteUpdatedAt,
                coverage = coverage,
            )
        } ?: false

    // -- Sync partners other than the catalog server ----------------------

    /**
     * Takes a position a peer reported, as a local move.
     *
     * Two things are different from [applyPull], and both follow from
     * there being more than one partner. Nothing about an agreement is
     * written here — that is a fact about a *pair* and lives in
     * `sync_peer_state`. And `local_revision` goes *up* rather than
     * staying put: reading that arrives from one partner is new to every
     * other partner, and a counter that did not move would leave the
     * others believing they had already seen it.
     *
     * The row is created when the book has never been opened here, which
     * is the ordinary case for a book first read on another device.
     *
     * Returns false when a page was turned here while this was being
     * decided; then nothing is applied and the caller has a conflict
     * rather than a handover.
     */
    @Transaction
    open suspend fun applyPeerPull(
        bookUrl: String,
        expectedRevision: Long,
        progression: Double,
        status: String,
        now: Long,
        locatorJson: String? = null,
        remoteUpdatedAt: Long? = null,
        coverage: String? = null,
    ): Boolean {
        // The row is made to exist first, because a book first read on
        // another device has never been opened here and there is nothing
        // to update. A fresh row starts at revision zero, which is what
        // the caller compares against, so the conditional write below
        // still decides whether it applies.
        val before = positionRevision(bookUrl)
        startIfMissing(bookUrl, now)
        val applied = applyPeerPullIfUnchanged(
            bookUrl = bookUrl,
            comparisonLocator = comparisonLocator(bookUrl, locatorJson, progression),
            expectedRevision = expectedRevision,
            progression = progression,
            status = status,
            now = now,
            readAt = readAtFor(remoteUpdatedAt, now),
            locatorJson = locatorJson,
            remoteUpdatedAt = remoteUpdatedAt,
            coverage = coverage,
        )
        if (applied > 0) remotePullObserver?.onRemotePull(bookUrl, before, (before ?: 0L) + 1L)
        return applied > 0
    }

    @Query(
        """
        INSERT OR IGNORE INTO reading_progress (
            book_url, locator_json, total_progression, updated_at,
            local_revision, acked_revision
        )
        VALUES (:bookUrl, '{}', NULL, :now, 0, 0)
        """,
    )
    protected abstract suspend fun startIfMissing(
        bookUrl: String,
        now: Long,
    )

    @Query(
        """
        UPDATE reading_progress SET
            total_progression = :progression,
            locator_json = COALESCE(:locatorJson, '{}'),
            status = :status,
            coverage = :coverage,
            updated_at = :now,
            read_at = :readAt,
            synced_at = :now,
            remote_updated_at = :remoteUpdatedAt,
            local_revision = local_revision + 1,
            last_move_revision = CASE
                WHEN locator_json = :comparisonLocator AND total_progression IS :progression
                THEN COALESCE(last_move_revision, position_revision) ELSE NULL END,
            position_revision = position_revision + 1
        WHERE book_url = :bookUrl AND local_revision = :expectedRevision
        """,
    )
    protected abstract suspend fun applyPeerPullIfUnchanged(
        bookUrl: String,
        expectedRevision: Long,
        progression: Double,
        status: String,
        now: Long,
        readAt: Long,
        locatorJson: String?,
        remoteUpdatedAt: Long?,
        coverage: String?,
        comparisonLocator: String,
    ): Int

    /**
     * Takes a status a peer reported without a position.
     *
     * As with [adoptStatus], a status said outright on this device wins:
     * marking a book unread here is an act, and a stale "finished" on a
     * server is not.
     */
    @Transaction
    open suspend fun adoptPeerStatus(
        bookUrl: String,
        status: String,
        now: Long,
    ): Boolean {
        if ((overrideFor(bookUrl) ?: 0) != 0) return false
        return setPeerStatusOnly(bookUrl, status, now) > 0
    }

    @Query(
        """
        UPDATE reading_progress SET status = :status, remote_updated_at = :now
        WHERE book_url = :bookUrl
        """,
    )
    protected abstract suspend fun setPeerStatusOnly(
        bookUrl: String,
        status: String,
        now: Long,
    ): Int

    // -- What someone said, as opposed to what the position implies -------

    /**
     * Records that a book was marked read, or put back on the pile, by
     * hand.
     *
     * This bumps the revision, because it is a genuine local act that the
     * server has not been told about — marking a book read here should
     * show up on the other device. The row is created if the book has
     * never been opened, so a book can be marked read straight from the
     * library.
     */
    @Query(
        """
        UPDATE reading_progress SET
            status = :status,
            finished_override = :override,
            status_revision = status_revision + 1,
            locator_json = CASE WHEN :resetPosition THEN '{}' ELSE locator_json END,
            total_progression = CASE WHEN :resetPosition THEN 0.0 ELSE total_progression END,
            last_move_revision = CASE
                WHEN NOT :resetPosition THEN last_move_revision
                WHEN locator_json = :comparisonLocator AND total_progression IS 0.0 THEN COALESCE(last_move_revision, position_revision)
                ELSE NULL END,
            position_revision = position_revision + CASE WHEN :resetPosition THEN 1 ELSE 0 END,
            unread_reset_revision = CASE
                WHEN :resetPosition THEN local_revision + 1
                WHEN :keepUnreadReset THEN unread_reset_revision
                WHEN :override = 2 THEN unread_reset_revision
                ELSE NULL
            END,
            updated_at = :now,
            local_revision = local_revision + 1
        WHERE book_url = :bookUrl
        """,
    )
    abstract suspend fun updateFinishedOverride(
        bookUrl: String,
        override: Int,
        status: String,
        now: Long,
        resetPosition: Boolean,
        keepUnreadReset: Boolean,
        comparisonLocator: String = ReadingProgress.EMPTY_LOCATOR,
    ): Int

    @Query(
        """
        INSERT OR IGNORE INTO reading_progress (
            book_url, locator_json, total_progression, updated_at,
            status, finished_override, status_revision, local_revision, acked_revision, position_revision,
            unread_reset_revision
        )
        VALUES (
            :bookUrl, '{}', :progression, :now, :status, :override, 1, 1, 0, :positionRevision,
            CASE WHEN :positionRevision > 0 THEN 1 ELSE NULL END
        )
        """,
    )
    abstract suspend fun insertFinishedOverride(
        bookUrl: String,
        override: Int,
        status: String,
        progression: Double?,
        now: Long,
        positionRevision: Long = 0,
    )

    @Transaction
    open suspend fun setFinishedOverride(
        bookUrl: String,
        override: Int,
        status: String,
        progression: Double?,
        now: Long,
        resetPosition: Boolean = override == com.chmouel.liseur.domain.FinishedOverride.UNREAD.ordinal,
        keepUnreadReset: Boolean = false,
    ) {
        val updated =
            updateFinishedOverride(
                bookUrl = bookUrl,
                comparisonLocator = if (resetPosition) comparisonLocator(bookUrl, null, 0.0) else ReadingProgress.EMPTY_LOCATOR,
                override = override,
                status = status,
                now = now,
                resetPosition = resetPosition,
                keepUnreadReset = keepUnreadReset,
            )
        if (updated == 0) {
            insertFinishedOverride(
                bookUrl = bookUrl,
                override = override,
                status = status,
                progression = progression,
                now = now,
                positionRevision = if (resetPosition) 1 else 0,
            )
        }
    }

    @Transaction
    open suspend fun adoptFinishedOverride(
        bookUrl: String,
        expectedStatusRevision: Long,
        account: String,
        override: Int,
        status: String,
        progression: Double?,
        now: Long,
        expectedLocalRevision: Long? = null,
        keepUnreadReset: Boolean = false,
        handOverOwnership: Boolean = false,
    ): Boolean {
        val existing = get(bookUrl)
        if (existing == null) {
            if (expectedStatusRevision != 0L) return false
            if (expectedLocalRevision != null && expectedLocalRevision != 0L) return false
            return insertRemoteFinishedOverride(
                bookUrl,
                override,
                status,
                progression,
                now,
            ) != -1L
        }
        // The status revision alone says nothing about where the reader is:
        // a page turn moves the local revision and leaves this one alone.
        // Adopting against a row that moved would take the newer reading for
        // the one that was weighed, so both counters guard the write.
        if (existing.statusRevision != expectedStatusRevision) return false
        if (expectedLocalRevision != null && existing.localRevision != expectedLocalRevision) return false
        return updateFinishedOverrideIfUnchanged(
            bookUrl,
            expectedStatusRevision,
            account,
            override,
            status,
            now,
            expectedLocalRevision,
            keepUnreadReset,
            handOverOwnership,
        ) > 0
    }

    @Query(
        """
        UPDATE reading_progress SET
            status = :status,
            finished_override = :override,
            status_revision = status_revision + 1,
            unread_reset_revision = CASE
                WHEN :override = 2 OR :keepUnreadReset THEN unread_reset_revision
                ELSE NULL END,
            owner_account = CASE
                WHEN :handOverOwnership AND owner_account IS NOT NULL AND owner_account != :account
                THEN :account ELSE owner_account END,
            updated_at = :now,
            local_revision = local_revision + 1
        WHERE book_url = :bookUrl AND status_revision = :expectedStatusRevision
            AND (owner_account IS NULL OR owner_account = :account OR :handOverOwnership)
            AND (:expectedLocalRevision IS NULL OR local_revision = :expectedLocalRevision)
        """,
    )
    protected abstract suspend fun updateFinishedOverrideIfUnchanged(
        bookUrl: String,
        expectedStatusRevision: Long,
        account: String,
        override: Int,
        status: String,
        now: Long,
        expectedLocalRevision: Long?,
        keepUnreadReset: Boolean = false,
        handOverOwnership: Boolean = false,
    ): Int

    @Query(
        """
        INSERT OR IGNORE INTO reading_progress (
            book_url, locator_json, total_progression, updated_at,
            status, finished_override, status_revision, local_revision, acked_revision
        )
        VALUES (:bookUrl, '{}', :progression, :now, :status, :override, 1, 1, 0)
        """,
    )
    protected abstract suspend fun insertRemoteFinishedOverride(
        bookUrl: String,
        override: Int,
        status: String,
        progression: Double?,
        now: Long,
    ): Long

    @Query("SELECT finished_override FROM reading_progress WHERE book_url = :bookUrl")
    abstract suspend fun overrideFor(bookUrl: String): Int?

    // -- Account identity -------------------------------------------------

    /**
     * Retires everything derived from an account that is no longer signed
     * in. The reading itself stays, and so does [ReadingProgress.ownerAccount]:
     * that provenance is exactly what the user has to be asked about.
     *
     * A baseline belonging to someone else is worse than no baseline, so
     * it is dropped — the next sync with the new account establishes a
     * fresh one instead of diffing against a stranger's reading. Pending
     * states from the old account go the same way: they must never be
     * applied under, or pushed to, the new one.
     *
     * `acked_revision` is levelled up to `local_revision` so that nothing
     * counts as dirty. Leaving rows dirty would quietly upload the
     * previous user's reading into the new account on the very next sync,
     * which is worse than the bug this fixes.
     *
     * A choice is the same debt in its own slot, and is retired the same
     * way: `status_retired_revision` moves up to `status_revision` so the
     * new account is not handed what the reader said under the old one.
     * The choice itself stays, because it is about this reader's book; only
     * the claim that somebody has yet to hear it goes. The revision does
     * not go back down: an op id derives from it, so a fresh choice under
     * the new account would otherwise reuse an id the server may hold.
     */
    @Query(
        """
        UPDATE reading_progress SET
            agreed_locator_json = NULL, agreed_progression = NULL, agreed_status = NULL, agreed_account = NULL,
            pending_progression = NULL, pending_locator_json = NULL, pending_status = NULL,
            pending_updated_at = NULL, pending_account = NULL,
            synced_at = NULL,
            acked_revision = local_revision,
            status_retired_revision = status_revision
        """,
    )
    abstract suspend fun retireAccountState()

    /**
     * Drops the claim that a choice still has to reach the server, for an
     * account that is being left. The choice itself stays: it describes
     * this reader's book, and a reader who decides again afterwards owes
     * the next account that decision.
     *
     * `status_revision` is left alone for the same reason: it names the op
     * ids already sent, so it only ever moves forward.
     */
    @Query("UPDATE reading_progress SET status_retired_revision = status_revision")
    abstract suspend fun retireStatusDebt()

    /**
     * Renames an account everywhere a position remembers it, for the
     * same account whose key changed spelling. Nothing about the
     * position moves: which account agreed it, reported it or owns it
     * is unchanged, only how that account is written.
     */
    @Query(
        """
        UPDATE reading_progress SET
            agreed_account = CASE WHEN agreed_account = :from THEN :to ELSE agreed_account END,
            pending_account = CASE WHEN pending_account = :from THEN :to ELSE pending_account END,
            owner_account = CASE WHEN owner_account = :from THEN :to ELSE owner_account END
        WHERE agreed_account = :from OR pending_account = :from OR owner_account = :from
        """,
    )
    abstract suspend fun rekeyAccount(
        from: String,
        to: String,
    )

    /**
     * Marks the given books as having reading the server should be told
     * about, once the user has agreed to hand them to a new account.
     */
    @Query(
        """
        UPDATE reading_progress
        SET acked_revision = local_revision - 1, owner_account = :account
        WHERE book_url IN (:bookUrls) AND local_revision > 0
        """,
    )
    abstract suspend fun markDirtyFor(
        bookUrls: List<String>,
        account: String,
    )

    /** Books carrying reading that was done under a different account. */
    @Query(
        """
        SELECT * FROM reading_progress
        WHERE owner_account IS NOT NULL AND owner_account != :account
          AND total_progression IS NOT NULL
        """,
    )
    abstract suspend fun ownedByOther(account: String): List<ReadingProgress>
}

/**
 * The moment the reading being adopted happened, as well as it can be
 * known.
 *
 * A server reports when the reading was recorded on the device that did
 * it, and that is what the shelf wants: importing a year of history must
 * reproduce the other device's order rather than file everything under
 * the minute the sync ran. Nothing better exists when the server says
 * nothing, so the local clock stands in.
 *
 * Clamped to [now] because the timestamp is another device's wall clock.
 * One running fast would otherwise pin a book to the top of the shelf
 * until it caught up.
 */
internal fun readAtFor(
    remoteUpdatedAt: Long?,
    now: Long,
): Long = remoteUpdatedAt?.takeIf { it > 0 }?.coerceAtMost(now) ?: now

private fun matchingLocator(stored: String?, incoming: String): String =
    if (stored != null && stored != incoming &&
        CanonicalJson.canonicalizeJsonString(stored) == CanonicalJson.canonicalizeJsonString(incoming)
    ) stored else incoming
