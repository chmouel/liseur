package com.chmouel.liseur.ui.library.styles

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LocalLibrary
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chmouel.liseur.R
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.quotes.HomeQuote
import com.chmouel.liseur.domain.HomeSeriesSet
import com.chmouel.liseur.domain.HomeShelfKind
import com.chmouel.liseur.domain.HomeShelfTile
import com.chmouel.liseur.domain.SeriesShelf
import com.chmouel.liseur.domain.displayAuthor
import com.chmouel.liseur.domain.displayTitle
import com.chmouel.liseur.domain.seriesIndexLabel
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.WidthClass
import com.chmouel.liseur.ui.rememberMotionRemoved
import com.chmouel.liseur.ui.library.BookCover
import com.chmouel.liseur.ui.library.ContinueReading
import com.chmouel.liseur.ui.library.HeroDetail
import com.chmouel.liseur.ui.library.LibraryUiState
import com.chmouel.liseur.ui.theme.HomePalette
import com.chmouel.liseur.ui.theme.TileTint
import com.chmouel.liseur.ui.theme.homePalette
import com.chmouel.liseur.ui.widthClass
import com.chmouel.liseur.vocabulary.HomeSwipe
import com.chmouel.liseur.vocabulary.HomeVocabulary
import com.chmouel.liseur.vocabulary.Recall
import com.chmouel.liseur.vocabulary.SwipeDeck
import com.chmouel.liseur.vocabulary.vocabularySelectionPress
import kotlin.math.ceil
import kotlinx.coroutines.launch

/**
 * The Home tab: a short desk about the book being read and what comes
 * next, ending in a way through to the whole Library. It scrolls on its
 * own and never shows the catalogue grid, so it cannot be mistaken for
 * the Library tab.
 *
 * Everything on it comes from the whole shelf rather than from what the
 * Library's filters leave, so narrowing the Library never empties Home.
 */
@Composable
internal fun HomeLibrary(
    state: LibraryUiState,
    hero: HeroDetail?,
    listState: LazyListState,
    onBookSelected: (Book) -> Unit,
    onBookLongPress: (Book) -> Unit,
    onSeriesSelected: (SeriesShelf) -> Unit,
    onOpenShelf: (HomeShelfKind) -> Unit,
    onBrowseAll: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenRecent: () -> Unit = onBrowseAll,
    onChooseStyle: () -> Unit = {},
    onOpenBookDetails: (Book) -> Unit = onBookLongPress,
    bottomInset: Dp = 0.dp,
    quote: HomeQuote? = null,
    onOpenQuote: (HomeQuote) -> Unit = {},
    onEditQuoteNote: (HomeQuote) -> Unit = {},
    onAnotherQuote: () -> Unit = {},
    vocabulary: HomeVocabulary? = null,
    onOpenVocabulary: () -> Unit = {},
    onReviewVocabulary: () -> Unit = {},
    onRateVocabulary: suspend (HomeVocabulary, Recall) -> Boolean = { _, _ -> false },
    vocabularyMenu: @Composable (Long, Boolean, () -> Unit) -> Unit = { _, _, _ -> },
    /** The shelf's Continue listening row, drawn above everything else. */
    header: (@Composable () -> Unit)? = null,
    /** Listens to the hero's book; offered only when that book has an audiobook. */
    onListen: ((Book) -> Unit)? = null,
) {
    val desk = state.home
    val wide = widthClass() != WidthClass.COMPACT
    val current = state.continueReading
    val starter = desk.starter
    // The paused listening is read from disk after Home is laid out, and the
    // list stays anchored on the hero; without this the row lands off-screen
    // above it.
    RevealInsertedRow(listState, present = header != null)
    // The strips scroll to the screen edge; everything else keeps the gutter.
    val gutter = Modifier.padding(horizontal = 16.dp)
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp + bottomInset),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        header?.let { above ->
            item(key = "home:listening") { Box(gutter) { above() } }
        }
        item(key = "home:top") {
            val heroCard: @Composable (Modifier) -> Unit = { cardModifier ->
                when {
                    current != null -> HomeHero(
                        entry = current,
                        detail = hero?.takeIf { it.bookUrl == current.book.url },
                        onOpen = { onBookSelected(current.book) },
                        onActions = { onBookLongPress(current.book) },
                        onListen = onListen?.takeIf { desk.currentListenable }?.let { listen -> { listen(current.book) } },
                        modifier = cardModifier,
                    )

                    starter != null -> StarterHero(
                        book = starter,
                        onOpen = { onBookSelected(starter) },
                        onActions = { onBookLongPress(starter) },
                        modifier = cardModifier,
                    )
                }
            }
            val hasHero = current != null || starter != null
            if (wide && hasHero) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = gutter) {
                    heroCard(Modifier.weight(0.55f))
                    ShelfTiles(desk.tiles, onOpenShelf, onBrowseAll, onChooseStyle, Modifier.weight(0.45f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(24.dp), modifier = gutter) {
                    if (hasHero) heroCard(Modifier.fillMaxWidth())
                    ShelfTiles(desk.tiles, onOpenShelf, onBrowseAll, onChooseStyle, Modifier.fillMaxWidth())
                }
            }
        }
        if (quote != null) {
            item(key = "home:quote") {
                QuoteCard(
                    quote = quote,
                    onOpen = { onOpenQuote(quote) },
                    onEditNote = { onEditQuoteNote(quote) },
                    onAnother = onAnotherQuote,
                    onBookDetails = { onOpenBookDetails(quote.book) },
                    modifier = gutter.fillMaxWidth(),
                )
            }
        }
        if (desk.seriesSets.isNotEmpty()) {
            item(key = "home:series") {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = gutter,
                ) {
                    HomeSectionHeader(
                        text = stringResource(R.string.home_series_underway),
                        actionText = stringResource(R.string.home_see_all),
                        onAction = { onOpenShelf(HomeShelfKind.SERIES) },
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        desk.seriesSets.chunked(if (wide) 2 else 1).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                row.forEach { set ->
                                    SeriesSetCard(
                                        set = set,
                                        onClick = { onSeriesSelected(set.shelf) },
                                        onOpenBook = onBookSelected,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (row.size == 1 && wide) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
        if (desk.recentlyAdded.isNotEmpty()) {
            item(key = "home:recent") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HomeSectionHeader(
                        text = stringResource(R.string.home_recently_added),
                        actionText = stringResource(R.string.home_see_all),
                        onAction = onOpenRecent,
                        modifier = gutter,
                    )
                    val width = stripCoverWidth()
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                    ) {
                        items(desk.recentlyAdded, key = { it.id }) { book ->
                            CoverTile(
                                book = book,
                                download = state.downloads[book.url],
                                progression = state.progressions[book.url],
                                onClick = { onBookSelected(book) },
                                onLongClick = { onBookLongPress(book) },
                                title = true,
                                modifier = Modifier.width(width),
                            )
                        }
                    }
                }
            }
        }
        if (vocabulary != null) {
            item(key = "home:vocabulary") {
                val still = LocalEInk.current || rememberMotionRemoved()
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = gutter.then(
                        if (still) Modifier else Modifier.animateItem(),
                    ),
                ) {
                    HomeSectionHeader(
                        text = stringResource(R.string.home_vocabulary_title),
                        actionText = stringResource(R.string.home_see_all),
                        onAction = onOpenVocabulary,
                    )
                    key(vocabulary.id, vocabulary.repetitions) {
                        VocabularyCard(
                            word = vocabulary,
                            onReview = onReviewVocabulary,
                            onRate = onRateVocabulary,
                            menu = vocabularyMenu,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        if (desk.shelfSize > 0) {
            item(key = "home:browse") {
                Box(gutter.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    OutlinedButton(onClick = onBrowseAll) {
                        Text(pluralStringResource(R.plurals.home_browse_all, desk.shelfSize, desk.shelfSize))
                    }
                }
            }
        }
    }
}

@Composable
private fun stripCoverWidth(): Dp = when (widthClass()) {
    WidthClass.COMPACT -> 96.dp
    WidthClass.MEDIUM -> 112.dp
    WidthClass.EXPANDED -> 128.dp
}

/**
 * A card on the desk. On e-ink it is an outline on the page instead of a
 * tinted block, which the panel would dither into grey noise.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeskCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    onLongClickLabel: String? = null,
    shape: Shape = RoundedCornerShape(16.dp),
    color: Color? = null,
    borderColor: Color? = null,
    content: @Composable () -> Unit,
) {
    val eInk = LocalEInk.current
    val palette = homePalette()
    val haptics = LocalHapticFeedback.current
    Surface(
        shape = shape,
        color = when {
            eInk -> Color.Transparent
            color != null -> color
            else -> palette?.card ?: MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = when {
            eInk -> BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            palette != null -> BorderStroke(1.dp, borderColor ?: palette.cardBorder)
            else -> null
        },
        shadowElevation = if (palette != null) 2.dp else 0.dp,
        modifier = modifier
            .clip(shape)
            .combinedClickable(
                onClick = onClick,
                onClickLabel = onClickLabel,
                onLongClick = onLongClick?.let { long ->
                    {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        long()
                    }
                },
                onLongClickLabel = onLongClick?.let { onLongClickLabel ?: stringResource(R.string.book_actions) },
                hapticFeedbackEnabled = false,
            ),
    ) {
        content()
    }
}

/** A line from a book already read; opening it goes to the passage. */
@Composable
private fun QuoteCard(
    quote: HomeQuote,
    onOpen: () -> Unit,
    onEditNote: () -> Unit,
    onAnother: () -> Unit,
    onBookDetails: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val eInk = LocalEInk.current
    val palette = homePalette()
    val accent = palette?.onPill ?: MaterialTheme.colorScheme.primary
    var menuOpen by remember { mutableStateOf(false) }
    Box(modifier) {
        DeskCard(
            onClick = onOpen,
            onLongClick = { menuOpen = true },
            onClickLabel = stringResource(R.string.home_quote_open),
            onLongClickLabel = stringResource(R.string.home_quote_actions),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(),
            borderColor = palette?.reading?.content?.copy(alpha = 0.28f),
        ) {
            Box {
                palette?.let { QuoteBackdrop(quote.book, it, Modifier.matchParentSize()) }
                Column(Modifier.padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 14.dp)) {
                    Text(
                        text = stringResource(
                            if (quote.highlight) R.string.home_quote_highlight else R.string.home_quote_title,
                        ).uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.8.sp,
                        color = if (eInk) MaterialTheme.colorScheme.onSurfaceVariant else accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = quote.text.trimQuoteMarks(),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = 20.sp,
                            lineHeight = 29.sp,
                            fontWeight = FontWeight.Normal,
                        ),
                        fontStyle = FontStyle.Italic,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    quote.note?.takeIf(String::isNotBlank)?.let { note ->
                        Row(
                            modifier = Modifier
                                .padding(top = 10.dp, end = 4.dp)
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min),
                        ) {
                            Spacer(
                                Modifier
                                    .padding(vertical = 2.dp)
                                    .width(2.dp)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(1.dp))
                                    .background(
                                        if (eInk) {
                                            MaterialTheme.colorScheme.outline
                                        } else {
                                            accent.copy(alpha = 0.55f)
                                        },
                                    ),
                            )
                            Text(
                                text = note,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    lineHeight = 20.sp,
                                ),
                                color = if (eInk) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.84f)
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 10.dp),
                            )
                        }
                    }
                    val subtitle = listOfNotNull(quote.book.displayAuthor, quote.chapter).joinToString(" · ")
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 16.dp).fillMaxWidth(),
                    ) {
                        BookCover(
                            book = quote.book,
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier
                                .width(30.dp)
                                .height(45.dp)
                                .then(if (eInk) Modifier else Modifier.shadow(2.dp, RoundedCornerShape(4.dp))),
                        )
                        Column(
                            Modifier
                                .padding(start = 12.dp)
                                .weight(1f),
                        ) {
                            Text(
                                text = quote.book.displayTitle,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (subtitle.isNotEmpty()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                        Surface(
                            shape = CircleShape,
                            color = palette?.card?.copy(alpha = 0.7f) ?: Color.Transparent,
                            border = BorderStroke(1.dp, palette?.cardBorder ?: MaterialTheme.colorScheme.outline),
                            modifier = Modifier.padding(start = 12.dp).size(38.dp),
                        ) {
                            IconButton(onClick = onAnother) {
                                Icon(
                                    Icons.Outlined.Shuffle,
                                    contentDescription = stringResource(R.string.home_quote_another),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        HomeQuoteMenu(
            quote = quote,
            expanded = menuOpen,
            onDismiss = { menuOpen = false },
            onOpenPassage = onOpen,
            onEditNote = onEditNote,
            onAnotherQuote = onAnother,
            onBookDetails = onBookDetails,
        )
    }
}

/**
 * A word due for review, drawn as the top card of a small deck so it does
 * not read as another quote. The meaning stays hidden until the card is
 * tapped; once shown, the word can be swiped left for Again or right for
 * Good, rated with the buttons, or reviewed with the rest by tapping again.
 */
@Composable
private fun VocabularyCard(
    word: HomeVocabulary,
    onReview: () -> Unit,
    onRate: suspend (HomeVocabulary, Recall) -> Boolean,
    menu: @Composable (Long, Boolean, () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    val eInk = LocalEInk.current
    val palette = homePalette()
    val tint = palette?.series
    val shape = RoundedCornerShape(18.dp)
    val ink = tint?.content ?: MaterialTheme.colorScheme.onSurface
    val scope = rememberCoroutineScope()
    var revealed by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var rating by remember { mutableStateOf(false) }
    var flying by remember { mutableStateOf(false) }
    suspend fun rate(recall: Recall): Boolean {
        if (rating) return false
        rating = true
        return try {
            onRate(word, recall)
        } finally {
            rating = false
        }
    }
    SwipeDeck(
        depth = (word.dueCount - 1).coerceIn(0, 2),
        layers = tint?.let { it.glow to it.glow.copy(alpha = 0.55f) },
        shape = shape,
        enabled = revealed && !rating && !menuOpen,
        thresholds = HomeSwipe,
        streak = word.streak,
        onSwipe = ::rate,
        onFlight = { flying = it },
        modifier = modifier,
    ) { swipes, actions ->
        Box {
            DeskCard(
                onClick = { if (revealed) onReview() else revealed = true },
                onLongClick = { if (!rating && !flying) menuOpen = true },
                onLongClickLabel = stringResource(R.string.vocabulary_word_actions),
                onClickLabel = stringResource(if (revealed) R.string.home_vocabulary_review else R.string.vocabulary_reveal),
                shape = shape,
                color = tint?.container,
                borderColor = tint?.glow,
                modifier = actions.fillMaxWidth(),
            ) {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Pill(text = word.language.substringBefore('-').uppercase())
                        word.bookTitle?.let { title ->
                            Text(
                                text = stringResource(R.string.home_vocabulary_from, title),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 8.dp).weight(1f),
                            )
                        }
                    }
                    Text(
                        text = word.word,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (eInk) MaterialTheme.colorScheme.onSurface else ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    word.sentence?.let { sentence ->
                        Text(
                            text = sentence,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    if (revealed) {
                        SelectionContainer(Modifier.vocabularySelectionPress()) {
                            Text(
                                text = word.definition ?: stringResource(R.string.vocabulary_no_definition),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 10.dp),
                            )
                        }
                        if (swipes) {
                            Text(
                                text = stringResource(R.string.vocabulary_swipe_hint),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                    val accent = ButtonDefaults.textButtonColors(
                        contentColor = if (eInk) MaterialTheme.colorScheme.onSurface else ink,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 14.dp).fillMaxWidth(),
                    ) {
                        if (revealed) {
                            TextButton(onClick = { scope.launch { rate(Recall.AGAIN) } }, enabled = !rating && !flying, colors = accent) {
                                Icon(Icons.Outlined.ChevronLeft, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(stringResource(R.string.vocabulary_again))
                            }
                            TextButton(onClick = { scope.launch { rate(Recall.GOOD) } }, enabled = !rating && !flying, colors = accent) {
                                Text(stringResource(R.string.vocabulary_good))
                                Icon(Icons.Outlined.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        }
                        Button(
                            onClick = onReview,
                            colors = if (tint != null) {
                                ButtonDefaults.buttonColors(containerColor = tint.content, contentColor = tint.container)
                            } else {
                                ButtonDefaults.buttonColors()
                            },
                        ) {
                            Icon(Icons.Outlined.School, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(
                                text = stringResource(R.string.vocabulary_review_due, word.dueCount),
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                        if (!revealed) {
                            TextButton(onClick = { revealed = true }, colors = accent) {
                                Text(stringResource(R.string.vocabulary_reveal))
                            }
                        }
                    }
                }
            }
            menu(word.id, menuOpen) { menuOpen = false }
        }
    }
}

private val QUOTE_PAIRS = listOf(
    '"' to '"', '“' to '”', '„' to '“', '„' to '”', '‟' to '”', '«' to '»', '»' to '«',
    '‹' to '›', '›' to '‹', '「' to '」', '『' to '』',
)
private val QUOTE_SPACES = charArrayOf(' ', '\u00A0', '\u202F')

/**
 * Strips book quotation marks that enclose the whole passage. A mark at only
 * one end, or one pair around part of it (`She called it “home”`), is
 * punctuation and stays.
 */
internal fun String.trimQuoteMarks(): String {
    val text = trim().trim(*QUOTE_SPACES)
    if (text.length < 2) return text
    val first = text.first()
    val last = text.last()
    if (QUOTE_PAIRS.none { it.first == first && it.second == last }) return text
    val inner = text.substring(1, text.length - 1)
    // “a” and “b”: the edge marks belong to two separate quotes.
    if (inner.contains(last) || inner.contains(first)) return text
    return inner.trim(*QUOTE_SPACES)
}

@Composable
private fun QuoteBackdrop(book: Book, palette: HomePalette, modifier: Modifier = Modifier) {
    Box(modifier) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BookCover(
                book = book,
                shape = RoundedCornerShape(0.dp),
                modifier = Modifier.matchParentSize().blur(44.dp).alpha(0.32f),
            )
        }
        Box(
            Modifier.matchParentSize().background(
                Brush.horizontalGradient(
                    0f to palette.card.copy(alpha = 0.94f),
                    0.55f to palette.card.copy(alpha = 0.82f),
                    1f to palette.heroWash.copy(alpha = 0.45f),
                ),
            ),
        )
    }
}

/** A small label on a cover or a card; solid with a border on e-ink so it stays legible. */
@Composable
private fun Pill(text: String, modifier: Modifier = Modifier) {
    val eInk = LocalEInk.current
    val palette = homePalette()
    Surface(
        shape = CircleShape,
        color = when {
            eInk -> MaterialTheme.colorScheme.surface
            palette != null -> palette.pill
            else -> MaterialTheme.colorScheme.secondaryContainer
        },
        contentColor = when {
            eInk -> MaterialTheme.colorScheme.onSurface
            palette != null -> palette.onPill
            else -> MaterialTheme.colorScheme.onSecondaryContainer
        },
        border = if (eInk) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
        modifier = modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun timeLeftText(ms: Long): String {
    val minutes = (ms / 60_000L).toInt().coerceAtLeast(1)
    return if (minutes < 60) {
        stringResource(R.string.home_time_left_minutes, minutes)
    } else {
        stringResource(R.string.home_time_left_hours, minutes / 60, minutes % 60)
    }
}

/** The book being read, as the first and largest thing on the screen. */
@Composable
private fun HomeHero(
    entry: ContinueReading,
    detail: HeroDetail?,
    onOpen: () -> Unit,
    onActions: () -> Unit,
    onListen: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val progression = entry.progression
    val pages = entry.book.remotePageCount?.takeIf { it > 0 }
    val facts = listOfNotNull(
        if (pages != null && progression != null) {
            val page = ceil(progression * pages).toInt().coerceIn(1, pages)
            stringResource(R.string.home_page_of, page, pages)
        } else {
            null
        },
        detail?.timeLeftMs?.let { timeLeftText(it) },
    )
    HeroCard(
        book = entry.book,
        label = stringResource(R.string.continue_reading),
        chapter = detail?.chapter,
        progression = progression,
        facts = facts.joinToString(" · "),
        action = stringResource(R.string.home_continue),
        onOpen = onOpen,
        onActions = onActions,
        onListen = onListen,
        modifier = modifier,
    )
}

/** In the hero's place when nothing is under way: the first unread book, to begin. */
@Composable
private fun StarterHero(
    book: Book,
    onOpen: () -> Unit,
    onActions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HeroCard(
        book = book,
        label = stringResource(R.string.home_start_reading),
        chapter = null,
        progression = null,
        facts = "",
        action = stringResource(R.string.home_start_reading),
        onOpen = onOpen,
        onActions = onActions,
        modifier = modifier,
    )
}

@Composable
private fun HeroCard(
    book: Book,
    label: String,
    chapter: String?,
    progression: Double?,
    facts: String,
    action: String,
    onOpen: () -> Unit,
    onActions: () -> Unit,
    modifier: Modifier = Modifier,
    onListen: (() -> Unit)? = null,
) {
    val eInk = LocalEInk.current
    val palette = homePalette()
    val wide = widthClass() != WidthClass.COMPACT
    DeskCard(
        onClick = onOpen,
        onLongClick = onActions,
        onClickLabel = stringResource(R.string.read_book),
        shape = RoundedCornerShape(24.dp),
        modifier = modifier,
    ) {
        Box {
            palette?.let { HeroBackdrop(book, it, Modifier.matchParentSize()) }
            Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = label.uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.8.sp,
                        color = palette?.onPill ?: MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    chapter?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    Text(
                        text = book.displayTitle,
                        style = if (wide) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    book.displayAuthor?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    progression?.let { fraction ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 14.dp),
                        ) {
                            LinearProgressIndicator(
                                progress = { fraction.toFloat() },
                                strokeCap = StrokeCap.Round,
                                drawStopIndicator = {},
                                color = palette?.progress ?: MaterialTheme.colorScheme.primary,
                                trackColor = palette?.track ?: MaterialTheme.colorScheme.surfaceVariant,
                                gapSize = 0.dp,
                                modifier = Modifier.weight(1f).height(6.dp),
                            )
                            Text(
                                text = "${(fraction * 100).toInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 10.dp),
                            )
                        }
                    }
                    if (facts.isNotEmpty()) {
                        Text(
                            text = facts,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    // A phone at 360dp leaves the text column about 160dp:
                    // too little for the icon, the label and the actions button.
                    BoxWithConstraints(Modifier.padding(top = 16.dp)) {
                    val roomy = maxWidth >= 200.dp
                    val lineWidth = maxWidth
                    val plain = eInk || palette == null
                    val padding = when {
                        !plain -> PaddingValues(horizontal = if (roomy) 20.dp else 16.dp, vertical = 12.dp)
                        roomy -> ButtonDefaults.ButtonWithIconContentPadding
                        else -> ButtonDefaults.TextButtonContentPadding
                    }
                    val readIcon = Icons.AutoMirrored.Outlined.MenuBook.takeIf { roomy }
                    val continueButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                        if (plain) {
                            FilledTonalButton(onClick = onOpen, contentPadding = padding, modifier = buttonModifier) {
                                HeroActionLabel(action, readIcon)
                            }
                        } else {
                            Button(
                                onClick = onOpen,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.accent,
                                    contentColor = palette.onAccent,
                                ),
                                contentPadding = padding,
                                modifier = buttonModifier,
                            ) { HeroActionLabel(action, readIcon) }
                        }
                    }
                    val actionsButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                        Surface(
                            shape = CircleShape,
                            color = palette?.card ?: Color.Transparent,
                            border = BorderStroke(1.dp, palette?.cardBorder ?: MaterialTheme.colorScheme.outline),
                            modifier = buttonModifier.size(44.dp),
                        ) {
                            IconButton(onClick = onActions) {
                                Icon(
                                    Icons.Outlined.MoreHoriz,
                                    contentDescription = stringResource(R.string.book_actions),
                                )
                            }
                        }
                    }
                    if (onListen == null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // Measured after the actions button, so a long
                            // label gives way rather than pushing it out.
                            continueButton(Modifier.weight(1f, fill = false))
                            actionsButton(Modifier.padding(start = 12.dp))
                        }
                    } else {
                        // Three buttons do not fit the phone's column on one
                        // line: Listen wraps beside the actions button.
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            continueButton(Modifier.widthIn(max = lineWidth))
                            OutlinedButton(
                                onClick = onListen,
                                contentPadding = padding,
                                colors = if (plain) {
                                    ButtonDefaults.outlinedButtonColors()
                                } else {
                                    ButtonDefaults.outlinedButtonColors(
                                        containerColor = palette.card,
                                        contentColor = MaterialTheme.colorScheme.onSurface,
                                    )
                                },
                                border = BorderStroke(1.dp, palette?.cardBorder ?: MaterialTheme.colorScheme.outline),
                                modifier = Modifier.widthIn(max = lineWidth),
                            ) {
                                HeroActionLabel(stringResource(R.string.home_listen), Icons.Outlined.Headphones.takeIf { roomy })
                            }
                            actionsButton(Modifier)
                        }
                    }
                    }
                }
                BookCover(
                    book = book,
                    modifier = Modifier
                        .padding(start = 16.dp)
                        .width(if (wide) 132.dp else 112.dp)
                        .height(if (wide) 198.dp else 168.dp)
                        .then(if (eInk) Modifier else Modifier.shadow(12.dp, RoundedCornerShape(10.dp))),
                )
            }
        }
    }
}

@Composable
private fun HeroActionLabel(action: String, icon: ImageVector?) {
    if (icon != null) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.padding(end = 8.dp),
        )
    }
    Text(action, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
}

/**
 * The cover, blurred and washed out behind the hero's text. Blur only
 * exists from Android 12; before that the card gets the palette's wash
 * instead of a cover drawn sharp under the title.
 */
@Composable
private fun HeroBackdrop(book: Book, palette: HomePalette, modifier: Modifier = Modifier) {
    Box(modifier) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BookCover(
                book = book,
                shape = RoundedCornerShape(0.dp),
                modifier = Modifier.matchParentSize().blur(40.dp).alpha(0.55f),
            )
        }
        Box(
            Modifier.matchParentSize().background(
                Brush.horizontalGradient(
                    0f to palette.card.copy(alpha = 0.92f),
                    0.55f to palette.card.copy(alpha = 0.7f),
                    1f to palette.heroWash.copy(alpha = 0.35f),
                ),
            ),
        )
    }
}

private val HomeShelfKind.label: Int
    get() = when (this) {
        HomeShelfKind.READING -> R.string.home_tile_reading
        HomeShelfKind.TO_READ -> R.string.home_tile_to_read
        HomeShelfKind.AUDIOBOOKS -> R.string.home_tile_audiobooks
        HomeShelfKind.SERIES -> R.string.home_tile_series
        HomeShelfKind.FINISHED -> R.string.home_tile_finished
        HomeShelfKind.ALL -> R.string.home_tile_all
    }

private val HomeShelfKind.note: Int
    get() = when (this) {
        HomeShelfKind.READING -> R.plurals.home_note_almost_done
        HomeShelfKind.TO_READ -> R.plurals.home_note_added_lately
        HomeShelfKind.AUDIOBOOKS -> R.plurals.home_note_audio_downloaded
        HomeShelfKind.SERIES -> R.plurals.home_note_series_underway
        HomeShelfKind.FINISHED -> R.plurals.home_note_this_month
        HomeShelfKind.ALL -> R.plurals.home_note_added_lately
    }

internal val HomeShelfKind.icon: ImageVector
    get() = when (this) {
        HomeShelfKind.READING -> Icons.Outlined.AutoStories
        HomeShelfKind.TO_READ -> Icons.Outlined.BookmarkBorder
        HomeShelfKind.AUDIOBOOKS -> Icons.Outlined.Headphones
        HomeShelfKind.SERIES -> Icons.Outlined.Layers
        HomeShelfKind.FINISHED -> Icons.Outlined.TaskAlt
        HomeShelfKind.ALL -> Icons.Outlined.LocalLibrary
    }

private fun HomePalette.tint(kind: HomeShelfKind): TileTint = when (kind) {
    HomeShelfKind.READING -> reading
    HomeShelfKind.TO_READ -> toRead
    // Only ever shown in the Series tile's place, so it borrows its colours.
    HomeShelfKind.SERIES, HomeShelfKind.ALL, HomeShelfKind.AUDIOBOOKS -> series
    HomeShelfKind.FINISHED -> finished
}

/** The four ways into the Library, two by two, and a way to all of it. */
@Composable
private fun ShelfTiles(
    tiles: List<HomeShelfTile>,
    onOpenShelf: (HomeShelfKind) -> Unit,
    onSeeAll: () -> Unit,
    onChooseStyle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HomeSectionHeader(
            text = stringResource(R.string.home_your_shelves),
            actionText = stringResource(R.string.home_see_all),
            onAction = onSeeAll,
        )
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            tiles.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { tile ->
                        ShelfTile(
                            tile = tile,
                            onClick = { onOpenShelf(tile.kind) },
                            onChooseStyle = onChooseStyle,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun HomeSectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val eInk = LocalEInk.current
    val palette = homePalette()
    val actionColor = when {
        eInk -> MaterialTheme.colorScheme.onSurface
        palette != null -> palette.onPill
        else -> MaterialTheme.colorScheme.primary
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onAction != null) {
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClick = onAction)
                } else {
                    Modifier
                },
            )
            .padding(vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleLarge.copy(
                fontSize = 20.sp,
                lineHeight = 25.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
        if (actionText != null && onAction != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 4.dp),
            ) {
                Text(
                    text = actionText,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = actionColor,
                    maxLines = 1,
                )
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowForward,
                    contentDescription = null,
                    tint = actionColor,
                    modifier = Modifier.padding(start = 4.dp).size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun ShelfTile(
    tile: HomeShelfTile,
    onClick: () -> Unit,
    onChooseStyle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val note = tile.note.takeIf { it > 0 }?.let { pluralStringResource(tile.kind.note, it, it) }
    val tint = homePalette()?.tint(tile.kind)
    val accent = tint?.content ?: MaterialTheme.colorScheme.primary
    var menuOpen by remember { mutableStateOf(false) }
    Box(modifier) {
        DeskCard(
            onClick = onClick,
            onLongClick = { menuOpen = true },
            onClickLabel = stringResource(R.string.home_shelf_open),
            onLongClickLabel = stringResource(R.string.home_shelf_actions),
            color = tint?.container,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier
                    .then(
                        if (tint == null) {
                            Modifier
                        } else {
                            // A lighter sweep from the top corner, as if the tile caught the light.
                            Modifier.background(
                                Brush.linearGradient(
                                    0f to tint.container,
                                    0.55f to tint.container,
                                    1f to tint.glow,
                                    start = Offset(0f, Float.POSITIVE_INFINITY),
                                    end = Offset(Float.POSITIVE_INFINITY, 0f),
                                ),
                            )
                        },
                    )
                    .padding(16.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = tile.kind.icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(30.dp),
                    )
                    if (tile.kind == HomeShelfKind.AUDIOBOOKS) {
                        Spacer(Modifier.weight(1f))
                        Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                            tile.covers.asReversed().forEach { book ->
                                BookCover(book, Modifier.size(21.dp, 30.dp), RoundedCornerShape(3.dp))
                            }
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.Bottom,
                    modifier = Modifier.padding(top = 14.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(tile.kind.label),
                            style = MaterialTheme.typography.titleMedium,
                            autoSize = TextAutoSize.StepBased(
                                minFontSize = 12.sp,
                                maxFontSize = MaterialTheme.typography.titleMedium.fontSize,
                            ),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // Kept as a line even when empty, so the tiles of a row line up.
                        Text(
                            text = note.orEmpty(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = tile.count.toString(),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }
        HomeShelfTileMenu(
            tile = tile,
            expanded = menuOpen,
            onDismiss = { menuOpen = false },
            onOpenShelf = onClick,
            onChooseStyle = onChooseStyle,
        )
    }
}

/** A series under way: where the next volume is, and one bar segment per volume. */
@Composable
private fun SeriesSetCard(
    set: HomeSeriesSet,
    onClick: () -> Unit,
    onOpenBook: (Book) -> Unit,
    modifier: Modifier = Modifier,
) {
    val eInk = LocalEInk.current
    val total = set.shelf.volumes.size
    var menuOpen by remember { mutableStateOf(false) }
    Box(modifier) {
        DeskCard(
            onClick = onClick,
            onLongClick = { menuOpen = true },
            onClickLabel = stringResource(R.string.series_open),
            onLongClickLabel = stringResource(R.string.series_actions),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                BookCover(
                    book = set.next?.book ?: set.shelf.cover,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .width(64.dp)
                        .height(96.dp)
                        .then(if (eInk) Modifier else Modifier.shadow(4.dp, RoundedCornerShape(6.dp))),
                )
                Column(
                    Modifier
                        .padding(start = 16.dp)
                        .weight(1f),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = set.shelf.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Pill(
                            text = stringResource(R.string.home_series_read, set.read, total),
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                    set.next?.let { next ->
                        val number = seriesIndexLabel(next.index)
                        val name = if (number != null) "#$number ${next.book.displayTitle}" else next.book.displayTitle
                        Text(
                            text = stringResource(R.string.home_series_next, name),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    VolumeBar(set.volumeProgress, Modifier.padding(top = 12.dp))
                }
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = homePalette()?.onPill ?: MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        HomeSeriesMenu(
            set = set,
            expanded = menuOpen,
            onDismiss = { menuOpen = false },
            onOpenSeries = onClick,
            onOpenBook = onOpenBook,
        )
    }
}

private const val MAX_VOLUME_SEGMENTS = 12

/** One segment per volume, filled as far as that volume has been read. */
@Composable
private fun VolumeBar(progress: List<Float>, modifier: Modifier = Modifier) {
    val eInk = LocalEInk.current
    val palette = homePalette()
    val shape = RoundedCornerShape(3.dp)
    val fill = palette?.progress ?: MaterialTheme.colorScheme.primary
    val segment = if (eInk) {
        Modifier.border(1.dp, MaterialTheme.colorScheme.outline, shape)
    } else {
        Modifier.background(palette?.track ?: MaterialTheme.colorScheme.surfaceVariant)
    }
    val read = progress.count { it >= 1f }
    // Past a dozen volumes the segments would shrink to slivers, so the
    // series reads as one bar instead.
    val segments = if (progress.size > MAX_VOLUME_SEGMENTS) listOf(progress.sum() / progress.size) else progress
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp)
            .semantics { stateDescription = "$read/${progress.size}" },
    ) {
        segments.forEach { done ->
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(shape)
                    .then(segment),
            ) {
                if (done > 0f) {
                    Box(
                        Modifier
                            .fillMaxWidth(done)
                            .fillMaxHeight()
                            .background(fill),
                    )
                }
            }
        }
    }
}
