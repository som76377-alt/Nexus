package com.nexus.music.rooms

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Tracks exactly one outstanding Phoenix heartbeat reply. A late or unrelated reply
 * cannot satisfy the next heartbeat.
 */
internal class HeartbeatReplyTracker {
    private data class Pending(
        val ref: String,
        val sentAtElapsedMs: Long,
        val replyLatencyMs: CompletableDeferred<Long> = CompletableDeferred()
    )

    private val lock = Any()
    private var pending: Pending? = null

    fun sent(ref: String, sentAtElapsedMs: Long) {
        synchronized(lock) {
            pending?.replyLatencyMs?.cancel()
            pending = Pending(ref, sentAtElapsedMs)
        }
    }

    fun acknowledge(ref: String, receivedAtElapsedMs: Long): Long? {
        synchronized(lock) {
            val current = pending ?: return null
            if (current.ref != ref) return null
            val latency = (receivedAtElapsedMs - current.sentAtElapsedMs).coerceAtLeast(0L)
            if (!current.replyLatencyMs.complete(latency)) return null
            // Keep the completed entry until awaitOrTimeout consumes it. The WebSocket
            // callback can win the race and deliver the reply before the IO coroutine
            // begins awaiting it.
            return latency
        }
    }

    suspend fun awaitOrTimeout(
        ref: String,
        timeoutMs: Long,
        onTimeout: () -> Unit
    ): Long? {
        val current = synchronized(lock) { pending?.takeIf { it.ref == ref } }
            ?: return null
        val latency = withTimeoutOrNull(timeoutMs) { current.replyLatencyMs.await() }
        if (latency != null) {
            synchronized(lock) {
                if (pending === current) pending = null
            }
            return latency
        }

        val expired = synchronized(lock) {
            if (pending === current) {
                pending = null
                true
            } else {
                false
            }
        }
        if (expired) onTimeout()
        return null
    }

    fun clear() {
        synchronized(lock) {
            pending?.replyLatencyMs?.cancel()
            pending = null
        }
    }
}
