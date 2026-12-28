@file:Suppress("INVISIBLE_REFERENCE")
@file:OptIn(org.readium.r2.shared.InternalReadiumApi::class)

package com.chmouel.liseur.reader

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.navigator.HyperlinkNavigator
import org.readium.r2.navigator.R2BasicWebView
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.shared.util.AbsoluteUrl
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class UnservableRequestsTest {
    private val packageBase = checkNotNull(AbsoluteUrl("https://readium_package/"))
    private val served = WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(ByteArray(0)))

    /** Maps the request back to an href the way Readium's web view server does. */
    private val readium = object : R2BasicWebView.Listener {
        override val readingProgression = ReadingProgression.LTR
        override val verticalText = false
        override fun onFootnoteLinkActivated(url: AbsoluteUrl, context: HyperlinkNavigator.FootnoteContext) = Unit
        override fun shouldInterceptRequest(webView: WebView, request: WebResourceRequest): WebResourceResponse {
            packageBase.relativize(checkNotNull(AbsoluteUrl(request.url.toString())))
            return served
        }
    }

    private fun request(url: String) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = false
        override fun isRedirect() = false
        override fun hasGesture() = false
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    private val webView = WebView(ApplicationProvider.getApplicationContext())

    @Test
    fun `a resource name Readium cannot map is answered with a 404`() {
        val unsupported = request("https://readium_package/part:one.png")
        assertThrows(IllegalStateException::class.java) { readium.shouldInterceptRequest(webView, unsupported) }

        var blocked = 0
        val response = UnservableRequests.Guarded(readium) { blocked++ }.shouldInterceptRequest(webView, unsupported)

        assertEquals(404, response?.statusCode)
        assertEquals(1, blocked)
    }

    @Test
    fun `an ordinary resource is served by Readium`() {
        var blocked = 0
        val response = UnservableRequests.Guarded(readium) { blocked++ }
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))

        assertSame(served, response)
        assertEquals(0, blocked)
    }
}
