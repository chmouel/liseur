package com.chmouel.liseur.tts

import com.chmouel.liseur.insights.UsageEvent
import com.chmouel.liseur.insights.listeningUsage
import com.chmouel.liseur.container
import android.app.Application
import android.content.Intent
import com.chmouel.liseur.readaloud.ListeningCheckpoints
import com.chmouel.liseur.readaloud.ListeningPlayerState
import com.chmouel.liseur.readaloud.ListeningPresentation
import com.chmouel.liseur.readaloud.PlayerSize
import com.chmouel.liseur.readaloud.ReadAloudNotice
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.reader.OpenBookHandle
import com.chmouel.liseur.reader.SentenceTokenizer
import com.chmouel.liseur.translate.PageSentence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.readium.navigator.media.tts.TtsNavigator
import org.readium.navigator.media.tts.TtsNavigatorFactory
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Language
import org.readium.r2.shared.util.use

/** What a session speaks with: the voice's name, how many sentences to fetch at once, and the service. */
internal class SessionVoice(
    val name: String,
    val maxConcurrent: Int,
    val configurationIdentity: String = name,
    val stream: (suspend (String, DeviceFeed) -> SpeechAudio)? = null,
    val synthesizer: SpeechSynthesizer,
)

/**
 * A pause being put back that should play on once it has landed: the start
 * that puts it back asks for it, and only a landing on the very sentence
 * resumes. Anything the listener does first, a pause or a stop, takes it
 * back, so their wish wins over the put-back.
 */
internal class ResumeWhenLanded {
    private var wanted = false

    fun want() {
        wanted = true
    }

    fun drop() {
        wanted = false
    }

    /** Whether to resume after [landing], which also ends the wish. */
    fun take(landing: ReadAloudPlayback.Landing): Boolean {
        val resume = wanted && landing == ReadAloudPlayback.Landing.Sentence
        wanted = false
        return resume
    }
}

/**
 * One book being read aloud: the voice, the sentences fetched ahead of
 * it, and the hold on the open book that keeps the book open after the
 * reader has gone.
 *
 * While it plays it owns the saved place ([OpenBookHandle.claimForListening]):
 * it writes a local checkpoint every [checkpointMillis] and, when it
 * pauses or ends, the place heard with a sync, then hands the place back
 * to the reader. Everything runs on the main thread.
 */
@OptIn(ExperimentalReadiumApi::class, ExperimentalCoroutinesApi::class)
internal class ReadAloudSession(
    private val application: Application,
    override val handle: OpenBookHandle,
    /** Brings the reader back to this book, for the notification. */
    override val reader: Intent,
    voice: SessionVoice,
    /** The normalized tag of the language the book is read in, such as `fr-FR`. */
    language: String,
    /** How many sentences each request carries. */
    private val sentencesPerRequest: Int,
    excludedText: Set<String> = emptySet(),
    usageProperties: Map<String, String> = emptyMap(),
    /** How fast playback plays, read as it plays. */
    private val speed: StateFlow<Float>,
    private val timer: StateFlow<SleepTimer?>,
    private val checkpoints: ListeningCheckpoints,
    private val onNotice: (ReadAloudNotice) -> Unit,
    private val onEnded: (ReadAloudSession) -> Unit,
    private val onChapterEnded: () -> Unit,
    private val onCompleted: () -> Unit = {},
    /**
     * Told the place heard each time it pauses there, read in the book's
     * own words, and null once that pause no longer stands: playing on,
     * or stopping other than by [putAway].
     */
    private val onPaused: (ReadAloudSession, Locator?) -> Unit = { _, _ -> },
    private val checkpointMillis: Long = CHECKPOINT_MILLIS,
    /**
     * Read in translation: each sentence is translated, the way the page
     * translates it, before its audio is asked for, and the voice reads in
     * the translation's language. The session holds it until it ends.
     */
    val translation: SpeechTranslation? = null,
    presentation: ListeningPresentation = ListeningPresentation(),
    onResized: (PlayerSize) -> Unit = {},
    private val contextConfiguration: () -> SpeechContext.Configuration = { SpeechContext.Configuration.OFF },
) : NarrationSession {
    val player = ListeningPlayerState(presentation, onResized = onResized)
    override val players get() = playback.navigator.map { it?.asMedia3Player() }
    override fun stopAtChapterEnd(enabled: Boolean) = playback.stopAtChapterEnd(enabled)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    override val listeningMoves = ListeningMoves(scope)
    private val publication = handle.publication

    // Both the navigator and the prefetcher use this resource mapping for the session.
    private val spokenText = mutableMapOf<String, SpokenText?>()
    private val speechExclusions = SpeechExclusions(excludedText)
    private suspend fun speechKey(text: String, locator: Locator, tId: String?, cId: String?): SpeechKey {
        val href = locator.href.toString()
        if (!spokenText.containsKey(href)) {
            spokenText[href] = withContext(Dispatchers.IO) {
                publication.get(locator.href)?.use { resource ->
                    resource.read().getOrNull()?.decodeToString()?.let(::SpokenText)
                }
            }
        }
        val filter = spokenText[href]
        val located = if (filter == null) text else withContext(Dispatchers.IO) { filter.resolve(text, locator) }
        val speechText = if (translation == null) located else text
        val result = speechExclusions.apply(speechText)
        val silent = result.none { it.isLetterOrDigit() }
        return SpeechKey(
            text = result,
            place = if (tId != null || cId != null) SpeechKey.sentenceAt(text, locator) else null,
            translationIdentity = tId,
            contextIdentity = cId,
            silent = silent,
        )
    }
    private var currentVoice: SessionVoice = voice
    private val mutableTranslatedText = MutableStateFlow<Map<PageSentence, String>>(emptyMap())

    private val mutableChoice = MutableStateFlow(VoicePick(voice.name, language))

    /** The voice reading and the language it reads in. */
    val choice: StateFlow<VoicePick> = mutableChoice.asStateFlow()

    /** Chosen for the voice, which may be reading a translation rather than the book's text. */
    private val spoken: Language? get() = mutableChoice.value.language.takeIf { it.isNotBlank() }?.let(::Language)

    /**
     * What the book's text is cut into sentences in. Read in its own words,
     * the voice's language; read translated, the language translated from,
     * as the page cuts it, whatever voice reads the translation. Null leaves
     * it to the book.
     */
    private val textLanguage: Language?
        get() = if (translation != null) translation.source?.let(::Language) else spoken

    private val translatedSpeech = translation?.let { t ->
        TranslatedSpeech(
            translations = t.translations,
            sentences = if (sentencesPerRequest <= 1) {
                { listOf(it) }
            } else {
                { TranslatedSpeech.sentencesOf(it, textLanguage ?: publication.metadata.language) }
            },
            pieces = { TranslatedSpeech.piecesOf(it, Language(t.target)) },
        )
    }

    // The player can pace only the breaks between recordings. Translations
    // must match the page's sentence groups, including its short lines.
    private val minLength = if (translation == null && sentencesPerRequest == 1) 1 else BoundedSentenceTokenizer.MIN_LENGTH
    private val tokenizerFactory = BoundedSentenceTokenizer.factory(sentencesPerRequest, minLength)

    private val speechContext = SpeechContext(
        preceding = handle.preceding((textLanguage ?: publication.metadata.language)?.locale?.toLanguageTag(), minLength),
        bookFacts = handle.bookFacts,
        // The languages of the text read, whatever the voice reading it.
        sourceLanguage = if (translation != null) {
            translation.source ?: publication.metadata.language?.locale?.toLanguageTag()
        } else {
            (publication.metadata.language ?: textLanguage)?.locale?.toLanguageTag()
        },
        spokenLanguage = { translation?.target },
        configuration = contextConfiguration,
    )

    private val prepareTranslated: (suspend (SpeechKey, String?) -> List<String>)? = translatedSpeech?.let { ts ->
        { key, previous ->
            val pieces = ts.prepare(key, previous)
            key.place?.let { place ->
                val text = pieces.joinToString(" ")
                mutableTranslatedText.update { recent ->
                    val updated = (recent - place) + (place to text)
                    if (updated.size > 32) updated - updated.keys.first() else updated
                }
            }
            pieces
        }
    }

    val stats = if (com.chmouel.liseur.BuildConfig.DEBUG) NarrationStats() else null
    private val cache = SpeechCache(
        scope = scope,
        synthesize = { text, instructions -> voice.synthesizer.synthesize(text, instructions) },
        maxConcurrent = voice.maxConcurrent,
        prepare = prepareTranslated,
        configurationIdentity = voice.configurationIdentity,
        context = speechContext::resolve,
    ).also {
        it.stats = stats
        it.stream = voice.stream
    }

    private val prefetcher = UtterancePrefetcher<Locator>(
        scope,
        cache,
        { locator ->
            val settings = playback.navigator.value?.settings?.value
            val cutIn = textLanguage
            PublicationUtteranceCursor(
                publication,
                locator,
                tokenizerFactory,
                settings?.language ?: cutIn ?: publication.metadata.language,
                settings?.overrideContentLanguage ?: (cutIn != null),
            )
        },
        speed = { speed.value },
        keyOf = { u ->
            val tId = translation?.identity()
            val cId = speechContext.identity()
            if (u.locator != null) {
                speechKey(u.text, u.locator, tId, cId)
            } else {
                SpeechKey(u.text, translationIdentity = tId, contextIdentity = cId)
            }
        },
    )

    private val cover = scope.async(start = CoroutineStart.LAZY) { ReadAloudMetadata.writeCover(application, publication) }

    val playback: ReadAloudPlayback = ReadAloudPlayback(
        scope = scope,
        opener = { initial, observer, listener ->
            val voices = setOf(
                SpeechTtsEngine.Voice(
                    currentVoice.name,
                    spoken ?: publication.metadata.language ?: Language("en"),
                ),
            )
            val provider = SpeechTtsEngineProvider(scope, cache, {
                AudioTrackPcmOutput({ speed.value }).also {
                    it.stats = stats
                    it.boundary = prefetcher::boundaryMillis
                }
            }, voices, observer)
            TtsNavigatorFactory(
                application,
                publication,
                provider,
                tokenizerFactory,
                ReadAloudMetadata(cover.await()),
            )
                ?.createNavigator(listener, initial, SpeechTtsPreferences(textLanguage))
                ?.getOrNull()
        },
        prefetcher = prefetcher,
        anchored = translation != null,
        translationIdentity = { translation?.identity() },
        contextIdentity = speechContext::identity,
        keyBuilder = ::speechKey,
        onStopRequested = { stop() },
        onChapterEnded = {
            settle()
            onChapterEnded()
        },
    )

    private var generation: Long? = null
    private var spokenAt = System.currentTimeMillis()

    /** Counts the listener's moves, which a chapter skip still finding its chapter is checked against. */
    private var moves = 0L

    /** The chapter skip finding its chapter, while one is in flight */
    private var chapterJob: Job? = null
    private var checkpointJob: Job? = null
    private var ended = false

    /** Whether the pause being put back plays on once it lands. */
    private val resumeWhenLanded = ResumeWhenLanded()

    /** Where reading resumes once the session has ended, null while it runs. */
    var endedAt: Locator? = null
        private set

    // Where it was asked to start, which is where it resumes when it ends before a sentence was reached.
    private var startedFrom: Locator? = null

    private val usage = application.container.usageReporting.listeningUsage(
        UsageEvent.READ_ALOUD_STARTED, UsageEvent.READ_ALOUD_SESSION,
        usageProperties + mapOf("translated" to if (translation != null) "enabled" else "disabled",
            "skipped_words" to if (excludedText.isNotEmpty()) "enabled" else "disabled"),
        android.os.SystemClock::elapsedRealtime,
    )

    /** Whether the listener has it playing, even while the first sentence is on its way. */
    val playRequested: Boolean get() = playback.playRequested

    /** Emitted each time a request of this session begins to play, with the failures reported so far. */
    val played: SharedFlow<Int> get() = playback.played

    /** The failures this session reported so far. */
    val failureCount: Int get() = playback.failureCount

    private val location = playback.navigator.flatMapLatest { it?.location ?: emptyFlow() }
    private val playWhenReady = playback.navigator
        .flatMapLatest { it?.playback?.map { p -> p.playWhenReady } ?: flowOf(false) }
        .distinctUntilChanged()

    private val mutableStarting = MutableStateFlow(true)

    /** True until the first landing settles, so the reader can show it is on its way. */
    val starting: StateFlow<Boolean> = mutableStarting.asStateFlow()

    override val ui: StateFlow<ReadAloudUi> = combine(
        playWhenReady,
        combine(location, playback.audible) { at, audible ->
            audible ?: (at.utteranceLocator to at.utterance)
        }.distinctUntilChanged(),
        starting,
        playback.waiting,
        mutableTranslatedText,
    ) { playing, (utterance, utteranceText), starting, waiting, translatedPair ->
        val displayText = if (translation != null) {
            translatedPair[SpeechKey.sentenceAt(utteranceText, utterance)] ?: utteranceText
        } else {
            utteranceText
        }
        ReadAloudUi(
            bookId = handle.bookId,
            playing = playing,
            utterance = utterance,
            utteranceText = displayText,
            preparing = starting || (playing && waiting),
            translated = translation != null,
            chapters = publication.readingOrder.size > 1,
            player = player,
        )
    }
        .stateIn(
            scope,
            SharingStarted.Eagerly,
            ReadAloudUi(
                bookId = handle.bookId,
                playing = false,
                utterance = null,
                utteranceText = null,
                preparing = true,
                translated = translation != null,
                chapters = publication.readingOrder.size > 1,
                player = player,
            ),
        )

    init {
        prefetcher.timeLeft = {
            (timer.value as? SleepTimer.Timed)?.let {
                (it.endsAt - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0)
            } ?: Long.MAX_VALUE
        }
        prefetcher.allowed = { next ->
            timer.value != SleepTimer.EndOfChapter ||
                next.locator?.href == playback.navigator.value?.location?.value?.href
        }
        scope.launch {
            combine(playWhenReady, playback.waiting, playback.audiblePlayback) { requested, waiting, audible ->
                requested && !waiting && audible
            }.collect(usage::playing)
        }
        scope.launch { speed.collect { prefetcher.refill() } }
        scope.launch { timer.collect { prefetcher.refill() } }
        scope.launch {
            location.collect { spokenAt = System.currentTimeMillis() }
        }
        scope.launch {
            var wasPlaying = false
            playWhenReady.collect { playing ->
                if (playing) {
                    // Playing on within the same sentence moves no location.
                    spokenAt = System.currentTimeMillis()
                    listeningMoves.moved()
                    claim()
                    onPaused(this@ReadAloudSession, null)
                } else {
                    if (wasPlaying && !ended && playback.failure.value == null && !ui.value.preparing) {
                        listeningMoves.paused()
                    }
                    settle()
                }
                wasPlaying = playing
            }
        }
        scope.launch {
            playback.navigator.flatMapLatest { it?.playback ?: emptyFlow() }
                .collect {
                    if (it.state is TtsNavigator.State.Ended && !ended) {
                        if (usage.hasPlayed) onCompleted()
                        stop()
                    }
                }
        }
        scope.launch {
            playback.failure.filterNotNull().collect { failure ->
                onNotice(failure.error.notice())
                if (!failure.error.recoverable) stop()
            }
        }
    }

    /**
     * Plays from the sentence [selection] starts in, or waits there paused
     * without [play], taking the place only once it plays. [restoring] a
     * pause from before the app closed gives up unless it lands on the very
     * sentence. [resumeAfterRestore] plays that pause on once it has landed
     * on it, unless the listener has paused or stopped it by then.
     */
    fun start(
        selection: Locator,
        play: Boolean = true,
        restoring: Boolean = false,
        resumeAfterRestore: Boolean = false,
    ) {
        if (resumeAfterRestore) resumeWhenLanded.want() else resumeWhenLanded.drop()
        startedFrom = selection
        beginMove()
        if (play) claim()
        scope.launch {
            val sentences = SentenceTokenizer(textLanguage ?: publication.metadata.language)
            val target = SelectionTarget.of(selection, sentences)
            val landing = playback.start(
                locator = selection,
                target = target?.let { it::matchesClosely },
                looser = target?.let { it::matches },
                play = play,
            )
            mutableStarting.value = false
            val resume = resumeWhenLanded.take(landing)
            when (landing) {
                ReadAloudPlayback.Landing.Sentence -> if (resume) resume()
                ReadAloudPlayback.Landing.ElementStart -> if (restoring) stop() else onNotice(ReadAloudNotice.SelectionNotFound)
                // A pause put back that cannot play now is still there for the next opening.
                ReadAloudPlayback.Landing.Failed -> if (restoring) {
                    putAway()
                } else {
                    onNotice(ReadAloudNotice.Unavailable)
                    stop()
                }
            }
        }
    }

    /** Pauses; the place heard is queued and handed back before this returns. */
    override fun pause() {
        rewindCheck?.cancel()
        resumeWhenLanded.drop()
        if (playback.playRequested && playback.failure.value == null && !ui.value.preparing) listeningMoves.paused()
        playback.pause()
        settle()
    }

    private var rewindCheck: Job? = null

    override fun resume() {
        if (ended) return
        resumeWhenLanded.drop()
        rewindCheck?.cancel()
        val rewind = listeningMoves.shouldRewind() && playback.failure.value == null
        val move = ++moves
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val current = playback.navigator.value?.location?.value
            if (rewind && current != null) {
                val atStart = startsResource(current.utteranceLocator)
                if (ended) return@launch
                // A manual move supersedes the rewind, but the listener still asked to play.
                if (move == moves && atStart == false) playback.skipToPrevious()
            }
            rewindCheck = null
            listeningMoves.moved()
            claim()
            if (playback.resume() == ReadAloudPlayback.Landing.Failed) {
                onNotice(ReadAloudNotice.Unavailable)
                settle()
            }
        }
        rewindCheck = job
        job.start()
    }

    /**
     * Reads on in [voice], in [language], from the start of the current
     * sentence, dropping what the old voice fetched. Playing or paused,
     * the speed and the sleep timer stay as they were.
     */
    fun switchVoice(voice: SessionVoice, language: String = choice.value.language) {
        if (ended) return
        listeningMoves.clear()
        // Read translated, the book is cut in the language translated from, whatever the voice.
        val recut = language != choice.value.language && translation == null
        currentVoice = voice
        cache.stream = voice.stream
        mutableChoice.value = VoicePick(voice.name, language)
        cache.swap({ text, instructions -> voice.synthesizer.synthesize(text, instructions) }, voice.configurationIdentity)
        if (playback.navigator.value == null) return
        beginMove()
        scope.launch {
            if (playback.replay(recut) == ReadAloudPlayback.Landing.Failed) onNotice(ReadAloudNotice.Unavailable)
        }
    }

    /** Where the session currently stands, or where it was asked to start. */
    internal fun currentPlace(): Locator? = place() ?: startedFrom

    override fun skipForward() = skipSentence(forward = true)

    override fun skipBackward() = skipSentence(forward = false)

    private fun skipSentence(forward: Boolean) {
        if (ended) return
        val navigator = playback.navigator.value ?: return
        if (forward && !navigator.hasNextUtterance() || !forward && !navigator.hasPreviousUtterance()) return
        beginMove()
        offerReturn(UtteranceAnchor.of(navigator.location.value))
        if (forward) playback.skipToNext() else playback.skipToPrevious()
    }

    private fun offerReturn(origin: UtteranceAnchor) {
        listeningMoves.offer {
            val move = beginMove()
            scope.launch {
                val result = playback.returnTo(origin) { moves == move }
                if (moves == move && result == ReadAloudPlayback.Landing.Failed) {
                    onNotice(ReadAloudNotice.Unavailable)
                }
            }
        }
    }

    /**
     * Reads on from the next chapter, or starts this one again, which
     * becomes the one before once the voice is on its first sentence.
     * Playing or paused stays as it was; nothing happens at the last
     * chapter, or in a book of one.
     *
     * Finding the chapter to open suspends, so one skip runs at a time and
     * the taps made meanwhile are dropped: each lands on the chapter after
     * the one before it. A move made meanwhile drops this one, whose landing
     * then opens nothing.
     */
    override fun skipChapter(forward: Boolean) = jumpChapter { current ->
        val atStart = !forward && startsResource(current) == true
        ChapterTarget.of(publication.readingOrder, current.href, atStart, forward)
    }

    override fun selectChapter(index: Int) = jumpChapter(absolute = true) { publication.readingOrder.getOrNull(index) }

    private fun jumpChapter(absolute: Boolean = false, resolve: suspend (Locator) -> Link?) {
        if (ended || (!absolute && chapterJob?.isActive == true)) return
        val location = playback.navigator.value?.location?.value ?: return
        val move = beginMove()
        // Assigned before it starts, since the immediate main dispatcher could run it to the end first
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val target = resolve(location.utteranceLocator) ?: return@launch
            val start = publication.locatorFromLink(target) ?: return@launch
            if (move != moves) return@launch
            val landing = playback.start(start, play = playback.playRequested, stillWanted = { move == moves })
            if (move != moves) return@launch
            if (landing == ReadAloudPlayback.Landing.Failed) {
                onNotice(ReadAloudNotice.Unavailable)
            } else {
                offerReturn(UtteranceAnchor.of(location))
            }
        }
        chapterJob = job
        job.start()
    }

    /** Records a newer move, whose landing is the one that stands. */
    private fun beginMove(): Long {
        listeningMoves.moved()
        return ++moves
    }

    /**
     * Whether [utterance] is the first sentence of its resource. The
     * navigator only says whether a sentence comes before it anywhere in
     * the book, so the resource is walked from its start, cut as the
     * navigator cuts it.
     */
    private suspend fun startsResource(utterance: Locator): Boolean? {
        val settings = playback.navigator.value?.settings?.value
        val cutIn = textLanguage
        val first = try {
            PublicationUtteranceCursor(
                publication,
                utterance.copy(locations = Locator.Locations(), text = Locator.Text()),
                tokenizerFactory,
                settings?.language ?: cutIn ?: publication.metadata.language,
                settings?.overrideContentLanguage ?: (cutIn != null),
            ).nextLocated()?.second
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return null
        return first.href == utterance.href &&
            first.locations == utterance.locations &&
            first.text == utterance.text
    }

    /** Ends the session, saving the place heard if it still owns it. */
    override fun stop() {
        if (ended) return
        end()
        onPaused(this, null)
    }

    /** [stop], but for a book being forgotten: the heard place is not saved. */
    override fun stopWithoutSaving() {
        if (ended) return
        end(save = false)
        onPaused(this, null)
    }

    /** [stop], as the system puts the app away: a pause still stands for when it comes back. */
    override fun putAway() = end()

    private fun end(save: Boolean = true) {
        if (ended) return
        ended = true
        usage.close()
        resumeWhenLanded.drop()
        endedAt = place() ?: startedFrom
        if (save) {
            settle()
        } else {
            generation?.let { held ->
                // No save is coming; nothing may capture the old sentence either.
                handle.awaitingPageCapture = false
                handle.lastHeard = null
                handle.handBack(held)
            }
            generation = null
        }
        checkpointJob?.cancel()
        playback.close()
        scope.cancel()
        translation?.translations?.release()
        handle.release()
        onEnded(this)
    }

    private fun claim() {
        if (ended || generation?.let(handle::listeningHolds) == true) return
        generation = handle.claimForListening()
        checkpointJob?.cancel()
        checkpointJob = scope.launch {
            while (true) {
                delay(checkpointMillis)
                save(share = false)
            }
        }
    }

    /** Saves the place heard, with a sync, and gives the place back. */
    private fun settle() {
        val held = generation ?: return
        checkpointJob?.cancel()
        checkpointJob = null
        val heard = if (handle.listeningHolds(held)) save(share = true) else null
        handle.handBack(held)
        generation = null
        // Read translated, the place is only ever the sentence as the page shows it.
        if (heard != null && !ended && translation == null) onPaused(this, heard)
    }

    /** The place saved, or null when none was queued. */
    private fun save(share: Boolean): Locator? {
        val held = generation ?: return null
        val heard = place() ?: return null
        return heard.takeIf { checkpoints.save(handle, held, it, spokenAt, share) }
    }

    // The failed sentence was never heard, but it is where resuming starts.
    // Read translated, a sentence can wait long on its translation: the
    // place is the last one heard.
    private fun place(): Locator? = playback.failure.value?.anchor?.locator
        ?: playback.heard.value
        ?: playback.navigator.value?.location?.value?.utteranceLocator

    private fun SpeechTtsEngine.Error.notice(): ReadAloudNotice = when (this) {
        is SpeechTtsEngine.Error.InvalidKey -> ReadAloudNotice.InvalidKey
        is SpeechTtsEngine.Error.InvalidVoice -> ReadAloudNotice.InvalidVoice
        is SpeechTtsEngine.Error.TermsRequired -> ReadAloudNotice.TermsRequired
        is SpeechTtsEngine.Error.NoSpeech -> ReadAloudNotice.NoSpeech
        is SpeechTtsEngine.Error.RateLimited -> ReadAloudNotice.RateLimited
        is SpeechTtsEngine.Error.Network -> ReadAloudNotice.Network
        is SpeechTtsEngine.Error.Service, is SpeechTtsEngine.Error.InvalidResponse -> ReadAloudNotice.Service
        is SpeechTtsEngine.Error.Output -> ReadAloudNotice.Output
        is SpeechTtsEngine.Error.Translation -> ReadAloudNotice.TranslationFailed
        is SpeechTtsEngine.Error.Unplaced -> ReadAloudNotice.Unavailable
    }

    companion object {
        const val CHECKPOINT_MILLIS = 30_000L
    }
}
