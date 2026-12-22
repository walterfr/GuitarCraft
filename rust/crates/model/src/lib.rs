//! The score data model (layer 1): plain data, no I/O and no UI. Mirrors `ScoreModel.kt` field by field.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod dump;
pub mod theory;

use std::collections::BTreeSet;

use serde::{Deserialize, Serialize};

pub use dump::dump_score;

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Score {
    pub title: String,
    pub subtitle: String,
    pub artist: String,
    pub album: String,
    pub words: String,
    pub music: String,
    pub copyright: String,
    pub tab_author: String,
    pub instructions: String,
    pub notices: Vec<String>,
    pub tempo: i32,
    pub tempo_name: String,
    pub master_bars: Vec<MasterBar>,
    pub tracks: Vec<Track>,
    pub midi_channels: Vec<MidiChannel>,
}

impl Score {
    /// The MIDI channel of the track at `i`: by port and channel in the 64-entry table of GP3 to GP5, else by position.
    pub fn midi_channel_of(&self, track: &Track, i: usize) -> Option<&MidiChannel> {
        let at = |n: i32| usize::try_from(n).ok().and_then(|n| self.midi_channels.get(n));
        let by_channel = || at(track.channel - 1);
        if self.midi_channels.len() == 64 {
            at((track.port - 1).max(0) * 16 + track.channel - 1).or_else(by_channel)
        } else {
            self.midi_channels.get(i).or_else(by_channel)
        }
    }
}

impl Default for Score {
    fn default() -> Self {
        Self {
            title: String::new(),
            subtitle: String::new(),
            artist: String::new(),
            album: String::new(),
            words: String::new(),
            music: String::new(),
            copyright: String::new(),
            tab_author: String::new(),
            instructions: String::new(),
            notices: Default::default(),
            tempo: 120,
            tempo_name: String::new(),
            master_bars: Default::default(),
            tracks: Default::default(),
            midi_channels: Default::default(),
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum BarDirection {
    Segno,
    Coda,
    ToCoda,
    Dc,
    DcAlFine,
    DcAlCoda,
    Ds,
    DsAlCoda,
    DsAlFine,
    Fine,
}

impl BarDirection {
    /// What the score shows.
    pub fn symbol(self) -> &'static str {
        ["\u{1D10B}", "\u{1D10C}", "To \u{1D10C}", "D.C.", "D.C. al Fine", "D.C. al Coda", "D.S.", "D.S. al Coda", "D.S. al Fine", "Fine"]
            [self as usize]
    }

    pub fn label(self) -> &'static str {
        ["Segno", "Coda", "To Coda", "Da Capo", "D.C. al Fine", "D.C. al Coda", "Dal Segno", "D.S. al Coda", "D.S. al Fine", "Fine"][self as usize]
    }
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct BeatAutomation {
    pub tempo_bpm: Option<i32>,
    pub volume: Option<i32>,
    pub balance: Option<i32>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct MasterBar {
    pub index: i32,
    pub time_signature: TimeSignature,
    pub key_signature: i32,
    pub is_repeat_start: bool,
    pub repeat_count: i32,
    pub alternate_ending_mask: i32,
    pub is_double_bar: bool,
    pub marker: Option<Marker>,
    pub triplet_feel: TripletFeel,
    /// In the order they were read or added, each at most once.
    #[serde(serialize_with = "dump::sorted_names")]
    pub directions: Vec<BarDirection>,
    /// Free time (senza misura): no time signature shown, bar length = sum of beats.
    pub is_free_time: bool,
    /// Pickup (anacrusis) bar; only meaningful on bar 0. Bar length = sum of beats. Bars stay 1-based.
    pub is_anacrusis: bool,
    /// End barline style. NORMAL falls back to `is_double_bar`; repeats override at render time.
    pub barline: BarlineStyle,
    /// Manual width multiplier for this bar's content (1 = automatic proportional spacing).
    pub width_scale: f32,
}

impl Default for MasterBar {
    fn default() -> Self {
        Self {
            index: 0,
            time_signature: TimeSignature { numerator: 4, denominator: 4 },
            key_signature: 0,
            is_repeat_start: false,
            repeat_count: 0,
            alternate_ending_mask: 0,
            is_double_bar: false,
            marker: None,
            triplet_feel: TripletFeel::None,
            directions: Default::default(),
            is_free_time: false,
            is_anacrusis: false,
            barline: BarlineStyle::Normal,
            width_scale: 1.0,
        }
    }
}

impl MasterBar {
    /// Bounds of `width_scale`.
    pub const MIN_WIDTH_SCALE: f32 = 0.5;
    pub const MAX_WIDTH_SCALE: f32 = 3.0;

    /// Whether this bar shows its time signature, coming after `prev`.
    pub fn shows_time_signature_after(&self, prev: Option<&MasterBar>) -> bool {
        !self.is_free_time && prev.is_none_or(|p| p.is_free_time || p.time_signature != self.time_signature)
    }

    /// Adds a direction unless the bar already has it.
    pub fn add_direction(&mut self, direction: BarDirection) {
        if !self.directions.contains(&direction) {
            self.directions.push(direction);
        }
    }

    /// The barline drawn at the end: `barline`, or a double bar when it is normal and `is_double_bar` is set.
    pub fn end_barline(&self) -> BarlineStyle {
        if self.barline == BarlineStyle::Normal && self.is_double_bar { BarlineStyle::Double } else { self.barline }
    }
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum BarlineStyle {
    #[default]
    Normal,
    Double,
    Final,
    Dashed,
    Invisible,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct TimeSignature {
    pub numerator: i32,
    pub denominator: i32,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Marker {
    pub title: String,
    pub color_rgb: i32,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum TripletFeel {
    #[default]
    None,
    Eighth,
    Sixteenth,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct MidiChannel {
    pub instrument: i32,
    pub volume: i32,
    pub balance: i32,
    pub chorus: i32,
    pub reverb: i32,
    pub phaser: i32,
    pub tremolo: i32,
}

/// `strings` holds MIDI pitches ordered from highest string (string 1) to lowest string.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Track {
    pub index: i32,
    pub name: String,
    pub is_percussion: bool,
    pub strings: Vec<i32>,
    pub capo: i32,
    pub fret_count: i32,
    pub port: i32,
    pub channel: i32,
    pub effect_channel: i32,
    pub color_rgb: i32,
    pub bars: Vec<Bar>,
    /// Lyrics lines (GP3-GP5 hold up to 5 for one track; GPIF per track). Syllables follow the track's non-rest beats from `LyricLine::start_bar`.
    pub lyrics: Vec<LyricLine>,
    /// Per-track amp/pedalboard effects; defaults are bypass.
    pub fx: TrackFx,
    /// Standard notation on two staves (treble + bass, split at middle C); ignored for percussion.
    pub grand_staff: bool,
}

impl Default for Track {
    fn default() -> Self {
        Self {
            index: 0,
            name: String::new(),
            is_percussion: false,
            strings: Vec::new(),
            capo: 0,
            fret_count: 24,
            port: 1,
            channel: 1,
            effect_channel: 2,
            color_rgb: 0,
            bars: Default::default(),
            lyrics: Default::default(),
            fx: Default::default(),
            grand_staff: false,
        }
    }
}

impl Track {
    /// One staff in bass clef: the tuning averages at most G2, as basses do. Low guitar tunings (drop, baritone, 7 and 8 strings) stay above it.
    pub fn uses_bass_clef(&self) -> bool {
        const MAX_AVERAGE: f64 = 43.0;
        let sum = self.strings.iter().fold(0i32, |a, &s| a.wrapping_add(s));
        #[allow(clippy::cast_precision_loss)]
        let average = f64::from(sum) / self.strings.len() as f64;
        !self.grand_staff && !self.is_percussion && !self.strings.is_empty() && average <= MAX_AVERAGE
    }
}

/// 3-band EQ gains in dB (about -12..+12), overdrive `drive` 0..1 and reverb `reverb` mix 0..1. All zero = bypass.
#[derive(Clone, Copy, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct TrackFx {
    pub low_db: f32,
    pub mid_db: f32,
    pub high_db: f32,
    pub drive: f32,
    pub reverb: f32,
}

/// One lyrics line: `text` split into syllables (space or '-') attached to successive played beats starting at 0-based `start_bar`.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct LyricLine {
    pub start_bar: i32,
    pub text: String,
}

/// Kotlin's `Char.isWhitespace`, which text fields follow: Unicode White_Space without U+0085, plus U+001C..U+001F.
pub fn is_text_space(c: char) -> bool {
    (c.is_whitespace() && c != '\u{85}') || ('\u{1C}'..='\u{1F}').contains(&c)
}

/// The text without leading or trailing [`is_text_space`] characters.
pub fn trim_text(s: &str) -> &str {
    s.trim_matches(is_text_space)
}

/// Splits lyrics text into syllables, one for each beat. A blank and a run of line breaks end a syllable (a no-break
/// space does not), so each further blank makes an empty one: a beat without a syllable. A syllable also ends after each
/// '-' (the hyphen is kept: the word goes on).
pub fn lyric_syllables(text: &str) -> Vec<&str> {
    let mut out = Vec::new();
    let mut rest = Some(text);
    while let Some(text) = rest {
        let end = text.find([' ', '\t', '\n', '\x0B', '\x0C', '\r']).unwrap_or(text.len());
        let (word, after) = text.split_at(end);
        rest = match after.trim_start_matches(['\r', '\n']) {
            "" if after.is_empty() => None,
            next if next.len() < after.len() => Some(next),
            next => next.get(1..),
        };
        out.extend(word.split_inclusive('-'));
        if word.is_empty() {
            out.push("");
        }
    }
    out.truncate(out.iter().rposition(|s| !s.is_empty()).map_or(0, |last| last + 1));
    out
}

/// The text that [`lyric_syllables`] splits into these syllables; white space inside one becomes a no-break space.
pub fn lyric_text(syllables: &[&str]) -> String {
    let mut out = String::new();
    for (i, syllable) in syllables.iter().enumerate() {
        out.push_str(&syllable.split_ascii_whitespace().collect::<Vec<_>>().join("\u{a0}"));
        if !syllable.ends_with('-') || syllables.get(i + 1).is_none_or(|next| next.is_empty()) {
            out.push(' ');
        }
    }
    out.truncate(out.trim_end_matches(' ').len());
    out
}

fn sung_beats(track: &Track, start_bar: i32) -> impl Iterator<Item = (usize, usize)> {
    let bars = track.bars.iter().enumerate().skip(usize::try_from(start_bar).unwrap_or(0));
    bars.flat_map(|(bar_index, bar)| {
        let beats = bar.voices.first().into_iter().flat_map(|voice| voice.beats.iter().enumerate());
        beats.filter(|(_, beat)| !beat.is_rest && !beat.is_empty && !beat.notes.is_empty()).map(move |(beat_index, _)| (bar_index, beat_index))
    })
}

/// (bar, beat of voice 1) -> syllable: syllables go to successive played beats from `line.start_bar`.
pub fn lyric_syllables_by_beat<'a>(track: &Track, line: &'a LyricLine) -> Vec<((usize, usize), &'a str)> {
    sung_beats(track, line.start_bar).zip(lyric_syllables(&line.text)).filter(|(_, syllable)| !syllable.is_empty()).collect()
}

/// The line that puts these syllables on these beats: the inverse of [`lyric_syllables_by_beat`].
pub fn lyric_line(track: &Track, by_beat: &[((usize, usize), &str)]) -> LyricLine {
    let start_bar = by_beat.iter().map(|((bar, _), _)| *bar).min().and_then(|bar| i32::try_from(bar).ok()).unwrap_or(0);
    let by_beat: std::collections::HashMap<_, _> = by_beat.iter().copied().collect();
    let syllables: Vec<&str> = sung_beats(track, start_bar).map(|at| by_beat.get(&at).copied().unwrap_or_default()).collect();
    LyricLine { start_bar, text: lyric_text(&syllables) }
}

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Bar {
    pub master_bar_index: i32,
    pub voices: Vec<Voice>,
}

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Voice {
    pub beats: Vec<Beat>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Beat {
    pub duration: Duration,
    pub is_dotted: bool,
    /// Double augmentation dot (x 7/4); mutually exclusive with `is_dotted`.
    pub is_double_dotted: bool,
    pub tuplet: Option<Tuplet>,
    pub is_rest: bool,
    pub is_empty: bool,
    pub text: Option<String>,
    pub chord_name: Option<String>,
    pub dynamic: i32,
    pub notes: Vec<Note>,
    pub effects: BeatEffects,
    pub automation: Option<BeatAutomation>,
}

impl Default for Beat {
    fn default() -> Self {
        Self {
            duration: Duration::Quarter,
            is_dotted: false,
            is_double_dotted: false,
            tuplet: None,
            is_rest: false,
            is_empty: false,
            text: None,
            chord_name: None,
            dynamic: 95,
            notes: Default::default(),
            effects: Default::default(),
            automation: None,
        }
    }
}

impl Beat {
    pub fn dot_count(&self) -> u8 {
        if self.is_double_dotted { 2 } else { self.is_dotted.into() }
    }

    /// `base` lengthened by the dots: x 3/2 for one, x 7/4 for two.
    pub fn augment(&self, base: i64) -> i64 {
        match self.dot_count() {
            2 => base.wrapping_mul(7) / 4,
            1 => base.wrapping_mul(3) / 2,
            _ => base,
        }
    }
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Duration {
    Whole,
    Half,
    #[default]
    Quarter,
    Eighth,
    Sixteenth,
    ThirtySecond,
    SixtyFourth,
}

impl Duration {
    pub const ALL: [Self; 7] = [Self::Whole, Self::Half, Self::Quarter, Self::Eighth, Self::Sixteenth, Self::ThirtySecond, Self::SixtyFourth];

    /// 1 for a whole note, 4 for a quarter, 64 for a 64th.
    pub fn denominator(self) -> i32 {
        1 << self as i32
    }

    /// Tablature files count powers of two from a quarter note: -2 = whole, 0 = quarter, 4 = 64th. Unknown values read as a quarter.
    pub fn from_gp_value(value: i32) -> Self {
        match value {
            -2 => Self::Whole,
            -1 => Self::Half,
            1 => Self::Eighth,
            2 => Self::Sixteenth,
            3 => Self::ThirtySecond,
            4 => Self::SixtyFourth,
            _ => Self::Quarter,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Tuplet {
    pub enters: i32,
    pub times: i32,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum BrushDirection {
    #[default]
    None,
    Up,
    Down,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum PickStroke {
    #[default]
    None,
    Up,
    Down,
}

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct BeatEffects {
    pub vibrato: bool,
    pub fade_in: bool,
    pub slap: bool,
    pub pop: bool,
    pub tapping: bool,
    pub brush_direction: BrushDirection,
    pub arpeggio: bool,
    pub tremolo_bar: Vec<BendPoint>,
    pub has_rasgueado: bool,
    pub pick_stroke: PickStroke,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Note {
    pub string: i32,
    pub fret: i32,
    pub is_tied: bool,
    pub is_dead: bool,
    pub is_ghost: bool,
    pub dynamic: i32,
    pub effects: NoteEffects,
    pub forced_accidental: ForcedAccidental,
}

impl Default for Note {
    fn default() -> Self {
        Self {
            string: 0,
            fret: 0,
            is_tied: false,
            is_dead: false,
            is_ghost: false,
            dynamic: 95,
            effects: Default::default(),
            forced_accidental: ForcedAccidental::None,
        }
    }
}

/// User-forced spelling of a note in standard notation.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ForcedAccidental {
    #[default]
    None,
    Sharp,
    Flat,
    Natural,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct GraceNote {
    pub fret: i32,
    pub duration: Duration,
    pub on_beat: bool,
    pub is_slide: bool,
    pub is_hopo: bool,
}

impl Default for GraceNote {
    fn default() -> Self {
        Self { fret: 0, duration: Duration::Sixteenth, on_beat: false, is_slide: false, is_hopo: false }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum LeftHandFinger {
    Thumb,
    Index,
    Middle,
    Ring,
    Pinky,
}

impl LeftHandFinger {
    pub const ALL: [Self; 5] = [Self::Thumb, Self::Index, Self::Middle, Self::Ring, Self::Pinky];

    pub fn symbol(self) -> &'static str {
        ["T", "1", "2", "3", "4"][self as usize]
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RightHandFinger {
    P,
    I,
    M,
    A,
    C,
}

impl RightHandFinger {
    pub const ALL: [Self; 5] = [Self::P, Self::I, Self::M, Self::A, Self::C];

    pub fn symbol(self) -> &'static str {
        ["p", "i", "m", "a", "c"][self as usize]
    }
}

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct NoteEffects {
    pub bend_points: Vec<BendPoint>,
    #[serde(serialize_with = "dump::sorted_names")]
    pub slide_types: BTreeSet<SlideType>,
    pub harmonic: Option<HarmonicType>,
    pub vibrato: bool,
    pub palm_mute: bool,
    pub let_ring: bool,
    pub hammer_on_pull_off: bool,
    pub staccato: bool,
    pub accent: bool,
    pub heavy_accent: bool,
    pub trill_fret: Option<i32>,
    pub tremolo_picking: Option<Duration>,
    pub grace_note: Option<GraceNote>,
    pub left_finger: Option<LeftHandFinger>,
    pub right_finger: Option<RightHandFinger>,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct BendPoint {
    pub position: i32,
    pub value: i32,
    pub vibrato: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum HarmonicType {
    Natural,
    Artificial,
    Tapped,
    Pinch,
    Semi,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum SlideType {
    Shift,
    Legato,
    OutDown,
    OutUp,
    InBelow,
    InAbove,
}

/// Name of the loudness `dynamic` (a MIDI velocity), from ppp to fff.
pub fn dynamic_name(dynamic: i32) -> &'static str {
    match dynamic {
        ..=23 => "ppp",
        24..=39 => "pp",
        40..=55 => "p",
        56..=71 => "mp",
        72..=87 => "mf",
        88..=103 => "f",
        104..=119 => "ff",
        _ => "fff",
    }
}
