package com.guitarcraft.io.gpif

import com.guitarcraft.io.xml.SimpleXmlParser
import com.guitarcraft.io.xml.XmlElement
import com.guitarcraft.model.*
import kotlin.math.roundToInt

data class GpifReadResult(
    val score: Score,
    val gpRevision: String,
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

        val tracksMeta = parseTracksMeta(root.child("Tracks"))
        val barMap = indexById(root.child("Bars"), "Bar")
        val voiceMap = indexById(root.child("Voices"), "Voice")
        val beatMap = indexById(root.child("Beats"), "Beat")
        val noteMap = indexById(root.child("Notes"), "Note")
        val rhythmMap = indexById(root.child("Rhythms"), "Rhythm")

        val trackBars = List(tracksMeta.size) { mutableListOf<Bar>() }
        val masterBars = mutableListOf<MasterBar>()

        val masterBarEls = root.child("MasterBars")?.children("MasterBar").orEmpty()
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

            val isDoubleBar = mbEl.child("DoubleBar") != null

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

            masterBars.add(
                MasterBar(
                    index = mbIdx,
                    timeSignature = timeSig,
                    keySignature = keySig,
                    isRepeatStart = isRepeatStart,
                    repeatCount = repeatCount,
                    alternateEndingMask = altMask,
                    isDoubleBar = isDoubleBar,
                    marker = marker,
                    tripletFeel = tripletFeel,
                ),
            )

            val barIds = parseIntList(mbEl.childText("Bars"))
            var barCursor = 0
            for (tIdx in tracksMeta.indices) {
                val meta = tracksMeta[tIdx]
                val barId = barIds.getOrNull(barCursor)
                barCursor += meta.staffCount
                val barEl = if (barId != null && barId >= 0) barMap[barId] else null
                trackBars[tIdx].add(
                    parseBar(
                        mbIdx = mbIdx,
                        barEl = barEl,
                        meta = meta,
                        voiceMap = voiceMap,
                        beatMap = beatMap,
                        noteMap = noteMap,
                        rhythmMap = rhythmMap,
                    ),
                )
            }
        }

        val tracks = tracksMeta.mapIndexed { idx, meta ->
            meta.track.copy(bars = trackBars[idx])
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
        return GpifReadResult(score = score, gpRevision = gpRevision)
    }

    private data class TrackMeta(
        val track: Track,
        val staffCount: Int,
        val program: Int,
        val chordMap: Map<String, String>,
    )

    private fun parseInitialTempo(masterTrackEl: XmlElement?): Int {
        val automations = masterTrackEl?.child("Automations")?.children("Automation").orEmpty()
        val tempoAutos = automations.filter { it.childText("Type") == "Tempo" }
        val first = tempoAutos.minWithOrNull(
            compareBy(
                { it.childText("Bar")?.toIntOrNull() ?: Int.MAX_VALUE },
                { it.childText("Position")?.toDoubleOrNull() ?: Double.MAX_VALUE },
            ),
        ) ?: return 120

        val parts = first.childText("Value").orEmpty().trim().split(Regex("\\s+"))
        val rawBpm = parts.getOrNull(0)?.toDoubleOrNull() ?: return 120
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

    private fun parseTracksMeta(tracksEl: XmlElement?): List<TrackMeta> {
        val trackEls = tracksEl?.children("Track").orEmpty()
        return trackEls.mapIndexed { idx, tEl ->
            val name = tEl.childText("Name").orEmpty()
            val colorRgb = parseColorRgb(tEl.childText("Color"))

            val gmEl = tEl.child("GeneralMidi")
            val midiConnEl = tEl.child("MidiConnection")
            val channel = gmEl?.childText("PrimaryChannel")?.toIntOrNull()
                ?: midiConnEl?.childText("PrimaryChannel")?.toIntOrNull()
                ?: idx
            val program = gmEl?.childText("Program")?.toIntOrNull() ?: 25

            val instRef = tEl.child("Instrument")?.attr("ref").orEmpty()
            val instSetType = tEl.child("InstrumentSet")?.childText("Type").orEmpty()
            val isPercussion = instRef.equals("drmkt", ignoreCase = true) ||
                instRef.contains("drum", ignoreCase = true) ||
                instRef.contains("perc", ignoreCase = true) ||
                instSetType.equals("drumKit", ignoreCase = true) ||
                instSetType.equals("percussion", ignoreCase = true) ||
                channel == 9

            val staves = tEl.child("Staves")?.children("Staff").orEmpty()
            val staffCount = staves.size.coerceAtLeast(1)

            val trackProps = collectProperties(tEl.child("Properties"))
            val staffProps = collectProperties(staves.firstOrNull()?.child("Properties"))
            val props = trackProps + staffProps

            val tuningPitches = parseIntList(props["Tuning"]?.childText("Pitches"))
            val stringsHighToLow = tuningPitches.reversed()
            val capo = props["CapoFret"]?.childText("Fret")?.toIntOrNull() ?: 0
            val fretCount = props["FretCount"]?.childText("Number")?.toIntOrNull() ?: 24

            val chordMap = mutableMapOf<String, String>()
            for (collName in listOf("DiagramCollection", "ChordCollection")) {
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
                    channel = channel,
                    colorRgb = colorRgb,
                ),
                staffCount = staffCount,
                program = program,
                chordMap = chordMap,
            )
        }
    }

    private fun parseBar(
        mbIdx: Int,
        barEl: XmlElement?,
        meta: TrackMeta,
        voiceMap: Map<Int, XmlElement>,
        beatMap: Map<Int, XmlElement>,
        noteMap: Map<Int, XmlElement>,
        rhythmMap: Map<Int, XmlElement>,
    ): Bar {
        if (barEl == null) return Bar(masterBarIndex = mbIdx)
        val voiceIds = parseIntList(barEl.childText("Voices")).filter { it >= 0 }.take(4)
        val voices = voiceIds.map { vId ->
            val vEl = voiceMap[vId]
            val beatIds = parseIntList(vEl?.childText("Beats"))
            val beats = beatIds.mapNotNull { bId ->
                beatMap[bId]?.let { parseBeat(it, meta, noteMap, rhythmMap) }
            }
            Voice(beats = beats)
        }
        return Bar(masterBarIndex = mbIdx, voices = voices)
    }

    private fun parseBeat(
        bEl: XmlElement,
        meta: TrackMeta,
        noteMap: Map<Int, XmlElement>,
        rhythmMap: Map<Int, XmlElement>,
    ): Beat {
        val rhythmId = bEl.child("Rhythm")?.attr("ref")?.toIntOrNull()
        val rhythmEl = rhythmId?.let { rhythmMap[it] }
        val duration = mapNoteValue(rhythmEl?.childText("NoteValue"))
        val dotCount = rhythmEl?.child("AugmentationDot")?.attr("count")?.toIntOrNull()
            ?: if (rhythmEl?.child("AugmentationDot") != null) 1 else 0
        val isDotted = dotCount >= 1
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
        val beatEffects = BeatEffects(
            fadeIn = bEl.childText("Fadding")?.equals("FadeIn", ignoreCase = true) == true,
            slap = beatProps.containsKey("Slapped"),
            pop = beatProps.containsKey("Popped"),
            brushDirection = brushDirection,
            arpeggio = beatProps.containsKey("Arpeggio"),
            hasRasgueado = beatProps.containsKey("Rasgueado"),
            pickStroke = pickStroke,
        )

        val noteIds = parseIntList(bEl.childText("Notes"))
        val stringCount = meta.track.strings.size
        val notes = noteIds.mapNotNull { nId ->
            noteMap[nId]?.let { parseNote(it, stringCount, dynamic) }
        }

        return Beat(
            duration = duration,
            isDotted = isDotted,
            tuplet = tuplet,
            isRest = notes.isEmpty(),
            isEmpty = false,
            text = freeText,
            chordName = chordName,
            dynamic = dynamic,
            notes = notes,
            effects = beatEffects,
        )
    }

    private fun parseNote(nEl: XmlElement, stringCount: Int, beatDynamic: Int): Note {
        val props = collectProperties(nEl.child("Properties"))
        val gpifString = props["String"]?.childText("String")?.toIntOrNull() ?: 0
        val stringNumber = if (stringCount > 0) {
            (stringCount - gpifString).coerceIn(1, stringCount)
        } else {
            gpifString + 1
        }
        val fret = props["Fret"]?.childText("Fret")?.toIntOrNull()
            ?: props["Element"]?.childText("Element")?.toIntOrNull()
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

        val bendPoints = if (props.containsKey("Bended")) {
            val originPos = props["BendOriginOffset"]?.childText("Float")?.toDoubleOrNull()?.roundToInt() ?: 0
            val originVal = props["BendOriginValue"]?.childText("Float")?.toDoubleOrNull()?.roundToInt() ?: 0
            val midPos1 = props["BendMiddleOffset1"]?.childText("Float")?.toDoubleOrNull()?.roundToInt()
            val midPos2 = props["BendMiddleOffset2"]?.childText("Float")?.toDoubleOrNull()?.roundToInt()
            val midVal = props["BendMiddleValue"]?.childText("Float")?.toDoubleOrNull()?.roundToInt()
            val destPos = props["BendDestinationOffset"]?.childText("Float")?.toDoubleOrNull()?.roundToInt() ?: 100
            val destVal = props["BendDestinationValue"]?.childText("Float")?.toDoubleOrNull()?.roundToInt() ?: 0
            buildList {
                add(BendPoint(originPos, originVal))
                if (midVal != null && midPos1 != null) add(BendPoint(midPos1, midVal))
                if (midVal != null && midPos2 != null && midPos2 != midPos1) add(BendPoint(midPos2, midVal))
                add(BendPoint(destPos, destVal))
            }
        } else {
            emptyList()
        }

        val harmonic = when (props["HarmonicType"]?.childText("HType")) {
            "Natural" -> HarmonicType.NATURAL
            "Artificial" -> HarmonicType.ARTIFICIAL
            "Tap" -> HarmonicType.TAPPED
            "Pinch" -> HarmonicType.PINCH
            "Semi" -> HarmonicType.SEMI
            else -> null
        }

        val trillFret = props["Trill"]?.childText("Fret")?.toIntOrNull()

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
        )

        return Note(
            string = stringNumber,
            fret = fret,
            isTied = isTied,
            isDead = isDead,
            isGhost = isGhost,
            dynamic = beatDynamic,
            effects = effects,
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
