//! The live plucked-string synthesizer: Karplus-Strong strings and a procedural drum kit, a port of the voices of
//! `ScoreAudioPlayer.android.kt`. Everything is allocated in `new`; `render` never allocates.

use std::f64::consts::PI;

use guitarcraft_model::TrackFx;

use crate::fx::TrackFxProcessor;
use crate::synth::{BEND_UNITS_PER_SEMITONE, MAX_CHANNEL_GAIN, PERCUSSION_CHANNEL, Synth, build_channel_fx};

const MAX_VOICES: usize = 24;
const CHANNELS: usize = 16;
const TWO_PI: f64 = 2.0 * PI;
const DEFAULT_PROGRAM: u8 = 25;
const NO_BEND: u16 = 8192;
const MIN_DELAY_SAMPLES: usize = 2048;
const LIMITER_DRIVE: f64 = 0.65;

/// The xorshift noise of the Kotlin player (`nextNoise`), in -1..1.
struct Rng(u32);

impl Rng {
    fn next(&mut self) -> f64 {
        let mut x = self.0;
        x ^= x << 13;
        x ^= x >> 17;
        x ^= x << 5;
        self.0 = x;
        f64::from(x & 0xFFFF) / 32768.0 - 1.0
    }
}

#[derive(Clone, Copy)]
enum Drum {
    Kick,
    Snare,
    HiHat,
    Cymbal,
    Tom,
}

fn classify_drum(key: u8) -> Drum {
    match key {
        35 | 36 => Drum::Kick,
        38 | 40 => Drum::Snare,
        42 | 44 => Drum::HiHat,
        46 | 49 | 51 | 52 | 55 | 57 | 59 => Drum::Cymbal,
        _ => Drum::Tom,
    }
}

fn drum_base_freq(drum: Drum, key: u8) -> f64 {
    match drum {
        Drum::Kick => 135.0,
        Drum::Snare => 185.0,
        Drum::Tom => 90.0 + f64::from(i32::from(key).saturating_sub(41).clamp(0, 12)) * 11.0,
        Drum::HiHat | Drum::Cymbal => 0.0,
    }
}

/// Sample-rate dependent constants.
#[derive(Clone, Copy)]
struct Params {
    rate: f64,
    max_delay: usize,
    attack: f64,
    release: usize,
    max_pitched: usize,
}

impl Params {
    fn new(sample_rate: u32) -> Self {
        let rate = f64::from(sample_rate.max(8000));
        Self {
            rate,
            max_delay: MIN_DELAY_SAMPLES.max(rate as usize / 20 + 8),
            attack: (rate * 0.003).floor().max(1.0),
            release: ((rate * 0.025) as usize).max(1),
            max_pitched: rate as usize * 5,
        }
    }
}

/// Brightness of the string: low-pass coefficient, share of the fundamental in the excitation, loop damping.
fn timbre(program: u8) -> (f32, f32, f32) {
    match program {
        32..=39 => (0.25, 0.32, 0.85),
        24 => (0.42, 0.20, 0.72),
        29 | 30 => (0.78, 0.14, 0.38),
        6 | 7 => (0.82, 0.10, 0.30),
        _ => (0.58, 0.16, 0.52),
    }
}

struct Voice {
    active: bool,
    percussion: bool,
    channel: usize,
    key: u8,
    program: u8,
    velocity_gain: f64,
    base_freq: f64,
    phase: f64,
    age: usize,
    releasing: bool,
    release_n: usize,
    prev_noise: f64,
    drum: Drum,
    delay_line: Vec<f32>,
    ks_index: usize,
    ks_prev: f32,
    damping: f32,
    loop_gain: f32,
}

impl Voice {
    fn new(max_delay: usize) -> Self {
        Self {
            active: false,
            percussion: false,
            channel: 0,
            key: 60,
            program: DEFAULT_PROGRAM,
            velocity_gain: 0.5,
            base_freq: 440.0,
            phase: 0.0,
            age: 0,
            releasing: false,
            release_n: 0,
            prev_noise: 0.0,
            drum: Drum::Kick,
            delay_line: vec![0.0; max_delay],
            ks_index: 0,
            ks_prev: 0.0,
            damping: 0.5,
            loop_gain: 0.996,
        }
    }

    /// Fills the delay line with the pluck: low-passed noise plus a little of the fundamental, mean removed.
    fn excite(&mut self, p: &Params, rng: &mut Rng) {
        let period = (p.rate / self.base_freq).clamp(4.0, (p.max_delay - 4) as f64);
        let (lp_coeff, fund_mix, damping) = timbre(self.program);
        let decay_tau = (2.4 - (f64::from(self.key) - 36.0) * 0.018).clamp(0.6, 3.2);
        self.loop_gain = ((-period / (p.rate * decay_tau)).exp() as f32).clamp(0.95, 0.9992);
        self.damping = damping;
        self.ks_index = 0;
        self.ks_prev = 0.0;
        let mut lp = 0.0f32;
        let mut sum = 0.0f32;
        for (i, slot) in self.delay_line.iter_mut().enumerate() {
            lp += lp_coeff * (rng.next() as f32 - lp);
            let fund = (TWO_PI * i as f64 / period).sin() as f32;
            *slot = lp * (1.0 - fund_mix) + fund * fund_mix;
            sum += *slot;
        }
        let mean = sum / p.max_delay as f32;
        for slot in &mut self.delay_line {
            *slot -= mean;
        }
    }

    fn start(&mut self, p: &Params, rng: &mut Rng, channel: usize, key: u8, velocity: u8, program: u8) {
        self.active = true;
        self.channel = channel;
        self.key = key;
        self.program = program;
        self.velocity_gain = f64::from(velocity) / 127.0 * 0.45;
        self.phase = 0.0;
        self.age = 0;
        self.releasing = false;
        self.release_n = 0;
        self.prev_noise = 0.0;
        self.percussion = channel == usize::from(PERCUSSION_CHANNEL);
        if self.percussion {
            self.drum = classify_drum(key);
            self.base_freq = drum_base_freq(self.drum, key);
        } else {
            self.base_freq = 440.0 * 2.0_f64.powf((f64::from(key) - 69.0) / 12.0);
            self.excite(p, rng);
        }
    }

    /// One sample of the voice (before channel gain); advances its age and deactivates it when done.
    fn next_sample(&mut self, p: &Params, rng: &mut Rng, bend_ratio: f64) -> f64 {
        let out = if self.percussion { self.drum_sample(p, rng) } else { self.string_sample(p, bend_ratio) };
        self.age += 1;
        if self.releasing {
            self.release_n += 1;
            if self.release_n >= p.release {
                self.active = false;
            }
        }
        out
    }

    fn string_sample(&mut self, p: &Params, bend_ratio: f64) -> f64 {
        let len = self.delay_line.len();
        let freq = (self.base_freq * bend_ratio).max(22.0);
        let delay = (p.rate / freq - 0.5).clamp(2.0, (p.max_delay - 2) as f64);
        let mut read = self.ks_index as f64 - delay;
        if read < 0.0 {
            read += len as f64;
        }
        let idx0 = read as usize % len;
        let idx1 = (idx0 + 1) % len;
        let frac = (read - read.floor()) as f32;
        let at = |i: usize| self.delay_line.get(i).copied().unwrap_or(0.0);
        let delayed = at(idx0) * (1.0 - frac) + at(idx1) * frac;
        let two_point = 0.5 * (delayed + self.ks_prev);
        self.ks_prev = delayed;
        let filtered = delayed * (1.0 - self.damping) + two_point * self.damping;
        let loop_gain = if self.releasing { self.loop_gain * 0.96 } else { self.loop_gain };
        if let Some(slot) = self.delay_line.get_mut(self.ks_index) {
            *slot = filtered * loop_gain;
        }
        self.ks_index = (self.ks_index + 1) % len;

        let attack = (self.age as f64 / p.attack).clamp(0.0, 1.0);
        let release = if self.releasing { (1.0 - self.release_n as f64 / p.release as f64).clamp(0.0, 1.0) } else { 1.0 };
        let mut wave = f64::from(filtered);
        if matches!(self.program, 29 | 30) {
            wave = (wave * 2.2).tanh() * 0.72;
        }
        if self.age >= p.max_pitched {
            self.active = false;
        }
        wave * self.velocity_gain * attack * release
    }

    fn drum_sample(&mut self, p: &Params, rng: &mut Rng) -> f64 {
        let t = self.age as f64 / p.rate;
        let noise = rng.next();
        let hp_noise = noise - self.prev_noise;
        self.prev_noise = noise;
        let step = |freq: f64| TWO_PI * freq / p.rate;
        let (out, alive) = match self.drum {
            Drum::Kick => {
                self.phase += step(48.0 + 88.0 * (-t / 0.03).exp());
                (self.phase.sin() * (-t / 0.14).exp() * 1.3, t < 0.40)
            }
            Drum::Snare => {
                self.phase += step(self.base_freq);
                let body = self.phase.sin() * (-t / 0.07).exp();
                (body * 0.6 + hp_noise * (-t / 0.13).exp() * 0.75, t < 0.35)
            }
            Drum::HiHat => (hp_noise * (-t / 0.04).exp() * 0.65, t < 0.15),
            Drum::Cymbal => (hp_noise * (-t / 0.28).exp() * 0.55, t < 0.85),
            Drum::Tom => {
                self.phase += step(self.base_freq);
                (self.phase.sin() * (-t / 0.16).exp() + hp_noise * (-t / 0.02).exp() * 0.25, t < 0.45)
            }
        };
        if !alive {
            self.active = false;
        }
        out * self.velocity_gain
    }
}

/// Plucked strings on every channel but 10, a drum kit on channel 10; 24 voices, per-channel gain and pan.
pub struct PluckSynth {
    params: Params,
    rng: Rng,
    voices: Vec<Voice>,
    programs: [u8; CHANNELS],
    bend_ratio: [f64; CHANNELS],
    gain: [f64; CHANNELS],
    pan: [(f64, f64); CHANNELS],
    channel_fx: [Option<TrackFxProcessor>; CHANNELS],
}

fn channel_index(channel: u8) -> usize {
    usize::from(channel).min(CHANNELS - 1)
}

fn bend_to_ratio(value: u16) -> f64 {
    let semitones = (f64::from(value.min(16383)) - f64::from(NO_BEND)) / BEND_UNITS_PER_SEMITONE;
    2.0_f64.powf(semitones / 12.0)
}

fn pan_gains(pan: f32) -> (f64, f64) {
    let angle = ((f64::from(pan.clamp(-1.0, 1.0)) + 1.0) * 0.25) * PI;
    (angle.cos(), angle.sin())
}

impl PluckSynth {
    pub fn new(sample_rate: u32) -> Self {
        let params = Params::new(sample_rate);
        Self {
            params,
            rng: Rng(0x1357_9BDF),
            voices: (0..MAX_VOICES).map(|_| Voice::new(params.max_delay)).collect(),
            programs: [DEFAULT_PROGRAM; CHANNELS],
            bend_ratio: [1.0; CHANNELS],
            gain: [1.0; CHANNELS],
            pan: [pan_gains(0.0); CHANNELS],
            channel_fx: [const { None }; CHANNELS],
        }
    }

    fn render_dry(&mut self, left: &mut [f32], right: &mut [f32]) {
        let Self { params, rng, voices, bend_ratio, gain, pan, .. } = self;
        for (l, r) in left.iter_mut().zip(right.iter_mut()) {
            let (mut sum_l, mut sum_r) = (0.0, 0.0);
            for v in voices.iter_mut().filter(|v| v.active) {
                let ratio = bend_ratio.get(v.channel).copied().unwrap_or(1.0);
                let sample = v.next_sample(params, rng, ratio) * gain.get(v.channel).copied().unwrap_or(1.0);
                let (pl, pr) = pan.get(v.channel).copied().unwrap_or((1.0, 1.0));
                sum_l += sample * pl;
                sum_r += sample * pr;
            }
            *l += (sum_l * LIMITER_DRIVE).tanh() as f32;
            *r += (sum_r * LIMITER_DRIVE).tanh() as f32;
        }
    }

    fn render_with_fx(&mut self, left: &mut [f32], right: &mut [f32]) {
        let Self { params, rng, voices, bend_ratio, gain, pan, channel_fx, .. } = self;
        for (l, r) in left.iter_mut().zip(right.iter_mut()) {
            let mut fx_sum = [(0.0_f64, 0.0_f64); CHANNELS];
            let (mut sum_l, mut sum_r) = (0.0, 0.0);
            for v in voices.iter_mut().filter(|v| v.active) {
                let ratio = bend_ratio.get(v.channel).copied().unwrap_or(1.0);
                let sample = v.next_sample(params, rng, ratio) * gain.get(v.channel).copied().unwrap_or(1.0);
                let (pl, pr) = pan.get(v.channel).copied().unwrap_or((1.0, 1.0));
                if channel_fx.get(v.channel).is_some_and(Option::is_some)
                    && let Some(slot) = fx_sum.get_mut(v.channel)
                {
                    slot.0 += sample * pl;
                    slot.1 += sample * pr;
                } else {
                    sum_l += sample * pl;
                    sum_r += sample * pr;
                }
            }
            for (proc, &(fl, fr)) in channel_fx.iter_mut().zip(&fx_sum) {
                if let Some(proc) = proc {
                    let (out_l, out_r) = proc.process_frame(fl as f32, fr as f32);
                    sum_l += f64::from(out_l);
                    sum_r += f64::from(out_r);
                }
            }
            *l += (sum_l * LIMITER_DRIVE).tanh() as f32;
            *r += (sum_r * LIMITER_DRIVE).tanh() as f32;
        }
    }

    /// A free voice, else the oldest one (releasing voices go first).
    fn allocate(&self) -> usize {
        if let Some(free) = self.voices.iter().position(|v| !v.active) {
            return free;
        }
        let mut oldest = 0;
        for (i, c) in self.voices.iter().enumerate().skip(1) {
            let Some(o) = self.voices.get(oldest) else { break };
            if (c.releasing && !o.releasing) || (c.releasing == o.releasing && c.age > o.age) {
                oldest = i;
            }
        }
        oldest
    }
}

impl Synth for PluckSynth {
    fn note_on(&mut self, channel: u8, key: u8, velocity: u8) {
        if velocity == 0 {
            self.note_off(channel, key);
            return;
        }
        let ch = channel_index(channel);
        if self.gain.get(ch).is_none_or(|&g| g <= 0.0) {
            return;
        }
        let program = self.programs.get(ch).copied().unwrap_or(DEFAULT_PROGRAM);
        let idx = self.allocate();
        let (params, key, velocity) = (self.params, key.min(127), velocity.min(127));
        let Self { voices, rng, .. } = self;
        if let Some(voice) = voices.get_mut(idx) {
            voice.start(&params, rng, ch, key, velocity, program);
        }
    }

    fn note_off(&mut self, channel: u8, key: u8) {
        let ch = channel_index(channel);
        if ch == usize::from(PERCUSSION_CHANNEL) {
            return;
        }
        let key = key.min(127);
        for v in self.voices.iter_mut().filter(|v| v.active && !v.releasing && v.channel == ch && v.key == key) {
            v.releasing = true;
            v.release_n = 0;
        }
    }

    fn program_change(&mut self, channel: u8, program: u8) {
        if let Some(slot) = self.programs.get_mut(usize::from(channel)) {
            *slot = program.min(127);
        }
    }

    fn pitch_bend(&mut self, channel: u8, value: u16) {
        if let Some(slot) = self.bend_ratio.get_mut(usize::from(channel)) {
            *slot = bend_to_ratio(value);
        }
    }

    fn set_channel_mix(&mut self, channel: u8, gain: f32, pan: f32) {
        let ch = usize::from(channel);
        if let (Some(g), Some(p)) = (self.gain.get_mut(ch), self.pan.get_mut(ch)) {
            *g = if gain.is_finite() { f64::from(gain.clamp(0.0, MAX_CHANNEL_GAIN)) } else { 0.0 };
            *p = pan_gains(if pan.is_finite() { pan } else { 0.0 });
        }
    }

    fn set_channel_fx(&mut self, channel: u8, fx: &TrackFx) {
        if let Some(slot) = self.channel_fx.get_mut(usize::from(channel)) {
            *slot = build_channel_fx(fx, self.params.rate as u32);
        }
    }

    fn all_notes_off(&mut self) {
        for v in &mut self.voices {
            v.active = false;
        }
        self.bend_ratio = [1.0; CHANNELS];
    }

    fn render(&mut self, left: &mut [f32], right: &mut [f32]) {
        if self.channel_fx.iter().all(Option::is_none) {
            self.render_dry(left, right);
        } else {
            self.render_with_fx(left, right);
        }
    }
}
