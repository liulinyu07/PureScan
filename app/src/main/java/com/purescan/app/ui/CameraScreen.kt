package com.purescan.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Size as AndroidSize
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.purescan.app.engine.FairScanSegmentationService
import com.purescan.app.engine.LiveQuadTracker
import com.purescan.app.engine.QuadPoints
import com.purescan.app.ui.theme.BrandAccent
import com.purescan.app.ui.theme.BrandPrimary
import kotlinx.coroutines.delay
import org.fairscan.imageprocessing.Mode
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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
    var torchOn by remember { mutableStateOf(false) }
    var autoCapture by remember { mutableStateOf(false) }
    var isCapturing by remember { mutableStateOf(false) }
    val capturedFiles = remember { mutableStateListOf<File>() }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }

    // Shake-resistant live tracking state
    val liveTracker = remember { LiveQuadTracker(lockDistance = 0.07f, holdDurationMs = 750L) }
    var targetQuad by remember { mutableStateOf<QuadPoints?>(null) }
    var displayedQuad by remember { mutableStateOf<QuadPoints?>(null) }
    var frameW by remember { mutableFloatStateOf(0f) }
    var frameH by remember { mutableFloatStateOf(0f) }
    var stableStartMs by remember { mutableLongStateOf(0L) }
    var autoProgress by remember { mutableFloatStateOf(0f) }

    // Tap-to-focus indicator
    var focusRingPos by remember { mutableStateOf<Offset?>(null) }

    // Spirit level tilt state
    var tiltX by remember { mutableFloatStateOf(0f) }
    var tiltY by remember { mutableFloatStateOf(0f) }

    DisposableEffect(context) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                val v = event?.values ?: return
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

    // Separate resolution selectors for crisp preview, snappy high-res capture, and fast 640x480 analysis
    val previewSelector = remember {
        ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .build()
    }
    val analysisSelector = remember {
        ResolutionSelector.Builder()
            .setResolutionStrategy(
                ResolutionStrategy(
                    AndroidSize(640, 480),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                )
            )
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .build()
    }
    val captureSelector = remember {
        ResolutionSelector.Builder()
            .setResolutionStrategy(
                ResolutionStrategy(
                    AndroidSize(4000, 3000),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                )
            )
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .build()
    }

    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setResolutionSelector(captureSelector)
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
            .setResolutionSelector(analysisSelector)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()
    }

    // 60fps vsync smooth quad interpolation (same architecture as FairScan)
    LaunchedEffect(targetQuad) {
        val goal = targetQuad
        if (goal == null) {
            displayedQuad = null
            return@LaunchedEffect
        }
        while (true) {
            displayedQuad = LiveQuadTracker.stepDisplayQuad(displayedQuad, goal)
            withFrameNanos { }
        }
    }

    // Hide tap-to-focus ring after a short pulse
    LaunchedEffect(focusRingPos) {
        if (focusRingPos != null) {
            delay(850)
            focusRingPos = null
        }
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
                // Zero-rotation fast path: pass raw sensor Bitmap to LiteRT, rotate ONLY 4 corner coords!
                val rawBmp = imageProxy.toBitmap()
                val rot = imageProxy.imageInfo.rotationDegrees
                val uprightW = if (rot == 90 || rot == 270) rawBmp.height.toFloat() else rawBmp.width.toFloat()
                val uprightH = if (rot == 90 || rot == 270) rawBmp.width.toFloat() else rawBmp.height.toFloat()

                val rawQuad = try {
                    FairScanSegmentationService.detectQuadNormalized(rawBmp, rot, Mode.LIVE_ANALYSIS)
                } finally {
                    rawBmp.recycle()
                }

                val now = System.currentTimeMillis()
                val tracked = liveTracker.update(rawQuad, now)
                mainExecutor.execute {
                    frameW = uprightW
                    frameH = uprightH
                    val prevTarget = targetQuad
                    targetQuad = tracked

                    if (autoCapture && !isCapturing && rawQuad != null && prevTarget != null &&
                        LiveQuadTracker.maxCornerDistance(prevTarget, rawQuad) < 0.025f
                    ) {
                        if (stableStartMs == 0L) stableStartMs = now
                        val elapsed = (now - stableStartMs).toFloat()
                        autoProgress = (elapsed / 1000f).coerceIn(0f, 1f)
                        if (elapsed >= 1000f) {
                            takePhoto()
                        }
                    } else if (!autoCapture || rawQuad == null) {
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
                .setResolutionSelector(previewSelector)
                .build()
                .also { it.surfaceProvider = previewView.surfaceProvider }
            runCatching {
                provider.unbindAll()
                val cam = provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageCapture,
                    imageAnalysis
                )
                boundCamera = cam
                cam.cameraControl.enableTorch(torchOn)
            }
        }
        providerFuture.addListener(listener, mainExecutor)

        onDispose {
            runCatching { imageAnalysis.clearAnalyzer() }
            runCatching { boundCamera?.cameraControl?.enableTorch(false) }
            runCatching { providerFuture.get().unbindAll() }
            analysisExecutor.shutdown()
        }
    }

    LaunchedEffect(torchOn, boundCamera) {
        boundCamera?.cameraControl?.enableTorch(torchOn)
    }

    val isLocked = targetQuad != null

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(boundCamera) {
                detectTapGestures { offset ->
                    val cam = boundCamera ?: return@detectTapGestures
                    focusRingPos = offset
                    val factory = previewView.meteringPointFactory
                    val point = factory.createPoint(offset.x, offset.y)
                    val action = FocusMeteringAction.Builder(point)
                        .setAutoCancelDuration(4, TimeUnit.SECONDS)
                        .build()
                    cam.cameraControl.startFocusAndMetering(action)
                }
            }
    ) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

        // Live 60fps CamScanner-style teal bounding polygon + tap-to-focus ring
        Canvas(modifier = Modifier.fillMaxSize()) {
            val q = displayedQuad
            if (q != null && frameW > 0f && frameH > 0f) {
                val mapped = q.asList().map { pt ->
                    LiveQuadTracker.mapFillCenter(pt, frameW, frameH, size.width, size.height)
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

            focusRingPos?.let { pos ->
                drawCircle(
                    color = Color(0xFFFDE047),
                    radius = 44f,
                    center = pos,
                    style = Stroke(width = 3.5f)
                )
            }
        }

        // Top-left circular tilt / spirit level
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
                        else -> "轻点屏幕对焦 · 放入纸张"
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
                IconButton(onClick = { torchOn = !torchOn }) {
                    Icon(
                        if (torchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                        contentDescription = "补光灯",
                        tint = if (torchOn) Color(0xFFFDE047) else Color.White
                    )
                }
            }
        }

        // Bottom controls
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
        val crossColor = if (isFlat) LiveTeal else LiveTealStrong.copy(alpha = 0.85f)
        drawLine(crossColor, Offset(center.x - 10f, center.y), Offset(center.x + 10f, center.y), strokeWidth = 3f)
        drawLine(crossColor, Offset(center.x, center.y - 10f), Offset(center.x, center.y + 10f), strokeWidth = 3f)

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
