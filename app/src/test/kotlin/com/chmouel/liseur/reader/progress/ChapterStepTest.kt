package com.chmouel.liseur.reader.progress

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChapterStepTest {

    private val chapters = listOf(
        BookChapter("One", 3, 10),
        BookChapter("Two", 11, 20),
        BookChapter("Three", 21, 30),
    )

    @Test
    fun `next goes to the start of the following chapter`() {
        assertEquals(11, chapterStep(chapters, 5, forward = true))
        assertEquals(21, chapterStep(chapters, 11, forward = true))
        // Before the first named chapter, on a cover, next is chapter one.
        assertEquals(3, chapterStep(chapters, 1, forward = true))
        assertNull(chapterStep(chapters, 25, forward = true))
    }

    @Test
    fun `back restarts the chapter, then goes to the one before`() {
        assertEquals(11, chapterStep(chapters, 15, forward = false))
        assertEquals(3, chapterStep(chapters, 11, forward = false))
        assertEquals(3, chapterStep(chapters, 4, forward = false))
        assertNull(chapterStep(chapters, 3, forward = false))
        assertNull(chapterStep(chapters, 1, forward = false))
    }

    @Test
    fun `a book naming no chapter has nowhere to step`() {
        assertNull(chapterStep(emptyList(), 5, forward = true))
        assertNull(chapterStep(emptyList(), 5, forward = false))
    }

    @Test
    fun `only named chapters are stops`() {
        val positions = BookPositions(
            locators = emptyList(),
            chapters = listOf(BookChapter(null, 1, 2), BookChapter(" ", 3, 4), BookChapter("Real", 5, 9)),
            chapterIndexByResource = emptyMap(),
        )
        assertEquals(listOf("Real"), positions.namedChapters.map { it.title })
    }

    @Test
    fun `chapter numbers count named chapters only`() {
        assertEquals(2, chapterNumberAt(chapters, 15))
        assertNull(chapterNumberAt(chapters, 1))
    }

    @Test
    fun `quick taps count from where the last step was going`() {
        val pending = PendingChapterStep(patienceMillis = 2_000)
        // Page 15 of chapter two, Previous twice before the first jump lands.
        val first = chapterStep(chapters, pending.baseline(15, now = 0), forward = false)!!
        pending.sent(15, first, now = 0)
        assertEquals(11, first)
        val second = chapterStep(chapters, pending.baseline(15, now = 100), forward = false)!!
        pending.sent(15, second, now = 100)
        assertEquals(3, second)
        // Once the reader reports the place, that is what counts.
        assertEquals(3, pending.baseline(3, now = 200))
        // A jump that never arrived is given up on.
        pending.sent(3, 11, now = 300)
        assertEquals(3, pending.baseline(3, now = 2_400))
    }

    @Test
    fun `a step that landed is forgotten once the reader is reported there`() {
        val pending = PendingChapterStep()
        pending.sent(15, 21, now = 0)
        pending.reported(21)
        // "Back to page 15", then Next again: it counts from 15, not 21.
        assertEquals(15, pending.baseline(15, now = 500))
    }
}
