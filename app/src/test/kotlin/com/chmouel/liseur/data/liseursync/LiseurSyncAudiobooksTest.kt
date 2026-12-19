package com.chmouel.liseur.data.liseursync

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertTrue
import org.junit.Test

class LiseurSyncAudiobooksTest {
    @Test
    fun `a broken map falls back to audio only while the recording is still available`() = runBlocking {
        val timeline = optionalTimeline({ true }) { throw IllegalArgumentException("Invalid offset") }
        assertTrue(timeline.passages.isEmpty())
    }

    @Test(expected = IllegalStateException::class)
    fun `a removed recording cannot fall back to audio only`() {
        runBlocking { optionalTimeline({ false }) { error("Removed") } }
    }

    @Test(expected = CancellationException::class)
    fun `a cancelled map request does not start audio`() {
        runBlocking { optionalTimeline({ true }) { throw CancellationException() } }
    }

    @Test
    fun `cancel interrupts a stalled transcript even after the headers arrived`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().body("[]").bodyDelay(5, TimeUnit.SECONDS).build())
            val call = OkHttpClient().newCall(Request.Builder().url(server.url("/map")).build())
            val headers = CompletableDeferred<Unit>()
            val load = async(Dispatchers.IO) {
                call.readRecording {
                    headers.complete(Unit)
                    it.body.string()
                }
            }
            withTimeout(5000) { headers.await() }
            withTimeout(2000) { load.cancelAndJoin() }
            assertTrue(call.isCanceled())
        }
    }
}
