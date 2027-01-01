package com.chmouel.liseur.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * One stretch of reading: the book, when it began, and how long it
 * lasted.
 *
 * Keyed by the book's permanent identity, the same way positions and
 * annotations are, so a calibre-web download removed and fetched again
 * keeps the hours already put into it.
 *
 * [durationMs] is counted from Android's monotonic clock rather than
 * derived from wall-clock timestamps, so correcting the device clock
 * cannot change a total. [lastCheckpointAt] is the last moment already
 * persisted; an interrupted session is closed there instead of whenever
 * the app next starts, which would invent background time.
 */
@Entity(
    tableName = "reading_sessions",
    indices = [
        Index("book_url"),
        Index("started_at"),
        Index(value = ["remote_session_id"], unique = true),
    ],
)
data class ReadingSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "book_url") val bookUrl: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    /** Null while the session is still open. */
    @ColumnInfo(name = "ended_at") val endedAt: Long? = null,
    /** The last moment this session was safely persisted. */
    @ColumnInfo(name = "last_checkpoint_at") val lastCheckpointAt: Long,
    @ColumnInfo(name = "duration_ms") val durationMs: Long = 0,
    /**
     * How far into the book this stretch began and ended.
     *
     * Fractions rather than pages, deliberately: a page is a property of
     * one rendering of one edition on one screen size, so a page count
     * exchanged between devices would be a number nobody can check. A
     * server that knows the edition can work pages out; this device
     * cannot work them out for anybody else.
     *
     * Both are null for sessions recorded before progressions were
     * captured, and for a stretch in which no page ever turned. Those
     * are never uploaded — a session that cannot say where it happened
     * says nothing worth knowing.
     */
    @ColumnInfo(name = "start_progression") val startProgression: Double? = null,
    @ColumnInfo(name = "end_progression") val endProgression: Double? = null,
    /**
     * How much of the sitting was not reading, in milliseconds.
     *
     * A session is bounded by wall-clock moments but counted off a
     * monotonic clock that stops when the app leaves the foreground, so
     * a book left open while the reader answered the door spans more
     * time than it counted. This is the difference, settled when the
     * session closes and stored rather than recomputed, because the
     * upload derives its session id from its contents and a figure that
     * moved would be a second session under the first one's name.
     *
     * Null on sittings recorded before it was measured. Those upload a
     * nought, as they always did — see the migration to version 39.
     */
    @ColumnInfo(name = "idle_ms") val idleMs: Long? = null,
    /** When this session was accepted by the sync server, if ever. */
    @ColumnInfo(name = "uploaded_at") val uploadedAt: Long? = null,
    /** Earlier app versions may have attempted this sitting without retaining its identity. */
    @ColumnInfo(name = "legacy_evidence_unknown", defaultValue = "0")
    val legacyEvidenceUnknown: Boolean = false,
    /** When this session was restored from a backup archive; imported sessions stay local and are never uploaded. */
    @ColumnInfo(name = "imported_at") val importedAt: Long? = null,
    /** Content-derived or peer-supplied cross-device session identity, assigned once if null. */
    @ColumnInfo(name = "remote_session_id") val remoteSessionId: String? = null,
    /** Authoring device identifier for sessions pulled from another device; null for locally recorded sessions. */
    @ColumnInfo(name = "origin_device_id") val originDeviceId: String? = null,
) {
    val isOpen: Boolean get() = endedAt == null
}

data class SupportReading(
    val bookUrl: String,
    val durationMs: Long,
    val lastReadAt: Long,
)

@Dao
interface ReadingSessionDao {

    @Insert
    suspend fun insert(session: ReadingSession): Long

    @Insert
    suspend fun insertAll(sessions: List<ReadingSession>)

    /** Inserts a remote session idempotently, ignoring duplicates by `remote_session_id`. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoringConflicts(session: ReadingSession): Long

    @Query("SELECT * FROM reading_sessions WHERE remote_session_id = :remoteSessionId LIMIT 1")
    suspend fun byRemoteSessionId(remoteSessionId: String): ReadingSession?

    /** Assigns a deterministic cross-device session identity once when absent. */
    @Query(
        "UPDATE reading_sessions SET remote_session_id = :remoteSessionId " +
            "WHERE id = :id AND remote_session_id IS NULL",
    )
    suspend fun assignRemoteSessionIdIfNull(id: Long, remoteSessionId: String): Int

    /**
     * Closed, locally recorded sessions eligible for cross-device sync
     * (excluding imported backup sessions and sessions pulled from other devices).
     */
    @Transaction
    @Query(
        """
        SELECT * FROM reading_sessions
        WHERE ended_at IS NOT NULL AND imported_at IS NULL AND origin_device_id IS NULL
          AND start_progression IS NOT NULL AND end_progression IS NOT NULL
        ORDER BY started_at, id
        """,
    )
    suspend fun localSessionsForSync(): List<ReadingSession>

    @Query(
        """
        SELECT * FROM reading_sessions
        WHERE book_url = :bookUrl AND ended_at IS NOT NULL AND imported_at IS NULL AND origin_device_id IS NULL
          AND start_progression IS NOT NULL AND end_progression IS NOT NULL
        ORDER BY started_at, id
        """,
    )
    suspend fun localSessionsForBookSync(bookUrl: String): List<ReadingSession>

    /** Book keys starting with [prefix], to find sessions retained under a synthetic key. */
    @Query("SELECT DISTINCT book_url FROM reading_sessions WHERE book_url LIKE :prefix || '%'")
    suspend fun bookKeysWithPrefix(prefix: String): List<String>

    /** Re-points the sessions retained for a work onto the book that now represents it. */
    @Query("UPDATE reading_sessions SET book_url = :to WHERE book_url = :from")
    suspend fun moveBook(from: String, to: String)

    /**
     * Stores the total reached by an open session and moves its checkpoint
     * forward.
     *
     * Taking the maximum makes the write idempotent: retrying the same
     * checkpoint cannot pay for the same minute twice, and a stale write
     * cannot drag a newer total backwards.
     *
     * A closed session is left alone. Once [closeInterruptedSessions] has
     * settled a session at the last page it saw, a checkpoint arriving
     * late must not reopen the question by adding to it.
     */
    @Query(
        """
        UPDATE reading_sessions
        SET duration_ms = MAX(duration_ms, :totalMs),
            last_checkpoint_at = MAX(last_checkpoint_at, :atMillis),
            start_progression = COALESCE(start_progression, :progression),
            end_progression = COALESCE(:progression, end_progression)
        WHERE id = :id AND ended_at IS NULL
        """,
    )
    suspend fun checkpoint(id: Long, totalMs: Long, atMillis: Long, progression: Double?)

    /** Closes a session for good, at a moment reading is known to have happened. */
    @Query(
        """
        UPDATE reading_sessions
        SET duration_ms = MAX(duration_ms, :totalMs),
            last_checkpoint_at = MAX(last_checkpoint_at, :atMillis),
            start_progression = COALESCE(start_progression, :progression),
            end_progression = COALESCE(:progression, end_progression),
            ended_at = MAX(started_at, last_checkpoint_at, :atMillis),
            idle_ms = MAX(
                0,
                MAX(started_at, last_checkpoint_at, :atMillis)
                    - started_at
                    - MAX(duration_ms, :totalMs)
            )
        WHERE id = :id AND ended_at IS NULL
        """,
    )
    suspend fun finish(id: Long, totalMs: Long, atMillis: Long, progression: Double?)

    /**
     * Sessions the app never got to close, oldest first.
     *
     * There should be at most one, but a crash at the wrong moment can
     * leave more, and leaving them open would mean they were never
     * counted at all.
     */
    @Query("SELECT * FROM reading_sessions WHERE ended_at IS NULL ORDER BY started_at")
    suspend fun openSessions(): List<ReadingSession>

    /** Closes every interrupted session at its last safe checkpoint. */
    @Query(
        """
        UPDATE reading_sessions
        SET ended_at = last_checkpoint_at,
            idle_ms = MAX(0, last_checkpoint_at - started_at - duration_ms)
        WHERE ended_at IS NULL
        """,
    )
    suspend fun closeInterruptedSessions()

    @Query("SELECT * FROM reading_sessions WHERE id = :id")
    suspend fun get(id: Long): ReadingSession?

    /** Every session anywhere, newest first. The dashboard's whole input. */
    @Transaction
    @Query("SELECT * FROM reading_sessions ORDER BY started_at DESC")
    fun observeAll(): Flow<List<ReadingSession>>

    @Query(
        """
        SELECT book_url AS bookUrl, SUM(duration_ms) AS durationMs, MAX(ended_at) AS lastReadAt
        FROM reading_sessions
        WHERE ended_at IS NOT NULL AND duration_ms > 0
        GROUP BY book_url
        ORDER BY lastReadAt DESC, bookUrl ASC
        """,
    )
    fun observeSupportReading(): Flow<List<SupportReading>>

    @Transaction
    @Query("SELECT * FROM reading_sessions ORDER BY id")
    suspend fun allOnce(): List<ReadingSession>

    @Transaction
    @Query("SELECT * FROM reading_sessions WHERE ended_at IS NOT NULL ORDER BY book_url, started_at")
    suspend fun closedForBackup(): List<ReadingSession>

    @Query("SELECT started_at FROM reading_sessions WHERE book_url = :bookUrl")
    suspend fun startedAtFor(bookUrl: String): List<Long>

    @Query("SELECT id FROM reading_sessions WHERE book_url = :bookUrl AND started_at = :startedAt ORDER BY id LIMIT 1")
    suspend fun idFor(bookUrl: String, startedAt: Long): Long?

    @Query("SELECT * FROM reading_sessions WHERE id = :id")
    suspend fun rowById(id: Long): ReadingSession?

    @Query("SELECT * FROM reading_sessions WHERE book_url = :bookUrl AND imported_at IS NOT NULL")
    suspend fun importedRowsUnder(bookUrl: String): List<ReadingSession>

    @Query("DELETE FROM reading_sessions WHERE id = :id")
    suspend fun deleteById(id: Long)

    /**
     * Reattaches restored sittings once their book resolves to a local URL.
     *
     * Only imported rows move, and only when the target does not already hold a
     * sitting that started at the same moment, so a second restore of the same
     * archive cannot count that time twice.
     */
    @Query(
        """
        UPDATE reading_sessions SET book_url = :targetUrl
        WHERE book_url = :archivedUrl AND imported_at IS NOT NULL
          AND started_at NOT IN (SELECT started_at FROM reading_sessions WHERE book_url = :targetUrl)
        """,
    )
    suspend fun reattachImportedSessions(archivedUrl: String, targetUrl: String)

    /** Local reading time for one book, including its current open session. */
    @Query(
        """
        SELECT COALESCE(SUM(duration_ms), 0)
        FROM reading_sessions
        WHERE book_url = :bookUrl
        """,
    )
    fun observeTotalDuration(bookUrl: String): Flow<Long>

    /**
     * Finished sessions the sync server has not been told about, oldest
     * first.
     *
     * Only sessions that know where in the book they happened: one that
     * cannot say is not worth a request, and sending it would make the
     * server invent a stretch from zero to zero.
     */
    @Query(
        """
        SELECT * FROM reading_sessions
        WHERE ended_at IS NOT NULL AND uploaded_at IS NULL AND imported_at IS NULL
          AND origin_device_id IS NULL
          AND start_progression IS NOT NULL AND end_progression IS NOT NULL
        ORDER BY started_at
        LIMIT :limit
        """,
    )
    suspend fun awaitingUpload(limit: Int): List<ReadingSession>

    /**
     * [awaitingUpload], narrowed to what can actually go to one peer:
     * sittings of a book that peer has a usable name for, and that it
     * has not refused by name.
     *
     * Both conditions are in the query, before the limit, on purpose.
     * Selecting the oldest thousand and then filtering was how a shelf
     * of unnamed books blocked every newer sitting from ever shipping:
     * the window filled with rows that could not be sent, and nothing
     * behind them was looked at.
     */
    @Query(
        """
        SELECT s.* FROM reading_sessions s
        JOIN work_alias a ON a.book_url = s.book_url AND a.peer_id = :peerId
          AND (a.confirmed = 1 OR a.confidence = 'high')
        WHERE s.ended_at IS NOT NULL AND s.uploaded_at IS NULL AND s.imported_at IS NULL
          AND s.origin_device_id IS NULL
          AND s.start_progression IS NOT NULL AND s.end_progression IS NOT NULL
          AND NOT EXISTS (
            SELECT 1 FROM session_refusal r WHERE r.peer_id = :peerId AND r.session_id = s.id
          )
        ORDER BY s.started_at
        LIMIT :limit
        """,
    )
    suspend fun awaitingUploadTo(peerId: String, limit: Int): List<ReadingSession>

    @Query("UPDATE reading_sessions SET uploaded_at = :at WHERE id IN (:ids)")
    suspend fun markUploaded(ids: List<Long>, at: Long)

    /**
     * Forgets that anything was ever uploaded.
     *
     * Called when a sync account is disconnected or replaced: having
     * been sent to one server says nothing about another, and the next
     * one is owed this device's history rather than a gap where it was.
     */
    @Query("UPDATE reading_sessions SET uploaded_at = NULL")
    suspend fun forgetUploads()

    @Query("UPDATE reading_sessions SET legacy_evidence_unknown = 1")
    suspend fun forgetTransmissionEvidence()

    @Query("SELECT COUNT(*) FROM reading_sessions WHERE book_url = :bookUrl")
    suspend fun countForBook(bookUrl: String): Int

    @Query("DELETE FROM reading_sessions WHERE book_url = :bookUrl")
    suspend fun deleteForBook(bookUrl: String)

    @Query("DELETE FROM reading_sessions WHERE book_url IN (:bookUrls)")
    suspend fun deleteForBooks(bookUrls: List<String>)
}
