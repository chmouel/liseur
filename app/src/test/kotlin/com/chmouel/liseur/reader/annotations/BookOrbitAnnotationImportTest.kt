package com.chmouel.liseur.reader.annotations

import com.chmouel.liseur.data.bookorbit.BookOrbitEpubPackage
import com.chmouel.liseur.data.bookorbit.BookOrbitRemoteAnnotation
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.xml.sax.InputSource

/** Uses the rows BookOrbit returned for book 2272: one made by Liseur, one in the web reader. */
class BookOrbitAnnotationImportTest {
    private val publication by lazy {
        BookOrbitEpubPackage.parsePackage("OEBPS/content.opf", resource("content.opf").toByteArray())
    }
    private val live by lazy {
        val rows = JSONArray(resource("annotations-live.json"))
        (0 until rows.length()).map { BookOrbitRemoteAnnotation.parse(rows.getJSONObject(it)) }
    }

    private fun document(name: String): Document =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(InputSource(StringReader(resource(name))))

    @Test
    fun `a web reader highlight is placed with context from the original resource`() {
        val web = live.single { it.text == "carrying driftwood and old rope" }
        assertEquals("epubcfi(/6/4!/4/6,/1:25,/1:56)", web.cfi)
        val href = BookOrbitAnnotationImport.hrefOf(publication, web.cfi!!)
        assertEquals(publication.spine[1].href, href)

        val placed = BookOrbitAnnotationImport.place(publication, web, document("chapter2.xhtml"))!!

        assertEquals("carrying driftwood and old rope", placed.highlight)
        assertTrue(placed.before.endsWith("The tide came in slowly, "))
        assertTrue(placed.after.startsWith(" toward the rocks."))
    }

    @Test
    fun `the repeated sentence keeps context only the second copy has`() {
        val second = live.single { it.text == "counted the ships that passed" }
        val placed = BookOrbitAnnotationImport.place(publication, second, document("chapter1.xhtml"))!!

        assertTrue(placed.before.contains("the gulls were quiet."))
        assertTrue(placed.after.startsWith(" before dawn, and wrote"))
    }

    @Test
    fun `a row whose range does not cover its quote is not placed`() {
        val shifted = live.single { it.text == "counted the ships that passed" }.copy(text = "counted the ships")
        assertNull(BookOrbitAnnotationImport.place(publication, shifted, document("chapter1.xhtml")))
    }

    @Test
    fun `local IDs are stable per account and remote row`() {
        assertEquals(
            BookOrbitAnnotationImport.localId("orbit:a", 4),
            BookOrbitAnnotationImport.localId("orbit:a", 4),
        )
        assertNotEquals(
            BookOrbitAnnotationImport.localId("orbit:a", 4),
            BookOrbitAnnotationImport.localId("orbit:b", 4),
        )
    }

    @Test
    fun `remote colours map to the nearest tint whatever their case`() {
        assertEquals(HighlightTint.BLUE, BookOrbitAnnotationImport.tintFor("#38BDF8"))
        assertEquals(HighlightTint.GREEN, BookOrbitAnnotationImport.tintFor("#4ade80"))
        assertEquals(HighlightTint.YELLOW, BookOrbitAnnotationImport.tintFor("#facc15"))
        assertEquals(HighlightTint.DEFAULT, BookOrbitAnnotationImport.tintFor("not a colour"))
    }

    @Test
    fun `every tint encodes to a non-black hex that tintFor maps back`() {
        for (tint in HighlightTint.entries) {
            val hex = BookOrbitAnnotationImport.hexFor(tint)
            assertEquals(7, hex.length)
            assertNotEquals("#000000", hex)
            assertEquals(tint, BookOrbitAnnotationImport.tintFor(hex))
        }
    }

    private fun resource(name: String): String =
        requireNotNull(javaClass.getResource("/bookorbit/annotations/$name")).readText()
}
