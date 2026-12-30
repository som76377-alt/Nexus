package com.nexus.music.catalog

/** Keeps a removed Home card's original insertion point valid during an in-place restore. */
internal object RecommendationCardOrder {
    fun insertionIndex(currentSize: Int, originalIndex: Int): Int =
        originalIndex.coerceIn(0, currentSize)
}
