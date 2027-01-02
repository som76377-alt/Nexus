package com.nexus.music.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeDiscoveryCacheTest {
    @Test
    fun shelfPlanRoundTripsAndKeepsStableOrder() {
        val plan = listOf(
            HomeShelfSpec("one", "Explore ambient", "ambient emerging artists", YoutubeSearchScope.MUSIC_SONGS),
            HomeShelfSpec("two", "Explore videos", "live sessions", YoutubeSearchScope.VIDEOS)
        )
        assertEquals(plan, HomeDiscoveryPlanCodec.decode(HomeDiscoveryPlanCodec.encode(plan)))
    }

    @Test
    fun invalidPlanRowsAreIgnoredWithoutDroppingValidRows() {
        val plan = listOf(HomeShelfSpec("one", "One", "one query"))
        val encoded = HomeDiscoveryPlanCodec.encode(plan) + "\\nnot-valid"
        assertEquals(plan, HomeDiscoveryPlanCodec.decode(encoded))
    }

    @Test
    fun emptyRefreshPreservesSavedShelfContents() {
        val oldTrack = CatalogTrack(
            "https://www.youtube.com/watch?v=old", "Saved song", "Artist", null, 180L, 100L
        )
        val saved = HomeShelfSnapshot(10L, listOf(oldTrack), listOf(oldTrack), listOf(oldTrack.url))
        val result = refreshedHomeShelfSnapshot(saved, 20L, emptyList(), 40, 8, 120)
        assertEquals(listOf(oldTrack), result.pool)
        assertEquals(listOf(oldTrack), result.displayedTracks)
        assertTrue(result.fetchedAtEpochMs >= saved.fetchedAtEpochMs)
    }
}
