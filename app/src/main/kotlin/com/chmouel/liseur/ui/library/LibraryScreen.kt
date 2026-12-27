package com.chmouel.liseur.ui.library

import androidx.activity.compose.BackHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import com.chmouel.liseur.domain.FilterGroup
import com.chmouel.liseur.domain.HomeShelfKind
import com.chmouel.liseur.domain.LibraryFilterOption
import com.chmouel.liseur.domain.LibraryFilters
import com.chmouel.liseur.domain.LibraryLayout
import com.chmouel.liseur.domain.LibrarySort
import com.chmouel.liseur.domain.LibraryStyle
import com.chmouel.liseur.domain.ShelfGrouping
import com.chmouel.liseur.domain.SeriesShelf
import com.chmouel.liseur.domain.ReadingPulse
import com.chmouel.liseur.domain.ShelfEntry
import com.chmouel.liseur.domain.displayAuthor
import com.chmouel.liseur.domain.displayTitle
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import kotlinx.coroutines.flow.Flow
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.chmouel.liseur.ui.browseCover
import com.chmouel.liseur.R
import com.chmouel.liseur.LiseurApplication
import com.chmouel.liseur.translate.WholeBookTranslationScreen
import com.chmouel.liseur.translate.wholeBookStateLabel
import com.chmouel.liseur.data.remote.CatalogStatus
import com.chmouel.liseur.data.remote.SyncFailure
import com.chmouel.liseur.data.remote.SyncOutcome
import com.chmouel.liseur.ui.BusyBar
import com.chmouel.liseur.ui.navigation.MainTab
import com.chmouel.liseur.ui.navigation.MainTabsState
import com.chmouel.liseur.ui.navigation.mainTabBarSpace
import com.chmouel.liseur.ui.navigation.rememberMainTabsState
import com.chmouel.liseur.ui.messageRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookProgression
import com.chmouel.liseur.domain.FinishedOverride
import com.chmouel.liseur.domain.ReadingStatusChoice
import com.chmouel.liseur.data.db.RefusedBytes
import com.chmouel.liseur.data.db.UploadRefusal
import com.chmouel.liseur.data.calibre.DownloadProgress
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.LiseurModalBottomSheet
import com.chmouel.liseur.ui.UploadBookOfferDialog
import com.chmouel.liseur.ui.BRAND_TILE_ASPECT
import com.chmouel.liseur.ui.BusyIndicator
import com.chmouel.liseur.ui.brandTileHeight
import com.chmouel.liseur.ui.library.styles.LibraryStyleSheet
import com.chmouel.liseur.ui.library.styles.ListLibrary
import com.chmouel.liseur.ui.library.styles.RevealInsertedRow
import com.chmouel.liseur.ui.library.styles.ShelvesLibrary
import com.chmouel.liseur.ui.library.styles.HomeLibrary
import com.chmouel.liseur.ui.library.styles.isUnderway
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.coverMinSize
import com.chmouel.liseur.ui.libraryBarHeight
import com.chmouel.liseur.ui.windowWidth
import com.chmouel.liseur.ui.withoutBottom
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.chmouel.liseur.domain.searchMatchRanges
import com.chmouel.liseur.domain.seriesKey
import com.chmouel.liseur.vocabulary.Recall
import com.chmouel.liseur.vocabulary.formatInterval
import com.chmouel.liseur.vocabulary.rememberIntervalFormat
import com.chmouel.liseur.vocabulary.scheduleVocabulary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryScreen(
    state: LibraryUiState,
    onAddBook: () -> Unit,
    onAddFolder: () -> Unit,
    onBookSelected: (Book) -> Unit,
    /** Opens [Book] to play the listening paused in it, as Continue listening asks. */
    onResumeListening: (Book) -> Unit,
    /** Opens [Book] to listen to its audiobook, as Book details' Listen does. */
    onListen: (Book) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenNotes: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenVocabulary: () -> Unit,
    /** Opens the sheet that turns translation on; shown in the menu only when set. */
    onSetUpTranslation: (() -> Unit)? = null,
    onOpenTranslationSettings: () -> Unit,
    onOpenBookStats: (Book) -> Unit,
    onOpenBookDetails: (Book) -> Unit,
    onEditBookDetails: (Book) -> Unit = onOpenBookDetails,
    onShareBookFile: (Book) -> Unit,
    onSaveBookCopy: (Book) -> Unit,
    onConnectServer: () -> Unit,
    onConnectEmptyLibrary: () -> Unit = onConnectServer,
    onOpenSyncSettings: () -> Unit = onConnectServer,
    onBrowseLibraries: () -> Unit,
    onDownload: (Book) -> Unit,
    onCancelDownload: (Book) -> Unit,
    onRemoveDownload: (Book, clearAccountTranslations: Boolean) -> Unit,
    onSetReadingChoice: (Book, ReadingStatusChoice, Boolean) -> Unit,
    onSetArchived: (Book, Boolean) -> Unit,
    onDeleteLocal: (Book, clearAccountTranslations: Boolean) -> Unit,
    onRemoveFromLibrary: (Book, clearAccountTranslations: Boolean) -> Unit,
    onUnhide: (String) -> Unit,
    hiddenBooks: Flow<Book>,
    onDeleteFromServer: (Book, Boolean) -> Unit,
    /** Books whose translations the remove and delete dialogs may clear from the account. */
    accountTranslationBooks: Set<String> = emptySet(),
    onUploadToServer: (Book) -> Unit,
    onUploadPending: () -> Unit,
    onUploadPendingAlways: () -> Unit,
    onDismissUploadPrompt: () -> Unit,
    onDismissCatalogPartial: () -> Unit,
    deleteFailures: Flow<DeleteFailure>,
    onRefresh: () -> Unit,
    onSyncNow: suspend () -> SyncOutcome,
    onSetSort: (LibrarySort) -> Unit,
    onToggleSortDirection: () -> Unit,
    onDownloadAndOpen: (Book, resumeListening: Boolean) -> Unit,
    snackbarHost: SnackbarHostState,
    sentUp: Flow<Book>,
    uploadRefusals: Flow<UploadRefusal>,
    onRefusalShown: (UploadRefusal) -> Unit,
    onPendingOpenHandled: () -> Unit,
    onSearchQueryChange: (String) -> Unit = {},
    onToggleFilter: (LibraryFilterOption) -> Unit = {},
    onSetGroupBySeries: (Boolean) -> Unit = {},
    onShowSeries: (Boolean) -> Unit = {},
    /** Narrows the Library to one reading state, or clears that axis with an empty set. */
    onSetReadingFilter: (Set<LibraryFilterOption>) -> Unit = {},
    onSetHomeFilter: (Set<LibraryFilterOption>) -> Unit = {},
    onClearFilters: () -> Unit = {},
    onSetLayout: (LibraryLayout) -> Unit = {},
    onSetShelfGrouping: (ShelfGrouping) -> Unit = {},
    /** Today's reading and the day streak, for the Home header. */
    pulse: ReadingPulse? = null,
    /** The chapter and time left of the book the Home hero shows. */
    heroDetail: HeroDetail? = null,
    /** A quote from what has been read, shown on Home. */
    homeQuote: com.chmouel.liseur.data.quotes.HomeQuote? = null,
    onOpenQuote: (com.chmouel.liseur.data.quotes.HomeQuote) -> Unit = {},
    onEditQuoteNote: (com.chmouel.liseur.data.quotes.HomeQuote) -> Unit = onOpenQuote,
    onAnotherQuote: () -> Unit = {},
    /** A vocabulary word due for review, shown on Home. */
    homeVocabulary: com.chmouel.liseur.vocabulary.HomeVocabulary? = null,
    onReviewVocabulary: () -> Unit = {},
    vocabularyMenu: @Composable (Long, Boolean, () -> Unit) -> Unit = { _, _, _ -> },
    /** Rates the Home word; answers how to take the rating back, or null when it was not taken. */
    onRateVocabulary: suspend (com.chmouel.liseur.vocabulary.HomeVocabulary, Recall) -> (suspend () -> Unit)? =
        { _, _ -> null },
    onSetSearchActive: (Boolean) -> Unit = {},
    onSeriesSelected: (SeriesShelf) -> Unit = {},
    onStartWithFreeBooks: () -> Unit = {},
    samples: SamplePicker? = null,
    onRestoreBackup: () -> Unit = {},
    notice: Notice? = null,
    onNoticeShown: (Long) -> Unit = {},
    widgetBook: Book? = null,
    onWidgetBookHandled: () -> Boolean = { true },
    /** The bottom bar's state; the bar itself is drawn above the screens. */
    tabs: MainTabsState = rememberMainTabsState(),
    forcedView: MainTab? = null,
    onNavigateToTab: ((MainTab) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    // Which cut of the reading mark to draw.  Asked of the scheme in
    // force rather than of the resource qualifiers, so it follows the
    // app's own dark setting even when the system disagrees.
    val darkMark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    // The bar shows the illustration at the size the window can afford.
    val barWidth = windowWidth()
    val tileHeight = brandTileHeight(barWidth)
    // Keyed to the picture, not to the window class: a seven-inch
    // e-reader lands just under Material's tablet threshold, and the
    // bar should follow the size of the tile it is holding.
    val wide = tileHeight >= 64.dp
    val classicState = rememberLazyGridState()
    val homeState = rememberLazyListState()
    val shelvesState = rememberLazyListState()
    val seriesState = rememberLazyListState()
    val listState = rememberLazyGridState()
    // Results get a grid of their own, so they always start at the top
    // and closing search finds the shelf scrolled where it was left.
    val searchGridState = rememberLazyGridState()
    LaunchedEffect(state.searchQuery) { searchGridState.scrollToItem(0) }
    val context = LocalContext.current
    val downloading = stringResource(R.string.download_in_progress)
    val downloadsNotAllowed = stringResource(R.string.downloads_not_allowed)
    var sheetBook by remember { mutableStateOf<Book?>(null) }
    var confirmServerDelete by remember { mutableStateOf<Book?>(null) }
    var confirmLocalDelete by remember { mutableStateOf<Book?>(null) }
    var confirmRemoveFromLibrary by remember { mutableStateOf<Book?>(null) }
    var confirmRemoveDownload by remember { mutableStateOf<Book?>(null) }
    var choosingStyle by remember { mutableStateOf(false) }
    var choosingSample by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    var syncing by remember { mutableStateOf(false) }
    val syncNow: () -> Unit = {
        if (!syncing) {
            syncing = true
            scope.launch {
                val outcome = try {
                    onSyncNow()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                } finally {
                    syncing = false
                }
                val message = when (outcome) {
                    SyncOutcome.Success -> R.string.library_sync_complete
                    SyncOutcome.Incomplete -> R.string.library_sync_continuing
                    SyncOutcome.NotApplicable -> R.string.library_sync_nothing
                    is SyncOutcome.Partial -> outcome.reason.messageRes()
                    is SyncOutcome.Failure -> outcome.reason.messageRes()
                    null -> R.string.library_sync_failed
                }
                val failureReason = when (outcome) {
                    is SyncOutcome.Partial -> outcome.reason
                    is SyncOutcome.Failure -> outcome.reason
                    else -> null
                }
                val needsAttention = outcome !is SyncOutcome.Success && outcome !is SyncOutcome.Incomplete &&
                    outcome !is SyncOutcome.NotApplicable
                val offersSettings = needsAttention &&
                    failureReason != SyncFailure.PositionUnresolved &&
                    failureReason != SyncFailure.StatusUnresolved
                val result = snackbarHost.showSnackbar(
                    message = resources.getString(message),
                    actionLabel = if (offersSettings) resources.getString(R.string.settings) else null,
                    withDismissAction = needsAttention,
                )
                if (result == SnackbarResult.ActionPerformed) onOpenSyncSettings()
            }
        }
    }
    val intervals = rememberIntervalFormat()
    // A word rated on Home can be taken back from the snackbar. A newer
    // rating replaces it, so Undo always means the last word. The card that
    // asked may scroll away mid-save, so the rating and its Undo still land.
    val rateVocabulary: suspend (com.chmouel.liseur.vocabulary.HomeVocabulary, Recall) -> Boolean = { word, recall ->
        withContext(NonCancellable) {
            val undo = try {
                onRateVocabulary(word, recall)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                scope.launch { snackbarHost.showSnackbar(resources.getString(R.string.vocabulary_error)) }
                null
            }
            if (undo != null) {
                snackbarHost.currentSnackbarData?.dismiss()
                val next = intervals.formatInterval(scheduleVocabulary(word.streak, recall, 0).intervalMinutes)
                scope.launch {
                    val result = snackbarHost.showSnackbar(
                        message = resources.getString(R.string.vocabulary_next_review, word.word, next),
                        actionLabel = resources.getString(R.string.undo),
                    )
                    if (result == SnackbarResult.ActionPerformed) undo()
                }
            }
            undo != null
        }
    }
    val eInk = LocalEInk.current
    val notYetHere = stringResource(R.string.book_not_downloaded)
    val credentialsLost = stringResource(R.string.server_credentials_lost)
    // A shelf tap and the Continue listening row ask the same question of
    // the book — where is it? — and differ only in what the reader is
    // asked to do once it opens.
    fun openBook(book: Book, resumeListening: Boolean) {
        when {
            book.openableUrl != null ->
                if (resumeListening) onResumeListening(book) else onBookSelected(book)
            book.url in state.downloads ->
                scope.launch { snackbarHost.showSnackbar(downloading) }
            !state.canDownload(book) ->
                scope.launch { snackbarHost.showSnackbar(downloadsNotAllowed) }
            else -> onDownloadAndOpen(book, resumeListening)
        }
    }
    val openShelfBook: (Book) -> Unit = { book -> openBook(book, resumeListening = false) }
    // Read aloud is only built once the hero's book has an audiobook to offer.
    val canListen = state.home.currentListenable &&
        (LocalContext.current.applicationContext as? LiseurApplication)?.container?.readAloud?.isAvailable == true
    // A book still on the server is fetched first, and asked to pick up a saved listening.
    val listenToBook: ((Book) -> Unit)? = if (canListen) {
        { book -> if (book.openableUrl == null) openBook(book, resumeListening = true) else onListen(book) }
    } else {
        null
    }
    // One row above the books, whatever style is showing. Whether it
    // belongs at all is decided with the state (continueListeningFor), so
    // this only draws it.
    val listeningRow = state.continueListening
    val listeningHeader: (@Composable () -> Unit)? = if (listeningRow == null) {
        null
    } else {
        {
            ContinueListeningRow(
                row = listeningRow,
                onClick = { openBook(listeningRow.book, resumeListening = true) },
            )
        }
    }
    // A widget cover gets the same answer as a shelf tap, once the
    // library knows which servers allow downloads.
    LaunchedEffect(widgetBook, state.loading) {
        val book = widgetBook ?: return@LaunchedEffect
        if (state.loading) return@LaunchedEffect
        if (onWidgetBookHandled()) openShelfBook(book)
    }

    val serverDeleteFailed = stringResource(R.string.delete_from_server_failed)
    val localDeleteFailed = stringResource(R.string.delete_local_failed)
    val accountClearBeforeRemovalFailed = stringResource(R.string.account_translation_clear_before_removal_failed)
    LaunchedEffect(deleteFailures) {
        deleteFailures.collect { failure ->
            val message = when {
                failure.accountClearFailed -> accountClearBeforeRemovalFailed
                failure.onServer -> serverDeleteFailed
                else -> localDeleteFailed
            }
            snackbarHost.showSnackbar(message.format(failure.book.title))
        }
    }
    // Removing a book from the library is quiet and easy to do by
    // accident, and the entry it took away may be the one being read,
    // so the way back is offered on the spot rather than only in
    // Settings.
    val hiddenMessage = stringResource(R.string.book_hidden)
    val undoLabel = stringResource(R.string.undo)
    LaunchedEffect(hiddenBooks) {
        hiddenBooks.collect { book ->
            val result = snackbarHost.showSnackbar(
                message = hiddenMessage.format(book.title),
                actionLabel = undoLabel,
            )
            if (result == SnackbarResult.ActionPerformed) {
                onUnhide(book.url)
            }
        }
    }
    val sending = stringResource(R.string.upload_sending)
    LaunchedEffect(sentUp) {
        sentUp.collect { book -> snackbarHost.showSnackbar(sending.format(book.title)) }
    }

    // A book the server would not take. Said out loud rather than only
    // logged, because the alternative — which is what this used to be —
    // is a book that quietly stops being offered, or worse, is offered
    // again on every launch with no explanation either way.
    val refusedNoReason = stringResource(R.string.upload_refused)
    val refusedBecause = stringResource(R.string.upload_refused_reason)
    val refusedTooLarge = stringResource(R.string.upload_refused_too_large)
    val refusedUnreadable = stringResource(R.string.upload_refused_unreadable)
    val refusedUnlinked = stringResource(R.string.upload_unlinked)
    // Read through the composition rather than closed over: this effect
    // is keyed on the flow, so it starts once and never restarts, and a
    // plain capture would pin the shelf as it was when the screen was
    // built — which is the empty one it is built with while the library
    // loads. Every refusal would then be announced by its file name.
    val shelf by rememberUpdatedState(state.books)
    LaunchedEffect(uploadRefusals) {
        uploadRefusals.collect { refusal ->
            val title = shelf.firstOrNull { it.url == refusal.bookUrl }?.title
                ?: refusal.bookUrl.substringAfterLast('/')
            snackbarHost.showSnackbar(
                when {
                    refusal.kind == UploadRefusal.TOO_LARGE -> refusedTooLarge.format(title)
                    refusal.kind == UploadRefusal.FILE_UNREADABLE ->
                        refusedUnreadable.format(title)
                    refusal.kind == UploadRefusal.UNLINKED -> refusedUnlinked.format(title)
                    refusal.reason != null -> refusedBecause.format(title, refusal.reason)
                    else -> refusedNoReason.format(title)
                },
            )
            // After the snackbar, not before: a notice the reader never
            // saw because the process died is one worth showing again.
            onRefusalShown(refusal)
        }
    }

    // Raised on the series screen, shown here: the screen that raised it
    // is often the one going away.
    val seriesChanged = stringResource(R.string.series_reorder_changed)
    val nameTaken = stringResource(R.string.series_rename_taken)
    val renameFailed = stringResource(R.string.series_rename_failed)
    LaunchedEffect(notice) {
        val pending = notice ?: return@LaunchedEffect
        snackbarHost.showSnackbar(
            when (pending.kind) {
                NoticeKind.SeriesChangedWhileReordering -> seriesChanged
                NoticeKind.SeriesNameTaken -> nameTaken
                NoticeKind.SeriesRenameFailed -> renameFailed
            },
        )
        onNoticeShown(pending.id)
    }

    LaunchedEffect(state.catalogStatus) {
        if (state.catalogStatus is CatalogStatus.CredentialsLost) {
            snackbarHost.showSnackbar(credentialsLost)
        }
    }

    // What the search field shows is held here rather than read back from
    // the view model: the query is combined with seven other flows and
    // filtered off the main thread before it returns, which is far too
    // late to draw the letter that was just typed.  The view model is
    // still told about every change; it just no longer owes an answer.
    var searchField by remember { mutableStateOf(TextFieldValue()) }
    val searchFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(state.isSearchActive) {
        if (!state.isSearchActive) return@LaunchedEffect
        // Opening search brings the last query back with all of it
        // selected, so the next letter replaces it and one delete clears
        // it, without losing it for anyone who only wanted a second look.
        val query = state.searchQuery
        searchField = TextFieldValue(query, TextRange(0, query.length))
        searchFocus.requestFocus()
        // Focus alone usually raises the keyboard, but not dependably
        // when the field arrives in the same frame as the bar holding it.
        keyboard?.show()
    }

    // Without this, back on an open search bar falls through to the
    // activity and closes the app.
    BackHandler(enabled = state.isSearchActive) { onSetSearchActive(false) }

    // The archived books are a place rather than a narrowing, so leaving
    // them is Back, not un-picking a chip. Held apart from the handler
    // above by its own enabled flag: with search open over the archive,
    // the first Back closes search and the second comes back here.
    val archived = state.filters.archived
    BackHandler(enabled = archived && !state.isSearchActive) {
        onToggleFilter(LibraryFilterOption.ARCHIVED)
    }

    val layout = state.layout
    // Nothing to read or switch between yet: the empty-library onboarding
    // gets the whole screen. Still shown while loading, so a stocked
    // library does not have the bar pop in on every launch.
    val onboarding = !state.loading && state.libraryIsEmpty && !state.hasArchived
    val showBottomBar = layout.tabs && !state.isSearchActive && !archived && !onboarding
    // Home is a tab of the app rather than a style of the library, so a
    // style saved as Home draws the catalogue as Classic instead. The tab
    // the reader picked wins over the saved one the app opens on.
    SideEffect { tabs.libraryBar = showBottomBar }
    // Outside the pager, clear the flag when the library leaves composition.
    // Inside the pager (forcedView set), skip the cleanup so the flag
    // retains its value when the pager settles on the Stats page, which
    // has no LibraryScreen to set it.
    if (forcedView == null) {
        DisposableEffect(tabs) { onDispose { tabs.libraryBar = false } }
    }
    val homeTab = tabs.pickedHome ?: layout.startOnHome
    val catalogueStyle = if (layout.style == LibraryStyle.HOME) LibraryStyle.CLASSIC else layout.style
    val showHome = when {
        archived -> false
        forcedView == MainTab.HOME -> true
        forcedView == MainTab.LIBRARY || forcedView == MainTab.SERIES -> false
        else -> layout.tabs && homeTab
    }
    val showSeries = when {
        archived -> false
        forcedView == MainTab.SERIES -> state.series.isNotEmpty()
        forcedView == MainTab.HOME || forcedView == MainTab.LIBRARY -> false
        else -> !showHome && state.seriesView && state.series.isNotEmpty()
    }
    val activeStyle = if (showHome) LibraryStyle.HOME else catalogueStyle
    val scrollStyleToTop: (LibraryStyle) -> Unit = { target ->
        scope.launch {
            when (target) {
                LibraryStyle.SHELVES ->
                    if (eInk) shelvesState.scrollToItem(0) else shelvesState.animateScrollToItem(0)
                LibraryStyle.LIST ->
                    if (eInk) listState.scrollToItem(0) else listState.animateScrollToItem(0)
                LibraryStyle.HOME ->
                    if (eInk) homeState.scrollToItem(0) else homeState.animateScrollToItem(0)
                LibraryStyle.CLASSIC ->
                    if (eInk) classicState.scrollToItem(0) else classicState.animateScrollToItem(0)
            }
        }
    }
    val scrollCurrentToTop: () -> Unit = {
        if (showSeries) {
            scope.launch { if (eInk) seriesState.scrollToItem(0) else seriesState.animateScrollToItem(0) }
        } else {
            scrollStyleToTop(activeStyle)
        }
    }
    val seriesControls: @Composable () -> Unit = {
        LibraryControlsLine(
            state = state,
            onSetSort = onSetSort,
            onToggleSortDirection = onToggleSortDirection,
            onToggleFilter = onToggleFilter,
            onSetGroupBySeries = onSetGroupBySeries,
            onClearFilters = onClearFilters,
            onChooseStyle = null,
            extra = null,
        )
    }

    // Reselecting the shown tab scrolls it back up. Not saved, like the
    // count itself, and started from the current count, so neither coming
    // back to the screen nor recreating it replays a request.
    var seenTopRequest by remember { mutableIntStateOf(tabs.topRequest) }
    LaunchedEffect(tabs.topRequest) {
        if (tabs.topRequest != seenTopRequest) {
            seenTopRequest = tabs.topRequest
            scrollCurrentToTop()
        }
    }

    // From Home to the catalogue: the Series tab for the series tile,
    // Library for the others.
    val showCatalogue: (Boolean) -> Unit = { series ->
        val tabCallback = onNavigateToTab
        if (tabCallback != null) {
            tabCallback(if (series) MainTab.SERIES else MainTab.LIBRARY)
        } else {
            tabs.pickedHome = false
            onShowSeries(series)
            scrollStyleToTop(catalogueStyle)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHost) },
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        // The bar floats over the content; this keeps the room it covers
        // in the insets, so lists scroll out from under it.
        bottomBar = {
            if (showBottomBar) Spacer(Modifier.height(mainTabBarSpace()))
        },
        topBar = {
            if (state.isSearchActive) {
                TopAppBar(
                    title = {
                        OutlinedTextField(
                            value = searchField,
                            onValueChange = {
                                searchField = it
                                onSearchQueryChange(it.text)
                            },
                            placeholder = { Text(stringResource(R.string.search_books)) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(searchFocus),
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { onSetSearchActive(false) }) {
                            Icon(
                                Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = stringResource(R.string.back),
                            )
                        }
                    },
                    actions = {
                        if (searchField.text.isNotEmpty()) {
                            IconButton(onClick = {
                                searchField = TextFieldValue()
                                onSearchQueryChange("")
                            }) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.clear),
                                )
                            }
                        }
                    },
                )
            } else {
                // Deliberately the compact bar, not the large one: the
                // collapsed form is the good one, so it is what the shelf
                // gets all the time rather than only once you scroll.
                TopAppBar(
                    title = {
                        // The archive is a place of its own, so the bar
                        // says where you are instead of whose shelf it
                        // is: the brand tile and the book count both
                        // belong to the library you have stepped out of.
                        if (archived) {
                            Text(
                                text = stringResource(R.string.filter_archived),
                                style = MaterialTheme.typography.titleLarge,
                            )
                        } else if (onboarding) {
                            // The welcome screen already draws the mark in its
                            // hero, so the bar drops its tile and keeps only its
                            // actions. The bar stays for those: the overflow is
                            // the only way to Settings from an empty library.
                            Text(
                                text = stringResource(R.string.library_title),
                                style = MaterialTheme.typography.titleLarge,
                            )
                        } else {
                            val eInk = LocalEInk.current
                            val tileShape = RoundedCornerShape(percent = 25)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { scrollCurrentToTop() },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    shape = tileShape,
                                    color = if (eInk) {
                                        MaterialTheme.colorScheme.surface
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    border = BorderStroke(
                                        width = 1.dp,
                                        color = if (eInk) {
                                            MaterialTheme.colorScheme.outlineVariant
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant.copy(
                                                alpha = if (darkMark) 0.5f else 0.6f,
                                            )
                                        },
                                    ),
                                    modifier = Modifier
                                        .height(tileHeight)
                                        .aspectRatio(BRAND_TILE_ASPECT),
                                ) {
                                    Image(
                                        painter = painterResource(
                                            if (darkMark) {
                                                R.drawable.ic_brand_emblem_night_transparent
                                            } else {
                                                R.drawable.ic_brand_emblem_transparent
                                            },
                                        ),
                                        contentDescription = null,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(if (darkMark) (if (wide) 4.dp else 2.dp) else 0.dp),
                                    )
                                }
                                Spacer(Modifier.width(if (wide) 16.dp else 12.dp))
                                Column(Modifier.weight(1f)) {
                                    // With the tabs, the bar names the tab, so
                                    // Home and Library never look like one screen.
                                    Text(
                                        text = when {
                                            !layout.tabs -> stringResource(R.string.library_title)
                                            showHome -> stringResource(R.string.library_style_home)
                                            showSeries -> stringResource(R.string.home_tile_series)
                                            else -> stringResource(R.string.library_tab_library)
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = if (wide) {
                                            MaterialTheme.typography.headlineMedium
                                        } else {
                                            MaterialTheme.typography.titleLarge
                                        },
                                    )
                                    if (showHome) {
                                        pulse?.let { PulseLine(it, onOpenStats) }
                                    } else if (!showSeries && !state.loading && state.books.isNotEmpty()) {
                                        Text(
                                            text = shelfCountLine(state),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.labelSmall,
                                            letterSpacing = 0.8.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    },
                    navigationIcon = {
                        if (archived) {
                            IconButton(
                                onClick = { onToggleFilter(LibraryFilterOption.ARCHIVED) },
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Outlined.ArrowBack,
                                    contentDescription = stringResource(R.string.back),
                                )
                            }
                        }
                    },
                    // The tall bar exists to hold the brand tile; without
                    // it, a title alone in that much space is just a gap.
                    expandedHeight = if (archived || onboarding) 64.dp else libraryBarHeight(barWidth),
                    actions = {
                        IconButton(onClick = { onSetSearchActive(true) }) {
                            Icon(
                                Icons.Outlined.Search,
                                contentDescription = stringResource(R.string.search_books),
                            )
                        }
                        var addMenuOpen by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { addMenuOpen = true }) {
                                Icon(
                                    Icons.Outlined.Add,
                                    contentDescription = stringResource(R.string.add_books),
                                )
                            }
                            DropdownMenu(
                                expanded = addMenuOpen,
                                onDismissRequest = { addMenuOpen = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.add_folder)) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.CreateNewFolder,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        addMenuOpen = false
                                        onAddFolder()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.add_book)) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.LibraryAdd,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        addMenuOpen = false
                                        onAddBook()
                                    },
                                )
                                // Below the line because it is a
                                // different kind of thing: the two above
                                // bring books off this device, this one
                                // hands over a whole catalog.
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = {
                                        Text(stringResource(R.string.connect_server_short))
                                    },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.CloudQueue,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        addMenuOpen = false
                                        onConnectServer()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.browse_libraries)) },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.CloudDownload, contentDescription = null)
                                    },
                                    onClick = {
                                        addMenuOpen = false
                                        onBrowseLibraries()
                                    },
                                )
                                if (samples != null) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.try_sample_books)) },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Outlined.MenuBook, contentDescription = null) },
                                        onClick = {
                                            addMenuOpen = false
                                            choosingSample = true
                                        },
                                    )
                                }
                            }
                        }
                        // A menu rather than more icons. The bar is
                        // already carrying two, and the shelf is what
                        // this screen is for.
                        var moreOpen by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { moreOpen = true }) {
                                Icon(
                                    Icons.Outlined.MoreVert,
                                    contentDescription = stringResource(R.string.more_options),
                                )
                            }
                            DropdownMenu(
                                expanded = moreOpen,
                                onDismissRequest = { moreOpen = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.reading_stats)) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.BarChart,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        moreOpen = false
                                        onOpenStats()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.reader_notes)) },
                                    leadingIcon = { Icon(Icons.Outlined.EditNote, contentDescription = null) },
                                    onClick = {
                                        moreOpen = false
                                        onOpenNotes()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.vocabulary_title)) },
                                    leadingIcon = { Icon(Icons.Outlined.BookmarkBorder, contentDescription = null) },
                                    onClick = {
                                        moreOpen = false
                                        onOpenVocabulary()
                                    },
                                )
                                // Until translation works; once on, the
                                // reader is where it is used.
                                onSetUpTranslation?.let { setUp ->
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.translation_setup_menu)) },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.Translate, contentDescription = null)
                                        },
                                        onClick = {
                                            moreOpen = false
                                            setUp()
                                        },
                                    )
                                }
                                if (state.canSyncPositions) {
                                    DropdownMenuItem(
                                      text = { Text(stringResource(R.string.server_sync_now)) },
                                      enabled = !syncing,
                                      leadingIcon = {
                                        Icon(Icons.Outlined.Sync, contentDescription = null)
                                      },
                                      onClick = {
                                        moreOpen = false
                                        syncNow()
                                      },
                                    )
                                }
                                // Keep this setting action as the last item in the menu.
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.settings)) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.Settings,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        moreOpen = false
                                        onOpenSettings()
                                    },
                                )
                            }
                        }
                    },
                    scrollBehavior = scrollBehavior,
                )
            }
        },
    ) { padding ->
        // The grid takes the bottom inset itself so covers scroll on under
        // the navigation bar; everything else keeps clear of it as before.
        val bottomInset = padding.calculateBottomPadding()
        val fillAboveBar = Modifier.fillMaxSize().padding(bottom = bottomInset)
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding.withoutBottom())
                .consumeWindowInsets(padding),
        ) {
            Column(Modifier.fillMaxSize()) {
                if (syncing) {
                    Text(
                        text = stringResource(R.string.server_sync_running),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    BusyBar(Modifier.fillMaxWidth())
                }
                // Above every branch below, deliberately. A notice that
                // only appeared over a full shelf would be missing from
                // the one case that needs it most: a new account whose
                // first refresh failed, where the library is empty and
                // nothing on screen says why.
                (state.catalogStatus as? CatalogStatus.Failed)?.let { failed ->
                    CatalogFailureNotice(
                        reason = failed.reason,
                        onRetry = onRefresh,
                        onReconnect = onConnectServer,
                    )
                }
                if (state.showCatalogPartial) {
                    CatalogPartialNotice(
                        canNarrowCatalog = state.catalogIsAddressable,
                        onChangeCatalog = onConnectServer,
                        onDismiss = onDismissCatalogPartial,
                    )
                }
                when {
                    state.loading -> LibrarySkeleton(fillAboveBar)

                    // Ahead of every shelf state: a search looks past the
                    // filters and the archive, so the shelf can be empty
                    // (everything finished, everything archived, a filter
                    // that matches nothing) while the search is not.
                    state.searchResults?.isEmpty() == true -> NothingMatched(
                        searching = true,
                        // Only the query: the filters played no part in
                        // finding nothing, so clearing them would lose
                        // the reader's shelf for no reason.
                        onClear = {
                            searchField = TextFieldValue()
                            onSearchQueryChange("")
                        },
                        modifier = fillAboveBar,
                    )

                    state.searchResults != null -> BookGrid(
                        state = state,
                        gridState = searchGridState,
                        onSetSort = onSetSort,
                        onToggleSortDirection = onToggleSortDirection,
                        onToggleFilter = onToggleFilter,
                        onSetGroupBySeries = onSetGroupBySeries,
                        onClearFilters = onClearFilters,
                        onChooseStyle = { choosingStyle = true },
                        onBookSelected = openShelfBook,
                        onBookLongPress = { sheetBook = it },
                        onSeriesSelected = onSeriesSelected,
                        bottomInset = bottomInset,
                        modifier = Modifier.fillMaxSize(),
                    )

                    // Everything on the shelf has been archived. Not an
                    // empty library, and saying so would be alarming — the
                    // books are all still here, behind one tap.
                    //
                    // Only from outside the archive: in it, the same
                    // three facts hold whenever a reading filter matches
                    // nothing, and the door this offers is the one the
                    // reader already came through.
                    state.books.isEmpty() && state.libraryIsEmpty && state.hasArchived &&
                        !state.filters.archived ->
                        EverythingArchived(
                            onShowArchived = {
                                onToggleFilter(LibraryFilterOption.ARCHIVED)
                            },
                            modifier = fillAboveBar,
                        )

                    state.books.isEmpty() && state.libraryIsEmpty -> EmptyLibrary(
                        onAddBook = onAddBook,
                        onAddFolder = onAddFolder,
                        onStartWithFreeBooks = onStartWithFreeBooks,
                        samples = samples,
                        onConnectServer = onConnectEmptyLibrary,
                        onRestoreBackup = onRestoreBackup,
                        librarySync = (LocalContext.current.applicationContext as? LiseurApplication)
                            ?.container
                            ?.librarySync
                            ?: com.chmouel.liseur.sync.LibrarySyncBackend.None,
                        modifier = fillAboveBar,
                    )

                    // Home is drawn from the whole shelf, so it comes before
                    // the empty states that only the Library's filters cause.
                    showHome -> HomeLibrary(
                        state = state,
                        hero = heroDetail,
                        quote = homeQuote,
                        onOpenQuote = onOpenQuote,
                        onEditQuoteNote = onEditQuoteNote,
                        onAnotherQuote = onAnotherQuote,
                        vocabulary = homeVocabulary,
                        onOpenVocabulary = onOpenVocabulary,
                        onReviewVocabulary = onReviewVocabulary,
                        onRateVocabulary = rateVocabulary,
                        vocabularyMenu = vocabularyMenu,
                        listState = homeState,
                        onBookSelected = openShelfBook,
                        onBookLongPress = { sheetBook = it },
                        onOpenBookDetails = onOpenBookDetails,
                        onListen = listenToBook,
                        onSeriesSelected = onSeriesSelected,
                        onChooseStyle = { choosingStyle = true },
                        onOpenShelf = { kind ->
                            when (kind) {
                                HomeShelfKind.AUDIOBOOKS -> onSetHomeFilter(setOf(LibraryFilterOption.HAS_AUDIOBOOK))
                                HomeShelfKind.READING -> onSetHomeFilter(setOf(LibraryFilterOption.IN_PROGRESS))
                                HomeShelfKind.TO_READ -> onSetHomeFilter(setOf(LibraryFilterOption.UNREAD))
                                HomeShelfKind.FINISHED -> onSetHomeFilter(setOf(LibraryFilterOption.FINISHED))
                                HomeShelfKind.ALL -> onSetHomeFilter(ALL_READING_STATES)
                                HomeShelfKind.SERIES -> {
                                    onSetHomeFilter(ALL_READING_STATES)
                                    // With the tabs, the Series tab groups them.
                                    if (!layout.tabs) onSetGroupBySeries(true)
                                }
                            }
                            showCatalogue(kind == HomeShelfKind.SERIES)
                        },
                        onOpenRecent = {
                            onSetHomeFilter(setOf(LibraryFilterOption.UNREAD))
                            if (state.sort != LibrarySort.ADDED) {
                                onSetSort(LibrarySort.ADDED)
                            } else if (state.sortReversed) {
                                onToggleSortDirection()
                            }
                            showCatalogue(false)
                        },
                        onBrowseAll = {
                            onSetHomeFilter(ALL_READING_STATES)
                            showCatalogue(false)
                        },
                        bottomInset = bottomInset,
                        modifier = Modifier.fillMaxSize(),
                        header = listeningHeader,
                    )

                    // Every book on the shelf has been read. The rule
                    // that hides them is the app's own, not something
                    // the reader asked for, so this is the one empty
                    // state that has to undo it rather than merely say
                    // what happened.
                    //
                    // Which is also why it is claimed only when nothing
                    // else is narrowing: with Downloaded ticked, an
                    // empty shelf means the books are elsewhere, not
                    // that they are finished, and blaming the default
                    // rule would send the reader to undo the wrong one.
                    state.books.isEmpty() && state.hasFinished &&
                        state.filters.hidesFinished && state.filters.options.isEmpty() &&
                        !(state.isSearchActive && state.searchQuery.isNotBlank()) -> Column(fillAboveBar) {
                        listeningHeader?.let { above ->
                            Box(Modifier.padding(horizontal = 16.dp)) { above() }
                        }
                        EverythingFinished(
                            onShowFinished = {
                                onToggleFilter(LibraryFilterOption.FINISHED)
                            },
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    }

                    // Books exist, they are simply all hidden. Offering to
                    // add a folder here would be answering a question nobody
                    // asked, and would suggest the shelf had been lost.
                    // The controls stay above it so another quick chip is
                    // still one tap away.
                    state.books.isEmpty() || (showSeries && state.seriesTabSeries.isEmpty()) -> Column(fillAboveBar) {
                        if (showSeries) {
                            Box(Modifier.padding(horizontal = 16.dp)) { seriesControls() }
                        } else {
                            // Still the shelf the row offers to carry on
                            // with, even when no book matches the filters.
                            listeningHeader?.let { above ->
                                Box(Modifier.padding(horizontal = 16.dp)) { above() }
                            }
                            if (!archived) {
                                LibraryControlsRow(
                                    state = state,
                                    onSetSort = onSetSort,
                                    onToggleSortDirection = onToggleSortDirection,
                                    onToggleFilter = onToggleFilter,
                                    onSetGroupBySeries = onSetGroupBySeries,
                                    onClearFilters = onClearFilters,
                                    onChooseStyle = { choosingStyle = true },
                                    onSetReadingFilter = onSetReadingFilter,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                        }
                        NothingMatched(
                            searching = false,
                            onClear = onClearFilters,
                            titleRes = when (state.filters.options.singleOrNull()) {
                                LibraryFilterOption.WANT_TO_READ -> R.string.reading_status_empty_want_to_read
                                LibraryFilterOption.PAUSED -> R.string.reading_status_empty_paused
                                LibraryFilterOption.DID_NOT_FINISH -> R.string.reading_status_empty_did_not_finish
                                else -> null
                            },
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    }

                    showSeries -> SeriesOverview(
                        series = state.seriesTabSeries,
                        downloads = state.downloads,
                        listState = seriesState,
                        controls = seriesControls,
                        onBookSelected = openShelfBook,
                        onBookLongPress = { sheetBook = it },
                        onSeriesSelected = onSeriesSelected,
                        bottomInset = bottomInset,
                        modifier = Modifier.fillMaxSize(),
                    )

                    else -> {
                        val shownState = if (activeStyle == state.layout.style) {
                            state
                        } else {
                            state.copy(layout = state.layout.copy(style = activeStyle))
                        }
                        val controls: LibraryControls = { extra ->
                            LibraryControlsRow(
                                state = shownState,
                                onSetSort = onSetSort,
                                onToggleSortDirection = onToggleSortDirection,
                                onToggleFilter = onToggleFilter,
                                onSetGroupBySeries = onSetGroupBySeries,
                                onClearFilters = onClearFilters,
                                onChooseStyle = { choosingStyle = true },
                                onSetReadingFilter = onSetReadingFilter,
                                extra = extra,
                            )
                        }
                        when (activeStyle) {
                            LibraryStyle.SHELVES -> ShelvesLibrary(
                                state = shownState,
                                listState = shelvesState,
                                controls = controls,
                                onSetLayout = onSetLayout,
                                onSetShelfGrouping = onSetShelfGrouping,
                                onBookSelected = openShelfBook,
                                onBookLongPress = { sheetBook = it },
                                onSeriesSelected = onSeriesSelected,
                                bottomInset = bottomInset,
                                modifier = Modifier.fillMaxSize(),
                                header = listeningHeader,
                            )

                            LibraryStyle.LIST -> ListLibrary(
                                state = shownState,
                                gridState = listState,
                                controls = controls,
                                onBookSelected = openShelfBook,
                                onBookLongPress = { sheetBook = it },
                                onSeriesSelected = onSeriesSelected,
                                bottomInset = bottomInset,
                                modifier = Modifier.fillMaxSize(),
                                header = listeningHeader,
                            )

                            LibraryStyle.CLASSIC, LibraryStyle.HOME -> BookGrid(
                                state = shownState,
                                gridState = classicState,
                                onSetReadingFilter = onSetReadingFilter,
                                onSetSort = onSetSort,
                                onToggleSortDirection = onToggleSortDirection,
                                onToggleFilter = onToggleFilter,
                                onSetGroupBySeries = onSetGroupBySeries,
                                onClearFilters = onClearFilters,
                                onChooseStyle = { choosingStyle = true },
                                onBookSelected = openShelfBook,
                                onBookLongPress = { sheetBook = it },
                                onSeriesSelected = onSeriesSelected,
                                bottomInset = bottomInset,
                                modifier = Modifier.fillMaxSize(),
                                header = listeningHeader,
                            )
                        }
                    }
                }
            }
        }
    }

    if (choosingSample && samples != null) {
        SampleSheet(kind = null, picker = samples, onDismiss = { choosingSample = false })
    }

    if (choosingStyle) {
        LibraryStyleSheet(
            layout = state.layout,
            books = state.books,
            onChange = { chosen -> onSetLayout(chosen) },
            onDismiss = { choosingStyle = false },
            shownGrouping = state.shownShelfGrouping,
            onShelfGrouping = onSetShelfGrouping,
        )
    }

    confirmServerDelete?.let { book ->
        ConfirmServerDeleteDialog(
            book = book,
            canForgetReading = state.canForgetServerReading,
            deletesWholeBook = state.serverDeletesWholeBook,
            onConfirm = { forgetReading ->
                onDeleteFromServer(book, forgetReading)
                confirmServerDelete = null
            },
            onDismiss = { confirmServerDelete = null },
        )
    }

    confirmLocalDelete?.let { book ->
        ConfirmLocalDeleteDialog(
            book = book,
            canClearAccountTranslations = book.url in accountTranslationBooks,
            onConfirm = { clearAccount ->
                onDeleteLocal(book, clearAccount)
                confirmLocalDelete = null
            },
            onDismiss = { confirmLocalDelete = null },
        )
    }

    confirmRemoveFromLibrary?.let { book ->
        ConfirmRemoveFromLibraryDialog(
            book = book,
            canClearAccountTranslations = book.url in accountTranslationBooks,
            onConfirm = { clearAccount ->
                onRemoveFromLibrary(book, clearAccount)
                confirmRemoveFromLibrary = null
            },
            onDismiss = { confirmRemoveFromLibrary = null },
        )
    }

    confirmRemoveDownload?.let { book ->
        ConfirmRemoveDownloadDialog(
            book = book,
            canClearAccountTranslations = book.url in accountTranslationBooks,
            onConfirm = { clearAccount ->
                onRemoveDownload(book, clearAccount)
                confirmRemoveDownload = null
            },
            onDismiss = { confirmRemoveDownload = null },
        )
    }

    if (state.pendingUploads.isNotEmpty()) {
        // One book was added by an act the reader can still remember, so
        // it is named. A pile of them is a different question, and a
        // list of titles is not a better way to ask it.
        val single = state.pendingUploads.singleOrNull()
        if (single != null) {
            UploadBookOfferDialog(
                title = single.title,
                onSend = onUploadPending,
                onAlways = onUploadPendingAlways,
                onDismiss = onDismissUploadPrompt,
            )
        } else {
            UploadOfferDialog(
                count = state.pendingUploads.size,
                onConfirm = onUploadPending,
                onAlways = onUploadPendingAlways,
                onDismiss = onDismissUploadPrompt,
            )
        }
    }

    sheetBook?.let { book ->
        BookActionsSheet(
            book = book,
            progress = state.readingProgress[book.url],
            downloading = book.url in state.downloads,
            onDismiss = { sheetBook = null },
            canDownload = state.canDownload(book),
            canDeleteFromServer = state.canDeleteFromServer,
            serverDeleteNeedsReconnect = state.serverDeleteNeedsReconnect,
            canUploadToServer = state.canUploadToServer,
            uploading = book.url in state.uploading,
            uploadHeld = book.url in state.uploadHeld,
            refusal = state.refusedUploads[book.url],
            onDownload = { onDownload(book); sheetBook = null },
            onCancelDownload = { onCancelDownload(book); sheetBook = null },
            onRemoveDownload = { confirmRemoveDownload = book; sheetBook = null },
            onSetReadingChoice = { choice, reset -> onSetReadingChoice(book, choice, reset) },
            onSetArchived = { onSetArchived(book, it); sheetBook = null },
            onOpenStats = { onOpenBookStats(book); sheetBook = null },
            onOpenDetails = { onOpenBookDetails(book); sheetBook = null },
            onEditDetails = { onEditBookDetails(book); sheetBook = null },
            onShareFile = { onShareBookFile(book); sheetBook = null },
            onSaveCopy = { onSaveBookCopy(book); sheetBook = null },
            onOpenTranslationSettings = onOpenTranslationSettings,
            onEditSeries = null,
            onDeleteLocal = { confirmLocalDelete = book; sheetBook = null },
            onRemoveFromLibrary = { confirmRemoveFromLibrary = book; sheetBook = null },
            onDeleteFromServer = { confirmServerDelete = book; sheetBook = null },
            onUploadToServer = { onUploadToServer(book); sheetBook = null },
        )
    }
}

/**
 * The one shape every "are you sure about this book?" question takes.
 *
 * They differ only in what they say and whether the deed can be undone,
 * so they are one composable with those as arguments. Written three
 * times over they would drift, and the fourth would be written by
 * copying whichever was nearest.
 *
 * [destructive] paints the confirming word in the error colour. It is
 * for what cannot be taken back; removing a download can, and saying
 * otherwise in red teaches a reader to read none of them.
 */
@Composable
private fun ConfirmBookActionDialog(
    title: String,
    warning: String,
    confirmLabel: String,
    destructive: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    extra: (@Composable () -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(warning)
                extra?.invoke()
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = confirmLabel,
                    color = if (destructive) {
                        MaterialTheme.colorScheme.error
                    } else {
                        Color.Unspecified
                    },
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

/**
 * The warning that stands in front of deleting a book from the server.
 *
 * Shared by every screen that offers the action, because a screen that
 * offers it without the warning is a screen that deletes someone's book
 * on a mis-tap.
 */
@Composable
internal fun ConfirmServerDeleteDialog(
    book: Book,
    onConfirm: (forgetReading: Boolean) -> Unit,
    onDismiss: () -> Unit,
    canForgetReading: Boolean = false,
    deletesWholeBook: Boolean = false,
) {
    var forgetReading by rememberSaveable { mutableStateOf(false) }
    ConfirmBookActionDialog(
        title = stringResource(R.string.delete_from_server),
        // BookOrbit deletes the book, not a file of it: every format goes,
        // and with it what every one of its readers had got to.
        warning = if (deletesWholeBook) {
            stringResource(R.string.delete_from_server_warning_whole_book, book.title)
        } else {
            stringResource(R.string.delete_from_server_warning, book.title)
        },
        confirmLabel = stringResource(R.string.delete),
        destructive = true,
        onConfirm = { onConfirm(forgetReading) },
        onDismiss = onDismiss,
        // Only where there is a reading on the server to forget.
        // calibre-web keeps none, so offering the choice there would be a
        // box that answers nothing.
        extra = if (!canForgetReading) {
            null
        } else {
            {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { forgetReading = !forgetReading },
                ) {
                    Checkbox(
                        checked = forgetReading,
                        onCheckedChange = { forgetReading = it },
                    )
                    Column(modifier = Modifier.padding(start = 4.dp)) {
                        Text(
                            text = stringResource(
                                R.string.delete_from_server_forget_reading,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = stringResource(
                                R.string.delete_from_server_forget_reading_hint,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
    )
}

/** The warning in front of destroying the file on this device. */
@Composable
internal fun ConfirmLocalDeleteDialog(
    book: Book,
    onConfirm: (clearAccountTranslations: Boolean) -> Unit,
    onDismiss: () -> Unit,
    canClearAccountTranslations: Boolean = false,
) {
    var clearAccount by rememberSaveable { mutableStateOf(false) }
    ConfirmBookActionDialog(
        title = stringResource(R.string.delete_file),
        warning = stringResource(R.string.delete_file_warning, book.title),
        confirmLabel = stringResource(R.string.delete),
        destructive = true,
        onConfirm = { onConfirm(canClearAccountTranslations && clearAccount) },
        onDismiss = onDismiss,
        extra = clearAccountTranslationsChoice(canClearAccountTranslations, clearAccount) { clearAccount = it },
    )
}

/**
 * The offer to clear a book's translations from the liseur-sync account
 * as it leaves (ADR-0050). Off unless ticked: the account's copy is what
 * spares every other device the translation service, and taking a book
 * off one shelf says nothing about the others.
 */
private fun clearAccountTranslationsChoice(
    offered: Boolean,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
): (@Composable () -> Unit)? = if (!offered) {
    null
} else {
    {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = checked, role = Role.Checkbox) { onCheckedChange(it) },
        ) {
            Checkbox(checked = checked, onCheckedChange = null)
            Column(modifier = Modifier.padding(start = 4.dp)) {
                Text(
                    text = stringResource(R.string.clear_account_translations_choice),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = stringResource(R.string.clear_account_translations_choice_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * The check in front of taking a book off the shelf and keeping it.
 *
 * Not destructive, and said so: the whole point of the action is that
 * the file survives it, and a reader who has just been warned about
 * deleting one needs to see that this is the other thing.
 */
@Composable
internal fun ConfirmRemoveFromLibraryDialog(
    book: Book,
    onConfirm: (clearAccountTranslations: Boolean) -> Unit,
    onDismiss: () -> Unit,
    canClearAccountTranslations: Boolean = false,
) {
    var clearAccount by rememberSaveable { mutableStateOf(false) }
    ConfirmBookActionDialog(
        title = stringResource(R.string.remove_from_library),
        warning = stringResource(R.string.remove_from_library_warning, book.title),
        confirmLabel = stringResource(R.string.remove),
        destructive = false,
        onConfirm = { onConfirm(canClearAccountTranslations && clearAccount) },
        onDismiss = onDismiss,
        extra = clearAccountTranslationsChoice(canClearAccountTranslations, clearAccount) { clearAccount = it },
    )
}

/** The check in front of throwing away a copy the server can send again. */
@Composable
internal fun ConfirmRemoveDownloadDialog(
    book: Book,
    onConfirm: (clearAccountTranslations: Boolean) -> Unit,
    onDismiss: () -> Unit,
    canClearAccountTranslations: Boolean = false,
) {
    var clearAccount by rememberSaveable { mutableStateOf(false) }
    ConfirmBookActionDialog(
        title = stringResource(R.string.remove_copy_on_device),
        warning = stringResource(R.string.remove_copy_warning, book.title),
        confirmLabel = stringResource(R.string.remove),
        destructive = false,
        onConfirm = { onConfirm(canClearAccountTranslations && clearAccount) },
        onDismiss = onDismiss,
        extra = clearAccountTranslationsChoice(canClearAccountTranslations, clearAccount) { clearAccount = it },
    )
}

/**
 * Offers to send books that are only on this device up to the server.
 *
 * One dialog for however many there are, not one each: a folder scan
 * that finds forty books is still one decision, and asking forty times
 * is how a reader learns to dismiss without reading.
 */
@Composable
internal fun UploadOfferDialog(
    count: Int,
    onConfirm: () -> Unit,
    onAlways: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.upload_offer_title)) },
        text = {
            Text(pluralStringResource(R.plurals.upload_offer_message, count, count))
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = onConfirm) {
                    Text(stringResource(R.string.upload_offer_confirm))
                }
                TextButton(onClick = onAlways) {
                    Text(stringResource(R.string.upload_offer_always))
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.upload_offer_dismiss))
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BookActionsSheet(
    book: Book,
    progress: BookProgression?,
    downloading: Boolean,
    canDownload: Boolean,
    canDeleteFromServer: Boolean,
    serverDeleteNeedsReconnect: Boolean,
    canUploadToServer: Boolean,
    uploading: Boolean,
    uploadHeld: Boolean = false,
    refusal: RefusedBytes?,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onRemoveDownload: () -> Unit,
    onSetReadingChoice: (ReadingStatusChoice, Boolean) -> Unit,
    onSetArchived: (Boolean) -> Unit,
    onOpenStats: () -> Unit,
    onOpenDetails: () -> Unit,
    onEditDetails: () -> Unit,
    onShareFile: () -> Unit,
    onSaveCopy: () -> Unit,
    onOpenTranslationSettings: () -> Unit,
    onEditSeries: (() -> Unit)? = null,
    onDeleteLocal: () -> Unit,
    onRemoveFromLibrary: () -> Unit,
    onDeleteFromServer: () -> Unit,
    onUploadToServer: () -> Unit,
) {
    val container = (LocalContext.current.applicationContext as LiseurApplication).container
    val translations by container.wholeBookRecords.collectAsStateWithLifecycle(initialValue = emptyList())
    val translation = translations.firstOrNull { it.bookUrl == book.url }
    val externalOwned = container.librarySync.ownsBook(book)
    // Removing the copy is only safe while the backend can still hand the file back.
    val externalRedownloadable by produceState(false, book) {
        value = externalOwned && container.librarySync.canDownloadAgain(book)
    }
    val actionState = BookActionState(
        downloading = downloading,
        downloadedCopy = book.downloadState == DownloadState.DOWNLOADED && (book.remoteUuid != null || externalOwned),
        canRemoveCopy = book.downloadState == DownloadState.DOWNLOADED && (book.remoteUuid != null || externalRedownloadable),
        onServer = book.remoteUuid != null || (externalOwned && book.downloadHref != null),
        inLibrary = book.openableUrl != null,
        hasTranslation = translation != null,
        // Uploading a local book keeps its local URL and file, so it remains a local shelf entry (#147)
        canUpload = book.livesOnlyOnThisDevice() && canUploadToServer && !uploading && !uploadHeld,
        canDeleteFromServer = canDeleteFromServer,
        serverDeleteNeedsReconnect = serverDeleteNeedsReconnect,
        browsingServer = book.browseServerId != null,
        showSeriesAction = onEditSeries != null,
    )
    val layout = bookActionLayout(actionState)
    var marking by remember(book.url) { mutableStateOf(false) }
    var managing by remember(book.url) { mutableStateOf(false) }
    var translating by remember(book.url) { mutableStateOf(false) }
    if (translating) {
        WholeBookTranslationScreen(
            bookUrl = book.url,
            onDismiss = onDismiss,
            onBack = { translating = false },
            onOpenSettings = {
                onDismiss()
                onOpenTranslationSettings()
            },
        )
        return
    }
    val showManage = managing && layout.hasManageBook
    val onAction: (BookAction) -> Unit = { action ->
        when (action) {
            BookAction.CancelDownload -> onCancelDownload()
            BookAction.Download -> onDownload()
            BookAction.UploadToServer -> onUploadToServer()
            BookAction.MarkAs -> marking = true
            BookAction.ToggleArchive -> onSetArchived(!book.archived)
            BookAction.Details -> onOpenDetails()
            BookAction.EditDetails -> onEditDetails()
            BookAction.ShareFile -> onShareFile()
            BookAction.SaveCopy -> onSaveCopy()
            BookAction.Stats -> onOpenStats()
            BookAction.Translation -> translating = true
            BookAction.Series -> onEditSeries?.invoke() ?: Unit
            BookAction.RemoveCopy -> onRemoveDownload()
            BookAction.RemoveFromLibrary -> onRemoveFromLibrary()
            BookAction.DeleteFile -> onDeleteLocal()
            BookAction.DeleteFromServer -> onDeleteFromServer()
            BookAction.ServerDeleteNeedsReconnect -> Unit
        }
    }
    LiseurModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        onBack = when {
            marking -> ({ marking = false })
            showManage -> ({ managing = false })
            else -> null
        },
    ) {
        Column(
            Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = contentWidthCap(windowWidth()))
                .fillMaxWidth()
                .verticalScroll(remember(showManage, marking) { ScrollState(0) })
                .padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
        ) {
            val override = progress?.override ?: FinishedOverride.NONE
            if (marking) {
                ReadingStatusContent(
                    book = book,
                    progression = progress?.totalProgression,
                    override = override,
                    onBack = { marking = false },
                    onChoose = { choice, reset ->
                        onSetReadingChoice(choice, reset)
                        onDismiss()
                    },
                )
            } else if (showManage) {
                com.chmouel.liseur.reader.EditionMenu(book)
                ManageBookSheetContent(
                    book = book,
                    sections = layout.manageSections,
                    translationSummary = translation?.let {
                        stringResource(R.string.whole_book_list_summary, stringResource(wholeBookStateLabel(it.state)), it.done, it.total)
                    },
                    onBack = { managing = false },
                    onAction = onAction,
                    externalManageAction = {
                        container.librarySync.BookManageAction(book = book, onDone = onDismiss)
                    },
                )
            } else {
                InitialBookActionsContent(
                    book = book,
                    status = stringResource(effectiveStatusLabel(book, progress?.totalProgression, override)),
                    layout = layout,
                    refusal = refusal,
                    canDownload = canDownload,
                    onAction = onAction,
                    onOpenManage = { managing = true },
                )
            }
        }
    }
}

@Composable
private fun InitialBookActionsContent(
    book: Book,
    status: String,
    layout: BookActionLayout,
    refusal: RefusedBytes?,
    canDownload: Boolean,
    onAction: (BookAction) -> Unit,
    onOpenManage: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        BookCover(
            book = book,
            modifier = Modifier
                .width(44.dp)
                .aspectRatio(2f / 3f),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = book.displayTitle,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            book.displayAuthor?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    layout.primaryAction?.let { primary ->
        Spacer(Modifier.height(16.dp))
        BookActionRow(
            action = primary,
            book = book,
            refusal = refusal,
            canDownload = canDownload,
            onClick = { onAction(primary) },
        )
    }
    layout.sections.forEach { section ->
        SheetSectionHeader(
            title = stringResource(
                when (section.id) {
                    BookActionSectionId.Reading -> R.string.filter_reading
                    BookActionSectionId.Book -> R.string.book_actions_book_section
                },
            ),
        )
        section.actions.forEach { action ->
            if (action == BookAction.MarkAs) {
                SheetEntryRow(actionLabel(action, book), status) { onAction(action) }
            } else {
                BookActionRow(
                    action = action,
                    book = book,
                    refusal = refusal,
                    canDownload = canDownload,
                    onClick = { onAction(action) },
                )
            }
        }
    }
    if (layout.hasManageBook) {
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.outline,
        )
        SheetEntryRow(stringResource(R.string.book_actions_manage), onClick = onOpenManage)
    }
}

@Composable
private fun ManageBookSheetContent(
    book: Book,
    sections: List<ManageBookSection>,
    translationSummary: String?,
    onBack: () -> Unit,
    onAction: (BookAction) -> Unit,
    externalManageAction: @Composable () -> Unit = {},
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.padding(end = 4.dp)) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = stringResource(R.string.back),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.book_actions_manage),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = book.displayTitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    Spacer(Modifier.height(12.dp))
    sections.forEachIndexed { index, section ->
        if (index > 0) HorizontalDivider(Modifier.padding(top = 8.dp))
        SheetSectionHeader(
            title = stringResource(
                when (section.id) {
                    ManageBookSectionId.Export -> R.string.book_actions_manage_export
                    ManageBookSectionId.Device -> R.string.book_actions_manage_device
                    ManageBookSectionId.Server -> R.string.book_actions_manage_server
                },
            ),
        )
        section.actions.forEach { action ->
            BookActionRow(
                action = action,
                book = book,
                refusal = null,
                canDownload = false,
                translationSummary = translationSummary,
                onClick = { onAction(action) },
            )
        }
    }
    externalManageAction()
}

@Composable
private fun SheetSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(start = 16.dp, top = 16.dp, bottom = 4.dp)
            .semantics { heading() },
    )
}

@Composable
private fun SheetEntryRow(label: String, status: String? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.weight(1f),
        )
        if (status != null) {
            Text(
                text = status,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
                textAlign = TextAlign.End,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun actionLabel(action: BookAction, book: Book): String =
    stringResource(
        when (action) {
            BookAction.CancelDownload -> R.string.cancel_download
            BookAction.Download -> R.string.download_book
            BookAction.UploadToServer -> R.string.upload_to_server
            BookAction.MarkAs -> R.string.mark_as
            BookAction.ToggleArchive ->
                if (book.archived) R.string.unarchive_book else R.string.archive_book
            BookAction.Details -> R.string.book_details
            BookAction.EditDetails -> R.string.book_metadata_edit_title
            BookAction.ShareFile -> R.string.book_actions_share_epub
            BookAction.SaveCopy -> R.string.book_actions_save_copy
            BookAction.Stats -> R.string.reading_stats
            BookAction.Translation -> R.string.reader_translate_book
            BookAction.Series ->
                if (book.seriesName.isNullOrBlank()) R.string.series_add_to else R.string.series_change
            BookAction.RemoveCopy -> R.string.remove_copy_on_device
            BookAction.RemoveFromLibrary -> R.string.remove_from_library
            BookAction.DeleteFile -> R.string.delete_file
            BookAction.DeleteFromServer -> R.string.delete_from_server
            BookAction.ServerDeleteNeedsReconnect -> R.string.server_delete_needs_reconnect
        },
    )

@Composable
private fun BookActionRow(
    action: BookAction,
    book: Book,
    refusal: RefusedBytes?,
    canDownload: Boolean,
    translationSummary: String? = null,
    onClick: () -> Unit,
) {
    val label = actionLabel(action, book)
    when (action) {
        BookAction.CancelDownload, BookAction.Download -> Button(
            onClick = onClick,
            enabled = action != BookAction.Download || canDownload,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(label)
        }

        BookAction.UploadToServer -> Column {
            SheetActionRow(label = label, onClick = onClick)
            // Keep the last upload refusal visible beneath the retry row so the reader can see why
            // the book stayed local even if the snackbar was missed
            refusal?.let {
                Text(
                    text = when {
                        it.kind == UploadRefusal.TOO_LARGE ->
                            stringResource(R.string.upload_refused_here_too_large)
                        it.kind == UploadRefusal.FILE_UNREADABLE ->
                            stringResource(R.string.upload_refused_here_unreadable)
                        it.kind == UploadRefusal.UNLINKED ->
                            stringResource(R.string.upload_unlinked_here)
                        it.reason != null ->
                            stringResource(R.string.upload_refused_here_reason, it.reason)
                        else -> stringResource(R.string.upload_refused_here)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                )
            }
        }

        BookAction.ServerDeleteNeedsReconnect -> Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        BookAction.DeleteFile, BookAction.DeleteFromServer -> SheetActionRow(
            label = label,
            onClick = onClick,
            color = MaterialTheme.colorScheme.error,
        )

        BookAction.Translation -> SheetActionRow(
            label = if (translationSummary == null) label else stringResource(R.string.whole_book_manage),
            supportingText = translationSummary,
            onClick = onClick,
        )

        BookAction.ShareFile -> SheetActionRow(
            label = label,
            supportingText = stringResource(R.string.book_actions_share_epub_summary),
            onClick = onClick,
        )

        BookAction.SaveCopy -> SheetActionRow(
            label = label,
            supportingText = stringResource(R.string.book_actions_save_copy_summary),
            onClick = onClick,
        )

        else -> SheetActionRow(
            label = label,
            onClick = onClick,
        )
    }
}

@Composable
private fun SheetActionRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    supportingText: String? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = if (supportingText != null) 8.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(text = label, style = MaterialTheme.typography.labelLarge, color = color)
            if (supportingText != null) {
                Text(
                    text = supportingText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BookGrid(
    state: LibraryUiState,
    gridState: LazyGridState,
    onBookSelected: (Book) -> Unit,
    onBookLongPress: (Book) -> Unit,
    onSeriesSelected: (SeriesShelf) -> Unit,
    onSetSort: (LibrarySort) -> Unit,
    onToggleSortDirection: () -> Unit,
    onToggleFilter: (LibraryFilterOption) -> Unit,
    onSetGroupBySeries: (Boolean) -> Unit,
    onClearFilters: () -> Unit,
    onChooseStyle: () -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
    onSetReadingFilter: ((Set<LibraryFilterOption>) -> Unit)? = null,
    /** The shelf's Continue listening row, drawn above everything else. */
    header: (@Composable () -> Unit)? = null,
) {
    // Compact fits one more column than the comfortable width allows.
    val compact = state.layout.compactGrid && state.searchResults == null
    val width = windowWidth()
    val minCover = coverMinSize(width)
    val columns = if (compact) {
        GridCells.Fixed(((width - 32.dp + 12.dp) / (minCover + 12.dp)).toInt().coerceAtLeast(1) + 1)
    } else {
        GridCells.Adaptive(minSize = minCover)
    }
    RevealInsertedRow(gridState, present = header != null)
    LazyVerticalGrid(
        columns = columns,
        state = gridState,
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp + bottomInset),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        header?.let { above ->
            item(key = "classic:listening", span = { GridItemSpan(maxLineSpan) }) { above() }
        }
        // Not a search result, so it has no business sitting above them
        // and pushing the real answers off the screen. Nor is it an
        // archived book, so in the archive it is a book from somewhere
        // else entirely.
        val results = state.searchResults
        val onShelf = !state.isSearchActive && !state.filters.archived
        state.continueReading
            ?.takeIf { onShelf && !state.layout.tabs }
            ?.let { recent ->
                item(key = "classic:hero", span = { GridItemSpan(maxLineSpan) }) {
                    ContinueReadingCard(
                        entry = recent,
                        onClick = { onBookSelected(recent.book) },
                        onActions = { onBookLongPress(recent.book) },
                    )
                }
            }
        if (results != null) {
            // In the slot the filter row sits in, at its height, so the
            // covers do not jump on the first letter typed. The filters
            // and the sort would be lying here: a search ignores both.
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp)
                        .padding(horizontal = 4.dp),
                ) {
                    Text(
                        text = pluralStringResource(
                            R.plurals.library_book_count,
                            results.size,
                            results.size,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // Always the book itself, never its series pile: a search
            // is for reaching a book, and a pile is one tap short of it.
            // The series line shows even for a lone volume, since it may
            // be what the query matched.
            items(results, key = { it.id }) { book ->
                BookCard(
                    book = book,
                    progress = state.downloads[book.url],
                    progression = state.progressions[book.url],
                    inASeries = !book.seriesName.isNullOrBlank(),
                    highlight = state.searchQuery,
                    onClick = { onBookSelected(book) },
                    onLongClick = { onBookLongPress(book) },
                )
            }
            return@LazyVerticalGrid
        }
        item(key = "controls", span = { GridItemSpan(maxLineSpan) }) {
            LibraryControlsRow(
                state = state,
                onSetSort = onSetSort,
                onToggleSortDirection = onToggleSortDirection,
                onToggleFilter = onToggleFilter,
                onSetGroupBySeries = onSetGroupBySeries,
                onClearFilters = onClearFilters,
                onChooseStyle = onChooseStyle,
                onSetReadingFilter = onSetReadingFilter,
            )
        }
        if (state.filters.groupBySeries) {
            items(state.shelfEntries, key = { it.gridKey }) { entry ->
                when (entry) {
                    is ShelfEntry.Pile -> SeriesStackCard(
                        shelf = entry.shelf,
                        onClick = { onSeriesSelected(entry.shelf) },
                        // A pile has no actions of its own on the shelf;
                        // the long press opens it, which is where they
                        // live.
                        onLongClick = { onSeriesSelected(entry.shelf) },
                    )
                    is ShelfEntry.Single -> BookCard(
                        book = entry.book,
                        progress = state.downloads[entry.book.url],
                        progression = state.progressions[entry.book.url],
                        compact = compact,
                        // A single here is a book whose series is not on
                        // the shelf; a pile it belonged to would have
                        // swallowed it.
                        inASeries = false,
                        onClick = { onBookSelected(entry.book) },
                        onLongClick = { onBookLongPress(entry.book) },
                    )
                }
            }
        } else {
            items(state.books, key = { it.id }) { book ->
                BookCard(
                    book = book,
                    progress = state.downloads[book.url],
                    progression = state.progressions[book.url],
                    compact = compact,
                    inASeries = seriesKey(book.seriesName) in state.shownSeries,
                    onClick = { onBookSelected(book) },
                    onLongClick = { onBookLongPress(book) },
                )
            }
        }
    }
}

/** The controls line; a style may pass one more control to sit before the sort. */
internal typealias LibraryControls = @Composable (extra: (@Composable () -> Unit)?) -> Unit

/**
 * The filters and the sort, on the one line every style puts above its
 * books. They share it because they answer the same question, "which
 * books and in what order", and stacking them cost a whole row of covers
 * for no reason.
 */
@Composable
internal fun LibraryControlsRow(
    state: LibraryUiState,
    onSetSort: (LibrarySort) -> Unit,
    onToggleSortDirection: () -> Unit,
    onToggleFilter: (LibraryFilterOption) -> Unit,
    onSetGroupBySeries: (Boolean) -> Unit,
    onClearFilters: () -> Unit,
    onChooseStyle: () -> Unit,
    modifier: Modifier = Modifier,
    /** Draws the quick reading chips above the row when set; never in the archive. */
    onSetReadingFilter: ((Set<LibraryFilterOption>) -> Unit)? = null,
    extra: (@Composable () -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth()) {
        if (onSetReadingFilter != null && !state.filters.archived) {
            QuickFilterChips(
                state = state,
                onSetReadingFilter = onSetReadingFilter,
                onSetGroupBySeries = onSetGroupBySeries,
            )
        }
        LibraryControlsLine(
            state = state,
            onSetSort = onSetSort,
            onToggleSortDirection = onToggleSortDirection,
            onToggleFilter = onToggleFilter,
            onSetGroupBySeries = onSetGroupBySeries,
            onClearFilters = onClearFilters,
            onChooseStyle = onChooseStyle,
            extra = extra,
        )
    }
}

/** Every reading state at once: the shelf with its finished books back on it. */
internal val ALL_READING_STATES = setOf(
    LibraryFilterOption.UNREAD,
    LibraryFilterOption.IN_PROGRESS,
    LibraryFilterOption.FINISHED,
    LibraryFilterOption.WANT_TO_READ,
    LibraryFilterOption.PAUSED,
    LibraryFilterOption.DID_NOT_FINISH,
)

/**
 * The reading states one tap away, with how many books each holds, and
 * the series grouping where the style has it. They write the same
 * filters the Filter menu does; tapping the chip already chosen goes
 * back to the default shelf.
 */
@Composable
private fun QuickFilterChips(
    state: LibraryUiState,
    onSetReadingFilter: (Set<LibraryFilterOption>) -> Unit,
    onSetGroupBySeries: (Boolean) -> Unit,
) {
    val reading = state.filters.options.filterTo(mutableSetOf()) {
        it.group == FilterGroup.READING
    }
    val counts = state.quickCounts
    val chips = listOf(
        Triple(R.string.library_chip_all, counts.all, ALL_READING_STATES),
        Triple(R.string.home_tile_reading, counts.reading, setOf(LibraryFilterOption.IN_PROGRESS)),
        Triple(R.string.home_tile_to_read, counts.toRead, setOf(LibraryFilterOption.UNREAD)),
        Triple(R.string.home_tile_finished, counts.finished, setOf(LibraryFilterOption.FINISHED)),
    )
    androidx.compose.foundation.lazy.LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        chips.forEach { (label, count, options) ->
            item(key = label) {
                // With nothing finished, the default shelf already holds every
                // book, so All reads as the chip in use.
                val selected = reading == options ||
                    (options == ALL_READING_STATES && reading.isEmpty() && (counts.finished == 0 || !state.filters.hidesFinished))
                androidx.compose.material3.FilterChip(
                    selected = selected,
                    onClick = {
                        onSetReadingFilter(
                            when {
                                options == ALL_READING_STATES -> options
                                selected -> emptySet()
                                else -> options
                            },
                        )
                    },
                    label = { Text("${stringResource(label)} $count") },
                )
            }
        }
        listOf(LibraryFilterOption.WANT_TO_READ, LibraryFilterOption.PAUSED, LibraryFilterOption.DID_NOT_FINISH).forEach { option ->
            item(key = option.id) {
                androidx.compose.material3.FilterChip(
                    selected = reading == setOf(option),
                    onClick = { onSetReadingFilter(if (reading == setOf(option)) emptySet() else setOf(option)) },
                    label = { Text(option.label()) },
                )
            }
        }
        if (state.hasSeries && !state.seriesView && state.layout.style != LibraryStyle.SHELVES) {
            item(key = "series") {
                androidx.compose.material3.FilterChip(
                    selected = state.filters.groupBySeries,
                    onClick = { onSetGroupBySeries(!state.filters.groupBySeries) },
                    label = { Text(stringResource(R.string.home_tile_series)) },
                    leadingIcon = {
                        Icon(
                            Icons.Outlined.CollectionsBookmark,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun LibraryControlsLine(
    state: LibraryUiState,
    onSetSort: (LibrarySort) -> Unit,
    onToggleSortDirection: () -> Unit,
    onToggleFilter: (LibraryFilterOption) -> Unit,
    onSetGroupBySeries: (Boolean) -> Unit,
    onClearFilters: () -> Unit,
    onChooseStyle: (() -> Unit)?,
    extra: (@Composable () -> Unit)?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterMenu(
            state = state,
            onToggleFilter = onToggleFilter,
            onSetGroupBySeries = onSetGroupBySeries,
            onClearFilters = onClearFilters,
            modifier = Modifier.weight(1f, fill = false),
        )
        // Pinned to the far end of the row and laid out last, so they are
        // never squeezed: the filter summary gives way to them rather than
        // the other way round.
        Row(verticalAlignment = Alignment.CenterVertically) {
            extra?.invoke()
            SortRow(
                sort = state.sort,
                reversed = state.sortReversed,
                onSetSort = onSetSort,
                onToggleDirection = onToggleSortDirection,
                modifier = Modifier.padding(start = 4.dp),
            )
            if (onChooseStyle != null) {
                IconButton(onClick = onChooseStyle) {
                    Icon(
                        Icons.Outlined.Dashboard,
                        contentDescription = stringResource(R.string.library_style),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun ContinueReadingCard(
    entry: ContinueReading,
    onClick: () -> Unit,
    onActions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ElevatedCard(onClick = onClick, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            BookCover(
                book = entry.book,
                modifier = Modifier
                    .width(72.dp)
                    .height(108.dp)
                    // A drop shadow is a soft gradient, and electronic paper
                    // has no soft: it dithers one into a halo of grey specks
                    // around the cover, which then ghosts. The cover already
                    // draws its own outline, which is all the lift it needs.
                    .then(
                        if (LocalEInk.current) Modifier
                        else Modifier.shadow(6.dp, RoundedCornerShape(10.dp)),
                    ),
            )
            Column(
                Modifier
                    .padding(start = 16.dp)
                    .weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.continue_reading).uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = entry.book.displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                entry.book.displayAuthor?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                entry.progression?.let { progression ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 8.dp),
                    ) {
                        LinearProgressIndicator(
                            progress = { progression.toFloat() },
                            strokeCap = StrokeCap.Round,
                            modifier = Modifier.weight(1f).height(6.dp),
                        )
                        Text(
                            text = "${(progression * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
            IconButton(onClick = onActions) {
                Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.book_actions))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BookCard(
    book: Book,
    progress: DownloadProgress?,
    /**
     * Whether the book's series has anyone else in it. A series of one
     * is a name the catalog happens to carry, not something to label the
     * cover with.
     */
    inASeries: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** What was searched for, to embolden where it matched; null on the shelf. */
    highlight: String? = null,
    /** How far in the book is, drawn as a bar inside the cover while it is under way. */
    progression: Double? = null,
    /** Narrower columns: the title keeps to one line. */
    compact: Boolean = false,
) {
    val haptics = LocalHapticFeedback.current
    val state = bookStateDescription(book, progress)
    Column(
        modifier = modifier
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                },
                onClickLabel = stringResource(R.string.read_book),
                onLongClickLabel = stringResource(R.string.book_actions),
            )
            .semantics(mergeDescendants = true) { stateDescription = state },
    ) {
        Box {
            BookCover(
                book = book,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    // A book you have read should read as done at a glance,
                    // without disappearing from the shelf.
                    .alpha(if (book.finished) 0.55f else 1f),
            )
            when {
                progress != null -> DownloadOverlay(
                    fraction = progress.fraction,
                    queued = progress.queued,
                    modifier = Modifier.matchParentSize(),
                )

                book.downloadState != DownloadState.DOWNLOADED ->
                    OnServerBadge(Modifier.align(Alignment.TopEnd).padding(6.dp))
            }
            if (book.finished && progress == null) {
                FinishedBadge(Modifier.align(Alignment.BottomEnd).padding(6.dp))
            }
            // Only a search shows an archived book among others, and
            // the corner left free by the rest says so.
            if (book.archived && progress == null) {
                ArchivedBadge(Modifier.align(Alignment.BottomStart).padding(6.dp))
            }
            if (progress == null && inASeries) {
                SeriesIndexRibbon(
                    index = book.seriesIndex,
                    modifier = Modifier.align(Alignment.TopStart),
                )
            }
            if (progress == null && progression.isUnderway(book)) {
                LinearProgressIndicator(
                    progress = { progression!!.toFloat() },
                    strokeCap = StrokeCap.Round,
                    drawStopIndicator = {},
                    trackColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(8.dp)
                        .fillMaxWidth()
                        .height(4.dp),
                )
            }
        }
        // The actions are a long press away, as on every other cover,
        // so the title has the card's whole width.
        Column(
            modifier = Modifier
                .padding(top = 6.dp)
                .heightIn(min = if (compact) 36.dp else 48.dp),
        ) {
            Text(
                text = searchHighlighted(book.displayTitle, highlight),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 18.sp,
                maxLines = if (compact) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            book.displayAuthor?.let {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = searchHighlighted(it, highlight),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (inASeries) SeriesLine(book, Modifier.padding(top = 2.dp), highlight)
        }
    }
}

/**
 * [text] with what [query] matched in bold, in the accent colour where
 * the screen has one, or plain when nothing is being searched for.
 */
@Composable
internal fun searchHighlighted(text: String, query: String?): AnnotatedString {
    val eInk = LocalEInk.current
    val color = if (eInk) Color.Unspecified else MaterialTheme.colorScheme.primary
    val matches = remember(text, query) {
        if (query.isNullOrBlank()) emptyList() else searchMatchRanges(text, query)
    }
    return highlighted(text, matches, color)
}

/** What a screen reader should say about a book beyond its title and author. */
@Composable
internal fun bookStateDescription(book: Book, progress: DownloadProgress?): String {
    val state = when {
        progress?.paused == true -> stringResource(R.string.whole_book_paused)
        progress?.queued == true -> stringResource(R.string.state_download_queued)
        progress != null -> stringResource(R.string.state_downloading)
        book.finished -> stringResource(R.string.state_finished)
        book.downloadState != DownloadState.DOWNLOADED -> stringResource(R.string.state_on_server)
        else -> stringResource(R.string.state_on_device)
    }
    return if (book.archived) "$state, ${stringResource(R.string.state_archived)}" else state
}

/**
 * Cover-shaped placeholders while the first library query runs. A blank
 * screen reads as "no books"; this reads as "nearly there".
 */
/** The breathing alpha the loading placeholders are drawn at. */
@Composable
private fun skeletonPulse(): Float {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.7f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "skeletonAlpha",
    )
    return alpha
}

@Composable
private fun LibrarySkeleton(modifier: Modifier = Modifier) {
    // On electronic paper the pulse is not a hint that something is
    // coming, it is the whole screen repainting twice a second until it
    // does. The placeholders are just as legible held still — and the
    // transition is never started, rather than started and ignored.
    val alpha = if (LocalEInk.current) 0.5f else skeletonPulse()
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = coverMinSize(windowWidth())),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        userScrollEnabled = false,
        modifier = modifier,
    ) {
        items(SKELETON_COUNT) {
            Column {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = alpha),
                        ),
                )
                Box(
                    Modifier
                        .padding(top = 8.dp)
                        .fillMaxWidth(0.8f)
                        .height(12.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = alpha),
                        ),
                )
            }
        }
    }
}

private const val SKELETON_COUNT = 9

/** The tick that says you have read this one. */
@Composable
internal fun FinishedBadge(modifier: Modifier = Modifier) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
        modifier = modifier.size(28.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = stringResource(R.string.book_finished),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * What went wrong last time the catalog was fetched.
 *
 * Phrased as a report of the last attempt rather than a claim about now,
 * because connectivity comes back without telling anyone and a notice
 * that insists you are offline while you are not is worse than none. The
 * action follows the reason: there is no point offering to try again
 * against a password the server has already refused.
 */
@Composable
private fun CatalogFailureNotice(
    reason: SyncFailure,
    onRetry: () -> Unit,
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val explanation = when (reason) {
        SyncFailure.Offline -> R.string.catalog_failed_offline
        SyncFailure.Timeout -> R.string.catalog_failed_timeout
        SyncFailure.Unauthorised -> R.string.catalog_failed_unauthorised
        SyncFailure.Forbidden -> R.string.catalog_failed_forbidden
        SyncFailure.NotFound -> R.string.catalog_failed_not_found
        SyncFailure.Malformed -> R.string.catalog_failed_malformed
        SyncFailure.InsecureTransport -> R.string.catalog_failed_insecure
        // A catalog fetch never produces position-sync failures.
        SyncFailure.StaleIdentity, SyncFailure.PositionUnresolved, SyncFailure.StatusUnresolved ->
            R.string.catalog_failed_server_error
        SyncFailure.LocalNetworkBlocked -> R.string.catalog_failed_local_network
        is SyncFailure.ServerError -> R.string.catalog_failed_server_error
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
        ) {
            Text(
                text = stringResource(explanation),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            when (reason) {
                SyncFailure.Unauthorised -> TextButton(onClick = onReconnect) {
                    Text(stringResource(R.string.catalog_reconnect))
                }
                else -> if (reason.worthRetrying) {
                    TextButton(onClick = onRetry) {
                        Text(stringResource(R.string.catalog_retry))
                    }
                }
            }
        }
    }
}

/**
 * The catalog is bigger than one walk of it.
 *
 * Not a failure: the books on the shelf are real and nothing is being
 * retried. What it has to say is that the shelf is a part of the
 * catalog rather than the whole of it — and that trying again will not
 * change that, since the walk starts at the same root with the same
 * budget and reads the same pages. The way out is a narrower address,
 * so the action goes to where the address is typed.
 */
@Composable
private fun CatalogPartialNotice(
    canNarrowCatalog: Boolean,
    onChangeCatalog: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
        ) {
            Text(
                // Narrowing the address is only advice for a catalog
                // the reader gave an address to. Komga, calibre-web and
                // liseur-sync reach their page guards too,
                // and there is no shelf to point those at.
                text = stringResource(
                    if (canNarrowCatalog) {
                        R.string.catalog_partial_narrowable
                    } else {
                        R.string.catalog_partial
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            TextButton(onClick = onChangeCatalog) {
                Text(stringResource(R.string.catalog_partial_change))
            }
            // Said once is enough. Every refresh of a catalog too big
            // to read in one pass raises this again, and a notice that
            // cannot be put away is a permanent band across the shelf.
            IconButton(onClick = onDismiss) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.catalog_partial_dismiss),
                )
            }
        }
    }
}

@Composable
internal fun PlaceholderCover(book: Book, modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)),
        contentAlignment = Alignment.Center,
    ) {
        // A thumbnail has no room for a title, only its first letter.
        if (maxWidth < 64.dp) {
            Text(
                text = book.displayTitle.take(1),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                ),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            return@BoxWithConstraints
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(8.dp),
        ) {
            Text(
                text = book.displayTitle,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                ),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            book.displayAuthor?.let { author ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = author,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun BookCover(book: Book, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(10.dp)) {
    val artwork = book.effectiveCover
    val borderModifier = modifier
        .clip(shape)
        .border(
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            shape,
        )
    if (artwork != null) {
        // Covers fade in by default, which on a shelf means every cover on
        // screen fading at once. Electronic paper draws a fade as a short
        // run of whole-screen repaints, so the request says so here rather
        // than the loader saying it for the whole app: the reader can force
        // e-ink on or off by hand, and the loader is built before anyone
        // has asked what they chose.
        val context = LocalContext.current
        val eInk = LocalEInk.current
        val request = remember(artwork, eInk, context, book.browseServerId) {
            ImageRequest.Builder(context)
                .data(artwork)
                .browseCover(artwork, book.effectiveCoverUrl, book.browseServerId)
                .crossfade(!eInk)
                .build()
        }
        SubcomposeAsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = borderModifier,
            error = { PlaceholderCover(book) },
            loading = { PlaceholderCover(book) },
        )
    } else {
        Box(modifier = borderModifier) {
            PlaceholderCover(book)
        }
    }
}

/**
 * Badges sit on cover artwork, not on a themed surface, so they carry their
 * own colours. The Material scheme is no help here: its `inverseOnSurface`
 * is dark in the dark theme, which left the badge invisible against the
 * scrim behind it and against a dark cover.
 */
internal val CoverBadgeScrim = Color.Black.copy(alpha = 0.6f)
internal val CoverBadgeContent = Color.White

/**
 * Dims the cover and shows how far the download has got.
 *
 * A queued download gets a still icon rather than a turning one. They
 * are not the same thing and they were shown as if they were: tapping a
 * book with no connection left it spinning indefinitely, which reads as
 * a download in progress that will never finish rather than as one
 * waiting for its moment.
 */
@Composable
internal fun DownloadOverlay(
    fraction: Float?,
    queued: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(CoverBadgeScrim),
        contentAlignment = Alignment.Center,
    ) {
        when {
            queued -> Icon(
                imageVector = Icons.Outlined.Schedule,
                contentDescription = null,
                tint = CoverBadgeContent,
                modifier = Modifier.size(32.dp),
            )
            fraction == null -> BusyIndicator(
                color = CoverBadgeContent,
                modifier = Modifier.size(32.dp),
            )
            else -> CircularProgressIndicator(
                progress = { fraction },
                color = CoverBadgeContent,
                modifier = Modifier.size(32.dp),
            )
        }
    }
}

/** Marks a book that is in the catalog but not yet on the device. */
@Composable
internal fun OnServerBadge(modifier: Modifier = Modifier) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.95f),
        contentColor = MaterialTheme.colorScheme.primary,
        tonalElevation = 4.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
        modifier = modifier.size(28.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Outlined.CloudDownload,
                contentDescription = stringResource(R.string.book_on_server),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * Marks an archived book among books that are not, which only a search
 * does. Neutral rather than in the finished tick's colour: an archived
 * book is usually finished too, and two matching dots across the bottom
 * of a cover would read as one state said twice. The card's state
 * description already says it, so the icon says nothing of its own.
 */
@Composable
internal fun ArchivedBadge(modifier: Modifier = Modifier) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.95f),
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        tonalElevation = 4.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
        modifier = modifier.size(28.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Outlined.Archive,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** The name of an order, for the button and the menu. */
@Composable
private fun LibrarySort.label(): String = stringResource(
    when (this) {
        LibrarySort.RECENT -> R.string.sort_recent
        LibrarySort.TITLE -> R.string.sort_title
        LibrarySort.AUTHOR -> R.string.sort_author
        LibrarySort.ADDED -> R.string.sort_added
        LibrarySort.SERIES -> R.string.sort_series
    },
)

/** The name of one way of narrowing the library. */
@Composable
private fun LibraryFilterOption.label(): String = stringResource(
    when (this) {
        LibraryFilterOption.RATED -> R.string.evaluation_rated
        LibraryFilterOption.UNRATED -> R.string.evaluation_unrated
        LibraryFilterOption.HAS_AUDIOBOOK -> R.string.filter_has_audiobook
        LibraryFilterOption.AUDIOBOOK_DOWNLOADED -> R.string.filter_audiobook_downloaded
        LibraryFilterOption.DOWNLOADED -> R.string.filter_downloaded
        LibraryFilterOption.NOT_DOWNLOADED -> R.string.filter_not_downloaded
        LibraryFilterOption.UNREAD -> R.string.filter_unread
        LibraryFilterOption.IN_PROGRESS -> R.string.filter_in_progress
        LibraryFilterOption.FINISHED -> R.string.filter_finished
        LibraryFilterOption.WANT_TO_READ -> R.string.reading_status_want_to_read
        LibraryFilterOption.PAUSED -> R.string.reading_status_paused
        LibraryFilterOption.DID_NOT_FINISH -> R.string.reading_status_did_not_finish
        LibraryFilterOption.ARCHIVED -> R.string.filter_archived
    },
)

/**
 * What is narrowing the library, and the way to change it.
 *
 * A menu of checkboxes rather than a row of chips. Chips were one line
 * of a phone's width, so each new way of narrowing the shelf cost the
 * one before it, and being chips they were exclusive: *downloaded books
 * I have not finished* could not be asked for at all. A menu has as many
 * rows as it needs and every one of them can be ticked at once.
 *
 * Options on the same axis are read as *or* and different axes as *and*,
 * which is the only combination that makes ticking two boxes useful:
 * *downloaded* and *not downloaded* together have to mean "either",
 * because meaning "both" would mean nothing.
 *
 * The button carries the active filters as its label, so what is in
 * force is still legible with the menu shut -- that is what the chips
 * were good at. It falls back to a plain "Filter" only when nothing is
 * ticked, where there is nothing to report and naming the default rule
 * ("Unfinished") would read as a choice the reader had made.
 */
@Composable
private fun FilterMenu(
    state: LibraryUiState,
    onToggleFilter: (LibraryFilterOption) -> Unit,
    onSetGroupBySeries: (Boolean) -> Unit,
    onClearFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val filters = state.filters
    val showAllStates = (state.seriesView || filters.options.any { it.group == FilterGroup.AUDIOBOOK }) &&
        filters.options.containsAll(ALL_READING_STATES)
    val active = LibraryFilterOption.entries.filter { option ->
        option in filters.options && !(showAllStates && option in ALL_READING_STATES)
    }
    val grouped = stringResource(R.string.filter_group_series)
    // The grouping is a view mode offered from the filter menu, not a
    // narrowing, so it does not belong in the summary: on by default,
    // it would caption every library ever opened.
    val summary = when {
        active.isEmpty() -> stringResource(R.string.filter_menu)
        else -> active.map { it.label() }.joinToString(" · ")
    }

    Box(modifier = modifier) {
        TextButton(
            onClick = { open = true },
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.FilterList,
                contentDescription = null,
                modifier = Modifier
                    .padding(end = 4.dp)
                    .size(16.dp),
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            // First and on its own, because it is not a narrowing: what
            // it changes is what one card stands for, not how many are
            // on the shelf. Offered only once something says which
            // series it is in, and never in the archive, where there are
            // no series to gather.
            // Shelves has its own grouping, so the toggle would do nothing there.
            if (state.hasSeries && !state.seriesView && !filters.archived && state.layout.style != LibraryStyle.SHELVES) {
                FilterMenuItem(
                    label = grouped,
                    checked = filters.groupBySeries,
                    onToggle = { onSetGroupBySeries(!filters.groupBySeries) },
                )
                HorizontalDivider()
            }
            // Only worth asking once some books are on a server and some
            // are not: with nothing but local files, everything is
            // downloaded and the question has one answer.
            if (state.hasServer) {
                FilterMenuHeading(stringResource(R.string.filter_availability))
                FilterMenuOptions(
                    options = listOf(
                        LibraryFilterOption.DOWNLOADED,
                        LibraryFilterOption.NOT_DOWNLOADED,
                    ),
                    filters = filters,
                    onToggleFilter = onToggleFilter,
                )
                HorizontalDivider()
            }
            if (state.hasAudiobooks) {
                FilterMenuHeading(stringResource(R.string.home_tile_audiobooks))
                FilterMenuOptions(
                    options = listOf(LibraryFilterOption.HAS_AUDIOBOOK, LibraryFilterOption.AUDIOBOOK_DOWNLOADED),
                    filters = filters,
                    onToggleFilter = onToggleFilter,
                )
                HorizontalDivider()
            }
            FilterMenuHeading(stringResource(R.string.filter_reading))
            FilterMenuOptions(
                options = listOf(
                    LibraryFilterOption.UNREAD,
                    LibraryFilterOption.IN_PROGRESS,
                    LibraryFilterOption.FINISHED,
                    LibraryFilterOption.WANT_TO_READ,
                    LibraryFilterOption.PAUSED,
                    LibraryFilterOption.DID_NOT_FINISH,
                ),
                filters = filters,
                onToggleFilter = onToggleFilter,
            )
            HorizontalDivider()
            FilterMenuHeading(stringResource(R.string.evaluation_rating))
            FilterMenuOptions(
                options = listOf(LibraryFilterOption.RATED, LibraryFilterOption.UNRATED),
                filters = filters,
                onToggleFilter = onToggleFilter,
            )
            // The archive is a place rather than a narrowing, so it is
            // below the line and only there once something is in it: an
            // empty archive is a door onto an empty room.
            if (state.hasArchived || filters.archived) {
                HorizontalDivider()
                FilterMenuItem(
                    // Not the plain name it wears in the summary and in
                    // the bar: every other box in this menu widens the
                    // shelf, and this one swaps it. The label is where
                    // that has to be said, because the checkbox itself
                    // says the opposite.
                    label = stringResource(R.string.filter_archived_only),
                    checked = filters.archived,
                    onToggle = { onToggleFilter(LibraryFilterOption.ARCHIVED) },
                )
            }
            // On the options, not on [LibraryFilters.isEmpty]: the
            // grouping no longer clears, so an offer keyed to it would
            // sit there doing nothing.
            if (filters.options.isNotEmpty()) {
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.filter_clear)) },
                    onClick = {
                        onClearFilters()
                        open = false
                    },
                )
            }
        }
    }
}

/** The name of one axis, above the boxes that share it. */
@Composable
private fun FilterMenuHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
    )
}

@Composable
private fun FilterMenuOptions(
    options: List<LibraryFilterOption>,
    filters: LibraryFilters,
    onToggleFilter: (LibraryFilterOption) -> Unit,
) {
    options.forEach { option ->
        FilterMenuItem(
            label = option.label(),
            checked = option in filters.options,
            onToggle = { onToggleFilter(option) },
        )
    }
}

/**
 * One box in the menu.
 *
 * The menu deliberately stays open under a tap: filters are chosen
 * several at a time now, and closing after each one would make the
 * second choice cost as much as the first.
 */
@Composable
private fun FilterMenuItem(
    label: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(label) },
        onClick = onToggle,
        leadingIcon = {
            Checkbox(
                checked = checked,
                // The whole row is the target, so the box itself is not
                // a second, smaller one beside it.
                onCheckedChange = null,
            )
        },
    )
}

/**
 * How the library is arranged, and the way to change it.
 *
 * It scrolls with the grid rather than sitting in the top bar: the order
 * is worth seeing without a tap, but not worth a permanent row of chrome
 * above every book.
 *
 * Order and direction are one control, not two. A separate reverse
 * button spent a whole touch target on a question nobody asks without
 * first having picked what to sort by, so the direction now lives in the
 * menu: the current order carries the arrow, and tapping it flips.
 */
@Composable
private fun SortRow(
    sort: LibrarySort,
    reversed: Boolean,
    onSetSort: (LibrarySort) -> Unit,
    onToggleDirection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val direction = if (reversed) Icons.Outlined.ArrowUpward else Icons.Outlined.ArrowDownward

    Box(modifier = modifier) {
        // Sits at the very end of the filter row, so its insets are cut
        // to what the touch target needs and the label is allowed to
        // truncate: on a narrow phone the arrow beside it matters more
        // than the last word of "Recently added".
        TextButton(
            onClick = { open = true },
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
        ) {
            Text(
                text = sort.label(),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 96.dp),
            )
            Icon(
                imageVector = direction,
                contentDescription = stringResource(
                    if (reversed) R.string.sort_reversed else R.string.sort_normal,
                ),
                modifier = Modifier
                    .padding(start = 2.dp)
                    .size(16.dp),
            )
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            // Anchored to the button's right edge so it opens inward
            // from the screen edge instead of hanging off it.
            offset = DpOffset(x = 8.dp, y = 0.dp),
        ) {
            LibrarySort.entries.forEach { option ->
                val current = option == sort
                DropdownMenuItem(
                    text = { Text(option.label()) },
                    onClick = {
                        // Choosing the order you are already in is not a
                        // no-op: it is how you turn it around. Anything
                        // else would leave the row inert under the
                        // finger.
                        if (current) onToggleDirection() else onSetSort(option)
                        open = false
                    },
                    trailingIcon = {
                        if (current) {
                            Icon(
                                imageVector = direction,
                                contentDescription = stringResource(
                                    if (reversed) {
                                        R.string.sort_reversed
                                    } else {
                                        R.string.sort_normal
                                    },
                                ),
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun shelfCountLine(state: LibraryUiState): String {
    val shown = state.books.size
    val all = state.quickCounts.all
    return if (state.filters.archived || shown >= all) {
        pluralStringResource(R.plurals.library_book_count, shown, shown)
    } else {
        stringResource(R.string.library_shown_of, shown, all)
    }
}

/** Today's minutes and the streak under the Home title. */
@Composable
private fun PulseLine(pulse: ReadingPulse, onOpenStats: () -> Unit) {
    val parts = listOfNotNull(
        pulse.minutesToday.takeIf { it > 0 }?.let { stringResource(R.string.home_pulse_today, it) },
        pulse.streakDays.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.home_pulse_streak, it, it) },
    )
    Text(
        text = parts.joinToString(" · "),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.labelSmall,
        letterSpacing = 0.2.sp,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.clickable(
            onClickLabel = stringResource(R.string.reading_stats),
            onClick = onOpenStats,
        ),
    )
}
