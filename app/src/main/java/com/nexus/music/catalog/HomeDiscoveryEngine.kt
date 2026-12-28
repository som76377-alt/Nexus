package com.nexus.music.catalog

import com.nexus.music.ui.HomeDiscoveryGroup
import kotlin.math.ln
import kotlin.random.Random

/**
 * On-device discovery planner. It starts with listener signals plus a small exploratory
 * seed set, then grows the plan from genuinely new artist names returned by catalogue searches.
 */
internal object HomeDiscoveryEngine {
    const val PAGE_SIZE = 5
    private const val INITIAL_PLAN_SIZE = 9
    private const val MAX_DYNAMIC_SHELVES = 40
    private const val ARTISTS_PER_EXPANSION = 4

    fun createInitialPlan(
        groups: List<HomeDiscoveryGroup>,
        recentTracks: List<CatalogTrack>,
        savedTracks: List<CatalogTrack>,
        memory: HomeDiscoveryMemory,
        seed: Long
    ): List<HomeShelfSpec> {
        val random = Random(seed)
        val artistSeeds = (savedTracks + recentTracks)
            .mapNotNull { track ->
                track.artist?.trim()?.takeIf { normalizeArtistName(it)?.let { key -> key !in memory.dislikedArtists } == true }
            }
            .distinctBy { normalizeArtistName(it) }
            .take(4)

        val tasteQueries = artistSeeds.flatMap { artist ->
            listOf(
                HomeShelfSpec(
                    id = "similar-${stableKey(artist)}",
                    title = "If you like $artist",
                    query = "artists similar to $artist music",
                    scope = YoutubeSearchScope.MUSIC_SONGS
                ),
                HomeShelfSpec(
                    id = "beyond-${stableKey(artist)}",
                    title = "Beyond $artist",
                    query = "songs like $artist by different artists",
                    scope = YoutubeSearchScope.MUSIC_SONGS
                )
            )
        }.shuffled(random)

        val categories = groups.flatMap { it.categories }
            .filterNot { category -> memory.dislikedArtists.any { it in category.query.lowercase() } }
            .shuffled(random)
        val exploration = categories.map { category ->
            HomeShelfSpec(
                id = "explore-${category.id}",
                title = "Explore ${category.label}",
                query = "${category.query} emerging artists",
                scope = category.scope
            )
        }

        val combined = mutableListOf<HomeShelfSpec>()
        var tasteIndex = 0
        var explorationIndex = 0
        while (combined.size < INITIAL_PLAN_SIZE &&
            (tasteIndex < tasteQueries.size || explorationIndex < exploration.size)
        ) {
            if (tasteIndex < tasteQueries.size && (combined.size % 5 < 3 || explorationIndex >= exploration.size)) {
                combined += tasteQueries[tasteIndex++]
            } else if (explorationIndex < exploration.size) {
                combined += exploration[explorationIndex++]
            } else {
                combined += tasteQueries[tasteIndex++]
            }
        }
        return combined.distinctBy { it.id }.take(INITIAL_PLAN_SIZE)
    }

    /** Turns search results into the next generation of artist shelves. */
    fun expandFromResults(
        results: List<CatalogTrack>,
        knownArtists: Set<String>,
        existingShelfIds: Set<String>,
        memory: HomeDiscoveryMemory,
        currentShelfCount: Int,
        seed: Long
    ): List<HomeShelfSpec> {
        val remaining = (MAX_DYNAMIC_SHELVES - currentShelfCount).coerceAtLeast(0)
        if (remaining == 0) return emptyList()
        val known = knownArtists.mapNotNull(::normalizeArtistName).toSet()
        val candidates = results.asSequence()
            .mapNotNull { it.artist?.trim()?.takeIf { name -> normalizeArtistName(name) != null } }
            .distinctBy(::normalizeArtistName)
            .filter { artist ->
                val key = normalizeArtistName(artist) ?: return@filter false
                key !in known && key !in memory.dislikedArtists
            }
            .toList()
            .shuffled(Random(seed))
            .take(minOf(ARTISTS_PER_EXPANSION, remaining))

        return candidates.mapNotNull { artist ->
            val id = "artist-${stableKey(artist)}"
            if (id in existingShelfIds) return@mapNotNull null
            HomeShelfSpec(
                id = id,
                title = "A new voice: $artist",
                query = "$artist official audio",
                scope = YoutubeSearchScope.MUSIC_SONGS
            )
        }
    }

    /**
     * Ranks catalogue candidates from local listener signals. This is deliberately a
     * metadata/taste ranker: it does not pretend to infer audio timbre or melody.
     * A future audio-embedding provider can contribute an additional independent score.
     */
    fun rankTracks(
        tracks: List<CatalogTrack>,
        memory: HomeDiscoveryMemory,
        recentTracks: List<CatalogTrack>,
        savedTracks: List<CatalogTrack>,
        seed: Long
    ): List<CatalogTrack> {
        val recentArtistWeights = recentTracks.asSequence()
            .mapNotNull { normalizeArtistName(it.artist) }
            .distinct()
            .take(12)
            .withIndex()
            .associate { it.value to (24 - it.index * 2).coerceAtLeast(2) }
        val savedArtists = savedTracks.mapNotNull { normalizeArtistName(it.artist) }.toSet()
        val savedUrls = savedTracks.mapTo(hashSetOf()) { it.url }

        val remaining = tracks.asSequence()
            .distinctBy { it.url }
            .filterNot { track ->
                track.url in memory.dismissedTrackUrls ||
                    normalizeArtistName(track.artist)?.let { it in memory.dislikedArtists } == true
            }
            .toMutableList()
        val artistCounts = mutableMapOf<String, Int>()
        val ranked = ArrayList<CatalogTrack>(remaining.size)

        fun score(track: CatalogTrack): Double {
            val artist = normalizeArtistName(track.artist)
            val played = artist?.let { memory.playedArtistWeights[it] ?: 0 } ?: 0
            val recent = artist?.let { recentArtistWeights[it] ?: 0 } ?: 0
            val savedArtist = if (artist != null && artist in savedArtists) 18 else 0
            val exactSaved = if (track.url in savedUrls) 28 else 0
            val terms = tasteTerms(track)
            val positiveTermAffinity = terms.sumOf { memory.likedTerms[it] ?: 0 } * 0.45
            val negativeTermAffinity = terms.sumOf { memory.dislikedTerms[it] ?: 0 } * 0.65
            val affinity = played * 1.8 + recent * 1.4 + savedArtist +
                positiveTermAffinity - negativeTermAffinity
            val novelty = if (track.url in memory.recommendedTrackUrls) -22 else 16
            val exploration = if (affinity < 3.0) 7 else 0
            val popularity = ln((track.viewCount ?: 0L).coerceAtLeast(0L).toDouble() + 1.0)
                .coerceAtMost(12.0) * 0.25
            val repetition = artist?.let { (artistCounts[it] ?: 0) * 80.0 } ?: 0.0
            val tieBreak = Random(seed xor track.url.hashCode().toLong()).nextDouble()
            return affinity + exactSaved + novelty + exploration + popularity - repetition + tieBreak
        }

        // Greedy selection lets the score penalize an artist after each pick, preventing
        // one artist from swallowing an entire recommendation rail.
        while (remaining.isNotEmpty()) {
            val bestIndex = remaining.indices.maxByOrNull { score(remaining[it]) } ?: break
            val next = remaining.removeAt(bestIndex)
            ranked += next
            normalizeArtistName(next.artist)?.let { artist ->
                artistCounts[artist] = (artistCounts[artist] ?: 0) + 1
            }
        }
        return ranked
    }

    private fun stableKey(value: String): String =
        value.trim().lowercase().hashCode().toUInt().toString(16)
}
