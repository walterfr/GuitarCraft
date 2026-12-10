//! Test support: score files generated in code. The same fixtures as the Kotlin app's `GeneratedFixtures`, byte for byte.

mod generator;
mod gpx;
mod writer;

use guitarcraft_model::{Score, TripletFeel};

pub use generator::{Dialect, Kind, ScoreSpec, generate};
pub use gpx::{bcfs, bcfz, write_gpx};
pub use writer::{GpVersion, write_binary};

pub struct Fixture {
    pub name: &'static str,
    /// Version number in the file header; empty for `.gpx`.
    pub version: &'static str,
    pub bytes: Vec<u8>,
    /// What the file was generated from: a reader must return this (from a `.gpx`, as far as the format can store it).
    pub score: Score,
}

/// Every GP3, GP4 and GP5 fixture.
pub fn fixtures() -> Vec<Fixture> {
    use GpVersion::{V3_00, V4_00, V4_06, V5_00, V5_10};
    use Kind::{Bass, Drums, Lead, SevenString, Ukulele};
    let band = [Lead, Bass, Drums, SevenString, Ukulele];
    let (none, eighth) = (TripletFeel::None, TripletFeel::Eighth);
    vec![
        fixture("gp3_band.gp3", V3_00, &band[..4], 15, 96, none),
        fixture("gp3_solo.gp3", V3_00, &[Lead, Drums], 9, 104, eighth),
        fixture("gp4_solo.gp4", V4_00, &[Lead], 12, 88, none),
        fixture("gp4_band.gp4", V4_06, &band, 15, 120, eighth),
        fixture("gp5_v500_solo.gp5", V5_00, &[Lead], 9, 100, none),
        fixture("gp5_v500_band.gp5", V5_00, &band, 15, 112, none),
        fixture("gp5_v510_solo.gp5", V5_10, &[Lead], 9, 110, none),
        fixture("gp5_v510_solo_no_final_linebreak.gp5", V5_10, &[Lead, Bass], 9, 90, none),
        fixture("gp5_v510_band.gp5", V5_10, &band, 15, 126, none),
    ]
}

/// Every `.gpx` fixture.
pub fn gpx_fixtures() -> Vec<Fixture> {
    use Kind::{Bass, Drums, Lead, SevenString};
    let band = [Lead, Bass, Drums, SevenString];
    [
        ("gpx_solo.gpx", &band[..1], 12, 120, true),
        ("gpx_band.gpx", &band[..], 15, 97, true),
        ("gpx_band_uncompressed.gpx", &band[..3], 12, 100, false),
    ]
    .into_iter()
    .map(|(name, kinds, bars, tempo, compressed)| {
        let title = format!("Estudo em Mi – {name}");
        let score = generate(&ScoreSpec { dialect: Dialect::Gpx, title: &title, kinds, bars, tempo, triplet_feel: TripletFeel::None });
        Fixture { name, version: "", bytes: write_gpx(&score, compressed), score }
    })
    .collect()
}

fn fixture(name: &'static str, version: GpVersion, kinds: &[Kind], bars: usize, tempo: i32, triplet_feel: TripletFeel) -> Fixture {
    let title = format!("Estudo em Mi – {name}");
    let score = generate(&ScoreSpec { dialect: version.dialect(), title: &title, kinds, bars, tempo, triplet_feel });
    let mut bytes = write_binary(&score, version);
    if name.contains("no_final_linebreak") {
        bytes.pop();
    }
    Fixture { name, version: version.number(), bytes, score }
}
