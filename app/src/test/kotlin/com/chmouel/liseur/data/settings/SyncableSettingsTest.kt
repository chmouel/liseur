package com.chmouel.liseur.data.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.chmouel.liseur.reader.annotations.HighlightTint
import com.chmouel.liseur.reader.dictionary.ALT_LANGUAGE_OFF
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The registry of settings that travel between devices.
 *
 * Against real repositories on temporary files, because every bug this
 * file exists to catch lives in the join between the string on the wire
 * and the typed value in the store — which a fake map would simply
 * agree with. Twenty-one entries, each a small hand-written pair of
 * lambdas, is exactly the shape where one entry reads one setting and
 * writes another and nothing complains.
 *
 * The round-trip property is the important test here. Sync compares what
 * it read against what it later reads back, so a setting that does not
 * survive its own round trip does not merely fail to sync: it looks
 * changed on every pass, and two devices will push it at each other for
 * as long as both are running.
 */
class SyncableSettingsTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** Unique per store, so one test can hold two devices' worth. */
    private var stores = 0

    private fun app() = AppSettingsRepository(
        PreferenceDataStoreFactory.create { folder.newFile("app${stores++}.preferences_pb") },
    )

    private fun reader() = ReaderPreferencesRepository(
        PreferenceDataStoreFactory.create { folder.newFile("reader${stores++}.preferences_pb") },
    )

    private fun registry() = syncableSettings(app(), reader())

    // -- The property that makes sync terminate ----------------------------

    @Test
    fun `every setting survives its own round trip untouched`() = runTest {
        for (setting in registry()) {
            val before = setting.read()
            assertTrue(
                "${setting.key} refused the value it just produced: $before",
                setting.write(before),
            )
            assertEquals("${setting.key} did not survive a round trip", before, setting.read())
        }
    }

    @Test
    fun `every setting survives a round trip after being changed`() = runTest {
        val a = app()
        val r = reader()
        configure(a, r)
        for (setting in syncableSettings(a, r)) {
            val before = setting.read()
            assertTrue("${setting.key} refused its own value: $before", setting.write(before))
            assertEquals("${setting.key} did not survive a round trip", before, setting.read())
        }
    }

    @Test
    fun `a value read from one device is understood by another`() = runTest {
        val source = app() to reader()
        configure(source.first, source.second)
        val sent = syncableSettings(source.first, source.second).associate { it.key to it.read() }

        val target = app() to reader()
        for (setting in syncableSettings(target.first, target.second)) {
            assertTrue(
                "${setting.key} refused a value another device produced",
                setting.write(sent.getValue(setting.key)),
            )
            assertEquals(sent.getValue(setting.key), setting.read())
        }
    }

    @Test
    fun `no key is registered twice`() {
        val keys = registry().map { it.key }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun `the registry is the settings meant to travel`() {
        assertEquals(
            setOf(
                "reader.font",
                "reader.font_size",
                "reader.theme",
                "reader.custom_theme",
                "reader.light_theme",
                "reader.dark_theme",
                "reader.auto_night_mode",
                "reader.night_start_minutes",
                "reader.night_end_minutes",
                "reader.custom_accent",
                "reader.dim_images_in_dark",
                "reader.line_height",
                "reader.page_margins",
                "reader.top_margin",
                "reader.bottom_margin",
                "reader.sync_vertical_margins",
                "reader.page_turn_style",
                "reader.footer_mode",
                "reader.footer_left",
                "reader.footer_right",
                "reader.text_align",
                "reader.font_weight",
                "reader.hyphens",
                "reader.letter_spacing",
                "reader.word_spacing",
                "reader.paragraph_spacing",
                "reader.auto_scroll_speed",
                "app.scroll_mode",
                "app.resume_last_book",
                "app.dictionary_on_long_press",
                "app.dictionary_enabled",
                "app.dictionary_base_url",
                "app.dictionary_alt_language",
                "app.definition_target",
                "app.highlight_tints",
                "app.highlight_tint_default",
                "app.corner_top_left",
                "app.corner_top_right",
                "app.corner_bottom_left",
                "app.corner_bottom_right",
                "app.corner_size",
                "app.lock_footer_on"
            ),
            registry().map { it.key }.toSet(),
        )
    }

    @Test
    fun `shortcuts round trip independently through backup and sync`() = runTest {
        val source = app()
        val settings = syncableSettings(source, reader()).associateBy { it.key }
        val assignments = PageCorner.entries.zip(
            listOf(ReaderAction.PICKER, ReaderAction.DISABLED, ReaderAction.PINNED_BOOKMARK, ReaderAction.SEARCH),
        ).toMap()
        for ((corner, action) in assignments) {
            val setting = settings.getValue("app.${corner.key}")
            assertTrue(setting.write(action.id))
            assertFalse(setting.write("unknown"))
            assertEquals(action.id, setting.read())
        }
        val size = settings.getValue("app.corner_size")
        assertTrue(size.write("30"))
        assertFalse(size.write("31"))
        val target = app()
        target.restoreBackupValues(source.backupValues())
        assertEquals(CornerShortcuts(assignments, 30), target.current().corners)
        target.setFooterTap(ReaderAction.PICKER)
        target.resetReaderShortcuts()
        assertEquals(CornerShortcuts(), target.current().corners)
        assertEquals(ReaderAction.DISABLED, target.current().footerTap)
    }

    @Test
    fun `footer restores the original wire values and rejects unknown shortcuts`() = runTest {
        val a = app()
        val tap = syncableSettings(a, reader()).single { it.key == "app.lock_footer_on" }
        for ((wire, action) in mapOf("false" to ReaderAction.CYCLE, "true" to ReaderAction.DISABLED, "bookmarks" to ReaderAction.BOOKMARKS)) {
            assertTrue(tap.write(wire))
            assertEquals(action, a.current().footerTap)
            assertEquals(wire, tap.read())
        }
        val audioOnly = listOf(ReaderAction.PLAY_PAUSE, ReaderAction.AUDIO_CONTROLS)
        val corner = syncableSettings(a, reader()).single { it.key == "app.corner_top_left" }
        for (action in audioOnly) {
            assertFalse(tap.write(action.id))
            assertTrue(corner.write(action.id))
            assertEquals(action.id, corner.read())
        }
        for (action in ReaderAction.entries - ReaderAction.DEFAULT - audioOnly) {
            assertTrue(tap.write(action.id))
            assertEquals(action, a.current().footerTap)
            val restored = app()
            restored.restoreBackupValues(a.backupValues())
            assertEquals(action, restored.current().footerTap)
        }
        assertFalse(tap.write("default"))
        assertTrue(tap.write("pinned_bookmark"))
        assertEquals("pinned_bookmark", tap.read())
        assertFalse(tap.write("unknown"))
        assertEquals(ReaderAction.PINNED_BOOKMARK, a.current().footerTap)
    }

    @Test
    fun `nothing about a device is registered as travelling`() {
        // These are about this piece of hardware, not about how the
        // reader likes to read: a phone's volume keys and an e-ink
        // panel's refresh have no business arriving from a tablet.
        val keys = registry().map { it.key }.toSet()
        for (local in listOf(
            "app.volume_keys",
            "app.keep_screen_on",
            "reader.column_mode",
            "reader.brightness",
            "reader.dark_brightness",
            "reader.night_brightness",
            "app.eink_mode",
            "app.color_eink",
            "app.dynamic_color",
            // Which voices are installed or served differs from one device to the next.
            "app.read_aloud_voice_preferences",
            // Servers, and what read aloud uses on them, are this device's.
            "app.ai_servers",
            "app.read_aloud_server",
            "app.read_aloud_server_state",
            "app.read_aloud_unsettled_servers",
            // So is which service translates, as the device's own may not exist elsewhere.
            "app.translation_provider",
            "app.translation_server",
            "app.translation_server_state",
            "app.translation_gemini_model",
            "app.translation_target",
            // How much book text goes with each sentence is chosen with the service.
            "app.translation_context",
            "app.translation_book_context",
            // The reading companion sends book text to this device's own service.
            "app.companion_server",
            "app.companion_server_state",
            "app.companion_recaps",
            "app.story_auto_ok",
            "app.companion_provider",
            "app.companion_gemini_model",
        )) {
            assertFalse("$local should not travel", local in keys)
        }
    }

    // -- Absence is a value ------------------------------------------------

    @Test
    fun `a setting left to the publisher travels as unset and comes back unset`() = runTest {
        val r = reader()
        val nullable = listOf(
            "reader.line_height",
            "reader.page_margins",
            "reader.top_margin",
            "reader.bottom_margin",
            "reader.hyphens",
            "reader.letter_spacing",
            "reader.word_spacing",
            "reader.paragraph_spacing",
        )
        val registry = syncableSettings(app(), r).associateBy { it.key }

        // Set, then put back to "whatever the publisher asked for".
        r.setLineHeight(1.4)
        r.setPageMargins(1.2)
        r.setTopMargin(24.0)
        r.setBottomMargin(32.0)
        r.setHyphens(true)
        r.setLetterSpacing(0.05)
        r.setWordSpacing(0.1)
        r.setParagraphSpacing(0.4)
        for (key in nullable) {
            assertTrue(registry.getValue(key).write(SETTING_UNSET))
            assertEquals(
                "$key should read as unset",
                SETTING_UNSET,
                registry.getValue(key).read(),
            )
        }

        val prefs = r.prefs.first()
        assertNull(prefs.lineHeight)
        assertNull(prefs.pageMargins)
        assertNull(prefs.topMargin)
        assertNull(prefs.bottomMargin)
        assertNull(prefs.hyphens)
        assertNull(prefs.letterSpacing)
        assertNull(prefs.wordSpacing)
        assertNull(prefs.paragraphSpacing)
    }

    @Test
    fun `a setting that has no unset state refuses one`() = runTest {
        val r = reader()
        val registry = syncableSettings(app(), r).associateBy { it.key }
        r.setFontSize(1.5)

        assertFalse(registry.getValue("reader.font_size").write(SETTING_UNSET))
        assertEquals("1.5", registry.getValue("reader.font_size").read())
    }

    @Test
    fun `reader theme and custom swatch values round-trip independently`() = runTest {
        val r = reader()
        val registry = syncableSettings(app(), r).associateBy { it.key }
        val theme = registry.getValue("reader.theme")
        val custom = registry.getValue("reader.custom_theme")

        assertTrue(theme.write("custom:002B36:A8B5B5"))
        assertEquals("custom:002B36:A8B5B5", theme.read())
        assertEquals(
            "writing reader.theme should not overwrite an unset reader.custom_theme",
            SETTING_UNSET,
            custom.read(),
        )

        assertTrue(custom.write("002B36:A8B5B5"))
        assertEquals("002B36:A8B5B5", custom.read())

        assertTrue(theme.write("sepia"))
        assertEquals("sepia", theme.read())
        assertEquals(
            "switching away from custom should keep the swatch",
            "002B36:A8B5B5",
            custom.read(),
        )

        assertTrue(custom.write("A8B5B5:002B36"))
        assertEquals("A8B5B5:002B36", custom.read())
        assertEquals(
            "writing reader.custom_theme should not force reader.theme",
            "sepia",
            theme.read(),
        )

        assertTrue(custom.write(SETTING_UNSET))
        assertEquals(SETTING_UNSET, custom.read())
    }

    // -- Values that must be refused ---------------------------------------

    @Test
    fun `a number out of range is refused rather than clearing the setting`() = runTest {
        val r = reader()
        val registry = syncableSettings(app(), r).associateBy { it.key }
        r.setLineHeight(1.4)

        // The trap: the setter says "out of range" and "not set" the same
        // way, so passing this through would silently unset it.
        assertFalse(registry.getValue("reader.line_height").write("9.9"))
        assertEquals(1.4, r.prefs.first().lineHeight!!, 0.0001)
    }

    @Test
    fun `a value that is not a number at all is refused`() = runTest {
        val r = reader()
        val registry = syncableSettings(app(), r).associateBy { it.key }
        r.setLineHeight(1.4)

        assertFalse(registry.getValue("reader.line_height").write("abc"))
        assertFalse(registry.getValue("reader.line_height").write("NaN"))
        assertFalse(registry.getValue("reader.line_height").write(""))
        assertEquals(1.4, r.prefs.first().lineHeight!!, 0.0001)
    }

    @Test
    fun `an auto-scroll pace between two notches is refused`() = runTest {
        val r = reader()
        val registry = syncableSettings(app(), r).associateBy { it.key }
        r.setAutoScrollSpeed(7f)

        // The setter snaps to a whole notch, so taking 4.5 would file
        // 4.5 as agreed while storing 5, and this device would push its
        // own rounding back over the pace that was actually chosen.
        assertFalse(registry.getValue("reader.auto_scroll_speed").write("4.5"))
        assertEquals(7f, r.prefs.first().autoScrollSpeed, 0.0001f)
        assertTrue(registry.getValue("reader.auto_scroll_speed").write("5.0"))
        assertEquals(5f, r.prefs.first().autoScrollSpeed, 0.0001f)
    }

    @Test
    fun `a font from a newer build is refused instead of falling back`() = runTest {
        val r = reader()
        val registry = syncableSettings(app(), r).associateBy { it.key }
        val before = registry.getValue("reader.font").read()

        // The whole hazard in one line: `fromId` answers with the default
        // for an id it does not know, so accepting this would store the
        // default and push it back over a choice made on a newer build.
        assertFalse(registry.getValue("reader.font").write("a-font-from-2027"))
        assertEquals(before, registry.getValue("reader.font").read())
    }

    @Test
    fun `an unknown id is refused for every setting named by one`() = runTest {
        for (setting in registry()) {
            val before = setting.read()
            if (setting.write("\u0000not-an-id-anywhere")) {
                // Free-text settings legitimately accept anything; only
                // the id-named ones are under test here.
                continue
            }
            assertEquals("${setting.key} changed despite refusing", before, setting.read())
        }
    }

    @Test
    fun `malformed custom theme values are rejected`() = runTest {
        val r = reader()
        val registry = syncableSettings(app(), r).associateBy { it.key }
        val theme = registry.getValue("reader.theme")
        val custom = registry.getValue("reader.custom_theme")

        assertTrue(theme.write("custom:002B36:A8B5B5"))
        assertTrue(custom.write("002B36:A8B5B5"))

        for (raw in listOf(
            "custom:002B36",
            "custom:002B36:FFF",
            "custom:FF002B36:A8B5B5",
            "custom:002B36:FFA8B5B5",
            "custom:002B36:A8B5BG",
            "custom:002b36:a8b5b5",
        )) {
            assertFalse(theme.write(raw))
        }
        for (raw in listOf("002B36", "002B36:FFF", "FF002B36:A8B5B5", "002B36:FFA8B5B5", "002B36:A8B5BG")) {
            assertFalse(custom.write(raw))
        }

        assertEquals("custom:002B36:A8B5B5", theme.read())
        assertEquals("002B36:A8B5B5", custom.read())
    }

    @Test
    fun `a boolean only accepts a boolean`() = runTest {
        val a = app()
        val registry = syncableSettings(a, reader()).associateBy { it.key }
        assertFalse(registry.getValue("app.scroll_mode").write("1"))
        assertFalse(registry.getValue("app.scroll_mode").write("True"))
        assertFalse(registry.getValue("app.scroll_mode").write("yes"))
        assertTrue(registry.getValue("app.scroll_mode").write("true"))
        assertTrue(a.current().scrollMode)
    }

    @Test
    fun `a dictionary address that is not https is refused`() = runTest {
        val a = app()
        val registry = syncableSettings(a, reader()).associateBy { it.key }
        val before = registry.getValue("app.dictionary_base_url").read()

        assertFalse(registry.getValue("app.dictionary_base_url").write("http://evil.example.com"))
        assertFalse(registry.getValue("app.dictionary_base_url").write("not a url"))
        assertEquals(before, registry.getValue("app.dictionary_base_url").read())
    }

    @Test
    fun `a dictionary alternative language travels as a tag, off, or unset for automatic`() = runTest {
        val a = app()
        val setting = syncableSettings(a, reader()).first { it.key == "app.dictionary_alt_language" }
        assertEquals(SETTING_UNSET, setting.read())

        assertTrue(setting.write("fr"))
        assertEquals("fr", a.current().dictionaryAltLanguage)
        assertFalse(setting.write("fr_FR"))
        assertFalse(setting.write("not a language"))
        assertEquals("fr", setting.read())

        assertTrue(setting.write(ALT_LANGUAGE_OFF))
        assertEquals(ALT_LANGUAGE_OFF, setting.read())

        assertTrue(setting.write(SETTING_UNSET))
        assertNull(a.current().dictionaryAltLanguage)
    }

    // -- The palette, where absent and empty are different answers ---------

    @Test
    fun `a palette never chosen is not the same as one chosen empty`() = runTest {
        val a = app()
        val setting = syncableSettings(a, reader()).first { it.key == "app.highlight_tints" }

        // Never chosen. This must not travel as the default three, or it
        // would beat a device that deliberately chose none.
        assertEquals(SETTING_UNSET, setting.read())

        // Chosen empty: a real answer, and a different one.
        a.setOfferedHighlightTints(emptySet())
        assertEquals("", setting.read())

        assertTrue(setting.write(SETTING_UNSET))
        assertNull(a.offeredHighlightTintNames())
        assertEquals(SETTING_UNSET, setting.read())

        assertTrue(setting.write(""))
        assertEquals(emptySet<String>(), a.offeredHighlightTintNames())
        assertEquals("", setting.read())
    }

    @Test
    fun `a palette survives the wire in a stable order`() = runTest {
        val a = app()
        val setting = syncableSettings(a, reader()).first { it.key == "app.highlight_tints" }
        val chosen = setOf(HighlightTint.BLUE.name, HighlightTint.YELLOW.name)
        a.setOfferedHighlightTints(chosen)

        val sent = setting.read()
        assertTrue(setting.write(sent))
        assertEquals(chosen, a.offeredHighlightTintNames())
        assertEquals(sent, setting.read())
    }

    @Test
    fun `a palette naming a colour this build lacks is refused whole`() = runTest {
        val a = app()
        val setting = syncableSettings(a, reader()).first { it.key == "app.highlight_tints" }
        a.setOfferedHighlightTints(setOf(HighlightTint.YELLOW.name))

        // Half-accepting would silently drop the colour and push the
        // truncated palette back at the device that has it.
        assertFalse(setting.write("YELLOW,ULTRAVIOLET"))
        assertEquals(setOf(HighlightTint.YELLOW.name), a.offeredHighlightTintNames())
    }

    @Test
    fun `every stored tint stays legal whether or not the palette offers it`() = runTest {
        val a = app()
        val setting = syncableSettings(a, reader()).first { it.key == "app.highlight_tint_default" }
        for (tint in HighlightTint.entries) {
            assertTrue("${tint.name} should be a legal default", setting.write(tint.name))
            assertEquals(tint.name, setting.read())
        }
        assertFalse(setting.write("CHARTREUSE"))
    }

    @Test
    fun `every setting that relays out the page says so`() = runTest {
        val entries = syncableSettings(app(), reader()).associateBy { it.key }

        // Typography is the obvious half, and the prefix carries it,
        // except for the saved custom swatch palette, which does not
        // change the open book unless reader.theme also selects it.
        val liveReaderKeys = setOf("reader.custom_theme", "reader.dim_images_in_dark")
        for ((key, entry) in entries) {
            if (key.startsWith("reader.") && key !in liveReaderKeys) {
                assertTrue("$key should be held back under an open book", entry.affectsOpenBook)
            }
        }
        assertFalse(entries.getValue("reader.custom_theme").affectsOpenBook)
        assertFalse(entries.getValue("reader.dim_images_in_dark").affectsOpenBook)

        // Scrolling is not typography and is not named like it, but
        // turning it on rebuilds the page under the reader all the same.
        assertTrue(entries.getValue("app.scroll_mode").affectsOpenBook)

        // And the account-wide ones are not.
        assertFalse(entries.getValue("app.resume_last_book").affectsOpenBook)

        // A bookmark shortcut reserves space under a scrolling page.
        assertTrue(entries.getValue("app.lock_footer_on").affectsOpenBook)
    }

    @Test
    fun `weight sync canonicalizes aliases and ignores invalid values`() = runTest {
        val entry = syncableSettings(app(), reader()).single { it.key == "reader.font_weight" }
        for (raw in listOf("light", "normal", "bold", "default", "1.125")) {
            assertTrue(entry.write(raw))
            assertEquals(raw, entry.read())
        }
        assertTrue(entry.write("1.0"))
        assertEquals("normal", entry.read())
        assertTrue(entry.write("1.250"))
        for (bad in listOf("bad", "NaN", "Infinity", "0.49", "2.26", " 1.25")) {
            assertFalse(entry.write(bad))
            assertEquals("1.25", entry.read())
        }
    }

    @Test
    fun `light theme, dark theme, night schedule, and custom accent validate on sync`() = runTest {
        val r = reader()
        val registry = syncableSettings(app(), r).associateBy { it.key }

        assertTrue(registry.getValue("reader.light_theme").write("warm_paper"))
        assertEquals("warm_paper", registry.getValue("reader.light_theme").read())
        assertFalse(registry.getValue("reader.light_theme").write("midnight"))
        assertEquals("warm_paper", registry.getValue("reader.light_theme").read())

        assertTrue(registry.getValue("reader.dark_theme").write("midnight"))
        assertEquals("midnight", registry.getValue("reader.dark_theme").read())
        assertFalse(registry.getValue("reader.dark_theme").write("warm_paper"))
        assertEquals("midnight", registry.getValue("reader.dark_theme").read())

        assertTrue(registry.getValue("reader.auto_night_mode").write("true"))
        assertEquals("true", registry.getValue("reader.auto_night_mode").read())

        assertTrue(registry.getValue("reader.night_start_minutes").write("1260"))
        assertEquals("1260", registry.getValue("reader.night_start_minutes").read())
        assertFalse(registry.getValue("reader.night_start_minutes").write("-1"))
        assertFalse(registry.getValue("reader.night_start_minutes").write("1440"))
        assertEquals("1260", registry.getValue("reader.night_start_minutes").read())

        assertTrue(registry.getValue("reader.custom_accent").write("4CAF50"))
        assertEquals("4CAF50", registry.getValue("reader.custom_accent").read())
        assertFalse(registry.getValue("reader.custom_accent").write("#4CAF50"))
        assertFalse(registry.getValue("reader.custom_accent").write("4caf50"))
        assertTrue(registry.getValue("reader.custom_accent").write(SETTING_UNSET))
        assertEquals(SETTING_UNSET, registry.getValue("reader.custom_accent").read())

        assertTrue(registry.getValue("reader.theme").write("nocturne"))
        assertEquals("nocturne", registry.getValue("reader.theme").read())
        assertTrue(registry.getValue("reader.dark_theme").write("nocturne"))
        assertEquals("nocturne", registry.getValue("reader.dark_theme").read())
        assertFalse(registry.getValue("reader.light_theme").write("nocturne"))
    }

    @Test
    fun `registry order replay preserves custom theme when auto night mode is also stored`() = runTest {
        val sourceApp = app()
        val sourceReader = reader()
        configure(sourceApp, sourceReader)
        val custom = ReaderTheme.Custom(0x002B36, 0xA8B5B5)
        sourceReader.setDarkTheme(ReaderTheme.MIDNIGHT)
        sourceReader.setAutoNightMode(true)
        sourceReader.setTheme(ReaderThemeChoice.Custom(custom), clearAutoNightMode = false)

        val sent = syncableSettings(sourceApp, sourceReader).associate { it.key to it.read() }
        assertEquals("custom:002B36:A8B5B5", sent.getValue("reader.theme"))
        assertEquals("midnight", sent.getValue("reader.dark_theme"))
        assertEquals("true", sent.getValue("reader.auto_night_mode"))

        val targetSettings = syncableSettings(app(), reader())
        for (setting in targetSettings) {
            assertTrue(
                "${setting.key} refused a value another device produced",
                setting.write(sent.getValue(setting.key)),
            )
        }
        for (setting in targetSettings) {
            assertEquals(
                "${setting.key} did not match source after full registry replay",
                sent.getValue(setting.key),
                setting.read(),
            )
        }
    }

    private suspend fun configure(a: AppSettingsRepository, r: ReaderPreferencesRepository) {
        r.setFontSize(1.5)
        r.setCustomTheme(ReaderTheme.Custom(0x002B36, 0xA8B5B5))
        r.setLightTheme(ReaderTheme.PARCHMENT)
        r.setDarkTheme(ReaderTheme.TWILIGHT)
        r.setAutoNightMode(true)
        r.setNightSchedule(1200, 420)
        r.setCustomAccent(0x4CAF50)
        r.setDimImagesInDark(false)
        r.setLineHeight(1.6)
        r.setPageMargins(1.3)
        r.setHyphens(true)
        r.setLetterSpacing(0.05)
        r.setWordSpacing(0.1)
        r.setParagraphSpacing(0.4)
        r.setTextAlign(ReaderTextAlign.JUSTIFIED)
        r.setFontWeight(0.75)
        r.setFooterField(FooterSlot.LEFT, FooterField.PAGES_LEFT_CHAPTER)
        r.setFooterField(FooterSlot.RIGHT, FooterField.CLOCK)
        a.setScrollMode(true)
        a.setFooterTap(ReaderAction.BOOKMARKS)
        a.setResumeLastBook(false)
        a.setDictionaryOnLongPress(true)
        a.setDictionaryLookupEnabled(true)
        a.setOfferedHighlightTints(setOf(HighlightTint.BLUE.name, HighlightTint.GREEN.name))
        a.setHighlightDefaultTint(HighlightTint.BLUE)
    }
}
