package com.purescan.app.engine

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * Pure Kotlin DocAligner post-processing, temporal smoothing, and PreviewView FILL_CENTER mapping.
 * Zero Android/ONNX dependencies so JVM unit tests run directly.
 */
object DocAlignerPostprocess {

    /**
     * Decodes a DocAligner heatmap tensor of shape [1, 4, hmH, hmW] (flattened in C, H, W order).
     * Uses weighted centroid over a 9x9 window around each channel peak, then validates convexity
     * and minimum area to reject spurious/degenerate detections.
     */
    fun decodeHeatmap(
        heatmap: FloatArray,
        hmW: Int = 128,
        hmH: Int = 128,
        threshold: Float = 0.25f,
        minArea: Float = 0.03f
    ): QuadPoints? {
        val channelSize = hmW * hmH
        if (heatmap.size < 4 * channelSize) return null

        val points = ArrayList<PointF2>(4)
        for (c in 0 until 4) {
            val base = c * channelSize
            var maxVal = Float.NEGATIVE_INFINITY
            var maxIdx = 0
            for (i in 0 until channelSize) {
                val v = heatmap[base + i]
                if (v > maxVal) {
                    maxVal = v
                    maxIdx = i
                }
            }
            if (!maxVal.isFinite() || maxVal < threshold) return null

            val mx = maxIdx % hmW
            val my = maxIdx / hmW
            val x0 = (mx - 4).coerceAtLeast(0)
            val x1 = (mx + 4).coerceAtMost(hmW - 1)
            val y0 = (my - 4).coerceAtLeast(0)
            val y1 = (my + 4).coerceAtMost(hmH - 1)
            val cutoff = maxVal * 0.3f

            var sumW = 0f
            var sumX = 0f
            var sumY = 0f
            for (y in y0..y1) {
                val row = base + y * hmW
                for (x in x0..x1) {
                    val v = heatmap[row + x]
                    if (v >= cutoff) {
                        sumW += v
                        sumX += v * x
                        sumY += v * y
                    }
                }
            }

            val cx = if (sumW > 0f) sumX / sumW else mx.toFloat()
            val cy = if (sumW > 0f) sumY / sumW else my.toFloat()
            points.add(PointF2((cx / hmW.toFloat()).coerceIn(0f, 1f), (cy / hmH.toFloat()).coerceIn(0f, 1f)))
        }

        val ordered = QuadGeometry.orderCorners(points)
        if (!isValidConvexQuad(ordered, minArea)) return null
        return ordered
    }

    /**
     * Checks that a quadrilateral is strictly convex and covers at least [minArea] of normalized space.
     */
    fun isValidConvexQuad(quad: QuadPoints, minArea: Float = 0.03f): Boolean {
        val pts = quad.asList()
        // Shoelace area
        var areaSum = 0f
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            areaSum += a.x * b.y - b.x * a.y
        }
        val area = abs(areaSum) * 0.5f
        if (!area.isFinite() || area < minArea) return false

        // All 4 edge cross products must share the same sign
        var sign = 0
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val c = pts[(i + 2) % 4]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (abs(cross) < 1e-5f) return false
            val curSign = if (cross > 0f) 1 else -1
            if (sign == 0) {
                sign = curSign
            } else if (sign != curSign) {
                return false
            }
        }
        return true
    }

    /**
     * Maximum Euclidean movement among all 4 corners in normalized [0..1] space.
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
     * Smooth temporal EMA interpolation for jitter-free live framing.
     * Snaps directly to [next] if any corner jumps farther than [snapDist].
     */
    fun lerpQuad(
        prev: QuadPoints?,
        next: QuadPoints,
        alpha: Float = 0.35f,
        snapDist: Float = 0.22f
    ): QuadPoints {
        if (prev == null) return next
        if (maxCornerDistance(prev, next) > snapDist) return next

        val a = alpha.coerceIn(0.05f, 1f)
        fun lerpPt(p0: PointF2, p1: PointF2): PointF2 = PointF2(
            x = p0.x + (p1.x - p0.x) * a,
            y = p0.y + (p1.y - p0.y) * a
        )
        return QuadPoints(
            topLeft = lerpPt(prev.topLeft, next.topLeft),
            topRight = lerpPt(prev.topRight, next.topRight),
            bottomRight = lerpPt(prev.bottomRight, next.bottomRight),
            bottomLeft = lerpPt(prev.bottomLeft, next.bottomLeft)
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
