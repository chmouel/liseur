package com.chmouel.liseur.drive

import android.app.Application
import android.content.Intent
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.calibre.CredentialCipher
import com.chmouel.liseur.data.db.AnnotationKind
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookAnnotation
import com.chmouel.liseur.data.db.BookFingerprintRow
import com.chmouel.liseur.data.db.BookMetadata
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.db.MetadataOverrideFields
import com.chmouel.liseur.data.db.ReadingProgress
import com.chmouel.liseur.data.db.ReadingSession
import com.chmouel.liseur.data.library.BookMetadataOverrideRepository
import com.chmouel.liseur.data.library.BookRemoval
import com.chmouel.liseur.data.library.FieldEdit
import com.chmouel.liseur.data.remote.FurthestDestination
import com.chmouel.liseur.data.remote.RemoteAccountRepository
import com.chmouel.liseur.data.remote.ResolveOutcome
import com.chmouel.liseur.data.remote.ResumeConfidence
import com.chmouel.liseur.data.remote.SyncOutcome
import com.chmouel.liseur.domain.BookFingerprints
import com.chmouel.liseur.domain.Identifier
import com.chmouel.liseur.domain.MetadataSnapshot
import com.chmouel.liseur.domain.MetadataSource
import com.chmouel.liseur.domain.PersonalEvaluation
import com.chmouel.liseur.domain.ReadingStatus
import com.chmouel.liseur.domain.SessionSpan
import com.chmouel.liseur.domain.StatsBook
import com.chmouel.liseur.domain.StatsRange
import com.chmouel.liseur.domain.readingStats
import com.chmouel.liseur.sync.LibrarySyncSwitchCoordinator
import com.chmouel.liseur.vocabulary.Recall
import com.chmouel.liseur.vocabulary.VocabularyLookup
import com.chmouel.liseur.vocabulary.VocabularyOccurrence
import com.chmouel.liseur.vocabulary.VocabularyRepository
import com.chmouel.liseur.vocabulary.VocabularyWord
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.KeyGenerator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Phase 6 deterministic compaction, pruning, and multi-device resilience test suite
 * (`docs/DRIVE_SYNC.md` §2.4 & §5.2, ADR-0078):
 * - Multi-part snapshot compaction & one-generation-lag pruning of superseded deltas and snapshots,
 *   bounding `drive.appdata` file count, preserving tombstones (`OP_DEL`), `resRefs`, and
 *   vocabulary delete `observed` vectors, plus 404 fallback on pruned deltas.
 * - Returning offline device after >64 successor edits and >=3 compactions (`res1.fp in f70.resRefs`
 *   bridged settlement when `fA`/`fB`/`res1` have aged out of `f70.anc`).
 * - Independent-branch / skewed-clock repro (`fB -> fD` with higher HLC and without `res1.fp in fD.resRefs`
 *   MUST NOT bridge or close C's open conflict).
 * - Compacted-successor crash-between-transactions repro (both unedited Agreement and post-crash
 *   local edit Stale/preserved variants: Step 0 `resRefs`-bridge settlement closes `{fA, fB}` and
 *   advances cursor only after Tx 2).
 * - Clean reinstall from compacted snapshots alone across all 12 domains + EPUB availability.
 * - Duplicate/reordered delta batches, clock skew, intentional backward reading moves,
 *   furthest-position reset, competing resolution vs subsequent edit, and unsupported
 *   `schemaVersion` / domain version pause & upgrade notice.
 */
@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class DrivePhase6CompactionAndResilienceTest {

    private lateinit var context: Application
    private lateinit var server: Phase6FakeDriveServer
    private lateinit var tempDir: File
    private val openDevices = mutableListOf<Phase6Device>()

    @Before
    fun setUp() {
        CredentialCipher.keyForTesting =
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(context.cacheDir, "drive-p6-test-${System.nanoTime()}").apply { mkdirs() }
        server = Phase6FakeDriveServer()
    }

    @After
    fun tearDown() {
        openDevices.forEach { it.close() }
        openDevices.clear()
        tempDir.deleteRecursively()
    }

    @Test
    fun `an upgrade keeps published vocabulary replayable after a lost upload receipt`() = runTest {
        val author = createDevice("dev-a", compactionDeltaThreshold = 1)
        val reader = createDevice("dev-b")
        author.connect()
        reader.connect()
        val hlc = "0017458000010-0001-dev-a"
        val domain = DriveWireCodec.DOMAIN_VOCAB_REVIEW
        val record = DriveWireCodec.delRecord(domain, "review-1", hlc)
        val fileId = server.injectRemoteDelta("dev-a", 1L, hlc, listOf(record))
        val api = server.clientFor("dev-a")
        val payload = api.downloadMedia("token-dev-a", fileId).decodeToString()
        val db = author.driveDb
        db.outbox().upsert(
            DriveOutbox(
                PERM_ID, 1L, DriveCanonicalJson.batchId("dev-a", 1L), payload,
                DriveOutbox.STATE_BUILT, createdAt = 1L,
            ),
        )
        db.accounts().setNextSeq(PERM_ID, 2L)
        seedBook(author, "later.epub", "9780547928227", "The Hobbit", "J.R.R. Tolkien")
        val run = author.changeEngine.sync()
        assertEquals(SyncOutcome.Success, run.outcome)
        assertFalse(run.compacted)
        val recovered = requireNotNull(db.outbox().get(PERM_ID, 1L))
        assertEquals(DriveOutbox.STATE_ACKED, recovered.state)
        assertEquals(fileId, recovered.fileId)
        assertEquals(payload, recovered.payload)
        assertTrue(server.liveSnapshotFilesFor("dev-a").isEmpty())
        assertEquals(SyncOutcome.Success, reader.changeEngine.sync().outcome)
        assertEquals(0L, reader.driveDb.cursors().get(PERM_ID, "dev-a", domain)?.appliedSeq)
        assertEquals("The Hobbit", reader.liseurDb.bookDao().allOnce().single().title)
    }

    @Test
    fun `an upgrade keeps a snapshot containing previously authored vocabulary after its deltas were pruned`() = runTest {
        val author = createDevice("dev-a", compactionDeltaThreshold = 1)
        author.connect()
        seedBook(author, "first.epub", "9780547928227", "The Hobbit", "J.R.R. Tolkien")
        assertTrue(author.changeEngine.sync().compacted)
        val compactor = author.changeEngine.compactor
        val previous = requireNotNull(compactor.currentCompactionState(PERM_ID).snapshot)
        author.driveDb.recordStates().upsert(
            DriveRecordState(
                permissionId = PERM_ID,
                domain = DriveCompactor.AUTHORED_DOMAIN_PREFIX + DriveWireCodec.DOMAIN_VOCAB_WORD,
                recordKey = "fr:neige", versionFp = "word-fp", versionOp = DriveRecordState.OP_PUT,
                originSeq = previous.throughSeq, lastHlc = "",
            ),
        )
        seedBook(author, "later.epub", "9780441172719", "Dune", "Frank Herbert")
        val run = author.changeEngine.sync()
        assertEquals(SyncOutcome.Success, run.outcome)
        assertTrue(run.publishedBatches > 0)
        assertFalse(run.compacted)
        assertEquals(previous, compactor.currentCompactionState(PERM_ID).snapshot)
    }

    @Test
    fun `multi-part snapshot compaction prunes superseded deltas and old snapshots, bounds appData file count, and preserves tombstones`() = runTest {
        val maxPartBytes = 2_400
        val devA = createDevice(
            deviceId = "dev-a",
            compactionDeltaThreshold = 5,
            compactionMaxPartBytes = maxPartBytes,
        )
        val devB = createDevice(deviceId = "dev-b")
        devA.connect()
        devB.connect()

        val bookA = seedBook(devA, "compact.epub", "9780547928227", "The Hobbit", "J.R.R. Tolkien")
        val baseTime = 1_745_000_000_000L

        val annLive = BookAnnotation(
            id = "ann-live",
            bookId = bookA.url,
            kind = AnnotationKind.NOTE.name,
            locatorJson = """{"href":"ch01.xhtml"}""",
            text = "In a hole in the ground",
            note = "Initial note",
            createdAt = baseTime,
            updatedAt = baseTime * 1_000L,
        )
        val annToDelete = BookAnnotation(
            id = "ann-tombstone",
            bookId = bookA.url,
            kind = AnnotationKind.HIGHLIGHT.name,
            locatorJson = """{"href":"ch02.xhtml"}""",
            text = "To be deleted",
            note = null,
            tint = "YELLOW",
            createdAt = baseTime + 100L,
            updatedAt = (baseTime + 100L) * 1_000L,
        )
        devA.liseurDb.annotationDao().upsert(annLive)
        devA.liseurDb.annotationDao().upsert(annToDelete)
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)

        // A deletes `ann-tombstone` and edits `ann-live`.
        // (1 delta per sync -> 20+ deltas total -> triggers >= 4 compactions with threshold = 5).
        devA.liseurDb.annotationDao().deleteById("ann-tombstone")
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)

        var compactionCount = 0
        var totalPrunedDeltas = 0
        var totalPrunedSnapshotParts = 0
        val fileCountsAfterCompaction = mutableListOf<Int>()

        for (i in 1..20) {
            devA.liseurDb.annotationDao().upsert(
                annLive.copy(
                    note = "Compaction edit #$i — padding text to ensure multi-part snapshot splitting works reliably",
                    updatedAt = (baseTime + i * 1_000L) * 1_000L,
                ),
            )
            val run = devA.changeEngine.sync()
            assertEquals(SyncOutcome.Success, run.outcome)
            if (run.compacted) {
                compactionCount++
                totalPrunedDeltas += run.prunedDeltaCount
                totalPrunedSnapshotParts += run.prunedSnapshotPartCount
                fileCountsAfterCompaction.add(server.liveAppDataFiles().size)
            }
        }

        // Verify >= 4 compactions ran, deltas and old snapshot parts were ACTUALLY pruned from Drive,
        // and total appData file count stays strictly bounded!
        assertTrue("Expected >= 4 compactions, got $compactionCount", compactionCount >= 4)
        assertTrue("Expected pruned deltas > 0, got $totalPrunedDeltas", totalPrunedDeltas >= 10)
        assertTrue("Expected pruned snapshot parts > 0, got $totalPrunedSnapshotParts", totalPrunedSnapshotParts >= 2)

        val manifestA = server.decodeManifestFor("dev-a")!!
        val latestSnap = manifestA.snapshot
        val prevSnap = manifestA.previousSnapshot
        assertNotNull("Latest snapshot must be set in manifest", latestSnap)
        assertNotNull("Previous snapshot must be preserved (1-gen lag)", prevSnap)
        assertTrue("Multi-part snapshot should have > 1 part with $maxPartBytes-byte limit", latestSnap!!.parts.size > 1)
        assertTrue(latestSnap.throughSeq > prevSnap!!.throughSeq)

        // Verify surviving deltas on Drive: NO delta with seq <= prevSnap.throughSeq survives!
        val survivingDeltas = server.liveAppDataFiles()
            .filter { it.appProperties["kind"] == DriveFile.KIND_DELTA && it.appProperties["deviceId"] == "dev-a" }
        assertTrue(
            "Expected all deltas <= ${prevSnap.throughSeq} pruned, found ${survivingDeltas.map { it.appProperties["seq"] }}",
            survivingDeltas.all { (it.appProperties["seq"]?.toLongOrNull() ?: 0L) > prevSnap.throughSeq },
        )
        // Verify surviving snapshot files on Drive: ONLY latestSnap + prevSnap parts exist!
        val expectedSnapshotIds = (latestSnap.parts + prevSnap.parts).map { it.fileId }.toSet()
        val liveSnapshotIds = server.liveAppDataFiles()
            .filter { it.appProperties["kind"] == DriveFile.KIND_SNAPSHOT && it.appProperties["deviceId"] == "dev-a" }
            .map { it.id }
            .toSet()
        assertEquals(expectedSnapshotIds, liveSnapshotIds)

        // Verify EVERY emitted snapshot part's actual UTF-8 byte size <= maxPartBytes and hashes match.
        for (ref in prevSnap.parts) {
            val rawBytes = server.rawBytes(ref.fileId)!!
            assertTrue(
                "Previous snapshot part ${ref.name} is ${rawBytes.size} bytes, exceeding maxPartBytes=$maxPartBytes",
                rawBytes.size <= maxPartBytes,
            )
            assertEquals(ref.sha256, DriveCanonicalJson.sha256Hex(rawBytes))
        }
        val decodedParts = latestSnap.parts.map { ref ->
            val rawBytes = server.rawBytes(ref.fileId)!!
            assertTrue(
                "Snapshot part ${ref.name} is ${rawBytes.size} bytes, exceeding maxPartBytes=$maxPartBytes",
                rawBytes.size <= maxPartBytes,
            )
            assertEquals(ref.sha256, DriveCanonicalJson.sha256Hex(rawBytes))
            DriveWireCodec.decodeSnapshotPart(rawBytes.toString(Charsets.UTF_8))
        }
        val allSnapRecords = decodedParts.flatMap { it.records }
        val annTombstoneRec = allSnapRecords.firstOrNull { it.d == DriveWireCodec.DOMAIN_ANNOTATION && it.k == "ann-tombstone" }
        assertNotNull("Annotation OP_DEL tombstone must survive compaction", annTombstoneRec)
        assertEquals(DriveRecordState.OP_DEL, annTombstoneRec!!.op)
        assertNull(annTombstoneRec.body)

        // Publish one more delta (seq = throughSeq + 1) AFTER compaction and verify manifest preserves snapshot pointers!
        devA.liseurDb.annotationDao().upsert(
            annLive.copy(
                note = "Post-compaction tail delta #21",
                updatedAt = (baseTime + 99_000L) * 1_000L,
            ),
        )
        val tailRun = devA.changeEngine.sync()
        assertEquals(SyncOutcome.Success, tailRun.outcome)
        assertFalse(tailRun.compacted)
        val manifestAfterTail = server.decodeManifestFor("dev-a")!!
        assertEquals(latestSnap, manifestAfterTail.snapshot)
        assertEquals(prevSnap, manifestAfterTail.previousSnapshot)

        // Now B reconnects: ingests compacted multi-part snapshot + subsequent tail delta #21!
        // Also verify B handles a 404 if a stale indexed delta ID was pruned before B pulled.
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)

        assertEquals("Post-compaction tail delta #21", devB.liseurDb.annotationDao().byId("ann-live")!!.note)
        assertNull(devB.liseurDb.annotationDao().byId("ann-tombstone"))

        // And bounded file count check: last compaction file count didn't grow linearly with edits.
        assertTrue(
            "AppData file count should remain bounded (${fileCountsAfterCompaction.last()})",
            fileCountsAfterCompaction.last() <= 20,
        )
    }

    @Test
    fun `returning offline device after 70 successor edits and 3+ compactions closes open conflict via resRefs bridge`() = runTest {
        val devA = createDevice(deviceId = "dev-a", compactionDeltaThreshold = 20)
        val devB = createDevice(deviceId = "dev-b")
        val devC = createDevice(deviceId = "dev-c")
        devA.connect()
        devB.connect()
        devC.connect()

        // 1. A, B, and C converge on book + annotation f0.
        val bookA = seedBook(devA, "bridge.epub", "9780441172719", "Dune", "Frank Herbert")
        val baseTime = 1_745_200_000_000L
        val ann0 = BookAnnotation(
            id = "ann-bridge",
            bookId = bookA.url,
            kind = AnnotationKind.NOTE.name,
            locatorJson = """{"href":"ch01.xhtml"}""",
            text = "The sleeper must awaken",
            note = "f0",
            createdAt = baseTime,
            updatedAt = baseTime * 1_000L,
        )
        devA.liseurDb.annotationDao().upsert(ann0)
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, devC.changeEngine.sync().outcome)

        // 2. A edits to fA and B edits to fB offline; both upload before pulling.
        devA.liseurDb.annotationDao().upsert(ann0.copy(note = "fA", updatedAt = (baseTime + 1_000L) * 1_000L))
        devB.liseurDb.annotationDao().upsert(
            devB.liseurDb.annotationDao().byId("ann-bridge")!!.copy(note = "fB", updatedAt = (baseTime + 2_000L) * 1_000L),
        )
        server.hideOtherDeviceDeltasFor("dev-a")
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        server.hideOtherDeviceDeltasFor("dev-b")
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        server.unhideAll()

        // 3. C pulls B first (so C's local L = fB), then pulls A (opening conflict {fA, fB} on C!).
        server.hideOtherDeviceDeltasFor("dev-b-only-for-c", hiddenDevices = setOf("dev-a"))
        assertEquals(SyncOutcome.Success, devC.changeEngine.sync().outcome)
        assertEquals("fB", devC.liseurDb.annotationDao().byId("ann-bridge")!!.note)
        server.unhideAll()
        assertEquals(SyncOutcome.Success, devC.changeEngine.sync().outcome)

        val openOnC = devC.driveDb.conflicts().openForAccount(PERM_ID)
        assertEquals(1, openOnC.size)
        val conflictOnC = openOnC.single()
        assertEquals(DriveConflict.KIND_EDIT_EDIT, conflictOnC.kind)
        val fpA = conflictOnC.remoteFp
        val fpB = conflictOnC.localFp

        // 4. C now goes offline. A pulls B's fB (opening {fA, fB} on A) and resolves as res1 (KEEP_LOCAL = fA).
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        val openOnA = devA.driveDb.conflicts().openForAccount(PERM_ID)
        assertEquals(1, openOnA.size)
        devA.driveSync.resolveConflicts(openOnA, DriveConflictChoice.KEEP_LOCAL, syncAfter = true)
        val res1 = devA.driveDb.resolutions().forRecord(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, "ann-bridge").single()

        // 5. A performs 70 successor edits (f1..f70), triggering >= 3 compactions (pruning old deltas & snapshots).
        var compactionsOnA = 0
        for (i in 1..70) {
            devA.liseurDb.annotationDao().upsert(
                ann0.copy(
                    note = "f$i",
                    updatedAt = (baseTime + (10 + i) * 1_000L) * 1_000L,
                ),
            )
            val run = devA.changeEngine.sync()
            assertEquals(SyncOutcome.Success, run.outcome)
            if (run.compacted) compactionsOnA++
        }
        assertTrue("Expected >= 3 compactions across 70 successor edits, got $compactionsOnA", compactionsOnA >= 3)

        // Verify f70's anc has aged out fA, fB, AND res1.fp (capped at 64), while res1.fp IS in f70.resRefs
        // and res1 IS in A's compacted snapshot `resolutions` section!
        val stateA70 = devA.driveDb.recordStates().get(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, "ann-bridge")!!
        val anc70 = DriveWorkIdentity.decodeStringArray(stateA70.ancestorsJson)
        val resRefs70 = DriveWorkIdentity.decodeStringArray(stateA70.resRefsJson)
        assertEquals(DriveWireCodec.MAX_ANCESTORS, anc70.size)
        assertFalse("fA must be aged out of f70.anc", fpA in anc70)
        assertFalse("fB must be aged out of f70.anc", fpB in anc70)
        assertFalse("res1.fp must be aged out of f70.anc", res1.resolutionFp in anc70)
        assertTrue("res1.fp MUST survive in uncapped f70.resRefs", res1.resolutionFp in resRefs70)

        val manifestA = server.decodeManifestFor("dev-a")!!
        assertNotNull(manifestA.snapshot)
        val snapParts = manifestA.snapshot!!.parts.map { ref ->
            DriveWireCodec.decodeSnapshotPart(server.rawBytes(ref.fileId)!!.toString(Charsets.UTF_8))
        }
        assertTrue(
            "res1 must be in snapshot.resolutions",
            snapParts.flatMap { it.resolutions }.any { it.resolutionFp == res1.resolutionFp },
        )

        // 6. C reconnects after 70 edits + >=3 compactions!
        assertEquals(SyncOutcome.Success, devC.changeEngine.sync().outcome)

        // Assert C closed {fA, fB} cleanly via resRefs bridge, converged to f70, zero open conflicts!
        assertEquals("f70", devC.liseurDb.annotationDao().byId("ann-bridge")!!.note)
        assertTrue("Expected zero open conflicts on C", devC.driveDb.conflicts().openForAccount(PERM_ID).isEmpty())
        val settledC = devC.driveDb.conflicts().get(PERM_ID, conflictOnC.conflictId)!!
        assertEquals(DriveConflict.STATE_RESOLVED, settledC.state)
        assertEquals(res1.resolutionFp, settledC.resolutionFp)
    }

    @Test
    fun `independent branch with skewed higher clock without resRefs MUST NOT bridge or close C conflict`() = runTest {
        val devA = createDevice(deviceId = "dev-a")
        val devB = createDevice(deviceId = "dev-b")
        val devC = createDevice(deviceId = "dev-c")
        devA.connect()
        devB.connect()
        devC.connect()

        // 1. Converge A, B, C on f0.
        val bookA = seedBook(devA, "skew.epub", "9780345391803", "Hitchhiker", "Douglas Adams")
        val baseTime = 1_745_300_000_000L
        val ann0 = BookAnnotation(
            id = "ann-skew",
            bookId = bookA.url,
            kind = AnnotationKind.NOTE.name,
            locatorJson = """{"href":"ch01.xhtml"}""",
            text = "Don't Panic",
            note = "f0",
            createdAt = baseTime,
            updatedAt = baseTime * 1_000L,
        )
        devA.liseurDb.annotationDao().upsert(ann0)
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, devC.changeEngine.sync().outcome)

        // 2. A edits f0 -> fA; B edits f0 -> fB. Both upload before pulling.
        devA.liseurDb.annotationDao().upsert(ann0.copy(note = "fA", updatedAt = (baseTime + 1_000L) * 1_000L))
        devB.liseurDb.annotationDao().upsert(
            devB.liseurDb.annotationDao().byId("ann-skew")!!.copy(note = "fB", updatedAt = (baseTime + 2_000L) * 1_000L),
        )
        server.hideOtherDeviceDeltasFor("dev-a")
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        server.hideOtherDeviceDeltasFor("dev-b")
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        server.unhideAll()

        // 3. C pulls B (L = fB), then pulls A -> C holds OPEN conflict {fA, fB} with L = fB.
        server.hideOtherDeviceDeltasFor("hide-a", hiddenDevices = setOf("dev-a"))
        assertEquals(SyncOutcome.Success, devC.changeEngine.sync().outcome)
        server.unhideAll()
        assertEquals(SyncOutcome.Success, devC.changeEngine.sync().outcome)
        val openOnCBefore = devC.driveDb.conflicts().openForAccount(PERM_ID)
        assertEquals(1, openOnCBefore.size)
        val conflictAB = openOnCBefore.single()
        val fpB = conflictAB.localFp

        // 4. A pulls B and resolves {fA, fB} as res1 (KEEP_LOCAL = fA).
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        devA.driveSync.resolveConflicts(
            devA.driveDb.conflicts().openForAccount(PERM_ID),
            DriveConflictChoice.KEEP_LOCAL,
            syncAfter = true,
        )
        val res1 = devA.driveDb.resolutions().forRecord(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, "ann-skew").single()

        // 5. C ingests ONLY res1's durable resolution fact into `drive_resolution` (simulating receiving
        //    res1 metadata from snapshot.resolutions while C still holds OPEN conflict {fA, fB} and L = fB),
        //    then receives Device D's independent edit fB -> fD with skewed HIGHER HLC and EMPTY resRefs!
        devC.driveDb.resolutions().upsert(res1)

        val skewedBody = DriveAnnotationBody(
            id = "ann-skew",
            workKey = "isbn:9780345391803",
            editionSha = null,
            kind = AnnotationKind.NOTE.name,
            locatorJson = """{"href":"ch01.xhtml"}""",
            text = "Don't Panic",
            note = "fD-skewed-independent-branch",
            tint = null,
            chapter = null,
            totalProgression = null,
            createdAt = baseTime,
            noteCreatedAt = null,
            noteUpdatedAt = null,
            updatedAt = (baseTime + 999_999L) * 1_000L,
        )
        val skewedBodyMap = DriveWireCodec.encodeAnnotationBody(skewedBody)
        val skewedFp = DriveWireCodec.annotationContentFp(skewedBody)
        val skewedHigherHlc = "9999999999999-0001-dev-d"
        assertTrue("fD.hlc must be strictly higher than res1.hlc", skewedHigherHlc > res1.hlc)
        val fDRecord = DriveWireCodec.putRecordWithFp(
            domain = DriveWireCodec.DOMAIN_ANNOTATION,
            key = "ann-skew",
            hlc = skewedHigherHlc,
            fp = skewedFp,
            bodyMap = skewedBodyMap,
            ancestors = listOf(fpB), // fB in fD.anc, BUT fB is retired & in an OPEN conflict!
            resRefs = emptyList(),    // res1.fp NOT in fD.resRefs!
        )

        // Inject D's delta onto Drive and let C pull ONLY D's delta (without pulling A's resolve record).
        server.injectRemoteDelta(
            deviceId = "dev-d",
            seq = 1L,
            createdHlc = skewedHigherHlc,
            records = listOf(fDRecord),
        )
        server.hideOtherDeviceDeltasFor("hide-a-for-c", hiddenDevices = setOf("dev-a"))
        assertEquals(SyncOutcome.Success, devC.changeEngine.sync().outcome)
        server.unhideAll()

        // Assert: C MUST NOT silently apply fD, MUST NOT overwrite fB, and MUST NOT close {fA, fB}!
        assertEquals("fB", devC.liseurDb.annotationDao().byId("ann-skew")!!.note)
        val conflictABAfter = devC.driveDb.conflicts().get(PERM_ID, conflictAB.conflictId)!!
        assertEquals(
            "Original conflict {fA, fB} MUST remain OPEN when fD lacks res1.fp in resRefs",
            DriveConflict.STATE_OPEN,
            conflictABAfter.state,
        )
        assertTrue(
            "fD must be recorded as concurrent divergence rather than bridged",
            devC.driveDb.conflicts().openForAccount(PERM_ID).any { it.remoteFp == skewedFp },
        )
    }

    @Test
    fun `compacted-successor crash-between-transactions closes open conflict via Step 0 resRefs bridge for both unedited Agreement and post-crash local edit variants`() = runTest {
        runCompactedSuccessorCrashVariant(withPostCrashLocalEdit = false)
        runCompactedSuccessorCrashVariant(withPostCrashLocalEdit = true)
    }

    private suspend fun runCompactedSuccessorCrashVariant(withPostCrashLocalEdit: Boolean) {
        val variantServer = Phase6FakeDriveServer()
        val devA = createDevice(deviceId = "dev-a", compactionDeltaThreshold = 20, driveServer = variantServer)
        val devB = createDevice(deviceId = "dev-b", driveServer = variantServer)
        val devC = createDevice(deviceId = "dev-c", driveServer = variantServer)
        devA.connect()
        devB.connect()
        devC.connect()

        // Converge A, B, C on f0.
        val bookA = seedBook(devA, "crash-bridge.epub", "9780441172719", "Dune", "Frank Herbert")
        val baseTime = 1_745_400_000_000L
        val ann0 = BookAnnotation(
            id = "ann-crash-bridge",
            bookId = bookA.url,
            kind = AnnotationKind.NOTE.name,
            locatorJson = """{"href":"ch01.xhtml"}""",
            text = "Muad'Dib",
            note = "f0",
            createdAt = baseTime,
            updatedAt = baseTime * 1_000L,
        )
        devA.liseurDb.annotationDao().upsert(ann0)
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, devC.changeEngine.sync().outcome)

        // Offline conflict {fA, fB}; C pulls B then A -> C holds OPEN {fA, fB} with L = fB.
        devA.liseurDb.annotationDao().upsert(ann0.copy(note = "fA", updatedAt = (baseTime + 1_000L) * 1_000L))
        devB.liseurDb.annotationDao().upsert(
            devB.liseurDb.annotationDao().byId("ann-crash-bridge")!!.copy(note = "fB", updatedAt = (baseTime + 2_000L) * 1_000L),
        )
        variantServer.hideOtherDeviceDeltasFor("dev-a")
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        variantServer.hideOtherDeviceDeltasFor("dev-b")
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        variantServer.unhideAll()

        variantServer.hideOtherDeviceDeltasFor("hide-a", hiddenDevices = setOf("dev-a"))
        assertEquals(SyncOutcome.Success, devC.changeEngine.sync().outcome)
        variantServer.unhideAll()
        assertEquals(SyncOutcome.Success, devC.changeEngine.sync().outcome)

        // Snapshot C's pre-compaction drive_sync.db state before C goes offline.
        val conflictBefore = devC.driveDb.conflicts().openForAccount(PERM_ID).single()
        val recordStateBefore = devC.driveDb.recordStates().get(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, "ann-crash-bridge")!!
        val cursorsBefore = devC.driveDb.cursors().forDevice(PERM_ID, "dev-a")
        val preSnapshotCursorSeq = cursorsBefore.firstOrNull { it.domain == DriveWireCodec.DOMAIN_ANNOTATION }?.appliedSeq ?: 0L
        val startTokenBefore = devC.driveDb.accounts().get(PERM_ID)!!.startPageToken

        // A resolves {fA, fB} -> res1, then makes >= 70 successor edits ending RIGHT on a compaction boundary
        // so the final compacted snapshot S_k holds `fLast` directly with zero trailing deltas.
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        devA.driveSync.resolveConflicts(
            devA.driveDb.conflicts().openForAccount(PERM_ID),
            DriveConflictChoice.KEEP_LOCAL,
            syncAfter = true,
        )
        val res1 = devA.driveDb.resolutions().forRecord(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, "ann-crash-bridge").single()
        var compactions = 0
        var editNum = 0
        var lastCompacted = false
        while (editNum < 70 || !lastCompacted) {
            editNum++
            devA.liseurDb.annotationDao().upsert(
                ann0.copy(note = "f$editNum", updatedAt = (baseTime + (10 + editNum) * 1_000L) * 1_000L),
            )
            val r = devA.changeEngine.sync()
            assertEquals(SyncOutcome.Success, r.outcome)
            lastCompacted = r.compacted
            if (r.compacted) compactions++
        }
        val finalNote = "f$editNum"
        assertTrue("Expected >= 3 compactions, got $compactions", compactions >= 3)

        // C syncs compacted snapshot (committing finalNote + acked_fingerprint to liseur.db in Tx 1 AND drive_sync.db in Tx 2)...
        assertEquals(SyncOutcome.Success, devC.changeEngine.sync().outcome)
        assertEquals(finalNote, devC.liseurDb.annotationDao().byId("ann-crash-bridge")!!.note)

        // ...then roll back ONLY C's drive_sync.db to simulate an EXACT crash after Tx 1 (liseur.db)
        // and BEFORE Tx 2 (drive_sync.db): {fA, fB} is still OPEN, record_state is still fB,
        // drive_cursor and start_page_token have NOT advanced!
        devC.driveDb.withTransaction {
            devC.driveDb.recordStates().upsert(recordStateBefore)
            devC.driveDb.conflicts().upsert(conflictBefore)
            devC.driveDb.openHelper.writableDatabase.execSQL(
                "DELETE FROM drive_resolution WHERE permission_id = ? AND domain = ? AND record_key = ?",
                arrayOf<Any>(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, "ann-crash-bridge"),
            )
            for (c in cursorsBefore) {
                devC.driveDb.cursors().upsert(c)
            }
            devC.driveDb.accounts().updateStartPageToken(PERM_ID, startTokenBefore)
        }
        assertEquals(DriveConflict.STATE_OPEN, devC.driveDb.conflicts().get(PERM_ID, conflictBefore.conflictId)!!.state)
        assertEquals(
            preSnapshotCursorSeq,
            devC.driveDb.cursors().get(PERM_ID, "dev-a", DriveWireCodec.DOMAIN_ANNOTATION)!!.appliedSeq,
        )

        if (withPostCrashLocalEdit) {
            // Variant B: reader edits the annotation locally on C after crash and before replay sync!
            devC.liseurDb.annotationDao().upsert(
                devC.liseurDb.annotationDao().byId("ann-crash-bridge")!!.copy(
                    note = "Post-crash local edit on C",
                    updatedAt = (baseTime + 500_000L) * 1_000L,
                ),
            )
        }

        // Restart sync on C: replays A's compacted snapshot!
        assertEquals(SyncOutcome.Success, devC.changeEngine.sync().outcome)

        // Assert in BOTH variants:
        // 1. Step 0's resRefs-bridge settlement closed {fA, fB} as RESOLVED with resolution_fp = res1.fp!
        assertTrue(devC.driveDb.conflicts().openForAccount(PERM_ID).isEmpty())
        val settled = devC.driveDb.conflicts().get(PERM_ID, conflictBefore.conflictId)!!
        assertEquals(DriveConflict.STATE_RESOLVED, settled.state)
        assertEquals(res1.resolutionFp, settled.resolutionFp)

        // 2. Cursor advanced AFTER Tx 2 committed!
        val afterCursorSeq = devC.driveDb.cursors().get(PERM_ID, "dev-a", DriveWireCodec.DOMAIN_ANNOTATION)!!.appliedSeq
        assertTrue("Expected cursor to advance past $preSnapshotCursorSeq, got $afterCursorSeq", afterCursorSeq > preSnapshotCursorSeq)

        if (withPostCrashLocalEdit) {
            // 3b. Post-crash local edit was preserved and published with res1.fp in resRefs so A converges to it!
            assertEquals("Post-crash local edit on C", devC.liseurDb.annotationDao().byId("ann-crash-bridge")!!.note)
            assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
            assertEquals("Post-crash local edit on C", devA.liseurDb.annotationDao().byId("ann-crash-bridge")!!.note)
            assertTrue(devA.driveDb.conflicts().openForAccount(PERM_ID).isEmpty())
        } else {
            // 3a. Unedited Agreement replay kept finalNote cleanly!
            assertEquals(finalNote, devC.liseurDb.annotationDao().byId("ann-crash-bridge")!!.note)
        }
    }

    @Test
    fun `clean reinstall from compacted snapshots alone reconstructs synced domains and EPUB availability identically`() = runTest {
        val devA = createDevice(deviceId = "dev-a", compactionDeltaThreshold = 4)
        devA.connect()
        val baseTime = 1_745_500_000_000L

        // 1. Catalog + EPUB upload + archived second book
        val book1 = seedBook(
            devA,
            "hobbit.epub",
            "9780547928227",
            "The Hobbit",
            "J.R.R. Tolkien",
            fileSeriesName = "Middle-earth",
            fileSeriesIndex = 1.0,
            content = "EPUB-CONTENT-THE-HOBBIT-VERIFIED-BYTES",
        )
        val book2 = seedBook(
            devA,
            "silmarillion.epub",
            "9780618391110",
            "The Silmarillion",
            "J.R.R. Tolkien",
            content = "EPUB-CONTENT-SILMARILLION",
        )
        devA.liseurDb.bookDao().setArchived(book2.url, baseTime + 500L)
        // Seed explicit workAlias merge & reject records so all 12 domains are compacted and verified.
        val mergedFromShaKey = "sha:${"1".repeat(64)}"
        val rejectedShaKey = "sha:${"2".repeat(64)}"
        assertEquals(
            "isbn:9780547928227",
            devA.driveSync.workIdentity.confirmMerge(
                permissionId = PERM_ID,
                bookUrl = book1.url,
                keyA = "isbn:9780547928227",
                keyB = mergedFromShaKey,
                hlc = devA.changeEngine.nextHlc(PERM_ID),
            ),
        )
        devA.driveSync.workIdentity.rejectMerge(
            permissionId = PERM_ID,
            bookUrl = book2.url,
            keyA = "isbn:9780618391110",
            keyB = rejectedShaKey,
            hlc = devA.changeEngine.nextHlc(PERM_ID),
        )
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)

        // Upload book1's EPUB to Liseur/ folder.
        val queued = devA.driveSync.epubTransfers.queueSelectedBooks(PERM_ID, setOf(book1.url))
        assertEquals(1, queued)
        val uploadSummary = devA.driveSync.epubTransfers.uploadPending()
        assertEquals(1, uploadSummary.uploadedCount)

        // 2. Reading position + furthest position peak
        val posLocator = """{"href":"ch04.xhtml","locations":{"progression":0.5,"totalProgression":0.425},"type":"application/xhtml+xml"}"""
        val peakLocator = """{"href":"ch08.xhtml","locations":{"progression":0.2,"totalProgression":0.78},"type":"application/xhtml+xml"}"""
        devA.liseurDb.readingProgressDao().upsert(
            ReadingProgress(
                bookUrl = book1.url,
                locatorJson = posLocator,
                totalProgression = 0.425,
                updatedAt = baseTime + 2_000L,
                readAt = baseTime + 2_000L,
                status = ReadingStatus.READING.wireName,
                localRevision = 3L,
                positionRevision = 3L,
                statusRevision = 1L,
                peakProgression = 0.78,
                peakLocator = peakLocator,
                peakRevision = 2L,
                peakAt = baseTime + 1_500L,
                peakEdition = devA.liseurDb.workIdentityDao().fingerprint(book1.url)!!.sha256,
            ),
        )
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)

        // 3. Annotations (live highlight + note + bookmark, PLUS a deleted annotation tombstone)
        devA.liseurDb.annotationDao().upsert(
            BookAnnotation(
                id = "ann-hl", bookId = book1.url, kind = AnnotationKind.HIGHLIGHT.name,
                locatorJson = """{"href":"ch01.xhtml"}""", text = "In a hole", note = "Opening",
                tint = "YELLOW", chapter = "Chapter 1", totalProgression = 0.02,
                createdAt = baseTime + 100L, noteCreatedAt = baseTime + 101L,
                noteUpdatedAt = (baseTime + 102L) * 1_000L, updatedAt = (baseTime + 102L) * 1_000L,
            ),
        )
        devA.liseurDb.annotationDao().upsert(
            BookAnnotation(
                id = "ann-bn", bookId = book1.url, kind = AnnotationKind.BOOK_NOTE.name,
                locatorJson = "", text = null, note = "Whole-book reflection",
                tint = null, chapter = null, totalProgression = null,
                createdAt = baseTime + 110L, noteCreatedAt = baseTime + 110L,
                noteUpdatedAt = (baseTime + 110L) * 1_000L, updatedAt = (baseTime + 110L) * 1_000L,
            ),
        )
        devA.liseurDb.annotationDao().upsert(
            BookAnnotation(
                id = "ann-del", bookId = book1.url, kind = AnnotationKind.BOOKMARK.name,
                locatorJson = """{"href":"ch02.xhtml"}""", text = null, note = null,
                createdAt = baseTime + 120L, updatedAt = (baseTime + 120L) * 1_000L,
            ),
        )
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        devA.liseurDb.annotationDao().deleteById("ann-del")
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)

        // 4. Evaluations (rating + review)
        devA.liseurDb.bookEvaluationDao().edit(book1.url, PersonalEvaluation.RATING, "10", "The Hobbit", "J.R.R. Tolkien", baseTime + 300L)
        devA.liseurDb.bookEvaluationDao().edit(book1.url, PersonalEvaluation.REVIEW, "Timeless adventure", "The Hobbit", "J.R.R. Tolkien", baseTime + 301L)
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)

        // 5. Metadata overrides + Custom cover + Series override
        val metaRepoA = BookMetadataOverrideRepository(
            bookDao = devA.liseurDb.bookDao(),
            overrideDao = devA.liseurDb.bookMetadataOverrideDao(),
            coversDir = devA.coversDir,
            inTransaction = { work -> devA.liseurDb.withTransaction { work() } },
        )
        metaRepoA.applyTextEdits(
            book1.url,
            title = FieldEdit.Set("The Hobbit (Deluxe)"),
            author = FieldEdit.Set("Tolkien"),
            description = FieldEdit.Set("There and back again"),
        )
        assertNotNull(metaRepoA.coverFromBytes(book1.url, "CUSTOM-COVER-WEBP-BYTES-HOBBIT".toByteArray()))
        val expectedCoverSha = devA.liseurDb.bookDao().getByUrl(book1.url)!!.userCoverSha256
        assertNotNull(expectedCoverSha)
        devA.liseurDb.bookDao().setSeriesOverride(book1.url, "Tolkien Legendarium", 1.5, baseTime + 400L)
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)

        // 7. Reading sessions (multiple sessions so cross-device stats can be compared identically)
        devA.liseurDb.readingSessionDao().insert(
            ReadingSession(
                bookUrl = book1.url,
                startedAt = baseTime + 10_000L,
                endedAt = baseTime + 1_810_000L,
                lastCheckpointAt = baseTime + 1_810_000L,
                durationMs = 1_800_000L,
                startProgression = 0.0,
                endProgression = 0.25,
                idleMs = 15_000L,
            ),
        )
        devA.liseurDb.readingSessionDao().insert(
            ReadingSession(
                bookUrl = book1.url,
                startedAt = baseTime + 3_600_000L,
                endedAt = baseTime + 4_500_000L,
                lastCheckpointAt = baseTime + 4_500_000L,
                durationMs = 900_000L,
                startProgression = 0.25,
                endProgression = 0.425,
                idleMs = 0L,
            ),
        )
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)

        // Trigger additional deltas so >= 2 compactions run and ALL earlier deltas are pruned,
        // leaving compacted snapshots as the SOLE source of all early domains!
        for (i in 1..6) {
            devA.liseurDb.annotationDao().upsert(
                devA.liseurDb.annotationDao().byId("ann-bn")!!.copy(
                    note = "Whole-book reflection v$i",
                    updatedAt = (baseTime + 2_000L + i * 100L) * 1_000L,
                ),
            )
            assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        }

        val manifestA = server.decodeManifestFor("dev-a")!!
        assertNotNull(manifestA.snapshot)
        assertNotNull(manifestA.previousSnapshot)
        // Confirm early deltas (seq = 1..previousSnapshot.throughSeq) were pruned from Drive!
        val survivingDeltaSeqs = server.liveAppDataFiles()
            .filter { it.appProperties["kind"] == DriveFile.KIND_DELTA && it.appProperties["deviceId"] == "dev-a" }
            .mapNotNull { it.appProperties["seq"]?.toLongOrNull() }
        assertFalse("Seq 1 must be pruned before clean reinstall", 1L in survivingDeltaSeqs)

        // Confirm all 12 supported domains are represented in A's compacted snapshot!
        val snapshotDomains = manifestA.snapshot!!.parts
            .flatMap { ref ->
                DriveWireCodec.decodeSnapshotPart(server.rawBytes(ref.fileId)!!.toString(Charsets.UTF_8)).records
            }
            .map { it.d }
            .toSet()
        assertEquals(DriveWireCodec.SUPPORTED_DOMAIN_VERSIONS.keys, snapshotDomains)

        val statsA = computeStats(devA.liseurDb, baseTime + 10_000_000L)

        // --- FRESH PLAY INSTALLATION (Device D) connects from scratch! ---
        val devD = createDevice(deviceId = "dev-d-fresh")
        devD.connect()
        assertEquals(SyncOutcome.Success, devD.changeEngine.sync().outcome)

        val stub1 = "drive:isbn:9780547928227"
        val stub2 = "drive:isbn:9780618391110"

        // Verify workAlias merge & reject survived compaction and restored on Device D!
        assertEquals(
            "isbn:9780547928227",
            devD.driveSync.workIdentity.canonicalWorkKey(PERM_ID, mergedFromShaKey),
        )
        assertTrue(
            "Rejected workAlias pair must survive compaction and restore on Device D",
            devD.driveSync.workIdentity.isRejectedPair(PERM_ID, "isbn:9780618391110", rejectedShaKey),
        )

        // Verify catalog + EPUB availability + archived state
        val book1D = devD.liseurDb.bookDao().getByUrl(stub1)
        val book2D = devD.liseurDb.bookDao().getByUrl(stub2)
        assertNotNull(book1D)
        assertNotNull(book2D)
        assertEquals(DownloadState.REMOTE, book1D!!.downloadState)
        assertNull(book1D.remoteUuid)
        assertNotNull("Uploaded EPUB must be downloadable on reinstalled device", DriveCatalogSync.fileIdFromHref(book1D.downloadHref))
        assertEquals(baseTime + 500L, book2D!!.archivedAt)

        // Verify metadata overrides & custom cover on REMOTE catalog entry!
        assertEquals("The Hobbit (Deluxe)", book1D.title)
        assertEquals("Tolkien", book1D.author)
        assertEquals("There and back again", book1D.userDescription)
        assertTrue(book1D.coverOverridden)
        assertEquals(expectedCoverSha, book1D.userCoverSha256)
        assertNotNull(book1D.userCoverPath)
        assertTrue(File(book1D.userCoverPath!!).isFile)

        // Verify series override
        assertTrue(book1D.seriesOverridden)
        assertEquals("Tolkien Legendarium", book1D.userSeriesName)
        assertEquals(1.5, book1D.userSeriesIndex!!, 0.0001)

        // Verify reading position + furthest peak
        val progressD = devD.liseurDb.readingProgressDao().get(stub1)!!
        assertEquals(0.425, progressD.totalProgression!!, 0.0001)
        assertEquals(ReadingStatus.READING.wireName, progressD.status)
        val peaksD = devD.liseurDb.furthestPositionDao().forWork(DriveLibrarySync.accountPeerId(PERM_ID), "isbn:9780547928227")
        assertTrue(peaksD.any { kotlin.math.abs(it.progression - 0.78) < 0.0001 })

        // Verify annotations (live preserved, deleted absent)
        val hlD = devD.liseurDb.annotationDao().byId("ann-hl")
        val bnD = devD.liseurDb.annotationDao().byId("ann-bn")
        assertNotNull(hlD)
        assertEquals("Opening", hlD!!.note)
        assertEquals("YELLOW", hlD.tint)
        assertNotNull(bnD)
        assertEquals("Whole-book reflection v6", bnD!!.note)
        assertNull("Deleted annotation tombstone must keep ann-del absent", devD.liseurDb.annotationDao().byId("ann-del"))

        // Verify evaluations
        val ratingD = devD.liseurDb.bookEvaluationDao().get(stub1, PersonalEvaluation.RATING)
        val reviewD = devD.liseurDb.bookEvaluationDao().get(stub1, PersonalEvaluation.REVIEW)
        assertEquals("10", ratingD?.value)
        assertEquals("Timeless adventure", reviewD?.value)

        // Verify reading sessions & identical local cross-device statistics!
        val sessionsD = devD.liseurDb.readingSessionDao().allOnce()
        assertEquals(2, sessionsD.size)
        assertTrue(sessionsD.all { it.originDeviceId == "dev-a" && it.importedAt == null })
        val statsD = computeStats(devD.liseurDb, baseTime + 10_000_000L)
        assertEquals(statsA.totalMs, statsD.totalMs)
        assertEquals(2_700_000L, statsD.totalMs)

        // Verify on-demand EPUB download succeeds with SHA-256 verification!
        val downloadOutcome = devD.driveSync.epubTransfers.downloadBook(stub1)
        assertTrue("Expected Downloaded outcome, got $downloadOutcome", downloadOutcome is DriveEpubDownloadOutcome.Downloaded)
        val downloadedUri = (downloadOutcome as DriveEpubDownloadOutcome.Downloaded).localUri
        assertEquals("EPUB-CONTENT-THE-HOBBIT-VERIFIED-BYTES", File(java.net.URI(downloadedUri)).readText())
    }

    @Test
    fun `reordered and duplicate batches apply contiguously and idempotently without double counting`() = runTest {
        val devA = createDevice(deviceId = "dev-a")
        val devB = createDevice(deviceId = "dev-b")
        devA.connect()
        devB.connect()

        val baseTime = 1_745_600_000_000L
        val bookA = seedBook(devA, "order.epub", "9780141439518", "Pride and Prejudice", "Jane Austen")
        // Seq 1: catalog + session 1
        devA.liseurDb.readingSessionDao().insert(
            ReadingSession(
                bookUrl = bookA.url,
                startedAt = baseTime,
                endedAt = baseTime + 600_000L,
                lastCheckpointAt = baseTime + 600_000L,
                durationMs = 600_000L,
                startProgression = 0.0,
                endProgression = 0.1,
                idleMs = 0L,
            ),
        )
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome) // seq = 1

        // Seq 2: annotation + session 2
        devA.liseurDb.annotationDao().upsert(
            BookAnnotation(
                id = "ann-seq2", bookId = bookA.url, kind = AnnotationKind.NOTE.name,
                locatorJson = """{"href":"ch01.xhtml"}""", text = "Truth universally acknowledged",
                note = "From seq 2", createdAt = baseTime + 2_000L, updatedAt = (baseTime + 2_000L) * 1_000L,
            ),
        )
        devA.liseurDb.readingSessionDao().insert(
            ReadingSession(
                bookUrl = bookA.url,
                startedAt = baseTime + 700_000L,
                endedAt = baseTime + 1_300_000L,
                lastCheckpointAt = baseTime + 1_300_000L,
                durationMs = 600_000L,
                startProgression = 0.1,
                endProgression = 0.2,
                idleMs = 0L,
            ),
        )
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome) // seq = 2

        // Reordered delivery: hide seq 1 so B ONLY sees seq 2 (gap!) -> B MUST wait at cursor 0!
        server.hideDeltaSeq("dev-a", 1L)
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        assertNull(devB.liseurDb.annotationDao().byId("ann-seq2"))
        assertEquals(0L, devB.driveDb.cursors().get(PERM_ID, "dev-a", DriveWireCodec.DOMAIN_ANNOTATION)?.appliedSeq ?: 0L)

        // Unhide seq 1 -> B applies seq 1 THEN seq 2 in contiguous order!
        server.unhideAll()
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync(forceManifestRescan = true).outcome)
        assertEquals("From seq 2", devB.liseurDb.annotationDao().byId("ann-seq2")!!.note)
        assertEquals(2L, devB.driveDb.cursors().get(PERM_ID, "dev-a", DriveWireCodec.DOMAIN_ANNOTATION)!!.appliedSeq)
        assertEquals(2, devB.liseurDb.readingSessionDao().allOnce().size)

        // Duplicate delivery: reset B's cursors & startPageToken and replay seq 1 + seq 2 -> strictly idempotent!
        devB.driveDb.withTransaction {
            for (c in devB.driveDb.cursors().forDevice(PERM_ID, "dev-a")) {
                devB.driveDb.cursors().upsert(c.copy(appliedSeq = 0L))
            }
            devB.driveDb.accounts().updateStartPageToken(PERM_ID, null)
        }
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        assertEquals(2, devB.liseurDb.readingSessionDao().allOnce().size)
        assertEquals(1_200_000L, devB.liseurDb.readingSessionDao().allOnce().sumOf { it.durationMs })
    }

    @Test
    fun `clock skew preserves intentional backward move and furthest-position reset drops stale peaks`() = runTest {
        verifyClockSkewReread(3_600_000L)
    }

    @Test
    fun `a clamped read time on the receiving device preserves the publishers reread`() = runTest {
        verifyClockSkewReread(-3_600_000L)
    }

    private suspend fun verifyClockSkewReread(clockOffset: Long) {
        val clockA = AtomicLong(1_745_700_000_000L)
        val clockB = AtomicLong(clockA.get() + clockOffset)
        val devA = createDevice(deviceId = "dev-a", clock = { clockA.getAndIncrement() })
        val devB = createDevice(deviceId = "dev-b", clock = { clockB.getAndIncrement() })
        devA.connect()
        devB.connect()

        val bookA = seedBook(devA, "clock.epub", "9780060850524", "Brave New World", "Aldous Huxley")
        val sha = devA.liseurDb.workIdentityDao().fingerprint(bookA.url)!!.sha256

        // 1. A reads to 50% with furthest peak at 80%; B pulls and agrees at 50% + sees 80% peak.
        devA.liseurDb.readingProgressDao().upsert(
            ReadingProgress(
                bookUrl = bookA.url,
                locatorJson = """{"href":"ch05.xhtml","locations":{"totalProgression":0.5}}""",
                totalProgression = 0.5,
                updatedAt = clockA.get(),
                readAt = clockA.get(),
                status = ReadingStatus.READING.wireName,
                localRevision = 1L,
                positionRevision = 1L,
                statusRevision = 1L,
                peakProgression = 0.8,
                peakLocator = """{"href":"ch08.xhtml","locations":{"totalProgression":0.8}}""",
                peakRevision = 5L,
                peakAt = clockA.get(),
                peakEdition = sha,
            ),
        )
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)

        val stubB = "drive:isbn:9780060850524"
        assertEquals(0.5, devB.liseurDb.readingProgressDao().get(stubB)!!.totalProgression!!, 0.0001)
        assertEquals(
            1,
            devB.liseurDb.furthestPositionDao().forWork(DriveLibrarySync.accountPeerId(PERM_ID), "isbn:9780060850524").size,
        )

        // 2. Device A intentionally moves BACKWARD from agreed 50% -> 20% while B is untouched.
        devA.liseurDb.readingProgressDao().upsert(
            devA.liseurDb.readingProgressDao().get(bookA.url)!!.copy(
                locatorJson = """{"href":"ch02.xhtml","locations":{"totalProgression":0.2}}""",
                totalProgression = 0.2,
                updatedAt = clockA.addAndGet(5_000L),
                readAt = clockA.get(),
                localRevision = 2L,
                positionRevision = 2L,
            ),
        )
        // B previously agreed at 30%. Its newer echo still identifies A's published 50%.
        devA.liseurDb.syncPeerStateDao().settle(
            bookUrl = bookA.url,
            peerId = "${DriveLibrarySync.accountPeerId(PERM_ID)}/dev-b",
            ackedRevision = 0,
            progression = 0.3,
            status = ReadingStatus.READING.wireName,
            now = clockA.get(),
        )
        // A retry starts with an unpublished outgoing head and B's echo still pending.
        val pending = devA.driveSync.positionSync.collectDirtyRecords(PERM_ID, "dev-a") {
            devA.changeEngine.nextHlc(PERM_ID)
        }
        assertTrue(pending.records.any { it.d == DriveWireCodec.DOMAIN_POSITION })
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)

        // B MUST pull the intentional backward move to 20% despite B's skewed clock.
        assertEquals(0.2, devB.liseurDb.readingProgressDao().get(stubB)!!.totalProgression!!, 0.0001)

        // 3. Device A triggers explicit furthest-position reset -> deletes peaks <= floor on B!
        val previewA = devA.driveSync.positionSync.previewKnownBook(bookA.url)
        val resetDest = requireNotNull(
            (previewA as? com.chmouel.liseur.data.remote.PreviewOutcome.Ready)?.preview?.furthest,
        ) { "Expected furthest destination in previewA=$previewA" }
        assertEquals(
            ResolveOutcome.Done,
            devA.driveSync.positionSync.forgetFurthestPosition(bookA.url, resetDest, uptoSeq = 5L),
        )
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        val peersAfterReset = devB.liseurDb.furthestPositionDao()
            .forWork(DriveLibrarySync.accountPeerId(PERM_ID), "isbn:9780060850524")
        val resetFloorOnB = devB.driveSync.positionSync.getPersistedFloor(PERM_ID, "isbn:9780060850524", "dev-a")
        assertTrue(
            "Furthest reset must delete peaks <= floor on B and keep only the post-reset peak",
            peersAfterReset.all { it.seq > resetFloorOnB } && peersAfterReset.size == 1,
        )

        // Late-arriving stale peak from A with seq <= floor MUST be dropped on B;
        // a new peak with seq = floor + 1 MUST survive.
        val floorOnB = devB.driveSync.positionSync.getPersistedFloor(PERM_ID, "isbn:9780060850524", "dev-a")
        assertTrue("Reset must persist a non-zero floor for dev-a", floorOnB > 0L)

        val stalePeak = DriveWireCodec.putRecord(
            domain = DriveWireCodec.DOMAIN_FURTHEST,
            key = DrivePositionSync.peakRecordKey("isbn:9780060850524", sha, "dev-a"),
            hlc = "0017457000900-0001-dev-a",
            bodyMap = DriveWireCodec.encodeFurthestBody(
                DriveFurthestBody.Peak(
                    workKey = "isbn:9780060850524",
                    editionSha = sha,
                    deviceId = "dev-a",
                    seq = floorOnB,
                    progression = 0.85,
                    locatorJson = """{"href":"ch09.xhtml"}""",
                    coverage = null,
                    peakAt = clockA.get(),
                ),
            ),
        )
        devB.driveSync.positionSync.applyRemoteFurthest(PERM_ID, "dev-b", stalePeak, "dev-a", 99L)
        assertEquals(
            "Stale peak with seq <= floor must be ignored",
            peersAfterReset,
            devB.liseurDb.furthestPositionDao().forWork(DriveLibrarySync.accountPeerId(PERM_ID), "isbn:9780060850524"),
        )

        val freshPeak = DriveWireCodec.putRecord(
            domain = DriveWireCodec.DOMAIN_FURTHEST,
            key = DrivePositionSync.peakRecordKey("isbn:9780060850524", sha, "dev-a"),
            hlc = "0017457001000-0001-dev-a",
            bodyMap = DriveWireCodec.encodeFurthestBody(
                DriveFurthestBody.Peak(
                    workKey = "isbn:9780060850524",
                    editionSha = sha,
                    deviceId = "dev-a",
                    seq = floorOnB + 1L,
                    progression = 0.35,
                    locatorJson = """{"href":"ch03.xhtml"}""",
                    coverage = null,
                    peakAt = clockA.get(),
                ),
            ),
        )
        devB.driveSync.positionSync.applyRemoteFurthest(PERM_ID, "dev-b", freshPeak, "dev-a", 100L)
        val afterFresh = devB.liseurDb.furthestPositionDao().forWork(DriveLibrarySync.accountPeerId(PERM_ID), "isbn:9780060850524")
        assertEquals(1, afterFresh.size)
        assertEquals(0.35, afterFresh.single().progression, 0.0001)
    }

    @Test
    fun `a compacted reread carries the position the offline publisher last sent`() = runTest {
        verifyCompactedHandoff(interruptPublication = false)
    }

    @Test
    fun `competing moves after an interrupted handoff use the newer writer agreement`() = runTest {
        verifyCompactedHandoff(interruptPublication = true)
    }

    private suspend fun verifyCompactedHandoff(interruptPublication: Boolean) {
        val a = createDevice(deviceId = "dev-a")
        val b = createDevice(deviceId = "dev-b", compactionDeltaThreshold = 1)
        a.connect()
        b.connect()
        val book = seedBook(a, "reread.epub", "9780060850524", "Brave New World", "Aldous Huxley")
        val stub = "drive:isbn:9780060850524"
        suspend fun read(device: Phase6Device, url: String, progression: Double) {
            val dao = device.liseurDb.readingProgressDao()
            val old = dao.get(url) ?: ReadingProgress(bookUrl = url, locatorJson = "{}", totalProgression = null, updatedAt = 0)
            dao.upsert(old.copy(
                locatorJson = """{"href":"chapter.xhtml","locations":{"totalProgression":$progression}}""",
                totalProgression = progression,
                localRevision = old.localRevision + 1,
                positionRevision = old.localRevision + 1,
                lastMoveRevision = null,
                updatedAt = old.updatedAt + 1,
                readAt = old.updatedAt + 1,
                status = ReadingStatus.READING.wireName,
            ))
        }

        read(a, book.url, 0.3)
        assertEquals(SyncOutcome.Success, a.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, b.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, a.changeEngine.sync().outcome)
        read(a, book.url, 0.7)
        assertEquals(SyncOutcome.Success, a.changeEngine.sync().outcome)
        val progressB = b.liseurDb.readingProgressDao()
        progressB.openBooks.enter(stub)
        try {
            assertEquals(SyncOutcome.Success, b.changeEngine.sync().outcome)
            assertEquals(0.3, progressB.get(stub)!!.totalProgression!!, 0.0001)
            assertEquals(
                ResolveOutcome.Done,
                b.driveSync.positionSync.takeRemotePosition(
                    stub, progressB.get(stub)!!.localRevision,
                    expectedAccountKey = "${DriveLibrarySync.accountPeerId(PERM_ID)}/dev-a",
                ),
            )
        } finally {
            progressB.openBooks.leave(stub)
        }
        assertEquals(0.7, progressB.get(stub)!!.totalProgression!!, 0.0001)
        // A third reader agrees at the same place before B's next publication.
        val c = createDevice(deviceId = "dev-c")
        c.connect()
        assertEquals(SyncOutcome.Success, c.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, b.changeEngine.sync().outcome)
        val agreements = b.liseurDb.syncPeerStateDao().drivePositionAgreements(stub, DriveLibrarySync.accountPeerId(PERM_ID))
        assertEquals(setOf("dev-a", "dev-c"), agreements.map { it.writer }.toSet())
        val progressA = a.liseurDb.readingProgressDao()
        val previous = progressA.get(book.url)!!
        progressA.upsert(previous.copy(
            updatedAt = previous.updatedAt + 1,
            localRevision = previous.localRevision + 1,
            statusRevision = previous.localRevision + 1,
        ))
        progressA.recordLocal(
            bookUrl = book.url, locatorJson = """{"locations":{"totalProgression":0.70},"href":"chapter.xhtml"}""",
            progression = previous.totalProgression,
            readingSecondsPerPosition = null, readingPaceSamples = null, readingPaceElapsedMs = null,
            readingPaceEvidence = null, status = previous.status, updatedAt = previous.updatedAt + 2,
        )
        val checkpoint = progressA.get(book.url)!!
        assertTrue(checkpoint.positionRevision > previous.positionRevision)
        assertEquals(previous.positionRevision, checkpoint.lastMoveRevision)
        server.hideOtherDeviceDeltasFor("dev-a")
        assertEquals(SyncOutcome.Success, a.changeEngine.sync().outcome)
        server.unhideAll()
        read(b, stub, 0.2)
        val compacted = b.changeEngine.sync()
        assertTrue(compacted.compacted)
        assertTrue(compacted.prunedDeltaCount > 0)
        if (interruptPublication) {
            // Apply the position from B's snapshot and interrupt before A's outbound phase.
            val head = b.driveDb.recordStates().get(PERM_ID, DriveWireCodec.DOMAIN_POSITION, "isbn:9780060850524/dev-b")!!
            val remote = DriveWireRecord(
                d = head.domain, k = head.recordKey, op = head.versionOp, hlc = head.lastHlc,
                fp = head.versionFp, body = JSONObject(head.bodyJson!!),
            )
            a.driveSync.positionSync.applyRemotePosition(PERM_ID, "dev-a", remote, "dev-b", 3)
            assertEquals(0.2, progressA.get(book.url)!!.totalProgression!!, 0.0001)
            read(a, book.url, 0.7)
            read(b, stub, 0.4)
            assertEquals(SyncOutcome.Success, b.changeEngine.sync().outcome)
            assertEquals(SyncOutcome.Success, a.changeEngine.sync().outcome)
            assertEquals(0.7, progressA.get(book.url)!!.totalProgression!!, 0.0001)
        } else {
            assertEquals(SyncOutcome.Success, a.changeEngine.sync().outcome)
            assertEquals(0.2, progressA.get(book.url)!!.totalProgression!!, 0.0001)

            // Both readers independently revisit the same anchor. Only B sees their agreement.
            assertEquals(SyncOutcome.Success, b.changeEngine.sync().outcome)
            val key = "isbn:9780060850524/dev-a"
            val states = a.driveDb.recordStates()
            val oldPublished = states.get(PERM_ID, DriveWireCodec.DOMAIN_POSITION, key)!!
            read(a, book.url, 0.7)
            read(b, stub, 0.7)
            assertEquals(SyncOutcome.Success, a.changeEngine.sync().outcome)

            // Restore the durable state between uploading A's batch and acknowledging it locally.
            val uploaded = a.driveDb.outbox().forAccount(PERM_ID).maxBy { it.seq }
            a.driveDb.outbox().upsert(uploaded.copy(state = DriveOutbox.STATE_UPLOADED))
            val current = states.get(PERM_ID, DriveWireCodec.DOMAIN_POSITION, key)!!
            states.upsert(current.copy(publishedFp = oldPublished.publishedFp, publishedPositionJson = oldPublished.publishedPositionJson))

            assertEquals(SyncOutcome.Success, b.changeEngine.sync().outcome)
            read(b, stub, 0.2)
            assertTrue(b.changeEngine.sync().compacted)
            assertEquals(SyncOutcome.Success, a.changeEngine.sync().outcome)
            assertEquals(0.2, progressA.get(book.url)!!.totalProgression!!, 0.0001)

            // A publishes its return to 30% before seeing B's independent reread from 70% to 20%.
            read(a, book.url, 0.7)
            assertEquals(SyncOutcome.Success, a.changeEngine.sync().outcome)
            assertEquals(SyncOutcome.Success, b.changeEngine.sync().outcome)
            read(b, stub, 0.2)
            read(a, book.url, 0.3)
            server.hideOtherDeviceDeltasFor("dev-a")
            assertEquals(SyncOutcome.Success, a.changeEngine.sync().outcome)
            server.hideOtherDeviceDeltasFor("dev-b")
            assertEquals(SyncOutcome.Success, b.changeEngine.sync().outcome)
            server.unhideAll()
            assertEquals(SyncOutcome.Success, a.changeEngine.sync().outcome)
            assertEquals(0.3, progressA.get(book.url)!!.totalProgression!!, 0.0001)
        }
    }

    @Test
    fun `unsupported schemaVersion pauses remote device stream with upgrade notice without downloading deltas, while unsupported domain pauses only that domain`() = runTest {
        val devB = createDevice(deviceId = "dev-b")
        devB.connect()

        // 1. Remote device X advertises unsupported envelope `schemaVersion = 99`.
        server.injectRemoteManifest(
            DriveManifest(
                schemaVersion = 99,
                deviceId = "dev-future-stream",
                deviceLabel = "Pixel 12 Ultra",
                appVersionCode = 999,
                updatedHlc = "0017458000000-0001-dev-future-stream",
                domains = DriveWireCodec.SUPPORTED_DOMAIN_VERSIONS,
            ),
        )
        val futureDeltaId = server.injectRemoteDelta(
            deviceId = "dev-future-stream",
            seq = 1L,
            createdHlc = "0017458000001-0001-dev-future-stream",
            records = emptyList(),
            schemaVersion = 99,
        )

        // 2. Remote device Y advertises supported envelope `schemaVersion = 1`, supported `catalog = 1`,
        //    and unsupported `annotation = 2`.
        val catalogBody = DriveCatalogBody(
            workKey = "isbn:9780547928227",
            title = "The Hobbit",
            author = "J.R.R. Tolkien",
            identifiers = listOf(DriveCatalogIdentifier("isbn", "9780547928227")),
            editions = emptyList(),
            fileSeriesName = null,
            fileSeriesIndex = null,
            addedAt = 1_745_800_000_000L,
            archivedAt = null,
            updatedAt = 1_745_800_000_000L,
        )
        val catalogRec = DriveWireCodec.putRecord(
            domain = DriveWireCodec.DOMAIN_CATALOG,
            key = catalogBody.workKey,
            hlc = "0017458000010-0001-dev-future-domain",
            bodyMap = DriveWireCodec.encodeCatalogBody(catalogBody),
        )
        val annBody = DriveAnnotationBody(
            id = "ann-future-v2", workKey = catalogBody.workKey, editionSha = null,
            kind = AnnotationKind.NOTE.name, locatorJson = """{"href":"ch01.xhtml"}""",
            text = "Future", note = "Requires v2", tint = null, chapter = null,
            totalProgression = null, createdAt = 1_745_800_000_000L,
            noteCreatedAt = null, noteUpdatedAt = null, updatedAt = 1_745_800_000_000_000L,
        )
        val annRec = DriveWireCodec.putRecordWithFp(
            domain = DriveWireCodec.DOMAIN_ANNOTATION,
            key = annBody.id,
            hlc = "0017458000011-0001-dev-future-domain",
            fp = DriveWireCodec.annotationContentFp(annBody),
            bodyMap = DriveWireCodec.encodeAnnotationBody(annBody),
        )
        server.injectRemoteManifest(
            DriveManifest(
                schemaVersion = 1,
                deviceId = "dev-future-domain",
                deviceLabel = "Future Tablet",
                appVersionCode = 500,
                updatedHlc = "0017458000012-0001-dev-future-domain",
                domains = DriveWireCodec.SUPPORTED_DOMAIN_VERSIONS + (DriveWireCodec.DOMAIN_ANNOTATION to 2),
            ),
        )
        server.injectRemoteDelta(
            deviceId = "dev-future-domain",
            seq = 1L,
            createdHlc = "0017458000012-0001-dev-future-domain",
            records = listOf(catalogRec, annRec),
            domains = mapOf(DriveWireCodec.DOMAIN_CATALOG to 1, DriveWireCodec.DOMAIN_ANNOTATION to 2),
        )

        val run = devB.changeEngine.sync()
        assertEquals(SyncOutcome.Success, run.outcome)
        assertTrue("Expected pausedBySchemaVersion = true", run.pausedBySchemaVersion)

        // Device X's stream cursor is paused at 99 AND its delta was NEVER downloaded!
        val streamCursorX = devB.driveDb.cursors().get(PERM_ID, "dev-future-stream", DriveWireCodec.STREAM_PAUSE_DOMAIN)
        assertEquals(99, streamCursorX?.pausedSchemaVersion)
        assertFalse("Unsupported schemaVersion stream delta must NOT be downloaded", futureDeltaId in server.downloadedFileIds)

        // Device Y's `catalog` imported cleanly while ONLY its `annotation` domain stayed paused at version 2!
        assertNotNull(devB.liseurDb.bookDao().getByUrl("drive:isbn:9780547928227"))
        assertNull(devB.liseurDb.annotationDao().byId("ann-future-v2"))
        assertEquals(1L, devB.driveDb.cursors().get(PERM_ID, "dev-future-domain", DriveWireCodec.DOMAIN_CATALOG)!!.appliedSeq)
        val annCursorY = devB.driveDb.cursors().get(PERM_ID, "dev-future-domain", DriveWireCodec.DOMAIN_ANNOTATION)!!
        assertEquals(2, annCursorY.pausedSchemaVersion)
        assertEquals(0L, annCursorY.appliedSeq)

        // Upgrade notice flow exposes both paused cursors cleanly for Settings UI.
        val pausedCursors = devB.driveDb.cursors().observePausedForAccount(PERM_ID).first()
        assertTrue(pausedCursors.any { it.deviceId == "dev-future-stream" && it.domain == DriveWireCodec.STREAM_PAUSE_DOMAIN })
        assertTrue(pausedCursors.any { it.deviceId == "dev-future-domain" && it.domain == DriveWireCodec.DOMAIN_ANNOTATION })
    }

    @Test
    fun `pruned delta and pruned snapshot part HTTP 404 trigger manifest refresh and compacted snapshot fallback`() = runTest {
        val devA = createDevice(deviceId = "dev-a", compactionDeltaThreshold = 3)
        val devB = createDevice(deviceId = "dev-b")
        devA.connect()
        devB.connect()

        val bookA = seedBook(devA, "fallback.epub", "9780441172719", "Dune", "Frank Herbert")
        val ann = BookAnnotation(
            id = "ann-404", bookId = bookA.url, kind = AnnotationKind.NOTE.name,
            locatorJson = """{"href":"ch01.xhtml"}""", text = "Spice", note = "v1",
            createdAt = 1_000L, updatedAt = 1_000_000L,
        )
        devA.liseurDb.annotationDao().upsert(ann)
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome) // seq 1
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome) // B at seq 1

        // Capture A's stale pre-compaction manifest (snapshot = null) and seq 2 metadata before A compacts.
        val manifestFileIdA = devA.driveDb.accounts().get(PERM_ID)!!.manifestFileId!!
        val stalePreCompactionManifestBytes = server.rawBytes(manifestFileIdA)!!.copyOf()
        devA.liseurDb.annotationDao().upsert(ann.copy(note = "v2", updatedAt = 2_000_000L))
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome) // seq 2
        val seq2File = server.liveAppDataFiles().first {
            it.appProperties["kind"] == DriveFile.KIND_DELTA &&
                it.appProperties["deviceId"] == "dev-a" &&
                it.appProperties["seq"] == "2"
        }

        // A performs edits v3..v9 -> 3 compactions (at seq 3, 6, 9), pruning seq 1..6 and S_1!
        var staleS1ManifestBytes: ByteArray? = null
        for (i in 3..9) {
            devA.liseurDb.annotationDao().upsert(ann.copy(note = "v$i", updatedAt = i * 1_000_000L))
            assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
            if (i == 3) {
                staleS1ManifestBytes = server.rawBytes(manifestFileIdA)!!.copyOf()
            }
        }
        assertNotNull(staleS1ManifestBytes)
        assertNull("seq 2 should be pruned from Fake Drive", server.rawBytes(seq2File.id))

        // 1. Pruned delta 404 test: serve A's stale pre-compaction manifest ONCE while B holds stale seq 2,
        //    so B attempts to download pruned seq 2 -> HTTP 404 -> refreshes manifest -> ingests S_3 -> v9!
        devB.driveDb.files().upsert(
            DriveFile(
                permissionId = PERM_ID,
                fileId = seq2File.id,
                name = seq2File.name,
                kind = DriveFile.KIND_DELTA,
                deviceId = "dev-a",
                seq = 2L,
            ),
        )
        server.advanceStartTokenForNoChanges(devB)
        server.serveStaleBytesOnce(manifestFileIdA, stalePreCompactionManifestBytes)
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        assertEquals("v9", devB.liseurDb.annotationDao().byId("ann-404")!!.note)

        // 2. Pruned snapshot part 404 test: fresh Device C gets stale S_1 manifest ONCE (whose parts were pruned
        //    during compaction 3) -> HTTP 404 on S_1 part -> refreshes manifest -> ingests S_3 -> v9!
        val devC = createDevice(deviceId = "dev-c-snap404")
        devC.connect()
        server.serveStaleBytesOnce(manifestFileIdA, staleS1ManifestBytes!!)
        assertEquals(SyncOutcome.Success, devC.changeEngine.sync().outcome)
        assertEquals("v9", devC.liseurDb.annotationDao().byId("ann-404")!!.note)
    }

    @Test
    fun `competing offline resolution vs subsequent local edit preserves edit without silent overwrite`() = runTest {
        val devA = createDevice(deviceId = "dev-a")
        val devB = createDevice(deviceId = "dev-b")
        devA.connect()
        devB.connect()

        val bookA = seedBook(devA, "compete.epub", "9780441172719", "Dune", "Frank Herbert")
        val ann0 = BookAnnotation(
            id = "ann-compete", bookId = bookA.url, kind = AnnotationKind.NOTE.name,
            locatorJson = """{"href":"ch01.xhtml"}""", text = "Litany", note = "f0",
            createdAt = 1_000L, updatedAt = 1_000_000L,
        )
        devA.liseurDb.annotationDao().upsert(ann0)
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)

        // Create {fA, fB} conflict on both A and B.
        devA.liseurDb.annotationDao().upsert(ann0.copy(note = "fA", updatedAt = 2_000_000L))
        devB.liseurDb.annotationDao().upsert(
            devB.liseurDb.annotationDao().byId("ann-compete")!!.copy(note = "fB", updatedAt = 2_100_000L),
        )
        server.hideOtherDeviceDeltasFor("dev-a")
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        server.hideOtherDeviceDeltasFor("dev-b")
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        server.unhideAll()
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)

        // Offline: A resolves as resA (KEEP_LOCAL = fA) AND THEN makes a subsequent edit fNew!
        devA.driveSync.resolveConflicts(
            devA.driveDb.conflicts().openForAccount(PERM_ID),
            DriveConflictChoice.KEEP_LOCAL,
            syncAfter = false,
        )
        server.hideOtherDeviceDeltasFor("dev-a")
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        devA.liseurDb.annotationDao().upsert(ann0.copy(note = "fNew-after-resA", updatedAt = 5_000_000L))
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)

        // B (offline, with a strictly higher HLC) resolves {fA, fB} as resB (DELETE)!
        devB.clockRef.addAndGet(60_000L)
        devB.driveSync.resolveConflicts(
            devB.driveDb.conflicts().openForAccount(PERM_ID),
            DriveConflictChoice.DELETE,
            syncAfter = false,
        )
        server.hideOtherDeviceDeltasFor("dev-b")
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        server.unhideAll()

        // A pulls B's higher-HLC resB: A MUST NOT silently overwrite fNew-after-resA!
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        assertEquals("fNew-after-resA", devA.liseurDb.annotationDao().byId("ann-compete")!!.note)
        val newConflictsA = devA.driveDb.conflicts().openForAccount(PERM_ID)
        assertEquals(1, newConflictsA.size)
        assertEquals(DriveConflict.KIND_DELETE_EDIT, newConflictsA.single().kind)
    }

    @Test
    fun `byte-size compaction threshold triggers compaction and interrupted pruning retries cleanly on next sync`() = runTest {
        val devA = createDevice(
            deviceId = "dev-a",
            compactionDeltaThreshold = 100, // high count threshold so byte threshold triggers first
            compactionBytesThreshold = 1_500L,
        )
        devA.connect()

        val bookA = seedBook(devA, "bytes.epub", "9780441172719", "Dune", "Frank Herbert")
        val ann = BookAnnotation(
            id = "ann-bytes", bookId = bookA.url, kind = AnnotationKind.NOTE.name,
            locatorJson = """{"href":"ch01.xhtml"}""", text = "Long excerpt " + "x".repeat(400),
            note = "Initial", createdAt = 1_000L, updatedAt = 1_000_000L,
        )
        devA.liseurDb.annotationDao().upsert(ann)
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)

        // Fail the next 2 deleteFile calls during compaction 2 so pruning is interrupted mid-flight!
        var compactions = 0
        var editIdx = 0
        while (compactions < 2 && editIdx < 20) {
            editIdx++
            if (compactions == 1) {
                server.failNextDeletes(2)
            }
            devA.liseurDb.annotationDao().upsert(
                ann.copy(note = "Large edit #$editIdx " + "y".repeat(600), updatedAt = (1_000L + editIdx) * 1_000L),
            )
            val run = devA.changeEngine.sync()
            assertEquals(SyncOutcome.Success, run.outcome)
            if (run.compacted) compactions++
        }
        assertEquals("Expected byte threshold to trigger 2 compactions well below 100 deltas", 2, compactions)

        val prevSnapSeq = server.decodeManifestFor("dev-a")!!.previousSnapshot!!.throughSeq
        // Some deltas <= prevSnapSeq survived because deleteFile failed transiently.
        val unprunedBeforeRetry = server.liveAppDataFiles().count {
            it.appProperties["kind"] == DriveFile.KIND_DELTA &&
                it.appProperties["deviceId"] == "dev-a" &&
                (it.appProperties["seq"]?.toLongOrNull() ?: Long.MAX_VALUE) <= prevSnapSeq
        }
        assertTrue("Expected interrupted prune to leave unpruned deltas before retry", unprunedBeforeRetry > 0)

        // Next sync (even with ZERO new edits!) drains the interrupted prunes cleanly!
        server.failNextDeletes(0)
        val drainRun = devA.changeEngine.sync()
        assertEquals(SyncOutcome.Success, drainRun.outcome)
        assertTrue("Expected interrupted deltas to be pruned on retry", drainRun.prunedDeltaCount >= unprunedBeforeRetry)

        val unprunedAfterRetry = server.liveAppDataFiles().count {
            it.appProperties["kind"] == DriveFile.KIND_DELTA &&
                it.appProperties["deviceId"] == "dev-a" &&
                (it.appProperties["seq"]?.toLongOrNull() ?: Long.MAX_VALUE) <= prevSnapSeq
        }
        assertEquals(0, unprunedAfterRetry)
    }



    @Test
    fun `failure mid-multipart snapshot upload followed by retry reuses uploaded parts and leaves zero orphan snapshot parts`() = runTest {
        val maxPartBytes = 1_300
        val devA = createDevice(
            deviceId = "dev-a",
            compactionDeltaThreshold = 4,
            compactionMaxPartBytes = maxPartBytes,
        )
        devA.connect()
        val bookA = seedBook(devA, "multipart-fail.epub", "9780451524935", "1984", "George Orwell")
        val baseTime = 1_746_100_000_000L

        // Seed 3 small distinct annotations across 3 deltas so the snapshot splits into >= 3 parts.
        for (i in 1..3) {
            devA.liseurDb.annotationDao().upsert(
                BookAnnotation(
                    id = "ann-mp-$i",
                    bookId = bookA.url,
                    kind = AnnotationKind.NOTE.name,
                    locatorJson = """{"href":"ch0$i.xhtml"}""",
                    text = "Quote #$i " + "a".repeat(120),
                    note = "Note #$i " + "b".repeat(120),
                    createdAt = baseTime + i * 100L,
                    updatedAt = (baseTime + i * 100L) * 1_000L,
                ),
            )
            assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        }

        // 4th delta hits threshold = 4; inject failure on the 2nd snapshot part upload!
        devA.liseurDb.annotationDao().upsert(
            BookAnnotation(
                id = "ann-mp-4",
                bookId = bookA.url,
                kind = AnnotationKind.NOTE.name,
                locatorJson = """{"href":"ch04.xhtml"}""",
                text = "Quote #4 " + "a".repeat(120),
                note = "Note #4 " + "b".repeat(120),
                createdAt = baseTime + 400L,
                updatedAt = (baseTime + 400L) * 1_000L,
            ),
        )
        server.failSnapshotUploadOnCall(2)
        val failedRun = devA.changeEngine.sync()
        assertTrue("Expected offline failure on mid-multipart upload", failedRun.outcome is SyncOutcome.Failure)
        assertNull("Manifest must not publish snapshot before all parts upload", server.decodeManifestFor("dev-a")?.snapshot)
        assertEquals(0L, devA.driveDb.accounts().get(PERM_ID)!!.snapshotThroughSeq)

        val partialUploadedFiles = server.liveSnapshotFilesFor("dev-a")
        assertEquals("Exactly 1 part should have uploaded before part 2 failed", 1, partialUploadedFiles.size)
        val firstPartFileId = partialUploadedFiles.single().id

        // Clear fault and retry without new edits -> MUST reuse part 0 and leave ZERO orphans!
        server.failSnapshotUploadOnCall(null)
        val retryRun = devA.changeEngine.sync()
        assertEquals(SyncOutcome.Success, retryRun.outcome)
        assertTrue(retryRun.compacted)

        val manifest1 = server.decodeManifestFor("dev-a")!!
        val snap1 = manifest1.snapshot!!
        assertTrue("Expected multi-part snapshot (>= 2 parts), got ${snap1.parts.size}", snap1.parts.size >= 2)
        assertEquals("Part 0 MUST be reused on retry instead of creating a duplicate", firstPartFileId, snap1.parts.first().fileId)
        assertEquals(
            "Total snapshot uploads across failure + retry must equal exact part count (no duplicate part 0)",
            snap1.parts.size,
            server.snapshotUploadCount,
        )
        assertEquals(
            "Zero orphan snapshot parts allowed after retry",
            snap1.parts.map { it.fileId }.toSet(),
            server.liveSnapshotFilesFor("dev-a").map { it.id }.toSet(),
        )
        for (ref in snap1.parts) {
            assertTrue(server.rawBytes(ref.fileId)!!.size <= maxPartBytes)
        }

        // Sub-scenario B: mid-multipart failure on 2nd compaction, followed by a new edit BEFORE retry
        // (advancing throughSeq so the partial upload from the failed generation is abandoned and MUST be GC'd!).
        for (i in 5..7) {
            devA.liseurDb.annotationDao().upsert(
                BookAnnotation(
                    id = "ann-mp-$i",
                    bookId = bookA.url,
                    kind = AnnotationKind.NOTE.name,
                    locatorJson = """{"href":"ch0$i.xhtml"}""",
                    text = "Quote #$i " + "c".repeat(80),
                    note = "Note #$i " + "d".repeat(80),
                    createdAt = baseTime + i * 100L,
                    updatedAt = (baseTime + i * 100L) * 1_000L,
                ),
            )
            assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        }
        devA.liseurDb.annotationDao().upsert(
            BookAnnotation(
                id = "ann-mp-8",
                bookId = bookA.url,
                kind = AnnotationKind.NOTE.name,
                locatorJson = """{"href":"ch08.xhtml"}""",
                text = "Quote #8 " + "c".repeat(80),
                note = "Note #8 " + "d".repeat(80),
                createdAt = baseTime + 800L,
                updatedAt = (baseTime + 800L) * 1_000L,
            ),
        )
        server.failSnapshotUploadOnCall(2)
        val failedRun2 = devA.changeEngine.sync()
        assertTrue(failedRun2.outcome is SyncOutcome.Failure)

        // New edit before retry changes throughSeq from 8 -> 9, abandoning generation 8's partial part!
        devA.liseurDb.annotationDao().upsert(
            BookAnnotation(
                id = "ann-mp-9",
                bookId = bookA.url,
                kind = AnnotationKind.NOTE.name,
                locatorJson = """{"href":"ch09.xhtml"}""",
                text = "Quote #9 " + "c".repeat(80),
                note = "Note #9 " + "d".repeat(80),
                createdAt = baseTime + 900L,
                updatedAt = (baseTime + 900L) * 1_000L,
            ),
        )
        server.failSnapshotUploadOnCall(null)
        val retryRun2 = devA.changeEngine.sync()
        assertEquals(SyncOutcome.Success, retryRun2.outcome)
        assertTrue(retryRun2.compacted)

        val manifest2 = server.decodeManifestFor("dev-a")!!
        val expectedLiveIds = (manifest2.snapshot!!.parts + manifest2.previousSnapshot!!.parts).map { it.fileId }.toSet()
        assertEquals(
            "Abandoned partial snapshot parts from failed generation must be garbage-collected (zero orphans)",
            expectedLiveIds,
            server.liveSnapshotFilesFor("dev-a").map { it.id }.toSet(),
        )
    }

    @Test
    fun `failed orphan snapshot listing keeps garbage collection pending for the next sync`() = runTest {
        val devA = createDevice(deviceId = "dev-a", compactionDeltaThreshold = 2)
        devA.connect()
        val bookA = seedBook(devA, "orphan-list.epub", "9780451524936", "Orphan List", "Author")
        val baseTime = 1_746_300_000_000L
        suspend fun addNote(i: Int) = devA.liseurDb.annotationDao().upsert(
            BookAnnotation(
                id = "ann-ol-$i",
                bookId = bookA.url,
                kind = AnnotationKind.NOTE.name,
                locatorJson = """{"href":"ch0$i.xhtml"}""",
                text = "Quote #$i",
                note = "Note #$i",
                createdAt = baseTime + i * 100L,
                updatedAt = (baseTime + i * 100L) * 1_000L,
            ),
        )
        for (i in 1..4) {
            addNote(i)
            assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        }

        addNote(5)
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        addNote(6)
        server.failSnapshotListingAfterSnapshotAdvancesBeyond(devA.driveDb.accounts().get(PERM_ID)!!.snapshotThroughSeq)
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        server.clearSnapshotListingFailure()

        val orphanId = server.plantOrphanSnapshot("dev-a")
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        assertTrue(
            "Orphan must be collected by a no-edit sync after the listing failure",
            server.liveSnapshotFilesFor("dev-a").none { it.id == orphanId },
        )
    }

    private suspend fun reviewSyncIds(device: Phase6Device, language: String, normalized: String): Set<String> {
        val word = device.liseurDb.vocabularyDao().findWord(normalized, language) ?: return emptySet()
        return device.liseurDb.vocabularyDao().reviews(word.id).mapNotNull { it.syncId }.toSet()
    }

    private suspend fun reviewWord(
        device: Phase6Device,
        language: String,
        normalized: String,
        now: Long,
    ): String {
        val before = reviewSyncIds(device, language, normalized)
        val card = device.liseurDb.vocabularyDao().findWord(normalized, language)!!
        assertNotNull(VocabularyRepository(device.liseurDb).review(card, Recall.GOOD, 0, 0, now = now))
        return (reviewSyncIds(device, language, normalized) - before).single()
    }

    @Test
    fun `authored version index is stored in bounded per-key rows and round-trips for 20k keys`() = runTest {
        val devA = createDevice(deviceId = "dev-a")
        devA.connect()
        val book = seedBook(devA, "bounded-index.epub", "9780451524936", "Bounded", "Author")
        devA.liseurDb.annotationDao().upsert(
            BookAnnotation(
                id = "ann-real", bookId = book.url, kind = AnnotationKind.NOTE.name,
                locatorJson = """{"href":"ch01.xhtml"}""", text = "real", note = "n",
                createdAt = 1_746_000_000_000L, updatedAt = 1_746_000_000_000_000L,
            ),
        )
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        val hlc = devA.driveDb.recordStates().forDomain(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION).first().lastHlc

        val total = 20_000
        val foreign = 5
        val seeded = (0 until total).map { i ->
            DriveRecordState(
                permissionId = PERM_ID,
                domain = DriveWireCodec.DOMAIN_ANNOTATION,
                recordKey = "00000000-0000-4000-8000-${i.toString().padStart(12, '0')}",
                versionFp = "fp-seed-$i",
                versionOp = DriveRecordState.OP_PUT,
                publishedFp = "fp-seed-$i",
                contentFp = "fp-seed-$i",
                originDeviceId = if (i < foreign) "dev-b" else null,
                originSeq = if (i < foreign) 9L else null,
                lastHlc = hlc,
                bodyJson = """{"id":"seed-$i"}""",
            )
        }
        devA.driveDb.recordStates().upsertAll(seeded)

        val compactor = DriveCompactor(devA.driveDb, server.clientFor("dev-a"), deltaCountThreshold = 1)
        val result = compactor.compactIfNeeded(PERM_ID, "dev-a", "token-dev-a", { hlc }, { _, _ -> null })
        assertTrue(result.failureReason, result.compacted)

        val internalRows = DriveWireCodec.SUPPORTED_DOMAIN_VERSIONS.keys.flatMap {
            devA.driveDb.recordStates().forDomain(PERM_ID, DriveCompactor.AUTHORED_DOMAIN_PREFIX + it)
        } + devA.driveDb.recordStates().forDomain(PERM_ID, DriveCompactor.COMPACTION_STATE_DOMAIN)
        assertTrue(internalRows.size > total - foreign)
        val largest = internalRows.maxOf { (it.bodyJson?.length ?: 0) + it.recordKey.length + it.versionFp.length }
        assertTrue("single row must stay far below the CursorWindow size: $largest", largest < 4_096)

        val restarted = DriveCompactor(devA.driveDb, server.clientFor("dev-a"))
        assertNotNull(restarted.currentCompactionState(PERM_ID).snapshot)
        val index = restarted.loadAuthoredIndex(PERM_ID)
        val annotationKeys = index.keys.filter { it.first == DriveWireCodec.DOMAIN_ANNOTATION }.map { it.second }.toSet()
        assertEquals(total - foreign + 1, annotationKeys.size)
        assertEquals("fp-seed-${total - 1}", index[DriveWireCodec.DOMAIN_ANNOTATION to "00000000-0000-4000-8000-${(total - 1).toString().padStart(12, '0')}"]?.fp)
        assertFalse(
            "remote-origin versions must not be marked locally authored",
            index.containsKey(DriveWireCodec.DOMAIN_ANNOTATION to "00000000-0000-4000-8000-000000000000"),
        )
    }

    @Test
    fun `independent equivalent catalog versions survive cross-pulls and repeated compaction`() = runTest {
        val devA = createDevice(deviceId = "dev-a", compactionDeltaThreshold = 2)
        val devB = createDevice(deviceId = "dev-b", compactionDeltaThreshold = 2)
        devA.connect()
        devB.connect()
        val bookA = seedBook(devA, "same.epub", "9780451524936", "Same", "Author")
        val bookB = seedBook(devB, "same.epub", "9780451524936", "Same", "Author")

        server.hideOtherDeviceDeltasFor("dev-a")
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        server.hideOtherDeviceDeltasFor("dev-b")
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        val stateA = devA.driveDb.recordStates().forDomain(PERM_ID, DriveWireCodec.DOMAIN_CATALOG).single()
        val stateB = devB.driveDb.recordStates().forDomain(PERM_ID, DriveWireCodec.DOMAIN_CATALOG).single()
        val workKey = stateA.recordKey
        assertEquals(workKey, stateB.recordKey)
        assertEquals(stateA.contentFp, stateB.contentFp)
        assertNotEquals(stateA.versionFp, stateB.versionFp)

        server.unhideAll()
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync(forceManifestRescan = true).outcome)
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync(forceManifestRescan = true).outcome)
        assertEquals(stateB.versionFp, devA.driveDb.recordStates().get(PERM_ID, DriveWireCodec.DOMAIN_CATALOG, workKey)!!.versionFp)
        assertEquals(stateA.versionFp, devB.driveDb.recordStates().get(PERM_ID, DriveWireCodec.DOMAIN_CATALOG, workKey)!!.versionFp)

        repeat(3) { syncWithNewNoteUntilSnapshotAdvances(devA, bookA.url, "equivalent-a-$it") }
        repeat(3) { syncWithNewNoteUntilSnapshotAdvances(devB, bookB.url, "equivalent-b-$it") }
        assertTrue(devA.driveDb.outbox().forAccount(PERM_ID).none { it.seq == 1L })
        assertTrue(devB.driveDb.outbox().forAccount(PERM_ID).none { it.seq == 1L })
        for ((device, original) in listOf(devA to stateA, devB to stateB)) {
            val snapshot = restartedCompactionState(device).snapshot!!
            val catalog = snapshot.parts.flatMap {
                DriveWireCodec.decodeSnapshotPart(server.rawBytes(it.fileId)!!.toString(Charsets.UTF_8)).records
            }.single { it.d == DriveWireCodec.DOMAIN_CATALOG && it.k == workKey }
            assertEquals(original.versionFp, catalog.fp)
        }

        val devC = createDevice(deviceId = "dev-c")
        devC.connect()
        assertEquals(SyncOutcome.Success, devC.changeEngine.sync().outcome)
        assertNotNull(devC.liseurDb.bookDao().allOnce().find { it.title == "Same" })
    }

    @Test
    fun `a readded catalog entry survives an old authored deletion after ancestry rolls over`() = runTest {
        val devA = createDevice(deviceId = "dev-z", compactionDeltaThreshold = 2)
        devA.connect()
        val book = seedBook(devA, "readded.epub", "9780451524936", "Readded", "Author")
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        val original = devA.driveDb.recordStates().forDomain(PERM_ID, DriveWireCodec.DOMAIN_CATALOG).single()
        val body = DriveWireCodec.decodeCatalogBody(JSONObject(original.bodyJson!!))!!
        assertTrue(devA.driveSync.catalogSync.deleteFromSyncedLibrary(PERM_ID, book, { devA.changeEngine.nextHlc(PERM_ID) }))
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        val deletion = devA.driveDb.recordStates().get(PERM_ID, DriveWireCodec.DOMAIN_CATALOG, original.recordKey)!!
        assertEquals(DriveRecordState.OP_DEL, deletion.versionOp)

        var ancestors = listOf(deletion.versionFp)
        repeat(66) { index ->
            val hlc = "001746${index.toString().padStart(7, '0')}-0000-dev-b"
            val record = DriveWireCodec.putRecord(
                domain = DriveWireCodec.DOMAIN_CATALOG, key = original.recordKey, hlc = hlc,
                bodyMap = DriveWireCodec.encodeCatalogBody(body), ancestors = ancestors,
            )
            server.injectRemoteDelta("dev-b", index + 1L, hlc, listOf(record))
            ancestors = (listOf(record.fp) + ancestors).take(DriveWireCodec.MAX_ANCESTORS)
        }
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        val readded = devA.driveDb.recordStates().get(PERM_ID, DriveWireCodec.DOMAIN_CATALOG, original.recordKey)!!
        assertEquals(DriveRecordState.OP_PUT, readded.versionOp)
        assertFalse(deletion.versionFp in DriveWorkIdentity.decodeStringArray(readded.ancestorsJson))

        val driver = seedBook(devA, "driver.epub", "9780547928227", "Driver", "Author")
        repeat(3) { syncWithNewNoteUntilSnapshotAdvances(devA, driver.url, "readded-$it") }
        val snapshot = restartedCompactionState(devA).snapshot!!
        val records = snapshot.parts.flatMap {
            DriveWireCodec.decodeSnapshotPart(server.rawBytes(it.fileId)!!.toString(Charsets.UTF_8)).records
        }
        assertTrue(records.none { it.d == DriveWireCodec.DOMAIN_CATALOG && it.k == original.recordKey && it.op == DriveRecordState.OP_DEL })
        val devC = createDevice(deviceId = "dev-c")
        devC.connect()
        assertEquals(SyncOutcome.Success, devC.changeEngine.sync().outcome)
        assertNotNull(devC.liseurDb.bookDao().allOnce().find { it.title == "Readded" })
    }







    @Test
    fun `compaction defers while a published key has an unpublished newer version`() = runTest {
        val devA = createDevice(deviceId = "dev-a", compactionDeltaThreshold = 1_000)
        devA.connect()
        val book = seedBook(devA, "dirty-key.epub", "9780451524936", "DirtyKey", "Author")
        repeat(3) { i ->
            devA.liseurDb.annotationDao().upsert(
                BookAnnotation(
                    id = "dk-$i", bookId = book.url, kind = AnnotationKind.NOTE.name,
                    locatorJson = """{"href":"ch0$i.xhtml"}""", text = "q", note = "n",
                    createdAt = 1_746_300_000_000L + i, updatedAt = (1_746_300_000_000L + i) * 1_000L,
                ),
            )
            assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        }

        val states = devA.driveDb.recordStates()
        val held = states.forDomain(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION).first { it.publishedFp != null }
        assertEquals(held.versionFp, held.publishedFp)
        val hlc = held.lastHlc
        val compactor = DriveCompactor(devA.driveDb, server.clientFor("dev-a"), deltaCountThreshold = 1)

        // A local edit held back by an open conflict: published version differs from the current one.
        states.upsert(held.copy(versionFp = "fp-held-by-conflict"))
        val deferred = compactor.compactIfNeeded(PERM_ID, "dev-a", "token-dev-a", { hlc }, { _, _ -> null })
        assertFalse(deferred.failureReason, deferred.compacted)

        states.upsert(held)
        val compacted = compactor.compactIfNeeded(PERM_ID, "dev-a", "token-dev-a", { hlc }, { _, _ -> null })
        assertTrue(compacted.failureReason, compacted.compacted)
    }

    @Test
    fun `reset-covered never-published peak does not block compaction`() = runTest {
        val devA = createDevice(deviceId = "dev-a", compactionDeltaThreshold = 2)
        devA.connect()
        val book = seedBook(devA, "unsent-peak.epub", "9780060850524", "Unsent", "Author")
        val sha = devA.liseurDb.workIdentityDao().fingerprint(book.url)!!.sha256
        devA.liseurDb.readingProgressDao().upsert(
            ReadingProgress(
                bookUrl = book.url,
                locatorJson = """{"href":"ch05.xhtml","locations":{"totalProgression":0.5}}""",
                totalProgression = 0.5,
                updatedAt = 1_745_700_000_000L,
                readAt = 1_745_700_000_000L,
                status = ReadingStatus.READING.wireName,
                localRevision = 1L,
                positionRevision = 1L,
                statusRevision = 1L,
                peakProgression = 0.8,
                peakLocator = """{"href":"ch08.xhtml","locations":{"totalProgression":0.8}}""",
                peakRevision = 5L,
                peakAt = 1_745_700_000_000L,
                peakEdition = sha,
            ),
        )
        val preview = devA.driveSync.positionSync.previewKnownBook(book.url)
        val dest = requireNotNull(
            (preview as? com.chmouel.liseur.data.remote.PreviewOutcome.Ready)?.preview?.furthest,
        ) { "Expected furthest destination in $preview" }
        assertEquals(
            ResolveOutcome.Done,
            devA.driveSync.positionSync.forgetFurthestPosition(book.url, dest, uptoSeq = 0L),
        )
        val peakKey = DrivePositionSync.peakRecordKey("isbn:9780060850524", sha, "dev-a")
        assertNull(devA.driveDb.recordStates().get(PERM_ID, DriveWireCodec.DOMAIN_FURTHEST, peakKey))

        syncWithNewNoteUntilSnapshotAdvances(devA, book.url, "up")
    }


    private suspend fun restartedCompactionState(device: Phase6Device): DriveCompactionState =
        DriveCompactor(device.driveDb, server.clientFor(device.deviceId)).currentCompactionState(PERM_ID)

    private suspend fun syncWithNewNoteUntilSnapshotAdvances(device: Phase6Device, bookId: String, prefix: String) {
        val before = device.driveDb.accounts().get(PERM_ID)!!.snapshotThroughSeq
        for (i in 1..6) {
            device.liseurDb.annotationDao().upsert(
                BookAnnotation(
                    id = "$prefix-$i-${System.nanoTime()}",
                    bookId = bookId,
                    kind = AnnotationKind.NOTE.name,
                    locatorJson = """{"href":"ch0$i.xhtml"}""",
                    text = "Quote $i",
                    note = "Note $i",
                    createdAt = 1_746_300_000_000L + i,
                    updatedAt = (1_746_300_000_000L + i) * 1_000L,
                ),
            )
            assertEquals(SyncOutcome.Success, device.changeEngine.sync().outcome)
            if (device.driveDb.accounts().get(PERM_ID)!!.snapshotThroughSeq > before) return
        }
        throw AssertionError("snapshot did not advance")
    }

    @Test
    fun `first snapshot orphan listing failure persists cleanup flag across restart and retries without edits`() = runTest {
        val devA = createDevice(deviceId = "dev-a", compactionDeltaThreshold = 2)
        devA.connect()
        val book = seedBook(devA, "orphan-first.epub", "9780451524936", "Orphan First", "Author")
        server.failSnapshotListingAfterSnapshotAdvancesBeyond(0L)
        syncWithNewNoteUntilSnapshotAdvances(devA, book.url, "first")
        server.clearSnapshotListingFailure()

        val failed = restartedCompactionState(devA)
        assertTrue(failed.snapshot != null)
        assertNull(failed.previousSnapshot)
        assertEquals(0L, failed.prunedThroughSeq)
        assertTrue(failed.pendingPruneFileIds.isEmpty())
        assertTrue("Failed discovery must persist the cleanup flag", failed.orphanCleanupNeeded)

        val orphanId = server.plantOrphanSnapshot("dev-a")
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        assertTrue(server.liveSnapshotFilesFor("dev-a").none { it.id == orphanId })
        assertFalse(restartedCompactionState(devA).orphanCleanupNeeded)
    }

    @Test
    fun `orphan listing failure after last pending id is pruned persists cleanup flag across restart`() = runTest {
        val devA = createDevice(deviceId = "dev-a", compactionDeltaThreshold = 2)
        devA.connect()
        val book = seedBook(devA, "orphan-pruned.epub", "9780451524936", "Orphan Pruned", "Author")
        syncWithNewNoteUntilSnapshotAdvances(devA, book.url, "a")
        syncWithNewNoteUntilSnapshotAdvances(devA, book.url, "b")

        server.failNextDeletes(1)
        syncWithNewNoteUntilSnapshotAdvances(devA, book.url, "c")
        server.failNextDeletes(0)
        val stuck = restartedCompactionState(devA)
        assertTrue(stuck.pendingPruneFileIds.isNotEmpty())

        server.failSnapshotListingNow()
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        val failed = restartedCompactionState(devA)
        assertTrue(failed.pendingPruneFileIds.isEmpty())
        assertEquals(failed.previousSnapshot!!.throughSeq, failed.prunedThroughSeq)
        assertTrue("Failed discovery must persist the cleanup flag", failed.orphanCleanupNeeded)
        server.clearSnapshotListingFailure()

        val orphanId = server.plantOrphanSnapshot("dev-a")
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        assertTrue(server.liveSnapshotFilesFor("dev-a").none { it.id == orphanId })
        assertFalse(restartedCompactionState(devA).orphanCleanupNeeded)
    }

    @Test
    fun `crash between remote manifest publication and local state commit adopts published snapshot on retry with zero orphan parts`() = runTest {
        val devA = createDevice(
            deviceId = "dev-a",
            compactionDeltaThreshold = 3,
            compactionMaxPartBytes = 1_200,
        )
        devA.connect()
        val bookA = seedBook(devA, "manifest-crash.epub", "9780061120084", "To Kill a Mockingbird", "Harper Lee")
        val baseTime = 1_746_200_000_000L

        // Publish 2 deltas (below threshold = 3).
        for (i in 1..2) {
            devA.liseurDb.annotationDao().upsert(
                BookAnnotation(
                    id = "ann-mc-$i",
                    bookId = bookA.url,
                    kind = AnnotationKind.NOTE.name,
                    locatorJson = """{"href":"ch0$i.xhtml"}""",
                    text = "Text #$i " + "x".repeat(120),
                    note = "Note #$i " + "y".repeat(120),
                    createdAt = baseTime + i * 100L,
                    updatedAt = (baseTime + i * 100L) * 1_000L,
                ),
            )
            assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        }

        // 3rd delta triggers compaction; inject crash RIGHT AFTER remote manifest write and BEFORE local DB commit!
        devA.liseurDb.annotationDao().upsert(
            BookAnnotation(
                id = "ann-mc-3",
                bookId = bookA.url,
                kind = AnnotationKind.NOTE.name,
                locatorJson = """{"href":"ch03.xhtml"}""",
                text = "Text #3 " + "x".repeat(120),
                note = "Note #3 " + "y".repeat(120),
                createdAt = baseTime + 300L,
                updatedAt = (baseTime + 300L) * 1_000L,
            ),
        )
        server.failAfterNextSnapshotManifestWrite(throughSeq = 3L)
        val crashedRun = devA.changeEngine.sync()
        assertTrue("Expected failure simulating crash after remote manifest write", crashedRun.outcome is SyncOutcome.Failure)

        // Confirm remote manifest ALREADY published throughSeq=3 while local DB still thinks snapshotThroughSeq=0!
        val remoteManifestAfterCrash = server.decodeManifestFor("dev-a")!!
        val publishedSnap1 = remoteManifestAfterCrash.snapshot
        assertNotNull("Remote manifest must already hold the published snapshot", publishedSnap1)
        assertEquals(3L, publishedSnap1!!.throughSeq)
        assertEquals(0L, devA.driveDb.accounts().get(PERM_ID)!!.snapshotThroughSeq)
        assertNull(devA.changeEngine.compactor.currentCompactionState(PERM_ID).snapshot)

        val uploadsBeforeRetry = server.snapshotUploadCount

        // Retry sync -> MUST adopt the already-published remote manifest WITHOUT re-uploading any snapshot parts!
        val recoveryRun = devA.changeEngine.sync()
        assertEquals(SyncOutcome.Success, recoveryRun.outcome)
        assertEquals("Retry must NOT re-upload parts of an already-published manifest snapshot", uploadsBeforeRetry, server.snapshotUploadCount)
        assertEquals(3L, devA.driveDb.accounts().get(PERM_ID)!!.snapshotThroughSeq)
        assertEquals(publishedSnap1, devA.changeEngine.compactor.currentCompactionState(PERM_ID).snapshot)
        assertNull(devA.changeEngine.compactor.currentCompactionState(PERM_ID).pendingSnapshot)
        assertEquals(
            "Zero orphan snapshot parts after manifest-crash recovery",
            publishedSnap1.parts.map { it.fileId }.toSet(),
            server.liveSnapshotFilesFor("dev-a").map { it.id }.toSet(),
        )

        // Sub-scenario B: crash after 2nd compaction's remote manifest write, PLUS a new local edit BEFORE retry!
        // Ensures pending published manifest is adopted BEFORE publishPending rewrites the manifest!
        for (i in 4..5) {
            devA.liseurDb.annotationDao().upsert(
                BookAnnotation(
                    id = "ann-mc-$i",
                    bookId = bookA.url,
                    kind = AnnotationKind.NOTE.name,
                    locatorJson = """{"href":"ch0$i.xhtml"}""",
                    text = "Text #$i " + "z".repeat(80),
                    note = "Note #$i",
                    createdAt = baseTime + i * 100L,
                    updatedAt = (baseTime + i * 100L) * 1_000L,
                ),
            )
            assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        }
        devA.liseurDb.annotationDao().upsert(
            BookAnnotation(
                id = "ann-mc-6",
                bookId = bookA.url,
                kind = AnnotationKind.NOTE.name,
                locatorJson = """{"href":"ch06.xhtml"}""",
                text = "Text #6 " + "z".repeat(80),
                note = "Note #6",
                createdAt = baseTime + 600L,
                updatedAt = (baseTime + 600L) * 1_000L,
            ),
        )
        server.failAfterNextSnapshotManifestWrite(throughSeq = 6L)
        val crashedRun2 = devA.changeEngine.sync()
        assertTrue(crashedRun2.outcome is SyncOutcome.Failure)

        val publishedSnap2 = server.decodeManifestFor("dev-a")!!.snapshot!!
        assertEquals(6L, publishedSnap2.throughSeq)
        assertEquals(3L, devA.driveDb.accounts().get(PERM_ID)!!.snapshotThroughSeq)
        val uploadsBeforeRetry2 = server.snapshotUploadCount

        // Make a new local edit BEFORE retrying!
        devA.liseurDb.annotationDao().upsert(
            BookAnnotation(
                id = "ann-mc-7",
                bookId = bookA.url,
                kind = AnnotationKind.NOTE.name,
                locatorJson = """{"href":"ch07.xhtml"}""",
                text = "Post-crash local edit",
                note = "Note #7",
                createdAt = baseTime + 700L,
                updatedAt = (baseTime + 700L) * 1_000L,
            ),
        )
        val recoveryRun2 = devA.changeEngine.sync()
        assertEquals(SyncOutcome.Success, recoveryRun2.outcome)
        assertEquals(1, recoveryRun2.publishedBatches)
        assertEquals("Must adopt snap2 without re-uploading any snapshot parts", uploadsBeforeRetry2, server.snapshotUploadCount)

        val finalManifest = server.decodeManifestFor("dev-a")!!
        assertEquals(publishedSnap2, finalManifest.snapshot)
        assertEquals(publishedSnap1, finalManifest.previousSnapshot)
        assertEquals(6L, devA.driveDb.accounts().get(PERM_ID)!!.snapshotThroughSeq)
        assertEquals(publishedSnap2, devA.changeEngine.compactor.currentCompactionState(PERM_ID).snapshot)
        assertEquals(
            "Zero orphan snapshot parts after post-crash edit + retry",
            (publishedSnap2.parts + publishedSnap1.parts).map { it.fileId }.toSet(),
            server.liveSnapshotFilesFor("dev-a").map { it.id }.toSet(),
        )
    }

    @Test
    fun `compaction defers while a supported-domain record is still unpublished`() = runTest {
        val devA = createDevice(deviceId = "dev-a", compactionDeltaThreshold = 3)
        devA.connect()
        val bookA = seedBook(devA, "deferred.epub", "9780743273565", "Deferred", "Author")
        val baseTime = 1_746_400_000_000L
        devA.driveDb.recordStates().upsert(
            DriveRecordState(
                permissionId = PERM_ID,
                domain = DriveWireCodec.DOMAIN_ANNOTATION,
                recordKey = "ann-unpublished",
                versionFp = "fp-unpublished",
                versionOp = DriveRecordState.OP_RESOLVE,
                publishedFp = null,
                contentFp = null,
                ancestorsJson = "[]",
                resRefsJson = "[]",
                lastHlc = "0017464000000-0001-dev-a",
            ),
        )
        for (i in 1..4) {
            devA.liseurDb.annotationDao().upsert(
                BookAnnotation(
                    id = "ann-defer-$i",
                    bookId = bookA.url,
                    kind = AnnotationKind.NOTE.name,
                    locatorJson = """{"href":"ch0$i.xhtml"}""",
                    text = "Quote $i",
                    note = "n-$i",
                    createdAt = baseTime + i * 100L,
                    updatedAt = (baseTime + i * 100L) * 1_000L,
                ),
            )
            assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        }
        assertNull(server.decodeManifestFor("dev-a")?.snapshot)

        devA.driveDb.recordStates().delete(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, "ann-unpublished")
        devA.liseurDb.annotationDao().upsert(
            BookAnnotation(
                id = "ann-defer-5",
                bookId = bookA.url,
                kind = AnnotationKind.NOTE.name,
                locatorJson = """{"href":"ch05.xhtml"}""",
                text = "Quote 5",
                note = "n-5",
                createdAt = baseTime + 500L,
                updatedAt = (baseTime + 500L) * 1_000L,
            ),
        )
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        assertNotNull(server.decodeManifestFor("dev-a")?.snapshot)
    }

    @Test
    fun `indivisible oversized snapshot record aborts compaction safely before uploading or publishing and retains existing snapshots and deltas`() = runTest {
        val maxPartBytes = 1_100
        val devA = createDevice(
            deviceId = "dev-a",
            compactionDeltaThreshold = 3,
            compactionMaxPartBytes = maxPartBytes,
        )
        devA.connect()
        val bookA = seedBook(devA, "oversized.epub", "9780743273565", "The Great Gatsby", "F. Scott Fitzgerald")
        val baseTime = 1_746_300_000_000L

        // First perform 3 small deltas to publish a valid initial snapshot S_1.
        for (i in 1..3) {
            devA.liseurDb.annotationDao().upsert(
                BookAnnotation(
                    id = "ann-ok-$i",
                    bookId = bookA.url,
                    kind = AnnotationKind.NOTE.name,
                    locatorJson = """{"href":"ch0$i.xhtml"}""",
                    text = "Short quote $i",
                    note = "ok-$i",
                    createdAt = baseTime + i * 100L,
                    updatedAt = (baseTime + i * 100L) * 1_000L,
                ),
            )
            val run = devA.changeEngine.sync()
            assertEquals(SyncOutcome.Success, run.outcome)
        }
        val manifestBefore = server.decodeManifestFor("dev-a")!!
        val snap1 = manifestBefore.snapshot!!
        assertEquals(3L, snap1.throughSeq)
        for (ref in snap1.parts) {
            assertTrue(server.rawBytes(ref.fileId)!!.size <= maxPartBytes)
        }

        // Now insert an indivisible annotation whose single serialized record exceeds maxPartBytes (900 bytes),
        // followed by 2 more deltas to reach the compaction threshold again.
        val hugeNote = "HUGE-INDIVISIBLE-NOTE-" + "X".repeat(1_200)
        devA.liseurDb.annotationDao().upsert(
            BookAnnotation(
                id = "ann-oversized",
                bookId = bookA.url,
                kind = AnnotationKind.NOTE.name,
                locatorJson = """{"href":"ch09.xhtml"}""",
                text = "Huge quote",
                note = hugeNote,
                createdAt = baseTime + 1_000L,
                updatedAt = (baseTime + 1_000L) * 1_000L,
            ),
        )
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome) // seq 4

        devA.liseurDb.annotationDao().upsert(
            BookAnnotation(
                id = "ann-small-5",
                bookId = bookA.url,
                kind = AnnotationKind.NOTE.name,
                locatorJson = """{"href":"ch05.xhtml"}""",
                text = "Small 5",
                note = "s5",
                createdAt = baseTime + 2_000L,
                updatedAt = (baseTime + 2_000L) * 1_000L,
            ),
        )
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome) // seq 5

        val uploadsBeforeAttempt = server.snapshotUploadCount
        devA.liseurDb.annotationDao().upsert(
            BookAnnotation(
                id = "ann-small-6",
                bookId = bookA.url,
                kind = AnnotationKind.NOTE.name,
                locatorJson = """{"href":"ch06.xhtml"}""",
                text = "Small 6",
                note = "s6",
                createdAt = baseTime + 3_000L,
                updatedAt = (baseTime + 3_000L) * 1_000L,
            ),
        )
        val abortedRun = devA.changeEngine.sync() // seq 6 -> hits compaction threshold, must abort safely!

        assertEquals(SyncOutcome.Success, abortedRun.outcome)
        assertFalse("Compaction must abort when an indivisible record exceeds maxPartBytes", abortedRun.compacted)
        assertNotNull("Controlled compaction error must be reported", abortedRun.compactionError)
        assertTrue(abortedRun.compactionError!!.contains("maxPartBytes=$maxPartBytes"))
        assertEquals(abortedRun.compactionError, devA.driveDb.accounts().get(PERM_ID)!!.lastError)

        // Assert ZERO snapshot parts were uploaded, manifest STILL points to S_1, and ALL deltas 1..6 are retained!
        assertEquals("Must abort BEFORE uploading any snapshot part", uploadsBeforeAttempt, server.snapshotUploadCount)
        assertEquals(snap1, server.decodeManifestFor("dev-a")!!.snapshot)
        assertEquals(3L, devA.driveDb.accounts().get(PERM_ID)!!.snapshotThroughSeq)
        assertEquals(
            snap1.parts.map { it.fileId }.toSet(),
            server.liveSnapshotFilesFor("dev-a").map { it.id }.toSet(),
        )
        val liveDeltaSeqs = server.liveAppDataFiles()
            .filter { it.appProperties["kind"] == DriveFile.KIND_DELTA && it.appProperties["deviceId"] == "dev-a" }
            .mapNotNull { it.appProperties["seq"]?.toLongOrNull() }
            .toSet()
        assertTrue("Retained deltas 4..6 must survive aborted compaction", setOf(4L, 5L, 6L).all { it in liveDeltaSeqs })

        // Verify a fresh device D still recovers both S_1 AND the oversized record from retained deltas!
        val devD = createDevice(deviceId = "dev-d-fresh")
        devD.connect()
        assertEquals(SyncOutcome.Success, devD.changeEngine.sync().outcome)
        assertEquals(hugeNote, devD.liseurDb.annotationDao().byId("ann-oversized")!!.note)
        assertEquals("s6", devD.liseurDb.annotationDao().byId("ann-small-6")!!.note)
    }

    @Test
    fun `snapshots only include conflict resolutions authored by the snapshot owner device`() = runTest {
        val devA = createDevice(deviceId = "dev-a", compactionDeltaThreshold = 3)
        val devB = createDevice(deviceId = "dev-b", compactionDeltaThreshold = 3)
        devA.connect()
        devB.connect()

        val bookA = seedBook(devA, "res-owner.epub", "9780142437247", "Moby-Dick", "Herman Melville")
        val baseTime = 1_746_400_000_000L
        val ann0 = BookAnnotation(
            id = "ann-res-owner",
            bookId = bookA.url,
            kind = AnnotationKind.NOTE.name,
            locatorJson = """{"href":"ch01.xhtml"}""",
            text = "Call me Ishmael",
            note = "f0",
            createdAt = baseTime,
            updatedAt = baseTime * 1_000L,
        )
        devA.liseurDb.annotationDao().upsert(ann0)
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)

        // Create conflict {fA, fB} offline.
        devA.liseurDb.annotationDao().upsert(ann0.copy(note = "fA", updatedAt = (baseTime + 1_000L) * 1_000L))
        devB.liseurDb.annotationDao().upsert(
            devB.liseurDb.annotationDao().byId("ann-res-owner")!!.copy(note = "fB", updatedAt = (baseTime + 2_000L) * 1_000L),
        )
        server.hideOtherDeviceDeltasFor("dev-a")
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        server.hideOtherDeviceDeltasFor("dev-b")
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        server.unhideAll()

        // Device A pulls B and authors resolution `resA`.
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        devA.driveSync.resolveConflicts(
            devA.driveDb.conflicts().openForAccount(PERM_ID),
            DriveConflictChoice.KEEP_LOCAL,
            syncAfter = true,
        )
        val resA = devA.driveDb.resolutions().forRecord(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, "ann-res-owner").single()
        assertEquals("dev-a", resA.authorDeviceId)

        // Device B pulls `resA` so `resA` is persisted in B's `drive_resolution` table with authorDeviceId = "dev-a".
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        val resOnB = devB.driveDb.resolutions().forRecord(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, "ann-res-owner").single()
        assertEquals(resA.resolutionFp, resOnB.resolutionFp)
        assertEquals("dev-a", resOnB.authorDeviceId)

        // Trigger compaction on BOTH Device A and Device B!
        val stubB = "drive:isbn:9780142437247"
        for (i in 1..4) {
            devA.liseurDb.annotationDao().upsert(
                BookAnnotation(
                    id = "ann-pad-a-$i",
                    bookId = bookA.url,
                    kind = AnnotationKind.NOTE.name,
                    locatorJson = """{"href":"ch0$i.xhtml"}""",
                    text = "padA",
                    note = "pa$i",
                    createdAt = baseTime + 10_000L + i * 100L,
                    updatedAt = (baseTime + 10_000L + i * 100L) * 1_000L,
                ),
            )
            assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)

            devB.liseurDb.annotationDao().upsert(
                BookAnnotation(
                    id = "ann-pad-b-$i",
                    bookId = stubB,
                    kind = AnnotationKind.NOTE.name,
                    locatorJson = """{"href":"ch0$i.xhtml"}""",
                    text = "padB",
                    note = "pb$i",
                    createdAt = baseTime + 20_000L + i * 100L,
                    updatedAt = (baseTime + 20_000L + i * 100L) * 1_000L,
                ),
            )
            assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        }

        val snapA = server.decodeManifestFor("dev-a")!!.snapshot!!
        val snapB = server.decodeManifestFor("dev-b")!!.snapshot!!
        val resolutionsInA = snapA.parts.flatMap { ref ->
            DriveWireCodec.decodeSnapshotPart(server.rawBytes(ref.fileId)!!.toString(Charsets.UTF_8)).resolutions
        }
        val resolutionsInB = snapB.parts.flatMap { ref ->
            DriveWireCodec.decodeSnapshotPart(server.rawBytes(ref.fileId)!!.toString(Charsets.UTF_8)).resolutions
        }

        assertTrue(
            "Device A's snapshot MUST include A's authored resolution",
            resolutionsInA.any { it.resolutionFp == resA.resolutionFp },
        )
        assertFalse(
            "Device B's snapshot MUST NOT copy Device A's authored resolution",
            resolutionsInB.any { it.resolutionFp == resA.resolutionFp },
        )
    }

    @Test
    fun `snapshot resolution record keeps the resolution HLC when record state lastHlc was raised`() = runTest {
        val devA = createDevice(deviceId = "dev-a", compactionDeltaThreshold = 3)
        val devB = createDevice(deviceId = "dev-b", compactionDeltaThreshold = 3)
        devA.connect()
        devB.connect()

        val bookA = seedBook(devA, "res-hlc.epub", "9780142437248", "Moby-Dick", "Herman Melville")
        val baseTime = 1_746_500_000_000L
        val ann0 = BookAnnotation(
            id = "ann-res-hlc",
            bookId = bookA.url,
            kind = AnnotationKind.NOTE.name,
            locatorJson = """{"href":"ch01.xhtml"}""",
            text = "Call me Ishmael",
            note = "f0",
            createdAt = baseTime,
            updatedAt = baseTime * 1_000L,
        )
        devA.liseurDb.annotationDao().upsert(ann0)
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        devA.liseurDb.annotationDao().upsert(ann0.copy(note = "fA", updatedAt = (baseTime + 1_000L) * 1_000L))
        devB.liseurDb.annotationDao().upsert(
            devB.liseurDb.annotationDao().byId("ann-res-hlc")!!.copy(note = "fB", updatedAt = (baseTime + 2_000L) * 1_000L),
        )
        server.hideOtherDeviceDeltasFor("dev-a")
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        server.hideOtherDeviceDeltasFor("dev-b")
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        server.unhideAll()
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        devA.driveSync.resolveConflicts(
            devA.driveDb.conflicts().openForAccount(PERM_ID),
            DriveConflictChoice.KEEP_LOCAL,
            syncAfter = true,
        )
        val resA = devA.driveDb.resolutions().forRecord(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, "ann-res-hlc").single()

        val raisedHlc = "9999999999999" + resA.hlc.substring(13)
        val resolveState = devA.driveDb.recordStates()
            .get(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, "ann-res-hlc")!!
        assertEquals(DriveRecordState.OP_RESOLVE, resolveState.versionOp)
        devA.driveDb.recordStates().upsert(resolveState.copy(lastHlc = raisedHlc))

        for (i in 1..4) {
            devA.liseurDb.annotationDao().upsert(
                BookAnnotation(
                    id = "ann-hlc-pad-$i",
                    bookId = bookA.url,
                    kind = AnnotationKind.NOTE.name,
                    locatorJson = """{"href":"ch0$i.xhtml"}""",
                    text = "pad",
                    note = "p$i",
                    createdAt = baseTime + 10_000L + i * 100L,
                    updatedAt = (baseTime + 10_000L + i * 100L) * 1_000L,
                ),
            )
            assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        }

        val snapA = server.decodeManifestFor("dev-a")!!.snapshot!!
        val resolveRecords = snapA.parts.flatMap { ref ->
            DriveWireCodec.decodeSnapshotPart(server.rawBytes(ref.fileId)!!.toString(Charsets.UTF_8)).records
        }.filter { it.op == DriveRecordState.OP_RESOLVE && it.fp == resA.resolutionFp }
        assertEquals(1, resolveRecords.size)
        assertEquals(resA.hlc, resolveRecords.single().hlc)
    }

    @Test
    fun `equal-content put winner keeps authoring HLC across persistence, replay, and snapshot compaction`() = runTest {
        val devA = createDevice(deviceId = "dev-a", compactionDeltaThreshold = 3)
        devA.connect()

        val bookA = seedBook(devA, "eq-hlc.epub", "9780142437249", "Equal HLC Book", "Author")
        val baseTime = 1_746_600_000_000L
        val hA = "0017450000100-0001-dev-a"
        val hB = "0017450000200-0001-dev-b"
        val hObs = "0017450000300-0001-dev-c"

        // Seed book + initial annotation on devA so devA has authored `ann-eq-hlc` in its stream.
        val initialAnn = BookAnnotation(
            id = "ann-eq-hlc",
            bookId = bookA.url,
            kind = AnnotationKind.NOTE.name,
            locatorJson = """{"href":"ch01.xhtml"}""",
            text = "Same quote",
            note = "seed",
            createdAt = baseTime,
            updatedAt = baseTime * 1_000L,
        )
        devA.liseurDb.annotationDao().upsert(initialAnn)
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)

        val workKey = devA.driveSync.workIdentity.canonicalWorkKey(
            PERM_ID,
            requireNotNull(devA.liseurDb.workIdentityDao().alias(bookA.url, DriveLibrarySync.accountPeerId(PERM_ID))).workId,
        )
        val editionSha = devA.liseurDb.workIdentityDao().fingerprint(bookA.url)!!.sha256

        // Pick a note whose canonical body produces putVersionFp(body, hA) > putVersionFp(body, hB).
        val chosen = (0..100).asSequence().map { i ->
            val ann = initialAnn.copy(note = "same-$i", updatedAt = (baseTime + 1_000L) * 1_000L)
            val bodyMap = DriveWireCodec.encodeAnnotationBody(devA.driveSync.annotationSync.toWireBody(ann, workKey, editionSha))
            val bodyObj = JSONObject(DriveCanonicalJson.encode(bodyMap))
            Triple(ann, bodyMap, bodyObj)
        }.first { (_, _, bodyObj) ->
            DriveWireCodec.putVersionFp(DriveWireCodec.DOMAIN_ANNOTATION, bodyObj, hA) >
                DriveWireCodec.putVersionFp(DriveWireCodec.DOMAIN_ANNOTATION, bodyObj, hB)
        }
        val (ann, bodyMap, bodyObj) = chosen
        val contentFp = DriveWireCodec.annotationContentFp(devA.driveSync.annotationSync.toWireBody(ann, workKey, editionSha))
        val fpA = DriveWireCodec.putVersionFp(DriveWireCodec.DOMAIN_ANNOTATION, bodyObj, hA)
        val fpB = DriveWireCodec.putVersionFp(DriveWireCodec.DOMAIN_ANNOTATION, bodyObj, hB)
        assertTrue(fpA > fpB)

        val ancestorFp = DriveCanonicalJson.contentFp(mapOf("id" to ann.id, "note" to "ancestor"))
        devA.liseurDb.annotationDao().upsert(ann)
        devA.driveDb.recordStates().upsert(
            DriveRecordState(
                permissionId = PERM_ID,
                domain = DriveWireCodec.DOMAIN_ANNOTATION,
                recordKey = ann.id,
                versionFp = fpA,
                versionOp = DriveRecordState.OP_PUT,
                publishedFp = fpA,
                contentFp = contentFp,
                originDeviceId = null,
                originSeq = null,
                ancestorsJson = DriveCanonicalJson.encode(listOf(ancestorFp)),
                resRefsJson = "[]",
                lastHlc = hA,
                versionHlc = hA,
                bodyJson = DriveCanonicalJson.encode(bodyMap),
            ),
        )

        // Raise devA's lastHlc to hObs via a stale observation while retaining fpA / versionHlc = hA.
        val staleObs = DriveWireRecord(
            d = DriveWireCodec.DOMAIN_ANNOTATION,
            k = ann.id,
            op = DriveRecordState.OP_PUT,
            hlc = hObs,
            fp = ancestorFp,
            body = JSONObject(DriveCanonicalJson.encode(bodyMap + ("note" to "ancestor"))),
        )
        devA.driveSync.annotationSync.applyRemoteRecord(
            permissionId = PERM_ID,
            record = staleObs,
            remoteDeviceId = "dev-c",
            remoteSeq = 1L,
            nextHlc = { hObs },
        )
        val afterObs = devA.driveDb.recordStates().get(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, ann.id)!!
        assertEquals(fpA, afterObs.versionFp)
        assertEquals(hA, afterObs.versionHlc)
        assertEquals(hObs, afterObs.lastHlc)

        // Deliver B's equal-content PUT (hB = 200 < hObs = 300, fpB < fpA); reload from Room.
        val putB = DriveWireCodec.putRecordWithFp(
            domain = DriveWireCodec.DOMAIN_ANNOTATION,
            key = ann.id,
            hlc = hB,
            fp = fpB,
            bodyMap = bodyMap,
        )
        devA.driveSync.annotationSync.applyRemoteRecord(
            permissionId = PERM_ID,
            record = putB,
            remoteDeviceId = "dev-b",
            remoteSeq = 1L,
            nextHlc = { hObs },
        )
        val afterB = devA.driveDb.recordStates().get(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, ann.id)!!
        assertEquals(fpB, afterB.versionFp)
        assertEquals(hB, afterB.versionHlc)
        assertEquals(hObs, afterB.lastHlc)
        assertTrue(devA.driveDb.conflicts().openForAccount(PERM_ID).isEmpty())

        // Replay the losing PUT (fpA, hA) once more: identity and clocks must stay stable.
        val putA = DriveWireCodec.putRecordWithFp(
            domain = DriveWireCodec.DOMAIN_ANNOTATION,
            key = ann.id,
            hlc = hA,
            fp = fpA,
            bodyMap = bodyMap,
        )
        devA.driveSync.annotationSync.applyRemoteRecord(
            permissionId = PERM_ID,
            record = putA,
            remoteDeviceId = "dev-a",
            remoteSeq = 2L,
            nextHlc = { hObs },
        )
        val afterReplay = devA.driveDb.recordStates().get(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, ann.id)!!
        assertEquals(fpB, afterReplay.versionFp)
        assertEquals(hB, afterReplay.versionHlc)
        assertEquals(hObs, afterReplay.lastHlc)
        assertTrue(devA.driveDb.conflicts().openForAccount(PERM_ID).isEmpty())

        // Verify snapshot compaction on the winning author (devB) emits fpB with authoring HLC hB
        // even after devB's lastHlc was raised to hObs.
        val devB = createDevice(deviceId = "dev-b", compactionDeltaThreshold = 3)
        devB.connect()
        val bookB = seedBook(devB, "eq-hlc-b.epub", "9780142437249", "Equal HLC Book", "Author")
        val annB = ann.copy(bookId = bookB.url)
        devB.liseurDb.annotationDao().upsert(annB)
        devB.driveDb.recordStates().upsert(
            DriveRecordState(
                permissionId = PERM_ID,
                domain = DriveWireCodec.DOMAIN_ANNOTATION,
                recordKey = ann.id,
                versionFp = fpB,
                versionOp = DriveRecordState.OP_PUT,
                publishedFp = fpB,
                contentFp = contentFp,
                originDeviceId = null,
                originSeq = null,
                ancestorsJson = DriveCanonicalJson.encode(listOf(ancestorFp)),
                resRefsJson = "[]",
                lastHlc = hB,
                versionHlc = hB,
                bodyJson = DriveCanonicalJson.encode(bodyMap),
            ),
        )
        // Deliver losing putA and a higher-clock stale observation to devB.
        devB.driveSync.annotationSync.applyRemoteRecord(
            permissionId = PERM_ID,
            record = putA,
            remoteDeviceId = "dev-a",
            remoteSeq = 1L,
            nextHlc = { hB },
        )
        devB.driveSync.annotationSync.applyRemoteRecord(
            permissionId = PERM_ID,
            record = staleObs,
            remoteDeviceId = "dev-c",
            remoteSeq = 1L,
            nextHlc = { hObs },
        )
        val devBState = devB.driveDb.recordStates().get(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, ann.id)!!
        assertEquals(fpB, devBState.versionFp)
        assertEquals(hB, devBState.versionHlc)
        assertEquals(hObs, devBState.lastHlc)
        assertTrue(devB.driveDb.conflicts().openForAccount(PERM_ID).isEmpty())

        for (i in 1..4) {
            devB.liseurDb.annotationDao().upsert(
                BookAnnotation(
                    id = "ann-eq-pad-$i",
                    bookId = bookB.url,
                    kind = AnnotationKind.NOTE.name,
                    locatorJson = """{"href":"ch0$i.xhtml"}""",
                    text = "pad",
                    note = "p$i",
                    createdAt = baseTime + 10_000L + i * 100L,
                    updatedAt = (baseTime + 10_000L + i * 100L) * 1_000L,
                ),
            )
            assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        }

        val snapB = server.decodeManifestFor("dev-b")!!.snapshot!!
        val snapRecords = snapB.parts.flatMap { ref ->
            DriveWireCodec.decodeSnapshotPart(server.rawBytes(ref.fileId)!!.toString(Charsets.UTF_8)).records
        }.filter { it.d == DriveWireCodec.DOMAIN_ANNOTATION && it.k == ann.id }
        assertEquals(1, snapRecords.size)
        assertEquals(fpB, snapRecords.single().fp)
        assertEquals(hB, snapRecords.single().hlc)
    }

    @Test
    fun `migrated row with unknown versionHlc exports unknown clock in snapshot and never forges bumped lastHlc`() = runTest {
        val devA = createDevice(deviceId = "dev-a", compactionDeltaThreshold = 3)
        devA.connect()

        val bookA = seedBook(devA, "migrated-snap.epub", "9780142437250", "Migrated Snap", "Author")
        val baseTime = 1_746_700_000_000L
        val hA = "0017450000100-0001-dev-a"
        val hB = "0017450000200-0001-dev-b"
        val hObs = "0017450000300-0001-dev-c"

        val ann = BookAnnotation(
            id = "ann-migrated-snap",
            bookId = bookA.url,
            kind = AnnotationKind.NOTE.name,
            locatorJson = """{"href":"ch01.xhtml"}""",
            text = "Quote",
            note = "same",
            createdAt = baseTime,
            updatedAt = baseTime * 1_000L,
        )
        // Sync once with no annotation so the book's work identity is established.
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        devA.liseurDb.annotationDao().upsert(ann)

        val workKey = devA.driveSync.workIdentity.canonicalWorkKey(
            PERM_ID,
            requireNotNull(devA.liseurDb.workIdentityDao().alias(bookA.url, DriveLibrarySync.accountPeerId(PERM_ID))).workId,
        )
        val editionSha = devA.liseurDb.workIdentityDao().fingerprint(bookA.url)!!.sha256
        val bodyMap = DriveWireCodec.encodeAnnotationBody(devA.driveSync.annotationSync.toWireBody(ann, workKey, editionSha))
        val bodyObj = JSONObject(DriveCanonicalJson.encode(bodyMap))
        val contentFp = DriveWireCodec.annotationContentFp(devA.driveSync.annotationSync.toWireBody(ann, workKey, editionSha))
        val fpA = DriveWireCodec.putVersionFp(DriveWireCodec.DOMAIN_ANNOTATION, bodyObj, hA)
        val fpB = DriveWireCodec.putVersionFp(DriveWireCodec.DOMAIN_ANNOTATION, bodyObj, hB)

        // Simulate a migrated row whose original authoring clock could not be recovered (`versionHlc = null`)
        // and whose `lastHlc` was bumped to `hObs`.
        devA.driveDb.recordStates().upsert(
            DriveRecordState(
                permissionId = PERM_ID,
                domain = DriveWireCodec.DOMAIN_ANNOTATION,
                recordKey = ann.id,
                versionFp = fpA,
                versionOp = DriveRecordState.OP_PUT,
                publishedFp = fpA,
                contentFp = contentFp,
                originDeviceId = null,
                originSeq = null,
                ancestorsJson = "[]",
                resRefsJson = "[]",
                lastHlc = hObs,
                versionHlc = null,
                bodyJson = DriveCanonicalJson.encode(bodyMap),
            ),
        )

        for (i in 1..4) {
            devA.liseurDb.annotationDao().upsert(
                BookAnnotation(
                    id = "ann-mig-pad-$i",
                    bookId = bookA.url,
                    kind = AnnotationKind.NOTE.name,
                    locatorJson = """{"href":"ch0$i.xhtml"}""",
                    text = "pad",
                    note = "p$i",
                    createdAt = baseTime + 10_000L + i * 100L,
                    updatedAt = (baseTime + 10_000L + i * 100L) * 1_000L,
                ),
            )
            assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        }

        val snapA = server.decodeManifestFor("dev-a")!!.snapshot!!
        val exported = snapA.parts.flatMap { ref ->
            DriveWireCodec.decodeSnapshotPart(server.rawBytes(ref.fileId)!!.toString(Charsets.UTF_8)).records
        }.single { it.d == DriveWireCodec.DOMAIN_ANNOTATION && it.k == ann.id }
        assertEquals(fpA, exported.fp)
        assertEquals("", exported.hlc)

        // A fresh peer adopting the unknown-clock snapshot record and then receiving B (hB = 200)
        // must not silently select A via a forged clock.
        val adopted = DriveConflictEngine.reconcileIncoming(
            permissionId = PERM_ID,
            domain = DriveWireCodec.DOMAIN_ANNOTATION,
            recordKey = ann.id,
            bookUrl = bookA.url,
            local = LocalRecordView(versionFp = null),
            existingResolutions = emptyList(),
            unsettledConflicts = emptyList(),
            incoming = exported,
            incomingContentFp = contentFp,
            remoteDeviceId = "dev-a",
            remoteSeq = 1L,
            now = baseTime,
        )
        val peerState = requireNotNull(adopted.updatedRecordState)
        assertNull(peerState.versionHlc)
        val putB = DriveWireCodec.putRecordWithFp(
            domain = DriveWireCodec.DOMAIN_ANNOTATION,
            key = ann.id,
            hlc = hB,
            fp = fpB,
            bodyMap = bodyMap,
        )
        val vsB = DriveConflictEngine.reconcileIncoming(
            permissionId = PERM_ID,
            domain = DriveWireCodec.DOMAIN_ANNOTATION,
            recordKey = ann.id,
            bookUrl = bookA.url,
            local = LocalRecordView(
                versionFp = peerState.versionFp,
                versionOp = peerState.versionOp,
                publishedFp = peerState.publishedFp,
                contentFp = peerState.contentFp,
                lastHlc = peerState.lastHlc,
                versionHlc = peerState.versionHlc,
                bodyJson = peerState.bodyJson,
            ),
            existingResolutions = emptyList(),
            unsettledConflicts = emptyList(),
            incoming = putB,
            incomingContentFp = contentFp,
            remoteDeviceId = "dev-b",
            remoteSeq = 1L,
            now = baseTime + 1L,
        )
        assertEquals(ReconciliationCase.CONFLICT_EDIT_EDIT, vsB.reconciliationCase)
    }

    @Test
    fun `unpublished resolution delta emits resolution HLC even after lastHlc is raised`() = runTest {
        val devA = createDevice(deviceId = "dev-a")
        val devB = createDevice(deviceId = "dev-b")
        devA.connect()
        devB.connect()

        val bookA = seedBook(devA, "unpub-res-hlc.epub", "9780142437251", "Unpub Res", "Author")
        val baseTime = 1_746_800_000_000L
        val ann0 = BookAnnotation(
            id = "ann-unpub-res",
            bookId = bookA.url,
            kind = AnnotationKind.NOTE.name,
            locatorJson = """{"href":"ch01.xhtml"}""",
            text = "Quote",
            note = "f0",
            createdAt = baseTime,
            updatedAt = baseTime * 1_000L,
        )
        devA.liseurDb.annotationDao().upsert(ann0)
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        devA.liseurDb.annotationDao().upsert(ann0.copy(note = "fA", updatedAt = (baseTime + 1_000L) * 1_000L))
        devB.liseurDb.annotationDao().upsert(
            devB.liseurDb.annotationDao().byId("ann-unpub-res")!!.copy(note = "fB", updatedAt = (baseTime + 2_000L) * 1_000L),
        )
        server.hideOtherDeviceDeltasFor("dev-a")
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)
        server.hideOtherDeviceDeltasFor("dev-b")
        assertEquals(SyncOutcome.Success, devB.changeEngine.sync().outcome)
        server.unhideAll()
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)

        // Resolve locally without syncing yet, then bump lastHlc on the unpublished OP_RESOLVE row.
        devA.driveSync.resolveConflicts(
            devA.driveDb.conflicts().openForAccount(PERM_ID),
            DriveConflictChoice.KEEP_LOCAL,
            syncAfter = false,
        )
        val resA = devA.driveDb.resolutions().forRecord(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, "ann-unpub-res").single()
        val unpubState = devA.driveDb.recordStates().get(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, "ann-unpub-res")!!
        val raisedHlc = "9999999999999" + resA.hlc.substring(13)
        devA.driveDb.recordStates().upsert(unpubState.copy(lastHlc = raisedHlc))

        val collected = devA.driveSync.annotationSync.collectDirtyRecords(
            permissionId = PERM_ID,
            nextHlc = { raisedHlc },
        )
        val emittedResolve = collected.records.single { it.op == DriveRecordState.OP_RESOLVE && it.k == "ann-unpub-res" }
        assertEquals(resA.resolutionFp, emittedResolve.fp)
        assertEquals(resA.hlc, emittedResolve.hlc)
    }

    @Test
    fun `unpublished annotation put retry with unknown authoring clock mints a new version over the old one`() = runTest {
        val devA = createDevice(deviceId = "dev-a")
        devA.connect()

        val bookA = seedBook(devA, "unpub-put-hlc.epub", "9780142437252", "Unpub Put", "Author")
        val baseTime = 1_746_800_000_000L
        val ann0 = BookAnnotation(
            id = "ann-unpub-put",
            bookId = bookA.url,
            kind = AnnotationKind.NOTE.name,
            locatorJson = """{"href":"ch01.xhtml"}""",
            text = "Quote",
            note = "f0",
            createdAt = baseTime,
            updatedAt = baseTime * 1_000L,
        )
        devA.liseurDb.annotationDao().upsert(ann0)
        assertEquals(SyncOutcome.Success, devA.changeEngine.sync().outcome)

        // Mint an unpublished put version locally (no upload, so liseur.db holds no ack for it).
        devA.liseurDb.annotationDao().upsert(ann0.copy(note = "fA", updatedAt = (baseTime + 1_000L) * 1_000L))
        val authoredHlc = "0017468000010-0000-dev-a"
        val first = devA.driveSync.annotationSync.collectDirtyRecords(
            permissionId = PERM_ID,
            nextHlc = { authoredHlc },
        )
        val firstPut = first.records.single { it.k == "ann-unpub-put" }
        val minted = devA.driveDb.recordStates().get(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, "ann-unpub-put")!!
        assertEquals(firstPut.fp, minted.versionFp)
        assertNotEquals(minted.versionFp, minted.publishedFp)

        // The authoring clock becomes unknown while lastHlc is bumped by an observed record.
        val raisedHlc = "9999999999999" + authoredHlc.substring(13)
        devA.driveDb.recordStates().upsert(minted.copy(versionHlc = null, lastHlc = raisedHlc))

        // No peer can prove the lost clock, so the retry mints a fresh clock-bound version that
        // supersedes the old one, and keeps that version for later retries.
        val freshHlc = "9999999999999" + "-0001-dev-a"
        val retried = devA.driveSync.annotationSync.collectDirtyRecords(
            permissionId = PERM_ID,
            nextHlc = { freshHlc },
        )
        val retriedPut = retried.records.single { it.k == "ann-unpub-put" }
        val newFp = DriveWireCodec.putVersionFp(DriveWireCodec.DOMAIN_ANNOTATION, retriedPut.body!!, freshHlc)
        assertEquals(DriveRecordState.OP_PUT, retriedPut.op)
        assertEquals(newFp, retriedPut.fp)
        assertNotEquals(minted.versionFp, retriedPut.fp)
        assertNotEquals(raisedHlc, retriedPut.hlc)
        assertEquals(freshHlc, retriedPut.hlc)
        assertTrue(minted.versionFp in retriedPut.anc)
        val retriedState = devA.driveDb.recordStates().get(PERM_ID, DriveWireCodec.DOMAIN_ANNOTATION, "ann-unpub-put")!!
        assertEquals(newFp, retriedState.versionFp)
        assertEquals(freshHlc, retriedState.versionHlc)
        val again = devA.driveSync.annotationSync.collectDirtyRecords(
            permissionId = PERM_ID,
            nextHlc = { error("the stored clock should be reused") },
        )
        val againPut = again.records.single { it.k == "ann-unpub-put" }
        assertEquals(newFp, againPut.fp)
        assertEquals(freshHlc, againPut.hlc)
    }

    // -- Harness helpers ------------------------------------------------------

    private suspend fun computeStats(db: LiseurDatabase, nowMs: Long) = run {
        val booksByUrl = db.bookDao().allOnce().associate { b ->
            b.url to StatsBook(
                bookUrl = b.url,
                title = b.title,
                author = b.author,
                progression = 0.425,
                finished = b.finishedAt != null,
                coverPath = b.userCoverPath,
            )
        }
        val spans = db.readingSessionDao().allOnce().map { s ->
            SessionSpan(
                bookUrl = s.bookUrl,
                startedAt = s.startedAt,
                durationMs = s.durationMs,
                lastReadAt = s.endedAt ?: s.lastCheckpointAt,
                startProgression = s.startProgression,
                endProgression = s.endProgression,
            )
        }
        readingStats(
            sessions = spans,
            books = booksByUrl,
            zone = ZoneOffset.UTC,
            today = Instant.ofEpochMilli(nowMs).atZone(ZoneOffset.UTC).toLocalDate(),
            range = StatsRange.ALL_TIME,
            weekStart = DayOfWeek.MONDAY,
        )
    }

    private suspend fun seedBook(
        device: Phase6Device,
        fileName: String,
        isbn: String,
        title: String,
        author: String,
        fileSeriesName: String? = null,
        fileSeriesIndex: Double? = null,
        content: String = "EPUB-DATA-$fileName-$isbn",
    ): Book {
        val bytes = content.toByteArray()
        val epubFile = File(device.dir, fileName).apply { writeBytes(bytes) }
        val url = epubFile.toURI().toString()
        val fp = BookFingerprints.of(ByteArrayInputStream(bytes))
        val book = Book(
            url = url,
            title = title,
            author = author,
            coverPath = null,
            source = null,
            addedAt = 1_745_000_000_000L,
            lastOpenedAt = null,
            localUri = url,
            downloadState = DownloadState.DOWNLOADED,
            sizeBytes = fp.size,
            fileMetadataChecked = true,
            fileModifiedAt = epubFile.lastModified(),
            fileTitle = title,
            fileAuthor = author,
            fileSeriesName = fileSeriesName,
            fileSeriesIndex = fileSeriesIndex,
            seriesName = fileSeriesName,
            seriesIndex = fileSeriesIndex,
        )
        device.liseurDb.bookDao().upsert(book)
        device.liseurDb.workIdentityDao().upsert(
            BookFingerprintRow(url, fp.sha256, fp.partialMd5, fp.size, epubFile.lastModified(), 1_745_000_000_000L),
        )
        device.liseurDb.bookMetadataDao().upsert(
            BookMetadata.of(url, MetadataSource.FILE, MetadataSnapshot(identifiers = listOf(Identifier("isbn", isbn)))),
        )
        return book
    }

    private fun createDevice(
        deviceId: String,
        compactionDeltaThreshold: Int = DriveCompactor.DEFAULT_DELTA_COUNT_THRESHOLD,
        compactionBytesThreshold: Long = DriveCompactor.DEFAULT_DELTA_BYTES_THRESHOLD,
        compactionMaxPartBytes: Int = DriveWireCodec.MAX_SNAPSHOT_PART_BYTES,
        driveServer: Phase6FakeDriveServer = server,
        clock: (() -> Long)? = null,
    ): Phase6Device {
        val dir = File(tempDir, "$deviceId-${System.nanoTime()}").apply { mkdirs() }
        val coversDir = File(dir, "covers").apply { mkdirs() }
        val liseurDb = Room.inMemoryDatabaseBuilder(context, LiseurDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val driveDb = Room.inMemoryDatabaseBuilder(context, DriveSyncDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val clockRef = AtomicLong(1_745_000_000_000L)
        val effectiveClock: () -> Long = clock ?: { clockRef.addAndGet(10L) }
        val bookRemoval = BookRemoval(
            bookDao = liseurDb.bookDao(),
            sessionDao = liseurDb.readingSessionDao(),
            peerStateDao = liseurDb.syncPeerStateDao(),
            identityDao = liseurDb.workIdentityDao(),
            progressDao = liseurDb.readingProgressDao(),
            annotationDao = liseurDb.annotationDao(),
            annotationSyncDao = liseurDb.annotationSyncDao(),
            inTransaction = { work -> liseurDb.withTransaction { work() } },
            metadataDao = liseurDb.bookMetadataDao(),
            evaluationDao = liseurDb.bookEvaluationDao(),
        )
        val remoteAccount = RemoteAccountRepository(
            dao = liseurDb.remoteServerDao(),
            bookDao = liseurDb.bookDao(),
            progressDao = liseurDb.readingProgressDao(),
            seriesExtraDao = liseurDb.seriesExtraDao(),
            bookRemoval = bookRemoval,
            inTransaction = { work -> liseurDb.withTransaction { work() } },
        )
        val auth = Phase6FakeAuthClient("token-$deviceId")
        val driveSync = DriveLibrarySync(
            context = context,
            database = liseurDb,
            remoteAccount = remoteAccount,
            bookRemoval = bookRemoval,
            switchCoordinator = LibrarySyncSwitchCoordinator(),
            deviceIdGenerator = { deviceId },
            openStore = { driveDb },
            authClient = auth,
            driveApi = driveServer.clientFor(deviceId),
            coversDirProvider = { coversDir },
            coverEncoder = FakeWebpEncoder,
            compactionDeltaThreshold = compactionDeltaThreshold,
            compactionBytesThreshold = compactionBytesThreshold,
            compactionMaxPartBytes = compactionMaxPartBytes,
            clock = effectiveClock,
        )
        return Phase6Device(
            deviceId = deviceId,
            dir = dir,
            coversDir = coversDir,
            liseurDb = liseurDb,
            driveDb = driveDb,
            driveSync = driveSync,
            clockRef = clockRef,
        ).also { openDevices.add(it) }
    }

    private data class Phase6Device(
        val deviceId: String,
        val dir: File,
        val coversDir: File,
        val liseurDb: LiseurDatabase,
        val driveDb: DriveSyncDatabase,
        val driveSync: DriveLibrarySync,
        val clockRef: AtomicLong,
    ) {
        val changeEngine: DriveChangeEngine get() = driveSync.changeEngine

        suspend fun connect(permissionId: String = PERM_ID, email: String = "reader@example.com") {
            driveSync.activateAccount(permissionId, email, now = clockRef.get())
        }

        fun close() {
            liseurDb.close()
            driveDb.close()
        }
    }

    private object FakeWebpEncoder : DriveWebpEncoder {
        override fun encode(sourceBytes: ByteArray, maxLongEdge: Int, quality: Int): EncodedImageFrame =
            EncodedImageFrame(
                bytes = sourceBytes,
                width = 600,
                height = 900,
            )
    }

    private class Phase6FakeAuthClient(private val accessToken: String) : DriveAuthClient {
        override suspend fun authorize(accountEmail: String?, selectAccount: Boolean): DriveAuthResult =
            DriveAuthResult.Authorized(accessToken)
        override suspend fun authorizeSilently(accountEmail: String?): DriveAuthResult =
            DriveAuthResult.Authorized(accessToken)
        override fun parseAuthorizationResult(data: Intent?): DriveAuthResult =
            DriveAuthResult.Authorized(accessToken)
        override suspend fun clearCachedToken(accessToken: String) = Unit
    }

    private class Phase6FakeDriveServer {
        private data class StoredFile(
            val meta: DriveRemoteFile,
            val bytes: ByteArray,
            val space: String,
        )

        private val idGen = AtomicInteger(1)
        private val files = linkedMapOf<String, StoredFile>()
        private val changeLog = mutableListOf<DriveChange>()
        private var hiddenFilterDeviceId: String? = null
        private var hiddenRemoteDevices: Set<String> = emptySet()
        private var hiddenDeltaSeqs: MutableSet<Pair<String, Long>> = mutableSetOf()
        private val staleOnceBytes = mutableMapOf<String, ByteArray>()
        private var remainingDeleteFailures = 0
        private var failSnapshotListing = false
        private var armSnapshotListingFailureAboveSeq: Long? = null
        private var failSnapshotUploadOnNthCall: Int? = null
        private var snapshotUploadAttemptCounter = 0
        private var failAfterSnapshotManifestThroughSeq: Long? = null
        var snapshotUploadCount = 0
            private set
        val downloadedFileIds = mutableSetOf<String>()

        fun serveStaleBytesOnce(fileId: String, bytes: ByteArray) {
            staleOnceBytes[fileId] = bytes.copyOf()
        }

        fun failNextDeletes(count: Int) {
            remainingDeleteFailures = count
        }

        fun failSnapshotListingAfterSnapshotAdvancesBeyond(throughSeq: Long) {
            armSnapshotListingFailureAboveSeq = throughSeq
        }

        fun failSnapshotListingNow() {
            failSnapshotListing = true
        }

        fun clearSnapshotListingFailure() {
            armSnapshotListingFailureAboveSeq = null
            failSnapshotListing = false
        }

        fun plantOrphanSnapshot(deviceId: String): String {
            val id = "orphan-${idGen.getAndIncrement()}"
            val meta = DriveRemoteFile(
                id = id,
                name = "orphan-snapshot",
                mimeType = "application/json",
                parents = listOf(DriveRestClient.SPACE_APPDATA),
                appProperties = mapOf("kind" to DriveFile.KIND_SNAPSHOT, "deviceId" to deviceId),
                size = 2L,
            )
            files[id] = StoredFile(meta, "{}".toByteArray(), DriveRestClient.SPACE_APPDATA)
            return id
        }

        fun failSnapshotUploadOnCall(nthCall: Int?) {
            failSnapshotUploadOnNthCall = nthCall
            snapshotUploadAttemptCounter = 0
        }

        fun failAfterNextSnapshotManifestWrite(throughSeq: Long) {
            failAfterSnapshotManifestThroughSeq = throughSeq
        }

        fun liveSnapshotFilesFor(deviceId: String): List<DriveRemoteFile> =
            liveAppDataFiles().filter {
                it.appProperties["kind"] == DriveFile.KIND_SNAPSHOT &&
                    it.appProperties["deviceId"] == deviceId
            }

        fun hideOtherDeviceDeltasFor(visibleDeviceId: String, hiddenDevices: Set<String> = emptySet()) {
            hiddenFilterDeviceId = visibleDeviceId
            hiddenRemoteDevices = hiddenDevices
        }

        fun hideDeltaSeq(deviceId: String, seq: Long) {
            hiddenDeltaSeqs.add(deviceId to seq)
        }

        fun unhideAll() {
            hiddenFilterDeviceId = null
            hiddenRemoteDevices = emptySet()
            hiddenDeltaSeqs.clear()
        }

        fun liveAppDataFiles(): List<DriveRemoteFile> =
            files.values.filter { it.space == DriveRestClient.SPACE_APPDATA && !it.meta.trashed }.map { it.meta }

        fun rawBytes(fileId: String): ByteArray? = files[fileId]?.bytes

        fun decodeManifestFor(deviceId: String): DriveManifest? {
            val stored = files.values.firstOrNull {
                it.space == DriveRestClient.SPACE_APPDATA &&
                    !it.meta.trashed &&
                    it.meta.appProperties["kind"] == DriveFile.KIND_MANIFEST &&
                    it.meta.appProperties["deviceId"] == deviceId
            } ?: return null
            return DriveWireCodec.decodeManifest(stored.bytes.toString(Charsets.UTF_8))
        }

        fun injectRemoteManifest(manifest: DriveManifest): String {
            val bytes = DriveWireCodec.encodeManifest(manifest).toByteArray(Charsets.UTF_8)
            val id = "inj-manifest-${idGen.getAndIncrement()}"
            val props = mapOf(
                "liseur" to "1",
                "kind" to DriveFile.KIND_MANIFEST,
                "schemaVersion" to manifest.schemaVersion.toString(),
                "deviceId" to manifest.deviceId,
            )
            val meta = DriveRemoteFile(
                id = id,
                name = DriveWireCodec.manifestFileName(manifest.deviceId),
                mimeType = "application/json",
                parents = listOf(DriveRestClient.SPACE_APPDATA),
                appProperties = props,
                size = bytes.size.toLong(),
            )
            files[id] = StoredFile(meta, bytes, DriveRestClient.SPACE_APPDATA)
            changeLog.add(DriveChange(id, false, meta))
            return id
        }

        fun injectRemoteDelta(
            deviceId: String,
            seq: Long,
            createdHlc: String,
            records: List<DriveWireRecord>,
            schemaVersion: Int = DriveWireCodec.SCHEMA_VERSION,
            domains: Map<String, Int> = records.map { it.d }.distinct().associateWith { 1 },
        ): String {
            val batchId = DriveCanonicalJson.batchId(deviceId, seq)
            val batch = DriveDeltaBatch(
                schemaVersion = schemaVersion,
                batchId = batchId,
                deviceId = deviceId,
                seq = seq,
                createdHlc = createdHlc,
                domains = domains,
                records = records,
            )
            val bytes = DriveWireCodec.encodeDeltaBatch(batch).toByteArray(Charsets.UTF_8)
            val id = "inj-delta-${idGen.getAndIncrement()}"
            val props = mapOf(
                "liseur" to "1",
                "kind" to DriveFile.KIND_DELTA,
                "schemaVersion" to schemaVersion.toString(),
                "deviceId" to deviceId,
                "seq" to seq.toString(),
                "batchId" to batchId,
            )
            val meta = DriveRemoteFile(
                id = id,
                name = DriveWireCodec.deltaFileName(deviceId, seq),
                mimeType = "application/json",
                parents = listOf(DriveRestClient.SPACE_APPDATA),
                appProperties = props,
                size = bytes.size.toLong(),
            )
            files[id] = StoredFile(meta, bytes, DriveRestClient.SPACE_APPDATA)
            changeLog.add(DriveChange(id, false, meta))
            return id
        }

        suspend fun advanceStartTokenForNoChanges(device: Phase6Device) {
            device.driveDb.accounts().updateStartPageToken(PERM_ID, changeLog.size.toString())
        }

        private fun isVisibleTo(callerDeviceId: String, file: DriveRemoteFile): Boolean {
            val fileDev = file.appProperties["deviceId"] ?: return true
            val fileSeq = file.appProperties["seq"]?.toLongOrNull()
            if (fileSeq != null && (fileDev to fileSeq) in hiddenDeltaSeqs) return false
            if (hiddenRemoteDevices.isNotEmpty() && fileDev in hiddenRemoteDevices) return false
            val filter = hiddenFilterDeviceId ?: return true
            if (hiddenRemoteDevices.isEmpty() && callerDeviceId == filter && fileDev != filter) return false
            return true
        }

        fun clientFor(callerDeviceId: String): DriveRemoteApi = object : DriveRemoteApi {
            override suspend fun getAbout(accessToken: String) =
                DriveUserAbout(permissionId = PERM_ID, emailAddress = "reader@example.com")

            override suspend fun listLiseurFolders(accessToken: String): List<DriveRemoteFile> =
                files.values
                    .filter {
                        it.space == DriveRestClient.SPACE_DRIVE &&
                            !it.meta.trashed &&
                            it.meta.mimeType == DriveRestClient.FOLDER_MIME_TYPE &&
                            it.meta.name == DriveRestClient.LISEUR_FOLDER_NAME
                    }
                    .map { it.meta }
                    .sortedWith(compareBy({ it.createdTime ?: "" }, { it.id }))

            override suspend fun ensureLiseurFolder(accessToken: String): LiseurFolderResolution {
                val existing = listLiseurFolders(accessToken)
                if (existing.isNotEmpty()) return LiseurFolderResolution(existing.first(), existing)
                val id = "folder-${idGen.getAndIncrement()}"
                val meta = DriveRemoteFile(
                    id = id,
                    name = DriveRestClient.LISEUR_FOLDER_NAME,
                    mimeType = DriveRestClient.FOLDER_MIME_TYPE,
                    appProperties = mapOf("liseur" to "1", "kind" to DriveFile.KIND_FOLDER, "schemaVersion" to "1"),
                    createdTime = "2026-04-01T00:00:00.000Z",
                )
                files[id] = StoredFile(meta, ByteArray(0), DriveRestClient.SPACE_DRIVE)
                changeLog.add(DriveChange(id, false, meta))
                return LiseurFolderResolution(meta, listOf(meta))
            }

            override suspend fun listDriveEpubFiles(accessToken: String): List<DriveRemoteFile> =
                files.values
                    .filter {
                        it.space == DriveRestClient.SPACE_DRIVE &&
                            !it.meta.trashed &&
                            it.meta.appProperties["liseurKind"] == DriveFile.KIND_EPUB
                    }
                    .map { it.meta }

            override suspend fun getStartPageToken(accessToken: String): String = changeLog.size.toString()

            override suspend fun listChanges(
                accessToken: String,
                pageToken: String,
                pageSize: Int,
            ): DriveChangesPage {
                val idx = pageToken.toIntOrNull()
                    ?: throw DriveInvalidPageTokenException("invalid token", 400)
                val visible = mutableListOf<DriveChange>()
                var firstHiddenIdx: Int? = null
                for (i in idx until changeLog.size) {
                    val change = changeLog[i]
                    val file = change.file
                    if (file == null || isVisibleTo(callerDeviceId, file)) {
                        visible.add(change)
                    } else if (firstHiddenIdx == null) {
                        firstHiddenIdx = i
                    }
                }
                return DriveChangesPage(
                    changes = visible,
                    nextPageToken = null,
                    newStartPageToken = (firstHiddenIdx ?: changeLog.size).toString(),
                )
            }

            override suspend fun listAppDataFiles(
                accessToken: String,
                query: String?,
                pageSize: Int,
            ): List<DriveRemoteFile> {
                if (failSnapshotListing && query?.contains(DriveFile.KIND_SNAPSHOT) == true) {
                    throw java.io.IOException("injected snapshot listing failure")
                }
                return files.values
                    .filter { it.space == DriveRestClient.SPACE_APPDATA && !it.meta.trashed && isVisibleTo(callerDeviceId, it.meta) }
                    .map { it.meta }
            }

            override suspend fun findAppDataFileByBatchId(
                accessToken: String,
                batchId: String,
            ): DriveRemoteFile? = files.values.firstOrNull {
                it.space == DriveRestClient.SPACE_APPDATA &&
                    !it.meta.trashed &&
                    it.meta.appProperties["batchId"] == batchId
            }?.meta

            override suspend fun downloadMedia(accessToken: String, fileId: String): ByteArray {
                downloadedFileIds.add(fileId)
                staleOnceBytes.remove(fileId)?.let { return it }
                val stored = files[fileId] ?: throw DriveNotFoundException("Missing $fileId", fileId)
                if (stored.meta.trashed) throw DriveNotFoundException("Trashed $fileId", fileId)
                return stored.bytes.copyOf()
            }

            override suspend fun uploadAppDataJsonBatch(
                accessToken: String,
                name: String,
                jsonPayload: ByteArray,
                appProperties: Map<String, String>,
            ): DriveRemoteFile {
                val batchId = appProperties["batchId"]
                if (batchId != null) {
                    findAppDataFileByBatchId(accessToken, batchId)?.let { return it }
                }
                return createAppDataFile(accessToken, name, "application/json", jsonPayload, appProperties)
            }

            override suspend fun createAppDataFile(
                accessToken: String,
                name: String,
                mimeType: String,
                content: ByteArray,
                appProperties: Map<String, String>,
            ): DriveRemoteFile {
                val id = "appdata-${idGen.getAndIncrement()}"
                val meta = DriveRemoteFile(
                    id = id,
                    name = name,
                    mimeType = mimeType,
                    parents = listOf(DriveRestClient.SPACE_APPDATA),
                    appProperties = appProperties,
                    size = content.size.toLong(),
                )
                files[id] = StoredFile(meta, content.copyOf(), DriveRestClient.SPACE_APPDATA)
                changeLog.add(DriveChange(id, false, meta))
                maybeCrashAfterSnapshotManifestWrite(appProperties, content)
                return meta
            }

            override suspend fun updateFileMedia(
                accessToken: String,
                fileId: String,
                mimeType: String,
                content: ByteArray,
                appProperties: Map<String, String>?,
            ): DriveRemoteFile {
                val existing = files[fileId] ?: throw DriveNotFoundException("Missing $fileId", fileId)
                val effectiveProps = appProperties ?: existing.meta.appProperties
                val updatedMeta = existing.meta.copy(
                    mimeType = mimeType,
                    appProperties = effectiveProps,
                    size = content.size.toLong(),
                )
                files[fileId] = existing.copy(meta = updatedMeta, bytes = content.copyOf())
                changeLog.add(DriveChange(fileId, false, updatedMeta))
                maybeCrashAfterSnapshotManifestWrite(effectiveProps, content)
                return updatedMeta
            }

            private fun maybeCrashAfterSnapshotManifestWrite(
                props: Map<String, String>,
                content: ByteArray,
            ) {
                val armedSeq = armSnapshotListingFailureAboveSeq
                if (armedSeq != null && props["kind"] == DriveFile.KIND_MANIFEST) {
                    val published = runCatching { DriveWireCodec.decodeManifest(content.toString(Charsets.UTF_8)) }.getOrNull()
                    if ((published?.snapshot?.throughSeq ?: 0L) > armedSeq) failSnapshotListing = true
                }
                val targetSeq = failAfterSnapshotManifestThroughSeq ?: return
                if (props["kind"] != DriveFile.KIND_MANIFEST) return
                val decoded = runCatching { DriveWireCodec.decodeManifest(content.toString(Charsets.UTF_8)) }.getOrNull()
                if (decoded?.snapshot?.throughSeq == targetSeq) {
                    failAfterSnapshotManifestThroughSeq = null
                    throw java.io.IOException("Simulated crash between remote manifest publication and local state commit")
                }
            }

            override suspend fun deleteFile(accessToken: String, fileId: String) {
                if (remainingDeleteFailures > 0) {
                    remainingDeleteFailures--
                    throw DriveHttpException("Transient 503 during delete", 503)
                }
                val removed = files.remove(fileId) ?: throw DriveNotFoundException("Missing $fileId", fileId)
                changeLog.add(DriveChange(fileId, removed = true, file = null))
                removed.meta.id
            }

            override suspend fun trashFile(accessToken: String, fileId: String): DriveRemoteFile {
                val existing = files[fileId] ?: throw DriveNotFoundException("Missing $fileId", fileId)
                val trashed = existing.meta.copy(trashed = true)
                files[fileId] = existing.copy(meta = trashed)
                changeLog.add(DriveChange(fileId, removed = false, file = trashed))
                return trashed
            }

            override suspend fun initiateResumableUpload(
                accessToken: String,
                name: String,
                mimeType: String,
                totalBytes: Long,
                parents: List<String>,
                appProperties: Map<String, String>,
            ): String = throw UnsupportedOperationException()

            override suspend fun queryResumableUploadOffset(
                accessToken: String,
                sessionUri: String,
                totalBytes: Long,
            ): ResumableUploadStatus = throw UnsupportedOperationException()

            override suspend fun uploadResumableChunk(
                accessToken: String,
                sessionUri: String,
                chunk: ByteArray,
                offset: Long,
                totalBytes: Long,
                mimeType: String,
            ): ResumableUploadStatus = throw UnsupportedOperationException()

            override suspend fun uploadResumableFile(
                accessToken: String,
                name: String,
                mimeType: String,
                totalBytes: Long,
                parents: List<String>,
                appProperties: Map<String, String>,
                existingSessionUri: String?,
                chunkSizeBytes: Int,
                openStream: () -> InputStream,
                onSessionUri: suspend (String) -> Unit,
                onProgress: suspend (Long, String) -> Unit,
            ): DriveRemoteFile {
                val bytes = openStream().use { it.readBytes() }
                val isAppData = DriveRestClient.SPACE_APPDATA in parents
                if (isAppData && appProperties["kind"] == DriveFile.KIND_SNAPSHOT) {
                    snapshotUploadAttemptCounter++
                    if (failSnapshotUploadOnNthCall != null && snapshotUploadAttemptCounter == failSnapshotUploadOnNthCall) {
                        throw java.io.IOException("Simulated mid-multipart snapshot upload failure at call $snapshotUploadAttemptCounter")
                    }
                    snapshotUploadCount++
                }
                val space = if (isAppData) DriveRestClient.SPACE_APPDATA else DriveRestClient.SPACE_DRIVE
                val prefix = if (isAppData) "snap" else "epub"
                val id = "$prefix-${idGen.getAndIncrement()}"
                val meta = DriveRemoteFile(
                    id = id,
                    name = name,
                    mimeType = mimeType,
                    parents = parents,
                    appProperties = appProperties,
                    size = bytes.size.toLong(),
                )
                files[id] = StoredFile(meta, bytes, space)
                changeLog.add(DriveChange(id, false, meta))
                return meta
            }

            override suspend fun downloadResumable(
                accessToken: String,
                fileId: String,
                destination: OutputStream,
                startOffset: Long,
                onRestartFromZero: () -> Unit,
                onProgress: (Long) -> Unit,
            ): DriveDownloadResult {
                val stored = files[fileId] ?: throw DriveNotFoundException("Missing $fileId", fileId)
                if (stored.meta.trashed) throw DriveNotFoundException("Trashed $fileId", fileId)
                val slice = stored.bytes.copyOfRange(startOffset.toInt(), stored.bytes.size)
                destination.write(slice)
                onProgress(stored.bytes.size.toLong())
                return DriveDownloadResult(
                    bytesWritten = slice.size.toLong(),
                    totalBytes = stored.bytes.size.toLong(),
                    restartedFromZero = false,
                )
            }
        }
    }

    private companion object {
        const val PERM_ID = "perm-phase6-account"
    }
}
