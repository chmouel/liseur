package com.chmouel.liseur.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class SelectionEdgeDragTest {
    @Test fun `a long press or sideways adjustment at the edge stays on the page`() {
        assertEquals(0, selectionEdge(10f, 10f, 800, 1f))
        assertEquals(0, selectionEdge(790f, 796f, 800, 1f))
        assertEquals(0, selectionEdge(780f, 760f, 800, 1f))
    }

    @Test fun `only outward travel into the text margins starts a turn`() {
        assertEquals(-1, selectionEdge(500f, 55f, 1400, 2f))
        assertEquals(1, selectionEdge(500f, 1350f, 1400, 2f))
        assertEquals(0, selectionEdge(500f, 1300f, 1400, 2f))
        assertEquals(0, selectionEdge(140f, 50f, 300, 2f))
    }
}
