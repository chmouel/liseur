package com.chmouel.liseur.data.liseursync

import android.util.JsonReader
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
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
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.db.RemoteServerDao
import com.chmouel.liseur.data.library.BookFingerprintStore
import com.chmouel.liseur.data.remote.AudiobookSource
import com.chmouel.liseur.data.remote.LiveIdentity
import com.chmouel.liseur.data.remote.Recording
import com.chmouel.liseur.data.remote.RemoteHttp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

@OptIn(UnstableApi::class)
internal class LiseurSyncAudiobooks(
    private val servers: RemoteServerDao,
    private val works: WorkResolver,
    private val fingerprints: BookFingerprintStore,
    private val storage: AudioStorage,
    private val allowed: suspend (String) -> Boolean,
) : AudiobookSource {
    private val http = RemoteHttp(RemoteHttp.forDownloads().newBuilder().followRedirects(false).build())

    override suspend fun recordings(server: RemoteServer, book: Book): List<Recording> = withContext(Dispatchers.IO) {
        val id = works.catalogIdOf(book) ?: return@withContext emptyList()
        val credentials = server.credentials ?: return@withContext emptyList()
        if (!allowed(server.baseUrl)) return@withContext emptyList()
        val identity = LiveIdentity.from(server)
        fun current(row: RemoteServer?) = row != null && row.addedAt == server.addedAt && LiveIdentity.from(row) == identity
        val base = LiseurSyncApi.recordings(server.baseUrl, id)
        val json = http.client.newCall(http.request(base, credentials).build()).readRecording {
            if (it.isSuccessful) JSONObject(it.body.string()) else null
        } ?: return@withContext emptyList()
        val list = json.getJSONArray("recordings")
        if (list.length() == 0) return@withContext emptyList()
        val edition = json.getString("edition_sha256")
        val verified = fingerprints.of(book)?.sha256 == edition
        if (!current(servers.get())) return@withContext emptyList()
        List(list.length()) { n ->
            val r = list.getJSONObject(n)
            val source = r.getString("source")
            require(source == "local" || source == "audiobookshelf")
            val snapshot = r.getString("snapshot")
            require(snapshot.matches(Regex("[0-9a-f]{64}")))
            val title = r.getString("title").ifBlank { book.title }
            val key = audioKey(server.accountKey) + audioKey(book.url, edition, source, r.getString("revision"))
            val root = "$base/$source/$snapshot"
            val tracks = AudioTracks(r.getJSONArray("track_starts").times(), r.getLong("duration_ms"))
            val aligned = verified && r.getInt("normalization") == 1
            Recording(
                title, if (source == "local") "liseur-sync" else "Audiobookshelf",
                tracks, r.getJSONArray("chapter_starts").times(), key, snapshot, aligned,
                load = {
                    withContext(Dispatchers.IO) {
                        check(current(servers.get()) && allowed(server.baseUrl))
                        if (!aligned) Timeline(emptyList()) else storage.map(key + snapshot, current = { current(servers.get()) }, fetch = { file ->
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
                        }) { file ->
                            JsonReader(file.bufferedReader()).use { it.timeline(tracks.duration) }
                        }
                    }
                },
                media = {
                    val headers = http.request(root, credentials).build().headers.toMap()
                    val data = OkHttpDataSource.Factory(http.client).setDefaultRequestProperties(headers)
                    val extractors = DefaultExtractorsFactory().setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)
                    val factory = ProgressiveMediaSource.Factory(data, extractors)
                    tracks.starts.indices.map { i ->
                        factory.createMediaSource(MediaItem.Builder().setUri("$root/tracks/$i")
                            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build()).build())
                    }
                },
                valid = servers.observe().map { current(it) },
                revalidate = {
                    withContext(Dispatchers.IO) {
                        if (!current(servers.get()) || !allowed(server.baseUrl)) return@withContext false
                        val fresh = http.client.newCall(http.request(base, credentials).build()).readRecording {
                            if (it.isSuccessful) JSONObject(it.body.string()).getJSONArray("recordings") else null
                        } ?: return@withContext false
                        current(servers.get()) && (0 until fresh.length()).any {
                            fresh.getJSONObject(it).getString("snapshot") == snapshot
                        }
                    }
                },
            )
        }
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
    return Timeline(passages)
}
