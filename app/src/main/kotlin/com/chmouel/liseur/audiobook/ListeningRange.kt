package com.chmouel.liseur.audiobook

import kotlin.math.ceil
import kotlin.math.roundToLong

/** Absolute audio bounds, held fixed during a drag even if playback moves to another chapter. */
internal data class ListeningRange(val start: Long, val end: Long) {
    fun fraction(time: Long): Float = ((time - start).toFloat() / (end - start)).coerceIn(0f, 1f)

    fun time(fraction: Float): Long = start + ((end - start) * fraction.coerceIn(0f, 1f).toDouble()).roundToLong()

    fun secondsLeft(time: Long, speed: Float): Long =
        ceil((end - time.coerceIn(start, end)) / (1000.0 * speed)).toLong()

    companion object {
        fun chapter(starts: List<Long>, duration: Long, time: Long): ListeningRange {
            val index = starts.binarySearch(time.coerceAtLeast(0)).let { if (it >= 0) it else -it - 2 }
            return ListeningRange(starts[index], starts.getOrNull(index + 1) ?: duration)
        }
    }
}
