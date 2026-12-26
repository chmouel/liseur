@file:OptIn(org.readium.r2.shared.InternalReadiumApi::class)

package com.chmouel.liseur.reader

import android.content.Context
import android.net.Uri
import android.util.Xml
import androidx.core.content.edit
import androidx.core.net.toUri
import com.chmouel.liseur.container
import com.chmouel.liseur.reader.progress.ExactLocatorAnchor
import org.readium.r2.shared.publication.Locator
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.library.openableUri
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.remote.EditionSource
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.asset.Asset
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

internal class BookEditions private constructor(
    private val context: Context,
    val book: Book,
    val server: RemoteServer?,
    val source: EditionSource?,
    val key: String,
) {
    val id = book.remoteUuid.orEmpty()
    private val preferences = context.getSharedPreferences("editions", Context.MODE_PRIVATE)
    val file = File(context.noBackupFilesDir, "editions/$key.epub")
    val revision get() = preferences.getString("$key-revision", null).takeIf { file.exists() }
    val chosen get() = preferences.getString(key, null)
    fun choose(language: String?) {
        preferences.edit { putString(key, language).putString("$key-owner", book.url) }
    }

    fun remove() {
        file.delete()
        preferences.edit { remove(key).remove("$key-revision").remove("$key-owner") }
    }

    fun install(temp: File, revision: String) {
        require(temp.inputStream().editionDigest() == revision && languages(temp).size > 1)
        check(temp.renameTo(file))
        preferences.edit { putString("$key-revision", revision).putString("$key-owner", book.url) }
        forget(context, listOf(book.url), except = key)
    }

    fun matches(digest: String): Boolean {
        val uri = book.openableUri() ?: return false
        return context.contentResolver.openInputStream(uri.toUri())?.editionDigest() == digest
    }

    fun localFile(): File? {
        if (file.exists()) return file
        val uri = book.openableUri()?.toUri() ?: return null
        return uri.path?.takeIf { uri.scheme == "file" }?.let(::File)
    }

    fun languages(epub: File? = localFile()): List<String> {
        if (epub == null || !epub.isFile) return emptyList()
        return ZipFile(epub).use { zip ->
            val control = zip.getEntry("META-INF/container.xml") ?: return emptyList()
            if (control.size !in 1..1048576 || zip.getEntry("liseur-renditions.xhtml") == null) return emptyList()
            val tags = mutableListOf<String>()
            zip.getInputStream(control).use { stream ->
                val xml = Xml.newPullParser()
                xml.setInput(stream, "UTF-8")
                while (xml.next() != XmlPullParser.END_DOCUMENT) {
                    if (xml.eventType != XmlPullParser.START_TAG || xml.name != "rootfile") continue
                    val lang = xml.getAttributeValue("http://www.idpf.org/2013/rendition", "language") ?: return emptyList()
                    if (!lang.matches(Regex("[a-zA-Z0-9-]{1,63}")) ||
                        zip.getEntry(xml.getAttributeValue(null, "full-path") ?: return emptyList()) == null
                    ) return emptyList()
                    tags.add(lang)
                }
            }
            tags
        }
    }

    fun url(original: AbsoluteUrl) = if (file.exists()) Uri.fromFile(file).toAbsoluteUrl() ?: original else original

    fun select(asset: Asset): Asset {
        val language = chosen ?: return asset
        if (asset !is ContainerAsset || language !in languages().drop(1)) return asset
        val prefix = "liseur-$language-"
        val container = asset.container
        // Narrate maps sibling chapters one to one and gives each pair identical
        // fragment IDs. Expose them at the original URLs so stored locators stay valid.
        val aliases = mutableMapOf<Url, Url>()
        val link = Regex("""(\s(?:href|src|xlink:href)\s*=\s*["'](?:[^"'?#]*/)?)$prefix""")
        ZipFile(requireNotNull(localFile())).use { zip ->
            val mapping = requireNotNull(zip.getEntry("liseur-renditions.xhtml"))
            require(mapping.size in 1..33554432)
            zip.getInputStream(mapping).use { input ->
                val xml = Xml.newPullParser()
                xml.setInput(input, "UTF-8")
                var original: String? = null
                while (xml.next() != XmlPullParser.END_DOCUMENT) {
                    if (xml.eventType != XmlPullParser.START_TAG) continue
                    if (xml.name == "ul") original = null
                    if (xml.name != "a") continue
                    val href = xml.getAttributeValue(null, "href") ?: continue
                    if ('#' in href) continue
                    val base = original
                    if (base == null) original = href
                    else if (href.substringAfterLast('/') == prefix + base.substringAfterLast('/')) {
                        aliases[requireNotNull(Url(base))] = requireNotNull(Url(href))
                    }
                }
            }
        }
        require(aliases.isNotEmpty())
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
        fun forget(context: Context, urls: List<String>, except: String? = null) {
            val prefs = context.getSharedPreferences("editions", Context.MODE_PRIVATE)
            for ((owner, value) in prefs.all) {
                if (!owner.endsWith("-owner") || value !in urls) continue
                val id = owner.removeSuffix("-owner")
                if (id == except || !id.matches(Regex("[a-f0-9]{64}"))) continue
                File(context.noBackupFilesDir, "editions/$id.epub").delete()
                prefs.edit { remove(owner).remove(id).remove("$id-revision") }
            }
        }

        suspend fun forBook(context: Context, book: Book): BookEditions = withContext(Dispatchers.IO) {
            val app = context.applicationContext
            val server = book.remoteUuid?.let {
                app.container.database.remoteServerDao().get(book.browseServerId ?: RemoteServer.SINGLE_ID)
            }
            val source = server?.let { app.container.remoteRouter.catalogFor(it.kind) as? EditionSource }
            val key = listOf(server?.accountKey, book.remoteUuid, book.url, book.linkGeneration, book.downloadedAt, book.fileModifiedAt)
                .joinToString("\u0000").byteInputStream().editionDigest()
            BookEditions(app, book, server, source, key)
        }
    }
}

// A translated quote cannot verify the same paragraph in another language.
// Readium navigates by fragment before it falls back to the chapter fraction.
internal fun editionParagraph(locator: Locator): Locator? {
    val selector = locator.locations.otherLocations[ExactLocatorAnchor.CSS_SELECTOR] as? String ?: return null
    if (!selector.matches(Regex("#[a-zA-Z_][a-zA-Z0-9_-]*"))) return null
    val place = ExactLocatorAnchor.coarse(locator)
    return place.copy(locations = place.locations.copy(
        fragments = listOf(selector.drop(1)),
        progression = null,
        position = null,
    ))
}
