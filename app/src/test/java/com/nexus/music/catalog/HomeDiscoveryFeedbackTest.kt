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
        val alternateUpload = track.copy(
            url = "https://www.youtube.com/watch?v=zyxwvutsrqp",
            uploaderName = "Different label"
        )
        val sameTitleDifferentArtist = track.copy(
            url = "https://www.youtube.com/watch?v=abcdefghij2",
            artist = "Another artist"
        )
        val dismissed = HomeDiscoveryFeedback.dismissTrack(memory, track)
        val ranked = HomeDiscoveryEngine.rankTracks(
            listOf(track, alternateUpload, otherSong, sameTitleDifferentArtist),
            dismissed, emptyList(), emptyList(), seed = 1L
        )
        assertEquals(2, ranked.size)
        assertTrue(otherSong in ranked)
        assertTrue(sameTitleDifferentArtist in ranked)
        assertTrue(dismissed.dislikedArtists.isEmpty())
    }

    @Test fun artistBlockingHidesAllSongsByThatArtistWithoutDismissingTracks() {
        val blocked = HomeDiscoveryFeedback.blockArtist(memory, track)
        val ranked = HomeDiscoveryEngine.rankTracks(
            listOf(track, otherSong), blocked, emptyList(), emptyList(), seed = 1L
        )
        assertTrue(ranked.isEmpty())
        assertTrue(blocked.dismissedTrackUrls.isEmpty())
    }

    @Test fun bothFeedbackTypesCanBeUndoneIndependently() {
        val both = HomeDiscoveryFeedback.blockArtist(
            HomeDiscoveryFeedback.dismissTrack(memory, track), track
        )
        val restoreSong = HomeDiscoveryFeedback.restoreTrack(both, track)
        val unblockArtist = HomeDiscoveryFeedback.unblockArtist(both, track)
        assertTrue(track.url !in restoreSong.dismissedTrackUrls)
        assertTrue("artist" in restoreSong.dislikedArtists)
        assertTrue(track.url in unblockArtist.dismissedTrackUrls)
        assertTrue("artist" !in unblockArtist.dislikedArtists)
    }
}
