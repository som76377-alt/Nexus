package com.nexus.music.rooms.domain

import com.nexus.music.catalog.StreamProvider
import kotlinx.coroutines.flow.Flow

/**
 * Backend boundary for room playback.
 *
 * Realtime may carry an authoritative row snapshot or a scheduled-start signal.
 * Callers still validate room identity and monotonically increasing revisions.
 */
interface RoomRepository {
    suspend fun currentUserId(): String
    suspend fun fetchPlaybackSnapshot(roomId: String): RoomPlaybackSnapshot?
    suspend fun publishPlayback(command: RoomCommand): RoomPublishResult
    suspend fun markPlaybackReady(
        roomId: String,
        revision: Long,
        sourceId: String
    ): RoomPlaybackReadyResult
    fun observeRealtimeSignals(roomId: String): Flow<RoomRealtimeSignal>
    /** Force the active private socket to reconnect after a default-network transition. */
    fun forceRealtimeReconnect(roomId: String): Boolean = false
    /** Best-effort ephemeral chat notification over the active private WebSocket. */
    fun broadcastChatInvalidation(roomId: String, messageId: String): Boolean = false
    suspend fun touchRoom(roomId: String): Boolean
    /** Best-effort private Realtime typing event; durable RPC remains the fallback. */
    suspend fun broadcastTyping(roomId: String, isTyping: Boolean) = Unit
}

/**
 * Narrow playback boundary consumed by the room engine.
 *
 * The implementation is backed by the one ExoPlayer owned by PlaybackService.
 * It must never create a second player for room playback.
 */
interface RoomPlayerPort {
    val userIntents: Flow<RoomPlayerIntent>

    /** Read a fresh player position/state; it is not a clock. */
    fun snapshot(): LocalPlaybackSnapshot

    /** Resolve externally, then replace the item in the one local player. */
    suspend fun prepareCanonicalSource(
        canonicalSourceUrl: String,
        streamUrl: String,
        title: String,
        artist: String?,
        mimeType: String?
    )

    /** Local-only request metadata; the default preserves existing test/player adapters. */
    suspend fun prepareCanonicalSource(
        canonicalSourceUrl: String,
        streamUrl: String,
        title: String,
        artist: String?,
        mimeType: String?,
        requestHeaders: Map<String, String>,
        provider: StreamProvider = StreamProvider.NEWPIPE
    ) = prepareCanonicalSource(canonicalSourceUrl, streamUrl, title, artist, mimeType)

    /** These methods apply remote state directly and must not emit local user intent. */
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun setPlaybackSpeed(speed: Float)
    fun resetPlaybackSpeed()
}

/** Clock boundary so sync math can use elapsed time and deterministic tests. */
interface RoomClock {
    fun elapsedRealtimeMs(): Long
    fun estimatedServerTimeMs(): Long
    fun estimatedRoundTripTimeMs(): Long
    /** False means callers must not use this clock to schedule synchronized playback. */
    fun isCalibrated(): Boolean = true
    suspend fun calibrate()
}
