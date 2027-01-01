package com.chmouel.liseur.data.library

import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.remote.ServerKind

/** What a walk of one watched folder could vouch for. */
sealed interface FolderStatus {
    /** The folder itself would not open: deleted, unmounted, or no longer granted. */
    data object Unreachable : FolderStatus

    /** Part of the tree would not be read, so an absence proves nothing. */
    data class Incomplete(val listing: FolderListing) : FolderStatus

    /** Every directory answered, so a file it did not list is not there. */
    data class Complete(val listing: FolderListing) : FolderStatus
}

/** The files a walk met, by URL and by document identity, with their sizes. */
class FolderListing(files: List<Pair<String, Long?>>) {
    private val sizes = files.toMap()
    private val byIdentity = files.mapNotNull { (url, size) -> documentIdentity(url)?.let { it to size } }.toMap()

    operator fun contains(url: String): Boolean =
        url in sizes || documentIdentity(url)?.let { it in byIdentity } == true

    /** The size the provider listed for [url], if it listed the file at all. */
    fun sizeOf(url: String): Long? = sizes[url] ?: documentIdentity(url)?.let { byIdentity[it] }
}

/** Why an entry's file is thought to be gone. */
sealed interface MissingReason {
    data class FolderUnreachable(val folder: String) : MissingReason
    data class NotInFolder(val folder: String) : MissingReason
    data object FileGone : MissingReason
}

/** A shelf entry whose file could not be found, as the review saw it. */
data class MissingBook(val book: Book, val reason: MissingReason)

/** A missing entry and the file that looks like the same book, found elsewhere. */
data class MovedBook(val missing: MissingBook, val copy: Book)

data class MissingReport(
    /** Pairs whose copy can be dropped so the old entry takes over its file. */
    val moves: List<MovedBook>,
    /** Pairs where the copy has reading of its own, so nothing is merged. */
    val conflicts: List<MovedBook>,
    /** Everything else that is missing. */
    val missing: List<MissingBook>,
    val unreachableFolders: Set<String>,
) {
    val isEmpty: Boolean get() = moves.isEmpty() && conflicts.isEmpty() && missing.isEmpty()
}

/** The file a row actually opens: a moved book's new home, or its own URL. */
internal val Book.effectiveFile: String get() = localUri ?: url

/**
 * Whether [url] is where this row used to live rather than where it lives
 * now. Such a row must not be handed whatever file appears at the old
 * address, because its permanent URL is all the old address still is.
 */
internal fun Book.relocatedFrom(url: String): Boolean {
    val local = localUri ?: return false
    return this.url == url && !sameDocument(local, url)
}

/**
 * The entries whose file is probably gone, and why, before anything has
 * been opened to make sure.
 *
 * A remote catalog entry, or one with no file to lose, is never here. An
 * entry under a folder that was only partly read is not either: that
 * walk's silence says nothing. The caller still has to confirm each one
 * by trying to read its file, because a moved book's new home can lie
 * outside the folder that failed.
 */
internal fun missingCandidates(
    shelf: List<Book>,
    folders: Map<String, FolderStatus>,
): List<MissingBook> = shelf.mapNotNull { book ->
    if (ServerKind.isRemoteUrl(book.url) || book.openableUrl == null) return@mapNotNull null
    val source = book.source
    val status = source?.let { folders[it] }
    val reason = when {
        source == null || status == null -> MissingReason.FileGone
        status is FolderStatus.Unreachable -> MissingReason.FolderUnreachable(source)
        status is FolderStatus.Incomplete -> null
        status is FolderStatus.Complete && book.effectiveFile !in status.listing ->
            MissingReason.NotInFolder(source)
        else -> null
    }
    reason?.let { MissingBook(book, it) }
}

/**
 * Missing entries and present ones that claim to be the same work.
 *
 * Both work ids must be there and equal. An absent id matches nothing,
 * because two unrelated books with no identifier would otherwise be
 * treated as one and the reading of one handed to the other.
 */
internal fun moveCandidates(missing: List<MissingBook>, present: List<Book>): List<MovedBook> {
    val byWork = present.filter { it.workId != null }.groupBy { it.workId }
    return missing.flatMap { entry ->
        val work = entry.book.workId ?: return@flatMap emptyList()
        byWork[work].orEmpty()
            .filter { it.url != entry.book.url }
            .map { MovedBook(entry, it) }
    }
}

/** What is known about the two files of a candidate pair. */
internal class MoveEvidence(
    /** The old file's SHA-256, only from a fingerprint still valid for it. */
    val missingSha256: String?,
    /** The old file's size as this device measured it when it was read. */
    val missingSize: Long?,
    val copySha256: String?,
    val copySize: Long?,
)

/**
 * Whether the evidence says the two files are the same bytes.
 *
 * A valid fingerprint decides on its own: a different hash rules the
 * pair out whatever the sizes say. Sizes are consulted only when the old
 * file was never hashed, and then only two measured sizes count.
 */
internal fun sameFile(evidence: MoveEvidence): Boolean {
    val sha = evidence.missingSha256
    if (sha != null) return evidence.copySha256?.equals(sha, ignoreCase = true) == true
    val size = evidence.missingSize ?: return false
    return size == evidence.copySize
}

/**
 * The pairs that are unambiguous from both ends.
 *
 * One missing entry that matches two files, or one file that two missing
 * entries match, is a guess however good each match looks, so none of
 * those pairs is offered.
 */
internal fun uniquePairs(pairs: List<MovedBook>): List<MovedBook> {
    val perMissing = pairs.groupingBy { it.missing.book.url }.eachCount()
    val perCopy = pairs.groupingBy { it.copy.url }.eachCount()
    return pairs.filter { perMissing[it.missing.book.url] == 1 && perCopy[it.copy.url] == 1 }
}

/** How a confirmed cleanup went: entries changed, and entries left because they changed first. */
data class CleanupResult(val applied: Int, val skipped: Int)

/**
 * Whether the row's file is a moved book's home inside a watched folder:
 * opened through a folder grant, not a copy or download of its own. Also
 * true once that folder was removed and no other took the book, when the
 * file is simply unreachable until a scan finds it again.
 */
internal val Book.readsThroughFolder: Boolean
    get() = localUri?.let { treeOf(it) } != null
