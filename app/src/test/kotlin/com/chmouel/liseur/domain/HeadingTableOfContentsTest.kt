package com.chmouel.liseur.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.util.Url
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class HeadingTableOfContentsTest {
    @Test
    fun `a table naming two of a hundred and fifty chapters is too small`() {
        assertTrue(
            HeadingTableOfContents.isClearlyTooSmall(
                readingOrderHrefs = (1..150).map { "PL$it.xhtml" },
                tocHrefs = listOf("PL2.xhtml", "PL134.xhtml"),
            ),
        )
    }

    @Test
    fun `an empty table of contents is too small`() {
        assertTrue(
            HeadingTableOfContents.isClearlyTooSmall(
                readingOrderHrefs = (1..8).map { "PL$it.xhtml" },
                tocHrefs = emptyList(),
            ),
        )
    }

    @Test
    fun `a table naming a tenth of the chapters is kept`() {
        assertFalse(
            HeadingTableOfContents.isClearlyTooSmall(
                readingOrderHrefs = (1..150).map { "PL$it.xhtml" },
                tocHrefs = (1..15).map { "PL$it.xhtml" },
            ),
        )
    }

    @Test
    fun `a short book keeps a short table of contents`() {
        assertFalse(
            HeadingTableOfContents.isClearlyTooSmall(
                readingOrderHrefs = (1..7).map { "PL$it.xhtml" },
                tocHrefs = emptyList(),
            ),
        )
    }

    @Test
    fun `fragments do not make two chapters of one`() {
        assertFalse(
            HeadingTableOfContents.isClearlyTooSmall(
                readingOrderHrefs = (1..20).map { "PL$it.xhtml" },
                tocHrefs = listOf("PL1.xhtml#a", "PL1.xhtml#b", "PL2.xhtml#c"),
            ),
        )
    }

    @Test
    fun `toc entries outside the reading order cover nothing`() {
        assertTrue(
            HeadingTableOfContents.isClearlyTooSmall(
                readingOrderHrefs = (1..20).map { "PL$it.xhtml" },
                tocHrefs = (1..3).map { "notes/note$it.xhtml" },
            ),
        )
    }

    @Test
    fun `deep headings nest under the shallower one above them`() {
        val headings = HeadingTableOfContents.build(listOf("part.xhtml", "ch1.xhtml", "ch2.xhtml")) { href ->
            when (href) {
                "part.xhtml" -> "<html><body><h1>Première partie</h1></body></html>"
                "ch1.xhtml" -> "<html><body><h2>Chapitre 1</h2><h3>1. Un</h3></body></html>"
                else -> "<html><body><h2>Chapitre 2</h2></body></html>"
            }
        }

        assertEquals(listOf("Première partie"), headings.map { it.title })
        assertEquals(listOf("Chapitre 1", "Chapitre 2"), headings.single().children.map { it.title })
        assertEquals(listOf("1. Un"), headings.single().children.first().children.map { it.title })
    }

    @Test
    fun `a heading targets its own id`() {
        val headings = HeadingTableOfContents.build(listOf("ch1.xhtml")) {
            "<html><body><h2 id=\"chap-1\">Chapitre 1</h2></body></html>"
        }

        assertEquals(listOf("ch1.xhtml#chap-1"), headings.map { it.href })
    }

    @Test
    fun `a heading targets the anchor before it, then the block around it`() {
        val headings = HeadingTableOfContents.build(listOf("ch1.xhtml")) {
            """
            <html><body>
              <a id="before"></a><h2>Chapitre 1</h2>
              <section id="block"><h2>Chapitre 2</h2></section>
              <h2>Chapitre 3</h2>
            </body></html>
            """
        }

        assertEquals(
            listOf("ch1.xhtml#before", "ch1.xhtml#block", "ch1.xhtml"),
            headings.map { it.href },
        )
    }

    @Test
    fun `whitespace-only and deeper headings are dropped`() {
        val headings = HeadingTableOfContents.build(listOf("ch1.xhtml")) {
            """
            <html><body>
              <h1>   </h1><h2>
                Chapitre  1
              </h2><h4>Notes</h4>
            </body></html>
            """
        }

        assertEquals(listOf("Chapitre 1"), headings.map { it.title })
    }

    @Test
    fun `a heading id that spells an escape stays literal`() {
        val headings = HeadingTableOfContents.build(listOf("ch1.xhtml")) {
            "<html><body><h2 id=\"c%20one\">Chapitre 1</h2></body></html>"
        }

        assertEquals(listOf("ch1.xhtml#c%2520one"), headings.map { it.href })
        assertEquals("c%20one", Url(headings.single().href)!!.fragment)
    }

    @Test
    fun `hidden headings are dropped`() {
        val headings = HeadingTableOfContents.build(listOf("ch1.xhtml")) {
            """
            <html><body>
              <h2 hidden>A hidden attribute</h2>
              <h2 class="hidden">Only a class name</h2>
              <h2 style="display: none">A hidden style</h2>
              <h2 style="font-weight: bold;display:none!important">A less tidy hidden style</h2>
              <section style="display:none"><h2>Under a hidden block</h2></section>
              <section hidden><h2>Under a hidden attribute</h2></section>
              <h2 style="display: block">Shown</h2>
            </body></html>
            """
        }

        assertEquals(listOf("Only a class name", "Shown"), headings.map { it.title })
    }

    @Test
    fun `a cancelled scan reads no further chapter`() {
        val read = mutableListOf<String>()
        var cancelled = false

        HeadingTableOfContents.build(
            listOf("a.xhtml", "b.xhtml", "c.xhtml"),
            cancelled = { cancelled },
        ) { href ->
            read += href
            cancelled = true
            "<html><body><h2>Chapitre $href</h2></body></html>"
        }

        assertEquals(listOf("a.xhtml"), read)
    }

    @Test
    fun `a replacement is only taken when it names more entries`() {
        val chapters = (1..100).map { "PL$it.xhtml" }
        val tocHrefs = listOf("PL1.xhtml", "PL2.xhtml")

        assertNull(
            HeadingTableOfContents.replacement(chapters, tocHrefs) { href ->
                if (href == "PL1.xhtml") "<html><body><h1>Prologue</h1></body></html>" else "<html><body></body></html>"
            },
        )
        assertEquals(
            100,
            HeadingTableOfContents.replacement(chapters, tocHrefs) { href ->
                "<html><body><h2>Chapitre of $href</h2></body></html>"
            }?.sumOf { it.flatten().size },
        )
    }

    @Test
    fun `an unreadable chapter is skipped rather than failing the rest`() {
        val headings = HeadingTableOfContents.build(listOf("gone.xhtml", "ch1.xhtml")) { href ->
            if (href == "gone.xhtml") null else "<html><body><h2>Chapitre 1</h2></body></html>"
        }

        assertEquals(listOf("Chapitre 1"), headings.map { it.title })
    }
}
