package com.nexus.music.recommendations

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackListeningTrackerTest {
    @Test
    fun tapAndBufferingDoNotCreateAListeningEvent() {
        val tracker = PlaybackListeningTracker()
        assertNull(tracker.onSnapshot(
            sourceId = "https://www.youtube.com/watch?v=track001",
            title = "Track",
            artist = "Artist",
            artworkUrl = null,
            positionMs = 0L,
            durationMs = 180_000L,
            playbackState = 2,
            playWhenReady = true,
            elapsedRealtimeMs = 1_000L,
            wallClockMs = 10_000L
        ))
        assertNull(tracker.flush(11_000L))
    }

    @Test
    fun completedPlaybackAccumulatesRealProgress() {
        val tracker = PlaybackListeningTracker()
        tracker.onSnapshot(
            sourceId = "https://www.youtube.com/watch?v=track001",
            title = "Track",
            artist = "Artist",
            artworkUrl = null,
            positionMs = 0L,
            durationMs = 10_000L,
            playbackState = 3,
            playWhenReady = true,
            elapsedRealtimeMs = 1_000L,
            wallClockMs = 10_000L
        )
        tracker.onSnapshot(
            sourceId = "https://www.youtube.com/watch?v=track001",
            title = "Track",
            artist = "Artist",
            artworkUrl = null,
            positionMs = 4_000L,
            durationMs = 10_000L,
            playbackState = 3,
            playWhenReady = true,
            elapsedRealtimeMs = 5_000L,
            wallClockMs = 14_000L
        )
        val event = tracker.onSnapshot(
            sourceId = "https://www.youtube.com/watch?v=track001",
            title = "Track",
            artist = "Artist",
            artworkUrl = null,
            positionMs = 10_000L,
            durationMs = 10_000L,
            playbackState = 4,
            playWhenReady = false,
            elapsedRealtimeMs = 11_000L,
            wallClockMs = 20_000L
        )

        assertEquals(10_000L, event?.listenedMs)
        assertTrue(event?.completed == true)
        assertFalse(event?.skipped == true)
    }

    @Test
    fun pausedTimeAndLargeSeekAreNotCountedAsListening() {
        val tracker = PlaybackListeningTracker()
        val url = "https://www.youtube.com/watch?v=track002"
        tracker.onSnapshot(url, "Track", "Artist", null, 0L, 180_000L, 3, true, 1_000L, 1_000L)
        tracker.onSnapshot(url, "Track", "Artist", null, 2_000L, 180_000L, 3, true, 3_000L, 3_000L)
        tracker.onSnapshot(url, "Track", "Artist", null, 2_000L, 180_000L, 3, false, 13_000L, 13_000L)
        tracker.onSnapshot(url, "Track", "Artist", null, 90_000L, 180_000L, 3, true, 14_000L, 14_000L)

        val event = tracker.flush(15_000L)
        assertEquals(2_000L, event?.listenedMs)
    }

    @Test
    fun changingTrackFinishesPreviousSessionAndMarksQuickSkip() {
        val tracker = PlaybackListeningTracker()
        tracker.onSnapshot(
            "https://www.youtube.com/watch?v=track003", "First", "Artist A", null,
            0L, 240_000L, 3, true, 1_000L, 1_000L
        )
        tracker.onSnapshot(
            "https://www.youtube.com/watch?v=track003", "First", "Artist A", null,
            8_000L, 240_000L, 3, true, 9_000L, 9_000L
        )

        val previous = tracker.onSnapshot(
            "https://www.youtube.com/watch?v=track004", "Second", "Artist B", null,
            0L, 180_000L, 3, true, 10_000L, 10_000L
        )
        assertEquals("First", previous?.track?.title)
        assertTrue(previous?.skipped == true)
        assertEquals(8_000L, previous?.listenedMs)
    }
}
