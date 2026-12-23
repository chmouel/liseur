package com.chmouel.liseur.reader

import android.text.format.DateUtils
import android.view.View
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.audiobook.AudioPassage
import com.chmouel.liseur.audiobook.AudioPlayback
import com.chmouel.liseur.audiobook.AudioStart
import com.chmouel.liseur.audiobook.AudioWord
import com.chmouel.liseur.audiobook.NarrationOptions
import com.chmouel.liseur.audiobook.OverlayState
import com.chmouel.liseur.audiobook.Timeline
import com.chmouel.liseur.audiobook.syncedTime
import com.chmouel.liseur.readaloud.size
import com.chmouel.liseur.data.remote.Recording
import com.chmouel.liseur.readaloud.PlayerSize
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.reader.chrome.visibleWebView
import com.chmouel.liseur.reader.progress.ExactLocatorAnchor
import com.chmouel.liseur.ui.LiseurModalBottomSheet
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.windowWidth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator

@Composable
internal fun rememberAudioDocument(navigator: EpubNavigatorFragment?) =
    remember(navigator) { navigator?.let(::AudioDocument) }

@OptIn(ExperimentalReadiumApi::class)
internal class AudioDocument(private val nav: EpubNavigatorFragment) {
    val chapters = nav.currentLocator.map { it.href.toString() }.distinctUntilChanged()
    private var pendingAnchor: AudioPassage? = null
    private var marked: WebView? = null
    private var painted: AudioPassage? = null
    private var script: String? = null
    private var initialized: WebView? = null

    fun clear() {
        marked?.evaluateJavascript("window.liseurAudio?.('clear')", null)
        marked = null
        painted = null
    }

    private suspend fun call(href: String, args: String): String? {
        val web = nav.publicationViewOrNull?.let(::visibleWebView) ?: return null
        if (!ResourceAddress.shows(web.url, href)) return null
        if (web !== marked) clear()
        marked = web
        suspend fun initialize() {
            val init = script ?: withContext(Dispatchers.IO) {
                web.context.assets.open("audiobook.js").bufferedReader().use { it.readText() }
            }.also { script = it }
            nav.evaluateJavascript(init)
            initialized = web
        }
        if (initialized !== web) initialize()
        if (web !== marked || !ResourceAddress.shows(web.url, href)) return null
        suspend fun evaluate() = nav.evaluateJavascript("window.liseurAudio?.($args)")
        var result = evaluate()
        if (result == null || result == "null") {
            if (web !== marked || !ResourceAddress.shows(web.url, href)) return null
            initialize()
            result = evaluate()
        }
        return result?.takeIf {
            it != "null" && web === marked && ResourceAddress.shows(web.url, href)
        }
    }

    private fun AudioPassage.args(word: AudioWord?): String {
        val active = word?.takeIf { it.start >= start && it.end <= end && it.begin >= begin && it.finish <= finish }
        if (fragment != null) {
            val span = active?.takeIf { it.fragment != null }?.let {
                "[${it.start},${it.end},${JSONObject.quote(it.fragment)}]"
            } ?: "null"
            val last = words.lastOrNull()?.fragment ?: fragment
            return "$start,$end,null,$span,${JSONObject.quote(fragment)},${JSONObject.quote(last)}"
        }
        val span = active?.let { "[${it.start},${it.end}]" } ?: "null"
        return "$start,$end,${JSONObject.quote(quote)},$span"
    }

    suspend fun visible(cue: AudioPassage, word: AudioWord?) =
        call(cue.href, "'visible',${cue.args(word)}") == "true"

    suspend fun anchor(cue: AudioPassage, word: AudioWord?, locator: Locator): Locator? {
        val result = call(cue.href, "'anchor',${cue.args(word)}")
        val anchor = ExactLocatorAnchor.parseJavascriptResult(result)
        // A different resource must land before we can resolve its offsets. On
        // this resource a rejected quote is no reason to guess by percentage.
        if (anchor == null && ResourceAddress.canonicalPath(nav.currentLocator.value.href.toString()) == cue.path) {
            return null
        }
        pendingAnchor = if (anchor == null) cue else null
        return if (anchor != null) ExactLocatorAnchor.mark(locator, anchor)
        else locator.copy(text = Locator.Text())
    }

    fun consumeLanding(cue: AudioPassage): Boolean {
        val requested = pendingAnchor == cue
        pendingAnchor = null
        return requested
    }

    suspend fun paint(cue: AudioPassage, word: AudioWord?): Boolean? =
        call(cue.href, "'paint',${cue.args(word)}")?.toBooleanStrictOrNull()
            ?.also { painted = cue }

    /**
     * Whether [passage] is painted in the chapter the reader is on, so a
     * tap may land on it; answered without asking the page.
     */
    fun paints(passage: AudioPassage): Boolean {
        val web = marked ?: return false
        val href = nav.currentLocator.value.href.toString()
        return painted == passage &&
            ResourceAddress.shows(web.url, passage.href) &&
            ResourceAddress.canonicalPath(href) == passage.path
    }

    suspend fun markedAt(root: View, event: TapEvent, passage: AudioPassage): Boolean {
        if (!paints(passage)) return false
        return webMarksAt(root, event, passage.path) { _, fx, fy -> hitScript(fx, fy) }
    }

    // A page without text, an illustration say, places itself only as its chapter's first page.
    fun textlessChapterStart() = nav.currentLocator.value.takeIf { it.locations.progression == 0.0 }
        ?.let { AudioViewport(it.href.toString(), -1, -1, -1, -1) }

    suspend fun viewport(selected: Boolean): AudioViewport? {
        val href = nav.currentLocator.value.href.toString()
        val raw = call(href, if (selected) "'selection'" else "'page'") ?: return null
        val offsets = JSONArray(raw)
        return AudioViewport(href, offsets.getInt(0), offsets.getInt(1), offsets.optInt(2), offsets.optInt(3))
    }

    companion object {
        fun hitScript(fx: Float, fy: Float): String = "window.liseurAudio?.('hit',$fx,$fy)"
    }
}

internal data class AudioViewport(val href: String, val first: Int, val last: Int, val rawFirst: Int = first, val rawLast: Int = last)

@Composable
internal fun AudioHighlights(
    document: AudioDocument?,
    playback: AudioPlayback?,
    layout: Int,
    eInk: Boolean,
    onOffscreen: (Boolean) -> Unit,
    onSeek: () -> Unit,
) {
    DisposableEffect(document, playback, playback?.player?.presentation?.followsText) { onDispose { document?.clear() } }
    if (playback == null) return
    LifecycleResumeEffect(playback) {
        playback.followVisible(true)
        onPauseOrDispose { playback.followVisible(false) }
    }
    if (document == null || !playback.player.presentation.followsText) return
    val chapter by document.chapters.collectAsStateWithLifecycle(initialValue = null)
    val cue by playback.passage.collectAsStateWithLifecycle()
    val word = if (eInk) null else playback.word.collectAsStateWithLifecycle().value
    val offscreen by rememberUpdatedState(onOffscreen)
    val seeks by playback.seeks.collectAsStateWithLifecycle()
    var handledSeek by remember(playback) { mutableStateOf(seeks) }
    LaunchedEffect(playback, seeks) {
        if (seeks != handledSeek) {
            handledSeek = seeks
            onSeek()
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(document, playback, cue, word, chapter, layout, lifecycle) {
        val active = cue
        if (active == null) {
            document.clear()
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            repeat(20) {
                if (playback.passage.value != active) return@repeatOnLifecycle
                when (document.paint(active, word)) {
                    true -> {
                        document.consumeLanding(active)
                        return@repeatOnLifecycle
                    }
                    false -> {
                        if (playback.passage.value == active && (eInk || playback.word.value == word)) {
                            val landing = document.consumeLanding(active)
                            if (landing || word != null || eInk || active.words.isEmpty() || playback.position.value <= active.words.first().begin) {
                                offscreen(landing)
                            }
                        }
                        return@repeatOnLifecycle
                    }
                    null -> delay(75)
                }
            }
        }
    }
}

internal enum class NarrationIntro { READ_ALONG, LISTEN_ONLY, JUST_READ }

internal suspend fun ReaderReadAloud.openingAudio(
    recordings: List<Recording>,
    choice: NarrationIntro?,
): AudioStart? {
    val size = when (choice) {
        NarrationIntro.JUST_READ -> return null
        NarrationIntro.LISTEN_ONLY -> PlayerSize.FULL
        NarrationIntro.READ_ALONG -> PlayerSize.Default
        null -> feature.playerSize.filterNotNull().first()
    }
    val requested = listeningRequest as? ListeningRequest.Audiobook
    val play = requested != null || listeningRequest == ListeningRequest.Resume || choice != null
    suspend fun prepare(recording: Recording, time: Long): AudioStart? {
        val timeline = recording.load()
        if (choice == NarrationIntro.READ_ALONG && timeline.passages.isEmpty()) return null
        return AudioStart(recording, timeline, time, play = play, size = size)
    }

    // Only the intro may start at zero, and only after checking every eligible checkpoint.
    val fallback = mutableListOf<Recording>()
    for (recording in recordings) {
        if (choice == NarrationIntro.READ_ALONG && !recording.aligned) continue
        val time = openingTime(recording, requested)
        if (time != null) {
            prepare(recording, time)?.let { return it }
        } else if (choice != null) {
            fallback += recording
        }
    }
    return fallback.firstNotNullOfOrNull { prepare(it, 0L) }
}

private class NarrationRequest(
    val dismissSelection: (() -> Unit)?,
    val speak: () -> Unit,
) {
    var picked by mutableStateOf<String?>(null)
}

internal class SyncedAudioOpening(
    target: Locator,
    private val live: AudioPlayback?,
    private val readerMoves: Int,
) {
    var target by mutableStateOf(target)

    fun waitsForLivePlayback(playback: AudioPlayback?, request: ListeningRequest?): Boolean =
        live != null && playback === live && request !is ListeningRequest.Audiobook

    fun accepts(playback: AudioPlayback?, moves: Int): Boolean = moves == readerMoves && playback === live
}

@Composable
internal fun rememberSyncedAudioOpening(target: Locator?, live: AudioPlayback?, readerMoves: Int) =
    remember { mutableStateOf(target?.let { SyncedAudioOpening(it, live, readerMoves) }) }

@Composable
internal fun ListeningAfterOpening(
    reading: ReaderReadAloud,
    listening: ReadAloudUi?,
    pending: SyncedAudioOpening?,
    capturePausedPage: @Composable () -> Unit,
    restore: @Composable () -> Unit,
) {
    // The synced seek needs a stable page. Resume can rewind playback and
    // capture can navigate to the checkpoint that the seek will invalidate.
    if (pending != null) return
    if (reading.listeningRequest == ListeningRequest.Resume && listening != null) {
        LaunchedEffect(reading) {
            reading.unblocked.first()
            reading.continueListening()
        }
    } else {
        restore()
    }
    if (listening?.playing != true && listening?.player?.presentation?.listenOnly != true) {
        capturePausedPage()
    }
}

internal class OpeningAudio(
    val start: AudioStart,
    val stillValid: () -> Boolean = { true },
)

internal suspend fun AudioStart.resolveOpening(
    requested: ListeningRequest.Audiobook?,
    choice: NarrationIntro? = null,
    alignOpening: suspend (AudioStart) -> OpeningAudio?,
): OpeningAudio? {
    // An explicitly selected recording without a transcript can only resume by time.
    val explicit = choice == NarrationIntro.LISTEN_ONLY || requested?.downloadKey == recording.downloadKey
    if (explicit && timeline.passages.isEmpty()) return OpeningAudio(this)
    return alignOpening(this)
}

internal fun AudioStart.alignedTo(page: AudioViewport): AudioStart? {
    val first = if (timeline.embedded) page.rawFirst else page.first
    val last = if (timeline.embedded) page.rawLast else page.last
    val time = timeline.syncedTime(page.href, first, last, first == -1 && last == -1) ?: return null
    return AudioStart(recording, timeline, time, play, presentation.size)
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun audiobookAction(
    reading: ReaderReadAloud?,
    document: AudioDocument?,
    enabled: Boolean,
    gated: () -> Boolean,
    openingReady: Boolean,
    alignOpening: suspend (AudioStart) -> OpeningAudio?,
    translationResolved: State<Boolean>,
    settlePlace: suspend () -> Unit,
    onSpeak: suspend () -> Unit,
    onStart: () -> Unit,
): ((dismissSelection: (() -> Unit)?, speak: () -> Unit) -> Unit)? {
    var restoreTried by remember(reading) { mutableStateOf(false) }
    if (reading == null) return null
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val speakFromPage by rememberUpdatedState(onSpeak)
    val appSettings = context.container.appSettings
    // Null until the stored answer is read; a book with narration asks once, ever.
    var introSeen by remember { mutableStateOf<Boolean?>(null) }
    var introChoice by remember(reading) { mutableStateOf<NarrationIntro?>(null) }
    LaunchedEffect(appSettings) { introSeen = appSettings.current().narrationIntroSeen }
    var discovery by remember(reading) { mutableStateOf(NarrationOptions(OverlayState.CHECKING)) }
    val available by rememberUpdatedState(discovery.recordings)
    val session by reading.feature.session.collectAsStateWithLifecycle()
    val activePlayback = session?.audiobook
    val opening = reading.listeningRequest
    val requested = opening as? ListeningRequest.Audiobook
    // An explicit listening request is served even off the page gate, so
    // recordings are discovered whenever the request exists, not only for TTS.
    // Active playback also discovers updates so Listen-only mode refreshes transcripts.
    val discover = (document != null && (enabled || opening != null)) || activePlayback != null
    if (discover) {
        LaunchedEffect(reading, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                reading.recordings().collect { discovery = it }
            }
        }
    }
    val recordings = available
    if (recordings.isNotEmpty()) {
        LaunchedEffect(reading, recordings) {
            reading.feature.session.map { it?.audiobook }.distinctUntilChanged().collectLatest { playback ->
                playback?.refreshTranscript(recordings)
            }
        }
    }
    if (document == null || (!enabled && opening == null)) return null
    // Wait for discovery before deciding between the narration sheet and TTS.
    var request by remember(reading, document) { mutableStateOf<NarrationRequest?>(null) }
    val ready = opening == ListeningRequest.Start || recordings.isNotEmpty() || requested != null
    // Opening a narrated book plainly waits for the one-time answer; a Listen request already is one.
    val askIntro = opening == null && recordings.isNotEmpty() && introSeen != true
    if (askIntro && introSeen == false && !discovery.pending && session == null && !restoreTried) {
        NarrationIntroSheet(canReadAlong = recordings.any { it.aligned }) { choice ->
            introChoice = choice
            introSeen = true
            // Just reading ends the opening decision; any saved listening place waits for an explicit Listen.
            if (choice == NarrationIntro.JUST_READ) restoreTried = true
            scope.launch {
                if (choice != NarrationIntro.JUST_READ) {
                    appSettings.setListeningPlayerSize(
                        if (choice == NarrationIntro.LISTEN_ONLY) PlayerSize.FULL else PlayerSize.Default,
                    )
                }
                appSettings.setNarrationIntroSeen()
            }
        }
    }
    if (openingReady && !restoreTried && ready && !discovery.pending && !askIntro) {
        LaunchedEffect(reading, document, recordings, translationResolved.value, lifecycle, introChoice) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                if (restoreTried) return@repeatOnLifecycle
                reading.unblocked.first()
                while (gated()) delay(75)
                if (opening == ListeningRequest.Start) {
                    var options = recordings
                    if (options.isEmpty() && !translationResolved.value) {
                        // Wait for the translation gate to decide or for late recordings, whichever first.
                        withTimeoutOrNull(10_000) {
                            snapshotFlow { available to translationResolved.value }
                                .first { (list, resolved) -> !list.isNullOrEmpty() || resolved }
                        }
                        options = available
                    }
                    when {
                        options.isNotEmpty() ->
                            request = NarrationRequest(null) { scope.launch { speakFromPage() } }
                        !translationResolved.value ->
                            Toast.makeText(context, R.string.read_aloud_notice_unavailable, Toast.LENGTH_SHORT).show()
                        else -> {
                            // The user may have started speaking themselves while we waited.
                            if (reading.feature.session.value == null && reading.feature.starting.value == null) {
                                speakFromPage()
                            }
                        }
                    }
                    restoreTried = true
                    return@repeatOnLifecycle
                }
                val session = reading.feature.session.value
                if (requested == null && session != null) return@repeatOnLifecycle
                var effective = recordings
                if (requested != null && effective.none { it.downloadKey == requested.downloadKey }) {
                    // The first emission holds downloads; a streamed recording lands with the remote list.
                    effective = withTimeoutOrNull(10_000) {
                        snapshotFlow { available }.first { list -> list.any { it.downloadKey == requested.downloadKey } }
                    } ?: emptyList()
                    if (effective.none { it.downloadKey == requested.downloadKey }) {
                        restoreTried = true
                        Toast.makeText(context, R.string.audiobook_unavailable, Toast.LENGTH_SHORT).show()
                        return@repeatOnLifecycle
                    }
                }
                val choice = introChoice
                val listening = choice == NarrationIntro.READ_ALONG || choice == NarrationIntro.LISTEN_ONLY
                val explicit = requested != null || listening
                val failure = try {
                    val start = reading.openingAudio(effective, choice)
                    if (start == null) {
                        if (choice == NarrationIntro.READ_ALONG) R.string.audiobook_no_map else R.string.audiobook_unavailable
                    } else {
                        if (start.presentation.fullScreen) settlePlace()
                        // Full-screen playback disposes the navigator, so resolve the page before starting.
                        val aligned = start.resolveOpening(requested, choice, alignOpening)
                        val rec = start.recording
                        val time = reading.openingTime(rec, requested) ?: 0L.takeIf { listening }
                        if (aligned != null && start.time == time && rec.valid.first() && aligned.stillValid() &&
                            !restoreTried && reading.feature.session.value?.bookId == session?.bookId &&
                            reading.feature.starting.value == null
                        ) {
                            reading.startRecording(aligned.start)
                            restoreTried = true
                            return@repeatOnLifecycle
                        }
                        restoreTried = true
                        R.string.audiobook_unavailable
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    R.string.audiobook_unavailable
                }
                if (explicit) {
                    restoreTried = true
                    Toast.makeText(context, failure, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    request?.let { pending ->
        fun speak() {
            request = null
            pending.dismissSelection?.invoke()
            pending.speak()
        }
        if (recordings.isEmpty() && !discovery.pending && discovery.state == OverlayState.ABSENT) {
            LaunchedEffect(pending) { speak() }
        } else if (recordings.isEmpty()) {
            LiseurModalBottomSheet(
                onDismissRequest = { request = null },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                Column(Modifier.padding(24.dp)) {
                    Text(stringResource(if (discovery.pending) R.string.audiobook_loading else R.string.audiobook_unavailable))
                    TextButton(onClick = { speak() }) {
                        Text(stringResource(R.string.reader_menu_read_aloud_detail))
                    }
                }
            }
        } else NarrationSheet(
            reading, document, pending, discovery, activePlayback?.recording?.checkpointKey,
            onDismiss = { request = null },
        ) { start ->
            request = null
            scope.launch {
                if (start.presentation.fullScreen) settlePlace()
                onStart()
                val playing = reading.feature.session.value
                val audio = playing?.audiobook
                if (audio != null && playing.bookId == reading.bookId && audio.canReuse(start)) {
                    audio.player.presentation = start.presentation
                    audio.seek(start.time)
                    reading.feature.resume()
                } else {
                    reading.startRecording(start)
                }
            }
        }
    }
    if (recordings.isEmpty() && !discovery.pending && discovery.state == OverlayState.ABSENT) return null
    return { dismissSelection, speak ->
        restoreTried = true
        request = NarrationRequest(dismissSelection, speak)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NarrationSheet(
    reading: ReaderReadAloud,
    document: AudioDocument,
    request: NarrationRequest,
    options: NarrationOptions,
    active: String?,
    onDismiss: () -> Unit,
    onPlay: (AudioStart) -> Unit,
) {
    val recording = options.preferred(request.picked, active) ?: return
    // Keep the occurrence tied to the selection captured when the sheet opened.
    val current = remember(request, recording) {
        reading.feature.session.value?.audiobook
            ?.takeIf { it.recording.checkpointKey == recording.checkpointKey }?.position?.value
    }
    var viewport by remember(request) { mutableStateOf<AudioViewport?>(null) }
    var captured by remember(request) { mutableStateOf(false) }
    LaunchedEffect(request) {
        viewport = withTimeoutOrNull(2000) { document.viewport(request.dismissSelection != null) }
        if (viewport == null && request.dismissSelection == null) viewport = document.textlessChapterStart()
        captured = true
        request.dismissSelection?.invoke()
    }
    var retry by remember { mutableIntStateOf(0) }
    var timeline by remember(recording, retry) { mutableStateOf<Timeline?>(null) }
    var failed by remember(recording, retry) { mutableStateOf(false) }
    val valid by recording.valid.collectAsStateWithLifecycle(initialValue = null)
    LaunchedEffect(recording, retry) {
        try {
            timeline = recording.load()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    LiseurModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.align(Alignment.CenterHorizontally).widthIn(max = contentWidthCap(windowWidth()))
                .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.reader_menu_read_aloud), style = MaterialTheme.typography.titleMedium)
            val eInk = LocalEInk.current
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (eInk) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column {
                    RecordingPicker(recording, options.recordings) { request.picked = it.downloadKey }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp)) {
                        val ready = timeline
                        when {
                            failed || valid == false -> {
                                Text(
                                    stringResource(R.string.audiobook_unavailable),
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                                )
                                if (valid != false) TextButton(onClick = { retry++ }) {
                                    Text(stringResource(R.string.read_aloud_settings_server_retry))
                                }
                            }
                            ready == null || valid == null || !captured -> Row(
                                Modifier.heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    stringResource(R.string.audiobook_loading),
                                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                            }
                            else -> RecordingStarts(
                                recording, ready, viewport, reading.resumeTime(recording), current,
                                size = { reading.feature.playerSize.value ?: PlayerSize.Default }, onPlay,
                            )
                        }
                    }
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) {
                            onDismiss()
                            request.speak()
                        }.padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.VolumeUp, null)
                        Column {
                            Text(stringResource(R.string.reader_menu_read_aloud_detail))
                            val configured by reading.feature.configured.collectAsStateWithLifecycle()
                            val source = if (configured) reading.feature.voiceSourceLabel()
                                else stringResource(R.string.read_aloud_settings_entry_missing)
                            source?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordingStarts(
    recording: Recording,
    timeline: Timeline,
    viewport: AudioViewport?,
    resume: Long?,
    current: Long?,
    size: () -> PlayerSize,
    onPlay: (AudioStart) -> Unit,
) {
    val target = viewport?.let {
        if (timeline.embedded) timeline.target(it.href, it.rawFirst, it.rawLast, current)
        else if (it.first >= 0) timeline.target(it.href, it.first, it.last) else null
    }
    if (recording.partial) {
        Text(stringResource(R.string.audio_partial), style = MaterialTheme.typography.bodySmall)
    }
    if (timeline.passages.isEmpty()) {
        Text(stringResource(R.string.audiobook_no_map), style = MaterialTheme.typography.bodySmall)
    }
    val starts = buildList {
        if (target != null) {
            add(stringResource(if (target.nextOnly) R.string.audiobook_next else R.string.audiobook_here) to target.time)
        }
        if (resume != null) {
            val label = stringResource(R.string.read_aloud_resume_listening) + " · " + DateUtils.formatElapsedTime(resume / 1000)
            add(label to resume)
        }
        add(stringResource(R.string.audiobook_begin) to 0L)
    }.distinctBy { it.second }
    val (label, time) = starts.first()
    Button(onClick = { onPlay(AudioStart(recording, timeline, time, size = size())) }, Modifier.fillMaxWidth()) { Text(label) }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        starts.drop(1).forEach { (text, at) ->
            TextButton(onClick = { onPlay(AudioStart(recording, timeline, at, size = size())) }) { Text(text) }
        }
    }
}

@Composable
private fun RecordingPicker(recording: Recording, recordings: List<Recording>, onPick: (Recording) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val multiple = recordings.size > 1
    val picker = if (multiple) Modifier.clickable(
        role = Role.Button, onClickLabel = stringResource(R.string.audiobook_choose),
    ) { expanded = true } else Modifier
    Box {
        Row(
            Modifier.fillMaxWidth().then(picker).padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Headphones, null)
            Column(Modifier.weight(1f)) {
                Text(recording.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(R.string.audiobook) + " · " +
                        (if (recording.offlineBytes != null) stringResource(R.string.state_on_device) else recording.sourceLabel) + " · " +
                        DateUtils.formatElapsedTime(recording.tracks.duration / 1000),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            if (multiple) Icon(Icons.Filled.KeyboardArrowDown, null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            recordings.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(option.title + " · " + option.sourceLabel, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    },
                    trailingIcon = if (option == recording) { { Icon(Icons.Filled.Check, null) } } else null,
                    onClick = { expanded = false; onPick(option) },
                )
            }
        }
    }
}

/** Asked once, the first time a book with narration opens. Dismissing it means just read. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NarrationIntroSheet(canReadAlong: Boolean, onChoose: (NarrationIntro) -> Unit) {
    LiseurModalBottomSheet(
        onDismissRequest = { onChoose(NarrationIntro.JUST_READ) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.narration_intro_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.narration_intro_message), style = MaterialTheme.typography.bodyMedium)
            if (canReadAlong) {
                Button(onClick = { onChoose(NarrationIntro.READ_ALONG) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.narration_intro_read_along))
                }
                OutlinedButton(onClick = { onChoose(NarrationIntro.LISTEN_ONLY) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.narration_intro_listen_only))
                }
            } else {
                Button(onClick = { onChoose(NarrationIntro.LISTEN_ONLY) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.narration_intro_listen_only))
                }
            }
            TextButton(onClick = { onChoose(NarrationIntro.JUST_READ) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.narration_intro_read))
            }
        }
    }
}

// A drag while listening detaches follow without advancing the navigation generation.
internal fun IssuedMoves.syncedLocator(lastDragAt: () -> Long, locator: () -> Locator?): () -> Locator? {
    val issued = generation()
    val drag = lastDragAt()
    return { if (generation() == issued && lastDragAt() == drag) locator() else null }
}

// The visible document and Readium's locator can reach a destination in either order.
internal suspend fun awaitSyncedLocator(
    target: Locator,
    currentLocator: () -> Locator?,
    showsTarget: suspend () -> Boolean,
): Locator? = withTimeoutOrNull(IssuedMoves.SETTLE_TIMEOUT_MS) {
    var landed: Locator? = null
    while (landed == null) {
        val native = currentLocator() ?: return@withTimeoutOrNull null
        if (ResourceAddress.shows(native.href.toString(), target.href.toString()) &&
            showsTarget() && currentLocator() == native
        ) {
            landed = native
        } else {
            delay(75L)
        }
    }
    landed
}

internal suspend fun syncedViewport(
    target: Locator,
    current: () -> Locator?,
    pageTranslated: () -> Boolean,
    showsTarget: suspend () -> Boolean,
    measure: suspend () -> AudioViewport?,
): AudioViewport? {
    var native = awaitSyncedLocator(target, current, showsTarget) ?: return null

    var misses = 0
    var changes = 0
    while (misses < 4) {
        // A debounced locator invalidates the measurement without spending a viewport retry.
        if (current() != native) {
            if (++changes > 3) return null
            native = awaitSyncedLocator(target, current, showsTarget) ?: return null
        }
        val viewport = if (pageTranslated()) null else measure()
        currentCoroutineContext().ensureActive()
        if (current() != native) continue
        if (pageTranslated()) return null
        if (viewport != null) return viewport
        if (++misses < 4) delay(200L)
    }
    if (current() != native) return null
    return if (!ExactLocatorAnchor.isExact(target) && target.locations.progression == 0.0 && native.locations.progression == 0.0) {
        AudioViewport(native.href.toString(), -1, -1)
    } else null
}

internal suspend fun AudioPlayback.followSyncedViewport(
    target: Locator,
    currentLocator: () -> Locator?,
    pageTranslated: () -> Boolean,
    currentAudio: () -> AudioPlayback?,
    showsTarget: suspend () -> Boolean,
    measure: suspend () -> AudioViewport?,
) {
    val revision = pausedMoveRevision
    fun current() = currentLocator()?.takeIf { pausedMoveRevision == revision && currentAudio() === this }
    val page = syncedViewport(target, ::current, pageTranslated, showsTarget, measure)
    if (current() == null) return
    if (page == null) clearPausedTarget()
    else followSyncedPage(page.href, page.first, page.last, page.rawFirst, page.rawLast)
}
