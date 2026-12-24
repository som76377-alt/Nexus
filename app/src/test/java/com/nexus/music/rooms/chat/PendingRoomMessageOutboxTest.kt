package com.nexus.music.rooms.chat

import com.nexus.music.rooms.RoomApiException
import com.nexus.music.rooms.RoomMessage
import com.nexus.music.rooms.RoomTransportException
import java.io.IOException
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingRoomMessageOutboxTest {
    private class MemoryStorage : PendingRoomMessageStorage {
        val rooms = mutableMapOf<String, List<PendingRoomMessage>>()
        override fun read(roomId: String) = rooms[roomId].orEmpty()
        override fun write(roomId: String, messages: List<PendingRoomMessage>): Boolean {
            rooms[roomId] = messages.toList()
            return true
        }
        override fun clear(roomId: String) { rooms.remove(roomId) }
    }

    private fun item(id: String, room: String = "r", created: Long = 1_000L) =
        PendingRoomMessage(id, room, "sender", "body-$id", "created-$id", created)

    @Test
    fun transientFailureRetriesSameClientIdThenSucceedsOnce() = runTest {
        val outbox = PendingRoomMessageOutbox(MemoryStorage())
        assertTrue(outbox.enqueue(item("same-id"), 1_000L))
        val sentIds = mutableListOf<String>()
        var failures = 1
        var successes = 0
        val runner = PendingRoomMessageQueueRunner(
            "r", outbox, { 1_000L },
            send = { pending ->
                sentIds += pending.id
                if (failures-- > 0) throw RoomTransportException("network unavailable")
                RoomMessage(pending.id, pending.senderId, pending.body, pending.createdAt)
            },
            onSent = { _, _ -> successes++ },
            onFailed = { _, _ -> },
            storageDispatcher = StandardTestDispatcher(testScheduler)
        )
        val job = runner.start(this)
        runCurrent()
        assertEquals(1, outbox.peek("r", 1_000L)?.attemptCount)
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(listOf("same-id", "same-id"), sentIds)
        assertEquals(1, successes)
        assertEquals(null, outbox.peek("r", 1_000L))
        job.cancel()
    }

    @Test
    fun permanentFourHundredErrorFailsWithoutRetry() = runTest {
        val outbox = PendingRoomMessageOutbox(MemoryStorage())
        outbox.enqueue(item("permanent"), 1_000L)
        var attempts = 0
        var failed = 0
        val runner = PendingRoomMessageQueueRunner(
            "r", outbox, { 1_000L },
            send = { attempts++; throw RoomApiException(403, "forbidden") },
            onSent = { _, _ -> },
            onFailed = { _, _ -> failed++ },
            storageDispatcher = StandardTestDispatcher(testScheduler)
        )
        val job = runner.start(this)
        runCurrent()
        assertEquals(1, attempts)
        assertEquals(1, failed)
        assertEquals(null, outbox.peek("r", 1_000L))
        job.cancel()
    }

    @Test
    fun queueRestoresFromSharedStorageAfterRunnerRecreation() {
        val storage = MemoryStorage()
        val firstProcess = PendingRoomMessageOutbox(storage)
        assertTrue(firstProcess.enqueue(item("restored"), 1_000L))
        val nextProcess = PendingRoomMessageOutbox(storage)
        assertEquals("restored", nextProcess.restore("r", 2_000L).single().id)
    }

    @Test
    fun queuePreservesInsertionOrder() {
        val outbox = PendingRoomMessageOutbox(MemoryStorage())
        outbox.enqueue(item("first", created = 2_000L), 2_000L)
        outbox.enqueue(item("second", created = 1_000L), 2_000L)
        assertEquals(listOf("first", "second"), outbox.restore("r", 2_000L).map { it.id })
    }

    @Test
    fun confirmedServerRowsCanRemoveSeveralPendingIdsTogether() {
        val outbox = PendingRoomMessageOutbox(MemoryStorage())
        outbox.enqueue(item("one"), 1_000L)
        outbox.enqueue(item("two"), 1_000L)
        outbox.enqueue(item("three"), 1_000L)
        outbox.removeAll("r", setOf("one", "three"))
        assertEquals(listOf("two"), outbox.restore("r", 1_000L).map { it.id })
    }

    @Test
    fun messagesOlderThanTwentyFourHoursExpire() {
        val outbox = PendingRoomMessageOutbox(MemoryStorage())
        outbox.enqueue(item("old", created = 1_000L), 1_000L)
        assertTrue(outbox.restore("r", 1_000L + PendingRoomMessageOutbox.MAX_AGE_MS + 1L).isEmpty())
    }

    @Test
    fun queueIsCappedAtFifty() {
        val outbox = PendingRoomMessageOutbox(MemoryStorage())
        repeat(50) { index ->
            assertTrue(outbox.enqueue(item("m$index"), 1_000L))
        }
        assertFalse(outbox.enqueue(item("overflow"), 1_000L))
        assertEquals(50, outbox.restore("r", 1_000L).size)
    }

    @Test
    fun leavingRoomCancelsPendingRetryDelay() = runTest {
        val outbox = PendingRoomMessageOutbox(MemoryStorage())
        outbox.enqueue(item("cancel"), 1_000L)
        var attempts = 0
        val runner = PendingRoomMessageQueueRunner(
            "r", outbox, { 1_000L },
            send = { attempts++; throw RoomTransportException("offline") },
            onSent = { _, _ -> },
            onFailed = { _, _ -> },
            storageDispatcher = StandardTestDispatcher(testScheduler)
        )
        val job = runner.start(this)
        runCurrent()
        assertEquals(1, attempts)
        job.cancel()
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(1, attempts)
    }

    @Test
    fun wakeInterruptsRetryDelayAndRetriesWithoutWaitingForBackoff() = runTest {
        val outbox = PendingRoomMessageOutbox(MemoryStorage())
        outbox.enqueue(item("wake"), 1_000L)
        var attempts = 0
        val runner = PendingRoomMessageQueueRunner(
            "r", outbox, { 1_000L },
            send = { attempts++; throw RoomTransportException("temporary transport") },
            onSent = { _, _ -> },
            onFailed = { _, _ -> },
            storageDispatcher = StandardTestDispatcher(testScheduler)
        )
        val job = runner.start(this)
        runCurrent()
        assertEquals(1, attempts)
        advanceTimeBy(250L)
        runner.wake()
        runCurrent()
        assertEquals("wake must bypass the remaining retry delay", 2, attempts)
        job.cancel()
    }

    @Test
    fun onlyTypedTransportFailuresAreRetriedWithoutHttpStatus() {
        assertFalse(PendingRoomMessageOutbox.isTransientFailure(IOException("temporary transport")))
        assertTrue(PendingRoomMessageOutbox.isTransientFailure(RoomTransportException("offline")))
    }

    @Test
    fun retryScheduleCapsAtFifteenSeconds() {
        assertEquals(1_000L, PendingRoomMessageOutbox.retryDelayMs(1))
        assertEquals(2_000L, PendingRoomMessageOutbox.retryDelayMs(2))
        assertEquals(4_000L, PendingRoomMessageOutbox.retryDelayMs(3))
        assertEquals(8_000L, PendingRoomMessageOutbox.retryDelayMs(4))
        assertEquals(15_000L, PendingRoomMessageOutbox.retryDelayMs(5))
        assertEquals(15_000L, PendingRoomMessageOutbox.retryDelayMs(12))
    }

    @Test
    fun authAndPermissionErrorsArePermanentButRateLimitsRetry() {
        assertFalse(PendingRoomMessageOutbox.isTransientFailure(RoomApiException(403, "forbidden")))
        assertFalse(PendingRoomMessageOutbox.isTransientFailure(RoomApiException(400, "bad request")))
        assertTrue(PendingRoomMessageOutbox.isTransientFailure(RoomApiException(408, "timeout")))
        assertTrue(PendingRoomMessageOutbox.isTransientFailure(RoomApiException(429, "limited")))
        assertTrue(PendingRoomMessageOutbox.isTransientFailure(RoomApiException(503, "unavailable")))
    }
}
