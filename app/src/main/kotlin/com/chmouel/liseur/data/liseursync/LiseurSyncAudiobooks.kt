package com.chmouel.liseur.data.liseursync

import android.net.Uri
import android.util.JsonReader
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import com.chmouel.liseur.audiobook.AudioPassage
import com.chmouel.liseur.audiobook.AudioStorage
import com.chmouel.liseur.audiobook.AudioTracks
import com.chmouel.liseur.audiobook.AudioWord
import com.chmouel.liseur.audiobook.Timeline
import com.chmouel.liseur.audiobook.audioKey
import com.chmouel.liseur.data.calibre.BookDownloadLocks
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookDao
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.db.RemoteServerDao
import com.chmouel.liseur.data.library.BookFingerprintStore
import com.chmouel.liseur.data.remote.TransferProgress
import com.chmouel.liseur.data.remote.AudiobookSource
import com.chmouel.liseur.data.remote.LiveIdentity
import com.chmouel.liseur.data.remote.Recording
import com.chmouel.liseur.data.remote.RemoteCredentials
import com.chmouel.liseur.data.remote.RemoteHttp
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

private fun savedRecordings(directory: File): List<JSONObject> =
    directory.listFiles().orEmpty().mapNotNull { dir ->
        if (dir.extension == "part") return@mapNotNull null
        runCatching { JSONObject(dir.resolve("recording.json").readText()) }.getOrNull()
            ?.takeIf { it.optString("snapshot") == dir.name && it.optString("catalog").isNotBlank() }
    }

@OptIn(UnstableApi::class)
internal class LiseurSyncAudiobooks(
    private val servers: RemoteServerDao,
    private val books: BookDao,
    private val works: WorkResolver,
    private val fingerprints: BookFingerprintStore,
    private val storage: AudioStorage,
    private val refreshOnNetwork: suspend (suspend () -> Unit) -> Unit,
    private val allowed: suspend (String) -> Boolean,
) : AudiobookSource {
    private val refreshes = BookDownloadLocks()
    private val http = RemoteHttp(RemoteHttp.forDownloads().newBuilder().followRedirects(false).build())

    override fun downloadedBooks(server: RemoteServer, library: Flow<List<Book>>): Flow<Set<String>> =
        storage.files.changes.map {
            // Scan only completed downloads, once per file change. An adopted book keeps its local URL.
            val account = storage.files.accountDirectory(server.accountKey)
            account.listFiles().orEmpty().flatMap { directory ->
                savedRecordings(directory).map { it.getString("catalog") to directory.name }
            }.groupBy({ it.first }, { it.second })
        }.combine(library) { saved, books ->
            if (saved.isEmpty()) return@combine emptySet()
            books.mapNotNullTo(mutableSetOf()) { book ->
                val id = works.catalogIdOf(book) ?: return@mapNotNullTo null
                val directories = saved[id] ?: return@mapNotNullTo null
                book.url.takeIf { audioKey(it) in directories }
            }
        }.flowOn(Dispatchers.IO)

    override fun recordings(server: RemoteServer, book: Book, playback: Boolean): Flow<List<Recording>> = flow {
        val id = works.catalogIdOf(book) ?: return@flow
        val identity = LiveIdentity.from(server)
        fun sameAccount(row: RemoteServer?) = row != null && row.addedAt == server.addedAt &&
            row.kind == server.kind && row.accountKey == server.accountKey
        fun current(row: RemoteServer?) = row != null && row.canDownload && row.addedAt == server.addedAt &&
            LiveIdentity.from(row) == identity
        suspend fun currentBook(): Boolean {
            val row = books.getByUrl(book.url) ?: return false
            return row.id == book.id && row.linkGeneration == book.linkGeneration && works.catalogIdOf(row) == id
        }
        val base = LiseurSyncApi.recordings(server.baseUrl, id)
        val directory = storage.files.directory(server.accountKey, book.url)
        val cachePrefix = "${directory.parentFile!!.name}/${directory.name}/"
        suspend fun recording(r: JSONObject, credentials: RemoteCredentials? = null): Recording {
            val saved = credentials == null
            val edition = r.getString("edition")
            val source = r.getString("source")
            require(source == "local" || source == "audiobookshelf")
            val snapshot = r.getString("snapshot")
            require(snapshot.matches(Regex("[0-9a-f]{64}")))
            val title = r.getString("title").ifBlank { book.title }
            val key = audioKey(server.accountKey) + audioKey(book.url, edition, source, r.getString("revision"))
            val root = "$base/$source/$snapshot"
            val tracks = AudioTracks(r.getJSONArray("track_starts").times(), r.getLong("duration_ms"))
            val sizeBytes = r.optLong("size_bytes").takeIf { it > 0 }
            val hasMap = r.getInt("normalization") == 1
            val aligned = playback && hasMap && fingerprints.of(book)?.sha256 == edition
            val folder = directory.resolve(snapshot)
            val manifest = folder.resolve("recording.json")
            suspend fun fetch(file: File) = fetchMap(root, credentials, file)
            fun cacheKey(i: Int) = "$cachePrefix$snapshot/$i"
            fun track(i: Int) = "$root/tracks/$i"
            fun upstream(calls: Call.Factory) = OkHttpDataSource.Factory(calls)
                .setDefaultRequestProperties(http.request(root, credentials).build().headers.toMap())
            fun valid(row: RemoteServer?) = if (saved) sameAccount(row) && manifest.isFile else current(row)
            suspend fun available() = valid(servers.get()) && (saved || allowed(server.baseUrl))
            suspend fun parse(file: File) = JsonReader(file.bufferedReader()).use { it.timeline(tracks.duration) }
            return Recording(
                title, if (source == "local") "liseur-sync" else "Audiobookshelf",
                tracks, r.getJSONArray("chapter_starts").times(), key, snapshot, aligned,
                load = {
                    withContext(Dispatchers.IO) {
                        check(available())
                        if (!aligned) Timeline(emptyList()) else optionalTimeline(::available) {
                            if (saved) try {
                                parse(folder.mapFile(JSONObject(manifest.readText())))
                            } catch (_: FileNotFoundException) {
                                refreshes.withBook(folder.path) {
                                    parse(folder.mapFile(JSONObject(manifest.readText())))
                                }
                            } else storage.map(key + snapshot, { current(servers.get()) }, ::fetch, ::parse)
                        }
                    }
                },
                media = {
                    val data = if (saved) FileDataSource.Factory() else storage.files.cached(upstream(http.client))
                    val extractors = DefaultExtractorsFactory().setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)
                    val factory = ProgressiveMediaSource.Factory(data, extractors)
                    tracks.starts.indices.map { i ->
                        val uri = if (saved) Uri.fromFile(folder.resolve("$i")) else Uri.parse(track(i))
                        factory.createMediaSource(MediaItem.Builder().setUri(uri).setCustomCacheKey(cacheKey(i))
                            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build()).build())
                    }
                },
                valid = servers.observe().combine(storage.files.changes) { row, _ ->
                    valid(row)
                }.flowOn(Dispatchers.IO),
                revalidate = {
                    withContext(Dispatchers.IO) {
                        if (!available()) return@withContext false
                        if (saved) return@withContext true
                        val fresh = http.client.newCall(http.request(base, credentials).build()).readRecording {
                            if (it.isSuccessful) JSONObject(it.body.string()).getJSONArray("recordings") else null
                        } ?: return@withContext false
                        current(servers.get()) && (0 until fresh.length()).any {
                            fresh.getJSONObject(it).getString("snapshot") == snapshot
                        }
                    }
                },
                mapSnapshot = r.optString("map_snapshot", snapshot),
                sizeBytes = sizeBytes,
                offlineBytes = if (saved) r.getLong("bytes") else null,
                removeDownload = if (!saved) null else suspend { withContext(Dispatchers.IO) { storage.files.remove(folder) } },
                download = if (saved) null else { progress ->
                    withContext(Dispatchers.IO) {
                        storage.files.save(folder, resumeKey = key + snapshot, current = {
                            currentBook() && available()
                        }) { temp ->
                            var bytes = 0L
                            var total = sizeBytes
                            for (i in tracks.starts.indices) {
                                check(available())
                                // The snapshot pins every track. Only a complete track
                                // has its final name, even after process death.
                                val complete = temp.resolve("$i")
                                if (complete.isFile) {
                                    bytes += complete.length()
                                    progress(TransferProgress(bytes, total))
                                    continue
                                }
                                val part = temp.resolve("$i.partial")
                                val spec = DataSpec.Builder().setUri(track(i)).setKey(cacheKey(i)).setPosition(part.length()).build()
                                bytes += copyTrack(spec, part, { storage.files.cached(upstream(it), readOnly = true) }) { copied, expected ->
                                    if (tracks.starts.size == 1 && expected > 0) total = expected
                                    progress(TransferProgress(bytes + copied, total))
                                }
                                check(part.renameTo(complete))
                            }
                            if (hasMap) {
                                progress(TransferProgress(bytes, total, finishing = true))
                                val map = temp.resolve("map")
                                fetch(map)
                                bytes += map.length()
                            }
                            temp.resolve("recording.json").writeText(r.put("bytes", bytes).toString())
                        }
                    }
                },
            )
        }

        val manifests = savedRecordings(directory).filter { it.getString("catalog") == id }
        val saved = manifests.map { recording(it) }
        if (saved.isNotEmpty()) {
            if (!sameAccount(servers.get())) return@flow
            emit(saved)
        }
        if (!server.canDownload || !current(servers.get()) || !allowed(server.baseUrl)) return@flow
        val credentials = server.credentials ?: return@flow
        val json = http.client.newCall(http.request(base, credentials).build()).readRecording {
            if (it.isSuccessful) JSONObject(it.body.string()) else null
        } ?: return@flow
        val list = json.getJSONArray("recordings")
        val remote = mutableListOf<Recording>()
        val updated = saved.toMutableList()
        for (n in 0 until list.length()) {
            val entry = list.getJSONObject(n)
            entry.put("edition", json.getString("edition_sha256")).put("catalog", id)
            entry.remove("map_snapshot")
            val latest = recording(entry, credentials)
            val matches = saved.indices.filter { i ->
                val it = saved[i]
                it.checkpointKey == latest.checkpointKey && it.tracks.duration == latest.tracks.duration &&
                    it.tracks.starts == latest.tracks.starts
            }
            if (matches.isEmpty()) {
                remote.add(latest)
                continue
            }
            if (entry.getInt("normalization") != 1) continue
            val root = "$base/${entry.getString("source")}/${latest.snapshot}"
            for (index in matches) {
                val local = saved[index]
                if (local.mapSnapshot == latest.snapshot) continue
                val folder = directory.resolve(local.snapshot)
                try {
                    refreshOnNetwork {
                        val refreshed = refreshMap(folder, local, latest.snapshot, root, credentials) {
                            current(servers.get()) && currentBook() && allowed(server.baseUrl)
                        }
                        updated[index] = recording(refreshed)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A failed refresh leaves the download playable. Retry on the next discovery.
                }
            }
        }
        if ((remote.isNotEmpty() || updated != saved) && current(servers.get())) emit(updated + remote)
    }.flowOn(Dispatchers.IO)

    private fun File.mapFile(manifest: JSONObject): File {
        if (!manifest.has("map_snapshot")) return resolve("map")
        val snapshot = manifest.getString("map_snapshot")
        require(snapshot.matches(Regex("[0-9a-f]{64}")))
        return resolve("map-$snapshot")
    }

    private suspend fun refreshMap(
        folder: File,
        local: Recording,
        snapshot: String,
        root: String,
        credentials: RemoteCredentials,
        current: suspend () -> Boolean,
    ): JSONObject = refreshes.withBook(folder.path) {
        val manifest = folder.resolve("recording.json")
        val data = JSONObject(manifest.readText())
        if (data.optString("map_snapshot", local.snapshot) != local.mapSnapshot) return@withBook data
        check(current())
        val old = folder.mapFile(data)
        val temp = folder.resolve("map.tmp")
        val next = folder.resolve("recording.tmp")
        try {
            fetchMap(root, credentials, temp)
            JsonReader(temp.bufferedReader()).use { reader ->
                require(reader.timeline(local.tracks.duration).passages.isNotEmpty())
            }
            data.put("bytes", data.getLong("bytes") - old.length() + temp.length())
                .put("normalization", 1).put("map_snapshot", snapshot)
            next.writeText(data.toString())
            check(current())
            currentCoroutineContext().ensureActive()
            // Publish the manifest last so an interrupted update still points to a complete map.
            check(temp.renameTo(folder.mapFile(data)))
            check(next.renameTo(manifest))
            old.delete()
            storage.files.changes.update { it + 1 }
            data
        } finally {
            temp.delete()
            next.delete()
        }
    }

    private suspend fun fetchMap(root: String, credentials: RemoteCredentials?, file: File) {
        http.client.newCall(http.request("$root/map", credentials).build()).readRecording { response ->
            if (!response.isSuccessful) throw IOException("Recording unavailable")
            file.outputStream().use { output ->
                val input = response.body.byteStream()
                val buffer = ByteArray(32768)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 128L * 1024 * 1024)
                    output.write(buffer, 0, count)
                }
            }
        }
    }

    private suspend fun copyTrack(
        spec: DataSpec,
        file: File,
        source: (Call.Factory) -> DataSource.Factory,
        progress: (Long, Long) -> Unit,
    ): Long = suspendCancellableCoroutine { continuation ->
        val active = AtomicReference<Call>()
        continuation.invokeOnCancellation { active.get()?.cancel() }
        continuation.resumeWith(runCatching {
            val data = source(Call.Factory { request ->
                http.client.newCall(request).also {
                    active.set(it)
                    if (!continuation.isActive) it.cancel()
                }
            }).createDataSource()
            var total = spec.position
            try {
                val remaining = data.open(spec)
                val expected = if (remaining < 0) remaining else total + remaining
                if (total > 0) progress(total, expected)
                FileOutputStream(file, true).use { output ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        continuation.context.ensureActive()
                        val count = data.read(buffer, 0, buffer.size)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        total += count
                        progress(total, expected)
                    }
                }
                if (total == 0L || (expected >= 0 && total != expected)) throw IOException("Incomplete audio track")
                total
            } finally {
                data.close()
            }
        })
    }
}

private fun JSONArray.times() = List(length(), ::getLong)

// Keep cancellation attached through the body read. The IO caller owns the
// temporary file until execute() unwinds, even if the transfer is cancelled.
internal suspend fun <T> Call.readRecording(read: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        continuation.resumeWith(runCatching { execute().use(read) })
    }

/** A missing or malformed transcript must not disable an otherwise playable recording. */
internal suspend fun optionalTimeline(available: suspend () -> Boolean, load: suspend () -> Timeline): Timeline =
    try {
        load()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (!available()) throw e
        Timeline(emptyList())
    }

private suspend fun JsonReader.timeline(duration: Long): Timeline {
    val passages = mutableListOf<AudioPassage>()
    beginArray()
    while (hasNext()) {
        currentCoroutineContext().ensureActive()
        require(passages.size < 100000)
        var href = ""
        var text = ""
        var start = -1
        var end = -1
        var begin = -1L
        var finish = -1L
        var progression = -1.0
        val words = mutableListOf<AudioWord>()
        beginObject()
        while (hasNext()) {
            when (nextName()) {
                "href" -> href = nextString()
                "quote" -> text = nextString()
                "start_offset" -> start = nextInt()
                "end_offset" -> end = nextInt()
                "start_ms" -> begin = nextLong()
                "end_ms" -> finish = nextLong()
                "progression" -> progression = nextDouble()
                "words" -> {
                    beginArray()
                    while (hasNext()) {
                        beginArray()
                        words.add(AudioWord(nextInt(), nextInt(), nextLong(), nextLong()))
                        endArray()
                    }
                    endArray()
                }
                else -> skipValue()
            }
        }
        endObject()
        require(finish <= duration)
        passages.add(AudioPassage(href, text, start, end, begin, finish, progression, words))
    }
    endArray()
    require(peek() == android.util.JsonToken.END_DOCUMENT)
    return Timeline(passages)
}
