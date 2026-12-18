package com.guitarcraft.app

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guitarcraft.edit.BeatSelection
import com.guitarcraft.edit.ScoreCursor
import com.guitarcraft.layout.BarLayout
import com.guitarcraft.layout.onStaff
import com.guitarcraft.layout.BeamGroup
import com.guitarcraft.layout.BeatLayout
import com.guitarcraft.layout.MultirestGroup
import com.guitarcraft.layout.MultirestGrouper
import com.guitarcraft.layout.PercussionMap
import com.guitarcraft.layout.PercussionNoteHead
import com.guitarcraft.layout.ScoreLayout
import com.guitarcraft.layout.ScoreLayoutEngine
import com.guitarcraft.layout.VoiceLayout
import com.guitarcraft.layout.dynamicMarks
import com.guitarcraft.model.BarlineStyle
import com.guitarcraft.model.Duration
import com.guitarcraft.model.GraceNote
import com.guitarcraft.model.lyricSyllablesByBeat
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.showsTimeSignatureAfter
import com.guitarcraft.model.showsTimeSignatureAfter
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.SlideType
import com.guitarcraft.model.TimeSignature
import com.guitarcraft.model.Track
import com.guitarcraft.theory.ChordDiagramShape
import com.guitarcraft.theory.MusicTheory
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private data class TabPalette(
    val bg: Color,
    val line: Color,
    val notationLine: Color,
    val barLine: Color,
    val text: Color,
    val mutedText: Color,
    val accent: Color,
    val loop: Color,
    val bend: Color,
    val articulation: Color,
    val stem: Color,
)

private val DarkPalette = TabPalette(
    bg = Color(0xFF14161A),
    line = Color(0xFF4B5563),
    notationLine = Color(0xFF5A6577),
    barLine = Color(0xFF9CA3AF),
    text = Color(0xFFEFE9DC), // brand paper
    mutedText = Color(0xFF9CA3AF),
    accent = Color(0xFF60A5FA),
    loop = Color(0xFF10B981),
    bend = Color(0xFFE8A23A),
    articulation = Color(0xFFCBD5E1),
    stem = Color(0xFFD1D5DB),
)

private val LightPaperPalette = TabPalette(
    bg = Color(0xFFEFE9DC), // brand paper
    line = Color(0xFF6B7280),
    notationLine = Color(0xFF6B7280),
    barLine = Color(0xFF4B5563),
    text = Color(0xFF0B0B0C), // brand ink
    mutedText = Color(0xFF6B7280),
    accent = Color(0xFF2563EB),
    loop = Color(0xFF059669),
    bend = Color(0xFFD97706),
    articulation = Color(0xFF374151),
    stem = Color(0xFF1F2937),
)

/** Design Mode drag handle at a bar's right barline: [rect] in canvas px, [barWidthDp] and [scale] at gesture start. */
private data class DesignHandle(
    val barIndex: Int,
    val rect: Rect,
    val barWidthDp: Float,
    val scale: Float,
)

/** Length of an un-beamed stem on screen. */
private const val NOTATION_STEM_DP = 20f

private data class TrackStripInSystem(
    val track: Track,
    val scoreLayout: ScoreLayout,
    val bars: List<BarLayout>,
    val yOffsetInSystemDp: Float,
    val aboveSpaceDp: Float,
    val tabHeightDp: Float,
    val stripHeightDp: Float,
    val dynamics: Map<Pair<Int, Int>, String>,
    /** How far the marks above this strip's staff move up over notes that rise above it (also in [aboveSpaceDp]). */
    val riseDp: Float = 0f,
    /** How far this strip's tablature moves down to stay clear of low notation. */
    val dropDp: Float = 0f,
)

private data class CellHit(val track: Int, val bar: Int, val beat: Int, val string: Int)

private data class MultiTrackSystem(
    val systemIndex: Int,
    val width: Float,
    val yOffsetDp: Float,
    val heightDp: Float,
    val tracks: List<TrackStripInSystem>,
)

private class TextCache(
    private val measurer: TextMeasurer,
    private val style: TextStyle,
) {
    private val map = HashMap<String, TextLayoutResult>()

    fun measure(text: String): TextLayoutResult =
        map.getOrPut(text) { measurer.measure(text, style = style, softWrap = false, maxLines = 1) }
}

@Composable
fun TabView(
    score: Score,
    track: Track,
    modifier: Modifier = Modifier,
    activeBarIndex: Int? = null,
    activeBeatIndex: Int? = null,
    showStandardNotation: Boolean = true,
    editorCursor: ScoreCursor? = null,
    /** Voice the editor is in, even while [editorCursor] is hidden: range selection counts its beats. */
    voiceIndex: Int = editorCursor?.voiceIndex ?: 0,
    loopStartBar: Int? = null,
    loopEndBar: Int? = null,
    autoScroll: Boolean = true,
    onCellTap: ((barIndex: Int, beatIndex: Int, string: Int) -> Unit)? = null,
    onRangeStart: ((barIndex: Int, beatIndex: Int, string: Int) -> Unit)? = null,
    onRangeExtend: ((barIndex: Int, beatIndex: Int) -> Unit)? = null,
    zoomScale: Float = 1.0f,
    lightPaperTheme: Boolean = false,
    showAllTracks: Boolean = false,
    /** Indices of tracks left out while [showAllTracks] is on. */
    hiddenTracks: Set<Int> = emptySet(),
    /** Called before [onCellTap] and [onRangeStart] with the track under the pointer, while [showAllTracks] is on. */
    onTrackHit: ((trackIndex: Int) -> Unit)? = null,
    showChordDiagrams: Boolean = true,
    selection: BeatSelection? = null,
    enableMultirests: Boolean = false,
    focusActiveTrack: Boolean = false,
    horizontalLayout: Boolean = false,
    designMode: Boolean = false,
    onBarWidthScale: ((barIndex: Int, scale: Float) -> Unit)? = null,
) {
    val zoom = zoomScale.coerceIn(0.6f, 1.8f)
    val palette = if (lightPaperTheme) LightPaperPalette else DarkPalette
    val isMultiTrack = showAllTracks && score.tracks.size > 1
    val maxSystemWidth = if (horizontalLayout) 1_000_000f else 920f

    val textMeasurer = rememberTextMeasurer()
    val layoutEngine = remember(maxSystemWidth) { ScoreLayoutEngine(maxSystemWidth = maxSystemWidth) }
    // Design Mode: live width of the bar being dragged; committed (one undo step) on release only.
    var dragWidth by remember { mutableStateOf<Pair<Int, Float>?>(null) }
    val layoutScore = remember(score, dragWidth) {
        dragWidth?.let { (bi, w) ->
            score.copy(masterBars = score.masterBars.mapIndexed { i, mb -> if (i == bi) mb.copy(widthScale = w) else mb })
        } ?: score
    }
    val rawScoreLayout = remember(layoutScore, track, layoutEngine) { layoutEngine.layout(layoutScore, track) }
    val multirestGroups = remember(score, track, enableMultirests, isMultiTrack) {
        if (enableMultirests && !isMultiTrack) {
            MultirestGrouper.groupEmptyBars(score, track)
        } else {
            emptyMap()
        }
    }
    val scoreLayout = remember(rawScoreLayout, multirestGroups, maxSystemWidth) {
        collapseMultirestLayout(rawScoreLayout, multirestGroups, maxSystemWidth)
    }
    val smuflFont = rememberSmuflFontFamily()
    val density = LocalDensity.current
    val vScrollState = rememberScrollState()
    val hScrollState = rememberScrollState()
    val dimLayerPaint = remember { Paint().apply { alpha = 0.35f } }

    val chordDiagrams = remember(score, showChordDiagrams) {
        if (!showChordDiagrams) {
            emptyMap()
        } else {
            val map = HashMap<String, ChordDiagramShape>()
            for (t in score.tracks) {
                for (b in t.bars) {
                    for (v in b.voices) {
                        for (beat in v.beats) {
                            val cname = beat.chordName
                            if (!cname.isNullOrBlank() && cname !in map) {
                                MusicTheory.findChordDiagram(cname)?.let { map[cname] = it }
                            }
                        }
                    }
                }
            }
            map
        }
    }

    val dynamics = remember(track) { dynamicMarks(track) }
    val lyricMaps = remember(track) { track.lyrics.take(2).map { lyricSyllablesByBeat(track, it) } }

    val noteStyle = remember(lightPaperTheme, zoom) {
        TextStyle(
            color = palette.text,
            fontSize = (11f * zoom).sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
        )
    }
    val metaStyle = remember(lightPaperTheme, zoom) {
        TextStyle(
            color = palette.mutedText,
            fontSize = (10f * zoom).sp,
            fontFamily = FontFamily.Monospace,
        )
    }
    val markerStyle = remember(lightPaperTheme, zoom) {
        TextStyle(
            color = palette.accent,
            fontSize = (10f * zoom).sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
    val smallStyle = remember(lightPaperTheme, zoom) {
        TextStyle(
            color = palette.articulation,
            fontSize = (9f * zoom).sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
        )
    }
    val cueStyle = remember(lightPaperTheme, zoom) {
        TextStyle(
            color = palette.mutedText,
            fontSize = (8f * zoom).sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
        )
    }
    val timeSigStyle = remember(lightPaperTheme, zoom) {
        TextStyle(
            color = palette.text,
            fontSize = (12f * zoom).sp,
            fontWeight = FontWeight.ExtraBold,
            fontFamily = FontFamily.Monospace,
        )
    }

    val noteCache = remember(textMeasurer, noteStyle, lightPaperTheme, zoom) { TextCache(textMeasurer, noteStyle) }
    val metaCache = remember(textMeasurer, metaStyle, lightPaperTheme, zoom) { TextCache(textMeasurer, metaStyle) }
    val markerCache = remember(textMeasurer, markerStyle, lightPaperTheme, zoom) { TextCache(textMeasurer, markerStyle) }
    val smallCache = remember(textMeasurer, smallStyle, lightPaperTheme, zoom) { TextCache(textMeasurer, smallStyle) }
    val cueCache = remember(textMeasurer, cueStyle, lightPaperTheme, zoom) { TextCache(textMeasurer, cueStyle) }
    val timeSigCache = remember(textMeasurer, timeSigStyle, lightPaperTheme, zoom) { TextCache(textMeasurer, timeSigStyle) }

    val notationStepDp = 3.2f
    val notationHeightDp = notationStepDp * 8f
    val notationToTabGapDp = 32f
    val tabLineSpacingDp = 14f

    val hasChordDiagramsOnTrack = remember(scoreLayout, chordDiagrams, showChordDiagrams) {
        showChordDiagrams && chordDiagrams.isNotEmpty() && scoreLayout.systems.any { sys ->
            sys.bars.any { b -> barHasChordDiagram(b, chordDiagrams) }
        }
    }
    val hasDirectionsOrTempo = remember(score) {
        score.masterBars.any { it.directions.isNotEmpty() } ||
            score.tracks.any { t ->
                t.bars.any { b -> b.voices.any { v -> v.beats.any { it.automation?.tempoBpm != null } } }
            }
    }

    val trackLabelWidthDp = if (isMultiTrack) 76f else 0f
    val leftMarginDp = 16f + trackLabelWidthDp
    val rightMarginDp = 16f
    val topMarginDp = when {
        hasChordDiagramsOnTrack && hasDirectionsOrTempo -> 86f
        hasChordDiagramsOnTrack -> 72f
        hasDirectionsOrTempo -> 50f
        else -> 40f
    }
    val aboveSpaceDp = when {
        hasChordDiagramsOnTrack && hasDirectionsOrTempo -> 84f
        hasChordDiagramsOnTrack -> 70f
        hasDirectionsOrTempo -> 48f
        else -> 38f
    }
    val tabHeightDp = (scoreLayout.stringCount - 1) * tabLineSpacingDp
    // Lyrics sit below the rhythm stems/tuplets, one 12dp row per shown line.
    val belowTabSpaceDp = 44f + track.lyrics.take(2).size * LYRIC_ROW_DP
    val systemStepDp = aboveSpaceDp +
        (if (showStandardNotation) notationBlockHeightDp(notationHeightDp, scoreLayout.grandStaff) + notationToTabGapDp else 0f) +
        tabHeightDp +
        belowTabSpaceDp
    // Staff top of each system below the top margin, then the end of the last one.
    // How far each system's marks above the staff move up over notes that rise above it; its space above grows as much.
    val systemRisesDp = remember(scoreLayout, showStandardNotation) {
        scoreLayout.systems.map { if (showStandardNotation) max(0f, it.bars.notationRise(notationStepDp, NOTATION_STEM_DP) - 3f) else 0f }
    }
    // How far each system's tablature, and all that hangs on it, moves down to stay clear of low notation.
    val systemDropsDp = remember(scoreLayout, showStandardNotation) {
        scoreLayout.systems.map {
            if (showStandardNotation) it.bars.tabDrop(notationStepDp, NOTATION_STEM_DP, notationToTabGapDp, scoreLayout.grandStaff) else 0f
        }
    }
    val systemTopsDp = remember(scoreLayout, dynamics, systemStepDp, systemRisesDp, systemDropsDp) {
        scoreLayout.systems.withIndex().runningFold(systemRisesDp.firstOrNull() ?: 0f) { y, (i, sys) ->
            y + systemStepDp + systemDropsDp[i] + (if (sys.bars.haveDynamics(dynamics)) DYNAMICS_ROW else 0f) + (systemRisesDp.getOrNull(i + 1) ?: 0f)
        }
    }

    val multiTrackSystems = remember(
        layoutScore,
        hiddenTracks,
        isMultiTrack,
        showStandardNotation,
        showChordDiagrams,
        chordDiagrams,
        maxSystemWidth,
        hasDirectionsOrTempo,
    ) {
        if (!isMultiTrack) {
            emptyList()
        } else {
            buildMultiTrackSystems(
                score = layoutScore,
                tracks = layoutScore.tracks.filter { it.index !in hiddenTracks },
                layoutEngine = layoutEngine,
                maxSystemWidth = maxSystemWidth,
                showStandardNotation = showStandardNotation,
                notationHeightDp = notationHeightDp,
                notationToTabGapDp = notationToTabGapDp,
                tabLineSpacingDp = tabLineSpacingDp,
                showChordDiagrams = showChordDiagrams,
                chordDiagrams = chordDiagrams,
                hasDirectionsOrTempo = hasDirectionsOrTempo,
            )
        }
    }

    val smuflFontSize = remember(density, notationStepDp, zoom) {
        with(density) { (notationStepDp * 8f * zoom).dp.toSp() }
    }
    val smuflStyle = remember(smuflFont, smuflFontSize, lightPaperTheme) {
        smuflFont?.let {
            TextStyle(
                color = palette.text,
                fontSize = smuflFontSize,
                fontFamily = it,
            )
        }
    }
    val smuflCache = remember(textMeasurer, smuflStyle, lightPaperTheme, zoom) {
        smuflStyle?.let { TextCache(textMeasurer, it) }
    }
    val dynamicsCache = remember(textMeasurer, smuflStyle, lightPaperTheme, zoom) {
        TextCache(
            textMeasurer,
            smuflStyle?.copy(fontSize = smuflFontSize * 0.65f)
                ?: TextStyle(color = palette.text, fontSize = (8f * zoom).sp, fontWeight = FontWeight.Bold),
        )
    }

    val effectiveActiveBarIndex = remember(activeBarIndex, multirestGroups) {
        if (activeBarIndex == null || multirestGroups.isEmpty()) {
            activeBarIndex
        } else {
            val containing = multirestGroups.values.firstOrNull { g ->
                g.count > 1 && activeBarIndex in g.startBarIndex until (g.startBarIndex + g.count)
            }
            containing?.startBarIndex ?: activeBarIndex
        }
    }

    LaunchedEffect(
        effectiveActiveBarIndex,
        activeBeatIndex,
        autoScroll,
        scoreLayout,
        multiTrackSystems,
        isMultiTrack,
        track,
        showStandardNotation,
        zoom,
        hasChordDiagramsOnTrack,
        horizontalLayout,
    ) {
        if (!autoScroll || effectiveActiveBarIndex == null) return@LaunchedEffect
        val paddingPx = with(density) { 12.dp.toPx() }
        val dpPx = with(density) { 1.dp.toPx() * zoom }

        val (targetTopPx, targetBottomPx) = if (isMultiTrack) {
            val sys = multiTrackSystems.firstOrNull { s ->
                s.tracks.firstOrNull()?.bars?.any { it.barIndex == effectiveActiveBarIndex } == true
            } ?: return@LaunchedEffect
            val sysTopPx = (paddingPx + sys.yOffsetDp * dpPx).coerceAtLeast(0f)
            val sysHeightPx = sys.heightDp * dpPx
            val activeStrip = sys.tracks.firstOrNull { it.track.index == track.index }
            val vh = vScrollState.viewportSize.toFloat()
            if (activeStrip != null && vh > 0f && sysHeightPx > vh) {
                val st = sysTopPx + activeStrip.yOffsetInSystemDp * dpPx
                st to (st + activeStrip.stripHeightDp * dpPx)
            } else {
                sysTopPx to (sysTopPx + sysHeightPx)
            }
        } else {
            val sys = scoreLayout.systems.firstOrNull { s ->
                s.bars.any { it.barIndex == effectiveActiveBarIndex }
            } ?: return@LaunchedEffect
            val topMarginPx = topMarginDp * dpPx
            val aboveSpacePx = aboveSpaceDp * dpPx
            val systemStepPx = (systemTopsDp[sys.systemIndex + 1] - systemTopsDp[sys.systemIndex]) * dpPx
            val sysTopPx = (paddingPx + topMarginPx + systemTopsDp[sys.systemIndex] * dpPx - aboveSpacePx).coerceAtLeast(0f)
            sysTopPx to (sysTopPx + systemStepPx)
        }

        val viewTop = vScrollState.value.toFloat()
        val viewHeight = vScrollState.viewportSize.toFloat()
        if (viewHeight <= 0f || targetTopPx < viewTop || targetBottomPx > viewTop + viewHeight) {
            val target = targetTopPx.toInt().coerceIn(0, vScrollState.maxValue)
            if (target != vScrollState.value) {
                vScrollState.animateScrollTo(target)
            }
        }

        if (horizontalLayout) {
            val bar = if (isMultiTrack) {
                val sys = multiTrackSystems.firstOrNull()
                val activeStrip = sys?.tracks?.firstOrNull { it.track.index == track.index } ?: sys?.tracks?.firstOrNull()
                activeStrip?.bars?.firstOrNull { it.barIndex == effectiveActiveBarIndex }
            } else {
                scoreLayout.systems.firstOrNull()?.bars?.firstOrNull { it.barIndex == effectiveActiveBarIndex }
            }
            if (bar != null) {
                val beat = activeBeatIndex?.let { bar.beats.getOrNull(it) }
                val targetLeftPx = paddingPx + leftMarginDp * dpPx + (bar.x + (beat?.xInBar ?: 0f)) * dpPx
                val targetRightPx = targetLeftPx + ((beat?.width ?: bar.width) * dpPx)
                val viewLeft = hScrollState.value.toFloat()
                val viewWidth = hScrollState.viewportSize.toFloat()
                if (viewWidth > 0f && (targetLeftPx < viewLeft || targetRightPx > viewLeft + viewWidth)) {
                    val targetX = (targetLeftPx - viewWidth * 0.25f).toInt().coerceIn(0, hScrollState.maxValue)
                    if (targetX != hScrollState.value) {
                        hScrollState.animateScrollTo(targetX)
                    }
                }
            }
        }
    }

    val contentWidth = if (isMultiTrack) {
        multiTrackSystems.maxOfOrNull { it.width } ?: 0f
    } else {
        scoreLayout.totalWidth
    }
    val totalWidthDp = ((max(320f, contentWidth) + leftMarginDp + rightMarginDp) * zoom).dp
    val totalHeightUnscaledDp = if (isMultiTrack) {
        (multiTrackSystems.lastOrNull()?.let { it.yOffsetDp + it.heightDp } ?: 120f) + 24f
    } else {
        topMarginDp + max(systemStepDp, systemTopsDp.last()) + 24f
    }
    val totalHeightDp = (totalHeightUnscaledDp * zoom).dp

    val loopRange = if (loopStartBar != null && loopEndBar != null) {
        min(loopStartBar, loopEndBar)..max(loopStartBar, loopEndBar)
    } else {
        null
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bg),
    ) {
        if (scoreLayout.isPercussion) {
            PercussionLegendStrip(palette = palette)
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(vScrollState)
                .horizontalScroll(hScrollState)
                .padding(12.dp),
        ) {
        // A tap without an editor cursor seeks playback, which counts the beats of voice 1.
        val tapVoice by rememberUpdatedState(editorCursor?.voiceIndex ?: 0)
        val rangeVoice by rememberUpdatedState(voiceIndex)

        /** Index of the beat nearest to [x], in the voice the editor will be in once its cursor is in this bar. */
        fun nearestBeat(track: Track, bar: BarLayout, voice: Int, x: Float, dp: Float): Int {
            val voiceInBar = min(voice, track.bars.getOrNull(bar.barIndex)?.voices?.lastIndex ?: 0)
            return bar.beatsOfVoice(voiceInBar).minByOrNull { bl ->
                abs(x - (leftMarginDp * dp + (bar.x + bl.xInBar) * dp + 5f * dp))
            }?.beatIndex ?: 0
        }

        fun hitCell(offset: Offset, voice: Int): CellHit? {
            val dp = density.density * zoom
            val leftMargin = leftMarginDp * dp
            val notationHeight = notationHeightDp * dp
            val notationToTabGap = notationToTabGapDp * dp
            val tabLineSpacing = tabLineSpacingDp * dp

            if (isMultiTrack) {
                val sys = multiTrackSystems.firstOrNull { s ->
                    val sTop = s.yOffsetDp * dp
                    offset.y in sTop..(sTop + s.heightDp * dp)
                } ?: return null

                val strip = sys.tracks.firstOrNull { st ->
                    val stTop = (sys.yOffsetDp + st.yOffsetInSystemDp) * dp
                    offset.y in stTop..(stTop + st.stripHeightDp * dp)
                } ?: sys.tracks.minByOrNull { st ->
                    val stMid = (sys.yOffsetDp + st.yOffsetInSystemDp + st.stripHeightDp * 0.5f) * dp
                    abs(offset.y - stMid)
                } ?: return null

                val bar = strip.bars.firstOrNull { b ->
                    val bx = leftMargin + b.x * dp
                    offset.x in bx..(bx + b.width * dp)
                } ?: return null

                val beatIndex = nearestBeat(strip.track, bar, voice, offset.x, dp)

                val staffTop = (sys.yOffsetDp + strip.yOffsetInSystemDp + strip.aboveSpaceDp) * dp
                val tabTop = if (showStandardNotation) {
                    staffTop + notationBlockHeightDp(notationHeightDp, strip.scoreLayout.grandStaff) * dp + notationToTabGap + strip.dropDp * dp
                } else {
                    staffTop
                }
                val string = (((offset.y - tabTop) / tabLineSpacing).roundToInt() + 1)
                    .coerceIn(1, strip.scoreLayout.stringCount)

                return CellHit(strip.track.index, bar.barIndex, beatIndex, string)
            } else {
                val topMargin = topMarginDp * dp
                val aboveSpace = aboveSpaceDp * dp

                val system = scoreLayout.systems.firstOrNull { sys ->
                    offset.y in (topMargin + systemTopsDp[sys.systemIndex] * dp - aboveSpace)..
                        (topMargin + systemTopsDp[sys.systemIndex + 1] * dp - aboveSpace)
                } ?: return null

                val bar = system.bars.firstOrNull { b ->
                    val bx = leftMargin + b.x * dp
                    offset.x in bx..(bx + b.width * dp)
                } ?: return null

                val beatIndex = nearestBeat(track, bar, voice, offset.x, dp)

                val staffTop = topMargin + systemTopsDp[system.systemIndex] * dp
                val tabTop = if (showStandardNotation) {
                    staffTop + notationBlockHeightDp(notationHeightDp, scoreLayout.grandStaff) * dp + notationToTabGap +
                        systemDropsDp[system.systemIndex] * dp
                } else {
                    staffTop
                }
                val string = (((offset.y - tabTop) / tabLineSpacing).roundToInt() + 1)
                    .coerceIn(1, scoreLayout.stringCount)

                return CellHit(track.index, bar.barIndex, beatIndex, string)
            }
        }

        // Design Mode: one drag handle per bar at its right barline (px rects in canvas space).
        fun designHandles(dp: Float): List<DesignHandle> {
            if (!designMode) return emptyList()
            val leftMargin = leftMarginDp * dp
            val halfW = 2f * dp
            val out = ArrayList<DesignHandle>()
            fun add(bar: BarLayout, top: Float, bottom: Float) {
                val x = leftMargin + (bar.x + bar.width) * dp
                out.add(
                    DesignHandle(
                        barIndex = bar.barIndex,
                        rect = Rect(x - halfW, top, x + halfW, bottom),
                        barWidthDp = bar.width,
                        scale = score.masterBars.getOrNull(bar.barIndex)?.widthScale ?: 1f,
                    ),
                )
            }
            if (isMultiTrack) {
                for (sys in multiTrackSystems) {
                    val first = sys.tracks.firstOrNull() ?: continue
                    val last = sys.tracks.last()
                    val top = (sys.yOffsetDp + first.yOffsetInSystemDp + first.aboveSpaceDp) * dp
                    val bottom = (sys.yOffsetDp + last.yOffsetInSystemDp + last.stripHeightDp) * dp
                    first.bars.forEach { add(it, top, bottom) }
                }
            } else {
                for (sys in scoreLayout.systems) {
                    val staffTop = (topMarginDp + systemTopsDp[sys.systemIndex]) * dp
                    val tabTop = if (showStandardNotation) {
                        staffTop + (notationBlockHeightDp(notationHeightDp, scoreLayout.grandStaff) + notationToTabGapDp + systemDropsDp[sys.systemIndex]) * dp
                    } else {
                        staffTop
                    }
                    sys.bars.forEach { add(it, staffTop, tabTop + tabHeightDp * dp) }
                }
            }
            return out
        }
        // Computed each composition: a remembered reference to the local fun would be memoized
        // by the Compose compiler and keep the first composition's (designMode=false) handles.
        val currentHandles by rememberUpdatedState(designHandles(density.density * zoom))
        val barWidthCallback by rememberUpdatedState(onBarWidthScale)

        // Not keyed on the track with several tracks shown: a drag that starts on another track makes it
        // current, and must go on.
        val gestureLayout: Any = if (isMultiTrack) multiTrackSystems else scoreLayout to track
        val canvasModifier = Modifier
            .width(totalWidthDp)
            .height(totalHeightDp)
            .let { base ->
                if (onCellTap != null) {
                    base
                        .pointerInput(
                        gestureLayout,
                        isMultiTrack,
                        showStandardNotation,
                        zoom,
                        hasChordDiagramsOnTrack,
                        onCellTap,
                    ) {
                        detectTapGestures { offset ->
                            hitCell(offset, tapVoice)?.let { (t, b, i, str) ->
                                if (isMultiTrack) onTrackHit?.invoke(t)
                                onCellTap(b, i, str)
                            }
                        }
                    }
                    .pointerInput(
                        gestureLayout,
                        isMultiTrack,
                        showStandardNotation,
                        zoom,
                        hasChordDiagramsOnTrack,
                        onRangeStart,
                        onRangeExtend,
                    ) {
                        // Mouse: primary-button drag selects a beat range; Shift+click extends it.
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (down.type != PointerType.Mouse || !currentEvent.buttons.isPrimaryPressed || onRangeStart == null || onRangeExtend == null) return@awaitEachGesture
                            if (currentEvent.keyboardModifiers.isShiftPressed) {
                                val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                                hitCell(up.position, rangeVoice)?.let { (_, b, i, _) -> up.consume(); onRangeExtend(b, i) }
                                return@awaitEachGesture
                            }
                            val (at, ab, ai, astr) = hitCell(down.position, rangeVoice) ?: return@awaitEachGesture
                            if (awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } == null) return@awaitEachGesture
                            if (isMultiTrack) onTrackHit?.invoke(at)
                            onRangeStart(ab, ai, astr)
                            drag(down.id) { change ->
                                change.consume()
                                hitCell(change.position, rangeVoice)?.let { (_, b, i, _) -> onRangeExtend(b, i) }
                            }
                        }
                    }
                    .pointerInput(
                        gestureLayout,
                        isMultiTrack,
                        showStandardNotation,
                        zoom,
                        hasChordDiagramsOnTrack,
                        onRangeStart,
                        onRangeExtend,
                    ) {
                        // Touch: long-press then drag selects; plain drag still scrolls.
                        if (onRangeStart != null && onRangeExtend != null) {
                            var started = false
                            detectDragGesturesAfterLongPress(
                                onDragStart = { offset ->
                                    started = hitCell(offset, rangeVoice)?.also { (t, b, i, str) ->
                                        if (isMultiTrack) onTrackHit?.invoke(t)
                                        onRangeStart(b, i, str)
                                    } != null
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    if (started) hitCell(change.position, rangeVoice)?.let { (_, b, i, _) -> onRangeExtend(b, i) }
                                },
                            )
                        }
                    }
                } else {
                    base
                }
            }
            .let { base ->
                if (!designMode || onBarWidthScale == null) {
                    base
                } else {
                    base.pointerInput(designMode, zoom) {
                        // Mouse (primary button) and touch: drag a handle live, commit one undo step on release.
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                            val dpPx = density.density * zoom
                            val slop = (if (down.type == PointerType.Touch) 16f else 6f) * dpPx
                            val handle = currentHandles.firstOrNull { h ->
                                abs(down.position.x - h.rect.center.x) <= slop && down.position.y in h.rect.top..h.rect.bottom
                            } ?: return@awaitEachGesture
                            down.consume()
                            var latest = handle.scale
                            val completed = drag(down.id) { change ->
                                change.consume()
                                val dxDp = (change.position.x - down.position.x) / dpPx
                                latest = (handle.scale * (handle.barWidthDp + dxDp) / handle.barWidthDp)
                                    .coerceIn(MasterBar.MIN_WIDTH_SCALE, MasterBar.MAX_WIDTH_SCALE)
                                dragWidth = handle.barIndex to latest
                            }
                            if (completed && latest != handle.scale) barWidthCallback?.invoke(handle.barIndex, latest)
                            dragWidth = null
                        }
                    }
                }
            }

        Canvas(
            modifier = canvasModifier,
        ) {
            val dp = 1.dp.toPx() * zoom
            val leftMargin = leftMarginDp * dp
            val notationStep = notationStepDp * dp
            val notationHeight = notationHeightDp * dp
            val notationToTabGap = notationToTabGapDp * dp
            val tabLineSpacing = tabLineSpacingDp * dp
            val allMasterBars = score.masterBars

            if (isMultiTrack) {
                for (sys in multiTrackSystems) {
                    val sysTopPx = sys.yOffsetDp * dp
                    val sysWidth = sys.width * dp
                    val firstStrip = sys.tracks.firstOrNull()
                    val lastStrip = sys.tracks.lastOrNull()
                    if (firstStrip != null && lastStrip != null) {

                    val topTrackStaffTop = sysTopPx + (firstStrip.yOffsetInSystemDp + firstStrip.aboveSpaceDp) * dp
                    val bottomTrackStaffTop = sysTopPx + (lastStrip.yOffsetInSystemDp + lastStrip.aboveSpaceDp) * dp
                    val bottomTrackTabTop = if (showStandardNotation) {
                        bottomTrackStaffTop +
                            notationBlockHeightDp(notationHeightDp, lastStrip.scoreLayout.grandStaff) * dp + notationToTabGap +
                            lastStrip.dropDp * dp
                    } else {
                        bottomTrackStaffTop
                    }
                    val bottomTrackTabBottom = bottomTrackTabTop + lastStrip.tabHeightDp * dp

                    // System left closing barline connecting all tracks in the system
                    drawLine(
                        color = palette.barLine,
                        start = Offset(leftMargin, topTrackStaffTop),
                        end = Offset(leftMargin, bottomTrackTabBottom),
                        strokeWidth = 1.6f * dp,
                    )

                    // Shared bar-level loop highlight and playback cursor spanning all tracks
                    for (bar in firstStrip.bars) {
                        val barX = leftMargin + bar.x * dp
                        val barW = bar.width * dp

                        if (loopRange != null && bar.barIndex in loopRange) {
                            drawRect(
                                color = palette.loop.copy(alpha = 0.10f),
                                topLeft = Offset(barX, topTrackStaffTop - 4f * dp),
                                size = Size(barW, bottomTrackTabBottom - topTrackStaffTop + 8f * dp),
                            )
                            drawRect(
                                color = palette.loop.copy(alpha = 0.85f),
                                topLeft = Offset(barX, topTrackStaffTop - 6f * dp),
                                size = Size(barW, 2.5f * dp),
                            )
                        }

                        if (activeBarIndex == bar.barIndex && activeBeatIndex != null) {
                            val activeStrip = sys.tracks.firstOrNull { it.track.index == track.index } ?: firstStrip
                            val activeBar = activeStrip.bars.firstOrNull { it.barIndex == bar.barIndex }
                            val activeBeat = activeBar?.beats?.getOrNull(activeBeatIndex)
                            if (activeBeat != null) {
                                val cursorX = leftMargin + (activeBar.x + activeBeat.xInBar) * dp + 5f * dp
                                val cursorW = max(16f * dp, activeBeat.width * dp * 0.75f)
                                drawRect(
                                    color = palette.accent.copy(alpha = 0.18f),
                                    topLeft = Offset(cursorX - cursorW * 0.35f, topTrackStaffTop - 6f * dp),
                                    size = Size(cursorW, bottomTrackTabBottom - topTrackStaffTop + 34f * dp),
                                )
                                drawLine(
                                    color = palette.accent.copy(alpha = 0.85f),
                                    start = Offset(cursorX, topTrackStaffTop - 6f * dp),
                                    end = Offset(cursorX, bottomTrackTabBottom + 28f * dp),
                                    strokeWidth = 1.6f * dp,
                                )
                            }
                        }
                    }

                    // Render each track strip stacked in this system
                    for ((stripIdx, strip) in sys.tracks.withIndex()) {
                        val stripLayout = strip.scoreLayout
                        val staffTop = sysTopPx + (strip.yOffsetInSystemDp + strip.aboveSpaceDp) * dp
                        val notationTop = staffTop
                        val notationMid = notationTop + 4f * notationStep
                        val grand = showStandardNotation && stripLayout.grandStaff
                        val bassMid = if (grand) notationTop + grandBassOffsetDp(notationHeightDp) * dp + 4f * notationStep else null
                        val notationBottom = notationTop + notationBlockHeightDp(notationHeightDp, grand) * dp
                        val tabTop = if (showStandardNotation) notationBottom + notationToTabGap + strip.dropDp * dp else staffTop
                        val tabHeight = strip.tabHeightDp * dp
                        val tabBottom = tabTop + tabHeight
                        val isActiveTrack = strip.track.index == track.index
                        val dimStrip = focusActiveTrack && !isActiveTrack
                        val lyricsTopDp = LYRIC_TOP_DP + (if (strip.bars.haveDynamics(strip.dynamics)) DYNAMICS_ROW else 0f)

                        if (dimStrip) {
                            val layerTop = sysTopPx + strip.yOffsetInSystemDp * dp
                            val layerBot = layerTop + strip.stripHeightDp * dp
                            drawContext.canvas.saveLayer(
                                Rect(0f, layerTop, size.width, layerBot),
                                dimLayerPaint,
                            )
                        }
                        try {
                            // Compact track label on the left of this strip
                            drawTrackStripLabel(
                                track = strip.track,
                                isActive = isActiveTrack,
                                leftEdgeX = 8f * dp,
                                maxWidth = (trackLabelWidthDp - 8f) * dp,
                                staffTop = staffTop,
                                tabBottom = tabBottom,
                                dp = dp,
                                palette = palette,
                                metaCache = metaCache,
                                markerCache = markerCache,
                            )

                            // Staff horizontal lines
                            if (showStandardNotation) {
                                for (line in 0 until 5) {
                                    val y = notationTop + line * (notationStep * 2f)
                                    drawLine(
                                        color = palette.notationLine,
                                        start = Offset(leftMargin, y),
                                        end = Offset(leftMargin + sysWidth, y),
                                        strokeWidth = 0.9f * dp,
                                    )
                                }
                                if (bassMid != null) {
                                    drawBassStaffAndBrace(notationTop, bassMid - 4f * notationStep, leftMargin, sysWidth, notationStep, dp, palette)
                                }
                            }

                            for (s in 0 until stripLayout.stringCount) {
                                val y = tabTop + s * tabLineSpacing
                                drawLine(
                                    color = palette.line,
                                    start = Offset(leftMargin, y),
                                    end = Offset(leftMargin + sysWidth, y),
                                    strokeWidth = 1f * dp,
                                )
                            }

                            drawSystemClefAndTabLabel(
                                scoreLayout = stripLayout,
                                firstBar = strip.bars.firstOrNull(),
                                showStandardNotation = showStandardNotation,
                                x = leftMargin,
                                notationMid = notationMid,
                                notationStep = notationStep,
                                tabTop = tabTop,
                                tabBottom = tabBottom,
                                dp = dp,
                                palette = palette,
                                smallCache = smallCache,
                                smuflCache = smuflCache,
                                bassMid = bassMid,
                            )

                            var lastDiagramRightX = Float.NEGATIVE_INFINITY
                            for ((idxInSys, bar) in strip.bars.withIndex()) {
                                val barX = leftMargin + bar.x * dp
                                val barW = bar.width * dp
                                val barEndX = barX + barW
                                val prevMasterBar = if (bar.barIndex > 0) allMasterBars.getOrNull(bar.barIndex - 1) else null
                                val hasDiagramInBar = showChordDiagrams && barHasChordDiagram(bar, chordDiagrams)

                                drawBarHeader(
                                    bar = bar,
                                    prevMasterBar = prevMasterBar,
                                    isFirstInSystem = idxInSys == 0,
                                    showStandardNotation = showStandardNotation,
                                    useBassClef = stripLayout.useBassClef,
                                    drawBarNumberAndMarkers = stripIdx == 0,
                                    hasChordDiagramInBar = hasDiagramInBar,
                                    barX = barX,
                                    barEndX = barEndX,
                                    staffTop = staffTop,
                                    rise = strip.riseDp * dp,
                                    notationTop = notationTop,
                                    notationMid = notationMid,
                                    notationStep = notationStep,
                                    tabTop = tabTop,
                                    tabBottom = tabBottom,
                                    dp = dp,
                                    palette = palette,
                                    metaCache = metaCache,
                                    markerCache = markerCache,
                                    smallCache = smallCache,
                                    timeSigCache = timeSigCache,
                                    smuflCache = smuflCache,
                                    bassMid = bassMid,
                                )

                                if (selection != null && selection.trackIndex == strip.track.index) {
                                    for (bl in bar.beatsOfVoice(selection.voiceIndex)) {
                                        if (selection.contains(bar.barIndex, bl.beatIndex)) {
                                            val selX = leftMargin + (bar.x + bl.xInBar) * dp
                                            val selW = max(14f * dp, bl.width * dp)
                                            drawRect(
                                                color = palette.accent.copy(alpha = 0.22f),
                                                topLeft = Offset(selX, staffTop - 4f * dp),
                                                size = Size(selW, tabBottom - staffTop + 8f * dp),
                                            )
                                        }
                                    }
                                }

                                if (editorCursor != null &&
                                    editorCursor.trackIndex == strip.track.index &&
                                    editorCursor.barIndex == bar.barIndex
                                ) {
                                    val edBeat = bar.beatsOfVoice(editorCursor.voiceIndex).getOrNull(editorCursor.beatIndex)
                                    if (edBeat != null) {
                                        val strIdx = (editorCursor.string - 1).coerceIn(0, stripLayout.stringCount - 1)
                                        val cx = leftMargin + (bar.x + edBeat.xInBar) * dp + 4f * dp
                                        val cy = tabTop + strIdx * tabLineSpacing
                                        val cellW = 16f * dp
                                        val cellH = 13f * dp
                                        drawRect(
                                            color = palette.bend.copy(alpha = 0.22f),
                                            topLeft = Offset(cx - 2f * dp, cy - cellH / 2f),
                                            size = Size(cellW, cellH),
                                        )
                                        drawRect(
                                            color = palette.bend,
                                            topLeft = Offset(cx - 2f * dp, cy - cellH / 2f),
                                            size = Size(cellW, cellH),
                                            style = Stroke(width = 1.4f * dp),
                                        )
                                    }
                                }

                                drawBarlines(
                                    masterBar = bar.masterBar,
                                    isFirstInSystem = idxInSys == 0,
                                    showStandardNotation = showStandardNotation,
                                    drawRepeatCountText = stripIdx == 0,
                                    barX = barX,
                                    barEndX = barEndX,
                                    staffTop = staffTop,
                                    rise = strip.riseDp * dp,
                                    notationMid = notationMid,
                                    notationStep = notationStep,
                                    tabTop = tabTop,
                                    tabBottom = tabBottom,
                                    dp = dp,
                                    palette = palette,
                                    smallCache = smallCache,
                                    bassMid = bassMid,
                                )

                                if (showStandardNotation) {
                                    for ((staffBar, mid) in grandStaffViews(bar, notationMid, bassMid)) {
                                        drawStandardNotationBar(
                                            bar = staffBar,
                                            barOriginX = leftMargin + bar.x * dp,
                                            notationMid = mid,
                                            notationStep = notationStep,
                                            dp = dp,
                                            palette = palette,
                                            smallCache = smallCache,
                                            cueCache = cueCache,
                                            smuflCache = smuflCache,
                                            grandStaff = bassMid != null,
                                        )
                                    }
                                }

                                lastDiagramRightX = drawTabBar(
                                    bar = bar,
                                    systemBars = strip.bars,
                                    idxInSys = idxInSys,
                                    leftMargin = leftMargin,
                                    staffTop = staffTop,
                                    rise = strip.riseDp * dp,
                                    tabTop = tabTop,
                                    tabBottom = tabBottom,
                                    tabLineSpacing = tabLineSpacing,
                                    stringCount = stripLayout.stringCount,
                                    dp = dp,
                                    palette = palette,
                                    showChordDiagrams = showChordDiagrams,
                                    chordDiagrams = chordDiagrams,
                                    initialLastDiagramRightX = lastDiagramRightX,
                                    noteCache = noteCache,
                                    markerCache = markerCache,
                                    smallCache = smallCache,
                                    cueCache = cueCache,
                                )
                                drawDynamicsBar(bar, leftMargin + bar.x * dp, tabBottom, strip.dynamics, dp, dynamicsCache, smuflCache != null)
                                if (isActiveTrack) {
                                    drawLyricsBar(bar, leftMargin + bar.x * dp, tabBottom + lyricsTopDp * dp, lyricMaps, dp, palette, metaCache)
                                }
                            }
                        } finally {
                            if (dimStrip) {
                                drawContext.canvas.restore()
                            }
                        }
                    }
                    }
                }
            } else {
                val topMargin = topMarginDp * dp
                val tabHeight = tabHeightDp * dp

                for (system in scoreLayout.systems) {
                    val staffTop = topMargin + systemTopsDp[system.systemIndex] * dp
                    val lyricsTopDp = LYRIC_TOP_DP + (if (system.bars.haveDynamics(dynamics)) DYNAMICS_ROW else 0f)
                    val notationTop = staffTop
                    val notationMid = notationTop + 4f * notationStep
                    val grand = showStandardNotation && scoreLayout.grandStaff
                    val bassMid = if (grand) notationTop + grandBassOffsetDp(notationHeightDp) * dp + 4f * notationStep else null
                    val notationBottom = notationTop + notationBlockHeightDp(notationHeightDp, grand) * dp
                    val tabTop = if (showStandardNotation) notationBottom + notationToTabGap + systemDropsDp[system.systemIndex] * dp else staffTop
                    val tabBottom = tabTop + tabHeight
                    val sysWidth = system.width * dp

                    // Draw staff horizontal lines across entire system
                    if (showStandardNotation) {
                        for (line in 0 until 5) {
                            val y = notationTop + line * (notationStep * 2f)
                            drawLine(
                                color = palette.notationLine,
                                start = Offset(leftMargin, y),
                                end = Offset(leftMargin + sysWidth, y),
                                strokeWidth = 0.9f * dp,
                            )
                        }
                        if (bassMid != null) {
                            drawBassStaffAndBrace(notationTop, bassMid - 4f * notationStep, leftMargin, sysWidth, notationStep, dp, palette)
                        }
                    }

                    for (s in 0 until scoreLayout.stringCount) {
                        val y = tabTop + s * tabLineSpacing
                        drawLine(
                            color = palette.line,
                            start = Offset(leftMargin, y),
                            end = Offset(leftMargin + sysWidth, y),
                            strokeWidth = 1f * dp,
                        )
                    }

                    // System left closing barline connecting both staves
                    drawLine(
                        color = palette.barLine,
                        start = Offset(leftMargin, staffTop),
                        end = Offset(leftMargin, tabBottom),
                        strokeWidth = 1.6f * dp,
                    )

                    // Draw system clef, initial key sig, and TAB label inside bar 0 header
                    drawSystemClefAndTabLabel(
                        scoreLayout = scoreLayout,
                        firstBar = system.bars.firstOrNull(),
                        showStandardNotation = showStandardNotation,
                        x = leftMargin,
                        notationMid = notationMid,
                        notationStep = notationStep,
                        tabTop = tabTop,
                        tabBottom = tabBottom,
                        dp = dp,
                        palette = palette,
                        smallCache = smallCache,
                        smuflCache = smuflCache,
                        bassMid = bassMid,
                    )

                    var lastDiagramRightX = Float.NEGATIVE_INFINITY
                    for ((idxInSys, bar) in system.bars.withIndex()) {
                        val barX = leftMargin + bar.x * dp
                        val barW = bar.width * dp
                        val barEndX = barX + barW
                        val prevMasterBar = if (bar.barIndex > 0) allMasterBars.getOrNull(bar.barIndex - 1) else null
                        val hasDiagramInBar = showChordDiagrams && barHasChordDiagram(bar, chordDiagrams)
                        val multirestGroup = multirestGroups[bar.barIndex]?.takeIf {
                            it.startBarIndex == bar.barIndex && it.count > 1
                        }
                        val barOverlapsLoop = loopRange != null && if (multirestGroup != null) {
                            (bar.barIndex until (bar.barIndex + multirestGroup.count)).any { it in loopRange }
                        } else {
                            bar.barIndex in loopRange
                        }

                        // A-B loop range highlight
                        if (barOverlapsLoop) {
                            drawRect(
                                color = palette.loop.copy(alpha = 0.10f),
                                topLeft = Offset(barX, staffTop - 4f * dp),
                                size = Size(barW, tabBottom - staffTop + 8f * dp),
                            )
                            drawRect(
                                color = palette.loop.copy(alpha = 0.85f),
                                topLeft = Offset(barX, staffTop - 6f * dp),
                                size = Size(barW, 2.5f * dp),
                            )
                        }

                        // Bar metadata: bar number, section marker, alternate ending, directions
                        drawBarHeader(
                            bar = bar,
                            prevMasterBar = prevMasterBar,
                            isFirstInSystem = idxInSys == 0,
                            showStandardNotation = showStandardNotation,
                            useBassClef = scoreLayout.useBassClef,
                            drawBarNumberAndMarkers = true,
                            hasChordDiagramInBar = hasDiagramInBar,
                            barX = barX,
                            barEndX = barEndX,
                            staffTop = staffTop,
                            rise = systemRisesDp[system.systemIndex] * dp,
                            notationTop = notationTop,
                            notationMid = notationMid,
                            notationStep = notationStep,
                            tabTop = tabTop,
                            tabBottom = tabBottom,
                            dp = dp,
                            palette = palette,
                            metaCache = metaCache,
                            markerCache = markerCache,
                            smallCache = smallCache,
                            timeSigCache = timeSigCache,
                            smuflCache = smuflCache,
                            bassMid = bassMid,
                        )

                        // Beat range selection highlight (behind standard notation & TAB)
                        if (selection != null && selection.trackIndex == track.index && multirestGroup == null) {
                            for (bl in bar.beatsOfVoice(selection.voiceIndex)) {
                                if (selection.contains(bar.barIndex, bl.beatIndex)) {
                                    val selX = leftMargin + (bar.x + bl.xInBar) * dp
                                    val selW = max(14f * dp, bl.width * dp)
                                    drawRect(
                                        color = palette.accent.copy(alpha = 0.22f),
                                        topLeft = Offset(selX, staffTop - 4f * dp),
                                        size = Size(selW, tabBottom - staffTop + 8f * dp),
                                    )
                                }
                            }
                        }

                        // Active playback cursor highlight
                        if (effectiveActiveBarIndex == bar.barIndex) {
                            if (multirestGroup != null) {
                                drawRect(
                                    color = palette.accent.copy(alpha = 0.16f),
                                    topLeft = Offset(barX, staffTop - 6f * dp),
                                    size = Size(barW, tabBottom - staffTop + 12f * dp),
                                )
                            } else if (activeBeatIndex != null) {
                                val activeBeat = bar.beats.getOrNull(activeBeatIndex)
                                if (activeBeat != null) {
                                    val cursorX = leftMargin + (bar.x + activeBeat.xInBar) * dp + 5f * dp
                                    val cursorW = max(16f * dp, activeBeat.width * dp * 0.75f)
                                    drawRect(
                                        color = palette.accent.copy(alpha = 0.20f),
                                        topLeft = Offset(cursorX - cursorW * 0.35f, staffTop - 6f * dp),
                                        size = Size(cursorW, tabBottom - staffTop + 34f * dp),
                                    )
                                    drawLine(
                                        color = palette.accent.copy(alpha = 0.85f),
                                        start = Offset(cursorX, staffTop - 6f * dp),
                                        end = Offset(cursorX, tabBottom + 28f * dp),
                                        strokeWidth = 1.6f * dp,
                                    )
                                }
                            }
                        }

                        // Active editor cell cursor highlight
                        if (editorCursor != null &&
                            editorCursor.trackIndex == track.index &&
                            editorCursor.barIndex == bar.barIndex &&
                            multirestGroup == null
                        ) {
                            val edBeat = bar.beatsOfVoice(editorCursor.voiceIndex).getOrNull(editorCursor.beatIndex)
                            if (edBeat != null) {
                                val strIdx = (editorCursor.string - 1).coerceIn(0, scoreLayout.stringCount - 1)
                                val cx = leftMargin + (bar.x + edBeat.xInBar) * dp + 4f * dp
                                val cy = tabTop + strIdx * tabLineSpacing
                                val cellW = 16f * dp
                                val cellH = 13f * dp
                                drawRect(
                                    color = palette.bend.copy(alpha = 0.22f),
                                    topLeft = Offset(cx - 2f * dp, cy - cellH / 2f),
                                    size = Size(cellW, cellH),
                                )
                                drawRect(
                                    color = palette.bend,
                                    topLeft = Offset(cx - 2f * dp, cy - cellH / 2f),
                                    size = Size(cellW, cellH),
                                    style = Stroke(width = 1.4f * dp),
                                )
                            }
                        }

                        // Barlines (repeat start / end / double / normal)
                        drawBarlines(
                            masterBar = bar.masterBar,
                            isFirstInSystem = idxInSys == 0,
                            showStandardNotation = showStandardNotation,
                            drawRepeatCountText = true,
                            barX = barX,
                            barEndX = barEndX,
                            staffTop = staffTop,
                            rise = systemRisesDp[system.systemIndex] * dp,
                            notationMid = notationMid,
                            notationStep = notationStep,
                            tabTop = tabTop,
                            tabBottom = tabBottom,
                            dp = dp,
                            palette = palette,
                            smallCache = smallCache,
                            bassMid = bassMid,
                        )

                        if (multirestGroup != null) {
                            drawMultirestBar(
                                count = multirestGroup.count,
                                bar = bar,
                                prevMasterBar = prevMasterBar,
                                isFirstInSystem = idxInSys == 0,
                                showStandardNotation = showStandardNotation,
                                barX = barX,
                                barEndX = barEndX,
                                notationTop = notationTop,
                                notationMid = notationMid,
                                bassMid = bassMid,
                                tabTop = tabTop,
                                tabBottom = tabBottom,
                                dp = dp,
                                palette = palette,
                                noteCache = noteCache,
                            )
                        } else {
                            // Standard Notation notes, rests, beams, stems
                            if (showStandardNotation) {
                                for ((staffBar, mid) in grandStaffViews(bar, notationMid, bassMid)) {
                                    drawStandardNotationBar(
                                        bar = staffBar,
                                        barOriginX = leftMargin + bar.x * dp,
                                        notationMid = mid,
                                        notationStep = notationStep,
                                        dp = dp,
                                        palette = palette,
                                        smallCache = smallCache,
                                        cueCache = cueCache,
                                        smuflCache = smuflCache,
                                        grandStaff = bassMid != null,
                                    )
                                }
                            }

                            // TAB frets, stems, beams, tuplets, articulations, chord diagrams
                            lastDiagramRightX = drawTabBar(
                                bar = bar,
                                systemBars = system.bars,
                                idxInSys = idxInSys,
                                leftMargin = leftMargin,
                                staffTop = staffTop,
                                rise = systemRisesDp[system.systemIndex] * dp,
                                tabTop = tabTop,
                                tabBottom = tabBottom,
                                tabLineSpacing = tabLineSpacing,
                                stringCount = scoreLayout.stringCount,
                                dp = dp,
                                palette = palette,
                                showChordDiagrams = showChordDiagrams,
                                chordDiagrams = chordDiagrams,
                                initialLastDiagramRightX = lastDiagramRightX,
                                noteCache = noteCache,
                                markerCache = markerCache,
                                smallCache = smallCache,
                                cueCache = cueCache,
                            )
                            drawDynamicsBar(bar, leftMargin + bar.x * dp, tabBottom, dynamics, dp, dynamicsCache, smuflCache != null)
                            drawLyricsBar(bar, leftMargin + bar.x * dp, tabBottom + lyricsTopDp * dp, lyricMaps, dp, palette, metaCache)
                        }
                    }
                }
            }
        }
        if (designMode) {
            Canvas(
                modifier = Modifier
                    .width(totalWidthDp)
                    .height(totalHeightDp)
                    .semantics {
                        contentDescription =
                            tr("Width adjustment: drag the handle at the end of each bar to change its width, or use Bar width in the Inspector")
                    },
            ) {
                val dp = 1.dp.toPx() * zoom
                for (h in designHandles(dp)) {
                    drawRoundRect(
                        color = palette.accent,
                        topLeft = h.rect.topLeft,
                        size = h.rect.size,
                        cornerRadius = CornerRadius(2f * dp),
                    )
                    drawCircle(color = palette.accent, radius = 6f * dp, center = h.rect.center)
                    drawCircle(color = palette.bg, radius = 2f * dp, center = h.rect.center)
                }
            }
        }
        }
    }
}

@Composable
private fun PercussionLegendStrip(palette: TabPalette) {
    val items = remember { PercussionMap.legendSummary() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.line.copy(alpha = 0.14f))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = tr("Drums:"),
            color = palette.mutedText,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
        )
        for (piece in items) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Canvas(modifier = Modifier.size(12.dp)) {
                    val dp = 1.dp.toPx()
                    drawPercussionNoteHead(
                        noteHead = piece.noteHead,
                        cx = size.width / 2f,
                        cy = size.height / 2f,
                        headRx = 3.8f * dp,
                        headRy = 2.6f * dp,
                        isHollow = false,
                        color = palette.text,
                        dp = dp,
                        smuflCache = null,
                        wholeHalfGlyph = SmuflGlyphs.NOTEHEAD_BLACK,
                    )
                }
                Text(
                    text = piece.shortLabel,
                    color = palette.text,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

private fun barHasChordDiagram(
    bar: BarLayout,
    chordDiagrams: Map<String, ChordDiagramShape>,
): Boolean {
    if (chordDiagrams.isEmpty()) return false
    for (bl in bar.beats) {
        val cname = bl.beat.chordName
        if (!cname.isNullOrBlank() && cname in chordDiagrams) return true
    }
    return false
}

private data class OrigTrackBar(
    val bar: BarLayout,
    val wasSysFirst: Boolean,
)

private data class SyncRawBar(
    val barIndex: Int,
    val masterBar: MasterBar,
    val baseLeftPad: Float,
    val systemStartExtraPad: Float,
    val rightPad: Float,
    val naturalWidth: Float,
)

private fun buildMultiTrackSystems(
    score: Score,
    /** The tracks to draw; their own indices stay those of [score]. */
    tracks: List<Track>,
    layoutEngine: ScoreLayoutEngine,
    maxSystemWidth: Float,
    showStandardNotation: Boolean,
    notationHeightDp: Float,
    notationToTabGapDp: Float,
    tabLineSpacingDp: Float,
    showChordDiagrams: Boolean,
    chordDiagrams: Map<String, ChordDiagramShape>,
    hasDirectionsOrTempo: Boolean,
): List<MultiTrackSystem> {
    if (tracks.isEmpty()) return emptyList()
    val rawTrackLayouts = tracks.map { layoutEngine.layout(score, it) }
    val trackDynamics = tracks.map { dynamicMarks(it) }
    val trackBarMaps = rawTrackLayouts.map { tl ->
        val map = HashMap<Int, OrigTrackBar>()
        for (sys in tl.systems) {
            for ((idxInSys, b) in sys.bars.withIndex()) {
                map[b.barIndex] = OrigTrackBar(bar = b, wasSysFirst = idxInSys == 0)
            }
        }
        map
    }

    val maxBarIdx = trackBarMaps.maxOfOrNull { m -> m.keys.maxOrNull() ?: -1 } ?: -1
    val barCount = max(score.masterBars.size, maxBarIdx + 1)
    if (barCount <= 0) return emptyList()

    val syncRawBars = ArrayList<SyncRawBar>(barCount)
    var prevMasterBar: MasterBar? = null
    for (barIdx in 0 until barCount) {
        val masterBar = score.masterBars.getOrNull(barIdx)
            ?: trackBarMaps.firstNotNullOfOrNull { it[barIdx]?.bar?.masterBar }
            ?: MasterBar(index = barIdx)
        val hasTimeChange = masterBar.showsTimeSignatureAfter(prevMasterBar)
        val hasKeyChange = prevMasterBar == null || prevMasterBar.keySignature != masterBar.keySignature
        val keyAcc = abs(masterBar.keySignature).coerceAtMost(7)

        val baseLeftPad = 14f +
            (if (masterBar.isRepeatStart) 10f else 0f) +
            (if (barIdx > 0 && hasTimeChange) 26f else 0f) +
            (if (barIdx > 0 && hasKeyChange && keyAcc > 0) keyAcc * 8f else 0f)

        val systemStartExtraPad = 34f +
            keyAcc * 8f +
            (if (barIdx == 0) 26f else 0f)

        val rightPad = 12f + (if (masterBar.repeatCount > 0) 10f else 0f)

        var maxContentW = 48f
        for (map in trackBarMaps) {
            val orig = map[barIdx]
            if (orig != null) {
                val origLeftPad = baseLeftPad + (if (orig.wasSysFirst) systemStartExtraPad else 0f)
                val contentW = (orig.bar.width - origLeftPad - rightPad).coerceAtLeast(1f)
                if (contentW > maxContentW) {
                    maxContentW = contentW
                }
            }
        }
        val naturalWidth = max(76f, baseLeftPad + maxContentW + rightPad)
        syncRawBars.add(
            SyncRawBar(
                barIndex = barIdx,
                masterBar = masterBar,
                baseLeftPad = baseLeftPad,
                systemStartExtraPad = systemStartExtraPad,
                rightPad = rightPad,
                naturalWidth = naturalWidth,
            ),
        )
        prevMasterBar = masterBar
    }

    val groups = mutableListOf<List<SyncRawBar>>()
    var current = mutableListOf<SyncRawBar>()
    var currentWidth = 0f
    for (raw in syncRawBars) {
        val effectiveWidth = if (current.isEmpty()) raw.naturalWidth + raw.systemStartExtraPad else raw.naturalWidth
        if (current.isNotEmpty() && currentWidth + effectiveWidth > maxSystemWidth) {
            groups.add(current)
            current = mutableListOf(raw)
            currentWidth = raw.naturalWidth + raw.systemStartExtraPad
        } else {
            current.add(raw)
            currentWidth += effectiveWidth
        }
    }
    if (current.isNotEmpty()) {
        groups.add(current)
    }

    val result = ArrayList<MultiTrackSystem>(groups.size)
    var systemYOffsetDp = 8f

    for ((sysIdx, group) in groups.withIndex()) {
        val isLastSystem = sysIdx == groups.lastIndex
        val naturalTotal = group.foldIndexed(0f) { idx, acc, raw ->
            acc + raw.naturalWidth + if (idx == 0) raw.systemStartExtraPad else 0f
        }
        val shouldJustify = naturalTotal < maxSystemWidth &&
            (!isLastSystem || naturalTotal >= maxSystemWidth * 0.65f)
        val totalExtra = if (shouldJustify) maxSystemWidth - naturalTotal else 0f
        val totalContentWidth = group.sumOf { raw ->
            max(1f, raw.naturalWidth - raw.baseLeftPad - raw.rightPad).toDouble()
        }.toFloat().coerceAtLeast(1f)

        val barSpecs = ArrayList<Pair<Float, Float>>(group.size)
        var barX = 0f
        for ((idxInSys, raw) in group.withIndex()) {
            val headerExtra = if (idxInSys == 0) raw.systemStartExtraPad else 0f
            val contentNatural = max(1f, raw.naturalWidth - raw.baseLeftPad - raw.rightPad)
            val barExtra = totalExtra * (contentNatural / totalContentWidth)
            val justifiedWidth = raw.naturalWidth + headerExtra + barExtra
            barSpecs.add(barX to justifiedWidth)
            barX += justifiedWidth
        }
        val sysWidth = barX

        val strips = ArrayList<TrackStripInSystem>(tracks.size)
        var stripYOffset = 0f
        for (tIdx in tracks.indices) {
            val trackObj = tracks[tIdx]
            val tl = rawTrackLayouts[tIdx]
            val trackBars = ArrayList<BarLayout>(group.size)
            var stripHasDiagrams = false

            for ((idxInSys, raw) in group.withIndex()) {
                val (bx, bw) = barSpecs[idxInSys]
                val headerExtra = if (idxInSys == 0) raw.systemStartExtraPad else 0f
                val newLeftPad = raw.baseLeftPad + headerExtra
                val targetContent = (bw - newLeftPad - raw.rightPad).coerceAtLeast(1f)
                val orig = trackBarMaps[tIdx][raw.barIndex]
                val origLeftPad = raw.baseLeftPad + (if (orig?.wasSysFirst == true) raw.systemStartExtraPad else 0f)
                val origContent = ((orig?.bar?.width ?: 0f) - origLeftPad - raw.rightPad).coerceAtLeast(1f)
                val scale = targetContent / origContent
                val syncedBar = (orig?.bar ?: BarLayout(raw.barIndex, raw.masterBar, bx, bw, emptyList(), emptyList(), emptyList()))
                    .copy(masterBar = raw.masterBar, x = bx, width = bw)
                    .mapBeats { b ->
                        val offsetFromContentStart = b.xInBar - origLeftPad
                        b.copy(
                            xInBar = newLeftPad + offsetFromContentStart * scale,
                            width = b.width * scale,
                        )
                    }
                if (showChordDiagrams && !stripHasDiagrams && barHasChordDiagram(syncedBar, chordDiagrams)) {
                    stripHasDiagrams = true
                }
                trackBars.add(syncedBar)
            }

            val baseAboveSpace = if (tIdx == 0) {
                when {
                    stripHasDiagrams && hasDirectionsOrTempo -> 84f
                    stripHasDiagrams -> 70f
                    hasDirectionsOrTempo -> 48f
                    else -> 38f
                }
            } else {
                if (stripHasDiagrams) 56f else 24f
            }
            val rise = if (showStandardNotation) max(0f, trackBars.notationRise(notationHeightDp / 8f, NOTATION_STEM_DP) - 3f) else 0f
            val drop = if (showStandardNotation) {
                trackBars.tabDrop(notationHeightDp / 8f, NOTATION_STEM_DP, notationToTabGapDp, tl.grandStaff)
            } else {
                0f
            }
            val aboveSpace = baseAboveSpace + rise
            val tabHeight = (tl.stringCount - 1) * tabLineSpacingDp
            val belowSpace = (if (tIdx == tracks.lastIndex) 44f else 36f) + trackObj.lyrics.take(2).size * LYRIC_ROW_DP +
                (if (trackBars.haveDynamics(trackDynamics[tIdx])) DYNAMICS_ROW else 0f)
            val trackNotationBlockDp = if (showStandardNotation) {
                notationBlockHeightDp(notationHeightDp, tl.grandStaff) + notationToTabGapDp
            } else {
                0f
            }
            val stripHeight = aboveSpace + trackNotationBlockDp + drop + tabHeight + belowSpace

            strips.add(
                TrackStripInSystem(
                    track = trackObj,
                    scoreLayout = tl,
                    bars = trackBars,
                    yOffsetInSystemDp = stripYOffset,
                    aboveSpaceDp = aboveSpace,
                    tabHeightDp = tabHeight,
                    stripHeightDp = stripHeight,
                    dynamics = trackDynamics[tIdx],
                    riseDp = rise,
                    dropDp = drop,
                ),
            )
            stripYOffset += stripHeight
        }

        val systemHeight = stripYOffset + 16f
        result.add(
            MultiTrackSystem(
                systemIndex = sysIdx,
                width = sysWidth,
                yOffsetDp = systemYOffsetDp,
                heightDp = systemHeight,
                tracks = strips,
            ),
        )
        systemYOffsetDp += systemHeight
    }

    return result
}

private const val GRAND_STAFF_GAP_DP = 14f

/** Height of the notation area: one staff, or treble + gap + bass for a grand staff. */
private fun notationBlockHeightDp(staffHeightDp: Float, grand: Boolean) =
    if (grand) 2f * staffHeightDp + GRAND_STAFF_GAP_DP else staffHeightDp

/** Offset of the bass staff top from the treble staff top. */
private fun grandBassOffsetDp(staffHeightDp: Float) = staffHeightDp + GRAND_STAFF_GAP_DP

/** Single staff: the bar as is. Grand staff: the treble view then the bass view, each with its staff's middle line. */
private fun grandStaffViews(bar: BarLayout, trebleMid: Float, bassMid: Float?): List<Pair<BarLayout, Float>> =
    if (bassMid == null) listOf(bar to trebleMid) else listOf(bar.onStaff(false) to trebleMid, bar.onStaff(true) to bassMid)

/** Lower staff lines of a grand staff plus the joining brace at the system's left edge. */
private fun DrawScope.drawBassStaffAndBrace(
    trebleTop: Float,
    bassTop: Float,
    x: Float,
    width: Float,
    notationStep: Float,
    dp: Float,
    palette: TabPalette,
) {
    for (line in 0 until 5) {
        val y = bassTop + line * (notationStep * 2f)
        drawLine(palette.notationLine, Offset(x, y), Offset(x + width, y), 0.9f * dp)
    }
    val bottom = bassTop + 8f * notationStep
    val mid = (trebleTop + bottom) / 2f
    val bx = x - 5f * dp
    val w = 5f * dp
    for (from in listOf(trebleTop, bottom)) {
        val brace = Path().apply {
            moveTo(bx + w, from)
            cubicTo(bx - w * 0.2f, from + (mid - from) * 0.25f, bx + w, from + (mid - from) * 0.55f, bx - w, mid)
        }
        drawPath(brace, palette.text, style = Stroke(width = 2f * dp))
    }
}

private fun DrawScope.drawTrackStripLabel(
    track: Track,
    isActive: Boolean,
    leftEdgeX: Float,
    maxWidth: Float,
    staffTop: Float,
    tabBottom: Float,
    dp: Float,
    palette: TabPalette,
    metaCache: TextCache,
    markerCache: TextCache,
) {
    if (isActive) {
        drawRect(
            color = palette.accent,
            topLeft = Offset(leftEdgeX - 4f * dp, staffTop),
            size = Size(3f * dp, (tabBottom - staffTop).coerceAtLeast(8f * dp)),
        )
    }
    val rawName = track.name.trim().ifEmpty { "Track ${track.index + 1}" }
    val cache = if (isActive) markerCache else metaCache
    var label = rawName
    var measured = cache.measure(label)
    while (measured.size.width > maxWidth && label.length > 2) {
        label = label.dropLast(2).trimEnd() + "…"
        measured = cache.measure(label)
    }
    val centerY = (staffTop + tabBottom) / 2f
    drawText(
        textLayoutResult = measured,
        topLeft = Offset(leftEdgeX + 2f * dp, centerY - measured.size.height / 2f),
        color = if (isActive) palette.accent else palette.mutedText,
    )
}

private fun DrawScope.drawSystemClefAndTabLabel(
    scoreLayout: ScoreLayout,
    firstBar: BarLayout?,
    showStandardNotation: Boolean,
    x: Float,
    notationMid: Float,
    notationStep: Float,
    tabTop: Float,
    tabBottom: Float,
    dp: Float,
    palette: TabPalette,
    smallCache: TextCache,
    smuflCache: TextCache?,
    bassMid: Float? = null,
) {
    if (showStandardNotation) {
        val clefX = x + 12f * dp
        when {
            scoreLayout.isPercussion -> {
                if (smuflCache != null) {
                    val res = smuflCache.measure(SmuflGlyphs.PERCUSSION_CLEF)
                    drawText(res, topLeft = Offset(clefX - res.size.width / 2f, notationMid - res.firstBaseline), color = palette.text)
                } else {
                    val top = notationMid - 2f * notationStep
                    val bot = notationMid + 2f * notationStep
                    drawLine(palette.text, Offset(clefX - 2.5f * dp, top), Offset(clefX - 2.5f * dp, bot), 2.4f * dp)
                    drawLine(palette.text, Offset(clefX + 2.5f * dp, top), Offset(clefX + 2.5f * dp, bot), 2.4f * dp)
                }
            }
            scoreLayout.useBassClef -> {
                if (smuflCache != null) {
                    // U+E064 is the F clef with the 8 below built in
                    val res = smuflCache.measure(if (scoreLayout.octaveClef) "\uE064" else SmuflGlyphs.F_CLEF)
                    val fLineY = notationMid - 2f * notationStep
                    drawText(res, topLeft = Offset(clefX - res.size.width / 2f, fLineY - res.firstBaseline), color = palette.text)
                } else {
                    drawBassClef(clefX - 2f * dp, notationMid, notationStep, dp, palette)
                    if (scoreLayout.octaveClef) drawClefOctave(clefX, notationMid + 6.2f * notationStep, smallCache, palette)
                }
            }
            else -> {
                if (smuflCache != null) {
                    // U+E052 is the G clef with the 8 below built in
                    val res = smuflCache.measure(if (scoreLayout.octaveClef) "\uE052" else SmuflGlyphs.G_CLEF)
                    val gLineY = notationMid + 2f * notationStep
                    drawText(res, topLeft = Offset(clefX - res.size.width / 2f, gLineY - res.firstBaseline), color = palette.text)
                } else {
                    drawTrebleClef(clefX, notationMid, notationStep, dp, palette)
                    if (scoreLayout.octaveClef) drawClefOctave(clefX, notationMid + 9.0f * notationStep, smallCache, palette)
                }
            }
        }

        if (bassMid != null) {
            if (smuflCache != null) {
                val res = smuflCache.measure(SmuflGlyphs.F_CLEF)
                drawText(res, topLeft = Offset(clefX - res.size.width / 2f, bassMid - 2f * notationStep - res.firstBaseline), color = palette.text)
            } else {
                drawBassClef(clefX - 2f * dp, bassMid, notationStep, dp, palette)
            }
        }

        if (firstBar != null && firstBar.masterBar.keySignature != 0) {
            for ((mid, bass) in listOfNotNull(notationMid to scoreLayout.useBassClef, bassMid?.let { it to true })) {
                drawKeySignature(
                    keySignature = firstBar.masterBar.keySignature,
                    useBassClef = bass,
                    startX = x + 26f * dp,
                    notationMid = mid,
                    notationStep = notationStep,
                    smallCache = smallCache,
                    smuflCache = smuflCache,
                    dp = dp,
                    palette = palette,
                )
            }
        }
    }

    // Vertical T A B label centered on TAB staff
    val tabMidY = (tabTop + tabBottom) / 2f
    val letters = listOf("T", "A", "B")
    val letterH = smallCache.measure("T").size.height.toFloat()
    val totalLettersH = letterH * 2.4f
    for (idx in letters.indices) {
        val res = smallCache.measure(letters[idx])
        val ly = tabMidY - totalLettersH / 2f + idx * (letterH * 0.85f)
        drawText(
            textLayoutResult = res,
            topLeft = Offset(x + 9f * dp - res.size.width / 2f, ly),
            color = palette.mutedText,
        )
    }
}

/** The small 8 centred under a clef that is written an octave above its sound. */
private fun DrawScope.drawClefOctave(cx: Float, baselineY: Float, smallCache: TextCache, palette: TabPalette) {
    val res = smallCache.measure("8")
    drawText(res, topLeft = Offset(cx - res.size.width / 2f, baselineY - res.firstBaseline), color = palette.text)
}

private fun DrawScope.drawTrebleClef(
    cx: Float,
    notationMid: Float,
    step: Float,
    dp: Float,
    palette: TabPalette,
) {
    val gLineY = notationMid + 2f * step
    val path = Path().apply {
        // Vertical spine from top loop down below bottom line
        moveTo(cx + 1.5f * dp, notationMid - 5.5f * step)
        cubicTo(
            cx + 6f * dp, notationMid - 3.5f * step,
            cx - 4f * dp, notationMid - 1f * step,
            cx + 1f * dp, notationMid + 5.5f * step,
        )
        cubicTo(
            cx + 1.5f * dp, notationMid + 7f * step,
            cx - 3.5f * dp, notationMid + 7f * step,
            cx - 3.5f * dp, notationMid + 5.2f * step,
        )
    }
    drawPath(path, color = palette.text, style = Stroke(width = 1.5f * dp, cap = StrokeCap.Round))

    val belly = Path().apply {
        moveTo(cx + 0.8f * dp, gLineY + 2f * step)
        cubicTo(
            cx - 6f * dp, gLineY + 2f * step,
            cx - 6f * dp, gLineY - 2.5f * step,
            cx + 0.5f * dp, gLineY - 2.5f * step,
        )
        cubicTo(
            cx + 5.5f * dp, gLineY - 2.5f * step,
            cx + 5.5f * dp, gLineY + 1.8f * step,
            cx + 0.5f * dp, gLineY + 1.8f * step,
        )
    }
    drawPath(belly, color = palette.text, style = Stroke(width = 1.5f * dp, cap = StrokeCap.Round))
}

private fun DrawScope.drawBassClef(
    cx: Float,
    notationMid: Float,
    step: Float,
    dp: Float,
    palette: TabPalette,
) {
    val fLineY = notationMid - 2f * step
    val curve = Path().apply {
        moveTo(cx - 4f * dp, fLineY)
        cubicTo(
            cx - 4f * dp, fLineY - 3f * step,
            cx + 5f * dp, fLineY - 3f * step,
            cx + 5f * dp, fLineY + 0.5f * step,
        )
        cubicTo(
            cx + 5f * dp, fLineY + 3.5f * step,
            cx - 1f * dp, fLineY + 5f * step,
            cx - 4f * dp, fLineY + 5.5f * step,
        )
    }
    drawPath(curve, color = palette.text, style = Stroke(width = 1.7f * dp, cap = StrokeCap.Round))
    drawCircle(palette.text, radius = 1.8f * dp, center = Offset(cx - 3.2f * dp, fLineY))
    drawCircle(palette.text, radius = 1.3f * dp, center = Offset(cx + 8f * dp, fLineY - step))
    drawCircle(palette.text, radius = 1.3f * dp, center = Offset(cx + 8f * dp, fLineY + step))
}

private fun DrawScope.drawKeySignature(
    keySignature: Int,
    useBassClef: Boolean,
    startX: Float,
    notationMid: Float,
    notationStep: Float,
    smallCache: TextCache,
    smuflCache: TextCache?,
    dp: Float,
    palette: TabPalette,
) {
    val count = abs(keySignature).coerceAtMost(7)
    if (count == 0) return
    val isSharp = keySignature > 0
    val trebleSteps = if (isSharp) listOf(4, 1, 5, 2, -1, 3, 0) else listOf(0, 3, -1, 2, -2, 1, -3)
    val shift = if (useBassClef) -2 else 0

    if (smuflCache != null) {
        val glyph = if (isSharp) SmuflGlyphs.SHARP else SmuflGlyphs.FLAT
        val res = smuflCache.measure(glyph)
        for (i in 0 until count) {
            val step = trebleSteps[i] + shift
            val y = notationMid - step * notationStep - res.firstBaseline
            drawText(res, topLeft = Offset(startX + i * 7.5f * dp, y), color = palette.text)
        }
    } else {
        val symbol = if (isSharp) "#" else "b"
        val res = smallCache.measure(symbol)
        for (i in 0 until count) {
            val step = trebleSteps[i] + shift
            val y = notationMid - step * notationStep - res.size.height / 2f
            drawText(res, topLeft = Offset(startX + i * 7.5f * dp, y), color = palette.text)
        }
    }
}

private fun DrawScope.drawTimeSignature(
    ts: TimeSignature,
    x: Float,
    notationTop: Float,
    notationMid: Float,
    tabTop: Float,
    tabBottom: Float,
    showStandardNotation: Boolean,
    timeSigCache: TextCache,
) {
    val numRes = timeSigCache.measure(ts.numerator.toString())
    val denRes = timeSigCache.measure(ts.denominator.toString())
    if (showStandardNotation) {
        drawText(numRes, topLeft = Offset(x - numRes.size.width / 2f, notationTop))
        drawText(denRes, topLeft = Offset(x - denRes.size.width / 2f, notationMid))
    } else {
        val tabMid = (tabTop + tabBottom) / 2f
        drawText(numRes, topLeft = Offset(x - numRes.size.width / 2f, tabMid - numRes.size.height))
        drawText(denRes, topLeft = Offset(x - denRes.size.width / 2f, tabMid))
    }
}

private fun DrawScope.drawBarHeader(
    bar: BarLayout,
    prevMasterBar: MasterBar?,
    isFirstInSystem: Boolean,
    showStandardNotation: Boolean,
    useBassClef: Boolean,
    drawBarNumberAndMarkers: Boolean,
    hasChordDiagramInBar: Boolean,
    barX: Float,
    barEndX: Float,
    staffTop: Float,
    /** How far the marks above the staff move up over notes that rise above it. */
    rise: Float,
    notationTop: Float,
    notationMid: Float,
    notationStep: Float,
    tabTop: Float,
    tabBottom: Float,
    dp: Float,
    palette: TabPalette,
    metaCache: TextCache,
    markerCache: TextCache,
    smallCache: TextCache,
    timeSigCache: TextCache,
    smuflCache: TextCache?,
    bassMid: Float? = null,
) {
    val markTop = staffTop - rise
    if (drawBarNumberAndMarkers) {
        val numRes = metaCache.measure("${bar.barIndex + 1}")
        drawText(numRes, topLeft = Offset(barX + 2f * dp, markTop - 15f * dp))

        val marker = bar.masterBar.marker?.title
        if (!marker.isNullOrBlank()) {
            val mRes = markerCache.measure(marker)
            val markerY = if (hasChordDiagramInBar) markTop - 66f * dp else markTop - 27f * dp
            drawText(mRes, topLeft = Offset(barX + 24f * dp, markerY))
        }

        if (bar.masterBar.directions.isNotEmpty()) {
            val dirY = if (hasChordDiagramInBar) markTop - 80f * dp else markTop - 42f * dp
            var leftDirX = barX + 2f * dp
            var rightDirX = barEndX - 2f * dp
            for (dir in bar.masterBar.directions) {
                val badgeText = when {
                    dir.symbol.isNotBlank() && dir.label.isNotBlank() && dir.symbol != dir.label -> "${dir.symbol} ${dir.label}"
                    dir.label.isNotBlank() -> dir.label
                    else -> dir.symbol
                }.trim()
                if (badgeText.isEmpty()) continue
                val res = smallCache.measure(badgeText)
                val padX = 4f * dp
                val padY = 1.5f * dp
                val boxW = res.size.width + padX * 2f
                val boxH = res.size.height + padY * 2f
                val isRightAligned = dir.label.contains("Fine", ignoreCase = true) ||
                    dir.label.startsWith("D.", ignoreCase = true) ||
                    dir.label.startsWith("To ", ignoreCase = true)
                val bx = if (isRightAligned) {
                    (rightDirX - boxW).also { rightDirX = it - 4f * dp }
                } else {
                    leftDirX.also { leftDirX += boxW + 4f * dp }
                }
                drawRect(
                    color = palette.accent.copy(alpha = 0.16f),
                    topLeft = Offset(bx, dirY),
                    size = Size(boxW, boxH),
                )
                drawRect(
                    color = palette.accent.copy(alpha = 0.65f),
                    topLeft = Offset(bx, dirY),
                    size = Size(boxW, boxH),
                    style = Stroke(width = 0.9f * dp),
                )
                drawText(res, topLeft = Offset(bx + padX, dirY + padY), color = palette.accent)
            }
        }

        if (bar.masterBar.alternateEndingMask != 0) {
            val endings = (1..30)
                .filter { (bar.masterBar.alternateEndingMask and (1 shl (it - 1))) != 0 }
                .joinToString(", ") { "$it." }
            if (endings.isNotEmpty()) {
                val bracketY = if (hasChordDiagramInBar) markTop - 64f * dp else markTop - 25f * dp
                drawLine(palette.barLine, Offset(barX, bracketY), Offset(barX, bracketY + 9f * dp), 1.2f * dp)
                drawLine(palette.barLine, Offset(barX, bracketY), Offset(barEndX - 4f * dp, bracketY), 1.2f * dp)
                val eRes = smallCache.measure(endings)
                drawText(eRes, topLeft = Offset(barX + 4f * dp, bracketY + 1f * dp), color = palette.text)
            }
        }
    }

    val tsChanged = bar.masterBar.showsTimeSignatureAfter(prevMasterBar)
    val keyChanged = prevMasterBar != null && prevMasterBar.keySignature != bar.masterBar.keySignature
    val keyAccCount = abs(bar.masterBar.keySignature).coerceAtMost(7)

    if (!isFirstInSystem && keyChanged && showStandardNotation && keyAccCount > 0) {
        for ((mid, bass) in listOfNotNull(notationMid to useBassClef, bassMid?.let { it to true })) {
            drawKeySignature(
                keySignature = bar.masterBar.keySignature,
                useBassClef = bass,
                startX = barX + 6f * dp,
                notationMid = mid,
                notationStep = notationStep,
                smallCache = smallCache,
                smuflCache = smuflCache,
                dp = dp,
                palette = palette,
            )
        }
    }

    if (tsChanged) {
        val tsX = if (isFirstInSystem) {
            barX + (34f + keyAccCount * 8f + 10f) * dp
        } else {
            barX + (14f + (if (keyChanged) keyAccCount * 8f else 0f)) * dp
        }
        drawTimeSignature(
            ts = bar.masterBar.timeSignature,
            x = tsX,
            notationTop = notationTop,
            notationMid = notationMid,
            tabTop = tabTop,
            tabBottom = tabBottom,
            showStandardNotation = showStandardNotation,
            timeSigCache = timeSigCache,
        )
        if (bassMid != null) {
            drawTimeSignature(
                ts = bar.masterBar.timeSignature,
                x = tsX,
                notationTop = bassMid - 4f * notationStep,
                notationMid = bassMid,
                tabTop = tabTop,
                tabBottom = tabBottom,
                showStandardNotation = true,
                timeSigCache = timeSigCache,
            )
        }
    }
}

private fun DrawScope.drawBarlines(
    masterBar: MasterBar,
    isFirstInSystem: Boolean,
    showStandardNotation: Boolean,
    drawRepeatCountText: Boolean,
    barX: Float,
    barEndX: Float,
    staffTop: Float,
    /** How far the marks above the staff move up over notes that rise above it. */
    rise: Float,
    notationMid: Float,
    notationStep: Float,
    tabTop: Float,
    tabBottom: Float,
    dp: Float,
    palette: TabPalette,
    smallCache: TextCache,
    bassMid: Float? = null,
) {
    val markTop = staffTop - rise
    if (masterBar.isRepeatStart) {
        val rx = if (isFirstInSystem) barX + 2f * dp else barX
        drawLine(palette.text, Offset(rx, staffTop), Offset(rx, tabBottom), 2.8f * dp)
        drawLine(palette.barLine, Offset(rx + 4.5f * dp, staffTop), Offset(rx + 4.5f * dp, tabBottom), 1f * dp)
        val dotX = rx + 8f * dp
        if (showStandardNotation) {
            for (mid in listOfNotNull(notationMid, bassMid)) {
                drawCircle(palette.text, 1.6f * dp, Offset(dotX, mid - notationStep))
                drawCircle(palette.text, 1.6f * dp, Offset(dotX, mid + notationStep))
            }
        }
        val tabMid = (tabTop + tabBottom) / 2f
        drawCircle(palette.text, 1.6f * dp, Offset(dotX, tabMid - 6f * dp))
        drawCircle(palette.text, 1.6f * dp, Offset(dotX, tabMid + 6f * dp))
    }

    if (masterBar.repeatCount > 0) {
        drawLine(palette.barLine, Offset(barEndX - 4.5f * dp, staffTop), Offset(barEndX - 4.5f * dp, tabBottom), 1f * dp)
        drawLine(palette.text, Offset(barEndX, staffTop), Offset(barEndX, tabBottom), 2.8f * dp)
        val dotX = barEndX - 8f * dp
        if (showStandardNotation) {
            for (mid in listOfNotNull(notationMid, bassMid)) {
                drawCircle(palette.text, 1.6f * dp, Offset(dotX, mid - notationStep))
                drawCircle(palette.text, 1.6f * dp, Offset(dotX, mid + notationStep))
            }
        }
        val tabMid = (tabTop + tabBottom) / 2f
        drawCircle(palette.text, 1.6f * dp, Offset(dotX, tabMid - 6f * dp))
        drawCircle(palette.text, 1.6f * dp, Offset(dotX, tabMid + 6f * dp))

        if (drawRepeatCountText && masterBar.repeatCount > 1) {
            val repRes = smallCache.measure("x${masterBar.repeatCount}")
            drawText(repRes, topLeft = Offset(barEndX - repRes.size.width, markTop - 14f * dp), color = palette.accent)
        }
    } else when (masterBar.endBarline) {
        BarlineStyle.DOUBLE -> {
            drawLine(palette.barLine, Offset(barEndX - 3.5f * dp, staffTop), Offset(barEndX - 3.5f * dp, tabBottom), 1.1f * dp)
            drawLine(palette.barLine, Offset(barEndX, staffTop), Offset(barEndX, tabBottom), 1.4f * dp)
        }
        BarlineStyle.FINAL -> {
            drawLine(palette.barLine, Offset(barEndX - 5f * dp, staffTop), Offset(barEndX - 5f * dp, tabBottom), 1.1f * dp)
            drawLine(palette.text, Offset(barEndX, staffTop), Offset(barEndX, tabBottom), 2.8f * dp)
        }
        BarlineStyle.DASHED -> {
            var dashY = staffTop
            while (dashY < tabBottom) {
                drawLine(palette.barLine, Offset(barEndX, dashY), Offset(barEndX, minOf(dashY + 3f * dp, tabBottom)), 1f * dp)
                dashY += 6f * dp
            }
        }
        BarlineStyle.INVISIBLE -> Unit
        BarlineStyle.NORMAL -> drawLine(palette.barLine, Offset(barEndX, staffTop), Offset(barEndX, tabBottom), 1f * dp)
    }
}

private fun DrawScope.drawStandardNotationBar(
    bar: BarLayout,
    barOriginX: Float,
    notationMid: Float,
    notationStep: Float,
    dp: Float,
    palette: TabPalette,
    smallCache: TextCache,
    cueCache: TextCache,
    smuflCache: TextCache?,
    grandStaff: Boolean,
) {
    val headRx = 4.2f * dp
    val smuflHeadW = smuflCache?.measure(SmuflGlyphs.NOTEHEAD_BLACK)?.size?.width?.toFloat()
    val effectiveHeadRx = if (smuflHeadW != null && smuflHeadW > 0f) smuflHeadW / 2f else headRx
    val headShift = effectiveHeadRx * 1.55f

    for (voice in bar.staffVoices(grandStaff, headShift / dp)) {
        drawNotationVoice(voice, barOriginX, notationMid, notationStep, headRx, effectiveHeadRx, headShift, dp, palette, smallCache, cueCache, smuflCache)
    }
}

private fun DrawScope.drawNotationVoice(
    voice: StaffVoice,
    barOriginX: Float,
    notationMid: Float,
    notationStep: Float,
    headRx: Float,
    effectiveHeadRx: Float,
    headShift: Float,
    dp: Float,
    palette: TabPalette,
    smallCache: TextCache,
    cueCache: TextCache,
    smuflCache: TextCache?,
) {
    val beamedBeatIndices = HashSet<Int>()
    for (group in voice.beamGroups) {
        for (i in group.startBeatIndex..group.endBeatIndex) beamedBeatIndices.add(i)
    }
    val headRy = 2.9f * dp

    // Draw noteheads, ledger lines, accidentals, augmentation dots, rests, and single stems/flags
    for (bl in voice.beats) {
        val beat = bl.beat
        val cx = barOriginX + bl.xInBar * dp + 5f * dp
        val accidentalX = if (bl.beatIndex in voice.movedBeats) cx - headShift else cx

        if (beat.isRest) {
            val restMid = notationMid - voice.restStep(bl.beatIndex) * notationStep
            drawStandardRest(beat.duration, cx, restMid, notationStep, dp, palette, smuflCache)
            for (dotIdx in 0 until beat.dotCount) {
                drawCircle(palette.text, 1.5f * dp, Offset(cx + 7f * dp + dotIdx * 3f * dp, restMid - notationStep))
            }
            continue
        }
        if (beat.isEmpty || bl.notes.isEmpty()) continue

        val isHollow = beat.duration == Duration.WHOLE || beat.duration == Duration.HALF
        val sortedNotes = bl.notes.sortedBy { noteStaffStep(it) }

        // Ledger lines from extreme note steps
        val minStep = noteStaffStep(sortedNotes.first()).coerceIn(-20, 20)
        val maxStep = noteStaffStep(sortedNotes.last()).coerceIn(-20, 20)
        if (maxStep >= 6) {
            for (step in 6..maxStep step 2) {
                val ly = notationMid - step * notationStep
                drawLine(palette.notationLine, Offset(cx - 7f * dp, ly), Offset(cx + 7f * dp, ly), 1f * dp)
            }
        }
        if (minStep <= -6) {
            for (step in -6 downTo minStep step 2) {
                val ly = notationMid - step * notationStep
                drawLine(palette.notationLine, Offset(cx - 7f * dp, ly), Offset(cx + 7f * dp, ly), 1f * dp)
            }
        }

        // Draw each notehead (nudging seconds by effectiveHeadRx * 1.6)
        var prevStep: Int? = null
        var prevOffset = false
        for (nl in sortedNotes) {
            val piece = if (nl.isPercussion) PercussionMap.pieceForMidi(nl.midiPitch) else null
            val step = (piece?.staffStep ?: nl.stavePitch.staffStep).coerceIn(-22, 22)
            val nudgeRight = prevStep != null && abs(step - prevStep) == 1 && !prevOffset
            prevStep = step
            prevOffset = nudgeRight

            val nx = if (nudgeRight) cx + effectiveHeadRx * 1.6f else cx
            val ny = notationMid - step * notationStep
            val headColor = if (nl.note.isGhost) palette.mutedText else palette.text

            // Accidental
            if (smuflCache != null) {
                val accGlyph = when (nl.stavePitch.accidental) {
                    1 -> SmuflGlyphs.SHARP
                    -1 -> SmuflGlyphs.FLAT
                    2 -> SmuflGlyphs.NATURAL
                    else -> null
                }
                if (accGlyph != null) {
                    val accRes = smuflCache.measure(accGlyph)
                    drawText(
                        accRes,
                        topLeft = Offset(accidentalX - effectiveHeadRx - accRes.size.width - 2.5f * dp, ny - accRes.firstBaseline),
                        color = headColor,
                    )
                }
            } else {
                when (nl.stavePitch.accidental) {
                    1 -> {
                        val accRes = smallCache.measure("#")
                        drawText(accRes, topLeft = Offset(accidentalX - 11.5f * dp, ny - accRes.size.height / 2f), color = headColor)
                    }
                    -1 -> {
                        val accRes = smallCache.measure("b")
                        drawText(accRes, topLeft = Offset(accidentalX - 11.5f * dp, ny - accRes.size.height / 2f), color = headColor)
                    }
                    2 -> {
                        val accRes = smallCache.measure("n")
                        drawText(accRes, topLeft = Offset(accidentalX - 11.5f * dp, ny - accRes.size.height / 2f), color = headColor)
                    }
                }
            }

            val wholeHalfGlyph = if (beat.duration == Duration.WHOLE) SmuflGlyphs.NOTEHEAD_WHOLE else SmuflGlyphs.NOTEHEAD_HALF
            if (piece != null) {
                drawPercussionNoteHead(
                    noteHead = piece.noteHead,
                    cx = nx,
                    cy = ny,
                    headRx = headRx,
                    headRy = headRy,
                    isHollow = isHollow,
                    color = headColor,
                    dp = dp,
                    smuflCache = smuflCache,
                    wholeHalfGlyph = wholeHalfGlyph,
                )
            } else if (smuflCache != null) {
                val headGlyph = when (beat.duration) {
                    Duration.WHOLE -> SmuflGlyphs.NOTEHEAD_WHOLE
                    Duration.HALF -> SmuflGlyphs.NOTEHEAD_HALF
                    else -> SmuflGlyphs.NOTEHEAD_BLACK
                }
                val headRes = smuflCache.measure(headGlyph)
                drawText(
                    headRes,
                    topLeft = Offset(nx - headRes.size.width / 2f, ny - headRes.firstBaseline),
                    color = headColor,
                )
            } else {
                rotate(degrees = -18f, pivot = Offset(nx, ny)) {
                    drawOval(
                        color = headColor,
                        topLeft = Offset(nx - headRx, ny - headRy),
                        size = Size(headRx * 2f, headRy * 2f),
                        style = if (isHollow) Stroke(width = 1.4f * dp) else Fill,
                    )
                }
            }

            for (dotIdx in 0 until beat.dotCount) {
                val dotY = if (step % 2 == 0) ny - notationStep * 0.7f else ny
                drawCircle(headColor, 1.5f * dp, Offset(nx + effectiveHeadRx + 3.5f * dp + dotIdx * 3f * dp, dotY))
            }

            val grace = nl.note.effects.graceNote
            if (grace != null) {
                drawStandardGraceNote(
                    grace = grace,
                    mainNote = nl.note,
                    mainX = nx,
                    mainY = ny,
                    mainStep = step,
                    hasAccidental = nl.stavePitch.accidental != 0,
                    notationMid = notationMid,
                    notationStep = notationStep,
                    headRx = effectiveHeadRx,
                    headRy = headRy,
                    color = headColor,
                    dp = dp,
                    palette = palette,
                )
            }

            val fingerLabel = formatFingeringLabel(nl.note)
            if (fingerLabel != null) {
                val fRes = cueCache.measure(fingerLabel)
                val fx = nx + effectiveHeadRx + (if (beat.dotCount > 0) 6.5f + (beat.dotCount - 1) * 3f else 2f) * dp
                val fy = ny - fRes.size.height * 0.55f
                drawText(fRes, topLeft = Offset(fx, fy), color = palette.articulation)
            }
        }

        // Un-beamed stem & flag
        if (bl.beatIndex !in beamedBeatIndices && beat.duration != Duration.WHOLE) {
            val avgStep = sortedNotes.map { noteStaffStep(it) }.average().toFloat()
            val stemUp = voice.stemUp ?: (avgStep < 0f)
            val stemX = if (stemUp) cx + effectiveHeadRx - 0.6f * dp else cx - effectiveHeadRx + 0.6f * dp
            val yMin = notationMid - maxStep * notationStep
            val yMax = notationMid - minStep * notationStep
            val stemLen = NOTATION_STEM_DP * dp
            val tipY = if (stemUp) yMin - stemLen else yMax + stemLen
            val baseY = if (stemUp) yMax else yMin

            drawLine(palette.stem, Offset(stemX, baseY), Offset(stemX, tipY), 1.2f * dp)

            val flags = ScoreLayoutEngine.beamCountForDuration(beat.duration)
            if (flags > 0) {
                drawNotationFlags(stemX, tipY, stemUp, flags, dp, palette, smuflCache)
            }
        }
    }

    // Draw standard notation beam groups
    for (group in voice.beamGroups) {
        drawNotationBeamGroup(
            voice = voice,
            group = group,
            barOriginX = barOriginX,
            notationMid = notationMid,
            notationStep = notationStep,
            headRx = effectiveHeadRx,
            dp = dp,
            palette = palette,
        )
    }
}

private fun DrawScope.drawNotationBeamGroup(
    voice: StaffVoice,
    group: BeamGroup,
    barOriginX: Float,
    notationMid: Float,
    notationStep: Float,
    headRx: Float,
    dp: Float,
    palette: TabPalette,
) {
    val beatsInGroup = (group.startBeatIndex..group.endBeatIndex)
        .mapNotNull { voice.beats.getOrNull(it) }
        .filter { it.notes.isNotEmpty() && !it.beat.isRest }
    if (beatsInGroup.size < 2) return

    val avgStep = beatsInGroup.flatMap { it.notes }.map { noteStaffStep(it) }.average().toFloat()
    val stemUp = voice.stemUp ?: (avgStep < 0f)
    val stemOffset = if (stemUp) headRx - 0.6f * dp else -headRx + 0.6f * dp

    val firstBeat = beatsInGroup.first()
    val lastBeat = beatsInGroup.last()
    val firstAvg = firstBeat.notes.map { noteStaffStep(it) }.average().toFloat()
    val lastAvg = lastBeat.notes.map { noteStaffStep(it) }.average().toFloat()
    val rawSlope = ((firstAvg - lastAvg) * notationStep * 0.35f).coerceIn(-6f * dp, 6f * dp)

    val x0 = barOriginX + firstBeat.xInBar * dp + 5f * dp + stemOffset
    val x1 = barOriginX + lastBeat.xInBar * dp + 5f * dp + stemOffset
    val dx = (x1 - x0).coerceAtLeast(1f)

    // Compute baseline beam Y so every stem is at least 18*dp long
    val minStemLen = 18f * dp
    var beamY0 = if (stemUp) Float.POSITIVE_INFINITY else Float.NEGATIVE_INFINITY

    for (bl in beatsInGroup) {
        val bx = barOriginX + bl.xInBar * dp + 5f * dp + stemOffset
        val t = (bx - x0) / dx
        val slopeAtB = rawSlope * t
        val minNoteY = notationMid - bl.notes.maxOf { noteStaffStep(it).coerceIn(-22, 22) } * notationStep
        val maxNoteY = notationMid - bl.notes.minOf { noteStaffStep(it).coerceIn(-22, 22) } * notationStep
        if (stemUp) {
            beamY0 = min(beamY0, minNoteY - minStemLen - slopeAtB)
        } else {
            beamY0 = max(beamY0, maxNoteY + minStemLen - slopeAtB)
        }
    }
    val beamY1 = beamY0 + rawSlope

    // Draw stems
    for (bl in beatsInGroup) {
        val bx = barOriginX + bl.xInBar * dp + 5f * dp + stemOffset
        val t = (bx - x0) / dx
        val by = beamY0 + (beamY1 - beamY0) * t
        val startY = if (stemUp) {
            notationMid - bl.notes.minOf { noteStaffStep(it).coerceIn(-22, 22) } * notationStep
        } else {
            notationMid - bl.notes.maxOf { noteStaffStep(it).coerceIn(-22, 22) } * notationStep
        }
        drawLine(palette.stem, Offset(bx, startY), Offset(bx, by), 1.2f * dp)
    }

    // Draw primary and secondary beams
    val beamThickness = 2.6f * dp
    val beamSpacing = 4.0f * dp
    val dir = if (stemUp) 1f else -1f

    drawLine(palette.text, Offset(x0, beamY0), Offset(x1, beamY1), beamThickness)

    for (level in 2..group.maxBeams) {
        val yShift = (level - 1) * beamSpacing * dir
        var runStart: Int? = null
        for (idx in beatsInGroup.indices) {
            val bc = ScoreLayoutEngine.beamCountForDuration(beatsInGroup[idx].beat.duration)
            if (bc >= level) {
                if (runStart == null) runStart = idx
            } else if (runStart != null) {
                drawSubBeamSegment(
                    beatsInGroup = beatsInGroup,
                    startIdx = runStart,
                    endIdx = idx - 1,
                    x0 = x0,
                    dx = dx,
                    beamY0 = beamY0,
                    beamY1 = beamY1,
                    yShift = yShift,
                    stemOffset = stemOffset,
                    barOriginX = barOriginX,
                    thickness = beamThickness * 0.85f,
                    dp = dp,
                    palette = palette,
                )
                runStart = null
            }
        }
        if (runStart != null) {
            drawSubBeamSegment(
                beatsInGroup = beatsInGroup,
                startIdx = runStart,
                endIdx = beatsInGroup.lastIndex,
                x0 = x0,
                dx = dx,
                beamY0 = beamY0,
                beamY1 = beamY1,
                yShift = yShift,
                stemOffset = stemOffset,
                barOriginX = barOriginX,
                thickness = beamThickness * 0.85f,
                dp = dp,
                palette = palette,
            )
        }
    }
}

private fun DrawScope.drawSubBeamSegment(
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
    thickness: Float,
    dp: Float,
    palette: TabPalette,
) {
    val sx = barOriginX + beatsInGroup[startIdx].xInBar * dp + 5f * dp + stemOffset
    val ex = if (endIdx > startIdx) {
        barOriginX + beatsInGroup[endIdx].xInBar * dp + 5f * dp + stemOffset
    } else {
        if (startIdx == 0) sx + 7f * dp else sx - 7f * dp
    }
    val sy = beamY0 + (beamY1 - beamY0) * ((sx - x0) / dx) + yShift
    val ey = beamY0 + (beamY1 - beamY0) * ((ex - x0) / dx) + yShift
    drawLine(palette.text, Offset(sx, sy), Offset(ex, ey), thickness)
}

private fun DrawScope.drawNotationFlags(
    stemX: Float,
    tipY: Float,
    stemUp: Boolean,
    count: Int,
    dp: Float,
    palette: TabPalette,
    smuflCache: TextCache?,
) {
    if (smuflCache != null) {
        val flagGlyph = when (count) {
            1 -> if (stemUp) SmuflGlyphs.FLAG_8TH_UP else SmuflGlyphs.FLAG_8TH_DOWN
            2 -> if (stemUp) SmuflGlyphs.FLAG_16TH_UP else SmuflGlyphs.FLAG_16TH_DOWN
            3 -> if (stemUp) SmuflGlyphs.FLAG_32ND_UP else SmuflGlyphs.FLAG_32ND_DOWN
            else -> if (stemUp) SmuflGlyphs.FLAG_64TH_UP else SmuflGlyphs.FLAG_64TH_DOWN
        }
        val flagRes = smuflCache.measure(flagGlyph)
        drawText(
            flagRes,
            topLeft = Offset(stemX - 0.6f * dp, tipY - flagRes.firstBaseline),
            color = palette.text,
        )
        return
    }
    val dir = if (stemUp) 1f else -1f
    for (i in 0 until count) {
        val y = tipY + i * 3.8f * dp * dir
        val path = Path().apply {
            moveTo(stemX, y)
            quadraticTo(
                stemX + 6f * dp, y + 3f * dp * dir,
                stemX + 4.5f * dp, y + 8f * dp * dir,
            )
        }
        drawPath(path, color = palette.text, style = Stroke(width = 1.5f * dp, cap = StrokeCap.Round))
    }
}

private fun DrawScope.drawStandardRest(
    duration: Duration,
    cx: Float,
    notationMid: Float,
    step: Float,
    dp: Float,
    palette: TabPalette,
    smuflCache: TextCache?,
) {
    if (smuflCache != null) {
        val (glyph, refY) = when (duration) {
            Duration.WHOLE -> SmuflGlyphs.REST_WHOLE to (notationMid - 2f * step)
            Duration.HALF -> SmuflGlyphs.REST_HALF to notationMid
            Duration.QUARTER -> SmuflGlyphs.REST_QUARTER to notationMid
            Duration.EIGHTH -> SmuflGlyphs.REST_EIGHTH to notationMid
            Duration.SIXTEENTH -> SmuflGlyphs.REST_16TH to notationMid
            Duration.THIRTY_SECOND -> SmuflGlyphs.REST_32ND to notationMid
            Duration.SIXTY_FOURTH -> SmuflGlyphs.REST_64TH to notationMid
        }
        val res = smuflCache.measure(glyph)
        drawText(
            res,
            topLeft = Offset(cx - res.size.width / 2f, refY - res.firstBaseline),
            color = palette.text,
        )
        return
    }
    when (duration) {
        Duration.WHOLE -> {
            drawRect(
                color = palette.text,
                topLeft = Offset(cx - 4.5f * dp, notationMid - 2f * step),
                size = Size(9f * dp, 3.2f * dp),
            )
        }
        Duration.HALF -> {
            drawRect(
                color = palette.text,
                topLeft = Offset(cx - 4.5f * dp, notationMid - 3.2f * dp),
                size = Size(9f * dp, 3.2f * dp),
            )
        }
        Duration.QUARTER -> {
            val path = Path().apply {
                moveTo(cx - 2f * dp, notationMid - 7f * dp)
                lineTo(cx + 2.5f * dp, notationMid - 2.5f * dp)
                lineTo(cx - 2f * dp, notationMid + 1.5f * dp)
                lineTo(cx + 2f * dp, notationMid + 5.5f * dp)
                quadraticTo(cx - 2.5f * dp, notationMid + 5f * dp, cx - 1f * dp, notationMid + 8f * dp)
            }
            drawPath(
                path,
                color = palette.text,
                style = Stroke(width = 1.8f * dp, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
        else -> {
            val hooks = ScoreLayoutEngine.beamCountForDuration(duration).coerceAtLeast(1)
            val topY = notationMid - 5f * dp
            val botY = notationMid + 6f * dp
            drawLine(palette.text, Offset(cx + 2f * dp, topY), Offset(cx - 2f * dp, botY), 1.4f * dp)
            for (i in 0 until hooks) {
                val hy = topY + i * 3.5f * dp
                val hx = cx + 2f * dp - i * 1.2f * dp
                drawCircle(palette.text, 1.7f * dp, Offset(hx - 2.5f * dp, hy + 0.5f * dp))
                drawLine(palette.text, Offset(hx - 2.5f * dp, hy + 1f * dp), Offset(hx, hy), 1.2f * dp)
            }
        }
    }
}

private const val LYRIC_TOP_DP = 38f
private const val LYRIC_ROW_DP = 12f

/** Draws lyric syllables under the TAB of one bar. ponytail: first 2 lines only (fits the space below the staff), no collision avoidance. */
private fun DrawScope.drawLyricsBar(
    bar: BarLayout,
    barOriginX: Float,
    y: Float,
    lyricMaps: List<Map<Pair<Int, Int>, String>>,
    dp: Float,
    palette: TabPalette,
    cache: TextCache,
) {
    for ((line, map) in lyricMaps.withIndex()) {
        for (bl in bar.beats) {
            val syllable = map[bar.barIndex to bl.beatIndex] ?: continue
            drawText(cache.measure(syllable), topLeft = Offset(barOriginX + bl.xInBar * dp, y + line * LYRIC_ROW_DP * dp), color = palette.text)
        }
    }
}

/** Dynamic marks of one bar, in the row under the rhythm stems and tuplet numbers. */
private fun DrawScope.drawDynamicsBar(
    bar: BarLayout,
    barOriginX: Float,
    tabBottom: Float,
    marks: Map<Pair<Int, Int>, String>,
    dp: Float,
    cache: TextCache,
    asGlyphs: Boolean,
) {
    for (bl in bar.beats) {
        val name = marks[bar.barIndex to bl.beatIndex] ?: continue
        val res = cache.measure(if (asGlyphs) SmuflGlyphs.dynamic(name) else name)
        val cx = barOriginX + bl.xInBar * dp + 5f * dp
        drawText(res, topLeft = Offset(cx - res.size.width / 2f, tabBottom + 42.5f * dp - res.firstBaseline))
    }
}

private fun DrawScope.drawTabBar(
    bar: BarLayout,
    systemBars: List<BarLayout>,
    idxInSys: Int,
    leftMargin: Float,
    staffTop: Float,
    tabTop: Float,
    tabBottom: Float,
    tabLineSpacing: Float,
    stringCount: Int,
    dp: Float,
    palette: TabPalette,
    showChordDiagrams: Boolean,
    chordDiagrams: Map<String, ChordDiagramShape>,
    initialLastDiagramRightX: Float,
    noteCache: TextCache,
    markerCache: TextCache,
    smallCache: TextCache,
    cueCache: TextCache,
    /** How far chord names, text and tempo move up over notes that rise above the staff. */
    rise: Float,
): Float {
    val barOriginX = leftMargin + bar.x * dp
    val rhythm = bar.rhythmVoice()
    val beamedIndices = HashSet<Int>()
    for (group in rhythm.beamGroups) {
        for (i in group.startBeatIndex..group.endBeatIndex) beamedIndices.add(i)
    }

    var lastDiagramRightX = initialLastDiagramRightX

    for ((voiceIndex, bl) in bar.tabBeats()) {
        val beat = bl.beat
        val beatX = barOriginX + bl.xInBar * dp
        val beatCenterX = beatX + 5f * dp
        val rowTop = staffTop - rise

        // Chord diagram + chord name or beat text above top staff
        val diagram = if (showChordDiagrams && !beat.chordName.isNullOrBlank()) {
            chordDiagrams[beat.chordName]
        } else {
            null
        }
        if (diagram != null) {
            if (beatX >= lastDiagramRightX + 2f * dp) {
                lastDiagramRightX = drawChordDiagram(
                    label = beat.chordName ?: diagram.name,
                    shape = diagram,
                    x = beatX,
                    gridBottomY = rowTop - 18f * dp,
                    dp = dp,
                    palette = palette,
                    markerCache = markerCache,
                    smallCache = smallCache,
                )
            } else {
                val cRes = markerCache.measure((beat.chordName ?: diagram.name).take(14))
                drawText(cRes, topLeft = Offset(beatX, rowTop - 52f * dp))
            }
            val extraText = beat.text
            if (!extraText.isNullOrBlank() && extraText != beat.chordName) {
                val tRes = markerCache.measure(extraText.take(14))
                drawText(tRes, topLeft = Offset(beatX, rowTop - 15f * dp))
            }
        } else {
            val chordOrText = beat.chordName ?: beat.text
            if (!chordOrText.isNullOrBlank()) {
                val cRes = markerCache.measure(chordOrText.take(14))
                drawText(cRes, topLeft = Offset(beatX, rowTop - 15f * dp))
            }
        }

        // Palm mute (P.M.) & vibrato wave above staff
        val hasPalmMute = bl.notes.any { it.note.effects.palmMute }
        val hasVibrato = beat.effects.vibrato || bl.notes.any { it.note.effects.vibrato }
        val tempoBpm = beat.automation?.tempoBpm
        if (tempoBpm != null && tempoBpm > 0) {
            val tempoRes = smallCache.measure("\u2669=$tempoBpm")
            val hasChordOrText = diagram != null || !beat.chordName.isNullOrBlank() || !beat.text.isNullOrBlank()
            val tempoY = when {
                diagram != null -> rowTop - 64f * dp
                hasChordOrText || hasPalmMute -> rowTop - 26f * dp
                else -> rowTop - 15f * dp
            }
            drawText(tempoRes, topLeft = Offset(beatX, tempoY), color = palette.accent)
        }
        if (hasPalmMute) {
            val pmRes = smallCache.measure("P.M.")
            drawText(pmRes, topLeft = Offset(beatX, rowTop - 11f * dp), color = palette.articulation)
        }
        if (hasVibrato) {
            drawVibratoWave(
                xStart = beatX,
                xEnd = beatX + max(14f * dp, bl.width * dp * 0.7f),
                y = rowTop - (if (hasPalmMute) 16f else 7f) * dp,
                dp = dp,
                palette = palette,
            )
        }

        if (beat.isRest) {
            val tabMid = (tabTop + tabBottom) / 2f
            val restBarW = 7f * dp
            val restBarH = 2.6f * dp
            when (beat.duration) {
                Duration.WHOLE -> drawRect(palette.text, Offset(beatCenterX - restBarW / 2f, tabMid - 5f * dp), Size(restBarW, restBarH))
                Duration.HALF -> drawRect(palette.text, Offset(beatCenterX - restBarW / 2f, tabMid - restBarH), Size(restBarW, restBarH))
                else -> {
                    val rRes = noteCache.measure("r")
                    drawRect(
                        color = palette.bg,
                        topLeft = Offset(beatCenterX - rRes.size.width / 2f - 2f * dp, tabMid - rRes.size.height / 2f),
                        size = Size(rRes.size.width + 4f * dp, rRes.size.height.toFloat()),
                    )
                    drawText(rRes, topLeft = Offset(beatCenterX - rRes.size.width / 2f, tabMid - rRes.size.height / 2f), color = palette.mutedText)
                }
            }
            continue
        }

        if (beat.isEmpty) continue

        // Draw fret numbers and note-level articulations on TAB strings
        for (nl in bl.notes) {
            val note = nl.note
            if (note.string !in 1..stringCount) continue
            val ny = tabTop + (note.string - 1) * tabLineSpacing
            val label = formatTabNoteLabel(note)
            val measured = noteCache.measure(label)
            val w = measured.size.width.toFloat()
            val h = measured.size.height.toFloat()
            val (fretShift, drawNumber) = placeTabFret(bar, voiceIndex, bl, note, dp, noteCache)
            val noteCenterX = beatCenterX + fretShift
            val textColor = if (note.isGhost) palette.mutedText else palette.text

            if (drawNumber) {
                drawRect(
                    color = palette.bg,
                    topLeft = Offset(noteCenterX - w / 2f - 2f * dp, ny - h / 2f),
                    size = Size(w + 4f * dp, h),
                )
                drawText(
                    textLayoutResult = measured,
                    topLeft = Offset(noteCenterX - w / 2f, ny - h / 2f),
                    color = textColor,
                )
            }

            val grace = note.effects.graceNote
            if (grace != null) {
                drawTabGraceNote(
                    grace = grace,
                    noteCenterX = noteCenterX,
                    mainHalfW = w / 2f,
                    mainHalfH = h / 2f,
                    ny = ny,
                    dp = dp,
                    palette = palette,
                    cueCache = cueCache,
                )
            }

            val fingerLabel = formatFingeringLabel(note)
            if (fingerLabel != null) {
                val fRes = cueCache.measure(fingerLabel)
                val hasRightDecoration = note.effects.bendPoints.isNotEmpty() || note.effects.slideTypes.isNotEmpty()
                val fx = noteCenterX + w / 2f + 1.5f * dp
                val fy = if (hasRightDecoration) {
                    ny - h * 0.55f - fRes.size.height * 0.45f
                } else {
                    ny - fRes.size.height * 0.55f
                }
                drawRect(
                    color = palette.bg,
                    topLeft = Offset(fx - 1f * dp, fy),
                    size = Size(fRes.size.width + 2f * dp, fRes.size.height.toFloat()),
                )
                drawText(fRes, topLeft = Offset(fx, fy), color = palette.articulation)
            }

            // Bend arrow + value label
            if (note.effects.bendPoints.isNotEmpty()) {
                drawBend(
                    note = note,
                    startX = noteCenterX + w / 2f + 2f * dp,
                    startY = ny,
                    dp = dp,
                    palette = palette,
                    smallCache = smallCache,
                )
            }

            // Slide diagonal line
            if (note.effects.slideTypes.isNotEmpty()) {
                drawSlide(
                    note = note,
                    next = findAdjacentBeatNote(listOf(bar), 0, voiceIndex, bl.beatIndex, note.string, forward = true, leftMargin = leftMargin, dp = dp, noteCache = noteCache),
                    noteRightX = noteCenterX + w / 2f + 2f * dp,
                    ny = ny,
                    tabLineSpacing = tabLineSpacing,
                    dp = dp,
                    palette = palette,
                    noteCache = noteCache,
                )
            }

            // Tie incoming from previous beat on same string
            if (note.isTied) {
                val prev = findAdjacentBeatNote(systemBars, idxInSys, voiceIndex, bl.beatIndex, note.string, forward = false, leftMargin = leftMargin, dp = dp, noteCache = noteCache)
                val targetY = ny - h * 0.45f
                if (prev != null) {
                    val arc = Path().apply {
                        moveTo(prev.centerX + 4f * dp, targetY)
                        quadraticTo((prev.centerX + noteCenterX) / 2f, targetY - 6f * dp, noteCenterX - 4f * dp, targetY)
                    }
                    drawPath(arc, color = palette.articulation, style = Stroke(width = 1.2f * dp))
                } else {
                    val arc = Path().apply {
                        moveTo(noteCenterX - 14f * dp, targetY - 3f * dp)
                        quadraticTo(noteCenterX - 8f * dp, targetY - 6f * dp, noteCenterX - 4f * dp, targetY)
                    }
                    drawPath(arc, color = palette.articulation, style = Stroke(width = 1.2f * dp))
                }
            }

            // Hammer-on / Pull-off arc forward to next beat on same string
            if (note.effects.hammerOnPullOff) {
                val next = findAdjacentBeatNote(systemBars, idxInSys, voiceIndex, bl.beatIndex, note.string, forward = true, leftMargin = leftMargin, dp = dp, noteCache = noteCache)
                val arcY = ny - h * 0.48f
                val endX = next?.centerX?.minus(4f * dp) ?: (noteCenterX + 16f * dp)
                val midX = (noteCenterX + 4f * dp + endX) / 2f
                val arc = Path().apply {
                    moveTo(noteCenterX + 4f * dp, arcY)
                    quadraticTo(midX, arcY - 7f * dp, endX, arcY)
                }
                drawPath(arc, color = palette.accent, style = Stroke(width = 1.2f * dp))
                val hopoLabel = when {
                    next == null -> "H/P"
                    next.note.fret > note.fret -> "H"
                    next.note.fret < note.fret -> "P"
                    else -> "H/P"
                }
                val hRes = smallCache.measure(hopoLabel)
                drawText(hRes, topLeft = Offset(midX - hRes.size.width / 2f, arcY - 12f * dp), color = palette.accent)
            }
        }

        // TAB rhythmic stem below staff for un-beamed beats (non-whole)
        if (voiceIndex == rhythm.voiceIndex && bl.beatIndex !in beamedIndices && beat.duration != Duration.WHOLE && bl.notes.isNotEmpty()) {
            val stemTopY = if (beat.duration == Duration.HALF) tabBottom + 12f * dp else tabBottom + 6f * dp
            val stemBotY = tabBottom + 24f * dp
            drawLine(palette.stem, Offset(beatCenterX, stemTopY), Offset(beatCenterX, stemBotY), 1.2f * dp)

            val flags = ScoreLayoutEngine.beamCountForDuration(beat.duration)
            if (flags > 0) {
                drawTabFlags(beatCenterX, stemBotY, flags, dp, palette)
            }
            for (dotIdx in 0 until beat.dotCount) {
                drawCircle(palette.stem, 1.5f * dp, Offset(beatCenterX + 4.5f * dp + dotIdx * 3f * dp, stemBotY - 4f * dp))
            }
        }
    }

    // TAB rhythmic beams below staff
    drawTabBeamGroups(rhythm, barOriginX, tabBottom, dp, palette)

    // Tuplet brackets below TAB stems
    drawTupletBrackets(rhythm, barOriginX, tabBottom + 31f * dp, dp, palette, smallCache)

    return lastDiagramRightX
}

private fun DrawScope.drawChordDiagram(
    label: String,
    shape: ChordDiagramShape,
    x: Float,
    gridBottomY: Float,
    dp: Float,
    palette: TabPalette,
    markerCache: TextCache,
    smallCache: TextCache,
): Float {
    val strSpacing = 3.0f * dp
    val fretSpacing = 3.8f * dp
    val gridW = 5f * strSpacing
    val gridH = 4f * fretSpacing
    val gridLeft = x + 1f * dp
    val gridTop = gridBottomY - gridH
    val gridRight = gridLeft + gridW

    val xoCenterY = gridTop - 3.6f * dp
    val nameRes = markerCache.measure(label.take(14))
    drawText(
        textLayoutResult = nameRes,
        topLeft = Offset(x, xoCenterY - nameRes.size.height - 1.5f * dp),
    )

    // 6 vertical strings (low E on left -> high E on right)
    for (s in 0..5) {
        val sx = gridLeft + s * strSpacing
        drawLine(palette.line, Offset(sx, gridTop), Offset(sx, gridBottomY), 0.8f * dp)
    }

    // 5 horizontal fret wires (thick nut at top when baseFret <= 1)
    for (f in 0..4) {
        val fy = gridTop + f * fretSpacing
        val isNut = f == 0 && shape.baseFret <= 1
        drawLine(
            color = if (isNut) palette.text else palette.line,
            start = Offset(gridLeft, fy),
            end = Offset(gridRight, fy),
            strokeWidth = if (isNut) 2.2f * dp else 0.8f * dp,
        )
    }

    var rightMostX = max(gridRight, x + nameRes.size.width.toFloat())
    if (shape.baseFret > 1) {
        val frRes = smallCache.measure("${shape.baseFret}fr")
        val frX = gridRight + 2f * dp
        drawText(
            textLayoutResult = frRes,
            topLeft = Offset(frX, gridTop + fretSpacing * 0.5f - frRes.size.height / 2f),
            color = palette.mutedText,
        )
        rightMostX = max(rightMostX, frX + frRes.size.width)
    }

    val stringLimit = min(6, shape.frets.size)
    for (i in 0 until stringLimit) {
        val fret = shape.frets[i]
        val sx = gridLeft + i * strSpacing
        when {
            fret < 0 -> {
                val r = 1.2f * dp
                drawLine(palette.mutedText, Offset(sx - r, xoCenterY - r), Offset(sx + r, xoCenterY + r), 0.9f * dp)
                drawLine(palette.mutedText, Offset(sx - r, xoCenterY + r), Offset(sx + r, xoCenterY - r), 0.9f * dp)
            }
            fret == 0 -> {
                drawCircle(
                    color = palette.text,
                    radius = 1.25f * dp,
                    center = Offset(sx, xoCenterY),
                    style = Stroke(width = 0.9f * dp),
                )
            }
            else -> {
                val relFret = if (shape.baseFret > 1) fret - shape.baseFret + 1 else fret
                if (relFret in 1..4) {
                    val cy = gridTop + (relFret - 0.5f) * fretSpacing
                    drawCircle(
                        color = palette.text,
                        radius = 1.35f * dp,
                        center = Offset(sx, cy),
                    )
                }
            }
        }
    }

    return rightMostX
}

private fun DrawScope.drawTabBeamGroups(
    voice: VoiceLayout,
    barOriginX: Float,
    tabBottom: Float,
    dp: Float,
    palette: TabPalette,
) {
    val stemTopY = tabBottom + 6f * dp
    val beamY = tabBottom + 24f * dp
    val beamThickness = 2.4f * dp
    val beamStep = 3.6f * dp

    for (group in voice.beamGroups) {
        val beats = (group.startBeatIndex..group.endBeatIndex)
            .mapNotNull { voice.beats.getOrNull(it) }
            .filter { !it.beat.isRest && !it.beat.isEmpty }
        if (beats.size < 2) continue

        for (bl in beats) {
            val sx = barOriginX + bl.xInBar * dp + 5f * dp
            drawLine(palette.stem, Offset(sx, stemTopY), Offset(sx, beamY), 1.2f * dp)
            for (dotIdx in 0 until bl.beat.dotCount) {
                drawCircle(palette.stem, 1.5f * dp, Offset(sx + 4.2f * dp + dotIdx * 3f * dp, beamY - 5f * dp))
            }
        }

        val xStart = barOriginX + beats.first().xInBar * dp + 5f * dp
        val xEnd = barOriginX + beats.last().xInBar * dp + 5f * dp
        drawLine(palette.text, Offset(xStart, beamY), Offset(xEnd, beamY), beamThickness)

        for (level in 2..group.maxBeams) {
            val ly = beamY - (level - 1) * beamStep
            var runStart: Int? = null
            for (idx in beats.indices) {
                val bc = ScoreLayoutEngine.beamCountForDuration(beats[idx].beat.duration)
                if (bc >= level) {
                    if (runStart == null) runStart = idx
                } else if (runStart != null) {
                    val sx = barOriginX + beats[runStart].xInBar * dp + 5f * dp
                    val ex = if (idx - 1 > runStart) {
                        barOriginX + beats[idx - 1].xInBar * dp + 5f * dp
                    } else if (runStart == 0) {
                        sx + 7f * dp
                    } else {
                        sx - 7f * dp
                    }
                    drawLine(palette.text, Offset(sx, ly), Offset(ex, ly), beamThickness * 0.85f)
                    runStart = null
                }
            }
            if (runStart != null) {
                val sx = barOriginX + beats[runStart].xInBar * dp + 5f * dp
                val ex = if (beats.lastIndex > runStart) {
                    barOriginX + beats.last().xInBar * dp + 5f * dp
                } else if (runStart == 0) {
                    sx + 7f * dp
                } else {
                    sx - 7f * dp
                }
                drawLine(palette.text, Offset(sx, ly), Offset(ex, ly), beamThickness * 0.85f)
            }
        }
    }
}

private fun DrawScope.drawTabFlags(
    stemX: Float,
    tipY: Float,
    count: Int,
    dp: Float,
    palette: TabPalette,
) {
    for (i in 0 until count) {
        val y = tipY - i * 3.5f * dp
        drawLine(palette.text, Offset(stemX, y), Offset(stemX + 6f * dp, y - 4f * dp), 1.5f * dp)
    }
}

private fun DrawScope.drawTupletBrackets(
    voice: VoiceLayout,
    barOriginX: Float,
    y: Float,
    dp: Float,
    palette: TabPalette,
    smallCache: TextCache,
) {
    for (span in voice.tupletSpans) {
        val first = voice.beats.getOrNull(span.startBeatIndex) ?: continue
        val last = voice.beats.getOrNull(span.endBeatIndex) ?: continue
        val x1 = barOriginX + first.xInBar * dp + 2f * dp
        val x2 = barOriginX + last.xInBar * dp + 8f * dp
        if (x2 <= x1) continue

        val numRes = smallCache.measure(span.enters.toString())
        val midX = (x1 + x2) / 2f
        val gapHalf = numRes.size.width / 2f + 3f * dp

        drawLine(palette.mutedText, Offset(x1, y - 4f * dp), Offset(x1, y), 1f * dp)
        drawLine(palette.mutedText, Offset(x2, y - 4f * dp), Offset(x2, y), 1f * dp)
        if (midX - gapHalf > x1) {
            drawLine(palette.mutedText, Offset(x1, y), Offset(midX - gapHalf, y), 1f * dp)
        }
        if (x2 > midX + gapHalf) {
            drawLine(palette.mutedText, Offset(midX + gapHalf, y), Offset(x2, y), 1f * dp)
        }
        drawText(numRes, topLeft = Offset(midX - numRes.size.width / 2f, y - numRes.size.height / 2f), color = palette.mutedText)
    }
}

private fun DrawScope.drawBend(
    note: Note,
    startX: Float,
    startY: Float,
    dp: Float,
    palette: TabPalette,
    smallCache: TextCache,
) {
    val maxVal = note.effects.bendPoints.maxOfOrNull { it.value } ?: 100
    val label = formatBendValue(maxVal)
    val endX = startX + 10f * dp
    val endY = startY - 12f * dp

    val path = Path().apply {
        moveTo(startX, startY)
        quadraticTo(startX + 9f * dp, startY - 1f * dp, endX, endY)
    }
    drawPath(path, color = palette.bend, style = Stroke(width = 1.3f * dp, cap = StrokeCap.Round))

    // Arrowhead pointing up
    drawLine(palette.bend, Offset(endX, endY), Offset(endX - 2.6f * dp, endY + 3.2f * dp), 1.3f * dp)
    drawLine(palette.bend, Offset(endX, endY), Offset(endX + 2.6f * dp, endY + 3.2f * dp), 1.3f * dp)

    val bRes = smallCache.measure(label)
    drawText(bRes, topLeft = Offset(endX - bRes.size.width / 2f, endY - bRes.size.height - 1f * dp), color = palette.bend)
}

private fun DrawScope.drawSlide(
    note: Note,
    next: AdjacentNotePos?,
    noteRightX: Float,
    ny: Float,
    tabLineSpacing: Float,
    dp: Float,
    palette: TabPalette,
    noteCache: TextCache,
) {
    val types = note.effects.slideTypes
    val isConnecting = SlideType.SHIFT in types || SlideType.LEGATO in types

    if (isConnecting && next != null) {
        val nextLabelW = noteCache.measure(formatTabNoteLabel(next.note)).size.width.toFloat()
        val endX = (next.centerX - nextLabelW / 2f - 2f * dp).coerceAtLeast(noteRightX + 4f * dp)
        val deltaY = when {
            next.note.fret > note.fret -> -3.5f * dp
            next.note.fret < note.fret -> 3.5f * dp
            else -> 0f
        }
        drawLine(palette.articulation, Offset(noteRightX, ny - deltaY * 0.5f), Offset(endX, ny + deltaY * 0.5f), 1.3f * dp)
    } else {
        val slope = when {
            SlideType.OUT_UP in types || SlideType.IN_BELOW in types -> -4f * dp
            else -> 4f * dp
        }
        val offsetX = if (SlideType.IN_BELOW in types || SlideType.IN_ABOVE in types) -14f * dp else 2f * dp
        val sx = noteRightX + offsetX
        val ex = sx + min(10f * dp, tabLineSpacing * 0.8f)
        drawLine(palette.articulation, Offset(sx, ny - slope), Offset(ex, ny + slope), 1.3f * dp)
    }
}

private fun DrawScope.drawVibratoWave(
    xStart: Float,
    xEnd: Float,
    y: Float,
    dp: Float,
    palette: TabPalette,
) {
    val step = 3.5f * dp
    val amp = 1.6f * dp
    val path = Path().apply {
        moveTo(xStart, y)
        var x = xStart
        var up = true
        while (x + step <= xEnd) {
            val mid = x + step / 2f
            val next = x + step
            quadraticTo(mid, y + (if (up) -amp else amp), next, y)
            x = next
            up = !up
        }
    }
    drawPath(path, color = palette.accent, style = Stroke(width = 1.1f * dp, cap = StrokeCap.Round))
}

private data class AdjacentNotePos(
    val note: Note,
    val centerX: Float,
)

private fun findAdjacentBeatNote(
    systemBars: List<BarLayout>,
    idxInSys: Int,
    voiceIndex: Int,
    beatIndex: Int,
    stringNumber: Int,
    forward: Boolean,
    leftMargin: Float,
    dp: Float,
    noteCache: TextCache,
): AdjacentNotePos? {
    val (bar, beat) = adjacentBeat(systemBars, idxInSys, voiceIndex, beatIndex, forward) ?: return null
    val matching = beat.notes.firstOrNull { it.note.string == stringNumber }?.note ?: return null
    return AdjacentNotePos(matching, leftMargin + (bar.x + beat.xInBar) * dp + 5f * dp + placeTabFret(bar, voiceIndex, beat, matching, dp, noteCache).first)
}

private fun placeTabFret(bar: BarLayout, voiceIndex: Int, bl: BeatLayout, note: Note, dp: Float, noteCache: TextCache): Pair<Float, Boolean> =
    bar.placeFret(voiceIndex, bl, note, FRET_SHIFT * dp, 2f * dp) { noteCache.measure(formatTabNoteLabel(it)).size.width / 2f }

private fun formatTabNoteLabel(note: Note): String = when {
    note.isDead -> "x"
    note.isGhost -> "(${note.fret})"
    note.effects.harmonic != null -> "<${note.fret}>"
    else -> note.fret.toString()
}

private fun formatFingeringLabel(note: Note): String? {
    val left = note.effects.leftFinger?.symbol
    val right = note.effects.rightFinger?.symbol
    return when {
        left != null && right != null -> "$left/$right"
        left != null -> left
        right != null -> right
        else -> null
    }
}

private fun DrawScope.drawStandardGraceNote(
    grace: GraceNote,
    mainNote: Note,
    mainX: Float,
    mainY: Float,
    mainStep: Int,
    hasAccidental: Boolean,
    notationMid: Float,
    notationStep: Float,
    headRx: Float,
    headRy: Float,
    color: Color,
    dp: Float,
    palette: TabPalette,
) {
    val fretDelta = grace.fret - mainNote.fret
    val stepDelta = when {
        fretDelta == 0 -> 0
        fretDelta > 0 -> max(1, (fretDelta + 1) / 2).coerceAtMost(4)
        else -> min(-1, (fretDelta - 1) / 2).coerceAtLeast(-4)
    }
    val graceStep = (mainStep + stepDelta).coerceIn(-22, 22)
    val graceY = notationMid - graceStep * notationStep
    val graceRx = max(2.2f * dp, headRx * 0.62f)
    val graceRy = max(1.6f * dp, headRy * 0.62f)
    val graceX = mainX - headRx - (if (hasAccidental) 14f else 8f) * dp

    rotate(degrees = -18f, pivot = Offset(graceX, graceY)) {
        drawOval(
            color = color,
            topLeft = Offset(graceX - graceRx, graceY - graceRy),
            size = Size(graceRx * 2f, graceRy * 2f),
            style = Fill,
        )
    }

    val stemX = graceX + graceRx - 0.5f * dp
    val tipY = graceY - 11.5f * dp
    drawLine(palette.stem, Offset(stemX, graceY), Offset(stemX, tipY), 1.0f * dp)
    val flagPath = Path().apply {
        moveTo(stemX, tipY)
        quadraticTo(stemX + 4.5f * dp, tipY + 2.5f * dp, stemX + 3.2f * dp, tipY + 6.5f * dp)
    }
    drawPath(flagPath, color = palette.stem, style = Stroke(width = 1.0f * dp, cap = StrokeCap.Round))
    drawLine(
        color = palette.stem,
        start = Offset(stemX - 3.2f * dp, graceY - 4.5f * dp),
        end = Offset(stemX + 3.2f * dp, graceY - 9.5f * dp),
        strokeWidth = 1.0f * dp,
    )

    if (grace.isSlide) {
        drawLine(
            color = palette.articulation,
            start = Offset(graceX + graceRx + 1f * dp, graceY),
            end = Offset(mainX - headRx - 1f * dp, mainY),
            strokeWidth = 1.0f * dp,
        )
    } else if (grace.isHopo) {
        val slurY = max(graceY, mainY) + graceRy + 2f * dp
        val slur = Path().apply {
            moveTo(graceX, graceY + graceRy + 1.5f * dp)
            quadraticTo((graceX + mainX) / 2f, slurY + 4f * dp, mainX - headRx * 0.4f, mainY + headRy + 1.5f * dp)
        }
        drawPath(slur, color = palette.accent, style = Stroke(width = 0.9f * dp))
    }
}

private fun DrawScope.drawTabGraceNote(
    grace: GraceNote,
    noteCenterX: Float,
    mainHalfW: Float,
    mainHalfH: Float,
    ny: Float,
    dp: Float,
    palette: TabPalette,
    cueCache: TextCache,
) {
    val gRes = cueCache.measure(grace.fret.toString())
    val gw = gRes.size.width.toFloat()
    val gh = gRes.size.height.toFloat()
    val gx = noteCenterX - mainHalfW - gw - 4.5f * dp
    val gy = ny - gh * 0.65f - 1.5f * dp

    drawRect(
        color = palette.bg,
        topLeft = Offset(gx - 1f * dp, gy),
        size = Size(gw + 2f * dp, gh),
    )
    drawText(gRes, topLeft = Offset(gx, gy), color = palette.accent)

    val gCenterX = gx + gw / 2f
    val mainLeftX = noteCenterX - mainHalfW
    if (grace.isHopo) {
        val arc = Path().apply {
            moveTo(gCenterX, gy - 0.5f * dp)
            quadraticTo((gCenterX + mainLeftX) / 2f, gy - 4.5f * dp, mainLeftX, ny - mainHalfH * 0.7f)
        }
        drawPath(arc, color = palette.accent, style = Stroke(width = 1.0f * dp))
    } else if (grace.isSlide) {
        drawLine(
            color = palette.articulation,
            start = Offset(gx + gw + 0.5f * dp, gy + gh * 0.7f),
            end = Offset(mainLeftX - 0.5f * dp, ny + 1f * dp),
            strokeWidth = 1.0f * dp,
        )
    }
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

private fun DrawScope.drawPercussionNoteHead(
    noteHead: PercussionNoteHead,
    cx: Float,
    cy: Float,
    headRx: Float,
    headRy: Float,
    isHollow: Boolean,
    color: Color,
    dp: Float,
    smuflCache: TextCache?,
    wholeHalfGlyph: String,
) {
    when (noteHead) {
        PercussionNoteHead.CROSS -> {
            if (smuflCache != null) {
                val res = smuflCache.measure(SmuflGlyphs.NOTEHEAD_X)
                drawText(res, topLeft = Offset(cx - res.size.width / 2f, cy - res.firstBaseline), color = color)
            } else {
                val r = 3.2f * dp
                drawLine(color, Offset(cx - r, cy - r), Offset(cx + r, cy + r), 1.4f * dp)
                drawLine(color, Offset(cx - r, cy + r), Offset(cx + r, cy - r), 1.4f * dp)
            }
        }
        PercussionNoteHead.CIRCLE_CROSS -> {
            if (smuflCache != null) {
                val res = smuflCache.measure(SmuflGlyphs.NOTEHEAD_X)
                drawText(res, topLeft = Offset(cx - res.size.width / 2f, cy - res.firstBaseline), color = color)
            } else {
                val r = 2.8f * dp
                drawLine(color, Offset(cx - r, cy - r), Offset(cx + r, cy + r), 1.3f * dp)
                drawLine(color, Offset(cx - r, cy + r), Offset(cx + r, cy - r), 1.3f * dp)
            }
            drawCircle(
                color = color,
                radius = 4.6f * dp,
                center = Offset(cx, cy),
                style = Stroke(width = 1.2f * dp),
            )
        }
        PercussionNoteHead.DIAMOND -> {
            val dx = 4.2f * dp
            val dy = 3.4f * dp
            val path = Path().apply {
                moveTo(cx, cy - dy)
                lineTo(cx + dx, cy)
                lineTo(cx, cy + dy)
                lineTo(cx - dx, cy)
                close()
            }
            drawPath(
                path = path,
                color = color,
                style = if (isHollow) Stroke(width = 1.4f * dp) else Fill,
            )
        }
        PercussionNoteHead.TRIANGLE -> {
            val dx = 4.0f * dp
            val dy = 3.3f * dp
            val path = Path().apply {
                moveTo(cx, cy - dy)
                lineTo(cx + dx, cy + dy)
                lineTo(cx - dx, cy + dy)
                close()
            }
            drawPath(
                path = path,
                color = color,
                style = if (isHollow) Stroke(width = 1.4f * dp) else Fill,
            )
        }
        PercussionNoteHead.NORMAL -> {
            if (smuflCache != null) {
                val glyph = if (isHollow) wholeHalfGlyph else SmuflGlyphs.NOTEHEAD_BLACK
                val res = smuflCache.measure(glyph)
                drawText(res, topLeft = Offset(cx - res.size.width / 2f, cy - res.firstBaseline), color = color)
            } else {
                rotate(degrees = -18f, pivot = Offset(cx, cy)) {
                    drawOval(
                        color = color,
                        topLeft = Offset(cx - headRx, cy - headRy),
                        size = Size(headRx * 2f, headRy * 2f),
                        style = if (isHollow) Stroke(width = 1.4f * dp) else Fill,
                    )
                }
            }
        }
    }
}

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
        com.guitarcraft.layout.SystemLayout(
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

private fun DrawScope.drawMultirestBar(
    count: Int,
    bar: BarLayout,
    prevMasterBar: MasterBar?,
    isFirstInSystem: Boolean,
    showStandardNotation: Boolean,
    barX: Float,
    barEndX: Float,
    notationTop: Float,
    notationMid: Float,
    bassMid: Float?,
    tabTop: Float,
    tabBottom: Float,
    dp: Float,
    palette: TabPalette,
    noteCache: TextCache,
) {
    val tsChanged = bar.masterBar.showsTimeSignatureAfter(prevMasterBar)
    val keyChanged = prevMasterBar != null && prevMasterBar.keySignature != bar.masterBar.keySignature
    val keyAcc = abs(bar.masterBar.keySignature).coerceAtMost(7)

    val leftPadDp = 14f +
        (if (bar.masterBar.isRepeatStart) 10f else 0f) +
        (if (bar.barIndex > 0 && tsChanged) 26f else 0f) +
        (if (bar.barIndex > 0 && keyChanged && keyAcc > 0) keyAcc * 8f else 0f) +
        (if (isFirstInSystem) (34f + keyAcc * 8f + (if (bar.barIndex == 0) 26f else 0f)) else 0f)
    val rightPadDp = 12f + (if (bar.masterBar.repeatCount > 0) 10f else 0f)

    val hLeft = barX + (leftPadDp + 6f) * dp
    val hRight = (barEndX - (rightPadDp + 6f) * dp).coerceAtLeast(hLeft + 24f * dp)
    val hMidX = (hLeft + hRight) / 2f
    val countRes = noteCache.measure(count.toString())

    if (showStandardNotation) {
        val capHalf = 5f * dp
        for (mid in listOfNotNull(notationMid, bassMid)) {
            drawLine(palette.text, Offset(hLeft, mid - capHalf), Offset(hLeft, mid + capHalf), 1.8f * dp)
            drawLine(palette.text, Offset(hRight, mid - capHalf), Offset(hRight, mid + capHalf), 1.8f * dp)
            drawLine(palette.text, Offset(hLeft, mid), Offset(hRight, mid), 4.6f * dp)
            drawText(
                textLayoutResult = countRes,
                topLeft = Offset(hMidX - countRes.size.width / 2f, mid - (notationMid - notationTop) - countRes.size.height - 2f * dp),
                color = palette.text,
            )
        }
    }

    val tabMidY = (tabTop + tabBottom) / 2f
    val tabCapHalf = 6f * dp
    drawRect(
        color = palette.bg,
        topLeft = Offset(hLeft - 2f * dp, tabMidY - tabCapHalf - 1f * dp),
        size = Size((hRight - hLeft) + 4f * dp, tabCapHalf * 2f + 2f * dp),
    )
    drawLine(palette.text, Offset(hLeft, tabMidY - tabCapHalf), Offset(hLeft, tabMidY + tabCapHalf), 1.8f * dp)
    drawLine(palette.text, Offset(hRight, tabMidY - tabCapHalf), Offset(hRight, tabMidY + tabCapHalf), 1.8f * dp)
    drawLine(palette.text, Offset(hLeft, tabMidY), Offset(hRight, tabMidY), 4.6f * dp)

    val pillW = countRes.size.width + 8f * dp
    val pillH = countRes.size.height.toFloat()
    drawRect(
        color = palette.bg,
        topLeft = Offset(hMidX - pillW / 2f, tabMidY - pillH / 2f),
        size = Size(pillW, pillH),
    )
    drawText(
        textLayoutResult = countRes,
        topLeft = Offset(hMidX - countRes.size.width / 2f, tabMidY - pillH / 2f),
        color = palette.text,
    )
}
