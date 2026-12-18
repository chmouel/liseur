package com.chmouel.liseur.ui.navigation

import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

private object TabPageNestedScroll : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        Offset(available.x, 0f)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        Velocity(available.x, 0f)
}

/** The tabs the pager swipes between, in order. */
fun swipeableTabs(hasSeries: Boolean): List<MainTab> = buildList {
    add(MainTab.HOME)
    add(MainTab.LIBRARY)
    if (hasSeries) add(MainTab.SERIES)
    add(MainTab.STATS)
    add(MainTab.SETTINGS)
}

fun MainTab.swipeIndex(hasSeries: Boolean): Int = swipeableTabs(hasSeries).indexOf(this)

fun swipeTabAt(index: Int, hasSeries: Boolean): MainTab = swipeableTabs(hasSeries).getOrElse(index) { MainTab.HOME }

/**
 * A horizontal pager whose pages are the main tabs.
 *
 * Bidirectional sync: when [currentTab] changes from outside (bar tap,
 * back), the pager scrolls to match; when the user swipes and the pager
 * settles, [onTabChanged] fires.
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
    val updatedCallback by rememberUpdatedState(onTabChanged)
    // Resolve the requested tab before observing swipes. The old settled index
    // can mean a different tab when the Series page first appears.
    LaunchedEffect(pagerState, currentTab, hasSeries) {
        val target = currentTab.swipeIndex(hasSeries)
        if (target < 0) return@LaunchedEffect
        if (target != pagerState.currentPage || pagerState.currentPageOffsetFraction != 0f) {
            try {
                if (eInk) pagerState.scrollToPage(target) else pagerState.animateScrollToPage(target)
            } catch (_: CancellationException) {
                // A drag can interrupt the animation. A newer selection cancels this effect entirely.
                ensureActive()
            }
        }
        snapshotFlow { if (pagerState.isScrollInProgress) null else pagerState.settledPage }
            .collect { page ->
                if (page == null) return@collect
                val tab = swipeTabAt(page, hasSeries)
                if (tab != currentTab) updatedCallback(tab)
            }
    }

    val scope = rememberCoroutineScope()
    val eInkSwipe = if (eInk && userScrollEnabled) {
        Modifier.pointerInput(pagerState, hasSeries) {
            val threshold = 48.dp.toPx()
            val pageCount = pagerState.pageCount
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
        key = { page -> swipeTabAt(page, hasSeries) },
    ) { page ->
        pageContent(swipeTabAt(page, hasSeries))
    }
}
