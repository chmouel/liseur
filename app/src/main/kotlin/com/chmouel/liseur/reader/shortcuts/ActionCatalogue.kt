package com.chmouel.liseur.reader.shortcuts

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TextDecrease
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.TextIncrease
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.filled.ViewDay
import androidx.compose.ui.graphics.vector.ImageVector
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.ReaderAction
import com.chmouel.liseur.ui.settings.search.SettingsSearch

internal data class ActionInfo(
    @StringRes val category: Int,
    @StringRes val title: Int,
    @StringRes val description: Int,
    @StringRes val shortLabel: Int,
    val icon: ImageVector,
)

internal val ReaderAction.info: ActionInfo
    get() = when (this) {
        ReaderAction.DEFAULT -> ActionInfo(
            R.string.shortcut_general, R.string.shortcut_default, R.string.shortcut_default_detail,
            R.string.shortcut_default_short, Icons.Default.TouchApp,
        )
        ReaderAction.DISABLED -> ActionInfo(
            R.string.shortcut_general, R.string.shortcut_disabled, R.string.shortcut_disabled_detail,
            R.string.shortcut_disabled_short, Icons.Default.Block,
        )
        ReaderAction.MENU -> ActionInfo(
            R.string.shortcut_general, R.string.shortcut_menu, R.string.shortcut_menu_detail,
            R.string.shortcut_menu_short, Icons.Default.Menu,
        )
        ReaderAction.PICKER -> ActionInfo(
            R.string.shortcut_general, R.string.shortcut_picker, R.string.shortcut_picker_detail,
            R.string.shortcut_picker_short, Icons.Default.Apps,
        )
        ReaderAction.PREVIOUS_PAGE -> ActionInfo(
            R.string.shortcut_navigation, R.string.shortcut_previous_page, R.string.shortcut_previous_page_detail,
            R.string.shortcut_previous_page_short, Icons.Default.ChevronLeft,
        )
        ReaderAction.NEXT_PAGE -> ActionInfo(
            R.string.shortcut_navigation, R.string.shortcut_next_page, R.string.shortcut_next_page_detail,
            R.string.shortcut_next_page_short, Icons.Default.ChevronRight,
        )
        ReaderAction.PREVIOUS_CHAPTER -> ActionInfo(
            R.string.shortcut_navigation, R.string.reader_previous_chapter, R.string.shortcut_previous_chapter_detail,
            R.string.shortcut_previous_chapter_short, Icons.Default.SkipPrevious,
        )
        ReaderAction.NEXT_CHAPTER -> ActionInfo(
            R.string.shortcut_navigation, R.string.reader_next_chapter, R.string.shortcut_next_chapter_detail,
            R.string.shortcut_next_chapter_short, Icons.Default.SkipNext,
        )
        ReaderAction.GO_TO -> ActionInfo(
            R.string.shortcut_navigation, R.string.shortcut_go_to, R.string.shortcut_go_to_detail,
            R.string.shortcut_go_to_short, Icons.Default.Pin,
        )
        ReaderAction.CONTENTS -> ActionInfo(
            R.string.shortcut_navigation, R.string.book_details_a11y_feature_toc, R.string.shortcut_contents_detail,
            R.string.shortcut_contents_short, Icons.AutoMirrored.Filled.FormatListBulleted,
        )
        ReaderAction.SEARCH -> ActionInfo(
            R.string.shortcut_navigation, R.string.reader_search, R.string.shortcut_search_detail,
            R.string.shortcut_search_short, Icons.Default.Search,
        )
        ReaderAction.TOGGLE_BOOKMARK -> ActionInfo(
            R.string.reader_bookmarks, R.string.shortcut_toggle_bookmark, R.string.shortcut_toggle_bookmark_detail,
            R.string.shortcut_toggle_bookmark_short, Icons.Default.BookmarkAdd,
        )
        ReaderAction.BOOKMARKS -> ActionInfo(
            R.string.reader_bookmarks, R.string.footer_tap_bookmarks, R.string.shortcut_bookmarks_detail,
            R.string.shortcut_bookmarks_short, Icons.Default.Bookmarks,
        )
        ReaderAction.PINNED_BOOKMARK -> ActionInfo(
            R.string.reader_bookmarks, R.string.footer_tap_pinned, R.string.shortcut_pinned_bookmark_detail,
            R.string.shortcut_pinned_bookmark_short, Icons.Default.PushPin,
        )
        ReaderAction.RETURN_TO_READING -> ActionInfo(
            R.string.reader_bookmarks, R.string.shortcut_return_to_reading, R.string.shortcut_return_to_reading_detail,
            R.string.shortcut_return_to_reading_short, Icons.AutoMirrored.Filled.Undo,
        )
        ReaderAction.HIGHLIGHTS -> ActionInfo(
            R.string.book_details_annotations, R.string.reader_highlights, R.string.shortcut_highlights_detail,
            R.string.shortcut_highlights_short, Icons.Default.BorderColor,
        )
        ReaderAction.NOTES -> ActionInfo(
            R.string.book_details_annotations, R.string.reader_notes, R.string.shortcut_notes_detail,
            R.string.shortcut_notes_short, Icons.AutoMirrored.Filled.Notes,
        )
        ReaderAction.TYPOGRAPHY -> ActionInfo(
            R.string.settings_appearance, R.string.reader_advanced_tab_typography, R.string.shortcut_typography_detail,
            R.string.shortcut_typography_short, Icons.Default.TextFields,
        )
        ReaderAction.INCREASE_FONT -> ActionInfo(
            R.string.settings_appearance, R.string.reader_size_increase, R.string.shortcut_increase_font_detail,
            R.string.shortcut_increase_font_short, Icons.Default.TextIncrease,
        )
        ReaderAction.DECREASE_FONT -> ActionInfo(
            R.string.settings_appearance, R.string.reader_size_decrease, R.string.shortcut_decrease_font_detail,
            R.string.shortcut_decrease_font_short, Icons.Default.TextDecrease,
        )
        ReaderAction.DARK_MODE -> ActionInfo(
            R.string.settings_appearance, R.string.shortcut_dark_mode, R.string.shortcut_dark_mode_detail,
            R.string.shortcut_dark_mode_short, Icons.Default.DarkMode,
        )
        ReaderAction.READING_SETTINGS -> ActionInfo(
            R.string.settings_appearance, R.string.shortcut_reading_settings, R.string.shortcut_reading_settings_detail,
            R.string.shortcut_reading_settings_short, Icons.Default.Settings,
        )
        ReaderAction.SCROLL -> ActionInfo(
            R.string.settings_reading, R.string.reader_menu_scroll_mode, R.string.shortcut_scroll_detail,
            R.string.shortcut_scroll_short, Icons.Default.ViewDay,
        )
        ReaderAction.AUTO_SCROLL -> ActionInfo(
            R.string.settings_reading, R.string.reader_menu_auto_scroll, R.string.shortcut_auto_scroll_detail,
            R.string.shortcut_auto_scroll_short, Icons.Default.UnfoldMore,
        )
        ReaderAction.FOCUS -> ActionInfo(
            R.string.settings_reading, R.string.focus_reading_title, R.string.shortcut_focus_detail,
            R.string.shortcut_focus_short, Icons.Default.CenterFocusStrong,
        )
        ReaderAction.READ_ALOUD -> ActionInfo(
            R.string.book_details_a11y_mode_auditory, R.string.reader_menu_read_aloud, R.string.shortcut_read_aloud_detail,
            R.string.shortcut_read_aloud_short, Icons.Default.RecordVoiceOver,
        )
        ReaderAction.PLAY_PAUSE -> ActionInfo(
            R.string.book_details_a11y_mode_auditory, R.string.shortcut_play_pause, R.string.shortcut_play_pause_detail,
            R.string.shortcut_play_pause_short, Icons.Default.PlayArrow,
        )
        ReaderAction.AUDIO_CONTROLS -> ActionInfo(
            R.string.book_details_a11y_mode_auditory, R.string.shortcut_audio_controls, R.string.shortcut_audio_controls_detail,
            R.string.shortcut_audio_controls_short, Icons.Default.Headphones,
        )
        ReaderAction.CODEX -> ActionInfo(
            R.string.codex_title, R.string.shortcut_codex, R.string.shortcut_codex_detail,
            R.string.shortcut_codex_short, Icons.Default.AutoStories,
        )
        ReaderAction.TRANSLATION -> ActionInfo(
            R.string.settings_reading, R.string.translation_page_sheet_settings, R.string.shortcut_translation_detail,
            R.string.shortcut_translation_short, Icons.Default.Translate,
        )
        ReaderAction.BOOK_INFO -> ActionInfo(
            R.string.reader_advanced_tab_book, R.string.reader_menu_book_info, R.string.shortcut_book_info_detail,
            R.string.shortcut_book_info_short, Icons.Default.Info,
        )
        ReaderAction.SYNC -> ActionInfo(
            R.string.reader_advanced_tab_book, R.string.reader_sync_book, R.string.shortcut_sync_detail,
            R.string.shortcut_sync_short, Icons.Default.Sync,
        )
        ReaderAction.CYCLE -> ActionInfo(
            R.string.shortcut_footer, R.string.footer_tap_cycle, R.string.shortcut_cycle_detail,
            R.string.shortcut_cycle_short, Icons.Default.Loop,
        )
        ReaderAction.CUSTOMIZE_FOOTER -> ActionInfo(
            R.string.shortcut_footer, R.string.shortcut_customize_footer, R.string.shortcut_customize_footer_detail,
            R.string.shortcut_customize_footer_short, Icons.Default.Tune,
        )
    }

internal fun ReaderAction.matches(query: String, string: (Int) -> String): Boolean {
    if (query.isBlank()) return true
    val words = with(info) { listOf(category, title, description, shortLabel) }
    val text = SettingsSearch.normalise(words.joinToString(" ") { string(it) })
    return SettingsSearch.matchesAll(query, text)
}
