package com.chmouel.liseur.reader

/** Opens Bookmarks only if navigation did not replace the page during capture. */
internal suspend fun openBookmarksAfterCapture(
    stillCurrent: () -> Boolean,
    capture: suspend () -> Unit,
    open: () -> Unit,
) {
    capture()
    if (stillCurrent()) open()
}
