//! Ported from `TrackFxProcessorTest`.
use guitarcraft_model::TrackFx;
use guitarcraft_playback::TrackFxProcessor;
use std::f64::consts::PI;

const SR: u32 = 44100;

fn sine(freq: f64, amp: f64, n: usize) -> Vec<f32> {
    (0..n).map(|i| (amp * (2.0 * PI * freq * i as f64 / f64::from(SR)).sin()) as f32).collect()
}

fn run(fx: TrackFx, input: &[f32]) -> Vec<f32> {
    let mut out = input.to_vec();
    TrackFxProcessor::new(fx, SR).process(&mut out, None);
    out
}

/// Energy of `x` at `freq` (single-bin DFT), skipping the first 2000 settling samples.
fn bin(x: &[f32], freq: f64) -> f64 {
    let (mut re, mut im) = (0.0, 0.0);
    for (i, &v) in x.iter().enumerate().skip(2000) {
        let phase = 2.0 * PI * freq * i as f64 / f64::from(SR);
        re += f64::from(v) * phase.cos();
        im += f64::from(v) * phase.sin();
    }
    (re * re + im * im).sqrt()
}

#[test]
fn bypass_is_identity() {
    let input = sine(440.0, 0.5, 4096);
    assert_eq!(input, run(TrackFx::default(), &input));
}

#[test]
fn high_shelf_boost_raises_high_band_relative_to_low() {
    let fx = TrackFx { high_db: 12.0, ..TrackFx::default() };
    let ratio = |freq: f64| {
        let input = sine(freq, 0.3, SR as usize);
        bin(&run(fx, &input), freq) / bin(&input, freq)
    };
    let (low, high) = (ratio(100.0), ratio(8000.0));
    assert!(high > low * 2.0, "high={high} low={low}");
}

#[test]
fn overdrive_adds_harmonics_and_clips_peaks() {
    let input = sine(440.0, 0.3, SR as usize);
    let out = run(TrackFx { drive: 0.8, ..TrackFx::default() }, &input);
    let third_over_fund = |x: &[f32]| bin(x, 1320.0) / bin(x, 440.0);
    assert!(third_over_fund(&out) > third_over_fund(&input) * 10.0 + 0.01);
    // Flatter waveform: crest factor (peak / rms) drops below a pure sine's.
    let crest = |x: &[f32]| {
        let peak = x.iter().fold(0.0_f32, |m, v| m.max(v.abs()));
        f64::from(peak) / (x.iter().map(|&v| f64::from(v) * f64::from(v)).sum::<f64>() / x.len() as f64).sqrt()
    };
    assert!(crest(&out) < crest(&input));
}

#[test]
fn reverb_adds_tail_after_input_stops() {
    let mut burst = sine(440.0, 0.5, 4410);
    burst.resize(4410 + SR as usize, 0.0);
    let tail_energy = |x: &[f32]| x[10000..].iter().map(|&v| f64::from(v) * f64::from(v)).sum::<f64>();
    assert_eq!(tail_energy(&run(TrackFx::default(), &burst)), 0.0);
    assert!(tail_energy(&run(TrackFx { reverb: 0.6, ..TrackFx::default() }, &burst)) > 1e-6);
}

#[test]
fn stereo_blocks_process_both_channels_and_mono_leaves_right_alone() {
    let fx = TrackFx { drive: 0.8, ..TrackFx::default() };
    let input = sine(440.0, 0.3, 2048);
    let (mut left, mut right) = (input.clone(), input.clone());
    TrackFxProcessor::new(fx, SR).process(&mut left, Some(&mut right));
    assert_eq!(left, right);
    assert_eq!(left, run(fx, &input));
    assert_ne!(left, input);
}
