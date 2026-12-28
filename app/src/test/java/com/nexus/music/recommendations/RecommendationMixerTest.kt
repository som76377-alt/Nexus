package com.nexus.music.recommendations

import com.nexus.music.catalog.CatalogTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendationMixerTest {
    @Test
    fun mixerPreservesRelativeOrderOfRankedTasteTracksWithOneDynamicPool() {
        val taste = listOf(track("taste-a", "A"), track("taste-b", "B"), track("taste-c", "C"))
        val discoveredPool = mapOf("open-ended-cluster" to listOf(track("discovered-x", "X")))
        val result = RecommendationMixer.mix(taste, discoveredPool, 42L, emptySet(), 10)
        assertEquals(
            taste.map { it.url },
            result.map { it.url }.filter { url -> taste.any { it.url == url } }
        )
        assertTrue(result.any { it.url == "https://www.youtube.com/watch?v=discovered-x" })
    }

    @Test
    fun mixerDoesNotRequireAnyCategoryPool() {
        val taste = listOf(track("taste-a", "A"), track("taste-b", "B"))
        val result = RecommendationMixer.mix(taste, emptyMap(), 42L, emptySet(), 10)
        assertEquals(taste.map { it.url }, result.map { it.url })
    }

    private fun track(id: String, artist: String) = CatalogTrack(
        url = "https://www.youtube.com/watch?v=$id", title = id, artist = artist,
        thumbnailUrl = null, durationSeconds = 180L, viewCount = 1_000L
    )
}
