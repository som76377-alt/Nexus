package com.nexus.music.catalog

/**
 * Discovers the number and membership of sound clusters from the current candidate set.
 * No genre, mood, instrument, or audio-type taxonomy is predefined here.
 */
internal data class DiscoveredSoundCluster(
    val id: String,
    val label: String,
    val descriptorTerms: List<String>,
    val tracks: List<CatalogTrack>,
    val featureOrigin: FeatureOrigin
)

internal object SoundClusterDiscovery {
    fun discover(
        tracks: List<CatalogTrack>,
        provider: AudioFeatureProvider = MetadataSoundFeatureProvider,
        similarityThreshold: Double = 0.32,
        minimumMembers: Int = 2
    ): List<DiscoveredSoundCluster> {
        if (tracks.size < minimumMembers || minimumMembers < 2) return emptyList()
        val candidates = tracks.distinctBy { it.url }.mapNotNull { track ->
            provider.profile(track)?.takeIf { it.embedding.isNotEmpty() || it.descriptors.isNotEmpty() }
                ?.let { track to it }
        }
        if (candidates.size < minimumMembers) return emptyList()

        val parent = IntArray(candidates.size) { it }
        fun root(value: Int): Int {
            var current = value
            while (parent[current] != current) {
                parent[current] = parent[parent[current]]
                current = parent[current]
            }
            return current
        }
        fun union(a: Int, b: Int) {
            val ra = root(a)
            val rb = root(b)
            if (ra != rb) parent[rb] = ra
        }

        for (left in candidates.indices) {
            for (right in left + 1 until candidates.size) {
                val similarity = RecommendationIntelligence.soundSimilarity(
                    candidates[left].second,
                    candidates[right].second
                )
                if (similarity >= similarityThreshold) union(left, right)
            }
        }

        return candidates.indices
            .groupBy(::root)
            .values
            .filter { it.size >= minimumMembers }
            .map { indices ->
                val members = indices.map { candidates[it].first }
                val profiles = indices.map { candidates[it].second }
                val terms = profiles.flatMap { it.descriptors.entries }
                    .groupBy({ it.key }, { it.value })
                    .mapValues { (_, weights) -> weights.sum() }
                    .entries.sortedByDescending { it.value }
                    .take(3).map { it.key }
                val label = terms.joinToString(" · ").ifBlank { "Emerging sound" }
                val id = members.map { it.url }.sorted().joinToString("|").hashCode()
                    .toUInt().toString(16)
                val origin = if (profiles.all { it.origin == FeatureOrigin.AUDIO_MODEL }) {
                    FeatureOrigin.AUDIO_MODEL
                } else {
                    FeatureOrigin.METADATA_INFERENCE
                }
                DiscoveredSoundCluster(id, label, terms, members, origin)
            }
            .sortedWith(compareByDescending<DiscoveredSoundCluster> { it.tracks.size }.thenBy { it.label })
    }
}
