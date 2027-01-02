package com.nexus.music.catalog

import org.junit.Assert.assertEquals
import org.junit.Test

class RecommendationCardOrderTest {
    @Test
    fun restoresSingleDismissedCardAtItsOriginalPosition() {
        val visible = listOf("first", "second", "fourth")
        val restored = visible.toMutableList().apply {
            add(RecommendationCardOrder.insertionIndex(size, 2), "third")
        }
        assertEquals(listOf("first", "second", "third", "fourth"), restored)
    }

    @Test
    fun restoresMultipleDismissedCardsInOriginalOrder() {
        var visible = listOf("first", "third", "fifth")
        visible = visible.toMutableList().apply {
            add(RecommendationCardOrder.insertionIndex(size, 1), "second")
        }
        visible = visible.toMutableList().apply {
            add(RecommendationCardOrder.insertionIndex(size, 3), "fourth")
        }
        assertEquals(listOf("first", "second", "third", "fourth", "fifth"), visible)
    }

    @Test
    fun clampsRestorePositionWhenTheRowHasChanged() {
        assertEquals(0, RecommendationCardOrder.insertionIndex(0, 4))
        assertEquals(2, RecommendationCardOrder.insertionIndex(2, 9))
    }
}
