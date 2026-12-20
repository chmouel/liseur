package com.chmouel.liseur.audiobook

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** Media3 loader threads share seekable copies. A live lease protects the file from eviction. */
internal class OverlayCache(
    private val directory: File,
    private val budget: Long = 256L * 1024 * 1024,
) {
    private val pins = mutableMapOf<File, Int>()
    private val extraction = Any()
    private var initialized = false

    inner class Lease(val file: File) : Closeable {
        private var closed = false

        override fun close() = synchronized(this@OverlayCache) {
            if (!closed) {
                closed = true
                val count = pins.getValue(file)
                if (count > 1) pins[file] = count - 1 else {
                    pins.remove(file)
                    if (file.length() > budget) file.delete()
                    trim()
                }
            }
        }
    }

    private fun trim(incoming: Long = 0) {
        val files = directory.listFiles().orEmpty().filter { it.isFile && it.extension != "tmp" }
        var size = files.sumOf { it.length() }
        for (file in files.sortedBy { it.lastModified() }) {
            if (size <= budget - incoming) break
            if (file in pins) continue
            val bytes = file.length()
            if (file.delete()) size -= bytes
        }
    }

    private fun pin(file: File): Lease {
        file.setLastModified(System.currentTimeMillis())
        pins[file] = (pins[file] ?: 0) + 1
        return Lease(file)
    }

    fun acquire(edition: String, path: String, length: Long, write: (OutputStream) -> Unit): Lease {
        if (length <= 0) throw IOException("Missing narration audio")
        val file = File(directory, audioKey(edition, path))
        synchronized(this) {
            if (!initialized) {
                directory.listFiles()?.filter { it.extension == "tmp" }?.forEach { it.delete() }
                trim()
                initialized = true
            }
            if (file.length() == length) return pin(file)
        }
        // Serialize decompression, but let other loaders seek and release cached audio.
        synchronized(extraction) {
            synchronized(this) {
                if (file.length() == length) return pin(file)
                trim(length)
            }
            // Android may clear the cache between acquisitions while the reader stays open.
            if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create narration cache")
            if (length > directory.usableSpace) throw IOException("Insufficient space for narration")
            val tmp = File.createTempFile("loading", ".tmp", directory)
            try {
                tmp.outputStream().use(write)
                synchronized(this) {
                    if (tmp.length() != length || !tmp.renameTo(file)) throw IOException("Incomplete narration audio")
                    return pin(file)
                }
            } finally {
                tmp.delete()
            }
        }
    }
}
