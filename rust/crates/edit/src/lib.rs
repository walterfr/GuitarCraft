//! Editing (layer 4): the cursor, selection and undo stack of the score editor, the bar tools and the fret optimizer.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod editor;
mod fret_input;
mod fret_optimizer;
mod tools;

pub use editor::{BeatPosition, BeatSelection, BendPreset, CommandStack, MasterBarUpdate, ScoreCommand, ScoreCursor, ScoreEditor, TrackUpdate};
pub use fret_input::FretInputBuffer;
pub use fret_optimizer::optimize_fret_positions;
pub use tools::{
    BarDurationIssue, ScaleMatch, arrange_bars, beat_ticks, check_bar_durations, complete_or_reduce_bars_with_rests, expected_bar_ticks,
    find_matching_scales,
};
