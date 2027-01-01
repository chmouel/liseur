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
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.Reader
import java.io.SequenceInputStream
import java.io.StringReader
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory
import org.jsoup.Jsoup
import org.jsoup.nodes.CDataNode
import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.ParseSettings
import org.jsoup.parser.Parser
import org.jsoup.parser.Tag
import org.jsoup.parser.TagSet
import org.readium.r2.navigator.R2BasicWebView
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler

/**
 * Keeps a resource Readium cannot serve from crashing the app and lets
 * WebView recover from malformed XHTML in EPUBs.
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
        override fun shouldInterceptRequest(webView: WebView, request: WebResourceRequest): WebResourceResponse? {
            val response = try {
                delegate.shouldInterceptRequest(webView, request)
            } catch (error: Exception) {
                Log.w("reader", "Readium could not serve ${request.url}", error)
                onBlocked()
                return WebResourceResponse(
                    "text/plain",
                    "utf-8",
                    404,
                    "Not Found",
                    emptyMap(),
                    ByteArrayInputStream(ByteArray(0)),
                )
            }
            return response?.recoverMalformedXhtml(request)
        }
    }
}

private const val MAX_XHTML_PREFLIGHT_BYTES = 4 * 1024 * 1024
private const val INITIAL_PREFLIGHT_BUFFER_BYTES = 16 * 1024
private const val XML_SPACE = " \t\r\n"
private const val CDATA_START = "<![CDATA["
private const val CDATA_END = "]]>"

/** Use WebView's HTML recovery only when an XHTML response is not well-formed XML. */
private fun WebResourceResponse.recoverMalformedXhtml(request: WebResourceRequest): WebResourceResponse {
    if (!"GET".equals(request.method, ignoreCase = true)) return this
    if (statusCode != 0 && statusCode != 200) return this
    if (responseHeaders?.keys?.any { it.equals("Content-Range", ignoreCase = true) } == true) return this
    val mimeType = mimeType ?: return this
    if (!mimeType.substringBefore(';').trim().equals("application/xhtml+xml", ignoreCase = true)) return this
    val body = data ?: return this
    val responseCharset = resolvedCharset()
    when (val read = body.readUpTo(MAX_XHTML_PREFLIGHT_BYTES)) {
        is XhtmlPreflight.Readable -> {
            runCatching { body.close() }
            if (isWellFormedXml(read.bytes, read.length, responseCharset) == false) {
                val html = normalizeMalformedXhtml(read.bytes, read.length, responseCharset)
                if (html != null) {
                    data = ByteArrayInputStream(html.bytes, 0, html.length)
                    this.mimeType = "text/html"
                    this.encoding = "utf-8"
                    updateHtmlHeaders(html.length)
                } else {
                    data = ByteArrayInputStream(read.bytes, 0, read.length)
                }
            } else {
                data = ByteArrayInputStream(read.bytes, 0, read.length)
            }
        }
        is XhtmlPreflight.Incomplete -> {
            data = replayStream(read, body)
        }
    }
    return this
}

private fun replayStream(read: XhtmlPreflight.Incomplete, body: InputStream): InputStream {
    val tail = if (read.overflowByte >= 0) {
        SequenceInputStream(ByteArrayInputStream(byteArrayOf(read.overflowByte.toByte())), body)
    } else {
        body
    }
    return if (read.length > 0) {
        SequenceInputStream(ByteArrayInputStream(read.prefix, 0, read.length), tail)
    } else {
        tail
    }
}

private fun WebResourceResponse.updateHtmlHeaders(contentLength: Int) {
    val headers = responseHeaders ?: return
    val hasTargetHeader = headers.keys.any {
        it.equals("Content-Type", ignoreCase = true) || it.equals("Content-Length", ignoreCase = true)
    }
    if (!hasTargetHeader) return
    val updated = LinkedHashMap<String, String>(headers.size)
    for ((key, value) in headers) {
        updated[key] = when {
            key.equals("Content-Type", ignoreCase = true) -> "text/html; charset=utf-8"
            key.equals("Content-Length", ignoreCase = true) -> contentLength.toString()
            else -> value
        }
    }
    responseHeaders = updated
}

private fun WebResourceResponse.resolvedCharset(): String? {
    encoding?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    extractCharsetParam(mimeType)?.let { return it }
    val contentType = responseHeaders?.entries
        ?.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
        ?.value
    return extractCharsetParam(contentType)
}

private fun extractCharsetParam(contentType: String?): String? {
    if (contentType == null) return null
    val params = contentType.split(';')
    for (index in 1 until params.size) {
        val param = params[index]
        val equals = param.indexOf('=')
        if (equals < 0) continue
        if (!param.substring(0, equals).trim().equals("charset", ignoreCase = true)) continue
        val value = param.substring(equals + 1).trim().trim('"', '\'').trim()
        if (value.isNotEmpty()) return value
    }
    return null
}

private class BufferedHtml(val bytes: ByteArray, val length: Int)

private class ExposedByteArrayOutputStream(initialCapacity: Int) : ByteArrayOutputStream(initialCapacity) {
    fun toBufferedHtml(): BufferedHtml = BufferedHtml(buf, count)
}

/** Serialize through Jsoup's XML tree builder with HTML tag semantics so self-closing XHTML tags get HTML end tags. */
private fun normalizeMalformedXhtml(bytes: ByteArray, length: Int, encoding: String?): BufferedHtml? = try {
    val charsetName = if (bytes.hasUtf16Bom(length)) null else encoding?.trim()?.takeIf { it.isNotEmpty() }
    val document = Jsoup.parse(ByteArrayInputStream(bytes, 0, length), charsetName, "", xhtmlParser())
    normalizeHtmlTree(document)
    document.outputSettings()
        .syntax(Document.OutputSettings.Syntax.html)
        .prettyPrint(false)
        .charset(StandardCharsets.UTF_8)
    val output = ExposedByteArrayOutputStream(minOf(length + 256, MAX_XHTML_PREFLIGHT_BYTES))
    OutputStreamWriter(output, StandardCharsets.UTF_8).use { writer ->
        document.html(writer)
    }
    output.toBufferedHtml()
} catch (_: Exception) {
    null
}

private fun xhtmlParser(): Parser {
    val htmlTags = TagSet.Html()
    val tags = TagSet(htmlTags).onNewTag { tag ->
        if (tag.namespace() == Parser.NamespaceXml) {
            val htmlTag = htmlTags.get(tag.normalName(), Parser.NamespaceHtml)
            if (htmlTag != null) {
                tag.namespace(Parser.NamespaceHtml)
                if (htmlTag.isEmpty) tag.set(Tag.Void)
                if (htmlTag.`is`(Tag.Data)) tag.set(Tag.Data)
                if (htmlTag.`is`(Tag.RcData)) tag.set(Tag.RcData)
            }
        }
    }
    return Parser.xmlParser()
        .tagSet(tags)
        .settings(ParseSettings.htmlDefault)
}

private fun normalizeHtmlTree(document: Document) {
    val stack = ArrayDeque<Pair<Node, Boolean>>()
    stack.addLast(document to false)
    while (stack.isNotEmpty()) {
        val (node, inForeignContent) = stack.removeLast()
        val children = node.childNodes().toList()
        for (i in children.lastIndex downTo 0) {
            when (val child = children[i]) {
                is Element -> {
                    val tagName = child.normalName()
                    if (tagName == "script" || tagName == "style") {
                        normalizeRawTextElement(child)
                    } else {
                        val foreign = inForeignContent ||
                            tagName == "svg" ||
                            tagName == "math" ||
                            child.tag().namespace() == Parser.NamespaceSvg ||
                            child.tag().namespace() == Parser.NamespaceMathml
                        stack.addLast(child to foreign)
                    }
                }
                is CDataNode -> {
                    if (!inForeignContent) {
                        child.replaceWith(TextNode(child.text()))
                    }
                }
            }
        }
    }
}

private fun normalizeRawTextElement(element: Element) {
    for (child in element.childNodes().toList()) {
        when (child) {
            is DataNode -> {
                child.wholeData = normalizeXmlRawText(child.wholeData)
            }
            is CDataNode -> child.replaceWith(DataNode(child.text()))
            is TextNode -> child.replaceWith(DataNode(child.wholeText))
        }
    }
}

private fun normalizeXmlRawText(data: String): String {
    val result = StringBuilder(data.length)
    var offset = 0
    while (offset < data.length) {
        val cdataStart = data.indexOf(CDATA_START, offset)
        if (cdataStart < 0) {
            result.append(Parser.unescapeEntities(data.substring(offset), false))
            break
        }
        result.append(Parser.unescapeEntities(data.substring(offset, cdataStart), false))
        val contentStart = cdataStart + CDATA_START.length
        val cdataEnd = data.indexOf(CDATA_END, contentStart)
        if (cdataEnd < 0) {
            result.append(Parser.unescapeEntities(data.substring(cdataStart), false))
            break
        }
        result.append(data, contentStart, cdataEnd)
        offset = cdataEnd + CDATA_END.length
    }
    return result.toString()
}

private sealed interface XhtmlPreflight {
    class Readable(val bytes: ByteArray, val length: Int) : XhtmlPreflight
    class Incomplete(val prefix: ByteArray, val length: Int, val overflowByte: Int = -1) : XhtmlPreflight
}

private fun InputStream.readUpTo(limit: Int): XhtmlPreflight {
    var buffer = ByteArray(minOf(INITIAL_PREFLIGHT_BUFFER_BYTES, maxOf(1, limit)))
    var size = 0
    try {
        while (size < limit) {
            if (size == buffer.size) {
                buffer = buffer.copyOf(minOf(buffer.size * 2, limit))
            }
            val count = read(buffer, size, buffer.size - size)
            if (count < 0) return XhtmlPreflight.Readable(buffer, size)
            if (count > 0) size += count
        }
        val overflow = read()
        if (overflow < 0) return XhtmlPreflight.Readable(buffer, size)
        return XhtmlPreflight.Incomplete(buffer, size, overflow)
    } catch (_: IOException) {
        // The resource remains available to WebView even if preflight cannot finish.
        return XhtmlPreflight.Incomplete(buffer, size)
    }
}

private fun isWellFormedXml(bytes: ByteArray, length: Int, encoding: String?): Boolean? = try {
    if (hasInternalDtdSubset(bytes, length, encoding)) {
        null
    } else {
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }
        val reader = factory.newSAXParser().xmlReader.apply {
            entityResolver = { _, _ -> InputSource(StringReader("")) }
            errorHandler = object : DefaultHandler() {
                override fun error(error: SAXParseException) = throw error
                override fun fatalError(error: SAXParseException) = throw error
            }
        }
        val source = InputSource(ByteArrayInputStream(bytes, 0, length)).apply {
            if (!encoding.isNullOrBlank() && !bytes.hasUtf16Bom(length)) {
                this.encoding = encoding
            }
        }
        reader.parse(source)
        true
    }
} catch (_: SAXException) {
    false
} catch (_: Exception) {
    null
}

private fun ByteArray.hasUtf16Bom(length: Int): Boolean =
    length >= 2 && (
        (this[0] == 0xFE.toByte() && this[1] == 0xFF.toByte()) ||
            (this[0] == 0xFF.toByte() && this[1] == 0xFE.toByte())
        )

private fun detectPrologCharset(bytes: ByteArray, length: Int, encoding: String?): Charset {
    if (length >= 3 &&
        bytes[0] == 0xEF.toByte() &&
        bytes[1] == 0xBB.toByte() &&
        bytes[2] == 0xBF.toByte()
    ) {
        return StandardCharsets.UTF_8
    }
    if (length >= 4) {
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        if (b0 == 0x00 && b1 == 0x00 && b2 == 0xFE && b3 == 0xFF) return Charset.forName("UTF-32BE")
        if (b0 == 0xFF && b1 == 0xFE && b2 == 0x00 && b3 == 0x00) return Charset.forName("UTF-32LE")
        if (b0 == 0x00 && b1 == 0x00 && b2 == 0x00 && b3 == '<'.code) return Charset.forName("UTF-32BE")
        if (b0 == '<'.code && b1 == 0x00 && b2 == 0x00 && b3 == 0x00) return Charset.forName("UTF-32LE")
        if (b0 == 0x00 && b1 == '<'.code && b2 == 0x00) return StandardCharsets.UTF_16BE
        if (b0 == '<'.code && b1 == 0x00 && b3 == 0x00) return StandardCharsets.UTF_16LE
    }
    if (length >= 2) {
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        if (b0 == 0xFE && b1 == 0xFF) return StandardCharsets.UTF_16BE
        if (b0 == 0xFF && b1 == 0xFE) return StandardCharsets.UTF_16LE
    }
    if (!encoding.isNullOrBlank()) {
        return Charset.forName(encoding)
    }
    return StandardCharsets.UTF_8
}

/**
 * Android's Expat SAX parser ignores [XMLConstants.FEATURE_SECURE_PROCESSING], so an internal
 * DTD subset can expand entities before parsing finishes. Walk the prolog directly and skip
 * preflight whenever a DOCTYPE opens an internal subset (`[`) or declares `<!ENTITY`.
 */
private fun hasInternalDtdSubset(bytes: ByteArray, length: Int, encoding: String?): Boolean {
    val charset = detectPrologCharset(bytes, length, encoding)
    val reader = InputStreamReader(ByteArrayInputStream(bytes, 0, length), charset).buffered()
    while (true) {
        if (!reader.skipUntilChar('<'.code)) return false
        val next = reader.read()
        if (next < 0) return false
        when (next) {
            '?'.code -> if (!reader.skipUntilTwo('?'.code, '>'.code)) return false
            '!'.code -> {
                val third = reader.read()
                if (third < 0) return false
                when (third) {
                    '-'.code -> {
                        if (reader.read() == '-'.code && !reader.skipUntilThree('-'.code, '-'.code, '>'.code)) {
                            return false
                        }
                    }
                    '['.code -> {
                        if (!reader.skipUntilThree(']'.code, ']'.code, '>'.code)) return false
                    }
                    else -> {
                        val keyword = StringBuilder().append(third.toChar())
                        var c = reader.read()
                        while (c >= 0 && c.toChar().isLetter()) {
                            keyword.append(c.toChar())
                            c = reader.read()
                        }
                        if (c < 0) return false
                        val name = keyword.toString()
                        if (name.equals("ENTITY", ignoreCase = true)) return true
                        if (name.equals("DOCTYPE", ignoreCase = true)) {
                            if (c == '['.code) return true
                            if (c.toChar() in XML_SPACE && reader.doctypeHasInternalSubset()) return true
                        } else if (c != '>'.code && !reader.skipUntilChar('>'.code)) {
                            return false
                        }
                    }
                }
            }
            else -> return false
        }
    }
}

private fun Reader.doctypeHasInternalSubset(): Boolean {
    var quote = 0
    while (true) {
        val c = read()
        if (c < 0) return false
        if (quote != 0) {
            if (c == quote) quote = 0
            continue
        }
        when (c) {
            '"'.code, '\''.code -> quote = c
            '['.code -> return true
            '>'.code -> return false
        }
    }
}

private fun Reader.skipUntilChar(target: Int): Boolean {
    while (true) {
        val c = read()
        if (c < 0) return false
        if (c == target) return true
    }
}

private fun Reader.skipUntilTwo(a: Int, b: Int): Boolean {
    var prev = -1
    while (true) {
        val c = read()
        if (c < 0) return false
        if (prev == a && c == b) return true
        prev = c
    }
}

private fun Reader.skipUntilThree(a: Int, b: Int, c: Int): Boolean {
    var prev2 = -1
    var prev1 = -1
    while (true) {
        val curr = read()
        if (curr < 0) return false
        if (prev2 == a && prev1 == b && curr == c) return true
        prev2 = prev1
        prev1 = curr
    }
}

private fun View.forEachReadiumWebView(action: (R2BasicWebView) -> Unit) {
    when (this) {
        is R2BasicWebView -> action(this)
        is ViewGroup -> for (i in 0 until childCount) getChildAt(i).forEachReadiumWebView(action)
    }
}
