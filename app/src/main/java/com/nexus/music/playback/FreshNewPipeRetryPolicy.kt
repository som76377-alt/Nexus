package com.nexus.music.playback

import androidx.media3.common.PlaybackException

/** A source can retry a fresh NewPipe URL again only after a stable 10 seconds of playback. */
internal class FreshNewPipeRetryGate(
    private val successfulPlaybackToResetMs: Long = 10_000L
) {
    private val attemptedSources = mutableSetOf<String>()

    fun tryMarkAttempt(sourceUrl: String, errorCode: Int, httpStatusCode: Int?): Boolean {
        if (errorCode != PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
            httpStatusCode == null ||
            sourceUrl in attemptedSources
        ) return false
        attemptedSources += sourceUrl
        return true
    }

    fun markReplacementPlayed(sourceUrl: String, playedMs: Long) {
        if (playedMs >= successfulPlaybackToResetMs) attemptedSources.remove(sourceUrl)
    }

    fun retainOnly(sourceUrl: String) {
        attemptedSources.retainAll(setOf(sourceUrl))
    }

    fun wasAttempted(sourceUrl: String): Boolean = sourceUrl in attemptedSources
}
