package com.nexus.music.catalog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.supervisorScope

/**
 * Runs shelves concurrently; the caller bounds provider pressure with a semaphore.
 * The fetcher applies its deadline after acquiring a provider/extractor lease.
 */
internal class HomeShelfRefreshRunner(private val perShelfTimeoutMs: Long) {
    init { require(perShelfTimeoutMs > 0L) }

    suspend fun run(
        shelves: List<HomeShelfSpec>,
        fetch: suspend (HomeShelfSpec, Long) -> List<CatalogTrack>,
        onResult: suspend (HomeShelfSpec, List<CatalogTrack>) -> Unit,
        onFailure: suspend (HomeShelfSpec, Throwable) -> Unit = { _, _ -> }
    ) = supervisorScope {
        shelves.map { shelf ->
            launch {
                try {
                    onResult(shelf, fetch(shelf, perShelfTimeoutMs))
                } catch (timeout: TimeoutCancellationException) {
                    onFailure(shelf, timeout)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    onFailure(shelf, error)
                }
            }
        }.joinAll()
    }
}
