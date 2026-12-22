package com.purescan.app.engine

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.purescan.app.data.OcrLine
import kotlinx.coroutines.tasks.await

data class OcrResult(
    val fullText: String,
    val lines: List<OcrLine>,
    val imageWidth: Int,
    val imageHeight: Int
)

/**
 * Fully offline bundled Chinese + English OCR powered by Google ML Kit
 * (`com.google.mlkit:text-recognition-chinese:16.0.1` — model packaged inside APK,
 * no Google Play Services or internet required).
 */
object OcrEngine {

    private val recognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    suspend fun recognize(bitmap: Bitmap): OcrResult {
        val input = InputImage.fromBitmap(bitmap, 0)
        val visionText = recognizer.process(input).await()

        val lines = mutableListOf<OcrLine>()
        val sb = StringBuilder()

        for (block in visionText.textBlocks) {
            if (sb.isNotEmpty()) sb.append("\n")
            for (line in block.lines) {
                val txt = line.text.trim()
                if (txt.isEmpty()) continue
                sb.append(txt).append("\n")
                val box = line.boundingBox
                if (box != null) {
                    lines.add(
                        OcrLine(
                            text = txt,
                            left = box.left.toFloat(),
                            top = box.top.toFloat(),
                            right = box.right.toFloat(),
                            bottom = box.bottom.toFloat()
                        )
                    )
                }
            }
        }

        return OcrResult(
            fullText = sb.toString().trim(),
            lines = lines,
            imageWidth = bitmap.width,
            imageHeight = bitmap.height
        )
    }
}
