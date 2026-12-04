package com.chmouel.liseur.reader.annotations

import com.chmouel.liseur.data.bookorbit.BookOrbitAnnotationCfi
import com.chmouel.liseur.data.bookorbit.BookOrbitCfi
import com.chmouel.liseur.data.bookorbit.BookOrbitCfiResource
import com.chmouel.liseur.data.bookorbit.BookOrbitEpubPackage
import com.chmouel.liseur.data.bookorbit.BookOrbitRemoteAnnotation
import androidx.compose.ui.graphics.toArgb
import java.util.UUID
import org.w3c.dom.Document

/**
 * Turns a BookOrbit annotation into what Liseur needs to draw it.
 *
 * The range is resolved in the bound EPUB's original resource and must
 * cover the annotation's quote; the result is a text-quote locator whose
 * context comes from that same resource, so Readium places it on the
 * occurrence BookOrbit meant even when the quote is repeated. Anything
 * that does not resolve is skipped and stays remote.
 */
object BookOrbitAnnotationImport {
    data class Placed(
        val href: String,
        val highlight: String,
        val before: String,
        val after: String,
        val progression: Double,
    )

    /** The spine href the CFI names, so the caller can load that resource. */
    fun hrefOf(publication: BookOrbitEpubPackage, cfi: String): String? = try {
        BookOrbitCfiResource.locate(BookOrbitCfi.parse(cfi), publication)?.href
    } catch (_: BookOrbitCfi.ParseException) {
        null
    }

    fun place(
        publication: BookOrbitEpubPackage,
        remote: BookOrbitRemoteAnnotation,
        document: Document,
    ): Placed? {
        val cfi = remote.cfi ?: return null
        val href = hrefOf(publication, cfi) ?: return null
        val resolved = BookOrbitAnnotationCfi.resolve(publication, document, cfi, remote.text) ?: return null
        val around = BookOrbitAnnotationCfi.surroundings(document, resolved.range) ?: return null
        return Placed(href, resolved.text, around.before, around.after, around.progression)
    }

    /**
     * A local ID derived from the remote row, so syncing the same row
     * again finds the same mark instead of adding another.
     */
    fun localId(accountKey: String, remoteId: Long): String =
        UUID.nameUUIDFromBytes("bookorbit:$accountKey:annotation:$remoteId".toByteArray()).toString()

    fun localBookmarkId(accountKey: String, remoteId: Long): String =
        UUID.nameUUIDFromBytes("bookorbit:$accountKey:bookmark:$remoteId".toByteArray()).toString()

    /**
     * The hex colour BookOrbit expects for a freshly made local highlight.
     *
     * `Color.value` packs more than sRGB into its `ULong` (extended colour
     * spaces, alpha), so the channels come from `toArgb()` rather than from
     * the raw bits, which would send every tint as black.
     */
    fun hexFor(tint: HighlightTint): String {
        val argb = tint.color.toArgb()
        return String.format(java.util.Locale.ROOT, "#%06X", argb and 0xFFFFFF)
    }

    /**
     * The nearest Liseur tint for a BookOrbit colour. The remote colour
     * itself is not changed by this; it is only how the mark is drawn here.
     */
    fun tintFor(color: String): HighlightTint {
        val rgb = parseHex(color) ?: return HighlightTint.DEFAULT
        return HighlightTint.entries.minBy { tint ->
            val argb = tint.color.toArgb()
            val dr = ((argb shr 16) and 0xFF) - ((rgb shr 16) and 0xFF)
            val dg = ((argb shr 8) and 0xFF) - ((rgb shr 8) and 0xFF)
            val db = (argb and 0xFF) - (rgb and 0xFF)
            dr * dr + dg * dg + db * db
        }
    }

    private fun parseHex(color: String): Int? {
        val hex = color.trim().removePrefix("#")
        val full = when (hex.length) {
            3 -> hex.map { "$it$it" }.joinToString("")
            6 -> hex
            else -> return null
        }
        return full.toIntOrNull(16)
    }
}
