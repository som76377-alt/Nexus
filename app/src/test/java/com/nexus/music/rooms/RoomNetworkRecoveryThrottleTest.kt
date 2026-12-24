package com.nexus.music.rooms

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomNetworkRecoveryThrottleTest {
    @Test
    fun forcedReconnectIsLimitedToOnePerThreeSeconds() {
        val throttle = RoomNetworkRecoveryThrottle()
        assertTrue(throttle.shouldForceReconnect(10_000L))
        assertFalse(throttle.shouldForceReconnect(10_001L))
        assertFalse(throttle.shouldForceReconnect(12_999L))
        assertTrue(throttle.shouldForceReconnect(13_000L))
    }

    @Test
    fun throttleCanBeResetForANewRoomSession() {
        val throttle = RoomNetworkRecoveryThrottle()
        assertTrue(throttle.shouldForceReconnect(1_000L))
        throttle.reset()
        assertTrue(throttle.shouldForceReconnect(1_001L))
    }
}
