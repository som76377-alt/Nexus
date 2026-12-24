package com.nexus.music.rooms.chat

import com.nexus.music.rooms.RoomMessage
import com.nexus.music.rooms.RoomTimestampParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatMessageStateTest {
    private fun message(
        id: String,
        sender: String = "me",
        createdAt: String = "2026-12-18T10:00:00.000Z"
    ) = RoomMessage(id, sender, id, createdAt)

    @Test
    fun serverRowReconcilesOptimisticBubbleByClientId() {
        val optimistic = ChatMessageReducer.insertOptimistic(emptyList(), message("a"), 1L)
        val server = message("a", createdAt = "2026-12-18T10:00:01.000Z")
        val merged = ChatMessageReducer.reconcile(optimistic, listOf(server), "me", 0L)

        assertEquals(1, merged.size)
        assertEquals(server, merged.single().message)
        assertEquals(ChatDeliveryState.SENT, merged.single().delivery)
    }

    @Test
    fun latePostTimeoutDoesNotReplaceARealtimeConfirmedMessageWithFailedState() {
        val pending = ChatMessageReducer.insertOptimistic(emptyList(), message("late-ack"), 1L)
        val confirmedByRealtime = ChatMessageReducer.reconcile(
            pending,
            listOf(message("late-ack")),
            "me",
            0L
        )
        val afterLateTimeout = ChatMessageReducer.markFailed(confirmedByRealtime, "late-ack")

        assertEquals(ChatDeliveryState.SENT, afterLateTimeout.single().delivery)
    }

    @Test
    fun duplicateRowsAreDeduplicatedAndAConfirmedFailedMessageBecomesSent() {
        val pending = ChatMessageReducer.insertOptimistic(emptyList(), message("same"), 4L)
        val failed = ChatMessageReducer.markFailed(pending, "same")
        val merged = ChatMessageReducer.reconcile(
            failed,
            listOf(message("same"), message("same")),
            "me",
            0L
        )

        assertEquals(1, merged.size)
        assertEquals(ChatDeliveryState.SENT, merged.single().delivery)
    }

    @Test
    fun retryReusesTheMessageIdAndRetainsTapOrder() {
        val pending = ChatMessageReducer.insertOptimistic(emptyList(), message("a"), 1L)
        val failed = ChatMessageReducer.markFailed(pending, "a")
        val retry = ChatMessageReducer.markSending(failed, "a")

        assertEquals("a", retry.single().message.id)
        assertEquals(1L, retry.single().pendingOrder)
        assertEquals(ChatDeliveryState.SENDING, retry.single().delivery)
    }

    @Test
    fun pendingMessagesStayAtBottomInTapOrder() {
        val existing = listOf(
            ChatMessageState(message("newer", createdAt = "2026-12-18T10:00:02.000Z"), ChatDeliveryState.SENT),
            ChatMessageState(message("older", createdAt = "2026-12-18T10:00:01.000Z"), ChatDeliveryState.SENT)
        )
        val ordered = ChatMessageReducer.insertOptimistic(
            ChatMessageReducer.insertOptimistic(existing, message("pending-2"), 2L),
            message("pending-1"),
            1L
        )
        assertEquals(listOf("older", "newer", "pending-1", "pending-2"), ordered.map { it.message.id })
    }

    @Test
    fun incrementalMergeDeduplicatesAndIncludesOnlyOneCopyPerId() {
        val first = listOf(ChatMessageState(message("a"), ChatDeliveryState.SENT))
        val merged = ChatMessageReducer.reconcile(
            first,
            listOf(message("a"), message("b", sender = "peer")),
            "me",
            0L
        )

        assertEquals(listOf("a", "b"), merged.map { it.message.id })
        assertEquals(ChatDeliveryState.RECEIVED, merged.last().delivery)
    }

    @Test
    fun peerReadAtChangesOnlyTheAffectedOutgoingTicks() {
        val sent = listOf(
            ChatMessageState(message("mine"), ChatDeliveryState.SENT),
            ChatMessageState(message("peer", sender = "peer"), ChatDeliveryState.RECEIVED),
            ChatMessageState(message("pending"), ChatDeliveryState.SENDING)
        )
        val readAt = RoomTimestampParser.parse("2026-12-18T10:00:01.000Z")!!
        val updated = ChatMessageReducer.updatePeerReadAt(sent, "me", readAt)

        assertEquals(ChatDeliveryState.SEEN, updated[0].delivery)
        assertEquals(ChatDeliveryState.RECEIVED, updated[1].delivery)
        assertEquals(ChatDeliveryState.SENDING, updated[2].delivery)
    }

    @Test
    fun peerReadTimestampMustBeAtOrAfterTheMessage() {
        val sent = ChatMessageState(message("a"), ChatDeliveryState.SENT)
        assertEquals(
            ChatDeliveryState.SENT,
            ChatMessageReducer.updatePeerReadAt(listOf(sent), "me", 1L).single().delivery
        )
        val readAt = RoomTimestampParser.parse("2026-12-18T10:00:00.000Z")!!
        assertEquals(
            ChatDeliveryState.SEEN,
            ChatMessageReducer.updatePeerReadAt(listOf(sent), "me", readAt).single().delivery
        )
    }

    @Test
    fun receiptBurstAllowsOneInFlightAndExactlyOneTrailingRequest() {
        val coalescer = ReceiptCoalescer()
        assertTrue(coalescer.request())
        repeat(30) { assertFalse(coalescer.request()) }
        assertTrue(coalescer.complete())
        assertFalse(coalescer.complete())
    }

    @Test
    fun seenStateRequiresVisibleLaidOutChatAndVisibleLastItem() {
        assertFalse(ChatMessageReducer.shouldMarkSeen(true, true, false, 4, true))
        assertFalse(ChatMessageReducer.shouldMarkSeen(false, true, true, 4, true))
        assertFalse(ChatMessageReducer.shouldMarkSeen(true, true, true, 0, true))
        assertFalse(ChatMessageReducer.shouldMarkSeen(true, true, true, 4, false))
        assertTrue(ChatMessageReducer.shouldMarkSeen(true, true, true, 4, true))
    }
}
