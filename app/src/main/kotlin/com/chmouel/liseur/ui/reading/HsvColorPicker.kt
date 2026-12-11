package com.chmouel.liseur.ui.reading

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.formatHex
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

internal data class HsvColor(
    val hue: Float,
    val saturation: Float,
    val value: Float,
) {
    fun toColor(): Color {
        val h = normalizeHue(hue)
        val s = saturation.coerceIn(0f, 1f)
        val v = value.coerceIn(0f, 1f)
        val c = v * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = v - c
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return Color(red = r, green = g, blue = b)
    }
}

internal val HsvColorSaver: Saver<HsvColor, Any> = listSaver(
    save = { listOf(it.hue, it.saturation, it.value) },
    restore = { list ->
        HsvColor(
            hue = list[0],
            saturation = list[1],
            value = list[2],
        )
    },
)

internal fun normalizeHue(hue: Float): Float {
    val wrapped = hue % 360f
    return if (wrapped < 0f) wrapped + 360f else wrapped
}

internal fun Color.toHsv(
    fallbackHue: Float = 0f,
    fallbackSaturation: Float = 0f,
): HsvColor {
    val r = red.coerceIn(0f, 1f)
    val g = green.coerceIn(0f, 1f)
    val b = blue.coerceIn(0f, 1f)
    val maxC = maxOf(r, g, b)
    val minC = minOf(r, g, b)
    val delta = maxC - minC

    val v = maxC
    val s = if (maxC == 0f) fallbackSaturation.coerceIn(0f, 1f) else delta / maxC
    val h = if (delta == 0f) {
        normalizeHue(fallbackHue)
    } else {
        val raw = when (maxC) {
            r -> 60f * (((g - b) / delta) % 6f)
            g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }
        normalizeHue(raw)
    }
    return HsvColor(hue = h, saturation = s, value = v)
}

internal fun wheelPointToHueSaturation(
    x: Float,
    y: Float,
    centerX: Float,
    centerY: Float,
    radius: Float,
    fallbackHue: Float = 0f,
): Pair<Float, Float> {
    if (radius <= 0f) return normalizeHue(fallbackHue) to 0f
    val dx = x - centerX
    val dy = y - centerY
    val distance = hypot(dx, dy)
    val saturation = (distance / radius).coerceIn(0f, 1f)
    val hue = if (distance == 0f) {
        normalizeHue(fallbackHue)
    } else {
        normalizeHue(Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat())
    }
    return hue to saturation
}

internal fun hueSaturationToWheelPoint(
    hue: Float,
    saturation: Float,
    centerX: Float,
    centerY: Float,
    radius: Float,
): Pair<Float, Float> {
    val clampedRadius = radius.coerceAtLeast(0f)
    val rad = Math.toRadians(normalizeHue(hue).toDouble())
    val r = saturation.coerceIn(0f, 1f) * clampedRadius
    val x = centerX + (cos(rad) * r).toFloat()
    val y = centerY + (sin(rad) * r).toFloat()
    return x to y
}

private val HueSweepColors = listOf(
    Color(0xFFFF0000),
    Color(0xFFFFFF00),
    Color(0xFF00FF00),
    Color(0xFF00FFFF),
    Color(0xFF0000FF),
    Color(0xFFFF00FF),
    Color(0xFFFF0000),
)

@Composable
internal fun HsvColorWheelPicker(
    hsv: HsvColor,
    onHsvChange: (HsvColor) -> Unit,
    modifier: Modifier = Modifier,
    onHsvChangeFinished: (HsvColor) -> Unit = {},
    onDragStateChange: (Boolean) -> Unit = {},
    wheelSize: Dp = 172.dp,
) {
    val currentHsv by rememberUpdatedState(hsv)
    val currentOnHsvChange by rememberUpdatedState(onHsvChange)
    val currentOnHsvChangeFinished by rememberUpdatedState(onHsvChangeFinished)
    val currentOnDragStateChange by rememberUpdatedState(onDragStateChange)
    var latestSliderHsv by remember { mutableStateOf<HsvColor?>(null) }
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    val wheelDescription = stringResource(R.string.reader_theme_color_wheel)
    val brightnessLabel = stringResource(R.string.reader_theme_color_brightness)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Canvas(
            modifier = Modifier
                .size(wheelSize)
                .semantics {
                    contentDescription = wheelDescription
                    stateDescription = formatHex(hsv.toColor())
                }
                .pointerInput(Unit) {
                    val reticlePaddingPx = 10.dp.toPx()
                    fun updateFromOffset(offset: Offset): HsvColor {
                        val centerX = size.width / 2f
                        val centerY = size.height / 2f
                        val radius = (minOf(size.width, size.height) / 2f - reticlePaddingPx)
                            .coerceAtLeast(1f)
                        val (hue, saturation) = wheelPointToHueSaturation(
                            x = offset.x,
                            y = offset.y,
                            centerX = centerX,
                            centerY = centerY,
                            radius = radius,
                            fallbackHue = currentHsv.hue,
                        )
                        val updated = currentHsv.copy(hue = hue, saturation = saturation)
                        currentOnHsvChange(updated)
                        return updated
                    }

                    awaitEachGesture {
                        val down = awaitFirstDown()
                        currentOnDragStateChange(true)
                        var latestHsv = updateFromOffset(down.position)
                        down.consume()
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }
                                if (change.position != change.previousPosition) {
                                    latestHsv = updateFromOffset(change.position)
                                    change.consume()
                                }
                            }
                        } finally {
                            currentOnDragStateChange(false)
                            currentOnHsvChangeFinished(latestHsv)
                        }
                    }
                },
        ) {
            val reticlePaddingPx = 10.dp.toPx()
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = (size.minDimension / 2f - reticlePaddingPx).coerceAtLeast(1f)

            drawCircle(
                brush = Brush.sweepGradient(colors = HueSweepColors, center = center),
                radius = radius,
                center = center,
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White, Color.White.copy(alpha = 0f)),
                    center = center,
                    radius = radius,
                ),
                radius = radius,
                center = center,
            )
            val darkness = 1f - hsv.value.coerceIn(0f, 1f)
            if (darkness > 0f) {
                drawCircle(
                    color = Color.Black.copy(alpha = darkness),
                    radius = radius,
                    center = center,
                )
            }
            drawCircle(
                color = outlineColor,
                radius = radius,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )

            val (rx, ry) = hueSaturationToWheelPoint(
                hue = hsv.hue,
                saturation = hsv.saturation,
                centerX = center.x,
                centerY = center.y,
                radius = radius,
            )
            val reticleCenter = Offset(rx, ry)
            val reticleRadius = 8.dp.toPx()
            drawCircle(
                color = hsv.toColor(),
                radius = reticleRadius,
                center = reticleCenter,
            )
            drawCircle(
                color = Color.Black.copy(alpha = 0.65f),
                radius = reticleRadius + 1.5.dp.toPx(),
                center = reticleCenter,
                style = Stroke(width = 2.dp.toPx()),
            )
            drawCircle(
                color = Color.White,
                radius = reticleRadius,
                center = reticleCenter,
                style = Stroke(width = 2.dp.toPx()),
            )
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = brightnessLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${(hsv.value.coerceIn(0f, 1f) * 100f).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Slider(
                value = hsv.value.coerceIn(0f, 1f),
                onValueChange = { newValue ->
                    currentOnDragStateChange(true)
                    val updated = currentHsv.copy(value = newValue)
                    latestSliderHsv = updated
                    currentOnHsvChange(updated)
                },
                onValueChangeFinished = {
                    currentOnDragStateChange(false)
                    currentOnHsvChangeFinished(latestSliderHsv ?: currentHsv)
                    latestSliderHsv = null
                },
                valueRange = 0f..1f,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = brightnessLabel },
            )
        }
    }
}
