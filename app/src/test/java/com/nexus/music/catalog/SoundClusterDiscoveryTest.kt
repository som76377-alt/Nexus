package com.nexus.music.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundClusterDiscoveryTest {
    @Test
    fun discoversOpenVocabularyClustersWithoutGenreDefinitions() {
        val tracks = listOf(
            track("one", "ambient piano instrumental soundscape"),
            track("two", "ambient piano instrumental atmosphere"),
            track("three", "glitch metallic fractured rhythm")
        )

        val clusters = SoundClusterDiscovery.discover(tracks)

        assertEquals(1, clusters.size)
        assertEquals(2, clusters.single().tracks.size)
        assertTrue(clusters.single().label.contains("ambient"))
        assertEquals(FeatureOrigin.METADATA_INFERENCE, clusters.single().featureOrigin)
    }

    @Test
    fun clusterCountEmergesFromInputAndDoesNotRequirePresetCategories() {
        val tracks = listOf(
            track("one", "ambient piano instrumental soundscape"),
            track("two", "ambient piano instrumental atmosphere")
        )

        assertEquals(1, SoundClusterDiscovery.discover(tracks).size)
        assertTrue(SoundClusterDiscovery.discover(listOf(track("solo", "one unrelated item"))).isEmpty())
    }

    private fun track(id: String, title: String) = CatalogTrack(
        url = "https://www.youtube.com/watch?v=$id",
        title = title,
        artist = "Artist $id",
        thumbnailUrl = null,
        durationSeconds = 180L,
        viewCount = 100L
    )
}
