package com.nexus.music.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomLayoutGeometryTest {
    @Test
    fun playerAndNavigationUseTheSingleDesignGapToken() {
        assertEquals(10, NexusUi.Spacing.bottomControlsGap)
    }

    @Test
    fun visiblePlayerAddsItsMeasuredHeightAndGapToScrollClearance() {
        val navigationOnly = BottomLayoutGeometry.contentBottomPadding(56, 30, 16)
        val withPlayer = BottomLayoutGeometry.contentBottomPadding(56 + 86 + 10, 30, 16)
        assertEquals(96, withPlayer - navigationOnly)
    }

    @Test
    fun bottomInsetMovesControlsAboveTheKeyboardWithoutLosingSystemBarClearance() {
        assertEquals(24, BottomLayoutGeometry.bottomInset(24, 0))
        assertEquals(320, BottomLayoutGeometry.bottomInset(24, 320))
        assertEquals(48, BottomLayoutGeometry.bottomInset(48, 32))
    }

    @Test
    fun dockWidthUsesSafeWindowAndSideInsets() {
        assertEquals(936, BottomLayoutGeometry.dockWidth(1080, 24, 24, 48, 960))
    }

    @Test
    fun dockWidthIsCappedOnLargeWindows() {
        assertEquals(320, BottomLayoutGeometry.dockWidth(1440, 0, 0, 16, 320))
    }

    @Test
    fun dockWidthNeverExceedsNarrowSafeWindow() {
        val width = BottomLayoutGeometry.dockWidth(300, 24, 24, 24, 320)
        assertEquals(204, width)
        assertTrue(width >= 0)
        assertTrue(width <= 300 - 24 - 24)
    }

    @Test
    fun contentClearanceUsesMeasuredStackAndBottomInset() {
        assertEquals(246, BottomLayoutGeometry.contentBottomPadding(180, 50, 16))
    }

    @Test
    fun contentClearanceNeverBecomesNegative() {
        assertEquals(0, BottomLayoutGeometry.contentBottomPadding(-1, -1, -1))
    }
}
