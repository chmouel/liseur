package com.chmouel.liseur.reader.annotations

import com.chmouel.liseur.data.db.AnnotationKind
import com.chmouel.liseur.data.db.BookAnnotation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A standalone book note has no passage, so it must not reach the two
 * surfaces that assume one.
 *
 * Both guards are string comparisons against a kind name, which the
 * compiler cannot check for us: nothing about adding a kind to the enum
 * makes a `!=` fail to build. So they are pinned here instead.
 *
 * Robolectric because reading a locator back goes through `Uri`, which is
 * a stub in android.jar.
 */
@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class AnnotationSurfacesTest {

    @Test
    fun `translated marks round trip and only appear in the matching rendition`() {
        val edition = requireNotNull(highlightTranslation("fr", null))
        val page = requireNotNull(highlightTranslation(null, "fr"))
        val source = highlight()
        val translated = source.locator()!!.inTranslation(edition)
        val marks = listOf(
            source,
            source.copy(id = "edition", locatorJson = translated.toJSON().toString()),
            source.copy(id = "page", locatorJson = translated.inTranslation(page).toJSON().toString()),
        )
        assertEquals(listOf(source.id), marks.toDecorations().map { it.id })
        val saved = marks.toDecorations(edition).single()
        assertEquals("edition", saved.id)
        assertEquals(source.locator(), saved.locator.highlightDestination(edition))
        assertNull(saved.locator.highlightDestination(null).text.highlight)
        assertEquals("page", marks.toDecorations(page).single().id)
        assertEquals(emptyList<String>(), marks.toDecorations(highlightTranslation("de", null)).map { it.id })
        assertEquals(emptyList<String>(), marks.toDecorations(highlightTranslation("en", "fr")).map { it.id })
    }

    @Test
    fun `a mark opened in another rendition keeps only its position`() {
        val edition = requireNotNull(highlightTranslation("fr", null))
        val page = requireNotNull(highlightTranslation(null, "fr"))
        val original = highlight().locator()!!
        val bare = original.copy(text = Locator.Text())

        assertEquals(bare, original.highlightDestination(edition))
        assertEquals(bare, original.highlightDestination(page))
        // The destination chapter may not be swapped yet.
        assertEquals(bare, original.inTranslation(page).highlightDestination(page))
        assertEquals(original, original.inTranslation(edition).highlightDestination(edition))
        assertEquals(original, original.highlightDestination(null))
    }

    @Test
    fun `a book note is never drawn over the page`() {
        val drawn = listOf(highlight(), passageNote(), bookNote(), bookmark()).toDecorations()

        assertEquals(listOf("highlight", "passage-note"), drawn.map { it.id })
    }

    @Test
    fun `a book note has no locator to look a passage up by`() {
        assertNull(bookNote().locator())
        assertNull(bookNote().copy(locatorJson = "not json").locator())
        assertNotNull(highlight().locator())
    }

    @Test
    fun `editing a note keeps the stored passage when the locator lost it`() {
        val bare = highlight().copy(locatorJson = BARE_LOCATOR, text = "kept passage")

        assertEquals("kept passage", bare.noteLocator()?.text?.highlight)
        assertEquals("a passage", highlight().copy(text = "other").noteLocator()?.text?.highlight)
        assertNull(bare.copy(text = " ").noteLocator()?.text?.highlight)
        assertNull(bookNote().noteLocator())
    }

    private fun annotation(
        id: String,
        kind: AnnotationKind,
        locatorJson: String,
        note: String? = null,
    ) = BookAnnotation(
        id = id,
        bookId = BOOK,
        kind = kind.name,
        locatorJson = locatorJson,
        text = "a passage",
        note = note,
        tint = "YELLOW",
        createdAt = 0,
        updatedAt = 0,
    )

    private fun highlight() = annotation("highlight", AnnotationKind.HIGHLIGHT, LOCATOR)

    private fun passageNote() =
        annotation("passage-note", AnnotationKind.NOTE, LOCATOR, note = "in the margin")

    private fun bookmark() = annotation("bookmark", AnnotationKind.BOOKMARK, LOCATOR)

    private fun bookNote() =
        annotation("book-note", AnnotationKind.BOOK_NOTE, "", note = "about the whole book")

    private companion object {
        const val BOOK = "content://sd/a-book.epub"
        const val LOCATOR =
            """{"href":"/ch1.xhtml","type":"application/xhtml+xml",""" +
                """"locations":{"progression":0.25},"text":{"highlight":"a passage"}}"""
        const val BARE_LOCATOR =
            """{"href":"/ch1.xhtml","type":"application/xhtml+xml","locations":{"progression":0.25}}"""
    }
}
