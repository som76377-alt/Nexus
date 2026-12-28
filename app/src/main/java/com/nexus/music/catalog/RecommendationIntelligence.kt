package com.nexus.music.catalog

import kotlin.math.abs
import kotlin.math.ln

/**
 * Compact, versioned feature contract for recommendation providers.
 *
 * A future licensed/offline audio model can implement AudioFeatureProvider and populate
 * measured features. The built-in provider below is deliberately labelled METADATA:
 * title/query words are not acoustic analysis and must never be presented as such.
 */
internal enum class FeatureOrigin { METADATA_INFERENCE, AUDIO_MODEL }

internal data class SoundProfile(
    val moods: Set<String> = emptySet(),
    val instruments: Set<String> = emptySet(),
    val textures: Set<String> = emptySet(),
    val vocalMode: String = "unknown",
    val energy: Double? = null,
    val tempoBpm: Double? = null,
    val origin: FeatureOrigin = FeatureOrigin.METADATA_INFERENCE,
    val modelVersion: String = "metadata-v1"
)

internal interface AudioFeatureProvider {
    fun profile(track: CatalogTrack): SoundProfile?
}

internal object MetadataSoundFeatureProvider : AudioFeatureProvider {
    private val vocab = mapOf(
        "ambient" to listOf("ambient", "atmosphere", "drone", "soundscape", "ethereal"),
        "cinematic" to listOf("cinematic", "orchestral", "score", "soundtrack", "epic"),
        "lofi" to listOf("lofi", "lo-fi", "chillhop", "study beats"),
        "calm" to listOf("calm", "peaceful", "relaxing", "sleep", "meditation"),
        "melancholic" to listOf("sad", "melancholic", "emotional", "nostalgic"),
        "uplifting" to listOf("uplifting", "happy", "hopeful", "feel good"),
        "dark" to listOf("dark", " ominous", "tense", "horror"),
        "dreamy" to listOf("dreamy", "dream", "soft", "floating")
    )
    private val instruments = mapOf(
        "piano" to listOf("piano", "keys", "keyboard"),
        "guitar" to listOf("guitar", "acoustic", "fingerstyle"),
        "strings" to listOf("strings", "violin", "cello", "orchestra"),
        "synth" to listOf("synth", "synthwave", "electronic", "synthesizer"),
        "percussion" to listOf("drum", "percussion", "beat", "rhythm"),
        "flute" to listOf("flute", "woodwind"),
        "voice" to listOf("vocal", "choir", "singer", "voice")
    )

    override fun profile(track: CatalogTrack): SoundProfile {
        val text = "${track.title} ${track.artist.orEmpty()}".lowercase()
        fun matches(dictionary: Map<String, List<String>>) =
            dictionary.filterValues { words -> words.any(text::contains) }.keys
        val vocal = when {
            listOf("instrumental", "no vocals", "without vocals", "bgm", "background music").any(text::contains) -> "instrumental"
            listOf("vocal", "lyrics", "singer", "feat.", " ft. ").any(text::contains) -> "vocal"
            else -> "unknown"
        }
        val energy = when {
            listOf("ambient", "sleep", "meditation", "calm", "soft piano").any(text::contains) -> 0.2
            listOf("lofi", "chill", "acoustic", "study").any(text::contains) -> 0.4
            listOf("dance", "edm", "workout", "metal", "hardstyle").any(text::contains) -> 0.85
            else -> null
        }
        return SoundProfile(
            moods = matches(vocab),
            instruments = matches(instruments),
            textures = buildSet {
                if (vocal == "instrumental") add("instrumental")
                if ("live" in text) add("live")
                if ("acoustic" in text) add("acoustic")
                if ("remix" in text) add("remix")
                if ("lofi" in text || "lo-fi" in text) add("lofi-production")
            },
            vocalMode = vocal,
            energy = energy
        )
    }
}

internal data class RankedRecommendation(
    val track: CatalogTrack,
    val score: Double,
    val reason: String,
    val soundSimilarity: Double,
    val featureOrigin: FeatureOrigin
)

internal object RecommendationIntelligence {
    /**
     * Multi-signal, diversity-aware ranking. Audio similarity is used only when the
     * provider supplies it; metadata inference has a lower ceiling and is labelled.
     */
    fun rank(
        candidates: List<CatalogTrack>,
        listening: List<ListeningBehavior>,
        recentTracks: List<CatalogTrack>,
        savedTracks: List<CatalogTrack>,
        dismissedUrls: Set<String> = emptySet(),
        provider: AudioFeatureProvider = MetadataSoundFeatureProvider,
        limit: Int = 30
    ): List<RankedRecommendation> {
        if (limit <= 0) return emptyList()
        val history = listening.sortedByDescending { it.lastPlayedAtMs }
        val weightedHistory = history.filter { it.listenedMs >= MIN_MEANINGFUL_LISTEN_MS }
        val profileWeights = weightedHistory.mapNotNull { event ->
            provider.profile(event.track)?.let { profile ->
                val completion = event.completionRatio
                val positive = (0.25 + completion * 0.75) * (1.0 + ln(event.listenedMs / 60_000.0 + 1.0) * 0.25)
                profile to positive
            }
        }
        val recentArtistWeights = recentTracks.mapNotNull { normalizeArtistName(it.artist) }
            .withIndex().associate { it.value to (10 - it.index.coerceAtMost(9)) }
        val savedArtists = savedTracks.mapNotNull { normalizeArtistName(it.artist) }.toSet()
        val seen = history.mapTo(hashSetOf()) { it.track.url }
        val candidatesByUrl = candidates.asSequence()
            .filter { it.url.isNotBlank() && it.url !in dismissedUrls }
            .distinctBy { it.url }
            .mapNotNull { track ->
                val sound = provider.profile(track) ?: return@mapNotNull null
                val artist = normalizeArtistName(track.artist)
                val artistAffinity = artist?.let {
                    (recentArtistWeights[it] ?: 0) * 0.025 +
                        if (it in savedArtists) 0.20 else 0.0
                } ?: 0.0
                val similar = profileWeights.maxOfOrNull { (profile, weight) ->
                    soundSimilarity(sound, profile) * weight
                } ?: 0.0
                val repeatPenalty = if (track.url in seen) 0.22 else 0.0
                val popularity = ln((track.viewCount ?: 0L).coerceAtLeast(0L).toDouble() + 1.0) / 100.0
                val modelBonus = if (sound.origin == FeatureOrigin.AUDIO_MODEL) 0.12 else 0.0
                val score = similar.coerceIn(0.0, 1.0) * 0.48 + artistAffinity +
                    popularity.coerceAtMost(0.12) + modelBonus - repeatPenalty
                val reason = when {
                    sound.origin == FeatureOrigin.AUDIO_MODEL && similar >= 0.55 -> "Similar sound"
                    similar >= 0.35 -> "Related mood & style"
                    artistAffinity >= 0.15 -> "From your listening"
                    track.url !in seen -> "Fresh discovery"
                    else -> "Explore"
                }
                RankedRecommendation(track, score, reason, similar, sound.origin)
            }.sortedByDescending { it.score }.toList()

        // Greedy reranking balances relevance with artist and inferred sound diversity.
        val remaining = candidatesByUrl.toMutableList()
        val output = mutableListOf<RankedRecommendation>()
        val artistCounts = mutableMapOf<String, Int>()
        while (remaining.isNotEmpty() && output.size < limit) {
            val next = remaining.maxByOrNull { candidate ->
                val artist = normalizeArtistName(candidate.track.artist)
                val artistPenalty = (artist?.let { artistCounts[it] } ?: 0) * 0.18
                val previous = output.lastOrNull()?.let { provider.profile(it.track) }
                val current = provider.profile(candidate.track)
                val transitionPenalty = if (previous != null && current != null) soundSimilarity(previous, current) * 0.12 else 0.0
                candidate.score - artistPenalty - transitionPenalty
            } ?: break
            remaining.remove(next)
            output += next
            normalizeArtistName(next.track.artist)?.let { artistCounts[it] = (artistCounts[it] ?: 0) + 1 }
        }
        return output
    }

    /** Creates a coherent listening order while avoiding long same-artist runs. */
    fun sequence(
        tracks: List<CatalogTrack>,
        provider: AudioFeatureProvider = MetadataSoundFeatureProvider
    ): List<CatalogTrack> {
        val remaining = tracks.distinctBy { it.url }.toMutableList()
        if (remaining.size < 3) return remaining
        val result = mutableListOf(remaining.removeAt(0))
        val artistCounts = mutableMapOf<String, Int>()
        normalizeArtistName(result.first().artist)?.let { artistCounts[it] = 1 }
        while (remaining.isNotEmpty()) {
            val previous = provider.profile(result.last())
            val next = remaining.minByOrNull { candidate ->
                val profile = provider.profile(candidate)
                val similarity = if (previous != null && profile != null) soundSimilarity(previous, profile) else 0.0
                val artist = normalizeArtistName(candidate.artist)
                val repeat = artist?.let { artistCounts[it] ?: 0 } ?: 0
                abs((previous?.energy ?: 0.5) - (profile?.energy ?: 0.5)) * 0.25 -
                    similarity * 0.45 + repeat * 0.35
            } ?: break
            remaining.remove(next)
            result += next
            normalizeArtistName(next.artist)?.let { artistCounts[it] = (artistCounts[it] ?: 0) + 1 }
        }
        return result
    }

    internal fun soundSimilarity(a: SoundProfile, b: SoundProfile): Double {
        fun overlap(left: Set<String>, right: Set<String>): Double {
            if (left.isEmpty() || right.isEmpty()) return 0.0
            return left.intersect(right).size.toDouble() / left.union(right).size
        }
        val mood = overlap(a.moods, b.moods)
        val instruments = overlap(a.instruments, b.instruments)
        val texture = overlap(a.textures, b.textures)
        val vocal = if (a.vocalMode == "unknown" || b.vocalMode == "unknown") 0.0
            else if (a.vocalMode == b.vocalMode) 1.0 else 0.0
        val energy = if (a.energy != null && b.energy != null) 1.0 - abs(a.energy - b.energy) else 0.0
        val measured = a.origin == FeatureOrigin.AUDIO_MODEL && b.origin == FeatureOrigin.AUDIO_MODEL
        val weighted = mood * 0.30 + instruments * 0.25 + texture * 0.20 + vocal * 0.15 + energy * 0.10
        return if (measured) weighted else weighted * 0.55
    }

    private const val MIN_MEANINGFUL_LISTEN_MS = 20_000L
}
