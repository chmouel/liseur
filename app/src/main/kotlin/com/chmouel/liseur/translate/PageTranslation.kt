package com.chmouel.liseur.translate

import com.chmouel.liseur.data.settings.TranslationContextSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * A sentence of the book as the page shows it: its resource, the element
 * it sits in, and the text before it in that element, which together
 * find it again in the page.
 */
data class PageSentence(val text: String, val href: String, val selector: String?, val before: String?) {
    /**
     * Whether this comes straight after [previous] in the same element, as
     * the text before it says; a [before] cut short within [previous] must
     * still hold [matched] of its characters.
     */
    fun follows(previous: PageSentence, matched: Int = MATCHED): Boolean {
        if (previous === this || previous.href != href || previous.selector != selector) return false
        val before = squash(before.orEmpty())
        val text = squash(previous.text)
        if (before.isEmpty() || text.isEmpty()) return false
        // The text before a sentence can stop partway into a long one.
        return before.endsWith(text) || (before.length >= matched && text.endsWith(before))
    }

    private companion object {
        // Enough of the text before a sentence to tell where it is.
        const val MATCHED = 40

        fun squash(text: String) = text.filterNot(Char::isWhitespace)
    }
}

/** The book's sentences from a place onwards, the way read aloud walks them. */
fun interface PageSentences {
    /** The next sentence, or null at the end of the book. */
    suspend fun next(): PageSentence?
}

/**
 * A sentence's translation, to put in the page where the sentence was.
 * [id] counts them in the run; [by] is the [SentenceTranslator.answering]
 * name of what translated it, saved or not, for the credit it needs.
 */
data class PageSwap(val id: Int, val sentence: PageSentence, val translation: String, val by: String = "")

/** A sentence's translation and the [SentenceTranslator.answering] name of what gave it. */
data class Translated(val text: String, val by: String)

/**
 * One service translating sentences between two languages for as long as
 * a page is translated, from [TranslateFeature.openPage].
 */
interface SentenceTranslator {
    /** Null when the service works the language out. */
    val source: String?
    val target: String

    /**
     * Names the service, model and languages that answer now, following
     * the settings there first, so a remembered translation is never another's.
     */
    suspend fun answering(): String

    /** Where the text goes now, for "Translated by %s."; null for the device. */
    val destination: String?

    /** The model that answers now, shown after [destination]; null when the service has none. */
    val model: String? get() = null

    /**
     * How much of the book's earlier text [identity] takes with a
     * sentence: [TranslationContextSize.OFF] for a service that uses none.
     * Null leaves the caller's own context as it is.
     */
    suspend fun contextSize(identity: String): TranslationContextSize? = null

    /** What [identity] is told about the book where [facts] place a sentence; null when it is told nothing. */
    suspend fun book(identity: String, facts: BookFacts?): String? = null

    /**
     * [sentence] translated, with [context] as the sentence before it and
     * [book] what is known of where it is in the book, and the [answering]
     * name of what translated it; null, without asking, when the settings
     * no longer answer as [identity], whose saved translations were the
     * ones looked in. Throws [TranslationError].
     */
    suspend fun translate(sentence: String, context: String?, identity: String, book: BookFacts? = null): Translated?

    /** Whether [translateBatch] sends several sentences in one request. */
    val batches: Boolean get() = false

    /**
     * [sentences] translated in one request, in order, as [translate] does
     * one; null, without asking, when the settings no longer answer as
     * [identity]. Only when [batches]. Throws [TranslationError].
     */
    suspend fun translateBatch(sentences: List<String>, context: String?, identity: String, book: BookFacts? = null): List<Translated>? =
        throw UnsupportedOperationException()

    /** Local saved answers, counted separately from any provider prompt-cache usage. */
    fun cached(count: Int) = Unit

    /** Lets go of what the service held for the run, such as the device's translator. */
    fun close()
}

/** Where a run stands, for the bar under the page. */
sealed interface PageTranslationState {
    /** A sentence is on its way. */
    data object Translating : PageTranslationState

    /** Far enough ahead of the reader for now. */
    data object Ahead : PageTranslationState

    /** Nothing left to translate in the book. */
    data object Ended : PageTranslationState

    /** Stopped on something only the reader can fix, such as a refused key, until [PageTranslation.retry]. */
    data class Halted(val error: TranslationError) : PageTranslationState
}

/** Where the reader is, as the page says after it moved. */
sealed interface PageReader<out P> {
    /** The last of the walk's sentences on screen, or the last one the reader has gone past with more of the walk to come. */
    data class Within(val sentence: PageSentence) : PageReader<Nothing>

    /** The reader has gone past all of the walk: what lies between is passed over without being asked. */
    data object Beyond : PageReader<Nothing>

    /**
     * None of the walk is on screen: the walk starts again from [place],
     * which [key] names. [before] says the page found the walk's sentences
     * still to come, so the reader went back, even within the element
     * [key] names.
     */
    data class Elsewhere<P>(val place: P, val key: String, val before: Boolean = false) : PageReader<P>
}

/**
 * Translations of sentences already asked, by service, model, languages,
 * sentence and the sentence before it, so walking back over a page or
 * opening the book again costs nothing. One book's, for one opening of it.
 */
interface PageTranslationCache {
    /** Admits a live cache miss only when bulk does not own this configuration. */
    suspend fun <T> request(identity: String, work: suspend () -> T): T = work()

    /** What [key] was translated into, if kept, and the [Lookup.stamp] to keep a new answer under. */
    suspend fun get(key: String): Lookup

    /** Keeps [value] for [key], unless what [stamp] was read under has been cleared since. */
    suspend fun put(key: String, value: String, stamp: Long)

    data class Lookup(val translation: String?, val stamp: Long, val refused: Boolean = false)
}

/** Kept only while the book is open: the reader's when nothing is saved. */
class MemoryPageTranslationCache(private val capacity: Int = CAPACITY) : PageTranslationCache {
    private val entries = object : LinkedHashMap<String, String>(CAPACITY_HINT, LOAD, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > capacity
    }

    override suspend fun get(key: String) = PageTranslationCache.Lookup(entries[key], 0L)

    override suspend fun put(key: String, value: String, stamp: Long) {
        entries[key] = value
    }

    private companion object {
        const val CAPACITY = 2_000
        const val CAPACITY_HINT = 64
        const val LOAD = 0.75f
    }
}

/**
 * Translates the book a sentence at a time from where the reader asked,
 * a little ahead of them and no further: each sentence is asked once the
 * one before it has come back, with that one as context, and stops while
 * [ahead] sentences past the last one on screen are done. A reader who
 * turns to a place the walk has not reached starts it again from there;
 * one who has gone past it in the same chapter is caught up with, the
 * sentences [behind] the screen walked over without being asked.
 *
 * Everything here runs on [scope]'s thread, so the page's reports and the
 * walk never interleave mid-step.
 */
internal class PageTranslation<P>(
    private val scope: CoroutineScope,
    /** The book's translations, which read aloud may share; the run holds them until [stop]. */
    val translations: SentenceTranslations,
    private val sentencesFrom: (P) -> PageSentences,
    private val ahead: Int = AHEAD,
    private val behind: suspend (PageSentence) -> Boolean = { false },
    private val onOutcome: (Boolean) -> Unit = {},
) {
    constructor(
        scope: CoroutineScope,
        translator: SentenceTranslator,
        cache: PageTranslationCache,
        sentencesFrom: (P) -> PageSentences,
        ahead: Int = AHEAD,
        behind: suspend (PageSentence) -> Boolean = { false },
    ) : this(scope, SentenceTranslations(translator, cache), sentencesFrom, ahead, behind)

    val translator: SentenceTranslator get() = translations.translator

    private val mutableState = MutableStateFlow<PageTranslationState>(PageTranslationState.Translating)
    val state: StateFlow<PageTranslationState> = mutableState.asStateFlow()

    private val mutableSwaps = MutableStateFlow<Map<String, List<PageSwap>>>(emptyMap())

    /** Every translation the run has put in the page, by resource, in the order they came. */
    val swaps: StateFlow<Map<String, List<PageSwap>>> = mutableSwaps.asStateFlow()

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val walked = mutableListOf<PageSentence>()
    private val placed = mutableSetOf<PageSentence>()

    // The sentence the walk read before each one it translated, kept when a jump starts the walk over.
    private val predecessors = mutableMapOf<PageSentence, PageSentence>()
    private var seen = -1
    private var restart: PageReader.Elsewhere<P>? = null
    private var catchingUp = false
    private var startedAt: String? = null
    private var halted: TranslationError? = null
    private var failureScope: SentenceTranslations.PageFailureScope? = null
    private var nextId = 0
    private var job: Job? = null
    private var asking: Job? = null
    private var reportedReady = false
    private var reportedHalt = false

    fun start(place: P, key: String) {
        check(job == null) { "Already started" }
        startedAt = key
        failureScope = translations.beginPageWalk()
        job = scope.launch { walk(sentencesFrom(place)) }
    }

    /** The latest sentences of the walk in [href], in reading order, for asking the page where the reader is. */
    fun walkedIn(href: String): List<PageSentence> {
        // The walk goes in reading order, so a resource's sentences are together, near the end.
        val found = ArrayDeque<PageSentence>()
        for (i in walked.indices.reversed()) {
            val sentence = walked[i]
            if (sentence.href == href) {
                found.addFirst(sentence)
                if (found.size == LOOKBACK) break
            } else if (found.isNotEmpty()) {
                break
            }
        }
        return found.toList()
    }

    /** The translation placed for [sentence], if the page walk has translated it. */
    fun translationOf(sentence: PageSentence): PageSwap? =
        mutableSwaps.value[sentence.href].orEmpty().firstOrNull { it.sentence == sentence }

    /**
     * The book's sentence whose translation shows [selected] in [href], so
     * read aloud can start from the words the book has; when the selection
     * runs on into the next translation, the one it starts in. A sentence
     * the walk left in the original is found by its own words, since the
     * text before it may still be translated. [before] is
     * the page's text before the selection; it picks between translations
     * that both contain the selected words, and rules out one that only
     * happens to contain words selected elsewhere.
     */
    fun original(href: String, selected: String, before: String?): PageSentence? {
        val key = squash(selected).take(MATCHED)
        if (key.isEmpty()) return null
        val leading = squash(before.orEmpty())
        // After the translations, so a sentence's own words are only ever a fallback for it.
        val untranslated = walked.filter { it.href == href && it !in placed }.map { PageSwap(-1, it, it.text) }
        val swaps = mutableSwaps.value[href].orEmpty() + untranslated
        return swaps
            .mapIndexedNotNull { i, swap ->
                val shown = squash(swap.translation)
                // Swaps come in the order they were made, which a jump or a refused sentence breaks; the text says what follows what.
                val next = swaps.firstOrNull { follows(swap.sentence, it.sentence) } ?: swaps.getOrNull(i + 1)
                // Every place the words are in it, since a translation can say them twice.
                val places = generateSequence(shown.indexOf(key).takeIf { it >= 0 }) { from ->
                    shown.indexOf(key, from + 1).takeIf { it >= 0 }
                }.toList().ifEmpty { listOfNotNull(runsOn(shown, key, next?.let { squash(it.translation) })) }
                // Just before it on the page: the translation of the sentence before it, or the book's own words when that one was left alone.
                val book = squash(swap.sentence.before.orEmpty())
                // At the start of an element nothing in it comes before; the walk knows what the page shows above it.
                val above = (predecessors[swap.sentence] ?: walked.getOrNull(walked.indexOf(swap.sentence) - 1))
                    ?.takeIf { it.href == swap.sentence.href }
                val earlier = listOfNotNull(
                    swaps.firstOrNull { follows(it.sentence, swap.sentence) }?.let { squash(it.translation) },
                    swaps.getOrNull(i - 1)
                        ?.takeIf { it.sentence.href == swap.sentence.href && it.sentence.selector == swap.sentence.selector }
                        ?.let { squash(it.translation) },
                    above?.let { previous -> squash(swaps.firstOrNull { it.sentence == previous }?.translation ?: previous.text) },
                    // Nothing before it on the page only when nothing is above it.
                    book.takeLast(BOOK_TAIL).takeUnless { it.isEmpty() && above != null },
                )
                // Words that only happen to be in a translation are not on the page after it.
                val lead = places
                    .flatMap { at -> earlier.map { (it + shown.substring(0, at)).takeLast(MATCHED) } }
                    .filter(leading::endsWith)
                    .maxByOrNull { it.length }
                    ?: return@mapIndexedNotNull null
                swap.sentence to lead.length
            }
            .maxByOrNull { it.second }
            ?.first
    }

    private fun follows(previous: PageSentence, sentence: PageSentence): Boolean = sentence.follows(previous)

    fun onReader(reader: PageReader<P>) {
        when (reader) {
            is PageReader.Within -> {
                val at = walked.indexOfLast { it == reader.sentence }
                if (at < 0) return
                seen = at
            }
            PageReader.Beyond -> catchingUp = true
            is PageReader.Elsewhere -> {
                // The page answers the same way until the walk reaches it, which is no reason to start over.
                // A reader back before what the walk has done is: a restart clears the walk, so this happens once.
                if (reader.key == startedAt && !(reader.before && walked.isNotEmpty())) return
                startedAt = reader.key
                restart = reader
                failureScope = translations.beginPageWalk()
                // The sentence on its way is for the place the reader left, and a slow service would hold the jump up.
                asking?.cancel()
            }
        }
        wake.trySend(Unit)
    }

    /** Takes up again after [PageTranslationState.Halted], from the sentence that stopped it. */
    fun retry() {
        halted = null
        wake.trySend(Unit)
    }

    /** Stops asking and lets go of the translations, closing the translator unless read aloud still holds them. What was put in the page stays in [swaps]. */
    fun stop() {
        if (stopped) return
        stopped = true
        failureScope?.let(translations::endPageWalk)
        failureScope = null
        job?.cancel()
        wake.close()
        translations.release()
    }

    private var stopped = false

    private suspend fun walk(first: PageSentences) {
        var sentences = first
        var previous: PageSentence? = null
        var pending: PageSentence? = null
        var ended = false
        while (true) {
            if (stopped) return
            restart?.let {
                restart = null
                sentences = sentencesFrom(it.place)
                walked.clear()
                seen = -1
                previous = null
                pending = null
                ended = false
                catchingUp = false
            }
            val error = halted
            val waiting = when {
                error != null -> PageTranslationState.Halted(error)
                ended -> PageTranslationState.Ended
                walked.size - 1 - seen >= ahead && !catchingUp -> PageTranslationState.Ahead
                else -> null
            }
            if (waiting != null) {
                mutableState.value = waiting
                wake.receive()
                continue
            }
            val sentence = pending ?: sentences.next()
            if (sentence == null) {
                ended = true
                continue
            }
            if (catchingUp) {
                if (behind(sentence)) {
                    pending = null
                    walked += sentence
                    seen = walked.size - 1
                    previous = sentence
                    continue
                }
                catchingUp = false
            }
            // Fetching the sentence can return after a stop, which takes the page walk with it.
            val pageScope = failureScope ?: return
            pending = sentence
            mutableState.value = PageTranslationState.Translating
            val translation = try {
                coroutineScope {
                    val context = previous?.takeIf { it.href == sentence.href }?.text
                    val asked = async { translations.resolveForPage(pageScope, sentence, context) }
                    asking = asked
                    asked.await()
                }
            } catch (e: CancellationException) {
                // Dropped for a jump: the walk starts again where the reader went. A stopped run ends here.
                currentCoroutineContext().ensureActive()
                if (restart == null) throw e
                continue
            } catch (e: TranslationError) {
                if (e.halts) {
                    if (!reportedHalt) {
                        reportedHalt = true
                        runCatching { onOutcome(false) }
                    }
                    halted = e
                    continue
                }
                // This sentence only: it stays in the original and the walk goes on.
                null
            }
            asking = null
            pending = null
            walked += sentence
            previous = sentence
            if (translation != null && placed.add(sentence)) {
                if (!reportedReady) {
                    reportedReady = true
                    runCatching { onOutcome(true) }
                }
                walked.getOrNull(walked.size - 2)?.let { predecessors[sentence] = it }
                val swap = PageSwap(nextId++, sentence, translation.text, translation.by)
                mutableSwaps.value += sentence.href to (mutableSwaps.value[sentence.href].orEmpty() + swap)
            }
        }
    }

    private val TranslationError.halts: Boolean
        get() = when (this) {
            is TranslationError.Protocol -> true
            is TranslationError.Refused, is TranslationError.Empty,
            is TranslationError.Truncated, is TranslationError.Malformed,
            -> false
            else -> true
        }

    companion object {
        /** How many sentences past the last one on screen are kept translated. */
        const val AHEAD = 12

        /** How far back the page is asked about: a reader further back than this has jumped. */
        const val LOOKBACK = 200

        // Enough of a selection, and of the text before it, to tell sentences apart.
        private const val MATCHED = 40

        // Enough of the book's words before a sentence left untranslated to see they are on the page.
        private const val BOOK_TAIL = 8

        // The page and the translation differ in line breaks and collapsed spaces.
        private fun squash(text: String) = text.filterNot(Char::isWhitespace)

        /** Where in [shown] a [key] starts that goes on into [next], the translation after it on the page. */
        private fun runsOn(shown: String, key: String, next: String?): Int? {
            if (next.isNullOrEmpty()) return null
            return (maxOf(0, shown.length - key.length + 1) until shown.length).firstOrNull { at ->
                val head = shown.substring(at)
                val rest = key.substring(head.length)
                key.startsWith(head) && (next.startsWith(rest) || rest.startsWith(next))
            }
        }
    }
}
