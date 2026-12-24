package com.nexus.music.rooms

import android.os.SystemClock
import android.util.Log
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.Protocol
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.atomic.AtomicBoolean

/** Measures existing chat-send HTTP calls only; it does not alter transport policy. */
internal class RoomChatSendEventListener(
    private val onDiagnostic: (String, String) -> Unit
) : EventListener() {
    private val emitted = AtomicBoolean(false)
    private var startedAtNanos = 0L
    private var requestBodyCompletedAtNanos = 0L
    private var dnsStartedAtNanos = 0L
    private var connectStartedAtNanos = 0L
    private var tlsStartedAtNanos = 0L
    private var dnsMs = 0L
    private var connectMs = 0L
    private var tlsMs = 0L
    private var ttfbMs = -1L
    private var sawConnectStart = false
    private var connectionReused = false

    override fun callStart(call: Call) {
        startedAtNanos = SystemClock.elapsedRealtimeNanos()
    }

    override fun dnsStart(call: Call, domainName: String) {
        dnsStartedAtNanos = SystemClock.elapsedRealtimeNanos()
    }

    override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<java.net.InetAddress>) {
        dnsMs += elapsedMs(dnsStartedAtNanos)
        dnsStartedAtNanos = 0L
    }

    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        sawConnectStart = true
        connectStartedAtNanos = SystemClock.elapsedRealtimeNanos()
    }

    override fun connectEnd(
        call: Call,
        inetSocketAddress: InetSocketAddress,
        proxy: Proxy,
        protocol: Protocol?
    ) {
        connectMs += elapsedMs(connectStartedAtNanos)
        connectStartedAtNanos = 0L
    }

    override fun connectFailed(
        call: Call,
        inetSocketAddress: InetSocketAddress,
        proxy: Proxy,
        protocol: Protocol?,
        ioe: IOException
    ) {
        connectMs += elapsedMs(connectStartedAtNanos)
        connectStartedAtNanos = 0L
    }

    override fun secureConnectStart(call: Call) {
        tlsStartedAtNanos = SystemClock.elapsedRealtimeNanos()
    }

    override fun secureConnectEnd(call: Call, handshake: Handshake?) {
        tlsMs += elapsedMs(tlsStartedAtNanos)
        tlsStartedAtNanos = 0L
    }

    override fun requestBodyEnd(call: Call, byteCount: Long) {
        requestBodyCompletedAtNanos = SystemClock.elapsedRealtimeNanos()
    }

    override fun responseHeadersStart(call: Call) {
        ttfbMs = elapsedMs(
            requestBodyCompletedAtNanos.takeIf { it > 0L } ?: startedAtNanos
        )
    }

    override fun connectionAcquired(call: Call, connection: Connection) {
        connectionReused = !sawConnectStart
    }

    override fun callEnd(call: Call) {
        emit("success")
    }

    override fun callFailed(call: Call, ioe: IOException) {
        if (dnsStartedAtNanos > 0L) dnsMs += elapsedMs(dnsStartedAtNanos)
        if (connectStartedAtNanos > 0L) connectMs += elapsedMs(connectStartedAtNanos)
        if (tlsStartedAtNanos > 0L) tlsMs += elapsedMs(tlsStartedAtNanos)
        emit("failed_${ioe.javaClass.simpleName}")
    }

    private fun elapsedMs(startedAt: Long): Long =
        if (startedAt <= 0L) 0L
        else ((SystemClock.elapsedRealtimeNanos() - startedAt) / 1_000_000L).coerceAtLeast(0L)

    private fun emit(result: String) {
        if (!emitted.compareAndSet(false, true)) return
        val detail = "dns_ms=$dnsMs connect_ms=$connectMs tls_ms=$tlsMs " +
            "ttfb_ms=$ttfbMs connection_reused=$connectionReused result=$result"
        Log.i("NexusRoomSync", "event=chat.http_send_timing $detail")
        onDiagnostic("chat.http_send_timing", detail)
    }

    companion object {
        fun factory(onDiagnostic: (String, String) -> Unit): EventListener.Factory =
            EventListener.Factory { call ->
                val request = call.request()
                if (request.method == "POST" &&
                    request.url.encodedPath == "/rest/v1/room_messages"
                ) RoomChatSendEventListener(onDiagnostic) else EventListener.NONE
            }
    }
}
