package com.chmouel.liseur.translate

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.chmouel.liseur.AppContainer
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.remote.ServerKind
import com.chmouel.liseur.data.settings.ServerConnection
import com.chmouel.liseur.data.settings.TranslationContextSize
import com.chmouel.liseur.insights.UsageEvent
import com.chmouel.liseur.reader.BookEditions
import com.chmouel.liseur.reader.PublicationContext
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class WholeBookTranslationsTest {
    @Test
    fun `device editions share page identities and ignore AI instruction changes`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val container = AppContainer(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val device = object : TranslationService by DeviceTranslationService(context) {
            override val configured = kotlinx.coroutines.flow.flowOf(true)
            override suspend fun targets(source: String?) = mapOf("fr" to PairState.Ready)
        }
        try {
            val feature = ServiceTranslate(container.appSettings, container.serverConnections, container.serviceAccounts,
                listOf(device), database = container.database, scope = scope)
            container.appSettings.setTranslationProvider(device.id)
            val url = "file:///device.epub"
            container.database.bookDao().upsert(Book(url = url, title = "Book", author = null, coverPath = null,
                source = null, addedAt = 0, lastOpenedAt = null))
            val preferences = container.database.bookAiPreferencesDao()
            preferences.setTranslation(url, "Keep first person")
            val page = checkNotNull(feature.openPage("en", "fr", url))
            val edition = feature.openPinned("en", "fr", bookUrl = url)
            try {
                val identity = page.answering()
                val configuration = feature.wholeBookConfiguration("en", "fr", url)
                assertEquals(identity, feature.wholeBookIdentity("en", "fr", url))
                assertEquals(identity, edition.answering())
                preferences.setTranslation(url, "Use short sentences")
                assertEquals(configuration, feature.wholeBookConfiguration("en", "fr", url))
                assertEquals(identity, edition.answering())
            } finally {
                page.close()
                edition.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `edition context keeps the configured sentence count and resets at chapter boundaries`() = runBlocking {
        fun unit(text: String, path: String = "one") = PageSentence(text, path, null, null)
        for (size in listOf(TranslationContextSize.SMALL, TranslationContextSize.STANDARD, TranslationContextSize.LARGE)) {
            val history = EditionHistory("en")
            val count = size.sentences
            val sentences = (1..18).map { "Sentence $it." }
            history.before(unit(sentences.joinToString(" ")), count)
            val earlier = history.before(unit("More⟦1⟧text."), count)
            assertEquals(sentences.takeLast(count).joinToString(" "), TranslationContext.window(earlier, size))
            val next = history.before(unit("Next."), count)
            assertEquals(sentences.takeLast(count - 1).joinToString(" ") + "\nMore text.", TranslationContext.window(next, size))
            assertTrue(history.before(unit("New chapter.", "two"), count).isEmpty())
        }
    }

    @Test
    fun `whole-book setup failure reports a failure`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val container = AppContainer(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = WholeBookTranslations(context, container, scope)
        val events = mutableListOf<UsageEvent>()
        try {
            val preview = WholeBookPreview("file:///missing.epub", "Missing", "en", "fr", "identity", 1, 0, 0, 0, null, null, "fingerprint")
            val error = runCatching { coordinator.execute(preview, { events += it }) { _, _ -> } }.exceptionOrNull()
            assertTrue(error is java.io.IOException)
            assertEquals(listOf(UsageEvent.WHOLE_BOOK_TRANSLATION_FAILED), events)
        } finally {
            scope.cancel()
        }
    }
    @Test
    fun `completed preview validity checks configuration file and retained translation changes`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        runCatching { WorkManager.getInstance(context) }.getOrElse {
            WorkManager.initialize(context, Configuration.Builder().setExecutor { it.run() }.build())
        }
        val container = AppContainer(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = WholeBookTranslations(context, container, scope)
        val file = File(context.filesDir, "preview-validity.epub").apply { writeText("Original book") }
        val book = android.net.Uri.fromFile(file).toString()
        try {
            MockWebServer().use { server ->
                server.start()
                val url = server.url("/v1").toString()
                container.appSettings.addServer("Test", url)
                container.appSettings.selectTranslationServer(checkNotNull(ServerConnection.idOf(url)))
                container.appSettings.setTranslationServerModel(url, "stub-chat")
                container.appSettings.setTranslationTarget("fr")
                container.database.bookDao().upsert(
                    Book(url = book, title = "Book", author = null, coverPath = null,
                        source = null, addedAt = 0, lastOpenedAt = null),
                )
                coordinator.records.first()
                val feature = container.translate as ServiceTranslate
                val saved = container.savedTranslations
                val preview = WholeBookPreview(
                    book, "Book", "en", "fr", feature.wholeBookIdentity("en", "fr"), 1, 0, 0, 0, null, null,
                    checkNotNull(container.bookFingerprints.compute(book)).sha256,
                    retentionStamp = saved.retentionStamp(book),
                    configuration = feature.wholeBookConfiguration("en", "fr"),
                    evictionRevision = saved.evictionRevision(),
                )
                assertTrue(coordinator.validPreview(preview))
                container.database.bookAiPreferencesDao().setTranslation(book, "Keep first person")
                assertFalse(coordinator.validPreview(preview))
                val pinned = feature.openPinned("en", "fr", bookUrl = book)
                val approvedIdentity = pinned.answering()
                container.database.bookAiPreferencesDao().setTranslation(book, "Use short sentences")
                try {
                    pinned.translate("I left.", null, approvedIdentity, null)
                    org.junit.Assert.fail("Changed preferences must require fresh preparation")
                } catch (_: TranslationError.SettingsChanged) {
                } finally { pinned.close() }
                container.database.bookAiPreferencesDao().setTranslation(book, "")
                assertTrue(coordinator.validPreview(preview))
                container.appSettings.setTranslationTarget("de")
                assertTrue(coordinator.validPreview(preview))
                container.appSettings.setTranslationTarget("fr")
                container.appSettings.setTranslationServerModel(url, "different-model")
                assertFalse(coordinator.validPreview(preview))
                container.appSettings.setTranslationServerModel(url, "stub-chat")
                assertTrue(coordinator.validPreview(preview))
                file.writeText("Changed book")
                assertFalse(coordinator.validPreview(preview))
                file.writeText("Original book")
                assertTrue(coordinator.validPreview(preview))
                val record = saved.begin(book, "en", "fr", preview.identity, 1)
                saved.pause(book, record.generation, "paused")
                assertFalse(coordinator.validPreview(preview))
                val keptPreview = preview.copy(retentionStamp = saved.retentionStamp(book))
                assertTrue(coordinator.validPreview(keptPreview))
                val failure = WholeBookTranslations.StartFailure(book, keptPreview.retentionStamp, 1, StaleEstimate())
                assertTrue(failure.appliesTo(1, saved.getKept(book)))
                assertFalse(failure.appliesTo(2, saved.getKept(book)))
                saved.pauseBeforeBegin(keptPreview, "timeout")
                assertFalse(failure.appliesTo(1, saved.getKept(book)))
                assertFalse(coordinator.validPreview(keptPreview))
                saved.remove(book)
                assertFalse(coordinator.validPreview(keptPreview))
                val beforeClear = preview.copy(retentionStamp = saved.retentionStamp(book))
                assertTrue(coordinator.validPreview(beforeClear))
                saved.clear()
                assertFalse(coordinator.validPreview(beforeClear))
                assertEquals(0, server.requestCount)
            }
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun `pause during publication opening keeps user intent without sending a request`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        runCatching { WorkManager.getInstance(context) }.getOrElse {
            WorkManager.initialize(context, Configuration.Builder().setExecutor { it.run() }.build())
        }
        val container = AppContainer(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val opening = CompletableDeferred<Unit>()
        val hold = CompletableDeferred<Unit>()
        val coordinator = WholeBookTranslations(context, container, scope) { _, _ ->
            opening.complete(Unit)
            hold.await()
        }
        val file = File(context.filesDir, "opening.epub").apply { writeText("Fingerprint fixture") }
        val book = android.net.Uri.fromFile(file).toString()
        try {
            MockWebServer().use { server ->
                server.start()
                val url = server.url("/v1").toString()
                container.appSettings.addServer("Test", url)
                container.appSettings.selectTranslationServer(checkNotNull(ServerConnection.idOf(url)))
                container.appSettings.setTranslationServerModel(url, "stub-chat")
                container.appSettings.setTranslationTarget("fr")
                container.database.bookDao().upsert(
                    Book(url = book, title = "Opening", author = null, coverPath = null,
                        source = null, addedAt = 0, lastOpenedAt = null),
                )
                coordinator.records.first()
                val identity = (container.translate as ServiceTranslate).wholeBookIdentity("en", "fr")
                val saved = container.savedTranslations
                val old = saved.begin(book, "en", "fr", identity, 1)
                saved.pause(book, old.generation, "interrupted")
                val preview = WholeBookPreview(
                    book, "Opening", "en", "fr", identity, 1, 0, 0, 0, null, null,
                    checkNotNull(container.bookFingerprints.compute(book)).sha256,
                    retentionStamp = saved.retentionStamp(book), resumed = true,
                )
                coordinator.start(preview)
                shadowOf(context).nextStartedService
                val run = checkNotNull(coordinator.takePending())
                assertEquals(preview, run.preview)
                val events = mutableListOf<UsageEvent>()
                val worker = launch { coordinator.execute(preview, { events += it }) { _, _ -> error("No work expected") } }
                coordinator.attachCancellation(run) { worker.cancel() }
                withTimeout(10_000) { opening.await() }
                coordinator.pause(book)
                worker.join()
                assertTrue(events.isEmpty())
                coordinator.release(run)
                coordinator.resumeInterrupted()
                assertEquals("paused", saved.getKept(book)?.reason)
                assertNull(shadowOf(context).nextStartedService)
                assertEquals(0, server.requestCount)
            }
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun `missing language packs during resume stop automatic retries and preserve progress`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val container = AppContainer(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = WholeBookTranslations(context, container, scope) { _, _ ->
            throw TranslationError.NotDownloaded()
        }
        val file = File(context.filesDir, "resume.epub").apply { writeText("Source") }
        val url = android.net.Uri.fromFile(file).toString()
        try {
            container.database.bookDao().upsert(Book(url = url, title = "Book", author = null, coverPath = null,
                source = null, addedAt = 0, lastOpenedAt = null))
            MockWebServer().use { server ->
                server.start()
                val endpoint = server.url("/v1").toString()
                container.appSettings.addServer("Test", endpoint)
                container.appSettings.selectTranslationServer(checkNotNull(ServerConnection.idOf(endpoint)))
                container.appSettings.setTranslationServerModel(endpoint, "stub-chat")
                coordinator.records.first()
                val saved = container.savedTranslations
                val feature = container.translate as ServiceTranslate
                val identity = feature.wholeBookIdentity("en", "fr", url)
                val fingerprint = checkNotNull(container.bookFingerprints.compute(url)).sha256
                val first = WholeBookPreview(url, "Book", "en", "fr", identity, 2, 0, 0, 0, null, null,
                    fingerprint, retentionStamp = saved.retentionStamp(url), archive = fingerprint,
                    configuration = feature.wholeBookConfiguration("en", "fr", url))
                val job = saved.begin(url, "en", "fr", identity, 2, first)
                saved.saveBlock(url, job.generation, "one", "un", 1)
                saved.pause(url, job.generation, "interrupted")
                val resumed = first.copy(resumed = true, retentionStamp = saved.retentionStamp(url))
                val error = runCatching { coordinator.execute(resumed) { _, _ -> } }.exceptionOrNull()
                assertTrue(error is TranslationError.NotDownloaded)
                assertEquals("not_downloaded", saved.getKept(url)?.reason)
                assertFalse(coordinator.resumeAutomatically(url))
                assertEquals("un", saved.block(url, "one", true))
                assertEquals(0, server.requestCount)
            }
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun `notification pause persists before service execution and during startup`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        runCatching { WorkManager.getInstance(context) }.getOrElse {
            WorkManager.initialize(context, Configuration.Builder().setExecutor { it.run() }.build())
        }
        val container = AppContainer(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = WholeBookTranslations(context, container, scope)
        val saved = container.savedTranslations
        val book = "file:///pause-test.epub"
        try {
            container.database.bookDao().upsert(
                Book(url = book, title = "Pause", author = null, coverPath = null,
                    source = null, addedAt = 0, lastOpenedAt = null),
            )
            coordinator.records.first()
            for (stage in listOf("pending", "pending-timeout", "lazy", "starting", "cancelled")) {
                val old = saved.begin(book, "en", "fr", "identity", 1)
                saved.pause(book, old.generation, "network")
                val preview = WholeBookPreview(
                    book, "Pause", "en", "fr", "identity", 1, 0, 0, 0, null, null, "fingerprint",
                    retentionStamp = saved.retentionStamp(book), resumed = true,
                )
                coordinator.start(preview)
                assertEquals(WholeBookTranslationService::class.java.name,
                    shadowOf(context as android.app.Application).nextStartedService.component?.className)
                if (stage.startsWith("pending")) {
                    if (stage == "pending-timeout") {
                        coordinator.stopActive("timeout")
                        coordinator.stopActive()
                    } else {
                        coordinator.stopActive()
                    }
                    coordinator.stopActive("interrupted")
                    assertNull(coordinator.takePending())
                } else {
                    val run = checkNotNull(coordinator.takePending())
                    assertEquals(preview, run.preview)
                    val worker = launch(start = CoroutineStart.LAZY) {
                        coordinator.execute(preview) { _, _ -> error("No provider work expected") }
                    }
                    coordinator.attachCancellation(run) { worker.cancel() }
                    if (stage != "lazy") {
                        worker.start()
                        kotlinx.coroutines.yield()
                    }
                    if (stage == "cancelled") worker.cancel() else coordinator.stopActive()
                    worker.join()
                    coordinator.release(run)
                }
                if (stage == "cancelled") {
                    // The pause write lands on the application scope, not the worker.
                    withTimeout(10_000) {
                        while (saved.getKept(book)?.reason != "interrupted") kotlinx.coroutines.delay(20)
                    }
                    assertEquals("interrupted", saved.getKept(book)?.reason)
                    assertTrue(resumable(saved.getKept(book)?.reason))
                } else {
                    // Foreground resume waits for the application-scoped pause write.
                    coordinator.resumeInterrupted()
                    withTimeout(10_000) {
                        while (saved.getKept(book)?.reason != "paused") kotlinx.coroutines.delay(20)
                    }
                    assertEquals("$stage pause reason", "paused", saved.getKept(book)?.reason)
                    assertFalse(coordinator.resumeAutomatically(book))
                }
                assertNull(shadowOf(context).nextStartedService)
            }
        } finally {
            scope.cancel()
        }
    }
    @Test
    fun `a finished service run cannot stop the run that replaced it`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        runCatching { WorkManager.getInstance(context) }.getOrElse {
            WorkManager.initialize(context, Configuration.Builder().setExecutor { it.run() }.build())
        }
        val container = AppContainer(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = WholeBookTranslations(context, container, scope)
        val book = "file:///replaced-run.epub"
        try {
            coordinator.records.first()
            val preview = WholeBookPreview(
                book, "Replaced", "en", "fr", "identity", 1, 0, 0, 0, null, null, "fingerprint", retentionStamp = null,
            )
            assertNull(coordinator.activeBookUrl())
            coordinator.start(preview)
            assertEquals(book, coordinator.activeBookUrl())
            val first = checkNotNull(coordinator.takePending())
            coordinator.attachCancellation(first) { }
            // The worker finished and freed the slot; the old service's onDestroy has not run yet.
            coordinator.release(first)
            assertNull(coordinator.activeBookUrl())
            coordinator.start(preview.copy(bookUrl = "file:///other.epub"))
            coordinator.release(checkNotNull(coordinator.takePending()))
            assertEquals(first.attempt, coordinator.attempts.value[book])
            coordinator.start(preview)
            assertTrue(first.attempt < coordinator.attempts.value.getValue(book))
            coordinator.stopActive("timeout", first)
            coordinator.stopActive("interrupted", first)
            val second = checkNotNull(coordinator.takePending())
            var cancelled = false
            coordinator.attachCancellation(second) { cancelled = true }
            assertFalse(cancelled)
            coordinator.stopActive("interrupted", second)
            assertTrue(cancelled)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `cached edition uses the same context through packaging and only extends the matching original`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val container = AppContainer(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val jobs = WholeBookTranslations(context, container, scope)
        val file = File(context.filesDir, "local.epub")
        fun copyFixture(name: String) {
            javaClass.getResourceAsStream("/editions/$name.epub")!!.use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
        }
        copyFixture("source")
        val url = android.net.Uri.fromFile(file).toString()
        val book = Book(url = url, title = "Book", author = null, coverPath = null,
            source = null, addedAt = 0, lastOpenedAt = null)
        try {
            container.database.bookDao().upsert(book)
            MockWebServer().use { server ->
                server.start()
                val endpoint = server.url("/v1").toString()
                container.appSettings.addServer("Test", endpoint)
                container.appSettings.selectTranslationServer(checkNotNull(ServerConnection.idOf(endpoint)))
                container.appSettings.setTranslationServerModel(endpoint, "stub-chat")
                repeat(4) { server.enqueue(MockResponse.Builder().code(404).build()) }
                val cache = container.pageTranslations(url)
                val page = checkNotNull(container.translate.openPage("en", "es", url))
                try {
                    container.withTranslationPublication(url) { publication ->
                        val requests = SentenceRequests(page, EditionHistory("en"), PublicationContext.bookFacts(publication))
                        ZipFile(file).use { zip ->
                            val units = EditionArchive(zip, "en", "es", true).sentences()
                            while (true) {
                                val unit = units.next() ?: break
                                val request = requests.prepare(unit, null, page.answering())
                                if (unit.text == "Again") assertEquals("Hello", request.context)
                                cache.put(request.key, "es " + unit.text, cache.get(request.key).stamp)
                            }
                        }
                    }
                } finally {
                    page.close()
                }
                val beforeScan = server.requestCount
                val preview = jobs.prepare(url, "en", "es", literary = false)
                assertTrue(preview.cacheOnly)
                assertEquals(beforeScan, server.requestCount)
                val analysis = checkNotNull(jobs.analysis.value)
                assertTrue(analysis.progress.value.isNotBlank())
                assertEquals(preview, jobs.prepare(url, "en", "es", literary = false))
                assertFalse(jobs.validPreview(preview.copy(archive = "changed")))
                assertFalse(jobs.validPreview(preview.copy(identity = "other")))
                jobs.cancelAnalysis(analysis)
                assertEquals(null, jobs.analysis.value)
                assertEquals(preview.total, preview.cached)
                val before = server.requestCount
                jobs.execute(preview) { _, _ -> }
                assertEquals(before, server.requestCount)
                assertEquals("done", container.savedTranslations.getKept(url)?.state)
                val local = BookEditions.forBook(context, book)
                val next = jobs.preview(url, "en", "de")
                assertEquals(local.localRevisionFor(preview.sourceFingerprint), next.archive)
                // Force the recovery path to encounter missing work after a no-send approval.
                val requestsBeforeMiss = server.requestCount
                jobs.execute(next.copy(missing = 0, cached = next.total)) { _, _ -> }
                assertEquals(requestsBeforeMiss, server.requestCount)
                assertEquals("stale_estimate", container.savedTranslations.getKept(url)?.reason)
                assertEquals(local.localRevisionFor(preview.sourceFingerprint), next.archive)
                val timestamp = file.lastModified()
                copyFixture("fr")
                file.setLastModified(timestamp)
                val replaced = jobs.preview(url, "en", "de")
                assertEquals(replaced.sourceFingerprint, replaced.archive)
                assertFalse(replaced.archive == next.archive)
            }
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun `linking a local book to Sync cancels outstanding work and keeps the checkpoints`() = runBlocking {
        checkSourceChange("linked") { container, url ->
            container.database.bookDao().linkToRemote(url, "sync-book", "/book.epub", null, 1)
        }
    }

    @Test
    fun `removing a download cancels a provider request even with the archive still open`() = runBlocking {
        checkSourceChange("source_changed") { container, url ->
            container.database.bookDao().setDownloadState(url, DownloadState.REMOTE, null)
        }
    }

    @Test
    fun `replacing the file generation cancels the previous run`() = runBlocking {
        checkSourceChange("source_changed") { container, url ->
            container.database.bookDao().markDownloaded(url, url, 42, 42)
        }
    }

    private suspend fun checkSourceChange(
        reason: String, change: suspend (AppContainer, String) -> Unit,
    ) = kotlinx.coroutines.coroutineScope {
        val context = ApplicationProvider.getApplicationContext<Context>()
        runCatching { WorkManager.getInstance(context) }.getOrElse {
            WorkManager.initialize(context, Configuration.Builder().setExecutor { it.run() }.build())
        }
        val container = AppContainer(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = WholeBookTranslations(context, container, scope)
        val file = File(context.filesDir, "linking.epub")
        javaClass.getResourceAsStream("/editions/source.epub")!!.use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        val url = android.net.Uri.fromFile(file).toString()
        val dao = container.database.bookDao()
        try {
            container.database.remoteServerDao().upsert(
                RemoteServer(
                    kind = ServerKind.LISEUR_SYNC, baseUrl = "https://sync.example.com", username = null,
                    passwordCipher = null, apiKeyCipher = null, accountId = null, userId = null, koboTokenCipher = null,
                    canDownload = true, addedAt = 0, catalogSyncedAt = null, positionSyncedAt = null, syncToken = null,
                ),
            )
            dao.upsert(Book(url = url, title = "Book", author = null, coverPath = null,
                source = null, addedAt = 0, lastOpenedAt = null))
            coordinator.records.first()
            val saved = container.savedTranslations
            MockWebServer().use { server ->
                server.start()
                val endpoint = server.url("/v1").toString()
                container.appSettings.addServer("Test", endpoint)
                container.appSettings.selectTranslationServer(checkNotNull(ServerConnection.idOf(endpoint)))
                container.appSettings.setTranslationServerModel(endpoint, "stub-chat")
                server.enqueue(MockResponse.Builder().code(404).build())
                val preview = coordinator.preview(url, "en", "fr")
                val requestsBeforeStart = server.requestCount
                // Leave the provider request pending while the library changes.
                val worker = launch(Dispatchers.Default) { coordinator.execute(preview) { _, _ -> } }
                try {
                    withTimeout(10_000) {
                        while (server.requestCount == requestsBeforeStart) kotlinx.coroutines.delay(20)
                        // A page miss with exactly the same identity must not wait for the edition.
                        val reader = object : SentenceTranslator {
                            override val source = "en"
                            override val target = "fr"
                            override val destination = "test"
                            override suspend fun answering() = preview.identity
                            override suspend fun translate(sentence: String, context: String?, identity: String, book: BookFacts?) =
                                Translated("Bonjour", identity)
                            override fun close() = Unit
                        }
                        val page = SentenceTranslations(reader, container.pageTranslations(url))
                        assertEquals("Bonjour", page.resolve(PageSentence("Hi", "ch.xhtml", null, null), null).text)
                        page.release()
                        val job = checkNotNull(saved.getKept(url))
                        saved.saveBlock(url, job.generation, "one", "un", 1)
                        change(container, url)
                        worker.join()
                    }
                    val paused = checkNotNull(saved.getKept(url))
                    assertEquals("paused", paused.state)
                    assertEquals(reason, paused.reason)
                    assertFalse(resumable(paused.reason))
                    assertEquals("un", saved.block(url, "one", true))
                    coordinator.delete(paused)
                    assertNull(saved.block(url, "one", true))
                } finally {
                    worker.cancelAndJoin()
                }
            }
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun `a new key holds a paused job for a new check`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        runCatching { WorkManager.getInstance(context) }.getOrElse {
            WorkManager.initialize(context, Configuration.Builder().setExecutor { it.run() }.build())
        }
        val container = AppContainer(context)
        val book = "file:///new-key.epub"
        container.database.bookDao().upsert(
            Book(url = book, title = "Book", author = null, coverPath = null,
                source = null, addedAt = 0, lastOpenedAt = null),
        )
        val saved = container.savedTranslations
        val run = saved.begin(book, "en", "fr", "identity", 1)
        saved.pause(book, run.generation, "network")
        container.serverConnections.commitKey(owner = "https://example.com:443", op = {})
        withTimeout(10_000) {
            // The commit runs on the main looper, which this test thread holds.
            while (saved.getKept(book)?.reason != "settings_changed") {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                kotlinx.coroutines.delay(20)
            }
        }
        assertFalse(resumable(saved.getKept(book)?.reason))
    }
}
