//! The tools panel: backing track, microphone tuner and a standalone metronome with tap tempo.

use crate::transport::{BackingState, Transport, click_sequence};
use craft_ui::buttons::{Button, ToggleButton};
use craft_ui::contract::{Bind, Props as _, Show as _};
use craft_ui::form::SliderField;
use egui::{Color32, Sense, Stroke, Ui, Vec2};
use guitarcraft_audio_out::{AudioIn, AudioOut};
use guitarcraft_playback::{BackingTrack, Player, PluckSynth};
use guitarcraft_tuner::{A4_HZ, PRESETS, TunerReading, YinPitchDetector};
use std::sync::{Arc, Mutex};
use std::time::Instant;

const PEAK_BUCKETS: usize = 600;
const TAP_RESET_S: f64 = 2.0;
const TAP_KEEP: usize = 6;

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

#[derive(Default)]
pub struct Tools {
    backing_path: String,
    backing_problem: Option<String>,
    tuner: Option<AudioIn>,
    tuner_problem: Option<String>,
    tuning: usize,
    a4_hz: Option<f64>,
    reading: Option<TunerReading>,
    metronome: Option<Audio>,
    metronome_bpm: Option<f64>,
    tap: TapTempo,
    started: Option<Instant>,
}

type Audio = (AudioOut, Arc<Mutex<Player>>);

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

    pub fn show(&mut self, ui: &mut Ui, transport: &mut Transport) {
        ui.collapsing("Backing track", |ui| self.backing(ui, transport));
        ui.collapsing("Tuner", |ui| self.tuner(ui));
        ui.collapsing("Metronome", |ui| self.metronome(ui));
    }

    fn backing(&mut self, ui: &mut Ui, transport: &mut Transport) {
        let label = ui.label("Audio file path (WAV, MP3, OGG, FLAC, …)");
        ui.horizontal(|ui| {
            ui.text_edit_singleline(&mut self.backing_path).labelled_by(label.id);
            if Button::new("Load").show(ui).clicked() {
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
            if Button::new("Remove").enabled(transport.settings.backing.is_some()).show(ui).clicked() {
                transport.settings.backing = None;
                transport.apply_live();
            }
        });
        if let Some(problem) = &self.backing_problem {
            ui.colored_label(ui.visuals().error_fg_color, problem);
        }
        let fraction = transport.backing_fraction();
        let Some(b) = &mut transport.settings.backing else {
            ui.label("No backing track loaded.");
            return;
        };
        ui.label(format!("{} · plays at its own speed, so it stays in step with the score at 100 % tempo", b.name));
        let before = (b.volume, b.offset_ms);
        SliderField::new("Backing volume", Bind::bound(&mut b.volume), 0.0..=1.0).show(ui);
        SliderField::new("Backing offset (ms)", Bind::bound(&mut b.offset_ms), -5000.0..=5000.0).step(10.0).show(ui);
        let changed = before != (b.volume, b.offset_ms);
        waveform(ui, &b.peaks, fraction);
        if changed {
            transport.apply_live();
        }
    }

    fn tuner(&mut self, ui: &mut Ui) {
        let on = self.tuner.is_some();
        let mut want = on;
        ToggleButton::new("Listen to the microphone", Bind::bound(&mut want)).id_salt("tuner_on").show(ui);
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
            ui.colored_label(ui.visuals().error_fg_color, problem);
        }
        let a4 = self.a4_hz.get_or_insert(f64::from(A4_HZ));
        SliderField::new("Concert pitch A4 (Hz)", Bind::bound(a4), 415.0..=466.0).step(1.0).show(ui);
        let a4 = *a4 as f32;
        let names: Vec<&str> = PRESETS.iter().map(|p| p.name).collect();
        ui.horizontal_wrapped(|ui| {
            for (i, name) in names.iter().enumerate() {
                let mut selected = self.tuning == i;
                if ToggleButton::new(*name, Bind::bound(&mut selected)).id_salt(("tuning", i)).show(ui).clicks > 0 {
                    self.tuning = i;
                }
            }
        });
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
                ui.label(format!("{}{} · {:.1} Hz · {:+.0} cents · {}", r.note_name, r.octave, r.frequency_hz, r.cents_off, cents_word(r)));
                needle(ui, r.cents_off);
                if let Some(preset) = PRESETS.get(self.tuning) {
                    let nearest = preset.midi_pitches.iter().zip(preset.string_labels).min_by_key(|(m, _)| (**m - r.midi_note).abs());
                    if let Some((_, label)) = nearest {
                        ui.label(format!("Nearest string in {}: {label}", preset.name));
                    }
                }
            }
            (None, true) => {
                ui.label("Listening… play a single note.");
            }
            (None, false) => {
                ui.label("Tuner off.");
            }
        }
    }

    fn metronome(&mut self, ui: &mut Ui) {
        let bpm = self.metronome_bpm.get_or_insert(100.0);
        let before = *bpm;
        SliderField::new("Tempo (bpm)", Bind::bound(bpm), 30.0..=240.0).step(1.0).show(ui);
        let bpm = *bpm;
        let running = self.metronome.is_some();
        let mut problem = None;
        ui.horizontal(|ui| {
            if Button::new(if running { "Stop metronome" } else { "Start metronome" }).show(ui).clicked() {
                if running {
                    self.metronome = None;
                } else {
                    match AudioOut::start(|rate| {
                        let mut player = Player::new(Box::new(PluckSynth::new(rate)), rate);
                        player.load(click_sequence());
                        player.set_loop_range(Some(0), Some(0));
                        player.set_metronome_enabled(true);
                        player.set_tempo_scale((bpm / 120.0) as f32);
                        player.play();
                        Ok(player)
                    }) {
                        Ok(audio) => self.metronome = Some(audio),
                        Err(e) => problem = Some(e),
                    }
                }
            }
            if Button::new("Tap tempo").show(ui).clicked() {
                let now = self.now_s();
                if let Some(tapped) = self.tap.tap(now) {
                    self.metronome_bpm = Some(tapped.clamp(30.0, 240.0).round());
                }
            }
        });
        if let Some(problem) = problem {
            ui.colored_label(ui.visuals().error_fg_color, problem);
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

fn cents_word(r: &TunerReading) -> &'static str {
    if r.in_tune {
        "in tune"
    } else if r.cents_off < 0.0 {
        "flat, tune up"
    } else {
        "sharp, tune down"
    }
}

/// A -50..+50 cents scale with a marker; the number is also written next to it.
fn needle(ui: &mut Ui, cents: f32) {
    let (rect, response) = ui.allocate_exact_size(Vec2::new(ui.available_width().min(360.0), 22.0), Sense::hover());
    response.widget_info(|| egui::WidgetInfo::labeled(egui::Role::Image, true, format!("Tuner needle, {cents:+.0} cents")));
    let text = ui.visuals().text_color();
    let p = ui.painter();
    p.rect_stroke(rect, 2.0, Stroke::new(1.0, text), egui::StrokeKind::Inside);
    p.line_segment([rect.center_top(), rect.center_bottom()], Stroke::new(1.0, text));
    let x = rect.center().x + cents.clamp(-50.0, 50.0) / 50.0 * rect.width() / 2.0;
    p.rect_filled(egui::Rect::from_center_size(egui::pos2(x, rect.center().y), Vec2::new(5.0, rect.height())), 1.0, ui.visuals().selection.bg_fill);
}

fn waveform(ui: &mut Ui, peaks: &[f32], fraction: Option<f32>) {
    let (rect, response) = ui.allocate_exact_size(Vec2::new(ui.available_width(), 56.0), Sense::hover());
    let at = fraction.map_or_else(String::new, |f| format!(", at {:.0}%", f * 100.0));
    response.widget_info(|| egui::WidgetInfo::labeled(egui::Role::Image, true, format!("Backing track waveform{at}")));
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
}
