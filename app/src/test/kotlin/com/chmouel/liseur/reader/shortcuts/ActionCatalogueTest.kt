package com.chmouel.liseur.reader.shortcuts

import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.ReaderAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionCatalogueTest {
    @Test
    fun translationBelongsToTheReadingCategory() {
        assertEquals(R.string.settings_reading, ReaderAction.TRANSLATION.info.category)
    }

    @Test
    fun stableIdsRoundTrip() {
        for (action in ReaderAction.entries) assertEquals(action, ReaderAction.fromId(action.id))
        assertEquals(ReaderAction.DEFAULT, ReaderAction.fromId("future"))
    }

    @Test
    fun searchCombinesLocalisedWordsAcrossFields() {
        val pin = ReaderAction.PINNED_BOOKMARK
        val words = mapOf(
            pin.info.description to "Map and glossary",
            pin.info.title to "Épingle",
            ReaderAction.DARK_MODE.info.shortLabel to "Night",
        )
        fun string(id: Int) = words[id].orEmpty()
        assertTrue(pin.matches("map EPINGLE", ::string))
        assertFalse(pin.matches("night map", ::string))
        assertTrue(ReaderAction.DARK_MODE.matches("night", ::string))
    }
}
