package com.chmouel.liseur.ui.library

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.chmouel.liseur.data.db.SupportReading
import java.time.LocalTime
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RatingPromptTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val evening = LocalTime.of(18, 0)
    private val sessionWindow = 2L..3L
    private val reading = listOf(
        SupportReading("first", 2.hours.inWholeMilliseconds, 1),
        SupportReading("second", 3.hours.inWholeMilliseconds, 2),
    )

    @Test
    fun `five hours across books qualifies from six in the evening until midnight`() {
        assertNull(ratingMilestoneHours(reading, evening.minusSeconds(1), sessionWindow))
        assertEquals(5, ratingMilestoneHours(reading, evening, sessionWindow))
        assertEquals(5, ratingMilestoneHours(reading, LocalTime.MAX, sessionWindow))
        assertNull(ratingMilestoneHours(reading, LocalTime.MIDNIGHT, sessionWindow))
    }

    @Test
    fun `an older milestone alone cannot trigger a request after a failed book open`() {
        assertNull(ratingMilestoneHours(reading, evening, 3L..4L))
    }

    @Test
    fun `the heading counts all completed hours even after a day of reading`() {
        val history = reading + SupportReading("third", 24.hours.inWholeMilliseconds - 1, 3)
        assertEquals(28, ratingMilestoneHours(history, evening, sessionWindow))
    }

    @Test
    fun `showing the sheet once is enough even without an answer`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            folder.newFile("rating.preferences_pb")
        }
        assertTrue(store.claimRatingPrompt())
        assertFalse(store.claimRatingPrompt())
    }

    @Test
    fun `almost five hours does not qualify`() {
        val short = listOf(SupportReading("first", 5.hours.inWholeMilliseconds - 1, 2))
        assertNull(ratingMilestoneHours(short, evening, sessionWindow))
    }
}
