use std::collections::HashMap;

use guitarcraft_model::{Track, dynamic_name};

/// The dynamic marks to draw on `track`, by bar index and beat index of voice 1: one where a beat that plays a note
/// is louder or softer than the one before it. The track starts at f, so a score that never sets a dynamic has none.
pub fn dynamic_marks(track: &Track) -> HashMap<(usize, usize), &'static str> {
    let mut level = "f";
    let mut marks = HashMap::new();
    for (bar_index, bar) in track.bars.iter().enumerate() {
        for (beat_index, beat) in bar.voices.first().map_or(&[][..], |v| &v.beats).iter().enumerate() {
            if beat.is_rest || beat.is_empty || beat.notes.is_empty() {
                continue;
            }
            let name = dynamic_name(beat.dynamic);
            if name != level {
                marks.insert((bar_index, beat_index), name);
            }
            level = name;
        }
    }
    marks
}
