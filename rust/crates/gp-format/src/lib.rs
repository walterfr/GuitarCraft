//! Guitar tablature file formats (layer 2): GP3, GP4, GP5, `.gpx` and `.gp`.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod binary;
mod gp;
mod gpif_drums;
mod gpif_pitches;
mod gpif_read;
mod gpif_write;
mod gpx;
mod reader;

use std::fmt;

pub use binary::{BinaryScore, read_binary};
pub use gp::{read_gp, read_gp_counted, write_gp};
pub use gpif_read::{read_gpif, read_gpif_counted};
pub use gpif_write::write_gpif;
pub use gpx::{read_gpx, read_gpx_counted};

/// Most bytes a compressed score may expand to.
const MAX_GPIF_BYTES: usize = 64 << 20;

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Error {
    UnexpectedEof {
        offset: usize,
        needed: usize,
    },
    UnsupportedHeader(String),
    Corrupt(&'static str),
    /// The file expands to more than a score can be.
    TooLarge,
    Xml(craft_xml::Error),
    Zip(craft_zip::Error),
}

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::UnexpectedEof { offset, needed } => write!(f, "unexpected end of file at offset {offset} (needed {needed} bytes)"),
            Self::UnsupportedHeader(header) => write!(f, "unsupported file header: {header:?}"),
            Self::Corrupt(what) => write!(f, "corrupt file: {what}"),
            Self::TooLarge => f.write_str("the score is too large"),
            Self::Xml(error) => error.fmt(f),
            Self::Zip(error) => error.fmt(f),
        }
    }
}

impl std::error::Error for Error {}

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
