package com.chmouel.liseur.reader

import com.chmouel.liseur.data.settings.ReaderAction

internal fun footerReturnsToReading(action: ReaderAction, peek: SourcePeek?): Boolean = when (action) {
    ReaderAction.PINNED_BOOKMARK -> peek != null
    ReaderAction.BOOKMARKS -> peek?.bookmark != null
    else -> false
}

/** Runs a position-dependent shortcut only if navigation did not replace the page during capture. */
internal suspend fun runShortcutAfterCapture(
    stillCurrent: () -> Boolean,
    capture: suspend () -> Unit,
    open: () -> Unit,
) {
    capture()
    if (stillCurrent()) open()
}
