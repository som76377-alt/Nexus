package com.nexus.music.playback

import androidx.media3.common.PlaybackException

/** A single fresh NewPipe URL retry is allowed for each source after an HTTP-status failure. */
internal fun shouldAttemptFreshNewPipeRetry(
    errorCode: Int,
    httpStatusCode: Int?,
    alreadyAttempted: Boolean
): Boolean =
    errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS &&
        httpStatusCode != null &&
        !alreadyAttempted
