package com.nexus.music.playback

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreshNewPipeRetryPolicyTest {
    @Test
    fun retriesOnlyFirstHttpStatusFailure() {
        assertTrue(
            shouldAttemptFreshNewPipeRetry(
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                403,
                alreadyAttempted = false
            )
        )
        assertFalse(
            shouldAttemptFreshNewPipeRetry(
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                403,
                alreadyAttempted = true
            )
        )
    }

    @Test
    fun doesNotRetryWithoutHttpStatusOrForOtherErrors() {
        assertFalse(
            shouldAttemptFreshNewPipeRetry(
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                null,
                alreadyAttempted = false
            )
        )
        assertFalse(
            shouldAttemptFreshNewPipeRetry(
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                503,
                alreadyAttempted = false
            )
        )
    }
}
