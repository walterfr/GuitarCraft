package com.guitarcraft.export

import com.guitarcraft.model.Score
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.CubicCurve2D
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.geom.QuadCurve2D
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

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
        val image = BufferedImage(doc.widthPx, doc.heightPx, BufferedImage.TYPE_INT_ARGB)
        val g2 = image.createGraphics()
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
            g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)

            g2.color = Color.WHITE
            g2.fillRect(0, 0, doc.widthPx, doc.heightPx)

            g2.scale(doc.pixelScale.toDouble(), doc.pixelScale.toDouble())
            ScorePngRenderer.render(Java2DPngCanvas(g2), doc)
        } finally {
            g2.dispose()
        }

        val out = ByteArrayOutputStream(65536)
        ImageIO.write(image, "png", out)
        return out.toByteArray()
    }
}

internal class Java2DPngCanvas(private val g2: Graphics2D) : PngDrawCanvas {
    private val baseSans = Font(Font.SANS_SERIF, Font.PLAIN, 12)
    private val baseSansBold = Font(Font.SANS_SERIF, Font.BOLD, 12)
    private val baseMono = Font(Font.MONOSPACED, Font.PLAIN, 12)
    private val baseMonoBold = Font(Font.MONOSPACED, Font.BOLD, 12)
    private val fontCache = HashMap<Long, Font>()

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
        val rect = Rectangle2D.Float(x, y, width, height)
        if (fillColor != null) {
            g2.color = toAwtColor(fillColor)
            g2.fill(rect)
        }
        if (strokeColor != null) {
            g2.color = toAwtColor(strokeColor)
            g2.stroke = BasicStroke(strokeWidth.coerceAtLeast(0.1f))
            g2.draw(rect)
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
        g2.color = toAwtColor(color)
        g2.stroke = BasicStroke(strokeWidth.coerceAtLeast(0.1f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g2.draw(Line2D.Float(x1, y1, x2, y2))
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
        val shape = Ellipse2D.Float(cx - radius, cy - radius, radius * 2f, radius * 2f)
        if (fillColor != null) {
            g2.color = toAwtColor(fillColor)
            g2.fill(shape)
        }
        if (strokeColor != null) {
            g2.color = toAwtColor(strokeColor)
            g2.stroke = BasicStroke(strokeWidth.coerceAtLeast(0.1f))
            g2.draw(shape)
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
        val savedTx = g2.transform
        try {
            g2.rotate(Math.toRadians(angleDeg.toDouble()), cx.toDouble(), cy.toDouble())
            val shape = Ellipse2D.Float(cx - rx, cy - ry, rx * 2f, ry * 2f)
            if (fillColor != null) {
                g2.color = toAwtColor(fillColor)
                g2.fill(shape)
            }
            if (strokeColor != null) {
                g2.color = toAwtColor(strokeColor)
                g2.stroke = BasicStroke(strokeWidth.coerceAtLeast(0.1f))
                g2.draw(shape)
            }
        } finally {
            g2.transform = savedTx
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
        val path = Path2D.Float().apply {
            moveTo(xs[0], ys[0])
            for (i in 1 until xs.size) {
                lineTo(xs[i], ys[i])
            }
            closePath()
        }
        if (fillColor != null) {
            g2.color = toAwtColor(fillColor)
            g2.fill(path)
        }
        if (strokeColor != null) {
            g2.color = toAwtColor(strokeColor)
            g2.stroke = BasicStroke(strokeWidth.coerceAtLeast(0.1f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g2.draw(path)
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
        g2.color = toAwtColor(color)
        g2.stroke = BasicStroke(strokeWidth.coerceAtLeast(0.1f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g2.draw(QuadCurve2D.Float(x0, y0, cx, cy, x1, y1))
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
        g2.color = toAwtColor(color)
        g2.stroke = BasicStroke(strokeWidth.coerceAtLeast(0.1f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g2.draw(CubicCurve2D.Float(x0, y0, c1x, c1y, c2x, c2y, x1, y1))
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
        val font = resolveFont(fontSize, bold, monospace)
        g2.font = font
        g2.color = toAwtColor(color)
        val drawX = when (anchor) {
            PngTextAnchor.LEFT -> x
            PngTextAnchor.CENTER -> x - g2.fontMetrics.stringWidth(text) / 2f
            PngTextAnchor.RIGHT -> x - g2.fontMetrics.stringWidth(text)
        }
        g2.drawString(text, drawX, baselineY)
    }

    override fun measureTextWidth(
        text: String,
        fontSize: Float,
        bold: Boolean,
        monospace: Boolean,
    ): Float {
        if (text.isEmpty()) return 0f
        g2.font = resolveFont(fontSize, bold, monospace)
        return g2.fontMetrics.stringWidth(text).toFloat()
    }

    private fun resolveFont(fontSize: Float, bold: Boolean, monospace: Boolean): Font {
        val flags = (if (bold) 1 else 0) or (if (monospace) 2 else 0)
        val key = (flags.toLong() shl 32) or (fontSize.toRawBits().toLong() and 0xFFFFFFFFL)
        return fontCache.getOrPut(key) {
            val base = when {
                monospace && bold -> baseMonoBold
                monospace -> baseMono
                bold -> baseSansBold
                else -> baseSans
            }
            base.deriveFont(fontSize)
        }
    }

    private fun toAwtColor(rgb: Int): Color =
        Color((rgb ushr 16) and 0xFF, (rgb ushr 8) and 0xFF, rgb and 0xFF)
}
