//! The chromatic tuner: YIN pitch detection and tuning references.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod yin;

pub use yin::YinPitchDetector;

const NOTE_NAMES: [&str; 12] = ["C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"];

/// One detected pitch: nearest note, how far off it is in cents, and how periodic the signal was.
#[derive(Clone, Debug, PartialEq)]
pub struct TunerReading {
    pub frequency_hz: f32,
    pub midi_note: i32,
    pub note_name: &'static str,
    pub octave: i32,
    pub cents_off: f32,
    pub clarity: f32,
    pub in_tune: bool,
}

/// A named open-string tuning, strings high to low.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TuningPreset {
    pub name: &'static str,
    pub string_labels: &'static [&'static str],
    pub midi_pitches: &'static [i32],
}

pub const A4_HZ: f32 = 440.0;

pub const PRESETS: [TuningPreset; 5] = [
    TuningPreset { name: "Standard E", string_labels: &["E4", "B3", "G3", "D3", "A2", "E2"], midi_pitches: &[64, 59, 55, 50, 45, 40] },
    TuningPreset { name: "Drop D", string_labels: &["E4", "B3", "G3", "D3", "A2", "D2"], midi_pitches: &[64, 59, 55, 50, 45, 38] },
    TuningPreset { name: "Half-Step Down Eb", string_labels: &["Eb4", "Bb3", "Gb3", "Db3", "Ab2", "Eb2"], midi_pitches: &[63, 58, 54, 49, 44, 39] },
    TuningPreset { name: "DADGAD", string_labels: &["D4", "A3", "G3", "D3", "A2", "D2"], midi_pitches: &[62, 57, 55, 50, 45, 38] },
    TuningPreset { name: "4-String Bass", string_labels: &["G2", "D2", "A1", "E1"], midi_pitches: &[43, 38, 33, 28] },
];

/// Nearest note and cents offset of `freq_hz` against concert pitch `a4_hz`.
pub fn frequency_to_reading(freq_hz: f32, clarity: f32, a4_hz: f32) -> TunerReading {
    let safe_freq = freq_hz.max(1e-3);
    let safe_a4 = a4_hz.max(1e-3);
    let midi_float = 69.0 + 12.0 * ((f64::from(safe_freq) / f64::from(safe_a4)).ln() / std::f64::consts::LN_2);
    // Kotlin `roundToInt`: round half up, saturating, NaN -> 0.
    let midi_note = (midi_float + 0.5).floor() as i32;
    let cents_off = ((midi_float - f64::from(midi_note)) * 100.0) as f32;
    let note_name = NOTE_NAMES.get(midi_note.rem_euclid(12) as usize).copied().unwrap_or("C");
    let octave = (f64::from(midi_note) / 12.0).floor() as i32 - 1;
    TunerReading { frequency_hz: freq_hz, midi_note, note_name, octave, cents_off, clarity: clarity.clamp(0.0, 1.0), in_tune: cents_off.abs() <= 5.0 }
}

pub fn midi_to_frequency(midi: i32, a4_hz: f32) -> f32 {
    (f64::from(a4_hz) * 2.0_f64.powf(f64::from(midi - 69) / 12.0)) as f32
}
