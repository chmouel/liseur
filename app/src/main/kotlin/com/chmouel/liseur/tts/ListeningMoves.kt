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
    private var undoExpiresAt: Long? = null
    private var returnTo: (() -> Unit)? = null
    private val available = MutableStateFlow(false)
    val canUndo = available.asStateFlow()

    fun paused() {
        if (pausedAt == null) pausedAt = now()
    }

    fun moved() {
        pausedAt = null
    }

    fun shouldRewind(): Boolean = pausedAt?.let { now() - it >= 60_000 } == true

    fun offer(action: () -> Unit) {
        returnTo = action
        undoExpiresAt = now() + UNDO_WINDOW_MS
        available.value = true
        scheduleExpiry()
    }

    fun undo() {
        refresh()
        val restore = returnTo ?: return
        clear()
        restore()
    }

    /** Rechecks the undo deadline when the player returns after device sleep. */
    fun refresh() {
        val deadline = undoExpiresAt ?: return
        if (now() >= deadline) {
            expire()
        } else {
            available.value = returnTo != null
            scheduleExpiry()
        }
    }

    fun clear() {
        moved()
        expiry?.cancel()
        expiry = null
        undoExpiresAt = null
        returnTo = null
        available.value = false
    }

    private fun scheduleExpiry() {
        expiry?.cancel()
        val deadline = undoExpiresAt ?: return
        expiry = scope.launch {
            while (undoExpiresAt == deadline) {
                val remaining = deadline - now()
                if (remaining <= 0) break
                delay(remaining)
            }
            if (undoExpiresAt == deadline && now() >= deadline) expire()
        }
    }

    private fun expire() {
        expiry?.cancel()
        expiry = null
        undoExpiresAt = null
        returnTo = null
        available.value = false
    }

    private companion object {
        const val UNDO_WINDOW_MS = 10_000L
    }
}
