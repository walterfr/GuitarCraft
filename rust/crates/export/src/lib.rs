//! Exporters (layer 4) that turn a score's display list into files. SVG so far, byte for byte as the Kotlin app writes it.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod svg;

pub use svg::write_svg;
