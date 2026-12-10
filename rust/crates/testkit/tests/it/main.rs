use std::path::Path;

use guitarcraft_testkit::fixtures;
use sha2::{Digest, Sha256};

/// The hashes come from the Kotlin app. Its `.gpx` fixtures are not generated here yet.
#[test]
fn binary_fixtures_are_byte_identical_to_the_kotlin_ones() {
    let path = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../fixtures/dumps/SHA256SUMS.txt");
    let expected = std::fs::read_to_string(path).unwrap();
    let expected: Vec<_> = expected.lines().filter(|line| !line.ends_with(".gpx")).map(str::to_owned).collect();
    let actual: Vec<_> = fixtures()
        .iter()
        .map(|f| {
            let hash: String = Sha256::digest(&f.bytes).iter().map(|b| format!("{b:02x}")).collect();
            format!("{hash}  {}", f.name)
        })
        .collect();
    assert_eq!(actual, expected);
}
