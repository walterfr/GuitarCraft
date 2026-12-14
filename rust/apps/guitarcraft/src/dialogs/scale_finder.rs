//! Scale finder: the scales that cover the notes of the current track best.

use super::{Action, Body, Btn};
use egui::Ui;
use guitarcraft_edit::{ScaleMatch, find_matching_scales};
use guitarcraft_engine::Document;

struct ScaleFinder {
    matches: Vec<ScaleMatch>,
}

pub fn open(doc: &Document) -> Box<dyn Body> {
    Box::new(ScaleFinder { matches: find_matching_scales(doc.score(), doc.editor().cursor().track_index) })
}

impl Body for ScaleFinder {
    fn title(&self) -> &'static str {
        "Scale finder"
    }

    fn buttons(&self) -> Vec<Btn> {
        vec![Btn::cancel("Close")]
    }

    fn ui(&mut self, ui: &mut Ui, _: &mut Vec<Action>) {
        ui.set_min_width(380.0);
        if self.matches.is_empty() {
            ui.label("No scale found for the notes of this track.");
            return;
        }
        egui::ScrollArea::vertical().max_height(320.0).show(ui, |ui| {
            for m in &self.matches {
                let percent = (m.coverage.clamp(0.0, 1.0) * 100.0).round();
                ui.label(format!("{} {}: {} of {} notes, {percent}%", m.root_name, m.scale_name, m.matched_notes, m.total_notes));
                ui.add(egui::ProgressBar::new(m.coverage.clamp(0.0, 1.0)).desired_height(6.0));
            }
        });
    }

    fn answer(&self, _: usize) -> Vec<Action> {
        Vec::new()
    }
}
