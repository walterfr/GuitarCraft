package com.guitarcraft.io.json

import com.guitarcraft.io.LoadedScore
import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.BeatEffects
import com.guitarcraft.model.BendPoint
import com.guitarcraft.model.BrushDirection
import com.guitarcraft.model.Duration
import com.guitarcraft.model.HarmonicType
import com.guitarcraft.model.Marker
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.MidiChannel
import com.guitarcraft.model.Note
import com.guitarcraft.model.NoteEffects
import com.guitarcraft.model.PickStroke
import com.guitarcraft.model.Score
import com.guitarcraft.model.SlideType
import com.guitarcraft.model.TimeSignature
import com.guitarcraft.model.Track
import com.guitarcraft.model.TripletFeel
import com.guitarcraft.model.Tuplet
import com.guitarcraft.model.Voice
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Clean-room pure-Kotlin reader for local JSON tablature exports
 * (Songsterr-style, GuitarCraft, and generic multi-track / single-track JSON shapes).
 */
class JsonTabReader {

    fun read(bytes: ByteArray): Score = read(bytes.decodeToString())

    fun read(json: String): Score = readCounted(json).score

    fun readCounted(bytes: ByteArray): LoadedScore = readCounted(bytes.decodeToString())

    private fun readCounted(json: String): LoadedScore = parseScore(SimpleJsonParser.parse(json))

    private data class ParsedTrackInput(
        val trackObj: JsonObject,
        val measures: List<JsonObject>,
    )

    private fun parseScore(root: JsonValue): LoadedScore {
        val scoreObj: JsonObject?
        val trackInputs: List<ParsedTrackInput>

        when (root) {
            is JsonObject -> {
                val unwrapped = root.field("score")?.asObject() ?: root
                scoreObj = unwrapped
                val tracksArray = unwrapped.field("tracks")?.asArray()
                    ?: unwrapped.field("parts")?.asArray()
                if (tracksArray != null) {
                    trackInputs = tracksArray.items.mapNotNull { it.asObject() }.map { tObj ->
                        ParsedTrackInput(tObj, extractMeasureObjects(tObj))
                    }
                } else if (unwrapped.field("measures") != null || unwrapped.field("bars") != null) {
                    trackInputs = listOf(ParsedTrackInput(unwrapped, extractMeasureObjects(unwrapped)))
                } else {
                    throw IllegalArgumentException(
                        "Unsupported JSON tab object: expected 'tracks', 'parts', 'measures', or 'bars'",
                    )
                }
            }
            is JsonArray -> {
                scoreObj = null
                val objects = root.items.mapNotNull { it.asObject() }
                if (objects.isEmpty()) {
                    throw IllegalArgumentException("JSON tab array is empty or contains no objects")
                }
                val looksLikeTrackList = objects.any { obj ->
                    obj.field("measures") != null ||
                        obj.field("bars") != null ||
                        obj.field("tuning") != null ||
                        obj.field("strings") != null ||
                        obj.field("instrument") != null
                }
                trackInputs = if (looksLikeTrackList) {
                    objects.map { tObj -> ParsedTrackInput(tObj, extractMeasureObjects(tObj)) }
                } else {
                    val looksLikeMeasureList = objects.any { obj ->
                        obj.field("voices") != null ||
                            obj.field("beats") != null ||
                            obj.field("signature") != null ||
                            obj.field("timeSignature") != null
                    }
                    if (!looksLikeMeasureList) {
                        throw IllegalArgumentException("Unrecognized top-level JSON tab array shape")
                    }
                    listOf(ParsedTrackInput(JsonObject(emptyMap()), objects))
                }
            }
            else -> throw IllegalArgumentException("Expected top-level JSON object or array")
        }

        if (trackInputs.isEmpty()) {
            throw IllegalArgumentException("No tracks found in JSON tab")
        }

        val useGpDurationForDurationField = detectGpDurationEncoding(trackInputs)
        val fileHasZeroBasedStrings = trackInputs.any { trackHasZeroString(it.measures) }

        val explicitMasterBars = scoreObj?.field("masterBars")?.asArray()?.items
            ?.mapIndexedNotNull { idx, v -> v.asObject()?.let { parseExplicitMasterBar(idx, it) } }

        val maxBarCount = maxOf(
            explicitMasterBars?.size ?: 0,
            trackInputs.maxOfOrNull { it.measures.size } ?: 0,
        )

        val masterBars = buildMasterBars(
            maxBarCount = maxBarCount,
            trackInputs = trackInputs,
            explicitMasterBars = explicitMasterBars,
        )

        val initialTempo = extractInitialTempo(scoreObj, trackInputs)
        val usedChannels = HashSet<Int>()
        val tracks = ArrayList<Track>(trackInputs.size)
        val midiChannels = ArrayList<MidiChannel>(trackInputs.size)

        for (tIdx in trackInputs.indices) {
            val input = trackInputs[tIdx]
            val tObj = input.trackObj
            val meta = parseTrackMeta(
                index = tIdx,
                tObj = tObj,
                usedChannels = usedChannels,
            )
            val zeroBasedStrings = detectZeroBasedStrings(
                measures = input.measures,
                stringCount = meta.strings.size,
                fileHasZeroBasedStrings = fileHasZeroBasedStrings,
            )

            val bars = ArrayList<Bar>(masterBars.size)
            for (mbIdx in masterBars.indices) {
                val mObj = input.measures.getOrNull(mbIdx)
                bars.add(
                    if (mObj == null) {
                        Bar(masterBarIndex = mbIdx)
                    } else {
                        parseBar(
                            mbIdx = mbIdx,
                            mObj = mObj,
                            stringCount = meta.strings.size,
                            zeroBasedStrings = zeroBasedStrings,
                            useGpDurationForDurationField = useGpDurationForDurationField,
                        )
                    },
                )
            }

            tracks.add(
                Track(
                    index = tIdx,
                    name = meta.name,
                    isPercussion = meta.isPercussion,
                    strings = meta.strings,
                    capo = meta.capo,
                    fretCount = meta.fretCount,
                    port = 1,
                    channel = meta.channel,
                    effectChannel = meta.effectChannel,
                    colorRgb = meta.colorRgb,
                    bars = bars,
                ),
            )

            midiChannels.add(
                MidiChannel(
                    instrument = if (meta.isPercussion) 0 else meta.program,
                    volume = meta.volume,
                    balance = meta.balance,
                    chorus = 0,
                    reverb = 0,
                    phaser = 0,
                    tremolo = 0,
                ),
            )
        }

        val title = scoreObj?.firstString("title", "name", "songName")
            ?: scoreObj?.field("song")?.asString()
            ?: ""
        val subtitle = scoreObj?.firstString("subtitle", "subTitle").orEmpty()
        val artist = scoreObj?.firstString("artist", "author", "band").orEmpty()
        val album = scoreObj?.firstString("album").orEmpty()
        val words = scoreObj?.firstString("words", "lyricist").orEmpty()
        val music = scoreObj?.firstString("music", "composer").orEmpty()
        val copyright = scoreObj?.firstString("copyright").orEmpty()
        val tabAuthor = scoreObj?.firstString("tabAuthor", "tabber", "transcriber").orEmpty()
        val instructions = scoreObj?.firstString("instructions").orEmpty()
        val tempoName = scoreObj?.firstString("tempoName").orEmpty()
        val notices = parseNotices(scoreObj?.field("notices"))

        val score = Score(
            title = title,
            subtitle = subtitle,
            artist = artist,
            album = album,
            words = words,
            music = music,
            copyright = copyright,
            tabAuthor = tabAuthor,
            instructions = instructions,
            notices = notices,
            tempo = initialTempo,
            tempoName = tempoName,
            masterBars = masterBars,
            tracks = tracks,
            midiChannels = midiChannels,
        )
        // Voices past the fourth and the notes of rests are left out.
        val written = trackInputs.flatMap { it.measures }.flatMap { collectMeasureBeatObjects(it) }
            .sumOf { it.field("notes")?.asArray()?.items?.size ?: 0 }
        val kept = tracks.flatMap { it.bars }.flatMap { it.voices }.flatMap { it.beats }.sumOf { it.notes.size }
        return LoadedScore(score, (written - kept).coerceAtLeast(0))
    }

    private fun extractMeasureObjects(tObj: JsonObject): List<JsonObject> {
        val raw = tObj.field("measures")?.asArray()
            ?: tObj.field("bars")?.asArray()
            ?: return emptyList()
        return raw.items.mapNotNull { it.asObject() }
    }

    private fun extractInitialTempo(scoreObj: JsonObject?, trackInputs: List<ParsedTrackInput>): Int {
        val topLevel = parseTempoValue(scoreObj?.field("tempo"))
            ?: parseTempoValue(scoreObj?.field("bpm"))
        if (topLevel != null) return topLevel.coerceIn(20, 400)

        for (track in trackInputs) {
            for (m in track.measures) {
                val mTempo = parseTempoValue(m.field("tempo")) ?: parseTempoValue(m.field("bpm"))
                if (mTempo != null) return mTempo.coerceIn(20, 400)
            }
        }
        return 120
    }

    private fun parseTempoValue(value: JsonValue?): Int? {
        return when (value) {
            is JsonNumber -> value.asDouble()?.roundToInt()?.takeIf { it > 0 }
            is JsonObject -> {
                value.firstNumber("bpm", "tempo", "value")?.asDouble()?.roundToInt()?.takeIf { it > 0 }
            }
            else -> null
        }
    }

    private fun buildMasterBars(
        maxBarCount: Int,
        trackInputs: List<ParsedTrackInput>,
        explicitMasterBars: List<MasterBar>?,
    ): List<MasterBar> {
        if (maxBarCount == 0) return emptyList()
        val result = ArrayList<MasterBar>(maxBarCount)
        var currentTimeSig = TimeSignature(4, 4)
        var currentKeySig = 0

        for (mbIdx in 0 until maxBarCount) {
            val explicit = explicitMasterBars?.getOrNull(mbIdx)
            if (explicit != null) {
                currentTimeSig = explicit.timeSignature
                currentKeySig = explicit.keySignature
                result.add(explicit)
                continue
            }

            var timeSig: TimeSignature? = null
            var keySig: Int? = null
            var isRepeatStart = false
            var repeatCount = 0
            var altMask = 0
            var isDoubleBar = false
            var marker: Marker? = null
            var tripletFeel = TripletFeel.NONE

            for (track in trackInputs) {
                val mObj = track.measures.getOrNull(mbIdx) ?: continue
                if (timeSig == null) {
                    timeSig = parseTimeSignature(
                        mObj.field("signature")
                            ?: mObj.field("timeSignature")
                            ?: mObj.field("time"),
                    )
                }
                if (keySig == null) {
                    keySig = parseKeySignature(
                        mObj.field("keySignature")
                            ?: mObj.field("key")
                            ?: mObj.field("accidentalCount"),
                    )
                }
                if (!isRepeatStart) {
                    isRepeatStart = mObj.firstBool("repeatStart", "isRepeatStart") == true ||
                        mObj.field("repeat")?.asString()?.equals("start", ignoreCase = true) == true ||
                        mObj.field("repeat")?.asObject()?.firstBool("start") == true
                }
                if (repeatCount == 0) {
                    repeatCount = parseRepeatCount(mObj)
                }
                if (altMask == 0) {
                    altMask = parseAlternateEndingMask(mObj)
                }
                if (!isDoubleBar) {
                    isDoubleBar = mObj.firstBool("doubleBar", "isDoubleBar") == true
                }
                if (marker == null) {
                    marker = parseMarker(mObj.field("marker") ?: mObj.field("section"))
                }
                if (tripletFeel == TripletFeel.NONE) {
                    tripletFeel = parseTripletFeel(mObj.field("tripletFeel"))
                }
            }

            if (timeSig != null) currentTimeSig = timeSig
            if (keySig != null) currentKeySig = keySig

            result.add(
                MasterBar(
                    index = mbIdx,
                    timeSignature = currentTimeSig,
                    keySignature = currentKeySig,
                    isRepeatStart = isRepeatStart,
                    repeatCount = repeatCount,
                    alternateEndingMask = altMask,
                    isDoubleBar = isDoubleBar,
                    marker = marker,
                    tripletFeel = tripletFeel,
                ),
            )
        }

        return result
    }

    private fun parseExplicitMasterBar(index: Int, obj: JsonObject): MasterBar {
        val timeSig = parseTimeSignature(
            obj.field("timeSignature") ?: obj.field("signature") ?: obj.field("time"),
        ) ?: TimeSignature(4, 4)
        val keySig = parseKeySignature(
            obj.field("keySignature") ?: obj.field("key") ?: obj.field("accidentalCount"),
        ) ?: 0
        val isRepeatStart = obj.firstBool("isRepeatStart", "repeatStart") == true
        val repeatCount = parseRepeatCount(obj)
        val altMask = parseAlternateEndingMask(obj)
        val isDoubleBar = obj.firstBool("isDoubleBar", "doubleBar") == true
        val marker = parseMarker(obj.field("marker") ?: obj.field("section"))
        val tripletFeel = parseTripletFeel(obj.field("tripletFeel"))
        return MasterBar(
            index = index,
            timeSignature = timeSig,
            keySignature = keySig,
            isRepeatStart = isRepeatStart,
            repeatCount = repeatCount,
            alternateEndingMask = altMask,
            isDoubleBar = isDoubleBar,
            marker = marker,
            tripletFeel = tripletFeel,
        )
    }

    private fun parseTimeSignature(value: JsonValue?): TimeSignature? {
        return when (value) {
            is JsonArray -> {
                val num = value[0]?.asInt() ?: return null
                val den = value[1]?.asInt() ?: return null
                if (num > 0 && den > 0) TimeSignature(num, den) else null
            }
            is JsonString -> {
                val parts = value.value.trim().split('/')
                if (parts.size == 2) {
                    val num = parts[0].trim().toIntOrNull() ?: return null
                    val den = parts[1].trim().toIntOrNull() ?: return null
                    if (num > 0 && den > 0) TimeSignature(num, den) else null
                } else {
                    null
                }
            }
            is JsonObject -> {
                val num = value.firstInt("numerator", "num") ?: return null
                val den = value.firstInt("denominator", "den") ?: return null
                if (num > 0 && den > 0) TimeSignature(num, den) else null
            }
            else -> null
        }
    }

    private fun parseKeySignature(value: JsonValue?): Int? {
        return when (value) {
            is JsonNumber -> value.asInt()?.coerceIn(-7, 7)
            is JsonObject -> value.firstInt("accidentalCount", "accidentals", "value")?.coerceIn(-7, 7)
            is JsonString -> {
                val s = value.value.trim()
                s.toIntOrNull()?.coerceIn(-7, 7) ?: KEY_NAME_TO_ACCIDENTALS[s.lowercase()]
            }
            else -> null
        }
    }

    private fun parseRepeatCount(mObj: JsonObject): Int {
        val explicit = mObj.firstInt("repeatCount")
        if (explicit != null && explicit > 0) return explicit
        return when (val rep = mObj.field("repeat")) {
            is JsonNumber -> (rep.asInt() ?: 0).coerceAtLeast(0)
            is JsonBool -> if (rep.value) 2 else 0
            is JsonObject -> {
                val end = rep.firstBool("end") == true
                val count = rep.firstInt("count") ?: 0
                when {
                    count > 0 -> count
                    end -> 2
                    else -> 0
                }
            }
            else -> 0
        }
    }

    private fun parseAlternateEndingMask(mObj: JsonObject): Int {
        val rawMask = mObj.firstInt("alternateEndingMask")
        if (rawMask != null && rawMask > 0) return rawMask

        val valNode = mObj.field("alternateEnding")
            ?: mObj.field("alternateEndings")
            ?: mObj.field("ending")
            ?: return 0

        return when (valNode) {
            is JsonNumber -> {
                val n = valNode.asInt() ?: 0
                if (n in 1..30) 1 shl (n - 1) else 0
            }
            is JsonArray -> {
                var mask = 0
                for (item in valNode.items) {
                    val n = item.asInt() ?: continue
                    if (n in 1..30) mask = mask or (1 shl (n - 1))
                }
                mask
            }
            is JsonString -> {
                var mask = 0
                for (part in valNode.value.split(',', ' ')) {
                    val n = part.trim().toIntOrNull() ?: continue
                    if (n in 1..30) mask = mask or (1 shl (n - 1))
                }
                mask
            }
            else -> 0
        }
    }

    private fun parseMarker(value: JsonValue?): Marker? {
        return when (value) {
            is JsonString -> {
                val title = value.value.trim()
                if (title.isNotEmpty()) Marker(title = title, colorRgb = 0x60A5FA) else null
            }
            is JsonObject -> {
                val letter = value.firstString("letter").orEmpty().trim()
                val text = value.firstString("text", "title", "name").orEmpty().trim()
                val title = listOf(letter, text).filter { it.isNotEmpty() }.joinToString(" ")
                if (title.isEmpty()) return null
                val color = parseColorRgb(value.field("colorRgb") ?: value.field("color"), defaultColor = 0x60A5FA)
                Marker(title = title, colorRgb = color)
            }
            else -> null
        }
    }

    private fun parseTripletFeel(value: JsonValue?): TripletFeel {
        return when (value) {
            is JsonNumber -> when (value.asInt()) {
                1 -> TripletFeel.EIGHTH
                2 -> TripletFeel.SIXTEENTH
                else -> TripletFeel.NONE
            }
            is JsonString -> when (value.value.trim().lowercase()) {
                "8th", "eighth", "triplet8th", "8" -> TripletFeel.EIGHTH
                "16th", "sixteenth", "triplet16th", "16" -> TripletFeel.SIXTEENTH
                else -> TripletFeel.NONE
            }
            else -> TripletFeel.NONE
        }
    }

    private data class TrackMeta(
        val name: String,
        val isPercussion: Boolean,
        val strings: List<Int>,
        val capo: Int,
        val fretCount: Int,
        val channel: Int,
        val effectChannel: Int,
        val colorRgb: Int,
        val program: Int,
        val volume: Int,
        val balance: Int,
    )

    private fun parseTrackMeta(
        index: Int,
        tObj: JsonObject,
        usedChannels: MutableSet<Int>,
    ): TrackMeta {
        val instrumentVal = tObj.field("instrument")
        val instrumentStr = instrumentVal?.asString()
            ?: instrumentVal?.asObject()?.firstString("name", "type")
        val name = tObj.firstString("name", "title", "partName", "instrumentName")
            ?: instrumentStr?.takeIf { it.isNotBlank() }
            ?: "Track ${index + 1}"

        val explicitPercussion = tObj.firstBool("isPercussion", "percussion", "drums")
        val instrumentId = tObj.firstInt("instrumentId")
            ?: instrumentVal?.asObject()?.firstInt("id")
        val rawChannel = tObj.firstInt("channel")

        val tuning = parseTuning(
            tObj.field("tuning")
                ?: tObj.field("strings")
                ?: tObj.field("tuningPitches"),
        )

        val nameOrInst = listOfNotNull(instrumentStr, name).joinToString(" ").lowercase()
        val mentionsDrums = nameOrInst.contains("drum") || nameOrInst.contains("perc")
        val isPercussion = explicitPercussion ?: (
            instrumentId == 1024 ||
                mentionsDrums ||
                (rawChannel == 9 && tuning.isEmpty())
            )

        val strings = when {
            tuning.isNotEmpty() -> tuning
            isPercussion -> List(6) { 0 }
            else -> STANDARD_GUITAR_TUNING
        }

        val program = resolveMidiProgram(
            tObj = tObj,
            instrumentVal = instrumentVal,
            instrumentId = instrumentId,
            instrumentStr = instrumentStr,
            name = name,
            isPercussion = isPercussion,
        )

        val channel = allocateChannel(rawChannel, isPercussion, usedChannels)
        val effectChannel = tObj.firstInt("effectChannel")?.coerceIn(1, 16)
            ?: if (isPercussion) 10 else ((channel % 16) + 1).let { if (it == 10) 11 else it }

        val capo = (tObj.firstInt("capo", "capoFret") ?: 0).coerceAtLeast(0)
        val fretCount = (tObj.firstInt("fretCount", "frets") ?: 24).coerceIn(1, 36)
        val colorRgb = parseColorRgb(tObj.field("colorRgb") ?: tObj.field("color"), defaultColor = 0)
        val volume = (tObj.firstInt("volume") ?: 100).coerceIn(0, 127)
        val balance = (tObj.firstInt("balance", "pan") ?: 64).coerceIn(0, 127)

        return TrackMeta(
            name = name,
            isPercussion = isPercussion,
            strings = strings,
            capo = capo,
            fretCount = fretCount,
            channel = channel,
            effectChannel = effectChannel,
            colorRgb = colorRgb,
            program = program,
            volume = volume,
            balance = balance,
        )
    }

    private fun allocateChannel(
        requestedChannel: Int?,
        isPercussion: Boolean,
        usedChannels: MutableSet<Int>,
    ): Int {
        if (isPercussion) {
            usedChannels.add(10)
            return 10
        }
        if (requestedChannel != null && requestedChannel in 1..16 && requestedChannel != 10) {
            usedChannels.add(requestedChannel)
            return requestedChannel
        }
        for (ch in 1..16) {
            if (ch != 10 && usedChannels.add(ch)) return ch
        }
        return 1
    }

    private fun resolveMidiProgram(
        tObj: JsonObject,
        instrumentVal: JsonValue?,
        instrumentId: Int?,
        instrumentStr: String?,
        name: String,
        isPercussion: Boolean,
    ): Int {
        if (isPercussion) return 0
        val explicit = tObj.firstInt("program", "midiProgram")
            ?: instrumentVal?.asObject()?.firstInt("program", "midiProgram")
        if (explicit != null && explicit in 0..127) return explicit
        if (instrumentId != null && instrumentId in 0..127) return instrumentId
        val intInstrument = instrumentVal?.asInt()
        if (intInstrument != null && intInstrument in 0..127) return intInstrument

        val label = (instrumentStr ?: name).lowercase()
        return when {
            label.contains("distortion") -> 30
            label.contains("overdrive") -> 29
            label.contains("jazz") -> 26
            label.contains("clean") -> 27
            label.contains("muted") -> 28
            label.contains("nylon") || label.contains("classical") -> 24
            label.contains("acoustic") || label.contains("steel") -> 25
            label.contains("slap") -> 36
            label.contains("fretless") -> 35
            label.contains("pick") && label.contains("bass") -> 34
            label.contains("synth") && label.contains("bass") -> 38
            label.contains("bass") -> 33
            label.contains("piano") -> 0
            label.contains("organ") -> 16
            label.contains("violin") -> 40
            label.contains("cello") -> 42
            label.contains("string") -> 48
            label.contains("synth") -> 80
            else -> 25
        }
    }

    private fun parseTuning(value: JsonValue?): List<Int> {
        val rawList: List<JsonValue> = when (value) {
            is JsonArray -> value.items
            is JsonObject -> {
                value.field("pitches")?.asArray()?.items
                    ?: value.field("strings")?.asArray()?.items
                    ?: return emptyList()
            }
            is JsonString -> {
                val tokens = value.value.trim().split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
                tokens.map { JsonString(it) }
            }
            else -> return emptyList()
        }

        val pitches = rawList.mapNotNull { item ->
            when (item) {
                is JsonNumber -> item.asInt()?.coerceIn(0, 127)
                is JsonString -> {
                    val text = item.value.trim()
                    text.toIntOrNull()?.coerceIn(0, 127) ?: parseNoteNameToMidi(text)
                }
                else -> null
            }
        }
        if (pitches.isEmpty()) return emptyList()

        // Normalize to high-to-low order as required by ScoreModel Track.strings
        return if (pitches.size >= 2 && pitches.first() < pitches.last()) {
            pitches.reversed()
        } else {
            pitches
        }
    }

    private fun parseNoteNameToMidi(token: String): Int? {
        if (token.isEmpty()) return null
        val letter = token[0].uppercaseChar()
        val baseSemitone = when (letter) {
            'C' -> 0
            'D' -> 2
            'E' -> 4
            'F' -> 5
            'G' -> 7
            'A' -> 9
            'B' -> 11
            else -> return null
        }

        var idx = 1
        var accidental = 0
        while (idx < token.length) {
            when (token[idx]) {
                '#', '♯' -> {
                    accidental++
                    idx++
                }
                'b', '♭' -> {
                    accidental--
                    idx++
                }
                else -> break
            }
        }

        val octave = if (idx < token.length) {
            token.substring(idx).toIntOrNull() ?: return null
        } else {
            4
        }

        return ((octave + 1) * 12 + baseSemitone + accidental).coerceIn(0, 127)
    }

    private fun trackHasZeroString(measures: List<JsonObject>): Boolean {
        for (m in measures) {
            for (beat in collectMeasureBeatObjects(m)) {
                val notes = beat.field("notes")?.asArray()?.items ?: continue
                for (n in notes) {
                    val nObj = n.asObject() ?: continue
                    if (nObj.firstInt("string") == 0) return true
                }
            }
        }
        return false
    }

    private fun detectZeroBasedStrings(
        measures: List<JsonObject>,
        stringCount: Int,
        fileHasZeroBasedStrings: Boolean,
    ): Boolean {
        var hasZero = false
        var hasMaxOneBased = false
        for (m in measures) {
            for (beat in collectMeasureBeatObjects(m)) {
                val notes = beat.field("notes")?.asArray()?.items ?: continue
                for (n in notes) {
                    val s = n.asObject()?.firstInt("string") ?: continue
                    if (s == 0) hasZero = true
                    if (stringCount > 0 && s == stringCount) hasMaxOneBased = true
                }
            }
        }
        return hasZero || (fileHasZeroBasedStrings && !hasMaxOneBased)
    }

    private fun detectGpDurationEncoding(trackInputs: List<ParsedTrackInput>): Boolean {
        for (track in trackInputs) {
            for (m in track.measures) {
                for (beat in collectMeasureBeatObjects(m)) {
                    val dur = beat.field("duration")?.asInt() ?: continue
                    if (dur == -2 || dur == -1 || dur == 0) return true
                }
            }
        }
        return false
    }

    private fun collectMeasureBeatObjects(mObj: JsonObject): List<JsonObject> {
        val voicesArr = mObj.field("voices")?.asArray()
        if (voicesArr != null) {
            val result = ArrayList<JsonObject>()
            for (v in voicesArr.items) {
                val beatsArr = when (v) {
                    is JsonObject -> v.field("beats")?.asArray()
                    is JsonArray -> v
                    else -> null
                } ?: continue
                for (b in beatsArr.items) {
                    b.asObject()?.let { result.add(it) }
                }
            }
            return result
        }
        val beatsArr = mObj.field("beats")?.asArray() ?: return emptyList()
        return beatsArr.items.mapNotNull { it.asObject() }
    }

    private fun parseBar(
        mbIdx: Int,
        mObj: JsonObject,
        stringCount: Int,
        zeroBasedStrings: Boolean,
        useGpDurationForDurationField: Boolean,
    ): Bar {
        val voicesArr = mObj.field("voices")?.asArray()
        val voices: List<Voice> = if (voicesArr != null) {
            voicesArr.items.take(4).mapNotNull { vItem ->
                val beatsArr = when (vItem) {
                    is JsonObject -> vItem.field("beats")?.asArray()
                    is JsonArray -> vItem
                    else -> null
                } ?: return@mapNotNull null
                Voice(
                    beats = beatsArr.items.mapNotNull { bItem ->
                        bItem.asObject()?.let {
                            parseBeat(it, stringCount, zeroBasedStrings, useGpDurationForDurationField)
                        }
                    },
                )
            }
        } else {
            val beatsArr = mObj.field("beats")?.asArray()
            if (beatsArr != null) {
                listOf(
                    Voice(
                        beats = beatsArr.items.mapNotNull { bItem ->
                            bItem.asObject()?.let {
                                parseBeat(it, stringCount, zeroBasedStrings, useGpDurationForDurationField)
                            }
                        },
                    ),
                )
            } else {
                emptyList()
            }
        }

        return Bar(masterBarIndex = mbIdx, voices = voices)
    }

    private fun parseBeat(
        bObj: JsonObject,
        stringCount: Int,
        zeroBasedStrings: Boolean,
        useGpDurationForDurationField: Boolean,
    ): Beat {
        val duration = parseBeatDuration(bObj, useGpDurationForDurationField)
        val dotCount = bObj.firstInt("dots") ?: 0
        val isDotted = dotCount >= 1 || bObj.firstBool("dotted", "isDotted") == true
        val tuplet = parseTuplet(bObj.field("tuplet"))
        val dynamic = parseDynamic(bObj.field("dynamic") ?: bObj.field("velocity"), defaultValue = 95)

        val chordVal = bObj.field("chord") ?: bObj.field("chordName")
        val chordName = when (chordVal) {
            is JsonString -> chordVal.value.trim().takeIf { it.isNotEmpty() }
            is JsonObject -> chordVal.firstString("text", "name")?.trim()?.takeIf { it.isNotEmpty() }
            else -> null
        }

        val text = bObj.firstString("text", "freeText", "lyrics")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        val beatPalmMute = bObj.firstBool("palmMute", "palmMuted", "pm") == true
        val beatLetRing = bObj.firstBool("letRing") == true

        val beatEffects = BeatEffects(
            vibrato = parseVibrato(bObj.field("vibrato")),
            fadeIn = bObj.firstBool("fadeIn") == true,
            slap = bObj.firstBool("slap") == true,
            pop = bObj.firstBool("pop") == true,
            tapping = bObj.firstBool("tapping", "tap") == true,
            brushDirection = parseBrushDirection(bObj.field("brush") ?: bObj.field("brushDirection")),
            arpeggio = bObj.firstBool("arpeggio") == true,
            tremoloBar = parseBendPoints(bObj.field("tremoloBar") ?: bObj.field("whammy")),
            hasRasgueado = bObj.firstBool("rasgueado", "hasRasgueado") == true,
            pickStroke = parsePickStroke(bObj.field("pickStroke")),
        )

        val explicitEmpty = bObj.firstBool("empty", "isEmpty") == true
        val explicitRest = bObj.firstBool("rest", "isRest") == true
        val notesArr = bObj.field("notes")?.asArray()
        val notes = if (explicitRest || explicitEmpty) {
            emptyList()
        } else {
            notesArr?.items?.mapNotNull { nItem ->
                nItem.asObject()?.let {
                    parseNote(
                        nObj = it,
                        stringCount = stringCount,
                        zeroBasedStrings = zeroBasedStrings,
                        beatDynamic = dynamic,
                        beatPalmMute = beatPalmMute,
                        beatLetRing = beatLetRing,
                    )
                }
            }.orEmpty()
        }

        val isEmpty = explicitEmpty
        val isRest = explicitRest || (!isEmpty && notes.isEmpty())

        return Beat(
            duration = duration,
            isDotted = isDotted,
            tuplet = tuplet,
            isRest = isRest,
            isEmpty = isEmpty,
            text = text,
            chordName = chordName,
            dynamic = dynamic,
            notes = notes,
            effects = beatEffects,
        )
    }

    private fun parseBeatDuration(bObj: JsonObject, useGpDurationForDurationField: Boolean): Duration {
        val gpVal = bObj.firstInt("gpValue", "gpDuration")
        if (gpVal != null) return Duration.fromGpValue(gpVal)

        val typeNode = bObj.field("type") ?: bObj.field("division") ?: bObj.field("denominator")
        if (typeNode != null) {
            parseDurationValue(typeNode, preferGpInt = false)?.let { return it }
        }

        val durNode = bObj.field("duration") ?: bObj.field("noteValue") ?: bObj.field("value")
        if (durNode != null) {
            parseDurationValue(durNode, preferGpInt = useGpDurationForDurationField)?.let { return it }
        }

        return Duration.QUARTER
    }

    private fun parseDurationValue(value: JsonValue, preferGpInt: Boolean): Duration? {
        return when (value) {
            is JsonString -> {
                val s = value.value.trim().lowercase()
                s.toIntOrNull()?.let { n -> return mapDurationInt(n, preferGpInt) }
                when (s) {
                    "whole", "w" -> Duration.WHOLE
                    "half", "h" -> Duration.HALF
                    "quarter", "q" -> Duration.QUARTER
                    "eighth", "eight", "8th", "e" -> Duration.EIGHTH
                    "16th", "sixteenth", "s" -> Duration.SIXTEENTH
                    "32nd", "thirtysecond", "thirty_second", "thirty-second", "t" -> Duration.THIRTY_SECOND
                    "64th", "sixtyfourth", "sixty_fourth", "sixty-fourth" -> Duration.SIXTY_FOURTH
                    else -> null
                }
            }
            is JsonNumber -> value.asInt()?.let { mapDurationInt(it, preferGpInt) }
            else -> null
        }
    }

    private fun mapDurationInt(n: Int, preferGpInt: Boolean): Duration? {
        if (preferGpInt && n in -2..4) {
            return Duration.fromGpValue(n)
        }
        return when (n) {
            1 -> Duration.WHOLE
            2 -> Duration.HALF
            4 -> Duration.QUARTER
            8 -> Duration.EIGHTH
            16 -> Duration.SIXTEENTH
            32 -> Duration.THIRTY_SECOND
            64 -> Duration.SIXTY_FOURTH
            -2 -> Duration.WHOLE
            -1 -> Duration.HALF
            0 -> Duration.QUARTER
            else -> null
        }
    }

    private fun parseTuplet(value: JsonValue?): Tuplet? {
        return when (value) {
            is JsonNumber -> {
                val enters = value.asInt() ?: return null
                if (enters <= 1) null else Tuplet(enters, defaultTupletTimes(enters))
            }
            is JsonObject -> {
                val enters = value.firstInt("enters", "numerator", "num") ?: return null
                val times = value.firstInt("times", "denominator", "den") ?: defaultTupletTimes(enters)
                if (enters > 0 && times > 0) Tuplet(enters, times) else null
            }
            is JsonArray -> {
                val enters = value[0]?.asInt() ?: return null
                val times = value[1]?.asInt() ?: defaultTupletTimes(enters)
                if (enters > 0 && times > 0) Tuplet(enters, times) else null
            }
            is JsonString -> {
                val parts = value.value.trim().split(':', '/')
                val enters = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: return null
                val times = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: defaultTupletTimes(enters)
                if (enters > 1 && times > 0) Tuplet(enters, times) else null
            }
            else -> null
        }
    }

    private fun defaultTupletTimes(enters: Int): Int = when (enters) {
        3 -> 2
        5, 6, 7 -> 4
        9, 10, 11, 12, 13, 14, 15 -> 8
        else -> {
            var pow = 1
            while (pow * 2 < enters) pow *= 2
            pow
        }
    }

    private fun parseNote(
        nObj: JsonObject,
        stringCount: Int,
        zeroBasedStrings: Boolean,
        beatDynamic: Int,
        beatPalmMute: Boolean,
        beatLetRing: Boolean,
    ): Note {
        val rawString = nObj.firstInt("string") ?: if (zeroBasedStrings) 0 else 1
        val oneBased = if (zeroBasedStrings) rawString + 1 else rawString
        val stringNumber = if (stringCount > 0) {
            oneBased.coerceIn(1, stringCount)
        } else {
            oneBased.coerceAtLeast(1)
        }

        val fretNode = nObj.field("fret") ?: nObj.field("element")
        val fretStr = fretNode?.asString()?.trim()
        val rawFretInt = fretStr?.toIntOrNull() ?: fretNode?.asInt()
        val isDeadFromFret = fretStr.equals("x", ignoreCase = true) || (rawFretInt != null && rawFretInt < 0)
        val fret = if (isDeadFromFret) 0 else (rawFretInt ?: 0).coerceAtLeast(0)

        val tieNode = nObj.field("tie") ?: nObj.field("isTied") ?: nObj.field("tied")
        val isTied = when (tieNode) {
            is JsonBool -> tieNode.value
            is JsonString -> tieNode.value.trim().lowercase() in setOf("true", "stop", "destination", "end", "yes")
            is JsonObject -> tieNode.firstBool("destination", "isTied", "value") ?: true
            else -> false
        }

        val isDead = isDeadFromFret || nObj.firstBool("dead", "x", "isDead", "muted") == true
        val isGhost = nObj.firstBool("ghost", "isGhost") == true
        val dynamic = parseDynamic(nObj.field("dynamic") ?: nObj.field("velocity"), defaultValue = beatDynamic)

        val bendPoints = parseBendPoints(nObj.field("bend") ?: nObj.field("bendPoints"))
        val slideTypes = parseSlideTypes(nObj.field("slide") ?: nObj.field("slides") ?: nObj.field("slideTypes"))
        val harmonic = parseHarmonic(nObj.field("harmonic") ?: nObj.field("harmonicType"))
        val vibrato = parseVibrato(nObj.field("vibrato"))
        val palmMute = beatPalmMute || nObj.firstBool("palmMute", "palmMuted", "pm") == true
        val letRing = beatLetRing || nObj.firstBool("letRing") == true
        val hopo = nObj.firstBool("hammerOn", "pullOff", "hp", "hopo", "hammerOnPullOff") == true
        val staccato = nObj.firstBool("staccato") == true
        val accent = nObj.firstBool("accent", "accentuated") == true
        val heavyAccent = nObj.firstBool("heavyAccent", "heavyAccentuated") == true

        val trillNode = nObj.field("trill") ?: nObj.field("trillFret")
        val trillFret = when (trillNode) {
            is JsonNumber -> trillNode.asInt()
            is JsonObject -> trillNode.firstInt("fret")
            else -> null
        }

        val tremoloPickNode = nObj.field("tremoloPicking")
        val tremoloPicking = when (tremoloPickNode) {
            is JsonBool -> if (tremoloPickNode.value) Duration.THIRTY_SECOND else null
            is JsonString, is JsonNumber -> parseDurationValue(tremoloPickNode, preferGpInt = false)
            else -> null
        }

        val effects = NoteEffects(
            bendPoints = bendPoints,
            slideTypes = slideTypes,
            harmonic = harmonic,
            vibrato = vibrato,
            palmMute = palmMute,
            letRing = letRing,
            hammerOnPullOff = hopo,
            staccato = staccato,
            accent = accent,
            heavyAccent = heavyAccent,
            trillFret = trillFret,
            tremoloPicking = tremoloPicking,
        )

        return Note(
            string = stringNumber,
            fret = fret,
            isTied = isTied,
            isDead = isDead,
            isGhost = isGhost,
            dynamic = dynamic,
            effects = effects,
        )
    }

    private fun parseBendPoints(value: JsonValue?): List<BendPoint> {
        return when (value) {
            is JsonArray -> value.items.mapNotNull { parseSingleBendPoint(it.asObject()) }
            is JsonObject -> {
                val pts = value.field("points")?.asArray()
                if (pts != null) {
                    pts.items.mapNotNull { parseSingleBendPoint(it.asObject()) }
                } else {
                    val v = parseBendMagnitude(value) ?: return emptyList()
                    listOf(BendPoint(0, 0), BendPoint(50, v), BendPoint(100, v))
                }
            }
            is JsonNumber -> {
                val v = scaleBendValue(value.asDouble() ?: return emptyList(), isTone = true)
                listOf(BendPoint(0, 0), BendPoint(50, v), BendPoint(100, v))
            }
            is JsonBool -> {
                if (value.value) listOf(BendPoint(0, 0), BendPoint(50, 100), BendPoint(100, 100)) else emptyList()
            }
            else -> emptyList()
        }
    }

    private fun parseSingleBendPoint(obj: JsonObject?): BendPoint? {
        if (obj == null) return null
        val position = (obj.firstNumber("position", "pos", "offset")?.asDouble()?.roundToInt() ?: 0)
            .coerceIn(0, 100)
        val value = parseBendMagnitude(obj) ?: 0
        val vibrato = obj.firstBool("vibrato") == true
        return BendPoint(position = position, value = value, vibrato = vibrato)
    }

    private fun parseBendMagnitude(obj: JsonObject): Int? {
        obj.field("semitones")?.asDouble()?.let { return (it * 50.0).roundToInt() }
        obj.field("tone")?.asDouble()?.let { return scaleBendValue(it, isTone = true) }
        obj.field("value")?.asDouble()?.let { raw ->
            val rawStr = (obj.field("value") as? JsonNumber)?.raw.orEmpty()
            val isFractional = rawStr.contains('.') && abs(raw) <= 4.0
            return scaleBendValue(raw, isTone = isFractional)
        }
        return null
    }

    private fun scaleBendValue(raw: Double, isTone: Boolean): Int {
        if (raw == 0.0) return 0
        return if (isTone && abs(raw) <= 4.0) {
            (raw * 100.0).roundToInt()
        } else {
            raw.roundToInt()
        }
    }

    private fun parseSlideTypes(value: JsonValue?): Set<SlideType> {
        return when (value) {
            is JsonBool -> if (value.value) setOf(SlideType.SHIFT) else emptySet()
            is JsonString -> mapSlideString(value.value)?.let { setOf(it) } ?: emptySet()
            is JsonArray -> {
                val set = LinkedHashSet<SlideType>()
                for (item in value.items) {
                    val s = item.asString() ?: continue
                    mapSlideString(s)?.let { set.add(it) }
                }
                set
            }
            is JsonNumber -> {
                val mask = value.asInt() ?: 0
                val set = LinkedHashSet<SlideType>()
                if ((mask and 0x01) != 0) set.add(SlideType.SHIFT)
                if ((mask and 0x02) != 0) set.add(SlideType.LEGATO)
                if ((mask and 0x04) != 0) set.add(SlideType.OUT_DOWN)
                if ((mask and 0x08) != 0) set.add(SlideType.OUT_UP)
                if ((mask and 0x10) != 0) set.add(SlideType.IN_BELOW)
                if ((mask and 0x20) != 0) set.add(SlideType.IN_ABOVE)
                set
            }
            else -> emptySet()
        }
    }

    private fun mapSlideString(raw: String): SlideType? = when (raw.trim().lowercase()) {
        "shift", "slide", "s" -> SlideType.SHIFT
        "legato", "l" -> SlideType.LEGATO
        "outdown", "out_down", "out-down", "down" -> SlideType.OUT_DOWN
        "outup", "out_up", "out-up", "up" -> SlideType.OUT_UP
        "inbelow", "in_below", "in-below", "below" -> SlideType.IN_BELOW
        "inabove", "in_above", "in-above", "above" -> SlideType.IN_ABOVE
        else -> null
    }

    private fun parseHarmonic(value: JsonValue?): HarmonicType? {
        return when (value) {
            is JsonBool -> if (value.value) HarmonicType.NATURAL else null
            is JsonString -> mapHarmonicString(value.value)
            is JsonObject -> {
                val typeStr = value.firstString("type", "harmonicType", "name")
                if (typeStr != null) mapHarmonicString(typeStr) else HarmonicType.NATURAL
            }
            else -> null
        }
    }

    private fun mapHarmonicString(raw: String): HarmonicType? = when (raw.trim().lowercase()) {
        "natural", "nh", "n" -> HarmonicType.NATURAL
        "artificial", "ah", "a" -> HarmonicType.ARTIFICIAL
        "tap", "tapped", "th", "t" -> HarmonicType.TAPPED
        "pinch", "ph", "p" -> HarmonicType.PINCH
        "semi", "sh", "s" -> HarmonicType.SEMI
        "none", "" -> null
        else -> HarmonicType.NATURAL
    }

    private fun parseVibrato(value: JsonValue?): Boolean = when (value) {
        is JsonBool -> value.value
        is JsonString -> {
            val s = value.value.trim().lowercase()
            s.isNotEmpty() && s != "none" && s != "false" && s != "off"
        }
        is JsonNumber -> (value.asInt() ?: 0) > 0
        else -> false
    }

    private fun parseBrushDirection(value: JsonValue?): BrushDirection = when (value) {
        is JsonString -> when (value.value.trim().lowercase()) {
            "up" -> BrushDirection.UP
            "down" -> BrushDirection.DOWN
            else -> BrushDirection.NONE
        }
        is JsonObject -> when (value.firstString("direction")?.trim()?.lowercase()) {
            "up" -> BrushDirection.UP
            "down" -> BrushDirection.DOWN
            else -> BrushDirection.NONE
        }
        else -> BrushDirection.NONE
    }

    private fun parsePickStroke(value: JsonValue?): PickStroke = when (value) {
        is JsonString -> when (value.value.trim().lowercase()) {
            "up" -> PickStroke.UP
            "down" -> PickStroke.DOWN
            else -> PickStroke.NONE
        }
        is JsonObject -> when (value.firstString("direction")?.trim()?.lowercase()) {
            "up" -> PickStroke.UP
            "down" -> PickStroke.DOWN
            else -> PickStroke.NONE
        }
        else -> PickStroke.NONE
    }

    private fun parseDynamic(value: JsonValue?, defaultValue: Int): Int {
        return when (value) {
            is JsonNumber -> (value.asInt() ?: defaultValue).coerceIn(1, 127)
            is JsonString -> when (value.value.trim().uppercase()) {
                "PPP" -> 15
                "PP" -> 31
                "P" -> 47
                "MP" -> 63
                "MF" -> 79
                "F" -> 95
                "FF" -> 111
                "FFF" -> 127
                else -> value.value.trim().toIntOrNull()?.coerceIn(1, 127) ?: defaultValue
            }
            else -> defaultValue
        }
    }

    private fun parseColorRgb(value: JsonValue?, defaultColor: Int): Int {
        return when (value) {
            is JsonNumber -> value.asInt() ?: defaultColor
            is JsonString -> {
                val hex = value.value.trim().removePrefix("#")
                hex.toIntOrNull(16) ?: defaultColor
            }
            is JsonArray -> {
                val r = value[0]?.asInt() ?: return defaultColor
                val g = value[1]?.asInt() ?: return defaultColor
                val b = value[2]?.asInt() ?: return defaultColor
                ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
            }
            else -> defaultColor
        }
    }

    private fun parseNotices(value: JsonValue?): List<String> {
        return when (value) {
            is JsonArray -> value.items.mapNotNull { it.asString()?.trim() }.filter { it.isNotEmpty() }
            is JsonString -> value.value.lines().map { it.trim() }.filter { it.isNotEmpty() }
            else -> emptyList()
        }
    }

    private fun JsonObject.firstString(vararg keys: String): String? {
        for (k in keys) {
            val v = fields[k]?.asString()
            if (v != null) return v
        }
        return null
    }

    private fun JsonObject.firstInt(vararg keys: String): Int? {
        for (k in keys) {
            val v = fields[k]?.asInt()
            if (v != null) return v
        }
        return null
    }

    private fun JsonObject.firstNumber(vararg keys: String): JsonNumber? {
        for (k in keys) {
            val v = fields[k] as? JsonNumber
            if (v != null) return v
        }
        return null
    }

    private fun JsonObject.firstBool(vararg keys: String): Boolean? {
        for (k in keys) {
            val v = fields[k]?.asBool()
            if (v != null) return v
        }
        return null
    }

    companion object {
        private val STANDARD_GUITAR_TUNING = listOf(64, 59, 55, 50, 45, 40)

        private val KEY_NAME_TO_ACCIDENTALS = mapOf(
            "c" to 0, "am" to 0,
            "g" to 1, "em" to 1,
            "d" to 2, "bm" to 2,
            "a" to 3, "f#m" to 3,
            "e" to 4, "c#m" to 4,
            "b" to 5, "g#m" to 5,
            "f#" to 6, "d#m" to 6,
            "c#" to 7, "a#m" to 7,
            "f" to -1, "dm" to -1,
            "bb" to -2, "gm" to -2,
            "eb" to -3, "cm" to -3,
            "ab" to -4, "fm" to -4,
            "db" to -5, "bbm" to -5,
            "gb" to -6, "ebm" to -6,
            "cb" to -7, "abm" to -7,
        )
    }
}
