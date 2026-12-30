//! The score editor: a cursor and beat selection over a [`Score`], edits that each make one undo step, and the undo
//! stack. Ported from the Kotlin `ScoreEditor`; every edit replaces the score and keeps the one before for undo.

use std::collections::{BTreeSet, HashSet, VecDeque};
use std::ops::RangeInclusive;

use guitarcraft_model::{
    Bar, BarDirection, BarlineStyle, Beat, BeatAutomation, BendPoint, BrushDirection, Duration, ForcedAccidental, GraceNote, HarmonicType,
    LeftHandFinger, LyricLine, Marker, MasterBar, MidiChannel, Note, PickStroke, RightHandFinger, Score, SlideType, TimeSignature, Track, TrackFx,
    TripletFeel, Tuplet, Voice, is_text_space, trim_text,
};

use crate::fret_optimizer::optimize_fret_positions;
use crate::tools::{arrange_bars, complete_or_reduce_bars_with_rests};

const TRIPLET: Tuplet = Tuplet { enters: 3, times: 2 };
const STANDARD_GUITAR_TUNING: [i32; 6] = [64, 59, 55, 50, 45, 40];
const DEFAULT_MARKER_COLOR: i32 = 0x4F_C3F7;
const MAX_VOICE: usize = 3;

fn bend(points: &[(i32, i32)]) -> Vec<BendPoint> {
    points.iter().map(|&(position, value)| BendPoint { position, value, vibrato: false }).collect()
}

/// Named bend shapes for [`ScoreEditor::set_note_bend_preset`].
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum BendPreset {
    None,
    Quarter,
    Half,
    Full,
    FullRelease,
    PreBend,
    OneAndHalf,
}

impl BendPreset {
    pub const ALL: [Self; 7] = [Self::None, Self::Quarter, Self::Half, Self::Full, Self::FullRelease, Self::PreBend, Self::OneAndHalf];

    pub fn label(self) -> &'static str {
        ["Off", "1/4", "1/2", "Full", "Rel", "Pre", "1.5"][self as usize]
    }

    pub fn points(self) -> Vec<BendPoint> {
        match self {
            Self::None => Vec::new(),
            Self::Quarter => bend(&[(0, 0), (50, 25), (100, 25)]),
            Self::Half => bend(&[(0, 0), (50, 50), (100, 50)]),
            Self::Full => bend(&[(0, 0), (50, 100), (100, 100)]),
            Self::FullRelease => bend(&[(0, 0), (40, 100), (80, 0), (100, 0)]),
            Self::PreBend => bend(&[(0, 100), (100, 100)]),
            Self::OneAndHalf => bend(&[(0, 0), (50, 150), (100, 150)]),
        }
    }
}

/// Where the editor is: track, bar, voice and beat indices, and the string (1 = highest).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ScoreCursor {
    pub track_index: usize,
    pub bar_index: usize,
    pub voice_index: usize,
    pub beat_index: usize,
    pub string: i32,
}

impl Default for ScoreCursor {
    fn default() -> Self {
        Self { track_index: 0, bar_index: 0, voice_index: 0, beat_index: 0, string: 1 }
    }
}

/// A beat within a voice, ordered by bar, then beat.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
pub struct BeatPosition {
    pub bar_index: usize,
    pub beat_index: usize,
}

/// A run of beats in one track and voice, from `anchor` (where it started) to `focus` (where it was extended to).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct BeatSelection {
    pub track_index: usize,
    pub voice_index: usize,
    pub anchor: BeatPosition,
    pub focus: BeatPosition,
}

impl BeatSelection {
    pub fn start(&self) -> BeatPosition {
        self.anchor.min(self.focus)
    }

    pub fn end(&self) -> BeatPosition {
        self.anchor.max(self.focus)
    }

    pub fn contains(&self, bar_index: usize, beat_index: usize) -> bool {
        (self.start()..=self.end()).contains(&BeatPosition { bar_index, beat_index })
    }
}

/// A reversible change to a score.
pub trait ScoreCommand {
    fn description(&self) -> &str;
    fn execute(&self, score: &Score) -> Score;
    fn undo(&self, score: &Score) -> Score;
}

/// Undo and redo, keeping at most `max_depth` steps.
pub struct CommandStack {
    max_depth: usize,
    undo: VecDeque<Box<dyn ScoreCommand>>,
    redo: Vec<Box<dyn ScoreCommand>>,
}

impl Default for CommandStack {
    fn default() -> Self {
        Self::new(200)
    }
}

impl CommandStack {
    /// A depth of 0 counts as 1.
    pub fn new(max_depth: usize) -> Self {
        Self { max_depth: max_depth.max(1), undo: VecDeque::new(), redo: Vec::new() }
    }

    pub fn can_undo(&self) -> bool {
        !self.undo.is_empty()
    }

    pub fn can_redo(&self) -> bool {
        !self.redo.is_empty()
    }

    pub fn undo_description(&self) -> Option<&str> {
        self.undo.back().map(|c| c.description())
    }

    pub fn redo_description(&self) -> Option<&str> {
        self.redo.last().map(|c| c.description())
    }

    pub fn apply(&mut self, current: &Score, command: Box<dyn ScoreCommand>) -> Score {
        let next = command.execute(current);
        self.undo.push_back(command);
        if self.undo.len() > self.max_depth {
            self.undo.pop_front();
        }
        self.redo.clear();
        next
    }

    pub fn undo(&mut self, current: &Score) -> Score {
        let Some(command) = self.undo.pop_back() else { return current.clone() };
        let previous = command.undo(current);
        self.redo.push(command);
        previous
    }

    pub fn redo(&mut self, current: &Score) -> Score {
        let Some(command) = self.redo.pop() else { return current.clone() };
        let next = command.execute(current);
        self.undo.push_back(command);
        next
    }

    pub fn clear(&mut self) {
        self.undo.clear();
        self.redo.clear();
    }
}

/// The score before and after an edit.
struct Snapshot {
    description: String,
    before: Score,
    after: Score,
}

impl ScoreCommand for Snapshot {
    fn description(&self) -> &str {
        &self.description
    }

    fn execute(&self, _: &Score) -> Score {
        self.after.clone()
    }

    fn undo(&self, _: &Score) -> Score {
        self.before.clone()
    }
}

/// Changes to the current track; `None` keeps the value.
#[derive(Clone, Debug, Default)]
pub struct TrackUpdate {
    /// Blank names are ignored.
    pub name: Option<String>,
    /// Empty tunings are ignored; fewer strings drop the notes on the removed ones.
    pub strings: Option<Vec<i32>>,
    pub capo: Option<i32>,
    pub fret_count: Option<i32>,
    pub is_percussion: Option<bool>,
    pub color_rgb: Option<i32>,
    pub midi_program: Option<i32>,
}

/// Changes to a master bar; `None` keeps the value.
#[derive(Clone, Debug, Default)]
pub struct MasterBarUpdate {
    pub time_signature: Option<TimeSignature>,
    pub key_signature: Option<i32>,
    pub is_repeat_start: Option<bool>,
    pub repeat_count: Option<i32>,
    pub alternate_ending_mask: Option<i32>,
    /// A blank title removes the marker.
    pub marker_title: Option<String>,
    pub clear_marker: bool,
    pub triplet_feel: Option<TripletFeel>,
    pub is_free_time: Option<bool>,
    /// Only the first bar can be a pickup.
    pub is_anacrusis: Option<bool>,
    pub barline: Option<BarlineStyle>,
}

/// The editor: the score, the cursor, an optional beat selection and the undo history.
pub struct ScoreEditor {
    stack: CommandStack,
    score: Score,
    cursor: ScoreCursor,
    selection: Option<BeatSelection>,
}

/// The enum variant's name as the Kotlin app spells it (`ThirtySecond` → `THIRTY_SECOND`), for edit descriptions.
fn constant_name(value: impl std::fmt::Debug) -> String {
    let mut out = String::new();
    for (i, c) in format!("{value:?}").chars().enumerate() {
        if c.is_uppercase() && i > 0 {
            out.push('_');
        }
        out.push(c.to_ascii_uppercase());
    }
    out
}

fn rest_beat() -> Beat {
    Beat { is_rest: true, ..Beat::default() }
}

fn rest_voice() -> Voice {
    Voice { beats: vec![rest_beat()] }
}

fn is_blank(s: &str) -> bool {
    s.chars().all(is_text_space)
}

fn signed_label(semitones: i32) -> String {
    if semitones > 0 { format!("+{semitones}") } else { semitones.to_string() }
}

/// The same index list as `0..len`, as an inclusive range (empty when `len` is 0).
fn all_bars(len: usize) -> RangeInclusive<usize> {
    if len == 0 { RangeInclusive::new(1, 0) } else { 0..=len - 1 }
}

/// Sets the fret of the note on `string`, adding the note (in string order) if there is none; the beat stops being
/// a rest.
fn set_note(beat: &mut Beat, string: i32, fret: i32) {
    match beat.notes.iter_mut().find(|n| n.string == string) {
        Some(note) => note.fret = fret,
        None => {
            beat.notes.push(Note { string, fret, ..Note::default() });
            beat.notes.sort_by_key(|n| n.string);
        }
    }
    beat.is_rest = false;
    beat.is_empty = false;
}

impl ScoreEditor {
    pub fn new(score: Score, cursor: ScoreCursor) -> Self {
        let cursor = clamp_cursor(&score, cursor);
        Self { stack: CommandStack::default(), score, cursor, selection: None }
    }

    /// A new score: one guitar track in standard tuning with `bar_count` (at least 1) bars of 4/4, each a quarter rest.
    pub fn blank_score(title: &str, tempo: i32, bar_count: usize) -> Score {
        let count = bar_count.max(1);
        let index = |i: usize| i32::try_from(i).unwrap_or(i32::MAX);
        Score {
            title: title.to_owned(),
            tempo,
            master_bars: (0..count).map(|i| MasterBar { index: index(i), ..MasterBar::default() }).collect(),
            tracks: vec![Track {
                name: "Guitar".to_owned(),
                strings: STANDARD_GUITAR_TUNING.to_vec(),
                bars: (0..count).map(|i| Bar { master_bar_index: index(i), voices: vec![rest_voice()] }).collect(),
                ..Track::default()
            }],
            ..Score::default()
        }
    }

    pub fn score(&self) -> &Score {
        &self.score
    }

    pub fn cursor(&self) -> ScoreCursor {
        self.cursor
    }

    pub fn selection(&self) -> Option<BeatSelection> {
        self.selection
    }

    pub fn can_undo(&self) -> bool {
        self.stack.can_undo()
    }

    pub fn can_redo(&self) -> bool {
        self.stack.can_redo()
    }

    pub fn undo_description(&self) -> Option<&str> {
        self.stack.undo_description()
    }

    pub fn redo_description(&self) -> Option<&str> {
        self.stack.redo_description()
    }

    /// Starts over on another score, forgetting the history.
    pub fn reset(&mut self, score: Score, cursor: ScoreCursor) {
        self.stack.clear();
        self.cursor = clamp_cursor(&score, cursor);
        self.score = score;
        self.selection = None;
    }

    pub fn clear_selection(&mut self) {
        self.selection = None;
    }

    // ----- cursor and selection -----

    pub fn move_left(&mut self) {
        self.selection = None;
        self.cursor = self.step_left(self.clamped());
    }

    pub fn move_right(&mut self) {
        self.selection = None;
        self.cursor = self.step_right(self.clamped());
    }

    pub fn extend_selection_left(&mut self) {
        let next = self.step_left(self.clamped());
        self.extend_selection(next);
    }

    pub fn extend_selection_right(&mut self) {
        let next = self.step_right(self.clamped());
        self.extend_selection(next);
    }

    /// Extends (or starts) the selection from its anchor to the given beat, as a pointer drag does.
    pub fn extend_selection_to(&mut self, bar_index: usize, beat_index: usize) {
        let c = self.clamped();
        let next = clamp_cursor(&self.score, ScoreCursor { bar_index, beat_index, ..c });
        self.extend_selection(next);
    }

    pub fn move_up(&mut self) {
        let c = self.clamped();
        self.cursor = clamp_cursor(&self.score, ScoreCursor { string: c.string - 1, ..c });
    }

    pub fn move_down(&mut self) {
        let c = self.clamped();
        self.cursor = clamp_cursor(&self.score, ScoreCursor { string: c.string + 1, ..c });
    }

    pub fn select_track(&mut self, track_index: usize) {
        self.selection = None;
        self.cursor = clamp_cursor(&self.score, ScoreCursor { track_index, ..self.cursor });
    }

    pub fn set_cursor(&mut self, bar_index: usize, beat_index: usize, string: i32) {
        self.selection = None;
        self.cursor = clamp_cursor(&self.score, ScoreCursor { bar_index, beat_index, string, ..self.cursor });
    }

    /// Moves to voice 1–4 (index 0–3), adding rest voices to the bar if it has fewer.
    pub fn select_voice(&mut self, voice_index: usize) {
        let target = voice_index.min(MAX_VOICE);
        let c = self.clamped();
        let Some(bar) = self.score.tracks.get(c.track_index).and_then(|t| t.bars.get(c.bar_index)) else { return };
        if target != c.voice_index {
            self.selection = None;
        }
        if target >= bar.voices.len() {
            let mut next = self.score.clone();
            let voices = &mut next.tracks[c.track_index].bars[c.bar_index].voices;
            voices.resize_with(target + 1, rest_voice);
            self.apply(format!("Add voice {}", target + 1), next);
        }
        self.cursor = clamp_cursor(&self.score, ScoreCursor { voice_index: target, ..c });
    }

    // ----- notes -----

    pub fn set_fret(&mut self, fret: i32) {
        let Some(track) = self.current_track() else { return };
        let fret = fret.clamp(0, track.fret_count.max(0));
        let string = self.cursor.string;
        self.edit_beat(format!("Set fret {fret}"), |beat| set_note(beat, string, fret));
    }

    /// Re-fingers the current track, or the selected bars when `selection_only` and there is a selection on it.
    pub fn optimize_fingering(&mut self, selection_only: bool) {
        let ti = self.clamped().track_index;
        let Some(track) = self.score.tracks.get(ti) else { return };
        let range = match self.selection.filter(|s| selection_only && s.track_index == ti) {
            Some(s) => s.start().bar_index..=s.end().bar_index,
            None => all_bars(track.bars.len()),
        };
        let optimized = optimize_fret_positions(track, range, track.fret_count);
        let mut next = self.score.clone();
        next.tracks[ti] = optimized;
        self.apply("Optimize fingering".into(), next);
    }

    /// Enters a pitch: on a drum track the drum is added on the first free line (kept if already there); otherwise the string and fret that play it,
    /// preferring the cursor's string, then the lowest fret, then the nearest string.
    pub fn set_midi_note_on_cursor(&mut self, midi: i32) {
        let c = self.clamped();
        let Some(track) = self.score.tracks.get(c.track_index) else { return };
        if track.is_percussion {
            self.enter_drum(midi, false);
            return;
        }
        let max_fret = track.fret_count.max(0);
        let rank = |&(string, fret): &(i32, i32)| (i32::from(string != c.string), fret, (string - c.string).abs(), string);
        let chosen = (1..)
            .zip(&track.strings)
            .map(|(string, open)| (string, midi - track.capo - open))
            .filter(|&(_, fret)| (0..=max_fret).contains(&fret))
            .min_by_key(rank);
        let Some((string, fret)) = chosen else { return };
        self.edit_beat(format!("Set MIDI note {midi}"), |beat| set_note(beat, string, fret));
        self.cursor = clamp_cursor(&self.score, ScoreCursor { string, ..c });
    }

    /// Drum pad: switches drum `midi` on or off in the beat under the cursor (one undo step). Only on drum tracks.
    pub fn toggle_drum_on_cursor(&mut self, midi: i32) {
        if self.score.tracks.get(self.clamped().track_index).is_some_and(|t| t.is_percussion) {
            self.enter_drum(midi, true);
        }
    }

    /// Adds drum `midi` on the first free line (other drums stay) and moves the cursor there; with `toggle` a drum
    /// already in the beat is removed instead, otherwise it stays. Does nothing when every line is taken.
    fn enter_drum(&mut self, midi: i32, toggle: bool) {
        let c = self.clamped();
        let Some(track) = self.score.tracks.get(c.track_index) else { return };
        let drum = midi.clamp(0, 127);
        let Some(beat) = voice_at(&self.score, c).and_then(|v| v.beats.get(c.beat_index)) else { return };
        if beat.notes.iter().any(|n| n.fret == drum) {
            if toggle {
                self.edit_beat(format!("Remove percussion MIDI {drum}"), |beat| {
                    beat.notes.retain(|n| n.fret != drum);
                    if beat.notes.is_empty() {
                        beat.is_rest = true;
                    }
                });
            }
            return;
        }
        let lines = if track.strings.is_empty() { 6 } else { i32::try_from(track.strings.len()).unwrap_or(i32::MAX) };
        let Some(free) = (1..=lines).find(|line| beat.notes.iter().all(|n| n.string != *line)) else { return };
        self.edit_beat(format!("Set percussion MIDI {drum}"), |beat| set_note(beat, free, drum));
        self.cursor = clamp_cursor(&self.score, ScoreCursor { string: free, ..c });
    }

    /// Moves the cursor's note to the next string up (negative) or down at the same pitch; false when it cannot.
    pub fn shift_note_to_adjacent_string(&mut self, delta: i32) -> bool {
        if delta == 0 {
            return false;
        }
        let c = self.clamped();
        let Some(track) = self.score.tracks.get(c.track_index) else { return false };
        let strings = i32::try_from(track.strings.len()).unwrap_or(i32::MAX);
        let target = c.string + delta;
        if track.is_percussion || track.strings.is_empty() || !(1..=strings).contains(&target) {
            return false;
        }
        let Some(beat) = voice_at(&self.score, c).and_then(|v| v.beats.get(c.beat_index)) else { return false };
        let Some(note) = beat.notes.iter().find(|n| n.string == c.string) else { return false };
        if beat.notes.iter().any(|n| n.string == target) {
            return false;
        }
        let open = |s: i32| track.strings[usize::try_from(s - 1).unwrap_or(0)];
        let fret = open(c.string) + track.capo + note.fret - open(target) - track.capo;
        if !(0..=track.fret_count.max(0)).contains(&fret) {
            return false;
        }
        let Some(next) = transform_voice(&self.score, c, |voice| {
            if let Some(beat) = voice.beats.get_mut(c.beat_index) {
                for n in beat.notes.iter_mut().filter(|n| n.string == c.string) {
                    (n.string, n.fret) = (target, fret);
                }
                beat.notes.sort_by_key(|n| n.string);
            }
        }) else {
            return false;
        };
        self.apply(format!("Shift note to string {target}"), next);
        self.cursor = clamp_cursor(&self.score, ScoreCursor { string: target, ..c });
        true
    }

    pub fn delete_note(&mut self) {
        let string = self.cursor.string;
        self.edit_beat("Delete note".into(), |beat| {
            beat.notes.retain(|n| n.string != string);
            if beat.notes.is_empty() {
                beat.is_rest = true;
            }
        });
    }

    pub fn toggle_rest(&mut self) {
        self.edit_beat("Toggle rest".into(), |beat| {
            beat.notes.clear();
            beat.is_rest = true;
            beat.is_empty = false;
        });
    }

    pub fn set_duration(&mut self, duration: Duration) {
        self.edit_beat(format!("Set duration {}", constant_name(duration)), |beat| beat.duration = duration);
    }

    pub fn toggle_dot(&mut self) {
        self.edit_beat("Toggle dot".into(), |beat| (beat.is_dotted, beat.is_double_dotted) = (!beat.is_dotted, false));
    }

    pub fn toggle_double_dot(&mut self) {
        self.edit_beat("Toggle double dot".into(), |beat| (beat.is_double_dotted, beat.is_dotted) = (!beat.is_double_dotted, false));
    }

    /// None → sharp → flat → natural → none.
    pub fn cycle_forced_accidental(&mut self) {
        self.edit_note("Cycle accidental".into(), |note| {
            note.forced_accidental = match note.forced_accidental {
                ForcedAccidental::None => ForcedAccidental::Sharp,
                ForcedAccidental::Sharp => ForcedAccidental::Flat,
                ForcedAccidental::Flat => ForcedAccidental::Natural,
                ForcedAccidental::Natural => ForcedAccidental::None,
            };
        });
    }

    pub fn toggle_triplet(&mut self) {
        self.edit_beat("Toggle triplet".into(), |beat| beat.tuplet = if beat.tuplet == Some(TRIPLET) { None } else { Some(TRIPLET) });
    }

    /// Sets the tuplet of the selected beats, or of the cursor's beat.
    pub fn set_tuplet(&mut self, tuplet: Option<Tuplet>) {
        let label = tuplet.map_or_else(|| "Clear tuplet".to_owned(), |t| format!("Set tuplet {}:{}", t.enters, t.times));
        match self.selection {
            Some(selection) => self.transform_selected_beats(label, selection, |beat| beat.tuplet = tuplet),
            None => self.edit_beat(label, |beat| beat.tuplet = tuplet),
        }
    }

    pub fn toggle_tie(&mut self) {
        self.edit_note("Toggle tie".into(), |n| n.is_tied = !n.is_tied);
    }

    pub fn toggle_dead(&mut self) {
        self.edit_note("Toggle dead note".into(), |n| n.is_dead = !n.is_dead);
    }

    pub fn toggle_ghost(&mut self) {
        self.edit_note("Toggle ghost note".into(), |n| n.is_ghost = !n.is_ghost);
    }

    pub fn toggle_palm_mute(&mut self) {
        self.edit_note("Toggle palm mute".into(), |n| n.effects.palm_mute = !n.effects.palm_mute);
    }

    pub fn toggle_let_ring(&mut self) {
        self.edit_note("Toggle let ring".into(), |n| n.effects.let_ring = !n.effects.let_ring);
    }

    pub fn toggle_vibrato(&mut self) {
        self.edit_note("Toggle vibrato".into(), |n| n.effects.vibrato = !n.effects.vibrato);
    }

    pub fn toggle_hammer_on_pull_off(&mut self) {
        self.edit_note("Toggle hammer-on/pull-off".into(), |n| n.effects.hammer_on_pull_off = !n.effects.hammer_on_pull_off);
    }

    pub fn toggle_slide(&mut self) {
        self.edit_note("Toggle slide".into(), |n| {
            let slides = &mut n.effects.slide_types;
            if !slides.remove(&SlideType::Legato) {
                slides.insert(SlideType::Legato);
            }
        });
    }

    pub fn toggle_bend(&mut self) {
        self.edit_note("Toggle bend".into(), |n| {
            n.effects.bend_points = if n.effects.bend_points.is_empty() { BendPreset::Full.points() } else { Vec::new() };
        });
    }

    pub fn toggle_staccato(&mut self) {
        self.edit_note("Toggle staccato".into(), |n| n.effects.staccato = !n.effects.staccato);
    }

    pub fn toggle_accent(&mut self) {
        self.edit_note("Toggle accent".into(), |n| n.effects.accent = !n.effects.accent);
    }

    pub fn toggle_heavy_accent(&mut self) {
        self.edit_note("Toggle heavy accent".into(), |n| n.effects.heavy_accent = !n.effects.heavy_accent);
    }

    /// A trill two frets up (within the neck), or none.
    pub fn toggle_note_trill(&mut self) {
        let max_fret = self.current_track().map_or(24, |t| t.fret_count).max(0);
        self.edit_note("Toggle trill".into(), |n| {
            n.effects.trill_fret = if n.effects.trill_fret.is_some() { None } else { Some((n.fret + 2).min(max_fret)) };
        });
    }

    pub fn toggle_note_tremolo_picking(&mut self) {
        self.edit_note("Toggle tremolo picking".into(), |n| {
            n.effects.tremolo_picking = if n.effects.tremolo_picking.is_some() { None } else { Some(Duration::Sixteenth) };
        });
    }

    pub fn set_note_bend_preset(&mut self, preset: BendPreset) {
        self.edit_note(format!("Set bend {}", preset.label()), |n| n.effects.bend_points = preset.points());
    }

    /// Positions clamped to 0..=100 and sorted, values to 0..=300.
    pub fn set_note_bend_points(&mut self, points: &[BendPoint]) {
        let points = normalize_bend(points, 0, 300);
        self.edit_note("Edit bend curve".into(), |n| n.effects.bend_points.clone_from(&points));
    }

    pub fn set_note_slide(&mut self, slide: Option<SlideType>) {
        let label = slide.map_or_else(|| "Clear slide".to_owned(), |s| format!("Set slide {}", constant_name(s)));
        self.edit_note(label, |n| n.effects.slide_types = slide.into_iter().collect::<BTreeSet<_>>());
    }

    pub fn set_note_harmonic(&mut self, harmonic: Option<HarmonicType>) {
        let label = harmonic.map_or_else(|| "Clear harmonic".to_owned(), |h| format!("Set harmonic {}", constant_name(h)));
        self.edit_note(label, |n| n.effects.harmonic = harmonic);
    }

    pub fn set_note_grace(&mut self, grace: Option<GraceNote>) {
        let label = if grace.is_none() { "Clear grace note" } else { "Set grace note" };
        self.edit_note(label.into(), |n| n.effects.grace_note = grace);
    }

    pub fn set_note_left_finger(&mut self, finger: Option<LeftHandFinger>) {
        let label = finger.map_or_else(|| "Clear left finger".to_owned(), |f| format!("Set left finger {}", f.symbol()));
        self.edit_note(label, |n| n.effects.left_finger = finger);
    }

    pub fn set_note_right_finger(&mut self, finger: Option<RightHandFinger>) {
        let label = finger.map_or_else(|| "Clear right finger".to_owned(), |f| format!("Set right finger {}", f.symbol()));
        self.edit_note(label, |n| n.effects.right_finger = finger);
    }

    // ----- beats -----

    /// Inserts a quarter rest after the cursor's beat and moves to it.
    pub fn insert_beat_after(&mut self) {
        let c = self.clamped();
        let at = c.beat_index + 1;
        let Some(next) = transform_voice(&self.score, c, |voice| voice.beats.insert(at.min(voice.beats.len()), rest_beat())) else { return };
        self.apply("Insert beat".into(), next);
        self.selection = None;
        self.cursor = clamp_cursor(&self.score, ScoreCursor { beat_index: at, ..c });
    }

    /// Removes the cursor's beat; the last beat of a voice becomes a rest instead.
    pub fn delete_beat(&mut self) {
        let c = self.clamped();
        let Some(count) = voice_at(&self.score, c).map(|v| v.beats.len()) else { return };
        match count {
            0 => {}
            1 => self.edit_beat("Clear beat to rest".into(), |beat| {
                beat.notes.clear();
                beat.is_rest = true;
                beat.is_empty = false;
            }),
            _ => {
                let Some(next) = transform_voice(&self.score, c, |voice| {
                    if c.beat_index < voice.beats.len() {
                        voice.beats.remove(c.beat_index);
                    }
                }) else {
                    return;
                };
                self.apply("Delete beat".into(), next);
                self.cursor = clamp_cursor(&self.score, c);
                self.selection = clamp_selection(&self.score, self.cursor, self.selection);
            }
        }
    }

    /// Blank chord names clear it.
    pub fn set_chord_name(&mut self, chord: Option<&str>) {
        let chord = chord.map(trim_text).filter(|c| !c.is_empty()).map(str::to_owned);
        let label = chord.as_ref().map_or_else(|| "Clear chord".to_owned(), |c| format!("Set chord {c}"));
        self.edit_beat(label, |beat| beat.chord_name.clone_from(&chord));
    }

    pub fn set_beat_text(&mut self, text: Option<&str>) {
        let text = text.map(trim_text).filter(|t| !t.is_empty()).map(str::to_owned);
        let label = if text.is_none() { "Clear text" } else { "Set text" };
        self.edit_beat(label.into(), |beat| beat.text.clone_from(&text));
    }

    /// The beat's and its notes' dynamic, clamped to 1..=127.
    pub fn set_beat_dynamic(&mut self, dynamic: i32) {
        let dynamic = dynamic.clamp(1, 127);
        self.edit_beat(format!("Set dynamic {dynamic}"), |beat| {
            beat.dynamic = dynamic;
            beat.notes.iter_mut().for_each(|n| n.dynamic = dynamic);
        });
    }

    pub fn set_beat_automation(&mut self, automation: Option<BeatAutomation>) {
        let label = if automation.is_none() { "Clear beat automation" } else { "Set beat automation" };
        self.edit_beat(label.into(), |beat| beat.automation = automation);
    }

    /// Positions clamped to 0..=100 and sorted, values to -600..=300.
    pub fn set_beat_tremolo_bar(&mut self, points: &[BendPoint]) {
        let points = normalize_bend(points, -600, 300);
        let label = if points.is_empty() { "Clear tremolo bar" } else { "Edit tremolo bar" };
        self.edit_beat(label.into(), |beat| beat.effects.tremolo_bar.clone_from(&points));
    }

    pub fn toggle_beat_pick_stroke(&mut self, stroke: PickStroke) {
        self.edit_beat("Toggle pick stroke".into(), |beat| {
            beat.effects.pick_stroke = if beat.effects.pick_stroke == stroke { PickStroke::None } else { stroke };
        });
    }

    pub fn toggle_beat_brush(&mut self, direction: BrushDirection) {
        self.edit_beat("Toggle brush".into(), |beat| {
            beat.effects.brush_direction = if beat.effects.brush_direction == direction { BrushDirection::None } else { direction };
        });
    }

    pub fn toggle_beat_arpeggio(&mut self) {
        self.edit_beat("Toggle arpeggio".into(), |b| b.effects.arpeggio = !b.effects.arpeggio);
    }

    pub fn toggle_beat_tapping(&mut self) {
        self.edit_beat("Toggle tapping".into(), |b| b.effects.tapping = !b.effects.tapping);
    }

    pub fn toggle_beat_slap(&mut self) {
        self.edit_beat("Toggle slap".into(), |b| b.effects.slap = !b.effects.slap);
    }

    pub fn toggle_beat_pop(&mut self) {
        self.edit_beat("Toggle pop".into(), |b| b.effects.pop = !b.effects.pop);
    }

    pub fn toggle_beat_fade_in(&mut self) {
        self.edit_beat("Toggle fade-in".into(), |b| b.effects.fade_in = !b.effects.fade_in);
    }

    // ----- song and tracks -----

    /// `None` keeps the value; the tempo is at least 1.
    pub fn update_song_metadata(
        &mut self,
        title: Option<&str>,
        subtitle: Option<&str>,
        artist: Option<&str>,
        album: Option<&str>,
        tempo: Option<i32>,
    ) {
        let mut next = self.score.clone();
        for (field, value) in [(&mut next.title, title), (&mut next.subtitle, subtitle), (&mut next.artist, artist), (&mut next.album, album)] {
            if let Some(value) = value {
                value.clone_into(field);
            }
        }
        next.tempo = tempo.unwrap_or(next.tempo).max(1);
        self.apply("Update song metadata".into(), next);
    }

    /// Adds a track with one rest bar per master bar (an empty tuning becomes standard guitar) and moves to it.
    pub fn add_track(&mut self, name: &str, is_percussion: bool, strings: &[i32], midi_program: i32) {
        let c = self.clamped();
        let index = self.score.tracks.len();
        let channel = allocate_channel(&self.score.tracks, is_percussion);
        let master_bars = if self.score.master_bars.is_empty() { vec![MasterBar::default()] } else { self.score.master_bars.clone() };
        let bar_count = self.score.master_bars.len().max(1);
        let track_number = i32::try_from(index).unwrap_or(i32::MAX);
        let track = Track {
            index: track_number,
            name: if is_blank(name) { format!("Track {}", index + 1) } else { name.to_owned() },
            is_percussion,
            strings: if strings.is_empty() { STANDARD_GUITAR_TUNING.to_vec() } else { strings.to_vec() },
            channel,
            effect_channel: if is_percussion { 10 } else { next_non_percussion_channel(channel) },
            bars: (0..bar_count)
                .map(|i| Bar {
                    master_bar_index: master_bars.get(i).map_or(i32::try_from(i).unwrap_or(i32::MAX), |m| m.index),
                    voices: vec![rest_voice()],
                })
                .collect(),
            ..Track::default()
        };
        let label = format!("Add track {}", track.name);
        let mut next = self.score.clone();
        next.master_bars = master_bars;
        next.tracks.push(track);
        next.midi_channels = with_track_program(&self.score.midi_channels, &next.tracks, index, if is_percussion { 0 } else { midi_program });
        self.apply(label, next);
        self.selection = None;
        self.cursor = clamp_cursor(&self.score, ScoreCursor { track_index: index, voice_index: 0, beat_index: 0, string: 1, ..c });
    }

    /// Adds a copy of the current track, with its own channel and instrument, and moves to it.
    pub fn duplicate_current_track(&mut self) {
        let c = self.clamped();
        let Some(source) = self.score.tracks.get(c.track_index) else { return };
        let index = self.score.tracks.len();
        let channel = allocate_channel(&self.score.tracks, source.is_percussion);
        let copy = Track {
            index: i32::try_from(index).unwrap_or(i32::MAX),
            name: format!("{} (Copy)", source.name),
            port: 1,
            channel,
            effect_channel: if source.is_percussion { 10 } else { next_non_percussion_channel(channel) },
            ..source.clone()
        };
        let program = track_program(&self.score, source);
        let label = format!("Duplicate track {}", source.name);
        let mut next = self.score.clone();
        next.tracks.push(copy);
        next.midi_channels = with_track_program(&self.score.midi_channels, &next.tracks, index, program);
        self.apply(label, next);
        self.selection = None;
        self.cursor = clamp_cursor(&self.score, ScoreCursor { track_index: index, ..c });
    }

    /// Removes the current track unless it is the only one.
    pub fn delete_current_track(&mut self) -> bool {
        if self.score.tracks.len() <= 1 {
            return false;
        }
        let c = self.clamped();
        let Some(removed) = self.score.tracks.get(c.track_index) else { return false };
        let label = format!("Delete track {}", removed.name);
        let mut next = self.score.clone();
        next.tracks.remove(c.track_index);
        reindex_tracks(&mut next.tracks);
        if next.midi_channels.len() != 64 && c.track_index < next.midi_channels.len() {
            next.midi_channels.remove(c.track_index);
        }
        self.apply(label, next);
        self.selection = None;
        let last = self.score.tracks.len().saturating_sub(1);
        self.cursor = clamp_cursor(&self.score, ScoreCursor { track_index: c.track_index.min(last), ..c });
        true
    }

    /// Swaps the current track with the one `delta` places away.
    pub fn move_current_track(&mut self, delta: i32) -> bool {
        let c = self.clamped();
        let from = c.track_index;
        let len = self.score.tracks.len();
        let to = isize::try_from(delta).ok().and_then(|d| from.checked_add_signed(d));
        let Some(to) = to.filter(|&to| delta != 0 && to < len && from < len) else { return false };
        let label = format!("Move track {}", self.score.tracks[from].name);
        let mut next = self.score.clone();
        next.tracks.swap(from, to);
        reindex_tracks(&mut next.tracks);
        if next.midi_channels.len() != 64 && from < next.midi_channels.len() && to < next.midi_channels.len() {
            next.midi_channels.swap(from, to);
        }
        self.apply(label, next);
        self.selection = None;
        self.cursor = clamp_cursor(&self.score, ScoreCursor { track_index: to, ..c });
        true
    }

    pub fn update_current_track(&mut self, update: TrackUpdate) {
        let c = self.clamped();
        let Some(track) = self.score.tracks.get(c.track_index) else { return };
        let strings = update.strings.filter(|s| !s.is_empty()).unwrap_or_else(|| track.strings.clone());
        let mut updated = track.clone();
        if strings.len() < track.strings.len() {
            drop_notes_above_string(&mut updated.bars, i32::try_from(strings.len()).unwrap_or(i32::MAX));
        }
        updated.strings = strings;
        if let Some(name) = update.name.filter(|n| !is_blank(n)) {
            updated.name = name;
        }
        updated.capo = update.capo.map_or(track.capo, |v| v.max(0));
        updated.fret_count = update.fret_count.map_or(track.fret_count, |v| v.max(1));
        updated.is_percussion = update.is_percussion.unwrap_or(track.is_percussion);
        if updated.is_percussion != track.is_percussion {
            // Drums live on channel 10; a melodic track must never keep it.
            if updated.is_percussion {
                (updated.channel, updated.effect_channel) = (10, 10);
            } else if updated.channel == 10 {
                let others: Vec<Track> = self.score.tracks.iter().filter(|t| t.index != track.index).cloned().collect();
                updated.channel = allocate_channel(&others, false);
                updated.effect_channel = next_non_percussion_channel(updated.channel);
            }
        }
        updated.color_rgb = update.color_rgb.unwrap_or(track.color_rgb);
        let label = format!("Update track {}", updated.name);
        let mut next = self.score.clone();
        next.tracks[c.track_index] = updated;
        if let Some(program) = update.midi_program {
            next.midi_channels = with_track_program(&self.score.midi_channels, &next.tracks, c.track_index, program);
        }
        self.apply(label, next);
        self.cursor = clamp_cursor(&self.score, c);
    }

    /// The current track's effects, clamped (EQ ±12 dB, drive and reverb 0..=1).
    pub fn set_current_track_fx(&mut self, fx: TrackFx) {
        self.set_track_fx(self.clamped().track_index, fx);
    }

    /// The effects of any track, as [`Self::set_current_track_fx`]; the cursor stays where it is.
    pub fn set_track_fx(&mut self, index: usize, fx: TrackFx) {
        let Some(track) = self.score.tracks.get(index) else { return };
        let eq = |v: f32| v.clamp(-12.0, 12.0);
        let unit = |v: f32| v.clamp(0.0, 1.0);
        let clean = TrackFx { low_db: eq(fx.low_db), mid_db: eq(fx.mid_db), high_db: eq(fx.high_db), drive: unit(fx.drive), reverb: unit(fx.reverb) };
        if clean == track.fx {
            return;
        }
        let mut next = self.score.clone();
        next.tracks[index].fx = clean;
        self.apply("Track effects".into(), next);
    }

    /// Standard notation on a treble and bass grand staff, or back to one staff.
    pub fn set_current_track_grand_staff(&mut self, on: bool) {
        let c = self.clamped();
        if self.score.tracks.get(c.track_index).is_none_or(|t| t.grand_staff == on) {
            return;
        }
        let mut next = self.score.clone();
        next.tracks[c.track_index].grand_staff = on;
        self.apply("Grand staff".into(), next);
    }

    /// Replaces the current track's lyrics; blank lines are dropped.
    pub fn set_current_track_lyrics(&mut self, lines: &[LyricLine]) {
        let c = self.clamped();
        let Some(track) = self.score.tracks.get(c.track_index) else { return };
        let clean: Vec<LyricLine> =
            lines.iter().filter(|l| !is_blank(&l.text)).map(|l| LyricLine { start_bar: l.start_bar.max(0), text: l.text.clone() }).collect();
        if clean == track.lyrics {
            return;
        }
        let mut next = self.score.clone();
        next.tracks[c.track_index].lyrics = clean;
        self.apply("Edit lyrics".into(), next);
    }

    pub fn transpose_track(&mut self, semitones: i32, track_index: Option<usize>) {
        let ti = track_index.unwrap_or(self.cursor.track_index);
        let Some(track) = self.score.tracks.get(ti) else { return };
        if semitones == 0 || track.is_percussion || track.strings.is_empty() {
            return;
        }
        let transposed = transpose_track_data(track, semitones);
        if &transposed == track {
            return;
        }
        let mut next = self.score.clone();
        next.tracks[ti] = transposed;
        self.apply(format!("Transpose track {}", signed_label(semitones)), next);
    }

    pub fn transpose_score(&mut self, semitones: i32) {
        if semitones == 0 {
            return;
        }
        let mut next = self.score.clone();
        for track in next.tracks.iter_mut().filter(|t| !t.is_percussion && !t.strings.is_empty()) {
            *track = transpose_track_data(track, semitones);
        }
        self.apply(format!("Transpose score {}", signed_label(semitones)), next);
    }

    // ----- bars -----

    /// Adds a rest bar at the end of every track (same time and key as the last) and moves to it.
    pub fn append_bar(&mut self) {
        let c = self.clamped();
        let last = self.score.master_bars.last();
        let index = i32::try_from(self.score.master_bars.len()).unwrap_or(i32::MAX);
        let master = MasterBar {
            index,
            time_signature: last.map_or(TimeSignature { numerator: 4, denominator: 4 }, |m| m.time_signature),
            key_signature: last.map_or(0, |m| m.key_signature),
            ..MasterBar::default()
        };
        let mut next = self.score.clone();
        next.master_bars.push(master);
        for track in &mut next.tracks {
            track.bars.push(Bar { master_bar_index: index, voices: vec![rest_voice()] });
        }
        self.apply("Append bar".into(), next);
        self.selection = None;
        let bar_index = self.score.tracks.get(c.track_index).map_or(0, |t| t.bars.len().saturating_sub(1));
        self.cursor = clamp_cursor(&self.score, ScoreCursor { bar_index, voice_index: 0, beat_index: 0, ..c });
    }

    /// Inserts a rest bar before `bar_index` (the cursor's bar by default) in every track, renumbering the bars.
    pub fn insert_bar_at(&mut self, bar_index: Option<usize>) {
        let c = self.clamped();
        let at = bar_index.unwrap_or(self.cursor.bar_index).min(self.score.master_bars.len());
        let template = self.score.master_bars.get(at).or_else(|| self.score.master_bars.get(at.saturating_sub(1)));
        let master = MasterBar {
            time_signature: template.map_or(TimeSignature { numerator: 4, denominator: 4 }, |m| m.time_signature),
            key_signature: template.map_or(0, |m| m.key_signature),
            triplet_feel: template.map_or(TripletFeel::None, |m| m.triplet_feel),
            ..MasterBar::default()
        };
        let mut next = self.score.clone();
        next.master_bars.insert(at, master);
        renumber(next.master_bars.iter_mut().map(|m| &mut m.index));
        for track in &mut next.tracks {
            let track_at = at.min(track.bars.len());
            track.bars.insert(track_at, Bar { master_bar_index: 0, voices: vec![rest_voice()] });
            renumber(track.bars.iter_mut().map(|b| &mut b.master_bar_index));
        }
        self.apply(format!("Insert bar at {}", at + 1), next);
        self.cursor = clamp_cursor(&self.score, ScoreCursor { bar_index: at, voice_index: 0, beat_index: 0, ..c });
        self.selection = clamp_selection(&self.score, self.cursor, self.selection);
    }

    /// Deletes bar `bar_index` (the cursor's by default) from every track unless it is the only bar.
    pub fn delete_bar_at(&mut self, bar_index: Option<usize>) -> bool {
        let len = self.score.master_bars.len();
        if len <= 1 {
            return false;
        }
        let c = self.clamped();
        let target = bar_index.unwrap_or(self.cursor.bar_index).min(len - 1);
        let mut next = self.score.clone();
        next.master_bars.remove(target);
        renumber(next.master_bars.iter_mut().map(|m| &mut m.index));
        for track in &mut next.tracks {
            if target < track.bars.len() {
                track.bars.remove(target);
            } else {
                track.bars.retain(|b| usize::try_from(b.master_bar_index).ok() != Some(target));
            }
            renumber(track.bars.iter_mut().map(|b| &mut b.master_bar_index));
        }
        self.apply(format!("Delete bar {}", target + 1), next);
        let bar_index = target.min(self.score.master_bars.len().saturating_sub(1));
        self.cursor = clamp_cursor(&self.score, ScoreCursor { bar_index, voice_index: 0, beat_index: 0, ..c });
        self.selection = clamp_selection(&self.score, self.cursor, self.selection);
        true
    }

    /// Changes bar `bar_index` (the cursor's by default).
    pub fn update_master_bar(&mut self, bar_index: Option<usize>, update: MasterBarUpdate) {
        let Some(last) = self.score.master_bars.len().checked_sub(1) else { return };
        let target = bar_index.unwrap_or(self.cursor.bar_index).min(last);
        let mb = &self.score.master_bars[target];
        let marker = if update.clear_marker {
            None
        } else if let Some(title) = &update.marker_title {
            let title = trim_text(title);
            (!title.is_empty())
                .then(|| Marker { title: title.to_owned(), color_rgb: mb.marker.as_ref().map_or(DEFAULT_MARKER_COLOR, |m| m.color_rgb) })
        } else {
            mb.marker.clone()
        };
        let updated = MasterBar {
            time_signature: update.time_signature.unwrap_or(mb.time_signature),
            key_signature: update.key_signature.map_or(mb.key_signature, |k| k.clamp(-7, 7)),
            is_repeat_start: update.is_repeat_start.unwrap_or(mb.is_repeat_start),
            repeat_count: update.repeat_count.map_or(mb.repeat_count, |r| r.max(0)),
            alternate_ending_mask: update.alternate_ending_mask.unwrap_or(mb.alternate_ending_mask),
            marker,
            triplet_feel: update.triplet_feel.unwrap_or(mb.triplet_feel),
            is_free_time: update.is_free_time.unwrap_or(mb.is_free_time),
            is_anacrusis: target == 0 && update.is_anacrusis.unwrap_or(mb.is_anacrusis),
            barline: update.barline.unwrap_or(mb.barline),
            is_double_bar: update.barline.map_or(mb.is_double_bar, |b| b == BarlineStyle::Double),
            ..mb.clone()
        };
        let mut next = self.score.clone();
        next.master_bars[target] = updated;
        self.apply(format!("Update bar {}", target + 1), next);
    }

    pub fn toggle_free_time(&mut self) {
        let Some(free) = self.score.master_bars.get(self.cursor.bar_index).map(|m| m.is_free_time) else { return };
        self.update_master_bar(None, MasterBarUpdate { is_free_time: Some(!free), ..MasterBarUpdate::default() });
    }

    pub fn toggle_anacrusis(&mut self) {
        let Some(pickup) = self.score.master_bars.first().map(|m| m.is_anacrusis) else { return };
        self.update_master_bar(Some(0), MasterBarUpdate { is_anacrusis: Some(!pickup), ..MasterBarUpdate::default() });
    }

    pub fn set_barline(&mut self, style: BarlineStyle) {
        self.update_master_bar(None, MasterBarUpdate { barline: Some(style), ..MasterBarUpdate::default() });
    }

    /// The manual width of `bars` (by default the selected bars, else the cursor's), clamped to the model's limits;
    /// not a number resets it to 1.
    pub fn set_bar_width_scale(&mut self, scale: f32, bars: Option<RangeInclusive<usize>>) {
        let bars = bars.unwrap_or_else(|| self.default_bar_range());
        let scale = if scale.is_finite() { scale.clamp(MasterBar::MIN_WIDTH_SCALE, MasterBar::MAX_WIDTH_SCALE) } else { 1.0 };
        let mut next = self.score.clone();
        for (_, mb) in next.master_bars.iter_mut().enumerate().filter(|(i, _)| bars.contains(i)) {
            mb.width_scale = scale;
        }
        self.apply("Set bar width".into(), next);
    }

    pub fn reset_bar_width_scale(&mut self, bars: Option<RangeInclusive<usize>>) {
        self.set_bar_width_scale(1.0, bars);
    }

    /// Adds the direction to the cursor's bar, or removes it if it is there.
    pub fn toggle_master_bar_direction(&mut self, direction: BarDirection) {
        let Some(last) = self.score.master_bars.len().checked_sub(1) else { return };
        let target = self.cursor.bar_index.min(last);
        let mut next = self.score.clone();
        let mb = &mut next.master_bars[target];
        if mb.directions.contains(&direction) {
            mb.directions.retain(|&d| d != direction);
        } else {
            mb.add_direction(direction);
        }
        self.apply(format!("Toggle direction {}", constant_name(direction)), next);
    }

    /// Fills short bars with rests and trims long ones, in the current track or all of them.
    pub fn complete_or_reduce_bars_with_rests(&mut self, all_tracks: bool) {
        let c = self.clamped();
        let next = complete_or_reduce_bars_with_rests(&self.score, (!all_tracks).then_some(c.track_index));
        let label = if all_tracks { "Complete/reduce bars (all tracks)" } else { "Complete/reduce bars" };
        self.apply(label.into(), next);
        self.cursor = clamp_cursor(&self.score, c);
        self.selection = clamp_selection(&self.score, self.cursor, self.selection);
    }

    /// Rebars the current track so each bar holds its time signature's length.
    pub fn arrange_current_track_bars(&mut self) {
        let c = self.clamped();
        let next = arrange_bars(&self.score, c.track_index);
        self.apply("Arrange bars".into(), next);
        self.cursor = clamp_cursor(&self.score, c);
        self.selection = clamp_selection(&self.score, self.cursor, self.selection);
    }

    // ----- sections -----

    /// Bars with a titled marker: (bar index, marker).
    pub fn list_sections(&self) -> Vec<(i32, Marker)> {
        self.score.master_bars.iter().filter_map(|mb| mb.marker.as_ref().filter(|m| !is_blank(&m.title)).map(|m| (mb.index, m.clone()))).collect()
    }

    pub fn jump_to_next_section(&mut self) -> bool {
        let c = self.clamped();
        let bar = i64::try_from(c.bar_index).unwrap_or(i64::MAX);
        let target = self.score.master_bars.iter().find(|mb| i64::from(mb.index) > bar && has_section(mb));
        self.jump_to(c, target.map(|mb| mb.index))
    }

    pub fn jump_to_prev_section(&mut self) -> bool {
        let c = self.clamped();
        let bar = i64::try_from(c.bar_index).unwrap_or(i64::MAX);
        let target = self.score.master_bars.iter().rev().find(|mb| i64::from(mb.index) < bar && has_section(mb));
        self.jump_to(c, target.map(|mb| mb.index))
    }

    fn jump_to(&mut self, c: ScoreCursor, bar: Option<i32>) -> bool {
        let Some(bar) = bar else { return false };
        let bar_index = usize::try_from(bar).unwrap_or(0);
        self.selection = None;
        self.cursor = clamp_cursor(&self.score, ScoreCursor { bar_index, beat_index: 0, ..c });
        true
    }

    // ----- clipboard -----

    /// The selected beats, or the cursor's beat.
    pub fn copy_selection(&self) -> Vec<Beat> {
        self.active_selection().map(|range| self.beats_in(range)).unwrap_or_default()
    }

    /// Copies the selected beats and turns them into rests of the same length.
    pub fn cut_selection(&mut self) -> Vec<Beat> {
        self.clear_selected_beats_to_rests("Cut selection")
    }

    pub fn delete_selection(&mut self) {
        self.clear_selected_beats_to_rests("Delete selection");
    }

    /// Overwrites beats from the cursor on, continuing into the next bars; what is left past the last bar is appended
    /// to it. Notes outside the track's strings and frets are dropped or clamped.
    pub fn paste_selection(&mut self, beats: &[Beat]) {
        let c = self.clamped();
        let Some(track) = self.score.tracks.get(c.track_index) else { return };
        if beats.is_empty() || track.bars.is_empty() || c.voice_index > MAX_VOICE {
            return;
        }
        let mut pending = beats.iter().map(|b| sanitize_beat(b, track)).peekable();
        let mut bars = track.bars.clone();
        let last = bars.len() - 1;
        let mut beat_index = c.beat_index;
        for (bar_index, bar) in bars.iter_mut().enumerate().skip(c.bar_index.min(last)) {
            if pending.peek().is_none() {
                break;
            }
            if bar.voices.len() <= c.voice_index {
                bar.voices.resize_with(c.voice_index + 1, rest_voice);
            }
            let voice = &mut bar.voices[c.voice_index].beats;
            let from = beat_index.min(voice.len());
            for slot in voice.iter_mut().skip(from) {
                match pending.next() {
                    Some(beat) => *slot = beat,
                    None => break,
                }
            }
            if bar_index == last {
                voice.extend(pending.by_ref());
            }
            beat_index = 0;
        }
        let mut next = self.score.clone();
        next.tracks[c.track_index].bars = bars;
        self.apply("Paste selection".into(), next);
        self.cursor = clamp_cursor(&self.score, c);
        self.selection = None;
    }

    /// Moves the frets of the selected notes (or the cursor's beat), clamped to the neck.
    pub fn transpose_selection(&mut self, semitones: i32) {
        let Some(range) = self.active_selection().filter(|_| semitones != 0) else { return };
        let Some(track) = self.score.tracks.get(range.track_index).filter(|t| !t.is_percussion) else { return };
        let max_fret = track.fret_count.max(0);
        self.transform_selected_beats(format!("Transpose selection {}", signed_label(semitones)), range, |beat| {
            for note in &mut beat.notes {
                note.fret = note.fret.saturating_add(semitones).clamp(0, max_fret);
            }
        });
    }

    pub fn copy_current_beat(&self) -> Option<Beat> {
        let c = self.clamped();
        voice_at(&self.score, c).and_then(|v| v.beats.get(c.beat_index)).cloned()
    }

    pub fn paste_beat(&mut self, beat: &Beat) {
        let Some(track) = self.current_track() else { return };
        let beat = sanitize_beat(beat, track);
        self.edit_beat("Paste beat".into(), |b| b.clone_from(&beat));
    }

    pub fn copy_current_bar(&self) -> Option<Bar> {
        let c = self.clamped();
        self.score.tracks.get(c.track_index).and_then(|t| t.bars.get(c.bar_index)).cloned()
    }

    /// Replaces bar `target` (the cursor's by default) of the current track with `bar`, every voice included.
    pub fn paste_bar(&mut self, bar: &Bar, target: Option<usize>) {
        let c = self.clamped();
        let target = target.unwrap_or(self.cursor.bar_index);
        let Some(track) = self.score.tracks.get(c.track_index).filter(|t| target < t.bars.len()) else { return };
        let voices = if bar.voices.is_empty() {
            vec![rest_voice()]
        } else {
            bar.voices
                .iter()
                .map(|v| Voice {
                    beats: if v.beats.is_empty() { vec![rest_beat()] } else { v.beats.iter().map(|b| sanitize_beat(b, track)).collect() },
                })
                .collect()
        };
        let mut next = self.score.clone();
        next.tracks[c.track_index].bars[target] = Bar { master_bar_index: i32::try_from(target).unwrap_or(i32::MAX), voices };
        self.apply(format!("Paste bar {}", target + 1), next);
        self.cursor = clamp_cursor(&self.score, ScoreCursor { bar_index: target, ..c });
        self.selection = clamp_selection(&self.score, self.cursor, self.selection);
    }

    // ----- history -----

    pub fn undo(&mut self) -> bool {
        if !self.stack.can_undo() {
            return false;
        }
        self.score = self.stack.undo(&self.score);
        self.after_history();
        true
    }

    pub fn redo(&mut self) -> bool {
        if !self.stack.can_redo() {
            return false;
        }
        self.score = self.stack.redo(&self.score);
        self.after_history();
        true
    }

    fn after_history(&mut self) {
        self.cursor = clamp_cursor(&self.score, self.cursor);
        self.selection = clamp_selection(&self.score, self.cursor, self.selection);
    }

    // ----- helpers -----

    /// Makes `next` the score as one undo step, unless nothing changed.
    fn apply(&mut self, description: String, next: Score) {
        if next == self.score {
            return;
        }
        let snapshot = Snapshot { description, before: self.score.clone(), after: next };
        self.score = self.stack.apply(&self.score, Box::new(snapshot));
    }

    fn clamped(&self) -> ScoreCursor {
        clamp_cursor(&self.score, self.cursor)
    }

    fn current_track(&self) -> Option<&Track> {
        self.score.tracks.get(self.cursor.track_index)
    }

    fn default_bar_range(&self) -> RangeInclusive<usize> {
        self.selection.map_or(self.cursor.bar_index..=self.cursor.bar_index, |s| s.start().bar_index..=s.end().bar_index)
    }

    fn step_left(&self, c: ScoreCursor) -> ScoreCursor {
        let Some(track) = self.score.tracks.get(c.track_index) else { return c };
        if c.beat_index > 0 {
            return ScoreCursor { beat_index: c.beat_index - 1, ..c };
        }
        if c.bar_index == 0 {
            return c;
        }
        let prev = &track.bars[c.bar_index - 1];
        let voice_index = c.voice_index.min(prev.voices.len().saturating_sub(1));
        let beat_index = prev.voices.get(voice_index).map_or(1, |v| v.beats.len()).saturating_sub(1);
        clamp_cursor(&self.score, ScoreCursor { bar_index: c.bar_index - 1, voice_index, beat_index, ..c })
    }

    fn step_right(&self, c: ScoreCursor) -> ScoreCursor {
        let Some(track) = self.score.tracks.get(c.track_index) else { return c };
        let Some(voice) = track.bars.get(c.bar_index).and_then(|b| b.voices.get(c.voice_index)) else { return c };
        if c.beat_index + 1 < voice.beats.len() {
            ScoreCursor { beat_index: c.beat_index + 1, ..c }
        } else if c.bar_index + 1 < track.bars.len() {
            clamp_cursor(&self.score, ScoreCursor { bar_index: c.bar_index + 1, beat_index: 0, ..c })
        } else {
            c
        }
    }

    fn extend_selection(&mut self, next: ScoreCursor) {
        let c = self.clamped();
        if self.score.tracks.get(c.track_index).is_none_or(|t| t.bars.is_empty()) {
            return;
        }
        let anchor = match self.selection {
            Some(s) if s.track_index == c.track_index && s.voice_index == c.voice_index => s.anchor,
            _ => BeatPosition { bar_index: c.bar_index, beat_index: c.beat_index },
        };
        self.cursor = next;
        let focus = BeatPosition { bar_index: next.bar_index, beat_index: next.beat_index };
        self.selection = Some(BeatSelection { track_index: c.track_index, voice_index: c.voice_index, anchor, focus });
    }

    /// The selection, or the cursor's beat as a one-beat selection.
    fn active_selection(&self) -> Option<BeatSelection> {
        if let Some(s) = self.selection
            && self.score.tracks.get(s.track_index).is_some_and(|t| !t.bars.is_empty())
        {
            return Some(s);
        }
        let c = self.clamped();
        if self.score.tracks.get(c.track_index).is_none_or(|t| t.bars.is_empty()) {
            return None;
        }
        let at = BeatPosition { bar_index: c.bar_index, beat_index: c.beat_index };
        Some(BeatSelection { track_index: c.track_index, voice_index: c.voice_index, anchor: at, focus: at })
    }

    fn beats_in(&self, range: BeatSelection) -> Vec<Beat> {
        let Some(track) = self.score.tracks.get(range.track_index) else { return Vec::new() };
        selected_spans(track, range).into_iter().flat_map(|(bar, voice, beats)| track.bars[bar].voices[voice].beats[beats].to_vec()).collect()
    }

    fn clear_selected_beats_to_rests(&mut self, description: &str) -> Vec<Beat> {
        let Some(range) = self.active_selection() else { return Vec::new() };
        let copied = self.beats_in(range);
        self.transform_selected_beats(description.into(), range, |beat| {
            *beat = Beat {
                duration: beat.duration,
                is_dotted: beat.is_dotted,
                is_double_dotted: beat.is_double_dotted,
                tuplet: beat.tuplet,
                is_rest: true,
                ..Beat::default()
            };
        });
        copied
    }

    fn transform_selected_beats(&mut self, description: String, range: BeatSelection, transform: impl Fn(&mut Beat)) {
        let Some(track) = self.score.tracks.get(range.track_index) else { return };
        if track.bars.is_empty() {
            return;
        }
        let spans = selected_spans(track, range);
        let mut next = self.score.clone();
        for (bar, voice, beats) in spans {
            next.tracks[range.track_index].bars[bar].voices[voice].beats[beats].iter_mut().for_each(&transform);
        }
        self.apply(description, next);
    }

    /// Changes the note on the cursor's string, if the cursor's beat has one.
    fn edit_note(&mut self, description: String, transform: impl Fn(&mut Note)) {
        let string = self.cursor.string;
        self.edit_beat(description, |beat| beat.notes.iter_mut().filter(|n| n.string == string).for_each(&transform));
    }

    fn edit_beat(&mut self, description: String, transform: impl FnOnce(&mut Beat)) {
        let c = self.clamped();
        let Some(next) = transform_voice(&self.score, c, |voice| {
            if let Some(beat) = voice.beats.get_mut(c.beat_index) {
                transform(beat);
            }
        }) else {
            return;
        };
        self.apply(description, next);
        self.cursor = clamp_cursor(&self.score, c);
    }
}

fn has_section(mb: &MasterBar) -> bool {
    mb.marker.as_ref().is_some_and(|m| !is_blank(&m.title))
}

fn voice_at(score: &Score, c: ScoreCursor) -> Option<&Voice> {
    score.tracks.get(c.track_index)?.bars.get(c.bar_index)?.voices.get(c.voice_index)
}

/// The score with the cursor's voice changed (rest voices are added up to it if the bar has fewer); `None` when
/// there is no such bar or the voice is beyond the fourth.
fn transform_voice(score: &Score, c: ScoreCursor, transform: impl FnOnce(&mut Voice)) -> Option<Score> {
    score.tracks.get(c.track_index)?.bars.get(c.bar_index)?;
    if c.voice_index > MAX_VOICE {
        return None;
    }
    let mut next = score.clone();
    let voices = &mut next.tracks[c.track_index].bars[c.bar_index].voices;
    if voices.len() <= c.voice_index {
        voices.resize_with(c.voice_index + 1, rest_voice);
    }
    transform(&mut voices[c.voice_index]);
    Some(next)
}

/// For each bar of the selection: the bar, the voice and the range of selected beats in it.
fn selected_spans(track: &Track, range: BeatSelection) -> Vec<(usize, usize, RangeInclusive<usize>)> {
    let Some(last_bar) = track.bars.len().checked_sub(1) else { return Vec::new() };
    let (start, end) = (range.start(), range.end());
    let (from, to) = (start.bar_index.min(last_bar), end.bar_index.min(last_bar));
    let mut out = Vec::new();
    for bar in from..=to {
        let Some(voice) = track.bars[bar].voices.get(range.voice_index) else { continue };
        let Some(last_beat) = voice.beats.len().checked_sub(1) else { continue };
        let first = if bar == start.bar_index { start.beat_index.min(last_beat) } else { 0 };
        let end_beat = if bar == end.bar_index { end.beat_index.min(last_beat) } else { last_beat };
        if first <= end_beat {
            out.push((bar, range.voice_index, first..=end_beat));
        }
    }
    out
}

fn clamp_cursor(score: &Score, raw: ScoreCursor) -> ScoreCursor {
    let Some(last_track) = score.tracks.len().checked_sub(1) else { return ScoreCursor::default() };
    let track_index = raw.track_index.min(last_track);
    let track = &score.tracks[track_index];
    let string = raw.string.clamp(1, i32::try_from(track.strings.len()).unwrap_or(i32::MAX).max(1));
    let base = ScoreCursor { track_index, bar_index: 0, voice_index: 0, beat_index: 0, string };
    let Some(last_bar) = track.bars.len().checked_sub(1) else { return base };
    let bar_index = raw.bar_index.min(last_bar);
    let bar = &track.bars[bar_index];
    let Some(last_voice) = bar.voices.len().checked_sub(1) else { return ScoreCursor { bar_index, ..base } };
    let voice_index = raw.voice_index.min(last_voice);
    let beat_index = raw.beat_index.min(bar.voices[voice_index].beats.len().saturating_sub(1));
    ScoreCursor { bar_index, voice_index, beat_index, ..base }
}

/// The selection if it is still on the cursor's track and both ends still exist.
fn clamp_selection(score: &Score, cursor: ScoreCursor, selection: Option<BeatSelection>) -> Option<BeatSelection> {
    let s = selection?;
    if s.track_index != cursor.track_index {
        return None;
    }
    let track = score.tracks.get(s.track_index)?;
    let exists =
        |p: BeatPosition| track.bars.get(p.bar_index).and_then(|b| b.voices.get(s.voice_index)).is_some_and(|v| p.beat_index < v.beats.len());
    (exists(s.start()) && exists(s.end())).then_some(s)
}

fn normalize_bend(points: &[BendPoint], min: i32, max: i32) -> Vec<BendPoint> {
    let mut out: Vec<BendPoint> =
        points.iter().map(|p| BendPoint { position: p.position.clamp(0, 100), value: p.value.clamp(min, max), vibrato: p.vibrato }).collect();
    out.sort_by_key(|p| p.position);
    out
}

fn renumber<'a>(indices: impl Iterator<Item = &'a mut i32>) {
    for (i, index) in (0..).zip(indices) {
        *index = i;
    }
}

fn reindex_tracks(tracks: &mut [Track]) {
    renumber(tracks.iter_mut().map(|t| &mut t.index));
}

/// Notes on strings above `max` are removed; beats left without notes become rests.
fn drop_notes_above_string(bars: &mut [Bar], max: i32) {
    for beat in bars.iter_mut().flat_map(|b| &mut b.voices).flat_map(|v| &mut v.beats) {
        let before = beat.notes.len();
        beat.notes.retain(|n| n.string <= max);
        if beat.notes.len() != before && beat.notes.is_empty() {
            beat.is_rest = true;
            beat.is_empty = false;
        }
    }
}

/// A beat fitted to a track: notes off its strings dropped, frets clamped to its neck, sorted by string.
fn sanitize_beat(beat: &Beat, track: &Track) -> Beat {
    let max_string = i32::try_from(track.strings.len()).unwrap_or(i32::MAX).max(1);
    let max_fret = track.fret_count.max(0);
    let mut notes: Vec<Note> =
        beat.notes.iter().filter(|n| (1..=max_string).contains(&n.string)).map(|n| Note { fret: n.fret.clamp(0, max_fret), ..n.clone() }).collect();
    notes.sort_by_key(|n| n.string);
    let is_rest = beat.is_rest || (!beat.is_empty && notes.is_empty() && !beat.notes.is_empty());
    Beat { notes, is_rest, ..beat.clone() }
}

fn transpose_track_data(track: &Track, semitones: i32) -> Track {
    let max_fret = track.fret_count.max(0);
    let mut out = track.clone();
    for beat in out.bars.iter_mut().flat_map(|b| &mut b.voices).flat_map(|v| &mut v.beats).filter(|b| !b.notes.is_empty()) {
        beat.notes = transpose_notes(&beat.notes, &track.strings, max_fret, semitones);
    }
    out
}

/// Keeps each note on its string when the new fret fits; otherwise moves it to the nearest free string that can
/// play the pitch, or clamps the fret when none can.
fn transpose_notes(notes: &[Note], strings: &[i32], max_fret: i32, semitones: i32) -> Vec<Note> {
    let string_count = i32::try_from(strings.len()).unwrap_or(i32::MAX);
    let mut result: Vec<Option<Note>> = vec![None; notes.len()];
    let mut used = HashSet::new();
    for (slot, note) in result.iter_mut().zip(notes) {
        if !(1..=string_count).contains(&note.string) {
            *slot = Some(note.clone());
            continue;
        }
        let fret = note.fret.saturating_add(semitones);
        if (0..=max_fret).contains(&fret) {
            *slot = Some(Note { fret, ..note.clone() });
            used.insert(note.string);
        }
    }
    for (slot, note) in result.iter_mut().zip(notes) {
        if slot.is_some() {
            continue;
        }
        let pitch = strings[usize::try_from(note.string - 1).unwrap_or(0)].saturating_add(note.fret).saturating_add(semitones);
        let mut candidates: Vec<(i32, i32)> =
            (1..).zip(strings).map(|(s, open)| (s, pitch - open)).filter(|&(_, fret)| (0..=max_fret).contains(&fret)).collect();
        candidates.sort_by_key(|&(s, fret)| ((s - note.string).abs(), fret, s));
        let chosen = candidates.iter().find(|(s, _)| !used.contains(s)).or(candidates.first());
        let (string, fret) = chosen.copied().unwrap_or((note.string, note.fret.saturating_add(semitones).clamp(0, max_fret)));
        *slot = Some(Note { string, fret, ..note.clone() });
        used.insert(string);
    }
    let mut out: Vec<Note> = result.into_iter().flatten().collect();
    out.sort_by_key(|n| n.string);
    out
}

/// The first free melodic channel (1..=16, not 10); drums always use 10.
fn allocate_channel(tracks: &[Track], is_percussion: bool) -> i32 {
    if is_percussion {
        return 10;
    }
    let used: HashSet<i32> = tracks.iter().map(|t| t.channel).collect();
    if let Some(free) = (1..=16).find(|ch| *ch != 10 && !used.contains(ch)) {
        return free;
    }
    let fallback = i32::try_from(tracks.len() % 15).unwrap_or(0) + 1;
    if fallback >= 10 { fallback + 1 } else { fallback }
}

fn next_non_percussion_channel(channel: i32) -> i32 {
    let next = channel % 16 + 1;
    if next == 10 { 11 } else { next }
}

/// The GM program a track plays (25, steel guitar, when unknown); 0 for drums.
fn track_program(score: &Score, track: &Track) -> i32 {
    if track.is_percussion {
        return 0;
    }
    let at = |i: i32| usize::try_from(i).ok().and_then(|i| score.midi_channels.get(i));
    let channel = if score.midi_channels.len() == 64 {
        at((track.port - 1).max(0) * 16 + (track.channel - 1)).or_else(|| at(track.channel - 1))
    } else {
        at(track.index).or_else(|| at(track.channel - 1))
    };
    channel.map_or(25, |c| c.instrument).clamp(0, 127)
}

/// The MIDI channels with the track's program set: a 64-slot table by port and channel, or one entry per track.
fn with_track_program(channels: &[MidiChannel], tracks: &[Track], track_index: usize, program: i32) -> Vec<MidiChannel> {
    let program = program.clamp(0, 127);
    let mut out = channels.to_vec();
    if channels.len() == 64 {
        let Some(track) = tracks.get(track_index) else { return out };
        let slot = ((track.port - 1).max(0) * 16 + (track.channel - 1)).clamp(0, 63);
        out[usize::try_from(slot).unwrap_or(0)].instrument = program;
        return out;
    }
    if out.len() < tracks.len() {
        out.resize(tracks.len(), MidiChannel { instrument: 25, volume: 100, balance: 64, chorus: 0, reverb: 0, phaser: 0, tremolo: 0 });
    }
    if let Some(channel) = out.get_mut(track_index) {
        channel.instrument = program;
    }
    out
}
