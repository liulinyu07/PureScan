package com.purescan.app

import android.app.Application
import android.util.Log
import com.purescan.app.engine.DocAlignerDetector
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import org.opencv.android.OpenCVLoader
import kotlin.concurrent.thread

class PureScanApp : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        openCvReady = runCatching {
            OpenCVLoader.initLocal()
        }.getOrElse { e ->
            Log.e(TAG, "OpenCV init failed", e)
            false
        }
        Log.i(TAG, "OpenCV ready: $openCvReady")

        runCatching {
            PDFBoxResourceLoader.init(applicationContext)
        }.onFailure { e ->
            Log.e(TAG, "PDFBox init failed", e)
        }

        // Pre-warm DocAligner ONNX model off the main thread so camera launches instantly.
        thread(start = true, isDaemon = true, name = "docaligner-init") {
            DocAlignerDetector.init(applicationContext)
        }
    }

    companion object {
        private const val TAG = "PureScanApp"
        lateinit var instance: PureScanApp
            private set

        @Volatile
        var openCvReady: Boolean = false
            private set
    }
}
