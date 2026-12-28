package com.nexus.music.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.annotation.OptIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(markerClass = [UnstableApi::class])
class PlaybackAudioFeatureTapTest {
    @Test
    fun passesDecodedPcmThroughByteForByteAndEmitsOneWindow() {
        var emitted = 0
        var emittedSource = ""
        val tap = PlaybackAudioFeatureTap(
            sourceId = { "catalog-track-1" },
            isPlaying = { true }
        ) { source, samples, rate, channels ->
            emitted++
            emittedSource = source
            assertEquals(16_000, rate)
            assertEquals(1, channels)
            assertEquals(16_000 * 8, samples.size)
            assertTrue(samples.all { it in -1f..1f })
        }
        tap.configure(AudioProcessor.AudioFormat(16_000, 1, C.ENCODING_PCM_16BIT))
        tap.flush()

        val input = ByteBuffer.allocateDirect(16_000 * 8 * 2).order(ByteOrder.nativeOrder())
        repeat(16_000 * 8) { input.putShort((it % 2_000).toShort()) }
        input.flip()
        val expected = input.duplicate()
        tap.queueInput(input)
        val output = tap.output

        assertEquals(expected.remaining(), output.remaining())
        while (expected.hasRemaining()) assertEquals(expected.get(), output.get())
        assertEquals(1, emitted)
        assertEquals("catalog-track-1", emittedSource)
        assertFalse(tap.isEnded)
    }

    @Test
    fun doesNotCollectPcmWhenPlaybackIsPaused() {
        var emitted = false
        val tap = PlaybackAudioFeatureTap(
            sourceId = { "catalog-track-2" },
            isPlaying = { false }
        ) { _, _, _, _ -> emitted = true }
        tap.configure(AudioProcessor.AudioFormat(16_000, 1, C.ENCODING_PCM_16BIT))
        tap.flush()

        val input = ByteBuffer.allocateDirect(16_000 * 8 * 2).order(ByteOrder.nativeOrder())
        repeat(16_000 * 8) { input.putShort(100) }
        input.flip()
        tap.queueInput(input)

        assertFalse(emitted)
        assertEquals(16_000 * 8 * 2, tap.output.remaining())
    }
}
