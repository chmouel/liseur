package com.chmouel.liseur.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.Transaction
import org.json.JSONArray

@Entity(tableName = "book_ai_preferences")
data class BookAiPreferences(
    @PrimaryKey @ColumnInfo(name = "book_url") val bookUrl: String,
    @ColumnInfo(name = "translation_direction") val translationDirection: String = "",
    @ColumnInfo(name = "narration_direction") val narrationDirection: String = "",
    @ColumnInfo(name = "read_aloud_exclusions", defaultValue = "'[]'") val readAloudExclusions: String = "[]",
)

fun BookAiPreferences.excludedSpeechText(): Set<String> = runCatching {
    val values = JSONArray(readAloudExclusions)
    buildSet { repeat(values.length()) { index -> values.optString(index).trim().takeIf(String::isNotEmpty)?.let(::add) } }
}.getOrDefault(emptySet())

@Dao
interface BookAiPreferencesDao {
    @Query("SELECT * FROM book_ai_preferences WHERE book_url = :bookUrl")
    suspend fun get(bookUrl: String): BookAiPreferences?

    @Query("DELETE FROM book_ai_preferences WHERE book_url = :bookUrl")
    suspend fun forget(bookUrl: String)

    @Upsert
    suspend fun put(preferences: BookAiPreferences)

    @Transaction
    suspend fun setTranslation(bookUrl: String, direction: String) {
        put((get(bookUrl) ?: BookAiPreferences(bookUrl)).copy(translationDirection = direction))
    }

    @Transaction
    suspend fun setNarration(bookUrl: String, direction: String) {
        put((get(bookUrl) ?: BookAiPreferences(bookUrl)).copy(narrationDirection = direction))
    }

    @Transaction
    suspend fun setReadAloudExclusions(bookUrl: String, entries: Set<String>) {
        val encoded = JSONArray(entries.map(String::trim).filter(String::isNotEmpty).toSet().sorted()).toString()
        put((get(bookUrl) ?: BookAiPreferences(bookUrl)).copy(readAloudExclusions = encoded))
    }
}
