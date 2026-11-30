package com.chmouel.liseur.domain

import java.text.Normalizer

/** Greek small letter final sigma, folded onto the ordinary one. */
private const val FINAL_SIGMA = 'ς'
private const val SMALL_SIGMA = 'σ'

/**
 * Reduces text to the form two spellings of the same word agree on.
 *
 * Decomposing first and then dropping combining marks turns é into e, which
 * is what lets an accented title be found, shelved and grouped from the
 * spelling a keyboard produces.
 *
 * Greek's two lower-case sigmas are collapsed onto one. Which of ς or σ a
 * word ends in is decided by the keyboard that typed it, not by the word, and
 * lowercasing is itself context-sensitive (a whole string ends a word in ς, a
 * character at a time never does), so both sides of a comparison come through
 * here before they meet.
 *
 * [latinMarksOnly] decides which marks survive. Shelving keeps a mark sitting
 * on a Cyrillic or Greek letter, because there it is part of the letter and
 * *йогурт* would file under и without it; on a Latin letter the mark only
 * makes the same title harder to find, so it goes. Search and series grouping
 * drop every mark.
 */
private fun String.fold(latinMarksOnly: Boolean): String {
    // Plain ASCII has nothing to decompose and no marks to drop, and that is
    // nearly every title in a library.
    if (all { it.code < 0x80 }) return lowercase()

    val decomposed = Normalizer.normalize(this, Normalizer.Form.NFD)
    val kept = StringBuilder(decomposed.length)
    var base = -1
    var index = 0
    while (index < decomposed.length) {
        val codePoint = decomposed.codePointAt(index)
        val width = Character.charCount(codePoint)
        val mark = Character.getType(codePoint) == Character.NON_SPACING_MARK.toInt()
        val dropped = mark && (!latinMarksOnly || (base >= 0 && isLatin(base)))
        if (!dropped) {
            kept.appendCodePoint(codePoint)
            if (!mark) base = codePoint
        }
        index += width
    }

    val folded =
        if (latinMarksOnly) Normalizer.normalize(kept, Normalizer.Form.NFC) else kept.toString()
    return folded.lowercase().replace(FINAL_SIGMA, SMALL_SIGMA)
}

/** The form a title or an author files under. */
internal fun String.foldForSort(): String = fold(latinMarksOnly = true)

/** The form a search word or a series name is compared in. */
internal fun String.foldForSearch(): String = fold(latinMarksOnly = false)

private fun isLatin(codePoint: Int): Boolean =
    Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.LATIN
