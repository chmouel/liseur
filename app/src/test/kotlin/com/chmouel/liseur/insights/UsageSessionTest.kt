package com.chmouel.liseur.insights

import com.chmouel.liseur.readaloud.ReadAloudNotice
import com.chmouel.liseur.readaloud.readAloudReporter
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class UsageSessionTest {
    @Test fun noisyActionsCanReturnOnAnotherUtcDayWithoutRecreatingTheReader() {
        var now = 86_399_000L
        val usage = DailyUsage { now }
        assertTrue(usage.accept("navigation"))
        repeat(100) { assertFalse(usage.accept("navigation")) }
        assertTrue(usage.accept("translation"))
        now += 1_000
        assertTrue(usage.accept("navigation"))
        assertFalse(usage.accept("navigation"))
    }

    @Test fun playbackStartsOnlyOnceAndExcludesPausesAndBuffering() {
        var now = 0L
        var starts = 0
        val durations = mutableListOf<String>()
        val session = ListeningUsage({ starts++ }, durations::add, { now })
        session.playing(false)
        assertFalse(session.hasPlayed)
        now += 900_000 // Preparing does not count.
        session.playing(true)
        assertTrue(session.hasPlayed)
        now += 150_000
        session.playing(true) // Player callbacks, seeks and chapter boundaries.
        session.playing(false)
        now += 1_800_000 // Pause / buffering does not count.
        session.playing(true)
        now += 160_000
        session.close()
        session.close()
        session.playing(true)
        assertEquals(1, starts)
        assertEquals(listOf("5_to_15_min"), durations)
    }

    @Test fun failedPreparationAndPausedRestoresAreNotListens() {
        var events = 0
        val session = ListeningUsage({ events++ }, { events++ }, { 0 })
        session.playing(false)
        session.close()
        assertEquals(0, events)
        assertFalse(session.hasPlayed)
    }

    @Test fun syncSuppressesNoWorkAndRepeatedFailuresButKeepsRecovery() {
        var now = 0L
        val sync = SyncUsage { now }
        assertFalse(sync.accept(UsageEvent.POSITION_SYNC_STARTED))
        assertFalse(sync.accept(UsageEvent.POSITION_SYNC_NOT_APPLICABLE))
        repeat(1870) { i -> assertEquals(i == 0, sync.accept(UsageEvent.POSITION_SYNC_AUTH_FAILED, "auth")) }
        assertTrue(sync.accept(UsageEvent.POSITION_SYNC_NETWORK_FAILED, "network"))
        now = 6 * 60 * 60_000L
        assertTrue(sync.accept(UsageEvent.POSITION_SYNC_AUTH_FAILED, "auth"))
        assertTrue(sync.accept(UsageEvent.POSITION_SYNC_SUCCEEDED))
        assertTrue(sync.accept(UsageEvent.POSITION_SYNC_AUTH_FAILED, "auth"))
    }

    @Test fun independentSyncProvidersAndCategoriesDoNotHideEachOther() {
        val sync = SyncUsage { 0 }
        assertTrue(sync.accept(UsageEvent.DRIVE_SYNC_FAILED, "auth"))
        assertTrue(sync.accept(UsageEvent.DRIVE_SYNC_FAILED, "network"))
        assertTrue(sync.accept(UsageEvent.POSITION_SYNC_AUTH_FAILED, "auth"))
        sync.accept(UsageEvent.POSITION_SYNC_SUCCEEDED)
        assertFalse(sync.accept(UsageEvent.DRIVE_SYNC_FAILED, "auth"))
        sync.accept(UsageEvent.DRIVE_SYNC_SUCCEEDED)
        assertTrue(sync.accept(UsageEvent.DRIVE_SYNC_FAILED, "auth"))
    }

    @Test fun durationBoundariesAreCoarseAndStable() {
        assertEquals("under_5_min", durationBucket(299_999))
        assertEquals("5_to_15_min", durationBucket(300_000))
        assertEquals("15_to_30_min", durationBucket(900_000))
        assertEquals("30_plus_min", durationBucket(1_800_000))
    }

    @Test fun readAloudFailuresAreBoundedWithinTheSessionAndKeepRecovery() {
        val events = mutableListOf<UsageEvent>()
        val reporting = object : UsageReporting {
            override val enabled = MutableStateFlow(true)
            override suspend fun setEnabled(enabled: Boolean) { this.enabled.value = enabled }
            override fun capture(event: UsageEvent, properties: Map<String, String>) { events += event }
            override fun beginSession(properties: Map<String, String>): (UsageEvent) -> Unit = { capture(it, properties) }
        }
        val report = reporting.readAloudReporter()
        repeat(30) { report(ReadAloudNotice.Network) }
        report(ReadAloudNotice.InvalidKey)
        report(null)
        report(null)
        assertEquals(listOf(UsageEvent.READ_ALOUD_NETWORK_FAILED, UsageEvent.READ_ALOUD_AUTH_FAILED,
            UsageEvent.READ_ALOUD_COMPLETED), events)
    }
}
