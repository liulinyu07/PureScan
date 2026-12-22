package com.purescan.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.purescan.app.data.ScanDocument
import com.purescan.app.data.ScanPage
import com.purescan.app.ui.theme.BrandAccent
import com.purescan.app.ui.theme.BrandPrimary
import com.purescan.app.ui.theme.BrandPrimaryDark
import com.purescan.app.ui.theme.DangerRed
import com.purescan.app.ui.theme.TextSecondary
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentDetailScreen(
    doc: ScanDocument,
    refreshTick: Long,
    pageImageFile: (ScanPage) -> File,
    onBack: () -> Unit,
    onRename: (String) -> Unit,
    onAddByCamera: () -> Unit,
    onAddByGallery: () -> Unit,
    onEditPage: (String) -> Unit,
    onMovePage: (String, Int) -> Unit,
    onDeletePage: (String) -> Unit,
    onOcrPage: (String) -> Unit,
    onOcrAll: () -> Unit,
    onExportZip: (includeOcrTxt: Boolean) -> Unit,
    onExportPdf: (searchable: Boolean) -> Unit,
    onExportGallery: () -> Unit
) {
    var showExportSheet by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameInput by remember(doc.title) { mutableStateOf(doc.title) }
    var includeOcrInZip by remember { mutableStateOf(true) }
    var zoomFile by remember { mutableStateOf<File?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = doc.title,
                            color = Color.White,
                            fontSize = 17.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "共 ${doc.pages.size} 页",
                            color = Color(0xFFCFFAFE),
                            fontSize = 11.sp
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
                    }
                },
                actions = {
                    IconButton(onClick = {
                        renameInput = doc.title
                        showRenameDialog = true
                    }) {
                        Icon(Icons.Default.DriveFileRenameOutline, contentDescription = "重命名", tint = Color.White)
                    }
                    IconButton(onClick = onAddByGallery) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = "从相册加页", tint = Color.White)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BrandPrimaryDark)
            )
        },
        bottomBar = {
            Surface(shadowElevation = 8.dp, color = Color.White) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onAddByCamera,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Default.AddAPhoto, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("加页", fontSize = 13.sp)
                    }
                    OutlinedButton(
                        onClick = onOcrAll,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Default.TextFields, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("中文OCR", fontSize = 13.sp)
                    }
                    Button(
                        onClick = { showExportSheet = true },
                        colors = ButtonDefaults.buttonColors(containerColor = BrandPrimary),
                        modifier = Modifier.weight(1.4f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Default.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("导出/ZIP", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            itemsIndexed(doc.pages, key = { _, p -> p.id }) { index, page ->
                val imgFile = pageImageFile(page)
                PageCard(
                    index = index,
                    total = doc.pages.size,
                    page = page,
                    imageFile = imgFile,
                    refreshTick = refreshTick,
                    onZoom = { zoomFile = imgFile },
                    onEdit = { onEditPage(page.id) },
                    onMoveUp = { onMovePage(page.id, -1) },
                    onMoveDown = { onMovePage(page.id, 1) },
                    onOcr = { onOcrPage(page.id) },
                    onDelete = { onDeletePage(page.id) }
                )
            }
        }
    }

    if (showExportSheet) {
        ModalBottomSheet(onDismissRequest = { showExportSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Text("导出「${doc.title}」", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "所有文件保存在手机「下载/PureScan」目录，导出后可一键分享到微信/QQ",
                    fontSize = 12.sp,
                    color = TextSecondary
                )
                Spacer(Modifier.height(14.dp))

                // Primary highlight: Folder -> ZIP export
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFFECFEFF),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showExportSheet = false
                            onExportZip(includeOcrInZip)
                        }
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.FolderZip, contentDescription = null, tint = BrandPrimary, modifier = Modifier.size(28.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("一键打包文件夹为 ZIP 压缩包", fontWeight = FontWeight.Bold, color = BrandPrimaryDark, fontSize = 15.sp)
                                Text("自动放入同名文件夹：01_page.jpg, 02_page.jpg ...", fontSize = 12.sp, color = TextSecondary)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("若有 OCR 文字则附带 ocr_text.txt", fontSize = 12.sp, color = BrandPrimaryDark)
                            Switch(
                                checked = includeOcrInZip,
                                onCheckedChange = { includeOcrInZip = it }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                ExportOptionRow(
                    icon = Icons.Default.DocumentScanner,
                    title = "导出双层可搜索 PDF（中文 OCR）",
                    subtitle = "离线识别并嵌入透明中文文字层，可复制搜索"
                ) {
                    showExportSheet = false
                    onExportPdf(true)
                }

                ExportOptionRow(
                    icon = Icons.Default.PictureAsPdf,
                    title = "导出普通高清 PDF",
                    subtitle = "快速合成多页 A4 高清 PDF，体积更小"
                ) {
                    showExportSheet = false
                    onExportPdf(false)
                }

                ExportOptionRow(
                    icon = Icons.Default.SaveAlt,
                    title = "全部图片保存到相册",
                    subtitle = "存至 相册/PureScan/${doc.title}"
                ) {
                    showExportSheet = false
                    onExportGallery()
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }

    val previewTarget = zoomFile
    if (previewTarget != null) {
        ZoomImageDialog(
            file = previewTarget,
            refreshTick = refreshTick,
            onDismiss = { zoomFile = null }
        )
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("重命名文档") },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    label = { Text("文档名称（也将作为 ZIP 文件夹名）") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onRename(renameInput)
                    showRenameDialog = false
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun ZoomImageDialog(
    file: File,
    refreshTick: Long,
    onDismiss: () -> Unit
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > 1.2f) {
                                scale = 1f
                                offsetX = 0f
                                offsetY = 0f
                            } else {
                                scale = 2.5f
                            }
                        }
                    )
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 4f)
                        scale = nextScale
                        if (nextScale > 1f) {
                            offsetX += pan.x
                            offsetY += pan.y
                        } else {
                            offsetX = 0f
                            offsetY = 0f
                        }
                    }
                }
        ) {
            LocalFileImage(
                file = file,
                contentDescription = "高清大图预览",
                maxDimension = 2600,
                contentScale = ContentScale.Fit,
                cacheKey = refreshTick,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offsetX,
                        translationY = offsetY
                    )
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(18.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
            ) {
                Icon(Icons.Default.Close, contentDescription = "关闭", tint = Color.White)
            }
            Text(
                text = "双指缩放或双击放大（${String.format("%.1fx", scale)}）",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 24.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
private fun PageCard(
    index: Int,
    total: Int,
    page: ScanPage,
    imageFile: File,
    refreshTick: Long,
    onZoom: () -> Unit,
    onEdit: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onOcr: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "第 ${index + 1} 页 · ${page.filter.label}",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = BrandPrimaryDark
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (page.ocrText.isNotBlank()) {
                        Text(
                            text = "已OCR",
                            fontSize = 11.sp,
                            color = BrandAccent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFFCCFBF1))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    IconButton(onClick = onMoveUp, enabled = index > 0, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.ArrowUpward, contentDescription = "上移", modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onMoveDown, enabled = index < total - 1, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.ArrowDownward, contentDescription = "下移", modifier = Modifier.size(18.dp))
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFFF1F5F9))
                    .clickable(onClick = onZoom),
                contentAlignment = Alignment.Center
            ) {
                LocalFileImage(
                    file = imageFile,
                    contentDescription = "第 ${index + 1} 页",
                    maxDimension = 1800,
                    contentScale = ContentScale.Fit,
                    cacheKey = refreshTick,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = onEdit) {
                    Icon(Icons.Default.Crop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("切边/滤镜", fontSize = 12.sp)
                }
                TextButton(onClick = onOcr) {
                    Icon(Icons.Default.TextFields, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("识别本页", fontSize = 12.sp)
                }
                TextButton(onClick = onDelete) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = DangerRed, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("删除", color = DangerRed, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun ExportOptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = BrandPrimary, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            Text(subtitle, fontSize = 12.sp, color = TextSecondary)
        }
    }
}
