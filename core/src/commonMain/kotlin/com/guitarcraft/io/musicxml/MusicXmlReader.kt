package com.guitarcraft.io.musicxml

import com.guitarcraft.io.LoadedScore
import com.guitarcraft.io.gp7.readZipEntry
import com.guitarcraft.io.xml.SimpleXmlParser
import com.guitarcraft.io.xml.XmlElement
import com.guitarcraft.model.*
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Clean-room, pure-Kotlin MusicXML (`<score-partwise>`) and compressed `.mxl` reader.
 */
class MusicXmlReader {

    fun read(bytes: ByteArray): Score = readCounted(bytes).score

    fun readCounted(bytes: ByteArray): LoadedScore {
        val text = decodeUtf8StrippingBom(bytes)
        val root = SimpleXmlParser.parse(text)
        require(root.name == "score-partwise") {
            "Expected <score-partwise> root element, got <${root.name}>"
        }
        val score = parseScorePartwise(root)
        return LoadedScore(score, notesLeftOut(root, score))
    }

    /** The `<note>`s that are not rests, less the notes and grace notes of the score. */
    private fun notesLeftOut(root: XmlElement, score: Score): Int {
        val measures = root.children("part").flatMap { it.children("measure") }
        val written = measures.sumOf { measure -> measure.children("note").count { it.child("rest") == null } }
        val beats = score.tracks.flatMap { it.bars }.flatMap { it.voices }.flatMap { it.beats }
        val kept = beats.sumOf { beat -> beat.notes.sumOf { if (it.effects.graceNote == null) 1.toInt() else 2 } }
        return (written - kept).coerceAtLeast(0)
    }

    fun readMxl(zipBytes: ByteArray): Score = readMxlCounted(zipBytes).score

    fun readMxlCounted(zipBytes: ByteArray): LoadedScore {
        val containerBytes = readZipEntry(zipBytes, "META-INF/container.xml")
        val rootPath = if (containerBytes != null) {
            extractRootfilePath(containerBytes)
        } else {
            null
        }

        val candidates = buildList {
            if (!rootPath.isNullOrBlank()) {
                add(rootPath)
                if (rootPath.startsWith('/')) add(rootPath.removePrefix("/"))
            }
            add("score.xml")
            add("musicxml.xml")
        }

        for (candidate in candidates) {
            val entryBytes = readZipEntry(zipBytes, candidate)
            if (entryBytes != null) {
                return readCounted(entryBytes)
            }
        }
        error("No MusicXML rootfile found in .mxl archive (tried ${candidates.joinToString()})")
    }

    private fun extractRootfilePath(containerBytes: ByteArray): String? {
        val doc = SimpleXmlParser.parse(decodeUtf8StrippingBom(containerBytes))
        val rootfiles = doc.child("rootfiles")
        val rootfile = rootfiles?.child("rootfile") ?: findFirstDescendant(doc, "rootfile")
        return rootfile?.attr("full-path")?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun findFirstDescendant(el: XmlElement, name: String): XmlElement? {
        for (child in el.children) {
            if (child.name == name) return child
            val found = findFirstDescendant(child, name)
            if (found != null) return found
        }
        return null
    }

    private data class PartHeader(
        val id: String,
        val name: String,
        val channel: Int,
        val program: Int,
        val volume: Int,
        val balance: Int,
        val isPercussion: Boolean,
    )

    private data class MeasureMeta(
        val timeSignature: TimeSignature,
        val keySignature: Int,
        val isRepeatStart: Boolean,
        val repeatCount: Int,
        val alternateEndingMask: Int,
        val isDoubleBar: Boolean,
        val marker: Marker?,
        val initialTempo: Int?,
        val directions: Set<BarDirection> = emptySet(),
        val isFreeTime: Boolean = false,
        val isAnacrusis: Boolean = false,
        val barline: BarlineStyle = BarlineStyle.NORMAL,
    )

    private data class ParsedPart(
        val track: Track,
        val midiChannel: MidiChannel,
        val measureMetas: List<MeasureMeta>,
    )

    private data class PartState(
        var divisions: Int = 1,
        var timeSignature: TimeSignature = TimeSignature(4, 4),
        var isFreeTime: Boolean = false,
        var keySignature: Int = 0,
        var strings: List<Int> = emptyList(),
        var hasExplicitTuning: Boolean = false,
        /** The strings of a part that does not tell its own. */
        val defaultStrings: List<Int>,
        /** Whether a note names its string or fret. */
        var hasTab: Boolean = false,
        /** Whether a note does not fit on the strings at its own pitch. */
        var hasMisfit: Boolean = false,
        var capo: Int = 0,
        var isPercussion: Boolean,
        var transposeSemitones: Int = 0,
        var currentDynamic: Int = 95,
        var activeEndingMask: Int = 0,
        var lastUsedString: Int? = null,
        var staves: Int = 1,
        var grandStaff: Boolean = false,
        var hasMultiStaffNotes: Boolean = false,
        /** Alter set earlier in the current measure, keyed by step+octave. */
        val measureAlters: MutableMap<String, Int> = HashMap(),
    )

    private fun parseScorePartwise(root: XmlElement): Score {
        val workTitle = root.child("work")?.childText("work-title")?.trim().orEmpty()
        val movementTitle = root.childText("movement-title")?.trim().orEmpty()
        val title = workTitle.ifEmpty { movementTitle }
        val subtitle = if (workTitle.isNotEmpty()) movementTitle else ""

        val identification = root.child("identification")
        val creators = identification?.children("creator").orEmpty()
        var artist = ""
        var words = ""
        var music = ""
        var tabAuthor = ""
        for (creator in creators) {
            val type = creator.attr("type")?.trim()?.lowercase().orEmpty()
            val value = creator.text.trim()
            if (value.isEmpty()) continue
            when (type) {
                "composer" -> if (music.isEmpty()) music = value
                "lyricist" -> if (words.isEmpty()) words = value
                "arranger" -> if (tabAuthor.isEmpty()) tabAuthor = value
                "artist", "performer" -> if (artist.isEmpty()) artist = value
            }
        }
        val copyright = identification?.childText("rights")?.trim().orEmpty()

        val partHeaders = parsePartList(root.child("part-list"))
        val headerById = partHeaders.associateBy { it.id }

        val partEls = root.children("part")
        val parsedParts = partEls.mapIndexed { idx, partEl ->
            val partId = partEl.attr("id").orEmpty()
            val header = headerById[partId] ?: partHeaders.getOrNull(idx) ?: PartHeader(
                id = partId.ifEmpty { "P${idx + 1}" },
                name = "Track ${idx + 1}",
                channel = ((idx % 15) + 1).let { if (it >= 10) it + 1 else it },
                program = 25,
                volume = 100,
                balance = 64,
                isPercussion = false,
            )
            parsePart(idx, partEl, header)
        }

        val measureCount = parsedParts.maxOfOrNull { it.measureMetas.size } ?: 0
        val masterBars = ArrayList<MasterBar>(measureCount)
        var detectedTempo: Int? = null

        for (mbIdx in 0 until measureCount) {
            var timeSig = TimeSignature(4, 4)
            var keySig = 0
            var isRepeatStart = false
            var repeatCount = 0
            var altMask = 0
            var isDoubleBar = false
            var isFreeTime = false
            var isAnacrusis = false
            var barline = BarlineStyle.NORMAL
            var marker: Marker? = null
            var foundTimeOrKey = false
            val directions = linkedSetOf<BarDirection>()

            for (part in parsedParts) {
                val meta = part.measureMetas.getOrNull(mbIdx) ?: continue
                if (!foundTimeOrKey) {
                    timeSig = meta.timeSignature
                    keySig = meta.keySignature
                    foundTimeOrKey = true
                }
                if (meta.isRepeatStart) isRepeatStart = true
                if (meta.repeatCount > repeatCount) repeatCount = meta.repeatCount
                altMask = altMask or meta.alternateEndingMask
                if (meta.isDoubleBar) isDoubleBar = true
                if (meta.isFreeTime) isFreeTime = true
                if (meta.isAnacrusis) isAnacrusis = true
                if (barline == BarlineStyle.NORMAL) barline = meta.barline
                directions.addAll(meta.directions)
                if (marker == null && meta.marker != null) marker = meta.marker
                if (detectedTempo == null && meta.initialTempo != null) {
                    detectedTempo = meta.initialTempo
                }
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
                    isFreeTime = isFreeTime,
                    isAnacrusis = isAnacrusis,
                    barline = barline,
                    marker = marker,
                    directions = directions,
                ),
            )
        }

        val tracks = parsedParts.map { part ->
            if (part.track.bars.size < measureCount) {
                val paddedBars = part.track.bars.toMutableList()
                for (mbIdx in paddedBars.size until measureCount) {
                    paddedBars.add(Bar(masterBarIndex = mbIdx))
                }
                part.track.copy(bars = paddedBars)
            } else {
                part.track
            }
        }
        val midiChannels = parsedParts.map { it.midiChannel }

        return Score(
            title = title,
            subtitle = subtitle,
            artist = artist,
            words = words,
            music = music,
            copyright = copyright,
            tabAuthor = tabAuthor,
            tempo = (detectedTempo ?: 120).coerceIn(20, 400),
            masterBars = masterBars,
            tracks = tracks,
            midiChannels = midiChannels,
        )
    }

    private fun parsePartList(partListEl: XmlElement?): List<PartHeader> {
        if (partListEl == null) return emptyList()
        val result = mutableListOf<PartHeader>()
        for ((idx, spEl) in partListEl.children("score-part").withIndex()) {
            val id = spEl.attr("id").orEmpty()
            val name = spEl.childText("part-name")?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: spEl.childText("part-abbreviation")?.trim()?.takeIf { it.isNotEmpty() }
                ?: "Track ${idx + 1}"

            val midiInst = spEl.child("midi-instrument")
            val midiChannel = midiInst?.childText("midi-channel")?.trim()?.toIntOrNull()
            val midiProgram = midiInst?.childText("midi-program")?.trim()?.toIntOrNull()
            val volumePercent = midiInst?.childText("volume")?.trim()?.toDoubleOrNull()
            val panDeg = midiInst?.childText("pan")?.trim()?.toDoubleOrNull()
            val hasUnpitched = midiInst?.child("midi-unpitched") != null

            val isPercussion = midiChannel == 10 || hasUnpitched
            val channel = midiChannel?.coerceIn(1, 16)
                ?: if (isPercussion) 10 else ((idx % 15) + 1).let { if (it >= 10) it + 1 else it }
            val program = if (midiProgram != null) {
                (midiProgram - 1).coerceIn(0, 127)
            } else {
                25
            }
            val volume = if (volumePercent != null) {
                (volumePercent * 127.0 / 100.0).roundToInt().coerceIn(0, 127)
            } else {
                100
            }
            val balance = if (panDeg != null) {
                (64.0 + panDeg * 63.0 / 90.0).roundToInt().coerceIn(0, 127)
            } else {
                64
            }

            result.add(
                PartHeader(
                    id = id,
                    name = name,
                    channel = channel,
                    program = program,
                    volume = volume,
                    balance = balance,
                    isPercussion = isPercussion,
                ),
            )
        }
        return result
    }

    /** A part without a tuning or tab gets the first of our tunings that takes all its notes at their pitch. */
    private fun parsePart(trackIndex: Int, partEl: XmlElement, header: PartHeader): ParsedPart {
        for (strings in listOf(DEFAULT_GUITAR_STRINGS, BASS_STRINGS)) {
            val state = PartState(isPercussion = header.isPercussion, defaultStrings = strings)
            val part = parsePart(trackIndex, partEl, header, state)
            if (!state.hasMisfit || state.hasTab || state.hasExplicitTuning || state.isPercussion) return part
        }
        return parsePart(trackIndex, partEl, header, PartState(isPercussion = header.isPercussion, defaultStrings = WIDE_STRINGS))
    }

    private fun parsePart(trackIndex: Int, partEl: XmlElement, header: PartHeader, state: PartState): ParsedPart {
        val measureEls = partEl.children("measure")
        val bars = ArrayList<Bar>(measureEls.size)
        val metas = ArrayList<MeasureMeta>(measureEls.size)

        for ((mbIdx, measureEl) in measureEls.withIndex()) {
            val (bar, meta) = parseMeasure(mbIdx, measureEl, state)
            bars.add(bar)
            metas.add(meta)
        }

        val finalStrings = when {
            state.hasExplicitTuning -> state.strings
            state.isPercussion -> emptyList()
            else -> state.defaultStrings
        }

        val track = Track(
            index = trackIndex,
            name = header.name,
            isPercussion = state.isPercussion,
            strings = finalStrings,
            capo = state.capo,
            channel = if (state.isPercussion) 10 else header.channel,
            bars = bars,
            lyrics = parseLyrics(measureEls),
            grandStaff = state.grandStaff,
        )
        val midiChannel = MidiChannel(
            instrument = if (state.isPercussion) 0 else header.program,
            volume = header.volume,
            balance = header.balance,
            chorus = 0,
            reverb = 0,
            phaser = 0,
            tremolo = 0,
        )
        return ParsedPart(track = track, midiChannel = midiChannel, measureMetas = metas)
    }

    /**
     * `<lyric number>` => one [LyricLine] per number, starting at the bar of its first syllable; begin/middle join with '-'.
     * A note of the first voice without the lyric is a beat to skip.
     */
    private fun parseLyrics(measureEls: List<XmlElement>): List<LyricLine> {
        val syllables = LinkedHashMap<String, MutableList<String>>()
        val starts = HashMap<String, Int>()
        for ((mbIdx, measureEl) in measureEls.withIndex()) {
            val notes = measureEl.children("note")
            fun voiceOf(note: XmlElement) = note.childText("staff") to note.childText("voice")
            var beats = 0
            for (note in notes) {
                val sung = HashSet<String>()
                for (lyricEl in note.children("lyric")) {
                    val text = lyricEl.childText("text")?.trim().orEmpty()
                    if (text.isEmpty()) continue
                    val number = lyricEl.attr("number") ?: "1"
                    starts.getOrPut(number) { mbIdx }
                    val joined = lyricEl.childText("syllabic")?.trim() in setOf("begin", "middle")
                    syllables.getOrPut(number) { MutableList(beats) { "" } }.add(if (joined) "$text-" else text)
                    sung.add(number)
                }
                if (voiceOf(note) != voiceOf(notes[0]) || listOf("chord", "grace", "rest").any { note.child(it) != null }) continue
                for ((number, line) in syllables) if (number !in sung) line.add("")
                beats++
            }
        }
        return syllables.entries.sortedBy { it.key.toIntOrNull() ?: Int.MAX_VALUE }
            .map { (n, line) -> LyricLine(starts.getValue(n), lyricText(line)) }
    }

    private class VoiceAccumulator {
        val beats = mutableListOf<Beat>()
        var endTick: Int = 0
    }

    private fun parseMeasure(
        mbIdx: Int,
        measureEl: XmlElement,
        state: PartState,
    ): Pair<Bar, MeasureMeta> {
        state.measureAlters.clear()
        var isRepeatStart = false
        var repeatCount = 0
        var isDoubleBar = false
        var barline = BarlineStyle.NORMAL
        var endingMask = state.activeEndingMask
        var endingStoppedInMeasure = false
        var marker: Marker? = null
        var firstTempo: Int? = null
        var pendingBeatText: String? = null
        var pendingChordName: String? = null
        val barDirections = linkedSetOf<BarDirection>()
        // Grace notes wait here for the next principal beat; resolved per beat at end of measure.
        var pendingGraces = mutableListOf<Pair<Int, GraceNote>>()
        val beatGraces = mutableMapOf<Pair<String, Int>, List<Pair<Int, GraceNote>>>()

        if (measureEl.children("note").any { (it.childText("staff")?.trim()?.toIntOrNull() ?: 1) > 1 }) {
            state.hasMultiStaffNotes = true
        }

        var tickCursor = 0
        val voices = LinkedHashMap<String, VoiceAccumulator>()
        var lastVoiceKey = "1"
        var lastStaffNum = 1
        var lastAccKey: String? = null
        val beatUsedStrings = mutableMapOf<Pair<String, Int>, MutableSet<Int>>()

        for (child in measureEl.children) {
            when (child.name) {
                "attributes" -> parseAttributes(child, state)
                "direction" -> {
                    val dirResult = parseDirection(child, state)
                    if (dirResult.tempo != null && firstTempo == null) {
                        firstTempo = dirResult.tempo
                    }
                    if (dirResult.rehearsal != null && marker == null) {
                        marker = Marker(title = dirResult.rehearsal, colorRgb = 0x60A5FA)
                    }
                    dirResult.barDirection?.let { barDirections.add(it) }
                    if (dirResult.words != null) {
                        pendingBeatText = dirResult.words
                    }
                }
                "harmony" -> {
                    val chord = parseHarmony(child)
                    if (chord != null) {
                        pendingChordName = chord
                    }
                }
                "barline" -> {
                    val location = child.attr("location")?.lowercase().orEmpty()
                    val repeatEl = child.child("repeat")
                    if (repeatEl != null) {
                        when (repeatEl.attr("direction")?.lowercase()) {
                            "forward" -> isRepeatStart = true
                            "backward" -> {
                                repeatCount = repeatEl.attr("times")?.toIntOrNull()?.coerceAtLeast(2) ?: 2
                            }
                        }
                    }
                    val barStyle = child.childText("bar-style")?.trim()?.lowercase()
                    if (location != "left") {
                        when (barStyle) {
                            "light-light" -> isDoubleBar = true
                            "light-heavy" -> if (repeatEl == null) barline = BarlineStyle.FINAL
                            "dashed" -> barline = BarlineStyle.DASHED
                            "none" -> barline = BarlineStyle.INVISIBLE
                        }
                    }
                    val endingEl = child.child("ending")
                    if (endingEl != null) {
                        val parsedMask = parseEndingNumberMask(endingEl.attr("number"))
                        when (endingEl.attr("type")?.lowercase()) {
                            "start" -> {
                                endingMask = endingMask or parsedMask
                                state.activeEndingMask = endingMask
                            }
                            "stop", "discontinue" -> {
                                endingMask = endingMask or parsedMask
                                endingStoppedInMeasure = true
                            }
                        }
                    }
                }
                "backup" -> {
                    val dur = child.childText("duration")?.trim()?.toIntOrNull() ?: 0
                    tickCursor = (tickCursor - dur).coerceAtLeast(0)
                    lastAccKey = null
                }
                "forward" -> {
                    val dur = child.childText("duration")?.trim()?.toIntOrNull() ?: 0
                    tickCursor += dur.coerceAtLeast(0)
                    lastAccKey = null
                }
                "note" -> {
                    val graceEl = child.child("grace")
                    if (graceEl != null) {
                        val gType = mapXmlType(child.childText("type")) ?: Duration.THIRTY_SECOND
                        val gNote = parseNoteElement(child, state, state.currentDynamic, emptySet())
                        if (gNote != null && !state.isPercussion) {
                            val gNotations = child.child("notations")
                            pendingGraces.add(
                                gNote.string to GraceNote(
                                    fret = gNote.fret,
                                    duration = gType,
                                    onBeat = !graceEl.attr("slash").equals("yes", ignoreCase = true),
                                    isSlide = hasStartOrUnspec(gNotations?.children("slide")) ||
                                        hasStartOrUnspec(gNotations?.children("glissando")),
                                    isHopo = gNote.effects.hammerOnPullOff,
                                ),
                            )
                        }
                        continue
                    }
                    val isChord = child.child("chord") != null
                    val voiceKey = child.childText("voice")?.trim()?.takeIf { it.isNotEmpty() } ?: lastVoiceKey
                    lastVoiceKey = voiceKey
                    val rawStaffNum = child.childText("staff")?.trim()?.toIntOrNull()
                    val staffNum = rawStaffNum ?: if (isChord) lastStaffNum else 1
                    if (!isChord) lastStaffNum = staffNum
                    val isMultiStaff = state.staves >= 2 || state.hasMultiStaffNotes
                    val accKey = if (isMultiStaff) "$staffNum:$voiceKey" else voiceKey
                    val effectiveKey = if (isChord && lastAccKey != null && voices[lastAccKey]?.beats?.isNotEmpty() == true) {
                        lastAccKey!!
                    } else {
                        accKey
                    }
                    val acc = voices.getOrPut(effectiveKey) { VoiceAccumulator() }

                    val durDiv = child.childText("duration")?.trim()?.toIntOrNull() ?: 0
                    val isRest = child.child("rest") != null
                    val isMeasureRest = child.child("rest")?.attr("measure")?.equals("yes", ignoreCase = true) == true

                    val tuplet = parseTuplet(child.child("time-modification"))
                    val dotElements = child.children("dot").size
                    val hasDot = dotElements >= 1
                    val typeDuration = mapXmlType(child.childText("type"))
                        ?: inferDuration(durDiv, state.divisions, tuplet, state.timeSignature, isMeasureRest).first
                    val effectiveDot = if (child.childText("type") != null) {
                        hasDot
                    } else {
                        hasDot || inferDuration(durDiv, state.divisions, tuplet, state.timeSignature, isMeasureRest).second
                    }
                    val duration = typeDuration

                    val notationsEl = child.child("notations")
                    val noteDyn = parseDynamicsElement(notationsEl?.child("dynamics"))
                    val beatDynamic = noteDyn ?: state.currentDynamic

                    if (isChord && acc.beats.isNotEmpty()) {
                        val prevIdx = acc.beats.lastIndex
                        val prevBeat = acc.beats[prevIdx]
                        if (!isRest) {
                            val usedStrings = beatUsedStrings.getOrPut(effectiveKey to prevIdx) {
                                prevBeat.notes.map { it.string }.toMutableSet()
                            }
                            val note = parseNoteElement(child, state, prevBeat.dynamic, usedStrings)
                            if (note != null) {
                                usedStrings.add(note.string)
                                val updatedEffects = mergeBeatEffects(prevBeat.effects, notationsEl)
                                acc.beats[prevIdx] = prevBeat.copy(
                                    isRest = false,
                                    notes = prevBeat.notes + note,
                                    effects = updatedEffects,
                                )
                            }
                        }
                    } else {
                        if (tickCursor > acc.endTick) {
                            val gap = tickCursor - acc.endTick
                            acc.beats.addAll(buildGapRests(gap, state.divisions))
                            acc.endTick = tickCursor
                        }

                        val beatEffects = mergeBeatEffects(BeatEffects(), notationsEl)
                        val notes = if (isRest) {
                            emptyList()
                        } else {
                            val usedStrings = mutableSetOf<Int>()
                            val n = parseNoteElement(child, state, beatDynamic, usedStrings)
                            if (n != null) {
                                usedStrings.add(n.string)
                                beatUsedStrings[effectiveKey to acc.beats.size] = usedStrings
                                listOf(n)
                            } else {
                                emptyList()
                            }
                        }

                        val beat = Beat(
                            duration = duration,
                            isDotted = effectiveDot && dotElements < 2,
                            isDoubleDotted = dotElements >= 2,
                            tuplet = tuplet,
                            isRest = isRest || notes.isEmpty(),
                            isEmpty = false,
                            text = pendingBeatText,
                            chordName = pendingChordName,
                            dynamic = beatDynamic,
                            notes = notes,
                            effects = beatEffects,
                        )
                        pendingBeatText = null
                        pendingChordName = null

                        if (pendingGraces.isNotEmpty()) {
                            beatGraces[effectiveKey to acc.beats.size] = pendingGraces
                            pendingGraces = mutableListOf()
                        }
                        acc.beats.add(beat)
                        lastAccKey = effectiveKey
                        tickCursor += durDiv
                        acc.endTick = tickCursor
                    }
                }
            }
        }

        // Attach graces: same string first, else first note of the beat; rest beats drop them.
        for ((key, graces) in beatGraces) {
            val acc = voices[key.first] ?: continue
            val beat = acc.beats[key.second]
            if (beat.notes.isEmpty()) continue
            val notes = beat.notes.toMutableList()
            for ((str, g) in graces) {
                val idx = notes.indexOfFirst { it.string == str }.takeIf { it >= 0 } ?: 0
                notes[idx] = notes[idx].copy(effects = notes[idx].effects.copy(graceNote = g))
            }
            acc.beats[key.second] = beat.copy(notes = notes)
        }

        if (endingStoppedInMeasure) {
            state.activeEndingMask = 0
        }

        val sortedVoiceEntries = if (state.staves >= 2 || state.hasMultiStaffNotes) {
            voices.entries.sortedWith(
                compareBy(
                    { it.key.substringBefore(':').toIntOrNull() ?: Int.MAX_VALUE },
                    { it.key.substringAfter(':', "").toIntOrNull() ?: Int.MAX_VALUE },
                    { it.key },
                ),
            )
        } else {
            voices.entries.sortedWith(
                compareBy({ it.key.toIntOrNull() ?: Int.MAX_VALUE }, { it.key }),
            )
        }
        val builtVoices = sortedVoiceEntries.take(4).map { Voice(beats = it.value.beats) }

        val bar = Bar(masterBarIndex = mbIdx, voices = builtVoices)
        val meta = MeasureMeta(
            timeSignature = state.timeSignature,
            keySignature = state.keySignature,
            isRepeatStart = isRepeatStart,
            repeatCount = repeatCount,
            alternateEndingMask = endingMask,
            isDoubleBar = isDoubleBar,
            marker = marker,
            initialTempo = firstTempo,
            directions = barDirections,
            isFreeTime = state.isFreeTime,
            isAnacrusis = mbIdx == 0 && measureEl.attr("implicit")?.lowercase() == "yes",
            barline = barline,
        )
        return bar to meta
    }

    private fun parseAttributes(attrEl: XmlElement, state: PartState) {
        attrEl.childText("divisions")?.trim()?.toIntOrNull()?.takeIf { it > 0 }?.let {
            state.divisions = it
        }
        attrEl.child("key")?.childText("fifths")?.trim()?.toIntOrNull()?.let {
            state.keySignature = it
        }
        val timeEl = attrEl.child("time")
        if (timeEl != null) {
            state.isFreeTime = timeEl.child("senza-misura") != null
            val beats = timeEl.childText("beats")?.trim()?.toIntOrNull()
            val beatType = timeEl.childText("beat-type")?.trim()?.toIntOrNull()
            if (beats != null && beats > 0 && beatType != null && beatType > 0) {
                state.timeSignature = TimeSignature(beats, beatType)
            }
        }
        attrEl.childText("staves")?.trim()?.toIntOrNull()?.takeIf { it > 0 }?.let {
            state.staves = it
            if (it >= 2) {
                state.grandStaff = true
            }
        }
        var clef1Sign: String? = null
        var clef2Sign: String? = null
        for (clefEl in attrEl.children("clef")) {
            val sign = clefEl.childText("sign")?.trim()?.lowercase()
            if (sign == "percussion") {
                state.isPercussion = true
            }
            when (clefEl.attr("number")?.trim()) {
                "1" -> clef1Sign = sign
                "2" -> clef2Sign = sign
            }
        }
        if (clef1Sign == "g" && clef2Sign == "f") {
            state.grandStaff = true
            if (state.staves < 2) state.staves = 2
        }
        val staffDetails = attrEl.child("staff-details")
        if (staffDetails != null) {
            staffDetails.childText("capo")?.trim()?.toIntOrNull()?.let {
                state.capo = it.coerceAtLeast(0)
            }
            val tunings = staffDetails.children("staff-tuning")
            if (tunings.isNotEmpty()) {
                val parsed = tunings.mapNotNull { st ->
                    val line = st.attr("line")?.trim()?.toIntOrNull() ?: return@mapNotNull null
                    val step = st.childText("tuning-step")?.trim() ?: return@mapNotNull null
                    val alter = st.childText("tuning-alter")?.trim()?.toDoubleOrNull()?.roundToInt() ?: 0
                    val octave = st.childText("tuning-octave")?.trim()?.toIntOrNull() ?: return@mapNotNull null
                    val midi = pitchToMidi(step, alter, octave) ?: return@mapNotNull null
                    line to midi
                }
                if (parsed.isNotEmpty()) {
                    // MusicXML staff-tuning line=1 is bottom (lowest) string, line=N is top (highest) string.
                    state.strings = parsed.sortedByDescending { it.first }.map { it.second }
                    state.hasExplicitTuning = true
                }
            }
        }
        attrEl.childText("capo")?.trim()?.toIntOrNull()?.let {
            state.capo = it.coerceAtLeast(0)
        }
        val transposeEl = attrEl.child("transpose")
        if (transposeEl != null) {
            val chromatic = transposeEl.childText("chromatic")?.trim()?.toIntOrNull() ?: 0
            val octaveChange = transposeEl.childText("octave-change")?.trim()?.toIntOrNull() ?: 0
            state.transposeSemitones = chromatic + octaveChange * 12
        }
    }

    private data class DirectionResult(
        val tempo: Int? = null,
        val rehearsal: String? = null,
        val words: String? = null,
        val barDirection: BarDirection? = null,
    )

    private fun wordsToBarDirection(text: String): BarDirection? =
        when (text.trim().lowercase().replace(Regex("\\s+"), " ")) {
            "to coda" -> BarDirection.TO_CODA
            "d.c.", "da capo" -> BarDirection.DC
            "d.c. al fine", "da capo al fine" -> BarDirection.DC_AL_FINE
            "d.c. al coda", "da capo al coda" -> BarDirection.DC_AL_CODA
            "d.s.", "dal segno" -> BarDirection.DS
            "d.s. al coda", "dal segno al coda" -> BarDirection.DS_AL_CODA
            "d.s. al fine", "dal segno al fine" -> BarDirection.DS_AL_FINE
            "fine" -> BarDirection.FINE
            else -> null
        }

    private fun parseDirection(dirEl: XmlElement, state: PartState): DirectionResult {
        var tempo: Int? = dirEl.child("sound")?.attr("tempo")?.trim()?.toDoubleOrNull()?.roundToInt()
        var rehearsal: String? = null
        var words: String? = null
        var barDirection: BarDirection? = null
        val sound = dirEl.child("sound")

        for (dt in dirEl.children("direction-type")) {
            val metEl = dt.child("metronome")
            if (metEl != null && tempo == null) {
                val perMin = metEl.childText("per-minute")?.trim()?.toDoubleOrNull()
                if (perMin != null && perMin > 0.0) {
                    val unitFactor = when (metEl.childText("beat-unit")?.trim()?.lowercase()) {
                        "whole" -> 4.0
                        "half" -> 2.0
                        "eighth" -> 0.5
                        "16th" -> 0.25
                        else -> 1.0
                    }
                    val dotFactor = if (metEl.child("beat-unit-dot") != null) 1.5 else 1.0
                    tempo = (perMin * unitFactor * dotFactor).roundToInt().coerceIn(20, 400)
                }
            }
            val rehText = dt.childText("rehearsal")?.trim()?.takeIf { it.isNotEmpty() }
            if (rehText != null && rehearsal == null) {
                rehearsal = rehText
            }
            val wordsText = dt.childText("words")?.trim()?.takeIf { it.isNotEmpty() }
            if (wordsText != null && words == null && metEl == null) {
                val mapped = wordsToBarDirection(wordsText)
                if (mapped != null) barDirection = barDirection ?: mapped else words = wordsText
            }
            if (barDirection == null) {
                if (dt.child("segno") != null) barDirection = BarDirection.SEGNO
                else if (dt.child("coda") != null) barDirection = BarDirection.CODA
            }
            val dyn = parseDynamicsElement(dt.child("dynamics"))
            if (dyn != null) {
                state.currentDynamic = dyn
            }
        }
        if (barDirection == null && sound != null) {
            barDirection = when {
                sound.attr("tocoda") != null -> BarDirection.TO_CODA
                sound.attr("dacapo").equals("yes", ignoreCase = true) -> BarDirection.DC
                sound.attr("dalsegno") != null -> BarDirection.DS
                sound.attr("fine") != null -> BarDirection.FINE
                sound.attr("segno") != null -> BarDirection.SEGNO
                sound.attr("coda") != null -> BarDirection.CODA
                else -> null
            }
        }
        return DirectionResult(tempo = tempo, rehearsal = rehearsal, words = words, barDirection = barDirection)
    }

    private fun parseHarmony(harmonyEl: XmlElement): String? {
        val rootEl = harmonyEl.child("root") ?: return null
        val step = rootEl.childText("root-step")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val alter = rootEl.childText("root-alter")?.trim()?.toIntOrNull() ?: 0
        val alterStr = when {
            alter > 0 -> "#".repeat(alter)
            alter < 0 -> "b".repeat(-alter)
            else -> ""
        }
        val kindEl = harmonyEl.child("kind")
        val kindText = kindEl?.attr("text")
        val suffix = if (kindText != null) {
            kindText
        } else {
            when (kindEl?.text?.trim()?.lowercase()) {
                null, "", "major" -> ""
                "minor" -> "m"
                "dominant" -> "7"
                "major-seventh" -> "maj7"
                "minor-seventh" -> "m7"
                "diminished" -> "dim"
                "augmented" -> "aug"
                "suspended-fourth" -> "sus4"
                "suspended-second" -> "sus2"
                "power" -> "5"
                else -> kindEl.text.trim()
            }
        }
        return "$step$alterStr$suffix"
    }

    private fun parseNoteElement(
        noteEl: XmlElement,
        state: PartState,
        beatDynamic: Int,
        usedStringsInBeat: Set<Int>,
    ): Note? {
        val notationsEl = noteEl.child("notations")
        val techEl = notationsEl?.child("technical")
        val articulationsEl = notationsEl?.child("articulations")
        val ornamentsEl = notationsEl?.child("ornaments")

        val effectiveStrings = when {
            state.strings.isNotEmpty() -> state.strings
            state.isPercussion -> emptyList()
            else -> state.defaultStrings
        }

        val explicitString = techEl?.childText("string")?.trim()?.toIntOrNull()
        val explicitFret = techEl?.childText("fret")?.trim()?.toIntOrNull()

        val pitchEl = noteEl.child("pitch")
        val unpitchedEl = noteEl.child("unpitched")
        val soundingMidi = when {
            pitchEl != null -> {
                val step = pitchEl.childText("step")?.trim()
                val alter = pitchEl.childText("alter")?.trim()?.toDoubleOrNull()?.roundToInt() ?: 0
                val octave = pitchEl.childText("octave")?.trim()?.toIntOrNull()
                if (step != null && octave != null) {
                    pitchToMidi(step, alter, octave)?.plus(state.transposeSemitones)
                } else {
                    null
                }
            }
            unpitchedEl != null -> {
                val step = unpitchedEl.childText("display-step")?.trim()
                val octave = unpitchedEl.childText("display-octave")?.trim()?.toIntOrNull()
                if (step != null && octave != null) {
                    pitchToMidi(step, 0, octave)
                } else {
                    null
                }
            }
            else -> null
        }

        val forcedAccidental = resolveForcedAccidental(noteEl, pitchEl, state)
        val (stringNumber, fret) = resolveStringAndFret(
            explicitString = explicitString,
            explicitFret = explicitFret,
            soundingMidi = soundingMidi,
            strings = effectiveStrings,
            capo = state.capo,
            isPercussion = state.isPercussion,
            usedStringsInBeat = usedStringsInBeat,
            lastUsedString = state.lastUsedString,
        ) ?: return null

        state.lastUsedString = stringNumber
        if (explicitString != null || explicitFret != null) state.hasTab = true
        val open = effectiveStrings.getOrNull(stringNumber - 1)
        if (soundingMidi != null && open != null && open + state.capo + fret != soundingMidi) state.hasMisfit = true

        val isTieStop = noteEl.children("tie").any { it.attr("type").equals("stop", ignoreCase = true) } ||
            notationsEl?.children("tied")?.any { it.attr("type").equals("stop", ignoreCase = true) } == true

        val noteheadEl = noteEl.child("notehead")
        val noteheadText = noteheadEl?.text?.trim()?.lowercase()
        val isDead = noteheadText == "x" || techEl?.child("dead-note") != null || noteEl.child("dead-note") != null
        val isGhost = noteheadEl?.attr("parenthesis").equals("yes", ignoreCase = true) ||
            noteEl.child("ghost") != null

        val bendPoints = parseBendPoints(techEl?.child("bend"))
        val hammerOnPullOff = hasStartOrUnspec(techEl?.children("hammer-on")) ||
            hasStartOrUnspec(techEl?.children("pull-off"))
        val harmonic = parseHarmonic(techEl?.child("harmonic"))

        val slideTypes = buildSet {
            val allSlides = notationsEl?.children("slide").orEmpty() + techEl?.children("slide").orEmpty()
            if (hasStartOrUnspec(allSlides)) add(SlideType.SHIFT)
            val allGliss = notationsEl?.children("glissando").orEmpty() + techEl?.children("glissando").orEmpty()
            if (hasStartOrUnspec(allGliss)) add(SlideType.LEGATO)
        }

        val palmMute = techEl?.child("palm-mute") != null || articulationsEl?.child("palm-mute") != null
        val letRing = techEl?.child("let-ring") != null
        val vibrato = ornamentsEl?.child("wavy-line") != null || notationsEl?.child("vibrato") != null
        val staccato = articulationsEl?.child("staccato") != null || articulationsEl?.child("spiccato") != null ||
            articulationsEl?.child("staccatissimo") != null
        val accent = articulationsEl?.child("accent") != null
        val heavyAccent = articulationsEl?.child("strong-accent") != null

        val effects = NoteEffects(
            bendPoints = bendPoints,
            slideTypes = slideTypes,
            harmonic = harmonic,
            vibrato = vibrato,
            palmMute = palmMute,
            letRing = letRing,
            hammerOnPullOff = hammerOnPullOff,
            staccato = staccato,
            accent = accent,
            heavyAccent = heavyAccent,
            leftFinger = techEl?.childText("fingering")?.trim()?.let { f ->
                LeftHandFinger.entries.firstOrNull { it.symbol.equals(f, ignoreCase = true) }
            },
            rightFinger = techEl?.childText("pluck")?.trim()?.let { f ->
                RightHandFinger.entries.firstOrNull { it.symbol.equals(f, ignoreCase = true) }
            },
        )

        return Note(
            string = stringNumber,
            fret = fret,
            isTied = isTieStop,
            isDead = isDead,
            isGhost = isGhost,
            dynamic = beatDynamic,
            effects = effects,
            forcedAccidental = forcedAccidental,

        )
    }

    /**
     * A written accidental is "forced" only if it differs from what the key signature plus earlier
     * accidentals of the same step+octave in this measure imply, or is marked cautionary/editorial/parenthesized.
     * Always records the note's alter for the rest of the measure.
     */
    private fun resolveForcedAccidental(noteEl: XmlElement, pitchEl: XmlElement?, state: PartState): ForcedAccidental {
        val step = pitchEl?.childText("step")?.trim() ?: return ForcedAccidental.NONE
        val octave = pitchEl.childText("octave")?.trim() ?: return ForcedAccidental.NONE
        val alter = pitchEl.childText("alter")?.trim()?.toDoubleOrNull()?.roundToInt() ?: 0
        val key = step + octave
        val implied = state.measureAlters[key] ?: keyAlter(step, state.keySignature)
        state.measureAlters[key] = alter
        val accEl = noteEl.child("accidental") ?: return ForcedAccidental.NONE
        val (forced, written) = when (accEl.text.trim()) {
            "sharp" -> ForcedAccidental.SHARP to 1
            "flat" -> ForcedAccidental.FLAT to -1
            "natural" -> ForcedAccidental.NATURAL to 0
            else -> return ForcedAccidental.NONE
        }
        val deliberate = listOf("cautionary", "editorial", "parentheses").any { accEl.attr(it).equals("yes", ignoreCase = true) }
        return if (deliberate || written != implied) forced else ForcedAccidental.NONE
    }

    private fun keyAlter(step: String, fifths: Int): Int {
        val sharps = "FCGDAEB"
        val i = sharps.indexOf(step)
        return when {
            i < 0 -> 0
            fifths > 0 -> if (i < fifths) 1 else 0
            fifths < 0 -> if (6 - i < -fifths) -1 else 0
            else -> 0
        }
    }
    private fun resolveStringAndFret(
        explicitString: Int?,
        explicitFret: Int?,
        soundingMidi: Int?,
        strings: List<Int>,
        capo: Int,
        isPercussion: Boolean,
        usedStringsInBeat: Set<Int>,
        lastUsedString: Int?,
    ): Pair<Int, Int>? {
        if (explicitString != null && explicitFret != null) {
            val clampedStr = if (strings.isNotEmpty()) explicitString.coerceIn(1, strings.size) else explicitString.coerceAtLeast(1)
            return clampedStr to explicitFret.coerceAtLeast(0)
        }

        if (isPercussion) {
            val str = explicitString?.coerceAtLeast(1) ?: 1
            val fret = explicitFret ?: soundingMidi?.coerceIn(0, 127) ?: 36
            return str to fret
        }

        if (strings.isEmpty()) {
            val str = explicitString?.coerceAtLeast(1) ?: 1
            val fret = explicitFret ?: 0
            return str to fret
        }

        if (explicitString != null && soundingMidi != null) {
            val clampedStr = explicitString.coerceIn(1, strings.size)
            val computed = soundingMidi - (strings[clampedStr - 1] + capo)
            if (computed in 0..DEFAULT_MAX_FRET) {
                return clampedStr to computed
            }
        }

        if (explicitFret != null && soundingMidi != null) {
            val matchedStr = (1..strings.size).firstOrNull { s ->
                s !in usedStringsInBeat && strings[s - 1] + capo + explicitFret == soundingMidi
            }
            if (matchedStr != null) {
                return matchedStr to explicitFret
            }
        }

        val midi = soundingMidi ?: return (explicitString?.coerceIn(1, strings.size) ?: 1) to (explicitFret ?: 0)

        fun candidatesForMidi(target: Int): List<Pair<Int, Int>> {
            val list = mutableListOf<Pair<Int, Int>>()
            for (s in 1..strings.size) {
                if (s in usedStringsInBeat) continue
                val f = target - (strings[s - 1] + capo)
                if (f in 0..DEFAULT_MAX_FRET) {
                    list.add(s to f)
                }
            }
            return list
        }

        var candidates = candidatesForMidi(midi)
        if (candidates.isEmpty()) {
            // Try octave shifts if written pitch lacked <transpose> or exceeded range.
            for (shift in listOf(-12, 12, -24, 24)) {
                candidates = candidatesForMidi(midi + shift)
                if (candidates.isNotEmpty()) break
            }
        }

        if (candidates.isNotEmpty()) {
            val refStr = lastUsedString
            return candidates.minWith(
                compareBy<Pair<Int, Int>>(
                    { it.second },
                    { if (refStr != null) abs(it.first - refStr) else it.first },
                ),
            )
        }

        // Fallback: closest available string clamped to [0, DEFAULT_MAX_FRET].
        val availableStrings = (1..strings.size).filter { it !in usedStringsInBeat }.ifEmpty { (1..strings.size).toList() }
        val bestStr = availableStrings.minBy { s -> abs(midi - (strings[s - 1] + capo)) }
        val clampedFret = (midi - (strings[bestStr - 1] + capo)).coerceIn(0, DEFAULT_MAX_FRET)
        return bestStr to clampedFret
    }

    private fun parseBendPoints(bendEl: XmlElement?): List<BendPoint> {
        if (bendEl == null) return emptyList()
        val alterSemitones = bendEl.childText("bend-alter")?.trim()?.toDoubleOrNull() ?: return emptyList()
        val bendVal = (alterSemitones * 50.0).roundToInt()
        if (bendVal == 0) return emptyList()
        val isPreBend = bendEl.child("pre-bend") != null
        val isRelease = bendEl.child("release") != null
        return when {
            isPreBend && isRelease -> listOf(
                BendPoint(0, bendVal),
                BendPoint(50, bendVal),
                BendPoint(100, 0),
            )
            isPreBend -> listOf(
                BendPoint(0, bendVal),
                BendPoint(100, bendVal),
            )
            isRelease -> listOf(
                BendPoint(0, 0),
                BendPoint(40, bendVal),
                BendPoint(80, 0),
                BendPoint(100, 0),
            )
            else -> listOf(
                BendPoint(0, 0),
                BendPoint(50, bendVal),
                BendPoint(100, bendVal),
            )
        }
    }

    private fun parseHarmonic(harmEl: XmlElement?): HarmonicType? {
        if (harmEl == null) return null
        val text = harmEl.text.trim().lowercase()
        return when {
            harmEl.child("tap") != null || text == "tap" -> HarmonicType.TAPPED
            harmEl.child("pinch") != null || text == "pinch" -> HarmonicType.PINCH
            harmEl.child("semi") != null || text == "semi" -> HarmonicType.SEMI
            harmEl.child("artificial") != null || text == "artificial" -> HarmonicType.ARTIFICIAL
            else -> HarmonicType.NATURAL
        }
    }

    private fun mergeBeatEffects(base: BeatEffects, notationsEl: XmlElement?): BeatEffects {
        if (notationsEl == null) return base
        val hasArpeggio = base.arpeggio || notationsEl.child("arpeggiate") != null
        return if (hasArpeggio == base.arpeggio) base else base.copy(arpeggio = true)
    }

    private fun hasStartOrUnspec(elements: List<XmlElement>?): Boolean {
        if (elements.isNullOrEmpty()) return false
        for (el in elements) {
            val type = el.attr("type")?.trim()?.lowercase()
            if (type == null || type != "stop") return true
        }
        return false
    }

    private fun parseEndingNumberMask(numberAttr: String?): Int {
        if (numberAttr.isNullOrBlank()) return 0
        var mask = 0
        for (token in numberAttr.split(',', ' ', ';')) {
            val n = token.trim().toIntOrNull() ?: continue
            if (n in 1..30) {
                mask = mask or (1 shl (n - 1))
            }
        }
        return mask
    }

    private fun parseTuplet(tmEl: XmlElement?): Tuplet? {
        if (tmEl == null) return null
        val actual = tmEl.childText("actual-notes")?.trim()?.toIntOrNull() ?: return null
        val normal = tmEl.childText("normal-notes")?.trim()?.toIntOrNull() ?: return null
        return if (actual > 0 && normal > 0) Tuplet(enters = actual, times = normal) else null
    }

    private fun parseDynamicsElement(dynEl: XmlElement?): Int? {
        val tag = dynEl?.children?.firstOrNull()?.name?.lowercase() ?: return null
        return when (tag) {
            "ppp", "pppp" -> 15
            "pp" -> 31
            "p" -> 47
            "mp" -> 63
            "mf" -> 79
            "f" -> 95
            "ff", "fp", "sf", "sfz", "fz" -> 111
            "fff", "ffff", "sffz" -> 127
            else -> null
        }
    }

    private fun mapXmlType(typeText: String?): Duration? = when (typeText?.trim()?.lowercase()) {
        "whole", "breve", "long" -> Duration.WHOLE
        "half" -> Duration.HALF
        "quarter" -> Duration.QUARTER
        "eighth" -> Duration.EIGHTH
        "16th" -> Duration.SIXTEENTH
        "32nd" -> Duration.THIRTY_SECOND
        "64th", "128th" -> Duration.SIXTY_FOURTH
        else -> null
    }

    private fun inferDuration(
        durDiv: Int,
        divisions: Int,
        tuplet: Tuplet?,
        timeSignature: TimeSignature,
        isMeasureRest: Boolean,
    ): Pair<Duration, Boolean> {
        if (isMeasureRest && timeSignature.numerator == timeSignature.denominator) {
            return Duration.WHOLE to false
        }
        val div = divisions.coerceAtLeast(1)
        val unscaled = if (tuplet != null && tuplet.enters > 0 && tuplet.times > 0) {
            (durDiv * tuplet.enters) / tuplet.times
        } else {
            durDiv
        }
        if (unscaled <= 0) return Duration.QUARTER to false

        var bestDur = Duration.QUARTER
        var bestDot = false
        var bestDiff = Int.MAX_VALUE
        for (d in Duration.entries) {
            val plainTicks = (div * 4) / d.denominator
            val plainDiff = abs(unscaled - plainTicks)
            if (plainDiff < bestDiff) {
                bestDiff = plainDiff
                bestDur = d
                bestDot = false
            }
            val dotTicks = (plainTicks * 3) / 2
            val dotDiff = abs(unscaled - dotTicks)
            if (dotDiff < bestDiff) {
                bestDiff = dotDiff
                bestDur = d
                bestDot = true
            }
        }
        return bestDur to bestDot
    }

    private fun buildGapRests(gapDiv: Int, divisions: Int): List<Beat> {
        val div = divisions.coerceAtLeast(1)
        var remaining = gapDiv
        val rests = mutableListOf<Beat>()
        val candidates = Duration.entries.sortedBy { it.denominator }
        while (remaining > 0 && rests.size < 16) {
            var matched = false
            for (d in candidates) {
                val ticks = ((div * 4) / d.denominator).coerceAtLeast(1)
                if (ticks <= remaining) {
                    rests.add(Beat(duration = d, isRest = true))
                    remaining -= ticks
                    matched = true
                    break
                }
            }
            if (!matched) {
                rests.add(Beat(duration = Duration.SIXTY_FOURTH, isRest = true))
                break
            }
        }
        return rests
    }

    private fun pitchToMidi(step: String, alter: Int, octave: Int): Int? {
        val base = when (step.trim().uppercase()) {
            "C" -> 0
            "D" -> 2
            "E" -> 4
            "F" -> 5
            "G" -> 7
            "A" -> 9
            "B" -> 11
            else -> return null
        }
        return ((octave + 1) * 12 + base + alter).coerceIn(0, 127)
    }

    private fun decodeUtf8StrippingBom(bytes: ByteArray): String {
        val start = if (
            bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            3
        } else {
            0
        }
        return bytes.decodeToString(startIndex = start)
    }

    companion object {
        private const val DEFAULT_MAX_FRET = 24
        private val DEFAULT_GUITAR_STRINGS = listOf(64, 59, 55, 50, 45, 40)
        private val BASS_STRINGS = listOf(43, 38, 33, 28)

        /** For parts that do not fit on a guitar or bass, such as a piano: keys 21 to 112, as for `.gp` files. */
        private val WIDE_STRINGS = listOf(88, 76, 67, 59, 52, 45, 40, 33, 28, 21)
    }
}
