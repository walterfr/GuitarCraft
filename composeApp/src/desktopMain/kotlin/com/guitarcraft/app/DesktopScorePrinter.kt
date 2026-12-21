package com.guitarcraft.app

import com.guitarcraft.export.Java2DPngCanvas
import com.guitarcraft.export.PngPlacedSystem
import com.guitarcraft.export.PngScoreDocument
import com.guitarcraft.export.PngTextAnchor
import com.guitarcraft.export.ScorePngRenderer
import com.guitarcraft.i18n.tr
import com.guitarcraft.model.Score
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.print.PageFormat
import java.awt.print.Printable
import java.awt.print.PrinterJob

/**
 * Desktop OS print renderer for GuitarCraft scores via Java2D [PrinterJob]. Systems are drawn by [ScorePngRenderer].
 */
object DesktopScorePrinter {
    private const val COLOR_MUTED = 0x4B5563

    /** The page is drawn in a page larger by this and scaled down: 1 unit is 0.72 pt. */
    private const val PAGE_SCALE = 0.72f
    private const val TITLE_Y = 24f
    private const val FOOTER_BOTTOM_PAD = 30f
    private const val NEXT_PAGE_START_Y = 28f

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

    private class PrintDocument(
        val content: PngScoreDocument,
        val width: Float,
        val height: Float,
        val pages: List<List<PngPlacedSystem>>,
    )

    internal class ScorePrintable(
        private val score: Score,
        private val trackIndex: Int,
        private val includeStandardNotation: Boolean,
    ) : Printable {
        private var cachedKey: Pair<Int, Int>? = null
        private var cachedDoc: PrintDocument? = null

        fun pageCountFor(pageFormat: PageFormat): Int = documentFor(pageFormat).pages.size

        private fun documentFor(pageFormat: PageFormat): PrintDocument {
            val w = pageFormat.imageableWidth.toFloat().coerceAtLeast(180f) / PAGE_SCALE
            val h = pageFormat.imageableHeight.toFloat().coerceAtLeast(220f) / PAGE_SCALE
            val key = (w * 10f).toInt() to (h * 10f).toInt()
            val existing = cachedDoc
            if (existing != null && cachedKey == key) return existing

            val track = score.tracks.getOrNull(trackIndex) ?: score.tracks.firstOrNull()
            val content = ScorePngRenderer.prepareDocument(
                score = score,
                trackIndex = trackIndex,
                includeStandardNotation = includeStandardNotation && track?.isPercussion != true,
                contentWidth = w,
                groupMultirests = false,
            )
            val built = PrintDocument(content, w, h, paginate(content, h - FOOTER_BOTTOM_PAD))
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
                g2.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
                g2.translate(pageFormat.imageableX, pageFormat.imageableY)
                g2.scale(PAGE_SCALE.toDouble(), PAGE_SCALE.toDouble())
                renderPage(g2, doc, pageIndex)
            } finally {
                g2.dispose()
            }
            return Printable.PAGE_EXISTS
        }
    }

    private fun paginate(content: PngScoreDocument, maxY: Float): List<List<PngPlacedSystem>> {
        val pages = mutableListOf(mutableListOf<PngPlacedSystem>())
        var cursorY = firstSystemY(content)
        for (sys in content.systems) {
            if (pages.last().isNotEmpty() && cursorY + sys.height > maxY) {
                pages.add(mutableListOf())
                cursorY = NEXT_PAGE_START_Y
            }
            pages.last().add(sys.copy(yTop = cursorY))
            cursorY += sys.height
        }
        return pages
    }

    private fun firstSystemY(content: PngScoreDocument): Float = TITLE_Y + content.headerBottomY - ScorePngRenderer.TITLE_Y + 8f

    private fun renderPage(g2: Graphics2D, doc: PrintDocument, pageIndex: Int) {
        val canvas = Java2DPngCanvas(g2)
        val content = doc.content
        if (pageIndex == 0) {
            ScorePngRenderer.drawHeader(canvas, content, left = 0f, width = doc.width, titleY = TITLE_Y)
        } else {
            val runningTitle = if (content.artist.isNotEmpty()) "${content.title} - ${content.artist}" else content.title
            canvas.drawText(0f, 12f, runningTitle, 10f, color = COLOR_MUTED)
        }

        val systems = doc.pages[pageIndex]
        val scoreLayout = content.scoreLayout
        if (scoreLayout == null || systems.isEmpty()) {
            canvas.drawText(0f, firstSystemY(content) + 20f, "No bars to display.", 10f, color = COLOR_MUTED)
        } else {
            g2.translate(-ScorePngRenderer.MARGIN_X.toDouble(), 0.0)
            for (sys in systems) ScorePngRenderer.renderSystem(canvas, content, scoreLayout, sys)
            g2.translate(ScorePngRenderer.MARGIN_X.toDouble(), 0.0)
        }

        canvas.drawText(
            x = doc.width / 2f,
            baselineY = doc.height - 8f,
            text = "Page ${pageIndex + 1} / ${doc.pages.size}",
            fontSize = 11f,
            color = COLOR_MUTED,
            anchor = PngTextAnchor.CENTER,
        )
    }
}
