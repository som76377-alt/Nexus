package com.nexus.music.catalog

import okhttp3.Dns
import com.nexus.music.performance.NexusPerformance
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap

/**
 * Pins a stream host to one IP family during its validation probe.
 * Media3 playback uses the same DNS policy and therefore cannot silently switch families.
 */
internal object StreamAddressFamily {
    private enum class Family {
        IPV4, IPV6;

        fun accepts(address: InetAddress): Boolean = when (this) {
            IPV4 -> address is Inet4Address
            IPV6 -> address is Inet6Address
        }

        override fun toString(): String = when (this) {
            IPV4 -> "IPv4"
            IPV6 -> "IPv6"
        }
    }

    private val pinnedFamilies = ConcurrentHashMap<String, Family>()

    val dns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            selectAndPin(hostname, Dns.SYSTEM.lookup(hostname))
    }

    internal fun selectAndPin(hostname: String, addresses: List<InetAddress>): List<InetAddress> {
        if (addresses.isEmpty()) throw UnknownHostException("No addresses available for $hostname")
        val key = hostname.lowercase()
        val selectedFamily = pinnedFamilies[key] ?: familyOf(addresses.first())?.also {
            pinnedFamilies.putIfAbsent(key, it)
        } ?: return addresses
        val matching = addresses.filter(selectedFamily::accepts)
        val fallback = addresses.filterNot(selectedFamily::accepts)
        NexusPerformance.logEvent(
            "dns_family_selected",
            "host=" + key + " preferred=" + selectedFamily +
                " preferred_addresses=" + matching.size + " fallback_addresses=" + fallback.size
        )
        if (matching.isEmpty()) {
            // DNS answers can change when Android switches between Wi-Fi and mobile data.
            // Re-pin to the currently available family instead of making the stream unresolvable.
            familyOf(addresses.first())?.let { pinnedFamilies[key] = it }
            NexusPerformance.logEvent("dns_family_fallback", "host=" + key + " reason=preferred_family_missing")
            return addresses
        }
        // Keep the probe-selected family first, but retain alternate addresses so OkHttp
        // can fall back when that family resolves but is unreachable on the new network.
        return matching + fallback
    }

    internal fun clear(hostname: String) {
        pinnedFamilies.remove(hostname.lowercase())
    }

    private fun familyOf(address: InetAddress): Family? = when (address) {
        is Inet4Address -> Family.IPV4
        is Inet6Address -> Family.IPV6
        else -> null
    }
}
