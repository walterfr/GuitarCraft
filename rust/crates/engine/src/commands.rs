//! The command registry: every editor action runnable by id with JSON arguments, shared by the GUI, the CLI and the automation server.
//!
//! Ids are `group.action` in snake_case. Human-facing positions are 1-based (`bar`, `beat`, `track`, `voice`, `string`), as in the UI.
//! Text-valued lists use small syntaxes, validated before anything changes:
//! - bend and tremolo-bar `points`: `position:value` pairs separated by commas, e.g. `0:0,50:100,100:100` (empty clears);
//! - `strings`: MIDI pitches from the highest string to the lowest, separated by commas, e.g. `64,59,55,50,45,40`;
//! - lyrics `lines`: one `bar:text` per line (newline separated, `bar` is 1-based); empty text clears all lyrics. One
//!   space may follow the colon; each further space, there and between syllables, skips a note.

use std::ops::RangeInclusive;

use guitarcraft_edit::{BendPreset, MasterBarUpdate, ScoreEditor, TrackUpdate};
use guitarcraft_model::{
    BarDirection, BarlineStyle, BendPoint, BrushDirection, Duration, GraceNote, HarmonicType, LeftHandFinger, LyricLine, MasterBar, PickStroke,
    RightHandFinger, SlideType, TimeSignature, TrackFx, TripletFeel, Tuplet,
};
use serde_json::{Map, Value};

use crate::Document;

/// What a command argument must look like.
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum ParamKind {
    Integer { min: i64, max: i64 },
    Number { min: f64, max: f64 },
    Boolean,
    Text,
    Choice(&'static [&'static str]),
}

/// One named argument of a command.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Param {
    pub name: &'static str,
    pub kind: ParamKind,
    pub required: bool,
    pub description: &'static str,
}

/// One editor action.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Command {
    pub id: &'static str,
    pub label: &'static str,
    pub menu: &'static str,
    pub shortcut: Option<&'static str>,
    pub params: &'static [Param],
}

// ----- table building blocks -----

const BIG: i64 = 100_000;

const fn int(name: &'static str, min: i64, max: i64, required: bool, description: &'static str) -> Param {
    Param { name, kind: ParamKind::Integer { min, max }, required, description }
}

const fn num(name: &'static str, min: f64, max: f64, required: bool, description: &'static str) -> Param {
    Param { name, kind: ParamKind::Number { min, max }, required, description }
}

const fn flag(name: &'static str, required: bool, description: &'static str) -> Param {
    Param { name, kind: ParamKind::Boolean, required, description }
}

const fn text(name: &'static str, required: bool, description: &'static str) -> Param {
    Param { name, kind: ParamKind::Text, required, description }
}

const fn choice(name: &'static str, options: &'static [&'static str], required: bool, description: &'static str) -> Param {
    Param { name, kind: ParamKind::Choice(options), required, description }
}

/// An empty `shortcut` means none.
const fn cmd(id: &'static str, label: &'static str, menu: &'static str, shortcut: &'static str, params: &'static [Param]) -> Command {
    Command { id, label, menu, shortcut: if shortcut.is_empty() { None } else { Some(shortcut) }, params }
}

/// A list of argument names and the values they stand for, side by side so they cannot drift apart.
macro_rules! choices {
    ($names:ident, $values:ident: $t:ty = [$($n:literal => $v:expr),+ $(,)?]) => {
        const $names: &[&str] = &[$($n),+];
        const $values: &[$t] = &[$($v),+];
    };
}

choices!(DURATION_NAMES, DURATION_VALUES: Duration = [
    "whole" => Duration::Whole, "half" => Duration::Half, "quarter" => Duration::Quarter, "eighth" => Duration::Eighth,
    "sixteenth" => Duration::Sixteenth, "thirty_second" => Duration::ThirtySecond, "sixty_fourth" => Duration::SixtyFourth,
]);
choices!(BEND_NAMES, BEND_VALUES: BendPreset = [
    "none" => BendPreset::None, "quarter" => BendPreset::Quarter, "half" => BendPreset::Half, "full" => BendPreset::Full,
    "full_release" => BendPreset::FullRelease, "pre_bend" => BendPreset::PreBend, "one_and_half" => BendPreset::OneAndHalf,
]);
choices!(SLIDE_NAMES, SLIDE_VALUES: Option<SlideType> = [
    "none" => None, "shift" => Some(SlideType::Shift), "legato" => Some(SlideType::Legato), "out_down" => Some(SlideType::OutDown),
    "out_up" => Some(SlideType::OutUp), "in_below" => Some(SlideType::InBelow), "in_above" => Some(SlideType::InAbove),
]);
choices!(HARMONIC_NAMES, HARMONIC_VALUES: Option<HarmonicType> = [
    "none" => None, "natural" => Some(HarmonicType::Natural), "artificial" => Some(HarmonicType::Artificial),
    "tapped" => Some(HarmonicType::Tapped), "pinch" => Some(HarmonicType::Pinch), "semi" => Some(HarmonicType::Semi),
]);
choices!(LEFT_FINGER_NAMES, LEFT_FINGER_VALUES: Option<LeftHandFinger> = [
    "none" => None, "thumb" => Some(LeftHandFinger::Thumb), "index" => Some(LeftHandFinger::Index), "middle" => Some(LeftHandFinger::Middle),
    "ring" => Some(LeftHandFinger::Ring), "pinky" => Some(LeftHandFinger::Pinky),
]);
choices!(RIGHT_FINGER_NAMES, RIGHT_FINGER_VALUES: Option<RightHandFinger> = [
    "none" => None, "p" => Some(RightHandFinger::P), "i" => Some(RightHandFinger::I), "m" => Some(RightHandFinger::M),
    "a" => Some(RightHandFinger::A), "c" => Some(RightHandFinger::C),
]);
choices!(DIRECTION_NAMES, DIRECTION_VALUES: BarDirection = [
    "segno" => BarDirection::Segno, "coda" => BarDirection::Coda, "to_coda" => BarDirection::ToCoda, "dc" => BarDirection::Dc,
    "dc_al_fine" => BarDirection::DcAlFine, "dc_al_coda" => BarDirection::DcAlCoda, "ds" => BarDirection::Ds,
    "ds_al_coda" => BarDirection::DsAlCoda, "ds_al_fine" => BarDirection::DsAlFine, "fine" => BarDirection::Fine,
]);
choices!(BARLINE_NAMES, BARLINE_VALUES: BarlineStyle = [
    "normal" => BarlineStyle::Normal, "double" => BarlineStyle::Double, "final" => BarlineStyle::Final,
    "dashed" => BarlineStyle::Dashed, "invisible" => BarlineStyle::Invisible,
]);
choices!(TRIPLET_FEEL_NAMES, TRIPLET_FEEL_VALUES: TripletFeel = [
    "none" => TripletFeel::None, "eighth" => TripletFeel::Eighth, "sixteenth" => TripletFeel::Sixteenth,
]);
choices!(STROKE_NAMES, STROKE_VALUES: PickStroke = ["up" => PickStroke::Up, "down" => PickStroke::Down]);
choices!(BRUSH_NAMES, BRUSH_VALUES: BrushDirection = ["up" => BrushDirection::Up, "down" => BrushDirection::Down]);

// ----- shared parameters -----

const P_BAR: Param = int("bar", 1, BIG, false, "Bar number, 1 = first bar. Default: the cursor's bar");
const P_BAR_REQ: Param = int("bar", 1, BIG, true, "Bar number, 1 = first bar");
const P_FROM_BAR: Param = int("from_bar", 1, BIG, false, "First bar of the range. Default: the selected bars, else the cursor's bar");
const P_TO_BAR: Param = int("to_bar", 1, BIG, false, "Last bar of the range. Default: from_bar");
const P_SEMITONES: Param = int("semitones", -48, 48, true, "Semitones to move, negative is down");
const P_TRACK: Param = int("track", 1, BIG, false, "Track number, 1 = first track. Default: the cursor's track");
const P_POINTS: Param =
    text("points", false, "Curve points as position:value pairs, e.g. 0:0,50:100,100:100 (position 0-100, value in 1/100 tone). Empty clears");
const P_DURATION: Param = choice("duration", DURATION_NAMES, true, "Note value");

static COMMANDS: &[Command] = &[
    // navigate and select
    cmd("navigate.left", "Previous beat", "Navigate", "Left", &[]),
    cmd("navigate.right", "Next beat", "Navigate", "Right", &[]),
    cmd("navigate.up", "String up", "Navigate", "Up", &[]),
    cmd("navigate.down", "String down", "Navigate", "Down", &[]),
    cmd(
        "navigate.go_to",
        "Go to position",
        "Navigate",
        "",
        &[
            P_BAR_REQ,
            int("beat", 1, BIG, false, "Beat number in the bar. Default: 1"),
            int("string", 1, 64, false, "String, 1 = highest. Default: the cursor's string"),
        ],
    ),
    cmd("navigate.select_track", "Select track", "Navigate", "", &[int("track", 1, BIG, true, "Track number, 1 = first track")]),
    cmd("navigate.select_voice", "Select voice", "Navigate", "", &[int("voice", 1, 4, true, "Voice 1-4")]),
    cmd("navigate.previous_section", "Previous section", "Navigate", "Alt+Left", &[]),
    cmd("navigate.next_section", "Next section", "Navigate", "Alt+Right", &[]),
    cmd("select.extend_left", "Extend selection left", "Edit", "Shift+Left", &[]),
    cmd("select.extend_right", "Extend selection right", "Edit", "Shift+Right", &[]),
    cmd("select.extend_to", "Extend selection to beat", "Edit", "", &[P_BAR_REQ, int("beat", 1, BIG, true, "Beat number in the bar")]),
    cmd("select.clear", "Clear selection", "Edit", "Esc", &[]),
    // notes
    cmd("note.set_fret", "Set fret", "Note", "", &[int("fret", 0, 99, true, "Fret, 0 = open string")]),
    cmd("note.set_midi", "Enter pitch", "Note", "", &[int("midi", 0, 127, true, "MIDI note number")]),
    cmd("note.delete", "Delete note", "Note", "Backspace", &[]),
    cmd("note.shift_string_up", "Note to string above (same pitch)", "Note", "Alt+Up", &[]),
    cmd("note.shift_string_down", "Note to string below (same pitch)", "Note", "Alt+Down", &[]),
    cmd("note.cycle_accidental", "Forced accidental", "Note", "A", &[]),
    cmd("note.toggle_tie", "Tie", "Effects", "", &[]),
    cmd("note.toggle_dead", "Dead note", "Effects", "X", &[]),
    cmd("note.toggle_ghost", "Ghost note", "Effects", "", &[]),
    cmd("note.toggle_palm_mute", "Palm mute", "Effects", "", &[]),
    cmd("note.toggle_let_ring", "Let ring", "Effects", "", &[]),
    cmd("note.toggle_vibrato", "Vibrato", "Effects", "", &[]),
    cmd("note.toggle_hammer_on_pull_off", "Hammer-on / pull-off", "Effects", "", &[]),
    cmd("note.toggle_slide", "Slide", "Effects", "", &[]),
    cmd("note.toggle_bend", "Bend", "Effects", "", &[]),
    cmd("note.toggle_staccato", "Staccato", "Effects", "", &[]),
    cmd("note.toggle_accent", "Accent", "Effects", "", &[]),
    cmd("note.toggle_heavy_accent", "Heavy accent", "Effects", "", &[]),
    cmd("note.toggle_trill", "Trill", "Effects", "", &[]),
    cmd("note.toggle_tremolo_picking", "Tremolo picking", "Effects", "", &[]),
    cmd("note.set_bend_preset", "Bend shape", "Effects", "", &[choice("preset", BEND_NAMES, true, "Bend shape")]),
    cmd("note.set_bend_points", "Bend curve", "Effects", "", &[P_POINTS]),
    cmd("note.set_slide", "Slide type", "Effects", "", &[choice("slide", SLIDE_NAMES, true, "Slide type, none removes it")]),
    cmd("note.set_harmonic", "Harmonic", "Effects", "", &[choice("harmonic", HARMONIC_NAMES, true, "Harmonic type, none removes it")]),
    cmd(
        "note.set_grace",
        "Grace note",
        "Note",
        "",
        &[
            int("fret", 0, 99, true, "Fret of the grace note"),
            choice("duration", DURATION_NAMES, false, "Note value. Default: sixteenth"),
            flag("on_beat", false, "Played on the beat instead of before it. Default: false"),
            flag("slide", false, "Slide into the main note. Default: false"),
            flag("hammer_on", false, "Hammer-on into the main note. Default: false"),
        ],
    ),
    cmd("note.clear_grace", "Remove grace note", "Note", "", &[]),
    cmd("note.set_left_finger", "Left-hand finger", "Note", "", &[choice("finger", LEFT_FINGER_NAMES, true, "Finger, none removes it")]),
    cmd("note.set_right_finger", "Right-hand finger", "Note", "", &[choice("finger", RIGHT_FINGER_NAMES, true, "Finger, none removes it")]),
    // beats
    cmd("beat.set_duration", "Note value", "Note", "", &[P_DURATION]),
    cmd("beat.shorter", "Shorter note value", "Note", "+", &[]),
    cmd("beat.longer", "Longer note value", "Note", "-", &[]),
    cmd("beat.toggle_dot", "Dot", "Note", ".", &[]),
    cmd("beat.toggle_double_dot", "Double dot", "Note", ",", &[]),
    cmd("beat.toggle_triplet", "Triplet", "Note", "", &[]),
    cmd(
        "beat.set_tuplet",
        "Tuplet",
        "Note",
        "",
        &[int("enters", 2, 32, true, "Notes played"), int("times", 1, 32, true, "In the time of this many")],
    ),
    cmd("beat.clear_tuplet", "Remove tuplet", "Note", "", &[]),
    cmd("beat.toggle_rest", "Rest", "Note", "", &[]),
    cmd("beat.insert_after", "Insert beat after", "Beat", "", &[]),
    cmd("beat.delete", "Delete beat", "Beat", "", &[]),
    cmd("beat.set_chord", "Chord name", "Beat", "", &[text("name", false, "Chord name. Missing or blank clears it")]),
    cmd("beat.set_text", "Beat text", "Beat", "", &[text("text", false, "Text under the beat. Missing or blank clears it")]),
    cmd("beat.set_dynamic", "Dynamic", "Beat", "", &[int("dynamic", 1, 127, true, "MIDI velocity")]),
    cmd(
        "beat.set_automation",
        "Tempo / volume / pan change",
        "Bar",
        "",
        &[
            int("tempo", 1, 999, false, "Tempo in beats per minute"),
            int("volume", 0, 127, false, "Volume"),
            int("balance", 0, 127, false, "Pan, 64 = centre"),
        ],
    ),
    cmd("beat.clear_automation", "Remove tempo / volume / pan change", "Bar", "", &[]),
    cmd(
        "beat.set_tremolo_bar",
        "Tremolo bar curve",
        "Effects",
        "",
        &[text("points", false, "Curve points as position:value pairs, value -600..300 in 1/100 tone. Empty clears")],
    ),
    cmd("beat.toggle_pick_stroke", "Pick stroke", "Effects", "", &[choice("stroke", STROKE_NAMES, true, "Stroke direction")]),
    cmd("beat.toggle_brush", "Brush stroke", "Effects", "", &[choice("direction", BRUSH_NAMES, true, "Brush direction")]),
    cmd("beat.toggle_arpeggio", "Arpeggio", "Effects", "", &[]),
    cmd("beat.toggle_tapping", "Tapping", "Effects", "", &[]),
    cmd("beat.toggle_slap", "Slap", "Effects", "", &[]),
    cmd("beat.toggle_pop", "Pop", "Effects", "", &[]),
    cmd("beat.toggle_fade_in", "Fade in", "Effects", "", &[]),
    // song and tracks
    cmd(
        "song.update",
        "Song properties",
        "Edit",
        "",
        &[
            text("title", false, "Title"),
            text("subtitle", false, "Subtitle"),
            text("artist", false, "Artist"),
            text("album", false, "Album"),
            int("tempo", 1, 999, false, "Tempo in beats per minute"),
        ],
    ),
    cmd("song.transpose", "Transpose song", "Tools", "", &[P_SEMITONES]),
    cmd(
        "track.add",
        "New track",
        "Track",
        "",
        &[
            text("name", false, "Name. Default: Track N"),
            flag("percussion", false, "A drum track. Default: false"),
            text("strings", false, "MIDI pitches, highest string first, e.g. 64,59,55,50,45,40. Default: standard guitar"),
            int("program", 0, 127, false, "General MIDI instrument. Default: 0"),
        ],
    ),
    cmd("track.duplicate", "Duplicate track", "Track", "", &[]),
    cmd("track.delete", "Delete track", "Track", "", &[]),
    cmd("track.move_up", "Move track up", "Track", "", &[]),
    cmd("track.move_down", "Move track down", "Track", "", &[]),
    cmd(
        "track.update",
        "Track properties",
        "Track",
        "",
        &[
            text("name", false, "Name"),
            text("strings", false, "MIDI pitches, highest string first, e.g. 64,59,55,50,45,40"),
            int("capo", 0, 40, false, "Capo fret"),
            int("fret_count", 1, 40, false, "Frets on the neck"),
            flag("percussion", false, "A drum track"),
            int("color", 0, 0xFF_FFFF, false, "Colour as 0xRRGGBB"),
            int("program", 0, 127, false, "General MIDI instrument"),
        ],
    ),
    cmd(
        "track.set_fx",
        "Track effects",
        "Track",
        "",
        &[
            num("low_db", -12.0, 12.0, false, "Low EQ in dB"),
            num("mid_db", -12.0, 12.0, false, "Mid EQ in dB"),
            num("high_db", -12.0, 12.0, false, "High EQ in dB"),
            num("drive", 0.0, 1.0, false, "Overdrive amount"),
            num("reverb", 0.0, 1.0, false, "Reverb mix"),
        ],
    ),
    cmd("track.set_grand_staff", "Grand staff", "Track", "", &[flag("on", true, "Treble and bass staves")]),
    cmd(
        "track.set_lyrics",
        "Lyrics",
        "Track",
        "",
        &[text("lines", true, "One bar:text per line (bar is 1-based); each extra space skips a note. Empty clears all lyrics")],
    ),
    cmd("track.transpose", "Transpose track", "Tools", "", &[P_SEMITONES, P_TRACK]),
    cmd("track.optimize_fingering", "Optimize fingering", "Track", "", &[flag("selection_only", false, "Only the selected bars. Default: false")]),
    // bars
    cmd("bar.append", "Add bar at end", "Bar", "", &[]),
    cmd("bar.insert", "Insert bar", "Bar", "", &[P_BAR]),
    cmd("bar.delete", "Delete bar", "Bar", "", &[P_BAR]),
    cmd(
        "bar.update",
        "Bar properties",
        "Bar",
        "",
        &[
            P_BAR,
            int("time_numerator", 1, 64, false, "Time signature top number"),
            int("time_denominator", 1, 64, false, "Time signature bottom number (a power of two)"),
            int("key", -7, 7, false, "Key signature, negative flats, positive sharps"),
            flag("repeat_start", false, "Repeat opens here"),
            int("repeat_count", 0, 99, false, "Repeat closes here this many times, 0 = none"),
            int("alternate_endings", 0, 255, false, "Alternate endings bit mask"),
            text("marker", false, "Section marker title. Blank removes it"),
            flag("clear_marker", false, "Remove the section marker"),
            choice("triplet_feel", TRIPLET_FEEL_NAMES, false, "Triplet feel"),
            flag("free_time", false, "Free time"),
            flag("anacrusis", false, "Pickup bar (first bar only)"),
            choice("barline", BARLINE_NAMES, false, "Barline at the end of the bar"),
        ],
    ),
    cmd("bar.toggle_free_time", "Free time", "Bar", "", &[]),
    cmd("bar.toggle_anacrusis", "Pickup bar", "Bar", "", &[]),
    cmd("bar.set_barline", "Barline", "Bar", "", &[choice("style", BARLINE_NAMES, true, "Barline style")]),
    cmd(
        "bar.set_width",
        "Bar width",
        "Bar",
        "",
        &[
            num("scale", MasterBar::MIN_WIDTH_SCALE as f64, MasterBar::MAX_WIDTH_SCALE as f64, true, "Width relative to the default, 1 = default"),
            P_FROM_BAR,
            P_TO_BAR,
        ],
    ),
    cmd("bar.reset_width", "Default bar width", "Bar", "", &[P_FROM_BAR, P_TO_BAR]),
    cmd("bar.toggle_direction", "Direction", "Bar", "", &[choice("direction", DIRECTION_NAMES, true, "Jump or coda sign")]),
    cmd("bar.complete_rests", "Complete / reduce rests", "Tools", "", &[flag("all_tracks", false, "Every track. Default: the current one")]),
    cmd("bar.arrange", "Rearrange bars", "Tools", "", &[]),
    cmd("bar.copy", "Copy bar", "Edit", "Ctrl+Shift+C", &[]),
    cmd("bar.paste", "Paste bar", "Edit", "Ctrl+Shift+V", &[P_BAR]),
    // edit
    cmd("edit.undo", "Undo", "Edit", "Ctrl+Z", &[]),
    cmd("edit.redo", "Redo", "Edit", "Ctrl+Y", &[]),
    cmd("edit.copy", "Copy", "Edit", "Ctrl+C", &[]),
    cmd("edit.cut", "Cut", "Edit", "Ctrl+X", &[]),
    cmd("edit.paste", "Paste", "Edit", "Ctrl+V", &[]),
    cmd("edit.delete_selection", "Delete selection", "Edit", "Delete", &[]),
    cmd("edit.transpose_selection", "Transpose selection", "Edit", "", &[P_SEMITONES]),
];

pub fn commands() -> &'static [Command] {
    COMMANDS
}

pub fn command(id: &str) -> Option<&'static Command> {
    COMMANDS.iter().find(|c| c.id == id)
}

// ----- enabled -----

fn cursor_beat(doc: &Document) -> Option<&guitarcraft_model::Beat> {
    let c = doc.editor().cursor();
    doc.score().tracks.get(c.track_index)?.bars.get(c.bar_index)?.voices.get(c.voice_index)?.beats.get(c.beat_index)
}

fn has_note_under_cursor(doc: &Document) -> bool {
    let string = doc.editor().cursor().string;
    cursor_beat(doc).is_some_and(|b| b.notes.iter().any(|n| n.string == string))
}

/// Whether the note under the cursor can move `delta` strings, as `shift_note_to_adjacent_string` needs a string there and a free one.
fn can_shift_string(doc: &Document, delta: i32) -> bool {
    let c = doc.editor().cursor();
    let target = c.string + delta;
    let strings = doc.score().tracks.get(c.track_index).map_or(0, |t| i32::try_from(t.strings.len()).unwrap_or(0));
    has_note_under_cursor(doc) && (1..=strings).contains(&target) && cursor_beat(doc).is_some_and(|b| !b.notes.iter().any(|n| n.string == target))
}

fn section_bar_exists(doc: &Document, ahead: bool) -> bool {
    let bar = i32::try_from(doc.editor().cursor().bar_index).unwrap_or(i32::MAX);
    doc.editor().list_sections().iter().any(|(i, _)| if ahead { *i > bar } else { *i < bar })
}

fn can_transpose_track(doc: &Document) -> bool {
    doc.score().tracks.get(doc.editor().cursor().track_index).is_some_and(|t| !t.is_percussion && !t.strings.is_empty())
}

/// Whether running the command would do something: false for unknown ids and for actions the editor would ignore, such as undo with
/// nothing to undo or a note effect with no note under the cursor.
pub fn is_enabled(doc: &Document, id: &str) -> bool {
    if command(id).is_none() {
        return false;
    }
    let editor = doc.editor();
    let (tracks, track) = (doc.score().tracks.len(), editor.cursor().track_index);
    match id {
        "edit.undo" => editor.can_undo(),
        "edit.redo" => editor.can_redo(),
        "edit.paste" => !doc.clipboard.is_empty(),
        "bar.paste" => doc.bar_clipboard.is_some(),
        "edit.cut" | "edit.delete_selection" | "edit.transpose_selection" => editor.selection().is_some(),
        "track.delete" => tracks > 1,
        "track.move_up" => track > 0 && track < tracks,
        "track.move_down" => track + 1 < tracks,
        "bar.delete" => doc.score().master_bars.len() > 1,
        "navigate.previous_section" => section_bar_exists(doc, false),
        "navigate.next_section" => section_bar_exists(doc, true),
        "note.shift_string_up" => can_shift_string(doc, -1),
        "note.shift_string_down" => can_shift_string(doc, 1),
        "track.transpose" => can_transpose_track(doc),
        "song.transpose" => doc.score().tracks.iter().any(|t| !t.is_percussion && !t.strings.is_empty()),
        _ if id.starts_with("note.") && !matches!(id, "note.set_fret" | "note.set_midi") => has_note_under_cursor(doc),
        _ => true,
    }
}

// ----- arguments -----

/// Checked arguments: every name is known and every value has the kind and range its parameter asks for.
struct Args(Map<String, Value>);

impl Args {
    fn opt_int(&self, name: &str) -> Option<i64> {
        self.0.get(name)?.as_i64()
    }

    fn opt_i32(&self, name: &str) -> Option<i32> {
        self.opt_int(name).map(|v| i32::try_from(v).unwrap_or(i32::MAX))
    }

    fn i32(&self, name: &str) -> i32 {
        self.opt_i32(name).unwrap_or(0)
    }

    /// A 1-based number as a 0-based index.
    fn opt_index(&self, name: &str) -> Option<usize> {
        self.opt_int(name).map(|v| usize::try_from(v.saturating_sub(1)).unwrap_or(0))
    }

    fn index(&self, name: &str) -> usize {
        self.opt_index(name).unwrap_or(0)
    }

    fn opt_num(&self, name: &str) -> Option<f32> {
        self.0.get(name)?.as_f64().map(|v| v as f32)
    }

    fn num(&self, name: &str) -> f32 {
        self.opt_num(name).unwrap_or(0.0)
    }

    fn opt_flag(&self, name: &str) -> Option<bool> {
        self.0.get(name)?.as_bool()
    }

    fn flag(&self, name: &str) -> bool {
        self.opt_flag(name).unwrap_or(false)
    }

    fn opt_text(&self, name: &str) -> Option<&str> {
        self.0.get(name)?.as_str()
    }

    fn text(&self, name: &str) -> &str {
        self.opt_text(name).unwrap_or("")
    }

    fn pick<T: Copy>(&self, name: &str, names: &[&str], values: &[T]) -> Option<T> {
        let chosen = self.opt_text(name)?;
        values.get(names.iter().position(|n| *n == chosen)?).copied()
    }

    fn req_pick<T: Copy>(&self, name: &str, names: &[&str], values: &[T]) -> Result<T, String> {
        self.pick(name, names, values).ok_or_else(|| format!("Missing or invalid '{name}'"))
    }

    /// `from_bar..=to_bar` as 0-based indices; `None` when neither is given.
    fn bar_range(&self) -> Result<Option<RangeInclusive<usize>>, String> {
        let Some(from) = self.opt_index("from_bar").or_else(|| self.opt_index("to_bar")) else { return Ok(None) };
        let to = self.opt_index("to_bar").unwrap_or(from);
        if to < from {
            return Err("to_bar is before from_bar".into());
        }
        Ok(Some(from..=to))
    }
}

fn check_value(param: &Param, value: &Value) -> Result<(), String> {
    let name = param.name;
    let bad = |what: &str| Err(format!("'{name}' must be {what}"));
    match param.kind {
        ParamKind::Integer { min, max } => match value.as_i64() {
            Some(v) if (min..=max).contains(&v) => Ok(()),
            Some(_) => bad(&format!("between {min} and {max}")),
            None => bad("an integer"),
        },
        ParamKind::Number { min, max } => match value.as_f64() {
            Some(v) if (min..=max).contains(&v) => Ok(()),
            Some(_) => bad(&format!("between {min} and {max}")),
            None => bad("a number"),
        },
        ParamKind::Boolean => {
            if value.is_boolean() {
                Ok(())
            } else {
                bad("true or false")
            }
        }
        ParamKind::Text => {
            if value.is_string() {
                Ok(())
            } else {
                bad("text")
            }
        }
        ParamKind::Choice(options) => match value.as_str() {
            Some(v) if options.contains(&v) => Ok(()),
            _ => bad(&format!("one of {}", options.join(", "))),
        },
    }
}

fn check_args(command: &Command, args: &Value) -> Result<Args, String> {
    let map = match args {
        Value::Object(map) => map.clone(),
        Value::Null => Map::new(),
        _ => return Err("Arguments must be a JSON object".into()),
    };
    if let Some(unknown) = map.keys().find(|k| !command.params.iter().any(|p| p.name == k.as_str())) {
        return Err(format!("Unknown argument '{unknown}' for {}", command.id));
    }
    for param in command.params {
        match map.get(param.name) {
            Some(value) => check_value(param, value)?,
            None if param.required => return Err(format!("Missing argument '{}' for {}", param.name, command.id)),
            None => {}
        }
    }
    Ok(Args(map))
}

// ----- text syntaxes -----

fn parse_points(text: &str, min_value: i32, max_value: i32) -> Result<Vec<BendPoint>, String> {
    if text.trim().is_empty() {
        return Ok(Vec::new());
    }
    let pairs: Vec<&str> = text.split(',').collect();
    if pairs.len() > 64 {
        return Err("At most 64 points".into());
    }
    pairs
        .into_iter()
        .map(|pair| {
            let number = |s: &str| s.trim().parse::<i32>().map_err(|_| format!("Bad point '{}': use position:value", pair.trim()));
            let (position, value) = pair.split_once(':').ok_or_else(|| format!("Bad point '{}': use position:value", pair.trim()))?;
            let (position, value) = (number(position)?, number(value)?);
            if !(0..=100).contains(&position) || !(min_value..=max_value).contains(&value) {
                return Err(format!("Point '{}' is out of range (position 0-100, value {min_value}..{max_value})", pair.trim()));
            }
            Ok(BendPoint { position, value, vibrato: false })
        })
        .collect()
}

fn parse_strings(text: &str) -> Result<Vec<i32>, String> {
    let strings: Vec<i32> = text
        .split(',')
        .map(|s| s.trim().parse::<i32>().ok().filter(|v| (0..=127).contains(v)).ok_or_else(|| format!("Bad string pitch '{}': use 0-127", s.trim())))
        .collect::<Result<_, _>>()?;
    if strings.len() > 10 {
        return Err("At most 10 strings".into());
    }
    Ok(strings)
}

fn parse_lyrics(text: &str) -> Result<Vec<LyricLine>, String> {
    text.lines()
        .filter(|l| !l.trim().is_empty())
        .map(|line| {
            let (bar, lyric) = line.split_once(':').ok_or_else(|| format!("Bad lyrics line '{line}': use bar:text"))?;
            let bar = bar.trim().parse::<i32>().ok().filter(|b| *b >= 1).ok_or_else(|| format!("Bad bar number in '{line}'"))?;
            Ok(LyricLine { start_bar: bar - 1, text: lyric.strip_prefix(' ').unwrap_or(lyric).trim_end().to_owned() })
        })
        .collect()
}

fn done(ok: bool, message: &str) -> Result<(), String> {
    if ok { Ok(()) } else { Err(message.to_owned()) }
}

// ----- running -----

/// Checks `args` (a JSON object; missing optional params are allowed, unknown names, wrong kinds and out-of-range values are refused)
/// and runs the command. Nothing changes when this returns `Err` for a bad argument.
pub fn run(doc: &mut Document, id: &str, args: &Value) -> Result<(), String> {
    let command = command(id).ok_or_else(|| format!("Unknown command '{id}'"))?;
    let args = check_args(command, args)?;
    let groups: [Group; 6] = [navigate, notes, beats, tracks, bars, edits];
    for group in groups {
        if group(doc, id, &args)? {
            return Ok(());
        }
    }
    Err(format!("Command '{id}' is not implemented"))
}

type Group = fn(&mut Document, &str, &Args) -> Result<bool, String>;

fn navigate(doc: &mut Document, id: &str, a: &Args) -> Result<bool, String> {
    let ed = doc.editor_mut();
    match id {
        "navigate.left" => ed.move_left(),
        "navigate.right" => ed.move_right(),
        "navigate.up" => ed.move_up(),
        "navigate.down" => ed.move_down(),
        "navigate.go_to" => {
            let string = a.opt_i32("string").unwrap_or(ed.cursor().string);
            ed.set_cursor(a.index("bar"), a.opt_index("beat").unwrap_or(0), string);
        }
        "navigate.select_track" => ed.select_track(a.index("track")),
        "navigate.select_voice" => ed.select_voice(a.index("voice")),
        "navigate.previous_section" => done(ed.jump_to_prev_section(), "No section before this bar")?,
        "navigate.next_section" => done(ed.jump_to_next_section(), "No section after this bar")?,
        "select.extend_left" => ed.extend_selection_left(),
        "select.extend_right" => ed.extend_selection_right(),
        "select.extend_to" => ed.extend_selection_to(a.index("bar"), a.index("beat")),
        "select.clear" => ed.clear_selection(),
        _ => return Ok(false),
    }
    Ok(true)
}

fn notes(doc: &mut Document, id: &str, a: &Args) -> Result<bool, String> {
    let ed = doc.editor_mut();
    match id {
        "note.set_fret" => ed.set_fret(a.i32("fret")),
        "note.set_midi" => ed.set_midi_note_on_cursor(a.i32("midi")),
        "note.delete" => ed.delete_note(),
        "note.shift_string_up" => done(ed.shift_note_to_adjacent_string(-1), "The note cannot move to the string above")?,
        "note.shift_string_down" => done(ed.shift_note_to_adjacent_string(1), "The note cannot move to the string below")?,
        "note.cycle_accidental" => ed.cycle_forced_accidental(),
        "note.set_bend_preset" => ed.set_note_bend_preset(a.req_pick("preset", BEND_NAMES, BEND_VALUES)?),
        "note.set_bend_points" => ed.set_note_bend_points(&parse_points(a.text("points"), 0, 300)?),
        "note.set_slide" => ed.set_note_slide(a.req_pick("slide", SLIDE_NAMES, SLIDE_VALUES)?),
        "note.set_harmonic" => ed.set_note_harmonic(a.req_pick("harmonic", HARMONIC_NAMES, HARMONIC_VALUES)?),
        "note.set_left_finger" => ed.set_note_left_finger(a.req_pick("finger", LEFT_FINGER_NAMES, LEFT_FINGER_VALUES)?),
        "note.set_right_finger" => ed.set_note_right_finger(a.req_pick("finger", RIGHT_FINGER_NAMES, RIGHT_FINGER_VALUES)?),
        "note.set_grace" => ed.set_note_grace(Some(GraceNote {
            fret: a.i32("fret"),
            duration: a.pick("duration", DURATION_NAMES, DURATION_VALUES).unwrap_or(Duration::Sixteenth),
            on_beat: a.flag("on_beat"),
            is_slide: a.flag("slide"),
            is_hopo: a.flag("hammer_on"),
        })),
        "note.clear_grace" => ed.set_note_grace(None),
        _ => return note_toggles(ed, id),
    }
    Ok(true)
}

fn note_toggles(ed: &mut ScoreEditor, id: &str) -> Result<bool, String> {
    match id {
        "note.toggle_tie" => ed.toggle_tie(),
        "note.toggle_dead" => ed.toggle_dead(),
        "note.toggle_ghost" => ed.toggle_ghost(),
        "note.toggle_palm_mute" => ed.toggle_palm_mute(),
        "note.toggle_let_ring" => ed.toggle_let_ring(),
        "note.toggle_vibrato" => ed.toggle_vibrato(),
        "note.toggle_hammer_on_pull_off" => ed.toggle_hammer_on_pull_off(),
        "note.toggle_slide" => ed.toggle_slide(),
        "note.toggle_bend" => ed.toggle_bend(),
        "note.toggle_staccato" => ed.toggle_staccato(),
        "note.toggle_accent" => ed.toggle_accent(),
        "note.toggle_heavy_accent" => ed.toggle_heavy_accent(),
        "note.toggle_trill" => ed.toggle_note_trill(),
        "note.toggle_tremolo_picking" => ed.toggle_note_tremolo_picking(),
        _ => return Ok(false),
    }
    Ok(true)
}

/// Moves the cursor beat's note value `delta` steps along whole..64th (default quarter when there is no beat).
fn step_duration(ed: &mut ScoreEditor, delta: isize) {
    let c = ed.cursor();
    let current = ed
        .score()
        .tracks
        .get(c.track_index)
        .and_then(|t| t.bars.get(c.bar_index))
        .and_then(|b| b.voices.get(c.voice_index))
        .and_then(|v| v.beats.get(c.beat_index))
        .and_then(|b| Duration::ALL.iter().position(|d| *d == b.duration))
        .unwrap_or(2);
    let next = current.saturating_add_signed(delta).min(Duration::ALL.len() - 1);
    ed.set_duration(Duration::ALL[next]);
}

fn beats(doc: &mut Document, id: &str, a: &Args) -> Result<bool, String> {
    let ed = doc.editor_mut();
    match id {
        "beat.set_duration" => ed.set_duration(a.req_pick("duration", DURATION_NAMES, DURATION_VALUES)?),
        "beat.shorter" => step_duration(ed, 1),
        "beat.longer" => step_duration(ed, -1),
        "beat.toggle_dot" => ed.toggle_dot(),
        "beat.toggle_double_dot" => ed.toggle_double_dot(),
        "beat.toggle_triplet" => ed.toggle_triplet(),
        "beat.set_tuplet" => ed.set_tuplet(Some(Tuplet { enters: a.i32("enters"), times: a.i32("times") })),
        "beat.clear_tuplet" => ed.set_tuplet(None),
        "beat.toggle_rest" => ed.toggle_rest(),
        "beat.insert_after" => ed.insert_beat_after(),
        "beat.delete" => ed.delete_beat(),
        "beat.set_chord" => ed.set_chord_name(a.opt_text("name")),
        "beat.set_text" => ed.set_beat_text(a.opt_text("text")),
        "beat.set_dynamic" => ed.set_beat_dynamic(a.i32("dynamic")),
        "beat.set_automation" => {
            let automation =
                guitarcraft_model::BeatAutomation { tempo_bpm: a.opt_i32("tempo"), volume: a.opt_i32("volume"), balance: a.opt_i32("balance") };
            if automation == guitarcraft_model::BeatAutomation::default() {
                return Err("Give at least one of tempo, volume or balance (beat.clear_automation removes the change)".into());
            }
            ed.set_beat_automation(Some(automation));
        }
        "beat.clear_automation" => ed.set_beat_automation(None),
        "beat.set_tremolo_bar" => ed.set_beat_tremolo_bar(&parse_points(a.text("points"), -600, 300)?),
        _ => return beat_effects(ed, id, a),
    }
    Ok(true)
}

fn beat_effects(ed: &mut ScoreEditor, id: &str, a: &Args) -> Result<bool, String> {
    match id {
        "beat.toggle_pick_stroke" => ed.toggle_beat_pick_stroke(a.req_pick("stroke", STROKE_NAMES, STROKE_VALUES)?),
        "beat.toggle_brush" => ed.toggle_beat_brush(a.req_pick("direction", BRUSH_NAMES, BRUSH_VALUES)?),
        "beat.toggle_arpeggio" => ed.toggle_beat_arpeggio(),
        "beat.toggle_tapping" => ed.toggle_beat_tapping(),
        "beat.toggle_slap" => ed.toggle_beat_slap(),
        "beat.toggle_pop" => ed.toggle_beat_pop(),
        "beat.toggle_fade_in" => ed.toggle_beat_fade_in(),
        _ => return Ok(false),
    }
    Ok(true)
}

fn tracks(doc: &mut Document, id: &str, a: &Args) -> Result<bool, String> {
    match id {
        "song.update" => {
            doc.editor_mut().update_song_metadata(
                a.opt_text("title"),
                a.opt_text("subtitle"),
                a.opt_text("artist"),
                a.opt_text("album"),
                a.opt_i32("tempo"),
            );
        }
        "song.transpose" => doc.editor_mut().transpose_score(a.i32("semitones")),
        "track.add" => {
            let strings = a.opt_text("strings").map(parse_strings).transpose()?.unwrap_or_default();
            doc.editor_mut().add_track(a.text("name"), a.flag("percussion"), &strings, a.opt_i32("program").unwrap_or(0));
        }
        "track.duplicate" => doc.editor_mut().duplicate_current_track(),
        "track.delete" => done(doc.editor_mut().delete_current_track(), "A score needs at least one track")?,
        "track.move_up" => done(doc.editor_mut().move_current_track(-1), "The track is already first")?,
        "track.move_down" => done(doc.editor_mut().move_current_track(1), "The track is already last")?,
        "track.update" => {
            let update = TrackUpdate {
                name: a.opt_text("name").map(str::to_owned),
                strings: a.opt_text("strings").map(parse_strings).transpose()?,
                capo: a.opt_i32("capo"),
                fret_count: a.opt_i32("fret_count"),
                is_percussion: a.opt_flag("percussion"),
                color_rgb: a.opt_i32("color"),
                midi_program: a.opt_i32("program"),
            };
            doc.editor_mut().update_current_track(update);
        }
        _ => return track_details(doc, id, a),
    }
    Ok(true)
}

fn track_details(doc: &mut Document, id: &str, a: &Args) -> Result<bool, String> {
    match id {
        "track.set_fx" => {
            let current = doc.score().tracks.get(doc.editor().cursor().track_index).map(|t| t.fx).unwrap_or_default();
            let fx = TrackFx {
                low_db: a.opt_num("low_db").unwrap_or(current.low_db),
                mid_db: a.opt_num("mid_db").unwrap_or(current.mid_db),
                high_db: a.opt_num("high_db").unwrap_or(current.high_db),
                drive: a.opt_num("drive").unwrap_or(current.drive),
                reverb: a.opt_num("reverb").unwrap_or(current.reverb),
            };
            doc.editor_mut().set_current_track_fx(fx);
        }
        "track.set_grand_staff" => doc.editor_mut().set_current_track_grand_staff(a.flag("on")),
        "track.set_lyrics" => doc.editor_mut().set_current_track_lyrics(&parse_lyrics(a.text("lines"))?),
        "track.transpose" => doc.editor_mut().transpose_track(a.i32("semitones"), a.opt_index("track")),
        "track.optimize_fingering" => doc.editor_mut().optimize_fingering(a.flag("selection_only")),
        _ => return Ok(false),
    }
    Ok(true)
}

/// The master-bar changes of `bar.update`; a time signature given in part takes the rest from the bar's current one.
fn master_bar_update(doc: &Document, a: &Args) -> Result<MasterBarUpdate, String> {
    let time_signature = if a.opt_int("time_numerator").is_some() || a.opt_int("time_denominator").is_some() {
        let masters = &doc.score().master_bars;
        let bar = a.opt_index("bar").unwrap_or(doc.editor().cursor().bar_index).min(masters.len().saturating_sub(1));
        let current = masters.get(bar).map_or(TimeSignature { numerator: 4, denominator: 4 }, |m| m.time_signature);
        let signature = TimeSignature {
            numerator: a.opt_i32("time_numerator").unwrap_or(current.numerator),
            denominator: a.opt_i32("time_denominator").unwrap_or(current.denominator),
        };
        if !(signature.denominator as u32).is_power_of_two() {
            return Err("'time_denominator' must be a power of two".into());
        }
        Some(signature)
    } else {
        None
    };
    Ok(MasterBarUpdate {
        time_signature,
        key_signature: a.opt_i32("key"),
        is_repeat_start: a.opt_flag("repeat_start"),
        repeat_count: a.opt_i32("repeat_count"),
        alternate_ending_mask: a.opt_i32("alternate_endings"),
        marker_title: a.opt_text("marker").map(str::to_owned),
        clear_marker: a.flag("clear_marker"),
        triplet_feel: a.pick("triplet_feel", TRIPLET_FEEL_NAMES, TRIPLET_FEEL_VALUES),
        is_free_time: a.opt_flag("free_time"),
        is_anacrusis: a.opt_flag("anacrusis"),
        barline: a.pick("barline", BARLINE_NAMES, BARLINE_VALUES),
    })
}

fn bars(doc: &mut Document, id: &str, a: &Args) -> Result<bool, String> {
    match id {
        "bar.append" => doc.editor_mut().append_bar(),
        "bar.insert" => doc.editor_mut().insert_bar_at(a.opt_index("bar")),
        "bar.delete" => done(doc.editor_mut().delete_bar_at(a.opt_index("bar")), "A score needs at least one bar")?,
        "bar.update" => {
            let update = master_bar_update(doc, a)?;
            doc.editor_mut().update_master_bar(a.opt_index("bar"), update);
        }
        "bar.toggle_free_time" => doc.editor_mut().toggle_free_time(),
        "bar.toggle_anacrusis" => doc.editor_mut().toggle_anacrusis(),
        "bar.set_barline" => doc.editor_mut().set_barline(a.req_pick("style", BARLINE_NAMES, BARLINE_VALUES)?),
        "bar.set_width" => doc.editor_mut().set_bar_width_scale(a.num("scale"), a.bar_range()?),
        "bar.reset_width" => doc.editor_mut().reset_bar_width_scale(a.bar_range()?),
        "bar.toggle_direction" => doc.editor_mut().toggle_master_bar_direction(a.req_pick("direction", DIRECTION_NAMES, DIRECTION_VALUES)?),
        "bar.complete_rests" => doc.editor_mut().complete_or_reduce_bars_with_rests(a.flag("all_tracks")),
        "bar.arrange" => doc.editor_mut().arrange_current_track_bars(),
        "bar.copy" => doc.bar_clipboard = Some(doc.editor().copy_current_bar().ok_or("There is no bar to copy")?),
        "bar.paste" => {
            let bar = doc.bar_clipboard.clone().ok_or("Copy a bar first")?;
            doc.editor_mut().paste_bar(&bar, a.opt_index("bar"));
        }
        _ => return Ok(false),
    }
    Ok(true)
}

fn edits(doc: &mut Document, id: &str, a: &Args) -> Result<bool, String> {
    match id {
        "edit.undo" => done(doc.editor_mut().undo(), "Nothing to undo")?,
        "edit.redo" => done(doc.editor_mut().redo(), "Nothing to redo")?,
        "edit.copy" => doc.clipboard = doc.editor().copy_selection(),
        "edit.cut" => doc.clipboard = doc.editor_mut().cut_selection(),
        "edit.paste" => {
            done(!doc.clipboard.is_empty(), "Copy something first")?;
            let beats = doc.clipboard.clone();
            doc.editor_mut().paste_selection(&beats);
        }
        "edit.delete_selection" => doc.editor_mut().delete_selection(),
        "edit.transpose_selection" => doc.editor_mut().transpose_selection(a.i32("semitones")),
        _ => return Ok(false),
    }
    Ok(true)
}
