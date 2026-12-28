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

    @Test
    fun weakTransitiveSimilarityDoesNotChainUnrelatedProfilesIntoOneCluster() {
        val tracks = listOf(
            track("a", "a"),
            track("b", "b"),
            track("c", "c")
        )
        val profiles = mapOf(
            "a" to mapOf("x" to 1.0, "y" to 1.0),
            "b" to mapOf("x" to 1.0, "y" to 1.0, "z" to 1.0),
            "c" to mapOf("y" to 1.0, "z" to 1.0)
        )
        val provider = object : AudioFeatureProvider {
            override fun profile(track: CatalogTrack) = SoundProfile(
                descriptors = profiles.getValue(track.title),
                origin = FeatureOrigin.DSP_ANALYSIS,
                modelVersion = "test-v1"
            )
        }

        val clusters = SoundClusterDiscovery.discover(
            tracks = tracks,
            provider = provider,
            similarityThreshold = 0.75,
            minimumMembers = 2
        )

        assertEquals(1, clusters.size)
        assertEquals(setOf("a", "b"), clusters.single().tracks.map { it.title }.toSet())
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
