package com.chmouel.liseur.translate

import com.chmouel.liseur.R

internal fun wholeBookPauseReason(reason: String?): Int = when (reason?.substringBefore('@')) {
    "stale_estimate" -> R.string.edition_stale
    "source_changed" -> R.string.edition_changed
    "archive" -> R.string.whole_book_file_unsupported
    "full" -> R.string.edition_full
    "refused" -> R.string.edition_refused
    "empty", "truncated", "malformed" -> R.string.edition_response
    "settings_changed" -> R.string.whole_book_settings_changed
    "not_downloaded" -> R.string.translation_download
    "unsupported" -> R.string.edition_failed
    "device_failed" -> R.string.translation_device_failed
    "network" -> R.string.whole_book_reason_network
    "timeout" -> R.string.whole_book_reason_timeout
    "interrupted" -> R.string.whole_book_reason_interrupted
    "storage" -> R.string.whole_book_reason_storage
    else -> when (wholeBookPauseCode(reason)) {
        401, 403 -> R.string.edition_auth
        402 -> R.string.edition_credit
        else -> when (reason?.substringBefore(':')) {
            "settings_changed" -> R.string.whole_book_settings_changed
            "cache_only_interrupted" -> R.string.whole_book_reason_interrupted
            "auth" -> R.string.edition_auth
            "rate_limited" -> R.string.whole_book_reason_rate
            "service" -> R.string.whole_book_reason_service
            else -> R.string.whole_book_paused
        }
    }
}

/** The HTTP status a service or rate-limit pause kept, as in `service:503` or `rate_limited:402`. */
internal fun wholeBookPauseCode(reason: String?): Int? =
    reason?.takeIf { it.startsWith("auth:") || it.startsWith("service:") || it.startsWith("rate_limited:") }?.split(':')?.getOrNull(1)?.toIntOrNull()

internal fun retryDeadline(reason: String?): Long =
    if (reason != null && (reason.startsWith("cache_only_interrupted:") || reason.startsWith("settings_changed:")))
        reason.substringAfter(':').toLongOrNull() ?: 0L
    else reason?.takeIf { wholeBookPauseCode(it) != null }?.split(':')?.getOrNull(2)?.toLongOrNull() ?: 0L
