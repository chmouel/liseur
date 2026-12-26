package com.chmouel.liseur.data.remote

import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UploadSpoolsTest {
    @get:Rule val cache = TemporaryFolder()

    @Test
    fun `startup removes abandoned uploads and leaves other cache entries alone`() {
        val abandoned = File.createTempFile("upload", ".epub", cache.root)
        val unrelated = cache.newFile("upload-guide.epub")
        val partial = cache.newFile("upload123.part")
        val directory = cache.newFolder("upload123.epub")
        val nested = File.createTempFile("upload", ".epub", directory)

        UploadSpools(cache.root).sweepOnce()

        assertFalse(abandoned.exists())
        assertTrue(unrelated.isFile)
        assertTrue(partial.isFile)
        assertTrue(nested.isFile)
    }

    @Test
    fun `a worker starting before the startup sweep keeps its copy until it finishes`() {
        val abandoned = cache.newFile("upload123.epub")
        val spools = UploadSpools(cache.root)
        val first = spools.withFile(null) { active ->
            assertFalse(abandoned.exists())
            spools.sweepOnce()
            val second = spools.withFile(null) { other ->
                assertTrue(active.isFile)
                assertTrue(other.isFile)
                other
            }
            assertFalse(second.exists())
            assertTrue(active.isFile)
            active
        }
        assertFalse(first.exists())
    }

    @Test
    fun `cancelling a worker while it holds a copy releases it`() = runBlocking {
        val spools = UploadSpools(cache.root)
        lateinit var copy: File
        val worker = launch(start = CoroutineStart.UNDISPATCHED) {
            spools.withFile(null) {
                copy = it
                awaitCancellation()
            }
        }
        assertTrue(copy.isFile)
        worker.cancelAndJoin()
        assertFalse(copy.exists())
    }

    @Test
    fun `an early return cleans up the copy but keeps an original book`() {
        val spools = UploadSpools(cache.root)
        val original = cache.newFile("book.epub")
        fun stopBeforeSending(book: File?): File {
            spools.withFile(book) { return it }
        }

        assertFalse(stopBeforeSending(null).exists())
        assertEquals(original, stopBeforeSending(original))
        assertTrue(original.isFile)
    }
}
