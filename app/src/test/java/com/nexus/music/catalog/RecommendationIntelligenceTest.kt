package com.nexus.music.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendationIntelligenceTest {
    @Test
    fun metadataProviderLabelsInferredFeaturesAsMetadataOnly() {
        val profile = MetadataSoundFeatureProvider.profile(
            track("ambient piano instrumental background music", "Unknown")
        )
        assertEquals(FeatureOrigin.METADATA_INFERENCE, profile.origin)
        assertTrue("ambient" in profile.descriptors)
        assertTrue("piano" in profile.descriptors)
        assertTrue("instrumental" in profile.descriptors)
    }

    @Test
    fun listeningCompletionAndSoundSimilarityInfluenceRanking() {
        val preferred = track("ambient piano instrumental background music", "New Artist")
        val unrelated = track("high energy dance workout edm", "Another Artist")
        val listened = ListeningBehavior(
            track = track("ambient piano instrumental background music", "Old Artist"),
            listenedMs = 170_000L,
            durationMs = 180_000L,
            playStarts = 2,
            completions = 1,
            skips = 0,
            lastPlayedAtMs = 10L
        )
        val ranked = RecommendationIntelligence.rank(
            candidates = listOf(unrelated, preferred),
            listening = listOf(listened),
            recentTracks = emptyList(),
            savedTracks = emptyList(),
            limit = 2
        )
        assertEquals(preferred, ranked.first().track)
        assertTrue(ranked.first().soundSimilarity > ranked.last().soundSimilarity)
        assertEquals(FeatureOrigin.METADATA_INFERENCE, ranked.first().featureOrigin)
    }

    @Test
    fun rankerNeverReturnsDismissedOrDuplicateUrls() {
        val first = track("calm piano ambient", "Artist A")
        val second = track("calm piano ambient", "Artist B")
        val ranked = RecommendationIntelligence.rank(
            candidates = listOf(first, first, second),
            listening = emptyList(),
            recentTracks = emptyList(),
            savedTracks = emptyList(),
            dismissedUrls = setOf(first.url),
            limit = 10
        )
        assertEquals(listOf(second), ranked.map { it.track })
    }

    @Test
    fun playlistSequencerPreservesEveryUniqueTrack() {
        val tracks = listOf(
            track("ambient piano instrumental", "A"),
            track("ambient piano soundscape", "B"),
            track("energetic edm dance", "C"),
            track("cinematic orchestral score", "D")
        )
        val sequence = RecommendationIntelligence.sequence(tracks)
        assertEquals(tracks.map { it.url }.toSet(), sequence.map { it.url }.toSet())
        assertEquals(tracks.size, sequence.size)
    }

    private fun track(title: String, artist: String) = CatalogTrack(
        url = "https://www.youtube.com/watch?v=" + title.hashCode().toUInt().toString(16) + artist.hashCode().toUInt().toString(16),
        title = title,
        artist = artist,
        thumbnailUrl = null,
        durationSeconds = 180L,
        viewCount = 1_000L
    )
}
