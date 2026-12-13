use guitarcraft_tuner::{A4_HZ, PRESETS, YinPitchDetector, midi_to_frequency};
use std::f64::consts::PI;

const SAMPLE_RATE: i32 = 44100;

fn synthesize_multi_harmonic(freq_hz: f32, sample_count: usize, amplitude: f32) -> Vec<f32> {
    let two_pi_f = 2.0 * PI * f64::from(freq_hz) / f64::from(SAMPLE_RATE);
    (0..sample_count)
        .map(|i| {
            let w = two_pi_f * i as f64;
            let wave = w.sin() + 0.45 * (2.0 * w).sin() + 0.22 * (3.0 * w).sin() + 0.10 * (4.0 * w).sin();
            (wave * f64::from(amplitude) * 0.55) as f32
        })
        .collect()
}

fn cents_error(measured_hz: f32, expected_hz: f32) -> f64 {
    1200.0 * (f64::from(measured_hz) / f64::from(expected_hz)).ln() / 2.0_f64.ln()
}

#[test]
fn detects_standard_guitar_and_bass_strings_within_two_cents() {
    let targets = [(41.20, "E", 1), (82.41, "E", 2), (110.00, "A", 2), (146.83, "D", 3), (196.00, "G", 3), (246.94, "B", 3), (329.63, "E", 4)];
    let detector = YinPitchDetector::default();
    for buf_size in [2048, 4096] {
        for (freq_hz, note, octave) in targets {
            let reading = detector.detect(&synthesize_multi_harmonic(freq_hz, buf_size, 0.6), A4_HZ);
            let reading = reading.unwrap_or_else(|| panic!("no reading for {note}{octave} ({freq_hz} Hz, buf={buf_size})"));
            assert_eq!((reading.note_name, reading.octave), (note, octave), "{freq_hz} Hz buf={buf_size}");
            let err = cents_error(reading.frequency_hz, freq_hz).abs();
            assert!(err <= 2.0, "{note}{octave}: got {} Hz (err={err} cents)", reading.frequency_hz);
            assert!(reading.clarity > 0.8, "clean harmonic signal must be clear");
        }
    }
}

#[test]
fn detects_detuned_notes_accurately() {
    let detector = YinPitchDetector::default();
    for (base, cents, note, octave) in [(110.00_f32, 18.0_f64, "A", 2), (146.83, -25.0, "D", 3)] {
        let freq = (f64::from(base) * 2.0_f64.powf(cents / 1200.0)) as f32;
        let reading = detector.detect(&synthesize_multi_harmonic(freq, 2048, 0.6), A4_HZ).expect("reading");
        assert_eq!((reading.note_name, reading.octave), (note, octave));
        assert!(!reading.in_tune);
        assert!((f64::from(reading.cents_off) - cents).abs() <= 2.0, "expected {cents}c, got {}", reading.cents_off);
        assert!(cents_error(reading.frequency_hz, freq).abs() <= 2.0);
    }
}

#[test]
fn silence_and_below_threshold_return_none() {
    let detector = YinPitchDetector::default();
    assert!(detector.detect(&[0.0; 2048], A4_HZ).is_none());
    assert!(detector.detect(&synthesize_multi_harmonic(110.0, 2048, 0.005), A4_HZ).is_none());
}

#[test]
fn tuning_reference_presets_and_midi_conversion_are_consistent() {
    assert!((midi_to_frequency(69, A4_HZ) - 440.0).abs() <= 0.01);
    assert_eq!(PRESETS.len(), 5);
    assert_eq!(PRESETS[0].midi_pitches, [64, 59, 55, 50, 45, 40]);
}

#[test]
fn hostile_buffers_do_not_panic() {
    let detector = YinPitchDetector::default();
    assert!(detector.detect(&[], A4_HZ).is_none());
    assert!(detector.detect(&[1.0; 63], A4_HZ).is_none());
    assert!(detector.detect(&[f32::NAN; 4096], A4_HZ).is_none());
    let broken = YinPitchDetector { sample_rate: 0, ..YinPitchDetector::default() };
    assert!(broken.detect(&synthesize_multi_harmonic(110.0, 2048, 0.6), A4_HZ).is_none());
}
