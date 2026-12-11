package com.chmouel.liseur.insights

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.remote.ServerKind
import java.io.File
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class ReportingTest {
    private val captureSuccess = """{"results":{}}"""
    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    private fun assertOnlyEvent(server: MockWebServer, reports: PostHogUsageReporting, expected: String, capture: Boolean = true) {
        server.enqueue(MockResponse(code = 200, body = captureSuccess))
        if (capture) reports.capture(UsageEvent.BOOK_FINISHED)
        var request: mockwebserver3.RecordedRequest? = null
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (request == null && System.nanoTime() < deadline) {
            reports.flush()
            request = server.takeRequest(250, TimeUnit.MILLISECONDS)
        }
        val batch = JSONObject(checkNotNull(request).body!!.utf8()).getJSONArray("batch")
        assertEquals(1, batch.length())
        assertEquals(expected, batch.getJSONObject(0).getString("event"))
    }

    private fun cycleWhilePaused(reports: PostHogUsageReporting, resume: CountDownLatch) {
        val done = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val worker = Thread {
            try {
                runBlocking { reports.setEnabled(false); reports.setEnabled(true) }
            } catch (error: Throwable) {
                failure.set(error)
            } finally {
                done.countDown()
            }
        }.apply { start() }
        try {
            assertTrue("Reporting toggle blocked", done.await(5, TimeUnit.SECONDS))
            failure.get()?.let { throw it }
        } finally {
            resume.countDown()
            worker.join(10_000)
        }
        assertFalse(worker.isAlive)
    }

    @Test fun queuedEventCannotBeAdmittedAfterOptOut() = runBlocking {
        val server = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0) }
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val first = AtomicBoolean(true)
        val reports = PostHogUsageReporting(context, token = "phc_test", host = server.url("/").toString(),
            beforeAdmission = { if (first.getAndSet(false)) { entered.countDown(); resume.await() } }, loadProviders = false)
        try {
            val old = Thread { reports.capture(UsageEvent.BOOK_OPENED) }.apply { start() }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            cycleWhilePaused(reports, resume)
            old.join(5_000)
            assertFalse(old.isAlive)
            reports.providersReady(emptyMap())
            assertOnlyEvent(server, reports, "book_finished")
        } finally {
            resume.countDown()
            reports.stop()
            server.close()
        }
    }

    @Test fun dequeuedEventCannotBeSentAfterOptOut() = runBlocking {
        val server = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0) }
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val first = AtomicBoolean(true)
        val reports = PostHogUsageReporting(context, token = "phc_test", host = server.url("/").toString(),
            beforeDispatch = { if (first.getAndSet(false)) { entered.countDown(); resume.await() } }, loadProviders = false)
        try {
            reports.capture(UsageEvent.BOOK_OPENED)
            val release = Thread { reports.providersReady(emptyMap()) }.apply { start() }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            cycleWhilePaused(reports, resume)
            release.join(5_000)
            assertFalse(release.isAlive)
            assertOnlyEvent(server, reports, "book_finished")
        } finally {
            resume.countDown()
            reports.stop()
            server.close()
        }
    }

    @Test fun delayedCrashCannotCrossOptOut() = runBlocking {
        val server = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0) }
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val workerFinished = CountDownLatch(1)
        val original = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, _ -> }
        val reports = PostHogUsageReporting(context, token = "phc_test", host = server.url("/").toString(),
            beforeCrashDispatch = { entered.countDown(); resume.await() },
            afterCrashDispatch = { workerFinished.countDown() }, loadProviders = false)
        try {
            reports.providersReady(emptyMap())
            val oldHandler = checkNotNull(Thread.getDefaultUncaughtExceptionHandler())
            val crash = Thread { oldHandler.uncaughtException(Thread.currentThread(), IllegalStateException("private")) }
            crash.start()
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            cycleWhilePaused(reports, resume)
            crash.join(5_000)
            assertFalse(crash.isAlive)
            assertTrue(workerFinished.await(5, TimeUnit.SECONDS))
            assertOnlyEvent(server, reports, "book_finished")
        } finally {
            resume.countDown()
            reports.stop()
            Thread.setDefaultUncaughtExceptionHandler(original)
            server.close()
        }
    }

    @Test fun bufferedEventsReceiveProviderSettings() = runBlocking {
        val server = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0) }
        val reports = PostHogUsageReporting(context, token = "phc_test", host = server.url("/").toString(), loadProviders = false)
        try {
            reports.capture(UsageEvent.TRANSLATION_REQUESTED)
            server.enqueue(MockResponse(code = 200, body = captureSuccess))
            reports.providersReady(mapOf("translation_provider" to "gemini"))
            reports.flush()
            val batch = JSONObject(checkNotNull(server.takeRequest(10, TimeUnit.SECONDS)).body!!.utf8()).getJSONArray("batch")
            assertEquals(1, batch.length())
            assertEquals("gemini", batch.getJSONObject(0).getJSONObject("properties").getString("translation_provider"))
        } finally {
            reports.stop()
            server.close()
        }
    }

    @Test fun optOutClearsUndeliveredBufferedEvents() = runBlocking {
        val server = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0) }
        val reports = PostHogUsageReporting(context, token = "phc_test", host = server.url("/").toString(), loadProviders = false)
        try {
            val foreground = reports.beginForeground()
            repeat(64) { reports.capture(UsageEvent.BOOK_OPENED) }
            reports.setEnabled(false)
            reports.setEnabled(true)
            foreground(mapOf(SERVER_TYPE_PROPERTY to "none"))
            reports.capture(UsageEvent.BOOK_FINISHED)
            reports.providersReady(emptyMap())
            assertOnlyEvent(server, reports, "book_finished", capture = false)
        } finally {
            reports.stop()
            server.close()
        }
    }

    @Test fun startupOverflowIsSentWithoutProviderSettings() = runBlocking {
        val server = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0) }
        val reports = PostHogUsageReporting(context, token = "phc_test", host = server.url("/").toString(), loadProviders = false)
        try {
            server.enqueue(MockResponse(code = 200, body = captureSuccess))
            repeat(65) { reports.capture(UsageEvent.TRANSLATION_REQUESTED) }
            reports.flush()
            val batch = JSONObject(checkNotNull(server.takeRequest(10, TimeUnit.SECONDS)).body!!.utf8()).getJSONArray("batch")
            assertEquals(1, batch.length())
            assertFalse(batch.getJSONObject(0).getJSONObject("properties").has("translation_provider"))
        } finally {
            reports.stop()
            server.close()
        }
    }

    @Test fun providersOnlyExposeFixedCategoriesOnRelevantEvents() {
        assertEquals("gradium", ReportedProviders.provider("openai", "https://eu.api.gradium.ai/api"))
        assertEquals("custom", ReportedProviders.provider("server", "https://private.example/v1"))
        assertEquals("custom", ReportedProviders.provider("server", "https://api.openai.com.evil.example/v1"))
        assertEquals("openai", ReportedProviders.provider("openai", "api.openai.com/v1"))
        assertEquals("gradium", ReportedProviders.provider("server", "eu.api.gradium.ai/api"))
        assertEquals("none", ReportedProviders.provider(null, null))
        val extra = mapOf("translation_provider" to "gemini", "companion_provider" to "https://secret.example")
        val foreground = ReportingPayload.properties("app_foregrounded", "1", extra = extra)!!
        assertEquals("gemini", foreground["translation_provider"])
        assertFalse(foreground.containsKey("companion_provider"))
        val book = ReportingPayload.properties("book_opened", "1", extra = extra)!!
        assertFalse(book.containsKey("translation_provider"))
        val translation = ReportingPayload.properties("translation_requested", "1", extra = extra)!!
        assertEquals("gemini", translation["translation_provider"])
    }

    @Before fun clear() {
        context.noBackupFilesDir.deleteRecursively()
        context.noBackupFilesDir.mkdirs()
    }

    @Test fun newInstallDefaultsOnAndPersistsIdentity() {
        val first = ReportingPreference(context.noBackupFilesDir).read()
        assertTrue(first.enabled)
        assertEquals(first, ReportingPreference(context.noBackupFilesDir).read())
    }

    @Test fun newFossInstallDefaultsOffAndPersistsIdentity() {
        val first = ReportingPreference(context.noBackupFilesDir).read(
            defaultEnabled = false,
            requireFossConsent = true,
        )
        assertFalse(first.enabled)
        assertFalse(first.fossConsent)
        assertTrue("Play still defaults on after an untouched FOSS install",
            ReportingPreference(context.noBackupFilesDir).read().enabled)
        assertEquals(
            first,
            ReportingPreference(context.noBackupFilesDir).read(
                defaultEnabled = false,
                requireFossConsent = true,
            ),
        )
    }

    @Test fun fossRequiresItsOwnConsentAfterAnExistingPlayPreference() = runBlocking {
        val playInstallation = "00000000-0000-0000-0000-000000000001"
        File(context.noBackupFilesDir, "usage-reporting").writeText("true\n$playInstallation")
        val reports = PostHogUsageReporting(
            context,
            token = "",
            defaultEnabled = false,
            requireFossConsent = true,
        )
        try {
            assertFalse(reports.enabled.value)
            assertEquals(
                playInstallation,
                ReportingPreference(context.noBackupFilesDir)
                    .read(defaultEnabled = false, requireFossConsent = true)
                    .installation,
            )

            reports.setEnabled(true)
            assertTrue(reports.enabled.value)
            val optedIn = ReportingPreference(context.noBackupFilesDir)
                .read(defaultEnabled = false, requireFossConsent = true)
            assertTrue(optedIn.enabled)
            assertTrue(optedIn.fossConsent)
        } finally {
            reports.stop()
        }
    }

    @Test fun optOutSurvivesRestartAndDiscardsQueue() = runBlocking {
        val reports = PostHogUsageReporting(context, token = "")
        val original = ReportingPreference(context.noBackupFilesDir).read()
        File(context.noBackupFilesDir, "usage-reporting-queue/pending").apply {
            parentFile!!.mkdirs()
            writeText("private fixture")
        }
        reports.setEnabled(false)
        assertFalse(File(context.noBackupFilesDir, "usage-reporting-queue").exists())
        val restarted = PostHogUsageReporting(context, token = "")
        assertFalse(restarted.enabled.value)
        restarted.capture(UsageEvent.BOOK_OPENED)
        restarted.setEnabled(true)
        assertNotEquals(original.installation, ReportingPreference(context.noBackupFilesDir).read().installation)
    }

    @Test fun captureDoesNotWaitForOptOut() {
        val reports = PostHogUsageReporting(context, token = "phc_test", host = "http://127.0.0.1:9/")
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val stopping = Thread {
            synchronized(reports) {
                held.countDown()
                release.await()
            }
        }.apply { start() }
        try {
            held.await()
            val captured = Thread { reports.capture(UsageEvent.BOOK_OPENED) }.apply { start() }
            captured.join(2_000)
            assertFalse(captured.isAlive)
        } finally {
            release.countDown()
            stopping.join()
            reports.stop()
        }
    }

    @Test fun crashIsSavedWithoutItsMessageBeforeBeingHandedOnOnce() {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        val before = Thread.getDefaultUncaughtExceptionHandler()
        val queue = File(context.noBackupFilesDir, "usage-reporting-queue")
        val handed = mutableListOf<Throwable>()
        var savedWhenHanded = ""
        Thread.setDefaultUncaughtExceptionHandler { _, error ->
            handed += error
            savedWhenHanded = queue.walk().filter { it.isFile }.joinToString { it.readText() }
        }
        val reports = PostHogUsageReporting(context, token = "phc_test", host = server.url("/").toString())
        try {
            reports.setScreen("Library")
            server.enqueue(MockResponse.Builder().headersDelay(10, TimeUnit.SECONDS).body(captureSuccess).build())
            reports.capture(UsageEvent.BOOK_OPENED)
            reports.flush()
            assertNotNull(server.takeRequest(10, TimeUnit.SECONDS))
            val crash = IllegalStateException("private book title")
            Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), crash)
            assertEquals(listOf<Throwable>(crash), handed)
            assertTrue(savedWhenHanded.contains("IllegalStateException"))
            assertTrue(savedWhenHanded.contains("\"screen\":\"Library\""))
            assertTrue(savedWhenHanded.contains("heap_used_mb"))
            assertTrue(savedWhenHanded.contains("heap_max_mb"))
            assertFalse(savedWhenHanded.contains("private book title"))
        } finally {
            reports.stop()
            Thread.setDefaultUncaughtExceptionHandler(before)
            server.close()
        }
    }

    @Test fun corruptPreferenceFailsClosed() {
        File(context.noBackupFilesDir, "usage-reporting").writeText("bad")
        assertFalse(ReportingPreference(context.noBackupFilesDir).read().enabled)
    }

    @Test fun disabledStartupDoesNotInstallCrashHandler() {
        val preference = ReportingPreference(context.noBackupFilesDir)
        preference.write(preference.read().copy(enabled = false))
        val before = Thread.getDefaultUncaughtExceptionHandler()
        PostHogUsageReporting(context, token = "phc_test")
        assertSame(before, Thread.getDefaultUncaughtExceptionHandler())
    }

    @Test fun unknownEventsAreDroppedAndAllowedEventsContainOnlyFixedFields() {
        assertNull(ReportingPayload.properties("private book title", "1"))
        UsageEvent.entries.forEach { event ->
            assertEquals(setOf("app_version", "distribution", "feature", "\$process_person_profile"),
                ReportingPayload.properties(event.wireName, "1")!!.keys)
        }
        assertEquals("foss", ReportingPayload.properties("app_foregrounded", "1", distribution = "foss")!!["distribution"])
        assertFalse(ReportingPayload.properties("app_foregrounded", "1", distribution = "other")!!.containsKey("distribution"))
    }

    @Test fun realClientSendsOnlyFixedFieldsAndForgetsEverythingOnOptOut() = runBlocking {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val host = server.url("/").toString()
            val reports = PostHogUsageReporting(context, token = "phc_test", host = host)
            val first = ReportingPreference(context.noBackupFilesDir).read().installation
            server.enqueue(MockResponse(code = 200, body = captureSuccess))
            reports.capture(UsageEvent.BOOK_OPENED)
            reports.flush()
            val request = checkNotNull(server.takeRequest(10, TimeUnit.SECONDS))
            assertEquals("POST", request.method)
            assertEquals("/i/v1/analytics/events", request.url.encodedPath)
            assertEquals("Bearer phc_test", request.headers["Authorization"])
            val sent = JSONObject(request.body!!.utf8())
            assertFalse(sent.has("api_key"))
            val event = sent.getJSONArray("batch").getJSONObject(0)
            assertEquals("book_opened", event.getString("event"))
            assertEquals(first, event.getString("distinct_id"))
            assertEquals(false, event.getJSONObject("options").get("process_person_profile"))
            assertEquals(setOf("app_version", "distribution", "feature"),
                event.getJSONObject("properties").keys().asSequence().toSet())

            // Unreachable: the event stays queued on disk until reporting is turned off.
            server.enqueue(MockResponse(code = 503))
            reports.capture(UsageEvent.COMPANION_OPENED)
            reports.flush()
            server.takeRequest(10, TimeUnit.SECONDS)
            val queue = File(context.noBackupFilesDir, "usage-reporting-queue")
            val straggler = File(context.cacheDir, "straggler").apply { deleteRecursively() }
            queue.copyRecursively(straggler)
            reports.setEnabled(false)
            assertFalse(queue.exists())
            // A queue write that outlived the opt-out lands after the deletion.
            straggler.copyRecursively(queue)

            reports.setEnabled(true)
            val second = ReportingPreference(context.noBackupFilesDir).read().installation
            assertNotEquals(first, second)
            server.enqueue(MockResponse(code = 200, body = captureSuccess))
            reports.capture(UsageEvent.READ_ALOUD_STARTED)
            reports.flush()
            val resent = JSONObject(server.takeRequest(10, TimeUnit.SECONDS)!!.body!!.utf8()).getJSONArray("batch")
            assertEquals(1, resent.length())
            assertEquals("read_aloud_started", resent.getJSONObject(0).getString("event"))
            assertEquals(second, resent.getJSONObject(0).getString("distinct_id"))
            reports.setEnabled(false)
            reports.capture(UsageEvent.BOOK_OPENED)
            reports.flush()
            assertNull(server.takeRequest(1, TimeUnit.SECONDS))
        } finally {
            server.close()
        }
    }

    @Test fun vocabularyEventsSendOnlyFixedPropertiesAndRespectOptOut() = runBlocking {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        val reports = PostHogUsageReporting(context, token = "phc_test", host = server.url("/").toString())
        val events = listOf(
            UsageEvent.VOCABULARY_OPENED,
            UsageEvent.VOCABULARY_WORD_SAVED,
            UsageEvent.VOCABULARY_REVIEWED,
            UsageEvent.VOCABULARY_REVIEW_UNDONE,
        )
        try {
            repeat(events.size) { server.enqueue(MockResponse(code = 200, body = captureSuccess)) }
            events.forEach(reports::capture)
            val expected = events.map { it.wireName }.toSet()
            val received = mutableSetOf<String>()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (received != expected && System.nanoTime() < deadline) {
                reports.flush()
                val request = server.takeRequest(250, TimeUnit.MILLISECONDS) ?: continue
                val batch = JSONObject(request.body!!.utf8()).getJSONArray("batch")
                for (index in 0 until batch.length()) {
                    val sent = batch.getJSONObject(index)
                    val name = sent.getString("event")
                    assertTrue(name in expected)
                    received += name
                    val properties = sent.getJSONObject("properties")
                    assertEquals("vocabulary", properties.getString("feature"))
                    assertEquals(setOf("app_version", "distribution", "feature"), properties.keys().asSequence().toSet())
                }
            }
            assertEquals(expected, received)
            reports.setEnabled(false)
            events.forEach(reports::capture)
            reports.flush()
            assertNull(server.takeRequest(1, TimeUnit.SECONDS))
        } finally {
            reports.stop()
            server.close()
        }
    }

    @Test fun delayedReportsDoNotCrossAnOptOutEpoch() = runBlocking {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        val reports = PostHogUsageReporting(context, token = "phc_test", host = server.url("/").toString())
        try {
            val before = reports.beginSession()
            reports.setEnabled(false)
            val disabled = reports.beginSession()
            reports.setEnabled(true)
            before(UsageEvent.WHOLE_BOOK_TRANSLATION_COMPLETED)
            disabled(UsageEvent.READING_SESSION_30_PLUS_MIN)
            val current = reports.beginSession()
            server.enqueue(MockResponse(code = 200, body = captureSuccess))
            current(UsageEvent.BOOK_FINISHED)
            var request: mockwebserver3.RecordedRequest? = null
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (request == null && System.nanoTime() < deadline) {
                reports.flush()
                request = server.takeRequest(250, TimeUnit.MILLISECONDS)
            }
            val batch = JSONObject(checkNotNull(request).body!!.utf8()).getJSONArray("batch")
            assertEquals(1, batch.length())
            assertEquals("book_finished", batch.getJSONObject(0).getString("event"))
        } finally {
            reports.stop()
            server.close()
        }
    }

    @Test fun serverTypeIsReportedFromAFixedVocabulary() {
        val foreground = ReportingPayload.properties(
            UsageEvent.APP_FOREGROUNDED.wireName,
            "1",
            extra = mapOf(SERVER_TYPE_PROPERTY to ReportedServerType.KOMGA.wireName),
        )!!
        assertEquals("komga", foreground[SERVER_TYPE_PROPERTY])

        // A value the allowlist does not know, and any key it does not
        // name, stay queued but never reach the wire.
        val refused = ReportingPayload.properties(
            UsageEvent.APP_FOREGROUNDED.wireName,
            "1",
            extra = mapOf(
                SERVER_TYPE_PROPERTY to "https://books.example.com",
                "server_url" to "https://books.example.com",
            ),
        )!!
        assertFalse(refused.containsKey(SERVER_TYPE_PROPERTY))
        assertFalse(refused.containsKey("server_url"))

        // Only the foreground probe carries it.
        val book = ReportingPayload.properties(
            UsageEvent.BOOK_OPENED.wireName,
            "1",
            extra = mapOf(SERVER_TYPE_PROPERTY to ReportedServerType.NONE.wireName),
        )!!
        assertFalse(book.containsKey(SERVER_TYPE_PROPERTY))
    }

    @Test fun everyServerKindHasItsOwnReportedNameAndNoneIsOneToo() {
        assertEquals("none", ReportedServerType.of(null).wireName)
        assertEquals(
            setOf("calibre_web", "komga", "bookorbit", "liseur_sync", "custom", "google_drive", "none"),
            ReportedServerType.wireNames,
        )
        assertEquals(ServerKind.entries.size + 2, ReportedServerType.entries.size)
        assertEquals(
            ServerKind.entries.size,
            ServerKind.entries.map { ReportedServerType.of(it) }.toSet().size,
        )
    }

    @Test fun aFailedAccountReadCostsOnlyTheServerKind() = runBlocking {
        assertEquals(
            mapOf(SERVER_TYPE_PROPERTY to "komga"),
            foregroundProperties { ServerKind.KOMGA },
        )
        assertEquals(
            mapOf(SERVER_TYPE_PROPERTY to "none"),
            foregroundProperties { null },
        )
        assertEquals(
            mapOf(SERVER_TYPE_PROPERTY to "google_drive"),
            foregroundProperties(driveActive = { true }) { null },
        )
        // The event still goes out when the account cannot be read; what
        // it loses is the property, which is the documented meaning of a
        // foreground report without one.
        assertEquals(
            emptyMap<String, String>(),
            foregroundProperties { error("database unavailable") },
        )
    }

    @Test fun aCancelledAccountReadStillCancels() = runBlocking {
        var cancelled: CancellationException? = null
        try {
            foregroundProperties { throw CancellationException("process gone") }
        } catch (cancel: CancellationException) {
            cancelled = cancel
        }
        assertNotNull(cancelled)
    }

    @Test fun probeSendsTheServerKindAndNothingElseItWasHanded() = runBlocking {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        val reports = PostHogUsageReporting(context, token = "phc_test", host = server.url("/").toString())
        try {
            server.enqueue(MockResponse(code = 200, body = captureSuccess))
            reports.capture(
                UsageEvent.APP_FOREGROUNDED,
                mapOf(
                    SERVER_TYPE_PROPERTY to ReportedServerType.LISEUR_SYNC.wireName,
                    "server_url" to "https://private.example",
                    "translation_provider" to "gemini",
                ),
            )
            reports.flush()
            val event = JSONObject(server.takeRequest(10, TimeUnit.SECONDS)!!.body!!.utf8())
                .getJSONArray("batch")
                .getJSONObject(0)
            val properties = event.getJSONObject("properties")
            assertEquals("app_foregrounded", event.getString("event"))
            assertEquals("liseur_sync", properties.getString(SERVER_TYPE_PROPERTY))
            assertEquals("gemini", properties.getString("translation_provider"))
            assertEquals(
                setOf("app_version", "distribution", "feature", SERVER_TYPE_PROPERTY),
                properties.keys().asSequence().toSet() - ReportedProviders.properties,
            )
            assertFalse(properties.toString().contains("private.example"))
        } finally {
            reports.stop()
            server.close()
        }
    }

    @Test fun crashesKeepTypesAndFramesWithoutMessagesOrFreeContext() {
        val failure = IllegalStateException("private book title", IllegalArgumentException("https://secret/token"))
        failure.stackTrace = arrayOf(StackTraceElement("com.chmouel.Reader", "open", "/private/book.epub", 42))
        val raw = ReportingPayload.exception(failure).map { it + mapOf("value" to "secret", "context" to "private") }
        val payload = ReportingPayload.properties(
            "\$exception",
            "1",
            raw,
            CrashContext(screen = "Library", heapUsedMb = 64, heapMaxMb = 256),
        )!!.toString()
        assertTrue(payload.contains("IllegalStateException"))
        assertTrue(payload.contains("com.chmouel.Reader"))
        assertTrue(payload.contains("lineno=42"))
        assertTrue(payload.contains("screen=Library"))
        assertTrue(payload.contains("heap_used_mb=64"))
        assertTrue(payload.contains("heap_max_mb=256"))
        listOf("secret", "private", "book.epub", "context=").forEach { assertFalse(payload.contains(it)) }
        val unsafeScreen = ReportingPayload.properties(
            "\$exception",
            "1",
            raw,
            CrashContext(screen = "BookStats:https://secret/book.epub"),
        )!!
        assertFalse(unsafeScreen.containsKey("screen"))
    }
}
