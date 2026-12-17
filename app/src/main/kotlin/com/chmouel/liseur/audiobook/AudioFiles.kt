package com.chmouel.liseur.audiobook

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

@OptIn(UnstableApi::class)
internal class AudioFiles(context: Context) {
    private val downloads = File(context.noBackupFilesDir, "audiobooks")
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

    fun directory(account: String, bookUrl: String) =
        downloads.resolve(audioKey(account)).resolve(audioKey(bookUrl))

    // Startup and the first worker share this sweep so it can never delete a live download.
    private val cleanup by lazy {
        downloads.walkTopDown().maxDepth(3)
            .filter { it.extension == "part" }
            .forEach { it.deleteRecursively() }
    }

    fun clearInterruptedDownloads() = cleanup

    suspend fun save(destination: File, current: suspend () -> Boolean, write: suspend (File) -> Unit) {
        clearInterruptedDownloads()
        val temp = destination.resolveSibling("${destination.name}.part")
        temp.deleteRecursively()
        check(temp.mkdirs())
        try {
            write(temp)
            currentCoroutineContext().ensureActive()
            check(current())
            check(temp.renameTo(destination))
            if (!current()) {
                destination.deleteRecursively()
                error("Recording no longer available")
            }
            changes.update { it + 1 }
        } finally {
            temp.deleteRecursively()
        }
    }

    fun remove(directory: File) {
        directory.deleteRecursively()
        changes.update { it + 1 }
    }

    fun forgetBooks(urls: List<String>) {
        if (!downloads.exists() && !streams.exists()) return
        val ids = urls.mapTo(hashSetOf()) { audioKey(it) }
        downloads.listFiles()?.forEach { account ->
            account.listFiles()?.filter { it.name in ids }?.forEach { it.deleteRecursively() }
        }
        if (streams.exists()) cache.keys.filter { it.substringAfter('/').substringBefore('/') in ids }.forEach(cache::removeResource)
        changes.update { it + 1 }
    }

    fun forgetAccount(prefix: String, replacement: String?): Boolean {
        val account = downloads.resolve(prefix)
        if (replacement == null) {
            account.deleteRecursively()
        } else {
            val target = downloads.resolve(replacement)
            if (target.exists() || (account.exists() && !account.renameTo(target))) return false
        }
        if (streams.exists()) cache.keys.filter { it.startsWith("$prefix/") }.forEach(cache::removeResource)
        changes.update { it + 1 }
        return true
    }
}
