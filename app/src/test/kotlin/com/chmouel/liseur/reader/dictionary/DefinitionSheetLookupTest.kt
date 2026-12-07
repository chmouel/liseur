package com.chmouel.liseur.reader.dictionary

import com.chmouel.liseur.domain.WiktionaryEditions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DefinitionSheetLookupTest {
    private val pack = OfflineDictionary.Pack(
        id = "pack",
        name = "English",
        language = "en",
        enabled = true,
        sizeBytes = 0,
        wordCount = 1,
        isReaderDict = true,
    )

    @Test
    fun `online lookup waits for offline result then runs on a miss`() {
        assertFalse(shouldUseOnlineLookup(offlineSelected = true, enabled = true, localResult = null))
        assertTrue(shouldUseOnlineLookup(offlineSelected = true, enabled = true, localResult = Result.success(null)))
        assertTrue(shouldUseOnlineLookup(offlineSelected = true, enabled = true, localResult = Result.failure(IllegalStateException())))
        assertFalse(
            shouldUseOnlineLookup(
                offlineSelected = true,
                enabled = true,
                localResult = Result.success(OfflineDictionary.Lookup(pack, listOf(StarDictEntry("word")))),
            ),
        )
        assertFalse(shouldUseOnlineLookup(offlineSelected = true, enabled = false, localResult = Result.success(null)))
        assertTrue(shouldUseOnlineLookup(offlineSelected = false, enabled = false, localResult = null))
    }

    @Test
    fun `online source stays on the Wiktionary edition language for regional tags and cross-edition lookups`() {
        val englishSite = "https://en.wiktionary.org"
        val englishSource = definitionSourceLanguage(
            offlineResolved = false,
            definitionPackLanguage = null,
            baseUrl = englishSite,
        )
        assertEquals("en", englishSource)
        // Regional book tag (e.g. en-US) must not suppress the translation pill on en.wiktionary.org.
        assertEquals(
            "fr",
            translationTarget(
                senses = listOf(DictionarySense("Noun", listOf("A book."), language = "en")),
                edition = englishSource,
                altLanguage = "fr",
            ),
        )
        // Cross-edition lookup (French sense on English Wiktionary) must not mismatch translation tables.
        assertNull(
            translationTarget(
                senses = listOf(DictionarySense("Noun", listOf("Cat."), language = "fr")),
                edition = englishSource,
                altLanguage = "de",
            ),
        )

        assertEquals(
            "fr",
            definitionSourceLanguage(
                offlineResolved = false,
                definitionPackLanguage = null,
                baseUrl = "https://fr.wiktionary.org",
            ),
        )
        assertEquals(
            "en",
            definitionSourceLanguage(
                offlineResolved = false,
                definitionPackLanguage = null,
                baseUrl = "https://dict.example.org",
            ),
        )
        assertEquals(
            "fr",
            definitionSourceLanguage(
                offlineResolved = true,
                definitionPackLanguage = "fr-FR",
                baseUrl = englishSite,
            ),
        )
        assertEquals(
            "de",
            definitionSourceLanguage(
                offlineResolved = true,
                definitionPackLanguage = "",
                baseUrl = "https://de.wiktionary.org",
            ),
        )
    }

    @Test
    fun `active chip language prefers book language, then matched offline pack, then lookup languages`() {
        assertEquals(
            "en-US",
            activeDefinitionLanguage(
                bookLanguage = "en-US",
                definitionPackLanguage = "fr",
                languages = listOf("de"),
                availableLanguages = listOf("es"),
            ),
        )
        // When bookLanguage is null, reflect the matched offline pack instead of installed-pack order.
        assertEquals(
            "de",
            activeDefinitionLanguage(
                bookLanguage = null,
                definitionPackLanguage = "de",
                languages = listOf("en"),
                availableLanguages = listOf("fr", "de"),
            ),
        )
        // When bookLanguage is null and no offline pack matched, use the effective lookup language.
        assertEquals(
            "en",
            activeDefinitionLanguage(
                bookLanguage = null,
                definitionPackLanguage = null,
                languages = listOf("en"),
                availableLanguages = listOf("fr", "de"),
            ),
        )
        assertEquals(
            "fr",
            activeDefinitionLanguage(
                bookLanguage = " ",
                definitionPackLanguage = "",
                languages = emptyList(),
                availableLanguages = listOf("fr", "de"),
            ),
        )
    }

    @Test
    fun `available languages keep the active language normalized and deduplicated`() {
        val offlineOnly = availableDefinitionLanguages(
            activeLanguage = "en-US",
            enabledPackLanguages = listOf("en", "fr-FR", ""),
            onlineEnabled = false,
        )
        assertEquals(listOf("en", "fr"), offlineOnly)

        val fallbackActive = availableDefinitionLanguages(
            activeLanguage = "en",
            enabledPackLanguages = listOf("de"),
            onlineEnabled = false,
        )
        assertEquals(listOf("en", "de"), fallbackActive)

        val withOnline = availableDefinitionLanguages(
            activeLanguage = "fr-CA",
            enabledPackLanguages = listOf("de"),
            onlineEnabled = true,
        )
        assertEquals("fr", withOnline.first())
        assertTrue(WiktionaryEditions.all.all { it.code in withOnline })
    }

    @Test
    fun `re-selecting the default primary language preserves regional BCP-47 tag and keeps selection explicit`() {
        assertEquals("en-US", resolveSelectedDefinitionLanguage(defaultLanguage = "en-US", selectedLanguage = "en"))
        assertEquals("nb-NO", resolveSelectedDefinitionLanguage(defaultLanguage = "nb-NO", selectedLanguage = "no"))
        assertEquals("fr", resolveSelectedDefinitionLanguage(defaultLanguage = "en-US", selectedLanguage = "fr"))
        assertEquals("en", resolveSelectedDefinitionLanguage(defaultLanguage = null, selectedLanguage = "en"))
    }

    @Test
    fun `definitionLookupLanguages normalizes explicit selections and keeps relaxed fallback by default`() {
        assertEquals(listOf("fr", "en"), definitionLookupLanguages("fr-FR", explicitSelection = false))
        assertEquals(listOf("en"), definitionLookupLanguages("en-US", explicitSelection = false))
        assertEquals(listOf("en"), definitionLookupLanguages(null, explicitSelection = false))

        assertEquals(listOf("en"), definitionLookupLanguages("en-US", explicitSelection = true))
        assertEquals(listOf("fr"), definitionLookupLanguages("fr-FR", explicitSelection = true))
        assertEquals(listOf("no"), definitionLookupLanguages("nb-NO", explicitSelection = true))
        assertEquals(emptyList<String>(), definitionLookupLanguages(" ", explicitSelection = true))
        assertEquals(emptyList<String>(), definitionLookupLanguages(null, explicitSelection = true))
    }

    @Test
    fun `switching from regional default to another language and back preserves regional tag and strict lookup`() {
        data class LookupState(
            val selectedDefinitionLanguage: String?,
            val definitionLanguage: String?,
            val strictLanguage: Boolean,
            val lookupLanguages: List<String>,
        )

        fun deriveState(defaultLanguage: String?, selected: String?): LookupState {
            val definitionLanguage = selected ?: defaultLanguage
            val strictLanguage = selected != null
            return LookupState(
                selectedDefinitionLanguage = selected,
                definitionLanguage = definitionLanguage,
                strictLanguage = strictLanguage,
                lookupLanguages = definitionLookupLanguages(definitionLanguage, strictLanguage),
            )
        }

        val defaultLanguage = "en-US"

        // Initial default state: relaxed lookup, regional tag preserved.
        val initial = deriveState(defaultLanguage, selected = null)
        assertNull(initial.selectedDefinitionLanguage)
        assertEquals("en-US", initial.definitionLanguage)
        assertFalse(initial.strictLanguage)
        assertEquals(WiktionaryClient.languagesFor("en-US"), initial.lookupLanguages)

        // Switch to French: explicit strict French lookup.
        val afterFrench = deriveState(
            defaultLanguage,
            selected = resolveSelectedDefinitionLanguage(defaultLanguage, "fr"),
        )
        assertEquals("fr", afterFrench.selectedDefinitionLanguage)
        assertEquals("fr", afterFrench.definitionLanguage)
        assertTrue(afterFrench.strictLanguage)
        assertEquals(listOf("fr"), afterFrench.lookupLanguages)

        // Switch back to English: selectedDefinitionLanguage stays non-null ("en-US") so
        // vocabulary identity keeps "en-US", strictLanguage remains true, and Wiktionary lookup
        // receives the normalized single primary code ["en"].
        val backToEnglish = deriveState(
            defaultLanguage,
            selected = resolveSelectedDefinitionLanguage(defaultLanguage, "en"),
        )
        assertEquals("en-US", backToEnglish.selectedDefinitionLanguage)
        assertEquals("en-US", backToEnglish.definitionLanguage)
        assertTrue(backToEnglish.strictLanguage)
        assertEquals(listOf("en"), backToEnglish.lookupLanguages)

        // Same transition for a non-English regional default: re-selecting "fr" stays strict
        // (["fr"]) instead of reverting to relaxed Wiktionary fallback (["fr", "en"]).
        val frenchDefault = "fr-FR"
        val backToFrench = deriveState(
            frenchDefault,
            selected = resolveSelectedDefinitionLanguage(frenchDefault, "fr"),
        )
        assertEquals("fr-FR", backToFrench.selectedDefinitionLanguage)
        assertEquals("fr-FR", backToFrench.definitionLanguage)
        assertTrue(backToFrench.strictLanguage)
        assertEquals(listOf("fr"), backToFrench.lookupLanguages)
    }
}
