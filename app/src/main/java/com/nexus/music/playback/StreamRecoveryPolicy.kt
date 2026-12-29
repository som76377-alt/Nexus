package com.nexus.music.playback

import androidx.media3.common.PlaybackException

/** Only stream-address/range failures and network interruptions are eligible for recovery. */
internal object StreamRecoveryPolicy {
    fun classify(
        errorCode: Int,
        httpResponseCode: Int?,
        networkAvailable: Boolean
    ): StreamRecoveryReason? {
        if (errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS && httpResponseCode != null) {
            return StreamRecoveryReason.STALE_OR_REJECTED_URL
        }
        if (errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE) {
            return StreamRecoveryReason.READ_POSITION_OUT_OF_RANGE
        }
        return when (errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                if (networkAvailable) StreamRecoveryReason.NETWORK
                else StreamRecoveryReason.WAITING_FOR_NETWORK
            else -> null
        }
    }
}

internal enum class StreamRecoveryReason {
    STALE_OR_REJECTED_URL,
    NETWORK,
    WAITING_FOR_NETWORK,
    READ_POSITION_OUT_OF_RANGE
}
