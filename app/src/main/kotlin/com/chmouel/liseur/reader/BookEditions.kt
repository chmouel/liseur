@file:OptIn(org.readium.r2.shared.InternalReadiumApi::class)

package com.chmouel.liseur.reader

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.util.Xml
import androidx.core.content.edit
import androidx.core.net.toUri
import com.chmouel.liseur.container
import com.chmouel.liseur.reader.progress.ResourceAnchor
import org.readium.r2.shared.publication.Locator
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.library.openableUri
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.remote.EditionStatus
import com.chmouel.liseur.data.remote.EditionSource
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.asset.Asset
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.use
import org.readium.r2.shared.util.asset.ContainerAsset
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.data.ReadError
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.resource.TransformingResource
import org.readium.r2.shared.util.toAbsoluteUrl
import org.readium.r2.shared.util.Try
import org.xmlpull.v1.XmlPullParser

internal fun InputStream.editionDigest(): String = use {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(65536)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
    }
    digest.digest().joinToString("") { "%02x".format(it) }
}

internal class BookEditions(
    private val context: Context,
    val book: Book,
    val server: RemoteServer?,
    val source: EditionSource?,
) {
    // The local copy survives disconnect. Work in flight belongs to the connection that started it.
    val key = editionKey(book)
    val workKey = listOf(key, server?.accountKey, book.remoteUuid, book.linkGeneration)
        .joinToString("\u0000").byteInputStream().editionDigest()
    val workName = "edition-$workKey"
    val id = book.remoteUuid.orEmpty()
    private val preferences = context.getSharedPreferences("editions", Context.MODE_PRIVATE)
    val file = File(context.noBackupFilesDir, "editions/$key.epub")
    val revision get() = preferences.getString("$key-revision", null).takeIf { file.exists() }
    val chosen get() = preferences.getString(key, null)
    private val pendingKey = "$key-pending"

    enum class Change { FILE, SELECTION }

    // A worker can replace the installed EPUB or change the selection without touching the book row.
    fun changes(): Flow<Change> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            when (changed) {
                key -> trySend(Change.SELECTION)
                null, "$key-revision" -> trySend(Change.FILE)
            }
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        trySend(Change.FILE)
        awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun choose(language: String?) = synchronized(preferences) {
        preferences.edit {
            putString(key, language).putString("$key-owner", book.url)
            putString(pendingKey, workKey.takeIf { language != null && source != null })
        }
    }

    fun selectLanguage(language: String) {
        choose(language)
        if (source != null) EditionWorker.schedule(context, this, languageChanged = true)
    }

    // Only the worker writes to the server. Its requests run in order for this connection.
    suspend fun syncServerLanguage(status: EditionStatus, previous: String?) {
        val pending = synchronized(preferences) {
            if (preferences.getString(pendingKey, null) != workKey) {
                if (chosen == previous) applyServerLanguage(status)
                return
            }
            chosen ?: return
        }
        val tag = status.languages.firstOrNull { it.equals(pending, ignoreCase = true) }
        if (status.revision != null && tag != null && tag != status.readingLanguage) {
            requireNotNull(source).setReadingLanguage(requireNotNull(server), id, tag)
        }
        synchronized(preferences) {
            if (chosen != pending || preferences.getString(pendingKey, null) != workKey) return
            preferences.edit { remove(pendingKey) }
            if (tag == null) applyServerLanguage(status)
        }
    }

    private fun applyServerLanguage(status: EditionStatus) {
        val language = status.readingLanguage ?: return
        if (status.revision != null && language in status.languages && language != chosen) {
            preferences.edit { putString(key, language).putString("$key-owner", book.url) }
        }
    }

    fun install(temp: File, revision: String) {
        // The download endpoint may have advanced since the status check.
        if (temp.inputStream().editionDigest() != revision) throw IOException("Edition revision changed")
        require(languages(temp).size > 1)
        check(temp.renameTo(file))
        preferences.edit { putString("$key-revision", revision).putString("$key-owner", book.url) }
        forget(context, listOf(book.url), except = key)
    }

    fun matches(digest: String): Boolean {
        val uri = book.openableUri() ?: return false
        return context.contentResolver.openInputStream(uri.toUri())?.editionDigest() == digest
    }

    suspend fun languages(retriever: AssetRetriever): List<String> {
        if (file.exists()) return languages(file)
        val uri = book.openableUri()?.toUri() ?: return emptyList()
        if (uri.scheme == "file") return languages(File(uri.path ?: return emptyList()))
        if (uri.scheme != "content") return emptyList()
        val asset = retriever.retrieve(uri.toAbsoluteUrl() ?: return emptyList()).getOrNull() ?: return emptyList()
        return asset.use { languages(it) }
    }

    private fun languages(epub: File): List<String> = ZipFile(epub).use { zip ->
        val control = zip.getEntry("META-INF/container.xml") ?: return emptyList()
        if (control.size !in 1..1048576 || zip.getEntry(MAPPING) == null) return emptyList()
        zip.getInputStream(control).use { input -> parseLanguages(input) { zip.getEntry(it) != null } }
    }

    private suspend fun Container<Resource>.readEntry(path: String, limit: Long): ByteArray? =
        get(requireNotNull(Url(path)))?.use { resource ->
            val length = resource.length().getOrNull() ?: return@use null
            if (length !in 1..limit) return@use null
            resource.read().getOrNull()
        }

    suspend fun languages(asset: Asset): List<String> {
        if (asset !is ContainerAsset || Url(MAPPING) !in asset.container.entries) return emptyList()
        val control = asset.container.readEntry("META-INF/container.xml", 1048576) ?: return emptyList()
        return parseLanguages(control.inputStream()) { Url(it) in asset.container.entries }
    }

    private fun parseLanguages(stream: InputStream, exists: (String) -> Boolean): List<String> {
        val tags = mutableListOf<String>()
        val xml = Xml.newPullParser()
        xml.setInput(stream, "UTF-8")
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.eventType != XmlPullParser.START_TAG || xml.name != "rootfile") continue
            val lang = xml.getAttributeValue("http://www.idpf.org/2013/rendition", "language") ?: return emptyList()
            if (!lang.matches(Regex("[a-zA-Z0-9-]{1,63}")) ||
                !exists(xml.getAttributeValue(null, "full-path") ?: return emptyList())
            ) return emptyList()
            tags.add(lang)
        }
        return tags
    }

    fun url(original: AbsoluteUrl) = if (file.exists()) Uri.fromFile(file).toAbsoluteUrl() ?: original else original

    private suspend fun Container<Resource>.elementIds(url: Url): MutableSet<String> {
        val ids = mutableSetOf<String>()
        val data = readEntry(url.toString(), 4194304) ?: return ids
        val xml = Xml.newPullParser()
        try {
            xml.setInput(data.inputStream(), "UTF-8")
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType == XmlPullParser.START_TAG) xml.getAttributeValue(null, "id")?.let(ids::add)
            }
        } catch (_: org.xmlpull.v1.XmlPullParserException) {
            ids.clear()
        }
        return ids
    }

    var paragraphs: Map<String, Set<String>> = emptyMap()
        private set

    suspend fun select(asset: Asset, tags: List<String>, selection: String? = chosen): Asset {
        paragraphs = emptyMap()
        if (asset !is ContainerAsset || tags.size < 2) return asset
        val language = selection?.takeIf { it in tags.drop(1) }
        val prefixes = (language?.let(::listOf) ?: tags.drop(1)).map { "liseur-$it-" }
        val mapped = mutableMapOf<String, MutableSet<String>>()
        val container = asset.container
        // Narrate maps sibling chapters one to one and gives each pair identical
        // fragment IDs. Expose them at the original URLs so stored locators stay valid.
        val aliases = mutableMapOf<Url, Url>()
        var chapterOnly = true
        val mapping = requireNotNull(container.readEntry(MAPPING, 33554432))
        mapping.inputStream().use { input ->
            val xml = Xml.newPullParser()
            xml.setInput(input, "UTF-8")
            var original: String? = null
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType != XmlPullParser.START_TAG) continue
                if (xml.name == "ul") original = null
                if (xml.name != "a") continue
                val href = xml.getAttributeValue(null, "href") ?: continue
                if ('#' in href) chapterOnly = false
                val base = original
                if (base == null) {
                    original = href
                    continue
                }
                val name = base.substringAfterLast('/')
                if (prefixes.none { href == base.dropLast(name.length) + it + name }) continue
                if ('#' in base) {
                    val path = ResourceAddress.canonicalPath(base) ?: continue
                    mapped.getOrPut(path) { mutableSetOf() }.add(base.substringAfter('#'))
                } else {
                    val source = Url(base) ?: continue
                    val sibling = Url(href) ?: continue
                    if (source in container.entries && sibling in container.entries) aliases[source] = sibling
                }
            }
        }
        // Some books list only chapter pairs. Verify their shared IDs in
        // the XHTML rather than accepting an arbitrary fragment from a peer.
        if (chapterOnly) {
            for ((source, sibling) in aliases) {
                val path = ResourceAddress.canonicalPath(source.toString()) ?: continue
                val ids = container.elementIds(source)
                if (ids.isNotEmpty()) {
                    ids.retainAll(container.elementIds(sibling))
                    mapped[path] = ids
                }
            }
        }
        paragraphs = mapped
        if (language == null) return asset
        require(aliases.isNotEmpty())
        val prefix = "liseur-$language-"
        val link = Regex("""(\s(?:href|src|xlink:href)\s*=\s*["'](?:[^"'?#]*/)?)$prefix""")
        for (url in container.entries) {
            val name = url.toString()
            if (!name.substringAfterLast('/').startsWith(prefix)) continue
            if (name.substringAfterLast('.').lowercase() !in setOf("opf", "ncx", "html", "xhtml", "htm")) continue
            val base = Url(name.dropLast(name.substringAfterLast('/').length) + name.substringAfterLast('/').removePrefix(prefix))
            if (base != null && base in container.entries) aliases.putIfAbsent(base, url)
        }
        return ContainerAsset(asset.format, object : Container<Resource> by container {
            override fun get(url: Url): Resource? {
                val mapped = aliases[url] ?: return container[url]
                val resource = container[mapped] ?: return null
                return object : TransformingResource(resource) {
                    override suspend fun transform(data: Try<ByteArray, ReadError>): Try<ByteArray, ReadError> =
                        data.map { bytes -> link.replace(bytes.decodeToString()) { it.groupValues[1] }.encodeToByteArray() }
                }
            }
        })
    }

    companion object {
        private const val MAPPING = "liseur-renditions.xhtml"

        internal fun editionKey(book: Book) =
            listOf(book.url, book.localUri, book.downloadedAt, book.fileModifiedAt)
                .joinToString("\u0000").byteInputStream().editionDigest()

        fun forget(context: Context, urls: List<String>, except: String? = null) {
            val prefs = context.getSharedPreferences("editions", Context.MODE_PRIVATE)
            for ((owner, value) in prefs.all) {
                if (!owner.endsWith("-owner") || value !in urls) continue
                val id = owner.removeSuffix("-owner")
                if (id == except || !id.matches(Regex("[a-f0-9]{64}"))) continue
                File(context.noBackupFilesDir, "editions/$id.epub").delete()
                prefs.edit { remove(owner).remove(id).remove("$id-revision").remove("$id-pending") }
            }
        }

        suspend fun forBook(context: Context, book: Book): BookEditions = withContext(Dispatchers.IO) {
            val app = context.applicationContext
            val server = book.remoteUuid?.let {
                app.container.database.remoteServerDao().get(book.browseServerId ?: RemoteServer.SINGLE_ID)
            }
            val source = server?.let { app.container.remoteRouter.catalogFor(it.kind) as? EditionSource }
            BookEditions(app, book, server, source)
        }
    }
}

// Keep both fractions on the saved place. Only Readium's navigation target
// needs them cleared so the fragment takes precedence over pagination.
internal fun editionParagraph(
    locator: Locator,
    paragraphs: Map<String, Set<String>>,
): Locator? {
    val id = ResourceAnchor.paragraph(locator) ?: return null
    val path = ResourceAddress.canonicalPath(locator.href.toString()) ?: return null
    if (id !in paragraphs[path].orEmpty()) return null
    return locator.copy(
        locations = Locator.Locations(fragments = listOf(id), totalProgression = locator.locations.totalProgression),
        text = Locator.Text(),
    )
}
