//! General MIDI drum pitches: name, staff position and notehead.

use std::borrow::Cow;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PercussionNoteHead {
    Normal,
    Cross,
    CircleCross,
    Diamond,
    Triangle,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PercussionPiece {
    pub midi: i32,
    pub name: Cow<'static, str>,
    pub short_label: Cow<'static, str>,
    /// From the middle line of the 5-line staff: +4 is the top line, -4 the bottom one.
    pub staff_step: i32,
    pub note_head: PercussionNoteHead,
}

use PercussionNoteHead::{CircleCross, Cross, Diamond, Normal, Triangle};

const PIECES: [(i32, &str, &str, i32, PercussionNoteHead); 24] = [
    (35, "Acoustic Bass Drum", "Kick", -3, Normal),
    (36, "Bass Drum 1", "Kick", -3, Normal),
    (37, "Side Stick", "XStk", 1, Cross),
    (38, "Acoustic Snare", "Snare", 1, Normal),
    (39, "Hand Clap", "Clap", 1, Cross),
    (40, "Electric Snare", "Snare", 1, Normal),
    (41, "Low Floor Tom", "Fl.Tom", -2, Normal),
    (42, "Closed Hi-Hat", "HH", 5, Cross),
    (43, "High Floor Tom", "Fl.Tom", -2, Normal),
    (44, "Pedal Hi-Hat", "Ped.HH", -5, Cross),
    (45, "Low Tom", "L.Tom", 0, Normal),
    (46, "Open Hi-Hat", "Open", 5, CircleCross),
    (47, "Low-Mid Tom", "Tom", 2, Normal),
    (48, "Hi-Mid Tom", "H.Tom", 3, Normal),
    (49, "Crash Cymbal 1", "Crash", 6, Cross),
    (50, "High Tom", "H.Tom", 3, Normal),
    (51, "Ride Cymbal 1", "Ride", 4, Cross),
    (52, "Chinese Cymbal", "China", 6, Cross),
    (53, "Ride Bell", "Ride", 4, Diamond),
    (54, "Tambourine", "Tamb", 5, Diamond),
    (55, "Splash Cymbal", "Splash", 6, Cross),
    (56, "Cowbell", "Cowbell", 5, Triangle),
    (57, "Crash Cymbal 2", "Crash", 6, Cross),
    (59, "Ride Cymbal 2", "Ride", 4, Cross),
];

fn known(midi: i32) -> Option<PercussionPiece> {
    PIECES.iter().find(|p| p.0 == midi).map(|&(midi, name, short, staff_step, note_head)| PercussionPiece {
        midi,
        name: name.into(),
        short_label: short.into(),
        staff_step,
        note_head,
    })
}

/// The kit piece for any MIDI pitch; pitches outside the map get a generic one.
pub fn percussion_piece(midi: i32) -> PercussionPiece {
    known(midi).unwrap_or_else(|| PercussionPiece {
        midi,
        name: format!("Percussion {midi}").into(),
        short_label: format!("Perc {midi}").into(),
        staff_step: midi.clamp(0, 127) % 7 - 3,
        note_head: if (49..=59).contains(&midi) { Cross } else { Normal },
    })
}

/// The seven pieces of the short drum legend.
pub fn legend_summary() -> Vec<PercussionPiece> {
    [36, 38, 47, 42, 46, 49, 53].into_iter().filter_map(known).collect()
}
