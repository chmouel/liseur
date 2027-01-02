package com.chmouel.liseur.data.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The reading preferences, written down and read back.
 *
 * Against a real DataStore on a temporary file rather than a fake, so
 * the key names are part of what is asserted: six new settings that all
 * hold a double or a string are exactly the shape a copy-paste slip
 * hides in, and a test with a map behind it would agree with the slip.
 *
 * The second half is the store as it may actually be found — a file on a
 * device that another build, or a hand with `run-as`, has written to.
 */
class ReaderPreferencesRepositoryTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun store(name: String = "reader.preferences_pb") =
        PreferenceDataStoreFactory.create { folder.newFile(name) }

    @Test
    fun `nothing set is the page the book asked for`() = runTest {
        val prefs = ReaderPreferencesRepository(store()).prefs.first()
        assertEquals(ReaderTextAlign.DEFAULT, prefs.textAlign)
        assertNull(prefs.fontWeight)
        assertNull(prefs.hyphens)
        assertNull(prefs.letterSpacing)
        assertNull(prefs.wordSpacing)
        assertNull(prefs.paragraphSpacing)
        assertFalse(prefs.requiresAdvancedStyles(ReadingCss.Default))
    }

    @Test
    fun `a reader who never chose a size reads at the default`() = runTest {
        val repo = ReaderPreferencesRepository(store())
        assertEquals(ReaderPrefs.DEFAULT_FONT_SIZE, repo.prefs.first().fontSize, 0.0)

        repo.setFontSize(1.0)
        assertEquals(1.0, repo.prefs.first().fontSize, 0.0)
    }

    @Test
    fun `each setting survives being written down`() = runTest {
        val repo = ReaderPreferencesRepository(store())
        repo.setTextAlign(ReaderTextAlign.JUSTIFIED)
        repo.setFontWeight(0.75)
        repo.setHyphens(false)
        repo.setLetterSpacing(0.05)
        repo.setWordSpacing(0.1)
        repo.setParagraphSpacing(0.4)

        val prefs = repo.prefs.first()
        assertEquals(ReaderTextAlign.JUSTIFIED, prefs.textAlign)
        assertEquals(0.75, prefs.fontWeight)
        assertEquals(false, prefs.hyphens)
        assertEquals(5, TypographyRange.LETTER_SPACING.tickOf(prefs.letterSpacing))
        assertEquals(5, TypographyRange.WORD_SPACING.tickOf(prefs.wordSpacing))
        assertEquals(4, TypographyRange.PARAGRAPH_SPACING.tickOf(prefs.paragraphSpacing))
    }

    @Test
    fun `the page turn is written under its own key`() = runTest {
        val data = store()
        val repo = ReaderPreferencesRepository(data)
        repo.setPageTurnStyle(PageTurnStyle.SLIDE)

        assertEquals("slide", data.data.first()[stringPreferencesKey("page_turn_style")])
        assertEquals(PageTurnStyle.SLIDE, repo.prefs.first().pageTurnStyle)
    }

    @Test
    fun `a store from before the page turn had three answers keeps its own`() = runTest {
        // Written by a build that only knew the boolean. Off meant the
        // instant jump, and a reader who chose that should not find the
        // page lifting again after an update.
        val data = store()
        data.edit { it[booleanPreferencesKey("page_turn_animation")] = false }

        val repo = ReaderPreferencesRepository(data)
        assertEquals(PageTurnStyle.NONE, repo.prefs.first().pageTurnStyle)

        repo.setPageTurnStyle(PageTurnStyle.LIFT)
        assertEquals(PageTurnStyle.LIFT, repo.prefs.first().pageTurnStyle)
    }

    @Test
    fun `weights round trip through canonical string preferences and backups`() = runTest {
        val data = store()
        val repo = ReaderPreferencesRepository(data)
        val key = stringPreferencesKey("font_weight")
        for ((raw, weight) in mapOf(
            "default" to null, "light" to 0.75, "normal" to 1.0, "bold" to 1.75,
            "1.125" to 1.125, "1.25" to 1.25, "1.5" to 1.5,
        )) {
            repo.setFontWeight(weight)
            assertEquals(raw, data.data.first()[key])
            assertEquals(weight, repo.prefs.first().fontWeight)
        }
        for ((raw, canonical) in mapOf("1.0" to "normal", "1.250" to "1.25")) {
            repo.restoreBackupValues(org.json.JSONObject().put("font_weight", raw))
            assertEquals(canonical, data.data.first()[key])
            assertEquals(canonical, repo.backupValues().getString("font_weight"))
        }
    }

    @Test
    fun `legacy backup overrides an existing modern page turn choice`() = runTest {
        val repo = ReaderPreferencesRepository(store())
        repo.setPageTurnStyle(PageTurnStyle.SLIDE)
        repo.restoreBackupValues(org.json.JSONObject().put("page_turn_animation", false))
        assertEquals(PageTurnStyle.NONE, repo.prefs.first().pageTurnStyle)
        repo.restoreBackupValues(org.json.JSONObject().put("page_turn_animation", true))
        assertEquals(PageTurnStyle.LIFT, repo.prefs.first().pageTurnStyle)
    }

    @Test
    fun `no two settings share a key`() = runTest {
        // Six new keys of two types, written one at a time and read back
        // raw: a swapped pair passes every test that goes through the
        // repository alone.
        val data = store()
        val repo = ReaderPreferencesRepository(data)
        repo.setTextAlign(ReaderTextAlign.RAGGED)
        repo.setFontWeight(1.75)
        repo.setHyphens(true)
        repo.setLetterSpacing(0.05)
        repo.setWordSpacing(0.1)
        repo.setParagraphSpacing(0.4)

        val raw = data.data.first()
        assertEquals("ragged", raw[stringPreferencesKey("text_align")])
        assertEquals("bold", raw[stringPreferencesKey("font_weight")])
        assertEquals(true, raw[booleanPreferencesKey("hyphens")])
        assertEquals(0.05, raw[doublePreferencesKey("letter_spacing")]!!, 1e-9)
        assertEquals(0.1, raw[doublePreferencesKey("word_spacing")]!!, 1e-9)
        assertEquals(0.4, raw[doublePreferencesKey("paragraph_spacing")]!!, 1e-9)
    }

    @Test
    fun `going back to the default takes the key away with it`() = runTest {
        // Rather than leaving a sentinel number behind that everything
        // reading this store would then have to tell apart from a real
        // one.
        val data = store()
        val repo = ReaderPreferencesRepository(data)
        repo.setLetterSpacing(0.05)
        repo.setHyphens(true)
        repo.setLetterSpacing(null)
        repo.setHyphens(null)

        val raw = data.data.first()
        assertFalse(raw.contains(doublePreferencesKey("letter_spacing")))
        assertFalse(raw.contains(booleanPreferencesKey("hyphens")))
        assertNull(repo.prefs.first().letterSpacing)
        assertNull(repo.prefs.first().hyphens)
    }

    @Test
    fun `an explicit zero is a setting, and not the same as no setting`() = runTest {
        val data = store()
        val repo = ReaderPreferencesRepository(data)
        repo.setWordSpacing(0.0)

        assertEquals(0.0, data.data.first()[doublePreferencesKey("word_spacing")]!!, 1e-9)
        val prefs = repo.prefs.first()
        assertEquals(0.0, prefs.wordSpacing!!, 1e-9)
        assertTrue(prefs.requiresAdvancedStyles(ReadingCss.Default))

        repo.setWordSpacing(null)
        assertFalse(data.data.first().contains(doublePreferencesKey("word_spacing")))
    }

    @Test
    fun `an enum back at its default is written down, not removed`() = runTest {
        // These have no absent state to return to: "default" is one of
        // the values, and fromId falls back to it either way.
        val data = store()
        val repo = ReaderPreferencesRepository(data)
        repo.setTextAlign(ReaderTextAlign.JUSTIFIED)
        repo.setTextAlign(ReaderTextAlign.DEFAULT)
        repo.setFontWeight(null)

        val raw = data.data.first()
        assertEquals("default", raw[stringPreferencesKey("text_align")])
        assertEquals("default", raw[stringPreferencesKey("font_weight")])
        assertEquals(ReaderTextAlign.DEFAULT, repo.prefs.first().textAlign)
    }

    @Test
    fun `a spacing is snapped to a notch on the way in`() = runTest {
        // Snapping in the slider alone would let anything that is not
        // the slider persist a value between notches, which the control
        // would then round on the reader's behalf the next time they
        // dragged it.
        val data = store()
        ReaderPreferencesRepository(data).setParagraphSpacing(0.4237)
        assertEquals(4, TypographyRange.PARAGRAPH_SPACING.tickOf(
            data.data.first()[doublePreferencesKey("paragraph_spacing")],
        ))
    }

    @Test
    fun `a setter cannot store a number Readium would refuse`() = runTest {
        val data = store()
        val repo = ReaderPreferencesRepository(data)
        repo.setLetterSpacing(-1.0)
        repo.setFontSize(Double.NaN)
        repo.setLineHeight(Double.NaN)
        repo.setPageMargins(99.0)

        val raw = data.data.first()
        assertFalse(raw.contains(doublePreferencesKey("letter_spacing")))
        assertFalse(raw.contains(doublePreferencesKey("line_height")))
        assertFalse(raw.contains(doublePreferencesKey("page_margins")))
        assertEquals(ReaderPrefs.DEFAULT_FONT_SIZE, raw[doublePreferencesKey("font_size")]!!, 1e-9)
    }

    @Test
    fun `a page margin between slider notches survives a round trip`() = runTest {
        val repo = ReaderPreferencesRepository(store())
        repo.setPageMargins(1.2)
        assertEquals(1.2, repo.prefs.first().pageMargins!!, 0.0)
    }

    @Test
    fun `a store written by something else still reads back usable`() = runTest {
        // The store is a file on a device: `adb shell run-as`, a restored
        // backup, an older or newer build. EpubPreferences throws from
        // its constructor on a negative size, spacing or margin, so an
        // unguarded value here is a crash while the reader is changing
        // their settings.
        val data = store()
        data.edit {
            it[doublePreferencesKey("font_size")] = Double.NaN
            it[doublePreferencesKey("line_height")] = -3.0
            it[doublePreferencesKey("page_margins")] = Double.POSITIVE_INFINITY
            it[doublePreferencesKey("letter_spacing")] = -0.5
            it[doublePreferencesKey("word_spacing")] = Double.NaN
            it[doublePreferencesKey("paragraph_spacing")] = 42.0
        }

        val prefs = ReaderPreferencesRepository(data).prefs.first()
        assertEquals(ReaderPrefs.DEFAULT_FONT_SIZE, prefs.fontSize, 1e-9)
        assertNull(prefs.lineHeight)
        assertNull(prefs.pageMargins)
        assertNull(prefs.letterSpacing)
        assertNull(prefs.wordSpacing)
        assertEquals(TypographyRange.PARAGRAPH_SPACING.max, prefs.paragraphSpacing!!, 1e-9)
    }

    @Test
    fun `an unreadable stored value does not renormalize the book`() = runTest {
        // Discarded, so it cannot count as a setting the reader made —
        // which would switch advanced styles on and flatten the book's
        // type scale on the strength of a damaged byte.
        val data = store()
        data.edit {
            it[doublePreferencesKey("line_height")] = Double.NaN
            it[doublePreferencesKey("letter_spacing")] = -1.0
        }
        assertFalse(
            ReaderPreferencesRepository(data).prefs.first()
                .requiresAdvancedStyles(ReadingCss.Default),
        )
    }
    @Test
    fun `stepping an edge on writes the figure it hands back`() = runTest {
        val data = store()
        val repo = ReaderPreferencesRepository(data)

        val first = repo.cycleFooterField(FooterSlot.LEFT)
        assertEquals(
            nextFooterField(
                FooterSlot.LEFT,
                FooterMode.Default,
                FooterField.PERCENT_READ,
                FooterField.PAGE_OF_BOOK,
            ),
            first,
        )
        assertEquals(first.id, data.data.first()[stringPreferencesKey("footer_left")])
        assertEquals(first, repo.prefs.first().footerLeft)

        val second = repo.cycleFooterField(FooterSlot.LEFT)
        assertNotEquals(first, second)
        assertEquals(second, repo.prefs.first().footerLeft)
        // The other two are the tap's business only insofar as it skips
        // what they are already showing, and it never writes them.
        assertEquals(FooterField.PAGE_OF_BOOK, repo.prefs.first().footerRight)
        assertEquals(FooterMode.Default, repo.prefs.first().footerMode)
    }

    @Test
    fun `two taps in the same breath are two steps`() = runTest {
        // Both taps are answered by the store's own writer, and each
        // one reads what the write before it left. Working from the
        // settings the footer was drawn with instead had them choose
        // the same successor, and the second tap moved nothing.
        val data = store()
        val repo = ReaderPreferencesRepository(data)

        val chosen = listOf(
            async { repo.cycleFooterField(FooterSlot.RIGHT) },
            async { repo.cycleFooterField(FooterSlot.RIGHT) },
        ).awaitAll()

        assertNotEquals(chosen[0], chosen[1])
        assertEquals(setOf(chosen[0], chosen[1]).size, 2)
        assertEquals(chosen.last(), repo.prefs.first().footerRight)
    }

    @Test
    fun `stepping the middle on leaves the edges alone`() = runTest {
        val data = store()
        val repo = ReaderPreferencesRepository(data)

        val chosen = repo.cycleFooterMode()
        assertEquals(chosen.id, data.data.first()[stringPreferencesKey("footer_mode")])
        assertEquals(chosen, repo.prefs.first().footerMode)
        assertEquals(FooterField.PERCENT_READ, repo.prefs.first().footerLeft)
        assertEquals(FooterField.PAGE_OF_BOOK, repo.prefs.first().footerRight)
    }

    @Test
    fun `quick taps on the auto-scroll speed buttons each count`() = runTest {
        val repo = ReaderPreferencesRepository(store())
        val start = AutoScrollPreference.DEFAULT_STEP
        listOf(
            async { repo.nudgeAutoScrollSpeed(1) },
            async { repo.nudgeAutoScrollSpeed(1) },
        ).awaitAll()
        assertEquals(start + 2, repo.prefs.first().autoScrollSpeed, 0f)

        repeat(AutoScrollPreference.MAX_STEP + 2) { repo.nudgeAutoScrollSpeed(1) }
        assertEquals(AutoScrollPreference.MAX_STEP.toFloat(), repo.prefs.first().autoScrollSpeed, 0f)
    }

    @Test
    fun `syncing vertical margins averages unequal top and bottom`() = runTest {
        val repo = ReaderPreferencesRepository(store())
        repo.setSyncVerticalMargins(false)
        repo.setTopMargin(20.0)
        repo.setBottomMargin(44.0)

        repo.setSyncVerticalMargins(true)
        val prefs = repo.prefs.first()
        assertTrue(prefs.syncVerticalMargins)
        assertEquals(32.0, prefs.topMargin!!, 0.0)
        assertEquals(32.0, prefs.bottomMargin!!, 0.0)
    }

    @Test
    fun `choosing a custom theme remembers the swatch when switching back to a preset`() = runTest {
        val data = store()
        val repo = ReaderPreferencesRepository(data)
        val custom = ReaderTheme.Custom(0x002B36, 0xA8B5B5)

        repo.setTheme(ReaderThemeChoice.Custom(custom))
        assertEquals(ReaderThemeChoice.Custom(custom), repo.prefs.first().themeChoice)
        assertEquals(custom, repo.prefs.first().customTheme)
        assertEquals("custom:002B36:A8B5B5", data.data.first()[stringPreferencesKey("theme")])
        assertEquals("002B36:A8B5B5", data.data.first()[stringPreferencesKey("custom_theme")])

        repo.setTheme(ReaderThemeChoice.SEPIA)
        assertEquals(ReaderThemeChoice.SEPIA, repo.prefs.first().themeChoice)
        assertEquals(custom, repo.prefs.first().customTheme)
        assertEquals("sepia", data.data.first()[stringPreferencesKey("theme")])
        assertEquals("002B36:A8B5B5", data.data.first()[stringPreferencesKey("custom_theme")])

        repo.setCustomTheme(null)
        assertNull(repo.prefs.first().customTheme)
    }

    @Test
    fun `clearing customTheme while a custom theme is active reads back null`() = runTest {
        val repo = ReaderPreferencesRepository(store())
        val custom = ReaderTheme.Custom(0x002B36, 0xA8B5B5)

        repo.setTheme(ReaderThemeChoice.Custom(custom))
        repo.setCustomTheme(null)

        assertEquals(ReaderThemeChoice.Custom(custom), repo.prefs.first().themeChoice)
        assertNull(repo.prefs.first().customTheme)
    }

    @Test
    fun `light, dark, night schedule, and custom accent round-trip and sanitize`() = runTest {
        val data = store()
        val repo = ReaderPreferencesRepository(data)

        repo.setLightTheme(ReaderTheme.WARM_PAPER)
        repo.setDarkTheme(ReaderTheme.MIDNIGHT)
        repo.setAutoNightMode(true)
        repo.setNightSchedule(21 * 60 + 30, 6 * 60 + 15)
        repo.setCustomAccent(0x4CAF50)

        val prefs = repo.prefs.first()
        assertEquals(ReaderTheme.WARM_PAPER, prefs.lightTheme)
        assertEquals(ReaderTheme.MIDNIGHT, prefs.darkTheme)
        assertTrue(prefs.autoNightMode)
        assertEquals(21 * 60 + 30, prefs.nightStartMinutes)
        assertEquals(6 * 60 + 15, prefs.nightEndMinutes)
        assertEquals(0x4CAF50, prefs.customAccentRgb)

        // Mismatched presets coerce to safe defaults
        repo.setLightTheme(ReaderTheme.BLACK)
        repo.setDarkTheme(ReaderTheme.SEPIA)
        repo.setCustomAccent(null)
        val after = repo.prefs.first()
        assertEquals(ReaderTheme.LIGHT, after.lightTheme)
        assertEquals(ReaderTheme.DARK, after.darkTheme)
        assertNull(after.customAccentRgb)
    }

    @Test
    fun `enabling auto night mode from custom, follow system, or manual presets activates scheduling atomically`() = runTest {
        val data = store()
        val repo = ReaderPreferencesRepository(data)
        val custom = ReaderTheme.Custom(0x002B36, 0xA8B5B5)

        repo.setLightTheme(ReaderTheme.WARM_PAPER)
        repo.setDarkTheme(ReaderTheme.MIDNIGHT)

        // Custom -> Auto night mode replaces active themeChoice with preset while preserving customTheme
        repo.setTheme(ReaderThemeChoice.Custom(custom))
        assertFalse(repo.prefs.first().autoNightMode)
        repo.setAutoNightMode(true)
        val fromCustom = repo.prefs.first()
        assertTrue(fromCustom.autoNightMode)
        assertEquals(ReaderThemeChoice.MIDNIGHT, fromCustom.themeChoice)
        assertEquals(custom, fromCustom.customTheme)
        assertEquals(ReaderTheme.WARM_PAPER, fromCustom.resolveTheme(appIsDark = true, nowMinutes = 12 * 60))
        assertEquals(ReaderTheme.MIDNIGHT, fromCustom.resolveTheme(appIsDark = false, nowMinutes = 23 * 60))

        // Switching to Follow System atomically turns off Auto night mode, and re-enabling switches off Follow System
        repo.setTheme(ReaderThemeChoice.FOLLOW_APP)
        val atFollow = repo.prefs.first()
        assertFalse(atFollow.autoNightMode)
        assertEquals(ReaderThemeChoice.FOLLOW_APP, atFollow.themeChoice)
        assertEquals(custom, atFollow.customTheme)

        repo.setAutoNightMode(true)
        val fromFollow = repo.prefs.first()
        assertTrue(fromFollow.autoNightMode)
        assertEquals(ReaderThemeChoice.WARM_PAPER, fromFollow.themeChoice)
        assertEquals(custom, fromFollow.customTheme)
        assertEquals(ReaderTheme.WARM_PAPER, fromFollow.resolveTheme(appIsDark = true, nowMinutes = 12 * 60))
        assertEquals(ReaderTheme.MIDNIGHT, fromFollow.resolveTheme(appIsDark = false, nowMinutes = 23 * 60))

        // Switching to Light or Dark preset atomically turns off Auto night mode, and re-enabling works
        repo.setTheme(ReaderThemeChoice.SEPIA)
        val atLight = repo.prefs.first()
        assertFalse(atLight.autoNightMode)
        assertEquals(ReaderThemeChoice.SEPIA, atLight.themeChoice)

        repo.setAutoNightMode(true)
        val fromLight = repo.prefs.first()
        assertTrue(fromLight.autoNightMode)
        assertEquals(ReaderThemeChoice.SEPIA, fromLight.themeChoice)
        assertEquals(ReaderTheme.WARM_PAPER, fromLight.resolveTheme(appIsDark = true, nowMinutes = 12 * 60))
        assertEquals(ReaderTheme.MIDNIGHT, fromLight.resolveTheme(appIsDark = false, nowMinutes = 23 * 60))

        repo.setTheme(ReaderThemeChoice.DARK)
        val atDark = repo.prefs.first()
        assertFalse(atDark.autoNightMode)
        assertEquals(ReaderThemeChoice.DARK, atDark.themeChoice)

        repo.setAutoNightMode(true)
        repo.setTheme(ReaderThemeChoice.NOCTURNE)
        val atNocturne = repo.prefs.first()
        assertFalse(atNocturne.autoNightMode)
        assertEquals(ReaderThemeChoice.NOCTURNE, atNocturne.themeChoice)
        assertEquals(ReaderTheme.NOCTURNE, atNocturne.resolveTheme(appIsDark = false, nowMinutes = 12 * 60))
        assertEquals(ReaderTheme.BLACK, atNocturne.resolveTheme(appIsDark = false, nowMinutes = 12 * 60, eInk = true))
    }

    @Test
    fun `per-slot brightness and dimImagesInDark persist independently`() = runTest {
        val data = store()
        val repo = ReaderPreferencesRepository(data)

        val initial = repo.prefs.first()
        assertNull(initial.brightness)
        assertEquals(BrightnessOverride.Unset, initial.darkBrightness)
        assertEquals(BrightnessOverride.Unset, initial.nightBrightness)
        assertTrue(initial.dimImagesInDark)

        val preciseDark = 0.345678f
        val preciseNight = 0.087654f
        repo.setBrightness(BrightnessSlot.DAY, 0.8f)
        repo.setBrightness(BrightnessSlot.DARK, preciseDark)
        repo.setBrightness(BrightnessSlot.NIGHT, preciseNight)
        repo.setDimImagesInDark(false)

        val stored = repo.prefs.first()
        assertEquals(0.8f, stored.brightness)
        assertEquals(BrightnessOverride.Level(preciseDark), stored.darkBrightness)
        assertEquals(BrightnessOverride.Level(preciseNight), stored.nightBrightness)
        assertFalse(stored.dimImagesInDark)
        assertEquals(preciseDark.toString(), data.data.first()[stringPreferencesKey("dark_brightness")])
        assertEquals(preciseNight.toString(), data.data.first()[stringPreferencesKey("night_brightness")])
        assertEquals(false, data.data.first()[booleanPreferencesKey("dim_images_in_dark")])

        repo.setBrightness(BrightnessSlot.DARK, null)
        repo.setBrightness(BrightnessSlot.NIGHT, null)
        repo.setBrightness(BrightnessSlot.DAY, null)

        val systemized = repo.prefs.first()
        assertNull(systemized.brightness)
        assertEquals(BrightnessOverride.System, systemized.darkBrightness)
        assertEquals(BrightnessOverride.System, systemized.nightBrightness)
        assertEquals("system", data.data.first()[stringPreferencesKey("dark_brightness")])
        assertEquals("system", data.data.first()[stringPreferencesKey("night_brightness")])
    }

    @Test
    fun `brightness timeout defaults to never and parses presets`() = runTest {
        val repo = ReaderPreferencesRepository(store())
        assertEquals(BrightnessTimeout.NEVER, repo.prefs.first().brightnessTimeout)
        assertEquals(BrightnessTimeout.NEVER, BrightnessTimeout.fromId(null))
        assertEquals(BrightnessTimeout.NEVER, BrightnessTimeout.fromId("unknown"))
        assertEquals(BrightnessTimeout.FIFTEEN_MINUTES, BrightnessTimeout.fromId("15m"))
        assertEquals(BrightnessTimeout.THIRTY_MINUTES, BrightnessTimeout.fromId("30m"))
        assertEquals(BrightnessTimeout.ONE_HOUR, BrightnessTimeout.fromId("1h"))
    }

    @Test
    fun `brightness timeout expires manual slots after elapsed duration and restarts on new adjustment`() = runTest {
        var nowMs = 1_000_000L
        val repo = ReaderPreferencesRepository(store(), clock = { nowMs })

        repo.setBrightnessTimeout(BrightnessTimeout.FIFTEEN_MINUTES)
        repo.setBrightness(BrightnessSlot.DAY, 0.8f)

        val beforeExpiry = repo.prefs.first()
        assertEquals(0.8f, beforeExpiry.effectiveBrightnessAt(ReaderTheme.LIGHT, nowMs = nowMs + 14 * 60_000L))
        assertFalse(repo.expireBrightnessIfNeeded(nowMs + 14 * 60_000L))
        assertEquals(0.8f, repo.prefs.first().brightness)

        // Manual adjustment restarts the timer.
        nowMs += 10 * 60_000L
        repo.setBrightness(BrightnessSlot.DAY, 0.7f)
        assertFalse(repo.expireBrightnessIfNeeded(nowMs + 14 * 60_000L))
        assertEquals(0.7f, repo.prefs.first().brightness)

        // Once 15 min elapse after the last manual adjustment, effectiveBrightnessAt returns null immediately
        // and expireBrightnessIfNeeded persists the reset to Auto.
        val afterExpiry = nowMs + 15 * 60_000L
        assertNull(repo.prefs.first().effectiveBrightnessAt(ReaderTheme.LIGHT, nowMs = afterExpiry))
        assertNull(repo.prefs.first().effectiveBrightnessAt(ReaderTheme.DARK, nowMs = afterExpiry))
        assertTrue(repo.expireBrightnessIfNeeded(afterExpiry))

        val expired = repo.prefs.first()
        assertNull(expired.brightness)
        assertNull(expired.brightnessUpdatedAt)
    }

    @Test
    fun `brightness timeout expires dark and night manual overrides but leaves untouched night default alone`() = runTest {
        var nowMs = 2_000_000L
        val repo = ReaderPreferencesRepository(store(), clock = { nowMs })

        repo.setBrightnessTimeout(BrightnessTimeout.THIRTY_MINUTES)
        repo.setBrightness(BrightnessSlot.DARK, 0.4f)
        // NIGHT is untouched (Unset -> default night dim).
        nowMs += 30 * 60_000L
        assertTrue(repo.expireBrightnessIfNeeded(nowMs))

        val afterDarkExpiry = repo.prefs.first()
        assertEquals(BrightnessOverride.System, afterDarkExpiry.darkBrightness)
        assertNull(afterDarkExpiry.darkBrightnessUpdatedAt)
        assertEquals(BrightnessOverride.Unset, afterDarkExpiry.nightBrightness)
        assertEquals(ReaderPrefs.DEFAULT_NIGHT_BRIGHTNESS, afterDarkExpiry.effectiveBrightnessAt(ReaderTheme.AMBER, nowMs = nowMs))

        // Manual NIGHT override does expire back to System (Auto).
        repo.setBrightness(BrightnessSlot.NIGHT, 0.25f)
        nowMs += 30 * 60_000L
        assertTrue(repo.expireBrightnessIfNeeded(nowMs))
        val afterNightExpiry = repo.prefs.first()
        assertEquals(BrightnessOverride.System, afterNightExpiry.nightBrightness)
        assertNull(afterNightExpiry.nightBrightnessUpdatedAt)
        assertNull(afterNightExpiry.effectiveBrightness(ReaderTheme.AMBER))
    }

    @Test
    fun `switching back to auto clears timer and backward clock jump does not expire`() = runTest {
        var nowMs = 5_000_000L
        val repo = ReaderPreferencesRepository(store(), clock = { nowMs })

        repo.setBrightnessTimeout(BrightnessTimeout.FIFTEEN_MINUTES)
        repo.setBrightness(BrightnessSlot.DAY, 0.9f)
        assertEquals(nowMs, repo.prefs.first().brightnessUpdatedAt)

        // Clock jumps backward: must not prematurely expire.
        assertFalse(repo.prefs.first().isBrightnessExpired(BrightnessSlot.DAY, nowMs - 60_000L))
        assertFalse(repo.expireBrightnessIfNeeded(nowMs - 60_000L))
        assertEquals(0.9f, repo.prefs.first().brightness)

        // Switching back to Auto manually clears the timer.
        repo.setBrightness(BrightnessSlot.DAY, null)
        val afterAuto = repo.prefs.first()
        assertNull(afterAuto.brightness)
        assertNull(afterAuto.brightnessUpdatedAt)
        assertNull(afterAuto.activeBrightnessDeadlineMs(ReaderTheme.LIGHT))
    }

    @Test
    fun `enabling timeout seeds active manual brightness from now and tightening preserves timestamp`() = runTest {
        var nowMs = 1_000_000L
        val repo = ReaderPreferencesRepository(store(), clock = { nowMs })

        // Manual brightness set while timeout is NEVER.
        repo.setBrightness(BrightnessSlot.DAY, 0.85f)
        nowMs += 2 * 60 * 60_000L // 2 hours later

        // Enabling 15m starts counting from now instead of snapping immediately.
        repo.setBrightnessTimeout(BrightnessTimeout.ONE_HOUR)
        assertFalse(repo.expireBrightnessIfNeeded(nowMs))
        assertEquals(0.85f, repo.prefs.first().brightness)

        // 20 minutes later, shortening from 1h to 15m preserves the timestamp, so it is now expired.
        nowMs += 20 * 60_000L
        repo.setBrightnessTimeout(BrightnessTimeout.FIFTEEN_MINUTES)
        assertTrue(repo.expireBrightnessIfNeeded(nowMs))
        assertNull(repo.prefs.first().brightness)
    }

    @Test
    fun `brightness timeout is backed up and restored without ephemeral timestamps`() = runTest {
        var nowMs = 10_000_000L
        val repo = ReaderPreferencesRepository(store(), clock = { nowMs })

        repo.setBrightnessTimeout(BrightnessTimeout.THIRTY_MINUTES)
        repo.setBrightness(BrightnessSlot.DAY, 0.75f)

        val backup = repo.backupValues()
        assertEquals("30m", backup.getString("brightness_timeout"))
        assertFalse(backup.has("brightness_updated_at"))
        assertFalse(backup.has("dark_brightness_updated_at"))
        assertFalse(backup.has("night_brightness_updated_at"))

        val restoredNowMs = 20_000_000L
        val restoredRepo = ReaderPreferencesRepository(store("restored.preferences_pb"), clock = { restoredNowMs })
        restoredRepo.restoreBackupValues(backup)

        val restored = restoredRepo.prefs.first()
        assertEquals(BrightnessTimeout.THIRTY_MINUTES, restored.brightnessTimeout)
        assertEquals(0.75f, restored.brightness)
        assertEquals(restoredNowMs, restored.brightnessUpdatedAt)
    }
}
