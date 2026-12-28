package com.nexus.music.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class PcmSoundFeatureExtractorTest {
    @Test
    fun extractsContinuousAcousticVectorFromPermittedPcm() {
        val samples = sineWave(440.0)
        val embedding = PcmSoundFeatureExtractor.embed(samples, 16_000)

        assertNotNull(embedding)
        assertEquals(92, embedding!!.values.size)
        assertEquals("nexus-dsp-spectrum", embedding.modelId)
        assertTrue(embedding.isUsable())
    }

    @Test
    fun sameSignalProducesStableEmbeddingAndDifferentSpectrumChangesIt() {
        val first = PcmSoundFeatureExtractor.embed(sineWave(440.0), 16_000)!!
        val repeated = PcmSoundFeatureExtractor.embed(sineWave(440.0), 16_000)!!
        val different = PcmSoundFeatureExtractor.embed(sineWave(2_200.0), 16_000)!!

        assertEquals(first.values, repeated.values)
        assertTrue(first.values.zip(different.values).any { (a, b) -> kotlin.math.abs(a - b) > 0.01 })
    }

    @Test
    fun rejectsShortOrUnsupportedAudioBuffers() {
        assertNull(PcmSoundFeatureExtractor.embed(FloatArray(1_000), 16_000))
        assertNull(PcmSoundFeatureExtractor.embed(sineWave(440.0), 96_000))
    }

    @Test
    fun permittedSourceProviderReturnsMeasuredDspProfileWhenAudioExists() {
        val provider = PcmAudioFeatureProvider {
            PermittedPcmBuffer(sineWave(440.0), sampleRateHz = 16_000)
        }
        val profile = provider.profile(track())
        assertNotNull(profile)
        assertEquals(FeatureOrigin.DSP_ANALYSIS, profile!!.origin)
        assertTrue(profile.embedding.isNotEmpty())
    }

    @Test
    fun permittedSourceProviderDoesNotInventFeaturesWhenNoAudioIsAvailable() {
        val provider = PcmAudioFeatureProvider { null }
        assertNull(provider.profile(track()))
    }

    @Test
    fun rejectsNonFinitePcmInsteadOfReturningCorruptFeatures() {
        val samples = sineWave(440.0)
        samples[100] = Float.NaN
        assertNull(PcmSoundFeatureExtractor.embed(samples, 16_000))
    }

    @Test
    fun longInputIsAcceptedWithoutExpandingAnalysisBeyondTheBoundedWindow() {
        val samples = FloatArray(16_000 * 45) { index ->
            sin(2.0 * PI * 440.0 * index / 16_000.0).toFloat()
        }
        val embedding = PcmSoundFeatureExtractor.embed(samples, 16_000)
        assertNotNull(embedding)
        assertEquals(92, embedding!!.values.size)
    }

    private fun sineWave(frequency: Double): FloatArray =
        FloatArray(16_000) { index ->
            sin(2.0 * PI * frequency * index / 16_000.0).toFloat()
        }

    private fun track() = CatalogTrack(
        url = "https://www.youtube.com/watch?v=permitted-audio-test",
        title = "Test",
        artist = "Test artist",
        thumbnailUrl = null,
        durationSeconds = 1L,
        viewCount = null
    )
}
