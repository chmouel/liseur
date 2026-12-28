package com.chmouel.liseur.reader

import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.LocalizedString
import org.readium.r2.shared.publication.Manifest
import org.readium.r2.shared.publication.Metadata
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.ReadException
import org.readium.r2.shared.util.data.asInputStream
import org.readium.r2.shared.util.file.FileResource
import org.readium.r2.shared.util.resource.InMemoryResource
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.resource.SingleResourceContainer
import org.readium.r2.shared.util.zip.ZipArchiveOpener
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class ReaderContainerTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `a pending WebView stream fails safely after the last release`() = runTest {
        val file = folder.newFile("book.epub")
        ZipOutputStream(file.outputStream()).use {
            it.putNextEntry(ZipEntry("image.png"))
            it.write(byteArrayOf(1, 2, 3))
        }
        val archive = ZipArchiveOpener().sniffOpen(FileResource(file)).getOrNull()!!.container
        val manifest = Manifest(metadata = Metadata(localizedTitle = LocalizedString("Book")))
        val publication = Publication(manifest, ReaderContainer(archive))
        val handle = OpenBookHandle("book", publication) {}
        val url = Url("image.png")!!
        publication.get(url)!!.asInputStream().use { stream ->
            assertEquals(3, stream.available())
            handle.release()
            assertThrows(ReadException::class.java) { stream.read(ByteArray(2)) }
        }
    }

    @Test
    fun `closing rejects new reads and waits for active reads to finish or cancel`() = runTest {
        val url = Url("chapter.xhtml")!!
        val bytes = CompletableDeferred<ByteArray>()
        var closes = 0
        val resource = object : Resource by InMemoryResource(ByteArray(0)) {
            override suspend fun read(range: LongRange?) = Try.success(bytes.await())
            override fun close() { closes++ }
        }
        val container = ReaderContainer(SingleResourceContainer(url, resource))
        val entry = container[url]!!
        val reading = async(start = CoroutineStart.UNDISPATCHED) { entry.read() }
        val cancelled = async(start = CoroutineStart.UNDISPATCHED) { entry.read(0L..1L) }

        container.close()
        assertNull(container[url])
        assertTrue(entry.read().isFailure)
        cancelled.cancelAndJoin()
        assertEquals(0, closes)
        bytes.complete("chapter".encodeToByteArray())
        assertEquals("chapter", reading.await().getOrNull()?.decodeToString())
        assertEquals(1, closes)
    }
}
