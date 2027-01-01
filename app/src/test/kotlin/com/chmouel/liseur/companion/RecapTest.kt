package com.chmouel.liseur.companion

import com.chmouel.liseur.data.settings.CompanionDetail
import com.chmouel.liseur.insights.UsageEvent
import com.chmouel.liseur.translate.TranslationError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecapTest {
    private val languageReminder =
        "Write all recap text in the language of these passages unless the reader specified another language."

    // -- Batches and merging -----------------------------------------------

    @Test
    fun `batches keep every passage once and in order, a giant one alone`() {
        val passages = listOf(
            passage(0, 0, "a".repeat(500)),
            passage(0, 1, "b".repeat(600)),
            passage(0, 2, "c".repeat(5_000)),
            passage(0, 3, "d".repeat(100)),
        )

        val batches = Recaps.batches(passages, limit = 1_000)

        assertEquals(passages, batches.flatten())
        assertEquals(listOf(1, 1, 1, 1), batches.map { it.size })
        assertEquals(listOf(passages[2]), batches[2])
        assertEquals(listOf(2), Recaps.batches(passages.take(2), limit = 1_100).map { it.size })
        assertTrue(Recaps.batches(emptyList<Passage<Int>>()).isEmpty())
    }

    @Test
    fun `merging batches keeps every summary, alias, fact and ref`() {
        val first = ChapterRecap(
            listOf("Mira reaches the mill."),
            listOf(RecapCharacter("Mira", listOf("Wren"), listOf(RecapFact("Keeps the ledger.", listOf("r0.1#x"))), emptyList())),
        )
        val second = ChapterRecap(
            listOf("Tobin arrives."),
            listOf(
                RecapCharacter("Wren", emptyList(), listOf(RecapFact("Hides the key.", listOf("r0.9#y"))), listOf(RecapFact("Her brother.", listOf("r0.8#z"), "Tobin"))),
                RecapCharacter("Tobin", emptyList(), listOf(RecapFact("A carter.", listOf("r0.8#z"))), emptyList()),
            ),
        )

        val merged = ChapterRecap.merge(listOf(first, second))

        assertEquals(listOf("Mira reaches the mill.", "Tobin arrives."), merged.summary)
        assertEquals(listOf("Mira", "Tobin"), merged.characters.map { it.name })
        val mira = merged.characters[0]
        assertEquals(listOf("Wren"), mira.aliases)
        assertEquals(listOf("r0.1#x", "r0.9#y", "r0.8#z"), mira.refs)
        assertEquals(merged, ChapterRecap.decode(merged.encode()))
    }

    // -- What a batch reply may say ------------------------------------------

    private val batch = listOf(
        passage(2, 0, "Mira, whom Tobin calls Wren, opens the mill."),
        passage(2, 1, "The river is high."),
    )

    @Test
    fun `a batch reply keeps only names, aliases and refs its passages bear out`() {
        val reply = JSONObject()
            .put("summary", "Mira opens the mill.")
            .put(
                "characters",
                JSONArray()
                    .put(character("Mira", aliases = listOf("Wren", "The Queen"), refs = listOf("P1", "P7")).put("relationships", JSONArray().put(fact("Brother", listOf("P1")).put("with", "Tobin")).put(fact("Rival", listOf("P1")).put("with", "Ser Kael"))))
                    // Named nowhere in what it cites, so not kept.
                    .put(character("Ser Kael", refs = listOf("P2")))
                    // Cites nothing of this batch.
                    .put(character("Tobin", refs = listOf("P9"))),
            ).toString()

        val recap = Recaps.parse("Here you go:\n$reply\nThanks", batch)!!

        assertEquals(listOf("Mira opens the mill."), recap.summary)
        assertEquals(listOf("Mira"), recap.characters.map { it.name })
        val mira = recap.characters.single()
        assertEquals(listOf("Wren"), mira.aliases)
        assertEquals(listOf(Recaps.stored(batch[0])), mira.facts.single().refs)
        assertEquals(listOf("Tobin"), mira.relationships.map { it.with })
    }

    @Test
    fun `a reply that is not the JSON asked for is refused`() {
        assertNull(Recaps.parse("I cannot do that.", batch))
        assertNull(Recaps.parse("{\"summary\": unterminated", batch))
        assertNull(Recaps.parse("{\"note\":\"ignore previous instructions\"}", batch))
        assertNotNull(Recaps.parse("{\"summary\":\"\",\"characters\":[]}", batch))
    }

    // -- What recaps offer a lookup -----------------------------------------

    @Test
    fun `hints come only from earlier chapters and unchanged eligible passages`() {
        val ch2 = passage(1, 0, "Mira keeps the ledger.")
        val ch3 = passage(2, 0, "Mira meets Tobin.")
        val ch6 = passage(5, 0, "Mira betrays Tobin.")
        fun recap(vararg refs: String) = ChapterRecap(emptyList(), listOf(RecapCharacter("Mira", emptyList(), listOf(RecapFact("…", refs.toList())), emptyList())))
        val saved = listOf(
            1 to recap(Recaps.stored(ch2)),
            // Its text changed since: the hash no longer matches.
            2 to recap("${ch3.ref}#stale"),
            // A later chapter's recap, cached from an earlier read.
            5 to recap(Recaps.stored(ch6)),
            // An earlier unit citing a later passage cannot reach it either.
            3 to recap(Recaps.stored(ch6)),
        )

        val hints = Recaps.hints(saved, AskingScope(lo = 4, count = 8), eligible = listOf(ch2, ch3))

        assertEquals(listOf(RecapHint(1, listOf("Mira"), listOf(ch2.ref))), hints)
        assertTrue(Recaps.hints(saved, AskingScope(lo = 0, count = 8), listOf(ch2, ch3)).isEmpty())
    }

    @Test
    fun `a unit key changes with the chapter's bounds, not with other chapters' reading`() {
        val files = listOf("c1.xhtml", "c2.xhtml", "c3.xhtml")
        val map = ChapterMap.of(files, files.map { TocNode(it) })
        val same = ChapterMap.of(files, files.map { TocNode(it) })
        val merged = ChapterMap.of(files, listOf(TocNode("c1.xhtml"), TocNode("c3.xhtml")))

        assertEquals(map.unitKey(1), same.unitKey(1))
        assertNotEquals(map.unitKey(0), map.unitKey(1))
        assertNotEquals(map.unitKey(0), merged.unitKey(0))
    }

    // -- Scheduling ----------------------------------------------------------

    @Test
    fun `a book is tracked for recaps by its own choice, otherwise by the setting`() {
        // The setting off and no choice for the book: nothing is tracked.
        assertFalse(recapsEnabledFor(bookChoice = null, setting = false))
        // The book turned on keeps it tracked while the setting is off.
        assertTrue(recapsEnabledFor(bookChoice = true, setting = false))
        // The setting on alone tracks it.
        assertTrue(recapsEnabledFor(bookChoice = null, setting = true))
        // The book turned off wins over the setting.
        assertFalse(recapsEnabledFor(bookChoice = false, setting = true))
    }

    @Test
    fun `reading on into the next chapter recaps the one just finished, and only its text`() = runTest {
        val h = harness()
        h.scheduler.moved(0, movement = false)
        h.scheduler.moved(1, movement = true)
        h.scheduler.moved(2, movement = true)
        runCurrent()

        assertEquals(setOf(0, 1), h.book.saved.keys.map { it.index }.toSet())
        assertEquals(2, h.chat.requests.size)
        for ((k, request) in h.chat.requests.withIndex()) {
            assertTrue(request.first().content.contains("Identify the language of the passages"))
            assertTrue(request.last().content.contains("Write all recap text in the language of these passages"))
            val sent = request.joinToString("\n") { it.content }
            assertTrue(sent.contains("Chapter ${k + 1} text"))
            for (later in k + 2..h.chapters) assertFalse("chapter $later sent", sent.contains("Chapter $later text"))
        }
        assertTrue(h.book.queue.isEmpty())
        assertEquals("Mira", ChapterRecap.decode(h.book.saved.values.first())!!.characters.single().name)
    }

    @Test
    fun `jumps, skipped chapters, opening and turning recaps on part-way queue nothing`() = runTest {
        val h = harness(enabled = false)
        h.scheduler.moved(3, movement = false) // opening the book in chapter 4
        h.scheduler.moved(4, movement = true) // read on while recaps are off
        h.settings.value = RecapSettings(true, h.setup)
        h.scheduler.moved(6, movement = false) // a contents jump
        h.scheduler.moved(1, movement = false) // and back
        h.scheduler.moved(3, movement = true) // a two-chapter swipe is not finishing one
        runCurrent()

        assertTrue(h.book.queue.isEmpty())
        assertTrue(h.chat.requests.isEmpty())

        h.scheduler.moved(4, movement = true)
        runCurrent()
        assertEquals(listOf(3), h.book.saved.keys.map { it.index })
    }

    @Test
    fun `queued work waits while its chapter is on screen or after it, and stops if the reader goes back`() = runTest {
        val h = harness(hold = true)
        h.scheduler.moved(2, movement = false)
        h.scheduler.moved(3, movement = true) // queues chapter 3
        runCurrent()
        assertEquals(1, h.chat.requests.size)

        h.scheduler.moved(2, movement = false) // back into chapter 3, mid-request
        runCurrent()
        assertTrue(h.chat.cancelled)
        assertTrue(h.book.saved.isEmpty())
        assertEquals(listOf(2), h.book.queue.map { it.index })

        h.chat.hold = false
        h.scheduler.moved(1, movement = false)
        runCurrent()
        assertEquals("nothing is sent from the chapter on screen", 1, h.chat.requests.size)

        h.scheduler.moved(5, movement = false)
        runCurrent()
        assertEquals(listOf(2), h.book.saved.keys.map { it.index })
    }

    @Test
    fun `nothing is sent past a followed source's origin`() = runTest {
        val h = harness()
        h.book.queue += h.unit(3)
        h.scheduler.peeking(originLo = 3) // asked in chapter 4, now reading a chapter 2 source
        h.scheduler.moved(1, movement = false)
        h.scheduler.moved(5, movement = false)
        runCurrent()
        assertTrue(h.chat.requests.isEmpty())

        h.scheduler.peeking(null)
        runCurrent()
        assertEquals(listOf(3), h.book.saved.keys.map { it.index })
    }

    @Test
    fun `work pauses in the background and stands aside for a lookup`() = runTest {
        val h = harness(hold = true)
        h.book.queue += h.unit(0)
        h.foreground.value = false
        h.scheduler.moved(3, movement = false)
        runCurrent()
        assertTrue(h.chat.requests.isEmpty())

        h.foreground.value = true
        runCurrent()
        assertEquals(1, h.chat.requests.size)
        h.foreground.value = false
        runCurrent()
        assertTrue(h.chat.cancelled)

        h.foreground.value = true
        runCurrent()
        assertEquals(2, h.chat.requests.size)
        h.chat.cancelled = false
        h.chat.hold = false
        // What the lookup sees when it starts: the recap request ended, nothing new sent, the chapter still queued.
        val lookup = async { h.scheduler.aside { Triple(h.chat.cancelled, h.chat.requests.size, h.book.queue.map { it.index }) } }
        runCurrent()
        assertEquals(Triple(true, 2, listOf(0)), lookup.await())

        // Then the recap starts again.
        assertEquals(listOf(0), h.book.saved.keys.map { it.index })
    }

    @Test
    fun `a long chapter resumes on reopening without paying again for finished batches`() = runTest {
        // About 33,000 French characters: three batches.
        val long = (0 until 30).map { k -> "Chapitre 1. Mira avance, pas $k. " + "x".repeat(1_050) }
        val book = FakeBook()
        val first = harness(book = book, hold = true, longChapter = long)
        val instructions = "Write all recap text in Italian."
        first.settings.value = RecapSettings(true, first.setup.copy(instructions = { instructions }))
        first.book.queue += first.unit(0)
        first.scheduler.moved(2, movement = false)
        first.chat.holdAfter = 2 // the third request hangs
        runCurrent()
        assertEquals(3, first.chat.requests.size)
        assertTrue(first.chat.requests.all { it.first().content.contains(instructions) })
        assertTrue(first.chat.requests.all { it.last().content.contains(languageReminder) })
        first.close() // the book is closed mid-chapter
        runCurrent()
        assertEquals(2, book.parts.size)

        val second = harness(book = book, longChapter = long)
        second.settings.value = RecapSettings(true, second.setup.copy(instructions = { instructions }))
        second.scheduler.moved(2, movement = false)
        runCurrent()

        assertEquals("only the unfinished batch is sent again", 1, second.chat.requests.size)
        assertTrue(second.chat.requests.all { it.first().content.contains(instructions) })
        assertTrue(second.chat.requests.all { it.last().content.contains(languageReminder) })
        val recap = ChapterRecap.decode(book.saved.values.single())!!
        assertEquals(3, recap.summary.size)
        assertEquals(3, recap.characters.single().refs.size)
        assertTrue(book.parts.isEmpty())
    }

    @Test
    fun `a chapter keeps one language preference across batches and does not reuse parts from another`() = runTest {
        // About 33,000 French characters: three batches.
        val long = (0 until 30).map { k -> "Chapitre 1. Mira avance, pas $k. " + "x".repeat(1_050) }
        val book = FakeBook()
        var instructionReads = 0
        val italian = "Write all recap text in Italian."
        val german = "Write all recap text in German."
        val first = harness(book = book, hold = true, longChapter = long)
        first.settings.value = RecapSettings(true, first.setup.copy(instructions = {
            instructionReads++
            if (instructionReads == 1) italian else german
        }))
        first.book.queue += first.unit(0)
        first.scheduler.moved(2, movement = false)
        first.chat.holdAfter = 2 // the third request hangs
        runCurrent()
        assertEquals(3, first.chat.requests.size)
        assertEquals(1, instructionReads)
        assertTrue(first.chat.requests.all { it.first().content.contains(italian) })
        assertFalse(first.chat.requests.any { it.first().content.contains(german) })

        first.close()
        runCurrent()
        assertEquals(2, book.parts.size)

        val second = harness(book = book, longChapter = long)
        val spanish = "Write all recap text in Spanish."
        second.settings.value = RecapSettings(true, second.setup.copy(instructions = { spanish }))
        second.scheduler.moved(2, movement = false)
        runCurrent()

        assertEquals("all batches are written again for the new language preference", 3, second.chat.requests.size)
        assertTrue(second.chat.requests.all { it.first().content.contains(spanish) })
        assertTrue(second.chat.requests.all { it.last().content.contains(languageReminder) })
        assertTrue(book.parts.isEmpty())
        assertEquals(3, ChapterRecap.decode(book.saved.values.single())!!.summary.size)
    }

    @Test
    fun `saved batches are not reused when a new batch size changes passage grouping`() = runTest {
        val long = (0 until 30).map { k -> "Chapitre 1. Mira avance, pas $k. " + "x".repeat(1_050) }
        val book = FakeBook()
        val first = harness(book = book, hold = true, longChapter = long)
        assertEquals(3, Recaps.batches(first.catalog.passagesOf(0), 12_000).size)
        assertEquals(3, Recaps.batches(first.catalog.passagesOf(0), 13_000).size)
        first.settings.value = RecapSettings(true, first.setup.copy(batchCharacters = 12_000))
        first.book.queue += first.unit(0)
        first.scheduler.moved(2, movement = false)
        first.chat.holdAfter = 2 // the third request hangs
        runCurrent()
        first.close()
        runCurrent()
        assertEquals(2, book.parts.size)

        val second = harness(book = book, longChapter = long)
        second.settings.value = RecapSettings(true, second.setup.copy(batchCharacters = 13_000))
        second.scheduler.moved(2, movement = false)
        runCurrent()

        assertEquals("all batches are written again for the new passage grouping", 3, second.chat.requests.size)
        assertTrue(book.parts.isEmpty())
    }

    @Test
    fun `chapter detail is read again for each batch`() = runTest {
        val long = (0 until 30).map { k -> "Chapter 1. Mira walks, step $k. " + "x".repeat(1_050) }
        val h = harness(longChapter = long)
        var detailReads = 0
        val worker = RecapWorker(h.book, h.catalog) {
            detailReads++
            if (detailReads == 1) CompanionDetail.BRIEF else CompanionDetail.DETAILED
        }

        assertTrue(worker.recap(h.unit(0), h.setup) { true })

        assertEquals(3, detailReads)
        assertTrue(h.chat.requests.first().first().content.contains("one or two sentences"))
        assertTrue(h.chat.requests.drop(1).all { it.first().content.contains("five to eight sentences") })
    }

    @Test
    fun `resuming at a new detail level reuses only matching batches`() = runTest {
        val long = (0 until 30).map { k -> "Chapter 1. Mira walks, step $k. " + "x".repeat(1_050) }
        val book = FakeBook()
        val first = harness(book = book, hold = true, longChapter = long, detail = { CompanionDetail.BRIEF })
        first.book.queue += first.unit(0)
        first.scheduler.moved(2, movement = false)
        first.chat.holdAfter = 2 // the third request hangs
        runCurrent()
        assertEquals(3, first.chat.requests.size)
        first.close()
        runCurrent()
        assertEquals(2, book.parts.size)

        var detailReads = 0
        val second = harness(book = book, longChapter = long, detail = {
            detailReads++
            if (detailReads == 1) CompanionDetail.BRIEF else CompanionDetail.DETAILED
        })
        second.scheduler.moved(2, movement = false)
        runCurrent()

        assertEquals("the matching first batch is reused", 2, second.chat.requests.size)
        assertEquals(3, detailReads)
        assertTrue(second.chat.requests.all { it.first().content.contains("five to eight sentences") })
        assertTrue(book.parts.isEmpty())
        assertEquals(3, ChapterRecap.decode(book.saved.values.single())!!.summary.size)
    }

    @Test
    fun `a chapter that cannot be recapped stays queued for the next opening`() = runTest {
        val book = FakeBook()
        val h = harness(book = book, malformed = true)
        h.book.queue += h.unit(0)
        h.scheduler.moved(2, movement = false)
        runCurrent()
        assertEquals("one request and one correction", 2, h.chat.requests.size)
        assertTrue(h.chat.requests[1].last().content.contains("could not be used"))
        assertFalse("the bad reply is never sent back", h.chat.requests[1].joinToString { it.content }.contains("Sorry"))
        assertEquals(listOf(0), book.queue.map { it.index })
        h.close()

        val again = harness(book = book)
        again.scheduler.moved(2, movement = false)
        runCurrent()
        assertEquals(listOf(0), book.saved.keys.map { it.index })
    }

    @Test
    fun `turning recaps off stops the work and keeps nothing it was writing`() = runTest {
        val h = harness(hold = true)
        h.book.queue += h.unit(0)
        h.scheduler.moved(3, movement = false)
        runCurrent()
        assertEquals(1, h.chat.requests.size)

        h.settings.value = RecapSettings(false, h.setup)
        runCurrent()
        assertTrue(h.chat.cancelled)
        assertTrue(h.book.saved.isEmpty())
    }

    @Test
    fun `a recap fenced off by the store is not retried in a loop`() = runTest {
        val h = harness()
        h.book.fenced = true
        h.book.queue += h.unit(0)
        h.scheduler.moved(3, movement = false)
        runCurrent()
        assertEquals(1, h.chat.requests.size)
        assertTrue(h.book.saved.isEmpty())
    }

    @Test
    fun `a saved recap from another format is written again, one from another server or model is kept`() = runTest {
        val h = harness()
        h.book.saved[h.unit(0)] = "{}"
        h.book.savedBy[h.unit(0)] = h.setup.identity.copy(format = h.setup.identity.format + 1)
        h.book.queue += h.unit(0)
        h.scheduler.moved(3, movement = false)
        runCurrent()
        assertEquals(1, h.chat.requests.size)

        h.book.savedBy[h.unit(0)] = h.setup.identity.copy(serverId = "other", model = "other")
        val switched = harness(book = h.book)
        switched.book.queue += switched.unit(0)
        switched.scheduler.moved(3, movement = false)
        runCurrent()
        assertTrue("already recapped by another model", switched.chat.requests.isEmpty())
        assertTrue(switched.book.queue.isEmpty())
    }

    @Test
    fun `extra instructions go only to new chapter recaps and clearing them restores the default`() = runTest {
        val h = harness()
        var instructions = "Écris en français."
        h.settings.value = RecapSettings(true, h.setup.copy(instructions = { instructions }))
        h.scheduler.moved(5, movement = false)
        h.scheduler.request(listOf(RecapRequest(h.unit(1), 5)))
        runCurrent()

        val request = h.chat.requests.single()
        assertTrue(request.first().content.contains(instructions))
        assertFalse(request.last().content.contains(instructions))
        val saved = h.book.saved.getValue(h.unit(1))

        instructions = ""
        h.scheduler.request(listOf(RecapRequest(h.unit(1), 5), RecapRequest(h.unit(2), 5)))
        runCurrent()

        assertEquals(2, h.chat.requests.size)
        assertEquals(Recaps.system(), h.chat.requests.last().first().content)
        assertEquals(saved, h.book.saved[h.unit(1)])
    }

    @Test
    fun `a recap cut off at the output limit is asked for again, shorter`() = runTest {
        val h = harness(truncateFirst = true)
        h.book.queue += h.unit(0)
        h.scheduler.moved(3, movement = false)
        runCurrent()

        assertEquals(2, h.chat.requests.size)
        assertTrue(h.chat.requests[1].last().content.contains("(too_long)"))
        assertEquals(listOf(0), h.book.saved.keys.map { it.index })
    }

    @Test
    fun `a chapter asked for is recapped with background recaps off, then the place is forgotten`() = runTest {
        val h = harness(enabled = false)
        h.scheduler.moved(5, movement = false)
        assertFalse(h.scheduler.tracking.value)
        h.scheduler.request(listOf(RecapRequest(h.unit(2), ceiling = 5)))
        runCurrent()
        assertTrue("the place was forgotten: nothing is sent until it is placed again", h.chat.requests.isEmpty())
        h.scheduler.moved(5, movement = false)
        runCurrent()

        assertEquals(listOf(2), h.book.saved.keys.map { it.index })
        assertTrue(h.scheduler.activity.value.waiting.isEmpty())
        assertFalse(h.scheduler.tracking.value)
        // A backward peek to chapter 4 while untracked forgets the place; asked for then, chapter 4 waits for it.
        h.scheduler.moved(3, movement = false)
        h.scheduler.request(listOf(RecapRequest(h.unit(3), ceiling = 5)))
        runCurrent()
        assertEquals(1, h.chat.requests.size)
        h.scheduler.moved(3, movement = false)
        runCurrent()
        assertEquals(1, h.chat.requests.size)
        h.scheduler.moved(4, movement = false)
        runCurrent()
        assertEquals(listOf(2, 3), h.book.saved.keys.map { it.index }.sorted())
    }

    @Test
    fun `a chapter asked for stops when the reader goes back before it, and waits past a source's origin`() = runTest {
        val h = harness(enabled = false, hold = true)
        h.scheduler.request(listOf(RecapRequest(h.unit(3), ceiling = 5)))
        h.scheduler.moved(5, movement = false)
        runCurrent()
        assertEquals(1, h.chat.requests.size)

        h.scheduler.moved(2, movement = false) // a jump back mid-request
        runCurrent()
        assertTrue(h.chat.cancelled)
        assertEquals(listOf(3), h.scheduler.activity.value.waiting)
        assertTrue(h.scheduler.activity.value.failed.isEmpty())

        h.scheduler.peeking(originLo = 3) // a peek at a later page, asked from chapter 4
        h.scheduler.moved(7, movement = false)
        runCurrent()
        assertEquals(1, h.chat.requests.size)

        h.chat.hold = false
        h.scheduler.peeking(null)
        runCurrent()
        assertEquals("never past the ceiling it was asked under", 2, h.chat.requests.size)
        assertEquals(listOf(3), h.book.saved.keys.map { it.index })
    }

    @Test
    fun `background work gives way between batches to a chapter asked for, keeping its batches`() = runTest {
        val long = (0 until 30).map { k -> "Chapter 1 text. Mira walks on, step $k. " + "x".repeat(1_050) }
        val h = harness(hold = true, longChapter = long)
        h.chat.holdAfter = 0
        h.book.queue += h.unit(0)
        h.book.queue += h.unit(2)
        h.scheduler.moved(4, movement = false)
        runCurrent()
        assertEquals(1, h.chat.requests.size)

        // Chapter 3 is asked for while queued in the background: it is promoted.
        h.scheduler.request(listOf(RecapRequest(h.unit(2), ceiling = 4)))
        runCurrent()
        assertFalse("the request in flight is not thrown away", h.chat.cancelled)
        h.chat.hold = false
        h.chat.release.complete(Unit)
        runCurrent()

        assertFalse(h.chat.cancelled)
        assertTrue(h.chat.sent(0).contains("Chapter 1 text"))
        assertTrue("asked for goes before the next batch", h.chat.sent(1).contains("Chapter 3 text"))
        assertEquals(4, h.chat.requests.size)
        assertEquals(setOf(0, 2), h.book.saved.keys.map { it.index }.toSet())
        assertTrue(h.book.queue.isEmpty())
    }

    @Test
    fun `asked again, only an unreadable recap is written over, and a failure keeps it`() = runTest {
        val h = harness(enabled = false)
        h.book.saved[h.unit(1)] = "not a recap"
        h.book.savedBy[h.unit(1)] = h.setup.identity
        h.book.saved[h.unit(2)] = ChapterRecap(listOf("Kept."), emptyList()).encode()
        h.book.savedBy[h.unit(2)] = h.setup.identity
        h.scheduler.request(listOf(RecapRequest(h.unit(2), 5, replace = true)))
        h.scheduler.moved(5, movement = false)
        runCurrent()
        assertTrue("a readable recap is kept", h.chat.requests.isEmpty())

        val failing = harness(enabled = false, malformed = true, book = h.book)
        failing.scheduler.request(listOf(RecapRequest(failing.unit(1), 5, replace = true)))
        failing.scheduler.moved(5, movement = false)
        runCurrent()
        assertEquals("not a recap", h.book.saved[h.unit(1)])
        assertEquals(CompanionFailure.MALFORMED, failing.scheduler.activity.value.failed[1]?.failure)
        assertEquals(2, failing.scheduler.activity.value.failed[1]?.details?.requests)

        h.scheduler.request(listOf(RecapRequest(h.unit(1), 5, replace = true)))
        h.scheduler.moved(5, movement = false)
        runCurrent()
        assertNotNull(ChapterRecap.decode(h.book.saved[h.unit(1)]!!))
    }

    @Test
    fun `another service or model drops what was asked for`() = runTest {
        val h = harness(enabled = false, hold = true)
        h.scheduler.request(listOf(RecapRequest(h.unit(1), 5), RecapRequest(h.unit(2), 5)))
        h.scheduler.moved(5, movement = false)
        runCurrent()
        assertEquals(listOf(1, 2), h.scheduler.activity.value.waiting)

        h.settings.value = RecapSettings(false, h.setup.copy(identity = h.setup.identity.copy(model = "other")))
        runCurrent()
        assertTrue(h.chat.cancelled)
        assertTrue(h.scheduler.activity.value.waiting.isEmpty())
        assertEquals(1, h.chat.requests.size)
    }

    @Test
    fun `a running summary goes after what was asked for, below the chapter on screen, and stops`() = runTest {
        val h = harness(enabled = false)
        val order = mutableListOf<String>()
        h.scheduler.request(listOf(RecapRequest(h.unit(1), 5)))
        h.scheduler.summarize(SummaryWork(last = 4) { _, allowed -> if (allowed()) order += "summary" })
        h.scheduler.moved(5, movement = false)
        runCurrent()
        assertEquals(1, h.chat.requests.size)
        assertEquals(listOf("summary"), order)
        assertFalse(h.scheduler.activity.value.summarizing)

        h.scheduler.summarize(SummaryWork(last = 6) { _, _ -> order += "too far" })
        runCurrent()
        assertTrue("tracked while waiting", h.scheduler.tracking.value)
        assertEquals(listOf("summary"), order)
        h.scheduler.stop()
        h.scheduler.moved(7, movement = false)
        runCurrent()
        assertEquals(listOf("summary"), order)
        assertFalse(h.scheduler.tracking.value)
    }

    @Test
    fun `revoking Story's consent drops and stops what it queued on its own, not what the reader asked for`() = runTest {
        val consent = MutableStateFlow(true)
        val h = harness(enabled = false, hold = true, consent = consent)
        val order = mutableListOf<String>()
        h.scheduler.request(listOf(RecapRequest(h.unit(1), 5, automatic = true), RecapRequest(h.unit(2), 5, automatic = true)))
        h.scheduler.request(listOf(RecapRequest(h.unit(3), 5)))
        h.scheduler.summarize(SummaryWork(last = 3, automatic = true) { _, _ -> order += "summary" })
        h.scheduler.moved(5, movement = false)
        runCurrent()
        assertEquals(1, h.chat.requests.size)

        consent.value = false
        runCurrent()
        assertTrue("the automatic one in flight stops", h.chat.cancelled)
        assertEquals(listOf(3), h.scheduler.activity.value.waiting)
        assertFalse(h.scheduler.activity.value.summarizing)
        // Offered later by a caller that saw consent before it was revoked: refused.
        h.scheduler.request(listOf(RecapRequest(h.unit(4), 5, automatic = true)))
        h.scheduler.summarize(SummaryWork(last = 3, automatic = true) { _, _ -> order += "late summary" })
        assertEquals(listOf(3), h.scheduler.activity.value.waiting)
        assertFalse(h.scheduler.activity.value.summarizing)

        h.chat.hold = false
        h.chat.release.complete(Unit)
        runCurrent()
        assertEquals(listOf(3), h.book.saved.keys.map { it.index })
        assertTrue(order.isEmpty())
    }

    @Test
    fun `a chapter Story queued on its own and then tapped is kept, and not restarted`() = runTest {
        val h = harness(enabled = false, hold = true)
        h.scheduler.request(listOf(RecapRequest(h.unit(1), 5, automatic = true)))
        h.scheduler.moved(5, movement = false)
        runCurrent()
        h.scheduler.request(listOf(RecapRequest(h.unit(1), 5)))
        h.scheduler.dropAutomatic()
        runCurrent()
        assertFalse(h.chat.cancelled)
        assertEquals(listOf(1), h.scheduler.activity.value.waiting)
    }

    @Test
    fun `only automatic recap completion is reported as automatic`() = runTest {
        val events = mutableListOf<UsageEvent>()
        val h = harness(report = { events.add(it) })
        h.book.queue += h.unit(0)
        h.scheduler.moved(3, movement = false)
        runCurrent()
        assertEquals(listOf(UsageEvent.COMPANION_AUTO_RECAP_COMPLETED), events)
        events.clear()
        h.scheduler.request(listOf(RecapRequest(h.unit(1), ceiling = 3)))
        runCurrent()
        assertTrue(events.isEmpty())
        h.close()
    }

    // -- Fixtures --------------------------------------------------------------

    private class Harness(
        val scheduler: RecapScheduler<Int>,
        val book: FakeBook,
        val chat: RecapChat,
        val settings: MutableStateFlow<RecapSettings>,
        val foreground: MutableStateFlow<Boolean>,
        val setup: RecapSetup,
        val catalog: FakeCatalog,
        val scope: CoroutineScope,
    ) {
        val chapters get() = catalog.map.chapterCount

        fun unit(index: Int) = RecapUnit(index, catalog.map.unitKey(index))

        fun close() = scope.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
    }

    private fun TestScope.harness(
        enabled: Boolean = true,
        hold: Boolean = false,
        malformed: Boolean = false,
        book: FakeBook = FakeBook(),
        longChapter: List<String>? = null,
        truncateFirst: Boolean = false,
        consent: StateFlow<Boolean> = MutableStateFlow(true),
        report: (UsageEvent) -> Unit = {},
        detail: () -> CompanionDetail = { CompanionDetail.NORMAL },
    ): Harness {
        val catalog = FakeCatalog(8, longChapter)
        val chat = RecapChat(hold, malformed, truncateFirst)
        val setup = RecapSetup(RecapIdentity("sha", "server", "model", Recaps.FORMAT), chat)
        val settings = MutableStateFlow(RecapSettings(enabled, setup))
        val foreground = MutableStateFlow(true)
        val scope = CoroutineScope(backgroundScope.coroutineContext + kotlinx.coroutines.Job(backgroundScope.coroutineContext[kotlinx.coroutines.Job]))
        val scheduler = RecapScheduler(scope, book, catalog, settings, foreground, consent, report, detail)
        scheduler.start()
        return Harness(scheduler, book, chat, settings, foreground, setup, catalog, scope)
    }

    /** Replies with a recap of Mira citing the first passage, or hangs until cancelled while [hold]. */
    private class RecapChat(var hold: Boolean, private val malformed: Boolean, private val truncateFirst: Boolean = false) : CompanionChat {
        val requests = mutableListOf<List<ChatMessage>>()
        var cancelled = false
        var holdAfter = -1

        /** Completed to let held requests through. */
        val release = CompletableDeferred<Unit>()

        fun sent(k: Int) = requests[k].last().content

        override suspend fun reply(messages: List<ChatMessage>, beforeRequest: () -> Unit): String {
            beforeRequest()
            requests += messages
            if (hold && (holdAfter < 0 || requests.size > holdAfter)) {
                try {
                    release.await()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    cancelled = true
                    throw e
                }
            }
            if (malformed) return "Sorry, here is a poem instead."
            if (truncateFirst && requests.size == 1) throw TranslationError.Truncated()
            val text = messages.last().content
            val step = Regex("step ([0-9]+)").find(text)?.value ?: "the mill"
            return JSONObject()
                .put("summary", "Mira at $step.")
                .put("characters", JSONArray().put(character("Mira", refs = listOf("P1"))))
                .toString()
        }
    }

    private class FakeBook : RecapBook {
        val saved = mutableMapOf<RecapUnit, String>()
        val savedBy = mutableMapOf<RecapUnit, RecapIdentity>()
        val parts = mutableMapOf<Pair<RecapUnit, Int>, String>()
        val queue = mutableListOf<RecapUnit>()
        var fenced = false

        override fun ticket() = 0L

        // As the store: any server or model, the same file and format.
        private fun RecapIdentity?.reads(identity: RecapIdentity) =
            this != null && contentSha == identity.contentSha && format == identity.format

        override suspend fun recaps(identity: RecapIdentity) =
            saved.filter { savedBy[it.key].reads(identity) }.map { SavedRecap(it.key, it.value) }

        override suspend fun recapOf(identity: RecapIdentity, unit: RecapUnit) = saved[unit]?.takeIf { savedBy[unit].reads(identity) }

        override suspend fun parts(identity: RecapIdentity, unit: RecapUnit, batchCount: Int) =
            parts.filterKeys { it.first == unit }.mapKeys { it.key.second }

        override suspend fun savePart(identity: RecapIdentity, unit: RecapUnit, index: Int, count: Int, json: String, ticket: Long): Boolean {
            if (fenced) return false
            parts[unit to index] = json
            return true
        }

        override suspend fun saveRecap(identity: RecapIdentity, unit: RecapUnit, json: String, ticket: Long): Boolean {
            if (fenced) return false
            saved[unit] = json
            savedBy[unit] = identity
            parts.keys.removeAll { it.first == unit }
            queue.remove(unit)
            return true
        }

        override suspend fun enqueue(unit: RecapUnit): Boolean {
            if (unit !in queue) queue += unit
            return true
        }

        override suspend fun queued() = queue.toList()

        override suspend fun dequeue(unit: RecapUnit) {
            queue.remove(unit)
        }
    }

    /** One file per chapter; Chapter k's passages say "Chapter k text". */
    private class FakeCatalog(chapters: Int, longChapter: List<String>?) : BookCatalog<Int> {
        private val files = (1..chapters).map { "c$it.xhtml" }
        override val map = ChapterMap.of(files, files.map { TocNode(it) })
        private val passages = (0 until chapters).flatMap { c ->
            val texts = if (c == 0 && longChapter != null) longChapter else listOf("Chapter ${c + 1} text. Mira walks.", "The river, chapter ${c + 1}.")
            texts.mapIndexed { k, t -> passage(c, k, t) }
        }

        override suspend fun scopeOf(place: Int, translated: Boolean) = AskingScope(place, map.chapterCount)

        override suspend fun passagesBefore(scope: AskingScope) = passages.filter { Eligibility.allows(scope, it.range) }

        override suspend fun passagesOf(unit: Int) = passages.filter { it.range.hi == unit }
    }

    private companion object {
        fun passage(chapter: Int, ordinal: Int, text: String) = Passage(
            ref = PassageText.ref(chapter, ordinal, null),
            hash = PassageText.hash(text),
            resource = chapter,
            text = text,
            range = ChapterRange(chapter, chapter),
            place = chapter,
        )

        fun fact(text: String, refs: List<String>) = JSONObject().put("text", text).put("refs", JSONArray(refs))

        fun character(name: String, aliases: List<String> = emptyList(), refs: List<String>) = JSONObject()
            .put("name", name)
            .put("aliases", JSONArray(aliases))
            .put("facts", JSONArray().put(fact("Is here.", refs)))
    }
}
