package com.virtualstage.service

import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

enum class FloatingSizePreset(val shortEdgeDp: Int) {
    SMALL(144),
    MEDIUM(196),
    LARGE(256);

    fun next(): FloatingSizePreset = when (this) {
        SMALL -> MEDIUM
        MEDIUM -> LARGE
        LARGE -> SMALL
    }
}

enum class ResizeCorner {
    BOTTOM_LEFT,
    BOTTOM_RIGHT
}

data class BoxSizePx(val width: Int, val height: Int)

data class WindowPos(val x: Int, val y: Int)

data class FreeformResizeResult(
    val box: BoxSizePx,
    val windowX: Int,
    val shortEdgeDp: Float,
    val overDragDp: Float = 0f
)

object FloatingPreviewMath {

    const val MIN_SHORT_EDGE_DP = 112f
    const val DEFAULT_SHORT_EDGE_DP = 196f
    const val MAX_WIDTH_FRACTION = 0.88f
    const val MAX_HEIGHT_FRACTION = 0.72f
    const val FULLSCREEN_OVERDRAG_ENTER_DP = 32f
    const val FULLSCREEN_OVERDRAG_EXIT_DP = 18f

    fun computeVideoBoxPx(
        displayW: Int,
        displayH: Int,
        preset: FloatingSizePreset,
        density: Float,
        screenW: Int,
        screenH: Int
    ): BoxSizePx = computeVideoBoxForShortEdgeDp(
        displayW = displayW,
        displayH = displayH,
        shortEdgeDp = preset.shortEdgeDp.toFloat(),
        density = density,
        screenW = screenW,
        screenH = screenH,
        topBarPx = 0,
        maxWidthFraction = 0.82f,
        maxHeightFraction = 0.58f
    )

    fun computeVideoBoxForShortEdgeDp(
        displayW: Int,
        displayH: Int,
        shortEdgeDp: Float,
        density: Float,
        screenW: Int,
        screenH: Int,
        topBarPx: Int = 0,
        maxWidthFraction: Float = MAX_WIDTH_FRACTION,
        maxHeightFraction: Float = MAX_HEIGHT_FRACTION
    ): BoxSizePx {
        val safeDensity = density.coerceAtLeast(1f)
        val w = if (displayW > 0 && displayH > 0) displayW else 9
        val h = if (displayW > 0 && displayH > 0) displayH else 16

        val clampedShortDp = shortEdgeDp.coerceAtLeast(MIN_SHORT_EDGE_DP)
        val shortTarget = clampedShortDp * safeDensity
        val scaleFromShort = if (w <= h) {
            shortTarget / w.toFloat()
        } else {
            shortTarget / h.toFloat()
        }

        var rawW = w * scaleFromShort
        var rawH = h * scaleFromShort

        val maxW = (screenW * maxWidthFraction).coerceAtLeast(120f * safeDensity)
        val maxH = (screenH * maxHeightFraction - topBarPx.coerceAtLeast(0)).coerceAtLeast(120f * safeDensity)
        val downScale = min(1f, min(maxW / rawW, maxH / rawH))
        rawW *= downScale
        rawH *= downScale

        val minPx = (72f * safeDensity).roundToInt()
        return BoxSizePx(
            width = rawW.roundToInt().coerceAtLeast(minPx),
            height = rawH.roundToInt().coerceAtLeast(minPx)
        )
    }

    fun computeCornerResize(
        corner: ResizeCorner,
        startX: Int,
        startBox: BoxSizePx,
        deltaX: Float,
        deltaY: Float,
        displayW: Int,
        displayH: Int,
        density: Float,
        screenW: Int,
        screenH: Int,
        topBarPx: Int,
        marginPx: Int
    ): FreeformResizeResult {
        val safeDensity = density.coerceAtLeast(1f)
        val growX = if (corner == ResizeCorner.BOTTOM_RIGHT) deltaX else -deltaX
        val growY = deltaY
        val sw = startBox.width.toFloat().coerceAtLeast(1f)
        val sh = startBox.height.toFloat().coerceAtLeast(1f)
        val denom = (sw * sw + sh * sh).coerceAtLeast(1f)
        val scale = (1f + (growX * sw + growY * sh) / denom).coerceAtLeast(0.25f)
        val candidateShortDp = (min(sw, sh) * scale) / safeDensity

        val newBox = computeVideoBoxForShortEdgeDp(
            displayW = displayW,
            displayH = displayH,
            shortEdgeDp = candidateShortDp,
            density = safeDensity,
            screenW = screenW,
            screenH = screenH,
            topBarPx = topBarPx
        )
        val effectiveShortDp = min(newBox.width, newBox.height) / safeDensity
        val candidateDiagPx = hypot(sw, sh) * scale
        val clampedDiagPx = hypot(newBox.width.toFloat(), newBox.height.toFloat())
        val overDragDp = ((candidateDiagPx - clampedDiagPx) / safeDensity).coerceAtLeast(0f)
        val rawX = if (corner == ResizeCorner.BOTTOM_RIGHT) {
            startX
        } else {
            startX + startBox.width - newBox.width
        }
        val maxX = (screenW - newBox.width - marginPx).coerceAtLeast(marginPx)
        return FreeformResizeResult(
            box = newBox,
            windowX = rawX.coerceIn(marginPx, maxX),
            shortEdgeDp = effectiveShortDp,
            overDragDp = overDragDp
        )
    }

    fun resolveFullscreenArmed(currentlyArmed: Boolean, overDragDp: Float): Boolean {
        if (!overDragDp.isFinite()) return false
        return if (currentlyArmed) {
            overDragDp >= FULLSCREEN_OVERDRAG_EXIT_DP
        } else {
            overDragDp >= FULLSCREEN_OVERDRAG_ENTER_DP
        }
    }

    fun clampWindowPosition(
        x: Int,
        y: Int,
        winW: Int,
        winH: Int,
        screenW: Int,
        screenH: Int,
        marginPx: Int
    ): WindowPos {
        val maxX = (screenW - winW - marginPx).coerceAtLeast(marginPx)
        val maxY = (screenH - winH - marginPx).coerceAtLeast(marginPx)
        return WindowPos(
            x = x.coerceIn(marginPx, maxX),
            y = y.coerceIn(marginPx, maxY)
        )
    }

    fun snapBubbleToEdge(
        x: Int,
        y: Int,
        bubblePx: Int,
        screenW: Int,
        screenH: Int,
        marginPx: Int
    ): WindowPos {
        val centerX = x + bubblePx * 0.5f
        val leftX = marginPx
        val rightX = (screenW - bubblePx - marginPx).coerceAtLeast(marginPx)
        val snappedX = if (centerX < screenW * 0.5f) leftX else rightX
        val maxY = (screenH - bubblePx - marginPx).coerceAtLeast(marginPx)
        return WindowPos(
            x = snappedX,
            y = y.coerceIn(marginPx, maxY)
        )
    }

    fun isDragGesture(dx: Float, dy: Float, touchSlopPx: Float): Boolean =
        dx * dx + dy * dy > touchSlopPx * touchSlopPx
}
