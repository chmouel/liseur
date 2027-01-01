@file:Suppress("INVISIBLE_REFERENCE")
@file:OptIn(org.readium.r2.shared.InternalReadiumApi::class)

package com.chmouel.liseur.reader

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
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
    private fun readium(response: WebResourceResponse) = object : R2BasicWebView.Listener {
        override val readingProgression = ReadingProgression.LTR
        override val verticalText = false
        override fun onFootnoteLinkActivated(url: AbsoluteUrl, context: HyperlinkNavigator.FootnoteContext) = Unit
        override fun shouldInterceptRequest(webView: WebView, request: WebResourceRequest): WebResourceResponse {
            packageBase.relativize(checkNotNull(AbsoluteUrl(request.url.toString())))
            return response
        }
    }

    private fun request(url: String, method: String = "GET") = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = false
        override fun isRedirect() = false
        override fun hasGesture() = false
        override fun getMethod() = method
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    private val webView = WebView(ApplicationProvider.getApplicationContext())

    @Test
    fun `a resource name Readium cannot map is answered with a 404`() {
        val unsupported = request("https://readium_package/part:one.png")
        val readium = readium(served)
        assertThrows(IllegalStateException::class.java) { readium.shouldInterceptRequest(webView, unsupported) }

        var blocked = 0
        val response = UnservableRequests.Guarded(readium) { blocked++ }.shouldInterceptRequest(webView, unsupported)

        assertEquals(404, response?.statusCode)
        assertEquals(1, blocked)
    }

    @Test
    fun `an ordinary resource is served by Readium`() {
        var blocked = 0
        val response = UnservableRequests.Guarded(readium(served)) { blocked++ }
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))

        assertSame(served, response)
        assertEquals(0, blocked)
    }

    @Test
    fun `well formed xhtml keeps xml parsing`() {
        val chapter = """<!DOCTYPE html PUBLIC "-//W3C//DTD XHTML 1.1//EN" "http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd">
            <html xmlns="http://www.w3.org/1999/xhtml"><head><script src="chapter.js" /></head><body>&nbsp;</body></html>"""
        val body = CloseTrackingInputStream(chapter.toByteArray())
        val servedXhtml = WebResourceResponse(
            "application/xhtml+xml",
            "utf-8",
            body,
        )

        val response = UnservableRequests.Guarded(readium(servedXhtml)) {}
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))

        assertSame(servedXhtml, response)
        assertEquals("application/xhtml+xml", response?.mimeType)
        assertEquals(chapter, response?.data?.bufferedReader()?.readText())
        assertTrue(body.closed)
    }

    @Test
    fun `malformed xhtml uses html parsing`() {
        val chapter = """<html xmlns="http://www.w3.org/1999/xhtml">
            <head><title/><meta><script src="chapter.js" />
            <script id="readium-injected">window.ready = true;</script></head>
            <body><p>café</p></body>
            </html>"""
        val body = CloseTrackingInputStream(chapter.toByteArray(Charsets.UTF_8))
        val servedXhtml = WebResourceResponse(
            "application/xhtml+xml",
            null,
            body,
        )

        val response = UnservableRequests.Guarded(readium(servedXhtml)) {}
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))

        assertSame(servedXhtml, response)
        assertEquals("text/html", response?.mimeType)
        assertEquals("utf-8", response?.encoding)
        val rendered = checkNotNull(response?.data).bufferedReader(Charsets.UTF_8).readText()
        val html = Jsoup.parse(rendered)
        assertTrue(html.selectFirst("title")?.text().isNullOrEmpty())
        assertTrue(html.selectFirst("script[src=chapter.js]") != null)
        assertTrue(html.selectFirst("script#readium-injected")?.data()?.contains("window.ready = true;") == true)
        assertTrue(html.body().text().contains("café"))
        assertTrue(body.closed)
    }

    @Test
    fun `malformed xhtml preserves void elements and normalizes raw script and style content`() {
        val chapter = """<html xmlns="http://www.w3.org/1999/xhtml">
            <head><title/><meta><script src="chapter.js" />
            <script id="raw">if (a < b && c > d) { const f = () => 1; }</script>
            <script id="entities">if (a &amp;&amp; b) { window.entityScriptRan = true; }</script>
            <script id="cdata"><![CDATA[window.x = "&amp;";]]></script>
            <style id="css"><![CDATA[body > p { color: red; }]]></style></head>
            <body><p>a<br/>b<br>c</p><p id="lit"><![CDATA[<b>literal</b>]]></p><svg xmlns="http://www.w3.org/2000/svg"><text><![CDATA[a & b]]></text></svg></body>
            </html>"""
        val body = CloseTrackingInputStream(chapter.toByteArray(Charsets.UTF_8))
        val servedXhtml = WebResourceResponse("application/xhtml+xml", null, body)

        val response = UnservableRequests.Guarded(readium(servedXhtml)) {}
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))

        assertEquals("text/html", response?.mimeType)
        assertEquals("utf-8", response?.encoding)
        val rendered = checkNotNull(response?.data).bufferedReader(Charsets.UTF_8).readText()
        assertFalse(rendered.contains("</br>"))
        assertFalse(rendered.contains("<![CDATA[window.x"))
        assertFalse(rendered.contains("<![CDATA[<b>literal</b>]]>"))

        val html = Jsoup.parse(rendered)
        assertEquals(2, html.select("body p").first()?.select("br")?.size)
        assertEquals("if (a < b && c > d) { const f = () => 1; }", html.selectFirst("script#raw")?.data())
        assertEquals("if (a && b) { window.entityScriptRan = true; }", html.selectFirst("script#entities")?.data())
        assertEquals("window.x = \"&amp;\";", html.selectFirst("script#cdata")?.data())
        assertEquals("body > p { color: red; }", html.selectFirst("style#css")?.data())
        assertEquals("<b>literal</b>", html.selectFirst("p#lit")?.text())
        assertNull(html.selectFirst("p#lit b"))
        assertTrue(body.closed)
    }

    @Test
    fun `malformed xhtml without xmlns still normalizes html void and script tags`() {
        val chapter = """<html><head><title/><script src="a.js" /><script id="s">if (a < b && c > d) {}</script><style id="st">div > p { color: blue; }</style></head><body><p>a<br/>b<br>c</p></body></html>"""
        val servedXhtml = WebResourceResponse("application/xhtml+xml", "utf-8", ByteArrayInputStream(chapter.toByteArray(Charsets.UTF_8)))

        val response = UnservableRequests.Guarded(readium(servedXhtml)) {}
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))

        assertEquals("text/html", response?.mimeType)
        val rendered = checkNotNull(response?.data).bufferedReader(Charsets.UTF_8).readText()
        assertFalse(rendered.contains("</br>"))
        val html = Jsoup.parse(rendered)
        assertEquals(2, html.select("br").size)
        assertEquals("if (a < b && c > d) {}", html.selectFirst("script#s")?.data())
        assertEquals("div > p { color: blue; }", html.selectFirst("style#st")?.data())
    }

    @Test
    fun `rewritten malformed xhtml updates content type and content length headers`() {
        val chapter = """<html xmlns="http://www.w3.org/1999/xhtml"><head><title/><meta></head><body><p>café</p></body></html>"""
        val rawBytes = chapter.toByteArray(Charsets.UTF_8)
        val headers = mapOf(
            "Content-Type" to "application/xhtml+xml; charset=utf-8",
            "Content-Length" to rawBytes.size.toString(),
            "Cache-Control" to "no-store",
        )
        val servedXhtml = WebResourceResponse(
            "application/xhtml+xml",
            "utf-8",
            200,
            "OK",
            headers,
            ByteArrayInputStream(rawBytes),
        )

        val response = UnservableRequests.Guarded(readium(servedXhtml)) {}
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))

        val rewrittenBytes = checkNotNull(response?.data).readBytes()
        assertEquals("text/html", response.mimeType)
        assertEquals("utf-8", response.encoding)
        assertEquals("text/html; charset=utf-8", response.responseHeaders?.get("Content-Type"))
        assertEquals(rewrittenBytes.size.toString(), response.responseHeaders?.get("Content-Length"))
        assertEquals("no-store", response.responseHeaders?.get("Cache-Control"))
    }

    @Test
    fun `head partial and error responses bypass xhtml preflight`() {
        val malformed = "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><meta></head></html>".toByteArray(Charsets.UTF_8)

        val headBody = CloseTrackingInputStream(malformed)
        val headResponse = WebResourceResponse("application/xhtml+xml", "utf-8", 200, "OK", emptyMap(), headBody)
        val headResult = UnservableRequests.Guarded(readium(headResponse)) {}
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml", method = "HEAD"))
        assertEquals("application/xhtml+xml", headResult?.mimeType)
        assertFalse(headBody.closed)

        val partialBody = CloseTrackingInputStream(malformed)
        val partialResponse = WebResourceResponse(
            "application/xhtml+xml",
            "utf-8",
            206,
            "Partial Content",
            mapOf("Content-Range" to "bytes 0-10/100"),
            partialBody,
        )
        val partialResult = UnservableRequests.Guarded(readium(partialResponse)) {}
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))
        assertEquals("application/xhtml+xml", partialResult?.mimeType)
        assertFalse(partialBody.closed)

        val rangeOn200Body = CloseTrackingInputStream(malformed)
        val rangeOn200Response = WebResourceResponse(
            "application/xhtml+xml",
            "utf-8",
            200,
            "OK",
            mapOf("content-range" to "bytes 0-10/100"),
            rangeOn200Body,
        )
        val rangeOn200Result = UnservableRequests.Guarded(readium(rangeOn200Response)) {}
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))
        assertEquals("application/xhtml+xml", rangeOn200Result?.mimeType)
        assertFalse(rangeOn200Body.closed)

        val errorBody = CloseTrackingInputStream(malformed)
        val errorResponse = WebResourceResponse("application/xhtml+xml", "utf-8", 404, "Not Found", emptyMap(), errorBody)
        val errorResult = UnservableRequests.Guarded(readium(errorResponse)) {}
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))
        assertEquals("application/xhtml+xml", errorResult?.mimeType)
        assertFalse(errorBody.closed)
    }

    @Test
    fun `declared charset in encoding parameterized mime type and blank encoding are handled`() {
        val wellFormedLatin1 = """<html xmlns="http://www.w3.org/1999/xhtml"><body><p>café</p></body></html>"""
            .toByteArray(Charsets.ISO_8859_1)
        val validLatin1Response = WebResourceResponse(
            "application/xhtml+xml",
            "ISO-8859-1",
            ByteArrayInputStream(wellFormedLatin1),
        )
        val validResult = UnservableRequests.Guarded(readium(validLatin1Response)) {}
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))
        assertEquals("application/xhtml+xml", validResult?.mimeType)
        assertEquals("ISO-8859-1", validResult?.encoding)
        assertTrue(wellFormedLatin1.contentEquals(validResult?.data?.readBytes()))

        val malformedLatin1 = """<html xmlns="http://www.w3.org/1999/xhtml"><head><meta></head><body><p>café</p></body></html>"""
            .toByteArray(Charsets.ISO_8859_1)
        val paramMimeResponse = WebResourceResponse(
            "application/xhtml+xml; charset=iso-8859-1",
            null,
            ByteArrayInputStream(malformedLatin1),
        )
        val paramResult = UnservableRequests.Guarded(readium(paramMimeResponse)) {}
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))
        assertEquals("text/html", paramResult?.mimeType)
        assertEquals("utf-8", paramResult?.encoding)
        val decodedParam = checkNotNull(paramResult?.data).bufferedReader(Charsets.UTF_8).readText()
        assertTrue(decodedParam.contains("café"))

        val blankEncodingResponse = WebResourceResponse(
            "application/xhtml+xml",
            "",
            ByteArrayInputStream("""<html xmlns="http://www.w3.org/1999/xhtml"><head><meta></head><body><p>café</p></body></html>""".toByteArray(Charsets.UTF_8)),
        )
        val blankResult = UnservableRequests.Guarded(readium(blankEncodingResponse)) {}
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))
        assertEquals("text/html", blankResult?.mimeType)
        assertEquals("utf-8", blankResult?.encoding)
        assertTrue(checkNotNull(blankResult?.data).bufferedReader(Charsets.UTF_8).readText().contains("café"))
    }

    @Test
    fun `internal dtd subset skips xml preflight without expanding entities`() {
        val billionLaughs = """<?xml version="1.0" encoding="utf-8"?>
            <!DOCTYPE html [
                <!ENTITY a "aaaaaaaaaa">
                <!ENTITY b "&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;">
                <!ENTITY c "&b;&b;&b;&b;&b;&b;&b;&b;&b;&b;">
                <!ENTITY d "&c;&c;&c;&c;&c;&c;&c;&c;&c;&c;">
                <!ENTITY e "&d;&d;&d;&d;&d;&d;&d;&d;&d;&d;">
                <!ENTITY f "&e;&e;&e;&e;&e;&e;&e;&e;&e;&e;">
            ]>
            <html xmlns="http://www.w3.org/1999/xhtml"><body><p>&f;</p><br></body></html>"""
        val rawBytes = billionLaughs.toByteArray(Charsets.UTF_8)
        val body = CloseTrackingInputStream(rawBytes)
        val servedXhtml = WebResourceResponse("application/xhtml+xml", "utf-8", body)

        val response = UnservableRequests.Guarded(readium(servedXhtml)) {}
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))

        assertEquals("application/xhtml+xml", response?.mimeType)
        assertTrue(body.closed)
        assertTrue(rawBytes.contentEquals(response?.data?.readBytes()))
    }

    @Test
    fun `exact 4 MiB boundary is inspected and recovered when malformed`() {
        val prefix = """<html xmlns="http://www.w3.org/1999/xhtml"><head><meta></head><body><p>""".toByteArray(Charsets.UTF_8)
        val suffix = """</p></body></html>""".toByteArray(Charsets.UTF_8)
        val fillerSize = 4 * 1024 * 1024 - prefix.size - suffix.size
        val bytes = ByteArray(4 * 1024 * 1024)
        prefix.copyInto(bytes, 0)
        bytes.fill('a'.code.toByte(), prefix.size, prefix.size + fillerSize)
        suffix.copyInto(bytes, prefix.size + fillerSize)
        val body = CloseTrackingInputStream(bytes)
        val servedXhtml = WebResourceResponse("application/xhtml+xml", "utf-8", body)

        val response = UnservableRequests.Guarded(readium(servedXhtml)) {}
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))

        assertEquals("text/html", response?.mimeType)
        assertTrue(body.closed)
    }

    @Test
    fun `io exception during preflight keeps original mime type and replays prefix`() {
        val prefix = "<html xmlns=\"http://www.w3.org/1999/xhtml\">".toByteArray(Charsets.UTF_8)
        val tail = "<body>ok</body></html>".toByteArray(Charsets.UTF_8)
        var failedOnce = false
        var closed = false
        var offset = 0
        val flakyBody = object : InputStream() {
            override fun read(): Int {
                val buf = ByteArray(1)
                val count = read(buf, 0, 1)
                return if (count < 0) -1 else buf[0].toInt() and 0xFF
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (offset < prefix.size) {
                    val count = minOf(len, prefix.size - offset)
                    prefix.copyInto(b, off, offset, offset + count)
                    offset += count
                    return count
                }
                if (!failedOnce) {
                    failedOnce = true
                    throw IOException("transient read failure")
                }
                val tailOffset = offset - prefix.size
                if (tailOffset >= tail.size) return -1
                val count = minOf(len, tail.size - tailOffset)
                tail.copyInto(b, off, tailOffset, tailOffset + count)
                offset += count
                return count
            }

            override fun close() {
                closed = true
            }
        }
        val servedXhtml = WebResourceResponse("application/xhtml+xml", "utf-8", flakyBody)
        var blocked = 0

        val response = UnservableRequests.Guarded(readium(servedXhtml)) { blocked++ }
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))

        assertEquals(0, blocked)
        assertEquals("application/xhtml+xml", response?.mimeType)
        assertFalse(closed)
        val replayed = checkNotNull(response?.data).use { it.readBytes() }
        assertTrue((prefix + tail).contentEquals(replayed))
        assertTrue(closed)
    }

    @Test
    fun `xhtml response with null data is passed through`() {
        val nullData = WebResourceResponse("application/xhtml+xml", "utf-8", null)
        var blocked = 0

        val response = UnservableRequests.Guarded(readium(nullData)) { blocked++ }
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))

        assertSame(nullData, response)
        assertEquals("application/xhtml+xml", response?.mimeType)
        assertEquals(0, blocked)
    }

    @Test
    fun `oversized xhtml keeps its original stream for webview`() {
        val bytes = ByteArray(4 * 1024 * 1024 + 64) { index -> ((index * 31) and 0x7F).toByte() }
        val body = CloseTrackingInputStream(bytes)
        val servedXhtml = WebResourceResponse("application/xhtml+xml", null, body)

        val response = UnservableRequests.Guarded(readium(servedXhtml)) {}
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))

        assertEquals("application/xhtml+xml", response?.mimeType)
        assertFalse(body.closed)
        assertTrue(body.available() > 0)
        val replayed = checkNotNull(response?.data).use { it.readBytes() }
        assertTrue(bytes.contentEquals(replayed))
        assertTrue(body.closed)
    }

    @Test
    fun `a resource without a mime type is passed through`() {
        val untyped = WebResourceResponse(null, "utf-8", ByteArrayInputStream(byteArrayOf(1, 2, 3)))
        var blocked = 0

        val response = UnservableRequests.Guarded(readium(untyped)) { blocked++ }
            .shouldInterceptRequest(webView, request("https://readium_package/OEBPS/chapter1.xhtml"))

        assertSame(untyped, response)
        assertEquals(0, blocked)
    }

    private class CloseTrackingInputStream(bytes: ByteArray) : ByteArrayInputStream(bytes) {
        var closed = false
            private set

        override fun close() {
            closed = true
            super.close()
        }
    }
}
