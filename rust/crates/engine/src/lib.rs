//! Engine (layer 5): the open document and the command registry that the GUI, the CLI and the automation server share.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod commands;
mod document;

pub use commands::{Command, Param, ParamKind, command, commands, is_enabled, run};

pub use document::{Document, EXPORT_EXTENSIONS, ExportOptions, export, export_left_out};
