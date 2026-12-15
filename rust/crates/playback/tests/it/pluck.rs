//! Behaviour of the live plucked-string synthesizer (port of the Android voices).
use guitarcraft_model::TrackFx;
use guitarcraft_playback::{PERCUSSION_CHANNEL, PluckSynth, Synth};

const RATE: u32 = 44100;

fn render(synth: &mut PluckSynth, frames: usize) -> (Vec<f32>, Vec<f32>) {
    let (mut l, mut r) = (vec![0.0; frames], vec![0.0; frames]);
    synth.render(&mut l, &mut r);
    (l, r)
}

fn peak(x: &[f32]) -> f32 {
    x.iter().fold(0.0, |m, v| m.max(v.abs()))
}

/// The fundamental in Hz: the first strong autocorrelation peak.
fn fundamental(x: &[f32]) -> f64 {
    let r: Vec<f64> = (0..800).map(|lag| x.iter().zip(&x[lag..]).map(|(a, b)| f64::from(*a) * f64::from(*b)).sum()).collect();
    let max = r[30..].iter().copied().fold(f64::MIN, f64::max);
    let lag = (31..799).find(|&i| r[i] >= 0.9 * max && r[i] >= r[i - 1] && r[i] >= r[i + 1]).expect("a peak");
    f64::from(RATE) / lag as f64
}

fn pitch_of(key: u8, bend: Option<u16>) -> f64 {
    let mut s = PluckSynth::new(RATE);
    s.note_on(0, key, 100);
    if let Some(b) = bend {
        s.pitch_bend(0, b);
    }
    render(&mut s, 3000);
    fundamental(&render(&mut s, 5000).0)
}

#[test]
fn a_note_sounds_in_both_channels_at_the_centre() {
    let mut s = PluckSynth::new(RATE);
    s.note_on(0, 60, 100);
    let (l, r) = render(&mut s, 2000);
    assert!(peak(&l) > 0.01);
    assert!((peak(&l) - peak(&r)).abs() < 1e-4);
}

#[test]
fn render_adds_to_the_buffer() {
    let mut s = PluckSynth::new(RATE);
    s.note_on(0, 60, 100);
    let (mut l, mut r) = (vec![0.5; 256], vec![0.5; 256]);
    s.render(&mut l, &mut r);
    assert!(l.iter().any(|v| (*v - 0.5).abs() > 0.001));
}

#[test]
fn pitch_follows_the_key() {
    let ratio = pitch_of(69, None) / pitch_of(57, None);
    assert!((1.9..2.1).contains(&ratio), "octave ratio {ratio}");
}

#[test]
fn bending_up_raises_the_pitch_and_two_semitones_is_about_a_whole_tone() {
    let ratio = pitch_of(57, Some(8192 + 4096)) / pitch_of(57, None);
    assert!((1.08..1.16).contains(&ratio), "bend ratio {ratio}");
}

#[test]
fn note_off_decays_and_all_notes_off_cuts() {
    let mut s = PluckSynth::new(RATE);
    s.note_on(0, 60, 100);
    render(&mut s, 2000);
    s.note_off(0, 60);
    render(&mut s, 2000);
    assert_eq!(peak(&render(&mut s, 256).0), 0.0);

    s.note_on(0, 60, 100);
    s.note_on(PERCUSSION_CHANNEL, 38, 100);
    render(&mut s, 100);
    s.all_notes_off();
    assert_eq!(peak(&render(&mut s, 256).0), 0.0);
}

#[test]
fn a_pitched_note_rings_until_released() {
    let mut s = PluckSynth::new(RATE);
    s.note_on(0, 60, 100);
    render(&mut s, 20_000);
    assert!(peak(&render(&mut s, 512).0) > 0.001);
}

#[test]
fn drums_sound_on_the_percussion_channel_and_ignore_note_off() {
    let mut s = PluckSynth::new(RATE);
    s.note_on(PERCUSSION_CHANNEL, 36, 110);
    s.note_off(PERCUSSION_CHANNEL, 36);
    assert!(peak(&render(&mut s, 1000).0) > 0.01);
}

#[test]
fn channel_gain_zero_silences_and_pan_moves_the_sound() {
    let mut s = PluckSynth::new(RATE);
    s.set_channel_mix(0, 0.0, 0.0);
    s.note_on(0, 60, 100);
    assert_eq!(peak(&render(&mut s, 500).0), 0.0);

    s.set_channel_mix(0, 1.0, -1.0);
    s.note_on(0, 60, 100);
    let (l, r) = render(&mut s, 500);
    assert!(peak(&l) > 0.01);
    assert!(peak(&r) < 1e-4);
}

#[test]
fn more_notes_than_voices_do_not_fail() {
    let mut s = PluckSynth::new(RATE);
    for key in 30..100 {
        s.note_on(0, key, 90);
    }
    assert!(peak(&render(&mut s, 1000).0) > 0.0);
}

#[test]
fn hostile_values_do_not_panic() {
    let mut s = PluckSynth::new(RATE);
    s.note_on(255, 255, 255);
    s.note_on(16, 0, 1);
    s.note_off(200, 200);
    s.program_change(255, 255);
    s.pitch_bend(255, 65535);
    s.pitch_bend(0, 65535);
    s.set_channel_mix(255, f32::NAN, f32::INFINITY);
    s.set_channel_mix(0, f32::NAN, f32::NAN);
    s.note_on(0, 60, 100);
    let (l, r) = render(&mut s, 500);
    assert!(l.iter().chain(&r).all(|v| v.is_finite()));
    let mut empty: [f32; 0] = [];
    let mut also: [f32; 0] = [];
    s.render(&mut empty, &mut also);
}

#[test]
fn neutral_fx_is_bit_identical_and_non_neutral_fx_alters_output() {
    let fx_render = |fx: Option<TrackFx>| {
        let mut s = PluckSynth::new(RATE);
        if let Some(fx) = fx {
            s.set_channel_fx(0, &fx);
        }
        s.note_on(0, 60, 100);
        render(&mut s, 2000)
    };
    let dry = fx_render(None);
    assert_eq!(dry, fx_render(Some(TrackFx::default())));
    assert_eq!(dry, fx_render(Some(TrackFx { low_db: -0.0, drive: -0.5, reverb: f32::NAN, ..TrackFx::default() })));

    let wet = fx_render(Some(TrackFx { high_db: 12.0, drive: 0.8, reverb: 0.5, ..TrackFx::default() }));
    assert_ne!(dry, wet);
    assert!(wet.0.iter().chain(&wet.1).all(|v| v.is_finite()));
}

#[test]
fn channel_fx_is_isolated_to_target_channel_and_resets_when_cleared() {
    let mut dry_ch1 = PluckSynth::new(RATE);
    dry_ch1.note_on(1, 60, 100);
    let expected_ch1 = render(&mut dry_ch1, 1000);

    let mut s = PluckSynth::new(RATE);
    s.set_channel_fx(0, &TrackFx { reverb: 0.8, ..TrackFx::default() });
    s.note_on(1, 60, 100);
    assert_eq!(render(&mut s, 1000), expected_ch1, "channel 1 must stay dry when only channel 0 has FX");

    s.all_notes_off();
    s.note_on(0, 60, 100);
    render(&mut s, 2000);
    s.all_notes_off();
    assert!(peak(&render(&mut s, 2000).0) > 1e-4, "reverb tail rings after note ends");

    s.set_channel_fx(0, &TrackFx::default());
    assert_eq!(peak(&render(&mut s, 256).0), 0.0, "neutral FX clears reverb state");
}

#[test]
fn hostile_fx_values_do_not_panic() {
    let mut s = PluckSynth::new(RATE);
    s.set_channel_fx(255, &TrackFx { drive: 0.9, ..TrackFx::default() });
    s.set_channel_fx(0, &TrackFx { low_db: f32::NAN, mid_db: f32::INFINITY, high_db: f32::NEG_INFINITY, drive: f32::NAN, reverb: f32::INFINITY });
    s.note_on(0, 60, 100);
    let (l, r) = render(&mut s, 512);
    assert!(l.iter().chain(&r).all(|v| v.is_finite()));
}
