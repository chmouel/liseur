package com.chmouel.liseur.reader

import com.chmouel.liseur.data.remote.EditionStatus
import com.chmouel.liseur.translate.PageTranslationModes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderTranslateEntryTest {

    private val french = PageTranslationModes.Mode("en", "fr")

    private fun entry(
        available: Boolean = true,
        reflowable: Boolean = true,
        translated: Boolean = false,
        languages: PageTranslationModes.Mode? = french,
    ) = ReaderTranslateEntry.of(available, reflowable, translated, languages)

    @Test
    fun `the translate menu offers book options only for multilingual books or shared translations`() {
        val menu = EditionMenuState()
        menu.tags = listOf("en")
        assertFalse(menu.available)
        menu.tags = listOf("en", "fr")
        assertTrue(menu.available)

        menu.tags = emptyList()
        val idle = EditionStatus(false, "source", null, null, null, null, null)
        menu.status = idle
        assertFalse(menu.available)
        menu.status = idle.copy(available = true)
        assertTrue(menu.available)
        menu.status = idle.copy(state = "submitting")
        assertTrue(menu.available)
        menu.status = idle.copy(revision = "ready")
        assertTrue(menu.available)
    }

    @Test
    fun `ready languages translate into the target`() {
        assertEquals(ReaderTranslateEntry.Into(french), entry())
    }

    @Test
    fun `nothing set up still offers translating the book`() {
        assertEquals(ReaderTranslateEntry.SetUp, entry(languages = null))
    }

    @Test
    fun `stop translating replaces the translation action on a translated page`() {
        assertEquals(ReaderTranslateEntry.Stop, entry(translated = true))
        assertEquals(ReaderTranslateEntry.Stop, entry(available = false, translated = true))
    }

    @Test
    fun `hidden without translation or for fixed layout`() {
        assertNull(entry(available = false))
        assertNull(entry(reflowable = false))
        assertNull(entry(reflowable = false, translated = true))
    }
}
