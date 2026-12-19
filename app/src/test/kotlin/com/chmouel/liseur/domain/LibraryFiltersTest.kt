package com.chmouel.liseur.domain

import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.DownloadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which books a set of filters lets through.
 *
 * Two rules carry the feature. An archived book is out of every view but
 * its own: get that wrong and putting a book away does nothing useful,
 * because it still turns up in Unread, which is exactly where the reader
 * was trying to stop meeting it. And options on one axis are *or* while
 * axes are *and*: get that wrong and ticking two boxes empties the
 * shelf, which is the failure the chips were replaced to avoid.
 */
class LibraryFiltersTest {
    @Test
    fun `rating filters combine with reading and availability filters`() {
        val rated = filters(LibraryFilterOption.RATED, LibraryFilterOption.FINISHED, LibraryFilterOption.DOWNLOADED)
        assertTrue(rated.accepts(book(finished = true), rated = true))
        assertFalse(rated.accepts(book(finished = true), rated = false))
        assertFalse(rated.accepts(book(finished = true, downloaded = false), rated = true))
        assertFalse(rated.accepts(book(), rated = true))
        assertTrue(filters(LibraryFilterOption.UNRATED).accepts(book(), rated = false))
        assertFalse(filters(LibraryFilterOption.UNRATED).accepts(book(), rated = true))
        val either = filters(LibraryFilterOption.RATED, LibraryFilterOption.UNRATED)
        assertTrue(either.accepts(book(), rated = true))
        assertTrue(either.accepts(book(), rated = false))
        assertEquals(either.options, LibraryFilters.parse(either.serialise()))
    }


    private fun book(
        archived: Boolean = false,
        finished: Boolean = false,
        downloaded: Boolean = true,
        pageCount: Int? = null,
    ) = Book(
        url = "book",
        title = "A book",
        author = null,
        coverPath = null,
        source = null,
        addedAt = 0,
        lastOpenedAt = null,
        downloadState = if (downloaded) DownloadState.DOWNLOADED else DownloadState.REMOTE,
        finishedAt = if (finished) 1 else null,
        archivedAt = if (archived) 1 else null,
        remotePageCount = pageCount,
    )

    private fun filters(vararg options: LibraryFilterOption) =
        LibraryFilters(options = options.toSet())

    @Test
    fun `opening audiobooks from Home replaces filters and keeps series grouping`() {
        val stored = filters(LibraryFilterOption.UNREAD, LibraryFilterOption.DOWNLOADED).copy(groupBySeries = true)
        val audio = stored.forHomeShelf(setOf(LibraryFilterOption.HAS_AUDIOBOOK))
        assertEquals(setOf(LibraryFilterOption.HAS_AUDIOBOOK), audio.options)
        assertTrue(audio.groupBySeries)
        assertEquals(LibraryFilters(groupBySeries = true), audio.toggle(LibraryFilterOption.HAS_AUDIOBOOK))
    }

    @Test
    fun `audiobook availability and downloads are independent of the book file`() {
        val audio = filters(LibraryFilterOption.HAS_AUDIOBOOK)
        val remote = book(downloaded = false).copy(hasAudiobook = true)
        assertTrue(audio.accepts(remote))
        assertTrue(audio.accepts(remote.copy(finishedAt = 1)))
        assertFalse(audio.accepts(book()))
        assertFalse(audio.accepts(remote.copy(archivedAt = 1)))
        assertTrue(audio.accepts(book(), audioDownloaded = true))
        val saved = audio.toggle(LibraryFilterOption.AUDIOBOOK_DOWNLOADED)
        assertFalse(saved.accepts(remote.copy(downloadState = DownloadState.DOWNLOADED)))
        assertTrue(saved.accepts(remote, audioDownloaded = true))
        assertEquals(saved.options, LibraryFilters.parse(saved.serialise()))
        assertEquals(audio, saved.toggle(LibraryFilterOption.HAS_AUDIOBOOK))
        val reading = saved.toggle(LibraryFilterOption.IN_PROGRESS)
        assertFalse(reading.accepts(remote, audioDownloaded = true))
        assertTrue(reading.accepts(remote, 0.4, audioDownloaded = true))
        assertFalse(reading.accepts(remote, 0.4))
    }

    @Test
    fun `nothing ticked shows the shelf but not the books read`() {
        assertTrue(LibraryFilters.None.accepts(book()))
        assertTrue(LibraryFilters.None.accepts(book(downloaded = false)))
        assertTrue(LibraryFilters.None.accepts(book(), progression = 0.5))
        // The one axis that narrows without being asked: a library is
        // mostly books already read, and a shelf led by them buries the
        // one being read now.
        assertFalse(LibraryFilters.None.accepts(book(finished = true)))
    }

    @Test
    fun `asking for finished books hands them back`() {
        assertTrue(filters(LibraryFilterOption.FINISHED).accepts(book(finished = true)))
    }

    @Test
    fun `ticking every reading box shows the whole shelf`() {
        val everything = filters(
            LibraryFilterOption.UNREAD,
            LibraryFilterOption.IN_PROGRESS,
            LibraryFilterOption.FINISHED,
        )
        assertTrue(everything.accepts(book()))
        assertTrue(everything.accepts(book(), progression = 0.5))
        assertTrue(everything.accepts(book(finished = true)))
    }

    @Test
    fun `the archive is not emptied by the rule that filled it`() {
        // A book is usually archived because it was finished, so hiding
        // finished books in there would be a locked door.
        val filed = book(archived = true, finished = true)
        assertTrue(filters(LibraryFilterOption.ARCHIVED).accepts(filed))
    }

    @Test
    fun `only an untouched reading axis hides the books read`() {
        assertTrue(LibraryFilters.None.hidesFinished)
        assertFalse(filters(LibraryFilterOption.UNREAD).hidesFinished)
        assertFalse(filters(LibraryFilterOption.ARCHIVED).hidesFinished)
    }

    @Test
    fun `an archived book is in no view but the archive`() {
        val away = book(archived = true)
        assertFalse(LibraryFilters.None.accepts(away))
        assertFalse(filters(LibraryFilterOption.DOWNLOADED).accepts(away))
        assertFalse(filters(LibraryFilterOption.UNREAD).accepts(away))
        assertTrue(filters(LibraryFilterOption.ARCHIVED).accepts(away))
    }

    @Test
    fun `the archive holds nothing but archived books`() {
        assertFalse(filters(LibraryFilterOption.ARCHIVED).accepts(book()))
        assertTrue(
            filters(LibraryFilterOption.ARCHIVED).accepts(book(archived = true, finished = true)),
        )
    }

    @Test
    fun `the archive can be narrowed like the shelf`() {
        val away = book(archived = true, finished = true)
        assertTrue(
            filters(LibraryFilterOption.ARCHIVED, LibraryFilterOption.FINISHED).accepts(away),
        )
        assertFalse(
            filters(LibraryFilterOption.ARCHIVED, LibraryFilterOption.UNREAD).accepts(away),
        )
    }

    @Test
    fun `reading state is a three way split`() {
        val unread = book()
        val started = book()
        val done = book(finished = true)

        assertTrue(filters(LibraryFilterOption.UNREAD).accepts(unread, progression = null))
        assertFalse(filters(LibraryFilterOption.UNREAD).accepts(started, progression = 0.4))
        assertTrue(filters(LibraryFilterOption.IN_PROGRESS).accepts(started, progression = 0.4))
        assertFalse(filters(LibraryFilterOption.IN_PROGRESS).accepts(unread))
        assertTrue(filters(LibraryFilterOption.FINISHED).accepts(done))
        assertFalse(filters(LibraryFilterOption.FINISHED).accepts(started, progression = 0.4))
    }

    @Test
    fun `opening a book is not reading it`() {
        // A locator is written the moment a book is opened, so a glance
        // must not move it out of Unread.
        assertTrue(filters(LibraryFilterOption.UNREAD).accepts(book(), progression = 0.001))
        assertFalse(filters(LibraryFilterOption.IN_PROGRESS).accepts(book(), progression = 0.001))
    }

    @Test
    fun `a page of a short book is more of it than a page of a long one`() {
        // Two per cent is a page and a half of a fifty-page story and
        // eight pages into a four-hundred-page novel. It cannot mean
        // "started" for one and not the other.
        val story = book(pageCount = 50)
        val novel = book(pageCount = 400)
        assertTrue(filters(LibraryFilterOption.UNREAD).accepts(story, progression = 0.015))
        assertTrue(filters(LibraryFilterOption.IN_PROGRESS).accepts(novel, progression = 0.015))
    }

    @Test
    fun `a length nobody counted falls back to a page of a novel`() {
        assertEquals(0.01, startedAfter(null), 0.0)
        assertEquals(0.01, startedAfter(0), 0.0)
    }

    @Test
    fun `a page is never an absurd share of the book`() {
        // A four-page pamphlet is not a quarter read after one page,
        // and an omnibus is not started after two paragraphs.
        assertEquals(0.05, startedAfter(4), 0.0)
        assertEquals(0.002, startedAfter(2000), 0.0)
    }

    @Test
    fun `a finished book is finished however far in the locator sits`() {
        val done = book(finished = true)
        assertTrue(filters(LibraryFilterOption.FINISHED).accepts(done, progression = 0.3))
        assertFalse(filters(LibraryFilterOption.IN_PROGRESS).accepts(done, progression = 0.3))
    }

    @Test
    fun `an in progress book marked unread is accepted as unread regardless of progression`() {
        val started = book()
        assertTrue(
            filters(LibraryFilterOption.UNREAD).accepts(
                started,
                progression = 0.4,
                override = FinishedOverride.UNREAD,
            ),
        )
        assertFalse(
            filters(LibraryFilterOption.IN_PROGRESS).accepts(
                started,
                progression = 0.4,
                override = FinishedOverride.UNREAD,
            ),
        )
        assertFalse(
            filters(LibraryFilterOption.FINISHED).accepts(
                started,
                progression = 0.4,
                override = FinishedOverride.UNREAD,
            ),
        )
        assertTrue(
            LibraryFilters.None.accepts(
                started,
                progression = 0.4,
                override = FinishedOverride.UNREAD,
            ),
        )
    }

    @Test
    fun `saved all-reading filter includes the new states`() {
        val filters = LibraryFilters(LibraryFilters.parse("unread,in_progress,finished"))
        assertTrue(filters.accepts(book(), 0.5, FinishedOverride.PAUSED))
        assertTrue(filters.accepts(book(), 0.5, FinishedOverride.DID_NOT_FINISH))
        val selected = LibraryFilters(setOf(LibraryFilterOption.UNREAD, LibraryFilterOption.IN_PROGRESS, LibraryFilterOption.FINISHED))
        assertEquals(selected.options, LibraryFilters.parse(selected.serialise()))
        assertFalse(LibraryFilters(LibraryFilters.parse(selected.serialise())).accepts(book(), 0.5, FinishedOverride.PAUSED))
    }

    @Test
    fun `explicit choices have filters and paused books are excluded from reading`() {
        val want = LibraryFilters(setOf(LibraryFilterOption.WANT_TO_READ))
        val reading = LibraryFilters(setOf(LibraryFilterOption.IN_PROGRESS))
        val paused = LibraryFilters(setOf(LibraryFilterOption.PAUSED))
        val dnf = LibraryFilters(setOf(LibraryFilterOption.DID_NOT_FINISH))
        assertTrue(want.accepts(book(), 0.99, FinishedOverride.WANT_TO_READ))
        assertTrue(paused.accepts(book(), 0.99, FinishedOverride.PAUSED))
        assertTrue(dnf.accepts(book(), 0.99, FinishedOverride.DID_NOT_FINISH))
        assertFalse(reading.accepts(book(), 0.5, FinishedOverride.PAUSED))
        assertFalse(reading.accepts(book(), 0.5, FinishedOverride.DID_NOT_FINISH))
        assertTrue(reading.accepts(book(), 0.99, FinishedOverride.READING))
        assertTrue(reading.accepts(book(), 0.99, FinishedOverride.NONE))
    }

    @Test
    fun `richer choices select the existing unread or started shelf`() {
        assertEquals(LibraryFilterOption.UNREAD, shelfStateFor(book(), 0.99, FinishedOverride.WANT_TO_READ))
        for (choice in listOf(FinishedOverride.READING, FinishedOverride.PAUSED, FinishedOverride.DID_NOT_FINISH)) {
            assertEquals(LibraryFilterOption.IN_PROGRESS, shelfStateFor(book(), 0.0, choice))
        }
    }

    @Test
    fun `shelfStateFor classifies finished, unread overrides and the started threshold`() {
        assertEquals(
            LibraryFilterOption.UNREAD,
            shelfStateFor(book(), progression = 0.42, override = FinishedOverride.UNREAD),
        )
        assertEquals(
            LibraryFilterOption.UNREAD,
            shelfStateFor(book(finished = false), progression = 1.0, override = FinishedOverride.UNREAD),
        )
        assertEquals(
            LibraryFilterOption.FINISHED,
            shelfStateFor(book(finished = true), progression = 0.42, override = FinishedOverride.UNREAD),
        )
        assertEquals(
            LibraryFilterOption.UNREAD,
            shelfStateFor(book(pageCount = 50), progression = 0.015, override = FinishedOverride.NONE),
        )
        assertEquals(
            LibraryFilterOption.IN_PROGRESS,
            shelfStateFor(book(pageCount = 400), progression = 0.015, override = FinishedOverride.NONE),
        )
    }

    @Test
    fun `two options on one axis mean either`() {
        val both = filters(LibraryFilterOption.DOWNLOADED, LibraryFilterOption.NOT_DOWNLOADED)
        assertTrue(both.accepts(book(downloaded = true)))
        assertTrue(both.accepts(book(downloaded = false)))
    }

    @Test
    fun `options on different axes mean both`() {
        val downloadedAndUnread =
            filters(LibraryFilterOption.DOWNLOADED, LibraryFilterOption.UNREAD)
        assertTrue(downloadedAndUnread.accepts(book(downloaded = true)))
        assertFalse(downloadedAndUnread.accepts(book(downloaded = false)))
        assertFalse(downloadedAndUnread.accepts(book(downloaded = true, finished = true)))
    }

    @Test
    fun `a book not yet on the device is off Downloaded`() {
        assertFalse(filters(LibraryFilterOption.DOWNLOADED).accepts(book(downloaded = false)))
        assertTrue(filters(LibraryFilterOption.NOT_DOWNLOADED).accepts(book(downloaded = false)))
    }

    @Test
    fun `toggling puts an option in and takes it out again`() {
        val on = LibraryFilters.None.toggle(LibraryFilterOption.UNREAD)
        assertEquals(setOf(LibraryFilterOption.UNREAD), on.options)
        assertEquals(emptySet<LibraryFilterOption>(), on.toggle(LibraryFilterOption.UNREAD).options)
    }

    @Test
    fun `a selection survives being written down`() {
        val chosen = filters(LibraryFilterOption.FINISHED, LibraryFilterOption.DOWNLOADED)
        assertEquals(chosen.options, LibraryFilters.parse(chosen.serialise()))
    }

    @Test
    fun `the same selection always writes the same string`() {
        val one = filters(LibraryFilterOption.FINISHED, LibraryFilterOption.DOWNLOADED)
        val other = filters(LibraryFilterOption.DOWNLOADED, LibraryFilterOption.FINISHED)
        assertEquals(one.serialise(), other.serialise())
    }

    @Test
    fun `an unknown option is dropped rather than thrown`() {
        // A filter written by a newer version has to degrade into a
        // wider shelf, never into a crash.
        assertEquals(
            setOf(LibraryFilterOption.UNREAD),
            LibraryFilters.parse("unread,borrowed,"),
        )
        assertEquals(emptySet<LibraryFilterOption>(), LibraryFilters.parse(null))
    }
}
