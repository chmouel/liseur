package com.chmouel.liseur.tts

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechExclusionsTest {
    @Test
    fun `leaves text alone when there is no match`() {
        assertEquals("Keep  this.\n", SpeechExclusions(listOf("Illustration")).apply("Keep  this.\n"))
    }

    @Test
    fun `removes whole words and phrases without changing larger words`() {
        val exclusions = SpeechExclusions(listOf("Illustration", "All rights reserved"))
        assertEquals("An illustrated note. Copyright.", exclusions.apply("An illustrated note. Illustration. All rights reserved. Copyright."))
    }

    @Test
    fun `matches case and flexible phrase whitespace`() {
        val exclusions = SpeechExclusions(listOf("all rights reserved"))
        assertEquals("Keep this.", exclusions.apply("ALL   RIGHTS\nreserved Keep this."))
    }

    @Test
    fun `removing every word leaves a silent sentence`() {
        assertEquals("", SpeechExclusions(listOf("Illustration")).apply("Illustration"))
    }

    @Test
    fun `word boundaries include unicode letters`() {
        val exclusions = SpeechExclusions(listOf("art"))
        assertEquals("L’artisanat and arts.", exclusions.apply("L’artisanat and art arts."))
    }
}
