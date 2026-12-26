package com.virtualstage.ui

import android.graphics.Bitmap

object PreviewFrameAnalyzer {

    fun isAllDarkArgb(pixels: IntArray, threshold: Int = 3): Boolean {
        if (pixels.isEmpty()) return false
        for (px in pixels) {
            val a = (px ushr 24) and 0xFF
            if (a < 128) {
                return false
            }
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            if (r > threshold || g > threshold || b > threshold) {
                return false
            }
        }
        return true
    }

    fun isLikelyProtectedBlackFrame(bitmap: Bitmap, threshold: Int = 3): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0 || bitmap.isRecycled) return false
        val cols = minOf(8, w)
        val rows = minOf(8, h)
        val samples = IntArray(cols * rows)
        var idx = 0
        for (ry in 0 until rows) {
            val py = ((ry + 0.5f) * h / rows).toInt().coerceIn(0, h - 1)
            for (rx in 0 until cols) {
                val px = ((rx + 0.5f) * w / cols).toInt().coerceIn(0, w - 1)
                samples[idx++] = bitmap.getPixel(px, py)
            }
        }
        return isAllDarkArgb(samples, threshold)
    }
}
