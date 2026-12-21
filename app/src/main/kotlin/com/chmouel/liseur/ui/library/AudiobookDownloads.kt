package com.chmouel.liseur.ui.library

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import com.chmouel.liseur.R
import com.chmouel.liseur.audiobook.AudiobookDownloadWorker
import com.chmouel.liseur.container
import com.chmouel.liseur.data.DownloadNotification
import com.chmouel.liseur.data.DownloadWork
import com.chmouel.liseur.data.label
import com.chmouel.liseur.data.pausedLabel
import com.chmouel.liseur.data.remote.Recording
import com.chmouel.liseur.data.remote.RecordingSource
import com.chmouel.liseur.ui.BusyBar
import com.chmouel.liseur.ui.LocalEInk

@Composable
internal fun AudiobookDownloads(bookUrl: String, recordings: List<Recording>) {
    recordings.forEach { recording ->
        key(recording.downloadKey) {
            AudiobookRow(bookUrl, recording, recordings.size > 1)
        }
    }
}

@Composable
private fun AudiobookRow(bookUrl: String, recording: Recording, multiple: Boolean) {
    val context = LocalContext.current
    val key = recording.downloadKey
    val saved = recording.offlineBytes
    val work = if (saved == null && recording.download != null) {
        remember(key) { AudiobookDownloadWorker.observe(context, key) }.collectAsStateWithLifecycle(null).value
    } else null
    val busy = work != null && !work.state.isFinished
    val paused = work != null && DownloadWork.PAUSED in work.tags
    val failed = work?.state == WorkInfo.State.FAILED
    val progress = if (work != null && (work.state == WorkInfo.State.RUNNING || paused)) {
        DownloadNotification.progress(work, recording.sizeBytes)
    } else null
    var confirm by remember { mutableStateOf(false) }
    val duration = DateUtils.formatElapsedTime(recording.tracks.duration / 1000)
    val label = stringResource(R.string.audiobook)
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Headphones, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(if (multiple) "$label · ${recording.sourceLabel}" else label, style = MaterialTheme.typography.titleSmall)
            val detail = when {
                recording.source == RecordingSource.EMBEDDED ->
                    if (multiple) duration else "${recording.sourceLabel} · $duration"
                saved != null -> stringResource(R.string.state_on_device)
                paused -> progress.pausedLabel(context)
                progress != null -> progress.label(context)
                busy -> queuedDownloadLabel(mobileOnce = DownloadWork.MOBILE_ONCE in work.tags)
                failed -> stringResource(R.string.audiobook_download_failed)
                else -> duration
            }
            val bytes = saved ?: recording.sizeBytes?.takeIf { !busy && !failed }
            Text(
                if (bytes != null) "$detail · ${Formatter.formatShortFileSize(context, bytes)}" else detail,
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (progress != null) {
                val bar = Modifier.fillMaxWidth().padding(top = 5.dp)
                val percent = progress.percent
                if (percent == null) {
                    if (!paused) BusyBar(bar)
                } else {
                    LinearProgressIndicator(
                        progress = { percent / 100f },
                        modifier = bar,
                        trackColor = if (LocalEInk.current) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHighest,
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                    )
                }
            }
        }
        when {
            recording.removeDownload != null && saved != null -> IconButton(onClick = { confirm = true }) {
                Icon(Icons.Outlined.Delete, stringResource(R.string.remove_copy_on_device), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            busy -> {
                if (DownloadWork.TAG in work.tags) PauseDownloadButton(work.id, paused)
                TextButton(onClick = {
                    context.container.launchAppWide { DownloadWork.cancelAudio(context.applicationContext, work.id) }
                }) {
                    Text(stringResource(R.string.cancel))
                }
            }
            recording.download != null -> AudiobookDownloadButton(failed) { AudiobookDownloadWorker.enqueue(context, bookUrl, key) }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.audiobook_remove)) },
            text = { Text(recording.title) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    context.container.launchAppWide { recording.removeDownload?.invoke() }
                }) { Text(stringResource(R.string.remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
