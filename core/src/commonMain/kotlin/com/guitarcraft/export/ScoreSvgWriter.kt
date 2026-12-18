package com.guitarcraft.export

import com.guitarcraft.layout.BarLayout
import com.guitarcraft.layout.BeamGroup
import com.guitarcraft.layout.BeatLayout
import com.guitarcraft.layout.ScoreLayout
import com.guitarcraft.layout.ScoreLayoutEngine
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

internal data class PlacedSystem(
    val systemIndex: Int,
    val yTop: Float,
    val aboveSpace: Float,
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
)

/** A voice as one staff draws it. */
private class StaffVoice(
    val beats: List<BeatLayout>,
    val beamGroups: List<BeamGroup>,
    /** The fixed stem direction; null follows the notes. */
    val stemUp: Boolean?,
    /** The y each rest beat is centred on. */
    val restMids: List<Float>,
    /** The centre x of each beat, and how far its heads and stem stand right of it to clear another voice. */
    val centers: List<Float>,
    val shifts: List<Float>,
) {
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
    private const val NOTATION_HEIGHT = NOTATION_STEP * 8f
    private const val NOTATION_TO_TAB_GAP = 22f
    private const val OCTAVE_SIGN_FONT = 7f
    private const val OCTAVE_SIGN_TREBLE_STEPS = 9f
    private const val OCTAVE_SIGN_BASS_STEPS = 6.2f

    /** How far notes may reach above the top staff line before the marks there rise. */
    private const val MARKS_FREE = 3f

    /** How far notes may reach below the bottom staff line before the tablature there drops. */
    private const val TAB_FREE = NOTATION_TO_TAB_GAP - 8f
    private const val GRAND_STAFF_GAP = 16f
    private const val TAB_LINE_SPACING = 8.5f
    private const val BELOW_SPACE = 34f
    /** Line widths: staff and string lines, the line at the left of a system, barlines and the thick part of a repeat or final one. */
    private const val STAFF_LINE = 0.35f
    private const val SYSTEM_LINE = 1.15f
    private const val BARLINE = 1f
    private const val THICK_BARLINE = 3.2f

    /** How far inside its bar the thick and the thin line of a repeat or final barline stand; the thick one ends where a plain one does. */
    private const val THICK_BARLINE_INSET = 1.1f
    private const val THIN_BARLINE_INSET = 5.9f
    private const val HEAD_RX = 3.2f
    private const val HEAD_RY = 2.2f

    /** How much taller a system with dynamic marks is, and their baseline under the tablature. */
    private const val DYNAMICS_ROW = 10f
    private const val DYNAMICS_BASELINE = 34f

    /** How far at least a fret number moves right when a lower voice has another one on its string. */
    private const val TAB_VOICE_SHIFT = 7f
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
        val showStandard = includeStandardNotation && (track == null || !track.isPercussion)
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

        val grandStaff = showStandard && scoreLayout?.grandStaff == true
        val marks = track?.let { dynamicMarks(it) }.orEmpty()
        val systems = scoreLayout?.systems.orEmpty()
        val firstPageStartY = infoBaseline(artist) + 12f
        val nextPageStartY = 52f
        val maxContentY = pageSize.heightPt / PAGE_SCALE - FOOTER_BOTTOM_PAD

        val pages = mutableListOf<ScorePagePlan>()
        if (systems.isEmpty()) {
            pages.add(ScorePagePlan(emptyList()))
        } else {
            var currentSystems = mutableListOf<PlacedSystem>()
            var cursorY = firstPageStartY
            val tabHeight = (tabStringCount - 1) * TAB_LINE_SPACING
            val notationBlock = when {
                !showStandard -> 0f
                grandStaff -> 2 * NOTATION_HEIGHT + GRAND_STAFF_GAP + NOTATION_TO_TAB_GAP
                else -> NOTATION_HEIGHT + NOTATION_TO_TAB_GAP
            }

            for (sys in systems) {
                val hasDirectionsOrTempo = sys.bars.any { bar ->
                    bar.masterBar.directions.isNotEmpty() ||
                        bar.beats.any { it.beat.automation?.tempoBpm != null }
                }
                val hasTopDecorations = hasDirectionsOrTempo || sys.bars.any { bar ->
                    bar.masterBar.marker != null ||
                        bar.masterBar.alternateEndingMask != 0 ||
                        bar.beats.any { !it.beat.chordName.isNullOrBlank() || !it.beat.text.isNullOrBlank() }
                }
                val (rise, drop) = if (showStandard) notesReach(sys.bars, grandStaff) else 0f to 0f
                val aboveSpace = when {
                    hasDirectionsOrTempo -> 34f
                    hasTopDecorations -> 28f
                    else -> 20f
                } + rise
                val hasDynamics = sys.bars.any { bar -> bar.beats.any { (bar.barIndex to it.beatIndex) in marks } }
                val sysHeight = aboveSpace + notationBlock + tabHeight + BELOW_SPACE + (if (hasDynamics) DYNAMICS_ROW else 0f) + drop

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
            showStandardNotation = showStandard,
            pages = pages,
            grandStaff = grandStaff,
            dynamicMarks = marks,
        )
    }

    /**
     * How far the notes of [bars] reach above the top staff line past what the marks there leave free, and below the
     * bottom one past what the tablature leaves free: they are drawn with the top line at 0, at a scale of 1, and their
     * outermost ink is taken.
     */
    private fun notesReach(bars: List<BarLayout>, grandStaff: Boolean): Pair<Float, Float> {
        val ink = InkExtent()
        val bassTop = NOTATION_HEIGHT + GRAND_STAFF_GAP
        for (bar in bars) {
            drawStandardNotationBar(ink, if (grandStaff) bar.onStaff(bass = false) else bar, 0f, 1f, 4f * NOTATION_STEP, grandStaff)
            if (grandStaff) drawStandardNotationBar(ink, bar.onStaff(bass = true), 0f, 1f, bassTop + 4f * NOTATION_STEP, true)
        }
        val notationBottom = (if (grandStaff) bassTop else 0f) + NOTATION_HEIGHT
        return max(-ink.top - MARKS_FREE, 0f) to max(ink.bottom - notationBottom - TAB_FREE, 0f)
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
            if (bassTop != null) drawBrace(canvas, MARGIN_X - 3f, notationTop, bassTop + NOTATION_HEIGHT)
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
                useBassClef = scoreLayout.useBassClef,
                xScale = sys.xScale,
                barX = barX,
                barEndX = barEndX,
                staffTop = marksTop,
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
                    drawStandardNotationBar(canvas, bar, barX, sys.xScale, notationMid, grandStaff = false)
                } else {
                    drawStandardNotationBar(canvas, bar.onStaff(bass = false), barX, sys.xScale, notationMid, grandStaff = true)
                    drawStandardNotationBar(canvas, bar.onStaff(bass = true), barX, sys.xScale, bassTop + 4f * NOTATION_STEP, grandStaff = true)
                }
            }

            drawTabBar(
                canvas = canvas,
                bar = bar,
                systemBars = sys.bars,
                idxInSys = idxInSys,
                xScale = sys.xScale,
                stringCount = doc.tabStringCount,
                staffTop = marksTop,
                tabTop = tabTop,
                tabBottom = tabBottom,
            )

            for (bl in bar.beats) {
                val mark = doc.dynamicMarks[bar.barIndex to bl.beatIndex] ?: continue
                val x = barX + bl.xInBar * sys.xScale + 4.5f * sys.xScale
                canvas.drawText(x, tabBottom + DYNAMICS_BASELINE, mark, 8f, bold = true, color = COLOR_TEXT, anchor = TextAnchor.CENTER)
            }
        }
    }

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
            val clefX = MARGIN_X + 10f * xScale
            if (scoreLayout.useBassClef) {
                drawBassClef(canvas, clefX, notationMid)
            } else {
                drawTrebleClef(canvas, clefX, notationMid)
            }
            if (scoreLayout.octaveClef) drawOctaveSign(canvas, clefX, notationMid, scoreLayout.useBassClef)
            if (bassMid != null) drawBassClef(canvas, clefX, bassMid)

            if (firstBar != null && firstBar.masterBar.keySignature != 0) {
                for ((mid, bass) in listOfNotNull(notationMid to scoreLayout.useBassClef, bassMid?.let { it to true })) {
                    drawKeySignature(
                        canvas = canvas,
                        keySignature = firstBar.masterBar.keySignature,
                        useBassClef = bass,
                        startX = MARGIN_X + 21f * xScale,
                        notationMid = mid,
                        stepX = 5.8f * xScale,
                    )
                }
            }
        }

        val tabMidY = (tabTop + tabBottom) / 2f
        val letters = listOf("T", "A", "B")
        for (i in letters.indices) {
            val ly = tabMidY - 7f + i * 9f
            canvas.drawText(
                x = MARGIN_X + 7.5f * xScale,
                baselineY = ly,
                text = letters[i],
                fontSize = 7.5f,
                bold = true,
                color = COLOR_MUTED,
                anchor = TextAnchor.CENTER,
            )
        }
    }

    private fun drawTrebleClef(canvas: ScoreCanvas, cx: Float, notationMid: Float) {
        val step = NOTATION_STEP
        val gLineY = notationMid + 2f * step
        canvas.drawCubicCurve(
            x0 = cx + 1.2f, y0 = notationMid - 5.2f * step,
            c1x = cx + 5.0f, c1y = notationMid - 3.2f * step,
            c2x = cx - 3.4f, c2y = notationMid - 0.8f * step,
            x1 = cx + 0.8f, y1 = notationMid + 5.2f * step,
            color = COLOR_TEXT,
            strokeWidth = 1.2f,
        )
        canvas.drawCubicCurve(
            x0 = cx + 0.8f, y0 = notationMid + 5.2f * step,
            c1x = cx + 1.2f, c1y = notationMid + 6.6f * step,
            c2x = cx - 3.0f, c2y = notationMid + 6.6f * step,
            x1 = cx - 3.0f, y1 = notationMid + 5.0f * step,
            color = COLOR_TEXT,
            strokeWidth = 1.2f,
        )
        canvas.drawCubicCurve(
            x0 = cx + 0.6f, y0 = gLineY + 1.8f * step,
            c1x = cx - 4.8f, c1y = gLineY + 1.8f * step,
            c2x = cx - 4.8f, c2y = gLineY - 2.2f * step,
            x1 = cx + 0.4f, y1 = gLineY - 2.2f * step,
            color = COLOR_TEXT,
            strokeWidth = 1.2f,
        )
        canvas.drawCubicCurve(
            x0 = cx + 0.4f, y0 = gLineY - 2.2f * step,
            c1x = cx + 4.4f, c1y = gLineY - 2.2f * step,
            c2x = cx + 4.4f, c2y = gLineY + 1.6f * step,
            x1 = cx + 0.4f, y1 = gLineY + 1.6f * step,
            color = COLOR_TEXT,
            strokeWidth = 1.2f,
        )
    }

    /** The small 8 under a clef whose notes sound an octave lower than written. */
    private fun drawOctaveSign(canvas: ScoreCanvas, cx: Float, notationMid: Float, bassClef: Boolean) {
        val baselineY = notationMid + (if (bassClef) OCTAVE_SIGN_BASS_STEPS else OCTAVE_SIGN_TREBLE_STEPS) * NOTATION_STEP
        canvas.drawText(cx, baselineY, "8", OCTAVE_SIGN_FONT, bold = true, color = COLOR_TEXT, anchor = TextAnchor.CENTER)
    }

    private fun drawBassClef(canvas: ScoreCanvas, cx: Float, notationMid: Float) {
        val step = NOTATION_STEP
        val fLineY = notationMid - 2f * step
        canvas.drawCubicCurve(
            x0 = cx - 3.2f, y0 = fLineY,
            c1x = cx - 3.2f, c1y = fLineY - 2.6f * step,
            c2x = cx + 4.0f, c2y = fLineY - 2.6f * step,
            x1 = cx + 4.0f, y1 = fLineY + 0.4f * step,
            color = COLOR_TEXT,
            strokeWidth = 1.3f,
        )
        canvas.drawCubicCurve(
            x0 = cx + 4.0f, y0 = fLineY + 0.4f * step,
            c1x = cx + 4.0f, c1y = fLineY + 3.0f * step,
            c2x = cx - 0.8f, c2y = fLineY + 4.4f * step,
            x1 = cx - 3.2f, y1 = fLineY + 4.8f * step,
            color = COLOR_TEXT,
            strokeWidth = 1.3f,
        )
        canvas.drawCircle(cx - 2.6f, fLineY, 1.4f, fillColor = COLOR_TEXT)
        canvas.drawCircle(cx + 6.2f, fLineY - step, 1.0f, fillColor = COLOR_TEXT)
        canvas.drawCircle(cx + 6.2f, fLineY + step, 1.0f, fillColor = COLOR_TEXT)
    }

    private fun drawKeySignature(
        canvas: ScoreCanvas,
        keySignature: Int,
        useBassClef: Boolean,
        startX: Float,
        notationMid: Float,
        stepX: Float,
    ) {
        val count = abs(keySignature).coerceAtMost(7)
        if (count == 0) return
        val isSharp = keySignature > 0
        val trebleSteps = if (isSharp) listOf(4, 1, 5, 2, -1, 3, 0) else listOf(0, 3, -1, 2, -2, 1, -3)
        val shift = if (useBassClef) -2 else 0
        val symbol = if (isSharp) "#" else "b"
        for (i in 0 until count) {
            val step = trebleSteps[i] + shift
            val y = notationMid - step * NOTATION_STEP + 2.8f
            canvas.drawText(
                x = startX + i * stepX,
                baselineY = y,
                text = symbol,
                fontSize = 8.5f,
                bold = true,
                color = COLOR_TEXT,
            )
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
            canvas.drawText(x, notationTop + 11.5f, numStr, 11.5f, bold = true, color = COLOR_TEXT, anchor = TextAnchor.CENTER)
            canvas.drawText(x, notationMid + 11.5f, denStr, 11.5f, bold = true, color = COLOR_TEXT, anchor = TextAnchor.CENTER)
        } else {
            val tabMid = (tabTop + tabBottom) / 2f
            canvas.drawText(x, tabMid - 2f, numStr, 11.5f, bold = true, color = COLOR_TEXT, anchor = TextAnchor.CENTER)
            canvas.drawText(x, tabMid + 10f, denStr, 11.5f, bold = true, color = COLOR_TEXT, anchor = TextAnchor.CENTER)
        }
    }

    private fun drawBarHeader(
        canvas: ScoreCanvas,
        bar: BarLayout,
        prevMasterBar: MasterBar?,
        isFirstInSystem: Boolean,
        showStandardNotation: Boolean,
        useBassClef: Boolean,
        xScale: Float,
        barX: Float,
        barEndX: Float,
        staffTop: Float,
        notationTop: Float,
        notationMid: Float,
        bassTop: Float?,
        tabTop: Float,
        tabBottom: Float,
    ) {
        canvas.drawText(
            x = barX + 2f,
            baselineY = staffTop - 5f,
            text = "${bar.barIndex + 1}",
            fontSize = 7f,
            color = COLOR_MUTED,
        )

        val marker = bar.masterBar.marker?.title
        if (!marker.isNullOrBlank()) {
            canvas.drawText(
                x = barX + 18f,
                baselineY = staffTop - 15f,
                text = marker.take(28),
                fontSize = 8f,
                bold = true,
                color = COLOR_ACCENT,
            )
        }

        if (bar.masterBar.directions.isNotEmpty()) {
            var leftDirX = barX + 2f
            var rightDirX = barEndX - 2f
            val dirBaselineY = staffTop - 24f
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
                val bracketY = staffTop - 16f
                canvas.drawLine(barX, bracketY, barX, bracketY + 7f, COLOR_BARLINE, 0.9f)
                canvas.drawLine(barX, bracketY, max(barX + 10f, barEndX - 3f), bracketY, COLOR_BARLINE, 0.9f)
                canvas.drawText(barX + 3f, bracketY + 7f, endings, 7.5f, bold = true, color = COLOR_TEXT)
            }
        }

        val tsChanged = bar.masterBar.showsTimeSignatureAfter(prevMasterBar)
        val keyChanged = prevMasterBar != null && prevMasterBar.keySignature != bar.masterBar.keySignature
        val keyAccCount = abs(bar.masterBar.keySignature).coerceAtMost(7)

        if (!isFirstInSystem && keyChanged && showStandardNotation && keyAccCount > 0) {
            for ((mid, bass) in listOfNotNull(notationMid to useBassClef, bassTop?.let { it + 4f * NOTATION_STEP to true })) {
                drawKeySignature(
                    canvas = canvas,
                    keySignature = bar.masterBar.keySignature,
                    useBassClef = bass,
                    startX = barX + 5f * xScale,
                    notationMid = mid,
                    stepX = 5.8f * xScale,
                )
            }
        }

        if (tsChanged) {
            val tsX = if (isFirstInSystem) {
                barX + (30f + keyAccCount * 6f + 8f) * xScale
            } else {
                barX + (12f + (if (keyChanged) keyAccCount * 6f else 0f)) * xScale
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
                    x = barEndX - 2f,
                    baselineY = marksTop - 5f,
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
                stemUp = if (fixedStems) upper else null,
                restMids = voice.beats.map { bl -> if (shared) notationMid - restStep(voice, bl, voices) * NOTATION_STEP else notationMid },
                centers = voice.beats.map { barOriginX + it.xInBar * xScale + 4.5f * xScale },
                shifts = voice.beats.map { bl ->
                    if (bl.plays() && lowerVoices.any { startTogether(it, bl, xScale) && headsClash(it, bl) }) HEAD_RX * 1.55f else 0f
                },
            )
            drawStaffVoice(canvas, drawn, notationMid)
        }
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
        }.flatMap { it.notes }.map { it.stavePitch.staffStep }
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
            when (abs(na.stavePitch.staffStep - nb.stavePitch.staffStep)) {
                0 -> a.isHollow != b.isHollow || a.beat.dotCount != b.beat.dotCount || na.note.isDead != nb.note.isDead
                1 -> true
                else -> false
            }
        }
    }

    private fun drawStaffVoice(canvas: ScoreCanvas, voice: StaffVoice, notationMid: Float) {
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
                    canvas.drawCircle(cx + 5.5f + dotIdx * 3f, restMid - NOTATION_STEP, 1.1f, fillColor = COLOR_TEXT)
                }
                continue
            }
            if (beat.isEmpty || bl.notes.isEmpty()) continue

            val accidentalX = voice.centers[bl.beatIndex] - 8.5f
            val sortedNotes = bl.notes.sortedBy { it.stavePitch.staffStep }

            val minStep = sortedNotes.first().stavePitch.staffStep.coerceIn(-20, 20)
            val maxStep = sortedNotes.last().stavePitch.staffStep.coerceIn(-20, 20)
            if (maxStep >= 6) {
                for (step in 6..maxStep step 2) {
                    val ly = notationMid - step * NOTATION_STEP
                    canvas.drawLine(cx - 5.5f, ly, cx + 5.5f, ly, COLOR_LINE, 0.75f)
                }
            }
            if (minStep <= -6) {
                for (step in -6 downTo minStep step 2) {
                    val ly = notationMid - step * NOTATION_STEP
                    canvas.drawLine(cx - 5.5f, ly, cx + 5.5f, ly, COLOR_LINE, 0.75f)
                }
            }

            var prevStep: Int? = null
            var prevOffset = false
            for (nl in sortedNotes) {
                val step = nl.stavePitch.staffStep.coerceIn(-22, 22)
                val nudgeRight = prevStep != null && abs(step - prevStep) == 1 && !prevOffset
                prevStep = step
                prevOffset = nudgeRight

                val nx = if (nudgeRight) cx + HEAD_RX * 1.55f else cx
                val ny = notationMid - step * NOTATION_STEP
                val noteColor = if (nl.note.isGhost) COLOR_MUTED else COLOR_TEXT

                when (nl.stavePitch.accidental) {
                    1 -> canvas.drawText(accidentalX, ny + 2.5f, "#", 7.5f, bold = true, color = noteColor)
                    -1 -> canvas.drawText(accidentalX, ny + 2.5f, "b", 7.5f, bold = true, color = noteColor)
                    2 -> canvas.drawText(accidentalX, ny + 2.5f, "n", 7.5f, bold = true, color = noteColor)
                }

                if (nl.note.isDead) {
                    val r = 2.4f
                    canvas.drawLine(nx - r, ny - r, nx + r, ny + r, noteColor, 1.0f)
                    canvas.drawLine(nx - r, ny + r, nx + r, ny - r, noteColor, 1.0f)
                } else if (bl.isHollow) {
                    canvas.drawTiltedOval(
                        cx = nx,
                        cy = ny,
                        rx = HEAD_RX,
                        ry = HEAD_RY,
                        angleDeg = -18f,
                        fillColor = COLOR_BG,
                        strokeColor = noteColor,
                        strokeWidth = 1.1f,
                    )
                } else {
                    canvas.drawTiltedOval(
                        cx = nx,
                        cy = ny,
                        rx = HEAD_RX,
                        ry = HEAD_RY,
                        angleDeg = -18f,
                        fillColor = noteColor,
                    )
                }

                for (dotIdx in 0 until beat.dotCount) {
                    val dotY = if (step % 2 == 0) ny - NOTATION_STEP * 0.7f else ny
                    canvas.drawCircle(nx + HEAD_RX + 2.5f + dotIdx * 3f, dotY, 1.1f, fillColor = noteColor)
                }
            }

            if (bl.beatIndex !in beamedBeatIndices && beat.duration != Duration.WHOLE) {
                val avgStep = sortedNotes.map { it.stavePitch.staffStep }.average().toFloat()
                val stemUp = voice.stemUp ?: (avgStep < 0f)
                val stemX = if (stemUp) cx + HEAD_RX - 0.5f else cx - HEAD_RX + 0.5f
                val yMin = notationMid - maxStep * NOTATION_STEP
                val yMax = notationMid - minStep * NOTATION_STEP
                val stemLen = 16.5f
                val tipY = if (stemUp) yMin - stemLen else yMax + stemLen
                val baseY = if (stemUp) yMax else yMin
                canvas.drawLine(stemX, baseY, stemX, tipY, COLOR_TEXT, 0.9f)

                val flags = ScoreLayoutEngine.beamCountForDuration(beat.duration)
                if (flags > 0) {
                    val dir = if (stemUp) 1f else -1f
                    for (i in 0 until flags) {
                        val fy = tipY + i * 3.0f * dir
                        canvas.drawQuadCurve(
                            x0 = stemX,
                            y0 = fy,
                            cx = stemX + 4.8f,
                            cy = fy + 2.4f * dir,
                            x1 = stemX + 3.6f,
                            y1 = fy + 6.4f * dir,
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
    }

    private fun beamedBeats(voice: StaffVoice, group: BeamGroup): List<BeatLayout> =
        (group.startBeatIndex..group.endBeatIndex)
            .mapNotNull { voice.beats.getOrNull(it) }
            .filter { it.notes.isNotEmpty() && !it.beat.isRest }

    private fun drawNotationBeamGroup(canvas: ScoreCanvas, voice: StaffVoice, group: BeamGroup, notationMid: Float) {
        val beatsInGroup = beamedBeats(voice, group)
        if (beatsInGroup.size < 2) return

        val avgStep = beatsInGroup.flatMap { it.notes }.map { it.stavePitch.staffStep }.average().toFloat()
        val stemUp = voice.stemUp ?: (avgStep < 0f)
        val stemOffset = if (stemUp) HEAD_RX - 0.5f else -HEAD_RX + 0.5f

        val firstBeat = beatsInGroup.first()
        val lastBeat = beatsInGroup.last()
        val firstAvg = firstBeat.notes.map { it.stavePitch.staffStep }.average().toFloat()
        val lastAvg = lastBeat.notes.map { it.stavePitch.staffStep }.average().toFloat()
        val rawSlope = ((firstAvg - lastAvg) * NOTATION_STEP * 0.35f).coerceIn(-5f, 5f)

        val x0 = voice.headX(firstBeat) + stemOffset
        val x1 = voice.headX(lastBeat) + stemOffset
        val dx = (x1 - x0).coerceAtLeast(1f)

        val minStemLen = 15f
        var beamY0 = if (stemUp) Float.POSITIVE_INFINITY else Float.NEGATIVE_INFINITY
        for (bl in beatsInGroup) {
            val bx = voice.headX(bl) + stemOffset
            val t = (bx - x0) / dx
            val slopeAtB = rawSlope * t
            val minNoteY = notationMid - bl.notes.maxOf { it.stavePitch.staffStep.coerceIn(-22, 22) } * NOTATION_STEP
            val maxNoteY = notationMid - bl.notes.minOf { it.stavePitch.staffStep.coerceIn(-22, 22) } * NOTATION_STEP
            beamY0 = if (stemUp) {
                min(beamY0, minNoteY - minStemLen - slopeAtB)
            } else {
                max(beamY0, maxNoteY + minStemLen - slopeAtB)
            }
        }
        val beamY1 = beamY0 + rawSlope

        for (bl in beatsInGroup) {
            val bx = voice.headX(bl) + stemOffset
            val t = (bx - x0) / dx
            val by = beamY0 + (beamY1 - beamY0) * t
            val startY = if (stemUp) {
                notationMid - bl.notes.minOf { it.stavePitch.staffStep.coerceIn(-22, 22) } * NOTATION_STEP
            } else {
                notationMid - bl.notes.maxOf { it.stavePitch.staffStep.coerceIn(-22, 22) } * NOTATION_STEP
            }
            canvas.drawLine(bx, startY, bx, by, COLOR_TEXT, 0.9f)
        }

        val beamThickness = 2.1f
        val beamSpacing = 3.2f
        val dir = if (stemUp) 1f else -1f
        canvas.drawLine(x0, beamY0, x1, beamY1, COLOR_TEXT, beamThickness)

        for (level in 2..group.maxBeams) {
            val yShift = (level - 1) * beamSpacing * dir
            var runStart: Int? = null
            for (idx in beatsInGroup.indices) {
                val bc = ScoreLayoutEngine.beamCountForDuration(beatsInGroup[idx].beat.duration)
                if (bc >= level) {
                    if (runStart == null) runStart = idx
                } else if (runStart != null) {
                    drawNotationSubBeam(
                        canvas, voice, beatsInGroup, runStart, idx - 1,
                        x0, dx, beamY0, beamY1, yShift, stemOffset, beamThickness * 0.85f,
                    )
                    runStart = null
                }
            }
            if (runStart != null) {
                drawNotationSubBeam(
                    canvas, voice, beatsInGroup, runStart, beatsInGroup.lastIndex,
                    x0, dx, beamY0, beamY1, yShift, stemOffset, beamThickness * 0.85f,
                )
            }
        }
    }

    private fun drawNotationSubBeam(
        canvas: ScoreCanvas,
        voice: StaffVoice,
        beatsInGroup: List<BeatLayout>,
        startIdx: Int,
        endIdx: Int,
        x0: Float,
        dx: Float,
        beamY0: Float,
        beamY1: Float,
        yShift: Float,
        stemOffset: Float,
        thickness: Float,
    ) {
        val sx = voice.headX(beatsInGroup[startIdx]) + stemOffset
        val ex = if (endIdx > startIdx) {
            voice.headX(beatsInGroup[endIdx]) + stemOffset
        } else if (startIdx == 0) {
            sx + 5.5f
        } else {
            sx - 5.5f
        }
        val sy = beamY0 + (beamY1 - beamY0) * ((sx - x0) / dx) + yShift
        val ey = beamY0 + (beamY1 - beamY0) * ((ex - x0) / dx) + yShift
        canvas.drawLine(sx, sy, ex, ey, COLOR_TEXT, thickness)
    }

    private fun drawStandardRest(
        canvas: ScoreCanvas,
        duration: Duration,
        cx: Float,
        notationMid: Float,
    ) {
        when (duration) {
            Duration.WHOLE -> canvas.drawRect(cx - 3.5f, notationMid - 2f * NOTATION_STEP, 7f, 2.6f, fillColor = COLOR_TEXT)
            Duration.HALF -> canvas.drawRect(cx - 3.5f, notationMid - 2.6f, 7f, 2.6f, fillColor = COLOR_TEXT)
            Duration.QUARTER -> {
                canvas.drawLine(cx - 1.5f, notationMid - 5.5f, cx + 2.0f, notationMid - 2.0f, COLOR_TEXT, 1.3f)
                canvas.drawLine(cx + 2.0f, notationMid - 2.0f, cx - 1.5f, notationMid + 1.2f, COLOR_TEXT, 1.3f)
                canvas.drawLine(cx - 1.5f, notationMid + 1.2f, cx + 1.5f, notationMid + 4.2f, COLOR_TEXT, 1.3f)
                canvas.drawQuadCurve(cx + 1.5f, notationMid + 4.2f, cx - 2.0f, notationMid + 4.0f, cx - 0.8f, notationMid + 6.4f, COLOR_TEXT, 1.3f)
            }
            else -> {
                val hooks = ScoreLayoutEngine.beamCountForDuration(duration).coerceAtLeast(1)
                val topY = notationMid - 4f
                val botY = notationMid + 5f
                canvas.drawLine(cx + 1.6f, topY, cx - 1.6f, botY, COLOR_TEXT, 1.1f)
                for (i in 0 until hooks) {
                    val hy = topY + i * 2.8f
                    val hx = cx + 1.6f - i * 0.9f
                    canvas.drawCircle(hx - 2.0f, hy + 0.4f, 1.3f, fillColor = COLOR_TEXT)
                    canvas.drawLine(hx - 2.0f, hy + 0.8f, hx, hy, COLOR_TEXT, 1.0f)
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
        staffTop: Float,
        tabTop: Float,
        tabBottom: Float,
    ) {
        val barOriginX = MARGIN_X + bar.x * xScale
        val voices = bar.voices()
        // Voice 1 has the rhythm marks; when it plays nothing, the lowest voice that does.
        val rhythm = voices.firstOrNull { it.plays() } ?: voices.first()
        for (voice in voices) {
            for (bl in voice.beats) {
                if (voice.voiceIndex == 0) {
                    drawTabBeatTexts(canvas, bl, barOriginX + bl.xInBar * xScale, staffTop)
                } else if (!bl.plays()) {
                    continue
                }
                drawTabBeat(canvas, voice.voiceIndex, bl, systemBars, idxInSys, xScale, stringCount, staffTop, tabTop, tabBottom)
                if (voice.voiceIndex == rhythm.voiceIndex && bl.plays()) {
                    drawTabStem(canvas, voice, bl, barOriginX + bl.xInBar * xScale + 4.5f * xScale, tabBottom)
                }
            }
        }

        drawTabBeamGroups(canvas, rhythm, barOriginX, xScale, tabBottom)
        drawTupletBrackets(canvas, rhythm, barOriginX, xScale, tabBottom + 25f)
    }

    /** Chord name or text, and tempo, above a beat. */
    private fun drawTabBeatTexts(canvas: ScoreCanvas, bl: BeatLayout, beatX: Float, staffTop: Float) {
        val beat = bl.beat
        val chordOrText = beat.chordName?.takeIf { it.isNotBlank() } ?: beat.text?.takeIf { it.isNotBlank() }
        if (chordOrText != null) {
            canvas.drawText(
                x = beatX,
                baselineY = staffTop - 13f,
                text = chordOrText.take(16),
                fontSize = 8f,
                bold = true,
                color = COLOR_TEXT,
            )
        }

        val tempoBpm = beat.automation?.tempoBpm
        if (tempoBpm != null && tempoBpm > 0) {
            val tempoBaselineY = if (chordOrText != null) staffTop - 22f else staffTop - 13f
            canvas.drawText(
                x = beatX,
                baselineY = tempoBaselineY,
                text = "$tempoBpm bpm",
                fontSize = 7.2f,
                bold = true,
                color = COLOR_ACCENT,
            )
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
        staffTop: Float,
        tabTop: Float,
        tabBottom: Float,
    ) {
        val bar = systemBars[idxInSys]
        val barOriginX = MARGIN_X + bar.x * xScale
        val beat = bl.beat
        val beatX = barOriginX + bl.xInBar * xScale
        val beatCenterX = beatX + 4.5f * xScale

        val hasPalmMute = bl.notes.any { it.note.effects.palmMute }
        val hasVibrato = beat.effects.vibrato || bl.notes.any { it.note.effects.vibrato }
        if (hasPalmMute) {
            canvas.drawText(beatX, staffTop - 4f, "P.M.", 6.5f, bold = true, color = COLOR_ARTICULATION)
        }
        if (hasVibrato) {
            val vibY = staffTop - (if (hasPalmMute) 10.5f else 4.5f)
            drawVibratoWave(canvas, beatX, beatX + max(11f, bl.width * xScale * 0.7f), vibY)
        }

        if (beat.isRest) {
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

        val fontSize = 7.8f
        for (nl in bl.notes) {
            val note = nl.note
            if (note.string !in 1..stringCount) continue
            val ny = tabTop + (note.string - 1) * TAB_LINE_SPACING
            val label = formatTabNoteLabel(note)
            val labelW = estimateTextWidth(label, fontSize, bold = true)
            val maskW = labelW + 2.8f
            val maskH = 7.4f
            val noteColor = if (note.isGhost) COLOR_MUTED else COLOR_TEXT
            val noteCenterX = beatCenterX + tabShift(bar, voiceIndex, bl, note, xScale)

            // The same number in a lower voice is already there.
            if (lowerVoiceNote(bar, voiceIndex, bl, note.string, xScale)?.fret != note.fret) {
                canvas.drawRect(
                    x = noteCenterX - maskW / 2f,
                    y = ny - maskH / 2f,
                    width = maskW,
                    height = maskH,
                    fillColor = COLOR_BG,
                )
                canvas.drawText(
                    x = noteCenterX,
                    baselineY = ny + 2.7f,
                    text = label,
                    fontSize = fontSize,
                    bold = true,
                    color = noteColor,
                    anchor = TextAnchor.CENTER,
                )
            }

            val noteRightX = noteCenterX + labelW / 2f + 1.5f
            if (note.effects.bendPoints.isNotEmpty()) {
                drawBend(canvas, note, noteRightX, ny)
            }

            if (note.effects.slideTypes.isNotEmpty()) {
                drawSlide(canvas, note, bl, bar, voiceIndex, barOriginX, xScale, noteRightX, ny)
            }

            if (note.isTied) {
                val prevX = findAdjacentBeatNote(systemBars, idxInSys, voiceIndex, bl.beatIndex, note.string, forward = false, xScale = xScale)?.second
                val targetY = ny - 3.2f
                if (prevX != null) {
                    canvas.drawQuadCurve(prevX + 3.2f, targetY, (prevX + noteCenterX) / 2f, targetY - 4.5f, noteCenterX - 3.2f, targetY, COLOR_ARTICULATION, 0.85f)
                } else {
                    canvas.drawQuadCurve(noteCenterX - 10f, targetY - 2f, noteCenterX - 6f, targetY - 4.5f, noteCenterX - 3.2f, targetY, COLOR_ARTICULATION, 0.85f)
                }
            }

            if (note.effects.hammerOnPullOff) {
                val nextNote = findAdjacentBeatNote(systemBars, idxInSys, voiceIndex, bl.beatIndex, note.string, forward = true, xScale = xScale)
                val arcY = ny - 3.5f
                val endX = nextNote?.second?.minus(3.2f) ?: (noteCenterX + 12f)
                val midX = (noteCenterX + 3.2f + endX) / 2f
                canvas.drawQuadCurve(noteCenterX + 3.2f, arcY, midX, arcY - 5f, endX, arcY, COLOR_ACCENT, 0.85f)
                val hopoLabel = when {
                    nextNote == null -> "H/P"
                    nextNote.first.fret > note.fret -> "H"
                    nextNote.first.fret < note.fret -> "P"
                    else -> "H/P"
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
                var runStart: Int? = null
                for (idx in beats.indices) {
                    val bc = ScoreLayoutEngine.beamCountForDuration(beats[idx].beat.duration)
                    if (bc >= level) {
                        if (runStart == null) runStart = idx
                    } else if (runStart != null) {
                        val sx = barOriginX + beats[runStart].xInBar * xScale + 4.5f * xScale
                        val ex = if (idx - 1 > runStart) {
                            barOriginX + beats[idx - 1].xInBar * xScale + 4.5f * xScale
                        } else if (runStart == 0) {
                            sx + 5.5f
                        } else {
                            sx - 5.5f
                        }
                        canvas.drawLine(sx, ly, ex, ly, COLOR_TEXT, beamThickness * 0.85f)
                        runStart = null
                    }
                }
                if (runStart != null) {
                    val sx = barOriginX + beats[runStart].xInBar * xScale + 4.5f * xScale
                    val ex = if (beats.lastIndex > runStart) {
                        barOriginX + beats.last().xInBar * xScale + 4.5f * xScale
                    } else if (runStart == 0) {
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
            if (x2 <= x1) continue
            val midX = (x1 + x2) / 2f
            val label = span.enters.toString()
            val gapHalf = estimateTextWidth(label, 6.5f) / 2f + 2f

            canvas.drawLine(x1, y - 3f, x1, y, COLOR_MUTED, 0.75f)
            canvas.drawLine(x2, y - 3f, x2, y, COLOR_MUTED, 0.75f)
            if (midX - gapHalf > x1) {
                canvas.drawLine(x1, y, midX - gapHalf, y, COLOR_MUTED, 0.75f)
            }
            if (x2 > midX + gapHalf) {
                canvas.drawLine(midX + gapHalf, y, x2, y, COLOR_MUTED, 0.75f)
            }
            canvas.drawText(midX, y + 2.2f, label, 6.5f, bold = true, color = COLOR_MUTED, anchor = TextAnchor.CENTER)
        }
    }

    private fun drawBend(canvas: ScoreCanvas, note: Note, startX: Float, startY: Float) {
        val maxVal = note.effects.bendPoints.maxOfOrNull { it.value } ?: 100
        val label = formatBendValue(maxVal)
        val endX = startX + 7.5f
        val endY = startY - 9f
        canvas.drawQuadCurve(startX, startY, startX + 6.8f, startY - 0.8f, endX, endY, COLOR_BEND, 0.95f)
        canvas.drawLine(endX, endY, endX - 2.0f, endY + 2.5f, COLOR_BEND, 0.95f)
        canvas.drawLine(endX, endY, endX + 2.0f, endY + 2.5f, COLOR_BEND, 0.95f)
        canvas.drawText(endX, endY - 1.5f, label, 6.0f, bold = true, color = COLOR_BEND, anchor = TextAnchor.CENTER)
    }

    private fun drawSlide(
        canvas: ScoreCanvas,
        note: Note,
        bl: BeatLayout,
        bar: BarLayout,
        voiceIndex: Int,
        barOriginX: Float,
        xScale: Float,
        noteRightX: Float,
        ny: Float,
    ) {
        val types = note.effects.slideTypes
        val isConnecting = SlideType.SHIFT in types || SlideType.LEGATO in types
        val nextBeat = bar.beatsOf(voiceIndex).getOrNull(bl.beatIndex + 1)
        val nextNote = nextBeat?.notes?.firstOrNull { it.note.string == note.string }

        if (isConnecting && nextBeat != null && nextNote != null) {
            val nextW = estimateTextWidth(formatTabNoteLabel(nextNote.note), 7.8f, bold = true)
            val nextShift = tabShift(bar, voiceIndex, nextBeat, nextNote.note, xScale)
            val endX = (barOriginX + nextBeat.xInBar * xScale + 4.5f * xScale + nextShift - nextW / 2f - 1.5f).coerceAtLeast(noteRightX + 3f)
            val deltaY = when {
                nextNote.note.fret > note.fret -> -2.8f
                nextNote.note.fret < note.fret -> 2.8f
                else -> 0f
            }
            canvas.drawLine(noteRightX, ny - deltaY * 0.5f, endX, ny + deltaY * 0.5f, COLOR_ARTICULATION, 0.95f)
        } else {
            val slope = if (SlideType.OUT_UP in types || SlideType.IN_BELOW in types) -3f else 3f
            val offsetX = if (SlideType.IN_BELOW in types || SlideType.IN_ABOVE in types) -10f else 1.5f
            val sx = noteRightX + offsetX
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

    /** The note a lower voice has on [string] when [bl] of voice [voiceIndex] starts. */
    private fun lowerVoiceNote(bar: BarLayout, voiceIndex: Int, bl: BeatLayout, string: Int, xScale: Float): Note? =
        bar.voices().filter { it.voiceIndex < voiceIndex }.flatMap { it.beats }
            .filter { it.plays() && startTogether(it, bl, xScale) }
            .firstNotNullOfOrNull { lower -> lower.notes.firstOrNull { it.note.string == string }?.note }

    /** How far the number of [note] stands right of its beat to clear a lower voice's on the same string. */
    private fun tabShift(bar: BarLayout, voiceIndex: Int, bl: BeatLayout, note: Note, xScale: Float): Float {
        val lower = lowerVoiceNote(bar, voiceIndex, bl, note.string, xScale)
        if (lower == null || lower.fret == note.fret) return 0f
        val widths = estimateTextWidth(formatTabNoteLabel(lower), 7.8f, bold = true) + estimateTextWidth(formatTabNoteLabel(note), 7.8f, bold = true)
        return maxOf(TAB_VOICE_SHIFT, widths / 2f + 1.6f)
    }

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
