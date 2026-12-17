package com.chmouel.liseur.audiobook

import android.app.Application
import com.chmouel.liseur.data.remote.Recording
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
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

    @Test fun onlyRestoresTheSameRecordingAndReadingBaseline() {
        val audio = recording()
        storage.save(audio, 202619L, 3L, null)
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

    @Test fun accountRekeyKeepsResumeAndDisconnectDropsIt() = runBlocking {
        storage.save(recording(), 2100L, 3L, null)
        storage.rekey("alice", "alice-id")
        assertNull(storage.resume(recording()))
        assertEquals(2100L, storage.restore(recording("alice-id"), 3L))
        storage.forget("alice-id")
        assertNull(storage.resume(recording("alice-id")))
    }

    @Test fun disconnectForgetsOnlyThatAccount() = runBlocking {
        val alice = recording()
        val bob = recording("bob")
        storage.save(alice, 900L, null, null)
        storage.save(bob, 1200L, null, null)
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
        files.forgetBooks(listOf("story"))
        assertFalse(moved.exists())
        assertTrue(bob.exists())
        storage.forget("bob")
        assertFalse(bob.exists())
    }

    @Test fun rekeyRefusesExistingDestinationEvenWithoutLocalAudio() = runBlocking {
        storage.save(recording(), 2100L, 3L, null)
        val existing = storage.files.directory("alice-id", "story").resolve("snapshot")
        storage.files.save(existing, { true }) { it.resolve("0").writeText("track") }

        assertFalse(storage.rekey("alice", "alice-id"))
        assertEquals(2100L, storage.restore(recording(), 3L))
        assertEquals("track", existing.resolve("0").readText())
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
}
