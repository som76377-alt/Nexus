package com.nexus.music.rooms

import com.nexus.music.rooms.domain.RoomReceiptInvalidation
import org.json.JSONObject

internal sealed interface RoomChatBroadcastParseResult {
    data object Ignore : RoomChatBroadcastParseResult
    data object InvalidateOnly : RoomChatBroadcastParseResult
    data class Message(val message: RoomMessage) : RoomChatBroadcastParseResult
}

internal sealed interface RoomReceiptBroadcastParseResult {
    data object Ignore : RoomReceiptBroadcastParseResult
    data object Invalid : RoomReceiptBroadcastParseResult
    data class Valid(val receipt: RoomReceiptInvalidation) : RoomReceiptBroadcastParseResult
}

/** Validates room-scoped invalidation payloads without treating them as cursor authority. */
internal object RoomBroadcastPayloadParser {
    fun parseChat(payload: JSONObject?, expectedRoomId: String): RoomChatBroadcastParseResult {
        if (payload == null) return RoomChatBroadcastParseResult.InvalidateOnly
        val payloadRoomId = payload.optString("room_id").clean()
            ?: return RoomChatBroadcastParseResult.InvalidateOnly
        if (payloadRoomId != expectedRoomId) return RoomChatBroadcastParseResult.Ignore
        val id = payload.optString("id").clean()
            ?: return RoomChatBroadcastParseResult.InvalidateOnly
        val senderId = payload.optString("sender_id").clean()
            ?: return RoomChatBroadcastParseResult.InvalidateOnly
        val body = payload.optString("body").clean()
            ?: return RoomChatBroadcastParseResult.InvalidateOnly
        val createdAt = payload.optString("created_at").clean()
            ?: return RoomChatBroadcastParseResult.InvalidateOnly
        if (RoomTimestampParser.parse(createdAt) == null) {
            return RoomChatBroadcastParseResult.InvalidateOnly
        }
        return RoomChatBroadcastParseResult.Message(
            RoomMessage(id = id, senderId = senderId, body = body, createdAt = createdAt)
        )
    }

    fun parseReceipt(payload: JSONObject?, expectedRoomId: String): RoomReceiptBroadcastParseResult {
        if (payload == null) return RoomReceiptBroadcastParseResult.Invalid
        val payloadRoomId = payload.optString("room_id").clean()
            ?: return RoomReceiptBroadcastParseResult.Invalid
        if (payloadRoomId != expectedRoomId) return RoomReceiptBroadcastParseResult.Ignore
        val userId = payload.optString("user_id").clean()
            ?: return RoomReceiptBroadcastParseResult.Invalid
        val lastReadAt = payload.optString("last_read_at").clean()
            ?: return RoomReceiptBroadcastParseResult.Invalid
        if (RoomTimestampParser.parse(lastReadAt) == null) {
            return RoomReceiptBroadcastParseResult.Invalid
        }
        return RoomReceiptBroadcastParseResult.Valid(
            RoomReceiptInvalidation(userId = userId, lastReadAt = lastReadAt)
        )
    }

    private fun String.clean(): String? = takeIf { it.isNotBlank() && it != "null" }
}
