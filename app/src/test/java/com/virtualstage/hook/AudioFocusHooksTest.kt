package com.virtualstage.hook

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFocusHooksTest {

    @Test
    fun shouldBlockFocus_respectsUidStagedMutedAndGlobalState() {
        val staged = setOf(10200, 10201)
        val muted = setOf(10200)

        // Non-app UIDs are never blocked
        assertFalse(AudioFocusHooks.shouldBlockFocus(1000, staged, muted, globalMuteEnabled = true))
        // Non-staged apps are never blocked
        assertFalse(AudioFocusHooks.shouldBlockFocus(10300, staged, muted, globalMuteEnabled = true))
        // Explicitly muted staged app is blocked
        assertTrue(AudioFocusHooks.shouldBlockFocus(10200, staged, muted, globalMuteEnabled = false))
        // Manually unmuted staged app is NOT blocked when muted settings are synced
        assertFalse(AudioFocusHooks.shouldBlockFocus(10201, staged, muted, globalMuteEnabled = true, hasMutedSettingSynced = true))
        // Newly staged app during pre-sync grace window with global mute enabled IS blocked
        assertTrue(AudioFocusHooks.shouldBlockFocus(10201, staged, emptySet(), globalMuteEnabled = true, hasMutedSettingSynced = false))
    }
}
