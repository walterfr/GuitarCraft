mod gpif;

use std::path::Path;

use guitarcraft_gp_format::{Error, read_binary};
use guitarcraft_model::{Score, TripletFeel, dump_score};
use guitarcraft_testkit::{Dialect, Fixture, GpVersion, Kind, ScoreSpec, fixtures, generate, write_binary};

fn fixture(name: &str) -> Fixture {
    fixtures().into_iter().find(|f| f.name == name).unwrap()
}

fn read(bytes: &[u8]) -> Result<Score, Error> {
    read_binary(bytes).map(|b| b.score)
}

#[test]
fn every_fixture_reads_to_its_last_byte_and_gives_back_the_score() {
    let dumps = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../fixtures/dumps");
    for f in fixtures() {
        let result = read_binary(&f.bytes).unwrap_or_else(|e| panic!("{}: {e}", f.name));
        assert_eq!(result.remaining, 0, "{}", f.name);
        assert_eq!(result.version, f.version, "{}", f.name);
        // Not assert_eq!: a failure would print both scores.
        assert!(result.score == f.score, "{} reads back differently", f.name);
        let dump = std::fs::read_to_string(dumps.join(format!("{}.json", f.name))).unwrap();
        assert!(dump_score(&result.score).unwrap() == dump, "{} reads differently from the Kotlin app", f.name);
    }
}

#[test]
fn gp5_versions_differ_only_in_layout() {
    let kinds = [Kind::Lead, Kind::Bass];
    let spec = ScoreSpec { dialect: Dialect::Gp5, title: "Version check", kinds: &kinds, bars: 6, tempo: 100, triplet_feel: TripletFeel::None };
    let score = generate(&spec);
    let v500 = write_binary(&score, GpVersion::V5_00);
    let v510 = write_binary(&score, GpVersion::V5_10);
    assert_ne!(v500.len(), v510.len());
    assert!(read(&v500).unwrap() == score && read(&v510).unwrap() == score);
}

#[test]
fn only_the_optional_final_bytes_may_be_missing() {
    // GP4: the zero trailer. A non-zero one is an error.
    let gp4 = fixture("gp4_solo.gp4");
    assert!(read(&gp4.bytes[..gp4.bytes.len() - 4]).unwrap() == gp4.score);
    let mut bad_trailer = gp4.bytes.clone();
    *bad_trailer.last_mut().unwrap() = 1;
    assert!(matches!(read(&bad_trailer), Err(Error::Corrupt(_))));

    // GP5: the last line break.
    let gp5 = fixture("gp5_v510_solo.gp5");
    assert!(read(&gp5.bytes[..gp5.bytes.len() - 1]).unwrap() == gp5.score);

    // Anything else missing fails, and extra bytes are reported.
    for f in [gp4, gp5] {
        assert!(matches!(read(&f.bytes[..f.bytes.len() - 40]), Err(Error::UnexpectedEof { .. })));
        let extra = [f.bytes.as_slice(), &[7]].concat();
        assert!(read_binary(&extra).unwrap().remaining > 0);
    }
}

#[test]
fn other_files_are_refused() {
    assert!(matches!(read(b""), Err(Error::UnexpectedEof { .. })));
    let mut other = vec![24];
    other.extend(b"FICHIER GUITAR PRO v2.21\0\0\0\0\0\0");
    assert!(matches!(read(&other), Err(Error::UnsupportedHeader(_))));
}

/// Hostile input: every truncation, and bytes overwritten all over the file. Any result is fine; a panic or a hang is not.
#[test]
fn damaged_files_never_panic() {
    for name in ["gp3_solo.gp3", "gp4_solo.gp4", "gp5_v500_solo.gp5", "gp5_v510_solo.gp5"] {
        let bytes = fixture(name).bytes;
        for end in 0..bytes.len() {
            let _ = read(&bytes[..end]);
        }
        for at in 0..bytes.len() {
            for patch in [&[0xFF][..], &[0x80], &[0xFF, 0xFF, 0xFF, 0x7F], &[0, 0, 0, 0x80]] {
                let mut damaged = bytes.clone();
                let end = (at + patch.len()).min(damaged.len());
                damaged[at..end].copy_from_slice(&patch[..end - at]);
                let _ = read(&damaged);
            }
        }
    }
}
