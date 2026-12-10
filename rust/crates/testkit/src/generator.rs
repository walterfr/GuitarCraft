//! Original test music (scales, arpeggios, fixed rhythm cells). Nothing here comes from a real song.

use guitarcraft_model::{
    Bar, Beat, BeatAutomation, BeatEffects, BendPoint, BrushDirection, Duration, GraceNote, HarmonicType, LeftHandFinger, LyricLine, Marker,
    MasterBar, MidiChannel, Note, NoteEffects, PickStroke, RightHandFinger, Score, SlideType, TimeSignature, Track, TripletFeel, Tuplet, Voice,
};

/// What a generated score may use: a writer encodes only what its format can express.
#[derive(Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum Dialect {
    Gp3,
    Gp4,
    Gp5,
    Gpx,
}

#[derive(Clone, Copy, PartialEq, Eq)]
pub enum Kind {
    Lead,
    Bass,
    Drums,
    SevenString,
    Ukulele,
}

impl Kind {
    fn name(self) -> &'static str {
        match self {
            Self::Lead => "Lead Guitar",
            Self::Bass => "Bass",
            Self::Drums => "Drums",
            Self::SevenString => "Seven String",
            Self::Ukulele => "Ukulele",
        }
    }

    fn strings(self) -> &'static [i32] {
        match self {
            Self::Lead | Self::Drums => &[64, 59, 55, 50, 45, 40],
            Self::Bass => &[43, 38, 33, 28],
            Self::SevenString => &[64, 59, 55, 50, 45, 40, 35],
            Self::Ukulele => &[69, 64, 60, 67], // re-entrant tuning
        }
    }

    fn fret_count(self) -> i32 {
        match self {
            Self::SevenString => 22,
            Self::Ukulele => 15,
            _ => 24,
        }
    }
}

pub struct ScoreSpec<'a> {
    pub dialect: Dialect,
    pub title: &'a str,
    pub kinds: &'a [Kind],
    /// More than 12 add key changes, 15 or more every tuplet cell.
    pub bars: usize,
    pub tempo: i32,
    /// Not for GP5: the feel of every bar (GP5 fixtures have their own per bar).
    pub triplet_feel: TripletFeel,
}

// Rhythm cells: note length (w h q e s t), then `.` for dotted or a number for a tuplet; `r` first for a rest, `*n` to repeat.
const CELLS_4_4: [&str; 12] =
    ["q q q q", "e*8", "h q q", "q. e q q", "q e3*3 h", "s*4 q h", "q rq e e q", "e. s q h", "q s5*5 h", "w", "q q rq q", "e e q e e q"];
const CELLS_3_4: [&str; 4] = ["q q q", "h q", "e*6", "q. e q"];
const CELLS_6_8: [&str; 3] = ["e*6", "q. q.", "q e q e"];
const TUPLET_BARS: [&str; 3] = ["s5*5 s6*6 s7*7 q", "t9*9 t10*10 h", "t11*11 t12*12 t13*13 q"];

const SCALE: [i32; 12] = [0, 2, 3, 5, 7, 8, 10, 12, 15, 5, 3, 0];
const BASS_LINE: [i32; 8] = [0, 0, 3, 5, 7, 5, 3, 0];
const DYNAMICS: [i32; 4] = [79, 95, 111, 95];
const CHORDS: [&str; 6] = ["Am", "C", "G", "Dm7", "E5", "Cadd9"];
const TRACK_COLORS: [i32; 5] = [0xE8A23A, 0x60A5FA, 0xC0C0C0, 0x8FBF6A, 0xB57EDC];

const THREE_FOUR: TimeSignature = TimeSignature { numerator: 3, denominator: 4 };
const FOUR_FOUR: TimeSignature = TimeSignature { numerator: 4, denominator: 4 };
const SIX_EIGHT: TimeSignature = TimeSignature { numerator: 6, denominator: 8 };

type NoteEffect = fn(&mut Note);

const DRUM_EFFECTS: [NoteEffect; 3] = [|n| n.effects.accent = true, |n| n.is_ghost = true, |n| n.effects.heavy_accent = true];

const COMMON_EFFECTS: [NoteEffect; 13] = [
    |n| n.effects.bend_points = points(&[(0, 0), (6, 4), (12, 4)]),
    |n| n.effects.slide_types = [SlideType::Shift].into(),
    |n| n.effects.hammer_on_pull_off = true,
    |n| n.effects.let_ring = true,
    |n| n.effects.accent = true,
    |n| n.effects.heavy_accent = true,
    |n| n.is_ghost = true,
    |n| n.is_dead = true,
    |n| n.is_tied = true,
    |n| n.effects.grace_note = Some(GraceNote { fret: 2, duration: Duration::ThirtySecond, is_slide: true, ..GraceNote::default() }),
    |n| n.effects.grace_note = Some(GraceNote { duration: Duration::SixtyFourth, is_hopo: true, ..GraceNote::default() }),
    |n| {
        n.effects.left_finger = Some(LeftHandFinger::Index);
        n.effects.right_finger = Some(RightHandFinger::P);
    },
    |n| n.effects.left_finger = Some(LeftHandFinger::Pinky),
];

/// From GP4 on.
const GP4_EFFECTS: [NoteEffect; 16] = [
    |n| n.effects.vibrato = true,
    |n| n.effects.palm_mute = true,
    |n| n.effects.staccato = true,
    |n| n.effects.harmonic = Some(HarmonicType::Natural),
    |n| n.effects.harmonic = Some(HarmonicType::Artificial),
    |n| n.effects.harmonic = Some(HarmonicType::Tapped),
    |n| n.effects.harmonic = Some(HarmonicType::Pinch),
    |n| n.effects.harmonic = Some(HarmonicType::Semi),
    |n| n.effects.trill_fret = Some(5),
    |n| n.effects.tremolo_picking = Some(Duration::Sixteenth),
    |n| n.effects.tremolo_picking = Some(Duration::Eighth),
    |n| n.effects.slide_types = [SlideType::Legato].into(),
    |n| n.effects.slide_types = [SlideType::OutDown].into(),
    |n| n.effects.slide_types = [SlideType::OutUp].into(),
    |n| n.effects.slide_types = [SlideType::InBelow].into(),
    |n| n.effects.slide_types = [SlideType::InAbove].into(),
];

const GP5_EFFECTS: [NoteEffect; 3] = [
    |n| n.effects.slide_types = [SlideType::Legato, SlideType::InAbove].into(),
    |n| n.effects.grace_note = Some(GraceNote { fret: 3, on_beat: true, ..GraceNote::default() }),
    |n| n.effects = NoteEffects { vibrato: true, palm_mute: true, let_ring: true, ..NoteEffects::default() },
];

pub fn generate(spec: &ScoreSpec<'_>) -> Score {
    let gp5 = spec.dialect == Dialect::Gp5;
    let master_bars: Vec<_> = (0..spec.bars).map(|i| master_bar(i, spec)).collect();
    let tracks = spec.kinds.iter().enumerate().map(|(k, kind)| track(k, *kind, &master_bars, spec.dialect)).collect();
    Score {
        title: spec.title.into(),
        subtitle: "Generated fixture".into(),
        artist: "GuitarCraft Test Band".into(),
        album: "Álbum de Teste".into(),
        words: if spec.dialect >= Dialect::Gp5 { "Original lyrics" } else { "" }.into(),
        music: "Sintético".into(),
        copyright: "Public domain (generated in code)".into(),
        tab_author: "GuitarCraft tests".into(),
        instructions: "Test data only".into(),
        notices: vec!["Generated by GuitarCraft test fixtures".into(), "Original material — no real song".into()],
        tempo: spec.tempo,
        tempo_name: if gp5 { "Moderate" } else { "" }.into(),
        master_bars,
        tracks,
        midi_channels: (0..64).map(midi_channel).collect(),
    }
}

fn midi_channel(i: i32) -> MidiChannel {
    MidiChannel {
        instrument: if i % 16 == 9 { 0 } else { 24 + i % 8 },
        volume: 100 - i % 5,
        balance: 64,
        chorus: i % 3,
        reverb: 20 + i % 7,
        phaser: 0,
        tremolo: 0,
    }
}

fn master_bar(i: usize, spec: &ScoreSpec<'_>) -> MasterBar {
    let marker = |title: &str, color_rgb| Some(Marker { title: title.into(), color_rgb });
    MasterBar {
        index: int(i),
        time_signature: match i {
            8 | 9 => THREE_FOUR,
            10 => SIX_EIGHT,
            _ => FOUR_FOUR,
        },
        key_signature: match i {
            12.. => -3,
            4.. => 2,
            _ => 0,
        },
        is_repeat_start: i == 2,
        repeat_count: if i == 5 { 2 } else { 0 },
        alternate_ending_mask: match i {
            6 => 1,
            7 => 2,
            _ => 0,
        },
        is_double_bar: i == 9 && spec.bars > 9,
        marker: match i {
            // GPIF stores no colour: its reader always gives this one.
            0 if spec.dialect == Dialect::Gpx => marker("Intro", 0x60A5FA),
            0 => marker("Intro", 0xE8A23A),
            4 => marker("Verse", 0x60A5FA),
            _ => None,
        },
        triplet_feel: match (spec.dialect, i) {
            (Dialect::Gp5, 3 | 4) => TripletFeel::Eighth,
            (Dialect::Gp5, 5) => TripletFeel::Sixteenth,
            (Dialect::Gp5, _) => TripletFeel::None,
            _ => spec.triplet_feel,
        },
        ..MasterBar::default()
    }
}

fn track(k: usize, kind: Kind, master_bars: &[MasterBar], dialect: Dialect) -> Track {
    let mut effects = EffectPicker::new(dialect, kind, k);
    let channel = 2 * int(k) + 1;
    let drums = kind == Kind::Drums;
    Track {
        index: int(k),
        name: kind.name().into(),
        is_percussion: drums,
        strings: kind.strings().to_vec(),
        capo: if kind == Kind::Ukulele { 2 } else { 0 },
        fret_count: kind.fret_count(),
        port: 1,
        channel: if drums { 10 } else { channel },
        effect_channel: if drums { 11 } else { channel + 1 },
        color_rgb: TRACK_COLORS[k % TRACK_COLORS.len()],
        bars: master_bars.iter().enumerate().map(|(b, master)| bar(kind, k, b, master, dialect, &mut effects)).collect(),
        lyrics: if dialect > Dialect::Gp3 && k == 0 {
            vec![LyricLine { start_bar: 0, text: "la la la la - sol fa mi".into() }, LyricLine { start_bar: 2, text: "re do re mi".into() }]
        } else {
            Vec::new()
        },
        ..Track::default()
    }
}

fn bar(kind: Kind, k: usize, b: usize, master: &MasterBar, dialect: Dialect, effects: &mut EffectPicker) -> Bar {
    let time = master.time_signature;
    let cell = if time == THREE_FOUR {
        CELLS_3_4[(b + k) % CELLS_3_4.len()]
    } else if time == SIX_EIGHT {
        CELLS_6_8[(b + k) % CELLS_6_8.len()]
    } else if let Some(tuplets) = b.checked_sub(12).and_then(|i| TUPLET_BARS.get(i)) {
        tuplets
    } else {
        CELLS_4_4[(b * 5 + k * 3) % CELLS_4_4.len()]
    };
    let mut beats: Vec<_> = rhythm(cell).into_iter().enumerate().map(|(j, slot)| beat(slot, kind, k, b, j, effects)).collect();
    if dialect == Dialect::Gpx {
        // One dynamic per beat.
        for beat in &mut beats {
            let dynamic = beat.dynamic;
            beat.notes.iter_mut().for_each(|note| note.dynamic = dynamic);
        }
        if (k, b) == (0, 4) {
            beats[0].automation = Some(BeatAutomation { tempo_bpm: Some(140), ..BeatAutomation::default() });
        }
    }
    let mut voices = vec![Voice { beats }];
    if dialect == Dialect::Gp5 {
        let sounds = kind == Kind::Lead && b % 3 == 1 && time == FOUR_FOUR;
        let whole = Beat { duration: Duration::Whole, notes: vec![Note { string: 1, fret: 12, ..Note::default() }], ..Beat::default() };
        voices.push(Voice { beats: if sounds { vec![whole] } else { Vec::new() } });
    }
    Bar { master_bar_index: int(b), voices }
}

/// The empty beats of a rhythm cell.
fn rhythm(cell: &str) -> Vec<Beat> {
    let mut beats = Vec::new();
    for token in cell.split(' ') {
        let (token, repeat) = token.split_once('*').map_or((token, 1), |(t, n)| (t, n.parse().expect("repeat count")));
        let (is_rest, token) = token.strip_prefix('r').map_or((false, token), |t| (true, t));
        let (is_dotted, token) = token.strip_suffix('.').map_or((false, token), |t| (true, t));
        let (letter, tuplet) = token.split_at(1);
        let duration = match letter {
            "w" => Duration::Whole,
            "h" => Duration::Half,
            "q" => Duration::Quarter,
            "e" => Duration::Eighth,
            "s" => Duration::Sixteenth,
            "t" => Duration::ThirtySecond,
            _ => panic!("bad rhythm token {token}"),
        };
        let tuplet = tuplet.parse().ok().map(|enters| Tuplet {
            enters,
            times: match enters {
                3 => 2,
                5..=7 => 4,
                _ => 8,
            },
        });
        beats.extend(vec![Beat { duration, is_dotted, is_rest, tuplet, ..Beat::default() }; repeat]);
    }
    beats
}

fn beat(mut beat: Beat, kind: Kind, k: usize, b: usize, j: usize, effects: &mut EffectPicker) -> Beat {
    if beat.is_rest {
        return beat;
    }
    let dynamic = DYNAMICS[(b + j) % DYNAMICS.len()];
    let note = |string: usize, fret| Note { string: int(string), fret, dynamic, ..Note::default() };
    let strings = kind.strings().len();
    if kind == Kind::Drums {
        let hits = [(1, 49, j == 0 && b.is_multiple_of(4)), (2, 42, true), (3, 38, j % 4 == 2), (6, 36, j.is_multiple_of(4))];
        beat.notes = hits.into_iter().filter(|hit| hit.2).map(|(string, key, _)| note(string, key)).collect();
    } else if kind == Kind::Lead && j % 4 == 3 {
        let top = (b + j) % (strings - 2) + 1;
        beat.notes = vec![note(top, 0), note(top + 1, 2), note(top + 2, 2)];
        beat.chord_name = Some(CHORDS[(b + j) % CHORDS.len()].into());
    } else {
        let fret = if kind == Kind::Bass { BASS_LINE[(b + j) % BASS_LINE.len()] } else { SCALE[(b * 2 + j * 3 + k) % SCALE.len()] };
        beat.notes = vec![note(1 + (b + 2 * j + k) % strings, fret.min(kind.fret_count()))];
    }
    if j == 0 && b.is_multiple_of(5) && kind != Kind::Drums {
        beat.text = Some(format!("Riff {b}"));
    }
    effects.apply(&mut beat);
    // Each note stores its own velocity: make the members of a chord differ.
    if let Some(second) = beat.notes.get_mut(1) {
        second.dynamic = (second.dynamic - 16).max(15);
    }
    beat.dynamic = beat.notes[0].dynamic;
    beat
}

/// Cycles through the effects a dialect can express, so that each one appears several times per track.
struct EffectPicker {
    drums: bool,
    note_counter: usize,
    beat_counter: usize,
    note_effects: Vec<NoteEffect>,
    beat_effects: Vec<BeatEffects>,
}

impl EffectPicker {
    fn new(dialect: Dialect, kind: Kind, k: usize) -> Self {
        let drums = kind == Kind::Drums;
        let mut note_effects = if drums {
            DRUM_EFFECTS.to_vec()
        } else {
            match dialect {
                Dialect::Gp3 => COMMON_EFFECTS.to_vec(),
                Dialect::Gp4 => [&COMMON_EFFECTS[..], &GP4_EFFECTS].concat(),
                Dialect::Gp5 | Dialect::Gpx => [&COMMON_EFFECTS[..], &GP4_EFFECTS, &GP5_EFFECTS].concat(),
            }
        };
        if dialect == Dialect::Gpx && !drums {
            // Positions out of 100, not 12.
            note_effects[0] = |n| n.effects.bend_points = points(&[(0, 0), (50, 4), (100, 4)]);
        }
        Self { drums, note_counter: k * 7, beat_counter: k * 3, note_effects, beat_effects: beat_effects(dialect) }
    }

    fn apply(&mut self, beat: &mut Beat) {
        // Three beats without a note effect at the end of each cycle.
        if let Some(effect) = self.note_effects.get(self.note_counter % (self.note_effects.len() + 3)) {
            effect(&mut beat.notes[0]);
        }
        self.note_counter += 1;
        if !self.drums {
            if self.beat_counter % 3 == 1 {
                beat.effects = self.beat_effects[self.beat_counter / 3 % self.beat_effects.len()].clone();
            }
            self.beat_counter += 1;
        }
    }
}

fn beat_effects(dialect: Dialect) -> Vec<BeatEffects> {
    let none = BeatEffects::default;
    let mut effects = vec![
        BeatEffects { vibrato: true, ..none() },
        BeatEffects { fade_in: true, ..none() },
        BeatEffects { slap: true, ..none() },
        BeatEffects { pop: true, ..none() },
        BeatEffects { tapping: true, ..none() },
        BeatEffects { brush_direction: BrushDirection::Down, ..none() },
        BeatEffects { brush_direction: BrushDirection::Up, ..none() },
        BeatEffects { arpeggio: true, ..none() },
    ];
    if dialect == Dialect::Gp3 {
        effects.push(BeatEffects { tremolo_bar: points(&[(0, -4)]), ..none() });
    } else if dialect != Dialect::Gpx {
        effects.extend([
            BeatEffects { tremolo_bar: points(&[(0, 0), (6, -4), (12, 0)]), ..none() },
            BeatEffects { has_rasgueado: true, ..none() },
            BeatEffects { pick_stroke: PickStroke::Up, ..none() },
            BeatEffects { pick_stroke: PickStroke::Down, ..none() },
            BeatEffects { vibrato: true, brush_direction: BrushDirection::Down, pick_stroke: PickStroke::Down, ..none() },
        ]);
    }
    effects
}

fn points(list: &[(i32, i32)]) -> Vec<BendPoint> {
    list.iter().map(|&(position, value)| BendPoint { position, value, vibrato: false }).collect()
}

fn int(n: usize) -> i32 {
    i32::try_from(n).expect("small number")
}
