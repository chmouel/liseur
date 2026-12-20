package com.chmouel.liseur.audiobook

import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Absolute audio bounds, held fixed during a drag even if playback moves to another chapter. */
internal data class ListeningRange(val start: Long, val end: Long) {
    fun fraction(time: Long): Float = ((time - start).toFloat() / (end - start)).coerceIn(0f, 1f)

    fun time(fraction: Float): Long = start + ((end - start) * fraction.coerceIn(0f, 1f).toDouble()).roundToLong()

    fun elapsedSeconds(time: Long): Long = (time.coerceIn(start, end) - start) / 1000

    fun secondsLeft(time: Long, speed: Float): Long {
        // A 1.3x second is exactly 1300 ms. Float error before ceil would add a second.
        val mediaMsPerSecond = (1000 * speed).roundToInt()
        return ceil((end - time.coerceIn(start, end)).toDouble() / mediaMsPerSecond).toLong()
    }

    companion object {
        fun chapter(starts: List<Long>, duration: Long, time: Long): ListeningRange {
            val index = starts.binarySearch(time.coerceAtLeast(0)).let { if (it >= 0) it else -it - 2 }
            return ListeningRange(starts[index], starts.getOrNull(index + 1) ?: duration)
        }
    }
}
