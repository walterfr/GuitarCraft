use std::path::Path;

use guitarcraft_testkit::{fixtures, gpx_fixtures};
use sha2::{Digest, Sha256};

/// The hashes come from the Kotlin app.
#[test]
fn fixtures_are_byte_identical_to_the_kotlin_ones() {
    let path = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../fixtures/dumps/SHA256SUMS.txt");
    let expected = std::fs::read_to_string(path).unwrap();
    let expected: Vec<_> = expected.lines().map(str::to_owned).collect();
    let actual: Vec<_> = fixtures()
        .iter()
        .chain(&gpx_fixtures())
        .map(|f| {
            let hash: String = Sha256::digest(&f.bytes).iter().map(|b| format!("{b:02x}")).collect();
            format!("{hash}  {}", f.name)
        })
        .collect();
    assert_eq!(actual, expected);
}
