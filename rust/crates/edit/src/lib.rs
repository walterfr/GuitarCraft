//! Editing (layer 4): the cursor, selection and undo stack of the score editor, the bar tools and the fret optimizer.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod editor;
mod fret_input;
mod fret_optimizer;
mod tools;
