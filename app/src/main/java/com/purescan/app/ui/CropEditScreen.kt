package com.purescan.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.purescan.app.data.ScanFilter
import com.purescan.app.data.ScanPage
import com.purescan.app.engine.DocumentProcessor
import com.purescan.app.engine.ImageUtils
import com.purescan.app.engine.PointF2
import com.purescan.app.engine.QuadPoints
import com.purescan.app.ui.theme.BrandAccent
import com.purescan.app.ui.theme.BrandPrimary
import com.purescan.app.ui.theme.BrandPrimaryDark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CropEditScreen(
    rawFile: File,
    page: ScanPage,
    onBack: () -> Unit,
    onSave: (quad: QuadPoints, rotationDeg: Int, filter: ScanFilter) -> Unit,
    onApplyFilterAll: (filter: ScanFilter) -> Unit
) {
    val scope = rememberCoroutineScope()

    var rawBitmap by remember(rawFile.absolutePath) { mutableStateOf<Bitmap?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var quad by remember(page.id) { mutableStateOf(page.quad) }
    var rotationDeg by remember(page.id) { mutableIntStateOf(page.rotationDeg) }
    var filter by remember(page.id) { mutableStateOf(page.filter) }
    var previewMode by remember { mutableStateOf(false) }
    var isRendering by remember { mutableStateOf(false) }
    var activeCornerIdx by remember { mutableStateOf<Int?>(null) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(rawFile.absolutePath) {
        rawBitmap = withContext(Dispatchers.IO) {
            ImageUtils.loadOrientedBitmap(rawFile, maxDimension = 1600)
        }
    }

    LaunchedEffect(previewMode, filter, rotationDeg, quad, rawBitmap) {
        val src = rawBitmap ?: return@LaunchedEffect
        if (!previewMode) return@LaunchedEffect
        isRendering = true
        val rendered = withContext(Dispatchers.IO) {
            val warped = DocumentProcessor.warpPerspective(src, quad, rotationDeg)
            val filtered = DocumentProcessor.applyFilter(warped, filter)
            if (filtered !== warped) warped.recycle()
            filtered
        }
        previewBitmap?.recycle()
        previewBitmap = rendered
        isRendering = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("切边与滤镜调整", color = Color.White, fontSize = 18.sp) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
                    }
                },
                actions = {
                    TextButton(onClick = { previewMode = !previewMode }) {
                        Text(
                            text = if (previewMode) "调整切边" else "预览效果",
                            color = Color(0xFFCFFAFE),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BrandPrimaryDark)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0F172A))
                .padding(padding)
        ) {
            // Main image & draggable corner overlay area
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(12.dp)
                    .onSizeChanged { containerSize = it },
                contentAlignment = Alignment.Center
            ) {
                val bmp = rawBitmap
                if (bmp == null) {
                    CircularProgressIndicator(color = BrandAccent)
                } else if (previewMode) {
                    val pv = previewBitmap
                    if (isRendering || pv == null) {
                        CircularProgressIndicator(color = BrandAccent)
                    } else {
                        Image(
                            bitmap = pv.asImageBitmap(),
                            contentDescription = "滤镜预览",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit
                        )
                    }
                } else {
                    val fitRect = remember(containerSize, bmp.width, bmp.height) {
                        computeFitRect(containerSize, bmp.width, bmp.height)
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(fitRect) {
                                detectDragGestures(
                                    onDragStart = { start ->
                                        val pts = quad.asList().map { pt ->
                                            Offset(
                                                fitRect.left + pt.x * fitRect.width,
                                                fitRect.top + pt.y * fitRect.height
                                            )
                                        }
                                        val closest = pts.indices.minByOrNull { idx ->
                                            hypot(pts[idx].x - start.x, pts[idx].y - start.y)
                                        }
                                        if (closest != null) {
                                            val dist = hypot(pts[closest].x - start.x, pts[closest].y - start.y)
                                            activeCornerIdx = if (dist < 140f) closest else null
                                        }
                                    },
                                    onDragEnd = { activeCornerIdx = null },
                                    onDragCancel = { activeCornerIdx = null },
                                    onDrag = { change, _ ->
                                        val idx = activeCornerIdx ?: return@detectDragGestures
                                        change.consume()
                                        if (fitRect.width <= 1f || fitRect.height <= 1f) return@detectDragGestures
                                        val nx = ((change.position.x - fitRect.left) / fitRect.width).coerceIn(0f, 1f)
                                        val ny = ((change.position.y - fitRect.top) / fitRect.height).coerceIn(0f, 1f)
                                        quad = quad.withCorner(idx, PointF2(nx, ny))
                                    }
                                )
                            }
                    ) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "原始图片",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit
                        )

                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val pts = quad.asList().map { pt ->
                                Offset(
                                    fitRect.left + pt.x * fitRect.width,
                                    fitRect.top + pt.y * fitRect.height
                                )
                            }
                            val path = Path().apply {
                                moveTo(pts[0].x, pts[0].y)
                                lineTo(pts[1].x, pts[1].y)
                                lineTo(pts[2].x, pts[2].y)
                                lineTo(pts[3].x, pts[3].y)
                                close()
                            }
                            drawPath(path, color = BrandAccent.copy(alpha = 0.14f))
                            drawPath(path, color = BrandAccent, style = Stroke(width = 5f))

                            pts.forEachIndexed { idx, offset ->
                                val isActive = activeCornerIdx == idx
                                drawCircle(
                                    color = if (isActive) Color(0xFFFDE047) else Color.White,
                                    radius = if (isActive) 22f else 17f,
                                    center = offset
                                )
                                drawCircle(
                                    color = BrandPrimary,
                                    radius = if (isActive) 13f else 10f,
                                    center = offset
                                )
                            }

                            // Corner magnifier loupe while dragging
                            val active = activeCornerIdx
                            if (active != null) {
                                val corner = quad.asList()[active]
                                val cx = (corner.x * bmp.width).roundToInt()
                                val cy = (corner.y * bmp.height).roundToInt()
                                val half = 70
                                val srcX = (cx - half).coerceIn(0, (bmp.width - 1).coerceAtLeast(0))
                                val srcY = (cy - half).coerceIn(0, (bmp.height - 1).coerceAtLeast(0))
                                val srcW = (half * 2).coerceAtMost(bmp.width - srcX).coerceAtLeast(1)
                                val srcH = (half * 2).coerceAtMost(bmp.height - srcY).coerceAtLeast(1)
                                val loupeSize = 200
                                val lx = if (pts[active].x < size.width / 2f) size.width - loupeSize - 24f else 24f
                                val ly = 24f

                                drawCircle(
                                    color = Color.White,
                                    radius = loupeSize / 2f + 6f,
                                    center = Offset(lx + loupeSize / 2f, ly + loupeSize / 2f)
                                )
                                drawImage(
                                    image = bmp.asImageBitmap(),
                                    srcOffset = IntOffset(srcX, srcY),
                                    srcSize = IntSize(srcW, srcH),
                                    dstOffset = IntOffset(lx.roundToInt(), ly.roundToInt()),
                                    dstSize = IntSize(loupeSize, loupeSize)
                                )
                                // Crosshair
                                val midX = lx + loupeSize / 2f
                                val midY = ly + loupeSize / 2f
                                drawLine(Color.Red, Offset(midX - 24f, midY), Offset(midX + 24f, midY), strokeWidth = 3f)
                                drawLine(Color.Red, Offset(midX, midY - 24f), Offset(midX, midY + 24f), strokeWidth = 3f)
                            }
                        }
                    }
                }
            }

            // Bottom editing panel
            Surface(
                color = Color.White,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        ToolActionButton(Icons.Default.AutoFixHigh, "自动识别") {
                            val src = rawBitmap ?: return@ToolActionButton
                            previewMode = false
                            scope.launch {
                                val detected = withContext(Dispatchers.IO) {
                                    DocumentProcessor.detectDocumentCorners(src)
                                }
                                quad = detected
                            }
                        }
                        ToolActionButton(Icons.Default.CropFree, "全图") {
                            previewMode = false
                            quad = QuadPoints.fullImage()
                        }
                        ToolActionButton(Icons.AutoMirrored.Filled.RotateRight, "旋转90°") {
                            rotationDeg = (rotationDeg + 90) % 360
                            previewMode = true
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Text("扫描滤镜", fontSize = 12.sp, color = Color(0xFF64748B))
                    Spacer(Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ScanFilter.entries.forEach { f ->
                            FilterChip(
                                selected = filter == f,
                                onClick = {
                                    filter = f
                                    previewMode = true
                                },
                                label = { Text(f.shortLabel, fontSize = 12.sp) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TextButton(
                            onClick = { onApplyFilterAll(filter) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("滤镜应用到全部页")
                        }
                        Button(
                            onClick = { onSave(quad, rotationDeg, filter) },
                            colors = ButtonDefaults.buttonColors(containerColor = BrandPrimary),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("保存本页")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Icon(icon, contentDescription = label, tint = BrandPrimary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.sp, color = Color(0xFF334155))
    }
}

private data class FitRect(val left: Float, val top: Float, val width: Float, val height: Float)

private fun computeFitRect(container: IntSize, imgW: Int, imgH: Int): FitRect {
    if (container.width <= 0 || container.height <= 0 || imgW <= 0 || imgH <= 0) {
        return FitRect(0f, 0f, 1f, 1f)
    }
    val scale = min(container.width.toFloat() / imgW, container.height.toFloat() / imgH)
    val w = imgW * scale
    val h = imgH * scale
    val left = (container.width - w) / 2f
    val top = (container.height - h) / 2f
    return FitRect(left, top, w, h)
}
