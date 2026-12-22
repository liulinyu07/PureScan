package com.purescan.app.engine

import org.fairscan.imageprocessing.Point as FairPoint
import org.fairscan.imageprocessing.ImageSize
import org.fairscan.imageprocessing.createQuad
import org.fairscan.imageprocessing.estimateRealDimensions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FairScanIntegrationTest {

    @Test
    fun fairScanQuad_ordersConvexPolygonAndRotatesCorrectly() {
        val scrambled = listOf(
            FairPoint(800.0, 900.0),
            FairPoint(100.0, 100.0),
            FairPoint(120.0, 880.0),
            FairPoint(780.0, 120.0)
        )
        val quad = createQuad(scrambled)
        assertTrue(quad.isConvex())

        val rotated = quad.rotate90(1, ImageSize(1000, 1000))
        assertTrue(rotated.isConvex())

        // Concave quad must fail convexity check
        val concave = org.fairscan.imageprocessing.Quad(
            topLeft = FairPoint(0.0, 0.0),
            topRight = FairPoint(100.0, 0.0),
            bottomRight = FairPoint(20.0, 20.0),
            bottomLeft = FairPoint(0.0, 100.0)
        )
        assertFalse(concave.isConvex())
    }

    @Test
    fun estimateRealDimensions_returnsPositiveSensibleRatioForTiltedPage() {
        val tilted = org.fairscan.imageprocessing.Quad(
            topLeft = FairPoint(300.0, 250.0),
            topRight = FairPoint(700.0, 250.0),
            bottomRight = FairPoint(850.0, 900.0),
            bottomLeft = FairPoint(150.0, 900.0)
        )
        val dims = estimateRealDimensions(tilted, imageWidth = 1000, imageHeight = 1200, opticalMeasures = null)
        assertTrue("Expected positive aspect ratio, got ${dims.aspectRatio}", dims.aspectRatio > 0.5 && dims.aspectRatio < 3.0)
    }

    @Test
    fun estimateRealDimensions_fallsBackCleanlyForFrontoParallelRectangle() {
        val rect = org.fairscan.imageprocessing.Quad(
            topLeft = FairPoint(100.0, 100.0),
            topRight = FairPoint(500.0, 100.0),
            bottomRight = FairPoint(500.0, 700.0),
            bottomLeft = FairPoint(100.0, 700.0)
        )
        val dims = estimateRealDimensions(rect, imageWidth = 600, imageHeight = 800, opticalMeasures = null)
        assertEquals(1.5, dims.aspectRatio, 0.01)
    }
}
