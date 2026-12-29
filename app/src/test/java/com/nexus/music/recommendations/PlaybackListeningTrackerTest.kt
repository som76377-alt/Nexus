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

    private fun playFor(tracker: PlaybackListeningTracker, fromMs: Long, toMs: Long) {
        tracker.sample(true, fromMs, fromMs)
        var position = fromMs
        while (position < toMs) {
            position = minOf(position + 5_000L, toMs)
            tracker.sample(true, position, position)
        }
    }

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
        playFor(tracker, 0L, 25_000L)
        val event = tracker.startTrack(track("two"), 100_000L, "queue", 0L, 25_000L, 26_000L)
        assertNotNull(event)
        assertTrue(event!!.skipped)
        assertFalse(event.isFullListen)
        assertEquals(25_000L, event.listenedMs)
    }

    @Test fun completedShortTrackIsNotMisclassifiedAsSkip() {
        val tracker = PlaybackListeningTracker()
        start(tracker, durationMs = 25_000L)
        playFor(tracker, 0L, 25_000L)
        val event = tracker.startTrack(track("next"), 100_000L, "queue", 0L, 25_000L, 26_000L)
        assertNotNull(event)
        assertTrue(event!!.isFullListen)
        assertFalse(event.skipped)
    }

    @Test fun listeningToEightyPercentIsPositive() {
        val tracker = PlaybackListeningTracker()
        start(tracker)
        playFor(tracker, 0L, 80_000L)
        val event = tracker.finishCurrent(81_000L)
        assertNotNull(event)
        assertTrue(event!!.isFullListen)
        assertFalse(event.skipped)
    }

    @Test fun replayRequiresMeaningfulListeningAndNoEarlierSkips() {
        val tracker = PlaybackListeningTracker()
        start(tracker)
        playFor(tracker, 0L, 35_000L)
        val first = tracker.finishCurrent(36_000L)
        start(tracker)
        tracker.sample(true, 0L, 40_000L)
        var pos = 0L
        while (pos < 35_000L) {
            pos = minOf(pos + 5_000L, 35_000L)
            tracker.sample(true, pos, 40_000L + pos)
        }
        val second = tracker.finishCurrent(76_000L)
        assertEquals(1, first!!.replayIndex)
        assertEquals(2, second!!.replayIndex)
        assertTrue(second.isPositive)
    }

    @Test fun skippingSameSongTwiceNeverTurnsSecondPlayPositive() {
        val tracker = PlaybackListeningTracker()
        start(tracker, durationMs = 100_000L)
        playFor(tracker, 0L, 10_000L)
        val first = tracker.startTrack(track("other"), 100_000L, "queue", 0L, 10_000L, 11_000L)
        assertTrue(first!!.skipped)
        tracker.startTrack(track("one"), 100_000L, "queue", 0L, 20_000L, 21_000L)
        tracker.sample(true, 0L, 20_000L)
        tracker.sample(true, 5_000L, 25_000L)
        tracker.sample(true, 10_000L, 30_000L)
        val second = tracker.startTrack(track("other"), 100_000L, "queue", 0L, 30_000L, 31_000L)
        assertTrue(second!!.skipped)
        assertEquals(2, second.replayIndex)
        assertFalse(second.isPositive)
    }

    @Test fun recoveryAtTenSecondsContinuesTheSameSession() {
        val tracker = PlaybackListeningTracker()
        start(tracker, durationMs = 120_000L)
        playFor(tracker, 0L, 10_000L)
        tracker.onStreamRecovery(10_000L, 10_000L)
        tracker.sample(true, 10_000L, 11_000L)
        tracker.sample(true, 15_000L, 16_000L)
        tracker.sample(true, 20_000L, 21_000L)
        tracker.sample(true, 25_000L, 26_000L)
        tracker.sample(true, 30_000L, 31_000L)
        tracker.sample(true, 35_000L, 36_000L)
        val event = tracker.finishCurrent(37_000L)
        assertEquals(35_000L, event!!.listenedMs)
        assertEquals(1, event.replayIndex)
        assertFalse(event.skipped)
    }

    @Test fun recoveryAtSixtySecondsContinuesWithoutReplayOrSkip() {
        val tracker = PlaybackListeningTracker()
        start(tracker, durationMs = 120_000L)
        playFor(tracker, 0L, 60_000L)
        tracker.onStreamRecovery(60_000L, 60_000L)
        tracker.sample(true, 60_000L, 61_000L)
        tracker.sample(true, 65_000L, 66_000L)
        tracker.sample(true, 70_000L, 71_000L)
        val event = tracker.finishCurrent(72_000L)
        assertEquals(1, event!!.replayIndex)
        assertEquals(70_000L, event.listenedMs)
        assertFalse(event.skipped)
    }

    @Test fun repeatOneCreatesARealReplaySession() {
        val tracker = PlaybackListeningTracker()
        start(tracker, durationMs = 100_000L)
        playFor(tracker, 0L, 60_000L)
        val first = tracker.startTrack(track("one"), 100_000L, "repeat", 0L, 60_000L, 61_000L)
        assertNotNull(first)
        assertFalse(first!!.skipped)
        tracker.sample(true, 0L, 60_000L)
        tracker.sample(true, 5_000L, 65_000L)
        tracker.sample(true, 10_000L, 70_000L)
        tracker.sample(true, 15_000L, 75_000L)
        tracker.sample(true, 20_000L, 80_000L)
        tracker.sample(true, 25_000L, 85_000L)
        tracker.sample(true, 30_000L, 90_000L)
        tracker.sample(true, 35_000L, 95_000L)
        val second = tracker.finishCurrent(96_000L)
        assertEquals(2, second!!.replayIndex)
        assertTrue(second.isPositive)
    }


    @Test fun errorIdleReplacementResumeKeepsOneSessionAndDoesNotSkip() {
        val tracker = PlaybackListeningTracker()
        start(tracker, durationMs = 120_000L)
        playFor(tracker, 0L, 12_000L)

        // Real callback order: error -> IDLE -> replacement transition -> resume.
        tracker.markCurrentPlaybackBroken()
        val shouldFinishIdle = false // STATE_IDLE while playerError != null
        if (shouldFinishIdle) tracker.finishCurrent(13_000L)
        tracker.onStreamRecovery(12_000L, 12_000L)
        tracker.sample(true, 12_000L, 13_000L)
        tracker.sample(true, 17_000L, 18_000L)
        tracker.sample(true, 22_000L, 23_000L)
        val completed = tracker.startTrack(track("next"), 100_000L, "queue", 0L, 23_000L, 24_000L)

        assertNotNull(completed)
        assertEquals(22_000L, completed!!.listenedMs)
        assertFalse(completed.skipped)
        assertFalse(completed.isPositive)
    }


    @Test fun repeatedRecoveryAndFreshUrlReplacementStayInOneListeningSession() {
        val tracker = PlaybackListeningTracker()
        start(tracker, durationMs = 120_000L)
        playFor(tracker, 0L, 12_000L)

        // A stream error and two local replacements (fallback + fresh URL) are repairs,
        // not user track transitions. They must not increment replayIndex or classify a skip.
        tracker.markCurrentPlaybackBroken()
        tracker.onStreamRecovery(12_000L, 12_000L)
        tracker.sample(true, 12_000L, 13_000L)
        tracker.sample(true, 17_000L, 18_000L)
        tracker.onStreamRecovery(17_000L, 18_000L)
        tracker.sample(true, 17_000L, 19_000L)
        tracker.sample(true, 22_000L, 24_000L)

        val event = tracker.startTrack(
            track("next"),
            100_000L,
            "queue",
            0L,
            24_000L,
            26_000L
        )
        assertNotNull(event)
        assertEquals(1, event!!.replayIndex)
        assertEquals(1_000L, event.startedAtMs)
        assertEquals(22_000L, event.listenedMs)
        assertFalse(event.skipped)
    }

    @Test fun replayBonusOnlyChecksImmediatelyPreviousPlay() {
        val tracker = PlaybackListeningTracker()
        start(tracker, "same")
        playFor(tracker, 0L, 10_000L)
        val skipped = tracker.startTrack(track("other"), 100_000L, "queue", 0L, 10_000L, 11_000L)
        assertTrue(skipped!!.skipped)

        tracker.startTrack(track("same"), 100_000L, "queue", 0L, 20_000L, 21_000L)
        playFor(tracker, 0L, 35_000L)
        val nonSkip = tracker.startTrack(track("other2"), 100_000L, "queue", 0L, 55_000L, 56_000L)
        assertFalse(nonSkip!!.skipped)

        tracker.startTrack(track("same"), 100_000L, "queue", 0L, 60_000L, 61_000L)
        playFor(tracker, 0L, 35_000L)
        val replay = tracker.finishCurrent(96_000L)
        assertEquals(3, replay!!.replayIndex)
        assertTrue(replay.isPositive)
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
        playFor(tracker, 0L, 45_000L)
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
