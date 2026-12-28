package com.nexus.music.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteOrder

/**
 * Identity audio processor that taps short-lived decoded PCM windows for local recommendation
 * features. The original PCM is passed through unchanged; samples are never written to disk or
 * sent over the network. The callback must enqueue work and return immediately.
 */
@androidx.media3.common.util.UnstableApi
internal class PlaybackAudioFeatureTap(
    private val sourceId: () -> String?,
    private val isPlaying: () -> Boolean,
    private val onWindow: (sourceId: String, samples: FloatArray, sampleRateHz: Int, channels: Int) -> Unit
) : BaseAudioProcessor() {
    private val targetRateHz = 16_000
    private val windowSeconds = 8
    private val window = FloatArray(targetRateHz * windowSeconds)
    private var windowSize = 0
    private var currentSourceId: String? = null
    private var sourceFramePhase = 0.0
    private var inputFrameIndex = 0L
    private var sampleRateHz = 0
    private var channelCount = 0
    private var encoding = C.ENCODING_INVALID

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.sampleRate <= 0 || inputAudioFormat.channelCount <= 0 ||
            inputAudioFormat.encoding !in setOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)
        ) {
            resetCapture()
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRateHz = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        encoding = inputAudioFormat.encoding
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: java.nio.ByteBuffer) {
        val original = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
        val byteCount = inputBuffer.remaining()
        val output = replaceOutputBuffer(byteCount)
        output.put(inputBuffer)
        output.flip()

        if (!isPlaying() || sampleRateHz <= 0 || channelCount <= 0) {
            resetCapture()
            return
        }
        val activeId = sourceId()?.takeIf(String::isNotBlank) ?: run {
            resetCapture()
            return
        }
        if (activeId != currentSourceId) {
            resetCapture()
            currentSourceId = activeId
        }

        val bytesPerSample = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val bytesPerFrame = bytesPerSample * channelCount
        val frames = original.remaining() / bytesPerFrame
        repeat(frames) {
            var mono = 0.0
            repeat(channelCount) {
                val value = if (encoding == C.ENCODING_PCM_FLOAT) {
                    original.float.toDouble()
                } else {
                    original.short.toDouble() / 32768.0
                }
                mono += value
            }
            mono = (mono / channelCount).coerceIn(-1.0, 1.0)

            sourceFramePhase += targetRateHz.toDouble()
            if (sourceFramePhase >= sampleRateHz) {
                sourceFramePhase -= sampleRateHz
                if (windowSize < window.size) window[windowSize++] = mono.toFloat()
                if (windowSize == window.size) {
                    val completed = window.copyOf()
                    windowSize = 0
                    runCatching { onWindow(activeId, completed, targetRateHz, 1) }
                }
            }
            inputFrameIndex++
        }
    }

    private fun resetCapture() {
        windowSize = 0
        sourceFramePhase = 0.0
        inputFrameIndex = 0L
        currentSourceId = null
    }

    override fun onFlush() {
        resetCapture()
    }

    override fun onReset() {
        resetCapture()
        sampleRateHz = 0
        channelCount = 0
        encoding = C.ENCODING_INVALID
    }
}
