package com.purescan.app

import android.app.Application
import android.util.Log
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import org.opencv.android.OpenCVLoader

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
