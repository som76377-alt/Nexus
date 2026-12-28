package com.nexus.music.catalog

import kotlin.math.ln
import kotlin.math.pow

/** Offline ranking metrics used by the recommendation benchmark and future in-app lab. */
internal data class RecommendationMetrics(
    val precisionAtK: Double,
    val ndcgAtK: Double,
    val distinctArtistRatio: Double,
    val uniqueTrackCount: Int
)

internal object RecommendationEvaluator {
    /**
     * Relevance labels are human judgments on a 0..3 scale. Missing labels are treated
     * as zero; callers must keep candidate sets and labels fixed when comparing rankers.
     */
    fun evaluate(
        ranked: List<CatalogTrack>,
        relevance: Map<String, Int>,
        k: Int = 10
    ): RecommendationMetrics {
        require(k > 0)
        val top = ranked.distinctBy { it.url }.take(k)
        if (top.isEmpty()) return RecommendationMetrics(0.0, 0.0, 0.0, 0)
        val gains = top.map { (relevance[it.url] ?: 0).coerceIn(0, 3) }
        val relevant = gains.count { it > 0 }
        val dcg = gains.withIndex().sumOf { (index, gain) ->
            (2.0.pow(gain.toDouble()) - 1.0) / (ln(index + 2.0) / ln(2.0))
        }
        val ideal = relevance.values.map { it.coerceIn(0, 3) }.sortedDescending().take(k)
        val idcg = ideal.withIndex().sumOf { (index, gain) ->
            (kotlin.math.pow(2.0, gain.toDouble()) - 1.0) / (ln(index + 2.0) / ln(2.0))
        }
        val artists = top.mapNotNull { normalizeArtistName(it.artist) }.toSet().size
        val artistBearingTracks = top.count { normalizeArtistName(it.artist) != null }
        return RecommendationMetrics(
            precisionAtK = relevant.toDouble() / k,
            ndcgAtK = if (idcg > 0.0) dcg / idcg else 0.0,
            distinctArtistRatio = if (artistBearingTracks > 0) artists.toDouble() / artistBearingTracks else 0.0,
            uniqueTrackCount = top.size
        )
    }

    fun pairwiseWinRate(wins: Int, losses: Int, ties: Int = 0): Double {
        val total = wins + losses + ties
        if (total <= 0) return 0.0
        return (wins + ties * 0.5) / total
    }
}
