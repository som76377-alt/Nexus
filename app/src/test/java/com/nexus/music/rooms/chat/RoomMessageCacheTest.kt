package com.nexus.music.rooms.chat

import com.nexus.music.rooms.ROOM_PING_MESSAGE_BODY
import com.nexus.music.rooms.RoomMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomMessageCacheTest {
    private class MemoryStorage : RoomMessageCacheStorage {
        val rows = mutableMapOf<String, List<RoomMessage>>()
        var failReads = false
        var failWrites = false
        override fun read(roomId: String): List<RoomMessage> {
            if (failReads) error("corrupt cache")
            return rows[roomId].orEmpty()
        }
        override fun write(roomId: String, messages: List<RoomMessage>): Boolean {
            if (failWrites) return false
            rows[roomId] = messages.toList()
            return true
        }
        override fun clear(roomId: String) { rows.remove(roomId) }
    }

    private fun message(id: String, createdAt: String = "2026-12-24T00:00:00Z") =
        RoomMessage(id, "sender-$id", "body-$id", createdAt)

    @Test
    fun coldOpenRestoresCachedRowsImmediately() {
        val storage = MemoryStorage()
        val cache = RoomMessageCache(storage)
        cache.save("room", listOf(message("one"), message("two")))
        assertEquals(listOf("one", "two"), cache.restore("room").map { it.id })
    }

    @Test
    fun serverReconciliationKeepsEveryServerRowAndDeduplicatesIds() {
        val cache = RoomMessageCache(MemoryStorage())
        cache.save("room", listOf(message("shared"), message("cached-only")))
        val cached = ChatMessageReducer.reconcile(
            emptyList(), cache.restore("room"), localUserId = null, peerReadAtMillis = 0L
        )
        val serverRows = listOf(message("shared"), message("server-only"))
        val reconciled = ChatMessageReducer.reconcile(
            cached, serverRows, localUserId = null, peerReadAtMillis = 0L
        )
        val ids = reconciled.map { it.message.id }
        assertTrue(ids.contains("shared"))
        assertTrue(ids.contains("server-only"))
        assertEquals(1, ids.count { it == "shared" })
    }

    @Test
    fun corruptCacheIsIgnoredWithoutBreakingChat() {
        val storage = MemoryStorage().apply { failReads = true }
        val cache = RoomMessageCache(storage)
        assertTrue(cache.restore("room").isEmpty())
        assertTrue(cache.save("room", listOf(message("one"))))
    }

    @Test
    fun hiddenPingRowsAreNeverCachedOrRestored() {
        val cache = RoomMessageCache(MemoryStorage())
        cache.save(
            "room",
            listOf(message("visible"), RoomMessage("ping", "sender", ROOM_PING_MESSAGE_BODY, "2026-12-24T00:00:01Z"))
        )
        assertEquals(listOf("visible"), cache.restore("room").map { it.id })
    }

    @Test
    fun cacheRetainsOnlyNewestTwoHundredUniqueMessages() {
        val cache = RoomMessageCache(MemoryStorage())
        val rows = (0 until 250).map { index ->
            val minute = (index / 60).toString().padStart(2, '0')
            val second = (index % 60).toString().padStart(2, '0')
            message("m$index", "2026-12-24T00:$minute:${second}Z")
        }
        assertTrue(cache.save("room", rows))
        val restored = cache.restore("room")
        assertEquals(200, restored.size)
        assertEquals("m50", restored.first().id)
        assertEquals("m249", restored.last().id)
    }

    @Test
    fun cacheWriteFailureIsReportedWithoutThrowing() {
        val storage = MemoryStorage().apply { failWrites = true }
        val cache = RoomMessageCache(storage)
        assertFalse(cache.save("room", listOf(message("one"))))
        assertTrue(cache.restore("room").isEmpty())
    }

    @Test
    fun cacheCanBeClearedWhenLeavingRoom() {
        val storage = MemoryStorage()
        val cache = RoomMessageCache(storage)
        cache.save("room", listOf(message("one")))
        cache.clear("room")
        assertTrue(cache.restore("room").isEmpty())
    }
}
