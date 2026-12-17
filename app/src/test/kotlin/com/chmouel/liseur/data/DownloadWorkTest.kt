package com.chmouel.liseur.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.app.NotificationManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.WorkManagerTestInitHelper
import com.chmouel.liseur.audiobook.AudiobookDownloadWorker
import com.chmouel.liseur.audiobook.audioKey
import com.chmouel.liseur.data.calibre.BookDownloadRepository
import com.chmouel.liseur.data.calibre.BookDownloadWorker
import com.chmouel.liseur.data.calibre.sourceOf
import com.chmouel.liseur.data.remote.TransferProgress
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class DownloadWorkTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val manager: WorkManager get() = WorkManager.getInstance(context)
    private val notifications: NotificationManager get() = context.getSystemService(NotificationManager::class.java)

    @Before
    fun setUp() {
        Shadows.shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        // Workers never run, so enqueued requests stay pending and never touch LiseurApplication.
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor { }.build(),
        )
        manager.cancelAllWork().result.get()
        manager.pruneWork().result.get()
        notifications.cancelAll()
    }

    @After
    @SuppressLint("RestrictedApi")
    fun tearDown() {
        try {
            if (WorkManager.isInitialized()) {
                manager.cancelAllWork().result.get()
                manager.pruneWork().result.get()
            }
        } finally {
            notifications.cancelAll()
            WorkManagerTestInitHelper.closeWorkDatabase()
            WorkManagerImpl.setDelegate(null)
        }
    }

    @Test fun queuedDownloadsAcceptWifiThroughAVpnAfterUpdatingTheApp() = runBlocking {
        val wifi = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        val previous = Constraints.Builder().setRequiredNetworkRequest(wifi, NetworkType.UNMETERED).build()
        val ebook = DownloadWork("vpn-book")
        val audio = DownloadWork("vpn-book", audio = "vpn-recording")
        for (task in listOf(ebook, audio)) {
            val builder = if (task.audio == null) OneTimeWorkRequestBuilder<BookDownloadWorker>()
                else OneTimeWorkRequestBuilder<AudiobookDownloadWorker>()
            task.request().tags.forEach { builder.addTag(it) }
            val old = builder.setConstraints(previous).build()
            manager.enqueueUniqueWork(task.name, ExistingWorkPolicy.KEEP, old).await()
            DownloadWork.updateNetwork(context, mobile = false)
            val info = manager.getWorkInfosForUniqueWorkFlow(task.name).first().single()
            assertEquals(old.id, info.id)
            assertEquals(task, DownloadWork.from(info.tags))
            if (task == audio) {
                val network = checkNotNull(info.constraints.requiredNetworkRequest)
                assertTrue(network.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
                assertFalse(network.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))
                assertFalse(network.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
            } else {
                assertNull(info.constraints.requiredNetworkRequest)
                assertEquals(NetworkType.CONNECTED, info.constraints.requiredNetworkType)
            }
        }
    }

    @Test fun mobileOnceSurvivesPauseAndResumeForOnlyThatWork() {
        val task = DownloadWork("book", audio = "recording", mobileOnce = true)
        val paused = task.request(mobile = false, paused = TransferProgress(200, 300))
        val resumed = checkNotNull(DownloadWork.from(paused.tags)).request(mobile = false)
        assertEquals(NetworkType.CONNECTED, resumed.workSpec.constraints.requiredNetworkType)
        assertTrue(DownloadWork.MOBILE_ONCE in resumed.tags)
        assertFalse(DownloadWork.MOBILE_ONCE in DownloadWork("book").request(false).tags)
    }

    @Test fun pauseReservesTheSameBookAndBatchAndResumeUsesCurrentNetworkPolicy() = runBlocking {
        val book = DownloadWork("book", accountHash = "account", batch = "batch")
        val audio = DownloadWork("book", audio = "recording")
        for (task in listOf(book, audio)) {
            val partial = TransferProgress(500_000, 1_000_000)
            val paused = task.request(mobile = true, paused = partial)
            manager.enqueueUniqueWork(task.name, ExistingWorkPolicy.REPLACE, paused).await()
            manager.enqueueUniqueWork(task.name, ExistingWorkPolicy.KEEP, task.request(mobile = true)).await()
            val info = manager.getWorkInfosForUniqueWorkFlow(task.name).first().single()
            assertEquals(paused.id, info.id)
            assertTrue(DownloadWork.PAUSED in info.tags)
            assertEquals(partial, DownloadNotification.progress(info))
            assertTrue(info.constraints.requiresStorageNotLow())
            assertEquals(NetworkType.CONNECTED, info.constraints.requiredNetworkType)
            assertEquals(task == book, BookDownloadRepository.batchTag("batch") in info.tags)
            val restored = checkNotNull(DownloadWork.from(info.tags))
            assertEquals(task, restored)
            val resumed = restored.request(mobile = false)
            assertFalse(DownloadWork.PAUSED in resumed.tags)
            if (task == book) {
                assertEquals(NetworkType.CONNECTED, resumed.workSpec.constraints.requiredNetworkType)
            } else {
                assertTrue(resumed.workSpec.constraints.requiredNetworkRequest!!.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
            }
            val updated = restored.request(mobile = true, id = resumed.id)
            assertEquals(resumed.id, updated.id)
            assertNull(updated.workSpec.constraints.requiredNetworkRequest)
        }
    }

    @Test fun setPausedReplacesWorkPreservesProgressAndManagesPausedNotification() = runBlocking {
        val task = DownloadWork("book-pause", audio = "recording-pause")
        val initial = task.request(mobile = false)
        manager.enqueueUniqueWork(task.name, ExistingWorkPolicy.KEEP, initial).await()

        DownloadWork.setPaused(
            context,
            initial.id,
            paused = true,
            mobileDownloads = { false },
            titleFor = { "Dune" },
        )

        val afterPause = manager.getWorkInfosForUniqueWorkFlow(task.name).first()
        val oldInfo = manager.getWorkInfoByIdFlow(initial.id).first()
        assertTrue(oldInfo == null || oldInfo.state == WorkInfo.State.CANCELLED)
        val pausedInfo = afterPause.single { !it.state.isFinished }
        assertNotEquals(initial.id, pausedInfo.id)
        assertTrue(DownloadWork.PAUSED in pausedInfo.tags)
        assertEquals(TransferProgress(0, null), DownloadNotification.progress(pausedInfo))
        assertEquals(TransferProgress(0, 4096), DownloadNotification.progress(pausedInfo, sizeBytes = 4096))

        val shadowNotifications = Shadows.shadowOf(notifications)
        assertNotNullNotification(shadowNotifications, pausedInfo.id.hashCode())
        val posted = shadowNotifications.getNotification(pausedInfo.id.hashCode())
        // Ensure pause/resume and cancel actions carry distinct intents without mutating the first.
        assertEquals(2, posted.actions.size)
        val resumeIntent = Shadows.shadowOf(posted.actions[0].actionIntent).savedIntent
        val cancelIntent = Shadows.shadowOf(posted.actions[1].actionIntent).savedIntent
        assertFalse(resumeIntent.getBooleanExtra(DownloadNotification.CANCEL, false))
        assertTrue(cancelIntent.getBooleanExtra(DownloadNotification.CANCEL, false))

        // Idempotent when already paused.
        DownloadWork.setPaused(context, pausedInfo.id, paused = true, mobileDownloads = { false }, titleFor = { "Dune" })
        assertEquals(pausedInfo.id, manager.getWorkInfosForUniqueWorkFlow(task.name).first().single { !it.state.isFinished }.id)

        // Resuming replaces paused work with active work using current mobile policy and dismisses notification.
        DownloadWork.setPaused(
            context,
            pausedInfo.id,
            paused = false,
            mobileDownloads = { true },
            titleFor = { "Dune" },
        )

        val afterResume = manager.getWorkInfosForUniqueWorkFlow(task.name).first()
        val oldPaused = manager.getWorkInfoByIdFlow(pausedInfo.id).first()
        assertTrue(oldPaused == null || oldPaused.state == WorkInfo.State.CANCELLED)
        val resumedInfo = afterResume.single { !it.state.isFinished }
        assertNotEquals(pausedInfo.id, resumedInfo.id)
        assertFalse(DownloadWork.PAUSED in resumedInfo.tags)
        assertNull(resumedInfo.constraints.requiredNetworkRequest)
        assertEquals(NetworkType.CONNECTED, resumedInfo.constraints.requiredNetworkType)
        assertNull(shadowNotifications.getNotification(pausedInfo.id.hashCode()))
    }

    @Test fun pausedProgressKeepsKnownTotalAndFallsBackToSizeBytesWhenUnknown() = runBlocking {
        val known = DownloadWork("known-total", audio = "rec-known")
            .request(paused = TransferProgress(250, 1000))
        val unknown = DownloadWork("unknown-total", audio = "rec-unknown")
            .request(paused = TransferProgress(250, null))
        manager.enqueueUniqueWork("audio:rec-known", ExistingWorkPolicy.KEEP, known).await()
        manager.enqueueUniqueWork("audio:rec-unknown", ExistingWorkPolicy.KEEP, unknown).await()

        val knownInfo = manager.getWorkInfoByIdFlow(known.id).first()!!
        val unknownInfo = manager.getWorkInfoByIdFlow(unknown.id).first()!!
        assertEquals(TransferProgress(250, 1000), DownloadNotification.progress(knownInfo, sizeBytes = 5000))
        assertEquals(TransferProgress(250, 5000), DownloadNotification.progress(unknownInfo, sizeBytes = 5000))
    }

    @Test fun updateNetworkReleasesWifiOnlyAudiobooksAndSkipsPausedExternalAndMobileOnce() = runBlocking {
        val wifiAudio = DownloadWork("book-1", audio = "audio-wifi")
        val pausedAudio = DownloadWork("book-2", audio = "audio-paused")
        val mobileOnceAudio = DownloadWork("book-3", audio = "audio-once", mobileOnce = true)
        val externalBook = DownloadWork("drive-book", externalTag = "drive-epub-download")

        val wifiReq = wifiAudio.request(mobile = false)
        val pausedReq = pausedAudio.request(mobile = false, paused = TransferProgress(100, 1000))
        val onceReq = mobileOnceAudio.request(mobile = false)
        val externalReq = externalBook.request(mobile = false, externalWorker = BookDownloadWorker::class.java)

        manager.enqueueUniqueWork(wifiAudio.name, ExistingWorkPolicy.KEEP, wifiReq).await()
        manager.enqueueUniqueWork(pausedAudio.name, ExistingWorkPolicy.KEEP, pausedReq).await()
        manager.enqueueUniqueWork(mobileOnceAudio.name, ExistingWorkPolicy.KEEP, onceReq).await()
        manager.enqueueUniqueWork(externalBook.name, ExistingWorkPolicy.KEEP, externalReq).await()

        DownloadWork.updateNetwork(context, mobile = true)

        val wifiUpdated = manager.getWorkInfoByIdFlow(wifiReq.id).first()!!
        assertNull(wifiUpdated.constraints.requiredNetworkRequest)
        assertEquals(NetworkType.CONNECTED, wifiUpdated.constraints.requiredNetworkType)

        val pausedAfter = manager.getWorkInfoByIdFlow(pausedReq.id).first()!!
        assertTrue(DownloadWork.PAUSED in pausedAfter.tags)
        assertTrue(pausedAfter.constraints.requiredNetworkRequest!!.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))

        val onceAfter = manager.getWorkInfoByIdFlow(onceReq.id).first()!!
        assertEquals(NetworkType.CONNECTED, onceAfter.constraints.requiredNetworkType)
        assertTrue(DownloadWork.MOBILE_ONCE in onceAfter.tags)

        val externalAfter = manager.getWorkInfoByIdFlow(externalReq.id).first()!!
        assertEquals(NetworkType.UNMETERED, externalAfter.constraints.requiredNetworkType)

        // Switching back to Wi-Fi-only re-restricts the regular audiobook but leaves mobileOnce alone.
        DownloadWork.updateNetwork(context, mobile = false)

        val wifiRestored = manager.getWorkInfoByIdFlow(wifiReq.id).first()!!
        assertTrue(wifiRestored.constraints.requiredNetworkRequest!!.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
        assertEquals(NetworkType.CONNECTED, manager.getWorkInfoByIdFlow(onceReq.id).first()!!.constraints.requiredNetworkType)
        assertEquals(NetworkType.UNMETERED, manager.getWorkInfoByIdFlow(externalReq.id).first()!!.constraints.requiredNetworkType)
    }

    @Test fun updateNetworkSerializesReadsSoStaleCallCannotOverwriteNewerPolicy() = runBlocking {
        val audio = DownloadWork("book-race", audio = "audio-race")
        val req = audio.request(mobile = false)
        manager.enqueueUniqueWork(audio.name, ExistingWorkPolicy.KEEP, req).await()

        val setting = AtomicBoolean(false)
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val secondStarted = AtomicBoolean(false)
        val secondEntered = AtomicBoolean(false)

        val first = async {
            DownloadWork.updateNetwork(context) {
                val stale = setting.get()
                firstEntered.complete(Unit)
                releaseFirst.await()
                stale
            }
        }
        firstEntered.await()
        // Setting flips to true while the earlier updateNetwork holds the lock.
        setting.set(true)
        val second = async {
            secondStarted.set(true)
            DownloadWork.updateNetwork(context) {
                secondEntered.set(true)
                setting.get()
            }
        }
        yield()
        assertTrue(secondStarted.get())
        assertFalse(secondEntered.get())

        releaseFirst.complete(Unit)
        first.await()
        second.await()

        assertTrue(secondEntered.get())
        val info = manager.getWorkInfoByIdFlow(req.id).first()!!
        assertNull(info.constraints.requiredNetworkRequest)
        assertEquals(NetworkType.CONNECTED, info.constraints.requiredNetworkType)
    }

    @Test fun cancelAccountCancelsRetiringAccountsPausedBooksAndAudiobooksWithoutTouchingOthers() = runBlocking {
        val retiring = "liseursync|https://one.example|alice"
        val other = "liseursync|https://two.example|bob"

        val retiringPausedBook = DownloadWork("liseursync:book-1", accountHash = sourceOf(retiring))
        val retiringActiveBook = DownloadWork("liseursync:book-2", accountHash = sourceOf(retiring))
        val retiringAudioKey = audioKey(retiring) + "a".repeat(128)
        val retiringPausedAudio = DownloadWork("liseursync:book-1", audio = retiringAudioKey)

        val otherPausedBook = DownloadWork("liseursync:book-3", accountHash = sourceOf(other))
        val otherAudioKey = audioKey(other) + "b".repeat(128)
        val otherPausedAudio = DownloadWork("liseursync:book-3", audio = otherAudioKey)
        val browseBook = DownloadWork("browse:2:liseursync:book-4", accountHash = sourceOf(retiring))
        val externalBook = DownloadWork("drive:book-5", externalTag = "drive-epub-download")

        val retiringBookReq = retiringPausedBook.request(paused = TransferProgress(10, 100))
        val retiringActiveReq = retiringActiveBook.request()
        val retiringAudioReq = retiringPausedAudio.request(paused = TransferProgress(20, 200))
        val otherBookReq = otherPausedBook.request(paused = TransferProgress(30, 300))
        val otherAudioReq = otherPausedAudio.request(paused = TransferProgress(40, 400))
        val browseReq = browseBook.request(paused = TransferProgress(50, 500))
        val externalReq = externalBook.request(externalWorker = BookDownloadWorker::class.java)

        manager.enqueueUniqueWork(retiringPausedBook.name, ExistingWorkPolicy.KEEP, retiringBookReq).await()
        manager.enqueueUniqueWork(retiringActiveBook.name, ExistingWorkPolicy.KEEP, retiringActiveReq).await()
        manager.enqueueUniqueWork(retiringPausedAudio.name, ExistingWorkPolicy.KEEP, retiringAudioReq).await()
        manager.enqueueUniqueWork(otherPausedBook.name, ExistingWorkPolicy.KEEP, otherBookReq).await()
        manager.enqueueUniqueWork(otherPausedAudio.name, ExistingWorkPolicy.KEEP, otherAudioReq).await()
        manager.enqueueUniqueWork(browseBook.name, ExistingWorkPolicy.KEEP, browseReq).await()
        manager.enqueueUniqueWork(externalBook.name, ExistingWorkPolicy.KEEP, externalReq).await()

        DownloadNotification(context, retiringBookReq.id, "Book 1", audio = false).paused(TransferProgress(10, 100))
        DownloadNotification(context, retiringAudioReq.id, "Audio 1", audio = true).paused(TransferProgress(20, 200))
        DownloadNotification(context, otherBookReq.id, "Book 3", audio = false).paused(TransferProgress(30, 300))

        DownloadWork.cancelAccount(context, retiring)

        assertEquals(WorkInfo.State.CANCELLED, manager.getWorkInfoByIdFlow(retiringBookReq.id).first()!!.state)
        assertEquals(WorkInfo.State.CANCELLED, manager.getWorkInfoByIdFlow(retiringActiveReq.id).first()!!.state)
        assertEquals(WorkInfo.State.CANCELLED, manager.getWorkInfoByIdFlow(retiringAudioReq.id).first()!!.state)

        assertEquals(WorkInfo.State.ENQUEUED, manager.getWorkInfoByIdFlow(otherBookReq.id).first()!!.state)
        assertEquals(WorkInfo.State.ENQUEUED, manager.getWorkInfoByIdFlow(otherAudioReq.id).first()!!.state)
        assertEquals(WorkInfo.State.ENQUEUED, manager.getWorkInfoByIdFlow(browseReq.id).first()!!.state)
        assertEquals(WorkInfo.State.ENQUEUED, manager.getWorkInfoByIdFlow(externalReq.id).first()!!.state)

        val shadowNotifications = Shadows.shadowOf(notifications)
        assertNull(shadowNotifications.getNotification(retiringBookReq.id.hashCode()))
        assertNull(shadowNotifications.getNotification(retiringAudioReq.id.hashCode()))
        assertNotNullNotification(shadowNotifications, otherBookReq.id.hashCode())
    }

    @Test fun cancelAudioCancelAndCancelByTagStopWorkDismissPausedNotificationsAndDiscardPartial() = runBlocking {
        val shadowNotifications = Shadows.shadowOf(notifications)

        // cancelAudio
        val audio = DownloadWork("audio-book", audio = "audio-key-1")
        val audioReq = audio.request(paused = TransferProgress(100, 1000))
        manager.enqueueUniqueWork(audio.name, ExistingWorkPolicy.KEEP, audioReq).await()
        DownloadNotification(context, audioReq.id, "Audio", audio = true).paused(TransferProgress(100, 1000))
        var discarded: Pair<String, String>? = null
        DownloadWork.cancelAudio(context, audioReq.id) { book, key -> discarded = book to key }
        assertEquals(WorkInfo.State.CANCELLED, manager.getWorkInfoByIdFlow(audioReq.id).first()!!.state)
        assertNull(shadowNotifications.getNotification(audioReq.id.hashCode()))
        assertEquals("audio-book" to "audio-key-1", discarded)

        // cancel(name)
        val single = DownloadWork("single-book")
        val singleReq = single.request(paused = TransferProgress(50, 500))
        manager.enqueueUniqueWork(single.name, ExistingWorkPolicy.KEEP, singleReq).await()
        DownloadNotification(context, singleReq.id, "Single", audio = false).paused(TransferProgress(50, 500))
        DownloadWork.cancel(context, single.name)
        assertEquals(WorkInfo.State.CANCELLED, manager.getWorkInfoByIdFlow(singleReq.id).first()!!.state)
        assertNull(shadowNotifications.getNotification(singleReq.id.hashCode()))

        // cancelByTag
        val batch1 = DownloadWork("batch-book-1", batch = "batch-42")
        val batch2 = DownloadWork("batch-book-2", batch = "batch-42")
        val req1 = batch1.request(paused = TransferProgress(10, 100))
        val req2 = batch2.request()
        manager.enqueueUniqueWork(batch1.name, ExistingWorkPolicy.KEEP, req1).await()
        manager.enqueueUniqueWork(batch2.name, ExistingWorkPolicy.KEEP, req2).await()
        DownloadNotification(context, req1.id, "Batch 1", audio = false).paused(TransferProgress(10, 100))

        val cancelled = DownloadWork.cancelByTag(context, BookDownloadRepository.batchTag("batch-42"))
        assertEquals(setOf(req1.id, req2.id), cancelled.map { it.id }.toSet())
        assertEquals(WorkInfo.State.CANCELLED, manager.getWorkInfoByIdFlow(req1.id).first()!!.state)
        assertEquals(WorkInfo.State.CANCELLED, manager.getWorkInfoByIdFlow(req2.id).first()!!.state)
        assertNull(shadowNotifications.getNotification(req1.id.hashCode()))
    }

    private fun assertNotNullNotification(
        shadow: org.robolectric.shadows.ShadowNotificationManager,
        id: Int,
    ) {
        assertTrue("Expected notification $id to be posted", shadow.getNotification(id) != null)
    }
}
