package com.chmouel.liseur.reader

import android.content.Context
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.chmouel.liseur.AppContainer
import com.chmouel.liseur.R
import com.chmouel.liseur.translate.TranslationError
import com.chmouel.liseur.translate.TranslationPublicationOpener
import java.io.File
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.services.isRestricted
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.getOrElse
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderRestrictedPublicationTest {
    private val main = Executors.newSingleThreadExecutor { Thread(it, "restricted-test-main") }.asCoroutineDispatcher()

    @Test
    fun `restricted publication fails cleanly instead of reaching navigator`() = runBlocking(main) {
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
            val file = drmProtectedBook(context)
            val url = file.toURI().toString()

            // Verify Readium itself marks this EPUB restricted when opened without DRM unlock.
            val asset = container.assetRetriever.retrieve(requireNotNull(AbsoluteUrl(url))).getOrElse {
                error("Failed to retrieve test EPUB: $it")
            }
            val parsed = container.publicationOpener.open(asset, allowUserInteraction = false).getOrElse {
                asset.close()
                error("Failed to open test EPUB: $it")
            }
            val wasRestricted = parsed.isRestricted
            parsed.close()
            assertTrue("Expected Readium to flag DRM EPUB as restricted", wasRestricted)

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
                openBookHandles = container.openBookHandles,
                sessionManager = container.readingSessions,
            ).also { models.put("reader", it) }

            val failed = withTimeout(15_000) {
                reader.state.filterIsInstance<ReaderViewModel.UiState.Failure>().first()
            }
            assertEquals(R.string.reader_open_drm_protected, failed.messageRes)
            assertNull(container.openBookHandles.acquire(url))

            val translationResult = runCatching {
                TranslationPublicationOpener(context).withPublication(requireNotNull(AbsoluteUrl(url))) {
                    Unit
                }
            }
            assertTrue(
                "Expected TranslationError.Unsupported, got $translationResult",
                translationResult.exceptionOrNull() is TranslationError.Unsupported,
            )
        } finally {
            models.clear()
            Dispatchers.resetMain()
            main.close()
        }
    }

    private fun drmProtectedBook(context: Context): File =
        File.createTempFile("reader-drm", ".epub", context.cacheDir).also { file ->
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
                    "META-INF/rights.xml",
                    """<rights xmlns="http://ns.adobe.com/adept"/>""",
                )
                entry(
                    "META-INF/encryption.xml",
                    """
                    <encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container"
                                xmlns:enc="http://www.w3.org/2001/04/xmlenc#">
                      <enc:EncryptedData>
                        <enc:EncryptionMethod Algorithm="http://www.w3.org/2001/04/xmlenc#aes128-cbc"/>
                        <enc:CipherData>
                          <enc:CipherReference URI="one.xhtml"/>
                        </enc:CipherData>
                      </enc:EncryptedData>
                    </encryption>
                    """.trimIndent(),
                )
                entry(
                    "book.opf",
                    """
                    <package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="id">
                      <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                        <dc:identifier id="id">drm-test</dc:identifier>
                        <dc:title>DRM Book</dc:title>
                        <dc:language>en</dc:language>
                      </metadata>
                      <manifest>
                        <item id="one" href="one.xhtml" media-type="application/xhtml+xml"/>
                      </manifest>
                      <spine>
                        <itemref idref="one"/>
                      </spine>
                    </package>
                    """.trimIndent(),
                )
                entry("one.xhtml", "encrypted-bytes")
            }
        }
}
