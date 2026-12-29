package com.chmouel.liseur.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.CornerShortcuts
import com.chmouel.liseur.data.settings.PageCorner
import com.chmouel.liseur.data.settings.ReaderAction
import com.chmouel.liseur.reader.shortcuts.info
import com.chmouel.liseur.ui.settings.search.SettingsEntries
import com.chmouel.liseur.data.settings.TapLayout
import com.chmouel.liseur.data.settings.TapSideWidth
import com.chmouel.liseur.data.settings.TapZones
import com.chmouel.liseur.reader.chrome.FooterMetrics
import com.chmouel.liseur.reader.chrome.ReaderTapZones
import com.chmouel.liseur.reader.chrome.ReaderTapZones.Action

/** What a region of the preview does, one colour and label each. */
internal enum class TapArea { BACK, FORWARD, MENU, NOTHING }

/** One rectangle of the preview, in fractions of the window. */
internal data class TapRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val area: TapArea,
)

private fun Action.area(): TapArea = when (this) {
    Action.Chrome -> TapArea.MENU
    Action.Inert -> TapArea.NOTHING
    is Action.Turn -> if (forward) TapArea.FORWARD else TapArea.BACK
}

/**
 * The page under [layout], cut into rectangles by asking
 * [ReaderTapZones.actionAt] about the centre of each cell of a
 * [columns] by [rows] grid. Reading the answer from the reader's own
 * function, rather than drawing the shape again, keeps the picture
 * honest when the shape changes. Cells that agree with their neighbour
 * merge into runs, and identical rows of runs into one band, so the
 * drawing has a handful of rectangles rather than thousands.
 *
 * Drawn for a left-to-right book, page by page.
 */
internal fun pageTapRects(
    width: Float,
    height: Float,
    density: Float,
    layout: TapLayout,
    columns: Int = 100,
    rows: Int = 200,
): List<TapRect> {
    fun rowRuns(row: Int): List<Triple<Int, Int, TapArea>> {
        val y = (row + 0.5f) / rows * height
        val runs = mutableListOf<Triple<Int, Int, TapArea>>()
        for (column in 0 until columns) {
            val x = (column + 0.5f) / columns * width
            val area = ReaderTapZones.actionAt(x, y, width, height, density, false, layout, false).area()
            val last = runs.lastOrNull()
            if (last != null && last.third == area) {
                runs[runs.lastIndex] = last.copy(second = column + 1)
            } else {
                runs += Triple(column, column + 1, area)
            }
        }
        return runs
    }

    val rects = mutableListOf<TapRect>()
    var bandStart = 0
    var bandRuns = rowRuns(0)
    fun closeBand(end: Int) {
        bandRuns.forEach { (from, to, area) ->
            rects += TapRect(
                from.toFloat() / columns,
                bandStart.toFloat() / rows,
                to.toFloat() / columns,
                end.toFloat() / rows,
                area,
            )
        }
    }
    for (row in 1 until rows) {
        val runs = rowRuns(row)
        if (runs != bandRuns) {
            closeBand(row)
            bandStart = row
            bandRuns = runs
        }
    }
    closeBand(rows)
    return rects
}

private val TapArea.label: Int
    get() = when (this) {
        TapArea.BACK -> R.string.page_taps_back
        TapArea.FORWARD -> R.string.page_taps_forward
        TapArea.MENU -> R.string.page_taps_menu
        TapArea.NOTHING -> R.string.page_taps_nothing
    }

@Composable
private fun TapArea.color(): Color = when (this) {
    TapArea.BACK -> MaterialTheme.colorScheme.tertiaryContainer
    TapArea.FORWARD -> MaterialTheme.colorScheme.primaryContainer
    TapArea.MENU -> MaterialTheme.colorScheme.surfaceContainerHighest
    TapArea.NOTHING -> MaterialTheme.colorScheme.surface
}

@Composable
private fun TapArea.onColor(): Color = when (this) {
    TapArea.BACK -> MaterialTheme.colorScheme.onTertiaryContainer
    TapArea.FORWARD -> MaterialTheme.colorScheme.onPrimaryContainer
    TapArea.MENU, TapArea.NOTHING -> MaterialTheme.colorScheme.onSurfaceVariant
}

private val TapLayout.previewDescription: Int
    get() {
        val wide = sideWidth == TapSideWidth.WIDE
        return when (zones) {
            TapZones.BOTH -> if (wide) R.string.page_taps_preview_both_wide else R.string.page_taps_preview_both
            TapZones.LEFT -> if (wide) R.string.page_taps_preview_left_wide else R.string.page_taps_preview_left
            TapZones.RIGHT -> if (wide) R.string.page_taps_preview_right_wide else R.string.page_taps_preview_right
            TapZones.OFF -> R.string.page_taps_preview_off
        }
    }

@Composable
internal fun PageTapsPreview(
    layout: TapLayout,
    corners: CornerShortcuts,
    footerTap: ReaderAction,
    selectedKey: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val window = LocalWindowInfo.current.containerSize
    val densityScope = LocalDensity.current
    val density = densityScope.density
    // The reader measures taps on its page, which is the window less the
    // camera cutout, the 12dp top margin and the footer band (as a paged
    // book with a footer lays it out, see ReaderScreen), so the drawing
    // samples that same rectangle.
    val cutout = WindowInsets.displayCutout
    val direction = LocalLayoutDirection.current
    val footerLine = MaterialTheme.typography.labelSmall.lineHeight
    val footerReserveDp = FooterMetrics.reservedHeightDp(
        with(densityScope) {
            if (footerLine.isSp) footerLine.toDp().value else FooterMetrics.FALLBACK_LINE_HEIGHT_SP.sp.toDp().value
        },
    )
    val width = (
        window.width - cutout.getLeft(densityScope, direction) - cutout.getRight(densityScope, direction)
        ).coerceAtLeast(1).toFloat()
    val height = (
        window.height - cutout.getTop(densityScope) - cutout.getBottom(densityScope) -
            (12f + footerReserveDp) * density
        ).coerceAtLeast(1f)
    val rects = remember(layout, width, height, density) {
        pageTapRects(width, height, density, layout)
    }
    val areas = TapArea.entries.filter { area -> rects.any { it.area == area } }
    val colors = TapArea.entries.associateWith { it.color() }
    val onColors = TapArea.entries.associateWith { it.onColor() }
    val labels = TapArea.entries.associateWith { stringResource(it.label) }
    val outline = MaterialTheme.colorScheme.outline
    val labelStyle = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val description = stringResource(layout.previewDescription)

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        val shape = RoundedCornerShape(16.dp)
        Column(
            Modifier.widthIn(max = 224.dp).fillMaxWidth().clip(shape).border(2.dp, outline, shape).padding(2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth().height(300.dp)) {
                val side = maxWidth * (corners.size / 100f)
                Canvas(Modifier.fillMaxSize().clearAndSetSemantics { contentDescription = description }) {
                    rects.forEach { rect ->
                        drawRect(
                            color = colors.getValue(rect.area),
                            topLeft = Offset(rect.left * size.width, rect.top * size.height),
                            size = Size((rect.right - rect.left) * size.width, (rect.bottom - rect.top) * size.height),
                        )
                    }
                    // Keep the labels in the middle band, clear of the editable corners.
                    rects.groupBy { it.area }.forEach { (area, group) ->
                        val rect = group.filter { it.bottom > 0.3f && it.top < 0.7f }
                            .maxByOrNull { (it.right - it.left) * (it.bottom - it.top) } ?: return@forEach
                        val boxWidth = (rect.right - rect.left) * size.width
                        val boxHeight = (rect.bottom - rect.top) * size.height
                        val text = measurer.measure(
                            labels.getValue(area),
                            style = labelStyle.copy(color = onColors.getValue(area)),
                            softWrap = false,
                            maxLines = 1,
                        )
                        val centre = Offset(
                            rect.left * size.width + boxWidth / 2f,
                            rect.top * size.height + boxHeight / 2f,
                        )
                        val topLeft = centre - Offset(text.size.width / 2f, text.size.height / 2f)
                        if (text.size.width <= boxWidth && text.size.height <= boxHeight) {
                            drawText(text, topLeft = topLeft)
                        } else if (text.size.width <= boxHeight && text.size.height <= boxWidth) {
                            rotate(-90f, pivot = centre) { drawText(text, topLeft = topLeft) }
                        }
                    }
                }
                Text(
                    stringResource(R.string.reader_low_light_sample),
                    Modifier.align(Alignment.TopCenter).padding(top = 81.dp).widthIn(max = 136.dp)
                        .clearAndSetSemantics {},
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Serif,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                PageCorner.entries.forEach { corner ->
                    val alignment = when (corner) {
                        PageCorner.TOP_LEFT -> AbsoluteAlignment.TopLeft
                        PageCorner.TOP_RIGHT -> AbsoluteAlignment.TopRight
                        PageCorner.BOTTOM_LEFT -> AbsoluteAlignment.BottomLeft
                        PageCorner.BOTTOM_RIGHT -> AbsoluteAlignment.BottomRight
                    }
                    val left = corner == PageCorner.TOP_LEFT || corner == PageCorner.BOTTOM_LEFT
                    val top = corner == PageCorner.TOP_LEFT || corner == PageCorner.TOP_RIGHT
                    val assigned = corners[corner]
                    val info = when {
                        assigned != ReaderAction.DEFAULT -> assigned
                        corner == PageCorner.TOP_RIGHT -> ReaderAction.TOGGLE_BOOKMARK
                        else -> ReaderTapZones.pageAction(
                            if (left) 0f else width, if (top) 0f else height,
                            width, height, density, false, layout, false,
                        )
                    }.info
                    val active = selectedKey == corner.key
                    val scheme = MaterialTheme.colorScheme
                    val name = stringResource(SettingsEntries.Corners.getValue(corner).title)
                    val action = stringResource(assigned.info.title)
                    val background = if (active) scheme.primary else scheme.surface
                    val foreground = if (active) scheme.onPrimary else scheme.primary
                    Box(
                        Modifier.align(alignment).size(side).background(background, RoundedCornerShape(12.dp))
                            .border(if (active) 3.dp else 1.dp, scheme.primary, RoundedCornerShape(12.dp)),
                    )
                    Column(
                        Modifier.align(alignment).widthIn(min = side.coerceAtLeast(60.dp), max = 96.dp)
                            .clickable { onSelect(corner.key) }
                            .semantics { contentDescription = "$name, $action" }
                            .padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            info.icon, null,
                            Modifier.background(background, RoundedCornerShape(6.dp)).padding(2.dp).size(20.dp),
                            tint = foreground,
                        )
                        Text(
                            stringResource(info.shortLabel),
                            Modifier.background(background, RoundedCornerShape(4.dp)).padding(horizontal = 3.dp)
                                .clearAndSetSemantics {},
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelSmall,
                            color = foreground,
                        )
                    }
                }
            }
            val footer = SettingsEntries.FooterTap
            val active = selectedKey == footer.key
            val scheme = MaterialTheme.colorScheme
            val info = footerTap.info
            val label = stringResource(footer.title)
            val action = stringResource(info.title)
            Row(
                Modifier.fillMaxWidth().height(48.dp)
                    .background(if (active) scheme.primary else scheme.surface)
                    .clickable { onSelect(footer.key) }
                    .semantics { contentDescription = "$label, $action" }
                    .padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val color = if (active) scheme.onPrimary else scheme.primary
                Icon(info.icon, null, Modifier.size(20.dp), tint = color)
                Text(
                    stringResource(R.string.shortcut_footer) + " · " + stringResource(info.shortLabel),
                    Modifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = color,
                )
            }
        }
        FlowRow(
            modifier = Modifier.padding(top = 8.dp).semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
        ) {
            areas.forEach { area ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(14.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .border(1.dp, outline, RoundedCornerShape(3.dp))
                            .padding(1.dp),
                    ) {
                        Canvas(Modifier.fillMaxSize()) { drawRect(colors.getValue(area)) }
                    }
                    Text(
                        labels.getValue(area),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }
    }
}
