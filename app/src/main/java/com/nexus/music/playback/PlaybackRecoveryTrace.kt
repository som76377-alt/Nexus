package com.nexus.music.playback

import com.nexus.music.BuildConfig
import androidx.media3.common.Player
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class PlaybackRecoveryTraceEvent(
    val timestampMs: Long,
    val reason: String,
    val playerState: Int?,
    val playWhenReady: Boolean?
)

/** Bounded, process-local event buffer used only by the debug recovery screen. */
internal class PlaybackRecoveryTraceBuffer(private val capacity: Int = 250) {
    private val events = ArrayDeque<PlaybackRecoveryTraceEvent>()

    init {
        require(capacity > 0)
    }

    @Synchronized
    fun record(event: PlaybackRecoveryTraceEvent) {
        events.addLast(event)
        while (events.size > capacity) events.removeFirst()
    }

    @Synchronized
    fun snapshot(): List<PlaybackRecoveryTraceEvent> = events.toList()

    fun formattedSnapshot(): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        return snapshot().joinToString("\n") { event ->
            "${formatter.format(Date(event.timestampMs))} | ${event.reason}" +
                (event.playerState?.let { " | state=${stateName(it)}" } ?: "") +
                (event.playWhenReady?.let { " | playWhenReady=$it" } ?: "")
        }
    }

    companion object {
        fun stateName(state: Int): String = when (state) {
            Player.STATE_IDLE -> "IDLE"
            Player.STATE_BUFFERING -> "BUFFERING"
            Player.STATE_READY -> "READY"
            Player.STATE_ENDED -> "ENDED"
            else -> "UNKNOWN($state)"
        }
    }
}

internal object PlaybackRecoveryTrace {
    private val buffer = PlaybackRecoveryTraceBuffer()

    fun record(reason: String, playerState: Int, playWhenReady: Boolean) {
        if (!BuildConfig.DEBUG) return
        buffer.record(
            PlaybackRecoveryTraceEvent(
                timestampMs = System.currentTimeMillis(),
                reason = reason,
                playerState = playerState,
                playWhenReady = playWhenReady
            )
        )
    }

    fun recordWithoutPlayerState(reason: String) {
        if (!BuildConfig.DEBUG) return
        buffer.record(
            PlaybackRecoveryTraceEvent(
                timestampMs = System.currentTimeMillis(),
                reason = reason,
                playerState = null,
                playWhenReady = null
            )
        )
    }

    fun formattedSnapshot(): String =
        if (BuildConfig.DEBUG) buffer.formattedSnapshot() else "Recovery tracing is available in debug builds only."
}
