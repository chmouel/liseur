package com.chmouel.liseur.reader

import com.chmouel.liseur.translate.PageTranslationModes

/** The page-translation action in the reader's ⋮ menu. */
internal sealed interface ReaderTranslateEntry {
    /** "Translate into ‹target›": nothing is left to choose. */
    data class Into(val languages: PageTranslationModes.Mode) : ReaderTranslateEntry

    /** "Translate": opens Translation settings until a page translation can start. */
    data object SetUp : ReaderTranslateEntry

    /** "Stop translating": restores the book's words and clears its saved translated mode. */
    data object Stop : ReaderTranslateEntry

    companion object {
        /**
         * Null hides the item: no translation in this build, a book that
         * is not reflowable text.
         */
        fun of(
            available: Boolean,
            reflowable: Boolean,
            translated: Boolean,
            languages: PageTranslationModes.Mode?,
        ): ReaderTranslateEntry? {
            if (!reflowable) return null
            if (translated) return Stop
            if (!available) return null
            return languages?.let { Into(it) } ?: SetUp
        }
    }
}
