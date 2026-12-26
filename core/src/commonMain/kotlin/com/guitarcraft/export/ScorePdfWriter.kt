package com.guitarcraft.export

import com.guitarcraft.layout.estimateTextWidth
import com.guitarcraft.model.Score

/**
 * Clean-room, pure-Kotlin multi-page PDF 1.4 score & tablature exporter.
 *
 * Chinese, Japanese and Korean text uses non-embedded Adobe CID fonts with predefined `UTF16` CMaps (PDF 1.5): the
 * reader supplies the glyphs. Their objects follow the pages and exist only when a page needs them.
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
        val pageW = pageSize.widthPt
        val pageH = pageSize.heightPt

        // The content streams come first: they say which CJK fonts and characters the file needs.
        val usedChars = HashSet<Int>()
        val streams = (0 until pageCount).map { p ->
            val streamBuf = PdfByteBuilder(16384)
            streamBuf.appendAscii("q\n1 J\n1 j\n")
            val canvas = PdfCanvas(streamBuf, pageH.toFloat(), usedChars)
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
            streamBuf.toByteArray() to canvas.scripts
        }

        // After the pages: the ToUnicode map, then three objects for each CJK font.
        val scripts = CjkScript.entries.filter { script -> streams.any { script in it.second } }
        val toUnicodeId = 5 + pageCount * 2
        fun fontId(script: CjkScript) = toUnicodeId + 1 + 3 * scripts.indexOf(script)
        val totalObjects = if (scripts.isEmpty()) 4 + pageCount * 2 else toUnicodeId + 3 * scripts.size
        val offsets = IntArray(totalObjects + 1)

        val pdf = PdfByteBuilder(32768)
        // PDF 1.4 header + binary comment line
        pdf.appendAscii(if (scripts.isEmpty()) "%PDF-1.4\n%" else "%PDF-1.5\n%")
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

        for (p in 0 until pageCount) {
            val pageObjId = 5 + p * 2
            val contentObjId = 6 + p * 2
            val (streamBytes, pageScripts) = streams[p]
            val cjk = CjkScript.entries.filter { it in pageScripts }.joinToString("") { " ${it.resource} ${fontId(it)} 0 R" }

            offsets[pageObjId] = pdf.size
            pdf.appendAscii(
                "$pageObjId 0 obj\n" +
                    "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $pageW $pageH] " +
                    "/Resources << /Font << /F1 3 0 R /F2 4 0 R$cjk >> >> " +
                    "/Contents $contentObjId 0 R >>\n" +
                    "endobj\n",
            )

            offsets[contentObjId] = pdf.size
            pdf.appendAscii("$contentObjId 0 obj\n<< /Length ${streamBytes.size} >>\nstream\n")
            pdf.appendBytes(streamBytes)
            pdf.appendAscii("\nendstream\nendobj\n")
        }

        if (scripts.isNotEmpty()) {
            val map = toUnicodeMap(usedChars)
            offsets[toUnicodeId] = pdf.size
            pdf.appendAscii("$toUnicodeId 0 obj\n<< /Length ${map.length} >>\nstream\n$map\nendstream\nendobj\n")
        }
        for (script in scripts) {
            val type0 = fontId(script)
            val cid = type0 + 1
            val descriptor = type0 + 2
            offsets[type0] = pdf.size
            pdf.appendAscii(
                "$type0 0 obj\n<< /Type /Font /Subtype /Type0 /BaseFont /${script.baseFont}-${script.cmap} " +
                    "/Encoding /${script.cmap} /DescendantFonts [$cid 0 R] /ToUnicode $toUnicodeId 0 R >>\nendobj\n",
            )
            offsets[cid] = pdf.size
            pdf.appendAscii(
                "$cid 0 obj\n<< /Type /Font /Subtype /CIDFontType0 /BaseFont /${script.baseFont} " +
                    "/CIDSystemInfo << /Registry (Adobe) /Ordering (${script.ordering}) /Supplement ${script.supplement} >> " +
                    "/FontDescriptor $descriptor 0 R /DW 1000${script.widths} >>\nendobj\n",
            )
            offsets[descriptor] = pdf.size
            pdf.appendAscii(
                "$descriptor 0 obj\n<< /Type /FontDescriptor /FontName /${script.baseFont} /Flags 6 " +
                    "/FontBBox [0 -141 1000 859] /ItalicAngle 0 /Ascent 859 /Descent -141 /CapHeight 700 /StemV 80 >>\nendobj\n",
            )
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

/** A CJK character collection. The order is the order of the PDF font objects. */
private enum class CjkScript(
    val resource: String,
    val baseFont: String,
    val cmap: String,
    val ordering: String,
    val supplement: Int,
    val widths: String,
) {
    /** The default for Han characters and punctuation. */
    CHINESE("/F3", "STSong-Light", "UniGB-UTF16-H", "GB1", 4, ""),

    /** Kana, and everything CJK in a text that has kana. CIDs 327 to 389 are the half-width katakana. */
    JAPANESE("/F4", "HeiseiMin-W3", "UniJIS-UTF16-H", "Japan1", 4, " /W [327 389 500]"),

    /** Hangul, and everything CJK but kana in a text that has hangul. */
    KOREAN("/F5", "HYSMyeongJo-Medium", "UniKS-UTF16-H", "Korea1", 1, ""),
}

/** Radicals, CJK punctuation, kana, bopomofo, hangul, Han, compatibility and full-width forms. */
private fun isCjk(c: Int): Boolean =
    c in 0x2E80..0x2FDF || c in 0x3000..0x9FFF || c in 0xAC00..0xD7A3 || c in 0xF900..0xFAFF ||
        c in 0xFE30..0xFE4F || c in 0xFF00..0xFFEF || c in 0x20000..0x3FFFF

private fun isKana(c: Int): Boolean = c in 0x3040..0x30FF || c in 0x31F0..0x31FF || c in 0xFF66..0xFF9F

private fun isHangul(c: Int): Boolean = c in 0x3130..0x318F || c in 0xAC00..0xD7A3 || c in 0xFFA0..0xFFDC

/** The code points of [text]; a lone surrogate counts as itself. */
private fun codePoints(text: String): List<Int> {
    val out = ArrayList<Int>(text.length)
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        if (ch.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
            out.add(((ch.code - 0xD800) shl 10) + (text[i + 1].code - 0xDC00) + 0x10000)
            i += 2
        } else {
            out.add(ch.code)
            i++
        }
    }
    return out
}

private fun utf16Hex(c: Int): String {
    fun unit(u: Int) = u.toString(16).uppercase().padStart(4, '0')
    return if (c < 0x10000) unit(c) else unit(0xD800 + ((c - 0x10000) shr 10)) + unit(0xDC00 + ((c - 0x10000) and 0x3FF))
}

/** The codes of the CJK fonts are UTF-16, so each character maps to itself. */
private fun toUnicodeMap(chars: Set<Int>): String = buildString {
    append("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n")
    append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n")
    append("/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n")
    append("3 begincodespacerange\n<0000> <D7FF>\n<D800DC00> <DBFFDFFF>\n<E000> <FFFF>\nendcodespacerange\n")
    for (block in chars.sorted().chunked(100)) {
        append("${block.size} beginbfchar\n")
        for (c in block) {
            val code = utf16Hex(c)
            append("<$code> <$code>\n")
        }
        append("endbfchar\n")
    }
    append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend")
}

private class PdfCanvas(
    private val out: PdfByteBuilder,
    private val pageHeight: Float,
    /** CJK characters of the whole file. */
    private val chars: MutableSet<Int>,
) : ScoreCanvas {
    /** CJK fonts of this page. */
    val scripts = HashSet<CjkScript>()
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
        show(normalized, fontSize, fontRef, "${formatCoord(startX)} ${formatCoord(pdfY)}")
    }

    /** `BT` to `ET`: Helvetica for Latin runs, a CID font for CJK runs; each run goes on where the last one ended. */
    private fun show(text: String, fontSize: Float, latin: String, at: String) {
        val points = codePoints(text)
        val base = when {
            points.any(::isKana) -> CjkScript.JAPANESE
            points.any(::isHangul) -> CjkScript.KOREAN
            else -> CjkScript.CHINESE
        }
        val runs = ArrayList<Pair<CjkScript?, MutableList<Int>>>()
        for (c in points) {
            val script = when {
                !isCjk(c) -> null
                isKana(c) -> CjkScript.JAPANESE
                isHangul(c) -> CjkScript.KOREAN
                else -> base
            }
            if (runs.isEmpty() || runs.last().first != script) runs.add(script to ArrayList())
            runs.last().second.add(c)
        }
        if (runs.isEmpty()) runs.add(null to ArrayList())

        out.appendAscii("BT ")
        runs.forEachIndexed { i, (script, run) ->
            out.appendAscii(script?.resource ?: latin).appendByte(' '.code)
                .appendAscii(formatCoord(fontSize)).appendAscii(" Tf ")
            if (i == 0) out.appendAscii(at).appendAscii(" Td ")
            if (script != null) {
                scripts.add(script)
                chars.addAll(run)
                out.appendByte('<'.code)
                run.forEach { out.appendAscii(utf16Hex(it)) }
                out.appendAscii("> Tj ")
            } else {
                // Outside CJK runs only U+0020..U+00FF is left.
                out.appendByte('('.code)
                    .appendWinAnsiEscaped(run.map { it.toChar() }.toCharArray().concatToString())
                    .appendAscii(") Tj ")
            }
        }
        out.appendAscii("ET\n")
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
                else -> if (isCjk(codePoint)) sb.append(ch).append(lo) else sb.append('?')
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
                    isCjk(code) -> sb.append(ch)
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
