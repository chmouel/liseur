package com.chmouel.liseur.audiobook

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.data.remote.AudioDownloadProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map

internal fun AudioDownloadProgress.label(context: Context): String {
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

class AudiobookDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val book = inputData.getString(BOOK) ?: return Result.failure()
        val key = inputData.getString(KEY) ?: return Result.failure()
        return try {
            val recording = applicationContext.container.recordingToDownload(book, key) ?: return Result.failure()
            val download = recording.download ?: return Result.failure()
            val context = applicationContext
            val manager = context.getSystemService(NotificationManager::class.java)
            val builder = notification(recording.title)
            val notificationId = id.hashCode()
            val initial = builder.withProgress(AudioDownloadProgress(0, recording.sizeBytes)).build()
            setForeground(
                if (Build.VERSION.SDK_INT >= 29) {
                    ForegroundInfo(notificationId, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                } else ForegroundInfo(notificationId, initial),
            )
            var next = 0L
            download { progress ->
                val now = SystemClock.elapsedRealtime()
                if (!isStopped && (now >= next || progress.finishing)) {
                    setProgressAsync(workDataOf(
                        BYTES to progress.bytes, TOTAL to (progress.totalBytes ?: 0L), FINISHING to progress.finishing,
                    ))
                    if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
                            context, Manifest.permission.POST_NOTIFICATIONS,
                        ) == PackageManager.PERMISSION_GRANTED
                    ) {
                        manager.notify(notificationId, builder.withProgress(progress).build())
                    }
                    next = now + 1000
                }
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.failure()
        }
    }

    private fun NotificationCompat.Builder.withProgress(progress: AudioDownloadProgress): NotificationCompat.Builder {
        val percent = progress.percent
        return setContentText(progress.label(applicationContext))
            .setProgress(100, percent ?: 0, percent == null)
    }

    private fun notification(title: String): NotificationCompat.Builder {
        val context = applicationContext
        val label = context.getString(R.string.audiobook)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, label, NotificationManager.IMPORTANCE_LOW),
        )
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setSubText(label)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(0, context.getString(R.string.cancel_download), WorkManager.getInstance(context).createCancelPendingIntent(id))
    }

    companion object {
        private const val BYTES = "bytes"
        private const val TOTAL = "total"
        private const val FINISHING = "finishing"
        private const val BOOK = "book"
        private const val KEY = "recording"
        private const val CHANNEL = "audiobook-downloads"

        internal fun progress(data: Data, sizeBytes: Long?) = AudioDownloadProgress(
            data.getLong(BYTES, 0), data.getLong(TOTAL, 0).takeIf { it > 0 } ?: sizeBytes,
            data.getBoolean(FINISHING, false),
        )

        fun observe(context: Context, key: String) =
            WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow("audio:$key").map { work ->
                work.firstOrNull { !it.state.isFinished } ?: work.firstOrNull { it.state == WorkInfo.State.FAILED }
            }

        fun enqueue(context: Context, book: String, key: String) {
            val work = OneTimeWorkRequestBuilder<AudiobookDownloadWorker>()
                .setInputData(workDataOf(BOOK to book, KEY to key))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresStorageNotLow(true).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("audio:$key", ExistingWorkPolicy.KEEP, work)
        }

        fun cancel(context: Context, key: String) {
            WorkManager.getInstance(context).cancelUniqueWork("audio:$key")
        }
    }
}
