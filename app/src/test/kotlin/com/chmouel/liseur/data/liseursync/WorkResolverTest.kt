package com.chmouel.liseur.data.liseursync

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.db.WorkAlias
import com.chmouel.liseur.data.library.BookFingerprintStore
import com.chmouel.liseur.data.remote.RemoteCredentials
import com.chmouel.liseur.domain.workIdOf
import java.io.File
import java.net.InetAddress
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import androidx.room.withTransaction
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Working out what a sync server calls a book.
 *
 * Two answers here decide whether a reader's place ends up in the right
 * book: a match the server only guessed at must not silently start
 * exchanging positions, and identifiers that name two different books
 * must leave both alone until somebody says which it is.
 */
@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class WorkResolverTest {

    private lateinit var server: MockWebServer
    private lateinit var db: LiseurDatabase
    private lateinit var resolver: WorkResolver
    private lateinit var file: File

    @Before
    fun open() {
        server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        db = Room.inMemoryDatabaseBuilder(context, LiseurDatabase::class.java).build()
        file = File.createTempFile("book", ".epub").apply { writeBytes(ByteArray(4096) { 7 }) }
        resolver = WorkResolver(
            dao = db.workIdentityDao(),
            fingerprints = BookFingerprintStore(context, db.workIdentityDao()) { NOW },
            now = { NOW },
        )
    }

    @After
    fun close() {
        server.close()
        db.close()
        file.delete()
    }

    @Test
    fun `a confident answer becomes the name to sync under`() = runTest {
        answer(200, """{"work_id":"w-1","confidence":"high","created":false}""")

        val result = resolve(downloaded(), PEER, baseUrl(), TOKEN)

        assertEquals("w-1", (result as WorkResolution.Named).alias.workId)
        assertTrue(result.alias.usable)
        assertEquals(db.workIdentityDao().alias(BOOK, PEER)?.workId, "w-1")
    }

    @Test
    fun `every identifier is offered, not only the strongest`() = runTest {
        // The server registers all of them against whichever matched,
        // which is how a re-encoded copy and the original converge.
        answer(201, """{"work_id":"w-1","confidence":"high","created":true}""")

        resolve(downloaded(), PEER, baseUrl(), TOKEN)

        val body = JSONObject(server.takeRequest().body!!.utf8())
        val kinds = (0 until body.getJSONArray("identifiers").length()).map {
            body.getJSONArray("identifiers").getJSONObject(it).getString("kind")
        }
        assertEquals(listOf("sha256", "partial-md5", "source", "dc", "ta"), kinds)
        assertEquals("A Memory Called Empire", body.getString("title"))
    }

    @Test
    fun `repeated author repairs preserve a fallback with no original author`() = runTest {
        val book = sideloaded().copy(author = null, workId = workIdOf(null, "A Memory Called Empire", null))
        db.bookDao().upsert(book)
        db.bookDao().updateAuthor(book.url, "First correction")
        db.bookDao().updateAuthor(book.url, "Arkady Martine")
        val repaired = db.bookDao().getByUrl(book.url)!!
        assertEquals("", repaired.identityAuthor)
        assertEquals(book.workId, repaired.workId)
        answer(200, """{"work_id":"w-1","confidence":"low","created":false}""")

        assertTrue(resolve(repaired, PEER, baseUrl(), TOKEN) is WorkResolution.NeedsConfirming)

        val identifiers = JSONObject(server.takeRequest().body!!.utf8()).getJSONArray("identifiers")
        assertEquals(listOf("sha256", "partial-md5", "ta"), (0 until identifiers.length()).map {
            identifiers.getJSONObject(it).getString("kind")
        })
    }

    @Test
    fun `author repairs still send a genuine file identifier`() = runTest {
        val book = sideloaded()
        db.bookDao().upsert(book)
        db.bookDao().updateAuthor(book.url, "Corrected author")
        answer(200, """{"work_id":"w-1","confidence":"high"}""")

        resolve(db.bookDao().getByUrl(book.url)!!, PEER, baseUrl(), TOKEN)

        val identifiers = JSONObject(server.takeRequest().body!!.utf8()).getJSONArray("identifiers")
        assertEquals(listOf("sha256", "partial-md5", "dc", "ta"), (0 until identifiers.length()).map {
            identifiers.getJSONObject(it).getString("kind")
        })
        assertEquals(book.workId, identifiers.getJSONObject(2).getString("value"))
    }

    @Test
    fun `an edited title and author do not rename the work`() = runTest {
        val book = sideloaded().copy(
            title = "My own title",
            author = "Myself",
            userTitle = "My own title",
            titleOverridden = true,
            userAuthor = "Myself",
            authorOverridden = true,
            fileTitle = "A Memory Called Empire",
            fileAuthor = "Arkady Martine",
        )
        db.bookDao().upsert(book)
        answer(201, """{"work_id":"w-1","confidence":"high","created":true}""")

        resolve(book, PEER, baseUrl(), TOKEN)

        val body = JSONObject(server.takeRequest().body!!.utf8())
        assertEquals("A Memory Called Empire", body.getString("title"))
        assertEquals("Arkady Martine", body.getString("author"))
        val identifiers = body.getJSONArray("identifiers")
        val titleAuthor = (0 until identifiers.length()).map { identifiers.getJSONObject(it) }
            .single { it.getString("kind") == "ta" }
        assertEquals("a memory called empire|arkady martine", titleAuthor.getString("value"))
        assertEquals(book.workId, identifiers.getJSONObject(2).getString("value"))
    }

    @Test
    fun `a book with no file is named on what the catalog knows`() = runTest {
        // Refusing to sync until a book is downloaded would strand the
        // reader's place on whichever device holds the file.
        answer(200, """{"work_id":"w-2","confidence":"high"}""")

        val result = resolve(remoteOnly(), PEER, baseUrl(), TOKEN)

        assertEquals("w-2", (result as WorkResolution.Named).alias.workId)
        assertNull(result.alias.editionSha)
        val body = JSONObject(server.takeRequest().body!!.utf8())
        val kinds = (0 until body.getJSONArray("identifiers").length()).map {
            body.getJSONArray("identifiers").getJSONObject(it).getString("kind")
        }
        assertEquals(listOf("source", "dc", "ta"), kinds)
        // The catalog id is the book's own URL: the one string another
        // device connected to the same catalog is guaranteed to share.
        assertEquals(
            BOOK,
            body.getJSONArray("identifiers").getJSONObject(0).getString("value"),
        )
    }

    @Test
    fun `a name that predates the catalog id re-resolves once to register it`() = runTest {
        // An alias resolved before the source identifier existed never
        // told the server which catalog entry this is — the identifier a
        // fresh install matches on. It owes one re-resolve, and what the
        // reader and the seed pass established must survive it.
        db.workIdentityDao().upsert(
            WorkAlias(
                bookUrl = BOOK,
                peerId = PEER,
                workId = "w-1",
                confidence = WorkAlias.LOW,
                confirmed = true,
                seeded = true,
                sourceSent = false,
                editionSha = "aa",
                resolvedAt = NOW,
            ),
        )
        answer(200, """{"work_id":"w-1","confidence":"high"}""")

        val result = resolve(downloaded(), PEER, baseUrl(), TOKEN)

        val alias = (result as WorkResolution.Named).alias
        assertTrue(alias.sourceSent)
        assertTrue(alias.confirmed)
        assertTrue(alias.seeded)
        val body = JSONObject(server.takeRequest().body!!.utf8())
        val kinds = (0 until body.getJSONArray("identifiers").length()).map {
            body.getJSONArray("identifiers").getJSONObject(it).getString("kind")
        }
        assertTrue("source" in kinds)
        // The reader's earlier yes travels with the request, so the
        // server may register the stronger identifiers on a fuzzy hit.
        assertTrue(body.getBoolean("confirmed"))

        // The debt is paid: the next resolve uses the cache.
        val again = resolve(downloaded(), PEER, baseUrl(), TOKEN)
        assertEquals("w-1", (again as WorkResolution.Named).alias.workId)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a guessed match waits for the reader before anything is exchanged`() = runTest {
        // "low" means title and author were all the server had, which
        // matches two translations of the same novel just as happily as
        // two copies of one file.
        answer(200, """{"work_id":"w-3","confidence":"low"}""")

        val result = resolve(downloaded(), PEER, baseUrl(), TOKEN)

        val alias = (result as WorkResolution.NeedsConfirming).alias
        assertEquals(WorkAlias.LOW, alias.confidence)
        assertTrue(!alias.usable)
        assertNull(resolver.cached(downloaded(), PEER))

        resolver.confirm(downloaded(), PEER)

        assertEquals("w-3", resolver.cached(downloaded(), PEER)?.workId)
    }

    @Test
    fun `a match the reader rejected is never asked about again`() = runTest {
        answer(200, """{"work_id":"w-3","confidence":"low"}""")
        resolve(downloaded(), PEER, baseUrl(), TOKEN)

        resolver.reject(BOOK, PEER)

        // No second request, and no second question: a deleted alias
        // would be resolved again and the reader asked forever.
        val again = resolve(downloaded(), PEER, baseUrl(), TOKEN)
        assertTrue(again is WorkResolution.Unresolved)
        assertEquals(1, server.requestCount)
        assertNull(resolver.cached(downloaded(), PEER))
    }

    @Test
    fun `books awaiting an answer are the ones to ask about`() = runTest {
        answer(200, """{"work_id":"w-3","confidence":"low"}""")
        resolve(downloaded(), PEER, baseUrl(), TOKEN)

        assertEquals(1, db.workIdentityDao().observeAwaitingAnswer(PEER).first().size)

        resolver.confirm(downloaded(), PEER)

        // Answered, so it stops being a question.
        assertTrue(db.workIdentityDao().observeAwaitingAnswer(PEER).first().isEmpty())
    }

    @Test
    fun `a name once learned is not asked for again`() = runTest {
        answer(200, """{"work_id":"w-1","confidence":"high"}""")
        resolve(downloaded(), PEER, baseUrl(), TOKEN)

        val again = resolve(downloaded(), PEER, baseUrl(), TOKEN)

        assertEquals("w-1", (again as WorkResolution.Named).alias.workId)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a guess made without the file is settled by the file, not the reader`() = runTest {
        // Catalog-only, so a title and an author were all there was to
        // offer, and the server could only guess.
        answer(200, """{"work_id":"w-6","confidence":"low"}""")
        resolve(remoteOnly(), PEER, baseUrl(), TOKEN)

        // The book has been downloaded since. Its hashes name it
        // exactly, so they answer the question instead of the reader.
        answer(200, """{"work_id":"w-6","confidence":"high"}""")
        val result = resolve(downloaded(), PEER, baseUrl(), TOKEN)

        assertEquals("w-6", (result as WorkResolution.Named).alias.workId)
        assertTrue(result.alias.usable)
        server.takeRequest()
        val body = JSONObject(server.takeRequest().body!!.utf8())
        val kinds = (0 until body.getJSONArray("identifiers").length()).map {
            body.getJSONArray("identifiers").getJSONObject(it).getString("kind")
        }
        assertTrue("sha256" in kinds)
        assertTrue(db.workIdentityDao().observeAwaitingAnswer(PEER).first().isEmpty())
    }

    @Test
    fun `a guess made from the file itself still waits for the reader`() = runTest {
        // Here the server saw the hashes and still only matched on the
        // title. It is re-asked — the other device may have registered
        // the catalog id since — but an answer that is still a guess
        // leaves the question with the reader.
        answer(200, """{"work_id":"w-7","confidence":"low"}""")
        resolve(downloaded(), PEER, baseUrl(), TOKEN)

        answer(200, """{"work_id":"w-7","confidence":"low"}""")
        val again = resolve(downloaded(), PEER, baseUrl(), TOKEN)

        assertTrue(again is WorkResolution.NeedsConfirming)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `identifiers that name two books are left for the reader to settle`() = runTest {
        answer(409, """{"error":"identifiers resolve to multiple works","works":["w-4","w-5"]}""")

        val result = resolve(downloaded(), PEER, baseUrl(), TOKEN)

        assertEquals(listOf("w-4", "w-5"), (result as WorkResolution.Ambiguous).candidates)
        // Nothing was named, so nothing may be exchanged.
        assertNull(db.workIdentityDao().alias(BOOK, PEER))
        assertEquals(1, db.workIdentityDao().ambiguityCount(PEER))
    }

    @Test
    fun `settling the disagreement clears it`() = runTest {
        answer(409, """{"error":"multiple","works":["w-4","w-5"]}""")
        resolve(downloaded(), PEER, baseUrl(), TOKEN)

        answer(200, """{"work_id":"w-4","confidence":"high"}""")
        val result = resolve(downloaded(), PEER, baseUrl(), TOKEN)

        assertEquals("w-4", (result as WorkResolution.Named).alias.workId)
        assertEquals(0, db.workIdentityDao().ambiguityCount(PEER))
    }

    @Test
    fun `a server that cannot be reached leaves the book unnamed`() = runTest {
        // Not an error the reader is shown: the next run asks again, and
        // meanwhile nothing about the book has been decided wrongly.
        answer(500, """{"error":"nope"}""")

        val result = resolve(downloaded(), PEER, baseUrl(), TOKEN)

        assertTrue(result is WorkResolution.Unresolved)
        assertNull(db.workIdentityDao().alias(BOOK, PEER))
    }

    @Test
    fun `a file rewritten in place is hashed again`() = runTest {
        answer(200, """{"work_id":"w-1","confidence":"high"}""")
        resolve(downloaded(), PEER, baseUrl(), TOKEN)
        val first = db.workIdentityDao().fingerprint(BOOK)!!

        file.writeBytes(ByteArray(4096) { 9 })
        // A new modification time is what says the bytes changed; the
        // path did not.
        BookFingerprintStore(
            ApplicationProvider.getApplicationContext(),
            db.workIdentityDao(),
        ) { NOW }.of(persist(downloaded(modifiedAt = NOW + 1)))

        val second = db.workIdentityDao().fingerprint(BOOK)!!
        assertTrue(first.sha256 != second.sha256)
        assertEquals(NOW + 1, second.fileModifiedAt)
    }

    private fun answer(code: Int, body: String) =
        server.enqueue(MockResponse(code = code, body = body))

    @Test
    fun `a book from a saved catalog resolves on its file, not the other server's id`() = runTest {
        // Its remote id belongs to the browse catalog, which this server
        // has never heard of; sending it as a catalog id or a source
        // would ask about a book that is not here.
        answer(200, """{"work_id":"w-3","confidence":"high"}""")
        val browsed = downloaded().copy(
            url = "browse:2:komga:k-1",
            remoteUuid = "k-1",
            browseServerId = 2,
        )

        assertNull(resolver.catalogIdOf(browsed))
        assertNull(resolver.sourceOf(browsed))
        val result = resolve(browsed, PEER, baseUrl(), TOKEN)

        assertEquals("w-3", (result as WorkResolution.Named).alias.workId)
        val request = server.takeRequest()
        assertEquals("/v1/works/resolve", request.target)
        val body = JSONObject(request.body!!.utf8())
        val kinds = (0 until body.getJSONArray("identifiers").length()).map {
            body.getJSONArray("identifiers").getJSONObject(it).getString("kind")
        }
        assertFalse("source" in kinds)
        assertTrue("sha256" in kinds)
    }

    @Test
    fun `a book from this server's own catalog is resolved by the server`() = runTest {
        // No identifiers are sent: the catalog knows the file's digests
        // even here, where the file was never downloaded, and two
        // devices browsing it name the book identically.
        answer(
            200,
            """{"book_id":"b-1","work_id":"w-9","confidence":"high","created":true,
                "identifiers":[{"kind":"sha256","value":"ab12cd"}]}
            """.trimIndent(),
        )

        val book = downloaded().copy(
            url = "liseur-sync:b-1",
            localUri = null,
            downloadState = DownloadState.REMOTE,
        )
        val result = resolve(book, PEER, baseUrl(), TOKEN)

        assertEquals("w-9", (result as WorkResolution.Named).alias.workId)
        // The server's own digest is kept: ops carry the edition without
        // the file ever being hashed here.
        assertEquals("ab12cd", result.alias.editionSha)
        // And there is no source left to hand over: the book *is* the
        // catalog entry.
        assertTrue(result.alias.sourceSent)

        val asked = server.takeRequest()
        assertTrue(asked.target!!.endsWith("/v1/books/b-1/resolve"))
        assertEquals("{}", JSONObject(asked.body!!.utf8()).toString())
    }

    @Test
    fun `a doubtful catalog match is confirmed the same way as any other`() = runTest {
        answer(200, """{"book_id":"b-1","work_id":"w-9","confidence":"low"}""")
        val book = downloaded().copy(url = "liseur-sync:b-1")

        val first = resolve(book, PEER, baseUrl(), TOKEN)
        assertTrue(first is WorkResolution.NeedsConfirming)
        // The first ask sent nothing: no identifiers, and no yes yet.
        server.takeRequest()

        resolver.confirm(book, PEER)
        answer(200, """{"book_id":"b-1","work_id":"w-9","confidence":"high"}""")
        val second = resolve(book, PEER, baseUrl(), TOKEN)

        assertTrue(second is WorkResolution.Named)
        // The earlier yes travelled with the second ask.
        assertTrue(JSONObject(server.takeRequest().body!!.utf8()).getBoolean("confirmed"))
    }

    @Test
    fun `a catalog answer naming a different work drops the previous work's edition_sha`() = runTest {
        val book = downloaded().copy(
            url = "liseur-sync:b-1",
            localUri = null,
            downloadState = DownloadState.REMOTE,
        )
        // Existing alias carries an edition_sha from an earlier work.
        db.workIdentityDao().saveResolution(
            book,
            WorkAlias(
                bookUrl = book.url,
                peerId = PEER,
                workId = "w-old",
                confidence = WorkAlias.HIGH,
                sourceSent = false,
                editionSha = "sha-old",
                resolvedAt = 1L,
            ),
        )
        // The catalog answer moves the book to a different work without naming an edition.
        answer(200, """{"book_id":"b-1","work_id":"w-new","confidence":"high","created":false}""")

        val result = resolve(book, PEER, baseUrl(), TOKEN) as WorkResolution.Named
        assertEquals("w-new", result.alias.workId)
        assertNull(result.alias.editionSha)
    }

    @Test
    fun `a book uploaded from here resolves as the catalog book it became`() = runTest {
        // The ghost this stops. A book added on the device syncs its
        // position for weeks, so the server holds a work for it and no
        // file. Uploading it gives the server the file too — but
        // adoption leaves the URL alone, because all that reading hangs
        // off it, and writes the server's id as a link instead. Read
        // only the URL and the book stays "local" for ever: the work and
        // the new catalog entry never meet, and the library shows the
        // same book twice, one half with the file and the other with the
        // reading.
        db.workIdentityDao().upsert(
            WorkAlias(
                bookUrl = LOCAL,
                peerId = PEER,
                workId = "w-1",
                confidence = WorkAlias.HIGH,
                seeded = true,
                sourceSent = false,
                editionSha = "aa",
                resolvedAt = NOW,
            ),
        )
        answer(200, """{"work_id":"w-1","confidence":"high"}""")

        val adopted = downloaded().copy(url = LOCAL, remoteUuid = "b-7")
        val result = resolve(adopted, PEER, baseUrl(), TOKEN)

        // The catalog route, which is the one that tells the server
        // which work its new book belongs to.
        assertTrue(server.takeRequest().target!!.endsWith("/v1/books/b-7/resolve"))
        val alias = (result as WorkResolution.Named).alias
        assertEquals("w-1", alias.workId)
        assertEquals(LOCAL, alias.bookUrl)
        assertTrue(alias.seeded)
        // Said once, and not asked again.
        assertTrue(alias.sourceSent)
        assertEquals("w-1", (resolve(adopted, PEER, baseUrl(), TOKEN) as WorkResolution.Named).alias.workId)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a whole shelf of catalog books is named in one request`() = runTest {
        answer(
            200,
            """{"results":[
              {"book_id":"b-1","work_id":"w-1","confidence":"high","created":true,
               "identifiers":[{"kind":"sha256","value":"aa"}]},
              {"book_id":"b-2","work_id":"w-2","confidence":"high","created":true}
            ]}""",
        )
        val shelf = listOf(catalogued("b-1"), catalogued("b-2"))

        val filed = prefetch(shelf)

        val sent = server.takeRequest()
        assertTrue(sent.target!!.endsWith("/v1/books/resolve"))
        val ids = JSONObject(sent.body!!.utf8()).getJSONArray("book_ids")
        assertEquals(2, ids.length())
        // The reader is here to be asked, so the batch never agrees to a
        // doubtful match on their behalf.
        assertNull(JSONObject(sent.body!!.utf8()).opt("confirmed"))

        // Filed as names, so the per-book pass that follows asks nothing.
        assertEquals(setOf(shelf[0].url, shelf[1].url), filed.keys)
        val named = shelf.map { resolve(it, PEER, baseUrl(), TOKEN) }
        assertEquals("w-1", (named[0] as WorkResolution.Named).alias.workId)
        assertEquals("w-2", (named[1] as WorkResolution.Named).alias.workId)
        assertEquals("aa", (named[0] as WorkResolution.Named).alias.editionSha)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a book the batch refused is left for the route that can ask`() = runTest {
        answer(
            200,
            """{"results":[
              {"book_id":"b-1","work_id":"w-1","confidence":"high"},
              {"book_id":"b-2","error":"ambiguous","works":["w-8","w-9"]},
              {"book_id":"b-3","error":"not_found"}
            ]}""",
        )
        val shelf = listOf(catalogued("b-1"), catalogued("b-2"), catalogued("b-3"))

        val filed = prefetch(shelf)
        server.takeRequest()

        // Only the book that was named is handed back for the caller to
        // lay over the aliases it already holds.
        assertEquals(setOf(shelf[0].url), filed.keys)

        // The good one is named and settled.
        assertEquals("w-1", db.workIdentityDao().alias(shelf[0].url, PEER)!!.workId)
        // The refused ones have nothing filed against them at all. An
        // ambiguity has to reach the reader, and the single route is
        // what knows how to put it there.
        assertNull(db.workIdentityDao().alias(shelf[1].url, PEER))
        assertNull(db.workIdentityDao().alias(shelf[2].url, PEER))
        assertTrue(db.workIdentityDao().ambiguitiesFor(PEER).isEmpty())
    }

    @Test
    fun `a server without the batch route changes nothing`() = runTest {
        answer(404, """{"error":"not found"}""")
        val shelf = listOf(catalogued("b-1"), catalogued("b-2"))

        // A refusal is swallowed rather than raised: the per-book pass
        // is about to ask the same question, and its answer is the one
        // worth reporting.
        assertTrue(prefetch(shelf).isEmpty())
        server.takeRequest()
        assertNull(db.workIdentityDao().alias(shelf[0].url, PEER))

        answer(200, """{"work_id":"w-1","confidence":"high"}""")
        val result = resolve(shelf[0], PEER, baseUrl(), TOKEN)
        assertTrue(server.takeRequest().target!!.endsWith("/v1/books/b-1/resolve"))
        assertEquals("w-1", (result as WorkResolution.Named).alias.workId)
    }

    @Test
    fun `the batch asks only about books with a question outstanding`() = runTest {
        val settled = catalogued("b-1")
        db.workIdentityDao().upsert(
            WorkAlias(
                bookUrl = settled.url,
                peerId = PEER,
                workId = "w-1",
                confidence = WorkAlias.HIGH,
                sourceSent = true,
                resolvedAt = NOW,
            ),
        )
        // A yes the reader gave for one book cannot travel in a batch,
        // where `confirmed` would speak for every id at once.
        val confirmed = catalogued("b-2")
        db.workIdentityDao().upsert(
            WorkAlias(
                bookUrl = confirmed.url,
                peerId = PEER,
                workId = "w-2",
                confidence = WorkAlias.LOW,
                confirmed = true,
                resolvedAt = NOW,
            ),
        )
        answer(200, """{"results":[{"book_id":"b-3","work_id":"w-3","confidence":"high"}]}""")

        prefetch(listOf(settled, confirmed, catalogued("b-3"), sideloaded()))

        val ids = JSONObject(server.takeRequest().body!!.utf8()).getJSONArray("book_ids")
        assertEquals(1, ids.length())
        assertEquals("b-3", ids.getString(0))
    }

    @Test
    fun `a shelf with nothing outstanding is not asked about at all`() = runTest {
        val settled = catalogued("b-1")
        db.workIdentityDao().upsert(
            WorkAlias(
                bookUrl = settled.url,
                peerId = PEER,
                workId = "w-1",
                confidence = WorkAlias.HIGH,
                sourceSent = true,
                resolvedAt = NOW,
            ),
        )

        assertTrue(prefetch(listOf(settled, sideloaded())).isEmpty())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a batch the server will not take at that size is cut to the limit it named`() = runTest {
        answer(400, """{"error":"batch too large","code":"batch_too_large","limit":2}""")
        answer(
            200,
            """{"results":[
              {"book_id":"b-1","work_id":"w-1","confidence":"high"},
              {"book_id":"b-2","work_id":"w-2","confidence":"high"}
            ]}""",
        )
        answer(200, """{"results":[{"book_id":"b-3","work_id":"w-3","confidence":"high"}]}""")
        val shelf = listOf(catalogued("b-1"), catalogued("b-2"), catalogued("b-3"))

        val filed = prefetch(shelf)

        // The refused attempt named nothing, so all three are still
        // asked about — two at a time, which is what the server said it
        // would take.
        assertEquals(3, server.takeRequest().let { JSONObject(it.body!!.utf8()) }
            .getJSONArray("book_ids").length())
        assertEquals(2, server.takeRequest().let { JSONObject(it.body!!.utf8()) }
            .getJSONArray("book_ids").length())
        assertEquals(1, server.takeRequest().let { JSONObject(it.body!!.utf8()) }
            .getJSONArray("book_ids").length())
        assertEquals(shelf.map { it.url }.toSet(), filed.keys)
        assertEquals("w-3", db.workIdentityDao().alias(shelf[2].url, PEER)!!.workId)
    }

    @Test
    fun `a response cannot restore an alias for a removed or replaced book`() = runTest {
        for ((index, catalog) in listOf(false, true).withIndex()) {
            val original = persist(if (catalog) catalogued("replacement") else sideloaded())
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    runBlocking {
                        db.withTransaction {
                            db.workIdentityDao().forgetAliases(listOf(original.url))
                            if (index == 0) {
                                db.bookDao().deleteByUrls(listOf(original.url))
                            } else {
                                db.bookDao().upsert(original.copy(workId = "replacement", linkGeneration = original.linkGeneration + 1))
                            }
                        }
                    }
                    return MockResponse(body = """{"work_id":"stale","confidence":"high"}""")
                }
            }
            val result = resolver.resolve(original, PEER, baseUrl(), TOKEN)
            assertTrue(result is WorkResolution.Unresolved)
            assertNull(db.workIdentityDao().alias(original.url, PEER))
        }
    }

    @Test
    fun `a fingerprint finishing after replacement cannot be cached for the new file`() = runTest {
        val original = persist(sideloaded())
        val store = BookFingerprintStore(
            ApplicationProvider.getApplicationContext(), db.workIdentityDao(),
        ) {
            runBlocking {
                db.withTransaction {
                    db.bookDao().upsert(original.copy(linkGeneration = original.linkGeneration + 1))
                    db.workIdentityDao().forgetFingerprints(listOf(original.url))
                    file.writeBytes(ByteArray(4096) { 8 })
                }
            }
            NOW
        }
        assertNull(store.of(original))
        assertNull(db.workIdentityDao().fingerprint(original.url))
        val replacement = db.bookDao().getByUrl(original.url)!!
        val fresh = BookFingerprintStore(ApplicationProvider.getApplicationContext(), db.workIdentityDao()).of(replacement)
        assertEquals(file.inputStream().use(com.chmouel.liseur.domain.BookFingerprints::of), fresh)
    }

    private suspend fun persist(book: Book): Book {
        val prior = db.bookDao().getByUrl(book.url)
        val current = book.copy(id = prior?.id ?: book.id)
        db.bookDao().upsert(current)
        return db.bookDao().getByUrl(book.url)!!
    }

    private suspend fun resolve(book: Book, peerId: String, baseUrl: String, credentials: RemoteCredentials) =
        resolver.resolve(persist(book), peerId, baseUrl, credentials)

    private suspend fun prefetch(books: List<Book>) = resolver.prefetchCatalog(
        books.map { persist(it) },
        db.workIdentityDao().aliasesFor(PEER).associateBy { it.bookUrl },
        PEER,
        baseUrl(),
        TOKEN,
    )

    private fun catalogued(bookId: String) = downloaded().copy(
        url = "liseursync:$bookId",
        remoteUuid = bookId,
    )

    private fun sideloaded() = downloaded().copy(url = LOCAL, remoteUuid = null)

    private fun baseUrl() = "http://127.0.0.1:${server.port}"
    private fun downloaded(modifiedAt: Long = NOW) = Book(
        url = BOOK,
        title = "A Memory Called Empire",
        author = "Arkady Martine",
        coverPath = null,
        source = null,
        addedAt = NOW,
        lastOpenedAt = null,
        localUri = file.toURI().toString(),
        workId = "urn:isbn:9780765387561",
        fileModifiedAt = modifiedAt,
    )

    private fun remoteOnly() = downloaded().copy(
        localUri = null,
        downloadState = DownloadState.REMOTE,
    )

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val BOOK = "calibre:2f9b"
        const val LOCAL = "file:///sd/books/rois.epub"
        const val PEER = "liseursync|https://sync.example|ada"
        val TOKEN = RemoteCredentials.Bearer("device-secret")
    }
}
