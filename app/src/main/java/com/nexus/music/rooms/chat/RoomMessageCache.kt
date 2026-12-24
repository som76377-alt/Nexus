package com.nexus.music.rooms.chat

import android.content.Context
import com.nexus.music.rooms.ROOM_PING_MESSAGE_BODY
import com.nexus.music.rooms.RoomMessage
import org.json.JSONArray
import org.json.JSONObject

internal interface RoomMessageCacheStorage {
    fun read(roomId: String): List<RoomMessage>
    fun write(roomId: String, messages: List<RoomMessage>): Boolean
    fun clear(roomId: String)
}

internal class SharedPreferencesRoomMessageCacheStorage(context: Context) : RoomMessageCacheStorage {
    private val preferences = context.applicationContext
        .getSharedPreferences("nexus_room_message_cache", Context.MODE_PRIVATE)

    override fun read(roomId: String): List<RoomMessage> {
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
                    val message = runCatching {
                        RoomMessage(
                            id = row.getString("id"),
                            senderId = row.getString("sender_id"),
                            body = row.getString("body"),
                            createdAt = row.getString("created_at")
                        )
                    }.getOrNull()
                    if (message != null && message.body != ROOM_PING_MESSAGE_BODY) add(message)
                }
            }
        } catch (_: Exception) {
            preferences.edit().remove(key).commit()
            emptyList()
        }
    }

    override fun write(roomId: String, messages: List<RoomMessage>): Boolean = runCatching {
        val array = JSONArray()
        messages.forEach { message ->
            if (message.body != ROOM_PING_MESSAGE_BODY) {
                array.put(
                    JSONObject()
                        .put("id", message.id)
                        .put("sender_id", message.senderId)
                        .put("body", message.body)
                        .put("created_at", message.createdAt)
                )
            }
        }
        preferences.edit().putString(key(roomId), array.toString()).commit()
    }.getOrDefault(false)

    override fun clear(roomId: String) {
        runCatching { preferences.edit().remove(key(roomId)).commit() }
    }

    private fun key(roomId: String) = "room:$roomId"
}

/** Best-effort UI cache; Supabase remains the source of truth. */
internal class RoomMessageCache(
    private val storage: RoomMessageCacheStorage
) {
    fun restore(roomId: String): List<RoomMessage> {
        val stored = runCatching { storage.read(roomId) }.getOrDefault(emptyList())
        return newestVisible(stored)
    }

    fun save(roomId: String, messages: List<RoomMessage>): Boolean {
        val newest = newestVisible(messages)
        return runCatching { storage.write(roomId, newest) }.getOrDefault(false)
    }

    fun clear(roomId: String) {
        runCatching { storage.clear(roomId) }
    }

    private fun newestVisible(messages: List<RoomMessage>): List<RoomMessage> {
        val unique = LinkedHashMap<String, RoomMessage>()
        messages.forEach { message ->
            if (message.id.isNotBlank() && message.body != ROOM_PING_MESSAGE_BODY) {
                unique[message.id] = message
            }
        }
        return unique.values
            .sortedWith(compareBy<RoomMessage> { it.createdAt }.thenBy { it.id })
            .takeLast(MAX_MESSAGES)
    }

    companion object {
        const val MAX_MESSAGES = 200
    }
}
