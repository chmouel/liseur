package com.chmouel.liseur.tts

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.navigator.media.tts.TtsNavigator
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Language
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.tokenizer.DefaultTextContentTokenizer
import org.readium.r2.shared.util.tokenizer.TextUnit
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalReadiumApi::class)
@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class UtteranceAlignmentTest {

    @Test
    fun stepsUntilTheTargetSentence() = runTest {
        val location = MutableStateFlow(0)
        val found = alignUtterance(
            location = location,
            hasNext = { true },
            skipToNext = { location.value++ },
            matches = { it == 3 },
        )
        assertTrue(found)
        assertEquals(3, location.value)
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun aStepThatNeverArrivesGivesUp() = runTest {
        val location = MutableStateFlow(0)
        var skips = 0
        val found = alignUtterance(
            location = location,
            hasNext = { true },
            skipToNext = { skips++ },
            matches = { it == 3 },
            stepTimeoutMillis = 2_000,
        )
        assertFalse(found)
        assertEquals(1, skips)
        assertEquals(2_000, testScheduler.currentTime)
    }

    @Test
    fun stopsSteppingWhenANewerMoveReplacesTheAlignment() = runTest {
        val location = MutableStateFlow(0)
        var wanted = true
        var skips = 0
        val found = alignUtterance(
            location = location,
            hasNext = { true },
            skipToNext = {
                skips++
                wanted = false
                location.value++
            },
            matches = { it == 3 },
            stillWanted = { wanted },
        )

        assertFalse(found)
        assertEquals(1, skips)
        assertEquals(1, location.value)
    }

    @Test
    fun givesUpAtTheEndOfTheScopeOrTheStepLimit() = runTest {
        val location = MutableStateFlow(0)
        val skip: () -> Unit = { location.value++ }
        assertFalse(alignUtterance(location, { true }, skip, matches = { it == 9 }, inScope = { it < 4 }))
        assertEquals(4, location.value)

        location.value = 0
        assertFalse(alignUtterance(location, { true }, skip, matches = { it == 99 }, maxSteps = 5))
        assertEquals(5, location.value)

        location.value = 0
        assertFalse(alignUtterance(location, { location.value < 2 }, skip, matches = { it == 9 }))
        assertEquals(2, location.value)
    }

    @Test
    fun aSelectionMatchesTheSentenceItStartsIn() {
        val target = SelectionTarget(HREF, prefix = "isthe", before = "Onetwo.Ittwothree.Thisone")
        assertTrue(target.matches("This one is the one.", textBefore = "One two. It two three. "))
        // The same words after a different lead-in are another occurrence.
        assertFalse(target.matches("This one is the one.", textBefore = "Something else entirely. "))
        // Without context on the page side there is nothing to disagree with.
        assertTrue(SelectionTarget(HREF, "isthe", before = "").matches("This one is the one.", "Whatever. "))
    }

    @Test
    fun anExactAnchorDistinguishesARepeatedSentenceBeyondItsSharedContext() {
        val sentence = "The same sentence appears in two places."
        val shared = "the same final forty characters appear before each repeated sentence"
        val firstBefore = "First passage. $shared"
        val selectedBefore = "Second passage. $shared"
        val selectedLocator = Locator(
            href = HREF,
            mediaType = MediaType.XHTML,
            text = Locator.Text(before = selectedBefore, highlight = sentence),
        )
        val anchor = UtteranceAnchor(selectedLocator, sentence)
        val earlierLocator = selectedLocator.copy(
            text = Locator.Text(before = firstBefore, highlight = sentence),
        )
        val earlier = TtsNavigator.Location(
            href = HREF,
            utterance = sentence,
            range = 0..sentence.lastIndex,
            textBefore = firstBefore,
            textAfter = "",
            utteranceLocator = earlierLocator,
            tokenLocator = earlierLocator,
        )

        assertFalse(anchor.isAt(earlier))
        assertFalse(anchor.startsIn(earlier))
        val selected = earlier.copy(textBefore = selectedBefore, utteranceLocator = selectedLocator)
        assertTrue(anchor.startsIn(selected))

        val withFollowing = UtteranceAnchor(
            selectedLocator.copy(text = selectedLocator.text.copy(after = ". A different ending.")),
            sentence,
        )
        assertFalse(withFollowing.startsIn(selected.copy(textAfter = ". An earlier ending.")))
        assertTrue(withFollowing.startsIn(selected.copy(textAfter = ". A different ending.")))
    }

    @Test
    fun aSelectionOpeningAParagraphIsFoundByWhatFollowsIt() {
        // Readium gives a paragraph's first sentence nothing before it, while
        // the selection has the paragraph above.
        val sentence = "Le long de la grande route, retenus par des gardes, j'avisai nos ennemis."
        val rest = " Il y en avait six ou sept rangées."
        val target = SelectionTarget(
            HREF,
            prefix = "Le",
            before = squash("Relevant la tête, je découvris la foule."),
            onward = squash("Le" + sentence.removePrefix("Le") + rest),
        )
        assertTrue(target.matches(sentence, textBefore = null, textAfter = rest))
        assertFalse(target.matches(sentence, textBefore = null, textAfter = rest, closely = true))
        // Another paragraph opening with the same word reads on differently.
        assertFalse(target.matches("Le soir tomba.", textBefore = null, textAfter = " La nuit vint."))
    }

    @Test
    fun aRepeatedOpeningSentenceFollowedByOtherTextIsNotTakenForTheOneSelected() {
        val sentence = "The rain fell all night over the quiet harbour town."
        val target = SelectionTarget(
            HREF,
            prefix = squash(sentence),
            before = squash(sentence),
            onward = squash("$sentence Nobody slept."),
        )
        assertFalse(target.matches(sentence, textBefore = null, textAfter = " The boats rocked."))
        assertTrue(target.matches(sentence, textBefore = null, textAfter = " Nobody slept."))
        // A paragraph of one sentence has nothing after it to compare.
        assertTrue(target.matches(sentence, textBefore = null, textAfter = null))
    }

    @Test
    fun aSelectionOpeningAParagraphIsFoundInAGroupLongerThanWhatFollowsIt() {
        val sentence = "The rain fell all night over the quiet harbour town."
        val group = "$sentence Nobody slept in the houses down by the water."
        val target = SelectionTarget(
            HREF,
            prefix = squash(sentence),
            before = squash("The storm came in from the west."),
            onward = squash("$sentence Nobody slept"),
            selectedLength = squash(sentence).length,
        )
        assertTrue(target.matches(group, textBefore = null, textAfter = " The boats rocked."))
        // The same opening sentence grouped with other text is another occurrence.
        assertFalse(target.matches("$sentence The boats rocked against the pier.", textBefore = null))
        // What follows has to reach past the selected sentence to tell them apart.
        val short = SelectionTarget(
            HREF,
            prefix = squash(sentence),
            before = squash("The storm came in from the west."),
            onward = squash(sentence),
            selectedLength = squash(sentence).length,
        )
        assertFalse(short.matches(group, textBefore = null))
    }

    @Test
    fun aGroupedParagraphOpeningIsFoundFromTheSelection() {
        val repeated = "The rain fell all night over the quiet harbour town."
        val elsewhere = "$repeated The boats rocked against the old stone pier."
        val selected = "$repeated Nobody slept in the houses down by the water. The lamps in every window stayed lit until the dawn came."
        val cut = BoundedSentenceTokenizer.factory(2)(Language("en"))
        fun groups(paragraph: String) = cut.tokenize(paragraph).map(paragraph::substring)
        val selection = Locator(
            href = HREF,
            mediaType = MediaType.XHTML,
            text = Locator.Text(before = "The storm came in from the west. ", highlight = repeated, after = " Nobody slept"),
        )
        val target = SelectionTarget.of(selection, DefaultTextContentTokenizer(TextUnit.Sentence, Language("en")))!!

        val opening = groups(selected).first()
        assertEquals("$repeated Nobody slept in the houses down by the water.", opening)
        assertTrue(target.matches(opening, textBefore = null, textAfter = selected.removePrefix(opening)))
        assertFalse(target.matches(groups(elsewhere).first(), textBefore = null))
    }

    @Test
    fun theTextAfterAnUtteranceLosesTheLastCharacterReadiumRepeats() {
        val sentence = "Well, these are useless complaints."
        assertEquals(" Yet some feelings", SelectionTarget.following(sentence, ". Yet some feelings"))
        assertEquals("", SelectionTarget.following(sentence, "."))
        assertEquals(null, SelectionTarget.following(sentence, null))
    }

    @Test
    fun aRepeatedPhraseInOneSentenceIsCheckedAtEachOccurrence() {
        // "aa" first appears after "x", then after "xaab".
        val target = SelectionTarget(HREF, prefix = "aa", before = "xaab")
        assertTrue(target.matches("x aa b aa", textBefore = null))
    }

    @Test
    fun aRepeatedSentenceAtTheStartIsNotTakenForTheOneSelectedLater() {
        val sentence = "The rain fell all night over the quiet harbour town."
        val target = SelectionTarget(HREF, prefix = squash(sentence), before = squash(sentence))
        // The first occurrence opens the chapter: nothing before it, while
        // the selection had the first occurrence before it.
        assertFalse(target.matches(sentence, textBefore = null))
        assertTrue(target.matches(sentence, textBefore = "$sentence "))
    }

    @Test
    fun aSelectionInsideARepeatedOpeningSentenceMatchesCloselyOnlyWhereItWasSelected() {
        val sentence = "The rain fell all night over the quiet harbour town."
        // Both in one paragraph; the selection starts at "rain" in the second.
        val target = SelectionTarget(
            HREF,
            prefix = squash("rain fell all night over the quiet harbour town."),
            before = squash("$sentence The"),
        )
        // Readium gives the first nothing before it: "The" is all there is to compare.
        assertTrue(target.matches(sentence, textBefore = null))
        assertFalse(target.matches(sentence, textBefore = null, closely = true))
        assertTrue(target.matches(sentence, textBefore = "$sentence ".takeLast(50), closely = true))
    }

    @Test
    fun aSelectionRunningOverASplitIsFoundInThePieceItStartsIn() {
        val opening = "Earlier text. "
        val first = "It was a long and winding sentence that went on and on, "
        val second = "until at last the reader chose to stop it somewhere around here."
        val selected = "on, until at last the reader chose to stop it somewhere around here."
        val target = SelectionTarget(
            HREF,
            prefix = squash(selected).take(SelectionTarget.PREFIX),
            before = squash(opening + first.removeSuffix("on, ")),
        )
        assertTrue(target.matches(first, textBefore = opening))
        assertFalse(target.matches(second, textBefore = opening + first))
    }

    private fun squash(text: String) = text.filterNot(Char::isWhitespace)

    private companion object {
        val HREF = Url("one.xhtml")!!
    }
}
