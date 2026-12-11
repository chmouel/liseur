package com.chmouel.liseur.reader

import com.chmouel.liseur.data.settings.ReaderTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class NightImageDimTest {

    @Test
    fun `imageDimFactor returns 1 on light themes, e-ink, or when disabled`() {
        assertEquals(1.0f, imageDimFactor(ReaderTheme.LIGHT, dimImagesInDark = true, eInk = false), 0f)
        assertEquals(1.0f, imageDimFactor(ReaderTheme.SEPIA, dimImagesInDark = true, eInk = false), 0f)
        assertEquals(1.0f, imageDimFactor(ReaderTheme.DARK, dimImagesInDark = false, eInk = false), 0f)
        assertEquals(1.0f, imageDimFactor(ReaderTheme.NOCTURNE, dimImagesInDark = false, eInk = false), 0f)
        assertEquals(1.0f, imageDimFactor(ReaderTheme.DARK, dimImagesInDark = true, eInk = true), 0f)
        assertEquals(1.0f, imageDimFactor(ReaderTheme.NOCTURNE, dimImagesInDark = true, eInk = true), 0f)
    }

    @Test
    fun `imageDimFactor dims night themes to 0_65 and standard dark themes to 0_80`() {
        for (night in listOf(ReaderTheme.NOCTURNE, ReaderTheme.NIGHT_RED, ReaderTheme.AMBER)) {
            assertEquals(0.65f, imageDimFactor(night, dimImagesInDark = true, eInk = false), 0f)
        }
        for (dark in listOf(
            ReaderTheme.DARK,
            ReaderTheme.BLACK,
            ReaderTheme.CHARCOAL,
            ReaderTheme.TWILIGHT,
            ReaderTheme.CONSOLE,
            ReaderTheme.MIDNIGHT,
        )) {
            assertEquals(0.80f, imageDimFactor(dark, dimImagesInDark = true, eInk = false), 0f)
        }
        val dimCustom = ReaderTheme.Custom(0x000000, 0x6E5A44)
        assertEquals(0.65f, imageDimFactor(dimCustom, dimImagesInDark = true, eInk = false), 0f)
        val highContrastDarkCustom = ReaderTheme.Custom(0x000000, 0xFFFFFF)
        assertEquals(0.80f, imageDimFactor(highContrastDarkCustom, dimImagesInDark = true, eInk = false), 0f)
    }

    @Test
    fun `scriptFor removes style element when factor is at or above 0_995`() {
        for (factor in listOf(0.995f, 0.999f, 1.0f, 1.5f, Float.NaN)) {
            val script = NightImageDim.scriptFor(factor)
            assertTrue(script.contains("if(!parent||document.readyState==='loading')return 'loading';"))
            assertTrue(script.contains("data-liseur-night-images=\"1\""))
            assertTrue(script.contains("removeChild"))
            assertTrue(script.contains("return 'ok';"))
            assertFalse(script.contains("filter: brightness"))
        }
        val belowEpsilon = NightImageDim.scriptFor(0.994f)
        assertTrue(belowEpsilon.contains("filter: brightness(0.99) !important;"))
    }

    @Test
    fun `scriptFor injects namespace-aware guarded CSS targeting document head or documentElement`() {
        val prevLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            val script = NightImageDim.scriptFor(0.65f)
            assertTrue(script.contains("document.head||document.documentElement"))
            assertTrue(script.contains("if(!parent||document.readyState==='loading')return 'loading';"))
            assertTrue(
                script.contains(
                    "parent.namespaceURI?document.createElementNS(parent.namespaceURI,'style'):document.createElement('style')",
                ),
            )
            assertTrue(script.contains("data-liseur-night-images"))
            assertTrue(
                script.contains(
                    "img:not(svg img), video:not(svg video), svg:not(svg svg) { filter: brightness(0.65) !important; }",
                ),
            )
            assertTrue(script.contains("if(el.textContent!==css)el.textContent=css;"))
            assertTrue(script.contains("return 'ok';"))
            assertFalse(script.contains("0,65"))
        } finally {
            Locale.setDefault(prevLocale)
        }
    }
}
