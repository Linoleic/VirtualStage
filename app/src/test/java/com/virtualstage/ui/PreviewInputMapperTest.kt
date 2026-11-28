package com.virtualstage.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewInputMapperTest {

    @Test
    fun mapPoint_portraitFitWithHorizontalLetterbox() {
        // Container 1000x1000, display 500x1000 -> scale 1.0, rendered x in [250, 750)
        assertNull(PreviewCoordinateMapper.mapPoint(100f, 500f, 1000f, 1000f, 500, 1000, clampToBounds = false))

        val clamped = PreviewCoordinateMapper.mapPoint(100f, 500f, 1000f, 1000f, 500, 1000, clampToBounds = true)
        assertNotNull(clamped)
        assertEquals(0f, clamped!!.x, 0.01f)
        assertEquals(500f, clamped.y, 0.01f)

        val center = PreviewCoordinateMapper.mapPoint(500f, 500f, 1000f, 1000f, 500, 1000, clampToBounds = false)
        assertNotNull(center)
        assertEquals(250f, center!!.x, 0.01f)
        assertEquals(500f, center.y, 0.01f)
    }

    @Test
    fun mapPoint_landscapeFitWithVerticalLetterbox() {
        // Container 800x800, display 1600x800 -> scale 0.5, rendered y in [200, 600)
        assertNull(PreviewCoordinateMapper.mapPoint(400f, 100f, 800f, 800f, 1600, 800, clampToBounds = false))

        val topLeft = PreviewCoordinateMapper.mapPoint(0f, 200f, 800f, 800f, 1600, 800, clampToBounds = false)
        assertNotNull(topLeft)
        assertEquals(0f, topLeft!!.x, 0.01f)
        assertEquals(0f, topLeft.y, 0.01f)

        val bottomRightClamped = PreviewCoordinateMapper.mapPoint(900f, 750f, 800f, 800f, 1600, 800, clampToBounds = true)
        assertNotNull(bottomRightClamped)
        assertEquals(1599f, bottomRightClamped!!.x, 0.01f)
        assertEquals(799f, bottomRightClamped.y, 0.01f)
    }

    @Test
    fun pointerIdPool_acquiresReusesAndReleases() {
        val pool = PointerIdPool(maxPointers = 2)
        val a = pool.acquire(1001L)
        val b = pool.acquire(2002L)
        assertEquals(0, a)
        assertEquals(1, b)
        assertEquals(0, pool.acquire(1001L))
        assertNull(pool.acquire(3003L))

        assertEquals(0, pool.release(1001L))
        assertNull(pool.get(1001L))
        assertEquals(0, pool.acquire(3003L))

        pool.clear()
        assertNull(pool.get(2002L))
        assertNull(pool.get(3003L))
    }

    @Test
    fun previewRotationHelper_degreesAndTextureScale() {
        assertEquals(0f, PreviewRotationHelper.uprightDegrees(0), 0.01f)
        assertEquals(-90f, PreviewRotationHelper.uprightDegrees(1), 0.01f)
        assertEquals(180f, PreviewRotationHelper.uprightDegrees(2), 0.01f)
        assertEquals(90f, PreviewRotationHelper.uprightDegrees(3), 0.01f)

        assertFalse(PreviewRotationHelper.isQuarterTurn(0))
        assertTrue(PreviewRotationHelper.isQuarterTurn(1))
        assertFalse(PreviewRotationHelper.isQuarterTurn(2))
        assertTrue(PreviewRotationHelper.isQuarterTurn(3))

        val (sx0, sy0) = PreviewRotationHelper.computeTextureScale(1280f, 720f, 0)
        assertEquals(1f, sx0, 0.01f)
        assertEquals(1f, sy0, 0.01f)

        val (sx1, sy1) = PreviewRotationHelper.computeTextureScale(1280f, 720f, 1)
        assertEquals(1280f / 720f, sx1, 0.001f)
        assertEquals(720f / 1280f, sy1, 0.001f)
    }
}
