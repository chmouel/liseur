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
            { true },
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
        assertEquals(16000L, schedule.tracks.duration)
        val (index, time) = schedule.tracks.position(5000)
        assertEquals(21000L, schedule.sources[index].fromUs / 1000 + time)
        assertEquals(listOf(0L, 4000L, 14000L), schedule.chapters)
    }

    @Test fun writtenClipEndsNeedNoLengthProbe() = runBlocking {
        val probed = mutableListOf<String>()
        val xml = "<body>" + par("b#x", """clipBegin="2s" clipEnd="40s"""") +
            par("b#y", """clipBegin="40s"""").replace("shared.mp3", "open.mp3") +
            par("b#z", """clipEnd="9s"""").replace("shared.mp3", "gone.mp3") + "</body>"
        val schedule = requireNotNull(compileOverlays(
            mapOf("b" to "mo/a"),
            { xml.toByteArray() },
            { it != "mo/gone.mp3" },
            { probed += it; error("unreadable") },
        ))
        assertEquals(listOf("mo/open.mp3"), probed)
        assertEquals(listOf(OverlayClip("mo/shared.mp3", 2_000_000, 40_000_000)), schedule.sources)
        assertEquals(38000L, schedule.tracks.duration)
    }

    @Test fun shortPausesInOneFilePlayThrough() {
        val schedule = compile(
            par("b#x", """clipBegin="0s" clipEnd="1s"""") +
                par("b#y", """clipBegin="1.2s" clipEnd="2s"""") +
                par("b#z", """clipBegin="3s" clipEnd="4s""""),
        )
        assertEquals(
            listOf(OverlayClip("mo/shared.mp3", 0, 2_000_000), OverlayClip("mo/shared.mp3", 3_000_000, 4_000_000)),
            schedule.sources,
        )
        assertEquals(listOf(0L, 2000L), schedule.tracks.starts)
        assertEquals(3000L, schedule.tracks.duration)
        assertEquals(listOf(0L to 1200L, 1200L to 2000L, 2000L to 3000L), schedule.cues.map { it.begin to it.finish })
    }

    @Test fun sharedOverlayAndCoalescedAudioRetainChapters() {
        val schedule = compile(
            par("un%20é#x", """clipEnd="01.0009s"""") +
                "<seq>" + par("b#x", """clipBegin="1000.9ms"""") + "</seq><par><text src='b'/></par>",
        )
        assertEquals(1, schedule.sources.size)
        assertEquals(26000L, schedule.tracks.duration)
        assertEquals(listOf(0L, 1000L), schedule.chapters)
    }

    @Test fun transientProbeFailureChangesCheckpointAndBookmarkIdentity() = runBlocking {
        val xml = ("<body>" + par("b#one", "").replace("shared.mp3", "a.mp3") +
            par("b#two", "") + "</body>").toByteArray()
        suspend fun key(firstDuration: Long): String {
            val schedule = requireNotNull(compileOverlays(mapOf("b" to "mo/a"), { xml }, { true }, {
                if (it == "mo/a.mp3") {
                    if (firstDuration == 0L) error("unavailable")
                    firstDuration
                } else 1_000_000L
            }))
            return overlayKey("book", "edition", overlayDigest(schedule.cues))
        }
        assertNotEquals(key(0), key(1000000))
        assertNotEquals(key(1000000), key(2000000))
        assertEquals(key(1000000), key(1000000))
    }

    @Test fun referencesResolveAsWholeUris() = runBlocking {
        val targets = listOf("b#lt-w1", "b#a%20b", "b#a b", "b#caf%C3%A9", "b#café", "b#", "b#%20", "b#a#b", "b&#9;#x")
        val xml = "<body>" + targets.joinToString("") { par(it, """clipEnd="1s"""") } + "</body>"
        val schedule = requireNotNull(compileOverlays(mapOf("b" to "mo/a"), { xml.toByteArray() }, { true }, { 0L }))
        assertEquals(
            listOf("lt-w1", "a b", "a b", "café", "café", null, null, null, null),
            schedule.cues.map { it.target?.fragment },
        )
        assertEquals(listOf("b", "b", "b", "b", "b", "b", "b", null, null), schedule.cues.map { it.target?.path })
    }

    @Test fun overlaysParseAsXmlStreams() = runBlocking {
        suspend fun cues(xml: String) = compileOverlays(mapOf("b" to "mo/a"), { xml.toByteArray() }, { true }, { 0L })
            ?.cues.orEmpty()
        suspend fun fragments(xml: String) = cues(xml).map { it.target?.fragment }
        val pars = par("b#one", """clipEnd="1s"""") + par("b#two", """clipBegin="1s" clipEnd="2s"""")
        val doctype = """<?xml version="1.0"?><!DOCTYPE smil PUBLIC "-//W3C//DTD SMIL 3.0 Language//EN" """ +
            """"http://www.w3.org/2008/SMIL30/SMIL30Language.dtd">"""
        assertEquals(listOf("one", "two"), fragments("$doctype<smil><body><seq>$pars</seq></body></smil>"))
        val prefixed = pars.replace("<par>", "<s:par>").replace("</par>", "</s:par>")
            .replace("<text ", "<s:text ").replace("<audio ", "<s:audio ")
        val other = par("b#three", """clipBegin="2s" clipEnd="3s"""")
        assertEquals(listOf("one", "two"),
            fragments("""<s:smil xmlns:s="http://www.w3.org/ns/SMIL"><s:body>$prefixed</s:body><s:body>$other</s:body></s:smil>"""))
        assertEquals(listOf("one", "two"), fragments("<body>$pars<par><text src=\"../b#three\"/><audio src=\"shared.mp3\""))
        // A par precedes the pars nested in it and keeps only its own first text and audio.
        val nested = """<body><par><seq><text src="../b#inner"/></seq><text src="../b#one"/>""" +
            par("b#two", """clipBegin="1s" clipEnd="2s"""") +
            """<text src="../b#late"/><audio src="shared.mp3" clipEnd="1s"/><audio src="shared.mp3" clipEnd="3s"/></par></body>"""
        assertEquals(listOf("one" to 1_000_000L, "two" to 2_000_000L),
            cues(nested).map { it.target?.fragment to it.clip.untilUs })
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
            { true },
            { probes++; if (it != "mo/shared.mp3") error("broken"); 1000000L },
        ))
        assertEquals(2, probes)
        assertEquals(3, schedule.cues.size)
        assertEquals(listOf(0L), schedule.chapters)
    }
}
