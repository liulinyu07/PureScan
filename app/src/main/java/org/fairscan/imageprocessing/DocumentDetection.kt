/*
 * Copyright 2025-2026 The FairScan authors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 * You should have received a copy of the GNU General Public License along with
 * this program. If not, see <https://www.gnu.org/licenses/>.
 */
package org.fairscan.imageprocessing

import org.fairscan.imageprocessing.quad.findQuadFromContourOrientation
import org.fairscan.imageprocessing.quad.minAreaRect
import org.fairscan.imageprocessing.quad.scoreQuadAgainstProbmap
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.sqrt

interface Mask {
    val width: Int
    val height: Int
    fun toMat(): Mat
}

enum class Mode {
    CAPTURE, IMPORT, LIVE_ANALYSIS
}

fun detectDocumentQuad(mask: Mask, originalSize: ImageSize, mode: Mode): Quad? {
    val mat = mask.toMat()
    try {
        val thresholds = when (mode) {
            Mode.CAPTURE -> listOf(0.5, 0.7, 0.75, 0.8, 0.85, 0.9, 0.95)
            Mode.IMPORT -> listOf(0.9, 0.75, 0.6)
            Mode.LIVE_ANALYSIS -> listOf(0.85, 0.60)
        }
        var vertices = findQuadFromOrientationWithAdaptiveThreshold(mat, originalSize, thresholds)
            ?.map { Point(it.x, it.y) }

        if (vertices == null) {
            // Resilient fallback for ALL modes (including LIVE_ANALYSIS when a finger/shake
            // partially obscures one edge): fall back to minAreaRect if contour covers >= 4% area.
            val binaryFallback = Mat()
            try {
                mat.convertTo(binaryFallback, CvType.CV_8U, 255.0)
                val biggest = biggestContour(binaryFallback)
                if (biggest != null) {
                    val areaRatio = abs(Imgproc.contourArea(biggest)) / (mask.width.toDouble() * mask.height.toDouble())
                    if (areaRatio >= 0.04) {
                        val polygon = biggest.toList().map { Point(it.x, it.y) }
                        vertices = minAreaRect(polygon, mask.width, mask.height)
                    }
                    biggest.release()
                }
            } finally {
                binaryFallback.release()
            }
        }

        val maskSize = ImageSize(mask.width, mask.height)
        return if (vertices?.size == 4 && vertices.all { isInsideImage(it, maskSize) })
            createQuad(vertices)
        else null
    } finally {
        mat.release()
    }
}

fun findQuadFromOrientationWithAdaptiveThreshold(
    maskMat: Mat, originalSize: ImageSize, thresholds: List<Double>
): List<org.opencv.core.Point>? {
    val probmapU8 = Mat()
    val probmapSmooth = Mat()
    val probFloat = Mat()
    val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(5.0, 5.0))
    try {
        maskMat.convertTo(probmapU8, CvType.CV_8U, 255.0)
        Imgproc.GaussianBlur(probmapU8, probmapSmooth, Size(3.0, 3.0), 0.0)
        maskMat.convertTo(probFloat, CvType.CV_32F)

        var bestQuad: List<org.opencv.core.Point>? = null
        var bestScore = 0.0
        for (thr in thresholds) {
            val bin = Mat()
            try {
                Imgproc.threshold(probmapSmooth, bin, thr * 255.0, 255.0, Imgproc.THRESH_BINARY)
                Imgproc.morphologyEx(bin, bin, Imgproc.MORPH_CLOSE, kernel)
                val quad = findQuadFromOrientation(bin, originalSize)
                if (quad != null) {
                    val score = scoreQuadAgainstProbmap(quad, probFloat, minQuadAreaRatio = 0.02)
                    if (score > bestScore) {
                        bestScore = score
                        bestQuad = quad
                    }
                }
            } finally {
                bin.release()
            }
        }
        return bestQuad
    } finally {
        releaseAll(probmapSmooth, probmapU8, probFloat, kernel)
    }
}

fun isInsideImage(p: Point, imageSize: ImageSize): Boolean {
    return p.x >= 0 && p.x <= imageSize.width
        && p.y >= 0 && p.y <= imageSize.height
}

fun findQuadFromOrientation(maskMat: Mat, originalSize: ImageSize): List<org.opencv.core.Point>? {
    val contour = biggestContour(maskMat) ?: return null
    val points = try {
        contour.toList()
    } finally {
        contour.release()
    }

    val scaleX = originalSize.width / maskMat.size().width
    val scaleY = originalSize.height / maskMat.size().height

    // The mask may have a different width/height ratio than the original image.
    // It's crucial for angles that the width/height ratio is the one of the original image.
    return findQuadFromContourOrientation(
        points.map { org.opencv.core.Point(it.x * scaleX, it.y * scaleY) }
    )?.map { org.opencv.core.Point(it.x / scaleX, it.y / scaleY) }
}

fun biggestContour(mat: Mat): MatOfPoint? {
    val refinedMask = refineMask(mat)
    val blurred = Mat()
    val edges = Mat()
    val hierarchy = Mat()
    val contours = mutableListOf<MatOfPoint>()
    try {
        Imgproc.GaussianBlur(refinedMask, blurred, Size(5.0, 5.0), 0.0)
        Imgproc.Canny(blurred, edges, 75.0, 200.0)
        Imgproc.findContours(edges, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_NONE)

        var biggest: MatOfPoint? = null
        var maxArea = 0.0

        for (contour in contours) {
            val area = abs(Imgproc.contourArea(contour))
            if (area > maxArea) {
                maxArea = area
                biggest = contour
            }
        }
        // Release all non-selected contours cleanly
        for (contour in contours) {
            if (contour !== biggest) contour.release()
        }
        return biggest
    } finally {
        releaseAll(refinedMask, blurred, edges, hierarchy)
    }
}

/**
 * Applies morphological operations to improve a document mask.
 */
fun refineMask(original: Mat): Mat {
    val binaryMask = Mat()
    val kernelClose = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(5.0, 5.0))
    val closed = Mat()
    val kernelOpen = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(5.0, 5.0))
    val opened = Mat()
    try {
        Imgproc.threshold(original, binaryMask, 128.0, 255.0, Imgproc.THRESH_BINARY)
        Imgproc.morphologyEx(binaryMask, closed, Imgproc.MORPH_CLOSE, kernelClose)
        Imgproc.morphologyEx(closed, opened, Imgproc.MORPH_OPEN, kernelOpen)
        return opened
    } finally {
        releaseAll(binaryMask, kernelClose, closed, kernelOpen)
    }
}

fun extractDocument(
    inputMat: Mat,
    quad: Quad,
    rotationDegrees: Int,
    colorMode: ColorMode,
    autoColorMode: ColorMode,
    maxPixels: Long,
    opticalMeasures: OpticalMeasures? = null,
): Mat {
    val enhancement = { mat: Mat ->
        enhanceCapturedImage(mat, colorMode, autoColorMode, maxPixels)
    }
    return extractDocument(inputMat, quad, rotationDegrees, maxPixels, enhancement, opticalMeasures)
}

fun extractDocument(
    inputMat: Mat,
    quad: Quad,
    rotationDegrees: Int,
    maxPixels: Long,
    enhancement: (Mat) -> Mat,
    opticalMeasures: OpticalMeasures? = null,
): Mat {
    val estimatedDimensions = estimateRealDimensions(
        quad,
        inputMat.cols(),
        inputMat.rows(),
        opticalMeasures,
    ).snapToStandardFormat()
    val (targetWidth, targetHeight) = estimatedDimensions.toPixelDimensions(quad)
    val srcPoints = MatOfPoint2f(
        quad.topLeft.toCv(),
        quad.topRight.toCv(),
        quad.bottomRight.toCv(),
        quad.bottomLeft.toCv(),
    )
    val dstPoints = MatOfPoint2f(
        org.opencv.core.Point(0.0, 0.0),
        org.opencv.core.Point(targetWidth, 0.0),
        org.opencv.core.Point(targetWidth, targetHeight),
        org.opencv.core.Point(0.0, targetHeight)
    )
    val transform = Imgproc.getPerspectiveTransform(srcPoints, dstPoints)
    val warped = Mat()
    try {
        val outputSize = Size(targetWidth, targetHeight)
        Imgproc.warpPerspective(inputMat, warped, transform, outputSize, Imgproc.INTER_CUBIC)
        val resized = resizeForMaxPixels(warped, maxPixels.toDouble())
        val enhanced = enhancement(resized)
        val rotated = rotate(enhanced, rotationDegrees)
        releaseAll(resized, enhanced)
        return rotated
    } finally {
        releaseAll(srcPoints, dstPoints, transform, warped)
    }
}

fun EstimatedDimensions.toPixelDimensions(quad: Quad): Pair<Double, Double> {
    val w = (norm(quad.topLeft, quad.topRight) + norm(quad.bottomLeft, quad.bottomRight)) / 2
    val h = (norm(quad.topLeft, quad.bottomLeft) + norm(quad.topRight, quad.bottomRight)) / 2
    val projectedArea = w * h

    val ratio = aspectRatio
    val targetWidth = sqrt(projectedArea / ratio)
    val targetHeight = targetWidth * ratio
    return Pair(targetWidth, targetHeight)
}

fun rotate(input: Mat, degrees: Int): Mat {
    val output = Mat()
    when ((degrees % 360 + 360) % 360) {
        0 -> input.copyTo(output)
        90 -> Core.rotate(input, output, Core.ROTATE_90_CLOCKWISE)
        180 -> Core.rotate(input, output, Core.ROTATE_180)
        270 -> Core.rotate(input, output, Core.ROTATE_90_COUNTERCLOCKWISE)
        else -> throw IllegalArgumentException("Only 0, 90, 180, 270 degrees are supported")
    }
    return output
}

fun Point.toCv(): org.opencv.core.Point {
    return org.opencv.core.Point(x, y)
}

fun Size.toImageSize(): ImageSize {
    return ImageSize(width, height)
}
