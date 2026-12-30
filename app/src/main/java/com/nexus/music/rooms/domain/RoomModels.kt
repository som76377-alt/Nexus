package com.nexus.music.rooms.domain

import com.nexus.music.rooms.RoomMessage

/**
 * Stable domain vocabulary for the listening-room engine.
 *
 * These types intentionally do not depend on Android, Media3, OkHttp, or Supabase.
 * Wire/database conversion belongs in the data layer.
 */
enum class RoomActionType(val wireValue: String) {
    TRACK("TRACK"),
    PLAY("PLAY"),
    PAUSE("PAUSE"),
    SEEK("SEEK"),
    RECOVERY("RECOVERY"),
    STATE("STATE");

    companion object {
        fun fromWireValue(value: String): RoomActionType? =
            entries.firstOrNull { it.wireValue == value }
    }
}

/** User command or OS playback interruption captured at the player boundary. */
sealed interface RoomPlayerIntent {
    data object Play : RoomPlayerIntent
    data object Pause : RoomPlayerIntent
    /** Android paused playback for audio focus loss or becoming-noisy; never publish this as a room command. */
    data object SystemPause : RoomPlayerIntent
    /** Android resumed playback after transient audio focus was regained. */
    data object SystemResume : RoomPlayerIntent
    data class SeekTo(val positionMs: Long) : RoomPlayerIntent
    data class SelectTrack(
        val sourceId: String,
        val canonicalSourceUrl: String,
        val title: String,
        val artist: String?,
        val shouldPlay: Boolean = false
    ) : RoomPlayerIntent
}

/**
 * A user or recovery command against the authoritative room playback revision.
 *
 * expectedRevision is the database compare-and-swap version, not a Lamport counter.
 */
data class RoomCommand(
    val roomId: String,
    val actionId: String,
    val expectedRevision: Long,
    val originDeviceId: String,
    val actionType: RoomActionType,
    /** Database source_id; it may be a video ID rather than the canonical URL. */
    val sourceId: String,
    val canonicalSourceUrl: String,
    val title: String,
    val artist: String?,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long
) {
    init {
        require(roomId.isNotBlank()) { "roomId must not be blank" }
        require(actionId.isNotBlank()) { "actionId must not be blank" }
        require(expectedRevision >= 0L) { "expectedRevision must be non-negative" }
        require(originDeviceId.isNotBlank()) { "originDeviceId must not be blank" }
        require(sourceId.isNotBlank()) { "sourceId must not be blank" }
        require(canonicalSourceUrl.isNotBlank()) { "canonicalSourceUrl must not be blank" }
        require(title.isNotBlank()) { "title must not be blank" }
        require(positionMs >= 0L) { "positionMs must be non-negative" }
        require(durationMs >= 0L) { "durationMs must be non-negative" }
    }
}

/** Authoritative playback row read from the room backend. */
data class RoomPlaybackSnapshot(
    val roomId: String,
    /** Database source_id; it may be a video ID rather than the canonical URL. */
    val sourceId: String,
    val canonicalSourceUrl: String,
    val title: String,
    val artist: String?,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val revision: Long,
    val updatedBy: String,
    val updatedAt: String,
    val actionId: String,
    val actionType: RoomActionType,
    val originDeviceId: String?,
    val commandAt: String
) {
    init {
        require(revision >= 0L) { "revision must be non-negative" }
        require(positionMs >= 0L) { "positionMs must be non-negative" }
        require(durationMs >= 0L) { "durationMs must be non-negative" }
    }
}

/** Small player-neutral snapshot; Media3 constants never cross this boundary. */
data class LocalPlaybackSnapshot(
    val sourceId: String = "",
    val canonicalSourceUrl: String = "",
    val title: String = "",
    val artist: String? = null,
    /** Desired playback state; remains true while audio is buffering. */
    val playWhenReady: Boolean = false,
    /** Actual audio advancement, used only for drift measurement. */
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isReady: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L
)

enum class RoomConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONCILING,
    ERROR
}

data class RoomReceiptInvalidation(val userId: String, val lastReadAt: String)
data class RoomChatBroadcastEvent(
    val roomId: String,
    val message: RoomMessage,
    val receivedAtElapsedMs: Long
)
data class RoomReceiptBroadcastEvent(
    val roomId: String,
    val receipt: RoomReceiptInvalidation?,
    val receivedAtElapsedMs: Long
)

sealed interface RoomRealtimeSignal {
    data object PlaybackInvalidated : RoomRealtimeSignal
    data class PlaybackUpdated(val snapshot: RoomPlaybackSnapshot) : RoomRealtimeSignal
    data class ChatInvalidated(
        val via: String,
        val message: RoomMessage?,
        val receivedAtElapsedMs: Long
    ) : RoomRealtimeSignal
    data class Diagnostic(val event: String, val detail: String) : RoomRealtimeSignal
    data class ChatReceiptInvalidated(val receipt: RoomReceiptInvalidation?) : RoomRealtimeSignal
    data class TypingChanged(val userId: String, val isTyping: Boolean) : RoomRealtimeSignal
    data class StartScheduled(
        val revision: Long,
        val sourceId: String,
        val startAt: String
    ) : RoomRealtimeSignal
    data class ConnectionChanged(val connected: Boolean) : RoomRealtimeSignal
    data class HeartbeatReply(val receivedAtElapsedMs: Long) : RoomRealtimeSignal
    /** Durable shared-reader state changed; consumers fetch the latest row from Postgres. */
    data object SharedDocumentInvalidated : RoomRealtimeSignal
}

data class RoomPlaybackReadyResult(
    val startAt: String?,
    val activeMembers: Int,
    val readyMembers: Int
)

data class RoomControllerState(
    val roomId: String? = null,
    val connection: RoomConnectionState = RoomConnectionState.DISCONNECTED,
    val playback: RoomPlaybackSnapshot? = null,
    val lastError: String? = null,
    val realtimeConnected: Boolean = false,
    val lastHeartbeatReplyElapsedMs: Long = 0L,
    val chatSignalVersion: Long = 0L,
    val chatSignalVia: String = "broadcast_signal",
    val chatReceiptSignalVersion: Long = 0L,
    val peerTyping: Boolean = false,
    /** Non-error progress shown while a room operation is running. */
    val statusMessage: String? = null
)

data class RoomPublishResult(
    val applied: Boolean,
    val revision: Long
)

/** Device/build facts attached to each exported room diagnostic log. */
data class RoomDiagnosticsDeviceInfo(
    val appVersion: String = "unknown",
    val deviceModel: String = "unknown",
    val apiLevel: Int = 0,
    val wakeMode: Int = 0
)

/** Formats the bounded, device-local synchronization timeline for export. */
object RoomDiagnosticsFormatter {
    const val MAX_ENTRIES = 300

    fun wakeModeName(wakeMode: Int): String = when (wakeMode) {
        0 -> "NONE"
        1 -> "LOCAL"
        2 -> "NETWORK"
        else -> "UNKNOWN"
    }

    fun format(
        device: RoomDiagnosticsDeviceInfo,
        clockOffsetMs: Long?,
        roundTripMs: Long?,
        phase: String,
        events: List<String>
    ): String = buildString {
        appendLine("Nexus room synchronization diagnostics")
        appendLine("app_version=${device.appVersion}")
        appendLine("device_model=${device.deviceModel}")
        appendLine("api_level=${device.apiLevel}")
        appendLine("wake_mode=${wakeModeName(device.wakeMode)}")
        appendLine("clock_offset_ms=${clockOffsetMs ?: "unknown"}")
        appendLine("clock_rtt_ms=${roundTripMs ?: "unknown"}")
        appendLine("phase=$phase")
        appendLine("Events use device-local monotonic elapsed time; server timestamps anchor cross-device comparisons.")
        events.takeLast(MAX_ENTRIES).forEach { appendLine(it) }
    }
}

/** Bounded diagnostics for measuring actual transport and playback behavior on devices. */
data class RoomDiagnosticsSnapshot(
    val lastPublishLatencyMs: Long? = null,
    val lastSnapshotLatencyMs: Long? = null,
    val lastApplyLatencyMs: Long? = null,
    val lastDriftMs: Long? = null,
    val lastRoundTripMs: Long? = null,
    val lastCommandAgeMs: Long? = null,
    val device: RoomDiagnosticsDeviceInfo = RoomDiagnosticsDeviceInfo(),
    val clockOffsetMs: Long? = null,
    val playbackPhase: String = "LOCAL",
    val events: List<String> = emptyList()
) {
    val summary: String
        get() = "app=${device.appVersion} · ${device.deviceModel} · API ${device.apiLevel} · " +
            "wake=${RoomDiagnosticsFormatter.wakeModeName(device.wakeMode)} · offset=${clockOffsetMs?.let { "${it}ms" } ?: "unknown"} · " +
            "publish=${lastPublishLatencyMs?.let { "${it}ms" } ?: "—"} · " +
            "snapshot=${lastSnapshotLatencyMs?.let { "${it}ms" } ?: "—"} · " +
            "apply=${lastApplyLatencyMs?.let { "${it}ms" } ?: "—"} · " +
            "peer-age=${lastCommandAgeMs?.let { "${it}ms" } ?: "—"} · " +
            "drift=${lastDriftMs?.let { "${it}ms" } ?: "—"} · " +
            "RTT=${lastRoundTripMs?.let { "${it}ms" } ?: "—"} · phase=$playbackPhase"

    fun exportText(): String = RoomDiagnosticsFormatter.format(
        device = device,
        clockOffsetMs = clockOffsetMs,
        roundTripMs = lastRoundTripMs,
        phase = playbackPhase,
        events = events
    )
}
