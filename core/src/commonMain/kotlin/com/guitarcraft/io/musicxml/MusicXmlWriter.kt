package com.guitarcraft.io.musicxml

import com.guitarcraft.layout.isBassStaffPitch
import com.guitarcraft.model.*
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Clean-room, pure-Kotlin MusicXML 4.0 (`<score-partwise>`) writer.
 */
class MusicXmlWriter {

    fun write(score: Score): ByteArray {
        val sb = StringBuilder(16384)
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        sb.append("<score-partwise version=\"4.0\">\n")

        writeWorkAndIdentification(sb, score)
        writePartList(sb, score)

        for ((tIdx, track) in score.tracks.withIndex()) {
            writePart(sb, score, track, tIdx)
        }

        sb.append("</score-partwise>\n")
        return sb.toString().encodeToByteArray()
    }

    private fun writeWorkAndIdentification(sb: StringBuilder, score: Score) {
        if (score.title.isNotEmpty()) {
            sb.append("  <work>\n")
            sb.append("    <work-title>").append(escapeXml(score.title)).append("</work-title>\n")
            sb.append("  </work>\n")
        }
        if (score.subtitle.isNotEmpty()) {
            sb.append("  <movement-title>").append(escapeXml(score.subtitle)).append("</movement-title>\n")
        }

        val hasIdentification = score.music.isNotEmpty() ||
            score.artist.isNotEmpty() ||
            score.words.isNotEmpty() ||
            score.tabAuthor.isNotEmpty() ||
            score.copyright.isNotEmpty()

        if (hasIdentification) {
            sb.append("  <identification>\n")
            if (score.music.isNotEmpty()) {
                sb.append("    <creator type=\"composer\">").append(escapeXml(score.music)).append("</creator>\n")
            }
            if (score.artist.isNotEmpty()) {
                sb.append("    <creator type=\"artist\">").append(escapeXml(score.artist)).append("</creator>\n")
            }
            if (score.words.isNotEmpty()) {
                sb.append("    <creator type=\"lyricist\">").append(escapeXml(score.words)).append("</creator>\n")
            }
            if (score.tabAuthor.isNotEmpty()) {
                sb.append("    <creator type=\"arranger\">").append(escapeXml(score.tabAuthor)).append("</creator>\n")
            }
            if (score.copyright.isNotEmpty()) {
                sb.append("    <rights>").append(escapeXml(score.copyright)).append("</rights>\n")
            }
            sb.append("  </identification>\n")
        }
    }

    private fun writePartList(sb: StringBuilder, score: Score) {
        sb.append("  <part-list>\n")
        for ((idx, track) in score.tracks.withIndex()) {
            val partId = "P${idx + 1}"
            val instId = "$partId-I1"
            val midiCh = resolveScoreMidiChannel(score, track, idx)
            val xmlChannel = when {
                track.isPercussion -> 10
                track.channel in 1..16 && track.channel != 10 -> track.channel
                else -> ((idx % 15) + 1).let { if (it >= 10) it + 1 else it }
            }
            val xmlProgram = if (track.isPercussion) {
                1
            } else {
                ((midiCh?.instrument ?: 25) + 1).coerceIn(1, 128)
            }
            val volumePercent = ((midiCh?.volume ?: 100) * 100.0 / 127.0).roundToInt().coerceIn(0, 100)
            val panDeg = (((midiCh?.balance ?: 64) - 64) * 90.0 / 63.0).roundToInt().coerceIn(-90, 90)
            val partName = track.name.ifBlank { "Track ${idx + 1}" }

            sb.append("    <score-part id=\"").append(partId).append("\">\n")
            sb.append("      <part-name>").append(escapeXml(partName)).append("</part-name>\n")
            sb.append("      <score-instrument id=\"").append(instId).append("\">\n")
            sb.append("        <instrument-name>").append(escapeXml(partName)).append("</instrument-name>\n")
            sb.append("      </score-instrument>\n")
            sb.append("      <midi-instrument id=\"").append(instId).append("\">\n")
            sb.append("        <midi-channel>").append(xmlChannel).append("</midi-channel>\n")
            sb.append("        <midi-program>").append(xmlProgram).append("</midi-program>\n")
            sb.append("        <volume>").append(volumePercent).append("</volume>\n")
            sb.append("        <pan>").append(panDeg).append("</pan>\n")
            sb.append("      </midi-instrument>\n")
            sb.append("    </score-part>\n")
        }
        sb.append("  </part-list>\n")
    }

    private fun writePart(sb: StringBuilder, score: Score, track: Track, trackIdx: Int) {
        val partId = "P${trackIdx + 1}"
        sb.append("  <part id=\"").append(partId).append("\">\n")

        val measureCount = maxOf(score.masterBars.size, track.bars.size)
        var prevKey: Int? = null
        var prevTime: TimeSignature? = null
        var prevFree = false
        // (syllabic, text) per beat per lyric line; a syllable after a hyphen-ended one continues the word
        val lyricMaps = track.lyrics.map { line ->
            var inWord = false
            lyricSyllablesByBeat(track, line).mapValues { (_, syl) ->
                val begins = syl.endsWith("-")
                val syllabic = if (inWord) (if (begins) "middle" else "end") else (if (begins) "begin" else "single")
                inWord = begins
                syllabic to syl.removeSuffix("-")
            }
        }

        for (mbIdx in 0 until measureCount) {
            val mb = score.masterBars.getOrNull(mbIdx) ?: MasterBar(index = mbIdx)
            val bar = track.bars.getOrNull(mbIdx)?.takeIf { it.masterBarIndex == mbIdx }
                ?: track.bars.firstOrNull { it.masterBarIndex == mbIdx }

            sb.append("    <measure number=\"").append(mbIdx + 1).append("\"")
            if (mbIdx == 0 && mb.isAnacrusis) sb.append(" implicit=\"yes\"")
            sb.append(">\n")

            if (mb.isRepeatStart || mb.alternateEndingMask != 0) {
                writeLeftBarline(sb, mb)
            }

            val needAttr = mbIdx == 0 || mb.keySignature != prevKey || mb.timeSignature != prevTime ||
                mb.isFreeTime != prevFree
            if (needAttr) {
                writeMeasureAttributes(sb, mbIdx == 0, mb, track)
                prevKey = mb.keySignature
                prevTime = mb.timeSignature
                prevFree = mb.isFreeTime
            }

            if (trackIdx == 0 && mbIdx == 0) {
                val tempo = score.tempo.coerceIn(20, 400)
                sb.append("      <direction placement=\"above\">\n")
                sb.append("        <direction-type>\n")
                sb.append("          <metronome>\n")
                sb.append("            <beat-unit>quarter</beat-unit>\n")
                sb.append("            <per-minute>").append(tempo).append("</per-minute>\n")
                sb.append("          </metronome>\n")
                sb.append("        </direction-type>\n")
                sb.append("        <sound tempo=\"").append(tempo).append("\" />\n")
                sb.append("      </direction>\n")
            }

            val marker = mb.marker
            if (trackIdx == 0 && marker != null && marker.title.isNotBlank()) {
                sb.append("      <direction placement=\"above\">\n")
                sb.append("        <direction-type>\n")
                sb.append("          <rehearsal>").append(escapeXml(marker.title)).append("</rehearsal>\n")
                sb.append("        </direction-type>\n")
                sb.append("      </direction>\n")
            }

            if (trackIdx == 0) {
                for (d in mb.directions) writeBarDirection(sb, d)
            }

            val nonEmptyVoices = bar?.voices.orEmpty().mapIndexedNotNull { vIdx, voice ->
                if (vIdx > 0 && voice.beats.all { it.isEmpty }) null else (vIdx to voice)
            }

            if (nonEmptyVoices.isEmpty() || nonEmptyVoices.all { it.second.beats.isEmpty() }) {
                val barTicks = computeNominalBarTicks(mb.timeSignature)
                sb.append("      <note>\n")
                sb.append("        <rest measure=\"yes\" />\n")
                sb.append("        <duration>").append(barTicks).append("</duration>\n")
                sb.append("        <voice>1</voice>\n")
                if (track.grandStaff && !track.isPercussion) {
                    sb.append("        <staff>1</staff>\n")
                }
                sb.append("      </note>\n")
            } else {
                var prevVoiceTotalTicks = 0
                for ((emittedIdx, pair) in nonEmptyVoices.withIndex()) {
                    val (vIdx, voice) = pair
                    if (emittedIdx > 0 && prevVoiceTotalTicks > 0) {
                        sb.append("      <backup><duration>").append(prevVoiceTotalTicks).append("</duration></backup>\n")
                    }

                    val hasTrebleNote = voice.beats.any { b ->
                        b.notes.any { n ->
                            val stringPitch = track.strings.getOrNull(n.string - 1) ?: 60
                            !isBassStaffPitch((stringPitch + track.capo + n.fret).coerceIn(0, 127))
                        }
                    }
                    val hasBassNote = voice.beats.any { b ->
                        b.notes.any { n ->
                            val stringPitch = track.strings.getOrNull(n.string - 1) ?: 60
                            isBassStaffPitch((stringPitch + track.capo + n.fret).coerceIn(0, 127))
                        }
                    }
                    val voiceRestStaff = if (hasBassNote && !hasTrebleNote) 2 else 1

                    var voiceTicks = 0
                    for ((bIdx, beat) in voice.beats.withIndex()) {
                        val beatTicks = computeBeatTicks(beat)
                        if (beat.isEmpty) {
                            if (voice.beats.size == 1 && vIdx == 0) {
                                sb.append("      <note>\n")
                                sb.append("        <rest measure=\"yes\" />\n")
                                sb.append("        <duration>").append(computeNominalBarTicks(mb.timeSignature)).append("</duration>\n")
                                sb.append("        <voice>").append(vIdx + 1).append("</voice>\n")
                                if (track.grandStaff && !track.isPercussion) {
                                    sb.append("        <staff>").append(voiceRestStaff).append("</staff>\n")
                                }
                                sb.append("      </note>\n")
                                voiceTicks += computeNominalBarTicks(mb.timeSignature)
                            } else {
                                sb.append("      <forward><duration>").append(beatTicks).append("</duration></forward>\n")
                                voiceTicks += beatTicks
                            }
                            continue
                        }

                        if (!beat.chordName.isNullOrBlank()) {
                            writeHarmony(sb, beat.chordName)
                        }
                        if (!beat.text.isNullOrBlank()) {
                            sb.append("      <direction placement=\"above\">\n")
                            sb.append("        <direction-type>\n")
                            sb.append("          <words>").append(escapeXml(beat.text)).append("</words>\n")
                            sb.append("        </direction-type>\n")
                            sb.append("      </direction>\n")
                        }

                        if (beat.isRest || beat.notes.isEmpty()) {
                            writeRestNote(sb, beat, beatTicks, vIdx + 1, track.grandStaff && !track.isPercussion, voiceRestStaff)
                        } else {
                            if (!track.isPercussion) {
                                for (note in beat.notes) {
                                    val g = note.effects.graceNote ?: continue
                                    writeGraceNote(sb, track, note, g, vIdx + 1)
                                }
                            }
                            for ((nIdx, note) in beat.notes.withIndex()) {
                                val isTieStart = hasNextTiedNote(
                                    track = track,
                                    measureCount = measureCount,
                                    startMbIdx = mbIdx,
                                    voiceIndex = vIdx,
                                    startBeatIdx = bIdx,
                                    string = note.string,
                                )
                                writePitchedOrTabNote(
                                    sb = sb,
                                    track = track,
                                    beat = beat,
                                    note = note,
                                    noteIndex = nIdx,
                                    beatTicks = beatTicks,
                                    voiceNumber = vIdx + 1,
                                    isTieStart = isTieStart,
                                    lyrics = if (nIdx == 0 && vIdx == 0) lyricMaps.map { it[mbIdx to bIdx] } else emptyList(),
                                )
                            }
                        }
                        voiceTicks += beatTicks
                    }
                    prevVoiceTotalTicks = voiceTicks
                }
            }

            if (mb.repeatCount > 0 || mb.endBarline != BarlineStyle.NORMAL || mb.alternateEndingMask != 0) {
                writeRightBarline(sb, mb)
            }

            sb.append("    </measure>\n")
        }

        sb.append("  </part>\n")
    }

    private fun writeMeasureAttributes(
        sb: StringBuilder,
        isFirstMeasure: Boolean,
        mb: MasterBar,
        track: Track,
    ) {
        sb.append("      <attributes>\n")
        if (isFirstMeasure) {
            sb.append("        <divisions>").append(DIVISIONS).append("</divisions>\n")
        }
        sb.append("        <key><fifths>").append(mb.keySignature).append("</fifths></key>\n")
        sb.append("        <time>\n")
        if (mb.isFreeTime) {
            sb.append("          <senza-misura />\n")
        } else {
            sb.append("          <beats>").append(mb.timeSignature.numerator).append("</beats>\n")
            sb.append("          <beat-type>").append(mb.timeSignature.denominator).append("</beat-type>\n")
        }
        sb.append("        </time>\n")
        if (isFirstMeasure) {
            if (track.isPercussion) {
                sb.append("        <clef><sign>percussion</sign><line>2</line></clef>\n")
            } else if (track.grandStaff) {
                sb.append("        <staves>2</staves>\n")
                sb.append("        <clef number=\"1\"><sign>G</sign><line>2</line></clef>\n")
                sb.append("        <clef number=\"2\"><sign>F</sign><line>4</line></clef>\n")
            } else if (track.strings.isNotEmpty()) {
                sb.append("        <clef><sign>TAB</sign><line>5</line></clef>\n")
                sb.append("        <staff-details>\n")
                sb.append("          <staff-lines>").append(track.strings.size).append("</staff-lines>\n")
                for (line in 1..track.strings.size) {
                    val midi = track.strings[track.strings.size - line]
                    val (step, alter, octave) = midiToPitch(midi)
                    sb.append("          <staff-tuning line=\"").append(line).append("\">\n")
                    sb.append("            <tuning-step>").append(step).append("</tuning-step>\n")
                    if (alter != 0) {
                        sb.append("            <tuning-alter>").append(alter).append("</tuning-alter>\n")
                    }
                    sb.append("            <tuning-octave>").append(octave).append("</tuning-octave>\n")
                    sb.append("          </staff-tuning>\n")
                }
                if (track.capo > 0) {
                    sb.append("          <capo>").append(track.capo).append("</capo>\n")
                }
                sb.append("        </staff-details>\n")
            } else {
                sb.append("        <clef><sign>G</sign><line>2</line></clef>\n")
            }
        }
        sb.append("      </attributes>\n")
    }

    private fun writeLeftBarline(sb: StringBuilder, mb: MasterBar) {
        sb.append("      <barline location=\"left\">\n")
        if (mb.isRepeatStart) {
            sb.append("        <bar-style>heavy-light</bar-style>\n")
        }
        if (mb.alternateEndingMask != 0) {
            val altNums = endingNumbers(mb.alternateEndingMask)
            if (altNums.isNotEmpty()) {
                sb.append("        <ending number=\"").append(altNums.joinToString(", "))
                    .append("\" type=\"start\" />\n")
            }
        }
        if (mb.isRepeatStart) {
            sb.append("        <repeat direction=\"forward\" />\n")
        }
        sb.append("      </barline>\n")
    }

    private fun writeRightBarline(sb: StringBuilder, mb: MasterBar) {
        sb.append("      <barline location=\"right\">\n")
        when {
            mb.repeatCount > 0 -> sb.append("        <bar-style>light-heavy</bar-style>\n")
            mb.endBarline == BarlineStyle.DOUBLE -> sb.append("        <bar-style>light-light</bar-style>\n")
            mb.endBarline == BarlineStyle.FINAL -> sb.append("        <bar-style>light-heavy</bar-style>\n")
            mb.endBarline == BarlineStyle.DASHED -> sb.append("        <bar-style>dashed</bar-style>\n")
            mb.endBarline == BarlineStyle.INVISIBLE -> sb.append("        <bar-style>none</bar-style>\n")
        }
        if (mb.alternateEndingMask != 0) {
            val altNums = endingNumbers(mb.alternateEndingMask)
            if (altNums.isNotEmpty()) {
                val endType = if (mb.repeatCount > 0) "stop" else "discontinue"
                sb.append("        <ending number=\"").append(altNums.joinToString(", "))
                    .append("\" type=\"").append(endType).append("\" />\n")
            }
        }
        if (mb.repeatCount > 0) {
            sb.append("        <repeat direction=\"backward\" times=\"")
                .append(mb.repeatCount.coerceAtLeast(2)).append("\" />\n")
        }
        sb.append("      </barline>\n")
    }

    private fun writeHarmony(sb: StringBuilder, chordName: String) {
        val trimmed = chordName.trim()
        if (trimmed.isEmpty()) return
        val first = trimmed[0].uppercaseChar()
        if (first !in 'A'..'G') return
        var idx = 1
        var alter = 0
        if (idx < trimmed.length) {
            when (trimmed[idx]) {
                '#' -> {
                    alter = 1
                    idx++
                }
                'b' -> {
                    alter = -1
                    idx++
                }
            }
        }
        val suffix = trimmed.substring(idx)
        val kindTag = when {
            suffix.isEmpty() -> "major"
            suffix == "m" -> "minor"
            suffix == "7" -> "dominant"
            suffix == "maj7" -> "major-seventh"
            suffix == "m7" -> "minor-seventh"
            suffix == "5" -> "power"
            suffix.startsWith("dim") -> "diminished"
            suffix.startsWith("aug") -> "augmented"
            suffix.startsWith("sus4") -> "suspended-fourth"
            suffix.startsWith("sus2") -> "suspended-second"
            else -> "other"
        }
        sb.append("      <harmony>\n")
        sb.append("        <root>\n")
        sb.append("          <root-step>").append(first).append("</root-step>\n")
        if (alter != 0) {
            sb.append("          <root-alter>").append(alter).append("</root-alter>\n")
        }
        sb.append("        </root>\n")
        sb.append("        <kind text=\"").append(escapeXml(suffix)).append("\">").append(kindTag).append("</kind>\n")
        sb.append("      </harmony>\n")
    }

    private fun writeRestNote(
        sb: StringBuilder,
        beat: Beat,
        beatTicks: Int,
        voiceNumber: Int,
        grandStaff: Boolean = false,
        staffNumber: Int = 1,
    ) {
        sb.append("      <note>\n")
        sb.append("        <rest />\n")
        sb.append("        <duration>").append(beatTicks).append("</duration>\n")
        sb.append("        <voice>").append(voiceNumber).append("</voice>\n")
        sb.append("        <type>").append(mapDurationToXmlType(beat.duration)).append("</type>\n")
        repeat(beat.dotCount) { sb.append("        <dot />\n") }
        val tuplet = beat.tuplet
        if (tuplet != null) {
            sb.append("        <time-modification>\n")
            sb.append("          <actual-notes>").append(tuplet.enters).append("</actual-notes>\n")
            sb.append("          <normal-notes>").append(tuplet.times).append("</normal-notes>\n")
            sb.append("        </time-modification>\n")
        }
        if (grandStaff) {
            sb.append("        <staff>").append(staffNumber).append("</staff>\n")
        }
        sb.append("      </note>\n")
    }

    private fun writePitchedOrTabNote(
        sb: StringBuilder,
        track: Track,
        beat: Beat,
        note: Note,
        noteIndex: Int,
        beatTicks: Int,
        voiceNumber: Int,
        isTieStart: Boolean,
        lyrics: List<Pair<String, String>?>,
    ) {
        val isTieStop = note.isTied
        val fx = note.effects

        sb.append("      <note>\n")
        if (noteIndex > 0) {
            sb.append("        <chord />\n")
        }
        val midiPitch: Int? = if (track.isPercussion) {
            sb.append("        <unpitched>\n")
            sb.append("          <display-step>C</display-step>\n")
            sb.append("          <display-octave>5</display-octave>\n")
            sb.append("        </unpitched>\n")
            null
        } else {
            val midi = if (note.string in 1..track.strings.size) {
                (track.strings[note.string - 1] + track.capo + note.fret).coerceIn(0, 127)
            } else {
                (60 + note.fret).coerceIn(0, 127)
            }
            val (step, alter, octave) = midiToPitch(midi, note.forcedAccidental)
            sb.append("        <pitch>\n")
            sb.append("          <step>").append(step).append("</step>\n")
            if (alter != 0) {
                sb.append("          <alter>").append(alter).append("</alter>\n")
            }
            sb.append("          <octave>").append(octave).append("</octave>\n")
            sb.append("        </pitch>\n")
            midi
        }

        sb.append("        <duration>").append(beatTicks).append("</duration>\n")
        if (isTieStop) {
            sb.append("        <tie type=\"stop\" />\n")
        }
        if (isTieStart) {
            sb.append("        <tie type=\"start\" />\n")
        }
        sb.append("        <voice>").append(voiceNumber).append("</voice>\n")
        sb.append("        <type>").append(mapDurationToXmlType(beat.duration)).append("</type>\n")
        repeat(beat.dotCount) { sb.append("        <dot />\n") }
        accidentalText(note.forcedAccidental, track.isPercussion)?.let {
            sb.append("        <accidental>").append(it).append("</accidental>\n")
        }
        val tuplet = beat.tuplet
        if (tuplet != null) {
            sb.append("        <time-modification>\n")
            sb.append("          <actual-notes>").append(tuplet.enters).append("</actual-notes>\n")
            sb.append("          <normal-notes>").append(tuplet.times).append("</normal-notes>\n")
            sb.append("        </time-modification>\n")
        }
        if (note.isDead) {
            sb.append("        <notehead>x</notehead>\n")
        } else if (note.isGhost) {
            sb.append("        <notehead parenthesis=\"yes\">normal</notehead>\n")
        }
        if (track.grandStaff && midiPitch != null) {
            sb.append("        <staff>").append(if (isBassStaffPitch(midiPitch)) 2 else 1).append("</staff>\n")
        }

        val hasArticulations = fx.staccato || fx.accent || fx.heavyAccent
        val hasArpeggio = noteIndex == 0 && beat.effects.arpeggio
        val hasDynamic = note.dynamic != 95 || beat.dynamic != 95

        sb.append("        <notations>\n")
        if (isTieStop) {
            sb.append("          <tied type=\"stop\" />\n")
        }
        if (isTieStart) {
            sb.append("          <tied type=\"start\" />\n")
        }
        if (SlideType.LEGATO in fx.slideTypes) {
            sb.append("          <glissando type=\"start\" />\n")
        }
        if ((fx.slideTypes - SlideType.LEGATO).isNotEmpty()) {
            sb.append("          <slide type=\"start\" />\n")
        }
        if (hasArpeggio) {
            sb.append("          <arpeggiate />\n")
        }
        if (hasArticulations) {
            sb.append("          <articulations>\n")
            if (fx.staccato) sb.append("            <staccato />\n")
            if (fx.accent) sb.append("            <accent />\n")
            if (fx.heavyAccent) sb.append("            <strong-accent />\n")
            sb.append("          </articulations>\n")
        }
        if (fx.vibrato) {
            sb.append("          <ornaments><wavy-line type=\"start\" /></ornaments>\n")
        }
        sb.append("          <technical>\n")
        sb.append("            <string>").append(note.string).append("</string>\n")
        sb.append("            <fret>").append(note.fret).append("</fret>\n")
        fx.leftFinger?.let { sb.append("            <fingering>").append(it.symbol).append("</fingering>\n") }
        fx.rightFinger?.let { sb.append("            <pluck>").append(it.symbol).append("</pluck>\n") }
        if (fx.bendPoints.isNotEmpty()) {
            writeBend(sb, fx.bendPoints)
        }
        if (fx.hammerOnPullOff) {
            sb.append("            <hammer-on type=\"start\">H</hammer-on>\n")
        }
        if (fx.harmonic != null) {
            writeHarmonic(sb, fx.harmonic)
        }
        if (fx.palmMute) {
            sb.append("            <palm-mute />\n")
        }
        if (fx.letRing) {
            sb.append("            <let-ring />\n")
        }
        sb.append("          </technical>\n")
        if (hasDynamic) {
            val dynTag = mapDynamicTag(if (note.dynamic > 0) note.dynamic else beat.dynamic)
            sb.append("          <dynamics><").append(dynTag).append(" /></dynamics>\n")
        }
        sb.append("        </notations>\n")
        for ((i, syl) in lyrics.withIndex()) {
            val (syllabic, text) = syl ?: continue
            sb.append("        <lyric number=\"").append(i + 1).append("\">\n")
            sb.append("          <syllabic>").append(syllabic).append("</syllabic>\n")
            sb.append("          <text>").append(escapeXml(text)).append("</text>\n")
            sb.append("        </lyric>\n")
        }
        sb.append("      </note>\n")
    }

    /** Direction words are what the reader keys on; `<sound>` attributes follow the MusicXML spec. */
    private fun writeBarDirection(sb: StringBuilder, d: BarDirection) {
        val (type, sound) = when (d) {
            BarDirection.SEGNO -> "<segno />" to "segno=\"segno\""
            BarDirection.CODA -> "<coda />" to "coda=\"coda\""
            BarDirection.TO_CODA -> "<words>To Coda</words>" to "tocoda=\"coda\""
            BarDirection.DC -> "<words>D.C.</words>" to "dacapo=\"yes\""
            BarDirection.DC_AL_FINE -> "<words>D.C. al Fine</words>" to "dacapo=\"yes\""
            BarDirection.DS -> "<words>D.S.</words>" to "dalsegno=\"segno\""
            BarDirection.DS_AL_CODA -> "<words>D.S. al Coda</words>" to "dalsegno=\"segno\""
            BarDirection.DS_AL_FINE -> "<words>D.S. al Fine</words>" to "dalsegno=\"segno\""
            BarDirection.FINE -> "<words>Fine</words>" to "fine=\"yes\""
        }
        sb.append("      <direction placement=\"above\">\n")
        sb.append("        <direction-type>").append(type).append("</direction-type>\n")
        sb.append("        <sound ").append(sound).append(" />\n")
        sb.append("      </direction>\n")
    }

    private fun writeGraceNote(sb: StringBuilder, track: Track, note: Note, g: GraceNote, voiceNumber: Int) {
        val base = if (note.string in 1..track.strings.size) track.strings[note.string - 1] + track.capo else 60
        val midiPitch = (base + g.fret).coerceIn(0, 127)
        val (step, alter, octave) = midiToPitch(midiPitch)
        sb.append("      <note>\n")
        sb.append("        <grace").append(if (g.onBeat) "" else " slash=\"yes\"").append(" />\n")
        sb.append("        <pitch>\n")
        sb.append("          <step>").append(step).append("</step>\n")
        if (alter != 0) sb.append("          <alter>").append(alter).append("</alter>\n")
        sb.append("          <octave>").append(octave).append("</octave>\n")
        sb.append("        </pitch>\n")
        sb.append("        <voice>").append(voiceNumber).append("</voice>\n")
        sb.append("        <type>").append(mapDurationToXmlType(g.duration)).append("</type>\n")
        if (track.grandStaff && !track.isPercussion) {
            sb.append("        <staff>").append(if (isBassStaffPitch(midiPitch)) 2 else 1).append("</staff>\n")
        }
        sb.append("        <notations>\n")
        if (g.isSlide) sb.append("          <slide type=\"start\" />\n")
        sb.append("          <technical>\n")
        sb.append("            <string>").append(note.string).append("</string>\n")
        sb.append("            <fret>").append(g.fret).append("</fret>\n")
        if (g.isHopo) sb.append("            <hammer-on type=\"start\">H</hammer-on>\n")
        sb.append("          </technical>\n")
        sb.append("        </notations>\n")
        sb.append("      </note>\n")
    }

    private fun writeBend(sb: StringBuilder, points: List<BendPoint>) {
        if (points.isEmpty()) return
        val firstVal = points.first().value
        val lastVal = points.last().value
        val peakPoint = points.maxByOrNull { abs(it.value) } ?: points.first()
        if (peakPoint.value == 0) return

        val isPreBend = firstVal != 0 && abs(firstVal) >= abs(peakPoint.value)
        val isRelease = lastVal == 0 && abs(peakPoint.value) > 0

        sb.append("            <bend>\n")
        sb.append("              <bend-alter>").append(formatBendAlter(peakPoint.value)).append("</bend-alter>\n")
        if (isPreBend) {
            sb.append("              <pre-bend />\n")
        }
        if (isRelease) {
            sb.append("              <release />\n")
        }
        sb.append("            </bend>\n")
    }

    private fun writeHarmonic(sb: StringBuilder, harmonic: HarmonicType) {
        sb.append("            <harmonic>")
        when (harmonic) {
            HarmonicType.NATURAL -> sb.append("<natural />")
            HarmonicType.ARTIFICIAL -> sb.append("<artificial />")
            HarmonicType.TAPPED -> sb.append("<artificial /><tap />")
            HarmonicType.PINCH -> sb.append("<artificial /><pinch />")
            HarmonicType.SEMI -> sb.append("<artificial /><semi />")
        }
        sb.append("</harmonic>\n")
    }

    private fun hasNextTiedNote(
        track: Track,
        measureCount: Int,
        startMbIdx: Int,
        voiceIndex: Int,
        startBeatIdx: Int,
        string: Int,
    ): Boolean {
        for (mbIdx in startMbIdx until measureCount) {
            val bar = track.bars.getOrNull(mbIdx)?.takeIf { it.masterBarIndex == mbIdx }
                ?: track.bars.firstOrNull { it.masterBarIndex == mbIdx }
                ?: continue
            val voice = bar.voices.getOrNull(voiceIndex) ?: continue
            val firstBeat = if (mbIdx == startMbIdx) startBeatIdx + 1 else 0
            for (bIdx in firstBeat until voice.beats.size) {
                val beat = voice.beats[bIdx]
                if (beat.isEmpty) continue
                if (beat.isRest) return false
                val matching = beat.notes.firstOrNull { it.string == string }
                if (matching != null) return matching.isTied
            }
        }
        return false
    }

    private fun resolveScoreMidiChannel(score: Score, track: Track, trackIdx: Int): MidiChannel? {
        return if (score.midiChannels.size == 64) {
            val portIdx = ((track.port - 1).coerceAtLeast(0)) * 16 + (track.channel - 1)
            score.midiChannels.getOrNull(portIdx) ?: score.midiChannels.getOrNull(track.channel - 1)
        } else {
            score.midiChannels.getOrNull(trackIdx) ?: score.midiChannels.getOrNull(track.channel - 1)
        }
    }

    private fun endingNumbers(mask: Int): List<Int> =
        (1..30).filter { (mask and (1 shl (it - 1))) != 0 }

    private fun computeNominalBarTicks(timeSig: TimeSignature): Int {
        val num = timeSig.numerator.coerceAtLeast(1)
        val den = timeSig.denominator.coerceAtLeast(1)
        return ((DIVISIONS * 4 * num) / den).coerceAtLeast(1)
    }

    private fun computeBeatTicks(beat: Beat): Int {
        var ticks = (DIVISIONS * 4) / beat.duration.denominator.coerceAtLeast(1)
        ticks = when (beat.dotCount) {
            2 -> ticks * 7 / 4
            1 -> ticks * 3 / 2
            else -> ticks
        }
        val tuplet = beat.tuplet
        if (tuplet != null && tuplet.enters > 0 && tuplet.times > 0) {
            ticks = (ticks * tuplet.times) / tuplet.enters
        }
        return ticks.coerceAtLeast(1)
    }

    private fun mapDurationToXmlType(duration: Duration): String = when (duration) {
        Duration.WHOLE -> "whole"
        Duration.HALF -> "half"
        Duration.QUARTER -> "quarter"
        Duration.EIGHTH -> "eighth"
        Duration.SIXTEENTH -> "16th"
        Duration.THIRTY_SECOND -> "32nd"
        Duration.SIXTY_FOURTH -> "64th"
    }

    private fun mapDynamicTag(dynamic: Int): String = when {
        dynamic <= 23 -> "ppp"
        dynamic <= 39 -> "pp"
        dynamic <= 55 -> "p"
        dynamic <= 71 -> "mp"
        dynamic <= 87 -> "mf"
        dynamic <= 103 -> "f"
        dynamic <= 119 -> "ff"
        else -> "fff"
    }

    private fun accidentalText(forced: ForcedAccidental, isPercussion: Boolean): String? =
        if (isPercussion) null else when (forced) {
            ForcedAccidental.SHARP -> "sharp"
            ForcedAccidental.FLAT -> "flat"
            ForcedAccidental.NATURAL -> "natural"
            ForcedAccidental.NONE -> null
        }

    private fun midiToPitch(midi: Int, forced: ForcedAccidental): Triple<String, Int, Int> {
        val clamped = midi.coerceIn(0, 127)
        val octave = (clamped / 12) - 1
        val pc = clamped % 12
        val flatSteps = mapOf(1 to "D", 3 to "E", 6 to "G", 8 to "A", 10 to "B")
        return when {
            forced == ForcedAccidental.SHARP && pc == 0 -> Triple("B", 1, octave - 1)
            forced == ForcedAccidental.SHARP && pc == 5 -> Triple("E", 1, octave)
            forced == ForcedAccidental.FLAT && pc == 4 -> Triple("F", -1, octave)
            forced == ForcedAccidental.FLAT && pc == 11 -> Triple("C", -1, octave + 1)
            forced == ForcedAccidental.FLAT && pc in flatSteps -> Triple(flatSteps.getValue(pc), -1, octave)
            else -> midiToPitch(midi)
        }
    }

    private fun midiToPitch(midi: Int): Triple<String, Int, Int> {
        val clamped = midi.coerceIn(0, 127)
        val octave = (clamped / 12) - 1
        return when (clamped % 12) {
            0 -> Triple("C", 0, octave)
            1 -> Triple("C", 1, octave)
            2 -> Triple("D", 0, octave)
            3 -> Triple("D", 1, octave)
            4 -> Triple("E", 0, octave)
            5 -> Triple("F", 0, octave)
            6 -> Triple("F", 1, octave)
            7 -> Triple("G", 0, octave)
            8 -> Triple("G", 1, octave)
            9 -> Triple("A", 0, octave)
            10 -> Triple("A", 1, octave)
            else -> Triple("B", 0, octave)
        }
    }

    private fun formatBendAlter(value: Int): String {
        val hundredths = (value * 100.0 / 50.0).roundToInt()
        if (hundredths % 100 == 0) return (hundredths / 100).toString()
        val sign = if (hundredths < 0) "-" else ""
        val absVal = abs(hundredths)
        val whole = absVal / 100
        val frac = absVal % 100
        return if (frac % 10 == 0) {
            "$sign$whole.${frac / 10}"
        } else {
            "$sign$whole.${frac.toString().padStart(2, '0')}"
        }
    }

    private fun escapeXml(s: String): String = buildString(s.length) {
        for (c in s) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(c)
            }
        }
    }

    companion object {
        private const val DIVISIONS = 960
    }
}
