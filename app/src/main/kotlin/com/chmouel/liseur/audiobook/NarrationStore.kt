package com.chmouel.liseur.audiobook

import java.io.File
import java.io.IOException
import java.util.zip.CRC32

/**
 * Compiled narrations on disk, one file per edition, so the first open
 * after a restart loads what an earlier run compiled. A file is written
 * whole and renamed into place, and one that does not read back is a
 * miss. The least recently used go first once [budget] is spent.
 */
internal class NarrationStore(private val directory: File, private val budget: Long = 64L * 1024 * 1024) {
    private fun file(edition: String) = File(directory, "$edition.narration")

    /** The narration stored for [edition], with the [spine] hrefs of the publication it came from. */
    fun read(edition: String, spine: List<String>): CompiledNarration? {
        val file = file(edition)
        if (!file.isFile) return null
        return try {
            if (file.length() > budget) throw IOException("Oversized narration")
            NarrationInput(file.readBytes()).narration(edition, spine).also { file.setLastModified(System.currentTimeMillis()) }
        } catch (_: Exception) {
            // Damaged, from another format, or failing the checks a narration makes on itself.
            file.delete()
            null
        }
    }

    fun write(edition: String, narration: CompiledNarration) {
        try {
            val bytes = NarrationOutput().narration(edition, narration)
            if (bytes.size > budget || (!directory.isDirectory && !directory.mkdirs())) return
            trim(bytes.size.toLong())
            val tmp = File.createTempFile("narration", ".tmp", directory)
            try {
                tmp.writeBytes(bytes)
                tmp.renameTo(file(edition))
            } finally {
                tmp.delete()
            }
        } catch (_: IOException) {
            // Keeping a copy is only a shortcut for the next run.
        }
    }

    private fun trim(incoming: Long) {
        val files = directory.listFiles().orEmpty().filter { it.isFile }
        var size = files.sumOf { it.length() }
        for (file in files.sortedBy { it.lastModified() }) {
            if (size + incoming <= budget) break
            val bytes = file.length()
            if (file.delete()) size -= bytes
        }
    }
}

private const val MAGIC = 0x4c4e4152L
private const val VERSION = 1L

/**
 * Numbers are zigzag varints, times mostly differences from the time
 * before them, and paths and fragments are written once, then by index.
 * A CRC-32 closes the file, so damage is caught before anything is built.
 */
private class NarrationOutput {
    private var bytes = ByteArray(1 shl 16)
    private var size = 0
    private val shared = HashMap<String, Int>()
    private var clipEnd = 0L

    private fun room(count: Int) {
        if (size + count > bytes.size) bytes = bytes.copyOf(maxOf(bytes.size * 2, size + count))
    }

    private fun number(value: Long) {
        var rest = (value shl 1) xor (value shr 63)
        room(10)
        while (rest and 0x7fL.inv() != 0L) {
            bytes[size++] = ((rest and 0x7f) or 0x80).toByte()
            rest = rest ushr 7
        }
        bytes[size++] = rest.toByte()
    }

    private fun number(value: Int) = number(value.toLong())

    private fun text(value: String) {
        val encoded = value.encodeToByteArray()
        number(encoded.size)
        room(encoded.size)
        encoded.copyInto(bytes, size)
        size += encoded.size
    }

    /** Null, a string written in full the first time, or the index of one written before. */
    private fun shared(value: String?) {
        if (value == null) return number(0)
        val index = shared[value]
        if (index != null) return number(index + 2)
        shared[value] = shared.size
        number(1)
        text(value)
    }

    private fun double(value: Double) {
        val bits = value.toRawBits()
        room(8)
        for (i in 0 until 8) bytes[size++] = (bits ushr (8 * i)).toByte()
    }

    private fun clip(clip: OverlayClip) {
        shared(clip.path)
        number(clip.fromUs - clipEnd)
        number(clip.untilUs - clip.fromUs)
        clipEnd = clip.untilUs
    }

    fun narration(edition: String, narration: CompiledNarration): ByteArray {
        number(MAGIC)
        number(VERSION)
        text(edition)
        text(narration.digest)
        number(if (narration.partial) 1 else 0)
        val schedule = narration.schedule
        number(schedule.cues.size)
        var finish = 0L
        for ((index, cue) in schedule.cues.withIndex()) {
            number(cue.occurrence - index)
            val target = cue.target
            if (target == null) {
                number(0)
            } else {
                number(1)
                shared(target.path)
                shared(target.fragment)
            }
            clip(cue.clip)
            number(cue.begin - finish)
            number(cue.finish - cue.begin)
            finish = cue.finish
        }
        number(schedule.sources.size)
        schedule.sources.forEach(::clip)
        number(schedule.tracks.starts.size)
        schedule.tracks.starts.forEach(::number)
        number(schedule.tracks.duration)
        number(schedule.chapters.size)
        schedule.chapters.forEach(::number)
        number(narration.timeline.passages.size)
        finish = 0L
        for (passage in narration.timeline.passages) {
            shared(passage.href)
            text(passage.quote)
            number(passage.start)
            number(passage.begin - finish)
            number(passage.finish - passage.begin)
            double(passage.progression)
            shared(passage.fragment)
            number(passage.words.size)
            var offset = passage.start
            var time = passage.begin
            for (word in passage.words) {
                number(word.start - offset)
                number(word.end - word.start)
                number(word.begin - time)
                number(word.finish - word.begin)
                shared(word.fragment)
                val progression = word.progression
                if (progression == null) number(0) else {
                    number(1)
                    double(progression)
                }
                offset = word.end
                time = word.finish
            }
            finish = passage.finish
        }
        val crc = CRC32().apply { update(bytes, 0, size) }.value
        room(4)
        for (i in 0 until 4) bytes[size++] = (crc ushr (8 * i)).toByte()
        return bytes.copyOf(size)
    }
}

private class NarrationInput(private val bytes: ByteArray) {
    private val end = bytes.size - 4
    private var at = 0
    private val shared = ArrayList<String>()
    private var clipEnd = 0L

    init {
        if (end < 0) throw IOException("Truncated narration")
        val crc = CRC32().apply { update(bytes, 0, end) }.value
        var stored = 0L
        for (i in 0 until 4) stored = stored or ((bytes[end + i].toLong() and 0xff) shl (8 * i))
        if (crc != stored) throw IOException("Damaged narration")
    }

    private fun number(): Long {
        var raw = 0L
        var shift = 0
        while (true) {
            if (at >= end) throw IOException("Truncated narration")
            val byte = bytes[at++].toInt()
            raw = raw or ((byte and 0x7f).toLong() shl shift)
            if (byte and 0x80 == 0) break
            shift += 7
            if (shift > 63) throw IOException("Malformed number")
        }
        return (raw ushr 1) xor -(raw and 1)
    }

    private fun int() = Math.toIntExact(number())

    /** A count of things each written in at least one byte. */
    private fun count() = int().also { if (it !in 0..end - at) throw IOException("Malformed count") }

    private fun text(): String {
        val length = count()
        return bytes.decodeToString(at, at + length).also { at += length }
    }

    private fun shared(): String? = when (val index = int()) {
        0 -> null
        1 -> text().also { shared += it }
        else -> shared[index - 2]
    }

    private fun double(): Double {
        if (end - at < 8) throw IOException("Truncated narration")
        var bits = 0L
        for (i in 0 until 8) bits = bits or ((bytes[at++].toLong() and 0xff) shl (8 * i))
        return Double.fromBits(bits)
    }

    private fun clip(): OverlayClip {
        val path = requireNotNull(shared())
        val from = clipEnd + number()
        clipEnd = from + number()
        if (from < 0 || clipEnd <= from) throw IOException("Malformed clip")
        return OverlayClip(path, from, clipEnd)
    }

    fun narration(edition: String, spine: List<String>): CompiledNarration {
        if (number() != MAGIC || number() != VERSION || text() != edition) throw IOException("Another narration")
        val digest = text()
        val partial = number() == 1L
        var finish = 0L
        val cues = List(count()) { index ->
            val occurrence = index + int()
            val target = if (number() == 1L) OverlayTarget(requireNotNull(shared()), shared()) else null
            val clip = clip()
            val begin = finish + number()
            finish = begin + number()
            OverlayCue(occurrence, target, clip, begin, finish)
        }
        val sources = List(count()) { clip() }
        val tracks = AudioTracks(List(count()) { number() }, number())
        if (sources.size != tracks.starts.size) throw IOException("Malformed tracks")
        val chapters = List(count()) { number() }
        finish = 0L
        val passages = List(count()) {
            val href = requireNotNull(shared())
            val quote = text()
            val start = int()
            val begin = finish + number()
            finish = begin + number()
            val progression = double()
            val fragment = shared()
            var offset = start
            var time = begin
            val words = List(count()) {
                val wordStart = offset + int()
                offset = wordStart + int()
                val wordBegin = time + number()
                time = wordBegin + number()
                AudioWord(wordStart, offset, wordBegin, time, shared(), if (number() == 1L) double() else null)
            }
            AudioPassage(href, quote, start, start + quote.length, begin, finish, progression, words, fragment)
        }
        if (at != end) throw IOException("Trailing bytes")
        return CompiledNarration(OverlaySchedule(cues, sources, tracks, chapters), Timeline.overlay(passages, spine), partial, digest)
    }
}
