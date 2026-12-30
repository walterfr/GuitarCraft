//! Playback transport: the audio output and its player, the settings that survive a restart of playback (tempo, count-in,
//! metronome, loop, speed trainer, backing track) and the options-bar controls.

use crate::i18n::tr;
use craft_ui::buttons::ToggleButton;
use craft_ui::contract::{Bind, Props as _, Show as _};
use craft_ui::form::SliderField;
use egui::Ui;
use guitarcraft_audio_out::AudioOut;
use guitarcraft_model::Score;
use guitarcraft_playback::{
    BackingTrack, BarTickRange, MidiEvent, Player, PluckSynth, Sampler, SequencedScore, SpeedTrainerConfig, Synth, TrackMixState, beat_at,
    beat_offset, format_playback_time, notes_at, sequence, ticks_to_ms, track_fx,
};
use std::collections::BTreeMap;
use std::sync::{Arc, Mutex};

/// A decoded backing track and what the user set for it.
#[derive(Clone)]
pub struct BackingState {
    pub name: String,
    pub track: Arc<BackingTrack>,
    pub peaks: Vec<f32>,
    pub volume: f64,
    pub offset_ms: f64,
}

#[derive(Clone, Copy, PartialEq)]
pub struct Trainer {
    pub enabled: bool,
    pub start_pct: f64,
    pub step_pct: f64,
    pub every_loops: f64,
    pub max_pct: f64,
}

impl Default for Trainer {
    fn default() -> Self {
        Trainer { enabled: false, start_pct: 60.0, step_pct: 5.0, every_loops: 1.0, max_pct: 100.0 }
    }
}

#[derive(Clone)]
pub struct Settings {
    pub tempo_pct: f64,
    pub count_in: bool,
    pub metronome: bool,
    /// Loop bars, 0-based, either order.
    pub loop_bars: Option<(i32, i32)>,
    pub trainer: Trainer,
    pub backing: Option<BackingState>,
}

impl Default for Settings {
    fn default() -> Self {
        Settings { tempo_pct: 100.0, count_in: false, metronome: false, loop_bars: None, trainer: Trainer::default(), backing: None }
    }
}

impl Settings {
    /// Gives `player` every setting.
    fn apply(&self, player: &mut Player) {
        player.set_tempo_scale((self.tempo_pct / 100.0) as f32);
        player.set_count_in_enabled(self.count_in);
        player.set_metronome_enabled(self.metronome);
        let (a, b) = self.loop_bars.map_or((None, None), |(a, b)| (Some(a), Some(b)));
        player.set_loop_range(a, b);
        let t = self.trainer;
        player.set_speed_trainer(SpeedTrainerConfig {
            enabled: t.enabled,
            start_scale: (t.start_pct / 100.0) as f32,
            end_scale: (t.max_pct / 100.0) as f32,
            step_scale: (t.step_pct / 100.0) as f32,
        });
        player.set_speed_trainer_every(t.every_loops.max(1.0) as u32);
        self.apply_backing(player);
    }

    fn apply_backing(&self, player: &mut Player) {
        player.set_backing(self.backing.as_ref().map(|b| Arc::clone(&b.track)));
        if let Some(b) = &self.backing {
            player.set_backing_volume(b.volume as f32);
            player.set_backing_offset_ms(b.offset_ms as i64);
        }
    }
}

/// What belongs to the score and not to the user's way of practising: it goes with the score's tab.
pub struct ScoreState {
    tempo_pct: f64,
    loop_bars: Option<(i32, i32)>,
    backing: Option<BackingState>,
    start_at: Option<(i32, i64)>,
}

#[derive(Default)]
pub struct Transport {
    /// The open device; the player it renders is `player`. Tests hold a player without one.
    out: Option<AudioOut>,
    player: Option<Arc<Mutex<Player>>>,
    /// Where the next Play starts while there is no player: the bar, from 0, and the ticks into it. Set by a click on the score or by an edit
    /// that closed the player; the Kotlin app seeks the same way (`App.kt` `onCellTap`, `player.seekTo`).
    start_at: Option<(i32, i64)>,
    pub settings: Settings,
    /// Tick count, tempo and resolution of the loaded sequence, for the time display.
    timing: Option<(i64, i32, i32)>,
    /// When each bar of the loaded sequence plays.
    bars: Vec<BarTickRange>,
    /// The SoundFont the next output plays with; the plucked-string synth without one.
    pub font: Option<Arc<craft_sf2::SoundFont>>,
    /// The mixer's mute, solo and volume.
    mix: TrackMixState,
}

impl Transport {
    /// A transport that plays into nothing.
    #[cfg(test)]
    pub fn headless(score: &Score) -> Self {
        let mut player = Player::new(Box::new(PluckSynth::new(8000)), 8000);
        let seq = sequence(score);
        let bars = seq.bar_tick_ranges.clone();
        player.load(seq);
        Self { player: Some(Arc::new(Mutex::new(player))), bars, ..Self::default() }
    }

    pub fn playing(&self) -> bool {
        self.with_player(|p| p.is_playing()).unwrap_or(false)
    }

    pub fn active(&self) -> bool {
        self.player.is_some()
    }

    fn with_player<R>(&self, f: impl FnOnce(&mut Player) -> R) -> Option<R> {
        self.player.as_ref()?.lock().ok().map(|mut p| f(&mut p))
    }

    /// The start left by a click or an edit, kept inside a score of `bars` bars (bars may have been deleted since).
    fn take_start(&mut self, bars: usize) -> Option<(i32, i64)> {
        let last = i32::try_from(bars.saturating_sub(1)).unwrap_or(i32::MAX);
        self.start_at.take().map(|(bar, offset)| (bar.clamp(0, last), offset.max(0)))
    }

    /// Opens the output with `score` loaded, stopped at its start or where a click or an edit left the playhead.
    fn ensure(&mut self, score: &Score) -> Result<(), String> {
        if self.player.is_some() {
            return Ok(());
        }
        let seq = sequence(score);
        self.timing = Some((seq.total_ticks, seq.tempo_bpm, seq.ppq));
        self.bars.clone_from(&seq.bar_tick_ranges);
        let settings = self.settings.clone();
        let (font, mix) = (self.font.clone(), self.mix.clone());
        let start = self.take_start(score.master_bars.len()).and_then(|at| self.tick_in_bar(at));
        let (out, player) = AudioOut::start(|rate| {
            let synth: Box<dyn Synth> = match font {
                Some(font) => Box::new(Sampler::new(font, rate)),
                None => Box::new(PluckSynth::new(rate)),
            };
            let mut player = Player::new(synth, rate);
            player.load(seq);
            player.set_mix_state(mix);
            settings.apply(&mut player);
            if let Some(tick) = start {
                player.seek_to_tick(tick);
            }
            Ok(player)
        })?;
        (self.out, self.player) = (Some(out), Some(player));
        Ok(())
    }

    pub fn toggle_play(&mut self, score: &Score) -> Result<(), String> {
        self.ensure(score)?;
        self.with_player(|p| if p.is_playing() { p.pause() } else { p.play() });
        Ok(())
    }

    /// Sets the mixer state, live when playing.
    pub fn set_mix(&mut self, mix: TrackMixState) {
        self.with_player(|p| p.set_mix_state(mix.clone()));
        self.mix = mix;
    }

    /// Gives the player the effects of the tracks of `score`, which plays on.
    pub fn set_track_fx(&mut self, score: &Score) {
        self.with_player(|p| p.set_track_fx(track_fx(score)));
    }

    /// Stops and closes the output; the next Play starts at the beginning.
    pub fn stop(&mut self) {
        (self.out, self.player, self.start_at) = (None, None, None);
    }

    /// Closes the output because the score changed (its sequence is stale) but keeps the playhead: the next Play continues
    /// from the same place in the bar. Kotlin stops and rewinds here; keeping the place is a deliberate difference.
    pub fn interrupt(&mut self) {
        if let Some(tick) = self.with_player(|p| (!p.is_finished()).then(|| p.current_tick())).flatten()
            && let Some(range) = self.bars.iter().rev().find(|r| r.start_tick <= tick)
        {
            self.start_at = Some((range.bar_index, tick - range.start_tick));
        }
        (self.out, self.player) = (None, None);
    }

    /// Closes the output and hands over what belongs to the score, leaving what a score just opened starts with.
    pub fn take_score_state(&mut self) -> ScoreState {
        self.interrupt();
        self.timing = None;
        self.bars.clear();
        let s = &mut self.settings;
        let tempo_pct = std::mem::replace(&mut s.tempo_pct, Settings::default().tempo_pct);
        ScoreState { tempo_pct, loop_bars: s.loop_bars.take(), backing: s.backing.take(), start_at: self.start_at.take() }
    }

    pub fn set_score_state(&mut self, state: ScoreState) {
        let s = &mut self.settings;
        (s.tempo_pct, s.loop_bars, s.backing, self.start_at) = (state.tempo_pct, state.loop_bars, state.backing, state.start_at);
    }

    /// The tick `offset` ticks into the first time a bar plays, kept inside the bar.
    fn tick_in_bar(&self, (bar, offset): (i32, i64)) -> Option<i64> {
        let range = self.bars.iter().find(|r| r.bar_index == bar)?;
        Some((range.start_tick + offset).min(range.end_tick - 1).max(range.start_tick))
    }

    /// Moves the playhead to a beat of voice 1 of `track` (all from 0), as a click on the score does; with no player yet, the
    /// next Play starts there.
    pub fn seek(&mut self, score: &Score, track: usize, (bar, beat): (usize, usize)) {
        let at = (i32::try_from(bar).unwrap_or(i32::MAX), beat_offset(score, track, bar, beat));
        if !self.active() {
            self.start_at = Some(at);
        } else if let Some(tick) = self.tick_in_bar(at) {
            self.with_player(|p| p.seek_to_tick(tick));
        }
    }

    /// Seeks playback to the normalized position `frac` (`0.0..=1.0`) across the score's duration.
    pub fn seek_backing_fraction(&mut self, score: &Score, frac: f32) -> Result<(), String> {
        self.ensure(score)?;
        let total_ticks = self.timing.map_or(0, |(total, _, _)| total).max(0);
        let clamped = if frac.is_finite() { frac.clamp(0.0, 1.0) } else { 0.0 };
        let tick = (f64::from(clamped) * total_ticks as f64).round() as i64;
        self.with_player(|p| p.seek_to_tick(tick));
        Ok(())
    }

    /// Effective playback tempo in BPM after applying the current tempo scale.
    pub fn effective_bpm(&self, base_bpm: i32) -> i32 {
        let scale = self.with_player(|p| f64::from(p.tempo_scale())).unwrap_or(self.settings.tempo_pct / 100.0);
        (f64::from(base_bpm.max(1)) * scale).round().max(1.0) as i32
    }

    /// Toggles count-in before playback and applies live.
    pub fn toggle_count_in(&mut self) {
        self.settings.count_in = !self.settings.count_in;
        self.apply_live();
    }

    /// Toggles the playback metronome click and applies live.
    pub fn toggle_metronome(&mut self) {
        self.settings.metronome = !self.settings.metronome;
        self.apply_live();
    }

    /// Clears the loop range if active, or sets a single-bar loop at `bar` (0-based), and applies live.
    pub fn toggle_loop_at(&mut self, bar: i32) {
        self.settings.loop_bars = if self.settings.loop_bars.is_some() { None } else { Some((bar, bar)) };
        self.apply_live();
    }

    /// Returns the active backing track state, if one is loaded.
    pub fn backing_state(&self) -> Option<&BackingState> {
        self.settings.backing.as_ref()
    }

    /// Adjusts the backing track offset by `delta_ms` (clamped to ±30,000 ms) and applies live.
    pub fn nudge_backing_offset_ms(&mut self, delta_ms: f64) {
        if let Some(backing) = &mut self.settings.backing {
            backing.offset_ms = (backing.offset_ms + delta_ms).clamp(-30_000.0, 30_000.0);
            self.apply_live();
        }
    }

    /// Resets the backing track offset to 0 ms and applies live.
    pub fn reset_backing_offset(&mut self) {
        if let Some(backing) = &mut self.settings.backing {
            backing.offset_ms = 0.0;
            self.apply_live();
        }
    }

    /// Sets the loop bars (for example from the selection) and tells the player.
    #[allow(dead_code)]
    pub fn set_loop(&mut self, bars: Option<(i32, i32)>) {
        self.settings.loop_bars = bars;
        self.with_player(|p| p.set_loop_range(bars.map(|b| b.0), bars.map(|b| b.1)));
    }

    /// The bar and the beat of voice 1 of `track`, from 0, at the playhead.
    pub fn position(&self, score: &Score, track: usize) -> Option<(i32, i32)> {
        beat_at(score, &self.bars, track, self.with_player(|p| p.current_tick())?)
    }

    /// The (string, fret) of the notes of `track` at the playhead; `None` with no player or once the score played to its end.
    pub fn notes_at_playhead(&self, score: &Score, track: usize) -> Option<Vec<(i32, i32)>> {
        let tick = self.with_player(|p| (!p.is_finished()).then(|| p.current_tick())).flatten()?;
        Some(notes_at(score, &self.bars, track, tick).iter().map(|n| (n.string, n.fret)).collect())
    }

    /// "mm:ss / mm:ss" at the current tempo.
    pub fn time_text(&self) -> String {
        let (Some((total, bpm, ppq)), Some((tick, scale))) = (self.timing, self.with_player(|p| (p.current_tick(), p.tempo_scale()))) else {
            return "00:00 / 00:00".to_owned();
        };
        format!("{} / {}", format_playback_time(ticks_to_ms(tick, bpm, ppq, scale)), format_playback_time(ticks_to_ms(total, bpm, ppq, scale)))
    }

    /// Playhead as a fraction of the backing track, for its waveform bar.
    pub fn backing_fraction(&self) -> Option<f32> {
        let b = self.settings.backing.as_ref()?;
        let (tick, scale) = self.with_player(|p| (p.current_tick(), p.tempo_scale()))?;
        let (_, bpm, ppq) = self.timing?;
        let ms = ticks_to_ms(tick, bpm, ppq, scale) as f64 + b.offset_ms;
        let len_ms = b.track.left.len() as f64 / f64::from(b.track.rate.max(1)) * 1000.0;
        (len_ms > 0.0).then(|| (ms / len_ms).clamp(0.0, 1.0) as f32)
    }

    /// Pushes a changed setting to the live player.
    pub fn apply_live(&mut self) {
        let settings = self.settings.clone();
        self.with_player(|p| settings.apply(p));
    }

    /// While the trainer runs it moves the tempo itself; shows that in the setting.
    pub fn follow_trainer(&mut self) {
        if self.settings.trainer.enabled
            && let Some(scale) = self.with_player(|p| p.tempo_scale())
        {
            self.settings.tempo_pct = (f64::from(scale) * 100.0).round();
        }
    }

    /// The playback speed in percent of the score's tempo.
    pub fn tempo_pct(&self) -> f64 {
        self.settings.tempo_pct
    }

    /// Plays faster or slower by `delta` percent.
    pub fn change_tempo_pct(&mut self, delta: f64) {
        self.settings.tempo_pct = (self.settings.tempo_pct + delta).clamp(25.0, 200.0);
        self.apply_live();
    }

    /// The full controls: tempo, count-in, metronome, loop and speed trainer.
    pub fn show_panel(&mut self, ui: &mut Ui, bars: i32) {
        let before = self.settings.clone();
        let s = &mut self.settings;
        SliderField::new(tr("Tempo (%)"), Bind::bound(&mut s.tempo_pct), 25.0..=200.0).step(5.0).show(ui);
        ui.horizontal(|ui| {
            ToggleButton::new(tr("Count-in"), Bind::bound(&mut s.count_in)).id_salt("count_in").show(ui);
            ToggleButton::new(tr("Metronome while playing"), Bind::bound(&mut s.metronome)).id_salt("metro_play").show(ui);
        });
        let last = f64::from((bars - 1).max(0));
        let (mut a, mut b) = s.loop_bars.map_or((1.0, f64::from(bars.max(1))), |(a, b)| (f64::from(a.min(b) + 1), f64::from(a.max(b) + 1)));
        SliderField::new(tr("Loop from bar"), Bind::bound(&mut a), 1.0..=last + 1.0).step(1.0).show(ui);
        SliderField::new(tr("Loop to bar"), Bind::bound(&mut b), 1.0..=last + 1.0).step(1.0).show(ui);
        let looping = s.loop_bars.is_some();
        let (new_a, new_b) = (a as i32 - 1, b as i32 - 1);
        if looping && s.loop_bars != Some((new_a, new_b)) || (!looping && ui.button(tr("Loop these bars")).clicked()) {
            s.loop_bars = Some((new_a, new_b));
        }
        if looping && ui.button(tr("Clear loop")).clicked() {
            s.loop_bars = None;
        }
        ui.separator();
        let t = &mut s.trainer;
        ToggleButton::new(tr("Speed trainer"), Bind::bound(&mut t.enabled)).id_salt("trainer").show(ui);
        SliderField::new(tr("Start (%)"), Bind::bound(&mut t.start_pct), 25.0..=200.0).step(5.0).show(ui);
        SliderField::new(tr("Step (%)"), Bind::bound(&mut t.step_pct), 1.0..=25.0).step(1.0).show(ui);
        SliderField::new(tr("Every N loops"), Bind::bound(&mut t.every_loops), 1.0..=16.0).step(1.0).show(ui);
        SliderField::new(tr("Maximum (%)"), Bind::bound(&mut t.max_pct), 25.0..=200.0).step(5.0).show(ui);
        if !before.trainer.enabled && s.trainer.enabled {
            s.tempo_pct = s.trainer.start_pct;
        }
        let changed = (before.tempo_pct, before.count_in, before.metronome, before.loop_bars, before.trainer)
            != (s.tempo_pct, s.count_in, s.metronome, s.loop_bars, s.trainer);
        if changed {
            self.apply_live();
        }
    }
}

/// A one-bar loop of `beats` beats (1 to 12, as in the Kotlin `MetronomePlayer`) at 120 bpm with no notes: the player's metronome
/// then clicks the first beat accented, at any tempo scale, and each beat has a marker so the position says which one sounds.
pub fn click_sequence(beats: u32) -> SequencedScore {
    const PPQ: i64 = 960;
    let beats = i64::from(beats.clamp(1, 12));
    SequencedScore {
        tempo_bpm: 120,
        ppq: PPQ as i32,
        total_ticks: beats * PPQ,
        events: (0..beats).map(|b| MidiEvent::BeatMarker { tick: b * PPQ, bar_index: 0, beat_index: b as i32 }).collect(),
        bar_tick_ranges: vec![BarTickRange { bar_index: 0, start_tick: 0, end_tick: beats * PPQ }],
        track_fx: BTreeMap::new(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_trainer_steps_every_n_loops_up_to_the_maximum() {
        let rate = 8000;
        let mut player = Player::new(Box::new(PluckSynth::new(rate)), rate);
        player.load(click_sequence(4));
        let settings = Settings {
            tempo_pct: 60.0,
            loop_bars: Some((0, 0)),
            trainer: Trainer { enabled: true, start_pct: 60.0, step_pct: 20.0, every_loops: 2.0, max_pct: 100.0 },
            ..Settings::default()
        };
        settings.apply(&mut player);
        player.play();
        let (mut l, mut r) = (vec![0.0; 4000], vec![0.0; 4000]);
        let mut scales = Vec::new();
        // A bar is 2 s at 120 bpm, 3.33 s at 60 %.
        for _ in 0..(8000 * 40 / 4000) {
            player.render(&mut l, &mut r);
            let s = (f64::from(player.tempo_scale()) * 100.0).round() as i32;
            if scales.last() != Some(&s) {
                scales.push(s);
            }
        }
        assert_eq!(scales, [60, 80, 100], "two loops per step, then held at the maximum");
    }

    fn sample() -> Score {
        let bytes = include_bytes!("../../../../composeApp/src/desktopMain/resources/sample.gp");
        guitarcraft_engine::Document::from_bytes(bytes).map(|d| d.score().clone()).expect("sample opens")
    }

    #[test]
    fn an_edit_closes_the_player_but_the_next_play_continues_from_the_same_beat() {
        let score = sample();
        let mut t = Transport::headless(&score);
        t.seek(&score, 0, (3, 1));
        assert_eq!(t.position(&score, 0), Some((3, 1)));
        t.interrupt();
        assert!(!t.active(), "the stale player is closed");
        let place = (3, beat_offset(&score, 0, 3, 1));
        assert!(place.1 > 0);
        assert_eq!(t.take_start(score.master_bars.len()), Some(place));
        // A click while there is no player is remembered for the next Play, and Stop forgets it.
        t.seek(&score, 0, (2, 0));
        assert_eq!(t.start_at, Some((2, 0)));
        t.stop();
        assert_eq!(t.take_start(score.master_bars.len()), None);
    }

    #[test]
    fn deleted_bars_never_leave_the_start_past_the_end() {
        let mut t = Transport { start_at: Some((9, 2)), ..Transport::default() };
        assert_eq!(t.take_start(4), Some((3, 2)));
        assert_eq!(t.take_start(4), None, "taken once");
    }

    #[test]
    fn transport_helpers_update_tempo_toggles_and_backing_offset() {
        let mut t = Transport::default();
        assert_eq!(t.effective_bpm(120), 120);
        t.settings.tempo_pct = 75.0;
        assert_eq!(t.effective_bpm(120), 90);
        assert_eq!(t.effective_bpm(0), 1);

        t.toggle_count_in();
        t.toggle_metronome();
        assert!(t.settings.count_in && t.settings.metronome);
        t.toggle_loop_at(4);
        assert_eq!(t.settings.loop_bars, Some((4, 4)));
        t.toggle_loop_at(7);
        assert_eq!(t.settings.loop_bars, None);

        assert!(t.backing_state().is_none());
        t.settings.backing = Some(BackingState {
            name: "track.wav".to_owned(),
            track: Arc::new(BackingTrack::default()),
            peaks: vec![0.5],
            volume: 0.8,
            offset_ms: 0.0,
        });
        assert!(t.backing_state().is_some());
        t.nudge_backing_offset_ms(50_000.0);
        assert_eq!(t.backing_state().unwrap().offset_ms, 30_000.0);
        t.nudge_backing_offset_ms(-70_000.0);
        assert_eq!(t.backing_state().unwrap().offset_ms, -30_000.0);
        t.reset_backing_offset();
        assert_eq!(t.backing_state().unwrap().offset_ms, 0.0);
    }
}
