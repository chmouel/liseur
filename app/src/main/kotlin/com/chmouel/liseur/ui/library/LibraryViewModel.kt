package com.chmouel.liseur.ui.library

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.chmouel.liseur.container
import com.chmouel.liseur.data.calibre.BookDownloadRepository
import com.chmouel.liseur.data.calibre.DownloadProgress
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookDao
import com.chmouel.liseur.data.db.BookProgression
import com.chmouel.liseur.data.db.BookReadAt
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.db.KosyncPeer
import com.chmouel.liseur.data.db.LibraryFolder
import com.chmouel.liseur.data.db.ReadingProgressDao
import com.chmouel.liseur.data.db.ReadingSession
import com.chmouel.liseur.data.db.RefusedBytes
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.db.SeriesOrderDao
import com.chmouel.liseur.data.db.UploadRefusal
import com.chmouel.liseur.data.db.UploadRefusalDao
import com.chmouel.liseur.data.library.FinishedState
import com.chmouel.liseur.data.library.ImportResult
import com.chmouel.liseur.data.library.LocalLibraryRepository
import com.chmouel.liseur.data.library.SampleEntry
import com.chmouel.liseur.data.library.shareLatest
import com.chmouel.liseur.data.library.fileBookInSeries
import com.chmouel.liseur.data.library.openableUri
import com.chmouel.liseur.data.remote.BookSyncMode
import com.chmouel.liseur.data.remote.BookUploadRepository
import com.chmouel.liseur.data.remote.CatalogStatus
import com.chmouel.liseur.data.remote.RemoteAccountRepository
import com.chmouel.liseur.data.remote.RemoteCatalogRepository
import com.chmouel.liseur.data.remote.RemoteRouter
import com.chmouel.liseur.data.remote.RemoteUrl
import com.chmouel.liseur.data.remote.SeriesExtrasRepository
import com.chmouel.liseur.data.remote.SeriesNameTaken
import com.chmouel.liseur.data.remote.ServerDeleteResult
import com.chmouel.liseur.data.remote.ServerKind
import com.chmouel.liseur.data.remote.UploadPrompts
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.data.settings.AppSettingsRepository
import com.chmouel.liseur.data.settings.UploadPolicy
import com.chmouel.liseur.domain.FilterGroup
import com.chmouel.liseur.domain.FinishedOverride
import com.chmouel.liseur.domain.HomeDesk
import com.chmouel.liseur.domain.LibraryFilterOption
import com.chmouel.liseur.domain.ReadingStatusChoice
import com.chmouel.liseur.domain.readingStatusFor
import com.chmouel.liseur.domain.isNextUp
import com.chmouel.liseur.domain.LibraryFilters
import com.chmouel.liseur.domain.LibraryLayout
import com.chmouel.liseur.domain.LibrarySort
import com.chmouel.liseur.domain.LibraryStyle
import com.chmouel.liseur.domain.ShelfGrouping
import com.chmouel.liseur.domain.SeriesExtras
import com.chmouel.liseur.domain.SeriesPickOption
import com.chmouel.liseur.domain.SeriesShelf
import com.chmouel.liseur.domain.Shelf
import com.chmouel.liseur.domain.ShelfEntry
import com.chmouel.liseur.domain.arrangedBy
import com.chmouel.liseur.domain.asPickOption
import com.chmouel.liseur.domain.displayTitle
import com.chmouel.liseur.domain.groupedIntoSeries
import com.chmouel.liseur.domain.homeDeskOf
import com.chmouel.liseur.domain.ReadingPulse
import com.chmouel.liseur.domain.readingPulseOf
import com.chmouel.liseur.domain.timeLeftMs
import com.chmouel.liseur.domain.mixedShelf
import com.chmouel.liseur.domain.movedItem
import com.chmouel.liseur.domain.renumbered
import com.chmouel.liseur.domain.searchLibrary
import com.chmouel.liseur.domain.seriesKey
import com.chmouel.liseur.domain.shelfStateFor
import com.chmouel.liseur.domain.shelvesOf
import com.chmouel.liseur.domain.syncsPositions
import com.chmouel.liseur.domain.trackLengths
import com.chmouel.liseur.domain.worthShowing
import com.chmouel.liseur.readaloud.PausedListening
import com.chmouel.liseur.readaloud.PausedReadAloud
import com.chmouel.liseur.readaloud.ReadAloudFeature
import com.chmouel.liseur.sync.LibrarySyncBackend
import com.chmouel.liseur.sync.LibraryUploadTarget
import com.chmouel.liseur.sync.PositionSyncCoordinator
import com.chmouel.liseur.sync.SyncScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.readium.r2.shared.publication.Locator
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId

data class ContinueReading(
    val book: Book,
    val progression: Double?,
)

/**
 * The book left paused while it was being read aloud, as the shelf offers
 * to carry on with it: the row names the book and opens it asking the
 * reader to play the listening on.
 */
data class ContinueListening(
    /** The book's URL, which is the name its listening is filed under. */
    val bookId: String,
    /** What the row calls the book. */
    val title: String,
    /** The shelf entry the row opens. */
    val book: Book,
)

/**
 * What the shelf knows of the one paused listening: the record kept, and
 * whether read aloud can take it up and is not already busy with it.
 */
private data class ListeningShelf(
    val record: PausedReadAloud? = null,
    val available: Boolean = false,
    val configured: Boolean = false,
    /** The book whose listening is under way, playing or still landing. */
    val playingBookId: String? = null,
)

/** The Library tab's quick filter chips and how many books each would show. */
data class QuickFilterCounts(
    val all: Int = 0,
    val reading: Int = 0,
    val toRead: Int = 0,
    val finished: Int = 0,
)

/**
 * What the Home hero adds about the current book: the chapter it is open
 * at and how long the rest should take, each null when unknown.
 */
data class HeroDetail(
    val bookUrl: String,
    val chapter: String?,
    val timeLeftMs: Long?,
)

/**
 * A shelf mid-rearrangement.
 *
 * [original] is what it looked like when the mode opened, and is what
 * decides whether Done has anything to write: opening the mode and
 * closing it again must not renumber a series.
 */
data class SeriesReorder(
    val key: String,
    val order: List<String>,
    val original: List<String>,
    val saving: Boolean = false,
)

/** What a [Notice] is about. */
enum class NoticeKind {
    /** The shelf moved under a draft, so nothing was written. */
    SeriesChangedWhileReordering,

    /** Another shelf already answers to the name asked for. */
    SeriesNameTaken,

    /** The rename never reached the server, so the shelf is unchanged. */
    SeriesRenameFailed,
}

/**
 * Something the reader is told once.
 *
 * The [id] is what makes it a distinct message rather than a distinct
 * kind of message: the same thing failing twice has to be shown twice,
 * and a `StateFlow` set to a value equal to the one it holds emits
 * nothing at all.
 */
data class Notice(
    val kind: NoticeKind,
    val id: Long,
)

/**
 * The one message waiting to be shown, held above the screens.
 *
 * Reorder mode can end by the series screen going away underneath it,
 * which is the one moment its own snackbar host cannot show anything.
 * Kept here instead, so whichever screen is mounted picks it up in the
 * host it already has, and one dismissed mid-message hands it on.
 *
 * Acknowledgement is by id rather than by clearing the field. A
 * coroutine cancelled by the branch changing underneath it would
 * otherwise clear a message nobody read, and a consumer that gets there
 * late would wipe a newer one it never showed.
 */
class Notices {
    private val _current = MutableStateFlow<Notice?>(null)
    val current: StateFlow<Notice?> = _current
    private var nextId = 1L

    fun raise(kind: NoticeKind) {
        _current.value = Notice(kind, nextId++)
    }

    fun shown(id: Long) {
        _current.update { if (it?.id == id) null else it }
    }
}

data class LibraryUiState(
    val loading: Boolean = true,
    val books: List<Book> = emptyList(),
    /** All named series, including those with a single book. */
    val series: List<SeriesShelf> = emptyList(),
    /** Multi-volume series matching the library filters. */
    val shelfSeries: List<SeriesShelf> = emptyList(),
    val seriesTabSeries: List<SeriesShelf> = emptyList(),
    /**
     * The grouped grid itself: series piles and standalone books in one
     * order. Empty unless the grouping is on, because it is only built
     * for the grid that draws it.
     */
    val shelfEntries: List<ShelfEntry> = emptyList(),
    val continueReading: ContinueReading? = null,
    /** The book left paused while read aloud, for the shelf's Continue listening row. */
    val continueListening: ContinueListening? = null,
    val catalogStatus: CatalogStatus = CatalogStatus.Idle,
    val downloads: Map<String, DownloadProgress> = emptyMap(),
    val canDownload: Boolean = true,
    /** The saved catalogs whose books may be downloaded, by id. */
    val downloadableBrowse: Set<Long> = emptySet(),
    /**
     * Whether the connected server lets this account delete books from
     * it. calibre-web always has; liseur-sync does where the connection
     * carries the capability and the folder accepts uploads (ADR-0025).
     * Komga has no such affordance at all.
     */
    val canDeleteFromServer: Boolean = false,
    /**
     * Whether the server could delete but this connection was made
     * before it was allowed to.
     *
     * The capability is read once, at connect, and nothing re-reads it
     * afterwards. So granting the scope in the server's web UI leaves
     * the phone unable to use it until it signs in again, and the action
     * simply is not there. Without saying so the reader is left looking
     * for a button that has no reason to be missing.
     */
    val serverDeleteNeedsReconnect: Boolean = false,
    /**
     * Whether the server holds a reading of its own that deleting a
     * book could also forget. liseur-sync does; calibre-web's positions
     * live in the Kobo sync layer and go with the book, so there is
     * nothing separate to ask about.
     */
    val canForgetServerReading: Boolean = false,
    /**
     * Whether deleting takes the whole server book, every format and
     * every reader's progress with it, which the warning has to say.
     */
    val serverDeletesWholeBook: Boolean = false,
    /**
     * Whether a book the reader added here can be sent up to the active
     * upload destination: the connected server, or the active library-sync
     * backend when it takes EPUB uploads (ADR-0078).
     */
    val canUploadToServer: Boolean = false,
    /** Books on their way up right now, by URL. */
    val uploading: Set<String> = emptySet(),
    /** Books the active library-sync backend already has or is getting, by URL. */
    val uploadHeld: Set<String> = emptySet(),
    /**
     * What this server would not take, by book URL.
     *
     * Held so a book that quietly stopped being offered can say why
     * when the reader goes looking, rather than only in a snackbar they
     * may never have seen.
     */
    val refusedUploads: Map<String, RefusedBytes> = emptyMap(),
    /**
     * Books that are on this device and not on the server, waiting to be
     * offered. Empty unless the reader asked to be asked.
     */
    val pendingUploads: List<Book> = emptyList(),
    /** Whether a shared liseur-sync series claim can be cleared. */
    val canResetSharedSeries: Boolean = false,
    /**
     * Whether a series on this server has a name that can be renamed.
     * Only liseur-sync keeps series as entities of their own; elsewhere
     * a shelf is only the name its books happen to share.
     */
    val canRenameSeries: Boolean = false,
    val refreshing: Boolean = false,
    val sort: LibrarySort = LibrarySort.Default,
    val sortReversed: Boolean = false,
    val searchQuery: String = "",
    /**
     * What the search found, best match first, or null when nothing is
     * being searched for. Every book but the hidden ones is looked at,
     * whatever the filters say, and a volume is always itself rather
     * than its series pile.
     */
    val searchResults: List<Book>? = null,
    val filters: LibraryFilters = LibraryFilters.None,
    val isSearchActive: Boolean = false,
    /**
     * Whether the shelf itself is bare, as opposed to a search or a
     * filter having hidden everything on it. The two need saying very
     * differently: one wants books adding, the other wants the search
     * changing.
     */
    val libraryIsEmpty: Boolean = true,
    /** Whether anything is archived, so the way to it is only offered when there is one. */
    val hasArchived: Boolean = false,
    val hasAudiobooks: Boolean = false,
    /**
     * Whether the shelf holds a finished book, which by default is a
     * book it is not showing. What lets an empty-looking shelf say where
     * its books have gone instead of implying they are lost.
     */
    val hasFinished: Boolean = false,
    /**
     * Whether a book server is connected.
     *
     * Without one there is nothing to have not downloaded yet: every
     * book in the library is a file already on the device, so a
     * Downloaded filter would only ever say "all of them".
     */
    val hasServer: Boolean = false,
    /** Whether the connected server or its kosync pairing can sync reading positions. */
    val canSyncPositions: Boolean = false,
    /**
     * Whether the connected catalog is one the reader addresses
     * themselves, so "point at a single shelf" is advice they can act
     * on. Only a Custom (OPDS) connection is: Komga, calibre-web and
     * liseur-sync are told where their books are.
     */
    val catalogIsAddressable: Boolean = false,
    /**
     * Whether to say that the shelf is only part of the catalog.
     *
     * The status alone is not enough. It is the last refresh's and
     * outlives the disconnection that leaves nothing to be partial
     * about, and a reader who has read the notice and put it away is
     * not asking to be told again on every refresh of the same catalog.
     */
    val showCatalogPartial: Boolean = false,
    /** Whether any book knows what series it is in, so the chip is worth offering. */
    val hasSeries: Boolean = false,
    /**
     * The Series tab is showing: series grouping forced on, without being
     * saved. [layout] stays the saved one, so nothing written from it
     * carries the override; [shownShelfGrouping] is what the shelves use.
     */
    val seriesView: Boolean = false,
    /**
     * Every series in the library, for filing a book into one by hand.
     *
     * Taken from the whole shelf rather than from what a search left
     * showing: the series a book is being moved into has nothing to do
     * with the words typed to find the book.
     *
     * Each one carries its cover, its author and its size, because a
     * picker offering two hundred bare names is a picker nobody can
     * choose from — two shelves called *The Expanse* are told apart by
     * what is around the name, not by the name.
     */
    val seriesOptions: List<SeriesPickOption> = emptyList(),
    /**
     * The keys of the series big enough to be shown as series.
     *
     * A card carries a *#3* and a *The Expanse · #3* under its title
     * because the book is one of several; on the only book calling
     * itself a series — which is most of a calibre library, where every
     * standalone is its own series of one — both are noise. The rule is
     * about the size of a group, so it cannot be answered from the book,
     * and the whole grouping is in hand here.
     */
    val shownSeries: Set<String> = emptySet(),
    val canMarkUnreadBooks: Set<String> = emptySet(),
    /** The library style and its options. */
    val layout: LibraryLayout = LibraryLayout(),
    /** How far into each in-progress book the reader is, by URL. */
    val progressions: Map<String, Double> = emptyMap(),
    /** The shelves [LibraryStyle.SHELVES] draws, from [books]; empty in the other styles. */
    val styleShelves: List<Shelf> = emptyList(),
    /**
     * Finished books with a cover, most recently finished first, that
     * [LibraryStyle.SHELVES] hangs on the wall as pictures. Taken from the
     * whole shelf, since finished books are usually filtered out of
     * [books]; empty in the other styles.
     */
    val framedCovers: List<Book> = emptyList(),
    /** The Home tab's desk; empty when neither the Home style nor the bottom bar is in use. */
    val home: HomeDesk = HomeDesk(),
    /** How many shelf books each Library quick filter would show, from the unfiltered shelf. */
    val quickCounts: QuickFilterCounts = QuickFilterCounts(),
    /** How long [LibraryStyle.LIST] draws each book's progress track, by URL; empty elsewhere. */
    val trackLengths: Map<String, Float> = emptyMap(),
)

fun canMarkBookUnread(
    book: Book,
    progression: Double?,
    override: FinishedOverride = FinishedOverride.NONE,
): Boolean = override == FinishedOverride.WANT_TO_READ ||
    shelfStateFor(book, progression, override) != LibraryFilterOption.UNREAD

internal fun matchingSeries(
    series: List<SeriesShelf>,
    filters: LibraryFilters,
    progressions: Map<String, Double>,
    overrides: Map<String, FinishedOverride>,
    rated: Set<String>,
    downloadedAudiobooks: Set<String> = emptySet(),
): List<SeriesShelf> = series.filter { shelf ->
    shelf.volumes.any { volume ->
        val book = volume.book
        filters.accepts(
            book, progressions[book.url], overrides[book.url] ?: FinishedOverride.NONE,
            rated = book.url in rated,
            audioDownloaded = book.url in downloadedAudiobooks,
        )
    }
}

/**
 * The card above the shelf, or nothing when the shelf calls the book
 * unread: "Continue reading" over a bar would be the one place left that
 * disagrees with the filters.
 *
 * [override] is null while no progress row has arrived yet. Nothing is
 * known about the book then, and the card it had while the row loads is
 * the card it keeps, rather than blinking out and back.
 */
internal fun continueReadingFor(
    book: Book,
    progression: Double?,
    override: FinishedOverride?,
): ContinueReading? {
    val eligible = override == null || (
        shelfStateFor(book, progression, override) != LibraryFilterOption.UNREAD &&
            !book.finished && readingStatusFor(null, override).isNextUp()
        )
    return ContinueReading(book, progression).takeIf { eligible }
}

/**
 * Picks the most recently touched book on the shelf that is not marked or
 * counted as unread, so a book glanced at on page one or put back on the
 * unread pile does not hide the book actually being read behind it.
 */
internal fun continueReadingFrom(
    books: List<Book>,
    progressions: Map<String, Double>,
    overrides: Map<String, FinishedOverride>,
    readAt: Map<String, Long>,
): ContinueReading? =
    books
        .asSequence()
        .filter { !it.archived && !it.hidden && (it.lastOpenedAt != null || it.url in progressions) }
        .sortedWith(
            compareByDescending<Book> {
                maxOf(it.lastOpenedAt ?: 0L, readAt[it.url] ?: 0L)
            }.thenBy { it.url },
        )
        .firstNotNullOfOrNull { book ->
            continueReadingFor(book, progressions[book.url], overrides[book.url])
        }

/**
 * The shelf's offer to carry on listening with [record]'s book, or null
 * when it should say nothing.
 *
 * Nothing is offered without read aloud to offer it: a build or a device
 * that cannot read aloud at all, a voice nobody has chosen yet, the
 * archive or a search (where the row is not about what is on screen), a
 * book gone or archived since the pause, and the book already being read
 * aloud, playing or still landing, which leaves nothing to carry on with.
 */
internal fun continueListeningFor(
    books: List<Book>,
    record: PausedReadAloud?,
    available: Boolean,
    configured: Boolean,
    /** The book whose listening is under way, playing or still landing. */
    playingBookId: String?,
    onShelf: Boolean,
): ContinueListening? {
    if (!available || !configured || !onShelf) return null
    val paused = record ?: return null
    if (playingBookId == paused.bookId) return null
    val book = books.firstOrNull { it.url == paused.bookId } ?: return null
    if (book.archived || book.hidden) return null
    return ContinueListening(bookId = paused.bookId, title = book.displayTitle, book = book)
}

/** Whether [book] may be fetched: from its saved catalog if it has one, else the connection. */
fun LibraryUiState.canDownload(book: Book): Boolean = book.browseServerId?.let { it in downloadableBrowse } ?: canDownload

/**
 * A deletion the user asked for that did not happen, and where it was
 * meant to happen, so the library can explain the right thing.
 */
data class DeleteFailure(
    val book: Book,
    val onServer: Boolean,
    val accountClearFailed: Boolean = false,
)

internal enum class AccountClearRemovalResult { NotRequested, Recorded, Failed }

/**
 * Records an opted-in account clear before removing its only local identity.
 * A missing work/account identity or a storage error must not look like a
 * successful opt-out: keep the book until the request is durably recorded.
 */
internal suspend fun removeAfterAccountClear(
    clearSelected: Boolean,
    recordClear: suspend () -> Boolean,
    onClearFailure: suspend (Exception?) -> Unit,
    remove: suspend () -> Unit,
): AccountClearRemovalResult {
    if (!clearSelected) {
        remove()
        return AccountClearRemovalResult.NotRequested
    }

    val recorded =
        try {
            recordClear()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onClearFailure(e)
            return AccountClearRemovalResult.Failed
        }
    if (!recorded) {
        onClearFailure(null)
        return AccountClearRemovalResult.Failed
    }

    remove()
    return AccountClearRemovalResult.Recorded
}

/**
 * A book to open after it was picked by hand: where its bytes are, and
 * what the library calls it. The two differ for a book copied into the
 * app's own storage, and the reading position follows the second.
 */
data class ImportedOpen(
    val url: String,
    val bookUrl: String?,
)

/**
 * A tap on a book that was still on the server: which one, and whether
 * the reader should play on the listening paused in it, as the Continue
 * listening row asks.
 */
data class PendingOpen(
    val url: String,
    val resumeListening: Boolean = false,
)

/** The book to open once its file lands, and how to open it. */
data class ReaderOpenRequest(
    val book: Book,
    val resumeListening: Boolean = false,
)

/**
 * The open request [pending] stands for, or null while its book is not on
 * the shelf or not openable yet.
 */
internal fun pendingOpenRequest(
    pending: PendingOpen,
    books: List<Book>,
): ReaderOpenRequest? {
    val book = books.firstOrNull { it.url == pending.url } ?: return null
    if (book.openableUrl == null) return null
    return ReaderOpenRequest(book, pending.resumeListening)
}

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModel(
    private val library: LocalLibraryRepository,
    private val finishedState: FinishedState,
    private val catalog: RemoteCatalogRepository,
    private val positionSync: PositionSyncCoordinator,
    private val downloads: BookDownloadRepository,
    private val uploads: BookUploadRepository,
    private val prompts: UploadPrompts,
    private val account: RemoteAccountRepository,
    private val router: RemoteRouter,
    private val appSettings: AppSettingsRepository,
    private val progressDao: ReadingProgressDao,
    private val bookDao: BookDao,
    private val seriesOrderDao: SeriesOrderDao,
    private val seriesExtras: SeriesExtrasRepository,
    private val refusals: UploadRefusalDao,
    private val kosyncPeer: Flow<KosyncPeer?> = flowOf(null),
    /**
     * Whether a flavor-provided library-sync backend is the active
     * source, which with no server connected is what keeps a retained
     * kosync pairing in play (ADR-0078).
     */
    externalLibrarySyncActive: Flow<Boolean> = flowOf(false),
    /** Flavor-provided backend that can take EPUB uploads while it is the active source (ADR-0078). */
    private val librarySync: LibrarySyncBackend = LibrarySyncBackend.None,
    /**
     * The app scope, for uploads the reader has already accepted: closing
     * the library while a book is still being fingerprinted must not cancel
     * the write that holds their answer.
     */
    private val appScope: CoroutineScope,
    /** Books whose translations the account could be asked to clear (ADR-0050). */
    accountTranslationBookUrls: Flow<Set<String>> = flowOf(emptySet()),
    /** Records the account's clear of a book's translations; whether there was one to record. */
    private val requestAccountTranslationClear: suspend (String) -> Boolean = { false },
    /** This device's reading sessions, for the Home header and the hero's time left. */
    readingSessions: Flow<List<ReadingSession>> = flowOf(emptyList()),
    /** Quotes from what has been read, for Home; null leaves the card out. */
    private val homeQuotes: com.chmouel.liseur.data.quotes.HomeQuotes? = null,
    /** The vocabulary word due for review, for Home, given the daily new and review limits. */
    private val vocabularyCard: (newLimit: Int, reviewLimit: Int) -> Flow<com.chmouel.liseur.vocabulary.HomeVocabulary?> =
        { _, _ -> flowOf(null) },
    /** Rates the Home word within the daily limits; answers how to take it back, or null when not taken. */
    private val rateVocabulary: suspend (
        com.chmouel.liseur.vocabulary.HomeVocabulary,
        com.chmouel.liseur.vocabulary.Recall,
        newLimit: Int,
        reviewLimit: Int,
    ) -> (suspend () -> Unit)? = { _, _, _, _ -> null },
    /**
     * Reading aloud, for the shelf's Continue listening row. Asked for
     * only once a paused listening exists, so the shelf does not reach
     * for a voice engine to say nothing.
     */
    private val readAloud: () -> ReadAloudFeature = { ReadAloudFeature.None },
    /** The book left paused while read aloud, as the shelf offers it back. */
    private val pausedListening: PausedListening? = null,
    savedState: SavedStateHandle = SavedStateHandle(),
    ratedBooks: Flow<List<String>> = flowOf(emptyList()),
) : ViewModel() {
    private val libraryBooks: Flow<List<Book>> = library.books.shareLatest(viewModelScope)
    private val sessions = readingSessions.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Today's minutes and the day streak for the Home header; null when there is nothing to show. */
    val pulse: StateFlow<ReadingPulse?> =
        appSettings.settings
            .map { it.libraryLayout.homePulse }
            .distinctUntilChanged()
            .combine(sessions) { enabled, all ->
                if (!enabled) return@combine null
                val zone = ZoneId.systemDefault()
                readingPulseOf(all, LocalDate.now(zone), zone)
            }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Where the remove and delete dialogs offer to clear the account's translations too. */
    val accountTranslationBooks: StateFlow<Set<String>> =
        accountTranslationBookUrls.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** Records an opted-in clear before the operation can remove the book's work identity. */
    private suspend fun removeBookAfterAccountClear(
        book: Book,
        clearSelected: Boolean,
        remove: suspend () -> Unit,
    ): Boolean? {
        val result =
            removeAfterAccountClear(
                clearSelected = clearSelected,
                recordClear = { requestAccountTranslationClear(book.url) },
                onClearFailure = { failure ->
                    if (failure == null) {
                        Log.w(TAG, "Could not record the account's translation clear: work identity unavailable")
                    } else {
                        Log.w(TAG, "Could not record the account's translation clear: ${failure.javaClass.simpleName}", failure)
                    }
                    _deleteFailures.emit(DeleteFailure(book, onServer = false, accountClearFailed = true))
                },
                remove = remove,
            )
        return when (result) {
            AccountClearRemovalResult.NotRequested -> false
            AccountClearRemovalResult.Recorded -> true
            AccountClearRemovalResult.Failed -> null
        }
    }

    /**
     * A full sync sends the clear: a book no longer on the shelf has no
     * book sync of its own. Not awaited, so the removal never waits on
     * the network.
     */
    private fun sendAccountClear(owed: Boolean) {
        if (!owed) return
        viewModelScope.launch { positionSync.request(SyncScope.Full, System.currentTimeMillis()) }
    }

    /**
     * What the server adds to the series being looked at, if anything
     * and if there is a server that has anything to add.
     *
     * Null until it arrives and null for ever on calibre-web, which is
     * why the screen is built to want nothing from it.
     */
    private val _openSeriesExtras = MutableStateFlow<SeriesExtras?>(null)
    val openSeriesExtras: StateFlow<SeriesExtras?> = _openSeriesExtras

    /**
     * The book someone tapped to read while it was still on the server.
     * Tapping means "read this", so once the file lands the reader opens by
     * itself; downloads started any other way never do this.
     */
    private val awaitingOpen = MutableStateFlow<PendingOpen?>(null)

    /**
     * Whether the offer to upload has been turned down since the app
     * started. Not written down: "not now" is about now, and a book
     * still sitting only on this device is worth mentioning again on the
     * next run. "Never" is the setting, and it is a different answer.
     */
    private val uploadPromptDismissed = MutableStateFlow(false)

    /** Books that have finished downloading and were asked for by name. */
    val openRequests: Flow<ReaderOpenRequest> =
        awaitingOpen.flatMapLatest { pending ->
            if (pending == null) {
                emptyFlow()
            } else {
                libraryBooks
                    .mapNotNull { books -> pendingOpenRequest(pending, books) }
                    .take(1)
            }
        }

    private val _failedOpens = MutableSharedFlow<Book>(extraBufferCapacity = 1)
    val failedOpens = _failedOpens.asSharedFlow()

    private val _browserDownloads = MutableStateFlow<List<String>>(emptyList())
    val browserDownloads = _browserDownloads.asStateFlow()

    private val _pickedWebPage = MutableStateFlow(false)
    val pickedWebPage = _pickedWebPage.asStateFlow()

    fun dismissBrowserDownload() {
        _browserDownloads.update { it.drop(1) }
    }
    fun dismissPickedWebPage() { _pickedWebPage.value = false }

    // Drops rather than waits. The one collector shows a snackbar, and
    // showSnackbar() does not return until that snackbar is dismissed,
    // so a suspending emit would put the length of a queue of notices
    // between a book and the upload it is announcing. A notice four
    // books out of date is worth less than the one for the book going
    // up now, which is the one this keeps.
    private val _sentUp =
        MutableSharedFlow<Book>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Books the Always policy sent up without asking anyone. */
    val sentUp: Flow<Book> = _sentUp

    private val _deleteFailures = MutableSharedFlow<DeleteFailure>(extraBufferCapacity = 1)

    /** Deletions that did not happen, so the library can say so. */
    val deleteFailures: Flow<DeleteFailure> = _deleteFailures

    private val _openImported = MutableStateFlow<ImportedOpen?>(null)

    /**
     * A freshly shelved book, ready to be opened where it now lives.
     *
     * Held rather than announced once. Shelving a picked file reads its
     * metadata and may hash it, which is long enough for the screen to
     * be rebuilt underneath — a rotation, or coming back from the
     * background — and an answer sent while nothing was listening left
     * the reader with a picker that had apparently done nothing.
     */
    val openImported: StateFlow<ImportedOpen?> = _openImported.asStateFlow()

    fun openImportedHandled() {
        _openImported.value = null
    }

    private val _alreadyShelved = MutableStateFlow<Book?>(null)

    /** A picked file the library already had, for the reader to decide about. */
    val alreadyShelved: StateFlow<Book?> = _alreadyShelved.asStateFlow()

    fun alreadyShelvedHandled() {
        _alreadyShelved.value = null
    }

    private val _hiddenBook = MutableSharedFlow<Book>(extraBufferCapacity = 1)

    /** A book just taken off the shelf, so the removal can be undone. */
    val hiddenBooks: Flow<Book> = _hiddenBook

    /**
     * What the connected account has refused, and whether it still would.
     *
     * A refusal is spent the moment the bytes change: it was recorded
     * against a digest, and a book whose file no longer hashes to it is
     * a different book as far as the server is concerned. That
     * comparison happens in SQL, so nothing has to remember to clear a
     * row when a reader replaces a copy — the row simply stops matching.
     *
     * One flow, keyed by book, rather than a set for the offer and a
     * second query for the sheet: the rule that decides a book is not
     * worth offering and the sentence explaining why it vanished have to
     * be the same fact, or the reader is told one thing and shown
     * another.
     */
    private val refusedByServer: Flow<Map<String, RefusedBytes>> =
        account.server
            .flatMapLatest { server ->
                if (server == null) {
                    flowOf(emptyMap())
                } else {
                    refusals.observeFor(server.accountKey).map { rows ->
                        rows.associateBy { it.bookUrl }
                    }
                }
            }.distinctUntilChanged()

    /**
     * A refusal the reader has not been told about.
     *
     * The row is the notice, not a flow the worker emits into: the
     * worker runs in its own process with no ViewModel to reach, and a
     * refusal that happened while the app was closed is exactly the one
     * worth saying. One collector marks it read, after the snackbar has
     * been dismissed rather than when it goes up, so a notice missed
     * because the process died comes back once more.
     */
    val uploadRefusals: Flow<UploadRefusal> =
        account.server
            .flatMapLatest { server ->
                if (server == null) {
                    flowOf(emptyList())
                } else {
                    refusals.observeUnseen(server.accountKey)
                }
            }.mapNotNull { it.firstOrNull() }
            .distinctUntilChanged()

    /** Records that a refusal has been shown, and only that one. */
    fun refusalSeen(refusal: UploadRefusal) {
        viewModelScope.launch {
            refusals.markSeen(
                bookUrl = refusal.bookUrl,
                accountKey = refusal.accountKey,
                refusedAt = refusal.refusedAt,
                kind = refusal.kind,
                seenAt = System.currentTimeMillis(),
            )
        }
    }

    private val _searchQuery = MutableStateFlow("")
    private val _isSearchActive = MutableStateFlow(false)

    // The Series tab groups by series without saving it, so the grouping
    // and the shelves the reader chose are still there on the Library tab.
    private val _seriesView = savedState.getMutableStateFlow(SERIES_VIEW_KEY, false)

    private suspend fun <T> timedRefresh(stage: String, work: suspend () -> T): T {
        if (!com.chmouel.liseur.BuildConfig.DEBUG) return work()
        val start = android.os.SystemClock.elapsedRealtime()
        android.util.Log.i("LiseurRefresh", "$stage started")
        try {
            return work()
        } finally {
            android.util.Log.i("LiseurRefresh", "$stage ended after ${android.os.SystemClock.elapsedRealtime() - start} ms")
        }
    }

    private val refresher =
        LibraryRefresh(
            scope = viewModelScope,
            scanFolders = { timedRefresh("folders") { library.rescanAll() } },
            refreshCatalog = { timedRefresh("catalog") { catalog.refresh() } },
            syncPositions = { requestedAt, snapshot ->
                timedRefresh("position sync") { positionSync.request(SyncScope.Manual, requestedAt, snapshot) }
            },
        )

    private val continueReading =
        library.mostRecent.flatMapLatest { book ->
            if (book == null) {
                flowOf(null)
            } else {
                progressDao
                    .observe(book.url)
                    .map { row ->
                        continueReadingFor(
                            book = book,
                            progression = row?.totalProgression,
                            override = row?.override,
                        )
                    }
            }
        }

    /** The book left paused while read aloud, or null when none is kept. */
    private val pausedBook: Flow<PausedReadAloud?> = pausedListening?.record ?: flowOf(null)

    /**
     * What the shelf knows of the paused listening, which is everything
     * [continueListeningFor] asks: the record, and whether read aloud is
     * there to take it up and already busy with the same book. Read aloud
     * is asked for here rather than held from the start, so the shelf does
     * not reach for a voice engine to say nothing; asked for on the main
     * thread, which is the only thread the feature agrees to be built on.
     */
    private val listeningShelf: Flow<ListeningShelf> =
        pausedBook
            .flatMapLatest { record ->
                if (record == null) {
                    flowOf(ListeningShelf())
                } else {
                    val feature = readAloud()
                    combine(feature.configured, feature.session) { configured, session ->
                        ListeningShelf(
                            record = record,
                            available = feature.isAvailable,
                            configured = configured,
                            playingBookId = session?.takeIf { it.playing || it.preparing }?.bookId,
                        )
                    }
                }
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Main.immediate)

    private val downloadedAudiobooks = account.server
        .distinctUntilChangedBy { it?.accountKey }
        .flatMapLatest { server ->
            server?.let { router.audiobooksFor(it.kind)?.downloadedBooks(it, libraryBooks) }
                ?: flowOf(emptySet())
        }.distinctUntilChanged()

    val state: StateFlow<LibraryUiState> =
        combine(
            combine(
                libraryBooks,
                continueReading,
                catalog.status,
                downloads.progress,
                account.server,
                refresher.refreshing,
                appSettings.settings,
                progressDao.observeReadAt(),
                progressDao.observeProgressions(),
                uploads.inFlight,
                refusedByServer,
                appSettings.catalogPartialDismissedFor,
                account.browseServers,
                kosyncPeer,
                _seriesView,
                ratedBooks,
                listeningShelf,
                externalLibrarySyncActive,
                librarySync.uploadTarget,
                downloadedAudiobooks,
            ) { values -> values },
            _searchQuery,
            _isSearchActive,
            uploadPromptDismissed,
            prompts.answered,
        ) { baseValues, query, searchActive, promptDismissed, answered ->
            // Taken out here rather than at each view, so that a book
            // off the shelf is off every part of it: not counted, not
            // filtered into anything, and not left inside a series pile
            // whose other volumes are still showing.
            // The grid keys by id, and a repeated one would crash it.
            @Suppress("UNCHECKED_CAST")
            val books = (baseValues[0] as List<Book>).filterNot { it.hidden }.distinctBy { it.id }
            val recent = baseValues[1] as ContinueReading?
            val catalogStatus = baseValues[2] as CatalogStatus

            @Suppress("UNCHECKED_CAST")
            val running = baseValues[3] as Map<String, DownloadProgress>
            val server = baseValues[4] as RemoteServer?

            @Suppress("UNCHECKED_CAST")
            val browseServers = baseValues[12] as List<RemoteServer>
            val refreshing = baseValues[5] as Boolean
            val settings = baseValues[6] as AppSettings
            // Only with the tab bar, which is the only way to leave it.
            val seriesView = baseValues[14] as Boolean && settings.libraryLayout.tabs
            @Suppress("UNCHECKED_CAST")
            val rated = (baseValues[15] as List<String>).toSet()
            val listening = baseValues[16] as ListeningShelf
            val uploadTarget = baseValues[18] as LibraryUploadTarget?
            @Suppress("UNCHECKED_CAST")
            val audioDownloads = baseValues[19] as Set<String>
            val hasAudiobooks = books.any { it.hasAudiobook || it.url in audioDownloads }

            @Suppress("UNCHECKED_CAST")
            val readAtList = baseValues[7] as List<BookReadAt>
            val readAt = readAtList.associate { it.bookUrl to it.readAt }

            @Suppress("UNCHECKED_CAST")
            val progressionList = baseValues[8] as List<BookProgression>
            val progressions =
                progressionList
                    .mapNotNull { row -> row.totalProgression?.let { row.bookUrl to it } }
                    .toMap()
            val overrides = progressionList.associate { row -> row.bookUrl to row.override }
            val canMarkUnreadBooks =
                books
                    .mapNotNullTo(mutableSetOf()) { book ->
                        book.url.takeIf {
                            !book.finished &&
                                canMarkBookUnread(
                                    book = book,
                                    progression = progressions[book.url],
                                    override = overrides[book.url] ?: FinishedOverride.NONE,
                                )
                        }
                    }
            val inProgressBooks = canMarkUnreadBooks.filterTo(mutableSetOf()) { url ->
                overrides[url] != FinishedOverride.WANT_TO_READ
            }

            @Suppress("UNCHECKED_CAST")
            val uploading = baseValues[9] as Set<String>

            @Suppress("UNCHECKED_CAST")
            val refusedRows = baseValues[10] as Map<String, RefusedBytes>
            val partialDismissedFor = baseValues[11] as String?
            val refused = refusedRows.filterValues { it.stillApplies }.keys

            val destination = uploadDestination(server, router, uploadTarget)
            // A server destination relies on its own refusals; Drive has none,
            // and instead leaves out what it already has or was told to keep.
            val refusedForUpload =
                when (destination) {
                    is UploadDestination.LibrarySync ->
                        uploadTarget?.notOffered(books) { librarySync.ownsBook(it) } ?: emptySet()
                    else -> refused
                }
            val uploadHeld =
                uploadTarget?.alreadyTaken(books) { librarySync.ownsBook(it) } ?: emptySet()
            val uploadingUrls = uploading + (uploadTarget?.queued ?: emptySet())

            val onTheShelf = books.filter { !it.archived }
            val allShelves = onTheShelf.groupedIntoSeries(progressions, overrides)

            // A shelf of one is not a series, it is one book wearing a
            // series card. Only the *showing* is narrowed, though: the
            // grouping still knows about them, because a series created
            // by hand on its first book has to stay offerable to the
            // second one. Hiding it from the assign dialog too would
            // make the rule enforce itself, permanently.
            val shelves = allShelves.worthShowing()
            // Keyed by series rather than by book, so that a volume kept
            // out of the grouping — an archived one — still wears its
            // number when the archive brings it back up.
            val shownSeries = shelves.mapTo(mutableSetOf()) { it.key }

            // An option whose control is no longer on screen cannot be
            // used to widen the shelf it narrowed, so it stops counting.
            // Only for the showing, though: what the reader chose stays
            // written down, and reconnecting a server hands it back
            // rather than making them ask for it twice.
            val stored = settings.libraryFilters
            val filters =
                LibraryFilters(
                    options =
                        stored.options.filterTo(mutableSetOf()) { option ->
                            when (option) {
                                LibraryFilterOption.HAS_AUDIOBOOK,
                                LibraryFilterOption.AUDIOBOOK_DOWNLOADED,
                                -> hasAudiobooks

                                LibraryFilterOption.DOWNLOADED,
                                LibraryFilterOption.NOT_DOWNLOADED,
                                -> server != null

                                // Restoring the last archived book empties the
                                // view you are standing in, and takes the way
                                // back to it away with it.
                                LibraryFilterOption.ARCHIVED -> books.any { it.archived }

                                else -> true
                            }
                        },
                    // The grouping is built from the shelf, so there are no
                    // series in the archive to group: an archived book is out
                    // of its series card as much as it is out of the shelf.
                    groupBySeries =
                        (stored.groupBySeries || seriesView) &&
                            shelves.isNotEmpty() &&
                            LibraryFilterOption.ARCHIVED !in stored.options,
                )

            val sortedBooks =
                books.arrangedBy(
                    settings.librarySort,
                    settings.librarySortReversed,
                    readAt,
                )

            val filteredBooks =
                sortedBooks
                    .filter {
                        filters.accepts(
                            it,
                            progressions[it.url],
                            overrides[it.url] ?: FinishedOverride.NONE,
                            rated = it.url in rated,
                            audioDownloaded = it.url in audioDownloads,
                        )
                    }

            // A search is its own list rather than a narrowing of the
            // shelf: it looks past the filters and the series piles, so
            // the shelf underneath is left exactly as it was for when
            // the bar closes. A query nobody can see, or one with
            // nothing in it, is not a search.
            val searchResults =
                if (searchActive && query.isNotBlank()) {
                    searchLibrary(query, books)
                } else {
                    null
                }

            val arrangedSeries =
                shelves.arrangedBy(
                    settings.librarySort,
                    settings.librarySortReversed,
                    readAt,
                )
            val allArrangedSeries = allShelves.arrangedBy(
                settings.librarySort,
                settings.librarySortReversed,
                readAt,
            )

            // A series stands for its volumes, so it survives a
            // narrowing as long as one of them does: asking for
            // unread books should leave a part-read series on the
            // shelf rather than hide the volume that has not been
            // started.
            val narrowedSeries = matchingSeries(arrangedSeries, filters, progressions, overrides, rated, audioDownloads)
            val seriesTabSeries = matchingSeries(allArrangedSeries, filters, progressions, overrides, rated, audioDownloads)

            val quickShelf = if (filters.options.any { it.group == FilterGroup.AUDIOBOOK }) {
                onTheShelf.filter { filters.acceptsAudio(it, it.url in audioDownloads) }
            } else onTheShelf

            val layout = settings.libraryLayout
            val current =
                recent ?: continueReadingFrom(onTheShelf, progressions, overrides, readAt)

            LibraryUiState(
                loading = false,
                books = filteredBooks,
                series = allArrangedSeries,
                shelfSeries = narrowedSeries,
                seriesTabSeries = seriesTabSeries,
                shelfEntries =
                    if (filters.groupBySeries) {
                        mixedShelf(
                            books = filteredBooks,
                            shelves = narrowedSeries,
                            sort = settings.librarySort,
                            reversed = settings.librarySortReversed,
                            readAt = readAt,
                        )
                    } else {
                        emptyList()
                    },
                continueReading = current,
                continueListening =
                    continueListeningFor(
                        books = books,
                        record = listening.record,
                        available = listening.available,
                        configured = listening.configured,
                        playingBookId = listening.playingBookId,
                        // Not over a search or the archive, which are not
                        // the shelf the row offers to carry on with.
                        onShelf = !searchActive && !filters.archived,
                    ),
                catalogStatus = catalogStatus,
                downloads = running,
                canDownload = server?.canDownload != false,
                downloadableBrowse = browseServers.filter { it.canDownload }.mapTo(mutableSetOf()) { it.id },
                canDeleteFromServer = canDeleteFrom(server, router),
                serverDeleteNeedsReconnect = deleteNeedsReconnect(server, router),
                canForgetServerReading =
                    canDeleteFrom(server, router) &&
                        server?.kind == ServerKind.LISEUR_SYNC,
                serverDeletesWholeBook = server?.kind == ServerKind.BOOKORBIT,
                canUploadToServer = destination != null,
                uploading = uploadingUrls,
                uploadHeld = uploadHeld,
                // Kept whether or not it still suppresses the offer: the
                // per-book sheet is the surface that outlives a
                // snackbar, and a reader coming back to a book to ask
                // why it never went up deserves an answer there.
                refusedUploads = refusedRows.filterValues { it.worthSaying },
                // Only under Ask: Always has already sent them and Never
                // is an answer that does not want asking again. Books
                // answered in the reader are gone from here too, or
                // pressing back would ask a second time about a book
                // that was just declined.
                pendingUploads =
                    if (
                        promptDismissed || settings.uploadPolicy != UploadPolicy.ASK
                    ) {
                        emptyList()
                    } else {
                        books
                            .awaitingUpload(destination != null, refusedForUpload)
                            .filterNot { it.url in uploadingUrls || it.url in answered }
                    },
                canResetSharedSeries = server?.kind == ServerKind.LISEUR_SYNC && server.canAdmin,
                canRenameSeries =
                    server?.kind == ServerKind.LISEUR_SYNC &&
                        server.canManageLibrary,
                refreshing = refreshing || catalogStatus is CatalogStatus.Refreshing,
                sort = settings.librarySort,
                sortReversed = settings.librarySortReversed,
                searchQuery = query,
                searchResults = searchResults,
                filters = filters,
                isSearchActive = searchActive,
                libraryIsEmpty = books.none { !it.archived },
                hasArchived = books.any { it.archived },
                hasAudiobooks = hasAudiobooks,
                hasFinished = books.any { !it.archived && it.finished },
                hasServer = server != null,
                canSyncPositions =
                    syncsPositions(
                        server,
                        baseValues[13] as KosyncPeer?,
                        externalLibrarySyncActive = baseValues[17] as Boolean,
                    ),
                catalogIsAddressable = server?.kind == ServerKind.CUSTOM,
                // Not an error and not retryable, so it is not folded
                // into the failure notice: the shelf is real, there is
                // simply more catalog behind it than one pass read.
                // Slash-insensitive, as account identity is: the same
                // catalog written with or without its trailing slash is
                // the same catalog, and a notice put away for it must
                // stay away when the address is corrected.
                // Against the connected catalog, not merely a
                // connected server: the status outlives the account it
                // was set for, and a Custom connection that carries
                // nothing but a sync address has no catalog for it to
                // be about.
                showCatalogPartial =
                    catalogStatus is CatalogStatus.Partial &&
                        server?.catalogUrl != null &&
                        !(
                            partialDismissedFor != null &&
                                RemoteUrl.sameAddress(server.catalogUrl, partialDismissedFor)
                        ),
                hasSeries = shelves.isNotEmpty(),
                seriesView = seriesView,
                seriesOptions = allShelves.map { shelf -> shelf.asPickOption(readAt) },
                shownSeries = shownSeries,
                canMarkUnreadBooks = canMarkUnreadBooks,
                layout = layout,
                progressions = progressions.filterKeys { it in inProgressBooks },
                styleShelves =
                    if (layout.style == LibraryStyle.SHELVES) {
                        val grouping = if (seriesView) ShelfGrouping.SERIES else layout.shelfGrouping
                        shelvesOf(filteredBooks, grouping, shownSeries) { book ->
                            shelfStateFor(book, progressions[book.url], overrides[book.url] ?: FinishedOverride.NONE)
                        }
                    } else {
                        emptyList()
                    },
                framedCovers =
                    if (layout.style == LibraryStyle.SHELVES) {
                        onTheShelf
                            .filter { it.finished && it.effectiveCover != null }
                            .sortedByDescending { it.finishedAt }
                    } else {
                        emptyList()
                    },
                home =
                    if (layout.tabs) {
                        val zone = ZoneId.systemDefault()
                        homeDeskOf(
                            books = books,
                            series = allArrangedSeries,
                            current = current?.book?.url,
                            progressions = progressions,
                            now = System.currentTimeMillis(),
                            thisMonthFrom = LocalDate.now(zone).withDayOfMonth(1).atStartOfDay(zone).toInstant().toEpochMilli(),
                            downloadedAudiobooks = audioDownloads,
                            nextUpEligible = { book ->
                                readingStatusFor(null, overrides[book.url] ?: FinishedOverride.NONE).isNextUp()
                            },
                        ) { book ->
                            shelfStateFor(book, progressions[book.url], overrides[book.url] ?: FinishedOverride.NONE)
                        }
                    } else {
                        HomeDesk()
                    },
                quickCounts =
                    quickShelf
                        .map { shelfStateFor(it, progressions[it.url], overrides[it.url] ?: FinishedOverride.NONE) }
                        .let { states ->
                            QuickFilterCounts(
                                all = states.size,
                                reading = quickShelf.count { book ->
                                    LibraryFilters(setOf(LibraryFilterOption.IN_PROGRESS)).accepts(
                                        book, progressions[book.url], overrides[book.url] ?: FinishedOverride.NONE,
                                    )
                                },
                                toRead = states.count { it == LibraryFilterOption.UNREAD },
                                finished = states.count { it == LibraryFilterOption.FINISHED },
                            )
                        },
                trackLengths = if (layout.style == LibraryStyle.LIST) trackLengths(filteredBooks) else emptyMap(),
            )
        }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryUiState())

    /** The chapter and time left the Home hero shows for the current book. */
    val heroDetail: StateFlow<HeroDetail?> =
        state
            .map { it.continueReading?.book?.url }
            .distinctUntilChanged()
            .flatMapLatest { url ->
                if (url == null) {
                    flowOf(null)
                } else {
                    combine(progressDao.observe(url), sessions) { row, all ->
                        HeroDetail(
                            bookUrl = url,
                            chapter = row?.locatorJson?.let { json ->
                                runCatching { Locator.fromJSON(JSONObject(json))?.title }.getOrNull()
                            }?.takeIf { it.isNotBlank() },
                            timeLeftMs = timeLeftMs(all.filter { it.bookUrl == url }, row?.totalProgression),
                        )
                    }
                }
            }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** A quote from what has been read, while Home asks for one. */
    val homeQuote: StateFlow<com.chmouel.liseur.data.quotes.HomeQuote?> =
        appSettings.settings
            .map { it.libraryLayout.homeQuote }
            .distinctUntilChanged()
            .flatMapLatest { on ->
                val quotes = homeQuotes
                if (!on || quotes == null) {
                    flowOf(null)
                } else {
                    quotes.scanSoon()
                    quotes.quote
                }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** A vocabulary word due for review, while Home asks for one. */
    val homeVocabulary: StateFlow<com.chmouel.liseur.vocabulary.HomeVocabulary?> =
        appSettings.settings
            .map { if (it.libraryLayout.homeVocabulary) it.vocabularyNewLimit to it.vocabularyReviewLimit else null }
            .distinctUntilChanged()
            .flatMapLatest { limits -> limits?.let { (new, reviews) -> vocabularyCard(new, reviews) } ?: flowOf(null) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun rateHomeVocabulary(
        word: com.chmouel.liseur.vocabulary.HomeVocabulary,
        rating: com.chmouel.liseur.vocabulary.Recall,
    ): (suspend () -> Unit)? {
        val settings = appSettings.settings.first()
        return rateVocabulary(word, rating, settings.vocabularyNewLimit, settings.vocabularyReviewLimit)
    }

    fun anotherQuote() {
        viewModelScope.launch { homeQuotes?.another() }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    /**
     * Changes the filters as they are *stored*, not as they are shown.
     *
     * The two differ whenever an option has been quietly ignored — a
     * Downloaded filter with no server behind it — and editing the shown
     * copy would throw that choice away on the next unrelated tap.
     */
    private fun editFilters(edit: (LibraryFilters) -> LibraryFilters) {
        viewModelScope.launch {
            appSettings.editLibraryFilters(edit)
        }
    }

    fun toggleFilter(option: LibraryFilterOption) {
        editFilters { it.toggle(option) }
    }

    /**
     * Narrows the reading axis to [options] alone, or clears it with an
     * empty set, leaving availability and the archive as they were. The
     * Library chips keep the current audiobook choice.
     */
    fun setReadingFilter(options: Set<LibraryFilterOption>) {
        editFilters { stored ->
            stored.copy(
                options = stored.options.filterTo(mutableSetOf()) { it.group != FilterGroup.READING } + options,
            )
        }
    }

    fun setHomeFilter(options: Set<LibraryFilterOption>) {
        editFilters { it.forHomeShelf(options) }
    }

    fun setGroupBySeries(grouped: Boolean) {
        // Ungrouping by hand is leaving the Series tab too.
        if (!grouped) _seriesView.value = false
        editFilters { it.copy(groupBySeries = grouped) }
    }

    /** Steps out of the archive, if in it, keeping every other filter. */
    fun leaveArchive() {
        editFilters { it.copy(options = it.options - LibraryFilterOption.ARCHIVED) }
    }

    /** Shows or leaves the Series tab. */
    fun showSeries(shown: Boolean) {
        _seriesView.value = shown
    }

    fun clearFilters() {
        // The archive is a place rather than a narrowing, so Clear
        // widens the shelf you are standing on instead of walking you
        // off it without asking. The grouping survives too: it is a view
        // mode from the filter menu, not a narrowing to be cleared.
        editFilters { stored ->
            LibraryFilters(
                options =
                    stored.options.filterTo(mutableSetOf()) {
                        it.group == FilterGroup.PLACE
                    },
                groupBySeries = stored.groupBySeries,
            )
        }
    }

    fun setSearchActive(active: Boolean) {
        // The query is deliberately kept when search closes: reopening
        // offers it back, selected, so it can be reused or typed over.
        // The clear button in the bar is what empties it.
        _isSearchActive.value = active
    }

    init {
        // Whatever is already known is in the database and about to be on
        // screen. All a fresh start owes the reader is a look at the
        // folders on the device; the server is asked when they ask.
        refresher.scanQuietly()
        // The archive is a place, and taking the last book out of it
        // shuts the door. Written down rather than merely ignored: a
        // narrowing is worth keeping until it can be used again, but
        // being put back in a room you were shown out of months ago is
        // only ever a surprise.
        viewModelScope.launch {
            combine(libraryBooks, appSettings.settings) { books, settings ->
                settings.libraryFilters.archived && books.none { it.archived }
            }.distinctUntilChanged().collect { stranded ->
                if (stranded) {
                    editFilters { it.copy(options = it.options - LibraryFilterOption.ARCHIVED) }
                }
            }
        }
        // Books shelved before the library read authors, series or the
        // details screen's metadata out of their files are read once,
        // behind the shelf, which is already drawn and does not wait.
        // One pass after another, so they never open the same files at
        // the same time; failures remain eligible for the next launch.
        viewModelScope.launch {
            library.backfillAuthors()
            library.backfillSeries()
            library.backfillMetadata()
        }
        // Under Always, a book that arrives on the device goes up
        // without being asked about. The work is unique per book URL, so
        // this seeing the same book again while it is still queued keeps
        // the first attempt rather than starting a second.
        viewModelScope.launch {
            combine(
                libraryBooks,
                appSettings.settings,
                account.server,
                refusedByServer,
                librarySync.uploadTarget,
            ) { books, settings, server, refused, target ->
                val destination = uploadDestination(server, router, target)
                val refusedForUpload =
                    when (destination) {
                        is UploadDestination.LibrarySync ->
                            target?.notOffered(books) { librarySync.ownsBook(it) } ?: emptySet()
                        else -> refused.filterValues { it.stillApplies }.keys
                    }
                destination to
                    booksToSendUp(
                        books,
                        settings.uploadPolicy,
                        destination != null,
                        refusedForUpload,
                    )
            }.collect { (destination, pending) ->
                when (destination) {
                    null -> Unit
                    is UploadDestination.Server ->
                        pending.forEach {
                            uploads.enqueue(it, accountKey = destination.accountKey)
                            prompts.answer(it.url)
                            // Sending without asking used to be sending without
                            // saying, which is how a book could fail to arrive
                            // with nothing on screen ever having suggested it
                            // was on its way. Best-effort, and deliberately so:
                            // whether anyone is looking at the shelf to be told
                            // must not decide whether the book goes up.
                            _sentUp.tryEmit(it)
                        }
                    is UploadDestination.LibrarySync -> {
                        // Drop what this process already answered: an emission
                        // computed before the row was written would otherwise
                        // say "sending" twice.
                        val toSend = pending.filterNot { prompts.wasAnswered(it.url) }
                        if (toSend.isEmpty()) return@collect
                        // The cutoff this emission was decided under: a picker answer
                        // landing meanwhile decides these books by hand instead.
                        val queued = enqueueUploads(destination.target, toSend, destination.target.offerSince)
                        // Only the books that really gained a row were sent: a refused
                        // one keeps its offer, and nothing claims to be on its way.
                        toSend.filter { it.url in queued }.forEach {
                            prompts.answer(it.url)
                            _sentUp.tryEmit(it)
                        }
                    }
                }
            }
        }
    }

    /**
     * Picks an order. Asking for the order the library is already in
     * turns it round, which is what a second tap on the same thing in a
     * menu is nearly always meant to do.
     */
    fun setLayout(layout: LibraryLayout) {
        // Without the tabs there is no Series tab to be on.
        if (!layout.tabs) _seriesView.value = false
        viewModelScope.launch { appSettings.setLibraryLayout(layout) }
    }

    /** The reader's own shelf grouping, which leaves the Series tab. */
    fun setShelfGrouping(grouping: ShelfGrouping) {
        _seriesView.value = false
        viewModelScope.launch {
            appSettings.setLibraryLayout(appSettings.settings.first().libraryLayout.copy(shelfGrouping = grouping))
        }
    }

    fun setSort(sort: LibrarySort) {
        viewModelScope.launch {
            val current = state.value
            if (current.sort == sort) {
                appSettings.setLibrarySortReversed(!current.sortReversed)
            } else {
                appSettings.setLibrarySort(sort)
                appSettings.setLibrarySortReversed(false)
            }
        }
    }

    /** Reads the library back to front. */
    fun toggleSortDirection() {
        viewModelScope.launch {
            appSettings.setLibrarySortReversed(!state.value.sortReversed)
        }
    }

    /**
     * Pull-to-refresh: look again at the folders, the server's books, and
     * where you got to.
     */
    fun refreshAll() {
        refresher.all()
    }

    /**
     * Coming back to the library after a while, quietly pick up books
     * added or deleted elsewhere.
     */
    fun refreshIfStale() {
        refresher.scanIfStale()
    }

    fun download(book: Book) {
        startForegroundDownload(book)
    }

    /** Fetch a book and open it as soon as it is here. */
    fun downloadAndOpen(
        book: Book,
        resumeListening: Boolean = false,
    ) {
        val pending = PendingOpen(book.url, resumeListening)
        awaitingOpen.value = pending
        startForegroundDownload(book, pending)
    }

    private fun startForegroundDownload(book: Book, pending: PendingOpen? = null) {
        viewModelScope.launch {
            val id = downloads.enqueue(book)
            val result = id?.let { downloads.awaitDownload(it) }
            if (result?.state == androidx.work.WorkInfo.State.FAILED) {
                val url = result.outputData.getString(BookDownloadRepository.KEY_BROWSER_URL)
                val wasWaiting = pending != null && awaitingOpen.compareAndSet(pending, null)
                if (url != null && (pending == null || wasWaiting)) {
                    _browserDownloads.update { it + url }
                } else if (wasWaiting) {
                    _failedOpens.emit(book)
                }
            }
        }
    }

    /** The book arrived, or the reader's attention went elsewhere. */
    fun forgetPendingOpen() {
        awaitingOpen.value = null
    }

    fun cancelDownload(book: Book) {
        if (awaitingOpen.value?.url == book.url) awaitingOpen.value = null
        viewModelScope.launch { downloads.cancel(book) }
    }

    fun removeDownload(
        book: Book,
        clearAccountTranslations: Boolean = false,
    ) {
        viewModelScope.launch {
            val owed =
                removeBookAfterAccountClear(book, clearAccountTranslations) {
                    downloads.removeDownload(book)
                } ?: return@launch
            sendAccountClear(owed)
        }
    }

    /** Deletes a local book's file and drops it from the library. */
    fun deleteLocalBook(
        book: Book,
        clearAccountTranslations: Boolean = false,
    ) {
        viewModelScope.launch {
            val owed =
                removeBookAfterAccountClear(book, clearAccountTranslations) {
                    if (!downloads.deleteLocalBook(book)) {
                        _deleteFailures.emit(DeleteFailure(book, onServer = false))
                    }
                } ?: return@launch
            sendAccountClear(owed)
        }
    }

    /**
     * Deletes the book from the server itself.
     *
     * Only offered where the server has the notion and the account the
     * right: calibre-web by login, liseur-sync by the delete scope.
     * Komga never reaches here — the action is not drawn for it.
     *
     * [forgetReading] is the reader's separate answer about the
     * *server's* copy of their reading. The one on this device goes
     * either way, because the book does.
     */
    fun deleteFromServer(
        book: Book,
        forgetReading: Boolean = false,
    ) {
        viewModelScope.launch {
            val server = account.current()
            val deleter = server?.let { router.deleterFor(it.kind) }
            // A saved-catalog book's id belongs to another server.
            val result =
                if (server == null || deleter == null || book.browseServerId != null) {
                    ServerDeleteResult.Failed(null)
                } else {
                    downloads.deleteFromServer(book, deleter, server, forgetReading)
                }
            if (result !is ServerDeleteResult.Deleted) {
                _deleteFailures.emit(DeleteFailure(book, onServer = true))
            }
        }
    }

    fun setFinished(
        book: Book,
        finished: Boolean,
    ) {
        val report = finishedState.finishReporter()
        viewModelScope.launch {
            finishedState.setFinished(book.url, finished, report)
            positionSync.request(SyncScope.Book(book.url, BookSyncMode.AUTOMATIC), System.currentTimeMillis())
        }
    }

    fun setReadingChoice(book: Book, choice: ReadingStatusChoice) {
        val report = finishedState.finishReporter()
        viewModelScope.launch {
            finishedState.setReadingChoice(book.url, choice, report)
            positionSync.request(SyncScope.Book(book.url, BookSyncMode.AUTOMATIC), System.currentTimeMillis())
        }
    }

    /**
     * Puts a book away, or brings it back. Nothing is deleted and nothing
     * stops syncing: the book is simply not on the shelf.
     */
    fun setArchived(
        book: Book,
        archived: Boolean,
    ) {
        viewModelScope.launch {
            bookDao.setArchived(book.url, if (archived) System.currentTimeMillis() else null)
        }
    }

    /**
     * A series was opened. Ask whoever holds it what else it knows,
     * having first forgotten the last series' answer so a slow reply
     * cannot arrive under the wrong name.
     *
     * The ask for the last series is cancelled outright rather than left
     * to land late: opening one series, going back, and opening another
     * would otherwise let the first server reply overwrite the second,
     * and a summary of the wrong series is worse than none.
     */
    fun openSeries(shelf: SeriesShelf) {
        seriesExtrasJob?.cancel()
        _openSeriesExtras.value = null
        openSeriesId = null
        val seriesId = shelf.volumes.firstNotNullOfOrNull { it.book.shelfSeriesId } ?: return
        openSeriesId = seriesId
        seriesExtrasJob =
            viewModelScope.launch {
                val extras =
                    try {
                        seriesExtras.extras(seriesId)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                if (openSeriesId == seriesId) _openSeriesExtras.value = extras
            }
    }

    private var seriesExtrasJob: Job? = null
    private var openSeriesId: String? = null

    /** Fetches every volume of a series that is not on the device yet. */
    fun downloadMissing(shelf: SeriesShelf) {
        viewModelScope.launch {
            shelf.missing.forEach { downloads.enqueue(it.book) }
        }
    }

    /** Marks the whole series read, for a series read before Liseur held it. */
    fun setSeriesFinished(
        shelf: SeriesShelf,
        finished: Boolean,
    ) {
        val report = finishedState.finishReporter()
        viewModelScope.launch {
            val changed = shelf.volumes.filter { it.finished != finished }
            changed
                .forEach { finishedState.setFinished(it.book.url, finished, report) }
            if (changed.isNotEmpty()) {
                positionSync.request(SyncScope.Full, System.currentTimeMillis())
            }
        }
    }

    fun setSeriesReadingChoice(shelf: SeriesShelf, choice: ReadingStatusChoice) {
        val report = finishedState.finishReporter()
        viewModelScope.launch {
            shelf.volumes.forEach {
                finishedState.setReadingChoice(it.book.url, choice, report)
            }
            positionSync.request(SyncScope.Full, System.currentTimeMillis())
        }
    }

    /** Puts every volume away at once; nothing is deleted, as ever. */
    fun setSeriesArchived(
        shelf: SeriesShelf,
        archived: Boolean,
    ) {
        viewModelScope.launch {
            val at = if (archived) System.currentTimeMillis() else null
            shelf.volumes
                .filter { it.book.archived != archived }
                .forEach { bookDao.setArchived(it.book.url, at) }
        }
    }

    /**
     * Files a book into a series by hand, or out of every series when
     * [name] is blank.
     *
     * Out of every series is a decision and is stored as one: a book
     * taken off a shelf must not be put back on it by the next catalog
     * refresh, which is exactly what a cleared field would let happen.
     */
    fun setBookSeries(
        book: Book,
        name: String?,
        index: Double?,
    ) {
        viewModelScope.launch {
            fileBookInSeries(bookDao, catalog, book, name, index)
        }
    }

    /** Gives the book back to whatever the server or the file said. */
    fun resetBookSeries(book: Book) {
        viewModelScope.launch {
            bookDao.clearSeriesOverride(book.url)
            if (book.browseServerId != null) {
                bookDao.settleBrowseSeriesEdit(book.url)
            } else {
                catalog.retryPendingSeriesClaims()
            }
            // Restoring catalog metadata always removes this reader's personal layer. A shared
            // delete needs an explicit admin route; silently using one here is unsafe.
        }
    }

    /**
     * Takes the shared claim off a book, for an admin, so that every
     * reader gets the series the server's last scan found.
     *
     * Kept apart from [resetBookSeries] because it undoes a different
     * layer on everyone's behalf, not this reader's own choice. There is
     * no pending state for it: it is a library-wide edit an admin makes
     * deliberately while connected, and quietly replaying one later,
     * against a shared claim somebody else has since made, would undo
     * their work instead.
     */
    fun resetBookSharedSeries(book: Book) {
        viewModelScope.launch {
            if (book.browseServerId != null) return@launch
            val server =
                account.current()?.takeIf {
                    it.kind == ServerKind.LISEUR_SYNC && it.canAdmin
                } ?: return@launch
            val credentials = server.credentials ?: return@launch
            val claims = router.seriesClaimsFor(server.kind) ?: return@launch
            try {
                claims.resetSharedSeries(server.baseUrl, credentials, book)
                catalog.refresh()
            } catch (e: IOException) {
                Log.i(TAG, "Could not reset the shared series claim", e)
            }
        }
    }

    /**
     * The shelf being put into order, while it is being put into order.
     *
     * Null except in reorder mode. It holds the draft rather than the
     * database because nothing is written until Done, so a half-finished
     * rearrangement costs nothing.
     */
    private val _reorder = MutableStateFlow<SeriesReorder?>(null)
    val reorder: StateFlow<SeriesReorder?> = _reorder

    private val notices = Notices()
    val notice: StateFlow<Notice?> = notices.current

    fun startReorder(shelf: SeriesShelf) {
        _reorder.value =
            SeriesReorder(
                key = shelf.key,
                order = shelf.volumes.map { it.book.url },
                original = shelf.volumes.map { it.book.url },
            )
    }

    fun cancelReorder() {
        _reorder.value = null
    }

    /**
     * The shelf being reordered stopped existing.
     *
     * A rename or the last volume leaving takes the screen down with the
     * draft on it; saying so is the difference between a refusal and a
     * disappearance.
     */
    fun seriesWentAway() {
        if (_reorder.value == null) return
        _reorder.value = null
        notices.raise(NoticeKind.SeriesChangedWhileReordering)
    }

    fun moveVolume(
        from: Int,
        to: Int,
    ) {
        _reorder.update { it?.copy(order = it.order.movedItem(from, to)) }
    }

    /**
     * Writes the drafted order, if the shelf still holds the books it
     * was drafted from.
     *
     * The membership is re-checked inside the write's own transaction,
     * not here: between reading a flow and committing, a sync worker can
     * add a volume, and the numbering would then be one book short of
     * the shelf it claims to number.
     */
    fun commitReorder() {
        val draft = _reorder.value ?: return
        if (draft.saving) return
        val numbering = renumbered(draft.order, draft.original)
        if (numbering.isEmpty()) {
            _reorder.value = null
            return
        }
        _reorder.value = draft.copy(saving = true)
        viewModelScope.launch {
            val committed = seriesOrderDao.renumber(draft.key, numbering.map { (url, _) -> url })
            if (committed) {
                pushSeriesOrder(numbering.map { (url, _) -> url })
                _reorder.value = null
            } else {
                // Not a guess at what the reader meant for books they
                // never saw: the draft is dropped and the shelf is
                // offered again as it now stands.
                _reorder.value = null
                notices.raise(NoticeKind.SeriesChangedWhileReordering)
            }
        }
    }

    /**
     * Gives a shelf's numbering back to the catalog and the files.
     *
     * Named for what it does. Hand-typed numbers share a column with
     * dragged ones and cannot be told apart, so they go too, and the
     * confirmation says so.
     */
    fun clearCustomVolumeNumbers(shelf: SeriesShelf) {
        viewModelScope.launch {
            val cleared = seriesOrderDao.clearOrder(shelf.key, shelf.volumes.map { it.book.url })
            if (!cleared) {
                notices.raise(NoticeKind.SeriesChangedWhileReordering)
            } else {
                catalog.retryPendingSeriesClaims()
            }
        }
    }

    /**
     * Whether a rename is in flight.
     *
     * The shelf a screen is showing is looked up by name, so the catalog
     * refresh that lands a rename takes the old shelf away before the new
     * one arrives. The screen holds its place while this is true.
     */
    private val _renamingSeries = MutableStateFlow(false)
    val renamingSeries: StateFlow<Boolean> = _renamingSeries

    /** The key of a shelf that has just been renamed, to follow it. */
    private val _renamedSeries = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val renamedSeries: SharedFlow<String> = _renamedSeries

    /** Calls a series something else, for this reader alone (ADR-0020). */
    fun renameSeries(
        shelf: SeriesShelf,
        name: String,
    ) {
        val wanted = name.trim()
        if (wanted.isEmpty() || wanted == shelf.name) return
        pushSeriesName(shelf, wanted)
    }

    /** Gives a shelf back the name the server's last scan gave it. */
    fun resetSeriesName(shelf: SeriesShelf) = pushSeriesName(shelf, null)

    /**
     * Renames the series this shelf stands for, or reverts it.
     *
     * A rename is not stored locally: nothing in this app holds a name
     * for a series apart from the books on it, and rewriting theirs
     * would be a claim about their membership rather than about the
     * shelf. So the server is asked, and the catalog refresh that
     * follows is what brings the new name back. Offline, the rename is
     * simply refused and said so — there is no outbox to queue it in.
     */
    private fun pushSeriesName(
        shelf: SeriesShelf,
        name: String?,
    ) {
        if (_renamingSeries.value) return
        viewModelScope.launch {
            val server =
                account.current()?.takeIf {
                    it.kind == ServerKind.LISEUR_SYNC && it.canManageLibrary
                }
            val credentials = server?.credentials
            val claims = server?.let { router.seriesClaimsFor(it.kind) }
            // The same guard the reorder push uses: a series id names a
            // shelf across the whole library, so renaming from a shelf
            // whose books disagree about which series they are in could
            // rename one this reader is not even looking at.
            val seriesId =
                shelf.volumes
                    .firstOrNull()
                    ?.book
                    ?.seriesId
            if (credentials == null || claims == null || seriesId == null ||
                shelf.volumes.any { it.book.seriesId != seriesId }
            ) {
                notices.raise(NoticeKind.SeriesRenameFailed)
                return@launch
            }
            _renamingSeries.value = true
            try {
                val renamed =
                    if (name == null) {
                        claims.resetSeriesName(server.baseUrl, credentials, seriesId)
                    } else {
                        claims.renameSeries(server.baseUrl, credentials, seriesId, name)
                    }
                catalog.refresh()
                renamed?.let { _renamedSeries.emit(seriesKey(it.name)) }
            } catch (e: SeriesNameTaken) {
                Log.i(TAG, "Series name already taken", e)
                notices.raise(NoticeKind.SeriesNameTaken)
            } catch (e: IOException) {
                Log.i(TAG, "Could not rename the series", e)
                notices.raise(NoticeKind.SeriesRenameFailed)
            } finally {
                _renamingSeries.value = false
            }
        }
    }

    private suspend fun pushSeriesOrder(urlsInOrder: List<String>) {
        val server =
            account.current()?.takeIf {
                it.kind == ServerKind.LISEUR_SYNC && it.canManageLibrary
            } ?: return
        val credentials = server.credentials ?: return
        val claims = router.seriesClaimsFor(server.kind) ?: return
        val byUrl = bookDao.getByUrls(urlsInOrder).associateBy { it.url }
        val books = urlsInOrder.mapNotNull(byUrl::get)
        if (books.size != urlsInOrder.size) return
        try {
            claims.reorderPersonalSeries(server.baseUrl, credentials, books)
        } catch (e: IOException) {
            Log.i(TAG, "Could not push the series order", e)
        }
    }

    /** Marks a message as shown. */
    fun noticeShown(id: Long) = notices.shown(id)

    fun addFolder(treeUri: Uri) {
        viewModelScope.launch { library.addFolder(treeUri) }
    }

    /**
     * Indexes a single picked file, and says which book it turned out
     * to be.
     *
     * A file picked by hand is very often one the library already has:
     * the folder scan and the file picker spell the same document
     * differently, and until this was resolved the book was shelved
     * twice (issue #147). The reader is told rather than silently sent
     * to the entry they already had, because being handed a book they
     * did not think they owned is confusing in the other direction.
     */
    fun importBook(uri: Uri) {
        viewModelScope.launch {
            when (val result = library.importBook(uri)) {
                is ImportResult.Added -> {
                    result.book.openableUri()?.let {
                        // Named by its library row, not by the file: the
                        // reading position is keyed to the row, and opening
                        // under any other name records it where the shelf
                        // will never look.
                        _openImported.value = ImportedOpen(it, result.book.url)
                    }
                }

                is ImportResult.AlreadyShelved -> {
                    _alreadyShelved.value = result.book
                }

                // Nothing readable came back, so the reader is left with
                // the file they picked: opening it is still worth a try,
                // and failing to shelve a book is no reason to refuse to
                // show it.
                ImportResult.Failed -> {
                    _openImported.value = ImportedOpen(uri.toString(), null)
                }

                ImportResult.WebPage -> _pickedWebPage.value = true
            }
        }
    }

    /** The sample being fetched or opened, and how far a download has got. */
    internal data class SampleProgress(val id: String, val downloaded: Long = 0L, val total: Long = 0L)

    private val _sampleProgress = MutableStateFlow<SampleProgress?>(null)
    internal val sampleProgress: StateFlow<SampleProgress?> = _sampleProgress.asStateFlow()

    /** A sample whose last attempt failed; [wifiOnly] when mobile data is not allowed. */
    internal data class SampleFailure(val id: String, val wifiOnly: Boolean = false)

    private val _sampleFailed = MutableStateFlow<SampleFailure?>(null)

    /** The sample whose last attempt failed, so its card offers Retry. */
    internal val sampleFailed: StateFlow<SampleFailure?> = _sampleFailed.asStateFlow()

    private val _sampleOpened = MutableStateFlow(0)

    /** Incremented when a sample finishes importing and opens in the reader. */
    internal val sampleOpened: StateFlow<Int> = _sampleOpened.asStateFlow()

    internal val sampleCatalog: StateFlow<List<SampleEntry>> = flow { emit(library.sampleCatalog()) }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private var sampleJob: Job? = null

    internal fun openSample(entry: SampleEntry) {
        if (sampleJob?.isActive == true) return
        _sampleProgress.value = SampleProgress(entry.id, total = if (entry.bundled) 0L else entry.bytes)
        _sampleFailed.value = null
        sampleJob = viewModelScope.launch {
            try {
                val result = library.importSample(entry) { done, total ->
                    _sampleProgress.value = SampleProgress(entry.id, done, total)
                }
                val book = when (result) {
                    null -> {
                        _sampleFailed.value = SampleFailure(entry.id, wifiOnly = true)
                        return@launch
                    }
                    is ImportResult.Added -> result.book
                    is ImportResult.AlreadyShelved -> result.book
                    ImportResult.Failed, ImportResult.WebPage -> null
                }
                val openable = book?.openableUri()
                if (openable != null) {
                    _sampleOpened.value++
                    _openImported.value = ImportedOpen(openable, book.url)
                } else {
                    _sampleFailed.value = SampleFailure(entry.id)
                }
            } finally {
                _sampleProgress.value = null
            }
        }
    }

    fun cancelSample() {
        sampleJob?.cancel()
    }

    /** Takes a book off the shelf without touching its file. */
    fun removeFromLibrary(
        book: Book,
        clearAccountTranslations: Boolean = false,
    ) {
        viewModelScope.launch {
            val owed =
                removeBookAfterAccountClear(book, clearAccountTranslations) {
                    library.removeFromLibrary(book)
                } ?: return@launch
            sendAccountClear(owed)
            _hiddenBook.emit(book)
        }
    }

    /** Puts a book back, from the undo notice or the hidden list alike. */
    fun unhide(bookUrl: String) {
        viewModelScope.launch { library.unhide(bookUrl) }
    }

    /** Watched folders, so Settings can list and remove them. */
    val libraryFolders: Flow<List<LibraryFolder>> = library.folders

    /**
     * Stops watching a folder and removes the books only it held.
     *
     * On [viewModelScope] rather than the caller's composition scope:
     * this walks SAF, one round trip per book per surviving folder, and a
     * rotation part-way through would otherwise cancel it silently and
     * leave the folder sitting there.
     */
    fun removeFolder(folder: LibraryFolder) {
        viewModelScope.launch { library.removeFolder(folder) }
    }

    /** Books taken off the shelf, with their files left where they are. */
    val hidden: Flow<List<Book>> = library.hidden

    /**
     * Sends one book the reader added here up to the server.
     *
     * Asking by hand always tries again, whatever this account said last
     * time: the reader may have replaced the file, or the server may
     * have been fixed, and neither is something the app can see. So the
     * refusal is cleared first — which is also what makes the book
     * offerable again if this attempt does not reach a verdict.
     */
    fun uploadToServer(book: Book) {
        send(listOf(book))
        uploadPromptDismissed.value = true
    }

    /** Accepts the offer covering everything on the device but not the server. */
    fun uploadPending() {
        send(state.value.pendingUploads)
        uploadPromptDismissed.value = true
    }

    private fun send(books: List<Book>) {
        if (books.isEmpty()) return
        appScope.launch {
            val destination = uploadDestination(account.current(), router, librarySync.uploadTarget.first())
            when (destination) {
                null -> Unit
                is UploadDestination.Server ->
                    books.forEach { book ->
                        refusals.clear(book.url, destination.accountKey)
                        uploads.enqueue(book, accountKey = destination.accountKey, manual = true)
                        prompts.answer(book.url)
                    }
                is UploadDestination.LibrarySync -> {
                    val queued = enqueueUploads(destination.target, books)
                    books.filter { it.url in queued }.forEach { prompts.answer(it.url) }
                }
            }
        }
    }

    /**
     * Queues [books] for [target], answering the book URLs that really gained a row.
     *
     * On the app scope: fingerprinting comes first, so a reader who leaves the library
     * mid-write must not cancel it and leave queued rows with no worker behind them.
     */
    private suspend fun enqueueUploads(
        target: LibraryUploadTarget,
        books: List<Book>,
        expectedOfferSince: Long? = null,
    ): Set<String> = appScope.async {
        librarySync.enqueueUploads(target.accountKey, books, expectedOfferSince)
    }.await()

    /**
     * Accepts the offer and stops it being made again.
     *
     * The setting this writes is the same one the server screen shows;
     * it is offered beside the question so that "stop asking me" does
     * not mean going to look for where that is said.
     */
    fun uploadPendingAlways() {
        viewModelScope.launch { appSettings.setUploadPolicy(UploadPolicy.ALWAYS) }
        uploadPending()
    }

    /** Turns the offer down for now; it comes back next time the app does. */
    fun dismissUploadPrompt() {
        state.value.pendingUploads.forEach { prompts.answer(it.url) }
        uploadPromptDismissed.value = true
    }

    /**
     * Puts the part-read notice away for the catalog now connected.
     *
     * Remembered against the address rather than as a flag, so it stays
     * away for this catalog and is raised again for the next one.
     */
    fun dismissCatalogPartial() {
        viewModelScope.launch {
            val catalogUrl = account.server.first()?.catalogUrl ?: return@launch
            appSettings.setCatalogPartialDismissedFor(catalogUrl)
        }
    }

    companion object {
        private const val TAG = "LibraryViewModel"
        private const val SERIES_VIEW_KEY = "seriesView"

        val Factory: ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    val app = checkNotNull(this[APPLICATION_KEY])
                    val container = app.container
                    LibraryViewModel(
                        library = container.libraryRepository,
                        finishedState = container.finishedState,
                        catalog = container.remoteCatalog,
                        positionSync = container.positionSync,
                        downloads = container.bookDownloads,
                        uploads = container.bookUploads,
                        prompts = container.uploadPrompts,
                        account = container.remoteAccount,
                        router = container.remoteRouter,
                        appSettings = container.appSettings,
                        progressDao = container.database.readingProgressDao(),
                        bookDao = container.database.bookDao(),
                        seriesOrderDao = container.database.seriesOrderDao(),
                        seriesExtras = container.seriesExtras,
                        refusals = container.database.uploadRefusalDao(),
                        kosyncPeer = container.kosyncAccount.peer,
                        externalLibrarySyncActive = container.librarySync.active,
                        librarySync = container.librarySync,
                        appScope = container.applicationScope,
                        accountTranslationBookUrls = container.accountTranslationClears.observeBooks(),
                        requestAccountTranslationClear = container::requestAccountTranslationClear,
                        readingSessions = container.database.readingSessionDao().observeAll(),
                        homeQuotes = container.homeQuotes,
                        vocabularyCard = container.vocabulary::homeCard,
                        rateVocabulary = { word, rating, newLimit, reviewLimit ->
                            container.vocabulary.review(word, rating, newLimit, reviewLimit)
                                ?.let { undo -> { container.vocabulary.undoReview(undo) } }
                        },
                        readAloud = { container.readAloud },
                        pausedListening = container.pausedListening,
                        savedState = createSavedStateHandle(),
                        ratedBooks = container.database.bookEvaluationDao().observeRatedBooks(),
                    )
                }
            }
    }
}

/**
 * Whether a book added here could be sent up at all: there is a server,
 * the account holds the right, and the kind takes uploads.
 *
 * The offer and the per-book action both ask this, so they can never
 * disagree about whether uploading is a thing that can happen.
 */
internal fun canUploadTo(
    server: RemoteServer?,
    router: RemoteRouter,
): Boolean = server != null && server.canUpload && router.uploaderFor(server.kind) != null

/**
 * Whether a book on the server could be deleted from it.
 *
 * The kind must have a deleter, and — for liseur-sync and BookOrbit —
 * the connection must carry the capability (ADR-0025). calibre-web keeps
 * the gate it has always had: its permission is not a stored flag, and
 * requiring one would silently switch the action off for every server
 * paired before that column existed.
 */
internal fun canDeleteFrom(
    server: RemoteServer?,
    router: RemoteRouter,
): Boolean = server != null && router.deleterFor(server.kind) != null && server.holdsDeletePermission()

/**
 * Whether the connection itself carries the right to delete, as opposed
 * to the kind being able to at all.
 *
 * liseur-sync says so per connection, because its permission is a token
 * scope the server grants (ADR-0025). calibre-web has no such flag and
 * never had: its permission is the login, which is checked when the
 * delete is attempted. Reading the stored flag for it would turn the
 * action off for every server paired before the column existed, since
 * nothing re-runs setup on an upgrade. BookOrbit reports the
 * `library_delete_books` permission at sign-in, and that answer is the
 * stored flag.
 */
internal fun RemoteServer.holdsDeletePermission(): Boolean = (kind != ServerKind.LISEUR_SYNC && kind != ServerKind.BOOKORBIT) || canDelete

/**
 * Whether deleting is off only because this connection is older than
 * the permission.
 *
 * The kind can delete and the server would allow it; the token this
 * device holds was minted without the scope. Signing in again is the
 * whole fix, which is worth saying out loud where the action would
 * otherwise be.
 */
internal fun deleteNeedsReconnect(
    server: RemoteServer?,
    router: RemoteRouter,
): Boolean =
    server != null &&
        // BookOrbit's permission is the administrator's to grant, and a
        // reader without it is the ordinary case, not an old token.
        server.kind == ServerKind.LISEUR_SYNC &&
        router.deleterFor(server.kind) != null &&
        !server.holdsDeletePermission()

/**
 * A book that exists only on this device.
 *
 * Its identity is a file here rather than a server's name for it, and
 * nothing has linked it to a copy on the server yet. Both halves matter:
 * a book downloaded from a server keeps that server's URL and loses its
 * `remoteUuid` when the account changes, so neither test alone tells a
 * book of ours from one that came from somewhere else.
 *
 * This is the single answer to "could this book be uploaded?" — the
 * offer and the per-book action must not each decide for themselves.
 */
internal fun Book.livesOnlyOnThisDevice(): Boolean = remoteUuid == null && !ServerKind.isRemoteUrl(url)

/**
 * What to do about a book that has just been added, in one place.
 *
 * The reader asks this of a book handed over by another app, and the
 * shelf asks it of a book that arrived through the picker. Both must
 * reach the same verdict, so neither works it out for itself.
 *
 * [alreadyAnswered] is what stops the two of them arguing: a book
 * answered in the reader must not be asked about again on the shelf a
 * moment later. See `UploadPrompts`, which remembers that for as long
 * as the process lives and no longer.
 */
internal enum class UploadDecision { SEND, ASK, NOTHING }

internal fun uploadOnOpen(
    book: Book,
    policy: UploadPolicy,
    canUpload: Boolean,
    alreadyAnswered: Boolean,
    refused: Set<String> = emptySet(),
): UploadDecision =
    when {
        // Offering what the server will refuse is worse than offering
        // nothing, and a book it already has is not a question.
        !canUpload || !book.mayGoUp() -> UploadDecision.NOTHING

        // Already offered to this account, already refused. Asking again
        // every launch, forever, with nothing said about why, is the bug
        // this whole thing exists for. The per-book action still reaches
        // it, which is the way back.
        book.url in refused -> UploadDecision.NOTHING

        alreadyAnswered -> UploadDecision.NOTHING

        policy == UploadPolicy.NEVER -> UploadDecision.NOTHING

        policy == UploadPolicy.ALWAYS -> UploadDecision.SEND

        else -> UploadDecision.ASK
    }

/**
 * The books that should go up without anyone being asked.
 *
 * The ALWAYS policy is read here and nowhere else. The library watches
 * the shelf with it and the reader applies it to a book just handed
 * over by another app; both have to reach the same verdict, so neither
 * gets to work it out for itself. Whether uploading is possible at all
 * still comes from [canUploadTo], the single answer to that question.
 */
internal fun booksToSendUp(
    books: List<Book>,
    policy: UploadPolicy,
    canUpload: Boolean,
    refused: Set<String> = emptySet(),
): List<Book> =
    books.filter {
        uploadOnOpen(it, policy, canUpload, alreadyAnswered = false, refused = refused) ==
            UploadDecision.SEND
    }

/**
 * The books that are on this device and nowhere else.
 *
 * Archived books are left out: taking a book off the shelf is not the
 * moment to volunteer sending it somewhere. Asking for one by hand is a
 * different question, so the per-book action does not apply this.
 */
internal fun List<Book>.awaitingUpload(
    canUpload: Boolean,
    refused: Set<String> = emptySet(),
): List<Book> {
    if (!canUpload) return emptyList()
    return filter { it.mayGoUp() && it.url !in refused }
}

/**
 * Whether a book is one the server has not got and would be given.
 *
 * A book the reader has put away or taken off the shelf is not offered
 * up. Sending it would put it on their other devices, which is the
 * opposite of what they asked for.
 */
internal fun Book.mayGoUp(): Boolean = livesOnlyOnThisDevice() && archivedAt == null && hiddenAt == null

/** The grouping the shelves are drawn with: series on the Series tab, the saved one otherwise. */
val LibraryUiState.shownShelfGrouping: ShelfGrouping
    get() = if (seriesView) ShelfGrouping.SERIES else layout.shelfGrouping

