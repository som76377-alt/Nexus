package com.nexus.music.rooms

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

/** Room-session scoped default-network change subscription. */
internal fun interface RoomNetworkMonitor {
    fun register(onNetworkChanged: () -> Unit): AutoCloseable
}

internal object NoopRoomNetworkMonitor : RoomNetworkMonitor {
    override fun register(onNetworkChanged: () -> Unit): AutoCloseable = AutoCloseable {}
}

/** Android implementation; initial registration is not reported as a network transition. */
internal class AndroidRoomNetworkMonitor(context: Context) : RoomNetworkMonitor {
    private val manager = context.applicationContext
        .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    override fun register(onNetworkChanged: () -> Unit): AutoCloseable {
        var currentNetwork: Network? = manager.activeNetwork
        var lostDefault = currentNetwork == null
        var previousCapabilities: String? = currentNetwork
            ?.let(manager::getNetworkCapabilities)
            ?.let(::signature)

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val changed = lostDefault || (currentNetwork != null && currentNetwork != network)
                currentNetwork = network
                lostDefault = false
                if (changed) onNetworkChanged()
            }

            override fun onCapabilitiesChanged(
                network: Network,
                capabilities: NetworkCapabilities
            ) {
                if (network != currentNetwork) return
                val next = signature(capabilities)
                val previous = previousCapabilities
                previousCapabilities = next
                if (previous != null && previous != next) onNetworkChanged()
            }

            override fun onLost(network: Network) {
                if (network == currentNetwork) {
                    lostDefault = true
                    previousCapabilities = null
                }
            }
        }

        manager.registerDefaultNetworkCallback(callback)
        return AutoCloseable {
            runCatching { manager.unregisterNetworkCallback(callback) }
        }
    }

    private fun signature(capabilities: NetworkCapabilities): String = listOf(
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    ).joinToString(":")
}

/** Enforces the forced-reconnect ceiling independently from the callback debounce. */
internal class RoomNetworkRecoveryThrottle(
    private val minimumIntervalMs: Long = 3_000L
) {
    private var lastForcedAtMs = Long.MIN_VALUE

    fun shouldForceReconnect(nowMs: Long): Boolean {
        if (lastForcedAtMs != Long.MIN_VALUE &&
            nowMs - lastForcedAtMs < minimumIntervalMs
        ) return false
        lastForcedAtMs = nowMs
        return true
    }

    fun reset() {
        lastForcedAtMs = Long.MIN_VALUE
    }
}
