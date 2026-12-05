package com.nexus.music.ui

/**
 * Pure geometry shared by the bottom-controls layout and its regression tests.
 * All values are physical pixels supplied by the current window/layout.
 */
internal object BottomLayoutGeometry {
    fun dockWidth(
        availableWidthPx: Int,
        safeLeftPx: Int,
        safeRightPx: Int,
        sideInsetPx: Int,
        maxDockWidthPx: Int
    ): Int {
        val safeWidth = (
            availableWidthPx - safeLeftPx.coerceAtLeast(0) - safeRightPx.coerceAtLeast(0)
        ).coerceAtLeast(0)
        val horizontalInset = sideInsetPx.coerceAtLeast(0) * 2
        return (safeWidth - horizontalInset)
            .coerceAtLeast(0)
            .coerceAtMost(maxDockWidthPx.coerceAtLeast(0))
    }

    fun bottomInset(systemBarsBottomPx: Int, imeBottomPx: Int): Int =
        maxOf(systemBarsBottomPx.coerceAtLeast(0), imeBottomPx.coerceAtLeast(0))

    fun contentBottomPadding(
        controlsHeightPx: Int,
        bottomMarginPx: Int,
        extraClearancePx: Int
    ): Int = (
        controlsHeightPx.coerceAtLeast(0) +
            bottomMarginPx.coerceAtLeast(0) +
            extraClearancePx.coerceAtLeast(0)
        ).coerceAtLeast(0)
}
