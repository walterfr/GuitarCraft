//! Writer of `.gpx` containers.

use std::collections::HashMap;

use guitarcraft_gp_format::write_gpif;
use guitarcraft_model::Score;

const SECTOR: usize = 0x1000;

/// A `.gpx` file with `score.gpif` and, as real ones do, some files no reader of scores needs.
pub fn write_gpx(score: &Score, compressed: bool) -> Vec<u8> {
    // Version 6: the track properties are under the track, not under its staves.
    let gpif = write_gpif(score).replace("<Staves><Staff>", "").replace("</Staff></Staves>", "").replace(">10700<", ">6000<");
    let stylesheet: Vec<u8> = (0..300).map(|i| (i * 7 % 256) as u8).collect();
    let parts: Vec<u8> = (0..120).map(|i| i % 5).collect();
    let container = bcfs(&[
        ("score.gpif", gpif.as_bytes()),
        ("misc.xml", b"<?xml version=\"1.0\"?><Misc><Generator>GuitarCraft tests</Generator></Misc>"),
        ("BinaryStylesheet", &stylesheet),
        ("PartConfiguration", &parts),
        ("LayoutConfiguration", &[1; 64]),
    ]);
    if compressed { bcfz(&container) } else { container }
}

/// A file system of 4096-byte sectors: 0 unused, 1 the root directory, 2 its listing, then the files.
pub fn bcfs(files: &[(&str, &[u8])]) -> Vec<u8> {
    let mut sectors = vec![[0; SECTOR]; 3];
    let mut listing = Vec::new();
    for (name, content) in files {
        let first = sectors.len();
        for chunk in content.chunks(SECTOR) {
            let mut sector = [0; SECTOR];
            sector[..chunk.len()].copy_from_slice(chunk);
            sectors.push(sector);
        }
        listing.push(sectors.len());
        sectors.push(entry(2, name, content.len(), first..sectors.len()));
    }
    for (i, sector) in listing.iter().enumerate() {
        put(&mut sectors[2], 4 * i, *sector);
    }
    sectors[1] = entry(1, "/", 4 * listing.len(), 2..3);
    [b"BCFS", sectors.as_flattened()].concat()
}

fn entry(kind: usize, name: &str, length: usize, blocks: std::ops::Range<usize>) -> [u8; SECTOR] {
    let mut sector = [0; SECTOR];
    put(&mut sector, 0, kind);
    sector[4..4 + name.len()].copy_from_slice(name.as_bytes());
    put(&mut sector, 0x8C, length);
    for (i, block) in blocks.enumerate() {
        put(&mut sector, 0x94 + 4 * i, block);
    }
    sector
}

fn put(sector: &mut [u8; SECTOR], at: usize, value: usize) {
    sector[at..at + 4].copy_from_slice(&u32::try_from(value).expect("small number").to_le_bytes());
}

/// Back-references and runs of up to three literal bytes.
pub fn bcfz(data: &[u8]) -> Vec<u8> {
    const LONGEST: usize = 4095;
    let mut bits = Bits::default();
    let mut seen: HashMap<&[u8], Vec<usize>> = HashMap::new();
    let mut pending = 0; // first literal byte not written yet
    let mut at = 0;
    while at < data.len() {
        let mut best = (0, 0);
        let key = data.get(at..at + 4);
        for candidate in key.and_then(|key| seen.get(key)).into_iter().flatten().rev().take(32) {
            let offset = at - candidate;
            if offset > LONGEST {
                break;
            }
            let length = data[*candidate..].iter().zip(&data[at..]).take(LONGEST).take_while(|(a, b)| a == b).count();
            if length > best.0 {
                best = (length, offset);
            }
        }
        let (length, offset) = best;
        let step = length.max(1);
        if length > 0 {
            bits.literals(&data[pending..at]);
            let word = (usize::BITS - length.max(offset).leading_zeros()) as usize;
            bits.bit(1);
            bits.msb_first(word, 4);
            bits.lsb_first(offset, word);
            bits.lsb_first(length, word);
            pending = at + length;
        }
        for i in at..at + step {
            if let Some(key) = data.get(i..i + 4) {
                seen.entry(key).or_default().push(i);
            }
        }
        at += step;
    }
    bits.literals(&data[pending..]);
    let length = u32::try_from(data.len()).expect("small file").to_le_bytes();
    [b"BCFZ", &length[..], &bits.bytes].concat()
}

#[derive(Default)]
struct Bits {
    bytes: Vec<u8>,
    count: usize,
}

impl Bits {
    fn bit(&mut self, bit: usize) {
        if self.count.is_multiple_of(8) {
            self.bytes.push(0);
        }
        if let Some(last) = self.bytes.last_mut() {
            *last |= ((bit & 1) as u8) << (7 - self.count % 8);
        }
        self.count += 1;
    }

    fn msb_first(&mut self, value: usize, count: usize) {
        (0..count).rev().for_each(|i| self.bit(value >> i));
    }

    fn lsb_first(&mut self, value: usize, count: usize) {
        (0..count).for_each(|i| self.bit(value >> i));
    }

    fn literals(&mut self, bytes: &[u8]) {
        for chunk in bytes.chunks(3) {
            self.bit(0);
            self.lsb_first(chunk.len(), 2);
            chunk.iter().for_each(|b| self.msb_first((*b).into(), 8));
        }
    }
}
