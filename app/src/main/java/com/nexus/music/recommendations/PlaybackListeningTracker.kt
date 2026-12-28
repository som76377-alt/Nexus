package com.nexus.music.recommendations

import com.nexus.music.catalog.CatalogTrack

/**
 * A completed playback session. Only forward player-position progress while audio is
 * actually playing contributes to listenedMs; paused time and seek jumps are excluded.
 */
internal data class ListeningSessionSummary(
    val track: CatalogTrack,
    val startedAtMs: Long,
    val listenedMs: Long,
    val durationMs: Long,
    val source: String,
    val replayIndex: Int,
    val skipped: Boolean,
    val priorPlaysWereSkips: Boolean = false
) {
    val listenRatio: Double
        get() = if (durationMs > 0L) (listenedMs.toDouble() / durationMs).coerceIn(0.0, 1.0) else 0.0

    val isFullListen: Boolean get() = durationMs > 0L && listenRatio >= FULL_LISTEN_RATIO
    val isMeaningfullyHeard: Boolean
        get() = listenedMs >= SKIP_WINDOW_MS || isFullListen
    val isPositive: Boolean
        get() = isFullListen ||
            (replayIndex > 1 && !priorPlaysWereSkips && !skipped && isMeaningfullyHeard)

    companion object {
        const val FULL_LISTEN_RATIO = 0.80
        const val SKIP_WINDOW_MS = 30_000L
    }
}

/**
 * Service-owned accumulator. Call sample at a steady interval and on play/pause changes.
 * Position discontinuities must call onSeek so a seek is never mistaken for listened audio.
 */
internal class PlaybackListeningTracker {
    private data class ActiveSession(
        val track: CatalogTrack,
        val startedAtMs: Long,
        var durationMs: Long,
        val source: String,
        var listenedMs: Long,
        var lastPositionMs: Long,
        var lastElapsedRealtimeMs: Long,
        var wasPlaying: Boolean,
        var playbackBroken: Boolean = false
    )

    private var active: ActiveSession? = null
    private val replayCounts = mutableMapOf<String, Int>()
    private val lastPlayWasSkip = mutableMapOf<String, Boolean>()

    fun startTrack(
        track: CatalogTrack,
        durationMs: Long,
        source: String,
        positionMs: Long,
        elapsedRealtimeMs: Long,
        wallClockMs: Long
    ): ListeningSessionSummary? {
        val finished = finishCurrent(wallClockMs, isTrackTransition = true)
        active = ActiveSession(
            track = track,
            startedAtMs = wallClockMs,
            durationMs = durationMs.coerceAtLeast(0L),
            source = source.ifBlank { "unknown" },
            listenedMs = 0L,
            lastPositionMs = positionMs.coerceAtLeast(0L),
            lastElapsedRealtimeMs = elapsedRealtimeMs,
            wasPlaying = false
        )
        return finished
    }

    fun sample(
        isPlaying: Boolean,
        positionMs: Long,
        elapsedRealtimeMs: Long,
        durationMs: Long = 0L
    ) {
        val session = active ?: return
        if (session.durationMs <= 0L && durationMs > 0L) {
            session.durationMs = durationMs
        }
        val position = positionMs.coerceAtLeast(0L)
        if (!isPlaying) {
            session.lastPositionMs = position
            session.lastElapsedRealtimeMs = elapsedRealtimeMs
            session.wasPlaying = false
            return
        }
        if (!session.wasPlaying) {
            session.lastPositionMs = position
            session.lastElapsedRealtimeMs = elapsedRealtimeMs
            session.wasPlaying = true
            return
        }

        val elapsedDelta = elapsedRealtimeMs - session.lastElapsedRealtimeMs
        val positionDelta = position - session.lastPositionMs
        // A normal sample advances approximately as much as elapsed realtime. A larger
        // jump is a seek/discontinuity, not evidence that the skipped audio was heard.
        if (elapsedDelta in 1L..MAX_SAMPLE_GAP_MS &&
            positionDelta in 1L..(elapsedDelta + SEEK_TOLERANCE_MS)
        ) {
            session.listenedMs += minOf(positionDelta, elapsedDelta + POSITION_DRIFT_TOLERANCE_MS)
        }
        session.lastPositionMs = position
        session.lastElapsedRealtimeMs = elapsedRealtimeMs
    }

    /** A terminal player error means this play was interrupted, not intentionally skipped. */
    fun markCurrentPlaybackBroken() { active?.playbackBroken = true }

    /** A replacement stream for the same media item is not a new listening session. */
    fun onStreamRecovery(positionMs: Long, elapsedRealtimeMs: Long) {
        val session = active ?: return
        session.lastPositionMs = positionMs.coerceAtLeast(0L)
        session.lastElapsedRealtimeMs = elapsedRealtimeMs
        session.wasPlaying = false
    }

    fun onSeek(positionMs: Long, elapsedRealtimeMs: Long) {
        val session = active ?: return
        session.lastPositionMs = positionMs.coerceAtLeast(0L)
        session.lastElapsedRealtimeMs = elapsedRealtimeMs
    }

    fun finishCurrent(
        wallClockMs: Long,
        isTrackTransition: Boolean = false
    ): ListeningSessionSummary? {
        val session = active ?: return null
        active = null
        val replayIndex = (replayCounts[session.track.url] ?: 0) + 1
        replayCounts[session.track.url] = replayIndex
        val priorPlaysWereSkips = lastPlayWasSkip[session.track.url] == true
        val ratio = if (session.durationMs > 0L) {
            session.listenedMs.toDouble() / session.durationMs
        } else {
            0.0
        }
        val completedShortTrack = session.durationMs > 0L &&
            ratio >= ListeningSessionSummary.FULL_LISTEN_RATIO
        val skipped = isTrackTransition && !session.playbackBroken &&
            session.listenedMs < ListeningSessionSummary.SKIP_WINDOW_MS &&
            !completedShortTrack
        lastPlayWasSkip[session.track.url] = skipped
        return ListeningSessionSummary(
            track = session.track,
            startedAtMs = session.startedAtMs.takeIf { it > 0L } ?: wallClockMs,
            listenedMs = session.listenedMs.coerceAtLeast(0L),
            durationMs = session.durationMs,
            source = session.source,
            replayIndex = replayIndex,
            skipped = skipped,
            priorPlaysWereSkips = priorPlaysWereSkips
        )
    }

    private companion object {
        const val MAX_SAMPLE_GAP_MS = 10_000L
        const val SEEK_TOLERANCE_MS = 1_500L
        const val POSITION_DRIFT_TOLERANCE_MS = 250L
        fun shouldFinishIdleSession(playerHasError: Boolean): Boolean = !playerHasError
    }
}
