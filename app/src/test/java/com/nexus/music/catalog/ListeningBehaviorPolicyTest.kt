package com.nexus.music.catalog

import androidx.media3.common.Player
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningBehaviorPolicyTest {
    @Test
    fun idleAndEndedStatesDoNotCountAsPlayStarts() {
        assertFalse(ListeningBehaviorPolicy.shouldStartSession(Player.STATE_IDLE))
        assertFalse(ListeningBehaviorPolicy.shouldStartSession(Player.STATE_ENDED))
    }

    @Test
    fun bufferingAndReadyStatesCanStartAnIntentionalPlaySession() {
        assertTrue(ListeningBehaviorPolicy.shouldStartSession(Player.STATE_BUFFERING))
        assertTrue(ListeningBehaviorPolicy.shouldStartSession(Player.STATE_READY))
    }
}
