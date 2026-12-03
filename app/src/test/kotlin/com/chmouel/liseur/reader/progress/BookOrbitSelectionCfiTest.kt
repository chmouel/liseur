package com.chmouel.liseur.reader.progress

import com.chmouel.liseur.data.bookorbit.BookOrbitEpubPackage
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xml.sax.InputSource

class BookOrbitSelectionCfiTest {
    private val publication by lazy {
        BookOrbitEpubPackage.parsePackage("OEBPS/content.opf", resource("content.opf").toByteArray())
    }
    private val entry get() = publication.spine[0].href
    private val document by lazy {
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(InputSource(StringReader(resource("chapter1.xhtml"))))
    }

    @Test
    fun `live endpoints across inline markup become the web reader's range CFI`() {
        assertEquals(
            "epubcfi(/6/2!/4/8,/1:22,/3:12)",
            BookOrbitSelectionCfi.verify(
                publication, entry, entry, "/4/8/1:22", "/4/8/3:12", "counted the ships that passed", document,
            ),
        )
    }

    @Test
    fun `endpoints from the other copy of the sentence do not match a different quote`() {
        assertNull(
            BookOrbitSelectionCfi.verify(
                publication, entry, entry, "/4/4/1:22", "/4/4/1:51", "counted the ships that passed before", document,
            ),
        )
    }

    @Test
    fun `the script reads the selection without changing it`() {
        val script = BookOrbitSelectionCfi.SELECTION_SCRIPT
        assertTrue("const cfiPath" in script)
        assertTrue("removeAllRanges" !in script && "addRange" !in script)
    }

    private fun resource(name: String): String =
        requireNotNull(javaClass.getResource("/bookorbit/annotations/$name")).readText()
}
