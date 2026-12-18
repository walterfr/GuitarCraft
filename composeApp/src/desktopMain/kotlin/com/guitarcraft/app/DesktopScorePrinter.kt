package com.guitarcraft.app

import com.guitarcraft.i18n.tr
import com.guitarcraft.layout.BarLayout
import com.guitarcraft.layout.BeamGroup
import com.guitarcraft.layout.BeatLayout
import com.guitarcraft.layout.PercussionMap
import com.guitarcraft.layout.PercussionNoteHead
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
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.FontMetrics
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.geom.QuadCurve2D
import java.awt.geom.Rectangle2D
import java.awt.print.PageFormat
import java.awt.print.Printable
import java.awt.print.PrinterJob
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Desktop OS print renderer for GuitarCraft scores via Java2D [PrinterJob].
 */
object DesktopScorePrinter {
    private val COLOR_BG = Color.WHITE
    private val COLOR_TEXT = Color(0x11, 0x18, 0x27)
    private val COLOR_MUTED = Color(0x4B, 0x55, 0x63)
    private val COLOR_LINE = Color(0x6B, 0x72, 0x80)
    private val COLOR_BARLINE = Color(0x37, 0x41, 0x51)
    private val COLOR_ACCENT = Color(0x1D, 0x4E, 0xD8)
    private val COLOR_BADGE_BG = Color(0xEF, 0xF6, 0xFF)
    private val COLOR_BEND = Color(0xB4, 0x53, 0x09)
    private val COLOR_ARTICULATION = Color(0x1F, 0x29, 0x37)
    private val COLOR_RULE = Color(0xD1, 0xD5, 0xDB)

    private const val NOTATION_STEP = 3.2f

    /** Baseline of the 8 under an octave clef, below the staff middle, in staff steps (as the PNG export). */
    private const val CLEF_8_TREBLE_STEPS = 9.0f
    private const val CLEF_8_BASS_STEPS = 6.2f

    /** Length of an un-beamed stem. */
    private const val STEM_LEN = 16.5f
    private const val NOTATION_HEIGHT = NOTATION_STEP * 8f
    private const val NOTATION_TO_TAB_GAP = 22f
    private const val GRAND_STAFF_GAP = 16f
    private const val TAB_LINE_SPACING = 8.5f
    private const val BELOW_SPACE = 34f
    private const val FOOTER_BOTTOM_PAD = 32f

    private val FONT_TITLE = Font(Font.SANS_SERIF, Font.BOLD, 16)
    private val FONT_ARTIST = Font(Font.SANS_SERIF, Font.PLAIN, 10)
    private val FONT_INFO = Font(Font.SANS_SERIF, Font.PLAIN, 8)
    private val FONT_HEADER_SMALL = Font(Font.SANS_SERIF, Font.PLAIN, 7)
    private val FONT_BADGE = Font(Font.SANS_SERIF, Font.BOLD, 7)
    private val FONT_TIMESIG = Font(Font.SANS_SERIF, Font.BOLD, 11)
    private val FONT_FRET = Font(Font.MONOSPACED, Font.BOLD, 8)
    private val FONT_SMALL_BOLD = Font(Font.SANS_SERIF, Font.BOLD, 7)
    private val FONT_CHORD = Font(Font.SANS_SERIF, Font.BOLD, 8)
    private val FONT_FOOTER = Font(Font.SANS_SERIF, Font.PLAIN, 8)

    fun printScore(
        score: Score,
        trackIndex: Int = 0,
        includeStandardNotation: Boolean = true,
    ): Result<String> = runCatching {
        val job = PrinterJob.getPrinterJob()
        job.jobName = score.title.trim().ifEmpty { "GuitarCraft Score" }

        val printable = ScorePrintable(
            score = score,
            trackIndex = trackIndex,
            includeStandardNotation = includeStandardNotation,
        )
        job.setPrintable(printable)

        if (!job.printDialog()) {
            return@runCatching tr("Print cancelled")
        }

        job.print()
        val pages = printable.pageCountFor(job.defaultPage())
        tr("Sent %1 page(s) to the printer", pages)
    }

    private data class PlacedSystem(
        val systemIndex: Int,
        val yTop: Float,
        val aboveSpace: Float,
        val bars: List<BarLayout>,
        val width: Float,
        val xScale: Float,
        /** How far the marks above the staff move up over notes that rise above it (also in [aboveSpace]). */
        val rise: Float = 0f,
        /** How far the tablature moves down to stay clear of low notation. */
        val drop: Float = 0f,
    )

    private data class PrintDocument(
        val title: String,
        val artist: String,
        val trackInfoLine: String,
        val score: Score,
        val scoreLayout: ScoreLayout?,
        val tabStringCount: Int,
        val showStandardNotation: Boolean,
        val contentWidth: Float,
        val contentHeight: Float,
        val pages: List<List<PlacedSystem>>,
        /** Piano grand staff: a second (bass) notation staff below the treble one. */
        val grandStaff: Boolean = false,
        /** Dynamic marks by bar index and beat index of voice 1. */
        val dynamics: Map<Pair<Int, Int>, String> = emptyMap(),
    )

    private class ScorePrintable(
        private val score: Score,
        private val trackIndex: Int,
        private val includeStandardNotation: Boolean,
    ) : Printable {
        private var cachedKey: Pair<Int, Int>? = null
        private var cachedDoc: PrintDocument? = null

        fun pageCountFor(pageFormat: PageFormat): Int = documentFor(pageFormat).pages.size

        private fun documentFor(pageFormat: PageFormat): PrintDocument {
            val w = pageFormat.imageableWidth.toFloat().coerceAtLeast(180f)
            val h = pageFormat.imageableHeight.toFloat().coerceAtLeast(220f)
            val key = (w * 10f).toInt() to (h * 10f).toInt()
            val existing = cachedDoc
            if (existing != null && cachedKey == key) return existing

            val built = buildDocument(
                score = score,
                trackIndex = trackIndex,
                includeStandardNotation = includeStandardNotation,
                contentWidth = w,
                contentHeight = h,
            )
            cachedKey = key
            cachedDoc = built
            return built
        }

        override fun print(graphics: Graphics, pageFormat: PageFormat, pageIndex: Int): Int {
            val doc = documentFor(pageFormat)
            if (pageIndex < 0 || pageIndex >= doc.pages.size) {
                return Printable.NO_SUCH_PAGE
            }

            val g2 = graphics.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
                g2.translate(pageFormat.imageableX, pageFormat.imageableY)

                renderPage(
                    g2 = g2,
                    doc = doc,
                    systems = doc.pages[pageIndex],
                    pageIndex = pageIndex,
                    pageCount = doc.pages.size,
                )
            } finally {
                g2.dispose()
            }
            return Printable.PAGE_EXISTS
        }
    }

    private fun buildDocument(
        score: Score,
        trackIndex: Int,
        includeStandardNotation: Boolean,
        contentWidth: Float,
        contentHeight: Float,
    ): PrintDocument {
        val track = score.tracks.getOrNull(trackIndex) ?: score.tracks.firstOrNull()
        val dynamics = track?.let { dynamicMarks(it) }.orEmpty()
        val title = score.title.trim().ifEmpty { "Untitled Score" }
        val artist = score.artist.trim()
        val showStandard = includeStandardNotation && (track == null || !track.isPercussion)
        val tabStringCount = if (track != null && track.strings.isNotEmpty()) track.strings.size else 6

        val trackInfoLine = if (track == null) {
            "Tempo: ${score.tempo} BPM"
        } else {
            val tName = track.name.trim().ifEmpty { "Track ${track.index + 1}" }
            "$tName  |  ${formatTuning(track)}  |  ${score.tempo} BPM"
        }

        val scoreLayout = if (track != null) {
            ScoreLayoutEngine(maxSystemWidth = contentWidth).layout(score, track)
        } else {
            null
        }

        val grandStaff = showStandard && scoreLayout?.grandStaff == true
        val systems = scoreLayout?.systems.orEmpty()
        val firstPageStartY = if (artist.isNotEmpty()) 68f else 56f
        val nextPageStartY = 28f
        val maxContentY = contentHeight - FOOTER_BOTTOM_PAD

        val pages = mutableListOf<List<PlacedSystem>>()
        if (systems.isEmpty()) {
            pages.add(emptyList())
        } else {
            var currentPage = mutableListOf<PlacedSystem>()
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
                val rise = if (showStandard) max(0f, sys.bars.notationRise(NOTATION_STEP, STEM_LEN) - 3f) else 0f
                val drop = if (showStandard) sys.bars.tabDrop(NOTATION_STEP, STEM_LEN, NOTATION_TO_TAB_GAP, grandStaff) else 0f
                val aboveSpace = rise + when {
                    hasDirectionsOrTempo -> 34f
                    hasTopDecorations -> 28f
                    else -> 20f
                }
                val sysHeight = aboveSpace + notationBlock + drop + tabHeight + BELOW_SPACE +
                    (if (sys.bars.haveDynamics(dynamics)) DYNAMICS_ROW else 0f)

                if (currentPage.isNotEmpty() && cursorY + sysHeight > maxContentY) {
                    pages.add(currentPage)
                    currentPage = mutableListOf()
                    cursorY = nextPageStartY
                }

                val xScale = if (sys.width > contentWidth && sys.width > 0f) {
                    contentWidth / sys.width
                } else {
                    1f
                }

                currentPage.add(
                    PlacedSystem(
                        systemIndex = sys.systemIndex,
                        yTop = cursorY,
                        aboveSpace = aboveSpace,
                        bars = sys.bars,
                        width = sys.width * xScale,
                        xScale = xScale,
                        rise = rise,
                        drop = drop,
                    ),
                )
                cursorY += sysHeight
            }
            if (currentPage.isNotEmpty()) {
                pages.add(currentPage)
            }
        }

        return PrintDocument(
            title = title,
            artist = artist,
            trackInfoLine = trackInfoLine,
            score = score,
            scoreLayout = scoreLayout,
            tabStringCount = tabStringCount,
            showStandardNotation = showStandard,
            contentWidth = contentWidth,
            contentHeight = contentHeight,
            pages = pages,
            grandStaff = grandStaff,
            dynamics = dynamics,
        )
    }

    private fun renderPage(
        g2: Graphics2D,
        doc: PrintDocument,
        systems: List<PlacedSystem>,
        pageIndex: Int,
        pageCount: Int,
    ) {
        if (pageIndex == 0) {
            drawText(g2, 0f, 18f, doc.title, FONT_TITLE, COLOR_TEXT)
            if (doc.artist.isNotEmpty()) {
                drawText(g2, 0f, 33f, doc.artist, FONT_ARTIST, COLOR_MUTED)
            }
            val infoY = if (doc.artist.isNotEmpty()) 46f else 34f
            drawText(g2, 0f, infoY, doc.trackInfoLine, FONT_INFO, COLOR_MUTED)
            drawLine(g2, 0f, infoY + 6f, doc.contentWidth, infoY + 6f, COLOR_RULE, 0.75f)
        } else {
            val runningTitle = if (doc.artist.isNotEmpty()) "${doc.title} - ${doc.artist}" else doc.title
            drawText(g2, 0f, 12f, runningTitle, FONT_INFO, COLOR_MUTED)
            drawLine(g2, 0f, 17f, doc.contentWidth, 17f, COLOR_RULE, 0.5f)
        }

        val scoreLayout = doc.scoreLayout
        if (scoreLayout == null || systems.isEmpty()) {
            if (pageIndex == 0) {
                drawText(g2, 0f, 92f, "No bars to display.", FONT_ARTIST, COLOR_MUTED)
            }
        } else {
            val tabHeight = (doc.tabStringCount - 1) * TAB_LINE_SPACING
            for (sys in systems) {
                val staffTop = sys.yTop + sys.aboveSpace
                val notationTop = staffTop
                val notationMid = notationTop + 4f * NOTATION_STEP
                val bassTop = if (doc.grandStaff) notationTop + NOTATION_HEIGHT + GRAND_STAFF_GAP else null
                val notationBottom = (bassTop ?: notationTop) + NOTATION_HEIGHT
                val tabTop = if (doc.showStandardNotation) notationBottom + NOTATION_TO_TAB_GAP + sys.drop else staffTop
                val tabBottom = tabTop + tabHeight

                renderSystem(
                    g2 = g2,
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

        drawTextCentered(
            g2 = g2,
            cx = doc.contentWidth / 2f,
            baselineY = doc.contentHeight - 8f,
            text = "Page ${pageIndex + 1} / $pageCount",
            font = FONT_FOOTER,
            color = COLOR_MUTED,
        )
    }

    private fun renderSystem(
        g2: Graphics2D,
        doc: PrintDocument,
        scoreLayout: ScoreLayout,
        sys: PlacedSystem,
        staffTop: Float,
        notationTop: Float,
        notationMid: Float,
        bassTop: Float?,
        tabTop: Float,
        tabBottom: Float,
    ) {
        val bassMid = bassTop?.let { it + 4f * NOTATION_STEP }
        val sysEndX = sys.width
        val showStd = doc.showStandardNotation

        if (showStd) {
            for (top in listOfNotNull(notationTop, bassTop)) {
                for (line in 0 until 5) {
                    val y = top + line * (NOTATION_STEP * 2f)
                    drawLine(g2, 0f, y, sysEndX, y, COLOR_LINE, 0.7f)
                }
            }
            if (bassTop != null) drawBrace(g2, -3f, notationTop, bassTop + NOTATION_HEIGHT)
        }

        for (s in 0 until doc.tabStringCount) {
            val y = tabTop + s * TAB_LINE_SPACING
            drawLine(g2, 0f, y, sysEndX, y, COLOR_LINE, 0.75f)
        }

        drawLine(g2, 0f, staffTop, 0f, tabBottom, COLOR_BARLINE, 1.3f)

        drawSystemClefAndTabLabel(
            g2 = g2,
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
            val barX = bar.x * sys.xScale
            val barW = bar.width * sys.xScale
            val barEndX = barX + barW
            val prevMasterBar = if (bar.barIndex > 0) allMasterBars.getOrNull(bar.barIndex - 1) else null

            drawBarHeader(
                g2 = g2,
                bar = bar,
                prevMasterBar = prevMasterBar,
                isFirstInSystem = idxInSys == 0,
                showStandardNotation = showStd,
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
                g2 = g2,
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

            if (showStd) {
                val staves = if (bassMid == null) {
                    listOf(bar to notationMid)
                } else {
                    listOf(bar.onStaff(false) to notationMid, bar.onStaff(true) to bassMid)
                }
                for ((b, mid) in staves) {
                    drawStandardNotationBar(
                        g2 = g2,
                        bar = b,
                        barOriginX = barX,
                        xScale = sys.xScale,
                        notationMid = mid,
                        grandStaff = bassMid != null,
                    )
                }
            }

            drawTabBar(
                g2 = g2,
                bar = bar,
                systemBars = sys.bars,
                idxInSys = idxInSys,
                xScale = sys.xScale,
                stringCount = doc.tabStringCount,
                staffTop = staffTop,
                rise = sys.rise,
                tabTop = tabTop,
                tabBottom = tabBottom,
                dynamics = doc.dynamics,
            )
        }
    }

    private fun drawSystemClefAndTabLabel(
        g2: Graphics2D,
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
            val clefX = 10f * xScale
            if (scoreLayout.useBassClef) {
                drawBassClef(g2, clefX, notationMid)
            } else {
                drawTrebleClef(g2, clefX, notationMid)
            }
            if (scoreLayout.octaveClef && !scoreLayout.isPercussion) {
                val steps = if (scoreLayout.useBassClef) CLEF_8_BASS_STEPS else CLEF_8_TREBLE_STEPS
                drawTextCentered(g2, clefX, notationMid + steps * NOTATION_STEP, "8", FONT_SMALL_BOLD, COLOR_TEXT)
            }
            if (bassMid != null) drawBassClef(g2, clefX, bassMid)

            if (firstBar != null && firstBar.masterBar.keySignature != 0) {
                for ((mid, bass) in listOfNotNull(notationMid to scoreLayout.useBassClef, bassMid?.let { it to true })) {
                    drawKeySignature(
                        g2 = g2,
                        keySignature = firstBar.masterBar.keySignature,
                        useBassClef = bass,
                        startX = 21f * xScale,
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
            drawTextCentered(g2, 7.5f * xScale, ly, letters[i], FONT_SMALL_BOLD, COLOR_MUTED)
        }
    }

    private fun drawTrebleClef(g2: Graphics2D, cx: Float, notationMid: Float) {
        val step = NOTATION_STEP
        val gLineY = notationMid + 2f * step
        val path = Path2D.Float().apply {
            moveTo(cx + 1.2f, notationMid - 5.2f * step)
            curveTo(
                cx + 5.0f, notationMid - 3.2f * step,
                cx - 3.4f, notationMid - 0.8f * step,
                cx + 0.8f, notationMid + 5.2f * step,
            )
            curveTo(
                cx + 1.2f, notationMid + 6.6f * step,
                cx - 3.0f, notationMid + 6.6f * step,
                cx - 3.0f, notationMid + 5.0f * step,
            )
            moveTo(cx + 0.6f, gLineY + 1.8f * step)
            curveTo(
                cx - 4.8f, gLineY + 1.8f * step,
                cx - 4.8f, gLineY - 2.2f * step,
                cx + 0.4f, gLineY - 2.2f * step,
            )
            curveTo(
                cx + 4.4f, gLineY - 2.2f * step,
                cx + 4.4f, gLineY + 1.6f * step,
                cx + 0.4f, gLineY + 1.6f * step,
            )
        }
        g2.color = COLOR_TEXT
        g2.stroke = BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g2.draw(path)
    }

    private fun drawBassClef(g2: Graphics2D, cx: Float, notationMid: Float) {
        val step = NOTATION_STEP
        val fLineY = notationMid - 2f * step
        val path = Path2D.Float().apply {
            moveTo(cx - 3.2f, fLineY)
            curveTo(
                cx - 3.2f, fLineY - 2.6f * step,
                cx + 4.0f, fLineY - 2.6f * step,
                cx + 4.0f, fLineY + 0.4f * step,
            )
            curveTo(
                cx + 4.0f, fLineY + 3.0f * step,
                cx - 0.8f, fLineY + 4.4f * step,
                cx - 3.2f, fLineY + 4.8f * step,
            )
        }
        g2.color = COLOR_TEXT
        g2.stroke = BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g2.draw(path)
        fillCircle(g2, cx - 2.6f, fLineY, 1.4f, COLOR_TEXT)
        fillCircle(g2, cx + 6.2f, fLineY - step, 1.0f, COLOR_TEXT)
        fillCircle(g2, cx + 6.2f, fLineY + step, 1.0f, COLOR_TEXT)
    }

    private fun drawKeySignature(
        g2: Graphics2D,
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
            drawText(g2, startX + i * stepX, y, symbol, FONT_SMALL_BOLD, COLOR_TEXT)
        }
    }

    private fun drawTimeSignature(
        g2: Graphics2D,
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
            drawTextCentered(g2, x, notationTop + 11.5f, numStr, FONT_TIMESIG, COLOR_TEXT)
            drawTextCentered(g2, x, notationMid + 11.5f, denStr, FONT_TIMESIG, COLOR_TEXT)
        } else {
            val tabMid = (tabTop + tabBottom) / 2f
            drawTextCentered(g2, x, tabMid - 2f, numStr, FONT_TIMESIG, COLOR_TEXT)
            drawTextCentered(g2, x, tabMid + 10f, denStr, FONT_TIMESIG, COLOR_TEXT)
        }
    }

    private fun drawBarHeader(
        g2: Graphics2D,
        bar: BarLayout,
        prevMasterBar: MasterBar?,
        isFirstInSystem: Boolean,
        showStandardNotation: Boolean,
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
        drawText(g2, barX + 2f, staffTop - rise - 5f, "${bar.barIndex + 1}", FONT_HEADER_SMALL, COLOR_MUTED)

        val marker = bar.masterBar.marker?.title
        if (!marker.isNullOrBlank()) {
            drawText(g2, barX + 18f, staffTop - rise - 15f, marker.take(28), FONT_CHORD, COLOR_ACCENT)
        }

        if (bar.masterBar.directions.isNotEmpty()) {
            var leftDirX = barX + 2f
            var rightDirX = barEndX - 2f
            val dirBaselineY = staffTop - rise - 24f
            g2.font = FONT_BADGE
            val fm = g2.fontMetrics
            for (dir in bar.masterBar.directions) {
                val dirText = when {
                    dir.symbol.isNotBlank() && dir.label.isNotBlank() && dir.symbol != dir.label -> "${dir.symbol} ${dir.label}"
                    dir.label.isNotBlank() -> dir.label
                    else -> dir.symbol
                }.trim()
                if (dirText.isEmpty()) continue
                val textW = fm.stringWidth(dirText).toFloat()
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
                val rect = Rectangle2D.Float(bx, dirBaselineY - 7.5f, boxW, boxH)
                g2.color = COLOR_BADGE_BG
                g2.fill(rect)
                g2.color = COLOR_ACCENT
                g2.stroke = BasicStroke(0.5f)
                g2.draw(rect)
                drawText(g2, bx + 2.5f, dirBaselineY, dirText, FONT_BADGE, COLOR_ACCENT)
            }
        }

        if (bar.masterBar.alternateEndingMask != 0) {
            val endings = (1..30)
                .filter { (bar.masterBar.alternateEndingMask and (1 shl (it - 1))) != 0 }
                .joinToString(", ") { "$it." }
            if (endings.isNotEmpty()) {
                val bracketY = staffTop - rise - 16f
                drawLine(g2, barX, bracketY, barX, bracketY + 7f, COLOR_BARLINE, 0.9f)
                drawLine(g2, barX, bracketY, max(barX + 10f, barEndX - 3f), bracketY, COLOR_BARLINE, 0.9f)
                drawText(g2, barX + 3f, bracketY + 7f, endings, FONT_SMALL_BOLD, COLOR_TEXT)
            }
        }

        val tsChanged = bar.masterBar.showsTimeSignatureAfter(prevMasterBar)
        val keyChanged = prevMasterBar != null && prevMasterBar.keySignature != bar.masterBar.keySignature
        val keyAccCount = abs(bar.masterBar.keySignature).coerceAtMost(7)

        if (!isFirstInSystem && keyChanged && showStandardNotation && keyAccCount > 0) {
            for ((mid, bass) in listOfNotNull(notationMid to useBassClef, bassTop?.let { it + 4f * NOTATION_STEP to true })) {
                drawKeySignature(
                    g2 = g2,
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
                g2 = g2,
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
                    g2 = g2,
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
    private fun drawBrace(g2: Graphics2D, x: Float, top: Float, bottom: Float) {
        val mid = (top + bottom) / 2f
        val w = 5f
        val path = Path2D.Float()
        for ((from, to) in listOf(top to mid, bottom to mid)) {
            path.moveTo(x + w, from)
            path.curveTo(x - w * 0.2f, from + (to - from) * 0.25f, x + w, from + (to - from) * 0.55f, x - w, to)
        }
        g2.color = COLOR_TEXT
        g2.stroke = BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g2.draw(path)
    }

    private fun drawBarlines(
        g2: Graphics2D,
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
            drawLine(g2, rx, staffTop, rx, tabBottom, COLOR_TEXT, 2.2f)
            drawLine(g2, rx + 3.5f, staffTop, rx + 3.5f, tabBottom, COLOR_BARLINE, 0.8f)
            val dotX = rx + 6.5f
            if (showStandardNotation) {
                for (mid in notationMids) {
                    fillCircle(g2, dotX, mid - NOTATION_STEP, 1.3f, COLOR_TEXT)
                    fillCircle(g2, dotX, mid + NOTATION_STEP, 1.3f, COLOR_TEXT)
                }
            }
            val tabMid = (tabTop + tabBottom) / 2f
            fillCircle(g2, dotX, tabMid - 4.5f, 1.3f, COLOR_TEXT)
            fillCircle(g2, dotX, tabMid + 4.5f, 1.3f, COLOR_TEXT)
        }

        if (masterBar.repeatCount > 0) {
            drawLine(g2, barEndX - 3.5f, staffTop, barEndX - 3.5f, tabBottom, COLOR_BARLINE, 0.8f)
            drawLine(g2, barEndX, staffTop, barEndX, tabBottom, COLOR_TEXT, 2.2f)
            val dotX = barEndX - 6.5f
            if (showStandardNotation) {
                for (mid in notationMids) {
                    fillCircle(g2, dotX, mid - NOTATION_STEP, 1.3f, COLOR_TEXT)
                    fillCircle(g2, dotX, mid + NOTATION_STEP, 1.3f, COLOR_TEXT)
                }
            }
            val tabMid = (tabTop + tabBottom) / 2f
            fillCircle(g2, dotX, tabMid - 4.5f, 1.3f, COLOR_TEXT)
            fillCircle(g2, dotX, tabMid + 4.5f, 1.3f, COLOR_TEXT)

            if (masterBar.repeatCount > 1) {
                drawTextRight(g2, barEndX - 2f, staffTop - rise - 5f, "x${masterBar.repeatCount}", FONT_SMALL_BOLD, COLOR_ACCENT)
            }
        } else when (masterBar.endBarline) {
            BarlineStyle.DOUBLE -> {
                drawLine(g2, barEndX - 2.8f, staffTop, barEndX - 2.8f, tabBottom, COLOR_BARLINE, 0.9f)
                drawLine(g2, barEndX, staffTop, barEndX, tabBottom, COLOR_BARLINE, 1.2f)
            }
            BarlineStyle.FINAL -> {
                drawLine(g2, barEndX - 4.5f, staffTop, barEndX - 4.5f, tabBottom, COLOR_BARLINE, 0.9f)
                drawLine(g2, barEndX, staffTop, barEndX, tabBottom, COLOR_BARLINE, 2.6f)
            }
            BarlineStyle.DASHED -> {
                var dashY = staffTop
                while (dashY < tabBottom) {
                    drawLine(g2, barEndX, dashY, barEndX, minOf(dashY + 3f, tabBottom), COLOR_BARLINE, 0.85f)
                    dashY += 6f
                }
            }
            BarlineStyle.INVISIBLE -> Unit
            BarlineStyle.NORMAL -> drawLine(g2, barEndX, staffTop, barEndX, tabBottom, COLOR_BARLINE, 0.85f)
        }
    }

    private fun drawStandardNotationBar(
        g2: Graphics2D,
        bar: BarLayout,
        barOriginX: Float,
        xScale: Float,
        notationMid: Float,
        grandStaff: Boolean,
    ) {
        val headRx = 3.2f
        val headShift = headRx * 1.55f
        for (voice in bar.staffVoices(grandStaff, headShift / xScale)) {
            drawNotationVoice(g2, voice, barOriginX, xScale, notationMid, headRx, headShift)
        }
    }

    private fun drawNotationVoice(
        g2: Graphics2D,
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
                drawStandardRest(g2, beat.duration, cx, restMid)
                for (dotIdx in 0 until beat.dotCount) {
                    fillCircle(g2, cx + 5.5f + dotIdx * 3f, restMid - NOTATION_STEP, 1.1f, COLOR_TEXT)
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
                    drawLine(g2, cx - 5.5f, ly, cx + 5.5f, ly, COLOR_LINE, 0.75f)
                }
            }
            if (minStep <= -6) {
                for (step in -6 downTo minStep step 2) {
                    val ly = notationMid - step * NOTATION_STEP
                    drawLine(g2, cx - 5.5f, ly, cx + 5.5f, ly, COLOR_LINE, 0.75f)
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

                when (nl.stavePitch.accidental) {
                    1 -> drawText(g2, accidentalX, ny + 2.5f, "#", FONT_SMALL_BOLD, noteColor)
                    -1 -> drawText(g2, accidentalX, ny + 2.5f, "b", FONT_SMALL_BOLD, noteColor)
                    2 -> drawText(g2, accidentalX, ny + 2.5f, "n", FONT_SMALL_BOLD, noteColor)
                }

                if (piece != null) {
                    drawPercussionHead(g2, piece.noteHead, nx, ny, headRx, headRy, isHollow, noteColor)
                } else if (nl.note.isDead) {
                    val r = 2.4f
                    drawLine(g2, nx - r, ny - r, nx + r, ny + r, noteColor, 1.0f)
                    drawLine(g2, nx - r, ny + r, nx + r, ny - r, noteColor, 1.0f)
                } else {
                    drawTiltedOval(
                        g2 = g2,
                        cx = nx,
                        cy = ny,
                        rx = headRx,
                        ry = headRy,
                        angleDeg = -18.0,
                        fillColor = if (isHollow) COLOR_BG else noteColor,
                        strokeColor = if (isHollow) noteColor else null,
                        strokeWidth = 1.1f,
                    )
                }

                for (dotIdx in 0 until beat.dotCount) {
                    val dotY = if (step % 2 == 0) ny - NOTATION_STEP * 0.7f else ny
                    fillCircle(g2, nx + headRx + 2.5f + dotIdx * 3f, dotY, 1.1f, noteColor)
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
                drawLine(g2, stemX, baseY, stemX, tipY, COLOR_TEXT, 0.9f)

                val flags = ScoreLayoutEngine.beamCountForDuration(beat.duration)
                if (flags > 0) {
                    val dir = if (stemUp) 1f else -1f
                    g2.color = COLOR_TEXT
                    g2.stroke = BasicStroke(1.1f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                    for (i in 0 until flags) {
                        val fy = tipY + i * 3.0f * dir
                        g2.draw(
                            QuadCurve2D.Float(
                                stemX, fy,
                                stemX + 4.8f, fy + 2.4f * dir,
                                stemX + 3.6f, fy + 6.4f * dir,
                            ),
                        )
                    }
                }
            }
        }

        for (group in voice.beamGroups) {
            drawNotationBeamGroup(
                g2 = g2,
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
        g2: Graphics2D,
        noteHead: PercussionNoteHead,
        cx: Float,
        cy: Float,
        headRx: Float,
        headRy: Float,
        isHollow: Boolean,
        color: Color,
    ) {
        when (noteHead) {
            PercussionNoteHead.CROSS -> {
                val r = 2.6f
                drawLine(g2, cx - r, cy - r, cx + r, cy + r, color, 1.1f)
                drawLine(g2, cx - r, cy + r, cx + r, cy - r, color, 1.1f)
            }
            PercussionNoteHead.CIRCLE_CROSS -> {
                val r = 2.2f
                drawLine(g2, cx - r, cy - r, cx + r, cy + r, color, 1.0f)
                drawLine(g2, cx - r, cy + r, cx + r, cy - r, color, 1.0f)
                g2.color = color
                g2.stroke = BasicStroke(0.95f)
                g2.draw(Ellipse2D.Float(cx - 3.4f, cy - 3.4f, 6.8f, 6.8f))
            }
            PercussionNoteHead.DIAMOND -> {
                val path = Path2D.Float().apply {
                    moveTo(cx, cy - 2.6f)
                    lineTo(cx + 3.2f, cy)
                    lineTo(cx, cy + 2.6f)
                    lineTo(cx - 3.2f, cy)
                    closePath()
                }
                g2.color = color
                if (isHollow) {
                    g2.stroke = BasicStroke(1.0f)
                    g2.draw(path)
                } else {
                    g2.fill(path)
                }
            }
            PercussionNoteHead.TRIANGLE -> {
                val path = Path2D.Float().apply {
                    moveTo(cx, cy - 2.6f)
                    lineTo(cx + 3.0f, cy + 2.4f)
                    lineTo(cx - 3.0f, cy + 2.4f)
                    closePath()
                }
                g2.color = color
                if (isHollow) {
                    g2.stroke = BasicStroke(1.0f)
                    g2.draw(path)
                } else {
                    g2.fill(path)
                }
            }
            PercussionNoteHead.NORMAL -> {
                drawTiltedOval(
                    g2 = g2,
                    cx = cx,
                    cy = cy,
                    rx = headRx,
                    ry = headRy,
                    angleDeg = -18.0,
                    fillColor = if (isHollow) COLOR_BG else color,
                    strokeColor = if (isHollow) color else null,
                    strokeWidth = 1.1f,
                )
            }
        }
    }

    private fun drawNotationBeamGroup(
        g2: Graphics2D,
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

        val avgStep = beatsInGroup.flatMap { it.notes }.map { it.stavePitch.staffStep }.average().toFloat()
        val stemUp = voice.stemUp ?: (avgStep < 0f)
        val stemOffset = if (stemUp) headRx - 0.5f else -headRx + 0.5f

        val firstBeat = beatsInGroup.first()
        val lastBeat = beatsInGroup.last()
        val firstAvg = firstBeat.notes.map { it.stavePitch.staffStep }.average().toFloat()
        val lastAvg = lastBeat.notes.map { it.stavePitch.staffStep }.average().toFloat()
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
            val bx = barOriginX + bl.xInBar * xScale + 4.5f * xScale + stemOffset
            val t = (bx - x0) / dx
            val by = beamY0 + (beamY1 - beamY0) * t
            val startY = if (stemUp) {
                notationMid - bl.notes.minOf { it.stavePitch.staffStep.coerceIn(-22, 22) } * NOTATION_STEP
            } else {
                notationMid - bl.notes.maxOf { it.stavePitch.staffStep.coerceIn(-22, 22) } * NOTATION_STEP
            }
            drawLine(g2, bx, startY, bx, by, COLOR_TEXT, 0.9f)
        }

        val beamThickness = 2.1f
        val beamSpacing = 3.2f
        val dir = if (stemUp) 1f else -1f
        drawLine(g2, x0, beamY0, x1, beamY1, COLOR_TEXT, beamThickness)

        for (level in 2..group.maxBeams) {
            val yShift = (level - 1) * beamSpacing * dir
            var runStart: Int? = null
            for (idx in beatsInGroup.indices) {
                val bc = ScoreLayoutEngine.beamCountForDuration(beatsInGroup[idx].beat.duration)
                if (bc >= level) {
                    if (runStart == null) runStart = idx
                } else if (runStart != null) {
                    drawNotationSubBeam(
                        g2, beatsInGroup, runStart, idx - 1,
                        x0, dx, beamY0, beamY1, yShift, stemOffset, barOriginX, xScale, beamThickness * 0.85f,
                    )
                    runStart = null
                }
            }
            if (runStart != null) {
                drawNotationSubBeam(
                    g2, beatsInGroup, runStart, beatsInGroup.lastIndex,
                    x0, dx, beamY0, beamY1, yShift, stemOffset, barOriginX, xScale, beamThickness * 0.85f,
                )
            }
        }
    }

    private fun drawNotationSubBeam(
        g2: Graphics2D,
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
        drawLine(g2, sx, sy, ex, ey, COLOR_TEXT, thickness)
    }

    private fun drawStandardRest(
        g2: Graphics2D,
        duration: Duration,
        cx: Float,
        notationMid: Float,
    ) {
        when (duration) {
            Duration.WHOLE -> fillRect(g2, cx - 3.5f, notationMid - 2f * NOTATION_STEP, 7f, 2.6f, COLOR_TEXT)
            Duration.HALF -> fillRect(g2, cx - 3.5f, notationMid - 2.6f, 7f, 2.6f, COLOR_TEXT)
            Duration.QUARTER -> {
                drawLine(g2, cx - 1.5f, notationMid - 5.5f, cx + 2.0f, notationMid - 2.0f, COLOR_TEXT, 1.3f)
                drawLine(g2, cx + 2.0f, notationMid - 2.0f, cx - 1.5f, notationMid + 1.2f, COLOR_TEXT, 1.3f)
                drawLine(g2, cx - 1.5f, notationMid + 1.2f, cx + 1.5f, notationMid + 4.2f, COLOR_TEXT, 1.3f)
                g2.color = COLOR_TEXT
                g2.stroke = BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g2.draw(
                    QuadCurve2D.Float(
                        cx + 1.5f, notationMid + 4.2f,
                        cx - 2.0f, notationMid + 4.0f,
                        cx - 0.8f, notationMid + 6.4f,
                    ),
                )
            }
            else -> {
                val hooks = ScoreLayoutEngine.beamCountForDuration(duration).coerceAtLeast(1)
                val topY = notationMid - 4f
                val botY = notationMid + 5f
                drawLine(g2, cx + 1.6f, topY, cx - 1.6f, botY, COLOR_TEXT, 1.1f)
                for (i in 0 until hooks) {
                    val hy = topY + i * 2.8f
                    val hx = cx + 1.6f - i * 0.9f
                    fillCircle(g2, hx - 2.0f, hy + 0.4f, 1.3f, COLOR_TEXT)
                    drawLine(g2, hx - 2.0f, hy + 0.8f, hx, hy, COLOR_TEXT, 1.0f)
                }
            }
        }
    }

    private fun drawTabBar(
        g2: Graphics2D,
        bar: BarLayout,
        systemBars: List<BarLayout>,
        idxInSys: Int,
        xScale: Float,
        stringCount: Int,
        staffTop: Float,
        /** How far the marks above the staff move up over notes that rise above it. */
        rise: Float,
        tabTop: Float,
        tabBottom: Float,
        dynamics: Map<Pair<Int, Int>, String>,
    ) {
        val barOriginX = bar.x * xScale
        val rhythm = bar.rhythmVoice()
        val beamedIndices = HashSet<Int>()
        for (group in rhythm.beamGroups) {
            for (i in group.startBeatIndex..group.endBeatIndex) {
                beamedIndices.add(i)
            }
        }

        g2.font = FONT_FRET
        val fretFm = g2.fontMetrics

        for ((voiceIndex, bl) in bar.tabBeats()) {
            val beat = bl.beat
            val beatX = barOriginX + bl.xInBar * xScale
            val beatCenterX = beatX + 4.5f * xScale

            val chordOrText = beat.chordName?.takeIf { it.isNotBlank() } ?: beat.text?.takeIf { it.isNotBlank() }
            if (chordOrText != null) {
                drawText(g2, beatX, staffTop - rise - 13f, chordOrText.take(16), FONT_CHORD, COLOR_TEXT)
            }

            val tempoBpm = beat.automation?.tempoBpm
            if (tempoBpm != null && tempoBpm > 0) {
                val tempoBaselineY = if (chordOrText != null) staffTop - rise - 22f else staffTop - rise - 13f
                drawText(g2, beatX, tempoBaselineY, "$tempoBpm bpm", FONT_BADGE, COLOR_ACCENT)
            }

            val hasPalmMute = bl.notes.any { it.note.effects.palmMute }
            val hasVibrato = beat.effects.vibrato || bl.notes.any { it.note.effects.vibrato }
            if (hasPalmMute) {
                drawText(g2, beatX, staffTop - rise - 4f, "P.M.", FONT_SMALL_BOLD, COLOR_ARTICULATION)
            }
            if (hasVibrato) {
                val vibY = staffTop - rise - (if (hasPalmMute) 10.5f else 4.5f)
                drawVibratoWave(g2, beatX, beatX + max(11f, bl.width * xScale * 0.7f), vibY)
            }

            if (beat.isRest) {
                val tabMid = (tabTop + tabBottom) / 2f
                when (beat.duration) {
                    Duration.WHOLE -> fillRect(g2, beatCenterX - 2.8f, tabMid - 3.6f, 5.6f, 2.0f, COLOR_TEXT)
                    Duration.HALF -> fillRect(g2, beatCenterX - 2.8f, tabMid - 2.0f, 5.6f, 2.0f, COLOR_TEXT)
                    else -> {
                        fillRect(g2, beatCenterX - 3.2f, tabMid - 4f, 6.4f, 8f, COLOR_BG)
                        drawTextCentered(g2, beatCenterX, tabMid + 2.8f, "r", FONT_FRET, COLOR_MUTED)
                    }
                }
                continue
            }

            if (beat.isEmpty) continue

            for (nl in bl.notes) {
                val note = nl.note
                if (note.string !in 1..stringCount) continue
                val ny = tabTop + (note.string - 1) * TAB_LINE_SPACING
                val label = formatTabNoteLabel(note)
                val labelW = fretFm.stringWidth(label).toFloat()
                val maskW = labelW + 2.8f
                val maskH = 7.4f
                val noteColor = if (note.isGhost) COLOR_MUTED else COLOR_TEXT
                val (fretShift, drawNumber) = placeTabFret(fretFm, bar, voiceIndex, bl, note)
                val noteCenterX = beatCenterX + fretShift

                if (drawNumber) {
                    fillRect(g2, noteCenterX - maskW / 2f, ny - maskH / 2f, maskW, maskH, COLOR_BG)
                    drawTextCentered(g2, noteCenterX, ny + 2.7f, label, FONT_FRET, noteColor)
                }

                val noteRightX = noteCenterX + labelW / 2f + 1.5f
                if (note.effects.bendPoints.isNotEmpty()) {
                    drawBend(g2, note, noteRightX, ny)
                }

                if (note.effects.slideTypes.isNotEmpty()) {
                    drawSlide(g2, note, findAdjacentBeatNote(fretFm, listOf(bar), 0, voiceIndex, bl.beatIndex, note.string, forward = true, xScale = xScale), noteRightX, ny, fretFm)
                }

                if (note.isTied) {
                    val prevX = findAdjacentBeatNote(fretFm, systemBars, idxInSys, voiceIndex, bl.beatIndex, note.string, forward = false, xScale = xScale)?.second
                    val targetY = ny - 3.2f
                    g2.color = COLOR_ARTICULATION
                    g2.stroke = BasicStroke(0.85f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                    if (prevX != null) {
                        g2.draw(
                            QuadCurve2D.Float(
                                prevX + 3.2f, targetY,
                                (prevX + noteCenterX) / 2f, targetY - 4.5f,
                                noteCenterX - 3.2f, targetY,
                            ),
                        )
                    } else {
                        g2.draw(
                            QuadCurve2D.Float(
                                noteCenterX - 10f, targetY - 2f,
                                noteCenterX - 6f, targetY - 4.5f,
                                noteCenterX - 3.2f, targetY,
                            ),
                        )
                    }
                }

                if (note.effects.hammerOnPullOff) {
                    val nextNote = findAdjacentBeatNote(fretFm, systemBars, idxInSys, voiceIndex, bl.beatIndex, note.string, forward = true, xScale = xScale)
                    val arcY = ny - 3.5f
                    val endX = nextNote?.second?.minus(3.2f) ?: (noteCenterX + 12f)
                    val midX = (noteCenterX + 3.2f + endX) / 2f
                    g2.color = COLOR_ACCENT
                    g2.stroke = BasicStroke(0.85f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                    g2.draw(QuadCurve2D.Float(noteCenterX + 3.2f, arcY, midX, arcY - 5f, endX, arcY))
                    val hopoLabel = when {
                        nextNote == null -> "H/P"
                        nextNote.first.fret > note.fret -> "H"
                        nextNote.first.fret < note.fret -> "P"
                        else -> "H/P"
                    }
                    drawTextCentered(g2, midX, arcY - 4f, hopoLabel, FONT_BADGE, COLOR_ACCENT)
                }
            }

            if (voiceIndex == rhythm.voiceIndex && bl.beatIndex !in beamedIndices && beat.duration != Duration.WHOLE && bl.notes.isNotEmpty()) {
                val stemTopY = if (beat.duration == Duration.HALF) tabBottom + 9.5f else tabBottom + 5f
                val stemBotY = tabBottom + 18.5f
                drawLine(g2, beatCenterX, stemTopY, beatCenterX, stemBotY, COLOR_TEXT, 0.9f)

                val flags = ScoreLayoutEngine.beamCountForDuration(beat.duration)
                for (i in 0 until flags) {
                    val fy = stemBotY - i * 2.8f
                    drawLine(g2, beatCenterX, fy, beatCenterX + 4.5f, fy - 3.0f, COLOR_TEXT, 1.1f)
                }
                for (dotIdx in 0 until beat.dotCount) {
                    fillCircle(g2, beatCenterX + 3.5f + dotIdx * 3f, stemBotY - 3f, 1.1f, COLOR_TEXT)
                }
            }
        }

        drawTabBeamGroups(g2, rhythm, barOriginX, xScale, tabBottom)
        drawTupletBrackets(g2, rhythm, barOriginX, xScale, tabBottom + 25f)

        for (bl in bar.beats) {
            val mark = dynamics[bar.barIndex to bl.beatIndex] ?: continue
            val cx = barOriginX + bl.xInBar * xScale + 4.5f * xScale
            drawTextCentered(g2, cx, tabBottom + 34f, mark, FONT_CHORD, COLOR_TEXT)
        }
    }

    private fun drawTabBeamGroups(
        g2: Graphics2D,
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
                drawLine(g2, sx, stemTopY, sx, beamY, COLOR_TEXT, 0.9f)
                for (dotIdx in 0 until bl.beat.dotCount) {
                    fillCircle(g2, sx + 3.2f + dotIdx * 3f, beamY - 3.8f, 1.1f, COLOR_TEXT)
                }
            }

            val xStart = barOriginX + beats.first().xInBar * xScale + 4.5f * xScale
            val xEnd = barOriginX + beats.last().xInBar * xScale + 4.5f * xScale
            drawLine(g2, xStart, beamY, xEnd, beamY, COLOR_TEXT, beamThickness)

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
                        drawLine(g2, sx, ly, ex, ly, COLOR_TEXT, beamThickness * 0.85f)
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
                    drawLine(g2, sx, ly, ex, ly, COLOR_TEXT, beamThickness * 0.85f)
                }
            }
        }
    }

    private fun drawTupletBrackets(
        g2: Graphics2D,
        voice: VoiceLayout,
        barOriginX: Float,
        xScale: Float,
        y: Float,
    ) {
        g2.font = FONT_SMALL_BOLD
        val fm = g2.fontMetrics
        for (span in voice.tupletSpans) {
            val first = voice.beats.getOrNull(span.startBeatIndex) ?: continue
            val last = voice.beats.getOrNull(span.endBeatIndex) ?: continue
            val x1 = barOriginX + first.xInBar * xScale + 1.5f
            val x2 = barOriginX + last.xInBar * xScale + 7.5f * xScale
            if (x2 <= x1) continue
            val midX = (x1 + x2) / 2f
            val label = span.enters.toString()
            val gapHalf = fm.stringWidth(label) / 2f + 2f

            drawLine(g2, x1, y - 3f, x1, y, COLOR_MUTED, 0.75f)
            drawLine(g2, x2, y - 3f, x2, y, COLOR_MUTED, 0.75f)
            if (midX - gapHalf > x1) {
                drawLine(g2, x1, y, midX - gapHalf, y, COLOR_MUTED, 0.75f)
            }
            if (x2 > midX + gapHalf) {
                drawLine(g2, midX + gapHalf, y, x2, y, COLOR_MUTED, 0.75f)
            }
            drawTextCentered(g2, midX, y + 2.2f, label, FONT_SMALL_BOLD, COLOR_MUTED)
        }
    }

    private fun drawBend(g2: Graphics2D, note: Note, startX: Float, startY: Float) {
        val maxVal = note.effects.bendPoints.maxOfOrNull { it.value } ?: 100
        val label = formatBendValue(maxVal)
        val endX = startX + 7.5f
        val endY = startY - 9f
        g2.color = COLOR_BEND
        g2.stroke = BasicStroke(0.95f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g2.draw(QuadCurve2D.Float(startX, startY, startX + 6.8f, startY - 0.8f, endX, endY))
        drawLine(g2, endX, endY, endX - 2.0f, endY + 2.5f, COLOR_BEND, 0.95f)
        drawLine(g2, endX, endY, endX + 2.0f, endY + 2.5f, COLOR_BEND, 0.95f)
        drawTextCentered(g2, endX, endY - 1.5f, label, FONT_BADGE, COLOR_BEND)
    }

    private fun drawSlide(
        g2: Graphics2D,
        note: Note,
        next: Pair<Note, Float>?,
        noteRightX: Float,
        ny: Float,
        fretFm: FontMetrics,
    ) {
        val types = note.effects.slideTypes
        val isConnecting = SlideType.SHIFT in types || SlideType.LEGATO in types

        if (isConnecting && next != null) {
            val nextW = fretFm.stringWidth(formatTabNoteLabel(next.first)).toFloat()
            val endX = (next.second - nextW / 2f - 1.5f).coerceAtLeast(noteRightX + 3f)
            val deltaY = when {
                next.first.fret > note.fret -> -2.8f
                next.first.fret < note.fret -> 2.8f
                else -> 0f
            }
            drawLine(g2, noteRightX, ny - deltaY * 0.5f, endX, ny + deltaY * 0.5f, COLOR_ARTICULATION, 0.95f)
        } else {
            val slope = if (SlideType.OUT_UP in types || SlideType.IN_BELOW in types) -3f else 3f
            val offsetX = if (SlideType.IN_BELOW in types || SlideType.IN_ABOVE in types) -10f else 1.5f
            val sx = noteRightX + offsetX
            val ex = sx + 6.5f
            drawLine(g2, sx, ny - slope, ex, ny + slope, COLOR_ARTICULATION, 0.95f)
        }
    }

    private fun drawVibratoWave(g2: Graphics2D, xStart: Float, xEnd: Float, y: Float) {
        val step = 2.8f
        val amp = 1.3f
        var x = xStart
        var up = true
        g2.color = COLOR_ACCENT
        g2.stroke = BasicStroke(0.85f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        while (x + step <= xEnd) {
            val mid = x + step / 2f
            val next = x + step
            g2.draw(QuadCurve2D.Float(x, y, mid, y + (if (up) -amp else amp), next, y))
            x = next
            up = !up
        }
    }

    private fun findAdjacentBeatNote(
        fretFm: FontMetrics,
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
        return matching to ((bar.x + beat.xInBar) * xScale + 4.5f * xScale + placeTabFret(fretFm, bar, voiceIndex, beat, matching).first)
    }

    private fun placeTabFret(fretFm: FontMetrics, bar: BarLayout, voiceIndex: Int, bl: BeatLayout, note: Note): Pair<Float, Boolean> =
        bar.placeFret(voiceIndex, bl, note, FRET_SHIFT, 1.6f) { fretFm.stringWidth(formatTabNoteLabel(it)) / 2f }

    private fun drawLine(g2: Graphics2D, x1: Float, y1: Float, x2: Float, y2: Float, color: Color, strokeWidth: Float) {
        g2.color = color
        g2.stroke = BasicStroke(strokeWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g2.draw(Line2D.Float(x1, y1, x2, y2))
    }

    private fun fillRect(g2: Graphics2D, x: Float, y: Float, w: Float, h: Float, color: Color) {
        g2.color = color
        g2.fill(Rectangle2D.Float(x, y, w, h))
    }

    private fun fillCircle(g2: Graphics2D, cx: Float, cy: Float, r: Float, color: Color) {
        g2.color = color
        g2.fill(Ellipse2D.Float(cx - r, cy - r, r * 2f, r * 2f))
    }

    private fun drawTiltedOval(
        g2: Graphics2D,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        angleDeg: Double,
        fillColor: Color?,
        strokeColor: Color?,
        strokeWidth: Float,
    ) {
        val savedTx = g2.transform
        try {
            g2.rotate(Math.toRadians(angleDeg), cx.toDouble(), cy.toDouble())
            val shape = Ellipse2D.Float(cx - rx, cy - ry, rx * 2f, ry * 2f)
            if (fillColor != null) {
                g2.color = fillColor
                g2.fill(shape)
            }
            if (strokeColor != null) {
                g2.color = strokeColor
                g2.stroke = BasicStroke(strokeWidth)
                g2.draw(shape)
            }
        } finally {
            g2.transform = savedTx
        }
    }

    private fun drawText(g2: Graphics2D, x: Float, baselineY: Float, text: String, font: Font, color: Color) {
        g2.font = font
        g2.color = color
        g2.drawString(text, x, baselineY)
    }

    private fun drawTextCentered(g2: Graphics2D, cx: Float, baselineY: Float, text: String, font: Font, color: Color) {
        g2.font = font
        val w = g2.fontMetrics.stringWidth(text)
        g2.color = color
        g2.drawString(text, cx - w / 2f, baselineY)
    }

    private fun drawTextRight(g2: Graphics2D, rightX: Float, baselineY: Float, text: String, font: Font, color: Color) {
        g2.font = font
        val w = g2.fontMetrics.stringWidth(text)
        g2.color = color
        g2.drawString(text, rightX - w, baselineY)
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
