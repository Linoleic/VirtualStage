package com.virtualstage.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingPreviewTouchModeTest {
    @Test
    fun defaultStartsInDragMode() {
        val mode = FloatingPreviewTouchMode()
        mode.open(FloatingPreviewTouchMode.DEFAULT_INTERACTIVE)
        assertFalse(mode.interactive)
    }

    @Test
    fun optInEnablesTouchOnOpenButStillAllowsManualSwitching() {
        val mode = FloatingPreviewTouchMode()
        mode.open(defaultInteractive = true)
        assertTrue(mode.interactive)
        mode.toggle()
        assertFalse(mode.interactive)
        mode.toggle()
        assertTrue(mode.interactive)
    }

    @Test
    fun nextOpenUsesTheSettingInsteadOfThePreviousWindowMode() {
        val mode = FloatingPreviewTouchMode()
        mode.open(defaultInteractive = false)
        mode.toggle()
        assertTrue(mode.interactive)
        mode.open(defaultInteractive = false)
        assertFalse(mode.interactive)
        mode.open(defaultInteractive = true)
        assertTrue(mode.interactive)
    }

    @Test
    fun sameDisplayRestartPreservesToggledMode() {
        val mode = FloatingPreviewTouchMode()
        mode.syncForStart(defaultInteractive = false, overlayAdded = false, displayChanged = true)
        assertFalse(mode.interactive)
        mode.toggle()
        assertTrue(mode.interactive)

        mode.syncForStart(defaultInteractive = false, overlayAdded = true, displayChanged = false)
        assertTrue(mode.interactive)
    }

    @Test
    fun displayChangeOrFreshOverlayResetsToSetting() {
        val mode = FloatingPreviewTouchMode()
        mode.syncForStart(defaultInteractive = false, overlayAdded = false, displayChanged = true)
        mode.toggle()
        assertTrue(mode.interactive)

        mode.syncForStart(defaultInteractive = false, overlayAdded = true, displayChanged = true)
        assertFalse(mode.interactive)

        mode.toggle()
        assertTrue(mode.interactive)

        mode.syncForStart(defaultInteractive = false, overlayAdded = false, displayChanged = false)
        assertFalse(mode.interactive)
    }
}
