package com.chmouel.liseur.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.data.remote.TransferProgress
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

internal fun TransferProgress.label(context: Context): String {
    if (finishing) return context.getString(R.string.audiobook_finishing)
    val size = Formatter.formatShortFileSize(context, bytes)
    val percent = percent
    if (percent != null && totalBytes != null) {
        return context.getString(
            R.string.audiobook_download_progress, percent, size, Formatter.formatShortFileSize(context, totalBytes),
        )
    }
    val downloading = context.getString(R.string.state_downloading)
    return if (bytes > 0) "$downloading · $size" else downloading
}

internal fun TransferProgress?.pausedLabel(context: Context): String {
    val status = context.getString(R.string.whole_book_paused)
    if (this == null || bytes <= 0) return status
    val detail = if (percent == null) Formatter.formatShortFileSize(context, bytes) else label(context)
    return "$status · $detail"
}

internal class DownloadNotification(
    private val context: Context,
    private val id: UUID,
    title: String,
    private val task: DownloadWork,
) {
    private val audio = task.audio != null
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val channel = if (audio) "audiobook-downloads" else "book-downloads"
    private val label = context.getString(if (audio) R.string.audiobook else R.string.book_downloads)
    private val builder = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_download_liseur)
        .setContentTitle(title)
        .setSubText(label)
        .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        .setOnlyAlertOnce(true)
    private var next = 0L

    init {
        manager.createNotificationChannel(NotificationChannel(channel, label, NotificationManager.IMPORTANCE_LOW))
    }

    private fun action(paused: Boolean) {
        val intent = DownloadWork.identity(
            task,
            Intent(context, DownloadActionReceiver::class.java)
                .setAction(id.toString()).putExtra(DownloadWork.PAUSED, paused),
        )
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        builder.addAction(0, context.getString(if (paused) R.string.whole_book_pause else R.string.whole_book_resume), pending)
        val cancel = PendingIntent.getBroadcast(
            context, 1, Intent(intent).putExtra(CANCEL, true), PendingIntent.FLAG_IMMUTABLE,
        )
        builder.addAction(0, context.getString(R.string.cancel_download), cancel)
    }

    fun paused(progress: TransferProgress) {
        action(false)
        builder.setContentText(progress.pausedLabel(context))
        notifyIfAllowed()
    }

    private fun notifyIfAllowed() {
        if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            manager.notify(id.hashCode(), builder.build())
        }
    }

    private fun display(value: TransferProgress) {
        val percent = value.percent
        builder.setContentText(value.label(context)).setProgress(100, percent ?: 0, percent == null)
    }

    suspend fun <T> run(worker: CoroutineWorker, size: Long?, transfer: suspend ((TransferProgress) -> Unit) -> T): T {
        action(true)
        builder.setOngoing(true)
        display(TransferProgress(0, size))
        val notification = builder.build()
        val info = if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(id.hashCode(), notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(id.hashCode(), notification)
        try {
            worker.setForeground(info)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IllegalStateException) {
            // Android can deny foreground promotion on a background retry.
            // WorkManager can still run the transfer within its ordinary quota.
        }
        try {
            return transfer { progress ->
                val now = SystemClock.elapsedRealtime()
                if (!worker.isStopped && (now >= next || progress.finishing)) {
                    worker.setProgressAsync(workDataOf(
                        BYTES to progress.bytes, TOTAL to (progress.totalBytes ?: 0L), FINISHING to progress.finishing,
                    ))
                    display(progress)
                    notifyIfAllowed()
                    next = now + 1000
                }
            }
        } finally {
            dismiss(context, id)
        }
    }

    companion object {
        const val CANCEL = "cancel"
        private const val BYTES = "bytes"
        private const val TOTAL = "total"
        private const val FINISHING = "finishing"

        fun dismiss(context: Context, id: UUID) =
            context.getSystemService(NotificationManager::class.java).cancel(id.hashCode())

        fun progress(work: WorkInfo, sizeBytes: Long? = null): TransferProgress =
            DownloadWork.pausedProgress(work.tags)?.let { it.copy(totalBytes = it.totalBytes ?: sizeBytes) }
                ?: progress(work.progress, sizeBytes)

        private fun progress(data: Data, sizeBytes: Long? = null) = TransferProgress(
            data.getLong(BYTES, 0), data.getLong(TOTAL, 0).takeIf { it > 0 } ?: sizeBytes,
            data.getBoolean(FINISHING, false),
        )
    }
}

class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = UUID.fromString(intent.action ?: return)
        val pending = goAsync()
        context.container.launchAppWide {
            if (intent.getBooleanExtra(DownloadNotification.CANCEL, false)) {
                val application = context.applicationContext
                val task = DownloadWork.identity(intent)
                    ?: WorkManager.getInstance(application).getWorkInfoByIdFlow(id).first()
                        ?.let { DownloadWork.from(it.tags) }
                when {
                    task?.audio != null -> DownloadWork.cancelAudio(application, id, task)
                    task != null -> {
                        val book = application.container.database.bookDao().getByUrl(task.book)
                        if (book != null) application.container.bookDownloads.cancel(book)
                        else DownloadWork.cancel(application, task.name)
                    }
                    else -> DownloadNotification.dismiss(application, id)
                }
            } else {
                val task = DownloadWork.identity(intent)
                DownloadWork.setPaused(
                    context.applicationContext, id, intent.getBooleanExtra(DownloadWork.PAUSED, false), task = task,
                )
            }
        }.invokeOnCompletion { pending.finish() }
    }
}
