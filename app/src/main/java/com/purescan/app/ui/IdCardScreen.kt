package com.purescan.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.purescan.app.data.ScanFilter
import com.purescan.app.ui.theme.BrandAccent
import com.purescan.app.ui.theme.BrandPrimary
import com.purescan.app.ui.theme.BrandPrimaryDark
import com.purescan.app.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdCardScreen(
    front: IdCardSideData?,
    back: IdCardSideData?,
    selectedFilter: ScanFilter,
    onBack: () -> Unit,
    onCameraSlot: (IdCardSlot) -> Unit,
    onGallerySlot: (IdCardSlot) -> Unit,
    onFilterChange: (ScanFilter) -> Unit,
    onClear: () -> Unit,
    onGenerateA4: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("证件照 A4 拼图", color = Color.White, fontSize = 18.sp) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
                    }
                },
                actions = {
                    if (front != null || back != null) {
                        TextButton(onClick = onClear) {
                            Text("清空", color = Color(0xFFCFFAFE))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BrandPrimaryDark)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "分别拍摄或导入身份证正反面，自动切边拉平后按真实比例（85.6mm × 54mm）居中排布到同一张 A4 纸，适合直接打印。",
                fontSize = 13.sp,
                color = TextSecondary
            )

            IdCardSlotCard(
                slot = IdCardSlot.FRONT,
                side = front,
                onCamera = { onCameraSlot(IdCardSlot.FRONT) },
                onGallery = { onGallerySlot(IdCardSlot.FRONT) }
            )

            IdCardSlotCard(
                slot = IdCardSlot.BACK,
                side = back,
                onCamera = { onCameraSlot(IdCardSlot.BACK) },
                onGallery = { onGallerySlot(IdCardSlot.BACK) }
            )

            Text("输出效果滤镜", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(ScanFilter.ORIGINAL, ScanFilter.ENHANCE, ScanFilter.BW_PRINT).forEach { f ->
                    FilterChip(
                        selected = selectedFilter == f,
                        onClick = { onFilterChange(f) },
                        label = { Text(f.label, fontSize = 12.sp) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Button(
                onClick = onGenerateA4,
                enabled = front != null && back != null,
                colors = ButtonDefaults.buttonColors(containerColor = BrandPrimary),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.CheckCircle, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("生成 A4 拼图并导出 PDF/图片", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
        }
    }
}

@Composable
private fun IdCardSlotCard(
    slot: IdCardSlot,
    side: IdCardSideData?,
    onCamera: () -> Unit,
    onGallery: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(slot.label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                if (side != null) {
                    Text("已自动切边", fontSize = 11.sp, color = BrandAccent, fontWeight = FontWeight.Medium)
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(85.6f / 54f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFFF1F5F9)),
                contentAlignment = Alignment.Center
            ) {
                if (side != null && side.rawFile.exists()) {
                    LocalFileImage(
                        file = side.rawFile,
                        contentDescription = slot.label,
                        maxDimension = 900,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.Badge,
                            contentDescription = null,
                            tint = Color(0xFF94A3B8),
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text("待添加", fontSize = 12.sp, color = TextSecondary)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(onClick = onCamera, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("拍照")
                }
                OutlinedButton(onClick = onGallery, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("相册选择")
                }
            }
        }
    }
}
