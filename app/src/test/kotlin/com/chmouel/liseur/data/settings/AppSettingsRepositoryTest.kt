package com.chmouel.liseur.data.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.chmouel.liseur.domain.LibraryLayout
import com.chmouel.liseur.domain.LibraryScope
import com.chmouel.liseur.readaloud.PlayerSize
import com.chmouel.liseur.reader.dictionary.ALT_LANGUAGE_OFF
import com.chmouel.liseur.reader.annotations.SelectionAction
import com.chmouel.liseur.reader.annotations.SelectionActionIcon
import com.chmouel.liseur.reader.annotations.SelectionActionStyle
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.json.JSONObject

class AppSettingsRepositoryTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun store(name: String = "app.preferences_pb") =
        PreferenceDataStoreFactory.create { folder.newFile(name) }

    private fun LibraryScope.opposite(): LibraryScope =
        if (this == LibraryScope.SIMPLE) LibraryScope.DETAILED else LibraryScope.SIMPLE

    @Test
    fun `read aloud speed survives a backup at full precision`() = runTest {
        val source = AppSettingsRepository(store())
        val restored = AppSettingsRepository(store("restored.preferences_pb"))
        for (speed in listOf(1.25f, 1.3f, 2.4f)) {
            source.setReadAloudSpeed(speed)
            val backup = JSONObject(source.backupValues().toString())
            assertEquals(speed, backup.getDouble("read_aloud_speed").toFloat())
            restored.restoreBackupValues(backup)
            assertEquals(speed, restored.current().readAloudSpeed)
        }
    }

    @Test
    fun `the listening player size stays on this device`() = runTest {
        val store = store("player-size.preferences_pb")
        val repo = AppSettingsRepository(store)
        assertEquals(PlayerSize.MINI, repo.current().listeningPlayerSize)
        repo.setListeningPlayerSize(PlayerSize.EXPANDED)
        assertEquals(PlayerSize.EXPANDED, repo.current().listeningPlayerSize)
        repo.setListeningPlayerSize(PlayerSize.FULL)
        assertEquals(PlayerSize.FULL, repo.current().listeningPlayerSize)
        assertFalse(JSONObject(repo.backupValues().toString()).has("listening_player_size"))

        store.edit { it[stringPreferencesKey("listening_player_size")] = "HUGE" }
        assertEquals(PlayerSize.MINI, repo.current().listeningPlayerSize)
    }

    @Test
    fun `the narration question is answered once and stays on this device`() = runTest {
        val repo = AppSettingsRepository(store("narration-intro.preferences_pb"))
        assertFalse(repo.current().narrationIntroSeen)
        repo.setNarrationIntroSeen()
        repo.setNarrationIntroSeen()
        assertTrue(repo.current().narrationIntroSeen)
        assertFalse(JSONObject(repo.backupValues().toString()).has("narration_intro_seen"))
    }

    @Test
    fun `concurrent selection toolbar edits preserve every change`() = runTest {
        val repo = AppSettingsRepository(store("selection-layout.preferences_pb"))
        coroutineScope {
            repeat(4) { launch { repo.updateSelectionActionLayout { layout ->
                layout.moveTo(SelectionAction.NOTE.id, layout.shown.indexOfFirst { it.action == SelectionAction.NOTE } + 1, toHidden = false)
            } } }
            launch { repo.updateSelectionActionLayout { it.withStyle(SelectionAction.COPY.id, SelectionActionStyle.LABEL) } }
            launch { repo.updateSelectionActionLayout { it.withLabel(SelectionAction.COPY.id, "Copy, please: 中文") } }
            launch { repo.updateSelectionActionLayout { it.withIcon(SelectionAction.COPY.id, SelectionActionIcon.STAR) } }
            launch { repo.updateSelectionActionLayout {
                it.withWebsite("custom_6ed9c95b-9a2f-4f26-a573-d7356b0cd68e", "One", "https://one.example/?q={text}", null)
            } }
            launch { repo.updateSelectionActionLayout {
                it.withWebsite("custom_4bdbd75e-b8a0-4826-80ca-51c50660464d", "Two", "https://two.example/{text}", SelectionActionIcon.BOOK)
            } }
        }
        val entries = repo.settings.first().selectionActionLayout.entries
        assertEquals(4, entries.indexOfFirst { it.action == SelectionAction.NOTE })
        assertEquals(SelectionActionStyle.LABEL, entries.first { it.action == SelectionAction.COPY }.style)
        assertEquals("Copy, please: 中文", entries.first { it.action == SelectionAction.COPY }.customLabel)
        assertEquals(SelectionActionIcon.STAR, entries.first { it.action == SelectionAction.COPY }.customIcon)
        assertEquals(setOf("One", "Two"), entries.filter { it.action == null }.map { it.customLabel }.toSet())
    }

    @Test
    fun `automatic dictionary is on by default, can be turned off, and survives backup without enabling online lookup`() = runTest {
        val repo = AppSettingsRepository(store("dictionary.preferences_pb"))
        assertTrue(repo.settings.first().dictionaryOnLongPress)
        repo.setDictionaryOnLongPress(false)
        assertFalse(repo.settings.first().dictionaryOnLongPress)
        assertFalse(repo.settings.first().dictionaryLookupEnabled)
        val restored = AppSettingsRepository(store("dictionary-restored.preferences_pb"))
        restored.restoreBackupValues(repo.backupValues())
        assertFalse(restored.settings.first().dictionaryOnLongPress)
        assertFalse(restored.settings.first().dictionaryLookupEnabled)
    }

    @Test
    fun `vocabulary autosave defaults on and a saved opt out survives backup`() = runTest {
        assertTrue(AppSettings().vocabularyAutoSave)
        val repo = AppSettingsRepository(store("vocabulary-autosave.preferences_pb"))
        assertTrue(repo.settings.first().vocabularyAutoSave)
        assertFalse(repo.settings.first().dictionaryLookupEnabled)

        repo.setVocabularyAutoSave(false)
        assertFalse(repo.settings.first().vocabularyAutoSave)
        val restored = AppSettingsRepository(store("vocabulary-autosave-restored.preferences_pb"))
        restored.restoreBackupValues(repo.backupValues())
        assertFalse(restored.settings.first().vocabularyAutoSave)
    }

    @Test
    fun `vocabulary settings restore within bounds and leave reminders device local`() = runTest {
        val source = AppSettingsRepository(store("vocabulary-source.preferences_pb"))
        source.setVocabularyAutoSave(true)
        source.setVocabularySaveContext(false)
        source.setVocabularyLimits(12, 45)
        source.setVocabularyReminders(true)
        val backup = source.backupValues()
        assertFalse(backup.has("vocabulary_reminders"))

        val destination = AppSettingsRepository(store("vocabulary-restored.preferences_pb"))
        destination.restoreBackupValues(backup)
        val restored = destination.settings.first()
        assertTrue(restored.vocabularyAutoSave)
        assertFalse(restored.vocabularySaveContext)
        assertEquals(12, restored.vocabularyNewLimit)
        assertEquals(45, restored.vocabularyReviewLimit)
        assertFalse(restored.vocabularyReminders)

        backup.put("vocabulary_new_limit", -5).put("vocabulary_review_limit", 20000)
        destination.restoreBackupValues(backup)
        assertEquals(0, destination.settings.first().vocabularyNewLimit)
        assertEquals(9999, destination.settings.first().vocabularyReviewLimit)
    }

    @Test
    fun `codex is available by default and disabling it survives settings backup`() = runTest {
        val repo = AppSettingsRepository(store("codex.preferences_pb"))
        assertTrue(repo.settings.first().codexEnabled)
        repo.setCodexEnabled(false)
        assertFalse(repo.settings.first().codexEnabled)
        val restored = AppSettingsRepository(store("codex-restored.preferences_pb"))
        restored.restoreBackupValues(repo.backupValues())
        assertFalse(restored.settings.first().codexEnabled)
        assertNull(restored.settings.first().companionProvider)
    }

    @Test
    fun `companion answer language survives backup, can be cleared and rejects junk`() = runTest {
        val repo = AppSettingsRepository(store("companion-language.preferences_pb"))
        assertEquals("", repo.settings.first().companionLanguage)

        repo.setCompanionLanguage("pt-BR")
        assertEquals("pt-BR", repo.settings.first().companionLanguage)
        repo.setCompanionLanguage(COMPANION_LANGUAGE_APP)
        assertEquals(COMPANION_LANGUAGE_APP, repo.settings.first().companionLanguage)

        val restored = AppSettingsRepository(store("companion-language-restored.preferences_pb"))
        restored.restoreBackupValues(repo.backupValues())
        assertEquals(COMPANION_LANGUAGE_APP, restored.settings.first().companionLanguage)

        restored.setCompanionLanguage("not a language")
        assertEquals("", restored.settings.first().companionLanguage)

        restored.setCompanionLanguage("fr")
        val backup = restored.backupValues()
        assertTrue(backup.has("companion_language"))
        val destination = AppSettingsRepository(store("companion-language-destination.preferences_pb"))
        destination.restoreBackupValues(backup)
        assertEquals("fr", destination.settings.first().companionLanguage)

        destination.setCompanionLanguage("")
        assertEquals("", destination.settings.first().companionLanguage)

        // A junk value in the backup falls back to the book's language on read.
        backup.put("companion_language", "junk")
        val junk = AppSettingsRepository(store("companion-language-junk.preferences_pb"))
        junk.restoreBackupValues(backup)
        assertEquals("", junk.settings.first().companionLanguage)
    }

    @Test
    fun `chapter recap instructions survive backup and can be cleared`() = runTest {
        val repo = AppSettingsRepository(store("recaps.preferences_pb"))
        assertEquals("", repo.settings.first().companionInstructions)
        repo.setCompanionInstructions("  Écris en français.  ")
        val restored = AppSettingsRepository(store("recaps-restored.preferences_pb"))
        restored.restoreBackupValues(repo.backupValues())
        assertEquals("Écris en français.", restored.settings.first().companionInstructions)
        restored.setCompanionInstructions("  ")
        assertEquals("", restored.settings.first().companionInstructions)
    }

    @Test
    fun `choosing Gemini for the companion stores the recommended model only when none was stored`() = runTest {
        val fresh = AppSettingsRepository(store("fresh.preferences_pb"))
        fresh.chooseCompanionGemini("gemini", "recommended")
        assertEquals("gemini", fresh.settings.first().companionProvider)
        assertEquals("recommended", fresh.settings.first().companionGeminiModel)

        val chosen = AppSettingsRepository(store("chosen.preferences_pb"))
        chosen.setCompanionGeminiModel("mine")
        chosen.chooseCompanionGemini("gemini", "recommended")
        assertEquals("mine", chosen.settings.first().companionGeminiModel)

        // Already on Gemini with the default: stays on the default.
        val using = AppSettingsRepository(store("using.preferences_pb"))
        using.setCompanionProvider("gemini")
        using.chooseCompanionGemini("gemini", "recommended")
        assertNull(using.settings.first().companionGeminiModel)
    }

    @Test
    fun `saving a Gemini key adopts Gemini for the companion and voice only when no server or provider is set`() = runTest {
        val fresh = AppSettingsRepository(store("gemini-fresh.preferences_pb"))
        fresh.adoptGeminiDefaults("gemini", "gemini-3.1-flash-lite")
        val adopted = fresh.settings.first()
        assertEquals("gemini", adopted.companionProvider)
        assertEquals("gemini-3.1-flash-lite", adopted.companionGeminiModel)
        assertEquals("gemini", adopted.readAloudProvider)

        // With an AI server already listed, neither provider is touched.
        val withServer = AppSettingsRepository(store("gemini-server.preferences_pb"))
        withServer.addServer("Local", "http://127.0.0.1:11434/v1")
        withServer.adoptGeminiDefaults("gemini", "gemini-3.1-flash-lite")
        val untouched = withServer.settings.first()
        assertNull(untouched.companionProvider)
        assertNull(untouched.companionGeminiModel)
        assertNull(untouched.readAloudProvider)

        // When one feature already has a provider chosen, only the unset one adopts Gemini.
        val voiceChosen = AppSettingsRepository(store("gemini-voice.preferences_pb"))
        voiceChosen.setReadAloudProvider("device")
        voiceChosen.setCompanionGeminiModel("custom-model")
        voiceChosen.adoptGeminiDefaults("gemini", "gemini-3.1-flash-lite")
        val partial = voiceChosen.settings.first()
        assertEquals("device", partial.readAloudProvider)
        assertEquals("gemini", partial.companionProvider)
        assertEquals("custom-model", partial.companionGeminiModel)

        val companionChosen = AppSettingsRepository(store("gemini-companion.preferences_pb"))
        companionChosen.setCompanionProvider("gemini")
        companionChosen.adoptGeminiDefaults("gemini", "gemini-3.1-flash-lite")
        val existing = companionChosen.settings.first()
        assertEquals("gemini", existing.companionProvider)
        assertNull(existing.companionGeminiModel)
        assertEquals("gemini", existing.readAloudProvider)
    }

    @Test
    fun `saving a Gemini key leaves unreadable server settings untouched`() = runTest {
        val store = store()
        store.edit { it[ServerSettings.SERVERS] = "[" }
        val repo = AppSettingsRepository(store)

        repo.adoptGeminiDefaults("gemini", "recommended")

        val settings = repo.settings.first()
        assertNull(settings.companionProvider)
        assertNull(settings.companionGeminiModel)
        assertNull(settings.readAloudProvider)
        assertEquals("[", store.data.first()[ServerSettings.SERVERS])
    }

    @Test
    fun `volume key mode is on by default`() = runTest {
        assertEquals(VolumeKeyMode.ON, AppSettings().volumeKeyMode)
        assertEquals(VolumeKeyMode.ON, AppSettingsRepository(store()).settings.first().volumeKeyMode)
    }

    @Test
    fun `legacy volume key preference maps to on or off`() = runTest {
        listOf(
            true to VolumeKeyMode.ON,
            false to VolumeKeyMode.OFF,
        ).forEach { (enabled, expected) ->
            val store = store("volume-keys-$enabled.preferences_pb")
            store.edit { it[booleanPreferencesKey("volume_keys_turn_pages")] = enabled }

            assertEquals(expected, AppSettingsRepository(store).settings.first().volumeKeyMode)
        }
    }

    @Test
    fun `volume key mode persists and removes the legacy preference`() = runTest {
        val store = store()
        val repo = AppSettingsRepository(store)

        VolumeKeyMode.entries.forEach { mode ->
            repo.setVolumeKeyMode(mode)

            assertEquals(mode, repo.settings.first().volumeKeyMode)
            assertEquals(mode.id, store.data.first()[stringPreferencesKey("volume_keys_mode")])
            assertNull(store.data.first()[booleanPreferencesKey("volume_keys_turn_pages")])
        }
    }

    @Test
    fun `legacy volume key preference is exported as a mode`() = runTest {
        val store = store()
        store.edit { it[booleanPreferencesKey("volume_keys_turn_pages")] = false }

        val backup = AppSettingsRepository(store).backupValues()

        assertEquals("off", backup.getString("volume_keys_mode"))
        assertFalse(backup.has("volume_keys_turn_pages"))
    }

    @Test
    fun `pinch to resize is on by default in app settings`() {
        assertTrue(AppSettings().pinchToResize)
    }

    @Test
    fun `an unconfigured store defaults pinch to resize to on`() = runTest {
        val repo = AppSettingsRepository(store())
        assertTrue(repo.settings.first().pinchToResize)
    }

    @Test
    fun `an existing disabled setting is preserved without migration`() = runTest {
        val store = store()
        store.edit { it[booleanPreferencesKey("pinch_to_resize")] = false }

        val repo = AppSettingsRepository(store)
        assertFalse(repo.settings.first().pinchToResize)
    }

    @Test
    fun `an existing enabled setting is preserved`() = runTest {
        val store = store()
        store.edit { it[booleanPreferencesKey("pinch_to_resize")] = true }

        val repo = AppSettingsRepository(store)
        assertTrue(repo.settings.first().pinchToResize)
    }

    @Test
    fun `pinch to resize survives being changed`() = runTest {
        val repo = AppSettingsRepository(store())
        repo.setPinchToResize(false)
        assertFalse(repo.settings.first().pinchToResize)

        repo.setPinchToResize(true)
        assertTrue(repo.settings.first().pinchToResize)
    }

    @Test
    fun `the footer is locked unless the reader unlocked it`() = runTest {
        assertEquals(ReaderAction.DISABLED, AppSettings().footerTap)
        val app = AppSettingsRepository(store())
        assertEquals(ReaderAction.DISABLED, app.current().footerTap)
        assertFalse(app.backupValues().has("footer_tap"))
    }

    @Test
    fun `a footer the reader unlocked stays unlocked`() = runTest {
        val store = store()
        store.edit { it[booleanPreferencesKey("lock_footer_on")] = false }

        val app = AppSettingsRepository(store)
        assertEquals(ReaderAction.CYCLE, app.current().footerTap)
        assertEquals("cycle", app.backupValues().getString("footer_tap"))
        assertFalse(app.backupValues().has("lock_footer_on"))
    }

    @Test
    fun `old archives override newer choices and explicit actions win in mixed archives`() = runTest {
        val app = AppSettingsRepository(store())
        app.setFooterTap(ReaderAction.BOOKMARKS)
        val backup = app.backupValues()
        app.restoreBackupValues(JSONObject().put("lock_footer_on", false))
        assertEquals(ReaderAction.CYCLE, app.current().footerTap)
        app.restoreBackupValues(backup.put("lock_footer_on", true))
        assertEquals(ReaderAction.BOOKMARKS, app.current().footerTap)
        app.restoreBackupValues(JSONObject().put("footer_tap", "unknown"))
        assertEquals(ReaderAction.DISABLED, app.current().footerTap)
    }

    @Test
    fun `malformed footer values reject the archive before changing the action`() = runTest {
        val app = AppSettingsRepository(store())
        app.setFooterTap(ReaderAction.BOOKMARKS)
        for (invalid in listOf(
            JSONObject().put("lock_footer_on", JSONObject.NULL),
            JSONObject().put("lock_footer_on", "false"),
            JSONObject().put("footer_tap", false).put("lock_footer_on", true),
            JSONObject().put("footer_tap", JSONObject.NULL),
        )) {
            val result = runCatching { app.restoreBackupValues(invalid) }
            assertTrue(result.exceptionOrNull() is IllegalArgumentException)
            assertEquals(ReaderAction.BOOKMARKS, app.current().footerTap)
        }
    }

    @Test
    fun `one local pin per book survives unrelated deletions and never enters a backup`() = runTest {
        val app = AppSettingsRepository(store())
        app.toggleBookmarkPin("first", "map")
        app.toggleBookmarkPin("second", "index")
        app.toggleBookmarkPin("first", "glossary")
        app.clearBookmarkPin("first", "map")
        assertEquals("glossary", app.pinnedBookmark("first").first())
        assertEquals("index", app.pinnedBookmark("second").first())
        assertEquals(0, app.backupValues().length())

        app.clearBookmarkPin("first", "glossary")
        assertNull(app.pinnedBookmark("first").first())
        app.toggleBookmarkPin("second", "index")
        assertNull(app.pinnedBookmark("second").first())

        app.toggleBookmarkPin("first", "new")
        app.toggleBookmarkPin("second", "kept")
        app.clearBookmarkPins(listOf("first", "third"))
        assertNull(app.pinnedBookmark("first").first())
        assertEquals("kept", app.pinnedBookmark("second").first())
    }

    @Test
    fun `read aloud asks for one sentence at a time until changed`() = runTest {
        val repo = AppSettingsRepository(store())
        assertEquals(1, repo.settings.first().readAloudSentencesPerRequest)

        repo.setReadAloudSentencesPerRequest(3)
        assertEquals(3, repo.settings.first().readAloudSentencesPerRequest)
    }

    @Test
    fun `sentences per request out of range are brought within it`() = runTest {
        val store = store()
        val repo = AppSettingsRepository(store)
        store.edit { it[intPreferencesKey("read_aloud_sentences_per_request")] = 0 }
        assertEquals(1, repo.settings.first().readAloudSentencesPerRequest)
        store.edit { it[intPreferencesKey("read_aloud_sentences_per_request")] = 99 }
        assertEquals(5, repo.settings.first().readAloudSentencesPerRequest)

        repo.setReadAloudSentencesPerRequest(9)
        assertEquals(5, store.data.first()[intPreferencesKey("read_aloud_sentences_per_request")])
    }

    @Test
    fun `a speech model and its voice are saved together`() = runTest {
        val repo = AppSettingsRepository(store())
        val url = "http://192.168.1.10:8880/v1"
        repo.selectReadAloudServer((repo.addServer("Kokoro", url) as ServerChange.Saved).id)
        repo.setSpeechServerModelAndVoice(url, " hexgrad/Kokoro-82M ", "af_bella")
        val saved = repo.settings.first()
        assertEquals("hexgrad/Kokoro-82M", saved.speechServerModel)
        assertEquals("af_bella", saved.speechServerVoice)

        repo.setSpeechServerModelAndVoice(url, "Qwen/Qwen3-TTS-VoiceDesign", " ")
        val typed = repo.settings.first()
        assertEquals("Qwen/Qwen3-TTS-VoiceDesign", typed.speechServerModel)
        assertEquals(null, typed.speechServerVoice)
    }

    @Test
    fun `a voice and the language it is remembered for are written together`() = runTest {
        val store = store()
        val repo = AppSettingsRepository(store)
        val english = VoicePreference("device", "engine", "", "en", "en-gb-x-a")
        val french = VoicePreference("device", "engine", "", "fr", "fr-fr-x-b")

        assertTrue(repo.editReadAloudVoice { setDeviceVoice(english.voice); remember(english); true })
        assertTrue(repo.editReadAloudVoice { setDeviceVoice(french.voice); remember(french); true })

        // As after the app restarts: each language keeps its own voice.
        val s = AppSettingsRepository(store).settings.first()
        assertEquals("fr-fr-x-b", s.deviceVoice)
        assertEquals(setOf(english, french), s.voicePreferences.toSet())
    }

    @Test
    fun `an edit that gives up writes nothing`() = runTest {
        val repo = AppSettingsRepository(store())
        repo.setDeviceVoice("kept")

        val pref = VoicePreference("device", "engine", "", "en", "dropped")
        assertFalse(repo.editReadAloudVoice { setDeviceVoice("dropped"); remember(pref); false })

        val s = repo.settings.first()
        assertEquals("kept", s.deviceVoice)
        assertTrue(s.voicePreferences.isEmpty())
    }

    @Test
    fun `the dictionary alternative language is automatic until chosen, and can be turned off`() = runTest {
        val repo = AppSettingsRepository(store())
        assertNull(repo.settings.first().dictionaryAltLanguage)

        repo.setDictionaryAltLanguage("fr")
        assertEquals("fr", repo.settings.first().dictionaryAltLanguage)

        repo.setDictionaryAltLanguage(ALT_LANGUAGE_OFF)
        assertEquals(ALT_LANGUAGE_OFF, repo.settings.first().dictionaryAltLanguage)

        repo.setDictionaryAltLanguage(null)
        assertNull(repo.settings.first().dictionaryAltLanguage)
    }

    @Test
    fun `a stored alternative language that is not one is ignored`() = runTest {
        val store = store()
        store.edit { it[stringPreferencesKey("dictionary_alt_language")] = "not a language" }

        assertNull(AppSettingsRepository(store).settings.first().dictionaryAltLanguage)
    }

    @Test
    fun `Home shows reading time and streak by default and remembers hiding them across backups`() = runTest {
        val store = store()
        val repo = AppSettingsRepository(store)
        val layout = repo.current().libraryLayout
        assertTrue(layout.homePulse)

        repo.setLibraryLayout(layout.copy(homePulse = false))
        assertFalse(AppSettingsRepository(store).current().libraryLayout.homePulse)

        val restored = AppSettingsRepository(store("restored.preferences_pb"))
        restored.restoreBackupValues(repo.backupValues())
        assertFalse(restored.current().libraryLayout.homePulse)

        restored.setLibraryLayout(restored.current().libraryLayout.copy(homePulse = true))
        assertTrue(restored.current().libraryLayout.homePulse)
    }

    @Test
    fun `the tabs are on by default`() = runTest {
        val store = store()
        val repo = AppSettingsRepository(store)
        assertEquals(LibraryScope.DETAILED, repo.settings.first().libraryLayout.scope)

        store.edit { it[stringPreferencesKey("theme_mode")] = "DARK" }
        assertEquals(LibraryScope.DETAILED, repo.settings.first().libraryLayout.scope)

        repo.setLibraryLayout(LibraryLayout(scope = LibraryScope.SIMPLE))
        assertEquals(LibraryScope.SIMPLE, repo.settings.first().libraryLayout.scope)
    }

    @Test
    fun `the stored bar of an older version reads as a scope`() = runTest {
        val store = store()
        store.edit { it[booleanPreferencesKey("library_bottom_bar")] = false }
        assertEquals(LibraryScope.SIMPLE, AppSettingsRepository(store).settings.first().libraryLayout.scope)

        store.edit { it[booleanPreferencesKey("library_bottom_bar")] = true }
        assertEquals(LibraryScope.DETAILED, AppSettingsRepository(store).settings.first().libraryLayout.scope)
    }

    @Test
    fun `a legacy bar is exported as a scope`() = runTest {
        val store = store()
        store.edit { it[booleanPreferencesKey("library_bottom_bar")] = false }

        val backup = AppSettingsRepository(store).backupValues()

        assertEquals(LibraryScope.SIMPLE.id, backup.getString("library_scope"))
        assertFalse(backup.has("library_bottom_bar"))
    }

    @Test
    fun `the scope round trips through a backup`() = runTest {
        LibraryScope.entries.forEach { scope ->
            val repo = AppSettingsRepository(store("scope-${scope.id}.preferences_pb"))
            repo.setLibraryLayout(LibraryLayout(scope = scope))

            val restored = AppSettingsRepository(store("scope-restored-${scope.id}.preferences_pb"))
            restored.restoreBackupValues(repo.backupValues())

            assertEquals(scope, restored.settings.first().libraryLayout.scope)
        }
    }

    @Test
    fun `a restored legacy bar replaces the saved scope, and is then gone`() = runTest {
        listOf(
            false to LibraryScope.SIMPLE,
            true to LibraryScope.DETAILED,
        ).forEach { (legacyTabs, expected) ->
            val store = store("legacy-restore-$legacyTabs.preferences_pb")
            val repo = AppSettingsRepository(store)
            // Saved the other way round, so the backup has to win.
            repo.setLibraryLayout(LibraryLayout(scope = expected.opposite()))
            val backup = JSONObject().put("library_bottom_bar", legacyTabs)

            repo.restoreBackupValues(backup)

            assertEquals(expected, repo.settings.first().libraryLayout.scope)
            assertNull(store.data.first()[booleanPreferencesKey("library_bottom_bar")])
        }
    }

    @Test
    fun `a backup that carries both keys takes the scope and drops the bar`() = runTest {
        val store = store()
        val repo = AppSettingsRepository(store)
        val backup = JSONObject()
            .put("library_scope", LibraryScope.SIMPLE.id)
            .put("library_bottom_bar", true)

        repo.restoreBackupValues(backup)

        assertEquals(LibraryScope.SIMPLE, repo.settings.first().libraryLayout.scope)
        assertNull(store.data.first()[booleanPreferencesKey("library_bottom_bar")])
    }

    @Test
    fun `support card stamp clamps to card bounds, clears cleanly, and stays out of backups`() = runTest {
        val store = store()
        val repo = AppSettingsRepository(store)
        assertNull(repo.settings.first().cardStamp)

        repo.setCardStamp(CardStamp(x = 0.02f, y = 0.99f, stampedAt = 123_456L))
        val clamped = repo.settings.first().cardStamp
        assertEquals(CardStamp(CardStamp.MIN_X, CardStamp.MAX_Y, 123_456L), clamped)
        assertFalse(repo.backupValues().has("support_card_stamp"))

        repo.setCardStamp(null)
        assertNull(repo.settings.first().cardStamp)
        assertNull(CardStamp.decode("malformed"))
        assertNull(CardStamp.decode("NaN,0.5,100"))
    }
}
