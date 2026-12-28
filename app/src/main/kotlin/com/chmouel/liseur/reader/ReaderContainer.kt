package com.chmouel.liseur.reader

import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.data.ReadError
import org.readium.r2.shared.util.resource.Resource

/**
 * WebView can read another chunk from a response after the navigator is gone.
 * Readium opens ZIP streams lazily, so even a resource obtained before close
 * can throw from ZipFile.getInputStream. Let active reads finish without
 * blocking teardown and report later reads through Readium's error channel.
 */
internal class ReaderContainer(
    private val archive: Container<Resource>,
) : Container<Resource> by archive {
    private val lock = Any()
    private var closed = false
    private var active = 0
    private val closedError = Try.failure(ReadError.UnsupportedOperation("Publication is closed."))

    override fun get(url: Url): Resource? {
        val entry = whileOpen { archive[url] } ?: return null
        return object : Resource by entry {
            override suspend fun properties() = whileOpen { entry.properties() } ?: closedError
            override suspend fun length() = whileOpen { entry.length() } ?: closedError
            override suspend fun read(range: LongRange?) = whileOpen { entry.read(range) } ?: closedError
        }
    }

    private inline fun <T> whileOpen(block: () -> T): T? {
        synchronized(lock) {
            if (closed) return null
            active++
        }
        try {
            return block()
        } finally {
            val close = synchronized(lock) {
                active--
                closed && active == 0
            }
            if (close) archive.close()
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            if (active > 0) return
        }
        archive.close()
    }
}
