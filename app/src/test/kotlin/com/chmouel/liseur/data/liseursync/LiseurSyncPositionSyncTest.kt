package com.chmouel.liseur.data.liseursync

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.calibre.CredentialCipher
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.db.ReadingProgress
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.db.SessionTransmission
import com.chmouel.liseur.data.db.SyncPeerState
import com.chmouel.liseur.data.db.recordLocal
import com.chmouel.liseur.data.remote.BookSyncMode
import com.chmouel.liseur.data.remote.ServerKind
import com.chmouel.liseur.data.remote.RemoteHttp
import com.chmouel.liseur.data.library.BookFingerprintStore
import com.chmouel.liseur.data.library.BookMetadataOverrideRepository
import com.chmouel.liseur.data.library.FinishedState
import com.chmouel.liseur.domain.FinishedOverride
import com.chmouel.liseur.domain.NarrativeCoverage
import com.chmouel.liseur.domain.ReadingStatus
import com.chmouel.liseur.domain.ReadingStatusChoice
import com.chmouel.liseur.domain.searchLibrary
import com.chmouel.liseur.data.remote.PreviewOutcome
import com.chmouel.liseur.data.remote.ResumeConfidence
import com.chmouel.liseur.data.remote.ResolveOutcome
import com.chmouel.liseur.data.remote.SyncFailure
import com.chmouel.liseur.data.remote.SyncOutcome
import com.chmouel.liseur.data.remote.LiveIdentity
import com.chmouel.liseur.data.remote.LiveTopic
import com.chmouel.liseur.reader.progress.ExactLocatorAnchor
import com.chmouel.liseur.reader.progress.ResourceAnchor
import com.chmouel.liseur.sync.PositionSyncCoordinator
import com.chmouel.liseur.sync.SyncScope
import com.chmouel.liseur.translate.SavedTranslations
import com.chmouel.liseur.translate.TranslationCacheDatabase
import java.io.File
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Keeping a reader's place in step with a liseur-sync server.
 *
 * The two things that would be unforgivable are covered first: reading
 * that arrived must never be skipped over by a cursor that moved
 * without it, and a book that has never been near a catalog server must
 * still sync, because that is the whole reason this partner exists.
 */
@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class LiseurSyncPositionSyncTest {

    private lateinit var server: MockWebServer
    private lateinit var db: LiseurDatabase
    private lateinit var file: File

    @Before
    fun open() {
        CredentialCipher.keyForTesting =
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        db = Room.inMemoryDatabaseBuilder(context, LiseurDatabase::class.java).build()
        file = File.createTempFile("book", ".epub").apply { writeBytes(ByteArray(4096) { 3 }) }
    }

    @After
    fun close() {
        server.close()
        db.close()
        file.delete()
        CredentialCipher.keyForTesting = null
    }

    @Test
    fun `Spotify refresh imports a catalog book position through the regular changes feed`() = runTest {
        connect()
        db.bookDao().upsert(local().copy(remoteUuid = "catalog-1"))
        alias(sourceSent = true)
        server.enqueue(json("""{"reading":0.75,"updated":true}"""))
        server.enqueue(json("""{"ops":[${op(seq = 9, progression = 0.75)}],"high_water":9}"""))

        val sync = sync()
        sync.refreshSpotifyOnOpen(LOCAL)
        assertNull(db.readingProgressDao().get(LOCAL))
        assertEquals(SyncOutcome.Success, sync.syncBook(LOCAL))

        val sent = requests()
        assertEquals("/v1/books/catalog-1/spotify", sent.first().target)
        assertEquals("refresh", JSONObject(sent.first().body!!.utf8()).getString("action"))
        assertTrue(sent[1].target.startsWith("/v1/changes"))
        assertEquals(0.75, db.readingProgressDao().get(LOCAL)!!.totalProgression!!, 0.0)
    }

    @Test
    fun `Spotify refresh uses the browse server credentials and catalog id`() = runTest {
        connect()
        db.remoteServerDao().upsert(
            db.remoteServerDao().get()!!.copy(
                id = 2L,
                liseurTokenCipher = CredentialCipher.encrypt("browse-secret"),
            ),
        )
        db.bookDao().upsert(local().copy(remoteUuid = "browse-1", browseServerId = 2L))
        server.enqueue(json("""{"reading":0.4,"updated":false}"""))
        resolved("browse-work")
        server.enqueue(json("""{"ops":[],"status":[],"furthest":[]}"""))

        sync().refreshSpotifyOnOpen(LOCAL)

        val request = requests().first()
        assertEquals("/v1/books/browse-1/spotify", request.target)
        assertEquals("Bearer browse-secret", request.headers["Authorization"])
    }

    @Test
    fun `Spotify refresh on a saved browse account pulls its position without moving either cursor`() = runTest {
        connect(cursor = 5, deviceId = "main-device", stableAccountId = "main-account")
        val browse = MockWebServer()
        browse.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val browseUrl = browse.url("/").toString().removeSuffix("/")
            val browseAccount = db.remoteServerDao().get()!!.copy(
                id = 2L,
                baseUrl = browseUrl,
                catalogUrl = browseUrl,
                accountId = "browse-device",
                liseurAccountId = "browse-account",
                liseurTokenCipher = CredentialCipher.encrypt("browse-secret"),
                syncCursorSeq = 12L,
            )
            db.remoteServerDao().upsert(browseAccount)
            db.bookDao().upsert(local().copy(remoteUuid = "browse-1", browseServerId = browseAccount.id))
            browse.enqueue(json("""{"reading":0.75,"updated":true}"""))
            browse.enqueue(json("""{"work_id":"browse-work","confidence":"high","created":false}"""))
            browse.enqueue(json("""{"ops":[{"op_id":"browse-op-9","work_id":"browse-work","seq":9,"progression":0.75,"client_ts":"${SyncOps.formatTime(NOW)}","device_id":"browse-other"}],"status":[],"furthest":[],"furthest_floor":0}"""))

            sync().refreshSpotifyOnOpen(LOCAL)

            assertEquals(0.75, db.readingProgressDao().get(LOCAL)!!.totalProgression!!, 0.0)
            assertEquals(5L, db.remoteServerDao().get()!!.syncCursorSeq)
            assertEquals(12L, db.remoteServerDao().get(browseAccount.id)!!.syncCursorSeq)
            assertNotNull(db.workIdentityDao().alias(LOCAL, browseAccount.accountKey))
            assertNull(db.syncPeerStateDao().get(LOCAL, db.remoteServerDao().get()!!.accountKey))

            val sent = List(3) { browse.takeRequest() }
            assertEquals("/v1/books/browse-1/spotify", sent[0].target)
            assertEquals("/v1/books/browse-1/resolve", sent[1].target)
            assertTrue(sent[2].target.startsWith("/v1/works/browse-work/positions?limit="))
            assertTrue(sent.all { it.headers["Authorization"] == "Bearer browse-secret" })
            assertTrue(requests().isEmpty())
        } finally {
            browse.close()
        }
    }

    @Test
    fun `Spotify browse catalog resolution is bounded by the opening budget`() = runTest {
        connect()
        val browse = MockWebServer()
        browse.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val browseUrl = browse.url("/").toString().removeSuffix("/")
            val browseAccount = db.remoteServerDao().get()!!.copy(
                id = 2L,
                baseUrl = browseUrl,
                catalogUrl = browseUrl,
                accountId = "browse-device",
                liseurAccountId = "browse-account",
                liseurTokenCipher = CredentialCipher.encrypt("browse-secret"),
            )
            db.remoteServerDao().upsert(browseAccount)
            db.bookDao().upsert(local().copy(remoteUuid = "browse-1", browseServerId = browseAccount.id))
            browse.enqueue(json("""{"reading":0.75,"updated":true}"""))
            browse.enqueue(
                MockResponse.Builder()
                    .headersDelay(5, TimeUnit.SECONDS)
                    .body("{}")
                    .build(),
            )

            val startedAt = System.nanoTime()
            sync().refreshSpotifyOnOpen(LOCAL)
            val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

            assertTrue("browse refresh took ${elapsedMillis}ms", elapsedMillis < 4_000L)
            assertEquals("/v1/books/browse-1/spotify", browse.takeRequest().target)
            assertEquals("/v1/books/browse-1/resolve", browse.takeRequest().target)
            assertNull(db.readingProgressDao().get(LOCAL))
        } finally {
            browse.close()
        }
    }

    @Test
    fun `Spotify refresh leaves an unsent local reading position alone`() = runTest {
        connect()
        db.bookDao().upsert(local().copy(remoteUuid = "catalog-1"))
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)

        sync().refreshSpotifyOnOpen(LOCAL)

        assertTrue(requests().isEmpty())
        assertEquals(0.4, db.readingProgressDao().get(LOCAL)!!.totalProgression!!, 0.0)
    }

    @Test
    fun `a book off an SD card syncs, having no catalog server at all`() = runTest {
        // Nothing else in the app would ever sync this book: it came
        // from a folder, not from a server.
        connect()
        db.bookDao().upsert(local())
        db.readingProgressDao().recordLocal(
            bookUrl = LOCAL,
            locatorJson = LOCATOR,
            progression = 0.4,
            readingSpeed = null,
            status = "reading",
            updatedAt = NOW,
        )
        resolved()
        seeded()
        server.enqueue(json("""{"ops":[]}"""))
        accepted()

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val ops = requests().last { it.target.startsWith("/v1/ops") }
        val sent = JSONObject(ops.body!!.utf8()).getJSONArray("ops").getJSONObject(0)
        assertEquals("w-1", sent.getString("work_id"))
        assertEquals(0.4, sent.getDouble("progression"), 0.0)
        assertEquals("/c1.xhtml", sent.getJSONObject("locator").getString("href"))
        // Settled, so the next run has nothing to say about it.
        assertEquals(1L, db.syncPeerStateDao().get(LOCAL, peer())?.ackedRevision)
    }

    @Test
    fun `an interrupted push is simply repeated, and the server knows it`() = runTest {
        connect()
        db.bookDao().upsert(local())
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        resolved()
        seeded()
        server.enqueue(json("""{"ops":[]}"""))
        // The op reached the server; the answer did not reach us.
        server.enqueue(MockResponse(code = 500, body = ""))

        sync().syncAll(null)
        val first = JSONObject(
            requests().last { it.target.startsWith("/v1/ops") }.body!!.utf8(),
        ).getJSONArray("ops").getJSONObject(0)

        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(
            json("""{"results":[{"op_id":"${first.getString("op_id")}","status":"duplicate"}]}"""),
        )
        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val second = JSONObject(
            requests().last { it.target.startsWith("/v1/ops") }.body!!.utf8(),
        ).getJSONArray("ops").getJSONObject(0)
        // Byte for byte, or the server would call it a contradiction.
        assertEquals(first.toString(), second.toString())
        assertEquals(1L, db.syncPeerStateDao().get(LOCAL, peer())?.ackedRevision)
    }

    @Test
    fun `the cursor does not move past reading it did not write down`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        server.enqueue(
            json(
                """{"ops":[${op(seq = 9, progression = 0.75)}],"has_more":false,"high_water":9}""",
            ),
        )

        sync().syncAll(null)

        assertEquals(9L, db.remoteServerDao().get()?.syncCursorSeq)
        // A fresh process asks from there, not from the beginning.
        val next = requests().first { it.target.startsWith("/v1/changes") }
        assertTrue(next.target.contains("since=0"))
        assertEquals(0.75, db.readingProgressDao().get(LOCAL)?.totalProgression!!, 0.0001)
    }

    @Test
    fun `a pending page cannot advance the cursor after the account is restored`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.target.startsWith("/v1/changes")) return json("""{"ops":[]}""")
                runBlocking {
                    val connected = db.remoteServerDao().get()!!
                    db.remoteServerDao().upsert(
                        connected.copy(addedAt = connected.addedAt + 1, syncCursorSeq = 0),
                    )
                }
                return json(
                    """{"ops":[${op(seq = 9, progression = 0.75)}],
                        "has_more":false,"high_water":9}""".trimIndent(),
                )
            }
        }

        val identity = LiveIdentity.from(db.remoteServerDao().get()!!)
        sync().refresh(identity, setOf(LiveTopic.POSITIONS))

        assertEquals(0L, db.remoteServerDao().get()!!.syncCursorSeq)
        assertNull(db.readingProgressDao().get(LOCAL))
        assertEquals(listOf("/v1/changes?since=0&limit=500"), requests().map { it.target })
    }

    // -- An explicit reading status (ADR-0066) -----------------------------
    //
    // Whether a book is finished is a fact the reader can state, not
    // something a threshold infers: a book marked read at 0.4 is read,
    // and a partial recording at 0.998 is not over. It travels beside the
    // position, is owed and acknowledged on its own, and is never landed
    // as a move.

    @Test
    fun `starting over syncs a reset and a single reading choice`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        progress.recordLocal(LOCAL, LOCATOR, 0.4, null, "Reading", NOW)
        val state = FinishedState(db.bookDao(), progress)
        state.setFinished(LOCAL, true)
        val before = progress.get(LOCAL)!!
        state.setReadingChoice(LOCAL, ReadingStatusChoice.READING, resetPosition = true)
        val reset = progress.get(LOCAL)!!
        assertEquals(before.statusRevision + 1, reset.statusRevision)
        assertEquals(before.positionRevision + 1, reset.positionRevision)
        assertEquals(ReadingProgress.EMPTY_LOCATOR, reset.locatorJson)
        assertEquals(0.0, reset.totalProgression!!, 0.0)
        assertTrue(reset.hasPendingUnreadReset())
        assertNull(db.bookDao().getByUrl(LOCAL)!!.finishedAt)

        val sent = mutableListOf<JSONObject>()
        server.dispatcher = opsAndChanges(ops = { sent += it })
        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))
        val status = sent.single { it.optString("kind") == "status" }
        assertEquals("reading", status.getString("reading_status"))
        assertEquals(0.0, status.getDouble("progression"), 0.0)
        assertFalse(reset.hasPendingUnreadReset(db.syncPeerStateDao().get(LOCAL, peer())!!.ackedRevision))
    }

    @Test
    fun `a book marked read away from its end is sent as a status act`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        db.readingProgressDao().setFinishedOverride(
            LOCAL,
            FinishedOverride.FINISHED.ordinal,
            ReadingStatus.FINISHED.wireName,
            0.4,
            NOW + 1,
        )
        val sent = mutableListOf<JSONObject>()
        server.dispatcher = opsAndChanges(ops = { sent += it })

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val statusRevision = db.readingProgressDao().get(LOCAL)!!.statusRevision
        val status = sent.single { it.optString("kind") == "status" }
        assertEquals(
            SyncOps.statusOpIdFor("device-a", "w-1", statusRevision),
            status.getString("op_id"),
        )
        assertEquals("finished", status.getString("reading_status"))
        assertEquals(0.4, status.getDouble("progression"), 0.0001)
        // Acknowledged by its own revision, so the position beside it can
        // still be owed, retried or turned without touching it.
        assertEquals(
            statusRevision,
            db.syncPeerStateDao().get(LOCAL, peer())!!.ackedStatusRevision,
        )
    }

    @Test
    fun `a choice made on one device is a choice on the next`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        db.readingProgressDao().setFinishedOverride(
            LOCAL,
            FinishedOverride.FINISHED.ordinal,
            ReadingStatus.FINISHED.wireName,
            0.4,
            NOW + 1,
        )
        var act = ""
        var page = """{"ops":[],"high_water":0}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.target.startsWith("/v1/ops")) {
                    return json(if (request.target.startsWith("/v1/changes")) page else """{"ops":[]}""")
                }
                val ops = JSONObject(request.body!!.utf8()).getJSONArray("ops")
                for (index in 0 until ops.length()) {
                    val op = ops.getJSONObject(index)
                    if (op.optString("kind") == "status") act = op.toString()
                }
                return applied(request)
            }
        }
        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))
        assertTrue(act.isNotEmpty())

        // A second device, its own library, the same book at the same
        // place, reading only what the first one sent.
        val second = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<android.app.Application>(),
            LiseurDatabase::class.java,
        ).build()
        try {
            second.remoteServerDao().upsert(db.remoteServerDao().get()!!)
            second.bookDao().upsert(local())
            second.workIdentityDao().upsert(
                com.chmouel.liseur.data.db.WorkAlias(
                    bookUrl = LOCAL,
                    peerId = peer(),
                    workId = "w-1",
                    confidence = "high",
                    confirmed = true,
                    seeded = true,
                    resolvedAt = NOW,
                ),
            )
            second.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
            page = """{"ops":[$act],"has_more":false,"high_water":9}"""

            assertEquals(SyncOutcome.Success, sync(database = second).syncBook(LOCAL))

            val there = second.readingProgressDao().get(LOCAL)!!
            assertEquals(FinishedOverride.FINISHED, there.override)
            assertEquals(0.4, there.totalProgression!!, 0.0001)
            assertNotNull(second.bookDao().getByUrl(LOCAL)!!.finishedAt)
        } finally {
            second.close()
        }
    }

    @Test
    fun `an unknown status stays pending when the cursor advances`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        server.dispatcher = opsAndChanges(
            page = """{"ops":[${statusOp(seq = 9, progression = 0.4, status = "future_choice", deviceId = "other")}],
                "has_more":false,"high_water":9}""".trimIndent(),
        )

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))
        val pending = db.syncPeerStateDao().get(LOCAL, peer())!!
        assertEquals("future_choice", pending.pendingStatusChoice)
        assertEquals(9L, pending.pendingStatusSeq)
        assertTrue(pending.hasPendingStatus)
    }

    @Test
    fun `an unknown status from this device stays pending`() = runTest {
        connect(deviceId = "device-a")
        db.bookDao().upsert(local())
        alias(deviceId = "device-a")
        server.dispatcher = opsAndChanges(
            page = """{"ops":[${statusOp(seq = 9, progression = 0.4, status = "future_choice", deviceId = "device-a")}],
                "has_more":false,"high_water":9}""".trimIndent(),
        )

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))
        val pending = db.syncPeerStateDao().get(LOCAL, peer("device-a"))!!
        assertEquals("future_choice", pending.pendingStatusChoice)
        assertEquals(9L, pending.pendingStatusSeq)
        assertTrue(pending.hasPendingStatus)
    }

    @Test
    fun `preview retains an unknown choice from this device`() = runTest {
        connect(deviceId = "device-a")
        db.bookDao().upsert(local())
        alias(deviceId = "device-a")
        server.enqueue(json("""{"ops":[],"status":[${statusOp(seq = 9, progression = 0.4, status = "future_choice", deviceId = "device-a")}]}"""))

        sync().previewBook(LOCAL)

        assertEquals("future_choice", db.syncPeerStateDao().get(LOCAL, peer("device-a"))!!.pendingStatusChoice)
    }

    @Test
    fun `seeding retains an unknown choice from this device`() = runTest {
        connect(deviceId = "device-a")
        db.bookDao().upsert(local())
        alias(deviceId = "device-a", seeded = false)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.target.startsWith("/v1/works/w-1/positions") ->
                    json("""{"ops":[],"status":[${statusOp(seq = 9, progression = 0.4, status = "future_choice", deviceId = "device-a")}]}""")
                request.target.startsWith("/v1/changes") -> json("""{"ops":[],"high_water":9}""")
                else -> json("""{"ops":[]}""")
            }
        }

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))
        assertEquals("future_choice", db.syncPeerStateDao().get(LOCAL, peer("device-a"))!!.pendingStatusChoice)
    }

    @Test
    fun `account heads retain an unknown choice from this device`() = runTest {
        connect(deviceId = "device-a")
        val catalog = (1..2).map { "liseur-sync:book-$it" }
        catalog.forEach { url -> db.bookDao().upsert(local().copy(url = url, localUri = null, lastOpenedAt = null)) }
        namedTogether("book-1" to "w-1", "book-2" to "w-2")
        server.enqueue(json("""{"ops":[${statusOp(seq = 9, progression = 0.4, status = "future_choice", deviceId = "device-a")}],"snapshot_seq":9}"""))
        server.enqueue(json("""{"ops":[],"has_more":false,"high_water":9}"""))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))
        assertEquals("future_choice", db.syncPeerStateDao().get(catalog.first(), peer("device-a"))!!.pendingStatusChoice)
    }

    @Test
    fun `choosing automatic sends a withdrawal despite an unknown pending choice`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        progress.upsert(com.chmouel.liseur.data.db.ReadingProgress(LOCAL, LOCATOR, 0.4, updatedAt = NOW))
        db.syncPeerStateDao().persistPendingStatus(LOCAL, peer(), "future_choice", NOW, 9)
        FinishedState(db.bookDao(), progress).setReadingChoice(LOCAL, com.chmouel.liseur.domain.ReadingStatusChoice.AUTOMATIC)
        val sent = mutableListOf<JSONObject>()
        server.dispatcher = opsAndChanges(ops = { sent += it })

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))
        assertEquals("automatic", sent.single { it.optString("kind") == "status" }.getString("reading_status"))
    }

    @Test
    fun `cursor recovery adopts a saved choice from this device at the same sequence`() = runTest {
        connect(cursor = 5, deviceId = "device-a")
        db.bookDao().upsert(local())
        alias(deviceId = "device-a")
        db.syncPeerStateDao().persistPendingStatus(LOCAL, peer("device-a"), "paused", NOW, 9)
        server.enqueue(MockResponse(code = 410, body = """{"error":"resync_required"}"""))
        server.enqueue(json("""{"ops":[${statusOp(seq = 9, progression = 0.4, status = "paused", deviceId = "device-a")}],"snapshot_seq":9}"""))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        assertEquals(FinishedOverride.PAUSED, db.readingProgressDao().get(LOCAL)!!.override)
        assertFalse(db.syncPeerStateDao().get(LOCAL, peer("device-a"))!!.hasPendingStatus)
        assertEquals(9L, db.remoteServerDao().get()!!.syncCursorSeq)
    }

    @Test
    fun `cursor recovery clears a saved choice superseded by a newer own act`() = runTest {
        connect(cursor = 5, deviceId = "device-a")
        db.bookDao().upsert(local())
        alias(deviceId = "device-a")
        db.syncPeerStateDao().persistPendingStatus(LOCAL, peer("device-a"), "paused", NOW, 8)
        server.enqueue(MockResponse(code = 410, body = """{"error":"resync_required"}"""))
        server.enqueue(json("""{"ops":[${statusOp(seq = 9, progression = 0.4, status = "automatic", deviceId = "device-a")}],"snapshot_seq":9}"""))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        assertFalse(db.syncPeerStateDao().get(LOCAL, peer("device-a"))!!.hasPendingStatus)
        assertNull(db.readingProgressDao().get(LOCAL))
    }

    @Test
    fun `a stored status is adopted when this version understands it`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        db.syncPeerStateDao().persistPendingStatus(LOCAL, peer(), "paused", NOW, 9)
        server.dispatcher = opsAndChanges()

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))
        assertEquals(FinishedOverride.PAUSED, db.readingProgressDao().get(LOCAL)!!.override)
        assertFalse(db.syncPeerStateDao().get(LOCAL, peer())!!.hasPendingStatus)
    }

    @Test
    fun `richer choices and withdrawal preserve the local place`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        progress.recordLocal(LOCAL, LOCATOR, 0.99, null, ReadingStatus.READING.wireName, NOW)
        db.syncPeerStateDao().settle(LOCAL, peer(), 1, 0.99, ReadingStatus.READING.wireName, NOW)
        val choices = listOf(
            "want_to_read" to FinishedOverride.WANT_TO_READ,
            "reading" to FinishedOverride.READING,
            "paused" to FinishedOverride.PAUSED,
            "did_not_finish" to FinishedOverride.DID_NOT_FINISH,
            "automatic" to FinishedOverride.NONE,
        )
        for ((index, item) in choices.withIndex()) {
            val seq = 9L + index
            server.dispatcher = opsAndChanges(
                page = """{"ops":[${statusOp(seq = seq, progression = 0.2, status = item.first, deviceId = "other")}],
                    "has_more":false,"high_water":$seq}""".trimIndent(),
            )
            assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))
            val row = progress.get(LOCAL)!!
            assertEquals(item.second, row.override)
            assertEquals(0.99, row.totalProgression!!, 0.0001)
            assertEquals(item.second == FinishedOverride.NONE, db.bookDao().getByUrl(LOCAL)!!.finishedAt != null)
        }
    }

    @Test
    fun `a choice about a book never opened here still arrives`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        server.dispatcher = opsAndChanges(
            page = """{"ops":[${statusOp(seq = 9, progression = 0.4)}],
                "has_more":false,"high_water":9}
            """.trimIndent(),
        )

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        assertNotNull(db.bookDao().getByUrl(LOCAL)!!.finishedAt)
        val row = db.readingProgressDao().get(LOCAL)!!
        assertEquals(FinishedOverride.FINISHED, row.override)
        // Nothing says where the reader is, so nothing invents a place
        assertNull(row.totalProgression)
    }

    @Test
    fun `a status act takes over a book pulled from another account`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        progress.recordLocal(LOCAL, LOCATOR, 0.4, null, ReadingStatus.READING.wireName, NOW)
        val library = "komga|https://komga.example|7"
        progress.ackPush(
            LOCAL,
            progress.get(LOCAL)!!.localRevision,
            0.4,
            ReadingStatus.READING.wireName,
            library,
            NOW,
        )
        assertEquals(library, progress.get(LOCAL)!!.ownerAccount)
        var changes = 0
        val sent = mutableListOf<JSONObject>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.target.startsWith("/v1/ops")) {
                    val ops = JSONObject(request.body!!.utf8()).getJSONArray("ops")
                    for (index in 0 until ops.length()) sent += ops.getJSONObject(index)
                    return applied(request)
                }
                if (request.target.startsWith("/v1/changes")) {
                    changes++
                    return json(
                        if (changes == 1) {
                            """{"ops":[${statusOp(seq = 9, progression = 0.4)}],
                                "has_more":false,"high_water":9}""".trimIndent()
                        } else {
                            """{"ops":[],"high_water":9}"""
                        },
                    )
                }
                return json("""{"ops":[]}""")
            }
        }

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val adopted = progress.get(LOCAL)!!
        assertEquals(FinishedOverride.FINISHED, adopted.override)
        assertEquals(peer(), adopted.ownerAccount)
        assertEquals(0, sent.count { it.optString("kind") == "status" })
        assertEquals(
            adopted.statusRevision,
            db.syncPeerStateDao().get(LOCAL, peer())!!.ackedStatusRevision,
        )
        assertTrue(progress.ownedByOther(peer()).isEmpty())

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))
        assertEquals(FinishedOverride.FINISHED, progress.get(LOCAL)!!.override)
        assertEquals(0, sent.count { it.optString("kind") == "status" })
    }

    @Test
    fun `resuming reading is delivered as a withdrawal, not as silence`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        progress.recordLocal(LOCAL, LOCATOR, 0.3, null, ReadingStatus.READING.wireName, NOW)
        progress.setFinishedOverride(
            LOCAL,
            FinishedOverride.UNREAD.ordinal,
            ReadingStatus.READY_TO_READ.wireName,
            0.0,
            NOW + 1,
        )
        // The unread mark already reached the server; only the reading on
        // that withdrew it is still owed.
        db.syncPeerStateDao().settleStatus(LOCAL, peer(), progress.get(LOCAL)!!.statusRevision)
        progress.recordLocal(
            bookUrl = LOCAL,
            locatorJson = LOCATOR,
            progression = 0.1,
            readingSecondsPerPosition = null,
            readingPaceSamples = null,
            readingPaceElapsedMs = null,
            readingPaceEvidence = null,
            status = ReadingStatus.READING.wireName,
            updatedAt = NOW + 2,
            resumesReading = true,
        )
        val sent = mutableListOf<JSONObject>()
        server.dispatcher = opsAndChanges(ops = { sent += it })

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val status = sent.single { it.optString("kind") == "status" }
        assertEquals("automatic", status.getString("reading_status"))
    }

    @Test
    fun `a status act never moves the reader to the sender's place`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        db.readingProgressDao()
            .recordLocal(LOCAL, LOCATOR, 0.9, null, ReadingStatus.READING.wireName, NOW)
        server.dispatcher = opsAndChanges(
            page = """{"ops":[${statusOp(seq = 9, progression = 0.2, status = "unread")}],
                "has_more":false,"high_water":9}
            """.trimIndent(),
        )

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val row = db.readingProgressDao().get(LOCAL)!!
        assertEquals(0.9, row.totalProgression!!, 0.0001)
        assertEquals(FinishedOverride.UNREAD, row.override)
        assertNull(db.bookDao().getByUrl(LOCAL)!!.finishedAt)
    }

    @Test
    fun `a partial recording at the end of its range does not finish the book`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        server.dispatcher = opsAndChanges(
            page = """{"ops":[${op(seq = 9, progression = 0.998, coverage = "partial")}],
                "has_more":false,"high_water":9}
            """.trimIndent(),
        )

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val row = db.readingProgressDao().get(LOCAL)!!
        assertEquals(0.998, row.totalProgression!!, 0.0001)
        assertEquals(NarrativeCoverage.PARTIAL, row.narrativeCoverage)
        assertNull(db.bookDao().getByUrl(LOCAL)!!.finishedAt)
    }

    @Test
    fun `a full recording at the same place finishes the book`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        server.dispatcher = opsAndChanges(
            page = """{"ops":[${op(seq = 9, progression = 0.998, coverage = "full")}],
                "has_more":false,"high_water":9}
            """.trimIndent(),
        )

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        assertNotNull(db.bookDao().getByUrl(LOCAL)!!.finishedAt)
    }

    @Test
    fun `a choice made here and never delivered outranks the one that arrived`() = runTest {
        // ADR-0066: an act the server has not acknowledged is sent
        // afterwards, so it gets the higher sequence and wins. Adopting
        // the arrival instead would throw away what the reader last did.
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        progress.recordLocal(LOCAL, LOCATOR, 0.4, null, ReadingStatus.READING.wireName, NOW)
        progress.setFinishedOverride(
            LOCAL,
            FinishedOverride.FINISHED.ordinal,
            ReadingStatus.FINISHED.wireName,
            0.4,
            NOW + 1,
        )
        db.syncPeerStateDao().settle(LOCAL, peer(), progress.get(LOCAL)!!.localRevision, 0.4, "reading", NOW)
        val sent = mutableListOf<JSONObject>()
        server.dispatcher = opsAndChanges(
            page = """{"ops":[${statusOp(seq = 9, progression = 0.4, status = "unread", deviceId = "other")}],
                "has_more":false,"high_water":9}
            """.trimIndent(),
            ops = { sent += it },
        )

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        assertEquals(FinishedOverride.FINISHED, db.readingProgressDao().get(LOCAL)!!.override)
        val act = sent.single { it.optString("kind") == "status" }
        assertEquals("finished", act.getString("reading_status"))
        // Left waiting rather than settled: this device's own act is
        // what settles it, when it comes back around.
        assertTrue(db.syncPeerStateDao().get(LOCAL, peer())!!.hasPendingStatus)
    }

    @Test
    fun `a choice that already reached the server is replaced rather than re-sent`() = runTest {
        // The other device made its choice after this one's had been
        // acknowledged, so its act is the later fact. Nothing is sent
        // back over it.
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        progress.recordLocal(LOCAL, LOCATOR, 0.4, null, ReadingStatus.READING.wireName, NOW)
        progress.setFinishedOverride(
            LOCAL,
            FinishedOverride.FINISHED.ordinal,
            ReadingStatus.FINISHED.wireName,
            0.4,
            NOW + 1,
        )
        db.syncPeerStateDao().settle(LOCAL, peer(), progress.get(LOCAL)!!.localRevision, 0.4, "reading", NOW)
        db.syncPeerStateDao().settleStatus(LOCAL, peer(), progress.get(LOCAL)!!.statusRevision)
        val sent = mutableListOf<JSONObject>()
        server.dispatcher = opsAndChanges(
            page = """{"ops":[${statusOp(seq = 12, progression = 0.4, status = "unread", deviceId = "other")}],
                "has_more":false,"high_water":12}
            """.trimIndent(),
            ops = { sent += it },
        )

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val row = db.readingProgressDao().get(LOCAL)!!
        assertEquals(FinishedOverride.UNREAD, row.override)
    }

    @Test
    fun `a stale position does not undo a newer choice, and neither is lost`() = runTest {
        // One page of the feed, two kinds of op. An older position beside
        // a newer act must not erase the act, and the act must not erase
        // the place.
        connect()
        db.bookDao().upsert(local())
        alias()
        server.dispatcher = opsAndChanges(
            page = """{"ops":[${op(seq = 9, progression = 0.5, deviceId = "other")},
                ${statusOp(seq = 10, progression = 0.5, status = "finished", deviceId = "other")}],
                "has_more":false,"high_water":10}
            """.trimIndent(),
        )

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val row = db.readingProgressDao().get(LOCAL)!!
        assertEquals(0.5, row.totalProgression!!, 0.0001)
        assertEquals(FinishedOverride.FINISHED, row.override)
        assertNotNull(db.bookDao().getByUrl(LOCAL)!!.finishedAt)
    }

    @Test
    fun `a position arriving after a choice leaves the choice alone`() = runTest {
        // Only `automatic` withdraws a choice; a page turned afterwards
        // says where the reader is, not what they decided.
        connect()
        db.bookDao().upsert(local())
        alias()
        server.dispatcher = opsAndChanges(
            page = """{"ops":[${statusOp(seq = 9, progression = 0.2, status = "unread", deviceId = "other")},
                ${op(seq = 10, progression = 0.7, deviceId = "other")}],
                "has_more":false,"high_water":10}
            """.trimIndent(),
        )

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val row = db.readingProgressDao().get(LOCAL)!!
        assertEquals(0.7, row.totalProgression!!, 0.0001)
        assertEquals(FinishedOverride.UNREAD, row.override)
        assertNull(db.bookDao().getByUrl(LOCAL)!!.finishedAt)
    }

    @Test
    fun `a withdrawal lets the stored place decide, not the act's own place`() = runTest {
        // ADR-0066 excludes the act's progression from resolution: the
        // newest position and the coverage that came with it decide.
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        progress.recordLocal(LOCAL, LOCATOR, 0.3, null, ReadingStatus.READING.wireName, NOW)
        FinishedState(db.bookDao(), progress).recordFinished(LOCAL)
        db.syncPeerStateDao().settle(LOCAL, peer(), progress.get(LOCAL)!!.localRevision, 0.3, "reading", NOW)
        db.syncPeerStateDao().settleStatus(LOCAL, peer(), progress.get(LOCAL)!!.statusRevision)
        assertNotNull(db.bookDao().getByUrl(LOCAL)!!.finishedAt)
        server.dispatcher = opsAndChanges(
            page = """{"ops":[${statusOp(seq = 12, progression = 0.99, status = "automatic", deviceId = "other")}],
                "has_more":false,"high_water":12}
            """.trimIndent(),
        )

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val row = db.readingProgressDao().get(LOCAL)!!
        assertEquals(FinishedOverride.NONE, row.override)
        assertEquals(0.3, row.totalProgression!!, 0.0001)
        // The act said 0.99 and the stored place is 0.3: the place wins.
        assertNull(db.bookDao().getByUrl(LOCAL)!!.finishedAt)
    }

    @Test
    fun `taking a choice does not leave a clean book owing its position`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        progress.recordLocal(LOCAL, LOCATOR, 0.4, null, ReadingStatus.READING.wireName, NOW)
        db.syncPeerStateDao().settle(LOCAL, peer(), 1, 0.4, ReadingStatus.READING.wireName, NOW)
        val sent = mutableListOf<JSONObject>()
        server.dispatcher = opsAndChanges(
            page = """{"ops":[${statusOp(seq = 9, progression = 0.4, status = "finished", deviceId = "other")}],
                "has_more":false,"high_water":9}
            """.trimIndent(),
            ops = { sent += it },
        )

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        assertEquals(FinishedOverride.FINISHED, db.readingProgressDao().get(LOCAL)!!.override)
        // Adopting a status is not a move, so there is nothing to send.
        assertTrue(sent.isEmpty())
        val row = db.readingProgressDao().get(LOCAL)!!
        assertEquals(row.localRevision, db.syncPeerStateDao().get(LOCAL, peer())!!.ackedRevision)

        // And the run after it has nothing to say either.
        server.dispatcher = opsAndChanges(ops = { sent += it })
        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `a book never opened here does not stay owing a position it does not have`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        server.dispatcher = opsAndChanges(
            page = """{"ops":[${statusOp(seq = 9, progression = 0.4, status = "finished", deviceId = "other")}],
                "has_more":false,"high_water":9}
            """.trimIndent(),
        )

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val row = db.readingProgressDao().get(LOCAL)!!
        assertNull(row.totalProgression)
        assertEquals(row.localRevision, db.syncPeerStateDao().get(LOCAL, peer())!!.ackedRevision)

        val sent = mutableListOf<JSONObject>()
        server.dispatcher = opsAndChanges(ops = { sent += it })
        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `an unanswered act is replayed as the same bytes after a page is turned`() = runTest {
        // The act reached the server and the answer did not reach us. The
        // reader then turned a page, which changes the payload a rebuilt
        // act would carry — the server would refuse it as a conflict on a
        // name it already holds.
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        progress.recordLocal(LOCAL, LOCATOR, 0.4, null, ReadingStatus.READING.wireName, NOW)
        progress.setFinishedOverride(
            LOCAL,
            FinishedOverride.FINISHED.ordinal,
            ReadingStatus.FINISHED.wireName,
            0.4,
            NOW + 1,
        )
        db.syncPeerStateDao().settle(LOCAL, peer(), progress.get(LOCAL)!!.localRevision, 0.4, "reading", NOW)
        val sent = mutableListOf<JSONObject>()
        var attempts = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.target.startsWith("/v1/ops")) {
                    val body = if (request.target.startsWith("/v1/changes")) {
                        """{"ops":[],"high_water":0}"""
                    } else {
                        """{"ops":[]}"""
                    }
                    return json(body)
                }
                val ops = JSONObject(request.body!!.utf8()).getJSONArray("ops")
                for (index in 0 until ops.length()) sent += ops.getJSONObject(index)
                attempts++
                return if (attempts == 1) MockResponse(code = 500, body = "") else applied(request)
            }
        }

        sync().syncBook(LOCAL)
        progress.recordLocal(LOCAL, LOCATOR, 0.6, null, ReadingStatus.READING.wireName, NOW + 5)

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val acts = sent.filter { it.optString("kind") == "status" }
        assertEquals(2, acts.size)
        assertEquals(acts[0].toString(), acts[1].toString())
        assertEquals(
            progress.get(LOCAL)!!.statusRevision,
            db.syncPeerStateDao().get(LOCAL, peer())!!.ackedStatusRevision,
        )
    }

    @Test
    fun `the same act answered twice is settled once, and never appended again`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        progress.recordLocal(LOCAL, LOCATOR, 0.4, null, ReadingStatus.READING.wireName, NOW)
        progress.setFinishedOverride(
            LOCAL,
            FinishedOverride.FINISHED.ordinal,
            ReadingStatus.FINISHED.wireName,
            0.4,
            NOW + 1,
        )
        db.syncPeerStateDao().settle(LOCAL, peer(), progress.get(LOCAL)!!.localRevision, 0.4, "reading", NOW)
        val sent = mutableListOf<JSONObject>()
        var attempts = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.target.startsWith("/v1/ops")) {
                    val body = if (request.target.startsWith("/v1/changes")) {
                        """{"ops":[],"high_water":0}"""
                    } else {
                        """{"ops":[]}"""
                    }
                    return json(body)
                }
                val ops = JSONObject(request.body!!.utf8()).getJSONArray("ops")
                for (index in 0 until ops.length()) sent += ops.getJSONObject(index)
                attempts++
                if (attempts == 1) return MockResponse(code = 500, body = "")
                val results = (0 until ops.length()).joinToString(",") {
                    """{"op_id":"${ops.getJSONObject(it).getString("op_id")}","status":"duplicate"}"""
                }
                return json("""{"results":[$results]}""")
            }
        }

        sync().syncBook(LOCAL)
        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val revision = progress.get(LOCAL)!!.statusRevision
        assertEquals(revision, db.syncPeerStateDao().get(LOCAL, peer())!!.ackedStatusRevision)
        assertNull(db.syncPeerStateDao().get(LOCAL, peer())!!.statusSentOp)

        sent.clear()
        server.dispatcher = opsAndChanges(ops = { sent += it })
        sync().syncBook(LOCAL)
        assertEquals(0, sent.count { it.optString("kind") == "status" })
    }

    @Test
    fun `a partial recording taken from a disagreement does not finish the book`() = runTest {
        // Accepting a preserved conflict must carry the coverage that came
        // with the place, or 0.998 of a partial recording finishes the
        // ebook the moment it lands.
        connect()
        db.bookDao().upsert(local())
        alias()
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.5, null, ReadingStatus.READING.wireName, NOW)
        server.enqueue(
            json(
                """{"ops":[${op(seq = 7, progression = 0.998, coverage = "partial")}]}""",
            ),
        )

        val sync = sync()
        assertTrue(sync.previewBook(LOCAL) is PreviewOutcome.Ready)
        assertEquals(ResolveOutcome.Done, sync.takeRemotePosition(LOCAL, 1))

        val row = db.readingProgressDao().get(LOCAL)!!
        assertEquals(0.998, row.totalProgression!!, 0.0001)
        assertEquals(NarrativeCoverage.PARTIAL, row.narrativeCoverage)
        assertNull(db.bookDao().getByUrl(LOCAL)!!.finishedAt)
    }

    @Test
    fun `a position sent on carries the coverage that came with it`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        server.dispatcher = opsAndChanges(
            page = """{"ops":[${op(seq = 9, progression = 0.5, coverage = "partial")}],
                "has_more":false,"high_water":9}
            """.trimIndent(),
        )
        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        // Marking it read is this device's own act, so the place travels
        // again — and it still came from a partial recording.
        db.readingProgressDao().setFinishedOverride(
            LOCAL,
            FinishedOverride.FINISHED.ordinal,
            ReadingStatus.FINISHED.wireName,
            0.5,
            NOW + 2,
        )
        val sent = mutableListOf<JSONObject>()
        server.dispatcher = opsAndChanges(ops = { sent += it })
        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val position = sent.single { it.optString("kind") != "status" }
        assertEquals("partial", position.optString("coverage"))
    }

    @Test
    fun `a partial place is acknowledged as reading, not as finished`() = runTest {
        // The agreed status has to be the one the pushed position
        // resolves to. Calling a partial 0.998 agreed-finished would make
        // the next comparison of the same place look like two moves.
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "edition")
        db.readingProgressDao().restoreBackupPosition(
            LOCAL, LOCATOR, 0.998, NOW, NOW, coverage = "partial",
        )
        val sent = mutableListOf<JSONObject>()
        server.dispatcher = opsAndChanges(ops = { sent += it })
        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))
        assertTrue(sent.any { it.optString("coverage") == "partial" })
        val state = db.syncPeerStateDao().get(LOCAL, peer())!!
        assertEquals(ReadingStatus.READING.wireName, state.agreedStatus)
        assertNull(db.bookDao().getByUrl(LOCAL)!!.finishedAt)
    }

    @Test
    fun `a choice taken while the unread reset is owed keeps it owed`() = runTest {
        // The reset is a position debt with its own acknowledgement.
        // Adopting somebody else's finished act must not retire it, or
        // the server keeps the old place the reset was meant to clear.
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        progress.recordLocal(LOCAL, LOCATOR, 0.8, null, ReadingStatus.READING.wireName, NOW)
        FinishedState(db.bookDao(), progress).setFinished(LOCAL, false)
        val reset = progress.get(LOCAL)!!
        assertNotNull(reset.unreadResetRevision)
        // The unread act itself was delivered; the place it reset is
        // what is still owed, so the peer acknowledges the status only.
        db.syncPeerStateDao().settle(LOCAL, peer(), 0, 0.8, ReadingStatus.READING.wireName, NOW)
        val owed = db.syncPeerStateDao().get(LOCAL, peer())!!
        db.syncPeerStateDao().upsert(owed.copy(ackedStatusRevision = reset.statusRevision))
        server.dispatcher = opsAndChanges(
            page = """{"ops":[${statusOp(seq = 9, progression = 0.4)}],
                "has_more":false,"high_water":9}
            """.trimIndent(),
        )
        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))
        val after = progress.get(LOCAL)!!
        assertEquals(FinishedOverride.FINISHED, after.override)
        // The reset is still owed: nothing but a position acknowledgement
        // may clear it.
        assertEquals(reset.unreadResetRevision, after.unreadResetRevision)
        assertTrue(after.hasPendingUnreadReset(after.ackedRevision))
    }

    @Test
    fun `a peak keeps the coverage of the partial recording it came from`() = runTest {
        // The 0.998 arrived as a partial recording and became this
        // device's peak. Reading back to 0.5 leaves the peak as the only
        // thing still pointing at it, and a peak forwarded without its
        // marker finishes the book on the device that takes it.
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "edition")
        val progress = db.readingProgressDao()
        progress.restoreBackupPosition(LOCAL, LOCATOR, 0.998, NOW, NOW, coverage = "partial")
        progress.recordLocal(LOCAL, LOCATOR, 0.5, null, ReadingStatus.READING.wireName, NOW + 1)
        val sent = mutableListOf<JSONObject>()
        server.dispatcher = opsAndChanges(ops = { sent += it })

        assertEquals(SyncOutcome.Success, sync(furthest = true).syncBook(LOCAL))

        val peak = sent.single { it.optDouble("progression") > 0.99 }
        assertEquals("partial", peak.optString("coverage"))
        val row = progress.get(LOCAL)!!
        assertEquals(0.998, row.peakProgression!!, 0.0001)
        assertEquals(NarrativeCoverage.PARTIAL, row.peakNarrativeCoverage)
        assertNull(db.bookDao().getByUrl(LOCAL)!!.finishedAt)
    }

    @Test
    fun `a choice made before status revisions existed is still uploaded`() = runTest {
        // Migration 58→59 left a historical override at revision zero, so
        // nothing ever owed it. A migrated choice has to reach the server.
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val name = "migrated-status.db"
        context.deleteDatabase(name)
        val helper = MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            LiseurDatabase::class.java,
        )
        helper.createDatabase(name, 75).use { old ->
            old.execSQL(
                "INSERT INTO reading_progress " +
                    "(book_url, locator_json, total_progression, updated_at, finished_override) " +
                    "VALUES ('$LOCAL', '{\"href\":\"/c1.xhtml\"}', 0.4, $NOW, 1)",
            )
        }
        helper.runMigrationsAndValidate(name, 80, true, *LiseurDatabase.MIGRATIONS).close()
        val migrated = Room.databaseBuilder(context, LiseurDatabase::class.java, name)
            .addMigrations(*LiseurDatabase.MIGRATIONS)
            .build()
        try {
            connect(database = migrated)
            migrated.bookDao().upsert(local())
            alias(database = migrated)
            val sent = mutableListOf<JSONObject>()
            server.dispatcher = opsAndChanges(ops = { sent += it })

            assertEquals(SyncOutcome.Success, sync(database = migrated).syncBook(LOCAL))

            val act = sent.single { it.optString("kind") == "status" }
            assertEquals("finished", act.getString("reading_status"))
            assertEquals(0.4, act.getDouble("progression"), 0.0001)
        } finally {
            migrated.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun `a remote choice does not make a clean place look like a move`() = runTest {
        // The partner is at 0.98 and said the book is unread. Where this
        // device is and what someone said about the book are two facts:
        // adopting the choice must not turn a clean 0.4 into a local move
        // that gets pushed back over the partner's place.
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        progress.recordLocal(LOCAL, LOCATOR, 0.4, null, ReadingStatus.READING.wireName, NOW)
        db.syncPeerStateDao().settle(
            LOCAL,
            peer(),
            progress.get(LOCAL)!!.localRevision,
            0.4,
            ReadingStatus.READING.wireName,
            NOW,
        )
        val sent = mutableListOf<JSONObject>()
        server.dispatcher = opsAndChanges(
            page = """{"ops":[${op(seq = 9, progression = 0.98, deviceId = "other")},
                ${statusOp(seq = 10, progression = 0.98, status = "unread", deviceId = "other")}],
                "has_more":false,"high_water":10}
            """.trimIndent(),
            ops = { sent += it },
        )

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val row = progress.get(LOCAL)!!
        assertEquals(0.98, row.totalProgression!!, 1e-9)
        assertEquals(FinishedOverride.UNREAD, row.override)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `a page turned while a choice is adopted leaves the book owed`() = runTest {
        // The status revision says nothing about where the reader is, so a
        // page turn committed between reading the row and adopting the
        // partner's choice used to be acknowledged unsent, and the pass
        // went on to weigh the newer row against a cleanliness it had read
        // before it. A row that moved abandons the pass instead.
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        progress.recordLocal(LOCAL, LOCATOR, 0.4, null, ReadingStatus.READING.wireName, NOW)
        db.syncPeerStateDao().settle(
            LOCAL,
            peer(),
            progress.get(LOCAL)!!.localRevision,
            0.4,
            ReadingStatus.READING.wireName,
            NOW,
        )
        var turned = false
        val adopting = FinishedState(
            db.bookDao(),
            progress,
            inTransaction = { work ->
                if (!turned) {
                    turned = true
                    progress.recordLocal(
                        LOCAL,
                        LOCATOR,
                        0.5,
                        null,
                        ReadingStatus.READING.wireName,
                        NOW + 1,
                    )
                }
                work()
            },
        )
        val sent = mutableListOf<JSONObject>()
        server.dispatcher = opsAndChanges(
            page = """{"ops":[${statusOp(seq = 9, progression = 0.4, status = "finished", deviceId = "other")}],
                "has_more":false,"high_water":9}
            """.trimIndent(),
            ops = { sent += it },
        )

        assertEquals(SyncOutcome.Success, sync(finishedState = adopting).syncBook(LOCAL))

        val row = progress.get(LOCAL)!!
        assertEquals(0.5, row.totalProgression!!, 0.0001)
        assertEquals(FinishedOverride.NONE, row.override)
        assertEquals(ReadingStatus.READING.wireName, row.status)
        // The page turn was never weighed against the partner, so it is
        // still owed rather than acknowledged by an adoption that never
        // saw it, and nothing was pushed on its behalf.
        val state = db.syncPeerStateDao().get(LOCAL, peer())!!
        assertEquals(1L, state.ackedRevision)
        assertTrue(state.isDirty(row.localRevision))
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `a choice about a book with no place is landed by the preview`() = runTest {
        // Marked read on another device before this one ever had a
        // position for it: the act is all there is, and the preview
        // returning on the missing place would drop the choice for good.
        connect()
        db.bookDao().upsert(local())
        alias()
        server.enqueue(json("""{"ops":[],"status":[${statusOp(seq = 9, progression = 0.4)}]}"""))

        sync().previewBook(LOCAL)

        assertTrue(db.syncPeerStateDao().get(LOCAL, peer())!!.hasPendingStatus)

        server.dispatcher = opsAndChanges()
        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))
        assertEquals(FinishedOverride.FINISHED, db.readingProgressDao().get(LOCAL)!!.override)
    }

    @Test
    fun `a choice naming no device is news when the account's heads are read`() = runTest {
        // The whole-account route answers with the newest act per work.
        // An act nobody signed is nobody's echo, exactly as it is when a
        // single book is seeded — taken for this device's own, a choice
        // made behind the cursor is never recovered.
        connect()
        val catalog = (1..2).map { "liseur-sync:book-$it" }
        catalog.forEachIndexed { index, url ->
            db.bookDao().upsert(
                local().copy(
                    url = url,
                    title = "Book ${index + 1}",
                    localUri = null,
                    lastOpenedAt = null,
                ),
            )
        }
        namedTogether("book-1" to "w-1", "book-2" to "w-2")
        server.enqueue(
            json(
                """{"ops":[${statusOp(seq = 4, progression = 0.4)}],"snapshot_seq":4}""",
            ),
        )
        server.enqueue(json("""{"ops":[],"has_more":false,"high_water":4}"""))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        assertEquals(
            FinishedOverride.FINISHED,
            db.readingProgressDao().get("liseur-sync:book-1")!!.override,
        )
    }

    @Test
    fun `a choice made before an account switch is not uploaded to the new one`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        progress.recordLocal(LOCAL, LOCATOR, 0.4, null, ReadingStatus.READING.wireName, NOW)
        progress.setFinishedOverride(
            LOCAL,
            FinishedOverride.FINISHED.ordinal,
            ReadingStatus.FINISHED.wireName,
            0.4,
            NOW + 1,
        )
        val retired = progress.get(LOCAL)!!.statusRevision
        assertTrue(retired > 0)
        // What a new login leaves behind: the old peer's agreements go,
        // and nothing is left looking unsaid to whoever connects next.
        db.syncPeerStateDao().forgetPeer(peer())
        progress.retireAccountState()
        val sent = mutableListOf<JSONObject>()
        server.dispatcher = opsAndChanges(ops = { sent += it })

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))
        assertEquals(0, sent.count { it.optString("kind") == "status" })
        // The revision names the op ids already sent, so retirement
        // leaves it alone rather than handing it back out again.
        assertEquals(retired, progress.get(LOCAL)!!.statusRevision)

        // What the reader decides under the new account is theirs to hear.
        progress.setFinishedOverride(
            LOCAL,
            FinishedOverride.UNREAD.ordinal,
            ReadingStatus.READY_TO_READ.wireName,
            0.0,
            NOW + 2,
        )
        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val act = sent.single { it.optString("kind") == "status" }
        assertEquals("unread", act.getString("reading_status"))
        val chosen = progress.get(LOCAL)!!
        assertTrue(chosen.statusRevision > retired)
        assertEquals(
            SyncOps.statusOpIdFor("device-a", "w-1", chosen.statusRevision),
            act.getString("op_id"),
        )
    }

    @Test
    fun `a choice a disconnect retired is not uploaded after reconnecting`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        progress.recordLocal(LOCAL, LOCATOR, 0.4, null, ReadingStatus.READING.wireName, NOW)
        progress.setFinishedOverride(
            LOCAL,
            FinishedOverride.UNREAD.ordinal,
            ReadingStatus.READY_TO_READ.wireName,
            0.0,
            NOW + 1,
        )
        val retired = progress.get(LOCAL)!!.statusRevision
        assertTrue(retired > 0)
        // A disconnect: the server row and the peer's agreements go, and
        // the choice stops being owed to anyone.
        db.syncPeerStateDao().forgetPeer(peer())
        progress.retireStatusDebt()
        db.remoteServerDao().delete()
        connect()
        val sent = mutableListOf<JSONObject>()
        server.dispatcher = opsAndChanges(ops = { sent += it })

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))
        assertEquals(0, sent.count { it.optString("kind") == "status" })
        assertEquals(retired, progress.get(LOCAL)!!.statusRevision)

        // A decision taken after reconnecting is owed, under a revision
        // the server cannot already hold an op for.
        progress.setFinishedOverride(
            LOCAL,
            FinishedOverride.FINISHED.ordinal,
            ReadingStatus.FINISHED.wireName,
            1.0,
            NOW + 2,
        )
        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val act = sent.single { it.optString("kind") == "status" }
        assertEquals("finished", act.getString("reading_status"))
        val chosen = progress.get(LOCAL)!!
        assertTrue(chosen.statusRevision > retired)
        assertEquals(
            SyncOps.statusOpIdFor("device-a", "w-1", chosen.statusRevision),
            act.getString("op_id"),
        )
    }

    @Test
    fun `a choice a deleted work refused is rebuilt as well as the place`() = runTest {
        // The batch carried a place and a choice for one book and was
        // refused for a work the server has since deleted. Rebuilding
        // only the place would leave the act naming the deleted work,
        // and its remembered bytes would replay that name for ever.
        connect()
        db.bookDao().upsert(local())
        alias(workId = "w-old")
        val progress = db.readingProgressDao()
        progress.recordLocal(LOCAL, LOCATOR, 0.4, null, ReadingStatus.READING.wireName, NOW)
        progress.setFinishedOverride(
            LOCAL,
            FinishedOverride.FINISHED.ordinal,
            ReadingStatus.FINISHED.wireName,
            0.4,
            NOW + 1,
        )
        val refused = SyncOps.opIdFor("device-a", "w-old", progress.get(LOCAL)!!.localRevision)
        var attempts = 0
        var retried = emptyList<JSONObject>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.target.contains("/resolve")) {
                    return json("""{"work_id":"w-new","confidence":"high","created":false}""")
                }
                if (!request.target.startsWith("/v1/ops")) return json("""{"ops":[]}""")
                val ops = JSONObject(request.body!!.utf8()).getJSONArray("ops")
                val sent = (0 until ops.length()).map(ops::getJSONObject)
                attempts++
                if (attempts == 1) {
                    return MockResponse(
                        code = 400,
                        body = """{"error":"unknown work","code":"unknown_work",
                            "work_id":"w-old","op_id":"$refused"}
                        """.trimIndent(),
                    )
                }
                retried = sent
                return applied(request)
            }
        }

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        assertEquals(listOf("", "status"), retried.map { it.optString("kind") })
        assertTrue(retried.all { it.getString("work_id") == "w-new" })
        val act = retried.single { it.optString("kind") == "status" }
        assertEquals("finished", act.getString("reading_status"))
        assertEquals(
            SyncOps.statusOpIdFor("device-a", "w-new", progress.get(LOCAL)!!.statusRevision),
            act.getString("op_id"),
        )
        val state = db.syncPeerStateDao().get(LOCAL, peer())!!
        assertEquals(progress.get(LOCAL)!!.statusRevision, state.ackedStatusRevision)
        assertEquals(progress.get(LOCAL)!!.localRevision, state.ackedRevision)
    }

    // -- Records this device cannot read -----------------------------------
    //
    // A server that writes a null progression — as one did, four times
    // in seventeen seconds — must not be able to move this reader, and
    // must not be able to derail the cursor either. The two are
    // separate: the record still has a sequence number even when it has
    // no meaning.

    @Test
    fun `an unreadable record moves the cursor without moving the reader`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        server.enqueue(
            json(
                """{"ops":[${op(seq = 9, progression = 0.75)},${spoiled(seq = 10)}],
                    "has_more":false,"high_water":10}
                """.trimIndent(),
            ),
        )

        sync().syncAll(null)

        // Past the spoiled record, so it is never fetched again...
        assertEquals(10L, db.remoteServerDao().get()?.syncCursorSeq)
        // ...and the good position behind it still landed.
        assertEquals(0.75, db.readingProgressDao().get(LOCAL)?.totalProgression!!, 0.0001)
    }

    @Test
    fun `a page of nothing but unreadable records does not leap to high water`() = runTest {
        // high_water is the account's newest sequence across every book,
        // not this page's last. Dropping the records and falling back to
        // it would step over every real position in between.
        connect()
        db.bookDao().upsert(local())
        alias()
        server.enqueue(
            json(
                """{"ops":[${spoiled(seq = 11)},${spoiled(seq = 12)}],
                    "has_more":false,"high_water":9999}
                """.trimIndent(),
            ),
        )

        sync().syncAll(null)

        assertEquals(12L, db.remoteServerDao().get()?.syncCursorSeq)
        assertNull(db.readingProgressDao().get(LOCAL))
    }

    @Test
    fun `an unreadable record does not replace the previous valid position`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        db.syncPeerStateDao().settle(LOCAL, peer(), 0, 0.3, "reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.5, null, "reading", NOW)
        server.enqueue(
            json("""{"ops":[${op(seq = 4, progression = 0.8)}],"has_more":true,"high_water":4}"""),
        )
        server.enqueue(
            json("""{"ops":[${spoiled(seq = 5)}],"has_more":false,"high_water":5}"""),
        )

        sync().syncAll(null)

        assertEquals(5L, db.remoteServerDao().get()?.syncCursorSeq)
        assertEquals(0, db.syncPeerStateDao().countPending(peer()))
        assertEquals(0.8, db.readingProgressDao().get(LOCAL)?.totalProgression!!, 0.0001)
    }

    @Test
    fun `a snapshot ignores what it cannot read and lands what it can`() = runTest {
        connect(cursor = 5)
        db.bookDao().upsert(local())
        alias()
        server.enqueue(MockResponse(code = 410, body = """{"error":"resync_required"}"""))
        server.enqueue(
            json(
                """{"ops":[${spoiled(seq = 41)},${op(seq = 40, progression = 0.6)}],
                    "snapshot_seq":42}
                """.trimIndent(),
            ),
        )

        sync().syncAll(null)

        assertEquals(42L, db.remoteServerDao().get()?.syncCursorSeq)
        assertEquals(0.6, db.readingProgressDao().get(LOCAL)?.totalProgression!!, 0.0001)
    }

    @Test
    fun `a good position is not hidden behind the spoiled ones on top of it`() = runTest {
        // Exactly the shape the account was found in: four unreadable
        // ops sitting on a perfectly good one. Answering "nothing known"
        // there would leave this book unseeded and tell the reader there
        // is nothing to catch up to.
        connect()
        db.bookDao().upsert(local())
        resolved()
        server.enqueue(
            json(
                """{"ops":[${spoiled(seq = 2148)},${spoiled(seq = 2147)},
                    ${op(seq = 2144, progression = 0.33)}]}
                """.trimIndent(),
            ),
        )
        server.enqueue(json("""{"ops":[]}"""))

        sync().syncAll(null)

        assertEquals(0.33, db.readingProgressDao().get(LOCAL)?.totalProgression!!, 0.0001)
    }

    @Test
    fun `a book whose every position is unreadable is left alone`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        server.enqueue(json("""{"ops":[${spoiled(seq = 2148)}]}"""))

        assertEquals(PreviewOutcome.NotSynced, sync().previewBook(LOCAL))
        assertNull(db.readingProgressDao().get(LOCAL))
    }

    @Test
    fun `a cursor the server has compacted past starts again from a snapshot`() = runTest {
        connect(cursor = 5)
        db.bookDao().upsert(local())
        alias()
        server.enqueue(MockResponse(code = 410, body = """{"error":"resync_required"}"""))
        server.enqueue(
            json("""{"ops":[${op(seq = 40, progression = 0.6)}],"snapshot_seq":42}"""),
        )

        sync().syncAll(null)

        assertEquals(42L, db.remoteServerDao().get()?.syncCursorSeq)
        assertEquals(0.6, db.readingProgressDao().get(LOCAL)?.totalProgression!!, 0.0001)
    }

    @Test
    fun `this device's own reading coming back around is not applied again`() = runTest {
        connect(deviceId = "d-mine")
        db.bookDao().upsert(local())
        alias(deviceId = "d-mine")
        server.enqueue(
            json(
                """{"ops":[${op(seq = 3, progression = 0.9, deviceId = "d-mine")}],
                    "high_water":3}
                """.trimIndent(),
            ),
        )

        sync().syncAll(null)

        assertNull(db.readingProgressDao().get(LOCAL))
        assertEquals(3L, db.remoteServerDao().get()?.syncCursorSeq)
    }

    @Test
    fun `a book named for the first time is asked where it stands`() = runTest {
        // Everything the server knows about it happened before this
        // device had a name for it, so it is all behind the cursor and
        // the delta pull would never mention it.
        connect()
        db.bookDao().upsert(local())
        resolved()
        server.enqueue(json("""{"ops":[${op(seq = 2, progression = 0.33)}]}"""))
        server.enqueue(json("""{"ops":[]}"""))

        sync().syncAll(null)

        assertTrue(requests().any { it.target.startsWith("/v1/works/w-1/positions") })
        assertEquals(0.33, db.readingProgressDao().get(LOCAL)?.totalProgression!!, 0.0001)
    }

    @Test
    fun `a book named for the first time is asked what was said about it too`() = runTest {
        // The choice is behind the cursor like the position is, and it
        // travels in its own array: `ops` never carries a status act
        // because a status act is not a move. Landing it is owed to the
        // next reconcile, which is what the second run is for.
        connect()
        db.bookDao().upsert(local())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val target = request.target
                return when {
                    target.startsWith("/v1/works/resolve") ->
                        json("""{"work_id":"w-1","confidence":"high","created":false}""")
                    target.startsWith("/v1/works/w-1/positions") -> json(
                        """{"ops":[${op(seq = 2, progression = 0.2)}],
                            "status":[${statusOp(seq = 3, progression = 0.2, status = "unread")}]}
                        """.trimIndent(),
                    )
                    target.startsWith("/v1/changes") -> json("""{"ops":[],"high_water":3}""")
                    target.startsWith("/v1/ops") -> applied(request)
                    else -> json("""{"ops":[]}""")
                }
            }
        }
        sync().syncAll(null)
        sync().syncAll(null)
        val row = db.readingProgressDao().get(LOCAL)!!
        assertEquals(FinishedOverride.UNREAD, row.override)
        assertEquals(0.2, row.totalProgression!!, 0.0001)
    }

    @Test
    fun `both sides moving automatically adopts the further remote position`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        // Agreed at a third of the way, then read on here.
        db.syncPeerStateDao().settle(LOCAL, peer(), 0, 0.3, "reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.5, null, "reading", NOW)
        server.enqueue(json("""{"ops":[${op(seq = 4, progression = 0.8)}],"high_water":4}"""))

        sync().syncAll(null)

        assertEquals(0.8, db.readingProgressDao().get(LOCAL)?.totalProgression!!, 0.0001)
        assertEquals(0, db.syncPeerStateDao().countPending(peer()))
        assertNull(sync().preservedConflict(LOCAL))
    }

    @Test
    fun `both sides moving automatically sends the further local position`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        db.syncPeerStateDao().settle(LOCAL, peer(), 0, 0.3, "Reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.8, null, "Reading", NOW)
        server.enqueue(json("""{"ops":[${op(seq = 4, progression = 0.5)}],"high_water":4}"""))
        accepted()

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        assertEquals(0.8, db.readingProgressDao().get(LOCAL)!!.totalProgression!!, 0.0)
        assertEquals(0, db.syncPeerStateDao().countPending(peer()))
        assertNull(sync().preservedConflict(LOCAL))
        val sent = JSONObject(requests().single { it.target.startsWith("/v1/ops") }.body!!.utf8())
            .getJSONArray("ops").getJSONObject(0)
        assertEquals(0.8, sent.getDouble("progression"), 0.0)
        assertEquals(1L, db.syncPeerStateDao().get(LOCAL, peer())!!.ackedRevision)
    }

    @Test
    fun `finished reading is sent once, as fractions rather than pages`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val session = closedSession(from = 0.1, to = 0.4)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(json("""{"accepted":1}"""))

        sync().syncAll(null)

        val sent = JSONObject(
            requests().last { it.target.startsWith("/v1/sessions") }.body!!.utf8(),
        ).getJSONArray("sessions").getJSONObject(0)
        assertEquals("w-1", sent.getString("work_id"))
        assertEquals(0.1, sent.getDouble("start_progression"), 0.0001)
        assertEquals(0.4, sent.getDouble("end_progression"), 0.0001)
        // Pages are a property of one rendering on one screen; this
        // device cannot work them out for anybody else.
        assertFalse(sent.has("pages"))
        assertNotNull(db.readingSessionDao().get(session)?.uploadedAt)

        // And the next run has nothing left to say.
        server.enqueue(json("""{"ops":[]}"""))
        sync().syncAll(null)
        assertEquals(1, requests().count { it.target.startsWith("/v1/sessions") })
    }

    @Test
    fun `an hour the server never confirmed is offered again, not lost`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val session = closedSession(from = 0.1, to = 0.4)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(MockResponse(code = 500, body = ""))

        sync().syncAll(null)
        assertNull(db.readingSessionDao().get(session)?.uploadedAt)

        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(json("""{"accepted":1}"""))
        sync().syncAll(null)

        val sessions = requests().filter { it.target.startsWith("/v1/sessions") }
        // Byte for byte, so the server recognises it rather than
        // counting the same hour twice.
        assertEquals(sessions[0].body!!.utf8(), sessions[1].body!!.utf8())
        assertNotNull(db.readingSessionDao().get(session)?.uploadedAt)
    }

    @Test
    fun `a batch the server will never accept stops being offered`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val session = closedSession(from = 0.1, to = 0.4)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(MockResponse(code = 409, body = """{"error":"session_id reused"}"""))

        sync().syncAll(null)

        // Retrying forever would park it at the head of the queue and
        // stop every later session behind it. But it was not sent, so it
        // is not marked as sent: it is set aside for this server.
        assertNull(db.readingSessionDao().get(session)?.uploadedAt)
        assertEquals(listOf(session), db.sessionRefusalDao().forPeer(peer()).map { it.sessionId })
        server.enqueue(json("""{"ops":[]}"""))
        sync().syncAll(null)
        assertEquals(1, requests().count { it.target.startsWith("/v1/sessions") })
    }

    @Test
    fun `reading of a book this server has no name for waits`() = runTest {
        connect()
        db.bookDao().upsert(local())
        val session = closedSession(from = 0.1, to = 0.4)
        // No alias, and resolving is refused, so nothing can be said
        // about which book this was.
        server.enqueue(MockResponse(code = 503, body = ""))
        server.enqueue(json("""{"ops":[]}"""))

        sync().syncAll(null)

        assertTrue(requests().none { it.target.startsWith("/v1/sessions") })
        assertNull(db.readingSessionDao().get(session)?.uploadedAt)
    }

    @Test
    fun `a doubtful match confirmed by hand is asked where it stands`() = runTest {
        // The book was matched on title and author alone, sat unusable
        // while the question was open, and has just been confirmed. The
        // other device's reading is behind the cursor by now; only a
        // direct question recovers it.
        connect()
        db.bookDao().upsert(local())
        alias(seeded = false, confidence = "low")
        server.enqueue(json("""{"ops":[${op(seq = 2, progression = 0.44)}]}"""))
        server.enqueue(json("""{"ops":[]}"""))

        sync().syncAll(null)

        assertTrue(requests().any { it.target.startsWith("/v1/works/w-1/positions") })
        assertEquals(0.44, db.readingProgressDao().get(LOCAL)?.totalProgression!!, 0.0001)

        // Asked once, not every run.
        server.enqueue(json("""{"ops":[]}"""))
        sync().syncAll(null)
        assertEquals(
            1,
            requests().count { it.target.startsWith("/v1/works/w-1/positions") },
        )
    }

    @Test
    fun `the answer a preview fetched is there for the choice that follows`() = runTest {
        // "Sync this book" previews first and resolves second, and the
        // resolve is only ever sent to a peer holding the disagreement
        // on disk. An answer that were merely returned would make the
        // choice that follows a silent no-op.
        connect()
        db.bookDao().upsert(local())
        alias()
        server.enqueue(json("""{"ops":[${op(seq = 7, progression = 0.8)}]}"""))

        val sync = sync()
        val preview = sync.previewBook(LOCAL)
        assertTrue(preview is PreviewOutcome.Ready)
        assertNotNull(sync.preservedConflict(LOCAL))

        // Taking the server's side uses the answer paired on disk.
        assertEquals(ResolveOutcome.Done, sync.takeRemotePosition(LOCAL, 0))
        assertEquals(0.8, db.readingProgressDao().get(LOCAL)?.totalProgression!!, 0.0001)
    }

    @Test
    fun `an offline run says so without waiting on a connection`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()

        assertEquals(
            SyncOutcome.Failure(SyncFailure.Offline),
            sync(online = false).syncAll(null),
        )
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `offline opening preserves an unread reset until this peer acknowledges it`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        FinishedState(db.bookDao(), progress).setFinished(LOCAL, false)
        val reset = progress.get(LOCAL)!!
        progress.upsert(reset.copy(ackedRevision = reset.localRevision))
        db.syncPeerStateDao().persistPending(LOCAL, peer(), 0.8, "Reading", NOW)
        val provider = sync(online = false)
        val coordinator = PositionSyncCoordinator(provider)

        assertEquals(SyncOutcome.Failure(SyncFailure.Offline), coordinator.request(SyncScope.Book(LOCAL)))
        assertTrue(provider.preservedConflict(LOCAL)!!.localUnreadResetPending)
        assertNull(coordinator.preservedConflict(LOCAL))
        assertEquals(0.0, progress.get(LOCAL)!!.totalProgression!!, 0.0)
        val pending = db.syncPeerStateDao().get(LOCAL, peer())!!
        assertEquals(0.8, pending.pendingProgression!!, 0.0)

        db.syncPeerStateDao().upsert(pending.copy(ackedRevision = reset.localRevision))
        assertFalse(provider.preservedConflict(LOCAL)!!.localUnreadResetPending)
        assertNotNull(coordinator.preservedConflict(LOCAL))
    }

    @Test
    fun `reading on offline keeps an undelivered unread reset protected`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val progress = db.readingProgressDao()
        db.syncPeerStateDao().persistPending(LOCAL, peer(), 0.8, "Reading", NOW)
        FinishedState(db.bookDao(), progress).setFinished(LOCAL, false)
        val reset = progress.get(LOCAL)!!
        progress.recordLocal(
            LOCAL, """{"href":"OEBPS/ch1.xhtml"}""", 0.1, null, null, null, null, "Reading", NOW + 1,
            resumesReading = true,
        )
        val provider = sync(online = false)
        val coordinator = PositionSyncCoordinator(provider)

        assertEquals(SyncOutcome.Failure(SyncFailure.Offline), coordinator.request(SyncScope.Book(LOCAL)))
        assertTrue(provider.preservedConflict(LOCAL)!!.localUnreadResetPending)
        assertNull(coordinator.preservedConflict(LOCAL))

        val pending = db.syncPeerStateDao().get(LOCAL, peer())!!
        db.syncPeerStateDao().upsert(pending.copy(ackedRevision = reset.localRevision))
        assertFalse(provider.preservedConflict(LOCAL)!!.localUnreadResetPending)
    }

    @Test
    fun `keeping the local position works offline, because nothing is sent`() = runTest {
        // Unlike the other two servers, this one settles a disagreement
        // by clearing it and letting the next run push. That is a local
        // write, and refusing it offline would leave the book asking the
        // same question on every open for the rest of the flight.
        connect()
        db.bookDao().upsert(local())
        alias()
        server.enqueue(json("""{"ops":[${op(seq = 7, progression = 0.8)}]}"""))
        sync().previewBook(LOCAL)
        assertNotNull(sync().preservedConflict(LOCAL))

        assertEquals(ResolveOutcome.Done, sync(online = false).keepLocalPosition(LOCAL))
        assertNull(sync().preservedConflict(LOCAL))
    }

    @Test
    fun `a preserved conflict automatically adopts the further exact position after restart`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "sha-a")
        db.syncPeerStateDao().settle(LOCAL, peer(), 0, 0.2, "reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.3, null, "reading", NOW)
        val exact = exactLocator("remembered word")
        db.syncPeerStateDao().persistPending(
            bookUrl = LOCAL,
            peerId = peer(),
            progression = 0.8,
            status = "Reading",
            remoteUpdatedAt = NOW,
            locatorJson = exact,
            editionSha = "sha-a",
            seq = 8,
        )
        server.enqueue(json("""{"ops":[]}"""))

        sync().syncAll(null)
        assertNull(sync().preservedConflict(LOCAL))
        assertEquals(exact, db.readingProgressDao().get(LOCAL)?.locatorJson)
        val settled = requireNotNull(db.syncPeerStateDao().get(LOCAL, peer()))
        assertNull(settled.pendingLocatorJson)
        assertNull(settled.pendingEditionSha)
    }

    @Test
    fun `different exact passages with the same displayed percent are pulled`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "sha-a")
        val local = exactLocator("local passage", progression = 0.071)
        val remote = exactLocator("remote passage", progression = 0.074)
        db.readingProgressDao().recordLocal(LOCAL, local, 0.071, null, "reading", NOW)
        db.syncPeerStateDao().settle(LOCAL, peer(), 1, 0.071, "reading", NOW)
        server.enqueue(
            json(
                """{"ops":[${
                    op(9, 0.074, locatorJson = remote, editionSha = "sha-a")
                }],"high_water":9}""",
            ),
        )

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val stored = requireNotNull(db.readingProgressDao().get(LOCAL))
        assertEquals(0.074, stored.totalProgression!!, 0.0)
        assertEquals(remote, stored.locatorJson)
        assertEquals(0, db.syncPeerStateDao().countPending(peer()))
    }

    @Test
    fun `a position the server derived from a CrossPoint XPath restores exactly`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "sha-a")
        db.readingProgressDao().recordLocal(LOCAL, exactLocator("local passage", 0.05), 0.05, null, "reading", NOW)
        db.syncPeerStateDao().settle(LOCAL, peer(), 1, 0.05, "reading", NOW)
        // The shape internal/api/derive.go answers for a kosync op.
        val derived = JSONObject()
            .put("href", "OEBPS/chapter1.xhtml")
            .put("type", "application/xhtml+xml")
            .put(
                "locations",
                JSONObject().put("progression", 0.4).put("totalProgression", 0.3)
                    .put("cssSelector", "#p40").put("liseurAnchor", 1),
            )
            .put("text", JSONObject().put("before", "said ").put("highlight", "the X3").put("after", " and"))
            .toString()
        val op = JSONObject(op(9, 0.3, deviceId = "kosync:x3", locatorJson = derived, editionSha = "sha-a"))
            .put("origin", "kosync")
            .put("origin_alias", "partial-md5:0123456789abcdef0123456789abcdef")
            .put("foreign_pos", "/body/DocFragment[2]/body/div[1]/p[40]/text().8")
            .put("derived", JSONObject().put("from", "kosync-xpath"))
        server.enqueue(json("""{"ops":[$op],"high_water":9}"""))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val stored = requireNotNull(db.readingProgressDao().get(LOCAL))
        assertEquals(0.3, stored.totalProgression!!, 0.0)
        assertEquals(derived, stored.locatorJson)
        assertEquals(0, db.syncPeerStateDao().countPending(peer()))
    }

    @Test
    fun `preview does not call different exact passages in step`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "sha-a")
        db.readingProgressDao().recordLocal(
            LOCAL,
            exactLocator("local passage", progression = 0.071),
            0.071,
            null,
            "reading",
            NOW,
        )
        server.enqueue(
            json(
                """{"ops":[${
                    op(
                        10,
                        0.074,
                        locatorJson = exactLocator("remote passage", progression = 0.074),
                        editionSha = "sha-a",
                    )
                }]}""",
            ),
        )

        val preview = (sync().previewBook(LOCAL) as PreviewOutcome.Ready).preview

        assertFalse(preview.agrees)
        assertEquals(ResumeConfidence.EXACT, preview.confidence)
    }

    @Test
    fun `a peer that names the chapter has it kept, not reduced to a percentage`() = runTest {
        // Issue #184. The web reader records the resource it is in and
        // how far through it the reader is, but not the app's exact
        // passage anchor. That locator used to be discarded outright,
        // leaving the whole-book percentage as the only thing to reopen
        // on — and the two clients do not compute that percentage the
        // same way, so the book reopened somewhere near the place
        // instead of at it. The chapter is kept now.
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "sha-local")
        db.syncPeerStateDao().persistPending(
            bookUrl = LOCAL,
            peerId = peer(),
            progression = 0.31,
            status = "reading",
            remoteUpdatedAt = NOW,
            locatorJson = resourceLocator(
                href = "/chapter-9.xhtml",
                progression = 0.74,
                totalProgression = 0.31,
            ),
            editionSha = "sha-local",
        )
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.2, null, "reading", NOW)

        assertEquals(ResolveOutcome.Done, sync().takeRemotePosition(LOCAL, 1))

        val stored = JSONObject(db.readingProgressDao().get(LOCAL)!!.locatorJson!!)
        assertEquals("/chapter-9.xhtml", stored.getString("href"))
        assertEquals(0.74, stored.getJSONObject("locations").getDouble("progression"), 0.0)
    }

    @Test
    fun `a translated paragraph survives a same edition pull without foreign words or pagination`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "sha-a")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.05, null, "reading", NOW)
        db.syncPeerStateDao().settle(LOCAL, peer(), 1, 0.05, "reading", NOW)
        val translated = JSONObject(resourceLocator()).apply {
            getJSONObject("locations").put("cssSelector", "#liseur-p9").put("position", 812)
            put("text", JSONObject().put("highlight", "Bonjour"))
        }
        val op = op(9, 0.31, locatorJson = translated.toString(), editionSha = "sha-a")
        server.enqueue(json("""{"ops":[$op],"high_water":9}"""))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val stored = requireNotNull(db.readingProgressDao().get(LOCAL)?.locatorJson)
        val place = requireNotNull(ResourceAnchor.fromSync(stored))
        assertEquals("liseur-p9", ResourceAnchor.paragraph(place))
        assertEquals(0.74, place.locations.progression!!, 0.0)
        assertFalse(stored.contains("cssSelector"))
        assertFalse(stored.contains("Bonjour"))
        assertFalse(JSONObject(stored).getJSONObject("locations").has("position"))
        assertFalse(ExactLocatorAnchor.isExactJson(stored))
    }

    @Test
    fun `a kept chapter is not dressed up as the exact passage`() = runTest {
        // The chapter is worth restoring and worth saying so about. It
        // is not the reader's word, so it must not raise the exact
        // confidence or offer an excerpt of a passage nobody captured.
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "sha-local")
        db.syncPeerStateDao().persistPending(
            bookUrl = LOCAL,
            peerId = peer(),
            progression = 0.31,
            status = "reading",
            remoteUpdatedAt = NOW,
            locatorJson = resourceLocator(),
            editionSha = "sha-local",
        )
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.2, null, "reading", NOW)

        val preview = sync().preservedConflict(LOCAL, null)!!

        assertEquals(ResumeConfidence.APPROXIMATE, preview.confidence)
        assertNull(preview.excerpt)
        // Nothing exact on either side, so the percentages decide, as
        // they always did.
        assertNull(preview.exactPositionAgreement)
        assertEquals("/chapter-9.xhtml", JSONObject(preview.remoteLocatorJson!!).getString("href"))
    }

    @Test
    fun `a chapter from another edition is still refused`() = runTest {
        // A resource path and an offset in someone else's bytes are not
        // a place in this book. Keeping the ladder inside the edition
        // check is what stops this being a regression of ADR-0028.
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "sha-local")
        db.syncPeerStateDao().persistPending(
            bookUrl = LOCAL,
            peerId = peer(),
            progression = 0.31,
            status = "reading",
            remoteUpdatedAt = NOW,
            locatorJson = JSONObject(resourceLocator()).apply {
                getJSONObject("locations").put("cssSelector", "#liseur-p9")
            }.toString(),
            editionSha = "sha-remote",
        )
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.2, null, "reading", NOW)

        assertEquals(ResolveOutcome.Done, sync().takeRemotePosition(LOCAL, 1))
        assertEquals("{}", db.readingProgressDao().get(LOCAL)?.locatorJson)
    }

    @Test
    fun `a foreign page number and a stale quote do not ride along`() = runTest {
        // The peer's `position` is its own pagination and its `text` is
        // a quote this device never verified. Stored as they arrive,
        // the first indexes into the wrong place and the second reads
        // as an exact anchor on the next run.
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "sha-local")
        db.syncPeerStateDao().persistPending(
            bookUrl = LOCAL,
            peerId = peer(),
            progression = 0.31,
            status = "reading",
            remoteUpdatedAt = NOW,
            locatorJson = """
                {"href":"/chapter-9.xhtml","type":"application/xhtml+xml",
                 "locations":{"progression":0.74,"totalProgression":0.31,
                 "position":812,"fragments":["epubcfi(/6/14!/4/2/2)"]},
                 "text":{"highlight":"a quote from another engine"}}
            """.trimIndent(),
            editionSha = "sha-local",
        )
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.2, null, "reading", NOW)

        assertEquals(ResolveOutcome.Done, sync().takeRemotePosition(LOCAL, 1))

        val stored = db.readingProgressDao().get(LOCAL)!!.locatorJson!!
        val locations = JSONObject(stored).getJSONObject("locations")
        assertFalse(stored, locations.has("position"))
        assertFalse(stored, locations.has("fragments"))
        assertFalse(stored, JSONObject(stored).has("text"))
        assertFalse(stored, ExactLocatorAnchor.isExactJson(stored))
        assertEquals(0.74, locations.getDouble("progression"), 0.0)
    }

    @Test
    fun `different edition and legacy locators fall back to progression`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "sha-local")
        db.syncPeerStateDao().persistPending(
            bookUrl = LOCAL,
            peerId = peer(),
            progression = 0.8,
            status = "reading",
            remoteUpdatedAt = NOW,
            locatorJson = exactLocator("other edition"),
            editionSha = "sha-remote",
        )
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.2, null, "reading", NOW)

        assertEquals(ResolveOutcome.Done, sync().takeRemotePosition(LOCAL, 1))
        assertEquals("{}", db.readingProgressDao().get(LOCAL)?.locatorJson)

        db.syncPeerStateDao().persistPending(
            bookUrl = LOCAL,
            peerId = peer(),
            progression = 0.9,
            status = "reading",
            remoteUpdatedAt = NOW,
            locatorJson = """{"href":"/forward-biased.xhtml","text":{"highlight":"next"}}""",
            editionSha = "sha-local",
        )
        assertEquals(ResolveOutcome.Done, sync().takeRemotePosition(LOCAL, 2))
        assertEquals("{}", db.readingProgressDao().get(LOCAL)?.locatorJson)
    }

    @Test
    fun `snapshot lands only the highest non-local sequence for each work`() = runTest {
        connect(cursor = 5)
        db.bookDao().upsert(local())
        alias()
        server.enqueue(MockResponse(code = 410, body = """{"error":"resync_required"}"""))
        server.enqueue(
            json(
                """{"ops":[${op(40, 0.6)},${op(30, 0.9)}],"snapshot_seq":42}""",
            ),
        )

        sync().syncAll(null)

        assertEquals(0.6, db.readingProgressDao().get(LOCAL)?.totalProgression!!, 0.0)
        assertEquals(42L, db.remoteServerDao().get()?.syncCursorSeq)
    }

    @Test
    fun `nothing is asked of the server when no account is connected`() = runTest {
        db.bookDao().upsert(local())

        assertEquals(SyncOutcome.NotApplicable, sync().syncAll(null))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a deleted work is named afresh and the position retried in the same run`() = runTest {
        // Orphan cleanup removed the work this device had cached; the
        // push is refused with the structured unknown_work answer.
        connect()
        db.bookDao().upsert(local())
        alias(workId = "w-old")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        server.enqueue(json("""{"ops":[]}"""))
        unknownWork("op_id", SyncOps.opIdFor("device-a", "w-old", 1), "w-old")
        resolved("w-new")
        server.enqueue(json("""{"ops":[]}""")) // the reseed question
        accepted("w-new")

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val pushes = requests().filter { it.target.startsWith("/v1/ops") }
        assertEquals(2, pushes.size)
        val first = JSONObject(pushes[0].body!!.utf8()).getJSONArray("ops").getJSONObject(0)
        val retried = JSONObject(pushes[1].body!!.utf8()).getJSONArray("ops").getJSONObject(0)
        assertEquals("w-old", first.getString("work_id"))
        // The retry names the fresh work and derives a fresh op id; the
        // reading itself is what it was.
        assertEquals("w-new", retried.getString("work_id"))
        assertEquals(SyncOps.opIdFor("device-a", "w-new", 1), retried.getString("op_id"))
        assertEquals(first.getDouble("progression"), retried.getDouble("progression"), 0.0)
        assertEquals(first.getString("client_ts"), retried.getString("client_ts"))
        // Settled only now, under the new name.
        assertEquals("w-new", db.workIdentityDao().alias(LOCAL, peer())?.workId)
        assertEquals(1L, db.syncPeerStateDao().get(LOCAL, peer())?.ackedRevision)
    }

    @Test
    fun `a session for a deleted work is rebuilt and sent under the new name`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(workId = "w-old")
        val session = closedSession(from = 0.1, to = 0.4)
        val wireId = SessionUploads.sessionIdFor("device-a", session)
        server.enqueue(json("""{"ops":[]}"""))
        unknownWork("session_id", wireId, "w-old")
        resolved("w-new")
        server.enqueue(json("""{"ops":[]}""")) // the reseed question
        server.enqueue(json("""{"accepted":1}"""))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val sent = requests().filter { it.target.startsWith("/v1/sessions") }
        assertEquals(2, sent.size)
        val first = JSONObject(sent[0].body!!.utf8()).getJSONArray("sessions").getJSONObject(0)
        val retried = JSONObject(sent[1].body!!.utf8()).getJSONArray("sessions").getJSONObject(0)
        assertEquals("w-old", first.getString("work_id"))
        assertEquals("w-new", retried.getString("work_id"))
        // The idempotency key derives from the local row, not the work.
        assertEquals(wireId, retried.getString("session_id"))
        assertNotNull(db.readingSessionDao().get(session)?.uploadedAt)
    }

    @Test
    fun `an unknown edition on ops re-resolves and retries under the refreshed identity`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(workId = "w-old", editionSha = "sha-wrong")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        server.enqueue(json("""{"ops":[]}"""))
        unknownEdition("op_id", SyncOps.opIdFor("device-a", "w-old", 1), "w-old")
        resolved("w-new")
        server.enqueue(json("""{"ops":[]}"""))
        accepted("w-new")

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val pushes = requests().filter { it.target.startsWith("/v1/ops") }
        assertEquals(2, pushes.size)
        val first = JSONObject(pushes[0].body!!.utf8()).getJSONArray("ops").getJSONObject(0)
        val retried = JSONObject(pushes[1].body!!.utf8()).getJSONArray("ops").getJSONObject(0)
        assertEquals("sha-wrong", first.getString("edition_sha"))
        assertEquals("w-new", retried.getString("work_id"))
        assertEquals(1L, db.syncPeerStateDao().get(LOCAL, peer())?.ackedRevision)
    }

    @Test
    fun `an unknown edition on sessions re-resolves and retries under the refreshed identity`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(workId = "w-old", editionSha = "sha-wrong")
        val session = closedSession(from = 0.1, to = 0.4)
        val wireId = SessionUploads.sessionIdFor("device-a", session)
        server.enqueue(json("""{"ops":[]}"""))
        unknownEdition("session_id", wireId, "w-old")
        resolved("w-new")
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(json("""{"accepted":1}"""))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val sent = requests().filter { it.target.startsWith("/v1/sessions") }
        assertEquals(2, sent.size)
        val first = JSONObject(sent[0].body!!.utf8()).getJSONArray("sessions").getJSONObject(0)
        val retried = JSONObject(sent[1].body!!.utf8()).getJSONArray("sessions").getJSONObject(0)
        assertEquals("sha-wrong", first.getString("edition_sha"))
        assertEquals("w-new", retried.getString("work_id"))
        assertNotNull(db.readingSessionDao().get(session)?.uploadedAt)
    }

    @Test
    fun `an attempted session replays its stored bytes after an alias changes`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(workId = "w-old")
        val id = closedSession(from = 0.1, to = 0.4)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(MockResponse(code = 500, body = """{"error":"reply lost"}"""))
        sync().syncAll(null)
        val stored = db.sessionTransmissionDao().get(peer(), id)!!
        assertNull(db.readingSessionDao().get(id)!!.uploadedAt)
        alias(workId = "w-new")
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(json("""{"accepted":1}"""))
        sync(measured = true).syncAll(null)
        val requests = requests().filter { it.target.startsWith("/v1/sessions") }
        assertEquals(2, requests.size)
        val first = requests[0].body!!.utf8()
        assertEquals(first, requests[1].body!!.utf8())
        assertEquals("{\"sessions\":[${stored.payload}]}", first)
        assertEquals(stored, db.sessionTransmissionDao().get(peer(), id))
    }

    @Test
    fun `negotiated measured session payload is persisted before its request`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val id = closedSession(from = 0.1, to = 0.4)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(json("""{"accepted":1}"""))
        assertEquals(SyncOutcome.Success, sync(measured = true).syncAll(null))
        val request = requests().single { it.target.startsWith("/v1/sessions") }
        val stored = db.sessionTransmissionDao().get(peer(), id)!!
        assertEquals(60_000, JSONObject(stored.payload).getLong("active_ms"))
        assertEquals("{\"sessions\":[${stored.payload}]}", request.body!!.utf8())
    }

    @Test
    fun `new negotiation preserves absent and explicit-null legacy payloads in a mixed batch`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val legacy = closedSession(from = 0.1, to = 0.2)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(MockResponse(code = 500, body = """{"error":"reply lost"}"""))
        sync().syncAll(null)
        val legacyPayload = db.sessionTransmissionDao().get(peer(), legacy)!!.payload

        val explicitNull = closedSession(from = 0.2, to = 0.3)
        val name = db.workIdentityDao().alias(LOCAL, peer())!!
        val nullPayload = SessionUploads.toJson(
            db.readingSessionDao().get(explicitNull)!!, "device-a", name.workId, name.editionSha,
        )!!.put("active_ms", JSONObject.NULL).toString()
        db.sessionTransmissionDao().insert(
            com.chmouel.liseur.data.db.SessionTransmission(peer(), explicitNull, "legacy-device", nullPayload),
        )
        val fresh = closedSession(from = 0.3, to = 0.4)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(json("""{"accepted":3}"""))
        assertEquals(SyncOutcome.Success, sync(measured = true).syncAll(null))

        val body = requests().last { it.target.startsWith("/v1/sessions") }.body!!.utf8()
        assertTrue(body.contains(legacyPayload))
        assertTrue(body.contains(nullPayload))
        assertEquals(legacyPayload, db.sessionTransmissionDao().get(peer(), legacy)!!.payload)
        assertEquals(nullPayload, db.sessionTransmissionDao().get(peer(), explicitNull)!!.payload)
        val sent = JSONObject(body).getJSONArray("sessions")
        val byId = (0 until sent.length()).map(sent::getJSONObject).associateBy { it.getString("session_id") }
        assertFalse(byId.getValue(SessionUploads.sessionIdFor("device-a", legacy)).has("active_ms"))
        assertTrue(byId.getValue(SessionUploads.sessionIdFor("device-a", explicitNull)).isNull("active_ms"))
        assertEquals(60_000, byId.getValue(SessionUploads.sessionIdFor("device-a", fresh)).getLong("active_ms"))
    }

    @Test
    fun `active_out_of_range permanently isolates only the named sitting`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val bad = db.readingSessionDao().insert(
            com.chmouel.liseur.data.db.ReadingSession(
                bookUrl = LOCAL, startedAt = NOW, endedAt = NOW + 60_000,
                lastCheckpointAt = NOW + 60_000, durationMs = 9_007_199_254_740_992L,
                startProgression = 0.1, endProgression = 0.2, idleMs = 0,
            ),
        )
        val good = closedSession(from = 0.2, to = 0.3)
        val wire = SessionUploads.sessionIdFor("device-a", bad)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(MockResponse(
            code = 400,
            body = """{"code":"active_out_of_range","session_id":"$wire","error":"active_ms out of range"}""",
        ))
        server.enqueue(json("""{"accepted":1}"""))
        assertTrue(sync(measured = true).syncAll(null) !is SyncOutcome.Success)
        assertNull(db.readingSessionDao().get(bad)!!.uploadedAt)
        assertNotNull(db.readingSessionDao().get(good)!!.uploadedAt)
        assertEquals("active_out_of_range", db.sessionRefusalDao().forPeer(peer()).single().code)
        val retry = requests().last { it.target.startsWith("/v1/sessions") }.body!!.utf8()
        assertEquals(1, JSONObject(retry).getJSONArray("sessions").length())
    }

    @Test
    fun `a new device is recorded only after a complete ACK of the retained payload`() = runTest {
        val attempted = attemptedOnDeviceA()
        reconnectOnDeviceB()
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(MockResponse(code = 500, body = """{"error":"reply lost"}"""))
        sync(measured = true).syncAll(null)
        assertEquals(attempted, db.sessionTransmissionDao().get(attempted.peerId, attempted.sessionId))
        assertNull(db.readingSessionDao().get(attempted.sessionId)!!.uploadedAt)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.target.startsWith("/v1/sessions")) return json("""{"ops":[]}""")
                runBlocking {
                    assertEquals(attempted, db.sessionTransmissionDao().get(attempted.peerId, attempted.sessionId))
                }
                return json("""{"accepted":1}""")
            }
        }
        assertEquals(SyncOutcome.Success, sync(measured = true).syncAll(null))
        assertEquals(
            attempted.copy(deviceId = "server-b"),
            db.sessionTransmissionDao().get(attempted.peerId, attempted.sessionId),
        )
        assertNotNull(db.readingSessionDao().get(attempted.sessionId)!!.uploadedAt)
        requests().filter { it.target.startsWith("/v1/sessions") }.forEach {
            assertEquals("{\"sessions\":[${attempted.payload}]}", it.body!!.utf8())
        }
    }

    @Test
    fun `a prior device acceptance conflict retains the original transmission evidence`() = runTest {
        val attempted = attemptedOnDeviceA()
        reconnectOnDeviceB()
        val wire = JSONObject(attempted.payload).getString("session_id")
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(MockResponse(
            code = 409, body = """{"code":"id_reused","session_id":"$wire","error":"different device"}""",
        ))
        assertTrue(sync(measured = true).syncAll(null) !is SyncOutcome.Success)
        assertEquals(attempted, db.sessionTransmissionDao().get(attempted.peerId, attempted.sessionId))
        assertNull(db.readingSessionDao().get(attempted.sessionId)!!.uploadedAt)
        assertEquals("id_reused", db.sessionRefusalDao().forPeer(attempted.peerId).single().code)
    }

    @Test
    fun `an incomplete ACK cannot confirm a new device or mark a sitting uploaded`() = runTest {
        val attempted = attemptedOnDeviceA()
        reconnectOnDeviceB()
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(json("""{"accepted":0}"""))
        assertTrue(sync(measured = true).syncAll(null) !is SyncOutcome.Success)
        assertEquals(attempted, db.sessionTransmissionDao().get(attempted.peerId, attempted.sessionId))
        assertNull(db.readingSessionDao().get(attempted.sessionId)!!.uploadedAt)
    }

    @Test
    fun `ACK cannot overwrite transmission evidence changed while the request was in flight`() = runTest {
        val attempted = attemptedOnDeviceA()
        reconnectOnDeviceB()
        val replacement = JSONObject(attempted.payload).put("idle_ms", 1L).toString()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.target.startsWith("/v1/sessions")) return json("""{"ops":[]}""")
                runBlocking {
                    db.sessionTransmissionDao().replaceRejected(
                        attempted.peerId, attempted.sessionId, attempted.payload, replacement,
                    )
                }
                return json("""{"accepted":1}""")
            }
        }
        assertTrue(sync().syncAll(null) !is SyncOutcome.Success)
        assertEquals(
            attempted.copy(payload = replacement),
            db.sessionTransmissionDao().get(attempted.peerId, attempted.sessionId),
        )
        assertNull(db.readingSessionDao().get(attempted.sessionId)!!.uploadedAt)
    }

    @Test
    fun `late ACK cannot confirm a device after the connected device changes again`() = runTest {
        val attempted = attemptedOnDeviceA()
        reconnectOnDeviceB()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.target.startsWith("/v1/sessions")) return json("""{"ops":[]}""")
                runBlocking {
                    val account = db.remoteServerDao().get()!!
                    db.remoteServerDao().upsert(account.copy(accountId = "server-c"))
                }
                return json("""{"accepted":1}""")
            }
        }
        sync().syncAll(null)
        assertEquals(attempted, db.sessionTransmissionDao().get(attempted.peerId, attempted.sessionId))
        assertNull(db.readingSessionDao().get(attempted.sessionId)!!.uploadedAt)
    }

    @Test
    fun `an ACK without a known device marks only this peer evidence unknown`() = runTest {
        val attempted = attemptedOnDeviceA()
        val other = attempted.copy(peerId = "other-peer", deviceId = "other-device")
        db.sessionTransmissionDao().insert(other)
        reconnectOnDeviceB()
        db.remoteServerDao().upsert(db.remoteServerDao().get()!!.copy(accountId = null))
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(json("""{"accepted":1}"""))
        assertEquals(SyncOutcome.Success, sync().syncAll(null))
        assertEquals("", db.sessionTransmissionDao().get(attempted.peerId, attempted.sessionId)!!.deviceId)
        assertEquals(other, db.sessionTransmissionDao().get(other.peerId, other.sessionId))
        assertFalse(db.readingSessionDao().get(attempted.sessionId)!!.legacyEvidenceUnknown)
    }

    @Test
    fun `a session stays unuploaded while its refusal is being worked through`() = runTest {
        // The rejection answers the batch as a whole: nothing in it was
        // stored, so nothing in it may be marked done.
        connect()
        db.bookDao().upsert(local())
        alias(workId = "w-old")
        val session = closedSession(from = 0.1, to = 0.4)
        server.enqueue(json("""{"ops":[]}"""))
        unknownWork("session_id", SessionUploads.sessionIdFor("device-a", session), "w-old")
        // Re-resolution cannot reach the server; the session is a fact
        // about the past and waits, no less true next run.
        server.enqueue(MockResponse(code = 503, body = ""))

        val outcome = sync().syncAll(null)

        assertNull(db.readingSessionDao().get(session)?.uploadedAt)
        assertTrue(outcome is SyncOutcome.Failure && outcome.reason.worthRetrying)
    }

    @Test
    fun `a refused sitting is set aside by name and the rest still go`() = runTest {
        // The regression: a 409 for one session used to mark the whole
        // batch as sent, and the other sittings were never heard of again.
        connect()
        db.bookDao().upsert(local())
        alias()
        val good = closedSession(from = 0.1, to = 0.4)
        val bad = closedSession(from = 0.4, to = 0.5)
        val other = closedSession(from = 0.5, to = 0.6)
        val badWire = SessionUploads.sessionIdFor("device-a", bad)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(
            MockResponse(
                code = 409,
                body = """{"error":"session $badWire: session_id reused with a different payload",
                    "code":"id_reused","session_id":"$badWire","item_index":1}
                """.trimIndent(),
            ),
        )
        server.enqueue(json("""{"accepted":2}"""))

        val outcome = sync().syncAll(null)

        val sent = requests().filter { it.target.startsWith("/v1/sessions") }
        assertEquals(2, sent.size)
        val retried = JSONObject(sent[1].body!!.utf8()).getJSONArray("sessions")
        assertEquals(2, retried.length())
        assertNotNull(db.readingSessionDao().get(good)?.uploadedAt)
        assertNotNull(db.readingSessionDao().get(other)?.uploadedAt)
        // Not sent, not pretended to be: set aside for this server only.
        assertNull(db.readingSessionDao().get(bad)?.uploadedAt)
        val refusals = db.sessionRefusalDao().forPeer(peer())
        assertEquals(listOf(bad), refusals.map { it.sessionId })
        assertEquals("id_reused", refusals.single().code)
        // Reported, not swallowed.
        assertTrue(outcome !is SyncOutcome.Success)

        // The next run does not offer it again.
        server.enqueue(json("""{"ops":[]}"""))
        sync().syncAll(null)
        assertEquals(2, requests().count { it.target.startsWith("/v1/sessions") })
    }

    @Test
    fun `a sitting refused for a reason this app does not know stays pending`() = runTest {
        // Naming the item is not proof it is at fault. A code this app
        // has never seen may well be temporary, so the sitting is left
        // where it is rather than set aside for good.
        connect()
        db.bookDao().upsert(local())
        alias()
        val good = closedSession(from = 0.1, to = 0.4)
        val named = closedSession(from = 0.4, to = 0.5)
        val namedWire = SessionUploads.sessionIdFor("device-a", named)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(
            MockResponse(
                code = 400,
                body = """{"error":"session $namedWire: the shelf is full for now",
                    "code":"quota_exhausted","session_id":"$namedWire","item_index":1}
                """.trimIndent(),
            ),
        )

        val outcome = sync().syncAll(null)

        // Nothing sent, nothing set aside, and said so.
        assertEquals(1, requests().count { it.target.startsWith("/v1/sessions") })
        assertTrue(db.sessionRefusalDao().forPeer(peer()).isEmpty())
        assertNull(db.readingSessionDao().get(good)?.uploadedAt)
        assertNull(db.readingSessionDao().get(named)?.uploadedAt)
        assertTrue(outcome !is SyncOutcome.Success)
    }

    @Test
    fun `a refusal that names no item is bisected down to the one it means`() = runTest {
        // An older server refuses in prose. Bisecting finds the sitting
        // without ever marking a good one as sent.
        connect()
        db.bookDao().upsert(local())
        alias()
        val a = closedSession(from = 0.1, to = 0.2)
        val b = closedSession(from = 0.2, to = 0.3)
        val c = closedSession(from = 0.3, to = 0.4)
        server.enqueue(json("""{"ops":[]}"""))
        val prose = MockResponse(code = 400, body = """{"error":"session b: idle_ms out of range"}""")
        server.enqueue(prose) // [a, b, c]
        server.enqueue(json("""{"accepted":1}""")) // [a]
        server.enqueue(prose) // [b, c]
        server.enqueue(prose) // [b]
        server.enqueue(json("""{"accepted":1}""")) // [c]

        sync().syncAll(null)

        assertNotNull(db.readingSessionDao().get(a)?.uploadedAt)
        assertNull(db.readingSessionDao().get(b)?.uploadedAt)
        assertNotNull(db.readingSessionDao().get(c)?.uploadedAt)
        assertEquals(listOf(b), db.sessionRefusalDao().forPeer(peer()).map { it.sessionId })
    }

    @Test
    fun `a body too big is halved rather than refused`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val a = closedSession(from = 0.1, to = 0.2)
        val b = closedSession(from = 0.2, to = 0.3)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(MockResponse(code = 413, body = """{"error":"request body too large"}"""))
        server.enqueue(json("""{"accepted":1}"""))
        server.enqueue(json("""{"accepted":1}"""))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        assertNotNull(db.readingSessionDao().get(a)?.uploadedAt)
        assertNotNull(db.readingSessionDao().get(b)?.uploadedAt)
        assertTrue(db.sessionRefusalDao().forPeer(peer()).isEmpty())
    }

    @Test
    fun `a code this app does not know leaves the sitting pending`() = runTest {
        // Not proof the sitting is at fault; reported, kept, tried again.
        connect()
        db.bookDao().upsert(local())
        alias()
        val a = closedSession(from = 0.1, to = 0.2)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(
            MockResponse(code = 400, body = """{"error":"something new","code":"a_rule_from_the_future"}"""),
        )

        val outcome = sync().syncAll(null)

        assertNull(db.readingSessionDao().get(a)?.uploadedAt)
        assertTrue(db.sessionRefusalDao().forPeer(peer()).isEmpty())
        assertTrue(outcome !is SyncOutcome.Success)
    }

    @Test
    fun `unnamed books do not stand in front of sittings that can be sent`() = runTest {
        // The head-of-line block: a thousand old sittings of a book the
        // server has no name for used to fill the window and hide newer
        // ones behind them.
        connect()
        db.bookDao().upsert(local())
        db.bookDao().upsert(local().copy(url = LOCAL2, title = "Unnamed"))
        alias()
        repeat(SessionUploads.MAX_BATCH) { closedSession(from = 0.1, to = 0.2, bookUrl = LOCAL2) }
        val sendable = closedSession(from = 0.3, to = 0.4)
        // The server can only guess at the other book, so it has no
        // usable name here and its sittings wait.
        server.enqueue(json("""{"work_id":"w-2","confidence":"low","created":false}"""))
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(json("""{"accepted":1}"""))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        assertNotNull(db.readingSessionDao().get(sendable)?.uploadedAt)
        val sent = requests().filter { it.target.startsWith("/v1/sessions") }
        assertEquals(1, JSONObject(sent.single().body!!.utf8()).getJSONArray("sessions").length())
    }

    @Test
    fun `two stale books in one batch recover one at a time`() = runTest {
        connect()
        db.bookDao().upsert(local())
        db.bookDao().upsert(local().copy(url = LOCAL2, title = "Another Book"))
        alias(workId = "w-old-1")
        alias(workId = "w-old-2", bookUrl = LOCAL2)
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL2, LOCATOR, 0.7, null, "reading", NOW)

        server.enqueue(json("""{"ops":[]}"""))
        unknownWork("op_id", SyncOps.opIdFor("device-a", "w-old-1", 1), "w-old-1")
        resolved("w-new-1")
        server.enqueue(json("""{"ops":[]}"""))
        // The retry still names the second book's stale work, and the
        // server refuses that one next.
        unknownWork("op_id", SyncOps.opIdFor("device-a", "w-old-2", 1), "w-old-2")
        resolved("w-new-2")
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(
            json(
                """{"results":[
                    {"op_id":"${SyncOps.opIdFor("device-a", "w-new-1", 1)}","status":"applied"},
                    {"op_id":"${SyncOps.opIdFor("device-a", "w-new-2", 1)}","status":"applied"}]}
                """.trimIndent(),
            ),
        )

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val pushes = requests().filter { it.target.startsWith("/v1/ops") }
        assertEquals(3, pushes.size)
        val finalOps = JSONObject(pushes[2].body!!.utf8()).getJSONArray("ops")
        val workIds = (0 until finalOps.length()).map { finalOps.getJSONObject(it).getString("work_id") }
        assertEquals(setOf("w-new-1", "w-new-2"), workIds.toSet())
        assertEquals(1L, db.syncPeerStateDao().get(LOCAL, peer())?.ackedRevision)
        assertEquals(1L, db.syncPeerStateDao().get(LOCAL2, peer())?.ackedRevision)
    }

    @Test
    fun `a book that comes back unnameable sends nothing and stays dirty`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(workId = "w-old")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        server.enqueue(json("""{"ops":[]}"""))
        unknownWork("op_id", SyncOps.opIdFor("device-a", "w-old", 1), "w-old")
        // Only a title-and-author guess this time: the reader has to
        // answer before anything is exchanged under it.
        server.enqueue(
            json("""{"work_id":"w-new","confidence":"low","created":false}"""),
        )

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        assertEquals(1, requests().count { it.target.startsWith("/v1/ops") })
        assertNull(db.syncPeerStateDao().get(LOCAL, peer())?.takeIf { it.ackedRevision > 0 })
        assertEquals(0.4, db.readingProgressDao().get(LOCAL)?.totalProgression!!, 0.0001)
    }

    @Test
    fun `a second deletion in the same run stops asking and stays dirty`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(workId = "w-old")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        server.enqueue(json("""{"ops":[]}"""))
        unknownWork("op_id", SyncOps.opIdFor("device-a", "w-old", 1), "w-old")
        resolved("w-new")
        server.enqueue(json("""{"ops":[]}"""))
        // The fresh name was deleted again before the retry landed.
        unknownWork("op_id", SyncOps.opIdFor("device-a", "w-new", 1), "w-new")

        val outcome = sync().syncAll(null)

        assertEquals(
            SyncOutcome.Failure(com.chmouel.liseur.data.remote.SyncFailure.StaleIdentity),
            outcome,
        )
        // The second stale name is forgotten too, and the position is
        // still owed: WorkManager's backoff asks again later.
        assertNull(db.workIdentityDao().alias(LOCAL, peer()))
        assertNull(db.syncPeerStateDao().get(LOCAL, peer())?.takeIf { it.ackedRevision > 0 })
        assertEquals(0.4, db.readingProgressDao().get(LOCAL)?.totalProgression!!, 0.0001)
    }

    @Test
    fun `an ordinary bad request invalidates no name`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(workId = "w-old")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(MockResponse(code = 400, body = """{"error":"locator too large"}"""))

        val outcome = sync().syncAll(null)

        // No recovery is even attempted against a refusal that is not
        // the structured unknown_work answer.
        assertTrue(outcome is SyncOutcome.Failure)
        assertEquals("w-old", db.workIdentityDao().alias(LOCAL, peer())?.workId)
        assertEquals(0, requests().count { it.target.startsWith("/v1/works/resolve") })
    }

    @Test
    fun `a locator the server will not take is dropped and the position sent alone`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        val opId = SyncOps.opIdFor("device-a", "w-1", 1)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(
            MockResponse(
                code = 400,
                body = """{"error":"op $opId: locator too large","code":"locator_too_large",
                    "op_id":"$opId","item_index":0,"limit":4096}
                """.trimIndent(),
            ),
        )
        accepted()

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val pushes = requests().filter { it.target.startsWith("/v1/ops") }
        assertEquals(2, pushes.size)
        val first = JSONObject(pushes[0].body!!.utf8()).getJSONArray("ops").getJSONObject(0)
        val retried = JSONObject(pushes[1].body!!.utf8()).getJSONArray("ops").getJSONObject(0)
        assertTrue(first.has("locator"))
        assertFalse(retried.has("locator"))
        // Same id: the refused batch was never stored, so it is free.
        assertEquals(opId, retried.getString("op_id"))
        assertEquals(1L, db.syncPeerStateDao().get(LOCAL, peer())?.ackedRevision)
    }

    @Test
    fun `a positions batch the server will not take whole is cut up`() = runTest {
        // The server's item limit is configurable and may sit below the
        // 500 this app sends. Before, the identical batch went again
        // every run and neither position ever landed.
        connect()
        db.bookDao().upsert(local())
        db.bookDao().upsert(local().copy(url = LOCAL2, lastOpenedAt = NOW - 1))
        alias()
        alias(workId = "w-2", bookUrl = LOCAL2)
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL2, LOCATOR, 0.5, null, "reading", NOW)
        var pushes = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.target.startsWith("/v1/ops")) return json("""{"ops":[]}""")
                if (++pushes == 1) {
                    return MockResponse(
                        code = 400,
                        body = """{"error":"batch too large","code":"batch_too_large","limit":1}""",
                    )
                }
                return applied(request)
            }
        }

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val sent = requests().filter { it.target.startsWith("/v1/ops") }
        assertEquals(3, sent.size)
        assertEquals(2, JSONObject(sent[0].body!!.utf8()).getJSONArray("ops").length())
        assertEquals(1, JSONObject(sent[1].body!!.utf8()).getJSONArray("ops").length())
        assertEquals(1, JSONObject(sent[2].body!!.utf8()).getJSONArray("ops").length())
        assertEquals(1L, db.syncPeerStateDao().get(LOCAL, peer())?.ackedRevision)
        assertEquals(1L, db.syncPeerStateDao().get(LOCAL2, peer())?.ackedRevision)
    }

    @Test
    fun `two copies of one book take their own answers, not each other's`() = runTest {
        // Both copies are the same work at the same revision, so they
        // derive the same op id. The server answers by position: the
        // first is stored and the second, carrying a different place,
        // is a conflict. Reading the answers by id gave both of them
        // whichever came last.
        connect()
        db.bookDao().upsert(local())
        db.bookDao().upsert(local().copy(url = LOCAL2, lastOpenedAt = NOW - 1))
        alias()
        alias(bookUrl = LOCAL2)
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL2, LOCATOR, 0.5, null, "reading", NOW)
        val opId = SyncOps.opIdFor("device-a", "w-1", 1)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(
            json(
                """{"results":[
                    {"op_id":"$opId","status":"applied"},
                    {"op_id":"$opId","status":"conflict"}]}
                """.trimIndent(),
            ),
        )

        val outcome = sync().syncAll(null)

        val ops = JSONObject(
            requests().first { it.target.startsWith("/v1/ops") }.body!!.utf8(),
        ).getJSONArray("ops")
        assertEquals(2, ops.length())
        // The premise: one work, one revision, so one op id for both.
        assertEquals(opId, ops.getJSONObject(0).getString("op_id"))
        assertEquals(opId, ops.getJSONObject(1).getString("op_id"))
        // The copy the server took is settled and keeps its revision;
        // the refused one is renamed so it can go again, and neither
        // took the other's answer.
        val settled = listOf(LOCAL, LOCAL2).filter {
            db.syncPeerStateDao().get(it, peer())?.ackedRevision == 1L
        }
        assertEquals(1, settled.size)
        val refused = listOf(LOCAL, LOCAL2).single { it !in settled }
        assertEquals(2L, db.readingProgressDao().currentRevision(refused))
        assertEquals(1L, db.readingProgressDao().currentRevision(settled.single()))
        assertTrue(outcome !is SyncOutcome.Success)
    }

    @Test
    fun `an answer that names no position settles none`() = runTest {
        // Every result the server sends names its op. One that does not
        // cannot be placed, so the position stays pending and goes
        // again rather than being written off as accepted.
        connect()
        db.bookDao().upsert(local())
        alias()
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(json("""{"results":[{"status":"applied"}]}"""))

        sync().syncAll(null)

        assertEquals(null, db.syncPeerStateDao().get(LOCAL, peer())?.ackedRevision)
    }

    @Test
    fun `a lone position too big for the server goes without its locator`() = runTest {
        // A body past the byte bound is a 413 with no code to it. The
        // locator is the only part of an op with any size, so it is
        // what goes.
        connect()
        db.bookDao().upsert(local())
        alias()
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        val opId = SyncOps.opIdFor("device-a", "w-1", 1)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(MockResponse(code = 413, body = """{"error":"request body too large"}"""))
        accepted()

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val pushes = requests().filter { it.target.startsWith("/v1/ops") }
        assertEquals(2, pushes.size)
        val retried = JSONObject(pushes[1].body!!.utf8()).getJSONArray("ops").getJSONObject(0)
        assertFalse(retried.has("locator"))
        assertEquals(opId, retried.getString("op_id"))
        assertEquals(1L, db.syncPeerStateDao().get(LOCAL, peer())?.ackedRevision)
    }

    @Test
    fun `a position refused even bare is reported rather than asked for ever`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        server.enqueue(json("""{"ops":[]}"""))
        val tooBig = MockResponse(code = 413, body = """{"error":"request body too large"}""")
        server.enqueue(tooBig) // with its locator
        server.enqueue(tooBig) // and without

        assertTrue(sync().syncAll(null) !is SyncOutcome.Success)

        // It stops there rather than going round again: nothing else in
        // an op can be made smaller.
        assertEquals(2, requests().count { it.target.startsWith("/v1/ops") })
        assertNull(db.syncPeerStateDao().get(LOCAL, peer())?.takeIf { it.ackedRevision > 0 })
    }

    @Test
    fun `a conflict renames the position so the next run can get through`() = runTest {
        // The server holds this id from a credential since replaced. The
        // same id will be refused for ever; a fresh revision derives a
        // fresh one for the same reading.
        connect()
        db.bookDao().upsert(local())
        alias()
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        val opId = SyncOps.opIdFor("device-a", "w-1", 1)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(
            json("""{"results":[{"op_id":"$opId","status":"conflict","reason":"op_id reused with a different payload"}]}"""),
        )

        val outcome = sync().syncAll(null)

        // Reported, not swallowed; still dirty, under a new revision.
        assertTrue(outcome !is SyncOutcome.Success)
        assertEquals(2L, db.readingProgressDao().currentRevision(LOCAL))
        assertNull(db.syncPeerStateDao().get(LOCAL, peer())?.takeIf { it.ackedRevision > 0 })

        server.enqueue(json("""{"ops":[]}"""))
        accepted(revision = 2)
        assertEquals(SyncOutcome.Success, sync().syncAll(null))
        val retried = requests().filter { it.target.startsWith("/v1/ops") }[1]
        val op = JSONObject(retried.body!!.utf8()).getJSONArray("ops").getJSONObject(0)
        assertEquals(SyncOps.opIdFor("device-a", "w-1", 2), op.getString("op_id"))
        assertEquals(0.4, op.getDouble("progression"), 0.0)
        assertEquals(2L, db.syncPeerStateDao().get(LOCAL, peer())?.ackedRevision)
    }

    @Test
    fun `a conflict does not touch a revision a page turn already moved`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        val opId = SyncOps.opIdFor("device-a", "w-1", 1)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(json("""{"results":[{"op_id":"$opId","status":"conflict"}]}"""))
        // The page turns while the request is in the air.
        val original = server.dispatcher
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.target == "/v1/ops") {
                    runBlocking { db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.5, null, "reading", NOW + 1) }
                }
                return original.dispatch(request)
            }
        }

        sync().syncAll(null)

        // Revision 2 is the page turn's; nothing invented a third.
        assertEquals(2L, db.readingProgressDao().currentRevision(LOCAL))
    }

    @Test
    fun `a refusal naming another op or work invalidates nothing`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(workId = "w-old")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        server.enqueue(json("""{"ops":[]}"""))
        // The shape is right but the op id is not this batch's: the
        // answer is malformed, not a stale identity.
        unknownWork("op_id", "op-that-was-never-sent", "w-old")

        assertTrue(sync().syncAll(null) is SyncOutcome.Failure)
        assertEquals("w-old", db.workIdentityDao().alias(LOCAL, peer())?.workId)

        // Same for a work id that is not the one the op was sent under.
        server.enqueue(json("""{"ops":[]}"""))
        unknownWork("op_id", SyncOps.opIdFor("device-a", "w-old", 1), "w-elsewhere")

        assertTrue(sync().syncAll(null) is SyncOutcome.Failure)
        assertEquals("w-old", db.workIdentityDao().alias(LOCAL, peer())?.workId)
    }

    @Test
    fun `a server that cannot be reached ends the run instead of asking about every book`() =
        runTest {
            // Nothing is listening, so every connection is refused
            // rather than answered. That is the shape of the failure a
            // server on the far side of a network the device cannot
            // route through produces, only without the wait.
            connect(baseUrl = "http://127.0.0.1:$deadPort")
            db.bookDao().upsert(local())
            db.bookDao().upsert(local().copy(url = LOCAL2, lastOpenedAt = NOW - 1))
            db.bookDao().upsert(local().copy(url = LOCAL3, lastOpenedAt = NOW - 2))

            val outcome = sync().syncAll(null)

            // Each unanswered question costs a whole connect timeout on
            // a real network, and a reader opening a book waits behind
            // every one of them, so the run gives up on the first.
            assertEquals(SyncOutcome.Failure(SyncFailure.Offline), outcome)
            // The pull, the pushes and the sessions were never tried
            // either: they would have gone to the same dead address.
            assertEquals(0, server.requestCount)
        }

    @Test
    fun `a server that answers with a refusal is still asked about the next book`() = runTest {
        connect()
        db.bookDao().upsert(local())
        db.bookDao().upsert(local().copy(url = LOCAL2, lastOpenedAt = NOW - 1))
        db.bookDao().upsert(local().copy(url = LOCAL3, lastOpenedAt = NOW - 2))
        // 408 is a *server* saying it grew tired of waiting. It arrived
        // over a connection that worked, so it says something about the
        // one request and nothing about whether the server is there.
        repeat(3) { server.enqueue(MockResponse(code = 408)) }
        server.enqueue(json("""{"ops":[]}"""))
        repeat(4) { server.enqueue(json("""{}""")) }

        sync().syncAll(null)

        // Every book was asked about, rather than the run stopping at
        // the first refusal.
        val asked = requests().count { it.target.startsWith("/v1/works/resolve") }
        assertTrue("asked $asked times for 3 books", asked >= 3)
        // And it carried on to the rest of its work afterwards.
        assertTrue(requests().any { it.target.startsWith("/v1/changes") })
    }

    @Test
    fun `a refusal the protocol treats as ordinary is not mistaken for silence`() = runTest {
        connect()
        db.bookDao().upsert(local())
        db.bookDao().upsert(local().copy(url = LOCAL2, lastOpenedAt = NOW - 1))
        db.bookDao().upsert(local().copy(url = LOCAL3, lastOpenedAt = NOW - 2))
        // A 409 that names fewer than two works: the server said this
        // book is ambiguous but did not say between what, so the name
        // cannot be settled. It is still an answer, over a connection
        // that plainly worked, and says nothing about the next book.
        repeat(3) { server.enqueue(MockResponse(code = 409, body = """{"works":[]}""")) }
        server.enqueue(json("""{"ops":[]}"""))
        repeat(4) { server.enqueue(json("""{}""")) }

        sync().syncAll(null)

        val asked = requests().count { it.target.startsWith("/v1/works/resolve") }
        assertTrue("asked $asked times for 3 books", asked >= 3)
        assertTrue(requests().any { it.target.startsWith("/v1/changes") })
    }

    @Test
    fun `a server that goes quiet after the naming sends nothing further`() = runTest {
        // Every book is already named, so naming asks nothing and the
        // run reaches the pull with no idea the network has gone. The
        // pull is where it finds out, and it must not then spend a
        // connect timeout on the pushes and another on the sessions.
        connect()
        db.bookDao().upsert(local())
        alias()
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.5, null, "reading", NOW)
        // One page arrives and the next says there is more, so the pull
        // asks again -- and that second request is dropped mid-flight,
        // with nothing coming back that could be read as the server
        // having said anything at all.
        server.enqueue(json("""{"ops":[],"has_more":true,"high_water":1}"""))
        repeat(4) {
            server.enqueue(
                MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build(),
            )
        }

        val outcome = sync().syncAll(null)

        assertEquals(SyncOutcome.Failure(SyncFailure.Offline), outcome)
        // The position this device owes and the session it recorded were
        // both held back: each would have waited out a connect timeout
        // of its own and come back knowing no more than the pull did.
        assertTrue(requests().any { it.target.startsWith(LiseurSyncApi.CHANGES) })
        assertTrue(requests().none { it.target.startsWith(LiseurSyncApi.OPS) })
        assertTrue(requests().none { it.target.startsWith(LiseurSyncApi.SESSIONS) })
    }

    @Test
    fun `a refusal on one book does not hide a network that died later`() = runTest {
        // The server answers the naming with a refusal on one book, which
        // is its own considered answer and not worth coming back for. Then
        // the connection dies with this device's position still unsent.
        // The run has to report the silence, because that is the part
        // worth retrying -- reporting the refusal would say there is
        // nothing to come back for.
        connect()
        db.bookDao().upsert(local())
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.5, null, "reading", NOW)
        server.enqueue(MockResponse.Builder().code(404).body("""{"error":"no such work"}""").build())
        repeat(4) {
            server.enqueue(
                MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build(),
            )
        }

        val outcome = sync().syncAll(null)

        assertEquals(SyncOutcome.Failure(SyncFailure.Offline), outcome)
    }

    @Test
    fun `a refusal is reported as what the server said, not as being offline`() = runTest {
        // Nothing here is unreachable: the server answered, and said no.
        // Calling that offline reads wrong to the reader and sends the
        // retry machinery back for something that will be refused again.
        connect()
        db.bookDao().upsert(local())
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.5, null, "reading", NOW)
        repeat(6) {
            server.enqueue(
                MockResponse.Builder().code(404).body("""{"error":"no such work"}""").build(),
            )
        }

        val outcome = sync().syncAll(null)

        assertEquals(SyncOutcome.Failure(SyncFailure.NotFound), outcome)
    }

    // -- Scaffolding ------------------------------------------------------
    @Test
    fun `live positions only read deltas and do not claim a full sync`() = runTest {
        connect(cursor = 4)
        db.bookDao().upsert(local())
        alias()
        server.enqueue(json("""{"ops":[${op(5, 0.7)}],"has_more":false}"""))
        val result = sync().refresh(
            LiveIdentity.from(db.remoteServerDao().get()!!), setOf(LiveTopic.POSITIONS),
        )
        assertEquals(setOf(LiveTopic.POSITIONS), result.completed)
        assertEquals(0.7, db.readingProgressDao().get(LOCAL)!!.totalProgression!!, 0.0)
        assertEquals(5L, db.remoteServerDao().get()!!.syncCursorSeq)
        assertNull(db.remoteServerDao().get()!!.positionSyncedAt)
        assertEquals(listOf("/v1/changes?since=4&limit=500"), requests().map { it.target })
    }

    @Test
    fun `live positions preserve the open page and its exact pending offer`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "edition")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.2, null, "reading", NOW)
        val revision = db.readingProgressDao().get(LOCAL)!!.localRevision
        db.readingProgressDao().openBooks.enter(LOCAL)
        try {
            server.enqueue(json("""{"ops":[${op(1, 0.8, locatorJson = exactLocator("new"), editionSha = "edition")}]}"""))
            sync().refresh(LiveIdentity.from(db.remoteServerDao().get()!!), setOf(LiveTopic.POSITIONS))
            assertEquals(revision, db.readingProgressDao().get(LOCAL)!!.localRevision)
            assertEquals(0.2, db.readingProgressDao().get(LOCAL)!!.totalProgression!!, 0.0)
            assertEquals(0.8, db.syncPeerStateDao().get(LOCAL, peer())!!.pendingProgression!!, 0.0)
            assertTrue(sync().preservedConflict(LOCAL, null)!!.remoteLocatorJson!!.contains("new"))
            assertEquals(1, server.requestCount)
        } finally {
            db.readingProgressDao().openBooks.leave(LOCAL)
        }
    }

    @Test
    fun `a live echo with a newer local page only owes progress`() = runTest {
        connect(deviceId = "phone")
        db.bookDao().upsert(local())
        alias(deviceId = "phone")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        db.syncPeerStateDao().settle(LOCAL, peer("phone"), 1, 0.4, "reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.5, null, "reading", NOW + 1)
        server.enqueue(json("""{"ops":[${op(1, 0.4, deviceId = "phone")}]}"""))

        val result = sync().refresh(
            LiveIdentity.from(db.remoteServerDao().get()!!), setOf(LiveTopic.POSITIONS),
        )

        assertEquals(mapOf(LOCAL to BookSyncMode.PROGRESS), result.owedBooks)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `live positions leave outgoing reading and unseeded aliases to a book run`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(seeded = false)
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW)
        server.enqueue(json("""{"ops":[]}"""))
        val result = sync().refresh(
            LiveIdentity.from(db.remoteServerDao().get()!!), setOf(LiveTopic.POSITIONS),
        )
        assertEquals(mapOf(LOCAL to BookSyncMode.AUTOMATIC), result.owedBooks)
        assertFalse(db.workIdentityDao().alias(LOCAL, peer())!!.seeded)
        assertEquals(1, server.requestCount)
        assertTrue(requests().single().target.startsWith("/v1/changes"))
    }

    @Test
    fun `position candidates keep pending remote acts and local work with no matching peer`() = runTest {
        val progress = db.readingProgressDao()
        val peers = db.syncPeerStateDao()
        fun reading(url: String) = ReadingProgress(bookUrl = url, locatorJson = "{}", totalProgression = null, updatedAt = NOW)
        progress.upsert(reading("clean").copy(localRevision = 1))
        peers.upsert(SyncPeerState(bookUrl = "clean", peerId = peer(), ackedRevision = 1))
        progress.upsert(reading("dirty").copy(localRevision = 1))
        peers.upsert(SyncPeerState(bookUrl = "dirty", peerId = "other", ackedRevision = 1))
        progress.upsert(reading("retired").copy(statusRevision = 1, statusRetiredRevision = 1))
        progress.upsert(reading("status").copy(statusRevision = 1))
        progress.upsert(reading("peak").copy(totalProgression = 0.1, peakProgression = 0.4, peakRevision = 1, peakAt = NOW))
        peers.upsert(SyncPeerState(bookUrl = "remote-position", peerId = peer(), hasPending = true))
        peers.upsert(SyncPeerState(bookUrl = "remote-status", peerId = peer(), hasPendingStatus = true))
        peers.upsert(SyncPeerState(bookUrl = "other-remote", peerId = "other", hasPending = true))

        assertEquals(setOf("dirty", "status", "peak", "remote-position", "remote-status"),
            progress.positionSyncCandidates(peer()).toSet())
    }

    @Test
    fun `live position cursor compaction recovers through heads only`() = runTest {
        connect(cursor = 1)
        db.bookDao().upsert(local())
        alias()
        server.enqueue(MockResponse(code = 410, body = "{}"))
        server.enqueue(json("""{"ops":[${op(8, 0.8)}],"snapshot_seq":8}"""))
        val result = sync().refresh(
            LiveIdentity.from(db.remoteServerDao().get()!!), setOf(LiveTopic.POSITIONS),
        )
        assertEquals(setOf(LiveTopic.POSITIONS), result.completed)
        assertEquals(8L, db.remoteServerDao().get()!!.syncCursorSeq)
        assertEquals(listOf("/v1/changes?since=1&limit=500", "/v1/heads"), requests().map { it.target })
    }

    @Test
    fun `live topic does not complete when page budget is exhausted`() = runTest {
        connect()
        var requests = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests++
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("""{"ops":[],"high_water":$requests,"has_more":true}""".toResponseBody())
                .build()
        }.build()
        val result = sync(http = LiseurSyncHttp(RemoteHttp(client))).refresh(
            LiveIdentity.from(db.remoteServerDao().get()!!), setOf(LiveTopic.POSITIONS),
        )
        assertTrue(result.completed.isEmpty())
        assertEquals(200, requests)
        assertEquals(200L, db.remoteServerDao().get()!!.syncCursorSeq)
        assertNull(db.remoteServerDao().get()!!.positionSyncedAt)
    }

    @Test
    fun `a full sync cut short by the page budget is not stamped as fresh`() = runTest {
        connect()
        var requests = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests++
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("""{"ops":[],"high_water":$requests,"has_more":true}""".toResponseBody())
                .build()
        }.build()

        assertEquals(SyncOutcome.Incomplete, sync(http = LiseurSyncHttp(RemoteHttp(client))).syncAll(null))
        assertNull(db.remoteServerDao().get()!!.positionSyncedAt)
    }

    @Test
    fun `insights and annotations topics do not run the position publisher`() = runTest {
        connect()
        sync().refresh(
            LiveIdentity.from(db.remoteServerDao().get()!!),
            setOf(LiveTopic.INSIGHTS, LiveTopic.ANNOTATIONS),
        )
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `annotation invalidation uses the annotation feed and reconcile without positions`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        server.enqueue(json("""{"annotations":[],"high_water":7}"""))
        server.enqueue(json("""{"annotations":[]}"""))
        val result = sync(withAnnotations = true).refresh(
            LiveIdentity.from(db.remoteServerDao().get()!!), setOf(LiveTopic.ANNOTATIONS),
        )
        assertEquals(setOf(LiveTopic.ANNOTATIONS), result.completed)
        assertEquals(7L, db.remoteServerDao().get()!!.annotationCursorSeq)
        assertEquals(0L, db.remoteServerDao().get()!!.syncCursorSeq)
        assertNull(db.remoteServerDao().get()!!.positionSyncedAt)
        val paths = requests().map { it.target }
        assertEquals(2, paths.size)
        assertTrue(paths[0].startsWith("/v1/annotations/changes?"))
        assertEquals("/v1/works/w-1/annotations", paths[1])
    }

    @Test
    fun `rotated credential refuses an old refresh before any network call`() = runTest {
        connect()
        val account = db.remoteServerDao().get()!!
        db.remoteServerDao().upsert(account.copy(liseurTokenCipher = CredentialCipher.encrypt("new-token")))
        assertTrue(sync().refresh(LiveIdentity.from(account), setOf(LiveTopic.POSITIONS)).completed.isEmpty())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `live refresh preserves auth refusal and skips later topic requests`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        server.enqueue(MockResponse(code = 401, body = "{}"))
        val result = sync(withAnnotations = true).refresh(
            LiveIdentity.from(db.remoteServerDao().get()!!),
            setOf(LiveTopic.POSITIONS, LiveTopic.ANNOTATIONS),
        )
        assertEquals(mapOf(LiveTopic.POSITIONS to SyncFailure.Unauthorised), result.failures)
        assertTrue(result.completed.isEmpty())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `live annotations preserve capability refusal without retrying later phases`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        server.enqueue(MockResponse(code = 403, body = "{}"))
        val result = sync(withAnnotations = true).refresh(
            LiveIdentity.from(db.remoteServerDao().get()!!), setOf(LiveTopic.ANNOTATIONS),
        )
        assertEquals(mapOf(LiveTopic.ANNOTATIONS to SyncFailure.Forbidden), result.failures)
        assertTrue(result.completed.isEmpty())
        assertEquals(1, server.requestCount)
    }

    private suspend fun attemptedOnDeviceA(): SessionTransmission {
        connect(deviceId = "server-a", stableAccountId = "account")
        db.bookDao().upsert(local())
        val account = db.remoteServerDao().get()!!
        alias(peerId = account.accountKey)
        val id = closedSession(from = 0.1, to = 0.4)
        server.enqueue(json("""{"ops":[]}"""))
        server.enqueue(MockResponse(code = 500, body = """{"error":"reply lost"}"""))
        sync().syncAll(null)
        return db.sessionTransmissionDao().get(account.accountKey, id)!!
    }

    private suspend fun reconnectOnDeviceB() {
        val account = db.remoteServerDao().get()!!
        db.remoteServerDao().upsert(account.copy(
            accountId = "server-b", liseurTokenCipher = CredentialCipher.encrypt("device-b-secret"),
        ))
    }

    @Test
    fun `own historical echo survives newest collapse without becoming a conflict`() = runTest {
        connect(deviceId = "self")
        db.bookDao().upsert(local())
        alias(deviceId = "self", editionSha = "edition")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.31, null, "reading", NOW)
        db.syncPeerStateDao().settle(LOCAL, peer("self"), 1, 0.31, "reading", NOW)
        db.furthestPositionDao().acknowledge(
            com.chmouel.liseur.data.db.PeakDelivery(peer("self"), LOCAL, "w-1", 1, true),
        )
        server.enqueue(json("""{"ops":[${op(1, 0.7, "self", LOCATOR, "edition")},
            ${op(2, 0.31, "self", LOCATOR, "edition")}],"high_water":2}"""))
        assertEquals(SyncOutcome.Success, sync(furthest = true).syncBook(LOCAL))
        assertEquals(0.7, db.furthestPositionDao().forWork(peer("self"), "w-1").maxOf { it.progression }, 0.0)
        assertFalse(db.syncPeerStateDao().get(LOCAL, peer("self"))!!.hasPending)
        assertEquals(2, db.remoteServerDao().get()!!.syncCursorSeq)
        val known = (sync(online = false, furthest = true).previewBook(LOCAL) as PreviewOutcome.Ready).preview
        assertEquals(0.7, known.furthest!!.progression, 0.0)
        assertEquals(0.31, db.readingProgressDao().get(LOCAL)!!.totalProgression!!, 0.0)
    }

    @Test
    fun `explicit history survives own latest and adoption refuses a changed local revision`() = runTest {
        connect(deviceId = "self")
        db.bookDao().upsert(local())
        alias(deviceId = "self", editionSha = "edition")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.31, null, "reading", NOW)
        server.enqueue(json("""{"ops":[${op(10, 0.31, "self")}],
            "furthest":[${op(1, 0.7, "other", LOCATOR, "edition")}]}"""))
        val syncing = sync(furthest = true)
        val preview = (syncing.previewBook(LOCAL) as PreviewOutcome.Ready).preview
        assertFalse(preview.resolvable)
        val target = preview.furthest!!
        assertEquals("o-1", target.candidateId)
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.32, null, "reading", NOW + 1)
        assertEquals(ResolveOutcome.Superseded, syncing.takeFurthestPosition(LOCAL, 1, target))
        assertEquals(0.32, db.readingProgressDao().get(LOCAL)!!.totalProgression!!, 0.0)
        assertEquals(ResolveOutcome.Done, syncing.takeFurthestPosition(LOCAL, 2, target))
        assertEquals(0.7, db.readingProgressDao().get(LOCAL)!!.totalProgression!!, 0.0)
        assertEquals(0.32, db.readingProgressDao().get(LOCAL)!!.peakProgression!!, 0.0)
        assertNull(db.syncPeerStateDao().get(LOCAL, peer("self")))
    }

    @Test
    fun `forgetting the furthest asks the server, then drops the peak here and stays dropped`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "edition")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.31, null, "reading", NOW)
        server.enqueue(json("""{"ops":[${op(5, 0.31)}],"furthest":[${op(3, 0.98, locatorJson = LOCATOR, editionSha = "edition")}]}"""))
        val syncing = sync(furthest = true)
        val preview = (syncing.previewBook(LOCAL) as PreviewOutcome.Ready).preview
        assertEquals(0.98, preview.furthest!!.progression, 0.0)
        assertEquals(5, preview.furthestUptoSeq)

        server.enqueue(json("""{"furthest_floor":5}"""))
        assertEquals(
            ResolveOutcome.Done,
            syncing.forgetFurthestPosition(LOCAL, preview.furthest!!, preview.furthestUptoSeq),
        )
        val sent = requests().last { it.target.contains("/furthest/forget") }
        assertEquals("POST", sent.method)
        assertEquals(5, JSONObject(sent.body!!.utf8()).getLong("upto_seq"))
        assertTrue(db.furthestPositionDao().forWork(peer(), "w-1").isEmpty())
        assertEquals(0.31, db.readingProgressDao().get(LOCAL)!!.peakProgression!!, 0.0)

        // The recent window still carries the forgotten op; it must not come back.
        server.enqueue(json("""{"ops":[${op(3, 0.98, locatorJson = LOCATOR, editionSha = "edition")},${op(5, 0.31)}],"furthest_floor":5}"""))
        val again = (syncing.previewBook(LOCAL) as PreviewOutcome.Ready).preview
        assertNull(again.furthest?.takeIf { it.progression > 0.31 })
    }

    @Test
    fun `a floor learnt from another device keeps a peak not yet sent`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "edition")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.6, null, "reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "reading", NOW + 1)
        server.enqueue(json("""{"ops":[${op(9, 0.4, "other")}],"furthest":[${op(2, 0.9, "other")}],"furthest_floor":8}"""))
        val preview = (sync(furthest = true).previewBook(LOCAL) as PreviewOutcome.Ready).preview
        assertEquals(0.6, preview.furthest!!.progression, 0.0)
        assertEquals(0.6, db.readingProgressDao().get(LOCAL)!!.peakProgression!!, 0.0)
    }

    @Test
    fun `a device caught up on the feed learns a floor from an empty changes page`() = runTest {
        connect(cursor = 5)
        db.bookDao().upsert(local())
        alias(editionSha = "edition")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.98, null, "reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.31, null, "reading", NOW + 1)
        val peakRevision = db.readingProgressDao().get(LOCAL)!!.peakRevision!!
        db.furthestPositionDao().acknowledge(
            com.chmouel.liseur.data.db.PeakDelivery(peer(), LOCAL, "w-1", peakRevision, true),
        )
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.target.startsWith("/v1/ops")) {
                    applied(request)
                } else {
                    json("""{"ops":[],"high_water":5,"has_more":false,"furthest_floors":{"w-1":5}}""")
                }
        }
        assertEquals(SyncOutcome.Success, sync(furthest = true).syncBook(LOCAL))
        assertEquals(5L, db.workIdentityDao().furthestFloor(peer(), "w-1"))
        assertEquals(0.31, db.readingProgressDao().get(LOCAL)!!.peakProgression!!, 0.0)
    }

    @Test
    fun `a retried peak answered as a duplicate under the floor is forgotten here too`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "edition")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.98, null, "reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.31, null, "reading", NOW + 1)
        // The first upload landed as seq 3 but its answer was lost; meanwhile
        // another device forgot up to 5, and this one already heard of it.
        db.workIdentityDao().raiseFurthestFloor(peer(), "w-1", 5)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.target.startsWith("/v1/ops")) {
                    return json("""{"ops":[],"high_water":6,"furthest_floors":{"w-1":5}}""")
                }
                val operation = JSONObject(request.body!!.utf8()).getJSONArray("ops").getJSONObject(0)
                if (operation.getDouble("progression") != 0.98) return applied(request)
                return json("""{"results":[{"op_id":"${operation.getString("op_id")}","status":"duplicate","seq":3}]}""")
            }
        }
        assertEquals(SyncOutcome.Success, sync(furthest = true).syncBook(LOCAL))
        // The current place becomes the peak, and is what is acknowledged now.
        val stored = db.readingProgressDao().get(LOCAL)!!
        assertEquals(0.31, stored.peakProgression!!, 0.0)
        assertEquals(stored.localRevision, db.furthestPositionDao().delivered(peer(), LOCAL, "w-1")!!.revision)
    }

    @Test
    fun `a peak first sent as the current position is retried under that id, not a new peak id`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "edition")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.98, null, "reading", NOW)
        val held = java.util.concurrent.ConcurrentHashMap<String, Long>()
        val created = java.util.Collections.synchronizedList(mutableListOf<Double>())
        var loseAnswer = true
        var floors = "{}"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.target.startsWith("/v1/ops")) {
                    return json("""{"ops":[],"high_water":${held.size},"furthest_floors":$floors}""")
                }
                val operation = JSONObject(request.body!!.utf8()).getJSONArray("ops").getJSONObject(0)
                val id = operation.getString("op_id")
                val known = held[id]
                if (known != null) {
                    return json("""{"results":[{"op_id":"$id","status":"duplicate","seq":$known}]}""")
                }
                held[id] = held.size + 1L
                created += operation.getDouble("progression")
                if (loseAnswer) {
                    loseAnswer = false
                    return MockResponse(code = 503)
                }
                return json("""{"results":[{"op_id":"$id","status":"applied","seq":${held[id]}}]}""")
            }
        }
        assertTrue(sync(furthest = true).syncBook(LOCAL) is SyncOutcome.Failure)
        assertEquals(listOf(0.98), created.toList())

        // Back to 31% here, while another device forgets everything so far.
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.31, null, "reading", NOW + 1)
        floors = """{"w-1":1}"""
        assertEquals(SyncOutcome.Success, sync(furthest = true).syncBook(LOCAL))
        assertEquals(listOf(0.98, 0.31), created.toList())
        assertEquals(0.31, db.readingProgressDao().get(LOCAL)!!.peakProgression!!, 0.0)
    }

    @Test
    fun `an old server without the forget route changes nothing here`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "edition")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.31, null, "reading", NOW)
        server.enqueue(json("""{"ops":[],"furthest":[${op(3, 0.98, locatorJson = LOCATOR, editionSha = "edition")}]}"""))
        val syncing = sync(furthest = true)
        val preview = (syncing.previewBook(LOCAL) as PreviewOutcome.Ready).preview
        server.enqueue(MockResponse(code = 404, body = """{"error":"not found"}"""))
        assertTrue(
            syncing.forgetFurthestPosition(LOCAL, preview.furthest!!, preview.furthestUptoSeq) is ResolveOutcome.Failed,
        )
        assertEquals(1, db.furthestPositionDao().forWork(peer(), "w-1").size)
    }

    @Test
    fun `historical adoption is bound to account work and edition`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "edition")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.31, null, "reading", NOW)
        server.enqueue(json("""{"ops":[],"furthest":[${op(1, 0.7, locatorJson = LOCATOR, editionSha = "edition")}]}"""))
        val syncing = sync(furthest = true)
        val target = (syncing.previewBook(LOCAL) as PreviewOutcome.Ready).preview.furthest!!
        alias(workId = "another", editionSha = "edition")
        assertEquals(ResolveOutcome.Superseded, syncing.takeFurthestPosition(LOCAL, 1, target))
        alias(editionSha = "changed")
        assertEquals(ResolveOutcome.Superseded, syncing.takeFurthestPosition(LOCAL, 1, target))
        alias(editionSha = "edition")
        connect(stableAccountId = "someone-else")
        assertEquals(ResolveOutcome.Superseded, syncing.takeFurthestPosition(LOCAL, 1, target))
    }

    @Test
    fun `pre-upgrade observation is recoverable offline but never uploaded as local reading`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "edition")
        val original = """{"href":"/c1.xhtml","type":"application/xhtml+xml","locations":{"liseurAnchor":1,"cssSelector":"#original","totalProgression":0.7},"text":{"highlight":"Original passage"}}"""
        db.readingProgressDao().upsert(com.chmouel.liseur.data.db.ReadingProgress(
            bookUrl = LOCAL, locatorJson = original, totalProgression = 0.7, updatedAt = NOW,
            peakProgression = 0.7, peakLocator = original, peakAt = NOW - 1000,
            peakEdition = "edition", peakRevision = null,
        ))
        db.readingProgressDao().recordLocal(LOCAL, """{"href":"/earlier.xhtml"}""", 0.31, null, "reading", NOW + 1)
        val offline = sync(online = false, furthest = true)
        val target = (offline.previewKnownBook(LOCAL) as PreviewOutcome.Ready).preview.furthest!!
        assertEquals(0.7, target.progression, 0.0)
        assertEquals(NOW - 1000, target.at)
        assertEquals(original, target.locatorJson)
        assertNull(target.locallyAuthored)
        val sent = java.util.Collections.synchronizedList(mutableListOf<JSONObject>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.target.startsWith("/v1/ops")) return json("""{"ops":[],"high_water":0}""")
                sent += JSONObject(request.body!!.utf8()).getJSONArray("ops").getJSONObject(0)
                return applied(request)
            }
        }
        assertEquals(SyncOutcome.Success, sync(furthest = true).syncBook(LOCAL))
        assertEquals(listOf(0.31), sent.map { it.getDouble("progression") })
        assertNull(db.furthestPositionDao().delivered(peer(), LOCAL, "w-1"))
        val current = db.readingProgressDao().get(LOCAL)!!
        assertEquals(ResolveOutcome.Done, offline.takeFurthestPosition(LOCAL, current.localRevision, target))
        assertEquals(original, db.readingProgressDao().get(LOCAL)!!.locatorJson)
    }

    @Test
    fun `offline peak is delivered before current and current retries without resending peak`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(editionSha = "catalog-edition")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.7, null, "reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL, """{"href":"/earlier.xhtml"}""", 0.31, null, "reading", NOW + 1)
        val sent = java.util.Collections.synchronizedList(mutableListOf<JSONObject>())
        var failCurrent = true
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.target.startsWith("/v1/ops")) return json("""{"ops":[],"high_water":0}""")
                val body = request.body!!.utf8()
                val operation = JSONObject(body).getJSONArray("ops").getJSONObject(0)
                sent += operation
                if (operation.getDouble("progression") == 0.31 && failCurrent) {
                    failCurrent = false
                    return MockResponse(code = 503)
                }
                return applied(request)
            }
        }
        val syncing = sync(furthest = true)
        assertTrue(syncing.syncBook(LOCAL) is SyncOutcome.Failure)
        assertEquals(listOf(0.7, 0.31), sent.map { it.getDouble("progression") })
        assertEquals("catalog-edition", sent.first().getString("edition_sha"))
        assertEquals("catalog-edition", db.readingProgressDao().get(LOCAL)!!.peakEdition)
        assertTrue(db.furthestPositionDao().delivered(peer(), LOCAL, "w-1")!!.acknowledged)
        assertEquals(SyncOutcome.Success, syncing.syncBook(LOCAL))
        assertEquals(listOf(0.7, 0.31, 0.31), sent.map { it.getDouble("progression") })
        assertEquals(sent[1].toString(), sent[2].toString())
        assertEquals(0.7, db.readingProgressDao().get(LOCAL)!!.peakProgression!!, 0.0)
        assertEquals(db.readingProgressDao().get(LOCAL)!!.localRevision,
            db.syncPeerStateDao().get(LOCAL, peer())!!.ackedRevision)
    }

    @Test
    fun `a missing peak acknowledgement retries identical bytes before sending current`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.7, null, "reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.31, null, "reading", NOW + 1)
        val sent = java.util.Collections.synchronizedList(mutableListOf<String>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.target.startsWith("/v1/ops")) return json("""{"ops":[],"high_water":0}""")
                sent += request.body!!.utf8()
                return if (sent.size == 1) json("""{"results":[]}""") else applied(request)
            }
        }
        assertTrue(sync(furthest = true).syncBook(LOCAL) is SyncOutcome.Failure)
        assertEquals(1, sent.size)
        assertEquals(SyncOutcome.Success, sync(furthest = true).syncBook(LOCAL))
        assertEquals(3, sent.size)
        assertEquals(sent[0], sent[1])
        assertEquals(0.31, JSONObject(sent[2]).getJSONArray("ops").getJSONObject(0).getDouble("progression"), 0.0)
    }

    @Test
    fun `cursor recovery seeds historical maxima but reconciles only latest heads`() = runTest {
        connect(cursor = 1, deviceId = "self")
        db.bookDao().upsert(local())
        alias(deviceId = "self")
        server.enqueue(MockResponse(code = 410, body = """{"error":"expired"}"""))
        server.enqueue(json("""{"ops":[${op(30, 0.31)}],"furthest":[${op(2, 0.7, "self")}],"snapshot_seq":30}"""))
        assertEquals(SyncOutcome.Success, sync(furthest = true).syncBook(LOCAL))
        assertEquals(0.31, db.readingProgressDao().get(LOCAL)!!.totalProgression!!, 0.0)
        assertEquals(0.7, db.furthestPositionDao().forWork(peer("self"), "w-1").maxOf { it.progression }, 0.0)
        assertEquals(30, db.remoteServerDao().get()!!.syncCursorSeq)
    }

    @Test
    fun `page turns during peak delivery keep the newest current position owed`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.7, null, "reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.31, null, "reading", NOW + 1)
        val sent = java.util.Collections.synchronizedList(mutableListOf<Double>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.target.startsWith("/v1/ops")) return json("""{"ops":[],"high_water":0}""")
                sent += JSONObject(request.body!!.utf8()).getJSONArray("ops").getJSONObject(0).getDouble("progression")
                if (sent.size == 1) runBlocking {
                    db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.8, null, "reading", NOW + 2)
                    db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.32, null, "reading", NOW + 3)
                }
                if (sent.size == 2) runBlocking {
                    db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.33, null, "reading", NOW + 4)
                }
                return applied(request)
            }
        }
        assertEquals(SyncOutcome.Success, sync(furthest = true).syncBook(LOCAL))
        assertEquals(listOf(0.7, 0.32), sent)
        val row = db.readingProgressDao().get(LOCAL)!!
        assertTrue(row.localRevision > db.syncPeerStateDao().get(LOCAL, peer())!!.ackedRevision)
        assertEquals(SyncOutcome.Success, sync(furthest = true).syncBook(LOCAL))
        assertEquals(listOf(0.7, 0.32, 0.8, 0.33), sent)
    }

    @Test
    fun `a fresh positions snapshot removes candidates that no longer belong to this work`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        server.enqueue(json("""{"ops":[],"furthest":[${op(1, 0.9, editionSha = "split-away")}]}"""))
        val syncing = sync(furthest = true)
        assertEquals(0.9, (syncing.previewBook(LOCAL) as PreviewOutcome.Ready).preview.furthest!!.progression, 0.0)
        server.enqueue(json("""{"ops":[],"furthest":[${op(2, 0.6, editionSha = "remaining")}]}"""))
        assertEquals(0.6, (syncing.previewBook(LOCAL) as PreviewOutcome.Ready).preview.furthest!!.progression, 0.0)
        assertEquals("remaining", db.furthestPositionDao().forWork(peer(), "w-1").single().edition)
    }

    @Test
    fun `offline local history restores its full original anchor without a server echo`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val peak = exactLocator("the original furthest passage", 0.7)
        val earlier = exactLocator("the passage revisited", 0.31)
        db.readingProgressDao().recordLocal(LOCAL, peak, 0.7, null, "reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL, earlier, 0.31, null, "reading", NOW + 1)
        val syncing = sync(online = false, furthest = true)
        val preview = (syncing.previewBook(LOCAL) as PreviewOutcome.Ready).preview
        assertEquals(ResumeConfidence.EXACT, preview.furthest!!.confidence)
        assertEquals(true, preview.furthest.locallyAuthored)
        assertEquals(peak, preview.furthest.locatorJson)
        assertEquals(ResolveOutcome.Done, syncing.takeFurthestPosition(LOCAL, 2, preview.furthest))
        assertEquals(peak, db.readingProgressDao().get(LOCAL)!!.locatorJson)
        assertEquals(1L, db.readingProgressDao().get(LOCAL)!!.peakRevision)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `equal fractions do not hide a distinct exact historical anchor`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val peak = exactLocator("the first passage", 0.7)
        db.readingProgressDao().recordLocal(LOCAL, peak, 0.7, null, "reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL, exactLocator("a different passage", 0.7), 0.7, null, "reading", NOW + 1)
        val preview = (sync(online = false, furthest = true).previewBook(LOCAL) as PreviewOutcome.Ready).preview
        assertTrue(com.chmouel.liseur.reader.chrome.BookSyncChoice.offersFurthest(preview))
        assertEquals(peak, preview.furthest!!.locatorJson)
    }

    @Test
    fun `older servers and malformed historical arrays cannot erase an observed maximum`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val syncing = sync(furthest = true)
        server.enqueue(json("""{"ops":[${op(1, 0.7)}]}"""))
        assertEquals(0.7, (syncing.previewBook(LOCAL) as PreviewOutcome.Ready).preview.furthest!!.progression, 0.0)
        server.enqueue(json("""{"ops":[${op(2, 0.31)}],"furthest":[${spoiled(3)}]}"""))
        val preview = (syncing.previewBook(LOCAL) as PreviewOutcome.Ready).preview
        assertEquals(0.31, preview.remote!!, 0.0)
        assertEquals(0.7, preview.furthest!!.progression, 0.0)
    }

    @Test
    fun `newly resolved books seed history separately from their current position`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias(seeded = false)
        server.enqueue(json("""{"ops":[${op(10, 0.31)}],"furthest":[${op(1, 0.7)}]}"""))
        server.enqueue(json("""{"ops":[],"high_water":10}"""))
        assertEquals(SyncOutcome.Success, sync(furthest = true).syncBook(LOCAL))
        assertEquals(0.31, db.readingProgressDao().get(LOCAL)!!.totalProgression!!, 0.0)
        assertNull(db.readingProgressDao().get(LOCAL)!!.peakProgression)
        assertEquals(0.7, db.furthestPositionDao().forWork(peer(), "w-1").maxOf { it.progression }, 0.0)
    }

    @Test
    fun `snapshots retain opaque ownership candidates and sparse old responses preserve them`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        val syncing = sync(furthest = true)
        server.enqueue(json("""{"furthest":[${op(3, 0.7)},${op(4, 0.7)},${op(2, 0.6)}]}"""))
        val first = (syncing.previewBook(LOCAL) as PreviewOutcome.Ready).preview
        assertEquals("o-3", first.furthest!!.candidateId)
        assertEquals(3, db.furthestPositionDao().forWork(peer(), "w-1").size)
        server.enqueue(json("{}"))
        val old = (syncing.previewBook(LOCAL) as PreviewOutcome.Ready).preview
        assertEquals(first.furthest, old.furthest)
        assertEquals(3, db.furthestPositionDao().forWork(peer(), "w-1").size)
        assertNull(old.remote)
    }

    @Test
    fun `retrying an unacknowledged peak cannot finish on a duplicate already acknowledged current`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.7, null, "reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.31, null, "reading", NOW + 1)
        val known = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        val sent = java.util.Collections.synchronizedList(mutableListOf<JSONObject>())
        var latest = 0.31
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.target.startsWith("/v1/ops")) return json("""{"ops":[],"high_water":0}""")
                val operation = JSONObject(request.body!!.utf8()).getJSONArray("ops").getJSONObject(0)
                sent += operation
                if (sent.size == 1) return json("""{"results":[]}""")
                val id = operation.getString("op_id")
                val status = if (known.add(id)) {
                    latest = operation.getDouble("progression")
                    "applied"
                } else "duplicate"
                return json("""{"results":[{"op_id":"$id","status":"$status"}]}""")
            }
        }
        assertTrue(sync(furthest = true).syncBook(LOCAL) is SyncOutcome.Failure)
        val revision = db.readingProgressDao().get(LOCAL)!!.localRevision
        val previouslyAccepted = SyncOps.opIdFor("device-a", "w-1", revision)
        known.add(previouslyAccepted)
        db.syncPeerStateDao().settle(LOCAL, peer(), revision, 0.31, "reading", NOW)
        assertEquals(SyncOutcome.Success, sync(furthest = true).syncBook(LOCAL))
        assertEquals(3, sent.size)
        assertEquals(sent[0].toString(), sent[1].toString())
        assertFalse(previouslyAccepted == sent[2].getString("op_id"))
        assertEquals(0.31, latest, 0.0)
        assertEquals(revision + 1, db.syncPeerStateDao().get(LOCAL, peer())!!.ackedRevision)
    }

    @Test
    fun `a peak read before resolution carries the subsequently verified edition`() = runTest {
        connect()
        db.bookDao().upsert(local())
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.7, null, "reading", NOW)
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.31, null, "reading", NOW + 1)
        assertNull(db.readingProgressDao().get(LOCAL)!!.peakEdition)
        alias(editionSha = "resolved-edition")
        val sent = java.util.Collections.synchronizedList(mutableListOf<JSONObject>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.target.startsWith("/v1/ops")) return json("""{"ops":[],"high_water":0}""")
                sent += JSONObject(request.body!!.utf8()).getJSONArray("ops").getJSONObject(0)
                return applied(request)
            }
        }
        assertEquals(SyncOutcome.Success, sync(furthest = true).syncBook(LOCAL))
        assertEquals(listOf(0.7, 0.31), sent.map { it.getDouble("progression") })
        assertTrue(sent.all { it.getString("edition_sha") == "resolved-edition" })
    }

    @Test
    fun `a cached peak delivery refused with unknown_edition is cleared and rebuilt after re-resolution`() = runTest {
        connect()
        val bookUrl = "liseur-sync:b-1"
        db.bookDao().upsert(
            local().copy(
                url = bookUrl,
                localUri = null,
                downloadState = com.chmouel.liseur.data.db.DownloadState.REMOTE,
            ),
        )
        db.readingProgressDao().recordLocal(bookUrl, LOCATOR, 0.7, null, "reading", NOW)
        db.readingProgressDao().recordLocal(bookUrl, LOCATOR, 0.31, null, "reading", NOW + 1)
        val peakRevision = db.readingProgressDao().get(bookUrl)!!.peakRevision!!
        alias(bookUrl = bookUrl, workId = "w-1", editionSha = "sha-wrong")
        val staleOp = SyncOps.toJson(
            SyncOp(
                opId = "stale-peak-op",
                workId = "w-1",
                editionSha = "sha-wrong",
                clientTs = NOW,
                progression = 0.7,
                locatorJson = LOCATOR,
            ),
        ).toString()
        db.furthestPositionDao().acknowledge(
            com.chmouel.liseur.data.db.PeakDelivery(
                peerId = peer(),
                bookUrl = bookUrl,
                workId = "w-1",
                revision = peakRevision,
                acknowledged = false,
                sentOp = staleOp,
            ),
        )

        val sent = java.util.Collections.synchronizedList(mutableListOf<JSONObject>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.target.endsWith("/v1/books/b-1/resolve") -> json(
                        """{"book_id":"b-1","work_id":"w-1","confidence":"high","created":false,
                            "identifiers":[{"kind":"sha256","value":"sha-good"}]}
                        """.trimIndent(),
                    )
                    request.target.startsWith("/v1/ops") -> {
                        val op = JSONObject(request.body!!.utf8()).getJSONArray("ops").getJSONObject(0)
                        sent += op
                        if (op.optString("edition_sha") == "sha-wrong") {
                            MockResponse(
                                code = 400,
                                body = """{"error":"unknown edition for work","code":"unknown_edition",
                                    "work_id":"w-1","op_id":"${op.getString("op_id")}"}
                                """.trimIndent(),
                            )
                        } else {
                            applied(request)
                        }
                    }
                    else -> json("""{"ops":[],"high_water":0}""")
                }
            }
        }

        assertTrue(sync(furthest = true).syncBook(bookUrl) is SyncOutcome.Failure)
        assertNull(db.workIdentityDao().alias(bookUrl, peer()))
        assertNull(db.furthestPositionDao().delivered(peer(), bookUrl, "w-1"))

        assertEquals(SyncOutcome.Success, sync(furthest = true).syncBook(bookUrl))
        assertEquals(3, sent.size)
        assertEquals("stale-peak-op", sent[0].getString("op_id"))
        assertEquals("sha-wrong", sent[0].getString("edition_sha"))
        assertEquals("sha-good", sent[1].getString("edition_sha"))
        assertEquals(0.7, sent[1].getDouble("progression"), 0.0)
        assertFalse(sent[1].getString("op_id") == "stale-peak-op")
        assertEquals("sha-good", sent[2].getString("edition_sha"))
        assertEquals(0.31, sent[2].getDouble("progression"), 0.0)
    }

    @Test
    fun `no position is posted after disconnect during pull`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.4, null, "Reading", NOW)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.target.startsWith("/v1/changes")) {
                    runBlocking {
                        db.withTransaction {
                            db.syncPeerStateDao().forgetPeer(peer())
                            db.workIdentityDao().forgetPeerAliases(peer())
                            db.remoteServerDao().delete()
                        }
                    }
                    return json("""{"ops":[],"high_water":0}""")
                }
                if (request.target == "/v1/ops") return applied(request)
                return MockResponse(code = 404)
            }
        }

        sync(furthest = true).syncAll(null)

        assertFalse(requests().any { it.target == "/v1/ops" })
    }

    @Test
    fun `an older foreign op cannot replace the newer acknowledged local op`() = runTest {
        connect(deviceId = "d-mine")
        db.bookDao().upsert(local())
        alias(deviceId = "d-mine")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.8, null, "Reading", NOW)
        db.syncPeerStateDao().settle(LOCAL, peer("d-mine"), 1, 0.8, "Reading", NOW)
        server.enqueue(json("""{"ops":[
            ${op(seq = 9, progression = 0.3, deviceId = "d-other")},
            ${op(seq = 10, progression = 0.8, deviceId = "d-mine")}
            ],"high_water":10}"""))

        sync().syncAll(null)

        assertEquals(0.8, db.readingProgressDao().get(LOCAL)!!.totalProgression!!, 0.0)
        assertFalse(db.syncPeerStateDao().get(LOCAL, peer("d-mine"))!!.hasPending)
    }

    @Test
    fun `a newly imported book restores its seeded position when its own echo arrives`() = runTest {
        connect(deviceId = "d-mine")
        db.bookDao().upsert(local())
        alias(deviceId = "d-mine", seeded = false, editionSha = "sha-a")
        val exact = exactLocator("seeded passage")
        val position = op(10, 0.8, "d-mine", locatorJson = exact, editionSha = "sha-a")
        server.enqueue(json("""{"ops":[$position]}"""))
        server.enqueue(json("""{"ops":[$position],"high_water":10}"""))

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val restored = requireNotNull(db.readingProgressDao().get(LOCAL))
        assertEquals(0.8, restored.totalProgression!!, 0.0)
        assertEquals(exact, restored.locatorJson)
        assertFalse(db.syncPeerStateDao().get(LOCAL, peer("d-mine"))!!.hasPending)
        assertEquals(10L, db.remoteServerDao().get()!!.syncCursorSeq)
    }

    @Test
    fun `a migrated seed without a sequence survives its matching own echo`() = runTest {
        connect(deviceId = "d-mine")
        db.bookDao().upsert(local())
        alias(deviceId = "d-mine", editionSha = "sha-a")
        val exact = exactLocator("seeded before upgrade")
        db.syncPeerStateDao().persistPending(
            bookUrl = LOCAL,
            peerId = peer("d-mine"),
            progression = 0.8,
            status = "Reading",
            remoteUpdatedAt = NOW,
            locatorJson = exact,
            editionSha = "sha-a",
        )
        db.remoteServerDao().setSyncCursor(9)
        assertNull(db.syncPeerStateDao().get(LOCAL, peer("d-mine"))!!.pendingSeq)
        server.enqueue(json("""{"ops":[${op(10, 0.8, "d-mine", locatorJson = exact, editionSha = "sha-a")}],"high_water":10}"""))

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val restored = requireNotNull(db.readingProgressDao().get(LOCAL))
        assertEquals(0.8, restored.totalProgression!!, 0.0)
        assertEquals(exact, restored.locatorJson)
        assertFalse(db.syncPeerStateDao().get(LOCAL, peer("d-mine"))!!.hasPending)
        assertEquals(10L, db.remoteServerDao().get()!!.syncCursorSeq)
    }

    @Test
    fun `an older own echo cannot clear a migrated seed across pages`() = runTest {
        connect(deviceId = "d-mine")
        db.bookDao().upsert(local())
        alias(deviceId = "d-mine", editionSha = "sha-a")
        val exact = exactLocator("seeded before upgrade")
        db.syncPeerStateDao().persistPending(
            bookUrl = LOCAL,
            peerId = peer("d-mine"),
            progression = 0.8,
            status = "Reading",
            remoteUpdatedAt = NOW,
            locatorJson = exact,
            editionSha = "sha-a",
        )
        db.remoteServerDao().setSyncCursor(9)
        val older = op(10, 0.3, "d-mine", clientTs = NOW - 60_000)
        val seed = op(11, 0.8, "d-mine", locatorJson = exact, editionSha = "sha-a")
        server.enqueue(json("""{"ops":[$older],"has_more":true,"high_water":10}"""))
        server.enqueue(json("""{"ops":[$seed],"high_water":11}"""))

        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val restored = requireNotNull(db.readingProgressDao().get(LOCAL))
        assertEquals(0.8, restored.totalProgression!!, 0.0)
        assertEquals(exact, restored.locatorJson)
        assertFalse(db.syncPeerStateDao().get(LOCAL, peer("d-mine"))!!.hasPending)
    }

    @Test
    fun `an older own echo cannot clear a newer seed across an interrupted pull`() = runTest {
        connect(deviceId = "d-mine")
        db.bookDao().upsert(local())
        alias(deviceId = "d-mine", seeded = false, editionSha = "sha-a")
        val exact = exactLocator("seeded passage")
        val position = op(10, 0.8, "d-mine", locatorJson = exact, editionSha = "sha-a")
        server.enqueue(json("""{"ops":[$position]}"""))
        server.enqueue(json("""{"ops":[${op(9, 0.3, "d-mine")}],"has_more":true,"high_water":10}"""))
        server.enqueue(MockResponse(code = 503))

        sync().syncBook(LOCAL)

        val pending = requireNotNull(db.syncPeerStateDao().get(LOCAL, peer("d-mine")))
        assertTrue(pending.hasPending)
        assertEquals(10L, pending.pendingSeq)
        assertEquals(0.8, pending.pendingProgression!!, 0.0)
        assertNull(db.readingProgressDao().get(LOCAL))
        assertTrue(db.workIdentityDao().alias(LOCAL, peer("d-mine"))!!.seeded)
        assertEquals(9L, db.remoteServerDao().get()!!.syncCursorSeq)

        server.enqueue(json("""{"ops":[$position],"high_water":10}"""))
        assertEquals(SyncOutcome.Success, sync().syncBook(LOCAL))

        val restored = requireNotNull(db.readingProgressDao().get(LOCAL))
        assertEquals(0.8, restored.totalProgression!!, 0.0)
        assertEquals(exact, restored.locatorJson)
        val settled = requireNotNull(db.syncPeerStateDao().get(LOCAL, peer("d-mine")))
        assertFalse(settled.hasPending)
        assertNull(settled.pendingSeq)
        assertEquals(10L, db.remoteServerDao().get()!!.syncCursorSeq)
    }

    @Test
    fun `own echoes clear earlier pages but allow later foreign reading`() = runTest {
        connect(deviceId = "d-mine")
        db.bookDao().upsert(local())
        alias(deviceId = "d-mine")
        db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.8, null, "Reading", NOW)
        db.syncPeerStateDao().settle(LOCAL, peer("d-mine"), 1, 0.8, "Reading", NOW)
        server.enqueue(json("""{"ops":[${op(9, 0.3, "d-other")}],"has_more":true,"high_water":10}"""))
        server.enqueue(json("""{"ops":[${op(10, 0.8, "d-mine")}],"high_water":10}"""))

        sync().syncAll(null)

        assertEquals(0.8, db.readingProgressDao().get(LOCAL)!!.totalProgression!!, 0.0)
        assertFalse(db.syncPeerStateDao().get(LOCAL, peer("d-mine"))!!.hasPending)
        assertEquals(10L, db.remoteServerDao().get()!!.syncCursorSeq)

        server.enqueue(json("""{"ops":[${op(11, 0.9, "d-other")}],"high_water":11}"""))
        sync().syncAll(null)

        assertEquals(0.9, db.readingProgressDao().get(LOCAL)!!.totalProgression!!, 0.0)
    }

    @Test
    fun `an interrupted pull keeps older remote reading pending until the own echo arrives`() = runTest {
        for (live in listOf(false, true)) {
            connect(deviceId = "d-mine")
            db.bookDao().upsert(local())
            alias(deviceId = "d-mine")
            db.readingProgressDao().recordLocal(LOCAL, LOCATOR, 0.8, null, "Reading", NOW)
            val revision = db.readingProgressDao().get(LOCAL)!!.localRevision
            db.syncPeerStateDao().settle(LOCAL, peer("d-mine"), revision, 0.8, "Reading", NOW)
            server.enqueue(json("""{"ops":[${op(9, 0.3, "d-other")}],"has_more":true,"high_water":10}"""))
            server.enqueue(MockResponse(code = 503))
            val identity = LiveIdentity.from(db.remoteServerDao().get()!!)

            if (live) sync().refresh(identity, setOf(LiveTopic.POSITIONS)) else sync().syncAll(null)

            assertEquals(0.8, db.readingProgressDao().get(LOCAL)!!.totalProgression!!, 0.0)
            assertTrue(db.syncPeerStateDao().get(LOCAL, peer("d-mine"))!!.hasPending)
            assertEquals(9L, db.remoteServerDao().get()!!.syncCursorSeq)

            server.enqueue(json("""{"ops":[${op(10, 0.8, "d-mine")}],"high_water":10}"""))
            if (live) sync().refresh(identity, setOf(LiveTopic.POSITIONS)) else sync().syncAll(null)

            assertEquals(0.8, db.readingProgressDao().get(LOCAL)!!.totalProgression!!, 0.0)
            assertFalse(db.syncPeerStateDao().get(LOCAL, peer("d-mine"))!!.hasPending)
            assertEquals(10L, db.remoteServerDao().get()!!.syncCursorSeq)
        }
    }

    private fun sync(
        online: Boolean = true, withAnnotations: Boolean = false, measured: Boolean = false,
        furthest: Boolean = false,
        http: LiseurSyncHttp = LiseurSyncHttp(),
        database: LiseurDatabase = db,
        finishedState: FinishedState = FinishedState(database.bookDao(), database.readingProgressDao()),
        metadataOverrides: LiseurSyncMetadataOverrides? = null,
        withEvaluations: Boolean = false,
        translations: SavedTranslations? = null,
    ): LiseurSyncPositionSync {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val works = WorkResolver(
            dao = database.workIdentityDao(),
            fingerprints = BookFingerprintStore(context, database.workIdentityDao()) { NOW },
            now = { NOW },
        )
        return LiseurSyncPositionSync(
            http = http,
            serverDao = database.remoteServerDao(),
            bookDao = database.bookDao(),
            progressDao = database.readingProgressDao(),
            peerStateDao = database.syncPeerStateDao(),
            furthestDao = if (furthest) database.furthestPositionDao() else null,
            identityDao = database.workIdentityDao(),
            sessionDao = database.readingSessionDao(),
            sessionRefusalDao = database.sessionRefusalDao(),
            sessionTransmissionDao = database.sessionTransmissionDao(),
            supportsMeasuredSessions = { measured },
            works = works,
            evaluations = if (withEvaluations) LiseurSyncEvaluations(
                database.remoteServerDao(), database.workIdentityDao(), database.bookDao(), database.bookEvaluationDao(),
                inTransaction = { work -> database.withTransaction { work() } },
                works = works, writerId = { "test-device" },
            ) else null,
            translations = translations?.let {
                LiseurSyncTranslations(
                    database.remoteServerDao(), database.workIdentityDao(), database.bookDao()::openableUrls,
                    saved = { it },
                )
            },
            deviceKey = { "device-a" },
            finishedState = finishedState,
            metadataOverrides = metadataOverrides,
            networkAvailability = { online },
            annotations = if (withAnnotations) LiseurSyncAnnotations(
                serverDao = database.remoteServerDao(),
                annotationDao = database.annotationDao(),
                syncDao = database.annotationSyncDao(),
                identityDao = database.workIdentityDao(),
                openableUrls = database.bookDao()::openableUrls,
                now = { NOW },
            ) else null,
            now = { NOW },
            inTransaction = { work -> database.withTransaction { work() } },
        )
    }

    /** A port nothing is listening on, for a server that is simply not there. */
    private val deadPort: Int by lazy {
        java.net.ServerSocket(0).use { it.localPort }
    }

    private suspend fun connect(
        cursor: Long = 0,
        deviceId: String? = null,
        baseUrl: String = "http://127.0.0.1:${server.port}",
        stableAccountId: String? = null,
        database: LiseurDatabase = db,
    ) {
        database.remoteServerDao().upsert(
            RemoteServer(
                kind = ServerKind.LISEUR_SYNC,
                baseUrl = baseUrl,
                username = "ada",
                passwordCipher = null,
                apiKeyCipher = null,
                accountId = deviceId,
                userId = null,
                koboTokenCipher = null,
                canDownload = true,
                addedAt = NOW,
                catalogSyncedAt = null,
                positionSyncedAt = null,
                syncToken = null,
                liseurTokenCipher = CredentialCipher.encrypt("device-secret"),
                liseurAccountId = stableAccountId,
                syncCursorSeq = cursor,
            ),
        )
    }

    /** The server is about to be asked what it calls this book. */
    private fun resolved(workId: String = "w-1") = server.enqueue(
        MockResponse(
            code = 200,
            body = """{"work_id":"$workId","confidence":"high","created":false}""",
        ),
    )

    /**
     * The server no longer holds the work a batch item named.
     *
     * [field] is `op_id` or `session_id` — which item of the batch
     * blamed the deleted work.
     */
    private fun unknownWork(field: String, itemId: String, workId: String) = server.enqueue(
        MockResponse(
            code = 400,
            body = """{"error":"unknown work","code":"unknown_work",
                "work_id":"$workId","$field":"$itemId"}
            """.trimIndent(),
        ),
    )

    private fun unknownEdition(field: String, itemId: String, workId: String) = server.enqueue(
        MockResponse(
            code = 400,
            body = """{"error":"unknown edition for work","code":"unknown_edition",
                "work_id":"$workId","$field":"$itemId"}
            """.trimIndent(),
        ),
    )

    /** The one-off "where does this book stand" for a fresh name. */
    private fun seeded() = server.enqueue(json("""{"ops":[]}"""))

    /**
     * The server names a whole shelf in one request.
     *
     * A catalog book is named through `POST /v1/books/resolve` before
     * the per-book pass runs, so a run over four catalog books spends
     * one request rather than four (liseur-sync ADR-0035).
     */
    private fun namedTogether(vararg names: Pair<String, String>) = server.enqueue(
        json(
            names.joinToString(",", prefix = """{"results":[""", postfix = "]}") { (bookId, workId) ->
                """{"book_id":"$bookId","work_id":"$workId","confidence":"high","created":false}"""
            },
        ),
    )

    /** The server takes every op of the request, naming each back. */
    private fun applied(request: RecordedRequest): MockResponse {
        val ops = JSONObject(request.body!!.utf8()).getJSONArray("ops")
        val results = (0 until ops.length()).joinToString(",") {
            """{"op_id":"${ops.getJSONObject(it).getString("op_id")}","status":"applied"}"""
        }
        return json("""{"results":[$results]}""")
    }

    /** The server takes the op — naming it back, as it must. */
    private fun accepted(workId: String = "w-1", revision: Long = 1) = server.enqueue(
        json(
            """{"results":[{"op_id":"${SyncOps.opIdFor("device-a", workId, revision)}",
                "status":"applied"}]}
            """.trimIndent(),
        ),
    )

    private fun metadataSync() = LiseurSyncMetadataOverrides(
        servers = db.remoteServerDao(),
        identities = db.workIdentityDao(),
        books = db.bookDao(),
        overrides = db.bookMetadataOverrideDao(),
        repository = BookMetadataOverrideRepository(
            db.bookDao(), db.bookMetadataOverrideDao(), file.parentFile!!,
            inTransaction = { block -> db.withTransaction { block() } },
        ),
        inTransaction = { block -> db.withTransaction { block() } },
        writerId = { "test-device" },
    )

    @Test
    fun `a page turn in a downloaded book only checks changes and sends progress`() = runTest {
        connect()
        val book = "liseur-sync:book-1"
        db.bookDao().upsert(local().copy(url = book, remoteUuid = "book-1", downloadState = DownloadState.DOWNLOADED))
        alias(bookUrl = book, sourceSent = true)
        db.workIdentityDao().markAnnotationsReconciled(book, peer(), NOW)
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val cache = Room.inMemoryDatabaseBuilder(context, TranslationCacheDatabase::class.java).build()
        try {
            val store = SavedTranslations(cache, present = { it }, scope = backgroundScope)
            val client = sync(
                withAnnotations = true, withEvaluations = true,
                metadataOverrides = metadataSync(), translations = store,
            )
            val coordinator = PositionSyncCoordinator(client)
            db.readingProgressDao().recordLocal(book, LOCATOR, 0.4, null, "reading", NOW)
            server.enqueue(json("""{"ops":[],"high_water":4}"""))
            accepted()
            server.enqueue(json("""{"ops":[]}"""))
            accepted(revision = 2)
            server.enqueue(json("""{"annotations":[],"high_water":7}"""))
            server.enqueue(json("""{"fields":[]}"""))
            server.enqueue(json("""{"fields":[]}"""))
            server.enqueue(json("""{"translations":[],"has_more":false}"""))

            assertEquals(SyncOutcome.Success, coordinator.request(SyncScope.Book(book, BookSyncMode.PROGRESS)))
            assertEquals(listOf("/v1/changes", "/v1/ops"), requests().map { it.target.substringBefore('?') })
            assertEquals(1L, db.syncPeerStateDao().get(book, peer())?.ackedRevision)
            assertEquals(4L, db.remoteServerDao().get()!!.syncCursorSeq)
            assertNull(db.remoteServerDao().get()!!.positionSyncedAt)

            db.readingProgressDao().recordLocal(book, LOCATOR, 0.5, null, "reading", NOW + 1)
            assertEquals(SyncOutcome.Success, coordinator.request(SyncScope.Book(book, BookSyncMode.AUTOMATIC)))
            assertEquals(
                listOf(
                    "/v1/changes", "/v1/ops", "/v1/annotations/changes",
                    "/v1/works/w-1/evaluation", "/v1/works/w-1/metadata", "/v1/works/w-1/translations",
                ),
                requests().drop(2).map { it.target.substringBefore('?') },
            )
        } finally {
            cache.close()
        }
    }

    @Test
    fun `full sync makes a private correction searchable before the book is opened or downloaded`() = runTest {
        connect()
        val url = "liseur-sync:book-1"
        val book = local().copy(
            url = url, remoteUuid = "book-1", localUri = null, lastOpenedAt = null,
            downloadState = DownloadState.REMOTE, title = "Solitude", catalogTitle = "Solitude",
            author = "Unknown", catalogAuthor = "Unknown",
        )
        db.bookDao().upsert(book)
        namedTogether("book-1" to "w-1")
        seeded()
        server.enqueue(json("""{"ops":[],"has_more":false,"high_water":0}"""))
        server.enqueue(json("""{"heads":{"w-1":{"author":"edit-1","title":"edit-2"}}}"""))
        server.enqueue(json("""{"fields":[{"field":"author","value":"García Márquez"},{"field":"title","value":""}]}"""))

        assertEquals(SyncOutcome.Success, sync(metadataOverrides = metadataSync()).syncAll(null))

        val shelf = db.bookDao().allOnce()
        val updated = shelf.single()
        assertNull(updated.lastOpenedAt)
        assertNull(updated.openableUrl)
        assertEquals("", updated.userTitle)
        assertEquals("Solitude", updated.title)
        assertEquals("Unknown", updated.stableAuthor)
        assertEquals(listOf(updated), searchLibrary("garcia solitude", shelf))
        val savedBlank = updated.copy(title = "")
        assertEquals(listOf(savedBlank), searchLibrary("solitude", listOf(savedBlank)))
        assertTrue(searchLibrary("unknown", shelf).isEmpty())
        assertTrue(requests().any { it.target == "/v1/works/w-1/metadata" })
    }

    @Test
    fun `a fresh device names its whole catalog in one run and asks once where it stands`() =
        runTest {
            // The shelf arriving in batches is what made a refresh
            // reshuffle it. Every book here came from the server's own
            // catalog, so naming one costs a request and nothing else —
            // there is no file to open — and there is no reason to
            // ration them.
            connect()
            val catalog = (1..4).map { "liseur-sync:book-$it" }
            catalog.forEachIndexed { index, url ->
                db.bookDao().upsert(
                    local().copy(
                        url = url,
                        title = "Book ${index + 1}",
                        localUri = null,
                        lastOpenedAt = null,
                    ),
                )
            }
            namedTogether(*catalog.indices.map { "book-${it + 1}" to "w-${it + 1}" }.toTypedArray())
            // One answer for the lot, rather than one question per book.
            server.enqueue(
                json(
                    """{"ops":[
                        {"op_id":"h-1","work_id":"w-1","seq":1,"progression":0.1,
                         "client_ts":"${SyncOps.formatTime(NOW - 4_000)}"},
                        {"op_id":"h-3","work_id":"w-3","seq":3,"progression":0.9,
                         "client_ts":"${SyncOps.formatTime(NOW - 1_000)}"}
                    ],"snapshot_seq":3}
                    """.trimIndent(),
                ),
            )
            server.enqueue(json("""{"ops":[],"has_more":false,"high_water":3}"""))

            assertEquals(SyncOutcome.Success, sync().syncAll(null))

            // Every book named, in the one run.
            catalog.forEach {
                assertNotNull(db.workIdentityDao().alias(it, peer())?.workId)
            }
            // And named together: four catalog books, one request, no
            // book asked about on its own afterwards.
            assertEquals(1, requests().count { it.target == "/v1/books/resolve" })
            assertTrue(requests().none { it.target.endsWith("/resolve") && it.target != "/v1/books/resolve" })
            assertEquals(1, requests().count { it.target.startsWith("/v1/heads") })
            assertTrue(requests().none { it.target.contains("/positions") })
            // And every one of them told where it stands, including the
            // books the server had never heard of.
            catalog.forEach {
                assertTrue(db.workIdentityDao().alias(it, peer())!!.seeded)
            }
            assertEquals(0.1, db.readingProgressDao().get("liseur-sync:book-1")!!.totalProgression!!, 1e-9)
            assertEquals(0.9, db.readingProgressDao().get("liseur-sync:book-3")!!.totalProgression!!, 1e-9)
            assertNull(db.readingProgressDao().get("liseur-sync:book-2")?.totalProgression)
        }

    @Test
    fun `history imported in one run keeps the order it was read in`() = runTest {
        connect()
        // Two books read a minute and a half apart on another device,
        // both arriving here in the same batch.
        val catalog = listOf("liseur-sync:book-a", "liseur-sync:book-b")
        catalog.forEach { url ->
            db.bookDao().upsert(local().copy(url = url, title = url, localUri = null, lastOpenedAt = null))
        }
        namedTogether("book-a" to "w-1", "book-b" to "w-2")
        server.enqueue(
            json(
                """{"ops":[
                    {"op_id":"h-1","work_id":"w-1","seq":1,"progression":0.1,
                     "client_ts":"${SyncOps.formatTime(NOW - 90_000)}"},                    {"op_id":"h-2","work_id":"w-2","seq":2,"progression":0.2,
                     "client_ts":"${SyncOps.formatTime(NOW - 1_000)}"}
                ],"snapshot_seq":2}
                """.trimIndent(),
            ),
        )
        server.enqueue(json("""{"ops":[],"has_more":false,"high_water":2}"""))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val readAt = db.readingProgressDao().readAtOnce().associate { it.bookUrl to it.readAt }
        val whenRead = mapOf("w-1" to NOW - 90_000, "w-2" to NOW - 1_000)
        catalog.forEach { url ->
            val workId = db.workIdentityDao().alias(url, peer())!!.workId
            assertEquals(whenRead.getValue(workId), readAt.getValue(url))
        }
        // Not, as it used to be, the moment this device happened to hear
        // about either of them.
        assertTrue(readAt.values.none { it == NOW })
    }

    @Test
    fun `a run that could not name everything asks for another one`() = runTest {
        connect()
        // Local files, which are the ones a run rations: naming each
        // means reading it off the disk to hash it. More of them than
        // any sensible budget, so the run has to leave some over.
        val urls = (1..200).map { "content://sd/book-$it.epub" }
        urls.forEach { url ->
            db.bookDao().upsert(local().copy(url = url, title = url, lastOpenedAt = null))
        }
        var named = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.target.startsWith("/v1/works/resolve") ->
                    json("""{"work_id":"w-${named++}","confidence":"high","created":true}""")
                request.target.startsWith("/v1/heads") -> json("""{"ops":[],"snapshot_seq":0}""")
                else -> json("""{"ops":[],"has_more":false,"high_water":0}""")
            }
        }

        // Nothing went wrong, and there are still books with no name.
        assertEquals(SyncOutcome.Incomplete, sync().syncAll(null))

        val got = urls.count { db.workIdentityDao().alias(it, peer()) != null }
        assertTrue(got > 0)
        assertTrue(got < urls.size)
    }

    @Test
    fun `books left waiting to be told where they stand ask for another run`() = runTest {
        connect()
        // Named already, but never seeded — and a server too old to
        // answer /v1/heads, so they have to be asked one at a time and
        // the run cannot get through them all. The delta pull will not
        // rescue them: its cursor passed those answers long ago.
        val urls = (1..60).map { "liseur-sync:book-$it" }
        urls.forEachIndexed { index, url ->
            db.bookDao().upsert(local().copy(url = url, title = url, localUri = null))
            alias(workId = "w-$index", seeded = false, bookUrl = url)
        }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.target.startsWith("/v1/heads") ->
                    MockResponse.Builder().code(404).body("""{"error":"unknown"}""").build()
                request.target.contains("/positions") -> json("""{"ops":[]}""")
                else -> json("""{"ops":[],"has_more":false,"high_water":0}""")
            }
        }

        assertEquals(SyncOutcome.Incomplete, sync().syncAll(null))

        val seeded = urls.count { db.workIdentityDao().alias(it, peer())!!.seeded }
        assertTrue(seeded > 0)
        assertTrue(seeded < urls.size)
    }

    @Test
    fun `one book the server will never accept does not strand the rest`() = runTest {
        connect()
        // A stale entry among many. Nothing is going to come of asking
        // about it again, but the books behind it still have no name,
        // and a refusal that ends the whole bootstrap is how they stay
        // that way.
        val urls = (1..60).map { "liseur-sync:book-$it" }
        urls.forEachIndexed { index, url ->
            db.bookDao().upsert(local().copy(url = url, title = url, localUri = null))
            alias(workId = "w-$index", seeded = false, bookUrl = url)
        }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.target.startsWith("/v1/heads") ->
                    MockResponse.Builder().code(404).body("""{"error":"unknown"}""").build()
                request.target.contains("/works/w-0/") ->
                    MockResponse.Builder().code(404).body("""{"error":"unknown_work"}""").build()
                request.target.contains("/positions") -> json("""{"ops":[]}""")
                else -> json("""{"ops":[],"has_more":false,"high_water":0}""")
            }
        }

        assertEquals(SyncOutcome.Incomplete, sync().syncAll(null))

        assertTrue(urls.any { db.workIdentityDao().alias(it, peer())!!.seeded })
    }

    @Test
    fun `a refusal that might pass later stays a failure`() = runTest {
        connect()
        // The same shape as the run above, but with a refusal a retry
        // could get past. That retry will pick the shortfall up along
        // with everything else, so the run has to keep saying it
        // failed rather than quietly asking to be carried on instead.
        val urls = (1..60).map { "liseur-sync:book-$it" }
        urls.forEachIndexed { index, url ->
            db.bookDao().upsert(local().copy(url = url, title = url, localUri = null))
            alias(workId = "w-$index", seeded = false, bookUrl = url)
        }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.target.startsWith("/v1/heads") ->
                    MockResponse.Builder().code(404).body("""{"error":"unknown"}""").build()
                request.target.contains("/works/w-0/") ->
                    MockResponse.Builder().code(503).body("""{"error":"busy"}""").build()
                request.target.contains("/positions") -> json("""{"ops":[]}""")
                else -> json("""{"ops":[],"has_more":false,"high_water":0}""")
            }
        }

        assertEquals(SyncOutcome.Failure(SyncFailure.ServerError(503)), sync().syncAll(null))
    }

    @Test
    fun `a book the server cannot tell apart is only ever asked about once`() = runTest {
        connect()
        // More books than a run will hash, every one of which the
        // server matches to two works. Raising those questions is
        // getting somewhere the first time. Raising the same ones again
        // is not, and if it counted the run would keep asking to be
        // carried on for as long as the phone was on, without the book
        // left over ever being reached.
        val urls = (1..30).map { "content://sd/muddle-$it.epub" }
        urls.forEach { url ->
            db.bookDao().upsert(local().copy(url = url, title = url, lastOpenedAt = null))
        }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.target.contains("/resolve") ->
                    MockResponse.Builder().code(409)
                        .body("""{"error":"ambiguous","works":["w-1","w-2"]}""").build()
                request.target.startsWith("/v1/heads") -> json("""{"ops":[],"snapshot_seq":0}""")
                else -> json("""{"ops":[],"has_more":false,"high_water":0}""")
            }
        }

        assertEquals(SyncOutcome.Incomplete, sync().syncAll(null))
        val raised = db.workIdentityDao().ambiguityCount(peer())
        assertTrue(raised > 0)
        assertTrue(raised < urls.size)

        // The books left over are reached by the run that follows,
        // because a question already on file goes to the back of the
        // queue rather than being asked again ahead of them.
        assertEquals(SyncOutcome.Incomplete, sync().syncAll(null))
        assertEquals(urls.size, db.workIdentityDao().ambiguityCount(peer()))

        // Nothing new to say, so nothing to carry on for — even though
        // there are still books with no name.
        assertEquals(SyncOutcome.Success, sync().syncAll(null))
        assertEquals(urls.size, db.workIdentityDao().ambiguityCount(peer()))
    }

    @Test
    fun `paying a book's outstanding debt to the server counts as getting somewhere`() = runTest {
        connect()
        // Books whose questions are already on file, so re-asking them
        // is not progress, and enough of them to use up the run.
        val muddled = (1..30).map { "content://sd/muddle-$it.epub" }
        muddled.forEach { url ->
            db.bookDao().upsert(local().copy(url = url, title = url, lastOpenedAt = null))
            db.workIdentityDao().upsert(
                com.chmouel.liseur.data.db.WorkAmbiguity(
                    bookUrl = url,
                    peerId = peer(),
                    workIds = "w-1\nw-2",
                    noticedAt = NOW,
                ),
            )
        }
        // And one named book that still owes the server its catalog id,
        // which one request settles for good.
        val owing = "liseur-sync:owing"
        db.bookDao().upsert(local().copy(url = owing, title = owing, localUri = null))
        alias(workId = "w-9", bookUrl = owing)
        db.workIdentityDao().upsert(
            db.workIdentityDao().alias(owing, peer())!!.copy(sourceSent = false),
        )
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.target.contains("/books/") && request.target.endsWith("/resolve") ->
                    json("""{"work_id":"w-9","confidence":"high","created":false}""")
                request.target.contains("/resolve") ->
                    MockResponse.Builder().code(409)
                        .body("""{"error":"ambiguous","works":["w-1","w-2"]}""").build()
                request.target.startsWith("/v1/heads") -> json("""{"ops":[],"snapshot_seq":0}""")
                else -> json("""{"ops":[],"has_more":false,"high_water":0}""")
            }
        }

        // The debt is paid, books are still waiting, so another run is
        // asked for — even though nothing was newly named.
        assertEquals(SyncOutcome.Incomplete, sync().syncAll(null))
        assertTrue(db.workIdentityDao().alias(owing, peer())!!.sourceSent)

        // Paid once. The next run has nothing to show for itself.
        assertEquals(SyncOutcome.Success, sync().syncAll(null))
    }

    @Test
    fun `a question already on file does not starve a book nobody has asked about`() = runTest {
        connect()
        // Enough books the server cannot place to use up a run's whole
        // budget for hashing files, each with its question already
        // filed. Their titles sort first, so before this was fixed the
        // run spent itself re-asking them...
        val muddled = (1..25).map { "content://sd/aaa-$it.epub" }
        muddled.forEach { url ->
            db.bookDao().upsert(local().copy(url = url, title = url, lastOpenedAt = null))
            db.workIdentityDao().upsert(
                com.chmouel.liseur.data.db.WorkAmbiguity(
                    bookUrl = url,
                    peerId = peer(),
                    workIds = "w-1\nw-2",
                    noticedAt = NOW,
                ),
            )
        }
        // ...and the books behind them were never reached at all.
        val unasked = (1..5).map { "content://sd/zzz-$it.epub" }
        unasked.forEach { url ->
            db.bookDao().upsert(local().copy(url = url, title = url, lastOpenedAt = null))
        }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.target.contains("/resolve") ->
                    MockResponse.Builder().code(409)
                        .body("""{"error":"ambiguous","works":["w-1","w-2"]}""").build()
                request.target.startsWith("/v1/heads") -> json("""{"ops":[],"snapshot_seq":0}""")
                else -> json("""{"ops":[],"has_more":false,"high_water":0}""")
            }
        }

        sync().syncAll(null)

        // Every book has now had its question asked, which is only true
        // if the ones nobody had asked about went first.
        assertEquals(
            muddled.size + unasked.size,
            db.workIdentityDao().ambiguityCount(peer()),
        )
    }

    @Test
    fun `a head nobody can read sends the book back to ask for itself`() = runTest {
        connect()
        // Two books named in one run. The account's heads answer holds
        // the newest record per work, and one of them is unreadable —
        // an older op behind it still has a position this device can
        // use, and only the per-book route can see that far back.
        val catalog = (1..2).map { "liseur-sync:book-$it" }
        catalog.forEachIndexed { index, url ->
            db.bookDao().upsert(
                local().copy(
                    url = url,
                    title = "Book ${index + 1}",
                    localUri = null,
                    lastOpenedAt = null,
                ),
            )
        }
        namedTogether(*catalog.indices.map { "book-${it + 1}" to "w-${it + 1}" }.toTypedArray())
        server.enqueue(
            json(
                """{"ops":[
                    {"op_id":"h-1","work_id":"w-1","seq":1,"progression":0.1,
                     "client_ts":"${SyncOps.formatTime(NOW - 4_000)}"},
                    {"op_id":"h-2","work_id":"w-2","seq":9,"progression":null,
                     "client_ts":"${SyncOps.formatTime(NOW - 1_000)}"}
                ],"snapshot_seq":9}
                """.trimIndent(),
            ),
        )
        server.enqueue(
            json(
                """{"ops":[
                    {"op_id":"o-2","work_id":"w-2","seq":8,"progression":0.5,
                     "client_ts":"${SyncOps.formatTime(NOW - 2_000)}"}
                ]}
                """.trimIndent(),
            ),
        )
        server.enqueue(json("""{"ops":[],"has_more":false,"high_water":9}"""))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        // The readable head landed from the batch, and the unreadable
        // one sent its book to the window behind it rather than being
        // sealed over with an empty answer.
        assertEquals(0.1, db.readingProgressDao().get("liseur-sync:book-1")!!.totalProgression!!, 1e-9)
        assertEquals(0.5, db.readingProgressDao().get("liseur-sync:book-2")!!.totalProgression!!, 1e-9)
        assertTrue(requests().any { it.target.startsWith("/v1/works/w-2/positions") })
        assertTrue(requests().none { it.target.startsWith("/v1/works/w-1/positions") })
        catalog.forEach { assertTrue(db.workIdentityDao().alias(it, peer())!!.seeded) }
    }

    @Test
    fun `a name too weak to use is a question already asked`() = runTest {
        connect()
        // Books the server named but was not sure enough of to use, so
        // each is a question waiting on the reader. Asking again could
        // settle one — another device may have named it since — but not
        // ahead of a book nobody has asked about at all.
        val weak = (1..25).map { "content://sd/aaa-$it.epub" }
        weak.forEachIndexed { index, url ->
            db.bookDao().upsert(local().copy(url = url, title = url, lastOpenedAt = null))
            alias(
                workId = "w-weak-$index",
                bookUrl = url,
                confidence = "low",
                confirmed = false,
                seeded = true,
            )
        }
        val unasked = (1..5).map { "content://sd/zzz-$it.epub" }
        unasked.forEach { url ->
            db.bookDao().upsert(local().copy(url = url, title = url, lastOpenedAt = null))
        }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.target.contains("/resolve") ->
                    json("""{"work_id":"w-new","confidence":"low","created":true}""")
                request.target.startsWith("/v1/heads") -> json("""{"ops":[],"snapshot_seq":0}""")
                else -> json("""{"ops":[],"has_more":false,"high_water":0}""")
            }
        }

        sync().syncAll(null)

        // The books nobody had asked about were reached, which is only
        // true if the weak names went behind them.
        unasked.forEach { assertNotNull(db.workIdentityDao().alias(it, peer())) }
    }

    @Test
    fun `a run with nothing left to name is simply done`() = runTest {
        connect()
        db.bookDao().upsert(local())
        alias()
        server.enqueue(json("""{"ops":[],"has_more":false,"high_water":0}"""))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))
    }

    private suspend fun alias(
        workId: String = "w-1",
        seeded: Boolean = true,
        confidence: String = "high",
        deviceId: String? = null,
        bookUrl: String = LOCAL,
        editionSha: String? = null,
        confirmed: Boolean = true,
        peerId: String = peer(deviceId),
        database: LiseurDatabase = db,
        sourceSent: Boolean = false,
    ) =
        database.workIdentityDao().upsert(
            com.chmouel.liseur.data.db.WorkAlias(
                bookUrl = bookUrl,
                peerId = peerId,
                workId = workId,
                confidence = confidence,
                confirmed = confirmed,
                seeded = seeded,
                sourceSent = sourceSent,
                editionSha = editionSha,
                resolvedAt = NOW,
            ),
        )

    private fun op(
        seq: Long,
        progression: Double,
        deviceId: String? = null,
        locatorJson: String? = null,
        editionSha: String? = null,
        clientTs: Long = NOW,
        coverage: String? = null,
    ): String {
        val device = deviceId?.let { ""","device_id":"$it"""" } ?: ""
        val locator = locatorJson?.let { ""","locator":$it""" } ?: ""
        val edition = editionSha?.let { ""","edition_sha":"$it"""" } ?: ""
        val narrative = coverage?.let { ""","coverage":"$it"""" } ?: ""
        return """{"op_id":"o-$seq","work_id":"w-1","seq":$seq,
            "progression":$progression,
            "client_ts":"${SyncOps.formatTime(clientTs)}"$device$locator$edition$narrative}
        """.trimIndent()
    }

    /** A status act, as a device that said something outright sends it. */
    private fun statusOp(
        seq: Long,
        progression: Double,
        status: String = "finished",
        deviceId: String? = null,
        clientTs: Long = NOW,
    ): String {
        val device = deviceId?.let { ""","device_id":"$it"""" } ?: ""
        return """{"op_id":"s-$seq","work_id":"w-1","seq":$seq,
            "progression":$progression,
            "client_ts":"${SyncOps.formatTime(clientTs)}",
            "kind":"status","reading_status":"$status"$device}
        """.trimIndent()
    }

    /**
     * Answers the feed with [page] and takes whatever the run sends,
     * naming each op back as the server must.
     */
    private fun opsAndChanges(
        page: String = """{"ops":[],"high_water":0}""",
        ops: (JSONObject) -> Unit = {},
    ) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            if (!request.target.startsWith("/v1/ops")) {
                return json(if (request.target.startsWith("/v1/changes")) page else """{"ops":[]}""")
            }
            val sent = JSONObject(request.body!!.utf8()).getJSONArray("ops")
            for (index in 0 until sent.length()) ops(sent.getJSONObject(index))
            return applied(request)
        }
    }

    private fun json(body: String) = MockResponse(code = 200, body = body)

    /** A record with a sequence number and no position anyone can use. */
    private fun spoiled(seq: Long): String =
        """{"op_id":"o-$seq","work_id":"w-1","seq":$seq,
            "progression":null,
            "client_ts":"${SyncOps.formatTime(NOW)}"}
        """.trimIndent()

    private fun exactLocator(highlight: String, progression: Double = 0.8): String = JSONObject()
        .put("href", "/c1.xhtml")
        .put("type", "application/xhtml+xml")
        .put(
            "locations",
            JSONObject()
                .put("progression", progression)
                .put("totalProgression", progression)
                .put("cssSelector", "#p1")
                .put("liseurAnchor", 1),
        )
        .put("text", JSONObject().put("highlight", highlight))
        .toString()

    /** What the web reader can say: a resource and how far into it. */
    private fun resourceLocator(
        href: String = "/chapter-9.xhtml",
        progression: Double = 0.74,
        totalProgression: Double = 0.31,
    ): String = JSONObject()
        .put("href", href)
        .put("type", "application/xhtml+xml")
        .put(
            "locations",
            JSONObject()
                .put("progression", progression)
                .put("totalProgression", totalProgression),
        )
        .toString()

    /** Every request the server has seen, including earlier runs'. */
    private fun requests(): List<RecordedRequest> {
        while (seen.size < server.requestCount) seen += server.takeRequest()
        return seen.toList()
    }

    private val seen = mutableListOf<RecordedRequest>()

    private suspend fun closedSession(from: Double, to: Double, bookUrl: String = LOCAL): Long {
        val dao = db.readingSessionDao()
        val id = dao.insert(
            com.chmouel.liseur.data.db.ReadingSession(
                bookUrl = bookUrl,
                startedAt = NOW,
                lastCheckpointAt = NOW,
            ),
        )
        dao.checkpoint(id, totalMs = 0, atMillis = NOW, progression = from)
        dao.finish(id, totalMs = 60_000, atMillis = NOW + 60_000, progression = to)
        return id
    }

    private fun peer(deviceId: String? = null) =
        "liseursync|http://127.0.0.1:${server.port}|${deviceId ?: "ada"}"

    private fun local() = Book(
        url = LOCAL,
        title = "A Memory Called Empire",
        author = "Arkady Martine",
        coverPath = null,
        source = null,
        addedAt = NOW,
        lastOpenedAt = NOW,
        localUri = file.toURI().toString(),
        fileModifiedAt = NOW,
    )

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val LOCAL = "content://sd/book.epub"
        const val LOCAL2 = "content://sd/other.epub"
        const val LOCAL3 = "content://sd/third.epub"
        const val LOCATOR = """{"href":"/c1.xhtml"}"""
    }
}
