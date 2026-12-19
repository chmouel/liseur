package com.chmouel.liseur.reader

import android.content.Context
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.chmouel.liseur.AppContainer
import com.chmouel.liseur.audiobook.AudioStart
import com.chmouel.liseur.audiobook.AudioPlayback
import com.chmouel.liseur.audiobook.AudioTracks
import com.chmouel.liseur.audiobook.Timeline
import com.chmouel.liseur.data.db.AnnotationKind
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookAnnotation
import com.chmouel.liseur.data.remote.Recording
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.readaloud.isSpokenBookmark
import com.chmouel.liseur.readaloud.spokenBookmark
import com.chmouel.liseur.reader.annotations.locator
import java.io.File
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderSpokenBookmarkTest {
    private val main = Executors.newSingleThreadExecutor { Thread(it, "reader-spoken-test-main") }.asCoroutineDispatcher()

    @Test
    fun `spoken bookmarks stay excluded from page ribbon and toggleBookmark and deduplicate by parsed Locator`() = runBlocking(main) {
        Dispatchers.setMain(main)
        val models = ViewModelStore()
        try {
            val context = ApplicationProvider.getApplicationContext<Context>()
            runCatching { WorkManager.getInstance(context) }.getOrElse {
                WorkManager.initialize(
                    context,
                    Configuration.Builder().setExecutor { it.run() }.build(),
                )
            }
            val container = AppContainer(context)
            val file = book(context)
            val url = file.toURI().toString()
            container.database.bookDao().upsert(
                Book(
                    url = url,
                    title = "Spoken bookmark test",
                    author = null,
                    coverPath = null,
                    source = null,
                    addedAt = 0,
                    lastOpenedAt = null,
                ),
            )
            val reader = ReaderViewModel(
                bookUrl = requireNotNull(AbsoluteUrl(url)),
                bookId = url,
                assetRetriever = container.assetRetriever,
                publicationOpener = container.publicationOpener,
                progressDao = container.database.readingProgressDao(),
                bookDao = container.database.bookDao(),
                annotationDao = container.database.annotationDao(),
                typographyDao = container.database.typographyDao(),
                bookScreenDao = container.database.bookScreenDao(),
                readingModeDao = container.database.bookReadingModeDao(),
                library = container.libraryRepository,
                prefsRepo = container.readerPreferences,
                readingPace = container.readingPace,
                positionSync = container.positionSync,
                appSettings = container.appSettings,
                positionPublisher = container.readingPositions,
                downloads = container.bookDownloads,
                seriesExtras = container.seriesExtras,
                remoteAccount = container.remoteAccount,
                userFonts = container.userFonts,
                sessionManager = container.readingSessions,
            ).also { models.put("reader", it) }

            withTimeout(15_000) {
                reader.state.filterIsInstance<ReaderViewModel.UiState.Ready>().first()
            }

            val pagePlace = Locator(
                href = Url("one.xhtml")!!,
                mediaType = MediaType.XHTML,
                locations = Locator.Locations(progression = 0.25, position = 2),
                text = Locator.Text(highlight = "Spoken sentence."),
            )
            reader.onLocatorChanged(pagePlace, NavigatorPositionEvent.LOCAL_JUMP)

            val recording = Recording(
                title = "Audiobook",
                sourceLabel = "Local",
                tracks = AudioTracks(listOf(0L), 60_000L),
                chapters = emptyList(),
                checkpointKey = "key",
                snapshot = "edition-1",
                aligned = true,
                load = { Timeline(emptyList()) },
                media = { emptyList() },
                valid = flowOf(true),
                revalidate = { true },
            )
            val audio = AudioPlayback(
                start = AudioStart(recording, Timeline(emptyList()), 12_345L),
                position = MutableStateFlow(12_345L),
                passage = MutableStateFlow(null),
                word = MutableStateFlow(null),
                seeks = MutableStateFlow(0L),
                seek = {},
                followVisible = {},
            )
            val spoken = ReadAloudUi(
                bookId = url,
                playing = true,
                utterance = pagePlace,
                utteranceText = "Spoken sentence.",
                audiobook = audio,
            ).spokenBookmark()!!

            // Saving a spoken bookmark does not mark the page as bookmarked.
            reader.bookmarkSpoken(spoken)
            reader.bookmarkSpoken(spoken)
            withTimeout(5_000) { reader.annotations.first { it.size == 1 } }
            assertFalse(reader.bookmarked.value)
            assertTrue(reader.annotations.value.single().locator()?.isSpokenBookmark == true)

            // Saving the same spoken bookmark again (with Long audio time) deduplicates.
            reader.bookmarkSpoken(spoken)
            // Saving an equivalent spoken bookmark whose stored JSON has different key ordering also deduplicates.
            val stored = reader.annotations.value.single()
            val reorderedJson = JSONObject()
                .put("text", JSONObject().put("highlight", "Spoken sentence."))
                .put(
                    "locations",
                    JSONObject()
                        .put("position", 2)
                        .put("progression", 0.25)
                        .put("totalProgression", 0.0)
                        .put("liseurAudioTimeMs", 12_345)
                        .put("liseurAudioSnapshot", "edition-1")
                        .put("liseurSpokenBookmark", true),
                )
                .put("type", "application/xhtml+xml")
                .put("href", "one.xhtml")
                .toString()
            assertNotEquals(stored.locatorJson, reorderedJson)
            container.database.annotationDao().upsert(stored.copy(locatorJson = reorderedJson))
            withTimeout(5_000) { reader.annotations.first { it.single().locatorJson == reorderedJson } }
            assertEquals(stored.locator(), reader.annotations.value.single().locator())

            reader.bookmarkSpoken(spoken)
            assertEquals(1, container.database.annotationDao().forBook(url).size)

            // toggleBookmark adds a regular page bookmark without removing the spoken bookmark.
            reader.toggleBookmark(place = pagePlace)
            withTimeout(5_000) { reader.annotations.first { it.size == 2 } }
            withTimeout(5_000) { reader.bookmarked.first { it } }
            val bookmarksAfterAdd = reader.annotations.value.filter { it.kind == AnnotationKind.BOOKMARK.name }
            assertEquals(2, bookmarksAfterAdd.size)
            assertEquals(1, bookmarksAfterAdd.count { it.locator()?.isSpokenBookmark == true })
            assertEquals(1, bookmarksAfterAdd.count { it.locator()?.isSpokenBookmark != true })

            // Toggling again removes only the regular page bookmark, keeping the spoken bookmark.
            reader.toggleBookmark(place = pagePlace)
            withTimeout(5_000) { reader.annotations.first { it.size == 1 } }
            withTimeout(5_000) { reader.bookmarked.first { !it } }
            val remaining: BookAnnotation = reader.annotations.value.single()
            assertTrue(remaining.locator()?.isSpokenBookmark == true)
        } finally {
            models.clear()
            Dispatchers.resetMain()
            main.close()
        }
    }

    private fun book(context: Context): File = File.createTempFile("reader-spoken", ".epub", context.cacheDir).also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            fun entry(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
            entry("mimetype", "application/epub+zip")
            entry(
                "META-INF/container.xml",
                """
                <container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0">
                  <rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles>
                </container>
                """.trimIndent(),
            )
            entry(
                "book.opf",
                """
                <package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="id">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:identifier id="id">spoken-bookmark-test</dc:identifier><dc:title>Spoken bookmark test</dc:title><dc:language>en</dc:language>
                  </metadata>
                  <manifest><item id="one" href="one.xhtml" media-type="application/xhtml+xml"/></manifest>
                  <spine><itemref idref="one"/></spine>
                </package>
                """.trimIndent(),
            )
            entry(
                "one.xhtml",
                """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>one</title></head><body>""" +
                    (1..50).joinToString("") { "<p>Paragraph $it with a spoken sentence for testing.</p>" } + "</body></html>",
            )
        }
    }
}
