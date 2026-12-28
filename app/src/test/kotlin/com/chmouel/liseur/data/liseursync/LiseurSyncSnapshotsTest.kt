package com.chmouel.liseur.data.liseursync

import androidx.room.Room
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.calibre.CredentialCipher
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.ReadingSession
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.db.SessionTransmission
import com.chmouel.liseur.data.db.WorkAlias
import com.chmouel.liseur.data.remote.ServerKind
import com.chmouel.liseur.domain.SessionSpan
import com.chmouel.liseur.domain.StatsBook
import com.chmouel.liseur.domain.StatsRange
import com.chmouel.liseur.domain.ComparisonDirection
import com.chmouel.liseur.domain.ComparisonScope
import com.chmouel.liseur.domain.readingStats
import com.chmouel.liseur.domain.unionMinutes
import com.chmouel.liseur.ui.stats.ReadingStatsUiState
import com.chmouel.liseur.ui.stats.ReadingStatsViewModel
import com.chmouel.liseur.ui.stats.StatsAccount
import com.chmouel.liseur.ui.stats.StatsProvenance
import java.net.InetAddress
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class LiseurSyncSnapshotsTest {
    private lateinit var db: LiseurDatabase
    private lateinit var server: MockWebServer
    private lateinit var account: RemoteServer
    private val today = LocalDate.of(2026, 9, 5)
    private val zone = ZoneId.of("Europe/Paris")
    private var earliest = today
    private val requests = CopyOnWriteArrayList<JSONObject>()
    private var changeResponse: (JSONObject) -> Unit = {}
    private var changeCapabilities: (JSONObject) -> Unit = {}
    private var changeToken: (JSONObject) -> Unit = {}
    private var capabilitiesCode = 200
    private var duringRequest: suspend (JSONObject) -> Unit = {}
    private val deviceKey = "this-device"

    @Before
    fun open() = runBlocking {
        CredentialCipher.keyForTesting = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LiseurDatabase::class.java).build()
        server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        account = RemoteServer(
            kind = ServerKind.LISEUR_SYNC, baseUrl = "http://127.0.0.1:${server.port}",
            username = "reader", passwordCipher = null, apiKeyCipher = null, accountId = "device",
            userId = null, koboTokenCipher = null, canDownload = true, addedAt = 1,
            catalogSyncedAt = null, positionSyncedAt = null, syncToken = null,
            liseurTokenCipher = CredentialCipher.encrypt("secret"), liseurAccountId = "account",
        )
        db.remoteServerDao().upsert(account)
        db.workIdentityDao().upsert(
            WorkAlias("book", account.accountKey, "work", confidence = "high", resolvedAt = 1),
        )
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.target == "/v1/token") {
                    return ok(JSONObject(
                        """{"account_id":"account","device_id":"device","session_active_ms":true,"scopes":["sync"]}""",
                    ).also(changeToken))
                }
                if (request.target.endsWith("/capabilities")) {
                    if (capabilitiesCode != 200) return MockResponse(code = capabilitiesCode, body = """{"error":"forbidden"}""")
                    return ok(JSONObject(CAPABILITIES).also(changeCapabilities))
                }
                val body = JSONObject(request.body!!.utf8())
                requests += body
                runBlocking { duringRequest(body) }
                return ok(answer(body).also(changeResponse))
            }
        }
    }

    @After
    fun close() {
        server.close()
        db.close()
        CredentialCipher.keyForTesting = null
    }

    @Test
    fun `snapshot carries original payload and actual device identity`() = runTest {
        val id = sitting()
        val evidence = transmit(id)
        val result = read()!!
        val candidate = requests.single().getJSONArray("candidates").getJSONObject(0)
        assertEquals("device-original", candidate.getString("device_id"))
        assertEquals(JSONObject(evidence.payload).getString("session_id"), candidate.getString("session_id"))
        assertFalse(candidate.has("active_ms"))
        assertEquals(zone, result.zone)
        assertEquals(10.0, result.totals.overlapMinutes, 0.0)
        assertEquals(90.0, result.totals.summary.activeMinutes, 0.0)
        assertEquals(today, result.totals.days.last().date)
        assertEquals(11, result.totals.combinedStreak)
    }

    @Test
    fun `snapshot asks for and accepts one coherent comparison`() = runTest {
        changeCapabilities = { it.put("comparison", true) }
        val result = read()!!
        val requested = requests.single().getJSONObject("comparison")
        assertEquals("2026-09-01", requested.getString("current_from"))
        assertEquals("2026-08-01", requested.getString("previous_from"))
        assertEquals("23:59:59.999", requested.getString("through"))
        assertEquals(60.0, result.totals.comparison!!.currentMinutes, 0.0)
        assertEquals(120.0, result.totals.comparison!!.previousMinutes, 0.0)
    }

    @Test
    fun `old server keeps the local comparison request unchanged`() = runTest {
        val result = read()!!
        assertFalse(requests.single().has("comparison"))
        assertNull(result.totals.comparison)
    }

    @Test
    fun `malformed optional comparison does not discard the headline`() = runTest {
        changeCapabilities = { it.put("comparison", true) }
        changeResponse = { it.getJSONObject("comparison").put("through", "not-a-time") }
        val result = read()
        assertNotNull(result)
        assertNull(result!!.totals.comparison)
        assertEquals(90.0, result.totals.summary.activeMinutes, 0.0)
    }

    @Test
    fun `baseline evidence is included so uploaded reading is not counted twice`() = runTest {
        changeCapabilities = { it.put("comparison", true) }
        val id = sitting(unknown = true)
        val old = db.readingSessionDao().get(id)!!
        db.readingSessionDao().deleteForBook("book")
        val baseline = today.minusMonths(1).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val baselineId = db.readingSessionDao().insert(
            old.copy(id = 0, startedAt = baseline - 600_000, endedAt = baseline, lastCheckpointAt = baseline),
        )
        transmit(baselineId)

        assertNotNull(read())
        assertEquals(1, requests.single().getJSONArray("candidates").length())
    }

    @Test
    fun `baseline evidence changing in flight preserves the headline only`() = runTest {
        changeCapabilities = { it.put("comparison", true) }
        sitting()
        val id = sitting(unknown = true)
        val old = db.readingSessionDao().get(id)!!
        db.readingSessionDao().deleteForBook("book")
        sitting()
        val baseline = today.minusMonths(1).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val baselineId = db.readingSessionDao().insert(
            old.copy(id = 0, startedAt = baseline - 600_000, endedAt = baseline, lastCheckpointAt = baseline),
        )
        duringRequest = { transmit(baselineId) }

        val client = client()
        val context = client.discover()!!
        val result = client.read(
            context, db.readingSessionDao().allOnce(), StatsRange.THIS_MONTH,
            today, DayOfWeek.MONDAY,
        )
        assertNotNull(result)
        assertTrue(client.isCurrent(result!!))
        assertFalse(client.isComparisonCurrent(result))
    }

    @Test
    fun `lost acknowledgement and acknowledgement-only updates retain proof`() = runTest {
        val id = sitting()
        transmit(id)
        duringRequest = { db.readingSessionDao().markUploaded(listOf(id), 55) }
        assertNotNull(read())
    }

    @Test
    fun `alias bookkeeping changes do not invalidate unchanged statistics`() = runTest {
        transmit(sitting())
        duringRequest = {
            val alias = db.workIdentityDao().alias("book", account.accountKey)!!
            db.workIdentityDao().upsert(alias.copy(annotationsReconciledAt = 55, resolvedAt = 99, seeded = true))
        }
        assertNotNull(read())
    }

    @Test
    fun `a brief open without a turn is absent from local active days`() = runTest {
        val end = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        db.readingSessionDao().insert(ReadingSession(
            bookUrl = "book", startedAt = end - 1_380, endedAt = end,
            lastCheckpointAt = end, durationMs = 1_380,
        ))
        assertNotNull(read())
        assertEquals(0, requests.single().getJSONArray("local_active_days").length())
    }

    @Test
    fun `unattempted local reading is not claimed as a server candidate`() = runTest {
        sitting()
        assertNotNull(read())
        assertEquals(0, requests.single().getJSONArray("candidates").length())
        assertEquals(listOf(today.toString()), requests.single().getJSONArray("local_active_days").let {
            (0 until it.length()).map(it::getString)
        })
    }

    @Test
    fun `a sitting of unknown standing is offered so the server can rule on it`() = runTest {
        val id = sitting(unknown = true)
        assertNotNull(read())
        val candidate = requests.single().getJSONArray("candidates").getJSONObject(0)
        // Rebuilt from the row, byte for byte what the upload would have
        // been, so the server recognises its own copy if it has one.
        assertEquals(SessionUploads.sessionIdFor(deviceKey, id), candidate.getString("session_id"))
        assertEquals(
            JSONObject(SessionUploads.toJson(db.readingSessionDao().get(id)!!, deviceKey, "work", null)!!.toString())
                .put("device_id", "device").toString(),
            candidate.toString(),
        )
    }

    @Test
    fun `a sitting of unknown standing is offered even when nothing acknowledged it`() = runTest {
        // An upload whose answer was lost leaves no acknowledgement, and
        // a disconnected account clears the ones that were there, so the
        // absence of one proves nothing and cannot excuse counting it here.
        val id = sitting(unknown = true)
        assertEquals(null, db.readingSessionDao().get(id)!!.uploadedAt)
        assertNotNull(read())
        assertEquals(1, requests.single().getJSONArray("candidates").length())
    }

    @Test
    fun `a sitting of unknown standing of a book with no usable name is counted here`() = runTest {
        // The upload query joins the same usable aliases, so a book
        // without one was never once selected to be sent and the server
        // cannot be holding it. Refusing the whole period over it was
        // the very failure this rule exists to end.
        sitting(unknown = true)
        db.workIdentityDao().forgetPeerAliases(account.accountKey)
        assertNotNull(read())
        assertEquals(0, requests.single().getJSONArray("candidates").length())
    }

    @Test
    fun `a sitting of unknown standing is not offered under a nameless device`() = runTest {
        sitting(unknown = true)
        db.remoteServerDao().upsert(account.copy(accountId = null))
        assertNull(read())
    }

    @Test
    fun `a pre-upgrade sitting sent since the upgrade is offered as it was sent`() = runTest {
        val id = sitting(unknown = true)
        val retained = transmit(id)
        db.readingSessionDao().markUploaded(listOf(id), 42)
        assertNotNull(read())
        val candidates = requests.single().getJSONArray("candidates")
        assertEquals(1, candidates.length())
        // The retained bytes win over a rebuild: they are what the
        // server was actually told.
        assertEquals("device-original", candidates.getJSONObject(0).getString("device_id"))
        assertEquals(
            JSONObject(retained.payload).put("device_id", "device-original").toString(),
            candidates.getJSONObject(0).toString(),
        )
    }

    @Test
    fun `out-of-window legacy sessions contribute active days and are proved over all time`() = runTest {
        val id = sitting(unknown = true)
        val old = db.readingSessionDao().get(id)!!
        db.readingSessionDao().deleteForBook("book")
        val earlier = today.minusMonths(1).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        db.readingSessionDao().insert(old.copy(
            id = 0, startedAt = earlier - 600_000, endedAt = earlier, lastCheckpointAt = earlier,
        ))
        transmit(sitting())
        assertNotNull(read())
        assertEquals(1, requests.single().getJSONArray("candidates").length())
        assertEquals(2, requests.single().getJSONArray("local_active_days").length())
        // Over all time the older sitting is in the window too, and its
        // standing is unknown, so it is offered rather than assumed.
        requests.clear()
        assertNotNull(read(StatsRange.ALL_TIME))
        assertEquals(2, requests.first().getJSONArray("candidates").length())
    }

    @Test
    fun `uploading an out-of-window sitting during the request cannot affect its totals`() = runTest {
        val earlier = today.minusMonths(1).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val oldId = db.readingSessionDao().insert(ReadingSession(
            bookUrl = "book", startedAt = earlier - 600_000, endedAt = earlier, lastCheckpointAt = earlier,
            durationMs = 600_000, startProgression = 0.1, endProgression = 0.2,
        ))
        sitting()
        duringRequest = { transmit(oldId) }
        assertNotNull(read())
        assertEquals(0, requests.single().getJSONArray("candidates").length())
    }

    @Test
    fun `first transmission during response invalidates the captured input`() = runTest {
        val id = sitting()
        duringRequest = { transmit(id) }
        assertNull(read())
    }

    @Test
    fun `local membership alias and credential changes reject an in-flight answer`() = runTest {
        sitting()
        duringRequest = { sitting() }
        assertNull(read())
        duringRequest = {
            db.workIdentityDao().upsert(
                WorkAlias("book", account.accountKey, "different", confidence = "high", resolvedAt = 2),
            )
        }
        assertNull(read())
        duringRequest = { db.remoteServerDao().upsert(account.copy(liseurTokenCipher = CredentialCipher.encrypt("new"))) }
        assertNull(read())
    }

    @Test
    fun `wrong identity zone date coverage and incomplete proof are all refused`() = runTest {
        val mutations: List<(JSONObject) -> Unit> = listOf(
            { it.put("account_id", "other") },
            { it.put("timezone", "UTC") },
            { it.put("snapshot_id", "stale") },
            { it.put("today", today.minusDays(1).toString()) },
            { it.put("attribution_version", 1) },
            { it.put("version", 2) },
            { it.put("complete", false) },
            { it.remove("calendar_from") },
            { it.put("calendar_to", today.minusDays(1).toString()) },
            { it.put("to", today.minusDays(1).toString()) },
            { it.put("stats_revision", 7) },
            { it.getJSONObject("summary").put("total_active_minutes", "NaN") },
            { it.getJSONObject("summary").put("sessions", 2_147_483_648L) },
            { it.getJSONObject("overlap").put("total_active_minutes", 100.0) },
        )
        for (mutation in mutations) {
            changeResponse = mutation
            assertNull(read())
        }
    }

    @Test
    fun `total work and day overlap accept only sub-millisecond summation excess`() = runTest {
        transmit(sitting())
        for (field in listOf("total", "work", "day")) {
            for (amount in listOf(0.1 + 0.2, 0.3 + 0.75 / 60_000)) {
                changeResponse = { overlapRounding(it, field, amount) }
                val result = read()
                assertNotNull("$field: $amount", result)
                val totals = result!!.totals
                assertEquals(0.3, totals.overlapMinutes, 0.0)
                assertEquals(0.3, totals.overlapBooks.getValue("work").first, 0.0)
                assertEquals(0.3, totals.overlapDays.getValue(today), 0.0)
            }
        }
    }

    @Test
    fun `meaningful overlap excess is refused rather than clamped`() = runTest {
        transmit(sitting())
        for (field in listOf("total", "work", "day", "all")) {
            changeResponse = { overlapRounding(it, field, 0.3 + 1.25 / 60_000) }
            assertNull(field, read())
        }
    }

    private fun overlapRounding(response: JSONObject, field: String, amount: Double) {
        response.getJSONObject("summary").put("total_active_minutes", 0.3)
        response.getJSONArray("works").getJSONObject(0).put("total_active_minutes", 0.3)
        response.getJSONArray("days").getJSONObject(0).put("minutes", 0.3)
        val overlap = response.getJSONObject("overlap")
        overlap.put("total_active_minutes", if (field == "total" || field == "all") amount else 0.3)
        overlap.getJSONArray("works").getJSONObject(0)
            .put("total_active_minutes", if (field == "work" || field == "all") amount else 0.3)
        overlap.getJSONArray("days").getJSONObject(0)
            .put("minutes", if (field == "day" || field == "all") amount else 0.3)
    }

    @Test
    fun `unsupported all-time capability and oversized candidate sets fall back without truncation`() = runTest {
        changeCapabilities = { it.put("all_time", false) }
        assertNull(read(StatsRange.ALL_TIME))
        assertTrue(requests.isEmpty())
        transmit(sitting())
        transmit(sitting())
        changeCapabilities = { it.put("max_candidates", 1) }
        assertNull(read())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `annual proof refuses candidate and body limits while a week still fits`() = runTest {
        val todaySession = sitting()
        transmit(todaySession)
        repeat(4) { index ->
            val end = today.minusDays(90L + index).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
            val id = db.readingSessionDao().insert(
                ReadingSession(
                    bookUrl = "book",
                    startedAt = end - 600_000,
                    endedAt = end,
                    lastCheckpointAt = end,
                    durationMs = 1_800_000,
                    startProgression = 0.1,
                    endProgression = 0.2,
                    idleMs = 0,
                ),
            )
            transmit(id, deviceId = "archive-device-${"x".repeat(100)}-$index")
        }

        changeCapabilities = { it.put("max_candidates", 2) }
        assertNull(read(StatsRange.THIS_YEAR))
        assertTrue(requests.isEmpty())
        assertNotNull(read(StatsRange.THIS_WEEK))
        requests.clear()

        changeCapabilities = { it.put("max_candidates", 10) }
        assertNotNull(read(StatsRange.THIS_YEAR))
        val yearBytes = requests.single().toString().toByteArray(Charsets.UTF_8).size
        requests.clear()
        assertNotNull(read(StatsRange.THIS_WEEK))
        val weekBytes = requests.single().toString().toByteArray(Charsets.UTF_8).size
        assertTrue(yearBytes > weekBytes)
        requests.clear()

        val limit = (yearBytes + weekBytes) / 2
        changeCapabilities = { it.put("max_body_bytes", limit) }
        assertNull(read(StatsRange.THIS_YEAR))
        assertTrue(requests.isEmpty())
        assertNotNull(read(StatsRange.THIS_WEEK))
        assertEquals(1, requests.size)
    }

    @Test
    fun `final version-one capability contract supports all-time without optional refinements`() = runTest {
        changeCapabilities = {
            it.remove("all_time")
            it.remove("account_id")
            it.remove("max_body_bytes")
            it.remove("max_local_active_days")
        }
        val context = client().discover()!!
        assertTrue(context.capabilities.activeMs)
        assertTrue(context.capabilities.allTime)
        assertEquals(1_048_576, context.capabilities.maxBodyBytes)
        assertEquals(25_000, context.capabilities.maxLocalActiveDays)
        assertNotNull(read(StatsRange.ALL_TIME))
        assertEquals(1, requests.size)
        changeResponse = { it.put("account_id", "unrelated") }
        assertNull(read(StatsRange.ALL_TIME))
    }

    @Test
    fun `no authenticated account identity means local fallback rather than accepting any account echo`() = runTest {
        changeCapabilities = { it.remove("account_id") }
        db.remoteServerDao().upsert(account.copy(liseurAccountId = null))
        assertNull(read())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `advertised active-day and full-body limits reject complete proof rather than truncating`() = runTest {
        val id = sitting()
        val original = db.readingSessionDao().get(id)!!
        db.readingSessionDao().insert(original.copy(
            id = 0, startedAt = original.startedAt - 86_400_000,
            endedAt = original.endedAt!! - 86_400_000, lastCheckpointAt = original.lastCheckpointAt - 86_400_000,
        ))
        changeCapabilities = { it.put("max_local_active_days", 1) }
        assertNull(read())
        assertTrue(requests.isEmpty())
        changeCapabilities = { it.put("max_body_bytes", 64) }
        assertNull(read())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `body limit counts actual UTF-8 bytes including original device identity`() = runTest {
        transmit(sitting(), deviceId = "\u00e9".repeat(16))
        assertNotNull(read())
        val body = requests.single().toString()
        val bytes = body.toByteArray(Charsets.UTF_8).size
        assertTrue(bytes > body.length)
        changeCapabilities = { it.put("max_body_bytes", (bytes + body.length) / 2) }
        requests.clear()
        assertNull(read())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `sync-only tokens negotiate measured duration without requesting insights`() = runTest {
        capabilitiesCode = 403
        assertTrue(client().supportsMeasuredSessions())
        assertEquals(1, server.requestCount)
        assertEquals("/v1/token", server.takeRequest().target)
        assertFalse(db.remoteServerDao().get()!!.canReadInsights)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `token duration negotiation requires explicit support and the same identity`() = runTest {
        changeToken = { it.remove("session_active_ms") }
        assertFalse(client().supportsMeasuredSessions())
        changeToken = { it.put("account_id", "other") }
        assertFalse(client().supportsMeasuredSessions())
        changeToken = { it.put("device_id", "other-device") }
        assertFalse(client().supportsMeasuredSessions())
    }

    @Test
    fun `forbidden capabilities correct the insights permission without blocking sync-only duration support`() = runTest {
        db.remoteServerDao().upsert(account.copy(canReadInsights = true))
        capabilitiesCode = 403
        assertNull(client().discover())
        assertFalse(db.remoteServerDao().get()!!.canReadInsights)
        assertTrue(client().supportsMeasuredSessions())
        assertFalse(db.remoteServerDao().get()!!.canReadInsights)
    }

    @Test
    fun `discovery account must match stored identity but can identify a legacy account without rekeying`() = runTest {
        changeCapabilities = { it.put("account_id", "someone-else") }
        assertNull(client().discover())
        changeCapabilities = { it.put("account_id", "account") }
        db.remoteServerDao().upsert(account.copy(liseurAccountId = null))
        val oldKey = db.remoteServerDao().get()!!.accountKey
        assertNotNull(read())
        assertEquals(oldKey, db.remoteServerDao().get()!!.accountKey)
        assertNull(db.remoteServerDao().get()!!.liseurAccountId)
    }

    @Test
    fun `all-time history before 2024 is dense and fetched in bounded nonoverlapping chunks`() = runTest {
        earliest = LocalDate.of(1990, 1, 1)
        val result = read(StatsRange.ALL_TIME)!!
        assertEquals(earliest, result.totals.days.first().date)
        assertEquals(today, result.totals.days.last().date)
        assertEquals(today.toEpochDay() - earliest.toEpochDay() + 1, result.totals.days.size.toLong())
        assertEquals(90.0, result.totals.days.sumOf { it.activeMinutes }, 0.0)
        val spans = requests.map {
            LocalDate.parse(it.getString("calendar_from")) to LocalDate.parse(it.getString("calendar_to"))
        }.sortedBy { it.first }
        assertTrue(spans.size > 2)
        spans.forEach { assertTrue(it.second.toEpochDay() - it.first.toEpochDay() < 4_000) }
        spans.zipWithNext().forEach { (a, b) -> assertEquals(a.second.plusDays(1), b.first) }
        assertEquals(1, requests.map { it.getString("snapshot_id") }.distinct().size)
    }

    @Test
    fun `annual history is fetched in bounded calendar pages`() = runTest {
        earliest = LocalDate.of(2026, 1, 1)
        changeCapabilities = { it.put("max_calendar_days", 30) }

        val result = read(StatsRange.THIS_YEAR)

        assertNotNull(result)
        val spans = requests.map {
            LocalDate.parse(it.getString("calendar_from")) to LocalDate.parse(it.getString("calendar_to"))
        }.sortedBy { it.first }
        assertTrue(spans.size > 2)
        spans.forEach { (start, end) -> assertTrue(end.toEpochDay() - start.toEpochDay() < 30) }
        spans.zipWithNext().forEach { (a, b) -> assertEquals(a.second.plusDays(1), b.first) }
        assertEquals(1, requests.map { it.getString("snapshot_id") }.distinct().size)
    }

    @Test
    fun `a failed later annual calendar page does not replace cached proof`() = runTest {
        earliest = LocalDate.of(2026, 1, 1)
        changeCapabilities = { it.put("max_calendar_days", 30) }
        val cached = com.chmouel.liseur.data.db.RemoteStatsDay(
            account.accountKey, "2026-01-01", zone.id, 17 * 60_000L, refreshedAt = 1234,
        )
        db.remoteStatsDao().upsertDays(listOf(cached))
        changeResponse = { response ->
            val request = requests.last()
            if (request.optString("from") == "2026-01-01") {
                if (LocalDate.parse(request.getString("calendar_from")) < today.minusDays(29)) {
                    response.remove("calendar_to")
                }
            } else {
                response.put("first_activity_day", today.toString())
            }
        }
        val refresh = RemoteStatsRefresh(
            client(), db.readingSessionDao(), RemoteStatsCache(db.remoteStatsDao(), db.remoteServerDao()),
            now = { today.atStartOfDay(it) },
        )

        refresh.refresh(DayOfWeek.MONDAY)
        assertEquals(listOf(cached), db.remoteStatsDao().days(account.accountKey, zone.id)
            .filter { it.date == cached.date })
    }

    @Test
    fun `a changed revision or missing chunk discards the whole calendar`() = runTest {
        earliest = LocalDate.of(1990, 1, 1)
        changeResponse = { if (requests.size > 1) it.put("stats_revision", "8") }
        assertNull(read(StatsRange.ALL_TIME))
        requests.clear()
        changeResponse = { if (requests.size > 1) it.remove("calendar_to") }
        assertNull(read(StatsRange.ALL_TIME))
    }

    @Test
    fun `duplicate or out-of-window sparse days are not accepted as complete coverage`() = runTest {
        changeResponse = { it.getJSONArray("days").put(it.getJSONArray("days").getJSONObject(0)) }
        assertNull(read())
        changeResponse = {
            it.getJSONArray("days").getJSONObject(0).put("date", today.plusDays(1).toString())
        }
        assertNull(read())
    }

    @Test
    fun `malformed capabilities cannot enable a snapshot`() = runTest {
        changeCapabilities = { it.put("timezone", "not/a-zone") }
        assertNull(client().discover())
        changeCapabilities = { it.put("version", 0) }
        assertNull(client().discover())
    }

    @Test
    fun `device zone and account zone split day buckets at midnight`() {
        val end = today.atTime(0, 30).atZone(zone).toInstant().toEpochMilli()
        val span = listOf(SessionSpan("book", end, 600_000, end))
        val books = mapOf("book" to StatsBook("book", "Book", null, 0.2, false))
        val deviceStats = readingStats(span, books, zone, today, StatsRange.THIS_MONTH)
        val accountStats = readingStats(span, books, ZoneId.of("UTC"), today, StatsRange.THIS_MONTH)
        assertEquals(600_000L, deviceStats.recent.last().totalMs)
        assertEquals(600_000L, accountStats.recent.single { it.date == today.minusDays(1) }.totalMs)
        assertEquals(0L, accountStats.recent.last().totalMs)
    }

    @Test
    fun `open session counts locally but is excluded from snapshot candidates`() = runBlocking {
        val checkpoint = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        db.readingSessionDao().insert(
            ReadingSession(
                bookUrl = "book",
                startedAt = checkpoint - 600_000,
                endedAt = null,
                lastCheckpointAt = checkpoint,
                durationMs = 1_800_000,
                startProgression = 0.1,
                endProgression = 0.2,
            ),
        )
        val closed = sitting()
        transmit(closed)
        read()
        assertEquals(1, requests.single().getJSONArray("candidates").length())
        val local = readingStats(
            db.readingSessionDao().allOnce().map {
                SessionSpan(
                    bookUrl = it.bookUrl,
                    startedAt = it.startedAt,
                    durationMs = it.durationMs,
                    lastReadAt = it.endedAt ?: it.lastCheckpointAt,
                    uploaded = it.uploadedAt != null,
                    startProgression = it.startProgression,
                    endProgression = it.endProgression,
                )
            },
            mapOf("book" to StatsBook("book", "Book", null, 0.2, false)),
            zone, today, StatsRange.THIS_MONTH,
        )
        assertTrue(local.totalMs >= 1_800_000L + 30 * 60_000L)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `view model publishes the full account-zone union with phone-zone comparisons`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val models = ViewModelStore()
        try {
            val id = sitting()
            val previous = today.minusMonths(1).minusDays(1).atTime(12, 0).atZone(ZoneId.of("UTC"))
                .toInstant().toEpochMilli()
            db.readingSessionDao().insert(ReadingSession(
                bookUrl = "book", startedAt = previous - 600_000, endedAt = previous,
                lastCheckpointAt = previous, durationMs = 600_000,
            ))
            val instant = today.atTime(0, 30).atZone(zone).toInstant()
            val model = ReadingStatsViewModel(
                db.readingSessionDao(), db.bookDao(), db.readingProgressDao(),
                initialRange = StatsRange.THIS_MONTH,
                zone = { ZoneId.of("UTC") }, now = { instant.atZone(it) },
                snapshotSource = client(),
                accounts = db.remoteServerDao().observe().map(StatsAccount::from),
            )
            models.put("snapshot", model)
            model.refreshServerInsights()
            val ready = model.state.first {
                it is ReadingStatsUiState.Ready && it.provenance == StatsProvenance.ALL_DEVICES
            } as ReadingStatsUiState.Ready
            assertEquals(today, ready.today)
            assertEquals(120 * 60_000L, ready.headline.totalMs)
            assertEquals(120 * 60_000L, ready.stats.books.single().totalMs)
            assertEquals(120 * 60_000L, ready.stats.recent.last().totalMs)
            // The month began midweek; the weekly goal still counts what
            // the other devices read this week, not this device alone.
            assertEquals(120 * 60_000L, ready.weekReadingMs)
            // The server offers no comparison, and one made from this
            // device alone is not put beside all devices' figures.
            assertNull(ready.headline.comparison)
            transmit(id)
            db.readingSessionDao().markUploaded(listOf(id), 99)
            db.bookDao().upsert(Book(
                url = "book", title = "Retitled", author = null, coverPath = null,
                source = null, addedAt = 1, lastOpenedAt = null,
            ))
            val afterUpload = model.state.first {
                it is ReadingStatsUiState.Ready && it.stats.books.singleOrNull()?.title == "Retitled"
            } as ReadingStatsUiState.Ready
            assertEquals(ready.headline, afterUpload.headline)
            assertEquals(ready.snapshotId, afterUpload.snapshotId)
            assertEquals(StatsProvenance.ALL_DEVICES, afterUpload.provenance)
            // A sitting recorded after the answer leaves it whole until the
            // next refresh asks again with that sitting among the candidates.
            sitting()
            model.refreshServerInsights()
            val refreshed = model.state.first {
                it is ReadingStatsUiState.Ready && it.snapshotId != ready.snapshotId
            } as ReadingStatsUiState.Ready
            assertEquals(StatsProvenance.ALL_DEVICES, refreshed.provenance)
        } finally {
            models.clear()
            Dispatchers.resetMain()
        }
    }

    /** September began on a Tuesday; Monday's reading on another device still counts this week. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the weekly goal counts other devices' reading before the month began`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val models = ViewModelStore()
        val monday = LocalDate.of(2026, 8, 31)
        changeResponse = { response ->
            if (response.optString("from") == monday.toString()) {
                response.put("summary", JSONObject("""{"total_active_minutes":150,"sessions":5,"streak_days":10}"""))
                response.getJSONArray("works").getJSONObject(0)
                    .put("total_active_minutes", 150).put("sessions", 5)
                response.getJSONArray("days").put(day(monday, 60, 1))
            }
        }
        try {
            sitting()
            val instant = today.atTime(12, 30).atZone(zone).toInstant()
            val model = ReadingStatsViewModel(
                db.readingSessionDao(), db.bookDao(), db.readingProgressDao(),
                initialRange = StatsRange.THIS_MONTH,
                zone = { zone }, now = { instant.atZone(it) }, initialWeekStart = DayOfWeek.MONDAY,
                snapshotSource = client(),
                accounts = db.remoteServerDao().observe().map(StatsAccount::from),
            )
            models.put("snapshot", model)
            model.refreshServerInsights()
            val ready = model.state.first {
                it is ReadingStatsUiState.Ready && it.provenance == StatsProvenance.ALL_DEVICES
            } as ReadingStatsUiState.Ready
            assertEquals(120 * 60_000L, ready.headline.totalMs)
            assertEquals(180 * 60_000L, ready.weekReadingMs)
            assertTrue(requests.any { it.optString("from") == monday.toString() })
        } finally {
            models.clear()
            Dispatchers.resetMain()
        }
    }

    /** Without the week's own answer, Monday's reading elsewhere is unknown, so no goal figure is shown. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a refused week answer leaves the weekly goal out rather than counting part of it`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val models = ViewModelStore()
        changeResponse = { response ->
            if (response.optString("from") == "2026-08-31") response.put("complete", false)
        }
        try {
            sitting()
            val instant = today.atTime(12, 30).atZone(zone).toInstant()
            val model = ReadingStatsViewModel(
                db.readingSessionDao(), db.bookDao(), db.readingProgressDao(),
                initialRange = StatsRange.THIS_MONTH,
                zone = { zone }, now = { instant.atZone(it) }, initialWeekStart = DayOfWeek.MONDAY,
                snapshotSource = client(),
                accounts = db.remoteServerDao().observe().map(StatsAccount::from),
            )
            models.put("snapshot", model)
            model.refreshServerInsights()
            val ready = model.state.first {
                it is ReadingStatsUiState.Ready && it.provenance == StatsProvenance.ALL_DEVICES
            } as ReadingStatsUiState.Ready
            assertEquals(120 * 60_000L, ready.headline.totalMs)
            assertNull(ready.weekReadingMs)
        } finally {
            models.clear()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a week from a different server revision is omitted`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val models = ViewModelStore()
        changeResponse = { response ->
            // Another revision number, not another format: a value the
            // parser refuses would leave the comparison untested.
            if (response.optString("from") == "2026-08-31") response.put("stats_revision", "8")
        }
        try {
            sitting()
            val instant = today.atTime(12, 30).atZone(zone).toInstant()
            val model = ReadingStatsViewModel(
                db.readingSessionDao(), db.bookDao(), db.readingProgressDao(),
                initialRange = StatsRange.THIS_MONTH,
                zone = { zone }, now = { instant.atZone(it) }, initialWeekStart = DayOfWeek.MONDAY,
                snapshotSource = client(),
                accounts = db.remoteServerDao().observe().map(StatsAccount::from),
            )
            models.put("snapshot", model)
            model.refreshServerInsights()
            val ready = model.state.first {
                it is ReadingStatsUiState.Ready && it.provenance == StatsProvenance.ALL_DEVICES
            } as ReadingStatsUiState.Ready
            assertEquals(120 * 60_000L, ready.headline.totalMs)
            assertNull(ready.weekReadingMs)
        } finally {
            models.clear()
            Dispatchers.resetMain()
        }
    }

    /**
     * Read here today, not yet uploaded, and begun weeks ago on the
     * server's record: the server has no row for it this month, and the
     * start must still be the server's day. A day that could not be one
     * of reading leaves the local start alone rather than failing the
     * screen.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a book begun before the window keeps the server's start`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        sitting()
        val begun = today.minusDays(40)
        val cases = mapOf(
            begun.toString() to begun,
            "-999999999-01-01" to today,
            today.plusDays(1).toString() to today,
            "13/10/2026" to today,
        )
        try {
            for ((sent, shown) in cases) assertEquals(sent, shown, startShownWhenServerSays(sent))
        } finally {
            Dispatchers.resetMain()
        }
    }

    private suspend fun startShownWhenServerSays(day: String): LocalDate {
        val models = ViewModelStore()
        try {
            changeResponse = {
                it.put("summary", JSONObject("""{"total_active_minutes":0,"sessions":0,"streak_days":0}"""))
                it.put("works", JSONArray())
                it.put("days", JSONArray())
                it.put("first_read_days", JSONObject().put("work", day))
            }

            val model = ReadingStatsViewModel(
                db.readingSessionDao(), db.bookDao(), db.readingProgressDao(),
                initialRange = StatsRange.THIS_MONTH, zone = { zone },
                now = { today.atTime(13, 0).atZone(it) }, initialWeekStart = DayOfWeek.MONDAY,
                snapshotSource = client(),
                accounts = db.remoteServerDao().observe().map(StatsAccount::from),
            )
            models.put("owned", model)
            model.refreshServerInsights()
            val ready = model.state.first {
                it is ReadingStatsUiState.Ready && it.provenance == StatsProvenance.ALL_DEVICES
            } as ReadingStatsUiState.Ready
            val book = ready.stats.books.single()
            return Instant.ofEpochMilli(book.firstReadAt!!).atZone(zone).toLocalDate()
        } finally {
            models.clear()
        }
    }

    /**
     * With liseur-sync able to answer, this device's own figures are
     * never shown: they are smaller, and on screen they would read as the
     * whole story. Unreachable is an error with a retry, and a refresh
     * that fails later keeps the answer already shown.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `server mode shows the server or an error and never this device`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val models = ViewModelStore()
        try {
            sitting()
            db.remoteServerDao().upsert(account.copy(canReadInsights = true))
            capabilitiesCode = 500
            val model = ReadingStatsViewModel(
                db.readingSessionDao(), db.bookDao(), db.readingProgressDao(),
                initialRange = StatsRange.THIS_MONTH, zone = { zone },
                now = { today.atTime(13, 0).atZone(it) }, initialWeekStart = DayOfWeek.MONDAY,
                snapshotSource = client(),
                accounts = db.remoteServerDao().observe().map(StatsAccount::from),
            )
            models.put("server", model)
            val seen = CopyOnWriteArrayList<ReadingStatsUiState>()
            backgroundScope.launch { model.state.toList(seen) }

            model.refreshServerInsights()
            model.state.first { it is ReadingStatsUiState.Unavailable }

            capabilitiesCode = 200
            model.refreshServerInsights()
            val ready = model.state.first { it is ReadingStatsUiState.Ready } as ReadingStatsUiState.Ready
            assertEquals(StatsProvenance.ALL_DEVICES, ready.provenance)

            capabilitiesCode = 500
            val asked = server.requestCount
            model.refreshServerInsights()
            withContext(Dispatchers.Default) {
                while (server.requestCount == asked) delay(10)
                delay(200)
            }
            assertEquals(ready, model.state.value)

            model.selectRange(StatsRange.THIS_WEEK)
            model.state.first { it == ReadingStatsUiState.Unavailable(StatsRange.THIS_WEEK) }

            assertTrue(seen.none { it is ReadingStatsUiState.Ready && it.provenance == StatsProvenance.THIS_DEVICE })

            // Refused the scope: this device's figures, not the answer
            // already on screen for this range.
            capabilitiesCode = 200
            model.refreshServerInsights()
            val shown = model.state.first { it is ReadingStatsUiState.Ready } as ReadingStatsUiState.Ready
            assertEquals(StatsProvenance.ALL_DEVICES, shown.provenance)
            val estimate = model.serverEstimateFor("book")
            backgroundScope.launch { estimate.collect {} }
            estimate.first { it != null }
            capabilitiesCode = 403
            model.refreshServerInsights()
            val local = model.state.first {
                it is ReadingStatsUiState.Ready && it.provenance == StatsProvenance.THIS_DEVICE
            } as ReadingStatsUiState.Ready
            assertNull(local.snapshotId)
            estimate.first { it == null }
        } finally {
            models.clear()
            Dispatchers.resetMain()
        }
    }

    /** An upload landing while the server answers is asked about again, not shown as an error. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a reply the reading moved under is asked for again`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val models = ViewModelStore()
        try {
            val id = sitting()
            db.remoteServerDao().upsert(account.copy(canReadInsights = true))
            var moved = false
            duringRequest = { if (!moved) { moved = true; transmit(id) } }
            val model = ReadingStatsViewModel(
                db.readingSessionDao(), db.bookDao(), db.readingProgressDao(),
                initialRange = StatsRange.THIS_MONTH, zone = { zone },
                now = { today.atTime(13, 0).atZone(it) }, initialWeekStart = DayOfWeek.MONDAY,
                snapshotSource = client(),
                accounts = db.remoteServerDao().observe().map(StatsAccount::from),
            )
            models.put("moved", model)
            model.refreshServerInsights()
            val ready = model.state.first {
                it is ReadingStatsUiState.Ready || it is ReadingStatsUiState.Unavailable
            }
            assertEquals(StatsProvenance.ALL_DEVICES, (ready as ReadingStatsUiState.Ready).provenance)
            // Twice for the month; the week before it is asked for once.
            assertEquals(2, requests.count { it.optString("from") == "2026-09-01" })
        } finally {
            models.clear()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a sitting the server already holds is not counted twice in the union`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val models = ViewModelStore()
        try {
            // Thirty minutes here, of unknown standing; ninety on the
            // server, which the server says already includes this one.
            sitting(unknown = true)
            changeResponse = {
                it.put("overlap", JSONObject().apply {
                    put("total_active_minutes", 30)
                    put("sessions", 1)
                    put("works", JSONArray().put(
                        JSONObject("""{"work_id":"work","total_active_minutes":30,"sessions":1}"""),
                    ))
                    put("days", JSONArray().put(day(today, 30, 1)))
                })
            }

            val model = ReadingStatsViewModel(
                db.readingSessionDao(), db.bookDao(), db.readingProgressDao(),
                initialRange = StatsRange.THIS_MONTH, zone = { zone },
                now = { today.atTime(1, 0).atZone(it) }, initialWeekStart = DayOfWeek.MONDAY,
                snapshotSource = client(),
                accounts = db.remoteServerDao().observe().map(StatsAccount::from),
            )
            models.put("owned", model)
            model.refreshServerInsights()
            val ready = model.state.first {
                it is ReadingStatsUiState.Ready && it.provenance == StatsProvenance.ALL_DEVICES
            } as ReadingStatsUiState.Ready
            assertEquals(90 * 60_000L, ready.headline.totalMs)
            assertEquals(90 * 60_000L, ready.stats.books.single().totalMs)
            assertEquals(90 * 60_000L, ready.stats.recent.sumOf { it.totalMs })
        } finally {
            models.clear()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `comparison counts every device and subtracts local overlap`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val models = ViewModelStore()
        try {
            changeCapabilities = { it.put("comparison", true) }
            val id = sitting(unknown = true)
            transmit(id)
            val model = ReadingStatsViewModel(
                db.readingSessionDao(), db.bookDao(), db.readingProgressDao(),
                initialRange = StatsRange.THIS_MONTH, zone = { zone },
                now = { today.atTime(13, 0).atZone(it) }, initialWeekStart = DayOfWeek.MONDAY,
                snapshotSource = client(),
                accounts = db.remoteServerDao().observe().map(StatsAccount::from),
            )
            models.put("comparison", model)
            model.refreshServerInsights()
            val ready = model.state.first {
                it is ReadingStatsUiState.Ready && it.provenance == StatsProvenance.ALL_DEVICES
            } as ReadingStatsUiState.Ready
            assertEquals(ComparisonScope.ALL_DEVICES, ready.headline.comparison!!.scope)
            assertEquals(ComparisonDirection.LESS, ready.headline.comparison!!.direction)
            assertEquals(50, ready.headline.comparison!!.percent)
        } finally {
            models.clear()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a week on screen also saves month and year for the widgets`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val models = ViewModelStore()
        try {
            changeCapabilities = { it.put("comparison", true) }
            sitting()
            val cache = RemoteStatsCache(db.remoteStatsDao(), db.remoteServerDao())
            val model = ReadingStatsViewModel(
                db.readingSessionDao(), db.bookDao(), db.readingProgressDao(),
                initialRange = StatsRange.THIS_WEEK, zone = { zone },
                now = { today.atTime(13, 0).atZone(it) }, initialWeekStart = DayOfWeek.MONDAY,
                snapshotSource = client(),
                accounts = db.remoteServerDao().observe().map(StatsAccount::from),
                remoteStats = RemoteStatsRefresh(client(), db.readingSessionDao(), cache, now = { today.atTime(13, 0).atZone(it) }),
            )
            models.put("widgets", model)
            model.refreshServerInsights()
            // Wait for the complete year, not just the first saved window.
            withContext(Dispatchers.IO) {
                repeat(250) {
                    if (db.remoteStatsDao().days(account.accountKey, zone.id).firstOrNull()?.date == today.withDayOfYear(1).toString()) {
                        return@withContext
                    }
                    Thread.sleep(20)
                }
            }
            val windows = db.remoteStatsDao().windows(account.accountKey, zone.id)
            assertEquals(setOf("7d", "this_month"), windows.map { it.rangeId }.toSet())
            assertEquals(
                today.withDayOfMonth(1).toString(),
                windows.single { it.rangeId == "this_month" }.fromDate,
            )
            assertEquals(today.withDayOfYear(1).toString(), db.remoteStatsDao().days(account.accountKey, zone.id).first().date)
            assertTrue(requests[0].has("comparison"))
            assertTrue(requests.drop(1).none { it.has("comparison") })
            assertTrue(requests.any { it.optString("from").startsWith("2026-01-01") })
        } finally {
            models.clear()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `superseded range generation cannot publish its late snapshot`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val models = ViewModelStore()
        val arrived = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        try {
            duringRequest = { arrived.complete(Unit); release.await() }
            val model = ReadingStatsViewModel(
                db.readingSessionDao(), db.bookDao(), db.readingProgressDao(),
                initialRange = StatsRange.THIS_MONTH, zone = { zone }, now = { today.atStartOfDay(it) },
                initialWeekStart = DayOfWeek.MONDAY,
                snapshotSource = client(),
                accounts = db.remoteServerDao().observe().map(StatsAccount::from),
            )
            models.put("generation", model)
            model.refreshServerInsights()
            arrived.await()
            model.selectRange(StatsRange.THIS_WEEK)
            release.complete(Unit)
            val ready = model.state.first {
                it is ReadingStatsUiState.Ready && it.provenance == StatsProvenance.ALL_DEVICES
            } as ReadingStatsUiState.Ready
            assertEquals(StatsRange.THIS_WEEK, ready.range)
            assertEquals(today.with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)),
                ready.stats.recent.first().date)
        } finally {
            release.complete(Unit)
            models.clear()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `background refresh fills both widget windows without a dashboard and retains them offline`() = runTest {
        val id = sitting(unknown = true)
        transmit(id)
        val refresh = RemoteStatsRefresh(
            client(), db.readingSessionDao(), RemoteStatsCache(db.remoteStatsDao(), db.remoteServerDao()),
            now = { today.atTime(13, 0).atZone(it) },
        )
        refresh.refresh(DayOfWeek.MONDAY)
        assertEquals(setOf("7d", "this_month"), db.remoteStatsDao().windows(account.accountKey, zone.id).map { it.rangeId }.toSet())
        assertEquals(80 * 60_000L, db.remoteStatsDao().days(account.accountKey, zone.id).last().residualMs)
        assertEquals(today.withDayOfYear(1).toString(), db.remoteStatsDao().days(account.accountKey, zone.id).first().date)
        assertTrue(requests.size >= 3)
        assertTrue(requests.none { it.has("comparison") })
        val before = db.remoteStatsDao().days(account.accountKey, zone.id)
        capabilitiesCode = 503
        refresh.refresh(DayOfWeek.MONDAY)
        assertEquals(before, db.remoteStatsDao().days(account.accountKey, zone.id))
    }

    @Test
    fun `background refresh respects local network access before making a request`() = runTest {
        val refresh = RemoteStatsRefresh(
            client(), db.readingSessionDao(), RemoteStatsCache(db.remoteStatsDao(), db.remoteServerDao()),
            canAccess = { false }, now = { today.atStartOfDay(it) },
        )
        refresh.refresh(DayOfWeek.MONDAY)
        assertEquals(0, server.requestCount)
        assertTrue(db.remoteStatsDao().windows(account.accountKey, zone.id).isEmpty())
    }

    @Test
    fun `failed annual proof keeps the cached days`() = runTest {
        val cached = com.chmouel.liseur.data.db.RemoteStatsDay(
            account.accountKey, "2026-01-01", zone.id, 17 * 60_000L, refreshedAt = 1234,
        )
        db.remoteStatsDao().upsertDays(listOf(cached))
        changeResponse = { response ->
            if (response.optString("from").startsWith("2026-01-01")) response.put("complete", false)
        }
        val refresh = RemoteStatsRefresh(
            client(), db.readingSessionDao(), RemoteStatsCache(db.remoteStatsDao(), db.remoteServerDao()),
            now = { today.atStartOfDay(it) },
        )
        refresh.refresh(DayOfWeek.MONDAY)
        val days = db.remoteStatsDao().days(account.accountKey, zone.id)
        assertTrue(days.any { it.date == "2026-01-01" })
        assertEquals(1234L, days.first { it.date == cached.date }.refreshedAt)
        assertTrue(days.isNotEmpty())
    }

    private fun client() = LiseurSyncSnapshots(
        db.remoteServerDao(), db.readingSessionDao(), db.sessionTransmissionDao(), db.workIdentityDao(),
        deviceKey = { deviceKey },
    )

    private suspend fun read(range: StatsRange = StatsRange.THIS_MONTH): CompleteStatsSnapshot? {
        val client = client()
        val context = client.discover() ?: return null
        return client.read(context, db.readingSessionDao().allOnce(), range, today, DayOfWeek.MONDAY)
    }

    private suspend fun sitting(unknown: Boolean = false): Long {
        val end = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        return db.readingSessionDao().insert(
            ReadingSession(
                bookUrl = "book", startedAt = end - 600_000, endedAt = end,
                lastCheckpointAt = end, durationMs = 1_800_000,
                startProgression = 0.1, endProgression = 0.2, idleMs = 0,
                legacyEvidenceUnknown = unknown,
            ),
        )
    }

    private suspend fun transmit(id: Long, deviceId: String = "device-original"): SessionTransmission {
        val payload = SessionUploads.toJson(db.readingSessionDao().get(id)!!, deviceKey, "work", null)!!
        return SessionTransmission(account.accountKey, id, deviceId, payload.toString()).also {
            db.sessionTransmissionDao().insert(it)
        }
    }

    private fun answer(request: JSONObject): JSONObject {
        val start = LocalDate.parse(request.getString("calendar_from"))
        val end = LocalDate.parse(request.getString("calendar_to"))
        val hasOverlap = request.getJSONArray("candidates").length() > 0
        val response = JSONObject().apply {
            put("version", 1)
            put("attribution_version", 2)
            put("account_id", "account")
            put("timezone", zone.id)
            put("snapshot_id", request.getString("snapshot_id"))
            put("stats_revision", "7")
            put("complete", true)
            put("first_activity_day", earliest.toString())
            put("today", today.toString())
            put("range_days", if (request.optString("range") == "all") 0 else 5)
            if (request.has("from")) put("from", request.getString("from")).put("to", request.getString("to"))
            put("calendar_from", start.toString())
            put("calendar_to", end.toString())
            put("summary", JSONObject("""{"total_active_minutes":90,"sessions":4,"streak_days":10}"""))
            put("works", JSONArray().put(JSONObject("""{"work_id":"work","title":"Book","sessions":4,"total_active_minutes":90}""")
                .put("last_read_at", today.atStartOfDay(zone).toInstant().toString())))
            put("days", JSONArray().apply { if (earliest in start..end) put(day(earliest, 90, 4)) })
            put("overlap", JSONObject().apply {
                put("total_active_minutes", if (hasOverlap) 10 else 0)
                put("sessions", if (hasOverlap) 1 else 0)
                put("works", JSONArray().apply {
                    if (hasOverlap) put(JSONObject("""{"work_id":"work","total_active_minutes":10,"sessions":1}"""))
                })
                put("days", JSONArray().apply { if (hasOverlap && today in start..end) put(day(today, 10, 1)) })
                if (request.has("comparison")) {
                    put("comparison", JSONObject().apply {
                        put("current_active_minutes", if (hasOverlap) 30 else 0)
                        put("previous_active_minutes", 0)
                    })
                }
            })
            if (request.has("comparison")) {
                val comparison = request.getJSONObject("comparison")
                put("comparison", JSONObject(comparison.toString()).apply {
                    put("current_active_minutes", 60)
                    put("previous_active_minutes", 120)
                })
            }
            put("combined_streak_days", 11)
        }
        return response
    }

    private fun day(date: LocalDate, minutes: Int, sessions: Int) =
        JSONObject().put("date", date.toString()).put("minutes", minutes).put("sessions", sessions)

    private fun ok(body: JSONObject) = MockResponse(code = 200, body = body.toString())

    private companion object {
        const val CAPABILITIES = """{"version":1,"active_ms":true,"attribution_version":2,"timezone":"Europe/Paris","max_candidates":10000,"max_calendar_days":4000}"""
    }
}
