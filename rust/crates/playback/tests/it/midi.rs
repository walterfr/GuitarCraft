//! Ported from `MidiWriterTest`, plus the byte-for-byte check against the Kotlin app's `.mid` files.
use std::path::{Path, PathBuf};

use guitarcraft_formats::load;
use guitarcraft_model::{BendPoint, Duration, MasterBar, MidiChannel, Note, NoteEffects, Score, Track};
use guitarcraft_playback::{PPQ, write_midi};
use guitarcraft_testkit::{fixtures, gpx_fixtures};
use sha2::{Digest, Sha256};

use crate::common::{bar, beat, guitar, note, rest};

/// A parsed SMF: division and, per track chunk, its events as (delta ticks, status byte; 0xFF for a meta event).
struct Smf {
    format: u16,
    division: u16,
    tracks: Vec<Vec<(u64, u8)>>,
}

impl Smf {
    /// Length in ticks of the longest track.
    fn tick_length(&self) -> u64 {
        self.tracks.iter().map(|t| t.iter().map(|e| e.0).sum()).max().unwrap_or(0)
    }
}

fn be16(bytes: &[u8]) -> u16 {
    u16::from_be_bytes([bytes[0], bytes[1]])
}

/// Walks the whole file: every chunk must have the length it declares, and every track must end with an end-of-track meta event.
fn parse_smf(bytes: &[u8]) -> Smf {
    assert_eq!(&bytes[..4], b"MThd");
    assert_eq!(u32::from_be_bytes(bytes[4..8].try_into().unwrap()), 6);
    let (format, track_count, division) = (be16(&bytes[8..]), be16(&bytes[10..]), be16(&bytes[12..]));
    let mut pos = 14;
    let mut tracks = Vec::new();
    while pos < bytes.len() {
        assert_eq!(&bytes[pos..pos + 4], b"MTrk");
        let len = u32::from_be_bytes(bytes[pos + 4..pos + 8].try_into().unwrap()) as usize;
        tracks.push(parse_track(&bytes[pos + 8..pos + 8 + len]));
        pos += 8 + len;
    }
    assert_eq!(pos, bytes.len(), "trailing bytes after the last chunk");
    assert_eq!(tracks.len(), usize::from(track_count));
    Smf { format, division, tracks }
}

fn vlq(data: &[u8], pos: &mut usize) -> u64 {
    let mut value = 0u64;
    loop {
        let byte = data[*pos];
        *pos += 1;
        value = (value << 7) | u64::from(byte & 0x7F);
        if byte & 0x80 == 0 {
            return value;
        }
    }
}

fn parse_track(data: &[u8]) -> Vec<(u64, u8)> {
    let mut events = Vec::new();
    let mut pos = 0;
    while pos < data.len() {
        let delta = vlq(data, &mut pos);
        let status = data[pos];
        pos += 1;
        match status {
            0xFF => {
                pos += 1;
                let len = vlq(data, &mut pos) as usize;
                pos += len;
            }
            0xC0..=0xDF => pos += 1,
            0x80..=0xEF => pos += 2,
            other => panic!("unexpected status byte {other:#x}"),
        }
        events.push((delta, status));
    }
    assert_eq!(pos, data.len());
    assert_eq!(&data[data.len() - 3..], [0xFF, 0x2F, 0x00], "track does not end with end-of-track");
    events
}

fn synthetic_score() -> Score {
    let channel = |instrument| MidiChannel { instrument, volume: 100, balance: 64, chorus: 0, reverb: 0, phaser: 0, tremolo: 0 };
    let bend = NoteEffects {
        bend_points: vec![BendPoint { position: 0, value: 0, vibrato: false }, BendPoint { position: 60, value: 100, vibrato: false }],
        ..NoteEffects::default()
    };
    let lead = guitar(
        0,
        vec![
            bar(0, vec![beat(Duration::Half, vec![Note { effects: bend, ..note(1, 7) }]), rest(Duration::Half)]),
            bar(1, vec![beat(Duration::Whole, vec![note(2, 5)])]),
        ],
    );
    let bass = Track {
        index: 1,
        name: "Bass".into(),
        strings: vec![43, 38, 33, 28],
        channel: 2,
        bars: vec![bar(0, vec![beat(Duration::Whole, vec![note(4, 3)])])],
        ..Track::default()
    };
    Score {
        tempo: 132,
        master_bars: vec![MasterBar::default(), MasterBar { index: 1, ..MasterBar::default() }],
        midi_channels: vec![channel(25), channel(33)],
        tracks: vec![Track { name: "Lead Guitar".into(), ..lead }, bass],
        ..Score::default()
    }
}

#[test]
fn writes_a_valid_smf_format_1_for_a_synthetic_score() {
    let bytes = write_midi(&synthetic_score());
    assert!(bytes.len() > 14);
    let smf = parse_smf(&bytes);
    assert_eq!((smf.format, i32::from(smf.division)), (1, PPQ));
    assert_eq!(smf.tracks.len(), 3, "a tempo track and one track per score track");
    assert!(smf.tick_length() > 0);

    let text = String::from_utf8_lossy(&bytes);
    assert!(text.contains("Lead Guitar") && text.contains("Bass"), "track names are written");
}

#[test]
fn writes_a_valid_smf_format_1_for_generated_fixtures() {
    let wanted = ["gp5_v510_solo.gp5", "gpx_band.gpx", "gp4_band.gp4"];
    for fixture in fixtures().into_iter().chain(gpx_fixtures()).filter(|f| wanted.contains(&f.name)) {
        let name = fixture.name;
        let smf = parse_smf(&write_midi(&load(&fixture.bytes).unwrap()));
        assert_eq!((smf.format, i32::from(smf.division)), (1, PPQ), "{name}");
        assert!(smf.tracks.len() >= 2, "{name}: expected >= 2 MIDI tracks");
        assert!(smf.tick_length() > 0, "{name}: expected positive tick length");
    }
}

#[test]
fn tempo_automation_and_unnamed_tracks_are_written() {
    let mut score = synthetic_score();
    score.tracks[1].name.clear();
    score.tracks[0].bars[0].voices[0].beats[1].automation = Some(guitarcraft_model::BeatAutomation { tempo_bpm: Some(60), ..Default::default() });
    let bytes = write_midi(&score);
    let smf = parse_smf(&bytes);
    // Initial tempo plus one change in the tempo track, 1920 ticks in, then end-of-track.
    assert_eq!(smf.tracks[0].iter().filter(|e| e.1 == 0xFF).count(), 3);
    assert_eq!(smf.tracks[0][1].0, 1920);
    assert!(String::from_utf8_lossy(&bytes).contains("Track 2"));
    // 60 BPM = 1_000_000 microseconds a quarter note.
    assert!(bytes.windows(6).any(|w| w == [0xFF, 0x51, 0x03, 0x0F, 0x42, 0x40]));
}

fn repo(path: &str) -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("../../..").join(path)
}

fn sha256(bytes: &[u8]) -> String {
    Sha256::digest(bytes).iter().map(|b| format!("{b:02x}")).collect()
}

/// One `.mid` per fixture and sample, written with the default options of the app's export.
#[test]
fn midi_files_match_the_kotlin_app_byte_for_byte() {
    let mut inputs: Vec<(String, Vec<u8>)> = fixtures().into_iter().chain(gpx_fixtures()).map(|f| (f.name.to_owned(), f.bytes)).collect();
    for entry in std::fs::read_dir(repo("fixtures/formats")).unwrap() {
        let path = entry.unwrap().path();
        inputs.push((path.file_name().unwrap().to_string_lossy().into_owned(), std::fs::read(&path).unwrap()));
    }
    inputs.sort();
    let mut actual = String::new();
    let mut files = Vec::new();
    for (name, bytes) in &inputs {
        let midi = write_midi(&load(bytes).unwrap());
        actual.push_str(&format!("{}  {name}.mid\n", sha256(&midi)));
        files.push((format!("{name}.mid"), midi));
    }
    let expected = std::fs::read_to_string(repo("fixtures/dumps/MID_SHA256SUMS.txt")).unwrap().replace("\r\n", "\n");
    let wrong: Vec<&str> = actual.lines().zip(expected.lines()).filter(|(a, e)| a != e).map(|(a, _)| &a[66..]).collect();
    if !wrong.is_empty() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/midi-mismatch");
        std::fs::create_dir_all(&dir).unwrap();
        for (file, data) in files.iter().filter(|(f, _)| wrong.contains(&f.as_str())) {
            std::fs::write(dir.join(file), data).unwrap();
        }
        panic!("{} of {} MIDI files differ from the Kotlin app: {wrong:?}", wrong.len(), files.len());
    }
    assert_eq!(actual.lines().count(), expected.lines().count());
}
