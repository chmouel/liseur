package com.chmouel.liseur.data.calibre

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import com.chmouel.liseur.container
import com.chmouel.liseur.data.DownloadNotification
import com.chmouel.liseur.data.DownloadWork
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.remote.DownloadFormats
import com.chmouel.liseur.data.remote.ServerKind
import com.chmouel.liseur.data.remote.TransferProgress
import org.readium.r2.shared.util.AbsoluteUrl

/**
 * Downloads one book in the background, so it survives the app being
 * left and comes back on its own if the network drops.
 */
class BookDownloadWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    private val task = DownloadWork.from(tags)

    override suspend fun doWork(): Result {
        if (DownloadWork.PAUSED in tags) return Result.retry()
        val bookUrl = task?.book ?: inputData.getString(BookDownloadRepository.KEY_BOOK_URL)
            ?: return give_up("no book url")
        return applicationContext.container.bookDownloads.withBookLock(bookUrl) { download(bookUrl) }
    }

    private suspend fun download(bookUrl: String): Result {
        val container = applicationContext.container
        val batchId = task?.batch ?: inputData.getString(BookDownloadRepository.KEY_BATCH_ID)
        val guardSpace = batchId != null || task?.guardSpace == true ||
            inputData.getBoolean(BookDownloadRepository.KEY_GUARD_SPACE, false)

        // A batch that has already hit a wall is being cancelled, and
        // cancellation takes a moment to arrive. Anything starting in
        // that window would run into the same wall, and would do it
        // while the cleanup was counting up what to put back.
        if (batchId != null) {
            val batch = container.bulkDownloads.current()
            if (batch?.id != batchId || batch.stopReason != null || batch.settled) {
                return stopped(bookUrl, "batch $batchId is over")
            }
        }

        val bookDao = container.database.bookDao()
        val book = bookDao.getByUrl(bookUrl) ?: return give_up("unknown book $bookUrl")
        if (book.localUri != null) return Result.success()
        if (book.remoteUuid == null) return give_up("book has no uuid")
        // The URL, the secret and the way to ask for a file all come
        // from the one row that was read. Looking each of them up in
        // turn is how a key typed in just now ends up being handed to
        // the server that was connected a moment ago.
        val server = if (book.browseServerId != null) {
            container.database.remoteServerDao().get(book.browseServerId)
        } else {
            container.remoteAccount.current()
        } ?: return give_up("no server")
        // Book URLs are not account-qualified, so work queued against one
        // server and run after the reader switched to another would hand
        // the new server a URL belonging to the old one. The catalog
        // refresh guards itself the same way and for the same reason:
        // see RemoteCatalogRepository.forAccount.
        val queuedFor = inputData.getString(BookDownloadRepository.KEY_ACCOUNT_KEY)
        val accountHash = task?.accountHash
        if ((accountHash != null && sourceOf(server.accountKey) != accountHash) ||
            (queuedFor != null && !server.answersTo(queuedFor))
        ) {
            batchId?.let { stopBatch(it, BulkStopReason.ACCOUNT_CHANGED) }
            return stopped(bookUrl, "queued for an account that is no longer connected")
        }
        val credentials = server.credentials ?: return give_up("no credentials")
        val files = if (book.browseServerId != null && server.kind == ServerKind.BOOKORBIT) {
            container.browseOrbitFile(server.id)
        } else {
            container.remoteRouter.filesFor(server.kind)
        } ?: return give_up("no file source")
        val fileKey = container.bookDownloads.fileKey(book) ?: return give_up("no file key")

        // The reader's format choice is per catalog and applies to every
        // book from it, so it is settled here rather than in the row.
        val chosen = DownloadFormats.pick(DownloadFormats.decode(book.downloadFormats), server.preferredFormat)
        val request = files.downloadRequest(server, credentials, chosen?.let { book.copy(downloadHref = it.href) } ?: book)
            ?: run {
                Log.w(TAG, "no download link for $bookUrl")
                return fail(bookUrl)
            }

        val downloads = container.bookDownloads
        val downloader = BookDownloader(
            http = files.downloadHttp(),
            validateOpdsEpub = files.validateOpdsEpub,
            // Bulk work, and many books added from a saved catalog at
            // once, can fill a device on their own, so only they are
            // asked to leave room behind. A single download the reader
            // asked for by name keeps the behaviour it has always had.
            freeSpace = if (guardSpace) downloads::freeBytes else null,
        )
        val runDownload = suspend {
            bookDao.setDownloadState(bookUrl, DownloadState.DOWNLOADING, null)
            val size = DownloadFormats.sizeOf(chosen, book.sizeBytes)
            val notice = DownloadNotification(
                applicationContext, id, book.title, task ?: DownloadWork(bookUrl),
            )
            notice.run(this, size) { report ->
                downloader.download(request, downloads.fileFor(fileKey)) { downloaded, total ->
                    report(TransferProgress(downloaded, total ?: size))
                }
            }
        }
        // A batch or a multi-book catalog add shares the transfer slots;
        // a single book the reader asked for runs at once as before.
        val outcome = if (guardSpace) {
            downloads.withBulkTransferSlot(runDownload)
        } else {
            runDownload()
        }

        // Asked again now the file is here. The checks above were made
        // before a download that may have taken minutes, and stopping a
        // batch cannot reach inside one already running: a reader who
        // connected another server meanwhile has had this book's row
        // retired underneath us, so committing would leave a file on
        // disk that nothing points at and nothing ever collects.
        //
        // The account is what settles it, and a download the reader
        // asked for by name carries one too: two accounts on one
        // catalog share their book URLs, so a refresh can put a row
        // back at the same URL before this transfer ends, and asking
        // only whether *a* row is there would file one account's bytes
        // under the other's book. The row is asked about as well, for
        // work queued by a version that stamped no account.
        val currentServer = if (book.browseServerId != null) {
            container.database.remoteServerDao().get(book.browseServerId)
        } else {
            container.remoteAccount.current()
        }
        val stillOurs = currentServer?.id == server.id &&
            currentServer.addedAt == server.addedAt &&
            (accountHash == null || sourceOf(currentServer.accountKey) == accountHash) &&
            (queuedFor == null || currentServer.answersTo(queuedFor))
        if (!stillOurs || bookDao.getByUrl(bookUrl) == null) {
            if (outcome is DownloadOutcome.Done) downloads.fileFor(fileKey).delete()
            batchId?.let { stopBatch(it, BulkStopReason.ACCOUNT_CHANGED) }
            return stopped(bookUrl, "the account changed while this book was downloading")
        }

        return when (outcome) {
            is DownloadOutcome.Done -> {
                val localUri = downloads.localUriFor(fileKey)
                val downloadedAt = downloads.markDownloaded(bookUrl, fileKey)
                AbsoluteUrl(localUri)?.let { fileUrl ->
                    container.libraryRepository.indexDownloadedFile(fileUrl, bookUrl, downloadedAt)
                }
                if (container.remoteRouter.maySyncBrowseBook()) {
                    container.requestBookSync(bookUrl)
                }
                container.usageReporting.capture(com.chmouel.liseur.insights.UsageEvent.BOOK_IMPORT_SUCCEEDED, mapOf("source" to "remote", "format" to "epub"))
                Result.success()
            }

            is DownloadOutcome.Failed -> when (val reason = outcome.reason) {
                // Worth another go later: the network, not the book.
                is DownloadFailure.Network -> {
                    Log.w(TAG, "download of $bookUrl failed: ${reason.message}")
                    bookDao.setDownloadState(bookUrl, DownloadState.QUEUED, null)
                    Result.retry()
                }
                DownloadFailure.Authentication -> {
                    // The session can no longer be renewed. This is not
                    // evidence that the account lacks download rights,
                    // so leave the capability alone and let Settings ask
                    // the reader to sign in again.
                    fail(bookUrl)
                }
                DownloadFailure.NotAllowed -> {
                    // BookOrbit answers 403 both when the account lacks
                    // the global download permission and when the account
                    // cannot access this particular library/file. A
                    // single book denial must not turn a valid account
                    // capability off for the whole shelf. Its setup
                    // capability is refreshed explicitly instead. A plain
                    // OPDS catalog has no account-wide permission at all,
                    // so one refused file only ever means that file.
                    if (book.browseServerId == null &&
                        server.kind != ServerKind.BOOKORBIT &&
                        server.kind != ServerKind.CUSTOM
                    ) {
                        container.database.remoteServerDao().setCanDownload(false)
                    }
                    fail(bookUrl)
                }
                DownloadFailure.Gone, DownloadFailure.InvalidEpub -> fail(bookUrl)
                is DownloadFailure.BrowserRequired -> fail(bookUrl, reason.url.takeUnless { guardSpace })
                // Retrying would only fill the device again, and every
                // book queued behind this one would fill it in turn, so
                // the whole batch stops. On its own, a single download
                // simply fails and says why.
                DownloadFailure.OutOfSpace -> {
                    Log.w(TAG, "no room left for $bookUrl")
                    batchId?.let { stopBatch(it, BulkStopReason.OUT_OF_SPACE) }
                    fail(bookUrl)
                }
            }
        }
    }

    /**
     * Records why the batch is stopping, then hands the stopping itself
     * to a worker that is not in the batch.
     *
     * The reason goes down first, on purpose: cancelling the tag cancels
     * this worker too, and cancelled work has no output data worth
     * reading. Once the reason is stored, losing this worker's own
     * account of things costs nothing.
     */
    private suspend fun stopBatch(batchId: String, reason: BulkStopReason) {
        val container = applicationContext.container
        container.bulkDownloads.recordStopReason(batchId, reason)
        BulkDownloadCleanupWorker.enqueue(applicationContext, batchId)
    }

    /**
     * Steps aside without marking the book as having failed.
     *
     * Nothing was wrong with the book: the batch it belonged to ended,
     * or it was queued for a server that is no longer connected. Leaving
     * it `REMOTE` is what lets it be picked up again next time.
     *
     * Reported as a success carrying a flag rather than as a failure,
     * because a failure is what the summary counts and shows the reader
     * as "couldn't be downloaded". Standing down is neither: the flag is
     * what keeps it out of both columns.
     */
    private suspend fun stopped(bookUrl: String, why: String): Result {
        Log.i(TAG, "download of $bookUrl stood down: $why")
        applicationContext.container.database.bookDao()
            .setDownloadState(bookUrl, DownloadState.REMOTE, null)
        return Result.success(
            Data.Builder()
                .putBoolean(BookDownloadRepository.KEY_STOOD_DOWN, true)
                .build(),
        )
    }

    private fun give_up(why: String): Result {
        Log.w(TAG, "download not started: $why")
        return Result.failure()
    }

    private suspend fun fail(bookUrl: String, browserUrl: String? = null): Result {
        applicationContext.container.usageReporting.capture(com.chmouel.liseur.insights.UsageEvent.BOOK_IMPORT_FAILED, mapOf("source" to "remote", "format" to "epub"))
        applicationContext.container.database.bookDao()
            .setDownloadState(bookUrl, DownloadState.FAILED, null)
        return Result.failure(Data.Builder().putString(BookDownloadRepository.KEY_BROWSER_URL, browserUrl).build())
    }

    private companion object {
        const val TAG = "LiseurDownload"
    }
}
