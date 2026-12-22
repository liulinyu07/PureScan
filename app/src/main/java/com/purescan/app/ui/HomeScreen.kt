package com.purescan.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.purescan.app.data.ScanDocument
import com.purescan.app.ui.theme.BrandAccent
import com.purescan.app.ui.theme.BrandPrimary
import com.purescan.app.ui.theme.BrandPrimaryDark
import com.purescan.app.ui.theme.DangerRed
import com.purescan.app.ui.theme.TextSecondary
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    documents: List<ScanDocument>,
    refreshTick: Long,
    thumbnailFile: (doc: ScanDocument) -> File?,
    onStartCamera: () -> Unit,
    onPickGalleryBatch: () -> Unit,
    onOpenIdCard: () -> Unit,
    onOpenDocument: (String) -> Unit,
    onQuickZip: (String) -> Unit,
    onRenameDocument: (String, String) -> Unit,
    onDeleteDocument: (String) -> Unit
) {
    var renamingDoc by remember { mutableStateOf<ScanDocument?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deletingDoc by remember { mutableStateOf<ScanDocument?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "简扫 PureScan",
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            color = Color.White
                        )
                        Text(
                            text = "离线文档扫描 · 无广告无水印",
                            fontSize = 11.sp,
                            color = Color(0xFFCFFAFE)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = BrandPrimaryDark
                )
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onStartCamera,
                icon = { Icon(Icons.Default.CameraAlt, contentDescription = null) },
                text = { Text("拍照扫描", fontWeight = FontWeight.SemiBold) },
                containerColor = BrandPrimary,
                contentColor = Color.White
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp, 14.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                QuickActionsBanner(
                    onCamera = onStartCamera,
                    onGallery = onPickGalleryBatch,
                    onIdCard = onOpenIdCard
                )
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "我的文档（${documents.size}）",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "点击压缩图标可一键打包 ZIP",
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                }
            }

            if (documents.isEmpty()) {
                item {
                    EmptyHomeCard(onCamera = onStartCamera, onGallery = onPickGalleryBatch)
                }
            } else {
                items(documents, key = { it.id }) { doc ->
                    DocumentRowCard(
                        doc = doc,
                        thumbFile = thumbnailFile(doc),
                        refreshTick = refreshTick,
                        onOpen = { onOpenDocument(doc.id) },
                        onZip = { onQuickZip(doc.id) },
                        onRename = {
                            renamingDoc = doc
                            renameText = doc.title
                        },
                        onDelete = { deletingDoc = doc }
                    )
                }
            }
        }
    }

    val toRename = renamingDoc
    if (toRename != null) {
        AlertDialog(
            onDismissRequest = { renamingDoc = null },
            title = { Text("重命名文档") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("文档名称（也将作为 ZIP 文件夹名）") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onRenameDocument(toRename.id, renameText)
                    renamingDoc = null
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { renamingDoc = null }) { Text("取消") }
            }
        )
    }

    val toDelete = deletingDoc
    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { deletingDoc = null },
            title = { Text("删除文档") },
            text = { Text("确定删除「${toDelete.title}」及其全部 ${toDelete.pages.size} 页图片吗？此操作无法撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteDocument(toDelete.id)
                    deletingDoc = null
                }) { Text("删除", color = DangerRed) }
            },
            dismissButton = {
                TextButton(onClick = { deletingDoc = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun QuickActionsBanner(
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onIdCard: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .background(
                    Brush.linearGradient(
                        colors = listOf(BrandPrimaryDark, BrandPrimary, BrandAccent)
                    )
                )
                .padding(16.dp)
        ) {
            Text(
                text = "快速开始",
                color = Color(0xFFE0F2FE),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                QuickActionTile(
                    icon = Icons.Default.AddAPhoto,
                    label = "拍照扫描",
                    sub = "自动切边",
                    onClick = onCamera,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(10.dp))
                QuickActionTile(
                    icon = Icons.Default.PhotoLibrary,
                    label = "批量导入",
                    sub = "切边打包ZIP",
                    onClick = onGallery,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(10.dp))
                QuickActionTile(
                    icon = Icons.Default.Badge,
                    label = "证件照拼图",
                    sub = "A4 1:1比例",
                    onClick = onIdCard,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun QuickActionTile(
    icon: ImageVector,
    label: String,
    sub: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.16f))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.24f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(sub, color = Color(0xFFCFFAFE), fontSize = 10.sp)
    }
}

@Composable
private fun EmptyHomeCard(
    onCamera: () -> Unit,
    onGallery: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFE0F2FE)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Description,
                    contentDescription = null,
                    tint = BrandPrimary,
                    modifier = Modifier.size(32.dp)
                )
            }
            Spacer(Modifier.height(14.dp))
            Text("还没有扫描文档", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "支持连续拍照或从相册批量选图，自动拉平去阴影后一键整理为文件夹并压缩成 ZIP 或可搜索 PDF。",
                fontSize = 13.sp,
                color = TextSecondary
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = onCamera) { Text("立即拍照") }
                TextButton(onClick = onGallery) { Text("相册批量导入") }
            }
        }
    }
}

@Composable
private fun DocumentRowCard(
    doc: ScanDocument,
    thumbFile: File?,
    refreshTick: Long,
    onOpen: () -> Unit,
    onZip: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val timeText = remember(doc.updatedAt) {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(doc.updatedAt))
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(width = 58.dp, height = 74.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFFE2E8F0)),
                contentAlignment = Alignment.Center
            ) {
                if (thumbFile != null && thumbFile.exists()) {
                    LocalFileImage(
                        file = thumbFile,
                        contentDescription = doc.title,
                        maxDimension = 300,
                        cacheKey = refreshTick,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(Icons.Default.Description, contentDescription = null, tint = TextSecondary)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = doc.title,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${doc.pages.size} 页 · 更新于 $timeText",
                    fontSize = 12.sp,
                    color = TextSecondary
                )
                val ocrReady = doc.pages.any { it.ocrText.isNotBlank() }
                if (ocrReady) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "已识别文字",
                        fontSize = 11.sp,
                        color = BrandAccent,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            IconButton(onClick = onZip) {
                Icon(Icons.Default.FolderZip, contentDescription = "打包ZIP", tint = BrandPrimary)
            }
            IconButton(onClick = onRename) {
                Icon(Icons.Default.DriveFileRenameOutline, contentDescription = "重命名", tint = TextSecondary)
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.DeleteOutline, contentDescription = "删除", tint = TextSecondary)
            }
        }
    }
}
