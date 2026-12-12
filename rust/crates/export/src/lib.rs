//! Exporters (layer 4) that turn a score's display list into files. SVG and PDF, byte for byte as the Kotlin app writes them.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod pdf;
mod svg;

pub use pdf::write_pdf;
pub use svg::write_svg;
