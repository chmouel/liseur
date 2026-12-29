package com.chmouel.liseur.reader

import com.chmouel.liseur.data.db.AnnotationKind
import com.chmouel.liseur.data.db.BookAnnotation
import com.chmouel.liseur.readaloud.withoutListeningMetadata
import com.chmouel.liseur.reader.annotations.locator
import com.chmouel.liseur.reader.progress.ResourceAnchor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.publication.Locator

internal fun pinnedTarget(
    bookmark: BookAnnotation?,
    bookId: String,
    paths: List<String>,
    byProgression: (Double) -> Locator?,
): Locator? {
    if (bookmark == null || bookmark.bookId != bookId || bookmark.kind != AnnotationKind.BOOKMARK.name) return null
    val place = bookmark.locator()
    val target = ResourceAnchor.passageIn(place, paths)
        ?: ResourceAnchor.approximateTarget(place, bookmark.totalProgression, paths, byProgression)
    return target?.withoutListeningMetadata()
}

internal fun pinnedBookmarkTap(
    scope: CoroutineScope,
    opening: Mutex,
    navigator: () -> EpubNavigatorFragment?,
    page: () -> Int?,
    companion: ReaderCompanion?,
    annotations: ReaderAnnotationActions,
    progress: ReaderProgressActions,
    go: ReaderGo,
    openBookmarks: () -> Unit,
    onReturn: () -> Unit,
): () -> Unit = {
    if (navigator() == null || companion == null) {
        openBookmarks()
    } else if (companion.peek.value != null) {
        onReturn()
    } else if (opening.tryLock()) {
        scope.launch {
            try {
                val visit = SourcePeek.BookmarkVisit(page())
                val opened = visitPinnedBookmark(
                    target = annotations.pinnedTarget(),
                    capture = progress.prepareCatchUp,
                    start = { companion.peek.value == null && companion.startPeek(visit) != null },
                    navigate = { target -> navigator()?.let { go(it, target, NavigatorPositionEvent.LOCAL_JUMP) } == true },
                    end = { if (companion.peek.value?.bookmark === visit) companion.endPeek() },
                )
                if (!opened && companion.peek.value == null) openBookmarks()
            } finally {
                opening.unlock()
            }
        }
    }
}

/** Capture the scrolled origin before suspending saves, and resume them if the jump fails. */
internal suspend fun visitPinnedBookmark(
    target: Locator?,
    capture: suspend () -> Boolean,
    start: () -> Boolean,
    navigate: suspend (Locator) -> Boolean,
    end: () -> Unit,
): Boolean {
    if (target == null || !capture() || !start()) return false
    var opened = false
    try {
        opened = navigate(target)
        return opened
    } finally {
        if (!opened) end()
    }
}
