package com.chmouel.liseur.tts

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class ReadAloudSpeedTest {
    @Test
    fun `all 46 speeds survive storage and repeated adjustments in both directions`() {
        val speeds = (75..300 step 5).map { it / 100f }
        assertEquals(44, ReadAloudSpeed.SLIDER_STEPS)
        assertEquals(speeds, speeds.map(ReadAloudSpeed::of))
        var speed = ReadAloudSpeed.MIN
        for (expected in speeds) {
            assertEquals(expected, speed)
            speed = ReadAloudSpeed.adjust(speed, 1)
        }
        for (expected in speeds.asReversed()) {
            assertEquals(expected, speed)
            speed = ReadAloudSpeed.adjust(speed, -1)
        }
        assertEquals(0.75f, speed)
    }

    @Test
    fun `edited speeds round to the nearest twentieth and invalid speeds reset`() {
        assertEquals(1.3f, ReadAloudSpeed.of(1.31f))
        assertEquals(2.4f, ReadAloudSpeed.of(2.38f))
        assertEquals(3f, ReadAloudSpeed.of(Float.MAX_VALUE))
        assertEquals(0.75f, ReadAloudSpeed.of(0f))
        assertEquals(1f, ReadAloudSpeed.of(Float.NaN))
        assertEquals(1f, ReadAloudSpeed.of(Float.POSITIVE_INFINITY))
        assertEquals(1f, ReadAloudSpeed.of(Float.NEGATIVE_INFINITY))
    }

    @Test
    fun `a speed is written as the reader's language writes numbers`() {
        assertEquals("1", ReadAloudSpeed.number(1f, Locale.US))
        assertEquals("1.25", ReadAloudSpeed.number(1.25f, Locale.US))
        assertEquals("1,3", ReadAloudSpeed.number(1.3f, Locale.FRANCE))
        assertEquals("1.0", ReadAloudSpeed.number(1f, Locale.US, preset = true))
        assertEquals("2,0", ReadAloudSpeed.number(2f, Locale.FRANCE, preset = true))
        assertEquals("0,75", ReadAloudSpeed.number(0.75f, Locale.FRANCE, preset = true))
    }
}
