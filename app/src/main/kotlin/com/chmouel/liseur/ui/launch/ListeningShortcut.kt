package com.chmouel.liseur.ui.launch

import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.util.Log
import com.chmouel.liseur.AppContainer
import com.chmouel.liseur.LiseurApplication
import com.chmouel.liseur.R
import com.chmouel.liseur.audiobook.AudioStorage.ActiveRecording
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.db.ReadingProgress
import com.chmouel.liseur.domain.isNextUp
import com.chmouel.liseur.domain.readingStatusFor
import com.chmouel.liseur.readaloud.PausedReadAloud
import com.chmouel.liseur.ui.widget.WidgetLaunchActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

private const val LISTENING_ID = "resume_listening"

data class ListeningBook(val book: Book, val resume: Boolean)

internal data class ListeningTarget(
    val live: String?,
    val paused: PausedReadAloud?,
    val recording: ActiveRecording?,
) {
    val bookId = live ?: paused?.bookId ?: recording?.bookId

    fun eligible(book: Book?, progress: ReadingProgress?): Book? {
        if (book == null || book.url != bookId || book.hidden || book.archived || book.openableUrl == null) return null
        if (live != null) return book
        if (book.finished) return null
        return when {
            paused != null -> book.takeIf {
                progress?.positionRevision == paused.revision && progress.locatorJson == paused.positionJson
            }
            recording != null -> book.takeIf { progress?.positionRevision == recording.revision }
            else -> null
        }
    }
}

/** Resolve again on tap: even a pinned copy must never start an unrelated book. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun AppContainer.listeningBook(): Flow<ListeningBook?> {
    return combine(listeningBookId, pausedListening.record, audioStorage.activeRecording, ::ListeningTarget)
        .flatMapLatest { target ->
            val id = target.bookId ?: return@flatMapLatest flowOf(null)
            combine(database.bookDao().observeByUrl(id), database.readingProgressDao().observe(id), target::eligible)
        }.distinctUntilChanged().flatMapLatest { exact ->
            if (exact != null) flowOf(ListeningBook(exact, resume = true))
            else database.currentListeningBook(audioStorage::markerTime, audioStorage::checkpointBooks)
        }.flowOn(Dispatchers.IO)
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun LiseurDatabase.currentListeningBook(
    markerTime: (String) -> Long?,
    checkpointBooks: () -> Set<String>,
): Flow<ListeningBook?> =
    combine(bookDao().observeRecentBooks(), readingProgressDao().observeProgressions()) { books, progressions ->
        val statusByUrl = progressions.associateBy { it.bookUrl }
        val checkpoints = checkpointBooks()
        books.asSequence()
            // Most recently played book that can still continue, not just the newest book.
            .mapNotNull { book ->
                val playedAt = markerTime(book.url) ?: (book.url in checkpoints).takeIf { it }?.let { 0L }
                playedAt?.let { book to it }
            }
            .filter { (book, _) -> !book.finished && book.openableUrl != null }
            // Stable sort: books with unknown playback time keep the library's recency order.
            .sortedByDescending { it.second }
            .firstNotNullOfOrNull { (book, _) ->
                val progress = statusByUrl[book.url]
                val status = progress?.let { readingStatusFor(it.totalProgression, it.override, it.partialCoverage) }
                if (status == null || status.isNextUp()) ListeningBook(book, resume = false) else null
            }
    }.distinctUntilChanged()

internal suspend fun LiseurApplication.updateListeningShortcut() {
    val manager = getSystemService(ShortcutManager::class.java) ?: return
    val availability = container.listeningBook().map { it != null }.distinctUntilChanged()
        .catch { Log.w("launcher-shortcut", "Could not read listening state", it) }
    availability.collect { available ->
        try {
            if (!available) {
                manager.removeDynamicShortcuts(listOf(LISTENING_ID))
            } else {
                val shortcut = ShortcutInfo.Builder(this, LISTENING_ID)
                    .setShortLabel(getString(R.string.read_aloud_resume_listening))
                    .setIcon(Icon.createWithResource(this, R.drawable.ic_shortcut_listen))
                    .setIntent(Intent(this, WidgetLaunchActivity::class.java).setAction(LaunchTarget.LISTEN.action))
                    .build()
                manager.addDynamicShortcuts(listOf(shortcut))
            }
        } catch (error: RuntimeException) {
            Log.w("launcher-shortcut", "Could not update listening shortcut", error)
        }
    }
}
