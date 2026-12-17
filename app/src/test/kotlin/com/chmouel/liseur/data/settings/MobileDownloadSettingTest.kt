package com.chmouel.liseur.data.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MobileDownloadSettingTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun consentIsRememberedAcrossInstances() = runTest {
        val store = PreferenceDataStoreFactory.create { folder.newFile("mobile_downloads.preferences_pb") }
        val setting = MobileDownloadSetting(store)
        assertNull(setting.current())
        setting.set(true)
        assertTrue(MobileDownloadSetting(store).enabled.first() == true)
        MobileDownloadSetting(store).set(false)
        assertFalse(MobileDownloadSetting(store).current()!!)
        assertEquals(false, MobileDownloadSetting(store).enabled.first())
    }
}
