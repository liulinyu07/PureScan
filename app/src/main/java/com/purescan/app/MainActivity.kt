package com.purescan.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.purescan.app.ui.CameraScreen
import com.purescan.app.ui.CropEditScreen
import com.purescan.app.ui.DocumentDetailScreen
import com.purescan.app.ui.HomeScreen
import com.purescan.app.ui.IdCardScreen
import com.purescan.app.ui.IdCardSlot
import com.purescan.app.ui.ScannerViewModel
import com.purescan.app.ui.Screen
import com.purescan.app.ui.theme.BrandAccent
import com.purescan.app.ui.theme.BrandPrimary
import com.purescan.app.ui.theme.PureScanTheme
import com.purescan.app.ui.theme.TextSecondary

class MainActivity : ComponentActivity() {
    private val viewModel: ScannerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PureScanTheme {
                PureScanRoot(viewModel = viewModel)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PureScanRoot(viewModel: ScannerViewModel) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var pendingGalleryTargetDocId by remember { mutableStateOf<String?>(null) }
    var pendingIdCardSlot by remember { mutableStateOf<IdCardSlot?>(null) }

    val multiGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            viewModel.importGalleryUris(pendingGalleryTargetDocId, uris)
        }
    }

    val singleIdGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        val slot = pendingIdCardSlot
        if (uri != null && slot != null) {
            viewModel.setIdCardImageFromUri(slot, uri)
        }
    }

    LaunchedEffect(state.toastMessage) {
        val msg = state.toastMessage
        if (msg != null) {
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            viewModel.clearToast()
        }
    }

    BackHandler(enabled = state.screen !is Screen.Home) {
        viewModel.navigateBack()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (val screen = state.screen) {
            is Screen.Home -> {
                HomeScreen(
                    documents = state.documents,
                    refreshTick = state.refreshTick,
                    thumbnailFile = { doc ->
                        doc.pages.firstOrNull()?.let { viewModel.repository.processedFile(doc.id, it) }
                    },
                    onStartCamera = { viewModel.navigate(Screen.Camera()) },
                    onPickGalleryBatch = {
                        pendingGalleryTargetDocId = null
                        multiGalleryLauncher.launch("image/*")
                    },
                    onOpenIdCard = { viewModel.navigate(Screen.IdCardMode) },
                    onOpenDocument = { docId -> viewModel.navigate(Screen.DocumentDetail(docId)) },
                    onQuickZip = { docId -> viewModel.exportZip(docId, includeOcrTxt = true) },
                    onRenameDocument = { docId, title -> viewModel.renameDocument(docId, title) },
                    onDeleteDocument = { docId -> viewModel.deleteDocument(docId) }
                )
            }

            is Screen.Camera -> {
                CameraScreen(
                    idCardSlot = screen.isIdCardSlot,
                    onBack = { viewModel.navigateBack() },
                    onCapturedFiles = { files ->
                        val slot = screen.isIdCardSlot
                        if (slot != null && files.isNotEmpty()) {
                            viewModel.setIdCardImageFromFile(slot, files.first())
                        } else {
                            viewModel.importCameraFiles(screen.targetDocId, files)
                        }
                    },
                    onPickGallery = {
                        val slot = screen.isIdCardSlot
                        if (slot != null) {
                            pendingIdCardSlot = slot
                            singleIdGalleryLauncher.launch("image/*")
                        } else {
                            pendingGalleryTargetDocId = screen.targetDocId
                            multiGalleryLauncher.launch("image/*")
                        }
                    }
                )
            }

            is Screen.DocumentDetail -> {
                val doc = state.documents.firstOrNull { it.id == screen.docId }
                if (doc == null) {
                    LaunchedEffect(Unit) { viewModel.navigate(Screen.Home) }
                } else {
                    DocumentDetailScreen(
                        doc = doc,
                        refreshTick = state.refreshTick,
                        pageImageFile = { page -> viewModel.repository.processedFile(doc.id, page) },
                        onBack = { viewModel.navigate(Screen.Home) },
                        onRename = { title -> viewModel.renameDocument(doc.id, title) },
                        onAddByCamera = { viewModel.navigate(Screen.Camera(targetDocId = doc.id)) },
                        onAddByGallery = {
                            pendingGalleryTargetDocId = doc.id
                            multiGalleryLauncher.launch("image/*")
                        },
                        onEditPage = { pageId -> viewModel.navigate(Screen.CropEdit(doc.id, pageId)) },
                        onMovePage = { pageId, delta -> viewModel.movePage(doc.id, pageId, delta) },
                        onDeletePage = { pageId -> viewModel.deletePage(doc.id, pageId) },
                        onOcrPage = { pageId -> viewModel.runOcrForPage(doc.id, pageId) },
                        onOcrAll = { viewModel.runOcrForDocument(doc.id) },
                        onExportZip = { includeOcr -> viewModel.exportZip(doc.id, includeOcr) },
                        onExportPdf = { searchable -> viewModel.exportPdf(doc.id, searchable) },
                        onExportGallery = { viewModel.exportToGallery(doc.id) }
                    )
                }
            }

            is Screen.CropEdit -> {
                val doc = state.documents.firstOrNull { it.id == screen.docId }
                val page = doc?.pages?.firstOrNull { it.id == screen.pageId }
                if (doc == null || page == null) {
                    LaunchedEffect(Unit) { viewModel.navigateBack() }
                } else {
                    CropEditScreen(
                        rawFile = viewModel.repository.rawFile(doc.id, page),
                        page = page,
                        onBack = { viewModel.navigateBack() },
                        onSave = { quad, rot, filter ->
                            viewModel.savePageEdit(doc.id, page.id, quad, rot, filter)
                        },
                        onApplyFilterAll = { filter ->
                            viewModel.applyFilterToAll(doc.id, filter)
                        }
                    )
                }
            }

            is Screen.IdCardMode -> {
                IdCardScreen(
                    front = state.idFront,
                    back = state.idBack,
                    selectedFilter = state.idFilter,
                    onBack = { viewModel.navigate(Screen.Home) },
                    onCameraSlot = { slot -> viewModel.navigate(Screen.Camera(isIdCardSlot = slot)) },
                    onGallerySlot = { slot ->
                        pendingIdCardSlot = slot
                        singleIdGalleryLauncher.launch("image/*")
                    },
                    onFilterChange = { viewModel.setIdCardFilter(it) },
                    onClear = { viewModel.clearIdCardDraft() },
                    onGenerateA4 = { viewModel.generateIdCardA4Document() }
                )
            }
        }

        // Busy overlay during OpenCV / OCR / ZIP / PDF work
        val busy = state.busyMessage
        if (busy != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.White,
                    shadowElevation = 6.dp
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 28.dp, vertical = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = BrandPrimary)
                        Spacer(Modifier.height(14.dp))
                        Text(busy, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }

    // Export complete dialog with instant Share
    val export = state.lastExport
    if (export != null) {
        val sizeKb = (export.fileSizeBytes / 1024.0).coerceAtLeast(0.1)
        val sizeText = if (sizeKb > 1024) {
            String.format("%.2f MB", sizeKb / 1024.0)
        } else {
            String.format("%.0f KB", sizeKb)
        }
        AlertDialog(
            onDismissRequest = { viewModel.dismissExportDialog() },
            icon = { Icon(Icons.Default.CheckCircle, contentDescription = null, tint = BrandAccent) },
            title = { Text("导出完成") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(export.fileName, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("大小：$sizeText", fontSize = 13.sp, color = TextSecondary)
                    Text("位置：${export.displayPath}", fontSize = 12.sp, color = TextSecondary)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val intent = viewModel.buildShareIntent(export)
                        context.startActivity(Intent.createChooser(intent, "分享 ${export.fileName}"))
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BrandPrimary)
                ) {
                    Icon(Icons.Default.Share, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("立即分享")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissExportDialog() }) { Text("关闭") }
            }
        )
    }

    // OCR result modal sheet
    val ocr = state.ocrSheet
    if (ocr != null) {
        var editableText by remember(ocr) { mutableStateOf(ocr.text) }
        ModalBottomSheet(onDismissRequest = { viewModel.dismissOcrSheet() }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp)
            ) {
                Text(ocr.title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = editableText,
                    onValueChange = { editableText = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp),
                    label = { Text("可自由编辑与选择文字") }
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(editableText))
                            Toast.makeText(context, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("一键复制")
                    }
                    Button(
                        onClick = {
                            viewModel.dismissOcrSheet()
                            viewModel.exportOcrText(ocr.title, editableText)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = BrandPrimary),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("导出 TXT")
                    }
                }
                Spacer(Modifier.height(22.dp))
            }
        }
    }
}
