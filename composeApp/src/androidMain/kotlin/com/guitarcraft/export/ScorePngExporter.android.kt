package com.guitarcraft.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.guitarcraft.model.Score
import java.io.ByteArrayOutputStream

actual object ScorePngExporter {
    actual fun exportPng(
        score: Score,
        trackIndex: Int,
        includeStandardNotation: Boolean,
    ): ByteArray {
        val doc = ScorePngRenderer.prepareDocument(
            score = score,
            trackIndex = trackIndex,
            includeStandardNotation = includeStandardNotation,
        )
        val bitmap = Bitmap.createBitmap(doc.widthPx, doc.heightPx, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            canvas.scale(doc.pixelScale, doc.pixelScale)
            ScorePngRenderer.render(AndroidPngCanvas(canvas), doc)
            val out = ByteArrayOutputStream(65536)
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }
}

private class AndroidPngCanvas(private val canvas: Canvas) : PngDrawCanvas {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val monoBoldTypeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private val sansBoldTypeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    private val sansTypeface = Typeface.SANS_SERIF
    private val monoTypeface = Typeface.MONOSPACE

    override fun drawRect(
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        fillColor: Int?,
        strokeColor: Int?,
        strokeWidth: Float,
    ) {
        if (fillColor == null && strokeColor == null) return
        if (fillColor != null) {
            fillPaint.color = toAndroidColor(fillColor)
            canvas.drawRect(x, y, x + width, y + height, fillPaint)
        }
        if (strokeColor != null) {
            strokePaint.color = toAndroidColor(strokeColor)
            strokePaint.strokeWidth = strokeWidth.coerceAtLeast(0.1f)
            canvas.drawRect(x, y, x + width, y + height, strokePaint)
        }
    }

    override fun drawLine(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        color: Int,
        strokeWidth: Float,
    ) {
        strokePaint.color = toAndroidColor(color)
        strokePaint.strokeWidth = strokeWidth.coerceAtLeast(0.1f)
        canvas.drawLine(x1, y1, x2, y2, strokePaint)
    }

    override fun drawCircle(
        cx: Float,
        cy: Float,
        radius: Float,
        fillColor: Int?,
        strokeColor: Int?,
        strokeWidth: Float,
    ) {
        if (fillColor == null && strokeColor == null) return
        if (fillColor != null) {
            fillPaint.color = toAndroidColor(fillColor)
            canvas.drawCircle(cx, cy, radius, fillPaint)
        }
        if (strokeColor != null) {
            strokePaint.color = toAndroidColor(strokeColor)
            strokePaint.strokeWidth = strokeWidth.coerceAtLeast(0.1f)
            canvas.drawCircle(cx, cy, radius, strokePaint)
        }
    }

    override fun drawTiltedOval(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        angleDeg: Float,
        fillColor: Int?,
        strokeColor: Int?,
        strokeWidth: Float,
    ) {
        if (fillColor == null && strokeColor == null) return
        val rect = RectF(cx - rx, cy - ry, cx + rx, cy + ry)
        canvas.save()
        try {
            canvas.rotate(angleDeg, cx, cy)
            if (fillColor != null) {
                fillPaint.color = toAndroidColor(fillColor)
                canvas.drawOval(rect, fillPaint)
            }
            if (strokeColor != null) {
                strokePaint.color = toAndroidColor(strokeColor)
                strokePaint.strokeWidth = strokeWidth.coerceAtLeast(0.1f)
                canvas.drawOval(rect, strokePaint)
            }
        } finally {
            canvas.restore()
        }
    }

    override fun drawPolygon(
        xs: FloatArray,
        ys: FloatArray,
        fillColor: Int?,
        strokeColor: Int?,
        strokeWidth: Float,
    ) {
        if (xs.isEmpty() || xs.size != ys.size) return
        if (fillColor == null && strokeColor == null) return
        val path = Path().apply {
            moveTo(xs[0], ys[0])
            for (i in 1 until xs.size) {
                lineTo(xs[i], ys[i])
            }
            close()
        }
        if (fillColor != null) {
            fillPaint.color = toAndroidColor(fillColor)
            canvas.drawPath(path, fillPaint)
        }
        if (strokeColor != null) {
            strokePaint.color = toAndroidColor(strokeColor)
            strokePaint.strokeWidth = strokeWidth.coerceAtLeast(0.1f)
            canvas.drawPath(path, strokePaint)
        }
    }

    override fun drawQuadCurve(
        x0: Float,
        y0: Float,
        cx: Float,
        cy: Float,
        x1: Float,
        y1: Float,
        color: Int,
        strokeWidth: Float,
    ) {
        val path = Path().apply {
            moveTo(x0, y0)
            quadTo(cx, cy, x1, y1)
        }
        strokePaint.color = toAndroidColor(color)
        strokePaint.strokeWidth = strokeWidth.coerceAtLeast(0.1f)
        canvas.drawPath(path, strokePaint)
    }

    override fun drawCubicCurve(
        x0: Float,
        y0: Float,
        c1x: Float,
        c1y: Float,
        c2x: Float,
        c2y: Float,
        x1: Float,
        y1: Float,
        color: Int,
        strokeWidth: Float,
    ) {
        val path = Path().apply {
            moveTo(x0, y0)
            cubicTo(c1x, c1y, c2x, c2y, x1, y1)
        }
        strokePaint.color = toAndroidColor(color)
        strokePaint.strokeWidth = strokeWidth.coerceAtLeast(0.1f)
        canvas.drawPath(path, strokePaint)
    }

    override fun drawText(
        x: Float,
        baselineY: Float,
        text: String,
        fontSize: Float,
        bold: Boolean,
        monospace: Boolean,
        color: Int,
        anchor: PngTextAnchor,
    ) {
        if (text.isEmpty()) return
        configureTextPaint(fontSize, bold, monospace)
        textPaint.color = toAndroidColor(color)
        textPaint.textAlign = when (anchor) {
            PngTextAnchor.LEFT -> Paint.Align.LEFT
            PngTextAnchor.CENTER -> Paint.Align.CENTER
            PngTextAnchor.RIGHT -> Paint.Align.RIGHT
        }
        canvas.drawText(text, x, baselineY, textPaint)
    }

    override fun measureTextWidth(
        text: String,
        fontSize: Float,
        bold: Boolean,
        monospace: Boolean,
    ): Float {
        if (text.isEmpty()) return 0f
        configureTextPaint(fontSize, bold, monospace)
        return textPaint.measureText(text)
    }

    private fun configureTextPaint(fontSize: Float, bold: Boolean, monospace: Boolean) {
        textPaint.textSize = fontSize
        textPaint.typeface = when {
            monospace && bold -> monoBoldTypeface
            monospace -> monoTypeface
            bold -> sansBoldTypeface
            else -> sansTypeface
        }
    }

    private fun toAndroidColor(rgb: Int): Int =
        0xFF000000.toInt() or (rgb and 0xFFFFFF)
}
