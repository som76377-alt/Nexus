package com.nexus.music.rooms

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the production socket wiring; tracker-only tests cannot catch a dropped call site. */
class RoomRealtimeClientWiringTest {
    @Test
    fun productionClientKeepsTenSecondHeartbeatWatchdogWired() {
        val candidates = listOf(
            File("src/main/java/com/nexus/music/rooms/RoomRealtimeClient.kt"),
            File("app/src/main/java/com/nexus/music/rooms/RoomRealtimeClient.kt")
        )
        val sourceFile = candidates.firstOrNull { it.isFile }
        assertTrue("RoomRealtimeClient source must be available to the JVM test", sourceFile != null)
        val source = checkNotNull(sourceFile).readText()

        assertTrue(source.contains("private val heartbeatReplies = HeartbeatReplyTracker()"))
        assertTrue(source.contains("heartbeatReplies.sent(heartbeatRefValue, heartbeatSentAt)"))
        assertTrue(source.contains("heartbeatReplies.acknowledge("))
        assertTrue(source.contains("heartbeatReplies.awaitOrTimeout("))
        assertTrue(source.contains("JSONObject().put(\"ack\", true).put(\"self\", false)"))
        assertTrue(source.contains("pendingChatBroadcastAcks[ref] = sentAt"))
        assertTrue(source.contains("realtime.client_chat_broadcast_ack"))
        assertTrue(source.contains("response?.optString(\"error\")"))
        assertTrue(source.contains("realtime.client_chat_broadcast_ack_timeout"))
        assertTrue(source.contains("HEARTBEAT_REPLY_DEADLINE_MS = 10_000L"))
        assertTrue(source.contains("setConnectionState(false)"))
        assertTrue(source.contains("socket.close(1011, \"Heartbeat reply timeout\")"))

        val joinReplyStart = source.indexOf("if (isJoinReply)")
        val joinFailure = source.indexOf("Realtime subscription was rejected.", joinReplyStart)
        val nonJoinReplyBranch = source.indexOf("} else {", joinFailure)
        val heartbeatReplyBranch = source.indexOf("heartbeatReplies.acknowledge(", nonJoinReplyBranch)
        assertTrue("join reply branch must exist", joinReplyStart >= 0)
        assertTrue("join rejection branch must be complete before heartbeat handling", joinFailure > joinReplyStart)
        assertTrue("heartbeat acknowledgements must be handled outside the join-reply branch", heartbeatReplyBranch > nonJoinReplyBranch && nonJoinReplyBranch > joinFailure)

        // Only heartbeat and token-refresh frames allocate Phoenix refs here. Typing is an
        // authenticated REST RPC, so it cannot collide with the Phoenix ref sequence.
        assertTrue(source.contains("var heartbeatRef = 2"))
        assertTrue(source.contains(".put(\"ref\", heartbeatRefValue)"))
        assertTrue(source.contains(".put(\"ref\", (heartbeatRef++).toString())"))
        assertTrue(source.contains("membership-checked REST RPC"))
    }
}
