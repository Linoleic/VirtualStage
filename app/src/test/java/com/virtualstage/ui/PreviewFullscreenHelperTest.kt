package com.virtualstage.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewFullscreenHelperTest {

    @Test
    fun resolveFullscreenOrientationMatchesDisplayAspect() {
        assertEquals(
            FullscreenOrientation.UNSPECIFIED,
            resolveFullscreenOrientation(isFullscreen = false, displayW = 1920, displayH = 1080)
        )
        assertEquals(
            FullscreenOrientation.UNSPECIFIED,
            resolveFullscreenOrientation(isFullscreen = true, displayW = 0, displayH = 1080)
        )
        assertEquals(
            FullscreenOrientation.UNSPECIFIED,
            resolveFullscreenOrientation(isFullscreen = true, displayW = 1080, displayH = 0)
        )
        assertEquals(
            FullscreenOrientation.SENSOR_LANDSCAPE,
            resolveFullscreenOrientation(isFullscreen = true, displayW = 1920, displayH = 1080)
        )
        assertEquals(
            FullscreenOrientation.SENSOR_PORTRAIT,
            resolveFullscreenOrientation(isFullscreen = true, displayW = 1080, displayH = 2400)
        )
        assertEquals(
            FullscreenOrientation.SENSOR_PORTRAIT,
            resolveFullscreenOrientation(isFullscreen = true, displayW = 1080, displayH = 1080)
        )
    }

    @Test
    fun resolveDialogBackActionFollowsStateMachine() {
        assertEquals(
            FullscreenBackAction.DISMISS_PREVIEW,
            resolveDialogBackAction(isFullscreen = false, streamClosed = false, controlsExpanded = false)
        )
        assertEquals(
            FullscreenBackAction.DISMISS_PREVIEW,
            resolveDialogBackAction(isFullscreen = false, streamClosed = false, controlsExpanded = true)
        )
        assertEquals(
            FullscreenBackAction.DISMISS_PREVIEW,
            resolveDialogBackAction(isFullscreen = true, streamClosed = true, controlsExpanded = false)
        )
        assertEquals(
            FullscreenBackAction.DISMISS_PREVIEW,
            resolveDialogBackAction(isFullscreen = true, streamClosed = true, controlsExpanded = true)
        )
        assertEquals(
            FullscreenBackAction.COLLAPSE_CONTROLS,
            resolveDialogBackAction(isFullscreen = true, streamClosed = false, controlsExpanded = true)
        )
        assertEquals(
            FullscreenBackAction.FORWARD_BACK_KEY,
            resolveDialogBackAction(isFullscreen = true, streamClosed = false, controlsExpanded = false)
        )
        assertEquals(
            FullscreenBackAction.DISMISS_PREVIEW,
            resolveDialogBackAction(
                isFullscreen = true,
                streamClosed = false,
                controlsExpanded = false,
                taskVisible = false
            )
        )
        assertEquals(
            FullscreenBackAction.COLLAPSE_CONTROLS,
            resolveDialogBackAction(
                isFullscreen = true,
                streamClosed = false,
                controlsExpanded = true,
                taskVisible = false
            )
        )
    }

    @Test
    fun resolvePreviewOverlayStateRespectsPriority() {
        assertEquals(
            PreviewOverlayState.STREAM_CLOSED,
            resolvePreviewOverlayState(
                streamClosed = true,
                taskVisible = false,
                hasFirstFrame = false,
                likelyProtected = true,
                paused = false
            )
        )
        assertEquals(
            PreviewOverlayState.TASK_BACKGROUNDED,
            resolvePreviewOverlayState(
                streamClosed = false,
                taskVisible = false,
                hasFirstFrame = false,
                likelyProtected = true,
                paused = false
            )
        )
        assertEquals(
            PreviewOverlayState.WAITING_FIRST_FRAME,
            resolvePreviewOverlayState(
                streamClosed = false,
                taskVisible = true,
                hasFirstFrame = false,
                likelyProtected = true,
                paused = false
            )
        )
        assertEquals(
            PreviewOverlayState.PROTECTED_HINT,
            resolvePreviewOverlayState(
                streamClosed = false,
                taskVisible = true,
                hasFirstFrame = true,
                likelyProtected = true,
                paused = false
            )
        )
        assertEquals(
            PreviewOverlayState.NONE,
            resolvePreviewOverlayState(
                streamClosed = false,
                taskVisible = true,
                hasFirstFrame = true,
                likelyProtected = true,
                paused = true
            )
        )
        assertEquals(
            PreviewOverlayState.NONE,
            resolvePreviewOverlayState(
                streamClosed = false,
                taskVisible = true,
                hasFirstFrame = true,
                likelyProtected = false,
                paused = false
            )
        )
    }

    @Test
    fun edgeHandleClampAndSnapBehavior() {
        assertEquals(
            FullscreenEdgeHandleMath.DEFAULT_VERTICAL_FRACTION,
            FullscreenEdgeHandleMath.clampVerticalFraction(Float.NaN),
            0.0001f
        )
        assertEquals(
            FullscreenEdgeHandleMath.DEFAULT_VERTICAL_FRACTION,
            FullscreenEdgeHandleMath.clampVerticalFraction(Float.POSITIVE_INFINITY),
            0.0001f
        )
        assertEquals(
            FullscreenEdgeHandleMath.MIN_VERTICAL_FRACTION,
            FullscreenEdgeHandleMath.clampVerticalFraction(-0.5f),
            0.0001f
        )
        assertEquals(
            FullscreenEdgeHandleMath.MAX_VERTICAL_FRACTION,
            FullscreenEdgeHandleMath.clampVerticalFraction(1.2f),
            0.0001f
        )

        val snappedLeft = FullscreenEdgeHandleMath.snapAfterDrag(
            centerX = 200f,
            centerY = 50f,
            containerW = 1000f,
            containerH = 2000f
        )
        assertFalse(snappedLeft.snappedRight)
        assertEquals(FullscreenEdgeHandleMath.MIN_VERTICAL_FRACTION, snappedLeft.verticalFraction, 0.0001f)

        val snappedRight = FullscreenEdgeHandleMath.snapAfterDrag(
            centerX = 500f,
            centerY = 1000f,
            containerW = 1000f,
            containerH = 2000f
        )
        assertTrue(snappedRight.snappedRight)
        assertEquals(0.5f, snappedRight.verticalFraction, 0.0001f)

        val snappedFallback = FullscreenEdgeHandleMath.snapAfterDrag(
            centerX = Float.NaN,
            centerY = Float.NaN,
            containerW = 0f,
            containerH = 0f,
            fallbackRight = false
        )
        assertFalse(snappedFallback.snappedRight)
        assertEquals(FullscreenEdgeHandleMath.DEFAULT_VERTICAL_FRACTION, snappedFallback.verticalFraction, 0.0001f)
    }

    @Test
    fun edgeHandleAndPanelCoordinatesStayInBounds() {
        val rightAnchor = EdgeHandleAnchor(snappedRight = true, verticalFraction = 0.5f)
        val (hx, hy) = FullscreenEdgeHandleMath.computeHandleTopLeft(
            anchor = rightAnchor,
            containerW = 1080f,
            containerH = 2400f,
            handleW = 52f,
            handleH = 128f,
            edgeInsetPx = 0f
        )
        assertEquals(1028f, hx, 0.001f)
        assertEquals(1136f, hy, 0.001f)

        val topLeftAnchor = EdgeHandleAnchor(snappedRight = false, verticalFraction = 0.0f)
        val (lx, ly) = FullscreenEdgeHandleMath.computeHandleTopLeft(
            anchor = topLeftAnchor,
            containerW = 1080f,
            containerH = 2400f,
            handleW = 52f,
            handleH = 128f,
            edgeInsetPx = 8f
        )
        assertEquals(8f, lx, 0.001f)
        assertTrue(ly >= 0f && ly <= 2272f)

        val (pxRight, pyBottom) = FullscreenEdgeHandleMath.computeExpandedPanelTopLeft(
            anchor = EdgeHandleAnchor(snappedRight = true, verticalFraction = 0.99f),
            containerW = 1080f,
            containerH = 2400f,
            panelW = 600f,
            panelH = 300f,
            marginPx = 32f
        )
        assertEquals(448f, pxRight, 0.001f)
        // Clamped vertical fraction is 0.86 -> center 2064, top 2064 - 150 = 1914 (within [32, 2068])
        assertEquals(1914f, pyBottom, 0.001f)

        val (pxLeft, pyTop) = FullscreenEdgeHandleMath.computeExpandedPanelTopLeft(
            anchor = EdgeHandleAnchor(snappedRight = false, verticalFraction = 0.01f),
            containerW = 1080f,
            containerH = 2400f,
            panelW = 600f,
            panelH = 300f,
            marginPx = 32f
        )
        assertEquals(32f, pxLeft, 0.001f)
        // Clamped vertical fraction is 0.14 -> center 336, top 336 - 150 = 186 (within [32, 2068])
        assertEquals(186f, pyTop, 0.001f)

        // Short landscape container where margin clamp triggers
        val (sxTop, syTop) = FullscreenEdgeHandleMath.computeExpandedPanelTopLeft(
            anchor = EdgeHandleAnchor(snappedRight = false, verticalFraction = 0.14f),
            containerW = 2400f,
            containerH = 1080f,
            panelW = 600f,
            panelH = 400f,
            marginPx = 32f
        )
        assertEquals(32f, sxTop, 0.001f)
        assertEquals(32f, syTop, 0.001f)

        val (sxBot, syBot) = FullscreenEdgeHandleMath.computeExpandedPanelTopLeft(
            anchor = EdgeHandleAnchor(snappedRight = true, verticalFraction = 0.86f),
            containerW = 2400f,
            containerH = 1080f,
            panelW = 600f,
            panelH = 400f,
            marginPx = 32f
        )
        assertEquals(1768f, sxBot, 0.001f)
        assertEquals(648f, syBot, 0.001f)

        // Separate horizontal margin clears the edge handle on both left and right edges
        val (hrx, hry) = FullscreenEdgeHandleMath.computeExpandedPanelTopLeft(
            anchor = EdgeHandleAnchor(snappedRight = true, verticalFraction = 0.5f),
            containerW = 2400f,
            containerH = 1080f,
            panelW = 600f,
            panelH = 300f,
            marginPx = 32f,
            horizontalMarginPx = 80f
        )
        assertEquals(1720f, hrx, 0.001f)
        assertEquals(390f, hry, 0.001f)

        val (hlx, hly) = FullscreenEdgeHandleMath.computeExpandedPanelTopLeft(
            anchor = EdgeHandleAnchor(snappedRight = false, verticalFraction = 0.5f),
            containerW = 2400f,
            containerH = 1080f,
            panelW = 600f,
            panelH = 300f,
            marginPx = 32f,
            horizontalMarginPx = 80f
        )
        assertEquals(80f, hlx, 0.001f)
        assertEquals(390f, hly, 0.001f)
    }

    @Test
    fun isDirectAsciiInputClassifiesCorrectly() {
        assertTrue(isDirectAsciiInput("hello world 123!@#"))
        assertFalse(isDirectAsciiInput(""))
        assertFalse(isDirectAsciiInput("你好"))
        assertFalse(isDirectAsciiInput("line1\nline2"))
    }
}
