package com.purescan.app.engine

import kotlin.math.hypot
import kotlin.math.max

/**
 * Shake-resistant live document quad tracker and coordinate utilities.
 * Pure Kotlin (no Android/OpenCV dependencies) so JVM unit tests run directly.
 *
 * Design:
 * - Zero bitmap rotation: only the 4 detected corner points are rotated to display orientation.
 * - Initial lock requires 2 consecutive close frames to suppress single-frame false positives.
 * - Once locked, tracks fast movement continuously AND holds the last valid quad for
 *   [holdDurationMs] across brief motion-blur dropouts so hand shake never makes the box vanish.
 */
class LiveQuadTracker(
    private val lockDistance: Float = 0.07f,
    private val holdDurationMs: Long = 750L
) {
    private var lastRawQuad: QuadPoints? = null
    private var lockedQuad: QuadPoints? = null
    private var lastValidMs: Long = 0L

    fun update(rawQuad: QuadPoints?, nowMs: Long): QuadPoints? {
        if (rawQuad != null) {
            val prevRaw = lastRawQuad
            lastRawQuad = rawQuad
            lastValidMs = nowMs

            if (lockedQuad != null) {
                lockedQuad = rawQuad
                return rawQuad
            }

            if (prevRaw != null && maxCornerDistance(prevRaw, rawQuad) < lockDistance) {
                lockedQuad = rawQuad
                return rawQuad
            }
            return null
        }

        // Transient miss (e.g. slight hand shake or motion blur frame): hold locked quad
        val held = lockedQuad
        if (held != null && nowMs - lastValidMs <= holdDurationMs) {
            return held
        }

        lastRawQuad = null
        lockedQuad = null
        return null
    }

    fun reset() {
        lastRawQuad = null
        lockedQuad = null
        lastValidMs = 0L
    }

    companion object {
        /**
         * Rotates normalized [0..1] quadrilateral points by camera sensor `rotationDegrees`
         * (0, 90, 180, 270 clockwise) and re-orders into TL, TR, BR, BL.
         */
        fun rotateNormalizedQuad(quad: QuadPoints, rotationDegrees: Int): QuadPoints {
            val norm = ((rotationDegrees % 360) + 360) % 360
            val rotated = quad.asList().map { p ->
                when (norm) {
                    90 -> PointF2(1f - p.y, p.x)
                    180 -> PointF2(1f - p.x, 1f - p.y)
                    270 -> PointF2(p.y, 1f - p.x)
                    else -> p
                }
            }
            return QuadGeometry.orderCorners(rotated)
        }

        /**
         * Maximum Euclidean corner distance between two normalized quads.
         */
        fun maxCornerDistance(a: QuadPoints, b: QuadPoints): Float {
            val la = a.asList()
            val lb = b.asList()
            var maxDist = 0f
            for (i in 0 until 4) {
                val d = hypot(la[i].x - lb[i].x, la[i].y - lb[i].y)
                if (d > maxDist) maxDist = d
            }
            return maxDist
        }

        /**
         * Adaptive per-frame interpolation step (intended for 60fps `withFrameNanos`):
         * - Dead-steady (alpha=0.10) when corners barely move (eliminates micro-jitter)
         * - Smooth ramp (alpha=0.18..0.45) during normal hand movement
         * - Fast catch-up (alpha=0.75) on rapid pans
         */
        fun stepDisplayQuad(current: QuadPoints?, target: QuadPoints): QuadPoints {
            if (current == null) return target
            val dist = maxCornerDistance(current, target)
            val alpha = when {
                dist < 0.006f -> 0.10f
                dist < 0.15f -> 0.18f + ((dist - 0.006f) / 0.144f) * 0.27f
                dist < 0.25f -> 0.55f
                else -> 0.75f
            }
            fun lerpPt(p0: PointF2, p1: PointF2) = PointF2(
                x = p0.x + (p1.x - p0.x) * alpha,
                y = p0.y + (p1.y - p0.y) * alpha
            )
            return QuadPoints(
                topLeft = lerpPt(current.topLeft, target.topLeft),
                topRight = lerpPt(current.topRight, target.topRight),
                bottomRight = lerpPt(current.bottomRight, target.bottomRight),
                bottomLeft = lerpPt(current.bottomLeft, target.bottomLeft)
            ).clamped()
        }

        /**
         * Maps a normalized [0..1] point from an upright camera frame ([frameW] x [frameH])
         * into pixel coordinates on a `PreviewView` using `ScaleType.FILL_CENTER`.
         */
        fun mapFillCenter(
            pt: PointF2,
            frameW: Float,
            frameH: Float,
            viewW: Float,
            viewH: Float
        ): PointF2 {
            if (frameW <= 0f || frameH <= 0f || viewW <= 0f || viewH <= 0f) {
                return PointF2(pt.x * viewW, pt.y * viewH)
            }
            val scale = max(viewW / frameW, viewH / frameH)
            val scaledW = frameW * scale
            val scaledH = frameH * scale
            val offsetX = (viewW - scaledW) * 0.5f
            val offsetY = (viewH - scaledH) * 0.5f
            return PointF2(
                x = offsetX + pt.x * scaledW,
                y = offsetY + pt.y * scaledH
            )
        }
    }
}
