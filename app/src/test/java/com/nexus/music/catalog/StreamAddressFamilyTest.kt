package com.nexus.music.catalog

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.net.InetAddress

class StreamAddressFamilyTest {
    @Before
    fun resetPins() {
        StreamAddressFamily.clear("cdn.example")
    }

    @Test
    fun prefersPinnedFamilyButKeepsOtherAddressesAsFallback() {
        val ipv6 = InetAddress.getByAddress(ByteArray(16).also { it[15] = 1 })
        val ipv4 = InetAddress.getByAddress(byteArrayOf(192.toByte(), 0, 2, 1))

        val first = StreamAddressFamily.selectAndPin("cdn.example", listOf(ipv6, ipv4))
        val later = StreamAddressFamily.selectAndPin("cdn.example", listOf(ipv4, ipv6))

        assertEquals(listOf(ipv6, ipv4), first)
        assertEquals(listOf(ipv6, ipv4), later)
    }

    @Test
    fun fallsBackAndRepinsWhenNetworkOnlyResolvesTheOtherFamily() {
        val ipv6 = InetAddress.getByAddress(ByteArray(16).also { it[15] = 1 })
        val ipv4 = InetAddress.getByAddress(byteArrayOf(192.toByte(), 0, 2, 1))
        StreamAddressFamily.selectAndPin("cdn.example", listOf(ipv6, ipv4))

        assertEquals(listOf(ipv4), StreamAddressFamily.selectAndPin("cdn.example", listOf(ipv4)))
        assertEquals(
            listOf(ipv4, ipv6),
            StreamAddressFamily.selectAndPin("cdn.example", listOf(ipv6, ipv4))
        )
    }
}
