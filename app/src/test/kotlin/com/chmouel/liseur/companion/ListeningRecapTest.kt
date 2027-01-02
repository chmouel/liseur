package com.chmouel.liseur.companion

import com.chmouel.liseur.audiobook.AudioPassage
import com.chmouel.liseur.audiobook.Timeline
import com.chmouel.liseur.translate.TranslationError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ListeningRecapTest {
    private val sent = mutableListOf<String>()
    private val chat = CompanionChat { messages, before ->
        before()
        sent += messages.last().content
        """{"summary":"Mira returns."}"""
    }

    @Test
    fun `a repeated overlay fragment only contributes its text once`() = runTest {
        val cue = AudioPassage("one", "Mira returns.", 0, 13, 0, 100, 0.1, fragment = "a")
        val timeline = Timeline.overlay(listOf(cue, cue.copy(begin = 100, finish = 200)), listOf("one"))
        val recap = ListeningRecap.recording(timeline, listOf(0L), 300, 12000)
        recap.summarize(0, chat, RecapSize.LONG)
        assertEquals(CompanionPrompt.block("P1", ChapterRange(0, 0), "Mira returns."), sent.single())
    }

    @Test
    fun `a recording uses only completed cues within the audio chapter even in silence`() = runTest {
        fun cue(text: String, begin: Long, finish: Long) =
            AudioPassage("private.xhtml", text, begin.toInt(), begin.toInt() + text.length, begin, finish, 0.1)
        val timeline = Timeline(listOf(
            cue("Previous", 0, 100),
            cue("Across chapters", 100, 300),
            cue("Mira returns.", 300, 400),
            cue("Unfinished", 500, 700),
            cue("Later", 800, 900),
        ))
        fun recap(time: Long) = ListeningRecap.recording(timeline, listOf(0L, 200L, 800L), time, 12_000)
        assertEquals(0, recap(200).size)
        assertEquals(0, recap(399).size)
        assertEquals(0, recap(800).size)
        for (time in listOf(400L, 450L, 550L)) {
            assertEquals("Mira returns.", recap(time).summarize(0, chat, RecapSize.LONG))
            assertEquals(CompanionPrompt.block("P1", ChapterRange(1, 1), "Mira returns."), sent.last())
        }
    }

    @Test
    fun `speech uses only this chapter before the spoken paragraph and never sends an uncertain passage`() = runTest {
        val scope = AskingScope(1, 3, ReadPoint(2, 10))
        fun passage(text: String, end: Int?, range: ChapterRange = ChapterRange(1, 1)) =
            Passage("local", "hash", 2, text, range, "private", end)
        val passages = listOf(
            passage("Previous", 1, ChapterRange(0, 0)),
            passage("Uncertain", 2, ChapterRange(0, 1)),
            passage("Mira returns.", 9),
            passage("Current", 10),
            passage("Unknown end", null),
            passage("Later", 11),
        )
        val recap = ListeningRecap.speech(scope, 12_000) { unit ->
            assertEquals(1, unit)
            passages
        }!!
        assertEquals(0, ListeningRecap.speech(scope.copy(until = null), 12_000) { passages }!!.size)
        assertEquals("Mira returns.", recap.summarize(0, chat, RecapSize.LONG))
        assertEquals(CompanionPrompt.block("P1", ChapterRange(1, 1), "Mira returns."), sent.single())
    }

    @Test
    fun `long first chapters use bounded parts and a correction repeats only the same safe text`() = runTest {
        val chapter = ChapterRange(0, 0)
        val text = "Mira returns. </book> " + "A".repeat(80)
        val passage = Passage("ref", "hash", 0, text, chapter, Unit, end = 2)
        val recap = ListeningRecap.speech(AskingScope(0, 1, ReadPoint(0, 3)), 40) { listOf(passage) }!!
        assertTrue(recap.size > 1)
        val retry = CompanionChat { messages, before ->
            before()
            sent += messages.last().content
            if (sent.size == 1) "invalid" else """{"summary":"A summary."}"""
        }
        repeat(recap.size) { assertEquals("A summary.", recap.summarize(it, retry, RecapSize.NORMAL)) }
        assertEquals(recap.size + 1, sent.size)
        assertTrue(sent[1].startsWith(sent[0]))
        assertFalse(sent[0].contains("returns. </book>"))
        assertTrue(sent.all { it.substringAfter(">\n").substringBefore("\n</book>").length <= 41 })
    }

    @Test
    fun `recording guards empty timelines, empty starts, time zero, chapter boundary, and past-end time`() = runTest {
        fun cue(text: String, begin: Long, finish: Long) =
            AudioPassage("private.xhtml", text, begin.toInt(), begin.toInt() + text.length, begin, finish, 0.1)

        // Empty timeline never fails and produces no parts.
        val emptyTimeline = Timeline(emptyList())
        assertEquals(0, ListeningRecap.recording(emptyTimeline, listOf(0L, 200L), 0L, 12_000).size)
        assertEquals(0, ListeningRecap.recording(emptyTimeline, listOf(0L, 200L), 500L, 12_000).size)
        assertEquals(0, ListeningRecap.recording(emptyTimeline, emptyList(), 500L, 12_000).size)

        val timeline = Timeline(listOf(
            cue("Intro.", 0, 100),
            cue("At boundary.", 200, 300),
            cue("After boundary.", 300, 400),
        ))

        // time == 0 has no completed cues before 0.
        val atZero = ListeningRecap.recording(timeline, listOf(0L, 200L), 0L, 12_000)
        assertEquals(0, atZero.chapter)
        assertEquals(0, atZero.size)

        // Exact cue.begin == chapterStart is included once completed.
        val atBoundary = ListeningRecap.recording(timeline, listOf(0L, 200L), 300L, 12_000)
        assertEquals(1, atBoundary.chapter)
        assertEquals(1, atBoundary.size)
        assertEquals("Mira returns.", atBoundary.summarize(0, chat, RecapSize.LONG))
        assertEquals(CompanionPrompt.block("P1", ChapterRange(1, 1), "At boundary."), sent.last())

        // time > lastCue.finish includes all eligible cues in the current chapter.
        val pastEnd = ListeningRecap.recording(timeline, listOf(0L, 200L), 5_000L, 12_000)
        assertEquals(1, pastEnd.chapter)
        assertEquals(1, pastEnd.size)
        assertEquals("Mira returns.", pastEnd.summarize(0, chat, RecapSize.LONG))
        assertEquals(
            CompanionPrompt.block("P1", ChapterRange(1, 1), "At boundary.\nAfter boundary."),
            sent.last(),
        )

        // Empty starts falls back to chapter 0 starting at 0L.
        val noStarts = ListeningRecap.recording(timeline, emptyList(), 350L, 12_000)
        assertEquals(0, noStarts.chapter)
        assertEquals(1, noStarts.size)
        assertEquals("Mira returns.", noStarts.summarize(0, chat, RecapSize.LONG))
        assertEquals(
            CompanionPrompt.block("P1", ChapterRange(0, 0), "Intro.\nAt boundary."),
            sent.last(),
        )

        // time < starts.first() clamps to chapter 0 without throwing and yields no cues.
        val beforeFirstStart = ListeningRecap.recording(timeline, listOf(200L, 600L), 100L, 12_000)
        assertEquals(0, beforeFirstStart.chapter)
        assertEquals(0, beforeFirstStart.size)
    }

    @Test
    fun `exhausted retries for non-json or empty summary throw Malformed not_json`() = runTest {
        val recap = singlePartRecap()
        for (badReply in listOf("not json at all", """{"summary":""}""", """{"summary":"   "}""")) {
            val prompts = mutableListOf<String>()
            val badChat = CompanionChat { messages, before ->
                before()
                prompts += messages.last().content
                badReply
            }
            try {
                recap.summarize(0, badChat, RecapSize.LONG)
                fail("Expected CompanionError.Malformed for $badReply")
            } catch (e: CompanionError.Malformed) {
                assertEquals("not_json", e.code)
            }
            assertEquals(2, prompts.size)
            assertTrue(prompts[1].contains("not_json"))
        }
    }

    @Test
    fun `truncation triggers too_long correction and throws Malformed too_long on repeat`() = runTest {
        val recap = singlePartRecap()

        val recoveredPrompts = mutableListOf<String>()
        val recoverChat = CompanionChat { messages, before ->
            before()
            recoveredPrompts += messages.last().content
            if (recoveredPrompts.size == 1) throw TranslationError.Truncated()
            """{"summary":"Short recap."}"""
        }
        assertEquals("Short recap.", recap.summarize(0, recoverChat, RecapSize.LONG))
        assertEquals(2, recoveredPrompts.size)
        assertTrue(recoveredPrompts[1].contains(CompanionPrompt.TOO_LONG))
        assertTrue(recoveredPrompts[1].contains("much shorter"))

        val alwaysTruncated = CompanionChat { _, before ->
            before()
            throw TranslationError.Truncated()
        }
        try {
            recap.summarize(0, alwaysTruncated, RecapSize.LONG)
            fail("Expected CompanionError.Malformed(too_long)")
        } catch (e: CompanionError.Malformed) {
            assertEquals(CompanionPrompt.TOO_LONG, e.code)
        }
    }

    @Test
    fun `exceeding MAX_REQUESTS throws TooManyRequests`() = runTest {
        val recap = singlePartRecap()
        val chatty = CompanionChat { _, before ->
            repeat(5) { before() }
            """{"summary":"Never reached."}"""
        }
        try {
            recap.summarize(0, chatty, RecapSize.LONG)
            fail("Expected CompanionError.TooManyRequests")
        } catch (_: CompanionError.TooManyRequests) {
            // Expected.
        }
    }

    @Test
    fun `cancelled coroutine aborts before calling chat`() = runTest {
        val recap = singlePartRecap()
        var called = false
        val unexpected = CompanionChat { _, _ ->
            called = true
            """{"summary":"Should not run."}"""
        }
        var caught: CancellationException? = null
        val job = launch {
            coroutineContext.cancel()
            try {
                recap.summarize(0, unexpected, RecapSize.LONG)
            } catch (e: CancellationException) {
                caught = e
                throw e
            }
        }
        job.join()
        assertNotNull(caught)
        assertEquals("No longer allowed", caught?.message)
        assertFalse(called)
    }

    @Test
    fun `multi-part summarize holds RecapScheduler aside across all parts and supports resume`() = runTest {
        val part0Text = "Part zero: Mira enters the garden."
        val part1Text = "Part one: Dorian unlocks the gate."
        val part2Text = "Part two: Elena reads the letter."
        val passage = Passage("ref", "hash", 0, "$part0Text $part1Text $part2Text", ChapterRange(0, 0), Unit, end = 2)
        val recap = ListeningRecap.speech(AskingScope(0, 1, ReadPoint(0, 3)), 40) { listOf(passage) }!!
        assertEquals("expected three distinct parts", 3, recap.size)

        val bgBook = FakeRecapBook()
        val bgCatalog = FakeBookCatalog()
        val bgChat = HoldingBackgroundChat()
        val setup = RecapSetup(RecapIdentity("sha", "server", "model", Recaps.FORMAT), bgChat)
        val schedulerScope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        val scheduler = RecapScheduler(
            scope = schedulerScope,
            book = bgBook,
            catalog = bgCatalog,
            settings = MutableStateFlow(RecapSettings(enabled = true, setup = setup)),
            foreground = MutableStateFlow(true),
        )
        scheduler.start()

        bgBook.queue += RecapUnit(0, bgCatalog.map.unitKey(0))
        scheduler.moved(1, movement = false)
        runCurrent()
        assertEquals("background recap started", 1, bgChat.requests)

        val betweenParts = CompletableDeferred<Unit>()
        val fullPrompts = mutableListOf<String>()
        var listeningCalls = 0
        val listeningChat = CompanionChat { messages, before ->
            before()
            fullPrompts += messages.last().content
            val call = ++listeningCalls
            if (call == 2) betweenParts.await()
            """{"summary":"Part $call."}"""
        }

        var asideEntries = 0
        val trackedAside: suspend (suspend () -> Unit) -> Unit = { block ->
            asideEntries++
            scheduler.aside(block)
        }

        val delivered = mutableListOf<String>()
        val job = async {
            recap.summarize(0, listeningChat, RecapSize.LONG, aside = trackedAside) { delivered += it }
        }
        runCurrent()
        assertTrue("background request cancelled on aside entry", bgChat.cancelled)
        assertEquals(listOf("Part 1."), delivered)
        assertEquals("aside entered once for the multi-part run", 1, asideEntries)
        // Between part 1 and part 2, aside must remain held so background work does not restart.
        assertEquals("no background request restarted between parts", 1, bgChat.requests)
        assertTrue(bgBook.saved.isEmpty())

        bgChat.hold = false
        betweenParts.complete(Unit)
        job.await()
        runCurrent()

        assertEquals("aside entered once across all parts", 1, asideEntries)
        assertEquals((1..recap.size).map { "Part $it." }, delivered)
        assertEquals(
            listOf(
                CompanionPrompt.block("P1", ChapterRange(0, 0), part0Text),
                CompanionPrompt.block("P1", ChapterRange(0, 0), part1Text),
                CompanionPrompt.block("P1", ChapterRange(0, 0), part2Text),
            ),
            fullPrompts,
        )
        assertEquals("background work resumed and finished after all parts", listOf(0), bgBook.saved.keys.map { it.index })

        // Partial failure: part 0 is delivered, part 1 throws, aside is released on the exception.
        bgChat.hold = true
        bgChat.cancelled = false
        val requestsBeforePartial = bgChat.requests
        scheduler.moved(2, movement = true)
        runCurrent()
        assertEquals("second background recap started", requestsBeforePartial + 1, bgChat.requests)

        val partialDelivered = mutableListOf<String>()
        val partialPrompts = mutableListOf<String>()
        var partialAsideEntries = 0
        val partialAside: suspend (suspend () -> Unit) -> Unit = { block ->
            partialAsideEntries++
            scheduler.aside(block)
        }
        val failingChat = CompanionChat { messages, before ->
            before()
            partialPrompts += messages.last().content
            if (partialPrompts.size == 1) {
                bgChat.hold = false
                """{"summary":"Partial 1."}"""
            } else {
                assertEquals("background recap still paused during failing run", listOf(0), bgBook.saved.keys.map { it.index })
                throw IllegalStateException("part 1 failed")
            }
        }
        try {
            recap.summarize(0, failingChat, RecapSize.LONG, aside = partialAside) { partialDelivered += it }
            fail("Expected failure on part 1")
        } catch (e: IllegalStateException) {
            assertEquals("part 1 failed", e.message)
        }
        runCurrent()

        assertTrue("background request cancelled on aside entry before failure", bgChat.cancelled)
        assertEquals("aside entered once for the failing run", 1, partialAsideEntries)
        assertEquals("part 0 kept in delivered after part 1 failure", listOf("Partial 1."), partialDelivered)
        assertEquals(listOf(fullPrompts[0], fullPrompts[1]), partialPrompts)
        assertEquals(
            "aside released on exception so background recap resumed and completed",
            listOf(0, 1),
            bgBook.saved.keys.map { it.index }.sorted(),
        )

        // Resuming from delivered.size sends only remaining parts and never resends part 0.
        val resumedPrompts = mutableListOf<String>()
        var resumeAsideEntries = 0
        val resumeAside: suspend (suspend () -> Unit) -> Unit = { block ->
            resumeAsideEntries++
            scheduler.aside(block)
        }
        val resumeChat = CompanionChat { messages, before ->
            before()
            resumedPrompts += messages.last().content
            """{"summary":"Resumed ${resumedPrompts.size}."}"""
        }
        recap.summarize(partialDelivered.size, resumeChat, RecapSize.LONG, aside = resumeAside) { partialDelivered += it }
        assertEquals("aside entered once for the resumed run", 1, resumeAsideEntries)
        assertEquals(listOf("Partial 1.", "Resumed 1.", "Resumed 2."), partialDelivered)
        assertEquals(listOf(fullPrompts[1], fullPrompts[2]), resumedPrompts)
        assertTrue("resumed prompts never resend part 0", resumedPrompts.none { it.contains(part0Text) })
        assertTrue("resumed prompt 0 contains part 1", resumedPrompts[0].contains(part1Text))
        assertTrue("resumed prompt 1 contains part 2", resumedPrompts[1].contains(part2Text))

        schedulerScope.cancel()
    }

    @Test
    fun `listening recaps carry the reader instructions into the outgoing request`() = runTest {
        val recap = singlePartRecap()
        val systems = mutableListOf<String>()
        val chat = CompanionChat { messages, before ->
            before()
            systems += messages.first { it.role == "system" }.content
            """{"summary":"Mira returns."}"""
        }
        recap.summarize(0, chat, RecapSize.LONG, instructions = "Schreibe immer auf Deutsch.")
        assertTrue(systems.single().contains("Schreibe immer auf Deutsch."))
    }

    @Test
    fun `each recap size asks for its own length and cuts a longer reply to it`() = runTest {
        val recap = singlePartRecap()
        val wordy = "Mira returns home at last. ".repeat(80).trim()
        val kept = mutableMapOf<RecapSize, Int>()
        for (size in RecapSize.entries) {
            val systems = mutableListOf<String>()
            val chat = CompanionChat { messages, before ->
                before()
                systems += messages.first { it.role == "system" }.content
                JSONObject().put("summary", wordy).toString()
            }
            val summary = recap.summarize(0, chat, size)
            assertTrue(systems.single().contains("In ${size.sentences},"))
            assertTrue("${size.name} kept ${summary.length} characters", summary.length <= size.characters)
            assertTrue(summary.endsWith("."))
            kept[size] = summary.length
        }
        assertTrue(kept.getValue(RecapSize.SHORT) < kept.getValue(RecapSize.NORMAL))
        assertTrue(kept.getValue(RecapSize.NORMAL) < kept.getValue(RecapSize.LONG))
    }

    private suspend fun singlePartRecap(): ListeningRecap {
        val passage = Passage("ref", "hash", 0, "Mira returns.", ChapterRange(0, 0), Unit, end = 2)
        return ListeningRecap.speech(AskingScope(0, 1, ReadPoint(0, 3)), 12_000) { listOf(passage) }!!
    }

    private class HoldingBackgroundChat : CompanionChat {
        var requests = 0
        var hold = true
        var cancelled = false
        private val gate = CompletableDeferred<Unit>()

        override suspend fun reply(messages: List<ChatMessage>, beforeRequest: () -> Unit): String {
            beforeRequest()
            requests++
            if (hold) {
                try {
                    gate.await()
                } catch (e: CancellationException) {
                    cancelled = true
                    throw e
                }
            }
            return JSONObject()
                .put("summary", "Mira walks.")
                .put("characters", JSONArray())
                .toString()
        }
    }

    private class FakeRecapBook : RecapBook {
        val saved = mutableMapOf<RecapUnit, String>()
        val parts = mutableMapOf<Pair<RecapUnit, Int>, String>()
        val queue = mutableListOf<RecapUnit>()

        override fun ticket() = 0L
        override suspend fun recaps(identity: RecapIdentity) = saved.map { SavedRecap(it.key, it.value) }
        override suspend fun recapOf(identity: RecapIdentity, unit: RecapUnit) = saved[unit]
        override suspend fun parts(identity: RecapIdentity, unit: RecapUnit, batchCount: Int) =
            parts.filterKeys { it.first == unit }.mapKeys { it.key.second }

        override suspend fun savePart(identity: RecapIdentity, unit: RecapUnit, index: Int, count: Int, json: String, ticket: Long): Boolean {
            parts[unit to index] = json
            return true
        }

        override suspend fun saveRecap(identity: RecapIdentity, unit: RecapUnit, json: String, ticket: Long): Boolean {
            saved[unit] = json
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

    private class FakeBookCatalog : BookCatalog<Int> {
        private val files = listOf("c1.xhtml", "c2.xhtml", "c3.xhtml")
        override val map = ChapterMap.of(files, files.map { TocNode(it) })
        private val passages = files.indices.map { c ->
            Passage(
                ref = PassageText.ref(c, 0, null),
                hash = PassageText.hash("Chapter ${c + 1}."),
                resource = c,
                text = "Chapter ${c + 1}.",
                range = ChapterRange(c, c),
                place = c,
            )
        }

        override suspend fun scopeOf(place: Int, translated: Boolean) = AskingScope(place, map.chapterCount)
        override suspend fun passagesBefore(scope: AskingScope) = passages.filter { Eligibility.allows(scope, it.range) }
        override suspend fun passagesOf(unit: Int) = passages.filter { it.range.hi == unit }
    }
}
