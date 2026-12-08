package com.chmouel.liseur.translate

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.chmouel.liseur.AppContainer
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.settings.ServerConnection
import com.chmouel.liseur.insights.UsageEvent
import java.io.File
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
    fun `whole-book outcomes follow persisted completion and reporter failure cannot undo it`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val container = AppContainer(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            for (index in 0..3) {
                container.database.bookDao().upsert(Book(url = "file:///outcome-$index.epub", title = "Book", author = null,
                    coverPath = null, source = null, addedAt = 0, lastOpenedAt = null))
            }
            val coordinator = WholeBookTranslations(context, container, scope)
            coordinator.records.first()
            val saved = container.savedTranslations
            val events = mutableListOf<UsageEvent>()
            for ((index, failed) in listOf(0, 1, 0).withIndex()) {
                val book = "file:///outcome-$index.epub"
                val record = saved.begin(book, "en", "fr", "identity", 1)
                val store = coordinator.store(book, generation = record.generation, total = 1, report = {
                    events += it
                    if (index == 2) error("reporter unavailable")
                })
                store.commit("key-$index", if (failed == 0) "translated" else null, 1 - failed, failed)
                store.finish(1 - failed, failed)
                assertEquals("done", saved.getKept(book)?.state)
            }
            assertEquals(listOf(UsageEvent.WHOLE_BOOK_TRANSLATION_COMPLETED, UsageEvent.WHOLE_BOOK_TRANSLATION_PARTIAL,
                UsageEvent.WHOLE_BOOK_TRANSLATION_COMPLETED), events)
            val book = "file:///outcome-3.epub"
            val record = saved.begin(book, "en", "fr", "identity", 1)
            val store = coordinator.store(book, generation = record.generation, total = 1, report = { events += it })
            store.commit("invalidated", "translated", 1, 0)
            saved.remove(book)
            val error = runCatching { store.finish(1, 0) }.exceptionOrNull()
            assertTrue(error is kotlinx.coroutines.CancellationException)
            assertEquals(3, events.size)
        } finally {
            scope.cancel()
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
                assertFalse(coordinator.validPreview(preview))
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
    fun `notification pause persists before service execution and while reader admission is held`() = runBlocking {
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
            for (stage in listOf("pending", "pending-timeout", "lazy", "admission", "cancelled")) {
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
                    val held = CompletableDeferred<Unit>()
                    val reader = launch(start = CoroutineStart.UNDISPATCHED) {
                        container.translationAdmissions.reader(book, "identity") { held.await() }
                    }
                    val worker = launch(start = CoroutineStart.LAZY) {
                        coordinator.execute(preview) { _, _ -> error("No provider work expected") }
                    }
                    coordinator.attachCancellation(run) { worker.cancel() }
                    if (stage != "lazy") {
                        worker.start()
                        // Both coroutines use this event loop: yield until execute is waiting on admission.
                        kotlinx.coroutines.yield()
                    }
                    if (stage == "cancelled") worker.cancel() else coordinator.stopActive()
                    worker.join()
                    held.complete(Unit)
                    reader.cancelAndJoin()
                    coordinator.release(run)
                }
                if (stage == "cancelled") {
                    assertEquals("interrupted", saved.getKept(book)?.reason)
                    assertTrue(resumable(saved.getKept(book)?.reason, automatic = true))
                } else {
                    // Foreground resume waits for the application-scoped pause write.
                    coordinator.resumeInterrupted()
                    assertEquals("$stage pause reason", "paused", saved.getKept(book)?.reason)
                    assertFalse(coordinator.resume(book, automatic = true))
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
            coordinator.start(preview)
            val first = checkNotNull(coordinator.takePending())
            coordinator.attachCancellation(first) { }
            // The worker finished and freed the slot; the old service's onDestroy has not run yet.
            coordinator.release(first)
            coordinator.start(preview)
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
        assertFalse(resumable(saved.getKept(book)?.reason, automatic = true))
    }
}
