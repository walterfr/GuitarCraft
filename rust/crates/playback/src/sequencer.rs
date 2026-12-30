//! The 960 PPQ sequencer (`ScoreSequencer.kt`), the playback helpers of `PlaybackFeatures.kt` and `TrackMixState.kt`.

use std::collections::{BTreeMap, BTreeSet, HashSet};

use guitarcraft_model::{BarDirection, Beat, BendPoint, MasterBar, Note, Score, Track, TrackFx};

pub const PPQ: i32 = 960;

/// Kotlin's `Double.roundToLong`/`roundToInt`: halves round up (`Math.round`), not away from zero.
fn round_half_up(x: f64) -> f64 {
    let floor = x.floor();
    if x - floor >= 0.5 { floor + 1.0 } else { floor }
}

pub(crate) fn round_long(x: f64) -> i64 {
    round_half_up(x) as i64
}

pub(crate) fn round_int(x: f64) -> i32 {
    round_half_up(x) as i32
}

/// Where in the score an event comes from (0-based master bar and beat of voice 1).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Pos {
    bar_index: i32,
    beat_index: i32,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum MidiEvent {
    ProgramChange { tick: i64, bar_index: i32, beat_index: i32, channel: i32, program: i32, track_index: i32 },
    NoteOn { tick: i64, bar_index: i32, beat_index: i32, channel: i32, pitch: i32, velocity: i32, track_index: i32 },
    NoteOff { tick: i64, bar_index: i32, beat_index: i32, channel: i32, pitch: i32, track_index: i32 },
    PitchBend { tick: i64, bar_index: i32, beat_index: i32, channel: i32, value: i32, track_index: i32 },
    BeatMarker { tick: i64, bar_index: i32, beat_index: i32 },
    TempoChange { tick: i64, bar_index: i32, beat_index: i32, tempo_bpm: i32 },
}

impl MidiEvent {
    pub fn tick(&self) -> i64 {
        match *self {
            Self::ProgramChange { tick, .. }
            | Self::NoteOn { tick, .. }
            | Self::NoteOff { tick, .. }
            | Self::PitchBend { tick, .. }
            | Self::BeatMarker { tick, .. }
            | Self::TempoChange { tick, .. } => tick,
        }
    }

    pub fn bar_index(&self) -> i32 {
        match *self {
            Self::ProgramChange { bar_index, .. }
            | Self::NoteOn { bar_index, .. }
            | Self::NoteOff { bar_index, .. }
            | Self::PitchBend { bar_index, .. }
            | Self::BeatMarker { bar_index, .. }
            | Self::TempoChange { bar_index, .. } => bar_index,
        }
    }

    pub fn beat_index(&self) -> i32 {
        match *self {
            Self::ProgramChange { beat_index, .. }
            | Self::NoteOn { beat_index, .. }
            | Self::NoteOff { beat_index, .. }
            | Self::PitchBend { beat_index, .. }
            | Self::BeatMarker { beat_index, .. }
            | Self::TempoChange { beat_index, .. } => beat_index,
        }
    }

    /// Order among events at the same tick.
    fn priority(&self) -> u8 {
        match self {
            Self::ProgramChange { .. } => 0,
            Self::TempoChange { .. } => 1,
            Self::NoteOff { .. } => 2,
            Self::PitchBend { .. } => 3,
            Self::NoteOn { .. } => 4,
            Self::BeatMarker { .. } => 5,
        }
    }
}

fn note_on(tick: i64, pos: Pos, channel: i32, pitch: i32, velocity: i32, track_index: i32) -> MidiEvent {
    MidiEvent::NoteOn { tick, bar_index: pos.bar_index, beat_index: pos.beat_index, channel, pitch, velocity, track_index }
}

fn note_off(tick: i64, pos: Pos, channel: i32, pitch: i32, track_index: i32) -> MidiEvent {
    MidiEvent::NoteOff { tick, bar_index: pos.bar_index, beat_index: pos.beat_index, channel, pitch, track_index }
}

fn pitch_bend(tick: i64, pos: Pos, channel: i32, value: i32, track_index: i32) -> MidiEvent {
    MidiEvent::PitchBend { tick, bar_index: pos.bar_index, beat_index: pos.beat_index, channel, value, track_index }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct BarTickRange {
    pub bar_index: i32,
    pub start_tick: i64,
    pub end_tick: i64,
}

#[derive(Clone, Debug, PartialEq)]
pub struct SequencedScore {
    pub tempo_bpm: i32,
    pub ppq: i32,
    pub total_ticks: i64,
    pub events: Vec<MidiEvent>,
    pub bar_tick_ranges: Vec<BarTickRange>,
    /// Non-bypass per-track effects by track index.
    pub track_fx: BTreeMap<i32, TrackFx>,
}

impl SequencedScore {
    /// The tick of a beat: its marker, else the bar's last marker for a later beat, else the bar start, else 0.
    pub fn tick_for_position(&self, bar_index: i32, beat_index: i32) -> i64 {
        let markers = || self.events.iter().filter(move |e| matches!(e, MidiEvent::BeatMarker { .. }) && e.bar_index() == bar_index);
        if let Some(exact) = markers().find(|e| e.beat_index() == beat_index) {
            return exact.tick();
        }
        if beat_index > 0
            && let Some(last) = markers().next_back()
        {
            return last.tick();
        }
        self.bar_tick_ranges.iter().find(|r| r.bar_index == bar_index).map_or(0, |r| r.start_tick)
    }

    /// First start and last end of the played bars from `start_bar` to `end_bar` (either order); `None` when none plays.
    pub fn tick_range_for_bars(&self, start_bar: i32, end_bar: i32) -> Option<(i64, i64)> {
        let ranges = &self.bar_tick_ranges;
        let (lo, hi) = (start_bar.min(end_bar), start_bar.max(end_bar));
        let first = ranges.iter().position(|r| (lo..=hi).contains(&r.bar_index))?;
        let start_tick = ranges[first].start_tick;
        let mut end_tick = ranges[first].end_tick;
        let mut i = first + 1;
        while let Some(range) = ranges.get(i) {
            if !(lo..=hi).contains(&range.bar_index) {
                break;
            }
            end_tick = range.end_tick;
            if range.bar_index == hi {
                break;
            }
            i += 1;
        }
        if ranges.get(i).map(|r| r.bar_index) != Some(hi)
            && hi > lo
            && let Some(hi_after) = ranges[first..].iter().find(|r| r.bar_index == hi)
        {
            end_tick = hi_after.end_tick;
        }
        Some((start_tick, end_tick))
    }
}

#[derive(Clone, Copy, PartialEq, Eq)]
struct NoteKey {
    track_index: i32,
    voice_index: usize,
    string: i32,
}

struct ActiveNote {
    channel: i32,
    pitch: i32,
    track_index: i32,
    end_tick: i64,
    end_pos: Pos,
    has_bend: bool,
}

/// What a beat's notes need to know about where they sit.
struct BeatCtx<'a> {
    track: &'a Track,
    channel: i32,
    voice_index: usize,
    pos: Pos,
    start_tick: i64,
    ticks: i64,
}

/// One voice of one track in one bar.
struct VoiceCtx<'a> {
    track: &'a Track,
    channel: i32,
    voice_index: usize,
    mb_index: usize,
    bar_start_tick: i64,
}

/// How far the voices of a bar reach, relative to its start.
#[derive(Default)]
struct BarExtent {
    max_non_rest: i64,
    max_total: i64,
}

struct Sequencer<'a> {
    score: &'a Score,
    channels: Vec<i32>,
    events: Vec<MidiEvent>,
    /// In the order the notes started (the map of the Kotlin sequencer is a `LinkedHashMap`); few at a time.
    active: Vec<(NoteKey, ActiveNote)>,
    tempo_ticks: HashSet<i64>,
}

pub fn sequence(score: &Score) -> SequencedScore {
    let tempo_bpm = score.tempo.max(1);
    if score.master_bars.is_empty() {
        return SequencedScore { tempo_bpm, ppq: PPQ, total_ticks: 0, events: Vec::new(), bar_tick_ranges: Vec::new(), track_fx: BTreeMap::new() };
    }
    let mut seq = Sequencer {
        score,
        channels: score.tracks.iter().map(resolve_midi_channel).collect(),
        events: Vec::new(),
        active: Vec::new(),
        tempo_ticks: HashSet::new(),
    };
    for (track, &channel) in score.tracks.iter().zip(&seq.channels) {
        let program = resolve_program(score, track);
        seq.events.push(MidiEvent::ProgramChange { tick: 0, bar_index: 0, beat_index: 0, channel, program, track_index: track.index });
    }
    let mut current_tick = 0i64;
    let mut bar_tick_ranges = Vec::new();
    for mb_index in expand_play_order(&score.master_bars) {
        let bar_ticks = seq.sequence_bar(mb_index, current_tick);
        bar_tick_ranges.push(BarTickRange { bar_index: mb_index as i32, start_tick: current_tick, end_tick: current_tick + bar_ticks });
        current_tick += bar_ticks;
    }
    for (_, active) in std::mem::take(&mut seq.active) {
        seq.emit_note_end(&active);
    }
    let mut events = seq.events;
    events.sort_by_key(|e| (e.tick(), e.priority()));
    let total_ticks = current_tick.max(events.iter().map(MidiEvent::tick).max().unwrap_or(0));
    SequencedScore { tempo_bpm, ppq: PPQ, total_ticks, events, bar_tick_ranges, track_fx: track_fx(score) }
}

/// The effects of every track that has any, by track index.
pub fn track_fx(score: &Score) -> BTreeMap<i32, TrackFx> {
    score.tracks.iter().filter(|t| !is_bypass(&t.fx)).map(|t| (t.index, t.fx)).collect()
}

fn is_bypass(fx: &TrackFx) -> bool {
    *fx == TrackFx::default()
}

impl Sequencer<'_> {
    /// Emits the bar's notes and markers; returns its length in ticks.
    fn sequence_bar(&mut self, mb_index: usize, bar_start_tick: i64) -> i64 {
        let score = self.score;
        let master_bar = &score.master_bars[mb_index];
        let mut extent = BarExtent::default();
        for (track, &channel) in score.tracks.iter().zip(&self.channels.clone()) {
            let Some(bar) = find_bar(track, mb_index) else { continue };
            for (voice_index, voice) in bar.voices.iter().enumerate() {
                self.sequence_voice(&VoiceCtx { track, channel, voice_index, mb_index, bar_start_tick }, &voice.beats, &mut extent);
            }
        }
        self.emit_beat_markers(mb_index, bar_start_tick);
        if has_flexible_length(master_bar) && extent.max_total > 0 {
            extent.max_total
        } else {
            nominal_bar_ticks(master_bar).max(extent.max_non_rest)
        }
    }

    fn sequence_voice(&mut self, vc: &VoiceCtx, beats: &[Beat], extent: &mut BarExtent) {
        let mut voice_tick = vc.bar_start_tick;
        let mut non_rest_end = 0i64;
        for (beat_index, beat) in beats.iter().enumerate() {
            let ctx = BeatCtx {
                track: vc.track,
                channel: vc.channel,
                voice_index: vc.voice_index,
                pos: Pos { bar_index: vc.mb_index as i32, beat_index: beat_index as i32 },
                start_tick: voice_tick,
                ticks: compute_beat_ticks(beat),
            };
            if let Some(tempo) = beat.automation.and_then(|a| a.tempo_bpm)
                && self.tempo_ticks.insert(ctx.start_tick)
            {
                let tempo_bpm = tempo.clamp(20, 400);
                self.events.push(MidiEvent::TempoChange {
                    tick: ctx.start_tick,
                    bar_index: ctx.pos.bar_index,
                    beat_index: ctx.pos.beat_index,
                    tempo_bpm,
                });
            }
            if beat.is_rest {
                self.flush_voice_notes(vc.track.index, vc.voice_index, ctx.start_tick);
            } else if !beat.is_empty {
                self.sequence_beat(&ctx, beat);
                non_rest_end = non_rest_end.max(ctx.start_tick - vc.bar_start_tick + ctx.ticks);
            }
            voice_tick += ctx.ticks;
        }
        extent.max_total = extent.max_total.max(voice_tick - vc.bar_start_tick);
        extent.max_non_rest = extent.max_non_rest.max(non_rest_end);
    }

    fn sequence_beat(&mut self, ctx: &BeatCtx, beat: &Beat) {
        for note in &beat.notes {
            self.process_note(ctx, beat, note);
        }
        if !beat.effects.tremolo_bar.is_empty() && beat.notes.iter().all(|n| n.effects.bend_points.is_empty()) {
            self.emit_tremolo_bar_ramp(&beat.effects.tremolo_bar, ctx);
        }
    }

    fn process_note(&mut self, ctx: &BeatCtx, beat: &Beat, note: &Note) {
        let track = ctx.track;
        let Some(pitch) = compute_midi_pitch(track, note) else { return };
        let gate_ticks = compute_gate_ticks(ctx.ticks, note);
        let note_end_tick = ctx.start_tick + gate_ticks;
        let key = NoteKey { track_index: track.index, voice_index: ctx.voice_index, string: note.string };
        if note.is_tied {
            self.extend_tied_note(ctx, note, key, note_end_tick, gate_ticks);
            return;
        }
        if let Some(mut existing) = self.remove_active(key) {
            existing.end_tick = existing.end_tick.min(ctx.start_tick);
            self.emit_note_end(&existing);
        }
        let velocity = compute_velocity(beat, note);
        let main_on_tick = self.emit_grace_note(ctx, note, velocity, note_end_tick);
        self.events.push(note_on(main_on_tick, ctx.pos, ctx.channel, pitch, velocity, track.index));
        let has_bend = !note.effects.bend_points.is_empty();
        if has_bend {
            let gate = (note_end_tick - main_on_tick).max(1);
            self.emit_bend_ramp(&note.effects.bend_points, main_on_tick, gate, ctx.pos, ctx.channel, track.index);
        }
        let active = ActiveNote { channel: ctx.channel, pitch, track_index: track.index, end_tick: note_end_tick, end_pos: ctx.pos, has_bend };
        self.active.push((key, active));
    }

    /// A tied note lengthens the note already sounding on its string (and does nothing when none is).
    fn extend_tied_note(&mut self, ctx: &BeatCtx, note: &Note, key: NoteKey, note_end_tick: i64, gate_ticks: i64) {
        let Some(slot) = self.active.iter().position(|(k, _)| *k == key) else { return };
        let active = &mut self.active[slot].1;
        active.end_tick = active.end_tick.max(note_end_tick);
        active.end_pos = ctx.pos;
        let channel = active.channel;
        if !note.effects.bend_points.is_empty() {
            self.emit_bend_ramp(&note.effects.bend_points, ctx.start_tick, gate_ticks, ctx.pos, channel, ctx.track.index);
            self.active[slot].1.has_bend = true;
        }
    }

    /// Emits the grace note of `note`, if it has a playable one; returns when the main note starts.
    fn emit_grace_note(&mut self, ctx: &BeatCtx, note: &Note, velocity: i32, note_end_tick: i64) -> i64 {
        let track = ctx.track;
        let start = ctx.start_tick;
        let Some(grace) = note.effects.grace_note else { return start };
        if track.is_percussion || note.is_dead || !usize::try_from(note.string).is_ok_and(|s| (1..=track.strings.len()).contains(&s)) {
            return start;
        }
        let grace_ticks = (ctx.ticks / 4).clamp(30, 120);
        let base = track.strings[(note.string - 1) as usize];
        let pitch = base.wrapping_add(track.capo).wrapping_add(grace.fret).clamp(0, 127);
        let (on_tick, off_tick, main_tick) = if grace.on_beat || start == 0 {
            (start, start + grace_ticks, start + grace_ticks.min((note_end_tick - start - 1).max(0)))
        } else {
            ((start - grace_ticks).max(0), start, start)
        };
        self.events.push(note_on(on_tick, ctx.pos, ctx.channel, pitch, velocity, track.index));
        self.events.push(note_off(off_tick, ctx.pos, ctx.channel, pitch, track.index));
        main_tick
    }

    fn remove_active(&mut self, key: NoteKey) -> Option<ActiveNote> {
        let slot = self.active.iter().position(|(k, _)| *k == key)?;
        Some(self.active.remove(slot).1)
    }

    /// Ends the notes still sounding in a voice at `before_tick` at the latest (a rest).
    fn flush_voice_notes(&mut self, track_index: i32, voice_index: usize, before_tick: i64) {
        let (matching, rest): (Vec<_>, Vec<_>) =
            std::mem::take(&mut self.active).into_iter().partition(|(k, _)| k.track_index == track_index && k.voice_index == voice_index);
        self.active = rest;
        for (_, mut active) in matching {
            active.end_tick = active.end_tick.min(before_tick);
            self.emit_note_end(&active);
        }
    }

    fn emit_note_end(&mut self, active: &ActiveNote) {
        let (channel, track_index, end_tick) = (active.channel, active.track_index, active.end_tick);
        self.events.push(note_off(end_tick, active.end_pos, channel, active.pitch, track_index));
        if active.has_bend {
            self.events.push(pitch_bend(end_tick, active.end_pos, channel, 8192, track_index));
        }
    }

    fn emit_tremolo_bar_ramp(&mut self, points: &[BendPoint], ctx: &BeatCtx) {
        let before = self.events.len();
        self.emit_bend_ramp(points, ctx.start_tick, ctx.ticks, ctx.pos, ctx.channel, ctx.track.index);
        let end_tick = ctx.start_tick + ctx.ticks;
        let reset = match self.events.last() {
            Some(&MidiEvent::PitchBend { tick, value, .. }) if self.events.len() > before => tick == end_tick && value == 8192,
            _ => false,
        };
        if !reset {
            self.events.push(pitch_bend(end_tick, ctx.pos, ctx.channel, 8192, ctx.track.index));
        }
    }

    /// Pitch bends from `points` (position 0..60, or 0..100 when any is above 60, over `gate_ticks`), interpolated every 30 ticks
    /// (at most 16 steps) and without repeating a value.
    fn emit_bend_ramp(&mut self, points: &[BendPoint], start_tick: i64, gate_ticks: i64, pos: Pos, channel: i32, track_index: i32) {
        let mut sorted = points.to_vec();
        sorted.sort_by_key(|p| p.position);
        if sorted.is_empty() {
            return;
        }
        let pos_scale = if sorted.iter().any(|p| p.position > 60) { 100.0 } else { 60.0 };
        let mapped: Vec<(i64, i32)> = sorted
            .iter()
            .map(|p| {
                let t = round_long((f64::from(p.position.max(0)) / pos_scale) * gate_ticks as f64).clamp(0, gate_ticks.max(0));
                let b = 8192i32.wrapping_add(round_int(f64::from(p.value) * 2048.0 / 100.0)).clamp(0, 16383);
                (t, b)
            })
            .collect();
        let mut last = (-1i64, -1i32);
        let mut emit = |events: &mut Vec<MidiEvent>, tick: i64, value: i32| {
            if (tick == last.0 && value == last.1) || (value == last.1 && last.0 >= 0) {
                return;
            }
            events.push(pitch_bend(tick, pos, channel, value, track_index));
            last = (tick, value);
        };
        emit(&mut self.events, start_tick + mapped[0].0, mapped[0].1);
        for pair in mapped.windows(2) {
            let ((t0, b0), (t1, b1)) = (pair[0], pair[1]);
            if t1 > t0 && b1 != b0 {
                let steps = ((t1 - t0) / 30).clamp(1, 16) as i32;
                for s in 1..steps {
                    let frac = f64::from(s) / f64::from(steps);
                    let tick = start_tick + t0 + round_long((t1 - t0) as f64 * frac);
                    let bend = b0.wrapping_add(round_int(f64::from(b1 - b0) * frac)).clamp(0, 16383);
                    emit(&mut self.events, tick, bend);
                }
            }
            emit(&mut self.events, start_tick + t1, b1);
        }
    }

    /// One marker per beat of voice 1 of the first track that has notes (else the first track); one at the bar start when none.
    fn emit_beat_markers(&mut self, mb_index: usize, bar_start_tick: i64) {
        let score = self.score;
        let primary =
            score.tracks.iter().find(|t| voice0_beats(t, mb_index).is_some_and(|beats| beats.iter().any(|b| !b.is_empty))).or(score.tracks.first());
        let bar_index = mb_index as i32;
        let Some(beats) = primary.and_then(|t| voice0_beats(t, mb_index)).filter(|beats| !beats.is_empty()) else {
            self.events.push(MidiEvent::BeatMarker { tick: bar_start_tick, bar_index, beat_index: 0 });
            return;
        };
        let mut tick = bar_start_tick;
        for (beat_index, beat) in beats.iter().enumerate() {
            self.events.push(MidiEvent::BeatMarker { tick, bar_index, beat_index: beat_index as i32 });
            tick += compute_beat_ticks(beat);
        }
    }
}

fn voice0_beats(track: &Track, mb_index: usize) -> Option<&Vec<Beat>> {
    find_bar(track, mb_index).and_then(|b| b.voices.first()).map(|v| &v.beats)
}

fn has_flexible_length(master_bar: &MasterBar) -> bool {
    master_bar.is_free_time || master_bar.is_anacrusis
}

/// The master bars in the order they play: repeats, alternate endings, D.C./D.S., coda and fine, each jump taken once.
pub fn expand_play_order(master_bars: &[MasterBar]) -> Vec<usize> {
    let mut walk = PlayOrder {
        bars: master_bars,
        order: Vec::new(),
        repeat_taken: vec![0; master_bars.len()],
        idx: 0,
        repeat_start: 0,
        pass: 1,
        in_alt_ending: false,
        has_jumped: false,
        has_taken_to_coda: false,
        jump_count: 0,
    };
    let max_bars = (master_bars.len() * 8).max(1);
    while walk.idx < master_bars.len() && walk.order.len() < max_bars {
        if !walk.step() {
            break;
        }
    }
    walk.order
}

struct PlayOrder<'a> {
    bars: &'a [MasterBar],
    order: Vec<usize>,
    repeat_taken: Vec<i32>,
    idx: usize,
    repeat_start: usize,
    pass: i32,
    in_alt_ending: bool,
    has_jumped: bool,
    has_taken_to_coda: bool,
    jump_count: usize,
}

impl PlayOrder<'_> {
    /// Visits the bar at `idx`; false when the score ends there (a fine after a jump).
    fn step(&mut self) -> bool {
        let mb = &self.bars[self.idx];
        if mb.alternate_ending_mask != 0 {
            let pass_bit = 1i32 << (self.pass - 1).clamp(0, 30);
            if mb.alternate_ending_mask & pass_bit == 0 {
                self.idx += 1;
                return true;
            }
            self.in_alt_ending = true;
        } else if self.in_alt_ending {
            self.in_alt_ending = false;
            self.pass = 1;
            self.repeat_start = self.idx;
        }
        if mb.is_repeat_start && self.pass == 1 {
            self.repeat_start = self.idx;
        }
        self.order.push(self.idx);
        if self.repeat(mb) {
            return true;
        }
        if self.has_jumped && mb.directions.contains(&BarDirection::Fine) {
            return false;
        }
        if !self.jump_to_coda(mb) && !self.jump(mb) {
            self.idx += 1;
        }
        true
    }

    /// Goes back to the start of the repeat while passes are left; false once the bar's repeat is done.
    fn repeat(&mut self, mb: &MasterBar) -> bool {
        if mb.repeat_count <= 0 {
            return false;
        }
        let total_passes = if mb.repeat_count == 1 { 2 } else { mb.repeat_count };
        if self.repeat_taken[self.idx] < total_passes - 1 {
            self.repeat_taken[self.idx] += 1;
            self.pass += 1;
            self.in_alt_ending = false;
            self.idx = self.repeat_start;
            return true;
        }
        self.pass = 1;
        self.in_alt_ending = false;
        self.repeat_start = self.idx + 1;
        false
    }

    fn jump_to(&mut self, target: usize) {
        self.pass = 1;
        self.in_alt_ending = false;
        self.repeat_start = target;
        self.idx = target;
    }

    fn max_jumps(&self) -> usize {
        (self.bars.len() * 4).max(1)
    }

    fn jump_to_coda(&mut self, mb: &MasterBar) -> bool {
        if !(self.has_jumped && !self.has_taken_to_coda && mb.directions.contains(&BarDirection::ToCoda) && self.jump_count < self.max_jumps()) {
            return false;
        }
        let Some(coda) = self.bars.iter().position(|b| b.directions.contains(&BarDirection::Coda)) else { return false };
        self.has_taken_to_coda = true;
        self.jump_count += 1;
        self.jump_to(coda);
        true
    }

    /// D.C. goes to the first bar, D.S. to the first segno (or the first bar); only the first jump is taken.
    fn jump(&mut self, mb: &MasterBar) -> bool {
        if self.has_jumped || self.jump_count >= self.max_jumps() {
            return false;
        }
        let has = |d: BarDirection| mb.directions.contains(&d);
        let target = if has(BarDirection::Dc) || has(BarDirection::DcAlFine) || has(BarDirection::DcAlCoda) {
            0
        } else if has(BarDirection::Ds) || has(BarDirection::DsAlCoda) || has(BarDirection::DsAlFine) {
            self.bars.iter().position(|b| b.directions.contains(&BarDirection::Segno)).unwrap_or(0)
        } else {
            return false;
        };
        self.has_jumped = true;
        self.jump_count += 1;
        self.jump_to(target);
        true
    }
}

fn resolve_midi_channel(track: &Track) -> i32 {
    if track.is_percussion {
        return 9;
    }
    let candidate = if track.channel >= 1 { (track.channel - 1).clamp(0, 15) } else { (track.index % 15).clamp(0, 14) };
    if candidate == 9 {
        let fallback = (track.index % 15).clamp(0, 14);
        if fallback == 9 { 10 } else { fallback }
    } else {
        candidate
    }
}

/// `list[index]`, `None` when the index is negative or past the end (Kotlin's `getOrNull`).
fn get_or_none<T>(list: &[T], index: i32) -> Option<&T> {
    usize::try_from(index).ok().and_then(|i| list.get(i))
}

fn resolve_program(score: &Score, track: &Track) -> i32 {
    if track.is_percussion {
        return 0;
    }
    let by_channel = get_or_none(&score.midi_channels, track.channel - 1);
    let midi_channel = if score.midi_channels.len() == 64 {
        let port_index = (track.port - 1).max(0) * 16 + (track.channel - 1);
        get_or_none(&score.midi_channels, port_index).or(by_channel)
    } else {
        get_or_none(&score.midi_channels, track.index).or(by_channel)
    };
    midi_channel.map_or(25, |c| c.instrument).clamp(0, 127)
}

/// The notes of `track` (its place in the score) whose beat holds `tick`, in every voice, with `ranges` from [`sequence`].
/// A beat marker cannot tell: it counts the beats of one track, and the others have a rhythm of their own.
pub fn notes_at<'a>(score: &'a Score, ranges: &[BarTickRange], track: usize, tick: i64) -> Vec<&'a Note> {
    let playing = range_at(ranges, tick).filter(|r| tick < r.end_tick);
    let bar = playing.and_then(|r| find_bar(score.tracks.get(track)?, usize::try_from(r.bar_index).ok()?).map(|bar| (bar, r.start_tick)));
    let Some((bar, start)) = bar else { return Vec::new() };
    let beat_of = |beats: &'a [Beat]| {
        let mut end = start;
        beats.iter().find(|beat| {
            end += compute_beat_ticks(beat);
            tick < end
        })
    };
    bar.voices.iter().filter_map(|v| beat_of(&v.beats)).filter(|b| !b.is_rest && !b.is_empty).flat_map(|b| &b.notes).collect()
}

/// The bar at `tick` and the beat of voice 1 of `track` that began last there, both from 0; `None` before the first bar.
pub fn beat_at(score: &Score, ranges: &[BarTickRange], track: usize, tick: i64) -> Option<(i32, i32)> {
    let range = range_at(ranges, tick)?;
    let bar = usize::try_from(range.bar_index).ok()?;
    let mut end = range.start_tick;
    let beats = score.tracks.get(track).and_then(|t| voice0_beats(t, bar)).map_or(&[][..], Vec::as_slice);
    let ended = beats.iter().take_while(|beat| {
        end += compute_beat_ticks(beat);
        end <= tick
    });
    let beat = ended.count().min(beats.len().saturating_sub(1));
    Some((range.bar_index, i32::try_from(beat).ok()?))
}

/// How far into bar `bar` beat `beat` of voice 1 of `track` begins, in ticks.
pub fn beat_offset(score: &Score, track: usize, bar: usize, beat: usize) -> i64 {
    let beats = score.tracks.get(track).and_then(|t| voice0_beats(t, bar));
    beats.map_or(0, |beats| beats.iter().take(beat).map(compute_beat_ticks).sum())
}

fn range_at(ranges: &[BarTickRange], tick: i64) -> Option<&BarTickRange> {
    ranges.get(ranges.partition_point(|r| r.start_tick <= tick).checked_sub(1)?)
}

fn find_bar(track: &Track, master_bar_index: usize) -> Option<&guitarcraft_model::Bar> {
    let wanted = master_bar_index as i32;
    track.bars.get(master_bar_index).filter(|b| b.master_bar_index == wanted).or_else(|| track.bars.iter().find(|b| b.master_bar_index == wanted))
}

fn nominal_bar_ticks(master_bar: &MasterBar) -> i64 {
    let num = i64::from(master_bar.time_signature.numerator.max(1));
    let den = i64::from(master_bar.time_signature.denominator.max(1));
    (i64::from(PPQ) * 4).wrapping_mul(num).wrapping_div(den).max(1)
}

/// The length of a beat in ticks: its duration, dots and tuplet.
pub fn compute_beat_ticks(beat: &Beat) -> i64 {
    let mut ticks = i64::from(PPQ) * 4 / i64::from(beat.duration.denominator().max(1));
    ticks = beat.augment(ticks);
    if let Some(tuplet) = beat.tuplet
        && tuplet.enters > 0
        && tuplet.times > 0
    {
        ticks = ticks.wrapping_mul(i64::from(tuplet.times)) / i64::from(tuplet.enters);
    }
    ticks.max(1)
}

fn compute_midi_pitch(track: &Track, note: &Note) -> Option<i32> {
    if track.is_percussion {
        return Some(note.fret.clamp(0, 127));
    }
    let string = usize::try_from(note.string).ok().filter(|s| (1..=track.strings.len()).contains(s))?;
    Some(track.strings[string - 1].wrapping_add(track.capo).wrapping_add(note.fret).clamp(0, 127))
}

fn compute_gate_ticks(duration_ticks: i64, note: &Note) -> i64 {
    if note.is_dead {
        return duration_ticks.clamp(1, 60);
    }
    if note.effects.staccato {
        return (duration_ticks.wrapping_mul(45) / 100).max(1);
    }
    if note.effects.palm_mute {
        return (duration_ticks.wrapping_mul(55) / 100).max(1);
    }
    duration_ticks.max(1)
}

fn compute_velocity(beat: &Beat, note: &Note) -> i32 {
    let mut vel = f64::from(if note.dynamic > 0 { note.dynamic } else { beat.dynamic });
    if note.effects.accent {
        vel *= 1.15;
    }
    if note.effects.heavy_accent {
        vel *= 1.25;
    }
    if note.is_dead {
        vel *= 0.7;
    }
    if note.is_ghost {
        vel *= 0.6;
    }
    if let Some(volume) = beat.automation.and_then(|a| a.volume) {
        vel *= f64::from(volume.clamp(0, 127) as f32 / 127f32);
    }
    round_int(vel).clamp(1, 127)
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct SpeedTrainerConfig {
    pub enabled: bool,
    pub start_scale: f32,
    pub end_scale: f32,
    pub step_scale: f32,
}

impl Default for SpeedTrainerConfig {
    fn default() -> Self {
        Self { enabled: false, start_scale: 0.6, end_scale: 1.0, step_scale: 0.05 }
    }
}

impl SpeedTrainerConfig {
    /// The next tempo scale of the trainer, up to `end_scale`; `current_scale` itself when it is off.
    pub fn next_scale(&self, current_scale: f32) -> f32 {
        if !self.enabled {
            return current_scale;
        }
        let next = current_scale + self.step_scale;
        if next > self.end_scale { self.end_scale } else { next }
    }
}

/// `mm:ss`, minutes growing past two digits; negative times read as 0.
pub fn format_playback_time(ms: i64) -> String {
    let total_seconds = ms.max(0) / 1000;
    format!("{:02}:{:02}", total_seconds / 60, total_seconds % 60)
}

/// Milliseconds `ticks` last at `tempo_bpm` times `tempo_scale` (at least 0.01).
pub fn ticks_to_ms(ticks: i64, tempo_bpm: i32, ppq: i32, tempo_scale: f32) -> i64 {
    let ticks = ticks.max(0);
    if ticks == 0 {
        return 0;
    }
    let scale = f64::from(tempo_scale);
    let eff_bpm = f64::from(tempo_bpm.max(1)) * if scale < 0.01 { 0.01 } else { scale };
    let safe_ppq = f64::from(ppq.max(1));
    round_long((ticks as f64 / safe_ppq) * (60_000.0 / eff_bpm))
}

/// Which tracks sound, how loud and where: mute, solo, volume and pan per track, then the master over them all.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct TrackMixState {
    pub muted_tracks: BTreeSet<i32>,
    pub solo_tracks: BTreeSet<i32>,
    pub track_volumes: BTreeMap<i32, f32>,
    /// From -1 (left) to 1 (right) of the track's own place.
    pub track_pans: BTreeMap<i32, f32>,
    pub master: MasterMix,
}

/// The volume (0..=1) and the balance (-1 left..=1 right) of everything that sounds.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct MasterMix {
    pub volume: f32,
    pub balance: f32,
}

impl Default for MasterMix {
    fn default() -> Self {
        Self { volume: 1.0, balance: 0.0 }
    }
}

impl MasterMix {
    /// The gain of the left and of the right side: the balance only turns the other side down.
    pub fn gains(&self) -> (f32, f32) {
        let clean = |v: f32, low: f32, neutral: f32| if v.is_finite() { v.clamp(low, 1.0) } else { neutral };
        let (volume, balance) = (clean(self.volume, 0.0, 1.0), clean(self.balance, -1.0, 0.0));
        (volume * (1.0 - balance).min(1.0), volume * (1.0 + balance).min(1.0))
    }
}

impl TrackMixState {
    pub fn effective_gain(&self, track_index: i32) -> f32 {
        if self.muted_tracks.contains(&track_index) || (!self.solo_tracks.is_empty() && !self.solo_tracks.contains(&track_index)) {
            return 0.0;
        }
        self.track_volumes.get(&track_index).copied().unwrap_or(1.0).clamp(0.0, 1.5)
    }

    /// The pan of a track, 0 at its own place.
    pub fn pan(&self, track_index: i32) -> f32 {
        self.track_pans.get(&track_index).copied().filter(|p| p.is_finite()).unwrap_or(0.0).clamp(-1.0, 1.0)
    }

    pub fn is_audible(&self, track_index: i32) -> bool {
        self.effective_gain(track_index) > 0.001
    }
}
