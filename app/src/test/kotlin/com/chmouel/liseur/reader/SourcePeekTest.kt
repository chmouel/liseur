package com.chmouel.liseur.reader

import com.chmouel.liseur.data.db.AnnotationKind
import com.chmouel.liseur.data.db.BookAnnotation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class SourcePeekTest {
    private val origin = Locator(href = Url("chapter5.xhtml")!!, mediaType = MediaType.XHTML)

    @Test
    fun `only this books bookmarks resolve and listening metadata stays behind`() {
        val spoken = origin.copy(locations = Locator.Locations(otherLocations = mapOf("liseurSpokenBookmark" to true)))
        val mark = BookAnnotation("id", "book", AnnotationKind.BOOKMARK.name, spoken.toJSON().toString(), createdAt = 1)
        fun target(row: BookAnnotation?) = pinnedTarget(row, "book", listOf("chapter5.xhtml")) { origin }
        assertEquals(origin, target(mark))
        assertEquals(null, target(null))
        assertEquals(null, target(mark.copy(bookId = "other")))
        assertEquals(null, target(mark.copy(kind = "HIGHLIGHT")))
        assertEquals(null, target(mark.copy(locatorJson = "")))
        assertEquals(origin, target(mark.copy(locatorJson = "", totalProgression = 0.4)))
    }

    @Test
    fun `following a character from a bookmark keeps the original place and restores Codex on return`() {
        val peek = SourcePeek(origin, bookmark = SourcePeek.BookmarkVisit(23))
        assertEquals(SourcePeek(origin), peek.turned().followingSource())
    }

    @Test
    fun `bookmark capture cannot publish after Return changes or ends its visit`() {
        val visit = SourcePeek(origin, bookmark = SourcePeek.BookmarkVisit(23))

        assertTrue(bookmarkVisitCaptureIsCurrent(visit, visit))
        assertFalse(bookmarkVisitCaptureIsCurrent(visit, visit.returningNow()))
        assertFalse(bookmarkVisitCaptureIsCurrent(visit, null))
    }

    @Test
    fun `bookmark origin capture is refused after movement or layout changes`() {
        val snapshot = PinnedBookmarkOriginSnapshot(
            nativeLocator = origin,
            observedLocator = origin,
            layoutGeneration = 2,
            moveGeneration = 4,
            dragAt = 6,
            webView = Any(),
            webUrl = origin.href.toString(),
            scrollOffset = 120,
        )

        assertTrue(snapshot.stillMatches(snapshot.copy()))
        val moved = snapshot.copy(nativeLocator = origin.copy(href = Url("chapter6.xhtml")!!))
        assertFalse(snapshot.stillMatches(moved))
        assertFalse(snapshot.stillMatches(snapshot.copy(layoutGeneration = 3)))
        assertFalse(snapshot.stillMatches(snapshot.copy(moveGeneration = 5)))
        assertFalse(snapshot.stillMatches(snapshot.copy(dragAt = 7)))
        assertFalse(snapshot.stillMatches(snapshot.copy(webView = Any())))
        assertFalse(snapshot.stillMatches(snapshot.copy(scrollOffset = 121)))
    }

    @Test
    fun `late page reports and scrolling settle together until the next turn or timeout`() {
        val window = PeekReturnWindow()
        window.arrived(origin, 100)
        assertTrue(window.settling(150, origin))
        assertTrue(window.settling(200))
        assertTrue(window.settling(350, origin))
        window.clear()
        assertFalse(window.settling(351, origin))

        window.arrived(origin, 400)
        assertFalse(window.settling(401, origin.copy(href = Url("another.xhtml")!!)))
        assertFalse(window.settling(402))

        window.arrived(origin, 500)
        assertFalse(window.settling(3_000, origin))
    }

    @Test
    fun `an opened chapter missing the original passage gets one more attempt`() = runTest {
        var jumps = 0
        var returned = false
        verifyReturn(
            current = { true },
            navigate = { jumps++; true },
            arrived = { jumps == 2 },
            retry = { true },
            success = { returned = true },
            failed = { error("passage arrived") },
            waitMs = 1L,
        )
        assertTrue(returned)
        assertEquals(2, jumps)
    }

    @Test
    fun `return waits for the destination page instead of giving up after a few frames`() = runTest {
        var checks = 0
        var returned = false
        verifyReturn(
            current = { true },
            navigate = { true },
            arrived = { ++checks >= 8 },
            retry = { false },
            success = { returned = true },
            failed = { error("destination arrived within the wait") },
            waitMs = 1_000L,
        )
        assertTrue(returned)
        assertEquals(8, checks)
    }

    @Test
    fun `a cancelled return can be tried again but a new visit is left alone`() = runTest {
        var failures = 0
        for (cancel in listOf(true, false)) {
            var current = true
            try {
                verifyReturn(
                    current = { current },
                    navigate = { true },
                    arrived = {
                        if (cancel) throw CancellationException()
                        current = false
                        true
                    },
                    retry = { error("no retry") },
                    success = { error("stale return") },
                    failed = { failures++ },
                )
            } catch (_: CancellationException) {
                assertTrue(cancel)
            }
            assertEquals(1, failures)
        }
    }

    @Test
    fun `missing bookmark or stale scroll capture never suspends reading`() = runTest {
        for (target in listOf(null, origin)) {
            assertEquals(
                PinnedBookmarkVisitResult.REFUSED,
                visitPinnedBookmark(
                    target = target,
                    origin = null,
                    start = { error("must not start") },
                    navigate = { error("must not navigate") },
                    end = { error("must not end a different visit") },
                ),
            )
        }
    }

    @Test
    fun `a refused bookmark jump resumes saving and later visits return to fresh origins`() = runTest {
        val target = origin.copy(href = Url("map.xhtml")!!)
        var peek: SourcePeek? = null
        var reading = origin
        for (attempt in 1..3) {
            val opened = visitPinnedBookmark(
                target = target,
                origin = run {
                    reading = origin.copy(locations = Locator.Locations(progression = 0.1 * attempt))
                    reading
                },
                start = { place ->
                    check(peek == null)
                    peek = SourcePeek(place, bookmark = SourcePeek.BookmarkVisit(attempt))
                    true
                },
                navigate = {
                    if (it == target && attempt > 1) PinnedBookmarkVisitResult.ARRIVED
                    else PinnedBookmarkVisitResult.REFUSED
                },
                end = { peek = null },
            )
            if (attempt == 1) {
                assertEquals(PinnedBookmarkVisitResult.REFUSED, opened)
                assertEquals(null, peek)
            } else {
                assertEquals(PinnedBookmarkVisitResult.ARRIVED, opened)
                val returning = checkNotNull(peek).returningNow()
                assertEquals(reading, returning.origin)
                assertEquals(attempt, returning.bookmark?.page)
                assertTrue(returning.returnedBy(returning.returning))
                peek = null
            }
        }
    }

    @Test
    fun `an unconfirmed visit keeps its origin available for Return`() = runTest {
        var peek: SourcePeek? = null
        var ended = false
        val result = visitPinnedBookmark(
            target = origin.copy(href = Url("map.xhtml")!!),
            origin = origin,
            start = { place ->
                peek = SourcePeek(place, bookmark = SourcePeek.BookmarkVisit(3))
                true
            },
            navigate = { PinnedBookmarkVisitResult.RETURN_AVAILABLE },
            end = { ended = true; peek = null },
        )
        assertEquals(PinnedBookmarkVisitResult.RETURN_AVAILABLE, result)
        assertFalse(ended)
        assertEquals(origin, peek?.origin)
    }

    @Test
    fun `arriving at a source, reflowing and showing the chrome end nothing`() {
        val peek = SourcePeek(origin)
        NavigatorPositionEvent.entries.forEach { event ->
            assertFalse(event.name, peek.endedBy(event, moved = true))
        }
    }

    @Test
    fun `a page turn of the reader's own that moves ends the peek`() {
        val turned = SourcePeek(origin).turned()
        assertTrue(turned.endedBy(NavigatorPositionEvent.READER_MOVEMENT, moved = true))
        // The turn that hit the end of a chapter moved nowhere.
        assertFalse(turned.endedBy(NavigatorPositionEvent.READER_MOVEMENT, moved = false))
        assertFalse(turned.endedBy(NavigatorPositionEvent.PREFERENCE_REFLOW, moved = true))
    }

    @Test
    fun `nothing during a return ends it, and only its own answer counts`() {
        val returning = SourcePeek(origin).turned().returningNow()
        assertFalse(returning.userTurned)
        assertFalse(returning.turned().endedBy(NavigatorPositionEvent.READER_MOVEMENT, moved = true))
        assertTrue(returning.returnedBy(returning.returning))

        val again = returning.returnFailed(returning.returning).returningNow()
        assertFalse(again.returnedBy(returning.returning))
        // A late failure for the first Return leaves the second running.
        assertEquals(again, again.returnFailed(returning.returning))
        assertTrue(again.returnedBy(again.returning))
    }

    @Test
    fun `a failed return is a peek again, still recoverable`() {
        val returning = SourcePeek(origin).returningNow()
        val failed = returning.returnFailed(returning.returning)
        assertEquals(SourcePeek.Phase.PEEKING, failed.phase)
        assertEquals(origin, failed.origin)
        assertTrue(failed.turned().endedBy(NavigatorPositionEvent.READER_MOVEMENT, moved = true))
    }
}
