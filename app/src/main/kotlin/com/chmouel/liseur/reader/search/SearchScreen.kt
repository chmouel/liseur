package com.chmouel.liseur.reader.search

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.chmouel.liseur.ui.BusyBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.reader.ReaderViewModel.SearchState
import com.chmouel.liseur.reader.chrome.predictiveBackLayer
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.windowWidth
import com.chmouel.liseur.ui.withoutBottom
import kotlinx.coroutines.CancellationException
import org.readium.r2.shared.publication.Locator

/**
 * Searching inside the book.
 *
 * Hits are shown with the sentence they sit in and the searched words
 * picked out in bold, because a bare list of chapter names is no help in
 * deciding which of forty matches is the one you meant. Results appear as
 * the search works through the book rather than all at once at the end.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    state: SearchState,
    theme: ReaderTheme,
    initialQuery: String,
    onSearch: (String) -> Unit,
    onHitSelected: (Locator) -> Unit,
    onClose: () -> Unit,
    onCodex: ((String) -> Unit)? = null,
    sidePane: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var query by remember { mutableStateOf(initialQuery) }
    val currentState = state.forQuery(query)
    val focus = remember { FocusRequester() }
    val eInk = LocalEInk.current
    var backProgress by remember { mutableFloatStateOf(0f) }
    var backEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

    PredictiveBackHandler { progress ->
        try {
            progress.collect { event ->
                backProgress = event.progress
                backEdge = event.swipeEdge
            }
            onClose()
        } catch (_: CancellationException) {
            backProgress = 0f
        }
    }

    LaunchedEffect(Unit) {
        if (initialQuery.isBlank()) focus.requestFocus() else onSearch(initialQuery)
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .predictiveBackLayer(
                progress = { backProgress },
                swipeEdge = { backEdge },
                eInk = eInk,
            ),
        containerColor = theme.background,
        // safeDrawing, not systemBars: the field takes focus the moment the
        // screen opens, so the keyboard is up before the first hit lands and
        // the last results would sit under it. It also keeps the query and
        // the hit text clear of a display cutout in landscape.
        contentWindowInsets = if (sidePane) {
            WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End)
        } else {
            WindowInsets.safeDrawing
        },
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        TextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focus),
                            placeholder = { Text(stringResource(R.string.search_hint)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { onSearch(query) }),
                            trailingIcon = {
                                IconButton(onClick = { onSearch(query) }, enabled = query.isNotBlank()) {
                                    Icon(
                                        Icons.Outlined.Search,
                                        contentDescription = stringResource(R.string.reader_search),
                                        tint = theme.chromeForeground,
                                    )
                                }
                            },
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                focusedTextColor = theme.chromeForeground,
                                unfocusedTextColor = theme.chromeForeground,
                            ),
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onClose) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.close),
                            )
                        }
                    },
                    actions = {
                        if (onCodex != null) {
                            CodexPill(theme = theme, onClick = { onCodex(query) })
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = theme.background,
                        navigationIconContentColor = theme.chromeForeground,
                    ),
                )
                if (currentState is SearchState.Running) {
                    BusyBar(Modifier.fillMaxWidth())
                }
            }
        },
    ) { padding ->
        val hits = currentState.hits()
        // The hit list takes the bottom inset, keyboard included, as its own
        // content padding so hits scroll on under it; the centred messages
        // keep clear of it as before.
        val bottomInset = padding.calculateBottomPadding()
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding.withoutBottom())
                .consumeWindowInsets(padding),
        ) {
            // A search hit is a sentence with its surroundings, and it
            // reads no better for being stretched across a tablet.
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = contentWidthCap(windowWidth()))
                    .fillMaxSize(),
            ) {
                when {
                    hits.isNotEmpty() -> HitList(
                        hits = hits,
                        capped = (currentState as? SearchState.Done)?.truncated == true,
                        theme = theme,
                        onHitSelected = onHitSelected,
                        bottomInset = bottomInset,
                    )

                    currentState is SearchState.Done ->
                        Message(theme, stringResource(R.string.search_no_results, currentState.query), bottomInset)

                    currentState is SearchState.Failure ->
                        Message(theme, stringResource(R.string.search_failed), bottomInset)

                    currentState is SearchState.Running -> Unit

                    else -> Message(theme, stringResource(R.string.search_prompt), bottomInset)
                }
            }
        }
    }
}

@Composable
private fun CodexPill(theme: ReaderTheme, onClick: () -> Unit) {
    val eInk = LocalEInk.current
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = when {
            eInk -> Color.Transparent
            theme is ReaderTheme.Custom -> MaterialTheme.colorScheme.surfaceContainer
            else -> theme.chromeForeground.copy(alpha = 0.08f)
        },
        contentColor = theme.chromeForeground,
        border = BorderStroke(1.dp, theme.chromeForeground.copy(alpha = if (eInk) 0.5f else 0.2f)),
        modifier = Modifier
            .padding(end = 12.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Hub,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(R.string.codex_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun HitList(
    hits: List<Locator>,
    capped: Boolean,
    theme: ReaderTheme,
    onHitSelected: (Locator) -> Unit,
    bottomInset: Dp,
) {
    Column {
        Text(
            // A common word in a long book can out-run the limit, and a
            // list that simply stops is indistinguishable from one that
            // finished, so a capped count says so rather than lying.
            text = if (capped) {
                stringResource(R.string.search_result_count_capped, hits.size)
            } else {
                pluralStringResource(R.plurals.search_result_count, hits.size, hits.size)
            },
            style = MaterialTheme.typography.labelMedium,
            color = theme.faded(0.6f),
            modifier = Modifier.padding(start = 20.dp, top = 4.dp, bottom = 4.dp),
        )
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp + bottomInset)) {
            items(hits, key = { it.hitKey() }) { hit ->
                SearchHitRow(hit, theme) { onHitSelected(hit) }
                HorizontalDivider(color = theme.chromeForeground.copy(alpha = 0.08f))
            }
        }
    }
}

@Composable
private fun SearchHitRow(hit: Locator, theme: ReaderTheme, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        hit.title?.takeIf { it.isNotBlank() }?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = theme.faded(0.6f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = buildAnnotatedString {
                append(hit.text.before.orEmpty().tail(BEFORE_CHARS))
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append(hit.text.highlight.orEmpty())
                }
                append(hit.text.after.orEmpty().head(AFTER_CHARS))
            },
            style = MaterialTheme.typography.bodyMedium,
            color = theme.chromeForeground,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Message(theme: ReaderTheme, text: String, bottomInset: Dp) {
    Box(Modifier.fillMaxSize().padding(bottom = bottomInset), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = theme.faded(0.7f),
            modifier = Modifier.padding(horizontal = 32.dp),
        )
    }
}

/**
 * Readium hands back a generous slab of context on both sides. Left whole
 * it pushes the match itself off the bottom of a three-line snippet, which
 * defeats the point, so each side is cut back to roughly a line.
 */
private const val BEFORE_CHARS = 40
private const val AFTER_CHARS = 90

private fun String.tail(max: Int): String {
    val text = trimEnd('\n').replace('\n', ' ')
    if (text.length <= max) return text.trimStart()
    return "\u2026" + text.takeLast(max).substringAfter(' ', text.takeLast(max))
}

private fun String.head(max: Int): String {
    val text = trimStart('\n').replace('\n', ' ')
    if (text.length <= max) return text.trimEnd()
    return text.take(max).substringBeforeLast(' ') + "\u2026"
}

private fun Locator.hitKey(): String =
    "$href|${locations.progression}|${locations.position}|${text.highlight}|${text.before?.length}"

private fun SearchState.hits(): List<Locator> = when (this) {
    is SearchState.Running -> hits
    is SearchState.Done -> hits
    else -> emptyList()
}

internal fun SearchState.forQuery(query: String): SearchState {
    val searched = when (this) {
        is SearchState.Running -> this.query
        is SearchState.Done -> this.query
        is SearchState.Failure -> this.query
        SearchState.Idle -> return this
    }
    return if (searched == query.trim()) this else SearchState.Idle
}
