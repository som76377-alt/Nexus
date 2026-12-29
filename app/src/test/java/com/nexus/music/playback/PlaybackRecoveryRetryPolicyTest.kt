package com.nexus.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRecoveryRetryPolicyTest {
    @Test
    fun networkFailuresUseShortBoundedBackoffWithoutExcludingProvider() {
        val gate = NetworkRecoveryRetryGate()

        assertEquals(500L, gate.nextDelayMs("track-a"))
        assertEquals(1_000L, gate.nextDelayMs("track-a"))
        assertEquals(2_000L, gate.nextDelayMs("track-a"))
        assertEquals(null, gate.nextDelayMs("track-a"))

        // A different track gets its own retry budget.
        assertEquals(500L, gate.nextDelayMs("track-b"))
        gate.reset("track-a")
        assertEquals(500L, gate.nextDelayMs("track-a"))
    }

    @Test
    fun trackTransitionDropsOldNetworkRetryState() {
        val gate = NetworkRecoveryRetryGate()
        assertEquals(500L, gate.nextDelayMs("track-a"))
        gate.retainOnly("track-b")

        assertEquals(500L, gate.nextDelayMs("track-b"))
        assertEquals(500L, gate.nextDelayMs("track-a"))
    }

    @Test
    fun failedFreshUrlNeverExcludesTheOnlyConfiguredProvider() {
        val newPipe = com.nexus.music.catalog.StreamProvider.NEWPIPE
        val piped = com.nexus.music.catalog.StreamProvider.PIPED

        assertTrue(
            ProviderRetryExclusionPolicy.afterFreshUrlFailure(newPipe, setOf(newPipe)).isEmpty()
        )
        assertTrue(
            ProviderRetryExclusionPolicy.afterFreshUrlFailure(piped, setOf(newPipe, piped)).isEmpty()
        )
    }

    @Test
    fun failedFreshUrlExcludesProvidersOnlyWhenAnotherConfiguredProviderRemains() {
        val newPipe = com.nexus.music.catalog.StreamProvider.NEWPIPE
        val piped = com.nexus.music.catalog.StreamProvider.PIPED
        val invidious = com.nexus.music.catalog.StreamProvider.INVIDIOUS

        assertEquals(
            setOf(newPipe, piped),
            ProviderRetryExclusionPolicy.afterFreshUrlFailure(piped, setOf(newPipe, piped, invidious))
        )
    }

    @Test
    fun bufferingRefreshRequiresTwentySecondsOfOnlineActiveBuffering() {
        val threshold = BufferingRecoveryPolicy.ONLINE_BUFFERING_TIMEOUT_MS
        assertFalse(BufferingRecoveryPolicy.shouldRefresh(true, true, true, threshold - 1L))
        assertFalse(BufferingRecoveryPolicy.shouldRefresh(true, true, false, threshold))
        assertFalse(BufferingRecoveryPolicy.shouldRefresh(true, false, true, threshold))
        assertFalse(BufferingRecoveryPolicy.shouldRefresh(false, true, true, threshold))
        assertTrue(BufferingRecoveryPolicy.shouldRefresh(true, true, true, threshold))
    }

    @Test
    fun bufferingFreshUrlRefreshIsLimitedToOncePerTrack() {
        val gate = BufferingFreshUrlGate()
        assertFalse(gate.tryMarkAttempt(""))
        assertTrue(gate.tryMarkAttempt("track-a"))
        assertFalse(gate.tryMarkAttempt("track-a"))
        gate.retainOnly("track-b")
        assertTrue(gate.tryMarkAttempt("track-b"))
        assertTrue(gate.tryMarkAttempt("track-a"))
    }
}
