package com.phantomstage.daemon

import android.hardware.display.DisplayManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class VirtualDisplayPoolTest {

    @Test
    fun buildVirtualDisplayFlags_scalesByApiLevel() {
        val base = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
            (1 shl 6) or
            (1 shl 10)
        val api31 = base or (1 shl 11) or (1 shl 12)
        val api33 = api31 or (1 shl 14) or (1 shl 16)

        assertEquals(base, VirtualDisplayPool.buildVirtualDisplayFlags(30))
        assertEquals(api31, VirtualDisplayPool.buildVirtualDisplayFlags(31))
        assertEquals(api31, VirtualDisplayPool.buildVirtualDisplayFlags(32))
        assertEquals(api33, VirtualDisplayPool.buildVirtualDisplayFlags(33))
        assertEquals(api33, VirtualDisplayPool.buildVirtualDisplayFlags(34))
        assertNotEquals(base, api31)
        assertNotEquals(api31, api33)
    }
}
