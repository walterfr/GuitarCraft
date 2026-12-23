package com.guitarcraft.io.gpif

import com.guitarcraft.layout.ScoreLayoutEngine
import com.guitarcraft.layout.isBassStaffPitch
import com.guitarcraft.model.*
import com.guitarcraft.theory.MusicTheory

/**
 * Clean-room GPIF XML writer producing UTF-8 `<GPIF>` documents compatible with [GpifReader]. Tracks have the older
 * (version 6) form, which Guitar Pro 8 opens; it crashed on drum tracks in the newer one.
 */
class GpifWriter {
    private data class RhythmKey(
        val duration: Duration,
        val dots: Int,
        val tuplet: Tuplet?,
    )

    /** Where a note is in its track. */
    private data class NoteAt(val masterBar: Int, val voice: Int, val beat: Int, val note: Int)

    /** Notes that a later note on the same string is tied to, and notes a hammer-on or pull-off arrives at. */
    private class NoteLinks {
        val tieOrigins = HashSet<NoteAt>()
        val hopoDestinations = HashSet<NoteAt>()
    }

    private companion object {
        /** Files of Guitar Pro have this many lyrics lines in every track and beat with lyrics, empty ones too. */
        const val LYRIC_LINES = 5
    }

    fun write(score: Score): ByteArray {
        val sb = StringBuilder(8192)
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        sb.append("<GPIF>\n")
        sb.append("  <GPRevision>10700</GPRevision>\n")

        writeScoreInfo(sb, score)
        writeMasterTrack(sb, score)
        val trackChordIds = writeTracks(sb, score)

        val barsSb = StringBuilder()
        val voicesSb = StringBuilder()
        val beatsSb = StringBuilder()
        val notesSb = StringBuilder()
        val rhythms = LinkedHashMap<RhythmKey, Int>()

        val trackLinks = score.tracks.map { linkNotes(score, it) }
        val trackSyllables = score.tracks.map { track -> track.lyrics.map { lyricSyllablesByBeat(track, it) } }
        var nextBarId = 0
        var nextVoiceId = 0
        var nextBeatId = 0
        var nextNoteId = 0

        sb.append("  <MasterBars>\n")
        for ((mbIdx, mb) in score.masterBars.withIndex()) {
            val barIdsForMb = ArrayList<Int>(score.tracks.size)
            for ((tIdx, track) in score.tracks.withIndex()) {
                val voices = barAt(track, mbIdx)?.voices.orEmpty().take(4)
                val chordIds = trackChordIds[tIdx]
                // A grand staff has a bar for each staff, one after the other. A voice with notes on both is in both, the first
                // time with its texts, lyrics and automations. A note is written once.
                val firstVoiceIds = HashMap<Int, Int>()
                val beatNoteIds = HashMap<Pair<Int, Int>, List<Int>>()
                for (bass in if (isGrandStaff(track)) listOf(false, true) else listOf(null)) {
                    val barId = nextBarId++
                    barIdsForMb.add(barId)
                    val voiceIds = ArrayList<Int>(4)
                    for (voiceIdx in voicesOnStaff(track, voices, bass)) {
                        val voiceId = nextVoiceId++
                        voiceIds.add(voiceId)
                        val isFirst = voiceIdx !in firstVoiceIds
                        if (isFirst) firstVoiceIds[voiceIdx] = voiceId
                        val beats = voices[voiceIdx].beats
                        val beatIds = ArrayList<Int>(beats.size)
                        for ((beatIdx, beat) in beats.withIndex()) {
                            val here = if (beat.isRest) emptyList() else beat.notes.indices.filter { isOnStaff(track, beat.notes[it], bass) }
                            val graced = here.map { beat.notes[it] }.filter { it.effects.graceNote != null }
                            val grace = graced.firstOrNull()?.effects?.graceNote
                            if (grace != null) {
                                val graceBeatId = nextBeatId++
                                beatIds.add(graceBeatId)
                                val rhythmId = rhythms.getOrPut(RhythmKey(grace.duration, 0, null)) { rhythms.size }
                                val noteIds = graced.map { note ->
                                    nextNoteId++.also { appendGraceNote(notesSb, it, note, track) }
                                }
                                beatsSb.append("    <Beat id=\"").append(graceBeatId).append("\">\n      <GraceNotes>")
                                    .append(if (grace.onBeat) "OnBeat" else "BeforeBeat").append("</GraceNotes>\n      <Dynamic>")
                                    .append(dynamicName(beat.dynamic).uppercase()).append("</Dynamic>\n      <Rhythm ref=\"")
                                    .append(rhythmId).append("\" />\n      <Notes>").append(noteIds.joinToString(" "))
                                    .append("</Notes>\n    </Beat>\n")
                            }
                            val beatId = nextBeatId++
                            beatIds.add(beatId)
                            val rhythmId = rhythms.getOrPut(
                                RhythmKey(beat.duration, beat.dotCount, beat.tuplet),
                            ) { rhythms.size }

                            val allNoteIds = beatNoteIds.getOrPut(voiceIdx to beatIdx) {
                                if (beat.isRest) return@getOrPut emptyList()
                                beat.notes.mapIndexed { noteIdx, note ->
                                    nextNoteId++.also { appendNote(notesSb, it, note, track, NoteAt(mbIdx, voiceIdx, beatIdx, noteIdx), trackLinks[tIdx]) }
                                }
                            }
                            val noteIds = here.map { allNoteIds[it] }
                            if (isFirst) {
                                val syllables = if (voiceIdx == 0) trackSyllables[tIdx].map { it[mbIdx to beatIdx] } else emptyList()
                                appendBeat(beatsSb, beatId, beat, rhythmId, noteIds, chordIds, syllables, allNoteIds)
                            } else {
                                val effects = if (here.isEmpty()) BeatEffects() else beat.effects
                                val notesOnly = beat.copy(text = null, chordName = null, automation = null, effects = effects)
                                appendBeat(beatsSb, beatId, notesOnly, rhythmId, noteIds, chordIds, emptyList(), noteIds)
                            }
                        }
                        voicesSb.append("    <Voice id=\"").append(voiceId).append("\"><Beats>")
                            .append(beatIds.joinToString(" ")).append("</Beats></Voice>\n")
                    }
                    while (voiceIds.size < 4) {
                        voiceIds.add(-1)
                    }
                    val clef = when (bass) {
                        null -> clefOf(track)
                        true -> "F4"
                        false -> "G2"
                    }
                    barsSb.append("    <Bar id=\"").append(barId).append("\"><Clef>").append(clef).append("</Clef><Voices>")
                        .append(voiceIds.joinToString(" ")).append("</Voices>")
                    if (bass == true && voices.isNotEmpty()) {
                        // GuitarCraft-specific: the voices of the model, which our reader takes in place of those of the two bars.
                        barsSb.append("<GcVoices>").append(voices.indices.joinToString(" ") { firstVoiceIds.getValue(it).toString() }).append("</GcVoices>")
                    }
                    barsSb.append("</Bar>\n")
                }
            }

            appendMasterBar(sb, mb, barIdsForMb)
        }
        sb.append("  </MasterBars>\n")

        sb.append("  <Bars>\n").append(barsSb).append("  </Bars>\n")
        sb.append("  <Voices>\n").append(voicesSb).append("  </Voices>\n")
        sb.append("  <Beats>\n").append(beatsSb).append("  </Beats>\n")
        sb.append("  <Notes>\n").append(notesSb).append("  </Notes>\n")
        writeRhythms(sb, rhythms)
        sb.append("</GPIF>\n")

        return sb.toString().encodeToByteArray()
    }

    private fun barAt(track: Track, masterBar: Int): Bar? =
        track.bars.getOrNull(masterBar)?.takeIf { it.masterBarIndex == masterBar }
            ?: track.bars.firstOrNull { it.masterBarIndex == masterBar }

    private fun isGrandStaff(track: Track) = track.grandStaff && !track.isPercussion

    /** [bass] tells the staff of a grand staff; without one every note is on the staff. */
    private fun isOnStaff(track: Track, note: Note, bass: Boolean?) =
        bass == null || isBassStaffPitch(ScoreLayoutEngine.computeMidiPitch(track, note)) == bass

    /** The voices with notes there. Those without any notes are on the treble staff; a staff with no voice gets the first, as rests. */
    private fun voicesOnStaff(track: Track, voices: List<Voice>, bass: Boolean?): List<Int> {
        if (bass == null) return voices.indices.toList()
        fun plays(voice: Voice, low: Boolean) = voice.beats.any { b -> !b.isRest && b.notes.any { isOnStaff(track, it, low) } }
        val here = voices.indices.filter { plays(voices[it], bass) || (!bass && !plays(voices[it], true)) }
        return here.ifEmpty { voices.indices.take(1) }
    }

    private fun clefOf(track: Track): String = when {
        track.isPercussion -> "Neutral"
        track.useBassClef -> "F4"
        else -> "G2"
    }

    private fun linkNotes(score: Score, track: Track): NoteLinks {
        val links = NoteLinks()
        for (voiceIdx in 0 until 4) {
            val lastOnString = HashMap<Int, Pair<NoteAt, Note>>()
            for (mbIdx in score.masterBars.indices) {
                val beats = barAt(track, mbIdx)?.voices?.getOrNull(voiceIdx)?.beats.orEmpty()
                for ((beatIdx, beat) in beats.withIndex()) {
                    if (beat.isRest) continue
                    for ((noteIdx, note) in beat.notes.withIndex()) {
                        val at = NoteAt(mbIdx, voiceIdx, beatIdx, noteIdx)
                        val (previousAt, previous) = lastOnString.put(note.string, at to note) ?: continue
                        if (note.isTied) links.tieOrigins.add(previousAt)
                        if (previous.effects.hammerOnPullOff) links.hopoDestinations.add(at)
                    }
                }
            }
        }
        return links
    }

    private fun writeScoreInfo(sb: StringBuilder, score: Score) {
        sb.append("  <Score>\n")
        appendTag(sb, "    ", "Title", score.title)
        appendTag(sb, "    ", "SubTitle", score.subtitle)
        appendTag(sb, "    ", "Artist", score.artist)
        appendTag(sb, "    ", "Album", score.album)
        appendTag(sb, "    ", "Words", score.words)
        appendTag(sb, "    ", "Music", score.music)
        appendTag(sb, "    ", "Copyright", score.copyright)
        appendTag(sb, "    ", "Tabber", score.tabAuthor)
        appendTag(sb, "    ", "Instructions", score.instructions)
        appendTag(sb, "    ", "Notices", score.notices.joinToString("\n"))
        sb.append("  </Score>\n")
    }

    private fun writeMasterTrack(sb: StringBuilder, score: Score) {
        sb.append("  <MasterTrack>\n")
        sb.append("    <Tracks>").append(score.tracks.indices.joinToString(" ")).append("</Tracks>\n")
        if (score.masterBars.firstOrNull()?.isAnacrusis == true) sb.append("    <Anacrusis />\n")
        sb.append("    <Automations>\n")
        sb.append("      <Automation>\n")
        sb.append("        <Type>Tempo</Type>\n")
        sb.append("        <Linear>false</Linear>\n")
        sb.append("        <Bar>0</Bar>\n")
        sb.append("        <Position>0</Position>\n")
        sb.append("        <Visible>true</Visible>\n")
        sb.append("        <Value>").append(score.tempo).append(" 2</Value>\n")
        sb.append("      </Automation>\n")

        val autoMap = LinkedHashMap<Pair<Int, Int>, BeatAutomation>()
        for (mbIdx in score.masterBars.indices) {
            for (track in score.tracks) {
                val bar = barAt(track, mbIdx) ?: continue
                for (voice in bar.voices.take(4)) {
                    for ((beatIdx, beat) in voice.beats.withIndex()) {
                        val auto = beat.automation ?: continue
                        val key = mbIdx to beatIdx
                        val existing = autoMap[key]
                        autoMap[key] = if (existing == null) {
                            auto
                        } else {
                            BeatAutomation(
                                tempoBpm = existing.tempoBpm ?: auto.tempoBpm,
                                volume = existing.volume ?: auto.volume,
                                balance = existing.balance ?: auto.balance,
                            )
                        }
                    }
                }
            }
        }
        for ((key, auto) in autoMap) {
            val (barIdx, beatIdx) = key
            if (auto.tempoBpm != null && !(barIdx == 0 && beatIdx == 0 && auto.tempoBpm == score.tempo)) {
                appendAutomation(sb, "Tempo", barIdx, beatIdx, "${auto.tempoBpm} 2")
            }
            if (auto.volume != null) {
                appendAutomation(sb, "Volume", barIdx, beatIdx, auto.volume.toString())
            }
            if (auto.balance != null) {
                appendAutomation(sb, "Pan", barIdx, beatIdx, auto.balance.toString())
            }
        }

        sb.append("    </Automations>\n")
        sb.append("  </MasterTrack>\n")
    }

    private fun appendAutomation(
        sb: StringBuilder,
        type: String,
        barIdx: Int,
        beatIdx: Int,
        value: String,
    ) {
        sb.append("      <Automation>\n")
        sb.append("        <Type>").append(type).append("</Type>\n")
        sb.append("        <Linear>false</Linear>\n")
        sb.append("        <Bar>").append(barIdx).append("</Bar>\n")
        sb.append("        <Position>").append(beatIdx).append("</Position>\n")
        sb.append("        <Visible>true</Visible>\n")
        sb.append("        <Value>").append(value).append("</Value>\n")
        sb.append("      </Automation>\n")
    }

    private fun writeTracks(sb: StringBuilder, score: Score): List<Map<String, Int>> {
        val trackChordIds = ArrayList<Map<String, Int>>(score.tracks.size)
        sb.append("  <Tracks>\n")
        for ((idx, track) in score.tracks.withIndex()) {
            val chords = LinkedHashMap<String, Beat>()
            for (bar in track.bars) {
                for (voice in bar.voices) {
                    for (beat in voice.beats) {
                        val chord = beat.chordName
                        if (!chord.isNullOrBlank() && chord !in chords) chords[chord] = beat
                    }
                }
            }
            trackChordIds.add(chords.keys.withIndex().associate { (id, name) -> name to id })

            val r = (track.colorRgb shr 16) and 0xFF
            val g = (track.colorRgb shr 8) and 0xFF
            val b = track.colorRgb and 0xFF
            val program = score.midiChannelOf(track, idx)?.instrument ?: 25
            val grandStaff = isGrandStaff(track)
            val instrument = when {
                track.isPercussion -> "drmkt"
                grandStaff -> "a-piano-gs"
                track.strings.size == 4 && track.useBassClef -> "e-bass4"
                program in 24..25 -> "s-gtr6"
                else -> "e-gtr6"
            }
            // Guitars and basses are written an octave above what they sound.
            val transposition = if (track.isPercussion || track.grandStaff) 0 else -12

            sb.append("    <Track id=\"").append(idx).append("\">\n")
            appendTag(sb, "      ", "Name", track.name)
            sb.append("      <Color>").append(r).append(' ').append(g).append(' ').append(b).append("</Color>\n")
            sb.append("      <Instrument ref=\"").append(instrument).append("\"/>\n")
            sb.append("      <PartSounding><NominalKey>").append(if (track.isPercussion) "Neutral" else "C")
                .append("</NominalKey><TranspositionPitch>").append(transposition)
                .append("</TranspositionPitch></PartSounding>\n")
            // Channels count from 0 here, from 1 in the model.
            sb.append("      <GeneralMidi table=\"").append(if (track.isPercussion) "Percussion" else "Instrument").append("\"><Program>").append(program)
                .append("</Program><Port>0</Port><PrimaryChannel>").append((track.channel - 1).coerceIn(0, 15))
                .append("</PrimaryChannel><SecondaryChannel>").append((track.effectChannel - 1).coerceIn(0, 15))
                .append("</SecondaryChannel></GeneralMidi>\n")
            // "Dispatched": the beats have the syllables too (appendBeat).
            if (track.lyrics.isNotEmpty()) {
                sb.append("      <Lyrics dispatched=\"true\">\n")
                for (line in track.lyrics + List((LYRIC_LINES - track.lyrics.size).coerceAtLeast(0)) { LyricLine(0, "") }) {
                    sb.append("        <Line>\n")
                    appendTag(sb, "          ", "Text", line.text)
                    sb.append("          <Offset>").append(line.startBar).append("</Offset>\n")
                    sb.append("        </Line>\n")
                }
                sb.append("      </Lyrics>\n")
            }
            // Guitar Pro 8 crashes on a drum track with a tuning, and shows a grand staff without one: the strings go to
            // GcTuning, and the rest only if it says something.
            val noTuning = track.isPercussion || grandStaff
            val tuning = track.strings.reversed().joinToString(" ")
            val hasProperties = !noTuning || track.capo != 0 || track.fretCount != 24 || chords.isNotEmpty()
            if (hasProperties) sb.append("      <Properties>\n")
            if (!noTuning) {
                sb.append("        <Property name=\"Tuning\"><Pitches>").append(tuning).append("</Pitches></Property>\n")
            }
            if (!noTuning || track.capo != 0) {
                sb.append("        <Property name=\"CapoFret\"><Fret>").append(track.capo)
                    .append("</Fret></Property>\n")
            }
            if (!noTuning || track.fretCount != 24) {
                sb.append("        <Property name=\"FretCount\"><Number>").append(track.fretCount)
                    .append("</Number></Property>\n")
            }
            if (chords.isNotEmpty()) {
                // Guitar Pro 8 shows the chords of a beat from the DiagramCollection, and only their names where a diagram is empty.
                sb.append("        <Property name=\"").append(if (track.isPercussion) "ChordCollection" else "DiagramCollection").append("\"><Items>\n")
                for ((chordId, chord) in chords.entries.withIndex()) {
                    val (chordName, beat) = chord
                    sb.append("          <Item id=\"").append(chordId).append("\" name=\"").append(escapeXml(chordName))
                    if (track.isPercussion) {
                        sb.append("\" />\n")
                    } else {
                        sb.append("\">")
                        appendDiagram(sb, track, chordFrets(track, chordName, beat))
                        sb.append("</Item>\n")
                    }
                }
                sb.append("        </Items></Property>\n")
            }
            if (hasProperties) sb.append("      </Properties>\n")
            if (!track.fx.isBypass) {
                val fx = track.fx
                // GuitarCraft-specific; other GPIF consumers are expected to ignore unknown elements.
                sb.append("      <GcTrackFx low=\"").append(fx.lowDb).append("\" mid=\"").append(fx.midDb)
                    .append("\" high=\"").append(fx.highDb).append("\" drive=\"").append(fx.drive)
                    .append("\" reverb=\"").append(fx.reverb).append("\"/>\n")
            }
            if (noTuning && tuning.isNotEmpty()) sb.append("      <GcTuning>").append(tuning).append("</GcTuning>\n")
            if (track.grandStaff) sb.append("      <GcGrandStaff/>\n") // GuitarCraft-specific, ignored by other consumers
            sb.append("    </Track>\n")
        }
        sb.append("  </Tracks>\n")
        return trackChordIds
    }

    /** String (from 0, the lowest) and fret of the shape our score shows for the chord, else of the notes played with it. */
    private fun chordFrets(track: Track, name: String, beat: Beat): List<Pair<Int, Int>> {
        if (isGrandStaff(track)) return emptyList()
        val count = track.strings.size
        val shape = if (count == 6) MusicTheory.findChordDiagram(name) else null
        if (shape != null) return shape.frets.withIndex().filter { it.value >= 0 }.map { it.index to it.value }
        val played = beat.notes.filter { !beat.isRest && !it.isDead && it.string in 1..count && it.fret >= 0 }
        return if (played.size < 2) emptyList() else played.map { count - it.string to it.fret }.sortedBy { it.first }
    }

    private fun appendDiagram(sb: StringBuilder, track: Track, frets: List<Pair<Int, Int>>) {
        val pressed = frets.map { it.second }.filter { it > 0 }
        val last = pressed.maxOrNull() ?: 0
        // Frets count from baseFret: 8 puts the number 9 at the first row.
        val base = if (last > 5) pressed.min() - 1 else 0
        sb.append("<Diagram stringCount=\"").append(if (isGrandStaff(track)) 6 else track.strings.size).append("\" fretCount=\"").append(maxOf(5, last - base))
            .append("\" baseFret=\"").append(base).append("\">")
        for ((string, fret) in frets) {
            sb.append("<Fret string=\"").append(string).append("\" fret=\"").append(if (fret > 0) fret - base else 0).append("\" />")
        }
        sb.append("</Diagram>")
    }

    private fun appendMasterBar(sb: StringBuilder, mb: MasterBar, barIds: List<Int>) {
        sb.append("    <MasterBar>\n")
        sb.append("      <Time>").append(mb.timeSignature.numerator).append('/')
            .append(mb.timeSignature.denominator).append("</Time>\n")
        sb.append("      <Key><AccidentalCount>").append(mb.keySignature)
            .append("</AccidentalCount><Mode>Major</Mode></Key>\n")
        if (mb.isRepeatStart || mb.repeatCount > 0) {
            sb.append("      <Repeat start=\"").append(mb.isRepeatStart)
                .append("\" end=\"").append(mb.repeatCount > 0)
                .append("\" count=\"").append(mb.repeatCount).append("\" />\n")
        }
        if (mb.alternateEndingMask != 0) {
            val altNums = (1..30).filter { (mb.alternateEndingMask and (1 shl (it - 1))) != 0 }
            if (altNums.isNotEmpty()) {
                sb.append("      <AlternateEndings>").append(altNums.joinToString(" "))
                    .append("</AlternateEndings>\n")
            }
        }
        if (mb.isFreeTime) sb.append("      <FreeTime />\n")
        val style = mb.endBarline
        if (style == BarlineStyle.DOUBLE) {
            sb.append("      <DoubleBar />\n")
        } else if (style != BarlineStyle.NORMAL) {
            // GuitarCraft extension; GP ignores unknown MasterBar children
            sb.append("      <GcBarline>").append(style.name).append("</GcBarline>\n")
        }
        if (mb.widthScale != 1f) {
            sb.append("      <GcBarWidth>").append(mb.widthScale).append("</GcBarWidth>\n")
        }
        if (mb.marker != null && mb.marker.title.isNotEmpty()) {
            sb.append("      <Section><Text>").append(cdata(mb.marker.title))
                .append("</Text></Section>\n")
        }
        when (mb.tripletFeel) {
            TripletFeel.EIGHTH -> sb.append("      <TripletFeel>Triplet8th</TripletFeel>\n")
            TripletFeel.SIXTEENTH -> sb.append("      <TripletFeel>Triplet16th</TripletFeel>\n")
            TripletFeel.NONE -> Unit
        }
        if (mb.directions.isNotEmpty()) {
            sb.append("      <Directions>\n")
            for (dir in mb.directions) {
                when (dir) {
                    BarDirection.SEGNO -> sb.append("        <Target>Segno</Target>\n")
                    BarDirection.CODA -> sb.append("        <Target>Coda</Target>\n")
                    BarDirection.FINE -> sb.append("        <Target>Fine</Target>\n")
                    BarDirection.TO_CODA -> sb.append("        <Jump>DaCoda</Jump>\n")
                    BarDirection.DC -> sb.append("        <Jump>DaCapo</Jump>\n")
                    BarDirection.DC_AL_FINE -> sb.append("        <Jump>DaCapoAlFine</Jump>\n")
                    BarDirection.DC_AL_CODA -> sb.append("        <Jump>DaCapoAlCoda</Jump>\n")
                    BarDirection.DS -> sb.append("        <Jump>DaSegno</Jump>\n")
                    BarDirection.DS_AL_CODA -> sb.append("        <Jump>DaSegnoAlCoda</Jump>\n")
                    BarDirection.DS_AL_FINE -> sb.append("        <Jump>DaSegnoAlFine</Jump>\n")
                }
            }
            sb.append("      </Directions>\n")
        }
        sb.append("      <Bars>").append(barIds.joinToString(" ")).append("</Bars>\n")
        sb.append("    </MasterBar>\n")
    }

    private fun appendBeat(
        sb: StringBuilder,
        beatId: Int,
        beat: Beat,
        rhythmId: Int,
        noteIds: List<Int>,
        chordIds: Map<String, Int>,
        syllables: List<String?>,
        allNoteIds: List<Int>,
    ) {
        sb.append("    <Beat id=\"").append(beatId).append("\">\n")
        sb.append("      <Dynamic>").append(dynamicName(beat.dynamic).uppercase()).append("</Dynamic>\n")
        if (!beat.text.isNullOrBlank()) {
            appendTag(sb, "      ", "FreeText", beat.text)
        }
        val chordName = beat.chordName
        if (!chordName.isNullOrBlank()) {
            val chordRef = chordIds[chordName]?.toString() ?: escapeXml(chordName)
            // Guitar Pro 8 takes the chord only from a CDATA section.
            sb.append("      <Chord><![CDATA[").append(chordRef).append("]]></Chord>\n")
        }
        if (beat.effects.fadeIn) {
            sb.append("      <Fadding>FadeIn</Fadding>\n")
        }
        if (beat.effects.vibrato) {
            sb.append("      <Vibrato>Slight</Vibrato>\n")
        }
        val tremoloBarPts = beat.effects.tremoloBar
        if (tremoloBarPts.isNotEmpty()) {
            val origin = tremoloBarPts.first()
            val dest = tremoloBarPts.last()
            val mid1 = if (tremoloBarPts.size >= 3) tremoloBarPts[1] else BendPoint((origin.position + dest.position) / 2, dest.value)
            val mid2 = if (tremoloBarPts.size >= 4) tremoloBarPts[2] else mid1
            sb.append("      <Whammy originValue=\"").append(origin.value).append(".0\"")
                .append(" middleValue=\"").append(mid1.value).append(".0\"")
                .append(" destinationValue=\"").append(dest.value).append(".0\"")
                .append(" originOffset=\"").append(origin.position).append(".0\"")
                .append(" middleOffset1=\"").append(mid1.position).append(".0\"")
                .append(" middleOffset2=\"").append(mid2.position).append(".0\"")
                .append(" destinationOffset=\"").append(dest.position).append(".0\"")
                .append(" />\n")
        }

        val fx = beat.effects
        val auto = beat.automation
        val hasProps = fx.brushDirection != BrushDirection.NONE ||
            fx.arpeggio ||
            fx.pickStroke != PickStroke.NONE ||
            fx.hasRasgueado ||
            fx.slap ||
            fx.pop ||
            fx.tapping ||
            fx.tremoloBar.isNotEmpty() ||
            auto != null
        if (hasProps) {
            sb.append("      <Properties>\n")
            when (fx.brushDirection) {
                BrushDirection.DOWN -> sb.append("        <Property name=\"Brush\"><Direction>Down</Direction></Property>\n")
                BrushDirection.UP -> sb.append("        <Property name=\"Brush\"><Direction>Up</Direction></Property>\n")
                BrushDirection.NONE -> Unit
            }
            if (fx.arpeggio) {
                sb.append("        <Property name=\"Arpeggio\" />\n")
            }
            when (fx.pickStroke) {
                PickStroke.DOWN -> sb.append("        <Property name=\"PickStroke\"><Direction>Down</Direction></Property>\n")
                PickStroke.UP -> sb.append("        <Property name=\"PickStroke\"><Direction>Up</Direction></Property>\n")
                PickStroke.NONE -> Unit
            }
            if (fx.hasRasgueado) {
                sb.append("        <Property name=\"Rasgueado\" />\n")
            }
            if (fx.slap) {
                sb.append("        <Property name=\"Slapped\" />\n")
            }
            if (fx.pop) {
                sb.append("        <Property name=\"Popped\" />\n")
            }
            if (fx.tapping) {
                sb.append("        <Property name=\"Tapped\"><Enable /></Property>\n")
            }
            if (fx.tremoloBar.isNotEmpty()) {
                appendPoints(sb, "WhammyBarPoints", fx.tremoloBar)
            }
            if (auto != null) {
                sb.append("        <Property name=\"BeatAutomation\">")
                if (auto.tempoBpm != null) sb.append("<Tempo>").append(auto.tempoBpm).append("</Tempo>")
                if (auto.volume != null) sb.append("<Volume>").append(auto.volume).append("</Volume>")
                if (auto.balance != null) sb.append("<Balance>").append(auto.balance).append("</Balance>")
                sb.append("</Property>\n")
            }
            sb.append("      </Properties>\n")
        }

        sb.append("      <Rhythm ref=\"").append(rhythmId).append("\" />\n")
        if (noteIds.isNotEmpty()) {
            sb.append("      <Notes>").append(noteIds.joinToString(" ")).append("</Notes>\n")
        }
        if (allNoteIds.size > noteIds.size) {
            // GuitarCraft-specific: with the notes on the other staff.
            sb.append("      <GcNotes>").append(allNoteIds.joinToString(" ")).append("</GcNotes>\n")
        }
        if (syllables.any { it != null }) {
            sb.append("      <Lyrics>\n")
            for (i in 0 until maxOf(LYRIC_LINES, syllables.size)) {
                appendTag(sb, "        ", "Line", syllables.getOrNull(i).orEmpty())
            }
            sb.append("      </Lyrics>\n")
        }
        sb.append("    </Beat>\n")
    }

    /** Where a note is played: a drum sound, a string and a fret, or on a grand staff its pitch. */
    private fun appendPosition(sb: StringBuilder, note: Note, track: Track) {
        if (track.isPercussion) {
            val sound = GpifDrums.soundOf(note.fret)
            sb.append("        <Property name=\"Element\"><Element>").append(sound.element).append("</Element></Property>\n")
            sb.append("        <Property name=\"Variation\"><Variation>").append(sound.variation).append("</Variation></Property>\n")
        } else if (track.grandStaff) {
            val pitch = ScoreLayoutEngine.computeMidiPitch(track, note).coerceIn(0, 127)
            sb.append("        <Property name=\"Tone\"><Step>").append(pitch % 12).append("</Step></Property>\n")
            sb.append("        <Property name=\"Octave\"><Number>").append(pitch / 12).append("</Number></Property>\n")
        } else {
            val gpifString = if (track.strings.isNotEmpty()) track.strings.size - note.string else note.string - 1
            sb.append("        <Property name=\"String\"><String>").append(gpifString).append("</String></Property>\n")
            sb.append("        <Property name=\"Fret\"><Fret>").append(note.fret).append("</Fret></Property>\n")
        }
    }

    /** The note Guitar Pro draws before [note]. Our reader takes the GraceNote property of [note] itself, which holds every field. */
    private fun appendGraceNote(sb: StringBuilder, noteId: Int, note: Note, track: Track) {
        val grace = note.effects.graceNote ?: return
        sb.append("    <Note id=\"").append(noteId).append("\">\n      <Properties>\n")
        appendPosition(sb, note.copy(fret = grace.fret), track)
        sb.append("      </Properties>\n    </Note>\n")
    }

    private fun appendPoints(sb: StringBuilder, name: String, points: List<BendPoint>) {
        val encoded = points.joinToString(";") { "${it.position},${it.value},${if (it.vibrato) 1 else 0}" }
        sb.append("        <Property name=\"").append(name).append("\"><Points>").append(encoded).append("</Points></Property>\n")
    }

    /** The format has four points with one middle value and offsets from 0 to 100; `GcBendPoints` keeps all of ours. */
    private fun appendBend(sb: StringBuilder, points: List<BendPoint>) {
        if (points.isEmpty()) return
        // As in playback: positions go to 60 unless one is larger.
        val isPercent = points.any { it.position > 60 }
        // The bend stays at its last value, so points that only hold it are left out.
        val held = points.takeLastWhile { it.value == points.last().value }.size - 1
        val curve = points.dropLast(held.coerceIn(0, (points.size - 2).coerceAtLeast(0)))
        fun property(name: String, value: Int) {
            sb.append("        <Property name=\"Bend").append(name).append("\"><Float>").append(value).append(".0</Float></Property>\n")
        }
        fun offset(name: String, point: BendPoint) = property(name, if (isPercent) point.position else (point.position.coerceAtLeast(0) * 100 + 30) / 60)
        sb.append("        <Property name=\"Bended\"><Enable /></Property>\n")
        offset("OriginOffset", curve.first())
        property("OriginValue", curve.first().value)
        if (curve.size >= 3) {
            offset("MiddleOffset1", curve[1])
            property("MiddleValue", curve[1].value)
            offset("MiddleOffset2", curve[if (curve.size >= 4) 2 else 1])
        }
        offset("DestinationOffset", curve.last())
        property("DestinationValue", curve.last().value)
        appendPoints(sb, "GcBendPoints", points)
    }

    private fun appendNote(sb: StringBuilder, noteId: Int, note: Note, track: Track, at: NoteAt, links: NoteLinks) {
        val fx = note.effects

        sb.append("    <Note id=\"").append(noteId).append("\">\n")
        sb.append("      <Properties>\n")
        appendPosition(sb, note, track)
        if (note.isDead) {
            sb.append("        <Property name=\"Muted\"><Enable /></Property>\n")
        }
        if (fx.palmMute) {
            sb.append("        <Property name=\"PalmMuted\"><Enable /></Property>\n")
        }
        if (fx.hammerOnPullOff) {
            sb.append("        <Property name=\"HopoOrigin\"><Enable /></Property>\n")
        }
        if (at in links.hopoDestinations) {
            sb.append("        <Property name=\"HopoDestination\"><Enable /></Property>\n")
        }
        if (fx.slideTypes.isNotEmpty()) {
            var slideMask = 0
            if (SlideType.SHIFT in fx.slideTypes) slideMask = slideMask or 0x01
            if (SlideType.LEGATO in fx.slideTypes) slideMask = slideMask or 0x02
            if (SlideType.OUT_DOWN in fx.slideTypes) slideMask = slideMask or 0x04
            if (SlideType.OUT_UP in fx.slideTypes) slideMask = slideMask or 0x08
            if (SlideType.IN_BELOW in fx.slideTypes) slideMask = slideMask or 0x10
            if (SlideType.IN_ABOVE in fx.slideTypes) slideMask = slideMask or 0x20
            sb.append("        <Property name=\"Slide\"><Flags>").append(slideMask).append("</Flags></Property>\n")
        }
        appendBend(sb, fx.bendPoints)
        if (fx.harmonic != null) {
            val hType = when (fx.harmonic) {
                HarmonicType.NATURAL -> "Natural"
                HarmonicType.ARTIFICIAL -> "Artificial"
                HarmonicType.TAPPED -> "Tap"
                HarmonicType.PINCH -> "Pinch"
                HarmonicType.SEMI -> "Semi"
            }
            // Where the harmonic is touched: a natural one at its fret, the others an octave above the fretted note.
            val hFret = if (fx.harmonic == HarmonicType.NATURAL) note.fret else 12
            sb.append("        <Property name=\"Harmonic\"><Enable /></Property>\n")
            sb.append("        <Property name=\"HarmonicType\"><HType>").append(hType).append("</HType></Property>\n")
            sb.append("        <Property name=\"HarmonicFret\"><HFret>").append(hFret).append("</HFret></Property>\n")
        }
        if (fx.trillFret != null) {
            sb.append("        <Property name=\"Trill\"><Fret>").append(fx.trillFret).append("</Fret></Property>\n")
        }
        if (fx.tremoloPicking != null) {
            sb.append("        <Property name=\"TremoloPicking\"><NoteValue>")
                .append(mapDuration(fx.tremoloPicking)).append("</NoteValue></Property>\n")
        }
        val grace = fx.graceNote
        if (grace != null) {
            sb.append("        <Property name=\"GraceNote\">")
                .append("<Fret>").append(grace.fret).append("</Fret>")
                .append("<Duration>").append(mapDuration(grace.duration)).append("</Duration>")
                .append("<OnBeat>").append(grace.onBeat).append("</OnBeat>")
                .append("<Slide>").append(grace.isSlide).append("</Slide>")
                .append("<Hopo>").append(grace.isHopo).append("</Hopo>")
                .append("</Property>\n")
        }
        sb.append("      </Properties>\n")
        if (track.isPercussion && (note.string != track.strings.size.coerceAtLeast(1) || !GpifDrums.hasSound(note.fret))) {
            // GuitarCraft-specific: what the reader does not get back from the element and variation.
            sb.append("      <GcDrum string=\"").append(note.string).append("\" key=\"").append(note.fret).append("\"/>\n")
        }
        if (isGrandStaff(track)) {
            sb.append("      <GcFret string=\"").append(note.string).append("\" fret=\"").append(note.fret).append("\"/>\n")
        }

        // UNVERIFIED: <Note><Accidental> is GuitarCraft's own element; checked-in .gpx GPIF has no accidental spelling.
        when (note.forcedAccidental) {
            ForcedAccidental.SHARP -> sb.append("      <Accidental>Sharp</Accidental>\n")
            ForcedAccidental.FLAT -> sb.append("      <Accidental>Flat</Accidental>\n")
            ForcedAccidental.NATURAL -> sb.append("      <Accidental>Natural</Accidental>\n")
            ForcedAccidental.NONE -> {}
        }
        val isTieOrigin = at in links.tieOrigins
        if (isTieOrigin || note.isTied) {
            sb.append("      <Tie origin=\"").append(isTieOrigin).append("\" destination=\"").append(note.isTied).append("\"/>\n")
        }
        if (note.isGhost) {
            sb.append("      <AntiAccent>Normal</AntiAccent>\n")
        }
        var accentMask = 0
        if (fx.staccato) accentMask = accentMask or 0x01
        if (fx.heavyAccent) accentMask = accentMask or 0x04
        if (fx.accent) accentMask = accentMask or 0x08
        if (accentMask != 0) {
            sb.append("      <Accent>").append(accentMask).append("</Accent>\n")
        }
        if (fx.letRing) {
            sb.append("      <LetRing />\n")
        }
        if (fx.vibrato) {
            sb.append("      <Vibrato>Slight</Vibrato>\n")
        }
        if (fx.leftFinger != null) {
            val letter = when (fx.leftFinger) {
                LeftHandFinger.THUMB -> 'P'
                LeftHandFinger.INDEX -> 'I'
                LeftHandFinger.MIDDLE -> 'M'
                LeftHandFinger.RING -> 'A'
                LeftHandFinger.PINKY -> 'C'
            }
            sb.append("      <LeftFingering>").append(letter).append("</LeftFingering>\n")
        }
        if (fx.rightFinger != null) {
            sb.append("      <RightFingering>").append(fx.rightFinger.name).append("</RightFingering>\n")
        }
        sb.append("    </Note>\n")
    }

    private fun writeRhythms(sb: StringBuilder, rhythms: Map<RhythmKey, Int>) {
        sb.append("  <Rhythms>\n")
        for ((key, id) in rhythms) {
            sb.append("    <Rhythm id=\"").append(id).append("\">\n")
            sb.append("      <NoteValue>").append(mapDuration(key.duration)).append("</NoteValue>\n")
            if (key.dots > 0) {
                sb.append("      <AugmentationDot count=\"").append(key.dots).append("\" />\n")
            }
            if (key.tuplet != null) {
                sb.append("      <PrimaryTuplet num=\"").append(key.tuplet.enters)
                    .append("\" den=\"").append(key.tuplet.times).append("\" />\n")
            }
            sb.append("    </Rhythm>\n")
        }
        sb.append("  </Rhythms>\n")
    }

    private fun appendTag(sb: StringBuilder, indent: String, tag: String, value: String) {
        sb.append(indent).append('<').append(tag).append('>')
            .append(cdata(value))
            .append("</").append(tag).append(">\n")
    }

    /** Guitar Pro 8 shows free text only from a CDATA section. Characters XML cannot carry are dropped. */
    private fun cdata(s: String): String =
        s.filter { (it >= ' ' || it in "\t\n\r") && it != '\uFFFE' && it != '\uFFFF' }
            .replace("]]>", "]]]]><![CDATA[>")
            .let { "<![CDATA[$it]]>" }

    private fun mapDuration(duration: Duration): String = when (duration) {
        Duration.WHOLE -> "Whole"
        Duration.HALF -> "Half"
        Duration.QUARTER -> "Quarter"
        Duration.EIGHTH -> "Eighth"
        Duration.SIXTEENTH -> "16th"
        Duration.THIRTY_SECOND -> "32nd"
        Duration.SIXTY_FOURTH -> "64th"
    }

    private fun escapeXml(s: String): String = buildString(s.length) {
        for (c in s) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                else -> append(c)
            }
        }
    }
}
