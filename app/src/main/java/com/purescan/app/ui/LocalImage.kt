package com.purescan.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/**
 * Lightweight async file image loader for Compose without pulling extra third-party image libraries.
 */
@Composable
fun LocalFileImage(
    file: File,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    maxDimension: Int = 1600,
    contentScale: ContentScale = ContentScale.Crop,
    cacheKey: Any? = null
) {
    val fileStamp = remember(file.absolutePath, cacheKey) {
        if (file.exists()) "${file.lastModified()}_${file.length()}" else "missing"
    }
    var bitmap by remember(file.absolutePath, fileStamp, maxDimension) {
        mutableStateOf<Bitmap?>(null)
    }

    LaunchedEffect(file.absolutePath, fileStamp, maxDimension) {
        if (!file.exists()) {
            bitmap = null
            return@LaunchedEffect
        }
        bitmap = withContext(Dispatchers.IO) {
            decodeSampled(file, maxDimension)
        }
    }

    val current = bitmap
    if (current != null && !current.isRecycled) {
        Image(
            bitmap = current.asImageBitmap(),
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale
        )
    }
}

private fun decodeSampled(file: File, maxDim: Int): Bitmap? {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        val longest = max(bounds.outWidth, bounds.outHeight)
        while (longest / sample > maxDim * 1.4f) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeFile(file.absolutePath, opts)
    }.getOrNull()
}
