package com.nexus.music.playback

import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeoutException

/**
 * Per-track retry limits for transient network failures and prolonged online buffering.
 * Delays are deliberately short and bounded; a failed attempt never marks a provider excluded.
 */
internal class NetworkRecoveryRetryGate(
    private val backoffMs: List<Long> = listOf(500L, 1_000L, 2_000L)
) {
    private val attemptsBySource = mutableMapOf<String, Int>()

    init { require(backoffMs.all { it >= 0L }) }

    fun nextDelayMs(sourceUrl: String): Long? {
        val attempt = attemptsBySource[sourceUrl] ?: 0
        if (attempt >= backoffMs.size) return null
        attemptsBySource[sourceUrl] = attempt + 1
        return backoffMs[attempt]
    }

    fun reset(sourceUrl: String) { attemptsBySource.remove(sourceUrl) }
    fun retainOnly(sourceUrl: String) { attemptsBySource.keys.retainAll(setOf(sourceUrl)) }
}

/** Reset a track's retry budget only after ten continuous seconds of actual playback. */
internal class SuccessfulPlaybackRetryBudget(
    private val requiredPlaybackMs: Long = 10_000L
) {
    private var source: String? = null
    private var playingSinceMs: Long? = null

    init { require(requiredPlaybackMs > 0L) }

    fun update(sourceUrl: String, isPlaying: Boolean, nowMs: Long): Boolean {
        if (source != sourceUrl) {
            source = sourceUrl
            playingSinceMs = null
        }
        if (!isPlaying) {
            playingSinceMs = null
            return false
        }
        val started = playingSinceMs ?: nowMs.also { playingSinceMs = it }
        if (nowMs - started < requiredPlaybackMs) return false
        playingSinceMs = null
        return true
    }

    fun retainOnly(sourceUrl: String) {
        if (source != sourceUrl) {
            source = sourceUrl
            playingSinceMs = null
        }
    }
}

internal object NetworkFetchFailurePolicy {
    suspend fun <T> fetchWithBackoff(
        sourceUrl: String,
        gate: NetworkRecoveryRetryGate,
        wait: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
        shouldContinue: () -> Boolean = { true },
        fetch: suspend () -> T
    ): T {
        while (true) {
            try {
                return fetch()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!isTransient(error)) throw error
                val delayMs = gate.nextDelayMs(sourceUrl) ?: throw error
                wait(delayMs)
                if (!shouldContinue()) {
                    throw kotlinx.coroutines.CancellationException("Playback recovery source is no longer current")
                }
            }
        }
    }

    fun isTransient(error: Throwable): Boolean {
        val seen = mutableSetOf<Throwable>()
        var current: Throwable? = error
        while (current != null && seen.add(current)) {
            if (current is SocketException || current is SocketTimeoutException ||
                current is TimeoutException || current is IOException
            ) return true
            current = current.cause
        }
        return false
    }
}

internal class BufferingFreshUrlGate {
    private val attemptedSources = mutableSetOf<String>()
    fun tryMarkAttempt(sourceUrl: String): Boolean =
        sourceUrl.isNotBlank() && attemptedSources.add(sourceUrl)
    fun retainOnly(sourceUrl: String) { attemptedSources.retainAll(setOf(sourceUrl)) }
}

internal object ProviderRetryExclusionPolicy {
    fun afterFreshUrlFailure(
        failedProvider: com.nexus.music.catalog.StreamProvider,
        availableProviders: Set<com.nexus.music.catalog.StreamProvider>
    ): Set<com.nexus.music.catalog.StreamProvider> {
        val candidate = setOf(failedProvider, com.nexus.music.catalog.StreamProvider.NEWPIPE)
        return candidate.takeIf { excluded -> availableProviders.any { it !in excluded } } ?: emptySet()
    }
}

internal object BufferingRecoveryPolicy {
    const val ONLINE_BUFFERING_TIMEOUT_MS = 20_000L
    fun shouldRefresh(
        buffering: Boolean,
        playWhenReady: Boolean,
        online: Boolean,
        onlineBufferingMs: Long
    ): Boolean = buffering && playWhenReady && online &&
        onlineBufferingMs >= ONLINE_BUFFERING_TIMEOUT_MS
}
