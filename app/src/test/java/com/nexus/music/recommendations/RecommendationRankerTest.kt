package com.nexus.music.recommendations

import com.nexus.music.catalog.CatalogTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendationRankerTest {
    @Test
    fun ranksFullListensReplaysAndSavesAboveSkipHeavyArtists() {
        val candidates = listOf(
            track("skip", "Skip Artist"),
            track("loved", "Loved Artist")
        )
        val signals = listOf(
            RecommendationSignal("s1", "Loved Artist", "PLAYBACK", true, false, 1),
            RecommendationSignal("s2", "Loved Artist", "PLAYBACK", true, false, 2),
            RecommendationSignal("s3", "Loved Artist", "SAVE", true, false, 0),
            RecommendationSignal("s4", "Skip Artist", "PLAYBACK", false, true, 1),
            RecommendationSignal("s5", "Skip Artist", "PLAYBACK", false, true, 2)
        )
        val ranked = RecommendationRanker.rank(
            candidates, signals, emptySet(), emptySet(), emptySet(), emptySet(), emptySet()
        )
        assertEquals("Loved Artist", ranked.first().track.artist)
    }

    @Test
    fun excludesEveryPreviouslyHeardTrackAndKeepsOnlyTwoPerArtist() {
        val candidates = listOf(
            track("heard", "Heard Artist"),
            track("one", "Artist A"),
            track("two", "Artist A"),
            track("three", "Artist A"),
            track("other", "Artist B")
        )
        val ranked = RecommendationRanker.rank(
            candidates, emptyList(), emptySet(), emptySet(),
            heardTrackUrls = setOf(candidates.first().url),
            dismissedTrackUrls = emptySet(),
            blockedArtists = emptySet()
        )
        assertFalse(ranked.any { it.track.url == candidates.first().url })
        assertEquals(2, ranked.count { it.track.artist == "Artist A" })
        assertTrue(ranked.any { it.track.artist == "Artist B" })
    }

    @Test
    fun usesUploaderAsCreatorCapWhenArtistIsUnknown() {
        val candidates = listOf(
            track("one", null, "Uploader A"),
            track("two", null, "Uploader A"),
            track("three", null, "Uploader A"),
            track("four", null, "Uploader B")
        )
        val ranked = RecommendationRanker.rank(
            candidates, emptyList(), emptySet(), emptySet(), emptySet(), emptySet(), emptySet()
        )
        assertEquals(2, ranked.count { it.track.uploader == "Uploader A" })
        assertTrue(ranked.any { it.track.uploader == "Uploader B" })
    }

    @Test
    fun blockedArtistsAndDismissedUrlsStayExcluded() {
        val blocked = track("blocked", "Blocked Artist")
        val dismissed = track("dismissed", "Other Artist")
        val ranked = RecommendationRanker.rank(
            listOf(blocked, dismissed),
            emptyList(), emptySet(), emptySet(), emptySet(),
            dismissedTrackUrls = setOf(dismissed.url),
            blockedArtists = setOf("blocked artist")
        )
        assertTrue(ranked.isEmpty())
    }

    @Test
    fun savedAndRecentSeedAffinityIsReflectedInReason() {
        val candidate = track("candidate", "Seed Artist")
        val ranked = RecommendationRanker.rank(
            listOf(candidate), emptyList(),
            recentSeedArtists = setOf("Seed Artist"),
            savedSeedArtists = setOf("Seed Artist"),
            heardTrackUrls = emptySet(), dismissedTrackUrls = emptySet(), blockedArtists = emptySet()
        )
        assertTrue(ranked.single().reason.contains("saved artist"))
        assertTrue(ranked.single().reason.contains("recent listen"))
    }

    private fun track(id: String, artist: String?, uploader: String? = null) = CatalogTrack(
        url = "https://www.youtube.com/watch?v=$id",
        title = "Track $id",
        artist = artist,
        thumbnailUrl = null,
        durationSeconds = 180L,
        viewCount = 10L,
        uploader = uploader
    )
}
