package com.chmouel.liseur.tts

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DockedPlayerTest {
    @Test
    fun `a tall problem on a short screen leaves the player reserve unchanged`() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val heights = IntArray(2)
            controller.get().setContent {
                Column {
                    repeat(2) { index ->
                        DockedPlayer(
                            modifier = Modifier.heightIn(max = 160.dp),
                            overlays = { if (index == 1) Box(Modifier.size(120.dp)) },
                        ) {
                            Box(Modifier.size(96.dp).onSizeChanged { heights[index] = it.height })
                        }
                    }
                }
            }
            controller.visible()
            assertTrue(heights[0] > 0)
            assertEquals(heights[0], heights[1])
        }
    }
}
