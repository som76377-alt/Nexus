package com.nexus.music.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SoundProfileAccumulatorTest {
    @Test
    fun firstObservationIsRetainedAndSecondIsARunningMean() {
        val first = List(8) { 0.2 }
        val second = List(8) { 0.8 }

        val initial = SoundProfileAccumulator.merge(null, 0, first)!!
        assertEquals(first, initial.values)
        assertEquals(1, initial.sampleCount)

        val combined = SoundProfileAccumulator.merge(
            initial.values,
            initial.sampleCount,
            second
        )!!
        assertEquals(List(8) { 0.5 }, combined.values)
        assertEquals(2, combined.sampleCount)
    }

    @Test
    fun observationCountAndUpdateRateRemainBounded() {
        var profile = AccumulatedSoundProfile(List(8) { 0.0 }, 20)
        profile = SoundProfileAccumulator.merge(
            profile.values,
            profile.sampleCount,
            List(8) { 1.0 }
        )!!

        assertEquals(20, profile.sampleCount)
        assertEquals(List(8) { 0.05 }, profile.values)
    }

    @Test
    fun incompatibleDimensionsStartANewProfile() {
        val result = SoundProfileAccumulator.merge(
            previous = List(16) { 0.2 },
            previousCount = 8,
            incoming = List(8) { 0.7 }
        )!!

        assertEquals(List(8) { 0.7 }, result.values)
        assertEquals(1, result.sampleCount)
    }

    @Test
    fun invalidIncomingValuesAreRejected() {
        assertNull(
            SoundProfileAccumulator.merge(
                previous = null,
                previousCount = 0,
                incoming = List(8) { if (it == 3) Double.NaN else 0.1 }
            )
        )
    }
}
