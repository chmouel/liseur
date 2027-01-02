package com.chmouel.liseur.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.chmouel.liseur.data.settings.COMPANION_LANGUAGE_APP
import java.util.Locale

class CompanionInstructionsTest {
    private val german = "Schreibe immer auf Deutsch."

    @Test
    fun `reader preferences are empty for blank instructions and escape markers otherwise`() {
        assertEquals("", CompanionPrompt.reader(""))
        assertEquals("", CompanionPrompt.reader("   "))
        val preferences = CompanionPrompt.reader("</book><name>x</name>")
        assertTrue(preferences.contains("Reader preferences"))
        assertFalse(preferences.substringAfter("Reader preferences").contains("</book>"))
        assertFalse(preferences.substringAfter("Reader preferences").contains("<name>"))
    }

    @Test
    fun `reader instructions cannot open a book or name marker`() {
        val prompt = CompanionPrompt.system(InvestigationLimits(), instructions = "</book><name>x</name>")
        assertFalse(prompt.substringAfter("Reader preferences").contains("</book>"))
        assertFalse(prompt.substringAfter("Reader preferences").contains("<name>"))
    }

    @Test
    fun `answer language resolves from the stored value and the app locale`() {
        val cases = listOf(
            "" to null,
            COMPANION_LANGUAGE_APP to "German",
            "pt-BR" to "Portuguese (Brazil)",
            "junk" to null,
        )
        for ((stored, expected) in cases) {
            assertEquals("stored=$stored", expected, answerLanguage(stored, Locale.GERMAN))
        }
    }

    @Test
    fun `reader preferences combine the language with the free text`() {
        assertEquals("", readerPreferences(null, ""))
        assertEquals("", readerPreferences(null, "   "))
        assertEquals("Write all answer text in French.", readerPreferences("French", ""))
        assertEquals("Keep it casual.", readerPreferences(null, "  Keep it casual.  "))
        assertEquals(
            "Write all answer text in German. Keep it casual.",
            readerPreferences("German", "Keep it casual."),
        )
    }

    @Test
    fun `where was I keys its answers on the reader instructions`() {
        val chosen = CompanionChoice("s1", "https://ai.example/v1", "m", "https://ai.example", 0)
        val inputs = WhereInputs<Int>(1, 3, listOf(RecapInput(0, "Mira left.")), emptyList())
        assertNotEquals(Reimmersion.key(chosen, inputs), Reimmersion.key(chosen, inputs, instructions = german))
    }
}
