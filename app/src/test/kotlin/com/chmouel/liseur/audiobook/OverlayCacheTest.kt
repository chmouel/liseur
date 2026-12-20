package com.chmouel.liseur.audiobook

import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OverlayCacheTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun pinsAndRebuildsOversizeEntries() {
        val cache = OverlayCache(folder.root, 3)
        var copies = 0
        fun acquire() = cache.acquire("edition", "a", 4) { copies++; it.write(ByteArray(4)) }
        val first = acquire()
        val second = acquire()
        first.close()
        assertTrue(second.file.isFile)
        assertEquals(1, copies)
        second.close()
        assertFalse(second.file.exists())
        acquire().close()
        assertEquals(2, copies)
    }

    @Test fun recreatesEvictedDirectoryWithoutRestarting() {
        val directory = folder.newFolder("epub-audio")
        val cache = OverlayCache(directory)
        fun acquire() = cache.acquire("edition", "a", 1) { it.write(42) }
        acquire().close()
        assertTrue(directory.deleteRecursively())
        acquire().use { assertEquals(42.toByte(), it.file.readBytes().single()) }
    }

    @Test fun failedCopyCannotPoisonLaterPlayback() {
        val cache = OverlayCache(folder.root)
        assertThrows(IOException::class.java) { cache.acquire("v1", "a", 4) { it.write(1) } }
        assertTrue(folder.root.listFiles()!!.isEmpty())
        cache.acquire("v1", "a", 1) { it.write(2) }.close()
        cache.acquire("v2", "a", 1) { it.write(3) }.use { assertEquals(3.toByte(), it.file.readBytes().single()) }
    }

    @Test fun trimsOldInactiveFilesAndCleansInterruptedCopies() {
        val temp = folder.newFile("loading.tmp")
        val cache = OverlayCache(folder.root, 3)
        fun get(path: String) = cache.acquire("v1", path, 1) { it.write(1) }
        val pinned = get("a")
        assertFalse(temp.exists())
        val old = get("b")
        old.close()
        old.close()
        old.file.setLastModified(1L)
        val newer = get("c")
        newer.close()
        get("d").close()
        assertTrue(pinned.file.exists())
        assertFalse(old.file.exists())
        assertTrue(newer.file.exists())
        pinned.close()
    }
}
