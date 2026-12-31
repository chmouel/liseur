package com.chmouel.liseur.audiobook

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.chmouel.liseur.data.calibre.BookDownloadLocks
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

@OptIn(UnstableApi::class)
internal class AudioFiles(context: Context) {
    private val downloads = File(context.noBackupFilesDir, "audiobooks")
    private val writes = BookDownloadLocks()
    private val streams = File(context.cacheDir, "audio-streams")
    private val cache by lazy {
        SimpleCache(streams, LeastRecentlyUsedCacheEvictor(256L * 1024 * 1024), StandaloneDatabaseProvider(context))
    }
    val changes = MutableStateFlow(0)

    // Media3 creates the source on the loader thread. A broken or full cache
    // must not prevent playback. Downloads read hits without writing a second copy.
    fun cached(upstream: DataSource.Factory, readOnly: Boolean = false) = DataSource.Factory {
        runCatching {
            CacheDataSource.Factory()
                .setCache(cache)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                .setUpstreamDataSourceFactory(upstream)
                .apply { if (readOnly) setCacheWriteDataSinkFactory(null) }
                .createDataSource()
        }.getOrElse { upstream.createDataSource() }
    }

    fun accountDirectory(account: String) = downloads.resolve(audioKey(account))

    fun directory(account: String, bookUrl: String) =
        accountDirectory(account).resolve(audioKey(bookUrl))

    // Startup and the first worker share this sweep so it can never delete a live download.
    private val cleanup by lazy {
        downloads.walkTopDown().maxDepth(3)
            .filter { it.extension == "part" && !it.resolve("resume").isFile }
            .forEach { it.deleteRecursively() }
    }

    fun clearInterruptedDownloads() = cleanup

    private fun bookLockKey(destination: File): String = destination.parentFile?.name ?: destination.path

    suspend fun pruneAbandonedDownloads(active: suspend (String) -> Boolean) {
        clearInterruptedDownloads()
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(7)
        downloads.walkTopDown().maxDepth(3).filter { it.extension == "part" }.forEach { temp ->
            val marker = temp.resolve("resume")
            if (!marker.isFile || marker.lastModified() >= cutoff) return@forEach
            val destination = temp.resolveSibling(temp.nameWithoutExtension)
            writes.withBook(bookLockKey(destination)) {
                if (marker.isFile && marker.lastModified() < cutoff && !active(marker.readText())) {
                    temp.deleteRecursively()
                }
            }
        }
    }

    suspend fun discardPartial(bookUrl: String, key: String) {
        if (!key.matches(Regex("[a-f0-9]{192}"))) return
        val destination = downloads.resolve(key.take(64)).resolve(audioKey(bookUrl)).resolve(key.takeLast(64))
        writes.withBook(bookLockKey(destination)) {
            destination.resolveSibling("${destination.name}.part").deleteRecursively()
        }
    }

    suspend fun save(
        destination: File,
        current: suspend () -> Boolean,
        resumeKey: String? = null,
        write: suspend (File) -> Unit,
    ) = writes.withBook(bookLockKey(destination)) {
        clearInterruptedDownloads()
        check(current())
        val temp = destination.resolveSibling("${destination.name}.part")
        val marker = temp.resolve("resume")
        if (resumeKey == null || !marker.isFile || marker.readText() != resumeKey) temp.deleteRecursively()
        check(temp.isDirectory || temp.mkdirs())
        if (resumeKey != null) marker.writeText(resumeKey)
        var keep = false
        try {
            try {
                write(temp)
            } catch (e: Exception) {
                keep = resumeKey != null && (e is CancellationException || e is IOException) &&
                    temp.listFiles().orEmpty().any { it.name.firstOrNull()?.isDigit() == true && it.length() > 0 }
                throw e
            }
            check(current())
            currentCoroutineContext().ensureActive()
            marker.delete()
            check(temp.renameTo(destination))
            changes.update { it + 1 }
        } finally {
            if (!keep) temp.deleteRecursively()
        }
    }

    fun remove(directory: File) {
        directory.deleteRecursively()
        changes.update { it + 1 }
    }

    fun hasBook(bookUrl: String): Boolean {
        val id = audioKey(bookUrl)
        return downloads.listFiles().orEmpty().any { !it.resolve(id).listFiles().isNullOrEmpty() } ||
            (streams.exists() && cache.keys.any { it.substringAfter('/').substringBefore('/') == id })
    }

    suspend fun forgetBooks(urls: List<String>) {
        if (urls.isEmpty()) return
        val ids = urls.mapTo(hashSetOf()) { audioKey(it) }
        writes.withBooks(ids.toList()) {
            if (!downloads.exists() && !streams.exists()) return@withBooks
            downloads.listFiles()?.forEach { account ->
                account.listFiles()?.filter { it.name in ids }?.forEach { it.deleteRecursively() }
            }
            if (streams.exists()) cache.keys.filter { it.substringAfter('/').substringBefore('/') in ids }.forEach(cache::removeResource)
            changes.update { it + 1 }
        }
    }

    fun forgetAccount(prefix: String, replacement: String?): Boolean {
        val account = downloads.resolve(prefix)
        if (replacement == null) {
            account.deleteRecursively()
        } else {
            val target = downloads.resolve(replacement)
            if (target.exists() || (account.exists() && !account.renameTo(target))) return false
            // Markers inside moved .part directories still name the old account.
            // A restart compares the marker against the new key, so rewriting
            // keeps the partly downloaded tracks usable.
            target.walkTopDown().maxDepth(3).filter { it.name == "resume" && it.isFile }.forEach { marker ->
                runCatching {
                    val text = marker.readText()
                    if (text.startsWith(prefix)) marker.writeText(replacement + text.removePrefix(prefix))
                }
            }
        }
        if (streams.exists()) cache.keys.filter { it.startsWith("$prefix/") }.forEach(cache::removeResource)
        changes.update { it + 1 }
        return true
    }
}
