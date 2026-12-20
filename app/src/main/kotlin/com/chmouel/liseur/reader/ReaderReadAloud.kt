package com.chmouel.liseur.reader

import androidx.compose.runtime.snapshotFlow
import com.chmouel.liseur.audiobook.NarrationOptions
import com.chmouel.liseur.audiobook.OverlayState
import com.chmouel.liseur.data.remote.Recording
import com.chmouel.liseur.readaloud.ReadAloudFeature
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.readaloud.audioTime
import com.chmouel.liseur.reader.progress.ExactLocatorAnchor
import com.chmouel.liseur.translate.SentenceTranslations
import com.chmouel.liseur.tts.SpeechTranslation
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import org.readium.r2.shared.publication.Locator

sealed interface ListeningRequest {
    data object Start : ListeningRequest
    data object Resume : ListeningRequest
    data class Audiobook(val downloadKey: String) : ListeningRequest
}

/** What the reader screen needs to read its book aloud. */
class ReaderReadAloud(
    val feature: ReadAloudFeature,
    val bookId: String,
    /**
     * Reads aloud from the sentence the locator starts in; in translation
     * when given one, whose hold the session takes over.
     */
    val start: (Locator, SpeechTranslation?) -> Unit,
    /**
     * The place listening last saved, while it still waits for the page
     * to be measured for BookOrbit; null when there is nothing to measure.
     */
    val awaitingCapture: () -> Locator?,
    /** The page showing the place listening saved was saved as [Locator]. */
    val captured: (Locator) -> Unit = {},
    /**
     * Carries on the book's paused listening once the page has landed,
     * playing it when the shelf's Continue listening opened the reader.
     */
    val continueListening: suspend () -> Unit = {},
    /** Emits when read aloud is unblocked by any BookOrbit choice or catch-up. */
    val unblocked: Flow<Unit> = flowOf(Unit),
    val listeningRequest: ListeningRequest? = null,
    val recordings: () -> Flow<NarrationOptions> = { flowOf(NarrationOptions(OverlayState.ABSENT)) },
    val restoreTime: suspend (Recording) -> Long? = { null },
    val resumeTime: (Recording) -> Long? = { null },
    val startRecording: (com.chmouel.liseur.audiobook.AudioStart) -> Unit = {},
)

/** A pause returns to reading time only when the page is visible. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<ReadAloudUi?>.suspendsReading(bookId: String): Flow<Boolean> =
    map { session -> session?.takeIf { it.bookId == bookId } }
        .distinctUntilChangedBy { it?.playing to it?.player }
        .flatMapLatest { session ->
            val player = session?.player
            when {
                session?.playing == true -> flowOf(true)
                player == null -> flowOf(false)
                else -> snapshotFlow { player.presentation.fullScreen }
            }
        }
        .distinctUntilChanged()

/** The reserve changes before reflow starts, and is applied before the page is restored. */
internal suspend fun ReflowScope.awaitPlayerLayout(reserveApplied: () -> Boolean) {
    snapshotFlow { reserveApplied() && !active }.first { it }
}

internal suspend fun ReaderReadAloud.shouldFollowAfterResize(
    reflow: ReflowScope,
    reserveApplied: () -> Boolean,
    detached: () -> Boolean,
): Boolean {
    reflow.awaitPlayerLayout(reserveApplied)
    // The first sentence can arrive while Readium is resizing the page.
    val now = feature.session.value ?: return false
    return now.bookId == bookId && now.audiobook == null && now.playing && now.utterance != null &&
        now.player?.presentation?.followsText == true && !detached()
}

/** Only an explicit resume may use a recording's saved time after the page has moved. */
internal suspend fun ReaderReadAloud.openingTime(recording: Recording, requested: ListeningRequest.Audiobook?): Long? =
    when {
        requested == null -> restoreTime(recording)
        requested.downloadKey == recording.downloadKey -> resumeTime(recording)
        else -> null
    }

/**
 * Defers [consumeResume] while a BookOrbit choice or catch-up blocks read aloud,
 * so the shelf's Continue-listening request stays pending until the guard clears.
 */
internal suspend fun continueListeningWhenUnblocked(
    blocked: Boolean,
    resumeRequested: Boolean,
    consumeResume: () -> Unit,
    resumeIfPaused: () -> Boolean,
    restorePaused: suspend (resumeAfterRestore: Boolean) -> Unit,
) {
    if (blocked) return
    consumeResume()
    if (resumeRequested && resumeIfPaused()) return
    restorePaused(resumeRequested)
}

/** An ungated first opening can still be waiting for Readium to lay out the document. */
internal suspend fun awaitOpeningPlace(
    awaitRest: suspend () -> Unit,
    wanted: () -> Boolean,
    capture: suspend () -> Locator?,
    settle: suspend () -> Unit,
): Locator? = withTimeoutOrNull(10_000L) {
    awaitRest()
    var place: Locator? = null
    while (place == null && wanted()) {
        place = capture()
        if (place == null) settle()
    }
    place?.takeIf { wanted() }
}

internal fun readAloudStartLocator(selected: Locator, original: Locator?, translated: Boolean): Locator =
    original ?: if (translated) ExactLocatorAnchor.coarse(selected) else selected

internal suspend fun startReadAloudIfCurrent(
    startingPoint: suspend () -> Locator,
    isCurrent: () -> Boolean,
    start: (Locator) -> Unit,
): Boolean {
    val locator = startingPoint()
    if (!isCurrent()) return false
    start(locator)
    return true
}

/** Transfers a hold on the page's translations to read aloud once its start place is ready. */
internal suspend fun handoffPageTranslationToReadAloud(
    start: (Locator, SpeechTranslation?) -> Unit,
    translations: SentenceTranslations,
    source: String?,
    target: String,
    startingPoint: suspend () -> Locator,
    isCurrent: () -> Boolean,
): Boolean {
    if (!translations.acquire()) return false
    val speechTranslation = SpeechTranslation(translations, source, target)
    var handedOver = false
    try {
        val locator = startingPoint()
        if (!isCurrent()) return false
        handedOver = true
        start(locator, speechTranslation)
    } finally {
        if (!handedOver) speechTranslation.translations.release()
    }
    return true
}

internal fun ReaderReadAloud.seekBookmark(place: Locator): Boolean {
    val audio = feature.session.value?.takeIf { it.bookId == bookId }?.audiobook ?: return false
    val time = place.audioTime(audio.recording.snapshot) ?: return false
    if (time >= audio.recording.tracks.duration) return false
    audio.seek(time)
    return true
}

internal fun spokenBookmarkNavigationEvent(
    alignedAudioCue: Boolean,
    listeningPlaying: Boolean,
): NavigatorPositionEvent = if (alignedAudioCue && listeningPlaying) {
    NavigatorPositionEvent.TTS_FOLLOW
} else {
    NavigatorPositionEvent.AUDIO_BOOKMARK
}
