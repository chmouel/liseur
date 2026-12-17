package com.chmouel.liseur.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.chmouel.liseur.data.settings.AppSettingsRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MobileDownloadPromptTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun onlyFirstManualCellularSelectionCanUseOnce() = runTest {
        val store = PreferenceDataStoreFactory.create { folder.newFile("app.preferences_pb") }
        val settings = AppSettingsRepository(store)
        var cellular = false
        val prompt = MobileDownloadPrompt(settings, { cellular }) { error("Unexpected opt-in") }
        assertEquals(DownloadNetwork.WIFI, prompt.forRequest())
        cellular = true
        assertNull(settings.mobileDownloadPreference())
        val dismissed = async { prompt.forRequest() }
        prompt.question.filterNotNull().first().complete(null)
        assertEquals(DownloadNetwork.WIFI, dismissed.await())
        assertNull(settings.mobileDownloadPreference())
        val first = async { prompt.forRequest() }
        val answer = prompt.question.filterNotNull().first()
        val second = async { prompt.forRequest() }
        answer.complete(DownloadNetwork.ONCE)
        assertEquals(DownloadNetwork.ONCE, first.await())
        assertEquals(DownloadNetwork.WIFI, second.await())
        assertFalse(settings.current().mobileDownloads)
        assertNull(prompt.question.value)
    }

    @Test fun wifiAndAlwaysAreRememberedAcrossLaunches() = runTest {
        for (choice in listOf(DownloadNetwork.WIFI, DownloadNetwork.ALWAYS)) {
            val store = PreferenceDataStoreFactory.create { folder.newFile("$choice.preferences_pb") }
            var released = 0
            fun prompt() = MobileDownloadPrompt(AppSettingsRepository(store), { true }) { released++ }
            val initial = prompt()
            val request = async { initial.forRequest() }
            initial.question.filterNotNull().first().complete(choice)
            assertEquals(choice, request.await())
            assertEquals(choice, prompt().forRequest())
            assertEquals(if (choice == DownloadNetwork.ALWAYS) 1 else 0, released)
        }
    }
}
