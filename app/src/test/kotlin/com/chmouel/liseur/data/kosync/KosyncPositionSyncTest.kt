package com.chmouel.liseur.data.kosync

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.calibre.CredentialCipher
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.KosyncPeer
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.db.recordLocal
import com.chmouel.liseur.data.library.BookFingerprintStore
import com.chmouel.liseur.data.library.FinishedState
import com.chmouel.liseur.data.remote.BookSyncMode
import com.chmouel.liseur.data.remote.DeviceIdentity
import com.chmouel.liseur.data.remote.PreviewOutcome
import com.chmouel.liseur.data.remote.RemoteHttp
import com.chmouel.liseur.data.remote.RemoteResult
import com.chmouel.liseur.data.remote.ResolveOutcome
import com.chmouel.liseur.data.remote.ServerKind
import com.chmouel.liseur.data.remote.SetupFailure
import com.chmouel.liseur.data.remote.SyncFailure
import com.chmouel.liseur.data.remote.SyncOutcome
import java.io.File
import java.net.InetAddress
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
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
 * Keeping a reader's place in step with a KOReader kosync server.
 *
 * kosync names a book by KOReader's partial MD5 of its bytes and speaks
 * only in percentages, so the tests watch two things above all: the
 * document addressed on the wire is the file's hash, and every decision
 * about whose position wins goes through the one shared merge.
 */
@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class KosyncPositionSyncTest {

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

    // -- Whose server it is ------------------------------------------------

    /**
     * A saved pairing is not permission to sync. An account switch
     * interrupted halfway, a crash, or a database restored onto a phone
     * that never made the pairing all leave a row behind, and a server
     * that carries positions itself must not have a second, invisible
     * source disagreeing with it.
     */
    @Test
    fun `a pairing stays quiet under a server that carries positions itself`() = runTest {
        for (kind in listOf(ServerKind.CALIBRE, ServerKind.KOMGA, ServerKind.LISEUR_SYNC)) {
            pair()
            db.bookDao().upsert(book())

            val outcome = sync(connectedKind = kind).syncAll(null)

            assertEquals(SyncOutcome.NotApplicable, outcome)
            assertEquals("$kind must not be spoken to", 0, server.requestCount)
        }
    }

    @Test
    fun `a pairing with nothing connected stays quiet`() = runTest {
        pair()
        db.bookDao().upsert(book())

        assertEquals(SyncOutcome.NotApplicable, sync(connectedKind = null).syncAll(null))
        assertEquals(0, server.requestCount)
    }

    /**
     * Switching to Drive retires the Custom row and keeps the pairing, so
     * the book is left without its server's name for it and Drive has no
     * position to disagree with: the pairing goes on speaking.
     */
    @Test
    fun `a pairing kept by a switch to Drive keeps syncing`() = runTest {
        pair()
        db.bookDao().upsert(book(remoteUuid = null))
        server.enqueue(progress(0.6))

        val kept = sync(connectedKind = null, librarySyncActive = true)
        assertEquals("http://127.0.0.1:${server.port}", kept.dialledAddress())
        assertEquals(SyncOutcome.Success, kept.syncAll(null))

        assertEquals(0.6, db.readingProgressDao().get(BOOK)?.totalProgression ?: 0.0, 0.0001)
    }

    /**
     * The same row with nothing active behind it is a pairing stranded
     * by an account switch, a crash, or a restore: it stays quiet.
     */
    @Test
    fun `a pairing stranded without a backend stays quiet`() = runTest {
        pair()
        db.bookDao().upsert(book(remoteUuid = null))

        assertEquals(SyncOutcome.NotApplicable, sync(connectedKind = null).syncAll(null))
        assertEquals(0, server.requestCount)
    }

    /**
     * Not just the run: the answers the reader is shown come from the
     * same test, so an ineligible pairing reports no position rather
     * than one it has no business fetching.
     */
    @Test
    fun `an ineligible pairing offers no preview and syncs no book`() = runTest {
        pair()
        db.bookDao().upsert(book())
        val komga = sync(connectedKind = ServerKind.KOMGA)

        assertEquals(false, komga.canSync(BOOK))
        assertEquals(PreviewOutcome.NotSynced, komga.previewBook(BOOK))
        assertNull(komga.identity())
        assertEquals(0, server.requestCount)
    }

    /**
     * The address the local network guard judges comes from the same
     * test the run opens with, so a pairing left behind by an account
     * switch names no address to be blocked on — and a blocked phone
     * cannot turn a run that was going to do nothing into a failure.
     */
    @Test
    fun `a stranded pairing names no address to dial`() = runTest {
        pair(baseUrl = "http://192.168.1.20:8081")

        assertNull(sync(connectedKind = ServerKind.KOMGA).dialledAddress())
        assertNull(sync(connectedKind = null).dialledAddress())
        assertEquals("http://192.168.1.20:8081", sync().dialledAddress())
        assertEquals(0, server.requestCount)
    }

    // -- Which books a pairing speaks about ---------------------------------

    /**
     * A Custom connection may have a sync address and no catalog, and
     * then there is nothing for `remote_uuid` to point at. Changing the
     * predicate alone could not fix that: the run starts from
     * `allRemote()`, whose query is `WHERE remote_uuid IS NOT NULL`, so
     * a sideloaded book is gone before any predicate sees it.
     */
    @Test
    fun `a pairing with no catalog behind it speaks about the books on the device`() = runTest {
        pair()
        db.bookDao().upsert(
            book(url = "file:///shelf/dune.epub", remoteUuid = null),
        )
        server.enqueue(MockResponse(code = 200, body = """{"document":"d","progress":"0.5","percentage":0.5,"device":"other","timestamp":9}"""))

        val outcome = sync(connectedKind = ServerKind.CUSTOM, catalogUrl = null)
            .syncAll(null)

        assertTrue("a sideloaded book was never asked about: $outcome", server.requestCount > 0)
    }

    @Test
    fun `a pairing with a catalog leaves a sideloaded book alone`() = runTest {
        // The bounded set is the point: a phone may hold thousands of
        // local books, and a catalog connection has a smaller, precise
        // answer to give.
        pair()
        db.bookDao().upsert(book(url = "file:///shelf/dune.epub", remoteUuid = null))

        sync(connectedKind = ServerKind.CUSTOM).syncAll(null)

        assertEquals(0, server.requestCount)
    }

    // -- The credential ----------------------------------------------------

    @Test
    fun `the auth key is the hex MD5 of the password, as KOReader derives it`() {
        // md5("secret") — a fixed vector, not a computed one.
        assertEquals("5ebe2294ecd0e0f08eab7690d2a6ee69", KosyncCredentials.keyFor("secret"))
    }

    // -- The wire ----------------------------------------------------------

    @Test
    fun `every endpoint asks for the v1 API, as the reference server requires`() = runTest {
        // koreader-sync-server answers 412 to any request without it.
        val client = KosyncClient()
        val root = "http://127.0.0.1:${server.port}"
        val credentials = KosyncCredentials("ada", KosyncCredentials.keyFor("pw"))
        val document = "a".repeat(32)
        repeat(4) { server.enqueue(json("{}")) }

        client.authorize(root, credentials)
        client.register(root, "ada", "pw")
        client.getProgress(root, credentials, document)
        client.putProgress(root, credentials, document, 0.4, null, "Test Phone", "dev-1", NOW)

        val sent = requests()
        assertEquals(4, sent.size)
        sent.forEach {
            assertEquals("application/vnd.koreader.v1+json", it.headers["Accept"])
        }
    }

    @Test
    fun `every request carries the kosync auth headers`() = runTest {
        pair()
        db.bookDao().upsert(book())
        server.enqueue(json("{}"))

        sync().syncAll(null)

        val request = requests().single()
        assertEquals("ada", request.headers["x-auth-user"])
        assertEquals(KosyncCredentials.keyFor("pw"), request.headers["x-auth-key"])
    }

    @Test
    fun `a document that is not a hex hash is refused rather than addressed`() = runTest {
        val client = KosyncClient()
        // `..` would resolve in the URL before the server saw it; the
        // rest are not KOReader's partial-MD5 shape: too short, too
        // long, a sha-length value, uppercase.
        for (
            document in listOf(
                "../users/auth",
                "a".repeat(31),
                "a".repeat(33),
                "a".repeat(64),
                "A".repeat(32),
            )
        ) {
            val result = client.getProgress(
                "http://127.0.0.1:${server.port}",
                KosyncCredentials("ada", KosyncCredentials.keyFor("pw")),
                document,
            )
            assertEquals(SyncFailure.Malformed, (result as RemoteResult.Failed).reason)
        }
        assertEquals(0, server.requestCount)
    }

    // -- Redirects ---------------------------------------------------------

    @Test
    fun `a redirect is refused, and the auth headers never reach the other host`() = runTest {
        val elsewhere = MockWebServer()
        elsewhere.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            server.enqueue(
                MockResponse(
                    code = 301,
                    headers = okhttp3.Headers.headersOf(
                        "Location",
                        "http://127.0.0.1:${elsewhere.port}/users/auth",
                    ),
                ),
            )
            val result = KosyncClient().authorize(
                "http://127.0.0.1:${server.port}",
                KosyncCredentials("ada", KosyncCredentials.keyFor("pw")),
            )
            assertEquals(SyncFailure.Malformed, (result as RemoteResult.Failed).reason)
            assertEquals(0, elsewhere.requestCount)
        } finally {
            elsewhere.close()
        }
    }

    @Test
    fun `a redirected registration never carries the password onward`() = runTest {
        val elsewhere = MockWebServer()
        elsewhere.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            // 307 preserves the method and body — exactly the redirect
            // that would replay the raw password if it were followed.
            server.enqueue(
                MockResponse(
                    code = 307,
                    headers = okhttp3.Headers.headersOf(
                        "Location",
                        "http://127.0.0.1:${elsewhere.port}/users/create",
                    ),
                ),
            )
            val result = KosyncClient().register(
                "http://127.0.0.1:${server.port}",
                "ada",
                "raw-pairing-code",
            )
            assertEquals(SyncFailure.Malformed, (result as RemoteResult.Failed).reason)
            assertEquals(0, elsewhere.requestCount)
        } finally {
            elsewhere.close()
        }
    }

    // -- Push --------------------------------------------------------------

    @Test
    fun `reading done here is pushed as a percentage under the file's hash`() = runTest {
        pair()
        db.bookDao().upsert(book())
        record(progression = 0.4)
        server.enqueue(json("{}"))
        server.enqueue(json("""{"document":"x"}"""))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val put = requests().last()
        assertEquals("PUT", put.method)
        assertTrue(put.target.endsWith("/syncs/progress"))
        val sent = JSONObject(put.body!!.utf8())
        val document = requests().first().target.substringAfterLast("/")
        assertEquals(document, sent.getString("document"))
        assertEquals(0.4, sent.getDouble("percentage"), 0.0)
        assertEquals("0.4", sent.getString("progress"))
        assertEquals(NOW / 1000, sent.getLong("timestamp"))
        assertEquals("Test Phone", sent.getString("device"))
        assertEquals("dev-1", sent.getString("device_id"))
        // Settled at the revision that was compared.
        assertEquals(1L, db.syncPeerStateDao().get(BOOK, peerKey())?.ackedRevision)
    }

    @Test
    fun `an exact place is pushed as the CRe XPath KOReader opens`() = runTest {
        pair()
        db.bookDao().upsert(book())
        record(progression = 0.4)
        server.enqueue(json("{}"))
        server.enqueue(json("""{"document":"x"}"""))

        val pointers = KosyncPointerSource { _, _, _ -> XPATH }
        assertEquals(SyncOutcome.Success, sync(pointers = pointers).syncAll(null))

        val sent = JSONObject(requests().last().body!!.utf8())
        assertEquals(XPATH, sent.getString("progress"))
        assertEquals(0.4, sent.getDouble("percentage"), 0.0)
    }

    @Test
    fun `a book with no exact place keeps the percentage`() = runTest {
        pair()
        db.bookDao().upsert(book())
        record(progression = 0.4)
        server.enqueue(json("{}"))
        server.enqueue(json("""{"document":"x"}"""))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        assertEquals("0.4", JSONObject(requests().last().body!!.utf8()).getString("progress"))
    }

    /**
     * Deriving a place is a convenience riding along with the push: a
     * converter that throws must cost the reader nothing.
     */
    @Test
    fun `a conversion that fails still pushes the percentage`() = runTest {
        pair()
        db.bookDao().upsert(book())
        record(progression = 0.4)
        server.enqueue(json("{}"))
        server.enqueue(json("""{"document":"x"}"""))

        val pointers = KosyncPointerSource { _, _, _ -> throw IllegalStateException("boom") }

        assertEquals(SyncOutcome.Success, sync(pointers = pointers).syncAll(null))
        assertEquals("0.4", JSONObject(requests().last().body!!.utf8()).getString("progress"))
    }

    /**
     * The converter the app wires up, against a real archive: the anchor
     * stored by the reader becomes the place KOReader opens, and the
     * `linear="no"` cover still takes DocFragment[1].
     */
    @Test
    fun `the wired converter derives the place from the stored anchor`() = runTest {
        val epub = epub()
        try {
            pair()
            db.bookDao().upsert(book(localUri = epub.toURI().toString()))
            record(progression = 0.4, locator = EXACT_LOCATOR)
            server.enqueue(json("{}"))
            server.enqueue(json("""{"document":"x"}"""))

            val pointers = KosyncProgressPointer(db.bookDao())
            assertEquals(SyncOutcome.Success, sync(pointers = pointers).syncAll(null))

            val sent = JSONObject(requests().last().body!!.utf8())
            assertEquals(XPATH, sent.getString("progress"))
        } finally {
            epub.delete()
        }
    }

    @Test
    fun `a 404 on progress lookup means nothing saved yet and still pushes local reading`() = runTest {
        pair()
        db.bookDao().upsert(book())
        record(progression = 0.4)
        server.enqueue(MockResponse(code = 404, body = "Not Found"))
        server.enqueue(json("""{"message":"Progress updated"}"""))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val sent = requests()
        assertEquals(2, sent.size)
        assertEquals("GET", sent[0].method)
        assertEquals("PUT", sent[1].method)
        assertEquals(0.4, JSONObject(sent[1].body!!.utf8()).getDouble("percentage"), 0.0)
        assertEquals(1L, db.syncPeerStateDao().get(BOOK, peerKey())?.ackedRevision)
    }

    @Test
    fun `an empty lookup is cached for automatic runs and manual sync checks again`() = runTest {
        pair()
        db.bookDao().upsert(book())
        server.enqueue(json("{}"))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))
        assertEquals(1, server.requestCount)
        assertEquals(SyncOutcome.Success, sync().syncAll(null))
        assertEquals(1, server.requestCount)

        server.enqueue(progress(0.3))
        assertEquals(SyncOutcome.Success, sync().syncManually(null))
        assertEquals(2, server.requestCount)
        assertEquals(0.3, db.readingProgressDao().get(BOOK)!!.totalProgression!!, 0.0)
    }

    @Test
    fun `background book sync reuses the miss from opening the book`() = runTest {
        pair()
        db.bookDao().upsert(book())
        server.enqueue(json("{}"))

        assertEquals(SyncOutcome.Success, sync().syncBook(BOOK))
        assertEquals(SyncOutcome.Success, sync().syncBook(BOOK, BookSyncMode.AUTOMATIC))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `automatic previews reuse misses and a manual preview checks again`() = runTest {
        pair()
        db.bookDao().upsert(book())
        server.enqueue(json("{}"))

        assertNull((sync().previewBook(BOOK, forceLookup = false) as PreviewOutcome.Ready).preview.remote)
        assertEquals(PreviewOutcome.NotSynced, sync().previewBook(BOOK, forceLookup = false))
        assertEquals(1, server.requestCount)

        server.enqueue(progress(0.3))
        val manual = sync().previewBook(BOOK) as PreviewOutcome.Ready
        assertEquals(0.3, manual.preview.remote!!, 0.0)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `changing only the status of an unread book can use the miss cache`() = runTest {
        pair()
        db.bookDao().upsert(book())
        val finished = FinishedState(db.bookDao(), db.readingProgressDao())
        finished.setFinished(BOOK, true)
        assertNull(db.readingProgressDao().get(BOOK)!!.totalProgression)
        server.enqueue(json("{}"))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))
        assertEquals(SyncOutcome.Success, sync().syncAll(null))
        assertEquals(1, server.requestCount)
        assertNull(db.syncPeerStateDao().get(BOOK, peerKey()))
    }

    @Test
    fun `a new local position at zero syncs immediately even after a cached miss`() = runTest {
        pair()
        db.bookDao().upsert(book())
        server.enqueue(json("{}"))
        assertEquals(SyncOutcome.Success, sync().syncAll(null))
        record(progression = 0.0)
        server.enqueue(json("{}"))
        server.enqueue(json("{}"))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))
        assertEquals(listOf("GET", "GET", "PUT"), requests().map { it.method })
        assertEquals(0.0, db.syncPeerStateDao().get(BOOK, peerKey())!!.agreedProgression!!, 0.0)
    }

    @Test
    fun `reconnecting the same account gives cached misses a fresh lookup`() = runTest {
        pair()
        db.bookDao().upsert(book())
        server.enqueue(json("{}"))
        assertEquals(SyncOutcome.Success, sync().syncAll(null))
        val original = db.kosyncPeerDao().get()!!

        repository().adopt(ProvedKosyncPairing(original))

        server.enqueue(progress(0.3))
        assertEquals(SyncOutcome.Success, sync().syncAll(null))
        assertEquals(2, server.requestCount)
        assertEquals(0.3, db.readingProgressDao().get(BOOK)!!.totalProgression!!, 0.0)
    }

    @Test
    fun `a 404 on auth still reads as not found`() = runTest {
        server.enqueue(MockResponse(code = 404, body = "Not Found"))

        val result = KosyncClient().authorize(
            "http://127.0.0.1:${server.port}",
            KosyncCredentials("ada", KosyncCredentials.keyFor("pw")),
        )

        assertEquals(SyncFailure.NotFound, (result as RemoteResult.Failed).reason)
    }

    @Test
    fun `an agreed position is not pushed again`() = runTest {
        pair()
        db.bookDao().upsert(book())
        record(progression = 0.4)
        server.enqueue(json("{}"))
        server.enqueue(json("{}"))
        sync().syncAll(null)
        val before = requests().count { it.method == "PUT" }

        // Nothing moved on either side since.
        server.enqueue(progress(0.4))
        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        assertEquals(before, requests().count { it.method == "PUT" })
    }

    // -- Pull --------------------------------------------------------------

    @Test
    fun `a position read elsewhere lands here`() = runTest {
        pair()
        db.bookDao().upsert(book())
        server.enqueue(progress(0.6))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val stored = db.readingProgressDao().get(BOOK)
        assertEquals(0.6, stored?.totalProgression ?: 0.0, 0.0001)
        assertEquals("Reading", stored?.status)
    }

    // -- Conflict ------------------------------------------------------------

    @Test
    fun `both sides moving adopts the further remote position`() = runTest {
        pair()
        db.bookDao().upsert(book())
        record(progression = 0.4)
        server.enqueue(progress(0.9))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        assertEquals(0.9, db.readingProgressDao().get(BOOK)?.totalProgression ?: 0.0, 0.0001)
        val state = db.syncPeerStateDao().get(BOOK, peerKey())
        assertEquals(false, state?.hasPending)
        assertNull(state?.pendingProgression)
        assertTrue(requests().none { it.method == "PUT" })
    }

    @Test
    fun `taking the remote side of a conflict lands it`() = runTest {
        pair()
        db.bookDao().upsert(book())
        record(progression = 0.4)
        server.enqueue(progress(0.9))
        sync().previewBook(BOOK)

        val revision = db.readingProgressDao().get(BOOK)!!.localRevision
        assertEquals(ResolveOutcome.Done, sync().takeRemotePosition(BOOK, revision))
        assertEquals(0.9, db.readingProgressDao().get(BOOK)?.totalProgression ?: 0.0, 0.0001)
        assertEquals(false, db.syncPeerStateDao().get(BOOK, peerKey())?.hasPending)
    }

    @Test
    fun `keeping the local side clears the question and pushes next run`() = runTest {
        pair()
        db.bookDao().upsert(book())
        record(progression = 0.4)
        server.enqueue(progress(0.9))
        sync().previewBook(BOOK)

        assertEquals(ResolveOutcome.Done, sync().keepLocalPosition(BOOK))
        assertEquals(false, db.syncPeerStateDao().get(BOOK, peerKey())?.hasPending)

        // Still dirty, so the next run sends the page that is actually open.
        server.enqueue(json("{}"))
        server.enqueue(json("{}"))
        sync().syncAll(null)
        assertTrue(requests().any { it.method == "PUT" })
    }

    @Test
    fun `keeping the local side is not asked again by a server that has not moved`() = runTest {
        // kosync has no feed, so the next run asks outright and gets the
        // same answer back. With the old agreement still standing both
        // sides read as moved, and the reader is asked the same question
        // on every sync until they happen to turn a page.
        pair()
        db.bookDao().upsert(book())
        record(progression = 0.4)
        server.enqueue(progress(0.9))
        sync().previewBook(BOOK)
        sync().keepLocalPosition(BOOK)
        seen.clear()

        server.enqueue(progress(0.9))
        server.enqueue(json("{}"))
        sync().syncAll(null)

        val put = requests().singleOrNull { it.method == "PUT" }
        assertNotNull(put)
        assertEquals(0.4, JSONObject(put!!.body!!.utf8()).getDouble("percentage"), 0.0001)
        assertEquals(0, db.syncPeerStateDao().countPending(peerKey()))
    }

    // -- Who is spoken about -------------------------------------------------

    @Test
    fun `a book that never came from the catalog server is not asked about`() = runTest {
        pair()
        db.bookDao().upsert(book(url = BOOK, remoteUuid = null))
        record(progression = 0.4)

        assertEquals(SyncOutcome.Success, sync().syncAll(null))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a local book adopted after an upload keeps out of kosync`() = runTest {
        // Adoption writes a remote_uuid onto a book whose url stays
        // local, deliberately — its positions travel natively through
        // liseur-sync, and kosync speaking about it too would have two
        // partners disagreeing over one book.
        pair()
        val local = "content://downloads/adopted.epub"
        db.bookDao().upsert(book(url = local, remoteUuid = "uuid-adopted"))
        db.readingProgressDao().recordLocal(
            bookUrl = local,
            locatorJson = LOCATOR,
            progression = 0.4,
            readingSpeed = null,
            status = "Reading",
            updatedAt = NOW,
        )

        assertEquals(SyncOutcome.Success, sync().syncAll(null))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a book from a saved browse catalog keeps out of kosync`() = runTest {
        pair()
        val browsed = "browse:7:komga:abc"
        db.bookDao().upsert(book(url = browsed, remoteUuid = "abc").copy(browseServerId = 7))
        db.readingProgressDao().recordLocal(
            bookUrl = browsed,
            locatorJson = LOCATOR,
            progression = 0.4,
            readingSpeed = null,
            status = "Reading",
            updatedAt = NOW,
        )

        for (catalogUrl in listOf("https://books.example", null)) {
            val kosync = sync(connectedKind = ServerKind.CUSTOM, catalogUrl = catalogUrl)
            assertEquals(false, kosync.canSync(browsed))
            assertEquals(PreviewOutcome.NotSynced, kosync.previewBook(browsed))
            kosync.syncBook(browsed)
            kosync.syncAll(null)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a book whose file is gone has no name here and is skipped in silence`() = runTest {
        pair()
        db.bookDao().upsert(book(localUri = "file:///nowhere/gone.epub"))
        record(progression = 0.4)

        assertEquals(SyncOutcome.Success, sync().syncAll(null))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `with no partner paired there is nothing to do`() = runTest {
        db.bookDao().upsert(book())
        record(progression = 0.4)
        assertEquals(SyncOutcome.NotApplicable, sync().syncAll(null))
    }

    // -- The account ---------------------------------------------------------

    @Test
    fun `signing into a different kosync account strands the old agreements`() = runTest {
        pair()
        db.bookDao().upsert(book())
        record(progression = 0.4)
        server.enqueue(json("{}"))
        server.enqueue(json("{}"))
        sync().syncAll(null)
        val oldKey = peerKey()

        // Pairing as somebody else goes through the repository's one door.
        server.enqueue(json("""{"authorized":"OK"}"""))
        val outcome = repository().connect(
            url = "http://127.0.0.1:${server.port}",
            username = "grace",
            password = "other",
        )
        assertEquals(KosyncSetupOutcome.Success, outcome)
        assertNull(db.syncPeerStateDao().get(BOOK, oldKey))
        assertEquals("grace", db.kosyncPeerDao().get()?.username)
    }

    @Test
    fun `refused credentials pair nothing`() = runTest {
        server.enqueue(MockResponse(code = 401, body = ""))
        val outcome = repository().connect(
            url = "http://127.0.0.1:${server.port}",
            username = "ada",
            password = "wrong",
        )
        assertTrue(outcome is KosyncSetupOutcome.Failure)
        assertNull(db.kosyncPeerDao().get())
    }

    @Test
    fun `only the derived key is stored, never the password`() = runTest {
        server.enqueue(json("""{"authorized":"OK"}"""))
        repository().connect(
            url = "http://127.0.0.1:${server.port}",
            username = "ada",
            password = "pw",
        )
        val peer = db.kosyncPeerDao().get()!!
        assertEquals(KosyncCredentials.keyFor("pw"), peer.credentials?.key)
        val auth = requests().single()
        assertTrue(auth.target.endsWith("/users/auth"))
    }

    @Test
    fun `registering sends the derived key, then proves it works`() = runTest {
        val (https, client) = httpsServer()
        try {
            https.enqueue(MockResponse(code = 201, body = """{"username":"ada"}"""))
            https.enqueue(json("""{"authorized":"OK"}"""))
            val outcome = repository(client).connect(
                url = "https://localhost:${https.port}",
                username = "ada",
                password = "raw-pairing-code",
                register = true,
            )
            assertEquals(KosyncSetupOutcome.Success, outcome)
            val expectedKey = KosyncCredentials.keyFor("raw-pairing-code")
            val create = https.takeRequest()
            assertTrue(create.target.endsWith("/users/create"))
            assertEquals(
                expectedKey,
                JSONObject(create.body!!.utf8()).getString("password"),
            )
            val auth = https.takeRequest()
            assertEquals(expectedKey, auth.headers["x-auth-key"])
            assertEquals("ada", db.kosyncPeerDao().get()?.username)
        } finally {
            https.close()
        }
    }

    @Test
    fun `registering an existing account reports account exists`() = runTest {
        val (https, client) = httpsServer()
        try {
            for (code in listOf(402, 409)) {
                https.enqueue(MockResponse(code = code, body = """{"message":"Username is already registered."}"""))
                val outcome = repository(client).connect(
                    url = "https://localhost:${https.port}",
                    username = "ada",
                    password = "raw-pairing-code",
                    register = true,
                )
                assertEquals(KosyncSetupOutcome.Failure(SetupFailure.AccountExists), outcome)
            }
            // 402 outside registration stays an unreachable server error, not AccountExists.
            https.enqueue(MockResponse(code = 402))
            val authOutcome = repository(client).connect(
                url = "https://localhost:${https.port}",
                username = "ada",
                password = "raw-pairing-code",
                register = false,
            )
            assertTrue(authOutcome is KosyncSetupOutcome.Failure && authOutcome.reason is SetupFailure.Unreachable)
        } finally {
            https.close()
        }
    }

    @Test
    fun `registering over plain http is refused before the password leaves`() = runTest {
        val outcome = repository().connect(
            url = "http://127.0.0.1:${server.port}",
            username = "ada",
            password = "raw-pairing-code",
            register = true,
        )
        assertEquals(
            KosyncSetupOutcome.Failure(SetupFailure.InsecureTransport),
            outcome,
        )
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a root pasted with a query is stored without it`() = runTest {
        // Endpoints are built by appending, so a query left on the root
        // would produce `…/koreader?x=1/users/auth`, which addresses
        // nothing.
        server.enqueue(json("""{"authorized":"OK"}"""))

        repository().connect(
            url = "http://127.0.0.1:${server.port}/koreader?x=1#top",
            username = "ada",
            password = "pw",
        )

        assertEquals(
            "http://127.0.0.1:${server.port}/koreader",
            db.kosyncPeerDao().get()?.baseUrl,
        )
        assertTrue(requests().single().target.endsWith("/koreader/users/auth"))
    }

    @Test
    fun `an upper case scheme is read as the scheme it is`() = runTest {
        // "Wrong server" is the wrong thing to tell someone who typed
        // HTTP:// and needs to hear why it will not be used.
        val outcome = repository().connect(
            url = "HTTP://sync.example.com",
            username = "ada",
            password = "pw",
        )

        assertEquals(
            KosyncSetupOutcome.Failure(SetupFailure.InsecureTransport),
            outcome,
        )
    }

    @Test
    fun `plain http to a server on the internet is refused`() = runTest {
        // `x-auth-key` is compared as given, so anyone who reads one off
        // the wire can replay it for good. It is the password in every
        // sense that matters, and it goes out on every call rather than
        // only at registration.
        val outcome = repository().connect(
            url = "http://sync.example.com",
            username = "ada",
            password = "pw",
        )

        assertEquals(
            KosyncSetupOutcome.Failure(SetupFailure.InsecureTransport),
            outcome,
        )
    }

    @Test
    fun `plain http to a server in the house still works`() = runTest {
        // Self-hosting is the ordinary case. Plain HTTP across a network
        // the reader controls is their call to make, and refusing it
        // would break most of the sync servers actually in use.
        server.enqueue(json("""{"authorized":"OK"}"""))

        val outcome = repository().connect(
            url = "http://127.0.0.1:${server.port}",
            username = "ada",
            password = "pw",
        )

        assertEquals(KosyncSetupOutcome.Success, outcome)
    }

    @Test
    fun `a root nothing could address is refused before networking`() = runTest {
        // Scheme with no host, a host with a space in it, scheme only:
        // OkHttp would throw on each outside the client's error mapping.
        for (root in listOf("https://", "https://exa mple.com", "http://")) {
            val outcome = repository().connect(root, "ada", "pw")
            assertEquals(KosyncSetupOutcome.Failure(SetupFailure.WrongServer), outcome)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a server that lost the record is sent the position again`() = runTest {
        // Reset, evicted, restored from an older backup: the server
        // answers with nothing for a book it had already agreed a
        // position for. Left alone this device sits on a position the
        // server does not have until the reader happens to turn a page.
        pair()
        db.bookDao().upsert(book())
        record(progression = 0.4)
        server.enqueue(json("{}"))
        server.enqueue(json("{}"))
        sync().syncAll(null)
        seen.clear()
        server.enqueue(json("{}"))
        server.enqueue(json("{}"))

        assertEquals(SyncOutcome.Success, sync().syncAll(null))

        val put = requests().last()
        assertEquals("PUT", put.method)
        assertEquals(0.4, JSONObject(put.body!!.utf8()).getDouble("percentage"), 0.0001)
    }

    @Test
    fun `automatic sync checks again a day after the original miss`() = runTest {
        pair()
        db.bookDao().upsert(book())
        server.enqueue(json("{}"))

        sync().syncAll(null)
        val after = server.requestCount

        sync(clock = { NOW + 23 * 3_600_000L }).syncAll(null)
        assertEquals(after, server.requestCount)

        server.enqueue(json("{}"))
        sync(clock = { NOW + 24 * 3_600_000L }).syncAll(null)

        assertEquals(after + 1, server.requestCount)
    }

    @Test
    fun `disconnecting forgets the agreements along with the partner`() = runTest {
        pair()
        db.bookDao().upsert(book())
        record(progression = 0.4)
        server.enqueue(json("{}"))
        server.enqueue(json("{}"))
        sync().syncAll(null)
        val key = peerKey()
        db.kosyncMissingDocumentDao().mark(key, "missing", NOW)

        repository().disconnect()

        assertNull(db.kosyncMissingDocumentDao().checkedAt(key, "missing"))

        assertNull(db.kosyncPeerDao().get())
        assertNull(db.syncPeerStateDao().get(BOOK, key))
    }

    @Test
    fun `a response from before restore cannot recreate agreements for the same pairing`() = runTest {
        pair()
        db.bookDao().upsert(book())
        val original = db.kosyncPeerDao().get()!!
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                runBlocking { repository().restoreBackup(original) }
                return progress(0.6)
            }
        }

        assertTrue(sync().previewBook(BOOK) is PreviewOutcome.Ready)

        val restored = db.kosyncPeerDao().get()!!
        assertEquals(original.accountKey, restored.accountKey)
        assertTrue(restored.addedAt > original.addedAt)
        assertNull(db.syncPeerStateDao().get(BOOK, original.accountKey))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a delayed read after same-pairing restore cannot upload stale progress`() = runTest {
        pair()
        db.bookDao().upsert(book())
        record(progression = 0.4)
        val original = db.kosyncPeerDao().get()!!
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "GET") {
                    runBlocking { repository().restoreBackup(original) }
                    return progress(0.6)
                }
                return json("{}")
            }
        }

        assertEquals(SyncOutcome.Success, sync().syncBook(BOOK))

        val restored = db.kosyncPeerDao().get()!!
        assertEquals(original.accountKey, restored.accountKey)
        assertTrue(restored.addedAt > original.addedAt)
        assertNull(db.syncPeerStateDao().get(BOOK, original.accountKey))
        assertTrue(requests().none { it.method == "PUT" })
    }

    // -- Preview ---------------------------------------------------------------

    @Test
    fun `a preview says where both sides are without moving either`() = runTest {
        pair()
        db.bookDao().upsert(book())
        record(progression = 0.4)
        server.enqueue(progress(0.6))

        val outcome = sync().previewBook(BOOK)

        val preview = (outcome as PreviewOutcome.Ready).preview
        assertEquals(0.4, preview.local ?: 0.0, 0.0001)
        assertEquals(0.6, preview.remote ?: 0.0, 0.0001)
        assertEquals(0.4, db.readingProgressDao().get(BOOK)?.totalProgression ?: 0.0, 0.0001)
    }

    @Test
    fun `standalone kosync canSync and previewBook accept sideloaded books and reject browse books`() = runTest {
        pair()
        val localUrl = file.toURI().toString()
        val browseUrl = "opds://browse-server/book-9"
        db.bookDao().upsert(
            book(url = localUrl, remoteUuid = null, localUri = localUrl),
        )
        db.bookDao().upsert(
            book(url = browseUrl, remoteUuid = "browse-9", localUri = localUrl)
                .copy(browseServerId = 7L),
        )
        val standalone = sync(catalogUrl = null)

        assertTrue(standalone.canSync(localUrl))
        assertFalse(standalone.canSync(browseUrl))

        server.enqueue(progress(0.55))
        val ready = standalone.previewBook(localUrl) as PreviewOutcome.Ready
        assertEquals(0.55, ready.preview.remote ?: 0.0, 0.0001)
        assertEquals(PreviewOutcome.NotSynced, standalone.previewBook(browseUrl))
    }

    @Test
    fun `keepLocalPosition does not recreate agreements when the pairing changed`() = runTest {
        pair()
        db.bookDao().upsert(book())
        val key = peerKey()
        db.syncPeerStateDao().persistPending(
            bookUrl = BOOK,
            peerId = key,
            progression = 0.7,
            status = "Reading",
            remoteUpdatedAt = NOW,
        )

        var disconnected = false
        val syncing = sync(
            inTransaction = { work ->
                if (!disconnected) {
                    disconnected = true
                    repository().disconnect()
                }
                db.withTransaction { work() }
            },
        )

        val outcome = syncing.keepLocalPosition(BOOK)

        assertEquals(ResolveOutcome.Superseded, outcome)
        assertNull(db.syncPeerStateDao().get(BOOK, key))
    }

    @Test
    fun `null device fields in progress JSON become null while null percentage stays malformed`() = runTest {
        val client = KosyncClient()
        val doc = "0123456789abcdef0123456789abcdef"
        val creds = KosyncCredentials("ada", KosyncCredentials.keyFor("pw"))
        val root = "http://127.0.0.1:${server.port}"

        server.enqueue(
            json("""{"document":"$doc","percentage":0.5,"device":null,"device_id":null,"timestamp":1700000000}"""),
        )
        val ok = client.getProgress(root, creds, doc) as RemoteResult.Ok
        assertEquals(0.5, ok.value?.percentage ?: 0.0, 0.0001)
        assertNull(ok.value?.device)
        assertNull(ok.value?.deviceId)

        server.enqueue(json("""{"document":"$doc","percentage":null}"""))
        val failed = client.getProgress(root, creds, doc) as RemoteResult.Failed
        assertEquals(SyncFailure.Malformed, failed.reason)
    }

    // -- Helpers -----------------------------------------------------------

    private suspend fun pair(baseUrl: String = "http://127.0.0.1:${server.port}") {
        db.kosyncPeerDao().upsert(
            KosyncPeer(
                baseUrl = baseUrl,
                username = "ada",
                keyCipher = KosyncPeer.seal(KosyncCredentials.keyFor("pw")),
                addedAt = NOW,
            ),
        )
    }

    private suspend fun peerKey(): String = db.kosyncPeerDao().get()!!.accountKey

    private fun sync(
        online: Boolean = true,
        clock: () -> Long = { NOW },
        connectedKind: ServerKind? = ServerKind.CUSTOM,
        catalogUrl: String? = "https://books.example",
        librarySyncActive: Boolean = false,
        pointers: KosyncPointerSource = KosyncPointerSource { _, _, _ -> null },
        inTransaction: suspend (suspend () -> Unit) -> Unit = { work -> db.withTransaction { work() } },
    ): KosyncPositionSync {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        return KosyncPositionSync(
            kosyncDao = db.kosyncPeerDao(),
            bookDao = db.bookDao(),
            progressDao = db.readingProgressDao(),
            peerStateDao = db.syncPeerStateDao(),
            missingDocumentDao = db.kosyncMissingDocumentDao(),
            fingerprints = BookFingerprintStore(context, db.workIdentityDao()) { NOW },
            device = { DeviceIdentity(id = "dev-1", name = "Test Phone") },
            finishedState = FinishedState(db.bookDao(), db.readingProgressDao()),
            connectedServer = {
                connectedKind?.let {
                    RemoteServer(
                        kind = it,
                        baseUrl = "https://books.example",
                        catalogUrl = catalogUrl,
                        username = "reader",
                        passwordCipher = null,
                        apiKeyCipher = null,
                        accountId = null,
                        userId = null,
                        koboTokenCipher = null,
                        canDownload = true,
                        addedAt = NOW,
                        catalogSyncedAt = null,
                        positionSyncedAt = null,
                        syncToken = null,
                    )
                }
            },
            networkAvailability = { online },
            externalLibrarySyncActive = { librarySyncActive },
            pointers = pointers,
            now = clock,
            inTransaction = inTransaction,
        )
    }

    private fun repository(client: KosyncClient = KosyncClient()) = KosyncAccountRepository(
        dao = db.kosyncPeerDao(),
        peerStateDao = db.syncPeerStateDao(),
        client = client,
        now = { NOW },
        inTransaction = { work -> db.withTransaction { work() } },
    )

    /**
     * A TLS MockWebServer and a client that trusts it — registration
     * refuses plain http, so its happy path needs a real https server.
     */
    private fun httpsServer(): Pair<MockWebServer, KosyncClient> {
        val certificate = HeldCertificate.Builder()
            .addSubjectAlternativeName("localhost")
            .build()
        val serverSide = HandshakeCertificates.Builder()
            .heldCertificate(certificate)
            .build()
        val clientSide = HandshakeCertificates.Builder()
            .addTrustedCertificate(certificate.certificate)
            .build()
        val https = MockWebServer()
        https.useHttps(serverSide.sslSocketFactory())
        https.start(InetAddress.getByName("127.0.0.1"), 0)
        val ok = RemoteHttp.default().newBuilder()
            .sslSocketFactory(clientSide.sslSocketFactory(), clientSide.trustManager)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        return https to KosyncClient(RemoteHttp(ok))
    }

    private suspend fun record(progression: Double, locator: String = LOCATOR) {
        db.readingProgressDao().recordLocal(
            bookUrl = BOOK,
            locatorJson = locator,
            progression = progression,
            readingSpeed = null,
            status = "Reading",
            updatedAt = NOW,
        )
    }

    private fun book(
        url: String = BOOK,
        remoteUuid: String? = "uuid-1",
        localUri: String? = file.toURI().toString(),
    ) = Book(
        url = url,
        title = "A Memory Called Empire",
        author = "Arkady Martine",
        coverPath = null,
        source = null,
        addedAt = NOW,
        lastOpenedAt = NOW,
        localUri = localUri,
        fileModifiedAt = NOW,
        remoteUuid = remoteUuid,
    )

    /**
     * A small EPUB, laid out the way a catalog hands one over: the OPF in a
     * subdirectory, a `linear="no"` cover ahead of the chapter, and a file
     * name with a space in it.
     */
    private fun epub(): File {
        val file = File.createTempFile("kosync", ".epub")
        ZipOutputStream(file.outputStream()).use { zip ->
            fun put(name: String, body: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
            put("mimetype", "application/epub+zip")
            put(
                "META-INF/container.xml",
                """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OPS/book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            )
            put(
                "OPS/book.opf",
                """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">x</dc:identifier><dc:title>Book</dc:title><dc:language>en</dc:language></metadata><manifest><item id="cover" href="cover.xhtml" media-type="application/xhtml+xml"/><item id="c1" href="Text/chapter%201.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="cover" linear="no"/><itemref idref="c1"/></spine></package>""",
            )
            put(
                "OPS/cover.xhtml",
                """<html xmlns="http://www.w3.org/1999/xhtml"><body><p>Cover</p></body></html>""",
            )
            put(
                "OPS/Text/chapter 1.xhtml",
                """<html xmlns="http://www.w3.org/1999/xhtml"><body><p>Call me Ishmael.</p></body></html>""",
            )
        }
        return file
    }

    private fun progress(percentage: Double) = json(
        """{"document":"d","progress":"$percentage","percentage":$percentage,
            "device":"other","device_id":"dev-2","timestamp":${NOW / 1000}}
        """.trimIndent(),
    )

    private fun json(body: String) = MockResponse(code = 200, body = body)

    private fun requests(): List<RecordedRequest> {
        while (seen.size < server.requestCount) seen += server.takeRequest()
        return seen.toList()
    }

    private val seen = mutableListOf<RecordedRequest>()

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val BOOK = "calibre://books.example/12"
        const val LOCATOR = """{"href":"/c1.xhtml"}"""
        const val XPATH = "/body/DocFragment[2]/body/p[1]/text()[1].8"
        const val EXACT_LOCATOR = """{"href":"OPS/Text/chapter%201.xhtml","type":"application/xhtml+xml","locations":{"liseurAnchor":1,"cssSelector":"body > p:nth-of-type(1)","totalProgression":0.4},"text":{"before":"Call me ","highlight":"Ishmael."}}"""
    }
}
