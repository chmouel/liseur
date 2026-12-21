package com.chmouel.liseur.readaloud

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class MiniTimeMode {
    RemainingChapter,
    ElapsedChapter,
    RemainingBook,
    ElapsedBook;

    val isBook: Boolean get() = this == RemainingBook || this == ElapsedBook

    fun effective(hasChapters: Boolean): MiniTimeMode = when {
        hasChapters -> this
        this == RemainingBook -> RemainingChapter
        this == ElapsedBook -> ElapsedChapter
        else -> this
    }

    fun next(hasChapters: Boolean): MiniTimeMode = if (hasChapters) {
        entries[(ordinal + 1) % entries.size]
    } else {
        when (effective(false)) {
            RemainingChapter -> ElapsedChapter
            else -> RemainingChapter
        }
    }
}

data class ListeningPresentation(
    val listenOnly: Boolean = false,
    val collapsed: Boolean = false,
    val wholeBook: Boolean = false,
    val miniTimeMode: MiniTimeMode = MiniTimeMode.RemainingChapter,
) {
    val fullScreen: Boolean get() = listenOnly && !collapsed
    val followsText: Boolean get() = !listenOnly
}

/** The player size a listener last chose, which the next session opens in. */
enum class PlayerSize {
    MINI, EXPANDED, FULL;

    companion object {
        val Default = MINI
    }
}

val ListeningPresentation.size: PlayerSize
    get() = when {
        collapsed -> PlayerSize.MINI
        listenOnly -> PlayerSize.FULL
        else -> PlayerSize.EXPANDED
    }

/**
 * How a session opens in this size, playing or paused. [listenOnly] forces
 * listen only, as a recording without a transcript does.
 */
fun PlayerSize.opening(listenOnly: Boolean = false): ListeningPresentation =
    ListeningPresentation(listenOnly = listenOnly || this == PlayerSize.FULL, collapsed = this == PlayerSize.MINI)

/** [onResized] hears the listener's own collapse and expand, never a size set by code. */
class ListeningPlayerState(
    initial: ListeningPresentation = ListeningPresentation(),
    private val forceListenOnly: () -> Boolean = { false },
    private val onResized: (PlayerSize) -> Unit = {},
) {
    var presentation by mutableStateOf(initial)

    fun collapse() {
        presentation = presentation.copy(collapsed = true, listenOnly = forceListenOnly())
        onResized(PlayerSize.MINI)
    }

    suspend fun expand(listenOnly: Boolean = forceListenOnly(), settlePlace: suspend () -> Unit) {
        // Entering Listen only disposes the navigator and its pending scroll capture
        if (listenOnly) settlePlace()
        presentation = presentation.copy(listenOnly = listenOnly, collapsed = false)
        onResized(presentation.size)
    }
}
