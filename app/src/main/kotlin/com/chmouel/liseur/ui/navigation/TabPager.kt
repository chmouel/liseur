package com.chmouel.liseur.ui.navigation

import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private object TabPageNestedScroll : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        Offset(available.x, 0f)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        Velocity(available.x, 0f)
}

/** The tabs the pager swipes between, in order. Settings is never part of the swipe. */
fun swipeableTabs(hasSeries: Boolean): List<MainTab> = buildList {
    add(MainTab.HOME)
    add(MainTab.LIBRARY)
    if (hasSeries) add(MainTab.SERIES)
    add(MainTab.STATS)
}

/** Pager page index for this tab, or -1 when it is not in the pager. */
fun MainTab.swipeIndex(hasSeries: Boolean): Int = swipeableTabs(hasSeries).indexOf(this)

/** The tab at a pager page index. */
fun swipeTabAt(index: Int, hasSeries: Boolean): MainTab = swipeableTabs(hasSeries).getOrElse(index) { MainTab.HOME }

/**
 * A horizontal pager whose pages are the main tabs.
 *
 * Bidirectional sync: when [currentTab] changes from outside (bar tap,
 * back), the pager scrolls to match; when the user swipes and the pager
 * settles, [onTabChanged] fires.
 *
 * On e-ink the pager jumps without animation and uses a snap fling spec.
 */
@Composable
fun TabPager(
    pagerState: PagerState,
    currentTab: MainTab,
    hasSeries: Boolean,
    eInk: Boolean,
    onTabChanged: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
    userScrollEnabled: Boolean = true,
    pageContent: @Composable (MainTab) -> Unit,
) {
    val updatedTab by rememberUpdatedState(currentTab)
    val updatedCallback by rememberUpdatedState(onTabChanged)
    // True while a programmatic scroll is in flight, so the settled-page
    // collector does not echo the change back to the host.
    var syncing by remember { mutableStateOf(false) }

    // Outside change (bar tap) -> pager follows.
    LaunchedEffect(currentTab, hasSeries) {
        val targetTab = currentTab
        val target = targetTab.swipeIndex(hasSeries)
        if (target >= 0 && (target != pagerState.currentPage || pagerState.currentPageOffsetFraction != 0f)) {
            syncing = true
            try {
                if (eInk) pagerState.scrollToPage(target) else pagerState.animateScrollToPage(target)
            } finally {
                syncing = false
                // Only reconcile when a user gesture interrupted THIS
                // request. If a newer tab selection superseded it
                // (updatedTab moved on), let the new effect handle it.
                if (updatedTab == targetTab) {
                    val actual = swipeTabAt(pagerState.settledPage, hasSeries)
                    if (actual != targetTab) updatedCallback(actual)
                }
            }
        }
    }

    // Swipe settled -> tell the host.
    LaunchedEffect(pagerState, hasSeries) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                if (syncing) return@collect
                val tab = swipeTabAt(page, hasSeries)
                if (tab != updatedTab) updatedCallback(tab)
            }
    }

    val scope = rememberCoroutineScope()
    val eInkSwipe = if (eInk && userScrollEnabled) {
        Modifier.pointerInput(pagerState, hasSeries) {
            val threshold = 48.dp.toPx()
            val pageCount = swipeableTabs(hasSeries).size
            while (true) {
                val totalDrag = awaitPointerEventScope {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var drag = 0f
                    val slop = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                        change.consume()
                        drag += over
                    }
                    if (slop != null) {
                        horizontalDrag(slop.id) { change ->
                            drag += change.positionChange().x
                            change.consume()
                        }
                    }
                    drag
                }
                val current = pagerState.currentPage
                val target = when {
                    totalDrag < -threshold -> (current + 1).coerceAtMost(pageCount - 1)
                    totalDrag > threshold -> (current - 1).coerceAtLeast(0)
                    else -> current
                }
                if (target != current) {
                    scope.launch { pagerState.scrollToPage(target) }
                }
            }
        }
    } else {
        Modifier
    }

    HorizontalPager(
        state = pagerState,
        modifier = modifier.then(eInkSwipe),
        userScrollEnabled = !eInk && userScrollEnabled,
        pageNestedScrollConnection = TabPageNestedScroll,
        flingBehavior = if (eInk) {
            PagerDefaults.flingBehavior(pagerState, snapAnimationSpec = snap())
        } else {
            PagerDefaults.flingBehavior(pagerState)
        },
        key = { page -> swipeTabAt(page, hasSeries) },
    ) { page ->
        pageContent(swipeTabAt(page, hasSeries))
    }
}
