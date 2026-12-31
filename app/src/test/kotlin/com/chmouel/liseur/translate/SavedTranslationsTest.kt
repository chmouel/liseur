package com.chmouel.liseur.translate

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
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
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class SavedTranslationsTest {
    private lateinit var db: TranslationCacheDatabase
    private val library = mutableSetOf(BOOK, OTHER)
    private var clock = 1_000L

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TranslationCacheDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun close() = db.close()

    // A book whose presence is asked waits here: what the queue does after it waits too.
    private var held: CompletableDeferred<Unit>? = null

    private fun saved(
        maxSentences: Int = 100,
        maxCharacters: Long = 1_000_000,
    ) = SavedTranslations(
        database = db,
        present = { urls ->
            if (HELD in urls) held?.await()
            urls.filter { it in library }
        },
        now = { clock++ },
        maxSentences = maxSentences,
        maxCharacters = maxCharacters,
    )

    private suspend fun PageTranslationCache.keep(key: String, value: String) = put(key, value, get(key).stamp)

    private suspend fun preview(store: SavedTranslations, total: Int = 1, cached: Int = 1, failed: Int = 0) =
        WholeBookPreview(
            BOOK, "Book", null, "fr", "identity", total, cached, failed, 0, null, null, "fingerprint",
            retentionStamp = store.retentionStamp(BOOK),
            evictionRevision = store.evictionRevision(),
        )

    @Test
    fun localReconstructionDoesNotAuthorizeAutomaticRequestsAfterRestart() = runTest {
        val store = saved()
        val run = store.begin(BOOK, null, "fr", "identity", 1, preview(store).copy(missing = 0))
        store.saveBlock(BOOK, run.generation, "one", "un", 1)
        store.begin(OTHER, null, "fr", "identity", 1)
        val restarted = saved()
        restarted.reconcileRunning(emptySet())
        assertEquals(false, resumable(restarted.getKept(BOOK)?.reason))
        assertTrue(resumable(restarted.getKept(OTHER)?.reason))
        assertEquals("un", restarted.block(BOOK, "one", true))
        val next = restarted.begin(BOOK, null, "fr", "identity", 1, preview(restarted).copy(missing = 0))
        restarted.pause(BOOK, next.generation, "service:503:5000")
        assertEquals(5000L, retryDeadline(restarted.getKept(BOOK)?.reason))
        assertEquals(false, resumable(restarted.getKept(BOOK)?.reason, Long.MAX_VALUE))
    }

    @Test
    fun staleReasonAndMissingSnapshotsKeepThePausedJob() = runTest {
        val store = saved()
        val run = store.begin(BOOK, null, "fr", "identity", 1)
        store.pause(BOOK, run.generation, "network")
        val old = preview(store)
        store.requireCheck()
        assertTrue(runCatching { store.begin(BOOK, null, "fr", "identity", 1, old) }.exceptionOrNull() is StaleEstimate)
        assertEquals(KeptWriteResult.INVALIDATED, store.pauseBeforeBegin(old, "interrupted"))
        val missing = preview(store).copy(cachedKeys = setOf("evicted"), missing = 0)
        assertTrue(runCatching { store.begin(BOOK, null, "fr", "identity", 1, missing) }.exceptionOrNull() is StaleEstimate)
        assertEquals(run.generation, store.getKept(BOOK)?.generation)
        assertEquals("settings_changed", store.getKept(BOOK)?.reason)
    }

    @Test
    fun onlyConfirmedProviderChangesBypassRetryDeadlines() = runTest {
        val store = saved()
        val remote = "v1\u0000prompt\u0000server\u0000server-a\u0000model"
        val device = "v1\u0000prompt\u0000mlkit"
        val first = store.begin(BOOK, null, "fr", remote, 1)
        store.pause(BOOK, first.generation, "rate_limited:429:5000")
        store.requireCheck()
        val replacement = preview(store).copy(identity = device, replacesPaused = true)
        suspend fun tryBegin(p: WholeBookPreview) = store.begin(BOOK, null, "fr", p.identity, 1, p)
        assertTrue(runCatching { tryBegin(replacement) }.exceptionOrNull() is RetryPending)
        val approved = replacement.copy(replacementConfirmed = true)
        assertTrue(runCatching { tryBegin(approved.copy(identity = remote + "2")) }.exceptionOrNull() is RetryPending)
        val anotherServer = approved.copy(identity = remote.replace("server-a", "server-b"))
        assertTrue(runCatching { tryBegin(anotherServer) }.exceptionOrNull() is RetryPending)
        assertEquals(device, tryBegin(approved).identity)
    }

    @Test
    fun `startup pause preserves progress and disables automatic resume`() = runTest {
        val store = saved()
        val run = store.begin(BOOK, null, "fr", "identity", 2)
        store.saveBlock(BOOK, run.generation, "one", "un", 1)
        store.pause(BOOK, run.generation, "network")
        val approved = preview(store, total = 2).copy(resumed = true)

        assertEquals(KeptWriteResult.SAVED, store.pauseBeforeBegin(approved, "paused"))
        val paused = store.getKept(BOOK)!!
        assertEquals("paused", paused.reason)
        assertTrue(paused.generation > run.generation)
        assertEquals(1, paused.done)
        assertEquals(false, resumable(paused.reason))
        assertEquals("un", store.block(BOOK, "one", true))
        assertEquals(KeptWriteResult.INVALIDATED, store.pauseBeforeBegin(approved, "interrupted"))
        assertEquals("paused", store.getKept(BOOK)?.reason)
        try {
            store.begin(BOOK, null, "fr", "identity", 2, preview = approved)
            error("Explicitly paused startup resumed")
        } catch (_: kotlinx.coroutines.CancellationException) {
            assertEquals("paused", store.getKept(BOOK)?.reason)
        }
    }

    @Test
    fun `a changed key or server holds only jobs that would resume by themselves`() = runTest {
        val store = saved()
        val reasons = mapOf(
            "network" to "settings_changed",
            "rate_limited:429:${Long.MAX_VALUE - 1}" to "settings_changed:${Long.MAX_VALUE - 1}",
            "service:503" to "settings_changed",
            "paused" to "paused",
            "rate_limited:402" to "rate_limited:402",
        )
        for ((reason, expected) in reasons) {
            val run = store.begin(BOOK, null, "fr", "identity", 1)
            store.pause(BOOK, run.generation, reason)
            store.requireCheck()
            assertEquals(reason, expected, store.getKept(BOOK)?.reason)
        }
        val running = store.begin(BOOK, null, "fr", "identity", 1)
        store.requireCheck()
        assertEquals("running", store.getKept(BOOK)?.state)
        assertEquals(running.generation, store.getKept(BOOK)?.generation)
    }

    @Test
    fun `startup pause cannot recreate deleted records or pause a replacement generation`() = runTest {
        val store = saved()
        val run = store.begin(BOOK, null, "fr", "identity", 1)
        store.pause(BOOK, run.generation, "interrupted")
        val approved = preview(store).copy(resumed = true)
        store.remove(BOOK)
        assertEquals(KeptWriteResult.INVALIDATED, store.pauseBeforeBegin(approved, "paused"))
        assertNull(store.getKept(BOOK))

        val replacement = store.begin(BOOK, null, "fr", "identity", 1)
        assertEquals(KeptWriteResult.INVALIDATED, store.pauseBeforeBegin(approved, "paused"))
        store.pause(BOOK, replacement.generation, "network")
        assertEquals(KeptWriteResult.INVALIDATED, store.pauseBeforeBegin(approved, "paused"))
        assertEquals("network", store.getKept(BOOK)?.reason)
    }

    @Test
    fun `startup pause refuses running and completed records even with matching stamp`() = runTest {
        val store = saved()
        val run = store.begin(BOOK, null, "fr", "identity", 0)
        val approved = preview(store, total = 0, cached = 0)
        assertEquals(KeptWriteResult.INVALIDATED, store.pauseBeforeBegin(approved, "paused"))
        store.complete(BOOK, run.generation)
        assertEquals(KeptWriteResult.INVALIDATED, store.pauseBeforeBegin(approved, "paused"))
        assertEquals("done", store.getKept(BOOK)?.state)
    }

    @Test
    fun `a resume only goes on while the very pause it was asked from is there`(): Unit = runTest {
        val store = saved()
        val first = store.begin(BOOK, null, "fr", "identity", 1)
        store.pause(BOOK, first.generation, "network")
        val resumed = preview(store, cached = 0).copy(resumed = true)
        store.remove(BOOK)
        try {
            store.begin(BOOK, null, "fr", "identity", 1, preview = resumed)
            error("Deleted translation resumed")
        } catch (_: kotlin.coroutines.cancellation.CancellationException) {
            assertNull(store.getKept(BOOK))
        }

        val again = store.begin(BOOK, null, "fr", "identity", 1)
        store.pause(BOOK, again.generation, "network")
        val approved = preview(store, cached = 0).copy(resumed = true)
        assertEquals("running", store.begin(BOOK, null, "fr", "identity", 1, preview = approved).state)
    }

    @Test
    fun `approval snapshots only matching page answers through eviction clear and resume`() = runTest {
        val store = saved(maxSentences = 2)
        val page = store.forBook(BOOK)
        page.keep("one", "un")
        page.keep("other", "autre")
        val keys = mutableSetOf<String>()
        val requested = listOf("one", "two", "one")
        assertEquals(listOf("un", null, "un"), store.blocks(BOOK, requested, false, keys))
        val approved = preview(store, total = 3, cached = 2).copy(cachedKeys = keys)
        val run = store.begin(BOOK, null, "fr", "identity", 3, approved)
        page.keep("next", "suivant")
        assertNull(page.get("one").translation)
        assertEquals("un", store.block(BOOK, "one", true))
        store.pause(BOOK, run.generation, "interrupted")
        store.clearBook(BOOK)
        val restarted = saved()
        restarted.begin(BOOK, null, "fr", "identity", 3,
            preview(restarted, total = 3).copy(resumed = true))
        assertEquals("un", restarted.block(BOOK, "one", true))
        assertNull(restarted.block(BOOK, "other", true))
        assertNull(restarted.block(BOOK, "two", true))
    }

    @Test
    fun `incompatible previews need explicit approval to replace a paused generation`() = runTest {
        val store = saved()
        val first = preview(store).copy(configuration = "model", archive = "archive")
        val run = store.begin(BOOK, null, "fr", "identity", 2, first)
        store.saveBlock(BOOK, run.generation, "one", "un", 1)
        store.pause(BOOK, run.generation, "paused")
        val next = first.copy(retentionStamp = store.retentionStamp(BOOK), replacesPaused = true)
        val spanish = next.copy(target = "es")
        for (replacement in listOf(spanish, next.copy(configuration = "new model"), next.copy(archive = "new file"))) {
            val failure = runCatching {
                store.begin(BOOK, null, replacement.target, "identity", 2, replacement)
            }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
            assertEquals(run.generation, store.getKept(BOOK)?.generation)
            assertEquals("un", store.block(BOOK, "one", true))
        }
        val approved = spanish.copy(replacementConfirmed = true)
        val replacement = store.begin(BOOK, null, "es", "identity", 2, approved)
        assertEquals("es", replacement.target)
        assertNull(store.block(BOOK, "one", true))
        store.saveBlock(BOOK, replacement.generation, "one", "uno", 1)
        store.pause(BOOK, replacement.generation, "paused")
        assertTrue(runCatching { store.begin(BOOK, null, "es", "identity", 2, approved) }.isFailure)
        assertEquals(replacement.generation, store.getKept(BOOK)?.generation)
    }

    @Test
    fun `a stale confirmation cannot delete a replacement job`() = runTest {
        val store = saved()
        val old = store.begin(BOOK, "en", "fr", "identity", 2)
        val current = store.begin(BOOK, "en", "es", "other", 2)
        store.saveBlock(BOOK, current.generation, "one", "uno", 1)
        store.remove(BOOK, old.generation)
        assertEquals(current.generation, store.getKept(BOOK)?.generation)
        assertEquals("uno", store.block(BOOK, "one", true))
    }

    @Test
    fun `clearing migrated answers requires opting in and leaves edition checkpoints intact`() = runTest {
        val store = saved()
        db.sentences().put(TranslatedSentence(BOOK, "legacy", "ancien", 0, retained = true))
        val job = store.begin(OTHER, "en", "fr", "identity", 2)
        store.saveBlock(OTHER, job.generation, "one", "un", 1)
        store.clear()
        assertEquals("ancien", db.sentences().find(BOOK, "legacy"))
        assertEquals(1, store.stats.first().keptSentences)
        store.clear(includeRetained = true)
        assertNull(db.sentences().find(BOOK, "legacy"))
        assertEquals(0, store.stats.first().keptSentences)
        assertEquals("un", store.block(OTHER, "one", true))
    }

    @Test
    fun `clearing page translations keeps edition checkpoints until the job is cancelled`() = runTest {
        val store = saved()
        val job = store.begin(BOOK, "en", "fr", "identity", 2)
        store.saveBlock(BOOK, job.generation, "one", "un", 1)
        store.clearBook(BOOK)
        store.clear()
        assertEquals("un", store.block(BOOK, "one", true))
        assertNull(store.forBook(BOOK).get("one").translation)
        val keys = listOf("one", "two", "one")
        assertEquals(listOf("un", null, "un"), store.blocks(BOOK, keys, reuse = true))
        assertEquals(listOf(null, null, null), store.blocks(BOOK, keys, reuse = false))
        store.remove(BOOK)
        assertNull(store.block(BOOK, "one", true))
        assertEquals(KeptWriteResult.INVALIDATED, store.saveBlock(BOOK, job.generation, "one", "late", 1))
    }

    @Test
    fun `a book opened again finds what it translated`() = runTest {
        val store = saved()
        store.forBook(BOOK).keep("one", "un")

        assertEquals("un", store.forBook(BOOK).get("one").translation)
        assertNull(store.forBook(OTHER).get("one").translation)
        assertEquals(1, store.stats.first().sentences)
    }

    @Test
    fun `a reply asked before a clear is not kept after it`() = runTest {
        val store = saved()
        val book = store.forBook(BOOK)
        val asked = book.get("one")

        store.clear()
        book.put("one", "un", asked.stamp)

        assertNull(book.get("one").translation)
        book.keep("two", "deux")
        assertEquals("deux", book.get("two").translation)
    }

    @Test
    fun `a removed book's sentences go and its open handle keeps nothing more`() = runTest {
        val store = saved()
        val book = store.forBook(BOOK)
        book.keep("one", "un")
        store.forBook(OTHER).keep("one", "un")

        library -= BOOK
        store.sweep()

        assertNull(book.get("one").translation)
        book.keep("two", "deux")
        assertNull(book.get("two").translation)
        assertEquals("un", store.forBook(OTHER).get("one").translation)

        // Added back, it is a new opening and keeps again.
        library += BOOK
        store.forBook(BOOK).keep("two", "deux")
        assertEquals("deux", store.forBook(BOOK).get("two").translation)
    }

    @Test
    fun `a book removed during its first translation keeps nothing`() = runTest {
        val store = saved()
        val book = store.forBook(BOOK)
        val asked = book.get("one")

        library -= BOOK
        store.sweep()
        book.put("one", "un", asked.stamp)

        assertEquals(0, store.stats.first().sentences)
    }

    @Test
    fun `a handle made after its book was swept away keeps nothing`() = runTest {
        val store = saved()
        library -= BOOK
        store.sweep()

        val late = store.forBook(BOOK)
        late.keep("one", "un")

        assertEquals(0, store.stats.first().sentences)
    }

    @Test
    fun `a book brought back after its removal saves again through later sweeps`() = runTest {
        val store = saved()
        store.forBook(BOOK).keep("one", "un")
        library -= BOOK
        store.sweep()

        library += BOOK
        val back = store.forBook(BOOK)
        store.sweep()
        back.keep("two", "deux")

        assertEquals("deux", back.get("two").translation)
        assertNull(back.get("one").translation)
    }

    @Test
    fun `a sweep while the book is still there keeps it`() = runTest {
        val store = saved()
        val book = store.forBook(BOOK)
        book.keep("one", "un")

        // As when a removal's transaction has not committed, or rolled back.
        store.sweep()

        assertEquals("un", book.get("one").translation)
        book.keep("two", "deux")
        assertEquals("deux", book.get("two").translation)
    }

    @Test
    fun `the least recently read go first past the cap, also across restarts`() = runTest {
        saved(maxSentences = 1_000).forBook(BOOK).apply {
            for (i in 0 until 5) keep("s$i", "t$i")
        }
        val book = saved(maxSentences = 3).forBook(BOOK)
        // Read again, so newer than the others.
        book.get("s0")

        val store = saved(maxSentences = 3)
        store.tidy()

        assertEquals(3, store.stats.first().sentences)
        assertEquals("t0", book.get("s0").translation)
        assertNull(book.get("s1").translation)
        assertNull(book.get("s2").translation)
        assertEquals("t4", book.get("s4").translation)
    }

    @Test
    fun `a save past the cap trims at once`() = runTest {
        val store = saved(maxSentences = 3)
        store.forBook(BOOK).apply {
            for (i in 0 until 5) keep("s$i", "t$i")
        }

        assertEquals(3, store.stats.first().sentences)
        assertNull(store.forBook(BOOK).get("s0").translation)
        assertEquals("t4", store.forBook(BOOK).get("s4").translation)
    }

    @Test
    fun `long translations are trimmed to the character budget`() = runTest {
        saved().forBook(BOOK).apply {
            keep("a", "x".repeat(400))
            keep("b", "y".repeat(400))
            keep("c", "z".repeat(400))
        }

        val store = saved(maxCharacters = 900)
        store.tidy()

        val book = store.forBook(BOOK)
        assertNull(book.get("a").translation)
        assertEquals(400, book.get("b").translation?.length)
        assertEquals(400, book.get("c").translation?.length)
    }

    @Test
    fun `clearing forgets everything`() = runTest {
        val store = saved()
        store.forBook(BOOK).keep("one", "un")
        store.forBook(OTHER).keep("two", "deux")

        store.clear()

        assertEquals(0, store.stats.first().sentences)
    }

    @Test
    fun `a sweep that empties the store gives the room back`() = runTest {
        val file = File.createTempFile("translations", ".db").also { it.delete() }
        val onDisk = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), TranslationCacheDatabase::class.java, file.path)
            .allowMainThreadQueries()
            .build()
        try {
            val files = { listOf(file, File("${file.path}-wal"), File("${file.path}-shm")) }
            val store = SavedTranslations(onDisk, { urls -> urls.filter { it in library } }, files, now = { clock++ })
            val book = store.forBook(BOOK)
            repeat(300) { book.keep("sentence $it", "x".repeat(2_000)) }
            val full = store.stats.first().bytes

            library.clear()
            store.sweep()

            val after = store.stats.first()
            assertEquals(0, after.sentences)
            assertTrue("${after.bytes} of $full", after.bytes < full / 4)
        } finally {
            onDisk.close()
            listOf("", "-wal", "-shm", "-journal").forEach { File("${file.path}$it").delete() }
        }
    }

    @Test
    fun `a book left translated opens translated until stopped`() = runTest {
        val store = saved()
        val book = store.modeFor(BOOK)
        assertNull(book.saved())

        book.remember(PageTranslationModes.Mode(null, "en"))
        assertEquals(PageTranslationModes.Mode(null, "en"), store.modeFor(BOOK).saved())
        assertNull(store.modeFor(OTHER).saved())

        book.remember(PageTranslationModes.Mode("fr", "de"))
        assertEquals(PageTranslationModes.Mode("fr", "de"), store.modeFor(BOOK).saved())

        book.forget {}
        assertNull(store.modeFor(BOOK).saved())
    }

    @Test
    fun `a removed book stops opening translated and its open handle cannot bring that back`() = runTest {
        val store = saved()
        val book = store.modeFor(BOOK)
        book.remember(PageTranslationModes.Mode("fr", "en"))
        store.modeFor(OTHER).remember(PageTranslationModes.Mode("fr", "en"))
        assertEquals(PageTranslationModes.Mode("fr", "en"), book.saved())

        library -= BOOK
        store.sweep()
        book.remember(PageTranslationModes.Mode("fr", "en"))

        assertNull(store.modeFor(BOOK).saved())
        assertEquals(PageTranslationModes.Mode("fr", "en"), store.modeFor(OTHER).saved())
    }

    @Test
    fun `clearing the sentences leaves books translated`() = runTest {
        val store = saved()
        store.modeFor(BOOK).remember(PageTranslationModes.Mode("fr", "en"))
        store.forBook(BOOK).keep("one", "un")

        store.clear()

        assertEquals(0, store.stats.first().sentences)
        assertEquals(PageTranslationModes.Mode("fr", "en"), store.modeFor(BOOK).saved())
    }

    @Test
    fun `a book reopened right after Stop does not read the mode Stop is removing`() = runTest {
        val store = saved()
        val closing = store.modeFor(BOOK)
        closing.remember(PageTranslationModes.Mode("fr", "en"))
        assertEquals(PageTranslationModes.Mode("fr", "en"), closing.saved())

        holdQueue(store)
        closing.forget {}
        val reopened = async { store.modeFor(BOOK).saved() }
        held!!.complete(Unit)

        assertNull(reopened.await())
    }

    @Test
    fun `changes from two openings of a book land in the order they were made`() = runTest {
        val store = saved()
        val closing = store.modeFor(BOOK)
        val reopened = store.modeFor(BOOK)

        holdQueue(store)
        closing.remember(PageTranslationModes.Mode("fr", "en"))
        closing.forget {}
        reopened.remember(PageTranslationModes.Mode("de", "en"))
        held!!.complete(Unit)
        assertEquals(PageTranslationModes.Mode("de", "en"), reopened.saved())

        holdQueue(store)
        reopened.remember(PageTranslationModes.Mode("it", "en"))
        closing.forget {}
        held!!.complete(Unit)
        assertNull(reopened.saved())
    }

    @Test
    fun `a Stop that could not be saved says so`() = runTest {
        val store = saved()
        store.modeFor(BOOK).remember(PageTranslationModes.Mode("fr", "en"))
        assertEquals(PageTranslationModes.Mode("fr", "en"), store.modeFor(BOOK).saved())
        db.openHelper.writableDatabase.execSQL("DROP TABLE page_translation_modes")

        val failed = CompletableDeferred<Unit>()
        store.modeFor(BOOK).forget { failed.complete(Unit) }

        failed.await()
    }

    // Blocks the shared queue behind a change for another book until [held] completes.
    private fun holdQueue(store: SavedTranslations) {
        library += HELD
        held = CompletableDeferred()
        store.modeFor(HELD).remember(PageTranslationModes.Mode(null, "en"))
    }

    @Test
    fun `a book's clear leaves the open reader's handles saving`() = runTest {
        val store = saved()
        val book = store.forBook(BOOK)
        book.keep("one", "un")
        store.forBook(OTHER).keep("one", "uno")
        assertTrue(store.hasSentences(BOOK))

        store.clearBook(BOOK)
        assertFalse(store.hasSentences(BOOK))
        assertTrue(store.hasSentences(OTHER))
        book.keep("two", "deux")

        assertNull(book.get("one").translation)
        assertEquals("deux", book.get("two").translation)
    }

    private companion object {
        const val BOOK = "file:///books/one.epub"
        const val OTHER = "file:///books/two.epub"
        const val HELD = "file:///books/held.epub"
        const val PEER = "liseursync|https://example|ada"
        const val OTHER_PEER = "liseursync|https://elsewhere|bob"
    }
}
