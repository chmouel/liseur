package com.chmouel.liseur.data.library

import android.content.Context
import androidx.work.WorkManager
import com.chmouel.liseur.AppContainer
import com.chmouel.liseur.data.DownloadWork
import com.chmouel.liseur.data.calibre.BookDownloadRepository
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.reader.BookEditions
import com.chmouel.liseur.reader.EditionInventory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal enum class BookCacheItem { Recaps, Pages, Audiobooks, Scans, Editions, Download }

internal data class BookCache(
    val items: Set<BookCacheItem>,
    val editions: EditionInventory?,
    val generation: Long?,
) {
    // Removing the downloaded source also removes every edition based on it.
    fun canClear(selection: Set<BookCacheItem>): Boolean =
        selection.isNotEmpty() && items.containsAll(selection) &&
            (BookCacheItem.Download !in selection || editions == null || BookCacheItem.Editions in selection)
}

internal class BookCaches(private val context: Context, private val app: AppContainer) {
    suspend fun inspect(book: Book, canRemoveCopy: Boolean): BookCache = withContext(Dispatchers.IO) {
        val url = book.url
        val companion = if (app.companionStoreExists()) app.companionStore else null
        val editions = BookEditions.inventory(context, book)
        val items = buildSet {
            if (companion?.hasRecaps(url) == true) add(BookCacheItem.Recaps)
            if (app.hasBookTranslations(url)) add(BookCacheItem.Pages)
            if (app.audioStorage.files.hasBook(url)) add(BookCacheItem.Audiobooks)
            if (companion?.hasIndex(url) == true || app.hasBookQuotes(url)) add(BookCacheItem.Scans)
            if (editions != null) add(BookCacheItem.Editions)
            if (canRemoveCopy && removable(book)) add(BookCacheItem.Download)
        }
        val generation = if (editions == null || !app.savedTranslationsExists()) null
            else app.wholeBookTranslations.records.first().firstOrNull { it.bookUrl == url }?.generation
        BookCache(items, editions, generation)
    }

    private suspend fun removable(book: Book) =
        app.bookDownloads.hasDownloadedFile(book) &&
            (book.remoteUuid != null || (app.librarySync.ownsBook(book) && app.librarySync.canDownloadAgain(book)))

    private suspend fun checkNoActiveTransfers(url: String, download: Boolean, audio: Boolean) {
        val work = WorkManager.getInstance(context)
            .getWorkInfosByTagFlow(BookDownloadRepository.BOOK_TAG_PREFIX + url)
            .first()
        check(work.none { info ->
            val clearingTransfer = if (DownloadWork.from(info.tags)?.audio != null) audio else download
            clearingTransfer && !info.state.isFinished
        })
    }

    private suspend fun checkNoActiveEditionWork(edition: BookEditions) {
        val work = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWorkFlow(edition.workName)
            .first()
        check(work.none { !it.state.isFinished })
    }

    suspend fun clear(book: Book, cache: BookCache, selection: Set<BookCacheItem>) = withContext(Dispatchers.IO) {
        require(cache.canClear(selection))
        val url = book.url
        val download = BookCacheItem.Download in selection
        val audio = BookCacheItem.Audiobooks in selection
        val editions = BookCacheItem.Editions in selection
        val recaps = BookCacheItem.Recaps in selection
        val scans = BookCacheItem.Scans in selection
        val current = checkNotNull(app.database.bookDao().getByUrl(url))
        check(current.id == book.id && current.linkGeneration == book.linkGeneration)
        if (download || audio) checkNoActiveTransfers(url, download, audio)
        if (download || editions) {
            checkNoActiveEditionWork(BookEditions.forBook(context, current, app))
            check(app.wholeBookTranslations.withIdleBook(url, cache.generation, anyReader = true) { latest ->
                check(latest.id == book.id && latest.linkGeneration == book.linkGeneration &&
                    latest.remoteUuid == book.remoteUuid && BookEditions.editionKey(latest) == BookEditions.editionKey(book))
                val bookEditions = BookEditions.forBook(context, latest, app)
                if (download || audio) checkNoActiveTransfers(url, download, audio)
                checkNoActiveEditionWork(bookEditions)
                if (download) check(removable(latest))
                if (!editions) check(BookEditions.inventory(context, latest) == null)
                if (editions) {
                    bookEditions.removeCachedEditions(checkNotNull(cache.editions))
                    cache.generation?.let { app.savedTranslations.remove(url, it) }
                }
                if (download) {
                    app.bookDownloads.removeDownloadLocked(latest)
                    check(!app.bookDownloads.hasDownloadedFile(latest))
                }
                if (audio) {
                    app.audioStorage.files.forgetBooks(listOf(url))
                    check(!app.audioStorage.files.hasBook(url))
                }
            })
        } else if (audio) {
            check(app.openBookHandles.withoutOpenReader(url) {
                checkNoActiveTransfers(url, download = false, audio = true)
                app.audioStorage.files.forgetBooks(listOf(url))
                check(!app.audioStorage.files.hasBook(url))
            })
        }
        if (BookCacheItem.Pages in selection) app.clearBookTranslations(url)
        if ((recaps || scans) && app.companionStoreExists()) app.companionStore.clearBook(url, recaps, scans)
        if (scans && app.hasBookQuotes(url)) app.clearBookQuotes(url)
    }
}
