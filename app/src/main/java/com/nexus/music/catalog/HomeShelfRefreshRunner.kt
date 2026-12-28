package com.nexus.music.catalog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout

/**
 * Runs background shelves sequentially so Home never floods the extractor/provider.
 * Each fetch applies its deadline after acquiring its provider/extractor lease.
 * A failed or timed-out shelf does not prevent later shelves from being attempted.
 */
internal class HomeShelfRefreshRunner(private val perShelfTimeoutMs: Long) {
    init { require(perShelfTimeoutMs > 0L) }

    suspend fun run(
        shelves: List<HomeShelfSpec>,
        fetch: suspend (HomeShelfSpec, Long) -> List<CatalogTrack>,
        onResult: suspend (HomeShelfSpec, List<CatalogTrack>) -> Unit,
        onFailure: suspend (HomeShelfSpec, Throwable) -> Unit = { _, _ -> }
    ) = supervisorScope {
        for (shelf in shelves) {
            try {
                onResult(shelf, fetch(shelf, perShelfTimeoutMs))
            } catch (timeout: TimeoutCancellationException) {
                onFailure(shelf, timeout)
            } catch (cancelled: CancellationException) {
                // A cancelled shared-search Deferred can expose a wrapper cancellation
                // rather than the original preemption subtype. Recover only if the
                // typed preemption remains in its cause chain.
                if (cancelled.hasExtractorPreemptionCause()) {
                    onFailure(shelf, cancelled)
                } else {
                    throw cancelled
                }
            } catch (error: Exception) {
                onFailure(shelf, error)
            }
        }
    }
}

private fun Throwable.hasExtractorPreemptionCause(): Boolean {
    val visited = java.util.Collections.newSetFromMap(
        java.util.IdentityHashMap<Throwable, Boolean>()
    )
    var current: Throwable? = this
    while (current != null && visited.add(current)) {
        if (current is ExtractorWorkPreemptedException) return true
        current = current.cause
    }
    return false
}
