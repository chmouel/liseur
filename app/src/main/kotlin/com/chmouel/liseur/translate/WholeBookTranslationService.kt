package com.chmouel.liseur.translate

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.chmouel.liseur.LiseurApplication
import com.chmouel.liseur.MainActivity
import com.chmouel.liseur.R
import com.chmouel.liseur.ui.settings.AppLocales
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WholeBookTranslationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var worker: Job? = null
    // A finished run frees its slot before onDestroy; a newer run must not be stopped by this instance.
    private var owned: WholeBookRun? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val coordinator get() = (application as LiseurApplication).container.wholeBookTranslations

    // Below Android 13 a service's resources follow the system language, not the app's.
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocales.overrideConfiguration(newBase)?.let(newBase::createConfigurationContext) ?: newBase)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.whole_book_notification_channel), NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == PAUSE) {
            coordinator.stopActive()
            stopSelf()
            return START_NOT_STICKY
        }
        if (worker?.isActive == true) return START_NOT_STICKY
        val run = coordinator.takePending()
        if (run == null) {
            // Even a cancelled start must meet startForegroundService's promotion deadline.
            promote(notification("", 0, 0))
            stopSelf()
            return START_NOT_STICKY
        }
        val preview = run.preview
        owned = run
        promote(notification(preview.title, 0, preview.total))
        val held = getSystemService(PowerManager::class.java).newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "$packageName:whole-book-translation",
        ).apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1_000L)
        }
        synchronized(this) { wakeLock = held }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var lastNotification = 0L
            var lastStage: Int? = null
            try {
                coordinator.execute(preview, run.report, run.attempt) { done, total ->
                    val now = SystemClock.elapsedRealtime()
                    val allowed = Build.VERSION.SDK_INT < 33 ||
                        ContextCompat.checkSelfPermission(this@WholeBookTranslationService, Manifest.permission.POST_NOTIFICATIONS) ==
                        PackageManager.PERMISSION_GRANTED
                    if (allowed && (lastStage != coordinator.stage.value || done == total || now - lastNotification >= 500)) {
                        lastStage = coordinator.stage.value
                        getSystemService(NotificationManager::class.java).notify(ID, notification(preview.title, done, total))
                        lastNotification = now
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("WholeBookTranslation", "Could not persist job state: ${e.javaClass.simpleName}")
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@WholeBookTranslationService, R.string.whole_book_notification_paused, Toast.LENGTH_LONG).show()
                }
            }
        }
        job.invokeOnCompletion {
            releaseWakeLock(held)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelfResult(startId)
            coordinator.release(run)
        }
        worker = job
        coordinator.attachCancellation(run) { job.cancel() }
        job.start()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        owned?.let { coordinator.stopActive("timeout", it) }
        releaseWakeLock()
        stopSelf()
    }

    // Android 15 calls this one; only Android 16 knows the two-argument form.
    override fun onTimeout(startId: Int) {
        onTimeout(startId, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    override fun onDestroy() {
        owned?.let { coordinator.stopActive("interrupted", it) }
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    // The worker's completion runs off the main thread, racing onTimeout and onDestroy.
    private fun releaseWakeLock(lock: PowerManager.WakeLock? = null) {
        synchronized(this) {
            val held = lock ?: wakeLock ?: return
            if (held.isHeld) held.release()
            if (wakeLock === held) wakeLock = null
        }
    }

    private fun promote(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ID, notification)
    }

    private fun notification(title: String, done: Int, total: Int): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).putExtra("edition_job", owned?.preview?.bookUrl),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pause = PendingIntent.getService(
            this, 0, Intent(this, WholeBookTranslationService::class.java).setAction(PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, getString(R.string.whole_book_notification_pause), pause)
        return configureWholeBookNotification(
            builder = builder,
            title = title,
            fallbackTitle = getString(R.string.whole_book_notification_channel),
            progressText = listOfNotNull(coordinator.stage.value?.let { getString(it) },
                getString(R.string.whole_book_notification_progress, done, total)).joinToString(" · "),
            done = done,
            total = total,
        ).build()
    }

    private companion object {
        const val CHANNEL = "whole-book-translation"
        const val ID = 8301
        const val PAUSE = "com.chmouel.liseur.translate.PAUSE_WHOLE_BOOK"
    }
}

internal fun wholeBookProgressSubText(done: Int, total: Int): String? =
    if (total > 0 && done in 0..total) "${(done * 100) / total}%" else null

internal fun configureWholeBookNotification(
    builder: NotificationCompat.Builder,
    title: String,
    fallbackTitle: String,
    progressText: String,
    done: Int,
    total: Int,
): NotificationCompat.Builder = builder
    .setContentTitle(title.ifBlank { fallbackTitle })
    .setContentText(progressText)
    .setSubText(wholeBookProgressSubText(done, total))
    .setProgress(total, done, total == 0)
    .setCategory(NotificationCompat.CATEGORY_PROGRESS)
