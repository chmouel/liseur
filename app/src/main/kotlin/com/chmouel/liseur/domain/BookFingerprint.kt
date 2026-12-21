package com.chmouel.liseur.domain

import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest

/**
 * What a book's file is, said in the two ways a sync server understands.
 *
 * [sha256] names these exact bytes and nothing else. [partialMd5] is
 * KOReader's fingerprint, which samples the file rather than reading all
 * of it; it is here only so that a book already read on a KOReader
 * device is recognised as the same book rather than starting over.
 *
 * [size] is kept because it costs nothing and makes a mismatch
 * intelligible: two files that disagree on length were never going to be
 * the same bytes.
 */
data class BookFingerprint(
    val sha256: String,
    val partialMd5: String,
    val size: Long,
)

/**
 * Fingerprinting a book file.
 *
 * Both hashes are taken in one pass. KOReader's samples sit at
 * increasing offsets, so nothing has to seek backwards, and a book on a
 * memory card or behind a document provider is expensive enough to read
 * once without reading it twice.
 */
object BookFingerprints {

    /**
     * Where KOReader takes its 1024-byte samples.
     *
     * `util.partialMD5` seeks to `lshift(1024, 2 * i)` for `i` from -1
     * to 10. The first of those is a left shift by -2, which LuaJIT
     * takes modulo 32 and turns into a shift by 30 — the result
     * overflows to zero, so the first sample is the head of the file.
     * That is an accident of the original implementation, but it is the
     * fingerprint every KOReader device has already computed, so it is
     * the one to reproduce.
     */
    val SAMPLE_OFFSETS: List<Long> = buildList {
        add(0L)
        for (i in 0..10) add(SAMPLE_SIZE shl (2 * i))
    }

    /**
     * Reads [stream] once and hashes it.
     *
     * The stream is not closed here: whoever opened it knows what it
     * came from and what closing it means.
     */
    fun of(stream: InputStream): BookFingerprint {
        val whole = MessageDigest.getInstance("SHA-256")
        val sampled = MessageDigest.getInstance("MD5")
        val buffer = ByteArray(BUFFER)

        var position = 0L
        while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            whole.update(buffer, 0, read)
            sample(sampled, buffer, position, read)
            position += read
        }

        return BookFingerprint(
            sha256 = hex(whole.digest()),
            partialMd5 = hex(sampled.digest()),
            size = position,
        )
    }

    /**
     * KOReader's partial MD5 of an openable file, read at its sample
     * offsets rather than streamed end to end.
     */
    fun partialMd5(file: File): String {
        val digest = MessageDigest.getInstance("MD5")
        RandomAccessFile(file, "r").use { handle ->
            val length = handle.length()
            val buffer = ByteArray(SAMPLE_SIZE.toInt())
            for (offset in SAMPLE_OFFSETS) {
                if (offset >= length) break
                val count = minOf(SAMPLE_SIZE, length - offset).toInt()
                handle.seek(offset)
                handle.readFully(buffer, 0, count)
                digest.update(buffer, 0, count)
            }
        }
        return hex(digest.digest())
    }

    /**
     * A digest of a zip archive's length and central directory, or null
     * when [channel] holds no directory this reads: a ZIP64 archive, a
     * damaged one, or not a zip at all. The directory lists every entry
     * with its CRC-32 and sizes, so this tells editions of an EPUB apart
     * from a few kilobytes at the end of the file. No server knows it.
     */
    fun zipDirectory(channel: FileChannel): String? {
        val size = channel.size()
        val tail = ByteBuffer.allocate(minOf(size, END_RECORD + 0xffffL).toInt()).order(ByteOrder.LITTLE_ENDIAN)
        if (tail.capacity() < END_RECORD || !channel.readFully(tail, size - tail.capacity())) return null
        // The end record closes the file, after a comment of up to 64 KiB.
        val end = (tail.capacity() - END_RECORD downTo 0).firstOrNull {
            tail.getInt(it) == END_SIGNATURE && it + END_RECORD + (tail.getShort(it + 20).toInt() and 0xffff) == tail.capacity()
        } ?: return null
        val length = tail.getInt(end + 12).toLong() and 0xffffffffL
        val offset = tail.getInt(end + 16).toLong() and 0xffffffffL
        // A split archive, or a ZIP64 one whose directory starts beyond what this record can say.
        if (tail.getInt(end + 4) != 0 || offset == 0xffffffffL) return null
        if (length !in ENTRY_RECORD..MAX_DIRECTORY || offset + length > size - tail.capacity() + end) return null
        val directory = ByteBuffer.allocate(length.toInt()).order(ByteOrder.LITTLE_ENDIAN)
        if (!channel.readFully(directory, offset) || directory.getInt(0) != ENTRY_SIGNATURE) return null
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(0, size).array())
        digest.update(directory.array())
        return hex(digest.digest())
    }

    private fun FileChannel.readFully(buffer: ByteBuffer, at: Long): Boolean {
        var position = at
        while (buffer.hasRemaining()) {
            val read = read(buffer, position)
            if (read < 0) return false
            position += read
        }
        return true
    }

    /**
     * Feeds whatever part of this chunk falls inside a sample window.
     *
     * A window that starts past the end of the file contributes nothing,
     * which is what KOReader does when its seek lands beyond the end and
     * the read comes back empty. A window the file stops in the middle
     * of contributes what there is, for the same reason.
     */
    private fun sample(digest: MessageDigest, chunk: ByteArray, at: Long, length: Int) {
        val end = at + length
        for (offset in SAMPLE_OFFSETS) {
            if (offset >= end) break
            val until = offset + SAMPLE_SIZE
            if (until <= at) continue
            val from = maxOf(offset, at)
            val to = minOf(until, end)
            digest.update(chunk, (from - at).toInt(), (to - from).toInt())
        }
    }

    private fun hex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (byte in bytes) {
            val value = byte.toInt() and 0xff
            out.append(HEX[value ushr 4]).append(HEX[value and 0x0f])
        }
        return out.toString()
    }

    private const val SAMPLE_SIZE = 1024L
    private const val END_RECORD = 22
    private const val END_SIGNATURE = 0x06054b50
    private const val ENTRY_RECORD = 46L
    private const val ENTRY_SIGNATURE = 0x02014b50
    private const val MAX_DIRECTORY = 32L * 1024 * 1024
    private const val BUFFER = 64 * 1024
    private const val HEX = "0123456789abcdef"
}
