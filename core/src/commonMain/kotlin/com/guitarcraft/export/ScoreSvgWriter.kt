package com.guitarcraft.export

import com.guitarcraft.layout.BarLayout
import com.guitarcraft.layout.BeamGroup
import com.guitarcraft.layout.BeatLayout
import com.guitarcraft.layout.NoteLayout
import com.guitarcraft.layout.PercussionMap
import com.guitarcraft.layout.PercussionNoteHead
import com.guitarcraft.layout.ScoreLayout
import com.guitarcraft.layout.ScoreLayoutEngine
import com.guitarcraft.layout.TupletSpan
import com.guitarcraft.layout.VoiceLayout
import com.guitarcraft.layout.dynamicMarks
import com.guitarcraft.layout.onStaff
import com.guitarcraft.model.BarlineStyle
import com.guitarcraft.model.Duration
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.showsTimeSignatureAfter
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.SlideType
import com.guitarcraft.model.TimeSignature
import com.guitarcraft.model.Track
import com.guitarcraft.model.lyricSyllablesByBeat
import com.guitarcraft.theory.MusicTheory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin

/**
 * Standard print page dimensions in PostScript/PDF points (72 pt = 1 inch).
 */
enum class ScorePageSize(val widthPt: Int, val heightPt: Int) {
    A4(595, 842),
    LETTER(612, 792),
}

/**
 * Clean-room, pure-Kotlin Vector SVG score & tablature exporter.
 */
class ScoreSvgWriter {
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
        val pageGap = if (pageCount > 1) 16 else 0
        val totalHeight = pageCount * pageSize.heightPt + (pageCount - 1) * pageGap

        val sb = StringBuilder(16384)
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append(
            """<svg xmlns="http://www.w3.org/2000/svg" width="${pageSize.widthPt}" height="$totalHeight" viewBox="0 0 ${pageSize.widthPt} $totalHeight">""",
        ).append('\n')

        if (pageCount > 1) {
            sb.append(
                """  <rect x="0" y="0" width="${pageSize.widthPt}" height="$totalHeight" fill="#F3F4F6"/>""",
            ).append('\n')
        }

        val canvas = SvgCanvas(sb)
        for (pageIdx in doc.pages.indices) {
            val pageY = pageIdx * (pageSize.heightPt + pageGap)
            sb.append("""  <g transform="translate(0,$pageY)">""").append('\n')
            sb.append(
                """    <rect x="0" y="0" width="${pageSize.widthPt}" height="${pageSize.heightPt}" fill="#FFFFFF" stroke="#D1D5DB" stroke-width="0.75"/>""",
            ).append('\n')
            ScoreVectorRenderer.renderPage(
                pointCanvas = canvas,
                doc = doc,
                page = doc.pages[pageIdx],
                pageIndex = pageIdx,
                pageCount = pageCount,
            )
            sb.append("  </g>").append('\n')
        }

        sb.append("</svg>\n")
        return sb.toString().encodeToByteArray()
    }
}

/** Pages are laid out in units of their own, with more room than points give, and drawn this much smaller. */
private const val PAGE_SCALE = 0.72f

internal enum class TextAnchor {
    LEFT,
    CENTER,
    RIGHT,
}

internal interface ScoreCanvas {
    fun drawRect(
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        fillColor: Int?,
        strokeColor: Int? = null,
        strokeWidth: Float = 1f,
    )

    fun drawLine(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        color: Int,
        strokeWidth: Float = 1f,
    )

    /** A thick line with upright ends, [thickness] measured upright. */
    fun drawBeam(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, thickness: Float)

    fun drawCircle(
        cx: Float,
        cy: Float,
        radius: Float,
        fillColor: Int?,
        strokeColor: Int? = null,
        strokeWidth: Float = 1f,
    )

    fun drawTiltedOval(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        angleDeg: Float,
        fillColor: Int?,
        strokeColor: Int? = null,
        strokeWidth: Float = 1f,
    )

    fun drawQuadCurve(
        x0: Float,
        y0: Float,
        cx: Float,
        cy: Float,
        x1: Float,
        y1: Float,
        color: Int,
        strokeWidth: Float = 1f,
    )

    fun drawCubicCurve(
        x0: Float,
        y0: Float,
        c1x: Float,
        c1y: Float,
        c2x: Float,
        c2y: Float,
        x1: Float,
        y1: Float,
        color: Int,
        strokeWidth: Float = 1f,
    )

    fun drawText(
        x: Float,
        baselineY: Float,
        text: String,
        fontSize: Float,
        bold: Boolean = false,
        color: Int = 0x111827,
        anchor: TextAnchor = TextAnchor.LEFT,
    )
}

private class SvgCanvas(private val sb: StringBuilder) : ScoreCanvas {
    override fun drawRect(
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        fillColor: Int?,
        strokeColor: Int?,
        strokeWidth: Float,
    ) {
        sb.append("    <rect x=\"").append(formatCoord(x))
            .append("\" y=\"").append(formatCoord(y))
            .append("\" width=\"").append(formatCoord(width))
            .append("\" height=\"").append(formatCoord(height))
            .append("\" fill=\"").append(if (fillColor != null) hexColor(fillColor) else "none").append('"')
        if (strokeColor != null) {
            sb.append(" stroke=\"").append(hexColor(strokeColor))
                .append("\" stroke-width=\"").append(formatCoord(strokeWidth)).append('"')
        }
        sb.append("/>\n")
    }

    override fun drawLine(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        color: Int,
        strokeWidth: Float,
    ) {
        sb.append("    <line x1=\"").append(formatCoord(x1))
            .append("\" y1=\"").append(formatCoord(y1))
            .append("\" x2=\"").append(formatCoord(x2))
            .append("\" y2=\"").append(formatCoord(y2))
            .append("\" stroke=\"").append(hexColor(color))
            .append("\" stroke-width=\"").append(formatCoord(strokeWidth))
            .append("\" stroke-linecap=\"round\"/>\n")
    }

    override fun drawBeam(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, thickness: Float) {
        val h = thickness / 2f
        sb.append("    <path d=\"M").append(formatCoord(x1)).append(' ').append(formatCoord(y1 - h))
            .append(" L").append(formatCoord(x2)).append(' ').append(formatCoord(y2 - h))
            .append(" L").append(formatCoord(x2)).append(' ').append(formatCoord(y2 + h))
            .append(" L").append(formatCoord(x1)).append(' ').append(formatCoord(y1 + h))
            .append(" Z\" fill=\"").append(hexColor(color)).append("\"/>\n")
    }

    override fun drawCircle(
        cx: Float,
        cy: Float,
        radius: Float,
        fillColor: Int?,
        strokeColor: Int?,
        strokeWidth: Float,
    ) {
        sb.append("    <circle cx=\"").append(formatCoord(cx))
            .append("\" cy=\"").append(formatCoord(cy))
            .append("\" r=\"").append(formatCoord(radius))
            .append("\" fill=\"").append(if (fillColor != null) hexColor(fillColor) else "none").append('"')
        if (strokeColor != null) {
            sb.append(" stroke=\"").append(hexColor(strokeColor))
                .append("\" stroke-width=\"").append(formatCoord(strokeWidth)).append('"')
        }
        sb.append("/>\n")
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
        sb.append("    <ellipse cx=\"").append(formatCoord(cx))
            .append("\" cy=\"").append(formatCoord(cy))
            .append("\" rx=\"").append(formatCoord(rx))
            .append("\" ry=\"").append(formatCoord(ry))
            .append("\" transform=\"rotate(").append(formatCoord(angleDeg))
            .append(' ').append(formatCoord(cx)).append(' ').append(formatCoord(cy)).append(")\"")
            .append(" fill=\"").append(if (fillColor != null) hexColor(fillColor) else "none").append('"')
        if (strokeColor != null) {
            sb.append(" stroke=\"").append(hexColor(strokeColor))
                .append("\" stroke-width=\"").append(formatCoord(strokeWidth)).append('"')
        }
        sb.append("/>\n")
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
        sb.append("    <path d=\"M").append(formatCoord(x0)).append(' ').append(formatCoord(y0))
            .append(" Q").append(formatCoord(cx)).append(' ').append(formatCoord(cy))
            .append(' ').append(formatCoord(x1)).append(' ').append(formatCoord(y1))
            .append("\" fill=\"none\" stroke=\"").append(hexColor(color))
            .append("\" stroke-width=\"").append(formatCoord(strokeWidth))
            .append("\" stroke-linecap=\"round\"/>\n")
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
        sb.append("    <path d=\"M").append(formatCoord(x0)).append(' ').append(formatCoord(y0))
            .append(" C").append(formatCoord(c1x)).append(' ').append(formatCoord(c1y))
            .append(' ').append(formatCoord(c2x)).append(' ').append(formatCoord(c2y))
            .append(' ').append(formatCoord(x1)).append(' ').append(formatCoord(y1))
            .append("\" fill=\"none\" stroke=\"").append(hexColor(color))
            .append("\" stroke-width=\"").append(formatCoord(strokeWidth))
            .append("\" stroke-linecap=\"round\"/>\n")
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
        val anchorAttr = when (anchor) {
            TextAnchor.LEFT -> "start"
            TextAnchor.CENTER -> "middle"
            TextAnchor.RIGHT -> "end"
        }
        sb.append("    <text x=\"").append(formatCoord(x))
            .append("\" y=\"").append(formatCoord(baselineY))
            .append("\" font-family=\"Helvetica, Arial, sans-serif\" font-size=\"")
            .append(formatCoord(fontSize)).append('"')
        if (bold) {
            sb.append(" font-weight=\"bold\"")
        }
        if (anchor != TextAnchor.LEFT) {
            sb.append(" text-anchor=\"").append(anchorAttr).append('"')
        }
        sb.append(" fill=\"").append(hexColor(color)).append("\">")
            .append(escapeXml(text))
            .append("</text>\n")
    }

    private fun hexColor(rgb: Int): String {
        val v = rgb and 0xFFFFFF
        return "#" + v.toString(16).padStart(6, '0').uppercase()
    }
}

/** Passes everything on to [inner] at [PAGE_SCALE], which turns the units of the virtual page into points. */
private class ScaledCanvas(private val inner: ScoreCanvas) : ScoreCanvas {
    private fun s(v: Float) = v * PAGE_SCALE

    override fun drawRect(x: Float, y: Float, width: Float, height: Float, fillColor: Int?, strokeColor: Int?, strokeWidth: Float) =
        inner.drawRect(s(x), s(y), s(width), s(height), fillColor, strokeColor, s(strokeWidth))

    override fun drawLine(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, strokeWidth: Float) =
        inner.drawLine(s(x1), s(y1), s(x2), s(y2), color, s(strokeWidth))

    override fun drawBeam(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, thickness: Float) =
        inner.drawBeam(s(x1), s(y1), s(x2), s(y2), color, s(thickness))

    override fun drawCircle(cx: Float, cy: Float, radius: Float, fillColor: Int?, strokeColor: Int?, strokeWidth: Float) =
        inner.drawCircle(s(cx), s(cy), s(radius), fillColor, strokeColor, s(strokeWidth))

    override fun drawTiltedOval(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        angleDeg: Float,
        fillColor: Int?,
        strokeColor: Int?,
        strokeWidth: Float,
    ) = inner.drawTiltedOval(s(cx), s(cy), s(rx), s(ry), angleDeg, fillColor, strokeColor, s(strokeWidth))

    override fun drawQuadCurve(x0: Float, y0: Float, cx: Float, cy: Float, x1: Float, y1: Float, color: Int, strokeWidth: Float) =
        inner.drawQuadCurve(s(x0), s(y0), s(cx), s(cy), s(x1), s(y1), color, s(strokeWidth))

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
    ) = inner.drawCubicCurve(s(x0), s(y0), s(c1x), s(c1y), s(c2x), s(c2y), s(x1), s(y1), color, s(strokeWidth))

    override fun drawText(x: Float, baselineY: Float, text: String, fontSize: Float, bold: Boolean, color: Int, anchor: TextAnchor) =
        inner.drawText(s(x), s(baselineY), text, s(fontSize), bold, color, anchor)
}

/**
 * Draws nothing; keeps the highest and lowest y any drawing reaches: the edges of a shape, the outermost control points
 * of a curve, from three quarters of its size above the baseline to a quarter below it for text.
 */
private class InkExtent : ScoreCanvas {
    var top = 0f
    var bottom = 0f

    private fun reach(from: Float, to: Float) {
        top = min(top, from)
        bottom = max(bottom, to)
    }

    override fun drawRect(x: Float, y: Float, width: Float, height: Float, fillColor: Int?, strokeColor: Int?, strokeWidth: Float) =
        reach(y, y + height)

    override fun drawLine(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, strokeWidth: Float) =
        reach(min(y1, y2) - strokeWidth / 2f, max(y1, y2) + strokeWidth / 2f)

    override fun drawBeam(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, thickness: Float) =
        reach(min(y1, y2) - thickness / 2f, max(y1, y2) + thickness / 2f)

    override fun drawCircle(cx: Float, cy: Float, radius: Float, fillColor: Int?, strokeColor: Int?, strokeWidth: Float) =
        reach(cy - radius, cy + radius)

    override fun drawTiltedOval(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        angleDeg: Float,
        fillColor: Int?,
        strokeColor: Int?,
        strokeWidth: Float,
    ) = reach(cy - max(rx, ry), cy + max(rx, ry))

    override fun drawQuadCurve(x0: Float, y0: Float, cx: Float, cy: Float, x1: Float, y1: Float, color: Int, strokeWidth: Float) =
        reach(min(min(y0, cy), y1), max(max(y0, cy), y1))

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
    ) = reach(min(min(y0, c1y), min(c2y, y1)), max(max(y0, c1y), max(c2y, y1)))

    override fun drawText(x: Float, baselineY: Float, text: String, fontSize: Float, bold: Boolean, color: Int, anchor: TextAnchor) =
        reach(baselineY - fontSize * 0.75f, baselineY + fontSize * 0.25f)
}

internal fun escapeXml(text: String): String {
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        when (ch) {
            '&' -> out.append("&amp;")
            '<' -> out.append("&lt;")
            '>' -> out.append("&gt;")
            '"' -> out.append("&quot;")
            '\'' -> out.append("&apos;")
            else -> {
                if (ch.isHighSurrogate()) {
                    if (i + 1 < text.length && text[i + 1].isLowSurrogate()) {
                        out.append(ch).append(text[i + 1])
                        i++
                    }
                } else if (!ch.isLowSurrogate()) {
                    val code = ch.code
                    if (code >= 0x20 || ch == '\t' || ch == '\n' || ch == '\r') {
                        out.append(ch)
                    }
                }
            }
        }
        i++
    }
    return out.toString()
}

internal fun formatCoord(value: Float): String {
    if (!value.isFinite()) return "0"
    val scaled = round(value * 100.0).toLong()
    if (scaled == 0L) return "0"
    val neg = scaled < 0L
    val absVal = if (neg) -scaled else scaled
    val intPart = absVal / 100L
    val fracPart = (absVal % 100L).toInt()
    val prefix = if (neg) "-" else ""
    return when {
        fracPart == 0 -> "$prefix$intPart"
        fracPart % 10 == 0 -> "$prefix$intPart.${fracPart / 10}"
        fracPart < 10 -> "$prefix$intPart.0$fracPart"
        else -> "$prefix$intPart.$fracPart"
    }
}

internal fun estimateTextWidth(text: String, fontSize: Float, bold: Boolean = false): Float {
    if (text.isEmpty()) return 0f
    var units = 0f
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        if (ch.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
            units += 0.72f
            i += 2
            continue
        }
        units += when (ch) {
            ' ', '.', ',', '\'', '`', '|', ':', ';', '!', 'i', 'l', 'I' -> 0.28f
            '(', ')', '[', ']', 'f', 'j', 'r', 't', '-', '/' -> 0.35f
            'M', 'W', 'm', 'w', '@' -> 0.82f
            in '0'..'9' -> 0.556f
            in 'A'..'Z' -> if (bold) 0.70f else 0.67f
            else -> if (bold) 0.56f else 0.53f
        }
        i++
    }
    return units * fontSize
}

/** How far above the notes each row of marks over a system stands, from the nearest up, and the [height] of them all. */
internal data class MarkRows(
    val text: Float,
    val tempo: Float,
    val ending: Float,
    val marker: Float,
    val directions: Float,
    val height: Float,
)

internal data class PlacedSystem(
    val systemIndex: Int,
    val yTop: Float,
    val aboveSpace: Float,
    val rows: MarkRows,
    /** How far the marks above the staff rise to clear the notes. */
    val rise: Float,
    /** How far the tablature moves down to clear the notes. */
    val drop: Float,
    val height: Float,
    val bars: List<BarLayout>,
    val width: Float,
    val xScale: Float,
)

internal data class ScorePagePlan(
    val systems: List<PlacedSystem>,
)

internal data class ScoreVectorDocument(
    val pageSize: ScorePageSize,
    val title: String,
    val artist: String,
    val trackInfoLine: String,
    val score: Score,
    val track: Track?,
    val scoreLayout: ScoreLayout?,
    val tabStringCount: Int,
    val showStandardNotation: Boolean,
    val pages: List<ScorePagePlan>,
    /** Piano grand staff: a second (bass) notation staff below the treble one. */
    val grandStaff: Boolean = false,
    /** Dynamic marks by (bar index, beat index) of voice 1. */
    val dynamicMarks: Map<Pair<Int, Int>, String> = emptyMap(),
    /** The syllables of each shown lyrics line by (bar index, beat index) of voice 1. */
    val lyrics: List<Map<Pair<Int, Int>, String>> = emptyList(),
)

/** A voice as one staff draws it. */
private class StaffVoice(
    val beats: List<BeatLayout>,
    val beamGroups: List<BeamGroup>,
    val tupletSpans: List<TupletSpan>,
    /** The fixed stem direction; null follows the notes. */
    val stemUp: Boolean?,
    /** The y each rest beat is centred on. */
    val restMids: List<Float>,
    /** The centre x of each beat, and how far its heads and stem stand right of it to clear another voice. */
    val centers: List<Float>,
    val shifts: List<Float>,
    /** The column of each note's accidental, per beat from the lowest note up. */
    val accidentalColumns: List<List<Int>>,
) {
    /** The highest and lowest y of the heads and stem, or the rest, of each beat drawn so far. */
    val reach = HashMap<Int, Pair<Float, Float>>()

    fun extendReach(bl: BeatLayout, y: Float) {
        reach[bl.beatIndex] = reach.getValue(bl.beatIndex).let { (top, bottom) -> min(top, y) to max(bottom, y) }
    }

    fun headX(bl: BeatLayout): Float = centers[bl.beatIndex] + shifts[bl.beatIndex]
}

/** Voice 1, then the extra voices. */
private fun BarLayout.voices(): List<VoiceLayout> = listOf(VoiceLayout(0, beats, beamGroups, tupletSpans)) + extraVoices

private fun BarLayout.beatsOf(voiceIndex: Int): List<BeatLayout> = voices().firstOrNull { it.voiceIndex == voiceIndex }?.beats.orEmpty()

private fun VoiceLayout.plays(): Boolean = beats.any { it.plays() }

private fun BeatLayout.plays(): Boolean = !beat.isRest && !beat.isEmpty && notes.isNotEmpty()

/** The tick each beat starts at in the bar, then the tick the last one ends at. */
private fun List<BeatLayout>.starts(): List<Int> = runningFold(0) { tick, bl -> tick + bl.ticks }

private val BeatLayout.isHollow: Boolean get() = beat.duration == Duration.WHOLE || beat.duration == Duration.HALF

/** Staff position of a note; a drum sits where the kit map puts it. */
private val NoteLayout.step: Int get() = if (isPercussion) PercussionMap.pieceForMidi(midiPitch).staffStep else stavePitch.staffStep

private fun startTogether(a: BeatLayout, b: BeatLayout, xScale: Float): Boolean = abs(a.xInBar - b.xInBar) * xScale <= 0.5f

internal object ScoreVectorRenderer {
    private const val COLOR_BG = 0xFFFFFF
    private const val COLOR_TEXT = 0x111827
    private const val COLOR_MUTED = 0x4B5563
    private const val COLOR_LINE = 0x6B7280
    private const val COLOR_BARLINE = 0x374151
    private const val COLOR_ACCENT = 0x1D4ED8
    private const val COLOR_BEND = 0xB45309
    private const val COLOR_ARTICULATION = 0x1F2937

    private const val MARGIN_X = 50f
    private const val NOTATION_STEP = 3.2f
    private const val STAFF_SPACE = NOTATION_STEP * 2f
    private const val NOTATION_HEIGHT = NOTATION_STEP * 8f
    private const val NOTATION_TO_TAB_GAP = 26f
    private const val OCTAVE_SIGN_FONT = 8f
    private const val OCTAVE_SIGN_TREBLE_STEPS = 9.5f
    private const val OCTAVE_SIGN_BASS_STEPS = 6.2f

    /** How far notes may reach above the top staff line before the marks there rise. */
    private const val MARKS_FREE = 3f

    /** Least room between the lowest note and the highest fret number or mark of the tablature, which drops to keep it. */
    private const val TAB_CLEAR = 4f
    private const val GRAND_STAFF_GAP = 25.6f
    private const val TAB_LINE_SPACING = STAFF_SPACE * 1.5f
    private const val TAB_FONT = 11f

    /** How far over the top tablature line bends end. */
    private const val BEND_TOP = STAFF_SPACE * 3f
    private const val BEND_LABEL_ROW = 6.5f

    /** From the right-hand fingers of one voice to those of the next over the tablature. */
    private const val FINGER_ROW = 6.5f

    /** Room under the tablature, and how far under it dynamic marks and lyrics start: the tablature alone has the rhythm there. */
    private const val BELOW_SPACE = 14f
    private const val BELOW_SPACE_TAB_ONLY = 34f

    /** Line widths: staff and string lines, the line at the left of a system, barlines and the thick part of a repeat or final one. */
    private const val STAFF_LINE = 0.35f
    private const val SYSTEM_LINE = 1.15f
    private const val BARLINE = 1f
    private const val THICK_BARLINE = 3.2f

    /** How far inside its bar the thick and the thin line of a repeat or final barline stand; the thick one ends where a plain one does. */
    private const val THICK_BARLINE_INSET = 1.1f
    private const val THIN_BARLINE_INSET = 5.9f
    private const val LEDGER_LINE = 0.85f

    /** How far ledger lines go beyond the head; their round ends add half their width. */
    private const val LEDGER_OVERHANG = 0.9f
    private const val HEAD_RX = 4.2f
    private const val HEAD_RY = 2.9f
    private const val HEAD_ANGLE = -20f

    /** Half the width of a head, as tilted, and of a whole note's. */
    private const val HEAD_HALF = 4.1f
    private const val WHOLE_HEAD_HALF = 5.4f

    /** How far the second of two heads a step apart stands right of the first: in a chord, and between two voices. */
    private const val HEAD_NUDGE = 7.4f
    private const val VOICE_SHIFT = 8.6f
    private const val STEM_WIDTH = 0.85f

    /** From the middle of a head to its stem. */
    private const val STEM_X = 3.65f

    /** From the last head to the end of the stem; under a beam the shortest one is at least the second. */
    private const val STEM_LENGTH = 21.8f
    private const val BEAMED_STEM_LENGTH = 17f
    private const val BEAM_THICKNESS = 3.2f

    /** From one beam or flag to the next. */
    private const val BEAM_STEP = 4.86f

    /** From the outermost note, stem or beam to a tuplet bracket. */
    private const val TUPLET_GAP = 6f

    /** Accidentals nearer than this many steps stand in columns, so far apart. */
    private const val ACCIDENTAL_STEPS = 4
    private const val ACCIDENTAL_COLUMN = 7.4f

    private val TREBLE_CLEF = listOf(
        floatArrayOf(1.3f, 1.32f, -0.45f, 0.62f, -0.3f, 0.7f, 0.82f, 1.5f, 0.84f),
        floatArrayOf(2f, 1.5f, 0.84f, 2.85f, 0.84f, 2.8f, -0.95f, 1.5f, -0.95f),
        floatArrayOf(2.1f, 1.5f, -0.95f, -0.2f, -0.95f, -0.2f, 0.95f, 1.05f, 2f),
        floatArrayOf(1.7f, 1.05f, 2f, 1.9f, 2.65f, 2.15f, 3.5f, 1.8f, 4.1f),
        floatArrayOf(1.3f, 1.8f, 4.1f, 1.5f, 4.5f, 1.05f, 3.6f, 1.12f, 2.9f),
        floatArrayOf(1.2f, 1.12f, 2.9f, 1.25f, 1.6f, 1.6f, -0.2f, 1.8f, -1.5f),
        floatArrayOf(1.2f, 1.8f, -1.5f, 2f, -2.6f, 0.75f, -2.85f, 0.62f, -2.1f),
    )
    private val BASS_CLEF = listOf(
        floatArrayOf(1.2f, 0.2f, 0.1f, 0.3f, 1f, 1.95f, 1.35f, 2f, -0.05f),
        floatArrayOf(2f, 2f, -0.05f, 2f, -1.2f, 1.1f, -2f, 0.1f, -2.45f),
    )

    /** How much taller a system with dynamic marks is. */
    private const val DYNAMICS_ROW = 10f

    /** Lyrics lines shown under the tablature, the distance between their baselines and the most of one syllable that is drawn. */
    private const val LYRIC_LINES = 2
    private const val LYRIC_ROW = 12f
    private const val LYRIC_FONT = 8f
    private const val LYRIC_MIN_FONT = 5.5f
    private const val LYRIC_MAX_CHARS = 64

    private const val FOOTER_BOTTOM_PAD = 50f

    private const val TITLE_BASELINE = 64f
    private const val ARTIST_BASELINE = 84f

    private fun infoBaseline(artist: String): Float = if (artist.isNotEmpty()) 106f else 88f

    /** [fontSize], or the smaller size at which [text] is no wider than [room]. */
    private fun fitted(text: String, fontSize: Float, bold: Boolean, room: Float): Float =
        min(fontSize, fontSize * room / max(estimateTextWidth(text, fontSize, bold), 1f))

    fun buildDocument(
        score: Score,
        trackIndex: Int,
        includeStandardNotation: Boolean,
        pageSize: ScorePageSize,
    ): ScoreVectorDocument {
        val track = score.tracks.getOrNull(trackIndex) ?: score.tracks.firstOrNull()
        val title = score.title.trim().ifEmpty { "Untitled Score" }
        val artist = score.artist.trim()
        val tabStringCount = if (track != null && track.strings.isNotEmpty()) track.strings.size else 6

        val trackInfoLine = if (track == null) {
            "Tempo: ${score.tempo} BPM"
        } else {
            val tName = track.name.trim().ifEmpty { "Track ${track.index + 1}" }
            val tuning = formatTuning(track)
            "$tName  |  $tuning  |  ${score.tempo} BPM"
        }

        val contentWidth = (pageSize.widthPt / PAGE_SCALE - MARGIN_X * 2f).coerceAtLeast(120f)
        val scoreLayout = if (track != null) {
            ScoreLayoutEngine(maxSystemWidth = contentWidth).layout(score, track)
        } else {
            null
        }

        val grandStaff = includeStandardNotation && scoreLayout?.grandStaff == true
        val marks = track?.let { dynamicMarks(it) }.orEmpty()
        val lyrics = track?.let { t -> t.lyrics.take(LYRIC_LINES).map { lyricSyllablesByBeat(t, it) } }.orEmpty()
        val systems = scoreLayout?.systems.orEmpty()
        val firstPageStartY = infoBaseline(artist) + 12f
        val nextPageStartY = 52f
        val maxContentY = pageSize.heightPt / PAGE_SCALE - FOOTER_BOTTOM_PAD

        val pages = mutableListOf<ScorePagePlan>()
        if (scoreLayout == null || systems.isEmpty()) {
            pages.add(ScorePagePlan(emptyList()))
        } else {
            var currentSystems = mutableListOf<PlacedSystem>()
            var cursorY = firstPageStartY
            val tabHeight = (tabStringCount - 1) * TAB_LINE_SPACING
            val notationBlock = when {
                !includeStandardNotation -> 0f
                grandStaff -> 2 * NOTATION_HEIGHT + GRAND_STAFF_GAP + NOTATION_TO_TAB_GAP
                else -> NOTATION_HEIGHT + NOTATION_TO_TAB_GAP
            }

            for (sys in systems) {
                val (rise, drop) = notesReach(sys.bars, scoreLayout, includeStandardNotation, grandStaff)
                val rows = markRows(sys.bars)
                val aboveSpace = rows.height + rise
                val belowSpace = if (includeStandardNotation) BELOW_SPACE else BELOW_SPACE_TAB_ONLY
                val hasDynamics = sys.bars.any { bar -> bar.beats.any { (bar.barIndex to it.beatIndex) in marks } }
                val rowsBelow = (if (hasDynamics) DYNAMICS_ROW else 0f) + lyrics.size * LYRIC_ROW
                val sysHeight = aboveSpace + notationBlock + tabHeight + belowSpace + rowsBelow + drop

                if (currentSystems.isNotEmpty() && cursorY + sysHeight > maxContentY) {
                    pages.add(ScorePagePlan(currentSystems))
                    currentSystems = mutableListOf()
                    cursorY = nextPageStartY
                }

                val xScale = if (sys.width > contentWidth && sys.width > 0f) {
                    contentWidth / sys.width
                } else {
                    1f
                }

                currentSystems.add(
                    PlacedSystem(
                        systemIndex = sys.systemIndex,
                        yTop = cursorY,
                        aboveSpace = aboveSpace,
                        rows = rows,
                        rise = rise,
                        drop = drop,
                        height = sysHeight,
                        bars = sys.bars,
                        width = sys.width * xScale,
                        xScale = xScale,
                    ),
                )
                cursorY += sysHeight
            }
            if (currentSystems.isNotEmpty()) {
                pages.add(ScorePagePlan(currentSystems))
            }
        }

        return ScoreVectorDocument(
            pageSize = pageSize,
            title = title,
            artist = artist,
            trackInfoLine = trackInfoLine,
            score = score,
            track = track,
            scoreLayout = scoreLayout,
            tabStringCount = tabStringCount,
            showStandardNotation = includeStandardNotation,
            pages = pages,
            grandStaff = grandStaff,
            dynamicMarks = marks,
            lyrics = lyrics,
        )
    }

    /**
     * How far the notes of [bars] reach above the top line past what the marks there leave free, and below the bottom staff
     * line past what the tablature leaves free: they are drawn with the top line at 0, at a scale of 1, and their outermost
     * ink is taken.
     */
    private fun notesReach(bars: List<BarLayout>, layout: ScoreLayout, showStandard: Boolean, grandStaff: Boolean): Pair<Float, Float> {
        if (!showStandard) return (bars.maxOfOrNull { tabReach(it) } ?: MARKS_FREE) - MARKS_FREE to 0f
        var rise = 0f
        var drop = 0f
        val bassTop = NOTATION_HEIGHT + GRAND_STAFF_GAP
        val notationBottom = (if (grandStaff) bassTop else 0f) + NOTATION_HEIGHT
        for (bar in bars) {
            val ink = InkExtent()
            drawStandardNotationBar(ink, if (grandStaff) bar.onStaff(bass = false) else bar, 0f, 1f, 4f * NOTATION_STEP, grandStaff, layout)
            if (grandStaff) drawStandardNotationBar(ink, bar.onStaff(bass = true), 0f, 1f, bassTop + 4f * NOTATION_STEP, true, layout)
            rise = max(rise, -ink.top - MARKS_FREE)
            drop = max(drop, ink.bottom - notationBottom + tabReach(bar) + TAB_CLEAR - NOTATION_TO_TAB_GAP)
        }
        return rise to drop
    }

    /** How far fret numbers, hammer-ons, bends and right-hand fingers reach above the top tablature line. */
    private fun tabReach(bar: BarLayout): Float {
        val fingerRows = bar.voices().count { voice -> voice.beats.any { it.hasRightFinger() } }
        return bar.voices().flatMap { it.beats }.maxOfOrNull { bl ->
            val bends = bl.notes.mapNotNull { bendLabel(it.note) }.distinct().size
            when {
                bends > 0 -> BEND_TOP + 6f + (bends - 1) * BEND_LABEL_ROW
                bl.notes.any { it.note.string == 1 && it.note.effects.hammerOnPullOff } -> 13f
                bl.hasRightFinger() -> fingerRows * FINGER_ROW + 4.5f
                else -> 4f
            }
        } ?: 4f
    }

    private fun BeatLayout.hasRightFinger(): Boolean = notes.any { it.note.effects.rightFinger != null }

    /** Stacks the rows of marks above the staff that [bars] have. */
    private fun markRows(bars: List<BarLayout>): MarkRows {
        // Over the bar numbers, palm mutes and vibrato.
        var y = 15f
        fun row(height: Float, shown: (BarLayout) -> Boolean): Float = y.also { if (bars.any(shown)) y += height }
        return MarkRows(
            text = row(10f) { bar -> bar.beats.any { !it.beat.chordName.isNullOrBlank() || !it.beat.text.isNullOrBlank() } },
            tempo = row(10f) { bar -> bar.beats.any { it.beat.automation?.tempoBpm != null } },
            ending = row(14f) { it.masterBar.alternateEndingMask != 0 },
            marker = row(11f) { it.masterBar.marker != null },
            directions = row(13f) { it.masterBar.directions.isNotEmpty() },
            height = y + 6f,
        )
    }

    fun renderPage(
        pointCanvas: ScoreCanvas,
        doc: ScoreVectorDocument,
        page: ScorePagePlan,
        pageIndex: Int,
        pageCount: Int,
    ) {
        val canvas = ScaledCanvas(pointCanvas)
        val pageWidth = doc.pageSize.widthPt / PAGE_SCALE
        val pageHeight = doc.pageSize.heightPt / PAGE_SCALE
        val rightEdge = pageWidth - MARGIN_X

        if (pageIndex == 0) {
            val centre = pageWidth / 2f
            canvas.drawText(centre, TITLE_BASELINE, doc.title, fitted(doc.title, 24f, true, rightEdge - MARGIN_X), bold = true, color = COLOR_TEXT, anchor = TextAnchor.CENTER)
            if (doc.artist.isNotEmpty()) {
                canvas.drawText(centre, ARTIST_BASELINE, doc.artist, fitted(doc.artist, 13f, false, rightEdge - MARGIN_X), color = COLOR_MUTED, anchor = TextAnchor.CENTER)
            }
            val infoY = infoBaseline(doc.artist)
            canvas.drawText(MARGIN_X, infoY, doc.trackInfoLine, fitted(doc.trackInfoLine, 11f, false, rightEdge - MARGIN_X), color = COLOR_MUTED)
        } else {
            val runningTitle = if (doc.artist.isNotEmpty()) "${doc.title} - ${doc.artist}" else doc.title
            canvas.drawText(MARGIN_X, 36f, runningTitle, fitted(runningTitle, 10f, false, rightEdge - MARGIN_X), color = COLOR_MUTED)
        }

        val scoreLayout = doc.scoreLayout
        if (scoreLayout == null || page.systems.isEmpty()) {
            if (pageIndex == 0) {
                canvas.drawText(
                    x = MARGIN_X,
                    baselineY = 160f,
                    text = "No bars to display.",
                    fontSize = 13f,
                    color = COLOR_MUTED,
                )
            }
        } else {
            val tabHeight = (doc.tabStringCount - 1) * TAB_LINE_SPACING
            for (sys in page.systems) {
                val staffTop = sys.yTop + sys.aboveSpace
                val marksTop = staffTop - sys.rise
                val notationTop = staffTop
                val notationMid = notationTop + 4f * NOTATION_STEP
                val bassTop = if (doc.grandStaff) notationTop + NOTATION_HEIGHT + GRAND_STAFF_GAP else null
                val notationBottom = (bassTop ?: notationTop) + NOTATION_HEIGHT
                val tabTop = if (doc.showStandardNotation) notationBottom + NOTATION_TO_TAB_GAP + sys.drop else staffTop
                val tabBottom = tabTop + tabHeight

                renderSystem(
                    canvas = canvas,
                    doc = doc,
                    scoreLayout = scoreLayout,
                    sys = sys,
                    staffTop = staffTop,
                    marksTop = marksTop,
                    notationTop = notationTop,
                    notationMid = notationMid,
                    bassTop = bassTop,
                    tabTop = tabTop,
                    tabBottom = tabBottom,
                )
            }
        }

        // Footer
        canvas.drawText(
            x = pageWidth / 2f,
            baselineY = pageHeight - 25f,
            text = "Page ${pageIndex + 1} / $pageCount",
            fontSize = 11f,
            color = COLOR_MUTED,
            anchor = TextAnchor.CENTER,
        )
    }

    private fun renderSystem(
        canvas: ScoreCanvas,
        doc: ScoreVectorDocument,
        scoreLayout: ScoreLayout,
        sys: PlacedSystem,
        staffTop: Float,
        marksTop: Float,
        notationTop: Float,
        notationMid: Float,
        bassTop: Float?,
        tabTop: Float,
        tabBottom: Float,
    ) {
        val sysEndX = MARGIN_X + sys.width
        val showStd = doc.showStandardNotation

        if (showStd) {
            for (top in listOfNotNull(notationTop, bassTop)) {
                for (line in 0 until 5) {
                    val y = top + line * (NOTATION_STEP * 2f)
                    canvas.drawLine(MARGIN_X, y, sysEndX, y, COLOR_LINE, STAFF_LINE)
                }
            }
            if (bassTop != null) drawBrace(canvas, MARGIN_X - 5.5f, notationTop, bassTop + NOTATION_HEIGHT)
        }

        for (s in 0 until doc.tabStringCount) {
            val y = tabTop + s * TAB_LINE_SPACING
            canvas.drawLine(MARGIN_X, y, sysEndX, y, COLOR_LINE, STAFF_LINE)
        }

        // Left closing barline connecting staves
        canvas.drawRect(MARGIN_X - SYSTEM_LINE / 2f, staffTop, SYSTEM_LINE, tabBottom - staffTop, fillColor = COLOR_BARLINE)

        drawSystemClefAndTabLabel(
            canvas = canvas,
            scoreLayout = scoreLayout,
            firstBar = sys.bars.firstOrNull(),
            showStandardNotation = showStd,
            xScale = sys.xScale,
            notationMid = notationMid,
            bassMid = bassTop?.let { it + 4f * NOTATION_STEP },
            tabTop = tabTop,
            tabBottom = tabBottom,
        )

        val hasDynamics = sys.bars.any { bar -> bar.beats.any { (bar.barIndex to it.beatIndex) in doc.dynamicMarks } }
        val belowY = tabBottom + (if (showStd) BELOW_SPACE else BELOW_SPACE_TAB_ONLY)
        val allMasterBars = doc.score.masterBars
        for ((idxInSys, bar) in sys.bars.withIndex()) {
            val barX = MARGIN_X + bar.x * sys.xScale
            val barW = bar.width * sys.xScale
            val barEndX = barX + barW
            val prevMasterBar = if (bar.barIndex > 0) allMasterBars.getOrNull(bar.barIndex - 1) else null

            drawBarHeader(
                canvas = canvas,
                bar = bar,
                prevMasterBar = prevMasterBar,
                isFirstInSystem = idxInSys == 0,
                showStandardNotation = showStd,
                isPercussion = scoreLayout.isPercussion,
                useBassClef = scoreLayout.useBassClef,
                xScale = sys.xScale,
                barX = barX,
                barEndX = barEndX,
                staffTop = marksTop,
                rows = sys.rows,
                notationTop = notationTop,
                notationMid = notationMid,
                bassTop = bassTop,
                tabTop = tabTop,
                tabBottom = tabBottom,
            )

            drawBarlines(
                canvas = canvas,
                masterBar = bar.masterBar,
                isFirstInSystem = idxInSys == 0,
                showsTimeSignature = bar.masterBar.showsTimeSignatureAfter(prevMasterBar),
                showStandardNotation = showStd,
                stringCount = doc.tabStringCount,
                xScale = sys.xScale,
                barX = barX,
                barEndX = barEndX,
                marksTop = marksTop,
                notationMid = notationMid,
                bassMid = bassTop?.let { it + 4f * NOTATION_STEP },
                tabTop = tabTop,
                tabBottom = tabBottom,
            )

            if (showStd) {
                if (bassTop == null) {
                    drawStandardNotationBar(canvas, bar, barX, sys.xScale, notationMid, grandStaff = false, layout = scoreLayout)
                } else {
                    drawStandardNotationBar(canvas, bar.onStaff(bass = false), barX, sys.xScale, notationMid, grandStaff = true, layout = scoreLayout)
                    drawStandardNotationBar(canvas, bar.onStaff(bass = true), barX, sys.xScale, bassTop + 4f * NOTATION_STEP, grandStaff = true, layout = scoreLayout)
                }
            }

            drawTabBar(
                canvas = canvas,
                bar = bar,
                systemBars = sys.bars,
                idxInSys = idxInSys,
                xScale = sys.xScale,
                stringCount = doc.tabStringCount,
                showStandardNotation = showStd,
                rows = sys.rows,
                staffTop = marksTop,
                tabTop = tabTop,
                tabBottom = tabBottom,
            )

            for (bl in bar.beats) {
                val mark = doc.dynamicMarks[bar.barIndex to bl.beatIndex] ?: continue
                val x = barX + bl.xInBar * sys.xScale + 4.5f * sys.xScale
                canvas.drawText(x, belowY, mark, 8f, bold = true, color = COLOR_TEXT, anchor = TextAnchor.CENTER)
            }
            drawLyricsBar(canvas, doc, bar, barX, sys.xScale, if (hasDynamics) tabBottom + DYNAMICS_ROW else tabBottom)
        }
    }

    /** The syllables of [bar] under [bottom], the end of its tablature and dynamic marks; one that would run into the next is shrunk, then cut. */
    private fun drawLyricsBar(canvas: ScoreCanvas, doc: ScoreVectorDocument, bar: BarLayout, barX: Float, xScale: Float, bottom: Float) {
        val belowSpace = if (doc.showStandardNotation) BELOW_SPACE else BELOW_SPACE_TAB_ONLY
        for ((row, line) in doc.lyrics.withIndex()) {
            val y = bottom + belowSpace + row * LYRIC_ROW
            val sung = bar.beats.mapNotNull { bl -> line[bar.barIndex to bl.beatIndex]?.let { barX + bl.xInBar * xScale to it } }
            val barEnd = barX + bar.width * xScale
            for ((i, beat) in sung.withIndex()) {
                val (x, syllable) = beat
                val room = max((sung.getOrNull(i + 1)?.first ?: barEnd) - x - 1f, 4f)
                var text = syllable.takeWhole(LYRIC_MAX_CHARS)
                val width = estimateTextWidth(text, LYRIC_FONT)
                val size = if (width > room) max(LYRIC_FONT * room / width, LYRIC_MIN_FONT) else LYRIC_FONT
                while (text.length > 1 && estimateTextWidth(text, size) > room) {
                    val shorter = text.takeWhole(text.length - 1)
                    if (shorter.isEmpty()) break
                    text = shorter
                }
                canvas.drawText(x, y, text, size, color = COLOR_TEXT)
            }
        }
    }

    /** The first [count] characters, without half of a surrogate pair at the end. */
    private fun String.takeWhole(count: Int): String = take(count).let { if (length > count && it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }

    private fun drawSystemClefAndTabLabel(
        canvas: ScoreCanvas,
        scoreLayout: ScoreLayout,
        firstBar: BarLayout?,
        showStandardNotation: Boolean,
        xScale: Float,
        notationMid: Float,
        bassMid: Float?,
        tabTop: Float,
        tabBottom: Float,
    ) {
        if (showStandardNotation) {
            val clefX = MARGIN_X + 3.8f * xScale
            if (scoreLayout.isPercussion) {
                drawPercussionClef(canvas, clefX, notationMid)
            } else if (scoreLayout.useBassClef) {
                drawBassClef(canvas, clefX, notationMid)
            } else {
                drawTrebleClef(canvas, clefX, notationMid)
            }
            if (scoreLayout.octaveClef) drawOctaveSign(canvas, clefX, notationMid, scoreLayout.useBassClef)
            if (bassMid != null) drawBassClef(canvas, clefX, bassMid)

            if (firstBar != null && firstBar.masterBar.keySignature != 0 && !scoreLayout.isPercussion) {
                for ((mid, bass) in listOfNotNull(notationMid to scoreLayout.useBassClef, bassMid?.let { it to true })) {
                    drawKeySignature(
                        canvas = canvas,
                        keySignature = firstBar.masterBar.keySignature,
                        useBassClef = bass,
                        startX = MARGIN_X + 25f * xScale,
                        notationMid = mid,
                        stepX = 7f * xScale,
                    )
                }
            }
        }

        val tabMidY = (tabTop + tabBottom) / 2f
        val pitch = max((tabBottom - tabTop) * 0.26f, 6f)
        for ((i, letter) in listOf("T", "A", "B").withIndex()) {
            canvas.drawText(
                x = MARGIN_X + 11f * xScale,
                baselineY = tabMidY + (i - 1) * pitch + pitch * 0.38f,
                text = letter,
                fontSize = pitch * 1.05f,
                bold = true,
                color = COLOR_MUTED,
                anchor = TextAnchor.CENTER,
            )
        }
    }

    /** Draws [strokes] with the origin at ([x], [y]): each a width, then start, two control points and end, in staff spaces, y up. */
    private fun drawStrokes(canvas: ScoreCanvas, strokes: List<FloatArray>, x: Float, y: Float) {
        for (c in strokes) {
            canvas.drawCubicCurve(
                x0 = x + c[1] * STAFF_SPACE, y0 = y - c[2] * STAFF_SPACE,
                c1x = x + c[3] * STAFF_SPACE, c1y = y - c[4] * STAFF_SPACE,
                c2x = x + c[5] * STAFF_SPACE, c2y = y - c[6] * STAFF_SPACE,
                x1 = x + c[7] * STAFF_SPACE, y1 = y - c[8] * STAFF_SPACE,
                color = COLOR_TEXT,
                strokeWidth = c[0],
            )
        }
    }

    /** [x] is the left edge, as for the other clefs. */
    private fun drawTrebleClef(canvas: ScoreCanvas, x: Float, notationMid: Float) {
        val gLineY = notationMid + STAFF_SPACE
        drawStrokes(canvas, TREBLE_CLEF, x, gLineY)
        canvas.drawCircle(x + 5.6f, gLineY + 13.2f, 2f, fillColor = COLOR_TEXT)
    }

    /** The small 8 under a clef whose notes sound an octave lower than written. */
    private fun drawOctaveSign(canvas: ScoreCanvas, x: Float, notationMid: Float, bassClef: Boolean) {
        val baselineY = notationMid + (if (bassClef) OCTAVE_SIGN_BASS_STEPS else OCTAVE_SIGN_TREBLE_STEPS) * NOTATION_STEP
        canvas.drawText(x + 9f, baselineY, "8", OCTAVE_SIGN_FONT, bold = true, color = COLOR_TEXT, anchor = TextAnchor.CENTER)
    }

    private fun drawBassClef(canvas: ScoreCanvas, x: Float, notationMid: Float) {
        val fLineY = notationMid - STAFF_SPACE
        drawStrokes(canvas, BASS_CLEF, x, fLineY)
        canvas.drawCircle(x + 2.9f, fLineY, 2.3f, fillColor = COLOR_TEXT)
        canvas.drawCircle(x + 16.2f, fLineY - NOTATION_STEP, 1.3f, fillColor = COLOR_TEXT)
        canvas.drawCircle(x + 16.2f, fLineY + NOTATION_STEP, 1.3f, fillColor = COLOR_TEXT)
    }

    private fun drawPercussionClef(canvas: ScoreCanvas, x: Float, notationMid: Float) {
        for (barX in listOf(x + 5f, x + 10.5f)) {
            canvas.drawRect(barX, notationMid - STAFF_SPACE, 3f, 2f * STAFF_SPACE, fillColor = COLOR_TEXT)
        }
    }

    /** A sharp (1), flat (-1) or natural (2) centred on [x], its note's line or space at [y]. */
    private fun drawAccidental(canvas: ScoreCanvas, accidental: Int, x: Float, y: Float, color: Int) {
        when (accidental) {
            1 -> {
                canvas.drawLine(x - 1.3f, y - 4.9f, x - 1.3f, y + 5.7f, color, 0.9f)
                canvas.drawLine(x + 1.3f, y - 5.7f, x + 1.3f, y + 4.9f, color, 0.9f)
                canvas.drawBeam(x - 3.3f, y - 1.1f, x + 3.3f, y - 2.9f, color, 1.7f)
                canvas.drawBeam(x - 3.3f, y + 2.9f, x + 3.3f, y + 1.1f, color, 1.7f)
            }
            -1 -> {
                canvas.drawLine(x - 2.2f, y - 8f, x - 2.2f, y + 3.2f, color, 0.9f)
                canvas.drawCubicCurve(x - 2.2f, y - 1.2f, x + 0.6f, y - 4.4f, x + 5f, y - 1.6f, x - 2.2f, y + 3.2f, color, 1.3f)
            }
            2 -> {
                canvas.drawLine(x - 1.8f, y - 5.7f, x - 1.8f, y + 2.6f, color, 0.9f)
                canvas.drawLine(x + 1.8f, y - 2.6f, x + 1.8f, y + 5.7f, color, 0.9f)
                canvas.drawBeam(x - 1.8f, y - 1.6f, x + 1.8f, y - 2.6f, color, 1.6f)
                canvas.drawBeam(x - 1.8f, y + 2.6f, x + 1.8f, y + 1.6f, color, 1.6f)
            }
        }
    }

    private fun drawKeySignature(
        canvas: ScoreCanvas,
        keySignature: Int,
        useBassClef: Boolean,
        startX: Float,
        notationMid: Float,
        stepX: Float,
    ) {
        val isSharp = keySignature > 0
        val trebleSteps = if (isSharp) listOf(4, 1, 5, 2, -1, 3, 0) else listOf(0, 3, -1, 2, -2, 1, -3)
        val shift = if (useBassClef) -2 else 0
        for (i in 0 until abs(keySignature).coerceAtMost(7)) {
            val y = notationMid - (trebleSteps[i] + shift) * NOTATION_STEP
            drawAccidental(canvas, if (isSharp) 1 else -1, startX + i * stepX + 3.4f, y, COLOR_TEXT)
        }
    }

    private fun drawTimeSignature(
        canvas: ScoreCanvas,
        ts: TimeSignature,
        x: Float,
        notationTop: Float,
        notationMid: Float,
        tabTop: Float,
        tabBottom: Float,
        showStandardNotation: Boolean,
    ) {
        val numStr = ts.numerator.toString()
        val denStr = ts.denominator.toString()
        if (showStandardNotation) {
            canvas.drawText(x, notationTop + 12.3f, numStr, 16.4f, bold = true, color = COLOR_TEXT, anchor = TextAnchor.CENTER)
            canvas.drawText(x, notationMid + 12.3f, denStr, 16.4f, bold = true, color = COLOR_TEXT, anchor = TextAnchor.CENTER)
        } else {
            val tabMid = (tabTop + tabBottom) / 2f
            canvas.drawText(x, tabMid - 0.6f, numStr, 16.4f, bold = true, color = COLOR_TEXT, anchor = TextAnchor.CENTER)
            canvas.drawText(x, tabMid + 12.8f, denStr, 16.4f, bold = true, color = COLOR_TEXT, anchor = TextAnchor.CENTER)
        }
    }

    private fun drawBarHeader(
        canvas: ScoreCanvas,
        bar: BarLayout,
        prevMasterBar: MasterBar?,
        isFirstInSystem: Boolean,
        showStandardNotation: Boolean,
        isPercussion: Boolean,
        useBassClef: Boolean,
        xScale: Float,
        barX: Float,
        barEndX: Float,
        staffTop: Float,
        rows: MarkRows,
        notationTop: Float,
        notationMid: Float,
        bassTop: Float?,
        tabTop: Float,
        tabBottom: Float,
    ) {
        canvas.drawText(
            x = barX,
            baselineY = staffTop - 4f,
            text = "${bar.barIndex + 1}",
            fontSize = 8f,
            color = COLOR_MUTED,
            anchor = TextAnchor.CENTER,
        )

        val marker = bar.masterBar.marker?.title
        if (!marker.isNullOrBlank()) {
            canvas.drawText(
                x = barX + 18f,
                baselineY = staffTop - rows.marker,
                text = marker.take(28),
                fontSize = 8f,
                bold = true,
                color = COLOR_ACCENT,
            )
        }

        if (bar.masterBar.directions.isNotEmpty()) {
            var leftDirX = barX + 2f
            var rightDirX = barEndX - 2f
            val dirBaselineY = staffTop - rows.directions - 3f
            for (dir in bar.masterBar.directions) {
                val dirText = when {
                    dir.symbol.isNotBlank() && dir.label.isNotBlank() && dir.symbol != dir.label -> "${dir.symbol} ${dir.label}"
                    dir.label.isNotBlank() -> dir.label
                    else -> dir.symbol
                }.trim()
                if (dirText.isEmpty()) continue
                val fontSize = 7.2f
                val textW = estimateTextWidth(dirText, fontSize, bold = true)
                val boxW = textW + 5f
                val boxH = 9.5f
                val isRightAligned = dir.label.contains("Fine", ignoreCase = true) ||
                    dir.label.startsWith("D.", ignoreCase = true) ||
                    dir.label.startsWith("To ", ignoreCase = true)
                val bx = if (isRightAligned) {
                    (rightDirX - boxW).also { rightDirX = it - 3f }
                } else {
                    leftDirX.also { leftDirX += boxW + 3f }
                }
                canvas.drawRect(
                    x = bx,
                    y = dirBaselineY - 7.5f,
                    width = boxW,
                    height = boxH,
                    fillColor = 0xEFF6FF,
                    strokeColor = COLOR_ACCENT,
                    strokeWidth = 0.5f,
                )
                canvas.drawText(
                    x = bx + 2.5f,
                    baselineY = dirBaselineY,
                    text = dirText,
                    fontSize = fontSize,
                    bold = true,
                    color = COLOR_ACCENT,
                )
            }
        }

        if (bar.masterBar.alternateEndingMask != 0) {
            val endings = (1..30)
                .filter { (bar.masterBar.alternateEndingMask and (1 shl (it - 1))) != 0 }
                .joinToString(", ") { "$it." }
            if (endings.isNotEmpty()) {
                val bracketY = staffTop - rows.ending - 9f
                canvas.drawLine(barX, bracketY, barX, bracketY + 7f, COLOR_BARLINE, 0.9f)
                canvas.drawLine(barX, bracketY, max(barX + 10f, barEndX - 3f), bracketY, COLOR_BARLINE, 0.9f)
                canvas.drawText(barX + 3f, bracketY + 8f, endings, 7.5f, bold = true, color = COLOR_TEXT)
            }
        }

        val tsChanged = bar.masterBar.showsTimeSignatureAfter(prevMasterBar)
        val keyChanged = prevMasterBar != null && prevMasterBar.keySignature != bar.masterBar.keySignature
        // A drum staff has no key signature.
        val keyAccCount = if (showStandardNotation && isPercussion) 0 else abs(bar.masterBar.keySignature).coerceAtMost(7)

        // After the dots of a repeat.
        val signaturesX = if (bar.masterBar.isRepeatStart) 15f else 5f
        if (!isFirstInSystem && keyChanged && showStandardNotation && keyAccCount > 0) {
            for ((mid, bass) in listOfNotNull(notationMid to useBassClef, bassTop?.let { it + 4f * NOTATION_STEP to true })) {
                drawKeySignature(
                    canvas = canvas,
                    keySignature = bar.masterBar.keySignature,
                    useBassClef = bass,
                    startX = barX + signaturesX * xScale,
                    notationMid = mid,
                    stepX = 7f * xScale,
                )
            }
        }

        if (tsChanged) {
            val tsX = if (isFirstInSystem) {
                barX + (35f + keyAccCount * 7f) * xScale
            } else {
                barX + (signaturesX + 9f + (if (keyChanged) keyAccCount * 7f else 0f)) * xScale
            }
            drawTimeSignature(
                canvas = canvas,
                ts = bar.masterBar.timeSignature,
                x = tsX,
                notationTop = notationTop,
                notationMid = notationMid,
                tabTop = tabTop,
                tabBottom = tabBottom,
                showStandardNotation = showStandardNotation,
            )
            if (bassTop != null) {
                drawTimeSignature(
                    canvas = canvas,
                    ts = bar.masterBar.timeSignature,
                    x = tsX,
                    notationTop = bassTop,
                    notationMid = bassTop + 4f * NOTATION_STEP,
                    tabTop = tabTop,
                    tabBottom = tabBottom,
                    showStandardNotation = true,
                )
            }
        }
    }

    /** Piano brace: two mirrored S-curves meeting at a point on the left, spanning [top]..[bottom]. */
    private fun drawBrace(canvas: ScoreCanvas, x: Float, top: Float, bottom: Float) {
        val mid = (top + bottom) / 2f
        val w = 5f
        for ((from, to) in listOf(top to mid, bottom to mid)) {
            canvas.drawCubicCurve(
                x0 = x + w, y0 = from,
                c1x = x - w * 0.2f, c1y = from + (to - from) * 0.25f,
                c2x = x + w, c2y = from + (to - from) * 0.55f,
                x1 = x - w, y1 = to,
                color = COLOR_TEXT,
                strokeWidth = 1.6f,
            )
        }
    }

    private fun drawBarlines(
        canvas: ScoreCanvas,
        masterBar: MasterBar,
        isFirstInSystem: Boolean,
        showsTimeSignature: Boolean,
        showStandardNotation: Boolean,
        stringCount: Int,
        xScale: Float,
        barX: Float,
        barEndX: Float,
        marksTop: Float,
        notationMid: Float,
        bassMid: Float?,
        tabTop: Float,
        tabBottom: Float,
    ) {
        val notationMids = if (showStandardNotation) listOfNotNull(notationMid, bassMid) else emptyList()
        // Each staff has its own piece of the line.
        val staves = notationMids.map { it - 4f * NOTATION_STEP to it + 4f * NOTATION_STEP } + (tabTop to tabBottom)

        fun barline(x: Float, width: Float) {
            for ((top, bottom) in staves) {
                canvas.drawRect(x - width / 2f, top, width, bottom - top, fillColor = if (width > BARLINE) COLOR_TEXT else COLOR_BARLINE)
            }
        }

        // [toBar] is 1 when the repeated bar is right of the line, -1 when it is left of it.
        fun repeat(x: Float, toBar: Float) {
            barline(x + toBar * THICK_BARLINE_INSET, THICK_BARLINE)
            barline(x + toBar * THIN_BARLINE_INSET, BARLINE)
            val dotX = x + toBar * 9.2f
            for (mid in notationMids) {
                canvas.drawCircle(dotX, mid - NOTATION_STEP, 1.3f, fillColor = COLOR_TEXT)
                canvas.drawCircle(dotX, mid + NOTATION_STEP, 1.3f, fillColor = COLOR_TEXT)
            }
            // In gaps between lines: beside the middle one, or beside the middle line.
            val tabMid = (tabTop + tabBottom) / 2f
            val aside = if (stringCount % 2 == 0) TAB_LINE_SPACING else TAB_LINE_SPACING / 2f
            canvas.drawCircle(dotX, tabMid - aside, 1.3f, fillColor = COLOR_TEXT)
            canvas.drawCircle(dotX, tabMid + aside, 1.3f, fillColor = COLOR_TEXT)
        }

        if (masterBar.isRepeatStart) {
            // At the start of a system it stands after the clef and the signatures.
            val header = 30f + abs(masterBar.keySignature).coerceAtMost(7) * 8f + (if (showsTimeSignature) 26f else 0f)
            repeat(if (isFirstInSystem) barX + header * xScale else barX, 1f)
        }

        if (masterBar.repeatCount > 0) {
            repeat(barEndX, -1f)
            if (masterBar.repeatCount > 1) {
                canvas.drawText(
                    x = barEndX - 8f,
                    baselineY = marksTop - 4f,
                    text = "x${masterBar.repeatCount}",
                    fontSize = 7.5f,
                    bold = true,
                    color = COLOR_ACCENT,
                    anchor = TextAnchor.RIGHT,
                )
            }
        } else when (masterBar.endBarline) {
            BarlineStyle.DOUBLE -> {
                barline(barEndX - 3.2f, BARLINE)
                barline(barEndX, BARLINE)
            }
            BarlineStyle.FINAL -> {
                barline(barEndX - THIN_BARLINE_INSET, BARLINE)
                barline(barEndX - THICK_BARLINE_INSET, THICK_BARLINE)
            }
            BarlineStyle.DASHED -> for ((top, bottom) in staves) {
                var dashY = top
                while (dashY < bottom) {
                    canvas.drawRect(barEndX - BARLINE / 2f, dashY, BARLINE, min(3f, bottom - dashY), fillColor = COLOR_BARLINE)
                    dashY += 6f
                }
            }
            BarlineStyle.INVISIBLE -> Unit
            BarlineStyle.NORMAL -> barline(barEndX, BARLINE)
        }
    }

    private fun drawStandardNotationBar(
        canvas: ScoreCanvas,
        bar: BarLayout,
        barOriginX: Float,
        xScale: Float,
        notationMid: Float,
        grandStaff: Boolean,
        layout: ScoreLayout,
    ) {
        val voices = bar.voices().filter { it.voiceIndex == 0 || it.plays() }
        val shared = voices.size > 1
        val fixedStems = shared && (!grandStaff || voices.count { it.plays() } > 1)
        for (voice in voices) {
            val upper = voice.voiceIndex % 2 == 0
            val lowerVoices = voices.filter { it.voiceIndex < voice.voiceIndex }.flatMap { it.beats }.filter { it.plays() }
            val drawn = StaffVoice(
                beats = voice.beats,
                beamGroups = voice.beamGroups,
                tupletSpans = voice.tupletSpans,
                stemUp = if (fixedStems) upper else null,
                restMids = voice.beats.map { bl -> if (shared) notationMid - restStep(voice, bl, voices) * NOTATION_STEP else notationMid },
                centers = voice.beats.map { barOriginX + it.xInBar * xScale + 4.5f * xScale },
                shifts = voice.beats.map { bl ->
                    if (bl.plays() && lowerVoices.any { startTogether(it, bl, xScale) && headsClash(it, bl) }) VOICE_SHIFT else 0f
                },
                accidentalColumns = voice.beats.map { bl -> accidentalColumns(lowerVoices.filter { startTogether(it, bl, xScale) } + bl) },
            )
            drawStaffVoice(canvas, drawn, notationMid, bar.masterBar.keySignature < 0, layout)
        }
    }

    private fun BeatLayout.sortedNotes(): List<NoteLayout> = notes.sortedBy { it.step }

    private val NoteLayout.drawnStep: Int get() = step.coerceIn(-22, 22)

    /**
     * The columns, from the heads to the left, of the accidentals of the last of [beats], which start together, from its lowest
     * note up: for each the first one with room beside the accidentals placed before it.
     */
    private fun accidentalColumns(beats: List<BeatLayout>): List<Int> {
        val columns = mutableListOf<MutableList<Int>>()
        return beats.map { bl ->
            bl.sortedNotes().map { nl ->
                if (nl.stavePitch.accidental == 0) return@map 0
                val free = columns.indexOfFirst { taken -> taken.none { abs(it - nl.drawnStep) in 1 until ACCIDENTAL_STEPS } }
                val column = if (free >= 0) free else columns.size
                if (free < 0) columns.add(mutableListOf())
                columns[column].add(nl.drawnStep)
                column
            }
        }.last()
    }

    /**
     * The staff step a rest of a shared bar is centred on: its ink 2 steps clear of the heads other voices sound while it
     * lasts, above them for voices 1 and 3 and below for 2 and 4, at least 4 steps from the middle line, on a line (even step).
     */
    private fun restStep(voice: VoiceLayout, rest: BeatLayout, voices: List<VoiceLayout>): Int {
        val from = voice.beats.starts()[rest.beatIndex]
        val to = from + rest.ticks
        val steps = voices.filter { it !== voice }.flatMap { other ->
            val starts = other.beats.starts()
            other.beats.filter { it.plays() && starts[it.beatIndex] < to && starts[it.beatIndex] + it.ticks > from }
        }.flatMap { it.notes }.map { it.step }
        val upper = voice.voiceIndex % 2 == 0
        val clear = 2 + restHalfHeight(rest.beat.duration)
        val step = if (upper) maxOf(4, steps.maxOfOrNull { it + clear } ?: 4) else minOf(-4, steps.minOfOrNull { it - clear } ?: -4)
        return if (step % 2 == 0) step else step + (if (upper) 1 else -1)
    }

    /** How far a rest reaches from its centre, in staff steps. */
    private fun restHalfHeight(duration: Duration): Int = when (duration) {
        Duration.WHOLE, Duration.HALF -> 1
        Duration.EIGHTH -> 2
        Duration.QUARTER, Duration.SIXTEENTH -> 3
        Duration.THIRTY_SECOND -> 4
        Duration.SIXTY_FOURTH -> 5
    }

    /** Whether heads of the two beats touch: a step apart, or on the same step and not alike. */
    private fun headsClash(a: BeatLayout, b: BeatLayout): Boolean = a.notes.any { na ->
        b.notes.any { nb ->
            when (abs(na.step - nb.step)) {
                0 -> a.isHollow != b.isHollow || a.beat.dotCount != b.beat.dotCount || na.note.isDead != nb.note.isDead || na.drumHead != nb.drumHead
                1 -> true
                else -> false
            }
        }
    }

    private val NoteLayout.drumHead: PercussionNoteHead? get() = if (isPercussion) PercussionMap.pieceForMidi(midiPitch).noteHead else null

    private fun drawStaffVoice(canvas: ScoreCanvas, voice: StaffVoice, notationMid: Float, preferFlats: Boolean, layout: ScoreLayout) {
        val beamedBeatIndices = HashSet<Int>()
        for (group in voice.beamGroups) {
            // a group drawn with <2 notated beats (grand staff split) keeps plain stems/flags
            if (beamedBeats(voice, group).size >= 2) beamedBeatIndices.addAll(group.startBeatIndex..group.endBeatIndex)
        }

        for (bl in voice.beats) {
            val beat = bl.beat
            val cx = voice.headX(bl)

            if (beat.isRest) {
                val restMid = voice.restMids[bl.beatIndex]
                drawStandardRest(canvas, beat.duration, cx, restMid)
                for (dotIdx in 0 until beat.dotCount) {
                    canvas.drawCircle(cx + 6.5f + dotIdx * 3f, restMid - NOTATION_STEP, 1.1f, fillColor = COLOR_TEXT)
                }
                val half = restHalfHeight(beat.duration) * NOTATION_STEP
                voice.reach[bl.beatIndex] = restMid - half to restMid + half
                continue
            }
            if (beat.isEmpty || bl.notes.isEmpty()) continue

            drawStaffHeads(canvas, voice, bl, notationMid, preferFlats, layout)
            if (bl.beatIndex !in beamedBeatIndices && beat.duration != Duration.WHOLE) {
                val (yMin, yMax) = headRange(bl, notationMid)
                val stemUp = voice.stemUp(listOf(bl))
                val flags = ScoreLayoutEngine.beamCountForDuration(beat.duration)
                val stemX = if (stemUp) cx + STEM_X else cx - STEM_X
                val stemLen = STEM_LENGTH + max(0, flags - 2) * BEAM_STEP
                val tipY = if (stemUp) min(yMin - stemLen, notationMid) else max(yMax + stemLen, notationMid)
                canvas.drawLine(stemX, if (stemUp) yMax else yMin, stemX, tipY, COLOR_TEXT, STEM_WIDTH)
                voice.extendReach(bl, tipY)

                val dir = if (stemUp) 1f else -1f
                for (i in 0 until flags) {
                    val fy = tipY + i * BEAM_STEP * dir
                    // Two strokes that meet at the end: wide at the stem, thin at the tip.
                    for (from in listOf(0f, 2f)) {
                        canvas.drawCubicCurve(
                            x0 = stemX, y0 = fy + from * dir,
                            c1x = stemX + 0.6f, c1y = fy + (from + 4.5f) * dir,
                            c2x = stemX + 7f, c2y = fy + 6f * dir,
                            x1 = stemX + 4.4f, y1 = fy + 13f * dir,
                            color = COLOR_TEXT,
                            strokeWidth = 1.1f,
                        )
                    }
                }
            }
        }

        for (group in voice.beamGroups) {
            drawNotationBeamGroup(canvas, voice, group, notationMid)
        }
        drawStaffTuplets(canvas, voice)
    }

    /** The y of the highest and of the lowest head. */
    private fun headRange(bl: BeatLayout, notationMid: Float): Pair<Float, Float> =
        notationMid - bl.notes.maxOf { it.drawnStep } * NOTATION_STEP to notationMid - bl.notes.minOf { it.drawnStep } * NOTATION_STEP

    /** Ledger lines, accidentals, heads, dots and grace notes of a beat. */
    private fun drawStaffHeads(canvas: ScoreCanvas, voice: StaffVoice, bl: BeatLayout, notationMid: Float, preferFlats: Boolean, layout: ScoreLayout) {
        val duration = bl.beat.duration
        val cx = voice.headX(bl)
        val notes = bl.sortedNotes()
        val headHalf = if (duration == Duration.WHOLE) WHOLE_HEAD_HALF else HEAD_HALF
        // Of two heads a step apart the upper one stands aside.
        val nudges = BooleanArray(notes.size)
        for (i in 1 until notes.size) {
            nudges[i] = !nudges[i - 1] && notes[i].drawnStep - notes[i - 1].drawnStep == 1
        }
        val rightEdge = cx + headHalf + (if (nudges.any { it }) HEAD_NUDGE else 0f)

        for (step in (6..notes.last().drawnStep step 2) + (-6 downTo notes.first().drawnStep step 2)) {
            val ly = notationMid - step * NOTATION_STEP
            canvas.drawLine(cx - headHalf - LEDGER_OVERHANG, ly, rightEdge + LEDGER_OVERHANG, ly, COLOR_BARLINE, LEDGER_LINE)
        }

        // Grace notes stand left of every accidental of the beat.
        val lastColumn = notes.indices.filter { notes[it].stavePitch.accidental != 0 }.maxOfOrNull { voice.accidentalColumns[bl.beatIndex][it] }
        val graceX = voice.centers[bl.beatIndex] - headHalf - (if (lastColumn == null) 4.5f else 11.6f + lastColumn * ACCIDENTAL_COLUMN)

        for ((i, nl) in notes.withIndex()) {
            val step = nl.drawnStep
            val nx = if (nudges[i]) cx + HEAD_NUDGE else cx
            val ny = notationMid - step * NOTATION_STEP
            val noteColor = if (nl.note.isGhost) COLOR_MUTED else COLOR_TEXT

            val accidentalX = voice.centers[bl.beatIndex] - headHalf - 4.6f - voice.accidentalColumns[bl.beatIndex][i] * ACCIDENTAL_COLUMN
            drawAccidental(canvas, nl.stavePitch.accidental, accidentalX, ny, noteColor)

            val grace = nl.note.effects.graceNote
            if (grace != null && !nl.isPercussion) {
                val midi = nl.midiPitch - nl.note.fret + grace.fret + (if (layout.octaveClef) 12 else 0)
                val graceStep = ScoreLayoutEngine.midiToStavePitch(midi, layout.useBassClef || nl.onBassStaff, preferFlats).staffStep.coerceIn(-22, 22)
                drawGraceHead(canvas, graceX, notationMid - graceStep * NOTATION_STEP, nx, ny)
            }

            if (nl.note.isDead) {
                val r = 3.2f
                canvas.drawLine(nx - r, ny - r, nx + r, ny + r, noteColor, 1.1f)
                canvas.drawLine(nx - r, ny + r, nx + r, ny - r, noteColor, 1.1f)
            } else {
                drawNoteHead(canvas, nl.drumHead ?: PercussionNoteHead.NORMAL, nx, ny, duration, noteColor)
            }

            for (dotIdx in 0 until bl.beat.dotCount) {
                val dotY = if (step % 2 == 0) ny - NOTATION_STEP * 0.7f else ny
                canvas.drawCircle(rightEdge + 2.5f + dotIdx * 3f, dotY, 1.1f, fillColor = noteColor)
            }
        }
        val (yMin, yMax) = headRange(bl, notationMid)
        voice.reach[bl.beatIndex] = yMin - NOTATION_STEP to yMax + NOTATION_STEP
    }

    /** A notehead centred on ([cx], [cy]), in any of the shapes of a drum staff. */
    private fun drawNoteHead(canvas: ScoreCanvas, head: PercussionNoteHead, cx: Float, cy: Float, duration: Duration, color: Int) {
        val hollow = duration == Duration.WHOLE || duration == Duration.HALF
        fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float) = canvas.drawLine(cx + x1, cy + y1, cx + x2, cy + y2, color, width)
        fun cross(r: Float) {
            line(-r, -r, r, r, 1.2f)
            line(-r, r, r, -r, 1.2f)
        }

        // Outline through [points]; filled, also rows from the left to the right edge, [half] wide either side.
        fun polygon(points: List<Pair<Float, Float>>, ry: Float, half: (Float) -> Float) {
            for ((i, a) in points.withIndex()) {
                val b = points[(i + 1) % points.size]
                line(a.first, a.second, b.first, b.second, 0.9f)
            }
            if (hollow) return
            for (i in -2..2) {
                val y = i * ry / 3f
                line(-half(y), y, half(y), y, 1.3f)
            }
        }
        when (head) {
            PercussionNoteHead.NORMAL -> when (duration) {
                Duration.WHOLE -> canvas.drawTiltedOval(cx, cy, 4.7f, 2.4f, 0f, COLOR_BG, color, 1.4f)
                Duration.HALF -> canvas.drawTiltedOval(cx, cy, HEAD_RX - 0.6f, HEAD_RY - 0.6f, HEAD_ANGLE, COLOR_BG, color, 1.2f)
                else -> canvas.drawTiltedOval(cx, cy, HEAD_RX, HEAD_RY, HEAD_ANGLE, color)
            }
            PercussionNoteHead.CROSS -> cross(3.1f)
            PercussionNoteHead.CIRCLE_CROSS -> {
                cross(2.4f)
                canvas.drawCircle(cx, cy, 4.1f, fillColor = null, strokeColor = color, strokeWidth = 0.9f)
            }
            PercussionNoteHead.DIAMOND -> {
                val rx = 4.1f
                val ry = 3.2f
                polygon(listOf(0f to -ry, rx to 0f, 0f to ry, -rx to 0f), ry) { y -> rx * (1f - abs(y) / ry) }
            }
            PercussionNoteHead.TRIANGLE -> {
                val rx = 4.1f
                val ry = 3f
                polygon(listOf(0f to -ry, rx to ry, -rx to ry), ry) { y -> rx * (y + ry) / (2f * ry) }
            }
        }
    }

    /** A small notehead with a stem, flag and slur to the main note at ([nx], [ny]). */
    private fun drawGraceHead(canvas: ScoreCanvas, gx: Float, gy: Float, nx: Float, ny: Float) {
        canvas.drawTiltedOval(gx, gy, 2.6f, 1.8f, HEAD_ANGLE, COLOR_ACCENT)
        canvas.drawLine(gx + 2.3f, gy, gx + 2.3f, gy - 12f, COLOR_ACCENT, 0.7f)
        canvas.drawLine(gx, gy - 5.5f, gx + 5f, gy - 10f, COLOR_ACCENT, 0.7f)
        canvas.drawQuadCurve(gx, gy + 3f, (gx + nx) / 2f, max(gy, ny) + 7f, nx - 2f, ny + 4f, COLOR_ACCENT, 0.65f)
    }

    /** The number and bracket of each tuplet, on the side its stems point to. */
    private fun drawStaffTuplets(canvas: ScoreCanvas, voice: StaffVoice) {
        for (span in voice.tupletSpans) {
            val beats = (span.startBeatIndex..span.endBeatIndex).mapNotNull { voice.beats.getOrNull(it) }.filter { it.beatIndex in voice.reach }
            val lead = beats.firstOrNull { it.plays() } ?: continue
            val group = voice.beamGroups.firstOrNull { lead.beatIndex in it.startBeatIndex..it.endBeatIndex }
            val up = voice.stemUp(group?.let { beamedBeats(voice, it) } ?: listOf(lead))
            val reach = beats.map { voice.reach.getValue(it.beatIndex) }
            val y = if (up) reach.minOf { it.first } - TUPLET_GAP else reach.maxOf { it.second } + TUPLET_GAP
            val x1 = voice.headX(beats.first()) - HEAD_HALF
            val x2 = voice.headX(beats.last()) + HEAD_HALF
            if (beats.size > 1) {
                drawTupletBracket(canvas, x1, x2, y, if (up) 3f else -3f, span.enters, 8f)
            } else {
                canvas.drawText((x1 + x2) / 2f, y + 2.8f, span.enters.toString(), 8f, bold = true, color = COLOR_MUTED, anchor = TextAnchor.CENTER)
            }
        }
    }

    private fun beamedBeats(voice: StaffVoice, group: BeamGroup): List<BeatLayout> =
        (group.startBeatIndex..group.endBeatIndex)
            .mapNotNull { voice.beats.getOrNull(it) }
            .filter { it.notes.isNotEmpty() && !it.beat.isRest }

    private fun averageStep(beats: List<BeatLayout>): Float = beats.flatMap { it.notes }.map { it.step }.average().toFloat()

    private fun StaffVoice.stemUp(beats: List<BeatLayout>): Boolean = stemUp ?: (averageStep(beats) < 0f)

    private fun drawNotationBeamGroup(canvas: ScoreCanvas, voice: StaffVoice, group: BeamGroup, notationMid: Float) {
        val beatsInGroup = beamedBeats(voice, group)
        if (beatsInGroup.size < 2) return

        val stemUp = voice.stemUp(beatsInGroup)
        val stemOffset = if (stemUp) STEM_X else -STEM_X
        val firstBeat = beatsInGroup.first()
        val lastBeat = beatsInGroup.last()
        val rawSlope = ((averageStep(listOf(firstBeat)) - averageStep(listOf(lastBeat))) * NOTATION_STEP).coerceIn(-STAFF_SPACE, STAFF_SPACE)

        val x0 = voice.headX(firstBeat) + stemOffset
        val x1 = voice.headX(lastBeat) + stemOffset
        val dx = (x1 - x0).coerceAtLeast(1f)

        val minStemLen = BEAMED_STEM_LENGTH + max(0, group.maxBeams - 2) * BEAM_STEP
        var beamY0 = if (stemUp) Float.POSITIVE_INFINITY else Float.NEGATIVE_INFINITY
        for (bl in beatsInGroup) {
            val slopeAtB = rawSlope * ((voice.headX(bl) + stemOffset - x0) / dx)
            val (yMin, yMax) = headRange(bl, notationMid)
            beamY0 = if (stemUp) {
                min(beamY0, min(yMin - minStemLen, notationMid) - slopeAtB)
            } else {
                max(beamY0, max(yMax + minStemLen, notationMid) - slopeAtB)
            }
        }

        for (bl in beatsInGroup) {
            val bx = voice.headX(bl) + stemOffset
            val by = beamY0 + rawSlope * ((bx - x0) / dx)
            val (yMin, yMax) = headRange(bl, notationMid)
            canvas.drawLine(bx, if (stemUp) yMax else yMin, bx, by, COLOR_TEXT, STEM_WIDTH)
            voice.extendReach(bl, if (stemUp) by - BEAM_THICKNESS / 2f else by + BEAM_THICKNESS / 2f)
        }

        for (level in 1..group.maxBeams) {
            val yShift = (level - 1) * BEAM_STEP * (if (stemUp) 1f else -1f)
            for ((start, end) in beamRuns(beatsInGroup, level)) {
                val sx = voice.headX(beatsInGroup[start]) + stemOffset
                val ex = if (end > start) {
                    voice.headX(beatsInGroup[end]) + stemOffset
                } else if (start == 0) {
                    sx + 7f
                } else {
                    sx - 7f
                }
                val sy = beamY0 + rawSlope * ((sx - x0) / dx) + yShift
                val ey = beamY0 + rawSlope * ((ex - x0) / dx) + yShift
                // To the outer edges of the stems.
                val edge = if (ex > sx) STEM_WIDTH / 2f else -STEM_WIDTH / 2f
                canvas.drawBeam(sx - edge, sy, ex + edge, ey, COLOR_TEXT, BEAM_THICKNESS)
            }
        }
    }

    /** Runs of consecutive beats with at least [level] beams, as first and last index. */
    private fun beamRuns(beats: List<BeatLayout>, level: Int): List<Pair<Int, Int>> {
        val runs = mutableListOf<Pair<Int, Int>>()
        var start = -1
        for (i in 0..beats.size) {
            val beamed = i < beats.size && ScoreLayoutEngine.beamCountForDuration(beats[i].beat.duration) >= level
            if (beamed && start < 0) {
                start = i
            } else if (!beamed && start >= 0) {
                runs.add(start to i - 1)
                start = -1
            }
        }
        return runs
    }

    private fun drawStandardRest(
        canvas: ScoreCanvas,
        duration: Duration,
        cx: Float,
        notationMid: Float,
    ) {
        when (duration) {
            Duration.WHOLE -> canvas.drawRect(cx - 3.8f, notationMid - STAFF_SPACE, 7.6f, 3.2f, fillColor = COLOR_TEXT)
            Duration.HALF -> canvas.drawRect(cx - 3.8f, notationMid - 3.2f, 7.6f, 3.2f, fillColor = COLOR_TEXT)
            Duration.QUARTER -> {
                canvas.drawLine(cx - 2.2f, notationMid - 8.2f, cx + 2.4f, notationMid - 3f, COLOR_TEXT, 1.4f)
                canvas.drawLine(cx + 2.4f, notationMid - 3f, cx - 1.6f, notationMid + 1.6f, COLOR_TEXT, 2.6f)
                canvas.drawLine(cx - 1.6f, notationMid + 1.6f, cx + 2.8f, notationMid + 6.2f, COLOR_TEXT, 1.4f)
                canvas.drawQuadCurve(cx + 2.8f, notationMid + 6.2f, cx - 4.4f, notationMid + 4.2f, cx - 0.4f, notationMid + 9f, COLOR_TEXT, 1.6f)
            }
            else -> {
                val hooks = ScoreLayoutEngine.beamCountForDuration(duration).coerceAtLeast(1)
                val half = 5.5f + (hooks - 1) * 2.4f
                val topY = notationMid - half
                canvas.drawLine(cx + 2.6f, topY, cx - 2.6f, notationMid + half, COLOR_TEXT, 1.1f)
                for (i in 0 until hooks) {
                    val hy = topY + i * 4.8f
                    val hx = cx + 2.6f - 2.6f * (i * 4.8f) / half
                    canvas.drawCircle(hx - 4.2f, hy + 0.9f, 1.6f, fillColor = COLOR_TEXT)
                    canvas.drawQuadCurve(hx - 4.2f, hy + 2f, hx - 1.4f, hy + 3.2f, hx, hy, COLOR_TEXT, 1f)
                }
            }
        }
    }

    private fun drawTabBar(
        canvas: ScoreCanvas,
        bar: BarLayout,
        systemBars: List<BarLayout>,
        idxInSys: Int,
        xScale: Float,
        stringCount: Int,
        showStandardNotation: Boolean,
        rows: MarkRows,
        staffTop: Float,
        tabTop: Float,
        tabBottom: Float,
    ) {
        val barOriginX = MARGIN_X + bar.x * xScale
        val voices = bar.voices()
        // The staff has the rhythm; without it voice 1 does, or when that plays nothing, the lowest voice that does.
        val rhythm = if (showStandardNotation) null else voices.firstOrNull { it.plays() } ?: voices.first()
        for (voice in voices) {
            for (bl in voice.beats) {
                if (voice.voiceIndex == 0) {
                    drawTabBeatTexts(canvas, bl, barOriginX + bl.xInBar * xScale, staffTop, rows)
                } else if (!bl.plays()) {
                    continue
                }
                drawTabBeat(canvas, voice.voiceIndex, bl, systemBars, idxInSys, xScale, stringCount, showStandardNotation, staffTop, tabTop, tabBottom)
                if (voice.voiceIndex == rhythm?.voiceIndex && bl.plays()) {
                    drawTabStem(canvas, voice, bl, barOriginX + bl.xInBar * xScale + 4.5f * xScale, tabBottom)
                }
            }
        }

        if (rhythm == null) return
        drawTabBeamGroups(canvas, rhythm, barOriginX, xScale, tabBottom)
        drawTupletBrackets(canvas, rhythm, barOriginX, xScale, tabBottom + 25f)
    }

    /** Chord name or text, and tempo, above a beat. */
    private fun drawTabBeatTexts(canvas: ScoreCanvas, bl: BeatLayout, beatX: Float, staffTop: Float, rows: MarkRows) {
        val beat = bl.beat
        val chordOrText = beat.chordName?.takeIf { it.isNotBlank() } ?: beat.text?.takeIf { it.isNotBlank() }
        if (chordOrText != null) {
            canvas.drawText(
                x = beatX,
                baselineY = staffTop - rows.text,
                text = chordOrText.take(16),
                fontSize = 8f,
                bold = true,
                color = COLOR_TEXT,
            )
        }

        val tempoBpm = beat.automation?.tempoBpm
        if (tempoBpm != null && tempoBpm > 0) {
            canvas.drawText(
                x = beatX,
                baselineY = staffTop - rows.tempo,
                text = "$tempoBpm bpm",
                fontSize = 7.2f,
                bold = true,
                color = COLOR_ACCENT,
            )
        }
    }

    /** The right-hand fingers of a beat over the tablature, above those of lower voices at the same time. */
    private fun drawRightFingers(canvas: ScoreCanvas, bar: BarLayout, voiceIndex: Int, bl: BeatLayout, centerX: Float, xScale: Float, tabTop: Float) {
        val symbols = bl.notes.mapNotNull { it.note.effects.rightFinger?.symbol }.distinct()
        if (symbols.isEmpty()) return
        val row = lowerBeats(bar, voiceIndex, bl, xScale).count { it.hasRightFinger() }
        canvas.drawText(centerX, tabTop - 6f - row * FINGER_ROW, symbols.joinToString(""), 6.2f, bold = true, color = COLOR_ACCENT, anchor = TextAnchor.CENTER)
    }

    /** Palm mute and vibrato over a beat. */
    private fun drawTabMarks(canvas: ScoreCanvas, bl: BeatLayout, beatX: Float, xScale: Float, staffTop: Float) {
        val hasPalmMute = bl.notes.any { it.note.effects.palmMute }
        if (hasPalmMute) {
            canvas.drawText(beatX, staffTop - 4f, "P.M.", 6.5f, bold = true, color = COLOR_ARTICULATION)
        }
        if (bl.beat.effects.vibrato || bl.notes.any { it.note.effects.vibrato }) {
            val vibY = staffTop - (if (hasPalmMute) 10.8f else 6f)
            drawVibratoWave(canvas, beatX, beatX + max(11f, bl.width * xScale * 0.7f), vibY)
        }
    }

    private fun drawTabBeat(
        canvas: ScoreCanvas,
        voiceIndex: Int,
        bl: BeatLayout,
        systemBars: List<BarLayout>,
        idxInSys: Int,
        xScale: Float,
        stringCount: Int,
        showStandardNotation: Boolean,
        staffTop: Float,
        tabTop: Float,
        tabBottom: Float,
    ) {
        val bar = systemBars[idxInSys]
        val barOriginX = MARGIN_X + bar.x * xScale
        val beat = bl.beat
        val beatX = barOriginX + bl.xInBar * xScale
        val beatCenterX = beatX + 4.5f * xScale

        drawRightFingers(canvas, bar, voiceIndex, bl, beatCenterX, xScale, tabTop)
        drawTabMarks(canvas, bl, beatX, xScale, staffTop)

        if (beat.isRest) {
            if (showStandardNotation) return
            // The numbers another voice plays at that time would run into the rest.
            if (bar.extraVoices.any { v -> v.beats.any { it.plays() && startTogether(it, bl, xScale) } }) return
            val tabMid = (tabTop + tabBottom) / 2f
            when (beat.duration) {
                Duration.WHOLE -> canvas.drawRect(beatCenterX - 2.8f, tabMid - 3.6f, 5.6f, 2.0f, fillColor = COLOR_TEXT)
                Duration.HALF -> canvas.drawRect(beatCenterX - 2.8f, tabMid - 2.0f, 5.6f, 2.0f, fillColor = COLOR_TEXT)
                else -> {
                    canvas.drawRect(beatCenterX - 3.2f, tabMid - 4f, 6.4f, 8f, fillColor = COLOR_BG)
                    canvas.drawText(beatCenterX, tabMid + 2.8f, "r", 7.5f, color = COLOR_MUTED, anchor = TextAnchor.CENTER)
                }
            }
            return
        }

        if (beat.isEmpty) return

        val bendLabels = mutableListOf<String>()
        for (nl in bl.notes) {
            val note = nl.note
            if (note.string !in 1..stringCount) continue
            val ny = tabTop + (note.string - 1) * TAB_LINE_SPACING
            val label = formatTabNoteLabel(note)
            val labelW = estimateTextWidth(label, TAB_FONT)
            val noteHalf = labelW / 2f + 1.5f
            val maskW = labelW + 3.8f
            val noteColor = if (note.isGhost) COLOR_MUTED else COLOR_TEXT
            val noteCenterX = beatCenterX + tabShift(bar, voiceIndex, bl, note, xScale)

            // The same number in a lower voice is already there.
            if (lowerVoiceNote(bar, voiceIndex, bl, note.string, xScale)?.fret != note.fret) {
                canvas.drawRect(
                    x = noteCenterX - maskW / 2f,
                    y = ny - 1f,
                    width = maskW,
                    height = 2f,
                    fillColor = COLOR_BG,
                )
                canvas.drawText(
                    x = noteCenterX,
                    baselineY = ny + 3.9f,
                    text = label,
                    fontSize = TAB_FONT,
                    color = noteColor,
                    anchor = TextAnchor.CENTER,
                )
            }

            var leftEdge = noteCenterX - maskW / 2f
            note.effects.graceNote?.let { grace ->
                val text = grace.fret.toString()
                val w = estimateTextWidth(text, 7.5f, bold = true)
                val gx = leftEdge - w / 2f - 0.5f
                canvas.drawRect(gx - w / 2f - 1f, ny - 1f, w + 2f, 2f, fillColor = COLOR_BG)
                canvas.drawText(gx, ny + 2.7f, text, 7.5f, bold = true, color = COLOR_ACCENT, anchor = TextAnchor.CENTER)
                if (grace.isHopo) {
                    canvas.drawQuadCurve(gx, ny - 3.8f, (gx + noteCenterX) / 2f, ny - 8f, noteCenterX - 1f, ny - 4.6f, COLOR_ACCENT, 0.85f)
                } else if (grace.isSlide) {
                    canvas.drawLine(gx + w / 2f + 0.3f, ny + 1.5f, leftEdge + 1.7f, ny - 1.5f, COLOR_ARTICULATION, 0.85f)
                }
                leftEdge = gx - w / 2f - 1.5f
            }
            note.effects.leftFinger?.let { finger ->
                canvas.drawText(leftEdge - 0.5f, ny - 1.8f, finger.symbol, 6.5f, bold = true, color = COLOR_MUTED, anchor = TextAnchor.RIGHT)
            }

            val noteRightX = noteCenterX + noteHalf
            bendLabel(note)?.let { text ->
                drawBend(canvas, noteRightX, ny, tabTop - BEND_TOP)
                if (text !in bendLabels) {
                    val labelY = tabTop - BEND_TOP - 1.5f - bendLabels.size * BEND_LABEL_ROW
                    canvas.drawText(noteRightX + 7.5f, labelY, text, 6.0f, bold = true, color = COLOR_BEND, anchor = TextAnchor.CENTER)
                    bendLabels.add(text)
                }
            }

            if (note.effects.slideTypes.isNotEmpty()) {
                drawSlide(canvas, note, bl, bar, voiceIndex, barOriginX, xScale, noteCenterX - noteHalf, noteRightX, ny)
            }

            if (note.isTied) {
                val previous = findAdjacentBeatNote(systemBars, idxInSys, voiceIndex, bl.beatIndex, note.string, forward = false, xScale = xScale)
                val targetY = ny - 2.5f
                val endX = noteCenterX - noteHalf
                val fromX = previous?.let { (from, x) -> x + noteHalfWidth(from) } ?: (endX - 8f)
                canvas.drawQuadCurve(fromX, targetY, (fromX + endX) / 2f, targetY - 5f, endX, targetY, COLOR_ARTICULATION, 0.85f)
            }

            if (note.effects.hammerOnPullOff) {
                val nextNote = findAdjacentBeatNote(systemBars, idxInSys, voiceIndex, bl.beatIndex, note.string, forward = true, xScale = xScale)
                val arcY = ny - 2.5f
                val endX = nextNote?.let { (to, x) -> x - noteHalfWidth(to) } ?: (noteRightX + 9f)
                val midX = (noteRightX + endX) / 2f
                canvas.drawQuadCurve(noteRightX, arcY, midX, arcY - 5f, endX, arcY, COLOR_ACCENT, 0.85f)
                val hopoLabel = when {
                    nextNote == null -> "H/P"
                    nextNote.first.fret > note.fret -> "H"
                    nextNote.first.fret < note.fret -> "P"
                    else -> "H/P"
                }
                if (note.string > 1) {
                    val lineGap = estimateTextWidth(hopoLabel, 6f, bold = true) + 2f
                    canvas.drawRect(midX - lineGap / 2f, ny - TAB_LINE_SPACING - 1f, lineGap, 2f, fillColor = COLOR_BG)
                }
                canvas.drawText(midX, arcY - 4f, hopoLabel, 6f, bold = true, color = COLOR_ACCENT, anchor = TextAnchor.CENTER)
            }
        }
    }

    private fun drawTabStem(canvas: ScoreCanvas, voice: VoiceLayout, bl: BeatLayout, noteCenterX: Float, tabBottom: Float) {
        val beat = bl.beat
        if (beat.duration == Duration.WHOLE || voice.beamGroups.any { bl.beatIndex in it.startBeatIndex..it.endBeatIndex }) return
        val stemTopY = if (beat.duration == Duration.HALF) tabBottom + 9.5f else tabBottom + 5f
        val stemBotY = tabBottom + 18.5f
        canvas.drawLine(noteCenterX, stemTopY, noteCenterX, stemBotY, COLOR_TEXT, 0.9f)

        val flags = ScoreLayoutEngine.beamCountForDuration(beat.duration)
        for (i in 0 until flags) {
            val fy = stemBotY - i * 2.8f
            canvas.drawLine(noteCenterX, fy, noteCenterX + 4.5f, fy - 3.0f, COLOR_TEXT, 1.1f)
        }
        for (dotIdx in 0 until beat.dotCount) {
            canvas.drawCircle(noteCenterX + 3.5f + dotIdx * 3f, stemBotY - 3f, 1.1f, fillColor = COLOR_TEXT)
        }
    }

    private fun drawTabBeamGroups(
        canvas: ScoreCanvas,
        voice: VoiceLayout,
        barOriginX: Float,
        xScale: Float,
        tabBottom: Float,
    ) {
        val stemTopY = tabBottom + 5f
        val beamY = tabBottom + 18.5f
        val beamThickness = 1.9f
        val beamStep = 2.8f

        for (group in voice.beamGroups) {
            val beats = (group.startBeatIndex..group.endBeatIndex)
                .mapNotNull { voice.beats.getOrNull(it) }
                .filter { !it.beat.isRest && !it.beat.isEmpty }
            if (beats.size < 2) continue

            for (bl in beats) {
                val sx = barOriginX + bl.xInBar * xScale + 4.5f * xScale
                canvas.drawLine(sx, stemTopY, sx, beamY, COLOR_TEXT, 0.9f)
                for (dotIdx in 0 until bl.beat.dotCount) {
                    canvas.drawCircle(sx + 3.2f + dotIdx * 3f, beamY - 3.8f, 1.1f, fillColor = COLOR_TEXT)
                }
            }

            val xStart = barOriginX + beats.first().xInBar * xScale + 4.5f * xScale
            val xEnd = barOriginX + beats.last().xInBar * xScale + 4.5f * xScale
            canvas.drawLine(xStart, beamY, xEnd, beamY, COLOR_TEXT, beamThickness)

            for (level in 2..group.maxBeams) {
                val ly = beamY - (level - 1) * beamStep
                for ((start, end) in beamRuns(beats, level)) {
                    val sx = barOriginX + beats[start].xInBar * xScale + 4.5f * xScale
                    val ex = if (end > start) {
                        barOriginX + beats[end].xInBar * xScale + 4.5f * xScale
                    } else if (start == 0) {
                        sx + 5.5f
                    } else {
                        sx - 5.5f
                    }
                    canvas.drawLine(sx, ly, ex, ly, COLOR_TEXT, beamThickness * 0.85f)
                }
            }
        }
    }

    private fun drawTupletBrackets(
        canvas: ScoreCanvas,
        voice: VoiceLayout,
        barOriginX: Float,
        xScale: Float,
        y: Float,
    ) {
        for (span in voice.tupletSpans) {
            val first = voice.beats.getOrNull(span.startBeatIndex) ?: continue
            val last = voice.beats.getOrNull(span.endBeatIndex) ?: continue
            val x1 = barOriginX + first.xInBar * xScale + 1.5f
            val x2 = barOriginX + last.xInBar * xScale + 7.5f * xScale
            if (x2 > x1) drawTupletBracket(canvas, x1, x2, y, -3f, span.enters, 6.5f)
        }
    }

    /** A line at [y] broken around the number, its ends turned by [hook]. */
    private fun drawTupletBracket(canvas: ScoreCanvas, x1: Float, x2: Float, y: Float, hook: Float, enters: Int, fontSize: Float) {
        val midX = (x1 + x2) / 2f
        val label = enters.toString()
        val gapHalf = estimateTextWidth(label, fontSize) / 2f + 2f
        canvas.drawLine(x1, y + hook, x1, y, COLOR_MUTED, 0.75f)
        canvas.drawLine(x2, y + hook, x2, y, COLOR_MUTED, 0.75f)
        if (midX - gapHalf > x1) {
            canvas.drawLine(x1, y, midX - gapHalf, y, COLOR_MUTED, 0.75f)
        }
        if (x2 > midX + gapHalf) {
            canvas.drawLine(midX + gapHalf, y, x2, y, COLOR_MUTED, 0.75f)
        }
        canvas.drawText(midX, y + fontSize * 0.35f, label, fontSize, bold = true, color = COLOR_MUTED, anchor = TextAnchor.CENTER)
    }

    /** An arrow from beside a fret number up to [endY]. */
    private fun drawBend(canvas: ScoreCanvas, startX: Float, startY: Float, endY: Float) {
        val endX = startX + 7.5f
        canvas.drawQuadCurve(startX, startY, endX - 0.4f, startY - 0.8f, endX, endY, COLOR_BEND, 0.95f)
        canvas.drawLine(endX, endY, endX - 2.0f, endY + 2.8f, COLOR_BEND, 0.95f)
        canvas.drawLine(endX, endY, endX + 2.0f, endY + 2.8f, COLOR_BEND, 0.95f)
    }

    private fun drawSlide(
        canvas: ScoreCanvas,
        note: Note,
        bl: BeatLayout,
        bar: BarLayout,
        voiceIndex: Int,
        barOriginX: Float,
        xScale: Float,
        noteLeftX: Float,
        noteRightX: Float,
        ny: Float,
    ) {
        val types = note.effects.slideTypes
        val isConnecting = SlideType.SHIFT in types || SlideType.LEGATO in types
        val nextBeat = bar.beatsOf(voiceIndex).getOrNull(bl.beatIndex + 1)
        val nextNote = nextBeat?.notes?.firstOrNull { it.note.string == note.string }

        if (isConnecting && nextBeat != null && nextNote != null) {
            val nextShift = tabShift(bar, voiceIndex, nextBeat, nextNote.note, xScale)
            val endX = (barOriginX + nextBeat.xInBar * xScale + 4.5f * xScale + nextShift - noteHalfWidth(nextNote.note)).coerceAtLeast(noteRightX + 3f)
            val deltaY = when {
                nextNote.note.fret > note.fret -> -3.6f
                nextNote.note.fret < note.fret -> 3.6f
                else -> 0f
            }
            canvas.drawLine(noteRightX, ny - deltaY * 0.5f, endX, ny + deltaY * 0.5f, COLOR_ARTICULATION, 0.95f)
        } else {
            val slope = if (SlideType.OUT_UP in types || SlideType.IN_BELOW in types) -3f else 3f
            val sx = if (SlideType.IN_BELOW in types || SlideType.IN_ABOVE in types) noteLeftX - 6.5f else noteRightX
            val ex = sx + 6.5f
            canvas.drawLine(sx, ny - slope, ex, ny + slope, COLOR_ARTICULATION, 0.95f)
        }
    }

    private fun drawVibratoWave(canvas: ScoreCanvas, xStart: Float, xEnd: Float, y: Float) {
        val step = 2.8f
        val amp = 1.3f
        var x = xStart
        var up = true
        while (x + step <= xEnd) {
            val mid = x + step / 2f
            val next = x + step
            canvas.drawQuadCurve(x, y, mid, y + (if (up) -amp else amp), next, y, COLOR_ACCENT, 0.85f)
            x = next
            up = !up
        }
    }

    /** The beats lower voices play when [bl] of voice [voiceIndex] starts. */
    private fun lowerBeats(bar: BarLayout, voiceIndex: Int, bl: BeatLayout, xScale: Float): List<BeatLayout> =
        bar.voices().filter { it.voiceIndex < voiceIndex }.flatMap { it.beats }.filter { it.plays() && startTogether(it, bl, xScale) }

    /** The note a lower voice has on [string] when [bl] of voice [voiceIndex] starts. */
    private fun lowerVoiceNote(bar: BarLayout, voiceIndex: Int, bl: BeatLayout, string: Int, xScale: Float): Note? =
        lowerBeats(bar, voiceIndex, bl, xScale)
            .firstNotNullOfOrNull { lower -> lower.notes.firstOrNull { it.note.string == string }?.note }

    /** How far the number of [note] stands right of its beat to clear a lower voice's on the same string. */
    private fun tabShift(bar: BarLayout, voiceIndex: Int, bl: BeatLayout, note: Note, xScale: Float): Float {
        val lower = lowerVoiceNote(bar, voiceIndex, bl, note.string, xScale)
        if (lower == null || lower.fret == note.fret) return 0f
        return noteHalfWidth(lower) + noteHalfWidth(note)
    }

    /** From the middle of a fret number to where lines and curves beside it start. */
    private fun noteHalfWidth(note: Note): Float = estimateTextWidth(formatTabNoteLabel(note), TAB_FONT) / 2f + 1.5f

    /** The note on [stringNumber] in the beat of the same voice before or after this one, in this bar or the next one over. */
    private fun findAdjacentBeatNote(
        systemBars: List<BarLayout>,
        idxInSys: Int,
        voiceIndex: Int,
        beatIndex: Int,
        stringNumber: Int,
        forward: Boolean,
        xScale: Float,
    ): Pair<Note, Float>? {
        val currentBar = systemBars[idxInSys]
        val targetInSameBar = currentBar.beatsOf(voiceIndex).getOrNull(if (forward) beatIndex + 1 else beatIndex - 1)
        if (targetInSameBar != null) {
            val matching = targetInSameBar.notes.firstOrNull { it.note.string == stringNumber }?.note ?: return null
            return matching to (MARGIN_X + (currentBar.x + targetInSameBar.xInBar) * xScale + 4.5f * xScale + tabShift(currentBar, voiceIndex, targetInSameBar, matching, xScale))
        }
        val adjBar = if (forward) systemBars.getOrNull(idxInSys + 1) else systemBars.getOrNull(idxInSys - 1)
        val adjBeat = adjBar?.beatsOf(voiceIndex)?.let { if (forward) it.firstOrNull() else it.lastOrNull() }
        if (adjBar != null && adjBeat != null) {
            val matching = adjBeat.notes.firstOrNull { it.note.string == stringNumber }?.note ?: return null
            return matching to (MARGIN_X + (adjBar.x + adjBeat.xInBar) * xScale + 4.5f * xScale + tabShift(adjBar, voiceIndex, adjBeat, matching, xScale))
        }
        return null
    }

    private fun formatTabNoteLabel(note: Note): String = when {
        note.isDead -> "x"
        note.isGhost -> "(${note.fret})"
        note.effects.harmonic != null -> "<${note.fret}>"
        else -> note.fret.toString()
    }

    private fun bendLabel(note: Note): String? = note.effects.bendPoints.maxOfOrNull { it.value }?.let { formatBendValue(it) }

    private fun formatBendValue(value: Int): String = when (value) {
        25 -> "1/4"
        50 -> "1/2"
        75 -> "3/4"
        100 -> "Full"
        125 -> "1 1/4"
        150 -> "1 1/2"
        200 -> "2"
        else -> {
            val whole = value / 100
            val frac = value % 100
            when {
                frac == 0 -> whole.toString()
                whole == 0 -> "${frac / 25}/4"
                else -> "$whole.${frac / 10}"
            }
        }
    }

    private fun formatTuning(track: Track): String {
        if (track.isPercussion) return "Percussion"
        if (track.strings.isEmpty()) return "Standard"
        val notes = track.strings.reversed().joinToString(" ") { midiToNoteName(it) }
        return if (track.capo > 0) "Tuning: $notes (Capo ${track.capo})" else "Tuning: $notes"
    }

    private fun midiToNoteName(midi: Int): String {
        val m = midi.coerceIn(0, 127)
        val pc = m % 12
        val octave = (m / 12) - 1
        return "${MusicTheory.NOTE_NAMES[pc]}$octave"
    }
}

internal fun rotatedEllipseBeziers(
    cx: Float,
    cy: Float,
    rx: Float,
    ry: Float,
    angleDeg: Float,
): FloatArray {
    // Returns 4 cubic Bezier segments in top-down space:
    // start (x, y) followed by 4 * 6 floats (c1x, c1y, c2x, c2y, ex, ey) = 26 floats
    val rad = (angleDeg * PI / 180.0).toFloat()
    val cosA = cos(rad)
    val sinA = sin(rad)
    val k = 0.5522848f
    val kx = rx * k
    val ky = ry * k

    fun tx(lx: Float, ly: Float): Float = cx + lx * cosA - ly * sinA
    fun ty(lx: Float, ly: Float): Float = cy + lx * sinA + ly * cosA

    return floatArrayOf(
        tx(rx, 0f), ty(rx, 0f),
        tx(rx, ky), ty(rx, ky), tx(kx, ry), ty(kx, ry), tx(0f, ry), ty(0f, ry),
        tx(-kx, ry), ty(-kx, ry), tx(-rx, ky), ty(-rx, ky), tx(-rx, 0f), ty(-rx, 0f),
        tx(-rx, -ky), ty(-rx, -ky), tx(-kx, -ry), ty(-kx, -ry), tx(0f, -ry), ty(0f, -ry),
        tx(kx, -ry), ty(kx, -ry), tx(rx, -ky), ty(rx, -ky), tx(rx, 0f), ty(rx, 0f),
    )
}
