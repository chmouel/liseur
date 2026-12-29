package com.chmouel.liseur.reader

import com.chmouel.liseur.data.db.AnnotationKind
import com.chmouel.liseur.data.db.BookAnnotation
import com.chmouel.liseur.data.settings.ReaderAction
import com.chmouel.liseur.reader.chrome.PageTurnMoveType
import com.chmouel.liseur.reader.chrome.ScrollMovement
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
    fun `a reference opened from a corner leaves unrelated footer assignments alone`() {
        val reference = SourcePeek(origin)
        val bookmark = SourcePeek(origin, bookmark = SourcePeek.BookmarkVisit(23))
        assertTrue(footerReturnsToReading(ReaderAction.PINNED_BOOKMARK, bookmark))
        assertTrue(footerReturnsToReading(ReaderAction.PINNED_BOOKMARK, reference))
        assertTrue(footerReturnsToReading(ReaderAction.BOOKMARKS, bookmark))
        assertFalse(footerReturnsToReading(ReaderAction.BOOKMARKS, reference))
        assertFalse(footerReturnsToReading(ReaderAction.PICKER, bookmark))
        assertFalse(footerReturnsToReading(ReaderAction.PINNED_BOOKMARK, null))
    }

    @Test
    fun `following a character from a bookmark keeps the original place and restores Codex on return`() {
        val peek = SourcePeek(origin, bookmark = SourcePeek.BookmarkVisit(23))
        assertEquals(SourcePeek(origin), peek.turned().followingSource())
    }

    @Test
    fun `accepted pinned navigation remains identifiable until it arrives`() {
        val visit = SourcePeek.BookmarkVisit(page = 12, target = origin)

        assertEquals(null, visit.pendingTarget())
        visit.navigationAccepted()
        assertEquals(origin, visit.pendingTarget())
        visit.navigationArrived()
        assertEquals(null, visit.pendingTarget())
    }

    @Test
    fun `bookmark capture cannot publish after Return changes or ends its visit`() {
        val visit = SourcePeek(origin, bookmark = SourcePeek.BookmarkVisit(23))

        assertTrue(bookmarkVisitCaptureIsCurrent(visit, visit))
        assertFalse(bookmarkVisitCaptureIsCurrent(visit, visit.returningNow()))
        assertFalse(bookmarkVisitCaptureIsCurrent(visit, null))
    }

    @Test
    fun `a capture from the current Return can update the shown page`() {
        val returning = SourcePeek(origin, bookmark = SourcePeek.BookmarkVisit(23)).returningNow()
        assertTrue(bookmarkVisitCaptureIsCurrent(returning, returning))
        assertTrue(bookmarkVisitCaptureIsCurrent(returning, returning.returnFailed(returning.returning)))
        assertFalse(
            bookmarkVisitCaptureIsCurrent(
                returning,
                returning.returnFailed(returning.returning).returningNow(),
            ),
        )
        assertFalse(bookmarkVisitCaptureIsCurrent(returning, null))
    }

    @Test
    fun `page turns stay blocked until Return verification finishes`() {
        val returning = SourcePeek(origin).returningNow()
        assertTrue(sourceReturnBlocksReaderInput(returning))
        assertFalse(sourceReturnBlocksReaderInput(returning.returnFailed(returning.returning)))
        assertEquals(returning, returning.turned())
    }

    @Test
    fun `a late accepted Return stays pending until a reader move is confirmed`() {
        val generation = 1
        val returning = SourcePeek(origin).returningNow().returnAccepted(generation)
        val timedOut = returning.returnFailed(generation)

        assertEquals(SourcePeek.Phase.PEEKING, timedOut.phase)
        assertFalse(sourceReturnBlocksReaderInput(timedOut))
        assertEquals(timedOut, timedOut.turned())
        assertTrue(timedOut.returnedBy(generation))

        val movedOn = timedOut.movementConfirmed()
        assertFalse(movedOn.returnOutstanding)
        assertTrue(movedOn.userTurned)
    }

    @Test
    fun `later bookmark locator emissions keep the active visit identity`() {
        val visit = SourcePeek(origin, bookmark = SourcePeek.BookmarkVisit(23))
        val firstCapture = bookmarkVisitForCapture(visit)
        val laterCapture = bookmarkVisitForCapture(visit)
        val returning = visit.returningNow()

        assertTrue(bookmarkVisitCaptureIsCurrent(firstCapture, visit))
        assertFalse(bookmarkVisitCaptureIsCurrent(laterCapture, returning))
    }

    @Test
    fun `a curl arrives even when consecutive screens share the book position`() {
        val from = origin.copy(locations = Locator.Locations(position = 4, progression = 0.43, totalProgression = 0.43))
        val next = from.copy(locations = from.locations.copy(progression = 0.57))
        val turn = PendingReaderTurn(5, from, PageTurnMoveType.TENTATIVE, markerAt = null, navigationGeneration = 4)
        assertEquals(from.restorePoint(), next.restorePoint())
        assertFalse(turn.arrived(from, arrivedMove = null))
        assertTrue(turn.arrived(next, arrivedMove = null))
    }

    @Test
    fun `a synced jump during suspended footer capture keeps Bookmarks closed`() = runTest {
        val capture = CompletableDeferred<Unit>()
        var navigationGeneration = 0
        var opened = false
        val pending = launch(start = CoroutineStart.UNDISPATCHED) {
            runShortcutAfterCapture(
                stillCurrent = { navigationGeneration == 0 },
                capture = { capture.await() },
                open = { opened = true },
            )
        }

        navigationGeneration++
        capture.complete(Unit)
        pending.join()

        assertFalse(opened)
    }

    @Test
    fun `polling an earlier scroll during capture keeps the shortcut but a new drag cancels it`() = runTest {
        val moves = IssuedMoves()
        val scroll = ScrollMovement()
        scroll.sample(0, automatic = false)
        moves.readerNavigated()
        val tapped = moves.readerNavigationGeneration()
        val capture = CompletableDeferred<Unit>()
        var opened = false
        val pending = launch(start = CoroutineStart.UNDISPATCHED) {
            runShortcutAfterCapture(
                stillCurrent = { moves.readerNavigationGeneration() == tapped },
                capture = { capture.await() },
                open = { opened = true },
            )
        }

        assertTrue(scroll.sample(120, automatic = false))
        moves.scrolled(nowMs = 2_000)
        capture.complete(Unit)
        pending.join()
        assertTrue(opened)

        opened = false
        runShortcutAfterCapture(
            stillCurrent = { moves.readerNavigationGeneration() == tapped },
            capture = { moves.readerNavigated() },
            open = { opened = true },
        )
        assertFalse(opened)
    }

    @Test
    fun `a pinned tap cannot use an origin captured after navigation`() = runTest {
        val capture = CompletableDeferred<Locator?>()
        var navigationGeneration = 3
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            captureBookmarkOriginIfCurrent(
                isCurrent = { navigationGeneration == 3 },
                capture = { capture.await() },
            )
        }

        navigationGeneration++
        capture.complete(origin)

        assertEquals(null, pending.await())
    }

    @Test
    fun `a stale or active visit cannot open pinned fallback bookmarks`() {
        assertFalse(pinnedBookmarkFallbackAllowed(false, null))
        assertFalse(pinnedBookmarkFallbackAllowed(true, SourcePeek(origin)))
        assertTrue(pinnedBookmarkFallbackAllowed(true, null))
    }

    @Test
    fun `a scrolled origin does not borrow a native reading order position`() {
        val displayed = origin.copy(locations = Locator.Locations(otherLocations = mapOf("stale" to true)))
        val place = scrolledLocator(displayed, progression = 0.4)

        assertEquals(null, place.locations.position)
        assertEquals(0.4, place.locations.progression!!, 0.0)
        assertTrue(pinnedOriginHasKnownOccurrence(place) { _, _ -> true })
        assertFalse(pinnedOriginHasKnownOccurrence(place) { here, _ -> here.locations.position != null })
    }

    @Test
    fun `occurrence matching requires the same resource before comparing copies`() {
        val anotherResource = origin.copy(href = Url("chapter6.xhtml")!!)
        val fragment = origin.copy(href = Url("chapter5.xhtml#p42")!!)

        assertTrue(sameReadingOrderOccurrence(origin, origin) { false })
        assertTrue(sameReadingOrderOccurrence(fragment, origin) { false })
        assertFalse(sameReadingOrderOccurrence(origin, origin) { true })
        assertFalse(sameReadingOrderOccurrence(origin, anotherResource) { false })
    }

    @Test
    fun `Return can match a position-only origin by locator comparison`() {
        val placeOnlyOrigin = origin.copy(locations = Locator.Locations(otherLocations = mapOf("stable" to true)))
        var compared = false

        assertTrue(
            returnPlaceShown(
                origin = placeOnlyOrigin,
                here = origin,
                viewportShown = false,
                sameOccurrence = { _, _ -> true },
                showsPlace = { _, _ -> compared = true; true },
            ),
        )
        assertTrue(compared)
        assertFalse(
            returnPlaceShown(
                origin = placeOnlyOrigin,
                here = origin,
                viewportShown = true,
                sameOccurrence = { _, _ -> false },
                showsPlace = { _, _ -> false },
            ),
        )
    }

    @Test
    fun `progression changes after reflow do not replace viewport verification`() {
        val before = origin.copy(locations = Locator.Locations(progression = 0.2))
        val after = origin.copy(locations = Locator.Locations(progression = 0.7))

        assertTrue(
            returnPlaceShown(
                origin = before,
                here = after,
                viewportShown = true,
                sameOccurrence = { _, _ -> true },
                showsPlace = { _, _ -> false },
            ),
        )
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

        val anchoredOrigin = origin.copy(href = Url("chapter5.xhtml#p42")!!)
        window.arrived(anchoredOrigin, 450)
        assertTrue(window.settling(451, origin))

        window.arrived(origin, 500)
        assertFalse(window.settling(3_000, origin))
    }

    @Test
    fun `an explicit new move can retire a superseded Return marker`() {
        val window = PeekReturnWindow()
        window.arrived(origin, 100)
        window.supersede(origin)
        window.clear()

        assertEquals(origin, window.currentSupersededOrigin())
        assertTrue(window.suppressesSuperseded(origin.copy(href = Url("chapter5.xhtml#p42")!!)))
        assertTrue(window.suppressesSuperseded(origin))
        assertFalse(window.settling(3_000, origin))

        window.navigationStarted(NavigatorPositionEvent.LOCAL_JUMP)
        assertEquals(null, window.supersededOrigin)
    }

    @Test
    fun `late pin arrivals are suppressed until a new reader navigation`() {
        val window = PeekReturnWindow()
        val pinned = origin.copy(href = Url("chapter8.xhtml#map")!!)
        window.outboundAccepted(pinned)

        assertTrue(window.suppressesOutbound(pinned.copy(href = Url("chapter8.xhtml")!!)))
        assertEquals(pinned, window.currentOutboundTarget())
        window.navigationStarted(NavigatorPositionEvent.LOCAL_JUMP)
        assertFalse(window.suppressesOutbound(pinned))
        assertEquals(null, window.currentOutboundTarget())
    }

    @Test
    fun `a Return settle window ends when the reader starts a newer navigation`() {
        val window = PeekReturnWindow()
        window.arrived(origin, now = 100, navigationGeneration = 7)

        assertTrue(window.settling(101, origin, navigationGeneration = 7))
        assertFalse(window.settling(102, origin, navigationGeneration = 8))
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
                    failed = { if (current) failures++ },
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
    fun `an accepted bookmark jump that times out keeps Return available`() = runTest {
        var peek: SourcePeek? = null
        val result = visitPinnedBookmark(
            target = origin.copy(href = Url("map.xhtml")!!),
            origin = origin,
            start = {
                peek = SourcePeek(it, bookmark = SourcePeek.BookmarkVisit(23))
                true
            },
            navigate = {
                withTimeoutOrNull(1L) { awaitCancellation() }
                PinnedBookmarkVisitResult.RETURN_AVAILABLE
            },
            end = { peek = null },
        )

        assertEquals(PinnedBookmarkVisitResult.RETURN_AVAILABLE, result)
        assertEquals(origin, peek?.origin)
    }

    @Test
    fun `cancellation during an accepted pinned jump ends the visit`() = runTest {
        var ended = false
        val result = withTimeoutOrNull(1L) {
            visitPinnedBookmark(
                target = origin.copy(href = Url("map.xhtml")!!),
                origin = origin,
                start = { true },
                navigate = { awaitCancellation() },
                end = { ended = true },
            )
        }

        assertEquals(null, result)
        assertTrue(ended)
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
        assertEquals(returning, returning.turned())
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
