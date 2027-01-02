package com.chmouel.liseur.ui.settings.search

import androidx.annotation.StringRes
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.PageCorner
import com.chmouel.liseur.ui.navigation.Route

/**
 * What decides whether a row is on its page right now, for the rows that
 * come and go. Search leaves out what the page would not show.
 */
data class SearchContext(
    val dynamicColorAvailable: Boolean = true,
    val columnsAvailable: Boolean = false,
    val eInk: Boolean = false,
    val vendorRefresh: Boolean = false,
    val builtInDictionary: Boolean = true,
    val dictionaryLookup: Boolean = false,
    val orientationLock: Boolean = true,
    val hardcoverConnected: Boolean = false,
)

/**
 * One row a reader can find from the settings search.
 *
 * [title] and [summary] are the strings the row itself shows, so a match
 * reads the same in the results as on the page. A row whose description
 * changes with its state has no [summary] here. [advanced] marks a row
 * inside its page's closed Advanced group, which a result opens.
 */
class SettingsEntry(
    val key: String,
    val page: Route,
    @param:StringRes val title: Int,
    @param:StringRes val summary: Int? = null,
    @param:StringRes val section: Int? = null,
    val advanced: Boolean = false,
    val shown: (SearchContext) -> Boolean = { true },
) {
    override fun toString(): String = key
}

/**
 * Every searchable row, in the order the pages show them.
 *
 * A row added to a settings page needs an entry here, and the row needs
 * `Modifier.settingsAnchor` with it, or search will not find it.
 */
object SettingsEntries {
    private val registered = mutableListOf<SettingsEntry>()

    private fun entry(
        key: String,
        page: Route,
        @StringRes title: Int,
        @StringRes summary: Int? = null,
        @StringRes section: Int? = null,
        advanced: Boolean = false,
        shown: (SearchContext) -> Boolean = { true },
    ) = SettingsEntry(key, page, title, summary, section, advanced, shown).also { registered += it }

    private fun advanced(
        key: String,
        page: Route,
        @StringRes title: Int,
        @StringRes summary: Int? = null,
        shown: (SearchContext) -> Boolean = { true },
    ) = entry(key, page, title, summary, R.string.settings_advanced, advanced = true, shown = shown)

    // Settings
    val LibraryScope = entry(
        "library_scope", Route.Settings, R.string.settings_library_layout,
        R.string.settings_library_layout_detail, section = R.string.settings_appearance,
    )
    val Theme = entry("theme", Route.Settings, R.string.settings_theme, section = R.string.settings_appearance)
    val ReadingAppearance = entry(
        "reading_appearance", Route.Settings, R.string.settings_reading_appearance, section = R.string.settings_reading,
    )
    val ReadingNavigation = entry(
        "reading_navigation", Route.Settings, R.string.settings_reading_navigation, section = R.string.settings_reading,
    )
    val ReadAloud = entry(
        "read_aloud", Route.Settings, R.string.read_aloud_settings_title, section = R.string.settings_reading,
    )
    val LibraryStyle = entry(
        "library_style", Route.Settings, R.string.library_style, section = R.string.settings_library,
    )
    val LibraryFolders = entry(
        "library_folders", Route.Settings, R.string.library_folders, section = R.string.settings_library,
    )
    val ServerAccount = entry(
        "server_account", Route.Settings, R.string.server_account, R.string.settings_account_search_summary,
        R.string.settings_library,
    )
    val Translation = entry(
        "translation", Route.Settings, R.string.translation_settings_title, section = R.string.settings_intelligence,
    )
    val Companion = entry(
        "companion", Route.Settings, R.string.companion_settings_title, section = R.string.settings_intelligence,
    )
    val Services = entry(
        "services", Route.Settings, R.string.services_title, R.string.services_entry_summary,
        R.string.settings_intelligence,
    )
    val DynamicColor = advanced(
        "dynamic_color", Route.Settings, R.string.settings_dynamic_color, R.string.settings_dynamic_color_detail,
        shown = { it.dynamicColorAvailable },
    )
    val AppLanguage = advanced("app_language", Route.Settings, R.string.app_language)
    val MobileDownloads = advanced(
        "mobile_downloads", Route.Settings, R.string.mobile_downloads, R.string.mobile_downloads_detail,
    )
    val HiddenBooks = advanced(
        "hidden_books", Route.Settings, R.string.hidden_books, R.string.hidden_books_summary,
    )
    val Backup = advanced(
        "backup", Route.Settings, R.string.settings_backup_title, R.string.settings_backup_detail,
    )
    val About = entry("about", Route.Settings, R.string.about_open, section = R.string.settings_about)
    val Support = entry(
        "support", Route.Settings, R.string.about_sponsor, R.string.support_settings_summary, R.string.settings_about,
    )

    // Reading appearance
    val ReaderTheme = entry("reader_theme", Route.ReadingAppearance, R.string.settings_theme)
    val FontSize = entry("font_size", Route.ReadingAppearance, R.string.reader_size)
    val Brightness = entry("brightness", Route.ReadingAppearance, R.string.reader_brightness)
    val Font = entry("font", Route.ReadingAppearance, R.string.reader_font)
    val LineSpacing = advanced("line_spacing", Route.ReadingAppearance, R.string.reader_line_spacing)
    val Margins = advanced("margins", Route.ReadingAppearance, R.string.reader_margins)
    val VerticalMargins = advanced(
        "vertical_margins", Route.ReadingAppearance, R.string.reader_vertical_margins,
    )
    val SyncVerticalMargins = advanced(
        "sync_vertical_margins", Route.ReadingAppearance, R.string.reader_sync_vertical_margins,
    )
    val Columns = advanced("columns", Route.ReadingAppearance, R.string.reader_columns, shown = { it.columnsAvailable })
    val TextAlign = advanced("text_align", Route.ReadingAppearance, R.string.reader_text_align)
    val Hyphens = advanced("hyphens", Route.ReadingAppearance, R.string.reader_hyphens)
    val FontWeight = advanced("font_weight", Route.ReadingAppearance, R.string.reader_font_weight)
    val LetterSpacing = advanced("letter_spacing", Route.ReadingAppearance, R.string.reader_letter_spacing)
    val WordSpacing = advanced("word_spacing", Route.ReadingAppearance, R.string.reader_word_spacing)
    val ParagraphSpacing = advanced("paragraph_spacing", Route.ReadingAppearance, R.string.reader_paragraph_spacing)
    val Footer = advanced("footer", Route.ReadingAppearance, R.string.reader_footer)
    val BrightnessTimeout = advanced(
        "brightness_timeout",
        Route.ReadingAppearance,
        R.string.reader_brightness_timeout,
        R.string.reader_brightness_timeout_detail,
    )

    // Reading navigation
    val Resume = entry(
        "resume", Route.ReadingNavigation, R.string.settings_resume, R.string.settings_resume_detail,
        R.string.settings_reading,
    )
    val ScrollMode = entry(
        "scroll_mode", Route.ReadingNavigation, R.string.settings_scroll_mode, R.string.settings_scroll_mode_detail,
        R.string.settings_reading,
    )
    val SelectionToolbar = entry(
        "selection_toolbar", Route.ReadingNavigation, R.string.selection_arrange, R.string.reader_highlight_colours_title,
    )
    val EInk = entry(
        "eink", Route.ReadingNavigation, R.string.settings_eink, R.string.settings_eink_detail, R.string.settings_screen,
    )
    val ColorEInk = entry(
        "color_eink", Route.ReadingNavigation, R.string.settings_color_eink, R.string.settings_color_eink_detail,
        R.string.settings_screen, shown = { it.eInk },
    )
    val VendorRefresh = entry(
        "vendor_refresh", Route.ReadingNavigation, R.string.settings_vendor_refresh,
        section = R.string.settings_screen, shown = { it.vendorRefresh },
    )
    val DefineWith = entry(
        "define_with", Route.ReadingNavigation, R.string.settings_define_with, section = R.string.settings_dictionary,
    )
    val OfflineDictionaries = entry(
        "offline_dictionaries", Route.ReadingNavigation, R.string.offline_dictionary_title,
        R.string.offline_dictionary_empty_detail, R.string.settings_dictionary, shown = { it.builtInDictionary },
    )
    val DictionaryLookup = entry(
        "dictionary_lookup", Route.ReadingNavigation, R.string.settings_dictionary_lookup,
        R.string.settings_dictionary_lookup_detail, R.string.settings_dictionary, shown = { it.builtInDictionary },
    )
    val DictionarySite = entry(
        "dictionary_site", Route.ReadingNavigation, R.string.settings_dictionary_site,
        R.string.settings_dictionary_site_detail, R.string.settings_dictionary,
        shown = { it.builtInDictionary && it.dictionaryLookup },
    )
    val DictionaryAltLanguage = entry(
        "dictionary_alt_language", Route.ReadingNavigation, R.string.settings_dictionary_alt_language,
        R.string.settings_dictionary_alt_language_detail, R.string.settings_dictionary,
        shown = { it.builtInDictionary && it.dictionaryLookup },
    )
    val DictionaryOnLongPress = entry(
        "dictionary_on_long_press", Route.ReadingNavigation, R.string.settings_dictionary_on_long_press,
        R.string.settings_dictionary_on_long_press_detail, R.string.settings_dictionary,
        shown = { it.builtInDictionary },
    )
    val VocabularySettings = entry(
        "vocabulary_settings", Route.ReadingNavigation, R.string.vocabulary_title, section = R.string.settings_dictionary,
    )
    val VocabularyAutoSave = entry(
        "vocabulary_auto_save", Route.VocabularySettings, R.string.vocabulary_auto_save,
        R.string.vocabulary_auto_save_detail, R.string.settings_dictionary,
    )
    val VocabularyContext = entry(
        "vocabulary_context", Route.VocabularySettings, R.string.vocabulary_save_context, section = R.string.settings_dictionary,
    )
    val VocabularyReminders = entry(
        "vocabulary_reminders", Route.VocabularySettings, R.string.vocabulary_reminders, section = R.string.vocabulary_review,
    )
    val VocabularyNewLimit = entry(
        "vocabulary_new_limit", Route.VocabularySettings, R.string.vocabulary_new_limit, section = R.string.vocabulary_review,
    )
    val VocabularyReviewLimit = entry(
        "vocabulary_review_limit", Route.VocabularySettings, R.string.vocabulary_review_limit, section = R.string.vocabulary_review,
    )
    val PageTurnStyle = advanced("page_turn_style", Route.ReadingNavigation, R.string.reader_page_turn_style)
    val VolumeKeys = advanced(
        "volume_keys", Route.ReadingNavigation, R.string.settings_volume_keys, R.string.settings_volume_keys_detail,
    )
    val PageTaps = advanced("page_taps", Route.ReadingNavigation, R.string.settings_page_taps)
    val PinchToResize = advanced(
        "pinch_to_resize", Route.ReadingNavigation, R.string.settings_pinch_to_resize,
        R.string.settings_pinch_to_resize_detail,
    )
    val BrightnessEdge = advanced(
        "brightness_edge", Route.ReadingNavigation, R.string.settings_brightness_edge,
        R.string.settings_brightness_edge_detail,
    )
    val ReaderOrientation = advanced(
        "reader_orientation", Route.ReadingNavigation, R.string.settings_reader_orientation,
        R.string.settings_reader_orientation_detail, shown = { it.orientationLock },
    )
    val KeepScreenOn = advanced(
        "keep_screen_on", Route.ReadingNavigation, R.string.settings_keep_screen_on,
        R.string.settings_keep_screen_on_detail,
    )

    // Page taps
    val Corners = PageCorner.entries.associateWith { corner ->
        val title = when (corner) {
            PageCorner.TOP_LEFT -> R.string.shortcut_top_left
            PageCorner.TOP_RIGHT -> R.string.shortcut_top_right
            PageCorner.BOTTOM_LEFT -> R.string.shortcut_bottom_left
            PageCorner.BOTTOM_RIGHT -> R.string.shortcut_bottom_right
        }
        entry(corner.key, Route.PageTaps, title, section = R.string.shortcut_title)
    }
    val FooterTap = entry("footer_tap", Route.PageTaps, R.string.settings_footer_tap, section = R.string.shortcut_title)
    val CornerSize = entry("corner_size", Route.PageTaps, R.string.shortcut_size)
    val ResetCorners = entry("reset_corners", Route.PageTaps, R.string.shortcut_reset)
    val TapZones = entry("tap_zones", Route.PageTaps, R.string.settings_tap_zones, R.string.settings_tap_zones_detail)
    val TapSideWidth = entry(
        "tap_side_width", Route.PageTaps, R.string.settings_tap_side_width, R.string.settings_tap_side_width_detail,
    )

    // Read aloud
    val ReadAloudProvider = entry("read_aloud_provider", Route.ReadAloud, R.string.read_aloud_settings_provider)
    val SentencesPerRequest = entry(
        "sentences_per_request", Route.ReadAloud, R.string.read_aloud_settings_sentences_per_request,
        R.string.read_aloud_settings_sentences_per_request_detail, R.string.read_aloud_settings_playback,
    )
    val ReadAloudContext = advanced(
        "read_aloud_context", Route.ReadAloud, R.string.read_aloud_context_switch,
        R.string.read_aloud_context_switch_detail,
    )

    // Translation
    val MyTranslations = entry("my_translations", Route.Translation, R.string.edition_mine)
    val TranslationProvider = entry("translation_provider", Route.Translation, R.string.translation_settings_provider)
    val TranslationTarget = entry("translation_target", Route.Translation, R.string.translation_settings_target)
    val TranslationContext = advanced("translation_context", Route.Translation, R.string.translation_settings_context)
    val TranslationBookDetails = advanced(
        "translation_book_details", Route.Translation, R.string.translation_book_switch,
    )

    // Reading companion
    val CompanionDetail = entry(
        "companion_detail", Route.ReadingCompanion, R.string.companion_settings_detail,
        R.string.companion_settings_detail_summary,
    )
    val CompanionLanguage = entry(
        "companion_answer_language", Route.ReadingCompanion, R.string.companion_answer_language,
    )
    val CompanionInstructions = advanced(
        "recap_instructions", Route.ReadingCompanion, R.string.companion_settings_instructions,
        R.string.companion_settings_instructions_detail,
    )
    val CompanionRecaps = advanced(
        "companion_recaps", Route.ReadingCompanion, R.string.companion_settings_recaps,
        R.string.companion_settings_recaps_summary,
    )
    val CompanionStoryAuto = advanced(
        "companion_story_auto", Route.ReadingCompanion, R.string.companion_settings_story_auto,
        R.string.companion_settings_story_auto_summary,
    )
    val CompanionCodex = advanced(
        "companion_codex", Route.ReadingCompanion, R.string.codex_settings_enabled, R.string.codex_settings_summary,
    )

    // Services
    val ServicesServers = entry(
        "services_servers", Route.Services, R.string.services_add, R.string.services_add_detail,
        R.string.services_servers,
    )

    // Backup
    val BackupExport = entry(
        "backup_export", Route.SettingsBackup, R.string.settings_backup_export,
        R.string.settings_backup_export_detail,
    )
    val EvaluationExport = entry("evaluation_export", Route.SettingsBackup, R.string.evaluation_export)
    val LibraryCsvExport = entry(
        "library_csv_export", Route.SettingsBackup, R.string.library_csv_export,
        R.string.library_csv_export_detail,
    )
    val BackupRestore = entry(
        "backup_restore", Route.SettingsBackup, R.string.settings_backup_restore,
        R.string.settings_backup_restore_detail,
    )
    val BooksExport = entry(
        "books_export", Route.SettingsBackup, R.string.books_export_title, R.string.books_export_detail,
    )

    /** Every page's rows, then [flavor]'s: rows only one build shows. */
    fun all(flavor: List<SettingsEntry> = emptyList()): List<SettingsEntry> = registered + flavor
}

/** The title a settings page goes by in a result's path. */
@get:StringRes
val Route.settingsTitle: Int
    get() = when (this) {
        Route.ReadingAppearance -> R.string.settings_reading_appearance
        Route.ReadingNavigation -> R.string.settings_reading_navigation
        Route.PageTaps -> R.string.settings_page_taps
        Route.SelectionToolbar -> R.string.selection_arrange
        Route.VocabularySettings -> R.string.vocabulary_title
        Route.ReadAloud -> R.string.read_aloud_settings_title
        Route.Translation -> R.string.translation_settings_title
        Route.ReadingCompanion -> R.string.companion_settings_title
        Route.Services -> R.string.services_title
        Route.SettingsBackup -> R.string.settings_backup_title
        Route.ServerAccount -> R.string.server_title
        Route.GoogleDrive -> R.string.drive_sync_title
        Route.Hardcover -> R.string.hardcover_title
        else -> R.string.settings
    }
