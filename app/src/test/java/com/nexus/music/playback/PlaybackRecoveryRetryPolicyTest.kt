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
    fun moreThanThreeSeparateDropsOnOneSongGetFreshBudgetsAfterTenSecondsPlaying() {
        val gate = NetworkRecoveryRetryGate()
        val successfulPlayback = SuccessfulPlaybackRetryBudget()

        repeat(4) { drop ->
            assertEquals(500L, gate.nextDelayMs("same-song"))
            assertEquals(1_000L, gate.nextDelayMs("same-song"))
            assertEquals(2_000L, gate.nextDelayMs("same-song"))
            assertEquals(null, gate.nextDelayMs("same-song"))

            val start = drop * 20_000L
            assertFalse(successfulPlayback.update("same-song", true, start))
            assertFalse(successfulPlayback.update("same-song", true, start + 9_999L))
            assertTrue(successfulPlayback.update("same-song", true, start + 10_000L))
            gate.reset("same-song")
        }
        assertEquals(500L, gate.nextDelayMs("same-song"))
    }

    @Test
    fun interruptedPlaybackDoesNotResetRetryBudget() {
        val gate = NetworkRecoveryRetryGate()
        val successfulPlayback = SuccessfulPlaybackRetryBudget()
        assertEquals(500L, gate.nextDelayMs("same-song"))
        assertFalse(successfulPlayback.update("same-song", true, 0L))
        assertFalse(successfulPlayback.update("same-song", false, 9_000L))
        assertFalse(successfulPlayback.update("same-song", true, 10_000L))
        assertEquals(1_000L, gate.nextDelayMs("same-song"))
    }

    @Test
    fun freshUrlFetchNetworkErrorsAreRecognizedThroughCauseChain() {
        assertTrue(NetworkFetchFailurePolicy.isTransient(java.net.SocketException("reset")))
        assertTrue(NetworkFetchFailurePolicy.isTransient(java.net.SocketTimeoutException("timeout")))
        assertTrue(NetworkFetchFailurePolicy.isTransient(java.io.IOException("io")))
        assertTrue(NetworkFetchFailurePolicy.isTransient(IllegalStateException("wrapped", java.io.IOException("io"))))
        assertFalse(NetworkFetchFailurePolicy.isTransient(IllegalArgumentException("not a network failure")))
    }

    @Test
    fun freshUrlFetchRetriesNetworkFailureThenReturnsSuccessfulResult() = kotlinx.coroutines.runBlocking {
        val gate = NetworkRecoveryRetryGate()
        val delays = mutableListOf<Long>()
        var attempts = 0
        val result = NetworkFetchFailurePolicy.fetchWithBackoff(
            sourceUrl = "same-song",
            gate = gate,
            wait = { delays += it }
        ) {
            attempts++
            if (attempts == 1) throw java.net.SocketException("connection reset")
            "fresh-url-resolved"
        }

        assertEquals("fresh-url-resolved", result)
        assertEquals(2, attempts)
        assertEquals(listOf(500L), delays)
    }

    @Test
    fun attemptRecoveryFetchRetriesSocketExceptionThenSucceeds() = kotlinx.coroutines.runBlocking {
        val gate = NetworkRecoveryRetryGate()
        val delays = mutableListOf<Long>()
        var attempts = 0
        var isCurrentSong = true
        val result = NetworkFetchFailurePolicy.fetchWithBackoff(
            sourceUrl = "attempt-recovery-song",
            gate = gate,
            wait = { delayMs ->
                delays += delayMs
                isCurrentSong = true
            },
            shouldContinue = { isCurrentSong }
        ) {
            attempts++
            if (attempts == 1) throw java.net.SocketException("connection reset")
            "recovery-succeeded"
        }

        assertEquals("recovery-succeeded", result)
        assertEquals(2, attempts)
        assertEquals(listOf(500L), delays)
    }

    @Test
    fun recoveryBackoffStopsWhenSongChangesDuringWait() = kotlinx.coroutines.runBlocking {
        val gate = NetworkRecoveryRetryGate()
        var isCurrentSong = true
        var attempts = 0
        try {
            NetworkFetchFailurePolicy.fetchWithBackoff(
                sourceUrl = "old-song",
                gate = gate,
                wait = { isCurrentSong = false },
                shouldContinue = { isCurrentSong }
            ) {
                attempts++
                throw java.net.SocketException("connection reset")
            }
            throw AssertionError("Expected cancellation when the song changes")
        } catch (_: kotlinx.coroutines.CancellationException) {
            assertEquals(1, attempts)
        }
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
