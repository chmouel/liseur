package com.chmouel.liseur.ui.library

import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookMetadata
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.domain.MetadataSnapshot
import com.chmouel.liseur.domain.MetadataSource
import com.chmouel.liseur.readaloud.PausedReadAloud
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class BookDetailsViewModelTest {

    private lateinit var db: LiseurDatabase
    private val models = mutableListOf<BookDetailsViewModel>()

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LiseurDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    /** A test with the main dispatcher running on its own scheduler. */
    private fun scenario(body: suspend TestScope.() -> Unit) = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            body()
        } finally {
            // A collector still running would hand Room's IO-thread
            // emissions to Main while it is being reset. A timeout has
            // already cancelled this test, so the joins need to run
            // unprotected, and Main must be reset even if one throws.
            try {
                withContext(NonCancellable) {
                    models.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() }
                }
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    @Test
    fun showsTheResolvedSnapshotThenGoesWhenTheBookIsRemoved() = scenario {
        val url = "content://books/a.epub"
        db.bookDao().upsert(
            Book(
                url = url,
                title = "A",
                author = null,
                coverPath = null,
                source = null,
                addedAt = 1,
                lastOpenedAt = null,
                remotePageCount = 320,
            ),
        )
        db.bookMetadataDao().upsert(
            BookMetadata.of(url, MetadataSource.FILE, MetadataSnapshot(description = "From the file")),
        )
        val model = BookDetailsViewModel(
            bookDao = db.bookDao(),
            metadataDao = db.bookMetadataDao(),
            progressDao = db.readingProgressDao(),
            annotationDao = db.annotationDao(),
            identityDao = db.workIdentityDao(),
            remoteServerDao = db.remoteServerDao(),
            folderName = { null },
            inTransaction = { block -> db.withTransaction { block() } },
        ).also(models::add)
        val state = model.details(url)
        val collecting = launch { state.collect {} }

        val ready = state.first { it is BookDetailsUiState.Ready } as BookDetailsUiState.Ready
        assertEquals("From the file", ready.details.metadata.description)
        assertEquals(0, ready.details.annotations)
        // No catalog row yet, as after an upgrade: the server's count still shows.
        assertEquals(320, ready.details.metadata.pageCount)

        db.bookDao().deleteByUrls(listOf(url))
        assertEquals(BookDetailsUiState.Gone, state.first { it is BookDetailsUiState.Gone })
        collecting.cancel()
    }

    @Test
    fun displayLanguagesFollowFileMetadataAndFallBackToTheCatalog() = scenario {
        val url = "content://books/multilingual.epub"
        db.bookDao().upsert(Book(url = url, title = "A", author = null, coverPath = null,
            source = null, addedAt = 1, lastOpenedAt = null))
        val state = model().details(url)
        val collecting = launch { state.collect {} }
        suspend fun awaitLanguages(vararg expected: String) {
            state.first { it is BookDetailsUiState.Ready && it.details.displayLanguages == expected.toList() }
        }
        suspend fun write(source: MetadataSource, vararg tags: String) {
            db.bookMetadataDao().upsert(BookMetadata.of(url, source, MetadataSnapshot(languages = tags.toList())))
        }
        awaitLanguages()
        write(MetadataSource.CATALOG, "fre", "fr", "und", "zxx", "unknown", "qq")
        awaitLanguages("fr")
        write(MetadataSource.FILE, "eng_US", "en-us", "de", "ger", "mul")
        awaitLanguages("en-US", "de")
        write(MetadataSource.FILE, "und", "mis")
        awaitLanguages("fr")
        collecting.cancel()
    }

    @Test
    fun ratingAndReviewCanBeSetAndClearedIndependently() = scenario {
        val url = "content://books/ratings.epub"
        db.bookDao().upsert(Book(url = url, title = "A", author = null, coverPath = null,
            source = null, addedAt = 1, lastOpenedAt = null))
        val book = checkNotNull(db.bookDao().getByUrl(url))
        val model = model()
        val dao = db.bookEvaluationDao()
        model.setEvaluation(book, "review", "A note").join()
        assertNull(dao.get(url, "rating"))
        model.setEvaluation(book, "rating", "7").join()
        model.setEvaluation(book, "review", null).join()
        assertEquals("7", dao.get(url, "rating")?.value)
        assertNull(dao.get(url, "review")?.value)
        model.setEvaluation(book, "review", "Another note").join()
        model.setEvaluation(book, "rating", null).join()
        assertNull(dao.get(url, "rating")?.value)
        assertEquals("Another note", dao.get(url, "review")?.value)
    }

    @Test
    fun `stale editors cannot save to removed or replaced books`() = scenario {
        val url = "content://books/reused.epub"
        val synced = mutableListOf<String>()
        val model = model(synced)
        val seed = Book(url = url, title = "Original", author = "Author", coverPath = null,
            source = null, addedAt = 1, lastOpenedAt = null, workId = "original", fileModifiedAt = 1)
        val replacements: List<(Book) -> Book?> = listOf(
            { null },
            { it.copy(id = 0) },
            { it.copy(workId = "replacement") },
            { it.copy(fileModifiedAt = 2) },
            { it.copy(linkGeneration = it.linkGeneration + 1) },
        )
        for (replace in replacements) {
            db.bookDao().deleteByUrls(listOf(url))
            db.bookDao().upsert(seed)
            val original = db.bookDao().getByUrl(url)!!
            val replacement = replace(original)
            if (replacement == null || replacement.id == 0L) db.bookDao().deleteByUrls(listOf(url))
            replacement?.let { db.bookDao().upsert(it) }
            model.setEvaluation(original, "review", "Original book's private review").join()
            assertNull(db.bookEvaluationDao().get(url, "review"))
            assertEquals(emptyList<String>(), synced)
        }
    }

    @Test
    fun `evaluation saves use current display metadata and request sync after commit`() = scenario {
        val url = "content://books/a.epub"
        db.bookDao().upsert(Book(url = url, title = "Original", author = "Author", coverPath = null,
            source = null, addedAt = 1, lastOpenedAt = null))
        val original = db.bookDao().getByUrl(url)!!
        db.bookDao().upsert(original.copy(title = "Corrected title", author = "Corrected author", lastOpenedAt = 2))
        val synced = mutableListOf<String>()
        model(synced).setEvaluation(original, "review", "Private review").join()
        val saved = db.bookEvaluationDao().get(url, "review")!!
        assertEquals("Private review", saved.value)
        assertEquals("Corrected title", saved.title)
        assertEquals("Corrected author", saved.author)
        assertEquals(listOf(url), synced)
    }

    @Test
    fun pausedListeningExpiresWhenTheReaderMoves() = scenario {
        val url = "content://books/a.epub"
        db.bookDao().upsert(Book(url = url, title = "A", author = null, coverPath = null,
            source = null, addedAt = 1, lastOpenedAt = 1))
        val progress = db.readingProgressDao()
        progress.restoreBackupPosition(url, "first", 0.1, 1, 1)
        val place = checkNotNull(progress.get(url))
        val paused = PausedReadAloud(url, "sentence", "voice", "en", place.positionRevision, place.locatorJson)
        val state = model(paused = paused).details(url)
        val collecting = launch { state.collect {} }
        val ready = state.first { it is BookDetailsUiState.Ready } as BookDetailsUiState.Ready
        assertEquals(true, ready.details.pausedReadAloud)

        progress.restoreBackupPosition(url, "next", 0.2, 2, 2)
        val moved = state.first { it is BookDetailsUiState.Ready && it.details.progression == 0.2 } as BookDetailsUiState.Ready
        assertEquals(false, moved.details.pausedReadAloud)
        collecting.cancel()
    }

    private fun model(synced: MutableList<String> = mutableListOf(), paused: PausedReadAloud? = null) = BookDetailsViewModel(
        pausedListening = flowOf(paused),
        bookDao = db.bookDao(), metadataDao = db.bookMetadataDao(), progressDao = db.readingProgressDao(),
        annotationDao = db.annotationDao(), identityDao = db.workIdentityDao(), remoteServerDao = db.remoteServerDao(),
        folderName = { null }, inTransaction = { block -> db.withTransaction { block() } },
        evaluationDao = db.bookEvaluationDao(), requestSync = {
            check(!db.inTransaction())
            synced += it
        },
    ).also(models::add)
}
