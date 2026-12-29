package com.nexus.music.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniPlayerControlSlotContractTest {
    private val source: String by lazy {
        File("src/main/java/com/nexus/music/ui/NexusUi.kt").readText()
    }

    @Test
    fun miniPlayerKeepsPlayPauseAndRetryInsideTheSame48DpSlot() {
        val slotStart = source.indexOf("val playbackControlSlot = FrameLayout(context)")
        val slotEnd = source.indexOf("val playbackActions =", slotStart)
        assertTrue("Expected a FrameLayout control slot", slotStart >= 0)
        assertTrue("Expected playbackActions after the control slot", slotEnd > slotStart)

        val slot = source.substring(slotStart, slotEnd)
        assertTrue("Play/pause must be a child of the shared slot", slot.contains("playPause,"))
        assertTrue("Retry must be a child of the shared slot", slot.contains("retry,"))
        assertTrue("The shared slot must use 48dp width and height", slot.contains("dp(context, 48), dp(context, 48)"))
        assertFalse("Play/pause must never be removed from the mini-player", source.contains("removeView(playPause)"))
    }

    @Test
    fun playPauseIsVisibleByDefaultAndRetryStartsHidden() {
        val playPauseStart = source.indexOf("val playPause = iconButton(")
        val retryStart = source.indexOf("val retry = Button(context)")
        val slotStart = source.indexOf("val playbackControlSlot = FrameLayout(context)")
        assertTrue(playPauseStart >= 0)
        assertTrue(retryStart > playPauseStart)
        assertTrue(slotStart > retryStart)

        val playPauseBlock = source.substring(playPauseStart, retryStart)
        val retryBlock = source.substring(retryStart, slotStart)
        assertFalse("Play/pause must not start hidden", playPauseBlock.contains("visibility = View.GONE"))
        assertTrue("Retry must start hidden", retryBlock.contains("visibility = View.GONE"))
    }
}
