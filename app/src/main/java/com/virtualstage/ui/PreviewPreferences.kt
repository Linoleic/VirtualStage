package com.virtualstage.ui

import android.content.Context

internal object PreviewPreferences {
    const val FILE_NAME = "virtualstage_preview_prefs"
    private const val KEY_FULLSCREEN_DEFAULT = "fullscreen_by_default"
    private const val KEY_HANDLE_SNAPPED_RIGHT = "edge_handle_snapped_right"
    private const val KEY_HANDLE_VERTICAL_FRACTION = "edge_handle_vertical_fraction"

    fun fullscreenByDefault(context: Context): Boolean =
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_FULLSCREEN_DEFAULT, false)

    fun setFullscreenByDefault(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_FULLSCREEN_DEFAULT, enabled)
            .apply()
    }

    fun handleSnappedRight(context: Context): Boolean =
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_HANDLE_SNAPPED_RIGHT, true)

    fun handleVerticalFraction(context: Context): Float {
        val raw = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .getFloat(KEY_HANDLE_VERTICAL_FRACTION, FullscreenEdgeHandleMath.DEFAULT_VERTICAL_FRACTION)
        return FullscreenEdgeHandleMath.clampVerticalFraction(raw)
    }

    fun saveHandlePosition(context: Context, snappedRight: Boolean, verticalFraction: Float) {
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HANDLE_SNAPPED_RIGHT, snappedRight)
            .putFloat(
                KEY_HANDLE_VERTICAL_FRACTION,
                FullscreenEdgeHandleMath.clampVerticalFraction(verticalFraction)
            )
            .apply()
    }
}
