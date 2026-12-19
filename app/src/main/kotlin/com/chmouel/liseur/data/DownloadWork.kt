package com.chmouel.liseur.data

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import com.chmouel.liseur.audiobook.AudiobookDownloadWorker
import com.chmouel.liseur.audiobook.audioKey
import com.chmouel.liseur.container
import com.chmouel.liseur.data.calibre.BookDownloadRepository
import com.chmouel.liseur.data.calibre.BookDownloadWorker
import com.chmouel.liseur.data.calibre.sourceOf
import com.chmouel.liseur.data.remote.TransferProgress
import com.google.common.util.concurrent.ListenableFuture
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// WorkInfo exposes tags but not input data. Keep the identity needed to
// reschedule a transfer here, including its original account and batch.
internal data class DownloadWork(
    val book: String,
    val audio: String? = null,
    val externalTag: String? = null,
    val accountHash: String? = null,
    val batch: String? = null,
    val mobileOnce: Boolean = false,
    val guardSpace: Boolean = audio != null || batch != null,
) {
    val name get() = when {
        audio != null -> "audio:$audio"
        externalTag != null -> "$externalTag:$book"
        else -> BookDownloadRepository.workName(book)
    }

    private fun constraints(mobile: Boolean): Constraints {
        val constraints = Constraints.Builder().setRequiresStorageNotLow(guardSpace)
        if (externalTag != null && !mobile) {
            constraints.setRequiredNetworkType(NetworkType.UNMETERED)
        } else if (audio == null || mobile || mobileOnce) {
            constraints.setRequiredNetworkType(NetworkType.CONNECTED)
        } else {
            constraints.setRequiredNetworkRequest(
                // Android routes VPN users through a WIFI|VPN network. The
                // builder's default NOT_VPN would leave those jobs queued.
                NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build(),
                NetworkType.UNMETERED,
            )
        }
        return constraints.build()
    }

    fun request(
        mobile: Boolean = false,
        paused: TransferProgress? = null,
        id: UUID? = null,
        externalWorker: Class<out CoroutineWorker>? = null,
    ): OneTimeWorkRequest {
        val worker = when {
            audio != null -> AudiobookDownloadWorker::class.java
            externalTag != null -> requireNotNull(externalWorker)
            else -> BookDownloadWorker::class.java
        }
        return OneTimeWorkRequest.Builder(worker).apply {
            id?.let { setId(it) }
            setConstraints(constraints(mobile))
            if (audio != null) setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
            addTag(TAG)
            if (mobileOnce) addTag(MOBILE_ONCE)
            if (guardSpace) addTag(GUARD_SPACE)
            addTag(BookDownloadRepository.BOOK_TAG_PREFIX + book)
            if (audio != null) addTag(AUDIO + audio) else addTag(BookDownloadRepository.TAG)
            externalTag?.let {
                addTag(it)
                addTag(EXTERNAL + it)
            }
            accountHash?.let { addTag(ACCOUNT + it) }
            batch?.let { addTag(BookDownloadRepository.batchTag(it)) }
            if (paused != null) {
                // Keep the unique name and bulk membership reserved without
                // waking the phone. Workers also check PAUSED before any I/O.
                addTag(PAUSED)
                addTag("$PAUSED:${paused.bytes}:${paused.totalBytes ?: 0}")
                setInitialDelay(36500, TimeUnit.DAYS)
            }
        }.build()
    }

    companion object {
        const val TAG = "library-download"
        const val MOBILE_ONCE = "download-mobile-once"
        private const val GUARD_SPACE = "download-guard-space"
        const val PAUSED = "download-paused"
        // Identity carried in notification action intents. WorkInfo exposes
        // tags but not input data, so works queued by an older build (no
        // tags, or none of these) still get controllable notifications.
        const val IDENTITY_BOOK = "identity-book"
        const val IDENTITY_AUDIO = "identity-audio"
        const val IDENTITY_EXTERNAL = "identity-external"
        const val IDENTITY_ACCOUNT = "identity-account"
        const val IDENTITY_BATCH = "identity-batch"
        const val IDENTITY_MOBILE_ONCE = "identity-mobile-once"
        const val IDENTITY_GUARD = "identity-guard-space"
        private const val EXTERNAL = "external-download:"
        private const val ACCOUNT = "download-account:"
        private const val AUDIO = "recording:"
        private val edits = Mutex()

        fun identity(intent: Intent): DownloadWork? {
            val book = intent.getStringExtra(IDENTITY_BOOK) ?: return null
            return DownloadWork(
                book = book,
                audio = intent.getStringExtra(IDENTITY_AUDIO),
                externalTag = intent.getStringExtra(IDENTITY_EXTERNAL),
                accountHash = intent.getStringExtra(IDENTITY_ACCOUNT),
                batch = intent.getStringExtra(IDENTITY_BATCH),
                mobileOnce = intent.getBooleanExtra(IDENTITY_MOBILE_ONCE, false),
                guardSpace = intent.getBooleanExtra(IDENTITY_GUARD, false),
            )
        }

        fun identity(task: DownloadWork, intent: Intent): Intent = intent
            .putExtra(IDENTITY_BOOK, task.book)
            .putExtra(IDENTITY_AUDIO, task.audio)
            .putExtra(IDENTITY_EXTERNAL, task.externalTag)
            .putExtra(IDENTITY_ACCOUNT, task.accountHash)
            .putExtra(IDENTITY_BATCH, task.batch)
            .putExtra(IDENTITY_MOBILE_ONCE, task.mobileOnce)
            .putExtra(IDENTITY_GUARD, task.guardSpace)

        fun from(tags: Set<String>): DownloadWork? {
            fun value(prefix: String) = tags.firstOrNull { it.startsWith(prefix) }?.removePrefix(prefix)
            if (TAG !in tags) return null
            return DownloadWork(
                book = value(BookDownloadRepository.BOOK_TAG_PREFIX) ?: return null,
                audio = value(AUDIO),
                externalTag = value(EXTERNAL),
                accountHash = value(ACCOUNT),
                batch = value(BookDownloadRepository.BATCH_TAG_PREFIX),
                mobileOnce = MOBILE_ONCE in tags,
                guardSpace = GUARD_SPACE in tags,
            )
        }

        fun pausedProgress(tags: Set<String>): TransferProgress? {
            val parts = tags.firstOrNull { it.startsWith("$PAUSED:") }?.split(':') ?: return null
            return TransferProgress(parts[1].toLong(), parts[2].toLong().takeIf { it > 0 })
        }

        suspend fun setPaused(
            context: Context,
            id: UUID,
            paused: Boolean,
            mobileDownloads: suspend () -> Boolean = { context.container.mobileDownloads.current() ?: false },
            titleFor: suspend (String) -> String? = { context.container.database.bookDao().getByUrl(it)?.title },
            externalWorker: () -> Class<out CoroutineWorker>? = { context.container.librarySync.downloadWorker },
            task: DownloadWork? = null,
        ): Unit = edits.withLock {
            val manager = WorkManager.getInstance(context)
            val info = manager.getWorkInfoByIdFlow(id).first()
            if (info == null || info.state.isFinished) {
                DownloadNotification.dismiss(context, id)
                return
            }
            if (paused == (PAUSED in info.tags)) return
            val task = task ?: from(info.tags) ?: return
            val progress = if (paused) DownloadNotification.progress(info) else null
            val worker = if (task.externalTag != null) externalWorker() else null
            if (task.externalTag != null && worker == null) {
                manager.cancelWorkById(id).await()
                DownloadNotification.dismiss(context, id)
                return
            }
            val mobile = if (task.audio != null) mobileDownloads()
                else info.constraints.requiredNetworkType == NetworkType.CONNECTED
            val request = task.request(mobile, progress, externalWorker = worker)
            manager.enqueueUniqueWork(task.name, ExistingWorkPolicy.REPLACE, request).await()
            if (progress != null) {
                val title = titleFor(task.book) ?: return
                DownloadNotification(context, request.id, title, task).paused(progress)
            } else {
                DownloadNotification.dismiss(context, id)
            }
        }

        suspend fun cancelAudio(
            context: Context,
            id: UUID,
            task: DownloadWork? = null,
            discardPartial: suspend (String, String) -> Unit = { book, audio ->
                context.container.audioStorage.files.discardPartial(book, audio)
            },
        ) = edits.withLock {
            val manager = WorkManager.getInstance(context)
            val info = manager.getWorkInfoByIdFlow(id).first() ?: return@withLock
            if (info.state.isFinished) return@withLock
            val task = task ?: from(info.tags)
            manager.cancelWorkById(id).await()
            DownloadNotification.dismiss(context, id)
            if (task?.audio != null) discardPartial(task.book, task.audio)
        }

        suspend fun cancel(context: Context, name: String) = edits.withLock {
            val manager = WorkManager.getInstance(context)
            val active = manager.getWorkInfosForUniqueWorkFlow(name).first()
            manager.cancelUniqueWork(name).await()
            dismissPaused(context, active)
        }

        suspend fun cancelByTag(context: Context, tag: String): List<WorkInfo> = edits.withLock {
            val manager = WorkManager.getInstance(context)
            val work = manager.getWorkInfosByTagFlow(tag).first()
            manager.cancelAllWorkByTag(tag).await()
            dismissPaused(context, work)
            work
        }

        suspend fun cancelAccount(context: Context, accountKey: String) = edits.withLock {
            val manager = WorkManager.getInstance(context)
            val accountHash = sourceOf(accountKey)
            val audioPrefix = audioKey(accountKey)
            val active = manager.getWorkInfosByTagFlow(TAG).first().filter { info ->
                if (info.state.isFinished) return@filter false
                val task = from(info.tags) ?: return@filter false
                (task.audio != null && task.audio.startsWith(audioPrefix)) ||
                    (task.audio == null && task.externalTag == null &&
                        !task.book.startsWith("browse:") && task.accountHash == accountHash)
            }
            for (info in active) {
                manager.cancelWorkById(info.id).await()
            }
            dismissPaused(context, active)
        }

        private fun dismissPaused(context: Context, work: List<WorkInfo>) {
            work.filter { PAUSED in it.tags }.forEach { DownloadNotification.dismiss(context, it.id) }
        }

        /**
         * Enqueues under the edits lock, alongside [updateNetwork]. Rereading the
         * preference inside the lock keeps a flip that happens between the prompt
         * and this enqueue from stranding the work on Wi-Fi only.
         */
        suspend fun enqueueAwait(
            context: Context,
            task: DownloadWork,
            mobile: Boolean,
            mobileDownloads: suspend () -> Boolean = { context.container.mobileDownloads.current() ?: false },
        ) = edits.withLock {
            val allow = mobile || (task.audio != null && mobileDownloads())
            WorkManager.getInstance(context)
                .enqueueUniqueWork(task.name, ExistingWorkPolicy.KEEP, task.request(allow))
                .await()
        }

        suspend fun updateNetwork(context: Context, mobile: Boolean) = updateNetwork(context) { mobile }

        suspend fun updateNetwork(
            context: Context,
            mobile: suspend () -> Boolean,
        ) = edits.withLock {
            val allowMobile = mobile()
            val manager = WorkManager.getInstance(context)
            val active = manager.getWorkInfosByTagFlow(TAG).first()
            for (info in active) {
                if (info.state.isFinished || PAUSED in info.tags) continue
                val task = from(info.tags) ?: continue
                if (task.externalTag != null || task.mobileOnce || info.constraints == task.constraints(allowMobile)) continue
                val work = task.request(allowMobile, id = info.id)
                if (manager.getWorkInfoByIdFlow(info.id).first()?.state?.isFinished == false) {
                    manager.updateWork(work).awaitResult()
                }
            }
        }
    }
}

internal fun Context.onWifi(): Boolean {
    val manager = getSystemService(ConnectivityManager::class.java)
    return manager.getNetworkCapabilities(manager.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
}

// On older Android the scheduler can only ask for unmetered access.
// Check the actual default route too, including during a network handoff.
internal suspend fun <T : Any> CoroutineWorker.onDownloadNetwork(transfer: suspend () -> T): T? {
    if (DownloadWork.MOBILE_ONCE in tags) return transfer()
    return applicationContext.onPreferredNetwork(transfer)
}

internal fun Context.wifiConnected() = callbackFlow {
    val manager = getSystemService(ConnectivityManager::class.java)
    val listener = object : ConnectivityManager.NetworkCallback() {
        override fun onLost(network: Network) { trySend(onWifi()) }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { trySend(onWifi()) }
    }
    manager.registerDefaultNetworkCallback(listener)
    trySend(onWifi())
    awaitClose { manager.unregisterNetworkCallback(listener) }
}

internal suspend fun <T : Any> Context.onPreferredNetwork(transfer: suspend () -> T): T? = coroutineScope {
    val wifi = wifiConnected()
    val mobile = container.mobileDownloads.enabled.map { it ?: false }
    if (!mobile.first() && !onWifi()) return@coroutineScope null
    val lost = async { wifi.combine(mobile) { connected, allowed -> connected || allowed }.first { !it } }
    val job = async { transfer() }
    try {
        select {
            job.onAwait { it }
            lost.onAwait { job.cancel(); null }
        }
    } finally {
        lost.cancel()
    }
}

private suspend fun <T> ListenableFuture<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addListener(
        {
            try {
                cont.resume(get())
            } catch (e: ExecutionException) {
                cont.resumeWithException(e.cause ?: e)
            } catch (_: CancellationException) {
                cont.cancel()
            }
        },
        Executor { it.run() },
    )
    cont.invokeOnCancellation { cancel(false) }
}
