package com.chmouel.liseur.audiobook

import android.app.Application
import com.chmouel.liseur.data.remote.Recording
import java.io.File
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
