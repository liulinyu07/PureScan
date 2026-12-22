package com.purescan.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp

class DocAlignerPostprocessTest {

    private fun writeGaussianPeak(
        heatmap: FloatArray,
        channel: Int,
        hmW: Int,
        hmH: Int,
        cx: Float,
        cy: Float,
        peak: Float = 0.95f
    ) {
        val base = channel * hmW * hmH
        for (y in 0 until hmH) {
            for (x in 0 until hmW) {
                val dx = x - cx
                val dy = y - cy
                val v = peak * exp(-(dx * dx + dy * dy) / 6.0f)
                heatmap[base + y * hmW + x] = v
            }
        }
    }

    @Test
    fun decodeHeatmap_recoversSubPixelCornersFromGaussianPeaks() {
        val w = 128
        val h = 128
        val hm = FloatArray(4 * w * h)
        // Deliberately write corners in scrambled channel order
        writeGaussianPeak(hm, 0, w, h, cx = 108f, cy = 112f) // bottom-right
        writeGaussianPeak(hm, 1, w, h, cx = 20f, cy = 18f)   // top-left
        writeGaussianPeak(hm, 2, w, h, cx = 18f, cy = 108f)  // bottom-left
        writeGaussianPeak(hm, 3, w, h, cx = 106f, cy = 20f)  // top-right

        val quad = DocAlignerPostprocess.decodeHeatmap(hm, w, h, threshold = 0.25f)
        assertNotNull(quad)
        quad!!
        assertEquals(20f / w, quad.topLeft.x, 0.01f)
        assertEquals(18f / h, quad.topLeft.y, 0.01f)
        assertEquals(106f / w, quad.topRight.x, 0.01f)
        assertEquals(20f / h, quad.topRight.y, 0.01f)
        assertEquals(108f / w, quad.bottomRight.x, 0.01f)
        assertEquals(112f / h, quad.bottomRight.y, 0.01f)
        assertEquals(18f / w, quad.bottomLeft.x, 0.01f)
        assertEquals(108f / h, quad.bottomLeft.y, 0.01f)
    }

    @Test
    fun decodeHeatmap_rejectsBelowThreshold() {
        val hm = FloatArray(4 * 128 * 128)
        writeGaussianPeak(hm, 0, 128, 128, 20f, 20f, peak = 0.9f)
        writeGaussianPeak(hm, 1, 128, 128, 100f, 20f, peak = 0.9f)
        writeGaussianPeak(hm, 2, 128, 128, 100f, 100f, peak = 0.9f)
        writeGaussianPeak(hm, 3, 128, 128, 20f, 100f, peak = 0.1f) // below threshold

        assertNull(DocAlignerPostprocess.decodeHeatmap(hm, 128, 128, threshold = 0.25f))
    }

    @Test
    fun decodeHeatmap_rejectsDegenerateCollapsedQuad() {
        val hm = FloatArray(4 * 128 * 128)
        // All 4 peaks nearly collinear on y=64
        writeGaussianPeak(hm, 0, 128, 128, 20f, 64f)
        writeGaussianPeak(hm, 1, 128, 128, 50f, 64f)
        writeGaussianPeak(hm, 2, 128, 128, 80f, 64f)
        writeGaussianPeak(hm, 3, 128, 128, 110f, 64f)

        assertNull(DocAlignerPostprocess.decodeHeatmap(hm, 128, 128, threshold = 0.25f))
    }

    @Test
    fun lerpQuad_smoothsSmallMoveAndSnapsLargeJump() {
        val prev = QuadPoints(
            PointF2(0.1f, 0.1f),
            PointF2(0.9f, 0.1f),
            PointF2(0.9f, 0.9f),
            PointF2(0.1f, 0.9f)
        )
        val smallMove = QuadPoints(
            PointF2(0.15f, 0.1f),
            PointF2(0.9f, 0.1f),
            PointF2(0.9f, 0.9f),
            PointF2(0.1f, 0.9f)
        )
        val smoothed = DocAlignerPostprocess.lerpQuad(prev, smallMove, alpha = 0.4f, snapDist = 0.2f)
        assertEquals(0.12f, smoothed.topLeft.x, 0.001f)

        val largeJump = QuadPoints(
            PointF2(0.45f, 0.4f),
            PointF2(0.9f, 0.1f),
            PointF2(0.9f, 0.9f),
            PointF2(0.1f, 0.9f)
        )
        val snapped = DocAlignerPostprocess.lerpQuad(prev, largeJump, alpha = 0.4f, snapDist = 0.2f)
        assertEquals(0.45f, snapped.topLeft.x, 0.001f)
    }

    @Test
    fun mapFillCenter_mapsPortraitPreviewCroppingSidesOf4x3Frame() {
        // 300x400 frame (ratio 0.75) inside 1000x2000 portrait view (ratio 0.5)
        // scale = max(1000/300, 2000/400) = 5.0 -> scaled frame = 1500x2000, offsetX = -250
        val center = DocAlignerPostprocess.mapFillCenter(PointF2(0.5f, 0.5f), 300f, 400f, 1000f, 2000f)
        assertEquals(500f, center.x, 0.01f)
        assertEquals(1000f, center.y, 0.01f)

        val leftVisible = DocAlignerPostprocess.mapFillCenter(PointF2(0f, 0f), 300f, 400f, 1000f, 2000f)
        assertTrue(leftVisible.x < 0f)
        assertEquals(-250f, leftVisible.x, 0.01f)
        assertEquals(0f, leftVisible.y, 0.01f)
    }
}
