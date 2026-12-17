package com.chmouel.liseur.ui.library

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.data.DownloadNetwork
import com.chmouel.liseur.data.DownloadWork
import com.chmouel.liseur.data.onWifi
import com.chmouel.liseur.data.wifiConnected
import com.chmouel.liseur.data.settings.AppSettings
import java.util.UUID

@Composable
internal fun DownloadPrompts() {
    val prompt = LocalContext.current.container.mobileDownloadPrompt
    val question by prompt.question.collectAsStateWithLifecycle()
    val answer = question ?: return
    AlertDialog(
        onDismissRequest = { answer.complete(null) },
        title = { Text(stringResource(R.string.mobile_download_question)) },
        text = { Text(stringResource(R.string.mobile_download_explanation)) },
        confirmButton = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                TextButton(onClick = { answer.complete(DownloadNetwork.ONCE) }, Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.mobile_download_once))
                }
                TextButton(onClick = { answer.complete(DownloadNetwork.ALWAYS) }, Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.mobile_download_always))
                }
                TextButton(onClick = { answer.complete(DownloadNetwork.WIFI) }, Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.mobile_download_wait))
                }
            }
        },
    )
}

@Composable
internal fun AudiobookDownloadButton(failed: Boolean, download: () -> Unit) {
    val context = LocalContext.current
    val permission = Manifest.permission.POST_NOTIFICATIONS
    val prefs = remember(context) { context.getSharedPreferences("download_notifications", Context.MODE_PRIVATE) }
    var explain by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { download() }
    TextButton(onClick = {
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("asked", false) &&
            ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
        ) {
            explain = true
        } else {
            download()
        }
    }) {
        Text(stringResource(if (failed) R.string.catalog_retry else R.string.download_book))
    }
    if (explain) {
        AlertDialog(
            onDismissRequest = { explain = false },
            title = { Text(stringResource(R.string.audio_notifications_title)) },
            text = { Text(stringResource(R.string.audio_notifications_reason)) },
            confirmButton = {
                TextButton(onClick = {
                    explain = false
                    prefs.edit { putBoolean("asked", true) }
                    launcher.launch(permission)
                }) { Text(stringResource(R.string.audio_notifications_allow)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    explain = false
                    prefs.edit { putBoolean("asked", true) }
                    download()
                }) { Text(stringResource(R.string.story_not_now)) }
            },
        )
    }
}

@Composable
internal fun queuedDownloadLabel(mobileOnce: Boolean = false): String {
    val context = LocalContext.current
    val settings by context.container.appSettings.settings.collectAsStateWithLifecycle(AppSettings())
    val wifi by remember(context) { context.wifiConnected() }.collectAsStateWithLifecycle(context.onWifi())
    return stringResource(
        if (!mobileOnce && !settings.mobileDownloads && !wifi) R.string.download_waiting_wifi
        else R.string.state_download_queued,
    )
}

@Composable
internal fun PauseDownloadButton(id: UUID, paused: Boolean) {
    val context = LocalContext.current.applicationContext
    IconButton(onClick = {
        context.container.launchAppWide { DownloadWork.setPaused(context, id, !paused) }
    }) {
        Icon(
            if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
            stringResource(if (paused) R.string.whole_book_resume else R.string.whole_book_pause),
        )
    }
}
