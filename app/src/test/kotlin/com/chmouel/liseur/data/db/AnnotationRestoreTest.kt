package com.chmouel.liseur.data.db

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Restoring marks from a saved file.
 *
 * The claim being checked is that restoring is safe to do twice, and
 * safe to do from a file older than what is on the device: nothing is
 * overwritten, so a note rewritten since the backup was made survives
 * being restored over.
 */
@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class AnnotationRestoreTest {

    private lateinit var db: LiseurDatabase
    private lateinit var dao: BookAnnotationDao

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LiseurDatabase::class.java,
        ).build()
        dao = db.annotationDao()
    }

    @After
    fun close() = db.close()

    private fun mark(id: String, note: String? = null, book: String = "book") = BookAnnotation(
        id = id,
        bookId = book,
        kind = "HIGHLIGHT",
        locatorJson = "{}",
        note = note,
        createdAt = 1,
    )

    @Test
    fun `library notes include highlights and removed books but omit bookmarks`() = runTest {
        db.bookDao().upsert(Book(url = "known", title = "Known", author = "Author", coverPath = null,
            source = null, addedAt = 1, lastOpenedAt = null))
        dao.upsert(mark("highlight", book = "known").copy(text = "A passage", createdAt = 1))
        dao.upsert(mark("note", note = "A note", book = "removed").copy(createdAt = 2))
        dao.upsert(mark("bookmark", book = "known").copy(kind = "BOOKMARK", createdAt = 3))

        val notes = dao.observeLibraryNotes().first()

        assertEquals(listOf("note", "highlight"), notes.map { it.id })
        assertEquals(null, notes.first().title)
        assertEquals("Known", notes.last().title)
        assertEquals("Author", notes.last().author)
    }

    @Test
    fun `library notes flow emits complete lists while rows change`() = runTest {
        dao.insertMissing(listOf(mark("a"), mark("b")))
        val snapshots = mutableListOf<List<String>>()

        dao.observeLibraryNotes()
            .onEach { notes ->
                snapshots += notes.map { it.id }
                if (snapshots.size == 1) {
                    db.withTransaction {
                        dao.deleteById("a")
                        dao.upsert(mark("c"))
                    }
                }
            }
            .take(2)
            .collect()

        assertEquals(listOf(listOf("a", "b"), listOf("b", "c")), snapshots)
    }

    @Test
    fun `editing a deleted annotation does not recreate it`() = runTest {
        dao.upsert(mark("a", note = "original"))
        dao.deleteById("a")

        val bookId = dao.editOrDelete("a") { it.copy(note = "changed") }

        assertEquals(null, bookId)
        assertEquals(null, dao.byId("a"))
    }

    @Test
    fun `restoring brings in what is missing`() = runTest {
        val added = dao.insertMissing(listOf(mark("a"), mark("b")))

        assertEquals(2, added.count { it != -1L })
        assertEquals(2, dao.count("book"))
    }

    @Test
    fun `restoring the same file twice adds nothing the second time`() = runTest {
        dao.insertMissing(listOf(mark("a"), mark("b")))

        val again = dao.insertMissing(listOf(mark("a"), mark("b")))

        assertEquals(0, again.count { it != -1L })
        assertEquals(2, dao.count("book"))
    }

    @Test
    fun `a note rewritten since the backup is not undone by restoring it`() = runTest {
        dao.upsert(mark("a", note = "what I think now"))

        dao.insertMissing(listOf(mark("a", note = "what I thought then")))

        assertEquals("what I think now", dao.all().single().note)
    }

    @Test
    fun `a partly familiar file brings in only the new`() = runTest {
        dao.insertMissing(listOf(mark("a")))

        val added = dao.insertMissing(listOf(mark("a"), mark("b"), mark("c")))

        assertEquals(2, added.count { it != -1L })
        assertEquals(3, dao.count("book"))
    }

    @Test
    fun `marks land on the book they were restored against`() = runTest {
        dao.insertMissing(listOf(mark("a", book = "one"), mark("b", book = "two")))

        assertEquals(1, dao.count("one"))
        assertEquals(1, dao.count("two"))
    }
}
