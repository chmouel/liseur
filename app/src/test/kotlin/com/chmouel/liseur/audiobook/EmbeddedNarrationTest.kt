package com.chmouel.liseur.audiobook

import com.chmouel.liseur.data.db.Book
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class EmbeddedNarrationTest {
    private fun narration() =
        CompiledNarration(OverlaySchedule(emptyList(), emptyList(), AudioTracks(listOf(0L), 1_000), emptyList()), Timeline(emptyList()), false)

    private fun generation(id: Long) = AudioEdition(id, "content://book", null, null)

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
        val narrations = CompiledNarrations { null }
        var compiles = 0
        suspend fun of(edition: String) = narrations.of(generation(1), {}, { edition }) { compiles++; narration() }.second
        val first = of("a")
        assertSame(first, of("a"))
        assertEquals(1, compiles)
        // Another generation of the same bytes keeps the narration and stops compiling it again.
        val started = CompletableDeferred<Unit>()
        var stopped = false
        val same = narrations.of(generation(2), {}, { started.await(); "a" }) {
            started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                stopped = true
            }
        }.second
        assertSame(first, same)
        assertTrue(stopped)
        of("b")
        assertNotSame(first, of("a"))
        assertEquals(3, compiles)
    }

    @Test fun aNewGenerationCompilesWhileItIsIdentified() = runBlocking {
        val narrations = CompiledNarrations { null }
        val compiling = CompletableDeferred<Unit>()
        val compiled = narration()
        val (edition, narration) = withTimeout(5_000) {
            narrations.of(generation(1), {}, { compiling.await(); "a" }) { compiling.complete(Unit); compiled }
        }
        assertEquals("a", edition)
        assertSame(compiled, narration)
    }

    @Test fun announcementsComeFromTheCollectingCoroutine() = runBlocking {
        val narrations = CompiledNarrations { null }
        val states = flow {
            narrations.of(generation(1), { emit("preparing") }, { emit("hashing"); "a" }) { narration() }
            emit("ready")
        }.toList()
        assertEquals(listOf("preparing", "hashing", "ready"), states)
    }

    @Test fun aFailedCompileLeavesNothingCompiled() = runBlocking {
        val narrations = CompiledNarrations { null }
        val failure = runCatching { narrations.of(generation(1), {}, { "a" }) { throw IOException("broken") } }
        assertTrue(failure.exceptionOrNull() is IOException)
        var compiles = 0
        narrations.of(generation(1), {}, { "a" }) { compiles++; narration() }
        assertEquals(1, compiles)
    }

    @Test fun aDocumentIsReadAgainOnlyWhenItsStampChangesOrIsUnknown() = runBlocking {
        var stamp: Any? = 1
        val narrations = CompiledNarrations { stamp }
        var reads = 0
        suspend fun edition(during: () -> Unit = {}) = narrations.edition("content://book") { reads++; during(); "e$reads" }
        assertEquals("e1", edition())
        assertEquals("e1", edition())
        stamp = 2
        assertEquals("e2", edition())
        // A read that raced a write is not kept.
        stamp = 3
        assertEquals("e3", edition { stamp = 4 })
        assertEquals("e4", edition())
        assertEquals("e4", edition())
        stamp = null
        assertEquals("e5", edition())
        assertEquals("e6", edition())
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
