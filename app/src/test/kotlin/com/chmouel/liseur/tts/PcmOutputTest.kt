package com.chmouel.liseur.tts

import android.app.Application
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class PcmOutputTest {
    @Test
    fun punctuationReplacesExcessEdgeSilenceAndKeepsTheOriginalOffsets() {
        val ms = SpeechAudio.SAMPLE_RATE / 1000
        val pcm = ByteArray(1500 * ms * 2)
        pcm.fill(32, 300 * ms * 2, 1000 * ms * 2)
        pcm[20] = 100
        pcm[pcm.lastIndex] = 100
        val clip = speechClip(pcm, 0, "“Hello!”")
        assertEquals(280 * ms, clip.from)
        assertEquals(1020 * ms, clip.end)
        assertEquals(310 * ms, clip.pause)
        assertEquals(430 * ms, speechClip(pcm, 0, "Hi!", 450).pause)
        val total = clip.frames + clip.pause
        assertEquals(total - 80 * ms, clip.handoff(total, 1f))
        assertEquals(total - 160 * ms, clip.handoff(total, 2f))
        assertEquals(total - 240 * ms, clip.handoff(total, 3f))
        assertEquals(600 * ms, speechClip(pcm, 600 * ms, "Hello.").from)
        assertEquals(480 * ms, speechClip(pcm, 0, "Wait…").pause)
        assertEquals(110 * ms, speechClip(pcm, 0, "Here,").pause)
        val fragment = speechClip(pcm, 0, "More")
        assertEquals(40 * ms, fragment.pause)
        val fast = fragment.paddedFrames(0, 3f)
        assertEquals(240 * ms, fast - fragment.frames)
        assertEquals(fragment.frames, fragment.handoff(fast, 3f))
    }

    @Test
    fun sentenceBreaksKeepTheirDurationAtListeningSpeed() {
        val ms = SpeechAudio.SAMPLE_RATE / 1000
        val pcm = ByteArray(1000 * ms * 2) { 32 }
        for (text in listOf("Done.", "«Fini.»", "„Fertig.“", "「完了。」", "समाप्त।")) {
            val clip = speechClip(pcm, 0, text)
            for (speed in listOf(0.75f, 1f, 1.5f, 3f)) {
                val silence = clip.paddedFrames(0, speed) - clip.frames
                assertEquals(text, (300 * ms * speed).toInt(), silence)
            }
        }
        assertEquals(330 * ms, speechClip(pcm, 0, "حقًا؟").pause)
        assertEquals(1000 * ms, speechClip(pcm, 0, "Done.", boundaryMs = 1000).pause)
    }

    @Test
    fun previewsAndQuietClipsKeepTheirDuration() {
        val pcm = ByteArray(8000)
        assertEquals(SpeechClip(0, 4000, 0), speechClip(pcm, 0, "Quiet."))
        pcm[1000] = 100
        assertEquals(SpeechClip(0, 4000, 0), speechClip(pcm, 0, null))
    }

    @Test
    fun consecutiveRequestsStartOnceAndHaltReturnsAnOriginalFrame() = runTest {
        val output = AudioTrackPcmOutput(writer = StandardTestDispatcher(testScheduler))
        val pcm = ByteArray(SpeechAudio.SAMPLE_RATE * 2)
        pcm.fill(64, 8000, 32000)
        var starts = 0
        try {
            output.play(pcm, text = "First.") { starts++ }
            output.play(pcm, text = "Second.") { starts++ }
            assertEquals(2, starts)
            assertEquals(16080 + SpeechAudio.SAMPLE_RATE / 50, output.halt())
            assertNull(output.halt())
        } finally {
            output.release()
        }
    }

    @Test
    fun progressivePlaybackKeepsOriginalPositionAndAnnouncesOnce() = runTest {
        val output = AudioTrackPcmOutput(writer = StandardTestDispatcher(testScheduler))
        val pcm = ByteArray(48000) { 32 }
        var starts = 0
        try {
            val first = output.playPrefix(DeviceFeed.Prefix(pcm, 8000), 0) { starts++ }
            val second = output.playPrefix(DeviceFeed.Prefix(pcm, 16000), first) { starts++ }
            assertTrue(first in 1 until second)
            assertEquals(second, output.halt())
            val resumed = output.playPrefix(DeviceFeed.Prefix(pcm, 8000), 0) { starts++ }
            output.finishStream(pcm, resumed, "Hello.")
            assertEquals(24000, output.halt())
            assertEquals(2, starts)
        } finally {
            output.release()
        }
    }

    @Test
    fun completedAudioKeepsItsHeardPositionUntilHalted() = runTest {
        var speed = 1.3f
        val output = AudioTrackPcmOutput(speed = { speed }, writer = StandardTestDispatcher(testScheduler))
        val frames = 3 * SpeechAudio.SAMPLE_RATE
        val pcm = ByteArray(frames * 2)
        try {
            output.play(pcm)
            assertEquals(frames, output.halt())
            assertNull(output.halt())

            speed = 2.4f
            output.play(pcm, fromFrame = SpeechAudio.SAMPLE_RATE)
            assertEquals(frames, output.halt())
        } finally {
            output.release()
        }
    }

    @Test
    fun `the pcm buffer is sized for the fastest speed`() {
        val minimumBytes = 1928
        val bytes = speechBufferBytes(minimumBytes)
        assertEquals(0, bytes % 2)
        assertTrue(bytes / 2 >= minimumBytes / 2 * ReadAloudSpeed.MAX)
    }
}
