package com.chmouel.liseur.data.bookorbit

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.calibre.CredentialCipher
import com.chmouel.liseur.data.db.AnnotationKind
import com.chmouel.liseur.data.db.BookAnnotation
import com.chmouel.liseur.data.db.BookOrbitBinding
import com.chmouel.liseur.data.db.BookOrbitBindingState
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.db.LibraryNote
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.remote.ServerKind
import com.chmouel.liseur.reader.annotations.BookOrbitAnnotationImport
import com.chmouel.liseur.reader.annotations.HighlightTint
import java.net.InetAddress
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class BookOrbitAnnotationSyncTest {
    private lateinit var database: LiseurDatabase
    private lateinit var web: MockWebServer
    private lateinit var account: RemoteServer
    private val bookUrl = "bookorbit:sync-test"
    private val cfi = "epubcfi(/6/2!/4/8,/1:22,/3:12)"
    private val quote = "counted the ships that passed"

    @Before
    fun setup() = runBlocking {
        CredentialCipher.keyForTesting = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        app.deleteDatabase(DB)
        database = Room.databaseBuilder(app, LiseurDatabase::class.java, DB).build()
        web = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0) }
        account = RemoteServer(
            kind = ServerKind.BOOKORBIT,
            baseUrl = "http://127.0.0.1:${web.port}",
            username = "reader",
            passwordCipher = null,
            apiKeyCipher = null,
            accountId = "1",
            userId = null,
            koboTokenCipher = null,
            canDownload = true,
            addedAt = 1,
            catalogSyncedAt = null,
            positionSyncedAt = null,
            syncToken = null,
            orbitAccessCipher = RemoteServer.seal("access"),
            orbitRefreshCipher = RemoteServer.seal("refresh"),
            orbitAccessExpires = Long.MAX_VALUE,
            orbitEpoch = 7,
        )
        database.remoteServerDao().upsert(account)
        database.bookOrbitBindingDao().write(
            BookOrbitBinding(
                account.accountKey, bookUrl, 2272, 2598, "epub", null, null, 2,
                BookOrbitBindingState.DOWNLOADED.name, 1,
            ),
        )
    }

    @After
    fun cleanup() {
        database.close()
        web.close()
        CredentialCipher.keyForTesting = null
        ApplicationProvider.getApplicationContext<android.app.Application>().deleteDatabase(DB)
    }

    private val cfis get() = BookOrbitCfiRepository(database)
    private fun sync(onLocalChanged: (String) -> Unit = {}) = BookOrbitAnnotationSync(
        database = database,
        client = BookOrbitAnnotationClient(BookOrbitHttp(BookOrbitSession(database.remoteServerDao())), cfis),
        cfis = cfis,
        onLocalChanged = onLocalChanged,
    )

    private fun remoteRow(
        id: Long,
        note: String? = null,
        color: String = "#38BDF8",
        cfi: String = this.cfi,
        text: String = quote,
    ) = JSONObject()
        .put("id", id).put("bookId", 2272).put("cfi", cfi).put("jumpFileId", 2598)
        .put("text", text).put("color", color).put("style", "highlight")
        .put("note", note ?: JSONObject.NULL).put("origin", "web").put("positionStatus", "exact")

    private fun listResponse(vararg rows: JSONObject) =
        MockResponse(body = JSONArray(rows.toList()).toString())

    private fun localMark(
        id: String = "local-1",
        kind: AnnotationKind = AnnotationKind.HIGHLIGHT,
        note: String? = null,
        tint: HighlightTint = HighlightTint.YELLOW,
    ) = BookAnnotation(
        id = id,
        bookId = bookUrl,
        kind = kind.name,
        locatorJson = """{"href":"OEBPS/chapter1.xhtml","type":"application/xhtml+xml"}""",
        text = quote,
        note = note,
        tint = tint.name,
        chapter = "One",
        position = 1,
        totalProgression = 0.1,
        createdAt = 1000L,
        updatedAt = 1000_000L,
    )

    private fun placer(row: BookOrbitRemoteAnnotation) = BookAnnotation(
        id = BookOrbitAnnotationImport.localId(account.accountKey, row.id),
        bookId = bookUrl,
        kind = if (row.note != null) AnnotationKind.NOTE.name else AnnotationKind.HIGHLIGHT.name,
        locatorJson = """{"href":"OEBPS/chapter1.xhtml","type":"application/xhtml+xml"}""",
        text = row.text,
        note = row.note,
        tint = BookOrbitAnnotationImport.tintFor(row.color).name,
        chapter = row.chapterTitle,
        createdAt = 1000L,
    )

    @Test
    fun `editing a note patches only the note and preserves an unfamiliar Orbit colour`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        // 1. Import remote highlight with #38BDF8 (maps to BLUE).
        web.enqueue(listResponse(remoteRow(10, note = null, color = "#38BDF8")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()
        assertEquals(HighlightTint.BLUE.name, imported.tint)
        assertNull(imported.note)

        // 2. Reader adds a note locally without changing colour.
        database.annotationDao().upsert(imported.copy(kind = AnnotationKind.NOTE.name, note = "my thought"))
        web.enqueue(listResponse(remoteRow(10, note = null, color = "#38BDF8"))) // conflict-check GET
        web.enqueue(MockResponse(code = 200, body = remoteRow(10, note = "my thought", color = "#38BDF8").toString()))
        engine.enqueueUpdate(ctx, imported.id)

        web.takeRequest() // initial GET
        web.takeRequest() // conflict-check GET
        val patch1 = web.takeRequest()
        assertEquals("PATCH", patch1.method)
        val body1 = JSONObject(patch1.body!!.utf8())
        assertEquals(listOf("note"), body1.keys().asSequence().toList())
        assertEquals("my thought", body1.getString("note"))

        // 3. Reader clears the note -> sends explicit null, keeps highlight & colour.
        database.annotationDao().upsert(imported.copy(kind = AnnotationKind.HIGHLIGHT.name, note = null))
        web.enqueue(listResponse(remoteRow(10, note = "my thought", color = "#38BDF8"))) // conflict-check GET
        web.enqueue(MockResponse(code = 200, body = remoteRow(10, note = null, color = "#38BDF8").toString()))
        engine.enqueueUpdate(ctx, imported.id)

        web.takeRequest() // conflict-check GET
        val patch2 = web.takeRequest()
        val body2 = JSONObject(patch2.body!!.utf8())
        assertEquals(listOf("note"), body2.keys().asSequence().toList())
        assertTrue(body2.isNull("note"))
        val agr = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals("#38BDF8", agr.lastColor)
        assertNull(agr.pendingOp)
    }

    @Test
    fun `offline create with an offline edit pushes once when back online`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val mark = localMark(id = "offline-1", tint = HighlightTint.GREEN)
        database.annotationDao().upsert(mark)

        // Offline: baseline GET fails.
        web.enqueue(MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build())
        engine.enqueueCreate(ctx, mark.id, cfi, quote, mark.tint, null, "One")
        val pending = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertTrue(pending.remoteId < 0)
        assertEquals(BookOrbitAnnotationSync.OP_CREATE, pending.pendingOp)

        // Still offline: reader adds a note to the queued highlight.
        database.annotationDao().upsert(mark.copy(kind = AnnotationKind.NOTE.name, note = "offline note"))
        web.enqueue(MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build())
        engine.enqueueUpdate(ctx, mark.id)

        // Back online: sync flushes the pending create with the updated note.
        web.enqueue(listResponse()) // sync GET
        val greenHex = BookOrbitAnnotationImport.hexFor(HighlightTint.GREEN)
        web.enqueue(MockResponse(code = 201, body = remoteRow(42, note = "offline note", color = greenHex).toString()))
        engine.syncAnnotations(ctx) { placer(it) }

        val agr = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(42L, agr.remoteId)
        assertEquals(mark.id, agr.localId)
        assertNull(agr.pendingOp)
        // Confirm the POST carried the edited note.
        var postBody: JSONObject? = null
        repeat(web.requestCount) {
            val req = web.takeRequest()
            if (req.method == "POST") postBody = JSONObject(req.body!!.utf8())
        }
        assertNotNull(postBody)
        assertEquals("offline note", postBody!!.getString("note"))
        assertEquals(1, database.annotationDao().forBook(bookUrl).size)
    }

    @Test
    fun `lost response after POST settles on next sync without replaying`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val mark = localMark(id = "lost-1", tint = HighlightTint.YELLOW)
        database.annotationDao().upsert(mark)
        val yellowHex = BookOrbitAnnotationImport.hexFor(HighlightTint.YELLOW)

        // Baseline GET succeeds, POST drops response, immediate settlement GET also drops (offline).
        web.enqueue(listResponse())
        web.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        web.enqueue(MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build())
        engine.enqueueCreate(ctx, mark.id, cfi, quote, mark.tint, null, "One")

        // Next open/sync: server has row 55 (our create landed). Should adopt, NOT replay POST.
        web.enqueue(listResponse(remoteRow(55, note = null, color = yellowHex)))
        engine.syncAnnotations(ctx) { placer(it) }

        var postCount = 0
        repeat(web.requestCount) { if (web.takeRequest().method == "POST") postCount++ }
        assertEquals(1, postCount)
        val agr = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(55L, agr.remoteId)
        assertEquals(mark.id, agr.localId)
        assertNull(agr.pendingOp)
        assertEquals(1, database.annotationDao().forBook(bookUrl).size)
    }

    @Test
    fun `remote delete removes unchanged local mark but preserves a locally edited one`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        // Import two remote highlights.
        web.enqueue(listResponse(remoteRow(1, note = "a"), remoteRow(2, note = "b")))
        engine.syncAnnotations(ctx) { placer(it) }
        val marks = database.annotationDao().forBook(bookUrl)
        assertEquals(2, marks.size)

        // Locally edit mark 2; leave mark 1 untouched.
        val mark2 = marks.single { it.note == "b" }
        database.annotationDao().upsert(mark2.copy(note = "edited locally"))

        // Both deleted remotely -> mark 1 removed, mark 2 preserved locally.
        web.enqueue(listResponse())
        engine.syncAnnotations(ctx) { placer(it) }

        val remaining = database.annotationDao().forBook(bookUrl)
        assertEquals(1, remaining.size)
        assertEquals("edited locally", remaining.single().note)
        assertTrue(database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).isEmpty())
    }

    @Test
    fun `overlapping note edits preserve both versions`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "original")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // Local edits note without flushing yet; remote also changed note.
        database.annotationDao().upsert(imported.copy(note = "local edit"))
        web.enqueue(listResponse(remoteRow(10, note = "remote edit")))
        engine.syncAnnotations(ctx) { placer(it) }

        val all = database.annotationDao().forBook(bookUrl)
        assertEquals(2, all.size)
        assertEquals(setOf("remote edit", "local edit"), all.map { it.note }.toSet())
    }

    @Test
    fun `local delete queues and deletes remotely on next sync`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "bye")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // Delete locally while offline / server unavailable.
        database.annotationDao().delete(imported)
        web.enqueue(MockResponse(code = 503))
        engine.enqueueDelete(ctx, imported.id)
        assertEquals(
            BookOrbitAnnotationSync.OP_DELETE,
            database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single().pendingOp,
        )

        // Back online: sync sends DELETE and does not re-import row 10.
        web.enqueue(listResponse(remoteRow(10, note = "bye")))
        web.enqueue(MockResponse(code = 204))
        engine.syncAnnotations(ctx) { placer(it) }

        assertTrue(database.annotationDao().forBook(bookUrl).isEmpty())
        assertTrue(database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).isEmpty())
    }

    private fun bookmarkRow(
        id: Long,
        cfi: String = "epubcfi(/6/4!/4/4/1:0)",
        title: String = "Chapter Two",
        updatedAt: String? = null,
    ) = JSONObject()
        .put("id", id).put("bookId", 2272).put("cfi", cfi).put("title", title)
        .put("note", JSONObject.NULL).put("clientId", "cid-$id").put("origin", "web")
        .apply { updatedAt?.let { put("updatedAt", it) } }

    private fun bookmarkPlacer(row: BookOrbitRemoteBookmark) = BookAnnotation(
        id = BookOrbitAnnotationImport.localBookmarkId(account.accountKey, row.id),
        bookId = bookUrl,
        kind = AnnotationKind.BOOKMARK.name,
        locatorJson = """{"href":"OEBPS/chapter2.xhtml","type":"application/xhtml+xml"}""",
        chapter = row.title,
        position = 2,
        totalProgression = 0.5,
        createdAt = 1000L,
    )

    @Test
    fun `bookmarks sync both ways and remote delete removes local bookmark`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        // 1. Import remote bookmark.
        web.enqueue(listResponse(bookmarkRow(7)))
        engine.syncBookmarks(ctx) { bookmarkPlacer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()
        assertEquals(AnnotationKind.BOOKMARK.name, imported.kind)
        assertEquals(2, imported.position)

        // 2. Push a new local bookmark.
        val localBm = localMark(id = "bm-local", kind = AnnotationKind.BOOKMARK)
        database.annotationDao().upsert(localBm)
        web.enqueue(listResponse(bookmarkRow(7))) // reachability check before marking sent
        web.enqueue(MockResponse(code = 201, body = bookmarkRow(8, cfi = "epubcfi(/6/2!/4/4/1:0)", title = "One").toString()))
        engine.enqueueBookmarkCreate(ctx, localBm.id, "epubcfi(/6/2!/4/4/1:0)", "One")

        // 3. Delete imported bookmark remotely -> removed locally; pushed bookmark stays.
        web.enqueue(listResponse(bookmarkRow(8, cfi = "epubcfi(/6/2!/4/4/1:0)", title = "One")))
        engine.syncBookmarks(ctx) { bookmarkPlacer(it) }
        val remaining = database.annotationDao().forBook(bookUrl)
        assertEquals(listOf("bm-local"), remaining.map { it.id })

        // 4. Delete pushed bookmark locally -> sends conflict-check GET then DELETE /bookmarks/8.
        database.annotationDao().delete(localBm)
        web.enqueue(listResponse(bookmarkRow(8, cfi = "epubcfi(/6/2!/4/4/1:0)", title = "One")))
        web.enqueue(MockResponse(code = 204))
        engine.enqueueDelete(ctx, localBm.id)
        assertTrue(database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).isEmpty())
    }

    @Test
    fun `uncertain bookmark create is never resent if absent on next sync`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val localBm = localMark(id = "bm-uncertain", kind = AnnotationKind.BOOKMARK)
        database.annotationDao().upsert(localBm)

        // Reachability GET succeeds, then POST drops response (server may have accepted, then another client deleted it).
        web.enqueue(listResponse())
        web.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        engine.enqueueBookmarkCreate(ctx, localBm.id, "epubcfi(/6/2!/4/4/1:0)", "One")

        // Next sync: server lists no bookmarks -> must NOT resend POST (would resurrect).
        web.enqueue(listResponse())
        engine.syncBookmarks(ctx) { bookmarkPlacer(it) }

        var postCount = 0
        repeat(web.requestCount) { if (web.takeRequest().method == "POST") postCount++ }
        assertEquals(1, postCount)
        assertEquals(
            BookOrbitAnnotationSync.OP_UNRESOLVED,
            database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single().pendingOp,
        )
    }

    @Test
    fun `offline note edit flushed on reopen is not reverted by stale pre-flush listing`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        // 1. Import remote note with "old note".
        web.enqueue(listResponse(remoteRow(10, note = "old note")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // 2. Edit note offline (PATCH fails -> stays OP_UPDATE).
        database.annotationDao().upsert(imported.copy(note = "new offline note"))
        web.enqueue(MockResponse(code = 503))
        engine.enqueueUpdate(ctx, imported.id)

        // 3. Reopen online: initial GET still has "old note", then PATCH succeeds with "new offline note".
        web.enqueue(listResponse(remoteRow(10, note = "old note")))
        web.enqueue(MockResponse(code = 200, body = remoteRow(10, note = "new offline note").toString()))
        engine.syncAnnotations(ctx) { placer(it) }

        val after = database.annotationDao().forBook(bookUrl).single()
        assertEquals("new offline note", after.note)
        val agr = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals("new offline note", agr.lastNote)
        assertNull(agr.pendingOp)
    }

    @Test
    fun `enqueue operations after account disconnect do not throw`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val mark = localMark(id = "after-disconnect")
        database.annotationDao().upsert(mark)

        // Disconnect the account so ctx is stale.
        database.remoteServerDao().delete()

        // None of these should throw BookOrbitIdentityChanged to crash the reader.
        engine.enqueueCreate(ctx, mark.id, cfi, quote, mark.tint, null, "One")
        engine.enqueueUpdate(ctx, mark.id)
        engine.enqueueDelete(ctx, mark.id)
        engine.enqueueBookmarkCreate(ctx, "bm-stale", "epubcfi(/6/2!/4/4/1:0)", "One")
        assertEquals(0, web.requestCount)
    }

    @Test
    fun `tint change patches only the colour`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        // Import a highlight with #38BDF8 (BLUE).
        web.enqueue(listResponse(remoteRow(10, color = "#38BDF8")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()
        assertEquals(HighlightTint.BLUE.name, imported.tint)

        // Reader changes only the tint.
        database.annotationDao().upsert(imported.copy(tint = HighlightTint.GREEN.name))
        val greenHex = BookOrbitAnnotationImport.hexFor(HighlightTint.GREEN)
        web.enqueue(listResponse(remoteRow(10, color = "#38BDF8"))) // conflict-check GET
        web.enqueue(MockResponse(code = 200, body = remoteRow(10, color = greenHex).toString()))
        engine.enqueueUpdate(ctx, imported.id)

        var patch: JSONObject? = null
        repeat(web.requestCount) {
            val req = web.takeRequest()
            if (req.method == "PATCH") patch = JSONObject(req.body!!.utf8())
        }
        assertNotNull(patch)
        assertEquals(listOf("color"), patch!!.keys().asSequence().toList())
        assertEquals(greenHex, patch!!.getString("color"))
    }

    @Test
    fun `a tint update imports a remote note changed before its patch`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "opened")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()
        val tint = HighlightTint.values().first { it.name != imported.tint }
        engine.saveWithPendingUpdate(ctx, imported.copy(tint = tint.name))

        // The tint PATCH uses the listing it just read. The remote note should be
        // saved locally in the same pass instead of waiting for another open.
        web.enqueue(listResponse(remoteRow(10, note = "changed elsewhere")))
        web.enqueue(MockResponse(code = 204))
        engine.syncAnnotations(ctx) { placer(it) }

        val saved = database.annotationDao().byId(imported.id)
        assertEquals("changed elsewhere", saved?.note)
        assertEquals(tint.name, saved?.tint)
        var patch: JSONObject? = null
        repeat(web.requestCount) {
            val request = web.takeRequest()
            if (request.method == "PATCH") patch = JSONObject(request.body!!.utf8())
        }
        assertNotNull(patch)
        assertEquals(listOf("color"), patch!!.keys().asSequence().toList())
    }

    @Test
    fun `queued creates with colliding local hashes get separate temporary ids`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val first = localMark(id = "Aa", note = "first")
        val second = localMark(id = "BB", note = "second")
        assertEquals(first.id.hashCode(), second.id.hashCode())

        engine.saveWithPendingAnnotationCreate(ctx, first, cfi)
        engine.saveWithPendingAnnotationCreate(ctx, second, cfi)

        val pending = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl)
        assertEquals(2, pending.size)
        assertEquals(2, pending.map { it.remoteId }.distinct().size)
        assertEquals(setOf(first.id, second.id), pending.map { it.localId }.toSet())
        assertTrue(pending.all { it.remoteId < 0 })
    }

    @Test
    fun `pending update with the local mark gone settles as a delete and does not resurrect from a stale listing`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "old")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // Edit offline so OP_UPDATE stays queued, then remove the local mark.
        database.annotationDao().upsert(imported.copy(note = "new note"))
        web.enqueue(MockResponse(code = 503))
        engine.enqueueUpdate(ctx, imported.id)
        assertEquals(
            BookOrbitAnnotationSync.OP_UPDATE,
            database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single().pendingOp,
        )
        database.annotationDao().delete(imported)

        // Sync sees a stale listing that still has row 10; the update delegates to
        // a delete (404 counts as gone) and the stale row must not come back.
        web.enqueue(listResponse(remoteRow(10, note = "old")))
        web.enqueue(MockResponse(code = 404))
        engine.syncAnnotations(ctx) { placer(it) }

        var deleteCount = 0
        repeat(web.requestCount) { if (web.takeRequest().method == "DELETE") deleteCount++ }
        assertEquals(1, deleteCount)
        assertTrue(database.annotationDao().forBook(bookUrl).isEmpty())
        assertTrue(database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).isEmpty())
    }

    @Test
    fun `patch answered 404 during sync does not resurrect or revert the stale listing row`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "old")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        database.annotationDao().upsert(imported.copy(note = "new note"))
        web.enqueue(MockResponse(code = 503))
        engine.enqueueUpdate(ctx, imported.id)

        // Sync listing is stale (still shows row 10 with the old note) while the
        // PATCH answers 404: classified uncertain, so nothing is reverted,
        // duplicated, or resurrected from the stale row.
        web.enqueue(listResponse(remoteRow(10, note = "old")))
        web.enqueue(MockResponse(code = 404))
        engine.syncAnnotations(ctx) { placer(it) }

        val remaining = database.annotationDao().forBook(bookUrl)
        assertEquals(1, remaining.size)
        assertEquals("new note", remaining.single().note)
        val agr = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(BookOrbitAnnotationSync.OP_UPDATE, agr.pendingOp)
    }

    @Test
    fun `rejected create drops the pending agreement without orphaning`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val mark = localMark(id = "rejected-1")
        database.annotationDao().upsert(mark)

        web.enqueue(listResponse()) // baseline GET
        web.enqueue(MockResponse(code = 422))
        engine.enqueueCreate(ctx, mark.id, cfi, quote, mark.tint, null, "One")

        assertTrue(database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).isEmpty())
        assertEquals(listOf(mark.id), database.annotationDao().forBook(bookUrl).map { it.id })
        assertEquals(2, web.requestCount)
    }

    @Test
    fun `offline create deleted before sync sends no delete and leaves no agreement`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val mark = localMark(id = "gone-before-sync")
        database.annotationDao().upsert(mark)

        // Offline: baseline GET fails, create stays queued.
        web.enqueue(MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build())
        engine.enqueueCreate(ctx, mark.id, cfi, quote, mark.tint, null, "One")
        assertEquals(
            BookOrbitAnnotationSync.OP_CREATE,
            database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single().pendingOp,
        )

        // Deleted locally before any sync: nothing was sent, so nothing to delete.
        database.annotationDao().delete(mark)
        engine.enqueueDelete(ctx, mark.id)

        var deleteCount = 0
        repeat(web.requestCount) { if (web.takeRequest().method == "DELETE") deleteCount++ }
        assertEquals(0, deleteCount)
        assertTrue(database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).isEmpty())
    }

    @Test
    fun `remote rows that fail placement are skipped without partial import`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10), remoteRow(20)))
        engine.syncAnnotations(ctx) { row -> if (row.id == 10L) placer(row) else null }

        val marks = database.annotationDao().forBook(bookUrl)
        assertEquals(1, marks.size)
        val agreements = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl)
        assertEquals(listOf(10L), agreements.map { it.remoteId })

        // A later sync still imports nothing for the unplaceable row.
        web.enqueue(listResponse(remoteRow(10), remoteRow(20)))
        engine.syncAnnotations(ctx) { row -> if (row.id == 10L) placer(row) else null }
        assertEquals(1, database.annotationDao().forBook(bookUrl).size)
    }

    @Test
    fun `onLocalChanged fires when remote changes are applied`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val fired = mutableSetOf<String>()
        val engine = sync(onLocalChanged = { fired += it })

        web.enqueue(listResponse())
        engine.syncAnnotations(ctx) { placer(it) }
        assertTrue(fired.isEmpty())

        web.enqueue(listResponse(remoteRow(10, note = "hello")))
        engine.syncAnnotations(ctx) { placer(it) }
        assertEquals(setOf(bookUrl), fired)
    }

    @Test
    fun `pending offline note edit preserves conflicting remote note before flushing PATCH`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "original")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // Reader edits note offline (PATCH fails -> stays OP_UPDATE).
        database.annotationDao().upsert(imported.copy(note = "offline local edit"))
        web.enqueue(MockResponse(code = 503))
        engine.enqueueUpdate(ctx, imported.id)

        // Meanwhile another device edited the same note remotely.
        web.enqueue(listResponse(remoteRow(10, note = "other device edit")))
        web.enqueue(MockResponse(code = 200, body = remoteRow(10, note = "offline local edit").toString()))
        engine.syncAnnotations(ctx) { placer(it) }

        val all = database.annotationDao().forBook(bookUrl)
        assertEquals(2, all.size)
        assertEquals(setOf("offline local edit", "other device edit"), all.map { it.note }.toSet())
    }

    @Test
    fun `remote tint-only change preserves an uncommitted local note edit`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = null, color = "#38BDF8")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // Local note edit committed while sync is about to run; remote changed only its colour.
        database.annotationDao().upsert(imported.copy(kind = AnnotationKind.NOTE.name, note = "fresh local note"))
        val greenHex = BookOrbitAnnotationImport.hexFor(HighlightTint.GREEN)
        web.enqueue(listResponse(remoteRow(10, note = null, color = greenHex)))
        engine.syncAnnotations(ctx) { placer(it) }

        val after = database.annotationDao().forBook(bookUrl).single()
        assertEquals(AnnotationKind.NOTE.name, after.kind)
        assertEquals("fresh local note", after.note)
        assertEquals(HighlightTint.GREEN.name, after.tint)
    }

    @Test
    fun `offline bookmark create stays unsent and pushes on next online sync`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val localBm = localMark(id = "bm-offline", kind = AnnotationKind.BOOKMARK)
        database.annotationDao().upsert(localBm)

        // Airplane mode: reachability GET fails before sent=true is persisted.
        web.enqueue(MockResponse(code = 503))
        engine.enqueueBookmarkCreate(ctx, localBm.id, "epubcfi(/6/2!/4/4/1:0)", "One")

        // Back online: sync pushes the bookmark instead of marking it unresolved.
        web.enqueue(listResponse())
        web.enqueue(MockResponse(code = 201, body = bookmarkRow(12, cfi = "epubcfi(/6/2!/4/4/1:0)", title = "One").toString()))
        engine.syncBookmarks(ctx) { bookmarkPlacer(it) }

        val agr = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(12L, agr.remoteId)
        assertEquals(localBm.id, agr.localId)
        assertNull(agr.pendingOp)
    }

    @Test
    fun `local note edit committed during sync is preserved when remote deleted the mark`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(1, note = "original")))
        engine.syncAnnotations(ctx) { placer(it) }
        val mark1 = database.annotationDao().forBook(bookUrl).single()

        // Remote deleted row 1 and added row 2. While sync is placing row 2,
        // the reader edits mark 1 locally before step 4 runs.
        web.enqueue(listResponse(remoteRow(2, note = "new remote")))
        engine.syncAnnotations(ctx) { row ->
            database.annotationDao().upsert(mark1.copy(note = "edited mid-sync"))
            placer(row)
        }

        val remaining = database.annotationDao().forBook(bookUrl)
        assertEquals(setOf("edited mid-sync", "new remote"), remaining.map { it.note }.toSet())
    }

    @Test
    fun `immediate update preserves a conflicting remote note before patching`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "original")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // Reader edits note online while BookOrbit already has a different edit.
        database.annotationDao().upsert(imported.copy(note = "local edit"))
        web.enqueue(listResponse(remoteRow(10, note = "bookorbit web edit")))
        web.enqueue(MockResponse(code = 200, body = remoteRow(10, note = "local edit").toString()))
        engine.enqueueUpdate(ctx, imported.id)

        val all = database.annotationDao().forBook(bookUrl)
        assertEquals(2, all.size)
        assertEquals(setOf("local edit", "bookorbit web edit"), all.map { it.note }.toSet())
    }

    @Test
    fun `reconciliation ignores agreements belonging to a different bound file`() = runBlocking {
        val ctxOldFile = cfis.capture(bookUrl)
        val engine = sync()

        // Import annotation and bookmark on file 2598, plus queue an offline create on 2598.
        web.enqueue(listResponse(remoteRow(10, note = "old edition note")))
        engine.syncAnnotations(ctxOldFile) { placer(it) }
        web.enqueue(listResponse(bookmarkRow(7)))
        engine.syncBookmarks(ctxOldFile) { bookmarkPlacer(it) }
        val queuedOld = localMark(id = "old-queued")
        database.annotationDao().upsert(queuedOld)
        web.enqueue(MockResponse(code = 503))
        engine.enqueueCreate(ctxOldFile, queuedOld.id, cfi, quote, queuedOld.tint, null, "One")

        // Rebind the same book to a different EPUB edition (fileId 9999).
        database.bookOrbitBindingDao().write(
            BookOrbitBinding(
                account.accountKey, bookUrl, 2272, 9999, "epub", null, null, 3,
                BookOrbitBindingState.DOWNLOADED.name, 2,
            ),
        )
        val ctxNewFile = cfis.capture(bookUrl)

        // New edition has no remote annotations or bookmarks -> old edition's marks
        // must NOT be deleted and old edition's queued create must NOT be POSTed to 9999.
        web.enqueue(listResponse())
        engine.syncAnnotations(ctxNewFile) { placer(it) }
        web.enqueue(listResponse())
        engine.syncBookmarks(ctxNewFile) { bookmarkPlacer(it) }

        val localIds = database.annotationDao().forBook(bookUrl).map { it.id }.toSet()
        assertEquals(3, localIds.size)
        assertTrue(queuedOld.id in localIds)
        var postCount = 0
        repeat(web.requestCount) { if (web.takeRequest().method == "POST") postCount++ }
        assertEquals(0, postCount)
    }

    @Test
    fun `atomic local edit and delete persist pending ops even when flush never runs`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        // Import two remote highlights.
        web.enqueue(listResponse(remoteRow(10, note = "a"), remoteRow(11, note = "b")))
        engine.syncAnnotations(ctx) { placer(it) }
        val mark10 = database.annotationDao().forBook(bookUrl).single { it.note == "a" }
        val mark11 = database.annotationDao().forBook(bookUrl).single { it.note == "b" }

        // Simulate reader closing right after local edit & delete (flushPending never called).
        engine.saveWithPendingUpdate(ctx, mark10.copy(note = "edited before close"))
        engine.deleteWithPendingDelete(ctx, mark11)

        val pending = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl)
            .associateBy { it.remoteId }
        assertEquals(BookOrbitAnnotationSync.OP_UPDATE, pending[10L]?.pendingOp)
        assertEquals(BookOrbitAnnotationSync.OP_DELETE, pending[11L]?.pendingOp)

        // Next reopen syncs both pending operations to BookOrbit.
        web.enqueue(listResponse(remoteRow(10, note = "a"), remoteRow(11, note = "b")))
        web.enqueue(MockResponse(code = 200, body = remoteRow(10, note = "edited before close").toString()))
        web.enqueue(MockResponse(code = 204))
        engine.syncAnnotations(ctx) { placer(it) }

        val remaining = database.annotationDao().forBook(bookUrl)
        assertEquals(1, remaining.size)
        assertEquals("edited before close", remaining.single().note)
        val agreementsAfter = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl)
        assertEquals(1, agreementsAfter.size)
        assertEquals(10L, agreementsAfter.single().remoteId)
        assertNull(agreementsAfter.single().pendingOp)
    }

    @Test
    fun `flushPending settles an already-sent create instead of posting again`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val mark = localMark(id = "sent-create-1", tint = HighlightTint.YELLOW)
        database.annotationDao().upsert(mark)
        val yellowHex = BookOrbitAnnotationImport.hexFor(HighlightTint.YELLOW)

        // Baseline GET succeeds, POST drops response, immediate settlement GET drops -> stays OP_CREATE with sent=true.
        web.enqueue(listResponse())
        web.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        web.enqueue(MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build())
        engine.enqueueCreate(ctx, mark.id, cfi, quote, mark.tint, null, "One")

        // Reader edits the mark locally, then calls flushPending -> must settle via GET, NEVER POST again.
        engine.saveWithPendingUpdate(ctx, mark.copy(kind = AnnotationKind.NOTE.name, note = "edited while unsettled"))
        web.enqueue(listResponse(remoteRow(77, note = null, color = yellowHex)))
        engine.flushPending(ctx, mark.id)

        var postCount = 0
        repeat(web.requestCount) { if (web.takeRequest().method == "POST") postCount++ }
        assertEquals(1, postCount)
        val agr = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(77L, agr.remoteId)
        assertEquals(BookOrbitAnnotationSync.OP_UPDATE, agr.pendingOp)
    }

    @Test
    fun `edit committed while create POST is in flight stays queued as OP_UPDATE`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val mark = localMark(id = "inflight-create", tint = HighlightTint.YELLOW)
        database.annotationDao().upsert(mark)
        val yellowHex = BookOrbitAnnotationImport.hexFor(HighlightTint.YELLOW)

        // Simulate local edit committing while POST is in flight via Dispatcher.
        web.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                if (request.method == "POST") {
                    runBlocking {
                        engine.saveWithPendingUpdate(ctx, mark.copy(kind = AnnotationKind.NOTE.name, note = "edited mid-POST"))
                    }
                    return MockResponse(code = 201, body = remoteRow(88, note = null, color = yellowHex).toString())
                }
                return listResponse()
            }
        }
        engine.enqueueCreate(ctx, mark.id, cfi, quote, mark.tint, null, "One")

        val agr = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(88L, agr.remoteId)
        assertEquals(BookOrbitAnnotationSync.OP_UPDATE, agr.pendingOp)
    }

    @Test
    fun `retryable answer for a replaced create leaves the newer attempt queued`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val mark = localMark(id = "reused-create", kind = AnnotationKind.NOTE, note = "old draft")
        database.annotationDao().upsert(mark)
        var postCount = 0

        web.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse = when (request.method) {
                "GET" -> listResponse()
                "POST" -> {
                    postCount++
                    runBlocking {
                        val old = database.bookOrbitAnnotationAgreementDao()
                            .forBook(account.accountKey, bookUrl).single()
                        database.bookOrbitAnnotationAgreementDao().delete(
                            old.accountKey, old.bookUrl, old.kind, old.remoteId,
                        )
                        engine.saveWithPendingAnnotationCreate(
                            ctx,
                            mark.copy(note = "new draft"),
                            cfi,
                        )
                    }
                    MockResponse(code = 429)
                }
                else -> MockResponse(code = 404)
            }
        }
        engine.enqueueCreate(ctx, mark.id, cfi, quote, mark.tint, mark.note, "One")

        val queued = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        val payload = JSONObject(queued.pendingPayload!!)
        assertEquals(1, postCount)
        assertEquals(BookOrbitAnnotationSync.OP_CREATE, queued.pendingOp)
        assertEquals("new draft", payload.getString("note"))
        assertTrue(!payload.getBoolean("sent"))
    }

    @Test
    fun `old create success cleans up its remote row without replacing newer attempt`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val mark = localMark(id = "reused-create-success", kind = AnnotationKind.NOTE, note = "old draft")
        database.annotationDao().upsert(mark)
        val yellowHex = BookOrbitAnnotationImport.hexFor(HighlightTint.YELLOW)
        var deletedPath: String? = null

        web.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse = when (request.method) {
                "GET" -> listResponse()
                "POST" -> {
                    runBlocking {
                        val old = database.bookOrbitAnnotationAgreementDao()
                            .forBook(account.accountKey, bookUrl).single()
                        database.bookOrbitAnnotationAgreementDao().delete(
                            old.accountKey, old.bookUrl, old.kind, old.remoteId,
                        )
                        engine.saveWithPendingAnnotationCreate(
                            ctx,
                            mark.copy(note = "new draft"),
                            cfi,
                        )
                    }
                    MockResponse(code = 201, body = remoteRow(98, color = yellowHex).toString())
                }
                "DELETE" -> {
                    deletedPath = request.target
                    MockResponse(code = 204)
                }
                else -> MockResponse(code = 404)
            }
        }
        engine.enqueueCreate(ctx, mark.id, cfi, quote, mark.tint, mark.note, "One")

        val queued = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(BookOrbitAnnotationSync.OP_CREATE, queued.pendingOp)
        assertEquals("new draft", JSONObject(queued.pendingPayload!!).getString("note"))
        assertEquals("/api/v1/books/2272/annotations/98", deletedPath)
    }

    @Test
    fun `settlement for a replaced create leaves the newer attempt queued`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val mark = localMark(id = "reused-create-settle", kind = AnnotationKind.NOTE, note = "old draft")
        database.annotationDao().upsert(mark)
        val yellowHex = BookOrbitAnnotationImport.hexFor(HighlightTint.YELLOW)
        var getCount = 0

        web.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse = when (request.method) {
                "GET" -> {
                    getCount++
                    if (getCount == 1) listResponse() else listResponse(remoteRow(99, color = yellowHex))
                }
                "POST" -> {
                    runBlocking {
                        val old = database.bookOrbitAnnotationAgreementDao()
                            .forBook(account.accountKey, bookUrl).single()
                        database.bookOrbitAnnotationAgreementDao().delete(
                            old.accountKey, old.bookUrl, old.kind, old.remoteId,
                        )
                        engine.saveWithPendingAnnotationCreate(
                            ctx,
                            mark.copy(note = "new draft"),
                            cfi,
                        )
                    }
                    MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()
                }
                else -> MockResponse(code = 404)
            }
        }
        engine.enqueueCreate(ctx, mark.id, cfi, quote, mark.tint, mark.note, "One")

        val queued = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(BookOrbitAnnotationSync.OP_CREATE, queued.pendingOp)
        assertEquals("new draft", JSONObject(queued.pendingPayload!!).getString("note"))
        assertEquals(2, getCount)
    }

    @Test
    fun `newer local delete committed while PATCH is in flight is preserved on ack`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "v1")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // Local edits to v2, then while PATCH is in flight, reader deletes the mark.
        engine.saveWithPendingUpdate(ctx, imported.copy(note = "v2"))
        web.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                if (request.method == "PATCH") {
                    runBlocking { engine.deleteWithPendingDelete(ctx, imported.copy(note = "v2")) }
                    return MockResponse(code = 200, body = remoteRow(10, note = "v2").toString())
                }
                return listResponse(remoteRow(10, note = "v1"))
            }
        }
        engine.flushPending(ctx, imported.id)

        val agr = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(BookOrbitAnnotationSync.OP_DELETE, agr.pendingOp)
    }

    @Test
    fun `concurrent local note edit retains OP_UPDATE after remote tint-only reconciliation`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = null, color = "#38BDF8")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // Remote changes only tint while reader commits a note edit.
        val greenHex = BookOrbitAnnotationImport.hexFor(HighlightTint.GREEN)
        database.annotationDao().upsert(imported.copy(kind = AnnotationKind.NOTE.name, note = "concurrent note"))
        web.enqueue(listResponse(remoteRow(10, note = null, color = greenHex)))
        engine.syncAnnotations(ctx) { placer(it) }

        val agr = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(BookOrbitAnnotationSync.OP_UPDATE, agr.pendingOp)
        assertEquals(greenHex, agr.lastColor)
        assertEquals("concurrent note", database.annotationDao().forBook(bookUrl).single().note)
    }

    @Test
    fun `offline delete preserves a remote note edit instead of deleting it`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "original")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // Reader deletes locally offline (flushPending never runs).
        engine.deleteWithPendingDelete(ctx, imported)

        // Meanwhile another device edited the note on BookOrbit.
        web.enqueue(listResponse(remoteRow(10, note = "other device edit")))
        engine.syncAnnotations(ctx) { placer(it) }

        // Must NOT send DELETE; the edited remote note is preserved locally instead.
        var deleteCount = 0
        repeat(web.requestCount) { if (web.takeRequest().method == "DELETE") deleteCount++ }
        assertEquals(0, deleteCount)
        val restored = database.annotationDao().forBook(bookUrl).single()
        assertEquals("other device edit", restored.note)
    }

    @Test
    fun `create finishing after local removal persists OP_DELETE when immediate cleanup fails`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val mark = localMark(id = "deleted-mid-post", tint = HighlightTint.YELLOW)
        database.annotationDao().upsert(mark)
        val yellowHex = BookOrbitAnnotationImport.hexFor(HighlightTint.YELLOW)

        // While POST is in flight, reader deletes the mark locally; immediate DELETE fails (503).
        web.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse = when (request.method) {
                "POST" -> {
                    runBlocking { engine.deleteWithPendingDelete(ctx, mark) }
                    MockResponse(code = 201, body = remoteRow(91, note = null, color = yellowHex).toString())
                }
                "DELETE" -> MockResponse(code = 503)
                else -> listResponse()
            }
        }
        engine.enqueueCreate(ctx, mark.id, cfi, quote, mark.tint, null, "One")

        // OP_DELETE must remain persisted for remoteId 91 so the next sync deletes it instead of re-importing.
        val agr = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(91L, agr.remoteId)
        assertEquals(BookOrbitAnnotationSync.OP_DELETE, agr.pendingOp)
    }

    @Test
    fun `offline bookmark delete preserves a remote bookmark note instead of deleting it`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(bookmarkRow(7)))
        engine.syncBookmarks(ctx) { bookmarkPlacer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // Reader deletes bookmark locally offline.
        engine.deleteWithPendingDelete(ctx, imported)

        // Meanwhile another device added a note to that bookmark on BookOrbit.
        val notedBookmark = bookmarkRow(7).put("note", "important place")
        web.enqueue(listResponse(notedBookmark))
        engine.syncBookmarks(ctx) { bookmarkPlacer(it) }

        var deleteCount = 0
        repeat(web.requestCount) { if (web.takeRequest().method == "DELETE") deleteCount++ }
        assertEquals(0, deleteCount)
        assertEquals(1, database.annotationDao().forBook(bookUrl).size)
    }

    @Test
    fun `note cleared during baseline GET is not posted by flushPendingCreate`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val mark = localMark(id = "edited-during-get", kind = AnnotationKind.NOTE, note = "secret draft")
        database.annotationDao().upsert(mark)
        val yellowHex = BookOrbitAnnotationImport.hexFor(HighlightTint.YELLOW)

        var postedBody: JSONObject? = null
        web.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse = when (request.method) {
                "GET" -> {
                    // Reader clears the note while the baseline GET is in flight.
                    runBlocking {
                        engine.saveWithPendingUpdate(ctx, mark.copy(kind = AnnotationKind.HIGHLIGHT.name, note = null))
                    }
                    listResponse()
                }
                "POST" -> {
                    postedBody = JSONObject(request.body!!.utf8())
                    MockResponse(code = 201, body = remoteRow(95, note = null, color = yellowHex).toString())
                }
                else -> MockResponse(code = 404)
            }
        }
        engine.enqueueCreate(ctx, mark.id, cfi, quote, mark.tint, "secret draft", "One")

        assertNotNull(postedBody)
        assertTrue(!postedBody!!.has("note") || postedBody!!.isNull("note"))
    }

    @Test
    fun `deduplicated bookmark create removed in flight does not delete the pre-existing bookmark`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val localBm = localMark(id = "bm-dedupe", kind = AnnotationKind.BOOKMARK)
        database.annotationDao().upsert(localBm)
        val existingRemote = bookmarkRow(77, cfi = "epubcfi(/6/2!/4/4/1:0)", title = "One")
            .put("note", "other device note")

        var deleteCount = 0
        web.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse = when (request.method) {
                "GET" -> listResponse(existingRemote)
                "POST" -> {
                    runBlocking { engine.deleteWithPendingDelete(ctx, localBm) }
                    MockResponse(code = 201, body = existingRemote.toString())
                }
                "DELETE" -> {
                    deleteCount++
                    MockResponse(code = 204)
                }
                else -> MockResponse(code = 404)
            }
        }
        engine.enqueueBookmarkCreate(ctx, localBm.id, "epubcfi(/6/2!/4/4/1:0)", "One")

        assertEquals(0, deleteCount)
        assertTrue(database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).isEmpty())
    }

    @Test
    fun `rate-limited create (429) stays queued as unsent and succeeds on next sync`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val mark = localMark(id = "rate-limited-1", tint = HighlightTint.YELLOW)
        database.annotationDao().upsert(mark)
        val yellowHex = BookOrbitAnnotationImport.hexFor(HighlightTint.YELLOW)

        // Baseline GET succeeds, POST returns 429 (rate limited).
        web.enqueue(listResponse())
        web.enqueue(MockResponse(code = 429))
        engine.enqueueCreate(ctx, mark.id, cfi, quote, mark.tint, null, "One")

        val queued = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(BookOrbitAnnotationSync.OP_CREATE, queued.pendingOp)
        assertEquals(false, JSONObject(queued.pendingPayload!!).getBoolean("sent"))

        // Next sync retries and succeeds.
        web.enqueue(listResponse())
        web.enqueue(MockResponse(code = 201, body = remoteRow(61, note = null, color = yellowHex).toString()))
        engine.syncAnnotations(ctx) { placer(it) }

        val agreed = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(61L, agreed.remoteId)
        assertNull(agreed.pendingOp)
    }

    @Test
    fun `uncertain create matched after local deletion does not delete the remote row`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val mark = localMark(id = "deleted-uncertain", kind = AnnotationKind.NOTE, note = "gone soon")
        database.annotationDao().upsert(mark)
        val yellowHex = BookOrbitAnnotationImport.hexFor(HighlightTint.YELLOW)

        // Baseline GET succeeds, POST drops response, immediate settlement GET drops.
        web.enqueue(listResponse())
        web.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        web.enqueue(MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build())
        engine.enqueueCreate(ctx, mark.id, cfi, quote, mark.tint, "gone soon", "One")

        // Local mark is deleted while sent OP_CREATE row remains.
        database.annotationDao().delete(mark)

        // Next sync sees matching row 99 (could be another device's identical highlight):
        // must NOT send DELETE based on a content match alone.
        web.enqueue(listResponse(remoteRow(99, note = "gone soon", color = yellowHex)))
        engine.syncAnnotations(ctx) { placer(it) }

        var deleteCount = 0
        repeat(web.requestCount) { if (web.takeRequest().method == "DELETE") deleteCount++ }
        assertEquals(0, deleteCount)
    }

    @Test
    fun `local edit and delete commit even when BookOrbit binding is stale`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val mark1 = localMark(id = "stale-edit", note = "before")
        val mark2 = localMark(id = "stale-delete", note = "gone")
        database.annotationDao().upsert(mark1)
        database.annotationDao().upsert(mark2)

        // Disconnect account so ctx is stale.
        database.remoteServerDao().delete()

        engine.saveWithPendingUpdate(ctx, mark1.copy(note = "after"))
        engine.deleteWithPendingDelete(ctx, mark2)

        assertEquals("after", database.annotationDao().byId("stale-edit")?.note)
        assertNull(database.annotationDao().byId("stale-delete"))
    }

    @Test
    fun `rebinding to another EPUB revalidates existing imported mark locator and note`() = runBlocking {
        val ctxOld = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "old note")))
        engine.syncAnnotations(ctxOld) { placer(it) }

        // Rebind to new EPUB edition (fileId 9999).
        database.bookOrbitBindingDao().write(
            BookOrbitBinding(
                account.accountKey, bookUrl, 2272, 9999, "epub", null, null, 3,
                BookOrbitBindingState.DOWNLOADED.name, 2,
            ),
        )
        val ctxNew = cfis.capture(bookUrl)
        val newLocator = """{"href":"OEBPS/new-edition.xhtml","type":"application/xhtml+xml"}"""
        web.enqueue(listResponse(remoteRow(10, note = "updated remote note")))
        engine.syncAnnotations(ctxNew) { row -> placer(row).copy(locatorJson = newLocator) }

        val derivedId = BookOrbitAnnotationImport.localId(account.accountKey, 10)
        val revalidated = database.annotationDao().byId(derivedId)
        assertNotNull(revalidated)
        assertEquals(newLocator, revalidated!!.locatorJson)
        assertEquals("updated remote note", revalidated.note)
    }

    @Test
    fun `rebind keeps a note edited while placement was suspended`() = runBlocking {
        val ctxOld = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "old note")))
        engine.syncAnnotations(ctxOld) { placer(it) }
        val derivedId = BookOrbitAnnotationImport.localId(account.accountKey, 10)

        database.bookOrbitBindingDao().write(
            BookOrbitBinding(
                account.accountKey, bookUrl, 2272, 9999, "epub", null, null, 3,
                BookOrbitBindingState.DOWNLOADED.name, 2,
            ),
        )
        val ctxNew = cfis.capture(bookUrl)

        // The reader edits the note while the rebind's placement is suspended.
        web.enqueue(listResponse(remoteRow(10, note = "remote note")))
        engine.syncAnnotations(ctxNew) { row ->
            database.annotationDao().byId(derivedId)?.let {
                database.annotationDao().upsert(it.copy(note = "edited during placement"))
            }
            placer(row)
        }

        val notes = database.annotationDao().forBook(bookUrl).mapNotNull { it.note }.toSet()
        assertEquals(setOf("remote note", "edited during placement"), notes)
    }

    @Test
    fun `annotation placement finishing after a local delete does not bring it back`() = runBlocking {
        val ctxOld = cfis.capture(bookUrl)
        val engine = sync()
        web.enqueue(listResponse(remoteRow(10, note = "keep out")))
        engine.syncAnnotations(ctxOld) { placer(it) }
        val mark = database.annotationDao().forBook(bookUrl).single()

        database.bookOrbitBindingDao().write(
            BookOrbitBinding(
                account.accountKey, bookUrl, 2272, 9999, "epub", null, null, 3,
                BookOrbitBindingState.DOWNLOADED.name, 2,
            ),
        )
        val ctxNew = cfis.capture(bookUrl)
        web.enqueue(listResponse(remoteRow(10, note = "keep out")))
        engine.syncAnnotations(ctxNew) { row ->
            engine.deleteWithPendingDelete(ctxNew, mark)
            placer(row).copy(locatorJson = "new-edition")
        }

        assertNull(database.annotationDao().byId(mark.id))
        val link = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(BookOrbitAnnotationSync.OP_DELETE, link.pendingOp)
        assertEquals(ctxOld.fileId, link.fileId)
    }

    @Test
    fun `bookmark placement finishing after a local delete does not bring it back`() = runBlocking {
        val ctxOld = cfis.capture(bookUrl)
        val engine = sync()
        web.enqueue(listResponse(bookmarkRow(7)))
        engine.syncBookmarks(ctxOld) { bookmarkPlacer(it) }
        val bookmark = database.annotationDao().forBook(bookUrl).single()

        database.bookOrbitBindingDao().write(
            BookOrbitBinding(
                account.accountKey, bookUrl, 2272, 9999, "epub", null, null, 3,
                BookOrbitBindingState.DOWNLOADED.name, 2,
            ),
        )
        val ctxNew = cfis.capture(bookUrl)
        web.enqueue(listResponse(bookmarkRow(7)))
        engine.syncBookmarks(ctxNew) { row ->
            engine.deleteWithPendingDelete(ctxNew, bookmark)
            bookmarkPlacer(row).copy(locatorJson = "new-edition")
        }

        assertNull(database.annotationDao().byId(bookmark.id))
        val link = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(BookOrbitAnnotationSync.OP_DELETE, link.pendingOp)
        assertEquals(ctxOld.fileId, link.fileId)
    }

    @Test
    fun `rebind copies the verified placement onto a preserved conflict note`() = runBlocking {
        val ctxOld = cfis.capture(bookUrl)
        val engine = sync()
        web.enqueue(listResponse(remoteRow(10, note = "base")))
        engine.syncAnnotations(ctxOld) { placer(it) }
        val mark = database.annotationDao().forBook(bookUrl).single()
        database.annotationDao().upsert(mark.copy(note = "local copy"))

        database.bookOrbitBindingDao().write(
            BookOrbitBinding(
                account.accountKey, bookUrl, 2272, 9999, "epub", null, null, 3,
                BookOrbitBindingState.DOWNLOADED.name, 2,
            ),
        )
        val ctxNew = cfis.capture(bookUrl)
        val locator = "new-edition-locator"
        web.enqueue(listResponse(remoteRow(10, note = "remote copy")))
        engine.syncAnnotations(ctxNew) { row -> placer(row).copy(locatorJson = locator, chapter = "New chapter") }

        val saved = database.annotationDao().forBook(bookUrl)
        assertEquals(setOf("local copy", "remote copy"), saved.mapNotNull { it.note }.toSet())
        assertTrue(saved.all { it.locatorJson == locator && it.chapter == "New chapter" })
    }

    @Test
    fun `lost PATCH answer does not restore the note the reader moved back to`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "A")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // The reader edits to B; the PATCH arrives but its answer is lost.
        database.annotationDao().upsert(imported.copy(note = "B"))
        web.enqueue(listResponse(remoteRow(10, note = "A")))
        web.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        engine.enqueueUpdate(ctx, imported.id)

        // The reader changes their mind and moves back to A.
        database.annotationDao().upsert(imported.copy(note = "A"))

        // BookOrbit holds B, so the queued PATCH has to send A again rather than
        // read A as already agreed and let reconciliation restore B.
        web.enqueue(listResponse(remoteRow(10, note = "B")))
        web.enqueue(MockResponse(code = 200, body = remoteRow(10, note = "A").toString()))
        engine.syncAnnotations(ctx) { placer(it) }

        val after = database.annotationDao().forBook(bookUrl).single()
        assertEquals("A", after.note)
        var patched: JSONObject? = null
        repeat(web.requestCount) {
            val req = web.takeRequest()
            if (req.method == "PATCH") patched = JSONObject(req.body!!.utf8())
        }
        assertEquals("A", patched!!.getString("note"))
    }

    @Test
    fun `uncertain bookmark delete leaves a bookmark restored under the same id alone`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(bookmarkRow(7, updatedAt = "v1")))
        engine.syncBookmarks(ctx) { bookmarkPlacer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // The reader deletes the bookmark; BookOrbit answers the DELETE with an error.
        web.enqueue(listResponse(bookmarkRow(7, updatedAt = "v1")))
        web.enqueue(MockResponse(code = 503))
        engine.enqueueDelete(ctx, imported.id)

        // Another device restores a bookmark at the same CFI: same id, new version.
        web.enqueue(listResponse(bookmarkRow(7, updatedAt = "v2")))
        engine.syncBookmarks(ctx) { bookmarkPlacer(it) }

        var deleteCount = 0
        repeat(web.requestCount) { if (web.takeRequest().method == "DELETE") deleteCount++ }
        assertEquals(1, deleteCount)
        assertTrue(
            database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl)
                .none { it.pendingOp == BookOrbitAnnotationSync.OP_DELETE },
        )
    }

    @Test
    fun `bookmark delete clears its queue when the complete listing says it is gone`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        web.enqueue(listResponse(bookmarkRow(7)))
        engine.syncBookmarks(ctx) { bookmarkPlacer(it) }
        val bookmark = database.annotationDao().forBook(bookUrl).single()

        engine.deleteWithPendingDelete(ctx, bookmark)
        web.enqueue(listResponse())
        engine.flushPending(ctx, bookmark.id)

        assertTrue(database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).isEmpty())
        var deletes = 0
        repeat(web.requestCount) { if (web.takeRequest().method == "DELETE") deletes++ }
        assertEquals(0, deletes)
    }

    @Test
    fun `rebind keeps the local id of a mark first created here`() = runBlocking {
        val ctxOld = cfis.capture(bookUrl)
        val engine = sync()
        val mark = localMark(id = "made-here", tint = HighlightTint.YELLOW)
        database.annotationDao().upsert(mark)
        val yellowHex = BookOrbitAnnotationImport.hexFor(HighlightTint.YELLOW)

        web.enqueue(listResponse())
        web.enqueue(MockResponse(code = 201, body = remoteRow(42, note = null, color = yellowHex).toString()))
        engine.enqueueCreate(ctxOld, mark.id, cfi, quote, mark.tint, null, "One")

        // Rebind to another edition; BookOrbit lists the same row for the new file.
        database.bookOrbitBindingDao().write(
            BookOrbitBinding(
                account.accountKey, bookUrl, 2272, 9999, "epub", null, null, 3,
                BookOrbitBindingState.DOWNLOADED.name, 2,
            ),
        )
        val ctxNew = cfis.capture(bookUrl)
        web.enqueue(listResponse(remoteRow(42, note = null, color = yellowHex)))
        engine.syncAnnotations(ctxNew) { placer(it) }

        assertEquals(listOf("made-here"), database.annotationDao().forBook(bookUrl).map { it.id })
        val link = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals("made-here", link.localId)
        assertEquals(9999L, link.fileId)
    }

    @Test
    fun `repeated failing PATCH keeps a single copy of the remote note`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "original")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()
        database.annotationDao().upsert(imported.copy(note = "local edit"))

        // The listing keeps showing the other device's note while every PATCH fails.
        repeat(2) {
            web.enqueue(listResponse(remoteRow(10, note = "other device edit")))
            web.enqueue(MockResponse(code = 503))
            engine.enqueueUpdate(ctx, imported.id)
        }

        val notes = database.annotationDao().forBook(bookUrl).mapNotNull { it.note }
        assertEquals(1, notes.count { it == "other device edit" })
        assertEquals(2, notes.size)
    }

    @Test
    fun `note cleared during the baseline read is not posted`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val mark = localMark(id = "cleared-mid-get", kind = AnnotationKind.NOTE, note = "secret draft")
        database.annotationDao().upsert(mark)
        val yellowHex = BookOrbitAnnotationImport.hexFor(HighlightTint.YELLOW)

        var postedBody: JSONObject? = null
        web.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse = when (request.method) {
                "GET" -> {
                    // Cleared straight in the database, leaving the queued create as it was.
                    runBlocking {
                        database.annotationDao().upsert(mark.copy(kind = AnnotationKind.HIGHLIGHT.name, note = null))
                    }
                    listResponse()
                }
                "POST" -> {
                    postedBody = JSONObject(request.body!!.utf8())
                    MockResponse(code = 201, body = remoteRow(96, note = null, color = yellowHex).toString())
                }
                else -> MockResponse(code = 404)
            }
        }
        engine.enqueueCreate(ctx, mark.id, cfi, quote, mark.tint, "secret draft", "One")

        assertNotNull(postedBody)
        assertTrue(!postedBody!!.has("note") || postedBody!!.isNull("note"))
    }

    @Test
    fun `pending update for a row missing from the complete listing is unlinked without a PATCH`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "old")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // Edited locally while offline, and deleted on BookOrbit meanwhile.
        engine.saveWithPendingUpdate(ctx, imported.copy(note = "edited"))
        web.enqueue(listResponse())
        engine.syncAnnotations(ctx) { placer(it) }

        var patchCount = 0
        repeat(web.requestCount) { if (web.takeRequest().method == "PATCH") patchCount++ }
        assertEquals(0, patchCount)
        assertEquals("edited", database.annotationDao().forBook(bookUrl).single().note)
        assertTrue(database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).isEmpty())
    }

    @Test
    fun `bookmark create answered with an id already linked here keeps one bookmark`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val cfi = "epubcfi(/6/2!/4/4/1:0)"

        // Another device's bookmark at this CFI is already imported and linked.
        web.enqueue(listResponse(bookmarkRow(7, cfi = cfi, title = "One")))
        engine.syncBookmarks(ctx) { bookmarkPlacer(it) }

        // A bookmark queued offline for the same CFI posts, and BookOrbit answers
        // with that same row.
        val localBm = localMark(id = "bm-queued", kind = AnnotationKind.BOOKMARK)
        database.annotationDao().upsert(localBm)
        web.enqueue(listResponse(bookmarkRow(7, cfi = cfi, title = "One")))
        web.enqueue(MockResponse(code = 201, body = bookmarkRow(7, cfi = cfi, title = "One").toString()))
        engine.enqueueBookmarkCreate(ctx, localBm.id, cfi, "One")

        assertEquals(listOf("bm-queued"), database.annotationDao().forBook(bookUrl).map { it.id })
        val links = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl)
        assertEquals(listOf("bm-queued"), links.map { it.localId })
    }

    @Test
    fun `saveWithPendingCreate commits the bookmark and its queued create together`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val mark = localMark(id = "bm-atomic", kind = AnnotationKind.BOOKMARK)
        val cfi = "epubcfi(/6/2!/4/4/1:0)"

        engine.saveWithPendingCreate(ctx, mark, cfi, "One")

        assertEquals(mark.id, database.annotationDao().byId(mark.id)?.id)
        val queued = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(BookOrbitAnnotationSync.OP_CREATE, queued.pendingOp)
        assertTrue(queued.remoteId < 0)

        // The queued create drains on the next open, as any other pending write does.
        web.enqueue(listResponse())
        web.enqueue(MockResponse(code = 201, body = bookmarkRow(13, cfi = cfi, title = "One").toString()))
        engine.syncBookmarks(ctx) { bookmarkPlacer(it) }

        val agreed = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(13L, agreed.remoteId)
        assertEquals(mark.id, agreed.localId)
    }

    @Test
    fun `note saved over an edit imported while the editor was open keeps both`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "original")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // A remote edit lands while the reader has the note editor open on "original".
        web.enqueue(listResponse(remoteRow(10, note = "remote edit")))
        engine.syncAnnotations(ctx) { placer(it) }
        assertEquals("remote edit", database.annotationDao().byId(imported.id)?.note)

        // Saving the draft replaces the agreed note but keeps the edit it never saw.
        web.enqueue(listResponse(remoteRow(10, note = "remote edit")))
        web.enqueue(MockResponse(code = 200, body = remoteRow(10, note = "my edit").toString()))
        engine.saveNoteWithPendingUpdate(
            ctx,
            imported.copy(kind = AnnotationKind.NOTE.name, note = "my edit"),
            openedNote = "original",
        )
        engine.flushPending(ctx, imported.id)

        val notes = database.annotationDao().forBook(bookUrl).mapNotNull { it.note }.toSet()
        assertEquals(setOf("my edit", "remote edit"), notes)
    }

    @Test
    fun `rebind keeps a note and tint the reader changed since the previous edition`() = runBlocking {
        val ctxOld = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "base", color = "#38BDF8")))
        engine.syncAnnotations(ctxOld) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // The reader reworks the note and picks another tint; neither of them
        // reached BookOrbit before the book was rebound to another edition.
        database.annotationDao().upsert(imported.copy(note = "my rework", tint = HighlightTint.GREEN.name))

        database.bookOrbitBindingDao().write(
            BookOrbitBinding(
                account.accountKey, bookUrl, 2272, 9999, "epub", null, null, 3,
                BookOrbitBindingState.DOWNLOADED.name, 2,
            ),
        )
        val ctxNew = cfis.capture(bookUrl)
        web.enqueue(listResponse(remoteRow(10, note = "base", color = "#38BDF8")))
        engine.syncAnnotations(ctxNew) { placer(it) }

        val marks = database.annotationDao().forBook(bookUrl)
        assertEquals(listOf("my rework"), marks.mapNotNull { it.note })
        assertEquals(HighlightTint.GREEN.name, marks.single().tint)
        val link = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(BookOrbitAnnotationSync.OP_UPDATE, link.pendingOp)
        assertEquals(9999L, link.fileId)
    }

    @Test
    fun `rebind with only a remote note change keeps one mark`() = runBlocking {
        val ctxOld = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "base")))
        engine.syncAnnotations(ctxOld) { placer(it) }

        database.bookOrbitBindingDao().write(
            BookOrbitBinding(
                account.accountKey, bookUrl, 2272, 9999, "epub", null, null, 3,
                BookOrbitBindingState.DOWNLOADED.name, 2,
            ),
        )
        val ctxNew = cfis.capture(bookUrl)
        web.enqueue(listResponse(remoteRow(10, note = "new remote note")))
        engine.syncAnnotations(ctxNew) { placer(it) }

        val marks = database.annotationDao().forBook(bookUrl)
        assertEquals(1, marks.size)
        assertEquals("new remote note", marks.single().note)
        val link = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertNull(link.pendingOp)
    }

    @Test
    fun `rebind carries a queued annotation delete instead of re-importing`() = runBlocking {
        val ctxOld = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "gone soon")))
        engine.syncAnnotations(ctxOld) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()
        engine.deleteWithPendingDelete(ctxOld, imported)
        assertTrue(database.annotationDao().forBook(bookUrl).isEmpty())

        database.bookOrbitBindingDao().write(
            BookOrbitBinding(
                account.accountKey, bookUrl, 2272, 9999, "epub", null, null, 3,
                BookOrbitBindingState.DOWNLOADED.name, 2,
            ),
        )
        val ctxNew = cfis.capture(bookUrl)
        web.enqueue(listResponse(remoteRow(10, note = "gone soon")))
        engine.syncAnnotations(ctxNew) { placer(it) }

        assertTrue(database.annotationDao().forBook(bookUrl).isEmpty())
        val link = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(BookOrbitAnnotationSync.OP_DELETE, link.pendingOp)
        assertEquals(9999L, link.fileId)
    }

    @Test
    fun `rebind carries a queued bookmark delete instead of re-importing`() = runBlocking {
        val ctxOld = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(bookmarkRow(7)))
        engine.syncBookmarks(ctxOld) { bookmarkPlacer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()
        engine.deleteWithPendingDelete(ctxOld, imported)
        assertTrue(database.annotationDao().forBook(bookUrl).isEmpty())

        database.bookOrbitBindingDao().write(
            BookOrbitBinding(
                account.accountKey, bookUrl, 2272, 9999, "epub", null, null, 3,
                BookOrbitBindingState.DOWNLOADED.name, 2,
            ),
        )
        val ctxNew = cfis.capture(bookUrl)
        web.enqueue(listResponse(bookmarkRow(7)))
        engine.syncBookmarks(ctxNew) { bookmarkPlacer(it) }

        assertTrue(database.annotationDao().forBook(bookUrl).isEmpty())
        val link = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(BookOrbitAnnotationSync.OP_DELETE, link.pendingOp)
        assertEquals(9999L, link.fileId)
    }

    @Test
    fun `lost bookmark create answer matched to an already linked row keeps one bookmark`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val bookmarkCfi = "epubcfi(/6/4!/4/4/1:0)"

        // Another device's bookmark on this page is already here.
        web.enqueue(listResponse(bookmarkRow(7, cfi = bookmarkCfi)))
        engine.syncBookmarks(ctx) { bookmarkPlacer(it) }

        // The reader bookmarks the same page: BookOrbit dedupes to row 7 and the answer is lost.
        val mine = localMark(id = "bm-mine", kind = AnnotationKind.BOOKMARK)
        database.annotationDao().upsert(mine)
        web.enqueue(listResponse(bookmarkRow(7, cfi = bookmarkCfi)))
        web.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        engine.enqueueBookmarkCreate(ctx, mine.id, bookmarkCfi, "One")

        web.enqueue(listResponse(bookmarkRow(7, cfi = bookmarkCfi)))
        engine.syncBookmarks(ctx) { bookmarkPlacer(it) }

        assertEquals(listOf("bm-mine"), database.annotationDao().forBook(bookUrl).map { it.id })
        val link = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(7L, link.remoteId)
        assertEquals("bm-mine", link.localId)
    }

    @Test
    fun `deduplicated create answered for a linked row keeps the other bookmark after local removal`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val bookmarkCfi = "epubcfi(/6/4!/4/4/1:0)"

        web.enqueue(listResponse(bookmarkRow(7, cfi = bookmarkCfi)))
        engine.syncBookmarks(ctx) { bookmarkPlacer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        val mine = localMark(id = "bm-gone", kind = AnnotationKind.BOOKMARK)
        database.annotationDao().upsert(mine)
        web.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse = when (request.method) {
                "GET" -> listResponse(bookmarkRow(7, cfi = bookmarkCfi))
                "POST" -> {
                    // The reader takes the new bookmark off again while its POST is in flight.
                    runBlocking { engine.deleteWithPendingDelete(ctx, mine) }
                    MockResponse(code = 201, body = bookmarkRow(7, cfi = bookmarkCfi).toString())
                }
                "DELETE" -> MockResponse(code = 204)
                else -> MockResponse(code = 404)
            }
        }
        engine.enqueueBookmarkCreate(ctx, mine.id, bookmarkCfi, "One")

        assertEquals(listOf(imported.id), database.annotationDao().forBook(bookUrl).map { it.id })
        val link = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(7L, link.remoteId)
        assertEquals(imported.id, link.localId)
    }

    @Test
    fun `saveWithPendingAnnotationCreate commits the note and its queued create together`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val greenHex = BookOrbitAnnotationImport.hexFor(HighlightTint.GREEN)
        val note = localMark(
            id = "note-atomic", kind = AnnotationKind.NOTE, note = "my thought", tint = HighlightTint.GREEN,
        )

        engine.saveWithPendingAnnotationCreate(ctx, note, cfi)

        assertEquals(note.id, database.annotationDao().byId(note.id)?.id)
        val queued = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(BookOrbitAnnotationSync.OP_CREATE, queued.pendingOp)
        assertTrue(queued.remoteId < 0)
        assertEquals("my thought", queued.lastNote)

        // The queued create drains on the next open, as any other pending write does.
        web.enqueue(listResponse())
        web.enqueue(MockResponse(code = 201, body = remoteRow(31, note = "my thought", color = greenHex).toString()))
        engine.syncAnnotations(ctx) { placer(it) }

        val agreed = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(31L, agreed.remoteId)
        assertEquals(note.id, agreed.localId)
    }

    @Test
    fun `note editor left on its colour keeps the tint BookOrbit changed meanwhile`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        val greenHex = BookOrbitAnnotationImport.hexFor(HighlightTint.GREEN)

        web.enqueue(listResponse(remoteRow(10, note = "original", color = "#38BDF8")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()
        assertEquals(HighlightTint.BLUE.name, imported.tint)

        // BookOrbit recolours the mark while the reader has the note editor open on blue.
        web.enqueue(listResponse(remoteRow(10, note = "original", color = greenHex)))
        engine.syncAnnotations(ctx) { placer(it) }
        assertEquals(HighlightTint.GREEN.name, database.annotationDao().byId(imported.id)?.tint)

        // The reader only edits the words, so the editor hands back the blue it opened on.
        web.enqueue(listResponse(remoteRow(10, note = "original", color = greenHex)))
        web.enqueue(MockResponse(code = 200, body = remoteRow(10, note = "my words", color = greenHex).toString()))
        engine.saveNoteWithPendingUpdate(
            ctx,
            imported.copy(kind = AnnotationKind.NOTE.name, note = "my words", tint = HighlightTint.BLUE.name),
            openedNote = "original",
            openedTint = HighlightTint.BLUE.name,
        )
        engine.flushPending(ctx, imported.id)

        assertEquals(HighlightTint.GREEN.name, database.annotationDao().byId(imported.id)?.tint)
        var patched: JSONObject? = null
        repeat(web.requestCount) {
            val request = web.takeRequest()
            if (request.method == "PATCH") patched = JSONObject(request.body!!.utf8())
        }
        assertNull(patched!!.opt("color"))
    }

    @Test
    fun `saving only the tint keeps the note and place a sync imported meanwhile`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "old draft")))
        engine.syncAnnotations(ctx) { placer(it) }
        val opened = database.annotationDao().forBook(bookUrl).single()

        // A sync imports a newer note and re-places the mark while the editor is open.
        val replaced = opened.copy(
            note = "newer remote",
            locatorJson = """{"href":"OEBPS/chapter2.xhtml","type":"application/xhtml+xml"}""",
        )
        database.annotationDao().upsert(replaced)

        // The reader only picks another tint and saves.
        val picked = HighlightTint.values().first { it.name != opened.tint }
        engine.saveNoteWithPendingUpdate(
            ctx,
            opened.copy(tint = picked.name),
            openedNote = "old draft",
            openedTint = opened.tint,
        )

        val saved = database.annotationDao().forBook(bookUrl).single()
        assertEquals("newer remote", saved.note)
        assertEquals(replaced.locatorJson, saved.locatorJson)
        assertEquals(picked.name, saved.tint)
    }

    @Test
    fun `deleting after switching editions queues the delete on the previous link`() = runBlocking {
        val ctxOld = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "gone soon")))
        engine.syncAnnotations(ctxOld) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        database.bookOrbitBindingDao().write(
            BookOrbitBinding(
                account.accountKey, bookUrl, 2272, 9999, "epub", null, null, 3,
                BookOrbitBindingState.DOWNLOADED.name, 2,
            ),
        )
        val ctxNew = cfis.capture(bookUrl)
        engine.deleteWithPendingDelete(ctxNew, imported)
        engine.flushPending(ctxNew, imported.id)

        assertTrue(database.annotationDao().forBook(bookUrl).isEmpty())
        val link = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(BookOrbitAnnotationSync.OP_DELETE, link.pendingOp)
        assertEquals(2598L, link.fileId)
        var deleteCount = 0
        repeat(web.requestCount) { if (web.takeRequest().method == "DELETE") deleteCount++ }
        assertEquals(0, deleteCount)
    }

    @Test
    fun `edit after switching editions stays queued on its previous link`() = runBlocking {
        val ctxOld = cfis.capture(bookUrl)
        val engine = sync()
        web.enqueue(listResponse(remoteRow(10, note = "before")))
        engine.syncAnnotations(ctxOld) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        database.bookOrbitBindingDao().write(
            BookOrbitBinding(
                account.accountKey, bookUrl, 2272, 9999, "epub", null, null, 3,
                BookOrbitBindingState.DOWNLOADED.name, 2,
            ),
        )
        val ctxNew = cfis.capture(bookUrl)
        val before = web.requestCount
        engine.saveWithPendingUpdate(ctxNew, imported.copy(note = "after"))
        engine.flushPending(ctxNew, imported.id)

        assertEquals("after", database.annotationDao().byId(imported.id)?.note)
        assertEquals(before, web.requestCount)
        val link = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(BookOrbitAnnotationSync.OP_UPDATE, link.pendingOp)
        assertEquals(ctxOld.fileId, link.fileId)
    }

    @Test
    fun `rebind settles a lost PATCH before merging the mark back onto the new edition`() = runBlocking {
        val ctxOld = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "A")))
        engine.syncAnnotations(ctxOld) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // The reader edits to B; BookOrbit takes the PATCH but its answer is lost.
        database.annotationDao().upsert(imported.copy(note = "B"))
        web.enqueue(listResponse(remoteRow(10, note = "A")))
        web.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        engine.enqueueUpdate(ctxOld, imported.id)

        // They change their mind and go back to A before opening the other edition.
        database.annotationDao().upsert(imported.copy(note = "A"))

        database.bookOrbitBindingDao().write(
            BookOrbitBinding(
                account.accountKey, bookUrl, 2272, 9999, "epub", null, null, 3,
                BookOrbitBindingState.DOWNLOADED.name, 2,
            ),
        )
        val ctxNew = cfis.capture(bookUrl)
        web.enqueue(listResponse(remoteRow(10, note = "B")))
        engine.syncAnnotations(ctxNew) { placer(it) }

        assertEquals("A", database.annotationDao().forBook(bookUrl).single().note)
        val link = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals("B", link.lastNote)
        assertEquals(BookOrbitAnnotationSync.OP_UPDATE, link.pendingOp)
    }

    @Test
    fun `queued update whose row is gone from the listing removes the unchanged local mark`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val fired = mutableSetOf<String>()
        val engine = sync(onLocalChanged = { fired += it })

        web.enqueue(listResponse(remoteRow(10, note = "kept")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // Saving the editor without changing anything still queues an update.
        engine.saveWithPendingUpdate(ctx, imported)
        fired.clear()
        web.enqueue(listResponse())
        engine.syncAnnotations(ctx) { placer(it) }

        assertTrue(database.annotationDao().forBook(bookUrl).isEmpty())
        assertTrue(database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).isEmpty())
        assertEquals(setOf(bookUrl), fired)
    }

    @Test
    fun `lost PATCH answer does not cancel the delete that follows it`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "A")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        // The reader edits to B; BookOrbit takes the PATCH but its answer is lost.
        database.annotationDao().upsert(imported.copy(note = "B"))
        web.enqueue(listResponse(remoteRow(10, note = "A")))
        web.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        engine.enqueueUpdate(ctx, imported.id)

        // They then delete the mark: the B on BookOrbit is this device's own text.
        val edited = database.annotationDao().forBook(bookUrl).single()
        web.enqueue(listResponse(remoteRow(10, note = "B")))
        web.enqueue(MockResponse(code = 204))
        engine.deleteWithPendingDelete(ctx, edited)
        engine.flushPending(ctx, edited.id)

        assertTrue(database.annotationDao().forBook(bookUrl).isEmpty())
        assertTrue(database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).isEmpty())
        var deleteCount = 0
        repeat(web.requestCount) { if (web.takeRequest().method == "DELETE") deleteCount++ }
        assertEquals(1, deleteCount)
    }

    @Test
    fun `coalescing a duplicate bookmark signals the deletion once it has committed`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val fired = mutableSetOf<String>()
        val engine = sync(onLocalChanged = { fired += it })
        val bookmarkCfi = "epubcfi(/6/2!/4/4/1:0)"

        web.enqueue(listResponse(bookmarkRow(7, cfi = bookmarkCfi, title = "One")))
        engine.syncBookmarks(ctx) { bookmarkPlacer(it) }
        fired.clear()

        val localBm = localMark(id = "bm-queued", kind = AnnotationKind.BOOKMARK)
        database.annotationDao().upsert(localBm)
        web.enqueue(listResponse(bookmarkRow(7, cfi = bookmarkCfi, title = "One")))
        web.enqueue(MockResponse(code = 201, body = bookmarkRow(7, cfi = bookmarkCfi, title = "One").toString()))
        engine.enqueueBookmarkCreate(ctx, localBm.id, bookmarkCfi, "One")

        assertEquals(listOf("bm-queued"), database.annotationDao().forBook(bookUrl).map { it.id })
        assertEquals(setOf(bookUrl), fired)
    }

    @Test
    fun `notebook edit and delete commit with their pending ops in one transaction`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "a"), remoteRow(11, note = "b")))
        engine.syncAnnotations(ctx) { placer(it) }
        val mark10 = database.annotationDao().forBook(bookUrl).single { it.note == "a" }
        val mark11 = database.annotationDao().forBook(bookUrl).single { it.note == "b" }
        val before = web.requestCount

        // Only the local writes: the notebook may be closed before anything is flushed.
        assertEquals(bookUrl, engine.editOrDeleteWithPendingOp(ctx, mark10.id) { it.copy(note = "edited") })
        assertEquals(bookUrl, engine.editOrDeleteWithPendingOp(ctx, mark11.id) { null })

        assertEquals("edited", database.annotationDao().byId(mark10.id)?.note)
        assertNull(database.annotationDao().byId(mark11.id))
        val pending = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl)
            .associateBy { it.remoteId }
        assertEquals(BookOrbitAnnotationSync.OP_UPDATE, pending[10L]?.pendingOp)
        assertEquals(BookOrbitAnnotationSync.OP_DELETE, pending[11L]?.pendingOp)
        assertEquals(before, web.requestCount)

        // The flush that follows the write sends both.
        web.enqueue(listResponse(remoteRow(10, note = "a"), remoteRow(11, note = "b")))
        web.enqueue(MockResponse(code = 200, body = remoteRow(10, note = "edited").toString()))
        engine.flushPending(ctx, mark10.id)
        web.enqueue(listResponse(remoteRow(10, note = "edited"), remoteRow(11, note = "b")))
        web.enqueue(MockResponse(code = 204))
        engine.flushPending(ctx, mark11.id)

        val remaining = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl)
        assertEquals(listOf(10L), remaining.map { it.remoteId })
        assertNull(remaining.single().pendingOp)
    }

    @Test
    fun `notebook tint save keeps a note imported after the editor opened`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        web.enqueue(listResponse(remoteRow(10, note = "opened")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()
        val opened = LibraryNote(
            id = imported.id,
            bookId = imported.bookId,
            title = null,
            author = null,
            kind = imported.kind,
            chapter = imported.chapter,
            passage = imported.text,
            body = imported.note,
            locatorJson = imported.locatorJson,
            tint = imported.tint,
        )

        web.enqueue(listResponse(remoteRow(10, note = "new remote note")))
        engine.syncAnnotations(ctx) { placer(it) }
        val picked = HighlightTint.values().first { it.name != opened.tint }
        assertEquals(bookUrl, engine.editOrDeleteWithPendingOp(ctx, imported.id, opened) { current ->
            current.copy(note = opened.body, tint = picked.name)
        })

        val saved = database.annotationDao().byId(imported.id)
        assertEquals("new remote note", saved?.note)
        assertEquals(picked.name, saved?.tint)
        val agreement = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(BookOrbitAnnotationSync.OP_UPDATE, agreement.pendingOp)
    }

    @Test
    fun `notebook delete after switching editions stays queued on the previous link`() = runBlocking {
        val ctxOld = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "gone soon")))
        engine.syncAnnotations(ctxOld) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        database.bookOrbitBindingDao().write(
            BookOrbitBinding(
                account.accountKey, bookUrl, 2272, 9999, "epub", null, null, 3,
                BookOrbitBindingState.DOWNLOADED.name, 2,
            ),
        )
        val ctxNew = cfis.capture(bookUrl)
        // The row is still listed under the new file, so a delete sent under it would land.
        web.enqueue(listResponse(remoteRow(10, note = "gone soon")))
        web.enqueue(MockResponse(code = 204))
        val before = web.requestCount
        engine.enqueueDelete(ctxNew, imported.id)

        assertEquals(before, web.requestCount)
        var deleteCount = 0
        repeat(web.requestCount) { if (web.takeRequest().method == "DELETE") deleteCount++ }
        assertEquals(0, deleteCount)
        val link = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertEquals(BookOrbitAnnotationSync.OP_DELETE, link.pendingOp)
        assertEquals(2598L, link.fileId)
    }

    @Test
    fun `saving only the tint keeps the note BookOrbit cleared while the editor was open`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()

        web.enqueue(listResponse(remoteRow(10, note = "my words")))
        engine.syncAnnotations(ctx) { placer(it) }
        val opened = database.annotationDao().forBook(bookUrl).single()

        // BookOrbit clears the note; the editor still shows the words it opened on.
        web.enqueue(listResponse(remoteRow(10, note = null)))
        engine.syncAnnotations(ctx) { placer(it) }
        assertNull(database.annotationDao().byId(opened.id)?.note)

        val picked = HighlightTint.values().first { it.name != opened.tint }
        web.enqueue(listResponse(remoteRow(10, note = null)))
        web.enqueue(MockResponse(code = 200, body = remoteRow(10, note = null).toString()))
        engine.saveNoteWithPendingUpdate(
            ctx,
            opened.copy(tint = picked.name),
            openedNote = "my words",
            openedTint = opened.tint,
        )
        engine.flushPending(ctx, opened.id)

        val saved = database.annotationDao().byId(opened.id)
        assertNull(saved?.note)
        assertEquals(AnnotationKind.HIGHLIGHT.name, saved?.kind)
        assertEquals(picked.name, saved?.tint)
        var patched: JSONObject? = null
        repeat(web.requestCount) {
            val request = web.takeRequest()
            if (request.method == "PATCH") patched = JSONObject(request.body!!.utf8())
        }
        // Sending the cleared note again would be harmless; the words the
        // editor opened on would not be.
        assertTrue(patched == null || patched!!.isNull("note"))
    }

    @Test
    fun `unchanged note draft does not recreate a remotely deleted mark`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val engine = sync()
        web.enqueue(listResponse(remoteRow(10, note = "kept")))
        engine.syncAnnotations(ctx) { placer(it) }
        val opened = database.annotationDao().forBook(bookUrl).single()
        database.annotationDao().delete(opened)

        engine.saveNoteWithPendingUpdate(
            ctx,
            opened.copy(kind = AnnotationKind.NOTE.name, note = "kept"),
            openedNote = "kept",
            openedTint = opened.tint,
        )

        assertNull(database.annotationDao().byId(opened.id))
        val agreement = database.bookOrbitAnnotationAgreementDao().forBook(account.accountKey, bookUrl).single()
        assertNull(agreement.pendingOp)
    }

    @Test
    fun `remote note imported during queued tint update signals local change`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val fired = mutableSetOf<String>()
        val engine = sync(onLocalChanged = { fired += it })
        web.enqueue(listResponse(remoteRow(10, note = "opened")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        engine.saveWithPendingUpdate(ctx, imported.copy(tint = HighlightTint.GREEN.name))
        fired.clear()
        web.enqueue(listResponse(remoteRow(10, note = "remote note")))
        web.enqueue(MockResponse(code = 200, body = remoteRow(10, note = "remote note").toString()))
        engine.flushPending(ctx, imported.id)

        assertEquals(setOf(bookUrl), fired)
        assertEquals("remote note", database.annotationDao().byId(imported.id)?.note)
    }

    @Test
    fun `immediate flush signals liseur-sync when the row is gone from the listing`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val fired = mutableSetOf<String>()
        val engine = sync(onLocalChanged = { fired += it })

        web.enqueue(listResponse(remoteRow(10, note = "kept")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()

        engine.saveWithPendingUpdate(ctx, imported)
        fired.clear()
        web.enqueue(listResponse())
        engine.flushPending(ctx, imported.id)

        assertTrue(database.annotationDao().forBook(bookUrl).isEmpty())
        assertEquals(setOf(bookUrl), fired)
    }

    @Test
    fun `enqueueUpdate signals liseur-sync when the row is gone from the listing`() = runBlocking {
        val ctx = cfis.capture(bookUrl)
        val fired = mutableSetOf<String>()
        val engine = sync(onLocalChanged = { fired += it })

        web.enqueue(listResponse(remoteRow(10, note = "kept")))
        engine.syncAnnotations(ctx) { placer(it) }
        val imported = database.annotationDao().forBook(bookUrl).single()
        fired.clear()

        web.enqueue(listResponse())
        engine.enqueueUpdate(ctx, imported.id)

        assertTrue(database.annotationDao().forBook(bookUrl).isEmpty())
        assertEquals(setOf(bookUrl), fired)
    }

    private companion object {
        const val DB = "orbit-annotation-sync-test"
    }
}
