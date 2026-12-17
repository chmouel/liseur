package com.chmouel.liseur.audiobook

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.chmouel.liseur.container
import com.chmouel.liseur.data.DownloadNetwork
import com.chmouel.liseur.data.DownloadNotification
import com.chmouel.liseur.data.DownloadWork
import com.chmouel.liseur.data.onDownloadNetwork
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map

class AudiobookDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (DownloadWork.PAUSED in tags) return Result.retry()
        val task = DownloadWork.from(tags)
        val book = task?.book ?: inputData.getString("book") ?: return Result.failure()
        val key = task?.audio ?: inputData.getString("recording") ?: return Result.failure()
        return try {
            onDownloadNetwork {
                val recording = applicationContext.container.recordingToDownload(book, key)
                    ?: return@onDownloadNetwork Result.failure()
                val download = recording.download ?: return@onDownloadNetwork Result.success()
                DownloadNotification(applicationContext, id, recording.title, audio = true)
                    .run(this, recording.sizeBytes, download)
                Result.success()
            } ?: Result.retry()
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        } catch (_: Exception) {
            Result.failure()
        }
    }

    companion object {
        fun observe(context: Context, key: String) =
            WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow("audio:$key").map { work ->
                work.firstOrNull { !it.state.isFinished } ?: work.firstOrNull { it.state == WorkInfo.State.FAILED }
            }

        fun enqueue(context: Context, book: String, key: String) {
            val app = context.applicationContext
            app.container.launchAppWide {
                val network = app.container.mobileDownloadPrompt.forRequest()
                val task = DownloadWork(book, audio = key, mobileOnce = network == DownloadNetwork.ONCE)
                val work = task.request(network == DownloadNetwork.ALWAYS)
                WorkManager.getInstance(app).enqueueUniqueWork(task.name, ExistingWorkPolicy.KEEP, work)
            }
        }
    }
}
