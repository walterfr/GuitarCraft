//! The SoundFont sampler, on tiny fonts built in code.
use craft_sf2::fixture::{Sample, build, range};
use guitarcraft_model::TrackFx;
use guitarcraft_playback::{Sampler, Synth};
use std::sync::Arc;

const RATE: u32 = 44100;

/// A sine of 441 Hz (100 frames a period) recorded at key 60.
fn sine(frames: usize) -> Vec<i16> {
    (0..frames).map(|i| ((i as f64 * std::f64::consts::TAU / 100.0).sin() * 20000.0) as i16).collect()
}

fn sampler_with(gens: Vec<(u16, i16)>) -> Sampler {
    let sample = Sample { data: sine(4400), rate: RATE, pitch: 60, gens };
    sampler_of(&[sample])
}

fn sampler_of(samples: &[Sample]) -> Sampler {
    let font = craft_sf2::read(&build(samples, &[], 1)).expect("fixture font reads");
    Sampler::new(Arc::new(font), RATE)
}

const LOOP: (u16, i16) = (54, 1);

fn render(s: &mut Sampler, frames: usize) -> (Vec<f32>, Vec<f32>) {
    let (mut l, mut r) = (vec![0.0; frames], vec![0.0; frames]);
    s.render(&mut l, &mut r);
    (l, r)
}

fn peak(x: &[f32]) -> f32 {
    x.iter().fold(0.0, |m, v| m.max(v.abs()))
}

/// Frequency in Hz from upward zero crossings.
fn freq(x: &[f32]) -> f64 {
    let crossings: Vec<usize> = (1..x.len()).filter(|&i| x[i - 1] < 0.0 && x[i] >= 0.0).collect();
    let (first, last) = (crossings[0], crossings[crossings.len() - 1]);
    (crossings.len() - 1) as f64 * f64::from(RATE) / (last - first) as f64
}

fn pitch_of(s: &mut Sampler, key: u8) -> f64 {
    s.note_on(0, key, 100);
    let (l, _) = render(s, 8000);
    s.all_notes_off();
    render(s, 4000);
    freq(&l[500..])
}

#[test]
fn silent_until_a_note_starts() {
    let mut s = sampler_with(vec![LOOP]);
    let (l, r) = render(&mut s, 256);
    assert_eq!(peak(&l) + peak(&r), 0.0);
}

#[test]
fn pitch_follows_the_key() {
    let mut s = sampler_with(vec![LOOP]);
    let base = pitch_of(&mut s, 60);
    let octave = pitch_of(&mut s, 72);
    assert!((base - 441.0).abs() < 5.0, "{base}");
    assert!((octave / base - 2.0).abs() < 0.02, "{octave} vs {base}");
}

#[test]
fn pitch_bend_scales_the_pitch() {
    let mut s = sampler_with(vec![LOOP]);
    let plain = pitch_of(&mut s, 60);
    s.pitch_bend(0, 8192 + 2 * 2048);
    let bent = pitch_of(&mut s, 60);
    assert!((bent / plain - 2f64.powf(2.0 / 12.0)).abs() < 0.02, "{bent} vs {plain}");
}

#[test]
fn bend_moves_a_sounding_note() {
    let mut s = sampler_with(vec![LOOP]);
    s.note_on(0, 60, 100);
    let (before, _) = render(&mut s, 6000);
    s.pitch_bend(0, 8192 + 4 * 2048);
    let (after, _) = render(&mut s, 6000);
    assert!(freq(&after[500..]) > freq(&before[500..]) * 1.2);
}

#[test]
fn note_off_decays_to_silence() {
    let mut s = sampler_with(vec![LOOP, (38, -2000)]);
    s.note_on(0, 60, 100);
    let (held, _) = render(&mut s, 2000);
    assert!(peak(&held[1000..]) > 0.1);
    s.note_off(0, 60);
    render(&mut s, 44100);
    let (after, _) = render(&mut s, 1000);
    assert_eq!(peak(&after), 0.0);
}

#[test]
fn looped_sample_holds_and_plain_sample_ends() {
    let mut looped = sampler_with(vec![LOOP]);
    looped.note_on(0, 60, 100);
    render(&mut looped, 20000);
    assert!(peak(&render(&mut looped, 1000).0) > 0.1);
    let mut plain = sampler_with(vec![]);
    plain.note_on(0, 60, 100);
    render(&mut plain, 20000);
    assert_eq!(peak(&render(&mut plain, 1000).0), 0.0);
}

#[test]
fn key_and_velocity_ranges_select_regions() {
    let low = Sample { data: sine(4400), rate: RATE, pitch: 60, gens: vec![LOOP, (43, range(0, 60)), (44, range(0, 60))] };
    let mut s = sampler_of(&[low]);
    s.note_on(0, 90, 40);
    assert_eq!(peak(&render(&mut s, 500).0), 0.0, "key outside");
    s.note_on(0, 50, 100);
    assert_eq!(peak(&render(&mut s, 500).0), 0.0, "velocity outside");
    s.note_on(0, 50, 40);
    assert!(peak(&render(&mut s, 500).0) > 0.0);
}

#[test]
fn channel_gain_and_pan() {
    let mut s = sampler_with(vec![LOOP]);
    s.set_channel_mix(0, 0.0, 0.0);
    s.note_on(0, 60, 100);
    assert_eq!(peak(&render(&mut s, 500).0), 0.0);
    s.all_notes_off();
    render(&mut s, 5000);
    s.set_channel_mix(0, 1.0, -1.0);
    s.note_on(0, 60, 100);
    let (l, r) = render(&mut s, 500);
    assert!(peak(&l) > 0.1 && peak(&r) < peak(&l) * 0.01);
}

#[test]
fn louder_velocity_is_louder() {
    let mut s = sampler_with(vec![LOOP]);
    s.note_on(0, 60, 40);
    let soft = peak(&render(&mut s, 2000).0);
    s.all_notes_off();
    render(&mut s, 5000);
    s.note_on(0, 60, 120);
    assert!(peak(&render(&mut s, 2000).0) > soft * 2.0);
}

#[test]
fn all_notes_off_silences() {
    let mut s = sampler_with(vec![LOOP]);
    for k in 40..60 {
        s.note_on(0, k, 100);
    }
    render(&mut s, 500);
    s.all_notes_off();
    render(&mut s, 44100);
    assert_eq!(peak(&render(&mut s, 500).0), 0.0);
}

#[test]
fn voice_pool_exhaustion_does_not_panic() {
    let mut s = sampler_with(vec![LOOP]);
    for i in 0..500u32 {
        s.note_on((i % 16) as u8, (i % 128) as u8, 100);
        if i % 50 == 0 {
            render(&mut s, 64);
        }
    }
    let (l, r) = render(&mut s, 512);
    assert!(l.iter().chain(&r).all(|x| x.is_finite()));
}

#[test]
fn hostile_values_do_not_panic() {
    let mut s = sampler_with(vec![LOOP]);
    s.note_on(200, 255, 255);
    s.note_off(200, 255);
    s.program_change(200, 255);
    s.pitch_bend(200, u16::MAX);
    s.pitch_bend(0, u16::MAX);
    s.set_channel_mix(0, f32::NAN, f32::INFINITY);
    s.set_channel_mix(200, 1.0, 0.0);
    s.note_on(0, 255, 255);
    s.note_on(0, 60, 0);
    s.note_on(0, 60, 100);
    let (l, r) = render(&mut s, 256);
    assert!(l.iter().chain(&r).all(|x| x.is_finite()));
    render(&mut s, 0);
    s.render(&mut [], &mut []);
}

#[test]
fn font_without_presets_is_silent() {
    let mut s = Sampler::new(Arc::new(craft_sf2::SoundFont::default()), RATE);
    s.note_on(0, 60, 100);
    s.note_on(9, 38, 100);
    assert_eq!(peak(&render(&mut s, 256).0), 0.0);
}

#[test]
fn percussion_channel_falls_back_to_the_melodic_preset() {
    let mut s = sampler_with(vec![LOOP]);
    s.note_on(9, 60, 100);
    assert!(peak(&render(&mut s, 1000).0) > 0.1);
}

#[test]
fn a_track_volume_above_one_is_louder_than_one() {
    let mut s = sampler_with(vec![LOOP]);
    let level = |s: &mut Sampler, gain: f32| {
        s.all_notes_off();
        render(s, 5000);
        s.set_channel_mix(0, gain, 0.0);
        s.note_on(0, 60, 100);
        peak(&render(s, 2000).0)
    };
    let unity = level(&mut s, 1.0);
    assert!(level(&mut s, 1.5) > unity * 1.2);
}

#[test]
fn channel_fx_processes_target_channel_and_neutral_bypasses() {
    let render_fx = |fx: Option<TrackFx>| {
        let mut s = sampler_with(vec![LOOP]);
        if let Some(fx) = fx {
            s.set_channel_fx(0, &fx);
        }
        s.note_on(0, 60, 100);
        render(&mut s, 600)
    };
    let dry = render_fx(None);
    assert_eq!(dry, render_fx(Some(TrackFx::default())));
    let wet = render_fx(Some(TrackFx { drive: 0.7, high_db: 9.0, reverb: 0.4, ..TrackFx::default() }));
    assert_ne!(dry, wet);
    assert!(wet.0.iter().chain(&wet.1).all(|v| v.is_finite()));

    let mut dry_ch1 = sampler_with(vec![LOOP]);
    dry_ch1.note_on(1, 60, 100);
    let expected_ch1 = render(&mut dry_ch1, 600);

    let mut s = sampler_with(vec![LOOP]);
    s.set_channel_fx(0, &TrackFx { drive: 0.9, reverb: 0.8, ..TrackFx::default() });
    s.note_on(1, 60, 100);
    assert_eq!(render(&mut s, 600), expected_ch1);

    s.all_notes_off();
    s.note_on(0, 60, 100);
    render(&mut s, 600);
    s.all_notes_off();
    render(&mut s, 2000);
    assert!(peak(&render(&mut s, 600).0) > 1e-4, "reverb tail rings after notes end");
    s.set_channel_fx(0, &TrackFx::default());
    assert_eq!(peak(&render(&mut s, 300).0), 0.0, "neutral FX clears reverb state");

    s.set_channel_fx(255, &TrackFx { drive: 0.5, ..TrackFx::default() });
    s.set_channel_fx(0, &TrackFx { low_db: f32::NAN, drive: f32::INFINITY, reverb: f32::NAN, ..TrackFx::default() });
    s.note_on(0, 60, 100);
    let (l, r) = render(&mut s, 300);
    assert!(l.iter().chain(&r).all(|v| v.is_finite()));
}
