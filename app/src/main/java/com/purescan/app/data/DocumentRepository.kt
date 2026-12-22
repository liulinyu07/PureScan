package com.purescan.app.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.purescan.app.engine.DocumentProcessor
import com.purescan.app.engine.ImageUtils
import com.purescan.app.engine.OcrResult
import com.purescan.app.engine.QuadPoints
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class DocumentRepository(private val context: Context) {

    private val docsRoot: File
        get() = File(context.filesDir, "documents").apply { mkdirs() }

    private fun docDir(docId: String): File = File(docsRoot, docId).apply { mkdirs() }

    private fun metaFile(docId: String): File = File(docDir(docId), "meta.json")

    fun rawFile(docId: String, page: ScanPage): File = File(docDir(docId), page.rawFileName)

    fun processedFile(docId: String, page: ScanPage): File = File(docDir(docId), page.processedFileName)

    fun processedFile(docId: String, pageId: String): File {
        val doc = loadDocument(docId)
        val page = doc?.pages?.firstOrNull { it.id == pageId }
        return if (page != null) {
            processedFile(docId, page)
        } else {
            File(docDir(docId), "proc_$pageId.jpg")
        }
    }

    fun listDocuments(): List<ScanDocument> {
        val dirs = docsRoot.listFiles { f -> f.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val meta = File(dir, "meta.json")
            if (!meta.exists()) return@mapNotNull null
            runCatching {
                ScanDocument.fromJson(JSONObject(meta.readText(Charsets.UTF_8)))
            }.getOrNull()
        }.sortedByDescending { it.updatedAt }
    }

    fun loadDocument(docId: String): ScanDocument? {
        val file = metaFile(docId)
        if (!file.exists()) return null
        return runCatching {
            ScanDocument.fromJson(JSONObject(file.readText(Charsets.UTF_8)))
        }.getOrNull()
    }

    fun saveDocument(doc: ScanDocument) {
        val file = metaFile(doc.id)
        file.parentFile?.mkdirs()
        file.writeText(doc.toJson().toString(), Charsets.UTF_8)
    }

    fun deleteDocument(docId: String) {
        File(docsRoot, docId).deleteRecursively()
    }

    fun renameDocument(docId: String, newTitle: String): ScanDocument? {
        val doc = loadDocument(docId) ?: return null
        val updated = doc.copy(title = newTitle.trim().ifEmpty { doc.title }, updatedAt = System.currentTimeMillis())
        saveDocument(updated)
        return updated
    }

    fun defaultDocumentTitle(prefix: String = "扫描文档"): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.getDefault())
        return "$prefix ${fmt.format(Date())}"
    }

    /**
     * Imports a batch of raw camera files or gallery URIs into a new or existing document,
     * automatically running OpenCV corner detection, perspective warp, and shadow-removal enhance.
     */
    fun importAndAutoScan(
        targetDocId: String?,
        sources: List<Bitmap>,
        defaultFilter: ScanFilter = ScanFilter.ENHANCE,
        titlePrefix: String = "扫描文档",
        autoCrop: Boolean = true,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): ScanDocument {
        val now = System.currentTimeMillis()
        val existing = targetDocId?.let { loadDocument(it) }
        val docId = existing?.id ?: UUID.randomUUID().toString()
        val dir = docDir(docId)
        val newPages = existing?.pages?.toMutableList() ?: mutableListOf()

        sources.forEachIndexed { idx, rawBmp ->
            onProgress(idx + 1, sources.size)
            val pageId = UUID.randomUUID().toString()
            val rawName = "raw_$pageId.jpg"
            val procName = "proc_$pageId.jpg"

            ImageUtils.saveBitmapJpeg(rawBmp, File(dir, rawName), quality = 95)

            val quad = if (autoCrop) {
                DocumentProcessor.detectDocumentCorners(rawBmp)
            } else {
                QuadPoints.fullImage()
            }
            val warped = DocumentProcessor.warpPerspective(rawBmp, quad, rotationDeg = 0)
            val processed = DocumentProcessor.applyFilter(warped, defaultFilter)
            if (processed !== warped) warped.recycle()

            ImageUtils.saveBitmapJpeg(processed, File(dir, procName), quality = 95)
            processed.recycle()

            newPages.add(
                ScanPage(
                    id = pageId,
                    rawFileName = rawName,
                    processedFileName = procName,
                    quad = quad,
                    rotationDeg = 0,
                    filter = defaultFilter
                )
            )
        }

        val doc = ScanDocument(
            id = docId,
            title = existing?.title ?: defaultDocumentTitle(titlePrefix),
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
            pages = newPages
        )
        saveDocument(doc)
        return doc
    }

    fun updatePageProcessing(
        docId: String,
        pageId: String,
        quad: QuadPoints,
        rotationDeg: Int,
        filter: ScanFilter
    ): ScanDocument? {
        val doc = loadDocument(docId) ?: return null
        val idx = doc.pages.indexOfFirst { it.id == pageId }
        if (idx < 0) return null
        val page = doc.pages[idx]
        val raw = ImageUtils.loadOrientedBitmap(rawFile(docId, page), maxDimension = 3000)
        try {
            val warped = DocumentProcessor.warpPerspective(raw, quad, rotationDeg)
            val filtered = DocumentProcessor.applyFilter(warped, filter)
            if (filtered !== warped) warped.recycle()
            ImageUtils.saveBitmapJpeg(filtered, processedFile(docId, page), quality = 95)
            filtered.recycle()
        } finally {
            raw.recycle()
        }

        val updatedPage = page.copy(
            quad = quad,
            rotationDeg = ((rotationDeg % 360) + 360) % 360,
            filter = filter,
            // Invalidate old OCR coordinates after crop/rotate changed geometry
            ocrText = if (quad == page.quad && rotationDeg == page.rotationDeg) page.ocrText else "",
            ocrLines = if (quad == page.quad && rotationDeg == page.rotationDeg) page.ocrLines else emptyList(),
            ocrImageWidth = if (quad == page.quad && rotationDeg == page.rotationDeg) page.ocrImageWidth else 0,
            ocrImageHeight = if (quad == page.quad && rotationDeg == page.rotationDeg) page.ocrImageHeight else 0
        )
        val newPages = doc.pages.toMutableList().apply { set(idx, updatedPage) }
        val updated = doc.copy(pages = newPages, updatedAt = System.currentTimeMillis())
        saveDocument(updated)
        return updated
    }

    fun applyFilterToAllPages(
        docId: String,
        filter: ScanFilter,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): ScanDocument? {
        val doc = loadDocument(docId) ?: return null
        val newPages = doc.pages.mapIndexed { idx, page ->
            onProgress(idx + 1, doc.pages.size)
            val raw = ImageUtils.loadOrientedBitmap(rawFile(docId, page), maxDimension = 3000)
            try {
                val warped = DocumentProcessor.warpPerspective(raw, page.quad, page.rotationDeg)
                val filtered = DocumentProcessor.applyFilter(warped, filter)
                if (filtered !== warped) warped.recycle()
                ImageUtils.saveBitmapJpeg(filtered, processedFile(docId, page), quality = 95)
                filtered.recycle()
            } finally {
                raw.recycle()
            }
            page.copy(filter = filter)
        }
        val updated = doc.copy(pages = newPages, updatedAt = System.currentTimeMillis())
        saveDocument(updated)
        return updated
    }

    fun updatePageOcr(docId: String, pageId: String, result: OcrResult): ScanDocument? {
        val doc = loadDocument(docId) ?: return null
        val idx = doc.pages.indexOfFirst { it.id == pageId }
        if (idx < 0) return null
        val page = doc.pages[idx]
        val newPages = doc.pages.toMutableList().apply {
            set(
                idx,
                page.copy(
                    ocrText = result.fullText,
                    ocrLines = result.lines,
                    ocrImageWidth = result.imageWidth,
                    ocrImageHeight = result.imageHeight
                )
            )
        }
        val updated = doc.copy(pages = newPages, updatedAt = System.currentTimeMillis())
        saveDocument(updated)
        return updated
    }

    fun deletePage(docId: String, pageId: String): ScanDocument? {
        val doc = loadDocument(docId) ?: return null
        val target = doc.pages.firstOrNull { it.id == pageId } ?: return doc
        rawFile(docId, target).delete()
        processedFile(docId, target).delete()
        val remaining = doc.pages.filterNot { it.id == pageId }
        val updated = doc.copy(pages = remaining, updatedAt = System.currentTimeMillis())
        saveDocument(updated)
        return updated
    }

    fun movePage(docId: String, pageId: String, delta: Int): ScanDocument? {
        val doc = loadDocument(docId) ?: return null
        val idx = doc.pages.indexOfFirst { it.id == pageId }
        val targetIdx = idx + delta
        if (idx < 0 || targetIdx !in doc.pages.indices) return doc
        val mutable = doc.pages.toMutableList()
        val item = mutable.removeAt(idx)
        mutable.add(targetIdx, item)
        val updated = doc.copy(pages = mutable, updatedAt = System.currentTimeMillis())
        saveDocument(updated)
        return updated
    }

    fun loadBitmapsFromUris(uris: List<Uri>): List<Bitmap> {
        return uris.mapNotNull { uri ->
            runCatching { ImageUtils.loadOrientedBitmap(context, uri, maxDimension = 3000) }.getOrNull()
        }
    }

    fun loadBitmapsFromFiles(files: List<File>): List<Bitmap> {
        return files.mapNotNull { file ->
            runCatching { ImageUtils.loadOrientedBitmap(file, maxDimension = 3000) }.getOrNull()
        }
    }
}
