//! `.gp`: a ZIP archive with the score in `Content/score.gpif`.

use craft_zip::{Archive, Compression, Limits, Writer};
use guitarcraft_model::{Score, dynamic_name};

use crate::{Error, MAX_GPIF_BYTES, Result, read_gpif_counted, write_gpif};

const SCORE_ENTRY: &str = "Content/score.gpif";
const LIMITS: Limits = Limits { max_entries: 20_000, max_total_bytes: MAX_GPIF_BYTES as u64 };

/// A stylesheet: the number of entries, then for each the length of its name, the name, the type (0, a flag) and the value.
/// Without a stylesheet Guitar Pro 8 shows no dynamics; with one it needs the two bold flags to keep its usual look.
const SHOW_DYNAMICS: &[u8] = b"\0\0\0\x03\x17Global/Font/Artist/bold\0\x01\x16Global/Font/Tempo/bold\0\x01\x1dStandardNotation/hideDynamics\0\0";

pub fn read_gp(bytes: &[u8]) -> Result<Score> {
    read_gp_counted(bytes).map(|(score, _)| score)
}

/// [`read_gp`], with the number of notes in the file that the score does not hold.
pub fn read_gp_counted(bytes: &[u8]) -> Result<(Score, usize)> {
    let mut zip = Archive::open(bytes, LIMITS)?;
    let names: Vec<String> = zip.names().map(Into::into).collect();
    let name = [SCORE_ENTRY, "score.gpif"]
        .iter()
        .find_map(|wanted| names.iter().find(|name| name.replace('\\', "/").eq_ignore_ascii_case(wanted)))
        .ok_or(Error::Corrupt("no score.gpif in the .gp archive"))?;
    let gpif = zip.read(name, LIMITS.max_total_bytes)?.ok_or(Error::Corrupt("unreadable score.gpif"))?;
    read_gpif_counted(&gpif)
}

pub fn write_gp(score: &Score) -> Result<Vec<u8>> {
    let gpif = write_gpif(score);
    let mut zip = Writer::new();
    for (name, data) in [("VERSION", "7.0"), ("meta.json", "{}"), (SCORE_ENTRY, &gpif), ("Content/Preferences.json", "{}")] {
        zip.add(name, data.as_bytes(), Compression::Deflated)?;
    }
    if shows_dynamics(score) {
        zip.add("Content/BinaryStylesheet", SHOW_DYNAMICS, Compression::Deflated)?;
    }
    Ok(zip.finish()?)
}

/// As on our score, which marks the changes in the first voice from f on: a track that is f all along shows none.
fn shows_dynamics(score: &Score) -> bool {
    let first_voices = score.tracks.iter().flat_map(|track| &track.bars).filter_map(|bar| bar.voices.first());
    let mut played = first_voices.flat_map(|voice| &voice.beats).filter(|beat| !beat.is_rest && !beat.is_empty && !beat.notes.is_empty());
    played.any(|beat| dynamic_name(beat.dynamic) != "f")
}
