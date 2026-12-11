package com.chmouel.liseur.reader.chrome

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.ReaderPrefs
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.data.settings.TapLayout
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.reading.previewFontWeight
import com.chmouel.liseur.ui.reading.previewLetterSpacing

/**
 * Full-screen Focus Reading overlay: dims the blurred underlying book page
 * and centres the active sentence in the reader's own typography and theme,
 * with no cards, borders, or decorative chrome.
 */
@Composable
internal fun FocusReadingOverlay(
    sentence: String,
    theme: ReaderTheme,
    prefs: ReaderPrefs,
    fontFamily: FontFamily?,
    rtl: Boolean,
    scrolling: Boolean,
    tapLayout: TapLayout,
    chromeVisible: Boolean,
    onShowChrome: () -> Unit,
    onHideChrome: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val eInk = LocalEInk.current
    val scrimAlpha = when {
        eInk -> EINK_SCRIM_ALPHA
        scrolling -> SCROLL_SCRIM_ALPHA
        else -> LCD_SCRIM_ALPHA
    }
    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { SWIPE_THRESHOLD.toPx() }
    val previousLabel = stringResource(R.string.read_aloud_previous_sentence)
    val nextLabel = stringResource(R.string.read_aloud_next_sentence)
    val controlsLabel = stringResource(
        if (chromeVisible) R.string.focus_reading_hide_controls else R.string.focus_reading_show_controls,
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(theme.background.copy(alpha = scrimAlpha))
            .pointerInput(chromeVisible, tapLayout, rtl, density.density, onShowChrome, onHideChrome, onPrevious, onNext) {
                detectTapGestures(
                    onTap = { offset ->
                        if (chromeVisible) {
                            onHideChrome()
                            return@detectTapGestures
                        }
                        when (
                            val action = ReaderTapZones.actionAt(
                                x = offset.x,
                                y = offset.y,
                                width = size.width.toFloat(),
                                height = size.height.toFloat(),
                                density = density.density,
                                scrolling = false,
                                layout = tapLayout,
                                rtl = rtl,
                            )
                        ) {
                            ReaderTapZones.Action.Chrome -> onShowChrome()
                            ReaderTapZones.Action.Inert -> Unit
                            is ReaderTapZones.Action.Turn -> if (action.forward) onNext() else onPrevious()
                        }
                    },
                )
            }
            .pointerInput(rtl, onPrevious, onNext) {
                var totalDrag = 0f
                detectHorizontalDragGestures(
                    onDragStart = { totalDrag = 0f },
                    onHorizontalDrag = { _, dragAmount -> totalDrag += dragAmount },
                    onDragEnd = {
                        if (totalDrag <= -swipeThresholdPx) {
                            if (rtl) onPrevious() else onNext()
                        } else if (totalDrag >= swipeThresholdPx) {
                            if (rtl) onNext() else onPrevious()
                        }
                        totalDrag = 0f
                    },
                    onDragCancel = { totalDrag = 0f },
                )
            }
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(previousLabel) {
                        onPrevious()
                        true
                    },
                    CustomAccessibilityAction(nextLabel) {
                        onNext()
                        true
                    },
                    CustomAccessibilityAction(controlsLabel) {
                        if (chromeVisible) onHideChrome() else onShowChrome()
                        true
                    },
                )
            }
            .safeDrawingPadding()
            .padding(horizontal = 28.dp, vertical = 88.dp),
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(
            targetState = sentence,
            animationSpec = if (eInk) snap() else tween(SENTENCE_FADE_MS),
            label = "focus-sentence",
        ) { text ->
            val scrollState = rememberScrollState()
            LaunchedEffect(text) { scrollState.scrollTo(0) }
            val fontSizeSp = focusSentenceFontSizeSp(prefs.fontSize, text.length)
            val lineHeightMultiplier = (prefs.lineHeight ?: DEFAULT_LINE_HEIGHT).toFloat().coerceIn(1.25f, 2.2f)
            val letterSpacingEm = previewLetterSpacing(prefs.letterSpacing)
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .widthIn(max = MAX_MEASURE)
                        .heightIn(min = maxHeight)
                        .verticalScroll(scrollState),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = text,
                        style = TextStyle(
                            color = theme.foreground,
                            fontFamily = fontFamily ?: FontFamily.Serif,
                            fontWeight = previewFontWeight(prefs.fontWeight),
                            fontSize = fontSizeSp.sp,
                            lineHeight = (fontSizeSp * lineHeightMultiplier).sp,
                            letterSpacing = letterSpacingEm,
                            textAlign = TextAlign.Center,
                            textDirection = TextDirection.Content,
                        ),
                    )
                }
            }
        }
    }
}

/**
 * Scales the reader's font size slightly upward for focal legibility while
 * gently stepping down for unusually long sentences so they fit comfortably
 * across screen sizes.
 */
internal fun focusSentenceFontSizeSp(readerFontSize: Double, charCount: Int): Float {
    val base = (BASE_SP * readerFontSize * FOCUS_SCALE).toFloat()
    val lengthFactor = when {
        charCount > 360 -> 0.82f
        charCount > 220 -> 0.90f
        else -> 1.0f
    }
    return (base * lengthFactor).coerceIn(MIN_SP, MAX_SP)
}

private const val BASE_SP = 18.0
private const val DEFAULT_LINE_HEIGHT = 1.5
private const val FOCUS_SCALE = 1.15
private const val MIN_SP = 16f
private const val MAX_SP = 36f
private const val LCD_SCRIM_ALPHA = 0.62f
private const val SCROLL_SCRIM_ALPHA = 0.82f
private const val EINK_SCRIM_ALPHA = 0.94f
private const val SENTENCE_FADE_MS = 120
private val MAX_MEASURE = 640.dp
private val SWIPE_THRESHOLD = 48.dp
