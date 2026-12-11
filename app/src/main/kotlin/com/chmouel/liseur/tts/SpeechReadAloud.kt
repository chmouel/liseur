package com.chmouel.liseur.tts

import android.app.Application
import android.content.Intent
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.data.settings.AppSettingsRepository
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.data.settings.ServerList
import com.chmouel.liseur.data.settings.ServerSettings
import com.chmouel.liseur.providers.ServerConnections
import com.chmouel.liseur.providers.ServiceAccounts
import com.chmouel.liseur.providers.ServicesScreen
import com.chmouel.liseur.data.settings.VoicePreference
import com.chmouel.liseur.readaloud.ListeningCheckpoints
import com.chmouel.liseur.readaloud.PausedListening
import com.chmouel.liseur.readaloud.PausedReadAloud
import com.chmouel.liseur.readaloud.ReadAloudBookNotice
import com.chmouel.liseur.readaloud.ReadAloudFeature
import com.chmouel.liseur.readaloud.ReadAloudNotice
import com.chmouel.liseur.readaloud.ReadAloudProblem
import com.chmouel.liseur.readaloud.ReadAloudProblems
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.readaloud.resumesPausedSession
import com.chmouel.liseur.reader.OpenBookHandle
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import org.readium.r2.shared.publication.Locator

/**
 * Reading aloud, one book at a time, with the voice of the chosen
 * [SpeechService], among those the build offers.
 *
 * Holds the session in progress and keeps [ReadAloudService] running for
 * it, so playback carries on with the reader gone and the screen off.
 * Changing the service, a server or a key ends the session; a new voice is heard
 * at once, from the start of the sentence being read, a new speed at
 * once, and a new server or model from the next session. Main thread only.
 *
 * @param connections The servers and keys of the Services page.
 * @param accounts The build's own accounts on that page, such as Gemini.
 * @param offered The services offered, given the control they have over
 *   the session; device speech is the default when offered.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class SpeechReadAloud(
    private val application: Application,
    private val settings: AppSettingsRepository,
    private val checkpoints: ListeningCheckpoints,
    private val connections: ServerConnections,
    private val accounts: ServiceAccounts,
    private val bookPreferences: com.chmouel.liseur.data.db.BookAiPreferencesDao? = null,
    private val paused: PausedListening? = null,
    private val beginOutcome: () -> (ReadAloudNotice?) -> Unit = { {} },
    offered: (SessionControl) -> List<SpeechService>,
) : ReadAloudFeature {

    private val scope = MainScope()
    private val mutableCurrent = MutableStateFlow<ReadAloudSession?>(null)

    /** The session in progress, for the service. */
    val current: StateFlow<ReadAloudSession?> = mutableCurrent.asStateFlow()

    private var startingJob: Job? = null
    private var audioSwitchJob: Job? = null
    private var startingBookId: String? = null
    private var startingToken: Any? = null

    private val mutableStarting = MutableStateFlow<String?>(null)

    override val starting: StateFlow<String?> = mutableStarting.asStateFlow()

    override val isAvailable = true

    private val control = object : SessionControl {
        override fun stop() = stopForSettings()
        override suspend fun switchVoice() = this@SpeechReadAloud.switchVoice()
        override fun sessionLanguage(service: SpeechService): String? =
            reading()?.takeIf { it.service == service }?.session?.choice?.value?.language
    }

    /** The session in progress, with the service it reads with (null when silent), the language its book declares and whose address or key it holds. */
    private class Reading(val session: ReadAloudSession, val service: SpeechService?, val book: BookLanguage, val owner: String?)

    private var reading: Reading? = null

    private fun reading(): Reading? = reading?.takeIf { it.session === mutableCurrent.value }

    /** The voice and language the session reads [bookId] with, which the settings may no longer hold. */
    fun sessionChoice(bookId: String): Flow<VoicePick?> = mutableCurrent.flatMapLatest { session ->
        if (session?.handle?.bookId == bookId) session.choice else flowOf(null)
    }

    private val mutablePending = MutableStateFlow<PendingChoice?>(null)

    /** A book waiting for the reader to pick the language or voice it is read in; nothing is spoken until then. */
    val pendingChoice: StateFlow<PendingChoice?> = mutablePending.asStateFlow()

    val services: List<SpeechService> = offered(control)
    private val providerIds: List<String> = services.map { it.id }

    init {
        require(services.isNotEmpty()) { "Read aloud needs a speech service" }
        // A session, a start and a preview hold the address and key they began with.
        connections.addListener(::connectionChanging)
    }

    /** Whose address or key the start in progress reads with: [UNKNOWN] until its settings are read. */
    private var startingOwner: Any? = null

    /** The previews playing, by whose address or key each reads with, [UNKNOWN] until known. */
    private val previews = mutableMapOf<Job, Any?>()

    private fun connectionChanging(owner: String) {
        if (startingOwner === UNKNOWN || startingOwner == owner) {
            restartWanted(startingBookId)
            startingJob?.cancel()
        }
        audioSwitchJob?.cancel()
        reading()?.takeIf { it.owner == owner }?.session?.let {
            restartWanted(it.handle.bookId)
            it.stop()
        }
        previews.filterValues { it === UNKNOWN || it == owner }.keys.forEach { it.cancel() }
        onProblemEvent(ReadAloudProblems.Event.SettingsChanged)
    }

    /**
     * The stored choice, or the default for none, one this build does not
     * offer, or a server no longer listed.
     */
    private fun serviceOf(s: AppSettings): SpeechService {
        val saved = s.readAloudProvider.takeUnless {
            it == ServerSettings.SERVER_PROVIDER && s.readAloudServerConnection == null
        }
        return services.first { it.id == speechProviderId(providerIds, saved) }
    }

    /** The servers listed on the Services page. */
    val servers: Flow<ServerList> = connections.servers

    /** The listed server read aloud uses, when it uses one. */
    val selectedServer: Flow<String?> = settings.settings.map { s ->
        s.readAloudServerConnection?.id?.takeIf { serviceOf(s).id == ServerSettings.SERVER_PROVIDER }
    }.distinctUntilChanged()

    /** Reads with the listed server [id], ending a session read with anything else. */
    fun selectServer(id: String) {
        services.filterIsInstance<OpenAiSpeechService>().firstOrNull()?.commitServer(id)
    }

    val service: Flow<SpeechService> = settings.settings.map(::serviceOf).distinctUntilChanged()

    private val currentSettings: StateFlow<AppSettings> = settings.settings
        .stateIn(scope, SharingStarted.Eagerly, AppSettings())

    private fun contextConfiguration(s: AppSettings = currentSettings.value): SpeechContext.Configuration {
        val service = serviceOf(s)
        return SpeechContext.Configuration(
            enabled = s.readAloudContext && service.supportsContext(s),
            size = s.translationContext,
            template = s.translationBookContext,
        )
    }

    init {
        // A choice asked of one service means nothing to another.
        scope.launch {
            service.collect { chosen ->
                val pending = mutablePending.value
                if (pending != null && pending.service != chosen) {
                    restartWanted(pending.bookId)
                    startingJob?.cancel()
                    audioSwitchJob?.cancel()
                }
            }
        }
        scope.launch {
            // Only what reaches the request matters: an inactive context's size or template changes nothing.
            settings.settings
                .map { contextConfiguration(it).identity }
                .distinctUntilChanged()
                .drop(1)
                .collect { switchVoice() }
        }
        scope.launch {
            mutableCurrent.flatMapLatest { s ->
                s?.played?.map { failedWhenPlayed -> s to failedWhenPlayed } ?: emptyFlow()
            }.collect { (session, failedWhenPlayed) ->
                mutableProblem.value = ReadAloudProblems.playingNow(
                    mutableProblem.value,
                    session.handle.bookId,
                    failedWhenPlayed,
                    session.failureCount,
                )
            }
        }
    }

    override val configured: StateFlow<Boolean> =
        service.flatMapLatest { it.configured }.stateIn(scope, SharingStarted.Eagerly, false)

    /** The service the last session read with, for naming it in a notice. */
    @StringRes
    var noticeLabel: Int = services.first().label
        private set

    /** What names that service in a notice better than its label, such as a server's host; null for the label. */
    var noticeHost: String? = null
        private set

    override val session: StateFlow<ReadAloudUi?> =
        mutableCurrent.flatMapLatest { it?.ui ?: flowOf(null) }
            .stateIn(scope, SharingStarted.Eagerly, null)

    private val mutableProblem = MutableStateFlow<ReadAloudProblem?>(null)
    override val problem: StateFlow<ReadAloudProblem?> = mutableProblem.asStateFlow()

    private val mutableNotices = MutableSharedFlow<ReadAloudBookNotice>(extraBufferCapacity = 8)
    override val notices: SharedFlow<ReadAloudBookNotice> = mutableNotices.asSharedFlow()

    override val focusMode: StateFlow<Boolean> = settings.settings
        .map { it.readAloudFocusMode }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, false)

    override fun setFocusMode(enabled: Boolean) {
        val session = mutableCurrent.value
        if (!enabled && session?.silent?.value == true) stop() else session?.setFocusMode(enabled)
        scope.launch { settings.setReadAloudFocusMode(enabled) }
    }

    /** Silent Focus Reading pace in words per minute, one of [FocusReadingSpeed.STEPS]. */
    val focusWpm: StateFlow<Int> = settings.settings
        .map { FocusReadingSpeed.of(it.focusReadingWpm) }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, FocusReadingSpeed.DEFAULT_WPM)

    val focusAutoAdvance: StateFlow<Boolean> = settings.settings
        .map { it.focusReadingAutoAdvance }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, false)

    suspend fun setFocusWpm(wpm: Int) = settings.setFocusReadingWpm(FocusReadingSpeed.of(wpm))

    fun setFocusAutoAdvance(enabled: Boolean) {
        scope.launch { settings.setFocusReadingAutoAdvance(enabled) }
    }

    private fun onProblemEvent(event: ReadAloudProblems.Event) {
        mutableProblem.value = ReadAloudProblems.next(mutableProblem.value, event)
    }

    private fun reportNotice(bookId: String, notice: ReadAloudNotice, report: (ReadAloudNotice?) -> Unit = {}) {
        if (notice != ReadAloudNotice.SelectionNotFound) runCatching { report(notice) }
        onProblemEvent(ReadAloudProblems.Event.Notice(bookId, notice))
        if (notice == ReadAloudNotice.SelectionNotFound) {
            mutableNotices.tryEmit(ReadAloudBookNotice(bookId, notice))
        }
    }

    override fun dismissProblem(bookId: String?) {
        onProblemEvent(ReadAloudProblems.Event.Dismissed(bookId))
    }

    override fun readerClosed(bookId: String) {
        val current = mutableProblem.value ?: return
        if (current.bookId == bookId && !current.recoverable) {
            onProblemEvent(ReadAloudProblems.Event.Dismissed(bookId))
        }
    }

    override fun translation(bookId: String): SpeechTranslation? =
        mutableCurrent.value?.takeIf { it.handle.bookId == bookId }?.translation?.takeIf { it.translations.open }

    override fun start(handle: OpenBookHandle, selection: Locator, reader: Intent, translation: SpeechTranslation?) =
        start(handle, selection, reader, translation, restoring = null)

    override fun startSilent(handle: OpenBookHandle, selection: Locator, reader: Intent, translation: SpeechTranslation?) {
        stop()
        paused?.forget()
        onProblemEvent(ReadAloudProblems.Event.Started(handle.bookId))
        if (!handle.acquire()) {
            translation?.translations?.release()
            return
        }
        val book = if (translation != null) {
            SpeechLanguage.normalize(translation.target)?.let(BookLanguage::Known) ?: BookLanguage.Missing
        } else {
            SpeechLanguage.ofBook(handle.publication.metadata.languages)
        }
        val session = ReadAloudSession(
            application = application,
            handle = handle,
            reader = reader,
            voice = null,
            language = null,
            sentencesPerRequest = currentSettings.value.readAloudSentencesPerRequest,
            speed = { speed.value },
            wpm = focusWpm,
            autoAdvance = focusAutoAdvance,
            focusReading = true,
            checkpoints = checkpoints,
            onNotice = { reportNotice(handle.bookId, it) },
            onEnded = { ended -> if (mutableCurrent.value === ended) mutableCurrent.value = null },
            onChapterEnded = { setSleepTimer(null) },
            onPaused = ::pausedAt,
            translation = translation,
            contextConfiguration = ::contextConfiguration,
        )
        reading = Reading(session, service = null, book = book, owner = null)
        mutableCurrent.value = session
        session.start(selection, play = true)
    }

    override fun setAudioEnabled(enabled: Boolean) {
        audioSwitchJob?.cancel()
        val currentReading = reading() ?: return
        val session = currentReading.session
        if (!enabled) {
            if (session.silent.value) return
            if (mutablePending.value?.bookId == session.handle.bookId) {
                mutablePending.value = null
            }
            reading = Reading(session, service = null, book = currentReading.book, owner = null)
            paused?.forget(session.handle.bookId)
            session.switchToSilent()
            return
        }
        if (!session.silent.value) return
        audioSwitchJob = scope.launch {
            val s = settings.settings.first()
            val service = serviceOf(s)
            noticeLabel = service.label
            noticeHost = service.noticeName(s)
            val book = currentReading.book
            val catalogue = service.catalogue(s) ?: run {
                notSetUp(session.handle.bookId)
                return@launch
            }
            val pick = when (val resolved = VoiceResolver.resolve(book, catalogue, s.voicePreferences)) {
                is VoiceResolution.Resolved -> resolved.pick
                is VoiceResolution.NeedsChoice -> ask(PendingChoice(session.handle.bookId, service, book, resolved.reason))
            }
            val current = settings.settings.first()
            if (serviceOf(current) != service) return@launch
            val owner = service.owner(current)
            val voice = service.directedVoice(
                current,
                pick.voice,
                bookPreferences?.get(session.handle.bookId)?.narrationDirection.orEmpty(),
            ) ?: run {
                notSetUp(session.handle.bookId)
                return@launch
            }
            if (reading()?.session !== session) return@launch
            reading = Reading(session, service = service, book = book, owner = owner)
            try {
                startService()
            } catch (_: RuntimeException) {
                reading = Reading(session, service = null, book = book, owner = null)
                reportNotice(session.handle.bookId, ReadAloudNotice.Output)
                return@launch
            }
            session.switchVoice(voice, pick.language)
        }
    }

    override fun restorePaused(
        handle: OpenBookHandle,
        record: PausedReadAloud,
        selection: Locator,
        reader: Intent,
        resumeAfterRestore: Boolean,
    ) {
        if (mutableCurrent.value != null || startingJob?.isActive == true) return
        start(handle, selection, reader, translation = null, restoring = record, resumeAfterRestore = resumeAfterRestore)
    }

    override fun resumeIfPaused(bookId: String): Boolean {
        if (!resumesPausedSession(session.value, bookId)) return false
        resume()
        return true
    }

    private fun start(
        handle: OpenBookHandle,
        selection: Locator,
        reader: Intent,
        translation: SpeechTranslation?,
        restoring: PausedReadAloud?,
        resumeAfterRestore: Boolean = false,
    ) {
        val report = beginOutcome()
        val again = if (restoring == null) carried?.takeIf { it.bookId == handle.bookId }.also { carried = null } else null
        stop()
        // Reading anything else from here on: the pause left before is over.
        if (restoring == null) {
            paused?.forget()
            onProblemEvent(ReadAloudProblems.Event.Started(handle.bookId))
        }
        val startToken = Any()
        startingToken = startToken
        startingBookId = handle.bookId
        mutableStarting.value = handle.bookId
        startingRequest = StartRequest(handle, selection, translation)
        startingOwner = UNKNOWN
        // The translation's hold is this start's until a session takes it,
        // given back however the start ends, even cancelled before it ran.
        var translationHeld = translation != null
        startingJob = scope.launch {
            // Taken here rather than before launching: a start cancelled
            // before it runs never reaches the finally that gives it back.
            if (!handle.acquire()) return@launch
            var held = true
            try {
                val s = settings.settings.first()
                val service = serviceOf(s)
                startingOwner = service.owner(s)
                noticeLabel = service.label
                noticeHost = service.noticeName(s)
                // Read translated, the voice reads the translation's language.
                val book = if (translation != null) {
                    SpeechLanguage.normalize(translation.target)?.let(BookLanguage::Known) ?: BookLanguage.Missing
                } else {
                    SpeechLanguage.ofBook(handle.publication.metadata.languages)
                }
                val catalogue = service.catalogue(s) ?: return@launch notSetUp(handle.bookId, quietly = restoring != null, report = report)
                val kept = restoring?.let { r -> VoicePick(r.voice, r.language).takeIf { catalogue.voices.any { it.id == r.voice } } }
                val pick = again?.pick ?: kept ?: when (val resolved = VoiceResolver.resolve(book, catalogue, s.voicePreferences)) {
                    is VoiceResolution.Resolved -> resolved.pick
                    is VoiceResolution.NeedsChoice -> {
                        // Nobody asked to listen yet: a pause put back never asks for a voice.
                        if (restoring != null) return@launch
                        ask(PendingChoice(handle.bookId, service, book, resolved.reason))
                    }
                }
                val current = settings.settings.first()
                val owner = service.owner(current)
                startingOwner = owner
                val voice = service.directedVoice(current, pick.voice, bookPreferences?.get(handle.bookId)?.narrationDirection.orEmpty()) ?: return@launch notSetUp(handle.bookId, quietly = restoring != null, report = report)
                // A move saved while this was on its way wins over the pause put back.
                if (restoring != null && paused?.stillStands(restoring) != true) return@launch
                val session = ReadAloudSession(
                    application = application,
                    handle = handle,
                    reader = reader,
                    voice = voice,
                    language = pick.language,
                    sentencesPerRequest = current.readAloudSentencesPerRequest,
                    speed = { speed.value },
                    wpm = focusWpm,
                    autoAdvance = focusAutoAdvance,
                    focusReading = current.readAloudFocusMode,
                    checkpoints = checkpoints,
                    onNotice = { reportNotice(handle.bookId, it, report) },
                    onEnded = { ended -> if (mutableCurrent.value === ended) mutableCurrent.value = null },
                    onChapterEnded = { setSleepTimer(null) },
                    onCompleted = { runCatching { report(null) } },
                    onPaused = ::pausedAt,
                    translation = translation,
                    contextConfiguration = ::contextConfiguration,
                )
                held = false
                translationHeld = false
                reading = Reading(session, service, book, owner)
                mutableCurrent.value = session
                again?.timer
                    ?.takeIf { it !is SleepTimer.Timed || it.endsAt > SystemClock.elapsedRealtime() }
                    ?.let(::applySleepTimer)
                // The reads above suspend, so the reader may have left the
                // foreground and Android may refuse the start.
                try {
                    startService()
                } catch (e: RuntimeException) {
                    if (restoring != null) {
                        session.putAway()
                        return@launch
                    }
                    session.stop()
                    reportNotice(handle.bookId, ReadAloudNotice.Output, report)
                    return@launch
                }
                // A sleep timer that ran out while the settings were open leaves it paused.
                val slept = (again?.timer as? SleepTimer.Timed)?.let { it.endsAt <= SystemClock.elapsedRealtime() } == true
                session.start(
                    selection,
                    play = restoring == null && (again?.play ?: true) && !slept,
                    restoring = restoring != null,
                    resumeAfterRestore = resumeAfterRestore,
                )
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (held) handle.release()
                if (startingToken === startToken) {
                    startingToken = null
                    startingBookId = null
                    mutableStarting.value = null
                    startingRequest = null
                    startingOwner = null
                }
            }
        }.also { job ->
            job.invokeOnCompletion {
                if (translationHeld) {
                    translationHeld = false
                    translation?.translations?.release()
                }
            }
        }
    }

    /** What the start in progress was asked to read, for [holdForRestart]. */
    private class StartRequest(val handle: OpenBookHandle, val selection: Locator, val translation: SpeechTranslation?)

    private var startingRequest: StartRequest? = null

    /** What a restart from the voice sheet hands the next [start] of its book. */
    private class Carried(val bookId: String, val pick: VoicePick, val play: Boolean, val timer: SleepTimer?)

    private var carried: Carried? = null

    private var heldRestart: ReadAloudRestart? = null

    /** A voice sheet holding [bookId] reads on once a voice is applied: the settings ended its reading. */
    private fun restartWanted(bookId: String?) {
        heldRestart?.takeIf { it.held && it.bookId == bookId }?.wanted = true
    }

    /**
     * Holds [bookId]'s book and translation while the voice sheet opens the
     * settings, with how it was playing: changing the service, server or
     * key there ends the session, and applying a voice afterwards reads on
     * where it stopped through the reader's [start]. Null when the book is
     * neither being read nor waiting for a choice.
     */
    fun holdForRestart(bookId: String, start: (Locator, SpeechTranslation?) -> Unit): ReadAloudRestart? {
        val reading = reading()?.takeIf { it.session.handle.bookId == bookId }
        val pending = mutablePending.value?.takeIf { it.bookId == bookId }
        val request = startingRequest?.takeIf { pending != null && it.handle.bookId == bookId }
        val handle = reading?.session?.handle ?: request?.handle ?: return null
        val translation = reading?.session?.translation ?: request?.translation
        if (!handle.acquire()) return null
        if (translation != null && !translation.translations.acquire()) {
            handle.release()
            return null
        }
        val session = reading?.session
        return ReadAloudRestart(
            bookId = bookId,
            handle = handle,
            translation = translation,
            book = reading?.book ?: pending!!.book,
            language = session?.choice?.value?.language,
            place = if (session != null) session::endedAt else ({ request!!.selection }),
            // Taken now, before a preview in the settings pauses the book.
            play = session?.playRequested ?: true,
            timer = sleepTimer.value.takeIf { session != null },
            start = start,
        ).also { heldRestart = it }
    }

    override fun pause() {
        mutableCurrent.value?.pause()
    }

    override fun pauseForBackground(bookId: String) {
        val session = mutableCurrent.value ?: return
        if (session.handle.bookId == bookId && (session.silent.value || session.focusMode)) session.pause()
    }

    private fun pausedAt(session: ReadAloudSession, heard: Locator?) {
        val paused = paused ?: return
        val bookId = session.handle.bookId
        if (heard == null) return paused.forget(bookId)
        val choice = session.choice.value ?: return
        paused.paused(bookId, heard.toJSON().toString(), choice.voice, choice.language)
    }

    /** Ends the session as the app is put away, leaving a pause to come back to. */
    fun putAway() {
        mutableCurrent.value?.putAway()
    }

    private val mutableSleepTimer = MutableStateFlow<SleepTimer?>(null)

    /** When reading aloud pauses by itself, or null for never. */
    val sleepTimer: StateFlow<SleepTimer?> = mutableSleepTimer.asStateFlow()

    private var sleeping: Job? = null

    init {
        // The timer belongs to the session it was set in.
        scope.launch { mutableCurrent.collect { if (it == null) setSleepTimer(null) } }
    }

    /** Pauses reading aloud in [minutes], or never when null. */
    fun setSleepTimer(minutes: Int?) {
        applySleepTimer(minutes?.let { SleepTimer.starting(it, SystemClock.elapsedRealtime()) })
    }

    fun setSleepTimerToChapterEnd() = applySleepTimer(SleepTimer.EndOfChapter)

    private fun applySleepTimer(timer: SleepTimer?) {
        sleeping?.cancel()
        mutableSleepTimer.value = timer
        mutableCurrent.value?.playback?.stopAtChapterEnd(timer == SleepTimer.EndOfChapter)
        if (timer !is SleepTimer.Timed) return
        sleeping = scope.launch {
            // Measured on the clock that counts deep sleep, which a delay alone does not.
            while (true) {
                val left = timer.endsAt - SystemClock.elapsedRealtime()
                if (left <= 0) break
                delay(left.coerceAtMost(SLEEP_CHECK_MS))
            }
            mutableSleepTimer.value = null
            pause()
        }
    }

    override fun resume() {
        val session = mutableCurrent.value ?: return
        // The service may have been destroyed under a paused voice session.
        if (!session.silent.value) startService()
        session.resume()
    }

    // Called from the reader, so in the foreground; the service turns
    // foreground itself once the voice plays.
    private fun startService() {
        application.startService(Intent(application, ReadAloudService::class.java))
    }

    override fun stop() {
        startingJob?.cancel()
        audioSwitchJob?.cancel()
        setSleepTimer(null)
        // The wait for the voice ends with the tap, not whenever the cancelled
        // start gets to run its finally.
        mutableStarting.value = null
        mutableCurrent.value?.stop()
    }

    /** [stop], because a setting changed what reading needs. */
    private fun stopForSettings() {
        audioSwitchJob?.cancel()
        if (mutableCurrent.value?.silent?.value == true && startingJob?.isActive != true) {
            onProblemEvent(ReadAloudProblems.Event.SettingsChanged)
            return
        }
        restartWanted(startingBookId)
        restartWanted(mutableCurrent.value?.handle?.bookId)
        stop()
        onProblemEvent(ReadAloudProblems.Event.SettingsChanged)
    }

    override fun skipForward() {
        mutableCurrent.value?.skipForward()
    }

    override fun skipBackward() {
        mutableCurrent.value?.skipBackward()
    }

    override fun skipChapter(forward: Boolean) {
        mutableCurrent.value?.skipChapter(forward)
    }

    private fun notSetUp(bookId: String, quietly: Boolean = false, report: (ReadAloudNotice?) -> Unit = {}) {
        if (quietly) return
        reportNotice(bookId, ReadAloudNotice.NotSetUp, report)
    }

    /** Waits for the reader to answer [pending]; cancelling the start takes the question away. */
    private suspend fun ask(pending: PendingChoice): VoicePick {
        mutablePending.value = pending
        try {
            return pending.answer.await()
        } finally {
            mutablePending.compareAndSet(pending, null)
        }
    }

    /** Gives up starting [bookId] while its language or voice is being asked, leaving its place as it was. */
    override fun cancelChoice(bookId: String) {
        if (startingBookId == bookId) startingJob?.cancel()
        if (mutablePending.value?.bookId == bookId) audioSwitchJob?.cancel()
    }

    /**
     * What the voice sheet offers for [bookId]: the service's voices, the
     * languages to pick among, and what is picked now. Null when the
     * service is not set up.
     */
    suspend fun voiceSheet(bookId: String, restart: ReadAloudRestart? = null): VoiceSheet? {
        val s = settings.settings.first()
        val pending = mutablePending.value?.takeIf { it.bookId == bookId }
        val reading = reading()?.takeIf { it.session.handle.bookId == bookId }
        // Only a book that stopped while the settings were open reads on from the hold.
        val resuming = restart?.takeIf { pending == null && reading == null && it.bookId == bookId && it.held && it.wanted }
        val service = pending?.service ?: reading?.service ?: serviceOf(s)
        val book = pending?.book ?: reading?.book ?: resuming?.book ?: BookLanguage.Missing
        val catalogue = service.catalogue(s) ?: return null
        val preferences = s.voicePreferences.filter(catalogue.scope::owns)
        val choice = reading?.session?.choice?.value
        val deviceLanguage = SpeechLanguage.normalize(Locale.getDefault().toLanguageTag())
        val languages = VoiceResolver.languages(
            catalogue,
            preferences,
            book,
            choice?.language ?: resuming?.language,
            deviceLanguage,
        )
        // Nothing read yet, as when the sheet answers a problem: the device's language, which is what an unread book is most likely in.
        val language = choice?.language ?: resuming?.language ?: (book as? BookLanguage.Known)?.tag
            ?: (book as? BookLanguage.Ambiguous)?.tags?.firstOrNull()
            ?: deviceLanguage
        val reason = pending?.reason ?: if (catalogue.failed && catalogue.voices.isEmpty()) ChoiceReason.CatalogueFailed else null
        return VoiceSheet(
            bookId = bookId,
            service = service,
            catalogue = catalogue,
            preferences = preferences,
            book = book,
            languages = languages,
            language = language?.let(SpeechLanguage::primary),
            choice = choice,
            reason = reason,
            pending = pending,
            session = reading?.session,
            narrationDirection = bookPreferences?.get(bookId)?.narrationDirection.orEmpty(),
            restart = resuming,
        )
    }

    /**
     * Reads [sheet]'s book in [voice] for [language], a primary language,
     * and remembers it for that language. A book waiting to start starts
     * with it; one being read reads on in it from the start of the
     * sentence, playing or paused as it was; one that stopped while the
     * settings were open starts again where it stopped, in this
     * service. False when the service, its
     * server or its model changed since the sheet was shown, so nothing was
     * saved and the sheet must be shown again.
     */
    suspend fun applyVoice(sheet: VoiceSheet, language: String, voice: String, narrationDirection: String = sheet.narrationDirection): Boolean {
        if (sheet.restart != null && serviceOf(settings.settings.first()) != sheet.service) return false
        if (!sheet.service.remember(sheet.catalogue.scope, language, voice)) return false
        val direction = narrationDirection.takeIf { sheet.service.supportsNarrationDirection } ?: sheet.narrationDirection
        val directionChanged = direction != sheet.narrationDirection
        if (directionChanged) bookPreferences?.setNarration(sheet.bookId, direction)
        onProblemEvent(ReadAloudProblems.Event.SettingsChanged)
        val tag = sheet.choice?.language?.takeIf { SpeechLanguage.primary(it) == language }
            ?: VoiceResolver.sessionTag(language, sheet.book, sheet.catalogue.voices.firstOrNull { it.id == voice })
        val pick = VoicePick(voice, tag)
        val pending = sheet.pending
        if (pending != null) {
            pending.answer.complete(pick)
            return true
        }
        val restart = sheet.restart
        if (restart != null) {
            val place = restart.place()
            if (place == null || !restart.take()) {
                restart.release()
                return true
            }
            // The reader's start, which may refuse while it settles a
            // BookOrbit place, takes the translation; the reader keeps the book open.
            carried = Carried(restart.bookId, pick, restart.play, restart.timer)
            try {
                restart.start(place, restart.translation)
            } finally {
                carried = null
                restart.handle.release()
            }
            return true
        }
        val currentReading = reading()?.takeIf {
            it.session === sheet.session && (it.service == null || it.service == sheet.service)
        } ?: return true
        val currentSettings = settings.settings.first()
        val service = currentReading.service ?: sheet.service
        if (serviceOf(currentSettings) != service) return false
        if (currentReading.session.choice.value == pick && !directionChanged && currentReading.service != null) return true
        val switch = ++switches
        val chosen = service.directedVoice(currentSettings, voice, direction) ?: return true
        if (reading() !== currentReading || switches != switch) return true
        val activeReading = if (currentReading.service == null) {
            val attached = Reading(currentReading.session, service, currentReading.book, service.owner(currentSettings))
            reading = attached
            try {
                startService()
            } catch (_: RuntimeException) {
                reading = Reading(currentReading.session, service = null, book = currentReading.book, owner = null)
                reportNotice(currentReading.session.handle.bookId, ReadAloudNotice.Output)
                return true
            }
            attached
        } else {
            currentReading
        }
        if (reading() === activeReading && switches == switch) activeReading.session.switchVoice(chosen, tag)
        return true
    }

    /**
     * Says [sample] with the chosen service, in [voice] or the one chosen,
     * pausing the book being read. Fails with a [SpeechError], with
     * [IllegalStateException] when the service is not set up, or with the
     * output's own exception when the device cannot play it. Cancelling
     * silences it.
     */
    suspend fun preview(sample: String, voice: String? = null): Result<Unit> {
        pause()
        val job = currentCoroutineContext().job
        previews[job] = UNKNOWN
        try {
            val s = settings.settings.first()
            val service = serviceOf(s)
            previews[job] = service.owner(s)
            val chosen = service.voice(s, voice)
                ?: return Result.failure(IllegalStateException("Read aloud is not set up"))
            val output = AudioTrackPcmOutput({ speed.value })
            return try {
                output.play(chosen.synthesizer.synthesize(sample).pcm)
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // AudioTrack throws its own exceptions besides ours.
                Result.failure(e)
            } finally {
                output.release()
            }
        } finally {
            previews.remove(job)
        }
    }

    /** Switches service, ending a session read with another. */
    suspend fun setService(service: SpeechService) {
        if (serviceOf(settings.settings.first()) != service) stopForSettings()
        settings.setReadAloudProvider(service.id)
    }

    /** Bumped by every voice change, so a slow one never undoes a later one. */
    private var switches = 0

    /**
     * Has the session read on in the voice now saved for its language,
     * staying in that language; nothing changes when the service has none
     * for it.
     */
    private suspend fun switchVoice() {
        onProblemEvent(ReadAloudProblems.Event.SettingsChanged)
        val reading = reading() ?: return
        val service = reading.service ?: return
        val language = reading.session.choice.value?.language ?: return
        val switch = ++switches
        val s = settings.settings.first()
        if (serviceOf(s) != service) return
        val catalogue = service.catalogue(s) ?: return
        val name = VoiceResolver.voiceFor(language, catalogue, s.voicePreferences) ?: return
        val voice = service.directedVoice(s, name, bookPreferences?.get(reading.session.handle.bookId)?.narrationDirection.orEmpty()) ?: return
        // The service may have changed, and the session with it, while the voices were listed.
        if (reading() === reading && switches == switch) reading.session.switchVoice(voice)
    }

    /** How fast reading aloud plays, one of [ReadAloudSpeed.STEPS]. */
    val speed: StateFlow<Float> = settings.settings.map { ReadAloudSpeed.of(it.readAloudSpeed) }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, 1f)

    suspend fun setSpeed(speed: Float) = settings.setReadAloudSpeed(ReadAloudSpeed.of(speed))

    /** How many sentences each request carries, within [AppSettings.SENTENCES_PER_REQUEST]. */
    val sentencesPerRequest: Flow<Int> = settings.settings
        .map { it.readAloudSentencesPerRequest }
        .distinctUntilChanged()

    /** Saves [count]; a session already playing keeps cutting text as it started. */
    suspend fun setSentencesPerRequest(count: Int) = settings.setReadAloudSentencesPerRequest(count)

    /** Whether read aloud sends book facts and earlier sentences to supported speech services. */
    val contextEnabled: Flow<Boolean> = settings.settings.map { it.readAloudContext }.distinctUntilChanged()

    /** Whether the selected speech service and model accept non-spoken context. */
    val contextSupported: Flow<Boolean> = settings.settings
        .map { s -> serviceOf(s).supportsContext(s) }
        .distinctUntilChanged()

    /** How much earlier text goes with each sentence when context is enabled. */
    val contextSize: Flow<com.chmouel.liseur.data.settings.TranslationContextSize> = settings.settings
        .map { it.translationContext }
        .distinctUntilChanged()

    /** The book-details template shared with translation. */
    val bookContext: Flow<String?> = settings.settings
        .map { it.translationBookContext }
        .distinctUntilChanged()

    suspend fun setContextEnabled(enabled: Boolean) = settings.setReadAloudContext(enabled)

    suspend fun setContextSize(size: com.chmouel.liseur.data.settings.TranslationContextSize) =
        settings.setTranslationContext(size)

    suspend fun setBookContext(template: String?) = settings.setTranslationBookContext(template)

    @Composable
    override fun SettingsEntry(onClick: () -> Unit) = ReadAloudSettingsEntry(this, onClick)

    @Composable
    override fun SettingsScreen(onBack: () -> Unit) = ReadAloudSettingsScreen(this, onBack)

    @Composable
    override fun VoiceSheet(bookId: String, start: (Locator, SpeechTranslation?) -> Unit, onDismiss: () -> Unit) =
        ReadAloudVoiceSheet(this, bookId, pending = null, start = start, onDismiss = onDismiss, standalone = true)

    /** The Services page, opened from read aloud's own settings. */
    @Composable
    fun ServicesPage(onBack: () -> Unit) = ServicesScreen(connections, accounts, onBack)

    @Composable
    override fun Player(
        bookId: String,
        theme: ReaderTheme,
        controls: Boolean,
        away: Boolean,
        onReturnToVoice: () -> Unit,
        onReadFromHere: (() -> Unit)?,
        modifier: Modifier,
        start: (Locator, SpeechTranslation?) -> Unit,
    ) = ReadAloudPlayer(this, bookId, theme, controls, away, onReturnToVoice, onReadFromHere, modifier, start)
}

private const val SLEEP_CHECK_MS = 30_000L

// Whose address or key a start or preview reads with, before its settings are read.
private val UNKNOWN = Any()

internal const val DEVICE_SPEECH_PROVIDER_ID = "device"

/** A saved choice wins; otherwise prefer on-device speech over network services. */
internal fun speechProviderId(available: List<String>, saved: String?): String {
    require(available.isNotEmpty()) { "Read aloud needs a speech service" }
    return saved?.takeIf(available::contains)
        ?: DEVICE_SPEECH_PROVIDER_ID.takeIf(available::contains)
        ?: available.first()
}

/**
 * A start waiting for the reader to say which language [bookId] is read in,
 * or with which voice, and why it could not be decided alone.
 */
internal class PendingChoice(
    val bookId: String,
    val service: SpeechService,
    val book: BookLanguage,
    val reason: ChoiceReason,
) {
    val answer = CompletableDeferred<VoicePick>()
}

/** What the voice sheet shows: see [SpeechReadAloud.voiceSheet]. */
internal class VoiceSheet(
    val bookId: String,
    val service: SpeechService,
    val catalogue: VoiceCatalogue,
    /** The voices remembered in the catalogue's scope. */
    val preferences: List<VoicePreference>,
    val book: BookLanguage,
    /** Primary languages, the book's and the session's first. */
    val languages: List<String>,
    /** The primary language picked to begin with, or null when there is none to suggest. */
    val language: String?,
    /** What the session reads with now, if there is one. */
    val choice: VoicePick?,
    val reason: ChoiceReason?,
    val pending: PendingChoice?,
    val session: ReadAloudSession?,
    val narrationDirection: String = "",
    /** The hold to read on with, when the book stopped while the settings were open. */
    val restart: ReadAloudRestart? = null,
)

/**
 * A hold on a book read aloud, with what starting it again needs: see
 * [SpeechReadAloud.holdForRestart]. Main thread only.
 */
internal class ReadAloudRestart(
    val bookId: String,
    val handle: OpenBookHandle,
    val translation: SpeechTranslation?,
    val book: BookLanguage,
    /** The language the session read in, if there was one. */
    val language: String?,
    /** Where reading starts again. */
    val place: () -> Locator?,
    /** Whether it starts again playing rather than paused. */
    val play: Boolean,
    val timer: SleepTimer?,
    /** The reader's own start. */
    val start: (Locator, SpeechTranslation?) -> Unit,
) {
    var held = true
        private set

    /** Set when the settings ended the reading; any other end leaves it stopped. */
    var wanted = false

    /** Hands the holds over to whoever starts reading; false when already given back. */
    fun take(): Boolean {
        if (!held) return false
        held = false
        return true
    }

    fun release() {
        if (!held) return
        held = false
        translation?.translations?.release()
        handle.release()
    }
}
