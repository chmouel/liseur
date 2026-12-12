package com.chmouel.liseur.reader

import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.webkit.WebView
import com.chmouel.liseur.reader.chrome.visibleWebView
import java.util.UUID
import org.json.JSONArray
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.publication.Locator

/** The anchor belongs to one live document. A repeated quote is never enough to recover it. */
internal class SelectionExtension private constructor(
    private val web: WebView,
    val start: Locator,
    private val key: String,
) {
    fun current(nav: EpubNavigatorFragment): Boolean =
        web.isAttachedToWindow && ResourceAddress.shows(web.url, start.href.toString()) &&
            nav.view?.let(::visibleWebView) === web

    suspend fun visible(): Boolean? = web.evaluateSelection("""
        (function () {
          var saved = window['$key'];
          if (!saved || !saved.range.startContainer.isConnected || !saved.range.endContainer.isConnected ||
              saved.range.toString() !== saved.text) return null;
          var r = saved.range.cloneRange();
          r.collapse(true);
          var b = r.getBoundingClientRect();
          return b.right >= 0 && b.left < innerWidth && b.bottom > 0 && b.top < innerHeight;
        })()
    """)?.toBooleanStrictOrNull()

    fun discard() {
        web.evaluateJavascript("""
            (function () {
              var saved = window['$key'];
              if (!saved) return;
              if (saved.style) {
                CSS.highlights.delete('$key');
                saved.style.remove();
              }
              delete window['$key'];
            })()
        """, null)
    }

    suspend fun finish(nav: EpubNavigatorFragment, stillWanted: () -> Boolean): RectF? {
        if (!current(nav) || !stillWanted()) return null
        val answer = web.evaluateSelection("($JOIN)(window['$key'])") ?: return null
        if (!current(nav) || !stillWanted()) return null
        return restoreHandles(web, answer)
    }

    companion object {
        fun restoreHandles(web: WebView, answer: String): RectF? {
            val r = rangeRect(web, answer) ?: return null
            // Changing a live Range hides Chromium's draggable handles. A tap inside the
            // selected word restores them without starting another long-press gesture.
            val time = SystemClock.uptimeMillis()
            web.selectionTouch(time, MotionEvent.ACTION_DOWN, r.centerX(), r.centerY())
            web.selectionTouch(time, MotionEvent.ACTION_UP, r.centerX(), r.centerY())
            val origin = IntArray(2)
            web.getLocationInWindow(origin)
            r.offset(origin[0].toFloat(), origin[1].toFloat())
            return r
        }

        suspend fun visibleEndpoint(web: WebView): RectF? {
            val answer = web.evaluateSelection("($CURRENT_ENDPOINT)()") ?: return null
            val r = rangeRect(web, answer) ?: return null
            val origin = IntArray(2)
            web.getLocationInWindow(origin)
            r.offset(origin[0].toFloat(), origin[1].toFloat())
            return r
        }

        private fun rangeRect(web: WebView, answer: String): RectF? {
            val bounds = runCatching { JSONArray(answer) }.getOrNull() ?: return null
            val pageWidth = bounds.optDouble(4).toFloat()
            if (web.width <= 0 || pageWidth <= 0f) return null
            val scale = web.width / pageWidth
            val r = RectF(
                bounds.optDouble(0).toFloat() * scale, bounds.optDouble(1).toFloat() * scale,
                bounds.optDouble(2).toFloat() * scale, bounds.optDouble(3).toFloat() * scale,
            )
            return r.takeIf {
                it.centerX() in 0f..web.width.toFloat() && it.centerY() in 0f..web.height.toFloat()
            }
        }

        suspend fun begin(nav: EpubNavigatorFragment, locator: Locator): SelectionExtension? {
            val web = nav.view?.let(::visibleWebView) ?: return null
            val key = "liseur-extend-${UUID.randomUUID()}"
            val anchor = SelectionExtension(web, locator, key)
            if (!anchor.current(nav)) return null
            var retained = false
            try {
                val answer = web.evaluateSelection("""
                    (function () {
                      var s = getSelection();
                      if (!s || s.isCollapsed || s.rangeCount !== 1) return false;
                      var range = s.getRangeAt(0).cloneRange();
                      var text = range.toString();
                      if (!text.trim()) return false;
                      var saved = window['$key'] = {range: range, text: text};
                      if (window.CSS && CSS.highlights && window.Highlight) {
                        saved.style = document.createElement('style');
                        saved.style.textContent = '::highlight($key){text-decoration:underline;' +
                            'background-color:rgba(74,144,226,0.22)}';
                        document.head.appendChild(saved.style);
                        CSS.highlights.set('$key', new Highlight(range));
                      }
                      return true;
                    })()
                """)
                retained = answer == "true" && anchor.current(nav)
                return anchor.takeIf { retained }
            } finally {
                if (!retained) anchor.discard()
            }
        }

        const val VIEWPORT_WIDTH = """
            function () {
              var root = document.documentElement, el = document.scrollingElement || root;
              var reported = el.clientWidth || innerWidth;
              if (!(reported > 0)) return 0;
              var view = root.style.getPropertyValue('--USER__view').trim();
              var scroll = root.style.getPropertyValue('--USER__scroll').trim();
              var writing = getComputedStyle(root).getPropertyValue('writing-mode') || '';
              var visual = window.visualViewport && window.visualViewport.width;
              if (visual > 0) return visual;
              if (view !== 'readium-scroll-on' && scroll !== 'readium-scroll-on' &&
                  writing.indexOf('vertical') !== 0) {
                var span = el.scrollWidth, screens = Math.round(span / reported);
                if (span > 0 && screens > 1 && screens <= 20000) return span / screens;
              }
              return reported;
            }
        """

        const val ENDPOINT = """
            function (range, forward) {
              var rects = range.getClientRects();
              for (var i = 0; i < rects.length; i++) {
                var r = rects[forward ? rects.length - 1 - i : i];
                if (r.width < 1 || r.height < 1 || r.left < 0 || r.right > innerWidth ||
                    r.top < 0 || r.bottom > innerHeight) continue;
                var x = (r.left + r.right) / 2, y = (r.top + r.bottom) / 2;
                var hit = document.elementFromPoint(x, y), caret = document.caretRangeFromPoint(x, y);
                if (!hit || hit.closest('a[href],button,input,textarea,select,[contenteditable]') ||
                    !caret || !range.isPointInRange(caret.startContainer, caret.startOffset)) continue;
                return [r.left, r.top, r.right, r.bottom, ($VIEWPORT_WIDTH)()];
              }
              return null;
            }
        """

        // Use the endpoint still on screen for the popup. The union of the
        // selected rects can span many columns, with its centre outside the WebView.
        const val CURRENT_ENDPOINT = """
            function () {
              var s = getSelection();
              if (!s || s.isCollapsed || s.rangeCount !== 1) return null;
              var range = s.getRangeAt(0), rects = range.getClientRects();
              if (!rects.length) return null;
              var start = rects[0], end = rects[rects.length - 1];
              var visible = function (r) {
                return r.width >= 1 && r.height >= 1 && r.left >= 0 && r.right <= innerWidth &&
                    r.top >= 0 && r.bottom <= innerHeight;
              };
              var forward = visible(end) || !visible(start);
              return ($ENDPOINT)(range, forward);
            }
        """

        const val JOIN = """
            function (saved) {
              var s = getSelection();
              if (!saved || !s || s.isCollapsed || s.rangeCount !== 1) return null;
              var a = saved.range, b = s.getRangeAt(0);
              if (!a.startContainer.isConnected || !a.endContainer.isConnected ||
                  a.toString() !== saved.text || !b.toString().trim()) return null;
              var earlier = b.compareBoundaryPoints(Range.START_TO_START, a) < 0;
              var endpoint = ($ENDPOINT)(b, !earlier);
              if (!endpoint) return null;
              if (!earlier) b.setStart(a.startContainer, a.startOffset);
              if (b.compareBoundaryPoints(Range.END_TO_END, a) < 0) b.setEnd(a.endContainer, a.endOffset);
              return endpoint;
            }
        """
    }
}
