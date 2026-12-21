package com.chmouel.liseur.data.library

import java.util.Locale
import org.json.JSONArray

internal enum class SampleKind { Ebook, Audiobook }

/**
 * One sample in `assets/samples/catalog.json`. An entry either ships in
 * the APK ([bundledAsset]) or is fetched from [url]; [sha256] is checked
 * when present. [cover] is a thumbnail shipped in the APK, when the book has one.
 */
internal data class SampleEntry(
    val id: String,
    val kind: SampleKind,
    val language: String,
    val title: String,
    val author: String,
    val bytes: Long,
    val licence: String,
    val cover: String?,
    val url: String?,
    val sha256: String?,
    val bundledAsset: String?,
) {
    val bundled: Boolean get() = bundledAsset != null

    val fileName: String get() = "sample-$id.epub"
}

internal object SampleCatalog {
    const val ASSET = "samples/catalog.json"

    fun parse(json: String): List<SampleEntry> {
        val array = JSONArray(json)
        return (0 until array.length()).map { index ->
            val o = array.getJSONObject(index)
            val entry = SampleEntry(
                id = o.getString("id"),
                kind = if (o.getString("kind") == "audiobook") SampleKind.Audiobook else SampleKind.Ebook,
                language = o.getString("language"),
                title = o.getString("title"),
                author = o.getString("author"),
                bytes = o.getLong("bytes"),
                licence = o.getString("licence"),
                cover = o.optString("cover").ifBlank { null },
                url = o.optString("url").ifBlank { null },
                sha256 = o.optString("sha256").ifBlank { null },
                bundledAsset = o.optString("bundledAsset").ifBlank { null },
            )
            require(entry.bundled || entry.url?.startsWith("https://") == true) { "Sample ${entry.id} has no https source" }
            entry
        }
    }

    /**
     * Every language the catalog covers. The reader's own languages come
     * first, in the order they ranked them, then the rest alphabetically
     * by their English name. Nothing is filtered out.
     */
    fun languages(entries: List<SampleEntry>, preferred: List<String>): List<String> {
        val available = entries.map { it.language }.distinct()
        val first = preferred.map { it.lowercase(Locale.ROOT) }.distinct().filter { it in available }
        val rest = (available - first.toSet()).sortedBy { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }
        return first + rest
    }

    fun pick(entries: List<SampleEntry>, language: String, kind: SampleKind): SampleEntry? =
        entries.firstOrNull { it.language == language && it.kind == kind }
}
