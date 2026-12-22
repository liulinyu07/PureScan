package com.purescan.app.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import com.purescan.app.data.OcrLine
import com.purescan.app.data.ScanDocument
import com.tom_roush.fontbox.ttf.TrueTypeCollection
import com.tom_roush.fontbox.ttf.TrueTypeFont
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

data class ExportResult(
    val fileName: String,
    val displayPath: String,
    val shareUri: Uri,
    val mimeType: String,
    val fileSizeBytes: Long
)

object ExportEngine {
    private const val TAG = "ExportEngine"
    private const val SUBFOLDER = "PureScan"

    private fun timestamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())

    private fun shareCacheDir(context: Context): File =
        File(context.cacheDir, "share").apply { mkdirs() }

    private fun fileProviderUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    /**
     * Packages all cropped/filtered page images inside a clean folder `<docTitle>/` and compresses
     * them into a `.zip` archive saved to `Downloads/PureScan/`.
     */
    fun exportDocumentZip(
        context: Context,
        document: ScanDocument,
        pageImageFile: (pageId: String) -> File,
        includeOcrTxt: Boolean
    ): ExportResult {
        val safeTitle = QuadGeometry.sanitizeFileName(document.title, fallback = "PureScan")
        val zipFileName = "${safeTitle}_${timestamp()}.zip"

        val entries = mutableListOf<ZipEntryData>()
        val ocrBuilder = StringBuilder()

        document.pages.forEachIndexed { index, page ->
            val imgFile = pageImageFile(page.id)
            if (imgFile.exists()) {
                val padded = String.format(Locale.US, "%02d", index + 1)
                entries.add(ZipEntryData("${padded}_page.jpg", imgFile.readBytes()))
            }
            if (includeOcrTxt && page.ocrText.isNotBlank()) {
                ocrBuilder.append("=== 第 ").append(index + 1).append(" 页 ===\n")
                ocrBuilder.append(page.ocrText.trim()).append("\n\n")
            }
        }

        if (includeOcrTxt && ocrBuilder.isNotEmpty()) {
            entries.add(
                ZipEntryData(
                    "ocr_text.txt",
                    ocrBuilder.toString().toByteArray(Charsets.UTF_8)
                )
            )
        }

        val shareFile = File(shareCacheDir(context), zipFileName)
        FileOutputStream(shareFile).use { fos ->
            ZipPacker.packIntoFolder(safeTitle, entries, fos)
        }

        val displayPath = saveFileToDownloads(context, shareFile, zipFileName, "application/zip")
        return ExportResult(
            fileName = zipFileName,
            displayPath = displayPath,
            shareUri = fileProviderUri(context, shareFile),
            mimeType = "application/zip",
            fileSizeBytes = shareFile.length()
        )
    }

    /**
     * Exports a multi-page PDF. When [searchable] is true, runs offline Chinese OCR on any page
     * missing cached lines and overlays an invisible selectable text layer (`RenderingMode.NEITHER`).
     */
    suspend fun exportDocumentPdf(
        context: Context,
        document: ScanDocument,
        pageImageFile: (pageId: String) -> File,
        searchable: Boolean,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): ExportResult {
        val safeTitle = QuadGeometry.sanitizeFileName(document.title, fallback = "PureScan")
        val suffix = if (searchable) "_可搜索" else ""
        val pdfFileName = "${safeTitle}${suffix}_${timestamp()}.pdf"
        val shareFile = File(shareCacheDir(context), pdfFileName)

        PDDocument().use { pdf ->
            val cjkFont: PDFont? = if (searchable) loadSystemChineseFont(pdf) else null
            val fallbackAsciiFont: PDFont = PDType1Font.HELVETICA
            val total = document.pages.size

            document.pages.forEachIndexed { index, page ->
                onProgress(index + 1, total)
                val imgFile = pageImageFile(page.id)
                if (!imgFile.exists()) return@forEachIndexed

                val bitmap = ImageUtils.loadOrientedBitmap(imgFile, maxDimension = 2200)
                try {
                    val isLandscape = bitmap.width > bitmap.height
                    val pageRect = if (isLandscape) {
                        PDRectangle(PDRectangle.A4.height, PDRectangle.A4.width)
                    } else {
                        PDRectangle.A4
                    }
                    val pdfPage = PDPage(pageRect)
                    pdf.addPage(pdfPage)

                    val pageW = pageRect.width
                    val pageH = pageRect.height
                    val margin = 12f
                    val availW = pageW - margin * 2
                    val availH = pageH - margin * 2
                    val scale = min(availW / bitmap.width.toFloat(), availH / bitmap.height.toFloat())
                    val drawW = bitmap.width * scale
                    val drawH = bitmap.height * scale
                    val drawX = (pageW - drawW) / 2f
                    val drawY = (pageH - drawH) / 2f

                    val pdImage = JPEGFactory.createFromImage(pdf, bitmap, 0.88f)
                    PDPageContentStream(pdf, pdfPage).use { cs ->
                        cs.drawImage(pdImage, drawX, drawY, drawW, drawH)

                        if (searchable) {
                            val ocrLines: List<OcrLine>
                            val ocrW: Float
                            val ocrH: Float
                            if (page.ocrLines.isNotEmpty() && page.ocrImageWidth > 0 && page.ocrImageHeight > 0) {
                                ocrLines = page.ocrLines
                                ocrW = page.ocrImageWidth.toFloat()
                                ocrH = page.ocrImageHeight.toFloat()
                            } else {
                                val res = OcrEngine.recognize(bitmap)
                                ocrLines = res.lines
                                ocrW = res.imageWidth.toFloat()
                                ocrH = res.imageHeight.toFloat()
                            }

                            if (ocrLines.isNotEmpty()) {
                                val fontToUse = cjkFont ?: fallbackAsciiFont
                                drawInvisibleTextLayer(
                                    cs = cs,
                                    font = fontToUse,
                                    lines = ocrLines,
                                    imgW = ocrW,
                                    imgH = ocrH,
                                    drawX = drawX,
                                    drawY = drawY,
                                    drawW = drawW,
                                    drawH = drawH
                                )
                            }
                        }
                    }
                } finally {
                    bitmap.recycle()
                }
            }

            pdf.save(shareFile)
        }

        val displayPath = saveFileToDownloads(context, shareFile, pdfFileName, "application/pdf")
        return ExportResult(
            fileName = pdfFileName,
            displayPath = displayPath,
            shareUri = fileProviderUri(context, shareFile),
            mimeType = "application/pdf",
            fileSizeBytes = shareFile.length()
        )
    }

    /**
     * Exports recognized OCR text to a UTF-8 `.txt` file saved in `Downloads/PureScan/`.
     */
    fun exportTextFile(
        context: Context,
        title: String,
        content: String
    ): ExportResult {
        val safeTitle = QuadGeometry.sanitizeFileName(title, fallback = "OCR文本")
        val txtName = "${safeTitle}_OCR_${timestamp()}.txt"
        val shareFile = File(shareCacheDir(context), txtName)
        shareFile.writeText(content, Charsets.UTF_8)

        val displayPath = saveFileToDownloads(context, shareFile, txtName, "text/plain")
        return ExportResult(
            fileName = txtName,
            displayPath = displayPath,
            shareUri = fileProviderUri(context, shareFile),
            mimeType = "text/plain",
            fileSizeBytes = shareFile.length()
        )
    }

    /**
     * Saves all processed page images into the device Gallery under `Pictures/PureScan/<docTitle>/`.
     */
    fun exportPagesToGallery(
        context: Context,
        document: ScanDocument,
        pageImageFile: (pageId: String) -> File
    ): String {
        val safeTitle = QuadGeometry.sanitizeFileName(document.title, fallback = "PureScan")
        var savedCount = 0

        document.pages.forEachIndexed { index, page ->
            val srcFile = pageImageFile(page.id)
            if (!srcFile.exists()) return@forEachIndexed
            val padded = String.format(Locale.US, "%02d", index + 1)
            val fileName = "${safeTitle}_${padded}_${timestamp()}.jpg"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_PICTURES}/$SUBFOLDER/$safeTitle"
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    values
                ) ?: return@forEachIndexed
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(srcFile).use { input -> input.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "$SUBFOLDER/$safeTitle"
                ).apply { mkdirs() }
                srcFile.copyTo(File(dir, fileName), overwrite = true)
            }
            savedCount++
        }

        return "已保存 $savedCount 张图片到 相册/$SUBFOLDER/$safeTitle"
    }

    private fun drawInvisibleTextLayer(
        cs: PDPageContentStream,
        font: PDFont,
        lines: List<OcrLine>,
        imgW: Float,
        imgH: Float,
        drawX: Float,
        drawY: Float,
        drawW: Float,
        drawH: Float
    ) {
        cs.beginText()
        cs.setRenderingMode(RenderingMode.NEITHER)

        for (line in lines) {
            val safeText = filterEncodableText(font, line.text)
            if (safeText.isBlank()) continue

            val rect = QuadGeometry.bitmapRectToPdfRect(
                boxLeft = line.left,
                boxTop = line.top,
                boxRight = line.right,
                boxBottom = line.bottom,
                imgW = imgW,
                imgH = imgH,
                drawX = drawX,
                drawY = drawY,
                drawW = drawW,
                drawH = drawH
            )
            val fontSize = (rect.height * 0.85f).coerceIn(5f, 48f)
            cs.setFont(font, fontSize)
            cs.setTextMatrix(
                com.tom_roush.pdfbox.util.Matrix.getTranslateInstance(
                    rect.x,
                    rect.y + rect.height * 0.12f
                )
            )
            try {
                val naturalWidth = (font.getStringWidth(safeText) / 1000f) * fontSize
                if (naturalWidth > 1f) {
                    val hScale = ((rect.width / naturalWidth) * 100f).coerceIn(40f, 220f)
                    cs.setHorizontalScaling(hScale)
                } else {
                    cs.setHorizontalScaling(100f)
                }
                cs.showText(safeText)
            } catch (e: Exception) {
                Log.w(TAG, "Skip unrenderable OCR line: $safeText", e)
            }
        }
        cs.setHorizontalScaling(100f)
        cs.endText()
    }

    private fun filterEncodableText(font: PDFont, raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            if (ch == '\n' || ch == '\r' || ch == '\t') {
                sb.append(' ')
                continue
            }
            val ok = runCatching {
                font.encode(ch.toString())
                true
            }.getOrDefault(false)
            if (ok) sb.append(ch)
        }
        return sb.toString().trim()
    }

    private fun loadSystemChineseFont(document: PDDocument): PDFont? {
        val candidates = listOf(
            "/system/fonts/NotoSansCJK-Regular.ttc",
            "/system/fonts/NotoSerifCJK-Regular.ttc",
            "/system/fonts/SourceHanSansCN-Regular.otf",
            "/system/fonts/DroidSansFallback.ttf",
            "/system/fonts/MiSans-Regular.ttf",
            "/system/fonts/HarmonyOS_Sans_SC_Regular.ttf"
        )

        for (path in candidates) {
            val file = File(path)
            if (!file.exists() || !file.canRead()) continue
            try {
                if (path.endsWith(".ttc", ignoreCase = true)) {
                    val ttc = TrueTypeCollection(file)
                    var picked: TrueTypeFont? = null
                    ttc.processAllFonts { ttf ->
                        val name = runCatching { ttf.name }.getOrDefault("")
                        if (picked == null || name.contains("SC", ignoreCase = true)) {
                            picked = ttf
                        }
                    }
                    if (picked != null) {
                        return PDType0Font.load(document, picked, true)
                    }
                } else {
                    return PDType0Font.load(document, file)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed loading font $path", e)
            }
        }
        return null
    }

    private fun saveFileToDownloads(
        context: Context,
        sourceFile: File,
        fileName: String,
        mimeType: String
    ): String {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$SUBFOLDER")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    values
                ) ?: return sourceFile.absolutePath

                context.contentResolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input -> input.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
                "下载/$SUBFOLDER/$fileName"
            } else {
                val downloadsDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    SUBFOLDER
                ).apply { mkdirs() }
                val dest = File(downloadsDir, fileName)
                sourceFile.copyTo(dest, overwrite = true)
                dest.absolutePath
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed saving to Downloads, using cache file", e)
            "应用缓存/$fileName"
        }
    }
}
