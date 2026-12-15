package com.aksonocr.receipt.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import com.aksonocr.receipt.capture.PaperResult
import com.aksonocr.receipt.capture.Pt

/** Draws the detected paper outline over the preview, green when the frame is ready. */
class CaptureOverlayView(context: Context) : View(context) {

    private var corners: List<Pt> = emptyList()
    private var passed = false
    private var sourceWidth = 0
    private var sourceHeight = 0
    private var progress = 0f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.rgb(60, 220, 110)
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }

    fun update(result: PaperResult?, width: Int, height: Int, rotation: Int, countdownProgress: Float = 0f) {
        val quad = result?.quad
        if (quad == null || width <= 0 || height <= 0) {
            corners = emptyList()
        } else {
            corners = quad.corners().map { rotate(it, width, height, rotation) }
        }
        passed = result?.passed == true
        progress = if (passed) countdownProgress.coerceIn(0f, 1f) else 0f
        sourceWidth = if (rotation % 180 == 0) width else height
        sourceHeight = if (rotation % 180 == 0) height else width
        invalidate()
    }

    private fun rotate(point: Pt, width: Int, height: Int, rotation: Int): Pt = when (rotation) {
        90 -> Pt(height - point.y, point.x)
        180 -> Pt(width - point.x, height - point.y)
        270 -> Pt(point.y, width - point.x)
        else -> point
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // Countdown bar: fills left-to-right while the gate stays ready, then the shutter fires.
        if (passed && progress > 0f) {
            val height = 10f * resources.displayMetrics.density
            canvas.drawRect(0f, 0f, width * progress, height, barPaint)
        }
        if (corners.isEmpty() || sourceWidth <= 0 || sourceHeight <= 0) return
        val scale = maxOf(width.toFloat() / sourceWidth, height.toFloat() / sourceHeight)
        val offsetX = (width - sourceWidth * scale) / 2f
        val offsetY = (height - sourceHeight * scale) / 2f
        val path = Path()
        corners.forEachIndexed { index, point ->
            val x = point.x * scale + offsetX
            val y = point.y * scale + offsetY
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        fillPaint.color = if (passed) 0x3322CC55 else 0x33FF8800
        strokePaint.color = if (passed) Color.rgb(60, 220, 110) else Color.rgb(255, 170, 0)
        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, strokePaint)
    }
}
