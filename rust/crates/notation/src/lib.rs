//! Notation layout (layer 3): where each bar and beat goes, beams, tuplet brackets, staff positions, grand staff split,
//! multi-bar rests and the drum kit map. Ported from the Kotlin app's `layout/` package; the numbers must match it exactly.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod dynamics;
mod layout;
mod multirest;
mod percussion;
mod room;
mod text;

pub use dynamics::dynamic_marks;
pub use layout::{
    BarLayout, BeamGroup, BeatLayout, DEFAULT_SYSTEM_WIDTH, NoteLayout, PPQ, ScoreLayout, StavePitch, SystemLayout, TupletSpan, VoiceLayout,
    WHOLE_TICKS, beam_count, beam_groups, beat_ticks, beat_width, is_bass_staff_pitch, layout, layout_all, midi_pitch, midi_to_stave_pitch,
    percussion_stave_pitch, tuplet_spans,
};
pub use multirest::{MultirestGroup, collapse_multirests, multirest_groups};
pub use percussion::{PercussionNoteHead, PercussionPiece, legend_summary, percussion_piece};
pub use room::{
    ACCIDENTAL_COLUMN, HEAD_HALF, LYRIC_FONT, LYRIC_LINES, LYRIC_MAX_CHARS, TAB_FONT, WHOLE_HEAD_HALF, accidental_columns, drawn_step, sorted_notes,
    step_of, tab_label,
};
pub use text::{estimate_text_width, take_utf16};
