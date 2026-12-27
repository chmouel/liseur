package com.chmouel.liseur.reader

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import androidx.work.await
import com.chmouel.liseur.data.remote.RemoteHttpFailure
import java.util.concurrent.TimeUnit
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.domain.displayTitle
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class EditionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext
        val url = inputData.getString("book") ?: return@withContext Result.failure()
        val dao = app.container.database.bookDao()
        val book = dao.getByUrl(url) ?: return@withContext Result.success()
        val edition = BookEditions.forBook(app, book)
        val server = edition.server ?: return@withContext Result.success()
        val source = edition.source ?: return@withContext Result.success()
        if (edition.workKey != inputData.getString("key") || server.credentials == null ||
            app.container.localNetwork.blocks(server.baseUrl)
        ) return@withContext Result.success()
        try {
            val previous = edition.chosen
            val status = source.edition(server, edition.id)
            val latestBook = dao.getByUrl(url) ?: return@withContext Result.success()
            if (BookEditions.forBook(app, latestBook).workKey != edition.workKey) return@withContext Result.success()
            edition.syncServerLanguage(status, previous)
            if (status.active) {
                schedule(app, edition, polling = true).await()
                return@withContext Result.success()
            }
            val revision = status.revision ?: return@withContext Result.success()
            if (edition.revision == revision) return@withContext Result.success()
            if (!edition.matches(status.source)) return@withContext Result.failure()
            val directory = requireNotNull(edition.serverFile.parentFile)
            directory.mkdirs()
            val temp = File.createTempFile("download", ".part", directory)
            try {
                source.downloadEdition(server, edition.id, temp)
                val installed = app.container.bookDownloads.withBookLock(url) {
                    val latest = dao.getByUrl(url) ?: return@withBookLock false
                    if (latest.openableUrl == null || BookEditions.forBook(app, latest).workKey != edition.workKey) return@withBookLock false
                    edition.install(temp, revision)
                    true
                }
                if (!installed) return@withContext Result.success()
            } finally {
                temp.delete()
            }
            if (Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                val manager = app.getSystemService(NotificationManager::class.java)
                val channel = "book-downloads"
                manager.createNotificationChannel(NotificationChannel(
                    channel, app.getString(R.string.book_downloads), NotificationManager.IMPORTANCE_LOW,
                ))
                manager.notify(edition.key.hashCode(), NotificationCompat.Builder(app, channel)
                    .setSmallIcon(R.drawable.ic_download_liseur)
                    .setContentTitle(book.displayTitle)
                    .setContentText(app.getString(R.string.edition_ready))
                    .setAutoCancel(true).build())
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val retry = e is java.io.IOException && (e !is RemoteHttpFailure || e.reason.worthRetrying)
            if (retry && runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }

    companion object {
        fun schedule(context: Context, edition: BookEditions, polling: Boolean = false, languageChanged: Boolean = false): androidx.work.Operation {
            val work = OneTimeWorkRequestBuilder<EditionWorker>()
                .setInputData(workDataOf("book" to edition.book.url, "key" to edition.workKey))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(if (polling) 20L else 0L, TimeUnit.SECONDS)
                .setBackoffCriteria(androidx.work.BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
                .build()
            val policy = if (polling || languageChanged) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP
            return WorkManager.getInstance(context).enqueueUniqueWork(edition.workName, policy, work)
        }
    }
}
