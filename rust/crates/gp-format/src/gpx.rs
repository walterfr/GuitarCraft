//! `.gpx`: `score.gpif` in a BCFS file system of 4096-byte sectors, usually inside a BCFZ bit stream.

use std::collections::HashSet;

use guitarcraft_model::Score;

use crate::{Error, MAX_GPIF_BYTES, Result, read_gpif_counted};

const SECTOR: usize = 0x1000;
/// Offsets in a file or directory entry: the content length, then the numbers of the sectors that hold the content.
const LENGTH: usize = 0x8C;
const BLOCKS: usize = 0x94;
const DIRECTORY: i32 = 1;
const FILE: i32 = 2;

pub fn read_gpx(bytes: &[u8]) -> Result<Score> {
    read_gpx_counted(bytes).map(|(score, _)| score)
}

/// [`read_gpx`], with the number of notes in the file that the score does not hold.
pub fn read_gpx_counted(bytes: &[u8]) -> Result<(Score, usize)> {
    let unpacked;
    let file_system = if let Some(stream) = bytes.strip_prefix(b"BCFZ") {
        unpacked = decompress(stream)?;
        &unpacked
    } else {
        bytes
    };
    let sectors = file_system.strip_prefix(b"BCFS").ok_or(Error::Corrupt("not a .gpx container"))?;
    read_gpif_counted(&score_file(sectors)?)
}

/// The content of `score.gpif`, found from the root directory in sector 1. Never scan the sectors instead: a sector of
/// file content can look like an entry.
fn score_file(sectors: &[u8]) -> Result<Vec<u8>> {
    let mut to_visit = vec![1];
    let mut visited = HashSet::new();
    let mut listed = 0;
    while let Some(sector) = to_visit.pop() {
        let start: usize = sector * SECTOR;
        let Some(entry) = sectors.get(start..start + SECTOR) else { continue };
        if !visited.insert(sector) {
            continue;
        }
        let name = entry[4..131].split(|b| *b == 0).next().unwrap_or_default();
        match (int_at(entry, 0), name) {
            // The score is in the root: named directories are of no interest.
            (Some(DIRECTORY), b"" | b"/") => {
                let listing = content(sectors, entry);
                listed += listing.len();
                if listed > sectors.len() {
                    return Err(Error::Corrupt("overlapping .gpx directories"));
                }
                to_visit.extend(listing.as_chunks::<4>().0.iter().filter_map(|c| sector_at(c, 0)));
            }
            (Some(FILE), b"score.gpif") => {
                let score = content(sectors, entry);
                let length = int_at(entry, LENGTH).and_then(|n| usize::try_from(n).ok());
                return if length == Some(score.len()) { Ok(score) } else { Err(Error::Corrupt("incomplete score.gpif")) };
            }
            _ => {}
        }
    }
    Err(Error::Corrupt("no score.gpif in the .gpx container"))
}

/// What is there of an entry's content: at most the sectors one entry can list (about 4 MB).
fn content(sectors: &[u8], entry: &[u8]) -> Vec<u8> {
    let length = int_at(entry, LENGTH).and_then(|n| usize::try_from(n).ok()).unwrap_or(0);
    let mut out = Vec::new();
    for block in entry[BLOCKS..].as_chunks::<4>().0 {
        let Some(start) = sector_at(block, 0).map(|sector| sector * SECTOR).filter(|start| *start < sectors.len()) else { break };
        let wanted = SECTOR.min(length - out.len()).min(sectors.len() - start);
        out.extend_from_slice(&sectors[start..start + wanted]);
        if out.len() == length {
            break;
        }
    }
    out
}

fn int_at(bytes: &[u8], at: usize) -> Option<i32> {
    bytes.get(at..)?.first_chunk().map(|b| i32::from_le_bytes(*b))
}

fn sector_at(bytes: &[u8], at: usize) -> Option<usize> {
    int_at(bytes, at).filter(|n| *n > 0).and_then(|n| usize::try_from(n).ok())
}

/// BCFZ: the length of the output, then chunks that start with one bit: 1 = copy from the output so far, 0 = up to three literal bytes.
fn decompress(stream: &[u8]) -> Result<Vec<u8>> {
    let length = stream.first_chunk().map(|b| u32::from_le_bytes(*b)).ok_or(Error::Corrupt("no BCFZ length"))?;
    let length = usize::try_from(length).ok().filter(|n| *n <= MAX_GPIF_BYTES).ok_or(Error::TooLarge)?;
    let mut bits = Bits { bytes: &stream[4..], at: 0 };
    let mut out = Vec::new();
    while out.len() < length && !bits.at_end() {
        if bits.msb_first(1) == 1 {
            let word = bits.msb_first(4);
            let offset = bits.lsb_first(word);
            let count = bits.lsb_first(word);
            if offset == 0 || offset > out.len() {
                return Err(Error::Corrupt("BCFZ back-reference out of range"));
            }
            // The copy may overlap its own output.
            for _ in 0..count {
                out.push(out[out.len() - offset]);
            }
        } else {
            for _ in 0..bits.lsb_first(2) {
                out.push(bits.msb_first(8) as u8);
            }
        }
    }
    Ok(out)
}

/// Reads zeros past the end.
struct Bits<'a> {
    bytes: &'a [u8],
    at: usize,
}

impl Bits<'_> {
    fn at_end(&self) -> bool {
        self.at / 8 >= self.bytes.len()
    }

    fn bit(&mut self) -> usize {
        let byte = self.bytes.get(self.at / 8).copied().unwrap_or(0);
        let bit = byte >> (7 - self.at % 8) & 1;
        self.at += 1;
        bit.into()
    }

    fn msb_first(&mut self, count: usize) -> usize {
        (0..count).fold(0, |value, _| value << 1 | self.bit())
    }

    fn lsb_first(&mut self, count: usize) -> usize {
        (0..count).fold(0, |value, i| value | self.bit() << i)
    }
}
