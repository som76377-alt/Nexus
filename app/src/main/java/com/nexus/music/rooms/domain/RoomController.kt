package com.nexus.music.rooms.domain

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Lifecycle owner for a single active listening-room session.
 *
 * The production implementation is owned by PlaybackService, not ListeningRoomActivity.
 * UI components observe state and diagnostics, and attach or detach the active room.
 * Playback intents enter through the player port; the controller owns heartbeat,
 * realtime, reconciliation, and drift jobs.
 */
interface RoomController {
    val state: StateFlow<RoomControllerState>
    val diagnostics: StateFlow<RoomDiagnosticsSnapshot>
    val chatBroadcastEvents: Flow<RoomChatBroadcastEvent> get() = emptyFlow()
    val chatReceiptEvents: Flow<RoomReceiptBroadcastEvent> get() = emptyFlow()
    /** Shared PDF metadata/page-state invalidations from the active room. */
    val sharedDocumentEvents: Flow<Unit> get() = emptyFlow()
    suspend fun attach(roomId: String)
    suspend fun detach()
    /** Catch up after the host returns to the foreground without disrupting a healthy socket. */
    fun onAppForeground() = Unit
    /** Best-effort ephemeral typing event on the active room's private Realtime channel. */
    suspend fun broadcastTyping(isTyping: Boolean) = Unit
    /** Best-effort ephemeral chat invalidation; Postgres Changes and REST remain fallbacks. */
    fun broadcastChatInvalidation(messageId: String): Boolean = false
    /** Append a privacy-safe event to the existing synchronization log. */
    fun recordDiagnostic(
        event: String,
        detail: String = "",
        publishLatencyMs: Long? = null,
        snapshotLatencyMs: Long? = null,
        applyLatencyMs: Long? = null,
        driftMs: Long? = null,
        commandAgeMs: Long? = null
    ) = Unit
}
