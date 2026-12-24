package com.nexus.music.rooms

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class RoomChatSendEventListenerTest {
    @Test
    fun recordsOneTimingLinePerChatSendAndMarksReusedConnections() {
        val server = MockWebServer()
        val lines = CopyOnWriteArrayList<String>()
        server.enqueue(MockResponse().setBody("[]"))
        server.enqueue(MockResponse().setBody("[]"))
        server.start()
        try {
            val client = OkHttpClient.Builder()
                .eventListenerFactory(RoomChatSendEventListener.factory { event, detail ->
                    if (event == "chat.http_send_timing") lines += detail
                })
                .build()
            repeat(2) {
                val request = Request.Builder()
                    .url(server.url("/rest/v1/room_messages"))
                    .post("{}".toRequestBody("application/json".toMediaType()))
                    .build()
                client.newCall(request).execute().use { assertTrue(it.isSuccessful) }
            }

            assertEquals(2, lines.size)
            lines.forEach { line ->
                assertTrue(line.contains("dns_ms="))
                assertTrue(line.contains("connect_ms="))
                assertTrue(line.contains("tls_ms="))
                assertTrue(line.contains("ttfb_ms="))
                assertTrue(line.contains("connection_reused="))
            }
            assertTrue(lines.any { it.contains("connection_reused=true") })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun doesNotLogNonChatRequests() {
        val server = MockWebServer()
        val lines = CopyOnWriteArrayList<String>()
        server.enqueue(MockResponse().setBody("[]"))
        server.start()
        try {
            val client = OkHttpClient.Builder()
                .eventListenerFactory(RoomChatSendEventListener.factory { event, detail ->
                    if (event == "chat.http_send_timing") lines += detail
                })
                .build()
            val request = Request.Builder()
                .url(server.url("/rest/v1/rooms"))
                .get()
                .build()
            client.newCall(request).execute().close()
            assertTrue(lines.isEmpty())
        } finally {
            server.shutdown()
        }
    }
}
