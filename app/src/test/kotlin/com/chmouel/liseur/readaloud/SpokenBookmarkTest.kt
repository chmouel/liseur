package com.chmouel.liseur.readaloud

import com.chmouel.liseur.audiobook.AudioStart
import com.chmouel.liseur.audiobook.AudioPlayback
import com.chmouel.liseur.audiobook.AudioTracks
import com.chmouel.liseur.audiobook.Timeline
import com.chmouel.liseur.data.remote.Recording
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class SpokenBookmarkTest {
    private val place = Locator(
        href = Url("chapter.xhtml")!!,
        mediaType = MediaType.XHTML,
        locations = Locator.Locations(progression = 0.3),
        text = Locator.Text(before = "First. ", after = " Last."),
    )
    private val session = ReadAloudUi("book", true, place, "Second.")

    @Test
    fun `the bookmark captures the sentence with its context and skips translated or missing text`() {
        val mark = session.spokenBookmark()!!
        assertEquals("Second.", mark.text.highlight)
        assertEquals("First. ", mark.text.before)
        assertEquals(true, mark.isSpokenBookmark)
        assertEquals(place.locations, mark.withoutListeningMetadata().locations)
        assertNull(mark.audioTime())
        assertNull(session.copy(translated = true).spokenBookmark())
        assertNull(session.copy(utterance = null).spokenBookmark())
        assertNull(session.copy(utterance = place.copy(text = Locator.Text(highlight = " ")), utteranceText = "").spokenBookmark())
        assertNull(session.copy(preparing = true).spokenBookmark())
    }

    @Test
    fun `saved recording time survives serialization and only seeks the matching edition`() {
        val recording = Recording(
            "Recording", "Local", AudioTracks(listOf(0L), 60_000), emptyList(), "key", "edition", true,
            { Timeline(emptyList()) }, { emptyList() }, flowOf(true), { true },
        )
        val position = MutableStateFlow(31_456L)
        val audio = AudioPlayback(
            AudioStart(recording, Timeline(emptyList()), position.value), position, MutableStateFlow(null), MutableStateFlow(null), MutableStateFlow(0L), {}, {},
        )
        val mark = session.copy(audiobook = audio).spokenBookmark()!!
        position.value = 40_000L
        val restored = Locator.fromJSON(mark.toJSON())!!
        assertEquals(31_456L, restored.audioTime("edition"))
        assertEquals(31_456L, restored.audioTime(snapshot = null))
        assertNull(restored.audioTime("another"))
        assertNull(restored.withoutListeningMetadata().audioTime())
        assertEquals(Locator.Text(highlight = "Second."), restored.withoutListeningMetadata().text)
    }

    @Test
    fun `spokenQuote falls back to utterance highlight and rejects negative audio time`() {
        val withHighlight = place.copy(text = place.text.copy(highlight = "From highlight."))
        assertEquals("From highlight.", session.copy(utterance = withHighlight, utteranceText = null).spokenQuote)
        assertEquals("From highlight.", session.copy(utterance = withHighlight, utteranceText = "   ").spokenQuote)
        assertEquals("From highlight.", session.copy(utterance = withHighlight, utteranceText = null).spokenBookmark()?.text?.highlight)

        val negativeTime = place.copy(
            locations = place.locations.copy(
                otherLocations = mapOf(
                    "liseurSpokenBookmark" to true,
                    "liseurAudioSnapshot" to "edition",
                    "liseurAudioTimeMs" to -1L,
                ),
            ),
        )
        assertNull(negativeTime.audioTime("edition"))
        assertNull(negativeTime.audioTime(snapshot = null))
    }

    @Test
    fun `withoutListeningMetadata preserves unrelated keys and leaves non-spoken locators unchanged`() {
        val withExtra = place.copy(
            locations = place.locations.copy(
                otherLocations = mapOf("customKey" to "keepMe", "another" to 42),
            ),
        )
        val spoken = session.copy(utterance = withExtra).spokenBookmark()!!
        val stripped = spoken.withoutListeningMetadata()
        assertFalse(stripped.isSpokenBookmark)
        assertEquals(mapOf("customKey" to "keepMe", "another" to 42), stripped.locations.otherLocations)

        assertSame(withExtra, withExtra.withoutListeningMetadata())
    }
}
