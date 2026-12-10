package com.guitarcraft.fixtures

import com.guitarcraft.model.*

/** Feature set a generated score may use; each binary writer / container only encodes what its dialect can express. */
internal enum class Dialect { GP3, GP4, GP5, GPX }

internal enum class Kind(
    val trackName: String,
    val strings: List<Int>,
    val percussion: Boolean = false,
    val capo: Int = 0,
    val fretCount: Int = 24,
) {
    LEAD("Lead Guitar", listOf(64, 59, 55, 50, 45, 40)),
    BASS("Bass", listOf(43, 38, 33, 28)),
    DRUMS("Drums", listOf(64, 59, 55, 50, 45, 40), percussion = true),
    SEVEN("Seven String", listOf(64, 59, 55, 50, 45, 40, 35), fretCount = 22),
    UKE("Ukulele", listOf(69, 64, 60, 67), capo = 2, fretCount = 15), // re-entrant tuning
}

/**
 * Deterministic generator of original test music (scales, arpeggios, fixed rhythm cells) used to build the
 * fixtures in code. Nothing here is derived from a real song.
 */
internal object ScoreGenerator {
    private class Slot(val d: Duration, val dotted: Boolean = false, val tuplet: Tuplet? = null, val rest: Boolean = false)

    private fun tupletTimes(n: Int) = when (n) { 3 -> 2; 5, 6, 7 -> 4; else -> 8 }

    private fun cell(spec: String): List<Slot> = spec.trim().split(' ').flatMap { tok ->
        val repeat = tok.substringAfter('*', "1").toInt()
        var t = tok.substringBefore('*')
        val rest = t.startsWith("r")
        if (rest) t = t.drop(1)
        val dotted = t.contains('.')
        t = t.replace(".", "")
        val letters = t.takeWhile { it.isLetter() }
        val tup = t.drop(letters.length).toIntOrNull()
        val d = when (letters) {
            "w" -> Duration.WHOLE; "h" -> Duration.HALF; "q" -> Duration.QUARTER; "e" -> Duration.EIGHTH
            "s" -> Duration.SIXTEENTH; "t" -> Duration.THIRTY_SECOND; else -> error("bad token $tok")
        }
        List(repeat) { Slot(d, dotted, tup?.let { Tuplet(it, tupletTimes(it)) }, rest) }
    }

    private val CELLS_4_4 = listOf(
        "q q q q", "e*8", "h q q", "q. e q q", "q e3*3 h", "s*4 q h", "q rq e e q", "e. s q h",
        "q s5*5 h", "w", "q q rq q", "e e q e e q",
    ).map(::cell)
    private val CELLS_3_4 = listOf("q q q", "h q", "e*6", "q. e q").map(::cell)
    private val CELLS_6_8 = listOf("e*6", "q. q.", "q e q e").map(::cell)
    private val TUPLET_BARS = listOf(
        "s5*5 s6*6 s7*7 q", // 5:4 6:4 7:4 sixteenth tuplets
        "t9*9 t10*10 h", // 9:8 10:8 thirty-second tuplets
        "t11*11 t12*12 t13*13 q",
    ).map(::cell)

    /** GPIF stores no marker colour; the reader always reports this one. */
    private const val GPIF_MARKER_RGB = 0x60A5FA

    private val SCALE = listOf(0, 2, 3, 5, 7, 8, 10, 12, 15, 5, 3, 0)
    private val DYN = listOf(79, 95, 111, 95)
    private val CHORDS = listOf("Am", "C", "G", "Dm7", "E5", "Cadd9")
    private val DRUM_STRING = mapOf(49 to 1, 42 to 2, 38 to 3, 36 to 6)

    fun masterBar(i: Int, n: Int, dialect: Dialect, tripletFeelAll: TripletFeel): MasterBar {
        val ts = when {
            i in 8..9 -> TimeSignature(3, 4)
            i == 10 -> TimeSignature(6, 8)
            else -> TimeSignature(4, 4)
        }
        return MasterBar(
            index = i,
            timeSignature = ts,
            keySignature = when { i >= 12 -> -3; i >= 4 -> 2; else -> 0 },
            isRepeatStart = i == 2,
            repeatCount = if (i == 5) 2 else 0,
            alternateEndingMask = when (i) { 6 -> 1; 7 -> 2; else -> 0 },
            isDoubleBar = i == 9 && n > 9,
            marker = when (i) {
                0 -> Marker("Intro", if (dialect == Dialect.GPX) GPIF_MARKER_RGB else 0xE8A23A)
                4 -> Marker("Verse", GPIF_MARKER_RGB)
                else -> null
            },
            tripletFeel = if (dialect == Dialect.GP5) {
                when (i) { 3, 4 -> TripletFeel.EIGHTH; 5 -> TripletFeel.SIXTEENTH; else -> TripletFeel.NONE }
            } else {
                tripletFeelAll
            },
        )
    }

    private fun midiChannels() = List(64) { i ->
        MidiChannel(
            instrument = if (i % 16 == 9) 0 else 24 + i % 8,
            volume = 100 - i % 5,
            balance = 64,
            chorus = i % 3,
            reverb = 20 + i % 7,
            phaser = 0,
            tremolo = 0,
        )
    }

    /**
     * @param barCount number of master bars (>= 15 also exercises the tuplet cells, >= 12 the key/time changes)
     * @param tripletFeelAll GP3/GP4/GPX only: one triplet feel for every bar (the binary header has a single flag)
     */
    fun generate(
        dialect: Dialect,
        title: String,
        kinds: List<Kind>,
        barCount: Int,
        tempo: Int,
        tripletFeelAll: TripletFeel = TripletFeel.NONE,
        lyrics: Boolean = dialect != Dialect.GP3,
        tempoChange: Boolean = false,
    ): Score {
        val masterBars = List(barCount) { masterBar(it, barCount, dialect, tripletFeelAll) }
        val voiceCount = if (dialect == Dialect.GP5) 2 else 1
        val tracks = kinds.mapIndexed { k, kind ->
            val fx = FxPicker(dialect, kind, k)
            val bars = masterBars.mapIndexed { b, mb ->
                val cells = when {
                    b >= 12 && mb.timeSignature == TimeSignature(4, 4) && b - 12 < TUPLET_BARS.size -> TUPLET_BARS[b - 12]
                    mb.timeSignature == TimeSignature(3, 4) -> CELLS_3_4[(b + k) % CELLS_3_4.size]
                    mb.timeSignature == TimeSignature(6, 8) -> CELLS_6_8[(b + k) % CELLS_6_8.size]
                    else -> CELLS_4_4[(b * 5 + k * 3) % CELLS_4_4.size]
                }
                val beats = cells.mapIndexed { j, slot -> beatFor(kind, k, b, j, slot, fx, dialect, tempoChange && k == 0 && b == 4 && j == 0) }
                val voices = buildList {
                    add(Voice(beats))
                    if (voiceCount == 2) {
                        val second = if (kind == Kind.LEAD && b % 3 == 1 && mb.timeSignature == TimeSignature(4, 4)) {
                            listOf(Beat(duration = Duration.WHOLE, notes = listOf(Note(1, 12))))
                        } else {
                            emptyList()
                        }
                        add(Voice(second))
                    }
                }
                Bar(masterBarIndex = b, voices = voices)
            }
            Track(
                index = k,
                name = kind.trackName,
                isPercussion = kind.percussion,
                strings = kind.strings,
                capo = kind.capo,
                fretCount = kind.fretCount,
                port = 1,
                channel = if (kind.percussion) 10 else 2 * k + 1,
                effectChannel = if (kind.percussion) 11 else 2 * k + 2,
                colorRgb = listOf(0xE8A23A, 0x60A5FA, 0xC0C0C0, 0x8FBF6A, 0xB57EDC)[k % 5],
                bars = bars,
                lyrics = if (lyrics && k == 0) {
                    listOf(LyricLine(0, "la la la la - sol fa mi"), LyricLine(2, "re do re mi"))
                } else {
                    emptyList()
                },
            )
        }
        return Score(
            title = title,
            subtitle = "Generated fixture",
            artist = "GuitarCraft Test Band",
            album = "Álbum de Teste",
            words = if (dialect == Dialect.GP5 || dialect == Dialect.GPX) "Original lyrics" else "",
            music = "Sintético",
            copyright = "Public domain (generated in code)",
            tabAuthor = "GuitarCraft tests",
            instructions = "Test data only",
            notices = listOf("Generated by GuitarCraft test fixtures", "Original material — no real song"),
            tempo = tempo,
            tempoName = if (dialect == Dialect.GP5) "Moderate" else "",
            masterBars = masterBars,
            tracks = tracks,
            midiChannels = midiChannels(),
        )
    }

    private fun beatFor(kind: Kind, k: Int, b: Int, j: Int, slot: Slot, fx: FxPicker, dialect: Dialect, tempoChange: Boolean): Beat {
        val base = Beat(
            duration = slot.d, isDotted = slot.dotted, tuplet = slot.tuplet, isRest = slot.rest,
            automation = if (tempoChange) BeatAutomation(tempoBpm = 140) else null,
        )
        if (slot.rest) return base
        val dyn = DYN[(b + j) % DYN.size]
        var notes: List<Note>
        var chord: String? = null
        val n = kind.strings.size
        when {
            kind.percussion -> {
                val hits = buildList {
                    if (j == 0 && b % 4 == 0) add(49)
                    add(42)
                    if (j % 4 == 2) add(38)
                    if (j % 4 == 0) add(36)
                }
                notes = hits.map { Note(DRUM_STRING.getValue(it), it, dynamic = dyn) }.sortedBy { it.string }
            }
            kind == Kind.LEAD && j % 4 == 3 -> {
                val s0 = (b + j) % (n - 2) + 1
                notes = listOf(Note(s0, 0, dynamic = dyn), Note(s0 + 1, 2, dynamic = dyn), Note(s0 + 2, 2, dynamic = dyn))
                chord = CHORDS[(b + j) % CHORDS.size]
            }
            else -> {
                val s = 1 + (b + 2 * j + k) % n
                val fret = if (kind == Kind.BASS) listOf(0, 0, 3, 5, 7, 5, 3, 0)[(b + j) % 8] else SCALE[(b * 2 + j * 3 + k) % SCALE.size]
                notes = listOf(Note(s, minOf(fret, kind.fretCount), dynamic = dyn))
            }
        }
        var beat = base.copy(notes = notes, chordName = chord)
        if (j == 0 && b % 5 == 0 && !kind.percussion) beat = beat.copy(text = "Riff $b")
        beat = fx.apply(beat)
        // chord members get slightly different velocities in the binary dialects (each note stores its own);
        // GPIF keeps one dynamic per beat.
        if (dialect != Dialect.GPX && beat.notes.size > 1) {
            beat = beat.copy(notes = beat.notes.mapIndexed { i, nt -> if (i == 1) nt.copy(dynamic = (nt.dynamic - 16).coerceAtLeast(15)) else nt })
        }
        return beat.copy(dynamic = beat.notes.firstOrNull()?.dynamic ?: 95)
    }

    /** Cycles through the effects a dialect can express so that every one appears several times per track. */
    private class FxPicker(private val dialect: Dialect, private val kind: Kind, k: Int) {
        private var noteCounter = k * 7
        private var beatCounter = k * 3
        private val noteFx = noteEffects(dialect, kind)
        private val beatFx = beatEffects(dialect)

        fun apply(beat: Beat): Beat {
            var out = beat
            if (noteFx.isNotEmpty() && beat.notes.isNotEmpty()) {
                val c = noteCounter++ % (noteFx.size + 3)
                if (c < noteFx.size) out = out.copy(notes = listOf(noteFx[c](out.notes.first())) + out.notes.drop(1))
            }
            if (beatFx.isNotEmpty() && !kind.percussion && beat.notes.isNotEmpty()) {
                val c = beatCounter++
                if (c % 3 == 1) out = out.copy(effects = beatFx[(c / 3) % beatFx.size])
            }
            return out
        }
    }

    private fun fx(f: NoteEffects.() -> NoteEffects): (Note) -> Note = { it.copy(effects = it.effects.f()) }

    private fun noteEffects(dialect: Dialect, kind: Kind): List<(Note) -> Note> {
        if (kind.percussion) {
            return listOf(fx { copy(accent = true) }, { it.copy(isGhost = true) }, fx { copy(heavyAccent = true) })
        }
        val bend = if (dialect == Dialect.GPX) {
            listOf(BendPoint(0, 0), BendPoint(50, 4), BendPoint(100, 4))
        } else {
            listOf(BendPoint(0, 0), BendPoint(6, 4), BendPoint(12, 4))
        }
        val common = listOf<(Note) -> Note>(
            fx { copy(bendPoints = bend) },
            fx { copy(slideTypes = setOf(SlideType.SHIFT)) },
            fx { copy(hammerOnPullOff = true) },
            fx { copy(letRing = true) },
            fx { copy(accent = true) },
            fx { copy(heavyAccent = true) },
            { it.copy(isGhost = true) },
            { it.copy(isDead = true) },
            { it.copy(isTied = true) },
            fx { copy(graceNote = GraceNote(fret = 2, duration = Duration.THIRTY_SECOND, isSlide = true)) },
            fx { copy(graceNote = GraceNote(fret = 0, duration = Duration.SIXTY_FOURTH, isHopo = true)) },
            fx { copy(leftFinger = LeftHandFinger.INDEX, rightFinger = RightHandFinger.P) },
            fx { copy(leftFinger = LeftHandFinger.PINKY) },
        )
        if (dialect == Dialect.GP3) return common
        val v4 = common + listOf<(Note) -> Note>(
            fx { copy(vibrato = true) },
            fx { copy(palmMute = true) },
            fx { copy(staccato = true) },
            fx { copy(harmonic = HarmonicType.NATURAL) },
            fx { copy(harmonic = HarmonicType.ARTIFICIAL) },
            fx { copy(harmonic = HarmonicType.TAPPED) },
            fx { copy(harmonic = HarmonicType.PINCH) },
            fx { copy(harmonic = HarmonicType.SEMI) },
            fx { copy(trillFret = 5) },
            fx { copy(tremoloPicking = Duration.SIXTEENTH) },
            fx { copy(tremoloPicking = Duration.EIGHTH) },
            fx { copy(slideTypes = setOf(SlideType.LEGATO)) },
            fx { copy(slideTypes = setOf(SlideType.OUT_DOWN)) },
            fx { copy(slideTypes = setOf(SlideType.OUT_UP)) },
            fx { copy(slideTypes = setOf(SlideType.IN_BELOW)) },
            fx { copy(slideTypes = setOf(SlideType.IN_ABOVE)) },
        )
        return if (dialect == Dialect.GP4) {
            v4
        } else {
            v4 + listOf<(Note) -> Note>(
                fx { copy(slideTypes = setOf(SlideType.LEGATO, SlideType.IN_ABOVE)) },
                fx { copy(graceNote = GraceNote(fret = 3, duration = Duration.SIXTEENTH, onBeat = true)) },
                fx { copy(vibrato = true, palmMute = true, letRing = true) },
            )
        }
    }

    private fun beatEffects(dialect: Dialect): List<BeatEffects> {
        val tremolo = if (dialect == Dialect.GPX) emptyList() else listOf(BendPoint(0, 0), BendPoint(6, -4), BendPoint(12, 0))
        val base = listOf(
            BeatEffects(vibrato = true),
            BeatEffects(fadeIn = true),
            BeatEffects(slap = true),
            BeatEffects(pop = true),
            BeatEffects(tapping = true),
            BeatEffects(brushDirection = BrushDirection.DOWN),
            BeatEffects(brushDirection = BrushDirection.UP),
            BeatEffects(arpeggio = true),
        )
        return when (dialect) {
            Dialect.GP3 -> base + BeatEffects(tremoloBar = listOf(BendPoint(0, -4)))
            Dialect.GPX -> base
            else -> base + listOf(
                BeatEffects(tremoloBar = tremolo),
                BeatEffects(hasRasgueado = true),
                BeatEffects(pickStroke = PickStroke.UP),
                BeatEffects(pickStroke = PickStroke.DOWN),
                BeatEffects(vibrato = true, brushDirection = BrushDirection.DOWN, pickStroke = PickStroke.DOWN),
            )
        }
    }

    /** Length of [bar]'s first voice in whole notes (tuplets scaled), for generator self-checks. */
    fun voiceLength(beats: List<Beat>): Double = beats.sumOf { b ->
        val base = 1.0 / b.duration.denominator
        val dotted = if (b.isDotted) base * 1.5 else base
        b.tuplet?.let { dotted * it.times / it.enters } ?: dotted
    }
}
