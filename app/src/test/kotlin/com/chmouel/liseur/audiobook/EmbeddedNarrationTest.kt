package com.chmouel.liseur.audiobook

import com.chmouel.liseur.data.db.Book
import org.junit.Assert.*
import org.junit.Test

class EmbeddedNarrationTest {
    @Test fun localEditionSurvivesCatalogueChanges() {
        val book = Book(1, "file:///test.epub", "Book", null, null, null, 0, null)
        assertEquals(book.audioEdition(), book.copy(sizeBytes = 10, linkGeneration = 2).audioEdition())
        assertNotEquals(book.audioEdition(), book.copy(fileModifiedAt = 3).audioEdition())
        assertNotEquals(overlayKey(book.url, "a", emptyList()), overlayKey(book.url, "b", emptyList()))
    }
}
