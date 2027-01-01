package com.chmouel.liseur.ui.navigation

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import com.chmouel.liseur.ui.launch.LaunchTarget

/**
 * The screens of the main activity, as entries on a back stack.
 *
 * The stack itself remembers where Back goes: the server screen returns to
 * the library or to Settings depending on which one put it there, and book
 * statistics carry the book they are about instead of keeping it in a
 * separate piece of state that a restore could lose.
 */
sealed interface Route {
    data object Library : Route
    data object Settings : Route
    data object SettingsSearch : Route
    data object SettingsBackup : Route
    data object ReadingAppearance : Route
    data object SelectionToolbar : Route
    data object ReadingNavigation : Route
    data object PageTaps : Route
    data object ReadAloud : Route
    data object Translation : Route
    data object ReadingCompanion : Route
    data object Services : Route
    data object WatchedFolders : Route
    data object MissingBooks : Route
    data object HiddenBooks : Route
    data object ServerAccount : Route
    data object GoogleDrive : Route
    data object Hardcover : Route
    data object BrowseLibraries : Route
    data object Licences : Route
    data object About : Route
    data object Support : Route
    data object Vocabulary : Route

    /** The Vocabulary Builder opened straight on its review, leaving it when the review closes. */
    data object VocabularyReview : Route
    data object VocabularySettings : Route
    data object Notes : Route
    data object Stats : Route
    data class BookStats(val bookUrl: String, val title: String) : Route
    data class BookDetails(val bookUrl: String) : Route
}

/** The tag a route is saved under; arguments follow it. */
internal val Route.tag: String
    get() = when (this) {
        Route.Library -> "Library"
        Route.Settings -> "Settings"
        Route.SettingsSearch -> "SettingsSearch"
        Route.SettingsBackup -> "SettingsBackup"
        Route.ReadingAppearance -> "ReadingAppearance"
        Route.SelectionToolbar -> "SelectionToolbar"
        Route.ReadingNavigation -> "ReadingNavigation"
        Route.PageTaps -> "PageTaps"
        Route.ReadAloud -> "ReadAloud"
        Route.Translation -> "Translation"
        Route.ReadingCompanion -> "ReadingCompanion"
        Route.Services -> "Services"
        Route.WatchedFolders -> "WatchedFolders"
        Route.MissingBooks -> "MissingBooks"
        Route.HiddenBooks -> "HiddenBooks"
        Route.ServerAccount -> "ServerAccount"
        Route.GoogleDrive -> "GoogleDrive"
        Route.Hardcover -> "Hardcover"
        Route.BrowseLibraries -> "BrowseLibraries"
        Route.Licences -> "Licences"
        Route.About -> "About"
        Route.Support -> "Support"
        Route.Vocabulary -> "Vocabulary"
        Route.VocabularyReview -> "VocabularyReview"
        Route.VocabularySettings -> "VocabularySettings"
        Route.Notes -> "Notes"
        Route.Stats -> "Stats"
        is Route.BookStats -> "BookStats"
        is Route.BookDetails -> "BookDetails"
    }

private val objectRoutes: Map<String, Route> = listOf(
    Route.Library, Route.Settings, Route.SettingsSearch, Route.SettingsBackup, Route.ReadingAppearance, Route.SelectionToolbar,
    Route.ReadingNavigation, Route.PageTaps, Route.ReadAloud, Route.Translation, Route.ReadingCompanion, Route.Services,
    Route.WatchedFolders, Route.MissingBooks, Route.HiddenBooks, Route.ServerAccount, Route.GoogleDrive, Route.Hardcover,
    Route.BrowseLibraries, Route.Licences, Route.About, Route.Support, Route.Notes, Route.Stats, Route.Vocabulary, Route.VocabularyReview, Route.VocabularySettings,
).associateBy { it.tag }

/**
 * A key unique to this route, used to tell entries apart: the tag, plus the
 * book for book statistics and details.
 */
val Route.contentKey: String
    get() = when (this) {
        is Route.BookStats -> "$tag:$bookUrl"
        is Route.BookDetails -> "$tag:$bookUrl"
        else -> tag
    }

/** The stack as a flat list of strings a Bundle can hold. */
fun encodeRoutes(stack: List<Route>): List<String> = stack.flatMap { route ->
    when (route) {
        is Route.BookStats -> listOf(route.tag, route.bookUrl, route.title)
        is Route.BookDetails -> listOf(route.tag, route.bookUrl)
        else -> listOf(route.tag)
    }
}

/**
 * The stack back from [encodeRoutes].
 *
 * Anything it cannot read in full — an unknown tag, book statistics or
 * details cut short, a stack that does not start at the library — restores as the
 * library alone. Arguments are only ever read in the places after their
 * own tag, so a book called "Settings" stays a title.
 */
fun decodeRoutes(saved: List<String>): List<Route> {
    val routes = mutableListOf<Route>()
    var index = 0
    while (index < saved.size) {
        val tag = saved[index++]
        val route = when (tag) {
            "BookStats" -> {
                if (index + 2 > saved.size) return listOf(Route.Library)
                Route.BookStats(bookUrl = saved[index], title = saved[index + 1]).also { index += 2 }
            }
            "BookDetails" -> {
                if (index + 1 > saved.size) return listOf(Route.Library)
                Route.BookDetails(bookUrl = saved[index]).also { index += 1 }
            }
            else -> objectRoutes[tag] ?: return listOf(Route.Library)
        }
        routes += route
    }
    return if (routes.firstOrNull() == Route.Library) routes else listOf(Route.Library)
}

/** Opens [route] on top, unless it is already the screen on top. */
fun MutableList<Route>.push(route: Route) {
    if (lastOrNull() != route) add(route)
}

/** Closes the screen on top. The library at the bottom is never closed. */
fun MutableList<Route>.pop() {
    if (size > 1) removeAt(lastIndex)
}

/** Pages opened from Settings, shown beside it on a wide window. */
val Route.isSettingsPage: Boolean
    get() = when (this) {
        Route.ReadingAppearance, Route.SelectionToolbar, Route.ReadingNavigation, Route.PageTaps, Route.ReadAloud,
        Route.Translation, Route.ReadingCompanion, Route.Services, Route.SettingsBackup,
        Route.WatchedFolders, Route.MissingBooks, Route.HiddenBooks, Route.About, Route.Support,
        Route.ServerAccount, Route.GoogleDrive, Route.Hardcover, Route.VocabularySettings,
        -> true
        else -> false
    }

/**
 * Opens a Settings page in place of whatever page is open beside Settings.
 *
 * Choosing another row on a wide window swaps the page rather than piling
 * it on top of the last one, so Back still returns to Settings in one step.
 * Choosing the row already open does nothing, keeping its place. Without
 * Settings on the stack, it is an ordinary [push].
 */
fun MutableList<Route>.openDetail(route: Route) {
    if (lastOrNull() == route) return
    val settings = lastIndexOf(Route.Settings)
    if (settings >= 0) {
        while (size > settings + 1) removeAt(lastIndex)
    }
    add(route)
}

/** The Settings page a nested page is opened from, so Back walks out through it. */
val Route.settingsParent: Route?
    get() = when (this) {
        Route.PageTaps, Route.SelectionToolbar, Route.VocabularySettings -> Route.ReadingNavigation
        Route.MissingBooks -> Route.WatchedFolders
        else -> null
    }

/**
 * Opens the page a settings search result lives on, closing the search.
 *
 * A row on Settings itself only closes the search, leaving any page open
 * beside it. A nested page opens over its parent, as it would by hand.
 */
fun MutableList<Route>.openSettingsResult(page: Route) {
    while (lastOrNull() == Route.SettingsSearch) removeAt(lastIndex)
    if (page == Route.Settings) return
    val parent = page.settingsParent
    if (parent == null) {
        openDetail(page)
    } else {
        openDetail(parent)
        push(page)
    }
}

/** Pages reachable from Settings: its own pages, a search and the licences behind About. */
val Route.isSettingsTree: Boolean
    get() = isSettingsPage || this == Route.SettingsSearch || this == Route.Licences

/**
 * Puts Settings under a page the swipe pager opened from Settings.
 *
 * The pager shows Settings as one of its pages, so a page opened from it sits
 * straight on the library. Widening the window turns the pager off, and the
 * wide layout needs Settings on the stack to show the list beside the page.
 * Pages opened from elsewhere, like the vocabulary settings from the
 * vocabulary builder, keep the parent they came from.
 */
fun MutableList<Route>.restoreSettingsParent() {
    val top = lastOrNull() ?: return
    if (firstOrNull() != Route.Library || !top.isSettingsTree || Route.Settings in this) return
    if (drop(1).any { !it.isSettingsTree }) return
    add(1, Route.Settings)
}

/** Closes Settings and any page open beside it. */
fun MutableList<Route>.closeSettings() {
    val settings = lastIndexOf(Route.Settings)
    if (settings <= 0) {
        pop()
        return
    }
    while (size > settings) removeAt(lastIndex)
}

/** Shortcuts select a specific tab even when ordinary startup defaults to Home. */
val LaunchTarget.launchTab: MainTab
    get() = if (this == LaunchTarget.STATS) MainTab.STATS else MainTab.LIBRARY

fun launchStack(target: LaunchTarget, pagerActive: Boolean): List<Route> = when {
    target == LaunchTarget.VOCABULARY -> listOf(Route.Library, Route.Vocabulary)
    target == LaunchTarget.STATS && !pagerActive -> listOf(Route.Library, Route.Stats)
    else -> listOf(Route.Library)
}

/** Saves the back stack across recreation and process death. */
val RouteBackStackSaver: Saver<SnapshotStateList<Route>, Any> = listSaver(
    save = { stack -> encodeRoutes(stack) },
    restore = { saved -> decodeRoutes(saved).toMutableStateList() },
)
