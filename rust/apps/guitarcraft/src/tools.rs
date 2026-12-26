//! The tools panel: backing track, microphone tuner and a standalone metronome with tap tempo.

use crate::dialogs::decimal;
use crate::i18n::{tr, tr_fmt, tr_message};
use crate::panels::{AMBER, INK};
use crate::transport::{BackingState, Transport, click_sequence};
use craft_ui::buttons::{Button, ToggleButton};
use craft_ui::contract::{Bind, Props as _, Show as _};
use craft_ui::form::SliderField;
use craft_ui::runtime::access::{Politeness, announce};
use egui::{Align2, Color32, FontId, Pos2, Rect, Role, Sense, Shape, Stroke, StrokeKind, Ui, Vec2, WidgetInfo};
use guitarcraft_audio_out::{AudioIn, AudioOut};
use guitarcraft_playback::{BackingTrack, Player, PluckSynth};
use guitarcraft_tuner::{A4_HZ, PRESETS, TunerReading, YinPitchDetector};
use std::sync::{Arc, Mutex};
use std::time::Instant;

const PEAK_BUCKETS: usize = 600;
const TAP_RESET_S: f64 = 2.0;
const TAP_KEEP: usize = 6;
/// The beats-per-bar choices of the Kotlin tools panel (`BEATS_PER_BAR_OPTIONS`).
const BEATS_PER_BAR: [u32; 4] = [2, 3, 4, 6];

/// Tap tempo: the mean of the last intervals between taps; a pause longer than two seconds starts over.
#[derive(Default)]
pub struct TapTempo {
    taps: Vec<f64>,
}

impl TapTempo {
    /// Registers a tap at `now_s` seconds; the tempo once there are two taps.
    pub fn tap(&mut self, now_s: f64) -> Option<f64> {
        if self.taps.last().is_some_and(|&last| now_s - last > TAP_RESET_S) {
            self.taps.clear();
        }
        self.taps.push(now_s);
        if self.taps.len() > TAP_KEEP + 1 {
            self.taps.remove(0);
        }
        let first = *self.taps.first()?;
        let intervals = self.taps.len().checked_sub(1).filter(|&n| n > 0)?;
        Some(60.0 * intervals as f64 / (now_s - first)).filter(|bpm| bpm.is_finite())
    }
}

/// Tuning accuracy zone derived from cents offset.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum CentsZone {
    InTune,
    Near,
    OutOfTune,
}

/// Classifies `cents_off` into in-tune (`<= 5`), near (`<= 15`), or out-of-tune.
pub fn cents_zone(cents_off: f32) -> CentsZone {
    let abs = cents_off.abs();
    if abs <= 5.0 {
        CentsZone::InTune
    } else if abs <= 15.0 {
        CentsZone::Near
    } else {
        CentsZone::OutOfTune
    }
}

#[derive(Default)]
pub struct Tools {
    backing_path: String,
    backing_problem: Option<String>,
    /// The Browse button was pressed; the app opens the file dialog, which it owns.
    pick_backing: bool,
    tuner: Option<AudioIn>,
    tuner_problem: Option<String>,
    tuning: usize,
    a4_hz: Option<f64>,
    reading: Option<TunerReading>,
    metronome: Option<Audio>,
    metronome_bpm: Option<f64>,
    metronome_beats: Option<u32>,
    tap: TapTempo,
    started: Option<Instant>,
}

type Audio = (AudioOut, Arc<Mutex<Player>>);

/// A player clicking `beats` beats a bar at `bpm`, playing.
fn click_player(rate: u32, bpm: f64, beats: u32) -> Player {
    let mut player = Player::new(Box::new(PluckSynth::new(rate)), rate);
    player.load(click_sequence(beats));
    player.set_loop_range(Some(0), Some(0));
    player.set_metronome_enabled(true);
    player.set_tempo_scale((bpm / 120.0) as f32);
    player.play();
    player
}

/// Per-bucket peaks of the louder channel.
fn peaks(track: &BackingTrack, buckets: usize) -> Vec<f32> {
    let len = track.left.len();
    (0..buckets)
        .map(|i| {
            let range = i * len / buckets..((i + 1) * len / buckets).max(i * len / buckets + 1).min(len);
            let max = |c: &[f32]| c.get(range.clone()).map_or(0.0, |s| s.iter().fold(0.0_f32, |m, v| m.max(v.abs())));
            max(&track.left).max(max(&track.right))
        })
        .collect()
}

/// Decodes a WAV, MP3, OGG, FLAC (anything craft-audio reads) file into a backing track.
pub fn decode_backing(name: &str, bytes: &[u8]) -> Result<BackingState, String> {
    let ext = name.rsplit_once('.').map(|(_, e)| e.to_ascii_lowercase());
    let (_, buffer) = craft_audio::decode(bytes, ext.as_deref()).map_err(|e| format!("Cannot read {name}: {e}"))?;
    let left = buffer.channels.first().cloned().ok_or_else(|| format!("{name} has no audio"))?;
    let right = buffer.channels.get(1).cloned().unwrap_or_else(|| left.clone());
    let track = BackingTrack { rate: buffer.sample_rate, left, right };
    Ok(BackingState { name: name.to_owned(), peaks: peaks(&track, PEAK_BUCKETS), track: Arc::new(track), volume: 0.85, offset_ms: 0.0 })
}

impl Tools {
    fn now_s(&mut self) -> f64 {
        self.started.get_or_insert_with(Instant::now).elapsed().as_secs_f64()
    }

    /// Whether Browse was pressed since the last call.
    pub fn take_pick_backing(&mut self) -> bool {
        std::mem::take(&mut self.pick_backing)
    }

    pub fn show(&mut self, ui: &mut Ui, transport: &mut Transport) {
        ui.collapsing(tr("Backing track"), |ui| self.backing(ui, transport));
        ui.collapsing(tr("Tuner"), |ui| self.tuner(ui));
        ui.collapsing(tr("Metronome"), |ui| self.metronome(ui));
    }

    fn backing(&mut self, ui: &mut Ui, transport: &mut Transport) {
        let label = ui.label(tr("Audio file path (WAV, MP3, OGG, FLAC, …)"));
        ui.horizontal(|ui| {
            ui.text_edit_singleline(&mut self.backing_path).labelled_by(label.id);
            if Button::new(tr("Load")).show(ui).clicked() {
                let path = std::path::PathBuf::from(self.backing_path.trim().trim_matches('"'));
                let name = path.file_name().map_or_else(String::new, |n| n.to_string_lossy().into_owned());
                match std::fs::read(&path).map_err(|e| format!("Cannot read {name}: {e}")).and_then(|b| decode_backing(&name, &b)) {
                    Ok(backing) => {
                        transport.settings.backing = Some(backing);
                        transport.apply_live();
                        self.backing_problem = None;
                    }
                    Err(e) => self.backing_problem = Some(e),
                }
            }
            if Button::new(tr("Browse…")).show(ui).clicked() {
                self.pick_backing = true;
            }
            if Button::new(tr("Remove")).enabled(transport.settings.backing.is_some()).show(ui).clicked() {
                transport.settings.backing = None;
                transport.apply_live();
            }
        });
        if let Some(problem) = &self.backing_problem {
            error(ui, "backing problem", tr_message(problem));
        }
        let fraction = transport.backing_fraction();
        let Some(b) = &mut transport.settings.backing else {
            ui.label(tr("No backing track loaded."));
            return;
        };
        ui.label(tr_fmt("{name} · plays at its own speed, so it stays in step with the score at 100 % tempo", &[("name", &b.name)]));
        let before = (b.volume, b.offset_ms);
        SliderField::new(tr("Backing volume"), Bind::bound(&mut b.volume), 0.0..=1.0).show(ui);
        SliderField::new(tr("Backing offset (ms)"), Bind::bound(&mut b.offset_ms), -5000.0..=5000.0).step(10.0).show(ui);
        let changed = before != (b.volume, b.offset_ms);
        waveform(ui, &b.peaks, fraction);
        if changed {
            transport.apply_live();
        }
    }

    fn tuner(&mut self, ui: &mut Ui) {
        let on = self.tuner.is_some();
        let mut want = on;
        ToggleButton::new(tr("Listen to the microphone"), Bind::bound(&mut want)).id_salt("tuner_on").show(ui);
        if want && !on {
            match AudioIn::start() {
                Ok(input) => {
                    self.tuner = Some(input);
                    self.tuner_problem = None;
                }
                Err(e) => self.tuner_problem = Some(e),
            }
        } else if !want {
            self.tuner = None;
            self.reading = None;
        }
        if let Some(problem) = &self.tuner_problem {
            error(ui, "tuner problem", tr_message(problem));
        }
        let a4 = self.a4_hz.get_or_insert(f64::from(A4_HZ));
        SliderField::new(tr("Concert pitch A4 (Hz)"), Bind::bound(a4), 415.0..=466.0).step(1.0).show(ui);
        let a4 = *a4 as f32;
        let names: Vec<&str> = PRESETS.iter().map(|p| p.name).collect();
        ui.horizontal_wrapped(|ui| {
            for (i, name) in names.iter().enumerate() {
                let mut selected = self.tuning == i;
                if ToggleButton::new(tr(name), Bind::bound(&mut selected)).id_salt(("tuning", i)).show(ui).clicks > 0 {
                    self.tuning = i;
                }
            }
        });
        target_string_pills(ui, self.tuning, self.reading.as_ref());
        if let Some(input) = &self.tuner {
            let detector = YinPitchDetector { sample_rate: i32::try_from(input.sample_rate()).unwrap_or(44100), ..YinPitchDetector::default() };
            if let Some(reading) = detector.detect(&input.latest(4096), a4) {
                self.reading = Some(reading);
            } else if input.latest(512).iter().all(|s| s.abs() < 0.008) {
                self.reading = None;
            }
            ui.ctx().request_repaint_after(std::time::Duration::from_millis(50));
        }
        match (&self.reading, self.tuner.is_some()) {
            (Some(r), _) => {
                // Spoken when the note or the way to tune changes, not on every change of the cents.
                let heard = format!("{}{} {}", r.note_name, r.octave, cents_word(r));
                let id = egui::Id::unique("tuner heard");
                if ui.data(|d| d.get_temp::<String>(id)).as_ref() != Some(&heard) {
                    announce(ui.ctx(), heard.clone(), Politeness::Polite);
                    ui.data_mut(|d| d.insert_temp(id, heard));
                }
                ui.label(tr_fmt(
                    "{note} · {hz} Hz · {cents} cents · {word}",
                    &[
                        ("note", &format!("{}{}", r.note_name, r.octave)),
                        ("hz", &decimal(&format!("{:.1}", r.frequency_hz))),
                        ("cents", &format!("{:+.0}", r.cents_off)),
                        ("word", &cents_word(r)),
                    ],
                ));
                cents_meter(ui, r.cents_off);
                if let Some(preset) = PRESETS.get(self.tuning) {
                    let nearest = preset.midi_pitches.iter().zip(preset.string_labels).min_by_key(|(m, _)| (**m - r.midi_note).abs());
                    if let Some((_, label)) = nearest {
                        ui.label(tr_fmt("Nearest string in {tuning}: {string}", &[("tuning", &tr(preset.name)), ("string", label)]));
                    }
                }
            }
            (None, true) => {
                ui.label(tr("Listening… play a single note."));
            }
            (None, false) => {
                ui.label(tr("Tuner off."));
            }
        }
    }

    fn metronome(&mut self, ui: &mut Ui) {
        let bpm = self.metronome_bpm.get_or_insert(100.0);
        let before = *bpm;
        SliderField::new(tr("Tempo (bpm)"), Bind::bound(bpm), 30.0..=240.0).step(1.0).show(ui);
        let bpm = *bpm;
        let beats = *self.metronome_beats.get_or_insert(4);
        let mut chosen = beats;
        ui.horizontal_wrapped(|ui| {
            ui.label(tr("Beats per bar"));
            for n in BEATS_PER_BAR {
                let mut selected = beats == n;
                let label = tr_fmt("{n} beats", &[("n", &n.to_string())]);
                if ToggleButton::new(label, Bind::bound(&mut selected)).id_salt(("beats", n)).show(ui).clicks > 0 {
                    chosen = n;
                }
            }
        });
        self.metronome_beats = Some(chosen);
        let mut running = self.metronome.is_some();
        let mut problem = None;
        ui.horizontal(|ui| {
            if Button::new(if running { tr("Stop metronome") } else { tr("Start metronome") }).show(ui).clicked() {
                if running {
                    self.metronome = None;
                } else {
                    match AudioOut::start(|rate| Ok(click_player(rate, bpm, chosen))) {
                        Ok(audio) => self.metronome = Some(audio),
                        Err(e) => problem = Some(e),
                    }
                }
                running = self.metronome.is_some();
            }
            if Button::new(tr("Tap tempo")).show(ui).clicked() {
                let now = self.now_s();
                if let Some(tapped) = self.tap.tap(now) {
                    self.metronome_bpm = Some(tapped.clamp(30.0, 240.0).round());
                }
            }
        });
        // A bar of another length is another sequence: start the click again.
        if running && chosen != beats {
            self.metronome = None;
            match AudioOut::start(|rate| Ok(click_player(rate, bpm, chosen))) {
                Ok(audio) => self.metronome = Some(audio),
                Err(e) => problem = Some(e),
            }
        }
        let lit = self.metronome.as_ref().and_then(|(_, p)| p.lock().ok().map(|p| p.current_position().1));
        beat_lights(ui, chosen, lit);
        if lit.is_some() {
            ui.ctx().request_repaint_after(std::time::Duration::from_millis(50));
        }
        if let Some(problem) = problem {
            error(ui, "metronome problem", tr_message(&problem));
        }
        let bpm = self.metronome_bpm.unwrap_or(bpm);
        if (bpm - before).abs() > f64::EPSILON
            && let Some((_, player)) = &self.metronome
            && let Ok(mut p) = player.lock()
        {
            p.set_tempo_scale((bpm / 120.0) as f32);
        }
    }
}

/// One light per beat. The sounding beat is larger and filled; the first beat has a heavier ring, so neither colour nor size alone carries it.
fn beat_lights(ui: &mut Ui, beats: u32, lit: Option<i32>) {
    let (rect, response) = ui.allocate_exact_size(Vec2::new(ui.available_width().min(40.0 * beats as f32), 34.0), Sense::hover());
    let name = match lit {
        Some(i) => tr_fmt("Beat {beat} of {total}", &[("beat", &(i + 1).to_string()), ("total", &beats.to_string())]),
        None => tr_fmt("{total} beats per bar", &[("total", &beats.to_string())]),
    };
    response.widget_info(|| WidgetInfo::labeled(Role::Image, true, &name));
    let v = ui.visuals();
    let (text, fill) = (v.text_color(), AMBER);
    let p = ui.painter();
    let step = rect.width() / beats as f32;
    for b in 0..beats {
        let on = lit == Some(b as i32);
        let center = Pos2::new(rect.left() + (b as f32 + 0.5) * step, rect.center().y);
        let radius = if on { 13.0 } else { 9.0 };
        let ring = Stroke::new(if b == 0 { 3.0 } else { 1.0 }, text);
        p.circle(center, radius, if on { fill } else { Color32::TRANSPARENT }, ring);
        p.text(center, Align2::CENTER_CENTER, (b + 1).to_string(), FontId::proportional(10.0), if on { INK } else { text });
    }
}

/// An error in text, spoken when it first shows.
fn error(ui: &mut Ui, source: &str, message: String) {
    let id = egui::Id::unique(source);
    if ui.data(|d| d.get_temp::<String>(id)).as_ref() != Some(&message) {
        announce(ui.ctx(), message.clone(), Politeness::Assertive);
        ui.data_mut(|d| d.insert_temp(id, message.clone()));
    }
    ui.colored_label(ui.visuals().error_fg_color, message);
}

fn cents_word(r: &TunerReading) -> String {
    if r.in_tune {
        tr("in tune")
    } else if r.cents_off < 0.0 {
        tr("flat, tune up")
    } else {
        tr("sharp, tune down")
    }
}

const ZONE_GREEN: Color32 = Color32::from_rgb(0x3D, 0xA8, 0x62);
const ZONE_RED: Color32 = Color32::from_rgb(0xD9, 0x4E, 0x4E);

fn zone_color(zone: CentsZone) -> Color32 {
    match zone {
        CentsZone::InTune => ZONE_GREEN,
        CentsZone::Near => AMBER,
        CentsZone::OutOfTune => ZONE_RED,
    }
}

fn target_string_pills(ui: &mut Ui, preset_index: usize, reading: Option<&TunerReading>) {
    let Some(preset) = PRESETS.get(preset_index) else { return };
    let nearest = reading.and_then(|r| preset.midi_pitches.iter().enumerate().min_by_key(|(_, m)| (*m - r.midi_note).abs()).map(|(i, _)| i));
    ui.horizontal_wrapped(|ui| {
        for (i, label) in preset.string_labels.iter().enumerate().rev() {
            let active = nearest == Some(i);
            let (rect, response) = ui.allocate_exact_size(Vec2::new(34.0, 20.0), Sense::hover());
            // Selected: the string nearest to the note heard.
            response.widget_info(|| WidgetInfo::selected(Role::Label, true, active, *label));
            let v = ui.visuals();
            let fill = if active { AMBER } else { v.faint_bg_color };
            let border = if active { Stroke::new(1.5, v.text_color()) } else { Stroke::new(1.0, v.text_color().gamma_multiply(0.35)) };
            let fg = if active { INK } else { v.text_color() };
            let p = ui.painter();
            p.rect(rect, 10.0, fill, border, StrokeKind::Inside);
            p.text(rect.center(), Align2::CENTER_CENTER, *label, FontId::proportional(11.0), fg);
        }
    });
}

/// A -50..+50 cents visual meter gauge with color zones, ticks, center triangle and needle.
fn cents_meter(ui: &mut Ui, cents: f32) {
    let width = 260.0_f32.min(ui.available_width().max(240.0));
    let (rect, response) = ui.allocate_exact_size(Vec2::new(width, 44.0), Sense::hover());
    response.widget_info(|| WidgetInfo::labeled(Role::Image, true, tr_fmt("Tuner needle, {cents} cents", &[("cents", &format!("{cents:+.0}"))])));
    let v = ui.visuals();
    let text = v.text_color();
    let p = ui.painter();
    p.rect(rect, 4.0, v.extreme_bg_color, Stroke::new(1.0, text.gamma_multiply(0.4)), StrokeKind::Inside);

    let band = Rect::from_min_max(Pos2::new(rect.left() + 14.0, rect.top() + 14.0), Pos2::new(rect.right() - 14.0, rect.top() + 21.0));
    let map_x = |c: f32| band.center().x + c.clamp(-50.0, 50.0) / 50.0 * (band.width() / 2.0);
    for (lo, hi, color) in [
        (-50.0, -15.0, ZONE_RED.gamma_multiply(0.75)),
        (-15.0, -5.0, AMBER.gamma_multiply(0.85)),
        (-5.0, 5.0, ZONE_GREEN),
        (5.0, 15.0, AMBER.gamma_multiply(0.85)),
        (15.0, 50.0, ZONE_RED.gamma_multiply(0.75)),
    ] {
        let seg = Rect::from_min_max(Pos2::new(map_x(lo), band.top()), Pos2::new(map_x(hi), band.bottom()));
        p.rect_filled(seg, 0.0, color);
    }

    let cx = map_x(0.0);
    p.add(Shape::convex_polygon(
        vec![Pos2::new(cx - 4.0, rect.top() + 4.0), Pos2::new(cx + 4.0, rect.top() + 4.0), Pos2::new(cx, rect.top() + 12.0)],
        text,
        Stroke::NONE,
    ));

    for (val, label) in [(-50.0, "-50"), (-25.0, "-25"), (0.0, "0"), (25.0, "+25"), (50.0, "+50")] {
        let tx = map_x(val);
        p.line_segment([Pos2::new(tx, band.bottom() + 1.0), Pos2::new(tx, band.bottom() + 5.0)], Stroke::new(1.0, text.gamma_multiply(0.7)));
        p.text(Pos2::new(tx, rect.bottom() - 7.0), Align2::CENTER_CENTER, label, FontId::proportional(9.0), text.gamma_multiply(0.8));
    }

    let nx = map_x(cents);
    let accent = zone_color(cents_zone(cents));
    p.line_segment([Pos2::new(nx, rect.top() + 7.0), Pos2::new(nx, band.bottom() + 4.0)], Stroke::new(2.5, text));
    p.circle_filled(Pos2::new(nx, band.center().y), 4.0, accent);
}

fn waveform(ui: &mut Ui, peaks: &[f32], fraction: Option<f32>) {
    let (rect, response) = ui.allocate_exact_size(Vec2::new(ui.available_width(), 56.0), Sense::hover());
    let name = match fraction {
        Some(f) => tr_fmt("Backing track waveform, at {pct}%", &[("pct", &format!("{:.0}", f * 100.0))]),
        None => tr("Backing track waveform"),
    };
    response.widget_info(|| egui::WidgetInfo::labeled(egui::Role::Image, true, &name));
    let p = ui.painter();
    let color: Color32 = ui.visuals().text_color();
    p.rect_stroke(rect, 2.0, Stroke::new(1.0, color), egui::StrokeKind::Inside);
    let n = peaks.len().max(1) as f32;
    for (i, peak) in peaks.iter().enumerate() {
        let x = rect.left() + (i as f32 + 0.5) / n * rect.width();
        let h = peak.clamp(0.0, 1.0) * rect.height() / 2.0;
        p.line_segment([egui::pos2(x, rect.center().y - h), egui::pos2(x, rect.center().y + h)], Stroke::new(1.0, color));
    }
    if let Some(f) = fraction {
        let x = rect.left() + f * rect.width();
        p.line_segment([egui::pos2(x, rect.top()), egui::pos2(x, rect.bottom())], Stroke::new(2.0, ui.visuals().selection.bg_fill));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_metronome_clicks_every_beat_of_a_bar_of_the_chosen_length() {
        for beats in [2_u32, 3, 4, 6] {
            let rate = 8000;
            let mut player = click_player(rate, 240.0, beats);
            // 240 bpm at a 120 bpm sequence is twice the speed: a beat lasts 0.25 s.
            let (mut l, mut r) = (vec![0.0; 500], vec![0.0; 500]);
            let mut seen = Vec::new();
            let mut clicks = 0;
            for _ in 0..(rate as usize * 3 / 500) {
                player.render(&mut l, &mut r);
                clicks += l.iter().filter(|s| s.abs() > 0.05).count().min(1);
                let beat = player.current_position().1;
                if seen.last() != Some(&beat) {
                    seen.push(beat);
                }
            }
            assert!(seen.len() > beats as usize, "{beats} beats: the loop wraps, {seen:?}");
            assert!(seen.iter().all(|b| (0..beats as i32).contains(b)), "{beats} beats: {seen:?}");
            assert_eq!(seen[..beats as usize], (0..beats as i32).collect::<Vec<_>>()[..], "beats light in order");
            assert!(clicks > 0, "it clicks");
        }
    }

    #[test]
    fn tap_tempo_averages_the_intervals_and_restarts_after_a_pause() {
        let mut tap = TapTempo::default();
        assert_eq!(tap.tap(0.0), None);
        assert!((tap.tap(0.5).unwrap() - 120.0).abs() < 1e-9);
        // A slightly late third tap: mean interval 0.55 s.
        assert!((tap.tap(1.1).unwrap() - 60.0 / 0.55).abs() < 1e-9);
        assert_eq!(tap.tap(10.0), None, "a long pause starts a new count");
    }

    #[test]
    fn backing_peaks_follow_the_loudest_channel() {
        let track = BackingTrack { rate: 100, left: vec![0.5, 0.0, 0.0, 0.0], right: vec![0.0, 0.0, -0.9, 0.0] };
        assert_eq!(peaks(&track, 2), [0.5, 0.9]);
    }

    #[test]
    fn cents_zone_classifies_in_tune_near_and_out_of_tune() {
        assert_eq!(cents_zone(0.0), CentsZone::InTune);
        assert_eq!(cents_zone(-5.0), CentsZone::InTune);
        assert_eq!(cents_zone(5.0), CentsZone::InTune);
        assert_eq!(cents_zone(-10.0), CentsZone::Near);
        assert_eq!(cents_zone(15.0), CentsZone::Near);
        assert_eq!(cents_zone(-15.1), CentsZone::OutOfTune);
        assert_eq!(cents_zone(32.0), CentsZone::OutOfTune);
    }
}
