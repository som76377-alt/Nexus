package com.nexus.music.rooms

import com.nexus.music.BuildConfig
import com.nexus.music.rooms.domain.RoomActionType
import com.nexus.music.rooms.domain.RoomReceiptInvalidation
import com.nexus.music.rooms.domain.RoomPlaybackSnapshot
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import android.os.SystemClock
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.UUID

/**
 * Authenticated Supabase Realtime private Broadcast subscription for one room.
 *
 * Playback broadcasts carry the authoritative row produced by a database trigger.
 * The receiver validates the room identity and revision before applying the snapshot.
 * Chat retains its Postgres Changes compatibility path; read receipts use the existing private
 * broadcast payload so valid receipt events do not trigger a redundant REST lookup.
 */
internal class RoomRealtimeClient(
    private val api: RoomsApi,
    private val roomId: String,
    private val scope: CoroutineScope,
    private val onPlaybackSignal: (RoomPlaybackSnapshot?) -> Unit,
    private val onChatSignal: (String, RoomMessage?, Long) -> Unit,
    private val onReceiptSignal: (RoomReceiptInvalidation?) -> Unit,
    private val onTypingSignal: (String, Boolean) -> Unit,
    private val onSharedDocumentSignal: () -> Unit,
    private val onStartScheduled: (Long, String, String) -> Unit,
    private val onConnectionChanged: (Boolean) -> Unit,
    private val onHeartbeatReply: (Long) -> Unit,
    private val onDiagnostic: (String, String) -> Unit
) {
    // Shared across room lifetimes. The Phoenix heartbeat loop below is the application
    // heartbeat; a second OkHttp ping interval adds traffic without adding room semantics.
    private val client = SHARED_CLIENT
    private val connectionState = AtomicBoolean(false)
    private val heartbeatReplies = HeartbeatReplyTracker()
    private val pendingChatBroadcastAcks = ConcurrentHashMap<String, Long>()
    private val reconnectNow = ReconnectNowSignal()

    private var job: Job? = null
    @Volatile private var activeSocket: WebSocket? = null
    @Volatile private var lastSuccessfulJoinElapsedMs: Long = 0L

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            var retryDelayMs = 1_000L
            while (currentCoroutineContext().isActive) {
                try {
                    val token = api.realtimeAccessToken()
                    runConnection(token)
                    retryDelayMs = 1_000L
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    setConnectionState(false)
                }
                if (currentCoroutineContext().isActive) {
                    val wasStable = lastSuccessfulJoinElapsedMs > 0L &&
                        android.os.SystemClock.elapsedRealtime() - lastSuccessfulJoinElapsedMs >= 30_000L
                    if (wasStable) {
                        retryDelayMs = 1_000L
                        lastSuccessfulJoinElapsedMs = 0L
                    }
                    onDiagnostic("realtime.reconnect_scheduled", "delay_ms=$retryDelayMs")
                    val interrupted = reconnectNow.awaitBackoff(retryDelayMs)
                    if (interrupted) {
                        retryDelayMs = 1_000L
                        onDiagnostic("realtime.reconnect_scheduled", "delay_ms=0 forced=network_change")
                    } else {
                        retryDelayMs = (retryDelayMs * 2L).coerceAtMost(20_000L)
                    }
                }
            }
        }
    }

    private suspend fun runConnection(accessToken: String) {
        val joined = CompletableDeferred<Boolean>()
        val ended = CompletableDeferred<Throwable>()
        val topic = "realtime:nexus-room-$roomId"
        val joinRef = "1"
        var heartbeatRef = 2
        val endpoint = BuildConfig.SUPABASE_URL.toHttpUrl().newBuilder()
            .scheme("wss")
            .addPathSegments("realtime/v1/websocket")
            .addQueryParameter("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            .addQueryParameter("vsn", "1.0.0")
            .build()

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                onDiagnostic("realtime.socket_opened", "http_code=${response.code}")
                val chatFilter = JSONObject()
                    .put("event", "INSERT")
                    .put("schema", "public")
                    .put("table", "room_messages")
                    .put("filter", "room_id=eq.$roomId")
                val receiptFilter = JSONObject()
                    .put("event", "*")
                    .put("schema", "public")
                    .put("table", "room_message_receipts")
                    .put("filter", "room_id=eq.$roomId")
                val playbackFilter = JSONObject()
                    .put("event", "*")
                    .put("schema", "public")
                    .put("table", "room_playback")
                    .put("filter", "room_id=eq.$roomId")
                val documentFilter = JSONObject()
                    .put("event", "*")
                    .put("schema", "public")
                    .put("table", "room_shared_documents")
                    .put("filter", "room_id=eq.$roomId")
                val config = JSONObject()
                    .put("broadcast", JSONObject().put("ack", true).put("self", false))
                    .put("presence", JSONObject().put("enabled", false))
                    // Postgres Changes are the durable database-change fallback. This
                    // remains independent of realtime.messages Broadcast partitions.
                    // Broadcast payloads are still consumed directly when available.
                    .put(
                        "postgres_changes",
                        JSONArray().put(chatFilter).put(receiptFilter).put(playbackFilter).put(documentFilter)
                    )
                    .put("private", true)
                val payload = JSONObject()
                    .put("config", config)
                    .put("access_token", accessToken)
                val message = JSONObject()
                    .put("topic", topic)
                    .put("event", "phx_join")
                    .put("payload", payload)
                    .put("ref", joinRef)
                    .put("join_ref", joinRef)
                if (!webSocket.send(message.toString())) {
                    ended.complete(IOException("Realtime join could not be sent."))
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { JSONObject(text) }.getOrNull()?.let { message ->
                    when (message.optString("event")) {
                        "phx_reply" -> {
                            val isJoinReply = message.optString("ref") == joinRef &&
                                (message.optString("join_ref").isBlank() ||
                                    message.optString("join_ref") == joinRef)
                            if (isJoinReply) {
                                val payload = message.optJSONObject("payload")
                                if (payload?.optString("status") == "ok") {
                                    joined.complete(true)
                                } else {
                                    val response = payload?.optJSONObject("response")
                                    val detail = response?.optString("reason")
                                        ?.takeIf { it.isNotBlank() && it != "null" }
                                        ?: response?.optString("error")
                                        ?.takeIf { it.isNotBlank() && it != "null" }
                                        ?: "unspecified"
                                    onDiagnostic(
                                        "realtime.join_rejected",
                                        "reason=${detail.take(160)}"
                                    )
                                    joined.complete(false)
                                    ended.complete(IOException(detail.ifBlank {
                                        "Realtime subscription was rejected."
                                    }))
                                }
                            } else {
                                val replyRef = message.optString("ref")
                                val chatSentAt = pendingChatBroadcastAcks.remove(replyRef)
                                if (chatSentAt != null) {
                                    val reply = message.optJSONObject("payload")
                                    val status = reply?.optString("status").orEmpty()
                                    val response = reply?.optJSONObject("response")
                                    val errorCode = response?.optString("error")
                                        ?.takeIf { it.isNotBlank() && it != "null" }
                                    val detail = errorCode ?: response?.toString()
                                        ?.take(120).orEmpty()
                                    val latencyMs = (android.os.SystemClock.elapsedRealtime() - chatSentAt)
                                        .coerceAtLeast(0L)
                                    onDiagnostic(
                                        "realtime.client_chat_broadcast_ack",
                                        "status=${status.ifBlank { "unknown" }} error=${errorCode ?: "none"} latency_ms=$latencyMs detail=$detail"
                                    )
                                } else {
                                    heartbeatReplies.acknowledge(
                                        replyRef,
                                        android.os.SystemClock.elapsedRealtime()
                                    )?.let { latencyMs ->
                                        Log.d(TAG, "heartbeat_reply ref=$replyRef latency_ms=$latencyMs")
                                        onDiagnostic("realtime.heartbeat_reply", "ref=$replyRef latency_ms=$latencyMs")
                                        onHeartbeatReply(android.os.SystemClock.elapsedRealtime())
                                    }
                                }
                            }
                        }
                        "postgres_changes" -> {
                            val payload = message.optJSONObject("payload")
                            val data = payload?.optJSONObject("data") ?: payload
                            val table = data?.optString("table").orEmpty()
                            val eventType = data?.optString("type").orEmpty()
                            onDiagnostic(
                                "realtime.postgres_change_received",
                                "table=$table event=$eventType"
                            )
                            when (table) {
                                "room_messages" -> onChatSignal(
                                    "postgres_changes_signal",
                                    null,
                                    SystemClock.elapsedRealtime()
                                )
                                "room_message_receipts" -> onReceiptSignal(null)
                                "room_playback" -> onPlaybackSignal(null)
                                "room_shared_documents" -> onSharedDocumentSignal()
                            }
                        }
                        "broadcast" -> {
                            val payload = message.optJSONObject("payload")
                            when (payload?.optString("event")) {
                                "playback_invalidated" -> {
                                    val row = payload.optJSONObject("payload")
                                    onPlaybackSignal(row?.let(::parsePlaybackSnapshot))
                                }
                                "chat_invalidated" -> {
                                    when (val parsed = RoomBroadcastPayloadParser.parseChat(
                                        payload.optJSONObject("payload"),
                                        roomId
                                    )) {
                                        RoomChatBroadcastParseResult.Ignore -> Unit
                                        RoomChatBroadcastParseResult.InvalidateOnly ->
                                            onChatSignal("broadcast_signal", null, SystemClock.elapsedRealtime())
                                        is RoomChatBroadcastParseResult.Message ->
                                            onChatSignal("broadcast_payload", parsed.message, SystemClock.elapsedRealtime())
                                    }
                                }
                                "chat_receipt_invalidated" -> {
                                    when (val parsed = RoomBroadcastPayloadParser.parseReceipt(
                                        payload.optJSONObject("payload"),
                                        roomId
                                    )) {
                                        RoomReceiptBroadcastParseResult.Ignore -> Unit
                                        RoomReceiptBroadcastParseResult.Invalid -> onReceiptSignal(null)
                                        is RoomReceiptBroadcastParseResult.Valid -> onReceiptSignal(parsed.receipt)
                                    }
                                }
                                "typing" -> {
                                    val data = payload.optJSONObject("payload")
                                    val typingUserId = data?.optString("user_id").orEmpty()
                                    if (typingUserId.isNotBlank()) {
                                        onTypingSignal(typingUserId, data?.optBoolean("is_typing", false) == true)
                                    }
                                }
                                "playback_start_scheduled" -> {
                                    val data = payload.optJSONObject("payload")
                                    val revision = data?.optLong("revision", -1L) ?: -1L
                                    val sourceId = data?.optString("source_id").orEmpty()
                                    val startAt = data?.optString("start_at").orEmpty()
                                    if (revision >= 0L &&
                                        sourceId.isNotBlank() &&
                                        startAt.isNotBlank()
                                    ) {
                                        onStartScheduled(revision, sourceId, startAt)
                                    }
                                }
                            }
                        }
                        "system" -> {
                            val payload = message.optJSONObject("payload")
                            if (payload?.optString("status") == "error") {
                                val detail = payload.optString("message")
                                    .ifBlank { "Realtime could not deliver a database change." }
                                onDiagnostic("realtime.system_error", "detail=${detail.take(160)}")
                                joined.complete(false)
                                ended.complete(IOException(detail))
                            }
                        }
                        "phx_error", "phx_close" -> {
                            val detail = message.optJSONObject("payload")?.toString()
                                ?.take(160).orEmpty()
                            onDiagnostic(
                                "realtime.channel_error",
                                "event=${message.optString("event")} detail=$detail"
                            )
                            joined.complete(false)
                            ended.complete(IOException("Realtime channel closed."))
                        }
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val responseCode = response?.code ?: -1
                val responseMessage = response?.message.orEmpty().take(80)
                val errorMessage = t.message.orEmpty().take(120)
                onDiagnostic(
                    "realtime.socket_failure",
                    "http_code=$responseCode response=$responseMessage error=${t.javaClass.simpleName}:$errorMessage"
                )
                joined.complete(false)
                ended.complete(t)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onDiagnostic("realtime.socket_closed", "code=$code reason=${reason.take(120)}")
                ended.complete(IOException("Realtime connection closed ($code)."))
            }
        }

        val request = Request.Builder().url(endpoint).build()
        val socket = client.newWebSocket(request, listener)
        activeSocket = socket
        try {
            val accepted = withTimeoutOrNull(12_000L) { joined.await() } == true
            if (!accepted) {
                val rejection = withTimeoutOrNull(250L) { ended.await() }
                throw rejection ?: IOException("Realtime subscription did not become ready.")
            }
            lastSuccessfulJoinElapsedMs = android.os.SystemClock.elapsedRealtime()
            setConnectionState(true)
            onDiagnostic("realtime.join_ok", "ref=$joinRef")

            // Heartbeat and token-refresh frames use sequential Phoenix refs; chat
            // invalidations use separately tracked UUID refs for asynchronous server ACKs.
            // Typing uses the membership-checked REST RPC.
            var nextTokenRefreshAt = android.os.SystemClock.elapsedRealtime() +
                TOKEN_REFRESH_INTERVAL_MS
            while (currentCoroutineContext().isActive) {
                val endError = withTimeoutOrNull(20_000L) { ended.await() }
                if (endError != null) throw endError
                val heartbeatRefValue = (heartbeatRef++).toString()
                val heartbeatSentAt = android.os.SystemClock.elapsedRealtime()
                heartbeatReplies.sent(heartbeatRefValue, heartbeatSentAt)
                val heartbeat = JSONObject()
                    .put("topic", "phoenix")
                    .put("event", "heartbeat")
                    .put("payload", JSONObject())
                    .put("ref", heartbeatRefValue)
                Log.d(TAG, "heartbeat_sent ref=$heartbeatRefValue")
                onDiagnostic("realtime.heartbeat_sent", "ref=$heartbeatRefValue")
                if (!socket.send(heartbeat.toString())) {
                    heartbeatReplies.clear()
                    throw IOException("Realtime heartbeat could not be sent.")
                }
                val heartbeatLatency = heartbeatReplies.awaitOrTimeout(
                    ref = heartbeatRefValue,
                    timeoutMs = HEARTBEAT_REPLY_DEADLINE_MS
                ) {
                    Log.w(TAG, "heartbeat_timeout ref=$heartbeatRefValue deadline_ms=$HEARTBEAT_REPLY_DEADLINE_MS; forcing reconnect")
                    onDiagnostic("realtime.watchdog_timeout", "ref=$heartbeatRefValue deadline_ms=$HEARTBEAT_REPLY_DEADLINE_MS")
                    setConnectionState(false)
                    socket.close(1011, "Heartbeat reply timeout")
                } ?: throw IOException("Realtime heartbeat reply timed out.")
                Log.d(TAG, "heartbeat_ack ref=$heartbeatRefValue latency_ms=$heartbeatLatency")
                onDiagnostic("realtime.heartbeat_ack", "ref=$heartbeatRefValue latency_ms=$heartbeatLatency")

                val now = android.os.SystemClock.elapsedRealtime()
                if (now >= nextTokenRefreshAt) {
                    // Supabase closes private channels when their JWT expires unless an
                    // access_token event updates the channel's authorization cache.
                    val refreshedToken = api.refreshRealtimeAccessToken()
                    val tokenUpdate = JSONObject()
                        .put("topic", topic)
                        .put("event", "access_token")
                        .put("payload", JSONObject().put("access_token", refreshedToken))
                        .put("ref", (heartbeatRef++).toString())
                        .put("join_ref", joinRef)
                    if (!socket.send(tokenUpdate.toString())) {
                        throw IOException("Realtime authentication token could not be refreshed.")
                    }
                    nextTokenRefreshAt = now + TOKEN_REFRESH_INTERVAL_MS
                }
            }
        } finally {
            heartbeatReplies.clear()
            setConnectionState(false)
            if (activeSocket === socket) activeSocket = null
            onDiagnostic("realtime.socket_close_requested", "code=1000 reason=Room screen closed")
            socket.close(1000, "Room screen closed")
        }
    }

    private fun parsePlaybackSnapshot(row: JSONObject): RoomPlaybackSnapshot? {
        val incomingRoomId = row.optString("room_id")
        if (incomingRoomId != roomId) return null
        val sourceId = row.optString("source_id")
        val sourceUrl = row.optString("source_url")
        val title = row.optString("title")
        val revision = row.optLong("revision", -1L)
        if (sourceId.isBlank() || sourceUrl.isBlank() || title.isBlank() || revision < 1L) return null
        val artistValue = row.optString("artist")
        val originValue = row.optString("origin_device_id")
        return runCatching {
            RoomPlaybackSnapshot(
                roomId = incomingRoomId,
                sourceId = sourceId,
                canonicalSourceUrl = sourceUrl,
                title = title,
                artist = artistValue.takeIf { it.isNotBlank() && it != "null" },
                isPlaying = row.optBoolean("is_playing", false),
                positionMs = row.optLong("position_ms", -1L),
                durationMs = row.optLong("duration_ms", -1L),
                revision = revision,
                updatedBy = row.optString("updated_by"),
                updatedAt = row.optString("updated_at"),
                actionId = row.optString("action_id"),
                actionType = RoomActionType.fromWireValue(row.optString("action_type")) ?: RoomActionType.STATE,
                originDeviceId = originValue.takeIf { it.isNotBlank() && it != "null" },
                commandAt = row.optString("command_at")
            )
        }.getOrNull()?.takeIf { it.positionMs >= 0L && it.durationMs >= 0L }
    }
    private fun setConnectionState(connected: Boolean) {
        if (connectionState.getAndSet(connected) != connected) {
            onConnectionChanged(connected)
        }
    }

    /**
     * Sends a tiny invalidation over the already-joined private WebSocket. This uses
     * Supabase's client Broadcast transport and does not insert into realtime.messages.
     * The message row remains authoritative in Postgres; receivers fetch it by cursor.
     */
    fun broadcastChatInvalidation(messageId: String): Boolean {
        if (messageId.isBlank() || !connectionState.get()) return false
        val socket = activeSocket ?: return false
        val payload = JSONObject()
            .put("type", "broadcast")
            .put("event", "chat_invalidated")
            .put(
                "payload",
                JSONObject()
                    .put("room_id", roomId)
                    .put("message_id", messageId)
            )
        val ref = "chat-${UUID.randomUUID()}"
        val sentAt = SystemClock.elapsedRealtime()
        val frame = JSONObject()
            .put("topic", "realtime:nexus-room-$roomId")
            .put("event", "broadcast")
            .put("payload", payload)
            .put("ref", ref)
            .put("join_ref", "1")
        pendingChatBroadcastAcks[ref] = sentAt
        val queued = socket.send(frame.toString())
        if (!queued) {
            pendingChatBroadcastAcks.remove(ref)
        } else {
            scope.launch {
                delay(CHAT_BROADCAST_ACK_TIMEOUT_MS)
                if (pendingChatBroadcastAcks.remove(ref) != null) {
                    onDiagnostic(
                        "realtime.client_chat_broadcast_ack_timeout",
                        "message_id=$messageId timeout_ms=$CHAT_BROADCAST_ACK_TIMEOUT_MS"
                    )
                }
            }
        }
        onDiagnostic(
            "realtime.client_chat_broadcast_queued",
            "message_id=$messageId socket_accepted=$queued"
        )
        return queued
    }

    fun forceReconnect(): Boolean {
        reconnectNow.request()
        setConnectionState(false)
        onDiagnostic("realtime.network_reconnect_requested", "forced=true")
        return activeSocket?.close(4001, "Default network changed") ?: false
    }

    fun close() {
        job?.cancel()
        job = null
        activeSocket?.close(1000, "Room screen closed")
        activeSocket = null
        setConnectionState(false)
    }

    private companion object {
        private const val TAG = "NexusRoomRealtime"
        private const val HEARTBEAT_REPLY_DEADLINE_MS = 10_000L
        private const val CHAT_BROADCAST_ACK_TIMEOUT_MS = 5_000L

        // Supabase JWTs default to a one-hour lifetime. Refresh with a 15-minute safety
        // margin, then repeat using the newly rotated refresh token.
        const val TOKEN_REFRESH_INTERVAL_MS = 45L * 60L * 1_000L
        val SHARED_CLIENT: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }
}


/** A conflated reconnect request interrupts one backoff and is cleared only on consumption. */
internal class ReconnectNowSignal {
    private val requested = AtomicBoolean(false)
    private val requests = Channel<Unit>(Channel.CONFLATED)

    fun request() {
        requested.set(true)
        requests.trySend(Unit)
    }

    suspend fun awaitBackoff(delayMs: Long): Boolean {
        val signalled = withTimeoutOrNull(delayMs) {
            requests.receive()
            true
        } ?: false
        return signalled && requested.getAndSet(false)
    }
}
