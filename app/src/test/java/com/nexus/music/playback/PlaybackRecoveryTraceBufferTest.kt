package com.nexus.music.playback

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRecoveryTraceBufferTest {
    @Test
    fun recordsTimestampStatePlayWhenReadyAndReason() {
        val buffer = PlaybackRecoveryTraceBuffer()
        buffer.record(
            PlaybackRecoveryTraceEvent(
                timestampMs = 1_800_000_000_000L,
                reason = "player_error code=1002",
                playerState = Player.STATE_IDLE,
                playWhenReady = true
            )
        )

        val formatted = buffer.formattedSnapshot()
        assertTrue(formatted.contains("player_error code=1002"))
        assertTrue(formatted.contains("state=IDLE"))
        assertTrue(formatted.contains("playWhenReady=true"))
        assertTrue(formatted.contains("2027-"))
    }

    @Test
    fun retainsOnlyMostRecentEventsInOrder() {
        val buffer = PlaybackRecoveryTraceBuffer(capacity = 2)
        for (index in 1..3) {
            buffer.record(
                PlaybackRecoveryTraceEvent(
                    timestampMs = index.toLong(),
                    reason = "event_$index",
                    playerState = Player.STATE_READY,
                    playWhenReady = false
                )
            )
        }

        assertEquals(listOf("event_2", "event_3"), buffer.snapshot().map { it.reason })
    }
}
