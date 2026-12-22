//! Sizes of what is drawn beside and under the notes, as far as the layout makes room for it. The pages draw with the same
//! numbers.

use guitarcraft_model::{Duration, Note};

use crate::layout::{BeatLayout, NoteLayout};
use crate::percussion::percussion_piece;
use crate::text::{estimate_text_width, take_utf16};

/// Lyrics lines shown under the tablature, their font size and the most of one syllable that is drawn, in UTF-16 units.
pub const LYRIC_LINES: usize = 2;
pub const LYRIC_FONT: f32 = 8.0;
pub const LYRIC_MAX_CHARS: usize = 64;
/// Beats make room for syllables at the size of the screen of the Kotlin app, which draws them largest, and a gap that also
/// takes up what the estimate falls short of the real font.
const LYRIC_ROOM_FONT: f32 = 10.0;
const LYRIC_GAP: f32 = 4.5;
/// Size of fret numbers.
pub const TAB_FONT: f32 = 11.0;
/// Half the width of a head, as tilted, and of a whole note's.
pub const HEAD_HALF: f32 = 4.1;
pub const WHOLE_HEAD_HALF: f32 = 5.4;
/// Accidentals nearer than this many steps stand in columns, so far apart.
const ACCIDENTAL_STEPS: i32 = 4;
pub const ACCIDENTAL_COLUMN: f32 = 7.4;
/// Room between the first notes of a bar and what is before them.
const LEAD_CLEAR: f32 = 2.0;

/// The width a beat needs under it for `syllable`; a longer one than `most` is cut when drawn.
pub fn lyric_width(syllable: &str, most: f32) -> f32 {
    (estimate_text_width(take_utf16(syllable, LYRIC_MAX_CHARS), LYRIC_ROOM_FONT, false) + LYRIC_GAP).min(most)
}

/// What the tablature shows for `note`.
pub fn tab_label(note: &Note) -> String {
    if note.is_dead {
        "x".to_owned()
    } else if note.is_ghost {
        format!("({})", note.fret)
    } else if note.effects.harmonic.is_some() {
        format!("<{}>", note.fret)
    } else {
        note.fret.to_string()
    }
}

/// Staff position of a note; a drum sits where the kit map puts it.
pub fn step_of(nl: &NoteLayout<'_>) -> i32 {
    if nl.is_percussion { percussion_piece(nl.midi_pitch).staff_step } else { nl.stave_pitch.staff_step }
}

pub fn sorted_notes<'b, 'a>(bl: &'b BeatLayout<'a>) -> Vec<&'b NoteLayout<'a>> {
    let mut notes: Vec<_> = bl.notes.iter().collect();
    notes.sort_by_key(|n| step_of(n));
    notes
}

pub fn drawn_step(nl: &NoteLayout<'_>) -> i32 {
    step_of(nl).clamp(-22, 22)
}

/// The columns, from the heads to the left, of the accidentals of `bl`, which starts together with `others`, from its lowest
/// note up: for each the first one with room beside the accidentals placed before it.
pub fn accidental_columns(others: &[&BeatLayout<'_>], bl: &BeatLayout<'_>) -> Vec<usize> {
    let mut taken: Vec<Vec<i32>> = Vec::new();
    let mut place = |nl: &NoteLayout<'_>| {
        if nl.stave_pitch.accidental == 0 {
            return 0;
        }
        let step = drawn_step(nl);
        let free = taken.iter().position(|column| !column.iter().any(|s| (1..ACCIDENTAL_STEPS).contains(&(s - step).abs())));
        let column = free.unwrap_or(taken.len());
        if free.is_none() {
            taken.push(Vec::new());
        }
        taken[column].push(step);
        column
    };
    for nl in others.iter().flat_map(|b| sorted_notes(b)) {
        place(nl);
    }
    sorted_notes(bl).into_iter().map(place).collect()
}

/// How much farther right the content of a bar starts so that what stands left of its first notes keeps clear of the `free`
/// room before their middle: accidentals in more than one column, grace notes and left-hand fingers. `beats` are those that
/// start the bar, from the lowest voice.
#[allow(clippy::cast_precision_loss)]
pub fn lead_room(beats: &[BeatLayout<'_>], free: f32) -> f32 {
    let mut reach = 0.0f32;
    for bass in [false, true] {
        let mut staff = beats.to_vec();
        staff.iter_mut().for_each(|bl| bl.notes.retain(|n| n.on_bass_staff == bass));
        for (i, bl) in staff.iter().enumerate() {
            let notes = sorted_notes(bl);
            let columns = accidental_columns(&staff[..i].iter().collect::<Vec<_>>(), bl);
            let signed = notes.iter().zip(columns).filter(|(nl, _)| nl.stave_pitch.accidental != 0);
            let last_column = signed.map(|(_, column)| column).max();
            let head_half = if bl.beat.duration == Duration::Whole { WHOLE_HEAD_HALF } else { HEAD_HALF };
            if notes.iter().any(|nl| nl.note.effects.grace_note.is_some() && !nl.is_percussion) {
                reach = reach.max(head_half + last_column.map_or(7.1, |column| 14.2 + column as f32 * ACCIDENTAL_COLUMN));
            } else if let Some(column) = last_column.filter(|&column| column > 0) {
                reach = reach.max(head_half + 7.9 + column as f32 * ACCIDENTAL_COLUMN);
            }
            reach = notes.iter().map(|nl| tab_cue_reach(nl.note)).fold(reach, f32::max);
        }
    }
    if reach > 0.0 { (reach + LEAD_CLEAR - free).max(0.0) } else { 0.0 }
}

/// How far the grace note and left-hand finger beside a fret number reach left of its middle, 0 without them.
fn tab_cue_reach(note: &Note) -> f32 {
    let (grace, finger) = (note.effects.grace_note, note.effects.left_finger);
    if grace.is_none() && finger.is_none() {
        return 0.0;
    }
    estimate_text_width(&tab_label(note), TAB_FONT, false) / 2.0
        + 1.9
        + grace.map_or(0.0, |grace| estimate_text_width(&grace.fret.to_string(), 7.5, true) + 2.0)
        + finger.map_or(0.0, |finger| estimate_text_width(finger.symbol(), 6.5, true) + 0.5)
}
