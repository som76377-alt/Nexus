package com.nexus.music.recommendations

import com.nexus.music.catalog.CatalogTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackListeningTrackerTest {
    private fun track(id: String, durationSeconds: Long = 100L) = CatalogTrack(
        url = "https://music.youtube.com/watch?v=$id",
        title = id,
        artist = "Artist",
        thumbnailUrl = null,
        durationSeconds = durationSeconds,
        viewCount = null
    )

    private fun start(
        tracker: PlaybackListeningTracker,
        id: String = "one",
        durationMs: Long = 100_000L
    ) {
        tracker.startTrack(
            track = track(id, durationMs / 1_000L),
            durationMs = durationMs,
            source = "test_queue",
            positionMs = 0L,
            elapsedRealtimeMs = 0L,
            wallClockMs = 1_000L
        )
    }

    @Test fun skipUnderThirtySecondsIsNegative() {
        val tracker = PlaybackListeningTracker()
        start(tracker, durationMs = 60_000L)
        tracker.sample(true, 0L, 0L)
        tracker.sample(true, 25_000L, 25_000L)
        val event = tracker.startTrack(track("two"), 100_000L, "queue", 0L, 25_000L, 26_000L)
        assertNotNull(event)
        assertTrue(event!!.skipped)
        assertFalse(event.isFullListen)
        assertEquals(25_000L, event.listenedMs)
    }

    @Test fun completedShortTrackIsNotMisclassifiedAsSkip() {
        val tracker = PlaybackListeningTracker()
        start(tracker, durationMs = 25_000L)
        tracker.sample(true, 0L, 0L)
        tracker.sample(true, 25_000L, 25_000L)
        val event = tracker.startTrack(track("next"), 100_000L, "queue", 0L, 25_000L, 26_000L)
        assertNotNull(event)
        assertTrue(event!!.isFullListen)
        assertFalse(event.skipped)
    }

    @Test fun listeningToEightyPercentIsPositive() {
        val tracker = PlaybackListeningTracker()
        start(tracker)
        tracker.sample(true, 0L, 0L)
        tracker.sample(true, 80_000L, 80_000L)
        val event = tracker.finishCurrent(81_000L)
        assertNotNull(event)
        assertTrue(event!!.isFullListen)
        assertFalse(event.skipped)
    }

    @Test fun replayIsCountedAsAnotherPositiveSession() {
        val tracker = PlaybackListeningTracker()
        start(tracker)
        tracker.sample(true, 0L, 0L)
        tracker.sample(true, 10_000L, 10_000L)
        val first = tracker.finishCurrent(11_000L)
        start(tracker)
        tracker.sample(true, 0L, 20_000L)
        tracker.sample(true, 10_000L, 30_000L)
        val second = tracker.finishCurrent(31_000L)
        assertEquals(1, first!!.replayIndex)
        assertEquals(2, second!!.replayIndex)
        assertTrue(second.isPositive)
    }

    @Test fun pausedTimeDoesNotAccumulate() {
        val tracker = PlaybackListeningTracker()
        start(tracker)
        tracker.sample(true, 0L, 0L)
        tracker.sample(true, 10_000L, 10_000L)
        tracker.sample(false, 10_000L, 30_000L)
        tracker.sample(true, 10_000L, 50_000L)
        tracker.sample(true, 15_000L, 55_000L)
        val event = tracker.finishCurrent(56_000L)
        assertEquals(15_000L, event!!.listenedMs)
    }

    @Test fun seekJumpDoesNotCountAsListenedAudio() {
        val tracker = PlaybackListeningTracker()
        start(tracker)
        tracker.sample(true, 0L, 0L)
        tracker.sample(true, 10_000L, 10_000L)
        tracker.onSeek(80_000L, 10_000L)
        tracker.sample(true, 85_000L, 15_000L)
        val event = tracker.finishCurrent(16_000L)
        assertEquals(15_000L, event!!.listenedMs)
    }

    @Test fun autoNextFinalizesPreviousTrackAndStartsNext() {
        val tracker = PlaybackListeningTracker()
        start(tracker, "first")
        tracker.sample(true, 0L, 0L)
        tracker.sample(true, 45_000L, 45_000L)
        val previous = tracker.startTrack(
            track("second"),
            100_000L,
            "auto_next",
            0L,
            45_000L,
            46_000L
        )
        assertEquals("first", previous!!.track.title)
        assertFalse(previous.skipped)
        tracker.sample(true, 0L, 45_000L)
        tracker.sample(true, 5_000L, 50_000L)
        assertEquals(5_000L, tracker.finishCurrent(51_000L)!!.listenedMs)
    }
}
