package com.purescan.app.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.purescan.app.data.DocumentRepository
import com.purescan.app.data.ScanDocument
import com.purescan.app.data.ScanFilter
import com.purescan.app.engine.DocumentProcessor
import com.purescan.app.engine.ExportEngine
import com.purescan.app.engine.ExportResult
import com.purescan.app.engine.IdCardStitcher
import com.purescan.app.engine.ImageUtils
import com.purescan.app.engine.OcrEngine
import com.purescan.app.engine.QuadPoints
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Screen {
    data object Home : Screen
    data class Camera(val targetDocId: String? = null, val isIdCardSlot: IdCardSlot? = null) : Screen
    data class DocumentDetail(val docId: String) : Screen
    data class CropEdit(val docId: String, val pageId: String) : Screen
    data object IdCardMode : Screen
}

enum class IdCardSlot(val label: String) {
    FRONT("身份证正面（人像面）"),
    BACK("身份证反面（国徽面）")
}

data class IdCardSideData(
    val rawFile: File,
    val quad: QuadPoints,
    val filter: ScanFilter = ScanFilter.ENHANCE
)

data class OcrSheetState(
    val title: String,
    val text: String
)

data class ScannerUiState(
    val screen: Screen = Screen.Home,
    val documents: List<ScanDocument> = emptyList(),
    val busyMessage: String? = null,
    val toastMessage: String? = null,
    val lastExport: ExportResult? = null,
    val ocrSheet: OcrSheetState? = null,
    val idFront: IdCardSideData? = null,
    val idBack: IdCardSideData? = null,
    val idFilter: ScanFilter = ScanFilter.ENHANCE,
    val refreshTick: Long = 0L
)

class ScannerViewModel(application: Application) : AndroidViewModel(application) {
    val repository = DocumentRepository(application.applicationContext)
    private val appContext get() = getApplication<Application>().applicationContext

    private val _uiState = MutableStateFlow(ScannerUiState())
    val uiState: StateFlow<ScannerUiState> = _uiState.asStateFlow()

    init {
        reloadDocuments()
    }

    fun reloadDocuments() {
        viewModelScope.launch(Dispatchers.IO) {
            val docs = repository.listDocuments()
            _uiState.update { it.copy(documents = docs, refreshTick = System.currentTimeMillis()) }
        }
    }

    fun navigate(screen: Screen) {
        _uiState.update { it.copy(screen = screen) }
    }

    fun navigateBack() {
        val current = _uiState.value.screen
        val next = when (current) {
            is Screen.Home -> Screen.Home
            is Screen.Camera -> when {
                current.isIdCardSlot != null -> Screen.IdCardMode
                current.targetDocId != null -> Screen.DocumentDetail(current.targetDocId)
                else -> Screen.Home
            }
            is Screen.CropEdit -> Screen.DocumentDetail(current.docId)
            is Screen.DocumentDetail -> Screen.Home
            is Screen.IdCardMode -> Screen.Home
        }
        _uiState.update { it.copy(screen = next) }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    fun dismissExportDialog() {
        _uiState.update { it.copy(lastExport = null) }
    }

    fun dismissOcrSheet() {
        _uiState.update { it.copy(ocrSheet = null) }
    }

    fun currentDocument(docId: String): ScanDocument? {
        return _uiState.value.documents.firstOrNull { it.id == docId }
            ?: repository.loadDocument(docId)
    }

    fun importCameraFiles(targetDocId: String?, files: List<File>) {
        if (files.isEmpty()) {
            navigateBack()
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在自动切边与增强 (0/${files.size})...") }
            val result = withContext(Dispatchers.IO) {
                val bitmaps = repository.loadBitmapsFromFiles(files)
                try {
                    val doc = repository.importAndAutoScan(
                        targetDocId = targetDocId,
                        sources = bitmaps,
                        defaultFilter = ScanFilter.ENHANCE,
                        onProgress = { cur, total ->
                            _uiState.update { it.copy(busyMessage = "正在自动切边与增强 ($cur/$total)...") }
                        }
                    )
                    files.forEach { it.delete() }
                    doc
                } finally {
                    bitmaps.forEach { it.recycle() }
                }
            }
            reloadDocuments()
            _uiState.update {
                it.copy(
                    busyMessage = null,
                    screen = Screen.DocumentDetail(result.id),
                    toastMessage = "已完成 ${files.size} 页自动切边与增亮"
                )
            }
        }
    }

    fun importGalleryUris(targetDocId: String?, uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在导入并自动切边 (0/${uris.size})...") }
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val bitmaps = repository.loadBitmapsFromUris(uris)
                    if (bitmaps.isEmpty()) throw IllegalStateException("未能读取选中的图片")
                    try {
                        repository.importAndAutoScan(
                            targetDocId = targetDocId,
                            sources = bitmaps,
                            defaultFilter = ScanFilter.ENHANCE,
                            onProgress = { cur, total ->
                                _uiState.update { it.copy(busyMessage = "正在导入并自动切边 ($cur/$total)...") }
                            }
                        )
                    } finally {
                        bitmaps.forEach { it.recycle() }
                    }
                }
            }
            result.onSuccess { doc ->
                reloadDocuments()
                _uiState.update {
                    it.copy(
                        busyMessage = null,
                        screen = Screen.DocumentDetail(doc.id),
                        toastMessage = "已自动切边 ${uris.size} 张图片，可直接打包 ZIP 或导出 PDF"
                    )
                }
            }.onFailure { e ->
                _uiState.update {
                    it.copy(busyMessage = null, toastMessage = "导入失败：${e.message}")
                }
            }
        }
    }

    fun savePageEdit(
        docId: String,
        pageId: String,
        quad: QuadPoints,
        rotationDeg: Int,
        filter: ScanFilter
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在应用透视矫正与滤镜...") }
            withContext(Dispatchers.IO) {
                repository.updatePageProcessing(docId, pageId, quad, rotationDeg, filter)
            }
            reloadDocuments()
            _uiState.update {
                it.copy(
                    busyMessage = null,
                    screen = Screen.DocumentDetail(docId),
                    toastMessage = "已保存切边与滤镜"
                )
            }
        }
    }

    fun applyFilterToAll(docId: String, filter: ScanFilter) {
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在批量应用「${filter.label}」滤镜...") }
            withContext(Dispatchers.IO) {
                repository.applyFilterToAllPages(docId, filter) { cur, total ->
                    _uiState.update { it.copy(busyMessage = "批量滤镜 ($cur/$total)...") }
                }
            }
            reloadDocuments()
            _uiState.update {
                it.copy(
                    busyMessage = null,
                    screen = Screen.DocumentDetail(docId),
                    toastMessage = "已对全部页面应用「${filter.label}」"
                )
            }
        }
    }

    fun renameDocument(docId: String, newTitle: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.renameDocument(docId, newTitle)
            reloadDocuments()
        }
    }

    fun deleteDocument(docId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteDocument(docId)
            val docs = repository.listDocuments()
            _uiState.update {
                it.copy(
                    documents = docs,
                    screen = if (it.screen is Screen.DocumentDetail && it.screen.docId == docId) Screen.Home else it.screen,
                    toastMessage = "已删除文档"
                )
            }
        }
    }

    fun deletePage(docId: String, pageId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = repository.deletePage(docId, pageId)
            val docs = repository.listDocuments()
            _uiState.update {
                it.copy(
                    documents = docs,
                    refreshTick = System.currentTimeMillis(),
                    screen = if (updated == null || updated.pages.isEmpty()) Screen.Home else it.screen
                )
            }
        }
    }

    fun movePage(docId: String, pageId: String, delta: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.movePage(docId, pageId, delta)
            reloadDocuments()
        }
    }

    fun runOcrForPage(docId: String, pageId: String) {
        val doc = currentDocument(docId) ?: return
        val page = doc.pages.firstOrNull { it.id == pageId } ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在离线识别中文文字...") }
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val bmp = ImageUtils.loadOrientedBitmap(
                        repository.processedFile(docId, page),
                        maxDimension = 2200
                    )
                    try {
                        val ocr = OcrEngine.recognize(bmp)
                        repository.updatePageOcr(docId, pageId, ocr)
                        ocr.fullText
                    } finally {
                        bmp.recycle()
                    }
                }
            }
            reloadDocuments()
            result.onSuccess { text ->
                _uiState.update {
                    it.copy(
                        busyMessage = null,
                        ocrSheet = OcrSheetState(
                            title = "第 ${doc.pages.indexOf(page) + 1} 页 OCR 识别结果",
                            text = text.ifBlank { "未识别到文字，可尝试切换为「增亮去阴影」或「黑白打印」后再识别。" }
                        )
                    )
                }
            }.onFailure { e ->
                _uiState.update { it.copy(busyMessage = null, toastMessage = "OCR 失败：${e.message}") }
            }
        }
    }

    fun runOcrForDocument(docId: String) {
        val doc = currentDocument(docId) ?: return
        if (doc.pages.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在离线识别全文 (0/${doc.pages.size})...") }
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val sb = StringBuilder()
                    doc.pages.forEachIndexed { idx, page ->
                        _uiState.update {
                            it.copy(busyMessage = "正在离线识别全文 (${idx + 1}/${doc.pages.size})...")
                        }
                        val bmp = ImageUtils.loadOrientedBitmap(
                            repository.processedFile(docId, page),
                            maxDimension = 2200
                        )
                        try {
                            val ocr = OcrEngine.recognize(bmp)
                            repository.updatePageOcr(docId, page.id, ocr)
                            if (doc.pages.size > 1) {
                                sb.append("=== 第 ").append(idx + 1).append(" 页 ===\n")
                            }
                            sb.append(ocr.fullText.ifBlank { "(未检测到文字)" }).append("\n\n")
                        } finally {
                            bmp.recycle()
                        }
                    }
                    sb.toString().trim()
                }
            }
            reloadDocuments()
            result.onSuccess { text ->
                _uiState.update {
                    it.copy(
                        busyMessage = null,
                        ocrSheet = OcrSheetState(
                            title = "${doc.title} · 全文 OCR",
                            text = text
                        )
                    )
                }
            }.onFailure { e ->
                _uiState.update { it.copy(busyMessage = null, toastMessage = "OCR 失败：${e.message}") }
            }
        }
    }

    fun exportZip(docId: String, includeOcrTxt: Boolean) {
        val doc = currentDocument(docId) ?: return
        if (doc.pages.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在整理文件夹并打包 ZIP 压缩包...") }
            val res = runCatching {
                withContext(Dispatchers.IO) {
                    ExportEngine.exportDocumentZip(
                        context = appContext,
                        document = doc,
                        pageImageFile = { pageId -> repository.processedFile(docId, pageId) },
                        includeOcrTxt = includeOcrTxt
                    )
                }
            }
            res.onSuccess { export ->
                _uiState.update { it.copy(busyMessage = null, lastExport = export) }
            }.onFailure { e ->
                _uiState.update { it.copy(busyMessage = null, toastMessage = "打包 ZIP 失败：${e.message}") }
            }
        }
    }

    fun exportPdf(docId: String, searchable: Boolean) {
        val doc = currentDocument(docId) ?: return
        if (doc.pages.isEmpty()) return
        viewModelScope.launch {
            val label = if (searchable) "正在生成双层可搜索 PDF..." else "正在生成 PDF..."
            _uiState.update { it.copy(busyMessage = label) }
            val res = runCatching {
                withContext(Dispatchers.IO) {
                    ExportEngine.exportDocumentPdf(
                        context = appContext,
                        document = doc,
                        pageImageFile = { pageId -> repository.processedFile(docId, pageId) },
                        searchable = searchable,
                        onProgress = { cur, total ->
                            val prefix = if (searchable) "正在 OCR 并生成双层 PDF" else "正在生成 PDF"
                            _uiState.update { it.copy(busyMessage = "$prefix ($cur/$total)...") }
                        }
                    )
                }
            }
            res.onSuccess { export ->
                _uiState.update { it.copy(busyMessage = null, lastExport = export) }
            }.onFailure { e ->
                _uiState.update { it.copy(busyMessage = null, toastMessage = "导出 PDF 失败：${e.message}") }
            }
        }
    }

    fun exportOcrText(title: String, text: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在导出 TXT 文件...") }
            val res = runCatching {
                withContext(Dispatchers.IO) {
                    ExportEngine.exportTextFile(appContext, title, text)
                }
            }
            res.onSuccess { export ->
                _uiState.update { it.copy(busyMessage = null, lastExport = export) }
            }.onFailure { e ->
                _uiState.update { it.copy(busyMessage = null, toastMessage = "导出 TXT 失败：${e.message}") }
            }
        }
    }

    fun exportToGallery(docId: String) {
        val doc = currentDocument(docId) ?: return
        if (doc.pages.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在保存图片到相册...") }
            val msg = runCatching {
                withContext(Dispatchers.IO) {
                    ExportEngine.exportPagesToGallery(
                        context = appContext,
                        document = doc,
                        pageImageFile = { pageId -> repository.processedFile(docId, pageId) }
                    )
                }
            }.getOrElse { "保存失败：${it.message}" }
            _uiState.update { it.copy(busyMessage = null, toastMessage = msg) }
        }
    }

    // --- ID Card A4 Stitcher ---

    fun setIdCardImageFromFile(slot: IdCardSlot, file: File) {
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在自动识别证件边缘...") }
            val side = withContext(Dispatchers.IO) {
                val bmp = ImageUtils.loadOrientedBitmap(file, maxDimension = 2000)
                val destDir = File(appContext.cacheDir, "idcard").apply { mkdirs() }
                val destFile = File(destDir, "${slot.name.lowercase()}_${System.currentTimeMillis()}.jpg")
                ImageUtils.saveBitmapJpeg(bmp, destFile, quality = 93)
                val quad = DocumentProcessor.detectDocumentCorners(bmp)
                bmp.recycle()
                file.delete()
                IdCardSideData(rawFile = destFile, quad = quad, filter = _uiState.value.idFilter)
            }
            _uiState.update {
                it.copy(
                    busyMessage = null,
                    screen = Screen.IdCardMode,
                    idFront = if (slot == IdCardSlot.FRONT) side else it.idFront,
                    idBack = if (slot == IdCardSlot.BACK) side else it.idBack
                )
            }
        }
    }

    fun setIdCardImageFromUri(slot: IdCardSlot, uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在自动识别证件边缘...") }
            val res = runCatching {
                withContext(Dispatchers.IO) {
                    val bmp = ImageUtils.loadOrientedBitmap(appContext, uri, maxDimension = 2000)
                    val destDir = File(appContext.cacheDir, "idcard").apply { mkdirs() }
                    val destFile = File(destDir, "${slot.name.lowercase()}_${System.currentTimeMillis()}.jpg")
                    ImageUtils.saveBitmapJpeg(bmp, destFile, quality = 93)
                    val quad = DocumentProcessor.detectDocumentCorners(bmp)
                    bmp.recycle()
                    IdCardSideData(rawFile = destFile, quad = quad, filter = _uiState.value.idFilter)
                }
            }
            res.onSuccess { side ->
                _uiState.update {
                    it.copy(
                        busyMessage = null,
                        idFront = if (slot == IdCardSlot.FRONT) side else it.idFront,
                        idBack = if (slot == IdCardSlot.BACK) side else it.idBack
                    )
                }
            }.onFailure { e ->
                _uiState.update { it.copy(busyMessage = null, toastMessage = "读取证件照失败：${e.message}") }
            }
        }
    }

    fun setIdCardFilter(filter: ScanFilter) {
        _uiState.update { it.copy(idFilter = filter) }
    }

    fun generateIdCardA4Document() {
        val front = _uiState.value.idFront ?: return
        val back = _uiState.value.idBack ?: return
        val filter = _uiState.value.idFilter
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在按 1:1 比例合成 A4 证件照...") }
            val res = runCatching {
                withContext(Dispatchers.IO) {
                    val frontRaw = ImageUtils.loadOrientedBitmap(front.rawFile, maxDimension = 2000)
                    val backRaw = ImageUtils.loadOrientedBitmap(back.rawFile, maxDimension = 2000)
                    val frontWarped = DocumentProcessor.warpPerspective(frontRaw, front.quad)
                    val backWarped = DocumentProcessor.warpPerspective(backRaw, back.quad)
                    val frontProc = DocumentProcessor.applyFilter(frontWarped, filter)
                    val backProc = DocumentProcessor.applyFilter(backWarped, filter)
                    val a4: Bitmap = IdCardStitcher.stitchToA4(frontProc, backProc)
                    try {
                        repository.importAndAutoScan(
                            targetDocId = null,
                            sources = listOf(a4),
                            defaultFilter = ScanFilter.ORIGINAL,
                            titlePrefix = "身份证A4拼图",
                            autoCrop = false
                        )
                    } finally {
                        frontRaw.recycle()
                        backRaw.recycle()
                        if (frontWarped !== frontProc) frontWarped.recycle()
                        if (backWarped !== backProc) backWarped.recycle()
                        frontProc.recycle()
                        backProc.recycle()
                        a4.recycle()
                    }
                }
            }
            reloadDocuments()
            res.onSuccess { doc ->
                _uiState.update {
                    it.copy(
                        busyMessage = null,
                        screen = Screen.DocumentDetail(doc.id),
                        toastMessage = "已生成标准 A4 身份证拼图，可直接导出 PDF/ZIP/图片"
                    )
                }
            }.onFailure { e ->
                _uiState.update { it.copy(busyMessage = null, toastMessage = "合成失败：${e.message}") }
            }
        }
    }

    fun clearIdCardDraft() {
        _uiState.update { it.copy(idFront = null, idBack = null) }
    }

    fun buildShareIntent(export: ExportResult): Intent {
        return Intent(Intent.ACTION_SEND).apply {
            type = export.mimeType
            putExtra(Intent.EXTRA_STREAM, export.shareUri)
            putExtra(Intent.EXTRA_SUBJECT, export.fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
