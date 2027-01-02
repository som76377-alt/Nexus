package com.nexus.music.catalog

import com.nexus.music.ui.HomeDiscoveryCategory
import com.nexus.music.ui.HomeDiscoveryGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeDiscoveryEngineTest {
    private val groups = listOf(
        HomeDiscoveryGroup(
            id = "genres",
            title = "Genres",
            categories = listOf(
                HomeDiscoveryCategory("jazz", "Jazz", "jazz music", YoutubeSearchScope.MUSIC_SONGS),
                HomeDiscoveryCategory("indie", "Indie", "independent music", YoutubeSearchScope.MUSIC_SONGS),
                HomeDiscoveryCategory("classical", "Classical", "classical music", YoutubeSearchScope.MUSIC_SONGS),
                HomeDiscoveryCategory("ambient", "Ambient", "ambient music", YoutubeSearchScope.EVERYTHING)
            )
        )
    )

    @Test
    fun initialPlanCombinesListenerSignalsWithExplorationAndIsSeeded() {
        val recent = listOf(track("recent", "Recent Artist"))
        val saved = listOf(track("saved", "Saved Artist"))
        val memory = emptyMemory()

        val first = HomeDiscoveryEngine.createInitialPlan(groups, recent, saved, memory, seed = 42L)
        val repeated = HomeDiscoveryEngine.createInitialPlan(groups, recent, saved, memory, seed = 42L)

        assertEquals(first, repeated)
        assertTrue(first.any { it.query.contains("similar to", ignoreCase = true) })
        assertTrue(first.any { it.query.contains("emerging artists", ignoreCase = true) })
        assertTrue(first.size <= 9)
    }

    @Test
    fun resultsExpandIntoShelvesForPreviouslyUnknownArtists() {
        val results = listOf(
            track("one", "Known Artist"),
            track("two", "New Artist One"),
            track("three", "New Artist Two"),
            track("four", "New Artist One"),
            track("five", "Dismissed Artist")
        )
        val memory = emptyMemory().copy(dislikedArtists = setOf("dismissed artist"))
        val expanded = HomeDiscoveryEngine.expandFromResults(
            results = results,
            knownArtists = setOf("Known Artist"),
            existingShelfIds = emptySet(),
            memory = memory,
            currentShelfCount = 5,
            seed = 7L
        )
        val repeated = HomeDiscoveryEngine.expandFromResults(
            results = results,
            knownArtists = setOf("Known Artist"),
            existingShelfIds = emptySet(),
            memory = memory,
            currentShelfCount = 5,
            seed = 7L
        )

        assertEquals(expanded, repeated)
        assertEquals(2, expanded.size)
        assertTrue(expanded.all { it.title.startsWith("A new voice:") })
        assertTrue(expanded.none { it.title.contains("Known Artist") || it.title.contains("Dismissed Artist") })
    }

    @Test
    fun rankingAvoidsDismissedTracksAndPrefersUnseenItems() {
        val unseen = track("unseen", "New Artist")
        val previouslyRecommended = track("seen", "Another Artist")
        val dismissed = track("dismissed", "Hidden Artist")
        val memory = emptyMemory().copy(
            recommendedTrackUrls = setOf(previouslyRecommended.url),
            dismissedTrackUrls = setOf(dismissed.url),
            dislikedArtists = setOf("hidden artist")
        )

        val ranked = HomeDiscoveryEngine.rankTracks(
            tracks = listOf(previouslyRecommended, dismissed, unseen),
            memory = memory,
            recentTracks = emptyList(),
            savedTracks = emptyList(),
            seed = 1L
        )

        assertEquals(unseen, ranked.first())
        assertFalse(ranked.contains(dismissed))
        assertTrue(ranked.contains(previouslyRecommended))
    }

    @Test
    fun rankingMergesDuplicateUploadsOfTheSameSong() {
        val firstUpload = track("upload-one", "Artist").copy(title = "Artist - Same Song")
        val secondUpload = track("upload-two", "Artist").copy(title = "Same Song")
        val ranked = HomeDiscoveryEngine.rankTracks(
            tracks = listOf(firstUpload, secondUpload),
            memory = emptyMemory(),
            recentTracks = emptyList(),
            savedTracks = emptyList(),
            seed = 77L
        )
        assertEquals(1, ranked.size)
    }

    @Test
    fun dismissingOneCardKeepsOtherUploadsAndSongsAvailable() {
        val dismissed = track("dismissed", "Artist").copy(title = "Same Song")
        val duplicateUpload = track("duplicate", "Artist").copy(title = "Artist - Same Song")
        val otherSong = track("other", "Artist").copy(title = "Different Song")
        val memory = emptyMemory().copy(dismissedTrackUrls = setOf(dismissed.url))
        val ranked = HomeDiscoveryEngine.rankTracks(
            tracks = listOf(dismissed, duplicateUpload, otherSong),
            memory = memory,
            recentTracks = emptyList(),
            savedTracks = emptyList(),
            seed = 8L
        )
        assertFalse(ranked.contains(dismissed))
        assertTrue(ranked.contains(duplicateUpload))
        assertTrue(ranked.contains(otherSong))
    }

    @Test
    fun rankingIsStableForTheSameRecommendationGeneration() {
        val tracks = listOf(
            track("one", "Artist One"),
            track("two", "Artist Two"),
            track("three", "Artist Three"),
            track("four", "Artist One")
        )
        val memory = emptyMemory().copy(
            playedArtistWeights = mapOf("artist one" to 8, "artist two" to 3)
        )

        val first = HomeDiscoveryEngine.rankTracks(
            tracks = tracks,
            memory = memory,
            recentTracks = emptyList(),
            savedTracks = emptyList(),
            seed = 991L
        )
        val repeated = HomeDiscoveryEngine.rankTracks(
            tracks = tracks,
            memory = memory,
            recentTracks = emptyList(),
            savedTracks = emptyList(),
            seed = 991L
        )

        assertEquals(first, repeated)
    }

    @Test
    fun rankingPrefersStrongListenerAffinityOverRawPopularity() {
        val familiar = track("familiar", "Loved Artist").copy(viewCount = 10L)
        val popular = track("popular", "Unknown Artist").copy(viewCount = 9_000_000L)
        val ranked = HomeDiscoveryEngine.rankTracks(
            tracks = listOf(popular, familiar),
            memory = emptyMemory().copy(playedArtistWeights = mapOf("loved artist" to 20)),
            recentTracks = emptyList(),
            savedTracks = emptyList(),
            seed = 12L
        )
        assertEquals(familiar, ranked.first())
    }

    @Test
    fun rankingDiversifiesArtistsBeforeRepeatingTheSameOne() {
        val first = track("first", "Favourite Artist")
        val second = track("second", "Favourite Artist")
        val alternative = track("alternative", "Another Artist")
        val ranked = HomeDiscoveryEngine.rankTracks(
            tracks = listOf(first, second, alternative),
            memory = emptyMemory().copy(playedArtistWeights = mapOf("favourite artist" to 40)),
            recentTracks = emptyList(),
            savedTracks = emptyList(),
            seed = 3L
        )
        assertTrue(ranked.size >= 2)
        assertTrue(ranked[0].artist != ranked[1].artist)
    }

    private fun emptyMemory() = HomeDiscoveryMemory(
        playedArtistWeights = emptyMap(),
        dismissedTrackUrls = emptySet(),
        dismissedTrackIdentityKeys = emptySet(),
        dislikedArtists = emptySet(),
        recommendedTrackUrls = emptySet()
    )

    private fun track(url: String, artist: String) = CatalogTrack(
        url = "https://www.youtube.com/watch?v=$url",
        title = "Track $url",
        artist = artist,
        thumbnailUrl = null,
        durationSeconds = 180L,
        viewCount = 100L
    )
}
