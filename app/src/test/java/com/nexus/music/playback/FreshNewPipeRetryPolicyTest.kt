package com.nexus.music.playback

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreshNewPipeRetryPolicyTest {
    @Test
    fun sameSongCanRetryAgainOnlyAfterTenSecondsOfSuccessfulReplacementPlayback() {
        val gate = FreshNewPipeRetryGate()
        val source = "https://youtube.com/watch?v=abcdefghijk"

        // First HTTP failure is eligible and consumes the one-time retry.
        assertTrue(
            gate.tryMarkAttempt(
                source,
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                403
            )
        )

        // A second failure on the same song must not start another fresh-URL loop.
        assertFalse(
            gate.tryMarkAttempt(
                source,
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                403
            )
        )

        // A replacement that has played for less than ten seconds does not reset it.
        gate.markReplacementPlayed(source, 9_999L)
        assertFalse(
            gate.tryMarkAttempt(
                source,
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                503
            )
        )

        // After ten seconds of actual playback, a later, separate failure may retry once.
        gate.markReplacementPlayed(source, 10_000L)
        assertTrue(
            gate.tryMarkAttempt(
                source,
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                503
            )
        )
        assertFalse(
            gate.tryMarkAttempt(
                source,
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                503
            )
        )
    }

    @Test
    fun nonHttpErrorsAndMissingStatusNeverConsumeRetry() {
        val gate = FreshNewPipeRetryGate()
        val source = "https://youtube.com/watch?v=abcdefghijk"

        assertFalse(
            gate.tryMarkAttempt(
                source,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                503
            )
        )
        assertFalse(
            gate.tryMarkAttempt(
                source,
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                null
            )
        )
        assertTrue(
            gate.tryMarkAttempt(
                source,
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                403
            )
        )
    }
}
