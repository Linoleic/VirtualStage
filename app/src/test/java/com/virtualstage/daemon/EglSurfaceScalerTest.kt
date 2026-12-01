package com.virtualstage.daemon

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EglSurfaceScalerTest {

    @Test
    fun `shouldUseBoxFilter enables for tablet and phone large downscales`() {
        assertTrue(EglSurfaceScaler.shouldUseBoxFilter(3048, 2032, 1280, 848))
        assertTrue(EglSurfaceScaler.shouldUseBoxFilter(1080, 2400, 576, 1280))
    }

    @Test
    fun `shouldUseBoxFilter disables for native mild downscale upscale or invalid dst`() {
        assertFalse(EglSurfaceScaler.shouldUseBoxFilter(1080, 2400, 1080, 2400))
        assertFalse(EglSurfaceScaler.shouldUseBoxFilter(1500, 1000, 1000, 667))
        assertFalse(EglSurfaceScaler.shouldUseBoxFilter(720, 1280, 1080, 1920))
        assertFalse(EglSurfaceScaler.shouldUseBoxFilter(1080, 2400, 0, 1280))
        assertFalse(EglSurfaceScaler.shouldUseBoxFilter(1080, 2400, 1080, -1))
    }
}
