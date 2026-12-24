package com.chmouel.liseur.data.library

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookMetadata
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.db.LibraryFolder
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.db.ReadingProgress
import com.chmouel.liseur.data.db.WorkAlias
import com.chmouel.liseur.domain.BookAccessibility
import com.chmouel.liseur.domain.Contributor
import com.chmouel.liseur.domain.Identifier
import com.chmouel.liseur.domain.MetadataSnapshot
import com.chmouel.liseur.domain.MetadataSource
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.toDebugDescription
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/** The `file` source of the details screen (ADR-0016): what is read, when, and when it goes. */
@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class FileMetadataIndexTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var db: LiseurDatabase
    private lateinit var removal: BookRemoval
    private lateinit var retriever: AssetRetriever
    private lateinit var publicationOpener: PublicationOpener
    private lateinit var library: LocalLibraryRepository

    /** Runs once, just before the next write transaction: whatever the user did while a file was read. */
    private var meanwhile: (suspend () -> Unit)? = null

    @Before
    fun open() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Robolectric.buildContentProvider(BookRemovalTest.FakeDocs::class.java).create(DOCS_AUTHORITY)
        db = Room.inMemoryDatabaseBuilder(context, LiseurDatabase::class.java).allowMainThreadQueries().build()
        removal = BookRemoval(
            bookDao = db.bookDao(),
            sessionDao = db.readingSessionDao(),
            peerStateDao = db.syncPeerStateDao(),
            identityDao = db.workIdentityDao(),
            progressDao = db.readingProgressDao(),
            annotationDao = db.annotationDao(),
            annotationSyncDao = db.annotationSyncDao(),
            inTransaction = { work ->
                meanwhile?.also { meanwhile = null }?.invoke()
                db.withTransaction { work() }
            },
            metadataDao = db.bookMetadataDao(),
        )
        val httpClient = DefaultHttpClient()
        retriever = permissionSafeAssetRetriever(context.contentResolver, httpClient)
        publicationOpener = PublicationOpener(
            DefaultPublicationParser(context, httpClient = httpClient, assetRetriever = retriever, pdfFactory = null),
        )
        library = LocalLibraryRepository(
            context = context,
            assetRetriever = retriever,
            publicationOpener = publicationOpener,
            bookDao = db.bookDao(),
            folderDao = db.libraryFolderDao(),
            bookRemoval = removal,
            fingerprints = BookFingerprintStore(context, db.workIdentityDao()),
        )
    }

    @After
    fun close() {
        BookRemovalTest.FakeDocs.children = emptyMap()
        BookRemovalTest.FakeDocs.files = emptyMap()
        BookRemovalTest.FakeDocs.returnedColumns = null
        db.close()
    }

    @Test
    fun `an imported book keeps what its package declares and its measured size`() = runTest {
        val epub = folder.newFile("rich.epub").also { writeEpub(it, RICH_METADATA) }

        val result = library.importBook(Uri.fromFile(epub))

        val url = (result as ImportResult.Added).book.url
        assertTrue(db.bookDao().getByUrl(url)!!.fileMetadataChecked)
        val file = fileRow(url)!!
        assertEquals("The subtitle", file.subtitle)
        assertEquals("First paragraph.\n\nSecond & last.", file.description)
        assertEquals(listOf("Ace Books"), file.publishers)
        assertEquals("1969-03-01", file.published)
        assertEquals(listOf("Science fiction", "Anarchism"), file.subjects)
        assertEquals(
            listOf(
                Contributor("author", "Ursula K. Le Guin"),
                Contributor("illustrator", "Viktor Vasnetsov"),
                Contributor("translator", "Someone Else"),
            ),
            file.contributors,
        )
        assertEquals(listOf(Identifier("isbn", "9780441478125")), file.identifiers)
        assertEquals(epub.length(), file.fileSizeBytes)
        assertEquals(BookAccessibility(features = listOf("tableOfContents"), summary = "Readable."), file.accessibility)
    }

    @Test
    fun `malformed publication errors are logged and backfill retries them`() = runTest {
        val epub = folder.newFile("old.epub").also { file ->
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("not-an-epub"))
                zip.write("not yet a book".toByteArray())
                zip.closeEntry()
            }
        }
        val url = Uri.fromFile(epub).toString()
        val asset = retriever.retrieve(AbsoluteUrl(url)!!).getOrElse {
            error("Could not retrieve test EPUB: ${it.toDebugDescription()}")
        }
        val openError = try {
            publicationOpener.open(asset, allowUserInteraction = false).failureOrNull()?.toDebugDescription()
        } finally {
            asset.close()
        } ?: error("The malformed file should fail while opening")
        assertEquals(ImportResult.Failed, library.importBook(Uri.fromFile(epub)))
        val messages = ShadowLog.getLogsForTag("local-library").map { it.msg }
        assertTrue(
            "Expected the publication error in $messages",
            messages.any { "Could not open book publication $url:" in it && openError in it },
        )
        db.bookDao().upsert(book(url).copy(downloadState = DownloadState.DOWNLOADED, localUri = url))

        library.backfillMetadata(batchSize = 1)
        assertFalse(db.bookDao().getByUrl(url)!!.fileMetadataChecked)
        assertNull(fileRow(url))

        writeEpub(epub, RICH_METADATA)
        library.backfillMetadata(batchSize = 1)

        assertTrue(db.bookDao().getByUrl(url)!!.fileMetadataChecked)
        assertEquals("The subtitle", fileRow(url)?.subtitle)
    }

    @Test
    fun `removing a file forgets its metadata and annotation reconciliation`() = runTest {
        val downloaded = "calibre:1"
        val folderUrl = "content://tree/books"
        val viaFolder = "content://tree/books/document/a.epub"
        db.libraryFolderDao().upsert(LibraryFolder(url = folderUrl, addedAt = 0))
        db.bookDao().upsert(book(downloaded).copy(downloadState = DownloadState.DOWNLOADED, localUri = "file:///x.epub"))
        db.bookDao().upsert(book(viaFolder).copy(source = folderUrl, downloadState = DownloadState.DOWNLOADED))
        for (url in listOf(downloaded, viaFolder)) {
            removal.fileMetadataRead(url, BookMetadata.of(url, MetadataSource.FILE, MetadataSnapshot(subtitle = "S")), null)
            db.bookMetadataDao().upsert(BookMetadata.of(url, MetadataSource.CATALOG, MetadataSnapshot(subtitle = "C")))
            db.workIdentityDao().upsert(
                WorkAlias(url, "peer", "work", WorkAlias.HIGH, annotationsReconciledAt = 1, resolvedAt = 1),
            )
        }

        removal.downloadRemoved(downloaded)
        removal.deleteFolder(db.libraryFolderDao(), folderUrl)

        for (url in listOf(downloaded, viaFolder)) {
            assertFalse(db.bookDao().getByUrl(url)!!.fileMetadataChecked)
            assertEquals(listOf("catalog"), db.bookMetadataDao().forBook(url).map { it.source })
            // A reconciliation that started while the file was here cannot restore its stamp.
            db.workIdentityDao().markAnnotationsReconciled(url, "peer", at = 2)
            assertEquals(0L, db.workIdentityDao().alias(url, "peer")!!.annotationsReconciledAt)
        }
    }

    @Test
    fun `re-adding a folder reads the file again for a book it reaches under another spelling`() = runTest {
        // The parent folder was removed, which dropped the file source;
        // its child comes back with the same unchanged file.
        val documentId = "primary:Books/SF/book.epub"
        BookRemovalTest.FakeDocs.children = mapOf(
            "primary:Books/SF" to listOf(listOf<Any?>(documentId, "book.epub", "application/epub+zip", 1_700L)),
        )
        BookRemovalTest.FakeDocs.files = mapOf(documentId to folder.newFile("book.epub").also { writeEpub(it, RICH_METADATA) })
        val aliasUrl = "content://$DOCS_AUTHORITY/tree/primary%3ABooks/document/primary%3ABooks%2FSF%2Fbook.epub"
        db.bookDao().upsert(book(aliasUrl).copy(downloadState = DownloadState.DOWNLOADED, fileModifiedAt = 1_700L))

        library.addFolder(Uri.parse("content://$DOCS_AUTHORITY/tree/primary%3ABooks%2FSF"))

        assertTrue(db.bookDao().getByUrl(aliasUrl)!!.fileMetadataChecked)
        assertEquals("The subtitle", fileRow(aliasUrl)?.subtitle)
    }

    @Test
    fun `scanning a folder finds books when the provider ignores projection column order`() = runTest {
        BookRemovalTest.FakeDocs.returnedColumns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val rootBookId = "primary:Books/root.epub"
        val subDirId = "primary:Books/Sub Folder"
        val nestedBookId = "primary:Books/Sub Folder/Book, The.epub"
        BookRemovalTest.FakeDocs.children = mapOf(
            "primary:Books" to listOf(
                listOf<Any?>(rootBookId, "root.epub", "application/octet-stream", 1_700L),
                listOf<Any?>(subDirId, "Sub Folder", DocumentsContract.Document.MIME_TYPE_DIR, 1_700L),
            ),
            subDirId to listOf(
                listOf<Any?>(nestedBookId, "Book, The.epub", "application/epub+zip", 1_800L),
            ),
        )
        BookRemovalTest.FakeDocs.files = mapOf(
            rootBookId to folder.newFile("root.epub").also { writeEpub(it, RICH_METADATA) },
            nestedBookId to folder.newFile("nested.epub").also { writeEpub(it, RICH_METADATA) },
        )

        library.addFolder(Uri.parse("content://$DOCS_AUTHORITY/tree/primary%3ABooks"))

        val books = db.bookDao().allOnce().map { it.url }.toSet()
        assertEquals(
            setOf(
                "content://$DOCS_AUTHORITY/tree/primary%3ABooks/document/primary%3ABooks%2Froot.epub",
                "content://$DOCS_AUTHORITY/tree/primary%3ABooks/document/primary%3ABooks%2FSub%20Folder%2FBook%2C%20The.epub",
            ),
            books,
        )
    }

    @Test
    fun `missing mime type column marks the scan incomplete so existing books are not pruned`() = runTest {
        BookRemovalTest.FakeDocs.returnedColumns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        )
        val tree = "content://$DOCS_AUTHORITY/tree/primary%3ABooks"
        val rootBookId = "primary:Books/root.epub"
        val nestedUrl = "$tree/document/primary%3ABooks%2FSub%2Fnested.epub"
        BookRemovalTest.FakeDocs.children = mapOf(
            "primary:Books" to listOf(
                listOf<Any?>(rootBookId, "root.epub", "application/epub+zip", 1_700L),
            ),
        )
        BookRemovalTest.FakeDocs.files = mapOf(
            rootBookId to folder.newFile("root.epub").also { writeEpub(it, RICH_METADATA) },
        )
        db.libraryFolderDao().upsert(LibraryFolder(tree, 1))
        db.bookDao().upsert(book(nestedUrl).copy(source = tree))

        library.rescanAll()

        val books = db.bookDao().allOnce().map { it.url }.toSet()
        assertEquals(
            setOf(
                "$tree/document/primary%3ABooks%2Froot.epub",
                nestedUrl,
            ),
            books,
        )
    }

    @Test
    fun `a file read that finishes after its download was removed stores nothing`() = runTest {
        val url = "calibre:1"
        db.bookDao().upsert(book(url))
        removal.downloadArrived(url, "file:///x.epub", downloadedAt = 1, fileModifiedAt = null)
        val read = BookMetadata.of(url, MetadataSource.FILE, MetadataSnapshot(subtitle = "S"))
        removal.downloadRemoved(url)

        removal.fileMetadataRead(url, read, downloadedAt = 1)
        assertFalse(db.bookDao().getByUrl(url)!!.fileMetadataChecked)
        assertTrue(db.bookMetadataDao().forBook(url).isEmpty())

        // Downloaded again at the same path before the old read landed:
        // that read describes the copy that was removed, not this one.
        removal.downloadArrived(url, "file:///x.epub", downloadedAt = 2, fileModifiedAt = null)
        removal.fileMetadataRead(url, read, downloadedAt = 1)
        assertFalse(db.bookDao().getByUrl(url)!!.fileMetadataChecked)
        assertTrue(db.bookMetadataDao().forBook(url).isEmpty())

        removal.fileMetadataRead(url, read, downloadedAt = 2)
        assertTrue(db.bookDao().getByUrl(url)!!.fileMetadataChecked)

        // A newer copy landing over this one makes its details unread
        // again, so a failed index of the new copy leaves the backfill to it.
        removal.downloadArrived(url, "file:///x.epub", downloadedAt = 3, fileModifiedAt = null)
        assertFalse(db.bookDao().getByUrl(url)!!.fileMetadataChecked)
        assertTrue(db.bookMetadataDao().forBook(url).isEmpty())
    }

    @Test
    fun `a download read that lost to a newer download writes none of what it found`() = runTest {
        val url = "calibre:1"
        val epub = folder.newFile("old.epub").also { writeEpub(it, RICH_METADATA + SERIES) }
        val fileUrl = AbsoluteUrl(Uri.fromFile(epub).toString())!!
        db.bookDao().upsert(book(url))
        removal.downloadArrived(url, fileUrl.toString(), downloadedAt = 2, fileModifiedAt = null)

        library.indexDownloadedFile(fileUrl, url, downloadedAt = 1)

        val untouched = db.bookDao().getByUrl(url)!!
        assertNull(untouched.seriesName)
        assertFalse(untouched.fileMetadataChecked)
        assertNull(fileRow(url))

        library.indexDownloadedFile(fileUrl, url, downloadedAt = 2)

        val indexed = db.bookDao().getByUrl(url)!!
        assertEquals("Earthsea", indexed.seriesName)
        assertTrue(indexed.fileMetadataChecked)
    }

    @Test
    fun `a reread that finishes after its file was removed keeps the reading state`() = runTest {
        val epub = folder.newFile("other.epub").also { writeEpub(it, RICH_METADATA) }
        val url = Uri.fromFile(epub).toString()
        // The stored work differs from the file's, so a write would
        // start the book fresh and forget where it was read to.
        db.bookDao().upsert(book(url).copy(downloadState = DownloadState.DOWNLOADED, workId = "another work"))
        db.readingProgressDao().upsert(
            ReadingProgress(bookUrl = url, locatorJson = "{}", totalProgression = 0.4, updatedAt = 1, readAt = 1),
        )
        meanwhile = { removal.downloadRemoved(url) }

        library.backfillAuthors()

        assertEquals(0.4, db.readingProgressDao().get(url)!!.totalProgression!!, 1e-9)
        val book = db.bookDao().getByUrl(url)!!
        assertEquals("Book", book.title)
        assertEquals("another work", book.workId)
        assertNull(fileRow(url))
    }

    @Test
    fun `a series read that finishes after its download was removed writes nothing`() = runTest {
        val url = "calibre:1"
        val epub = folder.newFile("series.epub").also { writeEpub(it, RICH_METADATA + SERIES) }
        db.bookDao().upsert(book(url))
        removal.downloadArrived(url, Uri.fromFile(epub).toString(), downloadedAt = 1, fileModifiedAt = null)
        meanwhile = { removal.downloadRemoved(url) }

        library.backfillSeries()

        assertNull(db.bookDao().getByUrl(url)!!.seriesName)
    }

    @Test
    fun `a different book at the same path drops both sources of the old one`() = runTest {
        val url = "file:///shelf/a.epub"
        db.bookDao().upsert(book(url).copy(downloadState = DownloadState.DOWNLOADED))
        removal.fileMetadataRead(url, BookMetadata.of(url, MetadataSource.FILE, MetadataSnapshot(subtitle = "Old")), null)
        db.bookMetadataDao().upsert(BookMetadata.of(url, MetadataSource.CATALOG, MetadataSnapshot(subtitle = "Old")))

        removal.contentReplaced(url)

        assertTrue(db.bookMetadataDao().forBook(url).isEmpty())
        assertFalse(db.bookDao().getByUrl(url)!!.fileMetadataChecked)
    }

    private suspend fun fileRow(url: String): MetadataSnapshot? =
        db.bookMetadataDao().forBook(url).singleOrNull { it.source == MetadataSource.FILE.key }?.toSnapshot()

    private fun book(url: String) = Book(
        url = url,
        title = "Book",
        author = null,
        coverPath = null,
        source = null,
        addedAt = 0,
        lastOpenedAt = null,
        remoteUuid = "remote",
        downloadState = DownloadState.REMOTE,
    )

    private val RICH_METADATA = """
        <dc:identifier id="id">urn:isbn:9780441478125</dc:identifier>
        <dc:title>A Test Book</dc:title>
        <meta property="title-type" refines="#sub">subtitle</meta>
        <dc:title id="sub">The subtitle</dc:title>
        <dc:creator>Ursula K. Le Guin</dc:creator>
        <dc:contributor id="trl">Someone Else</dc:contributor>
        <meta refines="#trl" property="role" scheme="marc:relators">ann</meta>
        <meta refines="#trl" property="role" scheme="marc:relators">trl</meta>
        <meta refines="#trl" property="role" scheme="marc:relators">win</meta>
        <dc:contributor id="art">Viktor Vasnetsov</dc:contributor>
        <meta refines="#art" property="role" scheme="marc:relators">art</meta>
        <meta refines="#art" property="alternate-script">Виктор Васнецов</meta>
        <dc:publisher>Ace Books</dc:publisher>
        <dc:date>1969-03-01</dc:date>
        <dc:subject>Science fiction</dc:subject>
        <dc:subject>Anarchism</dc:subject>
        <dc:description>&lt;p&gt;First paragraph.&lt;/p&gt;&lt;img src="x.png"/&gt;&lt;p&gt;Second &amp;amp; last.&lt;/p&gt;</dc:description>
        <meta property="schema:accessibilityFeature">tableOfContents</meta>
        <meta property="schema:accessibilityFeature">madeUpFeature</meta>
        <meta property="schema:accessibilitySummary">Readable.</meta>
    """.trimIndent()

    private val SERIES = """
        <meta property="belongs-to-collection" id="c">Earthsea</meta>
        <meta refines="#c" property="collection-type">series</meta>
        <meta refines="#c" property="group-position">2</meta>
    """.trimIndent()

    private fun writeEpub(target: File, metadata: String) {
        ZipOutputStream(target.outputStream()).use { zip ->
            val mimetype = "application/epub+zip".toByteArray()
            zip.setMethod(ZipOutputStream.STORED)
            zip.putNextEntry(
                ZipEntry("mimetype").apply {
                    size = mimetype.size.toLong()
                    compressedSize = mimetype.size.toLong()
                    crc = CRC32().apply { update(mimetype) }.value
                },
            )
            zip.write(mimetype)
            zip.closeEntry()
            zip.setMethod(ZipOutputStream.DEFLATED)
            fun put(name: String, body: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
            put(
                "META-INF/container.xml",
                """<?xml version="1.0" encoding="UTF-8"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>""",
            )
            put(
                "OEBPS/content.opf",
                """<?xml version="1.0" encoding="UTF-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id" xml:lang="en-US">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    $metadata
                    <dc:language>en</dc:language>
                    <meta property="dcterms:modified">2020-01-01T00:00:00Z</meta>
                  </metadata>
                  <manifest>
                    <item id="c1" href="chapter.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine>
                    <itemref idref="c1"/>
                  </spine>
                </package>""",
            )
            put(
                "OEBPS/chapter.xhtml",
                """<?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml">
                  <head><title>One</title></head>
                  <body><p>Words.</p></body>
                </html>""",
            )
        }
    }
}

private const val DOCS_AUTHORITY = "com.chmouel.liseur.test.metadata.documents"
