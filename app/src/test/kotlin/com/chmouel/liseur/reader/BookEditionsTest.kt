package com.chmouel.liseur.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.db.Book
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.asset.ContainerAsset
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.use
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class BookEditionsTest {
    @Test
    fun paragraphTakesPrecedenceOverSourcePagination() {
        val place = Locator(
            href = Url("one.xhtml")!!,
            mediaType = MediaType.XHTML,
            locations = Locator.Locations(
                progression = 0.4,
                otherLocations = mapOf("cssSelector" to "#part33"),
            ),
            text = Locator.Text(highlight = "Bonjour"),
        )
        val target = requireNotNull(editionParagraph(place))
        assertEquals(listOf("part33"), target.locations.fragments)
        assertEquals(null, target.locations.progression)
        assertEquals(null, target.text.highlight)
    }

    @Test
    fun translatedChaptersKeepOriginalAddressesAndLinks() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "languages.epub")
        ZipOutputStream(file.outputStream()).use { zip ->
            fun add(path: String, text: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.encodeToByteArray())
                zip.closeEntry()
            }
            add("mimetype", "application/epub+zip")
            add("META-INF/container.xml", """<container xmlns:r="http://www.idpf.org/2013/rendition">
                <rootfiles><rootfile full-path="book.opf" r:language="en"/>
                <rootfile full-path="liseur-fr-book.opf" r:language="fr"/></rootfiles></container>""")
            add("book.opf", "<package/>")
            add("liseur-fr-book.opf", """<item href="liseur-fr-one.xhtml"/>""")
            add("one.xhtml", """<p id="one">Hello</p>""")
            add("liseur-fr-one.xhtml", """<p id="one"><a href="liseur-fr-one.xhtml#one">Bonjour</a></p>""")
            add("liseur-renditions.xhtml", """<html><body><nav><ul><li><a href="one.xhtml"/></li>
                <li><a href="liseur-fr-one.xhtml"/></li></ul></nav></body></html>""")
        }
        val url = file.toURI().toString()
        val book = Book(url = url, title = "Book", author = null, coverPath = null, source = null, addedAt = 0, lastOpenedAt = null)
        val editions = BookEditions.forBook(context, book)
        assertEquals(listOf("en", "fr"), editions.languages())
        editions.choose("fr")
        val retriever = AssetRetriever(context.contentResolver, DefaultHttpClient())
        val original = retriever.retrieve(requireNotNull(AbsoluteUrl(url))).getOrElse { error(it.toString()) }
        val selected = editions.select(original) as ContainerAsset
        try {
            suspend fun read(path: String): String =
                selected.container[Url(path)!!]!!.use { it.read().getOrElse { error(it.toString()) }.decodeToString() }
            assertEquals("""<item href="one.xhtml"/>""", read("book.opf"))
            assertTrue(read("one.xhtml").contains("""href="one.xhtml#one">Bonjour"""))
        } finally {
            selected.close()
        }
    }
}
