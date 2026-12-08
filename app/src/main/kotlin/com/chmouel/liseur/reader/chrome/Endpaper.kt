package com.chmouel.liseur.reader.chrome

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chmouel.liseur.R
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.data.settings.TapLayout
import com.chmouel.liseur.domain.SeriesCompletion
import com.chmouel.liseur.domain.displayTitle
import com.chmouel.liseur.domain.seriesIndexLabel
import com.chmouel.liseur.reader.NextUp
import com.chmouel.liseur.reader.NextVolumeAvailability
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.library.BookCover
import com.chmouel.liseur.ui.stats.readingDuration
import com.chmouel.liseur.ui.windowWidth
import kotlinx.coroutines.delay

/**
 * The page past the last page: a quiet colophon instead of the empty
 * columns Readium would keep turning through.
 *
 * It is a page, so the same tap zones apply — a tap that would go back
 * returns to the last page of the book and a forward one stays put,
 * under the reader's [tapLayout] as while reading. With the sides
 * switched off the endpaper still turns back as if both were on: it is
 * the app's page, not the book's, and the way back into the book. The
 * actions stay at the foot of the page so a short window or a large font
 * cannot push them off the screen; the colophon above them scrolls if it
 * must. The next volume is a small card of its own: cover, name, and one
 * action, in the reading colours rather than a second chrome.
 */
@Composable
fun Endpaper(
    title: String,
    author: String?,
    theme: ReaderTheme,
    finished: Book? = null,
    timeSpentMs: Long? = null,
    seriesName: String? = null,
    finishedVolume: String? = null,
    next: NextUp?,
    missingIndex: Double? = null,
    noNextInLibrary: Boolean = false,
    seriesCompletion: SeriesCompletion?,
    rtl: Boolean,
    tapLayout: TapLayout,
    onTurnBack: () -> Unit,
    onLibrary: () -> Unit,
    onOpenNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current.density
    val eInk = LocalEInk.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    var revealNext by remember(next?.id, eInk) {
        mutableStateOf(eInk || next == null)
    }
    LaunchedEffect(next?.id, eInk) {
        if (next == null || eInk) {
            revealNext = true
        } else {
            revealNext = false
            delay(NEXT_REVEAL_DELAY_MS)
            revealNext = true
        }
    }
    val revealTarget = if (revealNext) 1f else 0f
    val nextReveal = if (eInk) {
        revealTarget
    } else {
        animateFloatAsState(
            targetValue = revealTarget,
            animationSpec = tween(NEXT_REVEAL_ANIM_MS),
            label = "endpaper next volume",
        ).value
    }
    val missingLabel = seriesIndexLabel(missingIndex)
    val showSeriesWindow = finishedVolume != null &&
        (missingLabel != null || next?.volume != null)
    val description = stringResource(R.string.the_end)
    Box(
        modifier
            .fillMaxSize()
            .background(theme.background)
            .semantics { contentDescription = description }
            .onSizeChanged { size = it }
            .pointerInput(size, rtl, tapLayout, density) {
                if (size.width <= 0 || size.height <= 0) return@pointerInput
                val layout = ReaderTapZones.endpaperLayout(tapLayout)
                detectTapGestures { offset ->
                    val action = ReaderTapZones.actionAt(
                        x = offset.x,
                        y = offset.y,
                        width = size.width.toFloat(),
                        height = size.height.toFloat(),
                        density = density,
                        scrolling = false,
                        layout = layout,
                        rtl = rtl,
                    )
                    if (action == ReaderTapZones.Action.Turn(forward = false)) onTurnBack()
                }
            },
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxHeight()
                .fillMaxWidth()
                .widthIn(max = contentWidthCap(windowWidth()))
                .windowInsetsPadding(WindowInsets.systemBars)
                .padding(horizontal = 28.dp, vertical = 16.dp),
        ) {
            BoxWithConstraints(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = maxHeight)
                        .verticalScroll(rememberScrollState()),
                ) {
                    EndRule(color = theme.chromeForeground.copy(alpha = 0.35f))
                    Spacer(Modifier.height(18.dp))
                    Text(
                        text = stringResource(R.string.the_end),
                        style = MaterialTheme.typography.displaySmall,
                        fontStyle = FontStyle.Italic,
                        letterSpacing = 1.4.sp,
                        color = theme.chromeForeground,
                        textAlign = TextAlign.Center,
                    )
                    if (finished != null) {
                        Spacer(Modifier.height(18.dp))
                        BookCover(
                            book = finished,
                            modifier = Modifier
                                .width(88.dp)
                                .aspectRatio(2f / 3f),
                        )
                    }
                    if (title.isNotBlank()) {
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge,
                            color = theme.chromeForeground,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val seriesLine = finishedSeriesLine(seriesName, finishedVolume)
                    if (seriesLine != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = seriesLine,
                            style = MaterialTheme.typography.bodyMedium,
                            color = theme.faded(0.7f),
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!author.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = author,
                            style = MaterialTheme.typography.bodyLarge,
                            fontStyle = FontStyle.Italic,
                            color = theme.faded(0.7f),
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(18.dp))
                    EndRule(color = theme.chromeForeground.copy(alpha = 0.35f))

                    if (timeSpentMs != null) {
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = stringResource(
                                R.string.endpaper_time_spent,
                                readingDuration(timeSpentMs),
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = theme.faded(0.65f),
                            textAlign = TextAlign.Center,
                        )
                    }

                    if (showSeriesWindow) {
                        Spacer(Modifier.height(18.dp))
                        EndpaperSeriesWindow(
                            finishedVolume = finishedVolume,
                            missingVolume = missingLabel,
                            nextVolume = next?.volume,
                            theme = theme,
                        )
                    } else if (missingLabel != null) {
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.series_missing_volume, missingLabel),
                            style = MaterialTheme.typography.bodyMedium,
                            color = theme.faded(0.7f),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    } else if (next == null) {
                        val copy = if (noNextInLibrary) {
                            stringResource(R.string.endpaper_no_next_in_library)
                        } else {
                            seriesCompletionCopy(seriesCompletion)
                        }
                        copy?.let {
                            Spacer(Modifier.height(16.dp))
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodyMedium,
                                color = theme.faded(0.7f),
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            if (next != null) {
                Spacer(Modifier.height(12.dp))
                EndpaperNextOffer(
                    next = next,
                    theme = theme,
                    revealed = revealNext,
                    onOpenNext = onOpenNext,
                    modifier = Modifier.graphicsLayer {
                        alpha = nextReveal
                        translationY = (1f - nextReveal) * 8f * density
                    },
                )
            }
            EndpaperAction(
                text = stringResource(R.string.endpaper_library),
                color = if (next != null || missingLabel != null) {
                    theme.faded(0.55f)
                } else {
                    theme.chromeForeground
                },
                onClick = onLibrary,
            )
        }
    }
}

@Composable
private fun EndpaperNextOffer(
    next: NextUp,
    theme: ReaderTheme,
    revealed: Boolean,
    onOpenNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val clickable = revealed && when (next.availability) {
        is NextVolumeAvailability.Ready,
        NextVolumeAvailability.Remote,
        NextVolumeAvailability.Failed,
        NextVolumeAvailability.Queued,
        is NextVolumeAvailability.Downloading,
        -> true
        NextVolumeAvailability.Unavailable -> false
    }
    val color = theme.chromeForeground
    val isCustom = theme is ReaderTheme.Custom
    val cardBackground = if (isCustom) {
        MaterialTheme.colorScheme.surfaceContainer
    } else {
        color.copy(alpha = 0.07f)
    }
    val kickerColor = if (isCustom) MaterialTheme.colorScheme.onSurfaceVariant else color.copy(alpha = 0.55f)
    val titleColor = if (isCustom) {
        if (clickable) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        color.copy(alpha = if (clickable) 1f else 0.7f)
    }
    val actionColor = if (isCustom) {
        if (clickable) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        color.copy(alpha = if (clickable) 0.9f else 0.55f)
    }
    val eInk = LocalEInk.current
    val shape = RoundedCornerShape(14.dp)
    val kicker = next.volume?.let { stringResource(R.string.endpaper_next_kicker_numbered, it) }
        ?: stringResource(R.string.endpaper_next_kicker)
    val action = nextActionLabel(next)
    val title = next.book.displayTitle
    val fraction = (next.availability as? NextVolumeAvailability.Downloading)?.fraction
    val description = "$kicker. $title. $action"
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .then(
                if (eInk) {
                    Modifier.border(1.dp, color.copy(alpha = 0.4f), shape)
                } else {
                    Modifier
                        .background(cardBackground, shape)
                        .border(1.dp, color.copy(alpha = 0.12f), shape)
                },
            )
            .then(
                if (clickable) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onOpenNext,
                    )
                } else {
                    Modifier
                },
            )
            .semantics(mergeDescendants = true) {
                if (revealed) contentDescription = description else hideFromAccessibility()
            }
            .padding(12.dp),
    ) {
        BookCover(
            book = next.book,
            modifier = Modifier
                .width(64.dp)
                .aspectRatio(2f / 3f),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = kicker.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                letterSpacing = 1.4.sp,
                color = kickerColor,
                maxLines = 1,
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = titleColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = action,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = actionColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (fraction != null) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { fraction },
                    color = color,
                    trackColor = color.copy(alpha = 0.2f),
                    strokeCap = StrokeCap.Round,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp),
                )
            }
        }
    }
}

@Composable
private fun EndpaperSeriesWindow(
    finishedVolume: String,
    missingVolume: String?,
    nextVolume: String?,
    theme: ReaderTheme,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EndpaperVolumeChip(finishedVolume, EndpaperVolumeState.FINISHED, theme)
            if (missingVolume != null) {
                EndpaperVolumeChip(missingVolume, EndpaperVolumeState.MISSING, theme)
            }
            if (nextVolume != null) {
                EndpaperVolumeChip(nextVolume, EndpaperVolumeState.NEXT, theme)
            }
        }
        if (missingVolume != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.series_missing_volume, missingVolume),
                style = MaterialTheme.typography.bodyMedium,
                color = theme.faded(0.7f),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}

private enum class EndpaperVolumeState { FINISHED, MISSING, NEXT }

@Composable
private fun EndpaperVolumeChip(
    volume: String,
    state: EndpaperVolumeState,
    theme: ReaderTheme,
) {
    val color = theme.chromeForeground
    val pageBackground = theme.background
    val eInk = LocalEInk.current
    val background = if (state == EndpaperVolumeState.FINISHED) color else Color.Transparent
    val borderAlpha = when (state) {
        EndpaperVolumeState.FINISHED -> 1f
        EndpaperVolumeState.MISSING -> if (eInk) 0.55f else 0.28f
        EndpaperVolumeState.NEXT -> if (eInk) 1f else 0.72f
    }
    val content = if (state == EndpaperVolumeState.FINISHED) {
        pageBackground
    } else {
        theme.faded(if (state == EndpaperVolumeState.MISSING) 0.55f else 0.9f)
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .height(38.dp)
            .widthIn(min = 38.dp)
            .clip(CircleShape)
            .background(background)
            .border(1.dp, color.copy(alpha = borderAlpha), CircleShape)
            .padding(horizontal = 10.dp),
    ) {
        Text(
            text = stringResource(R.string.series_volume_number, volume),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = content,
            maxLines = 1,
        )
    }
}

@Composable
private fun nextActionLabel(next: NextUp): String = when (next.availability) {
    is NextVolumeAvailability.Ready -> stringResource(R.string.endpaper_continue)
    NextVolumeAvailability.Remote -> stringResource(R.string.endpaper_download)
    NextVolumeAvailability.Queued -> stringResource(R.string.endpaper_waiting)
    is NextVolumeAvailability.Downloading -> stringResource(R.string.endpaper_downloading)
    NextVolumeAvailability.Failed -> stringResource(R.string.endpaper_retry)
    NextVolumeAvailability.Unavailable -> stringResource(R.string.endpaper_unavailable)
}

@Composable
private fun finishedSeriesLine(seriesName: String?, finishedVolume: String?): String? {
    val series = seriesName?.takeIf { it.isNotBlank() } ?: return null
    val volume = finishedVolume?.takeIf { it.isNotBlank() } ?: return series
    return stringResource(R.string.series_position, series, volume)
}

@Composable
private fun seriesCompletionCopy(completion: SeriesCompletion?): String? = when (completion) {
    SeriesCompletion.COMPLETE -> stringResource(R.string.series_all_read)
    SeriesCompletion.CAUGHT_UP -> stringResource(R.string.series_caught_up)
    SeriesCompletion.ALL_KNOWN_READ -> stringResource(R.string.series_all_known_read)
    SeriesCompletion.IN_PROGRESS, null -> null
}

@Composable
private fun EndpaperAction(
    text: String,
    color: Color,
    onClick: (() -> Unit)?,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

/** A colophon rule: two thin lines with a point between them. */
@Composable
private fun EndRule(color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(0.42f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .weight(1f)
                .height(1.dp)
                .background(color),
        )
        Box(
            Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(color),
        )
        Box(
            Modifier
                .weight(1f)
                .height(1.dp)
                .background(color),
        )
    }
}

private const val NEXT_REVEAL_DELAY_MS = 250L
private const val NEXT_REVEAL_ANIM_MS = 220
