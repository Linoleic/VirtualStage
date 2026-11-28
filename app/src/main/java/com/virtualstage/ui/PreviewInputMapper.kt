package com.virtualstage.ui

import kotlin.math.min

data class MappedPoint(val x: Float, val y: Float)

object PreviewCoordinateMapper {
    fun mapPoint(
        touchX: Float,
        touchY: Float,
        containerW: Float,
        containerH: Float,
        displayW: Int,
        displayH: Int,
        clampToBounds: Boolean
    ): MappedPoint? {
        if (containerW <= 0f || containerH <= 0f || displayW <= 0 || displayH <= 0) {
            return null
        }
        val dw = displayW.toFloat()
        val dh = displayH.toFloat()
        val scale = min(containerW / dw, containerH / dh)
        if (scale <= 0f) return null

        val renderedW = dw * scale
        val renderedH = dh * scale
        val offsetX = (containerW - renderedW) * 0.5f
        val offsetY = (containerH - renderedH) * 0.5f

        val rawX = (touchX - offsetX) / scale
        val rawY = (touchY - offsetY) / scale

        if (!clampToBounds && (rawX < 0f || rawX >= dw || rawY < 0f || rawY >= dh)) {
            return null
        }

        val maxX = (displayW - 1).coerceAtLeast(0).toFloat()
        val maxY = (displayH - 1).coerceAtLeast(0).toFloat()
        return MappedPoint(
            x = rawX.coerceIn(0f, maxX),
            y = rawY.coerceIn(0f, maxY)
        )
    }
}

class PointerIdPool(private val maxPointers: Int = 10) {
    private val map = linkedMapOf<Long, Int>()

    fun acquire(composePointerId: Long): Int? {
        map[composePointerId]?.let { return it }
        if (map.size >= maxPointers) return null
        val used = map.values.toSet()
        for (candidate in 0 until maxPointers) {
            if (candidate !in used) {
                map[composePointerId] = candidate
                return candidate
            }
        }
        return null
    }

    fun get(composePointerId: Long): Int? = map[composePointerId]

    fun release(composePointerId: Long): Int? = map.remove(composePointerId)

    fun clear() {
        map.clear()
    }
}

object PreviewRotationHelper {
    fun uprightDegrees(surfaceRotation: Int): Float = when (surfaceRotation and 3) {
        1 -> -90f
        2 -> 180f
        3 -> 90f
        else -> 0f
    }

    fun isQuarterTurn(surfaceRotation: Int): Boolean {
        val r = surfaceRotation and 3
        return r == 1 || r == 3
    }

    fun computeTextureScale(viewW: Float, viewH: Float, surfaceRotation: Int): Pair<Float, Float> {
        if (!isQuarterTurn(surfaceRotation) || viewW <= 0f || viewH <= 0f) {
            return 1f to 1f
        }
        return (viewW / viewH) to (viewH / viewW)
    }
}
