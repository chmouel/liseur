package com.chmouel.liseur.reader.focus

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.toUrl
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalReadiumApi::class)
@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class FocusReadingCursorTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var publication: Publication

    @Before
    fun setUp() = runBlocking {
        val epub = File(folder.root, "focus-book.epub").also(::writeEpub)
        val context = ApplicationProvider.getApplicationContext<Application>()
        val http = DefaultHttpClient()
        val assets = AssetRetriever(context.contentResolver, http)
        val asset = assets.retrieve(epub.toUrl(isDirectory = false)).getOrNull()!!
        publication = PublicationOpener(DefaultPublicationParser(context, http, assets, pdfFactory = null))
            .open(asset, allowUserInteraction = false).getOrNull()!!
    }

    @After
    fun tearDown() {
        publication.close()
    }

    @Test
    fun `steps forward and backward through single sentences and across chapter boundaries`() = runBlocking {
        val start = publication.locatorFromLink(publication.readingOrder.first())!!
        val cursor = FocusReadingCursor.open(publication, start)
        assertNotNull(cursor)
        requireNotNull(cursor)

        assertEquals(CH1_FIRST, cursor.current()?.text)
        assertEquals(CH1_SECOND, cursor.next()?.text)
        assertEquals(CH1_THIRD, cursor.next()?.text)
        assertEquals(CH2_FIRST, cursor.next()?.text)
        assertEquals("OEBPS/two.xhtml", cursor.current()?.locator?.href?.toString())
        assertEquals(CH2_SECOND, cursor.next()?.text)
        assertNull(cursor.next())

        // Backward through history and across chapter boundary back to chapter 1
        assertEquals(CH2_FIRST, cursor.previous()?.text)
        assertEquals(CH1_THIRD, cursor.previous()?.text)
        assertEquals("OEBPS/one.xhtml", cursor.current()?.locator?.href?.toString())
        assertEquals(CH1_SECOND, cursor.previous()?.text)
        assertEquals(CH1_FIRST, cursor.previous()?.text)
        assertNull(cursor.previous())
    }

    @Test
    fun `aligns to mid-element sentence on open and steps backward before start point`() = runBlocking {
        val chapterTwoStart = publication.locatorFromLink(publication.readingOrder[1])!!.copy(
            text = Locator.Text(
                before = "$CH2_FIRST ",
                highlight = CH2_SECOND,
            ),
        )
        val cursor = FocusReadingCursor.open(publication, chapterTwoStart)
        requireNotNull(cursor)

        assertEquals(CH2_SECOND, cursor.current()?.text)
        // Step back within the aligned element
        assertEquals(CH2_FIRST, cursor.previous()?.text)
        // Step back before the starting element into Chapter 1 via previousOrNull()
        assertEquals(CH1_THIRD, cursor.previous()?.text)
        assertEquals(CH1_SECOND, cursor.previous()?.text)
        assertEquals(CH1_FIRST, cursor.previous()?.text)
        assertNull(cursor.previous())

        // Step forward again through the prepended history
        assertEquals(CH1_SECOND, cursor.next()?.text)
        assertEquals(CH1_THIRD, cursor.next()?.text)
        assertEquals(CH2_FIRST, cursor.next()?.text)
        assertEquals(CH2_SECOND, cursor.next()?.text)
    }

    private fun writeEpub(target: File) {
        ZipOutputStream(target.outputStream()).use { zip ->
            val mimetype = "application/epub+zip".toByteArray()
            zip.setMethod(ZipOutputStream.STORED)
            zip.putNextEntry(
                ZipEntry("mimetype").apply {
                    size = mimetype.size.toLong()
                    compressedSize = mimetype.size.toLong()
                    crc = CRC32().apply { update(mimetype) }.value
                },
            )
            zip.write(mimetype)
            zip.closeEntry()
            zip.setMethod(ZipOutputStream.DEFLATED)
            fun put(name: String, body: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
            put(
                "META-INF/container.xml",
                """<?xml version="1.0" encoding="UTF-8"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>""",
            )
            put(
                "OEBPS/content.opf",
                """<?xml version="1.0" encoding="UTF-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id" xml:lang="en">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:identifier id="id">urn:uuid:focus-cursor-test</dc:identifier>
                    <dc:title>Focus Cursor Test</dc:title>
                    <dc:language>en</dc:language>
                    <meta property="dcterms:modified">2020-01-01T00:00:00Z</meta>
                  </metadata>
                  <manifest>
                    <item id="c1" href="one.xhtml" media-type="application/xhtml+xml"/>
                    <item id="c2" href="two.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine>
                    <itemref idref="c1"/>
                    <itemref idref="c2"/>
                  </spine>
                </package>""",
            )
            put(
                "OEBPS/one.xhtml",
                """<?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml">
                  <head><title>Chapter One</title></head>
                  <body>
                    <p>   </p>
                    <p>***</p>
                    <p>$CH1_FIRST $CH1_SECOND</p>
                    <p>$CH1_THIRD</p>
                  </body>
                </html>""",
            )
            put(
                "OEBPS/two.xhtml",
                """<?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml">
                  <head><title>Chapter Two</title></head>
                  <body>
                    <p>$CH2_FIRST $CH2_SECOND</p>
                  </body>
                </html>""",
            )
        }
    }

    private companion object {
        const val CH1_FIRST = "First sentence of chapter one."
        const val CH1_SECOND = "Second sentence follows immediately."
        const val CH1_THIRD = "Third sentence in a second paragraph."
        const val CH2_FIRST = "Chapter two opens with a fresh sentence."
        const val CH2_SECOND = "And finishes with a final line."
    }
}
