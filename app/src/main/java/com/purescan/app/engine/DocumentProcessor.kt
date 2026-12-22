package com.purescan.app.engine

import android.graphics.Bitmap
import android.util.Log
import com.purescan.app.PureScanApp
import com.purescan.app.data.ScanFilter
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Upgraded document vision pipeline:
 * 1. Corner detection: DocAligner LCNet100 ONNX model first, upgraded multi-channel OpenCV fallback.
 * 2. Perspective transform: cubic interpolation up to 3000px for razor-sharp fine Chinese print.
 * 3. Sharp scan filters: 1/8-scale smooth LAB illumination normalization (zero local halos!),
 *    contrast LUT stretch, tight sigma=0.85 micro-sharpening, and anti-aliased B&W thresholding.
 */
object DocumentProcessor {
    private const val TAG = "DocumentProcessor"

    fun detectDocumentCorners(bitmap: Bitmap): QuadPoints {
        // Primary: DocAligner neural corner detector (works reliably on cluttered desks & dark cards)
        DocAlignerDetector.detect(bitmap, threshold = 0.20f)?.let { return it }

        if (!PureScanApp.openCvReady) {
            return QuadPoints.defaultInset()
        }

        // Fallback: multi-channel OpenCV contour detection + convex hull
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
        val rgb = Mat()
        val channels = ArrayList<Mat>()
        val combinedEdges = Mat.zeros(smallH, smallW, CvType.CV_8UC1)
        val gray = Mat()
        try {
            Utils.bitmapToMat(smallBmp, rgba)
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            Imgproc.cvtColor(rgb, gray, Imgproc.COLOR_RGB2GRAY)
            Core.split(rgb, channels)

            val imageArea = (smallW * smallH).toDouble()
            val closeKernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(9.0, 9.0))
            val dilateKernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0))
            try {
                for (ch in channels) {
                    val morphed = Mat()
                    val blurred = Mat()
                    val edges = Mat()
                    try {
                        Imgproc.morphologyEx(ch, morphed, Imgproc.MORPH_CLOSE, closeKernel, Point(-1.0, -1.0), 2)
                        Imgproc.GaussianBlur(morphed, blurred, Size(5.0, 5.0), 0.0)
                        val meanVal = Core.mean(blurred).`val`[0].coerceIn(30.0, 220.0)
                        val low = max(18.0, meanVal * 0.42)
                        val high = (meanVal * 1.12).coerceAtLeast(low + 36.0)
                        Imgproc.Canny(blurred, edges, low, high)
                        Core.max(combinedEdges, edges, combinedEdges)
                    } finally {
                        morphed.release()
                        blurred.release()
                        edges.release()
                    }
                }
                Imgproc.dilate(combinedEdges, combinedEdges, dilateKernel, Point(-1.0, -1.0), 2)
                findBestQuadContour(combinedEdges, imageArea, smallW, smallH)?.let { return it }
            } finally {
                closeKernel.release()
                dilateKernel.release()
            }

            findLargestQuadByThreshold(gray, imageArea, smallW, smallH)?.let { return it }
            return QuadPoints.defaultInset(0.06f)
        } catch (e: Exception) {
            Log.e(TAG, "Corner detection error", e)
            return QuadPoints.defaultInset(0.06f)
        } finally {
            rgba.release()
            rgb.release()
            channels.forEach { it.release() }
            combinedEdges.release()
            gray.release()
            if (smallBmp !== bitmap) {
                smallBmp.recycle()
            }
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
            return findBestQuadContour(thresh, imageArea, w, h)
        } finally {
            blurred.release()
            thresh.release()
            kernel.release()
        }
    }

    private fun findBestQuadContour(binary: Mat, imageArea: Double, w: Int, h: Int): QuadPoints? {
        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        try {
            Imgproc.findContours(binary, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
            contours.sortByDescending { Imgproc.contourArea(it) }

            val minArea = imageArea * 0.14
            val maxArea = imageArea * 0.985
            val epsilons = doubleArrayOf(0.02, 0.03, 0.045, 0.06)

            for (contour in contours.take(15)) {
                val area = Imgproc.contourArea(contour)
                if (area < minArea || area > maxArea) continue

                val hullIdx = MatOfInt()
                val hullPts: MatOfPoint2f? = try {
                    Imgproc.convexHull(contour, hullIdx)
                    val contourArr = contour.toArray()
                    val idxArr = hullIdx.toArray()
                    val pts = Array(idxArr.size) { i -> contourArr[idxArr[i]] }
                    MatOfPoint2f(*pts)
                } finally {
                    hullIdx.release()
                }
                if (hullPts == null) continue

                val approx = MatOfPoint2f()
                try {
                    val peri = Imgproc.arcLength(hullPts, true)
                    for (eps in epsilons) {
                        Imgproc.approxPolyDP(hullPts, approx, eps * peri, true)
                        if (approx.total() == 4L) {
                            val normPts = approx.toArray().map { p ->
                                PointF2((p.x / w.toDouble()).toFloat(), (p.y / h.toDouble()).toFloat())
                            }
                            val ordered = QuadGeometry.orderCorners(normPts)
                            if (DocAlignerPostprocess.isValidConvexQuad(ordered, minArea = 0.12f)) {
                                return ordered
                            }
                        }
                    }
                } finally {
                    hullPts.release()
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

        val (outW, outH) = QuadGeometry.computeWarpedDimensions(
            ordered,
            source.width,
            source.height,
            maxEdge = 3000
        )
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
     * Smooth low-frequency illumination estimation at 1/8 scale:
     * Eliminates shadows and uneven desk lighting with ZERO local halos or stroke erosion.
     */
    private fun normalizeIllumination(srcChannel: Mat, dst: Mat, bgFloor: Double, targetWhite: Double) {
        val w = srcChannel.cols()
        val h = srcChannel.rows()
        val smallW = (w / 8).coerceAtLeast(64).coerceAtMost(w)
        val smallH = (h / 8).coerceAtLeast(64).coerceAtMost(h)

        val small = Mat()
        val closed = Mat()
        val blurredBg = Mat()
        val bgFull = Mat()
        val srcF = Mat()
        val bgF = Mat()
        val div = Mat()
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(9.0, 9.0))
        try {
            Imgproc.resize(srcChannel, small, Size(smallW.toDouble(), smallH.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            Imgproc.morphologyEx(small, closed, Imgproc.MORPH_CLOSE, kernel)
            Imgproc.GaussianBlur(closed, blurredBg, Size(21.0, 21.0), 0.0)
            Imgproc.resize(blurredBg, bgFull, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)

            srcChannel.convertTo(srcF, CvType.CV_32F)
            bgFull.convertTo(bgF, CvType.CV_32F)
            Core.max(bgF, Scalar(bgFloor), bgF)
            Core.divide(srcF, bgF, div, targetWhite)
            Core.min(div, Scalar(255.0), div)
            div.convertTo(dst, CvType.CV_8UC1)
        } finally {
            kernel.release()
            small.release()
            closed.release()
            blurredBg.release()
            bgFull.release()
            srcF.release()
            bgF.release()
            div.release()
        }
    }

    /**
     * Builds a crisp contrast-stretching LUT mapping [blackPt..whitePt] -> [0..255] with gamma curve.
     */
    private fun buildContrastLut(blackPt: Int, whitePt: Int, gamma: Double): Mat {
        val table = ByteArray(256)
        val range = (whitePt - blackPt).coerceAtLeast(1).toDouble()
        for (i in 0..255) {
            val norm = ((i - blackPt) / range).coerceIn(0.0, 1.0)
            val curved = norm.pow(gamma)
            table[i] = (curved * 255.0).roundToInt().coerceIn(0, 255).toByte()
        }
        val lut = Mat(1, 256, CvType.CV_8UC1)
        lut.put(0, 0, table)
        return lut
    }

    /**
     * Mild saturation boost around neutral 128 on OpenCV LAB a/b channels so red stamps & blue ink pop.
     */
    private fun boostChroma(ab: Mat, factor: Double) {
        val f = Mat()
        try {
            ab.convertTo(f, CvType.CV_32F)
            Core.subtract(f, Scalar(128.0), f)
            Core.multiply(f, Scalar(factor), f)
            Core.add(f, Scalar(128.0), f)
            Core.max(f, Scalar(0.0), f)
            Core.min(f, Scalar(255.0), f)
            f.convertTo(ab, CvType.CV_8UC1)
        } finally {
            f.release()
        }
    }

    /**
     * Crisp shadow-free color enhancement ("增亮清晰"):
     * - Large-radius 1/8-scale LAB illumination normalization on L only (zero color shift, zero halos)
     * - Safe floor (100.0) keeps dark objects/photos natural instead of washed-out gray
     * - Contrast LUT stretch + tight sigma=0.85 micro-sharpening makes small Chinese print tack-sharp
     */
    private fun applyMagicEnhance(input: Bitmap): Bitmap {
        val rgba = Mat()
        val rgb = Mat()
        val lab = Mat()
        val labChannels = ArrayList<Mat>()
        val lNorm = Mat()
        val lLut = Mat()
        val lBlur = Mat()
        val lSharp = Mat()
        val lut = buildContrastLut(blackPt = 28, whitePt = 226, gamma = 1.12)
        val merged = Mat()
        val outRgb = Mat()
        val outRgba = Mat()
        try {
            Utils.bitmapToMat(input, rgba)
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab)
            Core.split(lab, labChannels)

            normalizeIllumination(labChannels[0], lNorm, bgFloor = 100.0, targetWhite = 248.0)
            Core.LUT(lNorm, lut, lLut)

            // Tight unsharp mask on luminance only for razor-sharp text strokes
            Imgproc.GaussianBlur(lLut, lBlur, Size(0.0, 0.0), 0.85)
            Core.addWeighted(lLut, 1.55, lBlur, -0.55, 0.0, lSharp)

            labChannels[0].release()
            labChannels[0] = lSharp

            // Subtle chroma lift keeps red stamps and colored highlights vivid
            boostChroma(labChannels[1], 1.12)
            boostChroma(labChannels[2], 1.12)

            Core.merge(labChannels, merged)
            Imgproc.cvtColor(merged, outRgb, Imgproc.COLOR_Lab2RGB)
            Imgproc.cvtColor(outRgb, outRgba, Imgproc.COLOR_RGB2RGBA)

            val outBmp = Bitmap.createBitmap(input.width, input.height, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(outRgba, outBmp)
            return outBmp
        } finally {
            rgba.release()
            rgb.release()
            lab.release()
            labChannels.forEach { it.release() }
            lNorm.release()
            lLut.release()
            lBlur.release()
            lut.release()
            merged.release()
            outRgb.release()
            outRgba.release()
        }
    }

    /**
     * Razor-sharp anti-aliased black-and-white print mode ("黑白打印"):
     * Replaces destructive medianBlur(3) with smooth soft-thresholding relative to local paper white.
     */
    private fun applyBlackAndWhite(input: Bitmap): Bitmap {
        val rgba = Mat()
        val gray = Mat()
        val norm = Mat()
        val half = Mat()
        val halfBlur = Mat()
        val localBg = Mat()
        val normF = Mat()
        val bgF = Mat()
        val diff = Mat()
        val outGray = Mat()
        val outRgba = Mat()
        try {
            Utils.bitmapToMat(input, rgba)
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            normalizeIllumination(gray, norm, bgFloor = 85.0, targetWhite = 250.0)

            val w = norm.cols()
            val h = norm.rows()
            val hw = (w / 2).coerceAtLeast(32)
            val hh = (h / 2).coerceAtLeast(32)
            Imgproc.resize(norm, half, Size(hw.toDouble(), hh.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            Imgproc.GaussianBlur(half, halfBlur, Size(31.0, 31.0), 0.0)
            Imgproc.resize(halfBlur, localBg, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)

            // diff = localBg - norm: near 0 on white paper, >34 on dark ink strokes
            norm.convertTo(normF, CvType.CV_32F)
            localBg.convertTo(bgF, CvType.CV_32F)
            Core.subtract(bgF, normF, diff)

            // Anti-aliased soft ramp: diff <= 12 -> 255 (pure white), diff >= 34 -> 0 (jet black)
            // pixel = clamp(255 - (diff - 12) * (255 / 22), 0, 255)
            val slope = -255.0 / 22.0
            val offset = 255.0 - 12.0 * slope
            diff.convertTo(outGray, CvType.CV_8UC1, slope, offset)

            Imgproc.cvtColor(outGray, outRgba, Imgproc.COLOR_GRAY2RGBA)
            val outBmp = Bitmap.createBitmap(input.width, input.height, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(outRgba, outBmp)
            return outBmp
        } finally {
            rgba.release()
            gray.release()
            norm.release()
            half.release()
            halfBlur.release()
            localBg.release()
            normF.release()
            bgF.release()
            diff.release()
            outGray.release()
            outRgba.release()
        }
    }

    /**
     * Clean, razor-sharp shadow-free grayscale document mode ("灰度文档").
     */
    private fun applyGrayscaleEnhance(input: Bitmap): Bitmap {
        val rgba = Mat()
        val gray = Mat()
        val norm = Mat()
        val lutOut = Mat()
        val blurred = Mat()
        val sharp = Mat()
        val outRgba = Mat()
        val lut = buildContrastLut(blackPt = 24, whitePt = 228, gamma = 1.08)
        try {
            Utils.bitmapToMat(input, rgba)
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            normalizeIllumination(gray, norm, bgFloor = 95.0, targetWhite = 250.0)
            Core.LUT(norm, lut, lutOut)

            Imgproc.GaussianBlur(lutOut, blurred, Size(0.0, 0.0), 0.85)
            Core.addWeighted(lutOut, 1.45, blurred, -0.45, 0.0, sharp)

            Imgproc.cvtColor(sharp, outRgba, Imgproc.COLOR_GRAY2RGBA)
            val outBmp = Bitmap.createBitmap(input.width, input.height, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(outRgba, outBmp)
            return outBmp
        } finally {
            rgba.release()
            gray.release()
            norm.release()
            lutOut.release()
            blurred.release()
            sharp.release()
            outRgba.release()
            lut.release()
        }
    }
}
