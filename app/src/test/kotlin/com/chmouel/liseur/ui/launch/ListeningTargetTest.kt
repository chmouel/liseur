package com.chmouel.liseur.ui.launch

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.audiobook.AudioStorage.ActiveRecording
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.db.ReadingProgress
import com.chmouel.liseur.data.db.recordLocal
import com.chmouel.liseur.readaloud.PausedReadAloud
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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

    @Test fun movingThePageInvalidatesExactResume() {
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

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class CurrentListeningBookTest {
    @Test fun historyFollowsTheCurrentBookAcrossPageTurnsAndBookSwitches() = runTest {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LiseurDatabase::class.java).build()
        try {
            val book = Book(0, "story", "Story", null, null, null, 0, 100)
            val target = db.currentListeningBook({ if (it == book.url) 0L else null }, { emptySet() })
            db.bookDao().upsert(book)
            assertEquals(book.url, target.first()?.book?.url)
            db.readingProgressDao().recordLocal(book.url, "later", 0.6, null, null, 200)
            val moved = target.first()
            assertEquals(book.url, moved?.book?.url)
            assertEquals(false, moved?.resume)
            db.bookDao().upsert(book.copy(url = "unheard", lastOpenedAt = 300))
            // An unheard book on top does not hide the listened-to one below it.
            assertEquals(book.url, target.first()?.book?.url)
            assertEquals(false, target.first()?.resume)
            db.readingProgressDao().recordLocal(book.url, "back", 0.7, null, null, 400)
            assertEquals(book.url, target.first()?.book?.url)
            db.readingProgressDao().recordLocal(book.url, "end", 1.0, null, null, 500)
            assertNull(target.first())
        } finally {
            db.close()
        }
    }

    @Test fun aPausedNewerBookDoesNotHideAnOlderListenedBook() = runTest {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LiseurDatabase::class.java).build()
        try {
            val story = Book(0, "story", "Story", null, null, null, 0, 100)
            val paused = Book(0, "paused", "Paused", null, null, null, 0, 200)
            val target = db.currentListeningBook({ if (it == story.url || it == paused.url) 0L else null }, { emptySet() })
            db.bookDao().upsert(story)
            db.bookDao().upsert(paused)
            db.readingProgressDao().recordLocal(story.url, "later", 0.6, null, null, 100)
            db.readingProgressDao().recordLocal(paused.url, "later", 0.4, null, null, 200)
            db.readingProgressDao().setFinishedOverride(paused.url, com.chmouel.liseur.domain.FinishedOverride.PAUSED.ordinal, "paused", 0.4, 300)
            assertEquals(story.url, target.first()?.book?.url)
        } finally {
            db.close()
        }
    }

    @Test fun theMostRecentlyPlayedBookWins() = runTest {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LiseurDatabase::class.java).build()
        try {
            val old = Book(0, "old", "Old", null, null, null, 0, 300)
            val played = Book(0, "played", "Played", null, null, null, 0, 100)
            val listenedAt = mapOf(old.url to 100L, played.url to 200L)
            val target = db.currentListeningBook({ listenedAt[it] }, { emptySet() })
            db.bookDao().upsert(old)
            db.bookDao().upsert(played)
            db.readingProgressDao().recordLocal(old.url, "later", 0.5, null, null, 300)
            db.readingProgressDao().recordLocal(played.url, "later", 0.5, null, null, 100)
            // "old" was opened more recently, but "played" was listened to more recently.
            assertEquals(played.url, target.first()?.book?.url)
        } finally {
            db.close()
        }
    }
}
