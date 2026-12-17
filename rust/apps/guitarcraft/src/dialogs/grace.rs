//! A grace note before or on the note under the cursor.

use super::{Action, Body, Btn, int_field, note_under_cursor};
use crate::i18n::{tr, tr_fmt};
use egui::Ui;
use guitarcraft_engine::Document;
use guitarcraft_model::Duration;
use serde_json::json;

const DURATIONS: [(Duration, &str, &str); 4] = [
    (Duration::Eighth, "1/8", "eighth"),
    (Duration::Sixteenth, "1/16", "sixteenth"),
    (Duration::ThirtySecond, "1/32", "thirty_second"),
    (Duration::SixtyFourth, "1/64", "sixty_fourth"),
];

#[derive(Clone, Copy, PartialEq)]
enum Transition {
    Normal,
    Slide,
    HammerOn,
}

struct Grace {
    existing: bool,
    max_fret: i32,
    fret: i32,
    duration: Duration,
    on_beat: bool,
    transition: Transition,
}

pub fn open(doc: &Document) -> Result<Box<dyn Body>, String> {
    let note = note_under_cursor(doc).ok_or("Put the cursor on a note to give it a grace note")?;
    let track = doc.score().tracks.get(doc.editor().cursor().track_index);
    let max_fret = track.map_or(24, |t| t.fret_count).max(0);
    let g = note.effects.grace_note;
    let transition = match g {
        Some(g) if g.is_slide => Transition::Slide,
        Some(g) if g.is_hopo => Transition::HammerOn,
        _ => Transition::Normal,
    };
    Ok(Box::new(Grace {
        existing: g.is_some(),
        max_fret,
        fret: g.map_or(note.fret, |g| g.fret).clamp(0, max_fret),
        duration: g.map(|g| g.duration).filter(|d| DURATIONS.iter().any(|x| x.0 == *d)).unwrap_or(Duration::Sixteenth),
        on_beat: g.is_some_and(|g| g.on_beat),
        transition,
    }))
}

impl Body for Grace {
    fn title(&self) -> String {
        tr("Grace note")
    }

    fn buttons(&self) -> Vec<Btn> {
        vec![Btn::accept(tr("Apply")), Btn::other(tr("Remove grace note")).enabled(self.existing), Btn::cancel(tr("Cancel"))]
    }

    fn ui(&mut self, ui: &mut Ui, _: &mut Vec<Action>) {
        int_field(ui, &tr_fmt("Fret (0-{max})", &[("max", &self.max_fret.to_string())]), &mut self.fret, 0, self.max_fret);
        ui.horizontal(|ui| {
            ui.label(tr("Length"));
            for (d, label, _) in DURATIONS {
                ui.selectable_value(&mut self.duration, d, label);
            }
        });
        ui.horizontal(|ui| {
            ui.label(tr("Position"));
            ui.selectable_value(&mut self.on_beat, false, tr("Before the beat"));
            ui.selectable_value(&mut self.on_beat, true, tr("On the beat"));
        });
        ui.horizontal(|ui| {
            ui.label(tr("Joined by"));
            ui.selectable_value(&mut self.transition, Transition::Normal, tr("Nothing"));
            ui.selectable_value(&mut self.transition, Transition::Slide, tr("Slide"));
            ui.selectable_value(&mut self.transition, Transition::HammerOn, tr("Hammer-on or pull-off"));
        });
    }

    fn answer(&self, picked: usize) -> Vec<Action> {
        match picked {
            0 => {
                let duration = DURATIONS.iter().find(|d| d.0 == self.duration).map_or("sixteenth", |d| d.2);
                vec![Action::Run(
                    "note.set_grace",
                    json!({
                        "fret": self.fret, "duration": duration, "on_beat": self.on_beat,
                        "slide": self.transition == Transition::Slide, "hammer_on": self.transition == Transition::HammerOn,
                    }),
                )]
            }
            1 => vec![Action::Run("note.clear_grace", json!({}))],
            _ => Vec::new(),
        }
    }
}
