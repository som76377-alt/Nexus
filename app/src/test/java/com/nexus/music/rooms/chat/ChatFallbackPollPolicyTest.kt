package com.nexus.music.rooms.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatFallbackPollPolicyTest {
    @Test
    fun joinedSocketWithRecentHeartbeatUsesThirtySeconds() {
        assertTrue(ChatFallbackPollPolicy.isHealthy(true, 70_000L, 100_000L))
        assertEquals(30_000L, ChatFallbackPollPolicy.intervalMs(true, 1_000L, 100_000L))
    }

    @Test
    fun unjoinedOrStaleHeartbeatUsesFourSecondsThenTen() {
        assertFalse(ChatFallbackPollPolicy.isHealthy(false, 90_000L, 100_000L))
        assertFalse(ChatFallbackPollPolicy.isHealthy(true, 69_999L, 100_000L))
        assertEquals(4_000L, ChatFallbackPollPolicy.intervalMs(false, 10_000L, 129_999L))
        assertEquals(10_000L, ChatFallbackPollPolicy.intervalMs(false, 10_000L, 130_000L))
    }

    @Test
    fun healthRecoveryImmediatelyReturnsToThirtySeconds() {
        assertEquals(10_000L, ChatFallbackPollPolicy.intervalMs(false, 1_000L, 130_000L))
        assertTrue(ChatFallbackPollPolicy.isHealthy(true, 150_000L, 151_000L))
        assertEquals(30_000L, ChatFallbackPollPolicy.intervalMs(true, null, 151_000L))
    }

    @Test
    fun pollingRequiresBothVisiblePageAndStartedActivity() {
        assertFalse(ChatFallbackPollPolicy.shouldPoll(false, true))
        assertFalse(ChatFallbackPollPolicy.shouldPoll(true, false))
        assertTrue(ChatFallbackPollPolicy.shouldPoll(true, true))
    }
}
