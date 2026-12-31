package com.chmouel.liseur.tts

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.readium.navigator.media.tts.TtsEngine
import org.readium.navigator.media.tts.TtsNavigator
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url

@OptIn(ExperimentalReadiumApi::class)
typealias SpeechNavigator =
    TtsNavigator<SpeechTtsSettings, SpeechTtsPreferences, SpeechTtsEngine.Error, SpeechTtsEngine.Voice>

internal fun matchesSpeechRequestLocation(
    utterance: String,
    locator: Locator,
    text: String,
    previousPlace: Locator?,
    allowSamePlace: Boolean,
    skipFromPlace: Locator? = null,
): Boolean {
    if (utterance != text) return false
    return when {
        skipFromPlace != null -> !SpeechKey.sameLocation(text, locator, skipFromPlace)
        allowSamePlace || previousPlace == null -> true
        else -> !SpeechKey.sameLocation(text, locator, previousPlace)
    }
}

/** Opens a paused navigator at [initial], its engine reporting to [observer]. Null when the book cannot be read aloud. */
@OptIn(ExperimentalReadiumApi::class)
fun interface NavigatorOpener {
    suspend fun open(initial: Locator?, observer: SpeechObserver, listener: TtsNavigator.Listener): SpeechNavigator?
}

/**
 * The voice's place in the book and the moves that keep it from skipping
 * a sentence: playing from a given sentence, and picking up again at the
 * sentence that failed.
 *
 * Readium's player moves on to the next sentence after an engine error and
 * seeks only to whole elements, so landing on a sentence is done by opening
 * a fresh, paused navigator at the element and stepping through it
 * ([alignUtterance]). Runs on the main thread, like the navigator. One
 * landing runs at a time: another would replace its navigator under it.
 */
@OptIn(ExperimentalReadiumApi::class, ExperimentalCoroutinesApi::class)
class ReadAloudPlayback(
    private val scope: CoroutineScope,
    private val opener: NavigatorOpener,
    private val prefetcher: UtterancePrefetcher<Locator>? = null,
    private val prefetchEnabled: () -> Boolean = { true },
    private val onStopRequested: () -> Unit = {},
    private val onChapterEnded: () -> Unit = {},
    private val stepTimeoutMillis: Long = 2_000,
    private val distinctPlaceGraceMillis: Long = 500,
    /**
     * Read translated: each request is filed under the book's sentence the
     * navigator is on ([keyFor]), not its words alone, since the same words
     * translate differently in different places.
     */
    private val anchored: Boolean = false,
    private val translationIdentity: suspend () -> String? = { null },
    private val contextIdentity: suspend () -> String? = { null },
    private val keyBuilder: (suspend (String, Locator, String?, String?) -> SpeechKey)? = null,
) : SpeechObserver {

    /** A sentence that could not be spoken; [anchor] is where resuming starts. */
    data class Failure(val error: SpeechTtsEngine.Error, val anchor: UtteranceAnchor?)

    enum class Landing {
        /** On the sentence asked for. */
        Sentence,

        /** It was not found; playing from the start of its element. */
        ElementStart,

        /** No navigator could be opened, or the failed sentence could not be reached. */
        Failed,
    }

    private val mutableNavigator = MutableStateFlow<SpeechNavigator?>(null)

    /** The live navigator; it is replaced when the voice is re-placed, so follow this rather than keep one. */
    val navigator: StateFlow<SpeechNavigator?> = mutableNavigator.asStateFlow()

    private val mutableFailure = MutableStateFlow<Failure?>(null)
    val failure: StateFlow<Failure?> = mutableFailure.asStateFlow()

    private var failures = 0

    /** The failures reported so far, which [played] carries so its reader can tell a newer one. */
    val failureCount: Int get() = failures

    private val mutableAudiblePlayback = MutableStateFlow(false)
    val audiblePlayback: StateFlow<Boolean> = mutableAudiblePlayback.asStateFlow()

    private var playingRequest: TtsEngine.RequestId? = null
    private var delayedLocation: kotlinx.coroutines.Job? = null
    private var waitingFor: TtsEngine.RequestId? = null
    private val mutableWaiting = MutableStateFlow(false)

    /** Whether the live navigator's sentence is waiting for its audio. */
    val waiting: StateFlow<Boolean> = mutableWaiting.asStateFlow()

    private fun waitFor(requestId: TtsEngine.RequestId?) {
        waitingFor = requestId
        mutableWaiting.value = requestId != null
    }

    private val spoken = LinkedHashMap<TtsEngine.RequestId, String>()

    // Where each recent request is in the book, once told.
    private val places = HashMap<TtsEngine.RequestId, Locator>()
    private val skipOrigins = HashMap<TtsEngine.RequestId, Locator>()
    private var pendingSkipOrigin: Locator? = null

    internal val audible = MutableStateFlow<Pair<Locator, String>?>(null)
    private fun clearPosition() {
        audible.value = null
        mutableHeard.value = null
    }

    private val mutableHeard = MutableStateFlow<Locator?>(null)

    /**
     * The last sentence whose audio began to play or which completed silently. The navigator's place
     * moves on as soon as a sentence is asked for, which, waiting on a
     * translation or its audio, can be well before it is heard.
     */
    val heard: StateFlow<Locator?> = mutableHeard.asStateFlow()

    /** A reader stepped to this sentence while paused, so it is the place to save. */
    fun noteHeard(locator: Locator) {
        mutableHeard.value = locator
    }

    private val mutablePlayed = MutableSharedFlow<Int>(extraBufferCapacity = 1)

    /**
     * Emitted each time a request of the live navigator begins to play, with
     * [failureCount] as it stood: an emitted audio that a failure overtook
     * before it was read never played.
     */
    val played: SharedFlow<Int> = mutablePlayed.asSharedFlow()
    private var closed = false
    private var replacing = false

    /** Whether the listener wants it playing, before the first sentence sounds too. */
    var playRequested = false
        private set

    /** Skips so far, which tell the engine a stopped sentence is no longer the one to play on. */
    override var skips = 0
        private set
    private var chapterEndArmed = false
    private var chapterHref: Url? = null
    private val landing = Mutex()

    private val listener = object : TtsNavigator.Listener {
        override fun onStopRequested() = this@ReadAloudPlayback.onStopRequested()
    }

    init {
        prefetcher?.let { prefetcher ->
            scope.launch {
                mutableNavigator.flatMapLatest { it?.playback?.map { p -> p.playWhenReady } ?: emptyFlow() }
                    .distinctUntilChanged()
                    .collect { playing ->
                        if (!playing && mutableNavigator.value?.playback?.value?.playWhenReady != true) prefetcher.pause()
                    }
            }
        }
    }

    /**
     * Plays from [locator]: from the sentence [target] picks out in its
     * element, else the one [looser] picks out, or from the element start
     * when there is no target or neither is found within [maxSteps]
     * sentences. The element is the first one on screen, so the search may
     * cross a whole page of short sentences. Without [play] it lands there
     * paused.
     *
     * [stillWanted] is asked again right before a freshly opened navigator
     * would take the place, so a move the caller has since dropped opens
     * nothing and leaves the place the newer move made: it lands [Failed],
     * and the caller tells that from a real failure by its own record.
     */
    suspend fun start(
        locator: Locator,
        target: ((TtsNavigator.Location) -> Boolean)? = null,
        maxSteps: Int = START_STEPS,
        looser: ((TtsNavigator.Location) -> Boolean)? = null,
        play: Boolean = true,
        looserMaxSteps: Int = maxSteps,
        stillWanted: () -> Boolean = { true },
    ): Landing {
        playRequested = play
        return landing.withLock {
            val landed = land(
                locator.copy(text = Locator.Text()),
                target,
                maxSteps,
                looser = looser,
                looserMaxSteps = looserMaxSteps,
                stillWanted = stillWanted,
            )
            // Cleared only once this move is taken, so a dropped one leaves the
            // failure for the resume that dropped it to land back on
            if (landed != Landing.Failed) mutableFailure.value = null
            landed
        }
    }

    fun pause() {
        mutableAudiblePlayback.value = false
        playRequested = false
        delayedLocation?.cancel()
        prefetcher?.pause()
        mutableNavigator.value?.pause()
    }

    /** Pauses before leaving the current EPUB reading section, including with the screen off. */
    fun stopAtChapterEnd(enabled: Boolean) {
        chapterEndArmed = enabled
        chapterHref = if (enabled) mutableNavigator.value?.location?.value?.href else null
    }

    /**
     * Plays on; after a failure, from the sentence that failed. The wish to
     * play is recorded before waiting for a landing under way, so a pause
     * that comes in the meantime still wins.
     */
    suspend fun resume(): Landing {
        playRequested = true
        return landing.withLock { resumeLanded() }
    }

    private suspend fun resumeLanded(): Landing {
        val navigator = mutableNavigator.value ?: return Landing.Failed
        val failed = mutableFailure.value ?: run {
            if (playRequested) navigator.play()
            return Landing.Sentence
        }
        val anchor = failed.anchor ?: return Landing.Failed
        // The player has moved past the failed sentence, possibly not yet
        // visibly; a fresh navigator at its element is the only sure way back.
        val landed = land(anchor.elementLocator, anchor::isAt, Int.MAX_VALUE, fallbackToElement = false)
        if (landed == Landing.Sentence && playRequested) mutableFailure.value = null
        return landed
    }

    /**
     * Speaks the current sentence again from its start, or the one that
     * failed, on a fresh navigator, so a new voice is heard at once.
     * Playing or paused stays as it was.
     *
     * When [recut], finds the utterance containing the old sentence's start
     * even if the new tokenizer groups it with another sentence.
     */
    suspend fun replay(recut: Boolean = false): Landing = landing.withLock {
        val anchor = mutableFailure.value?.anchor
            ?: mutableNavigator.value?.location?.value?.let(UtteranceAnchor::of)
            ?: return@withLock Landing.Failed
        val matches = if (recut) anchor::startsIn else anchor::isAt
        val landed = land(anchor.elementLocator, matches, Int.MAX_VALUE, fallbackToElement = false)
        if (landed != Landing.Failed) mutableFailure.value = null
        landed
    }

    suspend fun returnTo(anchor: UtteranceAnchor, stillWanted: () -> Boolean): Landing = landing.withLock {
        val landed = land(
            anchor.elementLocator, anchor::isAt, Int.MAX_VALUE,
            fallbackToElement = false, stillWanted = stillWanted,
        )
        if (landed == Landing.Sentence) mutableFailure.value = null
        landed
    }

    /** The reader's own skips: playing on starts from where they lead, not from a failed sentence. */
    fun skipToNext() {
        mutableFailure.value = null
        clearPosition()
        prefetcher?.moved()
        skips++
        val navigator = mutableNavigator.value
        pendingSkipOrigin = navigator?.location?.value?.utteranceLocator
        navigator?.skipToNextUtterance()
        resumeAfterSkipIfNeeded(navigator)
    }

    fun skipToPrevious() {
        mutableFailure.value = null
        clearPosition()
        prefetcher?.moved()
        skips++
        val navigator = mutableNavigator.value
        pendingSkipOrigin = navigator?.location?.value?.utteranceLocator
        navigator?.skipToPreviousUtterance()
        resumeAfterSkipIfNeeded(navigator)
    }

    private fun resumeAfterSkipIfNeeded(navigator: SpeechNavigator?) {
        if (!playRequested || navigator == null || navigator.playback.value.playWhenReady) return
        scope.launch {
            landing.withLock {
                if (!closed && playRequested && mutableNavigator.value === navigator) navigator.play()
            }
        }
    }

    fun close() {
        closed = true
        playRequested = false
        delayedLocation?.cancel()
        prefetcher?.close()
        mutableNavigator.value?.close()
        mutableNavigator.value = null
        spoken.clear()
        places.clear()
        skipOrigins.clear()
        pendingSkipOrigin = null
        waitFor(null)
    }

    private suspend fun land(
        element: Locator,
        target: ((TtsNavigator.Location) -> Boolean)?,
        maxSteps: Int,
        fallbackToElement: Boolean = true,
        looser: ((TtsNavigator.Location) -> Boolean)? = null,
        looserMaxSteps: Int = maxSteps,
        stillWanted: () -> Boolean = { true },
    ): Landing {
        var fresh = replace(element, stillWanted) ?: return Landing.Failed
        suspend fun align(
            on: SpeechNavigator,
            matches: (TtsNavigator.Location) -> Boolean,
            steps: Int = maxSteps,
        ) = alignUtterance(
            location = on.location,
            hasNext = on::hasNextUtterance,
            skipToNext = on::skipToNextUtterance,
            matches = matches,
            inScope = {
                it.href == element.href &&
                    (fallbackToElement || it.utteranceLocator.locations == element.locations)
            },
            stillWanted = stillWanted,
            stepTimeoutMillis = stepTimeoutMillis,
            maxSteps = steps,
        )
        var found = target == null || align(fresh, target)
        if (!found && looser != null && !closed && mutableNavigator.value === fresh) {
            fresh = replace(element, stillWanted) ?: return Landing.Failed
            found = align(fresh, looser, looserMaxSteps)
        }
        if (closed || !stillWanted() || mutableNavigator.value !== fresh) return Landing.Failed
        if (!found && !fallbackToElement) return Landing.Failed
        val playing = if (found) fresh else replace(element, stillWanted) ?: return Landing.Failed
        if (playRequested) playing.play()
        return if (found) Landing.Sentence else Landing.ElementStart
    }

    private suspend fun replace(initial: Locator, stillWanted: () -> Boolean): SpeechNavigator? {
        if (closed || !stillWanted()) return null
        prefetcher?.suspend()
        replacing = true
        val fresh = try {
            opener.open(initial, this, listener)
        } finally {
            replacing = false
        } ?: run {
            resumePrefetching()
            return null
        }
        // Nothing can move between this answer and the install that follows
        if (closed || !stillWanted()) {
            fresh.close()
            // A dropped landing leaves the prefetcher suspended, and no other move restarts it
            if (!closed) resumePrefetching()
            return null
        }
        val previous = mutableNavigator.value
        spoken.clear()
        places.clear()
        skipOrigins.clear()
        pendingSkipOrigin = null
        waitFor(null)
        clearPosition()
        mutableNavigator.value = fresh
        // Armed for the end of the resource the new navigator opens in, which
        // a chapter skip has just changed.
        if (chapterEndArmed) chapterHref = initial.href
        previous?.close()
        return fresh
    }

    private fun resumePrefetching(requestId: TtsEngine.RequestId? = null) {
        val ahead = prefetcher ?: return
        val live = mutableNavigator.value ?: return
        if (closed || replacing || !live.playback.value.playWhenReady || !prefetchEnabled()) return
        val location = live.location.value
        val text = if (requestId == null) location.utterance else spoken[requestId] ?: return
        delayedLocation?.cancel()
        val at = requestId?.let { places[it] }
            ?: location.utteranceLocator.takeIf { location.utterance == text }
        if (at == null && requestId != null) {
            delayedLocation = scope.launch {
                val match = withTimeoutOrNull(stepTimeoutMillis) { live.location.first { it.utterance == text } }
                    ?: return@launch
                if (live === mutableNavigator.value && requestId == spoken.keys.lastOrNull() &&
                    !closed && !replacing && live.playback.value.playWhenReady && prefetchEnabled()
                ) {
                    places[requestId] = match.utteranceLocator
                    if (playingRequest == requestId) publishHeard(requestId)
                    ahead.resume()
                    ahead.onUtterance(text, match.utteranceLocator.text.before, match.utteranceLocator)
                }
            }
            return
        }
        if (at == null) return
        ahead.resume()
        ahead.onUtterance(text, at.text.before, at)
    }

    override fun onSpeak(requestId: TtsEngine.RequestId, text: String): Boolean {
        if (chapterEndArmed) {
            val href = mutableNavigator.value?.location?.value?.href
            if (chapterHref == null) {
                chapterHref = href
            } else if (href != chapterHref) {
                stopAtChapterEnd(false)
                pause()
                onChapterEnded()
                return false
            }
        }
        mutableAudiblePlayback.value = false
        playingRequest = null
        delayedLocation?.cancel()
        pendingSkipOrigin?.let { skipOrigins[requestId] = it }
        pendingSkipOrigin = null
        spoken[requestId] = text
        if (spoken.size > SPOKEN_KEPT) {
            val oldest = spoken.keys.first()
            spoken.remove(oldest)
            places.remove(oldest)
            skipOrigins.remove(oldest)
        }
        return true
    }

    override suspend fun keyFor(requestId: TtsEngine.RequestId, text: String): SpeechKey? =
        keyFor(requestId, text, reusingHeldAudio = false)

    override suspend fun keyFor(
        requestId: TtsEngine.RequestId,
        text: String,
        reusingHeldAudio: Boolean,
    ): SpeechKey? {
        val cId = contextIdentity()
        val navigator = mutableNavigator.value ?: return null
        if (requestId !in spoken) return null
        val skipFromPlace = skipOrigins.remove(requestId)
        val previousPlace = spoken.entries
            .takeWhile { it.key != requestId }
            .lastOrNull { (previousId, previousText) ->
                previousText == text && previousId in places
            }
            ?.let { places[it.key] }
        val distinct = skipFromPlace != null || (!reusingHeldAudio && previousPlace != null)
        // Readium publishes the sentence it asks for, possibly a moment after
        // asking, and until then may still show the same words at their last
        // place. Identical words in identical surroundings have no distinct
        // place to wait for, and file under the same key whichever is shown.
        val location = (if (distinct) withTimeoutOrNull(distinctPlaceGraceMillis) {
            navigator.location.first {
                matchesSpeechRequestLocation(
                    utterance = it.utterance,
                    locator = it.utteranceLocator,
                    text = text,
                    previousPlace = previousPlace,
                    allowSamePlace = reusingHeldAudio,
                    skipFromPlace = skipFromPlace,
                )
            }
        } else null) ?: withTimeoutOrNull(stepTimeoutMillis) {
            navigator.location.first { it.utterance == text }
        } ?: return if (anchored) null else SpeechKey(text, contextIdentity = cId)
        if (mutableNavigator.value !== navigator || requestId !in spoken) return null
        places[requestId] = location.utteranceLocator
        if (!anchored && cId == null && keyBuilder == null) return SpeechKey(text)
        val tId = if (anchored) translationIdentity() else null
        return keyBuilder?.invoke(text, location.utteranceLocator, tId, cId)
            ?: SpeechKey.at(text, location.utteranceLocator, tId, cId)
    }

    override suspend fun refreshKey(
        requestId: TtsEngine.RequestId,
        text: String,
        key: SpeechKey,
    ): SpeechKey {
        val tId = if (anchored) translationIdentity() else null
        val cId = contextIdentity()
        return if (anchored || cId != null || key.contextIdentity != null) {
            key.copy(translationIdentity = tId, contextIdentity = cId)
        } else {
            key
        }
    }

    override fun previousOf(requestId: TtsEngine.RequestId): String? {
        val place = places[requestId] ?: return null
        val ids = spoken.keys.toList()
        val before = ids.getOrNull(ids.indexOf(requestId) - 1) ?: return null
        val text = spoken[before] ?: return null
        val previous = places[before] ?: return null
        // Only the sentence straight before it: after a skip back, the last one asked is not.
        // Readium keeps 50 characters before a sentence, often fewer than the page needs to place one.
        val follows = SpeechKey.sentenceAt(spoken.getValue(requestId), place)
            .follows(SpeechKey.sentenceAt(text, previous), matched = BEFORE_MATCHED)
        return text.takeIf { follows }
    }

    override fun onPlaying(requestId: TtsEngine.RequestId) {
        if (requestId !in spoken) return
        mutableAudiblePlayback.value = true
        mutablePlayed.tryEmit(failures)
        playingRequest = requestId
        publishHeard(requestId)
    }

    private fun publishHeard(requestId: TtsEngine.RequestId) {
        val text = spoken[requestId] ?: return
        val at = places[requestId] ?: mutableNavigator.value?.location?.value
            ?.takeIf { it.utterance == text }?.utteranceLocator ?: return
        mutableHeard.value = at
        audible.value = at to text
    }

    override fun onSilentCompletion(requestId: TtsEngine.RequestId) {
        places[requestId]?.let(::noteHeard)
    }

    override fun onFailure(requestId: TtsEngine.RequestId, error: SpeechTtsEngine.Error) {
        // Only this navigator's requests; a closed one's are long gone.
        if (requestId !in spoken) return
        val navigator = mutableNavigator.value ?: return
        // Before the failure is reported, so a playing already on its way to a reader is not taken for this try.
        failures++
        // Readium publishes the new sentence before the engine is asked to
        // speak it, and the failure arrives after, so the place shown now is
        // the failed sentence. Should it still lag, the sentence shown is the
        // one before: replaying it repeats a sentence rather than skipping one.
        mutableFailure.value = Failure(error, UtteranceAnchor.of(navigator.location.value))
        pause()
    }

    override fun onWaiting(requestId: TtsEngine.RequestId, waiting: Boolean) {
        if (waiting) {
            // Only this navigator's requests, as for failures.
            if (requestId in spoken) {
                waitFor(requestId)
                // The engine has claimed the audible sentence. Speculation can now take a permit.
                resumePrefetching(requestId)
            }
        } else if (waitingFor == requestId) {
            waitFor(null)
        }
    }

    companion object {
        const val START_STEPS = 80
        private const val SPOKEN_KEPT = 8
        private const val BEFORE_MATCHED = 24
    }
}
