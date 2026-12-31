package com.chmouel.liseur.data.library

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkManager
import androidx.work.await
import com.chmouel.liseur.AppContainer
import com.chmouel.liseur.companion.CodexBookRow
import com.chmouel.liseur.companion.RecapIdentity
import com.chmouel.liseur.companion.RecapUnit
import com.chmouel.liseur.companion.Recaps
import com.chmouel.liseur.data.DownloadWork
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.quotes.QuoteDatabase
import com.chmouel.liseur.data.quotes.QuoteRow
import com.chmouel.liseur.data.quotes.QuoteScanRow
import com.chmouel.liseur.data.remote.TransferProgress
import com.chmouel.liseur.reader.BookEditions
import com.chmouel.liseur.reader.EditionInventory
import com.chmouel.liseur.reader.EditionWorker
import com.chmouel.liseur.reader.editionDigest
import com.chmouel.liseur.translate.TranslationCacheDatabase
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.LocalizedString
import org.readium.r2.shared.publication.Manifest
import org.readium.r2.shared.publication.Metadata
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.resource.Resource
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class BookCacheTest {
    private fun initWorkManager(context: Context): WorkManager {
        if (!WorkManager.isInitialized()) {
            WorkManager.initialize(context, Configuration.Builder().setExecutor { it.run() }.build())
        }
        return WorkManager.getInstance(context)
    }

    private fun dummyPublication(): Publication = Publication(
        Manifest(metadata = Metadata(localizedTitle = LocalizedString("Book"))),
        object : Container<Resource> {
            override val entries: Set<Url> = emptySet()
            override fun get(url: Url): Resource? = null
            override fun close() = Unit
        },
    )

    private fun multilingualBook(context: Context, name: String = "cache-edition.epub"): File {
        val file = File(context.cacheDir, name)
        ZipOutputStream(file.outputStream()).use { zip ->
            fun add(path: String, text: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.encodeToByteArray())
                zip.closeEntry()
            }
            add("mimetype", "application/epub+zip")
            add(
                "META-INF/container.xml",
                """<container xmlns:r="http://www.idpf.org/2013/rendition">
                <rootfiles><rootfile full-path="book.opf" r:language="en"/>
                <rootfile full-path="liseur-fr-book.opf" r:language="fr"/></rootfiles></container>""",
            )
            add("book.opf", "<package/>")
            add("liseur-fr-book.opf", """<item href="liseur-fr-one.xhtml"/>""")
            add("one.xhtml", """<p id="one">Hello</p>""")
            add("liseur-fr-one.xhtml", """<p id="one">Bonjour</p>""")
            add(
                "liseur-renditions.xhtml",
                """<html><body><nav><ul><li><a href="one.xhtml"/></li>
                <li><a href="liseur-fr-one.xhtml"/></li></ul></nav></body></html>""",
            )
        }
        return file
    }

    private suspend fun seedBook(app: AppContainer, url: String = "remote:book", uuid: String = "download"): Pair<Book, File> {
        val file = app.bookDownloads.fileFor(uuid).apply {
            parentFile?.mkdirs()
            writeText("Book")
        }
        val dao = app.database.bookDao()
        dao.upsert(
            Book(
                url = url, title = "Book", author = null, coverPath = null, source = null,
                addedAt = 1L, lastOpenedAt = null, remoteUuid = uuid, downloadedAt = 1L,
                localUri = app.bookDownloads.localUriFor(uuid),
            ),
        )
        return checkNotNull(dao.getByUrl(url)) to file
    }

    @Test
    fun `a download cannot silently remove translated editions`() {
        val editions = EditionInventory("key", "en", setOf("fr"), emptySet(), "revision", 200, 0, 5)
        val items = setOf(BookCacheItem.Pages, BookCacheItem.Download, BookCacheItem.Editions)
        val cache = BookCache(items, editions, null)
        assertFalse(cache.canClear(emptySet()))
        assertFalse(cache.canClear(setOf(BookCacheItem.Recaps)))
        assertFalse(cache.canClear(setOf(BookCacheItem.Download)))
        assertTrue(cache.canClear(setOf(BookCacheItem.Download, BookCacheItem.Editions)))
        assertTrue(cache.canClear(setOf(BookCacheItem.Pages)))
        assertTrue(cache.canClear(setOf(BookCacheItem.Editions)))
        assertTrue(cache.copy(editions = null).canClear(setOf(BookCacheItem.Download)))
    }

    @Test
    fun `a cache clear respects the current copy and leaves other cached items available`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        initWorkManager(context)
        val app = AppContainer(context)
        val (book, file) = seedBook(app)
        try {
            val dao = app.database.bookDao()
            val recaps = app.companionStore.forBook(book.url, "sha")
            val identity = RecapIdentity("sha", "server", "model", Recaps.FORMAT)
            recaps.saveRecap(identity, RecapUnit(0, "k0"), "story", recaps.ticket())
            val cache = app.bookCaches.inspect(book, true)
            assertEquals(setOf(BookCacheItem.Download, BookCacheItem.Recaps), cache.items)
            assertFalse(BookCacheItem.Download in app.bookCaches.inspect(book, false).items)
            assertFalse(BookCacheItem.Download in app.bookCaches.inspect(book.copy(localUri = "content://folder/file"), true).items)

            dao.upsert(book.copy(downloadedAt = 2L))
            val removeDownload = setOf(BookCacheItem.Download)
            val stale = runCatching { app.bookCaches.clear(book, cache, removeDownload) }
            assertTrue(stale.exceptionOrNull() is IllegalStateException)
            assertTrue(file.exists())
            val fresh = checkNotNull(dao.getByUrl(book.url))
            app.bookCaches.clear(fresh, app.bookCaches.inspect(fresh, true), removeDownload)
            assertFalse(file.exists())
            val remote = checkNotNull(dao.getByUrl(book.url))
            assertEquals(DownloadState.REMOTE, remote.downloadState)
            val remaining = app.bookCaches.inspect(remote, false)
            assertEquals(setOf(BookCacheItem.Recaps), remaining.items)
            app.bookCaches.clear(remote, remaining, remaining.items)
            assertTrue(app.bookCaches.inspect(remote, false).items.isEmpty())
        } finally {
            app.applicationScope.cancel()
            file.delete()
        }
    }

    @Test
    fun `clearing refuses when any OpenBookHandle is open including original, server edition, or audiobook session`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        initWorkManager(context)
        val app = AppContainer(context)
        val (book, file) = seedBook(app, url = "remote:open-book", uuid = "open-book")
        try {
            val edition = BookEditions.forBook(context, book, app)
            edition.serverFile.parentFile!!.mkdirs()
            val serverEpub = multilingualBook(context, "open-server.epub")
            edition.install(serverEpub, serverEpub.inputStream().editionDigest())
            val audioDir = app.audioStorage.files.directory("alice", book.url).resolve("snap")
            app.audioStorage.files.save(audioDir, { true }) { it.resolve("0").writeText("audio") }

            val cache = app.bookCaches.inspect(book, true)
            assertEquals(setOf(BookCacheItem.Download, BookCacheItem.Editions, BookCacheItem.Audiobooks), cache.items)
            // Read-only inspect must not eagerly create translations.db even when editions exist.
            assertFalse(context.getDatabasePath(TranslationCacheDatabase.NAME).exists())

            // Open an original/server-edition handle (localEdition = false).
            val reader = checkNotNull(app.openBookHandles.open(book.url, { true }) { dummyPublication() })
            try {
                for (selection in listOf(
                    setOf(BookCacheItem.Download, BookCacheItem.Editions, BookCacheItem.Audiobooks),
                    setOf(BookCacheItem.Editions),
                    setOf(BookCacheItem.Audiobooks),
                )) {
                    val result = runCatching { app.bookCaches.clear(book, cache, selection) }
                    assertTrue("Expected refusal for $selection", result.exceptionOrNull() is IllegalStateException)
                }
                assertTrue(file.exists())
                assertTrue(edition.serverFile.exists())
                assertTrue(app.audioStorage.files.hasBook(book.url))

                // Detach reader while an audiobook session still holds the handle.
                val audioSession = checkNotNull(app.openBookHandles.acquire(book.url))
                app.openBookHandles.detach(book.url)
                reader.release()
                try {
                    val detached = runCatching {
                        app.bookCaches.clear(book, cache, setOf(BookCacheItem.Audiobooks))
                    }
                    assertTrue(detached.exceptionOrNull() is IllegalStateException)
                    assertTrue(app.audioStorage.files.hasBook(book.url))
                } finally {
                    audioSession.release()
                }
            } catch (e: Throwable) {
                runCatching { reader.release() }
                throw e
            }

            // Once all handles are closed, clearing succeeds.
            app.bookCaches.clear(book, cache, setOf(BookCacheItem.Download, BookCacheItem.Editions, BookCacheItem.Audiobooks))
            assertFalse(file.exists())
            assertFalse(edition.serverFile.exists())
            assertFalse(app.audioStorage.files.hasBook(book.url))
        } finally {
            BookEditions.forget(context, listOf(book.url))
            app.audioStorage.files.forgetBooks(listOf(book.url))
            app.applicationScope.cancel()
            file.delete()
        }
    }

    @Test
    fun `clearing download succeeds when an orphaned done kept_translations row remains after remove copy and redownload`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        initWorkManager(context)
        val app = AppContainer(context)
        val (book, file) = seedBook(app, url = "remote:orphan", uuid = "orphan")
        try {
            val edition = BookEditions.forBook(context, book, app)
            edition.localFile.parentFile!!.mkdirs()
            edition.installLocal(multilingualBook(context, "orphan-local.epub"), "fr", file.inputStream().editionDigest())
            val kept = app.savedTranslations.begin(book.url, "en", "fr", "identity", 1)
            app.savedTranslations.saveBlock(book.url, kept.generation, "block-0", "Bonjour", 1)
            app.savedTranslations.complete(book.url, kept.generation)

            // Simulate RemoveCopy + re-download in the same session: local edition files are gone,
            // while the completed kept_translations row still exists.
            app.bookDownloads.removeDownload(book)
            file.writeText("Book v2")
            app.database.bookDao().upsert(
                book.copy(
                    downloadState = DownloadState.DOWNLOADED,
                    localUri = app.bookDownloads.localUriFor("orphan"),
                    downloadedAt = 2L,
                ),
            )
            val redownloaded = checkNotNull(app.database.bookDao().getByUrl(book.url))
            assertNull(BookEditions.inventory(context, redownloaded))
            assertEquals("done", app.savedTranslations.getKept(book.url)?.state)

            val cache = app.bookCaches.inspect(redownloaded, true)
            assertEquals(setOf(BookCacheItem.Download), cache.items)
            assertNull(cache.editions)
            assertNull(cache.generation)

            app.bookCaches.clear(redownloaded, cache, setOf(BookCacheItem.Download))
            assertFalse(file.exists())
            assertEquals(DownloadState.REMOTE, checkNotNull(app.database.bookDao().getByUrl(book.url)).downloadState)
            assertNull(app.savedTranslations.getKept(book.url))
        } finally {
            BookEditions.forget(context, listOf(book.url))
            app.applicationScope.cancel()
            file.delete()
        }
    }

    @Test
    fun `inspect and clear cover Pages, Audiobooks, Scans, and Editions alone and with Download`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        initWorkManager(context)
        val app = AppContainer(context)
        val (book, file) = seedBook(app, url = "remote:full", uuid = "full")
        val quoteDb = Room.databaseBuilder(context, QuoteDatabase::class.java, QuoteDatabase.NAME)
            .allowMainThreadQueries()
            .build()
        try {
            // Seed Pages
            val pages = app.pageTranslations(book.url)
            pages.put("k1", "Bonjour", pages.get("k1").stamp)

            // Seed Audiobooks
            val audioDir = app.audioStorage.files.directory("alice", book.url).resolve("snap")
            app.audioStorage.files.save(audioDir, { true }) { it.resolve("0").writeText("audio") }

            // Seed Scans (companion codex index + Home quotes)
            app.companionStore.codex.prepare(CodexBookRow(book.url, "id", 1))
            quoteDb.quotes().replace(
                QuoteScanRow(book.url, 0.5, 1, usable = true, scannedAt = 1L),
                listOf(QuoteRow(book.url, 0, "A memorable line.", "{}", 0.1, "Ch 1", 1.0)),
            )
            quoteDb.close()

            // Seed Editions (server + local + kept_translations)
            val edition = BookEditions.forBook(context, book, app)
            edition.serverFile.parentFile!!.mkdirs()
            val serverEpub = multilingualBook(context, "full-server.epub")
            edition.install(serverEpub, serverEpub.inputStream().editionDigest())
            edition.installLocal(multilingualBook(context, "full-local.epub"), "fr", file.inputStream().editionDigest())
            val kept = app.savedTranslations.begin(book.url, "en", "fr", "identity", 1)
            app.savedTranslations.saveBlock(book.url, kept.generation, "block-0", "Bonjour", 1)
            app.savedTranslations.complete(book.url, kept.generation)

            val all = app.bookCaches.inspect(book, true)
            assertEquals(
                setOf(
                    BookCacheItem.Pages,
                    BookCacheItem.Audiobooks,
                    BookCacheItem.Scans,
                    BookCacheItem.Editions,
                    BookCacheItem.Download,
                ),
                all.items,
            )
            assertEquals(kept.generation, all.generation)

            // Clear Pages alone.
            app.bookCaches.clear(book, all, setOf(BookCacheItem.Pages))
            assertFalse(app.hasBookTranslations(book.url))
            assertEquals(
                setOf(BookCacheItem.Audiobooks, BookCacheItem.Scans, BookCacheItem.Editions, BookCacheItem.Download),
                app.bookCaches.inspect(book, true).items,
            )

            // Clear Audiobooks alone.
            app.bookCaches.clear(book, app.bookCaches.inspect(book, true), setOf(BookCacheItem.Audiobooks))
            assertFalse(app.audioStorage.files.hasBook(book.url))

            // Clear Scans alone -> clears both companion index and Home quotes.
            assertTrue(app.companionStore.hasIndex(book.url))
            assertTrue(app.hasBookQuotes(book.url))
            app.bookCaches.clear(book, app.bookCaches.inspect(book, true), setOf(BookCacheItem.Scans))
            assertFalse(app.companionStore.hasIndex(book.url))
            assertFalse(app.hasBookQuotes(book.url))

            // Clear Editions alone -> keeps Download file intact and removes kept_translations row.
            app.bookCaches.clear(book, app.bookCaches.inspect(book, true), setOf(BookCacheItem.Editions))
            assertNull(BookEditions.inventory(context, book))
            assertNull(app.savedTranslations.getKept(book.url))
            assertTrue(file.exists())

            // Re-install edition and clear Editions + Download together.
            val serverAgain = multilingualBook(context, "full-server-2.epub")
            BookEditions.forBook(context, book, app).install(serverAgain, serverAgain.inputStream().editionDigest())
            val both = app.bookCaches.inspect(book, true)
            assertEquals(setOf(BookCacheItem.Editions, BookCacheItem.Download), both.items)
            app.bookCaches.clear(book, both, setOf(BookCacheItem.Editions, BookCacheItem.Download))
            assertNull(BookEditions.inventory(context, book))
            assertFalse(file.exists())
            assertEquals(DownloadState.REMOTE, checkNotNull(app.database.bookDao().getByUrl(book.url)).downloadState)
            assertTrue(app.bookCaches.inspect(checkNotNull(app.database.bookDao().getByUrl(book.url)), false).items.isEmpty())
        } finally {
            runCatching { quoteDb.close() }
            BookEditions.forget(context, listOf(book.url))
            app.audioStorage.files.forgetBooks(listOf(book.url))
            app.applicationScope.cancel()
            file.delete()
        }
    }

    @Test
    fun `WorkManager guards block book and audio clears independently`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val workManager = initWorkManager(context)
        val app = AppContainer(context)
        val (book, file) = seedBook(app, url = "remote:transfer", uuid = "transfer")
        val bookWork = DownloadWork(book.url, accountHash = "acc")
        val audioWork = DownloadWork(book.url, audio = "rec-key")
        try {
            val audioDir = app.audioStorage.files.directory("alice", book.url).resolve("snap")
            app.audioStorage.files.save(audioDir, { true }) { it.resolve("0").writeText("audio") }

            // Active book download blocks Download clear, but allows Audiobooks clear.
            workManager.enqueueUniqueWork(
                bookWork.name,
                ExistingWorkPolicy.REPLACE,
                bookWork.request(paused = TransferProgress(0, 100)),
            ).await()
            val cacheWithBookWork = app.bookCaches.inspect(book, true)
            assertTrue(
                runCatching { app.bookCaches.clear(book, cacheWithBookWork, setOf(BookCacheItem.Download)) }
                    .exceptionOrNull() is IllegalStateException,
            )
            assertTrue(file.exists())
            app.bookCaches.clear(book, cacheWithBookWork, setOf(BookCacheItem.Audiobooks))
            assertFalse(app.audioStorage.files.hasBook(book.url))
            workManager.cancelUniqueWork(bookWork.name).await()

            // Active audio download blocks Audiobooks clear, but allows Download clear.
            app.audioStorage.files.save(audioDir, { true }) { it.resolve("0").writeText("audio") }
            workManager.enqueueUniqueWork(
                audioWork.name,
                ExistingWorkPolicy.REPLACE,
                audioWork.request(paused = TransferProgress(0, 100)),
            ).await()
            val cacheWithAudioWork = app.bookCaches.inspect(book, true)
            assertTrue(
                runCatching { app.bookCaches.clear(book, cacheWithAudioWork, setOf(BookCacheItem.Audiobooks)) }
                    .exceptionOrNull() is IllegalStateException,
            )
            assertTrue(app.audioStorage.files.hasBook(book.url))
            app.bookCaches.clear(book, cacheWithAudioWork, setOf(BookCacheItem.Download))
            assertFalse(file.exists())
            assertTrue(app.audioStorage.files.hasBook(book.url))
        } finally {
            workManager.cancelUniqueWork(bookWork.name).await()
            workManager.cancelUniqueWork(audioWork.name).await()
            app.audioStorage.files.forgetBooks(listOf(book.url))
            app.applicationScope.cancel()
            file.delete()
        }
    }

    @Test
    fun `active edition download blocks clearing editions until finished`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val workManager = initWorkManager(context)
        val app = AppContainer(context)
        val (book, file) = seedBook(app, url = "remote:edition-work", uuid = "edition-work")
        val edition = BookEditions.forBook(context, book, app)
        try {
            val serverEpub = multilingualBook(context, "edition-work-server.epub")
            edition.serverFile.parentFile?.mkdirs()
            edition.install(serverEpub, serverEpub.inputStream().editionDigest())
            EditionWorker.schedule(context, edition, polling = true).await()

            val inspected = app.bookCaches.inspect(book, true)
            assertTrue(BookCacheItem.Editions in inspected.items)
            assertTrue(
                runCatching { app.bookCaches.clear(book, inspected, setOf(BookCacheItem.Editions)) }
                    .exceptionOrNull() is IllegalStateException,
            )
            assertNotNull(BookEditions.inventory(context, book))

            workManager.cancelUniqueWork(edition.workName).await()
            app.bookCaches.clear(book, inspected, setOf(BookCacheItem.Editions))
            assertNull(BookEditions.inventory(context, book))
        } finally {
            workManager.cancelUniqueWork(edition.workName).await()
            BookEditions.forget(context, listOf(book.url))
            app.applicationScope.cancel()
            file.delete()
        }
    }
}
