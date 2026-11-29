package com.chmouel.liseur.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class EInkSheetDismissConnectionTest {

    @Test
    fun `pulling down past the distance threshold dismisses once`() = runTest {
        var dismissals = 0
        val connection = EInkSheetDismissConnection(distancePx = 100f, velocityPxPerSecond = 500f) {
            dismissals++
        }

        connection.onPostScroll(Offset.Zero, Offset(0f, 60f), NestedScrollSource.UserInput)
        assertEquals(0, dismissals)

        connection.onPostScroll(Offset.Zero, Offset(0f, 50f), NestedScrollSource.UserInput)
        assertEquals(1, dismissals)

        // Further drag events and release in the same gesture do not fire again.
        connection.onPostScroll(Offset.Zero, Offset(0f, 50f), NestedScrollSource.UserInput)
        connection.onPostFling(Velocity.Zero, Velocity(0f, 900f))
        assertEquals(1, dismissals)
    }

    @Test
    fun `a short downward flick dismisses on release`() = runTest {
        var dismissals = 0
        val connection = EInkSheetDismissConnection(distancePx = 100f, velocityPxPerSecond = 500f) {
            dismissals++
        }

        connection.onPostScroll(Offset.Zero, Offset(0f, 30f), NestedScrollSource.UserInput)
        assertEquals(0, dismissals)

        connection.onPostFling(Velocity.Zero, Velocity(0f, 600f))
        assertEquals(1, dismissals)
    }

    @Test
    fun `a short downward flick still dismisses when fling decay reports consumed velocity`() = runTest {
        var dismissals = 0
        val connection = EInkSheetDismissConnection(distancePx = 100f, velocityPxPerSecond = 500f) {
            dismissals++
        }

        connection.onPostScroll(Offset.Zero, Offset(0f, 30f), NestedScrollSource.UserInput)
        connection.onPostFling(Velocity(0f, 80f), Velocity(0f, 600f))
        assertEquals(1, dismissals)
    }

    @Test
    fun `a slow short drag does not dismiss`() = runTest {
        var dismissals = 0
        val connection = EInkSheetDismissConnection(distancePx = 100f, velocityPxPerSecond = 500f) {
            dismissals++
        }

        connection.onPostScroll(Offset.Zero, Offset(0f, 60f), NestedScrollSource.UserInput)
        connection.onPostFling(Velocity.Zero, Velocity(0f, 100f))
        assertEquals(0, dismissals)
    }

    @Test
    fun `scrolling a child list back to the top does not dismiss in the same gesture`() = runTest {
        var dismissals = 0
        val connection = EInkSheetDismissConnection(distancePx = 100f, velocityPxPerSecond = 500f) {
            dismissals++
        }

        // Child consumes downward scroll while returning to the top.
        connection.onPostScroll(Offset(0f, 80f), Offset.Zero, NestedScrollSource.UserInput)
        // Leftover drag and fling after hitting the top of the list.
        connection.onPostScroll(Offset.Zero, Offset(0f, 150f), NestedScrollSource.UserInput)
        connection.onPostFling(Velocity.Zero, Velocity(0f, 900f))
        assertEquals(0, dismissals)

        // A fresh downward pull once already at the top dismisses.
        connection.onPostScroll(Offset.Zero, Offset(0f, 110f), NestedScrollSource.UserInput)
        assertEquals(1, dismissals)
    }

    @Test
    fun `reversing upward cancels partial downward pull`() = runTest {
        var dismissals = 0
        val connection = EInkSheetDismissConnection(distancePx = 100f, velocityPxPerSecond = 500f) {
            dismissals++
        }

        connection.onPostScroll(Offset.Zero, Offset(0f, 70f), NestedScrollSource.UserInput)
        connection.onPostScroll(Offset.Zero, Offset(0f, -70f), NestedScrollSource.UserInput)
        connection.onPostScroll(Offset.Zero, Offset(0f, 70f), NestedScrollSource.UserInput)
        assertEquals(0, dismissals)
    }

    @Test
    fun `fling momentum hitting the top does not accumulate toward dismissal`() = runTest {
        var dismissals = 0
        val connection = EInkSheetDismissConnection(distancePx = 100f, velocityPxPerSecond = 500f) {
            dismissals++
        }

        connection.onPostScroll(Offset.Zero, Offset(0f, 200f), NestedScrollSource.SideEffect)
        connection.onPostFling(Velocity.Zero, Velocity(0f, 900f))
        assertEquals(0, dismissals)
    }
}
