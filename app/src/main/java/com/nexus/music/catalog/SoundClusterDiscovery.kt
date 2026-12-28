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
        require(similarityThreshold.isFinite() && similarityThreshold in 0.0..1.0)
        require(minimumMembers >= 2)
        if (tracks.size < minimumMembers) return emptyList()

        val candidates = tracks.distinctBy { it.url }.mapNotNull { track ->
            provider.profile(track)?.takeIf { it.embedding.isNotEmpty() || it.descriptors.isNotEmpty() }
                ?.let { track to it }
        }.sortedBy { it.first.url }
        if (candidates.size < minimumMembers) return emptyList()

        // Complete-link assignment prevents a weak A~C pair from being grouped merely
        // because A~B and B~C are strong (the chaining failure of connected components).
        // Cluster count remains emergent; no category inventory or target count is used.
        val clusters = mutableListOf<MutableList<Pair<CatalogTrack, SoundProfile>>>()
        for (candidate in candidates) {
            var bestCluster: MutableList<Pair<CatalogTrack, SoundProfile>>? = null
            var bestFit = Double.NEGATIVE_INFINITY
            for (cluster in clusters) {
                val similarities = cluster.map { member ->
                    RecommendationIntelligence.soundSimilarity(candidate.second, member.second)
                }
                val fit = similarities.minOrNull() ?: continue
                if (fit >= similarityThreshold && fit > bestFit) {
                    bestFit = fit
                    bestCluster = cluster
                }
            }
            if (bestCluster == null) clusters += mutableListOf(candidate)
            else bestCluster += candidate
        }

        return clusters
            .filter { it.size >= minimumMembers }
            .map { members ->
                val profiles = members.map { it.second }
                val terms = profiles.flatMap { it.descriptors.entries }
                    .groupBy({ it.key }, { it.value })
                    .mapValues { (_, weights) -> weights.average() }
                    .entries.sortedByDescending { it.value }
                    .take(3).map { it.key }
                val label = terms.joinToString(" · ").ifBlank { "Sound pattern · ${members.size}" }
                val id = members.map { it.first.url }.sorted().joinToString("|").hashCode()
                    .toUInt().toString(16)
                val origins = profiles.map { it.origin }.distinct()
                val origin = origins.singleOrNull() ?: FeatureOrigin.METADATA_INFERENCE
                DiscoveredSoundCluster(id, label, terms, members.map { it.first }, origin)
            }
            .sortedWith(compareByDescending<DiscoveredSoundCluster> { it.tracks.size }.thenBy { it.label })
    }
}
