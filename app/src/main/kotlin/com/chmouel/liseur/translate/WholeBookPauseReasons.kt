package com.chmouel.liseur.translate

import com.chmouel.liseur.R

internal fun wholeBookPauseReason(reason: String?): Int = when (reason) {
    "settings_changed" -> R.string.whole_book_settings_changed
    "not_downloaded" -> R.string.translation_download
    "unsupported" -> R.string.edition_failed
    "device_failed" -> R.string.translation_device_failed
    "network" -> R.string.whole_book_reason_network
    "timeout" -> R.string.whole_book_reason_timeout
    "interrupted" -> R.string.whole_book_reason_interrupted
    "storage" -> R.string.whole_book_reason_storage
    else -> when (reason?.substringBefore(':')) {
        "rate_limited" -> R.string.whole_book_reason_rate
        "service" -> R.string.whole_book_reason_service
        else -> R.string.whole_book_paused
    }
}

/** The HTTP status a service or rate-limit pause kept, as in `service:503` or `rate_limited:402`. */
internal fun wholeBookPauseCode(reason: String?): Int? =
    reason?.takeIf { it.startsWith("service:") || it.startsWith("rate_limited:") }?.split(':')?.getOrNull(1)?.toIntOrNull()
