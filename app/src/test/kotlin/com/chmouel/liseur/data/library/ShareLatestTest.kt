package com.chmouel.liseur.data.library

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShareLatestTest {

    @Test
    fun `concurrent collectors share a single upstream subscription`() = runTest(UnconfinedTestDispatcher()) {
        var subscriptions = 0
        val feed = Channel<Int>(Channel.UNLIMITED)
        val shared = flow {
            subscriptions++
            for (item in feed) emit(item)
        }.shareLatest(backgroundScope)

        val seenA = mutableListOf<Int>()
        val seenB = mutableListOf<Int>()
        val jobA = backgroundScope.launch { shared.collect { seenA += it } }
        val jobB = backgroundScope.launch { shared.collect { seenB += it } }

        feed.send(1)
        feed.send(2)

        assertEquals(1, subscriptions)
        assertEquals(2, seenA.last())
        assertEquals(2, seenB.last())

        jobA.cancel()
        jobB.cancel()
    }

    @Test
    fun `stalled collector drops obsolete snapshots and receives the latest value`() = runTest(UnconfinedTestDispatcher()) {
        val feed = Channel<Int>(Channel.UNLIMITED)
        val shared = flow {
            for (item in feed) emit(item)
        }.shareLatest(backgroundScope)

        val firstReceived = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val seen = mutableListOf<Int>()

        val job = backgroundScope.launch {
            shared.collect { value ->
                seen += value
                if (value == 1) {
                    firstReceived.complete(Unit)
                    release.await()
                }
            }
        }

        feed.send(1)
        firstReceived.await()

        for (i in 2..100) {
            feed.send(i)
        }

        release.complete(Unit)

        assertEquals(listOf(1, 100), seen)

        job.cancel()
    }

    @Test
    fun `drops cached value once all collectors leave and timeout expires`() = runTest(UnconfinedTestDispatcher()) {
        val feed = Channel<Int>(Channel.UNLIMITED)
        val shared = flow {
            for (item in feed) emit(item)
        }.shareLatest(backgroundScope)

        val firstSeen = mutableListOf<Int>()
        val firstJob = backgroundScope.launch { shared.collect { firstSeen += it } }
        feed.send(42)
        assertEquals(listOf(42), firstSeen)

        firstJob.cancel()
        advanceTimeBy(5_001)

        val secondSeen = mutableListOf<Int>()
        val secondJob = backgroundScope.launch { shared.collect { secondSeen += it } }
        assertEquals(emptyList<Int>(), secondSeen)

        feed.send(99)
        assertEquals(listOf(99), secondSeen)

        secondJob.cancel()
    }
}
