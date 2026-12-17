//! Sections: the markers of the score with a filter and jump, and the marker of the cursor's bar.

use super::{Action, Body, Btn, text_field};
use crate::i18n::{tr, tr_fmt};
use craft_ui::buttons::Button;
use craft_ui::contract::Show as _;
use egui::Ui;
use guitarcraft_engine::Document;
use serde_json::json;

struct Sections {
    /// Bar index (0-based) and title.
    list: Vec<(i32, String)>,
    filter: String,
    bar: usize,
    had_marker: bool,
    title: String,
}

pub fn open(doc: &Document) -> Box<dyn Body> {
    let bar = doc.editor().cursor().bar_index;
    let list: Vec<(i32, String)> = doc.editor().list_sections().into_iter().map(|(i, m)| (i, m.title)).collect();
    let current = doc.score().master_bars.get(bar).and_then(|m| m.marker.as_ref()).map(|m| m.title.clone());
    Box::new(Sections { list, filter: String::new(), bar, had_marker: current.is_some(), title: current.unwrap_or_default() })
}

impl Body for Sections {
    fn title(&self) -> String {
        tr("Sections")
    }

    fn buttons(&self) -> Vec<Btn> {
        vec![
            Btn::accept(tr("Save section")).enabled(!self.title.trim().is_empty()),
            Btn::other(tr("Remove section")).enabled(self.had_marker),
            Btn::cancel(tr("Close")),
        ]
    }

    fn ui(&mut self, ui: &mut Ui, now: &mut Vec<Action>) {
        ui.set_min_width(380.0);
        text_field(ui, &tr("Filter sections"), &mut self.filter);
        let needle = self.filter.to_lowercase();
        let shown: Vec<&(i32, String)> =
            self.list.iter().filter(|(i, t)| needle.is_empty() || t.to_lowercase().contains(&needle) || format!("{}", i + 1) == needle).collect();
        if shown.is_empty() {
            ui.label(if self.list.is_empty() { tr("No sections in the score.") } else { tr("No section matches the filter.") });
        }
        egui::ScrollArea::vertical().max_height(220.0).show(ui, |ui| {
            for (i, title) in shown {
                if Button::new(tr_fmt("Bar {n}: {title}", &[("n", &(i + 1).to_string()), ("title", title)])).show(ui).clicked() {
                    now.push(Action::Run("navigate.go_to", json!({ "bar": i + 1 })));
                }
            }
        });
        ui.separator();
        ui.label(tr_fmt("Section of bar {n}", &[("n", &(self.bar + 1).to_string())]));
        text_field(ui, &tr("Section title (Intro, Verse, Chorus…)"), &mut self.title);
    }

    fn answer(&self, picked: usize) -> Vec<Action> {
        let bar = self.bar + 1;
        match picked {
            0 => vec![Action::Run("bar.update", json!({ "bar": bar, "marker": self.title.trim() }))],
            1 => vec![Action::Run("bar.update", json!({ "bar": bar, "clear_marker": true }))],
            _ => Vec::new(),
        }
    }
}
