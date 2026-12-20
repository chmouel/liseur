package com.chmouel.liseur.tts

import android.os.SystemClock
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chmouel.liseur.R
import com.chmouel.liseur.audiobook.AudioPlayback
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.readaloud.ReadAloudNotice
import com.chmouel.liseur.readaloud.ReadAloudProblem
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.readaloud.spokenBookmark
import com.chmouel.liseur.reader.chrome.ChromeCard
import com.chmouel.liseur.reader.chrome.ChromePill
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.reading.ReferenceLavenderDark
import com.chmouel.liseur.ui.reading.ReferenceLavenderLight
import com.chmouel.liseur.ui.windowHeight
import java.util.Locale
import kotlinx.coroutines.delay
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.indexOfFirstWithHref

@Composable
internal fun ReadAloudPlayer(
    feature: SpeechReadAloud,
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
    val here = key(narration) { narration?.ui?.collectAsStateWithLifecycle()?.value }
    val context = LocalContext.current
    val problem by feature.problem.collectAsStateWithLifecycle()
    val shown = problem?.takeIf { it.bookId == bookId }
    var notice by remember { mutableStateOf<ReadAloudNotice?>(null) }
    // A book still playing in the background speaks only in its own reader.
    LaunchedEffect(feature, bookId) {
        feature.notices.collect {
            if (it.bookId != bookId) return@collect
            // A failed recording takes its full-screen player away with it.
            if (it.notice == ReadAloudNotice.AudiobookUnavailable) {
                Toast.makeText(context, R.string.audiobook_unavailable, Toast.LENGTH_SHORT).show()
            } else notice = it.notice
        }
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
    val waitShown = rememberWaitShown(starting || here?.preparing == true)
    val audio = here?.audiobook
    val player = here?.player
    val recap: (() -> Unit)? = if (onRecap != null && narration != null &&
        (audio == null || here.transcript != null)
    ) {
        {
            val ui = narration.ui.value
            if (ui.canRecap) {
                narration.pause()
                onRecap(ui)
            }
        }
    } else null
    val overlays: @Composable () -> Unit = {
        val service by feature.service.collectAsStateWithLifecycle(null)
        if (audio == null) service?.AccessPrompt(theme)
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
        AnimatedVisibility(
            visible = waitShown && notice == null && shown == null && starting,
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
                            text = stringResource(R.string.read_aloud_preparing),
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    CancelAction(feature::stop)
                }
            }
        }
    }
    if (narration != null && here != null && player != null && player.presentation.fullScreen) {
        Box(modifier) {
            ListeningPlayer(
                feature = feature,
                session = narration,
                here = here,
                player = player,
                theme = theme,
                book = book,
                authors = authors,
                availableHeight = availableHeight,
                waiting = waitShown,
                away = away,
                onReturnToVoice = onReturnToVoice,
                onReadFromHere = onReadFromHere,
                settlePlace = settlePlace,
                onChooseNarration = onChooseNarration,
                onChooseVoice = { openVoice(false, false) },
                onBookmark = onBookmark,
                onRecap = recap,
                onOpenBookInfo = onOpenBookInfo,
                modifier = cardModifier,
            )
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                overlays()
            }
        }
    } else {
        DockedPlayer(modifier, overlays) {
            if (narration != null && here != null && player != null) {
                ListeningPlayer(
                    feature = feature,
                    session = narration,
                    here = here,
                    player = player,
                    theme = theme,
                    book = book,
                    authors = authors,
                    availableHeight = availableHeight,
                    waiting = waitShown,
                    away = away,
                    onReturnToVoice = onReturnToVoice,
                    onReadFromHere = onReadFromHere,
                    settlePlace = settlePlace,
                    onChooseNarration = onChooseNarration,
                    onChooseVoice = { openVoice(false, false) },
                    onBookmark = onBookmark,
                    onRecap = recap,
                    onOpenBookInfo = onOpenBookInfo,
                    modifier = cardModifier,
                )
            }
        }
    }
}

@Composable
internal fun DockedPlayer(
    modifier: Modifier,
    overlays: @Composable () -> Unit,
    controls: @Composable () -> Unit,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        // Measure the controls first so a notice cannot change the reader's page height.
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            overlays()
        }
        controls()
    }
}

@Composable
internal fun SpokenBookmarkButton(session: NarrationSession?, save: (Locator) -> Unit) {
    val context = LocalContext.current
    ControlButton(onClick = {
        val place = session?.ui?.value?.spokenBookmark()
        if (place != null) save(place)
        val message = if (place == null) R.string.spoken_bookmark_unavailable else R.string.spoken_bookmark_saved
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }) {
        Icon(Icons.Outlined.BookmarkAdd, stringResource(R.string.spoken_bookmark))
    }
}

@Composable
internal fun ListeningChapters(session: NarrationSession, here: ReadAloudUi, theme: ReaderTheme, compact: Boolean = false) {
    val starts = here.audiobook?.recording?.chapterStarts
    val count = starts?.size ?: session.handle.publication.readingOrder.size
    val current = currentChapter(session, here) ?: return
    var choosing by remember(session) { mutableStateOf(false) }
    Row(
        if (compact) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!compact) ControlButton({ session.skipChapter(false) }) {
            Icon(Icons.Filled.SkipPrevious, stringResource(R.string.read_aloud_previous_chapter))
        }
        Row(
            Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.go_to_chapters)) { choosing = true }
                .padding(horizontal = 8.dp),
            horizontalArrangement = if (compact) Arrangement.Start else Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val label = when {
                starts == null -> stringResource(R.string.whole_book_sections, current + 1, count)
                compact -> stringResource(R.string.scrubber_chapter_of, current + 1, count)
                else -> stringResource(R.string.audiobook_chapter, current + 1, count)
            }
            Text(
                label, style = MaterialTheme.typography.labelLarge,
                maxLines = if (starts != null) 2 else 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(Icons.Filled.KeyboardArrowDown, null)
        }
        if (!compact) ControlButton({ session.skipChapter(true) }, enabled = current < count - 1) {
            Icon(Icons.Filled.SkipNext, stringResource(R.string.read_aloud_next_chapter))
        }
    }
    if (choosing) ChapterPicker(session, here, theme) { choosing = false }
}

@Composable
private fun currentChapter(session: NarrationSession, here: ReadAloudUi): Int? {
    val starts = here.audiobook?.recording?.chapterStarts
    return if (starts != null) {
        val time by here.audiobook.position.collectAsStateWithLifecycle()
        starts.indexOfLast { it <= time }.coerceAtLeast(0)
    } else {
        here.utterance?.let { session.handle.publication.readingOrder.indexOfFirstWithHref(it.href) }
    }
}

@Composable
internal fun ChapterPicker(session: NarrationSession, here: ReadAloudUi, theme: ReaderTheme, onDismiss: () -> Unit) {
    val starts = here.audiobook?.recording?.chapterStarts
    val publication = session.handle.publication
    val order = publication.readingOrder
    val count = starts?.size ?: order.size
    val current = currentChapter(session, here) ?: return
    Dialog(onDismissRequest = onDismiss) {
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
                        onDismiss()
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
internal fun PlayButton(
    feature: SpeechReadAloud,
    here: ReadAloudUi?,
    waitShown: Boolean,
    theme: ReaderTheme,
    away: Boolean,
    size: Dp = 56.dp,
    onLongClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val accent = when {
        LocalEInk.current -> theme.chromeForeground
        theme.background.luminance() < 0.4f -> ReferenceLavenderDark
        else -> ReferenceLavenderLight
    }
    val eInk = LocalEInk.current
    val iconSize = size * 0.45f
    val preparing = stringResource(if (here?.audiobook != null) R.string.audiobook_loading else R.string.read_aloud_preparing)
    when {
        here?.audiobook != null && here.preparing && !here.playing -> {
            Box(
                Modifier.size(size).semantics {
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
                .size(size)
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
            val pause = stringResource(if (here.audiobook != null) R.string.audiobook_pause else R.string.read_aloud_pause)
            PlayCircle(
                onClick = feature::pause,
                onLongClickLabel = onLongClickLabel,
                onLongClick = onLongClick,
                accent = accent,
                content = theme.background,
                size = size,
                modifier = Modifier.semantics {
                    contentDescription = pause
                    if (waitShown) stateDescription = preparing
                },
            ) {
                Crossfade(waitShown, animationSpec = if (eInk) snap() else tween(), label = "play-wait") { waiting ->
                    if (waiting) {
                        VoiceWait(color = theme.background)
                    } else {
                        Icon(Icons.Filled.Pause, null, Modifier.size(iconSize))
                    }
                }
            }
        }
        else -> PlayCircle(
            onClick = feature::resume,
            onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick,
            accent = accent,
            content = theme.background,
            size = size,
        ) {
            val label = stringResource(
                if (here.audiobook != null) R.string.audiobook_play else if (away) R.string.read_aloud_resume_listening else R.string.read_aloud_resume,
            )
            Icon(Icons.Filled.PlayArrow, label, Modifier.size(iconSize))
        }
    }
}

@Composable
private fun PlayCircle(
    onClick: () -> Unit,
    onLongClickLabel: String?,
    onLongClick: (() -> Unit)?,
    accent: Color,
    content: Color,
    size: Dp,
    modifier: Modifier = Modifier,
    icon: @Composable () -> Unit,
) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(accent)
            .combinedClickable(
                role = Role.Button,
                onLongClickLabel = onLongClickLabel,
                onLongClick = onLongClick,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides content, content = icon)
    }
}

private enum class ProblemAction { Retry, Skip, ChooseVoice, Settings }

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

@Composable
private fun rememberWaitShown(preparing: Boolean): Boolean {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(preparing) {
        delay(if (preparing) WAIT_SHOW_MS else WAIT_HIDE_MS)
        shown = preparing
    }
    return shown
}

@Composable
internal fun voiceLabel(feature: SpeechReadAloud, bookId: String): Pair<String, String>? {
    val service by feature.service.collectAsStateWithLifecycle(null)
    val choice by remember(feature, bookId) { feature.sessionChoice(bookId) }.collectAsStateWithLifecycle(null)
    val locale = LocalConfiguration.current.locales[0]
    val reading = choice ?: return null
    val name = service?.voiceLabel(reading.voice) ?: return null
    // Shown text includes the flag; spoken text omits it for screen readers
    val shown = "$name · ${VoiceLabel.languageLabel(reading.language, locale)}"
    val spoken = "$name · ${Locale.forLanguageTag(reading.language).getDisplayName(locale)}"
    return shown to spoken
}

@Composable
internal fun VoiceChip(feature: SpeechReadAloud, bookId: String, modifier: Modifier, onClick: () -> Unit) {
    val service by feature.service.collectAsStateWithLifecycle(null)
    val label = voiceLabel(feature, bookId)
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
        val source = service
        if (label == null || source == null) {
            Icon(Icons.Outlined.RecordVoiceOver, stringResource(R.string.read_aloud_change_voice))
            return@Row
        }
        Icon(source.icon, contentDescription = null, modifier = Modifier.size(20.dp))
        val (text, spoken) = label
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

@Composable
internal fun SpeedButton(feature: SpeechReadAloud, audio: AudioPlayback?) {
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

@Composable
internal fun PlaybackMenu(feature: SpeechReadAloud) {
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
        SleepTimerMenu(feature, open) { open = false }
    }
}

@Composable
internal fun SleepTimerMenu(feature: SpeechReadAloud, expanded: Boolean, onDismiss: () -> Unit) {
    val timer by feature.sleepTimer.collectAsStateWithLifecycle()
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        MenuItem(stringResource(R.string.read_aloud_sleep_off), timer == null) {
            onDismiss()
            feature.setSleepTimer(null)
        }
        MenuItem(stringResource(R.string.read_aloud_sleep_end_of_chapter), timer == SleepTimer.EndOfChapter) {
            onDismiss()
            feature.setSleepTimerToChapterEnd()
        }
        SleepTimer.CHOICES.forEach { minutes ->
            MenuItem(pluralStringResource(R.plurals.read_aloud_sleep_minutes, minutes, minutes), (timer as? SleepTimer.Timed)?.minutes == minutes) {
                onDismiss()
                feature.setSleepTimer(minutes)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecapButton(onClick: () -> Unit, enabled: Boolean) {
    val label = stringResource(R.string.listening_recap)
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        ControlButton(onClick, enabled) {
            Icon(
                Icons.Outlined.AutoAwesome,
                contentDescription = label,
                tint = if (enabled) MaterialTheme.colorScheme.primary else LocalContentColor.current,
            )
        }
    }
}

@Composable
internal fun TextControlButton(
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val contentColor = if (enabled) LocalContentColor.current else LocalContentColor.current.copy(alpha = 0.38f)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 8.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            content()
        }
    }
}

@Composable
internal fun ControlButton(onClick: () -> Unit, enabled: Boolean = true, content: @Composable () -> Unit) {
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

// Long enough for "12 min", short enough that a translated "end of chapter" leaves the row its other controls
private val SLEEP_LABEL_MAX = 72.dp
