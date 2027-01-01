package com.chmouel.liseur.data.library

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookFingerprintRow
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.db.LibraryFolder
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.db.ReadingSession
import com.chmouel.liseur.data.db.WorkAlias
import com.chmouel.liseur.domain.BookFingerprints
import com.chmouel.liseur.domain.workIdOf
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Books whose files vanished or moved, driven through real folder walks
 * against a fake documents provider.
 */
@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class MissingBooksScanTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var db: LiseurDatabase
    private lateinit var removal: BookRemoval
    private lateinit var library: LocalLibraryRepository

    private val oldFolder = "content://$AUTHORITY/tree/old"
    private val cardFolder = "content://$AUTHORITY/tree/card"
    private val oldUrl = "content://$AUTHORITY/tree/old/document/old%2Fbook.epub"
    private val cardUrl = "content://$AUTHORITY/tree/card/document/card%2Fbook.epub"

    @Before
    fun open() {
        Robolectric.buildContentProvider(BookRemovalTest.FakeDocs::class.java).create(AUTHORITY)
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LiseurDatabase::class.java,
        ).allowMainThreadQueries().build()
        removal = BookRemoval(
            bookDao = db.bookDao(),
            sessionDao = db.readingSessionDao(),
            peerStateDao = db.syncPeerStateDao(),
            identityDao = db.workIdentityDao(),
            progressDao = db.readingProgressDao(),
            annotationDao = db.annotationDao(),
            annotationSyncDao = db.annotationSyncDao(),
            inTransaction = { work -> db.withTransaction { work() } },
            metadataDao = db.bookMetadataDao(),
        )
        val context = ApplicationProvider.getApplicationContext<Context>()
        val httpClient = DefaultHttpClient()
        val assetRetriever = AssetRetriever(context.contentResolver, httpClient)
        library = LocalLibraryRepository(
            context = context,
            assetRetriever = assetRetriever,
            publicationOpener = PublicationOpener(
                DefaultPublicationParser(context, httpClient = httpClient, assetRetriever = assetRetriever, pdfFactory = null),
            ),
            bookDao = db.bookDao(),
            folderDao = db.libraryFolderDao(),
            bookRemoval = removal,
            fingerprints = BookFingerprintStore(context, db.workIdentityDao()),
            metadataDao = db.bookMetadataDao(),
        )
    }

    @After
    fun close() {
        BookRemovalTest.FakeDocs.children = emptyMap()
        BookRemovalTest.FakeDocs.files = emptyMap()
        BookRemovalTest.FakeDocs.duringWalk = null
        db.close()
    }

    @Test
    fun `a complete scan drops a blank missing book and keeps one that was read`() = runTest {
        BookRemovalTest.FakeDocs.children = mapOf("old" to emptyList())
        db.libraryFolderDao().upsert(LibraryFolder(oldFolder, 1))
        val blank = "content://$AUTHORITY/tree/old/document/old%2Fblank.epub"
        db.bookDao().upsert(book(blank, source = oldFolder))
        db.bookDao().upsert(book(oldUrl, source = oldFolder).copy(lastOpenedAt = 5))
        db.readingSessionDao().insert(session(oldUrl))

        library.rescanAll()

        assertNull(db.bookDao().getByUrl(blank))
        assertNotNull(db.bookDao().getByUrl(oldUrl))
        val report = library.findMissing()
        assertEquals(
            listOf(MissingBook(db.bookDao().getByUrl(oldUrl)!!, MissingReason.NotInFolder(oldFolder))),
            report.missing,
        )
    }

    @Test
    fun `a folder that no longer opens is reported and its books listed`() = runTest {
        db.libraryFolderDao().upsert(LibraryFolder(oldFolder, 1))
        db.bookDao().upsert(book(oldUrl, source = oldFolder))

        library.rescanAll()
        val report = library.findMissing()

        // Nothing was pruned on the strength of a folder that did not open.
        assertNotNull(db.bookDao().getByUrl(oldUrl))
        assertEquals(setOf(oldFolder), library.unreachableFolders.first())
        assertEquals(setOf(oldFolder), report.unreachableFolders)
        assertEquals(listOf(MissingReason.FolderUnreachable(oldFolder)), report.missing.map { it.reason })

        assertEquals(1, library.cleanUpMissing(emptyList(), report.missing).applied)
        assertNull(db.bookDao().getByUrl(oldUrl))
    }

    @Test
    fun `confirming a move gives the new file to the entry holding the reading`() = runTest {
        stageMove()

        val report = library.findMissing()
        assertEquals(listOf(oldUrl to cardUrl), report.moves.map { it.missing.book.url to it.copy.url })
        assertTrue(report.missing.isEmpty())

        val result = library.cleanUpMissing(report.moves, emptyList())

        assertEquals(CleanupResult(applied = 1, skipped = 0), result)
        assertNull(db.bookDao().getByUrl(cardUrl))
        val moved = db.bookDao().getByUrl(oldUrl)!!
        assertEquals(cardUrl, moved.localUri)
        assertEquals(cardFolder, moved.source)
        assertEquals(listOf(oldUrl), db.readingSessionDao().observeAll().first().map { it.bookUrl })

        // The next walk of the card knows the file as that entry: no
        // second entry for it, and nothing pruned.
        library.rescanAll()
        assertEquals(listOf(oldUrl), db.bookDao().allOnce().map { it.url })
        assertTrue(library.findMissing().isEmpty)
    }

    @Test
    fun `a different book at a moved book's old address is left alone`() = runTest {
        stageMove()
        library.cleanUpMissing(library.findMissing().moves, emptyList())

        // The old folder comes back with another book where this one was.
        BookRemovalTest.FakeDocs.children = BookRemovalTest.FakeDocs.children +
            ("old" to listOf(listOf<Any?>("old/book.epub", "book.epub", "application/epub+zip", 1_800L)))
        BookRemovalTest.FakeDocs.files = BookRemovalTest.FakeDocs.files +
            ("old/book.epub" to temp.newFile("other.epub").also { writeEpub(it, OTHER_ID) })
        library.rescanAll()

        assertEquals(listOf(oldUrl), db.bookDao().allOnce().map { it.url })
        val moved = db.bookDao().getByUrl(oldUrl)!!
        assertEquals(cardUrl, moved.localUri)
        assertEquals(listOf(oldUrl), db.readingSessionDao().observeAll().first().map { it.bookUrl })

        val picked = library.importBook(Uri.parse(oldUrl))
        assertEquals(ImportResult.Failed, picked)
        assertEquals(cardUrl, db.bookDao().getByUrl(oldUrl)?.localUri)
    }

    @Test
    fun `an entry that changed since the report is skipped`() = runTest {
        db.libraryFolderDao().upsert(LibraryFolder(oldFolder, 1))
        db.bookDao().upsert(book(oldUrl, source = oldFolder))
        val report = library.findMissing()
        assertEquals(1, report.missing.size)

        // The card goes back in before the reader confirms.
        BookRemovalTest.FakeDocs.children = mapOf(
            "old" to listOf(listOf<Any?>("old/book.epub", "book.epub", "application/epub+zip", 1_700L)),
        )
        BookRemovalTest.FakeDocs.files = mapOf("old/book.epub" to temp.newFile("book.epub").also { writeEpub(it, BOOK_ID) })

        assertEquals(CleanupResult(applied = 0, skipped = 1), library.cleanUpMissing(emptyList(), report.missing))
        assertNotNull(db.bookDao().getByUrl(oldUrl))
    }

    @Test
    fun `a move whose copy was read meanwhile is skipped`() = runTest {
        stageMove()
        val report = library.findMissing()
        db.readingSessionDao().insert(session(cardUrl))

        assertEquals(CleanupResult(applied = 0, skipped = 1), library.cleanUpMissing(report.moves, emptyList()))
        assertNotNull(db.bookDao().getByUrl(cardUrl))
        assertNull(db.bookDao().getByUrl(oldUrl)?.localUri)
    }

    @Test
    fun `removing the folder a moved book reads through lets it go with it`() = runTest {
        stageMove()
        library.cleanUpMissing(library.findMissing().moves, emptyList())
        // No other folder that might still hold it.
        library.removeFolder(LibraryFolder(oldFolder, 1))

        library.removeFolder(LibraryFolder(cardFolder, 2))

        assertNull(db.bookDao().getByUrl(oldUrl))
    }

    @Test
    fun `an incomplete walk prunes nothing and still shelves what it found`() = runTest {
        val found = "content://$AUTHORITY/tree/old/document/old%2Fnew.epub"
        BookRemovalTest.FakeDocs.children = mapOf(
            "old" to listOf(listOf<Any?>("old/new.epub", "new.epub", "application/epub+zip", 1_700L)),
        )
        BookRemovalTest.FakeDocs.files = mapOf("old/new.epub" to temp.newFile("new.epub").also { writeEpub(it, OTHER_ID) })
        BookRemovalTest.FakeDocs.loading = setOf("old")
        try {
            db.libraryFolderDao().upsert(LibraryFolder(oldFolder, 1))
            db.bookDao().upsert(book(oldUrl, source = oldFolder))

            library.rescanAll()

            assertNotNull(db.bookDao().getByUrl(oldUrl))
            assertNotNull(db.bookDao().getByUrl(found))
            assertTrue(library.unreachableFolders.first().isEmpty())
            assertTrue(library.findMissing().isEmpty)
        } finally {
            BookRemovalTest.FakeDocs.loading = emptySet()
        }
    }

    @Test
    fun `a walk does not prune a book shelved while it ran, nor shelve into a folder added back`() = runTest {
        BookRemovalTest.FakeDocs.children = mapOf("old" to emptyList())
        db.libraryFolderDao().upsert(LibraryFolder(oldFolder, 1))
        BookRemovalTest.FakeDocs.duringWalk = {
            BookRemovalTest.FakeDocs.duringWalk = null
            runBlocking { db.bookDao().upsert(book(oldUrl, source = oldFolder)) }
        }

        library.rescanAll()

        assertNotNull(db.bookDao().getByUrl(oldUrl))

        val found = "content://$AUTHORITY/tree/old/document/old%2Fnew.epub"
        BookRemovalTest.FakeDocs.children = mapOf(
            "old" to listOf(listOf<Any?>("old/new.epub", "new.epub", "application/epub+zip", 1_700L)),
        )
        BookRemovalTest.FakeDocs.files = mapOf("old/new.epub" to temp.newFile("new.epub").also { writeEpub(it, OTHER_ID) })
        BookRemovalTest.FakeDocs.duringWalk = {
            BookRemovalTest.FakeDocs.duringWalk = null
            runBlocking {
                db.libraryFolderDao().delete(oldFolder)
                db.libraryFolderDao().upsert(LibraryFolder(oldFolder, 2))
            }
        }

        library.rescanAll()

        assertNull(db.bookDao().getByUrl(found))
        assertNotNull(db.bookDao().getByUrl(oldUrl))
    }

    @Test
    fun `a moved book left reading through a removed folder takes the file back from the next walk`() = runTest {
        stageMove()
        removal.deleteByUrls(listOf(cardUrl))
        // Its folder went while no other could be shown to hold it, so the
        // row still spells its file through the released grant.
        val stale = "content://$AUTHORITY/tree/gone/document/card%2Fbook.epub"
        db.bookDao().setSource(oldUrl, null)
        db.bookDao().setDownloadState(oldUrl, DownloadState.DOWNLOADED, stale)
        db.bookDao().upsert(db.bookDao().getByUrl(oldUrl)!!.copy(fileModifiedAt = 1_700L))
        db.libraryFolderDao().delete(oldFolder)

        library.rescanAll()

        assertEquals(listOf(oldUrl), db.bookDao().allOnce().map { it.url })
        val book = db.bookDao().getByUrl(oldUrl)!!
        assertEquals(cardUrl, book.localUri)
        assertEquals(cardFolder, book.source)
        assertEquals(listOf(oldUrl), db.readingSessionDao().observeAll().first().map { it.bookUrl })
    }

    @Test
    fun `a move keeps the author the work was identified with`() = runTest {
        stageMove(author = "Jane Doe")

        library.cleanUpMissing(library.findMissing().moves, emptyList())

        assertEquals("Jane Doe", db.bookDao().getByUrl(oldUrl)?.identityAuthor)
    }

    @Test
    fun `a copy with reading of its own is a conflict, an alias sync worked out is not`() = runTest {
        stageMove()
        db.workIdentityDao().upsert(WorkAlias(cardUrl, "peer", "work", confidence = "isbn", resolvedAt = 1))
        assertEquals(1, library.findMissing().moves.size)

        db.readingSessionDao().insert(session(cardUrl))
        val report = library.findMissing()

        assertTrue(report.moves.isEmpty())
        assertEquals(listOf(oldUrl to cardUrl), report.conflicts.map { it.missing.book.url to it.copy.url })
    }

    @Test
    fun `removing a missing uploaded book keeps the entry and drops only the file`() = runTest {
        db.libraryFolderDao().upsert(LibraryFolder(oldFolder, 1))
        db.bookDao().upsert(book(oldUrl, source = oldFolder).copy(remoteUuid = "uuid-1"))

        val report = library.findMissing()
        assertEquals(1, library.cleanUpMissing(emptyList(), report.missing).applied)

        val kept = db.bookDao().getByUrl(oldUrl)!!
        assertEquals("uuid-1", kept.remoteUuid)
        assertNull(kept.source)
        assertNull(kept.localUri)
        assertEquals(DownloadState.REMOTE, kept.downloadState)
    }

    /**
     * The old folder no longer opens; the same file sits on the card,
     * already shelved there as a fresh entry. The old entry was read and
     * has a fingerprint of the file.
     */
    private suspend fun stageMove(author: String? = null) {
        val epub = temp.newFile("book.epub").also { writeEpub(it, BOOK_ID, author) }
        BookRemovalTest.FakeDocs.children = mapOf(
            "card" to listOf(listOf<Any?>("card/book.epub", "book.epub", "application/epub+zip", 1_700L)),
        )
        BookRemovalTest.FakeDocs.files = mapOf("card/book.epub" to epub)
        db.libraryFolderDao().upsert(LibraryFolder(oldFolder, 1))
        db.libraryFolderDao().upsert(LibraryFolder(cardFolder, 2))
        val work = workIdOf(BOOK_ID, TITLE, null)
        db.bookDao().upsert(book(oldUrl, source = oldFolder).copy(workId = work, fileModifiedAt = 100, lastOpenedAt = 5))
        db.bookDao().upsert(book(cardUrl, source = cardFolder).copy(workId = work, fileModifiedAt = 1_700L))
        db.readingSessionDao().insert(session(oldUrl))
        val fingerprint = epub.inputStream().use { BookFingerprints.of(it) }
        db.workIdentityDao().saveFingerprint(
            db.bookDao().getByUrl(oldUrl)!!,
            BookFingerprintRow(
                bookUrl = oldUrl,
                sha256 = fingerprint.sha256,
                partialMd5 = fingerprint.partialMd5,
                fileSize = fingerprint.size,
                fileModifiedAt = 100,
                computedAt = 1,
            ),
        )
    }

    private fun book(url: String, source: String?) = Book(
        url = url,
        title = url,
        author = null,
        coverPath = null,
        source = source,
        addedAt = 0,
        lastOpenedAt = null,
    )

    private fun session(bookUrl: String) = ReadingSession(
        bookUrl = bookUrl,
        startedAt = 0,
        endedAt = 60_000,
        lastCheckpointAt = 60_000,
        durationMs = 60_000,
    )

    private fun writeEpub(target: File, identifier: String, author: String? = null) {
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
                    <dc:identifier id="id">$identifier</dc:identifier>
                    <dc:title>$TITLE</dc:title>
                    ${author?.let { "<dc:creator>$it</dc:creator>" }.orEmpty()}
                    <dc:language>en</dc:language>
                  </metadata>
                  <manifest>
                    <item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine><itemref idref="c1"/></spine>
                </package>""",
            )
            put(
                "OEBPS/c1.xhtml",
                """<?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml"><head><title>c1</title></head>
                <body><p>Hello.</p></body></html>""",
            )
        }
    }

    private companion object {
        const val AUTHORITY = "com.chmouel.liseur.test.documents"
        const val TITLE = "A Test Book"
        const val BOOK_ID = "urn:uuid:0f6a7e2c-1111-4222-8333-444455556666"
        const val OTHER_ID = "urn:uuid:9d1e2f3a-7777-4888-9999-000011112222"
    }
}
