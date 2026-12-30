//! Chord library: pick a diagram to name the chord of the cursor beat, or remove its chord.

use super::{Action, Body, Btn, beat_under_cursor, escape_closes};
use crate::i18n::{tr, tr_fmt};
use craft_ui::buttons::ToggleButton;
use craft_ui::contract::{Bind, Props as _, Show as _};
use egui::{Align2, FontId, Pos2, Rect, Sense, Stroke, Ui, Vec2};
use guitarcraft_engine::Document;
use guitarcraft_model::theory::{CHORD_LIBRARY, ChordDiagramShape};
use serde_json::json;

pub(super) const ROOTS: [&str; 8] = ["All", "C", "D", "E", "F", "G", "A", "B"];
const CARD: Vec2 = Vec2::new(96.0, 118.0);
/// Fret rows a diagram draws.
const ROWS: i32 = 5;

struct ChordLibrary {
    current: Option<String>,
    root: usize,
    selected: Option<&'static str>,
}

pub fn open(doc: &Document) -> Result<Box<dyn Body>, String> {
    let beat = beat_under_cursor(doc).ok_or("Put the cursor on a beat to give it a chord")?;
    Ok(Box::new(ChordLibrary { current: beat.chord_name.clone(), root: 0, selected: None }))
}

/// The shapes whose root starts with the filter letter (C also lists C#).
fn shapes(root: &str) -> Vec<&'static ChordDiagramShape> {
    CHORD_LIBRARY.iter().filter(|c| root == "All" || c.root.starts_with(root)).collect()
}

fn card(ui: &mut Ui, shape: &ChordDiagramShape, selected: bool) -> bool {
    let (rect, response) = ui.allocate_exact_size(CARD, Sense::click());
    response.widget_info(|| egui::WidgetInfo::selected(egui::Role::Button, true, selected, tr_fmt("Chord {name}", &[("name", shape.name)])));
    escape_closes(&response);
    let visuals = ui.visuals();
    let ink = visuals.text_color();
    // The chosen card has a heavier edge, so it is not colour alone.
    let stroke = if selected { Stroke::new(3.0, visuals.selection.stroke.color) } else { Stroke::new(1.0, ink) };
    let painter = ui.painter_at(rect);
    painter.rect_stroke(rect, 4.0, stroke, egui::StrokeKind::Inside);
    if ui.memory(|m| m.has_focus(response.id)) {
        painter.rect_stroke(rect.shrink(2.0), 4.0, visuals.selection.stroke, egui::StrokeKind::Inside);
    }
    painter.text(Pos2::new(rect.center().x, rect.top() + 4.0), Align2::CENTER_TOP, shape.name, FontId::proportional(14.0), ink);
    let grid = Rect::from_min_size(Pos2::new(rect.left() + 20.0, rect.top() + 40.0), Vec2::new(rect.width() - 34.0, 68.0));
    let strings = shape.frets.len().max(2);
    let x = |s: usize| grid.left() + s as f32 / (strings - 1) as f32 * grid.width();
    let y = |row: i32| grid.top() + row as f32 / ROWS as f32 * grid.height();
    let line = Stroke::new(1.0, ink);
    for s in 0..strings {
        painter.line_segment([Pos2::new(x(s), grid.top()), Pos2::new(x(s), grid.bottom())], line);
    }
    for row in 0..=ROWS {
        let width = if row == 0 && shape.base_fret <= 1 { 3.0 } else { 1.0 };
        painter.line_segment([Pos2::new(grid.left(), y(row)), Pos2::new(grid.right(), y(row))], Stroke::new(width, ink));
    }
    if shape.base_fret > 1 {
        painter.text(Pos2::new(grid.left() - 4.0, y(0) + 6.0), Align2::RIGHT_CENTER, format!("{}", shape.base_fret), FontId::monospace(10.0), ink);
    }
    for (s, &fret) in shape.frets.iter().enumerate() {
        match fret {
            -1 => {
                painter.text(Pos2::new(x(s), grid.top() - 7.0), Align2::CENTER_CENTER, "x", FontId::monospace(10.0), ink);
            }
            0 => {
                painter.circle_stroke(Pos2::new(x(s), grid.top() - 7.0), 3.0, line);
            }
            f => {
                let row = (f - shape.base_fret).clamp(0, ROWS - 1);
                painter.circle_filled(Pos2::new(x(s), (y(row) + y(row + 1)) / 2.0), 4.0, ink);
            }
        }
    }
    response.clicked()
}

impl Body for ChordLibrary {
    fn title(&self) -> String {
        tr("Chord library")
    }

    fn buttons(&self) -> Vec<Btn> {
        vec![
            Btn::accept(tr("Use chord")).enabled(self.selected.is_some()),
            Btn::other(tr("Remove chord")).enabled(self.current.is_some()),
            Btn::cancel(tr("Close")),
        ]
    }

    fn ui(&mut self, ui: &mut Ui, _: &mut Vec<Action>) {
        ui.set_min_width(460.0);
        ui.label(match (&self.current, self.selected) {
            (_, Some(chosen)) => tr_fmt("Chosen: {name}", &[("name", chosen)]),
            (Some(current), None) => tr_fmt("This beat: {name}", &[("name", current)]),
            (None, None) => tr("This beat has no chord."),
        });
        ui.horizontal_wrapped(|ui| {
            for (i, root) in ROOTS.iter().enumerate() {
                let mut on = self.root == i;
                if ToggleButton::new(tr(root), Bind::bound(&mut on)).id_salt(("chord-root", i)).show(ui).clicks > 0 {
                    self.root = i;
                }
            }
        });
        egui::ScrollArea::vertical().max_height(340.0).show(ui, |ui| {
            ui.horizontal_wrapped(|ui| {
                for shape in shapes(ROOTS[self.root]) {
                    if card(ui, shape, self.selected == Some(shape.name)) {
                        self.selected = Some(shape.name);
                    }
                }
            });
        });
    }

    fn answer(&self, picked: usize) -> Vec<Action> {
        match (picked, self.selected) {
            (0, Some(name)) => vec![Action::Run("beat.set_chord", json!({ "name": name }))],
            (1, _) => vec![Action::Run("beat.set_chord", json!({}))],
            _ => Vec::new(),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_root_filter_lists_sharps_and_all_lists_everything() {
        assert_eq!(shapes("All").len(), CHORD_LIBRARY.len());
        assert!(shapes("C").iter().all(|c| c.root.starts_with('C')));
        assert!(shapes("C").len() < CHORD_LIBRARY.len());
    }

    #[test]
    fn every_diagram_fits_the_rows_it_draws() {
        for c in CHORD_LIBRARY {
            assert!(c.frets.iter().all(|f| *f < c.base_fret + ROWS), "{} does not fit", c.name);
        }
    }
}
