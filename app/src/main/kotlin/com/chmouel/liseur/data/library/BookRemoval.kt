package com.chmouel.liseur.data.library

import com.chmouel.liseur.data.db.AnnotationSyncDao
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookAnnotationDao
import com.chmouel.liseur.data.db.BookDao
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.db.LibraryFolderDao
import com.chmouel.liseur.data.db.ReadingProgressDao
import com.chmouel.liseur.data.db.ReadingSessionDao
import com.chmouel.liseur.data.db.RemoteStatsDao
import com.chmouel.liseur.data.db.SyncPeerStateDao
import com.chmouel.liseur.data.db.WorkIdentityDao
import com.chmouel.liseur.data.liseursync.workSourceOf
import com.chmouel.liseur.domain.MetadataSource
import com.chmouel.liseur.domain.PersonalEvaluation
import com.chmouel.liseur.domain.WorkIdentifiers
import java.util.Collections
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Removes library books and their reading statistics as one database change.
 *
 * A book row disappears through several routes: direct deletion, folder
 * removal, a rescan, catalog pruning, and account disconnect. Keeping the
 * rule here prevents any one of those routes from leaving orphaned totals.
 * Removing a download and archiving do not call this because both retain the
 * book in the library and deliberately retain its history.
 */
class BookRemoval(
    private val bookDao: BookDao,
    private val sessionDao: ReadingSessionDao,
    private val peerStateDao: SyncPeerStateDao,
    private val identityDao: WorkIdentityDao,
    private val progressDao: ReadingProgressDao,
    private val annotationDao: BookAnnotationDao,
    private val annotationSyncDao: AnnotationSyncDao,
    private val inTransaction: suspend (suspend () -> Unit) -> Unit = { it() },
    private val bookOrbitBindings: com.chmouel.liseur.data.db.BookOrbitBindingDao? = null,
    private val bookOrbitAnnotationAgreementDao: com.chmouel.liseur.data.db.BookOrbitAnnotationAgreementDao? = null,
    private val remoteStatsDao: RemoteStatsDao? = null,
    private val onReadingHistoryRemoved: suspend () -> Unit = {},
    private val uploadRefusalDao: com.chmouel.liseur.data.db.UploadRefusalDao? = null,
    private val aiPreferencesDao: com.chmouel.liseur.data.db.BookAiPreferencesDao? = null,
    private val glossaryDao: com.chmouel.liseur.data.db.GlossaryDao? = null,
    private val metadataDao: com.chmouel.liseur.data.db.BookMetadataDao? = null,
    private val evaluationDao: com.chmouel.liseur.data.db.BookEvaluationDao? = null,
    private val metadataOverrideDao: com.chmouel.liseur.data.db.BookMetadataOverrideDao? = null,
    /** Told inside the transaction of books going, or whose file now holds another book. */
    private val onBooksForgetting: suspend (List<String>) -> Unit = {},
    /** Told the same books again once the outermost transaction committed or rolled back. */
    private val onBooksForgotten: suspend (bookUrls: List<String>, committed: Boolean) -> Unit = { _, _ -> },
    /** Whether a reading tracker holds a choice about the book, which keeps a duplicate. */
    private val trackerKeeps: suspend (String) -> Boolean = { false },
) {
    private val pendingCleanup = MutableStateFlow(emptySet<ForgottenBooks>())

    // Room can expose a replacement at the same URL before the previous files are gone.
    suspend fun awaitCleanup(bookUrl: String) {
        pendingCleanup.first { pending -> pending.none { bookUrl in it.urls } }
    }

    suspend fun deleteByUrls(bookUrls: List<String>, preserveReadingHistory: Boolean = false) {
        if (bookUrls.isEmpty()) return
        var removedSessions = false
        transaction {
            removedSessions = forget(bookUrls, preserveReadingHistory)
        }
        if (removedSessions) onReadingHistoryRemoved()
    }

    /** Removes a watched folder and the books that only came from it. */
    suspend fun deleteFolder(
        folderDao: LibraryFolderDao,
        folderUrl: String,
        rehomedSources: Map<String, String?> = emptyMap(),
    ) {
        var removedSessions = false
        transaction {
            val books = bookDao.booksForSource(folderUrl)
            val bookUrls = books.map { it.url }
            // The source lookup can involve SAF and therefore happens before
            // this call, but applying its answer here keeps the source change
            // and the deletion in one database transaction.
            val rehomed = rehomedSources.filterKeys { it in bookUrls }
                .also { sources ->
                    sources.forEach { (bookUrl, source) -> bookDao.setSource(bookUrl, source) }
                }
            // A null source is a book nothing could be shown to hold while
            // some tree would not be read. It keeps its row and belongs to
            // no folder, so no scan prunes it and the first one that finds
            // the file takes it back.
            val homed = rehomed.filterValues { it != null }.keys
            books
                .filter { (it.remoteUuid != null || it.localUri != null) && it.url !in homed }
                .forEach { book ->
                    // An uploaded local book keeps its stable URL and server
                    // identity, and one with its own openable copy keeps
                    // it, but the released folder no longer makes
                    // the folder's file available.
                    bookDao.setSource(book.url, null)
                    // A copy the app can open on its own is not the
                    // folder's to take away: only a book that was readable
                    // *through* the folder loses its file along with it.
                    if (book.remoteUuid != null && book.localUri == null) {
                        bookDao.setDownloadState(book.url, DownloadState.REMOTE, null)
                        // What was read from that file, and its hash,
                        // left with it.
                        forgetFile(book.url)
                    }
                }
            folderDao.delete(folderUrl)
            removedSessions = forget(
                books
                    // Nothing but the folder's file stood behind these.
                    // A row with a private copy has been kept above,
                    // whether or not it is still linked to a server:
                    // disconnecting an account clears `remote_uuid` and
                    // deliberately leaves the download in place.
                    .filter {
                        it.remoteUuid == null &&
                            it.localUri == null &&
                            it.url !in rehomed.keys
                    }
                    .map { it.url },
            )
        }
        if (removedSessions) onReadingHistoryRemoved()
    }

    suspend fun deleteRemoteNotDownloaded() {
        var removedSessions = false
        transaction {
            val bookUrls = bookDao.remoteNotDownloadedUrls()
            if (bookUrls.isEmpty()) return@transaction
            removedSessions = forget(bookUrls)
        }
        if (removedSessions) onReadingHistoryRemoved()
    }

    /**
     * Takes a downloaded file away and keeps the book.
     *
     * The fingerprint goes with the file. A downloaded book's cache is
     * only as good as the modification time beside it, and a server that
     * replaced the file behind the same id would otherwise be told the
     * old hash for whatever is downloaded next.
     */
    suspend fun downloadRemoved(bookUrl: String) {
        transaction {
            bookDao.setDownloadState(bookUrl, DownloadState.REMOTE, null)
            forgetFile(bookUrl)
        }
    }

    /**
     * Stores what a file said about itself and marks the book as read
     * for it, together, so a crash between the two cannot leave a book
     * marked as read with nothing stored. A null [row] is a file that
     * opened and declared nothing.
     *
     * Nothing is written for a book that was removed, or whose download
     * was, while its file was being read: the row would describe a file
     * the book no longer has. [downloadedAt] is the book's download stamp
     * from before the read, so a download removed and fetched again in
     * the meantime is told apart from the one that was read. [alongside]
     * writes whatever else the read found, under the same check. Returns
     * whether anything was written.
     */
    suspend fun fileMetadataRead(
        bookUrl: String,
        row: com.chmouel.liseur.data.db.BookMetadata?,
        downloadedAt: Long?,
        alongside: suspend () -> Unit = {},
    ): Boolean {
        var stored = false
        transaction {
            val book = bookDao.getByUrl(bookUrl) ?: return@transaction
            if (book.openableUrl == null || book.downloadedAt != downloadedAt) return@transaction
            alongside()
            metadataDao?.let { dao ->
                if (row == null) dao.delete(bookUrl, MetadataSource.FILE.key) else dao.upsert(row)
                bookDao.setFileMetadataChecked(bookUrl, true)
            }
            stored = true
        }
        return stored
    }

    /**
     * Runs [block] in one library transaction. A caller wrapping removals
     * in its own transaction goes through here, so trackers hear of
     * forgotten books only once it commits.
     */
    suspend fun together(block: suspend () -> Unit) {
        transaction(block)
    }

    private suspend fun forgetFile(bookUrl: String) {
        identityDao.forgetFingerprints(listOf(bookUrl))
        identityDao.forgetBookAnnotationReconciliation(bookUrl)
        metadataDao?.delete(bookUrl, MetadataSource.FILE.key)
        bookDao.setFileMetadataChecked(bookUrl, false)
    }

    /**
     * Records a download that has just landed. Whatever was hashed or
     * read before described another set of bytes, so it is forgotten in
     * the same write, and the backfill reads this copy if its own index
     * never finishes.
     */
    suspend fun downloadArrived(bookUrl: String, localUri: String, downloadedAt: Long, fileModifiedAt: Long?) {
        transaction {
            bookDao.markDownloaded(bookUrl, localUri, downloadedAt, fileModifiedAt?.takeIf { it > 0 })
            forgetFile(bookUrl)
        }
    }

    /**
     * Cuts uploaded books loose from a server that no longer has them.
     * The entries and their reading stay; the link goes, and so does the
     * BookOrbit binding, whose recorded digest would otherwise tie the
     * book back to the vanished id on the next sign-in.
     */
    suspend fun unlinkVanishedUploads(bookUrls: List<String>, accountKey: String) {
        if (bookUrls.isEmpty()) return
        bookDao.unlinkFromRemote(bookUrls)
        // Only the account whose catalog lost the book. Another account's
        // binding, kept across a disconnect, is still true of its server.
        bookOrbitBindings?.let { bindings -> bookUrls.forEach { bindings.delete(accountKey, it) } }
    }

    /**
     * Clears out what described the book that used to be at a path,
     * when a different one has taken it over.
     *
     * The library row itself stays — a book rewritten in place keeps its
     * place in the library — but everything that described the old
     * contents goes, because none of it describes what is there now.
     *
     * In one transaction, and that matters more than it looks. The marks
     * and the record of what a sync server was told about them have to
     * go together: an agreement left behind with nothing to agree about
     * is indistinguishable from a reader having deleted a highlight, and
     * the next sync would delete it everywhere.
     *
     * [then] runs inside the same transaction once everything is cleared,
     * so the new contents are written over a clean row or not at all.
     */
    suspend fun contentReplaced(bookUrl: String, then: suspend () -> Unit = {}) {
        var removedSessions = false
        transaction {
            retainEvaluation(bookUrl)
            booksForgotten(listOf(bookUrl))
            progressDao.forget(bookUrl)
            annotationDao.deleteForBook(bookUrl)
            annotationSyncDao.forgetBook(bookUrl)
            removedSessions = sessionDao.countForBook(bookUrl) > 0
            sessionDao.deleteForBook(bookUrl)
            // What a server was told this path held goes too. The
            // fingerprints describe a file that is not there any more,
            // and the alias is a name for the book that used to be. Left
            // standing, the next pass would take the new book for the
            // old one: its highlights would be pushed onto the old
            // work, and the old work's would arrive here and anchor
            // into text that never contained them.
            identityDao.forgetFingerprints(listOf(bookUrl))
            identityDao.forgetAliases(listOf(bookUrl))
            identityDao.forgetAmbiguities(listOf(bookUrl))
            peerStateDao.forgetBooks(listOf(bookUrl))
            // The remote link named the old contents too. Kept, position
            // sync and catalog lookups would address the server's copy of
            // the book that used to be here as if it were the new one.
            bookDao.unlinkFromRemote(listOf(bookUrl))
            bookDao.clearCatalogSize(bookUrl)
            bookOrbitBindings?.clearBook(bookUrl)
            bookOrbitAnnotationAgreementDao?.deleteForBook(bookUrl)
            bookDao.forgetReadingHistory(bookUrl)
            bookDao.clearSeriesForReplacedWork(bookUrl)
            // A server refused the old bytes, and the reader set up
            // translation and narration for the old text and named its
            // characters. None of it is about the book there now.
            uploadRefusalDao?.forgetBook(bookUrl)
            aiPreferencesDao?.forget(bookUrl)
            glossaryDao?.deleteBook(bookUrl)
            // Both sources described the old book. The file row is
            // written again by [then] from the new contents.
            metadataDao?.forget(bookUrl)
            bookDao.setFileMetadataChecked(bookUrl, false)
            if (removedSessions) remoteStatsDao?.clearAll()
            then()
        }
        if (removedSessions) onReadingHistoryRemoved()
    }

    /**
     * Drops entries that are a second name for a book already on the
     * shelf, and only those with nothing on them worth keeping.
     *
     * Earlier versions shelved one file twice whenever it was picked by
     * hand as well as found by a folder scan (issue #147), and those
     * duplicates are still there. A scan can now recognise them, but
     * recognising is not licence to delete: the reader may well have
     * been reading the duplicate — that is where a position opened
     * through `+ -> Add Book` was recorded — and quietly discarding
     * where someone had got to is worse than the duplicate itself. So a
     * row goes only when it holds no reading position, no marks, no
     * agreement with a server about marks, no reading time, and nothing
     * on the row itself either. Anything else is left for the reader to
     * remove by hand.
     *
     * Returns what was actually removed.
     */
    suspend fun dropUntouchedDuplicates(bookUrls: List<String>): List<String> {
        if (bookUrls.isEmpty()) return emptyList()
        val removable = mutableListOf<String>()
        var removedSessions = false
        transaction {
            for (url in bookUrls.distinct()) {
                val book = bookDao.getByUrl(url) ?: continue
                if (blank(book) && untouched(url)) removable += url
            }
            if (removable.isNotEmpty()) removedSessions = forget(removable)
        }
        if (removedSessions) onReadingHistoryRemoved()
        return removable
    }

    /**
     * Drops catalog entries that an upload's adoption would make a second
     * name for [remoteUuid], but only if every one of them is untouched.
     *
     * A catalog pass that ran while a book was on its way up has already
     * shelved the server's copy under its own URL. That row is normally
     * minutes old and empty, and the uploaded entry is the one holding the
     * reading. "Normally" is not "always": the reader can have opened it,
     * downloaded it or marked it in the meantime. So this is all or
     * nothing: if any of them holds anything [dropUntouchedDuplicates]
     * would protect, or a file of its own, none is removed and the caller
     * must not link.
     *
     * [forgetExtra] runs for the removed URLs in the same transaction, for
     * provider state keyed by them. Returns whether the way is clear.
     */
    suspend fun dropUntouchedCatalogDuplicates(
        bookUrls: List<String>,
        remoteUuid: String,
        forgetExtra: suspend (List<String>) -> Unit = {},
    ): Boolean {
        if (bookUrls.isEmpty()) return true
        var clear = false
        var removedSessions = false
        transaction {
            val rows = bookUrls.distinct().mapNotNull { bookDao.getByUrl(it) }
            val removable = rows.all { row ->
                row.remoteUuid == remoteUuid &&
                    row.localUri == null &&
                    row.downloadState == DownloadState.REMOTE &&
                    blank(row.copy(remoteUuid = null, remoteBookId = null)) &&
                    untouched(row.url)
            }
            if (!removable) return@transaction
            val urls = rows.map { it.url }
            if (urls.isNotEmpty()) {
                forgetExtra(urls)
                removedSessions = forget(urls)
            }
            clear = true
        }
        if (removedSessions) onReadingHistoryRemoved()
        return clear
    }

    /**
     * Drops a single duplicate remote catalog stub when SHA-256 adoption is
     * about to link [remoteUuid] onto an unlinked local copy of the same file.
     *
     * Unlike [dropUntouchedCatalogDuplicates], this permits server-originated
     * personal series claims, strictly synced-only reading progress (zero local
     * revisions, overrides, or pending state), clean current-peer sync state,
     * and automatic current-peer work aliases — all of which arrive from the
     * server on an untouched duplicate stub without any reader action.
     *
     * Callers must run this inside [together] alongside the local-row adoption
     * so that a failed adoption rolls back both the deletion and tracker
     * callbacks atomically.
     */
    suspend fun dropCatalogStubForShaAdoption(
        stubUrl: String,
        remoteUuid: String,
        currentPeerId: String?,
    ): Boolean {
        var dropped = false
        var removedSessions = false
        transaction {
            val row = bookDao.getByUrl(stubUrl) ?: return@transaction
            val localSeriesClean = (!row.seriesOverridden && !row.indexOverridden) ||
                row.personalSeriesUpdatedAt != null
            val rowEligible = row.url == stubUrl &&
                row.remoteUuid == remoteUuid &&
                row.browseServerId == null &&
                row.localUri == null &&
                row.downloadState == DownloadState.REMOTE &&
                row.lastOpenedAt == null &&
                row.finishedAt == null &&
                row.archivedAt == null &&
                row.hiddenAt == null &&
                !row.titleOverridden &&
                !row.authorOverridden &&
                !row.descriptionOverridden &&
                !row.coverOverridden &&
                !row.seriesClaimPending &&
                !row.seriesClaimReset &&
                localSeriesClean
            if (!rowEligible) return@transaction

            val progress = progressDao.get(stubUrl)
            val peerState = currentPeerId?.let { peerStateDao.get(stubUrl, it) }
            val importedPeerPositionClean = progress != null &&
                peerState != null &&
                !peerState.isDirty(progress.localRevision) &&
                progress.localRevision == progress.positionRevision &&
                peerState.agreedProgression != null &&
                !peerState.hasPending &&
                !peerState.hasPendingStatus &&
                peerState.statusSentOp == null
            val progressClean = progress == null || (
                progress.statusRevision == 0L &&
                    progress.finishedOverride == 0 &&
                    progress.unreadResetRevision == null &&
                    progress.pendingProgression == null &&
                    progress.pendingStatus == null &&
                    progress.statusRetiredRevision == 0L &&
                    ((progress.localRevision == 0L && progress.positionRevision == 0L) || importedPeerPositionClean)
                )
            if (!progressClean) return@transaction

            val metadataOverridesClean = metadataOverrideDao == null || (
                metadataOverrideDao.owedRevisionCountForBook(stubUrl, currentPeerId) == 0 &&
                    metadataOverrideDao.outstandingSyncCountForBook(stubUrl, currentPeerId) == 0
                )
            val dependentsClean = metadataOverridesClean &&
                (evaluationDao?.countForBook(stubUrl) ?: 0) == 0 &&
                annotationDao.count(stubUrl) == 0 &&
                annotationSyncDao.countForBook(stubUrl) == 0 &&
                sessionDao.countForBook(stubUrl) == 0 &&
                peerStateDao.nonCleanPeerStateCountForBook(stubUrl, currentPeerId) == 0 &&
                identityDao.userOrForeignNamingCountForBook(stubUrl, currentPeerId) == 0 &&
                !trackerKeeps(stubUrl)
            if (!dependentsClean) return@transaction

            if (progress != null) progressDao.forget(stubUrl)
            removedSessions = forget(listOf(stubUrl))
            dropped = true
        }
        if (removedSessions) onReadingHistoryRemoved()
        return dropped
    }

    /**
     * Whether the row itself says nothing that the other one will not.
     *
     * Reading history is not the only thing a duplicate can be carrying.
     * A row that has been uploaded holds the `remote_uuid` that is the
     * only reason the book is not sent a second time; one that was
     * opened, finished, archived or filed into a series by hand holds a
     * decision the reader made. None of that is on the entry this would
     * keep, so none of it may be dropped on the quiet.
     */
    private fun blank(book: Book): Boolean =
        book.remoteUuid == null &&
            book.remoteBookId == null &&
            book.lastOpenedAt == null &&
            book.finishedAt == null &&
            book.archivedAt == null &&
            // A book the reader took off the shelf is a decision of its
            // own, and the one entry they can still act on.
            book.hiddenAt == null &&
            // The flags, not only what they currently produce. Filing a
            // book by hand under the series its file already names looks
            // like nothing was said, and a claim still waiting on a
            // server is a decision even when it has changed nothing yet.
            !book.seriesOverridden &&
            !book.indexOverridden &&
            !book.seriesClaimPending &&
            !book.seriesClaimReset &&
            book.seriesName == book.fileSeriesName &&
            book.seriesIndex == book.fileSeriesIndex

    private suspend fun untouched(bookUrl: String): Boolean =
        progressDao.get(bookUrl) == null &&
            (evaluationDao?.countForBook(bookUrl) ?: 0) == 0 &&
            annotationDao.count(bookUrl) == 0 &&
            annotationSyncDao.countForBook(bookUrl) == 0 &&
            sessionDao.countForBook(bookUrl) == 0 &&
            // What a sync partner has agreed about this entry is state
            // too, and `forget` below would take it with the row.
            peerStateDao.countForBook(bookUrl) == 0 &&
            // So is what a server was persuaded to call it. A rejected
            // low-confidence match is a decision the reader made, and
            // nothing here could work it out again.
            identityDao.namingCountForBook(bookUrl) == 0 &&
            // A tracker edition picked or a book kept off it by hand.
            !trackerKeeps(bookUrl)

    /**
     * Everything keyed by a book URL, in one place.
     *
     * The fingerprints go too. They describe files that are no longer
     * here, and a path that is reused later would otherwise be sent to a
     * server under the hash of whatever used to be at it.
     *
     * What the reader marked is deliberately *not* here, and neither is
     * the record of what a sync server was told about it. Removing a
     * book from this device says nothing about the highlights in it —
     * they are still on the server and still on the other phone — so
     * both are left as they are. Dropping only the agreements would be
     * worse than useless: the book coming back would push every mark
     * again as if it were new.
     */
    private suspend fun forget(bookUrls: List<String>, preserveReadingHistory: Boolean = false): Boolean {
        var removedSessions = false
        bookUrls.distinct().chunked(SQLITE_URL_BATCH_SIZE).forEach { batch ->
            if (!preserveReadingHistory) {
                if (batch.any { sessionDao.countForBook(it) > 0 }) removedSessions = true
                sessionDao.deleteForBooks(batch)
            }
            peerStateDao.forgetBooks(batch)
            if (evaluationDao != null) batch.forEach { retainEvaluation(it) }
            identityDao.forgetFingerprints(batch)
            identityDao.forgetAliases(batch)
            identityDao.forgetAmbiguities(batch)
            bookDao.deleteByUrls(batch)
        }
        booksForgotten(bookUrls.distinct())
        if (removedSessions) remoteStatsDao?.clearAll()
        return removedSessions
    }

    /**
     * Runs [block] in a library transaction. Books forgotten inside it,
     * however deeply nested, are announced to [onBooksForgetting] at once
     * and settled through [onBooksForgotten] when the outermost one ends,
     * so a rollback leaves trackers holding what they held.
     */
    private suspend fun transaction(block: suspend () -> Unit) {
        if (currentCoroutineContext()[ForgottenBooks] != null) return inTransaction(block)
        val forgotten = ForgottenBooks()
        var committed = false
        try {
            withContext(forgotten) { inTransaction(block) }
            committed = true
        } finally {
            if (forgotten.urls.isNotEmpty()) {
                try {
                    onBooksForgotten(forgotten.urls.distinct(), committed)
                } finally {
                    pendingCleanup.update { it - forgotten }
                }
            }
        }
    }

    private suspend fun booksForgotten(bookUrls: List<String>) {
        onBooksForgetting(bookUrls)
        val outer = currentCoroutineContext()[ForgottenBooks]
        if (outer == null) {
            onBooksForgotten(bookUrls, true)
        } else if (bookUrls.isNotEmpty()) {
            outer.urls.addAll(bookUrls)
            pendingCleanup.update { it + outer }
        }
    }

    private class ForgottenBooks : AbstractCoroutineContextElement(ForgottenBooks) {
        companion object Key : CoroutineContext.Key<ForgottenBooks>

        val urls: MutableList<String> = Collections.synchronizedList(mutableListOf())
    }

    private suspend fun retainEvaluation(bookUrl: String) {
        val evaluations = evaluationDao ?: return
        if (evaluations.get(bookUrl, PersonalEvaluation.RATING) == null && evaluations.get(bookUrl, PersonalEvaluation.REVIEW) == null) return
        val book = bookDao.getByUrl(bookUrl)
        val fingerprint = identityDao.fingerprint(bookUrl)?.takeIf { it.fileModifiedAt == book?.fileModifiedAt }
        val identifiers = WorkIdentifiers.of(
            fingerprint?.fingerprint, sourceId = book?.let(::workSourceOf),
            dcIdentifier = WorkIdentifiers.dcFrom(book?.workId, book?.stableTitle, book?.identityAuthor ?: book?.stableAuthor),
            title = book?.stableTitle, author = book?.stableAuthor,
        )
        evaluations.retain(bookUrl, JSONArray().apply {
            identifiers.forEach { put(JSONObject().put("kind", it.kind).put("value", it.value)) }
        }.toString())
    }

    private companion object {
        // Leave headroom below SQLite's 999-variable limit for Android
        // versions that still use the default limit.
        const val SQLITE_URL_BATCH_SIZE = 900
    }
}
