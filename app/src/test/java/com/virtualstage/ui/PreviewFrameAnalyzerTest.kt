package com.virtualstage.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewFrameAnalyzerTest {

    @Test
    fun isAllDarkArgbDetectsBlackAndNonBlackFrames() {
        assertFalse(PreviewFrameAnalyzer.isAllDarkArgb(intArrayOf()))

        val black = IntArray(16) { 0xFF000000.toInt() }
        assertTrue(PreviewFrameAnalyzer.isAllDarkArgb(black))

        val nearBlack = IntArray(16) { 0xFF020301.toInt() }
        assertTrue(PreviewFrameAnalyzer.isAllDarkArgb(nearBlack, threshold = 3))

        val withContent = IntArray(16) { 0xFF000000.toInt() }
        withContent[7] = 0xFF102030.toInt()
        assertFalse(PreviewFrameAnalyzer.isAllDarkArgb(withContent))

        val transparentBlack = IntArray(16) { 0x00000000 }
        assertFalse(PreviewFrameAnalyzer.isAllDarkArgb(transparentBlack))

        val semiTransparentDark = IntArray(16) { 0x40000000 }
        assertFalse(PreviewFrameAnalyzer.isAllDarkArgb(semiTransparentDark))
    }
}
