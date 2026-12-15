package com.chmouel.liseur.reader.focus

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Focus Reading pace in words per minute, with duration calculation
 * that handles space-delimited scripts, RTL scripts, and CJK text.
 */
object FocusReadingSpeed {
    const val DEFAULT_WPM = 300
    const val MIN_WPM = 150
    const val MAX_WPM = 800
    const val MIN_SENTENCE_MS = 450L

    val STEPS = listOf(150, 200, 250, 300, 350, 400, 450, 500, 600, 700, 800)

    /** The offered WPM nearest [stored], so edited or legacy values still work. */
    fun of(stored: Int): Int =
        if (stored <= 0) DEFAULT_WPM else STEPS.minBy { abs(it - stored) }

    /** Steps one notch slower or faster in [STEPS] from [current]. */
    fun step(current: Int, delta: Int): Int {
        val snapped = of(current)
        val index = STEPS.indexOf(snapped).coerceAtLeast(0)
        val target = (index + delta).coerceIn(0, STEPS.lastIndex)
        return STEPS[target]
    }

    /**
     * Effective word count of [text]: space-delimited words count as 1 each,
     * while CJK characters (ideographs, kana, hangul) count as 0.5 word
     * equivalents each. Always at least 1.0.
     */
    fun effectiveWordCount(text: String): Double {
        var words = 0
        var cjkChars = 0
        var inWord = false
        for (ch in text) {
            when {
                isCjkChar(ch) -> {
                    if (inWord) {
                        words++
                        inWord = false
                    }
                    cjkChars++
                }
                ch.isLetterOrDigit() -> {
                    inWord = true
                }
                isCombiningMark(ch) || ch == '\'' || ch == '\u2019' || ch == '-' -> {
                    // Keep combining marks, contractions, and hyphenated words together when already inside a word.
                }
                else -> {
                    if (inWord) {
                        words++
                        inWord = false
                    }
                }
            }
        }
        if (inWord) words++
        return (words + cjkChars * 0.5).coerceAtLeast(1.0)
    }

    /** How long [text] stays on screen at [wpm] before advancing to the next sentence. */
    fun durationMs(text: String, wpm: Int): Long {
        val safeWpm = wpm.coerceIn(MIN_WPM, MAX_WPM)
        val baseMs = (effectiveWordCount(text) / safeWpm) * 60_000.0
        val trimmed = text.trim()
        val clausePauses = trimmed.count { it in CLAUSE_PUNCTUATION }.coerceAtMost(MAX_CLAUSE_PAUSES)
        val terminalPause = if (trimmed.lastOrNull() in TERMINAL_PUNCTUATION) TERMINAL_PAUSE_MS else 0L
        val total = baseMs.roundToLong() + clausePauses * CLAUSE_PAUSE_MS + terminalPause
        return total.coerceAtLeast(MIN_SENTENCE_MS)
    }

    private fun isCombiningMark(ch: Char): Boolean = when (Character.getType(ch).toByte()) {
        Character.NON_SPACING_MARK,
        Character.COMBINING_SPACING_MARK,
        Character.ENCLOSING_MARK -> true
        else -> false
    }

    private fun isCjkChar(ch: Char): Boolean {
        val code = ch.code
        return code in 0x3040..0x30FF || // Hiragana & Katakana
            code in 0x3400..0x4DBF || // CJK Unified Ideographs Extension A
            code in 0x4E00..0x9FFF || // CJK Unified Ideographs
            code in 0xAC00..0xD7AF || // Hangul Syllables
            code in 0xF900..0xFAFF // CJK Compatibility Ideographs
    }

    private val CLAUSE_PUNCTUATION = setOf(',', ';', ':', '\u2014', '\u2013', '\u060C', '\u061B', '\u3001', '\uFF0C', '\uFF1B')
    private val TERMINAL_PUNCTUATION = setOf('.', '!', '?', '\u2026', '\u3002', '\uFF01', '\uFF1F', '\u061F')
    private const val CLAUSE_PAUSE_MS = 60L
    private const val MAX_CLAUSE_PAUSES = 5
    private const val TERMINAL_PAUSE_MS = 120L
}
