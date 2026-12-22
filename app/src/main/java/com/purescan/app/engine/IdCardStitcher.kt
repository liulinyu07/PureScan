package com.purescan.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF

/**
 * Places cropped front & back ID card images onto a crisp white A4 canvas (200 DPI: 1654 x 2339)
 * using exact ISO/IEC 7810 ID-1 physical proportions (85.6mm x 54mm on 210mm x 297mm A4).
 */
object IdCardStitcher {
    const val A4_WIDTH_PX = 1654
    const val A4_HEIGHT_PX = 2339

    fun stitchToA4(frontInput: Bitmap, backInput: Bitmap): Bitmap {
        val front = ensureLandscape(frontInput)
        val back = ensureLandscape(backInput)

        val canvasBitmap = Bitmap.createBitmap(A4_WIDTH_PX, A4_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBitmap)
        canvas.drawColor(Color.WHITE)

        val layout = QuadGeometry.computeIdCardA4Layout(A4_WIDTH_PX, A4_HEIGHT_PX)
        val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.parseColor("#CBD5E1")
        }

        drawCardInSlot(canvas, front, layout.frontRect, imagePaint, borderPaint)
        drawCardInSlot(canvas, back, layout.backRect, imagePaint, borderPaint)

        if (front !== frontInput) front.recycle()
        if (back !== backInput) back.recycle()
        return canvasBitmap
    }

    private fun ensureLandscape(bmp: Bitmap): Bitmap {
        if (bmp.height > bmp.width) {
            return ImageUtils.rotateBitmap(ImageUtils.copyBitmap(bmp), 90)
        }
        return bmp
    }

    private fun drawCardInSlot(
        canvas: Canvas,
        bmp: Bitmap,
        slot: RectInt,
        imgPaint: Paint,
        borderPaint: Paint
    ) {
        val dst = RectF(
            slot.left.toFloat(),
            slot.top.toFloat(),
            slot.right.toFloat(),
            slot.bottom.toFloat()
        )
        val src = Rect(0, 0, bmp.width, bmp.height)
        canvas.drawBitmap(bmp, src, dst, imgPaint)
        canvas.drawRect(dst, borderPaint)
    }
}
