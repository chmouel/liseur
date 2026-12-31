package com.chmouel.liseur.insights

/** Only these coarse categories may leave the device; callers never supply content. */
internal object UsageProperties {
    private val toggle = setOf("enabled", "disabled")
    val values = mapOf(
        "drive_state" to setOf("active", "configured", "disconnected"),
        "hardcover_state" to setOf("active", "disconnected"),
        "purpose" to setOf("user", "test"),
        "scope" to setOf("passage", "page", "whole_book", "annotations", "vocabulary"),
        "source" to setOf("streamed", "downloaded", "embedded", "local", "share", "remote", "google_drive"),
        "format" to setOf("epub", "pdf", "comic", "text", "other"),
        "kind" to setOf("ebook", "audiobook"),
        "duration_bucket" to setOf("under_5_min", "5_to_15_min", "15_to_30_min", "30_plus_min"),
        "outcome" to setOf("network", "auth", "service", "format", "other", "progress", "status", "rating", "review"),
        "progression" to setOf("manual", "automatic", "both"),
        "narration" to setOf("none", "read_aloud", "audiobook"),
        "surface" to setOf("corner", "footer"),
        "action" to setOf("reading", "navigation", "annotation", "appearance", "listening", "translation", "other"),
        "layout" to setOf("paginated", "scrolling"),
        "sample" to toggle, "embedded_narration" to toggle, "translated" to toggle,
        "sentence_pauses" to toggle, "skipped_words" to toggle,
    )
}

internal fun durationBucket(ms: Long): String = when {
    ms < 300_000 -> "under_5_min"
    ms < 900_000 -> "5_to_15_min"
    ms < 1_800_000 -> "15_to_30_min"
    else -> "30_plus_min"
}

/** Bound noisy UI actions while allowing return usage in a long-lived reader. */
internal class DailyUsage(private val now: () -> Long = System::currentTimeMillis) {
    private val days = mutableMapOf<String, Long>()
    fun accept(category: String): Boolean {
        val day = now() / 86_400_000L
        if (days[category] == day) return false
        days[category] = day
        return true
    }
}

/** A playback object owns one session. Only actual playing time advances it. */
internal class ListeningUsage(
    private val start: () -> Unit,
    private val finish: (String) -> Unit,
    private val now: () -> Long,
) {
    private var started = false
    private var ended = false
    private var since: Long? = null
    private var elapsed = 0L
    val hasPlayed: Boolean get() = started

    fun playing(value: Boolean) {
        if (ended) return
        val at = now()
        since?.let { elapsed += (at - it).coerceAtLeast(0) }
        since = if (value) at else null
        if (value && !started) {
            started = true
            start()
        }
    }

    fun close() {
        if (ended) return
        playing(false)
        ended = true
        if (started) finish(durationBucket(elapsed))
    }
}

/** First failure per category per six hours, plus immediate recovery. No sync behaviour changes. */
internal class SyncUsage(private val now: () -> Long) {
    private val failures = mutableMapOf<Pair<String, String>, Long>()
    @Synchronized fun accept(event: UsageEvent, category: String = "other"): Boolean {
        val key = event.feature to category
        if (event == UsageEvent.POSITION_SYNC_NOT_APPLICABLE || event == UsageEvent.POSITION_SYNC_STARTED) return false
        if (event.wireName.endsWith("succeeded") || event.wireName.endsWith("completed")) {
            failures.keys.removeAll { it.first == event.feature }
            return true
        }
        if (!event.wireName.endsWith("failed")) return true
        val at = now()
        val previous = failures[key]
        if (previous != null && at - previous < 6 * 60 * 60_000L) return false
        failures[key] = at
        return true
    }
}

internal fun UsageReporting.listeningUsage(
    start: UsageEvent,
    session: UsageEvent,
    properties: Map<String, String>,
    now: () -> Long,
    onStarted: () -> Unit = {},
): ListeningUsage {
    val report = beginSession(properties)
    val durations = UsageProperties.values.getValue("duration_bucket").associateWith {
        beginSession(properties + ("duration_bucket" to it))
    }
    return ListeningUsage({ report(start); onStarted() }, { durations.getValue(it)(session) }, now)
}

internal fun syncFailureCategory(reason: com.chmouel.liseur.data.remote.SyncFailure): String = when (reason) {
    com.chmouel.liseur.data.remote.SyncFailure.Unauthorised, com.chmouel.liseur.data.remote.SyncFailure.Forbidden -> "auth"
    com.chmouel.liseur.data.remote.SyncFailure.Offline, com.chmouel.liseur.data.remote.SyncFailure.Timeout,
    com.chmouel.liseur.data.remote.SyncFailure.LocalNetworkBlocked -> "network"
    is com.chmouel.liseur.data.remote.SyncFailure.ServerError -> "service"
    else -> "other"
}
