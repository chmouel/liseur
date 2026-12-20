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

class ListeningPlayerState(initial: ListeningPresentation = ListeningPresentation()) {
    var presentation by mutableStateOf(initial)

    fun collapse() {
        presentation = presentation.copy(collapsed = true)
    }

    suspend fun expand(listenOnly: Boolean = presentation.listenOnly, settlePlace: suspend () -> Unit) {
        // Entering Listen only disposes the navigator and its pending scroll capture
        if (listenOnly) settlePlace()
        presentation = presentation.copy(listenOnly = listenOnly, collapsed = false)
    }
}
