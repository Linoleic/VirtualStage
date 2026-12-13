package com.virtualstage.service

import android.content.Context

internal object FloatingPreviewPreferences {
    const val FILE_NAME = "virtualstage_floating_prefs"
    private const val KEY_TOUCH_ON_OPEN = "touch_on_open"

    fun touchOnOpen(context: Context): Boolean =
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_TOUCH_ON_OPEN, FloatingPreviewTouchMode.DEFAULT_INTERACTIVE)

    fun setTouchOnOpen(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_TOUCH_ON_OPEN, enabled).apply()
    }
}
