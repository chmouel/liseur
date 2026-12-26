package com.chmouel.liseur.tts

import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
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
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreTime
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.RecordVoiceOver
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import com.chmouel.liseur.readaloud.ListeningPlayerState
import com.chmouel.liseur.readaloud.MiniTimeMode
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.reader.chrome.ChromeCard
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.library.BookCover
import kotlinx.coroutines.launch
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.indexOfFirstWithHref

@Composable
internal fun ListeningPlayer(
    feature: SpeechReadAloud,
    session: NarrationSession,
    here: ReadAloudUi,
    player: ListeningPlayerState,
    theme: ReaderTheme,
    book: Book?,
    authors: List<String>,
    availableHeight: Dp,
    waiting: Boolean,
    away: Boolean,
    onReturnToVoice: () -> Unit,
    onReadFromHere: (() -> Unit)?,
    settlePlace: suspend () -> Unit,
    onChooseNarration: (() -> Unit)?,
    onChooseVoice: () -> Unit,
    onBookmark: (Locator) -> Unit,
    onRecap: (() -> Unit)?,
    onOpenBookInfo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val audio = here.audiobook
    val mode = player.presentation
    val bookTitle = book?.title?.takeIf(String::isNotBlank)
        ?: session.handle.publication.metadata.title?.takeIf(String::isNotBlank)
        ?: stringResource(R.string.reader_menu_read_aloud)
    val title = audio?.recording?.title ?: bookTitle
    val returnToVoice: @Composable () -> Unit = {
        ControlButton(onReturnToVoice, enabled = here.utterance != null) {
            Icon(Icons.Filled.MyLocation, stringResource(R.string.read_aloud_return_to_voice))
        }
    }
    if (mode.collapsed) {
        ChromeCard(theme, modifier = modifier) {
            MiniPlayer(
                feature = feature,
                session = session,
                here = here,
                player = player,
                title = title,
                book = book,
                theme = theme,
                onExpand = {
                    scope.launch {
                        player.expand(settlePlace = settlePlace)
                    }
                },
                onOpenBookInfo = onOpenBookInfo,
            ) {
                if (away) returnToVoice()
                var sleepMenu by remember { mutableStateOf(false) }
                Box {
                    PlayButton(
                        feature, here, waiting, theme, away, 48.dp,
                        onLongClickLabel = stringResource(R.string.read_aloud_sleep_timer),
                        onLongClick = { sleepMenu = true },
                    )
                    SleepTimerMenu(feature, sleepMenu) { sleepMenu = false }
                }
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
                Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button) {
                    scope.launch {
                        player.expand(listenOnly = !full, settlePlace = settlePlace)
                        if (full) {
                            if (session.ui.value.utterance != null) onReturnToVoice()
                            else if (audio != null) Toast.makeText(context, R.string.audiobook_no_match, Toast.LENGTH_SHORT).show()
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
            FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
                onRecap?.let { RecapButton(it, enabled = here.canRecap) }
                SpeedButton(feature, audio)
                PlaybackMenu(feature)
                // Kept mounted when unavailable so the row does not wrap and reflow the page
                ControlButton(session.listeningMoves::undo, enabled = canUndo) {
                    Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.undo))
                }
                SpokenBookmarkButton(session, onBookmark)
            }
        }
    }
    val collapse: @Composable () -> Unit = {
        ControlButton(player::collapse) {
            Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.audiobook_collapse), Modifier.size(32.dp))
        }
    }
    val backward: @Composable () -> Unit = {
        if (audio != null) {
            SkipButton(audio, forward = false)
        } else {
            ControlButton(feature::skipBackward) {
                Icon(Icons.Filled.FastRewind, stringResource(R.string.read_aloud_previous_sentence))
            }
        }
    }
    val play: @Composable () -> Unit = {
        PlayButton(feature, here, waiting, theme, away, if (full) 80.dp else 56.dp)
    }
    val forward: @Composable () -> Unit = {
        if (audio != null) {
            SkipButton(audio, forward = true)
        } else {
            ControlButton(feature::skipForward) {
                Icon(Icons.Filled.FastForward, stringResource(R.string.read_aloud_next_sentence))
            }
        }
    }
    val stop: @Composable () -> Unit = {
        val stopLabel = when {
            audio != null -> R.string.audiobook_stop
            here.preparing -> R.string.cancel
            else -> R.string.read_aloud_stop
        }
        ControlButton(feature::stop) {
            Icon(Icons.Filled.Stop, stringResource(stopLabel))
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
        ChromeCard(theme, modifier = modifier) {
            Column(Modifier.heightIn(max = (availableHeight * 0.48f).coerceAtLeast(168.dp))) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    tools()
                    Row(
                        Modifier.padding(start = if (audio != null) 16.dp else 8.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (audio != null) {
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
                                Text(audio.recording.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        } else {
                            Box(Modifier.weight(1f)) {
                                VoiceChip(feature, here.bookId, Modifier, onChooseVoice)
                            }
                        }
                        if (here.chapters) Box(Modifier.weight(1f)) {
                            ListeningChapters(session, here, theme, compact = true)
                        }
                        returnToVoice()
                    }
                    if (audio != null) {
                        AudiobookScrubber(audio, speed, full = false)
                    } else {
                        TtsProgress(here, away = away, onReadFromHere = onReadFromHere)
                    }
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
                            title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        if (audio != null) {
                            Text(
                                (authors + audio.recording.sourceLabel).filter(String::isNotBlank).joinToString(" · "),
                                color = LocalContentColor.current.copy(alpha = 0.72f),
                                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            val voice = voiceLabel(feature, here.bookId)
                            val shown = (authors + listOfNotNull(voice?.first)).filter(String::isNotBlank).joinToString(" · ")
                            val spoken = (authors + listOfNotNull(voice?.second)).filter(String::isNotBlank).joinToString(" · ")
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .widthIn(min = 48.dp)
                                    .clip(CircleShape)
                                    .clickable(
                                        role = Role.Button,
                                        onClickLabel = stringResource(R.string.read_aloud_change_voice),
                                        onClick = onChooseVoice,
                                    )
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                if (shown.isNotEmpty()) {
                                    Text(
                                        shown,
                                        color = LocalContentColor.current.copy(alpha = 0.72f),
                                        style = MaterialTheme.typography.bodyMedium,
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.semantics { contentDescription = spoken },
                                    )
                                } else {
                                    Icon(
                                        Icons.Outlined.RecordVoiceOver,
                                        stringResource(R.string.read_aloud_change_voice),
                                        tint = LocalContentColor.current.copy(alpha = 0.72f),
                                    )
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    if (wide) Box(Modifier.weight(0.38f), contentAlignment = Alignment.Center) {
                        Artwork(book, width)
                    }
                    Box(Modifier.weight(0.62f), contentAlignment = Alignment.Center) {
                        Column(Modifier.widthIn(max = 520.dp).fillMaxSize()) {
                            // Even at large type sizes the main controls stay in reach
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
                                    if (audio != null) {
                                        AudiobookScrubber(audio, speed, full = true)
                                    } else {
                                        TtsProgress(here, away = false, onReadFromHere = null)
                                    }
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

@Composable
private fun TtsProgress(here: ReadAloudUi, away: Boolean, onReadFromHere: (() -> Unit)?) {
    val progression = (here.utterance?.locations?.progression?.toFloat() ?: 0f).coerceIn(0f, 1f)
    val label = stringResource(R.string.footer_field_percent_chapter)
    val ink = LocalContentColor.current
    // Fixed minimum height keeps detaching from the voice from reflowing the page
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp)) {
        val actionMax = maxWidth * 0.72f
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LinearProgressIndicator(
                progress = { progression },
                modifier = Modifier.weight(1f).semantics { contentDescription = label },
                color = ink,
                trackColor = ink.copy(alpha = 0.2f),
                drawStopIndicator = {},
            )
            if (away && onReadFromHere != null) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .widthIn(max = actionMax)
                        .heightIn(min = 48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onReadFromHere)
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.read_aloud_from_this_page),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.footer_percent, (progression * 100).toInt()),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                )
            }
        }
    }
}

private val skipDurations = listOf(5, 10, AudioPlayback.DEFAULT_SKIP_SECONDS, 30, 60)

@Composable
private fun SkipButton(audio: AudioPlayback, forward: Boolean) {
    var open by remember(audio) { mutableStateOf(false) }
    val eInk = LocalEInk.current
    val highlight by animateFloatAsState(
        targetValue = if (open) 0.12f else 0f,
        animationSpec = if (eInk) snap() else spring(),
        label = "skipHighlight",
    )
    val label = if (forward) R.plurals.audiobook_forward else R.plurals.audiobook_backward
    val defaultDescription = pluralStringResource(label, AudioPlayback.DEFAULT_SKIP_SECONDS, AudioPlayback.DEFAULT_SKIP_SECONDS)
    Box {
        Box(
            Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).clip(CircleShape)
                .background(LocalContentColor.current.copy(alpha = highlight))
                .combinedClickable(
                    role = Role.Button,
                    onClick = { audio.skipSeconds(forward) },
                    onLongClickLabel = stringResource(R.string.audiobook_choose_skip),
                    onLongClick = { open = true },
                )
                .semantics { contentDescription = defaultDescription }
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(1.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (forward) Icons.Filled.FastForward else Icons.Filled.FastRewind,
                    null,
                    Modifier.size(16.dp),
                )
                Text(
                    AudioPlayback.DEFAULT_SKIP_SECONDS.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.clearAndSetSemantics {},
                )
                Icon(Icons.Filled.MoreTime, null, Modifier.size(12.dp))
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (seconds in skipDurations) {
                DropdownMenuItem(
                    text = { Text(pluralStringResource(label, seconds, seconds)) },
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
private fun MiniPlayer(
    feature: SpeechReadAloud,
    session: NarrationSession,
    here: ReadAloudUi,
    player: ListeningPlayerState,
    title: String,
    book: Book?,
    theme: ReaderTheme,
    onExpand: () -> Unit,
    onOpenBookInfo: () -> Unit,
    controls: @Composable () -> Unit,
) {
    val audio = here.audiobook
    val subtitle: String
    val subtitleA11y: String?
    val fraction: Float
    var cycleTime: (() -> Unit)? = null
    if (audio != null) {
        val speed by feature.speed.collectAsStateWithLifecycle()
        val position by audio.position.collectAsStateWithLifecycle()
        val starts = audio.recording.chapterStarts
        val hasChapters = starts.size > 1
        val mode = player.presentation.miniTimeMode.effective(hasChapters)
        val chapterRange = ListeningRange.chapter(starts, audio.recording.tracks.duration, position)
        val bookRange = ListeningRange(0, audio.recording.tracks.duration)
        val activeRange = if (mode.isBook) bookRange else chapterRange
        val chapterLabel = if (hasChapters) {
            stringResource(R.string.scrubber_chapter_of, starts.binarySearch(chapterRange.start) + 1, starts.size)
        } else {
            stringResource(R.string.audiobook)
        }
        val scopeLabel = if (mode.isBook) stringResource(R.string.audio_range_book) else chapterLabel
        val timeText: String
        when (mode) {
            MiniTimeMode.RemainingChapter -> {
                val left = DateUtils.formatElapsedTime(chapterRange.secondsLeft(position, speed))
                timeText = "−$left"
                subtitleA11y = if (hasChapters) {
                    "$chapterLabel, ${stringResource(R.string.footer_left_in_chapter, left)}"
                } else {
                    "$chapterLabel, ${stringResource(R.string.footer_left_in_book, left)}"
                }
            }
            MiniTimeMode.ElapsedChapter -> {
                val elapsed = DateUtils.formatElapsedTime(chapterRange.elapsedSeconds(position))
                timeText = elapsed
                subtitleA11y = "$chapterLabel, ${stringResource(R.string.audiobook_elapsed, elapsed)}"
            }
            MiniTimeMode.RemainingBook -> {
                val left = DateUtils.formatElapsedTime(bookRange.secondsLeft(position, speed))
                timeText = "−$left"
                subtitleA11y = stringResource(R.string.footer_left_in_book, left)
            }
            MiniTimeMode.ElapsedBook -> {
                val elapsed = DateUtils.formatElapsedTime(bookRange.elapsedSeconds(position))
                timeText = elapsed
                subtitleA11y = "$scopeLabel, ${stringResource(R.string.audiobook_elapsed, elapsed)}"
            }
        }
        subtitle = "$scopeLabel · $timeText"
        fraction = activeRange.fraction(position)
        cycleTime = { player.presentation = player.presentation.copy(miniTimeMode = mode.next(hasChapters)) }
    } else {
        val order = session.handle.publication.readingOrder
        val current = here.utterance?.let { order.indexOfFirstWithHref(it.href) }?.takeIf { it >= 0 }
        val section = if (order.size > 1 && current != null) {
            stringResource(R.string.whole_book_sections, current + 1, order.size)
        } else null
        val progression = (here.utterance?.locations?.progression?.toFloat() ?: 0f).coerceIn(0f, 1f)
        val percent = stringResource(R.string.footer_percent, (progression * 100).toInt())
        subtitle = listOfNotNull(section, percent).joinToString(" · ")
        subtitleA11y = null
        fraction = progression
    }
    val expand = stringResource(R.string.audiobook_expand)
    var choosingChapter by remember(session) { mutableStateOf(false) }
    if (choosingChapter) ChapterPicker(session, here, theme) { choosingChapter = false }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = expand, onClick = onExpand)
            .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.clip(RoundedCornerShape(4.dp)).combinedClickable(
                role = Role.Button,
                onClickLabel = expand,
                onClick = onExpand,
                onLongClickLabel = stringResource(R.string.reader_menu_book_info),
                onLongClick = onOpenBookInfo,
            ).semantics { contentDescription = title },
        ) { Artwork(book, 34.dp) }
        val chapterPress = if (here.chapters) Modifier.combinedClickable(
            role = Role.Button,
            onClickLabel = expand,
            onClick = onExpand,
            onLongClickLabel = stringResource(R.string.go_to_chapters),
            onLongClick = { choosingChapter = true },
        ) else Modifier
        Column(Modifier.weight(1f).then(chapterPress), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.combinedClickable(
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.reader_menu_book_info),
                    onClick = onOpenBookInfo,
                    onLongClickLabel = if (here.chapters) stringResource(R.string.go_to_chapters) else null,
                    onLongClick = if (here.chapters) {
                        { choosingChapter = true }
                    } else {
                        null
                    },
                ),
            )
            val subtitleModifier = if (cycleTime != null && subtitleA11y != null) {
                Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.audiobook_cycle_time),
                        onClick = cycleTime,
                        onLongClickLabel = if (here.chapters) stringResource(R.string.go_to_chapters) else null,
                        onLongClick = if (here.chapters) {
                            { choosingChapter = true }
                        } else {
                            null
                        },
                    )
                    .padding(vertical = 2.dp)
                    .clearAndSetSemantics { contentDescription = subtitleA11y }
            } else {
                Modifier
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = subtitleModifier,
            )
            val ink = LocalContentColor.current
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth(),
                color = ink,
                trackColor = ink.copy(alpha = 0.2f),
                drawStopIndicator = {},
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
    val whole = (full && playback.player.presentation.wholeBook) || starts.size == 1
    var dragRange by remember(playback) { mutableStateOf<ListeningRange?>(null) }
    var dragging by remember(playback) { mutableStateOf<Float?>(null) }
    val range = dragRange ?: if (whole) book else ListeningRange.chapter(starts, duration, position)
    val fraction = dragging ?: range.fraction(position)
    val preview = dragging?.let(range::time) ?: position.coerceIn(range.start, range.end)
    val elapsed = DateUtils.formatElapsedTime(range.elapsedSeconds(preview))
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
                    onClick = { playback.player.presentation = playback.player.presentation.copy(wholeBook = !whole) },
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
