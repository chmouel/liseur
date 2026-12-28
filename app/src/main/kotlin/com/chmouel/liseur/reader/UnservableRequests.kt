@file:Suppress("INVISIBLE_REFERENCE")
@file:OptIn(org.readium.r2.shared.InternalReadiumApi::class)

package com.chmouel.liseur.reader

import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import java.io.ByteArrayInputStream
import org.readium.r2.navigator.R2BasicWebView

/**
 * Keeps a resource Readium cannot serve from crashing the app.
 *
 * Readium answers each page request by mapping its URL back to a
 * publication link, and some URLs a book can ask for make that throw:
 * a root-level name with a colon (`a:b.png` relativizes to what Android
 * reads as a URI with scheme `a`), or a path with `[` or `]`. It throws
 * on a WebView thread inside Readium's own client, where nothing else
 * can catch it. [onBlocked] runs on that WebView thread.
 *
 * Readium hands every page one shared listener and starts loading before
 * any fragment callback gives the view a chance to see it, so the shared
 * listener object is swapped for a guarded one while the navigator is
 * still being created. If that swap is refused (a Readium upgrade that
 * compiles the field away, say) the per-view wrap in
 * [onFragmentViewCreated] remains as a backstop.
 */
internal class UnservableRequests(
    private val onBlocked: () -> Unit,
) : FragmentManager.FragmentLifecycleCallbacks() {
    override fun onFragmentPreCreated(fm: FragmentManager, f: Fragment, savedInstanceState: Bundle?) {
        wrapSharedListener(f)
    }

    override fun onFragmentViewCreated(fm: FragmentManager, f: Fragment, v: View, savedInstanceState: Bundle?) {
        v.forEachReadiumWebView { web ->
            val listener = web.listener ?: return@forEachReadiumWebView
            if (listener !is Guarded) web.listener = Guarded(listener, onBlocked)
        }
    }

    private fun wrapSharedListener(fragment: Fragment) {
        val field = fragment.javaClass.declaredFields.firstOrNull { it.name == "webViewListener" } ?: return
        try {
            field.isAccessible = true
            val listener = field.get(fragment) as? R2BasicWebView.Listener ?: return
            if (listener !is Guarded) field.set(fragment, Guarded(listener, onBlocked))
        } catch (error: Exception) {
            Log.w("reader", "Readium's shared page listener could not be guarded early", error)
        }
    }

    internal class Guarded(
        private val delegate: R2BasicWebView.Listener,
        private val onBlocked: () -> Unit,
    ) : R2BasicWebView.Listener by delegate {
        override fun shouldInterceptRequest(webView: WebView, request: WebResourceRequest): WebResourceResponse? =
            try {
                delegate.shouldInterceptRequest(webView, request)
            } catch (error: Exception) {
                Log.w("reader", "Readium could not serve ${request.url}", error)
                onBlocked()
                WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            }
    }
}

private fun View.forEachReadiumWebView(action: (R2BasicWebView) -> Unit) {
    when (this) {
        is R2BasicWebView -> action(this)
        is ViewGroup -> for (i in 0 until childCount) getChildAt(i).forEachReadiumWebView(action)
    }
}
