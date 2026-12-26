//! Score formats beyond the tablature files (layer 2): MusicXML and `.mxl`, JSON tabs, and the loader that tells every
//! supported format apart by its first bytes.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod json;
mod loader;
mod musicxml_read;
mod musicxml_write;

use std::fmt;

pub use json::read_json_tab;
pub use loader::{load, load_counted};
pub use musicxml_read::{read_musicxml, read_mxl};
pub use musicxml_write::{musicxml_left_out, write_musicxml};

/// Most bytes of XML a score is read from.
const MAX_XML_BYTES: usize = 64 << 20;
const ZIP_LIMITS: craft_zip::Limits = craft_zip::Limits { max_entries: 20_000, max_total_bytes: MAX_XML_BYTES as u64 };

#[derive(Debug)]
pub enum Error {
    /// A tablature file (`.gp3` to `.gp`) that could not be read.
    Gp(guitarcraft_gp_format::Error),
    Json(serde_json::Error),
    Xml(craft_xml::Error),
    Zip(craft_zip::Error),
    /// Not a format or shape this crate reads.
    Unsupported(String),
}

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Gp(error) => error.fmt(f),
            Self::Json(error) => error.fmt(f),
            Self::Xml(error) => error.fmt(f),
            Self::Zip(error) => error.fmt(f),
            Self::Unsupported(what) => write!(f, "unsupported score: {what}"),
        }
    }
}

impl std::error::Error for Error {}

impl From<guitarcraft_gp_format::Error> for Error {
    fn from(error: guitarcraft_gp_format::Error) -> Self {
        Self::Gp(error)
    }
}

impl From<craft_xml::Error> for Error {
    fn from(error: craft_xml::Error) -> Self {
        Self::Xml(error)
    }
}

impl From<craft_zip::Error> for Error {
    fn from(error: craft_zip::Error) -> Self {
        Self::Zip(error)
    }
}

pub type Result<T> = std::result::Result<T, Error>;

/// Rounds half up, as the Kotlin app does (`-2.5` gives `-2`); out of range saturates.
fn round(value: f64) -> i32 {
    // `as` saturates, and NaN becomes 0.
    #[allow(clippy::cast_possible_truncation)]
    let rounded = (value + 0.5).floor() as i32;
    rounded
}
