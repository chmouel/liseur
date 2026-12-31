package com.chmouel.liseur.translate

import com.chmouel.liseur.insights.UsageEvent
import com.chmouel.liseur.insights.UsageReporting
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class PassageReporterTest {
    private class Reports : UsageReporting {
        override val enabled = MutableStateFlow(true)
        val events = mutableListOf<Pair<UsageEvent, Map<String, String>>>()
        override suspend fun setEnabled(enabled: Boolean) { this.enabled.value = enabled }
        override fun capture(event: UsageEvent, properties: Map<String, String>) { events += event to properties }
        override fun beginSession(properties: Map<String, String>): (UsageEvent) -> Unit = { capture(it, properties) }
    }

    @Test fun readerTranslationReportsTheActualProviderAndOneRequest() {
        val reports = Reports()
        val outcome = reports.passageReporter("device", false)
        outcome(null)
        assertEquals(listOf(UsageEvent.TRANSLATION_REQUESTED, UsageEvent.PASSAGE_TRANSLATION_SUCCEEDED), reports.events.map { it.first })
        reports.events.forEach {
            assertEquals(mapOf("translation_provider" to "device", "purpose" to "user", "scope" to "passage"), it.second)
        }
    }

    @Test fun configurationTestsCannotBeMistakenForReaderTranslations() {
        val reports = Reports()
        reports.passageReporter("custom", true)(null)
        assertTrue(reports.events.all { it.second["purpose"] == "test" })
    }
}
