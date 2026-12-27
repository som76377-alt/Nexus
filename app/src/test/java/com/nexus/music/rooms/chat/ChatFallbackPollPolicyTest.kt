package com.nexus.music.rooms.chat

import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ChatFallbackPollPolicyTest {
    @Test
    fun joinedSocketWithRecentHeartbeatUsesFiveSeconds() {
        assertTrue(ChatFallbackPollPolicy.isHealthy(true, 70_000L, 100_000L))
        assertEquals(5_000L, ChatFallbackPollPolicy.intervalMs(true, 1_000L, 100_000L))
    }

    @Test
    fun unjoinedOrStaleHeartbeatUsesFourSecondsThenTen() {
        assertFalse(ChatFallbackPollPolicy.isHealthy(false, 90_000L, 100_000L))
        assertFalse(ChatFallbackPollPolicy.isHealthy(true, 69_999L, 100_000L))
        assertEquals(4_000L, ChatFallbackPollPolicy.intervalMs(false, 10_000L, 129_999L))
        assertEquals(10_000L, ChatFallbackPollPolicy.intervalMs(false, 10_000L, 130_000L))
    }

    @Test
    fun healthRecoveryImmediatelyReturnsToFiveSeconds() {
        assertEquals(10_000L, ChatFallbackPollPolicy.intervalMs(false, 1_000L, 130_000L))
        assertTrue(ChatFallbackPollPolicy.isHealthy(true, 150_000L, 151_000L))
        assertEquals(5_000L, ChatFallbackPollPolicy.intervalMs(true, null, 151_000L))
    }

    @Test
    fun repeatedFallbackFailuresUseBoundedExponentialBackoff() {
        assertEquals(0L, ChatFallbackPollPolicy.failureBackoffMs(0))
        assertEquals(5_000L, ChatFallbackPollPolicy.failureBackoffMs(1))
        assertEquals(10_000L, ChatFallbackPollPolicy.failureBackoffMs(2))
        assertEquals(20_000L, ChatFallbackPollPolicy.failureBackoffMs(3))
        assertEquals(30_000L, ChatFallbackPollPolicy.failureBackoffMs(4))
        assertEquals(30_000L, ChatFallbackPollPolicy.failureBackoffMs(99))
    }

    @Test
    fun pollingRequiresBothVisiblePageAndStartedActivity() {
        assertFalse(ChatFallbackPollPolicy.shouldPoll(false, true))
        assertFalse(ChatFallbackPollPolicy.shouldPoll(true, false))
        assertTrue(ChatFallbackPollPolicy.shouldPoll(true, true))
    }
    @Test
    fun unrelatedStateEmissionsDoNotPostponeDuePoll() = runTest {
        val gate = ChatFallbackWakeGate(initialHealthy = false, initialChatSignalVersion = 4L)
        val wait = async { gate.awaitChangeOrTimeout(4_000L) }
        runCurrent()
        repeat(8) {
            advanceTimeBy(400L)
            gate.onState(healthy = false, chatSignalVersion = 4L)
            runCurrent()
        }
        assertFalse(wait.isCompleted)
        advanceTimeBy(800L)
        runCurrent()
        assertFalse(wait.await())
        assertEquals(4_000L, testScheduler.currentTime)
    }

    @Test
    fun healthChangeAndChatSignalWakeFallbackEarly() = runTest {
        val gate = ChatFallbackWakeGate(initialHealthy = false, initialChatSignalVersion = 4L)
        val healthWait = async { gate.awaitChangeOrTimeout(30_000L) }
        runCurrent()
        gate.onState(healthy = true, chatSignalVersion = 4L)
        runCurrent()
        assertTrue(healthWait.await())

        val chatWait = async { gate.awaitChangeOrTimeout(30_000L) }
        runCurrent()
        gate.onState(healthy = true, chatSignalVersion = 5L)
        runCurrent()
        assertTrue(chatWait.await())
    }
}
