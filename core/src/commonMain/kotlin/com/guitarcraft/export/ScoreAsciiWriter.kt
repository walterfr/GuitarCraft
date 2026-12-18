package com.guitarcraft.export

import com.guitarcraft.layout.PercussionMap
import com.guitarcraft.layout.PercussionNoteHead
import com.guitarcraft.layout.ScoreLayoutEngine
import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.SlideType
import com.guitarcraft.model.Track
import com.guitarcraft.theory.MusicTheory
import kotlin.math.max

/**
 * Clean-room, pure-Kotlin ASCII Tablature exporter.
 */
class ScoreAsciiWriter {
    fun renderText(score: Score, trackIndex: Int = 0, barsPerLine: Int = 4): String {
        val chunkSize = barsPerLine.coerceAtLeast(1)
        val track = score.tracks.getOrNull(trackIndex) ?: score.tracks.firstOrNull()
        val sb = StringBuilder(4096)

        val title = score.title.trim().ifEmpty { "Untitled Score" }
        sb.append(title).append('\n')
        score.artist.trim().takeIf { it.isNotEmpty() }?.let {
            sb.append("Artist: ").append(it).append('\n')
        }
        score.album.trim().takeIf { it.isNotEmpty() }?.let {
            sb.append("Album: ").append(it).append('\n')
        }
        val trackName = track?.name?.trim()?.ifEmpty { "Track ${track.index + 1}" } ?: "No Track"
        sb.append("Track: ").append(trackName).append('\n')
        sb.append("Tempo: ").append(score.tempo).append(" BPM").append('\n')
        if (track != null) {
            sb.append("Tuning: ").append(formatTuning(track)).append('\n')
            if (!track.isPercussion && track.capo > 0) {
                sb.append("Capo: ").append(track.capo).append('\n')
            }
        }
        sb.append('\n')

        if (track == null || track.bars.isEmpty()) {
            sb.append("(No bars to display)\n")
            return sb.toString()
        }

        val lineLabels = buildLineLabels(track)
        val labelWidth = lineLabels.maxOfOrNull { it.length } ?: 2
        val paddedLabels = lineLabels.map { it.padEnd(labelWidth) }
        val lineCount = paddedLabels.size

        val totalBars = track.bars.size
        var chunkStart = 0
        while (chunkStart < totalBars) {
            val chunkEnd = minOf(totalBars, chunkStart + chunkSize)
            renderChunk(
                sb = sb,
                score = score,
                track = track,
                startBarIdx = chunkStart,
                endBarIdx = chunkEnd,
                paddedLabels = paddedLabels,
                labelWidth = labelWidth,
                lineCount = lineCount,
            )
            if (chunkEnd < totalBars) {
                sb.append('\n')
            }
            chunkStart = chunkEnd
        }

        return sb.toString()
    }

    fun write(score: Score, trackIndex: Int = 0, barsPerLine: Int = 4): ByteArray =
        renderText(score, trackIndex, barsPerLine).encodeToByteArray()

    private data class BeatCell(
        val colWidth: Int,
        val tokensByLine: Map<Int, String>,
        val fingeringLabel: String?,
        val chordHeader: String?,
        val hasPalmMute: Boolean,
        val tupletEnters: Int?,
    )

    private data class RenderedBar(
        val barIndex: Int,
        val masterBar: MasterBar,
        val prevMasterBar: MasterBar?,
        val cells: List<BeatCell>,
        val leftBarline: String,
        val rightSeparator: String,
    )

    private fun renderChunk(
        sb: StringBuilder,
        score: Score,
        track: Track,
        startBarIdx: Int,
        endBarIdx: Int,
        paddedLabels: List<String>,
        labelWidth: Int,
        lineCount: Int,
    ) {
        val bars = ArrayList<RenderedBar>(endBarIdx - startBarIdx)
        for (barIdx in startBarIdx until endBarIdx) {
            val bar = track.bars[barIdx]
            val mb = masterBarFor(score, bar, barIdx)
            val prevMb = if (barIdx > 0) masterBarFor(score, track.bars[barIdx - 1], barIdx - 1) else null
            val nextMb = if (barIdx + 1 < endBarIdx) masterBarFor(score, track.bars[barIdx + 1], barIdx + 1) else null

            val beats = bar.voices.firstOrNull()?.beats.orEmpty()
            val tupletStarts = HashMap<Int, Int>()
            for (span in ScoreLayoutEngine.computeTupletSpans(beats)) {
                tupletStarts[span.startBeatIndex] = span.enters
            }

            val cells = buildBeatCells(
                score = score,
                track = track,
                barIdx = barIdx,
                bar = bar,
                lineCount = lineCount,
                tupletStarts = tupletStarts,
            )

            val leftBarline = if (barIdx == startBarIdx) {
                if (mb.isRepeatStart) "||:" else "|"
            } else {
                ""
            }

            val prevRepEnd = mb.repeatCount > 0
            val nextRepStart = nextMb?.isRepeatStart == true
            val rightSep = when {
                prevRepEnd && nextRepStart -> ":||:"
                prevRepEnd -> ":||"
                nextRepStart -> "||:"
                mb.endBarline == com.guitarcraft.model.BarlineStyle.DOUBLE ||
                    mb.endBarline == com.guitarcraft.model.BarlineStyle.FINAL -> "||"
                else -> "|"
            }

            bars.add(
                RenderedBar(
                    barIndex = barIdx,
                    masterBar = mb,
                    prevMasterBar = prevMb,
                    cells = cells,
                    leftBarline = leftBarline,
                    rightSeparator = rightSep,
                ),
            )
        }

        val stringRows = Array(lineCount) { s -> StringBuilder(paddedLabels[s]) }
        val barHeaderRow = StringBuilder(" ".repeat(labelWidth))
        val chordTempoRow = StringBuilder(" ".repeat(labelWidth))
        val techTupletRow = StringBuilder(" ".repeat(labelWidth))
        val fingeringRow = StringBuilder(" ".repeat(labelWidth))

        var hasChordOrTempo = false
        var hasTechOrTuplet = false
        var hasFingering = false

        for (rb in bars) {
            if (rb.leftBarline.isNotEmpty()) {
                for (s in 0 until lineCount) {
                    stringRows[s].append(rb.leftBarline)
                }
            }

            val barHeaderStartCol = stringRows[0].length
            val barHeaderText = buildBarHeaderAnnotation(rb)
            if (barHeaderText.isNotEmpty()) {
                placeText(barHeaderRow, barHeaderStartCol, barHeaderText)
            }

            for (s in 0 until lineCount) {
                stringRows[s].append('-')
            }

            if (rb.cells.isEmpty()) {
                for (s in 0 until lineCount) {
                    stringRows[s].append("--------")
                }
            } else {
                for (cell in rb.cells) {
                    val beatCol = stringRows[0].length
                    if (!cell.chordHeader.isNullOrEmpty()) {
                        placeText(chordTempoRow, beatCol, cell.chordHeader)
                        hasChordOrTempo = true
                    }
                    val techLabel = buildTechTupletLabel(cell)
                    if (techLabel.isNotEmpty()) {
                        placeText(techTupletRow, beatCol, techLabel)
                        hasTechOrTuplet = true
                    }
                    if (!cell.fingeringLabel.isNullOrEmpty()) {
                        placeText(fingeringRow, beatCol, cell.fingeringLabel)
                        hasFingering = true
                    }

                    for (s in 0 until lineCount) {
                        val tok = cell.tokensByLine[s] ?: ""
                        stringRows[s].append(tok)
                        val pad = cell.colWidth - tok.length
                        for (p in 0 until pad) {
                            stringRows[s].append('-')
                        }
                    }
                }
            }

            if (rb.masterBar.repeatCount > 1) {
                val repLabel = "x${rb.masterBar.repeatCount}"
                val repCol = max(barHeaderStartCol, stringRows[0].length - repLabel.length)
                placeText(barHeaderRow, repCol, repLabel)
            }

            for (s in 0 until lineCount) {
                stringRows[s].append(rb.rightSeparator)
            }
        }

        sb.append(barHeaderRow.toString().trimEnd()).append('\n')
        if (hasChordOrTempo) {
            sb.append(chordTempoRow.toString().trimEnd()).append('\n')
        }
        if (hasTechOrTuplet) {
            sb.append(techTupletRow.toString().trimEnd()).append('\n')
        }
        for (s in 0 until lineCount) {
            sb.append(stringRows[s]).append('\n')
        }
        if (hasFingering) {
            sb.append(fingeringRow.toString().trimEnd()).append('\n')
        }
    }

    /**
     * One cell per column of the bar: every beat of voice 1, plus the start of every beat of voices 2 to 4 that
     * plays notes, as wide as the time to the next column. A string shows the note of the lowest voice that starts
     * one there.
     */
    private fun buildBeatCells(
        score: Score,
        track: Track,
        barIdx: Int,
        bar: Bar,
        lineCount: Int,
        tupletStarts: Map<Int, Int>,
    ): List<BeatCell> {
        val columns = HashMap<Long, MutableList<Pair<Int, Int>>>()
        var end = 0L
        bar.voices.take(4).forEachIndexed { voiceIdx, voice ->
            var tick = 0L
            voice.beats.forEachIndexed { beatIdx, beat ->
                val next = tick + ScoreLayoutEngine.computeBeatTicks(beat)
                if (voiceIdx == 0 || (!beat.isRest && !beat.isEmpty && beat.notes.isNotEmpty())) {
                    columns.getOrPut(tick) { ArrayList() }.add(voiceIdx to beatIdx)
                    end = max(end, next)
                }
                tick = next
            }
        }
        val starts = columns.keys.sorted()

        return starts.mapIndexed { colIdx, tick ->
            val entries = columns.getValue(tick)
            val ticks = (starts.getOrNull(colIdx + 1) ?: end) - tick
            val minWidth = when {
                ticks >= 3840 -> 10
                ticks >= 1920 -> 6
                ticks >= 960 -> 4
                ticks >= 480 -> 3
                else -> 2
            }

            val tokensByLine = LinkedHashMap<Int, String>()
            for ((voiceIdx, beatIdx) in entries) {
                val beat = bar.voices[voiceIdx].beats[beatIdx]
                for ((lineIdx, tok) in beatTokens(score, track, barIdx, voiceIdx, beatIdx, beat, lineCount)) {
                    tokensByLine.getOrPut(lineIdx) { tok }
                }
            }
            val maxTokenLen = tokensByLine.values.maxOfOrNull { it.length } ?: 0
            val colWidth = max(minWidth, maxTokenLen + 1)

            val beatIdx = entries.first().takeIf { it.first == 0 }?.second
            val beat = beatIdx?.let { bar.voices[0].beats[it] }
            val fingeringParts = ArrayList<String>()
            if (beat != null && !beat.isRest && !beat.isEmpty) {
                for (note in beat.notes) {
                    val lf = note.effects.leftFinger?.symbol
                    val rf = note.effects.rightFinger?.symbol
                    if (lf != null || rf != null) {
                        val fPart = when {
                            lf != null && rf != null -> "$lf/$rf"
                            lf != null -> lf
                            else -> rf!!
                        }
                        fingeringParts.add(fPart)
                    }
                }
            }

            val tupletEnters = beatIdx?.let { idx ->
                tupletStarts[idx] ?: beat?.tuplet?.takeIf { tupletStarts.isEmpty() && it.enters > 1 }?.enters
            }
            BeatCell(
                colWidth = colWidth,
                tokensByLine = tokensByLine,
                fingeringLabel = if (fingeringParts.isNotEmpty()) fingeringParts.distinct().joinToString(",") else null,
                chordHeader = beat?.let { buildBeatHeader(it) },
                hasPalmMute = beat?.notes?.any { it.effects.palmMute } == true,
                tupletEnters = tupletEnters,
            )
        }
    }

    /** The tokens of one beat by line; a later note on the same string wins, a later drum on the same line does not. */
    private fun beatTokens(
        score: Score,
        track: Track,
        barIdx: Int,
        voiceIdx: Int,
        beatIdx: Int,
        beat: Beat,
        lineCount: Int,
    ): Map<Int, String> {
        val tokensByLine = LinkedHashMap<Int, String>()
        if (beat.isRest || beat.isEmpty) return tokensByLine
        for (note in beat.notes) {
            if (track.isPercussion) {
                val (lineIdx, tok) = percussionNoteToken(note)
                if (lineIdx in 0 until lineCount) {
                    tokensByLine.getOrPut(lineIdx) { tok }
                }
            } else {
                val lineIdx = note.string - 1
                if (lineIdx in 0 until lineCount) {
                    tokensByLine[lineIdx] = formatMelodicNoteToken(score, track, barIdx, voiceIdx, beatIdx, beat, note)
                }
            }
        }
        return tokensByLine
    }

    private fun buildBeatHeader(beat: Beat): String? {
        val parts = ArrayList<String>(3)
        beat.chordName?.trim()?.takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        beat.automation?.tempoBpm?.takeIf { it > 0 }?.let { parts.add("Q=$it") }
        beat.text?.trim()?.takeIf { it.isNotEmpty() && it != beat.chordName?.trim() }?.let { parts.add(it) }
        return if (parts.isEmpty()) null else parts.joinToString(" ")
    }

    private fun buildTechTupletLabel(cell: BeatCell): String {
        val parts = ArrayList<String>(2)
        if (cell.hasPalmMute) parts.add("P.M.")
        if (cell.tupletEnters != null) parts.add("(${cell.tupletEnters})")
        return parts.joinToString(" ")
    }

    private fun buildBarHeaderAnnotation(rb: RenderedBar): String {
        val mb = rb.masterBar
        val parts = ArrayList<String>()
        parts.add("${rb.barIndex + 1}")
        if (mb.isFreeTime) {
            parts.add("free time")
        } else if (rb.barIndex == 0 || (rb.prevMasterBar != null && rb.prevMasterBar.timeSignature != mb.timeSignature)) {
            parts.add("${mb.timeSignature.numerator}/${mb.timeSignature.denominator}")
        }
        mb.marker?.title?.trim()?.takeIf { it.isNotEmpty() }?.let {
            parts.add("[$it]")
        }
        if (mb.alternateEndingMask != 0) {
            val endings = (1..30)
                .filter { (mb.alternateEndingMask and (1 shl (it - 1))) != 0 }
                .joinToString(",") { "$it." }
            if (endings.isNotEmpty()) {
                parts.add("($endings)")
            }
        }
        for (dir in mb.directions) {
            val label = dir.label.trim()
            if (label.isNotEmpty()) {
                parts.add(label)
            }
        }
        return parts.joinToString(" ")
    }

    private fun formatMelodicNoteToken(
        score: Score,
        track: Track,
        barIdx: Int,
        voiceIdx: Int,
        beatIdx: Int,
        beat: Beat,
        note: Note,
    ): String {
        val sb = StringBuilder()

        val grace = note.effects.graceNote
        if (grace != null) {
            val conn = when {
                grace.isHopo -> if (grace.fret > note.fret) "p" else "h"
                grace.isSlide -> if (grace.fret > note.fret) "\\" else "/"
                else -> "-"
            }
            sb.append('g').append(grace.fret).append(conn)
        }

        when {
            note.isDead -> sb.append('x')
            note.isGhost -> sb.append('(').append(note.fret).append(')')
            note.effects.harmonic != null -> sb.append('<').append(note.fret).append('>')
            else -> sb.append(note.fret)
        }

        if (note.effects.bendPoints.isNotEmpty()) {
            sb.append('b')
        }
        if (note.effects.hammerOnPullOff) {
            val nextNote = findNextNoteOnString(score, track, barIdx, voiceIdx, beatIdx, note.string)
            val hopo = if (nextNote != null && nextNote.fret < note.fret) 'p' else 'h'
            sb.append(hopo)
        }
        if (note.effects.slideTypes.isNotEmpty()) {
            val types = note.effects.slideTypes
            val slideChar = when {
                SlideType.OUT_DOWN in types || SlideType.IN_ABOVE in types -> '\\'
                SlideType.OUT_UP in types || SlideType.IN_BELOW in types -> '/'
                else -> {
                    val nextNote = findNextNoteOnString(score, track, barIdx, voiceIdx, beatIdx, note.string)
                    if (nextNote != null && nextNote.fret < note.fret) '\\' else '/'
                }
            }
            sb.append(slideChar)
        }
        if (note.effects.vibrato || beat.effects.vibrato) {
            sb.append('~')
        }
        if (note.isTied) {
            sb.append('_')
        }

        return sb.toString()
    }

    private fun percussionNoteToken(note: Note): Pair<Int, String> {
        val midi = note.fret
        return when (midi) {
            35, 36 -> 5 to "o"
            41, 43, 45 -> 4 to "o"
            38, 40 -> 3 to if (note.isGhost) "(o)" else "o"
            37, 39 -> 3 to "x"
            47, 48, 50 -> 2 to "o"
            42 -> 1 to "x"
            44 -> 1 to "p"
            46 -> 1 to "o"
            51, 59 -> 1 to "x"
            53, 54, 56 -> 1 to "d"
            49, 52, 55, 57 -> 0 to "X"
            else -> {
                val piece = PercussionMap.pieceForMidi(midi)
                val line = when {
                    piece.staffStep >= 6 -> 0
                    piece.staffStep >= 4 -> 1
                    piece.staffStep >= 2 -> 2
                    piece.staffStep >= 0 -> 3
                    piece.staffStep >= -2 -> 4
                    else -> 5
                }
                val sym = when {
                    note.isDead -> "x"
                    piece.noteHead == PercussionNoteHead.CROSS || piece.noteHead == PercussionNoteHead.CIRCLE_CROSS -> "x"
                    else -> "o"
                }
                line to sym
            }
        }
    }

    private fun findNextNoteOnString(
        score: Score,
        track: Track,
        barIdx: Int,
        voiceIdx: Int,
        beatIdx: Int,
        stringNumber: Int,
    ): Note? {
        val currentBeats = track.bars.getOrNull(barIdx)?.voices?.getOrNull(voiceIdx)?.beats.orEmpty()
        val sameBarNext = currentBeats.getOrNull(beatIdx + 1)
        if (sameBarNext != null) {
            return sameBarNext.notes.firstOrNull { it.string == stringNumber }
        }
        val nextBarFirst = track.bars.getOrNull(barIdx + 1)?.voices?.getOrNull(voiceIdx)?.beats?.firstOrNull()
        return nextBarFirst?.notes?.firstOrNull { it.string == stringNumber }
    }

    private fun masterBarFor(score: Score, bar: Bar, barIdx: Int): MasterBar =
        score.masterBars.getOrNull(bar.masterBarIndex)
            ?: score.masterBars.getOrNull(barIdx)
            ?: MasterBar(index = barIdx)

    private fun buildLineLabels(track: Track): List<String> {
        if (track.isPercussion) {
            return listOf("CC", "HH", "HT", "SD", "LT", "BD")
        }
        if (track.strings.isNotEmpty()) {
            return track.strings.map { midiToNoteName(it) }
        }
        return listOf("E4", "B3", "G3", "D3", "A2", "E2")
    }

    private fun formatTuning(track: Track): String {
        if (track.isPercussion) return "Percussion (Drum Kit)"
        if (track.strings.isEmpty()) return "Standard"
        val highToLow = track.strings.joinToString(" ") { midiToNoteName(it) }
        val lowToHighPc = track.strings.reversed().joinToString(" ") { midiToPitchClass(it) }
        return "$lowToHighPc (low-to-high) / $highToLow (high-to-low)"
    }

    private fun midiToPitchClass(midi: Int): String {
        val m = midi.coerceIn(0, 127)
        return MusicTheory.NOTE_NAMES[m % 12]
    }

    private fun midiToNoteName(midi: Int): String {
        val m = midi.coerceIn(0, 127)
        val pc = m % 12
        val octave = (m / 12) - 1
        return "${MusicTheory.NOTE_NAMES[pc]}$octave"
    }

    private fun placeText(row: StringBuilder, preferredCol: Int, text: String) {
        if (text.isEmpty()) return
        var col = preferredCol.coerceAtLeast(0)
        while (col < row.length && row[col] != ' ') {
            col++
        }
        if (col > 0 && col - 1 < row.length && row[col - 1] != ' ') {
            col++
        }
        while (row.length < col) {
            row.append(' ')
        }
        for (ch in text) {
            if (col < row.length) {
                row.setCharAt(col, ch)
            } else {
                row.append(ch)
            }
            col++
        }
    }
}
