package com.chmouel.liseur.tts

import java.text.NumberFormat
import java.util.Locale

/** The speeds reading aloud offers, 1 being as the voice speaks. */
internal object ReadAloudSpeed {
    /**
     * The steps widen above 2, where a quarter is hard to hear and the menu
     * and media button grow long. 3 is the last the voice keeps its shape at;
     * the framework's voice stretcher reaches 6, so this is a taste, not a
     * limit.
     */
    val STEPS = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)

    /** The fastest speed offered, which [AudioTrackPcmOutput] sizes its buffer for. */
    val MAX = STEPS.last()

    /** The offered speed nearest [stored], so a value from an older or edited backup still plays. */
    fun of(stored: Float): Float =
        if (stored.isNaN()) 1f else STEPS.minBy { kotlin.math.abs(it - stored) }

    /** "1", "1.25" or "0,75": the number as [locale] writes it, without trailing zeros. */
    fun number(speed: Float, locale: Locale): String =
        NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }.format(speed)
}
