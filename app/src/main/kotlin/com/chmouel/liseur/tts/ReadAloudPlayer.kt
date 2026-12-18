package com.chmouel.liseur.tts

import android.os.SystemClock
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import com.chmouel.liseur.ui.reading.ReferenceLavenderDark
import com.chmouel.liseur.ui.reading.ReferenceLavenderLight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import org.readium.r2.shared.publication.indexOfFirstWithHref
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chmouel.liseur.R
import com.chmouel.liseur.audiobook.AudioPlayback
import com.chmouel.liseur.audiobook.ListeningRange
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.readaloud.READ_ALOUD_EXPANDED_MIN_HEIGHT
import com.chmouel.liseur.readaloud.ReadAloudNotice
import com.chmouel.liseur.readaloud.ReadAloudProblem
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.readaloud.spokenBookmark
import com.chmouel.liseur.readaloud.spokenQuote
import com.chmouel.liseur.reader.chrome.ChromeCard
import com.chmouel.liseur.reader.chrome.ChromePill
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.windowHeight
import java.util.Locale
import kotlinx.coroutines.delay
import org.readium.r2.shared.publication.Locator

/**
 * The controls laid over the page while its book is read aloud, shown
 * with the rest of the chrome and painted like the other pills in the
 * reading theme, and above them whatever the listener has to be told.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReadAloudPlayer(
    feature: SpeechReadAloud,
    bookId: String,
    theme: ReaderTheme,
    controls: Boolean,
    away: Boolean,
    onReturnToVoice: () -> Unit,
    onReadFromHere: (() -> Unit)?,
    onChooseNarration: (() -> Unit)?,
    onBookmark: (Locator) -> Unit,
    modifier: Modifier,
    availableHeight: Dp = windowHeight(),
    start: (Locator, SpeechTranslation?) -> Unit,
) {
    val eInk = LocalEInk.current
    val active by feature.current.collectAsStateWithLifecycle()
    val narration = active?.takeIf { it.handle.bookId == bookId }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(narration?.listeningMoves, lifecycleOwner) {
        val moves = narration?.listeningMoves ?: return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) moves.refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        moves.refresh()
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val here = androidx.compose.runtime.key(narration) { narration?.ui?.collectAsStateWithLifecycle()?.value }
    val problem by feature.problem.collectAsStateWithLifecycle()
    val shown = problem?.takeIf { it.bookId == bookId }
    var notice by remember { mutableStateOf<ReadAloudNotice?>(null) }
    // A book still playing in the background speaks only in its own reader.
    LaunchedEffect(feature, bookId) {
        feature.notices.collect { if (it.bookId == bookId) notice = it.notice }
    }
    LaunchedEffect(notice) {
        if (notice == null) return@LaunchedEffect
        delay(NOTICE_MS)
        notice = null
    }
    val pending by feature.pendingChoice.collectAsStateWithLifecycle()
    val asking = pending?.takeIf { it.bookId == bookId }
    val startingBook by feature.starting.collectAsStateWithLifecycle()
    // From the tap, before the session exists: the voice is already on its way.
    val starting = startingBook == bookId && here == null && asking == null
    val roomy = availableHeight >= READ_ALOUD_EXPANDED_MIN_HEIGHT
    var expandedHere by remember(bookId, roomy) { mutableStateOf(roomy) }
    var expandedAway by remember(bookId, away, roomy) { mutableStateOf(roomy) }
    val expanded = if (away) expandedAway else expandedHere
    var wholeBook by rememberSaveable(bookId, here?.audiobook?.recording?.downloadKey) { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    // Opened from a problem, with no session to read on in: it saves the
    // voice or the settings and goes, and reading starts again from the menu.
    var alone by remember { mutableStateOf(false) }
    var settingsFirst by remember { mutableStateOf(false) }
    val openVoice = { standalone: Boolean, settingsAtOnce: Boolean ->
        alone = standalone
        settingsFirst = settingsAtOnce
        choosing = true
    }
    LaunchedEffect(asking) { if (asking != null) choosing = true }
    // Asked before the book is read, or opened from the controls of the one
    // being read. It stays when changing the service in its settings ends
    // the session, until it is dismissed.
    if (choosing || asking != null) {
        ReadAloudVoiceSheet(
            feature,
            bookId,
            asking,
            start,
            onDismiss = {
                choosing = false
                alone = false
                settingsFirst = false
            },
            standalone = alone,
            settingsFirst = settingsFirst,
        )
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        val service by feature.service.collectAsStateWithLifecycle(null)
        val waitShown = rememberWaitShown(starting || here?.preparing == true)
        service?.AccessPrompt(theme)
        // A problem stays until it is answered, whether the chrome is up or not.
        shown?.let { current ->
            ProblemCard(
                problem = current,
                theme = theme,
                host = feature.noticeHost ?: stringResource(feature.noticeLabel),
                canRetry = here != null,
                onAction = { action ->
                    when (action) {
                        ProblemAction.Retry -> feature.resume()
                        ProblemAction.Skip -> feature.skipForward()
                        ProblemAction.ChooseVoice -> openVoice(true, false)
                        // The sheet's own not-set-up state offers the settings from there.
                        ProblemAction.Settings -> openVoice(true, current.notice != ReadAloudNotice.NotSetUp)
                    }
                },
                onDismiss = { feature.dismissProblem(bookId) },
            )
        }
        AnimatedVisibility(
            visible = notice != null,
            enter = if (eInk) EnterTransition.None else fadeIn(),
            exit = if (eInk) ExitTransition.None else fadeOut(),
        ) {
            ChromePill(theme = theme) {
                Text(
                    text = notice?.let {
                        stringResource(
                            it.message(),
                            feature.noticeHost ?: stringResource(feature.noticeLabel),
                        )
                    }.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
        }
        // With the controls hidden, the wait for the voice still shows, and
        // from the tap: the session it ends up in is not there yet.
        AnimatedVisibility(
            visible = waitShown && notice == null && shown == null && (starting || (here != null && !controls)),
            enter = if (eInk) EnterTransition.None else fadeIn(),
            exit = if (eInk) ExitTransition.None else fadeOut(),
        ) {
            ChromePill(theme = theme) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 20.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .padding(vertical = 8.dp)
                            .semantics(mergeDescendants = true) {
                                liveRegion = LiveRegionMode.Polite
                                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                            },
                    ) {
                        VoiceWait(color = LocalContentColor.current, barWidth = 2.5.dp, height = 16.dp)
                        Text(
                            text = stringResource(if (here?.audiobook != null) R.string.audiobook_loading else R.string.read_aloud_preparing),
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    CancelAction(feature::stop)
                }
            }
        }
        AnimatedVisibility(
            visible = here != null && controls,
            enter = if (eInk) EnterTransition.None else fadeIn(),
            exit = if (eInk) ExitTransition.None else fadeOut(),
        ) {
            ChromeCard(theme = theme) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    val audio = here?.audiobook
                    val moves = narration?.listeningMoves
                    if (moves != null && moves.canUndo.collectAsStateWithLifecycle().value) {
                        Box(Modifier.align(Alignment.CenterHorizontally).semantics { liveRegion = LiveRegionMode.Polite }) {
                            val undo = stringResource(R.string.undo)
                            TextControlButton(undo, moves::undo) {
                                Text(undo, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                    if (expanded) BoxWithConstraints(Modifier.fillMaxWidth().heightIn(max = availableHeight * 0.32f)) {
                        val inlineTools = !away && maxWidth >= 360.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            ) {
                                Box(Modifier.weight(1f)) {
                                    if (audio != null) {
                                        RecordingChip(audio, onChooseNarration)
                                    } else {
                                        VoiceChip(feature, bookId, Modifier) { openVoice(false, false) }
                                    }
                                }
                                if (inlineTools) {
                                    SpeedButton(feature, audio)
                                    PlaybackMenu(feature)
                                    SpokenBookmarkButton(narration, here, onBookmark)
                                }
                            }
                            if (here?.chapters == true && narration != null) {
                                ListeningChapters(narration, here, theme)
                            }
                            if (audio != null) {
                                val speed by feature.speed.collectAsStateWithLifecycle()
                                AudiobookScrubber(audio, speed, wholeBook) { wholeBook = !wholeBook }
                            } else {
                                here?.utterance?.locations?.progression?.let {
                                    val label = stringResource(R.string.footer_field_percent_chapter)
                                    LinearProgressIndicator(
                                        progress = { it.toFloat().coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)
                                            .semantics { contentDescription = label },
                                        color = LocalContentColor.current,
                                        trackColor = LocalContentColor.current.copy(alpha = 0.2f),
                                        drawStopIndicator = {},
                                    )
                                }
                            }
                            if (!inlineTools) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.Center,
                                    itemVerticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    SpeedButton(feature, audio)
                                    PlaybackMenu(feature)
                                    SpokenBookmarkButton(narration, here, onBookmark)
                                    if (away) ControlButton(onReturnToVoice) {
                                        Icon(Icons.Filled.MyLocation, stringResource(R.string.read_aloud_return_to_voice))
                                    }
                                }
                            }
                            // Away from the voice, reading on is the other way back
                            // to it: the same words, from the page in front.
                            if (away && onReadFromHere != null) {
                                Text(
                                    text = stringResource(R.string.read_aloud_from_this_page),
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier
                                        .align(Alignment.CenterHorizontally)
                                        .heightIn(min = 48.dp)
                                        .clip(CircleShape)
                                        .clickable(role = Role.Button, onClick = onReadFromHere)
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                )
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                    ) {
                        ControlButton({
                            if (away) expandedAway = !expanded else expandedHere = !expanded
                        }) {
                            Icon(
                                if (expanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                                stringResource(if (expanded) R.string.annotation_show_less else R.string.annotation_show_more),
                            )
                        }
                        ControlButton(feature::skipBackward) {
                            Icon(Icons.Filled.FastRewind, stringResource(if (audio != null) R.string.audiobook_backward else R.string.read_aloud_previous_sentence))
                        }
                        PlayButton(feature, here, waitShown, theme, away)
                        ControlButton(feature::skipForward) {
                            Icon(Icons.Filled.FastForward, stringResource(if (audio != null) R.string.audiobook_forward else R.string.read_aloud_next_sentence))
                        }
                        ControlButton(feature::stop) {
                            Icon(Icons.Filled.Close, stringResource(if (here?.preparing == true) R.string.cancel else R.string.read_aloud_stop))
                        }

                    }
                }
            }
        }
    }
}

@Composable
private fun SpokenBookmarkButton(session: NarrationSession?, here: ReadAloudUi?, save: (Locator) -> Unit) {
    if (session == null || here?.spokenQuote == null) return
    val context = androidx.compose.ui.platform.LocalContext.current
    IconButton(
        enabled = !here.preparing,
        onClick = {
            session.ui.value.spokenBookmark()?.let {
                save(it)
                android.widget.Toast.makeText(context, R.string.spoken_bookmark_saved, android.widget.Toast.LENGTH_SHORT).show()
            }
        },
        colors = IconButtonDefaults.iconButtonColors(contentColor = LocalContentColor.current),
    ) {
        Icon(Icons.Outlined.BookmarkAdd, stringResource(R.string.spoken_bookmark))
    }
}

@Composable
private fun RecordingChip(audio: AudioPlayback, onChoose: (() -> Unit)?) {
    val action = if (onChoose == null) Modifier else Modifier.clickable(
        role = Role.Button, onClickLabel = stringResource(R.string.reader_menu_narration_detail), onClick = onChoose,
    )
    Row(
        Modifier.heightIn(min = 48.dp).clip(CircleShape).then(action).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Headphones, stringResource(R.string.audiobook), Modifier.size(20.dp))
        Column(Modifier.weight(1f, fill = false)) {
            Text(audio.recording.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                audio.recording.sourceLabel, style = MaterialTheme.typography.labelSmall,
                color = LocalContentColor.current.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (onChoose != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudiobookScrubber(playback: AudioPlayback, speed: Float, wholeBook: Boolean, toggle: () -> Unit) {
    val position by playback.position.collectAsStateWithLifecycle()
    val starts = playback.recording.chapterStarts
    val duration = playback.recording.tracks.duration
    val book = remember(duration) { ListeningRange(0, duration) }
    val whole = wholeBook || starts.size == 1
    var dragRange by remember(playback) { mutableStateOf<ListeningRange?>(null) }
    var dragging by remember(playback) { mutableStateOf<Float?>(null) }
    val range = dragRange ?: if (whole) book else ListeningRange.chapter(starts, duration, position)
    val fraction = dragging ?: range.fraction(position)
    val preview = dragging?.let(range::time) ?: position.coerceIn(range.start, range.end)
    val elapsed = DateUtils.formatElapsedTime((preview - range.start) / 1000)
    val left = DateUtils.formatElapsedTime(range.secondsLeft(preview, speed))
    val remaining = stringResource(if (whole) R.string.footer_left_in_book else R.string.footer_left_in_chapter, left)
    val style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
    val ink = LocalContentColor.current
    val colors = SliderDefaults.colors(thumbColor = ink, activeTrackColor = ink, inactiveTrackColor = ink.copy(alpha = 0.2f))
    val label = stringResource(R.string.audiobook)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(elapsed, style = style)
        Slider(
            state = remember(playback) { SliderState(fraction) }.also { it.value = fraction },
            onValueChange = {
                dragRange = range
                dragging = it
            },
            onValueChangeFinished = {
                dragging?.let { playback.seek(range.time(it)) }
                dragging = null
                dragRange = null
            },
            modifier = Modifier.weight(1f).semantics {
                contentDescription = label
                stateDescription = "$elapsed · $remaining"
            },
            colors = colors,
            thumb = { Box(Modifier.size(14.dp).background(ink, CircleShape)) },
            track = { state ->
                SliderDefaults.Track(
                    sliderState = state, colors = colors, drawStopIndicator = null,
                    thumbTrackGapSize = 0.dp, modifier = Modifier.height(4.dp),
                )
            },
        )
        Text("−$left", style = style)
    }
    if (starts.size > 1) {
        val percent = stringResource(R.string.footer_percent, (book.fraction(preview) * 100).toInt())
        val bookLeft = DateUtils.formatElapsedTime(book.secondsLeft(preview, speed))
        val summary = stringResource(R.string.footer_left_in_book, bookLeft)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(
                    enabled = dragging == null, role = Role.Button,
                    onClickLabel = stringResource(if (whole) R.string.audio_seek_chapter else R.string.audio_seek_book),
                    onClick = toggle,
                ).padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (whole) R.string.audio_range_book else R.string.audio_range_chapter),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(Icons.Filled.SwapHoriz, null, Modifier.padding(horizontal = 4.dp).size(18.dp))
            }
            Text("$percent · $summary", style = style, modifier = Modifier.weight(1.5f, fill = false))
        }
    }
}

@Composable
private fun ListeningChapters(session: NarrationSession, here: ReadAloudUi, theme: ReaderTheme) {
    val starts = here.audiobook?.recording?.chapterStarts
    val publication = session.handle.publication
    val order = publication.readingOrder
    val count = starts?.size ?: order.size
    val current = if (starts != null) {
        val time by here.audiobook.position.collectAsStateWithLifecycle()
        starts.indexOfLast { it <= time }.coerceAtLeast(0)
    } else {
        here.utterance?.let { order.indexOfFirstWithHref(it.href) } ?: return
    }
    var choosing by remember(session) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        ControlButton({ session.skipChapter(false) }) {
            Icon(Icons.Filled.SkipPrevious, stringResource(R.string.read_aloud_previous_chapter))
        }
        Row(
            Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.go_to_chapters)) { choosing = true }
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (starts != null) stringResource(R.string.scrubber_chapter_of, current + 1, count)
                else stringResource(R.string.whole_book_sections, current + 1, count),
                style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(Icons.Filled.KeyboardArrowDown, null)
        }
        ControlButton({ session.skipChapter(true) }, enabled = current < count - 1) {
            Icon(Icons.Filled.SkipNext, stringResource(R.string.read_aloud_next_chapter))
        }
    }
    if (choosing) Dialog(onDismissRequest = { choosing = false }) {
        ChromeCard(theme = theme) {
            LazyColumn(
                state = rememberLazyListState(current),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                items(count) { index ->
                    val title = remember(session, index) {
                        if (starts != null) DateUtils.formatElapsedTime(starts[index] / 1000)
                        else resolveChapterTitleForResource(order[index].title, publication.tocTitleFor(order[index]), index)
                    }
                    val label = title?.let { "${index + 1} · $it" }
                        ?: stringResource(R.string.whole_book_sections, index + 1, count)
                    MenuItem(label, index == current) {
                        choosing = false
                        session.selectChapter(index)
                    }
                }
            }
        }
    }
}

/**
 * Play, pause, or the wait for the voice, filled in the page's ink so the
 * one control that matters most is found without looking. While audio is
 * on its way the voice mark takes the icon's place; once playing, the
 * button still pauses. Before the first sentence has landed there is
 * nothing to pause, so it gives up the wait instead. Away from the voice
 * it resumes where the voice stands rather than where the reader is, and
 * its label says so.
 */
@Composable
private fun PlayButton(feature: SpeechReadAloud, here: ReadAloudUi?, waitShown: Boolean, theme: ReaderTheme, away: Boolean) {
    val accent = when {
        LocalEInk.current -> theme.chromeForeground
        theme.background.luminance() < 0.4f -> ReferenceLavenderDark
        else -> ReferenceLavenderLight
    }
    val colors = IconButtonDefaults.filledIconButtonColors(
        containerColor = accent,
        contentColor = theme.background,
    )
    val eInk = LocalEInk.current
    val preparing = stringResource(if (here?.audiobook != null) R.string.audiobook_loading else R.string.read_aloud_preparing)
    when {
        here?.audiobook != null && here.preparing && !here.playing -> {
            Box(
                Modifier.size(PLAY_SIZE).semantics {
                    contentDescription = preparing
                    progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                },
                contentAlignment = Alignment.Center,
            ) { VoiceWait(color = accent) }
        }
        // Nothing heard yet: the first sentence is still on its way.
        here == null || (here.preparing && !here.playing && here.utterance == null) -> Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(PLAY_SIZE)
                .clip(CircleShape)
                .background(accent)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.cancel), onClick = feature::stop)
                .semantics {
                    contentDescription = preparing
                    progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                },
        ) {
            AnimatedVisibility(
                visible = waitShown,
                enter = if (eInk) EnterTransition.None else fadeIn(),
                exit = ExitTransition.None,
            ) {
                VoiceWait(color = theme.background)
            }
        }
        here.playing -> {
            val pause = stringResource(R.string.read_aloud_pause)
            FilledIconButton(
                feature::pause,
                Modifier.size(PLAY_SIZE).semantics {
                    contentDescription = pause
                    if (waitShown) stateDescription = preparing
                },
                colors = colors,
            ) {
                Crossfade(waitShown, animationSpec = if (eInk) snap() else tween(), label = "play-wait") { waiting ->
                    if (waiting) {
                        VoiceWait(color = theme.background)
                    } else {
                        Icon(Icons.Filled.Pause, null, Modifier.size(24.dp))
                    }
                }
            }
        }
        else -> FilledIconButton(feature::resume, Modifier.size(PLAY_SIZE), colors = colors) {
            val label = stringResource(
                if (away) R.string.read_aloud_resume_listening else R.string.read_aloud_resume,
            )
            Icon(Icons.Filled.PlayArrow, label, Modifier.size(24.dp))
        }
    }
}

/** Which way out of a [ReadAloudProblem]: what the listener can do about it. */
private enum class ProblemAction { Retry, Skip, ChooseVoice, Settings }

/** What a notice leaves to be done about it, in the order they are offered. */
private fun ReadAloudNotice.answers(): List<ProblemAction> = when (this) {
    ReadAloudNotice.Network, ReadAloudNotice.Service, ReadAloudNotice.Output -> listOf(ProblemAction.Retry)
    ReadAloudNotice.RateLimited -> listOf(ProblemAction.Retry, ProblemAction.ChooseVoice)
    ReadAloudNotice.TranslationFailed -> listOf(ProblemAction.Retry, ProblemAction.Skip)
    ReadAloudNotice.InvalidVoice -> listOf(ProblemAction.ChooseVoice)
    ReadAloudNotice.InvalidKey,
    ReadAloudNotice.TermsRequired,
    ReadAloudNotice.NoSpeech,
    ReadAloudNotice.NotSetUp -> listOf(ProblemAction.Settings)
    ReadAloudNotice.SelectionNotFound, ReadAloudNotice.Unavailable, ReadAloudNotice.AudiobookUnavailable -> emptyList()
}

/**
 * What went wrong, said once to a screen reader, and what can be done
 * about it. It stays over the page, with the chrome up or down, until one
 * of its answers is taken.
 */
@Composable
private fun ProblemCard(
    problem: ReadAloudProblem,
    theme: ReaderTheme,
    host: String,
    canRetry: Boolean,
    onAction: (ProblemAction) -> Unit,
    onDismiss: () -> Unit,
) {
    // Nothing to retry while no session is left to resume.
    val actions = problem.notice.answers().filter { it != ProblemAction.Retry || canRetry }
    ChromeCard(theme = theme) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    text = stringResource(problem.notice.message(), host),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = 12.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
                ControlButton(onDismiss) {
                    Icon(Icons.Filled.Close, stringResource(R.string.dismiss))
                }
            }
            if (actions.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(bottom = 4.dp),
                ) {
                    actions.forEach { action ->
                        Text(
                            text = stringResource(action.label),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clickable(role = Role.Button) { onAction(action) }
                                .padding(horizontal = 12.dp, vertical = 14.dp),
                        )
                    }
                }
            }
        }
    }
}

private val ProblemAction.label: Int
    get() = when (this) {
        ProblemAction.Retry -> R.string.read_aloud_settings_server_retry
        ProblemAction.Skip -> R.string.read_aloud_problem_skip
        ProblemAction.ChooseVoice -> R.string.read_aloud_change_voice
        ProblemAction.Settings -> R.string.settings
    }

/**
 * Whether to show the wait for the voice: only once it has lasted, so a
 * quick voice never flashes it, and kept a moment after, so the hand-off
 * from one wait to the next does not blink.
 */
@Composable
private fun rememberWaitShown(preparing: Boolean): Boolean {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(preparing) {
        delay(if (preparing) WAIT_SHOW_MS else WAIT_HIDE_MS)
        shown = preparing
    }
    return shown
}

/**
 * Which voice is reading, and in what language: the session's, whatever
 * the settings now hold. Under it, the service and model it reads with;
 * a voice or model change from the settings moves the session along, and
 * a service change ends it. A tap opens the voice sheet to change either.
 */
@Composable
private fun VoiceChip(feature: SpeechReadAloud, bookId: String, modifier: Modifier, onClick: () -> Unit) {
    val service by feature.service.collectAsStateWithLifecycle(null)
    val choice by remember(feature, bookId) { feature.sessionChoice(bookId) }.collectAsStateWithLifecycle(null)
    val locale = LocalConfiguration.current.locales[0]
    val name = choice?.let { service?.voiceLabel(it.voice) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .widthIn(min = 48.dp)
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(R.string.read_aloud_change_voice),
                onClick = onClick,
            )
            .padding(horizontal = 8.dp),
    ) {
        val reading = choice
        val source = service
        if (name == null || reading == null || source == null) {
            Icon(Icons.Outlined.RecordVoiceOver, stringResource(R.string.read_aloud_change_voice))
            return@Row
        }
        Icon(source.icon, contentDescription = null, modifier = Modifier.size(20.dp))
        // The text, and the same without the flag for a screen reader.
        val text = "$name · ${VoiceLabel.languageLabel(reading.language, locale)}"
        val spoken = "$name · ${Locale.forLanguageTag(reading.language).getDisplayName(locale)}"
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { contentDescription = spoken },
            )
            Text(
                text = source.sourceLabel(),
                style = MaterialTheme.typography.labelSmall,
                color = LocalContentColor.current.copy(alpha = 0.7f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = LocalContentColor.current.copy(alpha = 0.6f),
        )
    }
}

/** Picks how fast the book is read, heard at once. */
@Composable
private fun SpeedButton(feature: SpeechReadAloud, audio: AudioPlayback?) {
    val speed by feature.speed.collectAsStateWithLifecycle()
    val locale = LocalConfiguration.current.locales[0]
    val description = stringResource(if (audio != null) R.string.audiobook_speed else R.string.read_aloud_speed)
    var open by remember(audio) { mutableStateOf(false) }
    Box {
        TextControlButton(description, { open = true }) {
            Text(
                stringResource(R.string.read_aloud_speed_value, ReadAloudSpeed.number(speed, locale)),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (audio != null) {
            if (open) AudiobookSpeedSheet(speed, feature::setSpeed, onDismiss = { open = false })
        } else DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ReadAloudSpeed.PRESETS.forEach { step ->
                MenuItem(
                    stringResource(R.string.read_aloud_speed_value, ReadAloudSpeed.number(step, locale, preset = true)),
                    step == speed,
                ) {
                    open = false
                    feature.setSpeed(step)
                }
            }
        }
    }
}

/** Sets when reading aloud pauses by itself, showing the minutes left once set. */
@Composable
private fun PlaybackMenu(feature: SpeechReadAloud) {
    val timer by feature.sleepTimer.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(timer) {
        while (timer is SleepTimer.Timed) {
            now = SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }
    var open by remember { mutableStateOf(false) }
    Box {
        TextControlButton(stringResource(R.string.read_aloud_sleep_timer), { open = true }) {
            when (val set = timer) {
                null -> Icon(Icons.Outlined.Bedtime, contentDescription = null)
                SleepTimer.EndOfChapter -> Text(
                    stringResource(R.string.read_aloud_sleep_chapter_end),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = SLEEP_LABEL_MAX),
                )
                is SleepTimer.Timed -> Text(
                    stringResource(R.string.read_aloud_sleep_left, set.minutesLeft(now)),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = SLEEP_LABEL_MAX),
                )
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            MenuItem(stringResource(R.string.read_aloud_sleep_off), timer == null) {
                open = false
                feature.setSleepTimer(null)
            }
            MenuItem(stringResource(R.string.read_aloud_sleep_end_of_chapter), timer == SleepTimer.EndOfChapter) {
                open = false
                feature.setSleepTimerToChapterEnd()
            }
            SleepTimer.CHOICES.forEach { minutes ->
                MenuItem(pluralStringResource(R.plurals.read_aloud_sleep_minutes, minutes, minutes), (timer as? SleepTimer.Timed)?.minutes == minutes) {
                    open = false
                    feature.setSleepTimer(minutes)
                }
            }
        }
    }
}

@Composable
internal fun MenuItem(label: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        modifier = Modifier.semantics { this.selected = selected },
        text = { Text(label) },
        onClick = onClick,
        trailingIcon = if (selected) {
            { Icon(Icons.Filled.Check, contentDescription = null) }
        } else {
            null
        },
    )
}

/** A control showing text, which an icon-sized button would clip. */
@Composable
private fun TextControlButton(description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 8.dp),
    ) {
        content()
    }
}

@Composable
private fun ControlButton(onClick: () -> Unit, enabled: Boolean = true, content: @Composable () -> Unit) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = LocalContentColor.current,
            disabledContentColor = LocalContentColor.current.copy(alpha = 0.38f),
        ),
        content = content,
    )
}

/** Gives up the wait for the voice, as a labelled action beside it. */
@Composable
private fun CancelAction(onClick: () -> Unit) {
    Text(
        text = stringResource(R.string.cancel),
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 14.dp),
    )
}

private fun ReadAloudNotice.message(): Int = when (this) {
    ReadAloudNotice.Network -> R.string.read_aloud_notice_network
    ReadAloudNotice.RateLimited -> R.string.read_aloud_notice_rate_limited
    ReadAloudNotice.Service -> R.string.read_aloud_notice_service
    ReadAloudNotice.Output -> R.string.read_aloud_notice_output
    ReadAloudNotice.InvalidKey -> R.string.read_aloud_notice_invalid_key
    ReadAloudNotice.InvalidVoice -> R.string.read_aloud_notice_invalid_voice
    ReadAloudNotice.TermsRequired -> R.string.read_aloud_notice_terms_required
    ReadAloudNotice.NoSpeech -> R.string.read_aloud_notice_no_speech
    ReadAloudNotice.NotSetUp -> R.string.read_aloud_notice_not_set_up
    ReadAloudNotice.SelectionNotFound -> R.string.read_aloud_notice_selection_not_found
    ReadAloudNotice.Unavailable -> R.string.read_aloud_notice_unavailable
    ReadAloudNotice.AudiobookUnavailable -> R.string.audiobook_unavailable
    ReadAloudNotice.TranslationFailed -> R.string.read_aloud_notice_translation_failed
}

private const val NOTICE_MS = 5_000L

private const val WAIT_SHOW_MS = 400L

private const val WAIT_HIDE_MS = 150L

private val PLAY_SIZE = 60.dp

// Long enough for "12 min", short enough that a translated "end of chapter" leaves the row its other controls.
private val SLEEP_LABEL_MAX = 72.dp
