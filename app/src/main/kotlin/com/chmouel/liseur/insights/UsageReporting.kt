package com.chmouel.liseur.insights

import kotlinx.coroutines.flow.StateFlow

enum class UsageEvent(val wireName: String, val feature: String) {
    APP_FOREGROUNDED("app_foregrounded", "app"),
    BOOK_OPENED("book_opened", "reader"),
    BOOK_FINISHED("book_finished", "reader"),
    LIBRARY_CONNECTED("library_connected", "library"),
    READING_SESSION_UNDER_5_MIN("reading_session_under_5_min", "reader"),
    READING_SESSION_5_TO_15_MIN("reading_session_5_to_15_min", "reader"),
    READING_SESSION_15_TO_30_MIN("reading_session_15_to_30_min", "reader"),
    READING_SESSION_30_PLUS_MIN("reading_session_30_plus_min", "reader"),
    POSITION_SYNC_SUCCEEDED("position_sync_succeeded", "sync"),
    POSITION_SYNC_STARTED("position_sync_started", "sync"),
    POSITION_SYNC_NOT_APPLICABLE("position_sync_not_applicable", "sync"),
    POSITION_SYNC_INCOMPLETE("position_sync_incomplete", "sync"),
    POSITION_SYNC_NETWORK_FAILED("position_sync_network_failed", "sync"),
    POSITION_SYNC_AUTH_FAILED("position_sync_auth_failed", "sync"),
    POSITION_SYNC_SERVER_FAILED("position_sync_server_failed", "sync"),
    POSITION_SYNC_OTHER_FAILED("position_sync_other_failed", "sync"),
    READ_ALOUD_STARTED("read_aloud_started", "read_aloud"),
    TRANSLATION_REQUESTED("translation_requested", "translation"),
    PASSAGE_TRANSLATION_SUCCEEDED("passage_translation_succeeded", "translation"),
    PASSAGE_TRANSLATION_NETWORK_FAILED("passage_translation_network_failed", "translation"),
    PASSAGE_TRANSLATION_AUTH_FAILED("passage_translation_auth_failed", "translation"),
    PASSAGE_TRANSLATION_SERVICE_FAILED("passage_translation_service_failed", "translation"),
    PASSAGE_TRANSLATION_OTHER_FAILED("passage_translation_other_failed", "translation"),
    PAGE_TRANSLATION_READY("page_translation_ready", "translation"),
    PAGE_TRANSLATION_HALTED("page_translation_halted", "translation"),
    WHOLE_BOOK_TRANSLATION_COMPLETED("whole_book_translation_completed", "translation"),
    WHOLE_BOOK_TRANSLATION_PARTIAL("whole_book_translation_partial", "translation"),
    WHOLE_BOOK_TRANSLATION_FAILED("whole_book_translation_failed", "translation"),
    READ_ALOUD_COMPLETED("read_aloud_completed", "read_aloud"),
    READ_ALOUD_NETWORK_FAILED("read_aloud_network_failed", "read_aloud"),
    READ_ALOUD_AUTH_FAILED("read_aloud_auth_failed", "read_aloud"),
    READ_ALOUD_SERVICE_FAILED("read_aloud_service_failed", "read_aloud"),
    READ_ALOUD_OTHER_FAILED("read_aloud_other_failed", "read_aloud"),
    VOCABULARY_OPENED("vocabulary_opened", "vocabulary"),
    VOCABULARY_WORD_SAVED("vocabulary_word_saved", "vocabulary"),
    VOCABULARY_REVIEWED("vocabulary_reviewed", "vocabulary"),
    VOCABULARY_REVIEW_UNDONE("vocabulary_review_undone", "vocabulary"),
    COMPANION_OPENED("companion_opened", "companion"),
    COMPANION_PROFILE_OPENED("companion_profile_opened", "companion"),
    COMPANION_RELATIONSHIPS_OPENED("companion_relationships_opened", "companion"),
    COMPANION_STORY_OPENED("companion_story_opened", "companion"),
    COMPANION_RECAP_REQUESTED("companion_recap_requested", "companion"),
    COMPANION_AUTO_RECAP_COMPLETED("companion_auto_recap_completed", "companion"),
    COMPANION_SUMMARY_REQUESTED("companion_summary_requested", "companion"),
    COMPANION_LOOKUP_STARTED("companion_lookup_started", "companion"),
    COMPANION_LOOKUP_SUCCEEDED("companion_lookup_succeeded", "companion"),
    COMPANION_LOOKUP_NETWORK_FAILED("companion_lookup_network_failed", "companion"),
    COMPANION_LOOKUP_SERVICE_FAILED("companion_lookup_service_failed", "companion"),
    COMPANION_LOOKUP_INVALID_RESPONSE("companion_lookup_invalid_response", "companion"),
    COMPANION_LOOKUP_CANCELLED("companion_lookup_cancelled", "companion"),
}

const val SERVER_TYPE_PROPERTY = "server_type"

internal fun readingSessionEvent(durationMs: Long): UsageEvent = when {
    durationMs < 5 * 60_000L -> UsageEvent.READING_SESSION_UNDER_5_MIN
    durationMs < 15 * 60_000L -> UsageEvent.READING_SESSION_5_TO_15_MIN
    durationMs < 30 * 60_000L -> UsageEvent.READING_SESSION_15_TO_30_MIN
    else -> UsageEvent.READING_SESSION_30_PLUS_MIN
}

interface UsageReporting {
    val enabled: StateFlow<Boolean>
    suspend fun setEnabled(enabled: Boolean)

    /**
     * Records [event], with [properties] limited to the fixed vocabulary
     * the payload allowlist accepts. Anything else is dropped before the
     * event reaches the queue.
     */
    fun capture(event: UsageEvent, properties: Map<String, String> = emptyMap())
    fun beginSession(): (UsageEvent) -> Unit = {}
    fun beginForeground(): (Map<String, String>) -> Unit = {}
    fun setScreen(screen: String) = Unit
}
