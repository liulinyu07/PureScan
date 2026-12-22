package com.purescan.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuadGeometryTest {

    @Test
    fun orderCorners_sortsScrambledQuadCorrectly() {
        val scrambled = listOf(
            PointF2(0.88f, 0.91f), // bottomRight
            PointF2(0.12f, 0.85f), // bottomLeft
            PointF2(0.90f, 0.14f), // topRight
            PointF2(0.10f, 0.11f)  // topLeft
        )
        val ordered = QuadGeometry.orderCorners(scrambled)
        assertEquals(0.10f, ordered.topLeft.x, 0.0001f)
        assertEquals(0.11f, ordered.topLeft.y, 0.0001f)
        assertEquals(0.90f, ordered.topRight.x, 0.0001f)
        assertEquals(0.14f, ordered.topRight.y, 0.0001f)
        assertEquals(0.88f, ordered.bottomRight.x, 0.0001f)
        assertEquals(0.91f, ordered.bottomRight.y, 0.0001f)
        assertEquals(0.12f, ordered.bottomLeft.x, 0.0001f)
        assertEquals(0.85f, ordered.bottomLeft.y, 0.0001f)
    }

    @Test
    fun computeWarpedDimensions_clampsMaxEdgeKeepingAspect() {
        val quad = QuadPoints.fullImage()
        val (w, h) = QuadGeometry.computeWarpedDimensions(quad, 4000, 3000, maxEdge = 2000)
        assertEquals(2000, w)
        assertEquals(1500, h)
    }

    @Test
    fun computeIdCardA4Layout_preservesIsoRatioAndFitsWithoutOverlap() {
        val a4W = 1654
        val a4H = 2339
        val layout = QuadGeometry.computeIdCardA4Layout(a4W, a4H)
        val expectedRatio = 85.6f / 54.0f

        val frontRatio = layout.frontRect.width.toFloat() / layout.frontRect.height.toFloat()
        val backRatio = layout.backRect.width.toFloat() / layout.backRect.height.toFloat()

        assertEquals(expectedRatio, frontRatio, 0.02f)
        assertEquals(expectedRatio, backRatio, 0.02f)
        assertTrue(layout.frontRect.left > 0 && layout.frontRect.right < a4W)
        assertTrue(layout.frontRect.top > 0 && layout.backRect.bottom < a4H)
        assertTrue(layout.backRect.top > layout.frontRect.bottom)
    }

    @Test
    fun bitmapRectToPdfRect_flipsYAxisCorrectly() {
        // Box at very top-left of a 1000x2000 image drawn onto 500x1000 at (10, 20)
        val r = QuadGeometry.bitmapRectToPdfRect(
            boxLeft = 0f,
            boxTop = 0f,
            boxRight = 200f,
            boxBottom = 100f,
            imgW = 1000f,
            imgH = 2000f,
            drawX = 10f,
            drawY = 20f,
            drawW = 500f,
            drawH = 1000f
        )
        assertEquals(10f, r.x, 0.01f)
        assertEquals(100f, r.width, 0.01f)
        assertEquals(50f, r.height, 0.01f)
        assertEquals(970f, r.y, 0.01f)
    }

    @Test
    fun sanitizeFileName_removesIllegalCharacters() {
        val clean = QuadGeometry.sanitizeFileName("  合同/扫描:*?\"<>|2026  ")
        assertEquals("合同_扫描_2026", clean)
        assertEquals("fallback", QuadGeometry.sanitizeFileName("///", fallback = "fallback"))
    }
}
