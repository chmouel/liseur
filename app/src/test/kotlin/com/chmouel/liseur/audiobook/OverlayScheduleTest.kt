package com.chmouel.liseur.audiobook

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OverlayScheduleTest {
    private fun par(target: String, times: String) =
        """<par><text src="../$target"/><audio src="shared.mp3" $times/></par>"""

    private fun compile(content: String): OverlaySchedule = runBlocking {
        var reads = 0
        val schedule = compileOverlays(
            mapOf("un é" to "mo/a", "b" to "mo/a"),
            { reads++; "<body><seq>$content</seq></body>".toByteArray() },
            { 26_000_000L },
        )
        assertEquals(1, reads)
        requireNotNull(schedule)
    }

    @Test fun skippedAndReusedIntervals() {
        val schedule = compile(
            par("un%20é#x", """clipBegin="10s" clipEnd="14s"""") +
                par("b#x", """clipBegin="00:20" clipEnd="30s"""") +
                par("un%20é#x", """clipBegin="10s" clipEnd="12s""""),
        )
        assertEquals(12000L, schedule.tracks.duration)
        val (index, time) = schedule.tracks.position(5000)
        assertEquals(21000L, schedule.sources[index].fromUs / 1000 + time)
        assertEquals(listOf(0L, 4000L, 10000L), schedule.chapters)
        assertFalse(schedule.partial)
    }

    @Test fun sharedOverlayAndCoalescedAudioRetainChapters() {
        val schedule = compile(
            par("un%20é#x", """clipEnd="01.0009s"""") +
                "<seq>" + par("b#x", """clipBegin="1000.9ms"""") + "</seq><par><text src='b'/></par>",
        )
        assertEquals(1, schedule.sources.size)
        assertEquals(26000L, schedule.tracks.duration)
        assertEquals(listOf(0L, 1000L), schedule.chapters)
        assertTrue(schedule.partial)
    }

    @Test fun transientProbeFailureChangesCheckpointAndBookmarkIdentity() = runBlocking {
        val xml = ("<body>" + par("b#one", "").replace("shared.mp3", "a.mp3") +
            par("b#two", "") + "</body>").toByteArray()
        suspend fun key(firstDuration: Long): String {
            val schedule = requireNotNull(compileOverlays(mapOf("b" to "mo/a"), { xml }, {
                if (it == "mo/a.mp3") {
                    if (firstDuration == 0L) error("unavailable")
                    firstDuration
                } else 1_000_000L
            }))
            return overlayKey("book", "edition", schedule.cues)
        }
        assertNotEquals(key(0), key(1000000))
        assertNotEquals(key(1000000), key(2000000))
        assertEquals(key(1000000), key(1000000))
    }

    @Test fun clocks() {
        assertEquals(3600000000L, overlayTimeUs("1h"))
        assertEquals(24500000L, overlayTimeUs("0:00:24.500"))
        assertEquals(30000000L, overlayTimeUs("0.5min"))
        assertThrows(IllegalArgumentException::class.java) { overlayTimeUs("01:70") }
    }

    @Test fun brokenEntriesPreservePlayableIntervals() = runBlocking {
        var probes = 0
        val good = par("b#x", "")
        val bad = listOf("missing", "missing", "#foo", "https://example.org/a", "../../outside")
            .joinToString("") { good.replace("shared.mp3", it) }
        val xml = "<body>" + good + par("unknown", "") + bad + par("b#x", "clipEnd='0.0001'") + good + "</body>"
        val schedule = requireNotNull(compileOverlays(
            mapOf("a" to "missing", "b" to "mo/a", "c" to null),
            { if (it == "missing") error("broken"); xml.toByteArray() },
            { probes++; if (it != "mo/shared.mp3") error("broken"); 1000000L },
        ))
        assertTrue(schedule.partial)
        assertEquals(2, probes)
        assertEquals(3, schedule.cues.size)
        assertEquals(listOf(0L), schedule.chapters)
    }
}
