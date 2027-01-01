package com.chmouel.liseur.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.chmouel.liseur.domain.FinishedOverride
import com.chmouel.liseur.domain.NarrativeCoverage
import com.chmouel.liseur.domain.isNextUp
import com.chmouel.liseur.domain.readingStatusFor
import kotlinx.coroutines.flow.Flow

/** Where a book's file is, from the library's point of view. */
enum class DownloadState {
    /** Known from the server catalog, not on the device. */
    REMOTE,
    QUEUED,
    DOWNLOADING,
    /** On the device: either a local file or a completed download. */
    DOWNLOADED,
    FAILED,
}

/**
 * A book known to the library.
 *
 * [url] is the book's permanent identity and never changes: the file URL
 * for local books, and `calibre:<uuid>` for books that came from the
 * server. The file itself lives in [localUri], which is filled in when a
 * download completes and cleared when it is removed. Keeping the two
 * apart matters because `reading_progress` is keyed by URL — reusing the
 * file URL as the identity would lose the reader's place every time a
 * book is downloaded or removed.
 *
 * [source] is the tree URL of the library folder a local book was found
 * in, or null for books imported individually.
 */
@Entity(
    tableName = "books",
    indices = [
        Index(value = ["url"], unique = true),
        Index(value = ["series_name"]),
        Index(value = ["remote_uuid", "browse_server_id"]),
        Index(value = ["catalog_missing_since"]),
    ],
)
data class Book(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val title: String,
    val author: String?,
    @ColumnInfo(name = "cover_path") val coverPath: String?,
    val source: String?,
    @ColumnInfo(name = "added_at") val addedAt: Long,
    @ColumnInfo(name = "last_opened_at") val lastOpenedAt: Long?,
    /**
     * A URI this app can open on its own, or null: a downloaded copy in
     * the app's own storage, or a hand-picked document whose read grant
     * was persisted when a re-picked file restored an orphaned row
     * (issue #207).
     */
    @ColumnInfo(name = "local_uri") val localUri: String? = null,
    @ColumnInfo(name = "remote_uuid") val remoteUuid: String? = null,
    /**
     * Counts the times [remoteUuid] was cleared. A catalog refresh reads
     * it before the network wait and writes only if it has not moved, so
     * a book unlinked and then linked back to the same id meanwhile is
     * not handed the older response.
     */
    @ColumnInfo(name = "link_generation") val linkGeneration: Long = 0,
    /** Saved browse connection that supplied this book; null for the main server and local files. */
    @ColumnInfo(name = "browse_server_id") val browseServerId: Long? = null,
    @ColumnInfo(name = "remote_book_id") val remoteBookId: Int? = null,
    @ColumnInfo(name = "cover_url") val coverUrl: String? = null,
    @ColumnInfo(name = "download_href") val downloadHref: String? = null,
    /**
     * Every format the catalog offers, as [com.chmouel.liseur.data.remote.DownloadFormats]
     * encodes them; null when there is only [downloadHref].
     */
    @ColumnInfo(name = "download_formats") val downloadFormats: String? = null,
    @ColumnInfo(name = "download_state") val downloadState: DownloadState = DownloadState.DOWNLOADED,
    @ColumnInfo(name = "remote_updated_at") val remoteUpdatedAt: Long? = null,
    @ColumnInfo(name = "downloaded_at") val downloadedAt: Long? = null,
    @ColumnInfo(name = "file_modified_at") val fileModifiedAt: Long? = null,
    /**
     * What the file itself says it is: the EPUB's own identifier, falling
     * back to title and author. Lets a file replaced at the same path be
     * told apart from the same book fetched again.
     */
    @ColumnInfo(name = "work_id") val workId: String? = null,
    /** Author used for [workId], before display corrections; empty means no author, null means legacy. */
    @ColumnInfo(name = "identity_author") val identityAuthor: String? = null,
    /** When the book was marked read, by hand or by reaching the end. */
    @ColumnInfo(name = "finished_at") val finishedAt: Long? = null,
    /**
     * When the book was archived: off the shelf, but still here, still
     * synced, and still holding your place. Null while it is on the shelf.
     */
    @ColumnInfo(name = "archived_at") val archivedAt: Long? = null,
    /**
     * How long the server thinks the book is, in its own units. Komga
     * counts pages and the catalog pass already knows the number, so it
     * is kept rather than asked for again. Null for anything the server
     * does not count, and for every local book.
     */
    @ColumnInfo(name = "remote_page_count") val remotePageCount: Int? = null,
    @ColumnInfo(name = "has_audiobook", defaultValue = "0") val hasAudiobook: Boolean = false,
    /**
     * How big the server says the file is, in bytes. Kept so that
     * "download everything" can say what that will cost before it
     * starts, rather than finding out a book at a time.
     *
     * Null when the server does not say, and for every local book: the
     * figure is the catalog's claim, not a measurement, and is treated
     * as untrusted input wherever it is added up.
     */
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long? = null,
    /**
     * The series this book belongs to, spelled the way its source spells
     * it. Which books make up that series is worked out from this name
     * rather than from [seriesId], so a book downloaded from a server
     * and a loose file of the same series end up on one shelf.
     */
    @ColumnInfo(name = "series_name") val seriesName: String? = null,
    /**
     * Where in the series it sits: 1, 2, 7.5. Null when the source names
     * a series but will not say where — a book can belong somewhere
     * without anybody knowing quite where.
     */
    @ColumnInfo(name = "series_index") val seriesIndex: Double? = null,
    /** The EPUB's series name, kept separately from the effective value above. */
    @ColumnInfo(name = "file_series_name") val fileSeriesName: String? = null,
    /** The EPUB's series index, kept so a catalog refresh cannot mistake old catalog data for it. */
    @ColumnInfo(name = "file_series_index") val fileSeriesIndex: Double? = null,
    /**
     * The server's own name for the series, which only Komga has. Used
     * to ask it for what it knows about the series and for nothing else;
     * grouping never touches it.
     */
    @ColumnInfo(name = "series_id") val seriesId: String? = null,
    /**
     * Whether this book's file has been read for series metadata.
     *
     * Set once the file has been looked at, whatever the answer was, so
     * a book that genuinely belongs to no series is not reopened on
     * every launch by the backfill.
     */
    @ColumnInfo(name = "series_checked") val seriesChecked: Boolean = false,
    /**
     * Whether the file's own metadata has been read into a `file` row of
     * [BookMetadata]. Set only after a successful read, so a file that
     * could not be opened is tried again by the backfill.
     */
    @ColumnInfo(name = "file_metadata_checked") val fileMetadataChecked: Boolean = false,
    /** The catalog's series name, kept beside the file's for the same reason. */
    @ColumnInfo(name = "catalog_series_name") val catalogSeriesName: String? = null,
    /** The catalog's series index. */
    @ColumnInfo(name = "catalog_series_index") val catalogSeriesIndex: Double? = null,
    /** The watched folder that named this catalog row, for liseur-sync series writes. */
    @ColumnInfo(name = "catalog_folder_id") val catalogFolderId: String? = null,
    /** Whether the catalog series came from the folder, shared layer or personal layer. */
    @ColumnInfo(name = "catalog_series_source") val catalogSeriesSource: String? = null,
    /**
     * The series the reader filed the book under themselves, null when
     * they filed it under none.
     *
     * Only meaningful while [seriesOverridden] is set: the column cannot
     * tell "no series" from "nothing said", and the two are different
     * answers.
     */
    @ColumnInfo(name = "user_series_name") val userSeriesName: String? = null,
    /** Where the reader put it in that series. */
    @ColumnInfo(name = "user_series_index") val userSeriesIndex: Double? = null,
    /**
     * Whether the reader has filed this book under a series by hand.
     *
     * What it buys is durability: every write that comes from a server
     * or from the file checks it first, so a catalog refresh cannot put
     * back a series the reader took the book out of.
     *
     * The name only. Where the book sits *within* the series is
     * [indexOverridden], because reordering a shelf has to move a book
     * without also freezing the name the server gave it.
     */
    @ColumnInfo(name = "series_override") val seriesOverridden: Boolean = false,
    /** When this device last changed its personal series claim. */
    @ColumnInfo(name = "user_series_updated_at") val userSeriesUpdatedAt: Long? = null,
    /** A local personal claim that has not yet been acknowledged by liseur-sync. */
    @ColumnInfo(name = "series_claim_pending") val seriesClaimPending: Boolean = false,
    /** Whether the pending claim removes the personal layer instead of setting it. */
    @ColumnInfo(name = "series_claim_reset") val seriesClaimReset: Boolean = false,
    /** The last personal-layer revision observed from liseur-sync. */
    @ColumnInfo(name = "personal_series_updated_at") val personalSeriesUpdatedAt: Long? = null,
    /**
     * Whether the reader has set this book's place in its series by
     * hand, by typing a number or by dragging the shelf into order.
     *
     * Independent of [seriesOverridden] in both directions: a dragged
     * book keeps the server's series name, and a book filed by hand
     * always sets this too — saying where a book goes and saying nothing
     * about its number both mean the source no longer decides it.
     */
    @ColumnInfo(name = "series_index_override") val indexOverridden: Boolean = false,
    /**
     * When a finished catalog walk first failed to find this book, and
     * null while the catalog is still naming it.
     *
     * A book is not removed for being absent once. Every server here is
     * read a page at a time by offset, so a catalog edited between two
     * of those requests shifts under the offset and skips a book that is
     * still on it — with nothing in the envelope to give it away, because
     * a deletion and an addition leave the count where it was. Losing a
     * book that way costs its reading position, its sittings and its
     * history, so absence has to be seen twice running before it is
     * believed. The mark is what carries that between refreshes.
     *
     * A time rather than a flag, so a bug report can say when the book
     * fell out of sight. Nothing decides anything by its value.
     */
    @ColumnInfo(name = "catalog_missing_since") val catalogMissingSince: Long? = null,
    /**
     * When the reader took the book off the shelf without deleting its
     * file, and null while it is on the shelf.
     *
     * Not archiving, which puts a book on a shelf of its own and is
     * about having finished with it. This is about the entry being
     * wrong: the same file shelved twice, which is what one file with
     * two SAF spellings used to produce (issue #147). The row stays
     * exactly as it was — the reader's place, their marks, their time,
     * what a server was told — because the only thing being taken away
     * is the entry, and putting it back has to give all of it back.
     */
    @ColumnInfo(name = "hidden_at") val hiddenAt: Long? = null,
    @ColumnInfo(name = "file_title") val fileTitle: String? = null,
    @ColumnInfo(name = "catalog_title") val catalogTitle: String? = null,
    @ColumnInfo(name = "user_title") val userTitle: String? = null,
    @ColumnInfo(name = "title_override", defaultValue = "0") val titleOverridden: Boolean = false,
    @ColumnInfo(name = "file_author") val fileAuthor: String? = null,
    @ColumnInfo(name = "catalog_author") val catalogAuthor: String? = null,
    @ColumnInfo(name = "user_author") val userAuthor: String? = null,
    @ColumnInfo(name = "author_override", defaultValue = "0") val authorOverridden: Boolean = false,
    @ColumnInfo(name = "user_description") val userDescription: String? = null,
    @ColumnInfo(name = "description_override", defaultValue = "0") val descriptionOverridden: Boolean = false,
    @ColumnInfo(name = "user_cover_path") val userCoverPath: String? = null,
    @ColumnInfo(name = "user_cover_sha256") val userCoverSha256: String? = null,
    @ColumnInfo(name = "cover_override", defaultValue = "0") val coverOverridden: Boolean = false,
) {
    internal fun sameGeneration(other: Book): Boolean =
        id == other.id && url == other.url && workId == other.workId &&
            fileModifiedAt == other.fileModifiedAt && linkGeneration == other.linkGeneration

    val finished: Boolean get() = finishedAt != null

    val archived: Boolean get() = archivedAt != null

    /** Off the shelf, file and all its history kept. */
    val hidden: Boolean get() = hiddenAt != null

    val effectiveCoverPath: String? get() = if (coverOverridden) userCoverPath else coverPath

    /**
     * The title a work's identity is built from, never the reader's edit.
     *
     * liseur-sync names books by their catalogue entry, their file or
     * their title and author; an edited title would name a different one
     * and split the book away from its own reading history. A book with
     * no source left falls back to nothing rather than to the edit.
     */
    val stableTitle: String? get() = catalogTitle ?: fileTitle ?: title.takeUnless { titleOverridden }

    /** The author a work's identity is built from, for the same reason. */
    val stableAuthor: String? get() = catalogAuthor ?: fileAuthor ?: author.takeUnless { authorOverridden }

    val effectiveCoverUrl: String? get() = if (coverOverridden) null else coverUrl

    val effectiveCover: String? get() = if (coverOverridden) userCoverPath else (coverPath ?: coverUrl)

    val hasMetadataOverride: Boolean
        get() = titleOverridden || authorOverridden || descriptionOverridden ||
            coverOverridden || seriesOverridden || indexOverridden

    /**
     * The series id worth asking a server about.
     *
     * A book the reader has refiled keeps the id of the series it came
     * from — that series still exists on the server — but the shelf it
     * is on now is not that series, and fetching its summary would put
     * the wrong blurb under the right name.
     */
    val shelfSeriesId: String? get() = seriesId?.takeIf { !seriesOverridden }

    /** The URL to hand to Readium, or null when the file is not here yet. */
    val openableUrl: String? get() = localUri ?: url.takeIf { downloadState == DownloadState.DOWNLOADED }
}

/**
 * Which work a book's URL holds, for caches that outlive a file being
 * replaced under the same path.
 *
 * [workId] is null when the file never named itself, which is not the
 * same claim as naming a work: a cache cannot show that unknown and
 * known are the same book.
 */
data class BookWork(
    @ColumnInfo(name = "url") val url: String,
    @ColumnInfo(name = "work_id") val workId: String?,
)

data class ContinuationBookCandidate(
    @Embedded val book: Book,
    @ColumnInfo(name = "candidate_progression") val progression: Double?,
    @ColumnInfo(name = "candidate_coverage") val coverage: String?,
    @ColumnInfo(name = "candidate_override") val override: Int,
)

@Dao
interface BookDao {
    /**
     * Every book, in a settled order.
     *
     * Which order the library actually shows is the reader's choice and
     * is applied in `LibrarySort`, where all four of them live together
     * and can be tested. This one only has to be the same every time so
     * nothing flickers on the way through.
     */
    // @Transaction keeps Android's SQLiteCursor on one snapshot across
    // multi-window CursorWindow refills when rows are deleted concurrently.
    @Transaction
    @Query("SELECT * FROM books ORDER BY title COLLATE NOCASE")
    fun observeAll(): Flow<List<Book>>

    @Transaction
    @Query("SELECT * FROM books ORDER BY title COLLATE NOCASE")
    suspend fun allOnce(): List<Book>

    /**
     * The book to carry on with: the one read most recently anywhere,
     * not merely the one opened last on this device. Reading arriving
     * from another phone counts, which is the whole point of syncing it.
     *
     * "Most recently" is when the reading happened, not when this device
     * heard about it, so a fresh install that has just imported a whole
     * history offers the book that was actually left open rather than
     * whichever one the sync mentioned last.
     */
    @Transaction
    @Query(RECENT_BOOKS)
    fun observeRecentBooks(): Flow<List<Book>>

    @Query(MOST_RECENT)
    fun observeMostRecent(): Flow<Book?>

    @Query(MOST_RECENT)
    suspend fun mostRecentlyOpened(): Book?

    /** A placeholder progress row's timestamp records its creation, not reading, so it is not ranked. */
    @Transaction
    @Query("""
        SELECT books.*, reading_progress.total_progression AS candidate_progression,
               reading_progress.coverage AS candidate_coverage,
               COALESCE(reading_progress.finished_override, 0) AS candidate_override
        FROM books
        LEFT JOIN reading_progress ON reading_progress.book_url = books.url
        WHERE books.archived_at IS NULL AND books.hidden_at IS NULL
          AND books.finished_at IS NULL
          AND (books.local_uri IS NOT NULL OR books.download_state = 'DOWNLOADED')
          AND (books.last_opened_at IS NOT NULL
               OR reading_progress.total_progression IS NOT NULL
               OR reading_progress.locator_json != '{}')
        ORDER BY MAX(
            COALESCE(books.last_opened_at, 0),
            CASE WHEN reading_progress.total_progression IS NOT NULL
                      OR reading_progress.locator_json != '{}'
                 THEN COALESCE(reading_progress.read_at, reading_progress.updated_at, 0)
                 ELSE 0 END
        ) DESC, books.url
    """)
    suspend fun continuationCandidates(): List<ContinuationBookCandidate>

    suspend fun continuationBook(): Book? = continuationCandidates().firstOrNull { candidate ->
        readingStatusFor(
            candidate.progression,
            FinishedOverride.fromStored(candidate.override),
            NarrativeCoverage.fromWire(candidate.coverage) == NarrativeCoverage.PARTIAL,
        ).isNextUp()
    }?.book

    @Query("SELECT * FROM books WHERE url = :url")
    suspend fun getByUrl(url: String): Book?

    @Query("SELECT EXISTS(SELECT 1 FROM books WHERE url = :uri OR local_uri = :uri)")
    suspend fun referencesFile(uri: String): Boolean

    @Query("SELECT * FROM books WHERE url = :url")
    fun observeByUrl(url: String): Flow<Book?>

    @Transaction
    @Query("SELECT * FROM books WHERE url IN (:urls)")
    suspend fun getByUrls(urls: List<String>): List<Book>

    @Query("SELECT url FROM books WHERE url IN (:urls)")
    suspend fun presentUrls(urls: List<String>): List<String>

    /**
     * The work each of [urls] holds, for caches keyed by URL that have to
     * tell a replaced file from the book that used to be at that path.
     */
    @Query("SELECT url, work_id FROM books WHERE url IN (:urls)")
    suspend fun worksByUrl(urls: List<String>): List<BookWork>

    /** Puts a book away, or brings it back to the shelf. */
    @Query("UPDATE books SET archived_at = :archivedAt WHERE url = :url")
    suspend fun setArchived(url: String, archivedAt: Long?)

    /**
     * Ordered, so that "the first thirty of them" means the same thing
     * twice: a bulk download prices one read of this list and enqueues
     * another, and an unordered pair could quote one slice and fetch a
     * different one.
     */
    @Transaction
    @Query("SELECT * FROM books WHERE remote_uuid IS NOT NULL AND browse_server_id IS NULL ORDER BY url")
    suspend fun allRemote(): List<Book>

    @Query("UPDATE books SET has_audiobook = 0 WHERE browse_server_id IS NULL AND has_audiobook = 1")
    suspend fun clearRemoteAudiobookFlags()

    @Query("SELECT EXISTS(SELECT 1 FROM books WHERE catalog_missing_since IS NOT NULL AND browse_server_id IS NULL)")
    suspend fun hasSuspectedCatalogRemovals(): Boolean

    @Transaction
    @Query("""SELECT b.id, b.url, b.file_modified_at AS modifiedAt, f.sha256
        FROM books b LEFT JOIN book_fingerprint f ON f.book_url = b.url AND f.file_modified_at IS b.file_modified_at
        WHERE b.remote_uuid IS NULL AND b.browse_server_id IS NULL AND b.hidden_at IS NULL
        AND (b.local_uri IS NOT NULL OR b.download_state = 'DOWNLOADED') ORDER BY b.id""")
    suspend fun catalogMatchCandidates(): List<CatalogMatchCandidate>

    @Transaction
    @Query("SELECT * FROM books WHERE browse_server_id = :serverId ORDER BY title COLLATE NOCASE")
    suspend fun fromBrowseServer(serverId: Long): List<Book>

    @Transaction
    @Query("SELECT * FROM books WHERE browse_server_id = :serverId")
    fun observeFromBrowseServer(serverId: Long): Flow<List<Book>>

    @Transaction
    @Query("SELECT * FROM books WHERE browse_server_id = :serverId AND local_uri IS NULL")
    suspend fun undownloadedFromBrowseServer(serverId: Long): List<Book>

    @Query("UPDATE books SET remote_uuid = NULL, has_audiobook = 0, download_href = NULL, download_formats = NULL, cover_url = NULL, " +
            "catalog_title = NULL, catalog_author = NULL, " +
            "title = CASE WHEN title_override = 1 AND user_title <> '' THEN user_title ELSE COALESCE(file_title, title) END, " +
            "author = CASE WHEN author_override = 1 THEN NULLIF(user_author, '') ELSE file_author END, " +
            "link_generation = link_generation + 1 " +
            "WHERE browse_server_id = :serverId AND local_uri IS NOT NULL")
    suspend fun unlinkDownloadedFromBrowseServerRows(serverId: Long)

    @Transaction
    suspend fun unlinkDownloadedFromBrowseServer(serverId: Long) {
        unlinkDownloadedFromBrowseServerRows(serverId)
        forgetUnlinkedCatalogMetadata()
    }

    /**
     * Drops what a catalog said about books no catalog is linked to any
     * more (ADR-0016). Run by every unlink, so a book that stays on the
     * device stops showing the description of a server entry it has
     * been cut loose from.
     */
    @Query(
        "DELETE FROM book_metadata WHERE source = 'catalog' " +
            "AND book_url IN (SELECT url FROM books WHERE remote_uuid IS NULL)",
    )
    suspend fun forgetUnlinkedCatalogMetadata()

    /** Hands one saved-catalog book to another connection to the same account, keeping its URL. */
    @Query("UPDATE books SET browse_server_id = :serverId, cover_url = :coverUrl WHERE url = :url")
    suspend fun moveToBrowseServer(url: String, serverId: Long, coverUrl: String?)

    /** Swaps the catalog prefix [from] for [to] on the main catalog's remote ids, keeping their URLs. */
    @Query(
        "UPDATE books SET remote_uuid = :to || substr(remote_uuid, length(:from) + 1) " +
            "WHERE browse_server_id IS NULL AND substr(remote_uuid, 1, length(:from)) = :from",
    )
    suspend fun rescopeRemote(from: String, to: String)

    /** Hands the main catalog's remaining books to a saved browse catalog, keeping their URLs. */
    @Query("UPDATE books SET browse_server_id = :serverId WHERE remote_uuid IS NOT NULL AND browse_server_id IS NULL")
    suspend fun moveRemoteToBrowseServer(serverId: Long)

    /**
     * Every book whose file this device can open, wherever it came
     * from.
     *
     * For a KOReader pairing that has no catalog beside it: a Custom
     * connection may be a sync address and nothing else, and then the
     * books to keep a place in are the ones already on the phone.
     * [allRemote] cannot answer that — it asks for a `remote_uuid`, and
     * a sideloaded book has none.
     */
    @Transaction
    @Query(
        """
        SELECT * FROM books
        WHERE local_uri IS NOT NULL OR download_state = 'DOWNLOADED'
        """,
    )
    suspend fun allOpenable(): List<Book>

    @Query("SELECT url FROM books WHERE local_uri IS NOT NULL OR download_state = 'DOWNLOADED'")
    suspend fun openableUrls(): List<String>

    /** Remote-only books that will disappear when their account does. */
    @Query(
        "SELECT url FROM books WHERE remote_uuid IS NOT NULL AND browse_server_id IS NULL AND local_uri IS NULL " +
            "AND NOT (download_state = 'DOWNLOADED' AND (url LIKE 'file:%' OR url LIKE 'content:%'))",
    )
    suspend fun remoteNotDownloadedUrls(): List<String>

    /**
     * Undownloaded main-server stubs carrying reading history, reader-authored
     * metadata/cover overrides, manual series choices, or shelf/status decisions.
     * Kept and unlinked rather than deleted when switching to an external sync backend.
     */
    @Transaction
    @Query(
        """
        SELECT * FROM books
        WHERE remote_uuid IS NOT NULL
          AND browse_server_id IS NULL
          AND local_uri IS NULL
          AND NOT (download_state = 'DOWNLOADED' AND (url LIKE 'file:%' OR url LIKE 'content:%'))
          AND (
              title_override = 1
              OR author_override = 1
              OR description_override = 1
              OR cover_override = 1
              OR series_override = 1
              OR series_index_override = 1
              OR series_claim_pending = 1
              OR series_claim_reset = 1
              OR archived_at IS NOT NULL
              OR finished_at IS NOT NULL
              OR last_opened_at IS NOT NULL
              OR hidden_at IS NOT NULL
              OR EXISTS (SELECT 1 FROM reading_sessions WHERE book_url = books.url)
              OR EXISTS (SELECT 1 FROM annotations WHERE book_id = books.url)
              OR EXISTS (SELECT 1 FROM annotation_sync WHERE book_id = books.url)
              OR EXISTS (SELECT 1 FROM book_evaluation WHERE book_url = books.url)
              OR EXISTS (SELECT 1 FROM reading_progress WHERE book_url = books.url)
              OR EXISTS (SELECT 1 FROM metadata_override_revision WHERE book_url = books.url)
          )
        ORDER BY url
        """,
    )
    suspend fun remoteNotDownloadedPreservedStubs(): List<Book>

    /**
     * Unlinks preserved fileless history stubs from the retiring main server
     * without wiping their source title/author (`catalog_title`,
     * `catalog_author`, `title`, `author`) or series baseline
     * (`catalog_series_name`, `catalog_series_index`, `series_name`,
     * `series_index`).
     *
     * Unlike downloaded books, these stubs have no local file metadata to fall
     * back on; running [unlinkDownloadedFromRemoteRows] on them would clear
     * `stableTitle`/`stableAuthor` when overridden and erase the series name
     * anchoring an index-only manual reorder.
     */
    @Query(
        "UPDATE books SET remote_uuid = NULL, has_audiobook = 0, remote_book_id = NULL, cover_url = NULL, " +
            "link_generation = link_generation + 1, " +
            "download_href = NULL, download_formats = NULL, remote_updated_at = NULL, remote_page_count = NULL, " +
            "download_state = 'REMOTE', " +
            "catalog_folder_id = NULL, catalog_series_source = NULL, " +
            "catalog_missing_since = NULL, " +
            "title = CASE WHEN title_override = 1 AND user_title <> '' THEN user_title " +
            "ELSE COALESCE(catalog_title, file_title, title) END, " +
            "author = CASE WHEN author_override = 1 THEN NULLIF(user_author, '') " +
            "ELSE COALESCE(catalog_author, file_author, author) END, " +
            "series_name = CASE WHEN series_override = 1 THEN user_series_name " +
            "ELSE COALESCE(catalog_series_name, file_series_name, series_name) END, " +
            "series_index = CASE " +
            "WHEN series_override = 1 THEN CASE " +
            "WHEN user_series_name IS NOT NULL AND series_index_override = 1 " +
            "THEN user_series_index ELSE NULL END " +
            "WHEN COALESCE(catalog_series_name, file_series_name, series_name) IS NULL THEN NULL " +
            "WHEN series_index_override = 1 THEN user_series_index " +
            "ELSE COALESCE(catalog_series_index, file_series_index, series_index) END, " +
            "series_id = NULL " +
            "WHERE remote_uuid IS NOT NULL AND browse_server_id IS NULL " +
            "AND local_uri IS NULL " +
            "AND NOT (download_state = 'DOWNLOADED' AND (url LIKE 'file:%' OR url LIKE 'content:%'))",
    )
    suspend fun unlinkPreservedHistoryStubsFromRemote()

    /**
     * Cuts downloaded books loose from the server they came from. The file
     * is yours now, so it stays; what goes is the link that would make it
     * sync against whichever server is connected next.
     */
    @Query(
        "UPDATE books SET remote_uuid = NULL, has_audiobook = 0, remote_book_id = NULL, cover_url = NULL, " +
            "link_generation = link_generation + 1, " +
            "download_href = NULL, download_formats = NULL, remote_updated_at = NULL, remote_page_count = NULL, " +
            "catalog_series_name = NULL, catalog_series_index = NULL, " +
            "catalog_folder_id = NULL, catalog_series_source = NULL, " +
            "catalog_title = NULL, catalog_author = NULL, " +
            "catalog_missing_since = NULL, " +
            "title = CASE WHEN title_override = 1 AND user_title <> '' THEN user_title " +
            "ELSE COALESCE(file_title, title) END, " +
            "author = CASE WHEN author_override = 1 THEN NULLIF(user_author, '') " +
            "ELSE file_author END, " +
            "series_name = CASE WHEN series_override = 1 THEN user_series_name " +
            "ELSE file_series_name END, " +
            "series_index = CASE " +
            "WHEN series_override = 1 THEN CASE " +
            "WHEN user_series_name IS NOT NULL AND series_index_override = 1 " +
            "THEN user_series_index ELSE NULL END " +
            "WHEN file_series_name IS NULL THEN NULL " +
            "WHEN series_index_override = 1 THEN user_series_index " +
            "ELSE file_series_index END, " +
            "series_id = NULL " +
            "WHERE remote_uuid IS NOT NULL AND browse_server_id IS NULL",
    )
    suspend fun unlinkDownloadedFromRemoteRows()

    @Transaction
    suspend fun unlinkDownloadedFromRemote() {
        unlinkDownloadedFromRemoteRows()
        forgetUnlinkedCatalogMetadata()
    }

    /**
     * The same, for named books: one that has gone from the catalog but
     * is still on the device. Keeping the link would leave it syncing
     * against an id the server no longer knows.
     */
    @Query(
        "UPDATE books SET remote_uuid = NULL, has_audiobook = 0, remote_book_id = NULL, cover_url = NULL, " +
            "link_generation = link_generation + 1, " +
            "download_href = NULL, download_formats = NULL, remote_updated_at = NULL, remote_page_count = NULL, " +
            "catalog_series_name = NULL, catalog_series_index = NULL, " +
            "catalog_folder_id = NULL, catalog_series_source = NULL, " +
            "catalog_title = NULL, catalog_author = NULL, " +
            "catalog_missing_since = NULL, " +
            "title = CASE WHEN title_override = 1 AND user_title <> '' THEN user_title " +
            "ELSE COALESCE(file_title, title) END, " +
            "author = CASE WHEN author_override = 1 THEN NULLIF(user_author, '') " +
            "ELSE file_author END, " +
            "series_name = CASE WHEN series_override = 1 THEN user_series_name " +
            "ELSE file_series_name END, " +
            "series_index = CASE " +
            "WHEN series_override = 1 THEN CASE " +
            "WHEN user_series_name IS NOT NULL AND series_index_override = 1 " +
            "THEN user_series_index ELSE NULL END " +
            "WHEN file_series_name IS NULL THEN NULL " +
            "WHEN series_index_override = 1 THEN user_series_index " +
            "ELSE file_series_index END, " +
            "series_id = NULL " +
            "WHERE url IN (:urls)",
    )
    suspend fun unlinkFromRemoteRows(urls: List<String>)

    @Transaction
    suspend fun unlinkFromRemote(urls: List<String>) {
        unlinkFromRemoteRows(urls)
        forgetUnlinkedCatalogMetadata()
    }

    /**
     * Notes that a finished walk did not find these books.
     *
     * Nothing is removed by this: the mark is the first of the two
     * sightings of absence that a removal needs. See
     * [Book.catalogMissingSince].
     */
    @Query("UPDATE books SET catalog_missing_since = :at WHERE url IN (:urls)")
    suspend fun markCatalogMissing(urls: List<String>, at: Long)

    /** Takes that note back, because the catalog has named the book again. */
    @Query("UPDATE books SET catalog_missing_since = NULL WHERE url IN (:urls)")
    suspend fun clearCatalogMissing(urls: List<String>)

    @Transaction
    @Query("SELECT * FROM books WHERE source = :source")
    suspend fun booksForSource(source: String): List<Book>

    @Query(
        """
        UPDATE books
        SET download_state = :state, local_uri = :localUri, downloaded_at = :downloadedAt
        WHERE url = :url
        """,
    )
    suspend fun setDownloadState(
        url: String,
        state: DownloadState,
        localUri: String?,
        downloadedAt: Long? = null,
    )

    /**
     * Records a finished download, with the time the file on disk says it
     * was written. That time is what a cached fingerprint is checked
     * against, so a download without one could never tell its bytes from
     * the next download's.
     */
    @Query(
        """
        UPDATE books
        SET download_state = 'DOWNLOADED', local_uri = :localUri, downloaded_at = :downloadedAt,
            file_modified_at = :fileModifiedAt
        WHERE url = :url
        """,
    )
    suspend fun markDownloaded(url: String, localUri: String, downloadedAt: Long, fileModifiedAt: Long?)

    @Query(
        """
        UPDATE books
        SET identity_author = COALESCE(identity_author, file_author, author, ''),
            file_author = :author,
            author = CASE
                WHEN author_override = 1 THEN NULLIF(user_author, '')
                ELSE COALESCE(catalog_author, :author)
            END
        WHERE url = :url AND (file_author IS NOT :author OR identity_author IS NULL)
        """,
    )
    suspend fun updateAuthor(url: String, author: String?)

    /** Books whose file has not yet been checked for its primary author. */
    @Query(
        """
        SELECT * FROM books
        WHERE identity_author IS NULL
          AND (local_uri IS NOT NULL OR download_state = 'DOWNLOADED')
          AND (url LIKE 'file:%' OR url LIKE 'content:%')
        LIMIT :limit
        """,
    )
    suspend fun needingAuthorCheck(limit: Int): List<Book>

    /** Refreshes what we read out of a file that changed on disk. */
    @Query(
        """
        UPDATE books
        SET file_title = :title,
            file_author = :author,
            title = CASE
                WHEN title_override = 1 AND user_title <> '' THEN user_title
                ELSE COALESCE(catalog_title, :title)
            END,
            author = CASE
                WHEN author_override = 1 THEN NULLIF(user_author, '')
                ELSE COALESCE(catalog_author, :author)
            END,
            cover_path = :coverPath,
            file_modified_at = :fileModifiedAt, work_id = :workId, identity_author = :identityAuthor,
            file_series_name = :seriesName, file_series_index = :seriesIndex,
            series_name = CASE
                WHEN series_override = 1 THEN user_series_name
                -- The catalog's own answer, not the resolved column: a
                -- resolved series_name that came from this very file
                -- would outrank the file on every later reading of it,
                -- and a corrected OPF could never take.
                ELSE COALESCE(catalog_series_name, :seriesName)
            END,
            series_index = CASE
                -- A number belongs to a series, so the name is resolved
                -- first and an index of any provenance is dropped when
                -- it turns out to name nothing.  This repeats the
                -- series_name ladder above; the two must stay in step.
                WHEN (CASE
                    WHEN series_override = 1 THEN user_series_name
                    ELSE COALESCE(catalog_series_name, :seriesName)
                END) IS NULL THEN NULL
                WHEN series_index_override = 1 THEN user_series_index
                WHEN series_override = 1 THEN NULL
                ELSE COALESCE(catalog_series_index, :seriesIndex)
            END,
            series_checked = 1
        WHERE url = :url
        """,
    )
    suspend fun refreshIndexedFile(
        url: String,
        title: String,
        author: String?,
        coverPath: String?,
        fileModifiedAt: Long?,
        workId: String?,
        seriesName: String?,
        seriesIndex: Double?,
        identityAuthor: String = author.orEmpty(),
    )

    /**
     * Books whose file is here but has never been read for a series.
     *
     * The library kept before series existed is full of them, and
     * nothing else will ever look: a file is only re-read when its
     * modification time moves, and these have not been touched.
     */
    @Query(
        """
        SELECT * FROM books
        WHERE series_checked = 0
          AND (local_uri IS NOT NULL OR download_state = 'DOWNLOADED')
        ORDER BY last_opened_at DESC, added_at DESC
        LIMIT :limit
        """,
    )
    suspend fun needingSeriesCheck(limit: Int): List<Book>

    /** Books with a file on this device whose own metadata has not been read yet. */
    @Query(
        """
        SELECT * FROM books
        WHERE file_metadata_checked = 0
          AND (local_uri IS NOT NULL OR download_state = 'DOWNLOADED')
        ORDER BY last_opened_at DESC, added_at DESC
        LIMIT :limit
        """,
    )
    suspend fun needingMetadataCheck(limit: Int): List<Book>

    @Query("UPDATE books SET file_metadata_checked = :checked WHERE url = :url")
    suspend fun setFileMetadataChecked(url: String, checked: Boolean)

    /**
     * Records what a file said about its series, or that it said
     * nothing.
     *
     * The catalog's answer is the better one where there is one, so what
     * the file knows is only written into a gap. Marking the book
     * checked either way is the point: it is what stops the backfill
     * asking the same standalone book again tomorrow.
     */
    @Query(
        """
        UPDATE books
        SET file_series_name = :seriesName,
            file_series_index = :seriesIndex,
            series_name = CASE
                WHEN series_override = 1 THEN user_series_name
                -- The catalog's own answer, not the resolved column: a
                -- resolved series_name that came from this very file
                -- would outrank the file on every later reading of it,
                -- and a corrected OPF could never take.
                ELSE COALESCE(catalog_series_name, :seriesName)
            END,
            series_index = CASE
                -- A number belongs to a series, so the name is resolved
                -- first and an index of any provenance is dropped when
                -- it turns out to name nothing.  This repeats the
                -- series_name ladder above; the two must stay in step.
                WHEN (CASE
                    WHEN series_override = 1 THEN user_series_name
                    ELSE COALESCE(catalog_series_name, :seriesName)
                END) IS NULL THEN NULL
                WHEN series_index_override = 1 THEN user_series_index
                WHEN series_override = 1 THEN NULL
                ELSE COALESCE(catalog_series_index, :seriesIndex)
            END,
            series_checked = 1
        WHERE url = :url
        """,
    )
    suspend fun fillSeriesFromFile(url: String, seriesName: String?, seriesIndex: Double?)

    /**
     * Files a book where the reader says it goes, or nowhere at all.
     *
     * A null [name] is the "not in a series" answer and is kept as one:
     * `series_override` stays set, so the next catalog refresh finds a
     * decision already made rather than an empty field to fill in.
     *
     * Both flags are set, even when [index] is null. "I filed this book
     * here and said nothing about its number" is an answer too — the
     * book has no number — and leaving the index to the source would let
     * it keep the number its old series gave it and get it back on the
     * next refresh.
     */
    @Query(
        """
        UPDATE books
        SET user_series_name = :name,
            user_series_index = CASE WHEN :name IS NULL THEN NULL ELSE :index END,
            series_override = 1,
            user_series_updated_at = :updatedAt,
            series_claim_pending = 1,
            series_claim_reset = 0,
            series_index_override = 1,
            series_name = :name,
            series_index = CASE WHEN :name IS NULL THEN NULL ELSE :index END,
            series_id = NULL
        WHERE url = :url
        """,
    )
    suspend fun setSeriesOverride(
        url: String,
        name: String?,
        index: Double?,
        updatedAt: Long = System.currentTimeMillis(),
    )

    /**
     * Files a book in a series without claiming anything about its number.
     *
     * The name the reader gives replaces whatever the source numbered the
     * book in its own series, so only an index the reader chose survives;
     * the same split every refresh query makes.
     */
    @Query(
        """
        UPDATE books
        SET user_series_name = :name,
            series_override = 1,
            user_series_updated_at = :updatedAt,
            series_claim_pending = 1,
            series_claim_reset = 0,
            series_name = :name,
            series_index = CASE
                WHEN :name IS NOT NULL AND series_index_override = 1 THEN user_series_index
                ELSE NULL END,
            series_id = NULL
        WHERE url = :url
        """,
    )
    suspend fun setSeriesNameOverride(url: String, name: String?, updatedAt: Long = System.currentTimeMillis())

    /**
     * Gives a book a number without claiming anything about its series.
     *
     * A book the reader has not filed in a series has no number to show,
     * so the value is kept for the series that may come and left out of
     * the resolved column until then.
     */
    @Query(
        """
        UPDATE books
        SET user_series_index = :index,
            series_index_override = 1,
            user_series_updated_at = :updatedAt,
            series_claim_pending = 1,
            series_claim_reset = 0,
            series_index = CASE WHEN series_name IS NOT NULL THEN :index ELSE NULL END,
            series_id = NULL
        WHERE url = :url
        """,
    )
    suspend fun setSeriesIndexOverride(url: String, index: Double?, updatedAt: Long = System.currentTimeMillis())

    /**
     * Records the server's own id for the series this book now sits in,
     * and only when the response still answers the mutation that asked.
     *
     * [setSeriesOverride] clears the id rather than keeping the old one,
     * because a book refiled by hand is no longer in the series the last
     * refresh named, and renumbering a shelf sends this id: a stale one
     * would renumber — and quietly re-file into — the previous series.
     * Null until the claim reaches the server, which is the safe way
     * round, since a shelf with no id simply cannot be pushed.
     */
    @Query(
        """
        UPDATE books
        SET series_id = :seriesId,
            series_claim_pending = 0,
            series_claim_reset = 0,
            personal_series_updated_at = :personalSeriesUpdatedAt
        WHERE url = :url
          AND series_claim_pending = 1
          AND user_series_updated_at IS :expectedUserSeriesUpdatedAt
        """,
    )
    suspend fun acknowledgeSeriesClaim(
        url: String,
        expectedUserSeriesUpdatedAt: Long?,
        seriesId: String?,
        personalSeriesUpdatedAt: Long?,
    ): Int

    /** A stale response is useful: it gives the next retry the current precondition. */
    @Query(
        """
        UPDATE books SET personal_series_updated_at = :personalSeriesUpdatedAt
        WHERE url = :url
          AND series_claim_pending = 1
          AND user_series_updated_at IS :expectedUserSeriesUpdatedAt
        """,
    )
    suspend fun updatePendingSeriesClaimRevision(
        url: String,
        expectedUserSeriesUpdatedAt: Long?,
        personalSeriesUpdatedAt: Long?,
    ): Int

    @Transaction
    @Query("SELECT * FROM books WHERE series_claim_pending = 1 AND browse_server_id IS NULL")
    suspend fun pendingSeriesClaims(): List<Book>

    @Query("UPDATE books SET series_claim_pending = 0, series_claim_reset = 0 WHERE url = :url AND browse_server_id IS NOT NULL")
    suspend fun settleBrowseSeriesEdit(url: String)

    /**
     * Drops every locally pending claim outright, for when there is no
     * liseur-sync account left to answer it.
     *
     * Komga and calibre-web never acknowledge this protocol, so a claim
     * raised while connected to either would otherwise sit pending
     * forever — and a pending claim is what [updateCatalogFields] reads
     * to refuse a catalog refresh, freezing the row's series fields at
     * whatever they were the moment the claim was made.
     */
    @Query(
        """
        UPDATE books SET series_claim_pending = 0, series_claim_reset = 0
        WHERE series_claim_pending = 1
        """,
    )
    suspend fun discardPendingSeriesClaims()

    /**
     * Hands the book back to whoever described it, for when the reader
     * decides the server had it right after all.
     */
    @Query(
        """
        UPDATE books
        SET user_series_name = NULL,
            user_series_index = NULL,
            series_override = 0,
            user_series_updated_at = :updatedAt,
            series_claim_pending = 1,
            series_claim_reset = 1,
            series_index_override = 0,
            series_name = COALESCE(catalog_series_name, file_series_name),
            series_index = CASE
                WHEN COALESCE(catalog_series_name, file_series_name) IS NULL THEN NULL
                ELSE COALESCE(catalog_series_index, file_series_index)
            END
        WHERE url = :url
        """,
    )
    suspend fun clearSeriesOverride(url: String, updatedAt: Long = System.currentTimeMillis())

    /** Drops reader-specific series state when a different work replaces this file. */
    @Query(
        """
        UPDATE books
        SET user_series_name = NULL,
            user_series_index = NULL,
            series_override = 0,
            series_index_override = 0,
            user_series_updated_at = NULL,
            series_claim_pending = 0,
            series_claim_reset = 0,
            personal_series_updated_at = NULL,
            series_id = NULL,
            series_name = COALESCE(catalog_series_name, file_series_name),
            series_index = CASE
                WHEN COALESCE(catalog_series_name, file_series_name) IS NULL THEN NULL
                ELSE COALESCE(catalog_series_index, file_series_index)
            END
        WHERE url = :url
        """,
    )
    suspend fun clearSeriesForReplacedWork(url: String)

    /** The size a catalog claimed for the file that used to be at this path. */
    @Query("UPDATE books SET size_bytes = NULL WHERE url = :url")
    suspend fun clearCatalogSize(url: String)

    /**
     * Forgets that this book was ever opened, for when the file at a path
     * turns out to hold a different book entirely.
     */
    @Query("UPDATE books SET last_opened_at = NULL, finished_at = NULL WHERE url = :url")
    suspend fun forgetReadingHistory(url: String)

    @Query(
        """
        UPDATE books
        SET user_title = :title,
            title_override = 1,
            title = COALESCE(NULLIF(:title, ''), catalog_title, file_title, title)
        WHERE url = :url
        """,
    )
    suspend fun setTitleOverride(url: String, title: String)

    @Query(
        """
        UPDATE books
        SET user_title = NULL,
            title_override = 0,
            title = COALESCE(catalog_title, file_title, title)
        WHERE url = :url
        """,
    )
    suspend fun clearTitleOverride(url: String)

    @Query(
        """
        UPDATE books
        SET user_author = :author,
            author_override = 1,
            author = NULLIF(:author, '')
        WHERE url = :url
        """,
    )
    suspend fun setAuthorOverride(url: String, author: String)

    @Query(
        """
        UPDATE books
        SET user_author = NULL,
            author_override = 0,
            author = COALESCE(catalog_author, file_author)
        WHERE url = :url
        """,
    )
    suspend fun clearAuthorOverride(url: String)

    @Query(
        """
        UPDATE books
        SET user_description = :description,
            description_override = 1
        WHERE url = :url
        """,
    )
    suspend fun setDescriptionOverride(url: String, description: String)

    @Query(
        """
        UPDATE books
        SET user_description = NULL,
            description_override = 0
        WHERE url = :url
        """,
    )
    suspend fun clearDescriptionOverride(url: String)

    @Query(
        """
        UPDATE books
        SET user_cover_path = :coverPath,
            user_cover_sha256 = :coverSha256,
            cover_override = 1
        WHERE url = :url
        """,
    )
    suspend fun setCoverOverride(url: String, coverPath: String?, coverSha256: String?)

    @Query(
        """
        UPDATE books
        SET user_cover_path = NULL,
            user_cover_sha256 = NULL,
            cover_override = 0
        WHERE url = :url
        """,
    )
    suspend fun clearCoverOverride(url: String)

    @Transaction
    @Query(
        """
        SELECT * FROM books
        WHERE title_override = 1
           OR author_override = 1
           OR description_override = 1
           OR cover_override = 1
           OR series_override = 1
           OR series_index_override = 1
        ORDER BY url
        """,
    )
    suspend fun booksWithMetadataOverrides(): List<Book>

    @Query("UPDATE books SET cover_path = :coverPath WHERE url = :url")
    suspend fun setCoverPath(url: String, coverPath: String)

    /**
     * Files an existing entry under a library folder.
     *
     * A book picked by hand has no folder, and a folder scan that later
     * meets the same file keeps that entry rather than making a second
     * one. It has to join the folder to be looked after by it: pruned
     * when the file goes, and removed when the folder is. Null means the
     * book is no longer tied to a watched folder.
     */
    @Query("UPDATE books SET source = :source WHERE url = :url")
    suspend fun setSource(url: String, source: String?)

    /**
     * Takes a book off the shelf, or puts it back.
     *
     * The whole of the removal, and the whole of the way back. Nothing
     * else on the row is touched, which is what lets *Put back* return
     * the book as it was rather than as a stranger, and what makes both
     * directions a single indivisible write.
     */
    @Query("UPDATE books SET hidden_at = :at WHERE url = :url")
    suspend fun setHiddenAt(url: String, at: Long?)

    @Transaction
    @Query("SELECT * FROM books WHERE hidden_at IS NOT NULL ORDER BY hidden_at DESC")
    fun observeHidden(): Flow<List<Book>>

    @Transaction
    @Query("SELECT * FROM books WHERE local_uri IS NOT NULL")
    fun observeDownloaded(): Flow<List<Book>>

    @Upsert
    suspend fun upsert(book: Book): Long

    /**
     * A page of the catalog in one go.
     *
     * A row at a time meant a statement, a transaction and an
     * invalidation each, so a library of any size redrew itself once per
     * book while it was being read in.
     */
    @Upsert
    suspend fun upsertAll(books: List<Book>)

    /**
     * Writes the catalog's fields without putting back stale local state.
     *
     * A liseur-sync catalog also carries the effective personal series
     * claim. Those user-series fields are adopted only while
     * [expectedUserSeriesUpdatedAt] still matches the row that the
     * refresh read. A manual edit made while the request was in flight
     * wins that refresh; the next refresh reconciles from a fresh row.
     * Catalog-owned fields still land either way.
     *
     * The row may also have moved in unrelated ways since it was read —
     * a download finishing, a book being opened or archived — so a
     * full-row write here is never safe.
     */
    @Query(
        """
        UPDATE books
        SET catalog_title = :title,
            catalog_author = :author,
            title = CASE
                WHEN title_override = 1 AND user_title <> '' THEN user_title
                ELSE COALESCE(:title, file_title, title)
            END,
            author = CASE
                WHEN author_override = 1 THEN NULLIF(user_author, '')
                ELSE COALESCE(:author, file_author)
            END,
            remote_uuid = :remoteUuid,
            browse_server_id = CASE WHEN :promoteBrowse THEN NULL ELSE browse_server_id END,
            remote_book_id = :remoteBookId, cover_url = :coverUrl,
            download_href = :downloadHref, download_formats = :downloadFormats,
            remote_updated_at = :remoteUpdatedAt,
            remote_page_count = :remotePageCount,
            has_audiobook = :hasAudiobook,
            size_bytes = COALESCE(:sizeBytes, size_bytes),
            catalog_series_name = :catalogSeriesName,
            catalog_series_index = :catalogSeriesIndex,
            catalog_folder_id = :catalogFolderId,
            catalog_series_source = :catalogSeriesSource,
            -- Naming a book is the catalog saying it is still there, so
            -- any note that a walk had lost sight of it is now wrong.
            -- Here rather than only in the reconciliation at the end,
            -- because a walk that dies half way still stores its pages:
            -- a book seen by an unfinished walk must not be one miss
            -- away from deletion.
            catalog_missing_since = NULL,
            personal_series_updated_at = CASE
                WHEN series_claim_pending = 0
                    AND user_series_updated_at IS :expectedUserSeriesUpdatedAt
                    THEN :personalSeriesUpdatedAt
                ELSE personal_series_updated_at
            END,
            user_series_name = CASE
                WHEN series_claim_pending = 0
                    AND user_series_updated_at IS :expectedUserSeriesUpdatedAt THEN :userSeriesName
                ELSE user_series_name
            END,
            user_series_index = CASE
                WHEN series_claim_pending = 0
                    AND user_series_updated_at IS :expectedUserSeriesUpdatedAt THEN :userSeriesIndex
                ELSE user_series_index
            END,
            series_override = CASE
                WHEN series_claim_pending = 0
                    AND user_series_updated_at IS :expectedUserSeriesUpdatedAt THEN :seriesOverridden
                ELSE series_override
            END,
            series_index_override = CASE
                WHEN series_claim_pending = 0
                    AND user_series_updated_at IS :expectedUserSeriesUpdatedAt THEN :indexOverridden
                ELSE series_index_override
            END,
            user_series_updated_at = CASE
                WHEN series_claim_pending = 0
                    AND user_series_updated_at IS :expectedUserSeriesUpdatedAt THEN :userSeriesUpdatedAt
                ELSE user_series_updated_at
            END,
            series_claim_pending = CASE
                WHEN :markSeriesClaimPending = 1
                    AND series_claim_pending = 0
                    AND user_series_updated_at IS :expectedUserSeriesUpdatedAt THEN 1
                ELSE series_claim_pending
            END,
            series_name = CASE
                WHEN (CASE
                    WHEN series_claim_pending = 0
                        AND user_series_updated_at IS :expectedUserSeriesUpdatedAt
                        THEN :seriesOverridden
                    ELSE series_override
                END) = 1 THEN CASE
                    WHEN series_claim_pending = 0
                        AND user_series_updated_at IS :expectedUserSeriesUpdatedAt
                        THEN :userSeriesName
                    ELSE user_series_name
                END
                ELSE COALESCE(:catalogSeriesName, file_series_name)
            END,
            series_index = CASE
                -- Same ladder as series_name above, so that a number
                -- never outlives the name it counts within.
                WHEN (CASE
                    WHEN (CASE
                        WHEN series_claim_pending = 0
                            AND user_series_updated_at IS :expectedUserSeriesUpdatedAt
                            THEN :seriesOverridden
                        ELSE series_override
                    END) = 1 THEN CASE
                        WHEN series_claim_pending = 0
                            AND user_series_updated_at IS :expectedUserSeriesUpdatedAt
                            THEN :userSeriesName
                        ELSE user_series_name
                    END
                    ELSE COALESCE(:catalogSeriesName, file_series_name)
                END) IS NULL THEN NULL
                WHEN (CASE
                    WHEN series_claim_pending = 0
                        AND user_series_updated_at IS :expectedUserSeriesUpdatedAt
                        THEN :indexOverridden
                    ELSE series_index_override
                END) = 1 THEN CASE
                    WHEN series_claim_pending = 0
                        AND user_series_updated_at IS :expectedUserSeriesUpdatedAt
                        THEN :userSeriesIndex
                    ELSE user_series_index
                END
                WHEN (CASE
                    WHEN series_claim_pending = 0
                        AND user_series_updated_at IS :expectedUserSeriesUpdatedAt
                        THEN :seriesOverridden
                    ELSE series_override
                END) = 1 THEN NULL
                ELSE COALESCE(:catalogSeriesIndex, file_series_index)
            END,
            series_id = CASE
                WHEN series_claim_pending = 0
                    AND user_series_updated_at IS :expectedUserSeriesUpdatedAt THEN :seriesId
                ELSE series_id
            END
        WHERE url = :url
            AND browse_server_id IS :expectedBrowseServerId
            AND remote_uuid IS :expectedRemoteUuid
            AND link_generation = :expectedLinkGeneration
        """,
    )
    suspend fun updateCatalogFields(
        url: String,
        title: String,
        author: String?,
        remoteUuid: String?,
        remoteBookId: Int?,
        coverUrl: String?,
        downloadHref: String?,
        remoteUpdatedAt: Long?,
        remotePageCount: Int?,
        downloadFormats: String? = null,
        catalogSeriesName: String?,
        catalogSeriesIndex: Double?,
        catalogFolderId: String?,
        catalogSeriesSource: String?,
        userSeriesName: String?,
        userSeriesIndex: Double?,
        seriesOverridden: Boolean,
        indexOverridden: Boolean,
        userSeriesUpdatedAt: Long?,
        expectedUserSeriesUpdatedAt: Long?,
        seriesId: String?,
        personalSeriesUpdatedAt: Long? = null,
        sizeBytes: Long? = null,
        expectedRemoteUuid: String?,
        expectedLinkGeneration: Long,
        expectedBrowseServerId: Long? = null,
        promoteBrowse: Boolean = false,
        markSeriesClaimPending: Boolean = false,
        hasAudiobook: Boolean = false,
    ): Int

    @Query("DELETE FROM books WHERE url IN (:urls)")
    suspend fun deleteByUrls(urls: List<String>)

    @Transaction
    @Query("SELECT * FROM books WHERE remote_uuid IN (:remoteUuids) AND browse_server_id IS NULL")
    suspend fun byRemoteUuids(remoteUuids: List<String>): List<Book>

    /** [byRemoteUuids], plus rows of the saved catalogs in [browseServerIds]. */
    @Transaction
    @Query("SELECT * FROM books WHERE remote_uuid IN (:remoteUuids) AND (browse_server_id IS NULL OR browse_server_id IN (:browseServerIds))")
    suspend fun byRemoteUuidsWithin(remoteUuids: List<String>, browseServerIds: List<Long>): List<Book>

    /**
     * Gives a local book a server identity, after an upload landed.
     *
     * Only the link itself is written: title, series and the rest are
     * the catalog's to fill in on the next refresh, and the row keeps
     * its URL so reading positions and annotations never move.
     */
    @Query(
        """
        UPDATE books
        SET remote_uuid = :remoteUuid, download_href = :downloadHref,
            cover_url = COALESCE(cover_url, :coverUrl),
            remote_updated_at = :remoteUpdatedAt,
            catalog_missing_since = NULL
        WHERE url = :url
        """,
    )
    suspend fun linkToRemote(
        url: String,
        remoteUuid: String,
        downloadHref: String,
        coverUrl: String?,
        remoteUpdatedAt: Long,
    )

    @Query("UPDATE books SET finished_at = :at WHERE url = :url")
    suspend fun setFinishedAt(url: String, at: Long?)

    @Query("UPDATE books SET last_opened_at = :at WHERE url = :url")
    suspend fun touchLastOpened(url: String, at: Long)

    companion object {
        const val MOST_RECENT = """
            SELECT books.* FROM books
            LEFT JOIN reading_progress ON reading_progress.book_url = books.url
            WHERE books.archived_at IS NULL
              AND books.hidden_at IS NULL
              AND (
                  books.last_opened_at IS NOT NULL
                  OR reading_progress.total_progression IS NOT NULL
              )
            ORDER BY MAX(
                COALESCE(books.last_opened_at, 0),
                COALESCE(reading_progress.read_at, reading_progress.updated_at, 0)
            ) DESC
            LIMIT 1
        """

        const val RECENT_BOOKS = """
            SELECT books.* FROM books
            LEFT JOIN reading_progress ON reading_progress.book_url = books.url
            WHERE books.archived_at IS NULL
              AND books.hidden_at IS NULL
              AND (
                  books.last_opened_at IS NOT NULL
                  OR reading_progress.total_progression IS NOT NULL
              )
            ORDER BY MAX(
                COALESCE(books.last_opened_at, 0),
                COALESCE(reading_progress.read_at, reading_progress.updated_at, 0)
            ) DESC
        """
    }
}

/** A user-picked SAF folder that is scanned for EPUB files. */
@Entity(tableName = "library_folders")
data class LibraryFolder(
    @PrimaryKey val url: String,
    @ColumnInfo(name = "added_at") val addedAt: Long,
)

@Dao
interface LibraryFolderDao {
    @Query("SELECT * FROM library_folders ORDER BY added_at")
    suspend fun getAll(): List<LibraryFolder>

    @Query("SELECT * FROM library_folders ORDER BY added_at")
    fun observeAll(): Flow<List<LibraryFolder>>

    @Upsert
    suspend fun upsert(folder: LibraryFolder)

    @Query("DELETE FROM library_folders WHERE url = :url")
    suspend fun delete(url: String)
}

data class CatalogMatchCandidate(val id: Long, val url: String, val modifiedAt: Long?, val sha256: String?)
