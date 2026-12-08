package com.chmouel.liseur.insights

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingSessionEventTest {
    @Test
    fun `duration buckets use exclusive upper bounds`() {
        assertEquals(UsageEvent.READING_SESSION_UNDER_5_MIN, readingSessionEvent(299_999))
        assertEquals(UsageEvent.READING_SESSION_5_TO_15_MIN, readingSessionEvent(300_000))
        assertEquals(UsageEvent.READING_SESSION_5_TO_15_MIN, readingSessionEvent(899_999))
        assertEquals(UsageEvent.READING_SESSION_15_TO_30_MIN, readingSessionEvent(900_000))
        assertEquals(UsageEvent.READING_SESSION_15_TO_30_MIN, readingSessionEvent(1_799_999))
        assertEquals(UsageEvent.READING_SESSION_30_PLUS_MIN, readingSessionEvent(1_800_000))
    }
}
