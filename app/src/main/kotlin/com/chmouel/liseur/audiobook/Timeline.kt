package com.chmouel.liseur.audiobook

import com.chmouel.liseur.reader.ResourceAddress

data class AudioWord(val start: Int, val end: Int, val begin: Long, val finish: Long)

data class AudioPassage(
    val href: String,
    val quote: String,
    val start: Int,
    val end: Int,
    val begin: Long,
    val finish: Long,
    val progression: Double,
    val words: List<AudioWord> = emptyList(),
) {
    val path = requireNotNull(ResourceAddress.canonicalPath(href))

    init {
        require(start >= 0 && end > start && end - start == quote.length && progression in 0.0..1.0)
        require(begin >= 0 && finish > begin)
        var offset = start
        var time = begin
        for (word in words) {
            require(word.start >= offset && word.end in (word.start + 1)..end)
            require(word.begin >= time && word.finish in (word.begin + 1)..finish)
            offset = word.end
            time = word.finish
        }
    }

    fun wordAt(ms: Long): AudioWord? = words.getOrNull(words.floor(ms) { it.begin })?.takeIf { ms < it.finish }
}

private fun <T> List<T>.floor(value: Long, key: (T) -> Long): Int {
    val found = binarySearch { key(it).compareTo(value) }
    return if (found >= 0) found else -found - 2
}

data class AudioTarget(val time: Long, val nextOnly: Boolean = false)

class Timeline(val passages: List<AudioPassage>) {
    private val chapters = passages.groupBy { it.path }

    init {
        var previous: AudioPassage? = null
        val seen = mutableSetOf<String>()
        for (cue in passages) {
            val prior = previous
            require(prior == null || prior.finish <= cue.begin)
            if (prior?.path == cue.path) require(prior.end <= cue.start) else require(seen.add(cue.path))
            previous = cue
        }
    }

    fun at(ms: Long): AudioPassage? = passages.getOrNull(passages.floor(ms) { it.begin })?.takeIf { ms < it.finish }

    fun adjacent(ms: Long, forward: Boolean): Long? {
        val i = passages.floor(ms) { it.begin }
        val cue = passages.getOrNull(i)
        val index = when {
            forward -> i + 1
            cue == null || ms >= cue.finish -> i
            else -> i - 1
        }
        return passages.getOrNull(index)?.begin
    }

    fun nextBoundary(ms: Long): Long? {
        val i = passages.floor(ms) { it.begin }
        val cue = passages.getOrNull(i)
        if (cue == null || ms >= cue.finish) return passages.getOrNull(i + 1)?.begin
        val word = cue.words.floor(ms) { it.begin }
        return cue.words.getOrNull(word)?.finish?.takeIf { it > ms } ?: cue.words.getOrNull(word + 1)?.begin ?: cue.finish
    }

    fun target(href: String, start: Int, lastVisible: Int): AudioTarget? {
        val chapter = chapters[ResourceAddress.canonicalPath(href)] ?: return null
        val i = chapter.floor(start.toLong()) { it.start.toLong() }
        val cue = chapter.getOrNull(i)
        if (cue != null && start < cue.end) {
            val word = cue.words.firstOrNull { start in it.start until it.end }
            return AudioTarget(word?.begin ?: cue.begin)
        }
        val next = chapter.getOrNull(i + 1) ?: return null
        return AudioTarget(next.begin, next.start > lastVisible)
    }
}

class AudioTracks(val starts: List<Long>, val duration: Long) {
    init {
        require(starts.firstOrNull() == 0L && starts.last() < duration)
        require(starts.zipWithNext().all { (a, b) -> b > a })
    }

    fun position(ms: Long): Pair<Int, Long> {
        val time = ms.coerceIn(0, duration)
        val index = starts.floor(time) { it }
        return index to time - starts[index]
    }

    fun absolute(index: Int, local: Long): Long =
        (starts[index] + local).coerceIn(starts[index], starts.getOrNull(index + 1) ?: duration)
}
