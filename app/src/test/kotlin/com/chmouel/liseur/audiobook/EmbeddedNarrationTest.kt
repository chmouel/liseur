package com.chmouel.liseur.audiobook

import com.chmouel.liseur.data.db.Book
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EmbeddedNarrationTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun narration() = CompiledNarration(
        OverlaySchedule(emptyList(), listOf(OverlayClip("audio.mp3", 0, 1_000_000)), AudioTracks(listOf(0L), 1_000), emptyList()),
        Timeline.overlay(emptyList(), emptyList()), false,
    )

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

    @Test fun anEditionCompilesOnceThenComesFromMemoryOrDisk() = runBlocking {
        val narrations = CompiledNarrations(NarrationStore(folder.root))
        var compiles = 0
        var announced = 0
        suspend fun of(edition: String, cache: CompiledNarrations = narrations) =
            cache.of(edition, emptyList(), { announced++ }) { compiles++; narration() }
        val first = of("a")
        assertSame(first, of("a"))
        assertEquals(1 to 1, compiles to announced)
        of("b")
        assertNotSame(first, of("a"))
        // A restart finds both editions on disk.
        of("b", CompiledNarrations(NarrationStore(folder.root)))
        assertEquals(2 to 4, compiles to announced)
    }

    @Test fun aFailedCompileLeavesNothingCompiled() = runBlocking {
        val narrations = CompiledNarrations(NarrationStore(folder.root))
        val failure = runCatching { narrations.of("a", emptyList(), {}) { throw IOException("broken") } }
        assertTrue(failure.exceptionOrNull() is IOException)
        var compiles = 0
        narrations.of("a", emptyList(), {}) { compiles++; narration() }
        assertEquals(1, compiles)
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
