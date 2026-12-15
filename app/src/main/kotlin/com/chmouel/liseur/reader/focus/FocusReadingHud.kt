package com.chmouel.liseur.reader.focus

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.reader.chrome.ChromeCard
import com.chmouel.liseur.reader.chrome.ChromeEdgeFade
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.reading.ReferenceLavenderDark
import com.chmouel.liseur.ui.reading.ReferenceLavenderLight

private const val FOCUS_HUD_ANIM_MS = 250

internal fun formatFocusReadingHeader(
    chapterTitle: String?,
    bookTitle: String?,
    percent: Int?,
): String {
    val label = chapterTitle?.trim()?.takeIf { it.isNotEmpty() }
        ?: bookTitle?.trim()?.takeIf { it.isNotEmpty() }
        ?: ""
    val pct = percent?.let { "${it.coerceIn(0, 100)}%" }
    return when {
        label.isNotEmpty() && pct != null -> "$label · $pct"
        label.isNotEmpty() -> label
        pct != null -> pct
        else -> ""
    }
}

/**
 * Minimal, dedicated HUD for Focus Reading mode.
 *
 * Renders a quiet top bar with exit, single-line chapter/progress summary,
 * and typography (`Aa`) controls, plus a bottom floating pill for
 * `Manual | Auto` mode selection and inline auto-advance speed controls.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FocusReadingHud(
    visible: Boolean,
    state: FocusReadingState,
    chapterTitle: String?,
    bookTitle: String?,
    progressPercent: Int?,
    theme: ReaderTheme,
    onExitFocus: () -> Unit,
    onOpenTypography: () -> Unit,
    onAutoAdvanceChanged: (Boolean) -> Unit,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onSlower: () -> Unit,
    onFaster: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val eInk = LocalEInk.current
    val topEnter = if (eInk) {
        EnterTransition.None
    } else {
        slideInVertically(tween(FOCUS_HUD_ANIM_MS)) { -it } + fadeIn(tween(FOCUS_HUD_ANIM_MS))
    }
    val topExit = if (eInk) {
        ExitTransition.None
    } else {
        slideOutVertically(tween(FOCUS_HUD_ANIM_MS)) { -it } + fadeOut(tween(FOCUS_HUD_ANIM_MS))
    }
    val bottomEnter = if (eInk) {
        EnterTransition.None
    } else {
        slideInVertically(tween(FOCUS_HUD_ANIM_MS)) { it } + fadeIn(tween(FOCUS_HUD_ANIM_MS))
    }
    val bottomExit = if (eInk) {
        ExitTransition.None
    } else {
        slideOutVertically(tween(FOCUS_HUD_ANIM_MS)) { it } + fadeOut(tween(FOCUS_HUD_ANIM_MS))
    }

    Box(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = !visible,
            enter = if (eInk) EnterTransition.None else fadeIn(tween(FOCUS_HUD_ANIM_MS)),
            exit = if (eInk) ExitTransition.None else fadeOut(tween(FOCUS_HUD_ANIM_MS)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 6.dp, end = 8.dp),
        ) {
            IconButton(onClick = onExitFocus) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(
                            if (eInk) theme.background else theme.chromeForeground.copy(alpha = 0.06f),
                        )
                        .border(
                            width = if (eInk) 1.dp else 0.5.dp,
                            color = theme.chromeForeground.copy(alpha = if (eInk) 0.45f else 0.12f),
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = stringResource(R.string.focus_reading_exit),
                        tint = theme.chromeForeground.copy(alpha = if (eInk) 0.85f else 0.52f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = visible,
            enter = topEnter,
            exit = topExit,
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            val headerText = formatFocusReadingHeader(
                chapterTitle = chapterTitle,
                bookTitle = bookTitle,
                percent = progressPercent,
            )
            Column {
                TopAppBar(
                    title = {
                        Text(
                            text = headerText,
                            style = MaterialTheme.typography.labelLarge,
                            color = theme.chromeForeground.copy(alpha = if (eInk) 1f else 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onExitFocus) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.focus_reading_exit),
                            )
                        }
                    },
                    actions = {
                        val typographyLabel = stringResource(R.string.reader_typography)
                        IconButton(
                            onClick = onOpenTypography,
                            modifier = Modifier.semantics {
                                contentDescription = typographyLabel
                            },
                        ) {
                            Text(
                                text = "Aa",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = theme.background,
                        titleContentColor = theme.chromeForeground,
                        navigationIconContentColor = theme.chromeForeground,
                        actionIconContentColor = theme.chromeForeground,
                    ),
                )
                ChromeEdgeFade(theme = theme, solidAtTop = true)
            }
        }

        AnimatedVisibility(
            visible = visible,
            enter = bottomEnter,
            exit = bottomExit,
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                FocusBottomPill(
                    state = state,
                    theme = theme,
                    eInk = eInk,
                    onAutoAdvanceChanged = onAutoAdvanceChanged,
                    onPlay = onPlay,
                    onPause = onPause,
                    onSlower = onSlower,
                    onFaster = onFaster,
                    onPrevious = onPrevious,
                    onNext = onNext,
                )
                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FocusBottomPill(
    state: FocusReadingState,
    theme: ReaderTheme,
    eInk: Boolean,
    onAutoAdvanceChanged: (Boolean) -> Unit,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onSlower: () -> Unit,
    onFaster: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    ChromeCard(
        theme = theme,
        modifier = Modifier.widthIn(max = 420.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            ModeSegmentedToggle(
                autoAdvance = state.autoAdvance,
                theme = theme,
                eInk = eInk,
                onAutoAdvanceChanged = onAutoAdvanceChanged,
            )

            if (state.autoAdvance) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    FocusControlButton(
                        onClick = onSlower,
                        enabled = state.wpm > FocusReadingSpeed.MIN_WPM,
                    ) {
                        Icon(
                            Icons.Filled.Remove,
                            contentDescription = stringResource(R.string.focus_reading_slower),
                        )
                    }
                    val speedText = stringResource(R.string.focus_reading_wpm_value, state.wpm)
                    val speedSpoken = "$speedText, ${stringResource(R.string.focus_reading_speed)}"
                    Text(
                        text = speedText,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .semantics { contentDescription = speedSpoken },
                    )
                    FocusControlButton(
                        onClick = onFaster,
                        enabled = state.wpm < FocusReadingSpeed.MAX_WPM,
                    ) {
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = stringResource(R.string.focus_reading_faster),
                        )
                    }
                }
                FocusPlayPauseButton(
                    playing = state.playing,
                    theme = theme,
                    eInk = eInk,
                    onPlay = onPlay,
                    onPause = onPause,
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    FocusControlButton(onClick = onPrevious) {
                        Icon(
                            Icons.Filled.SkipPrevious,
                            contentDescription = stringResource(R.string.read_aloud_previous_sentence),
                        )
                    }
                    FocusControlButton(
                        onClick = onNext,
                        enabled = !state.atEnd,
                    ) {
                        Icon(
                            Icons.Filled.SkipNext,
                            contentDescription = stringResource(R.string.read_aloud_next_sentence),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeSegmentedToggle(
    autoAdvance: Boolean,
    theme: ReaderTheme,
    eInk: Boolean,
    onAutoAdvanceChanged: (Boolean) -> Unit,
) {
    val contentColor = LocalContentColor.current
    Box(contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .matchParentSize()
                .padding(vertical = 6.dp)
                .then(
                    if (eInk) {
                        Modifier.border(BorderStroke(1.dp, contentColor), CircleShape)
                    } else {
                        Modifier.background(contentColor.copy(alpha = 0.08f), CircleShape)
                    },
                ),
        )
        Row(Modifier.selectableGroup()) {
            listOf(R.string.focus_reading_manual to false, R.string.focus_reading_auto to true).forEach { (labelRes, isAuto) ->
                val selected = isAuto == autoAdvance
                Box(
                    modifier = Modifier
                        .widthIn(min = 48.dp)
                        .heightIn(min = 48.dp)
                        .clip(CircleShape)
                        .selectable(
                            selected = selected,
                            role = Role.RadioButton,
                            onClick = { onAutoAdvanceChanged(isAuto) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(labelRes),
                        modifier = Modifier
                            .background(
                                color = if (selected) theme.chromeForeground else Color.Transparent,
                                shape = CircleShape,
                            )
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        color = if (selected) theme.background else contentColor,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    )
                }
            }
        }
    }
}

@Composable
private fun FocusPlayPauseButton(
    playing: Boolean,
    theme: ReaderTheme,
    eInk: Boolean,
    onPlay: () -> Unit,
    onPause: () -> Unit,
) {
    val accent = when {
        eInk -> theme.chromeForeground
        theme.background.luminance() < 0.4f -> ReferenceLavenderDark
        else -> ReferenceLavenderLight
    }
    val colors = IconButtonDefaults.filledIconButtonColors(
        containerColor = accent,
        contentColor = theme.background,
    )
    FilledIconButton(
        onClick = if (playing) onPause else onPlay,
        modifier = Modifier.size(48.dp),
        colors = colors,
    ) {
        Icon(
            imageVector = if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
            contentDescription = stringResource(
                if (playing) R.string.focus_reading_pause else R.string.focus_reading_play,
            ),
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun FocusControlButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val tint = LocalContentColor.current
    IconButton(
        onClick = onClick,
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = tint,
            disabledContentColor = tint.copy(alpha = 0.38f),
        ),
        content = content,
    )
}
