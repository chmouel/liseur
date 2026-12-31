package com.chmouel.liseur.audiobook

import android.content.Context
import android.content.SharedPreferences
import com.chmouel.liseur.data.db.ReadingProgress
import com.chmouel.liseur.data.remote.Recording
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal fun audioKey(vararg parts: String): String =
    MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\u0000").toByteArray())
        .toHexString()

// Valid only for the reader opening that observed this remote move.
data class AudioPull(val bookId: String, val before: Long?, val adopted: Long)

class AudioStorage(context: Context) {
    internal val files = AudioFiles(context)
    private val cache = File(context.cacheDir, "recordings")
    private val positions = context.getSharedPreferences("audiobook_positions", Context.MODE_PRIVATE)

    init {
        cache.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith("loading") && file.extension == "tmp") {
                file.delete()
            }
        }
    }

    private fun record(key: String) = positions.getString(key, null)?.let {
        runCatching { JSONObject(it) }.getOrNull()
    }

    internal data class ActiveRecording(val bookId: String, val revision: Long?)

    // Speech and recordings share this history even after their exact resume points expire.
    private fun heardKey(bookId: String) = "heard_" + audioKey(bookId)

    private val pullLock = Any()

    private fun checkpointRevisionKey(bookId: String) = "checkpoint_revision_" + audioKey(bookId)

    internal fun pendingRemotePull(progress: ReadingProgress): AudioPull? = synchronized(pullLock) {
        val from = progress.remotePullFrom ?: return null
        // Saving audio partway through a chain consumes only the pulls up to that checkpoint.
        val checkpoint = positions.getLong(checkpointRevisionKey(progress.bookUrl), -1L)
        val before = maxOf(from, checkpoint)
        if (before >= progress.positionRevision) return null
        AudioPull(progress.bookUrl, before.takeIf { it >= 0 }, progress.positionRevision)
    }

    internal fun markListened(bookId: String) {
        positions.edit().putLong(heardKey(bookId), System.currentTimeMillis()).apply()
    }

    internal fun hasListened(bookId: String): Boolean = markerTime(bookId) != null

    /**
     * Playback time from the listen marker, or null when the book never played here.
     * A saved checkpoint is not proof of listening: seeking while paused can write one.
     */
    internal fun markerTime(bookId: String): Long? {
        if (!positions.contains(heardKey(bookId))) return null
        // Older builds wrote a boolean here; a book with one counts as listened, time unknown.
        return try {
            positions.getLong(heardKey(bookId), 0L)
        } catch (_: ClassCastException) {
            0L
        }
    }

    internal fun forgetPositions(urls: List<String>) {
        val forgotten = urls.toSet()
        val active = positions.getString("active", null)
        val edit = positions.edit()
        urls.forEach {
            edit.remove(heardKey(it))
            edit.remove(checkpointRevisionKey(it))
        }
        positions.all.forEach { (key, value) ->
            if (value is String && key != "active" && record(key)?.optString("book") in forgotten) {
                edit.remove(key)
                if (key == active) edit.remove("active")
            }
        }
        edit.apply()
    }

    internal suspend fun forgetBooks(urls: List<String>) {
        forgetPositions(urls)
        files.forgetBooks(urls)
    }

    internal val activeRecording = callbackFlow {
        fun current(): ActiveRecording? {
            val key = positions.getString("active", null) ?: return null
            val saved = record(key) ?: return null
            val book = saved.optString("book").takeIf { it.isNotBlank() } ?: return null
            return ActiveRecording(book, saved.optLong("revision", -1).takeIf { it >= 0 })
        }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(current()) }
        positions.registerOnSharedPreferenceChangeListener(listener)
        trySend(current())
        awaitClose { positions.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    fun resume(recording: Recording): Long? =
        record(recording.checkpointKey)?.optLong("time", -1)?.takeIf { it in 0 until recording.tracks.duration }

    fun resumableRecording(recordings: List<Recording>): Recording? {
        val saved = recordings.filter { resume(it) != null }
        if (saved.size <= 1) return saved.singleOrNull()
        // Leave the choice to the narration sheet when several have a place and none is active.
        val active = positions.getString("active", null)
        return saved.firstOrNull { it.checkpointKey == active }
    }

    internal fun restore(recording: Recording, revision: Long?, pull: AudioPull? = null): Long? {
        if (positions.getString("active", null) != recording.checkpointKey) return null
        val last = record(recording.checkpointKey) ?: return null
        if (last.optString("snapshot") != recording.snapshot) return null
        val saved = last.optLong("revision", -1)
        if (saved != (revision ?: -1L)) {
            if (pull == null || !recording.aligned || last.optString("book") != pull.bookId ||
                revision != pull.adopted || saved != (pull.before ?: -1L)
            ) return null
        }
        return resume(recording)
    }

    fun dismiss() = synchronized(pullLock) {
        positions.edit().remove("active").apply()
    }

    fun captured(recording: Recording, revision: Long) {
        synchronized(pullLock) {
            val key = recording.checkpointKey
            if (positions.getString("active", null) != key) return
            val last = record(key) ?: return
            val book = last.optString("book").takeIf { it.isNotBlank() }
            val edit = positions.edit().putString(key, last.put("revision", revision).toString())
            if (book != null) edit.putLong(checkpointRevisionKey(book), revision)
            edit.apply()
        }
    }

    fun save(recording: Recording, time: Long, revision: Long?, locator: String?, bookId: String) = synchronized(pullLock) {
        val record = JSONObject().put("time", time).put("revision", revision)
            .put("locator", locator).put("snapshot", recording.snapshot).put("book", bookId)
        positions.edit().putString(recording.checkpointKey, record.toString())
            .putString("active", recording.checkpointKey)
            .putLong(checkpointRevisionKey(bookId), revision ?: -1L)
            .apply()
    }

    suspend fun forget(account: String) {
        removeAccount(account, null)
    }

    suspend fun rekey(from: String, to: String) = removeAccount(from, audioKey(to))

    private suspend fun removeAccount(account: String, replacement: String?) = withContext(Dispatchers.IO) {
        val prefix = audioKey(account)
        if (!files.forgetAccount(prefix, replacement)) return@withContext false
        val edit = positions.edit()
        val active = positions.getString("active", null)
        if (active?.startsWith(prefix) == true) edit.remove("active")
        for ((key, value) in positions.all) {
            if (!key.startsWith(prefix)) continue
            edit.remove(key)
            if (replacement != null && value is String) {
                val newKey = replacement + key.removePrefix(prefix)
                if (positions.contains(newKey)) continue
                edit.putString(newKey, value)
                if (active == key) edit.putString("active", newKey)
            }
        }
        edit.apply()
        cache.listFiles()?.filter { it.name.startsWith(prefix) }?.forEach { it.delete() }
        true
    }

    internal suspend fun map(key: String, current: suspend () -> Boolean, fetch: suspend (File) -> Unit, parse: suspend (File) -> Timeline): Timeline {
        cache.mkdirs()
        val file = File(cache, key)
        if (file.isFile) {
            try {
                return parse(file)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                file.delete()
            }
        }
        val tmp = File.createTempFile("loading", ".tmp", cache)
        try {
            fetch(tmp)
            val timeline = parse(tmp)
            check(current())
            if (tmp.renameTo(file) && !current()) {
                file.delete()
                error("Recording account changed")
            }
            var size = 0L
            cache.listFiles()?.filterNot { it.extension == "tmp" }?.sortedByDescending { it.lastModified() }?.forEach {
                size += it.length()
                if (size > 128L * 1024 * 1024) it.delete()
            }
            return timeline
        } finally {
            tmp.delete()
        }
    }
}
