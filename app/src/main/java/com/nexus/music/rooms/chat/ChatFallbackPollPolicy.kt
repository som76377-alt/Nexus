package com.nexus.music.rooms.chat

/** Timing policy for the visible-room incremental chat fallback. */
internal object ChatFallbackPollPolicy {
    // The REST fallback is a safety net, not the primary delivery path. Keep it
    // frequent enough that a missed Realtime join cannot create 5-10 second chat lag.
    const val HEALTHY_INTERVAL_MS = 2_000L
    const val UNHEALTHY_FAST_INTERVAL_MS = 1_000L
    const val UNHEALTHY_SLOW_INTERVAL_MS = 2_000L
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

    /** Additional backoff after failed REST catch-ups, without delaying event-driven wakes. */
    fun failureBackoffMs(consecutiveFailures: Int): Long = when (consecutiveFailures.coerceAtLeast(0)) {
        0 -> 0L
        1 -> 2_000L
        2 -> 4_000L
        3 -> 8_000L
        else -> 15_000L
    }

    fun shouldPoll(pageVisible: Boolean, activityStarted: Boolean): Boolean =
        pageVisible && activityStarted
}


/** Wakes fallback polling only for an actual health transition or a new chat invalidation. */
internal class ChatFallbackWakeGate(
    initialHealthy: Boolean,
    initialChatSignalVersion: Long
) {
    private var lastHealthy = initialHealthy
    private var lastChatSignalVersion = initialChatSignalVersion
    private val changes = kotlinx.coroutines.channels.Channel<Unit>(
        kotlinx.coroutines.channels.Channel.CONFLATED
    )

    fun onState(healthy: Boolean, chatSignalVersion: Long) {
        val changed = healthy != lastHealthy ||
            chatSignalVersion != lastChatSignalVersion
        lastHealthy = healthy
        lastChatSignalVersion = chatSignalVersion
        if (changed) changes.trySend(Unit)
    }

    suspend fun awaitChangeOrTimeout(intervalMs: Long): Boolean =
        kotlinx.coroutines.withTimeoutOrNull(intervalMs) {
            changes.receive()
            true
        } ?: false

    fun close() {
        changes.close()
    }
}
