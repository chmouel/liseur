package com.chmouel.liseur.reader

import com.chmouel.liseur.data.db.AnnotationKind
import com.chmouel.liseur.data.db.BookAnnotation
import com.chmouel.liseur.readaloud.withoutListeningMetadata
import com.chmouel.liseur.reader.annotations.locator
import com.chmouel.liseur.reader.progress.ResourceAnchor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.publication.Locator

private const val PINNED_VISIT_WAIT_MS = 8_000L

internal fun pinnedTarget(
    bookmark: BookAnnotation?,
    bookId: String,
    paths: List<String>,
    byProgression: (Double) -> Locator?,
): Locator? {
    if (bookmark == null || bookmark.bookId != bookId || bookmark.kind != AnnotationKind.BOOKMARK.name) return null
    val place = bookmark.locator()
    val target = ResourceAnchor.passageIn(place, paths)
        ?: ResourceAnchor.approximateTarget(place, bookmark.totalProgression, paths, byProgression)
    return target?.withoutListeningMetadata()
}

internal enum class PinnedBookmarkVisitResult { REFUSED, ARRIVED, RETURN_AVAILABLE }

internal data class PinnedBookmarkOriginSnapshot(
    val nativeLocator: Locator,
    val observedLocator: Locator?,
    val layoutGeneration: Int,
    val moveGeneration: Int,
    val dragAt: Long,
    val webView: Any?,
    val webUrl: String?,
    val scrollOffset: Int?,
) {
    fun stillMatches(current: PinnedBookmarkOriginSnapshot): Boolean =
        nativeLocator == current.nativeLocator && observedLocator == current.observedLocator &&
            layoutGeneration == current.layoutGeneration && moveGeneration == current.moveGeneration &&
            dragAt == current.dragAt && webView === current.webView && webUrl == current.webUrl &&
            scrollOffset == current.scrollOffset
}

internal fun bookmarkVisitCaptureIsCurrent(captured: SourcePeek?, current: SourcePeek?): Boolean =
    captured == null || (
        captured.bookmark != null && current?.bookmark === captured.bookmark &&
            current.origin == captured.origin && current.returning == captured.returning
    )

internal fun bookmarkVisitForCapture(current: SourcePeek?): SourcePeek? =
    current?.takeIf { it.bookmark != null }

internal suspend fun captureBookmarkOriginIfCurrent(
    isCurrent: () -> Boolean,
    capture: suspend () -> Locator?,
): Locator? {
    if (!isCurrent()) return null
    val origin = capture() ?: return null
    return origin.takeIf { isCurrent() }
}

internal fun pinnedBookmarkFallbackAllowed(navigationIsCurrent: Boolean, peek: SourcePeek?): Boolean =
    navigationIsCurrent && peek == null

internal fun pinnedOriginHasKnownOccurrence(
    origin: Locator,
    sameOccurrence: (Locator, Locator) -> Boolean,
): Boolean = sameOccurrence(origin, origin)

internal typealias PinnedBookmarkNavigate = suspend (
    EpubNavigatorFragment,
    Locator,
    NavigatorPositionEvent,
    SourcePeek.BookmarkVisit,
) -> PinnedBookmarkVisitResult

internal fun pinnedBookmarkTap(
    scope: CoroutineScope,
    opening: Mutex,
    navigator: () -> EpubNavigatorFragment?,
    navigationGeneration: () -> Int,
    page: () -> Int?,
    companion: ReaderCompanion?,
    annotations: ReaderAnnotationActions,
    scrolling: () -> Boolean,
    captureOrigin: suspend (EpubNavigatorFragment) -> Locator?,
    navigate: PinnedBookmarkNavigate,
    openBookmarks: () -> Unit,
    onReturn: () -> Unit,
): () -> Unit = {
    val tappedNavigator = navigator()
    val tappedGeneration = navigationGeneration()
    if (tappedNavigator == null || companion == null) {
        openBookmarks()
    } else if (companion.peek.value != null) {
        onReturn()
    } else if (opening.tryLock()) {
        scope.launch {
            try {
                val nav = tappedNavigator
                fun requestIsCurrent() = navigator() === nav && navigationGeneration() == tappedGeneration
                if (!requestIsCurrent()) return@launch
                val target = annotations.pinnedTarget()
                if (!requestIsCurrent()) return@launch
                if (target == null) {
                    openBookmarks()
                    return@launch
                }
                val alreadyThere = withTimeoutOrNull(PINNED_VISIT_WAIT_MS) {
                    // Check whether the pin is already shown before taking
                    // the return origin. The origin is captured last, so a
                    // turn during this WebView check cannot leave it stale.
                    requestIsCurrent() && showsSyncedPlace(nav, target, scrolling(), companion.showsSameOccurrence)
                } == true
                if (!requestIsCurrent()) return@launch
                val result = if (alreadyThere) {
                    PinnedBookmarkVisitResult.ARRIVED
                } else {
                    // Bound origin capture on its own. Landing verification
                    // below has a separate budget, so an accepted jump that
                    // arrives late can keep its Return path available.
                    val origin = withTimeoutOrNull(PINNED_VISIT_WAIT_MS) {
                        captureBookmarkOriginIfCurrent({ requestIsCurrent() }) { captureOrigin(nav) }
                    }
                    if (origin == null || !pinnedOriginHasKnownOccurrence(origin, companion.showsSameOccurrence)) {
                        PinnedBookmarkVisitResult.REFUSED
                    } else {
                        val visit = SourcePeek.BookmarkVisit(page(), target)
                        visitPinnedBookmark(
                            target = target,
                            origin = origin,
                            start = { place -> companion.peek.value == null && companion.startPeek(visit, place) != null },
                            navigate = { place ->
                                navigator()?.takeIf { it === nav && requestIsCurrent() }?.let {
                                    navigate(it, place, NavigatorPositionEvent.LOCAL_JUMP, visit)
                                } ?: PinnedBookmarkVisitResult.REFUSED
                            },
                            end = {
                                companion.peek.value?.takeIf {
                                    it.bookmark === visit && it.phase == SourcePeek.Phase.PEEKING
                                }?.let { companion.endPeek() }
                            },
                        )
                    }
                }
                if (
                    result == PinnedBookmarkVisitResult.REFUSED &&
                    pinnedBookmarkFallbackAllowed(requestIsCurrent(), companion.peek.value)
                ) {
                    openBookmarks()
                }
            } finally {
                opening.unlock()
            }
        }
    }
}

/** Use the settled origin before suspending saves, and resume them if the jump fails. */
internal suspend fun visitPinnedBookmark(
    target: Locator?,
    origin: Locator?,
    start: (Locator) -> Boolean,
    navigate: suspend (Locator) -> PinnedBookmarkVisitResult,
    end: () -> Unit,
): PinnedBookmarkVisitResult {
    if (target == null || origin == null || !start(origin)) return PinnedBookmarkVisitResult.REFUSED
    var keepVisit = false
    try {
        return when (navigate(target)) {
            PinnedBookmarkVisitResult.REFUSED -> PinnedBookmarkVisitResult.REFUSED
            PinnedBookmarkVisitResult.ARRIVED -> {
                keepVisit = true
                PinnedBookmarkVisitResult.ARRIVED
            }
            PinnedBookmarkVisitResult.RETURN_AVAILABLE -> {
                keepVisit = true
                PinnedBookmarkVisitResult.RETURN_AVAILABLE
            }
        }
    } finally {
        if (!keepVisit) end()
    }
}
