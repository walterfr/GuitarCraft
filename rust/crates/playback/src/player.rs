//! The headless live transport (`ScoreAudioPlayer.android.kt`): a pull-based player that advances a sequenced score by
//! the frames the audio device asks for, driving a [`Synth`] sample-accurately. No threads, no device.

use std::collections::BTreeMap;
use std::f64::consts::PI;
use std::sync::Arc;

use guitarcraft_model::TrackFx;

use crate::sequencer::{BarTickRange, MidiEvent, SequencedScore, SpeedTrainerConfig, TrackMixState, ticks_to_ms};
use crate::synth::Synth;

const CHANNELS: u8 = 16;
/// Slowest and fastest playback, as factors of the written tempo.
pub const MIN_SCALE: f32 = 0.25;
pub const MAX_SCALE: f32 = 3.0;
const COUNT_IN_BEATS: u32 = 4;
const CLICK_SECONDS: f64 = 0.018;
const CLICK_DRIVE: f64 = 0.65;
const DEFAULT_PROGRAM: u8 = 25;
const NO_BEND: u16 = 8192;

/// Where the metronome clicks next: every beat of every played bar, the first one of a bar accented.
#[derive(Debug, Default)]
pub struct MetronomeTickCursor {
    range_idx: Option<usize>,
    beat_in_bar: i64,
    next_tick: Option<i64>,
    next_is_downbeat: bool,
}

impl MetronomeTickCursor {
    pub fn new() -> Self {
        Self::default()
    }

    /// The tick of the next click; `None` when there is none left.
    pub fn next_tick(&self) -> Option<i64> {
        self.next_tick
    }

    pub fn next_is_downbeat(&self) -> bool {
        self.next_is_downbeat
    }

    fn set_none(&mut self) {
        *self = Self::default();
    }

    fn set_bar(&mut self, idx: usize, ranges: &[BarTickRange]) {
        match ranges.get(idx) {
            Some(r) => *self = Self { range_idx: Some(idx), beat_in_bar: 0, next_tick: Some(r.start_tick), next_is_downbeat: true },
            None => self.set_none(),
        }
    }

    /// Points at the first click at or after `from_tick`.
    pub fn reset(&mut self, seq: Option<&SequencedScore>, from_tick: i64) {
        let Some(seq) = seq.filter(|s| !s.bar_tick_ranges.is_empty()) else {
            self.set_none();
            return;
        };
        let ranges = &seq.bar_tick_ranges;
        let ppq = i64::from(seq.ppq.max(1));
        let start = ranges.partition_point(|r| r.end_tick <= from_tick);
        let Some(range) = ranges.get(start) else {
            self.set_none();
            return;
        };
        if from_tick <= range.start_tick {
            self.set_bar(start, ranges);
            return;
        }
        let beat = (from_tick - range.start_tick + ppq - 1) / ppq;
        let tick = range.start_tick + beat * ppq;
        if tick < range.end_tick {
            *self = Self { range_idx: Some(start), beat_in_bar: beat, next_tick: Some(tick), next_is_downbeat: beat == 0 };
        } else {
            self.set_bar(start + 1, ranges);
        }
    }

    /// Moves to the click after the current one.
    pub fn advance(&mut self, seq: &SequencedScore) {
        let ranges = &seq.bar_tick_ranges;
        let Some(idx) = self.range_idx else {
            self.set_none();
            return;
        };
        let Some(range) = ranges.get(idx) else {
            self.set_none();
            return;
        };
        let beat = self.beat_in_bar + 1;
        let tick = range.start_tick + beat * i64::from(seq.ppq.max(1));
        if tick < range.end_tick {
            *self = Self { range_idx: Some(idx), beat_in_bar: beat, next_tick: Some(tick), next_is_downbeat: false };
        } else {
            self.set_bar(idx + 1, ranges);
        }
    }
}

/// The click sound: a short decaying sine, brighter and louder on the downbeat.
fn build_click(rate: f64, freq: f64, amplitude: f64) -> Vec<f32> {
    let count = (rate * CLICK_SECONDS).round() as usize;
    let attack = (rate * 0.0005).max(1.0);
    (0..count)
        .map(|i| {
            let t = i as f64 / rate;
            ((2.0 * PI * freq * t).sin() * (i as f64 / attack).clamp(0.0, 1.0) * (-t / 0.0045).exp() * amplitude) as f32
        })
        .collect()
}

/// A recorded backing track, decoded: two channels (mono repeated) at the file's own rate.
#[derive(Clone, Debug, Default)]
pub struct BackingTrack {
    pub rate: u32,
    pub left: Vec<f32>,
    pub right: Vec<f32>,
}

/// The backing track and where it plays: `pos` is the file frame (negative before its start) of the next output frame.
struct Backing {
    track: Arc<BackingTrack>,
    volume: f32,
    offset_ms: i64,
    pos: f64,
}

/// The click being played: accent or not, and how far into it.
#[derive(Clone, Copy)]
struct Click {
    accent: bool,
    pos: usize,
}

/// The bar of clicks before the music starts.
struct CountIn {
    beats_left: u32,
    beat_idx: u32,
    until_next: f64,
    click: Click,
}

pub struct Player {
    synth: Box<dyn Synth>,
    rate: f64,
    seq: Option<Arc<SequencedScore>>,
    /// Beat markers (tick, bar, beat) for `current_position`.
    markers: Vec<(i64, i32, i32)>,
    /// Tracks heard on each channel, for the mix.
    channel_tracks: [Vec<i32>; CHANNELS as usize],
    cursor: usize,
    /// The tick is `anchor_tick + frames * ticks_per_frame`, so it does not depend on how blocks were cut.
    anchor_tick: f64,
    frames: u64,
    active_bpm: i32,
    tempo_scale: f32,
    playing: bool,
    finished: bool,
    loop_bars: (Option<i32>, Option<i32>),
    loop_ticks: Option<(i64, i64)>,
    mix: TrackMixState,
    count_in_enabled: bool,
    count_in: Option<CountIn>,
    metronome_enabled: bool,
    metronome_sync: bool,
    metronome: MetronomeTickCursor,
    click: Option<Click>,
    accent_click: Vec<f32>,
    normal_click: Vec<f32>,
    trainer: SpeedTrainerConfig,
    trainer_every: u32,
    loops_done: u32,
    backing: Option<Backing>,
}

fn eff_bpm(bpm: i32, scale: f32) -> f64 {
    (f64::from(bpm) * f64::from(scale)).clamp(10.0, 600.0)
}

impl Player {
    pub fn new(synth: Box<dyn Synth>, sample_rate: u32) -> Self {
        let rate = f64::from(sample_rate.max(1));
        Self {
            synth,
            rate,
            seq: None,
            markers: Vec::new(),
            channel_tracks: Default::default(),
            cursor: 0,
            anchor_tick: 0.0,
            frames: 0,
            active_bpm: 120,
            tempo_scale: 1.0,
            playing: false,
            finished: false,
            loop_bars: (None, None),
            loop_ticks: None,
            mix: TrackMixState::default(),
            count_in_enabled: false,
            count_in: None,
            metronome_enabled: false,
            metronome_sync: false,
            metronome: MetronomeTickCursor::new(),
            click: None,
            accent_click: build_click(rate, 1200.0, 0.90),
            normal_click: build_click(rate, 800.0, 0.62),
            trainer: SpeedTrainerConfig::default(),
            trainer_every: 1,
            loops_done: 0,
            backing: None,
        }
    }

    /// Replaces the synthesizer (for example SoundFont instead of the plucked strings); stops the sound.
    pub fn set_synth(&mut self, synth: Box<dyn Synth>) {
        self.synth.all_notes_off();
        self.synth = synth;
        self.apply_mix();
        self.apply_fx();
        let tick = self.tick_f64();
        self.replay_programs(tick as i64);
    }

    // ---- control ----

    /// Loads a score and stops at its start; the loop range and the mix are kept.
    pub fn load(&mut self, seq: SequencedScore) {
        self.stop();
        self.markers = seq
            .events
            .iter()
            .filter_map(|e| if let MidiEvent::BeatMarker { tick, bar_index, beat_index } = *e { Some((tick, bar_index, beat_index)) } else { None })
            .collect();
        self.channel_tracks = Default::default();
        for e in &seq.events {
            if let MidiEvent::NoteOn { channel, track_index, .. } | MidiEvent::ProgramChange { channel, track_index, .. } = *e
                && let Some(list) = usize::try_from(channel).ok().and_then(|c| self.channel_tracks.get_mut(c))
                && !list.contains(&track_index)
            {
                list.push(track_index);
            }
        }
        self.active_bpm = seq.tempo_bpm.max(1);
        self.seq = Some(Arc::new(seq));
        self.loop_ticks = self.compute_loop();
        self.metronome.reset(self.seq.as_deref(), 0);
        self.apply_mix();
        self.apply_fx();
    }

    pub fn play(&mut self) {
        let Some(seq) = self.seq.clone() else { return };
        if self.playing {
            return;
        }
        if seq.events.is_empty() {
            self.finished = true;
            return;
        }
        let valid_loop = self.valid_loop();
        if self.finished || (self.cursor >= seq.events.len() && self.tick_f64() >= seq.total_ticks as f64) {
            self.seek_to_tick(valid_loop.map_or(0, |l| l.0));
        }
        let start = self.tick_f64() as i64;
        self.finished = false;
        self.active_bpm = bpm_at(&seq, start);
        self.reanchor(start as f64);
        self.metronome.reset(Some(&seq), start);
        self.metronome_sync = false;
        self.click = None;
        self.replay_programs(start);
        self.sync_backing(start as f64);
        let at_start = start == 0 || valid_loop.is_some_and(|l| l.0 == start);
        self.count_in = (self.count_in_enabled && at_start).then_some(CountIn {
            beats_left: COUNT_IN_BEATS,
            beat_idx: 0,
            until_next: 0.0,
            click: Click { accent: true, pos: usize::MAX },
        });
        self.playing = true;
    }

    pub fn pause(&mut self) {
        if !self.playing {
            return;
        }
        let tick = self.tick_f64();
        self.playing = false;
        self.count_in = None;
        self.click = None;
        self.reanchor(tick);
        self.synth.all_notes_off();
    }

    pub fn stop(&mut self) {
        self.playing = false;
        self.finished = false;
        self.count_in = None;
        self.click = None;
        self.cursor = 0;
        self.reanchor(0.0);
        self.active_bpm = self.seq.as_ref().map_or(120, |s| s.tempo_bpm.max(1));
        self.metronome.reset(self.seq.as_deref(), 0);
        self.metronome_sync = false;
        self.synth.all_notes_off();
    }

    /// Scales the tempo, 0.25..=3.
    pub fn set_tempo_scale(&mut self, scale: f32) {
        let tick = self.tick_f64();
        self.tempo_scale = if scale.is_finite() { scale.clamp(MIN_SCALE, MAX_SCALE) } else { 1.0 };
        self.reanchor(tick);
        self.sync_backing(tick);
    }

    /// The tempo scale now, which the speed trainer changes at each loop.
    pub fn tempo_scale(&self) -> f32 {
        self.tempo_scale
    }

    pub fn seek_to(&mut self, bar: i32, beat: i32) {
        if let Some(seq) = &self.seq {
            let tick = seq.tick_for_position(bar, beat);
            self.seek_to_tick(tick);
        }
    }

    pub fn seek_to_tick(&mut self, tick: i64) {
        let Some(seq) = self.seq.clone() else { return };
        let target = tick.clamp(0, seq.total_ticks);
        self.finished = false;
        self.count_in = None;
        self.jump_to(&seq, target);
    }

    pub fn current_tick(&self) -> i64 {
        self.tick_f64() as i64
    }

    /// The bar and beat (0-based) of the last beat marker at or before the playhead.
    pub fn current_position(&self) -> (i32, i32) {
        let tick = self.current_tick();
        let n = self.markers.partition_point(|m| m.0 <= tick);
        n.checked_sub(1).and_then(|i| self.markers.get(i)).map_or((0, 0), |m| (m.1, m.2))
    }

    pub fn is_playing(&self) -> bool {
        self.playing
    }

    /// True once the score played to its end, until the next `play`, `seek`, `stop` or `load`.
    pub fn is_finished(&self) -> bool {
        self.finished
    }

    /// Loops the bars `start..=end` (either order); `None` on either side clears it.
    pub fn set_loop_range(&mut self, start_bar: Option<i32>, end_bar: Option<i32>) {
        self.loop_bars = (start_bar, end_bar);
        self.loop_ticks = self.compute_loop();
    }

    pub fn set_mix_state(&mut self, mix: TrackMixState) {
        self.mix = mix;
        self.apply_mix();
    }

    /// Changes the tracks' effects while the score plays on.
    pub fn set_track_fx(&mut self, fx: BTreeMap<i32, TrackFx>) {
        if let Some(seq) = &mut self.seq {
            Arc::make_mut(seq).track_fx = fx;
        }
        self.apply_fx();
    }

    pub fn set_count_in_enabled(&mut self, enabled: bool) {
        self.count_in_enabled = enabled;
    }

    pub fn set_metronome_enabled(&mut self, enabled: bool) {
        if enabled && !self.metronome_enabled {
            self.metronome_sync = true;
        }
        self.metronome_enabled = enabled;
    }

    pub fn set_speed_trainer(&mut self, config: SpeedTrainerConfig) {
        self.trainer = config;
        self.loops_done = 0;
    }

    /// The speed trainer steps once every `loops` passes of the loop (at least 1; the default).
    pub fn set_speed_trainer_every(&mut self, loops: u32) {
        self.trainer_every = loops.max(1);
        self.loops_done = 0;
    }

    /// Plays `track` along with the score (or removes it). It runs at its own speed from the playhead's time, so it is
    /// in step at the point where it was synchronized (play, seek, loop, tempo change) and only while the tempo does not change.
    pub fn set_backing(&mut self, track: Option<Arc<BackingTrack>>) {
        let (volume, offset_ms) = self.backing.as_ref().map_or((0.85, 0), |b| (b.volume, b.offset_ms));
        self.backing = track.map(|track| Backing { track, volume, offset_ms, pos: 0.0 });
        let tick = self.tick_f64();
        self.sync_backing(tick);
    }

    /// The backing track's gain, 0..=1.
    pub fn set_backing_volume(&mut self, volume: f32) {
        if let Some(b) = &mut self.backing {
            b.volume = if volume.is_finite() { volume.clamp(0.0, 1.0) } else { 0.0 };
        }
    }

    /// Moves the backing track `offset_ms` later in the file than the score's time (negative: earlier).
    pub fn set_backing_offset_ms(&mut self, offset_ms: i64) {
        if let Some(b) = &mut self.backing {
            b.offset_ms = offset_ms;
        }
        let tick = self.tick_f64();
        self.sync_backing(tick);
    }

    // ---- state helpers ----

    fn ticks_per_frame(&self) -> f64 {
        let ppq = self.seq.as_ref().map_or(960, |s| s.ppq.max(1));
        eff_bpm(self.active_bpm, self.tempo_scale) / 60.0 * f64::from(ppq) / self.rate
    }

    fn tick_f64(&self) -> f64 {
        self.anchor_tick + self.frames as f64 * self.ticks_per_frame()
    }

    fn reanchor(&mut self, tick: f64) {
        self.anchor_tick = tick;
        self.frames = 0;
    }

    fn compute_loop(&self) -> Option<(i64, i64)> {
        let (Some(a), Some(b)) = self.loop_bars else { return None };
        self.seq.as_ref()?.tick_range_for_bars(a, b)
    }

    fn valid_loop(&self) -> Option<(i64, i64)> {
        self.loop_ticks.filter(|l| l.1 > l.0)
    }

    fn apply_mix(&mut self) {
        for ch in 0..CHANNELS {
            let tracks = self.channel_tracks.get(usize::from(ch));
            let gain = tracks.filter(|t| !t.is_empty()).map_or(1.0, |t| t.iter().map(|&i| self.mix.effective_gain(i)).fold(0.0, f32::max));
            // ponytail: tracks that share a channel share the pan of the first one that sounds.
            let pan = tracks.and_then(|t| t.iter().find(|&&i| self.mix.is_audible(i))).map_or(0.0, |&i| self.mix.pan(i));
            self.synth.set_channel_mix(ch, gain, pan);
        }
    }

    fn apply_fx(&mut self) {
        let neutral = TrackFx::default();
        let seq = self.seq.as_deref();
        for ch in 0..CHANNELS {
            let fx = seq
                .and_then(|s| self.channel_tracks.get(usize::from(ch))?.iter().find_map(|track_idx| s.track_fx.get(track_idx)))
                .unwrap_or(&neutral);
            self.synth.set_channel_fx(ch, fx);
        }
    }

    fn replay_programs(&mut self, up_to_tick: i64) {
        let Some(seq) = self.seq.clone() else { return };
        for ch in 0..CHANNELS {
            self.synth.program_change(ch, DEFAULT_PROGRAM);
        }
        for e in seq.events.iter().take_while(|e| e.tick() <= up_to_tick) {
            if let MidiEvent::ProgramChange { channel, program, .. } = *e
                && let (Ok(c), Ok(p)) = (u8::try_from(channel), u8::try_from(program))
                && c < CHANNELS
            {
                self.synth.program_change(c, p);
            }
        }
    }

    /// Moves the playhead: silences the synth, resets bends and the event and metronome cursors.
    fn jump_to(&mut self, seq: &SequencedScore, tick: i64) {
        self.cursor = seq.events.partition_point(|e| e.tick() < tick);
        self.active_bpm = bpm_at(seq, tick);
        self.reanchor(tick as f64);
        self.metronome.reset(Some(seq), tick);
        self.metronome_sync = false;
        self.click = None;
        self.synth.all_notes_off();
        for ch in 0..CHANNELS {
            self.synth.pitch_bend(ch, NO_BEND);
        }
        self.replay_programs(tick);
        self.sync_backing(tick as f64);
    }

    // ---- rendering ----

    /// Fills `left` and `right` with the next frames (silence when not playing). Never allocates.
    pub fn render(&mut self, left: &mut [f32], right: &mut [f32]) {
        let n = left.len().min(right.len());
        left.fill(0.0);
        right.fill(0.0);
        let mut done = 0;
        while done < n && self.playing {
            let (l, r) = (&mut left[done..n], &mut right[done..n]);
            done += if self.count_in.is_some() { self.render_count_in(l, r) } else { self.render_segment(l, r) };
        }
        let (gain_l, gain_r) = self.mix.master.gains();
        left.iter_mut().for_each(|s| *s *= gain_l);
        right.iter_mut().for_each(|s| *s *= gain_r);
    }

    /// Plays count-in clicks until the block or the count-in ends; returns the frames used.
    fn render_count_in(&mut self, left: &mut [f32], right: &mut [f32]) -> usize {
        let Some(mut ci) = self.count_in.take() else { return 0 };
        let seq_bpm = self.seq.as_ref().map_or(120, |s| s.tempo_bpm);
        let per_beat = self.rate * 60.0 / eff_bpm(seq_bpm, self.tempo_scale);
        let mut used = 0;
        for (l, r) in left.iter_mut().zip(right.iter_mut()) {
            if ci.until_next <= 0.0 {
                if ci.beats_left == 0 {
                    return used;
                }
                ci.click = Click { accent: ci.beat_idx == 0, pos: 0 };
                ci.beat_idx += 1;
                ci.beats_left -= 1;
                ci.until_next += per_beat;
            }
            let s = self.click_sample(&mut ci.click);
            *l += s;
            *r += s;
            ci.until_next -= 1.0;
            used += 1;
        }
        self.count_in = Some(ci);
        used
    }

    fn click_sample(&self, click: &mut Click) -> f32 {
        let buf = if click.accent { &self.accent_click } else { &self.normal_click };
        let Some(&v) = buf.get(click.pos) else { return 0.0 };
        click.pos += 1;
        (f64::from(v) * CLICK_DRIVE).tanh() as f32
    }

    /// Renders up to the next point where something happens; returns the frames used (0 only when playback ended).
    fn render_segment(&mut self, left: &mut [f32], right: &mut [f32]) -> usize {
        let Some(seq) = self.seq.clone() else {
            self.playing = false;
            return 0;
        };
        self.service(&seq);
        if !self.playing {
            return 0;
        }
        let frames = self.frames_until_boundary(&seq).min(left.len());
        let (l, r) = (&mut left[..frames], &mut right[..frames]);
        self.synth.render(l, r);
        if self.metronome_enabled {
            self.mix_metronome(l, r);
        }
        self.mix_backing(l, r);
        self.frames += frames as u64;
        frames
    }

    /// Puts the backing track's file position where the score's time `tick` is.
    fn sync_backing(&mut self, tick: f64) {
        let Some(seq) = self.seq.as_ref() else { return };
        let ms = ticks_to_ms(tick as i64, seq.tempo_bpm, seq.ppq, self.tempo_scale);
        if let Some(b) = &mut self.backing {
            b.pos = (ms + b.offset_ms) as f64 / 1000.0 * f64::from(b.track.rate);
        }
    }

    fn mix_backing(&mut self, left: &mut [f32], right: &mut [f32]) {
        let Some(b) = &mut self.backing else { return };
        let step = f64::from(b.track.rate) / self.rate;
        let (bl, br) = (&b.track.left, &b.track.right);
        for (l, r) in left.iter_mut().zip(right.iter_mut()) {
            if b.pos >= 0.0 {
                let i = b.pos as usize;
                let frac = (b.pos - i as f64) as f32;
                if let (Some(&l0), Some(&l1), Some(&r0), Some(&r1)) = (bl.get(i), bl.get(i + 1), br.get(i), br.get(i + 1)) {
                    *l += (l0 + (l1 - l0) * frac) * b.volume;
                    *r += (r0 + (r1 - r0) * frac) * b.volume;
                }
            }
            b.pos += step;
        }
    }

    fn mix_metronome(&mut self, left: &mut [f32], right: &mut [f32]) {
        let Some(mut click) = self.click else { return };
        for (l, r) in left.iter_mut().zip(right.iter_mut()) {
            if click.pos >= self.accent_click.len().max(self.normal_click.len()) {
                break;
            }
            let s = self.click_sample(&mut click);
            *l += s;
            *r += s;
        }
        self.click = Some(click);
    }

    /// What is due at the playhead: loop wrap, events, metronome clicks, the end of the score.
    fn service(&mut self, seq: &SequencedScore) {
        let mut tick = self.tick_f64();
        let loop_ticks = self.valid_loop();
        if let Some((start, end)) = loop_ticks
            && tick >= end as f64
        {
            self.jump_to(seq, start);
            self.speed_trainer_step();
            tick = start as f64;
        }
        let limit = loop_ticks.map_or(i64::MAX, |l| l.1);
        let now = tick as i64;
        self.dispatch_due(seq, now, limit);
        self.metronome_due(seq, now, limit);
        if loop_ticks.is_none() && self.cursor >= seq.events.len() && self.tick_f64() >= seq.total_ticks as f64 {
            self.finish();
        }
    }

    fn speed_trainer_step(&mut self) {
        if self.trainer.enabled {
            self.loops_done += 1;
            if self.loops_done < self.trainer_every {
                return;
            }
            self.loops_done = 0;
            let next = self.trainer.next_scale(self.tempo_scale);
            self.tempo_scale = if next.is_finite() { next.clamp(MIN_SCALE, MAX_SCALE) } else { self.tempo_scale };
            let tick = self.tick_f64();
            self.reanchor(tick);
            self.sync_backing(tick);
        }
    }

    fn dispatch_due(&mut self, seq: &SequencedScore, now: i64, limit: i64) {
        while let Some(ev) = seq.events.get(self.cursor).copied().filter(|e| e.tick() <= now && e.tick() < limit) {
            self.dispatch(ev);
            self.cursor += 1;
        }
    }

    fn dispatch(&mut self, ev: MidiEvent) {
        match ev {
            MidiEvent::ProgramChange { channel, program, .. } => {
                if let (Ok(c), Ok(p)) = (u8::try_from(channel), u8::try_from(program)) {
                    self.synth.program_change(c, p.min(127));
                }
            }
            MidiEvent::NoteOn { channel, pitch, velocity, .. } => {
                let (c, k, v) = (to_u8(channel, CHANNELS - 1), to_u8(pitch, 127), to_u8(velocity, 127));
                if v == 0 { self.synth.note_off(c, k) } else { self.synth.note_on(c, k, v) }
            }
            MidiEvent::NoteOff { channel, pitch, .. } => self.synth.note_off(to_u8(channel, CHANNELS - 1), to_u8(pitch, 127)),
            MidiEvent::PitchBend { channel, value, .. } => {
                self.synth.pitch_bend(to_u8(channel, CHANNELS - 1), u16::try_from(value.clamp(0, 16383)).unwrap_or(NO_BEND));
            }
            MidiEvent::TempoChange { tempo_bpm, .. } => {
                let tick = self.tick_f64();
                self.active_bpm = tempo_bpm.max(1);
                self.reanchor(tick);
            }
            MidiEvent::BeatMarker { .. } => {}
        }
    }

    fn metronome_due(&mut self, seq: &SequencedScore, now: i64, limit: i64) {
        if !self.metronome_enabled {
            return;
        }
        if self.metronome_sync {
            self.metronome.reset(Some(seq), now);
            self.metronome_sync = false;
        }
        while self.metronome.next_tick().is_some_and(|t| t <= now && t < limit) {
            self.click = Some(Click { accent: self.metronome.next_is_downbeat(), pos: 0 });
            self.metronome.advance(seq);
        }
    }

    fn finish(&mut self) {
        self.stop();
        self.finished = true;
    }

    /// Frames from now to the next tick where something is due (at least 1).
    fn frames_until_boundary(&self, seq: &SequencedScore) -> usize {
        let mut target = i64::MAX;
        if let Some(e) = seq.events.get(self.cursor) {
            target = target.min(e.tick());
        }
        match self.valid_loop() {
            Some((_, end)) => target = target.min(end),
            None => target = target.min(seq.total_ticks.max(self.current_tick() + 1)),
        }
        if self.metronome_enabled
            && let Some(t) = self.metronome.next_tick()
        {
            target = target.min(t);
        }
        let tpf = self.ticks_per_frame();
        let needed = ((target as f64 - self.anchor_tick) / tpf).ceil().max(0.0) as u64;
        let mut f = needed;
        while self.anchor_tick + f as f64 * tpf < target as f64 {
            f += 1;
        }
        while f > 0 && self.anchor_tick + (f - 1) as f64 * tpf >= target as f64 {
            f -= 1;
        }
        usize::try_from(f.saturating_sub(self.frames)).unwrap_or(usize::MAX).max(1)
    }
}

fn to_u8(v: i32, max: u8) -> u8 {
    u8::try_from(v.clamp(0, i32::from(max))).unwrap_or(0)
}

/// The tempo in force at `tick`.
fn bpm_at(seq: &SequencedScore, tick: i64) -> i32 {
    let mut bpm = seq.tempo_bpm.max(1);
    for e in seq.events.iter().take_while(|e| e.tick() <= tick) {
        if let MidiEvent::TempoChange { tempo_bpm, .. } = *e {
            bpm = tempo_bpm.max(1);
        }
    }
    bpm
}
