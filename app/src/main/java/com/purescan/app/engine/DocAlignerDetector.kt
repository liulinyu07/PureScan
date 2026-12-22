package com.purescan.app.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.nio.FloatBuffer

/**
 * Offline neural document corner detector powered by Apache-2.0 DocAligner (LCNet100 BiFPN)
 * running locally on CPU via ONNX Runtime Android.
 *
 * Input tensor  : "img"     -> float32 [1, 3, 256, 256] (RGB planar CHW, normalized / 255f)
 * Output tensor : "heatmap" -> float32 [1, 4, 128, 128]
 */
object DocAlignerDetector {
    private const val TAG = "DocAlignerDetector"
    private const val MODEL_ASSET = "docaligner_lcnet100.onnx"
    private const val INPUT_SIZE = 256
    private const val PLANE_SIZE = INPUT_SIZE * INPUT_SIZE
    private const val HEATMAP_SIZE = 128

    private val sessionLock = Any()
    private val inputShape = longArrayOf(1L, 3L, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
    private val pixelBuffer = IntArray(PLANE_SIZE)
    private val inputData = FloatArray(3 * PLANE_SIZE)

    @Volatile
    private var env: OrtEnvironment? = null

    @Volatile
    private var session: OrtSession? = null

    @Volatile
    private var appContext: Context? = null

    @Volatile
    var isReady: Boolean = false
        private set

    fun init(context: Context) {
        appContext = context.applicationContext
        ensureSession()
    }

    private fun ensureSession(): OrtSession? {
        session?.let { return it }
        synchronized(sessionLock) {
            session?.let { return it }
            val ctx = appContext ?: return null
            return try {
                val modelBytes = ctx.assets.open(MODEL_ASSET).use { it.readBytes() }
                val ortEnv = OrtEnvironment.getEnvironment()
                val options = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(2)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }
                val ortSession = ortEnv.createSession(modelBytes, options)
                env = ortEnv
                session = ortSession
                isReady = true
                Log.i(TAG, "DocAligner ONNX model loaded (${modelBytes.size} bytes)")
                ortSession
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load DocAligner ONNX model", e)
                isReady = false
                null
            }
        }
    }

    /**
     * Detects the 4 corners of a document inside [bitmap] in normalized [0..1] coordinates.
     * Returns `null` if no confident convex document quadrilateral is detected.
     */
    fun detect(bitmap: Bitmap, threshold: Float = 0.25f): QuadPoints? {
        val ortSession = ensureSession() ?: return null
        val ortEnv = env ?: return null

        synchronized(sessionLock) {
            val resized = if (bitmap.width == INPUT_SIZE && bitmap.height == INPUT_SIZE) {
                bitmap
            } else {
                Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)
            }

            var inputTensor: OnnxTensor? = null
            var result: OrtSession.Result? = null
            try {
                resized.getPixels(pixelBuffer, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
                val inv255 = 1f / 255f
                for (i in 0 until PLANE_SIZE) {
                    val argb = pixelBuffer[i]
                    inputData[i] = ((argb shr 16) and 0xFF) * inv255
                    inputData[i + PLANE_SIZE] = ((argb shr 8) and 0xFF) * inv255
                    inputData[i + PLANE_SIZE * 2] = (argb and 0xFF) * inv255
                }

                inputTensor = OnnxTensor.createTensor(
                    ortEnv,
                    FloatBuffer.wrap(inputData),
                    inputShape
                )
                result = ortSession.run(mapOf("img" to inputTensor))

                val outputObj = result.get("heatmap").orElse(null)
                    ?: result.get(0)
                val outTensor = outputObj as? OnnxTensor ?: return null
                val outBuf = outTensor.floatBuffer
                val info = outTensor.info
                val shape = info.shape
                val hmH = if (shape.size == 4) shape[2].toInt() else HEATMAP_SIZE
                val hmW = if (shape.size == 4) shape[3].toInt() else HEATMAP_SIZE
                val expected = 4 * hmH * hmW
                if (outBuf.remaining() < expected) return null

                val flat = FloatArray(expected)
                outBuf.get(flat, 0, expected)

                return DocAlignerPostprocess.decodeHeatmap(flat, hmW, hmH, threshold)
            } catch (e: Exception) {
                Log.w(TAG, "DocAligner inference error", e)
                return null
            } finally {
                result?.close()
                inputTensor?.close()
                if (resized !== bitmap) {
                    resized.recycle()
                }
            }
        }
    }
}
