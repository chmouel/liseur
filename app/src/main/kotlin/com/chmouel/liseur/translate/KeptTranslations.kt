package com.chmouel.liseur.translate

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "kept_translations")
data class KeptTranslation(
    @PrimaryKey @ColumnInfo(name = "book_url") val bookUrl: String,
    val source: String?,
    val target: String,
    val identity: String,
    val generation: Long,
    val total: Int,
    val done: Int,
    val failed: Int,
    val state: String,
    val reason: String?,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** The book file's sha256 when the reader approved the job, so a resume can skip the check. */
    val fingerprint: String? = null,
    val configuration: String? = null,
    val archive: String? = null,
)

@Entity(
    tableName = "edition_blocks",
    primaryKeys = ["book_url", "key"],
    foreignKeys = [ForeignKey(
        entity = KeptTranslation::class,
        parentColumns = ["book_url"],
        childColumns = ["book_url"],
        onDelete = ForeignKey.CASCADE,
    )],
)
data class EditionBlock(@ColumnInfo(name = "book_url") val bookUrl: String, val key: String, val translation: String)

enum class KeptWriteResult { SAVED, ALREADY_PRESENT, INVALIDATED }

@Dao
interface KeptTranslationDao {
    @Query("SELECT * FROM kept_translations ORDER BY updated_at DESC")
    fun observe(): Flow<List<KeptTranslation>>

    @Query("SELECT * FROM kept_translations ORDER BY updated_at DESC")
    suspend fun all(): List<KeptTranslation>

    @Query("SELECT * FROM kept_translations WHERE book_url = :bookUrl")
    suspend fun find(bookUrl: String): KeptTranslation?

    @Upsert
    suspend fun put(row: KeptTranslation)

    @Query("UPDATE kept_translations SET generation = generation + 1 WHERE book_url IN (:books)")
    suspend fun invalidate(books: List<String>)

    @Query("DELETE FROM kept_translations WHERE book_url IN (:books)")
    suspend fun forget(books: List<String>)

    @Query("SELECT translation FROM edition_blocks WHERE book_url = :bookUrl AND `key` = :key")
    suspend fun block(bookUrl: String, key: String): String?

    @Query("SELECT `key`, translation FROM edition_blocks WHERE book_url = :bookUrl AND `key` IN (:keys)")
    suspend fun blocks(bookUrl: String, keys: List<String>): List<CachedAnswer>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun putBlock(block: EditionBlock)

    @Query(
        "INSERT OR IGNORE INTO edition_blocks (book_url, `key`, translation) " +
            "SELECT book_url, `key`, translation FROM translated_sentences WHERE book_url = :bookUrl AND `key` IN (:keys)",
    )
    suspend fun snapshot(bookUrl: String, keys: List<String>)

    @Query("SELECT COUNT(*) FROM edition_blocks WHERE book_url = :bookUrl AND `key` IN (:keys)")
    suspend fun countBlocks(bookUrl: String, keys: List<String>): Int

    @Query("DELETE FROM edition_blocks WHERE book_url = :bookUrl")
    suspend fun clearBlocks(bookUrl: String)
}
