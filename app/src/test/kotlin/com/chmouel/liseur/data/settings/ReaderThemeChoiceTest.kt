package com.chmouel.liseur.data.settings

import androidx.compose.ui.graphics.compositeOver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the reader stored, and what the page ends up being painted in.
 *
 * The two are no longer the same thing: "follow the app" has no colours
 * of its own, and the ids in DataStore predate it. Both facts are load
 * bearing, so both are asserted here.
 */
class ReaderThemeChoiceTest {

    @Test
    fun `a stated theme is that theme, whatever the app is doing`() {
        for (dark in listOf(false, true)) {
            assertEquals(ReaderTheme.LIGHT, ReaderThemeChoice.LIGHT.resolve(dark))
            assertEquals(ReaderTheme.SEPIA, ReaderThemeChoice.SEPIA.resolve(dark))
            assertEquals(ReaderTheme.DARK, ReaderThemeChoice.DARK.resolve(dark))
            assertEquals(ReaderTheme.BLACK, ReaderThemeChoice.BLACK.resolve(dark))
        }
    }

    @Test
    fun `following the app means following it both ways`() {
        assertEquals(ReaderTheme.LIGHT, ReaderThemeChoice.FOLLOW_APP.resolve(false))
        assertEquals(ReaderTheme.DARK, ReaderThemeChoice.FOLLOW_APP.resolve(true))
    }

    @Test
    fun `following the app never lands on Sepia`() {
        // Dark is a lighting condition and the app theme can be read as
        // asking for it. Sepia is a taste, and it cannot.
        for (dark in listOf(false, true)) {
            assertNotEquals(ReaderTheme.SEPIA, ReaderThemeChoice.FOLLOW_APP.resolve(dark))
        }
    }

    @Test
    fun `a warm page on electronic paper falls back to Black`() {
        // The hue is the whole point of these pages, and e-paper draws it
        // as one more grey.
        val hued = ReaderThemeChoice.entries.filter { it.palette?.isHued == true }
        assertEquals(3, hued.size)
        for (choice in hued) {
            assertEquals(choice.palette, choice.resolve(appIsDark = false))
            assertEquals(ReaderTheme.BLACK, choice.resolve(appIsDark = false, eInk = true))
            assertFalse(choice.offeredOn(eInk = true))
            assertTrue(choice.offeredOn(eInk = false))
        }
        for (choice in ReaderThemeChoice.entries - hued.toSet()) {
            assertEquals(choice.resolve(true), choice.resolve(true, eInk = true))
            assertTrue(choice.offeredOn(eInk = true))
        }
    }

    @Test
    fun `everything already stored still reads back as itself`() {
        // These four ids are what earlier versions wrote. Losing any of
        // them would silently reset a reader to Auto on upgrade.
        assertEquals(ReaderThemeChoice.LIGHT, ReaderThemeChoice.fromId("light"))
        assertEquals(ReaderThemeChoice.SEPIA, ReaderThemeChoice.fromId("sepia"))
        assertEquals(ReaderThemeChoice.DARK, ReaderThemeChoice.fromId("dark"))
        assertEquals(ReaderThemeChoice.BLACK, ReaderThemeChoice.fromId("black"))
    }

    @Test
    fun `a reader who never chose gets the app's answer`() {
        assertEquals(ReaderThemeChoice.FOLLOW_APP, ReaderThemeChoice.fromId(null))
        assertEquals(ReaderThemeChoice.FOLLOW_APP, ReaderThemeChoice.fromId("a-theme-we-removed"))
        assertEquals(ReaderThemeChoice.FOLLOW_APP, ReaderThemeChoice.Default)
    }

    @Test
    fun `every choice has an id of its own`() {
        val ids = ReaderThemeChoice.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `custom hex helpers parse and format strictly`() {
        val color = parseHexColor(" #002b36 ")
        assertEquals(androidx.compose.ui.graphics.Color(0xFF002B36), color)
        assertEquals("#002B36", formatHex(color!!))
        assertEquals(androidx.compose.ui.graphics.Color(0xFFA8B5B5), parseHexColor("A8B5B5"))
        assertEquals(null, parseHexColor("#FFF"))
        assertEquals(null, parseHexColor("#FF002B36"))
        assertEquals(null, parseHexColor("##002B36"))
        assertEquals(null, parseHexColor("002B3G"))
    }

    @Test
    fun `a custom theme round trips through its id and resolves on e-ink by lightness`() {
        val darkCustom = ReaderTheme.Custom.fromId("custom:002B36:A8B5B5")!!
        assertEquals("002B36:A8B5B5", darkCustom.pairId)
        assertEquals("custom:002B36:A8B5B5", darkCustom.id)
        assertTrue(darkCustom.isDarkPage)
        assertTrue(darkCustom.isHued)
        assertFalse(darkCustom.isDim)

        val darkChoice = ReaderThemeChoice.fromId(darkCustom.id)
        assertEquals(ReaderThemeChoice.Custom(darkCustom), darkChoice)
        assertFalse(darkChoice.isLowLight)
        assertFalse(darkChoice.offeredOn(eInk = true))
        assertEquals(darkCustom, darkChoice.resolve(appIsDark = false, eInk = false))
        assertEquals(ReaderTheme.BLACK, darkChoice.resolve(appIsDark = false, eInk = true))

        val lightCustom = ReaderTheme.Custom(0xFBF1C7, 0x3C3836)
        assertFalse(lightCustom.isDarkPage)
        val lightChoice = ReaderThemeChoice.Custom(lightCustom)
        assertEquals(ReaderTheme.LIGHT, lightChoice.resolve(appIsDark = true, eInk = true))
    }

    @Test
    fun `a dim custom pair falls back to readable chrome ink`() {
        val unreadable = ReaderTheme.Custom(0x000000, 0x000000)
        assertTrue(unreadable.isDarkPage)
        assertTrue(unreadable.isDim)
        assertEquals(androidx.compose.ui.graphics.Color.White, unreadable.chromeForeground)

        val brightUnreadable = ReaderTheme.Custom(0xFFFFFF, 0xFFFFFF)
        assertFalse(brightUnreadable.isDarkPage)
        assertTrue(brightUnreadable.isDim)
        assertEquals(androidx.compose.ui.graphics.Color.Black, brightUnreadable.chromeForeground)
    }

    @Test
    fun `custom theme faded ink never drops below AA contrast on mid-grey or light pages`() {
        // #606060 / #FFFFFF sits at ~6.29:1, just above the isDim threshold,
        // and #FFFFFF / #000000 at 0.5 alpha composites in sRGB to ~3.98:1.
        for (theme in listOf(
            ReaderTheme.Custom(0x606060, 0xFFFFFF),
            ReaderTheme.Custom(0xFFFFFF, 0x000000),
        )) {
            assertFalse(theme.isDim)
            for (alpha in listOf(0.5f, 0.6f, 0.75f, 0.82f)) {
                val faded = theme.faded(alpha)
                val composited = faded.compositeOver(theme.background)
                val ratio = com.chmouel.liseur.ui.theme.contrastRatio(composited, theme.background)
                assertTrue("theme=${theme.pairId} alpha=$alpha dropped contrast to $ratio", ratio >= 4.5)
            }
        }
    }

    @Test
    fun `a malformed custom id is rejected as a choice`() {
        for (raw in listOf(
            "custom:002B36",
            "custom:002B36:FFF",
            "custom:FF002B36:A8B5B5",
            "custom:002B36:FFA8B5B5",
            "custom:002B36:A8B5BG",
        )) {
            assertEquals(ReaderThemeChoice.FOLLOW_APP, ReaderThemeChoice.fromId(raw))
            assertEquals(null, ReaderTheme.Custom.fromId(raw))
        }
    }

    @Test
    fun `hex input normalization preserves overlong and malformed input for validation`() {
        assertEquals("FF002B36", com.chmouel.liseur.ui.reading.sanitizeHexInput(" #ff002b36 "))
        assertEquals(null, parseHexColor(com.chmouel.liseur.ui.reading.sanitizeHexInput("#FF002B36")))
        assertEquals("002B3G", com.chmouel.liseur.ui.reading.sanitizeHexInput("#002b3g"))
        assertEquals(null, parseHexColor(com.chmouel.liseur.ui.reading.sanitizeHexInput("#002b3g")))
        assertEquals("002B36", com.chmouel.liseur.ui.reading.sanitizeHexInput(" #002b36 "))
    }
}
