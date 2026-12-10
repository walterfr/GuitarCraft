//! Guitar tablature file formats (layer 2): GP3, GP4 and GP5 so far.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod binary;
mod reader;

use std::fmt;

pub use binary::{BinaryScore, read_binary};

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Error {
    UnexpectedEof { offset: usize, needed: usize },
    UnsupportedHeader(String),
    Corrupt(&'static str),
}

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::UnexpectedEof { offset, needed } => write!(f, "unexpected end of file at offset {offset} (needed {needed} bytes)"),
            Self::UnsupportedHeader(header) => write!(f, "unsupported file header: {header:?}"),
            Self::Corrupt(what) => write!(f, "corrupt file: {what}"),
        }
    }
}

impl std::error::Error for Error {}

pub type Result<T> = std::result::Result<T, Error>;
