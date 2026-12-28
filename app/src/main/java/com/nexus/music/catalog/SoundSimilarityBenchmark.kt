package com.nexus.music.catalog

import kotlin.math.sqrt

/**
 * Offline acoustic-similarity evaluation over human-labelled clip pairs.
 *
 * Pair labels are judgments for a particular benchmark question ("would these clips
 * belong near each other by sound?"), not a product taxonomy or a genre inventory.
 * Missing/incompatible embeddings are counted as uncovered rather than guessed.
 */
internal data class SoundPairJudgment(
    val leftClipId: String,
    val rightClipId: String,
    val sameSound: Boolean
)

internal data class SoundSimilarityBenchmarkMetrics(
    val judgedPairCount: Int,
    val coveredPairCount: Int,
    val coverage: Double,
    val threshold: Double,
    val accuracy: Double,
    val precision: Double,
    val recall: Double,
    val specificity: Double,
    val balancedAccuracy: Double,
    val rocAuc: Double?
)

internal object SoundSimilarityBenchmark {
    private data class ScoredPair(val score: Double, val positive: Boolean)

    fun evaluate(
        embeddings: Map<String, AudioEmbedding>,
        judgments: List<SoundPairJudgment>,
        threshold: Double
    ): SoundSimilarityBenchmarkMetrics {
        require(threshold in 0.0..1.0) { "threshold must be between 0 and 1" }
        require(judgments.none { it.leftClipId.isBlank() || it.rightClipId.isBlank() })
        require(judgments.none { it.leftClipId == it.rightClipId }) {
            "a clip cannot be compared with itself"
        }

        val scored = judgments.mapNotNull { judgment ->
            val left = embeddings[judgment.leftClipId]?.takeIf(AudioEmbedding::isUsable)
                ?: return@mapNotNull null
            val right = embeddings[judgment.rightClipId]?.takeIf(AudioEmbedding::isUsable)
                ?: return@mapNotNull null
            if (left.values.size != right.values.size) return@mapNotNull null
            ScoredPair(cosine(left.values, right.values), judgment.sameSound)
        }

        val tp = scored.count { it.positive && it.score >= threshold }
        val fp = scored.count { !it.positive && it.score >= threshold }
        val tn = scored.count { !it.positive && it.score < threshold }
        val fn = scored.count { it.positive && it.score < threshold }
        val positives = tp + fn
        val negatives = tn + fp
        val precision = ratio(tp, tp + fp)
        val recall = ratio(tp, positives)
        val specificity = ratio(tn, negatives)

        return SoundSimilarityBenchmarkMetrics(
            judgedPairCount = judgments.size,
            coveredPairCount = scored.size,
            coverage = ratio(scored.size, judgments.size),
            threshold = threshold,
            accuracy = ratio(tp + tn, scored.size),
            precision = precision,
            recall = recall,
            specificity = specificity,
            balancedAccuracy = if (positives > 0 && negatives > 0) {
                (recall + specificity) / 2.0
            } else 0.0,
            rocAuc = rocAuc(scored)
        )
    }

    private fun cosine(left: List<Double>, right: List<Double>): Double {
        var dot = 0.0
        var leftNorm = 0.0
        var rightNorm = 0.0
        left.indices.forEach { index ->
            dot += left[index] * right[index]
            leftNorm += left[index] * left[index]
            rightNorm += right[index] * right[index]
        }
        if (leftNorm <= 0.0 || rightNorm <= 0.0) return 0.0
        return (dot / (sqrt(leftNorm) * sqrt(rightNorm))).coerceIn(0.0, 1.0)
    }

    /** Mann–Whitney formulation; tied scores receive average ranks. */
    private fun rocAuc(pairs: List<ScoredPair>): Double? {
        val positives = pairs.count { it.positive }
        val negatives = pairs.size - positives
        if (positives == 0 || negatives == 0) return null
        val sorted = pairs.sortedBy { it.score }
        var positiveRankSum = 0.0
        var index = 0
        while (index < sorted.size) {
            var end = index + 1
            while (end < sorted.size && sorted[end].score == sorted[index].score) end++
            val averageRank = ((index + 1) + end) / 2.0
            for (position in index until end) {
                if (sorted[position].positive) positiveRankSum += averageRank
            }
            index = end
        }
        return ((positiveRankSum - positives * (positives + 1) / 2.0) /
            (positives.toDouble() * negatives)).coerceIn(0.0, 1.0)
    }

    private fun ratio(numerator: Int, denominator: Int): Double =
        if (denominator == 0) 0.0 else numerator.toDouble() / denominator
}
