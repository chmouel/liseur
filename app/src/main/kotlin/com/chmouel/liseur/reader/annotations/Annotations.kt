package com.chmouel.liseur.reader.annotations

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.chmouel.liseur.R
import com.chmouel.liseur.data.db.AnnotationKind
import com.chmouel.liseur.data.db.BookAnnotation
import org.json.JSONObject
import org.readium.r2.navigator.Decoration
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator

/**
 * The colours a passage can be marked in.
 *
 * Four of them are what Kindle offers and about the limit of what stays
 * legible over text; they are kept light enough that words read cleanly
 * through them. Purple and orange joined for liseur-sync, whose palette
 * is six: a highlight another device made in a colour this one
 * could not name would otherwise arrive rewritten, and a sync that
 * quietly changes what it carries is worse than one colour too many.
 */
enum class HighlightTint(val color: Color, @param:StringRes val label: Int) {
    YELLOW(Color(0xFFFFD54F), R.string.annotation_tint_yellow),
    GREEN(Color(0xFF9CCC65), R.string.annotation_tint_green),
    BLUE(Color(0xFF64B5F6), R.string.annotation_tint_blue),
    PINK(Color(0xFFF06292), R.string.annotation_tint_pink),
    PURPLE(Color(0xFFB39DDB), R.string.annotation_tint_purple),
    ORANGE(Color(0xFFFFB74D), R.string.annotation_tint_orange),
    ;

    companion object {
        val DEFAULT = YELLOW

        fun fromName(name: String?): HighlightTint =
            entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

// All renditions of a chapter share its href. Keep a translated quote with
// the rendition it came from so Readium never fuzzy-matches it in another.
private const val TRANSLATION = "liseurTranslation"

internal fun highlightTranslation(edition: String?, pageTarget: String?): String? = when {
    pageTarget != null -> "page:${edition.orEmpty()}:$pageTarget"
    edition != null -> "edition:$edition"
    else -> null
}

internal fun Locator.inTranslation(translation: String): Locator = copy(
    locations = locations.copy(otherLocations = locations.otherLocations + (TRANSLATION to translation)),
)

/**
 * Contents can list a mark from another rendition. Only its position carries
 * across. A live page's quote may be in a chapter not swapped yet.
 */
internal fun Locator.highlightDestination(translation: String?): Locator {
    val fields = locations.otherLocations
    val saved = fields[TRANSLATION] as? String
    if (saved == null && translation == null) return this
    val keepsText = saved == translation && translation?.startsWith("page:") == false
    return copy(
        locations = locations.copy(otherLocations = fields - TRANSLATION),
        text = if (keepsText) text else Locator.Text(),
    )
}

/** The group decorations are applied under; annotations own theirs alone. */
const val DECORATION_GROUP = "annotations"

/**
 * Turns stored annotations into what the navigator draws over the page.
 *
 * Bookmarks are deliberately left out: they mark a page, not a passage, and
 * are shown by the corner ribbon instead. Book notes are left out because
 * they deliberately have no passage. A passage note is drawn like a
 * highlight so the words it belongs to stay visible.
 */
@OptIn(ExperimentalReadiumApi::class)
fun List<BookAnnotation>.toDecorations(translation: String? = null): List<Decoration> =
    mapNotNull { annotation ->
        if (annotation.kind == AnnotationKind.BOOKMARK.name ||
            annotation.kind == AnnotationKind.BOOK_NOTE.name
        ) {
            return@mapNotNull null
        }
        val locator = annotation.locator() ?: return@mapNotNull null
        if (locator.locations.otherLocations[TRANSLATION] != translation) return@mapNotNull null
        Decoration(
            id = annotation.id,
            locator = locator,
            style = Decoration.Style.Highlight(
                tint = HighlightTint.fromName(annotation.tint).color.toArgb(),
                isActive = false,
            ),
        )
    }

/** The stored locator, or null when it cannot be read back. */
fun BookAnnotation.locator(): Locator? =
    runCatching { Locator.fromJSON(JSONObject(locatorJson)) }.getOrNull()

/**
 * The stored locator for editing the mark's note. Saving a note rebuilds the
 * passage from the locator, so one stored without its passage text gets it
 * back from [BookAnnotation.text] instead of losing it.
 */
fun BookAnnotation.noteLocator(): Locator? {
    val locator = locator() ?: return null
    val passage = text?.takeIf { it.isNotBlank() } ?: return locator
    if (!locator.text.highlight.isNullOrBlank()) return locator
    return locator.copy(text = locator.text.copy(highlight = passage))
}
