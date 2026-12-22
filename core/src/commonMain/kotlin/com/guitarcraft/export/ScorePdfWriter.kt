package com.guitarcraft.export

import com.guitarcraft.layout.estimateTextWidth
import com.guitarcraft.model.Score

/**
 * Clean-room, pure-Kotlin multi-page PDF 1.4 score & tablature exporter.
 */
class ScorePdfWriter {
    fun write(
        score: Score,
        trackIndex: Int = 0,
        includeStandardNotation: Boolean = true,
        pageSize: ScorePageSize = ScorePageSize.A4,
    ): ByteArray {
        val doc = ScoreVectorRenderer.buildDocument(
            score = score,
            trackIndex = trackIndex,
            includeStandardNotation = includeStandardNotation,
            pageSize = pageSize,
        )
        val pageCount = doc.pages.size
        val totalObjects = 4 + pageCount * 2
        val offsets = IntArray(totalObjects + 1)

        val pdf = PdfByteBuilder(32768)
        // PDF 1.4 header + binary comment line
        pdf.appendAscii("%PDF-1.4\n%")
        pdf.appendByte(0xE2)
        pdf.appendByte(0xE3)
        pdf.appendByte(0xCF)
        pdf.appendByte(0xD3)
        pdf.appendByte('\n'.code)

        // 1: Catalog
        offsets[1] = pdf.size
        pdf.appendAscii("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")

        // 2: Pages
        offsets[2] = pdf.size
        pdf.appendAscii("2 0 obj\n<< /Type /Pages /Kids [")
        for (p in 0 until pageCount) {
            if (p > 0) pdf.appendByte(' '.code)
            val pageObjId = 5 + p * 2
            pdf.appendAscii("$pageObjId 0 R")
        }
        pdf.appendAscii("] /Count $pageCount >>\nendobj\n")

        // 3: Helvetica Regular
        offsets[3] = pdf.size
        pdf.appendAscii("3 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>\nendobj\n")

        // 4: Helvetica Bold
        offsets[4] = pdf.size
        pdf.appendAscii("4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>\nendobj\n")

        val pageW = pageSize.widthPt
        val pageH = pageSize.heightPt
        for (p in 0 until pageCount) {
            val pageObjId = 5 + p * 2
            val contentObjId = 6 + p * 2

            val streamBuf = PdfByteBuilder(16384)
            streamBuf.appendAscii("q\n1 J\n1 j\n")
            val canvas = PdfCanvas(streamBuf, pageH.toFloat())
            // White page background
            canvas.drawRect(0f, 0f, pageW.toFloat(), pageH.toFloat(), fillColor = 0xFFFFFF)
            ScoreVectorRenderer.renderPage(
                pointCanvas = canvas,
                doc = doc,
                page = doc.pages[p],
                pageIndex = p,
                pageCount = pageCount,
            )
            streamBuf.appendAscii("Q\n")
            val streamBytes = streamBuf.toByteArray()

            offsets[pageObjId] = pdf.size
            pdf.appendAscii(
                "$pageObjId 0 obj\n" +
                    "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $pageW $pageH] " +
                    "/Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> " +
                    "/Contents $contentObjId 0 R >>\n" +
                    "endobj\n",
            )

            offsets[contentObjId] = pdf.size
            pdf.appendAscii("$contentObjId 0 obj\n<< /Length ${streamBytes.size} >>\nstream\n")
            pdf.appendBytes(streamBytes)
            pdf.appendAscii("\nendstream\nendobj\n")
        }

        val xrefOffset = pdf.size
        pdf.appendAscii("xref\n0 ${totalObjects + 1}\n")
        pdf.appendAscii("0000000000 65535 f \n")
        for (id in 1..totalObjects) {
            pdf.appendAscii(offsets[id].toString().padStart(10, '0'))
            pdf.appendAscii(" 00000 n \n")
        }

        pdf.appendAscii(
            "trailer\n<< /Size ${totalObjects + 1} /Root 1 0 R >>\n" +
                "startxref\n$xrefOffset\n%%EOF\n",
        )

        return pdf.toByteArray()
    }
}

private class PdfCanvas(
    private val out: PdfByteBuilder,
    private val pageHeight: Float,
) : ScoreCanvas {
    private var lastFillRgb: Int = -1
    private var lastStrokeRgb: Int = -1
    private var lastStrokeWidth: Float = -1f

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
        val pdfY = pageHeight - y - height
        if (fillColor != null) setFillColor(fillColor)
        if (strokeColor != null) {
            setStrokeColor(strokeColor)
            setStrokeWidth(strokeWidth)
        }
        out.appendAscii(formatCoord(x)).appendByte(' '.code)
            .appendAscii(formatCoord(pdfY)).appendByte(' '.code)
            .appendAscii(formatCoord(width)).appendByte(' '.code)
            .appendAscii(formatCoord(height)).appendAscii(" re ")
        val op = when {
            fillColor != null && strokeColor != null -> "B\n"
            fillColor != null -> "f\n"
            else -> "S\n"
        }
        out.appendAscii(op)
    }

    override fun drawLine(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        color: Int,
        strokeWidth: Float,
    ) {
        setStrokeColor(color)
        setStrokeWidth(strokeWidth)
        out.appendAscii(formatCoord(x1)).appendByte(' '.code)
            .appendAscii(formatCoord(pageHeight - y1)).appendAscii(" m ")
            .appendAscii(formatCoord(x2)).appendByte(' '.code)
            .appendAscii(formatCoord(pageHeight - y2)).appendAscii(" l S\n")
    }

    override fun drawBeam(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, thickness: Float) {
        setFillColor(color)
        val h = thickness / 2f
        out.appendAscii(formatCoord(x1)).appendByte(' '.code).appendAscii(formatCoord(pageHeight - (y1 - h))).appendAscii(" m ")
            .appendAscii(formatCoord(x2)).appendByte(' '.code).appendAscii(formatCoord(pageHeight - (y2 - h))).appendAscii(" l ")
            .appendAscii(formatCoord(x2)).appendByte(' '.code).appendAscii(formatCoord(pageHeight - (y2 + h))).appendAscii(" l ")
            .appendAscii(formatCoord(x1)).appendByte(' '.code).appendAscii(formatCoord(pageHeight - (y1 + h))).appendAscii(" l h f\n")
    }

    override fun drawCircle(
        cx: Float,
        cy: Float,
        radius: Float,
        fillColor: Int?,
        strokeColor: Int?,
        strokeWidth: Float,
    ) {
        drawTiltedOval(cx, cy, radius, radius, 0f, fillColor, strokeColor, strokeWidth)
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
        if (fillColor != null) setFillColor(fillColor)
        if (strokeColor != null) {
            setStrokeColor(strokeColor)
            setStrokeWidth(strokeWidth)
        }
        val pts = rotatedEllipseBeziers(cx, cy, rx, ry, angleDeg)
        out.appendAscii(formatCoord(pts[0])).appendByte(' '.code)
            .appendAscii(formatCoord(pageHeight - pts[1])).appendAscii(" m\n")
        var idx = 2
        for (seg in 0 until 4) {
            out.appendAscii(formatCoord(pts[idx])).appendByte(' '.code)
                .appendAscii(formatCoord(pageHeight - pts[idx + 1])).appendByte(' '.code)
                .appendAscii(formatCoord(pts[idx + 2])).appendByte(' '.code)
                .appendAscii(formatCoord(pageHeight - pts[idx + 3])).appendByte(' '.code)
                .appendAscii(formatCoord(pts[idx + 4])).appendByte(' '.code)
                .appendAscii(formatCoord(pageHeight - pts[idx + 5])).appendAscii(" c\n")
            idx += 6
        }
        val op = when {
            fillColor != null && strokeColor != null -> "h B\n"
            fillColor != null -> "h f\n"
            else -> "h S\n"
        }
        out.appendAscii(op)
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
        val c1x = x0 + (2f / 3f) * (cx - x0)
        val c1y = y0 + (2f / 3f) * (cy - y0)
        val c2x = x1 + (2f / 3f) * (cx - x1)
        val c2y = y1 + (2f / 3f) * (cy - y1)
        drawCubicCurve(x0, y0, c1x, c1y, c2x, c2y, x1, y1, color, strokeWidth)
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
        setStrokeColor(color)
        setStrokeWidth(strokeWidth)
        out.appendAscii(formatCoord(x0)).appendByte(' '.code)
            .appendAscii(formatCoord(pageHeight - y0)).appendAscii(" m ")
            .appendAscii(formatCoord(c1x)).appendByte(' '.code)
            .appendAscii(formatCoord(pageHeight - c1y)).appendByte(' '.code)
            .appendAscii(formatCoord(c2x)).appendByte(' '.code)
            .appendAscii(formatCoord(pageHeight - c2y)).appendByte(' '.code)
            .appendAscii(formatCoord(x1)).appendByte(' '.code)
            .appendAscii(formatCoord(pageHeight - y1)).appendAscii(" c S\n")
    }

    override fun drawText(
        x: Float,
        baselineY: Float,
        text: String,
        fontSize: Float,
        bold: Boolean,
        color: Int,
        anchor: TextAnchor,
    ) {
        val normalized = normalizeWinAnsiText(text)
        val width = estimateTextWidth(normalized, fontSize, bold)
        val startX = when (anchor) {
            TextAnchor.LEFT -> x
            TextAnchor.CENTER -> x - width / 2f
            TextAnchor.RIGHT -> x - width
        }
        val pdfY = pageHeight - baselineY
        val fontRef = if (bold) "/F2" else "/F1"

        setFillColor(color)
        out.appendAscii("BT ")
            .appendAscii(fontRef).appendByte(' '.code)
            .appendAscii(formatCoord(fontSize)).appendAscii(" Tf ")
            .appendAscii(formatCoord(startX)).appendByte(' '.code)
            .appendAscii(formatCoord(pdfY)).appendAscii(" Td (")
            .appendWinAnsiEscaped(normalized)
            .appendAscii(") Tj ET\n")
    }

    private fun setFillColor(rgb: Int) {
        val masked = rgb and 0xFFFFFF
        if (masked == lastFillRgb) return
        lastFillRgb = masked
        appendRgb(masked)
        out.appendAscii(" rg\n")
    }

    private fun setStrokeColor(rgb: Int) {
        val masked = rgb and 0xFFFFFF
        if (masked == lastStrokeRgb) return
        lastStrokeRgb = masked
        appendRgb(masked)
        out.appendAscii(" RG\n")
    }

    private fun setStrokeWidth(width: Float) {
        val w = width.coerceAtLeast(0.1f)
        if (w == lastStrokeWidth) return
        lastStrokeWidth = w
        out.appendAscii(formatCoord(w)).appendAscii(" w\n")
    }

    private fun appendRgb(rgb: Int) {
        val r = ((rgb ushr 16) and 0xFF) / 255f
        val g = ((rgb ushr 8) and 0xFF) / 255f
        val b = (rgb and 0xFF) / 255f
        out.appendAscii(formatCoord(r)).appendByte(' '.code)
            .appendAscii(formatCoord(g)).appendByte(' '.code)
            .appendAscii(formatCoord(b))
    }
}

internal fun normalizeWinAnsiText(text: String): String {
    if (text.isEmpty()) return ""
    val sb = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        if (ch.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
            val lo = text[i + 1]
            val codePoint = ((ch.code - 0xD800) shl 10) + (lo.code - 0xDC00) + 0x10000
            when (codePoint) {
                0x1D10B -> sb.append('%')
                0x1D10C -> sb.append('O')
                else -> sb.append('?')
            }
            i += 2
            continue
        }
        when (ch) {
            '\r', '\n', '\t' -> sb.append(' ')
            '\u2013', '\u2014' -> sb.append('-')
            '\u2018', '\u2019' -> sb.append('\'')
            '\u201C', '\u201D' -> sb.append('"')
            '\u2026' -> sb.append("...")
            '\u266F' -> sb.append('#')
            '\u266D' -> sb.append('b')
            '\u266E' -> sb.append('n')
            '\u2669' -> sb.append('q')
            '\u2192' -> sb.append("->")
            else -> {
                val code = ch.code
                when {
                    code in 0x20..0x7E -> sb.append(ch)
                    code in 0xA0..0xFF -> sb.append(ch)
                    code < 0x20 -> Unit
                    else -> sb.append('?')
                }
            }
        }
        i++
    }
    return sb.toString()
}

private class PdfByteBuilder(initialCapacity: Int = 1024) {
    private var buf = ByteArray(initialCapacity.coerceAtLeast(64))
    var size: Int = 0
        private set

    fun appendByte(b: Int): PdfByteBuilder {
        ensureCapacity(1)
        buf[size++] = (b and 0xFF).toByte()
        return this
    }

    fun appendBytes(bytes: ByteArray): PdfByteBuilder {
        if (bytes.isEmpty()) return this
        ensureCapacity(bytes.size)
        bytes.copyInto(buf, destinationOffset = size)
        size += bytes.size
        return this
    }

    fun appendAscii(s: String): PdfByteBuilder {
        if (s.isEmpty()) return this
        ensureCapacity(s.length)
        for (i in s.indices) {
            buf[size++] = (s[i].code and 0xFF).toByte()
        }
        return this
    }

    fun appendWinAnsiEscaped(normalized: String): PdfByteBuilder {
        for (ch in normalized) {
            when (ch) {
                '\\' -> appendAscii("\\\\")
                '(' -> appendAscii("\\(")
                ')' -> appendAscii("\\)")
                else -> appendByte(ch.code and 0xFF)
            }
        }
        return this
    }

    fun toByteArray(): ByteArray = buf.copyOf(size)

    private fun ensureCapacity(extra: Int) {
        val needed = size + extra
        if (needed <= buf.size) return
        var newCap = buf.size * 2
        while (newCap < needed) newCap *= 2
        buf = buf.copyOf(newCap)
    }
}
