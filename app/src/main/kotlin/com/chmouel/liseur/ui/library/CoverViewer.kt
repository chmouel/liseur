package com.chmouel.liseur.ui.library

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Size as CoilSize
import com.chmouel.liseur.R
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.domain.displayTitle
import com.chmouel.liseur.reader.chrome.ImageZoom
import com.chmouel.liseur.reader.chrome.PendingTransform
import com.chmouel.liseur.reader.chrome.predictiveBackLayer
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.browseCover
import com.chmouel.liseur.ui.rememberMotionRemoved
import kotlinx.coroutines.CancellationException

private const val MAX_DECODE_DIM = 2816

/**
 * Somewhere to keep a gesture that is being counted and not drawn.
 *
 * A plain box rather than a `MutableState`, on purpose: reading a state
 * object from the gesture callback and writing it back would recompose
 * on every pointer change, which is the repaint the whole arrangement
 * exists to avoid.
 */
private class PendingGesture {
    var value: PendingTransform? = null
}

/**
 * The book's cover, full-screen over a dark backdrop.
 *
 * Modeled on [com.chmouel.liseur.reader.chrome.ImageViewer] with the
 * same zoom, pan and dismiss gestures, but adapted for covers: it loads
 * from the book's [effectiveCover][Book.effectiveCover] via Coil rather
 * than from raw bytes, carries no caption strip, and does not touch the
 * window's colour mode.
 *
 * On electronic paper the backdrop follows the Material surface colour
 * and the gesture is accumulated then applied on lift, exactly as the
 * reader's own image viewer does.
 */
@Composable
fun CoverViewer(book: Book, onDismiss: () -> Unit) {
    val artwork = book.effectiveCover ?: return
    var scale by remember(artwork) { mutableFloatStateOf(ImageZoom.MIN_SCALE) }
    var offsetX by remember(artwork) { mutableFloatStateOf(0f) }
    var offsetY by remember(artwork) { mutableFloatStateOf(0f) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var natural by remember(artwork) { mutableStateOf(Size.Unspecified) }
    var dragDown by remember(artwork) { mutableFloatStateOf(0f) }
    val dismissTravel = with(LocalDensity.current) { ImageZoom.DISMISS_TRAVEL_DP.dp.toPx() }
    val context = LocalContext.current
    val viewerTitle = book.displayTitle
    val onPaper = LocalEInk.current
    val still = onPaper || rememberMotionRemoved()
    val backdrop = if (onPaper) MaterialTheme.colorScheme.surface else Color.Black
    val ink = if (onPaper) MaterialTheme.colorScheme.onSurface else Color.White
    val pending = remember(artwork) { PendingGesture() }

    fun hold() {
        val (w, h) = ImageZoom.fitted(
            contentW = natural.takeIf { it.isSpecified }?.width ?: 0f,
            contentH = natural.takeIf { it.isSpecified }?.height ?: 0f,
            viewW = viewport.width.toFloat(),
            viewH = viewport.height.toFloat(),
        )
        offsetX = ImageZoom.clampPan(offsetX, viewport.width.toFloat(), w * scale)
        offsetY = ImageZoom.clampPan(offsetY, viewport.height.toFloat(), h * scale)
    }

    var backProgress by remember(artwork) { mutableFloatStateOf(0f) }
    var backEdge by remember(artwork) { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

    PredictiveBackHandler { progress ->
        try {
            progress.collect { event ->
                backProgress = event.progress
                backEdge = event.swipeEdge
            }
            onDismiss()
        } catch (_: CancellationException) {
            backProgress = 0f
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(backdrop.copy(alpha = if (still) 1f else 1f - 0.5f * backProgress))
            .semantics {
                isTraversalGroup = true
                traversalIndex = -1f
                paneTitle = viewerTitle
            }
            .onSizeChanged { viewport = it }
            .pointerInput(artwork) {
                detectTapGestures(
                    onTap = { if (ImageZoom.atFit(scale)) onDismiss() },
                    onDoubleTap = { point ->
                        if (ImageZoom.atFit(scale)) {
                            scale = ImageZoom.DOUBLE_TAP_SCALE
                            offsetX = (viewport.width / 2f - point.x) * (scale - 1f)
                            offsetY = (viewport.height / 2f - point.y) * (scale - 1f)
                        } else {
                            scale = ImageZoom.MIN_SCALE
                            offsetX = 0f
                            offsetY = 0f
                        }
                        hold()
                    },
                )
            }
            .pointerInput(artwork, onPaper) {
                detectTransformGestures { _, pan, zoom, _ ->
                    if (onPaper) {
                        val soFar = pending.value ?: PendingTransform(scale, offsetX, offsetY)
                        pending.value = soFar.fold(zoom, pan.x, pan.y)
                        return@detectTransformGestures
                    }
                    val wasAtFit = ImageZoom.atFit(scale)
                    scale = ImageZoom.clampScale(scale * zoom)
                    offsetX += pan.x
                    offsetY += pan.y
                    if (wasAtFit && ImageZoom.atFit(scale)) {
                        dragDown = ImageZoom.dragTravel(dragDown, pan.y)
                        if (dragDown > dismissTravel) onDismiss()
                    } else {
                        dragDown = 0f
                    }
                    hold()
                }
            }
            .pointerInput(artwork, onPaper) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                    } while (event.changes.any { it.pressed })
                    dragDown = 0f
                    pending.value?.let { gesture ->
                        pending.value = null
                        if (gesture.dismisses(dismissTravel)) {
                            onDismiss()
                        } else {
                            scale = gesture.scale
                            offsetX = gesture.offsetX
                            offsetY = gesture.offsetY
                            hold()
                        }
                    }
                }
            },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .predictiveBackLayer(
                    progress = { backProgress },
                    swipeEdge = { backEdge },
                    eInk = still,
                ),
        ) {
            val model = remember(artwork, still, context, book.browseServerId) {
                ImageRequest.Builder(context)
                    .data(artwork)
                    .browseCover(artwork, book.effectiveCoverUrl, book.browseServerId)
                    .size(CoilSize(MAX_DECODE_DIM, MAX_DECODE_DIM))
                    .crossfade(!still)
                    .build()
            }
            AsyncImage(
                model = model,
                contentDescription = book.displayTitle,
                contentScale = ContentScale.Fit,
                onSuccess = { natural = it.painter.intrinsicSize },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                        translationY = offsetY
                    }
                    .drawBehind {
                        if (onPaper || !natural.isSpecified) return@drawBehind
                        val (w, h) = ImageZoom.fitted(
                            contentW = natural.width,
                            contentH = natural.height,
                            viewW = size.width,
                            viewH = size.height,
                        )
                        if (w <= 0f || h <= 0f) return@drawBehind
                        drawRect(
                            color = Color.White,
                            topLeft = Offset((size.width - w) / 2f, (size.height - h) / 2f),
                            size = Size(w, h),
                        )
                    },
            )

            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .safeDrawingPadding()
                    .padding(8.dp),
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(R.string.close),
                    tint = ink,
                )
            }
        }
    }
}
