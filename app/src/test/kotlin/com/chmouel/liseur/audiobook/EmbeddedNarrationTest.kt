package com.chmouel.liseur.audiobook

import com.chmouel.liseur.data.db.Book
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EmbeddedNarrationTest {
    @Test fun localEditionSurvivesCatalogueChanges() {
        val book = Book(1, "file:///test.epub", "Book", null, null, null, 0, null)
        assertEquals(book.audioEdition(), book.copy(sizeBytes = 10, linkGeneration = 2).audioEdition())
        assertNotEquals(book.audioEdition(), book.copy(fileModifiedAt = 3).audioEdition())
        assertNotEquals(overlayKey(book.url, "a", ""), overlayKey(book.url, "b", ""))
    }

    @Test fun batchedDigestHashesEveryFieldInOrder() {
        val cues = List(5_000) { i ->
            val target = if (i % 9 == 0) null else OverlayTarget("text/$i.html", if (i == 7) "x".repeat(70_000) else "w$i")
            OverlayCue(i, target, OverlayClip("audio/$i.mp3", i * 10L, i * 10L + 5), 0, 0)
        }
        val expected = MessageDigest.getInstance("SHA-256")
        for (cue in cues) {
            for (field in listOf(cue.clip.path, "${cue.clip.fromUs}", "${cue.clip.untilUs}",
                cue.target?.path.orEmpty(), cue.target?.fragment.orEmpty())) {
                expected.update(field.toByteArray())
                expected.update(0)
            }
        }
        assertEquals(expected.digest().toHexString(), overlayDigest(cues))
    }

    @Test fun anEditionCompilesOnceUntilAnotherReplacesIt() = runBlocking {
        val narrations = CompiledNarrations()
        var compiles = 0
        suspend fun of(edition: String) = narrations.of(edition) {
            compiles++
            CompiledNarration(OverlaySchedule(emptyList(), emptyList(), AudioTracks(listOf(0L), 1_000), emptyList()), Timeline(emptyList()), false)
        }
        val first = of("a")
        assertSame(first, of("a"))
        assertEquals(1, compiles)
        of("b")
        assertNotSame(first, of("a"))
        assertEquals(3, compiles)
    }

    @Test fun partialNarrationCountsOnlyTheNarratedSpan() = runBlocking {
        val sentence = "Call me Ishmael. Some years ago, never mind how long precisely."
        val pages = mapOf("cover" to "Cover", "one" to sentence, "part" to "Part two", "two" to sentence,
            "three" to sentence, "about" to sentence.repeat(9))
        fun cue(path: String, id: String?) = OverlayCue(0, OverlayTarget(path, id), OverlayClip("audio", 0, 100000), 0, 100)
        suspend fun partial(vararg cues: OverlayCue) = overlayPassages(
            pages.mapValues { (path, _) -> "$path.smil".takeIf { cues.any { it.target?.path == path } } },
            cues.toList(), Locale.ROOT, { it },
        ) { """<html><body><p id="p">${pages.getValue(it)}</p></body></html>""".toByteArray() }.second
        assertFalse(partial(cue("one", "p"), cue("two", "p"), cue("three", "p")))
        assertTrue(partial(cue("one", "p"), cue("three", "p")))
        assertFalse(partial(cue("one", "p"), cue("two", null), cue("three", "p")))
    }
}
