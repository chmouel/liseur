package com.chmouel.liseur.reader.focus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusReadingSpeedTest {

    @Test
    fun `of snaps to nearest step and falls back to default for non-positive values`() {
        assertEquals(FocusReadingSpeed.DEFAULT_WPM, FocusReadingSpeed.of(0))
        assertEquals(FocusReadingSpeed.DEFAULT_WPM, FocusReadingSpeed.of(-100))
        assertEquals(150, FocusReadingSpeed.of(100))
        assertEquals(300, FocusReadingSpeed.of(310))
        assertEquals(350, FocusReadingSpeed.of(340))
        assertEquals(800, FocusReadingSpeed.of(1200))
    }

    @Test
    fun `step moves through offered WPM steps and clamps at bounds`() {
        assertEquals(250, FocusReadingSpeed.step(300, -1))
        assertEquals(350, FocusReadingSpeed.step(300, 1))
        assertEquals(FocusReadingSpeed.MIN_WPM, FocusReadingSpeed.step(FocusReadingSpeed.MIN_WPM, -1))
        assertEquals(FocusReadingSpeed.MAX_WPM, FocusReadingSpeed.step(FocusReadingSpeed.MAX_WPM, 1))
    }

    @Test
    fun `effectiveWordCount handles Latin, contractions, RTL, CJK, and empty strings`() {
        assertEquals(1.0, FocusReadingSpeed.effectiveWordCount(""), 0.001)
        assertEquals(1.0, FocusReadingSpeed.effectiveWordCount("..."), 0.001)
        assertEquals(4.0, FocusReadingSpeed.effectiveWordCount("Don't stop-now, please read."), 0.001)
        // Arabic RTL sentence (4 words)
        assertEquals(4.0, FocusReadingSpeed.effectiveWordCount("هذا كتاب جميل جداً."), 0.001)
        // Japanese CJK without spaces (10 CJK chars -> 5.0 word equivalents)
        assertEquals(5.0, FocusReadingSpeed.effectiveWordCount("これは日本語のテスト"), 0.001)
    }

    @Test
    fun `effectiveWordCount treats Unicode combining marks as word continuations`() {
        // Vocalized vs unvocalized Arabic
        assertEquals(
            FocusReadingSpeed.effectiveWordCount("هذا"),
            FocusReadingSpeed.effectiveWordCount("هَذَا"),
            0.001,
        )
        assertEquals(1.0, FocusReadingSpeed.effectiveWordCount("هَذَا"), 0.001)
        assertEquals(1.0, FocusReadingSpeed.effectiveWordCount("ك\u0650تاب"), 0.001)
        assertEquals(
            FocusReadingSpeed.effectiveWordCount("هذا كتاب جميل جداً."),
            FocusReadingSpeed.effectiveWordCount("هَذَا ك\u0650تابٌ جَمِيلٌ جِدّاً."),
            0.001,
        )
        // Decomposed Latin combining acute accent
        assertEquals(1.0, FocusReadingSpeed.effectiveWordCount("e\u0301lan"), 0.001)
        assertEquals(2.0, FocusReadingSpeed.effectiveWordCount("e\u0301lan re\u0301sume\u0301"), 0.001)
    }

    @Test
    fun `durationMs scales inversely with WPM and respects minimum floor`() {
        val sentence = "The quick brown fox jumps over the lazy dog again."
        val slow = FocusReadingSpeed.durationMs(sentence, 150)
        val medium = FocusReadingSpeed.durationMs(sentence, 300)
        val fast = FocusReadingSpeed.durationMs(sentence, 600)
        assertTrue("Expected slow ($slow) > medium ($medium) > fast ($fast)", slow > medium && medium > fast)

        val tiny = FocusReadingSpeed.durationMs("No.", 800)
        assertEquals(FocusReadingSpeed.MIN_SENTENCE_MS, tiny)
    }

    @Test
    fun `durationMs adds natural pauses for clause and terminal punctuation`() {
        val plain = FocusReadingSpeed.durationMs("one two three four five six", 300)
        val withEnd = FocusReadingSpeed.durationMs("one two three four five six.", 300)
        val withComma = FocusReadingSpeed.durationMs("one two, three four, five six.", 300)
        assertTrue(withEnd > plain)
        assertTrue(withComma > withEnd)
    }
}
