//! The inspector: song, current bar and current track properties. Every change is one editor command, so it is one undo step.

use super::Outcome;
use craft_ui::buttons::Button;
use craft_ui::contract::{Props as _, Show as _, ShowContainer as _};
use craft_ui::sections::Section;
use egui::Ui;
use guitarcraft_edit::{MasterBarUpdate, TrackUpdate};
use guitarcraft_engine::Document;
use guitarcraft_model::theory::{GM_INSTRUMENTS, NOTE_NAMES, TUNING_PRESETS};
use guitarcraft_model::{BarlineStyle, MasterBar, Score, TimeSignature, TrackFx};

const BARLINES: [(BarlineStyle, &str); 5] = [
    (BarlineStyle::Normal, "Normal"),
    (BarlineStyle::Double, "Double"),
    (BarlineStyle::Final, "Final"),
    (BarlineStyle::Dashed, "Dashed"),
    (BarlineStyle::Invisible, "Invisible"),
];
const DENOMINATORS: [i32; 6] = [1, 2, 4, 8, 16, 32];
const MAX_STRINGS: usize = 10;
/// A string added below the lowest one is tuned a fourth lower.
const NEW_STRING_DROP: i32 = 5;

fn note_name(midi: i32) -> String {
    format!("{}{}", NOTE_NAMES[midi.rem_euclid(12) as usize], midi.div_euclid(12) - 1)
}

/// The General MIDI program of track `index`, read the way the editor writes it.
fn program_of(score: &Score, index: usize) -> Option<i32> {
    let track = score.tracks.get(index)?;
    let slot = if score.midi_channels.len() == 64 {
        usize::try_from(((track.port - 1).max(0) * 16 + (track.channel - 1)).clamp(0, 63)).ok()?
    } else {
        index
    };
    score.midi_channels.get(slot).map(|c| c.instrument)
}

/// `count` strings: the tuning cut short, or extended downwards.
pub fn with_string_count(strings: &[i32], count: usize) -> Vec<i32> {
    let mut out: Vec<i32> = strings.iter().copied().take(count).collect();
    while out.len() < count {
        out.push((out.last().copied().unwrap_or(64) - NEW_STRING_DROP).max(0));
    }
    out
}

pub fn show(ui: &mut Ui, doc: &mut Document) -> Outcome {
    ui.set_min_width(280.0);
    let mut edited = false;
    egui::ScrollArea::vertical().auto_shrink(false).show(ui, |ui| {
        Section::new("Song").show(ui, |ui, _| edited |= song(ui, doc));
        Section::new("Bar").show(ui, |ui, _| edited |= bar(ui, doc));
        Section::new("Track").show(ui, |ui, _| edited |= track(ui, doc));
    });
    Outcome { edited, track: None }
}

fn song(ui: &mut Ui, doc: &mut Document) -> bool {
    let score = doc.score();
    let (title, artist, tempo) = (score.title.clone(), score.artist.clone(), score.tempo);
    let new_title = super::text(ui, "Title", &title);
    let new_artist = super::text(ui, "Artist", &artist);
    let new_tempo = super::number(ui, "Tempo (BPM)", tempo, 1..=999);
    let changed = new_title.is_some() || new_artist.is_some() || new_tempo.is_some();
    if changed {
        doc.editor_mut().update_song_metadata(new_title.as_deref(), None, new_artist.as_deref(), None, new_tempo);
    }
    changed
}

fn bar(ui: &mut Ui, doc: &mut Document) -> bool {
    let index = doc.editor().cursor().bar_index;
    let Some(mb) = doc.score().master_bars.get(index).cloned() else {
        ui.label("No bar.");
        return false;
    };
    ui.label(format!("Bar {}", index + 1));
    let mut update = MasterBarUpdate::default();
    let mut changed = false;
    ui.horizontal(|ui| {
        let ts = mb.time_signature;
        if let Some(n) = super::number(ui, "Beats per bar", ts.numerator, 1..=32) {
            update.time_signature = Some(TimeSignature { numerator: n, denominator: ts.denominator });
        }
        let mut den = ts.denominator;
        egui::ComboBox::from_label("Beat unit").selected_text(den.to_string()).show_ui(ui, |ui| {
            for d in DENOMINATORS {
                ui.selectable_value(&mut den, d, d.to_string());
            }
        });
        if den != ts.denominator {
            update.time_signature = Some(TimeSignature { numerator: ts.numerator, denominator: den });
        }
    });
    update.key_signature = super::number(ui, "Key (flats - / sharps +)", mb.key_signature, -7..=7);
    update.is_free_time = super::check(ui, "Free time", mb.is_free_time);
    if index == 0 {
        update.is_anacrusis = super::check(ui, "Pickup bar (anacrusis)", mb.is_anacrusis);
    }
    let mut style = mb.barline;
    egui::ComboBox::from_label("Barline").selected_text(BARLINES.iter().find(|b| b.0 == style).map_or("", |b| b.1)).show_ui(ui, |ui| {
        for (s, name) in BARLINES {
            ui.selectable_value(&mut style, s, name);
        }
    });
    if style != mb.barline {
        update.barline = Some(style);
    }
    let touched = update.time_signature.is_some()
        || update.key_signature.is_some()
        || update.is_free_time.is_some()
        || update.is_anacrusis.is_some()
        || update.barline.is_some();
    if touched {
        doc.editor_mut().update_master_bar(None, update);
        changed = true;
    }
    changed | width(ui, doc, &mb)
}

/// The manual bar width in percent of the automatic one, with a reset.
fn width(ui: &mut Ui, doc: &mut Document, mb: &MasterBar) -> bool {
    let percent = (mb.width_scale * 100.0).round() as i32;
    let (lo, hi) = ((MasterBar::MIN_WIDTH_SCALE * 100.0).round() as i32, (MasterBar::MAX_WIDTH_SCALE * 100.0).round() as i32);
    let mut changed = false;
    ui.horizontal(|ui| {
        if let Some(p) = super::number(ui, "Bar width %", percent, lo..=hi) {
            doc.editor_mut().set_bar_width_scale(p as f32 / 100.0, None);
            changed = true;
        }
        if Button::new("Default width").enabled(percent != 100).show(ui).clicked() {
            doc.editor_mut().reset_bar_width_scale(None);
            changed = true;
        }
    });
    changed
}

fn track(ui: &mut Ui, doc: &mut Document) -> bool {
    let index = doc.editor().cursor().track_index;
    let Some(t) = doc.score().tracks.get(index).cloned() else {
        ui.label("No track.");
        return false;
    };
    let program = program_of(doc.score(), index);
    let mut update = TrackUpdate { name: super::text(ui, "Name", &t.name), ..TrackUpdate::default() };
    if !t.is_percussion {
        let mut chosen = program.unwrap_or(25);
        let shown = GM_INSTRUMENTS.iter().find(|(p, _)| *p == chosen).map_or_else(|| format!("Program {chosen}"), |(_, n)| (*n).to_owned());
        egui::ComboBox::from_label("Instrument").selected_text(shown).show_ui(ui, |ui| {
            for (p, name) in GM_INSTRUMENTS {
                ui.selectable_value(&mut chosen, *p, *name);
            }
        });
        if Some(chosen) != program {
            update.midi_program = Some(chosen);
        }
        update.capo = super::number(ui, "Capo", t.capo, 0..=24);
        update.fret_count = super::number(ui, "Frets", t.fret_count, 12..=36);
    }
    let strings = if t.is_percussion { None } else { tuning(ui, &t.strings) };
    update.strings = strings;
    let touched =
        update.name.is_some() || update.midi_program.is_some() || update.capo.is_some() || update.fret_count.is_some() || update.strings.is_some();
    if touched {
        doc.editor_mut().update_current_track(update);
    }
    let mut changed = touched;
    if !t.is_percussion
        && let Some(on) = super::check(ui, "Grand staff (treble + bass)", t.grand_staff)
    {
        doc.editor_mut().set_current_track_grand_staff(on);
        changed = true;
    }
    changed | fx(ui, doc, t.fx)
}

/// The tuning editor: a preset list, the string count and one pitch per string; the new tuning once it changed.
fn tuning(ui: &mut Ui, strings: &[i32]) -> Option<Vec<i32>> {
    let mut next: Option<Vec<i32>> = None;
    let preset = TUNING_PRESETS.iter().find(|(_, p)| *p == strings).map_or("Custom", |(n, _)| *n);
    egui::ComboBox::from_label("Tuning preset").selected_text(preset).show_ui(ui, |ui| {
        for (name, pitches) in TUNING_PRESETS {
            if ui.selectable_label(*pitches == strings, *name).clicked() {
                next = Some(pitches.to_vec());
            }
        }
    });
    if let Some(count) = super::number(ui, "Strings", strings.len() as i32, 1..=MAX_STRINGS as i32) {
        next = Some(with_string_count(strings, count as usize));
    }
    for (i, &pitch) in strings.iter().enumerate() {
        ui.horizontal(|ui| {
            if let Some(p) = super::number(ui, &format!("String {} (MIDI)", i + 1), pitch, 0..=127) {
                let mut edited = next.clone().unwrap_or_else(|| strings.to_vec());
                edited[i] = p;
                next = Some(edited);
            }
            ui.label(note_name(pitch));
        });
    }
    next
}

/// Per-track effects: three EQ bands in dB, drive and reverb in percent.
fn fx(ui: &mut Ui, doc: &mut Document, fx: TrackFx) -> bool {
    let db = |v: f32| v.round() as i32;
    let pct = |v: f32| (v * 100.0).round() as i32;
    let mut next = fx;
    if let Some(v) = super::number(ui, "Low (dB)", db(fx.low_db), -12..=12) {
        next.low_db = v as f32;
    }
    if let Some(v) = super::number(ui, "Mid (dB)", db(fx.mid_db), -12..=12) {
        next.mid_db = v as f32;
    }
    if let Some(v) = super::number(ui, "High (dB)", db(fx.high_db), -12..=12) {
        next.high_db = v as f32;
    }
    if let Some(v) = super::number(ui, "Drive %", pct(fx.drive), 0..=100) {
        next.drive = v as f32 / 100.0;
    }
    if let Some(v) = super::number(ui, "Reverb %", pct(fx.reverb), 0..=100) {
        next.reverb = v as f32 / 100.0;
    }
    if next == fx {
        return false;
    }
    doc.editor_mut().set_current_track_fx(next);
    true
}

#[cfg(test)]
mod tests {
    use super::*;
    use guitarcraft_edit::ScoreEditor;

    #[test]
    fn a_tuning_edit_is_one_undo_step_and_fewer_strings_keep_the_rest() {
        let mut d = Document::new(ScoreEditor::blank_score("t", 120, 1));
        let before = d.score().tracks[0].strings.clone();
        d.editor_mut().update_current_track(TrackUpdate { strings: Some(with_string_count(&before, 4)), ..TrackUpdate::default() });
        assert_eq!(d.score().tracks[0].strings, before[..4]);
        assert!(d.editor_mut().undo());
        assert_eq!(d.score().tracks[0].strings, before);
        assert!(!d.editor().can_undo());
    }

    #[test]
    fn extra_strings_go_a_fourth_below_the_lowest() {
        assert_eq!(with_string_count(&[64, 59, 55, 50, 45, 40], 7).last(), Some(&35));
    }
}
