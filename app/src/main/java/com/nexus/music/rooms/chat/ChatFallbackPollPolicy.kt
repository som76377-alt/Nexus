package com.nexus.music.rooms.chat

/** Timing policy for the visible-room incremental chat fallback. */
internal object ChatFallbackPollPolicy {
    const val HEALTHY_INTERVAL_MS = 30_000L
    const val UNHEALTHY_FAST_INTERVAL_MS = 4_000L
    const val UNHEALTHY_SLOW_INTERVAL_MS = 10_000L
    const val FAST_RECOVERY_WINDOW_MS = 2L * 60L * 1_000L
    const val HEARTBEAT_FRESHNESS_MS = 30_000L

    fun isHealthy(joined: Boolean, lastHeartbeatReplyElapsedMs: Long, nowElapsedMs: Long): Boolean =
        joined && lastHeartbeatReplyElapsedMs > 0L &&
            nowElapsedMs >= lastHeartbeatReplyElapsedMs &&
            nowElapsedMs - lastHeartbeatReplyElapsedMs <= HEARTBEAT_FRESHNESS_MS

    fun intervalMs(healthy: Boolean, unhealthySinceElapsedMs: Long?, nowElapsedMs: Long): Long {
        if (healthy) return HEALTHY_INTERVAL_MS
        val since = unhealthySinceElapsedMs ?: nowElapsedMs
        return if (nowElapsedMs - since < FAST_RECOVERY_WINDOW_MS) {
            UNHEALTHY_FAST_INTERVAL_MS
        } else {
            UNHEALTHY_SLOW_INTERVAL_MS
        }
    }

    fun shouldPoll(pageVisible: Boolean, activityStarted: Boolean): Boolean =
        pageVisible && activityStarted
}
