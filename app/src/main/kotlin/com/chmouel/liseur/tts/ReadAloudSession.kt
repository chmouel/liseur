package com.chmouel.liseur.tts

import android.app.Application
import android.content.Intent
import com.chmouel.liseur.readaloud.ListeningCheckpoints
import com.chmouel.liseur.readaloud.ReadAloudNotice
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.reader.OpenBookHandle
import com.chmouel.liseur.translate.PageSentence
import com.chmouel.liseur.translate.TranslationError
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.readium.navigator.media.tts.TtsNavigator
import org.readium.navigator.media.tts.TtsNavigatorFactory
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Language
import org.readium.r2.shared.util.use
import org.readium.r2.shared.util.tokenizer.DefaultTextContentTokenizer
import org.readium.r2.shared.util.tokenizer.TextUnit

/** What a session speaks with: the voice's name, how many sentences to fetch at once, and the service. */
internal class SessionVoice(val name: String, val maxConcurrent: Int, val configurationIdentity: String = name, val synthesizer: SpeechSynthesizer)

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
    val handle: OpenBookHandle,
    /** Brings the reader back to this book, for the notification. */
    val reader: Intent,
    voice: SessionVoice?,
    /** The normalized tag of the language the book is read in, such as `fr-FR`, or null in silent mode. */
    language: String?,
    /** How many sentences each request carries in voice mode. */
    private val sentencesPerRequest: Int,
    /** How fast voice playback plays, read as it plays. */
    private val speed: () -> Float,
    /** Silent Focus Reading pace in words per minute. */
    private val wpm: StateFlow<Int> = MutableStateFlow(FocusReadingSpeed.DEFAULT_WPM),
    /** Whether silent Focus Reading advances on its timer or waits for a manual skip. */
    private val autoAdvance: StateFlow<Boolean> = MutableStateFlow(false),
    focusReading: Boolean = false,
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
    private val contextConfiguration: () -> SpeechContext.Configuration = { SpeechContext.Configuration.OFF },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val publication = handle.publication

    // Both the navigator and the prefetcher use this resource mapping for the session.
    private val spokenText = mutableMapOf<String, SpokenText?>()
    private suspend fun speechKey(text: String, locator: Locator, tId: String?, cId: String?): SpeechKey {
        val href = locator.href.toString()
        val filter = if (currentVoice == null) null else {
            if (!spokenText.containsKey(href)) {
                spokenText[href] = withContext(Dispatchers.IO) {
                    publication.get(locator.href)?.use { resource ->
                        resource.read().getOrNull()?.decodeToString()?.let(::SpokenText)
                    }
                }
            }
            spokenText[href]
        }
        val result = if (filter == null) text else withContext(Dispatchers.IO) { filter.resolve(text, locator) }
        val silent = filter != null && result.none { it.isLetterOrDigit() }
        return SpeechKey(
            text = if (translation == null && !silent) result else text,
            place = if (tId != null || cId != null) SpeechKey.sentenceAt(text, locator) else null,
            translationIdentity = tId,
            contextIdentity = cId,
            silent = silent,
        )
    }
    private var currentVoice: SessionVoice? = voice
    var focusMode = focusReading
        private set
    private var modeGeneration = 0L
    private val mutableSilent = MutableStateFlow(voice == null)
    private val mutableTranslatedText = MutableStateFlow<Map<PageSentence, String>>(emptyMap())

    /** True when advancing silently by WPM timer with no voice attached. */
    val silent: StateFlow<Boolean> = mutableSilent.asStateFlow()

    private val mutableChoice = MutableStateFlow(
        voice?.let { VoicePick(it.name, language.orEmpty()) },
    )

    /** The voice reading and the language it reads in, or null in silent mode. */
    val choice: StateFlow<VoicePick?> = mutableChoice.asStateFlow()

    /** Chosen for voice playback; null in silent mode. */
    private val spoken: Language? get() = mutableChoice.value?.language?.takeIf { it.isNotBlank() }?.let(::Language)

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
            sourceSentenceRanges = { text ->
                DefaultTextContentTokenizer(TextUnit.Sentence, textLanguage ?: publication.metadata.language).tokenize(text)
            },
            targetSentenceRanges = { text ->
                DefaultTextContentTokenizer(TextUnit.Sentence, Language(t.target)).tokenize(text)
            },
        )
    }

    private val speechContext = SpeechContext(
        preceding = handle.preceding((textLanguage ?: publication.metadata.language)?.locale?.toLanguageTag()),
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
            val pieces = if (focusMode || currentVoice == null) {
                ts.prepareFocused(key, previous)
            } else {
                ts.prepare(key, previous)
            }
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

    private val initialSynthesizer = voice?.synthesizer
    private val cache = SpeechCache(
        scope = scope,
        synthesize = { text, instructions ->
            val synthesizer = checkNotNull(initialSynthesizer) { "No voice active in silent mode" }
            synthesizer.synthesize(text, instructions)
        },
        maxConcurrent = voice?.maxConcurrent ?: 1,
        prepare = prepareTranslated,
        configurationIdentity = voice?.configurationIdentity ?: SilentTtsEngine.SILENT_VOICE_ID,
        context = speechContext::resolve,
    )

    private val voiceTokenizerFactory = BoundedSentenceTokenizer.factory(sentencesPerRequest)
    private val silentTokenizerFactory = BoundedSentenceTokenizer.factory(sentencesPerRequest = 1, minLength = 0)
    private fun currentTokenizerFactory() =
        if (currentVoice == null || focusMode) silentTokenizerFactory else voiceTokenizerFactory

    private val prefetcher = UtterancePrefetcher<Locator>(
        scope,
        cache,
        { locator ->
            val settings = playback.navigator.value?.settings?.value
            val cutIn = textLanguage
            PublicationUtteranceCursor(
                publication,
                locator,
                currentTokenizerFactory(),
                settings?.language ?: cutIn ?: publication.metadata.language,
                settings?.overrideContentLanguage ?: (cutIn != null),
            )
        },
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
            val activeVoice = currentVoice
            val provider = if (activeVoice != null) {
                val voices = setOf(
                    SpeechTtsEngine.Voice(
                        activeVoice.name,
                        spoken ?: publication.metadata.language ?: Language("en"),
                    ),
                )
                SpeechTtsEngineProvider(scope, cache, { AudioTrackPcmOutput(speed) }, voices, observer)
            } else {
                SilentTtsEngineProvider(
                    scope = scope,
                    wpm = wpm,
                    autoAdvance = autoAdvance,
                    observer = observer,
                    prepare = prepareTranslated?.let { prep -> { key, prev -> prep(key, prev).joinToString(" ") } },
                )
            }
            TtsNavigatorFactory(
                application,
                publication,
                provider,
                currentTokenizerFactory(),
                ReadAloudMetadata(cover.await()),
            )
                ?.createNavigator(listener, initial, SpeechTtsPreferences(textLanguage))
                ?.getOrNull()?.also { if (activeVoice == null) it.disableSilentAudioFocus() }
        },
        prefetcher = prefetcher,
        prefetchEnabled = { currentVoice != null },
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

    val ui: StateFlow<ReadAloudUi> = combine(
        playWhenReady,
        location.map { it.utteranceLocator to it.utterance }.distinctUntilChanged(),
        starting,
        playback.waiting,
        combine(silent, mutableTranslatedText) { isSilent, translations -> isSilent to translations },
    ) { playing, (utterance, utteranceText), starting, waiting, (isSilent, translatedPair) ->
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
            silent = isSilent,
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
                silent = voice == null,
            ),
        )

    init {
        scope.launch {
            location.collect { spokenAt = System.currentTimeMillis() }
        }
        scope.launch {
            playWhenReady.collect { playing ->
                if (playing) {
                    // Playing on within the same sentence moves no location.
                    spokenAt = System.currentTimeMillis()
                    claim()
                    onPaused(this@ReadAloudSession, null)
                } else {
                    settle()
                }
            }
        }
        scope.launch {
            playback.navigator.flatMapLatest { it?.playback ?: emptyFlow() }
                .collect {
                    if (it.state is TtsNavigator.State.Ended && !ended) {
                        onCompleted()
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
        val startModeGeneration = modeGeneration
        scope.launch {
            val sentences = DefaultTextContentTokenizer(TextUnit.Sentence, textLanguage ?: publication.metadata.language)
            val target = SelectionTarget.of(selection, sentences)
            val landing = playback.start(
                locator = selection,
                target = target?.let { it::matchesClosely },
                looserMaxSteps = if (currentVoice == null || focusMode) Int.MAX_VALUE else ReadAloudPlayback.START_STEPS,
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
            if (!ended && landing != ReadAloudPlayback.Landing.Failed && modeGeneration != startModeGeneration) {
                if (replay(recut = true) == ReadAloudPlayback.Landing.Failed) {
                    onNotice(ReadAloudNotice.Unavailable)
                }
            }
        }
    }

    /** Pauses; the place heard is queued and handed back before this returns. */
    fun pause() {
        resumeWhenLanded.drop()
        playback.pause()
        settle()
    }

    fun resume() {
        if (ended) return
        resumeWhenLanded.drop()
        beginMove()
        claim()
        scope.launch {
            if (playback.resume() == ReadAloudPlayback.Landing.Failed) {
                onNotice(ReadAloudNotice.Unavailable)
                settle()
            }
        }
    }

    fun setFocusMode(enabled: Boolean) {
        if (focusMode == enabled) return
        focusMode = enabled
        if (currentVoice == null) return
        modeGeneration++
        if (playback.navigator.value == null) return
        beginMove()
        scope.launch {
            if (replay(recut = true) == ReadAloudPlayback.Landing.Failed) onNotice(ReadAloudNotice.Unavailable)
        }
    }

    /**
     * Reads on in [voice], in [language], from the start of the current
     * sentence, dropping what the old voice fetched. Also switches a silent
     * session into voice playback at the same sentence. Playing or paused,
     * the speed and the sleep timer stay as they were.
     */
    fun switchVoice(voice: SessionVoice, language: String = choice.value?.language.orEmpty()) {
        if (ended) return
        val wasSilent = currentVoice == null
        // Read translated, the book is cut in the language translated from, whatever the voice.
        val recut = wasSilent || focusMode || (language != choice.value?.language && translation == null)
        currentVoice = voice
        modeGeneration++
        mutableChoice.value = VoicePick(voice.name, language)
        mutableSilent.value = false
        cache.swap({ text, instructions -> voice.synthesizer.synthesize(text, instructions) }, voice.configurationIdentity)
        // Still starting: start() will replay with the new mode once the initial landing finishes.
        if (playback.navigator.value == null) return
        beginMove()
        scope.launch {
            if (replay(recut) == ReadAloudPlayback.Landing.Failed) onNotice(ReadAloudNotice.Unavailable)
        }
    }

    /**
     * Switches from voice synthesis to silent WPM progression at the current
     * sentence, keeping play/pause state and reading position.
     */
    fun switchToSilent() {
        if (ended || currentVoice == null) return
        currentVoice = null
        modeGeneration++
        mutableChoice.value = null
        mutableSilent.value = true
        prefetcher.suspend()
        if (playback.navigator.value == null) return
        beginMove()
        scope.launch {
            if (replay(recut = true) == ReadAloudPlayback.Landing.Failed) onNotice(ReadAloudNotice.Unavailable)
        }
    }

    private suspend fun replay(recut: Boolean): ReadAloudPlayback.Landing {
        val landing = playback.replay(recut)
        if (recut && landing != ReadAloudPlayback.Landing.Failed && !playback.playRequested) {
            playback.navigator.value?.location?.value?.let { prepareFocusedTranslation(it, previous = null) }
        }
        return landing
    }

    /** Where the session currently stands, or where it was asked to start. */
    internal fun currentPlace(): Locator? = place() ?: startedFrom

    fun skipForward() {
        skip(forward = true)
    }

    fun skipBackward() {
        skip(forward = false)
    }

    private fun skip(forward: Boolean) {
        val navigator = playback.navigator.value
        val before = navigator?.location?.value
        val prepareWhilePaused = (currentVoice == null || focusMode) && !playback.playRequested
        val move = beginMove()
        if (forward) playback.skipToNext() else playback.skipToPrevious()
        if (!prepareWhilePaused || navigator == null || before == null) return

        scope.launch {
            val next = withTimeoutOrNull(PAUSED_STEP_WAIT_MS) {
                navigator.location.first { it != before }
            } ?: return@launch
            if (move != moves || ended) return@launch
            savePausedStep(next)
            prepareFocusedTranslation(next, if (forward) before.utterance else null)
        }
    }

    private fun savePausedStep(location: TtsNavigator.Location) {
        playback.noteHeard(location.utteranceLocator)
        spokenAt = System.currentTimeMillis()
        claim()
        settle()
    }

    private suspend fun prepareFocusedTranslation(location: TtsNavigator.Location, previous: String?) {
        val translation = translation ?: return
        if (currentVoice != null && !focusMode) return
        try {
            val key = SpeechKey.at(
                location.utterance,
                location.utteranceLocator,
                translation.identity(),
                speechContext.identity(),
            )
            prepareTranslated?.invoke(key, previous)
        } catch (e: CancellationException) {
            throw e
        } catch (_: TranslationError) {
            onNotice(ReadAloudNotice.TranslationFailed)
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
    fun skipChapter(forward: Boolean) {
        if (ended || chapterJob?.isActive == true) return
        val location = playback.navigator.value?.location?.value ?: return
        val move = beginMove()
        // Assigned before it starts, since the immediate main dispatcher could run it to the end first
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val atStart = !forward && startsResource(location.utteranceLocator)
                val target = ChapterTarget.of(publication.readingOrder, location.utteranceLocator.href, atStart, forward)
                    ?: return@launch
                val start = publication.locatorFromLink(target) ?: return@launch
                if (move != moves) return@launch
                val landing = playback.start(start, play = playback.playRequested, stillWanted = { move == moves })
                if (move != moves) return@launch
                if (landing == ReadAloudPlayback.Landing.Failed) {
                    onNotice(ReadAloudNotice.Unavailable)
                } else if (!playback.playRequested && (currentVoice == null || focusMode)) {
                    playback.navigator.value?.location?.value?.let {
                        savePausedStep(it)
                        prepareFocusedTranslation(it, previous = null)
                    }
                }
            } finally {
                chapterJob = null
            }
        }
        chapterJob = job
        job.start()
    }

    /** Records a newer move, whose landing is the one that stands. */
    private fun beginMove(): Long = ++moves

    /**
     * Whether [utterance] is the first sentence of its resource. The
     * navigator only says whether a sentence comes before it anywhere in
     * the book, so the resource is walked from its start, cut as the
     * navigator cuts it.
     */
    private suspend fun startsResource(utterance: Locator): Boolean {
        val settings = playback.navigator.value?.settings?.value
        val cutIn = textLanguage
        val first = try {
            PublicationUtteranceCursor(
                publication,
                utterance.copy(locations = Locator.Locations(), text = Locator.Text()),
                currentTokenizerFactory(),
                settings?.language ?: cutIn ?: publication.metadata.language,
                settings?.overrideContentLanguage ?: (cutIn != null),
            ).nextLocated()?.second
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return false
        return first.href == utterance.href &&
            first.locations == utterance.locations &&
            first.text == utterance.text
    }

    /** Ends the session, saving the place heard if it still owns it. */
    fun stop() {
        if (ended) return
        end()
        onPaused(this, null)
    }

    /** [stop], as the system puts the app away: a pause still stands for when it comes back. */
    fun putAway() = end()

    private fun end() {
        if (ended) return
        ended = true
        resumeWhenLanded.drop()
        endedAt = place() ?: startedFrom
        settle()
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
    // place is the last one heard, never one only asked for.
    private fun place(): Locator? = playback.failure.value?.anchor?.locator
        ?: playback.heard.value?.takeIf { translation != null }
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
        private const val PAUSED_STEP_WAIT_MS = 5_000L
    }
}
