package com.nexus.music.catalog

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/** Origin is always explicit: metadata-derived descriptors are not acoustic measurements. */
internal enum class FeatureOrigin { METADATA_INFERENCE, DSP_ANALYSIS, AUDIO_MODEL }

internal data class SoundProfile(
    /** Open-vocabulary descriptor weights; keys are discovered, never selected from a genre list. */
    val descriptors: Map<String, Double> = emptyMap(),
    /** Optional model embedding. Dimensions are defined by the model, not by Nexus categories. */
    val embedding: List<Double> = emptyList(),
    val origin: FeatureOrigin = FeatureOrigin.METADATA_INFERENCE,
    val modelVersion: String = "metadata-open-vocabulary-v2"
)

internal data class AudioEmbedding(
    val values: List<Double>,
    val modelId: String,
    val modelVersion: String
) {
    fun isUsable(): Boolean = modelId.isNotBlank() && modelVersion.isNotBlank() &&
        values.size >= 8 && values.all { it.isFinite() }
}

/**
 * Track-level feature adapter. Production acoustic implementations must be backed by a
 * permitted audio source; this interface alone does not grant permission to capture streams.
 */
internal interface AudioFeatureProvider {
    fun profile(track: CatalogTrack): SoundProfile?
}

/** Model adapter contract for transient, permitted PCM windows; no audio is persisted here. */
internal interface AudioEmbeddingProvider {
    fun embed(samples: FloatArray, sampleRateHz: Int, channelCount: Int = 1): AudioEmbedding?
}

/**
 * Open-vocabulary metadata fallback. It extracts descriptive terms from the title rather
 * than mapping tracks into a hand-authored genre/mood/instrument taxonomy.
 */
internal object MetadataSoundFeatureProvider : AudioFeatureProvider {
    private val noiseTerms = setOf(
        "official", "audio", "video", "music", "lyrics", "lyric", "visualizer",
        "remastered", "remaster", "version", "edit", "extended", "hd", "4k",
        "topic", "records", "record", "feat", "ft", "prod", "youtube"
    )

    override fun profile(track: CatalogTrack): SoundProfile {
        val terms = TOKEN_REGEX.findAll(track.title.lowercase())
            .map { it.value }
            .filter { it !in noiseTerms && it.any(Char::isLetter) }
            .toList()
        val counts = terms.groupingBy { it }.eachCount()
        val maxCount = counts.values.maxOrNull()?.coerceAtLeast(1) ?: 1
        val descriptors = counts.mapValues { (_, count) -> count.toDouble() / maxCount }
        return SoundProfile(descriptors = descriptors)
    }

    private val TOKEN_REGEX = Regex("[\\p{L}\\p{N}]{2,}")
}

internal data class RankedRecommendation(
    val track: CatalogTrack,
    val score: Double,
    val reason: String,
    val soundSimilarity: Double,
    val featureOrigin: FeatureOrigin
)

internal object RecommendationIntelligence {
    fun rank(
        candidates: List<CatalogTrack>,
        listening: List<ListeningBehavior>,
        recentTracks: List<CatalogTrack>,
        savedTracks: List<CatalogTrack>,
        dismissedUrls: Set<String> = emptySet(),
        provider: AudioFeatureProvider = MetadataSoundFeatureProvider,
        limit: Int = 30,
        nowMs: Long = System.currentTimeMillis()
    ): List<RankedRecommendation> {
        if (limit <= 0) return emptyList()
        val history = listening.sortedByDescending { it.lastPlayedAtMs }
        val weightedHistory = history.filter { it.listenedMs >= MIN_MEANINGFUL_LISTEN_MS }
        val profileWeights = weightedHistory.mapNotNull { event ->
            provider.profile(event.track)?.let { profile ->
                profile to listeningWeight(event, nowMs)
            }
        }.filter { it.second > MIN_WEIGHT }
        val totalProfileWeight = profileWeights.sumOf { it.second }
        val recentArtistWeights = recentTracks.mapNotNull { normalizeArtistName(it.artist) }
            .distinct().take(10).mapIndexed { index, artist -> artist to (10 - index) }.toMap()
        val savedArtists = savedTracks.mapNotNull { normalizeArtistName(it.artist) }.toSet()
        val seen = history.mapTo(hashSetOf()) { it.track.url }
        val uniqueCandidates = candidates.asSequence()
            .filter { it.url.isNotBlank() && it.url !in dismissedUrls }
            .distinctBy { it.url }
            .toList()
        val profiles = uniqueCandidates.associate { it.url to provider.profile(it) }
        val candidatesByUrl = uniqueCandidates.mapNotNull { track ->
            val sound = profiles[track.url] ?: return@mapNotNull null
            val artist = normalizeArtistName(track.artist)
            val artistAffinity = artist?.let {
                (recentArtistWeights[it] ?: 0) * 0.025 +
                    if (it in savedArtists) 0.20 else 0.0
            } ?: 0.0
            val similar = if (totalProfileWeight > 0.0) {
                profileWeights.sumOf { (profile, weight) ->
                    soundSimilarity(sound, profile) * weight
                } / totalProfileWeight
            } else 0.0
            val repeatPenalty = if (track.url in seen) 0.22 else 0.0
            val popularity = ln((track.viewCount ?: 0L).coerceAtLeast(0L).toDouble() + 1.0) / 100.0
            val score = similar.coerceIn(0.0, 1.0) * 0.58 + artistAffinity +
                popularity.coerceAtMost(0.12) - repeatPenalty
            val reason = when {
                sound.origin != FeatureOrigin.METADATA_INFERENCE && similar >= 0.55 -> "Similar sound"
                similar >= 0.35 -> "Related descriptors"
                artistAffinity >= 0.15 -> "From your listening"
                track.url !in seen -> "Fresh discovery"
                else -> "Explore"
            }
            RankedRecommendation(track, score, reason, similar, sound.origin)
        }.sortedByDescending { it.score }

        val remaining = candidatesByUrl.toMutableList()
        val output = mutableListOf<RankedRecommendation>()
        val artistCounts = mutableMapOf<String, Int>()
        while (remaining.isNotEmpty() && output.size < limit) {
            val next = remaining.maxByOrNull { candidate ->
                val artist = normalizeArtistName(candidate.track.artist)
                val artistPenalty = (artist?.let { artistCounts[it] } ?: 0) * 0.18
                val previous = output.lastOrNull()?.let { profiles[it.track.url] }
                val current = profiles[candidate.track.url]
                val transitionPenalty = if (previous != null && current != null) {
                    soundSimilarity(previous, current) * 0.12
                } else 0.0
                candidate.score - artistPenalty - transitionPenalty
            } ?: break
            remaining.remove(next)
            output += next
            normalizeArtistName(next.track.artist)?.let { artistCounts[it] = (artistCounts[it] ?: 0) + 1 }
        }
        return output
    }

    /**
     * Uses explicit completion and skip outcomes alongside listening depth. Replays add
     * a small bounded confidence boost, while recent behaviour decays with a 30-day
     * half-life so old habits do not permanently dominate current taste.
     */
    internal fun listeningWeight(event: ListeningBehavior, nowMs: Long): Double {
        val starts = event.playStarts.coerceAtLeast(1)
        val completionRate = (event.completions.toDouble() / starts).coerceIn(0.0, 1.0)
        val skipRate = (event.skips.toDouble() / starts).coerceIn(0.0, 1.0)
        val depth = event.completionRatio.coerceIn(0.0, 1.0)
        val engagement = maxOf(completionRate, depth)
        val replayConfidence = (ln(starts.toDouble() + 1.0) / ln(6.0)).coerceIn(0.0, 1.0)
        val ageMs = (nowMs - event.lastPlayedAtMs).coerceAtLeast(0L)
        val recency = 2.0.pow(-ageMs.toDouble() / THIRTY_DAYS_MS)
        return (0.15 + engagement * 0.85) *
            (1.0 - 0.85 * skipRate) *
            (1.0 + replayConfidence * 0.15) *
            recency
    }

    fun sequence(
        tracks: List<CatalogTrack>,
        provider: AudioFeatureProvider = MetadataSoundFeatureProvider
    ): List<CatalogTrack> {
        val remaining = tracks.distinctBy { it.url }.toMutableList()
        if (remaining.size < 3) return remaining
        val profiles = remaining.associate { it.url to provider.profile(it) }
        val result = mutableListOf(remaining.removeAt(0))
        val artistCounts = mutableMapOf<String, Int>()
        normalizeArtistName(result.first().artist)?.let { artistCounts[it] = 1 }
        while (remaining.isNotEmpty()) {
            val previous = profiles[result.last().url]
            val next = remaining.minByOrNull { candidate ->
                val profile = profiles[candidate.url]
                val similarity = if (previous != null && profile != null) {
                    soundSimilarity(previous, profile)
                } else 0.0
                val artist = normalizeArtistName(candidate.artist)
                val repeat = artist?.let { artistCounts[it] ?: 0 } ?: 0
                -similarity * 0.45 + repeat * 0.35
            } ?: break
            remaining.remove(next)
            result += next
            normalizeArtistName(next.artist)?.let { artistCounts[it] = (artistCounts[it] ?: 0) + 1 }
        }
        return result
    }

    internal fun soundSimilarity(a: SoundProfile, b: SoundProfile): Double {
        if (a.embedding.isNotEmpty() && b.embedding.isNotEmpty() &&
            a.embedding.size == b.embedding.size && a.modelVersion == b.modelVersion
        ) {
            return cosine(a.embedding, b.embedding)
        }
        return cosineSparse(a.descriptors, b.descriptors) *
            if (a.origin != FeatureOrigin.METADATA_INFERENCE && b.origin != FeatureOrigin.METADATA_INFERENCE) 1.0 else 0.55
    }

    private fun cosine(left: List<Double>, right: List<Double>): Double {
        if (left.isEmpty() || left.size != right.size ||
            left.any { !it.isFinite() } || right.any { !it.isFinite() }
        ) return 0.0
        var dot = 0.0
        var leftNorm = 0.0
        var rightNorm = 0.0
        left.indices.forEach { index ->
            dot += left[index] * right[index]
            leftNorm += left[index] * left[index]
            rightNorm += right[index] * right[index]
        }
        if (leftNorm <= 0.0 || rightNorm <= 0.0) return 0.0
        return (dot / (sqrt(leftNorm) * sqrt(rightNorm))).coerceIn(-1.0, 1.0).coerceAtLeast(0.0)
    }

    private fun cosineSparse(left: Map<String, Double>, right: Map<String, Double>): Double {
        if (left.isEmpty() || right.isEmpty() ||
            left.values.any { !it.isFinite() } || right.values.any { !it.isFinite() }
        ) return 0.0
        val dot = left.entries.sumOf { (key, value) -> value * (right[key] ?: 0.0) }
        val leftNorm = sqrt(left.values.sumOf { it * it })
        val rightNorm = sqrt(right.values.sumOf { it * it })
        if (leftNorm <= 0.0 || rightNorm <= 0.0) return 0.0
        return (dot / (leftNorm * rightNorm)).coerceIn(0.0, 1.0)
    }

    private const val MIN_MEANINGFUL_LISTEN_MS = 20_000L
    private const val MIN_WEIGHT = 1e-6
    private const val THIRTY_DAYS_MS = 30.0 * 24.0 * 60.0 * 60.0 * 1_000.0
}
