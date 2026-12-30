//! Ported from `WavAudioRendererTest`, plus the byte-for-byte check against the Kotlin app's `.wav` files.
use std::path::{Path, PathBuf};

use guitarcraft_formats::load;
use guitarcraft_model::{BendPoint, Duration, MasterBar, Note, NoteEffects, Score, TimeSignature, TrackFx};
use guitarcraft_playback::{DEFAULT_SAMPLE_RATE, MasterMix, TrackMixState, render_wav, render_wav_sequence, sequence};
use guitarcraft_testkit::{fixtures, gpx_fixtures};
use sha2::{Digest, Sha256};

use crate::common::{bar, beat, guitar, note, rest};

fn i16_at(b: &[u8], o: usize) -> i32 {
    i32::from(i16::from_le_bytes([b[o], b[o + 1]]))
}

fn u16_at(b: &[u8], o: usize) -> i32 {
    i32::from(u16::from_le_bytes([b[o], b[o + 1]]))
}

fn i32_at(b: &[u8], o: usize) -> i32 {
    i32::from_le_bytes([b[o], b[o + 1], b[o + 2], b[o + 3]])
}

fn samples(wav: &[u8]) -> Vec<i32> {
    (44..wav.len() - 1).step_by(2).map(|o| i16_at(wav, o)).collect()
}

fn solo() -> Score {
    fixtures().into_iter().find(|f| f.name == "gp5_v510_solo.gp5").unwrap().score
}

fn render(score: &Score, rate: i32) -> Vec<u8> {
    render_wav(score, rate, &TrackMixState::default(), 1.0)
}

#[test]
fn writes_valid_riff_wave_header_and_payload_consistency() {
    let bend = NoteEffects {
        bend_points: vec![BendPoint { position: 0, value: 0, vibrato: false }, BendPoint { position: 60, value: 100, vibrato: false }],
        ..NoteEffects::default()
    };
    let beats = vec![beat(Duration::Half, vec![Note { effects: bend, ..note(1, 7) }]), rest(Duration::Half)];
    let master_bars = vec![MasterBar { index: 0, time_signature: TimeSignature { numerator: 4, denominator: 4 }, ..MasterBar::default() }];
    let score = Score { tempo: 120, master_bars, tracks: vec![guitar(0, vec![bar(0, beats)])], ..Score::default() };

    let wav = render(&score, DEFAULT_SAMPLE_RATE);
    assert!(wav.len() > 44);
    assert_eq!(&wav[0..4], b"RIFF");
    assert_eq!(&wav[8..16], b"WAVEfmt ");
    assert_eq!(i32_at(&wav, 16), 16);
    assert_eq!(u16_at(&wav, 20), 1);
    assert_eq!(u16_at(&wav, 22), 2);
    assert_eq!(i32_at(&wav, 24), 44100);
    assert_eq!(i32_at(&wav, 28), 44100 * 4);
    assert_eq!(u16_at(&wav, 32), 4);
    assert_eq!(u16_at(&wav, 34), 16);
    assert_eq!(&wav[36..40], b"data");
    let data_size = i32_at(&wav, 40);
    assert_eq!(data_size as usize, wav.len() - 44);
    assert_eq!(i32_at(&wav, 4), 36 + data_size);
    assert_eq!(data_size % 4, 0);
}

#[test]
fn renders_non_silent_audio_for_the_generated_solo_fixture() {
    let wav = render(&solo(), DEFAULT_SAMPLE_RATE);
    assert!(wav.len() > 44 + 44100 * 4);
    let s = samples(&wav);
    let peak = s.iter().map(|v| v.abs()).max().unwrap();
    assert!(peak > 500, "Expected audible peak, got {peak}");
    let non_zero = s.iter().filter(|&&v| v != 0).count();
    assert!(non_zero > 1000, "Expected sustained audio, got {non_zero} non-zero samples");
}

#[test]
fn pan_and_master_reach_the_file() {
    let score = solo();
    let peaks = |mix: &TrackMixState| {
        let s = samples(&render_wav(&score, 8000, mix, 1.0));
        let side = |from: usize| s.iter().skip(from).step_by(2).map(|v| v.abs()).max().unwrap();
        (side(0), side(1))
    };
    let right = peaks(&TrackMixState { track_pans: [(0, 1.0)].into(), ..TrackMixState::default() });
    assert!(right.1 > 100 && right.0 * 50 < right.1, "{right:?}");
    let full = peaks(&TrackMixState::default());
    let half = peaks(&TrackMixState { master: MasterMix { volume: 0.5, balance: 0.0 }, ..TrackMixState::default() });
    assert!((half.0 * 2 - full.0).abs() <= 2 && (half.1 * 2 - full.1).abs() <= 2, "{full:?} {half:?}");
}

#[test]
fn tempo_scale_shortens_the_file_and_muting_every_track_gives_silence() {
    let score = solo();
    let seq = sequence(&score);
    let mix = TrackMixState::default();
    let slow = render_wav_sequence(&seq, 44100, &mix, 1.0);
    let fast = render_wav_sequence(&seq, 44100, &mix, 2.0);
    assert!(i32_at(&fast, 40) < i32_at(&slow, 40), "2x tempo must be shorter than 1x");

    let muted = TrackMixState { muted_tracks: score.tracks.iter().map(|t| t.index).collect(), ..TrackMixState::default() };
    let silent = render_wav_sequence(&seq, 44100, &muted, 1.0);
    assert!(samples(&silent).iter().all(|&v| v == 0), "all tracks muted must be exactly silent");
}

#[test]
fn track_fx_changes_the_output_and_bypass_leaves_it_unchanged() {
    let score = solo();
    let base = render(&score, 22050);
    let with_fx = |fx| Score { tracks: score.tracks.iter().map(|t| guitarcraft_model::Track { fx, ..t.clone() }).collect(), ..score.clone() };
    assert_eq!(base, render(&with_fx(TrackFx::default()), 22050), "bypass must equal the dry render");
    let wet = render(&with_fx(TrackFx { high_db: 12.0, drive: 0.5, reverb: 0.5, ..TrackFx::default() }), 22050);
    assert_ne!(base, wet, "fx must change the output");
}

#[test]
fn solo_plays_only_the_soloed_track_and_out_of_range_rates_are_clamped() {
    let band = fixtures().into_iter().find(|f| f.name == "gp5_v510_band.gp5").unwrap().score;
    let seq = sequence(&band);
    let all = render_wav_sequence(&seq, 22050, &TrackMixState::default(), 1.0);
    let only = TrackMixState { solo_tracks: [0].into(), ..TrackMixState::default() };
    assert_ne!(all, render_wav_sequence(&seq, 22050, &only, 1.0), "soloing one track must change the mix");
    assert_eq!(i32_at(&render_wav_sequence(&seq, 1, &TrackMixState::default(), 1.0), 24), 8000);
    assert_eq!(i32_at(&render_wav_sequence(&seq, 1_000_000, &TrackMixState::default(), 1.0), 24), 192_000);
}

fn repo(path: &str) -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("../../..").join(path)
}

fn sha256(bytes: &[u8]) -> String {
    Sha256::digest(bytes).iter().map(|b| format!("{b:02x}")).collect()
}

/// One `.wav` per fixture and sample, written with the default options of the app's export.
#[test]
fn wav_files_match_the_kotlin_app_byte_for_byte() {
    let mut inputs: Vec<(String, Vec<u8>)> = fixtures().into_iter().chain(gpx_fixtures()).map(|f| (f.name.to_owned(), f.bytes)).collect();
    for entry in std::fs::read_dir(repo("fixtures/formats")).unwrap() {
        let path = entry.unwrap().path();
        inputs.push((path.file_name().unwrap().to_string_lossy().into_owned(), std::fs::read(&path).unwrap()));
    }
    inputs.sort();
    let mut actual = String::new();
    let mut files = Vec::new();
    for (name, bytes) in &inputs {
        let wav = render(&load(bytes).unwrap(), DEFAULT_SAMPLE_RATE);
        actual.push_str(&format!("{}  {name}.wav\n", sha256(&wav)));
        files.push((format!("{name}.wav"), wav));
    }
    let expected = std::fs::read_to_string(repo("fixtures/dumps/WAV_SHA256SUMS.txt")).unwrap().replace("\r\n", "\n");
    let wrong: Vec<&str> = actual.lines().zip(expected.lines()).filter(|(a, e)| a != e).map(|(a, _)| &a[66..]).collect();
    if !wrong.is_empty() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/wav-mismatch");
        std::fs::create_dir_all(&dir).unwrap();
        for (file, data) in files.iter().filter(|(f, _)| wrong.contains(&f.as_str())) {
            std::fs::write(dir.join(file), data).unwrap();
        }
        panic!("{} of {} WAV files differ from the Kotlin app: {wrong:?}", wrong.len(), files.len());
    }
    assert_eq!(actual.lines().count(), expected.lines().count());
}
