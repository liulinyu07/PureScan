package com.purescan.app.engine

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure Kotlin geometric utilities with zero Android/OpenCV dependencies so JVM unit tests run directly.
 */
data class PointF2(
    val x: Float,
    val y: Float
) {
    fun clamped(): PointF2 = PointF2(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
}

data class QuadPoints(
    val topLeft: PointF2,
    val topRight: PointF2,
    val bottomRight: PointF2,
    val bottomLeft: PointF2
) {
    fun asList(): List<PointF2> = listOf(topLeft, topRight, bottomRight, bottomLeft)

    fun clamped(): QuadPoints = QuadPoints(
        topLeft = topLeft.clamped(),
        topRight = topRight.clamped(),
        bottomRight = bottomRight.clamped(),
        bottomLeft = bottomLeft.clamped()
    )

    fun withCorner(index: Int, point: PointF2): QuadPoints {
        val p = point.clamped()
        return when (index) {
            0 -> copy(topLeft = p)
            1 -> copy(topRight = p)
            2 -> copy(bottomRight = p)
            3 -> copy(bottomLeft = p)
            else -> this
        }
    }

    companion object {
        fun fullImage(): QuadPoints = QuadPoints(
            topLeft = PointF2(0f, 0f),
            topRight = PointF2(1f, 0f),
            bottomRight = PointF2(1f, 1f),
            bottomLeft = PointF2(0f, 1f)
        )

        fun defaultInset(margin: Float = 0.06f): QuadPoints {
            val m = margin.coerceIn(0f, 0.35f)
            return QuadPoints(
                topLeft = PointF2(m, m),
                topRight = PointF2(1f - m, m),
                bottomRight = PointF2(1f - m, 1f - m),
                bottomLeft = PointF2(m, 1f - m)
            )
        }
    }
}

data class RectInt(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

data class IdCardLayout(
    val frontRect: RectInt,
    val backRect: RectInt
)

data class PdfTextRect(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float
)

object QuadGeometry {
    private const val A4_WIDTH_MM = 210f
    private const val A4_HEIGHT_MM = 297f
    private const val ID_CARD_WIDTH_MM = 85.6f
    private const val ID_CARD_HEIGHT_MM = 54.0f

    /**
     * Sorts 4 arbitrary points into (topLeft, topRight, bottomRight, bottomLeft).
     * Works reliably for convex quadrilaterals regardless of input winding order.
     */
    fun orderCorners(points: List<PointF2>): QuadPoints {
        require(points.size == 4) { "Expected exactly 4 corner points, got ${points.size}" }
        val sortedBySum = points.sortedBy { it.x + it.y }
        val topLeft = sortedBySum.first()
        val bottomRight = sortedBySum.last()
        val remaining = listOf(sortedBySum[1], sortedBySum[2])
        val topRight = remaining.minBy { it.y - it.x }
        val bottomLeft = remaining.maxBy { it.y - it.x }
        return QuadPoints(topLeft, topRight, bottomRight, bottomLeft).clamped()
    }

    /**
     * Computes target width and height after perspective unwarping, preserving aspect ratio
     * and clamping the longest edge to [maxEdge] to keep memory bounded on mobile devices.
     */
    fun computeWarpedDimensions(
        quad: QuadPoints,
        srcWidth: Int,
        srcHeight: Int,
        maxEdge: Int = 2400
    ): Pair<Int, Int> {
        val sw = srcWidth.toDouble()
        val sh = srcHeight.toDouble()

        val tlX = quad.topLeft.x * sw
        val tlY = quad.topLeft.y * sh
        val trX = quad.topRight.x * sw
        val trY = quad.topRight.y * sh
        val brX = quad.bottomRight.x * sw
        val brY = quad.bottomRight.y * sh
        val blX = quad.bottomLeft.x * sw
        val blY = quad.bottomLeft.y * sh

        val widthTop = hypot(trX - tlX, trY - tlY)
        val widthBottom = hypot(brX - blX, brY - blY)
        val heightLeft = hypot(blX - tlX, blY - tlY)
        val heightRight = hypot(brX - trX, brY - trY)

        var outW = max(widthTop, widthBottom).coerceAtLeast(100.0)
        var outH = max(heightLeft, heightRight).coerceAtLeast(100.0)

        val longest = max(outW, outH)
        if (longest > maxEdge) {
            val scale = maxEdge / longest
            outW *= scale
            outH *= scale
        }

        return outW.roundToInt().coerceAtLeast(100) to outH.roundToInt().coerceAtLeast(100)
    }

    /**
     * Computes centered top & bottom rectangles matching ISO/IEC 7810 ID-1 card (85.6mm x 54mm)
     * printed at exact 1:1 physical scale on A4 paper (210mm x 297mm).
     */
    fun computeIdCardA4Layout(a4WidthPx: Int, a4HeightPx: Int): IdCardLayout {
        val cardW = (a4WidthPx * (ID_CARD_WIDTH_MM / A4_WIDTH_MM)).roundToInt()
        val cardH = (a4HeightPx * (ID_CARD_HEIGHT_MM / A4_HEIGHT_MM)).roundToInt()
        val left = (a4WidthPx - cardW) / 2
        val gap = (a4HeightPx * (28f / A4_HEIGHT_MM)).roundToInt()
        val totalH = cardH * 2 + gap
        val startY = (a4HeightPx - totalH) / 2

        val front = RectInt(left, startY, left + cardW, startY + cardH)
        val backTop = startY + cardH + gap
        val back = RectInt(left, backTop, left + cardW, backTop + cardH)
        return IdCardLayout(front, back)
    }

    /**
     * Maps an Android Bitmap bounding box (origin top-left, Y downward) into PDF coordinates
     * (origin bottom-left, Y upward) for placing invisible searchable OCR text accurately.
     */
    fun bitmapRectToPdfRect(
        boxLeft: Float,
        boxTop: Float,
        boxRight: Float,
        boxBottom: Float,
        imgW: Float,
        imgH: Float,
        drawX: Float,
        drawY: Float,
        drawW: Float,
        drawH: Float
    ): PdfTextRect {
        val safeW = max(imgW, 1f)
        val safeH = max(imgH, 1f)
        val scaleX = drawW / safeW
        val scaleY = drawH / safeH

        val left = min(boxLeft, boxRight)
        val right = max(boxLeft, boxRight)
        val top = min(boxTop, boxBottom)
        val bottom = max(boxTop, boxBottom)

        val pdfX = drawX + left * scaleX
        val pdfW = (right - left) * scaleX
        val pdfH = (bottom - top) * scaleY
        val pdfY = drawY + drawH - bottom * scaleY

        return PdfTextRect(pdfX, pdfY, max(pdfW, 1f), max(pdfH, 1f))
    }

    /**
     * Sanitizes a user-provided document title so it is safe as a folder/file/ZIP entry name
     * across Android, Windows, macOS, and Linux.
     */
    fun sanitizeFileName(raw: String, fallback: String = "scan_document", maxLen: Int = 50): String {
        val cleaned = raw
            .replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]+"), "_")
            .replace(Regex("\\s+"), " ")
            .trim('_', '.', ' ')
        if (cleaned.isEmpty()) return fallback
        return if (cleaned.length > maxLen) cleaned.substring(0, maxLen).trimEnd('_', '.', ' ') else cleaned
    }
}
