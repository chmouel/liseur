package com.chmouel.liseur.data.library

import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.DownloadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MissingBooksTest {

    private val gone = "content://docs/tree/old"
    private val card = "content://docs/tree/card"
    private val partial = "content://docs/tree/partial"

    @Test
    fun `each reason is given for what a walk could vouch for`() {
        val listed = "$card/document/card%2Fhere.epub"
        val shelf = listOf(
            book("$gone/document/old%2Fa.epub", source = gone),
            book("$card/document/card%2Fmoved.epub", source = card),
            book(listed, source = card),
            book("$partial/document/partial%2Fb.epub", source = partial),
            book("content://docs/document/picked.epub"),
        )
        val folders = mapOf(
            gone to FolderStatus.Unreachable,
            card to FolderStatus.Complete(FolderListing(listOf(listed to 10L))),
            partial to FolderStatus.Incomplete(FolderListing(emptyList())),
        )

        val reasons = missingCandidates(shelf, folders).associate { it.book.url to it.reason }

        assertEquals(
            mapOf(
                "$gone/document/old%2Fa.epub" to MissingReason.FolderUnreachable(gone),
                "$card/document/card%2Fmoved.epub" to MissingReason.NotInFolder(card),
                "content://docs/document/picked.epub" to MissingReason.FileGone,
            ),
            reasons,
        )
    }

    @Test
    fun `a book with no file, or from a server catalog, is never missing`() {
        val shelf = listOf(
            book("$gone/document/old%2Fstub.epub", source = gone).copy(downloadState = DownloadState.REMOTE),
            book("calibre:1234", source = gone).copy(remoteUuid = "1234"),
        )

        assertTrue(missingCandidates(shelf, mapOf(gone to FolderStatus.Unreachable)).isEmpty())
    }

    @Test
    fun `a moved book is found in its folder by the file it opens`() {
        val newHome = "$card/document/card%2Fbook.epub"
        val moved = book("$gone/document/old%2Fbook.epub", source = card).copy(localUri = newHome)
        val folders = mapOf(card to FolderStatus.Complete(FolderListing(listOf(newHome to 10L))))

        assertTrue(missingCandidates(listOf(moved), folders).isEmpty())
        assertTrue(moved.relocatedFrom(moved.url))
        assertFalse(moved.relocatedFrom(newHome))
    }

    @Test
    fun `only two equal work ids make a candidate pair`() {
        val missing = listOf(
            MissingBook(book("a", work = "w1"), MissingReason.FileGone),
            MissingBook(book("b", work = null), MissingReason.FileGone),
        )
        val present = listOf(book("c", work = "w1"), book("d", work = null), book("e", work = "w2"))

        val pairs = moveCandidates(missing, present).map { it.missing.book.url to it.copy.url }

        assertEquals(listOf("a" to "c"), pairs)
    }

    @Test
    fun `a valid fingerprint decides on its own`() {
        assertTrue(sameFile(MoveEvidence("abc", 10, "ABC", 99)))
        // Equal sizes do not rescue a different hash.
        assertFalse(sameFile(MoveEvidence("abc", 10, "def", 10)))
        assertFalse(sameFile(MoveEvidence("abc", 10, null, 10)))
    }

    @Test
    fun `without a fingerprint two measured sizes must agree`() {
        assertTrue(sameFile(MoveEvidence(null, 10, null, 10)))
        assertFalse(sameFile(MoveEvidence(null, 10, null, 11)))
        assertFalse(sameFile(MoveEvidence(null, null, null, null)))
        assertFalse(sameFile(MoveEvidence(null, null, null, 10)))
    }

    @Test
    fun `an ambiguous pair is not offered from either end`() {
        val a = MissingBook(book("a", work = "w"), MissingReason.FileGone)
        val b = MissingBook(book("b", work = "w"), MissingReason.FileGone)
        val x = MissingBook(book("x", work = "v"), MissingReason.FileGone)
        val pairs = listOf(
            MovedBook(a, book("c")),
            MovedBook(b, book("c")),
            MovedBook(x, book("y")),
            MovedBook(x, book("z")),
            MovedBook(MissingBook(book("m", work = "u"), MissingReason.FileGone), book("n")),
        )

        assertEquals(listOf("m" to "n"), uniquePairs(pairs).map { it.missing.book.url to it.copy.url })
    }

    @Test
    fun `a file reads through its own tree only`() {
        val inTree = "$card/document/card%2Fbook.epub"
        assertTrue(readsThroughTree(inTree, card))
        assertTrue(readsThroughTree("content://docs/tree/card/document/card%2Fsub%2Fbook.epub", "content://docs/tree/card"))
        assertFalse(readsThroughTree(inTree, gone))
        assertFalse(readsThroughTree("content://docs/document/card%2Fbook.epub", card))
        assertFalse(readsThroughTree("file:///data/books/a.epub", card))
        assertFalse(readsThroughTree(inTree, "content://other/tree/card"))
    }

    private fun book(url: String, source: String? = null, work: String? = "work") = Book(
        url = url,
        title = url,
        author = null,
        coverPath = null,
        source = source,
        addedAt = 0,
        lastOpenedAt = null,
        workId = work,
    )
}
