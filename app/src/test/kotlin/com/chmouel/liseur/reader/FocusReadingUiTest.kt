package com.chmouel.liseur.reader

import com.chmouel.liseur.data.settings.TapLayout
import com.chmouel.liseur.reader.chrome.ReaderTapZones
import com.chmouel.liseur.reader.chrome.focusSentenceFontSizeSp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.shared.publication.ReadingProgression as PublicationReadingProgression

class FocusReadingUiTest {

    @Test
    fun `FocusPageBlur enables blur on LCD and skips blur on e-ink`() {
        assertTrue(FocusPageBlur.shouldBlur(active = true, eInk = false))
        assertFalse(FocusPageBlur.shouldBlur(active = true, eInk = true))
        assertFalse(FocusPageBlur.shouldBlur(active = false, eInk = false))
        assertFalse(FocusPageBlur.shouldBlur(active = false, eInk = true))
    }

    @Test
    fun `FocusPageBlur script injects and removes blur style`() {
        val apply = FocusPageBlur.scriptFor(blur = true)
        assertTrue(apply.contains(FocusPageBlur.STYLE_ATTR))
        assertTrue(apply.contains("filter: blur("))

        val remove = FocusPageBlur.scriptFor(blur = false)
        assertTrue(remove.contains(FocusPageBlur.STYLE_ATTR))
        assertTrue(remove.contains("removeChild"))
    }

    @Test
    fun `focusSentenceFontSizeSp scales gently down for long sentences and stays within bounds`() {
        val normal = focusSentenceFontSizeSp(readerFontSize = 1.0, charCount = 80)
        val mediumLong = focusSentenceFontSizeSp(readerFontSize = 1.0, charCount = 260)
        val veryLong = focusSentenceFontSizeSp(readerFontSize = 1.0, charCount = 450)
        assertTrue(normal > mediumLong)
        assertTrue(mediumLong > veryLong)

        val tinyReader = focusSentenceFontSizeSp(readerFontSize = 0.5, charCount = 500)
        val hugeReader = focusSentenceFontSizeSp(readerFontSize = 3.0, charCount = 20)
        assertTrue(tinyReader >= 16f)
        assertTrue(hugeReader <= 36f)
    }

    @Test
    fun `focus tap zones step backward and forward on sides and reveal chrome in center`() {
        val width = 1080f
        val height = 2400f
        val density = 3f
        val layout = TapLayout()

        // LTR: left = previous, center = chrome, right = next
        assertEquals(
            ReaderTapZones.Action.Turn(forward = false),
            ReaderTapZones.actionAt(x = 100f, y = 1200f, width = width, height = height, density = density, scrolling = false, layout = layout, rtl = false),
        )
        assertEquals(
            ReaderTapZones.Action.Chrome,
            ReaderTapZones.actionAt(x = 540f, y = 1200f, width = width, height = height, density = density, scrolling = false, layout = layout, rtl = false),
        )
        assertEquals(
            ReaderTapZones.Action.Turn(forward = true),
            ReaderTapZones.actionAt(x = 980f, y = 1200f, width = width, height = height, density = density, scrolling = false, layout = layout, rtl = false),
        )

        // RTL: left = next, right = previous
        assertEquals(
            ReaderTapZones.Action.Turn(forward = true),
            ReaderTapZones.actionAt(x = 100f, y = 1200f, width = width, height = height, density = density, scrolling = false, layout = layout, rtl = true),
        )
        assertEquals(
            ReaderTapZones.Action.Turn(forward = false),
            ReaderTapZones.actionAt(x = 980f, y = 1200f, width = width, height = height, density = density, scrolling = false, layout = layout, rtl = true),
        )
    }

    @Test
    fun `isFocusReadingRtl detects RTL immediately from navigator overflow or publication metadata`() {
        // Live navigator progression takes precedence when attached (no endpaper needed).
        assertTrue(
            isFocusReadingRtl(
                navigatorProgression = ReadingProgression.RTL,
                publicationProgression = PublicationReadingProgression.LTR,
            ),
        )
        assertFalse(
            isFocusReadingRtl(
                navigatorProgression = ReadingProgression.LTR,
                publicationProgression = PublicationReadingProgression.RTL,
            ),
        )

        // Falls back to publication metadata before the navigator attaches.
        assertTrue(
            isFocusReadingRtl(
                navigatorProgression = null,
                publicationProgression = PublicationReadingProgression.RTL,
            ),
        )
        assertFalse(
            isFocusReadingRtl(
                navigatorProgression = null,
                publicationProgression = PublicationReadingProgression.LTR,
            ),
        )
        assertFalse(
            isFocusReadingRtl(
                navigatorProgression = null,
                publicationProgression = null,
            ),
        )
    }
}
