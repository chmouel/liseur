package com.chmouel.liseur.ui.library

import android.content.ClipData
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chmouel.liseur.AppContainer
import com.chmouel.liseur.R
import com.chmouel.liseur.audiobook.OverlayState
import com.chmouel.liseur.container
import com.chmouel.liseur.data.calibre.DownloadProgress
import com.chmouel.liseur.data.label
import com.chmouel.liseur.data.pausedLabel
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.library.CoverEdit
import com.chmouel.liseur.data.library.FieldEdit
import com.chmouel.liseur.data.remote.BookProvenance
import com.chmouel.liseur.data.remote.DownloadFormat
import com.chmouel.liseur.data.remote.DownloadFormats
import com.chmouel.liseur.data.remote.Recording
import com.chmouel.liseur.domain.BookAccessibility
import com.chmouel.liseur.domain.BookDetailsBounds
import com.chmouel.liseur.domain.ContributorRoles
import com.chmouel.liseur.domain.Identifier
import com.chmouel.liseur.domain.LibraryFilterOption
import com.chmouel.liseur.domain.MetadataSnapshot
import com.chmouel.liseur.domain.FinishedOverride
import com.chmouel.liseur.domain.ReadingStatusChoice
import com.chmouel.liseur.ui.LiseurModalBottomSheet
import com.chmouel.liseur.domain.SeriesPickOption
import com.chmouel.liseur.domain.displayAuthor
import com.chmouel.liseur.domain.displayTitle
import com.chmouel.liseur.domain.seriesIndexLabel
import com.chmouel.liseur.domain.shelfStateFor
import com.chmouel.liseur.domain.validSeriesPosition
import com.chmouel.liseur.reader.EditionMenuState
import com.chmouel.liseur.reader.EditionSheet
import com.chmouel.liseur.reader.ListeningRequest
import com.chmouel.liseur.reader.rememberEditionMenu
import com.chmouel.liseur.ui.BusyIndicator
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.settings.labelRes
import com.chmouel.liseur.ui.stats.readingDuration
import com.chmouel.liseur.ui.withoutBottom
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Everything the app knows about one book. The book itself and what to do
 * with it come first; what the publisher said follows; the file behind it
 * waits folded at the bottom. A field with nothing behind it is not drawn,
 * and neither is a section left empty by that.
 *
 * The body is a lazy list keyed by section so that metadata arriving while
 * the screen is open (a download finishing) grows sections without moving
 * the one the reader is looking at.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookDetailsScreen(
    state: BookDetailsUiState,
    etaSeconds: Double?,
    canDownload: Boolean,
    download: DownloadProgress?,
    onBack: () -> Unit,
    onOpen: (ListeningRequest?) -> Unit,
    recordings: List<Recording>,
    onDownload: () -> Unit,
    onOpenStats: () -> Unit,
    onChooseFormat: (DownloadFormat) -> Unit = {},
    onSetReadingChoice: (ReadingStatusChoice, Boolean) -> Unit = { _, _ -> },
    onSetEvaluation: (String, String?) -> Unit = { _, _ -> },
    seriesOptions: List<SeriesPickOption> = emptyList(),
    canResetSharedSeries: Boolean = false,
    onSetSeries: (Book, String?, Double?) -> Unit = { _, _, _ -> },
    onResetSeries: (Book) -> Unit = {},
    onResetSharedSeries: (Book) -> Unit = {},
    onSaveMetadataEdits: (Book, FieldEdit, FieldEdit, FieldEdit, CoverEdit) -> Unit = { _, _, _, _, _ -> },
    onResetAllMetadataOverrides: (Book) -> Unit = {},
    editInitially: Boolean = false,
    onInitialEditConsumed: () -> Unit = {},
    /** A section the build adds under the file details, such as a reading tracker's. */
    extraSection: (@Composable (Modifier) -> Unit)? = null,
    /** Where else the review is published, when that makes it public. */
    reviewPublicNote: @Composable () -> String? = { null },
) {
    if (state is BookDetailsUiState.Gone) {
        LaunchedEffect(Unit) { onBack() }
    }
    val details = (state as? BookDetailsUiState.Ready)?.details
    var viewingCover by rememberSaveable { mutableStateOf(false) }
    var editingMetadata by rememberSaveable(details?.book?.url) { mutableStateOf(false) }
    LaunchedEffect(details?.book?.url, editInitially) {
        if (editInitially && details != null) {
            editingMetadata = true
            onInitialEditConsumed()
        }
    }
    var editingSeries by rememberSaveable(details?.book?.url) { mutableStateOf(false) }
    var returnToMetadataAfterSeries by rememberSaveable(details?.book?.url) { mutableStateOf(false) }
    // The editor is dropped from composition while the series picker is up,
    // so what the reader typed has to outlive it. A new key, used when the
    // editor is really dismissed, is what empties it.
    var metadataEditRound by rememberSaveable(details?.book?.url) { mutableIntStateOf(0) }
    val metadataEditStates = rememberSaveableStateHolder()
    val closeMetadataEditor: () -> Unit = {
        editingMetadata = false
        metadataEditRound++
    }
    LaunchedEffect(metadataEditRound) {
        if (metadataEditRound > 0) metadataEditStates.removeState("metadata-edit-${metadataEditRound - 1}")
    }
    val viewerBook = details?.book?.takeIf { viewingCover && it.effectiveCover != null }
    val behindViewer =
        if (viewerBook != null) Modifier.semantics { hideFromAccessibility() } else Modifier
    Box(Modifier.fillMaxSize()) {
        Scaffold(modifier = behindViewer,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.book_details),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    if (details != null) {
                        IconButton(onClick = { editingMetadata = true }) {
                            Icon(
                                Icons.Outlined.Edit,
                                contentDescription = stringResource(R.string.book_metadata_edit_title),
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(padding.withoutBottom())
                .consumeWindowInsets(padding),
            contentAlignment = if (details == null) Alignment.Center else Alignment.TopCenter,
        ) {
            if (details == null) {
                BusyIndicator()
                return@BoxWithConstraints
            }
            val wide = maxWidth >= WIDE_LAYOUT
            val editions = rememberEditionMenu(details.book, installedOnly = true)
            val selector = editions?.takeIf { it.tags.size > 1 }
            if (selector?.open == true) {
                EditionSheet(selector, onDismiss = { selector.open = false }) { listening, choose ->
                    EditionList(details, selector, listening, choose)
                }
            }
            val status = readingStatus(details, etaSeconds)
            val actions = @Composable {
                BookActions(
                    details, canDownload, download, onOpen, recordings, onDownload, onOpenStats, onChooseFormat, onSetReadingChoice,
                )
                if (status.isNotEmpty()) ReadingStatusCard(status, Modifier.fillMaxWidth().padding(top = 12.dp))
                AudiobookDownloads(details.book.url, recordings)
                SpotifyActions(details)
            }
            val publication = publicationView(details.metadata, currentLocale())
            val section = Modifier.widthIn(max = MAX_CONTENT_WIDTH).fillMaxWidth()
            LazyColumn(
                Modifier.fillMaxSize(),
                state = rememberLazyListState(),
                horizontalAlignment = Alignment.CenterHorizontally,
                contentPadding =
                    PaddingValues(
                        start = 20.dp,
                        end = 20.dp,
                        top = 8.dp,
                        bottom = 32.dp + padding.calculateBottomPadding(),
                    ),
            ) {
                item(key = "header") {
                    val languages = if (selector == null) editions?.tags.orEmpty().ifEmpty { details.displayLanguages } else emptyList()
                    Header(details, wide, languages, section, onCoverTap = { viewingCover = true }) {
                        if (wide) {
                            Column(Modifier.padding(top = 16.dp)) { actions() }
                        }
                    }
                }
                if (selector != null) {
                    item(key = "editions") { EditionRow(selector, section.padding(top = 6.dp)) }
                }
                if (!wide) {
                    item(key = "actions") {
                        Column(section.padding(top = if (selector == null) 16.dp else 4.dp)) { actions() }
                    }
                }
                details.metadata.description?.takeIf { it.isNotBlank() }?.let { description ->
                    item(key = "synopsis") { Description(details.book.url, description, section.padding(top = 12.dp)) }
                }
                item(key = "evaluation") {
                    PersonalEvaluationCard(details, onSetEvaluation, section.padding(top = 12.dp), publicNote = reviewPublicNote())
                }
                if (details.metadata.subjects.isNotEmpty()) {
                    item(key = "about") {
                        DetailsSection(details.book.url, R.string.book_details_about, Icons.Outlined.Info, section) {
                            details.metadata.subjects.forEach {
                                Text(subjectLabel(it), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 4.dp))
                            }
                        }
                    }
                }
                if (!publication.isEmpty) {
                    item(key = "publication") { Publication(details.book.url, publication, section) }
                }
                item(key = "technical") { TechnicalDetails(details, section) }
                extraSection?.let { extra -> item(key = "extra") { extra(section) } }
            }
            if (editingMetadata) {
                metadataEditStates.SaveableStateProvider("metadata-edit-$metadataEditRound") {
                    BookMetadataEditSheet(
                        details = details,
                        onSave = { title, author, description, cover ->
                            onSaveMetadataEdits(details.book, title, author, description, cover)
                        },
                        onResetAllOverrides = { onResetAllMetadataOverrides(details.book) },
                        onEditSeries = {
                            returnToMetadataAfterSeries = true
                            editingMetadata = false
                            editingSeries = true
                        },
                        onDismiss = closeMetadataEditor,
                    )
                }
            }
            if (editingSeries) {
                val closeSeries = {
                    editingSeries = false
                    if (returnToMetadataAfterSeries) {
                        returnToMetadataAfterSeries = false
                        editingMetadata = true
                    }
                }
                SeriesPickerSheet(
                    book = details.book,
                    options = seriesOptions,
                    canResetSharedSeries = canResetSharedSeries,
                    onConfirm = { name, index ->
                        onSetSeries(details.book, name, index)
                        closeSeries()
                    },
                    onReset = {
                        onResetSeries(details.book)
                        closeSeries()
                    },
                    onResetShared = {
                        onResetSharedSeries(details.book)
                        closeSeries()
                    },
                    onDismiss = closeSeries,
                )
            }
        }
        }
        if (viewerBook != null) {
            CoverViewer(book = viewerBook, onDismiss = { viewingCover = false })
        }
    }
}

@Composable
private fun Header(
    details: BookDetails,
    wide: Boolean,
    languages: List<String>,
    modifier: Modifier,
    onCoverTap: () -> Unit,
    trailing: @Composable () -> Unit,
) {
    val book = details.book
    val meta = details.metadata
    Row(modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(if (wide) 24.dp else 14.dp)) {
        BookCover(
            book,
            Modifier
                .width(if (wide) 200.dp else 104.dp)
                .aspectRatio(2f / 3f)
                .then(
                    if (book.effectiveCover != null) {
                        Modifier
                            .semantics { contentDescription = book.displayTitle }
                            .clickable(
                                role = Role.Image,
                                onClickLabel = stringResource(R.string.view_cover),
                                onClick = onCoverTap,
                            )
                    } else {
                        Modifier
                    },
                ),
        )
        Column(Modifier.weight(1f)) {
            book.seriesName?.takeIf { it.isNotBlank() }?.let { series ->
                val index = seriesIndexLabel(validSeriesPosition(book.seriesIndex))
                Text(
                    if (index == null) series else stringResource(R.string.series_position, series, index),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            Text(
                book.displayTitle,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
            meta.subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            val authors = if (book.authorOverridden) {
                listOfNotNull(book.displayAuthor)
            } else {
                meta.contributors.filter { it.role == ContributorRoles.AUTHOR }.map { it.name }
                    .ifEmpty { listOfNotNull(book.displayAuthor) }
            }
            if (authors.isNotEmpty()) {
                Text(
                    authors.joinToString(", "),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
            Row(
                Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                val locale = currentLocale()
                val format = formatAndSize(details)
                Text(
                    if (languages.isEmpty()) format
                    else format + " · " + languages.joinToString(", ") { languageName(displayLanguageTag(it) ?: it, locale) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            trailing()
        }
    }
}

@Composable
private fun formatAndSize(details: BookDetails): String {
    val size = details.metadata.fileSizeBytes ?: details.claimedSize()
    return listOfNotNull(
        stringResource(R.string.book_details_format_epub),
        size?.let { Formatter.formatShortFileSize(LocalContext.current, it) },
    ).joinToString(" · ")
}

private fun BookDetails.claimedSize() = DownloadFormats.sizeOf(chosenFormat, book.sizeBytes)
    ?.takeIf { it in 0..BookDetailsBounds.MAX_BYTES }

internal fun editionName(tag: String, original: String): String {
    val language = displayLanguageTag(tag) ?: return original
    return languageName(language, Locale.forLanguageTag(language))
}

@Composable
private fun EditionRow(editions: EditionMenuState, modifier: Modifier) {
    val original = stringResource(R.string.book_translation_original)
    val current = editions.currentTag ?: return
    val others = editions.tags.filterNot { it == current }.joinToString(", ") { editionName(it, original) }
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.book_details_select_edition)) {
                editions.open = true
            }
            .heightIn(min = 48.dp)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Language, null, Modifier.size(19.dp), tint = colors.onSurfaceVariant)
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = colors.onSurface, fontWeight = FontWeight.SemiBold)) {
                    append(editionName(current, original))
                }
                append(" · ")
                append(stringResource(R.string.book_details_available, others))
            },
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
    }
}

@Composable
private fun EditionList(details: BookDetails, editions: EditionMenuState, listening: Boolean, choose: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val current = editions.currentTag ?: return
    val original = stringResource(R.string.book_translation_original)
    val format = formatAndSize(details)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 16.dp)) {
        Text(
            stringResource(R.string.book_details_select_edition),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(horizontal = 12.dp).semantics { heading() },
        )
        Text(
            stringResource(if (listening) R.string.edition_stop_audio else R.string.book_details_choose_edition),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 16.dp),
        )
        Column(Modifier.selectableGroup()) {
            editions.tags.forEach { tag ->
                val selected = tag == current
                val highlighted = selected && !LocalEInk.current
                val textColor = if (highlighted) colors.onSecondaryContainer else colors.onSurface
                Row(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
                        .background(if (highlighted) colors.secondaryContainer else Color.Transparent)
                        .selectable(selected, enabled = !listening, role = Role.RadioButton) { if (!selected) choose(tag) }
                        .heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (details.book.effectiveCover != null) {
                        BookCover(details.book, Modifier.width(44.dp).aspectRatio(2f / 3f), MaterialTheme.shapes.small)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            details.book.displayTitle,
                            color = textColor,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${editionName(tag, original)} · $format",
                            color = textColor,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    RadioButton(selected, onClick = null, enabled = !listening)
                }
            }
        }
    }
}

@Composable
internal fun DetailsPanel(modifier: Modifier, content: @Composable () -> Unit) {
    val eInk = LocalEInk.current
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = if (eInk) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, if (eInk) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outlineVariant),
        content = content,
    )
}

internal fun canListen(playbackSupported: Boolean, hasRecording: Boolean) = playbackSupported && hasRecording

internal fun detailsListeningRequest(
    bookId: String,
    sessionBookId: String?,
    pausedReadAloud: Boolean,
    recordingKey: String?,
): ListeningRequest = when {
    sessionBookId == bookId || (sessionBookId == null && pausedReadAloud) -> ListeningRequest.Resume
    recordingKey != null -> ListeningRequest.Audiobook(recordingKey)
    else -> ListeningRequest.Start
}

/**
 * What Listen asks of the reader when the book's recordings are not on
 * screen to decide it, as Book details would: they are looked up once,
 * and a slow lookup gives way to the reader's own narration chooser.
 */
internal suspend fun AppContainer.listeningRequestFor(bookUrl: String): ListeningRequest {
    val sessionBookId = readAloud.session.value?.bookId
    if (sessionBookId == bookUrl) return ListeningRequest.Resume
    val paused = pausedListening.record.first()
    val progress = database.readingProgressDao().get(bookUrl)
    val pausedHere = readAloud.configured.value && paused?.bookId == bookUrl &&
        paused.revision == progress?.positionRevision && paused.positionJson == progress.locatorJson
    if (sessionBookId == null && pausedHere) return ListeningRequest.Resume
    var found = emptyList<Recording>()
    withTimeoutOrNull(RECORDINGS_WAIT_MS) {
        recordings(bookUrl, playback = false).first { options ->
            found = options.recordings
            options.state != OverlayState.CHECKING && options.state != OverlayState.PREPARING && !options.remotePending
        }
    }
    return detailsListeningRequest(bookUrl, sessionBookId, pausedHere, audioStorage.resumableRecording(found)?.downloadKey)
}

private const val RECORDINGS_WAIT_MS = 5_000L

@Composable
private fun ListenButton(details: BookDetails, recordings: List<Recording>, modifier: Modifier, onListen: (ListeningRequest) -> Unit) {
    val container = LocalContext.current.container
    val feature = container.readAloud
    if (!canListen(feature.isAvailable, recordings.isNotEmpty())) return
    val session by feature.session.collectAsStateWithLifecycle()
    val configured by feature.configured.collectAsStateWithLifecycle()
    val request = remember(details.book.url, session?.bookId, details.pausedReadAloud, configured, recordings) {
        detailsListeningRequest(
            details.book.url, session?.bookId, details.pausedReadAloud && configured,
            container.audioStorage.resumableRecording(recordings)?.downloadKey,
        )
    }
    OutlinedButton(onClick = { onListen(request) }, modifier = modifier, shape = CircleShape) {
        ButtonIcon(Icons.Outlined.Headphones)
        Text(
            stringResource(
                if (request == ListeningRequest.Start) R.string.book_details_start_listening
                else R.string.book_details_continue_listening,
            ),
            style = MaterialTheme.typography.titleSmall,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BookActions(
    details: BookDetails,
    canDownload: Boolean,
    download: DownloadProgress?,
    onOpen: (ListeningRequest?) -> Unit,
    recordings: List<Recording>,
    onDownload: () -> Unit,
    onOpenStats: () -> Unit,
    onChooseFormat: (DownloadFormat) -> Unit,
    onSetReadingChoice: (ReadingStatusChoice, Boolean) -> Unit,
) {
    val book = details.book
    val primaryModifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    val state = book.downloadState
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when {
            book.openableUrl != null -> {
                Button(
                    onClick = { onOpen(null) },
                    modifier = primaryModifier,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                ) {
                    Box(Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.align(Alignment.Center).padding(horizontal = 24.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ButtonIcon(Icons.AutoMirrored.Outlined.MenuBook)
                            Text(
                                stringResource(
                                    // A book the shelf calls started opens where it
                                    // was left, so it is not offered as a fresh
                                    // start. A finished one is, and so is one put
                                    // back on the pile by hand.
                                    if (shelfStateFor(book, details.progression, details.override) ==
                                        LibraryFilterOption.IN_PROGRESS
                                    ) {
                                        R.string.continue_reading
                                    } else {
                                        R.string.book_details_read
                                    },
                                ),
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null,
                            modifier = Modifier.align(Alignment.CenterEnd).size(20.dp),
                        )
                    }
                }
                ListenButton(details, recordings, primaryModifier, onOpen)
            }

            download != null || state == DownloadState.QUEUED || state == DownloadState.DOWNLOADING -> {
                Row(primaryModifier, verticalAlignment = Alignment.CenterVertically) {
                    val queued = download?.queued ?: (state == DownloadState.QUEUED)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            when {
                                download?.paused == true -> download.transfer.pausedLabel(LocalContext.current)
                                queued -> stringResource(R.string.state_download_queued)
                                else -> download?.transfer?.label(LocalContext.current) ?: stringResource(R.string.download_in_progress)
                            },
                            style = MaterialTheme.typography.titleSmall,
                        )
                        download?.fraction?.let { fraction ->
                            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    download?.workId?.let { PauseDownloadButton(it, download.paused) }
                }
            }

            canDownload && book.downloadHref != null -> {
                Button(onClick = onDownload, modifier = primaryModifier, shape = CircleShape) {
                    ButtonIcon(Icons.Outlined.CloudDownload)
                    Text(
                        stringResource(
                            if (state == DownloadState.FAILED) R.string.book_details_retry_download else R.string.download_book,
                        ),
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }

            !canDownload -> {
                OutlinedButton(onClick = {}, enabled = false, modifier = primaryModifier, shape = CircleShape) {
                    Text(stringResource(R.string.download_book))
                }
                Text(
                    stringResource(R.string.downloads_not_allowed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            else -> {
                OutlinedButton(onClick = {}, enabled = false, modifier = primaryModifier, shape = CircleShape) {
                    Text(stringResource(R.string.endpaper_unavailable))
                }
            }
        }
        // Kept on screen while the download runs, only greyed out, so the
        // rows do not move under the reader's thumb.
        if (book.openableUrl == null && canDownload) {
            DownloadFormatPicker(
                formats = details.formats,
                chosen = details.chosenFormat,
                enabled = download == null && state != DownloadState.QUEUED && state != DownloadState.DOWNLOADING,
                onChoose = onChooseFormat,
            )
        }
        var choosingStatus by remember(book.url) { mutableStateOf(false) }
        if (choosingStatus) {
            LiseurModalBottomSheet(
                onDismissRequest = { choosingStatus = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                ReadingStatusContent(
                    book = book,
                    progression = details.progression,
                    override = details.override,
                    onBack = { choosingStatus = false },
                    onChoose = { choice, reset ->
                        choosingStatus = false
                        onSetReadingChoice(choice, reset)
                    },
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
                )
            }
        }
        val secondaryPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.weight(1f)) {
                OutlinedButton(
                    onClick = { choosingStatus = true },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).fillMaxHeight(),
                    shape = MaterialTheme.shapes.extraLarge,
                    contentPadding = secondaryPadding,
                ) {
                    Icon(Icons.Outlined.BookmarkBorder, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(effectiveStatusLabel(details)),
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Spacer(Modifier.width(2.dp))
                    Icon(Icons.Outlined.ExpandMore, contentDescription = null, modifier = Modifier.size(16.dp))
                }
            }
            OutlinedButton(
                onClick = onOpenStats,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).fillMaxHeight(),
                shape = MaterialTheme.shapes.extraLarge,
                contentPadding = secondaryPadding,
            ) {
                Icon(Icons.Outlined.Insights, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.reading_stats),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

internal fun com.chmouel.liseur.domain.FinishedOverride.statusLabel(): Int = when (this) {
    com.chmouel.liseur.domain.FinishedOverride.NONE -> R.string.reading_status_automatic
    com.chmouel.liseur.domain.FinishedOverride.FINISHED -> R.string.state_finished
    com.chmouel.liseur.domain.FinishedOverride.UNREAD -> R.string.filter_unread
    com.chmouel.liseur.domain.FinishedOverride.WANT_TO_READ -> R.string.reading_status_want_to_read
    com.chmouel.liseur.domain.FinishedOverride.READING -> R.string.reading_status_reading
    com.chmouel.liseur.domain.FinishedOverride.PAUSED -> R.string.reading_status_paused
    com.chmouel.liseur.domain.FinishedOverride.DID_NOT_FINISH -> R.string.reading_status_did_not_finish
}

/**
 * Label shown on the reading-status control: resolves automatic tracking to
 * the book's actual shelf state while keeping Automatic selectable in the menu.
 */
internal fun effectiveStatusLabel(details: BookDetails): Int =
    effectiveStatusLabel(details.book, details.progression, details.override)

internal fun effectiveStatusLabel(book: Book, progression: Double?, override: FinishedOverride): Int =
    when {
        override == FinishedOverride.UNREAD && (progression ?: 0.0) > 0.0 -> R.string.status_not_reading
        override != FinishedOverride.NONE -> override.statusLabel()
        else -> when (shelfStateFor(book, progression, override)) {
            LibraryFilterOption.IN_PROGRESS -> R.string.reading_status_reading
            LibraryFilterOption.FINISHED -> R.string.state_finished
            else -> R.string.home_tile_to_read
        }
    }

@Composable
private fun ButtonIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(8.dp))
}

/** One line of the reading card; the card is drawn only when one exists. */
internal sealed interface StatusLine {
    data class Progress(
        val fraction: Double,
    ) : StatusLine

    data class UnreadWithPlace(
        val fraction: Double,
    ) : StatusLine

    data class TimeLeft(
        val seconds: Double,
    ) : StatusLine

    data class Finished(
        val at: Long?,
    ) : StatusLine

    data class Archived(
        val at: Long,
    ) : StatusLine

    data class Annotations(
        val count: Int,
    ) : StatusLine
}

/**
 * What the reading card says, from the same bucket the shelf files the
 * book in, so the details page cannot call a book started that the
 * series row calls unread.
 */
internal fun readingStatus(
    details: BookDetails,
    etaSeconds: Double?,
): List<StatusLine> {
    val book = details.book
    val shelf = shelfStateFor(book, details.progression, details.override)
    return listOfNotNull(
        details.progression
            ?.takeIf { shelf == LibraryFilterOption.IN_PROGRESS && it > 0 }
            ?.let { StatusLine.Progress(it) },
        details.progression
            ?.takeIf { shelf == LibraryFilterOption.UNREAD && it > 0 }
            ?.let { StatusLine.UnreadWithPlace(it) },
        // No estimate unless the book is being read: the card says the
        // place is kept, and a time left would contradict it.
        etaSeconds
            ?.takeIf { shelf == LibraryFilterOption.IN_PROGRESS }
            ?.let { StatusLine.TimeLeft(it) },
        if (book.finished || book.finishedAt != null) StatusLine.Finished(book.finishedAt) else null,
        book.archivedAt?.let { StatusLine.Archived(it) },
        details.annotations.takeIf { it > 0 }?.let { StatusLine.Annotations(it) },
    )
}

@Composable
private fun ReadingStatusCard(
    lines: List<StatusLine>,
    modifier: Modifier,
) {
    val eInk = LocalEInk.current
    val locale = currentLocale()
    val progress = lines.filterIsInstance<StatusLine.Progress>().firstOrNull()
    val timeLeft = lines.filterIsInstance<StatusLine.TimeLeft>().firstOrNull()
    val annotations = lines.filterIsInstance<StatusLine.Annotations>().firstOrNull()
    val notes = lines.filter { it !is StatusLine.Progress && it !is StatusLine.TimeLeft && it !is StatusLine.Annotations }
    DetailsPanel(modifier) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (progress != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.book_details_reading_progress),
                            modifier = Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            stringResource(
                                R.string.reading_stats_progress,
                                readingProgressPercent(progress.fraction),
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { progress.fraction.toFloat() },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                        trackColor = if (eInk) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHighest,
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                    )
                }
            }

            if (timeLeft != null || annotations != null) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (timeLeft != null) {
                        StatusMetricCell(
                            icon = Icons.Outlined.Schedule,
                            label = stringResource(R.string.reading_stats_time_left_label),
                            value =
                                stringResource(
                                    R.string.reading_stats_time_left_value,
                                    readingDuration(TimeUnit.SECONDS.toMillis(timeLeft.seconds.toLong())),
                                ),
                        )
                    }
                    if (annotations != null) {
                        StatusMetricCell(
                            icon = Icons.Outlined.BookmarkBorder,
                            label = stringResource(R.string.book_details_annotations),
                            value = String.format(locale, "%d", annotations.count),
                        )
                    }
                }
            }

            notes.forEach { line ->
                when (line) {
                    is StatusLine.UnreadWithPlace -> {
                        StatusNoteRow(
                            icon = Icons.Outlined.BookmarkBorder,
                            text =
                                stringResource(
                                    R.string.book_details_unread_with_place,
                                    readingProgressPercent(line.fraction),
                                ),
                        )
                    }

                    is StatusLine.Finished -> {
                        StatusNoteRow(
                            icon = Icons.Outlined.CheckCircle,
                            text =
                                line.at?.let { stringResource(R.string.book_details_finished_on, day(it, locale)) }
                                    ?: stringResource(R.string.state_finished),
                        )
                    }

                    is StatusLine.Archived -> {
                        StatusNoteRow(
                            icon = Icons.Outlined.Archive,
                            text = stringResource(R.string.book_details_archived_on, day(line.at, locale)),
                        )
                    }

                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun StatusMetricCell(
    icon: ImageVector,
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier.semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                value,
                style = MaterialTheme.typography.titleSmall,
            )
        }
    }
}

@Composable
private fun StatusNoteRow(
    icon: ImageVector,
    text: String,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.semantics(mergeDescendants = true) {},
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Description(
    bookUrl: String,
    text: String,
    modifier: Modifier,
) {
    var expanded by rememberSaveable(bookUrl) { mutableStateOf(false) }
    var overflows by remember(text) { mutableStateOf(false) }
    // Folded, a blank line between paragraphs could be the last line shown,
    // leaving an ellipsis alone on it.
    val folded = remember(text) { text.replace(BLANK_LINES, "\n") }
    DetailsPanel(modifier) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.book_details_synopsis),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                if (expanded) text else folded,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = if (expanded) Int.MAX_VALUE else DESCRIPTION_LINES,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow },
            )
            if (overflows || expanded) {
                TextButton(
                    onClick = { expanded = !expanded },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        stringResource(if (expanded) R.string.book_details_show_less else R.string.book_details_read_more),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        if (expanded) Icons.Outlined.ExpandLess else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

/** A Library of Congress heading reads as a tag: "Vampires -- Fiction" becomes "Vampires · Fiction". */
internal fun subjectLabel(subject: String): String =
    subject
        .split("--")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString(" · ")
        .ifEmpty { subject }

internal data class PublicationView(
    val publishers: String? = null,
    val imprints: String? = null,
    val published: String? = null,
    val pages: String? = null,
    val contributors: Map<String, List<String>> = emptyMap(),
    val identifiers: List<Identifier> = emptyList(),
) {
    val isEmpty: Boolean
        get() = this == PublicationView()
}

internal fun publicationView(meta: MetadataSnapshot, locale: Locale): PublicationView =
    PublicationView(
        publishers = meta.publishers.takeIf { it.isNotEmpty() }?.joinToString(", "),
        imprints = meta.imprints.takeIf { it.isNotEmpty() }?.joinToString(", "),
        published = meta.published?.let { publishedDate(it, locale) },
        pages = meta.pageCount?.let { String.format(locale, "%d", it) },
        contributors = meta.contributors.filter { it.role != ContributorRoles.AUTHOR }.groupBy({ it.role }, { it.name }),
        identifiers = meta.identifiers.filterNot { it.isUuid() },
    )

private val UUID_VALUE = Regex("(?i)(?:urn:uuid:)?[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")

internal fun Identifier.isUuid() = scheme == "uuid" || UUID_VALUE.matches(value)

@Composable
private fun IdentifierFields(identifiers: List<Identifier>) {
    identifiers.forEach { id ->
        val named = id.scheme in NAMED_SCHEMES
        Field(
            label = if (named) id.scheme.uppercase(Locale.ROOT) else stringResource(R.string.book_details_identifier),
            value = if (named || id.scheme.isEmpty()) id.value else "${id.scheme}:${id.value}",
            code = true,
        )
    }
}

@Composable
private fun Publication(bookUrl: String, view: PublicationView, modifier: Modifier) {
    DetailsSection(
        bookUrl, R.string.book_details_publication, Icons.AutoMirrored.Outlined.MenuBook, modifier,
        summary = listOfNotNull(view.publishers, view.published).joinToString(" · "),
    ) {
        FieldGrid(
            listOfNotNull(
                view.publishers?.let { stringResource(R.string.book_details_publisher) to it },
                view.published?.let { stringResource(R.string.book_details_published) to it },
                view.imprints?.let { stringResource(R.string.book_details_imprint) to it },
                view.pages?.let { stringResource(R.string.book_details_pages) to it },
            ),
        )
        CREDIT_LABELS.forEach { (role, label) ->
            view.contributors[role]?.let { Field(stringResource(label), it.joinToString(", ")) }
        }
        IdentifierFields(view.identifiers)
    }
}

@Composable
private fun DetailsSection(
    bookUrl: String,
    title: Int,
    icon: ImageVector,
    modifier: Modifier,
    summary: String? = null,
    content: @Composable () -> Unit,
) {
    var open by rememberSaveable(bookUrl, title) { mutableStateOf(false) }
    val stateText = stringResource(if (open) R.string.settings_section_expanded else R.string.settings_section_collapsed)
    DetailsPanel(modifier.padding(top = 10.dp)) {
        Column {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .clickable(role = Role.Button) { open = !open }
                    .semantics(mergeDescendants = true) {
                        heading()
                        stateDescription = stateText
                    }.padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, null, Modifier.size(22.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(title),
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = MaterialTheme.typography.titleLarge.fontFamily,
                    )
                    if (!open && !summary.isNullOrEmpty()) {
                        Text(
                            summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Icon(
                    if (open) Icons.Outlined.ExpandLess else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (open) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp)) { content() }
        }
    }
}

/**
 * Where this copy came from and what the file is, folded away by default:
 * a reader rarely needs a hash or identifier, but the one who does finds it here.
 */
@Composable
private fun TechnicalDetails(
    details: BookDetails,
    modifier: Modifier,
) {
    val book = details.book
    val context = LocalContext.current
    val locale = currentLocale()
    val measured = details.metadata.fileSizeBytes
    val claimed = details.claimedSize()
    val from = provenanceLabel(details)
    val format = stringResource(R.string.book_details_format_epub)
    val size = (measured ?: claimed)?.let { Formatter.formatShortFileSize(context, it) }
    DetailsSection(
        book.url, R.string.book_details_technical, Icons.Outlined.Settings, modifier,
        summary = listOfNotNull(format, size, from).joinToString(" · "),
    ) {
        val onDevice = book.openableUrl != null
        FieldGrid(
            listOfNotNull(
                stringResource(R.string.book_details_from) to from,
                stringResource(R.string.book_details_format) to format,
                measured?.let { stringResource(R.string.book_details_size) to Formatter.formatShortFileSize(context, it) },
                // What the server claims is labelled as its claim, and only drawn
                // when it adds something to what was measured here.
                claimed?.takeIf { it != measured }?.let {
                    stringResource(R.string.book_details_server_size) to Formatter.formatShortFileSize(context, it)
                },
                stringResource(R.string.book_details_added) to day(book.addedAt, locale),
                book.downloadedAt?.takeIf { onDevice }?.let {
                    stringResource(R.string.book_details_downloaded) to day(it, locale)
                },
                book.fileModifiedAt?.takeIf { onDevice && it > 0 }?.let {
                    stringResource(R.string.book_details_file_modified) to day(it, locale)
                },
            ),
        )
        IdentifierFields(details.metadata.identifiers.filter { it.isUuid() })
        details.fingerprint?.let {
            Field(stringResource(R.string.book_details_sha256), it.sha256, code = true)
            Field(stringResource(R.string.book_details_partial_md5), it.partialMd5, code = true)
        }
        details.metadata.accessibility?.let(::accessibilityView)?.takeUnless { it.isEmpty }?.let {
            HorizontalDivider(Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
            AccessibilityFields(it)
        }
    }
}

/** Short facts side by side when there is room for two, one under the other when not. */
@Composable
private fun FieldGrid(fields: List<Pair<String, String>>) {
    if (fields.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= TWO_COLUMN_GRID) 2 else 1
        Column {
            fields.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { (label, value) ->
                        Field(label, value, modifier = Modifier.weight(1f))
                    }
                    if (row.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * What the screen draws of an accessibility record, worked out once so
 * the band is shown exactly when one of these lines is.
 */
internal data class AccessibilityView(
    val conformance: List<Pair<String, String>> = emptyList(),
    val features: List<Int> = emptyList(),
    val hazards: List<Int> = emptyList(),
    val noHazards: Boolean = false,
    val modes: List<Int> = emptyList(),
    val sufficient: List<List<Int>> = emptyList(),
    val exemptions: List<Int> = emptyList(),
    val summary: String? = null,
    val certifiedBy: String? = null,
    val certifierReport: String? = null,
) {
    val isEmpty: Boolean
        get() = this == AccessibilityView()
}

internal fun accessibilityView(a11y: BookAccessibility): AccessibilityView {
    val hazards = HAZARD_LABELS.filterKeys { it in a11y.hazards }.values.toList()
    return AccessibilityView(
        conformance = a11y.conformsTo.mapNotNull(::wcagConformance).distinct(),
        features = FEATURE_LABELS.filterKeys { it in a11y.features }.values.distinct(),
        hazards = hazards,
        noHazards =
            hazards.isEmpty() &&
                (
                    "none" in a11y.hazards ||
                        a11y.hazards.containsAll(listOf("noFlashingHazard", "noMotionSimulationHazard", "noSoundHazard"))
                ),
        modes = MODE_LABELS.filterKeys { it in a11y.accessModes }.values.toList(),
        sufficient =
            a11y.accessModesSufficient
                .map { set -> set.split(',').mapNotNull { MODE_LABELS[it] } }
                .filter { it.isNotEmpty() }
                .distinct(),
        exemptions = EXEMPTION_LABELS.filterKeys { it in a11y.exemptions }.values.toList(),
        summary = a11y.summary,
        certifiedBy = a11y.certifiedBy,
        certifierReport = a11y.certifierReport,
    )
}

@Composable
private fun AccessibilityFields(view: AccessibilityView) {
    Text(
        stringResource(R.string.book_details_accessibility),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 12.dp, bottom = 2.dp).semantics { heading() },
    )
    if (view.conformance.isNotEmpty()) {
        Field(
            stringResource(R.string.book_details_a11y_conforms),
            view.conformance
                .map { (version, level) -> stringResource(R.string.book_details_a11y_wcag, version, level) }
                .joinToString("\n"),
        )
    }
    if (view.modes.isNotEmpty()) {
        Field(stringResource(R.string.book_details_a11y_modes), view.modes.map { stringResource(it) }.joinToString(", "))
    }
    if (view.sufficient.isNotEmpty()) {
        Field(
            stringResource(R.string.book_details_a11y_sufficient),
            view.sufficient.map { set -> set.map { stringResource(it) }.joinToString(" + ") }.joinToString("\n"),
        )
    }
    if (view.features.isNotEmpty()) {
        Field(stringResource(R.string.book_details_a11y_features), view.features.map { stringResource(it) }.joinToString(", "))
    }
    if (view.hazards.isNotEmpty() || view.noHazards) {
        Field(
            stringResource(R.string.book_details_a11y_hazards),
            if (view.noHazards) {
                stringResource(R.string.book_details_a11y_no_hazards)
            } else {
                view.hazards.map { stringResource(it) }.joinToString(", ")
            },
        )
    }
    if (view.exemptions.isNotEmpty()) {
        Field(
            stringResource(R.string.book_details_a11y_exemption),
            view.exemptions.map { stringResource(it) }.joinToString(", "),
        )
    }
    view.summary?.let { Field(stringResource(R.string.book_details_a11y_summary), it) }
    view.certifiedBy?.let { Field(stringResource(R.string.book_details_a11y_certified_by), it) }
    view.certifierReport?.let { Field(stringResource(R.string.book_details_a11y_certifier_report), it, code = true) }
}

/**
 * One label and its value, read out as one node. A [code] value (an id,
 * a hash) is selectable and kept left to right whatever the language
 * around it.
 */
@Composable
private fun Field(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    code: Boolean = false,
    padded: Boolean = true,
) {
    if (code) {
        val clipboard = LocalClipboard.current
        val scope = rememberCoroutineScope()
        Row(
            modifier = modifier.fillMaxWidth().padding(vertical = if (padded) 4.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .semantics(mergeDescendants = true) {},
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectionContainer {
                    Text(
                        value,
                        style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                    )
                }
            }
            IconButton(
                onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, value))) } },
            ) {
                Icon(
                    Icons.Outlined.ContentCopy,
                    contentDescription = stringResource(R.string.book_details_copy_field, label),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    } else {
        Column(
            modifier
                .fillMaxWidth()
                .padding(vertical = if (padded) 6.dp else 0.dp)
                .semantics(mergeDescendants = true) {},
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun provenanceLabel(details: BookDetails): String =
    when (val origin = details.provenance) {
        is BookProvenance.Server -> stringResource(origin.kind.labelRes())
        BookProvenance.Opds -> stringResource(R.string.book_details_from_opds)
        BookProvenance.Grimmory -> stringResource(R.string.book_details_from_grimmory)
        is BookProvenance.Folder -> details.folderName ?: stringResource(R.string.book_details_from_folder)
        BookProvenance.File -> stringResource(R.string.book_details_from_file)
    }

@Composable
private fun currentLocale(): Locale = LocalLocale.current.platformLocale

private fun day(
    millis: Long,
    locale: Locale,
): String =
    Instant
        .ofEpochMilli(millis)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()
        .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))

/** A publication date at the precision it was given: a year, a month, or a day. */
private fun publishedDate(
    iso: String,
    locale: Locale,
): String =
    when (iso.length) {
        4 -> {
            iso
        }

        7 -> {
            YearMonth.parse(iso).format(
                DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "yMMMM"), locale),
            )
        }

        else -> {
            runCatching {
                LocalDate.parse(iso).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale))
            }.getOrDefault(iso)
        }
    }

/** A language tag by its name, script and region kept; a tag that names nothing is shown as written. */
internal fun languageName(
    tag: String,
    locale: Locale,
): String {
    val parsed = Locale.forLanguageTag(tag)
    val language = parsed.language
    if (language.isEmpty() || parsed.getDisplayLanguage(locale).equals(language, ignoreCase = true)) return tag
    val name = parsed.getDisplayName(locale)
    return name.replaceFirstChar { it.titlecase(locale) }
}

/**
 * The WCAG version and level an EPUB accessibility profile claims. The
 * 2017 profile predates versioned names and meant WCAG 2.0.
 */
internal fun wcagConformance(profile: String): Pair<String, String>? {
    val fragment = profile.substringAfter('#', "")
    val match = WCAG.matchEntire(fragment) ?: return null
    val version = match.groupValues[1].ifEmpty { "2.0" }
    return version to match.groupValues[2].uppercase(Locale.ROOT)
}

private val WCAG = Regex("""wcag-(?:(\d\.\d)-)?(a{1,3})""")

private val NAMED_SCHEMES = setOf("isbn", "issn", "doi", "asin", "uuid")

private val CREDIT_LABELS =
    listOf(
        ContributorRoles.TRANSLATOR to R.string.book_details_role_translator,
        ContributorRoles.EDITOR to R.string.book_details_role_editor,
        ContributorRoles.ILLUSTRATOR to R.string.book_details_role_illustrator,
        ContributorRoles.NARRATOR to R.string.book_details_role_narrator,
        ContributorRoles.CONTRIBUTOR to R.string.book_details_role_contributor,
    )

private val WIDE_LAYOUT = 600.dp
private val MAX_CONTENT_WIDTH = 840.dp
private val TWO_COLUMN_GRID = 300.dp
private const val DESCRIPTION_LINES = 5
private val BLANK_LINES = Regex("""\n\s*\n""")

private val FEATURE_LABELS =
    linkedMapOf(
        "alternativeText" to R.string.book_details_a11y_feature_alt_text,
        "tableOfContents" to R.string.book_details_a11y_feature_toc,
        "structuralNavigation" to R.string.book_details_a11y_feature_structure,
        "printPageNumbers" to R.string.book_details_a11y_feature_page_numbers,
        "pageNavigation" to R.string.book_details_a11y_feature_page_numbers,
        "displayTransformability" to R.string.book_details_a11y_feature_display,
        "synchronizedAudioText" to R.string.book_details_a11y_feature_audio,
    )

private val MODE_LABELS =
    linkedMapOf(
        "textual" to R.string.book_details_a11y_mode_textual,
        "visual" to R.string.book_details_a11y_mode_visual,
        "auditory" to R.string.book_details_a11y_mode_auditory,
        "tactile" to R.string.book_details_a11y_mode_tactile,
    )

private val EXEMPTION_LABELS =
    linkedMapOf(
        "eaa-disproportionate-burden" to R.string.book_details_a11y_exemption_burden,
        "eaa-fundamental-alteration" to R.string.book_details_a11y_exemption_alteration,
        "eaa-microenterprise" to R.string.book_details_a11y_exemption_micro,
    )

private val HAZARD_LABELS =
    linkedMapOf(
        "flashing" to R.string.book_details_a11y_hazard_flashing,
        "motionSimulation" to R.string.book_details_a11y_hazard_motion,
        "sound" to R.string.book_details_a11y_hazard_sound,
    )
