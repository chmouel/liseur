package com.chmouel.liseur.reader.focus

import com.chmouel.liseur.tts.BoundedSentenceTokenizer
import com.chmouel.liseur.tts.SelectionTarget
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.TextContentTokenizer
import org.readium.r2.shared.publication.services.content.content
import org.readium.r2.shared.util.Language
import org.readium.r2.shared.util.tokenizer.DefaultTextContentTokenizer
import org.readium.r2.shared.util.tokenizer.TextTokenizer
import org.readium.r2.shared.util.tokenizer.TextUnit

data class FocusSentence(
    val text: String,
    val locator: Locator,
)

/**
 * Bidirectional sentence cursor over a [Publication]'s content service.
 *
 * Uses single-sentence tokenization and an in-memory history buffer for
 * instant backward stepping, pulling earlier elements via
 * [Content.Iterator.previousOrNull] when stepping before the starting point.
 */
@OptIn(ExperimentalReadiumApi::class)
class FocusReadingCursor internal constructor(
    private val backwardElements: Content.Iterator,
    private val forwardElements: Content.Iterator,
    private val tokenizerFactory: (Language?) -> TextTokenizer = BoundedSentenceTokenizer.factory(
        sentencesPerRequest = 1,
        minLength = 1,
    ),
    private val language: Language? = null,
    private val overrideContentLanguage: Boolean = false,
) {
    private val history = ArrayDeque<FocusSentence>()
    private var currentIndex = -1

    fun current(): FocusSentence? = history.getOrNull(currentIndex)

    suspend fun next(): FocusSentence? {
        if (currentIndex + 1 < history.size) {
            currentIndex++
            return history[currentIndex]
        }
        while (true) {
            val element = forwardElements.nextOrNull() ?: return null
            val sentences = element.tokenizeSentences()
            if (sentences.isNotEmpty()) {
                val wasEmpty = history.isEmpty()
                history.addAll(sentences)
                currentIndex = if (wasEmpty) 0 else currentIndex + 1
                return history[currentIndex]
            }
        }
    }

    suspend fun previous(): FocusSentence? {
        if (currentIndex > 0) {
            currentIndex--
            return history[currentIndex]
        }
        while (true) {
            val element = backwardElements.previousOrNull() ?: return null
            val sentences = element.tokenizeSentences()
            if (sentences.isNotEmpty()) {
                for (i in sentences.indices.reversed()) {
                    history.addFirst(sentences[i])
                }
                if (currentIndex >= 0) {
                    currentIndex += sentences.size - 1
                } else {
                    currentIndex = sentences.lastIndex
                }
                return history[currentIndex]
            }
        }
    }

    private fun alignInitialElement(sentences: List<FocusSentence>, startLocator: Locator) {
        history.addAll(sentences)
        if (sentences.isEmpty()) return
        val sentenceTokenizer = DefaultTextContentTokenizer(TextUnit.Sentence, language)
        val target = SelectionTarget.of(startLocator, sentenceTokenizer)
        if (target == null) {
            currentIndex = 0
            return
        }
        val closeMatch = sentences.indexOfFirst { sentence ->
            val after = SelectionTarget.following(sentence.text, sentence.locator.text.after)
            target.matches(sentence.text, sentence.locator.text.before, after, closely = true)
        }
        if (closeMatch >= 0) {
            currentIndex = closeMatch
            return
        }
        val looseMatch = sentences.indexOfFirst { sentence ->
            val after = SelectionTarget.following(sentence.text, sentence.locator.text.after)
            target.matches(sentence.text, sentence.locator.text.before, after, closely = false)
        }
        currentIndex = if (looseMatch >= 0) looseMatch else 0
    }

    private fun Content.Element.tokenizeSentences(): List<FocusSentence> =
        TextContentTokenizer(
            language = language,
            textTokenizerFactory = tokenizerFactory,
            overrideContentLanguage = overrideContentLanguage,
        ).tokenize(this).flatMap { it.toFocusSentences() }

    private fun Content.Element.toFocusSentences(): List<FocusSentence> = when (this) {
        is Content.TextElement -> segments.mapNotNull { focusSentence(it.text, it.locator) }
        is Content.TextualElement -> listOfNotNull(text?.takeIf { it.isNotBlank() }?.let { focusSentence(it, locator) })
        else -> emptyList()
    }

    private fun focusSentence(text: String, locator: Locator): FocusSentence? =
        if (text.any { it.isLetterOrDigit() }) FocusSentence(text.trim(), locator) else null

    companion object {
        suspend fun open(
            publication: Publication,
            startLocator: Locator,
            language: Language? = publication.metadata.language,
            overrideContentLanguage: Boolean = false,
            tokenizerFactory: (Language?) -> TextTokenizer = BoundedSentenceTokenizer.factory(
                sentencesPerRequest = 1,
                minLength = 1,
            ),
        ): FocusReadingCursor? {
            val elementLocator = startLocator.copy(text = Locator.Text())
            val forwardContent = publication.content(elementLocator) ?: return null
            val backwardContent = publication.content(elementLocator) ?: return null
            val cursor = FocusReadingCursor(
                backwardElements = backwardContent.iterator(),
                forwardElements = forwardContent.iterator(),
                tokenizerFactory = tokenizerFactory,
                language = language,
                overrideContentLanguage = overrideContentLanguage,
            )
            while (cursor.history.isEmpty()) {
                val element = cursor.forwardElements.nextOrNull() ?: break
                val sentences = with(cursor) { element.tokenizeSentences() }
                if (sentences.isNotEmpty()) {
                    cursor.alignInitialElement(sentences, startLocator)
                }
            }
            return cursor
        }
    }
}
