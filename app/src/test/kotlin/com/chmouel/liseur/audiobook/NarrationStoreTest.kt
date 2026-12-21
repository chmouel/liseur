package com.chmouel.liseur.audiobook

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NarrationStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val spine = listOf("OEBPS/one.xhtml", "OEBPS/two.xhtml")

    private fun narration(): CompiledNarration {
        val cues = listOf(
            OverlayCue(0, OverlayTarget("OEBPS/one.xhtml", "w1"), OverlayClip("OEBPS/audio/one.mp3", 0, 400_000), 0, 400),
            OverlayCue(1, OverlayTarget("OEBPS/one.xhtml", null), OverlayClip("OEBPS/audio/one.mp3", 400_000, 900_000), 400, 900),
            OverlayCue(0, null, OverlayClip("OEBPS/audio/two.mp3", 5_000_000, 5_250_000), 900, 1_150),
        )
        val sources = listOf(OverlayClip("OEBPS/audio/one.mp3", 0, 900_000), OverlayClip("OEBPS/audio/two.mp3", 5_000_000, 5_250_000))
        val passages = listOf(
            AudioPassage(
                "OEBPS/one.xhtml", "Call me Ishmael.", 10, 26, 0, 900, 0.25,
                listOf(AudioWord(10, 14, 0, 400, "w1", 0.2), AudioWord(15, 17, 400, 900)), "p1",
            ),
            AudioPassage("OEBPS/two.xhtml", "Café — déjà vu", 0, 14, 900, 1_150, 1.0),
        )
        val schedule = OverlaySchedule(cues, sources, AudioTracks(listOf(0L, 900L), 1_150), listOf(0L, 900L))
        return CompiledNarration(schedule, Timeline.overlay(passages, spine), true)
    }

    @Test fun aNarrationReadsBackAsWritten() {
        val store = NarrationStore(folder.root)
        val written = narration()
        store.write("edition", written)
        val read = requireNotNull(store.read("edition", spine))
        assertEquals(written.schedule.cues, read.schedule.cues)
        assertEquals(written.schedule.sources, read.schedule.sources)
        assertEquals(written.schedule.tracks.starts, read.schedule.tracks.starts)
        assertEquals(written.schedule.tracks.duration, read.schedule.tracks.duration)
        assertEquals(written.schedule.chapters, read.schedule.chapters)
        assertEquals(written.timeline.passages, read.timeline.passages)
        assertTrue(read.timeline.embedded && read.partial)
        assertEquals(written.digest, read.digest)
        assertNull(store.read("other", spine))
    }

    @Test fun anUnreadableCopyIsDropped() {
        val store = NarrationStore(folder.root)
        val file = File(folder.root, "edition.narration")
        fun damaged(change: (ByteArray) -> ByteArray): Boolean {
            store.write("edition", narration())
            file.writeBytes(change(file.readBytes()))
            return store.read("edition", spine) == null && !file.exists()
        }
        assertTrue(damaged { it.copyOf(it.size - 3) })
        assertTrue(damaged { bytes -> bytes.also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() } })
        store.write("edition", narration())
        file.copyTo(File(folder.root, "other.narration"))
        assertNull(store.read("other", spine))
    }

    @Test fun aNarrationLargerThanTheBudgetIsNotKept() {
        NarrationStore(folder.root, budget = 64).write("edition", narration())
        assertNull(NarrationStore(folder.root).read("edition", spine))
    }

    @Test fun theLeastRecentlyUsedCopyGoesFirst() {
        NarrationStore(folder.root).write("probe", narration())
        val probe = File(folder.root, "probe.narration")
        val store = NarrationStore(folder.root, budget = probe.length() * 2)
        probe.delete()
        store.write("a", narration())
        File(folder.root, "a.narration").setLastModified(1_000)
        store.write("b", narration())
        File(folder.root, "b.narration").setLastModified(2_000)
        assertNotNull(store.read("a", spine))
        store.write("c", narration())
        assertNull(store.read("b", spine))
        assertNotNull(store.read("a", spine))
        assertNotNull(store.read("c", spine))
    }
}
