package com.guitarcraft.export

import com.guitarcraft.app.DYNAMICS_ROW
import com.guitarcraft.app.FRET_SHIFT
import com.guitarcraft.app.StaffVoice
import com.guitarcraft.app.adjacentBeat
import com.guitarcraft.app.haveDynamics
import com.guitarcraft.app.mapBeats
import com.guitarcraft.app.notationRise
import com.guitarcraft.app.placeFret
import com.guitarcraft.app.rhythmVoice
import com.guitarcraft.app.staffVoices
import com.guitarcraft.app.tabDrop
import com.guitarcraft.app.tabBeats
import com.guitarcraft.layout.BarLayout
import com.guitarcraft.layout.BeamGroup
import com.guitarcraft.layout.BeatLayout
import com.guitarcraft.layout.MultirestGroup
import com.guitarcraft.layout.MultirestGrouper
import com.guitarcraft.layout.PercussionMap
import com.guitarcraft.layout.PercussionNoteHead
import com.guitarcraft.layout.ScoreLayout
import com.guitarcraft.layout.ScoreLayoutEngine
import com.guitarcraft.layout.SystemLayout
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
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

expect object ScorePngExporter {
    fun exportPng(
        score: Score,
        trackIndex: Int = 0,
        includeStandardNotation: Boolean = true,
    ): ByteArray
}

internal enum class PngTextAnchor {
    LEFT,
    CENTER,
    RIGHT,
}

internal interface PngDrawCanvas {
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

    fun drawPolygon(
        xs: FloatArray,
        ys: FloatArray,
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
        monospace: Boolean = false,
        color: Int = 0x111827,
        anchor: PngTextAnchor = PngTextAnchor.LEFT,
    )

    fun measureTextWidth(
        text: String,
        fontSize: Float,
        bold: Boolean = false,
        monospace: Boolean = false,
    ): Float
}

internal data class PngPlacedSystem(
    val systemIndex: Int,
    val yTop: Float,
    val aboveSpace: Float,
    val height: Float,
    val bars: List<BarLayout>,
    val width: Float,
    val xScale: Float,
    /** How far the marks above the staff move up over notes that rise above it (also in [aboveSpace]). */
    val rise: Float = 0f,
    /** How far the tablature moves down to stay clear of low notation. */
    val drop: Float = 0f,
)

internal data class PngScoreDocument(
    val widthPx: Int,
    val heightPx: Int,
    val pixelScale: Float,
    val title: String,
    val artist: String,
    val album: String,
    val trackInfoLine: String,
    val headerBottomY: Float,
    val score: Score,
    val track: Track?,
    val scoreLayout: ScoreLayout?,
    val multirestGroups: Map<Int, MultirestGroup>,
    val tabStringCount: Int,
    val showStandardNotation: Boolean,
    val systems: List<PngPlacedSystem>,
    /** Piano grand staff: a second (bass) notation staff below the treble one. */
    val grandStaff: Boolean = false,
    /** Dynamic marks by bar index and beat index of voice 1. */
    val dynamics: Map<Pair<Int, Int>, String> = emptyMap(),
)

internal object ScorePngRenderer {
    const val IMAGE_WIDTH_PX = 2200
    const val MAX_IMAGE_HEIGHT_PX = 16384
    const val PIXEL_SCALE = 2.0f
    const val LOGICAL_WIDTH = IMAGE_WIDTH_PX / PIXEL_SCALE // 1100f
    const val MARGIN_X = 60f
    const val CONTENT_WIDTH = LOGICAL_WIDTH - MARGIN_X * 2f // 980f

    private const val COLOR_BG = 0xFFFFFF
    private const val COLOR_TEXT = 0x111827
    private const val COLOR_MUTED = 0x4B5563
    private const val COLOR_LINE = 0x6B7280
    private const val COLOR_BARLINE = 0x374151
    private const val COLOR_ACCENT = 0x1D4ED8
    private const val COLOR_BADGE_BG = 0xEFF6FF
    private const val COLOR_BEND = 0xB45309
    private const val COLOR_ARTICULATION = 0x1F2937
    private const val COLOR_RULE = 0xD1D5DB

    private const val NOTATION_STEP = 3.2f
    private const val NOTATION_HEIGHT = NOTATION_STEP * 8f

    /** The 8 under an octave clef: font size and baseline below the staff middle, in staff steps. */
    private const val CLEF_8_FONT_SIZE = 7f
    private const val CLEF_8_TREBLE_STEPS = 9.0f
    private const val CLEF_8_BASS_STEPS = 6.2f

    /** Length of an un-beamed stem. */
    private const val STEM_LEN = 16.5f
    private const val NOTATION_TO_TAB_GAP = 22f
    private const val TAB_LINE_SPACING = 8.5f
    private const val GRAND_STAFF_GAP = 16f
    private const val BELOW_SPACE = 38f

    fun prepareDocument(
        score: Score,
        trackIndex: Int,
        includeStandardNotation: Boolean,
    ): PngScoreDocument {
        val track = score.tracks.getOrNull(trackIndex) ?: score.tracks.firstOrNull()
        val dynamics = track?.let { dynamicMarks(it) }.orEmpty()
        val title = score.title.trim().ifEmpty { "Untitled Score" }
        val artist = score.artist.trim()
        val album = score.album.trim()
        val tabStringCount = if (track != null && track.strings.isNotEmpty()) track.strings.size else 6

        val trackInfoLine = if (track == null) {
            "Tempo: ${score.tempo} BPM"
        } else {
            val tName = track.name.trim().ifEmpty { "Track ${track.index + 1}" }
            "$tName  |  ${formatTuning(track)}  |  ${score.tempo} BPM"
        }

        val rawLayout = if (track != null) {
            ScoreLayoutEngine(maxSystemWidth = CONTENT_WIDTH).layout(score, track)
        } else {
            null
        }
        val multirestGroups = if (track != null) {
            MultirestGrouper.groupEmptyBars(score, track)
        } else {
            emptyMap()
        }
        val scoreLayout = if (rawLayout != null) {
            collapseMultirestLayout(rawLayout, multirestGroups, CONTENT_WIDTH)
        } else {
            null
        }

        var headerY = 46f
        if (artist.isNotEmpty()) headerY += 15f
        if (album.isNotEmpty()) headerY += 13f
        val infoY = headerY + 2f
        val headerBottomY = infoY + 8f

        var cursorY = headerBottomY + 18f
        val tabHeight = (tabStringCount - 1) * TAB_LINE_SPACING
        val grandStaff = includeStandardNotation && scoreLayout?.grandStaff == true
        val notationBlock = when {
            !includeStandardNotation -> 0f
            grandStaff -> 2 * NOTATION_HEIGHT + GRAND_STAFF_GAP + NOTATION_TO_TAB_GAP
            else -> NOTATION_HEIGHT + NOTATION_TO_TAB_GAP
        }

        val placedSystems = mutableListOf<PngPlacedSystem>()
        val rawSystems = scoreLayout?.systems.orEmpty()
        for (sys in rawSystems) {
            val hasDirectionsOrTempo = sys.bars.any { bar ->
                bar.masterBar.directions.isNotEmpty() ||
                    bar.beats.any { it.beat.automation?.tempoBpm != null }
            }
            val hasTopDecorations = hasDirectionsOrTempo || sys.bars.any { bar ->
                bar.masterBar.marker != null ||
                    bar.masterBar.alternateEndingMask != 0 ||
                    bar.beats.any { !it.beat.chordName.isNullOrBlank() || !it.beat.text.isNullOrBlank() }
            }
            val rise = if (includeStandardNotation) max(0f, sys.bars.notationRise(NOTATION_STEP, STEM_LEN) - 3f) else 0f
            val drop = if (includeStandardNotation) sys.bars.tabDrop(NOTATION_STEP, STEM_LEN, NOTATION_TO_TAB_GAP, grandStaff) else 0f
            val aboveSpace = rise + when {
                hasDirectionsOrTempo -> 36f
                hasTopDecorations -> 30f
                else -> 22f
            }
            val sysHeight = aboveSpace + notationBlock + drop + tabHeight + BELOW_SPACE +
                (if (sys.bars.haveDynamics(dynamics)) DYNAMICS_ROW else 0f)
            val xScale = if (sys.width > CONTENT_WIDTH && sys.width > 0f) {
                CONTENT_WIDTH / sys.width
            } else {
                1f
            }

            placedSystems.add(
                PngPlacedSystem(
                    systemIndex = sys.systemIndex,
                    yTop = cursorY,
                    aboveSpace = aboveSpace,
                    height = sysHeight,
                    bars = sys.bars,
                    width = sys.width * xScale,
                    xScale = xScale,
                    rise = rise,
                    drop = drop,
                ),
            )
            cursorY += sysHeight
        }

        val logicalHeight = if (placedSystems.isEmpty()) headerBottomY + 64f else cursorY + 24f
        val heightPx = ceil(logicalHeight * PIXEL_SCALE).toInt().coerceIn(240, MAX_IMAGE_HEIGHT_PX)

        return PngScoreDocument(
            widthPx = IMAGE_WIDTH_PX,
            heightPx = heightPx,
            pixelScale = PIXEL_SCALE,
            title = title,
            artist = artist,
            album = album,
            trackInfoLine = trackInfoLine,
            headerBottomY = headerBottomY,
            score = score,
            track = track,
            scoreLayout = scoreLayout,
            multirestGroups = multirestGroups,
            tabStringCount = tabStringCount,
            showStandardNotation = includeStandardNotation,
            systems = placedSystems,
            grandStaff = grandStaff,
            dynamics = dynamics,
        )
    }

    fun render(canvas: PngDrawCanvas, doc: PngScoreDocument) {
        val rightEdge = LOGICAL_WIDTH - MARGIN_X
        val maxLogicalY = doc.heightPx / doc.pixelScale

        // Header
        var y = 44f
        canvas.drawText(MARGIN_X, y, doc.title, fontSize = 18f, bold = true, color = COLOR_TEXT)
        if (doc.artist.isNotEmpty()) {
            y += 15f
            canvas.drawText(MARGIN_X, y, doc.artist, fontSize = 10.5f, color = COLOR_MUTED)
        }
        if (doc.album.isNotEmpty()) {
            y += 13f
            canvas.drawText(MARGIN_X, y, "Album: ${doc.album}", fontSize = 9.2f, color = COLOR_MUTED)
        }
        val infoY = y + 14f
        canvas.drawText(MARGIN_X, infoY, doc.trackInfoLine, fontSize = 8.8f, color = COLOR_MUTED)
        canvas.drawLine(MARGIN_X, doc.headerBottomY, rightEdge, doc.headerBottomY, COLOR_RULE, 0.8f)

        val scoreLayout = doc.scoreLayout
        if (scoreLayout == null || doc.systems.isEmpty()) {
            canvas.drawText(
                x = MARGIN_X,
                baselineY = doc.headerBottomY + 28f,
                text = "No bars to display.",
                fontSize = 10f,
                color = COLOR_MUTED,
            )
            return
        }

        val tabHeight = (doc.tabStringCount - 1) * TAB_LINE_SPACING
        for (sys in doc.systems) {
            if (sys.yTop + sys.height > maxLogicalY) break

            val staffTop = sys.yTop + sys.aboveSpace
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
                notationTop = notationTop,
                notationMid = notationMid,
                bassTop = bassTop,
                tabTop = tabTop,
                tabBottom = tabBottom,
            )
        }
    }

    private fun renderSystem(
        canvas: PngDrawCanvas,
        doc: PngScoreDocument,
        scoreLayout: ScoreLayout,
        sys: PngPlacedSystem,
        staffTop: Float,
        notationTop: Float,
        notationMid: Float,
        bassTop: Float?,
        tabTop: Float,
        tabBottom: Float,
    ) {
        val bassMid = bassTop?.let { it + 4f * NOTATION_STEP }
        val sysEndX = MARGIN_X + sys.width
        val showStd = doc.showStandardNotation

        if (showStd) {
            for (top in listOfNotNull(notationTop, bassTop)) {
                for (line in 0 until 5) {
                    val y = top + line * (NOTATION_STEP * 2f)
                    canvas.drawLine(MARGIN_X, y, sysEndX, y, COLOR_LINE, 0.7f)
                }
            }
            if (bassTop != null) drawBrace(canvas, MARGIN_X - 3f, notationTop, bassTop + NOTATION_HEIGHT)
        }

        for (s in 0 until doc.tabStringCount) {
            val y = tabTop + s * TAB_LINE_SPACING
            canvas.drawLine(MARGIN_X, y, sysEndX, y, COLOR_LINE, 0.75f)
        }

        canvas.drawLine(MARGIN_X, staffTop, MARGIN_X, tabBottom, COLOR_BARLINE, 1.3f)

        drawSystemClefAndTabLabel(
            canvas = canvas,
            scoreLayout = scoreLayout,
            firstBar = sys.bars.firstOrNull(),
            showStandardNotation = showStd,
            xScale = sys.xScale,
            notationMid = notationMid,
            bassMid = bassMid,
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
                isPercussion = scoreLayout.isPercussion,
                useBassClef = scoreLayout.useBassClef,
                xScale = sys.xScale,
                barX = barX,
                barEndX = barEndX,
                staffTop = staffTop,
                rise = sys.rise,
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
                showStandardNotation = showStd,
                barX = barX,
                barEndX = barEndX,
                staffTop = staffTop,
                rise = sys.rise,
                notationMid = notationMid,
                bassMid = bassMid,
                tabTop = tabTop,
                tabBottom = tabBottom,
            )

            val multirestGroup = doc.multirestGroups[bar.barIndex]?.takeIf {
                it.startBarIndex == bar.barIndex && it.count > 1
            }

            if (multirestGroup != null) {
                drawMultirestBar(
                    canvas = canvas,
                    count = multirestGroup.count,
                    bar = bar,
                    prevMasterBar = prevMasterBar,
                    isFirstInSystem = idxInSys == 0,
                    showStandardNotation = showStd,
                    xScale = sys.xScale,
                    barX = barX,
                    barEndX = barEndX,
                    notationTop = notationTop,
                    notationMid = notationMid,
                    bassMid = bassMid,
                    tabTop = tabTop,
                    tabBottom = tabBottom,
                )
            } else {
                if (showStd) {
                    val staves = if (bassMid == null) {
                        listOf(bar to notationMid)
                    } else {
                        listOf(bar.onStaff(false) to notationMid, bar.onStaff(true) to bassMid)
                    }
                    for ((b, mid) in staves) {
                        drawStandardNotationBar(
                            canvas = canvas,
                            track = doc.track,
                            useBassClef = scoreLayout.useBassClef,
                            bar = b,
                            barOriginX = barX,
                            xScale = sys.xScale,
                            notationMid = mid,
                            grandStaff = bassMid != null,
                        )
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
                    staffTop = staffTop,
                    rise = sys.rise,
                    tabTop = tabTop,
                    tabBottom = tabBottom,
                    dynamics = doc.dynamics,
                )
            }
        }
    }

    private fun drawSystemClefAndTabLabel(
        canvas: PngDrawCanvas,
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
            when {
                scoreLayout.isPercussion -> drawPercussionClef(canvas, clefX, notationMid)
                scoreLayout.useBassClef -> drawBassClef(canvas, clefX, notationMid)
                else -> drawTrebleClef(canvas, clefX, notationMid)
            }
            if (scoreLayout.octaveClef && !scoreLayout.isPercussion) {
                val baselineY = notationMid + (if (scoreLayout.useBassClef) CLEF_8_BASS_STEPS else CLEF_8_TREBLE_STEPS) * NOTATION_STEP
                canvas.drawText(clefX, baselineY, "8", CLEF_8_FONT_SIZE, bold = true, color = COLOR_TEXT, anchor = PngTextAnchor.CENTER)
            }
            if (bassMid != null) drawBassClef(canvas, clefX, bassMid)

            if (!scoreLayout.isPercussion && firstBar != null && firstBar.masterBar.keySignature != 0) {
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
                anchor = PngTextAnchor.CENTER,
            )
        }
    }

    private fun drawPercussionClef(canvas: PngDrawCanvas, cx: Float, notationMid: Float) {
        val halfH = NOTATION_STEP * 2f
        canvas.drawRect(cx - 2.6f, notationMid - halfH, 1.8f, halfH * 2f, fillColor = COLOR_TEXT)
        canvas.drawRect(cx + 0.8f, notationMid - halfH, 1.8f, halfH * 2f, fillColor = COLOR_TEXT)
    }

    private fun drawTrebleClef(canvas: PngDrawCanvas, cx: Float, notationMid: Float) {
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

    private fun drawBassClef(canvas: PngDrawCanvas, cx: Float, notationMid: Float) {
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
        canvas: PngDrawCanvas,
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
        canvas: PngDrawCanvas,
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
            canvas.drawText(x, notationTop + 11.5f, numStr, 11.5f, bold = true, color = COLOR_TEXT, anchor = PngTextAnchor.CENTER)
            canvas.drawText(x, notationMid + 11.5f, denStr, 11.5f, bold = true, color = COLOR_TEXT, anchor = PngTextAnchor.CENTER)
        } else {
            val tabMid = (tabTop + tabBottom) / 2f
            canvas.drawText(x, tabMid - 2f, numStr, 11.5f, bold = true, color = COLOR_TEXT, anchor = PngTextAnchor.CENTER)
            canvas.drawText(x, tabMid + 10f, denStr, 11.5f, bold = true, color = COLOR_TEXT, anchor = PngTextAnchor.CENTER)
        }
    }

    private fun drawBarHeader(
        canvas: PngDrawCanvas,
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
        /** How far the marks above the staff move up over notes that rise above it. */
        rise: Float,
        notationTop: Float,
        notationMid: Float,
        bassTop: Float?,
        tabTop: Float,
        tabBottom: Float,
    ) {
        canvas.drawText(
            x = barX + 2f,
            baselineY = staffTop - rise - 5f,
            text = "${bar.barIndex + 1}",
            fontSize = 7f,
            color = COLOR_MUTED,
        )

        val marker = bar.masterBar.marker?.title
        if (!marker.isNullOrBlank()) {
            canvas.drawText(
                x = barX + 18f,
                baselineY = staffTop - rise - 15f,
                text = marker.take(28),
                fontSize = 8f,
                bold = true,
                color = COLOR_ACCENT,
            )
        }

        if (bar.masterBar.directions.isNotEmpty()) {
            var leftDirX = barX + 2f
            var rightDirX = barEndX - 2f
            val dirBaselineY = staffTop - rise - 24f
            for (dir in bar.masterBar.directions) {
                val dirText = when {
                    dir.symbol.isNotBlank() && dir.label.isNotBlank() && dir.symbol != dir.label -> "${dir.symbol} ${dir.label}"
                    dir.label.isNotBlank() -> dir.label
                    else -> dir.symbol
                }.trim()
                if (dirText.isEmpty()) continue
                val fontSize = 7.2f
                val textW = canvas.measureTextWidth(dirText, fontSize, bold = true)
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
                    fillColor = COLOR_BADGE_BG,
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
                val bracketY = staffTop - rise - 16f
                canvas.drawLine(barX, bracketY, barX, bracketY + 7f, COLOR_BARLINE, 0.9f)
                canvas.drawLine(barX, bracketY, max(barX + 10f, barEndX - 3f), bracketY, COLOR_BARLINE, 0.9f)
                canvas.drawText(barX + 3f, bracketY + 7f, endings, 7.5f, bold = true, color = COLOR_TEXT)
            }
        }

        val tsChanged = bar.masterBar.showsTimeSignatureAfter(prevMasterBar)
        val keyChanged = prevMasterBar != null && prevMasterBar.keySignature != bar.masterBar.keySignature
        val keyAccCount = if (isPercussion) 0 else abs(bar.masterBar.keySignature).coerceAtMost(7)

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
    private fun drawBrace(canvas: PngDrawCanvas, x: Float, top: Float, bottom: Float) {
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
        canvas: PngDrawCanvas,
        masterBar: MasterBar,
        isFirstInSystem: Boolean,
        showStandardNotation: Boolean,
        barX: Float,
        barEndX: Float,
        staffTop: Float,
        /** How far the marks above the staff move up over notes that rise above it. */
        rise: Float,
        notationMid: Float,
        bassMid: Float?,
        tabTop: Float,
        tabBottom: Float,
    ) {
        val notationMids = listOfNotNull(notationMid, bassMid)
        if (masterBar.isRepeatStart) {
            val rx = if (isFirstInSystem) barX + 2f else barX
            canvas.drawLine(rx, staffTop, rx, tabBottom, COLOR_TEXT, 2.2f)
            canvas.drawLine(rx + 3.5f, staffTop, rx + 3.5f, tabBottom, COLOR_BARLINE, 0.8f)
            val dotX = rx + 6.5f
            if (showStandardNotation) {
                for (mid in notationMids) {
                    canvas.drawCircle(dotX, mid - NOTATION_STEP, 1.3f, fillColor = COLOR_TEXT)
                    canvas.drawCircle(dotX, mid + NOTATION_STEP, 1.3f, fillColor = COLOR_TEXT)
                }
            }
            val tabMid = (tabTop + tabBottom) / 2f
            canvas.drawCircle(dotX, tabMid - 4.5f, 1.3f, fillColor = COLOR_TEXT)
            canvas.drawCircle(dotX, tabMid + 4.5f, 1.3f, fillColor = COLOR_TEXT)
        }

        if (masterBar.repeatCount > 0) {
            canvas.drawLine(barEndX - 3.5f, staffTop, barEndX - 3.5f, tabBottom, COLOR_BARLINE, 0.8f)
            canvas.drawLine(barEndX, staffTop, barEndX, tabBottom, COLOR_TEXT, 2.2f)
            val dotX = barEndX - 6.5f
            if (showStandardNotation) {
                for (mid in notationMids) {
                    canvas.drawCircle(dotX, mid - NOTATION_STEP, 1.3f, fillColor = COLOR_TEXT)
                    canvas.drawCircle(dotX, mid + NOTATION_STEP, 1.3f, fillColor = COLOR_TEXT)
                }
            }
            val tabMid = (tabTop + tabBottom) / 2f
            canvas.drawCircle(dotX, tabMid - 4.5f, 1.3f, fillColor = COLOR_TEXT)
            canvas.drawCircle(dotX, tabMid + 4.5f, 1.3f, fillColor = COLOR_TEXT)

            if (masterBar.repeatCount > 1) {
                canvas.drawText(
                    x = barEndX - 2f,
                    baselineY = staffTop - rise - 5f,
                    text = "x${masterBar.repeatCount}",
                    fontSize = 7.5f,
                    bold = true,
                    color = COLOR_ACCENT,
                    anchor = PngTextAnchor.RIGHT,
                )
            }
        } else when (masterBar.endBarline) {
            BarlineStyle.DOUBLE -> {
                canvas.drawLine(barEndX - 2.8f, staffTop, barEndX - 2.8f, tabBottom, COLOR_BARLINE, 0.9f)
                canvas.drawLine(barEndX, staffTop, barEndX, tabBottom, COLOR_BARLINE, 1.2f)
            }
            BarlineStyle.FINAL -> {
                canvas.drawLine(barEndX - 4.5f, staffTop, barEndX - 4.5f, tabBottom, COLOR_BARLINE, 0.9f)
                canvas.drawLine(barEndX, staffTop, barEndX, tabBottom, COLOR_BARLINE, 2.6f)
            }
            BarlineStyle.DASHED -> {
                var dashY = staffTop
                while (dashY < tabBottom) {
                    canvas.drawLine(barEndX, dashY, barEndX, minOf(dashY + 3f, tabBottom), COLOR_BARLINE, 0.85f)
                    dashY += 6f
                }
            }
            BarlineStyle.INVISIBLE -> Unit
            BarlineStyle.NORMAL -> canvas.drawLine(barEndX, staffTop, barEndX, tabBottom, COLOR_BARLINE, 0.85f)
        }
    }

    private fun drawMultirestBar(
        canvas: PngDrawCanvas,
        count: Int,
        bar: BarLayout,
        prevMasterBar: MasterBar?,
        isFirstInSystem: Boolean,
        showStandardNotation: Boolean,
        xScale: Float,
        barX: Float,
        barEndX: Float,
        notationTop: Float,
        notationMid: Float,
        bassMid: Float?,
        tabTop: Float,
        tabBottom: Float,
    ) {
        val tsChanged = bar.masterBar.showsTimeSignatureAfter(prevMasterBar)
        val keyChanged = prevMasterBar != null && prevMasterBar.keySignature != bar.masterBar.keySignature
        val keyAcc = abs(bar.masterBar.keySignature).coerceAtMost(7)

        val leftPad = (14f +
            (if (bar.masterBar.isRepeatStart) 10f else 0f) +
            (if (bar.barIndex > 0 && tsChanged) 26f else 0f) +
            (if (bar.barIndex > 0 && keyChanged && keyAcc > 0) keyAcc * 8f else 0f) +
            (if (isFirstInSystem) (34f + keyAcc * 8f + (if (bar.barIndex == 0) 26f else 0f)) else 0f)) * xScale
        val rightPad = (12f + (if (bar.masterBar.repeatCount > 0) 10f else 0f)) * xScale

        val hLeft = barX + leftPad + 4f * xScale
        val hRight = (barEndX - rightPad - 4f * xScale).coerceAtLeast(hLeft + 18f * xScale)
        val hMidX = (hLeft + hRight) / 2f
        val countText = count.toString()

        if (showStandardNotation) {
            val capHalf = 4.5f
            for (mid in listOfNotNull(notationMid, bassMid)) {
                canvas.drawLine(hLeft, mid - capHalf, hLeft, mid + capHalf, COLOR_TEXT, 1.4f)
                canvas.drawLine(hRight, mid - capHalf, hRight, mid + capHalf, COLOR_TEXT, 1.4f)
                canvas.drawLine(hLeft, mid, hRight, mid, COLOR_TEXT, 3.6f)
                canvas.drawText(
                    x = hMidX,
                    baselineY = mid - (notationMid - notationTop) - 3f,
                    text = countText,
                    fontSize = 8.5f,
                    bold = true,
                    color = COLOR_TEXT,
                    anchor = PngTextAnchor.CENTER,
                )
            }
        }

        val tabMidY = (tabTop + tabBottom) / 2f
        val tabCapHalf = 5.5f
        canvas.drawRect(
            x = hLeft - 1.5f,
            y = tabMidY - tabCapHalf - 1f,
            width = (hRight - hLeft) + 3f,
            height = tabCapHalf * 2f + 2f,
            fillColor = COLOR_BG,
        )
        canvas.drawLine(hLeft, tabMidY - tabCapHalf, hLeft, tabMidY + tabCapHalf, COLOR_TEXT, 1.4f)
        canvas.drawLine(hRight, tabMidY - tabCapHalf, hRight, tabMidY + tabCapHalf, COLOR_TEXT, 1.4f)
        canvas.drawLine(hLeft, tabMidY, hRight, tabMidY, COLOR_TEXT, 3.6f)

        val pillW = canvas.measureTextWidth(countText, 8.5f, bold = true) + 7f
        val pillH = 10f
        canvas.drawRect(hMidX - pillW / 2f, tabMidY - pillH / 2f, pillW, pillH, fillColor = COLOR_BG)
        canvas.drawText(
            x = hMidX,
            baselineY = tabMidY + 3f,
            text = countText,
            fontSize = 8.5f,
            bold = true,
            color = COLOR_TEXT,
            anchor = PngTextAnchor.CENTER,
        )
    }

    private fun drawStandardNotationBar(
        canvas: PngDrawCanvas,
        track: Track?,
        useBassClef: Boolean,
        bar: BarLayout,
        barOriginX: Float,
        xScale: Float,
        notationMid: Float,
        grandStaff: Boolean,
    ) {
        val headRx = 3.2f
        val headShift = headRx * 1.55f
        for (voice in bar.staffVoices(grandStaff, headShift / xScale)) {
            drawNotationVoice(canvas, track, useBassClef, bar.masterBar.keySignature < 0, voice, barOriginX, xScale, notationMid, headRx, headShift)
        }
    }

    private fun drawNotationVoice(
        canvas: PngDrawCanvas,
        track: Track?,
        useBassClef: Boolean,
        preferFlats: Boolean,
        voice: StaffVoice,
        barOriginX: Float,
        xScale: Float,
        notationMid: Float,
        headRx: Float,
        headShift: Float,
    ) {
        val beamedBeatIndices = HashSet<Int>()
        for (group in voice.beamGroups) {
            for (i in group.startBeatIndex..group.endBeatIndex) {
                beamedBeatIndices.add(i)
            }
        }
        val headRy = 2.2f

        for (bl in voice.beats) {
            val beat = bl.beat
            val cx = barOriginX + bl.xInBar * xScale + 4.5f * xScale
            val accidentalX = (if (bl.beatIndex in voice.movedBeats) cx - headShift else cx) - 8.5f

            if (beat.isRest) {
                val restMid = notationMid - voice.restStep(bl.beatIndex) * NOTATION_STEP
                drawStandardRest(canvas, beat.duration, cx, restMid)
                for (dotIdx in 0 until beat.dotCount) {
                    canvas.drawCircle(cx + 5.5f + dotIdx * 3f, restMid - NOTATION_STEP, 1.1f, fillColor = COLOR_TEXT)
                }
                continue
            }
            if (beat.isEmpty || bl.notes.isEmpty()) continue

            val isHollow = beat.duration == Duration.WHOLE || beat.duration == Duration.HALF
            val sortedNotes = bl.notes.sortedBy {
                if (it.isPercussion) PercussionMap.pieceForMidi(it.midiPitch).staffStep else it.stavePitch.staffStep
            }

            val minStep = (if (sortedNotes.first().isPercussion) {
                PercussionMap.pieceForMidi(sortedNotes.first().midiPitch).staffStep
            } else {
                sortedNotes.first().stavePitch.staffStep
            }).coerceIn(-20, 20)
            val maxStep = (if (sortedNotes.last().isPercussion) {
                PercussionMap.pieceForMidi(sortedNotes.last().midiPitch).staffStep
            } else {
                sortedNotes.last().stavePitch.staffStep
            }).coerceIn(-20, 20)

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
                val piece = if (nl.isPercussion) PercussionMap.pieceForMidi(nl.midiPitch) else null
                val step = (piece?.staffStep ?: nl.stavePitch.staffStep).coerceIn(-22, 22)
                val nudgeRight = prevStep != null && abs(step - prevStep) == 1 && !prevOffset
                prevStep = step
                prevOffset = nudgeRight

                val nx = if (nudgeRight) cx + headRx * 1.55f else cx
                val ny = notationMid - step * NOTATION_STEP
                val noteColor = if (nl.note.isGhost) COLOR_MUTED else COLOR_TEXT

                if (!nl.isPercussion) {
                    when (nl.stavePitch.accidental) {
                        1 -> canvas.drawText(accidentalX, ny + 2.5f, "#", 7.5f, bold = true, color = noteColor)
                        -1 -> canvas.drawText(accidentalX, ny + 2.5f, "b", 7.5f, bold = true, color = noteColor)
                        2 -> canvas.drawText(accidentalX, ny + 2.5f, "n", 7.5f, bold = true, color = noteColor)
                    }
                }

                // Grace note cue on standard notation
                val grace = nl.note.effects.graceNote
                if (grace != null && !nl.isPercussion) {
                    val graceMidi = if (track != null && nl.note.string in 1..track.strings.size) {
                        track.strings[nl.note.string - 1] + track.capo + grace.fret
                    } else {
                        nl.midiPitch - nl.note.fret + grace.fret
                    }
                    // relative to the main head, so the octave clef and the grand staff carry over
                    val graceStep = (
                        step +
                            ScoreLayoutEngine.midiToStavePitch(graceMidi, useBassClef, preferFlats).staffStep -
                            ScoreLayoutEngine.midiToStavePitch(nl.midiPitch, useBassClef, preferFlats).staffStep
                        ).coerceIn(-22, 22)
                    val gx = nx - 7.5f
                    val gy = notationMid - graceStep * NOTATION_STEP
                    canvas.drawTiltedOval(gx, gy, 2.0f, 1.4f, -18f, fillColor = COLOR_ACCENT)
                    canvas.drawLine(gx + 1.8f, gy, gx + 1.8f, gy - 9f, COLOR_ACCENT, 0.7f)
                    canvas.drawLine(gx + 0.2f, gy - 4f, gx + 4.0f, gy - 7.5f, COLOR_ACCENT, 0.7f)
                    canvas.drawQuadCurve(gx + 1.5f, gy + 2f, (gx + nx) / 2f, max(gy, ny) + 4f, nx - headRx, ny + 1.5f, COLOR_ACCENT, 0.65f)
                }

                if (piece != null) {
                    drawPercussionHead(canvas, piece.noteHead, nx, ny, headRx, headRy, isHollow, noteColor)
                } else if (nl.note.isDead) {
                    val r = 2.4f
                    canvas.drawLine(nx - r, ny - r, nx + r, ny + r, noteColor, 1.0f)
                    canvas.drawLine(nx - r, ny + r, nx + r, ny - r, noteColor, 1.0f)
                } else if (isHollow) {
                    canvas.drawTiltedOval(
                        cx = nx,
                        cy = ny,
                        rx = headRx,
                        ry = headRy,
                        angleDeg = -18f,
                        fillColor = COLOR_BG,
                        strokeColor = noteColor,
                        strokeWidth = 1.1f,
                    )
                } else {
                    canvas.drawTiltedOval(
                        cx = nx,
                        cy = ny,
                        rx = headRx,
                        ry = headRy,
                        angleDeg = -18f,
                        fillColor = noteColor,
                    )
                }

                for (dotIdx in 0 until beat.dotCount) {
                    val dotY = if (step % 2 == 0) ny - NOTATION_STEP * 0.7f else ny
                    canvas.drawCircle(nx + headRx + 2.5f + dotIdx * 3f, dotY, 1.1f, fillColor = noteColor)
                }
            }

            if (bl.beatIndex !in beamedBeatIndices && beat.duration != Duration.WHOLE) {
                val avgStep = sortedNotes.map {
                    if (it.isPercussion) PercussionMap.pieceForMidi(it.midiPitch).staffStep else it.stavePitch.staffStep
                }.average().toFloat()
                val stemUp = voice.stemUp ?: (avgStep < 0f)
                val stemX = if (stemUp) cx + headRx - 0.5f else cx - headRx + 0.5f
                val yMin = notationMid - maxStep * NOTATION_STEP
                val yMax = notationMid - minStep * NOTATION_STEP
                val stemLen = STEM_LEN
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
            drawNotationBeamGroup(
                canvas = canvas,
                voice = voice,
                group = group,
                barOriginX = barOriginX,
                xScale = xScale,
                notationMid = notationMid,
                headRx = headRx,
            )
        }
    }

    private fun drawPercussionHead(
        canvas: PngDrawCanvas,
        noteHead: PercussionNoteHead,
        cx: Float,
        cy: Float,
        headRx: Float,
        headRy: Float,
        isHollow: Boolean,
        color: Int,
    ) {
        when (noteHead) {
            PercussionNoteHead.CROSS -> {
                val r = 2.6f
                canvas.drawLine(cx - r, cy - r, cx + r, cy + r, color, 1.1f)
                canvas.drawLine(cx - r, cy + r, cx + r, cy - r, color, 1.1f)
            }
            PercussionNoteHead.CIRCLE_CROSS -> {
                val r = 2.2f
                canvas.drawLine(cx - r, cy - r, cx + r, cy + r, color, 1.0f)
                canvas.drawLine(cx - r, cy + r, cx + r, cy - r, color, 1.0f)
                canvas.drawCircle(cx, cy, 3.4f, fillColor = null, strokeColor = color, strokeWidth = 0.95f)
            }
            PercussionNoteHead.DIAMOND -> {
                val xs = floatArrayOf(cx, cx + 3.2f, cx, cx - 3.2f)
                val ys = floatArrayOf(cy - 2.6f, cy, cy + 2.6f, cy)
                canvas.drawPolygon(
                    xs = xs,
                    ys = ys,
                    fillColor = if (isHollow) null else color,
                    strokeColor = if (isHollow) color else null,
                    strokeWidth = 1.0f,
                )
            }
            PercussionNoteHead.TRIANGLE -> {
                val xs = floatArrayOf(cx, cx + 3.0f, cx - 3.0f)
                val ys = floatArrayOf(cy - 2.6f, cy + 2.4f, cy + 2.4f)
                canvas.drawPolygon(
                    xs = xs,
                    ys = ys,
                    fillColor = if (isHollow) null else color,
                    strokeColor = if (isHollow) color else null,
                    strokeWidth = 1.0f,
                )
            }
            PercussionNoteHead.NORMAL -> {
                canvas.drawTiltedOval(
                    cx = cx,
                    cy = cy,
                    rx = headRx,
                    ry = headRy,
                    angleDeg = -18f,
                    fillColor = if (isHollow) COLOR_BG else color,
                    strokeColor = if (isHollow) color else null,
                    strokeWidth = 1.1f,
                )
            }
        }
    }

    private fun drawNotationBeamGroup(
        canvas: PngDrawCanvas,
        voice: StaffVoice,
        group: BeamGroup,
        barOriginX: Float,
        xScale: Float,
        notationMid: Float,
        headRx: Float,
    ) {
        val beatsInGroup = (group.startBeatIndex..group.endBeatIndex)
            .mapNotNull { voice.beats.getOrNull(it) }
            .filter { it.notes.isNotEmpty() && !it.beat.isRest }
        if (beatsInGroup.size < 2) return

        val avgStep = beatsInGroup.flatMap { it.notes }.map {
            if (it.isPercussion) PercussionMap.pieceForMidi(it.midiPitch).staffStep else it.stavePitch.staffStep
        }.average().toFloat()
        val stemUp = voice.stemUp ?: (avgStep < 0f)
        val stemOffset = if (stemUp) headRx - 0.5f else -headRx + 0.5f

        val firstBeat = beatsInGroup.first()
        val lastBeat = beatsInGroup.last()
        val firstAvg = firstBeat.notes.map {
            if (it.isPercussion) PercussionMap.pieceForMidi(it.midiPitch).staffStep else it.stavePitch.staffStep
        }.average().toFloat()
        val lastAvg = lastBeat.notes.map {
            if (it.isPercussion) PercussionMap.pieceForMidi(it.midiPitch).staffStep else it.stavePitch.staffStep
        }.average().toFloat()
        val rawSlope = ((firstAvg - lastAvg) * NOTATION_STEP * 0.35f).coerceIn(-5f, 5f)

        val x0 = barOriginX + firstBeat.xInBar * xScale + 4.5f * xScale + stemOffset
        val x1 = barOriginX + lastBeat.xInBar * xScale + 4.5f * xScale + stemOffset
        val dx = (x1 - x0).coerceAtLeast(1f)

        val minStemLen = 15f
        var beamY0 = if (stemUp) Float.POSITIVE_INFINITY else Float.NEGATIVE_INFINITY
        for (bl in beatsInGroup) {
            val bx = barOriginX + bl.xInBar * xScale + 4.5f * xScale + stemOffset
            val t = (bx - x0) / dx
            val slopeAtB = rawSlope * t
            val minNoteY = notationMid - bl.notes.maxOf {
                (if (it.isPercussion) PercussionMap.pieceForMidi(it.midiPitch).staffStep else it.stavePitch.staffStep).coerceIn(-22, 22)
            } * NOTATION_STEP
            val maxNoteY = notationMid - bl.notes.minOf {
                (if (it.isPercussion) PercussionMap.pieceForMidi(it.midiPitch).staffStep else it.stavePitch.staffStep).coerceIn(-22, 22)
            } * NOTATION_STEP
            beamY0 = if (stemUp) {
                min(beamY0, minNoteY - minStemLen - slopeAtB)
            } else {
                max(beamY0, maxNoteY + minStemLen - slopeAtB)
            }
        }
        val beamY1 = beamY0 + rawSlope

        for (bl in beatsInGroup) {
            val bx = barOriginX + bl.xInBar * xScale + 4.5f * xScale + stemOffset
            val t = (bx - x0) / dx
            val by = beamY0 + (beamY1 - beamY0) * t
            val startY = if (stemUp) {
                notationMid - bl.notes.minOf {
                    (if (it.isPercussion) PercussionMap.pieceForMidi(it.midiPitch).staffStep else it.stavePitch.staffStep).coerceIn(-22, 22)
                } * NOTATION_STEP
            } else {
                notationMid - bl.notes.maxOf {
                    (if (it.isPercussion) PercussionMap.pieceForMidi(it.midiPitch).staffStep else it.stavePitch.staffStep).coerceIn(-22, 22)
                } * NOTATION_STEP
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
                        canvas, beatsInGroup, runStart, idx - 1,
                        x0, dx, beamY0, beamY1, yShift, stemOffset, barOriginX, xScale, beamThickness * 0.85f,
                    )
                    runStart = null
                }
            }
            if (runStart != null) {
                drawNotationSubBeam(
                    canvas, beatsInGroup, runStart, beatsInGroup.lastIndex,
                    x0, dx, beamY0, beamY1, yShift, stemOffset, barOriginX, xScale, beamThickness * 0.85f,
                )
            }
        }
    }

    private fun drawNotationSubBeam(
        canvas: PngDrawCanvas,
        beatsInGroup: List<BeatLayout>,
        startIdx: Int,
        endIdx: Int,
        x0: Float,
        dx: Float,
        beamY0: Float,
        beamY1: Float,
        yShift: Float,
        stemOffset: Float,
        barOriginX: Float,
        xScale: Float,
        thickness: Float,
    ) {
        val sx = barOriginX + beatsInGroup[startIdx].xInBar * xScale + 4.5f * xScale + stemOffset
        val ex = if (endIdx > startIdx) {
            barOriginX + beatsInGroup[endIdx].xInBar * xScale + 4.5f * xScale + stemOffset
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
        canvas: PngDrawCanvas,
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
        canvas: PngDrawCanvas,
        bar: BarLayout,
        systemBars: List<BarLayout>,
        idxInSys: Int,
        xScale: Float,
        stringCount: Int,
        showStandardNotation: Boolean,
        staffTop: Float,
        /** How far the marks above the staff move up over notes that rise above it. */
        rise: Float,
        tabTop: Float,
        tabBottom: Float,
        dynamics: Map<Pair<Int, Int>, String>,
    ) {
        val barOriginX = MARGIN_X + bar.x * xScale
        val rhythm = bar.rhythmVoice()
        val beamedIndices = HashSet<Int>()
        for (group in rhythm.beamGroups) {
            for (i in group.startBeatIndex..group.endBeatIndex) {
                beamedIndices.add(i)
            }
        }

        val tabBeats = bar.tabBeats()
        for ((voiceIndex, bl) in tabBeats) {
            val beat = bl.beat
            val beatX = barOriginX + bl.xInBar * xScale
            val beatCenterX = beatX + 4.5f * xScale

            val chordOrText = beat.chordName?.takeIf { it.isNotBlank() } ?: beat.text?.takeIf { it.isNotBlank() }
            if (chordOrText != null) {
                canvas.drawText(
                    x = beatX,
                    baselineY = staffTop - rise - 13f,
                    text = chordOrText.take(16),
                    fontSize = 8f,
                    bold = true,
                    color = COLOR_TEXT,
                )
            }

            val tempoBpm = beat.automation?.tempoBpm
            if (tempoBpm != null && tempoBpm > 0) {
                val tempoBaselineY = if (chordOrText != null) staffTop - rise - 22f else staffTop - rise - 13f
                canvas.drawText(
                    x = beatX,
                    baselineY = tempoBaselineY,
                    text = "Q=$tempoBpm",
                    fontSize = 7.2f,
                    bold = true,
                    color = COLOR_ACCENT,
                )
            }

            val hasPalmMute = bl.notes.any { it.note.effects.palmMute }
            val hasVibrato = beat.effects.vibrato || bl.notes.any { it.note.effects.vibrato }
            if (hasPalmMute) {
                canvas.drawText(beatX, staffTop - rise - 4f, "P.M.", 6.5f, bold = true, color = COLOR_ARTICULATION)
            }
            if (hasVibrato) {
                val vibY = staffTop - rise - (if (hasPalmMute) 10.5f else 4.5f)
                drawVibratoWave(canvas, beatX, beatX + max(11f, bl.width * xScale * 0.7f), vibY)
            }

            // Right-hand fingerings (p, i, m, a, c) stacked/placed above TAB staff
            // (one label for all the voices that start together, drawn with the first of them)
            val together = tabBeats.map { it.second }.filter { abs(it.xInBar - bl.xInBar) <= 0.5f }
            val rightFingers = together.flatMap { it.notes }.mapNotNull { it.note.effects.rightFinger?.symbol }.distinct()
            if (together.first() === bl && rightFingers.isNotEmpty()) {
                val rfY = if (showStandardNotation) tabTop - 4.5f else staffTop - rise - 13f
                canvas.drawText(
                    x = beatCenterX,
                    baselineY = rfY,
                    text = rightFingers.joinToString(""),
                    fontSize = 6.2f,
                    bold = true,
                    color = COLOR_ACCENT,
                    anchor = PngTextAnchor.CENTER,
                )
            }

            if (beat.isRest) {
                val tabMid = (tabTop + tabBottom) / 2f
                when (beat.duration) {
                    Duration.WHOLE -> canvas.drawRect(beatCenterX - 2.8f, tabMid - 3.6f, 5.6f, 2.0f, fillColor = COLOR_TEXT)
                    Duration.HALF -> canvas.drawRect(beatCenterX - 2.8f, tabMid - 2.0f, 5.6f, 2.0f, fillColor = COLOR_TEXT)
                    else -> {
                        canvas.drawRect(beatCenterX - 3.2f, tabMid - 4f, 6.4f, 8f, fillColor = COLOR_BG)
                        canvas.drawText(beatCenterX, tabMid + 2.8f, "r", 7.5f, monospace = true, color = COLOR_MUTED, anchor = PngTextAnchor.CENTER)
                    }
                }
                continue
            }

            if (beat.isEmpty) continue

            val fontSize = 7.8f
            for (nl in bl.notes) {
                val note = nl.note
                if (note.string !in 1..stringCount) continue
                val ny = tabTop + (note.string - 1) * TAB_LINE_SPACING
                val label = formatTabNoteLabel(note)
                val labelW = canvas.measureTextWidth(label, fontSize, bold = true, monospace = true)
                val maskW = labelW + 2.8f
                val maskH = 7.4f
                val noteColor = if (note.isGhost) COLOR_MUTED else COLOR_TEXT
                val (fretShift, drawNumber) = placeTabFret(canvas, bar, voiceIndex, bl, note)
                val noteCenterX = beatCenterX + fretShift

                if (drawNumber) {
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
                        monospace = true,
                        color = noteColor,
                        anchor = PngTextAnchor.CENTER,
                    )
                }

                // Grace note cue on TAB
                val grace = note.effects.graceNote
                var leftEdgeX = noteCenterX - maskW / 2f
                if (grace != null) {
                    val gLabel = grace.fret.toString()
                    val gW = canvas.measureTextWidth(gLabel, 5.6f, bold = true, monospace = true)
                    val gx = leftEdgeX - gW / 2f - 2.0f
                    canvas.drawRect(gx - gW / 2f - 1f, ny - 3.2f, gW + 2f, 6.2f, fillColor = COLOR_BG)
                    canvas.drawText(gx, ny + 2.0f, gLabel, 5.6f, bold = true, monospace = true, color = COLOR_ACCENT, anchor = PngTextAnchor.CENTER)
                    canvas.drawQuadCurve(gx, ny - 2.6f, (gx + leftEdgeX) / 2f, ny - 5.5f, leftEdgeX + 0.5f, ny - 2.6f, COLOR_ACCENT, 0.7f)
                    leftEdgeX = gx - gW / 2f - 1.5f
                }

                // Left-hand fingering label (T, 1, 2, 3, 4)
                val leftFinger = note.effects.leftFinger?.symbol
                if (leftFinger != null) {
                    canvas.drawText(
                        x = leftEdgeX - 1.5f,
                        baselineY = ny + 2.2f,
                        text = leftFinger,
                        fontSize = 5.8f,
                        bold = true,
                        color = COLOR_MUTED,
                        anchor = PngTextAnchor.RIGHT,
                    )
                }

                val noteRightX = noteCenterX + labelW / 2f + 1.5f
                if (note.effects.bendPoints.isNotEmpty()) {
                    drawBend(canvas, note, noteRightX, ny)
                }

                if (note.effects.slideTypes.isNotEmpty()) {
                    drawSlide(canvas, note, findAdjacentBeatNote(canvas, listOf(bar), 0, voiceIndex, bl.beatIndex, note.string, forward = true, xScale = xScale), noteRightX, ny)
                }

                if (note.isTied) {
                    val prevX = findAdjacentBeatNote(canvas, systemBars, idxInSys, voiceIndex, bl.beatIndex, note.string, forward = false, xScale = xScale)?.second
                    val targetY = ny - 3.2f
                    if (prevX != null) {
                        canvas.drawQuadCurve(prevX + 3.2f, targetY, (prevX + noteCenterX) / 2f, targetY - 4.5f, noteCenterX - 3.2f, targetY, COLOR_ARTICULATION, 0.85f)
                    } else {
                        canvas.drawQuadCurve(noteCenterX - 10f, targetY - 2f, noteCenterX - 6f, targetY - 4.5f, noteCenterX - 3.2f, targetY, COLOR_ARTICULATION, 0.85f)
                    }
                }

                if (note.effects.hammerOnPullOff) {
                    val nextNote = findAdjacentBeatNote(canvas, systemBars, idxInSys, voiceIndex, bl.beatIndex, note.string, forward = true, xScale = xScale)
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
                    canvas.drawText(midX, arcY - 4f, hopoLabel, 6f, bold = true, color = COLOR_ACCENT, anchor = PngTextAnchor.CENTER)
                }
            }

            if (voiceIndex == rhythm.voiceIndex && bl.beatIndex !in beamedIndices && beat.duration != Duration.WHOLE && bl.notes.isNotEmpty()) {
                val stemTopY = if (beat.duration == Duration.HALF) tabBottom + 9.5f else tabBottom + 5f
                val stemBotY = tabBottom + 18.5f
                canvas.drawLine(beatCenterX, stemTopY, beatCenterX, stemBotY, COLOR_TEXT, 0.9f)

                val flags = ScoreLayoutEngine.beamCountForDuration(beat.duration)
                for (i in 0 until flags) {
                    val fy = stemBotY - i * 2.8f
                    canvas.drawLine(beatCenterX, fy, beatCenterX + 4.5f, fy - 3.0f, COLOR_TEXT, 1.1f)
                }
                for (dotIdx in 0 until beat.dotCount) {
                    canvas.drawCircle(beatCenterX + 3.5f + dotIdx * 3f, stemBotY - 3f, 1.1f, fillColor = COLOR_TEXT)
                }
            }
        }

        drawTabBeamGroups(canvas, rhythm, barOriginX, xScale, tabBottom)
        drawTupletBrackets(canvas, rhythm, barOriginX, xScale, tabBottom + 25f)

        for (bl in bar.beats) {
            val mark = dynamics[bar.barIndex to bl.beatIndex] ?: continue
            val cx = barOriginX + bl.xInBar * xScale + 4.5f * xScale
            canvas.drawText(cx, tabBottom + 34f, mark, 8f, bold = true, color = COLOR_TEXT, anchor = PngTextAnchor.CENTER)
        }
    }

    private fun drawTabBeamGroups(
        canvas: PngDrawCanvas,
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
        canvas: PngDrawCanvas,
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
            val gapHalf = canvas.measureTextWidth(label, 6.5f, bold = true) / 2f + 2f

            canvas.drawLine(x1, y - 3f, x1, y, COLOR_MUTED, 0.75f)
            canvas.drawLine(x2, y - 3f, x2, y, COLOR_MUTED, 0.75f)
            if (midX - gapHalf > x1) {
                canvas.drawLine(x1, y, midX - gapHalf, y, COLOR_MUTED, 0.75f)
            }
            if (x2 > midX + gapHalf) {
                canvas.drawLine(midX + gapHalf, y, x2, y, COLOR_MUTED, 0.75f)
            }
            canvas.drawText(midX, y + 2.2f, label, 6.5f, bold = true, color = COLOR_MUTED, anchor = PngTextAnchor.CENTER)
        }
    }

    private fun drawBend(canvas: PngDrawCanvas, note: Note, startX: Float, startY: Float) {
        val maxVal = note.effects.bendPoints.maxOfOrNull { it.value } ?: 100
        val label = formatBendValue(maxVal)
        val endX = startX + 7.5f
        val endY = startY - 9f
        canvas.drawQuadCurve(startX, startY, startX + 6.8f, startY - 0.8f, endX, endY, COLOR_BEND, 0.95f)
        canvas.drawLine(endX, endY, endX - 2.0f, endY + 2.5f, COLOR_BEND, 0.95f)
        canvas.drawLine(endX, endY, endX + 2.0f, endY + 2.5f, COLOR_BEND, 0.95f)
        canvas.drawText(endX, endY - 1.5f, label, 6.0f, bold = true, color = COLOR_BEND, anchor = PngTextAnchor.CENTER)
    }

    private fun drawSlide(
        canvas: PngDrawCanvas,
        note: Note,
        next: Pair<Note, Float>?,
        noteRightX: Float,
        ny: Float,
    ) {
        val types = note.effects.slideTypes
        val isConnecting = SlideType.SHIFT in types || SlideType.LEGATO in types

        if (isConnecting && next != null) {
            val nextW = canvas.measureTextWidth(formatTabNoteLabel(next.first), 7.8f, bold = true, monospace = true)
            val endX = (next.second - nextW / 2f - 1.5f).coerceAtLeast(noteRightX + 3f)
            val deltaY = when {
                next.first.fret > note.fret -> -2.8f
                next.first.fret < note.fret -> 2.8f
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

    private fun drawVibratoWave(canvas: PngDrawCanvas, xStart: Float, xEnd: Float, y: Float) {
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

    private fun findAdjacentBeatNote(
        canvas: PngDrawCanvas,
        systemBars: List<BarLayout>,
        idxInSys: Int,
        voiceIndex: Int,
        beatIndex: Int,
        stringNumber: Int,
        forward: Boolean,
        xScale: Float,
    ): Pair<Note, Float>? {
        val (bar, beat) = adjacentBeat(systemBars, idxInSys, voiceIndex, beatIndex, forward) ?: return null
        val matching = beat.notes.firstOrNull { it.note.string == stringNumber }?.note ?: return null
        return matching to (MARGIN_X + (bar.x + beat.xInBar) * xScale + 4.5f * xScale + placeTabFret(canvas, bar, voiceIndex, beat, matching).first)
    }

    private fun placeTabFret(canvas: PngDrawCanvas, bar: BarLayout, voiceIndex: Int, bl: BeatLayout, note: Note): Pair<Float, Boolean> =
        bar.placeFret(voiceIndex, bl, note, FRET_SHIFT, 1.6f) { canvas.measureTextWidth(formatTabNoteLabel(it), 7.8f, bold = true, monospace = true) / 2f }

    private fun collapseMultirestLayout(
        scoreLayout: ScoreLayout,
        multirestGroups: Map<Int, MultirestGroup>,
        maxSystemWidth: Float,
    ): ScoreLayout {
        if (multirestGroups.isEmpty() || scoreLayout.systems.isEmpty()) return scoreLayout
        val covered = HashSet<Int>()
        for (group in multirestGroups.values) {
            if (group.count > 1) {
                for (b in (group.startBarIndex + 1) until (group.startBarIndex + group.count)) {
                    covered.add(b)
                }
            }
        }
        if (covered.isEmpty()) return scoreLayout

        data class SurvivingBar(
            val bar: BarLayout,
            val baseWidth: Float,
            val sysHeaderPad: Float,
            val origExtraPad: Float,
            val isMultirestStart: Boolean,
        )

        val surviving = ArrayList<SurvivingBar>()
        for (sys in scoreLayout.systems) {
            for ((idxInSys, bar) in sys.bars.withIndex()) {
                if (bar.barIndex in covered) continue
                val keyAcc = abs(bar.masterBar.keySignature).coerceAtMost(7)
                val sysHeaderPad = 34f + keyAcc * 8f + (if (bar.barIndex == 0) 26f else 0f)
                val origExtraPad = if (idxInSys == 0) sysHeaderPad else 0f
                val isMultirestStart = multirestGroups[bar.barIndex]?.let {
                    it.startBarIndex == bar.barIndex && it.count > 1
                } == true
                val rawBaseWidth = (bar.width - origExtraPad).coerceAtLeast(48f)
                val baseWidth = if (isMultirestStart) max(96f, rawBaseWidth) else rawBaseWidth
                surviving.add(
                    SurvivingBar(
                        bar = bar,
                        baseWidth = baseWidth,
                        sysHeaderPad = sysHeaderPad,
                        origExtraPad = origExtraPad,
                        isMultirestStart = isMultirestStart,
                    ),
                )
            }
        }
        if (surviving.isEmpty()) return scoreLayout

        val groups = mutableListOf<List<SurvivingBar>>()
        var current = mutableListOf<SurvivingBar>()
        var currentWidth = 0f
        for (item in surviving) {
            val neededExtra = if (current.isEmpty()) item.sysHeaderPad else 0f
            val effectiveWidth = item.baseWidth + neededExtra
            if (current.isNotEmpty() && currentWidth + effectiveWidth > maxSystemWidth) {
                groups.add(current)
                current = mutableListOf(item)
                currentWidth = item.baseWidth + item.sysHeaderPad
            } else {
                current.add(item)
                currentWidth += effectiveWidth
            }
        }
        if (current.isNotEmpty()) {
            groups.add(current)
        }

        val packedSystems = groups.mapIndexed { sysIdx, grp ->
            var bx = 0f
            val placedBars = grp.mapIndexed { idxInSys, item ->
                val neededExtra = if (idxInSys == 0) item.sysHeaderPad else 0f
                val newWidth = item.baseWidth + neededExtra
                val deltaX = neededExtra - item.origExtraPad
                val shift = if (item.isMultirestStart) 0f else deltaX
                val placed = item.bar.copy(x = bx, width = newWidth).mapBeats { it.copy(xInBar = it.xInBar + shift) }
                bx += newWidth
                placed
            }
            SystemLayout(
                systemIndex = sysIdx,
                bars = placedBars,
                width = bx,
            )
        }
        val totalW = packedSystems.maxOfOrNull { it.width } ?: 0f
        return scoreLayout.copy(
            systems = packedSystems,
            totalWidth = totalW,
        )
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
