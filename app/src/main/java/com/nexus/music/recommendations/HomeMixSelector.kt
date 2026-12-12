package com.nexus.music.recommendations

import com.nexus.music.catalog.CatalogTrack
import com.nexus.music.library.PlayHistoryEvent

/** Selects recently played tracks from a rolling window, newest first. */
object HomeMixSelector {
    const val DAY_MS = 86_400_000L
    const val WEEK_MS = 604_800_000L

    fun select(
        events: List<PlayHistoryEvent>,
        nowMs: Long,
        windowMs: Long,
        limit: Int = 50
    ): List<CatalogTrack> {
        if (windowMs <= 0L || limit <= 0) return emptyList()
        val start = (nowMs - windowMs).coerceAtLeast(0L)
        return events.asSequence()
            .filter { it.playedAtMs in start..nowMs }
            .sortedByDescending { it.playedAtMs }
            .map { it.track }
            .distinctBy { it.url }
            .take(limit)
            .toList()
    }
}
