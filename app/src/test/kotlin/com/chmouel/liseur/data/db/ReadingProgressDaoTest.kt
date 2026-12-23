package com.chmouel.liseur.data.db

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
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
 * The reading-position state machine, exercised against the real SQL.
 *
 * Every transition here is one a page turn can land in the middle of,
 * and every mistake loses a position silently: the row still looks
 * settled, it is just settled on the wrong place. That cannot be checked
 * by reading the code, so it is checked here.
 */
// A plain Application, because the real one schedules work and syncs on
// start, none of which this is about. The SDK is pinned because
// Robolectric has no image of the one the app targets, and nothing here
// depends on the difference: the SQL under test is Room's own.
@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class ReadingProgressDaoTest {

    private lateinit var db: LiseurDatabase
    private lateinit var dao: ReadingProgressDao

    private val account = "https://books.example|ada|7"
    private val other = "https://books.example|grace|9"
    private val book = "calibre:uuid-1"

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LiseurDatabase::class.java,
        ).build()
        dao = db.readingProgressDao()
    }

    @After
    fun close() = db.close()

    private suspend fun read(at: Double, updatedAt: Long = 1_000) = dao.recordLocal(
        bookUrl = book,
        locatorJson = """{"at":$at}""",
        progression = at,
        readingSpeed = null,
        status = "Reading",
        updatedAt = updatedAt,
    )

    private suspend fun row() = requireNotNull(dao.get(book))

    @Test
    fun `local peak keeps its complete original position through rereading and settlement`() = runTest {
        read(0.7, 1_000)
        read(0.31, 2_000)
        dao.ackPush(book, 2, 0.31, "Reading", account, now = 3_000)
        val row = row()
        assertEquals(0.31, row.totalProgression!!, 0.0)
        assertEquals(0.7, row.peakProgression!!, 0.0)
        assertEquals("""{"at":0.7}""", row.peakLocator)
        assertEquals(1_000L, row.peakAt)
        assertEquals(1L, row.peakRevision)
    }

    @Test
    fun `local maxima include zero and tiny advances but never invalid fractions`() = runTest {
        read(0.0)
        assertEquals(0.0, row().peakProgression!!, 0.0)
        read(0.00001)
        read(2.0)
        read(-1.0)
        read(0.0)
        assertEquals(0.00001, row().peakProgression!!, 0.0)
        assertEquals(2L, row().peakRevision)
    }

    // -- Revisions --------------------------------------------------------

    @Test
    fun `reading makes a row dirty`() = runTest {
        read(0.1)
        val row = row()
        assertEquals(1L, row.localRevision)
        assertEquals(0L, row.ackedRevision)
        assertTrue(row.isDirty)
    }

    @Test
    fun `every page turn moves the revision on`() = runTest {
        read(0.1)
        read(0.2)
        read(0.3)
        assertEquals(3L, row().localRevision)
    }

    @Test
    fun `a place heard earlier keeps when it was heard, not when it was written`() = runTest {
        suspend fun heard(at: Double, heardAt: Long, writtenAt: Long) = dao.recordLocal(
            bookUrl = book,
            locatorJson = """{"at":$at}""",
            progression = at,
            readingSecondsPerPosition = null,
            readingPaceSamples = null,
            readingPaceElapsedMs = null,
            readingPaceEvidence = null,
            status = "Reading",
            updatedAt = writtenAt,
            readAt = heardAt,
        )

        heard(0.1, heardAt = 1_000, writtenAt = 4_000)
        assertEquals(1_000L, row().readAt)
        assertEquals(4_000L, row().updatedAt)

        heard(0.2, heardAt = 5_000, writtenAt = 9_000)
        assertEquals(5_000L, row().readAt)
        assertEquals(9_000L, row().updatedAt)
    }

    @Test
    fun `v2 pace is stored without rewriting sync state`() = runTest {
        read(0.1)
        dao.ackPush(book, 1, 0.1, "Reading", account, now = 2_000)

        dao.recordLocal(
            bookUrl = book,
            locatorJson = """{"at":0.2}""",
            progression = 0.2,
            readingSecondsPerPosition = 55.0,
            readingPaceSamples = 8,
            readingPaceElapsedMs = 6 * 60_000L,
            readingPaceEvidence = 5.5,
            status = "Reading",
            updatedAt = 3_000,
        )

        val row = row()
        assertEquals(55.0, row.readingPace.secondsPerPosition, 0.0)
        assertEquals(8, row.readingPace.samples)
        assertEquals(2L, row.localRevision)
        assertEquals(1L, row.ackedRevision)
        assertEquals(0.1, row.agreedProgression!!, 0.0)
    }

    @Test
    fun `position-only write preserves an existing v2 pace`() = runTest {
        dao.recordLocal(
            bookUrl = book,
            locatorJson = """{"at":0.1}""",
            progression = 0.1,
            readingSecondsPerPosition = 55.0,
            readingPaceSamples = 8,
            readingPaceElapsedMs = 6 * 60_000L,
            readingPaceEvidence = 5.5,
            status = "Reading",
            updatedAt = 1_000,
        )

        read(0.2, updatedAt = 2_000)

        assertEquals(55.0, row().readingPace.secondsPerPosition, 0.0)
        assertEquals(8, row().readingPace.samples)
    }

    @Test
    fun `dirtiness survives a clock that goes backwards`() = runTest {
        // Dirtiness is a counter, not a comparison of timestamps, exactly
        // so that a phone correcting its clock cannot make unsent reading
        // look as though it had already been sent.
        read(0.1)
        dao.ackPush(book, 1, 0.1, "Reading", account, now = 5_000)
        assertFalse(row().isDirty)

        read(0.2, updatedAt = 1)
        assertTrue(row().isDirty)
    }

    @Test
    fun `an acknowledgement covers only the revision that was sent`() = runTest {
        read(0.1)
        read(0.2)
        // The server was told about revision 1; two page turns happened.
        // Acknowledging 1 must not settle the row at 2.
        dao.ackPush(book, 1, 0.1, "Reading", account, now = 5_000)
        val row = row()
        assertEquals(2L, row.localRevision)
        assertEquals(1L, row.ackedRevision)
        assertTrue(row.isDirty)
    }

    // -- Atomic transitions ----------------------------------------------

    @Test
    fun `a push records exactly what was sent as the baseline`() = runTest {
        read(0.4)
        dao.ackPush(book, 1, 0.4, "Reading", account, now = 5_000)
        val row = row()
        assertEquals(0.4, row.agreedProgression!!, 1e-9)
        assertEquals(account, row.agreedAccount)
        assertEquals(1L, row.ackedRevision)
        assertFalse(row.isDirty)
    }

    @Test
    fun `a page turn during a push leaves the row dirty but the baseline right`() = runTest {
        read(0.4)
        // The request is in flight at revision 1; the reader turns a page.
        read(0.5)
        dao.ackPush(book, 1, 0.4, "Reading", account, now = 5_000)

        val row = row()
        // The server does hold 0.4, so that is the baseline...
        assertEquals(0.4, row.agreedProgression!!, 1e-9)
        // ...but it has never heard about 0.5, so the row still owes it.
        assertEquals(0.5, row.totalProgression!!, 1e-9)
        assertTrue(row.isDirty)
    }

    @Test
    fun `a pull is abandoned if a page was turned while it was decided`() = runTest {
        read(0.2)
        dao.persistPending(book, 0.9, "Reading", 4_000, account, now = 4_000)
        // Reconciliation looked at revision 1; the reader turns a page.
        read(0.25)

        val applied = dao.applyPull(
            bookUrl = book,
            expectedRevision = 1,
            progression = 0.9,
            status = "Reading",
            account = account,
            remoteUpdatedAt = 4_000,
            now = 5_000,
        )

        assertFalse(applied)
        val row = row()
        // The page turn survives untouched...
        assertEquals(0.25, row.totalProgression!!, 1e-9)
        // ...and the server's position is kept, so it becomes something
        // to ask about rather than something silently thrown away.
        assertTrue(row.hasPending)
        assertEquals(0.9, row.pendingProgression!!, 1e-9)
    }

    // -- The open-book fence ----------------------------------------------

    @Test
    fun `a pull nobody asked for waits its turn while the book is open`() = runTest {
        read(0.2)
        dao.persistPending(book, 0.9, "Reading", 4_000, account, now = 4_000)
        dao.openBooks.enter(book)

        val applied = dao.applyUnattendedPull(
            bookUrl = book,
            expectedRevision = 1,
            progression = 0.9,
            status = "Reading",
            account = account,
            remoteUpdatedAt = 4_000,
            now = 5_000,
        )

        assertFalse(applied)
        val row = row()
        // The page on screen is untouched, and nothing about the
        // revisions moved: to every sync partner the row looks exactly
        // as it did, so nothing is re-sent and nothing is dropped.
        assertEquals(0.2, row.totalProgression!!, 1e-9)
        assertEquals(1L, row.localRevision)
        assertEquals(0L, row.ackedRevision)
        // The server's position is still pending, so the next open asks
        // about it rather than it being silently thrown away.
        assertTrue(row.hasPending)
        assertEquals(0.9, row.pendingProgression!!, 1e-9)
    }

    @Test
    fun `closing the book lets the waiting pull through`() = runTest {
        read(0.2)
        dao.persistPending(book, 0.9, "Reading", 4_000, account, now = 4_000)
        dao.openBooks.enter(book)
        dao.openBooks.leave(book)

        val applied = dao.applyUnattendedPull(book, 1, 0.9, "Reading", account, 4_000, now = 5_000)

        assertTrue(applied)
        assertEquals(0.9, row().totalProgression!!, 1e-9)
    }

    @Test
    fun `a pull the reader is looking at goes through even while open`() = runTest {
        // The conflict dialog is answered with the book on screen; that
        // answer is deliberate and must not be gated with the rest.
        read(0.2)
        dao.persistPending(book, 0.9, "Reading", 4_000, account, now = 4_000)
        dao.openBooks.enter(book)

        val applied = dao.applyPull(book, 1, 0.9, "Reading", account, 4_000, now = 5_000)

        assertTrue(applied)
        assertEquals(0.9, row().totalProgression!!, 1e-9)
    }

    @Test
    fun `a failed peer settlement or local turn rolls back the remote chain with the position`() = runTest {
        read(0.2)
        val local = row()
        assertTrue(dao.applyPull(book, local.localRevision, 0.4, "Reading", account, 2_000, now = 2_500))
        val first = row()
        suspend fun pull() = dao.applyUnattendedPeerPull(book, first.localRevision, 0.7, "Reading", 3_000)
        val failure = runCatching {
            db.withTransaction {
                assertTrue(pull())
                error("Settlement failed")
            }
        }.exceptionOrNull()
        assertEquals("Settlement failed", failure?.message)
        assertEquals(first, row())
        assertTrue(pull())
        val retried = row()
        assertEquals(local.positionRevision, retried.remotePullFrom)

        val localFailure = runCatching {
            db.withTransaction {
                read(0.8, 4_000)
                assertNull(row().remotePullFrom)
                error("Local write failed")
            }
        }.exceptionOrNull()
        assertEquals("Local write failed", localFailure?.message)
        assertEquals(retried, row())
    }

    @Test
    fun `a peer pull that creates the row preserves an absent checkpoint revision`() = runTest {
        assertTrue(dao.applyPeerPull(book, 0, 0.4, "Reading", 2_000))
        assertEquals(-1L, row().remotePullFrom)
        assertTrue(dao.applyPeerPull(book, 1, 0.7, "Reading", 3_000))
        assertEquals(-1L, row().remotePullFrom)
    }

    @Test
    fun `an unattended peer pull declines while the book is open`() = runTest {
        read(0.2)
        dao.openBooks.enter(book)

        val applied = dao.applyUnattendedPeerPull(
            bookUrl = book,
            expectedRevision = 1,
            progression = 0.9,
            status = "Reading",
            now = 5_000,
        )

        assertFalse(applied)
        assertEquals(0.2, row().totalProgression!!, 1e-9)
        assertEquals(1L, row().localRevision)
    }

    @Test
    fun `a peer pull for a book never opened here still declines while it is open`() = runTest {
        // No row exists yet; the gate must decline before the row would
        // be created, or the create alone would smuggle state in.
        dao.openBooks.enter(book)

        val applied = dao.applyUnattendedPeerPull(
            bookUrl = book,
            expectedRevision = 0,
            progression = 0.9,
            status = "Reading",
            now = 5_000,
        )

        assertFalse(applied)
        assertNull(dao.get(book))
    }

    @Test
    fun `two readers of the same book both have to leave`() = runTest {
        read(0.2)
        dao.openBooks.enter(book)
        dao.openBooks.enter(book)
        dao.openBooks.leave(book)

        assertFalse(dao.applyUnattendedPull(book, 1, 0.9, "Reading", account, 4_000, now = 5_000))

        dao.openBooks.leave(book)
        assertTrue(dao.applyUnattendedPull(book, 1, 0.9, "Reading", account, 4_000, now = 5_000))
    }

    @Test
    fun `only the open book is fenced, not the whole library`() = runTest {
        read(0.2)
        dao.openBooks.enter("calibre:some-other-book")

        assertTrue(dao.applyUnattendedPull(book, 1, 0.9, "Reading", account, 4_000, now = 5_000))
    }

    @Test
    fun `a pull that is not raced applies and clears the pending state`() = runTest {
        read(0.2)
        dao.persistPending(book, 0.9, "Reading", 4_000, account, now = 4_000)

        val applied = dao.applyPull(book, 1, 0.9, "Reading", account, 4_000, now = 5_000)

        assertTrue(applied)
        val row = row()
        assertEquals(0.9, row.totalProgression!!, 1e-9)
        assertEquals(0.9, row.agreedProgression!!, 1e-9)
        assertFalse(row.hasPending)
        assertFalse(row.isDirty)
    }

    @Test
    fun `a pull carrying an exact place reopens the book there`() = runTest {
        read(0.2)
        dao.persistPending(book, 0.9, "Reading", 4_000, account, now = 4_000)

        val applied = dao.applyPull(
            bookUrl = book,
            expectedRevision = 1,
            progression = 0.9,
            status = "Reading",
            account = account,
            remoteUpdatedAt = 4_000,
            now = 5_000,
            locatorJson = """{"href":"OEBPS/ch7.xhtml"}""",
        )

        assertTrue(applied)
        // A percentage alone can only reopen a book roughly where the
        // other device was; the locator is what puts it on the right word.
        assertEquals("""{"href":"OEBPS/ch7.xhtml"}""", row().locatorJson)
    }

    @Test
    fun `a pull with no place invalidates the stale local locator`() = runTest {
        read(0.2)
        dao.persistPending(book, 0.9, "Reading", 4_000, account, now = 4_000)

        assertTrue(dao.applyPull(book, 1, 0.9, "Reading", account, 4_000, now = 5_000))

        // The old locator belongs to 0.2 and must not be paired with the
        // newly adopted 0.9. The reader reconstructs 0.9 conservatively.
        assertEquals("{}", row().locatorJson)
    }

    // -- Durability -------------------------------------------------------

    @Test
    fun `a state the server reported is on disk before anything is decided`() = runTest {
        // The whole reason persistPending exists: the sync token moves
        // past a change once, so if the process dies between reading the
        // feed and acting on it, this row is the only copy.
        dao.persistPending(
            book,
            0.7,
            "Reading",
            4_000,
            account,
            now = 4_000,
            locatorJson = """{"href":"chapter-7"}""",
        )

        val row = row()
        assertEquals(0.7, row.pendingProgression!!, 1e-9)
        assertEquals("""{"href":"chapter-7"}""", row.pendingLocatorJson)
        assertEquals(account, row.pendingAccount)
        assertTrue(row.hasPending)
    }

    @Test
    fun `a landed state can drive a pull with no feed at all`() = runTest {
        // Crash recovery. The token already moved, so the next feed is
        // empty; the pending row alone has to be enough.
        dao.persistPending(
            book,
            0.7,
            "Reading",
            4_000,
            account,
            now = 4_000,
            locatorJson = """{"href":"chapter-7"}""",
        )
        val recovered = requireNotNull(dao.pendingFor(account).singleOrNull())
        assertEquals(book, recovered.bookUrl)

        assertTrue(dao.applyPull(book, 0, 0.7, "Reading", account, 4_000, now = 5_000))
        assertTrue(dao.pendingFor(account).isEmpty())
        assertNull(row().pendingLocatorJson)
    }

    @Test
    fun `a conflict is still there after the process dies`() = runTest {
        read(0.3)
        dao.persistPending(book, 0.8, "Reading", 4_000, account, now = 4_000)
        // Nothing resolves it; the row is simply left as it is.
        val survivors = dao.pendingFor(account)
        assertEquals(1, survivors.size)
        assertEquals(0.3, survivors.single().totalProgression!!, 1e-9)
        assertEquals(0.8, survivors.single().pendingProgression!!, 1e-9)
    }

    @Test
    fun `a pending state belonging to another account is not this one's business`() = runTest {
        dao.persistPending(book, 0.7, "Reading", 4_000, other, now = 4_000)
        assertTrue(dao.pendingFor(account).isEmpty())
        assertEquals(1, dao.pendingFor(other).size)
    }

    // -- Account switching ------------------------------------------------

    @Test
    fun `switching account leaves the reading but drops the baseline`() = runTest {
        read(0.6)
        dao.ackPush(book, 1, 0.6, "Reading", account, now = 5_000)
        dao.persistPending(
            book,
            0.9,
            "Reading",
            6_000,
            account,
            now = 6_000,
            locatorJson = """{"href":"remote"}""",
        )

        dao.retireAccountState()

        val row = row()
        assertEquals(0.6, row.totalProgression!!, 1e-9)
        // A stranger's baseline is worse than none: it would make this
        // device diff its reading against someone else's.
        assertNull(row.agreedAccount)
        assertNull(row.agreedProgression)
        // And their pending state must never be applied under the new one.
        assertFalse(row.hasPending)
        assertNull(row.pendingLocatorJson)
    }

    @Test
    fun `switching account uploads nothing without being asked`() = runTest {
        read(0.6)
        // Deliberately dirty: never acknowledged by anyone.
        assertTrue(row().isDirty)

        dao.retireAccountState()

        // Still dirty would mean the previous reader's position landing
        // in the new account on the very next sync.
        assertFalse(row().isDirty)
    }

    @Test
    fun `switching account does not hand the new one the old one's choice`() = runTest {
        read(0.4)
        dao.setFinishedOverride(
            book,
            com.chmouel.liseur.domain.FinishedOverride.FINISHED.ordinal,
            "Finished",
            0.4,
            now = 2_000,
        )
        val chosen = row().statusRevision
        assertTrue(chosen > 0)

        dao.retireAccountState()

        // Nothing is left claiming the new account has yet to hear a
        // choice made under the old one; the choice itself stays, since
        // it is about this reader's book. The revision does not go back
        // down, because an op id derives from it.
        assertEquals(chosen, row().statusRevision)
        assertEquals(chosen, row().statusRetiredRevision)
        assertTrue(row().statusRetired)
        assertEquals(com.chmouel.liseur.domain.FinishedOverride.FINISHED, row().override)
    }

    @Test
    fun `a choice made after a retirement is owed above it`() = runTest {
        read(0.4)
        dao.setFinishedOverride(
            book,
            com.chmouel.liseur.domain.FinishedOverride.FINISHED.ordinal,
            "Finished",
            0.4,
            now = 2_000,
        )
        dao.retireStatusDebt()
        val retired = row()
        assertEquals(retired.statusRevision, retired.statusRetiredRevision)
        assertTrue(retired.statusRetired)

        dao.setFinishedOverride(
            book,
            com.chmouel.liseur.domain.FinishedOverride.UNREAD.ordinal,
            "Reading",
            0.0,
            now = 3_000,
        )

        val again = row()
        assertTrue(again.statusRevision > retired.statusRetiredRevision)
        assertFalse(again.statusRetired)
    }

    @Test
    fun `who did the reading survives the switch`() = runTest {
        read(0.6)
        dao.ackPush(book, 1, 0.6, "Reading", account, now = 5_000)
        dao.retireAccountState()

        assertEquals(account, row().ownerAccount)
        assertEquals(1, dao.ownedByOther(other).size)
        assertTrue(dao.ownedByOther(account).isEmpty())
    }

    @Test
    fun `a book with no reading is not counted as owned by anyone`() = runTest {
        dao.persistPending(book, 0.7, "Reading", 4_000, account, now = 4_000)
        assertNull(row().totalProgression)
        assertTrue(dao.ownedByOther(other).isEmpty())
    }

    @Test
    fun `consent marks exactly the books that were chosen`() = runTest {
        val second = "calibre:uuid-2"
        read(0.6)
        dao.recordLocal(second, "{}", 0.2, null, "Reading", 1_000)
        dao.retireAccountState()
        assertFalse(row().isDirty)

        dao.markDirtyFor(listOf(book), other)

        assertTrue(row().isDirty)
        assertEquals(other, row().ownerAccount)
        assertFalse(requireNotNull(dao.get(second)).isDirty)
    }

    @Test
    fun `consent does not invent reading for a book that has none`() = runTest {
        dao.persistPending(book, 0.7, "Reading", 4_000, account, now = 4_000)
        assertEquals(0L, row().localRevision)

        dao.markDirtyFor(listOf(book), other)

        // acked_revision of local_revision - 1 would be -1 here, which
        // reads as dirty for ever over a book nobody has opened.
        assertEquals(0L, row().ackedRevision)
        assertFalse(row().isDirty)
    }

    // -- Settling without a push or a pull --------------------------------

    @Test
    fun `agreeing settles the revision that was compared`() = runTest {
        read(0.5)
        read(0.5)
        dao.settleAgreed(book, 2L, 0.5, "Reading", account, now = 5_000)

        val row = row()
        assertEquals(2L, row.ackedRevision)
        assertFalse(row.isDirty)
        assertEquals(account, row.agreedAccount)
        assertNotNull(row.syncedAt)
    }

    @Test
    fun `a page turned while agreeing is not settled with the rest`() = runTest {
        read(0.5)
        // The reader moved on after the comparison was made and before
        // it could be written down. That page was never weighed against
        // the server, so it is still owed.
        read(0.9)
        dao.settleAgreed(book, 1L, 0.5, "Reading", account, now = 5_000)

        val row = row()
        // Only the compared revision is acknowledged; the one that
        // overtook it was never weighed.
        assertEquals(1L, row.ackedRevision)
        assertTrue(row.isDirty)
    }

    @Test
    fun `partial narration persists current and peak coverage until an ordinary page turn`() = runTest {
        for (at in listOf(0.98, 0.99)) {
            dao.recordLocal(book, "{}", at, null, null, null, null, "Reading", 1000,
                resumesReading = true, peakCoverage = "partial")
            assertEquals("Reading", row().status)
            assertEquals("partial", row().coverage)
            assertEquals("partial", row().peakCoverage)
        }
        read(0.4)
        assertNull(row().coverage)
        assertEquals("partial", row().peakCoverage)
    }

    // -- The coverage a peak keeps -----------------------------------------

    @Test
    fun `a restored partial place keeps its coverage on the peak it becomes`() = runTest {
        dao.restoreBackupPosition(
            bookUrl = book,
            locatorJson = """{"at":0.998}""",
            progression = 0.998,
            readAt = 1_000,
            now = 1_000,
            coverage = "partial",
        )
        // Reading on from there is reading an ebook, but the peak still
        // records where that partial place was and what it was.
        read(0.5, 2_000)

        val row = row()
        assertEquals(0.5, row.totalProgression!!, 0.0)
        assertNull(row.coverage)
        assertEquals(0.998, row.peakProgression!!, 0.0)
        assertEquals("partial", row.peakCoverage)
    }

    @Test
    fun `accepting an ebook position clears a restored recording's coverage`() = runTest {
        dao.restoreBackupPosition(
            bookUrl = book,
            locatorJson = """{"at":0.998}""",
            progression = 0.998,
            readAt = 1_000,
            now = 1_000,
            coverage = "partial",
        )
        val restored = row()
        assertTrue(restored.partialCoverage)

        val changed = dao.adoptBookOrbitPosition(
            bookUrl = book,
            expectedRevision = restored.positionRevision,
            expectedLocator = restored.locatorJson,
            locatorJson = """{"at":0.5}""",
            progression = 0.5,
            now = 2_000,
        )

        assertEquals(1, changed)
        val adopted = row()
        assertEquals(0.5, adopted.totalProgression!!, 0.0)
        assertNull(adopted.coverage)
        assertFalse(adopted.partialCoverage)
    }

    @Test
    fun `a peak this device read itself records no coverage`() = runTest {
        read(0.7)
        read(0.3)

        val row = row()
        assertEquals(0.7, row.peakProgression!!, 0.0)
        assertNull(row.peakCoverage)
    }

    @Test
    fun `resetting the peak from a restored place carries its coverage`() = runTest {
        dao.restoreBackupPosition(
            bookUrl = book,
            locatorJson = """{"at":0.998}""",
            progression = 0.998,
            readAt = 1_000,
            now = 1_000,
            coverage = "partial",
        )
        read(0.5, 2_000)
        dao.resetPeak(book, edition = null)

        val row = row()
        assertEquals(0.5, row.peakProgression!!, 0.0)
        assertNull(row.peakCoverage)
    }

    // -- The choice, guarded on the whole row -------------------------------

    @Test
    fun `a page turned while a choice is adopted refuses the choice`() = runTest {
        read(0.4)
        val statusRevision = row().statusRevision
        // A page turn committed after reconciliation read the row. The
        // status revision said nothing about it, so on its own it would
        // let the adoption acknowledge a position never sent.
        read(0.5)

        val adopted = dao.adoptFinishedOverride(
            bookUrl = book,
            expectedStatusRevision = statusRevision,
            account = account,
            override = com.chmouel.liseur.domain.FinishedOverride.FINISHED.ordinal,
            status = "Finished",
            progression = 0.4,
            now = 3_000,
            expectedLocalRevision = 1L,
        )

        assertFalse(adopted)
        val after = row()
        assertEquals(0.5, after.totalProgression!!, 0.0)
        assertEquals(0, after.finishedOverride)
        assertEquals(2L, after.localRevision)
    }
}
