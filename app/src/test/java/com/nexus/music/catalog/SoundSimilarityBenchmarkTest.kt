package com.nexus.music.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SoundSimilarityBenchmarkTest {
    @Test
    fun reportsClassificationAndRankingMetricsFromHumanPairs() {
        val embeddings = mapOf(
            "a" to embedding(1.0, 0.0),
            "b" to embedding(0.9, 0.1),
            "c" to embedding(0.0, 1.0),
            "d" to embedding(0.1, 0.9)
        )
        val judgments = listOf(
            SoundPairJudgment("a", "b", true),
            SoundPairJudgment("c", "d", true),
            SoundPairJudgment("a", "c", false),
            SoundPairJudgment("b", "d", false)
        )

        val metrics = SoundSimilarityBenchmark.evaluate(embeddings, judgments, threshold = 0.8)

        assertEquals(4, metrics.coveredPairCount)
        assertEquals(1.0, metrics.coverage, 0.0)
        assertEquals(1.0, metrics.accuracy, 0.0)
        assertEquals(1.0, metrics.balancedAccuracy, 0.0)
        assertNotNull(metrics.rocAuc)
        assertEquals(1.0, metrics.rocAuc!!, 0.0)
    }

    @Test
    fun missingOrIncompatibleEmbeddingsReduceCoverageInsteadOfInventingScores() {
        val embeddings = mapOf(
            "a" to embedding(1.0, 0.0),
            "b" to embedding(0.9, 0.1),
            "c" to AudioEmbedding(listOf(1.0, 0.0, 0.0), "test", "1")
        )
        val judgments = listOf(
            SoundPairJudgment("a", "b", true),
            SoundPairJudgment("a", "missing", false),
            SoundPairJudgment("a", "c", false)
        )

        val metrics = SoundSimilarityBenchmark.evaluate(embeddings, judgments, threshold = 0.8)

        assertEquals(3, metrics.judgedPairCount)
        assertEquals(1, metrics.coveredPairCount)
        assertEquals(1.0 / 3.0, metrics.coverage, 0.0)
    }

    @Test
    fun rocAucIsUnavailableWhenOnlyOneJudgmentClassExists() {
        val metrics = SoundSimilarityBenchmark.evaluate(
            mapOf("a" to embedding(1.0, 0.0), "b" to embedding(0.9, 0.1)),
            listOf(SoundPairJudgment("a", "b", true)),
            threshold = 0.5
        )
        assertNull(metrics.rocAuc)
    }

    private fun embedding(x: Double, y: Double) =
        AudioEmbedding(listOf(x, y, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0), "test-model", "1")
}
