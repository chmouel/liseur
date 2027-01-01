package com.chmouel.liseur.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** What the reader marked: a passage, a thought about it or the book, or a place. */
enum class AnnotationKind { HIGHLIGHT, NOTE, BOOK_NOTE, BOOKMARK }

/**
 * Something the reader added to a book: a highlight, a note on a passage,
 * a note about the book itself, or a bookmark.
 *
 * Keyed by the book's permanent identity rather than the file it lives in,
 * the same way reading positions are, so annotations survive a calibre-web
 * download being removed and fetched again.
 */
@Entity(
    tableName = "annotations",
    indices = [Index("book_id"), Index(value = ["book_id", "id"])],
)
data class BookAnnotation(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "book_id") val bookId: String,
    @ColumnInfo(name = "kind") val kind: String,
    /** Empty only for an anchorless [AnnotationKind.BOOK_NOTE]. */
    @ColumnInfo(name = "locator_json") val locatorJson: String,
    /** The passage as it reads in the book, for the notebook and export. */
    @ColumnInfo(name = "text") val text: String? = null,
    /** What the reader wrote about the passage. */
    @ColumnInfo(name = "note") val note: String? = null,
    /** Highlight colour, as one of [com.chmouel.liseur.reader.annotations.HighlightTint]. */
    @ColumnInfo(name = "tint") val tint: String? = null,
    /** Chapter title at the time it was made, so the notebook reads well offline. */
    @ColumnInfo(name = "chapter") val chapter: String? = null,
    /** Page number, used to tell whether the current page is bookmarked. */
    @ColumnInfo(name = "position") val position: Int? = null,
    @ColumnInfo(name = "total_progression") val totalProgression: Double? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    /** When the note body was first written, in epoch milliseconds. */
    @ColumnInfo(name = "note_created_at") val noteCreatedAt: Long? = null,
    /** When the note body was last changed after creation, in epoch microseconds. */
    @ColumnInfo(name = "note_updated_at") val noteUpdatedAt: Long? = null,
    /**
     * When this mark was last changed, in epoch **microseconds**.
     *
     * Sent verbatim as `client_ts` to liseur-sync, which is why it is
     * stored rather than read off the clock at push time: the server
     * recognises a repeated write only when the payload is identical to
     * the byte, so a stamp that moved would turn every interrupted push
     * into a conflict. Microseconds because that is the precision the
     * server compares at.
     */
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = 0,
)

data class LibraryNote(
    val id: String,
    val bookId: String,
    val title: String?,
    val author: String?,
    val kind: String,
    val chapter: String?,
    val passage: String?,
    val body: String?,
    val locatorJson: String,
    val tint: String?,
)

@Dao
interface BookAnnotationDao {
    @Transaction
    @Query("""
        SELECT a.id, a.book_id AS bookId, b.title, b.author, a.kind, a.chapter,
            a.text AS passage, a.note AS body, a.locator_json AS locatorJson, a.tint
        FROM annotations a LEFT JOIN books b ON b.url = a.book_id
        WHERE a.kind != 'BOOKMARK'
        ORDER BY COALESCE(a.note_updated_at, COALESCE(a.note_created_at, a.created_at) * 1000) DESC, a.id
    """)
    fun observeLibraryNotes(): Flow<List<LibraryNote>>

    @Transaction
    @Query("SELECT * FROM annotations WHERE book_id = :bookId ORDER BY total_progression, created_at")
    fun observe(bookId: String): Flow<List<BookAnnotation>>

    @Query("SELECT COUNT(*) FROM annotations WHERE book_id = :bookId")
    suspend fun count(bookId: String): Int

    /** Highlights and notes, bookmarks left out. */
    @Query("SELECT COUNT(*) FROM annotations WHERE book_id = :bookId AND kind != 'BOOKMARK'")
    fun observeMarkCount(bookId: String): Flow<Int>

    /** Everything marked anywhere, for a backup. */
    @Transaction
    @Query("SELECT * FROM annotations ORDER BY book_id, created_at")
    suspend fun all(): List<BookAnnotation>

    @Query("SELECT * FROM annotations ORDER BY book_id, id LIMIT 32")
    suspend fun firstBackupPage(): List<BookAnnotation>

    @Query("SELECT * FROM annotations WHERE (book_id, id) > (:lastBook, :lastId) ORDER BY book_id, id LIMIT 32")
    suspend fun nextBackupPage(lastBook: String, lastId: String): List<BookAnnotation>

    /** One mark, or nothing; the sync pass asks about ids it was told. */
    @Query("SELECT * FROM annotations WHERE id = :id")
    suspend fun byId(id: String): BookAnnotation?

    /** Everything marked in one book, as a list rather than a stream. */
    @Transaction
    @Query("SELECT * FROM annotations WHERE book_id = :bookId ORDER BY created_at")
    suspend fun forBook(bookId: String): List<BookAnnotation>

    @Query("SELECT DISTINCT book_id FROM annotations")
    suspend fun annotatedBooks(): List<String>

    @Upsert
    suspend fun upsert(annotation: BookAnnotation)

    /**
     * Rewrites one mark from what is stored now, in one transaction, so
     * an edit made since the caller last looked (a sync pull, say) is
     * built on rather than written over. Nothing when the mark is gone.
     */
    @Transaction
    suspend fun update(id: String, change: (BookAnnotation) -> BookAnnotation): BookAnnotation? {
        val current = byId(id) ?: return null
        return change(current).also { upsert(it) }
    }

    @Transaction
    suspend fun editOrDelete(id: String, change: (BookAnnotation) -> BookAnnotation?): String? {
        val current = byId(id) ?: return null
        val changed = change(current)
        if (changed == null) delete(current) else upsert(changed)
        return current.bookId
    }

    /**
     * Corrects the page number printed beside a mark, and nothing else.
     *
     * The number is the reader's, not the server's: it goes on no wire
     * and into no fingerprint, so rewriting it is not an edit and must
     * not restamp the row. It is also the only column worth rewriting
     * here, which is why this is a one-column update conditional on the
     * row still being there. Writing the whole mark back from a list
     * read a moment earlier would undo a locator that sync had since
     * pulled in, or bring back one it had deleted.
     */
    @Query("UPDATE annotations SET position = :position WHERE id = :id")
    suspend fun setPosition(id: String, position: Int)

    /**
     * Restores marks, leaving alone any that are already here.
     *
     * Ignoring rather than replacing is what makes importing the same
     * file twice harmless, and what stops a stale backup undoing a note
     * you have since rewritten on this device.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissing(annotations: List<BookAnnotation>): List<Long>

    @Delete
    suspend fun delete(annotation: BookAnnotation)

    @Query("DELETE FROM annotations WHERE id = :id")
    suspend fun deleteById(id: String)

    /** Drops every mark on a book, for when the file no longer holds it. */
    @Query("DELETE FROM annotations WHERE book_id = :bookId")
    suspend fun deleteForBook(bookId: String)

    /** Book keys starting with [prefix], to find marks retained under a synthetic key. */
    @Query("SELECT DISTINCT book_id FROM annotations WHERE book_id LIKE :prefix || '%'")
    suspend fun bookKeysWithPrefix(prefix: String): List<String>

    /** Re-points marks retained for a work onto the book that now represents it. */
    @Query("UPDATE annotations SET book_id = :to WHERE book_id = :from")
    suspend fun moveBook(from: String, to: String)
}
