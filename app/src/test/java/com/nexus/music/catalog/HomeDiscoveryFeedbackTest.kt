package com.nexus.music.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeDiscoveryFeedbackTest {
    private val track = CatalogTrack(
        url = "https://www.youtube.com/watch?v=abcdefghijk",
        title = "Song",
        artist = "Artist",
        thumbnailUrl = null,
        durationSeconds = 180L,
        viewCount = null
    )
    private val otherSong = track.copy(url = "https://www.youtube.com/watch?v=lmnopqrstuv", title = "Other song")
    private val memory = HomeDiscoveryMemory(emptyMap(), emptySet(), emptySet(), emptySet())

    @Test fun dismissingOneSongDoesNotBlockItsArtistOrOtherSongs() {
        val dismissed = memory.copy(dismissedTrackUrls = setOf(track.url))
        val ranked = HomeDiscoveryEngine.rankTracks(
            listOf(track, otherSong), dismissed, emptyList(), emptyList(), seed = 1L
        )
        assertEquals(listOf(otherSong), ranked)
        assertTrue(dismissed.dislikedArtists.isEmpty())
    }

    @Test fun artistBlockingHidesAllSongsByThatArtistWithoutDismissingTracks() {
        val blocked = memory.copy(dislikedArtists = setOf("artist"))
        val ranked = HomeDiscoveryEngine.rankTracks(
            listOf(track, otherSong), blocked, emptyList(), emptyList(), seed = 1L
        )
        assertTrue(ranked.isEmpty())
        assertTrue(blocked.dismissedTrackUrls.isEmpty())
    }

    @Test fun bothFeedbackTypesCanBeUndoneIndependently() {
        val both = memory.copy(dismissedTrackUrls = setOf(track.url), dislikedArtists = setOf("artist"))
        val restoreSong = both.copy(dismissedTrackUrls = both.dismissedTrackUrls - track.url)
        val unblockArtist = both.copy(dislikedArtists = both.dislikedArtists - "artist")
        assertTrue(track.url !in restoreSong.dismissedTrackUrls)
        assertTrue("artist" in restoreSong.dislikedArtists)
        assertTrue(track.url in unblockArtist.dismissedTrackUrls)
        assertTrue("artist" !in unblockArtist.dislikedArtists)
    }
}
