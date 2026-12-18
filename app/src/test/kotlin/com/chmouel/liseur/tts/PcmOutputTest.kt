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
