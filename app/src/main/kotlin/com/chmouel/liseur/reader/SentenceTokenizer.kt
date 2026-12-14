package com.chmouel.liseur.reader

import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.util.Language
import org.readium.r2.shared.util.tokenizer.DefaultTextContentTokenizer
import org.readium.r2.shared.util.tokenizer.TextTokenizer
import org.readium.r2.shared.util.tokenizer.TextUnit

@OptIn(ExperimentalReadiumApi::class)
internal class SentenceTokenizer(language: Language?) : TextTokenizer {
    private val sentences = DefaultTextContentTokenizer(TextUnit.Sentence, language)
    private val filterEnglishAbbreviations = language?.locale?.language.orEmpty().let { it.isEmpty() || it == "en" }

    override fun tokenize(data: String): List<IntRange> {
        val ranges = sentences.tokenize(data)
        if (!filterEnglishAbbreviations || ranges.size < 2) return ranges

        val abbreviationEnds = ENGLISH_ABBREVIATION.findAll(data).map { it.range.last }.toSet()
        if (abbreviationEnds.isEmpty()) return ranges

        return buildList {
            var start = ranges.first().first
            for (index in 0 until ranges.lastIndex) {
                val end = ranges[index].last
                if (end in abbreviationEnds) continue
                add(start..end)
                start = ranges[index + 1].first
            }
            add(start..ranges.last().last)
        }
    }

    private companion object {
        val ENGLISH_ABBREVIATION = Regex(
            """(?<![\p{L}\p{N}.])(?:Mr|Mrs|Ms|Dr|e\.g|i\.e)\.(?=(?:\h+|\h*(?:\r\n?|\n)\h*)[\p{L}\p{N}"'“‘«(])""",
            RegexOption.IGNORE_CASE,
        )
    }
}
