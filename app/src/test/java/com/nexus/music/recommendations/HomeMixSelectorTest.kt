package com.nexus.music.recommendations

import com.nexus.music.catalog.CatalogTrack
import com.nexus.music.library.PlayHistoryEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMixSelectorTest {
    private val now = 1_800_000_000_000L

    @Test
    fun dailyMixIncludesOnlyTracksPlayedWithinTheLastDay() {
        val today = track("today")
        val yesterday = track("yesterday")
        val old = track("old")
        val events = listOf(
            PlayHistoryEvent(old, now - HomeMixSelector.DAY_MS - 1L),
            PlayHistoryEvent(yesterday, now - HomeMixSelector.DAY_MS + 1L),
            PlayHistoryEvent(today, now - 60_000L)
        )
        assertEquals(listOf(today, yesterday), HomeMixSelector.select(events, now, HomeMixSelector.DAY_MS))
    }

    @Test
    fun weeklyMixIncludesRecentSevenDaysAndOrdersNewestFirst() {
        val newest = track("newest")
        val older = track("older")
        val tooOld = track("too-old")
        val events = listOf(
            PlayHistoryEvent(older, now - HomeMixSelector.DAY_MS * 3L),
            PlayHistoryEvent(tooOld, now - HomeMixSelector.WEEK_MS - 1L),
            PlayHistoryEvent(newest, now - 2_000L)
        )
        assertEquals(listOf(newest, older), HomeMixSelector.select(events, now, HomeMixSelector.WEEK_MS))
    }

    @Test
    fun mixDeduplicatesTracksAndHonoursLimit() {
        val first = track("first")
        val duplicate = track("first")
        val second = track("second")
        val events = listOf(
            PlayHistoryEvent(first, now - 5_000L),
            PlayHistoryEvent(duplicate, now - 4_000L),
            PlayHistoryEvent(second, now - 3_000L)
        )
        assertEquals(listOf(second), HomeMixSelector.select(events, now, HomeMixSelector.WEEK_MS, limit = 1))
        assertTrue(HomeMixSelector.select(events, now, 0L).isEmpty())
    }

    private fun track(id: String) = CatalogTrack(
        url = "https://www.youtube.com/watch?v=$id",
        title = id,
        artist = "Artist",
        thumbnailUrl = null,
        durationSeconds = 60L,
        viewCount = null
    )
}
