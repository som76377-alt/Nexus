package com.nexus.music.recommendations

import com.nexus.music.catalog.CatalogTrack
import org.junit.Assert.assertEquals
import org.junit.Test

class RecommendationMixerTest {
    @Test
    fun mergesDuplicateUploadsAcrossTasteAndExploration() {
        val taste = track("upload-a", "Artist", "Artist - Same Song")
        val exploration = track("upload-b", "Artist", "Same Song")
        val result = RecommendationMixer.mix(
            tasteTracks = listOf(taste),
            genreTracks = mapOf("discovery" to listOf(exploration)),
            seed = 1L,
            excludedIds = emptySet(),
            limit = 10
        )
        assertEquals(1, result.size)
        assertEquals(taste, result.single())
    }

    private fun track(id: String, artist: String, title: String) = CatalogTrack(
        url = "https://www.youtube.com/watch?v=$id",
        title = title,
        artist = artist,
        thumbnailUrl = null,
        durationSeconds = 180L,
        viewCount = 10L
    )
}
