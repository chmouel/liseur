package com.chmouel.liseur.translate

import com.chmouel.liseur.R
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the pause-reason vocabulary together: what execute keeps for an
 * exception, what resumable lets go on from, and what the sheet's pause
 * banner and error code read back. A typo on any side silently breaks
 * the resume path.
 */
class WholeBookPauseReasonsTest {
    /** Every exception shape execute's catch can see, with the reason it must keep. */
    private val reasons = listOf(
        StaleEstimate() to "stale_estimate",
        TranslationError.Changed() to "settings_changed",
        TranslationError.SettingsChanged() to "settings_changed",
        TranslationError.Network(IOException("offline")) to "network",
        TranslationError.RateLimited(429) to "rate_limited:429",
        TranslationError.RateLimited(402) to "rate_limited:402",
        TranslationError.Service(503) to "service:503",
        TranslationError.Service(401) to "service:401",
        TranslationError.Refused() to "refused",
        TranslationError.InvalidKey(401) to "auth:401",
        PassageFailure(TranslationError.Truncated(), 3, 32) to "truncated@3@32",
        PassageFailure(TranslationError.Malformed("missing line"), 3, 32, 38) to "malformed@3@32–38",
        IOException("disk full") to "storage",
    )

    @Test
    fun `every pausing exception keeps the reason it should`() {
        reasons.forEach { (error, reason) ->
            assertEquals("$error", reason, wholeBookPauseReasonFor(error))
        }
    }

    @Test
    fun `every kept reason is classified for resuming`() {
        // A passing trouble goes on alone; anything the reader or the
        // settings must settle needs the check first.
        val automatic = listOf(
            "network" to true,
            "rate_limited:429" to true,
            "rate_limited:402" to false,
            "service:503" to true,
            "service:408" to true,
            "service:401" to false,
            "service" to false,
            "settings_changed" to false,
            "storage" to false,
        )
        automatic.forEach { (reason, expected) ->
            assertEquals(reason, expected, resumable(reason))
        }
        reasons.forEach { (_, reason) ->
            if (reason !in listOf("network", "rate_limited:429", "service:503")) assertFalse(resumable(reason))
        }
    }

    @Test
    fun `a rate limit that asked to wait longer resumes alone only once the wait is over`() {
        val error = TranslationError.RateLimited(429).retryingAfter("3600", now = 1_000)
        val reason = wholeBookPauseReasonFor(error, now = 1_000)
        assertEquals("rate_limited:429:3601000", reason)
        assertFalse(resumable(reason, now = 3_600_999))
        assertTrue(resumable(reason, now = 3_601_000))
        assertEquals(429, wholeBookPauseCode(reason))
        assertEquals(R.string.whole_book_reason_rate, wholeBookPauseReason(reason))
    }

    @Test
    fun `a failing server that asked to wait longer resumes alone only once the wait is over`() {
        val reason = wholeBookPauseReasonFor(TranslationError.Service(503).retryingAfter("3600", now = 1_000), now = 1_000)
        assertEquals("service:503:3601000", reason)
        assertFalse(resumable(reason, now = 3_600_999))
        assertTrue(resumable(reason, now = 3_601_000))
        assertEquals(503, wholeBookPauseCode(reason))
        assertEquals(R.string.whole_book_reason_service, wholeBookPauseReason(reason))
        // A deadline never makes a reader-only pause resume alone.
        assertFalse(resumable("service:401:0", now = 1_000))
    }

    @Test
    fun `the sheet names every kept reason and reads back its HTTP code`() {
        val labels = listOf(
            "stale_estimate" to R.string.edition_stale,
            "settings_changed:5000" to R.string.whole_book_settings_changed,
            "cache_only_interrupted:5000" to R.string.whole_book_reason_interrupted,
            "settings_changed" to R.string.whole_book_settings_changed,
            "network" to R.string.whole_book_reason_network,
            "rate_limited:429" to R.string.whole_book_reason_rate,
            "service:503" to R.string.whole_book_reason_service,
            "service" to R.string.whole_book_reason_service,
            "storage" to R.string.whole_book_reason_storage,
            // Written by the timeout and the killed-app paths, not by execute's mapping.
            "timeout" to R.string.whole_book_reason_timeout,
            "interrupted" to R.string.whole_book_reason_interrupted,
        )
        labels.forEach { (reason, label) ->
            assertEquals(reason, label, wholeBookPauseReason(reason))
        }
        for (reason in listOf("stale_estimate", "settings_changed:5000", "cache_only_interrupted:5000")) {
            assertEquals(reason, if (reason == "stale_estimate") 0L else 5000L, retryDeadline(reason))
            assertFalse(reason, resumable(reason, now = 5001))
            assertNull(wholeBookPauseCode(reason))
        }
        // Only a service or rate-limit pause keeps the HTTP status it failed on.
        listOf(
            "rate_limited:429" to 429,
            "rate_limited:402" to 402,
            "service:503" to 503,
            "service:408" to 408,
            "service:401" to 401,
        ).forEach { (reason, code) ->
            assertEquals(reason, code, wholeBookPauseCode(reason))
        }
        listOf("settings_changed", "network", "service", "storage", "timeout", "interrupted", null)
            .forEach { reason -> assertEquals("$reason", null, wholeBookPauseCode(reason)) }
    }
}
