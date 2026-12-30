package com.chmouel.liseur.tts

import kotlinx.coroutines.flow.MutableStateFlow

/** Debug only. Fixed-size counters never retain text, audio or provider details. */
internal class NarrationStats {
    private val values = linkedMapOf<String, Long>()
    val display = MutableStateFlow("")

    @Synchronized
    fun record(label: String, value: Long) {
        if (values.put(label, value) == value) return
        display.value = values.entries.joinToString("\n") { "${it.key}   ${it.value}" }
    }

    @Synchronized
    fun count(label: String) = record(label, (values[label] ?: 0) + 1)

    private val lateGaps = ArrayDeque<Long>()

    @Synchronized
    fun underruns(amount: Int) = record("Underruns", (values["Underruns"] ?: 0) + amount)

    private var lastEnd = 0L
    private var expected = 0L

    @Synchronized
    fun started() {
        val now = System.nanoTime()
        if (lastEnd > 0) {
            val gap = (now - lastEnd) / 1_000_000
            record("Transition (ms)", gap + expected)
            record("Late by (ms)", gap.coerceAtLeast(0))
            if (lateGaps.size == 50) lateGaps.removeFirst()
            lateGaps.addLast(gap.coerceAtLeast(0))
            record("Worst delay in last 50 (ms)", lateGaps.max())
            if (gap > 100) count("Delays over 100 ms")
        }
        lastEnd = 0
    }

    @Synchronized
    fun ending(remainingMs: Long, pauseMs: Long) {
        lastEnd = System.nanoTime() + remainingMs * 1_000_000
        expected = pauseMs
    }

    @Synchronized
    fun interrupted() {
        lastEnd = 0
    }
}
