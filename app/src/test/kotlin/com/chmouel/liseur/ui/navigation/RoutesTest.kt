package com.chmouel.liseur.ui.navigation

import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.toMutableStateList
import com.chmouel.liseur.ui.launch.LaunchTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutesTest {

    private val deep = listOf(
        Route.Library,
        Route.Stats,
        Route.BookDetails("content://books/1"),
        Route.BookStats("content://books/1", "Le Rouge et le Noir — tome 1"),
    )

    @Test
    fun aStackRoundTrips() {
        assertEquals(deep, decodeRoutes(encodeRoutes(deep)))
        val settings = listOf(Route.Library, Route.Settings, Route.About, Route.Licences)
        assertEquals(settings, decodeRoutes(encodeRoutes(settings)))
        val search = listOf(Route.Library, Route.Settings, Route.About, Route.SettingsSearch)
        assertEquals(search, decodeRoutes(encodeRoutes(search)))
        val servers = listOf(Route.Library, Route.Settings, Route.ServerAccount, Route.GoogleDrive, Route.Hardcover)
        assertEquals(servers, decodeRoutes(encodeRoutes(servers)))
        val missing = listOf(Route.Library, Route.Settings, Route.WatchedFolders, Route.MissingBooks)
        assertEquals(missing, decodeRoutes(encodeRoutes(missing)))
    }

    @Test
    fun serverPagesAreSettingsPages() {
        assertTrue(Route.ServerAccount.isSettingsPage)
        assertTrue(Route.GoogleDrive.isSettingsPage)
        assertTrue(Route.Hardcover.isSettingsPage)
    }

    @Test
    fun nestedSettingsPagesReturnToTheirParentAndSurviveRestore() {
        listOf(
            Route.ReadingNavigation to Route.SelectionToolbar,
            Route.ReadingNavigation to Route.PageTaps,
            Route.ReadingNavigation to Route.VocabularySettings,
            Route.About to Route.Support,
        ).forEach { (parent, page) ->
            assertTrue(page.isSettingsPage)
            val stack = mutableListOf(Route.Library, Route.Settings, parent)
            stack.push(page)
            assertEquals(stack, decodeRoutes(encodeRoutes(stack)))
            stack.pop()
            assertEquals(listOf(Route.Library, Route.Settings, parent), stack)
        }
    }

    @Test
    fun bookArgumentsThatLookLikeTagsStayArguments() {
        val stack = listOf(
            Route.Library,
            Route.BookStats(bookUrl = "Settings", title = "BookStats"),
            Route.BookDetails(bookUrl = "BookStats"),
        )
        assertEquals(stack, decodeRoutes(encodeRoutes(stack)))
    }

    @Test
    fun anythingUnreadableRestoresAsTheLibrary() {
        val library = listOf(Route.Library)
        assertEquals(library, decodeRoutes(emptyList()))
        assertEquals(library, decodeRoutes(listOf("Library", "Nowhere")))
        assertEquals(library, decodeRoutes(listOf("Library", "BookStats", "content://books/1")))
        assertEquals(library, decodeRoutes(listOf("Library", "BookDetails")))
        assertEquals(library, decodeRoutes(listOf("Settings")))
    }

    @Test
    fun theSaverRestoresWhatItSaved() {
        val scope = SaverScope { true }
        val saved = with(RouteBackStackSaver) { scope.save(deep.toMutableStateList()) }
        val restored = RouteBackStackSaver.restore(saved!!)
        assertEquals(deep, restored?.toList())
    }

    @Test
    fun popNeverClosesTheLibrary() {
        val stack = mutableListOf<Route>(Route.Library, Route.Settings)
        stack.pop()
        stack.pop()
        assertEquals(listOf(Route.Library), stack)
    }

    @Test
    fun pushingTheScreenOnTopDoesNothing() {
        val stack = mutableListOf<Route>(Route.Library, Route.Settings)
        stack.push(Route.Settings)
        assertEquals(listOf(Route.Library, Route.Settings), stack)
        stack.push(Route.ServerAccount)
        assertEquals(listOf(Route.Library, Route.Settings, Route.ServerAccount), stack)
    }

    @Test
    fun shortcutsSelectTheRequestedTabWithoutStackingStatsOverThePager() {
        assertEquals(MainTab.LIBRARY, LaunchTarget.LIBRARY.launchTab)
        assertEquals(MainTab.STATS, LaunchTarget.STATS.launchTab)
        assertEquals(listOf(Route.Library), launchStack(LaunchTarget.LIBRARY, pagerActive = true))
        assertEquals(listOf(Route.Library), launchStack(LaunchTarget.STATS, pagerActive = true))
        assertEquals(listOf(Route.Library, Route.Stats), launchStack(LaunchTarget.STATS, pagerActive = false))
        assertEquals(listOf(Route.Library, Route.Vocabulary), launchStack(LaunchTarget.VOCABULARY, pagerActive = true))
    }

    @Test
    fun contentKeysTellBooksApart() {
        val a = Route.BookStats("content://books/1", "A")
        val b = Route.BookStats("content://books/2", "A")
        assertNotEquals(a.contentKey, b.contentKey)
        assertNotEquals(a.contentKey, Route.BookDetails("content://books/1").contentKey)
        assertEquals("Settings", Route.Settings.contentKey)
    }

    @Test
    fun anotherSettingsPageReplacesTheOpenOne() {
        val stack = mutableListOf(Route.Library, Route.Settings, Route.About, Route.Licences)
        stack.openDetail(Route.HiddenBooks)
        assertEquals(listOf(Route.Library, Route.Settings, Route.HiddenBooks), stack)
        stack.openDetail(Route.WatchedFolders)
        assertEquals(listOf(Route.Library, Route.Settings, Route.WatchedFolders), stack)
    }

    @Test
    fun theOpenSettingsPageIsLeftAlone() {
        val stack = mutableListOf(Route.Library, Route.Settings, Route.About, Route.Licences)
        stack.openDetail(Route.Licences)
        assertEquals(listOf(Route.Library, Route.Settings, Route.About, Route.Licences), stack)
    }

    @Test
    fun withoutSettingsAPageIsSimplyPushed() {
        val stack = mutableListOf<Route>(Route.Library)
        stack.openDetail(Route.ServerAccount)
        assertEquals(listOf(Route.Library, Route.ServerAccount), stack)
    }

    @Test
    fun closingSettingsClosesThePageBesideIt() {
        val stack = mutableListOf(Route.Library, Route.Settings, Route.About, Route.Licences)
        stack.closeSettings()
        assertEquals(listOf(Route.Library), stack)
        val alone = mutableListOf(Route.Library, Route.Settings)
        alone.closeSettings()
        assertEquals(listOf(Route.Library), alone)
    }

    @Test
    fun aSearchResultOpensItsPageInPlaceOfTheSearch() {
        val stack = mutableListOf(Route.Library, Route.Settings, Route.About, Route.SettingsSearch)
        stack.openSettingsResult(Route.ReadAloud)
        assertEquals(listOf(Route.Library, Route.Settings, Route.ReadAloud), stack)
    }

    @Test
    fun aSearchResultOnANestedPageOpensOverItsParent() {
        val stack = mutableListOf(Route.Library, Route.Settings, Route.SettingsSearch)
        stack.openSettingsResult(Route.PageTaps)
        assertEquals(listOf(Route.Library, Route.Settings, Route.ReadingNavigation, Route.PageTaps), stack)
        stack.openSettingsResult(Route.SelectionToolbar)
        assertEquals(listOf(Route.Library, Route.Settings, Route.ReadingNavigation, Route.SelectionToolbar), stack)
        stack.openSettingsResult(Route.VocabularySettings)
        assertEquals(listOf(Route.Library, Route.Settings, Route.ReadingNavigation, Route.VocabularySettings), stack)
    }

    @Test
    fun vocabularySettingsOpenedFromTheBuilderReturnsToIt() {
        val stack = mutableListOf(Route.Library, Route.Vocabulary)
        stack.push(Route.VocabularySettings)
        assertEquals(stack, decodeRoutes(encodeRoutes(stack)))
        stack.pop()
        assertEquals(listOf(Route.Library, Route.Vocabulary), stack)
    }

    @Test
    fun aSearchResultOnSettingsItselfOnlyClosesTheSearch() {
        val stack = mutableListOf(Route.Library, Route.Settings, Route.About, Route.SettingsSearch)
        stack.openSettingsResult(Route.Settings)
        assertEquals(listOf(Route.Library, Route.Settings, Route.About), stack)
    }

    @Test
    fun aSearchResultFromPagerSettingsClosesSearchBeforeOpeningPage() {
        val stack = mutableListOf(Route.Library, Route.SettingsSearch)
        stack.openSettingsResult(Route.ReadAloud)
        assertEquals(listOf(Route.Library, Route.ReadAloud), stack)

        val nested = mutableListOf(Route.Library, Route.SettingsSearch)
        nested.openSettingsResult(Route.PageTaps)
        assertEquals(listOf(Route.Library, Route.ReadingNavigation, Route.PageTaps), nested)
    }

    @Test
    fun aPagerSettingsPageGetsSettingsBeneathIt() {
        val page = mutableListOf<Route>(Route.Library, Route.ReadingAppearance)
        page.restoreSettingsParent()
        assertEquals(listOf(Route.Library, Route.Settings, Route.ReadingAppearance), page)

        val nested = mutableListOf<Route>(Route.Library, Route.ReadingNavigation, Route.PageTaps)
        nested.restoreSettingsParent()
        assertEquals(listOf(Route.Library, Route.Settings, Route.ReadingNavigation, Route.PageTaps), nested)

        val missing = mutableListOf<Route>(Route.Library, Route.WatchedFolders, Route.MissingBooks)
        missing.restoreSettingsParent()
        assertEquals(listOf(Route.Library, Route.Settings, Route.WatchedFolders, Route.MissingBooks), missing)

        val licences = mutableListOf<Route>(Route.Library, Route.About, Route.Licences)
        licences.restoreSettingsParent()
        assertEquals(listOf(Route.Library, Route.Settings, Route.About, Route.Licences), licences)
    }

    @Test
    fun aPageOpenedOutsideSettingsKeepsItsParent() {
        val vocabulary = mutableListOf<Route>(Route.Library, Route.Vocabulary, Route.VocabularySettings)
        vocabulary.restoreSettingsParent()
        assertEquals(listOf(Route.Library, Route.Vocabulary, Route.VocabularySettings), vocabulary)

        val details = mutableListOf<Route>(Route.Library, Route.BookDetails("content://books/1"))
        details.restoreSettingsParent()
        assertEquals(listOf<Route>(Route.Library, Route.BookDetails("content://books/1")), details)

        val open = mutableListOf<Route>(Route.Library, Route.Settings, Route.About)
        open.restoreSettingsParent()
        assertEquals(listOf(Route.Library, Route.Settings, Route.About), open)
    }
}
