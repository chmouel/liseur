package com.chmouel.liseur.companion

import com.chmouel.liseur.data.settings.CompanionDetail
import com.chmouel.liseur.insights.UsageEvent
import com.chmouel.liseur.translate.TranslationError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.URI

/** What the character panel shows. */
sealed interface CompanionView<out P> {
    /** No server or model is chosen for character profiles yet. */
    data object Setup : CompanionView<Nothing>

    /** The reader asked in the first chapter: there is nothing before it. */
    data object FirstChapter : CompanionView<Nothing>

    /** The chapter the reader asked in could not be told, so nothing can be shown safely. */
    data object Unplaced : CompanionView<Nothing>

    /** The selection is too long to be a name. */
    data object NotAName : CompanionView<Nothing>

    data class Loading(val stage: Stage) : CompanionView<Nothing>

    data class Failed(val failure: CompanionFailure, val details: FailureDetails? = null) : CompanionView<Nothing>

    data class Ambiguous<P>(val candidates: List<Candidate<P>>) : CompanionView<P>

    data object Insufficient : CompanionView<Nothing>

    data class Profile<P>(val profile: CompanionAnswer.Profile<P>) : CompanionView<P>

    data class Term<P>(val term: CompanionAnswer.Term<P>) : CompanionView<P>

    enum class Stage {
        /** Finding the earlier chapters' text in the book. */
        READING,

        /** Waiting on the server, which may search and read several times. */
        ASKING,
    }
}

/** Why a lookup has no answer to show; each can be tried again. */
enum class CompanionFailure {
    CANCELLED,
    KEY,
    RATE_LIMITED,
    LOCAL_NETWORK,
    NETWORK,
    MODEL_MISSING,
    SERVER,
    MALFORMED,
    REFUSED,
    LIMIT,
    TOO_LONG,
    UNREADABLE,
}

/**
 * What is known about a failed lookup, shown to the reader on request.
 * It stays in the panel: it is never logged, cached, saved or sent.
 */
data class FailureDetails(
    /** The host asked, or null when no service was reached. */
    val host: String? = null,
    val model: String? = null,
    /** The exception's class and its fixed message, which never holds book text or replies. */
    val error: String,
    val status: Int? = null,
    /** What the server said about refusing the request, bounded. */
    val serverMessage: String? = null,
    /** The fixed codes of the reply rules the model broke, each once, in the order first broken. */
    val rules: List<String> = emptyList(),
    /** The start of the model's last unusable reply. */
    val reply: String? = null,
    /** Requests sent before the lookup failed. */
    val requests: Int = 0,
) {
    companion object {
        const val REPLY_SNIPPET = 600

        fun of(e: Throwable, choice: CompanionChoice? = null, requests: Int = 0, lastReply: String? = null): FailureDetails =
            FailureDetails(
                host = choice?.let { runCatching { URI(it.url).host }.getOrNull() ?: it.url },
                model = choice?.model,
                error = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""),
                status = when (e) {
                    is TranslationError.Service -> e.code
                    is TranslationError.InvalidKey -> e.code
                    is TranslationError.RateLimited -> e.code
                    is TranslationError.ModelNotFound, is TranslationError.NoEndpoint -> 404
                    else -> null
                },
                serverMessage = (e as? TranslationError)?.serverMessage,
                rules = (e as? CompanionError.Malformed)?.code?.split('+')?.filter { it.isNotEmpty() }?.distinct().orEmpty(),
                reply = lastReply?.takeIf { e is CompanionError.Malformed }?.trim()?.let {
                    if (it.length > REPLY_SNIPPET) it.take(REPLY_SNIPPET) + "…" else it
                }?.ifEmpty { null },
                requests = requests,
            )
    }
}

/**
 * The panel for one selection.
 *
 * [scope] is fixed when the panel opens: following a source and coming
 * back, or choosing between candidates, asks about the same chapters.
 */
data class CompanionPanel<P>(
    val selection: String,
    val name: String?,
    val scope: AskingScope?,
    val view: CompanionView<P>,
    /** The name first selected, while a candidate it was ambiguous between is shown. */
    val also: String? = null,
    /** Each chapter's title in the contents, where it has one, to label sources; never sent away. */
    val titles: List<String?> = emptyList(),
    /** Where the answer goes when saved as a note; kept while asking again or choosing a candidate. */
    val note: NoteTarget<P>? = null,
)

/**
 * Character lookups for one open book.
 *
 * One lookup runs at a time; opening another, cancelling or closing the
 * panel cancels the request in flight. [aside] runs a lookup with the
 * book's background recaps paused, and [hints] reads what saved recaps
 * say about the chapters a scope allows. Completed answers are cached for
 * the open book under the server, model, asking chapter, name, recap
 * hints and the passages naming the character that produced them, and
 * reused further on in the same chapter while no new passage names it,
 * so tapping the same character again is instant; an explicit [retry]
 * bypasses the cache.
 */
class CompanionLookups<P>(
    private val scope: CoroutineScope,
    private val catalog: suspend () -> BookCatalog<P>,
    private val choice: suspend () -> CompanionChoice?,
    private val chatFor: (CompanionChoice) -> CompanionChat,
    private val hints: suspend (CompanionChoice, AskingScope, List<Passage<P>>) -> List<RecapHint>,
    private val aside: suspend (suspend () -> CompanionAnswer<P>) -> CompanionAnswer<P>,
    private val log: (Throwable) -> Unit = {},
    private val detail: suspend () -> CompanionDetail = { CompanionDetail.NORMAL },
    private val instructions: suspend () -> String = { "" },
    private val report: (UsageEvent) -> Unit = {},
) {
    // The scope is kept without its read point: within a chapter, the
    // mentions the answer was seeded with stand for where it was asked.
    private data class CacheKey(
        val serverId: String,
        val model: String,
        val generation: Int,
        val scope: AskingScope,
        val name: String,
        val also: String?,
        val hints: List<RecapHint>,
        val mentions: List<String>,
        val detail: CompanionDetail,
        val instructions: String,
    )

    private class Cached<P>(val until: ReadPoint?, val answer: CompanionAnswer<P>)

    private val cache = object : LinkedHashMap<CacheKey, Cached<P>>(CACHE_LIMIT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, Cached<P>>): Boolean =
            size > CACHE_LIMIT
    }

    private val _panel = MutableStateFlow<CompanionPanel<P>?>(null)
    val panel: StateFlow<CompanionPanel<P>?> = _panel.asStateFlow()

    private var job: Job? = null

    /** Asks about [selection], selected at [place]; [translated] when the page showed a translation. */
    fun open(selection: String, place: P, translated: Boolean, note: NoteTarget<P>? = null) =
        start(selection, null, note) { it.scopeOf(place, translated) }

    /**
     * Asks about [selection] in chapters already placed, such as those
     * Codex froze when it opened, so both read the same book; a null
     * [asked] could not be placed.
     */
    fun openAt(selection: String, asked: AskingScope?, note: NoteTarget<P>? = null) = start(selection, asked, note) { asked }

    private fun start(
        selection: String,
        known: AskingScope?,
        note: NoteTarget<P>?,
        place: suspend (BookCatalog<P>) -> AskingScope?,
    ) {
        job?.cancel()
        val name = PassageText.name(selection)
        _panel.value = CompanionPanel(selection, name, known, CompanionView.Loading(CompanionView.Stage.READING), note = note)
        job = scope.launch {
            var titles = emptyList<String?>()
            val asked = try {
                val book = catalog()
                titles = List(book.map.chapterCount) { book.map.titleOf(it) }
                place(book)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log(e)
                show(CompanionView.Failed(CompanionFailure.UNREADABLE, FailureDetails.of(e)))
                return@launch
            }
            _panel.update { it?.copy(scope = asked, titles = titles) }
            when {
                asked == null -> show(CompanionView.Unplaced)
                !asked.hasEarlier -> show(CompanionView.FirstChapter)
                name == null -> show(CompanionView.NotAName)
                else -> ask(asked, name, null, useCache = true)
            }
        }
    }

    /** Asks again about what the panel holds, in the same chapters. */
    fun retry() = rerun(useCache = false)

    /**
     * A server or model was chosen: a panel waiting on setup asks now, and
     * one that failed asks again, as the reader may have switched model
     * after it did.
     */
    fun setUp() {
        val view = _panel.value?.view
        if (view == CompanionView.Setup || (view is CompanionView.Failed && view.failure != CompanionFailure.CANCELLED)) {
            rerun(useCache = true)
        }
    }

    /** Looks up [candidate] instead, afresh but in the same chapters. */
    fun choose(candidate: Candidate<P>) {
        val panel = _panel.value ?: return
        _panel.value = panel.copy(name = candidate.name, also = panel.also ?: panel.name)
        rerun(useCache = true)
    }

    private fun rerun(useCache: Boolean) {
        val panel = _panel.value ?: return
        val asked = panel.scope ?: return
        val name = panel.name ?: return
        if (!asked.hasEarlier) return
        job?.cancel()
        show(CompanionView.Loading(CompanionView.Stage.READING))
        job = scope.launch { ask(asked, name, panel.also, useCache) }
    }

    fun cancel() {
        if (_panel.value?.view !is CompanionView.Loading) return
        job?.cancel()
        show(CompanionView.Failed(CompanionFailure.CANCELLED))
    }

    fun close() {
        job?.cancel()
        _panel.value = null
    }

    private fun show(view: CompanionView<P>) {
        _panel.update { it?.copy(view = view) }
    }

    private suspend fun ask(asked: AskingScope, name: String, also: String?, useCache: Boolean) {
        // A server changed between choosing and asking is asked again
        // from the start, once, so no lookup mixes two of them.
        var started = false
        repeat(2) { attempt ->
            val chosen = choice()
            if (chosen == null) {
                if (started) report(UsageEvent.COMPANION_LOOKUP_SERVICE_FAILED)
                show(CompanionView.Setup)
                return
            }
            show(CompanionView.Loading(CompanionView.Stage.READING))
            val recorded = Recorded({ chatFor(chosen) }) {
                if (!started) {
                    started = true
                    report(UsageEvent.COMPANION_LOOKUP_STARTED)
                }
            }
            try {
                val book = catalog()
                val passages = book.passagesBefore(asked)
                if (asked.lo == 0 && passages.isEmpty()) {
                    show(CompanionView.FirstChapter)
                    return
                }
                val offered = hints(chosen, asked, passages)
                val length = detail()
                val preferences = instructions()
                val investigation = Investigation(recorded, asked, passages, chosen.limits.investigation, length, preferences)
                val key = CacheKey(
                    serverId = chosen.serverId,
                    model = chosen.model,
                    generation = chosen.generation,
                    scope = asked.copy(until = null),
                    name = PassageText.fold(name),
                    also = also?.let(PassageText::fold),
                    hints = offered,
                    mentions = investigation.mentions(name, also),
                    detail = length,
                    instructions = preferences,
                )
                // An answer from further on may rest on text not yet read
                // here, so only one from this point or earlier is reused.
                val cached = if (useCache) {
                    synchronized(cache) { cache[key] }?.takeIf { it.until.notAfter(asked.until) }?.answer
                } else {
                    null
                }
                val answer = cached ?: aside {
                    show(CompanionView.Loading(CompanionView.Stage.ASKING))
                    investigation.run(name, also, offered)
                }.also { fresh ->
                    if (cached == null && (fresh !is CompanionAnswer.Insufficient)) {
                        synchronized(cache) { cache[key] = Cached(asked.until, fresh) }
                    }
                }
                if (started) report(UsageEvent.COMPANION_LOOKUP_SUCCEEDED)
                show(
                    when (answer) {
                        is CompanionAnswer.Profile -> CompanionView.Profile(answer)
                        is CompanionAnswer.Term -> CompanionView.Term(answer)
                        is CompanionAnswer.Ambiguous -> CompanionView.Ambiguous(answer.candidates)
                        CompanionAnswer.Insufficient -> CompanionView.Insufficient
                    },
                )
                return
            } catch (e: CancellationException) {
                if (started) report(UsageEvent.COMPANION_LOOKUP_CANCELLED)
                throw e
            } catch (e: TranslationError.Changed) {
                if (attempt == 1) {
                    if (started) report(UsageEvent.COMPANION_LOOKUP_SERVICE_FAILED)
                    show(CompanionView.Failed(CompanionFailure.SERVER, FailureDetails.of(e, chosen, recorded.requests)))
                }
            } catch (e: TranslationError.NotSetUp) {
                if (started) report(UsageEvent.COMPANION_LOOKUP_SERVICE_FAILED)
                show(CompanionView.Setup)
                return
            } catch (e: Exception) {
                log(e)
                if (started) report(when (CompanionError.failureOf(e)) {
                    CompanionFailure.NETWORK, CompanionFailure.LOCAL_NETWORK -> UsageEvent.COMPANION_LOOKUP_NETWORK_FAILED
                    CompanionFailure.MALFORMED -> UsageEvent.COMPANION_LOOKUP_INVALID_RESPONSE
                    else -> UsageEvent.COMPANION_LOOKUP_SERVICE_FAILED
                })
                show(CompanionView.Failed(CompanionError.failureOf(e), FailureDetails.of(e, chosen, recorded.requests, recorded.last)))
                return
            }
        }
    }

    /** A chat that counts the requests it lets go and keeps its last reply, for [FailureDetails]. */
    private class Recorded(make: () -> CompanionChat, private val onRequest: () -> Unit) : CompanionChat {
        private val chat by lazy(make)

        @Volatile var requests = 0
            private set

        @Volatile var last: String? = null
            private set

        override suspend fun reply(messages: List<ChatMessage>, beforeRequest: () -> Unit): String {
            last = null
            return chat.reply(messages) {
                beforeRequest()
                requests++
                onRequest()
            }.also { last = it }
        }
    }

    private companion object {
        const val CACHE_LIMIT = 64
    }
}
