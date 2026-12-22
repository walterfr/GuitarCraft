package com.guitarcraft.model

import kotlin.math.abs

/** Normalized rational number for durations and tuplets. */
data class Rational(val numerator: Int, val denominator: Int) {
    init {
        require(denominator != 0) { "Denominator must not be zero" }
    }

    fun normalized(): Rational {
        val sign = if (denominator < 0) -1 else 1
        val n = numerator * sign
        val d = abs(denominator)
        val g = gcd(abs(n), d)
        return Rational(n / g, d / g)
    }

    companion object {
        private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
    }
}

data class Score(
    val title: String = "",
    val subtitle: String = "",
    val artist: String = "",
    val album: String = "",
    val words: String = "",
    val music: String = "",
    val copyright: String = "",
    val tabAuthor: String = "",
    val instructions: String = "",
    val notices: List<String> = emptyList(),
    val tempo: Int = 120,
    val tempoName: String = "",
    val masterBars: List<MasterBar> = emptyList(),
    val tracks: List<Track> = emptyList(),
    val midiChannels: List<MidiChannel> = emptyList(),
) {
    /** The MIDI channel of the track at [index]: by port and channel in the 64-entry table of GP3 to GP5, else by position. */
    fun midiChannelOf(track: Track, index: Int): MidiChannel? {
        val byPosition = if (midiChannels.size == 64) (track.port - 1).coerceAtLeast(0) * 16 + track.channel - 1 else index
        return midiChannels.getOrNull(byPosition) ?: midiChannels.getOrNull(track.channel - 1)
    }
}

enum class BarDirection(val symbol: String, val label: String) {
    SEGNO("𝄋", "Segno"),
    CODA("𝄌", "Coda"),
    TO_CODA("To 𝄌", "To Coda"),
    DC("D.C.", "Da Capo"),
    DC_AL_FINE("D.C. al Fine", "D.C. al Fine"),
    DC_AL_CODA("D.C. al Coda", "D.C. al Coda"),
    DS("D.S.", "Dal Segno"),
    DS_AL_CODA("D.S. al Coda", "D.S. al Coda"),
    DS_AL_FINE("D.S. al Fine", "D.S. al Fine"),
    FINE("Fine", "Fine"),
}

data class BeatAutomation(
    val tempoBpm: Int? = null,
    val volume: Int? = null,
    val balance: Int? = null,
)

data class MasterBar(
    val index: Int,
    val timeSignature: TimeSignature = TimeSignature(4, 4),
    val keySignature: Int = 0,
    val isRepeatStart: Boolean = false,
    val repeatCount: Int = 0,
    val alternateEndingMask: Int = 0,
    val isDoubleBar: Boolean = false,
    val marker: Marker? = null,
    val tripletFeel: TripletFeel = TripletFeel.NONE,
    val directions: Set<BarDirection> = emptySet(),
    /** Free time (senza misura): no time signature shown, bar length = sum of beats. */
    val isFreeTime: Boolean = false,
    /** Pickup (anacrusis) bar; only meaningful on bar 0. Bar length = sum of beats. Bars stay 1-based. */
    val isAnacrusis: Boolean = false,
    /** End barline style. NORMAL falls back to [isDoubleBar]; repeats override at render time. */
    val barline: BarlineStyle = BarlineStyle.NORMAL,
    /** Manual Design Mode width multiplier for this bar's content (1 = automatic proportional spacing). */
    val widthScale: Float = 1f,
) {
    companion object {
        const val MIN_WIDTH_SCALE = 0.5f
        const val MAX_WIDTH_SCALE = 3f
    }

    /** Bar is allowed to differ from the time signature length. */
    val hasFlexibleLength: Boolean get() = isFreeTime || isAnacrusis

    /** Effective end barline, merging legacy [isDoubleBar]. */
    val endBarline: BarlineStyle
        get() = if (barline == BarlineStyle.NORMAL && isDoubleBar) BarlineStyle.DOUBLE else barline
}

enum class BarlineStyle { NORMAL, DOUBLE, FINAL, DASHED, INVISIBLE }

/** True when a time signature glyph should be drawn at the start of this bar. Free-time bars never show one. */
fun MasterBar.showsTimeSignatureAfter(prev: MasterBar?): Boolean =
    !isFreeTime && (prev == null || prev.isFreeTime || prev.timeSignature != timeSignature)

data class TimeSignature(val numerator: Int, val denominator: Int)

data class Marker(val title: String, val colorRgb: Int)

enum class TripletFeel {
    NONE,
    EIGHTH,
    SIXTEENTH,
}

data class MidiChannel(
    val instrument: Int,
    val volume: Int,
    val balance: Int,
    val chorus: Int,
    val reverb: Int,
    val phaser: Int,
    val tremolo: Int,
)

/**
 * [strings] holds MIDI pitches ordered from highest string (string 1) to lowest string.
 */
data class Track(
    val index: Int,
    val name: String,
    val isPercussion: Boolean,
    val strings: List<Int>,
    val capo: Int = 0,
    val fretCount: Int = 24,
    val port: Int = 1,
    val channel: Int = 1,
    val effectChannel: Int = 2,
    val colorRgb: Int = 0,
    val bars: List<Bar> = emptyList(),
    /** Lyrics lines (GP3-GP5 hold up to 5 for one track; GPIF per track). Syllables follow the track's non-rest beats from [LyricLine.startBar]. */
    val lyrics: List<LyricLine> = emptyList(),
    /** Per-track amp/pedalboard effects; defaults are bypass. */
    val fx: TrackFx = TrackFx(),
    /** Standard notation on two staves (treble + bass, split at middle C); ignored for percussion. */
    val grandStaff: Boolean = false,
) {
    /** One staff in bass clef: the tuning averages at most G2, as basses do. Low guitar tunings (drop, baritone, 7 and 8 strings) stay above it. */
    val useBassClef: Boolean
        get() = !grandStaff && !isPercussion && strings.isNotEmpty() &&
            strings.sum().toDouble() / strings.size <= BASS_CLEF_MAX_AVG_MIDI

    private companion object {
        const val BASS_CLEF_MAX_AVG_MIDI = 43.0
    }
}

/** 3-band EQ gains in dB (about -12..+12), overdrive [drive] 0..1 and reverb [reverb] mix 0..1. All zero = bypass. */
data class TrackFx(
    val lowDb: Float = 0f,
    val midDb: Float = 0f,
    val highDb: Float = 0f,
    val drive: Float = 0f,
    val reverb: Float = 0f,
) {
    val isBypass: Boolean get() = lowDb == 0f && midDb == 0f && highDb == 0f && drive == 0f && reverb == 0f
}

/** One lyrics line: [text] split into syllables (space or '-') attached to successive played beats starting at 0-based [startBar]. */
data class LyricLine(val startBar: Int, val text: String)

data class Bar(
    val masterBarIndex: Int,
    val voices: List<Voice> = emptyList(),
)

data class Voice(
    val beats: List<Beat> = emptyList(),
)

data class Beat(
    val duration: Duration = Duration.QUARTER,
    val isDotted: Boolean = false,
    /** Double augmentation dot (x 7/4); mutually exclusive with [isDotted]. */
    val isDoubleDotted: Boolean = false,
    val tuplet: Tuplet? = null,
    val isRest: Boolean = false,
    val isEmpty: Boolean = false,
    val text: String? = null,
    val chordName: String? = null,
    val dynamic: Int = 95,
    val notes: List<Note> = emptyList(),
    val effects: BeatEffects = BeatEffects(),
    val automation: BeatAutomation? = null,
) {
    /** Augmentation dots: 0, 1 or 2. */
    val dotCount: Int get() = if (isDoubleDotted) 2 else if (isDotted) 1 else 0

    /** Applies this beat's augmentation dots to [base] ticks (x3/2 or x7/4). */
    fun augment(base: Long): Long = when (dotCount) {
        2 -> base * 7L / 4L
        1 -> base * 3L / 2L
        else -> base
    }
}

enum class Duration(val gpValue: Int, val denominator: Int) {
    WHOLE(-2, 1),
    HALF(-1, 2),
    QUARTER(0, 4),
    EIGHTH(1, 8),
    SIXTEENTH(2, 16),
    THIRTY_SECOND(3, 32),
    SIXTY_FOURTH(4, 64),
    ;

    companion object {
        fun fromGpValue(v: Int): Duration =
            entries.firstOrNull { it.gpValue == v } ?: QUARTER
    }
}

data class Tuplet(val enters: Int, val times: Int)

enum class BrushDirection { NONE, UP, DOWN }

enum class PickStroke { NONE, UP, DOWN }

data class BeatEffects(
    val vibrato: Boolean = false,
    val fadeIn: Boolean = false,
    val slap: Boolean = false,
    val pop: Boolean = false,
    val tapping: Boolean = false,
    val brushDirection: BrushDirection = BrushDirection.NONE,
    val arpeggio: Boolean = false,
    val tremoloBar: List<BendPoint> = emptyList(),
    val hasRasgueado: Boolean = false,
    val pickStroke: PickStroke = PickStroke.NONE,
)

data class Note(
    val string: Int,
    val fret: Int,
    val isTied: Boolean = false,
    val isDead: Boolean = false,
    val isGhost: Boolean = false,
    val dynamic: Int = 95,
    val effects: NoteEffects = NoteEffects(),
    val forcedAccidental: ForcedAccidental = ForcedAccidental.NONE,
)

/** User-forced spelling of a note in standard notation. */
enum class ForcedAccidental { NONE, SHARP, FLAT, NATURAL }

data class GraceNote(
    val fret: Int,
    val duration: Duration = Duration.SIXTEENTH,
    val onBeat: Boolean = false,
    val isSlide: Boolean = false,
    val isHopo: Boolean = false,
)

enum class LeftHandFinger(val symbol: String) {
    THUMB("T"),
    INDEX("1"),
    MIDDLE("2"),
    RING("3"),
    PINKY("4"),
}

enum class RightHandFinger(val symbol: String) {
    P("p"),
    I("i"),
    M("m"),
    A("a"),
    C("c"),
}

data class NoteEffects(
    val bendPoints: List<BendPoint> = emptyList(),
    val slideTypes: Set<SlideType> = emptySet(),
    val harmonic: HarmonicType? = null,
    val vibrato: Boolean = false,
    val palmMute: Boolean = false,
    val letRing: Boolean = false,
    val hammerOnPullOff: Boolean = false,
    val staccato: Boolean = false,
    val accent: Boolean = false,
    val heavyAccent: Boolean = false,
    val trillFret: Int? = null,
    val tremoloPicking: Duration? = null,
    val graceNote: GraceNote? = null,
    val leftFinger: LeftHandFinger? = null,
    val rightFinger: RightHandFinger? = null,
)

data class BendPoint(
    val position: Int,
    val value: Int,
    val vibrato: Boolean = false,
)

enum class HarmonicType {
    NATURAL,
    ARTIFICIAL,
    TAPPED,
    PINCH,
    SEMI,
}

enum class SlideType {
    SHIFT,
    LEGATO,
    OUT_DOWN,
    OUT_UP,
    IN_BELOW,
    IN_ABOVE,
}

/** Name of the loudness [dynamic] (a MIDI velocity), from ppp to fff. */
fun dynamicName(dynamic: Int): String = when {
    dynamic <= 23 -> "ppp"
    dynamic <= 39 -> "pp"
    dynamic <= 55 -> "p"
    dynamic <= 71 -> "mp"
    dynamic <= 87 -> "mf"
    dynamic <= 103 -> "f"
    dynamic <= 119 -> "ff"
    else -> "fff"
}
