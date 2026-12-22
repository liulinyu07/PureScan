package com.purescan.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import org.fairscan.imageprocessing.ImageSize
import org.fairscan.imageprocessing.Mask
import org.fairscan.imageprocessing.Mode
import org.fairscan.imageprocessing.detectDocumentQuad
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.support.common.FileUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Fast, zero-allocation document segmentation powered by FairScan's
 * `fairscan-segmentation-model.tflite` (v1.2.0, GPL-3.0) running on Google LiteRT (4 threads + XNNPACK).
 *
 * Pre-allocates input/output direct ByteBuffers once and never rotates the full Bitmap:
 * callers simply pass raw ImageAnalysis frames and only the 4 output corner coordinates are rotated.
 */
object FairScanSegmentationService {
    private const val TAG = "FairScanSeg"
    private const val MODEL_ASSET = "fairscan-segmentation-model.tflite"

    private const val MEAN_R = 123.675f
    private const val MEAN_G = 116.28f
    private const val MEAN_B = 103.53f
    private const val INV_STD_R = 1f / 58.395f
    private const val INV_STD_G = 1f / 57.12f
    private const val INV_STD_B = 1f / 57.375f

    private val inferenceLock = Any()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var interpreter: Interpreter? = null

    private var inW = 256
    private var inH = 256
    private var outW = 256
    private var outH = 256
    private var pixelBuffer: IntArray = IntArray(0)
    private var inputBuffer: ByteBuffer? = null
    private var outputBuffer: ByteBuffer? = null
    private var outputArray: FloatArray = FloatArray(0)

    @Volatile
    var isReady: Boolean = false
        private set

    fun init(context: Context) {
        appContext = context.applicationContext
        ensureInterpreter()
    }

    private fun ensureInterpreter(): Interpreter? {
        interpreter?.let { return it }
        synchronized(inferenceLock) {
            interpreter?.let { return it }
            val ctx = appContext ?: return null
            return try {
                val mapped = FileUtil.loadMappedFile(ctx, MODEL_ASSET)
                val options = Interpreter.Options().apply {
                    numThreads = 4
                    setUseXNNPACK(true)
                }
                val interp = Interpreter(mapped, options)
                val inShape = interp.getInputTensor(0).shape()   // [1, H, W, 3]
                val outShape = interp.getOutputTensor(0).shape() // [1, H, W, 1]
                inH = inShape[1]
                inW = inShape[2]
                outH = outShape[1]
                outW = outShape[2]

                pixelBuffer = IntArray(inW * inH)
                inputBuffer = ByteBuffer.allocateDirect(4 * inH * inW * 3).order(ByteOrder.nativeOrder())
                outputBuffer = ByteBuffer.allocateDirect(4 * outH * outW).order(ByteOrder.nativeOrder())
                outputArray = FloatArray(outH * outW)

                interpreter = interp
                isReady = true
                Log.i(TAG, "FairScan LiteRT model ready: input=${inW}x${inH}, output=${outW}x${outH}")
                interp
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to initialize FairScan LiteRT model", e)
                isReady = false
                null
            }
        }
    }

    /**
     * Runs segmentation on [bitmap] (in raw sensor orientation) and returns the detected
     * normalized [0..1] quadrilateral rotated by [rotationDegrees] into upright display space.
     */
    fun detectQuadNormalized(
        bitmap: Bitmap,
        rotationDegrees: Int = 0,
        mode: Mode = Mode.LIVE_ANALYSIS
    ): QuadPoints? {
        val seg = segment(bitmap) ?: return null
        val quadInMask = detectDocumentQuad(seg, ImageSize(bitmap.width, bitmap.height), mode) ?: return null
        val w = seg.width.toFloat()
        val h = seg.height.toFloat()
        val normalized = QuadPoints(
            topLeft = PointF2((quadInMask.topLeft.x / w).toFloat(), (quadInMask.topLeft.y / h).toFloat()),
            topRight = PointF2((quadInMask.topRight.x / w).toFloat(), (quadInMask.topRight.y / h).toFloat()),
            bottomRight = PointF2((quadInMask.bottomRight.x / w).toFloat(), (quadInMask.bottomRight.y / h).toFloat()),
            bottomLeft = PointF2((quadInMask.bottomLeft.x / w).toFloat(), (quadInMask.bottomLeft.y / h).toFloat())
        ).clamped()
        return LiveQuadTracker.rotateNormalizedQuad(normalized, rotationDegrees)
    }

    /**
     * Runs raw segmentation and returns a float-precision [Mask] `[0f..1f]` copy.
     */
    fun segment(bitmap: Bitmap): SegmentationMask? {
        val interp = ensureInterpreter() ?: return null
        synchronized(inferenceLock) {
            val inBuf = inputBuffer ?: return null
            val outBuf = outputBuffer ?: return null
            val start = SystemClock.uptimeMillis()

            val scaled = if (bitmap.width == inW && bitmap.height == inH) {
                bitmap
            } else {
                Bitmap.createScaledBitmap(bitmap, inW, inH, true)
            }
            try {
                scaled.getPixels(pixelBuffer, 0, inW, 0, 0, inW, inH)
                inBuf.rewind()
                val floats = inBuf.asFloatBuffer()
                for (i in pixelBuffer.indices) {
                    val argb = pixelBuffer[i]
                    val r = ((argb shr 16) and 0xFF).toFloat()
                    val g = ((argb shr 8) and 0xFF).toFloat()
                    val b = (argb and 0xFF).toFloat()
                    floats.put((r - MEAN_R) * INV_STD_R)
                    floats.put((g - MEAN_G) * INV_STD_G)
                    floats.put((b - MEAN_B) * INV_STD_B)
                }

                outBuf.rewind()
                interp.run(inBuf, outBuf)
                outBuf.rewind()
                outBuf.asFloatBuffer().get(outputArray)

                val copy = FloatArray(outputArray.size)
                for (i in outputArray.indices) {
                    copy[i] = outputArray[i].coerceIn(0f, 1f)
                }
                val ms = SystemClock.uptimeMillis() - start
                if (ms > 150L) {
                    Log.d(TAG, "Segmentation inference took ${ms}ms")
                }
                return SegmentationMask(copy, outW, outH)
            } catch (e: Throwable) {
                Log.w(TAG, "Segmentation inference failed", e)
                return null
            } finally {
                if (scaled !== bitmap) {
                    scaled.recycle()
                }
            }
        }
    }

    /**
     * Float probability mask implementing FairScan's [Mask] interface at full CV_32FC1 precision
     * so adaptive thresholds (0.50..0.95) and probability scoring work accurately.
     */
    class SegmentationMask(
        private val probmap: FloatArray,
        override val width: Int,
        override val height: Int
    ) : Mask {
        override fun toMat(): Mat {
            val mat = Mat(height, width, CvType.CV_32FC1)
            mat.put(0, 0, probmap)
            return mat
        }
    }
}
