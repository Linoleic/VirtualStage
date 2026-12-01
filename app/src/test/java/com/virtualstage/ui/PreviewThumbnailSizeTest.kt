package com.virtualstage.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewThumbnailSizeTest {

    @Test
    fun `computeThumbnailSizeDp handles placeholder landscape portrait and square`() {
        assertEquals(56 to 56, computeThumbnailSizeDp(0, 0))
        assertEquals(56 to 56, computeThumbnailSizeDp(-1, 100))
        assertEquals(84 to 56, computeThumbnailSizeDp(1920, 1080))
        assertEquals(84 to 56, computeThumbnailSizeDp(3048, 2032))
        assertEquals(52 to 70, computeThumbnailSizeDp(1080, 2400))
        assertEquals(52 to 70, computeThumbnailSizeDp(1000, 1000))
    }
}
