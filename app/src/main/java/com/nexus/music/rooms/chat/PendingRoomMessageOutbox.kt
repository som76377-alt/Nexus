package com.nexus.music.rooms.chat

import android.content.Context
import com.nexus.music.rooms.RoomApiException
import com.nexus.music.rooms.RoomMessage
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal data class PendingRoomMessage(
    val id: String,
    val roomId: String,
    val senderId: String,
    val body: String,
    val createdAt: String,
    val createdAtMillis: Long,
    val attemptCount: Int = 0
)

internal interface PendingRoomMessageStorage {
    fun read(roomId: String): List<PendingRoomMessage>
    fun write(roomId: String, messages: List<PendingRoomMessage>): Boolean
    fun clear(roomId: String)
}

internal class SharedPreferencesPendingRoomMessageStorage(context: Context) : PendingRoomMessageStorage {
    private val preferences = context.applicationContext
        .getSharedPreferences("nexus_room_chat_outbox", Context.MODE_PRIVATE)

    override fun read(roomId: String): List<PendingRoomMessage> {
        val key = key(roomId)
        val raw = try {
            preferences.getString(key, null)
        } catch (_: Exception) {
            preferences.edit().remove(key).commit()
            return emptyList()
        } ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val row = array.optJSONObject(index) ?: continue
                    val item = runCatching {
                        PendingRoomMessage(
                            id = row.getString("id"),
                            roomId = row.getString("room_id"),
                            senderId = row.getString("sender_id"),
                            body = row.getString("body"),
                            createdAt = row.getString("created_at"),
                            createdAtMillis = row.getLong("created_at_ms"),
                            attemptCount = row.optInt("attempt_count").coerceAtLeast(0)
                        )
                    }.getOrNull()
                    if (item != null && item.roomId == roomId) add(item)
                }
            }
        } catch (_: Exception) {
            preferences.edit().remove(key).commit()
            emptyList()
        }
    }

    override fun write(roomId: String, messages: List<PendingRoomMessage>): Boolean {
        return runCatching {
            val array = JSONArray()
            messages.forEach { item ->
                array.put(
                    JSONObject()
                        .put("id", item.id)
                        .put("room_id", item.roomId)
                        .put("sender_id", item.senderId)
                        .put("body", item.body)
                        .put("created_at", item.createdAt)
                        .put("created_at_ms", item.createdAtMillis)
                        .put("attempt_count", item.attemptCount)
                )
            }
            preferences.edit().putString(key(roomId), array.toString()).commit()
        }.getOrDefault(false)
    }

    override fun clear(roomId: String) {
        runCatching { preferences.edit().remove(key(roomId)).commit() }
    }

    private fun key(roomId: String) = "room:$roomId"
}

internal class PendingRoomMessageOutbox(
    private val storage: PendingRoomMessageStorage
) {
    fun restore(roomId: String, nowMillis: Long): List<PendingRoomMessage> {
        val stored = runCatching { storage.read(roomId) }.getOrDefault(emptyList())
        val valid = stored.filter {
            it.roomId == roomId &&
                it.id.isNotBlank() &&
                it.body.isNotBlank() &&
                it.createdAtMillis > 0L &&
                (nowMillis < it.createdAtMillis || nowMillis - it.createdAtMillis <= MAX_AGE_MS)
        }.take(MAX_PENDING)
        if (valid != stored) runCatching { storage.write(roomId, valid) }
        return valid
    }

    fun enqueue(message: PendingRoomMessage, nowMillis: Long): Boolean {
        val current = restore(message.roomId, nowMillis)
        if (current.any { it.id == message.id }) return true
        if (current.size >= MAX_PENDING) return false
        return runCatching { storage.write(message.roomId, current + message) }.getOrDefault(false)
    }

    fun peek(roomId: String, nowMillis: Long): PendingRoomMessage? =
        restore(roomId, nowMillis).firstOrNull()

    fun remove(roomId: String, id: String) {
        val current = runCatching { storage.read(roomId) }.getOrDefault(emptyList())
        runCatching { storage.write(roomId, current.filterNot { it.id == id }) }
    }

    fun removeAll(roomId: String, ids: Set<String>) {
        if (ids.isEmpty()) return
        val current = runCatching { storage.read(roomId) }.getOrDefault(emptyList())
        runCatching { storage.write(roomId, current.filterNot { it.id in ids }) }
    }

    fun incrementAttempt(roomId: String, id: String): PendingRoomMessage? {
        val current = runCatching { storage.read(roomId) }.getOrDefault(emptyList())
        val updated = current.map {
            if (it.id == id) it.copy(attemptCount = it.attemptCount + 1) else it
        }
        if (updated == current || !runCatching { storage.write(roomId, updated) }.getOrDefault(false)) {
            return null
        }
        return updated.firstOrNull { it.id == id }
    }

    fun clear(roomId: String) {
        runCatching { storage.clear(roomId) }
    }

    companion object {
        const val MAX_PENDING = 50
        const val MAX_AGE_MS = 24L * 60L * 60L * 1_000L

        fun retryDelayMs(attemptCount: Int): Long = when (attemptCount.coerceAtLeast(1)) {
            1 -> 1_000L
            2 -> 2_000L
            3 -> 4_000L
            4 -> 8_000L
            else -> 15_000L
        }

        fun isTransientFailure(error: Throwable): Boolean {
            return when (error) {
                is RoomApiException -> error.statusCode == 408 ||
                    error.statusCode == 429 || error.statusCode in 500..599
                is com.nexus.music.rooms.RoomTransportException -> true
                else -> false
            }
        }
    }
}

/** One-at-a-time worker. Its Job is cancelled when the user leaves the room. */
internal class PendingRoomMessageQueueRunner(
    private val roomId: String,
    private val outbox: PendingRoomMessageOutbox,
    private val nowMillis: () -> Long,
    private val send: suspend (PendingRoomMessage) -> RoomMessage,
    private val onSent: (PendingRoomMessage, RoomMessage) -> Unit,
    private val onFailed: (PendingRoomMessage, Throwable) -> Unit,
    private val storageDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)

    fun wake() {
        wakeChannel.trySend(Unit)
    }

    fun start(scope: CoroutineScope): Job = scope.launch {
        while (isActive) {
            val pending = withContext(storageDispatcher) { outbox.peek(roomId, nowMillis()) }
            if (pending == null) {
                wakeChannel.receive()
                continue
            }
            try {
                val confirmed = send(pending)
                withContext(kotlinx.coroutines.Dispatchers.IO) { outbox.remove(roomId, pending.id) }
                onSent(pending, confirmed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (PendingRoomMessageOutbox.isTransientFailure(error)) {
                    val updated = withContext(kotlinx.coroutines.Dispatchers.IO) { outbox.incrementAttempt(roomId, pending.id) }
                    val attempts = updated?.attemptCount ?: (pending.attemptCount + 1)
                    withTimeoutOrNull(PendingRoomMessageOutbox.retryDelayMs(attempts)) { wakeChannel.receive() }
                } else {
                    withContext(kotlinx.coroutines.Dispatchers.IO) { outbox.remove(roomId, pending.id) }
                    onFailed(pending, error)
                }
            }
        }
    }
}
