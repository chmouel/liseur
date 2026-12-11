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
    fun `a warm page on electronic paper falls back to Black or Light`() {
        // The hue is the whole point of these pages, and e-paper draws it
        // as one more grey.
        val hued = ReaderThemeChoice.entries.filter { it.palette?.isHued == true }
        assertEquals(8, hued.size)
        for (choice in hued) {
            assertEquals(choice.palette, choice.resolve(appIsDark = false))
            val expectedEInk = if (choice.palette!!.isDarkPage) ReaderTheme.BLACK else ReaderTheme.LIGHT
            assertEquals(expectedEInk, choice.resolve(appIsDark = false, eInk = true))
            assertFalse(choice.offeredOn(eInk = true))
            assertTrue(choice.offeredOn(eInk = false))
        }
        for (choice in ReaderThemeChoice.entries - hued.toSet()) {
            assertEquals(choice.resolve(true), choice.resolve(true, eInk = true))
            assertTrue(choice.offeredOn(eInk = true))
        }
    }

    @Test
    fun `lightPresets and darkPresets partition all presets cleanly`() {
        val lights = ReaderTheme.Preset.lightPresets
        val darks = ReaderTheme.Preset.darkPresets
        assertEquals(
            listOf(
                ReaderTheme.LIGHT,
                ReaderTheme.SEPIA,
                ReaderTheme.DAY,
                ReaderTheme.WARM_PAPER,
                ReaderTheme.PARCHMENT,
                ReaderTheme.SAND,
                ReaderTheme.SAGE,
            ),
            lights,
        )
        assertEquals(
            listOf(
                ReaderTheme.DARK,
                ReaderTheme.BLACK,
                ReaderTheme.AMBER,
                ReaderTheme.NIGHT_RED,
                ReaderTheme.CHARCOAL,
                ReaderTheme.TWILIGHT,
                ReaderTheme.CONSOLE,
                ReaderTheme.MIDNIGHT,
                ReaderTheme.NOCTURNE,
            ),
            darks,
        )
        assertTrue(lights.none { it.isDarkPage })
        assertTrue(darks.all { it.isDarkPage })
        assertEquals(ReaderThemeChoice.NOCTURNE, ReaderThemeChoice.fromPreset(ReaderTheme.NOCTURNE))
        assertEquals(ReaderThemeChoice.NOCTURNE, ReaderThemeChoice.fromId("nocturne"))
        assertEquals(ReaderTheme.BLACK, ReaderThemeChoice.NOCTURNE.resolve(appIsDark = true, eInk = true))
        assertFalse(ReaderThemeChoice.NOCTURNE.offeredOn(eInk = true))
    }

    @Test
    fun `isNightTime handles overnight, same-day, and equal windows`() {
        // Overnight 18:00 (1080) to 06:00 (360)
        assertTrue(isNightTime(18 * 60, 18 * 60, 6 * 60))
        assertTrue(isNightTime(23 * 60 + 59, 18 * 60, 6 * 60))
        assertTrue(isNightTime(0, 18 * 60, 6 * 60))
        assertTrue(isNightTime(5 * 60 + 59, 18 * 60, 6 * 60))
        assertFalse(isNightTime(6 * 60, 18 * 60, 6 * 60))
        assertFalse(isNightTime(12 * 60, 18 * 60, 6 * 60))
        assertFalse(isNightTime(17 * 60 + 59, 18 * 60, 6 * 60))

        // Same-day 01:00 (60) to 05:00 (300)
        assertFalse(isNightTime(59, 60, 300))
        assertTrue(isNightTime(60, 60, 300))
        assertTrue(isNightTime(180, 60, 300))
        assertFalse(isNightTime(300, 60, 300))

        // Equal start and end
        assertFalse(isNightTime(600, 600, 600))
    }

    @Test
    fun `resolveTheme honours Custom, Auto night mode, Follow system, and explicit presets`() {
        val custom = ReaderTheme.Custom(0x002B36, 0xA8B5B5)
        val customPrefs = ReaderPrefs(
            themeChoice = ReaderThemeChoice.Custom(custom),
            autoNightMode = true,
            lightTheme = ReaderTheme.SEPIA,
            darkTheme = ReaderTheme.AMBER,
        )
        assertEquals(custom, customPrefs.resolveTheme(appIsDark = false, nowMinutes = 12 * 60))
        assertEquals(ReaderTheme.BLACK, customPrefs.resolveTheme(appIsDark = false, nowMinutes = 12 * 60, eInk = true))

        val autoNightPrefs = ReaderPrefs(
            themeChoice = ReaderThemeChoice.LIGHT,
            autoNightMode = true,
            lightTheme = ReaderTheme.WARM_PAPER,
            darkTheme = ReaderTheme.MIDNIGHT,
            nightStartMinutes = 18 * 60,
            nightEndMinutes = 6 * 60,
        )
        assertEquals(ReaderTheme.WARM_PAPER, autoNightPrefs.resolveTheme(appIsDark = true, nowMinutes = 12 * 60))
        assertEquals(ReaderTheme.MIDNIGHT, autoNightPrefs.resolveTheme(appIsDark = false, nowMinutes = 21 * 60))
        assertEquals(ReaderTheme.BLACK, autoNightPrefs.resolveTheme(appIsDark = false, nowMinutes = 21 * 60, eInk = true))

        val followAppPrefs = ReaderPrefs(
            themeChoice = ReaderThemeChoice.FOLLOW_APP,
            autoNightMode = false,
            lightTheme = ReaderTheme.PARCHMENT,
            darkTheme = ReaderTheme.CHARCOAL,
        )
        assertEquals(ReaderTheme.PARCHMENT, followAppPrefs.resolveTheme(appIsDark = false, nowMinutes = 21 * 60))
        assertEquals(ReaderTheme.CHARCOAL, followAppPrefs.resolveTheme(appIsDark = true, nowMinutes = 12 * 60))
        assertEquals(ReaderTheme.BLACK, followAppPrefs.resolveTheme(appIsDark = true, nowMinutes = 12 * 60, eInk = true))
    }

    @Test
    fun `sanitized clamps schedule minutes and coerces mismatched light or dark presets`() {
        val raw = ReaderPrefs(
            lightTheme = ReaderTheme.DARK,
            darkTheme = ReaderTheme.SEPIA,
            nightStartMinutes = -50,
            nightEndMinutes = 2000,
            customAccentRgb = 0xFF123456.toInt(),
        ).sanitized()
        assertEquals(ReaderTheme.LIGHT, raw.lightTheme)
        assertEquals(ReaderTheme.DARK, raw.darkTheme)
        assertEquals(0, raw.nightStartMinutes)
        assertEquals(1439, raw.nightEndMinutes)
        assertEquals(0x123456, raw.customAccentRgb)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF123456), raw.customAccent)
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

    @Test
    fun `nocturne uses pure OLED black and warm dim amber ink`() {
        assertEquals(androidx.compose.ui.graphics.Color(0xFF000000), ReaderTheme.NOCTURNE.background)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFA6845E), ReaderTheme.NOCTURNE.foreground)
        assertTrue(ReaderTheme.NOCTURNE.isDarkPage)
        assertTrue(ReaderTheme.NOCTURNE.isHued)
        assertTrue(ReaderTheme.NOCTURNE.isDim)
    }

    @Test
    fun `brightnessSlotFor partitions day, dark, and night themes`() {
        for (light in ReaderTheme.Preset.lightPresets) {
            assertEquals(BrightnessSlot.DAY, brightnessSlotFor(light))
        }
        for (night in listOf(ReaderTheme.NOCTURNE, ReaderTheme.NIGHT_RED, ReaderTheme.AMBER)) {
            assertEquals(BrightnessSlot.NIGHT, brightnessSlotFor(night))
        }
        for (dark in listOf(
            ReaderTheme.DARK,
            ReaderTheme.BLACK,
            ReaderTheme.CHARCOAL,
            ReaderTheme.TWILIGHT,
            ReaderTheme.CONSOLE,
            ReaderTheme.MIDNIGHT,
        )) {
            assertEquals(BrightnessSlot.DARK, brightnessSlotFor(dark))
        }
        assertEquals(BrightnessSlot.NIGHT, brightnessSlotFor(ReaderTheme.Custom(0x000000, 0x6E5A44)))
        assertEquals(BrightnessSlot.DARK, brightnessSlotFor(ReaderTheme.Custom(0x000000, 0xFFFFFF)))
        assertEquals(BrightnessSlot.DAY, brightnessSlotFor(ReaderTheme.Custom(0xFFFFFF, 0x111111)))
    }

    @Test
    fun `BrightnessOverride round trips losslessly and validates stored strings strictly`() {
        assertEquals(null, BrightnessOverride.Unset.toStoredString())
        assertEquals("system", BrightnessOverride.System.toStoredString())
        assertEquals(BrightnessOverride.System, BrightnessOverride.fromStoredString("system"))
        assertEquals(BrightnessOverride.Unset, BrightnessOverride.fromStoredString(null))

        val precise = 0.1234567f
        val stored = BrightnessOverride.Level(precise).toStoredString()!!
        assertEquals(precise.toString(), stored)
        assertEquals(BrightnessOverride.Level(precise), BrightnessOverride.fromStoredString(stored))
        assertTrue(BrightnessOverride.isValidStoredBrightness(stored))
        assertTrue(BrightnessOverride.isValidStoredBrightness("system"))
        assertTrue(BrightnessOverride.isValidStoredBrightness("0.0"))
        assertTrue(BrightnessOverride.isValidStoredBrightness("1.0"))

        for (invalid in listOf(" system", "system ", " 0.5", "0.5 ", "", "-0.1", "1.1", "NaN", "Infinity", "abc")) {
            assertFalse("expected invalid: '$invalid'", BrightnessOverride.isValidStoredBrightness(invalid))
        }
        assertEquals(BrightnessOverride.Unset, BrightnessOverride.fromStoredString("NaN"))
        assertEquals(BrightnessOverride.Unset, BrightnessOverride.fromStoredString("Infinity"))
        assertEquals(BrightnessOverride.Unset, BrightnessOverride.fromStoredString("1.5"))
        assertEquals(BrightnessOverride.Unset, BrightnessOverride.fromStoredString("-0.2"))
    }

    @Test
    fun `effectiveBrightness resolves per slot with dark fallback and night default`() {
        val defaults = ReaderPrefs(brightness = 0.7f)
        assertEquals(0.7f, defaults.effectiveBrightness(ReaderTheme.LIGHT))
        assertEquals(0.7f, defaults.effectiveBrightness(ReaderTheme.DARK))
        assertEquals(ReaderPrefs.DEFAULT_NIGHT_BRIGHTNESS, defaults.effectiveBrightness(ReaderTheme.NOCTURNE))
        assertEquals(null, defaults.effectiveBrightness(ReaderTheme.NOCTURNE, eInk = true))

        val explicit = ReaderPrefs(
            brightness = 0.7f,
            darkBrightness = BrightnessOverride.Level(0.35f),
            nightBrightness = BrightnessOverride.System,
        )
        assertEquals(0.7f, explicit.effectiveBrightness(ReaderTheme.LIGHT))
        assertEquals(0.35f, explicit.effectiveBrightness(ReaderTheme.DARK))
        assertEquals(null, explicit.effectiveBrightness(ReaderTheme.NOCTURNE))

        val darkSystem = ReaderPrefs(
            brightness = 0.7f,
            darkBrightness = BrightnessOverride.System,
            nightBrightness = BrightnessOverride.Level(0.08f),
        )
        assertEquals(null, darkSystem.effectiveBrightness(ReaderTheme.DARK))
        assertEquals(0.08f, darkSystem.effectiveBrightness(ReaderTheme.NIGHT_RED))

        val dirty = ReaderPrefs(
            darkBrightness = BrightnessOverride.Level(Float.NaN),
            nightBrightness = BrightnessOverride.Level(1.8f),
        ).sanitized()
        assertEquals(BrightnessOverride.Unset, dirty.darkBrightness)
        assertEquals(BrightnessOverride.Level(1.0f), dirty.nightBrightness)
    }

    @Test
    fun `eInk resolveTheme maps hued night presets to BLACK and uses DARK brightness slot`() {
        val prefs = ReaderPrefs(
            themeChoice = ReaderThemeChoice.NOCTURNE,
            brightness = 0.7f,
            darkBrightness = BrightnessOverride.Level(0.45f),
            nightBrightness = BrightnessOverride.Level(0.08f),
        )
        val resolved = prefs.resolveTheme(appIsDark = true, eInk = true)
        assertEquals(ReaderTheme.BLACK, resolved)
        assertEquals(BrightnessSlot.DARK, brightnessSlotFor(resolved))
        assertEquals(0.45f, prefs.effectiveBrightness(resolved, eInk = true))

        val unsetPrefs = ReaderPrefs(themeChoice = ReaderThemeChoice.NOCTURNE)
        val unsetResolved = unsetPrefs.resolveTheme(appIsDark = true, eInk = true)
        assertEquals(ReaderTheme.BLACK, unsetResolved)
        assertEquals(null, unsetPrefs.effectiveBrightness(unsetResolved, eInk = true))
        assertEquals(null, unsetPrefs.effectiveBrightness(ReaderTheme.NOCTURNE, eInk = true))
    }
}
