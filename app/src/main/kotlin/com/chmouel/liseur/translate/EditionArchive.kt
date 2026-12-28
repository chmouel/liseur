package com.chmouel.liseur.translate

import java.io.File
import java.net.URI
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser

private const val CONTROL = "META-INF/container.xml"
private const val MAP = "liseur-renditions.xhtml"
private const val RENDITION = "http://www.idpf.org/2013/rendition"
private const val XHTML = "http://www.w3.org/1999/xhtml"
private const val OPS = "http://www.idpf.org/2007/ops"
private val blocks = "p li div h1 h2 h3 h4 h5 h6 section article blockquote pre dt dd td th figcaption".split(" ").toSet()
internal val inlineMarker = Regex("⟦[0-9]+⟧")

private fun supported(ok: Boolean) {
    if (!ok) throw TranslationError.Unsupported(archive = true)
}

private fun String.sibling(tag: String) = dropLast(substringAfterLast('/').length) + "liseur-$tag-" + substringAfterLast('/')
private fun String.pathUri() = URI(null, null, "/$this", null)

private fun resolve(base: String, href: String): String? {
    val link = runCatching { URI(href.replace(" ", "%20")) }.getOrNull() ?: return null
    if (link.isAbsolute || link.authority != null || link.path.isNullOrEmpty()) return null
    return base.pathUri().resolve(link).path.removePrefix("/")
}

private fun xml(text: String): Document {
    supported(!text.contains("<!ENTITY", ignoreCase = true))
    // The XML tree builder never resolves external resources. Keep mixed text and namespaces intact.
    return Jsoup.parse(text, "", Parser.xmlParser()).apply {
        outputSettings().prettyPrint(false).syntax(Document.OutputSettings.Syntax.xml).charset(Charsets.UTF_8)
        supported(childrenSize() == 1)
    }
}

private fun ZipFile.document(path: String): Document {
    val entry = getEntry(path) ?: throw TranslationError.Unsupported(archive = true)
    supported(entry.size in 1..8_388_608)
    val bytes = ByteArray(entry.size.toInt())
    getInputStream(entry).use { java.io.DataInputStream(it).readFully(bytes) }
    val encoding = Regex("""(?i)^\s*<\?xml[^?]*encoding\s*=\s*["']([^"']+)""")
        .find(String(bytes, 0, minOf(bytes.size, 256), Charsets.US_ASCII))?.groupValues?.get(1)
    val charset = when (bytes.take(2)) {
        listOf((-2).toByte(), (-1).toByte()), listOf((-1).toByte(), (-2).toByte()) -> Charsets.UTF_16
        else -> encoding?.let { charset(it) } ?: Charsets.UTF_8
    }
    return xml(charset.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        .removePrefix("\uFEFF").replaceFirst(Regex("""^\s*<\?xml[^?]*\?>"""), ""))
}

private fun Document.named(name: String) = getAllElements().filter { it.tagName().substringAfter(':') == name }

internal fun editionLanguage(file: File): String? = ZipFile(file).use { zip ->
    val root = zip.document(CONTROL).named("rootfile").first().attr("full-path")
    TranslationLanguages.source(zip.document(root).named("language").map { it.text() })
}

// XML 1.0 excludes the unit separator. It stays in the checkpoint, never in the model input or EPUB.
internal const val INLINE_SEPARATOR = '\u001F'
private val inlineStyles = setOf("abbr", "b", "em", "i", "strong")

internal const val ML_KIT_PROVIDER = "mlkit"

internal fun googleCreditPath(language: String) = "META-INF/liseur-credits/google-$language.txt"

/** Scan, translate and package traverse exactly the same root-0 text runs, one document at a time. */
internal class EditionArchive(
    private val zip: ZipFile,
    private val source: String,
    private val target: String,
    private val markers: Boolean,
    private val mlKit: Boolean = false,
) {
    private val control = zip.document(CONTROL)
    private val roots = control.named("rootfile")
    private val opf = roots.first().attr("full-path")
    private val pkg = zip.document(opf)
    private val items = pkg.named("item")
    private val docs = linkedSetOf<String>()
    private val spine = linkedSetOf<String>()
    private val upgrade = pkg.children().first()!!.attr("version").startsWith("2")
    private val ncx = items.firstOrNull { it.attr("media-type") == "application/x-dtbncx+xml" }
        ?.let { resolve(opf, it.attr("href")) }
    private val nav = (ncx ?: opf).substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" } + "liseur-nav.xhtml"
    private val translatedId = "urn:uuid:${java.util.UUID.randomUUID()}"
    private val originalId: String?
    private val originalLanguage = roots.first().attr("rendition:language").ifBlank {
        pkg.named("language").firstOrNull()?.text()?.takeIf {
            it.matches(Regex("[a-zA-Z0-9-]{1,63}")) && TranslationLanguages.of(it) == source
        } ?: source
    }
    private val languages = listOf(originalLanguage) + roots.drop(1).map { it.attr("rendition:language") } + target

    init {
        supported(zip.size() <= 30000 && roots.size in 1..31)
        val entries = zip.entries().asSequence().toList()
        supported(entries.map { it.name }.distinct().size == entries.size && entries.all {
            it.size in 0..536870912 && !it.name.startsWith('/') && ".." !in it.name.split('/') && '\\' !in it.name
        } && entries.sumOf { it.size } <= 1_073_741_824L)
        supported(zip.getEntry("META-INF/encryption.xml") == null && zip.getEntry("META-INF/signatures.xml") == null)
        supported(languages.all { it.matches(Regex("[a-zA-Z0-9-]{1,63}")) && Locale.forLanguageTag(it).language.isNotEmpty() })
        supported(languages.distinctBy { it.lowercase(Locale.ROOT) }.size == languages.size)
        supported(if (roots.size > 1) !upgrade && zip.getEntry(MAP) != null &&
            control.named("link").singleOrNull()?.attr("href") == MAP else zip.getEntry(MAP) == null && control.named("link").isEmpty())
        roots.drop(1).forEach { supported(it.attr("full-path") == opf.sibling(it.attr("rendition:language"))) }
        supported(pkg.named("meta").none { it.text() == "pre-paginated" } &&
            pkg.named("itemref").none { it.attr("properties").contains("layout-pre-paginated") })
        val resources = items.associate { item ->
            supported(!item.hasAttr("media-overlay"))
            val path = resolve(opf, item.attr("href"))
            if (item.attr("media-type") in setOf("application/xhtml+xml", "text/html", "application/x-dtbncx+xml")) {
                supported(path != null && zip.getEntry(path) != null)
                docs.add(requireNotNull(path))
            }
            item.id() to path
        }
        for (ref in pkg.named("itemref")) {
            val path = resources[ref.attr("idref")]
            supported(path in docs)
            spine.add(requireNotNull(path))
        }
        supported(spine.isNotEmpty())
        if (upgrade) {
            supported(ncx != null && zip.getEntry(nav) == null)
            var navId = "liseur-nav"
            var suffix = 2
            while (items.any { it.id() == navId }) navId = "liseur-nav-${suffix++}"
            val cover = pkg.named("meta").firstOrNull { it.attr("name") == "cover" }?.attr("content")
            items.firstOrNull { it.id() == cover }?.attr("properties", "cover-image")
            val uid = pkg.children().first()!!.attr("unique-identifier").ifBlank { "liseur-id" }
            pkg.children().first()!!.attr("unique-identifier", uid)
            val identifiers = pkg.named("identifier")
            val identifier = identifiers.singleOrNull { it.id() == uid }
                ?: identifiers.singleOrNull()?.attr("id", uid)
            originalId = identifier?.text() ?: throw TranslationError.Unsupported(archive = true)
            pkg.getAllElements().forEach { el ->
                el.attributes().asList().filter { it.key.startsWith("opf:") }.forEach { el.removeAttr(it.key) }
            }
            pkg.children().first()!!.attr("version", "3.0")
            pkg.named("manifest").single().appendElement("item").attr("id", navId)
                .attr("media-type", "application/xhtml+xml").attr("properties", "nav").attr("href", relative(opf, nav))
            docs.add(nav)
        } else {
            originalId = null
        }
        // The manifest can list chapters in any order. Continuity must follow the spine.
        val nonSpine = docs - spine
        docs.clear()
        docs.addAll(spine)
        docs.addAll(nonSpine)
        docs.add(opf)
        supported(docs.none { zip.getEntry(it.sibling(target)) != null })
        supported(zip.getEntry(googleCreditPath(target)) == null)
    }

    private fun load(path: String): Document {
        if (path == opf) return pkg.clone()
        if (!upgrade || path != nav) {
            val doc = zip.document(path)
            if (path == ncx && upgrade) doc.named("meta").firstOrNull { it.attr("name") == "dtb:uid" }
                ?.attr("content", originalId.orEmpty())
            return doc
        }
        val doc = xml("""<html xmlns="$XHTML" xmlns:epub="$OPS" lang="$originalLanguage"><head><title>TOC</title></head><body><nav epub:type="toc"><ol/></nav></body></html>""")
        val list = doc.named("ol").single()
        val name = requireNotNull(ncx)
        fun populate(parent: Element, points: Element, depth: Int) {
            supported(depth < 64)
            for (point in points.children().filter { it.tagName() == "navPoint" }) {
                val href = point.getElementsByTag("content").first()?.attr("src") ?: throw TranslationError.Unsupported(archive = true)
                val dest = resolve(name, href) ?: throw TranslationError.Unsupported(archive = true)
                supported(dest in docs)
                val entry = parent.appendElement("li")
                entry.appendElement("a")
                    .attr("href", relative(nav, dest) + href.substringAfter('#', "").let { if (it.isEmpty()) "" else "#$it" })
                    .text(point.getElementsByTag("text").first()?.text().orEmpty())
                if (point.children().any { it.tagName() == "navPoint" }) populate(entry.appendElement("ol"), point, depth + 1)
            }
        }
        populate(list, zip.document(name).named("navMap").single(), 0)
        supported(list.childrenSize() > 0)
        return doc
    }

    private fun relative(from: String, to: String): String {
        val dir = from.split('/').dropLast(1)
        val parts = to.split('/')
        val common = dir.zip(parts).takeWhile { it.first == it.second }.size
        return "../".repeat(dir.size - common) + URI(null, null, parts.drop(common).joinToString("/"), null).rawPath
    }

    private class Run(val node: TextNode, val text: String)

    private fun runs(doc: Document): List<List<Run>> {
        val groups = mutableListOf<MutableList<Run>>()
        var last: Element? = null
        var length = 0
        for (node in doc.nodeStream().filter { it is TextNode }.iterator()) {
            val value = (node as TextNode).wholeText.trim()
            if (value.isBlank() || !value.any(Char::isLetter)) continue
            val ancestors = generateSequence(node.parent()) { it.parent() }.toList()
            if (ancestors.any { it.normalName().substringAfter(':') in setOf("script","style","code","metadata","svg","math","pre") ||
                    it.attr("translate") == "no" }) continue
            if (mlKit) supported(INLINE_SEPARATOR !in value)
            val block = ancestors.firstOrNull { it.normalName() in blocks } ?: ancestors.first()
            var start = 0
            while (start < value.length) {
                var end = minOf(start + TranslationPrompt.MAX_CHARACTERS, value.length)
                if (end < value.length) {
                    if (value[end - 1].isHighSurrogate()) end--
                    val space = value.lastIndexOf(' ', end - 1)
                    if (space > start + 1000) end = space + 1
                }
                val piece = value.substring(start, end)
                if (mlKit || !markers || block !== last || length + piece.length + 8 > TranslationPrompt.MAX_CHARACTERS ||
                    start > 0 || inlineMarker.containsMatchIn(piece)) {
                    groups.add(mutableListOf())
                    length = 0
                }
                groups.last().add(Run(node, piece))
                length += piece.length + 8
                last = if (inlineMarker.containsMatchIn(piece)) null else block
                start = end
            }
        }
        if (!mlKit) return groups
        val joined = mutableListOf<List<Run>>()
        var i = 0
        while (i < groups.size) {
            val first = groups[i].single()
            val middle = groups.getOrNull(i + 1)?.single()
            val lastRun = groups.getOrNull(i + 2)?.single()
            if (middle != null && lastRun != null && canJoin(first, middle, lastRun)) {
                joined.add(listOf(first, middle, lastRun))
                i += 3
            } else {
                joined.add(groups[i++])
            }
        }
        return joined
    }

    // Only a single, space-delimited inline element in otherwise uninterrupted prose.
    private fun canJoin(first: Run, middle: Run, last: Run): Boolean {
        val parent = first.node.parent() ?: return false
        if (parent.normalName() !in blocks || parent.childNodeSize() != 3 ||
            parent.childNode(0) !== first.node || parent.childNode(2) !== last.node) return false
        val style = parent.childNode(1) as? Element ?: return false
        if (style.normalName() !in inlineStyles || style.childNodeSize() != 1 || style.childNode(0) !== middle.node) return false
        if (!first.node.wholeText.last().isWhitespace() || !last.node.wholeText.first().isWhitespace()) return false
        return first.node.wholeText.length + middle.node.wholeText.length + last.node.wholeText.length <= TranslationPrompt.MAX_CHARACTERS
    }

    private fun sentence(path: String, group: List<Run>): PageSentence {
        val text = buildString {
            group.forEachIndexed { index, run ->
                if (index > 0) {
                    if (mlKit) append(INLINE_SEPARATOR) else append("⟦$index⟧")
                }
                append(run.text)
            }
        }
        val inHead = generateSequence(group.first().node.parent()) { it.parent() }.any { it.normalName() == "head" }
        return PageSentence(text, path, if (inHead) "head" else null, null)
    }

    private val sectionNumbers by lazy { docs.withIndex().associate { it.value to it.index + 1 } }
    val sections get() = docs.size - 1 // The package document has no translation units.
    fun section(href: String) = sectionNumbers[href] ?: 0

    fun sentences(validateMap: Boolean = true): PageSentences {
        val iterator = sequence {
            val mapping = if (validateMap) RenditionMap() else null
            for (path in docs) {
                val doc = load(path)
                if (path in spine) mapping?.chapter(path, anchors(doc))
                if (path != opf) for (group in runs(doc)) yield(sentence(path, group))
            }
            mapping?.finish()
        }.iterator()
        return PageSentences { if (iterator.hasNext()) iterator.next() else null }
    }

    private fun anchors(doc: Document): List<String> {
        val used = hashSetOf<String>()
        for (el in doc.getAllElements()) {
            val id = el.id().ifBlank { el.attr("xml:id") }
            if (id.isBlank() || !used.add(id)) el.removeAttr("id").removeAttr("xml:id")
            else el.attr("id", id)
        }
        return doc.getAllElements().filter { it.normalName() in blocks }.mapIndexed { index, el ->
            if (el.id().isBlank()) {
                var id = "liseur-p${index + 1}"
                while (!used.add(id)) id += "x"
                el.attr("id", id)
            }
            el.id()
        }
    }

    private fun localize(doc: Document, path: String) {
        doc.children().first()!!.attr("xml:lang", target)
        if (path == opf) {
            val metadata = doc.named("metadata").single()
            val uid = doc.children().first()!!.attr("unique-identifier")
            doc.named("identifier").firstOrNull { it.id() == uid }?.text(translatedId)
            doc.named("language").forEach { it.remove() }
            metadata.appendElement("dc:language").attr("xmlns:dc", "http://purl.org/dc/elements/1.1/").text(target)
        }
        if (path == ncx) doc.named("meta").firstOrNull { it.attr("name") == "dtb:uid" }
            ?.attr("content", translatedId)
        for (el in doc.getAllElements()) {
            if (el.hasAttr("lang")) el.attr("lang", target)
            if (el.hasAttr("xml:lang")) el.attr("xml:lang", target)
            for (attr in listOf("href", "src", "xlink:href")) {
                if (!el.hasAttr(attr)) continue
                val href = el.attr(attr)
                val to = resolve(path, href) ?: continue
                if (to in docs) el.attr(attr, relative(path, to.sibling(target)) + href.dropWhile { it != '?' && it != '#' })
            }
        }
    }

    suspend fun write(file: File, answer: suspend (PageSentence) -> String) {
        val chapters = linkedMapOf<String, List<String>>()
        val container = xml("""<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" xmlns:rendition="$RENDITION" version="1.0"><rootfiles/><links><link href="$MAP" rel="mapping" media-type="application/xhtml+xml"/></links></container>""")
        languages.forEachIndexed { index, tag ->
            container.named("rootfiles").single().appendElement("rootfile").attr("rendition:language", tag)
                .attr("full-path", if (index == 0) opf else opf.sibling(tag)).attr("media-type", "application/oebps-package+xml")
        }
        ZipOutputStream(file.outputStream().buffered()).use { out ->
            fun put(name: String, doc: Document) {
                val bytes = doc.outerHtml().replaceFirst(Regex("""(?i)<!doctype\s+html[^>]*>"""), "<!DOCTYPE html>").toByteArray()
                supported(bytes.size <= 8_388_608)
                out.putNextEntry(ZipEntry(name))
                out.write(bytes)
                out.closeEntry()
            }
            val mime = "application/epub+zip".toByteArray()
            out.putNextEntry(ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mime.size.toLong()
                crc = CRC32().apply { update(mime) }.value
            })
            out.write(mime)
            out.closeEntry()
            put(CONTROL, container)
            if (mlKit) {
                out.putNextEntry(ZipEntry(googleCreditPath(target)))
                out.write("Translated by Google".toByteArray())
                out.closeEntry()
            }
            for (entry in zip.entries()) {
                currentCoroutineContext().ensureActive()
                if (entry.name in docs || entry.name in setOf(CONTROL, MAP, "mimetype")) continue
                out.putNextEntry(ZipEntry(entry.name))
                zip.getInputStream(entry).use { it.copyTo(out) }
                out.closeEntry()
            }
            for (path in docs) {
                currentCoroutineContext().ensureActive()
                val doc = load(path)
                if (path in spine) chapters[path] = anchors(doc)
                if (path == opf) {
                    doc.named("meta").filter { it.attr("property") == "dcterms:modified" }.forEach { it.remove() }
                    doc.named("metadata").single().appendElement("meta").attr("property", "dcterms:modified")
                        .text(java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString())
                }
                put(path, doc)
                val translated = mutableMapOf<TextNode, MutableList<String>>()
                if (path != opf) for (group in runs(doc)) {
                    val request = sentence(path, group)
                    val result = answer(request)
                    val parts = when {
                        group.size == 1 -> listOf(result)
                        mlKit -> result.split(INLINE_SEPARATOR)
                        else -> inlineMarker.split(result)
                    }
                    check(parts.size == group.size && parts.none { it.isBlank() })
                    group.forEachIndexed { i, run -> translated.getOrPut(run.node) { mutableListOf() }.add(parts[i].trim()) }
                }
                translated.forEach { (node, parts) ->
                    val raw = node.wholeText
                    node.text(raw.takeWhile(Char::isWhitespace) + parts.joinToString(" ") + raw.takeLastWhile(Char::isWhitespace))
                }
                localize(doc, path)
                put(path.sibling(target), doc)
            }
            out.putNextEntry(ZipEntry(MAP))
            val mapping = RenditionMap(out)
            for ((path, ids) in chapters) {
                currentCoroutineContext().ensureActive()
                mapping.chapter(path, ids)
            }
            mapping.finish()
            out.closeEntry()
        }
    }

    // Preview counts the exact escaped UTF-8 bytes that packaging will write, one row at a time.
    private inner class RenditionMap(private val out: ZipOutputStream? = null) {
        private val template = xml("""<html xmlns="$XHTML" xmlns:epub="$OPS"><head><meta name="epub.multiple.renditions.version" content="1.0"/></head><body><nav epub:type="resource-map"><ul/></nav></body></html>""")
        private val row = template.named("ul").single()
        private val markup = template.outerHtml()
        private val placeholder = row.outerHtml()
        private var size = 0
        private var links = 0

        init { append(markup.substringBefore(placeholder)) }

        private fun append(xml: String) {
            val bytes = xml.toByteArray()
            size += bytes.size
            supported(size <= 33_554_432)
            out?.write(bytes)
        }

        fun chapter(path: String, ids: List<String>) {
            links += (1 + ids.size) * languages.size
            supported(links <= 150_000)
            for (id in listOf("") + ids) {
                row.empty()
                languages.forEachIndexed { index, tag ->
                    val href = if (index == 0) path else path.sibling(tag)
                    row.appendElement("li").appendElement("a")
                        .attr("epub:rendition", if (index == 0) opf else opf.sibling(tag))
                        .attr("href", URI(null, null, href, id.ifEmpty { null }).toASCIIString())
                }
                append(row.outerHtml())
            }
        }

        fun finish() = append(markup.substringAfter(placeholder))
    }
}
