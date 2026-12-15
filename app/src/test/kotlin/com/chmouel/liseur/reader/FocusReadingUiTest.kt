package com.chmouel.liseur.reader

import com.chmouel.liseur.data.settings.TapLayout
import com.chmouel.liseur.reader.chrome.ReaderTapZones
import com.chmouel.liseur.reader.chrome.focusSentenceFontSizeSp
import com.chmouel.liseur.reader.focus.formatFocusReadingHeader
import com.chmouel.liseur.reader.progress.ExactLocatorAnchor
import com.chmouel.liseur.reader.progress.ViewportTextAnchor
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.ReadingProgression as PublicationReadingProgression
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class FocusReadingUiTest {

    @Test
    fun `FocusPageBlur enables blur on LCD and skips blur on e-ink`() {
        assertTrue(FocusPageBlur.shouldBlur(active = true, eInk = false))
        assertFalse(FocusPageBlur.shouldBlur(active = true, eInk = true))
        assertFalse(FocusPageBlur.shouldBlur(active = false, eInk = false))
        assertFalse(FocusPageBlur.shouldBlur(active = false, eInk = true))
    }

    @Test
    fun `FocusPageBlur script injects and removes blur style`() {
        val apply = FocusPageBlur.scriptFor(blur = true)
        assertTrue(apply.contains(FocusPageBlur.STYLE_ATTR))
        assertTrue(apply.contains("filter: blur("))

        val remove = FocusPageBlur.scriptFor(blur = false)
        assertTrue(remove.contains(FocusPageBlur.STYLE_ATTR))
        assertTrue(remove.contains("removeChild"))
    }

    @Test
    fun `focusSentenceFontSizeSp scales gently down for long sentences and stays within bounds`() {
        val normal = focusSentenceFontSizeSp(readerFontSize = 1.0, charCount = 80)
        val mediumLong = focusSentenceFontSizeSp(readerFontSize = 1.0, charCount = 260)
        val veryLong = focusSentenceFontSizeSp(readerFontSize = 1.0, charCount = 450)
        assertTrue(normal > mediumLong)
        assertTrue(mediumLong > veryLong)

        val tinyReader = focusSentenceFontSizeSp(readerFontSize = 0.5, charCount = 500)
        val hugeReader = focusSentenceFontSizeSp(readerFontSize = 3.0, charCount = 20)
        assertTrue(tinyReader >= 16f)
        assertTrue(hugeReader <= 36f)
    }

    @Test
    fun `focus tap zones step backward and forward on sides and reveal chrome in center`() {
        val width = 1080f
        val height = 2400f
        val density = 3f
        val layout = TapLayout()

        // LTR: left = previous, center = chrome, right = next
        assertEquals(
            ReaderTapZones.Action.Turn(forward = false),
            ReaderTapZones.actionAt(x = 100f, y = 1200f, width = width, height = height, density = density, scrolling = false, layout = layout, rtl = false),
        )
        assertEquals(
            ReaderTapZones.Action.Chrome,
            ReaderTapZones.actionAt(x = 540f, y = 1200f, width = width, height = height, density = density, scrolling = false, layout = layout, rtl = false),
        )
        assertEquals(
            ReaderTapZones.Action.Turn(forward = true),
            ReaderTapZones.actionAt(x = 980f, y = 1200f, width = width, height = height, density = density, scrolling = false, layout = layout, rtl = false),
        )

        // RTL: left = next, right = previous
        assertEquals(
            ReaderTapZones.Action.Turn(forward = true),
            ReaderTapZones.actionAt(x = 100f, y = 1200f, width = width, height = height, density = density, scrolling = false, layout = layout, rtl = true),
        )
        assertEquals(
            ReaderTapZones.Action.Turn(forward = false),
            ReaderTapZones.actionAt(x = 980f, y = 1200f, width = width, height = height, density = density, scrolling = false, layout = layout, rtl = true),
        )
    }

    @Test
    fun `isFocusReadingRtl detects RTL immediately from navigator overflow or publication metadata`() {
        // Live navigator progression takes precedence when attached (no endpaper needed).
        assertTrue(
            isFocusReadingRtl(
                navigatorProgression = ReadingProgression.RTL,
                publicationProgression = PublicationReadingProgression.LTR,
            ),
        )
        assertFalse(
            isFocusReadingRtl(
                navigatorProgression = ReadingProgression.LTR,
                publicationProgression = PublicationReadingProgression.RTL,
            ),
        )

        // Falls back to publication metadata before the navigator attaches.
        assertTrue(
            isFocusReadingRtl(
                navigatorProgression = null,
                publicationProgression = PublicationReadingProgression.RTL,
            ),
        )
        assertFalse(
            isFocusReadingRtl(
                navigatorProgression = null,
                publicationProgression = PublicationReadingProgression.LTR,
            ),
        )
        assertFalse(
            isFocusReadingRtl(
                navigatorProgression = null,
                publicationProgression = null,
            ),
        )
    }

    @Test
    fun `formatFocusReadingHeader formats chapter title or book fallback with progress percent`() {
        assertEquals(
            "Chapter 3 · 42%",
            formatFocusReadingHeader(chapterTitle = "Chapter 3", bookTitle = "The Odyssey", percent = 42),
        )
        assertEquals(
            "The Odyssey · 15%",
            formatFocusReadingHeader(chapterTitle = "   ", bookTitle = "The Odyssey", percent = 15),
        )
        assertEquals(
            "Chapter 1",
            formatFocusReadingHeader(chapterTitle = "Chapter 1", bookTitle = "The Odyssey", percent = null),
        )
        assertEquals(
            "88%",
            formatFocusReadingHeader(chapterTitle = null, bookTitle = null, percent = 88),
        )
    }

    @Test
    fun `focusExitLocatorToSave preserves last-read sentence anchor instead of viewport-start quote`() {
        val pageLocator = ExactLocatorAnchor.mark(
            requireNotNull(
                Locator.fromJSON(
                    JSONObject()
                        .put("href", "OEBPS/one.xhtml")
                        .put("type", "application/xhtml+xml")
                        .put(
                            "locations",
                            JSONObject()
                                .put("progression", 0.25)
                                .put("position", 2)
                                .put("totalProgression", 0.15),
                        ),
                ),
            ),
            ViewportTextAnchor(
                cssSelector = "#p1",
                before = "",
                highlight = "First sentence at top of page.",
                after = " Second sentence.",
            ),
        )
        val exitLocator = requireNotNull(
            Locator.fromJSON(
                JSONObject()
                    .put("href", "OEBPS/one.xhtml")
                    .put("type", "application/xhtml+xml")
                    .put(
                        "locations",
                        JSONObject()
                            .put("progression", 0.0)
                            .put("cssSelector", "#p2"),
                    )
                    .put(
                        "text",
                        JSONObject()
                            .put("before", "Earlier sentence. ")
                            .put("highlight", "Target sentence further down the page.")
                            .put("after", " Following sentence."),
                    ),
            ),
        )

        val saved = focusExitLocatorToSave(
            exitLocator = exitLocator,
            pageLocator = pageLocator,
            pageTranslated = false,
        )

        assertTrue(ExactLocatorAnchor.isExact(saved))
        assertEquals("Target sentence further down the page.", saved.text.highlight)
        assertEquals("Earlier sentence. ", saved.text.before)
        assertEquals(" Following sentence.", saved.text.after)
        assertEquals("#p2", saved.locations.otherLocations[ExactLocatorAnchor.CSS_SELECTOR])
        assertEquals(0.25, saved.locations.progression ?: -1.0, 0.0001)
        assertEquals(2, saved.locations.position)
        assertEquals(0.15, saved.locations.totalProgression ?: -1.0, 0.0001)

        // When the page is translated, the quote is coarsened while keeping the element and progressions.
        val translatedSaved = focusExitLocatorToSave(
            exitLocator = exitLocator,
            pageLocator = pageLocator,
            pageTranslated = true,
        )
        assertFalse(ExactLocatorAnchor.isExact(translatedSaved))
        assertNull(translatedSaved.text.highlight)
        assertEquals("#p2", translatedSaved.locations.otherLocations[ExactLocatorAnchor.CSS_SELECTOR])
        assertEquals(0.25, translatedSaved.locations.progression ?: -1.0, 0.0001)
    }

    @Test
    fun `focusExitLocatorToSave keeps before-highlight-after contiguous for sentences longer than MAX_HIGHLIGHT`() {
        val longSentence = "This is an intentionally long sentence that definitely exceeds sixty-four characters in length so it gets clipped."
        assertTrue(longSentence.length > ExactLocatorAnchor.MAX_HIGHLIGHT)
        val fullPassage = "Lead-in context. $longSentence Next sentence follows."

        val exitLocator = requireNotNull(
            Locator.fromJSON(
                JSONObject()
                    .put("href", "OEBPS/one.xhtml")
                    .put("type", "application/xhtml+xml")
                    .put("locations", JSONObject().put("cssSelector", "#p5"))
                    .put(
                        "text",
                        JSONObject()
                            .put("before", "Lead-in context. ")
                            .put("highlight", longSentence)
                            .put("after", " Next sentence follows."),
                    ),
            ),
        )

        val saved = focusExitLocatorToSave(
            exitLocator = exitLocator,
            pageLocator = null,
            pageTranslated = false,
        )

        assertTrue(ExactLocatorAnchor.isExact(saved))
        val reconstructed = saved.text.before.orEmpty() + saved.text.highlight.orEmpty() + saved.text.after.orEmpty()
        assertTrue("Expected contiguous substring of passage, got: $reconstructed", fullPassage.contains(reconstructed))
        assertEquals(longSentence.take(ExactLocatorAnchor.MAX_HIGHLIGHT), saved.text.highlight)
        assertEquals(
            (longSentence.substring(ExactLocatorAnchor.MAX_HIGHLIGHT) + " Next sentence follows.").take(ExactLocatorAnchor.MAX_AFTER),
            saved.text.after,
        )
    }
}
