//! Tells the formats apart by their first bytes, whatever the file is called.

use guitarcraft_gp_format::{read_binary, read_gp, read_gpif, read_gpx};
use guitarcraft_model::Score;

use crate::{Error, Result, ZIP_LIMITS, read_json_tab, read_musicxml, read_mxl};

pub fn load(bytes: &[u8]) -> Result<Score> {
    if bytes.len() < 4 {
        return Err(Error::Unsupported(format!("file too small ({} bytes)", bytes.len())));
    }
    if bytes.starts_with(b"PK\x03\x04") {
        return zip(bytes);
    }
    if bytes.starts_with(b"BCFZ") || bytes.starts_with(b"BCFS") {
        return Ok(read_gpx(bytes)?);
    }
    // .gp3 to .gp5: a header string led by its length.
    let header_len = usize::from(bytes[0]);
    if (20..=30).contains(&header_len) && bytes.len() > header_len {
        let header: String = bytes[1..=header_len].iter().map(|&b| char::from(b)).collect();
        return if ["FICHIER GUITAR PRO v3.", "FICHIER GUITAR PRO v4.", "FICHIER GUITAR PRO v5."].iter().any(|p| header.starts_with(p)) {
            Ok(read_binary(bytes)?.score)
        } else {
            Err(Error::Unsupported(format!("Guitar Pro version header {header:?}")))
        };
    }
    let text = bytes.strip_prefix(b"\xEF\xBB\xBF").unwrap_or(bytes);
    let start = text.iter().position(|b| !matches!(b, b' ' | b'\t' | b'\n' | b'\r')).unwrap_or(text.len());
    match text.get(start) {
        Some(b'{' | b'[') => return read_json_tab(bytes),
        Some(b'<') => {
            let sample = String::from_utf8_lossy(&text[start..text.len().min(start + 4096)]);
            let root = &sample[xml_root_start(&sample)..];
            let starts = |prefix: &str| root.get(..prefix.len()).is_some_and(|s| s.eq_ignore_ascii_case(prefix));
            if starts("<score-partwise") {
                return read_musicxml(bytes);
            }
            if starts("<GPIF") {
                return Ok(read_gpif(bytes)?);
            }
        }
        _ => {}
    }
    let magic: Vec<String> = bytes[..4].iter().map(|b| format!("{b:02x}")).collect();
    Err(Error::Unsupported(format!("unknown format (magic: {})", magic.join(" "))))
}

/// `.gp` when the archive holds a `score.gpif`, else `.mxl` when it holds MusicXML, else `.gp` (to report what is missing).
fn zip(bytes: &[u8]) -> Result<Score> {
    let names: Vec<String> = craft_zip::Archive::open(bytes, ZIP_LIMITS)?.names().map(|n| n.replace('\\', "/")).collect();
    let has = |wanted: &[&str]| names.iter().any(|n| !n.ends_with('/') && wanted.iter().any(|w| n.eq_ignore_ascii_case(w)));
    if !has(&["Content/score.gpif", "score.gpif"]) && has(&["META-INF/container.xml", "score.xml", "musicxml.xml"]) {
        return read_mxl(bytes);
    }
    Ok(read_gp(bytes)?)
}

/// Where the root element starts: past processing instructions, comments and `<!...>` declarations.
fn xml_root_start(sample: &str) -> usize {
    let mut i = 0;
    while i < sample.len() {
        i += sample[i..].len() - sample[i..].trim_start().len();
        let rest = &sample[i..];
        let (open, close) = if rest.starts_with("<?") {
            (2, "?>")
        } else if rest.starts_with("<!--") {
            (4, "-->")
        } else if rest.starts_with("<!") {
            (2, ">")
        } else {
            return i;
        };
        match rest[open..].find(close) {
            Some(end) => i += open + end + close.len(),
            None => return i,
        }
    }
    0
}
