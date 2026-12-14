//! The editing palette: note values, rests, ties, tuplets, voices and the common effects as buttons over the engine's commands.

use craft_ui::buttons::ToggleButton;
use craft_ui::contract::{Bind, Props as _, Show as _};
use egui::Ui;
use guitarcraft_engine::{Document, is_enabled};
use guitarcraft_model::{Beat, Duration, Note};
use serde_json::{Value, json};

/// A command the user asked for: its id and arguments.
pub struct Request {
    pub id: &'static str,
    pub args: Value,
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

const BENDS: [(&str, &str); 6] = [
    ("No bend", "none"),
    ("Bend 1/4", "quarter"),
    ("Bend 1/2", "half"),
    ("Bend full", "full"),
    ("Bend and release", "full_release"),
    ("Pre-bend", "pre_bend"),
];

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

/// One toggle button showing `on`; true when it was clicked.
fn toggle(ui: &mut Ui, label: &str, on: bool, enabled: bool) -> bool {
    let mut value = on;
    ToggleButton::new(label.to_owned(), Bind::bound(&mut value)).enabled(enabled).show(ui).clicks > 0
}

/// A row of toggles under a heading; the index of the clicked one.
fn group(ui: &mut Ui, heading: &str, buttons: &[(&str, bool, bool)]) -> Option<usize> {
    ui.label(heading);
    ui.horizontal_wrapped(|ui| {
        buttons.iter().enumerate().filter_map(|(i, (label, on, enabled))| toggle(ui, label, *on, *enabled).then_some(i)).last()
    })
    .inner
}

/// Draws the panel for the note under the cursor and returns the command a click asked for.
pub fn show(ui: &mut Ui, doc: &Document) -> Option<Request> {
    let (beat, note) = under_cursor(doc);
    let can = |id| is_enabled(doc, id);
    let mut out = None;
    let mut ask = |id: &'static str, args: Value| out = Some(Request { id, args });

    let duration = beat.map(|b| b.duration);
    let buttons: Vec<_> = DURATIONS.iter().map(|(label, _, d)| (*label, duration == Some(*d), true)).collect();
    if let Some(i) = group(ui, "Note value", &buttons) {
        ask("beat.set_duration", json!({ "duration": DURATIONS[i].1 }));
    }

    let tuplet = beat.and_then(|b| b.tuplet).map(|t| (t.enters, t.times));
    let rhythm = [
        ("Dot", beat.is_some_and(|b| b.is_dotted), true),
        ("Double dot", beat.is_some_and(|b| b.is_double_dotted), true),
        ("Triplet", tuplet == Some((3, 2)), true),
        ("Quintuplet", tuplet == Some((5, 4)), true),
        ("Septuplet", tuplet == Some((7, 4)), true),
        ("Rest", beat.is_some_and(|b| b.is_rest), true),
    ];
    match group(ui, "Rhythm", &rhythm) {
        Some(0) => ask("beat.toggle_dot", json!({})),
        Some(1) => ask("beat.toggle_double_dot", json!({})),
        Some(2) => ask("beat.toggle_triplet", json!({})),
        Some(i @ (3 | 4)) if tuplet == Some(if i == 3 { (5, 4) } else { (7, 4) }) => ask("beat.clear_tuplet", json!({})),
        Some(3) => ask("beat.set_tuplet", json!({ "enters": 5, "times": 4 })),
        Some(4) => ask("beat.set_tuplet", json!({ "enters": 7, "times": 4 })),
        Some(5) => ask("beat.toggle_rest", json!({})),
        _ => {}
    }

    let fx = note.map(|n| &n.effects);
    let notes = [
        ("Tie", note.is_some_and(|n| n.is_tied), "note.toggle_tie"),
        ("Hammer-on / pull-off", fx.is_some_and(|e| e.hammer_on_pull_off), "note.toggle_hammer_on_pull_off"),
        ("Slide", fx.is_some_and(|e| !e.slide_types.is_empty()), "note.toggle_slide"),
        ("Vibrato", fx.is_some_and(|e| e.vibrato), "note.toggle_vibrato"),
        ("Palm mute", fx.is_some_and(|e| e.palm_mute), "note.toggle_palm_mute"),
        ("Let ring", fx.is_some_and(|e| e.let_ring), "note.toggle_let_ring"),
        ("Dead note", note.is_some_and(|n| n.is_dead), "note.toggle_dead"),
        ("Ghost note", note.is_some_and(|n| n.is_ghost), "note.toggle_ghost"),
        ("Accent", fx.is_some_and(|e| e.accent), "note.toggle_accent"),
        ("Staccato", fx.is_some_and(|e| e.staccato), "note.toggle_staccato"),
    ];
    let buttons: Vec<_> = notes.iter().map(|(label, on, id)| (*label, *on, can(id))).collect();
    if let Some(i) = group(ui, "Note effects", &buttons) {
        ask(notes[i].2, json!({}));
    }

    let buttons: Vec<_> = BENDS.iter().map(|(label, _)| (*label, false, can("note.set_bend_preset"))).collect();
    if let Some(i) = group(ui, "Bends", &buttons) {
        ask("note.set_bend_preset", json!({ "preset": BENDS[i].1 }));
    }

    let harmonic = fx.and_then(|e| e.harmonic);
    let harmonics = [("Natural harmonic", "natural"), ("Artificial harmonic", "artificial"), ("No harmonic", "none")];
    let on = [harmonic == Some(guitarcraft_model::HarmonicType::Natural), harmonic == Some(guitarcraft_model::HarmonicType::Artificial), false];
    let buttons: Vec<_> = harmonics.iter().zip(on).map(|((label, _), on)| (*label, on, can("note.set_harmonic"))).collect();
    if let Some(i) = group(ui, "Harmonics", &buttons) {
        ask("note.set_harmonic", json!({ "harmonic": harmonics[i].1 }));
    }

    let voice = doc.editor().cursor().voice_index;
    let buttons: Vec<_> = (0..4).map(|v| (["V1", "V2", "V3", "V4"][v], voice == v, true)).collect();
    if let Some(i) = group(ui, "Voice", &buttons) {
        ask("navigate.select_voice", json!({ "voice": i + 1 }));
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_command_the_panel_can_ask_for_is_in_the_registry() {
        let ids = ["beat.set_duration", "beat.toggle_dot", "beat.toggle_double_dot", "beat.toggle_triplet", "beat.clear_tuplet", "beat.set_tuplet"]
            .into_iter()
            .chain(["beat.toggle_rest", "note.set_bend_preset", "note.set_harmonic", "navigate.select_voice", "note.toggle_tie"]);
        for id in ids {
            assert!(guitarcraft_engine::command(id).is_some(), "{id}");
        }
    }

    #[test]
    fn the_choice_names_are_accepted_by_the_engine() {
        let mut doc = Document::new(guitarcraft_edit::ScoreEditor::blank_score("t", 120, 1));
        for (_, name, _) in DURATIONS {
            guitarcraft_engine::run(&mut doc, "beat.set_duration", &json!({ "duration": name })).unwrap();
        }
        guitarcraft_engine::run(&mut doc, "note.set_fret", &json!({ "fret": 3 })).unwrap();
        for (_, name) in BENDS {
            guitarcraft_engine::run(&mut doc, "note.set_bend_preset", &json!({ "preset": name })).unwrap();
        }
        for name in ["natural", "artificial", "none"] {
            guitarcraft_engine::run(&mut doc, "note.set_harmonic", &json!({ "harmonic": name })).unwrap();
        }
    }
}
