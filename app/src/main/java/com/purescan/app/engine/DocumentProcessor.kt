package com.purescan.app.engine

import android.graphics.Bitmap
import android.util.Log
import com.purescan.app.PureScanApp
import com.purescan.app.data.ScanFilter
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * OpenCV 4.10 document vision pipeline:
 * 1. Auto 4-corner detection (dual-strategy: auto-Canny + adaptive threshold fallback)
 * 2. Perspective transform (warpPerspective with cubic interpolation)
 * 3. Scan filters (Original, Illumination-normalized Magic Color, Adaptive B&W, Grayscale)
 */
object DocumentProcessor {
    private const val TAG = "DocumentProcessor"

    fun detectDocumentCorners(bitmap: Bitmap): QuadPoints {
        if (!PureScanApp.openCvReady) {
            return QuadPoints.defaultInset()
        }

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
        try {
            Utils.bitmapToMat(smallBmp, rgba)
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)

            val imageArea = (smallW * smallH).toDouble()

            // Strategy A: Morphological close to erase interior text, then auto-Canny edge detection
            findLargestQuadByCanny(gray, imageArea, smallW, smallH)?.let { return it }

            // Strategy B: Adaptive threshold contour detection (works better on soft shadows)
            findLargestQuadByThreshold(gray, imageArea, smallW, smallH)?.let { return it }

            return QuadPoints.defaultInset(0.06f)
        } catch (e: Exception) {
            Log.e(TAG, "Corner detection error", e)
            return QuadPoints.defaultInset(0.06f)
        } finally {
            rgba.release()
            gray.release()
            if (smallBmp !== bitmap) {
                smallBmp.recycle()
            }
        }
    }

    private fun findLargestQuadByCanny(gray: Mat, imageArea: Double, w: Int, h: Int): QuadPoints? {
        val morphed = Mat()
        val blurred = Mat()
        val edges = Mat()
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(9.0, 9.0))
        val dilateKernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0))
        try {
            // Morphological closing removes dark text strokes while preserving outer page edges
            Imgproc.morphologyEx(gray, morphed, Imgproc.MORPH_CLOSE, kernel, Point(-1.0, -1.0), 2)
            Imgproc.GaussianBlur(morphed, blurred, Size(5.0, 5.0), 0.0)

            val meanVal = Core.mean(blurred).`val`[0].coerceIn(30.0, 220.0)
            val low = max(20.0, meanVal * 0.45)
            val high = (meanVal * 1.15).coerceAtLeast(low + 40.0)

            Imgproc.Canny(blurred, edges, low, high)
            Imgproc.dilate(edges, edges, dilateKernel, Point(-1.0, -1.0), 2)

            return pickBestQuadContour(edges, imageArea, w, h)
        } finally {
            morphed.release()
            blurred.release()
            edges.release()
            kernel.release()
            dilateKernel.release()
        }
    }

    private fun findLargestQuadByThreshold(gray: Mat, imageArea: Double, w: Int, h: Int): QuadPoints? {
        val blurred = Mat()
        val thresh = Mat()
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(7.0, 7.0))
        try {
            Imgproc.GaussianBlur(gray, blurred, Size(7.0, 7.0), 0.0)
            Imgproc.adaptiveThreshold(
                blurred,
                thresh,
                255.0,
                Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C,
                Imgproc.THRESH_BINARY,
                25,
                8.0
            )
            Imgproc.morphologyEx(thresh, thresh, Imgproc.MORPH_CLOSE, kernel, Point(-1.0, -1.0), 2)
            return pickBestQuadContour(thresh, imageArea, w, h)
        } finally {
            blurred.release()
            thresh.release()
            kernel.release()
        }
    }

    private fun pickBestQuadContour(binary: Mat, imageArea: Double, w: Int, h: Int): QuadPoints? {
        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        try {
            Imgproc.findContours(binary, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
            contours.sortByDescending { Imgproc.contourArea(it) }

            val minArea = imageArea * 0.14
            val maxArea = imageArea * 0.985

            for (contour in contours.take(15)) {
                val area = Imgproc.contourArea(contour)
                if (area < minArea || area > maxArea) continue

                val contour2f = MatOfPoint2f(*contour.toArray())
                val approx = MatOfPoint2f()
                try {
                    val peri = Imgproc.arcLength(contour2f, true)
                    Imgproc.approxPolyDP(contour2f, approx, 0.025 * peri, true)

                    if (approx.total() == 4L) {
                        val approxInt = MatOfPoint(*approx.toArray())
                        val isConvex = try {
                            Imgproc.isContourConvex(approxInt)
                        } finally {
                            approxInt.release()
                        }
                        if (isConvex) {
                            val pts = approx.toArray().map { p ->
                                PointF2((p.x / w.toDouble()).toFloat(), (p.y / h.toDouble()).toFloat())
                            }
                            return QuadGeometry.orderCorners(pts)
                        }
                    }
                } finally {
                    contour2f.release()
                    approx.release()
                }
            }
            return null
        } finally {
            contours.forEach { it.release() }
            hierarchy.release()
        }
    }

    fun warpPerspective(source: Bitmap, quad: QuadPoints, rotationDeg: Int = 0): Bitmap {
        val ordered = quad.clamped()
        if (!PureScanApp.openCvReady) {
            return ImageUtils.rotateBitmap(ImageUtils.copyBitmap(source), rotationDeg)
        }

        val (outW, outH) = QuadGeometry.computeWarpedDimensions(ordered, source.width, source.height, maxEdge = 2400)
        val srcMat = Mat()
        val dstMat = Mat()
        var transform: Mat? = null
        val srcPts = MatOfPoint2f(
            Point(ordered.topLeft.x * source.width.toDouble(), ordered.topLeft.y * source.height.toDouble()),
            Point(ordered.topRight.x * source.width.toDouble(), ordered.topRight.y * source.height.toDouble()),
            Point(ordered.bottomRight.x * source.width.toDouble(), ordered.bottomRight.y * source.height.toDouble()),
            Point(ordered.bottomLeft.x * source.width.toDouble(), ordered.bottomLeft.y * source.height.toDouble())
        )
        val dstPts = MatOfPoint2f(
            Point(0.0, 0.0),
            Point((outW - 1).toDouble(), 0.0),
            Point((outW - 1).toDouble(), (outH - 1).toDouble()),
            Point(0.0, (outH - 1).toDouble())
        )

        try {
            Utils.bitmapToMat(source, srcMat)
            transform = Imgproc.getPerspectiveTransform(srcPts, dstPts)
            Imgproc.warpPerspective(
                srcMat,
                dstMat,
                transform,
                Size(outW.toDouble(), outH.toDouble()),
                Imgproc.INTER_CUBIC,
                Core.BORDER_CONSTANT,
                Scalar(255.0, 255.0, 255.0, 255.0)
            )
            val result = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(dstMat, result)
            return ImageUtils.rotateBitmap(result, rotationDeg)
        } finally {
            srcMat.release()
            dstMat.release()
            transform?.release()
            srcPts.release()
            dstPts.release()
        }
    }

    fun applyFilter(cropped: Bitmap, filter: ScanFilter): Bitmap {
        if (filter == ScanFilter.ORIGINAL || !PureScanApp.openCvReady) {
            return ImageUtils.copyBitmap(cropped)
        }
        return when (filter) {
            ScanFilter.ORIGINAL -> ImageUtils.copyBitmap(cropped)
            ScanFilter.ENHANCE -> applyMagicEnhance(cropped)
            ScanFilter.BW_PRINT -> applyBlackAndWhite(cropped)
            ScanFilter.GRAYSCALE -> applyGrayscaleEnhance(cropped)
        }
    }

    /**
     * Illumination-normalized color enhancement ("增亮去阴影"):
     * Removes shadows & uneven lighting via per-channel background division while preserving
     * red stamps, blue signatures, and colored highlights, then applies mild CLAHE + sharpening.
     */
    private fun applyMagicEnhance(input: Bitmap): Bitmap {
        val rgba = Mat()
        val rgb = Mat()
        val channels = ArrayList<Mat>()
        val normChannels = ArrayList<Mat>()
        val merged = Mat()
        val lab = Mat()
        val labChannels = ArrayList<Mat>()
        val enhancedRgb = Mat()
        val blurred = Mat()
        val sharp = Mat()
        val outRgba = Mat()
        try {
            Utils.bitmapToMat(input, rgba)
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            Core.split(rgb, channels)

            val dilateSize = max(7, (max(rgb.cols(), rgb.rows()) / 120) or 1)
            val blurSize = (dilateSize * 3) or 1
            val kernel = Imgproc.getStructuringElement(
                Imgproc.MORPH_RECT,
                Size(dilateSize.toDouble(), dilateSize.toDouble())
            )
            try {
                for (ch in channels) {
                    val dilated = Mat()
                    val bg = Mat()
                    val chFloat = Mat()
                    val bgFloat = Mat()
                    val divided = Mat()
                    val norm = Mat()
                    try {
                        Imgproc.dilate(ch, dilated, kernel)
                        Imgproc.medianBlur(dilated, bg, blurSize.coerceAtMost(31))
                        ch.convertTo(chFloat, CvType.CV_32F)
                        bg.convertTo(bgFloat, CvType.CV_32F)
                        // Prevent divide-by-zero on very dark corners
                        Core.max(bgFloat, Scalar(25.0), bgFloat)
                        Core.divide(chFloat, bgFloat, divided, 255.0)
                        Core.min(divided, Scalar(255.0), divided)
                        divided.convertTo(norm, CvType.CV_8UC1)
                        normChannels.add(norm.clone())
                    } finally {
                        dilated.release()
                        bg.release()
                        chFloat.release()
                        bgFloat.release()
                        divided.release()
                        norm.release()
                    }
                }
            } finally {
                kernel.release()
            }

            Core.merge(normChannels, merged)

            // Gently boost contrast on luminance channel in LAB space
            Imgproc.cvtColor(merged, lab, Imgproc.COLOR_RGB2Lab)
            Core.split(lab, labChannels)
            val clahe = Imgproc.createCLAHE(1.8, Size(8.0, 8.0))
            clahe.apply(labChannels[0], labChannels[0])
            Core.merge(labChannels, lab)
            Imgproc.cvtColor(lab, enhancedRgb, Imgproc.COLOR_Lab2RGB)

            // Mild unsharp mask for crisp text
            Imgproc.GaussianBlur(enhancedRgb, blurred, Size(0.0, 0.0), 1.6)
            Core.addWeighted(enhancedRgb, 1.32, blurred, -0.32, 0.0, sharp)

            // Push near-white paper slightly brighter
            sharp.convertTo(sharp, -1, 1.06, 4.0)

            Imgproc.cvtColor(sharp, outRgba, Imgproc.COLOR_RGB2RGBA)
            val outBmp = Bitmap.createBitmap(input.width, input.height, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(outRgba, outBmp)
            return outBmp
        } finally {
            rgba.release()
            rgb.release()
            channels.forEach { it.release() }
            normChannels.forEach { it.release() }
            merged.release()
            lab.release()
            labChannels.forEach { it.release() }
            enhancedRgb.release()
            blurred.release()
            sharp.release()
            outRgba.release()
        }
    }

    /**
     * Crisp black-and-white print mode ("黑白打印"): illumination division + adaptive Gaussian threshold.
     */
    private fun applyBlackAndWhite(input: Bitmap): Bitmap {
        val rgba = Mat()
        val gray = Mat()
        val norm = Mat()
        val bw = Mat()
        val clean = Mat()
        val outRgba = Mat()
        try {
            Utils.bitmapToMat(input, rgba)
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            normalizeGrayIllumination(gray, norm)

            val blockSize = (max(gray.cols(), gray.rows()) / 48).coerceIn(19, 45) or 1
            Imgproc.adaptiveThreshold(
                norm,
                bw,
                255.0,
                Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C,
                Imgproc.THRESH_BINARY,
                blockSize,
                14.0
            )
            Imgproc.medianBlur(bw, clean, 3)
            Imgproc.cvtColor(clean, outRgba, Imgproc.COLOR_GRAY2RGBA)

            val outBmp = Bitmap.createBitmap(input.width, input.height, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(outRgba, outBmp)
            return outBmp
        } finally {
            rgba.release()
            gray.release()
            norm.release()
            bw.release()
            clean.release()
            outRgba.release()
        }
    }

    /**
     * Clean shadow-free grayscale document mode ("灰度文档").
     */
    private fun applyGrayscaleEnhance(input: Bitmap): Bitmap {
        val rgba = Mat()
        val gray = Mat()
        val norm = Mat()
        val claheOut = Mat()
        val outRgba = Mat()
        try {
            Utils.bitmapToMat(input, rgba)
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            normalizeGrayIllumination(gray, norm)

            val clahe = Imgproc.createCLAHE(2.0, Size(8.0, 8.0))
            clahe.apply(norm, claheOut)
            claheOut.convertTo(claheOut, -1, 1.08, 2.0)

            Imgproc.cvtColor(claheOut, outRgba, Imgproc.COLOR_GRAY2RGBA)
            val outBmp = Bitmap.createBitmap(input.width, input.height, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(outRgba, outBmp)
            return outBmp
        } finally {
            rgba.release()
            gray.release()
            norm.release()
            claheOut.release()
            outRgba.release()
        }
    }

    private fun normalizeGrayIllumination(gray: Mat, dst: Mat) {
        val dilateSize = max(7, (max(gray.cols(), gray.rows()) / 110) or 1)
        val blurSize = ((dilateSize * 3) or 1).coerceAtMost(31)
        val kernel = Imgproc.getStructuringElement(
            Imgproc.MORPH_RECT,
            Size(dilateSize.toDouble(), dilateSize.toDouble())
        )
        val dilated = Mat()
        val bg = Mat()
        val grayF = Mat()
        val bgF = Mat()
        val div = Mat()
        try {
            Imgproc.dilate(gray, dilated, kernel)
            Imgproc.medianBlur(dilated, bg, blurSize)
            gray.convertTo(grayF, CvType.CV_32F)
            bg.convertTo(bgF, CvType.CV_32F)
            Core.max(bgF, Scalar(25.0), bgF)
            Core.divide(grayF, bgF, div, 255.0)
            Core.min(div, Scalar(255.0), div)
            div.convertTo(dst, CvType.CV_8UC1)
        } finally {
            kernel.release()
            dilated.release()
            bg.release()
            grayF.release()
            bgF.release()
            div.release()
        }
    }
}
