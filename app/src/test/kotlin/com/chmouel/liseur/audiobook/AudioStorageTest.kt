package com.chmouel.liseur.audiobook

import android.app.Application
import com.chmouel.liseur.data.remote.Recording
import com.chmouel.liseur.data.remote.RecordingSource
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class AudioStorageTest {
    private val storage = AudioStorage(RuntimeEnvironment.getApplication())

    private fun recording(account: String = "alice", revision: String = "audio", snapshot: String = "map") =
        Recording(
            "Story", "Sync", AudioTracks(listOf(0L), 300000L), emptyList(),
            audioKey(account) + audioKey("book", "edition", revision), snapshot, true,
            load = { Timeline(emptyList()) }, media = { emptyList() }, valid = flowOf(true), revalidate = { true },
        )

    private fun embedded(edition: String): Recording {
        val key = overlayKey("book", edition, overlayDigest(emptyList()))
        return Recording("Book", "EPUB", AudioTracks(listOf(0L), 300000L), emptyList(),
            key, key, true, load = { Timeline(emptyList()) }, media = { emptyList() },
            valid = flowOf(true), revalidate = { true },
            source = RecordingSource.EMBEDDED)
    }

    @Test fun discoveryOrderDoesNotOverrideAPickOrActiveRecording() {
        val remote = recording()
        val local = embedded("first")
        val early = NarrationOptions(OverlayState.PREPARING, listOf(remote))
        val ready = NarrationOptions(OverlayState.READY, listOf(local, remote))
        assertEquals(remote, early.preferred(null, null))
        assertEquals(local, ready.preferred(null, null))
        assertEquals(remote, ready.preferred(null, remote.checkpointKey))
        assertEquals(remote, ready.preferred(remote.downloadKey, local.checkpointKey))
        assertEquals(local, ready.preferred(local.downloadKey, remote.checkpointKey))
    }

    @Test fun embeddedResumeIsLocalAndEditionSpecific() = runBlocking {
        val original = embedded("first")
        storage.save(original, 1000L, 3L, null, "book")
        storage.forget("alice")
        assertEquals(1000L, storage.restore(original, 3L))
        assertEquals(1000L, storage.resume(original))
        assertNull(storage.resume(embedded("replacement")))
        assertNull(storage.restore(embedded("replacement"), 3L))
        assertFalse(NarrationOptions(OverlayState.READY, listOf(original), remotePending = true).pending)
        assertTrue(NarrationOptions(OverlayState.ABSENT, remotePending = true).pending)
        assertTrue(NarrationOptions(OverlayState.FAILED, remotePending = true).pending)
        assertFalse(NarrationOptions(OverlayState.FAILED).pending)
    }

    @Test fun onlyRestoresTheSameRecordingAndReadingBaseline() {
        val audio = recording()
        storage.save(audio, 202619L, 3L, null, "book")
        assertEquals(202619L, storage.restore(audio, 3L))
        assertNull(storage.restore(audio, 4L))
        assertNull(storage.restore(recording(snapshot = "new"), 3L))
        assertNull(storage.resume(recording(revision = "new")))
        storage.captured(audio, 4L)
        assertEquals(202619L, storage.restore(audio, 4L))
        storage.dismiss()
        assertNull(storage.restore(audio, 4L))
        assertEquals(202619L, storage.resume(audio))
    }

    @Test fun activeRecordingIdentifiesOnlyTheCurrentBookAndRevision() = runBlocking {
        val audio = recording()
        storage.save(audio, 1000L, 3L, null, "story")
        storage.markListened("story")
        val reopened = AudioStorage(RuntimeEnvironment.getApplication())
        assertEquals(AudioStorage.ActiveRecording("story", 3L), reopened.activeRecording.first())
        storage.captured(audio, 4L)
        assertEquals(AudioStorage.ActiveRecording("story", 4L), reopened.activeRecording.first())
        storage.dismiss()
        assertNull(reopened.activeRecording.first())
        assertTrue(reopened.hasListened("story"))
    }

    @Test fun listeningHistorySurvivesClosingThePlayerAndReopeningStorage() = runBlocking {
        storage.markListened("first")
        storage.markListened("second")
        storage.dismiss()
        val reopened = AudioStorage(RuntimeEnvironment.getApplication())
        assertTrue(reopened.hasListened("first"))
        assertFalse(reopened.hasListened("unheard"))
        reopened.forgetBooks(listOf("first"))
        assertFalse(reopened.hasListened("first"))
        assertTrue(reopened.hasListened("second"))
    }

    @Test fun forgetBooksClearsCheckpointsSoHistoryStaysForgotten() = runBlocking {
        val audio = recording()
        storage.save(audio, 1000L, 3L, null, "story")
        storage.markListened("story")
        assertTrue(storage.hasListened("story"))
        storage.forgetBooks(listOf("story"))
        assertFalse(storage.hasListened("story"))
        assertNull(storage.resume(audio))
        assertNull(storage.restore(audio, 3L))
    }

    @Test fun resumesOnlyAnUnambiguousRecording() {
        val first = recording()
        val second = recording(revision = "second")
        val recordings = listOf(first, second)
        assertNull(storage.resumableRecording(recordings))
        storage.save(first, 10_000L, null, null, "book")
        storage.dismiss()
        assertEquals(first, storage.resumableRecording(recordings))
        storage.save(second, 20_000L, null, null, "book")
        assertEquals(second, storage.resumableRecording(recordings))
        storage.dismiss()
        assertNull(storage.resumableRecording(recordings))
    }

    @Test fun accountRekeyKeepsResumeAndDisconnectDropsIt() = runBlocking {
        storage.save(recording(), 2100L, 3L, null, "book")
        storage.rekey("alice", "alice-id")
        assertNull(storage.resume(recording()))
        assertEquals(2100L, storage.restore(recording("alice-id"), 3L))
        storage.forget("alice-id")
        assertNull(storage.resume(recording("alice-id")))
    }

    @Test fun disconnectForgetsOnlyThatAccount() = runBlocking {
        val alice = recording()
        val bob = recording("bob")
        storage.save(alice, 900L, null, null, "book")
        storage.save(bob, 1200L, null, null, "book")
        storage.forget("alice")
        assertNull(storage.resume(alice))
        assertEquals(1200L, storage.restore(bob, null))
    }

    @Test fun savedFilesFollowTheAccountAndAreRemovedWithTheirBook() = runBlocking {
        val files = storage.files
        val alice = files.directory("alice", "story").resolve("snapshot")
        val bob = files.directory("bob", "another").resolve("snapshot")
        for (dir in listOf(alice, bob)) {
            files.save(dir, { true }) { it.resolve("0").writeText("track") }
        }
        storage.rekey("alice", "alice-id")
        val moved = files.directory("alice-id", "story").resolve("snapshot")
        assertFalse(alice.exists())
        assertEquals("track", moved.resolve("0").readText())
        val recording = recording(account = "alice-id")
        storage.save(recording, 1200L, null, null, "story")
        assertTrue(files.hasBook("story"))
        files.forgetBooks(listOf("story"))
        assertFalse(files.hasBook("story"))
        assertEquals(1200L, storage.resume(recording))
        assertTrue(files.hasBook("another"))
        assertFalse(moved.exists())
        assertTrue(bob.exists())
        storage.forget("bob")
        assertFalse(bob.exists())
    }

    @Test fun rekeyRefusesExistingDestinationEvenWithoutLocalAudio() = runBlocking {
        storage.save(recording(), 2100L, 3L, null, "book")
        val existing = storage.files.directory("alice-id", "story").resolve("snapshot")
        storage.files.save(existing, { true }) { it.resolve("0").writeText("track") }

        assertFalse(storage.rekey("alice", "alice-id"))
        assertEquals(2100L, storage.restore(recording(), 3L))
        assertEquals("track", existing.resolve("0").readText())
    }

    @Test fun stalePartialAudioIsKeptOnlyForLiveDownloads() = runBlocking {
        val files = storage.files
        val book = files.directory("alice", "story")
        for (key in listOf("paused", "abandoned", "recent")) {
            val part = book.resolve("$key.part").apply { mkdirs() }
            val marker = part.resolve("resume")
            marker.writeText(key)
            if (key != "recent") assertTrue(marker.setLastModified(1L))
        }
        files.pruneAbandonedDownloads { it == "paused" }
        assertTrue(book.resolve("paused.part").exists())
        assertTrue(book.resolve("recent.part").exists())
        assertFalse(book.resolve("abandoned.part").exists())
    }

    @Test fun startupRemovesOnlyAbandonedDownloads() = runBlocking {
        val files = storage.files
        val book = files.directory("alice", "story")
        val partial = book.resolve("old.part").apply { mkdirs() }
        partial.resolve("0").writeText("unfinished")
        val saved = book.resolve("saved").apply { mkdirs() }
        saved.resolve("0").writeText("complete")

        files.save(book.resolve("new"), { true }) { temp ->
            assertFalse(partial.exists())
            files.clearInterruptedDownloads()
            assertTrue(temp.isDirectory)
            assertEquals("complete", saved.resolve("0").readText())
        }
    }

    @Test fun cancellationDuringFinalValidationRemovesTheRecording() = runBlocking {
        val files = storage.files
        val dir = files.directory("alice", "story").resolve("snapshot")
        var written = false
        val result = runCatching {
            files.save(dir, {
                if (written) {
                    assertFalse(dir.exists())
                    throw CancellationException()
                }
                true
            }) {
                it.resolve("recording.json").writeText("{}")
                written = true
            }
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertTrue(dir.parentFile!!.listFiles().isNullOrEmpty())
    }

    @Test fun invalidatedDownloadNeverBecomesPlayable() = runBlocking {
        val files = storage.files
        val dir = files.directory("alice", "story").resolve("snapshot")
        var current = true
        val result = runCatching {
            files.save(dir, { current }) { temp ->
                temp.resolve("0").writeText("track")
                current = false
            }
        }
        assertTrue(result.isFailure)
        assertTrue(dir.parentFile!!.listFiles().isNullOrEmpty())
    }

    @Test fun initSweepsOrphanLoadingTempFilesWithoutTouchingCachedFiles() {
        val context = RuntimeEnvironment.getApplication()
        val cache = File(context.cacheDir, "recordings").apply { mkdirs() }
        val orphan = File(cache, "loading12345.tmp").apply { writeText("partial") }
        val cached = File(cache, audioKey("alice") + audioKey("book")).apply { writeText("complete") }
        val otherTmp = File(cache, "other.tmp").apply { writeText("keep") }

        AudioStorage(context)

        assertFalse(orphan.exists())
        assertTrue(cached.exists())
        assertTrue(otherTmp.exists())
    }

    @Test fun discardPartialDeletesMatchingPartDirectoryOnly() = runBlocking {
        val files = storage.files
        val snapshot = audioKey("snapshot-1")
        val otherSnapshot = audioKey("snapshot-2")
        val key = audioKey("alice") + audioKey("story", "ed", "rev") + snapshot
        val bookDir = files.directory("alice", "story")
        val targetPart = bookDir.resolve("$snapshot.part").apply { mkdirs() }
        targetPart.resolve("resume").writeText(key)
        targetPart.resolve("0.partial").writeText("bytes")
        val siblingPart = bookDir.resolve("$otherSnapshot.part").apply { mkdirs() }
        siblingPart.resolve("0.partial").writeText("keep")
        val savedDir = bookDir.resolve(snapshot).apply { mkdirs() }
        savedDir.resolve("0").writeText("complete")

        files.discardPartial("story", "not-a-valid-key")
        assertTrue(targetPart.exists())

        files.discardPartial("story", key)

        assertFalse(targetPart.exists())
        assertTrue(siblingPart.exists())
        assertTrue(savedDir.exists())
    }

    @Test fun saveWithMismatchedResumeKeyCleansUpOldPartialDirectory() = runBlocking {
        val files = storage.files
        val destination = files.directory("alice", "story").resolve("snapshot")
        val part = destination.resolveSibling("snapshot.part")

        val interrupted = runCatching {
            files.save(destination, { true }, resumeKey = "key-1") { temp ->
                temp.resolve("0.partial").writeText("old-partial")
                throw IOException("network dropped")
            }
        }
        assertTrue(interrupted.exceptionOrNull() is IOException)
        assertTrue(part.resolve("0.partial").exists())
        assertEquals("key-1", part.resolve("resume").readText())

        // Matching resumeKey keeps prior partial track data.
        var sawOldPartial = false
        val interruptedAgain = runCatching {
            files.save(destination, { true }, resumeKey = "key-1") { temp ->
                sawOldPartial = temp.resolve("0.partial").isFile
                throw CancellationException()
            }
        }
        assertTrue(interruptedAgain.exceptionOrNull() is CancellationException)
        assertTrue(sawOldPartial)
        assertTrue(part.resolve("0.partial").exists())

        // Mismatched resumeKey wipes the previous .part directory before writing.
        var hadStaleFile = true
        files.save(destination, { true }, resumeKey = "key-2") { temp ->
            hadStaleFile = temp.resolve("0.partial").exists()
            assertEquals("key-2", temp.resolve("resume").readText())
            temp.resolve("0").writeText("fresh-track")
        }
        assertFalse(hadStaleFile)
        assertFalse(part.exists())
        assertEquals("fresh-track", destination.resolve("0").readText())
    }

    @Test fun forgetBooksSerializesAgainstInFlightSaveForTheSameBook() = runBlocking {
        val files = storage.files
        val destination = files.directory("alice", "story").resolve("snapshot")
        val enteredSave = CompletableDeferred<Unit>()
        val finishSave = CompletableDeferred<Unit>()
        val events = java.util.Collections.synchronizedList(mutableListOf<String>())

        val saving = launch(Dispatchers.IO) {
            files.save(destination, { true }) { temp ->
                events += "save-start"
                temp.resolve("0").writeText("track")
                enteredSave.complete(Unit)
                finishSave.await()
                events += "save-end"
            }
        }
        withTimeout(5_000) { enteredSave.await() }

        val forgetting = launch(Dispatchers.IO) {
            files.forgetBooks(listOf("story"))
            events += "forget-end"
        }
        Thread.sleep(50)
        assertEquals(listOf("save-start"), events.toList())
        assertFalse(forgetting.isCompleted)

        finishSave.complete(Unit)
        withTimeout(5_000) {
            saving.join()
            forgetting.join()
        }
        assertEquals(listOf("save-start", "save-end", "forget-end"), events.toList())
        assertFalse(files.hasBook("story"))
        assertFalse(destination.exists())
    }
}
