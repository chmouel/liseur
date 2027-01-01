package com.chmouel.liseur.data.library

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.chmouel.liseur.data.remote.BOOK_HEADER_BYTES
import com.chmouel.liseur.data.remote.isHtmlBookResponse
import java.io.IOException
import okio.buffer
import okio.source
import android.os.Build
import android.util.Log
import android.provider.DocumentsContract
import androidx.annotation.RequiresApi
import com.chmouel.liseur.data.calibre.BookDownloader
import com.chmouel.liseur.data.calibre.DownloadFailure
import com.chmouel.liseur.data.calibre.DownloadOutcome
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookDao
import com.chmouel.liseur.data.db.BookMetadata
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.db.LibraryFolder
import com.chmouel.liseur.data.db.LibraryFolderDao
import com.chmouel.liseur.data.remote.RemoteHttp
import com.chmouel.liseur.data.remote.ServerKind
import com.chmouel.liseur.domain.BookFingerprints
import com.chmouel.liseur.domain.MetadataSource
import com.chmouel.liseur.domain.SeriesMetadata
import com.chmouel.liseur.domain.isSameWork
import com.chmouel.liseur.domain.workIdOf
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.cover
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.toAbsoluteUrl
import org.readium.r2.shared.util.toDebugDescription
import org.readium.r2.streamer.PublicationOpener

/**
 * What became of a book the reader picked by hand.
 *
 * Shelving one is not always adding one: the same file can already be
 * on the shelf under another name, and the reader should be told that
 * rather than shown a second copy of a book they already have.
 */
sealed interface ImportResult {
    /** A book that was not here before, now indexed. */
    data class Added(val book: Book) : ImportResult

    /** The library entry this file already has. Nothing was added. */
    data class AlreadyShelved(val book: Book) : ImportResult

    /** The file could not be read as a book at all. */
    data object Failed : ImportResult
    data object WebPage : ImportResult
}

/**
 * Indexes EPUBs into the library: from SAF folders the user picked
 * (scanned recursively) and from individually opened files.
 */
class LocalLibraryRepository(
    private val context: Context,
    private val assetRetriever: AssetRetriever,
    private val publicationOpener: PublicationOpener,
    private val bookDao: BookDao,
    private val folderDao: LibraryFolderDao,
    private val bookRemoval: BookRemoval,
    private val fingerprints: BookFingerprintStore,
    scope: CoroutineScope? = null,
    private val usageReporting: com.chmouel.liseur.insights.UsageReporting? = null,
    private val onAudiobookNetwork: suspend (suspend () -> DownloadOutcome) -> DownloadOutcome? = { null },
    private val metadataDao: com.chmouel.liseur.data.db.BookMetadataDao? = null,
    /** Shared with downloads, so deleting or unloading a book waits for a relink of it. */
    private val bookLocks: com.chmouel.liseur.data.calibre.BookDownloadLocks =
        com.chmouel.liseur.data.calibre.BookDownloadLocks(),
) {
    // A sample comes from an https address; a redirect to plain http is refused, not followed.
    private val sampleDownloader by lazy {
        BookDownloader(
            http = RemoteHttp(RemoteHttp.forDownloads().newBuilder().followSslRedirects(false).build()),
            validateOpdsEpub = true,
        )
    }

    val books: Flow<List<Book>> =
        scope?.let { bookDao.observeAll().shareLatest(it) } ?: bookDao.observeAll()
    val mostRecent: Flow<Book?> = bookDao.observeMostRecent()
    val folders: Flow<List<LibraryFolder>> = folderDao.observeAll()

    // Each folder that would not open, with the addedAt of the row that
    // was walked. A walk can finish after its folder was removed or added
    // back, and its verdict is then about a folder that is not watched.
    private val unreachableWalks = MutableStateFlow(emptyMap<String, Long>())

    /** The watched folders the last walk of each could not open at all. */
    val unreachableFolders: Flow<Set<String>> = combine(unreachableWalks, folders) { walks, watched ->
        watched.filter { walks[it.url] == it.addedAt }.mapTo(HashSet()) { it.url }
    }

    /**
     * Held by everything that can put a local book on the shelf.
     *
     * Recognising a file and inserting it are two steps, and a folder
     * scan runs itself on every cold start while the reader is free to
     * pick a file by hand at the same moment. Both would look, both
     * would find nothing, and both would insert — the very duplicate
     * this class now exists to prevent, only harder to reproduce.
     */
    private val importLock = Mutex()

    /**
     * Starts watching a folder.
     *
     * Taking the grant and writing the row happen under [importLock],
     * because removing a folder releases a grant and deletes a row under
     * it. Adding the same folder back while a removal was still running
     * would otherwise interleave: the fresh row deleted by the removal
     * that was already in flight, or the fresh grant released by it. The
     * scan is left outside, since it takes the lock for itself.
     */
    suspend fun addFolder(treeUri: Uri) {
        importLock.withLock {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    // Write as well as read: without it, deleting a book from
                    // the library cannot delete the file it stands for.
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }.onFailure {
                // An older version of Liseur took read only, and the grant
                // cannot be widened after the fact. Reading still works; the
                // folder has to be added again before deleting will.
                Log.i(TAG, "Only allowed to read this folder", it)
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }.onFailure { readErr ->
                    Log.w(TAG, "Could not persist read permission for $treeUri", readErr)
                }
            }
            folderDao.upsert(
                LibraryFolder(url = treeUri.toString(), addedAt = System.currentTimeMillis()),
            )
        }
        scanFolder(treeUri)
    }

    /**
     * Stops watching a folder, removes the books it contributed, and leaves
     * the files on the device.
     */
    suspend fun removeFolder(folder: LibraryFolder) = withContext(Dispatchers.IO) {
        importLock.withLock {
            val otherFolders = folderDao.getAll().filter { it.url != folder.url }
            val books = bookDao.booksForSource(folder.url)
            val survivors = otherFolders.map { it.url }
            // Looked for by the file each row opens, which for a moved
            // book is not its URL, and answered by the row's URL.
            val byFile = books.groupBy { it.effectiveFile }
            val rehomedSources = mutableMapOf<String, String?>()
            folderHoldingDocuments(byFile.keys.toList(), survivors).forEach { (file, home) ->
                byFile[file].orEmpty().forEach { rehomedSources[it.url] = home }
            }
            // A moved book reads through this folder's grant, which is
            // about to be released, so the surviving folder's spelling of
            // the same document takes over. One that cannot be respelled
            // is kept under no folder rather than left reading through a
            // grant that is gone.
            val reboundFiles = mutableMapOf<String, String>()
            for (book in books) {
                val local = book.localUri ?: continue
                val home = rehomedSources[book.url] ?: continue
                if (!readsThroughTree(local, folder.url)) continue
                val rebound = documentId(local)?.let { docId ->
                    runCatching {
                        DocumentsContract.buildDocumentUriUsingTree(Uri.parse(home), docId).toString()
                    }.getOrNull()
                }
                if (rebound != null) reboundFiles[book.url] = rebound else rehomedSources[book.url] = null
            }
            // BookRemoval applies the source changes inside the same
            // transaction that deletes the folder and the books it owns.
            bookRemoval.deleteFolder(folderDao, folder.url, rehomedSources, reboundFiles)
            // Inside the lock with the deletion, or adding this folder
            // back meanwhile takes a fresh grant that this then releases,
            // leaving a watched folder nothing may read.
            val uri = Uri.parse(folder.url)
            listOf(
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            ).forEach { flag ->
                runCatching {
                    context.contentResolver.releasePersistableUriPermission(uri, flag)
                }.onFailure {
                    // Older versions only persisted read access, so release each
                    // flag separately rather than letting the missing write flag
                    // prevent the read permission from being released too.
                    Log.i(TAG, "Could not release the folder permission", it)
                }
            }
        }
    }

    /**
     * Takes a book off the shelf and leaves its file alone.
     *
     * The other way out of the library deletes the file first, which is
     * far too much to ask of someone who only wanted to be rid of a
     * duplicate entry (issue #147).
     *
     * The row is marked, not deleted. The reader's place, their marks,
     * the time they spent, what a server has been told about it and
     * where they filed it by hand all hang off this row, and all of it
     * is theirs whether the entry is showing or not. Marking is also the
     * whole of the removal and the whole of the way back: one write
     * each, so there is no moment where the book is neither on the shelf
     * nor on the list of what was taken off it.
     */
    suspend fun removeFromLibrary(book: Book) {
        bookDao.setHiddenAt(book.url, System.currentTimeMillis())
    }

    /**
     * Puts a hidden book back on the shelf.
     *
     * Nothing is read and nothing is rebuilt: the entry was never taken
     * apart, so showing it again is all there is to do. A file that has
     * gone missing in the meantime is pruned by the next scan of its
     * folder, exactly as it would have been had it never been hidden.
     */
    suspend fun unhide(bookUrl: String) {
        bookDao.setHiddenAt(bookUrl, null)
    }

    /** Every book taken off the shelf, most recently taken off first. */
    val hidden: Flow<List<Book>> = bookDao.observeHidden()

    /** Rescans every library folder, adding new books and pruning deleted files. */
    suspend fun rescanAll() {
        for (folder in folderDao.getAll()) {
            scanFolder(Uri.parse(folder.url))
        }
    }

    /**
     * Walks every watched folder and reports the entries whose file is
     * gone, with the moved files that look like the same books.
     *
     * Nothing is changed: the report is for the reader to confirm.
     */
    suspend fun findMissing(): MissingReport = withContext(Dispatchers.IO) { missingReport() }

    /**
     * Applies what the reader confirmed from a [findMissing] report.
     *
     * The report may be minutes old by now: a card put back, a file
     * returned, a book read or rebound meanwhile. So the folders are
     * walked again, and an entry is acted on only if the fresh report
     * still says the same thing about the same rows.
     */
    suspend fun cleanUpMissing(moves: List<MovedBook>, removals: List<MissingBook>): CleanupResult =
        withContext(Dispatchers.IO) {
            importLock.withLock {
                val urls = moves.flatMap { listOf(it.missing.book.url, it.copy.url) } + removals.map { it.book.url }
                bookLocks.withBooks(urls) {
                    val fresh = missingReport()
                    val freshMoves = fresh.moves.associateBy { it.missing.book.url to it.copy.url }
                    val freshMissing = (fresh.missing + fresh.conflicts.map { it.missing } + fresh.moves.map { it.missing })
                        .associateBy { it.book.url }
                    var applied = 0
                    for (move in moves) {
                        val now = freshMoves[move.missing.book.url to move.copy.url] ?: continue
                        val unchanged = now.missing.reason == move.missing.reason &&
                            sameFileBinding(now.missing.book, move.missing.book) &&
                            sameFileBinding(now.copy, move.copy)
                        if (unchanged && adoptMovedFile(move.missing.book, move.copy)) applied++
                    }
                    val stillMissing = removals.filter { entry ->
                        val now = freshMissing[entry.book.url] ?: return@filter false
                        now.reason == entry.reason && sameFileBinding(now.book, entry.book)
                    }
                    applied += bookRemoval.removeMissing(stillMissing.map { it.book })
                    CleanupResult(applied = applied, skipped = moves.size + removals.size - applied)
                }
            }
        }

    private suspend fun missingReport(): MissingReport {
        val statuses = linkedMapOf<String, FolderStatus>()
        for (folder in folderDao.getAll()) {
            val scan = findEpubs(Uri.parse(folder.url))
            noteReachability(folder.url, folder.addedAt, scan)
            statuses[folder.url] = when (scan) {
                FolderScan.Unreachable -> FolderStatus.Unreachable
                is FolderScan.Incomplete -> FolderStatus.Incomplete(listingOf(scan))
                is FolderScan.Complete -> FolderStatus.Complete(listingOf(scan))
            }
        }
        val listings = statuses.values.mapNotNull {
            when (it) {
                is FolderStatus.Complete -> it.listing
                is FolderStatus.Incomplete -> it.listing
                FolderStatus.Unreachable -> null
            }
        }
        val shelf = bookDao.allOnce()
        // A walk's verdict is only a suspicion until the file itself
        // refuses to open: a moved book can read from outside the folder.
        val missing = missingCandidates(shelf, statuses)
            .filter { !isOpenableUriReadable(it.book.openableUri()) }
        val missingUrls = missing.mapTo(HashSet()) { it.book.url }
        // What a walk listed is what is certainly here, and the new
        // entry of a moved book is exactly such a file.
        val present = shelf.filter { book ->
            book.url !in missingUrls &&
                !ServerKind.isRemoteUrl(book.url) &&
                listings.any { book.effectiveFile in it }
        }
        val pairs = uniquePairs(
            moveCandidates(missing, present).filter { sameFile(moveEvidence(it, listings)) },
        )
        val (moves, conflicts) = pairs.partition {
            !ServerKind.isRemoteUrl(it.copy.url) && bookRemoval.isDisposableCopy(it.copy.url)
        }
        val paired = pairs.mapTo(HashSet()) { it.missing.book.url }
        return MissingReport(
            moves = moves,
            conflicts = conflicts,
            missing = missing.filter { it.book.url !in paired },
            unreachableFolders = statuses.filterValues { it == FolderStatus.Unreachable }.keys,
        )
    }

    private fun listingOf(scan: FolderScan): FolderListing =
        FolderListing(scan.files.map { it.uri.toString() to it.sizeBytes })

    private suspend fun moveEvidence(pair: MovedBook, listings: List<FolderListing>): MoveEvidence {
        val old = pair.missing.book
        val fingerprint = fingerprints.cached(old)
        val copyFile = pair.copy.openableUri()
        val oldSize = if (fingerprint != null) {
            fingerprint.size
        } else {
            metadataDao?.forBook(old.url)
                ?.firstOrNull { it.source == MetadataSource.FILE.key }
                ?.fileSizeBytes
        }
        val copySize = listings.firstNotNullOfOrNull { it.sizeOf(pair.copy.effectiveFile) }
            ?: copyFile?.let { measuredFileSize(context, Uri.parse(it)) }
        return MoveEvidence(
            missingSha256 = fingerprint?.sha256,
            missingSize = oldSize,
            // Hashing reads the whole file, so only when there is a hash
            // to compare it with, and cached against the copy's row so
            // confirming does not read it again.
            copySha256 = if (fingerprint != null) fingerprints.of(pair.copy)?.sha256 else null,
            copySize = copySize,
        )
    }

    /**
     * Hands [copy]'s file to [missing], the entry holding the reading, and
     * drops [copy].
     *
     * Not [reindexBook]: that one treats a different work at a path as a
     * reason to clear the entry, and this must never clear anything. The
     * file is read first and must be the same work, then the copy goes
     * and the entry takes its file in one transaction. The entry keeps its
     * URL, so its place, marks, time, sync agreements and server identity
     * are all exactly where they were.
     */
    private suspend fun adoptMovedFile(missing: Book, copy: Book): Boolean {
        val work = missing.workId ?: return false
        val fileText = copy.openableUri() ?: return false
        val fileUrl = Uri.parse(fileText).toAbsoluteUrl() ?: return false
        val asset = assetRetriever.retrieve(fileUrl).getOrElse { return false }
        val publication = publicationOpener.open(asset, allowUserInteraction = false)
            .getOrElse {
                asset.close()
                return false
            }
        val staged = File(coverFile(missing.url).path + ".${System.nanoTime()}.tmp")
        try {
            val title = publication.metadata.title
                ?: fileUrl.filename?.removeSuffix(".epub")
                ?: "Untitled"
            val keptIdentityAuthor = missing.identityAuthor?.takeIf { it.isNotBlank() }
            val matchedKept = keptIdentityAuthor != null &&
                workIdOf(publication.metadata.identifier, title, keptIdentityAuthor) == work
            val matchedFile = workIdOf(publication.metadata.identifier, title, publication.identityAuthor()) == work
            if (!matchedKept && !matchedFile) {
                Log.i(TAG, "A moved file turned out to hold another work; leaving both entries alone")
                return false
            }
            val author = (primaryEpubAuthors(publication) ?: publication.metadata.authors.map { it.name })
                .joinToString(", ").ifBlank { null }
            val series = seriesOf(publication)
            val cover = saveCover(publication, missing.url, staged)
            val metadataRow = fileMetadataRow(missing.url, publication, fileUrl, null)
            return bookRemoval.replaceWithMoved(missing, copy) {
                val target = coverFile(missing.url)
                bookDao.setDownloadState(missing.url, DownloadState.DOWNLOADED, fileText, missing.downloadedAt)
                bookDao.setSource(missing.url, copy.source)
                bookDao.refreshIndexedFile(
                    url = missing.url,
                    title = title,
                    author = author,
                    coverPath = target.absolutePath.takeIf { cover != null && staged.renameTo(target) },
                    fileModifiedAt = copy.fileModifiedAt,
                    workId = work,
                    // Whichever author the work id was matched with, as
                    // a reindex would keep it.
                    identityAuthor = if (matchedKept) keptIdentityAuthor.orEmpty() else publication.identityAuthor().orEmpty(),
                    seriesName = series.name,
                    seriesIndex = series.index,
                )
                bookRemoval.fileMetadataRead(missing.url, metadataRow, missing.downloadedAt)
            }
        } finally {
            staged.delete()
            publication.close()
        }
    }

    /**
     * Adds a single, individually picked book to the library.
     *
     * The file may well be one the library already has. A folder scan
     * writes the URI it built against the tree it was walking, and the
     * single-file picker hands back a bare document URI, so one EPUB in
     * a watched folder has two spellings and matching on the URL alone
     * shelved it twice (issue #147). What it is, rather than what it is
     * called, decides.
     *
     * It may also be one the library remembers but can no longer open:
     * removing a watched folder keeps an uploaded book's row (issue
     * #207) with no `source` and no `localUri`. Picking that file again
     * is asking for it back: a durable spelling of the picked file —
     * the URI itself once its read grant persists, or a copy in the
     * app's own storage — becomes the row's [Book.localUri], under the
     * URL it has always had, which is where its place and its marks
     * are.
     */
    suspend fun importBook(uri: Uri): ImportResult {
        val report = usageReporting?.beginSession(mapOf("source" to importSource(uri, "local"), "format" to importFormat(uri)))
        val result = importPickedBook(uri)
        if (!sampleCatalog().any { Uri.fromFile(File(File(context.filesDir, "books"), it.fileName)) == uri }) {
            report?.invoke(if (result is ImportResult.Added || result is ImportResult.AlreadyShelved)
                com.chmouel.liseur.insights.UsageEvent.BOOK_IMPORT_SUCCEEDED else com.chmouel.liseur.insights.UsageEvent.BOOK_IMPORT_FAILED)
        }
        return result
    }

    private suspend fun importFormat(uri: Uri): String = withContext(Dispatchers.IO) {
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        when {
            mime == "application/epub+zip" || uri.lastPathSegment?.endsWith(".epub", true) == true -> "epub"
            mime == "application/pdf" || uri.lastPathSegment?.endsWith(".pdf", true) == true -> "pdf"
            mime in setOf("application/vnd.comicbook+zip", "application/vnd.comicbook-rar") -> "comic"
            mime == "text/plain" -> "text"
            else -> "other"
        }
    }

    private fun importSource(uri: Uri, fallback: String): String = when (uri.authority) {
        "com.google.android.apps.docs.storage" -> "google_drive"
        else -> fallback
    }

    private suspend fun importPickedBook(uri: Uri): ImportResult = importLock.withLock {
        val url = uri.toAbsoluteUrl() ?: return@withLock ImportResult.Failed
        if (isPickedWebPage(uri)) return@withLock ImportResult.WebPage
        alreadyShelved(url)?.let { book ->
            if (!mayStandFor(book, url)) return@withLock ImportResult.Failed
            val staleBinding = book.openableUrl != null && !isOpenableUriReadable(book.openableUri())
            if (book.openableUrl == null || staleBinding) {
                // The launcher already tried to persist the grant, but a
                // provider may refuse: a URI that only reads until the
                // task dies would leave a book that stops opening, so it
                // is copied in instead, as a shared-in book would be.
                val keepsWorking = url.toString().startsWith("file:") ||
                    persistPermission(uri)
                val durable = if (keepsWorking) {
                    url
                } else {
                    copyIntoLibrary(uri) ?: return@withLock shelveAgainOrReport(book)
                }
                // The path may have been reused by a different EPUB since
                // the row went orphaned. Re-read the file before adopting
                // it: same work keeps everything, a different one starts
                // fresh, exactly as a folder scan treats a file rewritten
                // in place, and one that will not open restores nothing.
                if (!reindexBook(
                        durable,
                        book.url,
                        modifiedAt = null,
                        previousWorkId = book.workId,
                        previousAuthor = book.author,
                        previousIdentityAuthor = book.identityAuthor,
                        adopt = durable,
                        replaceStaleBinding = staleBinding,
                    )
                ) {
                    // A copy made just for this restore is not referenced
                    // by anything once the restore is refused, so it goes.
                    // Content addressing makes that safe: a file another
                    // row points at holds bytes that already opened.
                    if (!keepsWorking) dropCopiedFile(durable)
                    return@withLock shelveAgainOrReport(book)
                }
                if (book.hidden) unhide(book.url)
                return@withLock ImportResult.Added(bookDao.getByUrl(book.url) ?: book)
            }
            return@withLock shelveAgainOrReport(book)
        }
        indexBook(url, source = null)
            ?.let { ImportResult.Added(it) }
            ?: ImportResult.Failed
    }

    internal suspend fun isSample(bookUrl: String): Boolean {
        val book = bookDao.getByUrl(bookUrl) ?: return false
        val candidates = setOfNotNull(book.url, book.localUri)
        return sampleCatalog().any { Uri.fromFile(File(File(context.filesDir, "books"), it.fileName)).toString() in candidates }
    }

    internal suspend fun sampleCatalog(): List<SampleEntry> = withContext(Dispatchers.IO) {
        try {
            SampleCatalog.parse(context.assets.open(SampleCatalog.ASSET).bufferedReader().use { it.readText() })
        } catch (e: IOException) {
            Log.w(TAG, "Could not read the sample catalog", e)
            emptyList()
        }
    }

    /**
     * Shelves a catalog sample, copying it from the APK or downloading it
     * first. Null means the network policy blocked or interrupted the transfer.
     */
    internal suspend fun importSample(
        entry: SampleEntry,
        onTransfer: () -> Unit = {},
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ): ImportResult? = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "books").apply { mkdirs() }
        val file = File(dir, entry.fileName)
        val uri = Uri.fromFile(file)
        if (file.isFile && file.length() > 0L) return@withContext importBook(uri)
        onTransfer()

        try {
            val asset = entry.bundledAsset
            val staged = if (asset != null) {
                File.createTempFile("sample-${entry.id}-", ".part", dir)
            } else {
                // Keep resumable partials in cache, outside the permanent library.
                File(File(context.cacheDir, "samples").apply { mkdirs() }, entry.fileName)
            }
            try {
                if (asset != null) {
                    context.assets.open(asset).use { input ->
                        staged.outputStream().use { output -> input.copyTo(output) }
                    }
                } else {
                    val outcome = downloadSample(entry, staged, onProgress) ?: return@withContext null
                    if (outcome !is DownloadOutcome.Done) {
                        if (outcome is DownloadOutcome.Failed) {
                            when (outcome.reason) {
                                DownloadFailure.OutOfSpace,
                                DownloadFailure.Gone,
                                DownloadFailure.NotAllowed,
                                DownloadFailure.Authentication,
                                -> {
                                    File(staged.parentFile, "${staged.name}.part").delete()
                                    File(staged.parentFile, "${staged.name}.etag").delete()
                                }
                                is DownloadFailure.Network,
                                DownloadFailure.InvalidEpub,
                                is DownloadFailure.BrowserRequired,
                                -> Unit
                            }
                        }
                        Log.w(TAG, "Sample ${entry.id} did not download: $outcome")
                        return@withContext ImportResult.Failed
                    }
                }
                if (staged.length() <= 0L) return@withContext ImportResult.Failed
                if (entry.sha256 != null) {
                    val actual = staged.inputStream().use { BookFingerprints.of(it).sha256 }
                    if (!actual.equals(entry.sha256, ignoreCase = true)) {
                        Log.w(TAG, "Sample ${entry.id} failed its checksum")
                        return@withContext ImportResult.Failed
                    }
                }
                currentCoroutineContext().ensureActive()
                if (!staged.renameTo(file)) {
                    // A cross-filesystem copy must also be complete before the cache can reuse it.
                    val temp = File.createTempFile("sample-${entry.id}-", ".part", dir)
                    try {
                        staged.copyTo(temp, overwrite = true)
                        currentCoroutineContext().ensureActive()
                        if (!temp.renameTo(file)) return@withContext ImportResult.Failed
                    } finally {
                        temp.delete()
                    }
                }
            } finally {
                staged.delete()
            }
        } catch (e: IOException) {
            Log.w(TAG, "Could not fetch sample ${entry.id}", e)
            return@withContext ImportResult.Failed
        }

        try {
            importBook(uri)
        } finally {
            // A cancelled import may already have committed, and a duplicate may use another file.
            withContext(NonCancellable) {
                importLock.withLock {
                    if (!bookDao.referencesFile(uri.toString())) file.delete()
                }
            }
        }
    }

    private suspend fun downloadSample(
        entry: SampleEntry,
        staged: File,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): DownloadOutcome? {
        val request = Request.Builder().url(entry.url!!)
        val transfer = suspend {
            sampleDownloader.download(request, staged) { done, total -> onProgress(done, total ?: entry.bytes) }
        }
        return if (entry.kind == SampleKind.Audiobook) onAudiobookNetwork(transfer) else transfer()
    }

    private suspend fun isOpenableUriReadable(uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return false
        val uri = Uri.parse(uriString)
        return withContext(Dispatchers.IO) {
            when (uri.scheme) {
                "file" -> {
                    val path = uri.path ?: return@withContext false
                    val f = File(path)
                    f.isFile && f.length() > 0L
                }
                else -> try {
                    context.contentResolver.openInputStream(uri)?.use { true } ?: false
                } catch (_: IOException) {
                    false
                } catch (_: SecurityException) {
                    false
                } catch (_: IllegalArgumentException) {
                    false
                } catch (_: IllegalStateException) {
                    false
                }
            }
        }
    }

    private suspend fun isPickedWebPage(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openInputStream(uri)?.source()?.buffer()?.use { source ->
                source.request(BOOK_HEADER_BYTES.toLong())
                isHtmlBookResponse(source.readByteArray(minOf(source.buffer.size, BOOK_HEADER_BYTES.toLong())))
            } ?: false
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    /**
     * Imports a staged EPUB from a backup archive into `filesDir/books/<sha256>.epub`.
     *
     * Existing rows (including hidden ones) are reported as [ImportResult.AlreadyShelved]
     * without unhiding them, and unreadable files are removed unless they already existed.
     */
    suspend fun importBackupBook(staged: File, sha256: String): ImportResult = importLock.withLock {
        val dir = File(context.filesDir, "books").apply { mkdirs() }
        val target = File(dir, "$sha256.epub")
        val existedBefore = target.exists()
        var url: AbsoluteUrl? = null
        var kept = false
        try {
            // The move and the URL it owns are recorded inside the non-cancellable block: a caller
            // cancelled while the block returns discards the result, and only this assignment keeps
            // the new file traceable for the cleanup below.
            withContext(NonCancellable + Dispatchers.IO) {
                url = if (existedBefore) {
                    staged.delete()
                    Uri.fromFile(target).toAbsoluteUrl()
                } else if (staged.renameTo(target)) {
                    Uri.fromFile(target).toAbsoluteUrl()
                } else {
                    try {
                        copyIntoLibrary(Uri.fromFile(staged))
                    } finally {
                        staged.delete()
                    }
                }
            }
            val moved = url ?: return@withLock ImportResult.Failed

            alreadyShelved(moved)?.let { shelved ->
                // A same-content book under another URL leaves this copy referenced by nothing.
                if (!existedBefore && shelved.url != moved.toString()) dropCopiedFile(moved)
                kept = true
                return@withLock ImportResult.AlreadyShelved(shelved)
            }
            val added = indexBook(moved, source = null)
            if (added == null) {
                ImportResult.Failed
            } else {
                kept = true
                ImportResult.Added(added)
            }
        } finally {
            // A failure or cancellation after the move must not leave an EPUB nothing points at.
            if (!kept && !existedBefore) {
                url?.let { moved ->
                    withContext(NonCancellable + Dispatchers.IO) {
                        if (bookDao.getByUrl(moved.toString()) == null) dropCopiedFile(moved)
                    }
                }
            }
        }
    }

    /**
     * What to answer about a file the library already has an entry for.
     *
     * Picking a book that was taken off the shelf is asking for it back,
     * so it comes back rather than being reported as already there —
     * under the URL it has always had, which is where its place and its
     * marks are.
     *
     * The caller holds [importLock].
     */
    private suspend fun shelveAgainOrReport(book: Book): ImportResult =
        if (book.hidden) {
            unhide(book.url)
            ImportResult.Added(bookDao.getByUrl(book.url) ?: book)
        } else {
            ImportResult.AlreadyShelved(book)
        }

    /**
     * The library entry that already stands for this file, or null.
     *
     * Three questions, cheapest first, because the last one reads the
     * whole file:
     *
     * 1. The same URL, which is all this used to ask.
     * 2. The same document: authority and document id, which sees
     *    through the two spellings SAF gives one file.
     * 3. The same bytes, for a genuine second copy sitting somewhere
     *    else. Hashing is confined to books that already claim to be
     *    the same work, so the usual answer costs one metadata read and
     *    no hashing at all, and a matching work id on its own is never
     *    enough — two editions of one book are two books.
     */
    private suspend fun alreadyShelved(url: AbsoluteUrl): Book? {
        val urlText = url.toString()
        bookDao.getByUrl(urlText)?.let { return it }

        val shelf = bookDao.allOnce()
        documentIdentity(urlText)?.let { identity ->
            // The file a row opens first: a moved book is found by its new
            // home, and only then by the address it used to have.
            (
                shelf.firstOrNull { it.url != urlText && documentIdentity(it.effectiveFile) == identity }
                    ?: shelf.firstOrNull { it.url != urlText && documentIdentity(it.url) == identity }
                )?.let { return it }
        }
        return sameContentOnShelf(url, shelf)
    }

    /**
     * Whether a file at [url] may be taken as [book] when the book has
     * since moved away from that address.
     *
     * Whatever now sits where a moved book used to be is only that book
     * if it is the same work. Anything else would be restored into the
     * entry, and a different work there clears its reading.
     */
    private suspend fun mayStandFor(book: Book, url: AbsoluteUrl): Boolean {
        val local = book.localUri ?: return true
        val text = url.toString()
        if (sameDocument(local, text) || !sameDocument(book.url, text)) return true
        val allowed = book.workId != null && workIdOfFile(url) == book.workId
        if (!allowed) Log.i(TAG, "A different file sits at a moved book's old address; leaving the book alone")
        return allowed
    }

    private suspend fun sameContentOnShelf(url: AbsoluteUrl, shelf: List<Book>): Book? {
        val workId = workIdOfFile(url) ?: return null
        val candidates = shelf.filter {
            it.workId == workId && it.url != url.toString() && it.openableUrl != null
        }
        if (candidates.isEmpty()) return null

        val sha256 = fingerprints.compute(url.toString())?.sha256 ?: return null
        return candidates.firstOrNull { fingerprints.of(it)?.sha256 == sha256 }
    }

    /** What work a file holds, without shelving it. */
    private suspend fun workIdOfFile(url: AbsoluteUrl): String? {
        val asset = assetRetriever.retrieve(url).getOrElse { return null }
        val publication = publicationOpener.open(asset, allowUserInteraction = false)
            .getOrElse {
                asset.close()
                return null
            }
        return try {
            workIdOf(
                publication.metadata.identifier,
                publication.metadata.title,
                publication.metadata.authors.joinToString(", ") { it.name }.ifBlank { null },
            )
        } finally {
            publication.close()
        }
    }

    /**
     * Shelves a book handed over by another app.
     *
     * A book opened from a file manager, a download or an attachment
     * arrives as a bare URI with no library row behind it. Without one
     * it can be read but never seen again: the shelf is built from
     * `books`, and so is every offer to send a book to a server.
     *
     * The URI usually cannot simply be kept. A `VIEW` grant lasts as
     * long as the task that received it and is only persistable when the
     * sender said so, which most file managers do not. Storing it anyway
     * would shelve a book that stops opening at the next reboot, so the
     * bytes are copied in when the grant will not persist.
     *
     * Returns the shelved book, or null when it could not be read at
     * all — in which case the caller should still open what it was
     * given, because failing to file a book is no reason to refuse to
     * show it.
     */
    suspend fun importExternalBook(uri: Uri): Book? {
        val report = usageReporting?.beginSession(mapOf("source" to importSource(uri, "share"), "format" to importFormat(uri)))
        return importSharedBook(uri).also { book ->
            report?.invoke(if (book != null) com.chmouel.liseur.insights.UsageEvent.BOOK_IMPORT_SUCCEEDED
                else com.chmouel.liseur.insights.UsageEvent.BOOK_IMPORT_FAILED)
        }
    }

    private suspend fun importSharedBook(uri: Uri): Book? = importLock.withLock {
        val incoming = uri.toAbsoluteUrl() ?: return@withLock null
        // A book arriving from a file manager is very often one the
        // library already has under the spelling a folder scan gave it,
        // so ask what the file is and not only what it is called.
        alreadyShelved(incoming)?.let { book ->
            if (!mayStandFor(book, incoming)) return@withLock null
            // Sharing in a book that was taken off the shelf asks for it
            // back just as plainly as picking it does.
            if (book.hidden) unhide(book.url)
            // So does sharing in one orphaned by folder removal (issue
            // #207) or whose file disappeared outside the app: a durable
            // spelling of the incoming file becomes its localUri, by the
            // same persist-or-copy rule as a new book.
            val staleBinding = book.openableUrl != null && !isOpenableUriReadable(book.openableUri())
            if (book.openableUrl == null || staleBinding) {
                val keepsWorking = incoming.toString().startsWith("file:") ||
                    persistPermission(uri)
                val durable = if (keepsWorking) incoming else copyIntoLibrary(uri)
                // Adopt the file only once it has actually been read:
                // same work keeps everything, a different one having
                // taken over the path starts fresh, and one that will
                // not open restores nothing.
                if (durable != null) {
                    if (!reindexBook(
                            durable,
                            book.url,
                            modifiedAt = null,
                            previousWorkId = book.workId,
                            previousAuthor = book.author,
                            previousIdentityAuthor = book.identityAuthor,
                            adopt = durable,
                            replaceStaleBinding = staleBinding,
                        ) && !keepsWorking
                    ) {
                        // A copy made just for this restore is not
                        // referenced by anything once the restore is
                        // refused, so it goes rather than lingering
                        // unreachable in the app's storage.
                        dropCopiedFile(durable)
                    }
                }
            }
            return@withLock bookDao.getByUrl(book.url) ?: book
        }

        // A real file is already as permanent as the library is, and a
        // grant that survives is just as good. Either way the book is
        // indexed where it lies rather than copied.
        val keepsWorking = incoming.toString().startsWith("file:") || persistPermission(uri)
        if (keepsWorking) return@withLock indexBook(incoming, source = null)

        val copied = copyIntoLibrary(uri) ?: return@withLock null
        // Content addressing makes this idempotent: the same file opened
        // twice lands on the same path, so the second time finds the row
        // the first one made instead of shelving the book again.
        bookDao.getByUrl(copied.toString())?.let { return@withLock it }
        indexBook(copied, source = null)
    }

    /**
     * Whether this URI can still be read once the task that granted it
     * is gone. Only the sender can make that possible, so being refused
     * is the ordinary case and not worth a warning.
     */
    private fun persistPermission(uri: Uri): Boolean =
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }.onFailure {
            Log.i(TAG, "The grant on $uri cannot be persisted; copying the book instead")
        }.isSuccess

    /**
     * Copies a book into the app's own storage, named after the digest
     * of its contents, and returns where it landed.
     *
     * It is spooled to a temporary file first because the name is not
     * known until the last byte has been read. A file that is already
     * there is the same book by definition, so the copy is dropped.
     */
    private suspend fun copyIntoLibrary(uri: Uri): AbsoluteUrl? = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "books").apply { mkdirs() }
        val spool = File.createTempFile("import", ".part", dir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val read = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    spool.outputStream().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val n = input.read(buffer)
                            if (n <= 0) break
                            digest.update(buffer, 0, n)
                            output.write(buffer, 0, n)
                        }
                    }
                    true
                } ?: false
            }.getOrElse {
                Log.w(TAG, "Could not read $uri to bring it into the library", it)
                false
            }
            if (!read) return@withContext null

            val target = File(dir, importedFileName(digest.digest()))
            if (target.exists()) {
                spool.delete()
            } else if (!spool.renameTo(target)) {
                Log.w(TAG, "Could not put the imported book at $target")
                return@withContext null
            }
            Uri.fromFile(target).toAbsoluteUrl()
        } finally {
            if (spool.exists()) spool.delete()
        }
    }

    /**
     * Removes a file that [copyIntoLibrary] made and nothing came to
     * reference. Only a `file:` URL in the app's own storage qualifies.
     */
    private fun dropCopiedFile(url: AbsoluteUrl) {
        val text = url.toString()
        if (!text.startsWith("file:")) return
        runCatching { File(java.net.URI(text)).delete() }
            .onFailure { Log.w(TAG, "Could not drop the copied book at $url", it) }
    }

    /** Repairs a local shelf label only when its stored identity is still in the EPUB. */
    suspend fun refreshAuthor(
        url: String,
        primaryAuthors: List<String>,
        publication: Publication,
    ) {
        if (ServerKind.isRemoteUrl(url)) return
        val book = bookDao.getByUrl(url) ?: return
        val expectedIdentity = book.identityAuthor ?: book.author
        if (!epubAuthorIdentityMatches(publication, expectedIdentity)) return
        bookDao.updateAuthor(url, primaryAuthors.joinToString(", ").ifBlank { null })
    }

    private fun Publication.identityAuthor(): String? =
        metadata.authors.joinToString(", ") { it.name }.ifBlank { null }

    suspend fun markOpened(url: String) {
        bookDao.touchLastOpened(url, System.currentTimeMillis())
    }

    /** Indexes the metadata that only becomes available once a download is on the device. */
    suspend fun indexDownloadedFile(fileUrl: AbsoluteUrl, identity: String, downloadedAt: Long) {
        val asset = assetRetriever.retrieve(fileUrl).getOrElse { return }
        val publication = publicationOpener.open(asset, allowUserInteraction = false)
            .getOrElse {
                asset.close()
                return
        }
        // The cover is drawn beside the final file and moved into place
        // only if this download is still the book's, so a read that lost
        // a race with a newer download cannot paint over its cover.
        val staged = File(coverFile(identity).path + ".$downloadedAt.tmp")
        try {
            val series = seriesOf(publication)
            val cover = saveCover(publication, identity, staged)
            bookRemoval.fileMetadataRead(
                identity,
                fileMetadataRow(identity, publication, fileUrl, null),
                downloadedAt,
            ) {
                bookDao.fillSeriesFromFile(identity, series.name, series.index)
                val target = coverFile(identity)
                if (cover != null && staged.renameTo(target)) bookDao.setCoverPath(identity, target.absolutePath)
            }
        } finally {
            staged.delete()
            publication.close()
        }
    }

    /**
     * Which surviving watched folder still contains each book.
     *
     * Three sources of truth, best first, because the cost of being
     * wrong here is a deleted book and the reading behind it:
     *
     * 1. [DocumentsContract.isChildDocument], the provider's own answer.
     *    Q and later only, and only ever a "yes": the default
     *    `DocumentsProvider` implementation returns false, so a denial
     *    cannot be told from a provider that never implemented the
     *    question. See [askProvider].
     * 2. Walking the trees it would not answer for. Slower, but true
     *    whatever shape that provider's document ids take.
     * 3. Comparing the ids, for a tree that would neither answer nor be
     *    read. That one is a guess and is documented as such.
     *
     * A book none of those placed, while a tree of its own provider
     * would not be read, maps to null: kept, but claimed by nothing.
     * Only a tree that was read to the bottom and did not have the book
     * is evidence that it is gone.
     */
    private suspend fun folderHoldingDocuments(
        bookUrls: List<String>,
        folderUrls: List<String>,
    ): Map<String, String?> {
        if (bookUrls.isEmpty() || folderUrls.isEmpty()) return emptyMap()

        val held = mutableMapOf<String, String?>()
        val toWalk: List<String>
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val refused = linkedSetOf<String>()
            for (bookUrl in bookUrls) {
                val answer = askProvider(bookUrl, folderUrls)
                answer.held?.let { held[bookUrl] = it }
                refused += answer.unanswered
            }
            // Only the trees whose provider did not say yes need walking.
            toWalk = folderUrls.filter { it in refused }
        } else {
            // Before Q there is no provider-backed containment query at
            // all, so every surviving tree has to be walked.
            toWalk = folderUrls
        }

        val unresolved = bookUrls.filterNot { it in held }
        if (unresolved.isEmpty() || toWalk.isEmpty()) return held

        val (walked, unreadable) = enumerateHolders(unresolved, toWalk)
        held += walked

        // What is left was neither answered for nor readable. Comparing
        // ids is the only thing still available, and it is a guess: a
        // provider need not name a document after the path to it. It is
        // made anyway because the alternative is deleting a book, and its
        // reading, on no evidence at all.
        for (bookUrl in bookUrls) {
            if (bookUrl in held) continue
            val home = folderContainingDocument(bookUrl, unreadable)
            when {
                home != null -> held[bookUrl] = home
                // An opaque-id provider is exactly the one that declines
                // the query, so the guess above is weakest where it is
                // most needed. A tree that would not be read has not said
                // the book is gone, so the row stays — but under no
                // folder, because naming one would be picking a tree out
                // of the air. A book filed under the wrong tree is pruned
                // by the first complete scan of it and re-added by a scan
                // of the right one, under a new URL, which costs the
                // reader their sessions and strands their place and their
                // marks on the old one. Belonging to nothing costs a
                // stale row, and [readopt] takes it back the moment a
                // scan actually finds the file.
                sameProvider(bookUrl, unreadable).isNotEmpty() -> held[bookUrl] = null
            }
        }
        return held
    }

    /** The trees [bookUrl]'s own provider serves; ids mean nothing across two. */
    private fun sameProvider(bookUrl: String, folderUrls: List<String>): List<String> {
        val authority = contentAuthority(bookUrl) ?: return emptyList()
        return folderUrls.filter { contentAuthority(it) == authority }
    }

    /**
     * What the book's provider says about each surviving tree.
     *
     * Only a `true` is an answer. `DocumentsProvider.isChildDocument`
     * returns false by default, so a provider that never implemented
     * containment denies every tree in exactly the words of one that
     * looked and did not find the book — and there is no telling the
     * two apart from here. A "no" therefore counts as no answer, and
     * the tree is walked instead; a "yes" is proof, and saves the walk.
     *
     * Split out so the API guard sits on a function lint can see, and so
     * the decision itself stays in [askHoldingFolder], where it is a pure
     * function with tests.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun askProvider(bookUrl: String, folderUrls: List<String>): Containment {
        val resolver = context.contentResolver
        // No id to ask about is not an answer either: every tree of this
        // book's provider stays open, to be walked rather than written off.
        val docId = documentId(bookUrl)
            ?: return askHoldingFolder(bookUrl, folderUrls) { null }
        return askHoldingFolder(bookUrl, folderUrls) { folderUrl ->
            val treeUri = Uri.parse(folderUrl)
            runCatching {
                val treeRoot = DocumentsContract.buildDocumentUriUsingTree(
                    treeUri,
                    DocumentsContract.getTreeDocumentId(treeUri),
                )
                val underTree = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                DocumentsContract.isChildDocument(resolver, treeRoot, underTree)
            }.getOrNull()?.takeIf { it }
        }
    }

    /**
     * Which of [folderUrls] holds each book, by walking them.
     *
     * Authoritative whatever shape a provider's document ids take, which
     * is what makes it the right answer for a provider that will not
     * answer `isChildDocument`. Comparing the identities the walk
     * actually returned is the point: SAF document ids are opaque and
     * must not be read as slash-separated paths.
     *
     * The trees that could not be read to the bottom come back alongside,
     * because a book missing from one of those has not been ruled out.
     */
    private fun enumerateHolders(
        bookUrls: List<String>,
        folderUrls: List<String>,
    ): Pair<Map<String, String>, List<String>> {
        val booksByIdentity = bookUrls.mapNotNull { bookUrl ->
            documentIdentity(bookUrl)?.let { it to bookUrl }
        }.groupBy({ it.first }, { it.second })
        val held = mutableMapOf<String, String>()
        val unreadable = mutableListOf<String>()
        for (folderUrl in folderUrls) {
            val scanned = findEpubs(Uri.parse(folderUrl))
            // What the walk did find still counts; only its silences are
            // untrustworthy, so a partial listing is used *and* fallen
            // back over for the books it never mentioned.
            if (scanned !is FolderScan.Complete) unreadable += folderUrl
            for (file in scanned.files) {
                val foundUrl = file.uri.toAbsoluteUrl()?.toString() ?: continue
                val identity = documentIdentity(foundUrl) ?: continue
                for (bookUrl in booksByIdentity[identity].orEmpty()) {
                    val previous = held[bookUrl]
                    if (previous == null ||
                        documentIdLength(folderUrl) > documentIdLength(previous)
                    ) {
                        held[bookUrl] = folderUrl
                    }
                }
            }
        }
        return held to unreadable
    }

    private suspend fun scanFolder(treeUri: Uri) = withContext(Dispatchers.IO) {
        val folderUrl = treeUri.toString()
        // Re-adding a folder writes a new `addedAt`, so it tells this walk
        // apart from one of a folder that was removed and added back.
        val generation = folderDao.getAll().firstOrNull { it.url == folderUrl }?.addedAt
            ?: return@withContext
        // What the folder held before the walk. Only these rows can be
        // judged by its silences: one indexed or relinked while it ran
        // was never in question.
        val before = bookDao.booksForSource(folderUrl)
        val scanned = findEpubs(treeUri)
        noteReachability(folderUrl, generation, scanned)
        if (scanned is FolderScan.Unreachable) return@withContext
        importLock.withLock {
            // Walking the folder takes long enough for it to have been
            // removed in the meantime, and shelving the walk's results
            // then would file books under a folder nothing watches any
            // more: never scanned again, and never pruned.
            if (folderDao.getAll().none { it.url == folderUrl && it.addedAt == generation }) return@withLock
            shelve(treeUri, scanned.files, pruneFrom = before.takeIf { scanned is FolderScan.Complete })
        }
    }

    private fun noteReachability(folderUrl: String, generation: Long, scanned: FolderScan) {
        unreachableWalks.update {
            if (scanned is FolderScan.Unreachable) it + (folderUrl to generation) else it - folderUrl
        }
    }

    private suspend fun shelve(treeUri: Uri, found: List<ScannedEpub>, pruneFrom: List<Book>?) {
        // Everything on the shelf, read once. Looking each file up as it
        // was met meant a query per book per scan, on every cold start.
        val shelf = bookDao.allOnce()
        // Keyed by the file each row opens. A moved book keeps its URL
        // but reads from somewhere else, and it is that file a walk meets.
        val knownBooks = shelf.associateBy { if (it.relocatedFrom(it.url)) it.effectiveFile else it.url }
        // The same file under its other spelling: what a duplicate entry
        // made by an older version looks like.
        val byIdentity = knownBooks.entries.groupBy({ documentIdentity(it.key) }, { it.value })
        val relocated = shelf.filter { it.relocatedFrom(it.url) }.associateBy { it.url }
        val foundUrls = mutableSetOf<String>()
        val duplicates = mutableListOf<String>()

        for (file in found) {
            val url = file.uri.toAbsoluteUrl()
            if (url == null) {
                Log.w(TAG, "Skipping EPUB with unparseable URI: ${file.uri}")
                continue
            }
            val urlText = url.toString()
            val moved = relocated[urlText]
            if (moved != null) {
                // A file at the address a moved book used to have. The
                // row's URL is unique and its reading belongs to the book
                // it now opens elsewhere, so the file is neither shelved
                // over it nor read into it. Only the same work may bring
                // the row back under this folder.
                val sameWork = moved.workId != null && workIdOfFile(url) == moved.workId
                if (sameWork && knownBooks[moved.effectiveFile] == moved) {
                    readopt(moved, treeUri, urlText)
                    foundUrls += moved.url
                } else {
                    Log.i(TAG, "Skipping a file at a moved book's old address: $urlText")
                }
                continue
            }
            val identity = documentIdentity(urlText)
            foundUrls += urlText
            val existing = knownBooks[urlText]
            existing?.let { foundUrls += it.url }
            val aliases = identity
                ?.let { id -> byIdentity[id].orEmpty().filter { it.url != urlText && it.url != existing?.url } }
                .orEmpty()
            // A row under the file's other spelling must survive this
            // scan whatever its source says, or adopting it below would
            // hand the book to a row that the pruning then deletes.
            aliases.forEach { foundUrls += it.url }
            when {
                existing != null -> {
                    // Any other spelling of a file the shelf already has
                    // under this one is a duplicate an older version left.
                    // Not one the reader took off the shelf, though:
                    // that entry is theirs to put back, and deleting it
                    // here would take it off the hidden list too.
                    aliases.filterNot { it.hidden }.forEach { duplicates += it.url }
                    // The folder this book came from was removed and has
                    // been added again. Nothing else would ever put the
                    // row back: it belongs to no folder, so no scan
                    // reaches it, and an uploaded one was demoted to
                    // REMOTE and would only ever offer a download of the
                    // file already sitting here.
                    readopt(existing, treeUri, urlText)
                    // The path is the same but the file behind it is not, so the
                    // title and cover we cached are no longer the book's.
                    if (file.modifiedAt != null && existing.fileModifiedAt != file.modifiedAt) {
                        reindexBook(
                            openableUrl = url,
                            bookUrl = existing.url,
                            modifiedAt = file.modifiedAt,
                            previousWorkId = existing.workId,
                            previousAuthor = existing.author,
                            previousIdentityAuthor = existing.identityAuthor,
                            sizeBytes = file.sizeBytes,
                        )
                    } else if (existing.source == null && !existing.fileMetadataChecked) {
                        // Removing the folder dropped what the file said
                        // about itself. The same file is back, so read it
                        // now rather than on the next launch.
                        readFileMetadata(existing.url, url, file.sizeBytes)
                    }
                }
                // The file is on the shelf already, under the name the
                // single-file picker gave it. That row *is* the book —
                // its URL is what the reader's place, marks and time all
                // hang off — so the scan takes it as the entry for this
                // file instead of adding a second one. Shelving the
                // scanned spelling and then tidying up afterwards would
                // only work while the picked entry had nothing on it,
                // which is exactly the entry that has been read.
                aliases.isNotEmpty() -> {
                    val alias = aliases.first()
                    // The entry keeps its URL but joins the folder, so
                    // that it is pruned when the file goes and goes with
                    // the folder when that is removed. A book picked by
                    // hand belongs to nothing and would otherwise be
                    // left behind by both.
                    //
                    // Only when it belongs to nothing. Two watched
                    // folders can hold the same file — one inside the
                    // other, most obviously — and taking the book off
                    // whichever scanned first would let removing that
                    // folder delete a book the other still holds.
                    //
                    // The same door as the exact-URL branch, because a
                    // folder removal orphans a row under the spelling it
                    // had then: adding the child of a removed parent
                    // reaches that row here rather than there, and
                    // joining the folder without taking the file back
                    // would leave an uploaded book offering a download
                    // of the file it is standing on.
                    readopt(alias, treeUri, urlText)
                    if (file.modifiedAt != null && alias.fileModifiedAt != file.modifiedAt) {
                        reindexBook(
                            openableUrl = url,
                            bookUrl = alias.url,
                            modifiedAt = file.modifiedAt,
                            previousWorkId = alias.workId,
                            previousAuthor = alias.author,
                            previousIdentityAuthor = alias.identityAuthor,
                            sizeBytes = file.sizeBytes,
                        )
                    } else if (alias.source == null && !alias.fileMetadataChecked) {
                        readFileMetadata(alias.url, url, file.sizeBytes)
                    }
                }
                else -> indexBook(url, source = treeUri.toString(), file.modifiedAt, file.sizeBytes)
            }
        }

        // Only what the walk could actually account for. A directory that
        // refused to be read leaves its books unseen, and deleting a book
        // because a folder would not say it is still there is the whole
        // mistake this scan must not make. Even a complete walk only
        // removes entries with nothing on them: a file gone from here has
        // as often been moved, and the missing-books review can still
        // hand a moved file to the entry holding its reading.
        if (pruneFrom != null) {
            val kept = bookRemoval.pruneMissing(pruneFrom.filter { it.url !in foundUrls })
            if (kept.isNotEmpty()) Log.i(TAG, "Kept ${kept.size} missing books with reading on them")
        }
        bookRemoval.dropUntouchedDuplicates(duplicates)
    }

    /**
     * Puts a row that a folder removal orphaned back under this folder.
     *
     * Removing a watched folder leaves the books it held with no source,
     * and an uploaded one as [DownloadState.REMOTE] besides. The file is
     * in front of us again, so the row rejoins the folder rather than
     * going on offering a download of a book that is already here. Only a
     * row that belongs to nothing is claimed: one already looked after by
     * another watched folder stays with it.
     */
    private suspend fun readopt(existing: Book, treeUri: Uri, fileUrl: String) {
        // Only a row that belongs to nothing. One still looked after by
        // another watched folder stays with it, and a download the reader
        // removed by hand stays removed.
        if (existing.source != null) return
        bookDao.setSource(existing.url, treeUri.toString())
        val local = existing.localUri
        when {
            local == null -> if (existing.downloadState != DownloadState.DOWNLOADED) {
                bookDao.setDownloadState(existing.url, DownloadState.DOWNLOADED, null)
            }
            // A moved book left reading through a folder that was removed:
            // this folder's spelling of the file is the one it may read now.
            treeOf(local) != null -> bookDao.setDownloadState(
                existing.url,
                DownloadState.DOWNLOADED,
                fileUrl.takeIf { it != existing.url },
                existing.downloadedAt,
            )
            // A copy of its own still opens without any folder.
            else -> Unit
        }
    }

    private class ScannedEpub(val uri: Uri, val modifiedAt: Long?, val sizeBytes: Long?)

    /**
     * A folder's EPUBs, and how far the walk got.
     *
     * [Incomplete] is a walk where a directory inside the tree would not be
     * queried. The files are still the files; only the *absence* of a
     * file becomes unsafe to act on. [Unreachable] is a folder that did
     * not open at all, which is not the same as it being empty.
     */
    private sealed interface FolderScan {
        val files: List<ScannedEpub>

        data object Unreachable : FolderScan {
            override val files: List<ScannedEpub> = emptyList()
        }

        class Incomplete(override val files: List<ScannedEpub>) : FolderScan
        class Complete(override val files: List<ScannedEpub>) : FolderScan
    }

    /**
     * Walks a folder with one query per directory, or [FolderScan.Unreachable]
     * when the folder cannot be opened at all.
     *
     * `DocumentFile` answers every question about a file — its name, its
     * type, when it changed — with a ContentResolver round trip of its
     * own, which made scanning cost four or five IPC calls per file.
     * Asking the provider for its children with a projection gets the
     * whole directory in one go.
     *
     * Unreachable rather than empty on failure, because the two mean opposite
     * things to the caller: an empty folder prunes every book that came
     * from it, and a folder that would not open must prune nothing.
     *
     * A folder that opened but could not be read to the bottom is the
     * same hazard in miniature, so the walk reports whether it reached
     * everything. What it did find is true and worth having; what it
     * missed must not be mistaken for books that have gone. A directory
     * that would not be queried is one way to fall short; a cursor that
     * arrives while the provider is still fetching is the other, and a
     * cloud provider's first answer routinely is one.
     */
    private fun findEpubs(treeUri: Uri): FolderScan {
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val found = mutableListOf<ScannedEpub>()
        var complete = true
        var opened = false

        fun walk(documentId: String, root: Boolean = false) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
            val cursor = runCatching {
                context.contentResolver.query(children, projection, null, null, null)
            }.onFailure {
                Log.w(TAG, "Could not query folder children $children", it)
            }.getOrNull()
            if (cursor == null) {
                Log.w(TAG, "Null cursor querying folder children $children")
                // A directory that would not answer is not an empty one.
                // Saying so here is what stops the walk's shortfall being
                // read as books that are no longer on disk.
                complete = false
                return
            }
            if (root) opened = true
            cursor.use {
                // A provider that is still fetching hands back what it
                // has so far and says so in the cursor's extras, and one
                // that hit trouble reports that the same way. The rows
                // are real either way; their absence is not.
                val extras = it.extras
                if (extras != null &&
                    (
                        extras.getBoolean(DocumentsContract.EXTRA_LOADING) ||
                            extras.containsKey(DocumentsContract.EXTRA_ERROR)
                        )
                ) {
                    complete = false
                }
                val idCol = it.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                if (idCol < 0) {
                    Log.w(TAG, "Folder cursor missing document_id column for $children")
                    complete = false
                    return
                }
                val nameCol = it.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = it.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                if (nameCol < 0 || mimeCol < 0) {
                    Log.w(TAG, "Folder cursor missing display_name or mime_type column for $children")
                    complete = false
                }
                val modifiedCol = it.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val sizeCol = it.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                while (it.moveToNext()) {
                    val id = it.getString(idCol) ?: continue
                    val name = if (nameCol >= 0) it.getString(nameCol).orEmpty() else ""
                    val mime = if (mimeCol >= 0) it.getString(mimeCol) else null
                    when {
                        mime == DocumentsContract.Document.MIME_TYPE_DIR -> walk(id)
                        mime == "application/epub+zip" ||
                            name.endsWith(".epub", ignoreCase = true) -> {
                            val modifiedAt = (
                                if (modifiedCol < 0 || it.isNull(modifiedCol)) 0L else it.getLong(modifiedCol)
                                ).takeIf { at -> at > 0 }
                            val sizeBytes =
                                if (sizeCol < 0 || it.isNull(sizeCol)) null else it.getLong(sizeCol)
                            found += ScannedEpub(
                                DocumentsContract.buildDocumentUriUsingTree(treeUri, id),
                                modifiedAt,
                                sizeBytes,
                            )
                        }
                    }
                }
            }
        }

        val rootId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }
            .onFailure { Log.w(TAG, "Could not resolve tree document id for $treeUri", it) }
            .getOrNull() ?: return FolderScan.Unreachable
        walk(rootId, root = true)
        Log.i(TAG, "Scanned folder $treeUri: ${found.size} EPUBs (complete=$complete, opened=$opened)")
        return when {
            !opened -> FolderScan.Unreachable
            complete -> FolderScan.Complete(found)
            else -> FolderScan.Incomplete(found)
        }
    }

    /**
     * Re-reads a file that changed on disk.
     *
     * The library row stays, so a book rewritten in place keeps your
     * place in it, everything you marked in it and when you added it.
     * If the file turns out to hold a different book, none of that
     * describes anything that is still there, so it goes.
     *
     * Returns whether the file could be read at all; nothing is written
     * when it could not. A restore through [adopt] also returns false
     * when the book gained a file before it could be adopted.
     */
    private suspend fun reindexBook(
        openableUrl: AbsoluteUrl,
        bookUrl: String,
        modifiedAt: Long?,
        previousWorkId: String?,
        previousAuthor: String?,
        previousIdentityAuthor: String?,
        sizeBytes: Long? = null,
        adopt: AbsoluteUrl? = null,
        replaceStaleBinding: Boolean = false,
    ): Boolean {
        val before = bookDao.getByUrl(bookUrl)
        // Adopting is for the book with no file its caller found, unless the
        // caller explicitly asked to replace a stale binding whose file is gone.
        val fileBefore = if (adopt != null && !replaceStaleBinding) null else before?.openableUrl
        val downloadedAt = before?.downloadedAt
        val asset = assetRetriever.retrieve(openableUrl).getOrElse { return false }
        val publication = publicationOpener.open(asset, allowUserInteraction = false)
            .getOrElse {
                asset.close()
                return false
            }
        // Staged like a download's cover, and moved into place only by
        // a write that still finds the file it was read from.
        val staged = File(coverFile(bookUrl).path + ".${System.nanoTime()}.tmp")
        try {
            val title = publication.metadata.title
                ?: openableUrl.filename?.removeSuffix(".epub")
                ?: "Untitled"
            val author = (primaryEpubAuthors(publication) ?: publication.metadata.authors.map { it.name })
                .joinToString(", ").ifBlank { null }
            // Keep fallback identity only while its author remains in the OPF.
            val indexedWorkId = workIdOf(
                publication.metadata.identifier,
                title,
                publication.identityAuthor(),
            )
            val previousIdentityForMetadata = previousIdentityAuthor ?: previousAuthor
            val previousWorkIdForMetadata = workIdOf(
                publication.metadata.identifier,
                title,
                previousIdentityForMetadata,
            )
            val preservePreviousIdentity = previousWorkIdForMetadata == previousWorkId &&
                (previousIdentityForMetadata.isNullOrBlank() ||
                    epubAuthorIdentityMatches(publication, previousIdentityForMetadata))
            val workId = if (preservePreviousIdentity) previousWorkId else indexedWorkId
            val series = seriesOf(publication)
            val cover = saveCover(publication, bookUrl, staged)
            val metadataRow = fileMetadataRow(bookUrl, publication, openableUrl, sizeBytes)
            val write: suspend () -> Unit = {
                val target = coverFile(bookUrl)
                bookDao.refreshIndexedFile(
                    url = bookUrl,
                    title = title,
                    author = author,
                    coverPath = target.absolutePath.takeIf { cover != null && staged.renameTo(target) },
                    fileModifiedAt = modifiedAt,
                    workId = workId,
                    identityAuthor = if (preservePreviousIdentity) {
                        previousIdentityForMetadata.orEmpty()
                    } else {
                        publication.identityAuthor().orEmpty()
                    },
                    seriesName = series.name,
                    seriesIndex = series.index,
                )
                // A restored file is adopted in the same write as its
                // details, so the read is not refused for a book that
                // has no file yet.
                if (adopt != null) {
                    bookDao.setDownloadState(bookUrl, DownloadState.DOWNLOADED, adopt.toString())
                    if (replaceStaleBinding) bookDao.setSource(bookUrl, null)
                }
                bookRemoval.fileMetadataRead(bookUrl, metadataRow, if (adopt != null) null else downloadedAt)
            }
            // Together, or a crash between the two leaves the new
            // modification time beside the old file's details, and
            // nothing would read the file again.
            var written = false
            bookRemoval.together {
                // A book removed, or whose file was removed or replaced,
                // while this one was being read is left alone: what was
                // read no longer describes it, and its reading state
                // must not be cleared on the strength of a stale file.
                val now = bookDao.getByUrl(bookUrl)
                if (now == null || now.openableUrl != fileBefore || now.downloadedAt != downloadedAt) {
                    return@together
                }
                written = true
                // Cleanup first, then the new description: the old
                // work's state goes and the new file's fields are
                // written over what is left, so nothing cleared for the
                // old book can take the new one with it.
                if (!isSameWork(previousWorkId, workId)) {
                    Log.i(TAG, "A different book took over a path; starting it fresh")
                    bookRemoval.contentReplaced(bookUrl, then = write)
                } else {
                    write()
                }
            }
            // A restore that wrote nothing adopted nothing either.
            return written || adopt == null
        } finally {
            staged.delete()
            publication.close()
        }
    }

    private suspend fun indexBook(
        url: AbsoluteUrl,
        source: String?,
        modifiedAt: Long? = null,
        sizeBytes: Long? = null,
    ): Book? {
        val asset = assetRetriever.retrieve(url).getOrElse {
            Log.w(TAG, "Could not retrieve book asset $url: ${it.toDebugDescription()}")
            return null
        }
        val publication = publicationOpener.open(asset, allowUserInteraction = false)
            .getOrElse {
                Log.w(TAG, "Could not open book publication $url: ${it.toDebugDescription()}")
                asset.close()
                return null
            }
        return try {
            val title = publication.metadata.title
                ?: url.filename?.removeSuffix(".epub")
                ?: "Untitled"
            val author = (primaryEpubAuthors(publication) ?: publication.metadata.authors.map { it.name })
                .joinToString(", ").ifBlank { null }
            val series = seriesOf(publication)
            val book = Book(
                url = url.toString(),
                title = title,
                author = author,
                fileTitle = title,
                fileAuthor = author,
                coverPath = saveCover(publication, url.toString()),
                source = source,
                addedAt = System.currentTimeMillis(),
                lastOpenedAt = null,
                fileModifiedAt = modifiedAt,
                workId = workIdOf(publication.metadata.identifier, title, publication.identityAuthor()),
                identityAuthor = publication.identityAuthor().orEmpty(),
                seriesName = series.name,
                seriesIndex = series.index,
                fileSeriesName = series.name,
                fileSeriesIndex = series.index,
                seriesChecked = true,
            )
            val id = bookDao.upsert(book)
            bookRemoval.fileMetadataRead(book.url, fileMetadataRow(book.url, publication, url, sizeBytes), book.downloadedAt)
            book.copy(id = id, fileMetadataChecked = true)
        } finally {
            publication.close()
        }
    }

    /**
     * What the file itself says about its series.
     *
     * Readium has already done the awkward part: EPUB 3 states this with
     * a collection of type `series` and a group position, calibre wrote
     * it for years as two bare `calibre:series` meta tags, and both
     * arrive here as the same list. Which matters, because a library
     * exported from calibre is exactly the library this feature is for.
     *
     * Only the first series is kept. A book can declare several, but the
     * shelf has one place to put it and the first is the one calibre and
     * every EPUB tool writes as the real one.
     */
    private fun seriesOf(publication: Publication): SeriesMetadata {
        val series = publication.metadata.belongsToSeries.firstOrNull()
            ?: return SeriesMetadata.None
        val name = series.name.trim().takeIf { it.isNotEmpty() }
            ?: return SeriesMetadata.None
        return SeriesMetadata(name = name, index = series.position)
    }

    /**
     * Reads the series out of books that were indexed before the library
     * knew what a series was.
     *
     * Nothing else will ever look at them: a file is only re-read when
     * its modification time moves, and these have not been touched since
     * the day they arrived. Without this pass the feature is empty on
     * upgrade for every book already on the shelf, which is all of them.
     *
     * A book that was read is marked as checked whatever the answer, so
     * a shelf of standalone novels is walked once and never again. A
     * book that could not be read is left unchecked and skipped for the
     * rest of the pass: a card that was not mounted, or a provider that
     * was busy, is a reason to ask again later, and marking it would
     * hide the book's series for good over a moment's bad luck.
     *
     * The work is done in batches and the reader is not waiting on it:
     * the shelf is already drawn, and series appear on it as the files
     * are read.
     *
     * It runs until there is nothing left rather than stopping at a
     * ceiling. There is only one caller, in the view model's `init`, and
     * that view model outlives every trip out of the library and back,
     * so a run that gave up early would leave the rest of the shelf
     * without series until the process was killed. The pause between
     * batches is what keeps a long catch-up from holding the disk: the
     * cost of a big library is that it takes a while, not that the app
     * is busy while it does.
     */
    suspend fun backfillSeries(batchSize: Int = BACKFILL_BATCH) = withContext(Dispatchers.IO) {
        // Skipping these locally is what stops the pass from claiming
        // the same unreadable batch over and over: they stay unchecked
        // in the database, so the next run does try them again.
        val unreadable = mutableSetOf<String>()
        while (true) {
            // The DAO cannot know which failures belong only to this
            // run, so read past them before filtering. Otherwise a full
            // first page of unavailable files would be returned forever
            // and hide every readable book after it.
            val batch = bookDao.needingSeriesCheck(batchSize + unreadable.size)
                .asSequence()
                .filter { it.url !in unreadable }
                .take(batchSize)
                .toList()
            if (batch.isEmpty()) return@withContext
            for (book in batch) {
                // Cancellation here is ordinary: the library screen went
                // away. What has been read is written, and the next run
                // carries on from the next unchecked book.
                currentCoroutineContext().ensureActive()
                val fileUrl = book.openableUri()?.let { AbsoluteUrl(it) }
                if (fileUrl == null) {
                    // Nothing here to open. It has been looked at as far
                    // as it can be; a download will index it properly.
                    bookDao.fillSeriesFromFile(book.url, null, null)
                    continue
                }
                val series = readSeries(fileUrl)
                if (series == null) {
                    unreadable += book.url
                    continue
                }
                // A download removed or replaced during the read is not
                // the file that was read; the next run reads what is there.
                bookRemoval.together {
                    val now = bookDao.getByUrl(book.url)
                    if (now?.openableUrl == book.openableUrl && now?.downloadedAt == book.downloadedAt) {
                        bookDao.fillSeriesFromFile(book.url, series.name, series.index)
                    }
                }
            }
            delay(BACKFILL_PAUSE_MS)
        }
    }

    /**
     * Repairs author labels on books already on the shelf.
     *
     * Rows from before original EPUB authors were stored have no
     * identity_author. Reading the file updates the shelf label while
     * retaining the old author as the work identity. Unreadable files
     * stay eligible for the next run.
     */
    suspend fun backfillAuthors(batchSize: Int = BACKFILL_BATCH) = withContext(Dispatchers.IO) {
        val skipped = mutableSetOf<String>()
        while (true) {
            val batch = bookDao.needingAuthorCheck(batchSize + skipped.size)
                .asSequence()
                .filter { it.url !in skipped }
                .take(batchSize)
                .toList()
            if (batch.isEmpty()) return@withContext
            for (book in batch) {
                currentCoroutineContext().ensureActive()
                val retry = importLock.withLock {
                    val current = bookDao.getByUrl(book.url)
                        ?.takeIf { it.identityAuthor == null }
                        ?: return@withLock false
                    val fileUrl = current.openableUri()?.let { AbsoluteUrl(it) }
                    fileUrl == null || !reindexBook(
                        openableUrl = fileUrl,
                        bookUrl = current.url,
                        modifiedAt = current.fileModifiedAt,
                        previousWorkId = current.workId,
                        previousAuthor = current.author,
                        previousIdentityAuthor = current.identityAuthor,
                    )
                }
                if (retry) skipped += book.url
            }
            delay(BACKFILL_PAUSE_MS)
        }
    }

    /**
     * Reads each downloaded book's own metadata once, for the details
     * screen, on books indexed before it existed.
     *
     * Runs after the author and series passes rather than beside them,
     * so the three never open the same files at once. Takes the import
     * lock per book and checks the row again under it, because a scan
     * or an import may have read the file, or replaced it, while this
     * pass was waiting. A file that will not open stays unchecked and
     * is tried again on the next launch.
     */
    suspend fun backfillMetadata(batchSize: Int = BACKFILL_BATCH) = withContext(Dispatchers.IO) {
        val unreadable = mutableSetOf<String>()
        while (true) {
            val batch = bookDao.needingMetadataCheck(batchSize + unreadable.size)
                .asSequence()
                .filter { it.url !in unreadable }
                .take(batchSize)
                .toList()
            if (batch.isEmpty()) return@withContext
            for (book in batch) {
                currentCoroutineContext().ensureActive()
                val read = importLock.withLock {
                    val current = bookDao.getByUrl(book.url)
                        ?.takeUnless { it.fileMetadataChecked }
                        ?: return@withLock true
                    val fileUrl = current.openableUri()?.let { AbsoluteUrl(it) } ?: return@withLock false
                    readFileMetadata(current.url, fileUrl)
                }
                if (!read) unreadable += book.url
            }
            delay(BACKFILL_PAUSE_MS)
        }
    }

    private suspend fun readFileMetadata(bookUrl: String, fileUrl: AbsoluteUrl, sizeBytes: Long? = null): Boolean {
        val downloadedAt = bookDao.getByUrl(bookUrl)?.downloadedAt
        val asset = assetRetriever.retrieve(fileUrl).getOrElse { return false }
        val publication = publicationOpener.open(asset, allowUserInteraction = false)
            .getOrElse {
                asset.close()
                return false
            }
        return try {
            bookRemoval.fileMetadataRead(bookUrl, fileMetadataRow(bookUrl, publication, fileUrl, sizeBytes), downloadedAt)
            true
        } finally {
            publication.close()
        }
    }

    /** The `file` row for [publication], or null when it declares nothing worth a row. */
    private suspend fun fileMetadataRow(
        bookUrl: String,
        publication: Publication,
        fileUrl: AbsoluteUrl,
        scannedSize: Long?,
    ): BookMetadata? {
        val snapshot = publication.fileMetadata(
            scannedSize ?: measuredSize(fileUrl),
            primaryEpubAuthors(publication) ?: publication.metadata.authors.map { it.name },
            epubContributors(publication),
        )
        return BookMetadata.of(bookUrl, MetadataSource.FILE, snapshot)
            .takeUnless { it == BookMetadata(bookUrl, MetadataSource.FILE.key) }
    }

    /**
     * The file's size as this device sees it, or null when the provider
     * will not say. A provider query blocks, so it runs on IO here.
     */
    private suspend fun measuredSize(url: AbsoluteUrl): Long? =
        measuredFileSize(context, Uri.parse(url.toString()))

    /**
     * Opens a book only far enough to ask it what series it is in.
     *
     * Null when the file could not be read at all, which is not the same
     * answer as [SeriesMetadata.None] — that one means the book was read
     * and belongs to no series.
     */
    private suspend fun readSeries(url: AbsoluteUrl): SeriesMetadata? {
        val asset = assetRetriever.retrieve(url).getOrElse { return null }
        val publication = publicationOpener.open(asset, allowUserInteraction = false)
            .getOrElse {
                asset.close()
                return null
            }
        return try {
            seriesOf(publication)
        } finally {
            publication.close()
        }
    }

    private suspend fun saveCover(
        publication: Publication,
        identity: String,
        file: File = coverFile(identity),
    ): String? {
        // The whole thing, not just the write. `publication.cover()`
        // reads an entry out of the archive and decodes it, and this is
        // reached from `importBook`, which the library view model
        // launches in `viewModelScope` — so without this the shelf is
        // drawn on the thread doing the decoding.
        return withContext(Dispatchers.IO) {
            val cover = publication.cover()
                ?: declaredSvgCover(publication)
                ?: coverNamedCover(publication)
                ?: return@withContext null
            file.parentFile?.mkdirs()
            runCatching {
                file.outputStream().use { cover.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                file.absolutePath
            }.getOrNull()
        }
    }

    private fun coverFile(identity: String) = File(File(context.filesDir, "covers"), "${sha1Hex(identity)}.jpg")

    /**
     * The cover a book declared, when that cover is a vector.
     *
     * Readium resolves both ways a publication can point at its cover —
     * the EPUB 3 `cover-image` property, and the EPUB 2 `<meta
     * name="cover">` pointer at a manifest id — and both arrive here as
     * `rel=cover`. What it cannot do is draw one: `publication.cover()`
     * ends at `BitmapFactory`, which has never known `image/svg+xml`, so
     * a book whose artwork is an SVG comes back from it with nothing at
     * all, however plainly it said what its cover was.
     *
     * Reached only once that route has come back empty, and ahead of
     * [coverNamedCover], because a declaration is a statement and a
     * filename is a guess.
     */
    private suspend fun declaredSvgCover(publication: Publication): Bitmap? {
        val link = publication.linksWithRel("cover").firstOrNull { it.isSvg } ?: return null
        return svgCover(publication, link.url())
    }

    /**
     * The cover of a book that never says it has one.
     *
     * Readium finds a cover by the two routes a publication can declare
     * it: the EPUB 3 `cover-image` property, and the EPUB 2 `<meta
     * name="cover">` pointer at a manifest id. A book that uses neither
     * has no cover as far as the format is concerned, and some do —
     * their artwork is reachable only because the first page of the
     * book happens to be an XHTML page that displays it. That is why
     * such a book looks fine in a reader and turns up blank on a shelf.
     *
     * So when nothing usable comes back, fall back to the near-universal
     * convention and take an image the book called `cover`. "Nothing
     * usable" is the honest description and it is deliberate: a
     * declaration that points at an entry which is missing or will not
     * decode leaves Readium with no cover either, and falling through to
     * the convention is a better answer than a blank tile. liseur-sync's
     * candidate list behaves the same way for the same reason.
     *
     * It is only ever reached once the declared routes have come back
     * empty, because a declaration is a statement and a filename is a
     * guess. Being a guess is also why the match is exact and why the
     * bytes behind it are treated as hostile: see [isNamedCover] and
     * [decodeBounded].
     *
     * One asymmetry with the server is worth naming: liseur-sync also
     * matches a manifest *id* of `cover`, so it resolves
     * `<item id="cover" href="front.jpg"/>` where this does not.
     * Readium's `Link` does not carry the manifest id, so there is
     * nothing here to match on. The filename is the common case by a
     * long way, and disagreeing costs a cover rather than correctness.
     */
    private suspend fun coverNamedCover(publication: Publication): Bitmap? {
        // Both collections, because Readium splits the manifest into the
        // spine and everything else, and an image is occasionally a
        // spine item. Resource order and then spine order: neither is
        // the manifest's own order, but both are fixed, so a book with
        // two candidates always resolves to the same one.
        //
        // A vector counts as a candidate, and is the only reason the
        // media type is asked about twice: `isBitmap` is the six formats
        // `BitmapFactory` decodes, and an SVG is drawn rather than
        // decoded.
        val link = (publication.resources + publication.readingOrder).firstOrNull {
            (it.mediaType?.isBitmap == true || it.isSvg) && isNamedCover(it.url().filename)
        } ?: return null
        if (link.isSvg) return svgCover(publication, link.url())
        // Off the main thread by the time anything is read or decoded —
        // belt and braces with [saveCover], which already dispatches,
        // because a suspend function that reads and decodes should not
        // depend on its caller to be safe.
        return withContext(Dispatchers.IO) {
            val bytes = readBounded(publication, link.url(), MAX_COVER_BYTES)
            bytes?.let { decodeBounded(it) }
        }
    }

    /**
     * Draws the SVG at [url] as this book's cover.
     *
     * The wrapper case is why the referenced images are read first: a
     * cover SVG is very often a `<svg>` around an `<image>` pointing at
     * the JPEG beside it, and AndroidSVG asks for those through a
     * callback that cannot suspend. Reading them up front turns that
     * callback into a map lookup, which is also what keeps it inside
     * this book — see [SvgImages].
     *
     * An href that will not parse, or names something the book does not
     * contain, is simply not in the map: the page draws without it,
     * which is the same thing a browser does.
     */
    private suspend fun svgCover(publication: Publication, url: Url): Bitmap? =
        withContext(Dispatchers.IO) {
            val bytes = readBounded(publication, url, MAX_SVG_BYTES) ?: return@withContext null
            val images = svgImageHrefs(bytes).mapNotNull { href ->
                val target = runCatching { Url(href)?.let { url.resolve(it) } }.getOrNull()
                    ?: return@mapNotNull null
                val image = readBounded(publication, target, MAX_COVER_BYTES)
                    ?.let { decodeBounded(it) }
                    ?: return@mapNotNull null
                href to image
            }.toMap()
            renderSvgCover(bytes, images)
        }

    /**
     * Reads an entry of the book, or null when it is missing, unreadable
     * or bigger than [cap].
     *
     * The length is asked first and the range is cut to it, because a
     * range that runs past the end of an entry comes back as a decoding
     * failure rather than clamped to what is there — whatever `read`
     * documents. Asking for one byte past the cap, which is the obvious
     * way to tell a file at the limit from one over it, therefore
     * refused every cover small enough to want.
     *
     * An entry that will not say how big it is is refused rather than
     * read. Readium answers a whole-entry read by reading the whole
     * entry, so an archive whose directory understates or omits a size —
     * which an archive chosen by nobody trustworthy can do on purpose —
     * would be reading with no bound at all. A cover is not worth that,
     * and a zip written by anything ordinary states its sizes.
     *
     * Readium calls `length()` a hint that "might not reflect the actual
     * bytes length", so it is a bound and not an answer: the bytes that
     * arrive are measured again.
     */
    private suspend fun readBounded(publication: Publication, url: Url, cap: Long): ByteArray? {
        val resource = publication.get(url) ?: return null
        val bytes = try {
            val length = resource.length().getOrNull()
            if (length == null || length > cap) return null
            resource.read(0 until length).getOrNull()
        } finally {
            resource.close()
        }
        return if (bytes == null || bytes.size > cap) null else bytes
    }

    /**
     * Turns bytes chosen by their name into a bitmap of a sane size.
     *
     * A declared cover was at least pointed at by the book; this one was
     * picked because of what it is called, out of an archive that may
     * have arrived from anywhere. An image header can claim any
     * dimensions it likes, and a few kilobytes of it can ask for
     * gigabytes of pixels, so the header is read on its own first — with
     * `inJustDecodeBounds`, which allocates nothing — and the real
     * decode is subsampled down to something a shelf can use.
     */
    private fun decodeBounded(bytes: ByteArray): Bitmap? = runCatching {
        val header = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, header)
        val sample = coverSampleSize(header.outWidth, header.outHeight) ?: return@runCatching null
        BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )
    }.getOrNull()

    private companion object {
        const val TAG = "local-library"

        /** How many books to claim from the database at a time. */
        const val BACKFILL_BATCH = 32

        /**
         * A breath between batches, so that catching up on a library of
         * thousands stays in the background where it belongs instead of
         * competing with the covers the reader is waiting for.
         */
        const val BACKFILL_PAUSE_MS = 250L

        /**
         * The most encoded bytes worth reading for a guessed cover.
         *
         * Cover artwork runs to a few hundred kilobytes; this is roomy
         * enough that no real book meets it and small enough that a file
         * named `cover.jpg` to be read cannot cost much.
         */
        const val MAX_COVER_BYTES = 16L * 1024 * 1024

        /**
         * The same, for a cover that is an SVG.
         *
         * Smaller than the raster bound because XML is not what it
         * costs: a document becomes a tree several times the size of
         * the bytes it was written as, and a megabyte of cover artwork
         * is already an extravagantly drawn one.
         */
        const val MAX_SVG_BYTES = 4L * 1024 * 1024
    }
}

/** Whether a link points at a vector image rather than a picture of one. */
private val Link.isSvg: Boolean
    get() = mediaType?.matches(MediaType.SVG) == true

/**
 * The most pixels a cover is decoded to.
 *
 * The bound is on area rather than on either edge, because what is
 * being guarded is the allocation: at four bytes a pixel this is 16MB,
 * and an ordinary portrait cover of 1600 by 2400 comes to less, so a
 * real book is decoded whole and only the absurd is brought down.
 */
internal const val MAX_COVER_PIXELS = 2048L * 2048

/**
 * How much to subsample an image of [width] by [height], or null when
 * the header did not describe an image at all.
 *
 * `BitmapFactory` rounds `inSampleSize` down to a power of two, so
 * powers of two are what this returns — asking for 3 and silently
 * getting 2 would put the bound somewhere other than where it reads.
 * A header that could not be parsed leaves the dimensions at -1, which
 * is the null: there is nothing to decode and no point trying. A
 * nonsensical bound is the same answer, because there is no sample size
 * that would satisfy it and looking for one does not end.
 */
internal fun coverSampleSize(width: Int, height: Int, max: Long = MAX_COVER_PIXELS): Int? {
    if (width <= 0 || height <= 0 || max <= 0) return null
    var sample = 1
    // Long, and both edges floored at one: a 100000 by 1 image samples
    // its short edge to zero long before its long edge is small enough,
    // and a zero would make the product look acceptable.
    while ((width / sample).coerceAtLeast(1).toLong() *
        (height / sample).coerceAtLeast(1) > max
    ) {
        sample *= 2
    }
    return sample
}

internal fun sha1Hex(value: String): String =
    MessageDigest.getInstance("SHA-1")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

/**
 * What an imported book is called once it is in the app's own storage.
 *
 * The name is the digest of the bytes, so the same book brought in
 * twice — from a second download, or the same file opened again after
 * the grant on it lapsed — resolves to one file and one shelf entry
 * rather than accumulating copies.
 */
internal fun importedFileName(digest: ByteArray): String =
    digest.joinToString("", postfix = ".epub") { "%02x".format(it) }

internal suspend fun measuredFileSize(context: Context, uri: Uri): Long? = withContext(Dispatchers.IO) {
    runCatching {
        when (uri.scheme) {
            "file" -> uri.path?.let(::File)?.takeIf { it.isFile }?.length()
            "content" -> context.contentResolver.query(
                uri,
                arrayOf(DocumentsContract.Document.COLUMN_SIZE),
                null,
                null,
                null,
            )?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
            else -> null
        }
    }.getOrNull()
}

/**
 * Whether a file inside a book is named as its cover.
 *
 * The extension is dropped before comparing, so `cover.jpg`, `cover.png`
 * and a bare `cover` all answer the same, and the comparison ignores
 * case because the convention is written every way round. The match is
 * deliberately exact after that: `cover-page`, `covers` and
 * `frontcover` are not covers, and a book with several images would
 * otherwise be a lottery.
 *
 * Kept out of the repository, and out of Android, so the rule that
 * decides what a reader sees on the shelf can be tested without a
 * device. It mirrors `coverStem` in liseur-sync.
 */
internal fun isNamedCover(filename: String?): Boolean {
    val name = filename ?: return false
    val dot = name.lastIndexOf('.')
    val stem = if (dot > 0) name.substring(0, dot) else name
    return stem.equals("cover", ignoreCase = true)
}

private val UNINITIALIZED = Any()

/**
 * Shares a latest-state stream across multiple collectors using a single-slot
 * conflated state holder so slow collectors never retain obsolete snapshots.
 */
internal fun <T> Flow<T>.shareLatest(scope: CoroutineScope): Flow<T> =
    stateIn(
        scope,
        SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000, replayExpirationMillis = 0),
        UNINITIALIZED,
    )
        .filter { it !== UNINITIALIZED }
        .map {
            @Suppress("UNCHECKED_CAST")
            it as T
        }
