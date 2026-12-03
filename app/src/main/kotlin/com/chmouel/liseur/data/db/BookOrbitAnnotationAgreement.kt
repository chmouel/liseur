package com.chmouel.liseur.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * The local ↔ remote link for one BookOrbit annotation or bookmark.
 *
 * Scoped by account + book + kind + remoteId, so switching account
 * never reuses another account's mapping. The bound file is kept with
 * it because CFI endpoints are only valid for that edition.
 */
@Entity(
    tableName = "book_orbit_annotation_agreement",
    primaryKeys = ["account_key", "book_url", "kind", "remote_id"],
    indices = [Index(value = ["book_url", "local_id"])],
)
data class BookOrbitAnnotationAgreement(
    @ColumnInfo(name = "account_key") val accountKey: String,
    @ColumnInfo(name = "book_url") val bookUrl: String,
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "remote_id") val remoteId: Long,
    /** The local annotation id derived from account+remoteId, or adopted legacy id. */
    @ColumnInfo(name = "local_id") val localId: String,
    @ColumnInfo(name = "file_id") val fileId: Long,
    /** The last remote version both sides agreed on, for conflict detection. */
    @ColumnInfo(name = "last_cfi") val lastCfi: String? = null,
    @ColumnInfo(name = "last_text") val lastText: String? = null,
    @ColumnInfo(name = "last_note") val lastNote: String? = null,
    @ColumnInfo(name = "last_color") val lastColor: String? = null,
    /** Outstanding op not yet acked; null when in sync. */
    @ColumnInfo(name = "pending_op") val pendingOp: String? = null,
    @ColumnInfo(name = "pending_payload") val pendingPayload: String? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = System.currentTimeMillis(),
)

@Dao
interface BookOrbitAnnotationAgreementDao {
    @Query("SELECT * FROM book_orbit_annotation_agreement WHERE account_key = :accountKey AND book_url = :bookUrl")
    suspend fun forBook(accountKey: String, bookUrl: String): List<BookOrbitAnnotationAgreement>

    @Query("SELECT * FROM book_orbit_annotation_agreement WHERE account_key = :accountKey AND book_url = :bookUrl AND kind = :kind AND remote_id = :remoteId LIMIT 1")
    suspend fun find(accountKey: String, bookUrl: String, kind: String, remoteId: Long): BookOrbitAnnotationAgreement?

    @Query("SELECT * FROM book_orbit_annotation_agreement WHERE local_id = :localId LIMIT 1")
    suspend fun byLocalId(localId: String): BookOrbitAnnotationAgreement?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: BookOrbitAnnotationAgreement)

    @Query("DELETE FROM book_orbit_annotation_agreement WHERE account_key = :accountKey AND book_url = :bookUrl AND kind = :kind AND remote_id = :remoteId")
    suspend fun delete(accountKey: String, bookUrl: String, kind: String, remoteId: Long)

    @Query("DELETE FROM book_orbit_annotation_agreement WHERE account_key = :accountKey")
    suspend fun deleteForAccount(accountKey: String)

    @Query("DELETE FROM book_orbit_annotation_agreement WHERE book_url = :bookUrl")
    suspend fun deleteForBook(bookUrl: String)
}
