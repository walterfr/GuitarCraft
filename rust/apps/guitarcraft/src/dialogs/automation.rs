//! Tempo, volume and pan changes that start at the cursor beat.

use super::{Action, Body, Btn, beat_under_cursor, check, int_field};
use crate::i18n::{tr, tr_fmt};
use egui::Ui;
use guitarcraft_engine::Document;
use serde_json::{Map, Value, json};

const BPM: (i32, i32) = (20, 400);
const MIDI: (i32, i32) = (0, 127);
const PAN_CENTRE: i32 = 64;

struct Automation {
    existing: bool,
    tempo: (bool, i32),
    volume: (bool, i32),
    balance: (bool, i32),
}

pub fn open(doc: &Document) -> Result<Box<dyn Body>, String> {
    let beat = beat_under_cursor(doc).ok_or("Put the cursor on a beat to change tempo or mix there")?;
    let a = beat.automation.unwrap_or_default();
    let tempo = a.tempo_bpm.unwrap_or_else(|| doc.score().tempo).clamp(BPM.0, BPM.1);
    Ok(Box::new(Automation {
        existing: beat.automation.is_some(),
        tempo: (a.tempo_bpm.is_some(), tempo),
        volume: (a.volume.is_some(), a.volume.unwrap_or(100).clamp(MIDI.0, MIDI.1)),
        balance: (a.balance.is_some(), a.balance.unwrap_or(PAN_CENTRE).clamp(MIDI.0, MIDI.1)),
    }))
}

fn row(ui: &mut Ui, name: &str, field: &mut (bool, i32), range: (i32, i32)) {
    ui.horizontal(|ui| {
        check(ui, name, &mut field.0);
        ui.add_enabled_ui(field.0, |ui| int_field(ui, &tr_fmt("{name} value", &[("name", name)]), &mut field.1, range.0, range.1));
    });
}

impl Body for Automation {
    fn title(&self) -> String {
        tr("Tempo and mix change")
    }

    fn buttons(&self) -> Vec<Btn> {
        let any = self.tempo.0 || self.volume.0 || self.balance.0;
        vec![Btn::accept(tr("Apply")).enabled(any), Btn::other(tr("Remove change")).enabled(self.existing), Btn::cancel(tr("Cancel"))]
    }

    fn ui(&mut self, ui: &mut Ui, _: &mut Vec<Action>) {
        ui.label(tr("Tick what changes from this beat on."));
        row(ui, &tr("Tempo (BPM)"), &mut self.tempo, BPM);
        row(ui, &tr("Volume (0-127)"), &mut self.volume, MIDI);
        row(ui, &tr("Pan (0 left, 64 centre, 127 right)"), &mut self.balance, MIDI);
    }

    fn answer(&self, picked: usize) -> Vec<Action> {
        match picked {
            0 => {
                let mut args = Map::new();
                for (name, (on, value)) in [("tempo", self.tempo), ("volume", self.volume), ("balance", self.balance)] {
                    if on {
                        args.insert(name.to_owned(), json!(value));
                    }
                }
                vec![Action::Run("beat.set_automation", Value::Object(args))]
            }
            1 => vec![Action::Run("beat.clear_automation", json!({}))],
            _ => Vec::new(),
        }
    }
}
