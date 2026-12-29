package com.chmouel.liseur.data.settings

/** Stable identifiers shared by page corners, the footer and device backups. */
enum class ReaderAction(val id: String) {
    DEFAULT("default"),
    DISABLED("disabled"),
    MENU("menu"),
    PICKER("picker"),
    PREVIOUS_PAGE("previous_page"),
    NEXT_PAGE("next_page"),
    PREVIOUS_CHAPTER("previous_chapter"),
    NEXT_CHAPTER("next_chapter"),
    GO_TO("go_to"),
    CONTENTS("contents"),
    SEARCH("search"),
    TOGGLE_BOOKMARK("toggle_bookmark"),
    BOOKMARKS("bookmarks"),
    PINNED_BOOKMARK("pinned_bookmark"),
    RETURN_TO_READING("return_to_reading"),
    HIGHLIGHTS("highlights"),
    NOTES("notes"),
    TYPOGRAPHY("typography"),
    INCREASE_FONT("increase_font"),
    DECREASE_FONT("decrease_font"),
    DARK_MODE("dark_mode"),
    READING_SETTINGS("reading_settings"),
    SCROLL("scroll"),
    AUTO_SCROLL("auto_scroll"),
    FOCUS("focus"),
    READ_ALOUD("read_aloud"),
    PLAY_PAUSE("play_pause"),
    AUDIO_CONTROLS("audio_controls"),
    CODEX("codex"),
    TRANSLATION("translation"),
    BOOK_INFO("book_info"),
    SYNC("sync"),
    CYCLE("cycle"),
    CUSTOMIZE_FOOTER("customize_footer"),
    ;

    companion object {
        fun fromLock(locked: Boolean) = if (locked) DISABLED else CYCLE

        // The player replaces the footer during a listening session.
        val footerActions = entries.filterNot { it == DEFAULT || it == PLAY_PAUSE || it == AUDIO_CONTROLS }

        fun forFooter(id: String) = footerActions.firstOrNull { it.id == id } ?: DISABLED

        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

enum class PageCorner(val key: String) {
    TOP_LEFT("corner_top_left"),
    TOP_RIGHT("corner_top_right"),
    BOTTOM_LEFT("corner_bottom_left"),
    BOTTOM_RIGHT("corner_bottom_right"),
}

data class CornerShortcuts(
    val assignments: Map<PageCorner, ReaderAction> = emptyMap(),
    /** Side of each square as a percentage of the shorter page dimension. */
    val size: Int = DEFAULT_SIZE,
) {
    operator fun get(corner: PageCorner) = assignments[corner] ?: ReaderAction.DEFAULT

    companion object {
        const val DEFAULT_SIZE = 25
        val sizes = 15..35 step 5
    }
}
