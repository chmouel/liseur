package com.chmouel.liseur.translate

import java.text.Normalizer
import java.util.Locale

/** ML Kit has one model per language. Its Chinese model writes Simplified characters. */
internal object MlKitLanguages {
    /** The ML Kit code for [tag], or null when the language or writing system is unsupported. */
    fun code(tag: String, codes: Set<String>): String? {
        val kept = TranslationLanguages.of(tag) ?: return null
        val language = kept.substringBefore('-')
        val script = kept.split('-').getOrNull(1)?.takeIf { it.length == 4 }
        val code = when {
            language == "zh" -> if (kept == "zh-Hans") "zh" else return null
            else -> {
                if (script != null && script != (MODEL_SCRIPTS[language] ?: "Latn")) return null
                ALIASES[language] ?: language
            }
        }
        return code.takeIf { it in codes }
    }

    /** [code] as Liseur and the system tag it, so offered keys match saved targets. */
    fun tag(code: String): String = TranslationLanguages.of(TAGS[code] ?: code) ?: code

    /** The languages a passage can be in. */
    fun sources(codes: Set<String>): Set<String> =
        codes.mapTo(mutableSetOf(), ::tag).apply { if ("pt" in codes) addAll(listOf("pt-BR", "pt-PT")) }

    /**
     * What [source] goes into: ready once both languages are on the phone.
     * Any source, when it is not known, needs only the target's model.
     */
    fun targets(codes: Set<String>, downloaded: Set<String>, source: String?): Map<String, PairState> {
        val from = source?.let { code(it, codes) ?: return emptyMap() }
        return codes.filter { it != from && code(tag(it), codes) == it }.associate { to ->
            val ready = to in downloaded && (from == null || from in downloaded)
            tag(to) to if (ready) PairState.Ready else PairState.NeedsDownload
        }
    }

    /** The two ML Kit codes for [source] into [target]; null when ML Kit has no such pair. */
    fun pair(codes: Set<String>, source: String?, target: String): Pair<String, String>? {
        val from = source?.let { code(it, codes) } ?: return null
        val to = code(target, codes) ?: return null
        return if (from == to) null else from to to
    }

    data class Entry(val code: String, val name: String, val onPhone: Boolean)

    /** Every language ML Kit has, named by [name], those matching [query] only, in [order] of their names. */
    fun entries(codes: Set<String>, downloaded: Set<String>, name: (String) -> String, query: String, order: Comparator<in String>): List<Entry> {
        val wanted = folded(query.trim())
        return codes.map { Entry(it, name(it), it in downloaded) }
            .filter { wanted.isEmpty() || wanted in folded(it.name) || it.code.equals(wanted, ignoreCase = true) }
            .sortedWith(compareBy(order) { it.name })
    }

    // Without case or accents, so "fran" and "espanol" find what they mean.
    private fun folded(text: String) =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase(Locale.ROOT)

    private val MARKS = Regex("\\p{Mn}+")

    // The writing system used by ML Kit's one model for each of these languages.
    private val MODEL_SCRIPTS = mapOf(
        "ar" to "Arab",
        "be" to "Cyrl",
        "bg" to "Cyrl",
        "bn" to "Beng",
        "el" to "Grek",
        "fa" to "Arab",
        "gu" to "Gujr",
        "he" to "Hebr",
        "hi" to "Deva",
        "ja" to "Jpan",
        "ka" to "Geor",
        "kn" to "Knda",
        "ko" to "Kore",
        "mk" to "Cyrl",
        "mr" to "Deva",
        "ru" to "Cyrl",
        "ta" to "Taml",
        "te" to "Telu",
        "th" to "Thai",
        "uk" to "Cyrl",
        "ur" to "Arab",
    )

    // Tags a book or the system may use for a language ML Kit codes another way.
    private val ALIASES = mapOf("nb" to "no", "fil" to "tl", "iw" to "he", "in" to "id")

    // ML Kit codes whose language Android and Liseur's pickers tag another way.
    private val TAGS = mapOf("no" to "nb", "tl" to "fil")
}
