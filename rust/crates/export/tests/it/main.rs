use std::path::{Path, PathBuf};

use guitarcraft_export::{write_ascii, write_pdf, write_png, write_png_scaled, write_svg};
use guitarcraft_formats::load;
use guitarcraft_render::{PageSize, render};
use guitarcraft_testkit::{fixtures, gpx_fixtures};
use sha2::{Digest, Sha256};

fn repo(path: &str) -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("../../..").join(path)
}

fn sha256(bytes: &[u8]) -> String {
    Sha256::digest(bytes).iter().map(|b| format!("{b:02x}")).collect()
}

/// Every track on A4 with notation, and the first one on Letter as tablature only; on a mismatch the file is left in
/// `target/export-mismatch/` to compare with the Kotlin app's.
fn inputs() -> Vec<(String, Vec<u8>)> {
    let mut inputs: Vec<(String, Vec<u8>)> = fixtures().into_iter().chain(gpx_fixtures()).map(|f| (f.name.to_owned(), f.bytes)).collect();
    for entry in std::fs::read_dir(repo("fixtures/formats")).unwrap() {
        let path = entry.unwrap().path();
        inputs.push((path.file_name().unwrap().to_string_lossy().into_owned(), std::fs::read(&path).unwrap()));
    }
    inputs.sort();
    inputs
}

fn check(ext: &str, write: fn(&guitarcraft_render::Document) -> Vec<u8>) {
    let inputs = inputs();
    let mut actual = String::new();
    let mut files = Vec::new();
    for (name, bytes) in &inputs {
        let score = load(bytes).unwrap();
        let mut add = |file: String, data: Vec<u8>| {
            actual.push_str(&format!("{}  {file}\n", sha256(&data)));
            files.push((file, data));
        };
        for t in 0..score.tracks.len() {
            add(format!("{name}.t{t}.{ext}"), write(&render(&score, t, true, PageSize::A4)));
        }
        add(format!("{name}.tab.{ext}"), write(&render(&score, 0, false, PageSize::Letter)));
    }
    let expected = std::fs::read_to_string(repo(&format!("fixtures/dumps/{}_SHA256SUMS.txt", ext.to_uppercase()))).unwrap();
    let wrong: Vec<&str> = actual.lines().zip(expected.lines()).filter(|(a, e)| a != e).map(|(a, _)| &a[66..]).collect();
    if !wrong.is_empty() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/export-mismatch");
        std::fs::create_dir_all(&dir).unwrap();
        for (file, data) in files.iter().filter(|(f, _)| wrong.contains(&f.as_str())) {
            std::fs::write(dir.join(file), data).unwrap();
        }
        panic!("{} of {} {ext} files differ from the Kotlin app: {wrong:?}", wrong.len(), files.len());
    }
    assert_eq!(actual.lines().count(), expected.lines().count());
}

fn sums(inputs: &[(String, Vec<u8>)]) -> String {
    let mut out = String::new();
    for (name, bytes) in inputs {
        let score = load(bytes).unwrap();
        for t in 0..score.tracks.len() {
            out.push_str(&format!("{}  {name}.t{t}.txt\n", sha256(write_ascii(&score, t, 4).as_bytes())));
        }
        out.push_str(&format!("{}  {name}.bar.txt\n", sha256(write_ascii(&score, 0, 1).as_bytes())));
    }
    out
}

/// Every track 4 bars a line, and the first one a bar a line.
#[test]
fn text_tablature_matches_the_kotlin_app_byte_for_byte() {
    let inputs = inputs();
    let expected = std::fs::read_to_string(repo("fixtures/dumps/TXT_SHA256SUMS.txt")).unwrap();
    let actual = sums(&inputs);
    let wrong: Vec<&str> = actual.lines().zip(expected.lines()).filter(|(a, e)| a != e).map(|(a, _)| &a[66..]).collect();
    if let Some(first) = wrong.first() {
        let stem = first.trim_end_matches(".txt");
        let (name, track, bars) = match stem.strip_suffix(".bar") {
            Some(name) => (name, 0, 1),
            None => stem.rsplit_once(".t").map(|(name, t)| (name, t.parse().unwrap(), 4)).unwrap(),
        };
        let (_, bytes) = inputs.iter().find(|(n, _)| n == name).unwrap();
        panic!("{} text files differ from the Kotlin app: {wrong:?}\nfirst one:\n{}", wrong.len(), write_ascii(&load(bytes).unwrap(), track, bars));
    }
    assert_eq!(actual.lines().count(), expected.lines().count());
}

#[test]
fn svg_pages_match_the_kotlin_app_byte_for_byte() {
    check("svg", |doc| write_svg(doc).into_bytes());
}

#[test]
fn pdf_pages_match_the_kotlin_app_byte_for_byte() {
    check("pdf", write_pdf);
}

#[test]
fn png_renders_valid_stacked_pages_with_non_blank_ink() {
    let (_, bytes) = inputs().into_iter().find(|(n, _)| n == "gp5_v510_band.gp5").unwrap();
    let score = load(&bytes).unwrap();
    let doc_single = guitarcraft_render::Document { page_size: PageSize::A4, pages: vec![render(&score, 0, true, PageSize::A4).pages[0].clone()] };
    let single_png = write_png(&doc_single).unwrap();
    assert_eq!(&single_png[..8], b"\x89PNG\r\n\x1a\n");
    let single_w = u32::from_be_bytes(single_png[16..20].try_into().unwrap());
    let single_h = u32::from_be_bytes(single_png[20..24].try_into().unwrap());
    assert_eq!(single_w, 1190);
    assert_eq!(single_h, 1684);

    let multi_doc = render(&score, 0, true, PageSize::A4);
    let multi_png = write_png_scaled(&multi_doc, 1.0).unwrap();
    assert_eq!(&multi_png[..8], b"\x89PNG\r\n\x1a\n");
    let multi_w = u32::from_be_bytes(multi_png[16..20].try_into().unwrap());
    let multi_h = u32::from_be_bytes(multi_png[20..24].try_into().unwrap());
    assert_eq!(multi_w, 595);
    assert!(multi_h >= 842);
    assert!(single_png.len() > 2_000, "rendered score PNG should contain visible ink: {} bytes", single_png.len());
    assert!(write_png_scaled(&doc_single, f32::NAN).is_err());
}
