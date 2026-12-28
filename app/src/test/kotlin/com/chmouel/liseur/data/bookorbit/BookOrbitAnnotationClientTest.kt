package com.chmouel.liseur.data.bookorbit

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.calibre.CredentialCipher
import com.chmouel.liseur.data.db.BookOrbitBinding
import com.chmouel.liseur.data.db.BookOrbitBindingState
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.remote.ServerKind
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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class BookOrbitAnnotationClientTest {
    private lateinit var database: LiseurDatabase
    private lateinit var web: MockWebServer
    private val bookUrl = "bookorbit:annotation-test"
    private val cfi = "epubcfi(/6/2!/4/8,/1:22,/3:12)"
    private val quote = "counted the ships that passed"

    @Before
    fun setup() = runBlocking {
        CredentialCipher.keyForTesting = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        app.deleteDatabase(DB)
        database = Room.databaseBuilder(app, LiseurDatabase::class.java, DB).build()
        web = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0) }
        val account = RemoteServer(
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
    private fun client() = BookOrbitAnnotationClient(BookOrbitHttp(BookOrbitSession(database.remoteServerDao())), cfis)

    private fun row(id: Long, cfi: String = this.cfi, text: String = quote, fileId: Long = 2598) = JSONObject()
        .put("id", id).put("bookId", 2272).put("cfi", cfi).put("jumpFileId", fileId)
        .put("text", text).put("color", "#facc15").put("style", "highlight")
        .put("note", JSONObject.NULL).put("origin", "web").put("positionStatus", "exact")

    private fun list(vararg rows: JSONObject) = MockResponse(body = JSONArray(rows.toList()).toString())

    @Test
    fun `a create whose response is lost is sent once and adopted from a later listing`() = runBlocking {
        val context = cfis.capture(bookUrl)
        val client = client()
        // An identical row that already existed must not be mistaken for ours.
        web.enqueue(list(row(7)))
        val baseline = client.annotations(context).map { it.id }.toSet()

        web.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        val payload = client.createPayload(cfi, quote, "#facc15", null, "One", context.fileId)
        val outcome = client.createAnnotation(context, payload)
        assertEquals(BookOrbitAnnotationClient.CreateOutcome.Uncertain, outcome)

        // Restart: nothing is replayed. The next sync lists the book.
        web.enqueue(list(row(7), row(9)))
        val after = client().annotations(cfis.capture(bookUrl))

        assertEquals(3, web.requestCount)
        web.takeRequest()
        val post = web.takeRequest()
        assertEquals("POST", post.method)
        assertEquals(String(payload), post.body!!.utf8())
        assertEquals("/api/v1/books/2272/annotations?readerFileId=2598", web.takeRequest().target)

        val attempt = BookOrbitAnnotationRecovery.Attempt(cfi, quote, context.fileId, baseline, color = "#facc15")
        assertEquals(
            BookOrbitAnnotationRecovery.Settlement.Adopted(9),
            BookOrbitAnnotationRecovery.settle(attempt, after, mapped = setOf(7)),
        )
    }

    @Test
    fun `a bookmark delete with a lost answer is sent only once`() = runBlocking {
        val context = cfis.capture(bookUrl)
        web.enqueue(MockResponse(code = 503))

        assertEquals(BookOrbitHttp.MutationResult.Uncertain, client().deleteBookmark(context, 7))

        assertEquals(1, web.requestCount)
        val request = web.takeRequest()
        assertEquals("DELETE /api/v1/books/2272/bookmarks/7", "${request.method} ${request.target}")
        assertNull(request.headers["Content-Type"])
    }

    @Test
    fun `a lost create that never landed is reported missing, not resent`() = runBlocking {
        val context = cfis.capture(bookUrl)
        web.enqueue(MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build())
        val outcome = client().createAnnotation(
            context, client().createPayload(cfi, quote, null, null, null, context.fileId),
        )
        assertEquals(BookOrbitAnnotationClient.CreateOutcome.Uncertain, outcome)
        assertEquals(1, web.requestCount)

        val attempt = BookOrbitAnnotationRecovery.Attempt(cfi, quote, context.fileId, emptySet(), color = "#facc15")
        assertEquals(
            BookOrbitAnnotationRecovery.Settlement.Missing,
            BookOrbitAnnotationRecovery.settle(attempt, emptyList(), emptySet()),
        )
    }

    @Test
    fun `a concurrent identical create from another client makes the result ambiguous`() {
        val remote = listOf(row(9), row(10)).map(BookOrbitRemoteAnnotation::parse)
        val attempt = BookOrbitAnnotationRecovery.Attempt(cfi, quote, 2598, setOf(7), color = "#facc15")
        assertEquals(
            BookOrbitAnnotationRecovery.Settlement.Ambiguous(listOf(9, 10)),
            BookOrbitAnnotationRecovery.settle(attempt, remote, emptySet()),
        )
    }

    @Test
    fun `a new row elsewhere or on another file is not a candidate`() {
        val remote = listOf(
            row(9, cfi = "epubcfi(/6/2!/4/4,/1:22,/1:51)"),
            row(10, fileId = 9999),
            row(11, text = "counted the ships"),
        ).map(BookOrbitRemoteAnnotation::parse)
        val attempt = BookOrbitAnnotationRecovery.Attempt(cfi, quote, 2598, emptySet(), color = "#facc15")
        assertEquals(
            BookOrbitAnnotationRecovery.Settlement.Missing,
            BookOrbitAnnotationRecovery.settle(attempt, remote, emptySet()),
        )
    }

    @Test
    fun `a row at the same location with a different note or colour is somebody else's mark`() {
        val notedElsewhere = row(9).let {
            JSONObject(it.toString()).put("note", "someone else wrote this")
        }
        val differentColor = row(10).let { JSONObject(it.toString()).put("color", "#38BDF8") }
        val remote = listOf(notedElsewhere, differentColor).map(BookOrbitRemoteAnnotation::parse)
        val attempt = BookOrbitAnnotationRecovery.Attempt(cfi, quote, 2598, emptySet(), color = "#facc15")
        assertEquals(
            BookOrbitAnnotationRecovery.Settlement.Missing,
            BookOrbitAnnotationRecovery.settle(attempt, remote, emptySet()),
        )
    }

    @Test
    fun `a validation refusal is final and a server error is uncertain`() = runBlocking {
        val context = cfis.capture(bookUrl)
        val payload = client().createPayload(cfi, quote, null, null, null, context.fileId)
        web.enqueue(MockResponse(code = 400))
        assertEquals(
            BookOrbitAnnotationClient.CreateOutcome.Rejected(400),
            client().createAnnotation(context, payload),
        )
        web.enqueue(MockResponse(code = 502))
        assertEquals(BookOrbitAnnotationClient.CreateOutcome.Uncertain, client().createAnnotation(context, payload))
    }

    @Test
    fun `a delete of an already deleted annotation counts as done`() = runBlocking {
        web.enqueue(MockResponse(code = 404))
        assertEquals(true, client().deleteAnnotation(cfis.capture(bookUrl), 9))
    }

    @Test
    fun `clearing a note sends only an explicit null`() = runBlocking {
        web.enqueue(MockResponse(code = 200, body = row(9).toString()))
        client().updateAnnotation(cfis.capture(bookUrl), 9, clearNote = true)
        val body = JSONObject(web.takeRequest().body!!.utf8())
        assertEquals(listOf("note"), body.keys().asSequence().toList())
        assertEquals(true, body.isNull("note"))
    }

    @Test
    fun `live listing fixture parses and keeps remote style`() {
        val rows = JSONArray(resource("annotations-live.json"))
        val parsed = (0 until rows.length()).map { BookOrbitRemoteAnnotation.parse(rows.getJSONObject(it)) }
        assertEquals(cfi, parsed.first().cfi)
        assertEquals(2598L, parsed.first().fileId)
        assertEquals("highlight", parsed.first().style)
        assertEquals("from Liseur emulator selection", parsed.first().note)
        assertEquals("#38BDF8", parsed.last().color)
    }

    private fun resource(name: String): String =
        requireNotNull(javaClass.getResource("/bookorbit/annotations/$name")).readText()

    private companion object {
        const val DB = "orbit-annotation-client-test"
    }
}
