package com.chmouel.liseur.tts

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class SpokenTextTest {
    private fun at(selector: String, before: String? = null, highlight: String? = null) = Locator(
        href = Url("chapter.xhtml")!!,
        mediaType = MediaType.XHTML,
        locations = Locator.Locations(otherLocations = mapOf("cssSelector" to selector)),
        text = Locator.Text(before = before, highlight = highlight),
    )

    @Test
    fun `removes references ruby and hidden content`() {
        val filter = SpokenText("""<p id="one">A<a epub:type="noteref">1</a><ruby> 字<rt>ji</rt><rp>(</rp><rtc>reading</rtc></ruby><span hidden> secret</span> end.</p>""")
        assertEquals("A 字 end.", filter.resolve("A1 字ji(reading secret end.", at("#one")))
    }

    @Test
    fun `keeps ordinary asides and reads dedicated notes resources`() {
        val chapter = SpokenText("""<body><p id="one">Story.</p><aside id="note" epub:type="footnote">A note.</aside><aside id="plain">Ordinary prose.</aside></body>""")
        assertEquals("", chapter.resolve("A note.", at("#note")))
        assertEquals("Ordinary prose.", chapter.resolve("Ordinary prose.", at("#plain")))
        val notes = SpokenText("""<body><section epub:type="endnotes"><p id="one" epub:type="endnote">A note.</p></section></body>""")
        assertEquals("A note.", notes.resolve("A note.", at("#one")))
    }

    @Test
    fun `ambiguous occurrence stays unchanged`() {
        val filter = SpokenText("""<p id="one">Again. <span hidden>Again.</span></p>""")
        assertEquals("Again.", filter.resolve("Again.", at("#one")))
        assertEquals("", filter.resolve("Again.", at("#one", "Again.")))
    }

    @Test
    fun `aligns across line breaks`() {
        val filter = SpokenText("""<p id="one">First<br>second <span aria-hidden="true">hidden</span> ends.</p>""")
        assertEquals("First second ends.", filter.resolve("First second hidden ends.", at("#one")))
    }

    @Test
    fun `aligns when Readium drops whitespace-only nodes`() {
        val filter = SpokenText("""<p id="one"><span>Some</span><span> </span><span hidden>secret</span><span>thing.</span></p>""")
        assertEquals("Something.", filter.resolve("Somesecretthing.", at("#one")))
    }

    @Test
    fun `aligns when Readium drops invisible characters`() {
        val filter = SpokenText("""<p id="one">A soft&shy;hyphen and a zero&#8203;width space<span hidden> secret</span>.</p>""")
        assertEquals("A softhyphen and a zerowidth space.", filter.resolve("A softhyphen and a zerowidth space secret.", at("#one")))
    }

    @Test
    fun `highlight distinguishes repeated words`() {
        val filter = SpokenText("""<p id="one">Again. <span hidden>Near Again.</span></p>""")
        assertEquals("", filter.resolve("Again.", at("#one", highlight = "Near Again.")))
    }

    @Test
    fun `before places hidden middle occurrence among three identical sentences`() {
        val filter = SpokenText("""<p id="one">Again. <span hidden>Again.</span> Again.</p>""")
        assertEquals("", filter.resolve("Again.", at("#one", before = "Again. ")))
        assertEquals("Again.", filter.resolve("Again.", at("#one", before = "Again. Again. ")))
    }

    @Test
    fun `before matches resource-wide preceding text across blocks`() {
        val filter = SpokenText("""<p>Again.</p><p id="one">Again. <span hidden>Again.</span></p>""")
        assertEquals("Again.", filter.resolve("Again.", at("#one", before = "Again.")))
        assertEquals("", filter.resolve("Again.", at("#one", before = "Again.Again. ")))
    }

    @Test
    fun `preserves visible whitespace when collapsing across excluded and visible text`() {
        val filter = SpokenText("""<p id="one">Some<a epub:type="noteref">1 </a> thing.</p>""")
        assertEquals("Some thing.", filter.resolve("Some1 thing.", at("#one")))
    }

    @Test
    fun `removes bare superscript note links while keeping ordinary superscripts and links`() {
        val bracketed = SpokenText("""<p id="one">text<sup>[<a href="#n3">3</a>]</sup> more</p>""")
        assertEquals("text more", bracketed.resolve("text[3] more", at("#one")))
        val nested = SpokenText("""<p id="one">text<a href="#n4"><sup>*</sup></a> more</p>""")
        assertEquals("text more", nested.resolve("text* more", at("#one")))
        val ordinary = SpokenText("""<p id="one">E = mc<sup>2</sup>, see <a href="#c2">chapter two</a></p>""")
        assertEquals("E = mc2, see chapter two", ordinary.resolve("E = mc2, see chapter two", at("#one")))
    }
}
