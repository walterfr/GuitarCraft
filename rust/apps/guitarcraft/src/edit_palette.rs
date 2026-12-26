//! The 8-section studio editing palette: voices/history, duration/rhythm, frets/beats, effects/articulations,
//! grace/fingering, dynamics, text/chord, and bar tools over the engine's command registry.

use crate::dialogs::Open;
use craft_ui::buttons::{Button, ToggleButton};
use craft_ui::contract::{Bind, FieldLayout, Props as _, Show as _, ShowContainer as _};
use craft_ui::sections::Section;
use craft_ui::text::TextField;
use egui::Ui;
use guitarcraft_edit::BendPreset;
use guitarcraft_engine::{Document, is_enabled};
use guitarcraft_model::{
    Beat, BrushDirection, Duration, ForcedAccidental, HarmonicType, LeftHandFinger, Note, PickStroke, RightHandFinger, SlideType, dynamic_name,
};
use serde_json::{Value, json};

/// A command the user asked for: its id and arguments.
pub struct Request {
    pub id: &'static str,
    pub args: Value,
}

/// What the editing palette asked for this frame: an engine command or a modal dialog.
#[derive(Default)]
pub struct Outcome {
    pub request: Option<Request>,
    pub dialog: Option<Open>,
}

const DURATIONS: [(&str, &str, Duration); 7] = [
    ("1/1", "whole", Duration::Whole),
    ("1/2", "half", Duration::Half),
    ("1/4", "quarter", Duration::Quarter),
    ("1/8", "eighth", Duration::Eighth),
    ("1/16", "sixteenth", Duration::Sixteenth),
    ("1/32", "thirty_second", Duration::ThirtySecond),
    ("1/64", "sixty_fourth", Duration::SixtyFourth),
];

const BENDS: [(&str, &str, BendPreset); 7] = [
    ("No bend", "none", BendPreset::None),
    ("Bend 1/4", "quarter", BendPreset::Quarter),
    ("Bend 1/2", "half", BendPreset::Half),
    ("Bend full", "full", BendPreset::Full),
    ("Bend and release", "full_release", BendPreset::FullRelease),
    ("Pre-bend", "pre_bend", BendPreset::PreBend),
    ("Bend 1.5", "one_and_half", BendPreset::OneAndHalf),
];

const SLIDES: [(&str, &str, SlideType); 6] = [
    ("Shift", "shift", SlideType::Shift),
    ("Legato", "legato", SlideType::Legato),
    ("In ↓", "in_below", SlideType::InBelow),
    ("In ↑", "in_above", SlideType::InAbove),
    ("Out ↓", "out_down", SlideType::OutDown),
    ("Out ↑", "out_up", SlideType::OutUp),
];

const HARMONICS: [(&str, &str, HarmonicType); 5] = [
    ("Natural harmonic", "natural", HarmonicType::Natural),
    ("Artificial harmonic", "artificial", HarmonicType::Artificial),
    ("Pinch harmonic", "pinch", HarmonicType::Pinch),
    ("Tap harmonic", "tapped", HarmonicType::Tapped),
    ("Semi harmonic", "semi", HarmonicType::Semi),
];

const LEFT_FINGERS: [(&str, &str, LeftHandFinger); 5] = [
    ("T", "thumb", LeftHandFinger::Thumb),
    ("1", "index", LeftHandFinger::Index),
    ("2", "middle", LeftHandFinger::Middle),
    ("3", "ring", LeftHandFinger::Ring),
    ("4", "pinky", LeftHandFinger::Pinky),
];

const RIGHT_FINGERS: [(&str, &str, RightHandFinger); 5] = [
    ("p", "p", RightHandFinger::P),
    ("i", "i", RightHandFinger::I),
    ("m", "m", RightHandFinger::M),
    ("a", "a", RightHandFinger::A),
    ("c", "c", RightHandFinger::C),
];

const DYNAMICS: [(&str, i32); 8] = [("ppp", 15), ("pp", 31), ("p", 47), ("mp", 63), ("mf", 79), ("f", 95), ("ff", 111), ("fff", 127)];

#[derive(Clone, Default, PartialEq, Eq)]
struct TextDraft {
    key: (usize, usize, usize, usize),
    synced_beat_text: String,
    draft: String,
}

/// The beat and the note under the cursor.
fn under_cursor(doc: &Document) -> (Option<&Beat>, Option<&Note>) {
    let c = doc.editor().cursor();
    let beat = doc
        .score()
        .tracks
        .get(c.track_index)
        .and_then(|t| t.bars.get(c.bar_index))
        .and_then(|b| b.voices.get(c.voice_index))
        .and_then(|v| v.beats.get(c.beat_index));
    (beat, beat.and_then(|b| b.notes.iter().find(|n| n.string == c.string)))
}

fn ask(out: &mut Outcome, id: &'static str, args: Value) {
    out.request = Some(Request { id, args });
}

/// One toggle button showing `on`; true when it was clicked. `about` tells apart labels that repeat ("p", "1").
fn toggle(ui: &mut Ui, salt: impl std::hash::Hash + std::fmt::Debug, label: &str, (on, enabled): (bool, bool), about: &str) -> bool {
    let mut value = on;
    let mut button = ToggleButton::new(crate::i18n::tr(label), Bind::bound(&mut value)).id_salt(salt).enabled(enabled);
    if !about.is_empty() {
        button = button.description(crate::i18n::tr(about));
    }
    button.show(ui).clicks > 0
}

fn action_button(ui: &mut Ui, label: &str, enabled: bool) -> bool {
    Button::new(crate::i18n::tr(label)).enabled(enabled).show(ui).clicked()
}

/// A row of toggles under an optional heading; returns the index of the clicked one.
fn group(ui: &mut Ui, scope: &str, heading: &str, buttons: &[(&str, bool, bool)]) -> Option<usize> {
    if !heading.is_empty() {
        ui.label(crate::i18n::tr(heading));
    }
    ui.horizontal_wrapped(|ui| {
        let about = if scope == "dynamics" { "Dynamics" } else { heading };
        buttons
            .iter()
            .enumerate()
            .filter_map(|(i, (label, on, enabled))| toggle(ui, (scope, heading, i), label, (*on, *enabled), about).then_some(i))
            .last()
    })
    .inner
}

fn section_voices(ui: &mut Ui, doc: &Document, out: &mut Outcome) {
    let voice = doc.editor().cursor().voice_index;
    let voices: Vec<_> = (0..4).map(|v| (["V1", "V2", "V3", "V4"][v], voice == v, is_enabled(doc, "navigate.select_voice"))).collect();
    if let Some(i) = group(ui, "voices", "", &voices) {
        ask(out, "navigate.select_voice", json!({ "voice": i + 1 }));
    }
    ui.horizontal_wrapped(|ui| {
        if action_button(ui, "Undo edit", is_enabled(doc, "edit.undo")) {
            ask(out, "edit.undo", json!({}));
        }
        if action_button(ui, "Redo edit", is_enabled(doc, "edit.redo")) {
            ask(out, "edit.redo", json!({}));
        }
    });
}

fn section_duration(ui: &mut Ui, doc: &Document, beat: Option<&Beat>, out: &mut Outcome) {
    let duration = beat.map(|b| b.duration);
    let buttons: Vec<_> = DURATIONS.iter().map(|(label, _, d)| (*label, duration == Some(*d), is_enabled(doc, "beat.set_duration"))).collect();
    if let Some(i) = group(ui, "duration", "Note value", &buttons) {
        ask(out, "beat.set_duration", json!({ "duration": DURATIONS[i].1 }));
    }
    ui.horizontal_wrapped(|ui| {
        if action_button(ui, "Shorter", is_enabled(doc, "beat.shorter")) {
            ask(out, "beat.shorter", json!({}));
        }
        if action_button(ui, "Longer", is_enabled(doc, "beat.longer")) {
            ask(out, "beat.longer", json!({}));
        }
    });
    let tuplet = beat.and_then(|b| b.tuplet).map(|t| (t.enters, t.times));
    let rhythm = [
        ("Dot", beat.is_some_and(|b| b.is_dotted), is_enabled(doc, "beat.toggle_dot")),
        ("Double dot", beat.is_some_and(|b| b.is_double_dotted), is_enabled(doc, "beat.toggle_double_dot")),
        ("Triplet", tuplet == Some((3, 2)), is_enabled(doc, "beat.toggle_triplet")),
        ("Quintuplet", tuplet == Some((5, 4)), is_enabled(doc, "beat.set_tuplet")),
        ("Septuplet", tuplet == Some((7, 4)), is_enabled(doc, "beat.set_tuplet")),
        ("Sextuplet", tuplet == Some((6, 4)), is_enabled(doc, "beat.set_tuplet")),
        ("Nonuplet", tuplet == Some((9, 8)), is_enabled(doc, "beat.set_tuplet")),
        ("Rest", beat.is_some_and(|b| b.is_rest), is_enabled(doc, "beat.toggle_rest")),
    ];
    match group(ui, "rhythm", "Rhythm", &rhythm) {
        Some(0) => ask(out, "beat.toggle_dot", json!({})),
        Some(1) => ask(out, "beat.toggle_double_dot", json!({})),
        Some(2) => ask(out, "beat.toggle_triplet", json!({})),
        Some(i @ 3..=6) => {
            let (enters, times) = EXTRA_TUPLETS[i - 3];
            if tuplet == Some((enters, times)) {
                ask(out, "beat.clear_tuplet", json!({}));
            } else {
                ask(out, "beat.set_tuplet", json!({ "enters": enters, "times": times }));
            }
        }
        Some(7) => ask(out, "beat.toggle_rest", json!({})),
        _ => {}
    }
}

/// The tuplets the rhythm buttons after the triplet set, in button order: 5:4, 7:4, 6:4, 9:8.
const EXTRA_TUPLETS: [(i32, i32); 4] = [(5, 4), (7, 4), (6, 4), (9, 8)];

/// Highest fret a button is drawn for, as in the reference palette.
const PALETTE_FRETS: i32 = 24;

fn section_frets(ui: &mut Ui, doc: &Document, note: Option<&Note>, out: &mut Outcome) {
    let fret_enabled = is_enabled(doc, "note.set_fret");
    let frets = doc.score().tracks.get(doc.editor().cursor().track_index).map_or(PALETTE_FRETS, |t| t.fret_count);
    ui.horizontal_wrapped(|ui| {
        for fret in 0..=PALETTE_FRETS {
            let active = note.is_some_and(|n| n.fret == fret);
            if toggle(ui, ("fret", fret), &fret.to_string(), (active, fret_enabled && fret <= frets), "Fret") {
                ask(out, "note.set_fret", json!({ "fret": fret }));
            }
        }
    });
    ui.horizontal_wrapped(|ui| {
        if action_button(ui, "Del note", is_enabled(doc, "note.delete")) {
            ask(out, "note.delete", json!({}));
        }
        if action_button(ui, "+Beat", is_enabled(doc, "beat.insert_after")) {
            ask(out, "beat.insert_after", json!({}));
        }
        if action_button(ui, "-Beat", is_enabled(doc, "beat.delete")) {
            ask(out, "beat.delete", json!({}));
        }
        if action_button(ui, "Str ↑", is_enabled(doc, "note.shift_string_up")) {
            ask(out, "note.shift_string_up", json!({}));
        }
        if action_button(ui, "Str ↓", is_enabled(doc, "note.shift_string_down")) {
            ask(out, "note.shift_string_down", json!({}));
        }
        let acc_on = note.is_some_and(|n| n.forced_accidental != ForcedAccidental::None);
        if toggle(ui, ("frets", "accidental"), "Accidental", (acc_on, is_enabled(doc, "note.cycle_accidental")), "") {
            ask(out, "note.cycle_accidental", json!({}));
        }
    });
}

fn section_effects(ui: &mut Ui, doc: &Document, beat: Option<&Beat>, note: Option<&Note>, out: &mut Outcome) {
    let can = |id| is_enabled(doc, id);
    let fx = note.map(|n| &n.effects);
    let articulations = [
        ("Tie", note.is_some_and(|n| n.is_tied), "note.toggle_tie"),
        ("Hammer-on / pull-off", fx.is_some_and(|e| e.hammer_on_pull_off), "note.toggle_hammer_on_pull_off"),
        ("Vibrato", fx.is_some_and(|e| e.vibrato), "note.toggle_vibrato"),
        ("Palm mute", fx.is_some_and(|e| e.palm_mute), "note.toggle_palm_mute"),
        ("Let ring", fx.is_some_and(|e| e.let_ring), "note.toggle_let_ring"),
        ("Dead note", note.is_some_and(|n| n.is_dead), "note.toggle_dead"),
        ("Ghost note", note.is_some_and(|n| n.is_ghost), "note.toggle_ghost"),
        ("Accent", fx.is_some_and(|e| e.accent), "note.toggle_accent"),
        ("Heavy accent", fx.is_some_and(|e| e.heavy_accent), "note.toggle_heavy_accent"),
        ("Staccato", fx.is_some_and(|e| e.staccato), "note.toggle_staccato"),
        ("Trill", fx.is_some_and(|e| e.trill_fret.is_some()), "note.toggle_trill"),
        ("Tremolo pick", fx.is_some_and(|e| e.tremolo_picking.is_some()), "note.toggle_tremolo_picking"),
    ];
    let art_btns: Vec<_> = articulations.iter().map(|(label, on, id)| (*label, *on, can(id))).collect();
    if let Some(i) = group(ui, "effects", "Articulations", &art_btns) {
        ask(out, articulations[i].2, json!({}));
    }

    let bfx = beat.map(|b| &b.effects);
    let tech = [
        ("Tap", bfx.is_some_and(|e| e.tapping), "beat.toggle_tapping", json!({})),
        ("Slap", bfx.is_some_and(|e| e.slap), "beat.toggle_slap", json!({})),
        ("Pop", bfx.is_some_and(|e| e.pop), "beat.toggle_pop", json!({})),
        ("Fade in", bfx.is_some_and(|e| e.fade_in), "beat.toggle_fade_in", json!({})),
        ("Arpeggio", bfx.is_some_and(|e| e.arpeggio), "beat.toggle_arpeggio", json!({})),
        ("Brush ↓", bfx.is_some_and(|e| e.brush_direction == BrushDirection::Down), "beat.toggle_brush", json!({ "direction": "down" })),
        ("Brush ↑", bfx.is_some_and(|e| e.brush_direction == BrushDirection::Up), "beat.toggle_brush", json!({ "direction": "up" })),
        ("Pick ↓", bfx.is_some_and(|e| e.pick_stroke == PickStroke::Down), "beat.toggle_pick_stroke", json!({ "stroke": "down" })),
        ("Pick ↑", bfx.is_some_and(|e| e.pick_stroke == PickStroke::Up), "beat.toggle_pick_stroke", json!({ "stroke": "up" })),
    ];
    let tech_btns: Vec<_> = tech.iter().map(|(label, on, id, _)| (*label, *on, can(id))).collect();
    if let Some(i) = group(ui, "effects", "Technique / Picking", &tech_btns) {
        ask(out, tech[i].2, tech[i].3.clone());
    }

    section_slides_and_harmonics(ui, doc, note, out);
    section_bends(ui, doc, beat, note, out);
}

fn section_slides_and_harmonics(ui: &mut Ui, doc: &Document, note: Option<&Note>, out: &mut Outcome) {
    let fx = note.map(|n| &n.effects);
    let slide_on = fx.is_some_and(|e| !e.slide_types.is_empty());
    let slide_enabled = is_enabled(doc, "note.set_slide");
    let mut slide_btns = vec![("Slide", slide_on, is_enabled(doc, "note.toggle_slide"))];
    for (label, _, kind) in SLIDES {
        slide_btns.push((label, fx.is_some_and(|e| e.slide_types.contains(&kind)), slide_enabled));
    }
    slide_btns.push(("No slide", false, slide_enabled));
    if let Some(i) = group(ui, "slides", "Slides", &slide_btns) {
        match i {
            0 => ask(out, "note.toggle_slide", json!({})),
            n if n <= SLIDES.len() => {
                let (_, name, kind) = SLIDES[n - 1];
                let chosen = if fx.is_some_and(|e| e.slide_types.contains(&kind)) { "none" } else { name };
                ask(out, "note.set_slide", json!({ "slide": chosen }));
            }
            _ => ask(out, "note.set_slide", json!({ "slide": "none" })),
        }
    }

    let harmonic = fx.and_then(|e| e.harmonic);
    let harm_enabled = is_enabled(doc, "note.set_harmonic");
    let mut harm_btns: Vec<_> = HARMONICS.iter().map(|(label, _, kind)| (*label, harmonic == Some(*kind), harm_enabled)).collect();
    harm_btns.push(("No harmonic", false, harm_enabled));
    if let Some(i) = group(ui, "harmonics", "Harmonics", &harm_btns) {
        let name = HARMONICS.get(i).map_or("none", |(_, name, _)| *name);
        ask(out, "note.set_harmonic", json!({ "harmonic": name }));
    }
}

fn section_bends(ui: &mut Ui, doc: &Document, beat: Option<&Beat>, note: Option<&Note>, out: &mut Outcome) {
    let bend_enabled = is_enabled(doc, "note.set_bend_preset");
    let bend_btns: Vec<_> = BENDS
        .iter()
        .map(|(label, _, preset)| {
            let active = note.is_some_and(|n| {
                if *preset == BendPreset::None { n.effects.bend_points.is_empty() } else { n.effects.bend_points == preset.points() }
            });
            (*label, active, bend_enabled)
        })
        .collect();
    if let Some(i) = group(ui, "bends", "Bends & Whammy", &bend_btns) {
        ask(out, "note.set_bend_preset", json!({ "preset": BENDS[i].1 }));
    }
    ui.horizontal_wrapped(|ui| {
        if action_button(ui, "Bend curve…", is_enabled(doc, "note.set_bend_points")) {
            out.dialog = Some(Open::BendCurve);
        }
        if action_button(ui, "Whammy…", beat.is_some() && is_enabled(doc, "beat.set_tremolo_bar")) {
            out.dialog = Some(Open::WhammyBar);
        }
    });
}

fn section_grace_fingering(ui: &mut Ui, doc: &Document, note: Option<&Note>, out: &mut Outcome) {
    let fx = note.map(|n| &n.effects);
    ui.horizontal_wrapped(|ui| {
        if action_button(ui, "Grace note…", is_enabled(doc, "note.set_grace")) {
            out.dialog = Some(Open::GraceNote);
        }
        if action_button(ui, "Clear grace", fx.is_some_and(|e| e.grace_note.is_some()) && is_enabled(doc, "note.clear_grace")) {
            ask(out, "note.clear_grace", json!({}));
        }
    });

    let left_enabled = is_enabled(doc, "note.set_left_finger");
    let left_cur = fx.and_then(|e| e.left_finger);
    let mut left_btns: Vec<_> = LEFT_FINGERS.iter().map(|(label, _, finger)| (*label, left_cur == Some(*finger), left_enabled)).collect();
    left_btns.push(("Clear L", false, left_enabled));
    if let Some(i) = group(ui, "left_finger", "Left hand", &left_btns) {
        let name = match LEFT_FINGERS.get(i) {
            Some((_, name, finger)) if left_cur != Some(*finger) => *name,
            _ => "none",
        };
        ask(out, "note.set_left_finger", json!({ "finger": name }));
    }

    let right_enabled = is_enabled(doc, "note.set_right_finger");
    let right_cur = fx.and_then(|e| e.right_finger);
    let mut right_btns: Vec<_> = RIGHT_FINGERS.iter().map(|(label, _, finger)| (*label, right_cur == Some(*finger), right_enabled)).collect();
    right_btns.push(("Clear R", false, right_enabled));
    if let Some(i) = group(ui, "right_finger", "Right hand", &right_btns) {
        let name = match RIGHT_FINGERS.get(i) {
            Some((_, name, finger)) if right_cur != Some(*finger) => *name,
            _ => "none",
        };
        ask(out, "note.set_right_finger", json!({ "finger": name }));
    }
}

fn section_dynamics(ui: &mut Ui, doc: &Document, beat: Option<&Beat>, out: &mut Outcome) {
    let active = beat.map(|b| dynamic_name(b.dynamic));
    let enabled = beat.is_some() && is_enabled(doc, "beat.set_dynamic");
    let buttons: Vec<_> = DYNAMICS.iter().map(|(label, _)| (*label, active == Some(*label), enabled)).collect();
    if let Some(i) = group(ui, "dynamics", "", &buttons) {
        ask(out, "beat.set_dynamic", json!({ "dynamic": DYNAMICS[i].1 }));
    }
}

fn section_text_chord(ui: &mut Ui, doc: &Document, beat: Option<&Beat>, out: &mut Outcome) {
    let c = doc.editor().cursor();
    let key = (c.track_index, c.bar_index, c.voice_index, c.beat_index);
    let beat_text = beat.and_then(|b| b.text.as_deref()).unwrap_or("");
    let state_id = ui.scope_id().with("palette_beat_text");
    let mut state = ui.data_mut(|d| d.get_temp::<TextDraft>(state_id).unwrap_or_default());
    if state.key != key || state.synced_beat_text != beat_text {
        state.key = key;
        state.synced_beat_text = beat_text.to_owned();
        state.draft = beat_text.to_owned();
    }

    let name = crate::i18n::tr("Beat text");
    crate::panels::labelled(ui, name.clone(), FieldLayout::Above, |ui| TextField::new(name.clone(), Bind::bound(&mut state.draft)).show(ui));
    ui.horizontal_wrapped(|ui| {
        if action_button(ui, "Apply text", beat.is_some() && is_enabled(doc, "beat.set_text")) {
            ask(out, "beat.set_text", json!({ "text": state.draft }));
        }
        let can_clear = beat.is_some() && (!beat_text.is_empty() || !state.draft.is_empty());
        if action_button(ui, "Clear text", can_clear) {
            state.draft.clear();
            ask(out, "beat.set_text", json!({ "text": "" }));
        }
    });
    ui.data_mut(|d| d.insert_temp(state_id, state));

    let chord_label = match beat.and_then(|b| b.chord_name.as_deref()).filter(|s| !s.is_empty()) {
        Some(name) => crate::i18n::tr_fmt("Chord: {name}…", &[("name", name)]),
        None => crate::i18n::tr("Chord…"),
    };
    if action_button(ui, &chord_label, beat.is_some()) {
        out.dialog = Some(Open::ChordLibrary);
    }
}

fn section_bars(ui: &mut Ui, doc: &Document, out: &mut Outcome) {
    ui.horizontal_wrapped(|ui| {
        for (label, id) in [
            ("+Bar", "bar.append"),
            ("Insert bar", "bar.insert"),
            ("Copy bar", "bar.copy"),
            ("Paste bar", "bar.paste"),
            ("Complete rests", "bar.complete_rests"),
        ] {
            if action_button(ui, label, is_enabled(doc, id)) {
                ask(out, id, json!({}));
            }
        }
    });
}

/// Draws the 8-section studio editing palette for the cursor position and returns any command or dialog request.
pub fn show(ui: &mut Ui, doc: &Document) -> Outcome {
    let mut out = Outcome::default();
    let c = doc.editor().cursor();
    let (beat, note) = under_cursor(doc);

    egui::ScrollArea::vertical().auto_shrink([false, false]).show(ui, |ui| {
        ui.horizontal_wrapped(|ui| {
            let (bar, beat_no, voice, string) =
                ((c.bar_index + 1).to_string(), (c.beat_index + 1).to_string(), (c.voice_index + 1).to_string(), c.string.to_string());
            ui.label(crate::i18n::tr_fmt(
                "Bar {bar} · Beat {beat} · V{voice} · String {string}",
                &[("bar", &bar), ("beat", &beat_no), ("voice", &voice), ("string", &string)],
            ));
            if let Some(chord) = beat.and_then(|b| b.chord_name.as_deref()).filter(|s| !s.is_empty()) {
                ui.strong(format!("[{chord}]"));
            }
        });
        Section::new(crate::i18n::tr("Voices & History")).show(ui, |ui, _| section_voices(ui, doc, &mut out));
        Section::new(crate::i18n::tr("Duration & Rhythm")).show(ui, |ui, _| section_duration(ui, doc, beat, &mut out));
        Section::new(crate::i18n::tr("Frets & Beats")).show(ui, |ui, _| section_frets(ui, doc, note, &mut out));
        Section::new(crate::i18n::tr("Effects & Articulations")).show(ui, |ui, _| section_effects(ui, doc, beat, note, &mut out));
        Section::new(crate::i18n::tr("Grace & Fingering")).show(ui, |ui, _| section_grace_fingering(ui, doc, note, &mut out));
        Section::new(crate::i18n::tr("Dynamics")).show(ui, |ui, _| section_dynamics(ui, doc, beat, &mut out));
        Section::new(crate::i18n::tr("Text & Chord")).show(ui, |ui, _| section_text_chord(ui, doc, beat, &mut out));
        Section::new(crate::i18n::tr("Bar Tools")).show(ui, |ui, _| section_bars(ui, doc, &mut out));
    });
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_command_the_panel_can_ask_for_is_in_the_registry() {
        let ids = [
            "navigate.select_voice",
            "edit.undo",
            "edit.redo",
            "beat.set_duration",
            "beat.shorter",
            "beat.longer",
            "beat.toggle_dot",
            "beat.toggle_double_dot",
            "beat.toggle_triplet",
            "beat.set_tuplet",
            "beat.clear_tuplet",
            "beat.toggle_rest",
            "note.set_fret",
            "note.delete",
            "beat.insert_after",
            "beat.delete",
            "note.shift_string_up",
            "note.shift_string_down",
            "note.cycle_accidental",
            "note.toggle_tie",
            "note.toggle_hammer_on_pull_off",
            "note.toggle_vibrato",
            "note.toggle_palm_mute",
            "note.toggle_let_ring",
            "note.toggle_dead",
            "note.toggle_ghost",
            "note.toggle_accent",
            "note.toggle_heavy_accent",
            "note.toggle_staccato",
            "note.toggle_trill",
            "note.toggle_tremolo_picking",
            "beat.toggle_tapping",
            "beat.toggle_slap",
            "beat.toggle_pop",
            "beat.toggle_fade_in",
            "beat.toggle_arpeggio",
            "beat.toggle_brush",
            "beat.toggle_pick_stroke",
            "note.toggle_slide",
            "note.set_slide",
            "note.set_harmonic",
            "note.set_bend_preset",
            "note.clear_grace",
            "note.set_left_finger",
            "note.set_right_finger",
            "beat.set_dynamic",
            "beat.set_text",
            "bar.append",
            "bar.insert",
            "bar.copy",
            "bar.paste",
            "bar.complete_rests",
        ];
        for id in ids {
            assert!(guitarcraft_engine::command(id).is_some(), "missing command {id}");
        }
    }

    #[test]
    fn every_section_payload_executes_cleanly_against_the_engine() {
        let mut doc = Document::new(guitarcraft_edit::ScoreEditor::blank_score("t", 120, 1));
        let mut run = |id: &str, args: Value| {
            guitarcraft_engine::run(&mut doc, id, &args).unwrap_or_else(|e| panic!("{id} with {args} failed: {e}"));
        };

        // Section 1: Voices & History
        for voice in 1..=4 {
            run("navigate.select_voice", json!({ "voice": voice }));
        }
        run("navigate.select_voice", json!({ "voice": 1 }));

        // Section 2: Duration & Rhythm
        for (_, name, _) in DURATIONS {
            run("beat.set_duration", json!({ "duration": name }));
        }
        run("beat.longer", json!({}));
        run("beat.shorter", json!({}));
        run("beat.toggle_dot", json!({}));
        run("beat.toggle_double_dot", json!({}));
        run("beat.toggle_triplet", json!({}));
        run("beat.set_tuplet", json!({ "enters": 5, "times": 4 }));
        run("beat.clear_tuplet", json!({}));
        run("beat.set_tuplet", json!({ "enters": 7, "times": 4 }));
        run("beat.clear_tuplet", json!({}));
        run("beat.toggle_rest", json!({}));
        run("beat.toggle_rest", json!({}));

        // Section 3: Frets & Beats
        for fret in 0..=12 {
            run("note.set_fret", json!({ "fret": fret }));
        }
        run("note.cycle_accidental", json!({}));
        run("note.shift_string_down", json!({}));
        run("note.shift_string_up", json!({}));
        run("beat.insert_after", json!({}));
        run("beat.delete", json!({}));

        // Section 4: Effects & Articulations
        for id in [
            "note.toggle_tie",
            "note.toggle_hammer_on_pull_off",
            "note.toggle_vibrato",
            "note.toggle_palm_mute",
            "note.toggle_let_ring",
            "note.toggle_dead",
            "note.toggle_ghost",
            "note.toggle_accent",
            "note.toggle_heavy_accent",
            "note.toggle_staccato",
            "note.toggle_trill",
            "note.toggle_tremolo_picking",
            "note.toggle_slide",
            "beat.toggle_tapping",
            "beat.toggle_slap",
            "beat.toggle_pop",
            "beat.toggle_fade_in",
            "beat.toggle_arpeggio",
        ] {
            run(id, json!({}));
        }
        for dir in ["down", "up"] {
            run("beat.toggle_brush", json!({ "direction": dir }));
        }
        for stroke in ["down", "up"] {
            run("beat.toggle_pick_stroke", json!({ "stroke": stroke }));
        }
        for (_, slide, _) in SLIDES {
            run("note.set_slide", json!({ "slide": slide }));
        }
        run("note.set_slide", json!({ "slide": "none" }));
        for (_, harmonic, _) in HARMONICS {
            run("note.set_harmonic", json!({ "harmonic": harmonic }));
        }
        run("note.set_harmonic", json!({ "harmonic": "none" }));
        for (_, preset, _) in BENDS {
            run("note.set_bend_preset", json!({ "preset": preset }));
        }

        // Section 5: Grace & Fingering
        run("note.set_grace", json!({ "fret": 5 }));
        run("note.clear_grace", json!({}));
        for (_, finger, _) in LEFT_FINGERS {
            run("note.set_left_finger", json!({ "finger": finger }));
        }
        run("note.set_left_finger", json!({ "finger": "none" }));
        for (_, finger, _) in RIGHT_FINGERS {
            run("note.set_right_finger", json!({ "finger": finger }));
        }
        run("note.set_right_finger", json!({ "finger": "none" }));

        // Section 6: Dynamics
        for (label, vel) in DYNAMICS {
            assert_eq!(dynamic_name(vel), label);
            run("beat.set_dynamic", json!({ "dynamic": vel }));
        }

        // Section 7: Text & Chord
        run("beat.set_text", json!({ "text": "Intro" }));
        run("beat.set_text", json!({ "text": "" }));

        // Section 8: Bar Tools
        run("bar.append", json!({}));
        run("bar.insert", json!({}));
        run("bar.copy", json!({}));
        run("bar.paste", json!({}));
        run("bar.complete_rests", json!({}));

        // History & Delete note
        run("edit.undo", json!({}));
        run("edit.redo", json!({}));
        run("note.set_fret", json!({ "fret": 3 }));
        run("note.delete", json!({}));
    }
}
