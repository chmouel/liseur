package com.chmouel.liseur.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.util.tokenizer.TextTokenizer

@OptIn(ExperimentalReadiumApi::class)
class BoundedSentenceTokenizerTest {

    // Stands in for ICU: a sentence ends after ". ".
    private val sentences = TextTokenizer { data ->
        val ranges = mutableListOf<IntRange>()
        var start = 0
        Regex("""\. """).findAll(data).forEach {
            ranges += start..it.range.first
            start = it.range.last + 1
        }
        if (start < data.length) ranges += start until data.length
        ranges
    }

    private fun tokenize(data: String, min: Int = 40, max: Int = 600, perRequest: Int = 1) =
        BoundedSentenceTokenizer(sentences, min, max, perRequest).tokenize(data).map { data.substring(it) }

    private val four = listOf(
        "The first sentence is long enough to stand alone.",
        "The second sentence is long enough to stand alone.",
        "The third sentence is long enough to stand alone.",
        "The fourth sentence is long enough to stand alone.",
    )

    @Test
    fun oneSentencePerRequestCutsEverySentence() {
        assertEquals(four, tokenize(four.joinToString(" ")))
    }

    @Test
    fun zeroMinLengthKeepsShortSentencesSeparate() {
        assertEquals(
            listOf("Hello.", "How are you.", "I am fine."),
            tokenize("Hello. How are you. I am fine.", min = 0, perRequest = 1),
        )
    }

    @Test(timeout = 2_000)
    fun zeroMinLengthSplitsLongSentenceAfterCommaWithoutLooping() {
        val text = "Hi, " + "x".repeat(650) + "."
        val pieces = tokenize(text, min = 0, perRequest = 1)
        assertTrue(pieces.size >= 2)
        assertEquals("Hi,", pieces.first())
    }

    @Test
    fun groupsSentencesPerRequestWithTheRestLast() {
        val text = four.joinToString(" ")
        assertEquals(
            listOf(four.take(2).joinToString(" "), four.drop(2).joinToString(" ")),
            tokenize(text, perRequest = 2),
        )
        assertEquals(listOf(four.take(3).joinToString(" "), four[3]), tokenize(text, perRequest = 3))
    }

    @Test
    fun aGroupClosesRatherThanOutgrowTheLimit() {
        val text = four.joinToString(" ")
        // Two sentences fit in 110 characters, three do not.
        assertEquals(
            listOf(four.take(2).joinToString(" "), four.drop(2).joinToString(" ")),
            tokenize(text, max = 110, perRequest = 5),
        )
    }

    @Test
    fun shortSentencesMergedTogetherCountAsOne() {
        val text = "No. Yes. " + four.joinToString(" ")
        assertEquals(
            listOf("No. Yes. " + four[0] + " " + four[1], four[2] + " " + four[3]),
            tokenize(text, perRequest = 2),
        )
    }

    @Test
    fun aSentenceTooLongIsStillCutWhenGrouping() {
        val long = "a".repeat(30) + ", " + "b".repeat(30) + "."
        assertEquals(
            listOf("a".repeat(30) + ",", "b".repeat(30) + "."),
            tokenize(long, min = 10, max = 40, perRequest = 3),
        )
    }

    @Test
    fun mergesShortSentencesWithTheNextOne() {
        val text = "No. Yes. This sentence is long enough to stand on its own here. And so is this one, which follows it closely."
        assertEquals(
            listOf(
                "No. Yes. This sentence is long enough to stand on its own here.",
                "And so is this one, which follows it closely.",
            ),
            tokenize(text),
        )
    }

    @Test
    fun aShortTailJoinsTheSentenceBeforeIt() {
        val text = "This sentence is long enough to stand on its own here. The end."
        assertEquals(listOf(text), tokenize(text))
    }

    @Test
    fun aLoneShortTextStaysWhole() {
        assertEquals(listOf("IX."), tokenize("IX."))
    }

    @Test
    fun splitsLongSentencesAtClausesThenSpacesThenAnywhere() {
        val clauses = "a".repeat(30) + ", " + "b".repeat(30) + "; " + "c".repeat(30)
        assertEquals(
            listOf("a".repeat(30) + ",", "b".repeat(30) + ";", "c".repeat(30)),
            tokenize(clauses, min = 10, max = 40),
        )
        val words = List(12) { "word" }.joinToString(" ")
        assertTrue(tokenize(words, min = 5, max = 20).all { it.length <= 20 && !it.startsWith(" ") && !it.endsWith(" ") })
        assertEquals(listOf("x".repeat(20), "x".repeat(20), "x".repeat(5)), tokenize("x".repeat(45), min = 5, max = 20))
    }

    @Test
    fun aCutAnywhereNeverSplitsACharacterInTwo() {
        val emoji = "\uD83D\uDE00"
        assertEquals(listOf("x".repeat(19), emoji + "x".repeat(5)), tokenize("x".repeat(19) + emoji + "x".repeat(5), min = 5, max = 20))
    }

    @Test
    fun keepsEveryLetterInOrder() {
        val text = "Short. " + List(80) { "and the time traveller spoke again, slowly" }.joinToString(" ") + ". Fine. Done."
        val pieces = BoundedSentenceTokenizer(sentences).tokenize(text)
        pieces.zipWithNext().forEach { (a, b) -> assertTrue(a.last < b.first) }
        assertTrue(pieces.all { it.first >= 0 && it.last < text.length && it.count() <= 600 })
        assertEquals(text.filterNot(Char::isWhitespace), pieces.joinToString("") { text.substring(it) }.filterNot(Char::isWhitespace))
    }
}
