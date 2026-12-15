//! The SoundFont sampler: plays the regions of a [`SoundFont`] preset as a fixed pool of voices.
//!
//! Design (written from the SoundFont 2.04 semantics `craft_sf2` documents):
//! - a note starts one voice per region whose key and velocity ranges contain it (layers);
//! - pitch: `2^((key - root + bend) / 12) * region rate / output rate` pool frames per frame, linear interpolation;
//! - envelope: linear segments; `attack`/`decay`/`release` in seconds, `sustain` a level 0..=1; release starts from the
//!   current level and a voice is freed when it reaches 0 (or when a non-looped sample ends);
//! - pan: constant power (`cos`/`sin` of a quarter turn) of region pan plus channel pan, clamped to -1..=1;
//! - gain: `region.gain * (velocity / 127)^2 * channel gain`;
//! - stealing: the oldest released voice, else the oldest voice.
use crate::fx::TrackFxProcessor;
use crate::synth::{BEND_UNITS_PER_SEMITONE, MAX_CHANNEL_GAIN, PERCUSSION_CHANNEL, Synth, build_channel_fx};
use craft_sf2::{Preset, Region, SoundFont};
use guitarcraft_model::TrackFx;
use std::sync::Arc;

const VOICES: usize = 64;
const CHANNELS: usize = 16;
const FX_CHUNK: usize = 256;
const NEUTRAL_BEND: u16 = 8192;
/// Shortest release, in seconds: a hard cut would click.
const MIN_RELEASE: f32 = 0.002;
const MAX_STEP: f64 = 64.0;
const DRUM_BANK: u16 = 128;

#[derive(Clone, Copy, PartialEq)]
enum Stage {
    Attack,
    Decay,
    Sustain,
    Release,
}

#[derive(Clone, Copy)]
struct Voice {
    active: bool,
    channel: usize,
    key: u8,
    preset: usize,
    region: usize,
    age: u64,
    pos: f64,
    stage: Stage,
    level: f32,
    attack_step: f32,
    decay_step: f32,
    sustain: f32,
    release_frames: f32,
    release_step: f32,
    velocity_gain: f32,
}

const IDLE: Voice = Voice {
    active: false,
    channel: 0,
    key: 0,
    preset: 0,
    region: 0,
    age: 0,
    pos: 0.0,
    stage: Stage::Release,
    level: 0.0,
    attack_step: 1.0,
    decay_step: 1.0,
    sustain: 1.0,
    release_frames: 1.0,
    release_step: 1.0,
    velocity_gain: 0.0,
};

#[derive(Clone, Copy)]
struct Channel {
    program: u8,
    bend: f64,
    gain: f32,
    pan: f32,
}

/// The finite value of `x` clamped to `lo..=hi`, or `fallback` when it is NaN.
fn sane(x: f32, lo: f32, hi: f32, fallback: f32) -> f32 {
    if x.is_nan() { fallback } else { x.clamp(lo, hi) }
}

/// Seconds as frames, 0 for a negative or non-finite time.
fn frames(seconds: f32, rate: f32) -> f32 {
    if seconds.is_finite() && seconds > 0.0 { seconds * rate } else { 0.0 }
}

/// Per-frame increment that covers `distance` in `frames` frames (all of it in one when `frames` is 0).
fn step_over(distance: f32, frames: f32) -> f32 {
    if frames >= 1.0 { distance / frames } else { distance.max(1.0) }
}

impl Voice {
    fn start(velocity: u8, r: &Region, rate: f32) -> Voice {
        let sustain = sane(r.envelope.sustain, 0.0, 1.0, 1.0);
        let v = f32::from(velocity) / 127.0;
        Voice {
            active: true,
            pos: r.span.0 as f64,
            stage: Stage::Attack,
            level: 0.0,
            attack_step: step_over(1.0, frames(r.envelope.attack, rate)),
            decay_step: step_over(1.0 - sustain, frames(r.envelope.decay, rate)),
            sustain,
            release_frames: frames(r.envelope.release.max(MIN_RELEASE), rate),
            release_step: 1.0,
            velocity_gain: v * v,
            ..IDLE
        }
    }

    fn release(&mut self) {
        if self.stage != Stage::Release {
            self.stage = Stage::Release;
            self.release_step = step_over(self.level, self.release_frames);
        }
    }

    /// Moves the envelope one frame on; false once the voice has faded out.
    fn advance_envelope(&mut self) -> bool {
        match self.stage {
            Stage::Attack => {
                self.level += self.attack_step;
                if self.level >= 1.0 {
                    self.level = 1.0;
                    self.stage = Stage::Decay;
                }
            }
            Stage::Decay => {
                self.level -= self.decay_step;
                if self.level <= self.sustain {
                    self.level = self.sustain;
                    self.stage = Stage::Sustain;
                }
            }
            Stage::Sustain => {}
            Stage::Release => {
                self.level -= self.release_step;
                if self.level <= 0.0 {
                    return false;
                }
            }
        }
        true
    }

    /// Wraps the position into the loop, or says false when a non-looped sample has ended.
    fn wrap(&mut self, r: &Region) -> bool {
        match r.looped {
            Some((start, end)) if end > start => {
                if self.pos >= end as f64 {
                    self.pos = start as f64 + (self.pos - start as f64) % (end - start) as f64;
                }
                true
            }
            _ => self.pos < r.span.1 as f64,
        }
    }

    /// The interpolated sample at the position, or None when it lies outside the pool.
    fn sample(&self, r: &Region, pool: &[f32]) -> Option<f32> {
        let i = self.pos as usize;
        let frac = (self.pos - i as f64) as f32;
        let a = *pool.get(i)?;
        let next = match r.looped {
            Some((start, end)) if end > start && i + 1 >= end => start,
            _ => i + 1,
        };
        let b = pool.get(next).copied().unwrap_or(a);
        Some(a + (b - a) * frac)
    }
}

/// A SoundFont player.
pub struct Sampler {
    font: Arc<SoundFont>,
    sample_rate: u32,
    rate: f32,
    voices: [Voice; VOICES],
    channels: [Channel; CHANNELS],
    channel_fx: [Option<TrackFxProcessor>; CHANNELS],
    clock: u64,
}

fn find(presets: &[Preset], bank: u16, program: u16) -> Option<usize> {
    presets.iter().position(|p| p.bank == bank && p.program == program)
}

impl Sampler {
    pub fn new(font: Arc<SoundFont>, sample_rate: u32) -> Sampler {
        let sample_rate = sample_rate.max(1);
        let channel = Channel { program: 0, bend: 0.0, gain: 1.0, pan: 0.0 };
        Sampler {
            font,
            sample_rate,
            rate: sample_rate as f32,
            voices: [IDLE; VOICES],
            channels: [channel; CHANNELS],
            channel_fx: [const { None }; CHANNELS],
            clock: 0,
        }
    }

    fn preset_for(&self, channel: usize, program: u8) -> Option<usize> {
        let presets = &self.font.presets;
        let program = u16::from(program);
        let found = if channel == usize::from(PERCUSSION_CHANNEL) {
            find(presets, DRUM_BANK, 0).or_else(|| presets.iter().position(|p| p.bank == DRUM_BANK)).or_else(|| find(presets, 0, 0))
        } else {
            find(presets, 0, program).or_else(|| find(presets, 0, 0))
        };
        found.or_else(|| (!presets.is_empty()).then_some(0))
    }

    /// The slot for a new voice: a free one, else the oldest released, else the oldest.
    fn slot(&self) -> usize {
        let pick = |only_released: bool| {
            self.voices.iter().enumerate().filter(|(_, v)| !only_released || v.stage == Stage::Release).min_by_key(|(_, v)| v.age).map(|(i, _)| i)
        };
        self.voices.iter().position(|v| !v.active).or_else(|| pick(true)).or_else(|| pick(false)).unwrap_or(0)
    }

    fn start_voice(&mut self, channel: usize, key: u8, velocity: u8, preset: usize, region: usize, r: &Region) {
        let slot = self.slot();
        self.clock += 1;
        let voice = Voice { channel, key, preset, region, age: self.clock, ..Voice::start(velocity, r, self.rate) };
        if let Some(v) = self.voices.get_mut(slot) {
            *v = voice;
        }
    }

    fn render_voices_for(&mut self, left: &mut [f32], right: &mut [f32], only_dry: bool, only_ch: Option<usize>) {
        let font = Arc::clone(&self.font);
        let Self { rate, voices, channels, channel_fx, .. } = self;
        for voice in voices.iter_mut().filter(|v| v.active) {
            if let Some(ch) = only_ch
                && voice.channel != ch
            {
                continue;
            }
            if only_dry && channel_fx.get(voice.channel).is_some_and(Option::is_some) {
                continue;
            }
            let region = font.presets.get(voice.preset).and_then(|p| p.regions.get(voice.region));
            let channel = channels.get(voice.channel);
            let (Some(region), Some(channel)) = (region, channel) else {
                voice.active = false;
                continue;
            };
            let bend = f64::from(voice.key) - f64::from(region.root) + channel.bend;
            let step = 2f64.powf(bend / 12.0) * f64::from(region.sample_rate) / f64::from(*rate);
            if !step.is_finite() || step <= 0.0 {
                voice.active = false;
                continue;
            }
            let angle = (sane(region.pan, -1.0, 1.0, 0.0) + channel.pan).clamp(-1.0, 1.0) + 1.0;
            let angle = angle * std::f32::consts::FRAC_PI_4;
            let gain = sane(region.gain, 0.0, 1.0, 1.0) * voice.velocity_gain * channel.gain;
            voice.active = render_voice(voice, region, &font.pool, step.min(MAX_STEP), (angle.cos() * gain, angle.sin() * gain), left, right);
        }
    }

    fn render_with_fx(&mut self, left: &mut [f32], right: &mut [f32]) {
        let total = left.len().min(right.len());
        let mut buf_l = [0.0_f32; FX_CHUNK];
        let mut buf_r = [0.0_f32; FX_CHUNK];
        for (l_chunk, r_chunk) in left[..total].chunks_mut(FX_CHUNK).zip(right[..total].chunks_mut(FX_CHUNK)) {
            let len = l_chunk.len();
            self.render_voices_for(l_chunk, r_chunk, true, None);
            for ch in 0..CHANNELS {
                if self.channel_fx.get(ch).is_none_or(Option::is_none) {
                    continue;
                }
                let (bl, br) = (&mut buf_l[..len], &mut buf_r[..len]);
                bl.fill(0.0);
                br.fill(0.0);
                self.render_voices_for(bl, br, false, Some(ch));
                if let Some(Some(proc)) = self.channel_fx.get_mut(ch) {
                    proc.process(bl, Some(br));
                }
                for ((dst_l, dst_r), (&src_l, &src_r)) in l_chunk.iter_mut().zip(r_chunk.iter_mut()).zip(bl.iter().zip(br.iter())) {
                    *dst_l += src_l;
                    *dst_r += src_r;
                }
            }
        }
    }
}

impl Synth for Sampler {
    fn note_on(&mut self, channel: u8, key: u8, velocity: u8) {
        let ch = usize::from(channel);
        if velocity == 0 {
            return self.note_off(channel, key);
        }
        let Some(program) = self.channels.get(ch).map(|c| c.program) else { return };
        let Some(preset_index) = self.preset_for(ch, program) else { return };
        let font = Arc::clone(&self.font);
        let Some(preset) = font.presets.get(preset_index) else { return };
        for (index, r) in preset.regions.iter().enumerate() {
            let inside = |(lo, hi): (u8, u8), x: u8| lo <= x && x <= hi;
            if inside(r.keys, key) && inside(r.velocities, velocity) {
                self.start_voice(ch, key, velocity.min(127), preset_index, index, r);
            }
        }
    }

    fn note_off(&mut self, channel: u8, key: u8) {
        for v in self.voices.iter_mut().filter(|v| v.active && v.channel == usize::from(channel) && v.key == key) {
            v.release();
        }
    }

    fn program_change(&mut self, channel: u8, program: u8) {
        if let Some(c) = self.channels.get_mut(usize::from(channel)) {
            c.program = program.min(127);
        }
    }

    fn pitch_bend(&mut self, channel: u8, value: u16) {
        if let Some(c) = self.channels.get_mut(usize::from(channel)) {
            c.bend = (f64::from(value.min(16383)) - f64::from(NEUTRAL_BEND)) / BEND_UNITS_PER_SEMITONE;
        }
    }

    fn set_channel_mix(&mut self, channel: u8, gain: f32, pan: f32) {
        if let Some(c) = self.channels.get_mut(usize::from(channel)) {
            c.gain = sane(gain, 0.0, MAX_CHANNEL_GAIN, 1.0);
            c.pan = sane(pan, -1.0, 1.0, 0.0);
        }
    }

    fn set_channel_fx(&mut self, channel: u8, fx: &TrackFx) {
        if let Some(slot) = self.channel_fx.get_mut(usize::from(channel)) {
            *slot = build_channel_fx(fx, self.sample_rate);
        }
    }

    fn all_notes_off(&mut self) {
        for v in self.voices.iter_mut() {
            v.release();
        }
    }

    fn render(&mut self, left: &mut [f32], right: &mut [f32]) {
        if self.channel_fx.iter().all(Option::is_none) {
            self.render_voices_for(left, right, false, None);
        } else {
            self.render_with_fx(left, right);
        }
    }
}

/// Mixes one voice into the block; false when it ended.
fn render_voice(v: &mut Voice, r: &Region, pool: &[f32], step: f64, (gl, gr): (f32, f32), left: &mut [f32], right: &mut [f32]) -> bool {
    for (l, rt) in left.iter_mut().zip(right.iter_mut()) {
        if !v.advance_envelope() || !v.wrap(r) {
            return false;
        }
        let Some(s) = v.sample(r, pool) else { return false };
        let s = s * v.level;
        *l += s * gl;
        *rt += s * gr;
        v.pos += step;
    }
    true
}
