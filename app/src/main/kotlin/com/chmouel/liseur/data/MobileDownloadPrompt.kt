package com.chmouel.liseur.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.chmouel.liseur.data.settings.AppSettingsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class DownloadNetwork { WIFI, ONCE, ALWAYS }

/** Only an explicit audiobook download can prompt for cellular access. */
internal class MobileDownloadPrompt(
    private val settings: AppSettingsRepository,
    private val cellular: () -> Boolean,
    private val enableQueued: suspend () -> Unit,
) {
    private val requests = Mutex()
    private val pending = MutableStateFlow<CompletableDeferred<DownloadNetwork?>?>(null)
    val question = pending.asStateFlow()

    suspend fun forRequest(): DownloadNetwork = requests.withLock {
        when (settings.mobileDownloadPreference()) {
            true -> return DownloadNetwork.ALWAYS
            false -> return DownloadNetwork.WIFI
            null -> if (!cellular()) return DownloadNetwork.WIFI
        }
        val answer = CompletableDeferred<DownloadNetwork?>()
        pending.value = answer
        try {
            val choice = answer.await() ?: return DownloadNetwork.WIFI
            settings.setMobileDownloads(choice == DownloadNetwork.ALWAYS)
            if (choice == DownloadNetwork.ALWAYS) enableQueued()
            choice
        } finally {
            pending.value = null
        }
    }
}

internal fun Context.onCellular(): Boolean {
    val manager = getSystemService(ConnectivityManager::class.java)
    val network = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
    return network.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
        !network.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
}
