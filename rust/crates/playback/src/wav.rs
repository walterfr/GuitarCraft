//! Offline RIFF/WAVE renderer (`WavAudioRenderer.kt`): Karplus-Strong plucked strings and procedural percussion,
//! mixed per track (mute, solo, volume), run through the per-track effects, soft-clipped and written as 16-bit stereo PCM.

use std::collections::{BTreeMap, BTreeSet};
use std::f64::consts::PI;

use guitarcraft_model::Score;

use crate::fx::TrackFxProcessor;
use crate::sequencer::{MidiEvent, SequencedScore, TrackMixState, round_int, round_long, sequence};

/// The sample rate of the app's export.
pub const DEFAULT_SAMPLE_RATE: i32 = 44100;
const MIN_SAMPLE_RATE: i32 = 8000;
const MAX_SAMPLE_RATE: i32 = 192_000;
const NUM_CHANNELS: i32 = 2;
const BITS_PER_SAMPLE: i32 = 16;
const WAV_HEADER_BYTES: usize = 44;
const TAIL_SECONDS: f64 = 1.0;
const REVERB_EXTRA_TAIL_SECONDS: f64 = 2.0;
const MAX_VOICES: usize = 48;
const TWO_PI: f64 = 2.0 * PI;
const PERCUSSION_CHANNEL: i32 = 9;

/// The score rendered with the sequencer, as a WAV file.
pub fn render_wav(score: &Score, sample_rate: i32, mix: &TrackMixState, tempo_scale: f32) -> Vec<u8> {
    render_wav_sequence(&sequence(score), sample_rate, mix, tempo_scale)
}

/// A sequenced score as a 16-bit stereo WAV file. `sample_rate` is clamped to 8000..=192000 and `tempo_scale` to 0.25..=2.
pub fn render_wav_sequence(seq: &SequencedScore, sample_rate: i32, mix: &TrackMixState, tempo_scale: f32) -> Vec<u8> {
    let rate = sample_rate.clamp(MIN_SAMPLE_RATE, MAX_SAMPLE_RATE);
    let mut events = seq.events.clone();
    events.sort_by_key(|e| (e.tick(), event_priority(e)));
    let timeline = Timeline::new(seq, &events, rate, tempo_scale.clamp(0.25, 2.0));
    let mut synth = Synth::new(rate, pan_map(&events));
    let mut fx: Vec<FxTrack> =
        seq.track_fx.iter().map(|(&track, &f)| FxTrack { track, proc: TrackFxProcessor::new(f, rate as u32), sum: (0.0, 0.0) }).collect();

    let data_size = timeline.total_samples * (NUM_CHANNELS * BITS_PER_SAMPLE / 8) as usize;
    let mut wav = wav_header(rate, data_size);
    wav.reserve(data_size);
    let (gain_left, gain_right) = mix.master.gains();
    let mut cursor = 0;
    for sample_idx in 0..timeline.total_samples {
        while let Some(ev) = events.get(cursor).filter(|_| timeline.event_samples.get(cursor).is_some_and(|&s| s <= sample_idx)) {
            synth.dispatch(ev, mix);
            cursor += 1;
        }
        let (left, right) = synth.mix_frame(mix, &mut fx);
        wav.extend(pcm(left, gain_left).to_le_bytes());
        wav.extend(pcm(right, gain_right).to_le_bytes());
    }
    wav
}

/// A track with effects: its voices are summed here, run through the chain, then added to the dry mix.
struct FxTrack {
    track: i32,
    proc: TrackFxProcessor,
    sum: (f64, f64),
}

/// A sample after the soft clip and the master's `gain`, as the player does.
fn pcm(sum: f64, gain: f32) -> i16 {
    let out = sum.tanh().clamp(-1.0, 1.0) * f64::from(gain);
    round_int(out * 32767.0).clamp(-32768, 32767) as i16
}

fn event_priority(event: &MidiEvent) -> u8 {
    match event {
        MidiEvent::TempoChange { .. } => 0,
        MidiEvent::ProgramChange { .. } => 1,
        MidiEvent::NoteOff { .. } => 2,
        MidiEvent::PitchBend { .. } => 3,
        MidiEvent::NoteOn { .. } => 4,
        MidiEvent::BeatMarker { .. } => 5,
    }
}

/// When each (sorted) event fires, and how long the file is.
struct Timeline {
    event_samples: Vec<usize>,
    total_samples: usize,
}

impl Timeline {
    fn new(seq: &SequencedScore, events: &[MidiEvent], rate: i32, scale: f32) -> Self {
        let ppq = f64::from(seq.ppq.max(1));
        let eff_bpm = |bpm: i32| (f64::from(bpm) * f64::from(scale)).clamp(10.0, 600.0);
        let max_event_tick = events.last().map_or(0, MidiEvent::tick);
        let total_ticks = seq.total_ticks.max(max_event_tick).max(0);

        let mut active_bpm = seq.tempo_bpm.max(1);
        let mut cur_tick = 0_i64;
        let mut cur_sec = 0.0_f64;
        let mut times = Vec::with_capacity(events.len());
        for ev in events {
            let ev_tick = ev.tick().max(cur_tick);
            let delta = ev_tick - cur_tick;
            if delta > 0 {
                cur_sec += delta as f64 / ((eff_bpm(active_bpm) / 60.0) * ppq);
                cur_tick = ev_tick;
            }
            times.push(cur_sec);
            if let MidiEvent::TempoChange { tempo_bpm, .. } = ev {
                active_bpm = (*tempo_bpm).max(1);
            }
        }
        let tail_ticks = (total_ticks - cur_tick).max(0);
        let has_reverb = seq.track_fx.values().any(|f| f.reverb > 0.0);
        let duration = cur_sec
            + (tail_ticks as f64 / ((eff_bpm(active_bpm) / 60.0) * ppq))
            + TAIL_SECONDS
            + if has_reverb { REVERB_EXTRA_TAIL_SECONDS } else { 0.0 };
        let total = round_int(duration * f64::from(rate)).max(rate);
        let last = i64::from(total) - 1;
        let event_samples = times.iter().map(|t| round_long(t * f64::from(rate)).clamp(0, last) as usize).collect();
        Self { event_samples, total_samples: total as usize }
    }
}

fn wav_header(rate: i32, data_size: usize) -> Vec<u8> {
    let block_align = NUM_CHANNELS * (BITS_PER_SAMPLE / 8);
    let data = data_size as i32;
    let mut h = Vec::with_capacity(WAV_HEADER_BYTES);
    h.extend(b"RIFF");
    h.extend((36 + data).to_le_bytes());
    h.extend(b"WAVEfmt ");
    h.extend(16_i32.to_le_bytes());
    h.extend(1_i16.to_le_bytes());
    h.extend((NUM_CHANNELS as i16).to_le_bytes());
    h.extend(rate.to_le_bytes());
    h.extend((rate * block_align).to_le_bytes());
    h.extend((block_align as i16).to_le_bytes());
    h.extend((BITS_PER_SAMPLE as i16).to_le_bytes());
    h.extend(b"data");
    h.extend(data.to_le_bytes());
    h
}

/// Pitched tracks spread evenly from -0.45 to +0.45 in order of track index; a single one stays centred.
fn pan_map(events: &[MidiEvent]) -> BTreeMap<i32, f64> {
    let tracks: BTreeSet<i32> = events
        .iter()
        .filter_map(|ev| match *ev {
            MidiEvent::ProgramChange { channel, track_index, .. } | MidiEvent::NoteOn { channel, track_index, .. }
                if channel != PERCUSSION_CHANNEL =>
            {
                Some(track_index)
            }
            _ => None,
        })
        .collect();
    let denom = tracks.len().saturating_sub(1) as f64;
    tracks.into_iter().enumerate().map(|(i, t)| (t, if denom == 0.0 { 0.0 } else { -0.45 + (0.90 * i as f64) / denom })).collect()
}

/// Kotlin's `XorShiftRng`: 32-bit xorshift, noise in [-1, 1).
struct Rng(u32);

impl Rng {
    fn next_noise(&mut self) -> f64 {
        let mut x = self.0;
        x ^= x << 13;
        x ^= x >> 17;
        x ^= x << 5;
        self.0 = x;
        f64::from(x & 0xFFFF) / 32768.0 - 1.0
    }
}

#[derive(Clone, Copy, PartialEq)]
enum Drum {
    Kick,
    Snare,
    HihatClosed,
    Cymbal,
    Tom,
}

fn classify_drum(pitch: i32) -> Drum {
    match pitch {
        35 | 36 => Drum::Kick,
        38 | 40 => Drum::Snare,
        42 | 44 => Drum::HihatClosed,
        46 | 49 | 51 | 52 | 55 | 57 | 59 => Drum::Cymbal,
        _ => Drum::Tom,
    }
}

struct Voice {
    active: bool,
    is_percussion: bool,
    channel: i32,
    track_index: i32,
    pitch: i32,
    program: i32,
    velocity_gain: f64,
    base_freq: f64,
    phase: f64,
    age_samples: i32,
    releasing: bool,
    release_samples: i32,
    prev_noise: f64,
    drum: Drum,
    pan_left: f64,
    pan_right: f64,
    delay_line: Vec<f32>,
    ks_index: usize,
    ks_prev_sample: f32,
    ks_damping_blend: f32,
    ks_loop_gain: f32,
}

impl Voice {
    fn new(max_delay: usize) -> Self {
        Self {
            active: false,
            is_percussion: false,
            channel: 0,
            track_index: 0,
            pitch: 60,
            program: 25,
            velocity_gain: 0.5,
            base_freq: 440.0,
            phase: 0.0,
            age_samples: 0,
            releasing: false,
            release_samples: 0,
            prev_noise: 0.0,
            drum: Drum::Kick,
            pan_left: std::f64::consts::FRAC_1_SQRT_2,
            pan_right: std::f64::consts::FRAC_1_SQRT_2,
            delay_line: vec![0.0; max_delay],
            ks_index: 0,
            ks_prev_sample: 0.0,
            ks_damping_blend: 0.5,
            ks_loop_gain: 0.996,
        }
    }
}

/// Voice allocation and the state shared by the voices.
struct Synth {
    rate: i32,
    max_delay: usize,
    attack_samples: i32,
    release_samples: i32,
    max_pitched_samples: i32,
    pans: BTreeMap<i32, f64>,
    programs: [i32; 16],
    bends: [i32; 16],
    voices: Vec<Voice>,
    rng: Rng,
}

impl Synth {
    fn new(rate: i32, pans: BTreeMap<i32, f64>) -> Self {
        let max_delay = (2048).max(rate / 20 + 8) as usize;
        Self {
            rate,
            max_delay,
            attack_samples: round_int(f64::from(rate) * 0.003).max(1),
            release_samples: round_int(f64::from(rate) * 0.025).max(1),
            max_pitched_samples: rate * 5,
            pans,
            programs: [25; 16],
            bends: [8192; 16],
            voices: (0..MAX_VOICES).map(|_| Voice::new(max_delay)).collect(),
            rng: Rng(0x1357_9BDF),
        }
    }

    fn dispatch(&mut self, ev: &MidiEvent, mix: &TrackMixState) {
        match *ev {
            MidiEvent::ProgramChange { channel, program, .. } => {
                if let Some(slot) = usize::try_from(channel).ok().and_then(|c| self.programs.get_mut(c)) {
                    *slot = program;
                }
            }
            MidiEvent::PitchBend { channel, value, .. } => {
                if let Some(slot) = usize::try_from(channel).ok().and_then(|c| self.bends.get_mut(c)) {
                    *slot = value;
                }
            }
            MidiEvent::NoteOn { channel, pitch, velocity, track_index, .. } => {
                if velocity <= 0 {
                    self.release(channel, pitch);
                } else if mix.is_audible(track_index) {
                    self.trigger((channel, pitch, velocity), track_index, f64::from(mix.pan(track_index)));
                }
            }
            MidiEvent::NoteOff { channel, pitch, .. } => self.release(channel, pitch),
            MidiEvent::BeatMarker { .. } | MidiEvent::TempoChange { .. } => {}
        }
    }

    fn release(&mut self, channel: i32, pitch: i32) {
        if channel == PERCUSSION_CHANNEL {
            return;
        }
        if let Some(v) = self.voices.iter_mut().find(|v| v.active && !v.releasing && v.channel == channel && v.pitch == pitch) {
            v.releasing = true;
            v.release_samples = 0;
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
            if (c.releasing && !o.releasing) || (c.releasing == o.releasing && c.age_samples > o.age_samples) {
                oldest = i;
            }
        }
        oldest
    }

    fn trigger(&mut self, (channel, pitch, velocity): (i32, i32, i32), track_index: i32, mix_pan: f64) {
        let idx = self.allocate();
        let ch = channel.clamp(0, 15);
        let program = self.programs.get(ch as usize).copied().unwrap_or(25);
        let pan = if ch == PERCUSSION_CHANNEL { None } else { Some(self.pans.get(&track_index).copied().unwrap_or(0.0)) };
        let (rate, max_delay) = (self.rate, self.max_delay);
        let Self { voices, rng, .. } = self;
        let Some(slot) = voices.get_mut(idx) else { return };
        slot.active = true;
        slot.channel = ch;
        slot.track_index = track_index;
        slot.pitch = pitch;
        slot.program = program;
        slot.velocity_gain = (f64::from(velocity) / 127.0) * 0.45;
        slot.phase = 0.0;
        slot.age_samples = 0;
        slot.releasing = false;
        slot.release_samples = 0;
        slot.prev_noise = 0.0;

        let pan = match pan {
            Some(pan) => {
                slot.is_percussion = false;
                slot.base_freq = 440.0 * 2.0_f64.powf(f64::from(pitch - 69) / 12.0);
                init_karplus_strong(slot, rate, max_delay, rng);
                pan
            }
            None => {
                slot.is_percussion = true;
                slot.drum = classify_drum(pitch);
                slot.base_freq = drum_base_freq(slot.drum, pitch);
                drum_pan(slot.drum, pitch)
            }
        };
        let pan_angle = (((pan + mix_pan).clamp(-1.0, 1.0) + 1.0) * 0.25) * PI;
        slot.pan_left = pan_angle.cos();
        slot.pan_right = pan_angle.sin();
    }

    /// One stereo frame: the active voices summed (dry, or per track through its effects) before the soft clip.
    fn mix_frame(&mut self, mix: &TrackMixState, fx: &mut [FxTrack]) -> (f64, f64) {
        let mut left = 0.0_f64;
        let mut right = 0.0_f64;
        for f in fx.iter_mut() {
            f.sum = (0.0, 0.0);
        }
        let Self { rate, max_delay, attack_samples, release_samples, max_pitched_samples, bends, voices, rng, .. } = self;
        for v in voices.iter_mut().filter(|v| v.active) {
            let mono = if v.is_percussion {
                render_percussion(v, *rate, rng)
            } else {
                render_pitched(v, *rate, *max_delay, (*attack_samples, *release_samples, *max_pitched_samples), bends)
            };
            let gain = f64::from(mix.effective_gain(v.track_index));
            if gain > 0.0 {
                let scaled = mono * gain;
                if let Some(f) = fx.iter_mut().find(|f| f.track == v.track_index) {
                    f.sum.0 += scaled * v.pan_left;
                    f.sum.1 += scaled * v.pan_right;
                } else {
                    left += scaled * v.pan_left;
                    right += scaled * v.pan_right;
                }
            }
            v.age_samples += 1;
            if v.releasing {
                v.release_samples += 1;
                if v.release_samples >= *release_samples {
                    v.active = false;
                }
            }
        }
        for f in fx.iter_mut() {
            let (out_l, out_r) = f.proc.process_frame(f.sum.0 as f32, f.sum.1 as f32);
            left += f64::from(out_l);
            right += f64::from(out_r);
        }
        (left, right)
    }
}

fn drum_base_freq(drum: Drum, pitch: i32) -> f64 {
    match drum {
        Drum::Kick => 135.0,
        Drum::Snare => 185.0,
        Drum::Tom => 90.0 + (f64::from((pitch - 41).clamp(0, 12)) * 11.0),
        Drum::HihatClosed | Drum::Cymbal => 0.0,
    }
}

fn drum_pan(drum: Drum, pitch: i32) -> f64 {
    match drum {
        Drum::HihatClosed => 0.25,
        Drum::Cymbal => {
            if pitch == 49 || pitch == 57 {
                -0.35
            } else {
                0.35
            }
        }
        Drum::Tom => f64::from((pitch - 45).clamp(-6, 6)) / 12.0,
        Drum::Kick | Drum::Snare => 0.0,
    }
}

/// Fills the delay line with low-passed noise plus a sine at the fundamental, with the mean removed.
fn init_karplus_strong(slot: &mut Voice, rate: i32, max_delay: usize, rng: &mut Rng) {
    let period = (f64::from(rate) / slot.base_freq).clamp(4.0, (max_delay as i32 - 4) as f64);
    let (lp_coeff, fund_mix, damp_blend): (f32, f32, f32) = match slot.program {
        32..=39 => (0.25, 0.32, 0.85),
        24 => (0.42, 0.20, 0.72),
        29..=30 => (0.78, 0.14, 0.38),
        6 | 7 => (0.82, 0.10, 0.30),
        _ => (0.58, 0.16, 0.52),
    };
    let decay_tau = (2.4 - f64::from(slot.pitch - 36) * 0.018).clamp(0.6, 3.2);
    slot.ks_loop_gain = (-period / (f64::from(rate) * decay_tau)).exp() as f32;
    slot.ks_loop_gain = slot.ks_loop_gain.clamp(0.95, 0.9992);
    slot.ks_damping_blend = damp_blend;
    slot.ks_index = 0;
    slot.ks_prev_sample = 0.0;

    let mut lp = 0.0_f32;
    let mut sum = 0.0_f32;
    for (i, cell) in slot.delay_line.iter_mut().enumerate() {
        let noise = rng.next_noise() as f32;
        lp += lp_coeff * (noise - lp);
        let fund = ((TWO_PI * i as f64) / period).sin() as f32;
        let sample = lp * (1.0 - fund_mix) + fund * fund_mix;
        *cell = sample;
        sum += sample;
    }
    let mean = sum / max_delay as f32;
    for cell in &mut slot.delay_line {
        *cell -= mean;
    }
}

/// One sample of a plucked string; `(attack, release, max_pitched)` are lengths in samples.
fn render_pitched(v: &mut Voice, rate: i32, max_delay: usize, lengths: (i32, i32, i32), bends: &[i32; 16]) -> f64 {
    let (attack_samples, release_samples, max_pitched_samples) = lengths;
    let bend = bends.get(v.channel as usize).copied().unwrap_or(8192);
    let bend_semis = f64::from(bend - 8192) / 2048.0;
    let freq = (v.base_freq * 2.0_f64.powf(bend_semis / 12.0)).max(22.0);
    let delay_samples = ((f64::from(rate) / freq) - 0.5).clamp(2.0, (max_delay as i32 - 2) as f64);

    let mut read_pos = v.ks_index as f64 - delay_samples;
    if read_pos < 0.0 {
        read_pos += max_delay as f64;
    }
    let whole = read_pos as i32;
    let idx0 = whole as usize % max_delay;
    let idx1 = (idx0 + 1) % max_delay;
    let frac = (read_pos - f64::from(whole)) as f32;
    let at = |i: usize| v.delay_line.get(i).copied().unwrap_or(0.0);
    let delayed = at(idx0) * (1.0 - frac) + at(idx1) * frac;

    let two_point = 0.5 * (delayed + v.ks_prev_sample);
    v.ks_prev_sample = delayed;
    let filtered = delayed * (1.0 - v.ks_damping_blend) + two_point * v.ks_damping_blend;
    let loop_gain = if v.releasing { v.ks_loop_gain * 0.96 } else { v.ks_loop_gain };
    if let Some(cell) = v.delay_line.get_mut(v.ks_index) {
        *cell = filtered * loop_gain;
    }
    v.ks_index = (v.ks_index + 1) % max_delay;

    let attack = (f64::from(v.age_samples) / f64::from(attack_samples)).clamp(0.0, 1.0);
    let release_env = if v.releasing { (1.0 - (f64::from(v.release_samples) / f64::from(release_samples))).clamp(0.0, 1.0) } else { 1.0 };
    let mut wave = f64::from(filtered);
    if (29..=30).contains(&v.program) {
        wave = (wave * 2.2).tanh() * 0.72;
    }
    if v.age_samples >= max_pitched_samples {
        v.active = false;
    }
    wave * v.velocity_gain * attack * release_env
}

/// One sample of a drum hit: the synthesis of its kind, ended after a fixed time.
fn render_percussion(v: &mut Voice, rate: i32, rng: &mut Rng) -> f64 {
    let rate = f64::from(rate);
    let t = f64::from(v.age_samples) / rate;
    let noise = rng.next_noise();
    let hp = noise - v.prev_noise;
    v.prev_noise = noise;
    let (out, alive) = match v.drum {
        Drum::Kick => {
            let freq = 48.0 + 88.0 * (-t / 0.03).exp();
            v.phase += (TWO_PI * freq) / rate;
            (v.phase.sin() * (-t / 0.14).exp() * 1.3, t < 0.40)
        }
        Drum::Snare => {
            v.phase += (TWO_PI * v.base_freq) / rate;
            let body = v.phase.sin() * (-t / 0.07).exp();
            let snares = hp * (-t / 0.13).exp();
            (body * 0.6 + snares * 0.75, t < 0.35)
        }
        Drum::HihatClosed => (hp * (-t / 0.04).exp() * 0.65, t < 0.15),
        Drum::Cymbal => (hp * (-t / 0.28).exp() * 0.55, t < 0.85),
        Drum::Tom => {
            v.phase += (TWO_PI * v.base_freq) / rate;
            (v.phase.sin() * (-t / 0.16).exp() + hp * (-t / 0.02).exp() * 0.25, t < 0.45)
        }
    };
    if !alive {
        v.active = false;
    }
    out * v.velocity_gain
}
