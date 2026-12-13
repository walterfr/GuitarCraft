//! Score builders shared by the tests.
use guitarcraft_model::{Bar, Beat, Duration, MasterBar, Note, Score, Track, Voice};

pub const GUITAR: [i32; 6] = [64, 59, 55, 50, 45, 40];

pub fn guitar(index: i32, bars: Vec<Bar>) -> Track {
    Track { index, name: "Guitar".into(), strings: GUITAR.to_vec(), bars, ..Track::default() }
}

pub fn bar(master_bar_index: i32, beats: Vec<Beat>) -> Bar {
    Bar { master_bar_index, voices: vec![Voice { beats }] }
}

pub fn note(string: i32, fret: i32) -> Note {
    Note { string, fret, ..Note::default() }
}

pub fn beat(duration: Duration, notes: Vec<Note>) -> Beat {
    Beat { duration, notes, ..Beat::default() }
}

pub fn rest(duration: Duration) -> Beat {
    Beat { duration, is_rest: true, ..Beat::default() }
}

pub fn master_bars(count: i32) -> Vec<MasterBar> {
    (0..count).map(|index| MasterBar { index, ..MasterBar::default() }).collect()
}

/// One guitar track, a whole note on the string-1 fret `index` in every bar.
pub fn whole_note_score(master_bars: Vec<MasterBar>) -> Score {
    let bars = master_bars.iter().map(|mb| bar(mb.index, vec![beat(Duration::Whole, vec![note(1, mb.index)])])).collect();
    Score { tempo: 120, master_bars, tracks: vec![guitar(0, bars)], ..Score::default() }
}
