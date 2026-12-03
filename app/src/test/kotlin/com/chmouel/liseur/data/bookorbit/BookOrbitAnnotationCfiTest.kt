package com.chmouel.liseur.data.bookorbit

import java.io.StringReader
import java.text.Normalizer
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource

/**
 * The fixture is the EPUB uploaded to the test Orbit as book 2272. Its
 * first chapter repeats one sentence, with inline markup in the second
 * copy, which is where a quote search would go wrong.
 */
class BookOrbitAnnotationCfiTest {
    private val publication by lazy {
        BookOrbitEpubPackage.parsePackage("OEBPS/content.opf", resource("content.opf").toByteArray())
    }
    private val chapterOne get() = publication.spine[0].href

    private fun document(name: String = "chapter1.xhtml"): Document =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(InputSource(StringReader(resource(name))))

    private fun paragraph(document: Document, index: Int): Element =
        document.getElementsByTagNameNS("*", "p").item(index) as Element

    private fun text(node: Node, offset: Int) = BookOrbitCfiDom.Position(node, offset, null)

    /** "counted the <em>ships</em> that passed" inside the second copy. */
    private fun secondCopy(document: Document): Pair<BookOrbitCfiDom.Position, BookOrbitCfiDom.Position> {
        val p = paragraph(document, 2)
        return text(p.firstChild, 22) to text(p.lastChild, 12)
    }

    @Test
    fun `selection across inline markup in the repeated sentence captures the second copy`() {
        val document = document()
        val (start, end) = secondCopy(document)

        val cfi = BookOrbitAnnotationCfi.capture(
            publication, chapterOne, document, start, end, "counted the ships that passed",
        )

        // The CFI BookOrbit stored as `exact` for the same passage on book 2272.
        assertEquals("epubcfi(/6/2!/4/8,/1:22,/3:12)", cfi)
    }

    @Test
    fun `the first copy has the same quote but a different CFI`() {
        val document = document()
        val p = paragraph(document, 0)

        val first = BookOrbitAnnotationCfi.capture(
            publication, chapterOne, document, text(p.firstChild, 22), text(p.firstChild, 51),
            "counted the ships that passed",
        )

        assertEquals("epubcfi(/6/2!/4/4,/1:22,/1:51)", first)
        assertNotEquals("epubcfi(/6/2!/4/8,/1:22,/3:12)", first)
    }

    @Test
    fun `an incoming range resolves to the exact boundaries and quote`() {
        val document = document()
        val resolved = requireNotNull(BookOrbitAnnotationCfi.resolve(
            publication, document, "epubcfi(/6/2!/4/8,/1:22,/3:12)", "counted the ships that passed",
        ))
        val (start, end) = secondCopy(document)

        assertEquals(start, resolved.range.start)
        assertEquals(end, resolved.range.end)
        assertEquals("counted the ships that passed", resolved.text)
    }

    @Test
    fun `a range whose words differ from the quote is refused`() {
        val document = document()
        assertNull(BookOrbitAnnotationCfi.resolve(
            publication, document, "epubcfi(/6/2!/4/8,/1:22,/3:12)", "counted the ships that passed before dawn",
        ))
        // The same quote pointed at the first copy's paragraph index: still
        // resolves, but onto different characters, so it is refused.
        assertNull(BookOrbitAnnotationCfi.resolve(
            publication, document, "epubcfi(/6/2!/4/6,/1:22,/1:51)", "counted the ships that passed",
        ))
    }

    @Test
    fun `a point CFI is not an annotation`() {
        assertNull(BookOrbitAnnotationCfi.resolve(
            publication, document(), "epubcfi(/6/2!/4/8/1:22)", "",
        ))
    }

    @Test
    fun `capture refuses a selection whose reported text differs`() {
        val document = document()
        val (start, end) = secondCopy(document)
        assertNull(BookOrbitAnnotationCfi.capture(
            publication, chapterOne, document, start, end, "counted the ships",
        ))
    }

    @Test
    fun `Unicode punctuation and decomposed accents still match`() {
        val document = document()
        val p = paragraph(document, 2)
        val tail = p.lastChild
        val from = tail.nodeValue.indexOf("“")
        val to = tail.nodeValue.indexOf("”") + 1
        val decomposed = Normalizer.normalize("“déjà vu”", Normalizer.Form.NFD)

        val cfi = BookOrbitAnnotationCfi.capture(
            publication, chapterOne, document, text(tail, from), text(tail, to), decomposed,
        )

        assertNotNull(cfi)
        assertEquals(
            "“déjà vu”",
            BookOrbitAnnotationCfi.resolve(publication, document, cfi!!, decomposed)?.text,
        )
    }

    @Test
    fun `whitespace across element boundaries is folded`() {
        assertEquals(true, BookOrbitAnnotationCfi.sameText("ships\n  that\u00a0passed ", "ships that passed"))
        assertEquals(false, BookOrbitAnnotationCfi.sameText("ships that", "ships, that"))
    }

    @Test
    fun `a range spanning paragraphs reads every text node between`() {
        val document = document()
        val first = paragraph(document, 0).firstChild
        val second = paragraph(document, 1).firstChild
        val text = BookOrbitAnnotationCfi.textOf(
            BookOrbitCfiDom.Range(text(first, 52), text(second, 7)),
        )
        assertEquals(true, BookOrbitAnnotationCfi.sameText(text!!, "before dawn. Nothing"))
    }

    @Test
    fun `shared steps move into the parent like the web reader writes them`() {
        assertEquals(
            "epubcfi(/6/2!/4[a^,b^]c]/8,/1:22,/3:12)",
            BookOrbitAnnotationCfi.factorParent("epubcfi(/6/2!,/4[a^,b^]c]/8/1:22,/4[a^,b^]c]/8/3:12)"),
        )
        assertEquals(
            "epubcfi(/6/2!/4,/6/1:0,/8/1:3)",
            BookOrbitAnnotationCfi.factorParent("epubcfi(/6/2!,/4/6/1:0,/4/8/1:3)"),
        )
        assertEquals(
            "epubcfi(/6/2!,/4/1:0,/6/1:3)",
            BookOrbitAnnotationCfi.factorParent("epubcfi(/6/2!,/4/1:0,/6/1:3)"),
        )
    }

    private fun resource(name: String): String =
        requireNotNull(javaClass.getResource("/bookorbit/annotations/$name")).readText()
}
