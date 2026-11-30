package com.chmouel.liseur.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class FoldTest {

    @Test
    fun `a plain ascii name is its own fold`() {
        val name = "the whale"
        assertSame(name, name.foldForSort())
        assertSame(name, name.foldForSearch())
    }

    @Test
    fun `a Latin accent comes off however it was typed`() {
        assertEquals("etranger", sortKey("Étranger"))
        assertEquals("etranger", sortKey("E\u0301tranger"))
        assertEquals("eloge", sortKey("Éloge").foldForSearch())
    }

    @Test
    fun `a mark that belongs to another script stays on the shelf`() {
        assertEquals("йогурт", sortKey("Йогурт"))
        assertEquals("κόσμοσ", sortKey("Κόσμος"))
    }

    @Test
    fun `search drops every mark`() {
        assertEquals("иогурт", "Йогурт".foldForSearch())
        assertEquals("κοσμοσ", "Κόσμος".foldForSearch())
    }

    @Test
    fun `nothing folds to nothing`() {
        assertEquals("", "".foldForSort())
        assertEquals("", "".foldForSearch())
        assertEquals("", "\u0301".foldForSearch())
    }

    @Test
    fun `the two sigmas agree after folding`() {
        assertEquals("Κόσμοσ".foldForSort(), "Κόσμος".foldForSort())
    }
}
