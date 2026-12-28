package com.nexus.music.catalog

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Small, dependency-free acoustic baseline for PCM that the caller is permitted to analyse.
 *
 * It extracts a continuous spectral/temporal vector; it does not classify into genres,
 * moods, instruments, vocal types, or any other fixed label inventory. PCM is consumed
 * transiently and is never stored by this class. At most the first ~15.5 seconds are
 * analysed, bounding temporary memory even when a caller supplies a long recording.
 */
internal object PcmSoundFeatureExtractor : AudioEmbeddingProvider {
    private const val TARGET_RATE = 16_000
    private const val FFT_SIZE = 4_096
    private const val HOP_SIZE = 2_048
    private const val BAND_COUNT = 32
    private const val MAX_FRAMES = 120
    private const val RHYTHM_LAGS = 16
    private const val MAX_ANALYSIS_SAMPLES = FFT_SIZE + (MAX_FRAMES - 1) * HOP_SIZE

    override fun embed(
        samples: FloatArray,
        sampleRateHz: Int,
        channelCount: Int
    ): AudioEmbedding? {
        if (sampleRateHz !in 8_000..48_000 || channelCount !in 1..2) return null
        if (samples.size < FFT_SIZE * channelCount) return null
        val frameCount = samples.size / channelCount
        val ratio = sampleRateHz.toDouble() / TARGET_RATE
        val targetCount = minOf((frameCount / ratio).toInt(), MAX_ANALYSIS_SAMPLES)
        if (targetCount < FFT_SIZE) return null
        val mono = FloatArray(targetCount) { index ->
            val source = index * ratio
            val leftIndex = source.toInt().coerceIn(0, frameCount - 1)
            val rightIndex = (leftIndex + 1).coerceAtMost(frameCount - 1)
            val fraction = source - leftIndex
            val left = samples[leftIndex * channelCount].toDouble()
            val right = samples[rightIndex * channelCount].toDouble()
            val leftChannel = if (channelCount == 2) {
                val l2 = samples[leftIndex * channelCount + 1].toDouble()
                (left + l2) * 0.5
            } else left
            val rightChannel = if (channelCount == 2) {
                val r2 = samples[rightIndex * channelCount + 1].toDouble()
                (right + r2) * 0.5
            } else right
            (leftChannel + (rightChannel - leftChannel) * fraction).toFloat().coerceIn(-1f, 1f)
        }

        if (mono.any { !it.isFinite() }) return null

        val frameVectors = mutableListOf<DoubleArray>()
        var previousBands: DoubleArray? = null
        var start = 0
        while (start + FFT_SIZE <= mono.size && frameVectors.size < MAX_FRAMES) {
            val frame = DoubleArray(FFT_SIZE) { index ->
                mono[start + index].toDouble() * (0.5 - 0.5 * cos(2.0 * PI * index / (FFT_SIZE - 1)))
            }
            val spectrum = fftMagnitudes(frame)
            val bands = bandEnergies(spectrum)
            val total = bands.sum().coerceAtLeast(1e-12)
            val normalizedBands = DoubleArray(BAND_COUNT) { index ->
                bands[index] / total - (1.0 / BAND_COUNT)
            }
            val metrics = frameMetrics(mono, start, spectrum, previousBands, bands)
            frameVectors += normalizedBands + metrics
            previousBands = bands
            start += HOP_SIZE
        }
        if (frameVectors.isEmpty()) return null

        val dimensions = frameVectors.first().size
        val mean = DoubleArray(dimensions)
        frameVectors.forEach { vector ->
            for (index in vector.indices) mean[index] += vector[index]
        }
        for (index in mean.indices) mean[index] /= frameVectors.size

        // Preserve how the spectrum changes, not just its average. Per-band deviation
        // captures timbral variation, while the continuous energy-envelope autocorrelation
        // carries a lightweight rhythm/pulse signal without classifying into fixed BPM bins.
        val variance = DoubleArray(dimensions)
        frameVectors.forEach { vector ->
            for (index in vector.indices) {
                val delta = vector[index] - mean[index]
                variance[index] += delta * delta
            }
        }
        for (index in variance.indices) variance[index] = sqrt(variance[index] / frameVectors.size)
        val energy = frameVectors.map { it[BAND_COUNT] }
        val energyMean = energy.average()
        val centeredEnergy = energy.map { it - energyMean }
        val energyPower = centeredEnergy.sumOf { it * it }.coerceAtLeast(1e-12)
        val rhythm = DoubleArray(RHYTHM_LAGS) { lagIndex ->
            val lag = lagIndex + 1
            if (centeredEnergy.size <= lag) 0.0 else {
                var correlation = 0.0
                for (index in 0 until centeredEnergy.size - lag) {
                    correlation += centeredEnergy[index] * centeredEnergy[index + lag]
                }
                (correlation / energyPower).coerceIn(-1.0, 1.0)
            }
        }
        val values = mean.toList() + variance.toList() + rhythm.toList()
        if (values.any { !it.isFinite() }) return null
        return AudioEmbedding(
            values = values,
            modelId = "nexus-dsp-spectrum",
            modelVersion = "3"
        ).takeIf(AudioEmbedding::isUsable)
    }

    fun profile(
        samples: FloatArray,
        sampleRateHz: Int,
        channelCount: Int = 1
    ): SoundProfile? = embed(samples, sampleRateHz, channelCount)?.let { embedding ->
        SoundProfile(
            embedding = embedding.values,
            origin = FeatureOrigin.DSP_ANALYSIS,
            modelVersion = "${embedding.modelId}-${embedding.modelVersion}"
        )
    }

    private fun fftMagnitudes(input: DoubleArray): DoubleArray {
        val size = input.size
        val real = input.copyOf()
        val imaginary = DoubleArray(size)
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val temp = real[i]
                real[i] = real[j]
                real[j] = temp
            }
        }
        var length = 2
        while (length <= size) {
            val angle = -2.0 * PI / length
            val stepReal = cos(angle)
            val stepImaginary = sin(angle)
            var block = 0
            while (block < size) {
                var wr = 1.0
                var wi = 0.0
                for (offset in 0 until length / 2) {
                    val even = block + offset
                    val odd = even + length / 2
                    val tr = wr * real[odd] - wi * imaginary[odd]
                    val ti = wr * imaginary[odd] + wi * real[odd]
                    real[odd] = real[even] - tr
                    imaginary[odd] = imaginary[even] - ti
                    real[even] += tr
                    imaginary[even] += ti
                    val nextWr = wr * stepReal - wi * stepImaginary
                    wi = wr * stepImaginary + wi * stepReal
                    wr = nextWr
                }
                block += length
            }
            length = length shl 1
        }
        return DoubleArray(size / 2 + 1) { index -> hypot(real[index], imaginary[index]) }
    }

    private fun bandEnergies(spectrum: DoubleArray): DoubleArray {
        val result = DoubleArray(BAND_COUNT)
        val nyquist = TARGET_RATE / 2.0
        val low = 40.0
        val high = nyquist
        for (band in 0 until BAND_COUNT) {
            val lowHz = low * (high / low).pow(band.toDouble() / BAND_COUNT)
            val highHz = low * (high / low).pow((band + 1.0) / BAND_COUNT)
            val from = (lowHz / nyquist * (spectrum.size - 1)).toInt().coerceIn(1, spectrum.lastIndex)
            val until = max(from + 1, (highHz / nyquist * (spectrum.size - 1)).toInt())
                .coerceAtMost(spectrum.size)
            var power = 0.0
            for (bin in from until until) power += spectrum[bin] * spectrum[bin]
            result[band] = sqrt(power / (until - from).coerceAtLeast(1))
        }
        return result
    }

    private fun frameMetrics(
        mono: FloatArray,
        start: Int,
        spectrum: DoubleArray,
        previousBands: DoubleArray?,
        bands: DoubleArray
    ): DoubleArray {
        var squareSum = 0.0
        var crossings = 0
        var previousSample = mono[start].toDouble()
        for (index in 0 until FFT_SIZE) {
            val value = mono[start + index].toDouble()
            squareSum += value * value
            if ((value >= 0.0) != (previousSample >= 0.0)) crossings++
            previousSample = value
        }
        val rms = sqrt(squareSum / FFT_SIZE)
        var weighted = 0.0
        var total = 0.0
        var logMagnitudeSum = 0.0
        var magnitudeCount = 0
        for (bin in spectrum.indices) {
            val magnitude = spectrum[bin]
            weighted += magnitude * bin
            total += magnitude
            if (bin > 0) {
                logMagnitudeSum += kotlin.math.ln(max(magnitude, 1e-12))
                magnitudeCount++
            }
        }
        val centroid = if (total > 0.0) weighted / total / (spectrum.size - 1) else 0.0
        val target = total * 0.85
        var accumulated = 0.0
        var rolloff = 0.0
        for (bin in spectrum.indices) {
            accumulated += spectrum[bin]
            if (accumulated >= target) {
                rolloff = bin.toDouble() / (spectrum.size - 1)
                break
            }
        }
        val count = magnitudeCount.coerceAtLeast(1)
        val arithmetic = (total - spectrum[0]) / count
        val geometric = exp(logMagnitudeSum / count)
        val flatness = (geometric / arithmetic.coerceAtLeast(1e-12)).coerceIn(0.0, 1.0)
        val flux = previousBands?.let { previous ->
            var squaredDelta = 0.0
            for (index in bands.indices) {
                val delta = bands[index] - previous[index]
                squaredDelta += delta * delta
            }
            sqrt(squaredDelta) / sqrt(bands.sumOf { it * it }.coerceAtLeast(1e-12))
        } ?: 0.0
        return doubleArrayOf(
            rms.coerceIn(0.0, 1.0),
            centroid.coerceIn(0.0, 1.0),
            rolloff.coerceIn(0.0, 1.0),
            flatness,
            crossings.toDouble() / FFT_SIZE,
            flux.coerceIn(0.0, 2.0) / 2.0
        )
    }
}

/** Audio bytes/samples supplied by a caller with an explicit permitted-source policy. */
internal data class PermittedPcmBuffer(
    val samples: FloatArray,
    val sampleRateHz: Int,
    val channelCount: Int = 1
)

internal fun interface PermittedPcmSource {
    fun read(track: CatalogTrack): PermittedPcmBuffer?
}

/**
 * Adapter for user-owned or explicitly licensed audio. It deliberately does not provide
 * a YouTube/remote-stream implementation; the caller must enforce source rights.
 */
internal class PcmAudioFeatureProvider(
    private val source: PermittedPcmSource
) : AudioFeatureProvider {
    override fun profile(track: CatalogTrack): SoundProfile? {
        val buffer = source.read(track) ?: return null
        return PcmSoundFeatureExtractor.profile(
            samples = buffer.samples,
            sampleRateHz = buffer.sampleRateHz,
            channelCount = buffer.channelCount
        )
    }
}
