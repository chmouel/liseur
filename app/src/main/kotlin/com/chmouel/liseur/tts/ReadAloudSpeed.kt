package com.chmouel.liseur.tts

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

internal object ReadAloudSpeed {
    private const val UNITS = 20
    private const val MIN_UNITS = 15
    private const val MAX_UNITS = 60
    val MIN = MIN_UNITS / UNITS.toFloat()
    val MAX = MAX_UNITS / UNITS.toFloat()
    const val SLIDER_STEPS = MAX_UNITS - MIN_UNITS - 1

    val PRESETS = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)
    val AUDIOBOOK_PRESETS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

    /** Round once to integer twentieths so repeated adjustments never drift. */
    fun of(stored: Float): Float = adjust(stored, 0)

    fun adjust(speed: Float, steps: Int): Float {
        val units = if (speed.isFinite()) (speed.coerceIn(MIN, MAX) * UNITS).roundToInt() else UNITS
        return (units + steps).coerceIn(MIN_UNITS, MAX_UNITS) / UNITS.toFloat()
    }

    fun number(speed: Float, locale: Locale, preset: Boolean = false): String =
        NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = if (preset) 1 else 0
            maximumFractionDigits = 2
        }.format(speed)
}
