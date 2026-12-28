package com.chmouel.liseur.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DoNotDisturbOn
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.PauseCircleOutline
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.domain.displayTitle
import com.chmouel.liseur.domain.FinishedOverride
import com.chmouel.liseur.domain.ReadingStatusChoice
import com.chmouel.liseur.ui.LocalEInk
import kotlin.math.roundToInt

internal fun readingProgressPercent(progression: Double): Int = (progression * 100).roundToInt()

@Composable
internal fun ReadingStatusContent(
    book: Book,
    progression: Double?,
    override: FinishedOverride,
    onBack: () -> Unit,
    onChoose: (ReadingStatusChoice, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingReset by remember(book.url) { mutableStateOf<ReadingStatusChoice?>(null) }
    val colors = MaterialTheme.colorScheme
    val hasProgress = (progression ?: 0.0) > 0.0
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back))
            }
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.mark_as), style = MaterialTheme.typography.titleLarge)
                Text(
                    book.displayTitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (progression != null) {
                Text(
                    stringResource(R.string.reading_stats_progress, readingProgressPercent(progression)),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.primary,
                )
            }
        }
        Column(Modifier.selectableGroup()) {
            StatusRow(Icons.Outlined.AutoStories, R.string.reading_status_reading, override == FinishedOverride.READING) {
                onChoose(ReadingStatusChoice.READING, false)
            }
            StatusRow(Icons.Outlined.Flag, R.string.status_started, selected = null) {
                pendingReset = ReadingStatusChoice.READING
            }
            StatusRow(Icons.Outlined.CheckCircle, R.string.state_finished, override == FinishedOverride.FINISHED) {
                onChoose(ReadingStatusChoice.FINISHED, false)
            }
            StatusRow(Icons.Outlined.BookmarkAdd, R.string.reading_status_want_to_read, override == FinishedOverride.WANT_TO_READ) {
                onChoose(ReadingStatusChoice.WANT_TO_READ, false)
            }
            StatusRow(Icons.Outlined.PauseCircleOutline, R.string.reading_status_paused, override == FinishedOverride.PAUSED) {
                onChoose(ReadingStatusChoice.PAUSED, false)
            }
            StatusRow(Icons.Outlined.DoNotDisturbOn, R.string.reading_status_did_not_finish, override == FinishedOverride.DID_NOT_FINISH) {
                onChoose(ReadingStatusChoice.DID_NOT_FINISH, false)
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = colors.outlineVariant)
            StatusRow(
                Icons.Outlined.RemoveCircleOutline,
                R.string.status_not_reading,
                override == FinishedOverride.UNREAD && hasProgress,
                R.string.status_not_reading_hint,
            ) { onChoose(ReadingStatusChoice.UNREAD, false) }
            StatusRow(
                Icons.Outlined.Replay,
                R.string.filter_unread,
                override == FinishedOverride.UNREAD && !hasProgress,
                R.string.status_unread_hint,
            ) { pendingReset = ReadingStatusChoice.UNREAD }
            StatusRow(Icons.Outlined.Tune, R.string.reading_status_automatic, override == FinishedOverride.NONE, R.string.status_automatic_hint) {
                onChoose(ReadingStatusChoice.AUTOMATIC, false)
            }
        }
    }
    pendingReset?.let { choice ->
        AlertDialog(
            onDismissRequest = { pendingReset = null },
            title = { Text(stringResource(R.string.status_restart_question)) },
            text = { Text(book.displayTitle, maxLines = 3, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                TextButton(onClick = { onChoose(choice, true) }) {
                    Text(stringResource(R.string.status_start_over))
                }
            },
            dismissButton = {
                if (choice == ReadingStatusChoice.READING) {
                    TextButton(onClick = { onChoose(choice, false) }) {
                        Text(stringResource(R.string.status_keep_progress))
                    }
                }
                TextButton(onClick = { pendingReset = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun StatusRow(
    icon: ImageVector,
    label: Int,
    selected: Boolean?,
    hint: Int? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val highlight = when {
        selected != true -> Modifier
        LocalEInk.current -> Modifier.border(1.5.dp, colors.outline, shape)
        else -> Modifier.background(colors.secondaryContainer.copy(alpha = 0.32f))
            .border(1.dp, colors.secondary.copy(alpha = 0.45f), shape)
    }
    val action = if (selected == null) {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier.selectable(selected, role = Role.RadioButton, onClick = onClick)
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(shape).then(highlight).then(action)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (selected == true) colors.primary else colors.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
            if (hint != null) {
                Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        if (selected == null) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = colors.onSurfaceVariant)
        } else {
            RadioButton(selected = selected, onClick = null)
        }
    }
}
