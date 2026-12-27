package com.nexus.music.rooms

import com.nexus.music.rooms.chat.ChatMessageReducer
import com.nexus.music.rooms.chat.ChatDeliveryState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomBroadcastPayloadTest {
    private fun chatPayload(
        roomId: String = "room-a",
        body: String? = "hello"
    ) = JSONObject()
        .put("room_id", roomId)
        .put("message_id", "message-1")
        .put("id", "message-1")
        .put("sender_id", "peer")
        .put("body", body)
        .put("created_at", "2026-12-24T08:00:00.000Z")

    @Test
    fun payloadMessageIsShownOnceWhenIncrementalFetchReturnsItLater() {
        val payloadMessage = (RoomBroadcastPayloadParser.parseChat(chatPayload(), "room-a")
            as RoomChatBroadcastParseResult.Message).message
        val afterBroadcast = ChatMessageReducer.reconcile(
            emptyList(),
            listOf(payloadMessage),
            localUserId = "me",
            peerReadAtMillis = 0L
        )
        val afterIncrementalFetch = ChatMessageReducer.reconcile(
            afterBroadcast,
            listOf(payloadMessage),
            localUserId = "me",
            peerReadAtMillis = 0L
        )

        assertEquals(1, afterIncrementalFetch.size)
        assertEquals("message-1", afterIncrementalFetch.single().message.id)
        assertEquals(ChatDeliveryState.RECEIVED, afterIncrementalFetch.single().delivery)
    }

    @Test
    fun payloadForAnotherRoomIsIgnored() {
        val parsed = RoomBroadcastPayloadParser.parseChat(chatPayload(roomId = "room-b"), "room-a")
        assertTrue(parsed is RoomChatBroadcastParseResult.Ignore)
    }

    @Test
    fun clientWebSocketChatInvalidationTriggersAuthoritativeFetch() {
        val parsed = RoomBroadcastPayloadParser.parseChat(
            JSONObject()
                .put("room_id", "room-a")
                .put("message_id", "message-2"),
            "room-a"
        )
        assertTrue(parsed is RoomChatBroadcastParseResult.InvalidateOnly)
    }

    @Test
    fun missingBodyFallsBackToInvalidationOnly() {
        val parsed = RoomBroadcastPayloadParser.parseChat(chatPayload(body = null), "room-a")
        assertTrue(parsed is RoomChatBroadcastParseResult.InvalidateOnly)
    }

    @Test
    fun validReceiptUsesTimestampMonotonicallyAndInvalidReceiptCanFallback() {
        val receipt = RoomBroadcastPayloadParser.parseReceipt(
            JSONObject()
                .put("room_id", "room-a")
                .put("user_id", "peer")
                .put("last_read_at", "2026-12-24T08:00:02.000Z"),
            "room-a"
        ) as RoomReceiptBroadcastParseResult.Valid
        val newer = RoomTimestampParser.parse(receipt.receipt.lastReadAt)!!
        val prior = newer + 1_000L
        assertEquals(prior, com.nexus.music.rooms.chat.ChatMessageReducer.monotonicPeerReadAt(prior, newer))
        assertEquals(newer + 2_000L, com.nexus.music.rooms.chat.ChatMessageReducer.monotonicPeerReadAt(prior, newer + 2_000L))

        val invalid = RoomBroadcastPayloadParser.parseReceipt(
            JSONObject().put("room_id", "room-a").put("user_id", "peer"),
            "room-a"
        )
        assertTrue(invalid is RoomReceiptBroadcastParseResult.Invalid)
    }

    @Test
    fun receiptPayloadForAnotherRoomIsIgnored() {
        val parsed = RoomBroadcastPayloadParser.parseReceipt(
            JSONObject()
                .put("room_id", "room-b")
                .put("user_id", "peer")
                .put("last_read_at", "2026-12-24T08:00:02.000Z"),
            "room-a"
        )
        assertTrue(parsed is RoomReceiptBroadcastParseResult.Ignore)
    }
}
