package com.chmouel.liseur.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.library.BookRemovalTest
import com.chmouel.liseur.reader.progress.ExactLocatorAnchor
import com.chmouel.liseur.reader.progress.ResourceAnchor
import com.chmouel.liseur.translate.EditionArchive
import com.chmouel.liseur.translate.PairState
import com.chmouel.liseur.translate.stateFor
import java.io.IOException
import java.io.File
import java.util.zip.ZipFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.asset.ContainerAsset
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.use
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class BookEditionsTest {
    @Test
    fun paragraphTakesPrecedenceOverSourcePagination() {
        val place = Locator(
            href = Url("one.xhtml")!!,
            mediaType = MediaType.XHTML,
            locations = Locator.Locations(
                progression = 0.4,
                otherLocations = mapOf("cssSelector" to "#part33"),
            ),
            text = Locator.Text(highlight = "Bonjour"),
        )
        assertEquals(null, editionParagraph(place, mapOf("other.xhtml" to setOf("part33"))))
        assertEquals(null, editionParagraph(place, mapOf("one.xhtml" to setOf("other"))))
        val target = requireNotNull(editionParagraph(place, mapOf("one.xhtml" to setOf("part33"))))
        assertEquals(listOf("part33"), target.locations.fragments)
        assertEquals(null, target.locations.progression)
        assertEquals(null, target.text.highlight)
    }

    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun multilingualBook(chapterOnly: Boolean = true): File {
        val file = File(context.cacheDir, "languages.epub")
        ZipOutputStream(file.outputStream()).use { zip ->
            fun add(path: String, text: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.encodeToByteArray())
                zip.closeEntry()
            }
            add("mimetype", "application/epub+zip")
            add("META-INF/container.xml", """<container xmlns:r="http://www.idpf.org/2013/rendition">
                <rootfiles><rootfile full-path="book.opf" r:language="en"/>
                <rootfile full-path="liseur-fr-book.opf" r:language="fr"/></rootfiles></container>""")
            add("book.opf", "<package/>")
            add("liseur-fr-book.opf", """<item href="liseur-fr-one.xhtml"/>""")
            add("one.xhtml", """<p id="one"><span id="two">Hello</span></p>""")
            add("liseur-fr-one.xhtml", """<p id="one"><a href="liseur-fr-one.xhtml#one">Bonjour</a></p>""")
            val fragments = if (chapterOnly) "" else """
                <ul><li><a href="one.xhtml#one"/></li><li><a href="liseur-fr-one.xhtml#one"/></li></ul>
                <ul><li><a href="one.xhtml#two"/></li><li><a href="liseur-fr-one.xhtml#three"/></li></ul>"""
            add("liseur-renditions.xhtml", """<html><body><nav><ul><li><a href="one.xhtml"/></li>
                <li><a href="liseur-fr-one.xhtml"/></li></ul>$fragments</nav></body></html>""")
        }
        return file
    }

    private fun book(url: String, source: String? = null) =
        Book(url = url, title = "Book", author = null, coverPath = null, source = source, addedAt = 0, lastOpenedAt = null)

    @Test
    fun excludesDeclaredSourceFromFirstTranslation() {
        val targets = editionTargets(listOf("en-GB"))
        assertFalse("en" in targets)
        assertTrue("fr" in targets)
    }

    @Test
    fun deviceTargetsKeepTheProvidersGenericPortugueseModel() {
        val pairs = mapOf("pt" to PairState.NeedsDownload, "en" to PairState.Ready, "de" to PairState.Ready)
        assertEquals(listOf("pt"), editionTargets(listOf("en-GB", "de"), pairs.keys))
        assertEquals(PairState.NeedsDownload, pairs.stateFor("pt-BR"))
        assertEquals(PairState.Ready, (pairs + ("pt" to PairState.Ready)).stateFor("pt-PT"))
        assertTrue(editionTargets(listOf("pt-BR"), listOf("pt")).isEmpty())
    }

    @Test
    fun onlyDistinctNamedRenditionsAreOfferedWithTheirOriginalFileTags() {
        assertEquals(listOf("eng", "fr-CA"), installedTags(listOf("eng", "en", "und", "fr-CA", "fr-ca", "qq")))
    }

    @Test
    fun detailsKeepTheOriginalEvenWhenOnlyTheTranslationHasAKnownLanguage() {
        val menu = EditionMenuState()
        menu.declared = listOf("en", "fr")
        assertFalse(menu.available)
        menu.tags = installedTags(listOf("mul", "fr"))
        assertTrue(menu.available)
        assertEquals("mul", menu.currentTag)
        menu.selected = "fr"
        assertEquals("fr", menu.currentTag)
        menu.tags = installedTags(listOf("en"))
        assertFalse(menu.available)
        assertEquals("en", menu.currentTag)
        assertTrue(installedTags(listOf("und")).isEmpty())
    }

    @Test
    fun detailsObserveSelectionsAndInstallsMadeByAnotherInstance() = runBlocking {
        val copy = book("file:///observer.epub")
        val observer = BookEditions.forBook(context, copy)
        val worker = BookEditions.forBook(context, copy)
        val changes = observer.changes().produceIn(this)
        try {
            withTimeout(5_000) {
                assertEquals(BookEditions.Change.FILE, changes.receive())
                worker.choose("fr")
                assertEquals(BookEditions.Change.SELECTION, changes.receive())
                assertEquals("fr", observer.chosen)
                worker.file.parentFile!!.mkdirs()
                val epub = multilingualBook()
                worker.install(epub, epub.inputStream().editionDigest())
                assertEquals(BookEditions.Change.FILE, changes.receive())
            }
        } finally {
            changes.cancel()
            BookEditions.forget(context, listOf(copy.url))
        }
    }

    @Test
    fun offlineEditionBelongsToTheDownloadedCopyAcrossDisconnect() = runBlocking {
        val copy = book("remote:book").copy(localUri = "file:///copy.epub", downloadedAt = 7)
        val linked = copy.copy(remoteUuid = "linked")
        val detached = copy.copy(linkGeneration = 1)
        assertEquals(BookEditions.editionKey(linked), BookEditions.editionKey(detached))
        val editions = BookEditions.forBook(context, copy)
        editions.file.parentFile!!.mkdirs()
        val temp = multilingualBook()
        val revision = temp.inputStream().editionDigest()
        assertThrows(IOException::class.java) { editions.install(temp, "outdated") }
        editions.install(temp, revision)
        editions.choose("fr")
        val offline = BookEditions.forBook(context, detached)
        assertEquals(revision, offline.revision)
        assertEquals("fr", offline.chosen)
        assertNotEquals(editions.workKey, offline.workKey)
        assertNotEquals(offline.key, BookEditions.editionKey(copy.copy(downloadedAt = 8)))
        BookEditions.forget(context, listOf(copy.url))
        assertFalse(offline.file.exists())
        assertEquals(null, offline.chosen)
    }

    @Test
    fun clearingInstalledEditionsKeepsTheOriginalAndRefusesAChangedInventory() = runBlocking {
        val original = File(context.cacheDir, "source.epub").apply { writeText("Source") }
        val copy = book(android.net.Uri.fromFile(original).toString())
        val edition = BookEditions.forBook(context, copy)
        edition.serverFile.parentFile!!.mkdirs()
        val server = multilingualBook()
        edition.install(server, server.inputStream().editionDigest())
        val before = checkNotNull(BookEditions.inventory(context, copy))
        edition.installLocal(multilingualBook(), "fr", original.inputStream().editionDigest())
        assertThrows(IllegalStateException::class.java) { edition.removeCachedEditions(before) }
        assertTrue(edition.localFile.exists())
        assertTrue(edition.serverFile.exists())
        edition.removeCachedEditions(checkNotNull(BookEditions.inventory(context, copy)))
        assertEquals(null, BookEditions.inventory(context, copy))
        assertEquals("Source", original.readText())
    }

    @Test
    fun clearingCachedEditionsRemovesStaleAndUnverifiedLocalCopies() = runBlocking {
        val original = File(context.cacheDir, "stale-source.epub").apply { writeText("Original") }
        val copy = book(android.net.Uri.fromFile(original).toString())
        try {
            val installed = BookEditions.forBook(context, copy)
            installed.localFile.parentFile!!.mkdirs()
            installed.installLocal(multilingualBook(), "fr", original.inputStream().editionDigest())
            installed.choose("fr")
            assertTrue(installed.hasLocal)

            // Replace the source bytes so the local edition becomes stale (hasLocal == false).
            original.writeText("Replaced source")
            val stale = BookEditions.forBook(context, copy)
            assertFalse(stale.hasLocal)
            val staleInventory = checkNotNull(BookEditions.inventory(context, copy))
            assertTrue(staleInventory.localRevision != null)

            // Mismatched expected local revision is still refused.
            val tampered = staleInventory.copy(localRevision = "wrong-digest")
            assertThrows(IllegalStateException::class.java) { stale.removeCachedEditions(tampered) }
            assertTrue(stale.localFile.exists())

            // Matching stale inventory clears the stale localFile and its metadata without requiring hasLocal.
            stale.removeCachedEditions(staleInventory)
            assertFalse(stale.localFile.exists())
            assertEquals(null, BookEditions.inventory(context, copy))
            assertEquals("en", stale.chosen)

            // An unverified localFile with no stored local-revision preference is also cleared.
            multilingualBook().copyTo(stale.localFile, overwrite = true)
            val unverified = BookEditions.forBook(context, copy)
            assertFalse(unverified.hasLocal)
            val unverifiedInventory = checkNotNull(BookEditions.inventory(context, copy))
            assertEquals(null, unverifiedInventory.localRevision)
            unverified.removeCachedEditions(unverifiedInventory)
            assertFalse(unverified.localFile.exists())
            assertEquals(null, BookEditions.inventory(context, copy))
            assertEquals("Replaced source", original.readText())
        } finally {
            BookEditions.forget(context, listOf(copy.url))
            original.delete()
        }
    }

    @Test
    fun previouslyInstalledSyncLanguageStillWinsWhenALocalCopyExists() = runBlocking {
        val original = File(context.cacheDir, "source.epub").apply { writeText("Source") }
        val copy = book(android.net.Uri.fromFile(original).toString())
        val edition = BookEditions.forBook(context, copy)
        edition.serverFile.parentFile!!.mkdirs()
        multilingualBook().copyTo(edition.serverFile)
        edition.installLocal(multilingualBook(), "fr", original.inputStream().editionDigest())
        val reopened = BookEditions.forBook(context, copy)
        reopened.choose("fr")
        assertTrue(reopened.hasLocal)
        assertEquals(reopened.serverFile, reopened.file)
    }

    @Test
    fun interruptedLocalRemovalResetsOnlyTheMissingEdition() = runBlocking {
        val original = File(context.cacheDir, "interrupted.epub").apply { writeText("Source") }
        val copy = book(android.net.Uri.fromFile(original).toString())
        val edition = BookEditions.forBook(context, copy)
        edition.localFile.parentFile!!.mkdirs()
        edition.installLocal(multilingualBook(), "fr", original.inputStream().editionDigest())
        edition.choose("fr")
        assertFalse(BookEditions.reconcileMissingLocal(context, copy))
        assertEquals("fr", edition.chosen)
        assertTrue(edition.localFile.delete())
        assertTrue(BookEditions.reconcileMissingLocal(context, copy))
        assertEquals("en", edition.chosen)
        assertEquals("Source", original.readText())
    }

    @Test
    fun replacingAnOriginalInPlaceInvalidatesItsLocalEdition() = runBlocking {
        val original = File(context.cacheDir, "original.epub").apply { writeText("First") }
        val copy = book(android.net.Uri.fromFile(original).toString())
        val editions = BookEditions.forBook(context, copy)
        editions.localFile.parentFile!!.mkdirs()
        val local = File(context.cacheDir, "translation.epub")
        javaClass.getResourceAsStream("/editions/fr.epub")!!.use { input ->
            local.outputStream().use { input.copyTo(it) }
        }
        val fingerprint = original.inputStream().editionDigest()
        val revision = local.inputStream().editionDigest()
        editions.installLocal(local, "fr", fingerprint)
        val reopened = BookEditions.forBook(context, copy)
        assertEquals(revision, reopened.localRevisionFor(fingerprint))
        assertEquals(editions.localFile, reopened.file)

        val timestamp = original.lastModified()
        original.writeText("Other")
        original.setLastModified(timestamp)
        val replacement = BookEditions.forBook(context, copy)
        assertEquals(editions.key, replacement.key)
        assertFalse(replacement.hasLocal)
        assertFalse(replacement.file.exists())
        assertEquals(null, replacement.localRevisionFor(fingerprint))
        assertEquals(null, reopened.localRevisionFor(original.inputStream().editionDigest()))
    }

    @Test
    fun firstSwitchResolvesAnOriginalStructuralLocatorAndKeepsLocalOnlyLanguages() = runBlocking {
        val original = File(context.cacheDir, "original.epub").apply { writeText("Original") }
        val copy = book(android.net.Uri.fromFile(original).toString())
        val editions = BookEditions.forBook(context, copy)
        editions.localFile.parentFile!!.mkdirs()
        val local = File(context.cacheDir, "local.epub")
        javaClass.getResourceAsStream("/editions/fr.epub")!!.use { input ->
            local.outputStream().use { input.copyTo(it) }
        }
        editions.installLocal(local, "fr", original.inputStream().editionDigest())
        val locator = Locator(
            href = Url("Book/ch.xhtml")!!,
            mediaType = MediaType.XHTML,
            locations = Locator.Locations(otherLocations = mapOf("cssSelector" to "body > p:nth-of-type(2)")),
            text = Locator.Text(highlight = "Again"),
        )
        val resolved = editions.originalAnchor(locator)
        assertEquals(listOf("liseur-p2"), editionParagraph(resolved, mapOf("Book/ch.xhtml" to setOf("liseur-p2")))?.locations?.fragments)
        editions.choose("fr")
        val remote = multilingualBook()
        val server = File(context.cacheDir, "server.epub")
        ZipFile(remote).use { zip ->
            ZipOutputStream(server.outputStream()).use { output ->
                for (entry in zip.entries()) {
                    output.putNextEntry(ZipEntry(entry.name.replace("liseur-fr-", "liseur-es-")))
                    val text = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                    output.write(text.replace("liseur-fr-", "liseur-es-").replace("\"fr\"", "\"es\"").toByteArray())
                    output.closeEntry()
                }
            }
        }
        val revision = server.inputStream().editionDigest()
        editions.install(server, revision)
        editions.syncServerLanguage(
            com.chmouel.liseur.data.remote.EditionStatus(true, "source", revision, null, null, null, null,
                languages = listOf("en", "es"), readingLanguage = "es"),
            "fr",
        )
        assertEquals("fr", editions.chosen)
        assertEquals(editions.localFile, editions.file)
        val index = checkNotNull(BookEditions.inventory(context, copy))
        assertEquals(setOf("fr"), index.local)
        assertEquals(setOf("es"), index.server)
        assertEquals("en", index.original)
        assertThrows(IllegalStateException::class.java) { editions.removeLocal(index.copy(localRevision = "stale")) }
        assertTrue(editions.hasLocal)
        editions.removeLocal(index)
        assertEquals("en", editions.chosen)
        assertFalse(editions.localFile.exists())
        assertEquals(revision, editions.serverFile.inputStream().editionDigest())
        assertEquals("Original", original.readText())
        editions.syncServerLanguage(
            com.chmouel.liseur.data.remote.EditionStatus(true, "source", revision, null, null, null, null,
                languages = listOf("en", "es"), readingLanguage = "es"),
            "en",
        )
        assertEquals("en", editions.chosen)
        editions.choose("es")
        assertEquals(editions.serverFile, editions.file)
        BookEditions.forget(context, listOf(copy.url))
        assertFalse(editions.localFile.exists())
        assertFalse(editions.serverFile.exists())
    }

    @Test
    fun onlyTheGoogleRenditionIsCreditedAfterAppendingAndReopening() = runBlocking {
        val source = File(context.cacheDir, "source.epub")
        javaClass.getResourceAsStream("/editions/source.epub")!!.use { input ->
            source.outputStream().use { input.copyTo(it) }
        }
        suspend fun append(input: File, tag: String, google: Boolean): File {
            val result = File(context.cacheDir, "$tag.epub")
            ZipFile(input).use { zip ->
                EditionArchive(zip, "en", tag, markers = false, mlKit = google).write(result) { it.text }
            }
            return result
        }
        val file = append(append(source, "fr", true), "es", false)
        val book = book(file.toURI().toString())
        val retriever = AssetRetriever(context.contentResolver, DefaultHttpClient())
        val editions = BookEditions.forBook(context, book)
        for (language in listOf("fr", "es", "fr", "en")) {
            val asset = retriever.retrieve(requireNotNull(AbsoluteUrl(book.url))).getOrElse { error(it.toString()) }
            editions.select(asset, editions.languages(asset), language).use {
                assertEquals(language, language == "fr", editions.googleCredit)
            }
        }
    }

    @Test
    fun bothLanguagesRestoreOnlySharedParagraphs() = runBlocking {
        verifySharedParagraphs(chapterOnly = false)
    }

    @Test
    fun chapterOnlyMapsUseIdsPresentInBothChapters() = runBlocking {
        verifySharedParagraphs(chapterOnly = true)
    }

    private suspend fun verifySharedParagraphs(chapterOnly: Boolean) {
        val book = book(multilingualBook(chapterOnly).toURI().toString())
        val editions = BookEditions.forBook(context, book)
        val retriever = AssetRetriever(context.contentResolver, DefaultHttpClient())
        val original = Locator(
            href = Url("/one.xhtml")!!,
            mediaType = MediaType.XHTML,
            locations = Locator.Locations(
                progression = 0.6, totalProgression = 0.35, position = 812,
                fragments = listOf("foreign"),
                otherLocations = mapOf("cssSelector" to "#one", "liseurAnchor" to 1),
            ),
            text = Locator.Text(highlight = "Hello"),
        )
        val translated = ResourceAnchor.fromSync(
            ExactLocatorAnchor.coarse(original).toJSON().toString(),
        )
        for ((language, saved) in listOf("fr" to original, "en" to translated)) {
            editions.choose(language)
            val asset = retriever.retrieve(requireNotNull(AbsoluteUrl(book.url))).getOrElse { error(it.toString()) }
            editions.select(asset, editions.languages(asset)).use {
                assertEquals(mapOf("one.xhtml" to setOf("one")), editions.paragraphs)
                for (remote in listOf(false, true)) {
                    val resume = requireNotNull(readerResume(
                        saved, 0.35, listOf("one.xhtml"), language == "fr", editions.paragraphs, remote,
                    ) { error("The chapter exists") })
                    val target = requireNotNull(resume.paragraph)
                    assertEquals("one.xhtml", target.href.toString())
                    assertEquals(listOf("one"), target.locations.fragments)
                    assertEquals(null, target.text.highlight)
                    assertEquals(null, target.locations.progression)
                    assertEquals(0.6, resume.place.locations.progression!!, 0.0)
                    assertEquals(null, resume.place.locations.position)
                    assertTrue(resume.place.locations.fragments.isEmpty())
                    assertFalse(ExactLocatorAnchor.isExact(resume.place))
                }
            }
        }
    }

    @Test
    fun resumeFallsBackToChapterThenBookWithoutUsingTheOtherLanguagesQuote() {
        val saved = Locator(
            href = Url("one.xhtml")!!,
            mediaType = MediaType.XHTML,
            locations = Locator.Locations(
                progression = 0.45,
                otherLocations = mapOf("cssSelector" to "#absent", "liseurAnchor" to 1),
            ),
            text = Locator.Text(highlight = "Hello"),
        )
        val paragraphs = mapOf("one.xhtml" to setOf("one"))
        val order = listOf("one.xhtml")
        for (remote in listOf(false, true)) {
            val original = readerResume(saved, 0.2, order, false, paragraphs, remote) { null }
            assertEquals(saved, original?.place)
            val chapter = readerResume(saved, 0.2, order, true, paragraphs, remote) { null }
            assertEquals(null, chapter?.paragraph)
            assertEquals(ResourceAnchor.sanitize(saved), chapter?.place)
            val next = saved.copy(href = Url("next.xhtml")!!, text = Locator.Text())
            val fraction = readerResume(saved, 0.2, listOf("next.xhtml"), true, paragraphs, remote) {
                assertEquals(0.2, it, 0.0)
                next
            }
            assertEquals(next, fraction?.place)
            assertEquals(null, fraction?.paragraph)
        }
    }

    @Test
    fun translatedChaptersKeepOriginalAddressesAndLinks() = runBlocking {
        verifyFrench(book(multilingualBook().toURI().toString()))
    }

    @Test
    fun pickedDocumentsAndWatchedFoldersCanSwitchLanguages() = runBlocking {
        val authority = "com.chmouel.liseur.test.editions"
        Robolectric.buildContentProvider(BookRemovalTest.FakeDocs::class.java).create(authority)
        BookRemovalTest.FakeDocs.files = mapOf("book.epub" to multilingualBook())
        try {
            verifyFrench(book("content://$authority/document/book.epub"))
            val tree = "content://$authority/tree/books"
            verifyFrench(book("$tree/document/book.epub", tree))
        } finally {
            BookRemovalTest.FakeDocs.files = emptyMap()
        }
    }

    private suspend fun verifyFrench(book: Book) {
        val url = book.url
        val editions = BookEditions.forBook(context, book)
        editions.choose("fr")
        val retriever = AssetRetriever(context.contentResolver, DefaultHttpClient())
        assertEquals(listOf("en", "fr"), editions.languages(retriever))
        val original = retriever.retrieve(requireNotNull(AbsoluteUrl(url))).getOrElse { error(it.toString()) }
        val selected = editions.select(original, editions.languages(original)) as ContainerAsset
        try {
            suspend fun read(path: String): String =
                selected.container[Url(path)!!]!!.use { it.read().getOrElse { error(it.toString()) }.decodeToString() }
            assertEquals("""<item href="one.xhtml"/>""", read("book.opf"))
            assertTrue(read("one.xhtml").contains("""href="one.xhtml#one">Bonjour"""))
        } finally {
            selected.close()
        }
    }
}
