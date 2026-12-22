package com.purescan.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveQuadTrackerTest {

    private val baseQuad = QuadPoints(
        PointF2(0.15f, 0.15f),
        PointF2(0.85f, 0.15f),
        PointF2(0.85f, 0.85f),
        PointF2(0.15f, 0.85f)
    )

    @Test
    fun update_requiresTwoCloseFramesForInitialLock() {
        val tracker = LiveQuadTracker(lockDistance = 0.07f, holdDurationMs = 750L)

        // Single detection does not lock (suppresses one-frame noise)
        assertNull(tracker.update(baseQuad, nowMs = 1000L))

        // Second close frame locks immediately
        val nearQuad = baseQuad.copy(topLeft = PointF2(0.17f, 0.16f))
        assertEquals(nearQuad, tracker.update(nearQuad, nowMs = 1040L))
    }

    @Test
    fun update_holdsLockedQuadAcrossShakeDropoutsAndExpiresAfterHoldDuration() {
        val tracker = LiveQuadTracker(lockDistance = 0.07f, holdDurationMs = 750L)
        assertNull(tracker.update(baseQuad, nowMs = 1000L))
        assertNotNull(tracker.update(baseQuad, nowMs = 1030L))

        // Brief motion-blur dropouts within 750ms must keep returning the locked quad!
        assertEquals(baseQuad, tracker.update(null, nowMs = 1200L))
        assertEquals(baseQuad, tracker.update(null, nowMs = 1750L))

        // Detection resumes before timeout -> immediately tracks fast movement
        val movedQuad = QuadPoints(
            PointF2(0.30f, 0.25f),
            PointF2(0.92f, 0.25f),
            PointF2(0.92f, 0.90f),
            PointF2(0.30f, 0.90f)
        )
        assertEquals(movedQuad, tracker.update(movedQuad, nowMs = 1770L))

        // Prolonged absence > 750ms finally drops lock
        assertEquals(movedQuad, tracker.update(null, nowMs = 2400L))
        assertNull(tracker.update(null, nowMs = 2600L))
    }

    @Test
    fun rotateNormalizedQuad_handlesAllCardinalOrientations() {
        val asym = QuadPoints(
            PointF2(0.1f, 0.2f),
            PointF2(0.7f, 0.2f),
            PointF2(0.7f, 0.9f),
            PointF2(0.1f, 0.9f)
        )
        val r0 = LiveQuadTracker.rotateNormalizedQuad(asym, 0)
        assertEquals(0.1f, r0.topLeft.x, 0.001f)
        assertEquals(0.2f, r0.topLeft.y, 0.001f)

        // 90° CW: (x,y) -> (1-y, x)
        val r90 = LiveQuadTracker.rotateNormalizedQuad(asym, 90)
        assertEquals(0.1f, r90.topLeft.x, 0.001f)
        assertEquals(0.1f, r90.topLeft.y, 0.001f)
        assertEquals(0.8f, r90.bottomRight.x, 0.001f)
        assertEquals(0.7f, r90.bottomRight.y, 0.001f)

        // 180°: (x,y) -> (1-x, 1-y)
        val r180 = LiveQuadTracker.rotateNormalizedQuad(asym, 180)
        assertEquals(0.3f, r180.topLeft.x, 0.001f)
        assertEquals(0.1f, r180.topLeft.y, 0.001f)

        // 270°: (x,y) -> (y, 1-x)
        val r270 = LiveQuadTracker.rotateNormalizedQuad(asym, 270)
        assertEquals(0.2f, r270.topLeft.x, 0.001f)
        assertEquals(0.3f, r270.topLeft.y, 0.001f)
    }

    @Test
    fun mapFillCenter_mapsPortraitPreviewCroppingSides() {
        val center = LiveQuadTracker.mapFillCenter(PointF2(0.5f, 0.5f), 480f, 640f, 1080f, 2400f)
        assertEquals(540f, center.x, 0.01f)
        assertEquals(1200f, center.y, 0.01f)

        val origin = LiveQuadTracker.mapFillCenter(PointF2(0f, 0f), 480f, 640f, 1080f, 2400f)
        assertTrue(origin.x < 0f)
        assertEquals(0f, origin.y, 0.01f)
    }
}
