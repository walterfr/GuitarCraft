//! `.gp`: a ZIP archive with the score in `Content/score.gpif`.

use craft_zip::{Archive, Compression, Limits, Writer};
use guitarcraft_model::Score;

use crate::{Error, MAX_GPIF_BYTES, Result, read_gpif, write_gpif};

const SCORE_ENTRY: &str = "Content/score.gpif";
const LIMITS: Limits = Limits { max_entries: 20_000, max_total_bytes: MAX_GPIF_BYTES as u64 };

pub fn read_gp(bytes: &[u8]) -> Result<Score> {
    let mut zip = Archive::open(bytes, LIMITS)?;
    let names: Vec<String> = zip.names().map(Into::into).collect();
    let name = [SCORE_ENTRY, "score.gpif"]
        .iter()
        .find_map(|wanted| names.iter().find(|name| name.replace('\\', "/").eq_ignore_ascii_case(wanted)))
        .ok_or(Error::Corrupt("no score.gpif in the .gp archive"))?;
    let gpif = zip.read(name, LIMITS.max_total_bytes)?.ok_or(Error::Corrupt("unreadable score.gpif"))?;
    read_gpif(&gpif)
}

pub fn write_gp(score: &Score) -> Result<Vec<u8>> {
    let gpif = write_gpif(score);
    let mut zip = Writer::new();
    for (name, data) in [("VERSION", "7.0"), ("meta.json", "{}"), (SCORE_ENTRY, &gpif), ("Content/Preferences.json", "{}")] {
        zip.add(name, data.as_bytes(), Compression::Deflated)?;
    }
    Ok(zip.finish()?)
}
