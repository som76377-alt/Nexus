package com.nexus.music.playback

/**
 * Per-track retry limits for transient network failures and prolonged online buffering.
 * Delays are deliberately short and bounded; a failed attempt never marks a provider excluded.
 */
internal class NetworkRecoveryRetryGate(
    private val backoffMs: List<Long> = listOf(500L, 1_000L, 2_000L)
) {
    private val attemptsBySource = mutableMapOf<String, Int>()

    init {
        require(backoffMs.all { it >= 0L })
    }

    fun nextDelayMs(sourceUrl: String): Long? {
        val attempt = attemptsBySource[sourceUrl] ?: 0
        if (attempt >= backoffMs.size) return null
        attemptsBySource[sourceUrl] = attempt + 1
        return backoffMs[attempt]
    }

    fun reset(sourceUrl: String) {
        attemptsBySource.remove(sourceUrl)
    }

    fun retainOnly(sourceUrl: String) {
        attemptsBySource.keys.retainAll(setOf(sourceUrl))
    }
}

/** Allows at most one automatic fresh-URL refresh after the online buffering threshold per track. */
internal class BufferingFreshUrlGate {
    private val attemptedSources = mutableSetOf<String>()

    fun tryMarkAttempt(sourceUrl: String): Boolean =
        sourceUrl.isNotBlank() && attemptedSources.add(sourceUrl)

    fun retainOnly(sourceUrl: String) {
        attemptedSources.retainAll(setOf(sourceUrl))
    }
}

internal object ProviderRetryExclusionPolicy {
    /** Never exclude every configured provider after a failed direct fresh-URL attempt. */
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
