@file:OptIn(org.readium.r2.shared.InternalReadiumApi::class)

package com.chmouel.liseur.reader

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.util.Xml
import androidx.core.content.edit
import androidx.core.net.toUri
import com.chmouel.liseur.AppContainer
import com.chmouel.liseur.container
import com.chmouel.liseur.translate.googleCreditPath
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

internal data class EditionInventory(
    val key: String, val original: String?, val local: Set<String>, val server: Set<String>,
    val localRevision: String?, val localBytes: Long, val serverBytes: Long, val modified: Long,
)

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
    val serverFile = File(context.noBackupFilesDir, "editions/$key.epub")
    val localFile = File(context.noBackupFilesDir, "editions/$key-local.epub")
    // A document provider can replace the bytes without changing the URI or modification time.
    private val localSource get() = preferences.getString("$key-local-source", null)
    private var verifiedSource = verifyLocal()
    val hasLocal get() = verifiedSource != null && verifiedSource == localSource && localFile.isFile

    private fun verifyLocal(): String? = localSource?.takeIf {
        localFile.isFile && runCatching { matches(it) }.getOrDefault(false)
    }

    fun localRevisionFor(fingerprint: String): String? =
        preferences.getString("$key-local-revision", null).takeIf { hasLocal && verifiedSource == fingerprint }

    init {
        // Sync archives installed before local editions did not store their languages separately.
        if (serverFile.isFile && !preferences.contains("$key-server-tags")) {
            val tags = runCatching { languages(serverFile) }.getOrNull()
            if (!tags.isNullOrEmpty()) preferences.edit { putStringSet("$key-server-tags", tags.toSet()) }
        }
    }

    private fun localOnly(tag: String?) = hasLocal && localTag(tag)

    private fun localTag(tag: String?) = tag != null &&
        tag in preferences.getStringSet("$key-local-tags", emptySet()).orEmpty() &&
        (!serverFile.isFile || tag !in preferences.getStringSet("$key-server-tags", emptySet()).orEmpty())

    val file: File get() = if (localOnly(chosen) || (hasLocal && !serverFile.isFile)) localFile else serverFile
    val revision get() = preferences.getString("$key-revision", null).takeIf { serverFile.exists() }
    val chosen get() = preferences.getString(key, null)
    private val pendingKey = "$key-pending"

    enum class Change { FILE, SELECTION }

    // A worker can replace the installed EPUB or change the selection without touching the book row.
    fun changes(): Flow<Change> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            when (changed) {
                key -> trySend(Change.SELECTION)
                null, "$key-revision", "$key-local-revision" -> trySend(Change.FILE)
            }
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        trySend(Change.FILE)
        awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun choose(language: String?) = synchronized(preferences) {
        preferences.edit {
            remove("$key-original-only")
            putString(key, language).putString("$key-owner", book.url)
            putString(pendingKey, workKey.takeIf { language != null && source != null && !localOnly(language) })
        }
    }

    fun selectLanguage(language: String) {
        context.container.usageReporting.capture(com.chmouel.liseur.insights.UsageEvent.BOOK_LANGUAGE_SWITCHED)
        choose(language)
        if (source != null && !localOnly(language)) EditionWorker.schedule(context, this, languageChanged = true)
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
        if (localOnly(chosen) || preferences.getBoolean("$key-original-only", false)) return
        val language = status.readingLanguage ?: return
        if (status.revision != null && language in status.languages && language != chosen) {
            preferences.edit { putString(key, language).putString("$key-owner", book.url) }
        }
    }

    fun install(temp: File, revision: String) {
        // The download endpoint may have advanced since the status check.
        if (temp.inputStream().editionDigest() != revision) throw IOException("Edition revision changed")
        val tags = languages(temp)
        require(tags.size > 1)
        check(temp.renameTo(serverFile))
        preferences.edit {
            putStringSet("$key-server-tags", tags.toSet())
            putString("$key-original-tag", tags.first())
            putString("$key-revision", revision).putString("$key-owner", book.url)
        }
        forget(context, listOf(book.url), except = key)
    }

    fun installLocal(temp: File, target: String, fingerprint: String) {
        val tags = languages(temp)
        require(tags.size > 1 && tags.last() == target)
        val digest = temp.inputStream().editionDigest()
        check(matches(fingerprint))
        check(temp.renameTo(localFile))
        verifiedSource = fingerprint
        preferences.edit {
            putString("$key-local-source", fingerprint)
            putStringSet("$key-local-tags", tags.drop(1).toSet())
            putString("$key-original-tag", tags.first())
            putString("$key-local-revision", digest).putString("$key-owner", book.url)
        }
        forget(context, listOf(book.url), except = key)
    }

    // A local removal must never queue a language change on the account.
    internal fun removeLocal(expected: EditionInventory) {
        check(expected.key == key && hasLocal && expected.localRevision != null &&
            expected.localRevision == preferences.getString("$key-local-revision", null) &&
            localFile.inputStream().editionDigest() == expected.localRevision)
        synchronized(preferences) {
            if (!localFile.delete()) throw IOException("Could not remove local edition")
            clearLocalMetadata()
        }
    }

    internal fun removeCachedEditions(expected: EditionInventory) {
        check(inventory(context, book) == expected)
        if (localFile.exists()) {
            if (expected.localRevision != null) {
                check(localFile.inputStream().editionDigest() == expected.localRevision)
            }
            synchronized(preferences) {
                if (!localFile.delete()) throw IOException("Could not remove local edition")
                clearLocalMetadata()
            }
        }
        synchronized(preferences) {
            if (serverFile.exists() && !serverFile.delete()) throw IOException("Could not remove downloaded edition")
            preferences.edit(commit = true) {
                remove("$key-server-tags").remove("$key-revision")
            }
        }
    }

    private fun clearLocalMetadata() {
        val reset = localTag(chosen)
        val original = preferences.getString("$key-original-tag", null)
        preferences.edit(commit = true) {
            remove("$key-local-source").remove("$key-local-revision").remove("$key-local-tags")
            if (reset) {
                putString(key, original).remove(pendingKey)
                putBoolean("$key-original-only", true)
            }
        }
        verifiedSource = null
    }

    fun matches(digest: String): Boolean {
        val uri = book.openableUri() ?: return false
        return context.contentResolver.openInputStream(uri.toUri())?.editionDigest() == digest
    }

    suspend fun languages(retriever: AssetRetriever): List<String> {
        if (verifiedSource != localSource) verifiedSource = verifyLocal()
        if (serverFile.isFile || hasLocal) {
            val remote = if (serverFile.isFile) languages(serverFile) else emptyList()
            val local = if (hasLocal) languages(localFile) else emptyList()
            return (remote + local).distinctBy { it.lowercase() }
        }
        val uri = book.openableUri()?.toUri() ?: return emptyList()
        if (uri.scheme == "file") return languages(File(uri.path ?: return emptyList()))
        if (uri.scheme != "content") return emptyList()
        val asset = retriever.retrieve(uri.toAbsoluteUrl() ?: return emptyList()).getOrNull() ?: return emptyList()
        return asset.use { languages(it) }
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

    fun url(original: AbsoluteUrl): Pair<AbsoluteUrl, Boolean> {
        val selected = file
        val url = selected.takeIf { it.isFile }?.let { Uri.fromFile(it).toAbsoluteUrl() }
        return (url ?: original) to (url != null && selected == localFile)
    }

    // A locator saved before the first edition was installed has no generated block ID.
    suspend fun originalAnchor(locator: Locator): Locator = withContext(Dispatchers.IO) {
        if (ResourceAnchor.paragraph(locator) != null || !file.isFile) return@withContext locator
        val path = ResourceAddress.canonicalPath(locator.href.toString()) ?: return@withContext locator
        val selectorKey = com.chmouel.liseur.reader.progress.ExactLocatorAnchor.CSS_SELECTOR
        val fields = locator.locations.otherLocations
        val selector = fields[selectorKey] as? String
        val quote = locator.text.highlight?.trim().orEmpty()
        val id = runCatching {
            ZipFile(file).use { zip ->
                val entry = zip.getEntry(path.removePrefix("/")) ?: return@use null
                if (entry.size !in 1..4194304) return@use null
                val html = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                val doc = org.jsoup.Jsoup.parse(html, "", org.jsoup.parser.Parser.xmlParser())
                val element = selector?.takeIf { it.length < 2048 && structural.matches(it) }?.let { doc.selectFirst(it) }
                val exact = element?.takeIf { quote.isEmpty() || it.text().contains(quote) }
                    ?: if (quote.isEmpty()) null else doc.getAllElements()
                        .filter { it.id().isNotEmpty() && it.ownText().contains(quote) }.singleOrNull()
                generateSequence(exact) { it.parent() }.firstOrNull { it.id().isNotBlank() }?.id()
            }
        }.getOrNull() ?: return@withContext locator
        locator.copy(locations = locator.locations.copy(otherLocations = fields + (selectorKey to "#$id")))
    }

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

    var googleCredit: Boolean = false
        private set

    var paragraphs: Map<String, Set<String>> = emptyMap()
        private set

    suspend fun select(asset: Asset, tags: List<String>, selection: String? = chosen): Asset {
        paragraphs = emptyMap()
        googleCredit = false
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
        googleCredit = Url(googleCreditPath(language)) in container.entries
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
        // A process death can separate the file deletion, preference update and Room cleanup.
        fun reconcileMissingLocal(context: Context, book: Book): Boolean {
            val key = editionKey(book)
            if (File(context.noBackupFilesDir, "editions/$key-local.epub").exists()) return false
            val prefs = context.getSharedPreferences("editions", Context.MODE_PRIVATE)
            synchronized(prefs) {
                if (prefs.getString("$key-owner", null) == book.url && prefs.contains("$key-local-revision")) {
                    BookEditions(context, book, null, null).clearLocalMetadata()
                }
            }
            return true
        }

        // List views read file metadata only. Opening a copy still verifies its source.
        fun inventory(context: Context, book: Book): EditionInventory? {
            val key = editionKey(book)
            val prefs = context.getSharedPreferences("editions", Context.MODE_PRIVATE)
            val dir = File(context.noBackupFilesDir, "editions")
            val local = File(dir, "$key-local.epub")
            val server = File(dir, "$key.epub")
            if (!local.isFile && !server.isFile) return null
            var original = prefs.getString("$key-original-tag", null)
            fun tags(file: File, kind: String): Set<String> {
                if (!file.isFile) return emptySet()
                val name = "$key-$kind-tags"
                val known = prefs.getStringSet(name, null)
                if (original != null && known != null) return known - original.orEmpty()
                val all = runCatching { languages(file) }.getOrNull().orEmpty()
                if (all.isEmpty()) return emptySet()
                original = all.first()
                prefs.edit {
                    putString("$key-original-tag", original)
                    putStringSet(name, (if (file == local) all.drop(1) else all).toSet())
                }
                return all.drop(1).toSet()
            }
            val localTags = tags(local, "local")
            val serverTags = tags(server, "server")
            return EditionInventory(key, original, localTags, serverTags,
                prefs.getString("$key-local-revision", null).takeIf { local.isFile },
                local.length(), server.length(), maxOf(local.lastModified(), server.lastModified()))
        }

        private fun languages(epub: File): List<String> = ZipFile(epub).use { zip ->
            val control = zip.getEntry("META-INF/container.xml") ?: return emptyList()
            if (control.size !in 1..1048576 || zip.getEntry(MAPPING) == null) return emptyList()
            zip.getInputStream(control).use { input -> parseLanguages(input) { zip.getEntry(it) != null } }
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


        private val structural = Regex("""body(?: > [a-zA-Z0-9_-]+:nth-of-type\([0-9]+\)){1,64}""")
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
                File(context.noBackupFilesDir, "editions/$id-local.epub").delete()
                prefs.edit { remove("$id-local-source").remove("$id-local-revision").remove("$id-local-tags").remove("$id-server-tags") }
                prefs.edit { remove("$id-original-only").remove("$id-original-tag")
                    remove(owner).remove(id).remove("$id-revision").remove("$id-pending") }
            }
        }

        suspend fun connection(book: Book, container: AppContainer): Pair<RemoteServer?, EditionSource?> {
            val server = container.database.remoteServerDao().get(book.browseServerId ?: RemoteServer.SINGLE_ID)
            return server to (server?.let { container.remoteRouter.catalogFor(it.kind) as? EditionSource })
        }

        suspend fun forBook(context: Context, book: Book, services: AppContainer? = null): BookEditions = withContext(Dispatchers.IO) {
            val app = context.applicationContext
            if (book.remoteUuid == null) return@withContext BookEditions(app, book, null, null)
            val (server, source) = connection(book, services ?: app.container)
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
