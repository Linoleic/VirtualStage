package com.virtualstage.ui

import kotlin.math.min

enum class FullscreenOrientation {
    UNSPECIFIED,
    SENSOR_LANDSCAPE,
    SENSOR_PORTRAIT
}

fun resolveFullscreenOrientation(
    isFullscreen: Boolean,
    displayW: Int,
    displayH: Int
): FullscreenOrientation {
    if (!isFullscreen || displayW <= 0 || displayH <= 0) {
        return FullscreenOrientation.UNSPECIFIED
    }
    return if (displayW > displayH) {
        FullscreenOrientation.SENSOR_LANDSCAPE
    } else {
        FullscreenOrientation.SENSOR_PORTRAIT
    }
}

enum class FullscreenBackAction {
    DISMISS_PREVIEW,
    COLLAPSE_CONTROLS,
    FORWARD_BACK_KEY
}

enum class PreviewOverlayState {
    NONE,
    STREAM_CLOSED,
    TASK_BACKGROUNDED,
    WAITING_FIRST_FRAME,
    PROTECTED_HINT
}

fun resolvePreviewOverlayState(
    streamClosed: Boolean,
    taskVisible: Boolean,
    hasFirstFrame: Boolean,
    likelyProtected: Boolean,
    paused: Boolean
): PreviewOverlayState = when {
    streamClosed -> PreviewOverlayState.STREAM_CLOSED
    !taskVisible -> PreviewOverlayState.TASK_BACKGROUNDED
    !hasFirstFrame -> PreviewOverlayState.WAITING_FIRST_FRAME
    likelyProtected && !paused -> PreviewOverlayState.PROTECTED_HINT
    else -> PreviewOverlayState.NONE
}

fun resolveDialogBackAction(
    isFullscreen: Boolean,
    streamClosed: Boolean,
    controlsExpanded: Boolean,
    taskVisible: Boolean = true
): FullscreenBackAction = when {
    !isFullscreen || streamClosed -> FullscreenBackAction.DISMISS_PREVIEW
    controlsExpanded -> FullscreenBackAction.COLLAPSE_CONTROLS
    !taskVisible -> FullscreenBackAction.DISMISS_PREVIEW
    else -> FullscreenBackAction.FORWARD_BACK_KEY
}

fun isDirectAsciiInput(text: String): Boolean =
    text.isNotEmpty() && text.all { it.code in 0x20..0x7E }

data class EdgeHandleAnchor(
    val snappedRight: Boolean,
    val verticalFraction: Float
)

object FullscreenEdgeHandleMath {
    const val DEFAULT_VERTICAL_FRACTION = 0.42f
    const val MIN_VERTICAL_FRACTION = 0.14f
    const val MAX_VERTICAL_FRACTION = 0.86f

    fun clampVerticalFraction(fraction: Float): Float {
        if (!fraction.isFinite()) return DEFAULT_VERTICAL_FRACTION
        return fraction.coerceIn(MIN_VERTICAL_FRACTION, MAX_VERTICAL_FRACTION)
    }

    fun snapAfterDrag(
        centerX: Float,
        centerY: Float,
        containerW: Float,
        containerH: Float,
        fallbackRight: Boolean = true
    ): EdgeHandleAnchor {
        val snappedRight = if (containerW > 0f && centerX.isFinite()) {
            centerX >= containerW * 0.5f
        } else {
            fallbackRight
        }
        val fraction = if (containerH > 0f && centerY.isFinite()) {
            clampVerticalFraction(centerY / containerH)
        } else {
            DEFAULT_VERTICAL_FRACTION
        }
        return EdgeHandleAnchor(snappedRight = snappedRight, verticalFraction = fraction)
    }

    fun computeHandleTopLeft(
        anchor: EdgeHandleAnchor,
        containerW: Float,
        containerH: Float,
        handleW: Float,
        handleH: Float,
        edgeInsetPx: Float = 0f
    ): Pair<Float, Float> {
        val maxX = (containerW - handleW - edgeInsetPx).coerceAtLeast(edgeInsetPx)
        val x = if (anchor.snappedRight) maxX else edgeInsetPx
        val maxY = (containerH - handleH).coerceAtLeast(0f)
        val centerY = containerH * clampVerticalFraction(anchor.verticalFraction)
        val y = (centerY - handleH * 0.5f).coerceIn(0f, maxY)
        return x to y
    }

    fun computeExpandedPanelTopLeft(
        anchor: EdgeHandleAnchor,
        containerW: Float,
        containerH: Float,
        panelW: Float,
        panelH: Float,
        marginPx: Float,
        horizontalMarginPx: Float = marginPx
    ): Pair<Float, Float> {
        val safeMarginY = marginPx.coerceAtLeast(0f)
        val safeMarginX = horizontalMarginPx.coerceAtLeast(0f)
        val minX = min(safeMarginX, (containerW - panelW).coerceAtLeast(0f) * 0.5f)
        val maxX = (containerW - panelW - minX).coerceAtLeast(minX)
        val rawX = if (anchor.snappedRight) maxX else minX
        val minY = min(safeMarginY, (containerH - panelH).coerceAtLeast(0f) * 0.5f)
        val maxY = (containerH - panelH - minY).coerceAtLeast(minY)
        val centerY = containerH * clampVerticalFraction(anchor.verticalFraction)
        val rawY = centerY - panelH * 0.5f
        return rawX.coerceIn(minX, maxX) to rawY.coerceIn(minY, maxY)
    }
}
