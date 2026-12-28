package com.nexus.music.catalog

/**
 * Combines independent playback windows into a stable per-track acoustic profile.
 *
 * The first observation is retained exactly. Later observations update a running mean;
 * after MAX_OBSERVATIONS the update rate is capped so one unusual section cannot replace
 * the accumulated identity of a track. Incompatible dimensions or invalid values start
 * a fresh profile at the caller, rather than mixing unrelated model spaces.
 */
internal data class AccumulatedSoundProfile(
    val values: List<Double>,
    val sampleCount: Int
)

internal object SoundProfileAccumulator {
    private const val MAX_OBSERVATIONS = 20

    fun merge(
        previous: List<Double>?,
        previousCount: Int,
        incoming: List<Double>
    ): AccumulatedSoundProfile? {
        if (incoming.size < 8 || incoming.any { !it.isFinite() }) return null
        val compatible = previous != null &&
            previous.size == incoming.size &&
            previous.all { it.isFinite() } &&
            previousCount > 0

        if (!compatible) {
            return AccumulatedSoundProfile(incoming.toList(), 1)
        }

        val oldCount = previousCount.coerceIn(1, MAX_OBSERVATIONS)
        val nextCount = (oldCount + 1).coerceAtMost(MAX_OBSERVATIONS)
        val alpha = 1.0 / nextCount
        val values = List(incoming.size) { index ->
            previous!![index] + (incoming[index] - previous[index]) * alpha
        }
        if (values.any { !it.isFinite() }) return null
        return AccumulatedSoundProfile(values, nextCount)
    }
}
