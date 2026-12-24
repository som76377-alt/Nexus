package com.nexus.music.rooms.chat

import com.nexus.music.rooms.RoomMessage
import com.nexus.music.rooms.RoomTimestampParser

enum class ChatDeliveryState { SENDING, SENT, SEEN, FAILED, RECEIVED }

data class ChatMessageState(
    val message: RoomMessage,
    val delivery: ChatDeliveryState,
    val pendingOrder: Long = 0L
) {
    val isPending: Boolean
        get() = delivery == ChatDeliveryState.SENDING || delivery == ChatDeliveryState.FAILED
}

object ChatMessageReducer {
    fun monotonicPeerReadAt(currentMillis: Long, incomingMillis: Long): Long =
        maxOf(currentMillis, incomingMillis)

    fun shouldFetchAnotherPage(
        pageSize: Int,
        limit: Int = 50,
        pagesFetched: Int,
        maxPages: Int = 10
    ): Boolean = pageSize >= limit && pagesFetched < maxPages

    fun shouldLoadOlderForViewport(hasMoreHistory: Boolean, isScrollable: Boolean): Boolean =
        hasMoreHistory && !isScrollable

    fun insertOptimistic(
        current: List<ChatMessageState>,
        message: RoomMessage,
        tapOrder: Long
    ): List<ChatMessageState> = ordered(
        current.filterNot { it.message.id == message.id } +
            ChatMessageState(message, ChatDeliveryState.SENDING, tapOrder)
    )

    fun markSending(current: List<ChatMessageState>, id: String): List<ChatMessageState> =
        ordered(current.map { if (it.message.id == id) it.copy(delivery = ChatDeliveryState.SENDING) else it })

    fun markFailed(current: List<ChatMessageState>, id: String): List<ChatMessageState> =
        ordered(
            current.map {
                if (it.message.id == id && it.delivery == ChatDeliveryState.SENDING) {
                    it.copy(delivery = ChatDeliveryState.FAILED)
                } else {
                    it
                }
            }
        )

    fun markSent(
        current: List<ChatMessageState>,
        confirmed: RoomMessage,
        localUserId: String?,
        peerReadAtMillis: Long
    ): List<ChatMessageState> {
        val previous = current.firstOrNull { it.message.id == confirmed.id }
        return ordered(
            current.filterNot { it.message.id == confirmed.id } + ChatMessageState(
                confirmed,
                deliveryFor(confirmed, localUserId, peerReadAtMillis),
                previous?.pendingOrder ?: 0L
            )
        )
    }

    fun reconcile(
        current: List<ChatMessageState>,
        incoming: List<RoomMessage>,
        localUserId: String?,
        peerReadAtMillis: Long
    ): List<ChatMessageState> {
        val merged = LinkedHashMap<String, ChatMessageState>()
        current.forEach { merged[it.message.id] = it }
        incoming.forEach { message ->
            val previous = merged[message.id]
            merged[message.id] = ChatMessageState(
                message = message,
                delivery = deliveryFor(message, localUserId, peerReadAtMillis),
                pendingOrder = previous?.pendingOrder ?: 0L
            )
        }
        return ordered(merged.values.toList())
    }

    fun updatePeerReadAt(
        current: List<ChatMessageState>,
        localUserId: String?,
        peerReadAtMillis: Long
    ): List<ChatMessageState> = current.map { state ->
        if (state.message.senderId != localUserId || state.isPending) state
        else state.copy(delivery = deliveryFor(state.message, localUserId, peerReadAtMillis))
    }

    fun shouldMarkSeen(
        pageVisible: Boolean,
        activityStarted: Boolean,
        listLaidOut: Boolean,
        itemCount: Int,
        lastItemVisible: Boolean
    ): Boolean = pageVisible && activityStarted && listLaidOut &&
        itemCount > 0 && lastItemVisible

    private fun deliveryFor(
        message: RoomMessage,
        localUserId: String?,
        peerReadAtMillis: Long
    ): ChatDeliveryState {
        if (message.senderId != localUserId) return ChatDeliveryState.RECEIVED
        val createdAt = RoomTimestampParser.parse(message.createdAt) ?: return ChatDeliveryState.SENT
        return if (peerReadAtMillis > 0L && peerReadAtMillis >= createdAt) {
            ChatDeliveryState.SEEN
        } else {
            ChatDeliveryState.SENT
        }
    }

    private fun ordered(states: List<ChatMessageState>): List<ChatMessageState> =
        states.sortedWith(
            compareBy<ChatMessageState> { if (it.isPending) 1 else 0 }
                .thenBy {
                    if (it.isPending) it.pendingOrder.toString().padStart(20, '0')
                    else it.message.createdAt
                }
                .thenBy { it.message.id }
        )
}

class ReceiptCoalescer {
    private var inFlight = false
    private var trailing = false

    fun request(): Boolean {
        if (!inFlight) {
            inFlight = true
            return true
        }
        trailing = true
        return false
    }

    fun complete(): Boolean {
        if (trailing) {
            trailing = false
            return true
        }
        inFlight = false
        return false
    }

    fun reset() {
        inFlight = false
        trailing = false
    }
}


/** Bounded automatic retries for older history; a fourth failure waits for an explicit tap. */
internal class HistoryLoadRetryPolicy {
    private val backoffMs = longArrayOf(2_000L, 5_000L, 10_000L)
    private var failures = 0

    fun failed(): Long? {
        failures += 1
        return backoffMs.getOrNull(failures - 1)
    }

    fun succeeded() {
        failures = 0
    }

    fun manualRetry() {
        failures = 0
    }

    fun shouldOfferRetry(): Boolean = failures > 0
}
