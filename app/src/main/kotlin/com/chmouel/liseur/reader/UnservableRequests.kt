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
 * can catch it. Each page web view's listener is wrapped as its
 * fragment's view is created, so such a request gets an empty 404 and
 * the rest of the book stays readable. [onBlocked] runs on that WebView
 * thread.
 */
internal class UnservableRequests(
    private val onBlocked: () -> Unit,
) : FragmentManager.FragmentLifecycleCallbacks() {
    override fun onFragmentViewCreated(fm: FragmentManager, f: Fragment, v: View, savedInstanceState: Bundle?) {
        v.forEachReadiumWebView { web ->
            val listener = web.listener ?: return@forEachReadiumWebView
            if (listener !is Guarded) web.listener = Guarded(listener, onBlocked)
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
