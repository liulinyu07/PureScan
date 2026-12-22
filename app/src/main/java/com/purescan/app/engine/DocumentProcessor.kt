package com.purescan.app.engine

import android.graphics.Bitmap
import android.util.Log
import com.purescan.app.PureScanApp
import com.purescan.app.data.ScanFilter
import org.fairscan.imageprocessing.ColorMode
import org.fairscan.imageprocessing.Mode
import org.fairscan.imageprocessing.Point as FairPoint
import org.fairscan.imageprocessing.Quad as FairQuad
import org.fairscan.imageprocessing.binarizeDocument
import org.fairscan.imageprocessing.enhanceColorImage
import org.fairscan.imageprocessing.enhanceGrayscaleImage
import org.fairscan.imageprocessing.estimateRealDimensions
import org.fairscan.imageprocessing.resizeForMaxPixels
import org.fairscan.imageprocessing.rotate as fairRotate
import org.fairscan.imageprocessing.toPixelDimensions
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Document vision engine powered by **pynicolas/FairScan** (GPL-3.0):
 * - Detection: FairScan LiteRT segmentation model + contour-orientation line intersection
 *   (with OpenCV contour fallback if segmentation finds nothing).
 * - Perspective warp: FairScan 3D projective aspect-ratio reconstruction (`estimateRealDimensions`
 *   + standard A4/Letter/A5 snapping) + cubic `warpPerspective` up to 8 MP.
 * - Filters: FairScan's dataset-tuned `WhiteBalance` + multi-scale Retinex + `Sauvola` binarization.
 */
object DocumentProcessor {
    private const val TAG = "DocumentProcessor"
    private const val MAX_OUTPUT_PIXELS = 8_000_000.0

    fun detectDocumentCorners(bitmap: Bitmap): QuadPoints {
        // Primary: FairScan LiteRT segmentation + contour-orientation quad solver
        FairScanSegmentationService.detectQuadNormalized(
            bitmap = bitmap,
            rotationDegrees = 0,
            mode = Mode.CAPTURE
        )?.let { return it }

        if (!PureScanApp.openCvReady) {
            return QuadPoints.defaultInset()
        }

        // Fallback: simple OpenCV edge contour detector
        return detectFallbackOpenCv(bitmap) ?: QuadPoints.defaultInset(0.06f)
    }

    private fun detectFallbackOpenCv(bitmap: Bitmap): QuadPoints? {
        val maxDim = 800
        val longest = max(bitmap.width, bitmap.height)
        val scale = if (longest > maxDim) maxDim.toFloat() / longest else 1f
        val smallW = (bitmap.width * scale).roundToInt().coerceAtLeast(100)
        val smallH = (bitmap.height * scale).roundToInt().coerceAtLeast(100)
        val smallBmp = if (scale < 1f) {
            Bitmap.createScaledBitmap(bitmap, smallW, smallH, true)
        } else {
            bitmap
        }

        val rgba = Mat()
        val gray = Mat()
        val blurred = Mat()
        val edges = Mat()
        val hierarchy = Mat()
        val contours = ArrayList<MatOfPoint>()
        try {
            Utils.bitmapToMat(smallBmp, rgba)
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            Imgproc.GaussianBlur(gray, blurred, Size(5.0, 5.0), 0.0)
            Imgproc.Canny(blurred, edges, 50.0, 150.0)
            Imgproc.findContours(edges, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
            contours.sortByDescending { Imgproc.contourArea(it) }

            val imageArea = (smallW * smallH).toDouble()
            for (c in contours.take(10)) {
                val area = Imgproc.contourArea(c)
                if (area < imageArea * 0.15 || area > imageArea * 0.985) continue
                val c2f = MatOfPoint2f(*c.toArray())
                val approx = MatOfPoint2f()
                try {
                    val peri = Imgproc.arcLength(c2f, true)
                    Imgproc.approxPolyDP(c2f, approx, 0.03 * peri, true)
                    if (approx.total() == 4L) {
                        val pts = approx.toArray().map { p ->
                            PointF2((p.x / smallW).toFloat(), (p.y / smallH).toFloat())
                        }
                        return QuadGeometry.orderCorners(pts)
                    }
                } finally {
                    c2f.release()
                    approx.release()
                }
            }
            return null
        } catch (e: Exception) {
            Log.w(TAG, "Fallback OpenCV detection failed", e)
            return null
        } finally {
            rgba.release()
            gray.release()
            blurred.release()
            edges.release()
            hierarchy.release()
            contours.forEach { it.release() }
            if (smallBmp !== bitmap) {
                smallBmp.recycle()
            }
        }
    }

    /**
     * Unwarps the selected quadrilateral using FairScan's 3D vanishing-point aspect-ratio estimator
     * (`estimateRealDimensions` + `snapToStandardFormat`) so tilted A4 pages keep true proportions.
     */
    fun warpPerspective(source: Bitmap, quad: QuadPoints, rotationDeg: Int = 0): Bitmap {
        val ordered = quad.clamped()
        if (!PureScanApp.openCvReady) {
            return ImageUtils.rotateBitmap(ImageUtils.copyBitmap(source), rotationDeg)
        }

        val rgba = Mat()
        val bgr = Mat()
        val warped = Mat()
        var resized: Mat? = null
        var rotated: Mat? = null
        val outRgba = Mat()

        val sw = source.width.toDouble()
        val sh = source.height.toDouble()
        val fairQuad = FairQuad(
            topLeft = FairPoint(ordered.topLeft.x * sw, ordered.topLeft.y * sh),
            topRight = FairPoint(ordered.topRight.x * sw, ordered.topRight.y * sh),
            bottomRight = FairPoint(ordered.bottomRight.x * sw, ordered.bottomRight.y * sh),
            bottomLeft = FairPoint(ordered.bottomLeft.x * sw, ordered.bottomLeft.y * sh)
        )

        val (estW, estH) = runCatching {
            val dims = estimateRealDimensions(fairQuad, source.width, source.height, null)
                .snapToStandardFormat()
            dims.toPixelDimensions(fairQuad)
        }.getOrElse {
            val pair = QuadGeometry.computeWarpedDimensions(ordered, source.width, source.height, maxEdge = 3000)
            pair.first.toDouble() to pair.second.toDouble()
        }

        val outW = estW.coerceIn(100.0, 4000.0)
        val outH = estH.coerceIn(100.0, 4000.0)

        val srcPts = MatOfPoint2f(
            Point(fairQuad.topLeft.x, fairQuad.topLeft.y),
            Point(fairQuad.topRight.x, fairQuad.topRight.y),
            Point(fairQuad.bottomRight.x, fairQuad.bottomRight.y),
            Point(fairQuad.bottomLeft.x, fairQuad.bottomLeft.y)
        )
        val dstPts = MatOfPoint2f(
            Point(0.0, 0.0),
            Point(outW, 0.0),
            Point(outW, outH),
            Point(0.0, outH)
        )
        var transform: Mat? = null

        try {
            Utils.bitmapToMat(source, rgba)
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)

            transform = Imgproc.getPerspectiveTransform(srcPts, dstPts)
            Imgproc.warpPerspective(
                bgr,
                warped,
                transform,
                Size(outW, outH),
                Imgproc.INTER_CUBIC
            )
            resized = resizeForMaxPixels(warped, MAX_OUTPUT_PIXELS)
            val normRot = ((rotationDeg % 360) + 360) % 360
            rotated = fairRotate(resized, normRot)

            Imgproc.cvtColor(rotated, outRgba, Imgproc.COLOR_BGR2RGBA)
            val result = Bitmap.createBitmap(outRgba.cols(), outRgba.rows(), Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(outRgba, result)
            return result
        } finally {
            rgba.release()
            bgr.release()
            warped.release()
            resized?.release()
            rotated?.release()
            outRgba.release()
            srcPts.release()
            dstPts.release()
            transform?.release()
        }
    }

    /**
     * Applies FairScan's battle-tested Retinex / WhiteBalance / Sauvola enhancement pipeline.
     * IMPORTANT: Converts Android Bitmap `RGBA` -> `BGR` before calling FairScan functions.
     */
    fun applyFilter(cropped: Bitmap, filter: ScanFilter): Bitmap {
        if (filter == ScanFilter.ORIGINAL || !PureScanApp.openCvReady) {
            return ImageUtils.copyBitmap(cropped)
        }

        val rgba = Mat()
        val bgr = Mat()
        var enhanced: Mat? = null
        val outRgba = Mat()
        try {
            Utils.bitmapToMat(cropped, rgba)
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)

            enhanced = when (filter) {
                ScanFilter.ORIGINAL -> bgr.clone()
                ScanFilter.ENHANCE -> enhanceColorImage(bgr, enableWhiteBalance = true)
                ScanFilter.GRAYSCALE -> enhanceGrayscaleImage(bgr)
                ScanFilter.BW_PRINT -> binarizeDocument(bgr, autoColorMode = ColorMode.COLOR)
            }

            if (enhanced.channels() == 1) {
                Imgproc.cvtColor(enhanced, outRgba, Imgproc.COLOR_GRAY2RGBA)
            } else {
                Imgproc.cvtColor(enhanced, outRgba, Imgproc.COLOR_BGR2RGBA)
            }

            val outBmp = Bitmap.createBitmap(outRgba.cols(), outRgba.rows(), Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(outRgba, outBmp)
            return outBmp
        } finally {
            rgba.release()
            bgr.release()
            enhanced?.release()
            outRgba.release()
        }
    }
}
