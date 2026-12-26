//! Strings for the notes of wind and keyboard tracks, which have only a pitch in GPIF. As in the MusicXML reader, a note
//! takes the lowest fret on a string that is free in its beat, and a track without a tuning gets a guitar's.

use std::cmp::Reverse;
use std::collections::HashMap;

use guitarcraft_model::{Note, Track};

/// The string of a note that has only a pitch, which its fret (and the fret of its grace note) then holds.
pub const PITCH_ONLY: i32 = 0;

const FRETS: std::ops::RangeInclusive<i32> = 0..=24;
const GUITAR_STRINGS: [i32; 6] = [64, 59, 55, 50, 45, 40];
/// For tracks that do not fit on a guitar, such as a piano: keys 21 to 112.
const WIDE_STRINGS: [i32; 10] = [88, 76, 67, 59, 52, 45, 40, 33, 28, 21];

/// Pitch to string, in the beat before.
type Held = HashMap<i32, i32>;

pub fn place(track: &mut Track) {
    let mut beats = track.bars.iter().flat_map(|bar| &bar.voices).flat_map(|voice| &voice.beats);
    if !beats.clone().any(|beat| beat.notes.iter().any(|note| note.string == PITCH_ONLY)) {
        return;
    }
    let capo = track.capo;
    if track.strings.is_empty() && !track.is_percussion {
        let fits = beats.all(|beat| !chord(&beat.notes, &GUITAR_STRINGS, capo, &Held::new()).contains(&None));
        track.strings = if fits { GUITAR_STRINGS.to_vec() } else { WIDE_STRINGS.to_vec() };
    }
    let mut held: HashMap<usize, Held> = HashMap::new();
    for (voice_index, voice) in track.bars.iter_mut().flat_map(|bar| bar.voices.iter_mut().enumerate()) {
        let held = held.entry(voice_index).or_default();
        for beat in &mut voice.beats {
            if track.is_percussion {
                // The fret of a drum note is its key.
                beat.notes.iter_mut().filter(|note| note.string == PITCH_ONLY).for_each(|note| note.string = 1);
                continue;
            }
            // ponytail: a note that fits on no free string (past the range, or too many in a beat) is left out; the reader counts it.
            let placed = chord(&beat.notes, &track.strings, capo, held);
            *held = beat.notes.iter().zip(&placed).filter_map(|(from, to)| Some((from.fret, to.as_ref()?.string))).collect();
            beat.notes = placed.into_iter().flatten().collect();
            beat.is_rest = beat.notes.is_empty();
        }
    }
}

/// The notes on their strings, or `None` for one that fits on none. A tied note stays on its string of the beat before,
/// since it goes on only there.
fn chord(notes: &[Note], strings: &[i32], capo: i32, held: &Held) -> Vec<Option<Note>> {
    let mut placed: Vec<_> = notes.iter().map(|note| (note.string != PITCH_ONLY).then(|| note.clone())).collect();
    let open_strings = (1..).zip(strings.iter().map(|pitch| pitch.saturating_add(capo)));
    let mut free: Vec<(i32, i32)> = open_strings.filter(|(string, _)| notes.iter().all(|note| note.string != *string)).collect();
    let tied_to = |note: &Note| held.get(&note.fret).copied().filter(|_| note.is_tied);
    // From the highest: it fits on the fewest strings that the others can do without.
    let mut order: Vec<_> = notes.iter().zip(&mut placed).filter(|(_, to)| to.is_none()).collect();
    order.sort_by_key(|(note, _)| (tied_to(note).is_none(), Reverse(note.fret)));
    for (note, to) in order {
        let grace = note.effects.grace_note.as_ref().map(|grace| grace.fret);
        let fits = |open: i32| [Some(note.fret), grace].into_iter().flatten().all(|pitch| FRETS.contains(&pitch.saturating_sub(open)));
        let fitting = free.iter().copied().filter(|(_, open)| fits(*open));
        // Of strings of one pitch the first, as `maxByOrNull` in the Kotlin app.
        let Some((string, open)) = fitting.min_by_key(|(string, open)| (Some(*string) != tied_to(note), Reverse(*open), *string)) else { continue };
        free.retain(|(other, _)| *other != string);
        let mut note = Note { string, fret: note.fret - open, ..note.clone() };
        if let Some(grace) = &mut note.effects.grace_note {
            grace.fret -= open;
        }
        *to = Some(note);
    }
    placed
}
