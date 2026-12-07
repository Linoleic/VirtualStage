package com.virtualstage.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingPreviewMathTest {

    @Test
    fun computeVideoBoxPxPreservesAspectAndClamps() {
        val portrait = FloatingPreviewMath.computeVideoBoxPx(
            displayW = 1080,
            displayH = 2400,
            preset = FloatingSizePreset.MEDIUM,
            density = 2f,
            screenW = 1080,
            screenH = 2400
        )
        assertEquals(392, portrait.width)
        assertEquals(871, portrait.height)

        val landscape = FloatingPreviewMath.computeVideoBoxPx(
            displayW = 2400,
            displayH = 1080,
            preset = FloatingSizePreset.LARGE,
            density = 2f,
            screenW = 1080,
            screenH = 2400
        )
        assertTrue(landscape.width <= (1080 * 0.82f).toInt() + 1)
        assertTrue(landscape.width > landscape.height)

        val fallback = FloatingPreviewMath.computeVideoBoxPx(
            displayW = 0,
            displayH = 0,
            preset = FloatingSizePreset.SMALL,
            density = 2f,
            screenW = 1080,
            screenH = 2400
        )
        assertEquals(288, fallback.width)
        assertEquals(512, fallback.height)
    }

    @Test
    fun clampWindowPositionAndSnapBubble() {
        val clampedNeg = FloatingPreviewMath.clampWindowPosition(
            x = -50,
            y = -20,
            winW = 300,
            winH = 500,
            screenW = 1080,
            screenH = 2400,
            marginPx = 16
        )
        assertEquals(WindowPos(16, 16), clampedNeg)

        val clampedOverflow = FloatingPreviewMath.clampWindowPosition(
            x = 2000,
            y = 2500,
            winW = 300,
            winH = 500,
            screenW = 1080,
            screenH = 2400,
            marginPx = 16
        )
        assertEquals(WindowPos(764, 1884), clampedOverflow)

        val leftSnap = FloatingPreviewMath.snapBubbleToEdge(
            x = 200,
            y = 400,
            bubblePx = 104,
            screenW = 1080,
            screenH = 2400,
            marginPx = 20
        )
        assertEquals(WindowPos(20, 400), leftSnap)

        val rightSnap = FloatingPreviewMath.snapBubbleToEdge(
            x = 800,
            y = 3000,
            bubblePx = 104,
            screenW = 1080,
            screenH = 2400,
            marginPx = 20
        )
        assertEquals(WindowPos(956, 2276), rightSnap)
    }

    @Test
    fun dragGestureAndPresetCycle() {
        assertFalse(FloatingPreviewMath.isDragGesture(6f, 6f, 12f))
        assertTrue(FloatingPreviewMath.isDragGesture(10f, 10f, 12f))

        assertEquals(FloatingSizePreset.MEDIUM, FloatingSizePreset.SMALL.next())
        assertEquals(FloatingSizePreset.LARGE, FloatingSizePreset.MEDIUM.next())
        assertEquals(FloatingSizePreset.SMALL, FloatingSizePreset.LARGE.next())
    }

    @Test
    fun freeformShortEdgeClampsToMinAndMaxBounds() {
        val tooSmall = FloatingPreviewMath.computeVideoBoxForShortEdgeDp(
            displayW = 1080,
            displayH = 2400,
            shortEdgeDp = 40f,
            density = 2f,
            screenW = 1080,
            screenH = 2400,
            topBarPx = 70
        )
        assertEquals(224, tooSmall.width)

        val tooLarge = FloatingPreviewMath.computeVideoBoxForShortEdgeDp(
            displayW = 2400,
            displayH = 1080,
            shortEdgeDp = 900f,
            density = 2f,
            screenW = 1080,
            screenH = 2400,
            topBarPx = 70
        )
        assertTrue(tooLarge.width <= (1080 * FloatingPreviewMath.MAX_WIDTH_FRACTION).toInt() + 1)
    }

    @Test
    fun cornerResizeAnchorsOppositeEdgeAndScales() {
        val startBox = BoxSizePx(400, 700)
        val brGrow = FloatingPreviewMath.computeCornerResize(
            corner = ResizeCorner.BOTTOM_RIGHT,
            startX = 120,
            startBox = startBox,
            deltaX = 100f,
            deltaY = 175f,
            displayW = 1080,
            displayH = 1890,
            density = 2f,
            screenW = 1080,
            screenH = 2400,
            topBarPx = 70,
            marginPx = 16
        )
        assertEquals(120, brGrow.windowX)
        assertTrue(brGrow.box.width > startBox.width)
        assertTrue(brGrow.box.height > startBox.height)

        val blGrow = FloatingPreviewMath.computeCornerResize(
            corner = ResizeCorner.BOTTOM_LEFT,
            startX = 300,
            startBox = startBox,
            deltaX = -100f,
            deltaY = 175f,
            displayW = 1080,
            displayH = 1890,
            density = 2f,
            screenW = 1080,
            screenH = 2400,
            topBarPx = 70,
            marginPx = 16
        )
        assertEquals(300 + startBox.width, blGrow.windowX + blGrow.box.width)
        assertTrue(blGrow.box.width > startBox.width)
    }
}
