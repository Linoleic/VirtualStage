package com.virtualstage.service

/** Temporary interaction state, separate from the user's default for new previews. */
internal class FloatingPreviewTouchMode {
    var interactive: Boolean = DEFAULT_INTERACTIVE
        private set

    fun open(defaultInteractive: Boolean) {
        interactive = defaultInteractive
    }

    fun toggle() {
        interactive = !interactive
    }

    companion object {
        const val DEFAULT_INTERACTIVE = false
    }
}
