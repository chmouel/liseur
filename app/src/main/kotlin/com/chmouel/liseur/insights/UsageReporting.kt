package com.chmouel.liseur.insights

import kotlinx.coroutines.flow.StateFlow

enum class UsageEvent(val wireName: String, val feature: String) {
    AUDIOBOOK_STARTED("audiobook_started", "audiobook"),
    AUDIOBOOK_SESSION("audiobook_session", "audiobook"),
    AUDIOBOOK_COMPLETED("audiobook_completed", "audiobook"),
    AUDIOBOOK_FAILED("audiobook_failed", "audiobook"),
    AUDIOBOOK_HIGHLIGHTING_USED("audiobook_highlighting_used", "audiobook"),
    AUDIOBOOK_DOWNLOAD_STARTED("audiobook_download_started", "audiobook"),
    AUDIOBOOK_DOWNLOAD_COMPLETED("audiobook_download_completed", "audiobook"),
    AUDIOBOOK_DOWNLOAD_FAILED("audiobook_download_failed", "audiobook"),
    READ_ALOUD_SESSION("read_aloud_session", "read_aloud"),
    SAMPLE_CATALOGUE_OPENED("sample_catalogue_opened", "sample"),
    SAMPLE_SELECTED("sample_selected", "sample"),
    SAMPLE_DOWNLOAD_STARTED("sample_download_started", "sample"),
    SAMPLE_DOWNLOAD_COMPLETED("sample_download_completed", "sample"),
    SAMPLE_DOWNLOAD_FAILED("sample_download_failed", "sample"),
    SAMPLE_OPENED("sample_opened", "sample"),
    SAMPLE_PLAYED("sample_played", "sample"),
    FOCUS_READING_STARTED("focus_reading_started", "focus_reading"),
    FOCUS_READING_SESSION("focus_reading_session", "focus_reading"),
    BOOK_IMPORT_SUCCEEDED("book_import_succeeded", "book_import"),
    BOOK_IMPORT_FAILED("book_import_failed", "book_import"),
    WHOLE_BOOK_TRANSLATION_STARTED("whole_book_translation_started", "translation"),
    PAGE_TRANSLATION_STARTED("page_translation_started", "translation"),
    BOOK_LANGUAGE_SWITCHED("book_language_switched", "book_language"),
    TRANSLATED_BOOK_OPENED("translated_book_opened", "translation"),
    READER_SHORTCUT_CONFIGURED("reader_shortcut_configured", "reader_shortcut"),
    READER_SHORTCUT_INVOKED("reader_shortcut_invoked", "reader_shortcut"),
    HIGHLIGHT_CREATED("highlight_created", "highlight"),
    NOTE_CREATED("note_created", "note"),
    BOOKMARK_CREATED("bookmark_created", "bookmark"),
    BOOKMARK_REVISITED("bookmark_revisited", "bookmark"),
    DICTIONARY_LOOKUP("dictionary_lookup", "dictionary"),
    READER_EXPORTED("reader_exported", "reader"),
    READER_APPEARANCE_CHANGED("reader_appearance_changed", "reader"),
    CUSTOM_FONT_IMPORTED("custom_font_imported", "custom_font"),
    LIBRARY_SEARCH("library_search", "library"),
    LIBRARY_COLLECTION_USED("library_collection_used", "library"),
    LIBRARY_FILTER_USED("library_filter_used", "library"),
    READING_STATUS_CHANGED("reading_status_changed", "reading_status"),
    DRIVE_SYNC_SUCCEEDED("drive_sync_succeeded", "drive"),
    DRIVE_SYNC_FAILED("drive_sync_failed", "drive"),
    DRIVE_UPLOAD_COMPLETED("drive_upload_completed", "drive"),
    DRIVE_DOWNLOAD_COMPLETED("drive_download_completed", "drive"),
    DRIVE_TRANSFER_FAILED("drive_transfer_failed", "drive"),
    HARDCOVER_SYNC_SUCCEEDED("hardcover_sync_succeeded", "hardcover"),
    HARDCOVER_SYNC_FAILED("hardcover_sync_failed", "hardcover"),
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
    fun beginSession(properties: Map<String, String> = emptyMap()): (UsageEvent) -> Unit = {}
    fun beginForeground(): (Map<String, String>) -> Unit = {}
    fun setScreen(screen: String) = Unit
}
