package com.guitarcraft.io.gpif

import com.guitarcraft.io.xml.SimpleXmlParser
import com.guitarcraft.io.xml.XmlElement
import com.guitarcraft.model.*
import kotlin.math.roundToInt

data class GpifReadResult(
    val score: Score,
    val gpRevision: String,
    /** Notes of the file that the score does not hold. */
    val notesLeftOut: Int = 0,
)

/**
 * Clean-room Guitar Pro GPIF XML parser (used by .gpx GP6 and .gp GP7/GP8 containers).
 */
class GpifReader {
    fun read(bytes: ByteArray): Score = readWithDiagnostics(bytes).score

    fun readWithDiagnostics(bytes: ByteArray): GpifReadResult {
        val root = SimpleXmlParser.parse(bytes.decodeToString())
        require(root.name == "GPIF") { "Expected <GPIF> root element, got <${root.name}>" }

        val gpRevision = root.childText("GPRevision").orEmpty()
        val scoreEl = root.child("Score")
        val masterTrackEl = root.child("MasterTrack")

        val tempo = parseInitialTempo(masterTrackEl)
        val masterAutomations = parseMasterTrackAutomations(masterTrackEl, tempo)
        val propertyAutomationPositions = HashSet<Pair<Int, Int>>()

        val masterBarEls = root.child("MasterBars")?.children("MasterBar").orEmpty()
        val tracksMeta = withTwoStaves(parseTracksMeta(root.child("Tracks")), parseIntList(masterBarEls.firstOrNull()?.childText("Bars")).size)
        val barMap = indexById(root.child("Bars"), "Bar")
        val voiceMap = indexById(root.child("Voices"), "Voice")
        val beatMap = indexById(root.child("Beats"), "Beat")
        val noteMap = indexById(root.child("Notes"), "Note")
        val rhythmMap = indexById(root.child("Rhythms"), "Rhythm")

        val trackBars = List(tracksMeta.size) { mutableListOf<Bar>() }
        val trackSyllables = List(tracksMeta.size) { LinkedHashMap<Pair<Int, Int>, List<String>>() }
        val masterBars = mutableListOf<MasterBar>()
        val leftOut = IntArray(1)

        masterBarEls.forEachIndexed { mbIdx, mbEl ->
            val timeParts = mbEl.childText("Time").orEmpty().split('/')
            val timeSig = if (timeParts.size == 2) {
                TimeSignature(
                    numerator = timeParts[0].trim().toIntOrNull() ?: 4,
                    denominator = timeParts[1].trim().toIntOrNull() ?: 4,
                )
            } else {
                TimeSignature(4, 4)
            }

            val keySig = mbEl.child("Key")?.childText("AccidentalCount")?.toIntOrNull() ?: 0
            val repeatEl = mbEl.child("Repeat")
            val isRepeatStart = repeatEl?.attr("start")?.equals("true", ignoreCase = true) == true
            val isRepeatEnd = repeatEl?.attr("end")?.equals("true", ignoreCase = true) == true
            val repeatCount = if (isRepeatEnd) {
                repeatEl?.attr("count")?.toIntOrNull() ?: 2
            } else {
                0
            }

            val altMask = parseIntList(mbEl.childText("AlternateEndings"))
                .fold(0) { acc, n -> if (n in 1..30) acc or (1 shl (n - 1)) else acc }

            val gcBarline = mbEl.childText("GcBarline")?.trim()?.uppercase()
                ?.let { n -> BarlineStyle.entries.firstOrNull { it.name == n } }
            val isDoubleBar = mbEl.child("DoubleBar") != null || gcBarline == BarlineStyle.DOUBLE
            val isFreeTime = mbEl.child("FreeTime") != null
            val isAnacrusis = mbIdx == 0 &&
                (mbEl.child("Anacrusis") != null || masterTrackEl?.child("Anacrusis") != null)

            val sectionEl = mbEl.child("Section")
            val marker = if (sectionEl != null) {
                val letter = sectionEl.childText("Letter").orEmpty().trim()
                val text = sectionEl.childText("Text").orEmpty().trim()
                val title = listOf(letter, text).filter { it.isNotEmpty() }.joinToString(" ")
                if (title.isNotEmpty()) Marker(title = title, colorRgb = 0x60A5FA) else null
            } else {
                null
            }

            val tripletFeel = when (mbEl.childText("TripletFeel")) {
                "Triplet8th" -> TripletFeel.EIGHTH
                "Triplet16th" -> TripletFeel.SIXTEENTH
                else -> TripletFeel.NONE
            }
            val directions = parseDirections(mbEl.child("Directions"))

            masterBars.add(
                MasterBar(
                    index = mbIdx,
                    timeSignature = timeSig,
                    keySignature = keySig,
                    isRepeatStart = isRepeatStart,
                    repeatCount = repeatCount,
                    alternateEndingMask = altMask,
                    isDoubleBar = isDoubleBar,
                    isFreeTime = isFreeTime,
                    isAnacrusis = isAnacrusis,
                    barline = gcBarline ?: BarlineStyle.NORMAL,
                    widthScale = mbEl.childText("GcBarWidth")?.trim()?.toFloatOrNull()
                        ?.takeIf { it.isFinite() }
                        ?.coerceIn(MasterBar.MIN_WIDTH_SCALE, MasterBar.MAX_WIDTH_SCALE) ?: 1f,
                    marker = marker,
                    tripletFeel = tripletFeel,
                    directions = directions,
                ),
            )

            val barIds = parseIntList(mbEl.childText("Bars"))
            var barCursor = 0
            for (tIdx in tracksMeta.indices) {
                val meta = tracksMeta[tIdx]
                // Staff-expanded ids: a 2-staff (piano) track owns two consecutive entries; staff 2's voices are
                // appended to staff 1's (the grand-staff renderer splits notes onto the bass staff by pitch).
                val barEls = (0 until meta.staffCount).map { s -> barIds.getOrNull(barCursor + s)?.takeIf { it >= 0 }?.let { barMap[it] } }
                // In our own files one of the two has the voices as they were.
                val ownBarEl = barEls.firstOrNull { it?.child("GcVoices") != null }
                val staffBars = (if (ownBarEl != null) listOf(ownBarEl) else barEls).mapIndexed { s, barEl ->
                    parseBar(
                        mbIdx = mbIdx,
                        barEl = barEl,
                        meta = meta,
                        voiceMap = voiceMap,
                        beatMap = beatMap,
                        noteMap = noteMap,
                        rhythmMap = rhythmMap,
                        propertyAutomationPositions = propertyAutomationPositions,
                        syllables = trackSyllables[tIdx].takeIf { s == 0 },
                        leftOut = leftOut,
                    )
                }
                barCursor += meta.staffCount
                val voices = staffBars.flatMap { it.voices }
                leftOut[0] += noteCount(voices.drop(4)) // ponytail: voices past the fourth are left out and counted
                trackBars[tIdx].add(Bar(mbIdx, voices.take(4)))
            }
        }

        if (masterAutomations.isNotEmpty() && trackBars.isNotEmpty()) {
            val t0Bars = trackBars[0]
            for ((pos, auto) in masterAutomations) {
                if (pos in propertyAutomationPositions) continue
                val (barIdx, beatIdx) = pos
                val bar = t0Bars.getOrNull(barIdx)?.takeIf { it.masterBarIndex == barIdx }
                    ?: t0Bars.firstOrNull { it.masterBarIndex == barIdx }
                    ?: continue
                val voice0 = bar.voices.getOrNull(0) ?: continue
                val beat = voice0.beats.getOrNull(beatIdx) ?: continue
                if (beat.automation == null) {
                    val updatedBeats = voice0.beats.mapIndexed { idx, b ->
                        if (idx == beatIdx) b.copy(automation = auto) else b
                    }
                    val updatedVoices = bar.voices.mapIndexed { vIdx, v ->
                        if (vIdx == 0) v.copy(beats = updatedBeats) else v
                    }
                    val listIdx = t0Bars.indexOf(bar)
                    if (listIdx >= 0) {
                        t0Bars[listIdx] = bar.copy(voices = updatedVoices)
                    }
                }
            }
        }

        val tracks = tracksMeta.mapIndexed { idx, meta ->
            val track = GpifPitches.placed(meta.track.copy(bars = trackBars[idx]))
            leftOut[0] += noteCount(trackBars[idx].flatMap { it.voices }) - noteCount(track.bars.flatMap { it.voices })
            track.copy(lyrics = lyricsOnBeats(track, trackSyllables[idx]))
        }
        val midiChannels = tracksMeta.map { meta ->
            MidiChannel(
                instrument = meta.program,
                volume = 100,
                balance = 64,
                chorus = 0,
                reverb = 0,
                phaser = 0,
                tremolo = 0,
            )
        }

        val noticesText = scoreEl?.childText("Notices").orEmpty()
        val notices = noticesText.lines().map { it.trim() }.filter { it.isNotEmpty() }

        val score = Score(
            title = scoreEl?.childText("Title").orEmpty(),
            subtitle = scoreEl?.childText("SubTitle").orEmpty(),
            artist = scoreEl?.childText("Artist").orEmpty(),
            album = scoreEl?.childText("Album").orEmpty(),
            words = scoreEl?.childText("Words").orEmpty(),
            music = scoreEl?.childText("Music").orEmpty(),
            copyright = scoreEl?.childText("Copyright").orEmpty(),
            tabAuthor = scoreEl?.childText("Tabber").orEmpty(),
            instructions = scoreEl?.childText("Instructions").orEmpty(),
            notices = notices,
            tempo = tempo,
            masterBars = masterBars,
            tracks = tracks,
            midiChannels = midiChannels,
        )
        return GpifReadResult(score = score, gpRevision = gpRevision, notesLeftOut = leftOut[0])
    }

    /** Notes and grace notes. */
    private fun noteCount(voices: List<Voice>): Int = voices.sumOf { voice ->
        voice.beats.sumOf { beat -> beat.notes.sumOf { if (it.effects.graceNote == null) 1.toInt() else 2 } }
    }

    private data class TrackMeta(
        val track: Track,
        val staffCount: Int,
        val program: Int,
        val chordMap: Map<String, String>,
        /** A piano in the form of version 6, which does not tell how many bars it has. */
        val isPiano: Boolean,
    )

    /** Pianos have two staves if the master bars have a bar more for each of them. Older GuitarCraft files have one. */
    private fun withTwoStaves(tracks: List<TrackMeta>, barCount: Int): List<TrackMeta> {
        val pianos = tracks.count { it.isPiano }
        if (pianos == 0 || barCount != tracks.sumOf { it.staffCount } + pianos) return tracks
        return tracks.map { if (it.isPiano) it.copy(track = it.track.copy(grandStaff = true), staffCount = 2) else it }
    }

    private fun parseInitialTempo(masterTrackEl: XmlElement?): Int {
        val automations = masterTrackEl?.child("Automations")?.children("Automation").orEmpty()
        val tempoAutos = automations.filter { it.childText("Type") == "Tempo" }
        val first = tempoAutos.minWithOrNull(
            compareBy(
                { it.childText("Bar")?.toIntOrNull() ?: Int.MAX_VALUE },
                { it.childText("Position")?.toDoubleOrNull() ?: Double.MAX_VALUE },
            ),
        ) ?: return 120

        val parts = first.childText("Value").orEmpty().trim()
        return parseTempoValue(parts) ?: 120
    }

    private fun parseTempoValue(valueText: String): Int? {
        val parts = valueText.trim().split(Regex("\\s+"))
        val rawBpm = parts.getOrNull(0)?.toDoubleOrNull() ?: return null
        val unit = parts.getOrNull(1)?.toIntOrNull() ?: 2
        val scale = when (unit) {
            1 -> 0.5
            2 -> 1.0
            3 -> 1.5
            4 -> 2.0
            5 -> 3.0
            else -> 1.0
        }
        return (rawBpm * scale).roundToInt().coerceIn(20, 400)
    }

    private fun parseMasterTrackAutomations(
        masterTrackEl: XmlElement?,
        initialTempo: Int,
    ): Map<Pair<Int, Int>, BeatAutomation> {
        val automations = masterTrackEl?.child("Automations")?.children("Automation").orEmpty()
        if (automations.isEmpty()) return emptyMap()
        val result = LinkedHashMap<Pair<Int, Int>, BeatAutomation>()
        for (autoEl in automations) {
            val type = autoEl.childText("Type")?.trim() ?: continue
            val barIdx = autoEl.childText("Bar")?.toIntOrNull() ?: continue
            val beatIdx = (autoEl.childText("Position")?.toDoubleOrNull() ?: 0.0).toInt().coerceAtLeast(0)
            val valueText = autoEl.childText("Value")?.trim().orEmpty()
            val key = barIdx to beatIdx
            val existing = result[key]
            when (type) {
                "Tempo" -> {
                    val bpm = parseTempoValue(valueText) ?: continue
                    if (barIdx == 0 && beatIdx == 0 && bpm == initialTempo) continue
                    result[key] = (existing ?: BeatAutomation()).copy(tempoBpm = bpm)
                }
                "Volume" -> {
                    val vol = valueText.split(Regex("\\s+")).firstOrNull()?.toDoubleOrNull()?.roundToInt() ?: continue
                    result[key] = (existing ?: BeatAutomation()).copy(volume = vol)
                }
                "Pan" -> {
                    val pan = valueText.split(Regex("\\s+")).firstOrNull()?.toDoubleOrNull()?.roundToInt() ?: continue
                    result[key] = (existing ?: BeatAutomation()).copy(balance = pan)
                }
            }
        }
        return result
    }

    private fun parseDirections(directionsEl: XmlElement?): Set<BarDirection> {
        if (directionsEl == null) return emptySet()
        val result = LinkedHashSet<BarDirection>()
        for (targetEl in directionsEl.children("Target")) {
            when (targetEl.text.trim().lowercase()) {
                "segno" -> result.add(BarDirection.SEGNO)
                "coda" -> result.add(BarDirection.CODA)
                "fine" -> result.add(BarDirection.FINE)
            }
        }
        for (jumpEl in directionsEl.children("Jump")) {
            when (jumpEl.text.trim().lowercase()) {
                "dacoda", "dadoppiacoda", "tocoda" -> result.add(BarDirection.TO_CODA)
                "dacapo" -> result.add(BarDirection.DC)
                "dacapoalfine" -> result.add(BarDirection.DC_AL_FINE)
                "dacapoalcoda" -> result.add(BarDirection.DC_AL_CODA)
                "dalsegno", "dasegno" -> result.add(BarDirection.DS)
                "dalsegnoalcoda", "dasegnoalcoda" -> result.add(BarDirection.DS_AL_CODA)
                "dalsegnoalfine", "dasegnoalfine" -> result.add(BarDirection.DS_AL_FINE)
            }
        }
        return result
    }

    private fun parseTracksMeta(tracksEl: XmlElement?): List<TrackMeta> {
        val trackEls = tracksEl?.children("Track").orEmpty()
        return trackEls.mapIndexed { idx, tEl ->
            val name = tEl.childText("Name").orEmpty()
            val colorRgb = parseColorRgb(tEl.childText("Color"))

            val gmEl = tEl.child("GeneralMidi")
            val midiConnEl = tEl.child("MidiConnection")
            // Files count channels from 0, the model from 1. Old GuitarCraft files count from 1; they are told by
            // their instrument set, which has no line count.
            val instrumentSetEl = tEl.child("InstrumentSet")
            val firstChannel = if (instrumentSetEl != null && instrumentSetEl.child("LineCount") == null) 0 else 1
            fun channel(name: String) = gmEl?.childText(name)?.toIntOrNull() ?: midiConnEl?.childText(name)?.toIntOrNull()
            val fileChannel = channel("PrimaryChannel") ?: idx
            val program = gmEl?.childText("Program")?.toIntOrNull() ?: 25

            val instRef = tEl.child("Instrument")?.attr("ref").orEmpty()
            val instSetType = instrumentSetEl?.childText("Type").orEmpty()
            val isPercussion = instRef.equals("drmkt", ignoreCase = true) ||
                instRef.contains("drum", ignoreCase = true) ||
                instRef.contains("perc", ignoreCase = true) ||
                instSetType.equals("drumKit", ignoreCase = true) ||
                instSetType.equals("percussion", ignoreCase = true) ||
                // The channel counts only when nothing names the instrument: melodic tracks may use any of them.
                (fileChannel == 9 && instRef.isEmpty() && instSetType.isEmpty())

            val staves = tEl.child("Staves")?.children("Staff").orEmpty()
            val staffCount = staves.size.coerceAtLeast(1)

            val trackProps = collectProperties(tEl.child("Properties"))
            val staffProps = collectProperties(staves.firstOrNull()?.child("Properties"))
            val props = trackProps + staffProps

            // Our drum tracks have their strings in GcTuning: Guitar Pro 8 crashes on a drum track with a tuning.
            val tuningPitches = parseIntList(props["Tuning"]?.childText("Pitches") ?: tEl.childText("GcTuning"))
            val stringsHighToLow = tuningPitches.reversed()
            val capo = props["CapoFret"]?.childText("Fret")?.toIntOrNull() ?: 0
            val fretCount = props["FretCount"]?.childText("Number")?.toIntOrNull() ?: 24

            val chordMap = mutableMapOf<String, String>()
            for (collName in listOf("DiagramWorkingSet", "ChordWorkingSet", "DiagramCollection", "ChordCollection")) {
                val items = props[collName]?.child("Items")?.children("Item").orEmpty()
                for (item in items) {
                    val id = item.attr("id") ?: continue
                    val itemName = item.attr("name") ?: item.childText("Name").orEmpty()
                    if (itemName.isNotEmpty()) chordMap[id] = itemName
                }
            }

            TrackMeta(
                track = Track(
                    index = idx,
                    name = name,
                    isPercussion = isPercussion,
                    strings = stringsHighToLow,
                    capo = capo,
                    fretCount = fretCount,
                    channel = fileChannel + firstChannel,
                    effectChannel = channel("SecondaryChannel")?.plus(firstChannel) ?: 2,
                    colorRgb = colorRgb,
                    lyrics = tEl.child("Lyrics")?.children("Line").orEmpty()
                        .map { LyricLine(it.childText("Offset")?.toIntOrNull()?.coerceAtLeast(0) ?: 0, it.child("Text")?.rawText.orEmpty().trimEnd()) },
                    fx = tEl.child("GcTrackFx")?.let { f ->
                        fun v(n: String) = f.attr(n)?.toFloatOrNull() ?: 0f
                        TrackFx(v("low"), v("mid"), v("high"), v("drive"), v("reverb"))
                    } ?: TrackFx(),
                    grandStaff = tEl.child("GcGrandStaff") != null || (staffCount == 2 && !isPercussion),
                ),
                staffCount = staffCount,
                program = program,
                chordMap = chordMap,
                isPiano = staves.isEmpty() && !isPercussion && (tEl.child("GcGrandStaff") != null || instRef.endsWith("-gs", ignoreCase = true)),
            )
        }
    }

    /** The lyrics lines of the track, where the beats hold other syllables than the text gives them, made from the beats. */
    private fun lyricsOnBeats(track: Track, syllables: Map<Pair<Int, Int>, List<String>>): List<LyricLine> =
        List(maxOf(track.lyrics.size, syllables.values.maxOfOrNull { it.size } ?: 0)) { i ->
            val line = track.lyrics.getOrNull(i) ?: LyricLine(0, "")
            val sung = syllables.mapValues { (_, lines) -> lines.getOrNull(i).orEmpty() }.filterValues { it.isNotEmpty() }
            if (sung.isEmpty() || sung == lyricSyllablesByBeat(track, line)) line else lyricLine(track, sung)
        }.filter { it.text.isNotBlank() }

    /** Puts the syllables of the first voice in [syllables], by beat and lyrics line. */
    private fun parseBar(
        mbIdx: Int,
        barEl: XmlElement?,
        meta: TrackMeta,
        voiceMap: Map<Int, XmlElement>,
        beatMap: Map<Int, XmlElement>,
        noteMap: Map<Int, XmlElement>,
        rhythmMap: Map<Int, XmlElement>,
        propertyAutomationPositions: MutableSet<Pair<Int, Int>>,
        syllables: MutableMap<Pair<Int, Int>, List<String>>?,
        leftOut: IntArray,
    ): Bar {
        if (barEl == null) return Bar(masterBarIndex = mbIdx)
        val voiceIds = parseIntList(barEl.childText("GcVoices") ?: barEl.childText("Voices")).filter { it >= 0 }
        val voices = voiceIds.mapIndexed { vIdx, vId ->
            val vEl = voiceMap[vId]
            val beatIds = parseIntList(vEl?.childText("Beats"))
            val beats = ArrayList<Beat>(beatIds.size)
            var graces = emptyList<Pair<Int, GraceNote>>()
            for (bId in beatIds) {
                val bEl = beatMap[bId] ?: continue
                val beat = parseBeat(
                    bEl = bEl,
                    meta = meta,
                    noteMap = noteMap,
                    rhythmMap = rhythmMap,
                    mbIdx = mbIdx,
                    beatIdx = beats.size,
                    propertyAutomationPositions = propertyAutomationPositions,
                )
                val graceEl = bEl.child("GraceNotes")
                if (graceEl != null) {
                    // Grace notes are a beat of their own here. The model has one a note: the last before it.
                    val onBeat = graceEl.text.equals("OnBeat", ignoreCase = true)
                    // The model has one grace note a note: one that another follows is left out.
                    leftOut[0] += graces.size
                    graces = beat.notes.map { it.string to GraceNote(it.fret, beat.duration, onBeat, isHopo = it.effects.hammerOnPullOff) }
                } else {
                    val lyrics = bEl.child("Lyrics")
                    if (vIdx == 0 && lyrics != null) syllables?.put(mbIdx to beats.size, lyrics.children("Line").map { it.text })
                    leftOut[0] += gracesWithoutNote(beat, graces)
                    beats.add(withGraceNotes(beat, graces))
                    graces = emptyList()
                }
            }
            leftOut[0] += graces.size
            Voice(beats = beats)
        }
        return Bar(masterBarIndex = mbIdx, voices = voices)
    }

    /** Puts each grace note (by string) on the note of its string, else on the first note. Our own GraceNote properties win. */
    private fun withGraceNotes(beat: Beat, graces: List<Pair<Int, GraceNote>>): Beat {
        if (graces.isEmpty() || beat.notes.isEmpty() || beat.notes.any { it.effects.graceNote != null }) return beat
        val notes = beat.notes.toMutableList()
        for ((string, grace) in graces) {
            val at = notes.indexOfFirst { it.string == string }.coerceAtLeast(0)
            notes[at] = notes[at].copy(effects = notes[at].effects.copy(graceNote = grace))
        }
        return beat.copy(notes = notes)
    }

    /** The grace notes that [withGraceNotes] has no note for. */
    private fun gracesWithoutNote(beat: Beat, graces: List<Pair<Int, GraceNote>>): Int {
        if (beat.notes.any { it.effects.graceNote != null }) return 0
        if (beat.notes.isEmpty()) return graces.size
        return graces.size - graces.map { (string, _) -> beat.notes.indexOfFirst { it.string == string }.coerceAtLeast(0) }.distinct().size
    }

    private fun parseBeat(
        bEl: XmlElement,
        meta: TrackMeta,
        noteMap: Map<Int, XmlElement>,
        rhythmMap: Map<Int, XmlElement>,
        mbIdx: Int,
        beatIdx: Int,
        propertyAutomationPositions: MutableSet<Pair<Int, Int>>,
    ): Beat {
        val rhythmId = bEl.child("Rhythm")?.attr("ref")?.toIntOrNull()
        val rhythmEl = rhythmId?.let { rhythmMap[it] }
        val duration = mapNoteValue(rhythmEl?.childText("NoteValue"))
        val dotCount = rhythmEl?.child("AugmentationDot")?.attr("count")?.toIntOrNull()
            ?: if (rhythmEl?.child("AugmentationDot") != null) 1 else 0
        val isDotted = dotCount == 1
        val isDoubleDotted = dotCount >= 2
        val tupletEl = rhythmEl?.child("PrimaryTuplet")
        val tuplet = if (tupletEl != null) {
            val num = tupletEl.attr("num")?.toIntOrNull()
            val den = tupletEl.attr("den")?.toIntOrNull()
            if (num != null && den != null && num > 0 && den > 0) Tuplet(num, den) else null
        } else {
            null
        }

        val dynamic = mapDynamic(bEl.childText("Dynamic"))
        val freeText = bEl.childText("FreeText")?.takeIf { it.isNotBlank() }
        val chordRaw = bEl.childText("Chord")?.trim()
        val chordName = chordRaw?.takeIf { it.isNotEmpty() }?.let { meta.chordMap[it] ?: it }

        val beatProps = collectProperties(bEl.child("Properties"))
        val brushText = beatProps["Brush"]?.childText("Direction")
            ?: beatProps["Brush"]?.children?.firstOrNull()?.text
        val brushDirection = when {
            brushText.equals("Down", ignoreCase = true) -> BrushDirection.DOWN
            brushText.equals("Up", ignoreCase = true) -> BrushDirection.UP
            else -> BrushDirection.NONE
        }
        val pickStrokeText = beatProps["PickStroke"]?.childText("Direction")
        val pickStroke = when {
            pickStrokeText.equals("Down", ignoreCase = true) -> PickStroke.DOWN
            pickStrokeText.equals("Up", ignoreCase = true) -> PickStroke.UP
            else -> PickStroke.NONE
        }
        val tremoloBar = parseTremoloBar(bEl, beatProps)
        val beatEffects = BeatEffects(
            vibrato = bEl.child("Vibrato") != null,
            fadeIn = bEl.childText("Fadding")?.equals("FadeIn", ignoreCase = true) == true,
            slap = beatProps.containsKey("Slapped"),
            pop = beatProps.containsKey("Popped"),
            tapping = beatProps.containsKey("Tapped"),
            brushDirection = brushDirection,
            arpeggio = beatProps.containsKey("Arpeggio"),
            tremoloBar = tremoloBar,
            hasRasgueado = beatProps.containsKey("Rasgueado"),
            pickStroke = pickStroke,
        )

        val beatAutoProp = beatProps["BeatAutomation"]
        val beatAutomation = if (beatAutoProp != null) {
            propertyAutomationPositions.add(mbIdx to beatIdx)
            val tempoBpm = beatAutoProp.childText("Tempo")?.toIntOrNull()
            val volume = beatAutoProp.childText("Volume")?.toIntOrNull()
            val balance = beatAutoProp.childText("Balance")?.toIntOrNull()
            if (tempoBpm != null || volume != null || balance != null) {
                BeatAutomation(tempoBpm = tempoBpm, volume = volume, balance = balance)
            } else {
                null
            }
        } else {
            null
        }

        val beatTremoloPicking = parseTremoloDuration(bEl.childText("Tremolo"))
        val noteIds = parseIntList(bEl.childText("GcNotes") ?: bEl.childText("Notes"))
        val stringCount = meta.track.strings.size
        val notes = noteIds.mapNotNull { nId ->
            noteMap[nId]?.let { parseNote(it, stringCount, dynamic, beatTremoloPicking) }
        }

        return Beat(
            duration = duration,
            isDotted = isDotted,
            isDoubleDotted = isDoubleDotted,
            tuplet = tuplet,
            isRest = notes.isEmpty(),
            isEmpty = false,
            text = freeText,
            chordName = chordName,
            dynamic = dynamic,
            notes = notes,
            effects = beatEffects,
            automation = beatAutomation,
        )
    }

    /** Our own properties with every point: `position,value,vibrato;…`. */
    private fun parsePoints(property: XmlElement?): List<BendPoint> =
        property?.childText("Points").orEmpty().split(';').mapNotNull { token ->
            val parts = token.trim().split(',')
            val position = parts[0].toIntOrNull() ?: return@mapNotNull null
            val value = parts.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
            BendPoint(position, value, vibrato = parts.getOrNull(2)?.toIntOrNull() == 1)
        }

    /** Offsets go from 0 to 100, unlike the 0 to 60 of GP3 to GP5, and the bend stays at its last value. */
    private fun parseBend(props: Map<String, XmlElement>): List<BendPoint> {
        if ("Bended" !in props) return emptyList()
        parsePoints(props["GcBendPoints"]).takeIf { it.isNotEmpty() }?.let { return it }
        fun number(name: String) = props["Bend$name"]?.childText("Float")?.toDoubleOrNull()?.roundToInt()
        val start = BendPoint(number("OriginOffset") ?: 0, number("OriginValue") ?: 0)
        val end = BendPoint(number("DestinationOffset") ?: 100, number("DestinationValue") ?: 0)
        val middle = number("MiddleValue")?.let { value ->
            listOfNotNull(number("MiddleOffset1"), number("MiddleOffset2")).distinct().map { BendPoint(it, value) }
        }.orEmpty()
        // Older GuitarCraft files have the points as the model has them. They are told by an origin offset written "0.0".
        if (props["BendOriginOffset"]?.childText("Float")?.endsWith(".0") == true) return listOf(start) + middle + end
        if ("BendOriginValue" !in props && "BendDestinationValue" !in props) return emptyList()
        // A middle at or past the end is a default that is not part of the curve.
        val points = listOf(start) + middle.filter { it.position < end.position } + end
        // Without a point past 60 the positions would count as 0 to 60.
        return if (points.all { it.position <= 60 }) points + BendPoint(100, end.value) else points
    }

    private fun parseTremoloBar(bEl: XmlElement, beatProps: Map<String, XmlElement>): List<BendPoint> {
        parsePoints(beatProps["WhammyBarPoints"]).takeIf { it.isNotEmpty() }?.let { return it }

        val whammyEl = bEl.child("Whammy")
        if (whammyEl != null) {
            val originPos = whammyEl.attr("originOffset")?.toDoubleOrNull()?.roundToInt() ?: 0
            val originVal = whammyEl.attr("originValue")?.toDoubleOrNull()?.roundToInt() ?: 0
            val midPos1 = whammyEl.attr("middleOffset1")?.toDoubleOrNull()?.roundToInt()
            val midPos2 = whammyEl.attr("middleOffset2")?.toDoubleOrNull()?.roundToInt()
            val midVal = whammyEl.attr("middleValue")?.toDoubleOrNull()?.roundToInt()
            val destPos = whammyEl.attr("destinationOffset")?.toDoubleOrNull()?.roundToInt() ?: 100
            val destVal = whammyEl.attr("destinationValue")?.toDoubleOrNull()?.roundToInt() ?: 0
            return buildList {
                add(BendPoint(originPos, originVal))
                if (midVal != null && midPos1 != null) add(BendPoint(midPos1, midVal))
                if (midVal != null && midPos2 != null && midPos2 != midPos1) add(BendPoint(midPos2, midVal))
                add(BendPoint(destPos, destVal))
            }
        }

        if (beatProps.containsKey("WhammyBar") ||
            beatProps.containsKey("WhammyBarOriginValue") ||
            beatProps.containsKey("WhammyBarDestinationValue")
        ) {
            val originPos = beatProps["WhammyBarOriginOffset"]?.childText("Float")?.toDoubleOrNull()?.roundToInt() ?: 0
            val originVal = beatProps["WhammyBarOriginValue"]?.childText("Float")?.toDoubleOrNull()?.roundToInt() ?: 0
            val midPos1 = beatProps["WhammyBarMiddleOffset1"]?.childText("Float")?.toDoubleOrNull()?.roundToInt()
            val midPos2 = beatProps["WhammyBarMiddleOffset2"]?.childText("Float")?.toDoubleOrNull()?.roundToInt()
            val midVal = beatProps["WhammyBarMiddleValue"]?.childText("Float")?.toDoubleOrNull()?.roundToInt()
            val destPos = beatProps["WhammyBarDestinationOffset"]?.childText("Float")?.toDoubleOrNull()?.roundToInt() ?: 100
            val destVal = beatProps["WhammyBarDestinationValue"]?.childText("Float")?.toDoubleOrNull()?.roundToInt() ?: 0
            return buildList {
                add(BendPoint(originPos, originVal))
                if (midVal != null && midPos1 != null) add(BendPoint(midPos1, midVal))
                if (midVal != null && midPos2 != null && midPos2 != midPos1) add(BendPoint(midPos2, midVal))
                add(BendPoint(destPos, destVal))
            }
        }

        return emptyList()
    }

    private fun parseNote(
        nEl: XmlElement,
        stringCount: Int,
        beatDynamic: Int,
        beatTremoloPicking: Duration?,
    ): Note {
        val props = collectProperties(nEl.child("Properties"))
        // The string and the drum key or fret of our own files.
        val gcPosition = nEl.child("GcDrum") ?: nEl.child("GcFret")
        val gpifString = props["String"]?.childText("String")?.toIntOrNull() ?: 0
        // Wind and keyboard notes have a pitch in place of a string and fret: the octave from MIDI key 0 and the step in it.
        val octave = props["Octave"]?.childText("Number")?.toIntOrNull()
        val step = props["Tone"]?.childText("Step")?.toIntOrNull()
        val pitch = if (octave != null && step != null && gcPosition == null && listOf("String", "Fret", "Element").none { it in props }) {
            (octave.coerceIn(0, 10) * 12 + step.coerceIn(0, 11)).coerceAtMost(127)
        } else {
            null
        }
        val stringNumber = if (pitch != null) GpifPitches.PITCH_ONLY else gcPosition?.attr("string")?.toIntOrNull()?.coerceIn(1, if (stringCount > 0) stringCount else Int.MAX_VALUE)
            ?: if (stringCount > 0) {
                (stringCount - gpifString).coerceIn(1, stringCount)
            } else {
                gpifString + 1
            }
        val fret = (gcPosition?.attr("key") ?: gcPosition?.attr("fret"))?.toIntOrNull()
            ?: props["Fret"]?.childText("Fret")?.toIntOrNull()
            ?: props["Element"]?.childText("Element")?.toIntOrNull()?.let { element ->
                GpifDrums.keyOf(element, props["Variation"]?.childText("Variation")?.toIntOrNull() ?: 0)
            }
            ?: pitch
            ?: 0

        val tieEl = nEl.child("Tie")
        val isTied = tieEl?.attr("destination")?.equals("true", ignoreCase = true) == true
        val isDead = props.containsKey("Muted")
        val isGhost = nEl.child("AntiAccent") != null

        val accentMask = nEl.childText("Accent")?.toIntOrNull() ?: 0
        val slideMask = props["Slide"]?.childText("Flags")?.toIntOrNull() ?: 0
        val slideTypes = buildSet {
            if ((slideMask and 0x01) != 0) add(SlideType.SHIFT)
            if ((slideMask and 0x02) != 0) add(SlideType.LEGATO)
            if ((slideMask and 0x04) != 0) add(SlideType.OUT_DOWN)
            if ((slideMask and 0x08) != 0) add(SlideType.OUT_UP)
            if ((slideMask and 0x10) != 0) add(SlideType.IN_BELOW)
            if ((slideMask and 0x20) != 0) add(SlideType.IN_ABOVE)
        }

        val bendPoints = parseBend(props)

        val harmonic = when (props["HarmonicType"]?.childText("HType")) {
            "Natural" -> HarmonicType.NATURAL
            "Artificial" -> HarmonicType.ARTIFICIAL
            "Tap" -> HarmonicType.TAPPED
            "Pinch" -> HarmonicType.PINCH
            "Semi" -> HarmonicType.SEMI
            else -> null
        }

        val trillFret = props["Trill"]?.childText("Fret")?.toIntOrNull()
        val tremoloPicking = props["TremoloPicking"]?.childText("NoteValue")
            ?.let { parseTremoloDuration(it) ?: mapNoteValue(it) }
            ?: beatTremoloPicking

        val graceEl = props["GraceNote"]
        val graceNote = if (graceEl != null) {
            val graceFret = graceEl.childText("Fret")?.toIntOrNull() ?: 0
            val graceDurText = graceEl.childText("Duration")
            val graceDuration = if (graceDurText != null) {
                val gpVal = graceDurText.toIntOrNull()
                if (gpVal != null) Duration.fromGpValue(gpVal) else mapNoteValue(graceDurText)
            } else {
                Duration.SIXTEENTH
            }
            GraceNote(
                fret = graceFret,
                duration = graceDuration,
                onBeat = graceEl.childText("OnBeat")?.equals("true", ignoreCase = true) == true,
                isSlide = graceEl.childText("Slide")?.equals("true", ignoreCase = true) == true,
                isHopo = graceEl.childText("Hopo")?.equals("true", ignoreCase = true) == true,
            )
        } else {
            null
        }

        val leftFinger = when (nEl.childText("LeftFingering")?.trim()?.lowercase()) {
            "open" -> null
            "p", "t", "thumb" -> LeftHandFinger.THUMB
            "i", "1", "index" -> LeftHandFinger.INDEX
            "m", "2", "middle" -> LeftHandFinger.MIDDLE
            "a", "3", "ring" -> LeftHandFinger.RING
            "c", "4", "pinky" -> LeftHandFinger.PINKY
            else -> null
        }
        val rightFinger = when (nEl.childText("RightFingering")?.trim()?.lowercase()) {
            "p", "thumb" -> RightHandFinger.P
            "i", "index" -> RightHandFinger.I
            "m", "middle" -> RightHandFinger.M
            "a", "ring" -> RightHandFinger.A
            "c", "pinky" -> RightHandFinger.C
            else -> null
        }

        val effects = NoteEffects(
            bendPoints = bendPoints,
            slideTypes = slideTypes,
            harmonic = harmonic,
            vibrato = nEl.child("Vibrato") != null,
            palmMute = props.containsKey("PalmMuted"),
            letRing = nEl.child("LetRing") != null,
            hammerOnPullOff = props.containsKey("HopoOrigin"),
            staccato = (accentMask and 0x01) != 0,
            accent = (accentMask and 0x08) != 0,
            heavyAccent = (accentMask and 0x04) != 0,
            trillFret = trillFret,
            tremoloPicking = tremoloPicking,
            graceNote = graceNote,
            leftFinger = leftFinger,
            rightFinger = rightFinger,
        )

        return Note(
            string = stringNumber,
            fret = fret,
            isTied = isTied,
            isDead = isDead,
            isGhost = isGhost,
            dynamic = beatDynamic,
            effects = effects,
            forcedAccidental = when (nEl.childText("Accidental")?.trim()?.lowercase()) {
                "sharp", "#" -> ForcedAccidental.SHARP
                "flat", "b" -> ForcedAccidental.FLAT
                "natural", "n" -> ForcedAccidental.NATURAL
                else -> ForcedAccidental.NONE
            },
        )
    }

    private fun indexById(container: XmlElement?, childName: String): Map<Int, XmlElement> {
        if (container == null) return emptyMap()
        val map = HashMap<Int, XmlElement>()
        for (el in container.children(childName)) {
            val id = el.attr("id")?.toIntOrNull() ?: continue
            map[id] = el
        }
        return map
    }

    private fun collectProperties(propsEl: XmlElement?): Map<String, XmlElement> {
        if (propsEl == null) return emptyMap()
        val map = HashMap<String, XmlElement>()
        for (prop in propsEl.children("Property")) {
            val name = prop.attr("name") ?: continue
            map[name] = prop
        }
        return map
    }

    private fun parseIntList(text: String?): List<Int> {
        if (text.isNullOrBlank()) return emptyList()
        return text.trim().split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }
    }

    private fun parseColorRgb(text: String?): Int {
        val parts = parseIntList(text)
        if (parts.size < 3) return 0
        return ((parts[0] and 0xFF) shl 16) or ((parts[1] and 0xFF) shl 8) or (parts[2] and 0xFF)
    }

    private fun parseTremoloDuration(text: String?): Duration? = when (text?.trim()) {
        "1/8", "Eighth" -> Duration.EIGHTH
        "1/16", "16th" -> Duration.SIXTEENTH
        "1/32", "32nd" -> Duration.THIRTY_SECOND
        "1/64", "64th" -> Duration.SIXTY_FOURTH
        "1/4", "Quarter" -> Duration.QUARTER
        "1/2", "Half" -> Duration.HALF
        "1/1", "Whole" -> Duration.WHOLE
        else -> null
    }

    private fun mapNoteValue(value: String?): Duration = when (value) {
        "Whole" -> Duration.WHOLE
        "Half" -> Duration.HALF
        "Quarter" -> Duration.QUARTER
        "Eighth" -> Duration.EIGHTH
        "16th" -> Duration.SIXTEENTH
        "32nd" -> Duration.THIRTY_SECOND
        "64th" -> Duration.SIXTY_FOURTH
        else -> Duration.QUARTER
    }

    private fun mapDynamic(value: String?): Int = when (value) {
        "PPP" -> 15
        "PP" -> 31
        "P" -> 47
        "MP" -> 63
        "MF" -> 79
        "F" -> 95
        "FF" -> 111
        "FFF" -> 127
        else -> 95
    }
}
