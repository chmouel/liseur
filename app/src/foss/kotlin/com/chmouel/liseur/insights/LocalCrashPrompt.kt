package com.chmouel.liseur.insights

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import com.chmouel.liseur.R
import com.chmouel.liseur.reader.annotations.shareText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SUPPORT_EMAIL = "chmouel@chmouel.com"

internal fun crashEmail(report: String): Intent {
    val subject = Uri.encode(report.substringBefore('\n'))
    return Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$SUPPORT_EMAIL?subject=$subject&body=${Uri.encode(report)}"))
}

@Composable
internal fun LocalCrashPrompt() {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<String?>(null) }
    var preview by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(context) {
        pending = withContext(Dispatchers.IO) {
            runCatching { context.crashFile().readFully().decodeToString() }.getOrNull()
        }
    }
    val report = pending ?: return
    val subject = report.substringBefore('\n')
    fun dismiss() {
        scope.launch {
            withContext(Dispatchers.IO) { context.crashFile().delete() }
            pending = null
        }
    }
    fun open(action: () -> Unit) {
        try {
            action()
        } catch (_: ActivityNotFoundException) {
            preview = true
            Toast.makeText(context, R.string.selection_no_handler, Toast.LENGTH_SHORT).show()
        }
    }

    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text(stringResource(R.string.crash_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.crash_description, SUPPORT_EMAIL))
                if (preview) {
                    Row {
                        TextButton(onClick = {
                            scope.launch {
                                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(subject, report)))
                            }
                        }) { Text(stringResource(R.string.selection_copy)) }
                        TextButton(onClick = { open { context.shareText(report, subject) } }) {
                            Text(stringResource(R.string.annotation_share))
                        }
                    }
                    Text(report, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                } else {
                    TextButton(onClick = { preview = true }) { Text(stringResource(R.string.crash_view)) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { open { context.startActivity(crashEmail(report)) } }) {
                Text(stringResource(R.string.crash_email))
            }
        },
        dismissButton = {
            TextButton(onClick = ::dismiss) { Text(stringResource(R.string.dismiss)) }
        },
    )
}
