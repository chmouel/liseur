package com.chmouel.liseur.ui.settings.search

import com.chmouel.liseur.R
import com.chmouel.liseur.ui.navigation.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {

    private fun row(title: String, summary: String? = null) =
        SettingsResult(SettingsEntry(title, Route.Settings, 0), title, summary, "Settings")

    private fun titles(query: String, rows: List<SettingsResult>) = SettingsSearch.match(query, rows).map { it.title }

    @Test
    fun accentsAndCaseDoNotMatter() {
        val rows = listOf(row("Thème"), row("Luminosité"))
        assertEquals(listOf("Thème"), titles("THEME", rows))
        assertEquals(listOf("Luminosité"), titles("luminosite", rows))
    }

    @Test
    fun everyWordMustAppearSomewhere() {
        val rows = listOf(
            row("Volume keys", "Turn pages with the volume buttons"),
            row("Keep screen on"),
        )
        assertEquals(listOf("Volume keys"), titles("volume pages", rows))
        assertEquals(emptyList<String>(), titles("volume screen", rows))
    }

    @Test
    fun textWithoutSpacesMatchesInsideWords() {
        val rows = listOf(row("翻页方式"), row("保持屏幕常亮"))
        assertEquals(listOf("保持屏幕常亮"), titles("屏幕", rows))
    }

    @Test
    fun titleMatchesComeBeforeOtherMatches() {
        val rows = listOf(
            row("Page turn style", "How the page moves"),
            row("Pinch to resize", "Change the text size"),
            row("Book context"),
            row("Fine text spacing"),
            row("Text alignment"),
            row("Font size", "Text size"),
        )
        assertEquals(
            listOf("Text alignment", "Fine text spacing", "Book context", "Pinch to resize", "Font size"),
            titles("text", rows),
        )
    }

    @Test
    fun aBlankQueryFindsNothing() {
        assertTrue(SettingsSearch.match("  ", listOf(row("Theme"))).isEmpty())
    }

    @Test
    fun rowsThePageWouldHideAreLeftOut() {
        val strings = { id: Int -> "s$id" }
        val keys = { context: SearchContext ->
            SettingsSearch.resolve(SettingsEntries.all(), context, strings).map { it.entry.key }
        }
        assertTrue(SettingsEntries.Columns.key !in keys(SearchContext(columnsAvailable = false)))
        assertTrue(SettingsEntries.Columns.key in keys(SearchContext(columnsAvailable = true)))
        assertTrue(SettingsEntries.ColorEInk.key !in keys(SearchContext(eInk = false)))
        assertTrue(SettingsEntries.ColorEInk.key in keys(SearchContext(eInk = true)))
        assertTrue(SettingsEntries.DictionarySite.key !in keys(SearchContext(dictionaryLookup = false)))
    }

    @Test
    fun aNestedPageShowsItsParentInThePath() {
        val names = mapOf(
            SettingsEntries.TapZones.title to "Tap zones",
            Route.ReadingNavigation.settingsTitle to "Reading and navigation",
            Route.PageTaps.settingsTitle to "Page taps",
        )
        val result = SettingsSearch.resolve(listOf(SettingsEntries.TapZones), SearchContext()) { names[it] ?: "?" }
        assertEquals("Reading and navigation › Page taps", result.single().path)
    }

    @Test
    fun footerTapOpensWithTheOtherPageShortcuts() {
        val footer = SettingsEntries.all().single { it.key == "footer_tap" }
        assertEquals(Route.PageTaps, footer.page)
        assertEquals(SettingsEntries.Corners.values.first().section, footer.section)
    }

    @Test
    fun selectionToolbarLivesUnderReadingNavigation() {
        val names = mapOf(
            SettingsEntries.SelectionToolbar.title to "Selection toolbar",
            SettingsEntries.SelectionToolbar.summary to "Highlight colours",
            Route.ReadingNavigation.settingsTitle to "Reading and navigation",
        )
        val result = SettingsSearch.resolve(listOf(SettingsEntries.SelectionToolbar), SearchContext()) { names[it] ?: "?" }
        assertEquals(Route.ReadingNavigation, result.single().entry.page)
        assertEquals("Reading and navigation", result.single().path)
        assertEquals(listOf("Selection toolbar"), titles("highlight", result))
    }

    @Test
    fun everyRowHasItsOwnKey() {
        val keys = SettingsEntries.all().map { it.key }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun bookServerLivesUnderSettingsLibrary() {
        val names = mapOf(
            SettingsEntries.ServerAccount.title to "Book server",
            SettingsEntries.ServerAccount.summary to "Browse, download and sync books with calibre-web, Komga, BookOrbit, liseur-sync or OPDS",
            SettingsEntries.ServerAccount.section to "Library",
            Route.Settings.settingsTitle to "Settings",
            Route.ServerAccount.settingsTitle to "Book server",
            Route.GoogleDrive.settingsTitle to "Google Drive",
            Route.Hardcover.settingsTitle to "Hardcover",
        )
        val result = SettingsSearch.resolve(listOf(SettingsEntries.ServerAccount), SearchContext()) { names[it] ?: "?" }
        assertEquals(Route.Settings, result.single().entry.page)
        assertEquals("Settings › Library", result.single().path)
        assertEquals(listOf("Book server"), titles("calibre", result))
        assertEquals("Book server", names[Route.ServerAccount.settingsTitle])
        assertEquals("Google Drive", names[Route.GoogleDrive.settingsTitle])
        assertEquals("Hardcover", names[Route.Hardcover.settingsTitle])
    }

    @Test
    fun mobileDownloadsExpandsSettingsAdvancedInPageOrder() {
        assertEquals(Route.Settings, SettingsEntries.MobileDownloads.page)
        assertEquals(R.string.settings_advanced, SettingsEntries.MobileDownloads.section)
        assertTrue(SettingsEntries.MobileDownloads.advanced)

        val settingsAdvanced = SettingsEntries.all()
            .filter { it.page == Route.Settings && it.advanced }
            .map { it.key }
        assertEquals(
            listOf(
                SettingsEntries.DynamicColor.key,
                SettingsEntries.AppLanguage.key,
                SettingsEntries.MobileDownloads.key,
                SettingsEntries.HiddenBooks.key,
                SettingsEntries.Backup.key,
            ),
            settingsAdvanced,
        )

        val missingAdvancedFlag = SettingsEntries.all()
            .filter { it.section == R.string.settings_advanced && !it.advanced }
            .map { it.key }
        assertEquals(emptyList<String>(), missingAdvancedFlag)
    }
}
