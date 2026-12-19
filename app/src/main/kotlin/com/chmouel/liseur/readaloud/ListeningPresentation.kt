package com.chmouel.liseur.readaloud

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class ListeningPresentation(
    val listenOnly: Boolean = false,
    val collapsed: Boolean = false,
    val wholeBook: Boolean = false,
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
