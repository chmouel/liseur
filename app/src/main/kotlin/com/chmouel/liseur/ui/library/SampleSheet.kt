package com.chmouel.liseur.ui.library

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.chmouel.liseur.R
import com.chmouel.liseur.data.library.SampleCatalog
import com.chmouel.liseur.data.library.SampleEntry
import com.chmouel.liseur.data.library.SampleKind
import com.chmouel.liseur.ui.LiseurModalBottomSheet
import java.util.Locale

/** Catalog and active transfer shared by the welcome screen and the library menu. */
internal data class SamplePicker(
    val entries: List<SampleEntry>,
    val progress: LibraryViewModel.SampleProgress?,
    val failure: LibraryViewModel.SampleFailure?,
    val onOpen: (SampleEntry) -> Unit,
    val onCancel: () -> Unit,
    val opened: Int = 0,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SampleSheet(kind: SampleKind?, picker: SamplePicker, onDismiss: () -> Unit) {
    val reporting = LocalContext.current.let { (it.applicationContext as com.chmouel.liseur.LiseurApplication).container.usageReporting }
    LaunchedEffect(Unit) { reporting.capture(com.chmouel.liseur.insights.UsageEvent.SAMPLE_CATALOGUE_OPENED) }
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val openedAtStart = rememberSaveable { picker.opened }
    LaunchedEffect(picker.opened) {
        if (picker.opened != openedAtStart) currentOnDismiss()
    }
    val locales = LocalConfiguration.current.locales
    val entries = remember(picker.entries, kind) {
        if (kind == null) picker.entries else picker.entries.filter { it.kind == kind }
    }
    val languages = remember(entries, locales) {
        SampleCatalog.languages(entries, (0 until locales.size()).map { locales[it].language })
    }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    // A download still running when the sheet was dismissed brings its language back.
    val running = picker.progress?.let { p -> entries.firstOrNull { it.id == p.id } }
    val runningElsewhere = if (running == null) {
        picker.progress?.let { p -> picker.entries.firstOrNull { it.id == p.id } }
    } else {
        null
    }
    val failed = picker.failure?.let { f -> entries.firstOrNull { it.id == f.id } }
    val language = running?.language ?: chosen?.takeIf { it in languages } ?: failed?.language ?: languages.firstOrNull()

    LiseurModalBottomSheet(
        onDismissRequest = onDismiss,
        onBack = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(
                    when (kind) {
                        null -> R.string.try_sample_books
                        SampleKind.Ebook -> R.string.welcome_try_ebook
                        SampleKind.Audiobook -> R.string.welcome_try_audiobook
                    },
                ),
                style = MaterialTheme.typography.titleLarge,
            )
            if (runningElsewhere != null) {
                SampleCard(runningElsewhere, picker, showKind = true)
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (code in languages) {
                    FilterChip(
                        selected = code == language,
                        onClick = { chosen = code },
                        enabled = picker.progress == null,
                        label = { Text(languageName(code)) },
                    )
                }
            }
            if (language != null) {
                for (format in SampleKind.entries) {
                    val entry = SampleCatalog.pick(entries, language, format) ?: continue
                    SampleCard(entry, picker, showKind = kind == null)
                }
            }
        }
    }
}

@Composable
private fun SampleCard(entry: SampleEntry, picker: SamplePicker, showKind: Boolean) {
    val context = LocalContext.current
    val progress = picker.progress?.takeIf { it.id == entry.id }
    val failure = picker.failure?.takeIf { it.id == entry.id }
    val failed = failure != null
    val size = if (entry.bundled) {
        stringResource(R.string.sample_included)
    } else {
        Formatter.formatShortFileSize(context, entry.bytes)
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Cover(entry)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (showKind) {
                        Text(
                            stringResource(if (entry.kind == SampleKind.Ebook) R.string.sample_ebook else R.string.audiobook),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(entry.author, style = MaterialTheme.typography.bodyMedium)
                    val licence = if (entry.licence == "Public domain") {
                        stringResource(R.string.sample_public_domain)
                    } else {
                        entry.licence
                    }
                    Text(
                        text = stringResource(R.string.sample_details, languageName(entry.language), licence, size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (failed) {
                        Text(
                            stringResource(if (failure?.wifiOnly == true) R.string.sample_wifi_only else R.string.sample_failed),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            if (progress != null) {
                val fraction = if (progress.total > 0L) (progress.downloaded.toFloat() / progress.total).coerceIn(0f, 1f) else null
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (fraction != null) LinearProgressIndicator(progress = { fraction }, Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (!entry.bundled && progress.total > 0L) {
                            Text(
                                stringResource(
                                    R.string.audiobook_download_progress,
                                    ((fraction ?: 0f) * 100).toInt(),
                                    Formatter.formatShortFileSize(context, progress.downloaded),
                                    Formatter.formatShortFileSize(context, progress.total),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    TextButton(onClick = picker.onCancel) { Text(stringResource(R.string.cancel)) }
                }
            } else {
                Button(
                    onClick = { picker.onOpen(entry) },
                    enabled = picker.progress == null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        stringResource(
                            when {
                                failed -> R.string.sample_retry
                                entry.bundled -> R.string.sample_open
                                else -> R.string.sample_download
                            },
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun Cover(entry: SampleEntry) {
    val shape = RoundedCornerShape(8.dp)
    if (entry.cover != null) {
        AsyncImage(
            model = "file:///android_asset/${entry.cover}",
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.width(80.dp).heightIn(max = 120.dp).clip(shape),
        )
    } else {
        Box(Modifier.size(80.dp, 120.dp).clip(shape), contentAlignment = Alignment.Center) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.matchParentSize()) {}
            Icon(
                if (entry.kind == SampleKind.Ebook) Icons.Outlined.Book else Icons.Outlined.Headphones,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

/** A language's own name, so a reader finds theirs whatever the app is set to. */
private fun languageName(code: String): String {
    val locale = Locale.forLanguageTag(code)
    return locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
}
