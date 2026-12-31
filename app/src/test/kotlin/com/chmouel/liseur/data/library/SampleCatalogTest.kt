package com.chmouel.liseur.data.library

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.db.LiseurDatabase
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class SampleCatalogTest {

    private lateinit var context: Context
    private lateinit var db: LiseurDatabase
    private lateinit var fingerprints: BookFingerprintStore
    private lateinit var library: LocalLibraryRepository
    private lateinit var catalog: List<SampleEntry>
    private var beforeMetadata: suspend () -> Unit = {}
    private var allowAudio = true
    private var audioRequests = 0

    @Before
    fun open() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "books").deleteRecursively()
        File(context.cacheDir, "samples").deleteRecursively()
        db = Room.inMemoryDatabaseBuilder(context, LiseurDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val removal = BookRemoval(
            bookDao = db.bookDao(),
            sessionDao = db.readingSessionDao(),
            peerStateDao = db.syncPeerStateDao(),
            identityDao = db.workIdentityDao(),
            progressDao = db.readingProgressDao(),
            annotationDao = db.annotationDao(),
            annotationSyncDao = db.annotationSyncDao(),
            inTransaction = { work ->
                beforeMetadata()
                db.withTransaction { work() }
            },
            metadataDao = db.bookMetadataDao(),
        )
        val httpClient = DefaultHttpClient()
        val assetRetriever = AssetRetriever(context.contentResolver, httpClient)
        val opener = PublicationOpener(
            DefaultPublicationParser(
                context,
                httpClient = httpClient,
                assetRetriever = assetRetriever,
                pdfFactory = null,
            ),
        )
        fingerprints = BookFingerprintStore(context, db.workIdentityDao())
        library = LocalLibraryRepository(
            context = context,
            assetRetriever = assetRetriever,
            publicationOpener = opener,
            bookDao = db.bookDao(),
            folderDao = db.libraryFolderDao(),
            bookRemoval = removal,
            fingerprints = fingerprints,
            onAudiobookNetwork = { transfer ->
                audioRequests++
                if (allowAudio) transfer().takeIf { allowAudio } else null
            },
        )
    }

    @After
    fun close() {
        db.close()
        File(context.filesDir, "books").deleteRecursively()
        File(context.cacheDir, "samples").deleteRecursively()
    }

    @Test
    fun `the catalog lists a sample ebook for every bundled language and sourced audiobooks`() = runTest {
        catalog = library.sampleCatalog()
        assertTrue(catalog.isNotEmpty())
        assertEquals(catalog.size, catalog.map { it.id }.toSet().size)
        for (entry in catalog) {
            if (entry.bundled) {
                val size = context.assets.open(entry.bundledAsset!!).use { it.readBytes().size }
                assertTrue("Expected non-empty asset for ${entry.id}", size > 0)
            } else {
                assertTrue(entry.id, entry.url!!.startsWith("https://"))
            }
            entry.cover?.let { cover ->
                assertTrue(entry.id, context.assets.open(cover).use { it.readBytes().isNotEmpty() })
            }
            if (entry.kind == SampleKind.Audiobook) {
                assertTrue("Missing cover for ${entry.id}", entry.cover != null)
                assertTrue(entry.id, Regex("[0-9a-f]{64}").matches(entry.sha256.orEmpty()))
            }
        }
        for (code in listOf("cs", "de", "en", "es", "fr", "it", "pt", "ru", "zh")) {
            assertTrue(code, SampleCatalog.pick(catalog, code, SampleKind.Ebook)!!.bundled)
        }
        assertTrue(catalog.any { it.kind == SampleKind.Audiobook })
    }

    @Test
    fun `languages put the reader's own first and keep every other one`() = runTest {
        catalog = library.sampleCatalog()
        val all = catalog.map { it.language }.toSet()
        val ordered = SampleCatalog.languages(catalog, listOf("pl", "fr", "xx", "FR"))
        assertEquals(listOf("pl", "fr"), ordered.take(2))
        assertEquals(all, ordered.toSet())
        assertEquals(all.size, ordered.size)
    }

    @Test
    fun `importing a bundled sample copies it into app storage and unhides it if previously hidden`() = runTest {
        catalog = library.sampleCatalog()
        val fr = SampleCatalog.pick(catalog, "fr", SampleKind.Ebook)!!
        var transfers = 0
        val first = library.importSample(fr, onTransfer = { transfers++ })
        assertTrue(first is ImportResult.Added)
        val added = (first as ImportResult.Added).book
        val expectedFile = File(File(context.filesDir, "books"), "sample-fr.epub")
        assertTrue(expectedFile.isFile && expectedFile.length() > 0L)
        assertEquals(Uri.fromFile(expectedFile).toString(), added.url)
        assertEquals(DownloadState.DOWNLOADED, added.downloadState)

        val second = library.importSample(fr, onTransfer = { transfers++ })
        assertTrue(second is ImportResult.AlreadyShelved)
        assertEquals(added.url, (second as ImportResult.AlreadyShelved).book.url)
        assertEquals(1, transfers)
        assertTrue(library.isSample(added.url))
        assertFalse(library.isSample("https://example.test/sample-fr.epub"))

        library.removeFromLibrary(added)
        assertTrue(db.bookDao().getByUrl(added.url)!!.hidden)

        val unhidden = library.importSample(fr)
        assertTrue(unhidden is ImportResult.Added)
        assertFalse(db.bookDao().getByUrl(added.url)!!.hidden)
    }

    @Test
    fun `every bundled sample EPUB parses and imports cleanly`() = runTest {
        catalog = library.sampleCatalog()
        for (entry in catalog.filter { it.bundled }) {
            val result = library.importSample(entry)
            assertTrue("Expected Added for ${entry.id}, got $result", result is ImportResult.Added)
            val book = (result as ImportResult.Added).book
            assertTrue("Expected non-blank title for ${entry.id}", book.title.isNotBlank())
            assertTrue("Expected openable URI for ${entry.id}", !book.openableUri().isNullOrBlank())
        }
    }

    @Test
    fun `importing a bundled sample recopies when the target file was deleted`() = runTest {
        catalog = library.sampleCatalog()
        val de = SampleCatalog.pick(catalog, "de", SampleKind.Ebook)!!
        assertTrue(library.importSample(de) is ImportResult.Added)
        val expectedFile = File(File(context.filesDir, "books"), "sample-de.epub")
        assertTrue(expectedFile.delete())

        val recovered = library.importSample(de)
        assertTrue(recovered is ImportResult.AlreadyShelved || recovered is ImportResult.Added)
        assertTrue(expectedFile.isFile && expectedFile.length() > 0L)
    }

    @Test
    fun `importing a bundled sample adopts the bundled copy when the deduplicated original file is missing`() = runTest {
        catalog = library.sampleCatalog()
        val en = SampleCatalog.pick(catalog, "en", SampleKind.Ebook)!!
        val externalDir = File(context.cacheDir, "external-sample-test").apply { mkdirs() }
        val externalCopy = File(externalDir, "other-copy.epub")
        context.assets.open("samples/en.epub").use { input ->
            externalCopy.outputStream().use { output -> input.copyTo(output) }
        }
        val externalImport = library.importBook(Uri.fromFile(externalCopy))
        assertTrue(externalImport is ImportResult.Added)
        val externalBook = (externalImport as ImportResult.Added).book
        // Cache the fingerprint before deleting the external file so content
        // deduplication matches the existing row.
        assertTrue(fingerprints.of(externalBook) != null)

        library.removeFromLibrary(externalBook)
        assertTrue(externalCopy.delete())

        val recovered = library.importSample(en)
        assertTrue("Expected Added after adopting bundled copy, got $recovered", recovered is ImportResult.Added)
        val book = (recovered as ImportResult.Added).book
        assertEquals(externalBook.url, book.url)
        assertFalse(book.hidden)
        val expectedFile = File(File(context.filesDir, "books"), "sample-en.epub")
        assertTrue(expectedFile.isFile && expectedFile.length() > 0L)
        assertEquals(Uri.fromFile(expectedFile).toString(), book.openableUri())
        externalDir.deleteRecursively()
    }

    @Test
    fun `cancelling metadata after shelving keeps the sample readable`() = runTest {
        val entry = library.sampleCatalog().first { it.bundled }
        val writing = CompletableDeferred<Unit>()
        beforeMetadata = {
            writing.complete(Unit)
            awaitCancellation()
        }
        val job = launch { library.importSample(entry) }
        writing.await()
        job.cancelAndJoin()

        val file = File(context.filesDir, "books/${entry.fileName}")
        assertEquals(Uri.fromFile(file).toString(), db.bookDao().allOnce().single().openableUri())
        assertEquals(entry.bytes, file.length())
    }

    @Test
    fun `only audiobook transfers need mobile data permission`() = runTest {
        val bytes = context.assets.open("samples/en.epub").use { it.readBytes() }
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().body(Buffer().write(bytes)).build())
            server.start()
            val entry = remote(server.url("/book.epub").toString(), bytes.size.toLong(), null)
            allowAudio = false
            assertNull(library.importSample(entry))
            assertEquals(0, server.requestCount)
            val ebook = entry.copy(id = "ebook", kind = SampleKind.Ebook)
            assertTrue(library.importSample(ebook) is ImportResult.Added)
            assertEquals(1, audioRequests)
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun `losing permission during transfer blocks publication and retry checks again`() = runTest {
        val bytes = context.assets.open("samples/en.epub").use { it.readBytes() }
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().body(Buffer().write(bytes)).build())
            server.start()
            val entry = remote(server.url("/book.epub").toString(), bytes.size.toLong(), null)
            assertNull(library.importSample(entry) { _, _ -> allowAudio = false })
            assertFalse(File(context.filesDir, "books/${entry.fileName}").exists())
            assertFalse(File(context.cacheDir, "samples/${entry.fileName}").exists())
            assertTrue(db.bookDao().allOnce().isEmpty())
            assertNull(library.importSample(entry))
            assertEquals(2, audioRequests)
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun `a downloaded sample reports progress, is verified and lands on the shelf`() = runTest {
        val bytes = context.assets.open("samples/en.epub").use { it.readBytes() }
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().body(Buffer().write(bytes)).build())
            server.start()
            val entry = remote(server.url("/book.epub").toString(), bytes.size.toLong(), sha)
            var last = 0L
            val result = library.importSample(entry) { done, _ -> last = done }
            assertTrue("Expected Added, got $result", result is ImportResult.Added)
            assertEquals(bytes.size.toLong(), last)
            val books = File(context.filesDir, "books")
            assertTrue(File(books, "sample-remote.epub").isFile)
            assertFalse(File(books, "sample-remote.epub.part").exists())

            library.removeFromLibrary((result as ImportResult.Added).book)
            allowAudio = false
            assertTrue(library.importSample(entry) is ImportResult.Added)
            assertEquals(1, audioRequests)
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun `a download with the wrong checksum or status fails and leaves nothing behind`() = runTest {
        MockWebServer().use { server ->
            val bytes = context.assets.open("samples/en.epub").use { it.readBytes() }
            server.enqueue(MockResponse.Builder().body(Buffer().write(bytes)).build())
            server.enqueue(MockResponse.Builder().code(404).build())
            server.start()
            val wrong = remote(server.url("/a.epub").toString(), bytes.size.toLong(), "0".repeat(64))
            assertEquals(ImportResult.Failed, library.importSample(wrong))
            assertFalse(File(context.cacheDir, "samples/${wrong.fileName}").exists())
            assertFalse(File(context.filesDir, "books/${wrong.fileName}").exists())
            assertTrue(db.bookDao().allOnce().isEmpty())
            val missing = remote(server.url("/b.epub").toString(), 12L, null)
            assertEquals(ImportResult.Failed, library.importSample(missing))
            val books = File(context.filesDir, "books")
            assertEquals(emptyList<String>(), books.list()?.toList().orEmpty())
        }
    }

    @Test
    fun `terminal sample download failure deletes partial files while resumable failures keep them`() = runTest {
        val bytes = context.assets.open("samples/en.epub").use { it.readBytes() }
        val chunk = bytes.copyOf(bytes.size / 2)
        MockWebServer().use { server ->
            // Truncated 200 with ETag leaves resumable .part and .etag behind.
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("ETag", "\"sample-v1\"")
                    .body(Buffer().write(chunk))
                    .setHeader("Content-Length", bytes.size.toLong())
                    .onResponseEnd(SocketEffect.CloseSocket())
                    .build(),
            )
            // Resumable network failure (503) keeps .part and .etag intact.
            server.enqueue(MockResponse.Builder().code(503).build())
            // Terminal failure (404 / Gone) cleans up both .part and .etag.
            server.enqueue(MockResponse.Builder().code(404).build())
            server.start()

            val entry = remote(server.url("/sample.epub").toString(), bytes.size.toLong(), null)
            val cacheDir = File(context.cacheDir, "samples")
            val part = File(cacheDir, "${entry.fileName}.part")
            val etag = File(cacheDir, "${entry.fileName}.etag")

            assertEquals(ImportResult.Failed, library.importSample(entry))
            assertTrue("Expected .part after truncated transfer", part.isFile && part.length() == chunk.size.toLong())
            assertTrue("Expected .etag after truncated transfer", etag.isFile)

            assertEquals(ImportResult.Failed, library.importSample(entry))
            assertTrue("Expected .part to be preserved on resumable 503", part.isFile)
            assertTrue("Expected .etag to be preserved on resumable 503", etag.isFile)

            assertEquals(ImportResult.Failed, library.importSample(entry))
            assertFalse("Expected .part to be deleted on terminal 404", part.exists())
            assertFalse("Expected .etag to be deleted on terminal 404", etag.exists())
        }
    }

    @Test
    fun `an HTML page served as a sample is rejected and a retry asks again`() = runTest {
        val page = "<html><body>Please accept our terms</body></html>"
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().body(page).build())
            server.enqueue(MockResponse.Builder().body(page).build())
            server.start()
            val entry = remote(server.url("/gate.epub").toString(), page.length.toLong(), null)
            assertEquals(ImportResult.Failed, library.importSample(entry))
            assertEquals(ImportResult.Failed, library.importSample(entry))
            assertEquals(2, server.requestCount)
            assertEquals(emptyList<String>(), File(context.filesDir, "books").list()?.toList().orEmpty())
        }
    }

    @Test
    fun `a catalog entry without an https source is refused`() {
        val json = """[{"id":"x","kind":"audiobook","language":"en","title":"T","author":"A","bytes":1,
            "licence":"CC0","url":"http://example.com/x.epub"}]"""
        assertThrows(IllegalArgumentException::class.java) { SampleCatalog.parse(json) }
    }

    private fun remote(url: String, bytes: Long, sha256: String?) = SampleEntry(
        id = "remote",
        kind = SampleKind.Audiobook,
        language = "en",
        title = "Remote",
        author = "Someone",
        bytes = bytes,
        licence = "CC0",
        cover = null,
        url = url,
        sha256 = sha256,
        bundledAsset = null,
    )
}
