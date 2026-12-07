package com.guitarcraft.io.gpif

import com.guitarcraft.model.*

/**
 * Clean-room GP7/GP8 GPIF XML writer producing UTF-8 `<GPIF>` documents compatible with [GpifReader].
 */
class GpifWriter {
    private data class RhythmKey(
        val duration: Duration,
        val dots: Int,
        val tuplet: Tuplet?,
    )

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

        var nextBarId = 0
        var nextVoiceId = 0
        var nextBeatId = 0
        var nextNoteId = 0

        sb.append("  <MasterBars>\n")
        for ((mbIdx, mb) in score.masterBars.withIndex()) {
            val barIdsForMb = ArrayList<Int>(score.tracks.size)
            for ((tIdx, track) in score.tracks.withIndex()) {
                val bar = track.bars.getOrNull(mbIdx)?.takeIf { it.masterBarIndex == mbIdx }
                    ?: track.bars.firstOrNull { it.masterBarIndex == mbIdx }
                val barId = nextBarId++
                barIdsForMb.add(barId)

                val voiceIds = ArrayList<Int>(4)
                if (bar != null) {
                    val chordIds = trackChordIds[tIdx]
                    val stringCount = track.strings.size
                    for (voice in bar.voices.take(4)) {
                        val voiceId = nextVoiceId++
                        voiceIds.add(voiceId)
                        val beatIds = ArrayList<Int>(voice.beats.size)
                        for (beat in voice.beats) {
                            val beatId = nextBeatId++
                            beatIds.add(beatId)
                            val rhythmId = rhythms.getOrPut(
                                RhythmKey(beat.duration, beat.dotCount, beat.tuplet),
                            ) { rhythms.size }

                            val noteIds = if (!beat.isRest && beat.notes.isNotEmpty()) {
                                val ids = ArrayList<Int>(beat.notes.size)
                                for (note in beat.notes) {
                                    val noteId = nextNoteId++
                                    ids.add(noteId)
                                    appendNote(notesSb, noteId, note, stringCount)
                                }
                                ids
                            } else {
                                emptyList()
                            }

                            appendBeat(beatsSb, beatId, beat, rhythmId, noteIds, chordIds)
                        }
                        voicesSb.append("    <Voice id=\"").append(voiceId).append("\"><Beats>")
                            .append(beatIds.joinToString(" ")).append("</Beats></Voice>\n")
                    }
                }
                while (voiceIds.size < 4) {
                    voiceIds.add(-1)
                }
                barsSb.append("    <Bar id=\"").append(barId).append("\"><Voices>")
                    .append(voiceIds.joinToString(" ")).append("</Voices></Bar>\n")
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
                val bar = track.bars.getOrNull(mbIdx)?.takeIf { it.masterBarIndex == mbIdx }
                    ?: track.bars.firstOrNull { it.masterBarIndex == mbIdx }
                    ?: continue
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
            val chordIds = LinkedHashMap<String, Int>()
            for (bar in track.bars) {
                for (voice in bar.voices) {
                    for (beat in voice.beats) {
                        val chord = beat.chordName
                        if (!chord.isNullOrBlank() && !chordIds.containsKey(chord)) {
                            chordIds[chord] = chordIds.size
                        }
                    }
                }
            }
            trackChordIds.add(chordIds)

            val r = (track.colorRgb shr 16) and 0xFF
            val g = (track.colorRgb shr 8) and 0xFF
            val b = track.colorRgb and 0xFF
            val instType = if (track.isPercussion) "drumKit" else "electricGuitar"
            val program = score.midiChannels.getOrNull(idx)?.instrument ?: 25

            sb.append("    <Track id=\"").append(idx).append("\">\n")
            appendTag(sb, "      ", "Name", track.name)
            sb.append("      <Color>").append(r).append(' ').append(g).append(' ').append(b).append("</Color>\n")
            sb.append("      <InstrumentSet><Type>").append(instType).append("</Type></InstrumentSet>\n")
            sb.append("      <GeneralMidi><PrimaryChannel>").append(track.channel)
                .append("</PrimaryChannel><Program>").append(program).append("</Program></GeneralMidi>\n")
            sb.append("      <MidiConnection><PrimaryChannel>").append(track.channel)
                .append("</PrimaryChannel></MidiConnection>\n")
            sb.append("      <Staves><Staff><Properties>\n")
            sb.append("        <Property name=\"Tuning\"><Pitches>")
                .append(track.strings.reversed().joinToString(" "))
                .append("</Pitches></Property>\n")
            sb.append("        <Property name=\"CapoFret\"><Fret>").append(track.capo)
                .append("</Fret></Property>\n")
            sb.append("        <Property name=\"FretCount\"><Number>").append(track.fretCount)
                .append("</Number></Property>\n")
            if (chordIds.isNotEmpty()) {
                sb.append("        <Property name=\"ChordCollection\"><Items>\n")
                for ((chordName, chordId) in chordIds) {
                    sb.append("          <Item id=\"").append(chordId)
                        .append("\" name=\"").append(escapeXml(chordName)).append("\" />\n")
                }
                sb.append("        </Items></Property>\n")
            }
            sb.append("      </Properties></Staff></Staves>\n")
            if (track.lyrics.isNotEmpty()) {
                sb.append("      <Lyrics dispatched=\"true\">\n")
                for (line in track.lyrics) {
                    sb.append("        <Line>\n")
                    appendTag(sb, "          ", "Text", line.text)
                    appendTag(sb, "          ", "Offset", line.startBar.toString())
                    sb.append("        </Line>\n")
                }
                sb.append("      </Lyrics>\n")
            }
            if (!track.fx.isBypass) {
                val fx = track.fx
                // GuitarCRAFT-specific; other GPIF consumers are expected to ignore unknown elements.
                sb.append("      <GcTrackFx low=\"").append(fx.lowDb).append("\" mid=\"").append(fx.midDb)
                    .append("\" high=\"").append(fx.highDb).append("\" drive=\"").append(fx.drive)
                    .append("\" reverb=\"").append(fx.reverb).append("\"/>\n")
            }
            if (track.grandStaff) sb.append("      <GcGrandStaff/>\n") // GuitarCRAFT-specific, ignored by other consumers
            sb.append("    </Track>\n")
        }
        sb.append("  </Tracks>\n")
        return trackChordIds
    }

    private fun appendMasterBar(sb: StringBuilder, mb: MasterBar, barIds: List<Int>) {
        sb.append("    <MasterBar>\n")
        sb.append("      <Time>").append(mb.timeSignature.numerator).append('/')
            .append(mb.timeSignature.denominator).append("</Time>\n")
        sb.append("      <Key><AccidentalCount>").append(mb.keySignature)
            .append("</AccidentalCount></Key>\n")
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
            // GuitarCRAFT extension; GP ignores unknown MasterBar children
            sb.append("      <GcBarline>").append(style.name).append("</GcBarline>\n")
        }
        if (mb.widthScale != 1f) {
            sb.append("      <GcBarWidth>").append(mb.widthScale).append("</GcBarWidth>\n")
        }
        if (mb.marker != null && mb.marker.title.isNotEmpty()) {
            sb.append("      <Section><Text>").append(escapeXml(mb.marker.title))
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
                    BarDirection.DS -> sb.append("        <Jump>DalSegno</Jump>\n")
                    BarDirection.DS_AL_CODA -> sb.append("        <Jump>DalSegnoAlCoda</Jump>\n")
                    BarDirection.DS_AL_FINE -> sb.append("        <Jump>DalSegnoAlFine</Jump>\n")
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
    ) {
        sb.append("    <Beat id=\"").append(beatId).append("\">\n")
        sb.append("      <Dynamic>").append(mapDynamic(beat.dynamic)).append("</Dynamic>\n")
        if (!beat.text.isNullOrBlank()) {
            appendTag(sb, "      ", "FreeText", beat.text)
        }
        val chordName = beat.chordName
        if (!chordName.isNullOrBlank()) {
            val chordRef = chordIds[chordName]?.toString() ?: escapeXml(chordName)
            sb.append("      <Chord>").append(chordRef).append("</Chord>\n")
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
                val encoded = fx.tremoloBar.joinToString(";") {
                    "${it.position},${it.value},${if (it.vibrato) 1 else 0}"
                }
                sb.append("        <Property name=\"WhammyBarPoints\"><Points>")
                    .append(encoded).append("</Points></Property>\n")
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
        sb.append("    </Beat>\n")
    }

    private fun appendNote(sb: StringBuilder, noteId: Int, note: Note, stringCount: Int) {
        val gpifString = if (stringCount > 0) stringCount - note.string else note.string - 1
        val fx = note.effects

        sb.append("    <Note id=\"").append(noteId).append("\">\n")
        sb.append("      <Properties>\n")
        sb.append("        <Property name=\"String\"><String>").append(gpifString).append("</String></Property>\n")
        sb.append("        <Property name=\"Fret\"><Fret>").append(note.fret).append("</Fret></Property>\n")
        if (note.isDead) {
            sb.append("        <Property name=\"Muted\"><Enable /></Property>\n")
        }
        if (fx.palmMute) {
            sb.append("        <Property name=\"PalmMuted\"><Enable /></Property>\n")
        }
        if (fx.hammerOnPullOff) {
            sb.append("        <Property name=\"HopoOrigin\"><Enable /></Property>\n")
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
        if (fx.bendPoints.isNotEmpty()) {
            val pts = fx.bendPoints
            val origin = pts.first()
            val dest = pts.last()
            sb.append("        <Property name=\"Bended\"><Enable /></Property>\n")
            sb.append("        <Property name=\"BendOriginOffset\"><Float>").append(origin.position).append(".0</Float></Property>\n")
            sb.append("        <Property name=\"BendOriginValue\"><Float>").append(origin.value).append(".0</Float></Property>\n")
            if (pts.size >= 3) {
                val mid1 = pts[1]
                sb.append("        <Property name=\"BendMiddleOffset1\"><Float>").append(mid1.position).append(".0</Float></Property>\n")
                sb.append("        <Property name=\"BendMiddleValue\"><Float>").append(mid1.value).append(".0</Float></Property>\n")
                if (pts.size >= 4) {
                    val mid2 = pts[2]
                    sb.append("        <Property name=\"BendMiddleOffset2\"><Float>").append(mid2.position).append(".0</Float></Property>\n")
                }
            }
            sb.append("        <Property name=\"BendDestinationOffset\"><Float>").append(dest.position).append(".0</Float></Property>\n")
            sb.append("        <Property name=\"BendDestinationValue\"><Float>").append(dest.value).append(".0</Float></Property>\n")
        }
        if (fx.harmonic != null) {
            val hType = when (fx.harmonic) {
                HarmonicType.NATURAL -> "Natural"
                HarmonicType.ARTIFICIAL -> "Artificial"
                HarmonicType.TAPPED -> "Tap"
                HarmonicType.PINCH -> "Pinch"
                HarmonicType.SEMI -> "Semi"
            }
            sb.append("        <Property name=\"HarmonicType\"><HType>").append(hType).append("</HType></Property>\n")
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

        // UNVERIFIED: <Note><Accidental> is GuitarCRAFT's own element; checked-in .gpx GPIF has no accidental spelling.
        when (note.forcedAccidental) {
            ForcedAccidental.SHARP -> sb.append("      <Accidental>Sharp</Accidental>\n")
            ForcedAccidental.FLAT -> sb.append("      <Accidental>Flat</Accidental>\n")
            ForcedAccidental.NATURAL -> sb.append("      <Accidental>Natural</Accidental>\n")
            ForcedAccidental.NONE -> {}
        }
        if (note.isTied) {
            sb.append("      <Tie destination=\"true\" />\n")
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
            sb.append("      <LeftFingering>").append(fx.leftFinger.symbol).append("</LeftFingering>\n")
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
            .append(escapeXml(value))
            .append("</").append(tag).append(">\n")
    }

    private fun mapDuration(duration: Duration): String = when (duration) {
        Duration.WHOLE -> "Whole"
        Duration.HALF -> "Half"
        Duration.QUARTER -> "Quarter"
        Duration.EIGHTH -> "Eighth"
        Duration.SIXTEENTH -> "16th"
        Duration.THIRTY_SECOND -> "32nd"
        Duration.SIXTY_FOURTH -> "64th"
    }

    private fun mapDynamic(dynamic: Int): String = when {
        dynamic <= 23 -> "PPP"
        dynamic <= 39 -> "PP"
        dynamic <= 55 -> "P"
        dynamic <= 71 -> "MP"
        dynamic <= 87 -> "MF"
        dynamic <= 103 -> "F"
        dynamic <= 119 -> "FF"
        else -> "FFF"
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
}
