package com.purescan.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.purescan.app.engine.DocAlignerDetector
import com.purescan.app.engine.DocAlignerPostprocess
import com.purescan.app.engine.QuadPoints
import com.purescan.app.ui.theme.BrandAccent
import com.purescan.app.ui.theme.BrandPrimary
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.hypot

private val LiveTeal = Color(0xFF2DD4BF)
private val LiveTealStrong = Color(0xFF14B8A6)

@Composable
fun CameraScreen(
    idCardSlot: IdCardSlot?,
    onBack: () -> Unit,
    onCapturedFiles: (List<File>) -> Unit,
    onPickGallery: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    if (!hasPermission) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("需要相机权限才能拍照扫描文档", color = Color.White, fontSize = 16.sp)
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                colors = ButtonDefaults.buttonColors(containerColor = BrandPrimary)
            ) { Text("授予相机权限") }
            Spacer(Modifier.height(12.dp))
            Text(
                text = "或返回",
                color = Color(0xFF94A3B8),
                modifier = Modifier
                    .clickable(onClick = onBack)
                    .padding(8.dp)
            )
        }
        return
    }

    val isIdMode = idCardSlot != null
    var batchMode by remember { mutableStateOf(!isIdMode) }
    var flashOn by remember { mutableStateOf(false) }
    var autoCapture by remember { mutableStateOf(false) }
    var isCapturing by remember { mutableStateOf(false) }
    val capturedFiles = remember { mutableStateListOf<File>() }

    // Live DocAligner tracking state
    var smoothQuad by remember { mutableStateOf<QuadPoints?>(null) }
    var lastQuadSeenMs by remember { mutableLongStateOf(0L) }
    var frameW by remember { mutableFloatStateOf(0f) }
    var frameH by remember { mutableFloatStateOf(0f) }
    var stableStartMs by remember { mutableLongStateOf(0L) }
    var autoProgress by remember { mutableFloatStateOf(0f) }

    // Spirit level tilt state (normalized -1..1 from accelerometer)
    var tiltX by remember { mutableFloatStateOf(0f) }
    var tiltY by remember { mutableFloatStateOf(0f) }

    DisposableEffect(context) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                val v = event?.values ?: return
                // Smoothly project gravity onto X/Y screen plane
                val nx = (-v[0] / 9.8f).coerceIn(-1f, 1f)
                val ny = (v[1] / 9.8f).coerceIn(-1f, 1f)
                tiltX = tiltX * 0.8f + nx * 0.2f
                tiltY = tiltY * 0.8f + ny * 0.2f
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (sm != null && accel != null) {
            sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_UI)
        }
        onDispose {
            sm?.unregisterListener(listener)
        }
    }

    val ratioSelector = remember {
        ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .build()
    }

    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(ratioSelector)
            .build()
    }

    val previewView = remember {
        PreviewView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    val mainExecutor = remember { ContextCompat.getMainExecutor(context) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    val imageAnalysis = remember {
        ImageAnalysis.Builder()
            .setResolutionSelector(ratioSelector)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()
    }

    fun takePhoto() {
        if (isCapturing) return
        isCapturing = true
        autoProgress = 0f
        stableStartMs = 0L
        val cacheDir = File(context.cacheDir, "captures").apply { mkdirs() }
        val file = File(cacheDir, "cap_${System.currentTimeMillis()}.jpg")
        val outputOptions = ImageCapture.OutputFileOptions.Builder(file).build()
        imageCapture.takePicture(
            outputOptions,
            mainExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    isCapturing = false
                    if (!batchMode || isIdMode) {
                        onCapturedFiles(listOf(file))
                    } else {
                        capturedFiles.add(file)
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    isCapturing = false
                }
            }
        )
    }

    DisposableEffect(lifecycleOwner) {
        imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
            try {
                val rawBmp = imageProxy.toBitmap()
                val rot = imageProxy.imageInfo.rotationDegrees
                val upright = if (rot != 0) {
                    val m = Matrix().apply { postRotate(rot.toFloat()) }
                    val r = Bitmap.createBitmap(rawBmp, 0, 0, rawBmp.width, rawBmp.height, m, true)
                    rawBmp.recycle()
                    r
                } else {
                    rawBmp
                }
                val fw = upright.width.toFloat()
                val fh = upright.height.toFloat()
                val detected = try {
                    DocAlignerDetector.detect(upright, threshold = 0.25f)
                } finally {
                    upright.recycle()
                }

                val now = System.currentTimeMillis()
                mainExecutor.execute {
                    frameW = fw
                    frameH = fh
                    if (detected != null) {
                        val prev = smoothQuad
                        val next = DocAlignerPostprocess.lerpQuad(prev, detected, alpha = 0.38f, snapDist = 0.22f)
                        smoothQuad = next
                        lastQuadSeenMs = now

                        if (autoCapture && !isCapturing && prev != null &&
                            DocAlignerPostprocess.maxCornerDistance(prev, detected) < 0.025f
                        ) {
                            if (stableStartMs == 0L) stableStartMs = now
                            val elapsed = (now - stableStartMs).toFloat()
                            autoProgress = (elapsed / 1000f).coerceIn(0f, 1f)
                            if (elapsed >= 1000f) {
                                takePhoto()
                            }
                        } else {
                            stableStartMs = 0L
                            autoProgress = 0f
                        }
                    } else if (now - lastQuadSeenMs > 380L) {
                        smoothQuad = null
                        stableStartMs = 0L
                        autoProgress = 0f
                    }
                }
            } catch (_: Exception) {
                // Keep camera analysis resilient on any transient frame error
            } finally {
                imageProxy.close()
            }
        }

        val providerFuture = ProcessCameraProvider.getInstance(context)
        val listener = Runnable {
            val provider = providerFuture.get()
            val preview = Preview.Builder()
                .setResolutionSelector(ratioSelector)
                .build()
                .also { it.surfaceProvider = previewView.surfaceProvider }
            runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageCapture,
                    imageAnalysis
                )
            }
        }
        providerFuture.addListener(listener, mainExecutor)

        onDispose {
            runCatching { imageAnalysis.clearAnalyzer() }
            runCatching { providerFuture.get().unbindAll() }
            analysisExecutor.shutdown()
        }
    }

    LaunchedEffect(flashOn) {
        imageCapture.flashMode = if (flashOn) {
            ImageCapture.FLASH_MODE_ON
        } else {
            ImageCapture.FLASH_MODE_OFF
        }
    }

    val isLocked = smoothQuad != null

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

        // Live CamScanner-style teal bounding polygon overlay
        Canvas(modifier = Modifier.fillMaxSize()) {
            val q = smoothQuad
            if (q != null && frameW > 0f && frameH > 0f) {
                val mapped = q.asList().map { pt ->
                    DocAlignerPostprocess.mapFillCenter(pt, frameW, frameH, size.width, size.height)
                }
                val poly = Path().apply {
                    moveTo(mapped[0].x, mapped[0].y)
                    lineTo(mapped[1].x, mapped[1].y)
                    lineTo(mapped[2].x, mapped[2].y)
                    lineTo(mapped[3].x, mapped[3].y)
                    close()
                }
                drawPath(poly, color = LiveTeal.copy(alpha = 0.14f))
                drawPath(poly, color = LiveTeal, style = Stroke(width = 7f))
                mapped.forEach { p ->
                    drawCircle(color = LiveTeal, radius = 9f, center = Offset(p.x, p.y))
                }
            } else if (isIdMode) {
                // Show ID card guide only when live ML box isn't locked yet
                val gw = size.width * 0.86f
                val gh = gw * (54f / 85.6f)
                val left = (size.width - gw) / 2f
                val top = (size.height - gh) / 2f
                drawRoundRect(
                    color = LiveTeal.copy(alpha = 0.8f),
                    topLeft = Offset(left, top),
                    size = Size(gw, gh),
                    cornerRadius = CornerRadius(24f, 24f),
                    style = Stroke(
                        width = 5f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(22f, 14f), 0f)
                    )
                )
            }
        }

        // Top-left circular tilt / spirit level (matches CamScanner UX)
        SpiritLevelOverlay(
            tiltX = tiltX,
            tiltY = tiltY,
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(top = 66.dp, start = 14.dp)
        )

        // Top bar controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.45f))
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.Close, contentDescription = "关闭", tint = Color.White)
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (isLocked) LiveTealStrong.copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.45f)
            ) {
                Text(
                    text = when {
                        isIdMode && isLocked -> "已识别证件边缘"
                        isIdMode -> idCardSlot?.label ?: "对准证件"
                        isLocked -> "已锁定文档边缘"
                        else -> "将纸张完整放入画面"
                    },
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { autoCapture = !autoCapture }) {
                    Icon(
                        Icons.Default.AutoAwesome,
                        contentDescription = "自动拍",
                        tint = if (autoCapture) LiveTeal else Color.White.copy(alpha = 0.65f)
                    )
                }
                IconButton(onClick = { flashOn = !flashOn }) {
                    Icon(
                        if (flashOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                        contentDescription = "闪光灯",
                        tint = if (flashOn) Color(0xFFFDE047) else Color.White
                    )
                }
            }
        }

        // Bottom controls (CamScanner-inspired layout)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (!isIdMode) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color.Black.copy(alpha = 0.6f),
                    modifier = Modifier.padding(bottom = 12.dp)
                ) {
                    Row(modifier = Modifier.padding(3.dp)) {
                        ModeChip("单页", !batchMode) { batchMode = false }
                        ModeChip("多页", batchMode) { batchMode = true }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.85f))
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (capturedFiles.isNotEmpty() && batchMode) {
                    Text(
                        text = "已拍摄 ${capturedFiles.size} 页 · 点击右侧「完成」自动切边",
                        color = LiveTeal,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(bottom = 10.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Left: gallery import
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .width(72.dp)
                            .clickable(onClick = onPickGallery)
                    ) {
                        Icon(
                            Icons.Default.PhotoLibrary,
                            contentDescription = "导入图片",
                            tint = Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text("导入图片", color = Color.White, fontSize = 11.sp)
                    }

                    // Center: shutter button with live auto-capture ring
                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .clickable(enabled = !isCapturing) { takePhoto() },
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            drawCircle(
                                color = LiveTealStrong,
                                radius = size.minDimension / 2f - 2f,
                                style = Stroke(width = 7f)
                            )
                            if (autoCapture && autoProgress > 0f) {
                                drawArc(
                                    color = Color(0xFFFDE047),
                                    startAngle = -90f,
                                    sweepAngle = autoProgress * 360f,
                                    useCenter = false,
                                    style = Stroke(width = 9f, cap = StrokeCap.Round)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(58.dp)
                                .clip(CircleShape)
                                .background(if (isCapturing) Color.Gray else Color.White)
                        )
                    }

                    // Right: batch finish button or spacer
                    if (batchMode && capturedFiles.isNotEmpty()) {
                        Button(
                            onClick = { onCapturedFiles(capturedFiles.toList()) },
                            colors = ButtonDefaults.buttonColors(containerColor = BrandAccent),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.width(88.dp)
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("完成${capturedFiles.size}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        Spacer(modifier = Modifier.width(72.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun SpiritLevelOverlay(
    tiltX: Float,
    tiltY: Float,
    modifier: Modifier = Modifier
) {
    val isFlat = hypot(tiltX, tiltY) < 0.14f
    Canvas(modifier = modifier.size(76.dp)) {
        val r = size.minDimension / 2f
        val center = Offset(r, r)
        drawCircle(
            color = Color.Black.copy(alpha = 0.28f),
            radius = r,
            center = center
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.85f),
            radius = r,
            center = center,
            style = Stroke(width = 2.5f)
        )
        // Fixed green target crosshair
        val crossColor = if (isFlat) LiveTeal else LiveTealStrong.copy(alpha = 0.85f)
        drawLine(crossColor, Offset(center.x - 10f, center.y), Offset(center.x + 10f, center.y), strokeWidth = 3f)
        drawLine(crossColor, Offset(center.x, center.y - 10f), Offset(center.x, center.y + 10f), strokeWidth = 3f)

        // Moving bubble ring
        val maxOffset = r * 0.58f
        val bubbleCenter = Offset(center.x + tiltX * maxOffset, center.y + tiltY * maxOffset)
        drawCircle(
            color = if (isFlat) LiveTeal else Color.White.copy(alpha = 0.9f),
            radius = 9f,
            center = bubbleCenter,
            style = Stroke(width = 2.5f)
        )
    }
}

@Composable
private fun ModeChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) Color.White.copy(alpha = 0.28f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Text(
            text = text,
            color = if (selected) Color.White else Color.White.copy(alpha = 0.7f),
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}
