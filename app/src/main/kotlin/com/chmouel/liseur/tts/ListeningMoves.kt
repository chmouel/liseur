package com.chmouel.liseur.tts

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A single return point per session. A deliberate move while paused overrides automatic rewind. */
internal class ListeningMoves(
    private val scope: CoroutineScope,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    private var pausedAt: Long? = null
    private var expiry: Job? = null
    private var returnTo: (() -> Unit)? = null
    private val available = MutableStateFlow(false)
    val canUndo = available.asStateFlow()

    fun paused() {
        pausedAt = now()
    }

    fun moved() {
        pausedAt = null
    }

    fun shouldRewind(): Boolean {
        val at = pausedAt ?: return false
        pausedAt = null
        return now() - at >= 60_000
    }

    fun offer(action: () -> Unit) {
        expiry?.cancel()
        returnTo = action
        available.value = true
        expiry = scope.launch {
            delay(10_000)
            returnTo = null
            available.value = false
        }
    }

    fun undo() {
        val restore = returnTo ?: return
        clear()
        restore()
    }

    fun clear() {
        moved()
        expiry?.cancel()
        returnTo = null
        available.value = false
    }
}
