package com.chmouel.liseur.ui.reading

import androidx.compose.ui.graphics.Color
import com.chmouel.liseur.data.settings.formatHex
import com.chmouel.liseur.data.settings.parseHexColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class HsvColorPickerTest {

    @Test
    fun `HSV to RGB matches primary, secondary, and achromatic colours`() {
        assertEquals(Color(0xFFFF0000), HsvColor(0f, 1f, 1f).toColor())
        assertEquals(Color(0xFFFFFF00), HsvColor(60f, 1f, 1f).toColor())
        assertEquals(Color(0xFF00FF00), HsvColor(120f, 1f, 1f).toColor())
        assertEquals(Color(0xFF00FFFF), HsvColor(180f, 1f, 1f).toColor())
        assertEquals(Color(0xFF0000FF), HsvColor(240f, 1f, 1f).toColor())
        assertEquals(Color(0xFFFF00FF), HsvColor(300f, 1f, 1f).toColor())
        assertEquals(Color(0xFFFFFFFF), HsvColor(180f, 0f, 1f).toColor())
        assertEquals(Color(0xFF000000), HsvColor(210f, 0.8f, 0f).toColor())
    }

    @Test
    fun `RGB to HSV to Hex round-trips accurately across palette colours`() {
        val hexes = listOf(
            "#14131C",
            "#D8CBB8",
            "#4CAF50",
            "#2196F3",
            "#FF9800",
            "#E91E63",
            "#9C27B0",
            "#000000",
            "#FFFFFF",
            "#808080",
        )
        for (hex in hexes) {
            val parsed = parseHexColor(hex)
            assertNotNull(parsed)
            val roundTripped = formatHex(parsed!!.toHsv().toColor())
            assertEquals("round-trip for $hex", hex, roundTripped)
        }
    }

    @Test
    fun `toHsv preserves fallback hue and saturation on black and greys`() {
        val fromBlack = Color(0xFF000000).toHsv(fallbackHue = 225f, fallbackSaturation = 0.7f)
        assertEquals(225f, fromBlack.hue, 1e-4f)
        assertEquals(0.7f, fromBlack.saturation, 1e-4f)
        assertEquals(0f, fromBlack.value, 1e-4f)

        val fromGrey = Color(0xFF808080).toHsv(fallbackHue = 140f, fallbackSaturation = 0.5f)
        assertEquals(140f, fromGrey.hue, 1e-4f)
        assertEquals(0f, fromGrey.saturation, 1e-4f)
        assertEquals(128f / 255f, fromGrey.value, 1e-3f)
    }

    @Test
    fun `normalizeHue wraps negative and over-range angles into 0 to 360`() {
        assertEquals(0f, normalizeHue(360f), 1e-4f)
        assertEquals(330f, normalizeHue(-30f), 1e-4f)
        assertEquals(45f, normalizeHue(405f), 1e-4f)
        assertEquals(0f, normalizeHue(-360f), 1e-4f)
    }

    @Test
    fun `wheel point mapping clamps outside radius and round-trips inside wheel`() {
        val cx = 100f
        val cy = 100f
        val radius = 80f

        // Cardinal directions: 0° (+X), 90° (+Y), 180° (-X), 270° (-Y)
        val (hRight, sRight) = wheelPointToHueSaturation(cx + radius, cy, cx, cy, radius)
        assertEquals(0f, hRight, 1e-3f)
        assertEquals(1f, sRight, 1e-3f)

        val (hDown, sDown) = wheelPointToHueSaturation(cx, cy + radius / 2f, cx, cy, radius)
        assertEquals(90f, hDown, 1e-3f)
        assertEquals(0.5f, sDown, 1e-3f)

        val (hUp, sUp) = wheelPointToHueSaturation(cx, cy - radius, cx, cy, radius)
        assertEquals(270f, hUp, 1e-3f)
        assertEquals(1f, sUp, 1e-3f)

        // Wheel center returns saturation 0 and preserves fallback hue
        val (hCenter, sCenter) = wheelPointToHueSaturation(
            cx,
            cy,
            cx,
            cy,
            radius,
            fallbackHue = 210f,
        )
        assertEquals(210f, hCenter, 1e-3f)
        assertEquals(0f, sCenter, 1e-3f)

        // Outside the wheel clamps saturation to 1.0 while preserving angle
        val (hFar, sFar) = wheelPointToHueSaturation(cx - radius * 3f, cy, cx, cy, radius)
        assertEquals(180f, hFar, 1e-3f)
        assertEquals(1f, sFar, 1e-3f)

        // Round-trip arbitrary hue/saturation
        val (px, py) = hueSaturationToWheelPoint(240f, 0.65f, cx, cy, radius)
        val (hBack, sBack) = wheelPointToHueSaturation(px, py, cx, cy, radius)
        assertEquals(240f, hBack, 1e-2f)
        assertEquals(0.65f, sBack, 1e-3f)

        // Zero radius returns origin safely
        assertEquals(0f to 0f, wheelPointToHueSaturation(cx + 10f, cy + 10f, cx, cy, 0f))
    }
}
