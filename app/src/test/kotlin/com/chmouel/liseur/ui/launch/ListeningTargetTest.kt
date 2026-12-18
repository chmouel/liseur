package com.chmouel.liseur.ui.launch

import com.chmouel.liseur.audiobook.AudioStorage.ActiveRecording
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.db.ReadingProgress
import com.chmouel.liseur.readaloud.PausedReadAloud
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListeningTargetTest {
    private val book = Book(0, "story", "Story", null, null, null, 0, null)
    private val progress = ReadingProgress("story", "page", 0.3, updatedAt = 1, positionRevision = 2)
    private val paused = PausedReadAloud("story", "sentence", "voice", "en", 2, "page")

    @Test fun liveSessionWinsOverOlderCheckpoints() {
        val target = ListeningTarget("live", paused, ActiveRecording("audio", 3))
        val live = book.copy(url = "live")
        assertEquals(live, target.eligible(live, null))
        assertNull(target.eligible(book, progress))
        assertNull(ListeningTarget(null, null, null).bookId)
    }

    @Test fun movingThePageInvalidatesSavedListening() {
        val speech = ListeningTarget(null, paused, null)
        val audio = ListeningTarget(null, null, ActiveRecording("story", 2))
        for (target in listOf(speech, audio)) {
            assertEquals(book, target.eligible(book, progress))
            assertNull(target.eligible(book, progress.copy(positionRevision = 3)))
            assertNull(target.eligible(book.copy(archivedAt = 1), progress))
            assertNull(target.eligible(book.copy(hiddenAt = 1), progress))
            assertNull(target.eligible(book.copy(finishedAt = 1), progress))
            assertNull(target.eligible(book.copy(downloadState = DownloadState.REMOTE), progress))
        }
        assertNull(speech.eligible(book, progress.copy(locatorJson = "elsewhere")))
    }
}
