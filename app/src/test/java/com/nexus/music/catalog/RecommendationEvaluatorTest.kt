package com.nexus.music.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendationEvaluatorTest {
    @Test
    fun ndcgRewardsRelevantTracksAtTheTop() {
        val relevant = track("relevant", "Artist A")
        val irrelevant = track("irrelevant", "Artist B")
        val labels = mapOf(relevant.url to 3, irrelevant.url to 0)
        val best = RecommendationEvaluator.evaluate(listOf(relevant, irrelevant), labels, 2)
        val worst = RecommendationEvaluator.evaluate(listOf(irrelevant, relevant), labels, 2)
        assertTrue(best.ndcgAtK > worst.ndcgAtK)
        assertEquals(0.5, best.precisionAtK, 0.0)
    }

    @Test
    fun pairwiseWinRateCountsTiesAsHalf() {
        assertEquals(0.75, RecommendationEvaluator.pairwiseWinRate(2, 0, 2), 0.0)
        assertEquals(0.0, RecommendationEvaluator.pairwiseWinRate(0, 0), 0.0)
    }

    private fun track(id: String, artist: String) = CatalogTrack(
        url = "https://www.youtube.com/watch?v=$id",
        title = id,
        artist = artist,
        thumbnailUrl = null,
        durationSeconds = 120L,
        viewCount = null
    )
}
