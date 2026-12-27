package com.nexus.music.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioNetworkPolicyTest {
    @Test
    fun dataSaverForcesConservativeAudioSelection() {
        assertTrue(AudioNetworkPolicy.isConstrained(dataSaverEnabled = true, downstreamKbps = 8_000))
    }

    @Test
    fun lowAdvertisedBandwidthUsesConservativeAudioSelection() {
        assertTrue(AudioNetworkPolicy.isConstrained(dataSaverEnabled = false, downstreamKbps = 512))
        assertFalse(AudioNetworkPolicy.isConstrained(dataSaverEnabled = false, downstreamKbps = 2_000))
    }

    @Test
    fun unknownBandwidthDoesNotForceQualityReduction() {
        assertFalse(AudioNetworkPolicy.isConstrained(dataSaverEnabled = false, downstreamKbps = null))
        assertFalse(AudioNetworkPolicy.isConstrained(dataSaverEnabled = false, downstreamKbps = 0))
    }

    @Test
    fun constrainedNetworkUsesLongerProviderHedgeDelay() {
        assertEquals(1_200L, AudioNetworkPolicy.CONSTRAINED_PROVIDER_HEDGE_DELAY_MS)
        assertEquals(350L, AudioNetworkPolicy.NORMAL_PROVIDER_HEDGE_DELAY_MS)
    }
}
