package com.chmouel.liseur.reader

import android.annotation.SuppressLint
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inspector.WindowInspector
import android.webkit.WebView
import androidx.annotation.RequiresApi
import com.chmouel.liseur.reader.chrome.visibleWebViewCache
import org.json.JSONArray
import kotlin.math.min
import kotlin.math.roundToInt

/** A stationary long press on the first or last line must never start a turn. */
internal fun selectionEdge(startY: Float, y: Float, height: Int, density: Float): Int {
    val band = min(32f * density, height * 0.12f)
    val travel = 12f * density
    return when {
        y < band && startY - y >= travel -> -1
        y > height - band && y - startY >= travel -> 1
        else -> 0
    }
}

/**
 * Observe the native drag without consuming it. Track DOWN and MOVE synchronously:
 * only the timer for a held edge crosses the WebView's asynchronous JS bridge.
 */
internal class SelectionEdgeDrag(
    private val root: View,
    private val enabled: () -> Boolean,
    private val scrolling: () -> Boolean,
    private val eInk: () -> Boolean,
    private val onEndpoint: (RectF) -> Unit,
) {
    private val shown = visibleWebViewCache(root)
    private val origin = IntArray(2)
    private val density = root.resources.displayMetrics.density
    private val handles = mutableSetOf<View>()
    private var turnRequested = false
    private var selected = false
    private var replaying = false
    private var startY: Float? = null
    private var edge = 0
    private var generation = 0
    private var move: MotionEvent? = null
    private var target: View? = null
    private var page: WebView? = null
    private var url: String? = null
    private val step = Runnable { advance() }
    private val discover = Runnable {
        if (selected && Build.VERSION.SDK_INT >= 29) observeHandles()
    }

    fun selectionChanged(active: Boolean) {
        if (active && !selected && startY != null && !scrolling()) rememberRange()
        selected = active
        root.removeCallbacks(discover)
        if (!active) {
            cancel()
            handles.forEach { it.setOnTouchListener(null) }
            handles.clear()
        } else if (Build.VERSION.SDK_INT >= 29) {
            // The popup windows can arrive a frame after ActionMode.
            if (handles.isEmpty()) discover.run()
            root.postDelayed(discover, 120)
        }
    }

    private fun rememberRange(event: MotionEvent? = null) {
        val web = shown.current() ?: return
        page = web
        url = web.url
        web.getLocationOnScreen(origin)
        val x = event?.rawX?.minus(origin[0]) ?: 0f
        val y = event?.rawY?.minus(origin[1]) ?: 0f
        web.evaluateJavascript("""
            (function (x, y, pixels, chooseEndpoint) {
              var s = getSelection(), lock = window.__liseurLead;
              if (!lock) return;
              if (lock.previewStyle) {
                CSS.highlights.delete(lock.previewName);
                lock.previewStyle.remove();
              }
              lock.previewStyle = lock.project = null;
              lock.anchor = s && !s.isCollapsed && s.rangeCount
                ? s.getRangeAt(0).cloneRange() : null;
              lock.forward = null;
              if (!lock.anchor || !chooseEndpoint || !pixels) return;
              // The nearest endpoint is the one the grabbed native handle moves.
              lock.forward = ($HANDLE_FORWARD)(lock.anchor, x, y, pixels);
            })($x, $y, ${web.width}, ${event != null})
        """, null)
    }

    private fun finishTurn(web: WebView, event: MotionEvent) {
        val serial = generation
        val resource = web.url
        val x = event.rawX - origin[0]
        val y = event.rawY - origin[1]
        fun owns() = generation == serial && web.isAttachedToWindow &&
            web.url == resource && shown.current() === web
        fun current() = owns() && enabled()
        // Let the real UP reach Chromium before restoring a stale endpoint.
        web.post {
            if (!current()) {
                if (owns()) web.evaluateJavascript(CLEAR, null)
                return@post
            }
            // STEP may move the DOM before its offset callback loses a gesture race.
            // Sync the native scroll before hit-testing the released endpoint.
            web.evaluateJavascript("($VIEWPORT)(${web.width})") viewportCallback@{ value ->
                if (!current()) {
                    if (owns()) web.evaluateJavascript(CLEAR, null)
                    return@viewportCallback
                }
                val viewport = runCatching { JSONArray(value) }.getOrNull()
                if (viewport == null) {
                    web.evaluateJavascript(CLEAR, null)
                    return@viewportCallback
                }
                web.scrollTo(viewport.optInt(0, web.scrollX), viewport.optInt(1, web.scrollY))
                web.evaluateJavascript("($PROJECT)($x, $y, ${web.width}, true)") projectCallback@{ answer ->
                    if (!current() || answer == null || !answer.startsWith("[")) return@projectCallback
                    SelectionExtension.restoreHandles(web, answer)?.let(onEndpoint)
                }
            }
        }
    }

    fun cancel() {
        if (!scrolling() || turnRequested) page?.evaluateJavascript(CLEAR, null)
        turnRequested = false
        startY = null
        target = null
        page = null
        stop()
    }

    private fun stop() {
        generation++
        root.removeCallbacks(step)
        edge = 0
        move?.recycle()
        move = null
    }

    fun touch(event: MotionEvent, handle: View? = null) {
        if (replaying) return
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            cancel()
            if (enabled()) {
                startY = event.rawY
                target = handle
                if (handle != null && !scrolling()) rememberRange(event)
            }
            return
        }
        val down = startY ?: return
        val active = page
        if (event.actionMasked == MotionEvent.ACTION_UP && turnRequested && active != null && target === handle) {
            page = null
            cancel()
            finishTurn(active, event)
            return
        }
        if (event.actionMasked != MotionEvent.ACTION_MOVE || event.pointerCount != 1 ||
            target !== handle || !enabled()
        ) {
            cancel()
            return
        }
        if (!selected) return
        val web = shown.current() ?: return cancel()
        if (page == null) {
            page = web
            url = web.url
        }
        if (page !== web || url != web.url) return cancel()
        web.getLocationOnScreen(origin)
        if (turnRequested) {
            val x = event.rawX - origin[0]
            val y = event.rawY - origin[1]
            web.evaluateJavascript("window.__liseurLead.project?.($x, $y, ${web.width}, false)", null)
        }
        val next = selectionEdge(down - origin[1], event.rawY - origin[1], web.height, density)
        if (next != edge) {
            stop()
            edge = next
            if (edge != 0) root.postDelayed(step, if (scrolling()) 220 else 450)
        }
        if (edge != 0) {
            move?.recycle()
            move = MotionEvent.obtainNoHistory(event)
        }
    }

    private fun advance() {
        val web = page ?: return
        val held = move ?: return
        val receiver = target ?: web
        fun valid() = selected && enabled() && receiver.isAttachedToWindow &&
            web.isAttachedToWindow && web.url == url && shown.current() === web
        if (!valid()) return cancel()
        val serial = generation
        val scroll = scrolling()
        val paper = eInk()
        val y = held.rawY - origin[1]
        val depth = (1 - min(y, web.height - y) / (32f * density)).coerceIn(0f, 1f)
        val distance = if (paper) web.height / 4 else (density * (3 + 15 * depth)).roundToInt()
        val x = held.rawX - origin[0]
        // UP may arrive before the callback. PROJECT checks whether the turn actually ran.
        if (!scroll) turnRequested = true
        web.evaluateJavascript("($STEP)($edge, $scroll, $distance, ${web.width}, $x, $y)") { value ->
            if (generation != serial || !valid()) return@evaluateJavascript
            val offset = runCatching { JSONArray(value) }.getOrNull() ?: return@evaluateJavascript
            // Readium suppresses native scrolling while selecting. Synchronize the
            // surface too, then let Chromium hit-test the still-held pointer again.
            web.scrollTo(offset.optInt(0, web.scrollX), offset.optInt(1, web.scrollY))
            if (scroll) {
                val latest = move ?: return@evaluateJavascript
                val event = MotionEvent.obtainNoHistory(latest)
                try {
                    replaying = true
                    event.addBatch(SystemClock.uptimeMillis(), event.x, event.y, event.pressure, event.size, event.metaState)
                    receiver.getLocationOnScreen(origin)
                    event.offsetLocation(latest.rawX - origin[0] - event.x, latest.rawY - origin[1] - event.y)
                    receiver.dispatchTouchEvent(event)
                } finally {
                    web.getLocationOnScreen(origin)
                    replaying = false
                    event.recycle()
                }
            }
            if (generation == serial) {
                root.postDelayed(step, when {
                    !scroll -> 800L
                    paper -> 400L
                    else -> 24L
                })
            }
        }
    }

    // Re-grabbed handles have their own windows. Older Android or an unknown
    // provider keeps its normal handle behavior; never claim an arbitrary popup.
    @RequiresApi(29)
    @SuppressLint("ClickableViewAccessibility")
    private fun observeHandles() {
        val web = shown.current() ?: return
        val found = mutableSetOf<View>()
        for (window in WindowInspector.getGlobalWindowViews()) {
            val params = window.layoutParams as? WindowManager.LayoutParams ?: continue
            if (params.type != WindowManager.LayoutParams.TYPE_APPLICATION_SUB_PANEL ||
                params.token != web.windowToken || params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0
            ) continue
            var leaf = window
            while (leaf is ViewGroup && leaf.childCount == 1) leaf = leaf.getChildAt(0)
            if (leaf.javaClass.name != "org.chromium.android_webview.PopupTouchHandleDrawable" ||
                leaf.javaClass.superclass != View::class.java || leaf.javaClass.classLoader === root.context.classLoader
            ) continue
            found.add(leaf)
            if (handles.add(leaf)) {
                leaf.setOnTouchListener { view, event ->
                    touch(event, view)
                    false
                }
            }
        }
        for (old in handles - found) {
            if (target === old) cancel()
            old.setOnTouchListener(null)
            handles.remove(old)
        }
    }

    companion object {
        private const val HANDLE_FORWARD = """
            function (range, x, y, pixels) {
              var scale = document.documentElement.getBoundingClientRect().width / pixels;
              x *= scale;
              y *= scale;
              function distance(toStart) {
                var endpoint = range.cloneRange();
                endpoint.collapse(toStart);
                var rect = endpoint.getBoundingClientRect();
                return Math.hypot(x - (rect.left + rect.right) / 2,
                                  y - (rect.top + rect.bottom) / 2);
              }
              return distance(false) <= distance(true);
            }
        """

        private const val CLEAR = """
            (function () {
              var lock = window.__liseurLead;
              if (!lock) return;
              if (lock.previewStyle) {
                CSS.highlights.delete(lock.previewName);
                lock.previewStyle.remove();
              }
              lock.anchor = lock.previewStyle = lock.project = null;
              lock.forward = null;
            })()
        """

        // A long paragraph can span many columns. Chromium can keep hit-testing
        // the old column even after both viewports have moved. Paint the held
        // endpoint without replacing the real range until the handle is released.
        private const val PROJECT = """
            function (x, y, pixels, finish) {
              var lock = window.__liseurLead, s = getSelection();
              if (!lock) return null;
              var anchor = lock.project && lock.anchor, forward = lock.forward;
              if (finish) { $CLEAR; }
              if (!anchor || !anchor.startContainer.isConnected || !anchor.endContainer.isConnected ||
                  !s || s.isCollapsed || !pixels || typeof forward !== 'boolean') return null;
              var range = anchor.cloneRange();
              var width = document.documentElement.getBoundingClientRect().width;
              var scale = width / pixels;
              x = Math.max(1, Math.min(width - 1, x * scale));
              y = Math.max(1, Math.min(innerHeight - 1, y * scale));
              var point = document.caretRangeFromPoint(x, y);
              // A lift in a page margin may hit the body rather than the nearest line.
              if (finish && (!point || point.startContainer.nodeType !== 3)) {
                var dy = y > innerHeight / 2 ? -12 : 12;
                for (var line = y + dy; line > 0 && line < innerHeight; line += dy) {
                  point = document.caretRangeFromPoint(x, line);
                  if (point && point.startContainer.nodeType === 3) break;
                }
              }
              if (!point || point.startContainer.nodeType !== 3) return null;
              var node = point.startContainer, offset = point.startOffset;
              var fixed = anchor.cloneRange();
              fixed.collapse(forward);
              var before = point.compareBoundaryPoints(Range.START_TO_START, fixed) < 0;
              var movingForward = !before;
              if (before) {
                range.setStart(node, offset);
                range.setEnd(fixed.startContainer, fixed.startOffset);
              } else {
                range.setStart(fixed.startContainer, fixed.startOffset);
                range.setEnd(node, offset);
              }
              if (range.collapsed) return null;
              if (!finish) {
                if (lock.previewStyle) CSS.highlights.set(lock.previewName, new Highlight(range));
                return null;
              }
              var endpoint = (${SelectionExtension.ENDPOINT})(range, movingForward);
              if (!endpoint) return null;
              s.removeAllRanges();
              s.addRange(range);
              return endpoint;
            }
        """

        const val STEP = """
            function (direction, scroll, distance, pixels, x, y) {
              var s = getSelection(), root = document.documentElement, el = document.scrollingElement;
              if (!s || s.isCollapsed || !el || !pixels || getComputedStyle(root).writingMode !== 'horizontal-tb') return null;
              var width = root.getBoundingClientRect().width, scale = pixels / width;
              if (!width) return null;
              if (scroll) {
                var old = window.scrollY;
                el.scrollTop = old + direction * distance / scale;
                if (old === window.scrollY) return null;
                return [null, Math.round(window.scrollY * scale)];
              }
              var lock = window.__liseurLead;
              if (!lock || lock.selectionX == null || !lock.anchor) return null;
              var rtl = getComputedStyle(document.body).direction === 'rtl';
              var sign = rtl ? -1 : 1, index = Math.round(sign * lock.selectionX / width);
              var next = index + direction;
              if (next < 0 || (next + 1) * width > el.scrollWidth + 1) return null;
              if (!lock.project) {
                lock.project = $PROJECT;
                if (lock.forward == null) lock.forward = direction > 0;
                if (window.CSS && CSS.highlights && window.Highlight) {
                  lock.previewName = "liseur-edge-" + lock.token;
                  lock.previewStyle = document.createElement('style');
                  lock.previewStyle.textContent = '::highlight(' + lock.previewName +
                    '){background-color:rgba(74,144,226,0.4)}';
                  document.head.appendChild(lock.previewStyle);
                }
              }
              el.scrollLeft = sign * next * width;
              lock.selectionX = window.scrollX;
              lock.project(x, y, pixels, false);
              return [Math.round((window.scrollX + (rtl ? el.scrollWidth - width : 0)) * scale), null];
            }
        """

        const val VIEWPORT = """
            function (pixels) {
              var root = document.documentElement, el = document.scrollingElement;
              var width = root.getBoundingClientRect().width;
              if (!el || !width || !pixels) return null;
              var scale = pixels / width;
              var rtl = getComputedStyle(document.body).direction === 'rtl';
              return [Math.round((window.scrollX + (rtl ? el.scrollWidth - width : 0)) * scale),
                      Math.round(window.scrollY * scale)];
            }
        """
    }
}
