package com.chmouel.liseur.reader.progress

import com.chmouel.liseur.data.bookorbit.BookOrbitAnnotationCfi
import com.chmouel.liseur.data.bookorbit.BookOrbitCfi
import com.chmouel.liseur.data.bookorbit.BookOrbitCfiContext
import com.chmouel.liseur.data.bookorbit.BookOrbitCfiDom
import com.chmouel.liseur.data.bookorbit.BookOrbitCfiResource
import com.chmouel.liseur.data.bookorbit.BookOrbitEpubPackage
import com.chmouel.liseur.data.bookorbit.BookOrbitOpenedEpub
import com.chmouel.liseur.reader.ResourceAddress
import com.chmouel.liseur.reader.chrome.visibleWebView
import com.chmouel.liseur.reader.publicationViewOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.w3c.dom.Document
import kotlin.coroutines.resume

/**
 * The range CFI of the reader's live selection, for an annotation.
 *
 * Readium's selection locator carries the quote and some context, not
 * DOM positions, and a quote can occur more than once. So while the
 * selection is still on the page, both of its endpoints are read from
 * the WebView as local CFI paths, then resolved in the original resource
 * of the bound EPUB, and the characters between them must equal the
 * selected text. Anything that does not line up returns null.
 */
internal object BookOrbitSelectionCfi {
    data class Captured(val context: BookOrbitCfiContext, val href: String, val cfi: String, val text: String)

    suspend fun capture(
        navigator: EpubNavigatorFragment,
        opened: BookOrbitOpenedEpub,
        checkContext: suspend (BookOrbitCfiContext) -> Unit,
        originalDocument: suspend (BookOrbitOpenedEpub, String) -> Document?,
    ): Captured? {
        val context = opened.context
        checkContext(context)
        val href = navigator.currentLocator.value.href.toString()
        val root = navigator.publicationViewOrNull ?: return null
        val web = visibleWebView(root) ?: return null
        if (!ResourceAddress.shows(web.url, href)) return null
        val result = suspendCancellableCoroutine<String?> { continuation ->
            web.evaluateJavascript(SELECTION_SCRIPT) {
                if (continuation.isActive) continuation.resume(it)
            }
        }
        currentCoroutineContext().ensureActive()
        checkContext(context)
        if (!ResourceAddress.shows(web.url, href)) return null
        val captured = BookOrbitViewportCfi.parseJavascriptResult(result) ?: return null
        val text = captured.optString("text")
        if (text.isBlank() || text.length > MAX_TEXT) return null
        val entry = opened.publication.spine.singleOrNull {
            ResourceAddress.canonicalPath(it.href) == ResourceAddress.canonicalPath(href)
        }?.href ?: return null
        val document = originalDocument(opened, entry) ?: return null
        val cfi = verify(
            opened.publication, href, entry, captured.optString("start"), captured.optString("end"), text, document,
        ) ?: return null
        checkContext(context)
        return Captured(context, entry, cfi, text)
    }

    /** Both endpoints resolved in the original resource, and the text between them checked. */
    internal fun verify(
        publication: BookOrbitEpubPackage,
        href: String,
        entry: String,
        start: String,
        end: String,
        text: String,
        document: Document,
    ): String? {
        val startPosition = position(publication, href, start, document) ?: return null
        val endPosition = position(publication, href, end, document) ?: return null
        return BookOrbitAnnotationCfi.capture(publication, entry, document, startPosition, endPosition, text)
    }

    private fun position(
        publication: BookOrbitEpubPackage,
        href: String,
        local: String,
        document: Document,
    ): BookOrbitCfiDom.Position? {
        val raw = BookOrbitViewportCfi.assemble(publication, href, local) ?: return null
        val resource = BookOrbitCfiResource.locate(BookOrbitCfi.parse(raw), publication) ?: return null
        return BookOrbitCfiDom.resolve(resource, document)?.start
    }

    private const val MAX_TEXT = 16 * 1024

    // Reads the selection only; it does not change it or the DOM.
    internal val SELECTION_SCRIPT = """
        JSON.stringify((() => {
          if (!document.documentElement || !document.body) return null;
          const selection = window.getSelection();
          if (!selection || selection.rangeCount !== 1) return null;
          const range = selection.getRangeAt(0);
          if (range.collapsed) return null;
          const isText = node => node.nodeType === Node.TEXT_NODE || node.nodeType === Node.CDATA_SECTION_NODE;
          if (!isText(range.startContainer) || !isText(range.endContainer)) return null;
          ${BookOrbitViewportCfi.PATH_FUNCTION}
          const start = cfiPath(range.startContainer, range.startOffset);
          const end = cfiPath(range.endContainer, range.endOffset);
          if (start === null || end === null) return null;
          return {start, end, text: range.toString()};
        })())
    """.trimIndent()
}
