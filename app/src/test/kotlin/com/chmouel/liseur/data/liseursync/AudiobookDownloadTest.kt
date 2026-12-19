package com.chmouel.liseur.data.liseursync

import android.app.Application
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.room.Room
import com.chmouel.liseur.audiobook.AudioPlayback
import com.chmouel.liseur.audiobook.AudioStart
import com.chmouel.liseur.audiobook.AudioStorage
import com.chmouel.liseur.data.calibre.CredentialCipher
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.library.BookFingerprintStore
import com.chmouel.liseur.data.remote.TransferProgress
import com.chmouel.liseur.data.remote.ServerKind
import java.io.File
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
@androidx.annotation.OptIn(UnstableApi::class)
class AudiobookDownloadTest {
    private val context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, LiseurDatabase::class.java).build()
    private val http = MockWebServer()
    private val storage = AudioStorage(context)
    private val fingerprints = BookFingerprintStore(context, db.workIdentityDao())
    private val book = Book(
        id = 1, url = ServerKind.LISEUR_SYNC.remoteUrl("story"), title = "Story", author = null,
        source = null, addedAt = 1, coverPath = null, lastOpenedAt = null, remoteUuid = "story",
        localUri = File(context.filesDir, "story.epub").apply { writeText("story") }.toURI().toString(),
    )
    private lateinit var server: RemoteServer
    private val snapshot = "a".repeat(64)

    private fun source(store: AudioStorage, online: Boolean, downloads: Boolean = true) = LiseurSyncAudiobooks(
        db.remoteServerDao(), db.bookDao(), WorkResolver(db.workIdentityDao(), fingerprints), fingerprints, store,
        refreshOnNetwork = { if (downloads) it() },
    ) { online }

    @Before fun setup() = runBlocking {
        CredentialCipher.keyForTesting = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        http.start()
        server = RemoteServer(
            kind = ServerKind.LISEUR_SYNC, baseUrl = http.url("/").toString().trimEnd('/'),
            username = "reader", passwordCipher = null, apiKeyCipher = null, accountId = "device",
            userId = null, koboTokenCipher = null, canDownload = true, addedAt = 1,
            catalogSyncedAt = null, positionSyncedAt = null, syncToken = null,
            liseurTokenCipher = CredentialCipher.encrypt("test-token"),
        )
        db.remoteServerDao().upsert(server)
        db.bookDao().upsert(book)
        Unit
    }

    @After fun close() {
        db.close()
        http.close()
        CredentialCipher.keyForTesting = null
    }

    private suspend fun listing(
        size: Long? = null,
        tracks: String = "0,60000",
        snapshot: String = this.snapshot,
        revision: String = "rev",
    ) {
        val sizeField = size?.let { "\"size_bytes\":$it," }.orEmpty()
        val hash = fingerprints.of(book)!!.sha256
        http.enqueue(MockResponse(body = """
            {"edition_sha256":"$hash","recordings":[{"source":"local","title":"Story","revision":"$revision",
            "snapshot":"$snapshot","duration_ms":90000,${sizeField}"track_starts":[$tracks],"chapter_starts":[0],"normalization":1}]}
        """.trimIndent()))
    }

    @Test fun libraryTracksOnlyCompletedRecordingsForThisAccountAndBook() = runBlocking {
        listing(tracks = "0")
        http.enqueue(MockResponse(body = "audio"))
        http.enqueue(MockResponse(body = "[]"))
        val provider = source(storage, true)
        val remote = provider.recordings(server, book, playback = false).single().single()
        val library = flowOf(listOf(book, book.copy(url = "file:///duplicate.epub")))
        val downloads = provider.downloadedBooks(server, library).produceIn(this)
        try {
            withTimeout(5000) {
                assertTrue(downloads.receive().isEmpty())
                remote.download!! {}
                assertEquals(setOf(book.url), downloads.receive())
                assertTrue(provider.downloadedBooks(server.copy(accountId = "other"), library).first().isEmpty())
                val replaced = flowOf(listOf(book.copy(remoteUuid = "another")))
                assertTrue(provider.downloadedBooks(server, replaced).first().isEmpty())
                val saved = source(storage, false).recordings(server, book, playback = true).first().single()
                saved.removeDownload!!()
                assertTrue(downloads.receive().isEmpty())
                assertEquals(3, http.requestCount)
            }
        } finally {
            downloads.cancel()
        }
    }

    @Test fun downloadReopensWithTranscriptWithoutNetworkAndCanBeRemoved() = runBlocking {
        listing(size = 11)
        http.enqueue(MockResponse(body = "first"))
        http.enqueue(MockResponse(body = "second"))
        http.enqueue(MockResponse(body = "[]"))
        val remote = source(storage, true).recordings(server, book, playback = false).single().single()
        assertEquals(11L, remote.sizeBytes)
        val progress = mutableListOf<TransferProgress>()
        remote.download!! { progress.add(it) }
        assertEquals(45, progress.first { it.bytes == 5L }.percent)
        assertEquals(TransferProgress(11, 11, finishing = true), progress.last())
        assertEquals(null, progress.last().percent)
        val offline = source(AudioStorage(context), false)
        http.enqueue(MockResponse(code = 503))
        assertTrue(source(storage, true).recordings(server, book, playback = true).single().single().revalidate())
        val saved = offline.recordings(server, book, playback = true).single().single()
        assertTrue(saved.aligned)
        assertEquals(13L, saved.offlineBytes)
        assertTrue(saved.revalidate())
        assertTrue(saved.valid.first())
        assertTrue(saved.load().passages.isEmpty())
        assertEquals(listOf("first", "second"), saved.media().map {
            val uri = it.mediaItem.localConfiguration!!.uri
            assertEquals("file", uri.scheme)
            File(uri.path!!).readText()
        })
        assertEquals(5, http.requestCount)
        saved.removeDownload!!()
        assertFalse(saved.valid.first())
        assertTrue(offline.recordings(server, book, playback = false).firstOrNull() == null)
    }

    @Test fun savedPlaybackSurvivesLostDownloadAccessButNotAnAccountSwitch() = runBlocking {
        listing(tracks = "0")
        http.enqueue(MockResponse(body = "audio"))
        http.enqueue(MockResponse(body = "[]"))
        val provider = source(storage, true)
        val remote = provider.recordings(server, book, playback = false).single().single()
        remote.download!! {}
        listing(tracks = "0")
        val saved = provider.recordings(server, book, playback = true).single().single()

        val restricted = server.copy(canDownload = false, liseurTokenCipher = null)
        db.remoteServerDao().upsert(restricted)
        assertFalse(remote.valid.first())
        assertTrue(saved.valid.first())
        assertTrue(saved.revalidate())
        val local = provider.recordings(restricted, book, playback = false).single().single()
        assertEquals(7L, local.offlineBytes)
        assertTrue(provider.recordings(restricted, book, playback = true).single().single().load().passages.isEmpty())
        assertEquals(4, http.requestCount)

        val other = server.copy(accountId = "other", canDownload = false)
        db.remoteServerDao().upsert(other)
        assertFalse(saved.valid.first())
        assertFalse(saved.revalidate())
        assertTrue(provider.recordings(other, book, playback = true).firstOrNull() == null)
    }

    private fun transcript(begin: Long) = """[{"href":"c.xhtml","quote":"Read","start_offset":0,"end_offset":4,
        "start_ms":$begin,"end_ms":5000,"progression":0.1}]"""

    private suspend fun downloadStory() {
        listing()
        http.enqueue(MockResponse(body = "first"))
        http.enqueue(MockResponse(body = "second"))
        http.enqueue(MockResponse(body = transcript(1000)))
        val remote = source(storage, true).recordings(server, book, playback = false).single().single()
        remote.download!! {}
        repeat(4) { http.takeRequest() }
    }

    @Test fun refreshReplacesOnlyTheMapAndKeepsOfflinePlaybackAndResume() = runBlocking {
        downloadStory()
        val previous = source(storage, false).recordings(server, book, playback = true).single().single()
        storage.save(previous, 42000L, 3L, null, book.url)
        val start = AudioStart(previous, previous.load(), 42000L)
        val player = AudioPlayback(
            start, MutableStateFlow(start.time), MutableStateFlow(null), MutableStateFlow(null),
            MutableStateFlow(0L), { error("Refreshing timings must not seek") }, {},
        )
        val changesBeforeRefresh = storage.files.changes.value
        val changed = "b".repeat(64)
        listing(snapshot = changed)
        http.enqueue(MockResponse(body = transcript(250)))
        val provider = source(storage, true)
        val emissions = provider.recordings(server, book, playback = true).toList()
        assertEquals(changesBeforeRefresh + 1, storage.files.changes.value)
        assertEquals(listOf(snapshot, changed), emissions.map { it.single().mapSnapshot })
        assertTrue(http.takeRequest().url.encodedPath.endsWith("/recordings"))
        assertTrue(http.takeRequest().url.encodedPath.endsWith("/local/$changed/map"))
        assertEquals(6, http.requestCount)
        val refreshed = emissions.last().single()
        assertEquals(1000L, start.timeline.passages.single().begin)
        player.refreshTranscript(emissions.last())
        assertEquals(250L, start.timeline.passages.single().begin)
        assertEquals(42000L, player.position.value)
        assertEquals(previous.downloadKey, refreshed.downloadKey)
        assertEquals(42000L, storage.restore(refreshed, 3L))
        assertTrue(previous.valid.first())
        assertEquals(11L + transcript(250).length, refreshed.offlineBytes)
        val saved = source(AudioStorage(context), false).recordings(server, book, playback = true).single().single()
        assertEquals(250L, saved.load().passages.single().begin)
        assertEquals(listOf("first", "second"), saved.media().map {
            File(it.mediaItem.localConfiguration!!.uri.path!!).readText()
        })
        listing(snapshot = changed)
        assertEquals(changed, provider.recordings(server, book, playback = false).single().single().mapSnapshot)
        assertEquals(7, http.requestCount)
    }

    @Test fun blockedAndInvalidRefreshKeepTheLastGoodMap() = runBlocking {
        downloadStory()
        val changed = "b".repeat(64)
        listing(snapshot = changed)
        val blocked = source(storage, true, downloads = false).recordings(server, book, playback = true).single().single()
        assertEquals(1000L, blocked.load().passages.single().begin)
        assertEquals(5, http.requestCount)
        listing(snapshot = changed)
        http.enqueue(MockResponse(body = "[{"))
        val saved = source(storage, true).recordings(server, book, playback = true).single().single()
        assertEquals(1000L, saved.load().passages.single().begin)
        assertEquals(7, http.requestCount)
    }

    @Test fun changedAudioRemainsASeparateDownload() = runBlocking {
        downloadStory()
        listing(snapshot = "b".repeat(64), revision = "different")
        val choices = source(storage, true).recordings(server, book, playback = true).toList().last()
        assertEquals(2, choices.size)
        assertEquals(1000L, choices.first().load().passages.single().begin)
        assertNotNull(choices.last().download)
        assertEquals(5, http.requestCount)
    }

    @Test fun refreshUpdatesAllSavedCopiesOfTheSameAudio() = runBlocking {
        downloadStory()
        val older = "c".repeat(64)
        val root = storage.files.directory(server.accountKey, book.url)
        val firstDir = root.resolve(snapshot)
        val secondDir = root.resolve(older)
        firstDir.copyRecursively(secondDir)
        val manifest = org.json.JSONObject(secondDir.resolve("recording.json").readText())
            .put("snapshot", older)
        secondDir.resolve("recording.json").writeText(manifest.toString())

        val changed = "b".repeat(64)
        listing(snapshot = changed)
        http.enqueue(MockResponse(body = transcript(250)))
        http.enqueue(MockResponse(body = transcript(250)))

        val refreshed = source(storage, true).recordings(server, book, playback = true).toList().last()
        assertEquals(2, refreshed.size)
        assertEquals(setOf(snapshot, older), refreshed.map { it.snapshot }.toSet())
        assertTrue(refreshed.all { it.mapSnapshot == changed })
        assertTrue(refreshed.all { it.load().passages.single().begin == 250L })
    }

    @Test fun singleTrackUsesResponseLengthWithoutServerSize() = runBlocking {
        listing(tracks = "0")
        http.enqueue(MockResponse(body = "single"))
        http.enqueue(MockResponse(body = "[]"))
        val remote = source(storage, true).recordings(server, book, playback = false).single().single()
        val progress = mutableListOf<TransferProgress>()
        remote.download!! { progress.add(it) }
        assertEquals(6L, progress.first().totalBytes)
        assertEquals(99, progress.first { it.bytes == 6L }.percent)
    }

    @Test fun progressHandlesLargeRecordings() {
        assertEquals(50, TransferProgress(3_000_000_000, 6_000_000_000).percent)
    }

    @Test fun resumeAfterRestartSkipsFinishedTracksAndContinuesMidTrack() = runBlocking {
        listing(size = 100005)
        http.enqueue(MockResponse(body = "first"))
        http.enqueue(MockResponse(body = "x".repeat(100000)))
        val remote = source(storage, true).recordings(server, book, playback = false).single().single()
        var received = 0L
        try {
            remote.download!! {
                if (it.bytes > 5) {
                    received = it.bytes
                    throw kotlinx.coroutines.CancellationException()
                }
            }
        } catch (_: kotlinx.coroutines.CancellationException) { }
        repeat(3) { http.takeRequest() }
        val offset = received - 5
        assertTrue(offset in 1 until 100000L)
        assertTrue(source(storage, false).downloadedBooks(server, flowOf(listOf(book))).first().isEmpty())
        listing(size = 100005)
        http.enqueue(MockResponse.Builder().code(206).addHeader("Content-Range", "bytes $offset-99999/100000")
            .body("x".repeat(100000 - offset.toInt())).build())
        http.enqueue(MockResponse(body = "[]"))
        val restarted = AudioStorage(context)
        val next = source(restarted, true).recordings(server, book, playback = false).single().single()
        next.download!! {}
        http.takeRequest()
        assertEquals("bytes=$offset-", http.takeRequest().headers["Range"])
        val saved = restarted.files.directory(server.accountKey, book.url).resolve(snapshot)
        assertEquals("first", saved.resolve("0").readText())
        assertEquals("x".repeat(100000), saved.resolve("1").readText())
        assertEquals(6, http.requestCount)
    }

    @Test fun stalledTrackCancelsWithoutPublishingOrKeepingPartialData() = runBlocking {
        listing()
        http.enqueue(MockResponse.Builder().body("first").bodyDelay(5, TimeUnit.SECONDS).build())
        val remote = source(storage, true).recordings(server, book, playback = false).single().single()
        http.takeRequest()
        val job = launch(Dispatchers.IO) { remote.download!! {} }
        assertNotNull(http.takeRequest(5, TimeUnit.SECONDS))
        withTimeout(2000) { job.cancelAndJoin() }
        assertTrue(storage.files.directory(server.accountKey, book.url).listFiles().isNullOrEmpty())
    }

    @Test fun noRequestsForUnlinkedBooksBrowseServersOrAccountsWithoutDownloadAccess() = runBlocking {
        val provider = source(storage, true)
        val local = book.copy(url = "file:///story", remoteUuid = null)
        assertTrue(provider.recordings(server, local, playback = false).firstOrNull() == null)
        assertTrue(provider.recordings(server, book.copy(browseServerId = 2L), playback = false).firstOrNull() == null)
        assertTrue(provider.recordings(server.copy(canDownload = false), book, playback = false).firstOrNull() == null)
        http.enqueue(MockResponse(body = """{"recordings":[]}"""))
        assertTrue(provider.recordings(server, book, playback = false).firstOrNull() == null)
        assertEquals(1, http.requestCount)
    }

    @Test fun downloadReusesStreamedBytes() = runBlocking(Dispatchers.IO) {
        listing()
        val remote = source(storage, true).recordings(server, book, playback = false).single().single()
        val track = remote.media().first().mediaItem.localConfiguration!!
        val spec = DataSpec.Builder().setUri(track.uri).setKey(track.customCacheKey).build()
        val upstream = DataSource.Factory { androidx.media3.datasource.ByteArrayDataSource("first".toByteArray()) }
        val data = storage.files.cached(upstream).createDataSource()
        try {
            data.open(spec)
            val buffer = ByteArray(100)
            while (data.read(buffer, 0, buffer.size) >= 0) { }
        } finally {
            data.close()
        }
        http.enqueue(MockResponse(body = "second"))
        http.enqueue(MockResponse(body = "[]"))
        http.enqueue(MockResponse(code = 404))
        val progress = mutableListOf<TransferProgress>()
        remote.download!! { progress.add(it) }
        assertTrue(progress.all { it.percent == null })
        assertEquals(11L, progress.last().bytes)
        assertEquals(3, http.requestCount)
        assertEquals("first", storage.files.directory(server.accountKey, book.url).resolve("$snapshot/0").readText())
    }
}
