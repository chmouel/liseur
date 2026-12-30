package com.chmouel.liseur.readaloud

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.reader.OpenBookHandle
import com.chmouel.liseur.tts.SpeechTranslation
import com.chmouel.liseur.ui.windowHeight
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.readium.r2.shared.publication.Locator

internal val READ_ALOUD_SCRUBBER_MIN_HEIGHT = 680.dp

/** What the reader shows of the book being read aloud. */
data class ReadAloudUi(
    val bookId: String,
    /** Whether the voice is meant to be speaking: false once paused or failed. */
    val playing: Boolean,
    /** The sentence being read, for highlighting and following the voice. */
    val utterance: Locator?,
    /** The text of [utterance], as segmented by the navigator. */
    val utteranceText: String? = null,
    /** Waiting for the voice: the first sentence, or a translation or audio that has not arrived yet. */
    val preparing: Boolean = false,
    /** Read in translation: the voice says the translated page, and the page stays translated. */
    val translated: Boolean = false,
    /** Whether the book is split into several resources, so a chapter skip has somewhere to go. */
    val chapters: Boolean = false,
    val audiobook: com.chmouel.liseur.audiobook.AudioPlayback? = null,
    val player: ListeningPlayerState? = null,
    /** Only while the recording's timing matches the playing track. */
    val transcript: com.chmouel.liseur.audiobook.Timeline? = null,
) {
    val canRecap: Boolean get() = if (audiobook != null) transcript != null else utterance != null
}

/**
 * Whether Continue listening can play [bookId] on: the session in progress
 * must be that book's, and the listener must have paused it, so one still
 * landing, waiting for a voice or playing is left alone.
 */
internal fun resumesPausedSession(session: ReadAloudUi?, bookId: String): Boolean =
    session?.bookId == bookId && !session.playing && !session.preparing

/** Something the reader should tell the listener about, once. */
enum class ReadAloudNotice {
    /** The speech service could not be reached; paused on the sentence that failed. */
    Network,

    /** The key's quota is used up; paused on the sentence that failed. */
    RateLimited,

    /** The speech service failed or answered without audio; paused on the sentence that failed. */
    Service,

    /** The device could not play the audio; paused. */
    Output,

    /** The speech service rejected the key; reading aloud stopped. */
    InvalidKey,

    /** The speech service has no such voice; reading aloud stopped. */
    InvalidVoice,

    /** The speech service wants the model's terms accepted on its website first; reading aloud stopped. */
    TermsRequired,

    /** The server makes no speech, as a text-only one does not; reading aloud stopped. */
    NoSpeech,

    /** The chosen service has no key, server or voice yet; nothing was read. */
    NotSetUp,

    /** The selected sentence was not found; reading from the start of its paragraph. */
    SelectionNotFound,

    /** The book could not be read aloud from there. */
    Unavailable,

    AudiobookUnavailable,

    /** A sentence of a translated book could not be translated; paused on it until retried or skipped. */
    TranslationFailed,
}

/** A [notice] about [bookId], shown only in that book's reader. */
data class ReadAloudBookNotice(val bookId: String, val notice: ReadAloudNotice)

/**
 * Reading aloud, as the flavor-neutral reader sees it. Both builds provide
 * device voices and a speech server; the Play build adds Gemini. [None] is
 * never available and draws nothing, for callers given no feature.
 */
interface ReadAloudFeature {
    val isAvailable: Boolean

    /** Whether the chosen voice is set up, so a book can be read aloud at all. */
    val configured: StateFlow<Boolean>

    @Composable
    fun voiceSourceLabel(): String? = null

    /** The session in progress, whichever book it is reading. */
    val session: StateFlow<ReadAloudUi?>

    /**
     * The book a start is on its way for, from the tap until its session
     * exists, or null when nothing is being started.
     */
    val starting: StateFlow<String?>

    /** The unresolved playback or setup problem, if any. */
    val problem: StateFlow<ReadAloudProblem?>

    val notices: SharedFlow<ReadAloudBookNotice>

    /** The size the next session opens in, null until the stored one is read. */
    val playerSize: StateFlow<PlayerSize?>

    /**
     * Reads [handle]'s book aloud from the sentence [selection] starts in,
     * ending any other session. The session takes its own hold on the book;
     * [reader] reopens this book from the playback notification. With a
     * [translation], whose hold the session takes over and lets go of when
     * it ends, the book is read in translation.
     */
    fun startRecording(handle: OpenBookHandle, reader: Intent, start: com.chmouel.liseur.audiobook.AudioStart) = Unit

    fun start(handle: OpenBookHandle, selection: Locator, reader: Intent, translation: SpeechTranslation? = null)

    /**
     * Puts back, paused at [selection], the session [record] kept when the
     * app closed, while nothing else is being read. It saves nothing until
     * the listener plays, and gives up quietly unless it lands on the very
     * sentence heard. With [resumeAfterRestore], it plays on once it has
     * landed there, and only then.
     */
    fun restorePaused(
        handle: OpenBookHandle,
        record: PausedReadAloud,
        selection: Locator,
        reader: Intent,
        resumeAfterRestore: Boolean = false,
    ) = Unit

    /**
     * Plays on the session in progress when it is [bookId]'s and paused,
     * as the shelf's Continue listening asks once the book is open, and
     * says whether it did. Another book's session, or one already playing,
     * is left alone; nothing is put back.
     */
    fun resumeIfPaused(bookId: String): Boolean = false

    /**
     * The translation [bookId] is being read aloud in, for a translated
     * page to share, or null when it is not being read translated.
     */
    fun translation(bookId: String): SpeechTranslation? = null

    /**
     * Gives up a start of [bookId] still waiting for its language or voice
     * to be chosen, as its reader is going; its place stays as it was.
     */
    fun cancelChoice(bookId: String) = Unit

    /** Clears the unresolved problem for [bookId], or whichever problem is shown when null. */
    fun dismissProblem(bookId: String? = null) = Unit

    /** Clears a non-recoverable problem for [bookId] when its reader closes. */
    fun readerClosed(bookId: String) = Unit

    /**
     * Pauses. On the main thread, the place heard so far is queued and
     * handed back to the reader before this returns, so a move the
     * reader makes next is saved after it.
     */
    fun pause()

    /** Plays on; after a failure, from the sentence that failed. */
    fun resume()
    fun stop()

    /** Ends the session without saving, only when it is reading one of [bookUrls]. Called on the main thread. */
    fun stopWithoutSavingIfReading(bookUrls: List<String>)
    fun skipForward()
    fun skipBackward()

    /** The row on the main settings screen that opens [SettingsScreen]. */
    @Composable
    fun SettingsEntry(onClick: () -> Unit)

    /** Read aloud's own settings screen. */
    @Composable
    fun SettingsScreen(onBack: () -> Unit, bookId: String? = null)

    /**
     * The voice sheet for [bookId] with no session to read on in, as the
     * reader opens it to set read aloud up: it saves a language and voice
     * or the settings, and gives up on [onDismiss]. The reader starts
     * reading afterwards, through [start].
     */
    @Composable
    fun VoiceSheet(bookId: String, start: (Locator, SpeechTranslation?) -> Unit, onDismiss: () -> Unit) = Unit

    /**
     * The player for [bookId] while it is being read aloud or listened to,
     * painted in the reading [theme], with any active problem or notice for
     * [bookId] rendered above the card and excluded from [cardModifier]
     * measurement. Draws nothing else for another book or no session.
     * [away], set while the reader is away from the sentence being read,
     * offers [onReturnToVoice] to take the page back to it and, with
     * [onReadFromHere], reading on from the page in front. Reading that has
     * to start again, as after changing the service from its voice sheet,
     * goes through the reader's own [start].
     */
    @Composable
    fun Player(
        bookId: String,
        theme: ReaderTheme,
        away: Boolean,
        onReturnToVoice: () -> Unit,
        onReadFromHere: (() -> Unit)?,
        settlePlace: suspend () -> Unit,
        onChooseNarration: (() -> Unit)?,
        book: Book?,
        authors: List<String>,
        onBookmark: (Locator) -> Unit,
        onRecap: ((ReadAloudUi) -> Unit)?,
        onOpenBookInfo: () -> Unit,
        modifier: Modifier,
        cardModifier: Modifier = Modifier,
        availableHeight: Dp = windowHeight(),
        start: (Locator, SpeechTranslation?) -> Unit,
    )

    object None : ReadAloudFeature {
        override val isAvailable = false
        override val configured: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()
        override val session: StateFlow<ReadAloudUi?> = MutableStateFlow<ReadAloudUi?>(null).asStateFlow()
        override val starting: StateFlow<String?> = MutableStateFlow<String?>(null).asStateFlow()
        override val problem: StateFlow<ReadAloudProblem?> = MutableStateFlow<ReadAloudProblem?>(null).asStateFlow()
        override val notices: SharedFlow<ReadAloudBookNotice> = MutableSharedFlow<ReadAloudBookNotice>().asSharedFlow()
        override val playerSize: StateFlow<PlayerSize?> = MutableStateFlow(PlayerSize.Default).asStateFlow()

        override fun start(handle: OpenBookHandle, selection: Locator, reader: Intent, translation: SpeechTranslation?) {
            translation?.translations?.release()
        }
        override fun pause() = Unit
        override fun resume() = Unit
        override fun stop() = Unit
        override fun stopWithoutSavingIfReading(bookUrls: List<String>) = Unit
        override fun skipForward() = Unit
        override fun skipBackward() = Unit

        @Composable
        override fun SettingsEntry(onClick: () -> Unit) = Unit

        @Composable
        override fun SettingsScreen(onBack: () -> Unit, bookId: String?) = Unit

        @Composable
        override fun Player(
            bookId: String,
            theme: ReaderTheme,
            away: Boolean,
            onReturnToVoice: () -> Unit,
            onReadFromHere: (() -> Unit)?,
            settlePlace: suspend () -> Unit,
            onChooseNarration: (() -> Unit)?,
            book: Book?,
            authors: List<String>,
            onBookmark: (Locator) -> Unit,
            onRecap: ((ReadAloudUi) -> Unit)?,
            onOpenBookInfo: () -> Unit,
            modifier: Modifier,
            cardModifier: Modifier,
            availableHeight: Dp,
            start: (Locator, SpeechTranslation?) -> Unit,
        ) = Unit
    }
}
