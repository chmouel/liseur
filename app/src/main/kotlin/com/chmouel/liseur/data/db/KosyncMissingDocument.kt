package com.chmouel.liseur.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Query

@Entity(tableName = "kosync_missing_document", primaryKeys = ["account_key", "document"])
data class KosyncMissingDocument(
    val account_key: String,
    val document: String,
    val checked_at: Long,
)

@Dao
interface KosyncMissingDocumentDao {
    @Query("SELECT checked_at FROM kosync_missing_document WHERE account_key = :accountKey AND document = :document")
    suspend fun checkedAt(accountKey: String, document: String): Long?

    @Query("INSERT OR REPLACE INTO kosync_missing_document (account_key, document, checked_at) VALUES (:accountKey, :document, :checkedAt)")
    suspend fun mark(accountKey: String, document: String, checkedAt: Long)

    @Query("DELETE FROM kosync_missing_document WHERE account_key = :accountKey AND document = :document")
    suspend fun clear(accountKey: String, document: String)
}
