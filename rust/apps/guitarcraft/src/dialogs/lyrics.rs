//! The lyrics of the current track: lines of syllables, each starting at a bar.

use super::{Action, Body, Btn, int_field, text_field};
use crate::i18n::{tr, tr_fmt};
use craft_ui::buttons::Button;
use craft_ui::contract::Show as _;
use egui::Ui;
use guitarcraft_engine::Document;
use serde_json::json;

const MIN_LINES: usize = 4;

struct Lyrics {
    track: String,
    /// Start bar (1-based) and text of each line.
    lines: Vec<(i32, String)>,
    bars: i32,
}

pub fn open(doc: &Document) -> Result<Box<dyn Body>, String> {
    let track = doc.score().tracks.get(doc.editor().cursor().track_index).ok_or("There is no track")?;
    let mut lines: Vec<(i32, String)> = track.lyrics.iter().map(|l| (l.start_bar + 1, l.text.clone())).collect();
    while lines.len() < MIN_LINES {
        lines.push((1, String::new()));
    }
    Ok(Box::new(Lyrics { track: track.name.clone(), lines, bars: i32::try_from(doc.score().master_bars.len()).unwrap_or(i32::MAX).max(1) }))
}

impl Body for Lyrics {
    fn title(&self) -> String {
        tr("Lyrics")
    }

    fn buttons(&self) -> Vec<Btn> {
        vec![Btn::accept(tr("Save")), Btn::cancel(tr("Cancel"))]
    }

    fn ui(&mut self, ui: &mut Ui, _: &mut Vec<Action>) {
        ui.set_min_width(460.0);
        ui.label(tr_fmt(
            "Track: {track}. Syllables separated by spaces or hyphens, one per note (rests are skipped), from the bar given. Each extra space skips a note.",
            &[("track", &self.track)],
        ));
        egui::ScrollArea::vertical().max_height(320.0).show(ui, |ui| {
            for (i, (bar, text)) in self.lines.iter_mut().enumerate() {
                ui.push_id(i, |ui| {
                    ui.horizontal(|ui| {
                        let n = (i + 1).to_string();
                        int_field(ui, &tr_fmt("Bar of line {n}", &[("n", &n)]), bar, 1, self.bars);
                        text_field(ui, &tr_fmt("Line {n}", &[("n", &n)]), text);
                    });
                });
            }
        });
        if Button::new(tr("Add line")).show(ui).clicked() {
            self.lines.push((1, String::new()));
        }
    }

    fn answer(&self, picked: usize) -> Vec<Action> {
        if picked != 0 {
            return Vec::new();
        }
        // One `bar:text` per line. The line breaks of a file's lyrics separate syllables like one space.
        let one_line = |t: &str| t.trim_end().split(['\r', '\n']).filter(|part| !part.is_empty()).collect::<Vec<_>>().join(" ");
        let lines: Vec<String> = self.lines.iter().filter(|(_, t)| !t.trim().is_empty()).map(|(b, t)| format!("{b}: {}", one_line(t))).collect();
        vec![Action::Run("track.set_lyrics", json!({ "lines": lines.join("\n") }))]
    }
}
