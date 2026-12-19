package com.chmouel.liseur.tts

import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreTime
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chmouel.liseur.R
import com.chmouel.liseur.audiobook.AudioPlayback
import com.chmouel.liseur.audiobook.ListeningRange
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.reader.chrome.ChromeCard
import com.chmouel.liseur.ui.library.BookCover
import kotlinx.coroutines.launch
import org.readium.r2.shared.publication.Locator

@Composable
internal fun AudiobookPlayer(
    feature: SpeechReadAloud,
    session: NarrationSession,
    here: ReadAloudUi,
    audio: AudioPlayback,
    theme: ReaderTheme,
    book: Book?,
    authors: List<String>,
    availableHeight: Dp,
    waiting: Boolean,
    away: Boolean,
    onReturnToVoice: () -> Unit,
    settlePlace: suspend () -> Unit,
    onChooseNarration: (() -> Unit)?,
    onBookmark: (Locator) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val mode = audio.presentation
    val recording = audio.recording
    val returnToVoice: @Composable () -> Unit = {
        ControlButton(onReturnToVoice, enabled = here.utterance != null) {
            Icon(Icons.Filled.MyLocation, stringResource(R.string.read_aloud_return_to_voice))
        }
    }
    if (mode.collapsed) {
        ChromeCard(theme) {
            MiniPlayer(audio, book, onExpand = { scope.launch { audio.expand(settlePlace = settlePlace) } }) {
                if (away) returnToVoice()
                PlayButton(feature, here, waiting, theme, away, 48.dp)
            }
        }
        return
    }

    val full = mode.fullScreen
    val context = LocalContext.current
    val speed by feature.speed.collectAsStateWithLifecycle()
    val canUndo by session.listeningMoves.canUndo.collectAsStateWithLifecycle()
    val tools: @Composable () -> Unit = {
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) {
                    scope.launch {
                        audio.expand(listenOnly = !full, settlePlace = settlePlace)
                        if (full) {
                            if (session.ui.value.utterance != null) onReturnToVoice()
                            else Toast.makeText(context, R.string.audiobook_no_match, Toast.LENGTH_SHORT).show()
                        }
                    }
                }.padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (full) Icons.AutoMirrored.Outlined.MenuBook else Icons.Outlined.Headphones, null, Modifier.size(20.dp))
                Text(
                    stringResource(if (full) R.string.audiobook_read_along else R.string.audiobook_listen_only),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SpeedButton(feature, audio)
                PlaybackMenu(feature)
                if (canUndo) {
                    ControlButton(session.listeningMoves::undo) {
                        Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.undo))
                    }
                } else {
                    SpokenBookmarkButton(session, here, onBookmark)
                }
            }
        }
    }
    val collapse: @Composable () -> Unit = {
        ControlButton(audio::collapse) {
            Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.audiobook_collapse), Modifier.size(32.dp))
        }
    }
    val backward: @Composable () -> Unit = { SkipButton(audio, forward = false) }
    val play: @Composable () -> Unit = {
        PlayButton(feature, here, waiting, theme, away, if (full) 80.dp else 56.dp)
    }
    val forward: @Composable () -> Unit = { SkipButton(audio, forward = true) }
    val stop: @Composable () -> Unit = {
        ControlButton(feature::stop) {
            Icon(Icons.Filled.Stop, stringResource(R.string.audiobook_stop))
        }
    }
    val transport: @Composable () -> Unit = {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)) {
            if (maxWidth < 320.dp) {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        collapse()
                        play()
                        stop()
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        backward()
                        forward()
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    collapse()
                    backward()
                    play()
                    forward()
                    stop()
                }
            }
        }
    }
    if (!full) {
        ChromeCard(theme) {
            Column(Modifier.heightIn(max = (availableHeight * 0.48f).coerceAtLeast(168.dp))) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    tools()
                    Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val choose = if (onChooseNarration == null) Modifier else Modifier.clickable(
                            role = Role.Button, onClickLabel = stringResource(R.string.audiobook_choose),
                            onClick = onChooseNarration,
                        )
                        Row(
                            Modifier.weight(1f).heightIn(min = 48.dp).then(choose),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Artwork(book, 32.dp)
                            Text(recording.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (here.chapters) Box(Modifier.weight(1f)) {
                            ListeningChapters(session, here, theme, compact = true)
                        }
                        returnToVoice()
                    }
                    AudiobookScrubber(audio, speed, full = false)
                }
                transport()
            }
        }
    } else {
        Surface(Modifier.fillMaxSize(), color = theme.background, contentColor = theme.chromeForeground) {
            BoxWithConstraints(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp)) {
                val wide = maxWidth > maxHeight && maxWidth >= 540.dp
                val wrappedTransport = maxWidth - 8.dp < 320.dp
                val transportHeight = if (wrappedTransport) 144.dp else 92.dp
                val contentHeight = (maxHeight - transportHeight).coerceAtLeast(0.dp)
                val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                val width = if (wide) minOf(maxWidth * 0.34f, maxHeight * 0.56f, 320.dp)
                    else minOf(maxWidth * 0.58f, maxHeight * 0.36f, 320.dp) / fontScale
                val details: @Composable () -> Unit = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            recording.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            (authors + recording.sourceLabel).filter(String::isNotBlank).joinToString(" · "),
                            color = LocalContentColor.current.copy(alpha = 0.72f),
                            style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    if (wide) Box(Modifier.weight(0.38f), contentAlignment = Alignment.Center) {
                        Artwork(book, width)
                    }
                    Box(Modifier.weight(0.62f), contentAlignment = Alignment.Center) {
                        Column(Modifier.widthIn(max = 520.dp).fillMaxSize()) {
                            // Even at large type sizes the main controls stay in reach.
                            Column(
                                Modifier.weight(1f).verticalScroll(rememberScrollState())
                                    .heightIn(min = contentHeight),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.SpaceBetween,
                            ) {
                                tools()
                                if (!wide) Artwork(book, width)
                                details()
                                Column {
                                    if (here.chapters) ListeningChapters(session, here, theme)
                                    AudiobookScrubber(audio, speed, full = true)
                                }
                            }
                            transport()
                        }
                    }
                }
            }
        }
    }
}

private val skipDurations = listOf(5, 10, AudioPlayback.DEFAULT_SKIP_SECONDS, 30, 60)

@Composable
private fun SkipButton(audio: AudioPlayback, forward: Boolean) {
    var open by remember(audio) { mutableStateOf(false) }
    val highlight by animateFloatAsState(if (open) 0.12f else 0f, label = "skipHighlight")
    val label = if (forward) R.string.audiobook_forward else R.string.audiobook_backward
    Box {
        Box(
            Modifier.widthIn(min = 48.dp).height(48.dp).clip(CircleShape)
                .background(LocalContentColor.current.copy(alpha = highlight))
                .combinedClickable(
                    role = Role.Button,
                    onClick = { audio.skipSeconds(forward) },
                    onLongClickLabel = stringResource(R.string.audiobook_choose_skip),
                    onLongClick = { open = true },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(1.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (forward) Icons.Filled.FastForward else Icons.Filled.FastRewind,
                    stringResource(label, AudioPlayback.DEFAULT_SKIP_SECONDS),
                    Modifier.size(16.dp),
                )
                Text(
                    AudioPlayback.DEFAULT_SKIP_SECONDS.toString(),
                    style = MaterialTheme.typography.labelSmall,
                )
                Icon(Icons.Filled.MoreTime, null, Modifier.size(12.dp))
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (seconds in skipDurations) {
                DropdownMenuItem(
                    text = { Text(stringResource(label, seconds)) },
                    onClick = {
                        open = false
                        audio.skipSeconds(forward, seconds)
                    },
                )
            }
        }
    }
}

@Composable
private fun Artwork(book: Book?, width: Dp) {
    val modifier = Modifier.width(width).aspectRatio(0.67f)
    if (book != null) {
        BookCover(book, modifier, RoundedCornerShape(if (width < 64.dp) 4.dp else 12.dp))
    } else {
        Icon(Icons.Outlined.Headphones, null, modifier)
    }
}

@Composable
private fun MiniPlayer(audio: AudioPlayback, book: Book?, onExpand: () -> Unit, controls: @Composable () -> Unit) {
    val position by audio.position.collectAsStateWithLifecycle()
    val starts = audio.recording.chapterStarts
    val range = ListeningRange.chapter(starts, audio.recording.tracks.duration, position)
    val chapter = if (starts.size > 1) {
        stringResource(R.string.scrubber_chapter_of, starts.binarySearch(range.start) + 1, starts.size)
    } else stringResource(R.string.audiobook)
    val expand = stringResource(R.string.audiobook_expand)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = expand, onClick = onExpand)
            .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(book, 34.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(audio.recording.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val elapsed = DateUtils.formatElapsedTime((position - range.start) / 1000)
            Text("$chapter · $elapsed", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val ink = LocalContentColor.current
            LinearProgressIndicator(
                progress = { range.fraction(position) }, modifier = Modifier.fillMaxWidth(),
                color = ink, trackColor = ink.copy(alpha = 0.2f), drawStopIndicator = {},
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) { controls() }
        Icon(Icons.Filled.KeyboardArrowUp, expand)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudiobookScrubber(playback: AudioPlayback, speed: Float, full: Boolean) {
    val position by playback.position.collectAsStateWithLifecycle()
    val starts = playback.recording.chapterStarts
    val duration = playback.recording.tracks.duration
    val book = remember(duration) { ListeningRange(0, duration) }
    val whole = (full && playback.presentation.wholeBook) || starts.size == 1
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
    if (full && starts.size > 1) {
        val percent = stringResource(R.string.footer_percent, (book.fraction(preview) * 100).toInt())
        val bookLeft = DateUtils.formatElapsedTime(book.secondsLeft(preview, speed))
        val summary = stringResource(R.string.footer_left_in_book, bookLeft)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(
                    enabled = dragging == null, role = Role.Button,
                    onClickLabel = stringResource(if (whole) R.string.audio_seek_chapter else R.string.audio_seek_book),
                    onClick = { playback.presentation = playback.presentation.copy(wholeBook = !whole) },
                ).padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (whole) R.string.audio_range_book else R.string.audio_range_chapter),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                )
                Icon(Icons.Filled.SwapHoriz, null, Modifier.padding(horizontal = 4.dp).size(18.dp))
            }
            Text("$percent · $summary", style = style, modifier = Modifier.weight(1f, fill = false))
        }
    }
}
