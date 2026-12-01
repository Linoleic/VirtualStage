package com.virtualstage.service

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

data class BoxSizePx(val width: Int, val height: Int)

data class WindowPos(val x: Int, val y: Int)

object FloatingPreviewMath {

    fun computeVideoBoxPx(
        displayW: Int,
        displayH: Int,
        preset: FloatingSizePreset,
        density: Float,
        screenW: Int,
        screenH: Int
    ): BoxSizePx {
        val safeDensity = density.coerceAtLeast(1f)
        val w = if (displayW > 0 && displayH > 0) displayW else 9
        val h = if (displayW > 0 && displayH > 0) displayH else 16

        val shortTarget = preset.shortEdgeDp * safeDensity
        val scaleFromShort = if (w <= h) {
            shortTarget / w.toFloat()
        } else {
            shortTarget / h.toFloat()
        }

        var rawW = w * scaleFromShort
        var rawH = h * scaleFromShort

        val maxW = (screenW * 0.82f).coerceAtLeast(120f * safeDensity)
        val maxH = (screenH * 0.58f).coerceAtLeast(120f * safeDensity)
        val downScale = min(1f, min(maxW / rawW, maxH / rawH))
        rawW *= downScale
        rawH *= downScale

        val minPx = (72f * safeDensity).roundToInt()
        return BoxSizePx(
            width = rawW.roundToInt().coerceAtLeast(minPx),
            height = rawH.roundToInt().coerceAtLeast(minPx)
        )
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
