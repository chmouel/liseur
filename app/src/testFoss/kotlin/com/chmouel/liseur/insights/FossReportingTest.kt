package com.chmouel.liseur.insights

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.providers.flavorSettingsEntries
import com.chmouel.liseur.ui.settings.search.SettingsEntries
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class FossReportingTest {
    @Test fun previousOptInCannotEnableReporting() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        File(context.noBackupFilesDir, "usage-reporting").writeText(
            "true\n00000000-0000-0000-0000-000000000001\ntrue",
        )
        val reporting = createUsageReporting(context)
        assertFalse(reporting.enabled.value)
        reporting.setEnabled(true)
        UsageEvent.entries.forEach { event ->
            reporting.capture(event, mapOf("source" to "embedded"))
            reporting.beginSession(mapOf("duration_bucket" to "30_plus_min"))(event)
        }
        assertFalse(File(context.noBackupFilesDir, "usage-reporting-queue").exists())
        assertFalse(reporting.enabled.value)
        assertFalse(SettingsEntries.all(flavorSettingsEntries).any { it.key == "usage_reporting" })
        assertTrue(runCatching { Class.forName("com.posthog.PostHog") }.exceptionOrNull() is ClassNotFoundException)
    }
}
