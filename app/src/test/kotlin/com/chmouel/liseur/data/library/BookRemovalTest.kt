package com.chmouel.liseur.data.library

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.db.AnnotationSync
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.AnnotationKind
import com.chmouel.liseur.data.db.BookAnnotation
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.db.LibraryFolder
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.db.ReadingProgress
import com.chmouel.liseur.data.db.ReadingSession
import com.chmouel.liseur.data.db.WorkAlias
import com.chmouel.liseur.domain.LibraryFilterOption
import com.chmouel.liseur.domain.LibraryFilters
import com.chmouel.liseur.translate.SavedTranslations
import com.chmouel.liseur.translate.TranslationCacheDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class BookRemovalTest {

    private lateinit var db: LiseurDatabase
    private lateinit var removal: BookRemoval
    private lateinit var library: LocalLibraryRepository
    private var historyRefreshRequests = 0
    private val forgotten = mutableListOf<List<String>>()
    private val forgetting = mutableListOf<List<String>>()
    private val keptAfterRollback = mutableListOf<List<String>>()
    private var cleanup: suspend () -> Unit = {}
    private val trackerKept = mutableSetOf<String>()

    @Before
    fun open() {
        Robolectric.buildContentProvider(FakeDocs::class.java).create(DOCS_AUTHORITY)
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
            bookOrbitBindings = db.bookOrbitBindingDao(),
            remoteStatsDao = db.remoteStatsDao(),
            onReadingHistoryRemoved = { historyRefreshRequests++ },
            uploadRefusalDao = db.uploadRefusalDao(),
            aiPreferencesDao = db.bookAiPreferencesDao(),
            glossaryDao = db.glossaryDao(),
            evaluationDao = db.bookEvaluationDao(),
            onBooksForgetting = { forgetting += it },
            onBooksForgotten = { urls, committed ->
                if (committed) {
                    cleanup()
                    forgotten += urls
                } else keptAfterRollback += urls
            },
            trackerKeeps = { it in trackerKept },
        )
        val context = ApplicationProvider.getApplicationContext<Context>()
        val httpClient = DefaultHttpClient()
        val assetRetriever = AssetRetriever(context.contentResolver, httpClient)
        library = LocalLibraryRepository(
            context = context,
            assetRetriever = assetRetriever,
            publicationOpener = PublicationOpener(
                publicationParser = DefaultPublicationParser(
                    context,
                    httpClient = httpClient,
                    assetRetriever = assetRetriever,
                    pdfFactory = null,
                ),
            ),
            bookDao = db.bookDao(),
            folderDao = db.libraryFolderDao(),
            bookRemoval = removal,
            fingerprints = BookFingerprintStore(context, db.workIdentityDao()),
        )
    }

    @After
    fun close() {
        FakeDocs.children = emptyMap()
        FakeDocs.loading = emptySet()
        FakeDocs.answersIsChild = false
        FakeDocs.files = emptyMap()
        FakeDocs.returnedColumns = null
        db.close()
    }

    @Test
    fun `removing a folder re-homes a surviving book with a new source`() = runTest {
        val oldFolder = "content://$DOCS_AUTHORITY/tree/parent"
        val newFolder = "content://$DOCS_AUTHORITY/tree/child"
        val url = "content://$DOCS_AUTHORITY/tree/parent/document/book"
        db.libraryFolderDao().upsert(LibraryFolder(oldFolder, 1))
        db.bookDao().upsert(book(url).copy(source = oldFolder, remoteUuid = "remote"))

        removal.deleteFolder(db.libraryFolderDao(), oldFolder, mapOf(url to newFolder))

        assertEquals(url, db.bookDao().getByUrl(url)?.url)
        assertEquals(newFolder, db.bookDao().getByUrl(url)?.source)
    }

    @Test
    fun `books deleted or replaced are reported once each`() = runTest {
        db.bookDao().upsert(book("gone"))
        db.bookDao().upsert(book("swapped"))

        removal.deleteByUrls(listOf("gone", "gone"))
        removal.contentReplaced("swapped")

        assertEquals(listOf(listOf("gone"), listOf("swapped")), forgotten)
    }

    @Test
    fun `a reimport waits for the old files at its URL to be removed`() = runTest {
        val committed = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        cleanup = {
            committed.complete(Unit)
            finish.await()
        }
        db.bookDao().upsert(book("story"))
        val removalJob = async { removal.deleteByUrls(listOf("story")) }
        committed.await()
        db.bookDao().upsert(book("story"))
        val download = async(start = CoroutineStart.UNDISPATCHED) { removal.awaitCleanup("story") }
        assertTrue(download.isActive)
        removal.awaitCleanup("another")
        finish.complete(Unit)
        removalJob.await()
        download.await()
    }

    @Test
    fun `a book is reported forgotten only once the outer transaction commits`() = runTest {
        db.bookDao().upsert(book("swapped"))

        runCatching {
            removal.together {
                removal.contentReplaced("swapped")
                assertEquals(listOf(listOf("swapped")), forgetting)
                assertTrue(forgotten.isEmpty())
                error("reindex failed")
            }
        }
        assertTrue(forgotten.isEmpty())
        assertEquals(listOf(listOf("swapped")), keptAfterRollback)

        removal.together { removal.contentReplaced("swapped") }
        assertEquals(listOf(listOf("swapped")), forgotten)
    }

    @Test
    fun `deleting a book deletes its sessions and leaves other history`() = runTest {
        db.bookDao().upsert(book("gone"))
        db.bookDao().upsert(book("kept"))
        db.readingSessionDao().insert(session("gone"))
        db.readingSessionDao().insert(session("kept"))
        db.syncPeerStateDao().persistPending(
            "gone",
            "peer",
            0.8,
            "Reading",
            1_000,
            locatorJson = """{"href":"gone","locations":{"liseurAnchor":1}}""",
            editionSha = "sha-gone",
        )
        db.syncPeerStateDao().persistPending(
            "kept",
            "peer",
            0.4,
            "Reading",
            1_000,
            locatorJson = """{"href":"kept","locations":{"liseurAnchor":1}}""",
            editionSha = "sha-kept",
        )

        // Account switching and catalog pruning already hold a transaction;
        // Room must safely fold this removal into that same boundary.
        db.withTransaction { removal.deleteByUrls(listOf("gone")) }

        assertNull(db.bookDao().getByUrl("gone"))
        assertNotNull(db.bookDao().getByUrl("kept"))
        assertNull(db.syncPeerStateDao().get("gone", "peer"))
        assertEquals("sha-kept", db.syncPeerStateDao().get("kept", "peer")?.pendingEditionSha)
        assertEquals(listOf("kept"), db.readingSessionDao().observeAll().first().map { it.bookUrl })
    }

    @Test
    fun `deleting captured local reading clears remote residual proof and requests refresh`() = runTest {
        val peer = "liseursync|https://sync|account"
        val date = "2026-10-05"
        db.bookDao().upsert(book("gone"))
        db.readingSessionDao().insert(session("gone"))
        db.remoteStatsDao().upsertDays(
            listOf(com.chmouel.liseur.data.db.RemoteStatsDay(peer, date, "UTC", 0, refreshedAt = 9_000_000)),
        )
        db.remoteStatsDao().upsertWindow(
            com.chmouel.liseur.data.db.RemoteStatsWindow(
                peer, "7d", date, date, "UTC", 0, "", 0, refreshedAt = 9_000_000,
            ),
        )

        removal.deleteByUrls(listOf("gone"))

        assertTrue(db.remoteStatsDao().days(peer, "UTC").isEmpty())
        assertTrue(db.remoteStatsDao().windows(peer, "UTC").isEmpty())
        assertEquals(1, historyRefreshRequests)
    }

    @Test
    fun `disconnect removes remote-only history but keeps downloaded history`() = runTest {
        db.bookDao().upsert(book("remote", remoteUuid = "remote"))
        db.bookDao().upsert(
            book("downloaded", remoteUuid = "downloaded").copy(
                localUri = "content://downloads/downloaded.epub",
                downloadState = DownloadState.DOWNLOADED,
            ),
        )
        db.readingSessionDao().insert(session("remote"))
        db.readingSessionDao().insert(session("downloaded"))

        removal.deleteRemoteNotDownloaded()

        assertNull(db.bookDao().getByUrl("remote"))
        assertNotNull(db.bookDao().getByUrl("downloaded"))
        assertEquals(
            listOf("downloaded"),
            db.readingSessionDao().observeAll().first().map { it.bookUrl },
        )
    }

    @Test
    fun `removing a parent folder keeps a book still held by a child folder`() = runTest {
        val parent =
            "content://com.android.externalstorage.documents/tree/" +
                "primary%3ADocuments/document/primary%3ADocuments"
        val child =
            "content://com.android.externalstorage.documents/tree/" +
                "primary%3ADocuments%2Fbooks/document/primary%3ADocuments%2Fbooks"
        val bookUrl =
            "content://com.android.externalstorage.documents/tree/" +
                "primary%3ADocuments/document/primary%3ADocuments%2Fbooks%2Fbook.epub"
        db.libraryFolderDao().upsert(LibraryFolder(parent, 1))
        db.libraryFolderDao().upsert(LibraryFolder(child, 2))
        db.bookDao().upsert(book("kept").copy(url = bookUrl, source = parent))
        db.readingSessionDao().insert(session(bookUrl))

        library.removeFolder(LibraryFolder(parent, 1))

        assertNull(db.libraryFolderDao().getAll().firstOrNull { it.url == parent })
        assertNotNull(db.libraryFolderDao().getAll().firstOrNull { it.url == child })
        assertNotNull(db.bookDao().getByUrl(bookUrl))
        assertEquals(child, db.bookDao().getByUrl(bookUrl)?.source)
        assertEquals(listOf(bookUrl), db.readingSessionDao().observeAll().first().map { it.bookUrl })
    }

    @Test
    fun `removing a folder keeps an uploaded book as remote-only`() = runTest {
        db.libraryFolderDao().upsert(LibraryFolder("tree", 1))
        db.bookDao().upsert(
            book("adopted", remoteUuid = "remote").copy(
                source = "tree",
                downloadState = DownloadState.DOWNLOADED,
            ),
        )
        db.readingSessionDao().insert(session("adopted"))

        removal.deleteFolder(db.libraryFolderDao(), "tree")

        val adopted = db.bookDao().getByUrl("adopted")
        assertNotNull(adopted)
        assertEquals("remote", adopted?.remoteUuid)
        assertNull(adopted?.source)
        assertEquals(DownloadState.REMOTE, adopted?.downloadState)
        assertEquals(listOf("adopted"), db.readingSessionDao().observeAll().first().map { it.bookUrl })
    }

    @Test
    fun `removing a folder leaves a book in the app's own storage openable`() = runTest {
        // The file is not in the folder at all, so releasing the folder
        // takes nothing away from it. Demoting it to REMOTE would hide a
        // download that is sitting on disk and offer to fetch it again.
        db.libraryFolderDao().upsert(LibraryFolder("tree", 1))
        db.bookDao().upsert(
            book("downloaded", remoteUuid = "remote").copy(
                source = "tree",
                localUri = "content://downloads/downloaded.epub",
                downloadState = DownloadState.DOWNLOADED,
            ),
        )

        removal.deleteFolder(db.libraryFolderDao(), "tree")

        val kept = db.bookDao().getByUrl("downloaded")
        assertNull(kept?.source)
        assertEquals(DownloadState.DOWNLOADED, kept?.downloadState)
        assertEquals("content://downloads/downloaded.epub", kept?.localUri)
        assertNotNull(kept?.openableUrl)
    }

    @Test
    fun `re-adding a folder under another spelling gives an uploaded book its file back`() =
        runTest {
            // The parent was removed, so the row is sourceless and REMOTE.
            // Adding the child back reaches it by identity rather than by
            // URL — a tree rooted one level down spells the same document
            // differently — and joining the folder without taking the file
            // back would leave the reader offered a download of the book
            // they are standing on.
            FakeDocs.children = mapOf(
                "primary:Books/SF" to listOf(
                    listOf<Any?>(
                        "primary:Books/SF/book.epub",
                        "book.epub",
                        "application/epub+zip",
                        1_700L,
                    ),
                ),
            )
            val tree = "content://$DOCS_AUTHORITY/tree/primary%3ABooks%2FSF"
            val aliasUrl = "content://$DOCS_AUTHORITY/tree/primary%3ABooks" +
                "/document/primary%3ABooks%2FSF%2Fbook.epub"
            db.bookDao().upsert(
                book(aliasUrl, remoteUuid = "remote").copy(
                    downloadState = DownloadState.REMOTE,
                    fileModifiedAt = 1_700L,
                ),
            )

            library.addFolder(Uri.parse(tree))

            val readopted = db.bookDao().getByUrl(aliasUrl)
            assertEquals(tree, readopted?.source)
            assertEquals(DownloadState.DOWNLOADED, readopted?.downloadState)
            // Under its own URL, which the reader's place hangs off, and
            // not as a second entry beside it.
            assertEquals(listOf(aliasUrl), db.bookDao().allOnce().map { it.url })
        }

    @Test
    fun `re-adding a folder leaves a book another folder still holds alone`() = runTest {
        FakeDocs.children = mapOf(
            "primary:Books/SF" to listOf(
                listOf<Any?>(
                    "primary:Books/SF/book.epub",
                    "book.epub",
                    "application/epub+zip",
                    1_700L,
                ),
            ),
        )
        val other = "content://$DOCS_AUTHORITY/tree/primary%3AElsewhere"
        val tree = "content://$DOCS_AUTHORITY/tree/primary%3ABooks%2FSF"
        val aliasUrl = "content://$DOCS_AUTHORITY/tree/primary%3ABooks" +
            "/document/primary%3ABooks%2FSF%2Fbook.epub"
        db.libraryFolderDao().upsert(LibraryFolder(other, 1))
        db.bookDao().upsert(
            book(aliasUrl, remoteUuid = "remote").copy(
                source = other,
                downloadState = DownloadState.REMOTE,
                fileModifiedAt = 1_700L,
            ),
        )

        library.addFolder(Uri.parse(tree))

        // A row already looked after stays where it is: taking it would
        // let removing this folder delete a book the other still holds.
        assertEquals(other, db.bookDao().getByUrl(aliasUrl)?.source)
        assertEquals(DownloadState.REMOTE, db.bookDao().getByUrl(aliasUrl)?.downloadState)
    }

    @Test
    fun `a tree that would not be read does not cost a book its shelf row`() = runTest {
        // The survivor's provider declines isChildDocument and will not
        // list its children either, and its ids are opaque, so comparing
        // them says nothing. None of that is evidence the book has gone.
        val removed = "content://$DOCS_AUTHORITY/tree/parent"
        val survivor = "content://$DOCS_AUTHORITY/tree/2f9c11"
        val bookUrl = "content://$DOCS_AUTHORITY/tree/parent/document/4a7e30"
        db.libraryFolderDao().upsert(LibraryFolder(removed, 1))
        db.libraryFolderDao().upsert(LibraryFolder(survivor, 2))
        db.bookDao().upsert(book(bookUrl).copy(source = removed))
        db.readingSessionDao().insert(session(bookUrl))

        library.removeFolder(LibraryFolder(removed, 1))

        // Kept, and under no folder: naming one would be picking a tree
        // out of the air, and the first complete scan of the wrong tree
        // would then prune the row and take the sessions with it.
        assertNotNull(db.bookDao().getByUrl(bookUrl))
        assertNull(db.bookDao().getByUrl(bookUrl)?.source)
        assertEquals(listOf(bookUrl), db.readingSessionDao().observeAll().first().map { it.bookUrl })
    }

    @Test
    fun `a scan that finds the file takes such a book back`() = runTest {
        // The other half of keeping it: belonging to nothing is not a
        // dead end, because readopt() claims a sourceless row the moment
        // a scan actually reaches the file.
        val removed = "content://$DOCS_AUTHORITY/tree/parent"
        val survivor = "content://$DOCS_AUTHORITY/tree/2f9c11"
        val bookUrl = "content://$DOCS_AUTHORITY/tree/parent/document/4a7e30"
        db.libraryFolderDao().upsert(LibraryFolder(removed, 1))
        db.libraryFolderDao().upsert(LibraryFolder(survivor, 2))
        db.bookDao().upsert(book(bookUrl).copy(source = removed, fileModifiedAt = 1_700L))

        library.removeFolder(LibraryFolder(removed, 1))
        assertNull(db.bookDao().getByUrl(bookUrl)?.source)

        // The provider comes back, and the file is where it always was.
        FakeDocs.children = mapOf(
            "2f9c11" to listOf(
                listOf<Any?>("4a7e30", "book.epub", "application/epub+zip", 1_700L),
            ),
        )
        library.addFolder(Uri.parse(survivor))

        assertEquals(survivor, db.bookDao().getByUrl(bookUrl)?.source)
        assertEquals(listOf(bookUrl), db.bookDao().allOnce().map { it.url })
    }

    @Test
    fun `a listing that is still arriving keeps the book it has not mentioned yet`() = runTest {
        // A cloud provider answers immediately with what it has and sets
        // EXTRA_LOADING while the rest is on its way. Reading that first
        // answer as the whole folder deletes every book it has not got
        // to yet.
        FakeDocs.children = mapOf("2f9c11" to emptyList())
        FakeDocs.loading = setOf("2f9c11")
        val removed = "content://$DOCS_AUTHORITY/tree/parent"
        val survivor = "content://$DOCS_AUTHORITY/tree/2f9c11"
        val bookUrl = "content://$DOCS_AUTHORITY/tree/parent/document/4a7e30"
        db.libraryFolderDao().upsert(LibraryFolder(removed, 1))
        db.libraryFolderDao().upsert(LibraryFolder(survivor, 2))
        db.bookDao().upsert(book(bookUrl).copy(source = removed))

        library.removeFolder(LibraryFolder(removed, 1))

        assertNotNull(db.bookDao().getByUrl(bookUrl))
        assertNull(db.bookDao().getByUrl(bookUrl)?.source)
    }

    @Test
    fun `an ordinary scan does not prune against a listing that is still arriving`() = runTest {
        // The same cursor reaches the everyday scan, where reading it as
        // complete prunes books whose files are perfectly well there.
        FakeDocs.children = mapOf("2f9c11" to emptyList())
        FakeDocs.loading = setOf("2f9c11")
        val tree = "content://$DOCS_AUTHORITY/tree/2f9c11"
        val bookUrl = "content://$DOCS_AUTHORITY/tree/2f9c11/document/4a7e30"
        db.bookDao().upsert(book(bookUrl).copy(source = tree))

        library.addFolder(Uri.parse(tree))

        assertNotNull(db.bookDao().getByUrl(bookUrl))
        assertEquals(tree, db.bookDao().getByUrl(bookUrl)?.source)
    }

    @Test
    fun `a tree that was read and did not have the book lets it go`() = runTest {
        // The other side of it: a complete listing that does not mention
        // the file is evidence, and the row goes as it always has.
        FakeDocs.children = mapOf("2f9c11" to emptyList())
        val removed = "content://$DOCS_AUTHORITY/tree/parent"
        val survivor = "content://$DOCS_AUTHORITY/tree/2f9c11"
        val bookUrl = "content://$DOCS_AUTHORITY/tree/parent/document/4a7e30"
        db.libraryFolderDao().upsert(LibraryFolder(removed, 1))
        db.libraryFolderDao().upsert(LibraryFolder(survivor, 2))
        db.bookDao().upsert(book(bookUrl).copy(source = removed))

        library.removeFolder(LibraryFolder(removed, 1))

        assertNull(db.bookDao().getByUrl(bookUrl))
    }

    @Test
    fun `another provider's unreadable tree is not offered a home`() = runTest {
        // A document id is unique within one authority and meaningless
        // outside it, so a tree that could not be read over there says
        // nothing about this book.
        val removed = "content://$DOCS_AUTHORITY/tree/parent"
        val elsewhere = "content://com.example.other/tree/2f9c11"
        val bookUrl = "content://$DOCS_AUTHORITY/tree/parent/document/4a7e30"
        db.libraryFolderDao().upsert(LibraryFolder(removed, 1))
        db.libraryFolderDao().upsert(LibraryFolder(elsewhere, 2))
        db.bookDao().upsert(book(bookUrl).copy(source = removed))

        library.removeFolder(LibraryFolder(removed, 1))

        assertNull(db.bookDao().getByUrl(bookUrl))
    }

    @Test
    fun `a provider that does not do containment is walked rather than believed`() = runTest {
        // DocumentsProvider.isChildDocument returns false by default, so
        // "no" and "I have never implemented this" arrive in the same
        // words. Taking that as a denial deletes a book the surviving
        // tree is holding, and the next scan re-adds it under a URL the
        // reader's place and marks know nothing about.
        FakeDocs.answersIsChild = true
        FakeDocs.children = mapOf(
            "child" to listOf(
                listOf<Any?>("child/book.epub", "book.epub", "application/epub+zip", 1_700L),
            ),
        )
        val removed = "content://$DOCS_AUTHORITY/tree/parent"
        val survivor = "content://$DOCS_AUTHORITY/tree/child"
        val bookUrl = "content://$DOCS_AUTHORITY/tree/parent/document/child%2Fbook.epub"
        db.libraryFolderDao().upsert(LibraryFolder(removed, 1))
        db.libraryFolderDao().upsert(LibraryFolder(survivor, 2))
        db.bookDao().upsert(book(bookUrl).copy(source = removed))
        db.readingSessionDao().insert(session(bookUrl))

        library.removeFolder(LibraryFolder(removed, 1))

        assertEquals(survivor, db.bookDao().getByUrl(bookUrl)?.source)
        assertEquals(listOf(bookUrl), db.readingSessionDao().observeAll().first().map { it.bookUrl })
    }

    @Test
    fun `removing a folder keeps a book with a private copy and no server`() = runTest {
        // Disconnecting an account clears remote_uuid on purpose and
        // leaves the download where it is, so a row can have a file of
        // its own and no server behind it. The folder never held that
        // file and removing it must not take the book.
        db.libraryFolderDao().upsert(LibraryFolder("tree", 1))
        db.bookDao().upsert(
            book("unlinked").copy(
                source = "tree",
                localUri = "content://downloads/unlinked.epub",
                downloadState = DownloadState.DOWNLOADED,
            ),
        )
        db.readingSessionDao().insert(session("unlinked"))

        removal.deleteFolder(db.libraryFolderDao(), "tree")

        val kept = db.bookDao().getByUrl("unlinked")
        assertNotNull(kept)
        assertNull(kept?.source)
        assertEquals(DownloadState.DOWNLOADED, kept?.downloadState)
        assertEquals("content://downloads/unlinked.epub", kept?.localUri)
        assertNotNull(kept?.openableUrl)
        assertEquals(
            listOf("unlinked"),
            db.readingSessionDao().observeAll().first().map { it.bookUrl },
        )
    }

    @Test
    fun `removing a large folder deletes books in bounded batches`() = runTest {
        db.libraryFolderDao().upsert(LibraryFolder("tree", 1))
        val urls = (0 until 1_000).map { "book-$it" }
        urls.forEach { url -> db.bookDao().upsert(book(url).copy(source = "tree")) }

        removal.deleteFolder(db.libraryFolderDao(), "tree")

        assertTrue(db.bookDao().allOnce().isEmpty())
    }

    @Test
    fun `removing a folder removes its books and keeps the other folder`() = runTest {
        db.libraryFolderDao().upsert(
            LibraryFolder("tree", 1),
        )
        db.libraryFolderDao().upsert(
            LibraryFolder("other", 2),
        )
        db.bookDao().upsert(book("gone").copy(source = "tree"))
        db.bookDao().upsert(book("kept").copy(source = "other"))

        removal.deleteFolder(db.libraryFolderDao(), "tree")

        assertNull(db.libraryFolderDao().getAll().firstOrNull { it.url == "tree" })
        assertNotNull(db.libraryFolderDao().getAll().firstOrNull { it.url == "other" })
        assertNull(db.bookDao().getByUrl("gone"))
        assertNotNull(db.bookDao().getByUrl("kept"))
    }

    @Test
    fun `a book removed from this device keeps its marks and its agreements`() = runTest {
        db.bookDao().upsert(book("gone"))
        db.annotationDao().upsert(mark())
        db.annotationSyncDao().upsert(syncRow())

        db.withTransaction { removal.deleteByUrls(listOf("gone")) }

        // Removing a book from this device says nothing about the
        // highlights in it: they are still on the server and still on
        // the other phone. Dropping only the agreements would be worse
        // than useless — the book coming back would push every mark
        // again as if it were new.
        assertNotNull(db.annotationDao().byId("mark-1"))
        assertNotNull(db.annotationSyncDao().get("peer", "mark-1"))
    }

    @Test
    fun `a different book taking over a path takes the agreements with the marks`() = runTest {
        db.bookDao().upsert(book("gone"))
        db.annotationDao().upsert(mark())
        db.annotationSyncDao().upsert(syncRow())
        db.workIdentityDao().upsert(
            WorkAlias(
                bookUrl = "gone",
                peerId = "peer",
                workId = "w-1",
                confidence = "high",
                confirmed = true,
                seeded = true,
                sourceSent = true,
                editionSha = null,
                resolvedAt = 0,
            ),
        )

        db.bookOrbitBindingDao().write(
            com.chmouel.liseur.data.db.BookOrbitBinding(
                "bookorbit|x|1", "gone", 12, 34, "epub", 10, null, 1,
                com.chmouel.liseur.data.db.BookOrbitBindingState.DOWNLOADED.name, 1,
                localSha256 = "a".repeat(64),
            ),
        )

        removal.contentReplaced("gone")

        // The binding named the old bytes on the server; kept, a
        // reconnect would link the new book to the old server book.
        assertNull(db.bookOrbitBindingDao().get("bookorbit|x|1", "gone"))
        // Here the marks really are gone — they anchored into a file
        // that is not there any more. The agreements have to go in the
        // same transaction: a sync row with no annotation behind it
        // reads as a deletion the reader made, and the next pass would
        // tell the server to delete a highlight that is alive and well
        // on every other device.
        assertNull(db.annotationDao().byId("mark-1"))
        assertNull(db.annotationSyncDao().get("peer", "mark-1"))
        // And the name a server knew this path by. Left standing, the
        // next pass would take the new book for the old one: its
        // highlights would be pushed onto the old work, and the old
        // work's would arrive here and anchor into text that never
        // contained them.
        assertNull(db.workIdentityDao().alias("gone", "peer"))
        assertNull(db.workIdentityDao().fingerprint("gone"))
    }

    @Test
    fun `replaced content forgets the old work's server identity and per-book settings`() = runTest {
        for (url in listOf("swapped", "other")) {
            db.bookDao().upsert(
                book(url).copy(
                    remoteUuid = "uuid-$url",
                    remoteBookId = url.length,
                    downloadHref = "/get/$url",
                    sizeBytes = 1_000,
                    catalogSeriesName = "Server Shelf",
                    catalogSeriesIndex = 2.0,
                    seriesName = "Server Shelf",
                    seriesIndex = 2.0,
                    fileSeriesName = "File Shelf",
                    fileSeriesIndex = 5.0,
                ),
            )
            db.uploadRefusalDao().upsert(
                com.chmouel.liseur.data.db.UploadRefusal(url, "acct", 1, "server_refused", null, "sha"),
            )
            db.bookAiPreferencesDao().setTranslation(url, "fr")
            db.glossaryDao().upsert(com.chmouel.liseur.data.db.GlossaryEntry(bookUrl = url, term = "Ged", updatedAt = 1))
        }

        removal.contentReplaced("swapped")

        val swapped = db.bookDao().getByUrl("swapped")!!
        assertNull(swapped.remoteUuid)
        assertNull(swapped.remoteBookId)
        assertNull(swapped.downloadHref)
        assertNull(swapped.sizeBytes)
        assertNull(swapped.catalogSeriesName)
        // Filed by what the file says, not under the old work's series.
        assertEquals("File Shelf", swapped.seriesName)
        assertEquals(5.0, swapped.seriesIndex)
        assertNull(db.uploadRefusalDao().get("swapped", "acct"))
        assertNull(db.bookAiPreferencesDao().get("swapped"))
        assertTrue(db.glossaryDao().all("swapped").isEmpty())

        val other = db.bookDao().getByUrl("other")!!
        assertEquals("uuid-other", other.remoteUuid)
        assertEquals(1_000L, other.sizeBytes)
        assertEquals("Server Shelf", other.seriesName)
        assertNotNull(db.uploadRefusalDao().get("other", "acct"))
        assertNotNull(db.bookAiPreferencesDao().get("other"))
        assertEquals(1, db.glossaryDao().all("other").size)
    }

    @Test
    fun `a duplicate entry with nothing on it goes`() = runTest {
        // Issue #147: the same file shelved twice, once by the folder
        // scan and once by the file picker, and the second entry never
        // opened.
        db.bookDao().upsert(book("tree"))
        db.bookDao().upsert(book("picked"))

        assertEquals(listOf("picked"), removal.dropUntouchedDuplicates(listOf("picked")))

        assertNull(db.bookDao().getByUrl("picked"))
        assertNotNull(db.bookDao().getByUrl("tree"))
    }

    @Test
    fun `ratings reviews and removals protect unopened duplicates`() = runTest {
        val dao = db.bookEvaluationDao()
        val urls = listOf("rated", "reviewed", "cleared")
        urls.forEach { db.bookDao().upsert(book(it)) }
        dao.edit("rated", "rating", "9", "Title", "Author", 1)
        dao.edit("reviewed", "review", "Keep this review", "Title", "Author", 2)
        dao.edit("cleared", "review", null, "Title", "Author", 3)

        assertTrue(removal.dropUntouchedDuplicates(urls).isEmpty())
        urls.forEach { assertNotNull(db.bookDao().getByUrl(it)) }
        assertEquals("Keep this review", dao.get("reviewed", "review")!!.value)
        assertTrue(dao.retained().isEmpty())
    }

    @Test
    fun `a duplicate a reading tracker keeps is left alone`() = runTest {
        db.bookDao().upsert(book("tracked"))
        trackerKept += "tracked"

        assertTrue(removal.dropUntouchedDuplicates(listOf("tracked")).isEmpty())
        assertNotNull(db.bookDao().getByUrl("tracked"))
    }

    @Test
    fun `a reviewed catalog duplicate prevents upload adoption from removing it`() = runTest {
        db.bookDao().upsert(book("reviewed", remoteUuid = "bo_x_5"))
        db.bookEvaluationDao().edit("reviewed", "review", "Keep this review", "Title", "Author", 1)

        assertEquals(false, removal.dropUntouchedCatalogDuplicates(listOf("reviewed"), "bo_x_5"))
        assertNotNull(db.bookDao().getByUrl("reviewed"))
        assertEquals("Keep this review", db.bookEvaluationDao().get("reviewed", "review")!!.value)
    }

    @Test
    fun `a duplicate that was read is left alone`() = runTest {
        // Reading through Add Book recorded the position against the
        // duplicate, so dropping it would throw away where someone had
        // got to. Better a duplicate than that; the reader can remove
        // it themselves.
        db.bookDao().upsert(book("picked"))
        db.readingProgressDao().upsert(
            ReadingProgress(
                bookUrl = "picked",
                locatorJson = "{}",
                totalProgression = 0.42,
                updatedAt = 1L,
            ),
        )

        assertEquals(emptyList<String>(), removal.dropUntouchedDuplicates(listOf("picked")))
        assertNotNull(db.bookDao().getByUrl("picked"))
    }

    @Test
    fun `a duplicate that was marked, synced or timed is left alone`() = runTest {
        db.bookDao().upsert(book("marked"))
        db.bookDao().upsert(book("synced"))
        db.bookDao().upsert(book("timed"))
        db.annotationDao().upsert(mark().copy(id = "mark-2", bookId = "marked"))
        db.annotationSyncDao().upsert(syncRow().copy(id = "mark-3", bookId = "synced"))
        db.readingSessionDao().insert(session("timed"))

        assertEquals(
            emptyList<String>(),
            removal.dropUntouchedDuplicates(listOf("marked", "synced", "timed")),
        )
        assertNotNull(db.bookDao().getByUrl("marked"))
        assertNotNull(db.bookDao().getByUrl("synced"))
        assertNotNull(db.bookDao().getByUrl("timed"))
    }

    @Test
    fun `a duplicate carrying something only it knows is left alone`() = runTest {
        // None of this is on the entry that would be kept, so none of it
        // can be dropped quietly: the uuid is the only reason an
        // uploaded book is not sent again, and the rest are decisions
        // the reader made.
        db.bookDao().upsert(book("uploaded", remoteUuid = "uuid-1"))
        db.bookDao().upsert(book("opened").copy(lastOpenedAt = 1_700_000_000))
        db.bookDao().upsert(book("finished").copy(finishedAt = 1_700_000_000))
        db.bookDao().upsert(book("archived").copy(archivedAt = 1_700_000_000))
        db.bookDao().upsert(book("refiled").copy(seriesName = "By hand"))

        val urls = listOf("uploaded", "opened", "finished", "archived", "refiled")
        assertEquals(emptyList<String>(), removal.dropUntouchedDuplicates(urls))
        urls.forEach { assertNotNull(db.bookDao().getByUrl(it)) }
    }

    @Test
    fun `an empty catalog entry for an uploaded book gives way to the local copy`() = runTest {
        db.bookDao().upsert(book("catalog-1", remoteUuid = "bo_x_5").copy(remoteBookId = 5))
        db.bookDao().upsert(book("catalog-2", remoteUuid = "bo_x_5"))
        val forgotten = mutableListOf<String>()

        assertTrue(
            removal.dropUntouchedCatalogDuplicates(listOf("catalog-1", "catalog-2"), "bo_x_5") {
                forgotten += it
            },
        )

        assertEquals(listOf("catalog-1", "catalog-2"), forgotten)
        assertNull(db.bookDao().getByUrl("catalog-1"))
        assertNull(db.bookDao().getByUrl("catalog-2"))
    }

    @Test
    fun `one catalog entry holding anything keeps every entry and the link`() = runTest {
        val kept = listOf(
            book("other-book", remoteUuid = "bo_x_6"),
            book("downloaded", remoteUuid = "bo_x_5").copy(downloadState = DownloadState.DOWNLOADED),
            book("with-file", remoteUuid = "bo_x_5").copy(localUri = "file:///books/x.epub"),
            book("opened", remoteUuid = "bo_x_5").copy(lastOpenedAt = 1),
            book("hidden", remoteUuid = "bo_x_5").copy(hiddenAt = 1),
            book("read", remoteUuid = "bo_x_5"),
        )
        kept.forEach { db.bookDao().upsert(it) }
        db.readingProgressDao().upsert(
            ReadingProgress(bookUrl = "read", locatorJson = "{}", totalProgression = 0.4, updatedAt = 1L),
        )

        for (row in kept) {
            db.bookDao().upsert(book("empty", remoteUuid = "bo_x_5"))
            var forgot = false
            assertEquals(
                row.url,
                false,
                removal.dropUntouchedCatalogDuplicates(listOf("empty", row.url), "bo_x_5") { forgot = true },
            )
            assertEquals(row.url, false, forgot)
            assertNotNull(row.url, db.bookDao().getByUrl(row.url))
            assertNotNull(row.url, db.bookDao().getByUrl("empty"))
        }
    }

    @Test
    fun `taking a book off the shelf keeps every part of it`() = runTest {
        // The reader is told the book can be put back, so putting it
        // back has to give them all of it, not a stranger with the same
        // title: their place in it, their marks, their time, and every
        // decision they made about where it was filed.
        db.bookDao().upsert(
            book("hidden").copy(
                addedAt = 5,
                lastOpenedAt = 1_700_000_000,
                finishedAt = 1_700_000_001,
                seriesName = "By hand",
                seriesIndex = 3.0,
            ),
        )
        db.readingProgressDao().upsert(
            ReadingProgress(
                bookUrl = "hidden",
                locatorJson = """{"href":"one"}""",
                totalProgression = 0.5,
                updatedAt = 1,
            ),
        )
        db.annotationDao().upsert(mark().copy(id = "mark-4", bookId = "hidden"))
        db.readingSessionDao().insert(session("hidden"))
        val was = db.bookDao().getByUrl("hidden")!!

        db.bookDao().setHiddenAt("hidden", 42)

        val whileHidden = db.bookDao().getByUrl("hidden")!!
        assertEquals(true, whileHidden.hidden)
        assertNotNull(db.readingProgressDao().get("hidden"))
        assertEquals(1, db.annotationDao().count("hidden"))
        assertEquals(1, db.readingSessionDao().countForBook("hidden"))

        db.bookDao().setHiddenAt("hidden", null)

        assertEquals(was, db.bookDao().getByUrl("hidden"))
    }

    @Test
    fun `a book taken off the shelf is out of every view of it`() = runTest {
        // Not archiving, which has a shelf of its own: this one is
        // nowhere, including on the shelf the archived box shows.
        val hidden = book("hidden").copy(hiddenAt = 42)
        assertEquals(false, LibraryFilters().accepts(hidden))
        assertEquals(
            false,
            LibraryFilters(setOf(LibraryFilterOption.ARCHIVED)).accepts(hidden),
        )
        assertEquals(true, LibraryFilters().accepts(hidden.copy(hiddenAt = null)))
    }

    @Test
    fun `a removed book's saved translations go, and a rolled back removal keeps them`() = runTest {
        val cacheDb = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            TranslationCacheDatabase::class.java,
        ).allowMainThreadQueries().build()
        try {
            val saved = SavedTranslations(cacheDb, present = { db.bookDao().presentUrls(it) })
            val removal = BookRemoval(
                bookDao = db.bookDao(),
                sessionDao = db.readingSessionDao(),
                peerStateDao = db.syncPeerStateDao(),
                identityDao = db.workIdentityDao(),
                progressDao = db.readingProgressDao(),
                annotationDao = db.annotationDao(),
                annotationSyncDao = db.annotationSyncDao(),
                inTransaction = { work -> db.withTransaction { work() } },
            )
            db.bookDao().upsert(book("gone"))
            db.bookDao().upsert(book("kept"))
            for (url in listOf("gone", "kept")) {
                val cache = saved.forBook(url)
                cache.put("one", "un", cache.get("one").stamp)
            }

            runCatching { db.withTransaction { removal.deleteByUrls(listOf("kept")); error("the account change failed") } }
            saved.sweep()
            assertNotNull(db.bookDao().getByUrl("kept"))
            assertEquals("un", saved.forBook("kept").get("one").translation)

            removal.deleteByUrls(listOf("gone"))
            saved.sweep()
            assertNull(saved.forBook("gone").get("one").translation)
            assertEquals("un", saved.forBook("kept").get("one").translation)
        } finally {
            cacheDb.close()
        }
    }

    @Test
    fun `a url with no book behind it is not an error`() = runTest {
        assertEquals(emptyList<String>(), removal.dropUntouchedDuplicates(listOf("nothing")))
        assertEquals(emptyList<String>(), removal.dropUntouchedDuplicates(emptyList()))
    }

    private fun mark() = BookAnnotation(
        id = "mark-1",
        bookId = "gone",
        kind = AnnotationKind.HIGHLIGHT.name,
        chapter = "One",
        text = "a sentence",
        note = null,
        tint = "YELLOW",
        locatorJson = """{"href":"one"}""",
        position = 1,
        totalProgression = 0.25,
        createdAt = 1_700_000_000,
        updatedAt = 1_700_000_000_000_000,
    )

    private fun syncRow() = AnnotationSync(
        id = "mark-1",
        peerId = "peer",
        bookId = "gone",
        workId = "w-1",
        rev = 4,
        seq = 12,
        ackedFingerprint = "settled",
    )

    @Test
    fun `removing a download forgets its fingerprint and keeps the book`() = runTest {
        db.bookDao().upsert(book("calibre:one", remoteUuid = "one").copy(downloadState = DownloadState.DOWNLOADED, localUri = "file:///books/one.epub"))
        db.bookDao().upsert(book("kept"))
        db.workIdentityDao().upsert(fingerprintRow("calibre:one"))
        db.workIdentityDao().upsert(fingerprintRow("kept"))

        removal.downloadRemoved("calibre:one")

        val row = db.bookDao().getByUrl("calibre:one")!!
        assertEquals(DownloadState.REMOTE, row.downloadState)
        assertNull(row.localUri)
        assertNull(db.workIdentityDao().fingerprint("calibre:one"))
        assertNotNull(db.workIdentityDao().fingerprint("kept"))
    }

    @Test
    fun `a new download records its file time and drops the old hash`() = runTest {
        db.bookDao().upsert(book("calibre:one", remoteUuid = "one"))
        db.workIdentityDao().upsert(fingerprintRow("calibre:one"))

        removal.downloadArrived("calibre:one", "file:///books/one.epub", downloadedAt = 5, fileModifiedAt = 42)

        val row = db.bookDao().getByUrl("calibre:one")!!
        assertEquals(DownloadState.DOWNLOADED, row.downloadState)
        assertEquals(42L, row.fileModifiedAt)
        assertNull(db.workIdentityDao().fingerprint("calibre:one"))

        // A file system that reports no time is not a time.
        removal.downloadArrived("calibre:one", "file:///books/one.epub", downloadedAt = 6, fileModifiedAt = 0)
        assertNull(db.bookDao().getByUrl("calibre:one")!!.fileModifiedAt)
    }

    private fun fingerprintRow(bookUrl: String) = com.chmouel.liseur.data.db.BookFingerprintRow(
        bookUrl = bookUrl,
        sha256 = "sha-$bookUrl",
        partialMd5 = "md5",
        fileSize = 10,
        fileModifiedAt = null,
        computedAt = 1,
    )

    private fun book(url: String, remoteUuid: String? = null) = Book(
        url = url,
        title = url,
        author = null,
        coverPath = null,
        source = null,
        addedAt = 0,
        lastOpenedAt = null,
        remoteUuid = remoteUuid,
        downloadState = if (remoteUuid == null) DownloadState.DOWNLOADED else DownloadState.REMOTE,
    )

    private fun session(bookUrl: String) = ReadingSession(
        bookUrl = bookUrl,
        startedAt = 0,
        endedAt = 60_000,
        lastCheckpointAt = 60_000,
        durationMs = 60_000,
    )

    @Test
    fun `pruning a missing book keeps anything anyone did with it`() = runTest {
        val urls = listOf("blank", "read", "session", "uploaded", "copy", "edited", "marked")
        db.bookDao().upsert(book("blank"))
        db.bookDao().upsert(book("read").copy(lastOpenedAt = 5))
        db.bookDao().upsert(book("session"))
        db.readingSessionDao().insert(session("session"))
        db.bookDao().upsert(book("uploaded", remoteUuid = "remote").copy(downloadState = DownloadState.DOWNLOADED))
        db.bookDao().upsert(book("copy").copy(localUri = "file:///books/copy.epub"))
        db.bookDao().upsert(book("edited").copy(titleOverridden = true))
        db.bookDao().upsert(book("marked"))
        db.annotationDao().upsert(mark().copy(bookId = "marked"))

        val kept = removal.pruneMissing(urls.map { db.bookDao().getByUrl(it)!! })

        assertEquals(urls - "blank", kept)
        assertNull(db.bookDao().getByUrl("blank"))
        assertEquals((urls - "blank").toSet(), db.bookDao().allOnce().map { it.url }.toSet())
    }

    @Test
    fun `pruning leaves a row recreated since the walk began`() = runTest {
        db.bookDao().upsert(book("path"))
        val seen = db.bookDao().getByUrl("path")!!
        db.bookDao().deleteByUrls(listOf("path"))
        db.bookDao().upsert(book("path"))

        assertEquals(emptyList<String>(), removal.pruneMissing(listOf(seen)))
        assertNotNull(db.bookDao().getByUrl("path"))
    }

    @Test
    fun `removing the folder a moved book reads through takes the book`() = runTest {
        val folder = "content://$DOCS_AUTHORITY/tree/card"
        db.libraryFolderDao().upsert(LibraryFolder(folder, 1))
        db.bookDao().upsert(
            book("content://$DOCS_AUTHORITY/tree/old/document/book").copy(
                source = folder,
                localUri = "content://$DOCS_AUTHORITY/tree/card/document/card%2Fbook.epub",
            ),
        )

        removal.deleteFolder(db.libraryFolderDao(), folder)

        assertTrue(db.bookDao().allOnce().isEmpty())
    }

    @Test
    fun `a moved book re-homed onto another folder reads through that folder`() = runTest {
        val removed = "content://$DOCS_AUTHORITY/tree/card"
        val survivor = "content://$DOCS_AUTHORITY/tree/card%2Fsub"
        val url = "content://$DOCS_AUTHORITY/tree/old/document/book"
        val respelled = "content://$DOCS_AUTHORITY/tree/card%2Fsub/document/card%2Fsub%2Fbook.epub"
        db.libraryFolderDao().upsert(LibraryFolder(removed, 1))
        db.libraryFolderDao().upsert(LibraryFolder(survivor, 2))
        db.bookDao().upsert(
            book(url).copy(
                source = removed,
                localUri = "content://$DOCS_AUTHORITY/tree/card/document/card%2Fsub%2Fbook.epub",
            ),
        )

        removal.deleteFolder(db.libraryFolderDao(), removed, mapOf(url to survivor), mapOf(url to respelled))

        val kept = db.bookDao().getByUrl(url)
        assertEquals(survivor, kept?.source)
        assertEquals(respelled, kept?.localUri)
    }

    /**
     * A documents provider that answers the one question a scan asks.
     *
     * [findEpubs] walks a tree with a single `children` query per
     * directory, so a folder can be staged as a map from parent document
     * id to the rows the provider would return for it. That is enough to
     * drive a real scan, which is what the shelving branches — and their
     * agreement about what a re-found file means — actually hang off.
     */
    class FakeDocs : ContentProvider() {
        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? {
            val segments = uri.pathSegments
            if (segments.lastOrNull() != "children") return null
            val parent = segments.getOrNull(segments.size - 2) ?: return null
            val rows = children[parent] ?: return null
            duringWalk?.invoke()
            val columns = returnedColumns ?: projection ?: COLUMNS
            return MatrixCursor(columns).apply {
                rows.forEach { row -> addRow(columns.map { row.getOrNull(COLUMNS.indexOf(it)) }) }
                if (parent in loading) {
                    extras = Bundle().apply { putBoolean(DocumentsContract.EXTRA_LOADING, true) }
                }
            }
        }

        override fun getType(uri: Uri): String? = null

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? =
            files[DocumentsContract.getDocumentId(uri)]
                ?.let { ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
            // What the default DocumentsProvider does: containment is not
            // implemented, and saying so is indistinguishable from saying
            // the book is not there.
            if (method == "android:isChildDocument" && answersIsChild) {
                // DocumentsContract.EXTRA_RESULT, which is hidden.
                return Bundle().apply { putBoolean("result", false) }
            }
            return null
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

        companion object {
            /** Rows by parent document id, in [COLUMNS] order. */
            var children: Map<String, List<List<Any?>>> = emptyMap()

            /** Parents whose listing says the provider is still fetching. */
            var loading: Set<String> = emptySet()

            /** Whether the provider replies "not a child" to every question. */
            var answersIsChild: Boolean = false

            /** File contents by document id, for scans that open what they find. */
            var files: Map<String, java.io.File> = emptyMap()

            /** Run as a listing is answered, to change the library mid-walk. */
            var duringWalk: (() -> Unit)? = null

            /** When non-null, returned instead of the caller's requested projection. */
            var returnedColumns: Array<String>? = null

            private val COLUMNS = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            )
        }
    }

}

private const val DOCS_AUTHORITY = "com.chmouel.liseur.test.documents"
