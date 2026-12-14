//! The global view: every track against every bar; a cell shows whether the bar has notes and a click goes there.

use super::Outcome;
use egui::{Align2, FontId, Sense, Stroke, StrokeKind, Ui, Vec2};
use guitarcraft_engine::Document;
use guitarcraft_model::Bar;

const CELL: Vec2 = Vec2::new(26.0, 20.0);
const NAME_WIDTH: f32 = 140.0;

fn has_notes(bar: &Bar) -> bool {
    bar.voices.iter().flat_map(|v| &v.beats).any(|b| !b.is_rest && !b.is_empty && !b.notes.is_empty())
}

pub fn show(ui: &mut Ui, doc: &mut Document) -> Outcome {
    let cursor = doc.editor().cursor();
    let mut jump = None;
    egui::ScrollArea::both().auto_shrink(false).show(ui, |ui| {
        let score = doc.score();
        ui.horizontal(|ui| {
            ui.add_space(NAME_WIDTH + ui.spacing().item_spacing.x);
            for bar in 1..=score.master_bars.len() {
                let (rect, _) = ui.allocate_exact_size(Vec2::new(CELL.x, 14.0), Sense::hover());
                ui.painter().text(rect.center(), Align2::CENTER_CENTER, bar.to_string(), FontId::proportional(9.0), ui.visuals().text_color());
            }
        });
        for (t, track) in score.tracks.iter().enumerate() {
            ui.horizontal(|ui| {
                ui.add_sized([NAME_WIDTH, CELL.y], egui::Label::new(format!("{}. {}", t + 1, track.name)).truncate());
                for (b, bar) in track.bars.iter().enumerate() {
                    let (rect, response) = ui.allocate_exact_size(CELL, Sense::click());
                    let here = cursor.track_index == t && cursor.bar_index == b;
                    let filled = has_notes(bar);
                    response.widget_info(|| {
                        let what = if filled { "has notes" } else { "empty" };
                        egui::WidgetInfo::selected(egui::Role::Button, true, here, format!("{}, bar {}, {what}", track.name, b + 1))
                    });
                    let v = ui.visuals();
                    let fill = if filled { v.selection.bg_fill } else { v.extreme_bg_color };
                    // The cursor cell has a heavier edge and the notes a dot, so neither is colour alone.
                    let edge = if here { Stroke::new(2.0, v.text_color()) } else { Stroke::new(1.0, v.text_color()) };
                    ui.painter().rect(rect.shrink(1.0), 2.0, fill, edge, StrokeKind::Inside);
                    if response.has_focus() {
                        ui.painter().rect_stroke(rect, 2.0, v.selection.stroke, StrokeKind::Outside);
                    }
                    if filled {
                        ui.painter().circle_filled(rect.center(), 2.5, v.text_color());
                    }
                    if response.clicked() {
                        jump = Some((t, b));
                    }
                }
            });
        }
    });
    let Some((track, bar)) = jump else { return Outcome::default() };
    let editor = doc.editor_mut();
    editor.select_track(track);
    editor.set_cursor(bar, 0, editor.cursor().string);
    Outcome { edited: false, track: Some(track) }
}

#[cfg(test)]
mod tests {
    use super::*;
    use guitarcraft_edit::ScoreEditor;

    #[test]
    fn only_bars_with_played_notes_count_as_filled() {
        let mut d = Document::new(ScoreEditor::blank_score("t", 120, 2));
        assert!(!has_notes(&d.score().tracks[0].bars[0]));
        d.editor_mut().set_fret(3);
        assert!(has_notes(&d.score().tracks[0].bars[0]) && !has_notes(&d.score().tracks[0].bars[1]));
    }
}
