package com.nexus.music.rooms

import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectNowSignalTest {
    @Test
    fun networkChangeInterruptsTwentySecondBackoffWithinOneSecond() = runTest {
        val signal = ReconnectNowSignal()
        val waiting = async { signal.awaitBackoff(20_000L) }
        runCurrent()
        advanceTimeBy(250L)
        signal.request()
        runCurrent()
        assertTrue(waiting.await())
        assertTrue(testScheduler.currentTime < 1_000L)
    }

    @Test
    fun consumedRequestDoesNotLeakIntoNextHealthySocketLifetime() = runTest {
        val signal = ReconnectNowSignal()
        signal.request()
        assertTrue(signal.awaitBackoff(20_000L))
        assertFalse(signal.awaitBackoff(20_000L))
    }

    @Test
    fun ordinaryBackoffStillExpiresWithoutARequest() = runTest {
        val signal = ReconnectNowSignal()
        val waiting = async { signal.awaitBackoff(20_000L) }
        runCurrent()
        advanceTimeBy(19_999L)
        assertFalse(waiting.isCompleted)
        advanceTimeBy(1L)
        assertFalse(waiting.await())
    }
}
