package com.chmouel.liseur.tts

/** Removes configured whole words and phrases from speech text only. */
internal class SpeechExclusions(entries: Iterable<String>) {
    private val patterns = entries.map(String::trim).filter(String::isNotEmpty)
        .distinct().sortedByDescending(String::length)
        .map { entry ->
            val phrase = entry.split(Regex("\\s+")).joinToString("\\s+", transform = Regex::escape)
            Regex("(?<![\\p{L}\\p{N}_])$phrase(?![\\p{L}\\p{N}_])", RegexOption.IGNORE_CASE)
        }

    fun apply(text: String): String {
        var result = text
        var changed = false
        patterns.forEach { pattern ->
            if (pattern.containsMatchIn(result)) {
                result = pattern.replace(result, "")
                changed = true
            }
        }
        if (!changed) return text
        return result.replace(Regex("\\s+([,.;:!?])"), "$1")
            .replace(Regex("([.!?])(?:\\s*\\1)+"), "$1")
            .replace(Regex("\\s+"), " ").trim()
    }
}
