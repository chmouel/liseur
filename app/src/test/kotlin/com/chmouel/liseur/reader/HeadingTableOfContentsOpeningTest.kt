package com.chmouel.liseur.reader

import com.chmouel.liseur.domain.HeadingTableOfContents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.util.Url
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class HeadingTableOfContentsOpeningTest {
    @Test
    fun `a chapter named with and without escapes is one chapter`() {
        assertEquals(chapterKey("Text/ch%201.xhtml"), chapterKey("Text/ch 1.xhtml"))
        assertEquals("Text/ch%201.xhtml", chapterKey("Text/ch 1.xhtml"))
    }

    @Test
    fun `a toc spelled differently from the reading order still covers it`() {
        val readingOrder = (1..20).map { "Text/ch $it.xhtml" }
        val toc = (1..20).map { "Text/ch%20$it.xhtml" }

        assertTrue(HeadingTableOfContents.isClearlyTooSmall(readingOrder, toc))
        assertFalse(
            HeadingTableOfContents.isClearlyTooSmall(
                readingOrder.map(::chapterKey),
                toc.map(::chapterKey),
            ),
        )
    }

    @Test
    fun `a heading target names the chapter key it was built from`() {
        val key = chapterKey("Text/ch 1.xhtml")
        val target = HeadingTableOfContents.build(listOf(key)) {
            "<html><body><h2 id=\"c%20one\">Un</h2></body></html>"
        }.single().href

        assertEquals(key, target.substringBefore('#'))
        assertEquals("c%20one", Url(target)!!.fragment)
    }
}
