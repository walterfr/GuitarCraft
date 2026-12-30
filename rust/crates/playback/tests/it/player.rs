//! The live transport against a recording fake synth: where events land, tempo, pause, seek, loop, count-in,
//! metronome, mix, speed trainer, and independence from the block size.
use std::collections::{BTreeMap, BTreeSet};
use std::sync::{Arc, Mutex};

use guitarcraft_playback::{
    BackingTrack, BarTickRange, MasterMix, MetronomeTickCursor, MidiEvent, PERCUSSION_CHANNEL, PPQ, Player, PluckSynth, SequencedScore,
    SpeedTrainerConfig, Synth, TrackMixState, sequence, ticks_to_ms,
};

use crate::common::{bar, beat, guitar, master_bars, note, whole_note_score};
use guitarcraft_model::{Duration, Score, Track, TrackFx};

const RATE: u32 = 1000;

#[derive(Clone, Debug, PartialEq)]
enum Call {
    On(u8, u8),
    Off(u8, u8),
    Program(u8, u8),
    Bend(u8, u16),
    Mix(u8, f32),
    Fx(u8, TrackFx),
    AllOff,
}

#[derive(Default)]
struct Log {
    frames: u64,
    calls: Vec<(u64, Call)>,
}

struct Fake(Arc<Mutex<Log>>);

impl Fake {
    fn push(&self, call: Call) {
        if let Ok(mut log) = self.0.lock() {
            let at = log.frames;
            log.calls.push((at, call));
        }
    }
}

impl Synth for Fake {
    fn note_on(&mut self, channel: u8, key: u8, _velocity: u8) {
        self.push(Call::On(channel, key));
    }
    fn note_off(&mut self, channel: u8, key: u8) {
        self.push(Call::Off(channel, key));
    }
    fn program_change(&mut self, channel: u8, program: u8) {
        self.push(Call::Program(channel, program));
    }
    fn pitch_bend(&mut self, channel: u8, value: u16) {
        self.push(Call::Bend(channel, value));
    }
    fn set_channel_mix(&mut self, channel: u8, gain: f32, _pan: f32) {
        self.push(Call::Mix(channel, gain));
    }
    fn set_channel_fx(&mut self, channel: u8, fx: &TrackFx) {
        self.push(Call::Fx(channel, *fx));
    }
    fn all_notes_off(&mut self) {
        self.push(Call::AllOff);
    }
    fn render(&mut self, left: &mut [f32], _right: &mut [f32]) {
        if let Ok(mut log) = self.0.lock() {
            log.frames += left.len() as u64;
        }
    }
}

struct Rig {
    player: Player,
    log: Arc<Mutex<Log>>,
}

impl Rig {
    fn new(seq: SequencedScore) -> Self {
        let log = Arc::new(Mutex::new(Log::default()));
        let mut player = Player::new(Box::new(Fake(Arc::clone(&log))), RATE);
        player.load(seq);
        Self { player, log }
    }

    /// Renders `frames` in blocks of `block`; returns the left output.
    fn run(&mut self, frames: usize, block: usize) -> Vec<f32> {
        let mut out = Vec::new();
        let mut left = vec![0.0; block];
        let mut right = vec![0.0; block];
        let mut done = 0;
        while done < frames {
            let n = block.min(frames - done);
            self.player.render(&mut left[..n], &mut right[..n]);
            out.extend_from_slice(&left[..n]);
            done += n;
        }
        out
    }

    fn calls(&self) -> Vec<(u64, Call)> {
        self.log.lock().map(|l| l.calls.clone()).unwrap_or_default()
    }

    fn note_ons(&self) -> Vec<(u64, u8)> {
        self.calls().into_iter().filter_map(|(f, c)| if let Call::On(_, k) = c { Some((f, k)) } else { None }).collect()
    }

    fn clear(&self) {
        if let Ok(mut l) = self.log.lock() {
            l.calls.clear();
        }
    }
}

fn two_bars() -> SequencedScore {
    sequence(&whole_note_score(master_bars(2)))
}

/// 120 bpm at 1000 frames/s: a beat is 500 frames, a bar 2000.
const BAR: u64 = 2000;

fn near(actual: u64, expected: u64) {
    assert!(actual.abs_diff(expected) <= 1, "frame {actual}, expected {expected}");
}

fn peak(x: &[f32]) -> f32 {
    x.iter().fold(0.0, |m, v| m.max(v.abs()))
}

#[test]
fn events_land_at_the_frame_of_their_tick() {
    let seq = two_bars();
    let second_bar = seq.bar_tick_ranges[1].start_tick;
    let mut rig = Rig::new(seq);
    rig.player.play();
    rig.run(3000, 256);
    let ons = rig.note_ons();
    assert_eq!(ons.len(), 2);
    assert_eq!(ons[0], (0, 64));
    let expected = ticks_to_ms(second_bar, 120, PPQ, 1.0) as u64 * u64::from(RATE) / 1000;
    near(ons[1].0, expected);
    assert_eq!(ons[1].1, 65);
}

#[test]
fn tempo_scale_half_doubles_the_frames() {
    let mut rig = Rig::new(two_bars());
    rig.player.set_tempo_scale(0.5);
    rig.player.play();
    rig.run(5000, 256);
    near(rig.note_ons()[1].0, 2 * BAR);
}

#[test]
fn tempo_scale_is_clamped() {
    let mut rig = Rig::new(two_bars());
    rig.player.set_tempo_scale(10.0);
    assert_eq!(rig.player.tempo_scale(), 3.0);
    rig.player.set_tempo_scale(0.0);
    assert_eq!(rig.player.tempo_scale(), 0.25);
}

#[test]
fn a_tempo_change_event_changes_the_pace() {
    let ev = |tick| MidiEvent::NoteOn { tick, bar_index: 0, beat_index: 0, channel: 0, pitch: 60, velocity: 90, track_index: 0 };
    let seq = SequencedScore {
        tempo_bpm: 120,
        ppq: PPQ,
        total_ticks: 3 * 960,
        events: vec![ev(0), MidiEvent::TempoChange { tick: 960, bar_index: 0, beat_index: 1, tempo_bpm: 240 }, ev(1920)],
        bar_tick_ranges: vec![BarTickRange { bar_index: 0, start_tick: 0, end_tick: 3 * 960 }],
        track_fx: BTreeMap::new(),
    };
    let mut rig = Rig::new(seq);
    rig.player.play();
    rig.run(1000, 100);
    let ons = rig.note_ons();
    near(ons[1].0, 500 + 250);
}

#[test]
fn pause_stops_the_clock_and_silences() {
    let mut rig = Rig::new(two_bars());
    rig.player.play();
    rig.run(700, 128);
    rig.player.pause();
    let tick = rig.player.current_tick();
    assert!(tick > 0);
    assert!(!rig.player.is_playing());
    assert_eq!(rig.calls().last().map(|c| c.1.clone()), Some(Call::AllOff));
    let out = rig.run(500, 128);
    assert_eq!(rig.player.current_tick(), tick);
    assert_eq!(peak(&out), 0.0);
    rig.player.play();
    rig.run(100, 100);
    assert!(rig.player.current_tick() > tick);
}

#[test]
fn seek_moves_the_playhead_and_silences_the_synth() {
    let mut rig = Rig::new(two_bars());
    rig.player.play();
    rig.run(100, 100);
    rig.clear();
    rig.player.seek_to(1, 0);
    assert_eq!(rig.player.current_tick(), 3840);
    assert_eq!(rig.player.current_position(), (1, 0));
    assert!(rig.calls().iter().any(|c| c.1 == Call::AllOff));
    rig.clear();
    rig.run(10, 10);
    assert_eq!(rig.note_ons(), vec![(rig.log.lock().map(|l| l.calls[0].0).unwrap_or(0), 65)]);
}

#[test]
fn seek_to_tick_is_clamped() {
    let mut rig = Rig::new(two_bars());
    rig.player.seek_to_tick(-50);
    assert_eq!(rig.player.current_tick(), 0);
    rig.player.seek_to_tick(i64::MAX);
    assert_eq!(rig.player.current_tick(), 7680);
}

#[test]
fn the_position_follows_the_beats() {
    let mut rig = Rig::new(two_bars());
    rig.player.play();
    rig.run(600, 100);
    assert_eq!(rig.player.current_position(), (0, 0));
    rig.run(2000, 100);
    assert_eq!(rig.player.current_position(), (1, 0));
}

#[test]
fn a_loop_wraps_to_its_start_and_keeps_playing() {
    let mut rig = Rig::new(two_bars());
    rig.player.set_loop_range(Some(0), Some(0));
    rig.player.play();
    rig.run(2 * BAR as usize + 100, 100);
    let ons = rig.note_ons();
    assert_eq!(ons.iter().map(|o| o.1).collect::<Vec<_>>(), vec![64, 64, 64]);
    near(ons[1].0, BAR);
    near(ons[2].0, 2 * BAR);
    assert!(rig.player.is_playing());
    assert!(!rig.player.is_finished());
    assert!(rig.player.current_tick() < 3840);
    assert!(rig.calls().iter().filter(|c| c.1 == Call::AllOff).count() >= 2);
}

#[test]
fn playing_to_the_end_finishes_and_rewinds() {
    let mut rig = Rig::new(two_bars());
    rig.player.play();
    rig.run(2 * BAR as usize + 500, 300);
    assert!(rig.player.is_finished());
    assert!(!rig.player.is_playing());
    assert_eq!(rig.player.current_tick(), 0);
    rig.player.play();
    assert!(!rig.player.is_finished());
    rig.clear();
    rig.run(10, 10);
    assert_eq!(rig.note_ons().first().map(|o| o.1), Some(64));
}

fn click_windows(out: &[f32]) -> Vec<f32> {
    (0..out.len() / 500).map(|k| peak(&out[k * 500..k * 500 + 30])).collect()
}

fn silent_between_clicks(out: &[f32]) -> bool {
    (0..out.len() / 500).all(|k| peak(&out[k * 500 + 50..(k + 1) * 500]) == 0.0)
}

#[test]
fn count_in_is_one_bar_of_clicks_before_the_music() {
    let mut rig = Rig::new(two_bars());
    rig.player.set_count_in_enabled(true);
    rig.player.play();
    let out = rig.run(BAR as usize, 128);
    assert!(rig.note_ons().is_empty());
    assert_eq!(rig.player.current_tick(), 0);
    let windows = click_windows(&out[..BAR as usize]);
    assert!(windows.iter().all(|&p| p > 0.1), "{windows:?}");
    assert!(windows[0] > windows[1], "accented first click");
    assert!(silent_between_clicks(&out[..BAR as usize]));
    rig.run(100, 100);
    assert_eq!(rig.note_ons().first(), Some(&(0, 64)));
}

#[test]
fn without_count_in_the_music_starts_at_once() {
    let mut rig = Rig::new(two_bars());
    rig.player.play();
    let out = rig.run(100, 100);
    assert_eq!(rig.note_ons()[0].0, 0);
    assert_eq!(peak(&out), 0.0);
}

#[test]
fn the_metronome_clicks_every_beat_and_accents_the_downbeat() {
    let mut rig = Rig::new(two_bars());
    rig.player.set_metronome_enabled(true);
    rig.player.play();
    let out = rig.run(BAR as usize, 77);
    let windows = click_windows(&out);
    assert_eq!(windows.len(), 4);
    assert!(windows.iter().all(|&p| p > 0.1), "{windows:?}");
    assert!(windows[0] > windows[1] + 0.05, "{windows:?}");
    assert!((windows[1] - windows[2]).abs() < 1e-6 && (windows[2] - windows[3]).abs() < 1e-6);
    assert!(silent_between_clicks(&out));
}

#[test]
fn a_disabled_metronome_is_silent() {
    let mut rig = Rig::new(two_bars());
    rig.player.play();
    assert_eq!(peak(&rig.run(BAR as usize, 100)), 0.0);
}

fn two_track_seq() -> (SequencedScore, u8, u8) {
    let bars = |index| vec![bar(0, vec![beat(Duration::Whole, vec![note(1, index)])])];
    let score = Score {
        tempo: 120,
        master_bars: master_bars(1),
        tracks: vec![Track { channel: 1, ..guitar(0, bars(0)) }, Track { channel: 2, ..guitar(1, bars(1)) }],
        ..Score::default()
    };
    let seq = sequence(&score);
    let channel = |t: i32| {
        seq.events
            .iter()
            .find_map(|e| if let MidiEvent::NoteOn { channel, track_index, .. } = *e { (track_index == t).then_some(channel) } else { None })
    };
    let (a, b) = (channel(0).and_then(|c| u8::try_from(c).ok()).unwrap_or(0), channel(1).and_then(|c| u8::try_from(c).ok()).unwrap_or(0));
    (seq, a, b)
}

fn last_gain(rig: &Rig, channel: u8) -> Option<f32> {
    rig.calls().iter().rev().find_map(|(_, c)| if let Call::Mix(ch, g) = *c { (ch == channel).then_some(g) } else { None })
}

#[test]
fn mute_and_solo_map_to_channel_gain() {
    let (seq, ch0, ch1) = two_track_seq();
    assert_ne!(ch0, ch1);
    let mut rig = Rig::new(seq);
    assert_eq!(last_gain(&rig, ch0), Some(1.0));

    rig.player.set_mix_state(TrackMixState { muted_tracks: BTreeSet::from([0]), ..TrackMixState::default() });
    assert_eq!(last_gain(&rig, ch0), Some(0.0));
    assert_eq!(last_gain(&rig, ch1), Some(1.0));

    rig.player.set_mix_state(TrackMixState { solo_tracks: BTreeSet::from([0]), ..TrackMixState::default() });
    assert_eq!(last_gain(&rig, ch0), Some(1.0));
    assert_eq!(last_gain(&rig, ch1), Some(0.0));

    rig.player.set_mix_state(TrackMixState { track_volumes: BTreeMap::from([(1, 0.5)]), ..TrackMixState::default() });
    assert_eq!(last_gain(&rig, ch1), Some(0.5));
}

/// The loudest left and right sample of the first half second of `score` with `mix`.
fn sides(score: &Score, mix: TrackMixState) -> (f32, f32) {
    let mut player = Player::new(Box::new(PluckSynth::new(8000)), 8000);
    player.load(sequence(score));
    player.set_mix_state(mix);
    player.play();
    let (mut left, mut right) = (vec![0.0; 4000], vec![0.0; 4000]);
    player.render(&mut left, &mut right);
    let peak = |s: &[f32]| s.iter().fold(0.0_f32, |m, v| m.max(v.abs()));
    (peak(&left), peak(&right))
}

#[test]
fn pan_moves_a_track_and_the_master_scales_and_balances_everything() {
    let score = whole_note_score(master_bars(1));
    let (left, right) = sides(&score, TrackMixState { track_pans: BTreeMap::from([(0, -1.0)]), ..TrackMixState::default() });
    assert!(left > 0.0 && right < left * 0.01, "hard left: {left} {right}");
    let master = |volume, balance| sides(&score, TrackMixState { master: MasterMix { volume, balance }, ..TrackMixState::default() });
    let (full, half) = (master(1.0, 0.0), master(0.5, 0.0));
    assert!((half.0 - full.0 / 2.0).abs() < 1e-4 && (half.1 - full.1 / 2.0).abs() < 1e-4, "{full:?} {half:?}");
    let balanced = master(1.0, 1.0);
    assert!(balanced.0 == 0.0 && balanced.1 == full.1, "the balance leaves the side it goes to alone");
    assert_eq!(master(0.0, 0.0), (0.0, 0.0));
}

#[test]
fn effects_change_while_the_score_plays_on() {
    let (seq, ch0, _) = two_track_seq();
    let mut rig = Rig::new(seq);
    rig.player.play();
    rig.run(100, 100);
    let tick = rig.player.current_tick();
    let fx = TrackFx { low_db: 6.0, ..TrackFx::default() };
    rig.player.set_track_fx(BTreeMap::from([(0, fx)]));
    assert!(rig.calls().iter().any(|(_, c)| *c == Call::Fx(ch0, fx)));
    assert!(rig.player.is_playing() && rig.player.current_tick() == tick);
}

#[test]
fn the_mix_survives_loading_another_score() {
    let (seq, ch0, _) = two_track_seq();
    let mut rig = Rig::new(seq.clone());
    rig.player.set_mix_state(TrackMixState { muted_tracks: BTreeSet::from([0]), ..TrackMixState::default() });
    rig.player.load(seq);
    assert_eq!(last_gain(&rig, ch0), Some(0.0));
}

#[test]
fn the_speed_trainer_raises_the_scale_at_each_loop() {
    let mut rig = Rig::new(two_bars());
    rig.player.set_loop_range(Some(0), Some(0));
    rig.player.set_speed_trainer(SpeedTrainerConfig { enabled: true, start_scale: 0.5, end_scale: 1.0, step_scale: 0.25 });
    rig.player.set_tempo_scale(0.5);
    rig.player.play();
    rig.run(2 * BAR as usize - 50, 100);
    assert_eq!(rig.player.tempo_scale(), 0.5);
    rig.run(100, 100);
    assert_eq!(rig.player.tempo_scale(), 0.75);
    rig.run(4000, 100);
    assert_eq!(rig.player.tempo_scale(), 1.0);
    rig.run(4000, 100);
    assert_eq!(rig.player.tempo_scale(), 1.0);
}

#[test]
fn block_size_does_not_change_when_things_happen() {
    let scenario = |block: usize| {
        let mut rig = Rig::new(two_bars());
        rig.player.set_tempo_scale(0.77);
        rig.player.set_metronome_enabled(true);
        rig.player.set_loop_range(Some(0), Some(1));
        rig.player.play();
        let out = rig.run(9000, block);
        (rig.calls(), out)
    };
    let reference = scenario(1);
    assert!(reference.0.len() > 10);
    for block in [64, 4096] {
        assert!(scenario(block) == reference, "block {block}");
    }
}

#[test]
fn metronome_cursor_walks_the_beats_of_each_bar() {
    let seq = two_bars();
    let mut c = MetronomeTickCursor::new();
    c.reset(Some(&seq), 0);
    assert_eq!((c.next_tick(), c.next_is_downbeat()), (Some(0), true));
    c.advance(&seq);
    assert_eq!((c.next_tick(), c.next_is_downbeat()), (Some(960), false));
    c.reset(Some(&seq), 100);
    assert_eq!((c.next_tick(), c.next_is_downbeat()), (Some(960), false));
    c.reset(Some(&seq), 3841 - 1);
    assert_eq!((c.next_tick(), c.next_is_downbeat()), (Some(3840), true));
    for _ in 0..4 {
        c.advance(&seq);
    }
    assert_eq!(c.next_tick(), None);
    c.reset(Some(&seq), 7680);
    assert_eq!(c.next_tick(), None);
    c.reset(None, 0);
    assert_eq!(c.next_tick(), None);
}

#[test]
fn hostile_use_does_not_panic() {
    let log = Arc::new(Mutex::new(Log::default()));
    let mut empty = Player::new(Box::new(Fake(log)), RATE);
    empty.play();
    empty.seek_to(5, 5);
    empty.seek_to_tick(-1);
    empty.set_loop_range(Some(3), None);
    let (mut l, mut r) = (vec![1.0; 10], vec![1.0; 4]);
    empty.render(&mut l, &mut r);
    assert!(l.iter().all(|&v| v == 0.0));

    let mut rig = Rig::new(two_bars());
    rig.player.set_loop_range(Some(99), Some(-4));
    rig.player.seek_to(-3, 99);
    rig.player.set_tempo_scale(f32::NAN);
    rig.player.play();
    rig.run(300, 64);
    rig.player.render(&mut [], &mut []);
    rig.player.load(sequence(&Score::default()));
    rig.player.play();
    assert!(rig.player.is_finished());
}

/// A ramp at the player's own rate: frame `i` holds `i / 10000`, so the output says which file frame it came from.
fn ramp() -> Arc<BackingTrack> {
    let left: Vec<f32> = (0..20_000).map(|i| i as f32 / 10_000.0).collect();
    Arc::new(BackingTrack { rate: RATE, right: left.clone(), left })
}

#[test]
fn the_backing_track_starts_at_the_playhead_time_plus_its_offset() {
    let mut rig = Rig::new(two_bars());
    rig.player.set_backing(Some(ramp()));
    rig.player.set_backing_volume(1.0);
    rig.player.set_backing_offset_ms(300);
    rig.player.play();
    let out = rig.run(100, 64);
    assert!((out[0] - 0.03).abs() < 1e-4 && (out[50] - 0.035).abs() < 1e-4, "{} {}", out[0], out[50]);
    // Half the volume, and seeking to bar 1 (4000 ms at half tempo, plus the 300 ms offset) moves the file position with the tempo scale.
    rig.player.set_backing_volume(0.5);
    rig.player.set_tempo_scale(0.5);
    rig.player.seek_to(1, 0);
    let out = rig.run(10, 10);
    assert!((out[0] - 0.5 * 0.43).abs() < 1e-3, "{}", out[0]);
}

#[test]
fn the_backing_track_waits_out_the_count_in_and_a_pause() {
    let mut rig = Rig::new(two_bars());
    rig.player.set_backing(Some(ramp()));
    rig.player.set_backing_volume(1.0);
    rig.player.set_count_in_enabled(true);
    rig.player.play();
    let out = rig.run(2100, 100);
    // The 4 count-in beats are 2000 frames; the backing began at file frame 0 only then.
    assert!((out[2050] - 0.005).abs() < 1e-3, "{}", out[2050]);
    rig.player.pause();
    assert_eq!(peak(&rig.run(100, 100)), 0.0);
}

#[test]
fn the_speed_trainer_can_wait_several_loops_per_step() {
    let mut rig = Rig::new(two_bars());
    rig.player.set_loop_range(Some(0), Some(0));
    rig.player.set_speed_trainer(SpeedTrainerConfig { enabled: true, start_scale: 0.5, end_scale: 1.0, step_scale: 0.25 });
    rig.player.set_speed_trainer_every(2);
    rig.player.set_tempo_scale(0.5);
    rig.player.play();
    rig.run(2 * BAR as usize + 100, 100);
    assert_eq!(rig.player.tempo_scale(), 0.5, "one loop done");
    rig.run(2 * BAR as usize, 100);
    assert_eq!(rig.player.tempo_scale(), 0.75, "two loops done");
}

fn last_fx(rig: &Rig, channel: u8) -> Option<TrackFx> {
    rig.calls().iter().rev().find_map(|(_, c)| if let Call::Fx(ch, fx) = *c { (ch == channel).then_some(fx) } else { None })
}

#[test]
fn load_pushes_track_fx_to_resolved_channels_and_clears_unused_on_reload() {
    let lead_fx = TrackFx { drive: 0.6, high_db: 6.0, ..TrackFx::default() };
    let drum_fx = TrackFx { reverb: 0.4, ..TrackFx::default() };
    let bars = vec![bar(0, vec![beat(Duration::Whole, vec![note(1, 0)])])];
    let score = Score {
        tempo: 120,
        master_bars: master_bars(1),
        tracks: vec![
            Track { channel: 1, fx: lead_fx, ..guitar(0, bars.clone()) },
            Track { index: 1, is_percussion: true, channel: 10, fx: drum_fx, bars, ..Track::default() },
        ],
        ..Score::default()
    };
    let mut rig = Rig::new(sequence(&score));
    assert_eq!(last_fx(&rig, 0), Some(lead_fx));
    assert_eq!(last_fx(&rig, PERCUSSION_CHANNEL), Some(drum_fx));
    for ch in 1..16 {
        if ch != PERCUSSION_CHANNEL {
            assert_eq!(last_fx(&rig, ch), Some(TrackFx::default()));
        }
    }

    rig.clear();
    rig.player.load(two_bars());
    for ch in 0..16 {
        assert_eq!(last_fx(&rig, ch), Some(TrackFx::default()));
    }
}

#[test]
fn player_with_pluck_synth_applies_fx_and_resets_state_on_neutral_reload() {
    let render_score = |fx: TrackFx| {
        let mut score = whole_note_score(master_bars(1));
        score.tracks[0].fx = fx;
        let mut player = Player::new(Box::new(PluckSynth::new(44100)), 44100);
        player.load(sequence(&score));
        player.play();
        let (mut l, mut r) = (vec![0.0; 4096], vec![0.0; 4096]);
        player.render(&mut l, &mut r);
        (l, r)
    };

    let dry = render_score(TrackFx::default());
    let wet_fx = TrackFx { drive: 0.75, high_db: 10.0, reverb: 0.5, ..TrackFx::default() };
    let wet = render_score(wet_fx);
    assert_ne!(dry, wet);
    assert!(wet.0.iter().chain(&wet.1).all(|v| v.is_finite()));

    // Control player plays one dry note, then reloads a dry score (matching PluckSynth RNG progression).
    let mut control = Player::new(Box::new(PluckSynth::new(44100)), 44100);
    control.load(sequence(&whole_note_score(master_bars(1))));
    control.play();
    control.render(&mut vec![0.0; 2048], &mut vec![0.0; 2048]);
    control.load(sequence(&whole_note_score(master_bars(1))));
    control.play();
    let (mut ctrl_l, mut ctrl_r) = (vec![0.0; 4096], vec![0.0; 4096]);
    control.render(&mut ctrl_l, &mut ctrl_r);

    // Wet player plays one wet note (exciting drive/EQ/reverb), then reloads neutral scores.
    let mut wet_score = whole_note_score(master_bars(1));
    wet_score.tracks[0].fx = wet_fx;
    let mut player = Player::new(Box::new(PluckSynth::new(44100)), 44100);
    player.load(sequence(&wet_score));
    player.play();
    player.render(&mut vec![0.0; 2048], &mut vec![0.0; 2048]);

    // Reloading a silent score with neutral FX must not leak the previous reverb tail.
    let rest_score = Score {
        tempo: 120,
        master_bars: master_bars(1),
        tracks: vec![guitar(0, vec![bar(0, vec![beat(Duration::Whole, vec![])])])],
        ..Score::default()
    };
    player.load(sequence(&rest_score));
    player.play();
    let (mut tail_l, mut tail_r) = (vec![0.0; 512], vec![0.0; 512]);
    player.render(&mut tail_l, &mut tail_r);
    assert_eq!(peak(&tail_l), 0.0);
    assert_eq!(peak(&tail_r), 0.0);

    // Reloading a neutral note score must match the dry control bit-for-bit.
    player.load(sequence(&whole_note_score(master_bars(1))));
    player.play();
    let (mut l_after, mut r_after) = (vec![0.0; 4096], vec![0.0; 4096]);
    player.render(&mut l_after, &mut r_after);
    assert_eq!((l_after, r_after), (ctrl_l, ctrl_r));
}

#[test]
fn set_synth_reapplies_loaded_track_fx() {
    let fx = TrackFx { low_db: -6.0, drive: 0.5, ..TrackFx::default() };
    let mut score = whole_note_score(master_bars(1));
    score.tracks[0].fx = fx;
    let mut rig = Rig::new(sequence(&score));
    let log2 = Arc::new(Mutex::new(Log::default()));
    rig.player.set_synth(Box::new(Fake(Arc::clone(&log2))));
    let calls = log2.lock().map(|l| l.calls.clone()).unwrap_or_default();
    assert!(calls.contains(&(0, Call::Fx(0, fx))));
    assert!(calls.contains(&(0, Call::Fx(1, TrackFx::default()))));
}
