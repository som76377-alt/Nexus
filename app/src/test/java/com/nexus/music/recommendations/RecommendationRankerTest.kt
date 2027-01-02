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
            RecommendationSignal("s1", "Played Track", "Loved Artist", "PLAYBACK", true, false, 1),
            RecommendationSignal("s2", "Played Track", "Loved Artist", "PLAYBACK", true, false, 2),
            RecommendationSignal("s3", "Played Track", "Loved Artist", "SAVE", true, false, 0),
            RecommendationSignal("s4", "Skipped Track", "Skip Artist", "PLAYBACK", false, true, 1),
            RecommendationSignal("s5", "Skipped Track", "Skip Artist", "PLAYBACK", false, true, 2)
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
    fun excludesAlternateUploadsOfAPlayedSongByIdentity() {
        val played = RecommendationSignal(
            trackUrl = "https://www.youtube.com/watch?v=old",
            title = "Same Song",
            artist = "Same Artist",
            eventType = "PLAYBACK",
            isPositive = true,
            isNegative = false,
            replayIndex = 1
        )
        val alternateUpload = track("new-upload", "Same Artist").copy(title = "Same Song")
        val ranked = RecommendationRanker.rank(
            listOf(alternateUpload), listOf(played), emptySet(), emptySet(),
            emptySet(), emptySet(), emptySet()
        )
        assertTrue(ranked.isEmpty())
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

    @Test
    fun filtersCompilationsAndSpecificNonMusicPhrases() {
        val ranked = RecommendationRanker.rank(
            listOf(
                track("single", "Artist").copy(title = "Single Song", durationSeconds = 210L),
                track("album", "Artist").copy(title = "Full Album 2024", durationSeconds = 3600L),
                track("reaction", "Creator").copy(title = "Reaction video: live concert", durationSeconds = 300L),
                track("podcast", "Host").copy(title = "Podcast episode", durationSeconds = 600L)
            ),
            emptyList(), emptySet(), emptySet(), emptySet(), emptySet(), emptySet()
        )
        assertEquals(listOf("Single Song"), ranked.map { it.track.title })
    }

    @Test
    fun ordinaryTitleWordsDoNotDisqualifyMusicCandidates() {
        val titles = listOf(
            "How to Save a Life",
            "Reaction",
            "Review",
            "News",
            "A Review of My Life"
        )
        val ranked = RecommendationRanker.rank(
            titles.mapIndexed { index, title ->
                track("ordinary-$index", "Artist $index").copy(title = title)
            },
            emptyList(), emptySet(), emptySet(), emptySet(), emptySet(), emptySet()
        )
        assertEquals(titles, ranked.map { it.track.title })
    }

    @Test
    fun emptyForYouRefreshKeepsCachedResults() {
        val cached = listOf(track("cached-one", "Cached Artist"), track("cached-two", "Other Artist"))
        assertEquals(cached, ForYouResultPolicy.keepCachedWhenEmpty(cached, emptyList()))
    }

    @Test
    fun partialForYouResultsSurviveOverallTimeoutFallback() {
        val cached = listOf(track("cached", "Cached Artist"))
        val partial = listOf(track("partial", "Partial Artist"))
        // The timeout returns no final value; the last published partial is the fallback.
        assertEquals(partial, ForYouResultPolicy.keepCachedWhenEmpty(partial, emptyList()))
        assertEquals(partial, ForYouResultPolicy.keepCachedWhenEmpty(cached, partial))
    }

    @Test
    fun nonEmptyForYouRefreshReplacesCachedResults() {
        val cached = listOf(track("cached", "Cached Artist"))
        val fresh = listOf(track("fresh", "Fresh Artist"))
        assertEquals(fresh, ForYouResultPolicy.keepCachedWhenEmpty(cached, fresh))
    }

    @Test
    fun savedAndDismissedIdentityKeysExcludeAlternateUploads() {
        val savedIdentity = com.nexus.music.catalog.TrackMetadataNormalizer.identityKey(
            "Saved Song", "Saved Artist", null, "saved-url"
        )
        val dismissedIdentity = com.nexus.music.catalog.TrackMetadataNormalizer.identityKey(
            "Hidden Song", "Hidden Artist", null, "hidden-url"
        )
        val ranked = RecommendationRanker.rank(
            listOf(
                track("alternate-saved", "Saved Artist").copy(title = "Saved Song"),
                track("alternate-hidden", "Hidden Artist").copy(title = "Hidden Song"),
                track("fresh", "Fresh Artist")
            ),
            emptyList(), emptySet(), emptySet(), emptySet(), emptySet(), emptySet(),
            dismissedTrackIdentityKeys = setOf(dismissedIdentity),
            savedTrackIdentityKeys = setOf(savedIdentity)
        )
        assertEquals(listOf("Fresh Artist"), ranked.map { it.track.artist })
    }

    @Test
    fun scoreTiesPreserveSourceRelevanceOrder() {
        val first = track("source-first", "Artist A")
        val second = track("source-second", "Artist B")
        val ranked = RecommendationRanker.rank(
            listOf(first, second), emptyList(), emptySet(), emptySet(),
            emptySet(), emptySet(), emptySet()
        )
        assertEquals(listOf(first.url, second.url), ranked.map { it.track.url })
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
