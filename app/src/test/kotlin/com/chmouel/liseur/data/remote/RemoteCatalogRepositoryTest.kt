package com.chmouel.liseur.data.remote

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.chmouel.liseur.data.calibre.CredentialCipher
import com.chmouel.liseur.data.db.AnnotationSync
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookEvaluation
import com.chmouel.liseur.data.db.BookFingerprintRow
import com.chmouel.liseur.data.db.BookOrbitBinding
import com.chmouel.liseur.data.db.BookOrbitBindingState
import com.chmouel.liseur.data.db.BookDao
import com.chmouel.liseur.data.db.BookMetadata
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.db.MetadataOverrideFields
import com.chmouel.liseur.data.db.MetadataOverrideRevision
import com.chmouel.liseur.data.db.MetadataOverrideSync
import com.chmouel.liseur.data.db.SyncPeerState
import com.chmouel.liseur.data.db.WorkAlias
import com.chmouel.liseur.data.db.WorkAmbiguity
import com.chmouel.liseur.data.liseursync.WorkResolver
import com.chmouel.liseur.data.liseursync.workSourceOf
import com.chmouel.liseur.data.calibre.BookDownloadRepository
import com.chmouel.liseur.domain.MetadataSnapshot
import com.chmouel.liseur.domain.MetadataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.db.ReadingProgress
import com.chmouel.liseur.data.db.ReadingSession
import com.chmouel.liseur.data.db.RemoteServerDao
import com.chmouel.liseur.data.library.BookRemoval
import java.io.IOException
import java.net.SocketTimeoutException
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import kotlinx.coroutines.flow.first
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
 * What a refresh leaves behind for the library to show.
 *
 * The rule every test here is really about is the last one: whatever
 * happens, the status must settle. A refresh that ends still marked as
 * refreshing is a spinner that never stops, and that is what a malformed
 * feed used to produce -- the exception it threw was not one anything
 * caught.
 */
@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class RemoteCatalogRepositoryTest {

    private lateinit var db: LiseurDatabase

    @Before
    fun open() {
        CredentialCipher.keyForTesting =
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<android.app.Application>(),
            LiseurDatabase::class.java,
        ).build()
    }

    @After
    fun close() {
        db.close()
        CredentialCipher.keyForTesting = null
    }

    /**
     * A Custom connection may be nothing but a KOReader sync address,
     * and then there is no catalog to walk. That is not a broken
     * account, and reporting it as one would leave the reader with a
     * permanent error about a field they deliberately left blank.
     */
    @Test
    fun `a connection with no catalog has nothing to refresh, and says so quietly`() = runTest {
        connect(ServerKind.CUSTOM, catalogUrl = null)
        val catalog = CountingCatalog()
        val repository = repository(catalog)

        val refresh = repository.refresh()

        assertEquals(CatalogRefresh.None, refresh)
        assertEquals(0, catalog.walks)
        assertEquals(CatalogStatus.Idle, repository.status.value)
    }

    @Test
    fun `a connection with no catalog is not searched`() = runTest {
        connect(ServerKind.CUSTOM, catalogUrl = null)
        val catalog = CountingCatalog()

        assertTrue(repository(catalog).search("dune").isEmpty())
        assertEquals(0, catalog.searches)
    }

    /** Counts what it was asked, and answers nothing. */
    private class CountingCatalog : CatalogSource {
        var walks = 0
        var searches = 0

        override suspend fun allBooks(
            baseUrl: String,
            credentials: RemoteCredentials,
            onPage: suspend (List<RemoteBook>) -> Unit,
        ): CatalogWalk {
            walks++
            return CatalogWalk(complete = true)
        }

        override suspend fun search(
            baseUrl: String,
            credentials: RemoteCredentials,
            query: String,
        ): List<RemoteBook> {
            searches++
            return emptyList()
        }
    }

    private suspend fun connect(
        kind: ServerKind = ServerKind.KOMGA,
        catalogUrl: String? = "https://books.example",
        addedAt: Long = 0L,
    ) {
        db.remoteServerDao().upsert(
            RemoteServer(
                kind = kind,
                baseUrl = "https://books.example",
                catalogUrl = catalogUrl,
                username = "reader",
                passwordCipher = null,
                apiKeyCipher = if (kind == ServerKind.KOMGA) RemoteServer.seal("a-key") else null,
                accountId = "u1",
                userId = null,
                koboTokenCipher = null,
                canDownload = true,
                canManageLibrary = kind == ServerKind.LISEUR_SYNC,
                addedAt = addedAt,
                catalogSyncedAt = null,
                positionSyncedAt = null,
                syncToken = null,
                liseurTokenCipher = if (kind == ServerKind.LISEUR_SYNC) {
                    RemoteServer.seal("token")
                } else {
                    null
                },
            ),
        )
    }

    /** A catalog that does whatever the test needs it to do. */
    private class FakeCatalog(
        private val complete: Boolean = true,
        private val walk: suspend (suspend (List<RemoteBook>) -> Unit) -> Unit,
    ) : CatalogSource {
        override suspend fun allBooks(
            baseUrl: String,
            credentials: RemoteCredentials,
            onPage: suspend (List<RemoteBook>) -> Unit,
        ): CatalogWalk {
            walk(onPage)
            return CatalogWalk(complete = complete)
        }

        override suspend fun search(
            baseUrl: String,
            credentials: RemoteCredentials,
            query: String,
        ): List<RemoteBook> = emptyList()
    }

    private fun repository(
        catalog: CatalogSource,
        localNetwork: LocalNetworkAccess = LocalNetworkAccess.Unrestricted,
    ) = RemoteCatalogRepository(
        router = RemoteRouter(
            serverDao = db.remoteServerDao(),
            catalogs = mapOf(
                ServerKind.KOMGA to catalog,
                ServerKind.LISEUR_SYNC to catalog,
                ServerKind.CUSTOM to catalog,
            ),
            files = emptyMap(),
            positions = emptyMap(),
        ),
        serverDao = db.remoteServerDao(),
        bookDao = db.bookDao(),
        bookRemoval = BookRemoval(
            db.bookDao(),
            db.readingSessionDao(),
            db.syncPeerStateDao(),
            db.workIdentityDao(),
            db.readingProgressDao(),
            db.annotationDao(),
            db.annotationSyncDao(),
            bookOrbitBindings = db.bookOrbitBindingDao(),
        ),
        localNetwork = localNetwork,
        metadataDao = db.bookMetadataDao(),
    )

    /** A book DAO that keeps count of what a refresh asked it to do. */
    private class CountingBookDao(private val delegate: BookDao) : BookDao by delegate {
        var listedEverything = 0
        var singleReads = 0
        var batches = 0
        var rowsWritten = 0

        override suspend fun allOnce(): List<Book> {
            listedEverything++
            return delegate.allOnce()
        }

        override suspend fun getByUrl(url: String): Book? {
            singleReads++
            return delegate.getByUrl(url)
        }

        override suspend fun upsertAll(books: List<Book>) {
            batches++
            rowsWritten += books.size
            delegate.upsertAll(books)
        }
    }

    private fun repository(catalog: CatalogSource, bookDao: BookDao) = RemoteCatalogRepository(
        router = RemoteRouter(
            serverDao = db.remoteServerDao(),
            catalogs = mapOf(ServerKind.KOMGA to catalog, ServerKind.LISEUR_SYNC to catalog),
            files = emptyMap(),
            positions = emptyMap(),
        ),
        serverDao = db.remoteServerDao(),
        bookDao = bookDao,
        bookRemoval = BookRemoval(
            bookDao,
            db.readingSessionDao(),
            db.syncPeerStateDao(),
            db.workIdentityDao(),
            db.readingProgressDao(),
            db.annotationDao(),
            db.annotationSyncDao(),
        ),
    )

    @Test
    fun `an audio-only catalog change updates an existing book and unlink clears the flag`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val row = book("audio").copy(hasAudiobook = true, sha256 = "edition")
        var change = CatalogChanges("first", true, emptyList(), emptyList())
        val catalog = object : CatalogSource by FakeCatalog(walk = { page -> page(listOf(row)) }) {
            override suspend fun changes(baseUrl: String, credentials: RemoteCredentials, cursor: String?) = change
        }
        val repo = repository(catalog)
        val dao = db.bookDao()
        suspend fun stored() = dao.byRemoteUuids(listOf(row.remoteId)).single()
        assertTrue(repo.refresh().completed)
        val original = stored()
        assertTrue(original.hasAudiobook)
        change = CatalogChanges("second", false, listOf(row.copy(hasAudiobook = false)), emptyList())
        assertTrue(repo.refresh().completed)
        assertFalse(stored().hasAudiobook)
        change = CatalogChanges("third", false, listOf(row), emptyList())
        assertTrue(repo.refresh().completed)
        assertTrue(stored().hasAudiobook)
        dao.unlinkFromRemote(listOf(original.url))
        assertFalse(dao.getByUrl(original.url)!!.hasAudiobook)
    }

    @Test
    fun `incremental refresh checks an unchanged shelf and applies one edit among ten thousand books`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        insertUnlinkedLocalBook()
        val rows = (1..10_000).map { book(it.toString()).copy(sha256 = "remote-$it") }
        var change = CatalogChanges("first", true, emptyList(), emptyList())
        val catalog = object : CatalogSource by FakeCatalog(walk = { page -> rows.chunked(200).forEach { page(it) } }) {
            override suspend fun changes(baseUrl: String, credentials: RemoteCredentials, cursor: String?) = change
        }
        val dao = CountingBookDao(db.bookDao())
        val repo = repository(catalog, dao)
        assertTrue(repo.refresh().completed)
        val fullStart = System.nanoTime()
        assertTrue(repo.refresh().completed)
        val fullMs = (System.nanoTime() - fullStart) / 1_000_000
        change = CatalogChanges("first", false, emptyList(), emptyList())
        val cleanStart = System.nanoTime()
        assertTrue(repo.refresh().completed)
        val cleanMs = (System.nanoTime() - cleanStart) / 1_000_000
        change = change.copy(cursor = "second", books = listOf(rows.last().copy(title = "Edited")))
        val editStart = System.nanoTime()
        assertTrue(repo.refresh().completed)
        val editMs = (System.nanoTime() - editStart) / 1_000_000
        println("10,000-book catalog refresh: full ${fullMs}ms, unchanged ${cleanMs}ms, one edit ${editMs}ms")
        assertEquals(2, dao.listedEverything)
        assertEquals("Edited", dao.byRemoteUuids(listOf("10000")).single().title)
        change = change.copy(cursor = "third", books = emptyList(), removed = listOf("10000"))
        assertTrue(repo.refresh().completed)
        assertTrue(dao.byRemoteUuids(listOf("10000")).isEmpty())
        assertEquals(9999, db.bookDao().allRemote().size)
        assertEquals("third", db.remoteServerDao().get()!!.catalogCursor)
    }

    @Test
    fun `a sideload overlap keeps unrelated additions incremental but rechecks removals`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val localUrl = "file:///books/copy.epub"
        val sharedSha = "a".repeat(64)
        insertUnlinkedLocalBook(url = localUrl, sha256 = sharedSha)
        val first = book("first").copy(sha256 = sharedSha)
        val second = book("second").copy(sha256 = sharedSha)
        val unrelated = book("unrelated").copy(sha256 = "b".repeat(64))
        var rows = listOf(first, second)
        var change = CatalogChanges("first", true, emptyList(), emptyList())
        var walks = 0
        val catalog = object : CatalogSource by FakeCatalog(walk = { page ->
            walks++
            page(rows)
        }) {
            override suspend fun changes(baseUrl: String, credentials: RemoteCredentials, cursor: String?) = change
        }
        val repo = shaRepository(catalog)
        assertTrue(repo.refresh().completed)
        assertTrue(db.remoteServerDao().get()!!.catalogLocalDigest!!.startsWith("overlap:"))

        rows = listOf(first, second, unrelated)
        change = CatalogChanges("added", false, listOf(unrelated), emptyList())
        assertTrue(repo.refresh().completed)
        assertEquals(1, walks)
        assertNotNull(db.bookDao().getByUrl(ServerKind.LISEUR_SYNC.remoteUrl("unrelated")))
        assertNull(db.bookDao().getByUrl(localUrl)!!.remoteUuid)

        rows = listOf(first, unrelated)
        change = CatalogChanges("removed", false, emptyList(), listOf("second"))
        assertTrue(repo.refresh().completed)
        assertEquals(2, walks)
    }

    private fun failing(e: Throwable) = FakeCatalog { throw e }

    private fun book(id: String) = RemoteBook(
        remoteId = id,
        title = id,
        author = null,
        coverHref = null,
        downloadHref = "/api/v1/books/$id/file",
        updatedAt = null,
        pageCount = null,
    )

    private fun described(id: String, description: String?) = book(id).copy(
        metadata = MetadataSnapshot(description = description, subjects = listOf("Whales")),
    )

    private suspend fun catalogRow(url: String) =
        db.bookMetadataDao().forBook(url).singleOrNull { it.source == MetadataSource.CATALOG.key }

    @Test
    fun `a description changed on the server reaches the book when nothing else did`() = runTest {
        connect()
        repository(FakeCatalog { onPage -> onPage(listOf(described("b1", "<p>Old <b>blurb</b></p>"))) }).refresh()
        val url = db.bookDao().allOnce().single().url
        assertEquals("Old blurb", catalogRow(url)?.description)

        // The book row is identical; only the details moved.
        repository(FakeCatalog { onPage -> onPage(listOf(described("b1", "New blurb"))) }).refresh()
        assertEquals("New blurb", catalogRow(url)?.description)

        repository(FakeCatalog { onPage -> onPage(listOf(book("b1"))) }).refresh()
        assertNull(catalogRow(url))
    }

    @Test
    fun `a page count reported beside the details is kept with them`() = runTest {
        connect()
        repository(FakeCatalog { onPage -> onPage(listOf(book("b1").copy(pageCount = 320))) }).refresh()
        assertEquals(320, catalogRow(db.bookDao().allOnce().single().url)?.pageCount)
    }

    @Test
    fun `a catalog page read before the book was unlinked does not put its details back`() = runTest {
        connect()
        repository(FakeCatalog { onPage -> onPage(listOf(described("b1", "Blurb"))) }).refresh()
        val url = db.bookDao().allOnce().single().url
        db.bookDao().unlinkFromRemote(listOf(url))

        db.bookMetadataDao().storeCatalog(mapOf(url to CatalogRead(described("b1", "Stale"), 0)))

        assertNull(catalogRow(url))
    }

    @Test
    fun `a catalog page read before the book was unlinked and linked back does not overwrite the new details`() =
        runTest {
            connect()
            repository(FakeCatalog { onPage -> onPage(listOf(described("b1", "Blurb"))) }).refresh()
            val url = db.bookDao().allOnce().single().url

            // Cut loose and linked back to the same server copy, whose
            // newer details land, all while the old page was on its way.
            repository(
                FakeCatalog { onPage ->
                    db.bookDao().unlinkFromRemote(listOf(url))
                    repository(FakeCatalog { onPage -> onPage(listOf(described("b1", "Fresh"))) }).refresh()
                    onPage(listOf(described("b1", "Stale").copy(title = "Renamed long ago")))
                },
            ).refresh()

            assertEquals("Fresh", catalogRow(url)?.description)
            assertEquals("b1", db.bookDao().getByUrl(url)?.title)
        }

    @Test
    fun `a book replaced while its page was in flight is not linked back to the server copy`() = runTest {
        connect()
        repository(FakeCatalog { onPage -> onPage(listOf(described("b1", "Blurb"))) }).refresh()
        val url = db.bookDao().allOnce().single().url

        // The walk read the library first; the file is replaced while
        // the network waits, then the page arrives with a changed title.
        repository(
            FakeCatalog { onPage ->
                db.bookDao().unlinkFromRemote(listOf(url))
                db.bookMetadataDao().deleteSource(listOf(url), MetadataSource.CATALOG.key)
                onPage(listOf(described("b1", "Stale").copy(title = "Renamed on the server")))
            },
        ).refresh()

        val book = db.bookDao().getByUrl(url)
        assertNull(book?.remoteUuid)
        assertNull(catalogRow(url))
    }

    @Test
    fun `a book linked to another copy while its page was in flight keeps that link and no old details`() = runTest {
        connect()
        repository(FakeCatalog { onPage -> onPage(listOf(described("b1", "Blurb"))) }).refresh()
        val url = db.bookDao().allOnce().single().url

        // Replaced, then uploaded and linked to a new server copy, all
        // while the page for the old copy was on its way.
        repository(
            FakeCatalog { onPage ->
                db.bookDao().unlinkFromRemote(listOf(url))
                db.bookMetadataDao().deleteSource(listOf(url), MetadataSource.CATALOG.key)
                db.bookDao().upsert(db.bookDao().getByUrl(url)!!.copy(remoteUuid = "uploaded"))
                onPage(listOf(described("b1", "Stale").copy(title = "Renamed on the server")))
            },
        ).refresh()

        assertEquals("uploaded", db.bookDao().getByUrl(url)?.remoteUuid)
        assertNull(catalogRow(url))
    }

    @Test
    fun `a book cut loose from the catalog keeps its own details and loses the catalog's`() = runTest {
        connect()
        repository(FakeCatalog { onPage -> onPage(listOf(described("b1", "Blurb"))) }).refresh()
        val url = db.bookDao().allOnce().single().url
        db.bookDao().setDownloadState(url, DownloadState.DOWNLOADED, "content://downloads/b1.epub")
        db.bookMetadataDao().upsert(
            BookMetadata.of(url, MetadataSource.FILE, MetadataSnapshot(description = "From the file")),
        )

        // Absence has to be seen twice before the link goes.
        val emptied = repository(FakeCatalog { })
        emptied.refresh()
        emptied.refresh()

        assertNull(db.bookDao().getByUrl(url)?.remoteUuid)
        assertNull(catalogRow(url))
        assertEquals("From the file", db.bookMetadataDao().forBook(url).single().description)
    }

    @Test
    fun `a book saved from a browsed catalog arrives with the catalog's details`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        db.remoteServerDao().upsert(db.remoteServerDao().get()!!.copy(id = 2))
        val removal = BookRemoval(
            db.bookDao(),
            db.readingSessionDao(),
            db.syncPeerStateDao(),
            db.workIdentityDao(),
            db.readingProgressDao(),
            db.annotationDao(),
            db.annotationSyncDao(),
        )
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        if (!WorkManager.isInitialized()) {
            WorkManager.initialize(context, Configuration.Builder().setExecutor { it.run() }.build())
        }
        val browse = BrowseCatalogRepository(
            servers = db.remoteServerDao(),
            books = db.bookDao(),
            orbitBindings = db.bookOrbitBindingDao(),
            removal = removal,
            downloads = BookDownloadRepository(context, db.bookDao(), removal, CoroutineScope(Dispatchers.Unconfined)),
            router = RemoteRouter(
                serverDao = db.remoteServerDao(),
                catalogs = emptyMap(),
                files = emptyMap(),
                positions = emptyMap(),
            ),
            setups = emptyMap(),
            orbitCatalog = { error("not a BookOrbit catalog") },
            inTransaction = { it() },
            metadata = db.bookMetadataDao(),
        )

        val selected = described("b1", "Blurb").copy(hasAudiobook = true)
        assertEquals(1, browse.add(2, listOf(selected)).first)

        val url = BrowseCatalogRepository.bookUrl(2, ServerKind.LISEUR_SYNC, "b1")
        assertFalse(db.bookDao().getByUrl(url)!!.hasAudiobook)
        val row = catalogRow(url)
        assertEquals("Blurb", row?.description)
        assertEquals(listOf("Whales"), row?.toSnapshot()?.subjects)
    }

    @Test
    fun `main refresh leaves a selected browse book with the same remote id alone`() = runTest {
        connect()
        val remote = book("shared-id")
        val browseUrl = BrowseCatalogRepository.bookUrl(2, ServerKind.KOMGA, remote.remoteId)
        db.bookDao().upsert(
            mergeCatalogEntry(remote, null, browseUrl, "https://elsewhere.example", 1L, ServerKind.KOMGA)
                .copy(browseServerId = 2),
        )
        val catalog = FakeCatalog { onPage -> onPage(listOf(remote)) }

        repository(catalog).refresh()

        assertNotNull(db.bookDao().getByUrl(browseUrl))
        assertEquals(2L, db.bookDao().getByUrl(browseUrl)?.browseServerId)
        assertNotNull(db.bookDao().getByUrl(ServerKind.KOMGA.remoteUrl("shared-id")))
    }

    @Test
    fun `a book saved from the same account mid-walk is adopted, not duplicated`() = runTest {
        connect()
        db.remoteServerDao().upsert(db.remoteServerDao().get()!!.copy(id = 2))
        val remote = book("raced")
        val browseUrl = BrowseCatalogRepository.bookUrl(2, ServerKind.KOMGA, remote.remoteId)
        val catalog = FakeCatalog { onPage ->
            db.bookDao().upsert(
                mergeCatalogEntry(remote, null, browseUrl, "https://books.example", 1L, ServerKind.KOMGA)
                    .copy(browseServerId = 2),
            )
            onPage(listOf(remote))
        }

        repository(catalog).refresh()

        val stored = db.bookDao().allOnce().single()
        assertEquals(browseUrl, stored.url)
        assertNull(stored.browseServerId)
    }

    @Test
    fun `custom refresh adopts a downloaded legacy Grimmory row`() = runTest {
        connect(ServerKind.CUSTOM)
        db.bookDao().upsertAll(
            listOf(
                Book(
                    url = "grimmory:old",
                    title = "Moby Dick",
                    author = "Herman Melville",
                    coverPath = null,
                    source = null,
                    addedAt = 0,
                    lastOpenedAt = null,
                    localUri = "file:///books/moby.epub",
                    remoteUuid = "old",
                    downloadState = com.chmouel.liseur.data.db.DownloadState.DOWNLOADED,
                ),
            ),
        )

        repository(
            FakeCatalog { onPage ->
                onPage(
                    listOf(
                        book("new").copy(
                            title = "Moby Dick",
                            author = "Herman Melville",
                        ),
                    )
                )
            },
        ).refresh()

        val stored = db.bookDao().allOnce()
        assertEquals(1, stored.size)
        assertEquals("grimmory:old", stored.single().url)
        assertEquals("new", stored.single().remoteUuid)
        assertEquals("file:///books/moby.epub", stored.single().localUri)
    }

    @Test
    fun `custom refresh does not adopt a detached legacy Grimmory row`() = runTest {
        connect(ServerKind.CUSTOM)
        db.bookDao().upsertAll(
            listOf(
                Book(
                    url = "grimmory:old",
                    title = "Moby Dick",
                    author = "Herman Melville",
                    coverPath = null,
                    source = null,
                    addedAt = 0,
                    lastOpenedAt = null,
                    localUri = "file:///books/moby.epub",
                    remoteUuid = null,
                    downloadState = com.chmouel.liseur.data.db.DownloadState.DOWNLOADED,
                ),
            ),
        )

        repository(
            FakeCatalog { onPage ->
                onPage(
                    listOf(
                        book("new").copy(
                            title = "Moby Dick",
                            author = "Herman Melville",
                        ),
                    ),
                )
            },
        ).refresh()

        val stored = db.bookDao().allOnce()
        assertEquals(2, stored.size)
        assertEquals(null, stored.first { it.url == "grimmory:old" }.remoteUuid)
        assertEquals("new", stored.first { it.url == "custom:new" }.remoteUuid)
    }

    @Test
    fun `custom refresh keeps duplicate metadata entries separate from legacy row`() = runTest {
        connect(ServerKind.CUSTOM)
        db.bookDao().upsertAll(
            listOf(
                Book(
                    url = "grimmory:old",
                    title = "Moby Dick",
                    author = "Herman Melville",
                    coverPath = null,
                    source = null,
                    addedAt = 0,
                    lastOpenedAt = null,
                    localUri = "file:///books/moby.epub",
                    remoteUuid = "old",
                    downloadState = com.chmouel.liseur.data.db.DownloadState.DOWNLOADED,
                ),
            ),
        )

        repository(
            FakeCatalog { onPage ->
                onPage(
                    listOf(
                        book("new-1").copy(title = "Moby Dick", author = "Herman Melville"),
                        book("new-2").copy(title = "Moby Dick", author = "Herman Melville"),
                    ),
                )
            },
        ).refresh()

        val stored = db.bookDao().allOnce()
        assertEquals(3, stored.size)
        assertEquals("old", stored.first { it.url == "grimmory:old" }.remoteUuid)
        assertEquals(
            setOf("new-1", "new-2"),
            stored.filter { it.url.startsWith("custom:") }.map { it.remoteUuid }.toSet(),
        )
    }

    @Test
    fun `liseur-sync personal series becomes the local override`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val remote = book("b1").copy(
            updatedAt = 20,
            seriesName = "Imperial Radch",
            seriesIndex = 2.0,
            seriesId = "s1",
            series = listOf(
                RemoteSeriesMembership(
                    id = "s1",
                    name = "Imperial Radch",
                    position = 2.0,
                    source = "personal",
                ),
            ),
            seriesSource = "personal",
            seriesClaimUpdatedAt = 20,
            folderId = "f1",
        )

        assertEquals(true, repository(FakeCatalog { onPage -> onPage(listOf(remote)) }).refresh().completed)

        val stored = db.bookDao().allOnce().single()
        assertEquals("Imperial Radch", stored.userSeriesName)
        assertEquals(2.0, stored.userSeriesIndex!!, 0.0)
        assertEquals(true, stored.seriesOverridden)
        assertEquals("personal", stored.catalogSeriesSource)
        assertEquals("f1", stored.catalogFolderId)
        assertEquals("s1", stored.seriesId)
        assertEquals(20L, stored.personalSeriesUpdatedAt)
    }

    /**
     * The catalog may forget a book the reader uploaded from their own
     * shelf, and must not take the book with it.
     *
     * Such a row is not the catalog's: its file is its URL rather than a
     * download, so the "nothing to open" test reads it as disposable,
     * and a walk that started before the upload cannot name an id that
     * did not exist when it began. Deleting it would take the book, the
     * reading position and every session with it.
     */
    @Test
    fun `a book uploaded from the device survives a walk that never names it`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val mine = "content://tree/primary%3ABooks/document/mine.epub"
        db.bookDao().upsertAll(
            listOf(
                Book(
                    url = mine,
                    title = "Mine",
                    author = "Me",
                    coverPath = null,
                    source = null,
                    addedAt = 0,
                    lastOpenedAt = null,
                    localUri = null,
                ),
            ),
        )
        db.bookDao().linkToRemote(
            url = mine,
            remoteUuid = "uploaded",
            downloadHref = "/v1/books/uploaded/download",
            coverUrl = null,
            remoteUpdatedAt = 1L,
        )

        // A page that names some other book: the walk simply never saw
        // the one that was uploaded while it was in flight.
        repository(FakeCatalog { onPage -> onPage(listOf(book("b1"))) }).refresh()

        val kept = db.bookDao().getByUrl(mine)
        assertEquals("the uploaded book was deleted", mine, kept?.url)
        assertEquals("uploaded", kept?.remoteUuid)
    }

    /**
     * A book the reader uploaded and the server later lost is theirs to
     * keep. Two finished walks without it cut the link and the binding
     * that could relink it; the entry and its reading stay.
     */
    @Test
    fun `an uploaded book the server lost stays here unlinked after two walks`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val mine = "content://tree/primary%3ABooks/document/mine.epub"
        db.bookDao().upsertAll(
            listOf(
                Book(
                    url = mine, title = "Mine", author = "Me", coverPath = null, source = null,
                    addedAt = 0, lastOpenedAt = 5, localUri = null,
                ),
            ),
        )
        db.bookDao().linkToRemote(
            url = mine, remoteUuid = "uploaded", downloadHref = "/v1/books/uploaded/download",
            coverUrl = null, remoteUpdatedAt = 1L,
        )
        val account = db.remoteServerDao().get()!!.accountKey
        db.bookOrbitBindingDao().write(
            BookOrbitBinding(
                accountKey = account, bookUrl = mine, bookId = 5, fileId = 9, fileFormat = "epub",
                fileSize = 10, fileName = null, state = BookOrbitBindingState.DOWNLOADED.name,
                updatedAt = 1, localSha256 = "a".repeat(64),
            ),
        )
        val elsewhere = BookOrbitBinding(
            accountKey = "bookorbit|https://other.example|1", bookUrl = mine, bookId = 7, fileId = 3,
            fileFormat = "epub", fileSize = 10, fileName = null,
            state = BookOrbitBindingState.DOWNLOADED.name, updatedAt = 1, localSha256 = "b".repeat(64),
        )
        db.bookOrbitBindingDao().write(elsewhere)
        val without = FakeCatalog { onPage -> onPage(listOf(book("b1"))) }
        val with = FakeCatalog { onPage -> onPage(listOf(book("b1"), book("uploaded"))) }

        repository(without).refresh()
        repository(with).refresh()
        repository(without).refresh()
        assertEquals("a walk that named it clears the mark", "uploaded", db.bookDao().getByUrl(mine)?.remoteUuid)

        repository(without).refresh()

        val kept = db.bookDao().getByUrl(mine)
        assertNotNull(kept)
        assertNull(kept!!.remoteUuid)
        assertEquals(5L, kept.lastOpenedAt)
        assertNull(db.bookOrbitBindingDao().get(account, mine))
        assertEquals("another account's binding went too", elsewhere, db.bookOrbitBindingDao().get(elsewhere.accountKey, mine))
    }

    @Test
    fun `a walk that admits it did not finish deletes nothing`() = runTest {
        // The regression that matters most on a compatibility shim. If a
        // client cannot make out a page and says so, the books it never
        // saw are not books that vanished from the server: they are
        // books nobody asked about. Deleting them takes a reader's place
        // in each of them, on a server where nothing can put it back.
        connect(ServerKind.KOMGA)
        shelve("b1", progressedTo = 0.4)
        shelve("b2", progressedTo = 0.9)

        val refresh = repository(
            FakeCatalog(complete = false) { onPage -> onPage(listOf(book("b1"))) },
        ).refresh()

        assertEquals(CatalogRefresh.None, refresh)
        val unseen = db.bookDao().getByUrl("komga:b2")
        assertNotNull("the unseen book was deleted", unseen)
        assertEquals(0.9, db.readingProgressDao().get("komga:b2")?.totalProgression)
        assertEquals(
            listOf("komga:b1", "komga:b2"),
            db.readingSessionDao().observeAll().first().map { it.bookUrl }.sorted(),
        )
        // Nor may anything be told this is what the server now holds.
        assertEquals(null, db.remoteServerDao().get()?.catalogSyncedAt)
    }

    /**
     * `accountKey` alone cannot tell a reconnection to the very same
     * address apart from the connection it replaced: both hash the
     * same URL and username. `addedAt` is what changes, since
     * disconnecting deletes the row outright and connecting again
     * writes a fresh one.
     */
    @Test
    fun `a page read before a disconnect-and-reconnect to the same address is refused`() = runTest {
        connect(ServerKind.CUSTOM, addedAt = 1_000L)
        val catalog = FakeCatalog(complete = true) { onPage ->
            onPage(listOf(book("b1")))
            // The reader disconnects and reconnects to the same
            // address while this walk is still in flight. The row is
            // rewritten with a new `addedAt`, but the same `accountKey`.
            connect(ServerKind.CUSTOM, addedAt = 2_000L)
            onPage(listOf(book("b2")))
        }
        repository(catalog).refresh()

        assertNotNull(db.bookDao().getByUrl("custom:b1"))
        assertEquals(null, db.bookDao().getByUrl("custom:b2"))
    }

    @Test
    fun `a shelf read only in part keeps what it did not see`() = runTest {
        // A walk that stopped short saw part of the catalog, and a book
        // it did not reach has not been deleted from the server — it
        // was simply never asked about. A shelf this app decided the
        // size of used to be the exception, on the grounds that the
        // shelf itself had been seen whole; a shelf the reader can ask
        // for more books is one they are growing, and letting go of a
        // book because the popularity order moved would undo that.
        connect(ServerKind.KOMGA)
        shelve("b1", progressedTo = 0.4)
        shelve("b2", progressedTo = 0.9)

        val catalog = FakeCatalog(complete = false) { onPage ->
            onPage(listOf(book("b1")))
        }
        repository(catalog).refresh()
        repository(catalog).refresh()

        assertNotNull(db.bookDao().getByUrl("komga:b2"))
        assertNotNull(db.bookDao().getByUrl("komga:b1"))
        // Still only part of the catalog, so it is still not current.
        assertEquals(null, db.remoteServerDao().get()?.catalogSyncedAt)
    }

    @Test
    fun `a walk that did finish is still allowed to prune`() = runTest {
        // The other half of the rule, so the test above cannot be
        // satisfied by never pruning at all. Twice, because one absence
        // is only a suspicion now.
        connect(ServerKind.KOMGA)
        shelve("b1", progressedTo = 0.4)
        shelve("b2", progressedTo = 0.9)

        val catalog = FakeCatalog { onPage -> onPage(listOf(book("b1"))) }
        repository(catalog).refresh()
        repository(catalog).refresh()

        assertEquals(null, db.bookDao().getByUrl("komga:b2"))
        assertNotNull(db.bookDao().getByUrl("komga:b1"))
    }

    /**
     * The bug this rule exists for.
     *
     * Every catalog here is paged by offset. Delete a book from page one
     * and add another while the walk is between requests, and page two
     * starts past a book nobody has been shown -- with the declared
     * count unmoved, the ids distinct and the arithmetic exact, so
     * nothing in the answer looks wrong. The book is still on the server.
     */
    @Test
    fun `a book skipped by pages shifting under the walk is not pruned`() = runTest {
        connect(ServerKind.KOMGA)
        listOf("b1", "b2", "b3", "b4").forEach { shelve(it, progressedTo = 0.5) }

        // Page 0 of [1,2,3,4] gives 1,2. Then 1 goes and 5 arrives, so
        // page 1 -- offset 2 of [2,3,4,5] -- gives 4,5. Book 3 was never
        // sent, and the walk finished perfectly happily.
        val shifted = FakeCatalog { onPage ->
            onPage(listOf(book("b1"), book("b2")))
            onPage(listOf(book("b4"), book("b5")))
        }
        assertEquals(true, repository(shifted).refresh().completed)

        val survivor = db.bookDao().getByUrl("komga:b3")
        assertNotNull("a book still on the server was pruned", survivor)
        assertEquals(0.5, db.readingProgressDao().get("komga:b3")?.totalProgression)
        assertTrue(
            "the sittings went with it",
            db.readingSessionDao().observeAll().first().any { it.bookUrl == "komga:b3" },
        )
    }

    @Test
    fun `a book missing from one finished walk is only suspected`() = runTest {
        connect(ServerKind.KOMGA)
        shelve("b1", progressedTo = 0.4)
        shelve("b2", progressedTo = 0.9)

        repository(FakeCatalog { onPage -> onPage(listOf(book("b1"))) }).refresh()

        val suspected = db.bookDao().getByUrl("komga:b2")
        assertNotNull("one absence was treated as proof", suspected)
        assertNotNull("nothing was noted, so the next walk starts over", suspected?.catalogMissingSince)
        assertEquals(0.9, db.readingProgressDao().get("komga:b2")?.totalProgression)
    }

    @Test
    fun `a book named again is no longer suspected`() = runTest {
        connect(ServerKind.KOMGA)
        shelve("b1", progressedTo = 0.4)
        shelve("b2", progressedTo = 0.9)

        val partial = FakeCatalog { onPage -> onPage(listOf(book("b1"))) }
        val whole = FakeCatalog { onPage -> onPage(listOf(book("b1"), book("b2"))) }
        repository(partial).refresh()
        repository(whole).refresh()
        assertEquals(null, db.bookDao().getByUrl("komga:b2")?.catalogMissingSince)

        // And the count really did start again: one more absence is
        // still only the first.
        repository(partial).refresh()

        assertNotNull("a single absence pruned it", db.bookDao().getByUrl("komga:b2"))
    }

    /**
     * A walk that gave up half way still stored the pages it did read,
     * and a book on one of them has plainly not gone anywhere.
     *
     * Clearing the suspicion only at the end of a finished walk would
     * leave that book marked, and the next walk to miss it once -- for
     * the paging reason this whole rule is about -- would delete it on
     * the strength of an absence recorded before it was last seen.
     */
    @Test
    fun `a book seen by a walk that did not finish is no longer suspected`() = runTest {
        connect(ServerKind.KOMGA)
        shelve("b1", progressedTo = 0.4)
        shelve("b2", progressedTo = 0.9)

        repository(FakeCatalog { onPage -> onPage(listOf(book("b1"))) }).refresh()
        repository(
            FakeCatalog(complete = false) { onPage -> onPage(listOf(book("b1"), book("b2"))) },
        ).refresh()
        assertEquals(null, db.bookDao().getByUrl("komga:b2")?.catalogMissingSince)

        repository(FakeCatalog { onPage -> onPage(listOf(book("b1"))) }).refresh()

        assertNotNull("an unfinished sighting did not count", db.bookDao().getByUrl("komga:b2"))
    }

    @Test
    fun `a walk that did not finish suspects nothing`() = runTest {
        connect(ServerKind.KOMGA)
        shelve("b1", progressedTo = 0.4)
        shelve("b2", progressedTo = 0.9)

        repository(FakeCatalog(complete = false) { onPage -> onPage(listOf(book("b1"))) }).refresh()

        assertEquals(null, db.bookDao().getByUrl("komga:b2")?.catalogMissingSince)
    }

    @Test
    fun `and says so, rather than settling as if it had`() = runTest {
        // The books that arrived are real, so it is not a failure; the
        // shelf is a part of the catalog rather than the whole of it,
        // so it is not idle either. Reported as neither, a reader
        // pointed at a catalog of tens of thousands of books got a few
        // hundred of them and no explanation (#219).
        connect(ServerKind.CUSTOM)
        val repository = repository(
            FakeCatalog(complete = false) { onPage -> onPage(listOf(book("b1"))) },
        )

        repository.refresh()

        assertEquals(CatalogStatus.Partial, repository.status.value)
    }

    /**
     * A library can go all at once -- a share withdrawn, an address
     * pointed at the wrong server -- and `IN (:urls)` binds a variable
     * per book, which SQLite refuses past 999 of before API 31.
     */
    @Test
    fun `a whole library vanishing at once is more books than one statement holds`() = runTest {
        connect(ServerKind.KOMGA)
        val shelved = (1..1200).map { "b$it" }
        shelved.forEach { shelve(it, progressedTo = 0.1) }

        val empty = FakeCatalog { }
        repository(empty).refresh()
        assertEquals(shelved.size, db.bookDao().allOnce().size)

        assertEquals(true, repository(empty).refresh().completed)

        assertEquals(0, db.bookDao().allOnce().size)
    }

    /** A book already on the shelf, read partway, with an hour behind it. */
    private suspend fun shelve(id: String, progressedTo: Double) {
        val url = "komga:$id"
        db.bookDao().upsertAll(
            listOf(
                Book(
                    url = url,
                    title = id,
                    author = null,
                    coverPath = null,
                    source = null,
                    addedAt = 0,
                    lastOpenedAt = null,
                    localUri = null,
                ),
            ),
        )
        db.bookDao().linkToRemote(
            url = url,
            remoteUuid = id,
            downloadHref = "/api/v1/books/$id/file",
            coverUrl = null,
            remoteUpdatedAt = 1L,
        )
        db.readingProgressDao().upsert(
            ReadingProgress(
                bookUrl = url,
                locatorJson = "{}",
                totalProgression = progressedTo,
                updatedAt = 1L,
            ),
        )
        db.readingSessionDao().insert(
            ReadingSession(
                bookUrl = url,
                startedAt = 1L,
                endedAt = 2L,
                lastCheckpointAt = 2L,
                durationMs = 3_600_000,
            ),
        )
    }

    @Test
    fun `non liseur-sync catalog refresh keeps a local series override local`() = runTest {
        connect(ServerKind.KOMGA)
        repository(FakeCatalog { onPage -> onPage(listOf(book("b1"))) }).refresh()
        val url = db.bookDao().allOnce().single().url
        db.bookDao().setSeriesOverride(url, "My Shelf", 7.0, updatedAt = 30)

        val remote = book("b1").copy(
            updatedAt = 40,
            seriesName = "Server Shelf",
            seriesIndex = 1.0,
            seriesId = "ks1",
        )
        repository(FakeCatalog { onPage -> onPage(listOf(remote)) }).refresh()

        val stored = db.bookDao().allOnce().single()
        assertEquals("My Shelf", stored.seriesName)
        assertEquals("My Shelf", stored.userSeriesName)
        assertEquals("Server Shelf", stored.catalogSeriesName)
        assertEquals(true, stored.seriesOverridden)
    }

    /**
     * Komga and calibre-web never acknowledge a pending claim, so it must
     * not be left to freeze the row: once the reader hands a book back to
     * the catalog, the next refresh has to be able to move it again.
     */
    @Test
    fun `a claim raised on a non liseur-sync account does not freeze the row`() = runTest {
        connect(ServerKind.KOMGA)
        repository(
            FakeCatalog { onPage ->
                onPage(listOf(book("b1").copy(seriesName = "Old Series", seriesIndex = 1.0, seriesId = "k1")))
            },
        ).refresh()
        val url = db.bookDao().allOnce().single().url
        db.bookDao().setSeriesOverride(url, "My Shelf", 7.0, updatedAt = 30)
        db.bookDao().clearSeriesOverride(url, updatedAt = 40)
        assertEquals(true, db.bookDao().getByUrl(url)?.seriesClaimPending)

        val remote = book("b1").copy(seriesName = "New Series", seriesIndex = 3.0, seriesId = "k2")
        repository(FakeCatalog { onPage -> onPage(listOf(remote)) }).refresh()

        val stored = db.bookDao().getByUrl(url)
        assertEquals(false, stored?.seriesClaimPending)
        assertEquals("New Series", stored?.seriesName)
        assertEquals("k2", stored?.seriesId)
    }

    @Test
    fun `a refused sign-in is reported as such, not as being offline`() = runTest {
        connect()
        val repository = repository(failing(RemoteHttpFailure(SyncFailure.Unauthorised)))

        assertEquals(false, repository.refresh().completed)
        assertEquals(CatalogStatus.Failed(SyncFailure.Unauthorised), repository.status.value)
    }

    @Test
    fun `a server in trouble keeps its code, so retrying stays worth it`() = runTest {
        connect()
        val repository = repository(failing(RemoteHttpFailure(SyncFailure.ServerError(503))))

        repository.refresh()

        val status = repository.status.value as CatalogStatus.Failed
        assertEquals(SyncFailure.ServerError(503), status.reason)
        assertTrue(status.reason.worthRetrying)
    }

    @Test
    fun `a slow server is waiting, not unreachable`() = runTest {
        connect()
        val repository = repository(failing(SocketTimeoutException("timed out")))

        repository.refresh()

        assertEquals(CatalogStatus.Failed(SyncFailure.Timeout), repository.status.value)
    }

    /**
     * A server on a network the phone is blocking swallows the
     * connection rather than refusing it, so a pull-to-refresh that
     * dialled anyway would be fifteen seconds of spinner and then a
     * timeout that blames the server.
     */
    @Test
    fun `a server on a blocked network is named, not dialled`() = runTest {
        connect()
        var dialled = 0
        val repository = repository(
            catalog = FakeCatalog { dialled++; throw IOException("never reached") },
            localNetwork = object : LocalNetworkAccess {
                override val required = true
                override val granted = false
                override suspend fun blocks(url: String?) = url == "https://books.example"
            },
        )

        repository.refresh()

        assertEquals(
            CatalogStatus.Failed(SyncFailure.LocalNetworkBlocked),
            repository.status.value,
        )
        assertEquals(0, dialled)
    }

    @Test
    fun `an unreachable server is offline`() = runTest {
        connect()
        val repository = repository(failing(IOException("no route to host")))

        repository.refresh()

        assertEquals(CatalogStatus.Failed(SyncFailure.Offline), repository.status.value)
    }

    /**
     * Signing out mid-walk is not a failure and must not be shown as
     * one: the answer is dropped because it belongs to an account that
     * is gone, which is exactly what was asked for.
     */
    @Test
    fun `signing out mid-refresh settles quietly rather than accusing the server`() = runTest {
        connect()
        val repository = repository(
            FakeCatalog { onPage ->
                onPage(listOf(book("b1")))
                db.remoteServerDao().delete()
                onPage(listOf(book("b2")))
            },
        )

        assertEquals(false, repository.refresh().completed)
        assertEquals(CatalogStatus.Idle, repository.status.value)
    }

    @Test
    fun `a refresh that works leaves nothing showing`() = runTest {
        connect()
        val repository = repository(FakeCatalog { onPage -> onPage(listOf(book("b1"))) })

        assertEquals(true, repository.refresh().completed)
        assertEquals(CatalogStatus.Idle, repository.status.value)
        assertEquals(1, db.bookDao().allRemote().size)
    }

    @Test
    fun `a failure is cleared by the refresh that finally works`() = runTest {
        connect()
        repository(failing(IOException("no route to host"))).refresh()

        val repository = repository(FakeCatalog { onPage -> onPage(listOf(book("b1"))) })
        repository.refresh()

        assertEquals(CatalogStatus.Idle, repository.status.value)
    }

    /**
     * The library screen going away cancels the refresh. It leaves no
     * spinner behind, and it does not blame the server for something
     * nobody's server did.
     */
    @Test
    fun `a cancelled refresh does not leave the library spinning`() = runTest {
        connect()
        val started = CompletableDeferred<Unit>()
        val repository = repository(
            FakeCatalog {
                started.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            },
        )

        val job = async { repository.refresh() }
        started.await()
        job.cancel()
        job.join()

        assertEquals(CatalogStatus.Idle, repository.status.value)
    }

    /**
     * The whole point of the batched merge: what a shelf costs to fold in
     * must not grow with a query per book against an unindexed column.
     */
    @Test
    fun `a catalog is read in with one look at the library and one write a page`() = runTest {
        connect()
        val dao = CountingBookDao(db.bookDao())
        val pages = (0 until 3).map { page -> (0 until 50).map { book("b$page-$it") } }
        val repository = repository(
            FakeCatalog { onPage -> pages.forEach { onPage(it) } },
            dao,
        )

        assertEquals(true, repository.refresh().completed)

        assertEquals(1, dao.listedEverything)
        assertEquals(0, dao.singleReads)
        assertEquals(3, dao.batches)
        assertEquals(150, dao.rowsWritten)
        assertEquals(150, db.bookDao().allRemote().size)
    }

    @Test
    fun `a catalog that has not moved is not written back`() = runTest {
        connect()
        val walk = FakeCatalog { onPage -> onPage(listOf(book("b1"), book("b2"))) }
        repository(walk).refresh()

        val dao = CountingBookDao(db.bookDao())
        assertEquals(true, repository(walk, dao).refresh().completed)

        assertEquals(0, dao.batches)
        assertEquals(0, dao.rowsWritten)
    }

    /**
     * The library moves while a walk is in flight: a download finishes,
     * a book is opened or finished. The walk read its copy of the shelf
     * before any of that, and writing that copy back would undo it --
     * a completed download flipping back to remote and its file lost.
     */
    @Test
    fun `a download landing mid-walk survives the catalog folding in over it`() = runTest {
        connect()
        repository(FakeCatalog { onPage -> onPage(listOf(book("b1"))) }).refresh()
        val url = db.bookDao().allRemote().single().url

        val repository = repository(
            FakeCatalog { onPage ->
                // After the walk snapshotted the shelf, before the page
                // carrying a catalog-side change to the same book lands.
                db.bookDao().setDownloadState(
                    url = url,
                    state = com.chmouel.liseur.data.db.DownloadState.DOWNLOADED,
                    localUri = "content://downloads/b1.epub",
                )
                onPage(listOf(book("b1").copy(title = "b1 (revised)")))
            },
        )
        assertEquals(true, repository.refresh().completed)

        val stored = db.bookDao().allOnce().single()
        assertEquals("b1 (revised)", stored.title)
        assertEquals("content://downloads/b1.epub", stored.localUri)
        assertEquals(com.chmouel.liseur.data.db.DownloadState.DOWNLOADED, stored.downloadState)
    }

    /**
     * Series claims are local writes too. A pull can snapshot the shelf,
     * wait on the network, and then land after the reader has filed a
     * book. Its old copy must not put the book back where it started.
     */
    @Test
    fun `a manual series edit landing mid-walk survives the catalog refresh`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val folderBook = book("b1").copy(
            updatedAt = 20,
            seriesName = "Old Shelf",
            seriesIndex = 1.0,
            seriesId = "old-series",
            seriesSource = "folder",
        )
        repository(FakeCatalog { onPage -> onPage(listOf(folderBook)) }).refresh()
        val url = db.bookDao().allOnce().single().url

        val repository = repository(
            FakeCatalog { onPage ->
                // The refresh has already read its old copy by the time
                // the catalog callback runs.
                db.bookDao().setSeriesOverride(url, "My Collection", 4.0, updatedAt = 30)
                onPage(listOf(folderBook.copy(title = "b1 (revised)")))
            },
        )
        assertEquals(true, repository.refresh().completed)

        val stored = db.bookDao().allOnce().single()
        assertEquals("b1 (revised)", stored.title)
        assertEquals("My Collection", stored.seriesName)
        assertEquals(4.0, stored.seriesIndex!!, 0.0)
        assertEquals("My Collection", stored.userSeriesName)
        assertEquals(true, stored.seriesOverridden)
        assertEquals(30L, stored.userSeriesUpdatedAt)
    }

    /**
     * A feed that names the same book twice on one page -- pagination
     * shifting under a server-side change does this -- must fold into
     * one row, not two inserts racing for the same unique URL.
     */
    @Test
    fun `a book named twice on one page lands once`() = runTest {
        connect()
        val repository = repository(
            FakeCatalog { onPage ->
                onPage(listOf(book("b1"), book("b1").copy(title = "b1 again"), book("b2")))
            },
        )

        assertEquals(true, repository.refresh().completed)
        assertEquals(CatalogStatus.Idle, repository.status.value)

        val books = db.bookDao().allOnce()
        assertEquals(2, books.size)
        assertEquals("b1 again", books.single { it.remoteUuid == "b1" }.title)
    }

    /**
     * A detached refresh has no screen behind it to catch a surprise: an
     * exception nobody predicted must settle into nothing rather than
     * crash the app from a scope of its own.
     */
    @Test
    fun `a detached refresh survives a failure nobody predicted`() = runTest {
        connect()
        val repository = RemoteCatalogRepository(
            router = RemoteRouter(
                serverDao = db.remoteServerDao(),
                catalogs = mapOf(ServerKind.KOMGA to failing(IllegalStateException("surprise"))),
                files = emptyMap(),
                positions = emptyMap(),
            ),
            serverDao = db.remoteServerDao(),
            bookDao = db.bookDao(),
            bookRemoval = BookRemoval(
            db.bookDao(),
            db.readingSessionDao(),
            db.syncPeerStateDao(),
            db.workIdentityDao(),
            db.readingProgressDao(),
            db.annotationDao(),
            db.annotationSyncDao(),
        ),
            scope = this,
        )

        val settled = CompletableDeferred<CatalogRefresh>()
        repository.refreshDetached { settled.complete(it) }

        assertEquals(false, settled.await().completed)
        assertEquals(CatalogStatus.Idle, repository.status.value)
    }

    /**
     * An account that has just changed is exactly when the previous
     * account's walk is still going, and that walk throws its own
     * result away on noticing. Standing down would leave the new
     * account's shelf empty until somebody pulled it down by hand.
     */
    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `a detached refresh waits for the walk in flight instead of standing down`() = runTest {
        connect()
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        var walks = 0
        val catalog = FakeCatalog { onPage ->
            if (walks++ == 0) {
                started.complete(Unit)
                gate.await()
            }
            onPage(listOf(book("b1")))
        }
        val repository = RemoteCatalogRepository(
            router = RemoteRouter(
                serverDao = db.remoteServerDao(),
                catalogs = mapOf(ServerKind.KOMGA to catalog),
                files = emptyMap(),
                positions = emptyMap(),
            ),
            serverDao = db.remoteServerDao(),
            bookDao = db.bookDao(),
            bookRemoval = BookRemoval(
                db.bookDao(),
                db.readingSessionDao(),
                db.syncPeerStateDao(),
                db.workIdentityDao(),
                db.readingProgressDao(),
                db.annotationDao(),
                db.annotationSyncDao(),
            ),
            scope = this,
        )

        val first = launch { repository.refresh() }
        started.await()
        val settled = CompletableDeferred<CatalogRefresh>()
        repository.refreshDetached { settled.complete(it) }
        runCurrent()
        assertEquals(1, walks)

        gate.complete(Unit)
        first.join()

        assertTrue(settled.await().completed)
        assertEquals(2, walks)
    }

    /**
     * A downloaded book keeps its file and loses its link when it goes
     * from the catalog. Coming back must find that same row again --
     * by URL, since the link that was its other name is gone.
     */
    @Test
    fun `a downloaded book that comes back attaches to the row it already had`() = runTest {
        connect()
        val full = FakeCatalog { onPage -> onPage(listOf(book("b1"))) }
        repository(full).refresh()
        db.bookDao().setDownloadState(
            url = db.bookDao().allRemote().single().url,
            state = com.chmouel.liseur.data.db.DownloadState.DOWNLOADED,
            localUri = "content://downloads/b1.epub",
        )
        // Twice: the first absence only raises the suspicion.
        val gone = FakeCatalog { }
        repository(gone).refresh()
        assertEquals("b1", db.bookDao().allOnce().single().remoteUuid)
        repository(gone).refresh()
        assertEquals(null, db.bookDao().allOnce().single().remoteUuid)

        assertEquals(true, repository(full).refresh().completed)

        val books = db.bookDao().allOnce()
        assertEquals(1, books.size)
        assertEquals("b1", books.single().remoteUuid)
        assertEquals("content://downloads/b1.epub", books.single().localUri)
    }

    /** Unlinking clears the suspicion too, or the row would come back marked. */
    @Test
    fun `a downloaded book cut loose from the catalog keeps its file`() = runTest {
        connect()
        val full = FakeCatalog { onPage -> onPage(listOf(book("b1"))) }
        repository(full).refresh()
        db.bookDao().setDownloadState(
            url = db.bookDao().allRemote().single().url,
            state = com.chmouel.liseur.data.db.DownloadState.DOWNLOADED,
            localUri = "content://downloads/b1.epub",
        )
        val gone = FakeCatalog { }
        repository(gone).refresh()
        repository(gone).refresh()

        val cut = db.bookDao().allOnce().single()
        assertEquals(null, cut.remoteUuid)
        assertEquals("content://downloads/b1.epub", cut.localUri)
        assertEquals(null, cut.catalogMissingSince)
    }

    /** A claim route that records what the retry actually asked for. */
    private class RecordingClaims(
        private val layers: SeriesLayers? = SeriesLayers(
            bookId = "b1",
            source = "personal",
            series = emptyList(),
            folder = emptyList(),
            shared = null,
            personal = listOf(
                RemoteSeriesMembership(
                    id = "s1",
                    name = "Imperial Radch",
                    position = 4.0,
                    source = "personal",
                ),
            ),
            sharedUpdatedAt = null,
            personalUpdatedAt = 99,
            outcome = "applied",
        ),
    ) : SeriesClaimSync {
        val sets = mutableListOf<Pair<String?, Double?>>()
        val resets = mutableListOf<String>()

        override suspend fun setPersonalSeries(
            baseUrl: String,
            credentials: RemoteCredentials,
            book: Book,
            name: String?,
            index: Double?,
        ): SeriesLayers? {
            sets += name to index
            return layers
        }

        override suspend fun resetPersonalSeries(
            baseUrl: String,
            credentials: RemoteCredentials,
            book: Book,
        ): SeriesLayers? {
            resets += book.url
            return layers
        }

        override suspend fun resetSharedSeries(
            baseUrl: String,
            credentials: RemoteCredentials,
            book: Book,
        ): SeriesLayers? = layers

        override suspend fun reorderPersonalSeries(
            baseUrl: String,
            credentials: RemoteCredentials,
            booksInOrder: List<Book>,
        ): Boolean = true

        override suspend fun renameSeries(
            baseUrl: String,
            credentials: RemoteCredentials,
            seriesId: String,
            name: String,
        ): SeriesName? = null

        override suspend fun resetSeriesName(
            baseUrl: String,
            credentials: RemoteCredentials,
            seriesId: String,
        ): SeriesName? = null
    }

    private fun repository(catalog: CatalogSource, claims: SeriesClaimSync) =
        RemoteCatalogRepository(
            router = RemoteRouter(
                serverDao = db.remoteServerDao(),
                catalogs = mapOf(
                    ServerKind.KOMGA to catalog,
                    ServerKind.LISEUR_SYNC to catalog,
                ),
                files = emptyMap(),
                positions = emptyMap(),
                seriesClaims = mapOf(ServerKind.LISEUR_SYNC to claims),
            ),
            serverDao = db.remoteServerDao(),
            bookDao = db.bookDao(),
            bookRemoval = BookRemoval(
                db.bookDao(),
                db.readingSessionDao(),
                db.syncPeerStateDao(),
                db.workIdentityDao(),
                db.readingProgressDao(),
                db.annotationDao(),
                db.annotationSyncDao(),
            ),
        )

    /**
     * The number the reader typed has to travel with the claim.
     *
     * A retry that sent the name alone would take a shelf that was
     * dragged into order and give every book on it back to the catalog's
     * numbering, hours after the reader arranged it.
     */
    @Test
    fun `a retried claim carries the volume the reader chose`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        repository(FakeCatalog { onPage -> onPage(listOf(book("b1"))) }).refresh()
        val url = db.bookDao().allOnce().single().url
        db.bookDao().setSeriesOverride(url, "Imperial Radch", 4.0, updatedAt = 30)

        val claims = RecordingClaims()
        repository(FakeCatalog { }, claims).retryPendingSeriesClaims()

        assertEquals(listOf("Imperial Radch" to 4.0), claims.sets)
        val stored = db.bookDao().getByUrl(url)
        assertEquals(false, stored?.seriesClaimPending)
        assertEquals("s1", stored?.seriesId)
        assertEquals(99L, stored?.personalSeriesUpdatedAt)
    }

    /** A stale answer is not an acknowledgement; the claim stays owed. */
    @Test
    fun `a stale answer leaves the claim pending with the server's revision`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        repository(FakeCatalog { onPage -> onPage(listOf(book("b1"))) }).refresh()
        val url = db.bookDao().allOnce().single().url
        db.bookDao().setSeriesOverride(url, "Imperial Radch", 4.0, updatedAt = 30)

        val claims = RecordingClaims(
            layers = SeriesLayers(
                bookId = "b1",
                source = null,
                series = emptyList(),
                folder = emptyList(),
                shared = null,
                personal = null,
                sharedUpdatedAt = null,
                personalUpdatedAt = 77,
                outcome = "stale",
            ),
        )
        repository(FakeCatalog { }, claims).retryPendingSeriesClaims()

        val stored = db.bookDao().getByUrl(url)
        assertEquals(true, stored?.seriesClaimPending)
        assertEquals(77L, stored?.personalSeriesUpdatedAt)
    }

    /**
     * The response a claim's network call comes back with answers a
     * mutation made under one account; if that account is gone by the
     * time it lands, writing it would put the old account's series id
     * on a row the new account now owns. Signing out during the first
     * book's request must also stop the pass, not just skip that book.
     */
    @Test
    fun `an account change mid retry is not written by the stale response`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        repository(FakeCatalog { onPage -> onPage(listOf(book("b1"), book("b2"))) }).refresh()
        val urls = db.bookDao().allOnce().map { it.url }
        urls.forEach { db.bookDao().setSeriesOverride(it, "My Shelf", 1.0, updatedAt = 30) }

        val claims = SignOutOnFirstClaim(db.remoteServerDao())
        repository(FakeCatalog { }, claims).retryPendingSeriesClaims()

        assertEquals(1, claims.sets.size)
        db.bookDao().getByUrls(urls).forEach { book ->
            assertEquals(true, book.seriesClaimPending)
            assertEquals(null, book.seriesId)
        }
    }

    /** A claim route that signs the device out as soon as the first request lands. */
    private class SignOutOnFirstClaim(private val serverDao: RemoteServerDao) : SeriesClaimSync {
        val sets = mutableListOf<Pair<String?, Double?>>()

        override suspend fun setPersonalSeries(
            baseUrl: String,
            credentials: RemoteCredentials,
            book: Book,
            name: String?,
            index: Double?,
        ): SeriesLayers? {
            sets += name to index
            serverDao.delete()
            return SeriesLayers(
                bookId = book.url,
                source = "personal",
                series = emptyList(),
                folder = emptyList(),
                shared = null,
                personal = listOf(
                    RemoteSeriesMembership(id = "stale-id", name = name.orEmpty(), position = index, source = "personal"),
                ),
                sharedUpdatedAt = null,
                personalUpdatedAt = 99,
                outcome = "applied",
            )
        }

        override suspend fun resetPersonalSeries(
            baseUrl: String,
            credentials: RemoteCredentials,
            book: Book,
        ): SeriesLayers? = null

        override suspend fun resetSharedSeries(
            baseUrl: String,
            credentials: RemoteCredentials,
            book: Book,
        ): SeriesLayers? = null

        override suspend fun reorderPersonalSeries(
            baseUrl: String,
            credentials: RemoteCredentials,
            booksInOrder: List<Book>,
        ): Boolean = true

        override suspend fun renameSeries(
            baseUrl: String,
            credentials: RemoteCredentials,
            seriesId: String,
            name: String,
        ): SeriesName? = null

        override suspend fun resetSeriesName(
            baseUrl: String,
            credentials: RemoteCredentials,
            seriesId: String,
        ): SeriesName? = null
    }

    /**
     * A claim this device has not yet got through must survive the pull
     * it races, whatever the catalog says about the personal layer.
     */
    @Test
    fun `a refresh does not overwrite a claim still waiting to be sent`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        repository(FakeCatalog { onPage -> onPage(listOf(book("b1"))) }).refresh()
        val url = db.bookDao().allOnce().single().url
        db.bookDao().setSeriesOverride(url, "My Shelf", 1.0, updatedAt = 30)

        val remote = book("b1").copy(
            seriesName = "Imperial Radch",
            seriesIndex = 2.0,
            seriesId = "s1",
            series = listOf(
                RemoteSeriesMembership(
                    id = "s1",
                    name = "Imperial Radch",
                    position = 2.0,
                    source = "personal",
                ),
            ),
            seriesSource = "personal",
            seriesClaimUpdatedAt = 20,
        )
        repository(FakeCatalog { onPage -> onPage(listOf(remote)) }).refresh()

        val stored = db.bookDao().getByUrl(url)
        assertEquals("My Shelf", stored?.userSeriesName)
        assertEquals("My Shelf", stored?.seriesName)
        assertEquals(true, stored?.seriesClaimPending)
    }

    /**
     * A claim withdrawn on another device leaves nothing behind in the
     * catalog to adopt, so the withdrawal has to be read from its
     * absence — otherwise this shelf keeps a filing nobody still holds.
     */
    @Test
    fun `a personal claim withdrawn elsewhere is given up here`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val claimed = book("b1").copy(
            seriesName = "Imperial Radch",
            seriesIndex = 2.0,
            seriesId = "s1",
            series = listOf(
                RemoteSeriesMembership(
                    id = "s1",
                    name = "Imperial Radch",
                    position = 2.0,
                    source = "personal",
                ),
            ),
            seriesSource = "personal",
            seriesClaimUpdatedAt = 20,
        )
        repository(FakeCatalog { onPage -> onPage(listOf(claimed)) }).refresh()
        assertEquals(true, db.bookDao().allOnce().single().seriesOverridden)

        val withdrawn = book("b1").copy(
            seriesName = "Imperial Radch",
            seriesIndex = 2.0,
            seriesId = "s1",
            series = listOf(
                RemoteSeriesMembership(
                    id = "s1",
                    name = "Imperial Radch",
                    position = 2.0,
                    source = null,
                ),
            ),
        )
        repository(FakeCatalog { onPage -> onPage(listOf(withdrawn)) }).refresh()

        val stored = db.bookDao().allOnce().single()
        assertEquals(false, stored.seriesOverridden)
        assertEquals(null, stored.userSeriesName)
        assertEquals(null, stored.personalSeriesUpdatedAt)
        // The shelf itself is still the catalog's, and still drag-ordered.
        assertEquals("Imperial Radch", stored.seriesName)
        assertEquals("s1", stored.seriesId)
    }

    private fun shaRepository(
        catalog: CatalogSource,
        bookDao: BookDao = db.bookDao(),
        trackerKeeps: suspend (String) -> Boolean = { false },
        onBooksForgotten: suspend (List<String>, Boolean) -> Unit = { _, _ -> },
        fingerprintOf: (suspend (Book) -> com.chmouel.liseur.domain.BookFingerprint?)? = null,
    ): RemoteCatalogRepository {
        val removal = BookRemoval(
            bookDao = bookDao,
            sessionDao = db.readingSessionDao(),
            peerStateDao = db.syncPeerStateDao(),
            identityDao = db.workIdentityDao(),
            progressDao = db.readingProgressDao(),
            annotationDao = db.annotationDao(),
            annotationSyncDao = db.annotationSyncDao(),
            inTransaction = { work -> db.withTransaction { work() } },
            bookOrbitBindings = db.bookOrbitBindingDao(),
            evaluationDao = db.bookEvaluationDao(),
            metadataOverrideDao = db.bookMetadataOverrideDao(),
            metadataDao = db.bookMetadataDao(),
            onBooksForgotten = onBooksForgotten,
            trackerKeeps = trackerKeeps,
        )
        return RemoteCatalogRepository(
            router = RemoteRouter(
                serverDao = db.remoteServerDao(),
                catalogs = mapOf(
                    ServerKind.KOMGA to catalog,
                    ServerKind.LISEUR_SYNC to catalog,
                    ServerKind.CUSTOM to catalog,
                ),
                files = emptyMap(),
                positions = emptyMap(),
            ),
            serverDao = db.remoteServerDao(),
            bookDao = bookDao,
            bookRemoval = removal,
            inTransaction = { work -> removal.together(work) },
            metadataDao = db.bookMetadataDao(),
            identityDao = db.workIdentityDao(),
            fingerprintOf = fingerprintOf,
        )
    }

    private suspend fun insertUnlinkedLocalBook(
        url: String = "file:///books/arche.epub",
        title: String = "La Dernière Arche",
        author: String = "Romain Benassaya",
        sha256: String = "5b86dd0e9ad44dddd298eaad31bd59a908448b5278f2f03fc1544895981a70fa",
        fileModifiedAt: Long? = 1000L,
        fingerprintModifiedAt: Long? = fileModifiedAt,
        downloadState: DownloadState = DownloadState.DOWNLOADED,
        localUri: String? = url,
        userSeriesName: String? = null,
        userSeriesIndex: Double? = null,
        seriesOverridden: Boolean = false,
        indexOverridden: Boolean = false,
        userSeriesUpdatedAt: Long? = null,
    ) {
        db.bookDao().upsert(
            Book(
                url = url,
                title = title,
                author = author,
                coverPath = null,
                source = null,
                addedAt = 10L,
                lastOpenedAt = 20L,
                localUri = localUri,
                downloadState = downloadState,
                fileModifiedAt = fileModifiedAt,
                seriesName = userSeriesName,
                seriesIndex = userSeriesIndex,
                userSeriesName = userSeriesName,
                userSeriesIndex = userSeriesIndex,
                seriesOverridden = seriesOverridden,
                indexOverridden = indexOverridden,
                userSeriesUpdatedAt = userSeriesUpdatedAt,
            ),
        )
        db.workIdentityDao().upsert(
            BookFingerprintRow(
                bookUrl = url,
                sha256 = sha256,
                partialMd5 = "md5-$url",
                fileSize = 12345L,
                fileModifiedAt = fingerprintModifiedAt,
                computedAt = 100L,
            ),
        )
    }

    private suspend fun insertDuplicateRemoteStub(
        remoteId: String = "e8f03617",
        title: String = "La Dernière Arche",
        author: String = "Romain Benassaya",
        personalSeriesName: String? = "Chroniques des arches stellaires",
        personalSeriesIndex: Double? = 3.0,
        personalSeriesUpdatedAt: Long? = 500L,
        seriesClaimReset: Boolean = false,
    ): String {
        val url = ServerKind.LISEUR_SYNC.remoteUrl(remoteId)
        db.bookDao().upsert(
            Book(
                url = url,
                title = title,
                author = author,
                coverPath = null,
                source = null,
                addedAt = 30L,
                lastOpenedAt = null,
                localUri = null,
                remoteUuid = remoteId,
                downloadState = DownloadState.REMOTE,
                seriesName = personalSeriesName,
                seriesIndex = personalSeriesIndex,
                userSeriesName = personalSeriesName,
                userSeriesIndex = personalSeriesIndex,
                seriesOverridden = personalSeriesName != null,
                indexOverridden = personalSeriesIndex != null,
                personalSeriesUpdatedAt = personalSeriesUpdatedAt,
                seriesClaimReset = seriesClaimReset,
            ),
        )
        return url
    }

    @Test
    fun `sha256 matching adopts an unlinked local book in place without creating a duplicate`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val sha = "5b86dd0e9ad44dddd298eaad31bd59a908448b5278f2f03fc1544895981a70fa"
        val localUrl = "file:///books/arche.epub"
        insertUnlinkedLocalBook(url = localUrl, sha256 = sha)
        db.readingProgressDao().upsert(
            ReadingProgress(
                bookUrl = localUrl,
                locatorJson = "{}",
                totalProgression = 0.22,
                updatedAt = 50L,
                localRevision = 3L,
            ),
        )

        val remote = book("e8f03617").copy(title = "La Dernière Arche", sha256 = sha.uppercase())
        shaRepository(FakeCatalog { onPage -> onPage(listOf(remote)) }).refresh()

        val all = db.bookDao().allOnce()
        assertEquals(1, all.size)
        val adopted = all.single()
        assertEquals(localUrl, adopted.url)
        assertEquals("e8f03617", adopted.remoteUuid)
        assertEquals(DownloadState.DOWNLOADED, adopted.downloadState)
        assertEquals(localUrl, adopted.localUri)
        assertEquals(0.22, db.readingProgressDao().get(localUrl)?.totalProgression ?: 0.0, 1e-6)
    }

    @Test
    fun `sha256 cleanup removes untouched duplicate remote stub with synced progress and links local copy`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val peerId = db.remoteServerDao().get()!!.accountKey
        val sha = "5b86dd0e9ad44dddd298eaad31bd59a908448b5278f2f03fc1544895981a70fa"
        val localUrl = "file:///books/arche.epub"
        insertUnlinkedLocalBook(url = localUrl, sha256 = sha)
        val stubUrl = insertDuplicateRemoteStub(remoteId = "e8f03617")
        // Synced-only progress, clean current-peer sync state, and automatic work alias on the stub.
        db.readingProgressDao().upsert(
            ReadingProgress(
                bookUrl = stubUrl,
                locatorJson = "{}",
                totalProgression = 0.22,
                updatedAt = 60L,
                syncedAt = 60L,
            ),
        )
        db.syncPeerStateDao().upsert(
            SyncPeerState(
                bookUrl = stubUrl,
                peerId = peerId,
                agreedProgression = 0.22,
                syncedAt = 60L,
            ),
        )
        db.workIdentityDao().upsert(
            WorkAlias(
                bookUrl = stubUrl,
                peerId = peerId,
                workId = "work-1",
                confidence = WorkAlias.HIGH,
                confirmed = false,
                resolvedAt = 60L,
            ),
        )

        val forgotten = mutableListOf<Pair<List<String>, Boolean>>()
        val remote = book("e8f03617").copy(title = "La Dernière Arche", sha256 = sha)
        shaRepository(
            catalog = FakeCatalog { onPage -> onPage(listOf(remote)) },
            onBooksForgotten = { urls, committed -> forgotten += urls to committed },
        ).refresh()

        val all = db.bookDao().allOnce()
        assertEquals(1, all.size)
        val kept = all.single()
        assertEquals(localUrl, kept.url)
        assertEquals("e8f03617", kept.remoteUuid)
        assertNull(db.bookDao().getByUrl(stubUrl))
        assertNull(db.readingProgressDao().get(stubUrl))
        assertEquals(localUrl, db.bookDao().byRemoteUuids(listOf("e8f03617")).single().url)
        assertEquals(listOf(listOf(stubUrl) to true), forgotten)
    }

    @Test
    fun `sha256 prevention revalidates mid-walk changes and falls back to inserting remote row`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val sha = "5b86dd0e9ad44dddd298eaad31bd59a908448b5278f2f03fc1544895981a70fa"
        val localUrl = "file:///books/arche.epub"
        insertUnlinkedLocalBook(url = localUrl, sha256 = sha)

        val remote = book("e8f03617").copy(title = "La Dernière Arche", sha256 = sha)
        shaRepository(
            FakeCatalog { onPage ->
                onPage(listOf(remote))
                // Hide the local candidate while the walk is still in flight.
                db.bookDao().setHiddenAt(localUrl, 999L)
            },
        ).refresh()

        val remoteUrl = ServerKind.LISEUR_SYNC.remoteUrl("e8f03617")
        val local = db.bookDao().getByUrl(localUrl)
        val inserted = db.bookDao().getByUrl(remoteUrl)
        assertNull(local?.remoteUuid)
        assertNotNull(inserted)
        assertEquals("e8f03617", inserted?.remoteUuid)
    }

    @Test
    fun `sha256 cleanup skips stub with local unread reset or finished override`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val sha = "5b86dd0e9ad44dddd298eaad31bd59a908448b5278f2f03fc1544895981a70fa"
        val localUrl = "file:///books/arche.epub"
        insertUnlinkedLocalBook(url = localUrl, sha256 = sha)
        val stubUrl = insertDuplicateRemoteStub(remoteId = "e8f03617")
        db.readingProgressDao().upsert(
            ReadingProgress(
                bookUrl = stubUrl,
                locatorJson = "{}",
                totalProgression = null,
                updatedAt = 70L,
                finishedOverride = 2,
                statusRevision = 1L,
                unreadResetRevision = 1L,
            ),
        )

        val remote = book("e8f03617").copy(title = "La Dernière Arche", sha256 = sha)
        shaRepository(FakeCatalog { onPage -> onPage(listOf(remote)) }).refresh()

        assertNotNull(db.bookDao().getByUrl(stubUrl))
        assertNull(db.bookDao().getByUrl(localUrl)?.remoteUuid)
    }

    @Test
    fun `initial sha256 adoption preserves local-only personal series override and marks claim pending`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val sha = "5b86dd0e9ad44dddd298eaad31bd59a908448b5278f2f03fc1544895981a70fa"
        val localUrl = "file:///books/arche.epub"
        insertUnlinkedLocalBook(
            url = localUrl,
            sha256 = sha,
            userSeriesName = "My Local Series",
            userSeriesIndex = 1.0,
            seriesOverridden = true,
            indexOverridden = true,
            userSeriesUpdatedAt = 50L,
        )

        val remote = book("e8f03617").copy(
            title = "La Dernière Arche",
            sha256 = sha,
            seriesName = "Server Personal Series",
            seriesIndex = 3.0,
            seriesId = "s-server",
            series = listOf(
                RemoteSeriesMembership(
                    id = "s-server",
                    name = "Server Personal Series",
                    position = 3.0,
                    source = "personal",
                ),
            ),
            seriesSource = "personal",
            seriesClaimUpdatedAt = 900L,
        )
        shaRepository(FakeCatalog { onPage -> onPage(listOf(remote)) }).refresh()

        val adopted = db.bookDao().getByUrl(localUrl)!!
        assertEquals("e8f03617", adopted.remoteUuid)
        assertEquals("My Local Series", adopted.userSeriesName)
        assertEquals(1.0, adopted.userSeriesIndex)
        assertEquals("My Local Series", adopted.seriesName)
        assertNull(adopted.seriesId)
        assertTrue(adopted.seriesOverridden)
        assertTrue(adopted.seriesClaimPending)
        assertNotNull(adopted.userSeriesUpdatedAt)
    }

    @Test
    fun `initial sha256 adoption timestamps untimestamped migrated personal series overrides`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val sha = "7777777777777777777777777777777777777777777777777777777777777777"
        val localUrl = "file:///books/migrated.epub"
        insertUnlinkedLocalBook(
            url = localUrl,
            sha256 = sha,
            userSeriesName = "Migrated Series",
            userSeriesIndex = 2.0,
            seriesOverridden = true,
            indexOverridden = true,
            userSeriesUpdatedAt = null,
        )

        val remote = book("r-migrated").copy(sha256 = sha)
        shaRepository(FakeCatalog { onPage -> onPage(listOf(remote)) }).refresh()

        val adopted = db.bookDao().getByUrl(localUrl)!!
        assertEquals("r-migrated", adopted.remoteUuid)
        assertEquals("Migrated Series", adopted.userSeriesName)
        assertNull(adopted.seriesId)
        assertTrue(adopted.seriesClaimPending)
        assertNotNull(adopted.userSeriesUpdatedAt)
    }

    @Test
    fun `sha256 cleanup handles progress imported via applyUnattendedPeerPull and preserves unacked edits`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val peerId = db.remoteServerDao().get()!!.accountKey
        val shaClean = "8888888888888888888888888888888888888888888888888888888888888888"
        val shaDirty = "9999999999999999999999999999999999999999999999999999999999999999"
        insertUnlinkedLocalBook(url = "file:///books/pulled-clean.epub", sha256 = shaClean)
        insertUnlinkedLocalBook(url = "file:///books/pulled-dirty.epub", sha256 = shaDirty)
        val stubClean = insertDuplicateRemoteStub(remoteId = "r-pulled-clean")
        val stubDirty = insertDuplicateRemoteStub(remoteId = "r-pulled-dirty")

        // Real peer-pull path: increments localRevision and positionRevision to 1.
        assertTrue(
            db.readingProgressDao().applyUnattendedPeerPull(
                bookUrl = stubClean,
                expectedRevision = 0L,
                progression = 0.22,
                status = "reading",
                now = 100L,
            ),
        )
        val cleanProgress = db.readingProgressDao().get(stubClean)!!
        assertEquals(1L, cleanProgress.localRevision)
        assertEquals(1L, cleanProgress.positionRevision)
        db.syncPeerStateDao().upsert(
            SyncPeerState(
                bookUrl = stubClean,
                peerId = peerId,
                ackedRevision = cleanProgress.localRevision,
                agreedProgression = 0.22,
                syncedAt = 100L,
            ),
        )

        // Unacknowledged local revision on stubDirty must prevent cleanup.
        assertTrue(
            db.readingProgressDao().applyUnattendedPeerPull(
                bookUrl = stubDirty,
                expectedRevision = 0L,
                progression = 0.30,
                status = "reading",
                now = 100L,
            ),
        )
        db.syncPeerStateDao().upsert(
            SyncPeerState(
                bookUrl = stubDirty,
                peerId = peerId,
                ackedRevision = 0L,
                agreedProgression = 0.22,
                syncedAt = 100L,
            ),
        )

        val remotes = listOf(
            book("r-pulled-clean").copy(sha256 = shaClean),
            book("r-pulled-dirty").copy(sha256 = shaDirty),
        )
        shaRepository(FakeCatalog { onPage -> onPage(remotes) }).refresh()

        assertNull(db.bookDao().getByUrl(stubClean))
        assertNull(db.readingProgressDao().get(stubClean))
        assertEquals("r-pulled-clean", db.bookDao().getByUrl("file:///books/pulled-clean.epub")?.remoteUuid)

        assertNotNull(db.bookDao().getByUrl(stubDirty))
        assertNull(db.bookDao().getByUrl("file:///books/pulled-dirty.epub")?.remoteUuid)
    }

    @Test
    fun `sha256 cleanup skips stub with owed metadata override revision or persisted sentJson`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val peerId = db.remoteServerDao().get()!!.accountKey
        val shaOwed = "1212121212121212121212121212121212121212121212121212121212121212"
        val shaSent = "3434343434343434343434343434343434343434343434343434343434343434"
        insertUnlinkedLocalBook(url = "file:///books/owed.epub", sha256 = shaOwed)
        insertUnlinkedLocalBook(url = "file:///books/sent.epub", sha256 = shaSent)
        val stubOwed = insertDuplicateRemoteStub(remoteId = "r-owed")
        val stubSent = insertDuplicateRemoteStub(remoteId = "r-sent")

        db.bookMetadataOverrideDao().upsertRevision(
            MetadataOverrideRevision(
                bookUrl = stubOwed,
                field = MetadataOverrideFields.TITLE,
                revision = 2L,
                retiredRevision = 0L,
                updatedAt = 100L,
            ),
        )
        db.bookMetadataOverrideDao().upsertState(
            MetadataOverrideSync(
                peerId = peerId,
                bookUrl = stubSent,
                field = MetadataOverrideFields.TITLE,
                workId = "w-sent",
                ackedRevision = 1L,
                sentJson = """{"field":"title","value":null}""",
                sentRevision = 2L,
            ),
        )

        val remotes = listOf(
            book("r-owed").copy(sha256 = shaOwed),
            book("r-sent").copy(sha256 = shaSent),
        )
        shaRepository(FakeCatalog { onPage -> onPage(remotes) }).refresh()

        assertNotNull(db.bookDao().getByUrl(stubOwed))
        assertNotNull(db.bookDao().getByUrl(stubSent))
        assertNull(db.bookDao().getByUrl("file:///books/owed.epub")?.remoteUuid)
        assertNull(db.bookDao().getByUrl("file:///books/sent.epub")?.remoteUuid)
    }

    @Test
    fun `adopted book with old liseur-sync url resolves catalogId and workSource to new remoteId`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val sha = "5656565656565656565656565656565656565656565656565656565656565656"
        val oldUrl = ServerKind.LISEUR_SYNC.remoteUrl("old-id")
        insertUnlinkedLocalBook(
            url = oldUrl,
            localUri = "file:///downloads/old-id.epub",
            sha256 = sha,
        )

        val remote = book("new-id").copy(sha256 = sha)
        shaRepository(FakeCatalog { onPage -> onPage(listOf(remote)) }).refresh()

        val adopted = db.bookDao().getByUrl(oldUrl)!!
        assertEquals("new-id", adopted.remoteUuid)
        assertEquals("liseur-sync:new-id", workSourceOf(adopted))
        val resolver = WorkResolver(
            dao = db.workIdentityDao(),
            fingerprints = com.chmouel.liseur.data.library.BookFingerprintStore(
                context = ApplicationProvider.getApplicationContext(),
                dao = db.workIdentityDao(),
            ),
        )
        assertEquals("new-id", resolver.catalogIdOf(adopted))
    }

    @Test
    fun `sha256 cleanup skips stub with pending status act or outgoing status op`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val peerId = db.remoteServerDao().get()!!.accountKey
        val sha1 = "1111111111111111111111111111111111111111111111111111111111111111"
        val sha2 = "2222222222222222222222222222222222222222222222222222222222222222"
        insertUnlinkedLocalBook(url = "file:///books/a.epub", sha256 = sha1)
        insertUnlinkedLocalBook(url = "file:///books/b.epub", sha256 = sha2)
        val stub1 = insertDuplicateRemoteStub(remoteId = "r1")
        val stub2 = insertDuplicateRemoteStub(remoteId = "r2")

        // Pending status act with has_pending = 0.
        db.syncPeerStateDao().upsert(
            SyncPeerState(
                bookUrl = stub1,
                peerId = peerId,
                hasPending = false,
                hasPendingStatus = true,
                pendingStatusChoice = "finished",
            ),
        )
        // Outstanding outgoing status_sent_op with has_pending = 0 and has_pending_status = 0.
        db.syncPeerStateDao().upsert(
            SyncPeerState(
                bookUrl = stub2,
                peerId = peerId,
                hasPending = false,
                hasPendingStatus = false,
                statusSentOp = """{"status":"finished"}""",
                statusSentRevision = 1L,
            ),
        )

        val remotes = listOf(
            book("r1").copy(sha256 = sha1),
            book("r2").copy(sha256 = sha2),
        )
        shaRepository(FakeCatalog { onPage -> onPage(remotes) }).refresh()

        assertNotNull(db.bookDao().getByUrl(stub1))
        assertNotNull(db.bookDao().getByUrl(stub2))
        assertNull(db.bookDao().getByUrl("file:///books/a.epub")?.remoteUuid)
        assertNull(db.bookDao().getByUrl("file:///books/b.epub")?.remoteUuid)
    }

    @Test
    fun `sha256 cleanup skips stub with safeguard records`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val peerId = db.remoteServerDao().get()!!.accountKey
        val shaReset = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val shaAnnSync = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        val shaRejected = "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc"
        val shaAmbig = "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"
        val shaEval = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"
        val shaTracker = "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"

        insertUnlinkedLocalBook(url = "file:///books/reset.epub", sha256 = shaReset)
        insertUnlinkedLocalBook(url = "file:///books/ann.epub", sha256 = shaAnnSync)
        insertUnlinkedLocalBook(url = "file:///books/rej.epub", sha256 = shaRejected)
        insertUnlinkedLocalBook(url = "file:///books/amb.epub", sha256 = shaAmbig)
        insertUnlinkedLocalBook(url = "file:///books/eval.epub", sha256 = shaEval)
        insertUnlinkedLocalBook(url = "file:///books/trk.epub", sha256 = shaTracker)

        val stubReset = insertDuplicateRemoteStub(remoteId = "s-reset", seriesClaimReset = true)
        val stubAnn = insertDuplicateRemoteStub(remoteId = "s-ann")
        val stubRej = insertDuplicateRemoteStub(remoteId = "s-rej")
        val stubAmb = insertDuplicateRemoteStub(remoteId = "s-amb")
        val stubEval = insertDuplicateRemoteStub(remoteId = "s-eval")
        val stubTrk = insertDuplicateRemoteStub(remoteId = "s-trk")

        db.annotationSyncDao().upsert(
            AnnotationSync(id = "a1", peerId = peerId, bookId = stubAnn, workId = "w1"),
        )
        db.workIdentityDao().upsert(
            WorkAlias(
                bookUrl = stubRej,
                peerId = peerId,
                workId = "w2",
                confidence = WorkAlias.REJECTED,
                confirmed = false,
                resolvedAt = 10L,
            ),
        )
        db.workIdentityDao().upsert(
            WorkAmbiguity(
                bookUrl = stubAmb,
                peerId = peerId,
                workIds = "w3\nw4",
                noticedAt = 10L,
            ),
        )
        db.bookEvaluationDao().upsert(
            BookEvaluation(
                bookUrl = stubEval,
                field = "rating",
                value = "5",
                title = "T",
                author = "A",
                updatedAt = 10L,
            ),
        )

        val remotes = listOf(
            book("s-reset").copy(sha256 = shaReset),
            book("s-ann").copy(sha256 = shaAnnSync),
            book("s-rej").copy(sha256 = shaRejected),
            book("s-amb").copy(sha256 = shaAmbig),
            book("s-eval").copy(sha256 = shaEval),
            book("s-trk").copy(sha256 = shaTracker),
        )
        shaRepository(
            catalog = FakeCatalog { onPage -> onPage(remotes) },
            trackerKeeps = { it == stubTrk },
        ).refresh()

        listOf(stubReset, stubAnn, stubRej, stubAmb, stubEval, stubTrk).forEach { stubUrl ->
            assertNotNull("Expected safeguard to preserve $stubUrl", db.bookDao().getByUrl(stubUrl))
        }
    }

    @Test
    fun `forced adoption failure during cleanup rolls back stub deletion and reports committed false`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val sha = "5b86dd0e9ad44dddd298eaad31bd59a908448b5278f2f03fc1544895981a70fa"
        val localUrl = "file:///books/arche.epub"
        insertUnlinkedLocalBook(url = localUrl, sha256 = sha)
        val stubUrl = insertDuplicateRemoteStub(remoteId = "e8f03617")
        db.readingProgressDao().upsert(
            ReadingProgress(
                bookUrl = stubUrl,
                locatorJson = "{}",
                totalProgression = 0.22,
                updatedAt = 60L,
                syncedAt = 60L,
            ),
        )

        val failingDao = object : BookDao by db.bookDao() {
            override suspend fun updateCatalogFields(
                url: String,
                title: String,
                author: String?,
                remoteUuid: String?,
                remoteBookId: Int?,
                coverUrl: String?,
                downloadHref: String?,
                remoteUpdatedAt: Long?,
                remotePageCount: Int?,
                downloadFormats: String?,
                catalogSeriesName: String?,
                catalogSeriesIndex: Double?,
                catalogFolderId: String?,
                catalogSeriesSource: String?,
                userSeriesName: String?,
                userSeriesIndex: Double?,
                seriesOverridden: Boolean,
                indexOverridden: Boolean,
                userSeriesUpdatedAt: Long?,
                expectedUserSeriesUpdatedAt: Long?,
                seriesId: String?,
                personalSeriesUpdatedAt: Long?,
                sizeBytes: Long?,
                expectedRemoteUuid: String?,
                expectedLinkGeneration: Long,
                expectedBrowseServerId: Long?,
                promoteBrowse: Boolean,
                markSeriesClaimPending: Boolean,
                hasAudiobook: Boolean,
            ): Int = if (url == localUrl) {
                0
            } else {
                db.bookDao().updateCatalogFields(
                    url, title, author, remoteUuid, remoteBookId, coverUrl, downloadHref,
                    remoteUpdatedAt, remotePageCount, downloadFormats, catalogSeriesName,
                    catalogSeriesIndex, catalogFolderId, catalogSeriesSource, userSeriesName,
                    userSeriesIndex, seriesOverridden, indexOverridden, userSeriesUpdatedAt,
                    expectedUserSeriesUpdatedAt, seriesId, personalSeriesUpdatedAt, sizeBytes,
                    expectedRemoteUuid, expectedLinkGeneration, expectedBrowseServerId,
                    promoteBrowse, markSeriesClaimPending, hasAudiobook,
                )
            }
        }

        val forgotten = mutableListOf<Pair<List<String>, Boolean>>()
        val remote = book("e8f03617").copy(title = "La Dernière Arche", sha256 = sha)
        shaRepository(
            catalog = FakeCatalog { onPage -> onPage(listOf(remote)) },
            bookDao = failingDao,
            onBooksForgotten = { urls, committed -> forgotten += urls to committed },
        ).refresh()

        assertNotNull(db.bookDao().getByUrl(stubUrl))
        assertNotNull(db.readingProgressDao().get(stubUrl))
        assertNull(db.bookDao().getByUrl(localUrl)?.remoteUuid)
        assertEquals(listOf(listOf(stubUrl) to false), forgotten)
    }

    @Test
    fun `ambiguous local or remote sha256 does not adopt and still inserts deferred remote entries`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val localDupSha = "3333333333333333333333333333333333333333333333333333333333333333"
        val remoteDupSha = "4444444444444444444444444444444444444444444444444444444444444444"
        insertUnlinkedLocalBook(url = "file:///books/copy1.epub", sha256 = localDupSha)
        insertUnlinkedLocalBook(url = "file:///books/copy2.epub", sha256 = localDupSha)
        insertUnlinkedLocalBook(url = "file:///books/single.epub", sha256 = remoteDupSha)

        val remotes = listOf(
            book("r-local-dup").copy(sha256 = localDupSha),
            book("r-remote-dup-1").copy(sha256 = remoteDupSha),
            book("r-remote-dup-2").copy(sha256 = remoteDupSha),
        )
        shaRepository(FakeCatalog { onPage -> onPage(remotes) }).refresh()

        assertNull(db.bookDao().getByUrl("file:///books/copy1.epub")?.remoteUuid)
        assertNull(db.bookDao().getByUrl("file:///books/copy2.epub")?.remoteUuid)
        assertNull(db.bookDao().getByUrl("file:///books/single.epub")?.remoteUuid)
        assertNotNull(db.bookDao().getByUrl(ServerKind.LISEUR_SYNC.remoteUrl("r-local-dup")))
        assertNotNull(db.bookDao().getByUrl(ServerKind.LISEUR_SYNC.remoteUrl("r-remote-dup-1")))
        assertNotNull(db.bookDao().getByUrl(ServerKind.LISEUR_SYNC.remoteUrl("r-remote-dup-2")))
    }

    @Test
    fun `stale fingerprint and incomplete walk do not adopt or delete`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val staleSha = "5555555555555555555555555555555555555555555555555555555555555555"
        val freshSha = "6666666666666666666666666666666666666666666666666666666666666666"
        insertUnlinkedLocalBook(
            url = "file:///books/stale.epub",
            sha256 = staleSha,
            fileModifiedAt = 2000L,
            fingerprintModifiedAt = 1000L,
        )
        insertUnlinkedLocalBook(url = "file:///books/fresh.epub", sha256 = freshSha)
        val stubFresh = insertDuplicateRemoteStub(remoteId = "r-fresh")

        val remotes = listOf(
            book("r-stale").copy(sha256 = staleSha),
            book("r-fresh").copy(sha256 = freshSha),
        )
        // Incomplete walk: neither adoption nor cleanup runs.
        shaRepository(FakeCatalog(complete = false) { onPage -> onPage(remotes) }).refresh()
        assertNull(db.bookDao().getByUrl("file:///books/fresh.epub")?.remoteUuid)
        assertNotNull(db.bookDao().getByUrl(stubFresh))

        // Complete walk: stale fingerprint still does not adopt, while fresh stub cleans up.
        shaRepository(FakeCatalog(complete = true) { onPage -> onPage(remotes) }).refresh()
        assertNull(db.bookDao().getByUrl("file:///books/stale.epub")?.remoteUuid)
        assertNotNull(db.bookDao().getByUrl(ServerKind.LISEUR_SYNC.remoteUrl("r-stale")))
        assertEquals("r-fresh", db.bookDao().getByUrl("file:///books/fresh.epub")?.remoteUuid)
        assertNull(db.bookDao().getByUrl(stubFresh))
    }

    @Test
    fun `remote id with conflicting hashes across pages is excluded from adoption and keeps latest fallback`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val oldSha = "abababababababababababababababababababababababababababababababab"
        val newSha = "cdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcd"
        insertUnlinkedLocalBook(url = "file:///books/old-copy.epub", sha256 = oldSha)

        val firstPage = book("r-conflict").copy(title = "Old Title", sha256 = oldSha)
        val secondPage = book("r-conflict").copy(title = "New Title", sha256 = newSha)
        shaRepository(
            FakeCatalog { onPage ->
                onPage(listOf(firstPage))
                onPage(listOf(secondPage))
            },
        ).refresh()

        assertNull(db.bookDao().getByUrl("file:///books/old-copy.epub")?.remoteUuid)
        val stored = db.bookDao().getByUrl(ServerKind.LISEUR_SYNC.remoteUrl("r-conflict"))
        assertNotNull(stored)
        assertEquals("New Title", stored?.title)
    }

    @Test
    fun `unfingerprinted local book computes missing hash on refresh and adopts without duplicating`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val sha = "efefefefefefefefefefefefefefefefefefefefefefefefefefefefefefefef"
        val localUrl = "file:///books/freshly-scanned.epub"
        db.bookDao().upsert(
            Book(
                url = localUrl,
                title = "Freshly Scanned",
                author = "Author",
                coverPath = null,
                source = null,
                addedAt = 10L,
                lastOpenedAt = null,
                localUri = localUrl,
                downloadState = DownloadState.DOWNLOADED,
                fileModifiedAt = 1000L,
            ),
        )
        assertNull(db.workIdentityDao().fingerprint(localUrl))

        val remote = book("r-scanned").copy(title = "Freshly Scanned", sha256 = sha)
        shaRepository(
            catalog = FakeCatalog { onPage -> onPage(listOf(remote)) },
            fingerprintOf = { book ->
                val fp = com.chmouel.liseur.domain.BookFingerprint(sha256 = sha, partialMd5 = "md5", size = 100L)
                db.workIdentityDao().upsert(
                    BookFingerprintRow(
                        bookUrl = book.url,
                        sha256 = fp.sha256,
                        partialMd5 = fp.partialMd5,
                        fileSize = fp.size,
                        fileModifiedAt = book.fileModifiedAt,
                        computedAt = 100L,
                    ),
                )
                fp
            },
        ).refresh()

        val all = db.bookDao().allOnce()
        assertEquals(1, all.size)
        assertEquals(localUrl, all.single().url)
        assertEquals("r-scanned", all.single().remoteUuid)
    }

    @Test
    fun `incremental refresh retries an unreadable local book after access returns`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val localUrl = "file:///books/recovered.epub"
        val sha = "a".repeat(64)
        insertUnlinkedLocalBook(url = localUrl, sha256 = sha, fingerprintModifiedAt = 0)
        var readable = false
        var walks = 0
        val catalog = object : CatalogSource by FakeCatalog(walk = { page ->
            walks++
            page(listOf(book("match").copy(sha256 = sha)))
        }) {
            override suspend fun changes(baseUrl: String, credentials: RemoteCredentials, cursor: String?) =
                CatalogChanges("checkpoint", cursor == null, emptyList(), emptyList())
        }
        val repo = shaRepository(catalog, fingerprintOf = { book ->
            if (!readable) null else {
                val row = BookFingerprintRow(book.url, sha, "md5", 123, book.fileModifiedAt, 100)
                db.workIdentityDao().upsert(row)
                row.fingerprint
            }
        })
        assertTrue(repo.refresh().completed)
        assertTrue(repo.refresh().completed)
        assertEquals(1, walks)
        readable = true
        assertTrue(repo.refresh().completed)
        assertEquals(2, walks)
        assertEquals("match", db.bookDao().getByUrl(localUrl)!!.remoteUuid)
    }

    @Test
    fun `second local copy arriving before cleanup makes sha ambiguous and preserves stub`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val sha = "1010101010101010101010101010101010101010101010101010101010101010"
        insertUnlinkedLocalBook(url = "file:///books/first.epub", sha256 = sha)
        val stubUrl = insertDuplicateRemoteStub(remoteId = "r-ambig")

        val remote = book("r-ambig").copy(sha256 = sha)
        shaRepository(
            FakeCatalog { onPage ->
                onPage(listOf(remote))
                // A second local copy with the same SHA arrives before cleanup runs.
                insertUnlinkedLocalBook(url = "file:///books/second.epub", sha256 = sha)
            },
        ).refresh()

        assertNotNull(db.bookDao().getByUrl(stubUrl))
        assertNull(db.bookDao().getByUrl("file:///books/first.epub")?.remoteUuid)
        assertNull(db.bookDao().getByUrl("file:///books/second.epub")?.remoteUuid)
    }

    @Test
    fun `later refresh with old and new ids does not overwrite or relink adopted old-url row`() = runTest {
        connect(ServerKind.LISEUR_SYNC)
        val sha = "2020202020202020202020202020202020202020202020202020202020202020"
        val oldUrl = ServerKind.LISEUR_SYNC.remoteUrl("old-id")
        insertUnlinkedLocalBook(
            url = oldUrl,
            localUri = "file:///downloads/old-id.epub",
            sha256 = sha,
        )
        db.readingProgressDao().upsert(
            ReadingProgress(
                bookUrl = oldUrl,
                locatorJson = "{}",
                totalProgression = 0.45,
                updatedAt = 50L,
                localRevision = 2L,
            ),
        )

        val newRemote = book("new-id").copy(title = "Adopted Book", sha256 = sha)
        shaRepository(FakeCatalog { onPage -> onPage(listOf(newRemote)) }).refresh()
        assertEquals("new-id", db.bookDao().getByUrl(oldUrl)?.remoteUuid)

        // Subsequent refresh contains both old-id (different book) and new-id.
        val oldRemote = book("old-id").copy(
            title = "Different Book At Old Id",
            sha256 = "3030303030303030303030303030303030303030303030303030303030303030",
        )
        shaRepository(FakeCatalog { onPage -> onPage(listOf(oldRemote, newRemote)) }).refresh()

        val adopted = db.bookDao().getByUrl(oldUrl)!!
        assertEquals("new-id", adopted.remoteUuid)
        assertEquals("Adopted Book", adopted.title)
        assertEquals("file:///downloads/old-id.epub", adopted.localUri)
        assertEquals(0.45, db.readingProgressDao().get(oldUrl)?.totalProgression ?: 0.0, 1e-6)

        val oldIdOwners = db.bookDao().byRemoteUuids(listOf("old-id"))
        assertEquals(1, oldIdOwners.size)
        assertEquals("Different Book At Old Id", oldIdOwners.single().title)
        assertTrue(oldIdOwners.single().url != oldUrl)
    }
}
