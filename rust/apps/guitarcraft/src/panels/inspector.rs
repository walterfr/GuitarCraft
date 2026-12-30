//! The tabbed studio inspector: `Song` (metadata, bar properties, directions) and `Track` (management, instrument, amp/pedalboard FX, tuning).
//! Every edit runs through [`ScoreEditor`](guitarcraft_edit::ScoreEditor) or [`guitarcraft_engine::run`] as one undo step.

use super::Outcome;
use crate::settings::{SavedTuning, save_tuning};
use craft_ui::buttons::Button;
use craft_ui::choice::Checkbox;
use craft_ui::contract::{Bind, FieldLayout, Props as _, Show as _, ShowContainer as _};
use craft_ui::sections::Section;
use craft_ui::text::TextField;
use egui::Ui;
use guitarcraft_edit::{MasterBarUpdate, TrackUpdate};
use guitarcraft_engine::Document;
use guitarcraft_model::theory::{GM_INSTRUMENTS, NOTE_NAMES, TUNING_PRESETS};
use guitarcraft_model::{BarDirection, BarlineStyle, MasterBar, Score, TimeSignature, Track, TrackFx, TripletFeel};
use serde_json::json;

const BARLINES: [(BarlineStyle, &str); 5] = [
    (BarlineStyle::Normal, "Normal"),
    (BarlineStyle::Double, "Double"),
    (BarlineStyle::Final, "Final"),
    (BarlineStyle::Dashed, "Dashed"),
    (BarlineStyle::Invisible, "Invisible"),
];
const TRIPLET_FEELS: [(TripletFeel, &str); 3] = [(TripletFeel::None, "None"), (TripletFeel::Eighth, "Eighth"), (TripletFeel::Sixteenth, "Sixteenth")];
const DIRECTIONS: [BarDirection; 10] = [
    BarDirection::Segno,
    BarDirection::Coda,
    BarDirection::ToCoda,
    BarDirection::Dc,
    BarDirection::DcAlFine,
    BarDirection::DcAlCoda,
    BarDirection::Ds,
    BarDirection::DsAlCoda,
    BarDirection::DsAlFine,
    BarDirection::Fine,
];
const DENOMINATORS: [i32; 6] = [1, 2, 4, 8, 16, 32];
const TRANSPOSE_STEPS: [(i32, &str); 4] = [(-12, "-12"), (-1, "-1"), (1, "+1"), (12, "+12")];
const MAX_STRINGS: usize = 10;
/// A string added below the lowest one is tuned a fourth lower.
const NEW_STRING_DROP: i32 = 5;

#[derive(Clone, Copy, PartialEq, Eq, Default)]
enum Tab {
    #[default]
    Song,
    Track,
}

#[derive(Clone, Copy, Default)]
struct FxDraft {
    track_index: usize,
    committed: TrackFx,
    draft: TrackFx,
    dragging: bool,
}

pub fn note_name(midi: i32) -> String {
    format!("{}{}", NOTE_NAMES[midi.rem_euclid(12) as usize], midi.div_euclid(12) - 1)
}

/// Musical label for a key signature (`-7..=7`), e.g. `"0 (C / Am)"`, `"1# (G / Em)"`, `"1b (F / Dm)"`.
fn key_signature_label(key_sig: i32) -> String {
    match key_sig {
        -7 => "7b (Cb / Abm)".to_owned(),
        -6 => "6b (Gb / Ebm)".to_owned(),
        -5 => "5b (Db / Bbm)".to_owned(),
        -4 => "4b (Ab / Fm)".to_owned(),
        -3 => "3b (Eb / Cm)".to_owned(),
        -2 => "2b (Bb / Gm)".to_owned(),
        -1 => "1b (F / Dm)".to_owned(),
        0 => "0 (C / Am)".to_owned(),
        1 => "1# (G / Em)".to_owned(),
        2 => "2# (D / Bm)".to_owned(),
        3 => "3# (A / F#m)".to_owned(),
        4 => "4# (E / C#m)".to_owned(),
        5 => "5# (B / G#m)".to_owned(),
        6 => "6# (F# / D#m)".to_owned(),
        7 => "7# (C# / A#m)".to_owned(),
        other => other.to_string(),
    }
}

fn instrument_label(program: i32) -> String {
    GM_INSTRUMENTS.iter().find(|(p, _)| *p == program).map_or_else(
        || format!("{program:03} · {}", crate::i18n::tr_fmt("Program {n}", &[("n", &program.to_string())])),
        |(p, name)| format!("{p:03} · {}", crate::i18n::tr(name)),
    )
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

fn step_string_pitch(strings: &[i32], index: usize, delta: i32) -> Option<Vec<i32>> {
    let current = *strings.get(index)?;
    let updated = (current + delta).clamp(0, 127);
    if updated == current {
        return None;
    }
    let mut out = strings.to_vec();
    out[index] = updated;
    Some(out)
}

fn toggle_alternate_ending(mask: i32, ending: i32) -> i32 {
    if (1..=30).contains(&ending) { mask ^ (1 << (ending - 1)) } else { mask }
}

fn clean_fx(fx: TrackFx) -> TrackFx {
    TrackFx {
        low_db: fx.low_db.clamp(-12.0, 12.0),
        mid_db: fx.mid_db.clamp(-12.0, 12.0),
        high_db: fx.high_db.clamp(-12.0, 12.0),
        drive: fx.drive.clamp(0.0, 1.0),
        reverb: fx.reverb.clamp(0.0, 1.0),
    }
}

pub fn show(ui: &mut Ui, doc: &mut Document, tunings: &mut Vec<SavedTuning>) -> Outcome {
    ui.set_min_width(280.0);
    let tab = active_tab(ui);
    ui.separator();
    let mut outcome = Outcome::default();
    egui::ScrollArea::vertical().auto_shrink(false).show(ui, |ui| {
        outcome = match tab {
            Tab::Song => Outcome { edited: song_tab(ui, doc), ..Outcome::default() },
            Tab::Track => track_tab(ui, doc, tunings),
        };
    });
    outcome
}

/// One of the two tabs over the panel, each half of it wide.
fn wide_tab(ui: &mut Ui, size: egui::Vec2, (name, shown): (&str, &str), on: bool) -> bool {
    let (rect, response) = ui.allocate_exact_size(size, egui::Sense::click());
    response.widget_info(|| egui::WidgetInfo::selected(egui::Role::Button, true, on, name));
    let visuals = ui.visuals();
    let fill = if response.hovered() { visuals.widgets.hovered.bg_fill } else { visuals.widgets.inactive.weak_bg_fill };
    let (fill, color) = if on { (super::AMBER, super::INK) } else { (fill, visuals.text_color()) };
    ui.painter().rect_filled(rect, 0.0, fill);
    if response.has_focus() {
        ui.painter().rect_stroke(rect, 0.0, visuals.selection.stroke, egui::StrokeKind::Inside);
    }
    ui.painter().text(rect.center(), egui::Align2::CENTER_CENTER, shown, egui::FontId::proportional(12.0), color);
    response.clicked()
}

fn active_tab(ui: &mut Ui) -> Tab {
    let id = egui::Id::NULL.with("inspector_active_tab");
    let mut tab = ui.data_mut(|d| *d.get_temp_mut_or_default::<Tab>(id));
    ui.horizontal(|ui| {
        ui.spacing_mut().item_spacing.x = 0.0;
        let size = egui::vec2(ui.available_width() / 2.0, 28.0);
        for (candidate, name, shown) in
            [(Tab::Song, crate::i18n::tr("Song tab"), crate::i18n::tr("Song")), (Tab::Track, crate::i18n::tr("Track tab"), crate::i18n::tr("Track"))]
        {
            if wide_tab(ui, size, (&name, &shown.to_uppercase()), tab == candidate) {
                tab = candidate;
            }
        }
    });
    ui.data_mut(|d| d.insert_temp(id, tab));
    tab
}

fn song_tab(ui: &mut Ui, doc: &mut Document) -> bool {
    let mut edited = false;
    Section::new(crate::i18n::tr("Song Information")).show(ui, |ui, _| edited |= song_info(ui, doc));
    let bar_title = format!("{} {}", crate::i18n::tr("Bar"), doc.editor().cursor().bar_index + 1);
    Section::new(bar_title).show(ui, |ui, _| edited |= bar_properties(ui, doc));
    edited
}

fn song_info(ui: &mut Ui, doc: &mut Document) -> bool {
    let score = doc.score();
    let (title, subtitle, artist, album, tempo) =
        (score.title.clone(), score.subtitle.clone(), score.artist.clone(), score.album.clone(), score.tempo);
    let (words, music, copyright) = (score.words.clone(), score.music.clone(), score.copyright.clone());
    let new_title = super::text(ui, "Title", &title);
    let new_subtitle = super::text(ui, "Subtitle", &subtitle);
    let new_artist = super::text(ui, "Artist", &artist);
    let new_album = super::text(ui, "Album", &album);
    for (label, value) in
        [(crate::i18n::tr("Words"), words.as_str()), (crate::i18n::tr("Music"), music.as_str()), (crate::i18n::tr("Copyright"), copyright.as_str())]
    {
        if !value.is_empty() {
            ui.label(format!("{label}: {value}"));
        }
    }
    let new_tempo = super::number(ui, "Tempo (BPM)", tempo, 1..=999);
    let changed = new_title.is_some() || new_subtitle.is_some() || new_artist.is_some() || new_album.is_some() || new_tempo.is_some();
    if changed {
        doc.editor_mut().update_song_metadata(new_title.as_deref(), new_subtitle.as_deref(), new_artist.as_deref(), new_album.as_deref(), new_tempo);
    }
    changed
}

fn bar_properties(ui: &mut Ui, doc: &mut Document) -> bool {
    let index = doc.editor().cursor().bar_index;
    let Some(mb) = doc.score().master_bars.get(index).cloned() else {
        ui.label(crate::i18n::tr("No bar."));
        return false;
    };
    let mut update = MasterBarUpdate::default();
    bar_time_and_key(ui, &mb, &mut update);
    bar_marker_and_repeats(ui, &mb, &mut update);
    bar_feel_and_notation(ui, index, &mb, &mut update);
    let mut changed = has_bar_update(&update);
    if changed {
        doc.editor_mut().update_master_bar(None, update);
    }
    changed |= bar_directions(ui, doc, &mb);
    changed | width(ui, doc, &mb)
}

fn bar_time_and_key(ui: &mut Ui, mb: &MasterBar, update: &mut MasterBarUpdate) {
    let ts = mb.time_signature;
    let mut next_num = ts.numerator;
    let mut next_den = ts.denominator;
    ui.horizontal_wrapped(|ui| {
        if let Some(n) = super::number(ui, "Beats per bar", ts.numerator, 1..=32) {
            next_num = n;
        }
        egui::ComboBox::from_label(crate::i18n::tr("Beat unit")).selected_text(next_den.to_string()).show_ui(ui, |ui| {
            for d in DENOMINATORS {
                ui.selectable_value(&mut next_den, d, d.to_string());
            }
        });
    });
    if next_num != ts.numerator || next_den != ts.denominator {
        update.time_signature = Some(TimeSignature { numerator: next_num, denominator: next_den });
    }
    let mut key = mb.key_signature;
    egui::ComboBox::from_label(crate::i18n::tr("Key signature")).selected_text(key_signature_label(key)).show_ui(ui, |ui| {
        for k in -7..=7 {
            ui.selectable_value(&mut key, k, key_signature_label(k));
        }
    });
    if key != mb.key_signature {
        update.key_signature = Some(key);
    }
}

fn bar_marker_and_repeats(ui: &mut Ui, mb: &MasterBar, update: &mut MasterBarUpdate) {
    let current_marker = mb.marker.as_ref().map_or("", |m| m.title.as_str());
    ui.horizontal_wrapped(|ui| {
        if let Some(next_marker) = super::text(ui, "Section marker", current_marker) {
            if next_marker.trim().is_empty() {
                update.clear_marker = true;
            } else {
                update.marker_title = Some(next_marker);
            }
        }
        if mb.marker.is_some() && Button::new(crate::i18n::tr("Clear marker")).show(ui).clicked() {
            update.clear_marker = true;
        }
    });
    ui.horizontal_wrapped(|ui| {
        update.is_repeat_start = super::check(ui, "Repeat start", mb.is_repeat_start);
        update.repeat_count = super::number(ui, "Repeat count", mb.repeat_count, 0..=8);
    });
    ui.horizontal_wrapped(|ui| {
        ui.label(crate::i18n::tr("Alternate ending:"));
        for n in 1..=4 {
            let active = mb.alternate_ending_mask & (1 << (n - 1)) != 0;
            let mut on = active;
            Checkbox::new(Bind::bound(&mut on)).label(n.to_string()).description(crate::i18n::tr("Alternate ending")).show(ui);
            if on != active {
                update.alternate_ending_mask = Some(toggle_alternate_ending(mb.alternate_ending_mask, n));
            }
        }
    });
}

fn bar_feel_and_notation(ui: &mut Ui, index: usize, mb: &MasterBar, update: &mut MasterBarUpdate) {
    let mut feel = mb.triplet_feel;
    let feel_label = TRIPLET_FEELS.iter().find(|(f, _)| *f == feel).map_or("None", |(_, n)| *n);
    egui::ComboBox::from_label(crate::i18n::tr("Triplet feel")).selected_text(crate::i18n::tr(feel_label)).show_ui(ui, |ui| {
        for (f, name) in TRIPLET_FEELS {
            ui.selectable_value(&mut feel, f, crate::i18n::tr(name));
        }
    });
    if feel != mb.triplet_feel {
        update.triplet_feel = Some(feel);
    }
    update.is_free_time = super::check(ui, "Free time", mb.is_free_time);
    if index == 0 {
        update.is_anacrusis = super::check(ui, "Pickup bar (anacrusis)", mb.is_anacrusis);
    }
    let mut style = mb.barline;
    egui::ComboBox::from_label(crate::i18n::tr("Barline"))
        .selected_text(crate::i18n::tr(BARLINES.iter().find(|b| b.0 == style).map_or("", |b| b.1)))
        .show_ui(ui, |ui| {
            for (s, name) in BARLINES {
                ui.selectable_value(&mut style, s, crate::i18n::tr(name));
            }
        });
    if style != mb.barline {
        update.barline = Some(style);
    }
}

fn has_bar_update(u: &MasterBarUpdate) -> bool {
    u.time_signature.is_some()
        || u.key_signature.is_some()
        || u.is_repeat_start.is_some()
        || u.repeat_count.is_some()
        || u.alternate_ending_mask.is_some()
        || u.marker_title.is_some()
        || u.clear_marker
        || u.triplet_feel.is_some()
        || u.is_free_time.is_some()
        || u.is_anacrusis.is_some()
        || u.barline.is_some()
}

fn bar_directions(ui: &mut Ui, doc: &mut Document, mb: &MasterBar) -> bool {
    let mut changed = false;
    ui.label(crate::i18n::tr("Directions"));
    ui.horizontal_wrapped(|ui| {
        for dir in DIRECTIONS {
            let active = mb.directions.contains(&dir);
            if super::toggle(ui, dir.label(), ("bar-dir", dir.label()), active).is_some() {
                doc.editor_mut().toggle_master_bar_direction(dir);
                changed = true;
            }
        }
    });
    changed
}

/// The manual bar width in percent of the automatic one, with a reset.
fn width(ui: &mut Ui, doc: &mut Document, mb: &MasterBar) -> bool {
    let percent = (mb.width_scale * 100.0).round() as i32;
    let (lo, hi) = ((MasterBar::MIN_WIDTH_SCALE * 100.0).round() as i32, (MasterBar::MAX_WIDTH_SCALE * 100.0).round() as i32);
    let mut changed = false;
    ui.horizontal_wrapped(|ui| {
        if let Some(p) = super::number(ui, "Bar width %", percent, lo..=hi) {
            doc.editor_mut().set_bar_width_scale(p as f32 / 100.0, None);
            changed = true;
        }
        if Button::new(crate::i18n::tr("Default width")).enabled(percent != 100).show(ui).clicked() {
            doc.editor_mut().reset_bar_width_scale(None);
            changed = true;
        }
    });
    changed
}

fn track_tab(ui: &mut Ui, doc: &mut Document, tunings: &mut Vec<SavedTuning>) -> Outcome {
    if doc.score().tracks.is_empty() {
        ui.label(crate::i18n::tr("No track."));
        return Outcome::default();
    }
    let mut outcome = Outcome::default();
    Section::new(crate::i18n::tr("Manage Track")).show(ui, |ui, _| outcome = manage_track(ui, doc));
    let index = doc.editor().cursor().track_index;
    let Some(track) = doc.score().tracks.get(index).cloned() else {
        ui.label(crate::i18n::tr("No track."));
        return outcome;
    };
    Section::new(crate::i18n::tr("Track & Instrument")).show(ui, |ui, _| outcome.edited |= track_instrument(ui, doc, index, &track));
    Section::new(crate::i18n::tr("Track Effects (Amp & Pedalboard)")).show(ui, |ui, _| outcome.effects |= fx_pedalboard(ui, doc, index, track.fx));
    if !track.is_percussion {
        Section::new(crate::i18n::tr("Tuning")).show(ui, |ui, _| outcome.edited |= track_tuning(ui, doc, &track.strings, tunings));
    }
    outcome
}

fn manage_track(ui: &mut Ui, doc: &mut Document) -> Outcome {
    let index = doc.editor().cursor().track_index;
    let count = doc.score().tracks.len();
    ui.label(crate::i18n::tr_fmt("Track {n} of {count}", &[("n", &(index + 1).to_string()), ("count", &count.to_string())]));
    let mut changed = false;
    ui.horizontal_wrapped(|ui| {
        if Button::new(crate::i18n::tr("+ Add track")).show(ui).clicked() {
            doc.editor_mut().add_track(&format!("Track {}", count + 1), false, &[], 25);
            changed = true;
        }
        if Button::new(crate::i18n::tr("+ Add drum track")).show(ui).clicked() {
            doc.editor_mut().add_track(&crate::i18n::tr("Drums"), true, &[], 0);
            changed = true;
        }
        if Button::new(crate::i18n::tr("Duplicate")).show(ui).clicked() {
            doc.editor_mut().duplicate_current_track();
            changed = true;
        }
        if Button::new(crate::i18n::tr("Move up")).enabled(index > 0).show(ui).clicked() {
            changed |= doc.editor_mut().move_current_track(-1);
        }
        if Button::new(crate::i18n::tr("Move down")).enabled(index + 1 < count).show(ui).clicked() {
            changed |= doc.editor_mut().move_current_track(1);
        }
        if Button::new(crate::i18n::tr("Delete track")).enabled(count > 1).show(ui).clicked() {
            changed |= doc.editor_mut().delete_current_track();
        }
    });
    if changed { Outcome { edited: true, track: Some(doc.editor().cursor().track_index), ..Outcome::default() } } else { Outcome::default() }
}

fn track_instrument(ui: &mut Ui, doc: &mut Document, index: usize, track: &Track) -> bool {
    let program = program_of(doc.score(), index);
    let mut update = TrackUpdate { name: super::text(ui, "Name", &track.name), ..TrackUpdate::default() };
    if let Some(on) = super::check(ui, "Percussion / Drums", track.is_percussion) {
        update.is_percussion = Some(on);
    }
    if !track.is_percussion {
        let mut chosen = program.unwrap_or(25);
        egui::ComboBox::from_label(crate::i18n::tr("Instrument")).selected_text(instrument_label(chosen)).show_ui(ui, |ui| {
            for (p, _) in GM_INSTRUMENTS {
                ui.selectable_value(&mut chosen, *p, instrument_label(*p));
            }
        });
        if Some(chosen) != program {
            update.midi_program = Some(chosen);
        }
        update.capo = super::number(ui, "Capo", track.capo, 0..=24);
        update.fret_count = super::number(ui, "Frets", track.fret_count, 12..=36);
    }
    let mut changed = update.name.is_some()
        || update.is_percussion.is_some()
        || update.midi_program.is_some()
        || update.capo.is_some()
        || update.fret_count.is_some();
    if changed {
        doc.editor_mut().update_current_track(update);
    }
    if !track.is_percussion {
        if let Some(on) = super::check(ui, "Grand staff (treble + bass)", track.grand_staff) {
            doc.editor_mut().set_current_track_grand_staff(on);
            changed = true;
        }
        changed |= track_transpose_and_fingering(ui, doc, !track.strings.is_empty());
    }
    changed
}

fn track_transpose_and_fingering(ui: &mut Ui, doc: &mut Document, has_strings: bool) -> bool {
    let mut changed = false;
    ui.horizontal_wrapped(|ui| {
        ui.label(crate::i18n::tr("Transpose:"));
        for (semitones, label) in TRANSPOSE_STEPS {
            if Button::new(label).enabled(has_strings).show(ui).clicked()
                && guitarcraft_engine::run(doc, "track.transpose", &json!({ "semitones": semitones })).is_ok()
            {
                changed = true;
            }
        }
        if Button::new(crate::i18n::tr("Optimize fingerings")).enabled(has_strings).show(ui).clicked()
            && guitarcraft_engine::run(doc, "track.optimize_fingering", &json!({ "selection_only": doc.editor().selection().is_some() })).is_ok()
        {
            changed = true;
        }
    });
    changed
}

fn fx_slider(ui: &mut Ui, label: &str, value: &mut f32, range: std::ops::RangeInclusive<f32>, step: f64, dragging: &mut bool) -> bool {
    let resp = ui.add(egui::Slider::new(value, range).text(crate::i18n::tr(label)).step_by(step));
    if resp.drag_started() || resp.dragged() {
        *dragging = true;
    }
    resp.drag_stopped() || (resp.changed() && !resp.dragged())
}

/// The three bands of the equaliser; whether one was let go of or stepped, and so is to be set.
fn eq_sliders(ui: &mut Ui, fx: &mut TrackFx, dragging: &mut bool) -> bool {
    let mut commit = false;
    commit |= fx_slider(ui, "Low EQ (dB)", &mut fx.low_db, -12.0..=12.0, 0.5, dragging);
    commit |= fx_slider(ui, "Mid EQ (dB)", &mut fx.mid_db, -12.0..=12.0, 0.5, dragging);
    commit |= fx_slider(ui, "High EQ (dB)", &mut fx.high_db, -12.0..=12.0, 0.5, dragging);
    commit
}

/// The equaliser of a track by itself, for the track bar: the effects to set, if any.
pub(super) fn equalizer(ui: &mut Ui, fx: TrackFx) -> Option<TrackFx> {
    let id = ui.scope_id().with("eq draft");
    let mut draft = ui.data(|d| d.get_temp(id)).unwrap_or(fx);
    let mut dragging = false;
    let mut commit = eq_sliders(ui, &mut draft, &mut dragging);
    let flat = TrackFx { low_db: 0.0, mid_db: 0.0, high_db: 0.0, ..fx };
    // egui's own button: craft's does not take the measuring pass of a popup.
    if ui.add_enabled(fx != flat, egui::Button::new(crate::i18n::tr("Flat"))).clicked() {
        (draft, commit) = (flat, true);
    }
    // The score's values again once no slider is held.
    ui.data_mut(|d| {
        if dragging && !commit {
            d.insert_temp(id, draft);
        } else {
            d.remove::<TrackFx>(id);
        }
    });
    commit.then(|| clean_fx(draft)).filter(|next| *next != fx)
}

/// Per-track amp & pedalboard effects: drive (%), 3-band EQ (dB), and reverb (%).
fn fx_pedalboard(ui: &mut Ui, doc: &mut Document, track_index: usize, fx: TrackFx) -> bool {
    let id = egui::Id::NULL.with("inspector_fx_draft");
    let mut state = ui.data_mut(|d| *d.get_temp_mut_or_default::<FxDraft>(id));
    if !state.dragging && (state.track_index != track_index || state.committed != fx) {
        state = FxDraft { track_index, committed: fx, draft: fx, dragging: false };
    }
    let mut dragging = false;
    let mut commit = false;
    let mut drive_pct = state.draft.drive * 100.0;
    commit |= fx_slider(ui, "Drive (%)", &mut drive_pct, 0.0..=100.0, 1.0, &mut dragging);
    state.draft.drive = drive_pct / 100.0;
    commit |= eq_sliders(ui, &mut state.draft, &mut dragging);
    let mut reverb_pct = state.draft.reverb * 100.0;
    commit |= fx_slider(ui, "Reverb (%)", &mut reverb_pct, 0.0..=100.0, 1.0, &mut dragging);
    state.draft.reverb = reverb_pct / 100.0;
    state.dragging = dragging;

    let mut changed = false;
    if commit {
        let next = clean_fx(state.draft);
        state.dragging = false;
        state.committed = next;
        state.draft = next;
        if next != fx {
            doc.editor_mut().set_current_track_fx(next);
            changed = true;
        }
    }
    if Button::new(crate::i18n::tr("Reset FX")).enabled(fx != TrackFx::default()).show(ui).clicked() {
        let default_fx = TrackFx::default();
        doc.editor_mut().set_current_track_fx(default_fx);
        state = FxDraft { track_index, committed: default_fx, draft: default_fx, dragging: false };
        changed = true;
    }
    ui.data_mut(|d| d.insert_temp(id, state));
    changed
}

/// The tuning editor: a preset list, string count stepper, and one row per string with semitone steppers.
fn track_tuning(ui: &mut Ui, doc: &mut Document, strings: &[i32], tunings: &mut Vec<SavedTuning>) -> bool {
    let mut next: Option<Vec<i32>> = None;
    let preset = TUNING_PRESETS.iter().find(|(_, p)| *p == strings).map_or("Custom", |(n, _)| *n);
    egui::ComboBox::from_label(crate::i18n::tr("Tuning preset")).selected_text(crate::i18n::tr(preset)).show_ui(ui, |ui| {
        for (name, pitches) in TUNING_PRESETS {
            if ui.selectable_label(*pitches == strings, crate::i18n::tr(name)).clicked() {
                next = Some(pitches.to_vec());
            }
        }
    });
    ui.horizontal_wrapped(|ui| {
        ui.label(crate::i18n::tr("Strings:"));
        ui.push_id("string-count-stepper", |ui| {
            let fewer = Button::new(crate::i18n::tr("Fewer strings")).painted("-");
            if fewer.enabled(strings.len() > 1).show(ui).clicked() {
                next = Some(with_string_count(strings, strings.len() - 1));
            }
            ui.label(strings.len().to_string());
            let more = Button::new(crate::i18n::tr("More strings")).painted("+");
            if more.enabled(strings.len() < MAX_STRINGS).show(ui).clicked() {
                next = Some(with_string_count(strings, strings.len() + 1));
            }
        });
    });
    for (i, &pitch) in strings.iter().enumerate() {
        ui.horizontal_wrapped(|ui| {
            ui.label(format!("{}:", i + 1));
            ui.push_id(("string-tune", i), |ui| {
                let n = (i + 1).to_string();
                let lower = Button::new(crate::i18n::tr_fmt("String {n}, lower", &[("n", &n)])).painted("-");
                if lower.enabled(pitch > 0).show(ui).clicked() {
                    next = step_string_pitch(strings, i, -1);
                }
                ui.label(note_name(pitch));
                let higher = Button::new(crate::i18n::tr_fmt("String {n}, higher", &[("n", &n)])).painted("+");
                if higher.enabled(pitch < 127).show(ui).clicked() {
                    next = step_string_pitch(strings, i, 1);
                }
            });
        });
    }
    saved_tunings(ui, strings, tunings, &mut next);
    if let Some(updated) = next {
        doc.editor_mut().update_current_track(TrackUpdate { strings: Some(updated), ..TrackUpdate::default() });
        return true;
    }
    false
}

/// The user's saved tunings: pick one for this track, save the current one under a name, or delete one.
fn saved_tunings(ui: &mut Ui, strings: &[i32], tunings: &mut Vec<SavedTuning>, next: &mut Option<Vec<i32>>) {
    for t in tunings.iter() {
        if ui
            .selectable_label(
                t.strings == strings,
                format!("{}  {}", t.name, t.strings.iter().rev().map(|&p| note_name(p)).collect::<Vec<_>>().join(" ")),
            )
            .clicked()
        {
            *next = Some(t.strings.clone());
        }
    }
    let draft_id = ui.scope_id().with("tuning-name");
    let mut name: String = ui.data_mut(|d| d.get_temp(draft_id).unwrap_or_default());
    let label = crate::i18n::tr("Tuning name");
    super::labelled(ui, label.clone(), FieldLayout::Above, |ui| TextField::new(label.clone(), Bind::bound(&mut name)).show(ui));
    if Button::new(crate::i18n::tr("Save tuning")).enabled(!name.trim().is_empty()).show(ui).clicked() {
        save_tuning(tunings, &name, strings);
        name.clear();
    }
    ui.data_mut(|d| d.insert_temp(draft_id, name));
    if !tunings.is_empty() {
        ui.label(crate::i18n::tr("Delete saved tuning:"));
        let mut doomed = None;
        ui.horizontal_wrapped(|ui| {
            for (i, t) in tunings.iter().enumerate() {
                if Button::new(format!("× {}", t.name)).show(ui).clicked() {
                    doomed = Some(i);
                }
            }
        });
        if let Some(i) = doomed {
            tunings.remove(i);
        }
    }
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

    #[test]
    fn key_signature_labels_cover_flats_neutral_and_sharps() {
        assert_eq!(key_signature_label(0), "0 (C / Am)");
        assert_eq!(key_signature_label(1), "1# (G / Em)");
        assert_eq!(key_signature_label(-1), "1b (F / Dm)");
        assert_eq!(key_signature_label(7), "7# (C# / A#m)");
        assert_eq!(key_signature_label(-7), "7b (Cb / Abm)");
    }

    #[test]
    fn fx_clamping_and_reset_work_through_editor_with_undo() {
        let mut d = Document::new(ScoreEditor::blank_score("t", 120, 1));
        let dirty = clean_fx(TrackFx { low_db: 20.0, mid_db: -20.0, high_db: 3.5, drive: 1.5, reverb: -0.2 });
        assert_eq!(dirty, TrackFx { low_db: 12.0, mid_db: -12.0, high_db: 3.5, drive: 1.0, reverb: 0.0 });
        d.editor_mut().set_current_track_fx(dirty);
        assert_eq!(d.score().tracks[0].fx, dirty);
        d.editor_mut().set_current_track_fx(TrackFx::default());
        assert_eq!(d.score().tracks[0].fx, TrackFx::default());
        assert!(d.editor_mut().undo());
        assert_eq!(d.score().tracks[0].fx, dirty);
    }

    #[test]
    fn step_string_pitch_and_alternate_ending_bitmask_preserve_neighbors() {
        let strings = vec![64, 59, 55, 50, 45, 40];
        assert_eq!(step_string_pitch(&strings, 5, -2), Some(vec![64, 59, 55, 50, 45, 38]));
        assert_eq!(step_string_pitch(&[0], 0, -1), None);
        assert_eq!(step_string_pitch(&[127], 0, 1), None);

        let mut mask = toggle_alternate_ending(0, 1);
        mask = toggle_alternate_ending(mask, 3);
        assert_eq!(mask, 0b0101);
        assert_eq!(toggle_alternate_ending(mask, 1), 0b0100);
    }

    #[test]
    fn track_management_actions_update_track_count_and_undo() {
        let mut d = Document::new(ScoreEditor::blank_score("t", 120, 1));
        d.editor_mut().add_track("Bass", false, &[43, 38, 33, 28], 33);
        assert_eq!(d.score().tracks.len(), 2);
        assert_eq!(d.editor().cursor().track_index, 1);
        assert!(d.editor_mut().move_current_track(-1));
        assert_eq!(d.editor().cursor().track_index, 0);
        assert_eq!(d.score().tracks[0].name, "Bass");
        assert!(d.editor_mut().delete_current_track());
        assert_eq!(d.score().tracks.len(), 1);
        assert!(!d.editor_mut().delete_current_track());
    }
}
