package com.chmouel.liseur.reader

import android.view.View
import android.webkit.WebView
import com.chmouel.liseur.reader.chrome.attachedWebViews
import com.chmouel.liseur.translate.PageSentence
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.shared.ExperimentalReadiumApi

/**
 * A tap on the passage being read aloud when the page itself paints the
 * mark rather than a Readium decoration (translated-page TTS or an
 * aligned audiobook).
 *
 * When a Readium decoration marks the words, its own listener toggles
 * the chrome — with the player, and its Stop — rather than turning the
 * page under the voice. When the page paints the mark itself, no
 * decoration is activated and a tap in a side zone would fall through
 * to the tap zones and turn the page.
 *
 * Registered before the zones, this listener claims the tap while a
 * page-painted mark is active and asks the page whether the finger
 * landed on the marked words: on them, the chrome is toggled, exactly
 * as the decoration's listener does; off them, or when the page does
 * not answer in time, the event is handed to [onZoneTap] — the zones
 * themselves — so the tap means what it would have meant anyway.
 */
@OptIn(ExperimentalReadiumApi::class)
internal class SpokenMarkTaps(
    private val scope: CoroutineScope,
    private val gate: () -> Boolean,
    private val isCurrent: () -> Boolean,
    private val isPinching: () -> Boolean = { false },
    private val onToggleChrome: () -> Unit,
    private val onZoneTap: (TapEvent) -> Unit,
    private val markedOnPage: suspend (TapEvent) -> Boolean,
) : InputListener {

    override fun onTap(event: TapEvent): Boolean {
        if (!gate()) return false
        // A tap still being decided takes no second one. Handing it to
        // the zones instead would let one touch both turn the page and
        // toggle the chrome a blink later; queueing it would act on a
        // page the reader has stopped looking at. A decision lasts at
        // most [DECIDE_MS], and a dropped tap can be made again.
        if (deciding) return true
        deciding = true
        scope.launch {
            try {
                // The page is given [DECIDE_MS] to answer, all its views
                // counted together: a tap that waits any longer stops
                // feeling like a tap.
                val onMark = withTimeoutOrNull(DECIDE_MS) { markedOnPage(event) } == true
                // The reader may have turned away, or a second finger may
                // have turned the tap into a pinch, while the page answered.
                if (!isCurrent() || isPinching()) return@launch
                if (onMark) onToggleChrome() else onZoneTap(event)
            } finally {
                deciding = false
            }
        }
        return true
    }

    private var deciding = false

    companion object {
        /**
         * The longest a tap is held for the page's answer. A tap that
         * waits for the page to get around to replying stops feeling
         * like a tap, so past this it is the zones' to answer, as it
         * would have been at once.
         */
        const val DECIDE_MS = 250L

        /**
         * Whether this listener takes the tap: either the page is
         * translated and the voice is reading its translation with a
         * sentence to find, or an untranslated page shows an aligned
         * audiobook highlight, and in either case the page paints the
         * mark itself. When a Readium decoration owns the mark, its own
         * listener takes the tap — and two listeners must not toggle the
         * chrome twice.
         */
        fun claims(
            pinching: Boolean,
            pageTranslated: Boolean,
            sentence: PageSentence?,
            decorationOwnsMark: Boolean,
            audioHighlight: Boolean = false,
        ): Boolean = !pinching && !decorationOwnsMark &&
            ((pageTranslated && sentence != null) || (!pageTranslated && audioHighlight))

        /** What the page's answer says: on the marked words, or anything else — off them, another document, no answer at all. */
        fun onMark(answer: String?): Boolean = answer?.trim() == "true"

        /**
         * The tap point, in the publication view's pixels, as fractions
         * of a web view placed at [left], [top] in the same space and
         * [width] by [height], or null when the point is outside it.
         */
        fun fraction(x: Float, y: Float, left: Float, top: Float, width: Float, height: Float): Pair<Float, Float>? {
            if (width <= 0f || height <= 0f) return null
            val fx = (x - left) / width
            val fy = (y - top) / height
            if (fx < 0f || fx > 1f || fy < 0f || fy > 1f) return null
            return fx to fy
        }
    }
}

/**
 * Whether [event]'s tap landed on the shown words the page under [root]
 * marks as [sentence]'s. The point arrives in the publication view's
 * pixels and is sent on as a fraction of the web view holding the
 * sentence's chapter, which is the only one asked; the fraction is the
 * same fraction however the page scales its words.
 */
internal suspend fun pageMarksAt(root: View, event: TapEvent, sentence: PageSentence): Boolean =
    webMarksAt(root, event, sentence.href) { url, fx, fy ->
        PageSwaps.markedAt(url, sentence, fx, fy)
    }

/**
 * Evaluates [script] against the attached web view under [root] holding
 * [canonicalPath] and containing [event]'s tap point, returning whether
 * the page answered `true`.
 */
internal suspend fun webMarksAt(
    root: View,
    event: TapEvent,
    canonicalPath: String,
    script: (url: String, fx: Float, fy: Float) -> String,
): Boolean {
    val origin = IntArray(2)
    root.getLocationInWindow(origin)
    val x = origin[0] + event.point.x
    val y = origin[1] + event.point.y
    for (web in attachedWebViews(root)) {
        val url = web.url ?: continue
        if (ResourceAddress.canonicalPath(url) != canonicalPath) continue
        web.getLocationInWindow(origin)
        val at = SpokenMarkTaps.fraction(
            x, y,
            origin[0].toFloat(), origin[1].toFloat(),
            web.width.toFloat(), web.height.toFloat(),
        ) ?: continue
        val answer = web.evaluate(script(url, at.first, at.second))
        if (SpokenMarkTaps.onMark(answer)) return true
    }
    return false
}

// What [script] gives back, or null when the view cannot be asked at all.
private suspend fun WebView.evaluate(script: String): String? =
    suspendCancellableCoroutine { continuation ->
        try {
            evaluateJavascript(script) { if (continuation.isActive) continuation.resume(it) }
        } catch (e: Exception) {
            if (continuation.isActive) continuation.resume(null)
        }
    }
