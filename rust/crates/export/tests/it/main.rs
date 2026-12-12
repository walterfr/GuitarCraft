use std::path::{Path, PathBuf};

use guitarcraft_export::{write_pdf, write_svg};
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
fn check(ext: &str, write: fn(&guitarcraft_render::Document) -> Vec<u8>) {
    let mut inputs: Vec<(String, Vec<u8>)> = fixtures().into_iter().chain(gpx_fixtures()).map(|f| (f.name.to_owned(), f.bytes)).collect();
    for entry in std::fs::read_dir(repo("fixtures/formats")).unwrap() {
        let path = entry.unwrap().path();
        inputs.push((path.file_name().unwrap().to_string_lossy().into_owned(), std::fs::read(&path).unwrap()));
    }
    inputs.sort();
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

#[test]
fn svg_pages_match_the_kotlin_app_byte_for_byte() {
    check("svg", |doc| write_svg(doc).into_bytes());
}

#[test]
fn pdf_pages_match_the_kotlin_app_byte_for_byte() {
    check("pdf", write_pdf);
}
