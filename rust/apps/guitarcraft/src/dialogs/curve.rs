//! The curve editor behind the bend and whammy dialogs: a plot with draggable points, and a row of fields and buttons for each point so
//! nothing needs the pointer.

use super::{Action, Body, Btn, decimal, int_field};
use crate::i18n::{tr, tr_fmt};
use crate::panels::AMBER;
use craft_ui::buttons::Button;
use craft_ui::contract::Show as _;
use egui::{Align2, FontId, Pos2, Rect, Sense, Shape, Stroke, Ui, Vec2};
use guitarcraft_model::BendPoint;
use serde_json::json;

const PLOT_HEIGHT: f32 = 220.0;
const PAD_LEFT: f32 = 36.0;
const PAD_RIGHT: f32 = 14.0;
const PAD_TOP: f32 = 14.0;
const PAD_BOTTOM: f32 = 24.0;
const HIT_RADIUS: f32 = 14.0;
/// Positions snap to this many percent of the note.
const POSITION_STEP: i32 = 5;
const VALUE_STEP: i32 = 25;

/// A pitch curve: points ordered by position (0-100, percent of the note) with a value in 1/100 tone between `min` and `max`.
#[derive(Clone, Debug, PartialEq)]
pub struct Curve {
    points: Vec<BendPoint>,
    selected: Option<usize>,
    dragging: Option<usize>,
    min: i32,
    max: i32,
}

impl Curve {
    pub fn new(points: &[BendPoint], min: i32, max: i32) -> Self {
        let mut points: Vec<BendPoint> =
            points.iter().map(|p| BendPoint { position: p.position.clamp(0, 100), value: p.value.clamp(min, max), vibrato: false }).collect();
        points.sort_by_key(|p| p.position);
        Curve { selected: if points.is_empty() { None } else { Some(0) }, points, dragging: None, min, max }
    }

    #[cfg(test)]
    pub fn points(&self) -> &[BendPoint] {
        &self.points
    }

    /// The highest value, 0 for an empty curve.
    pub fn peak(&self) -> i32 {
        self.points.iter().map(|p| p.value).max().unwrap_or(0).max(0)
    }

    /// Where a click at `fx` (0 left .. 1 right) and `fy` (0 bottom .. 1 top) lands: snapped and in range.
    pub fn snap(&self, fx: f32, fy: f32) -> (i32, i32) {
        let position = ((fx.clamp(0.0, 1.0) * 100.0 / POSITION_STEP as f32).round() as i32 * POSITION_STEP).clamp(0, 100);
        let raw = self.min as f32 + fy.clamp(0.0, 1.0) * (self.max - self.min) as f32;
        let value = ((raw / VALUE_STEP as f32).round() as i32 * VALUE_STEP).clamp(self.min, self.max);
        (position, value)
    }

    /// Puts a point after the ones at the same position and selects it; returns its index.
    pub fn add(&mut self, position: i32, value: i32) -> usize {
        let point = BendPoint { position: position.clamp(0, 100), value: value.clamp(self.min, self.max), vibrato: false };
        let at = self.points.partition_point(|p| p.position <= point.position);
        self.points.insert(at, point);
        self.selected = Some(at);
        at
    }

    /// Moves point `index`, keeping the order; returns where it ended up (and selects it).
    pub fn move_point(&mut self, index: usize, position: i32, value: i32) -> usize {
        if index >= self.points.len() {
            return index;
        }
        self.points.remove(index);
        self.add(position, value)
    }

    pub fn remove(&mut self, index: usize) {
        if index < self.points.len() {
            self.points.remove(index);
        }
        self.selected = if self.points.is_empty() { None } else { Some(index.min(self.points.len() - 1)) };
    }

    pub fn set(&mut self, points: &[(i32, i32)]) {
        let points: Vec<BendPoint> = points.iter().map(|&(position, value)| BendPoint { position, value, vibrato: false }).collect();
        *self = Curve::new(&points, self.min, self.max);
    }

    /// `position:value` pairs as the `points` argument of the engine commands.
    pub fn arg(&self) -> String {
        self.points.iter().map(|p| format!("{}:{}", p.position, p.value)).collect::<Vec<_>>().join(",")
    }

    /// The point nearest to `at` within the hit radius, as the plot lays them out.
    fn hit(&self, plot: Rect, at: Pos2) -> Option<usize> {
        let (index, distance) =
            self.points.iter().enumerate().map(|(i, p)| (i, self.to_screen(plot, p).distance(at))).min_by(|a, b| a.1.total_cmp(&b.1))?;
        (distance <= HIT_RADIUS).then_some(index)
    }

    fn to_screen(&self, plot: Rect, p: &BendPoint) -> Pos2 {
        let fy = (p.value - self.min) as f32 / (self.max - self.min) as f32;
        Pos2::new(plot.left() + p.position as f32 / 100.0 * plot.width(), plot.bottom() - fy * plot.height())
    }

    fn screen_to_point(&self, plot: Rect, at: Pos2) -> (i32, i32) {
        self.snap((at.x - plot.left()) / plot.width().max(1.0), (plot.bottom() - at.y) / plot.height().max(1.0))
    }

    /// Draws the plot and applies a click (add or select a point) or a drag (move the point under the press).
    fn plot(&mut self, ui: &mut Ui) {
        let width = ui.available_width().max(200.0);
        // No Tab stop: the point fields below do everything the pointer does here.
        let (outer, response) = ui.allocate_exact_size(Vec2::new(width, PLOT_HEIGHT), Sense::CLICK | Sense::DRAG);
        let name =
            tr_fmt("Curve editor, {count} points, peak {peak}", &[("count", &self.points.len().to_string()), ("peak", &self.peak().to_string())]);
        response.widget_info(|| egui::WidgetInfo::labeled(egui::Role::Image, true, &name));
        let plot = Rect::from_min_max(
            Pos2::new(outer.left() + PAD_LEFT, outer.top() + PAD_TOP),
            Pos2::new(outer.right() - PAD_RIGHT, outer.bottom() - PAD_BOTTOM),
        );
        if let Some(at) = response.interact_pointer_pos() {
            if response.drag_started() {
                self.dragging = self.hit(plot, at);
                self.selected = self.dragging.or(self.selected);
            }
            if let (true, Some(index)) = (response.dragged(), self.dragging) {
                let (position, value) = self.screen_to_point(plot, at);
                self.dragging = Some(self.move_point(index, position, value));
            }
            if response.clicked() {
                match self.hit(plot, at) {
                    Some(index) => self.selected = Some(index),
                    None => {
                        let (position, value) = self.screen_to_point(plot, at);
                        self.add(position, value);
                    }
                }
            }
        }
        if response.drag_stopped() {
            self.dragging = None;
        }
        self.paint(ui, outer, plot);
    }

    fn paint(&self, ui: &Ui, outer: Rect, plot: Rect) {
        let painter = ui.painter_at(outer);
        let visuals = ui.visuals();
        let grid = Stroke::new(1.0, visuals.widgets.noninteractive.bg_stroke.color);
        let text = visuals.text_color();
        painter.rect_filled(plot, 2.0, visuals.extreme_bg_color);
        for percent in (0..=100).step_by(25) {
            let x = plot.left() + percent as f32 / 100.0 * plot.width();
            painter.line_segment([Pos2::new(x, plot.top()), Pos2::new(x, plot.bottom())], grid);
            painter.text(Pos2::new(x, plot.bottom() + 4.0), Align2::CENTER_TOP, format!("{percent}%"), FontId::monospace(10.0), text);
        }
        let mut value = self.min;
        while value <= self.max {
            let y = self.to_screen(plot, &BendPoint { position: 0, value, vibrato: false }).y;
            painter.line_segment([Pos2::new(plot.left(), y), Pos2::new(plot.right(), y)], grid);
            painter.text(Pos2::new(plot.left() - 6.0, y), Align2::RIGHT_CENTER, format!("{}", value / 100), FontId::monospace(10.0), text);
            value += 100;
        }
        let line: Vec<Pos2> = self.points.iter().map(|p| self.to_screen(plot, p)).collect();
        if line.len() > 1 {
            // An ink underlay keeps the amber line at 3:1 on a light plot.
            painter.add(Shape::line(line.clone(), Stroke::new(4.5, text)));
            painter.add(Shape::line(line.clone(), Stroke::new(2.5, AMBER)));
        }
        for (i, at) in line.iter().enumerate() {
            let selected = self.selected == Some(i);
            painter.circle(*at, if selected { 7.0 } else { 5.0 }, if selected { text } else { AMBER }, Stroke::new(2.0, text));
        }
    }
}

/// How a curve value reads: tones with a sign.
fn tones(value: i32) -> String {
    tr_fmt("{value} tone", &[("value", &decimal(&format!("{:+.2}", f64::from(value) / 100.0)))])
}

/// A bend or whammy dialog: the plot, presets, and a fields row per point.
pub struct CurveBody {
    pub title: &'static str,
    /// The engine command the points go to.
    pub command: &'static str,
    pub presets: &'static [(&'static str, &'static [(i32, i32)])],
    pub curve: Curve,
}

impl Body for CurveBody {
    fn title(&self) -> String {
        tr(self.title)
    }

    fn buttons(&self) -> Vec<Btn> {
        vec![Btn::accept(tr("Apply")), Btn::cancel(tr("Cancel"))]
    }

    fn ui(&mut self, ui: &mut Ui, _: &mut Vec<Action>) {
        ui.label(tr_fmt(
            "Peak: {peak}. Click the grid to add a point, drag a point to move it, or use the fields below.",
            &[("peak", &tones(self.curve.peak()))],
        ));
        ui.horizontal_wrapped(|ui| {
            for (name, points) in self.presets {
                if Button::new(tr(name)).show(ui).clicked() {
                    self.curve.set(points);
                }
            }
        });
        self.curve.plot(ui);
        let (min, max) = (self.curve.min, self.curve.max);
        let mut edit: Option<(usize, i32, i32)> = None;
        let mut remove = None;
        for (i, point) in self.curve.points.iter().enumerate() {
            ui.push_id(i, |ui| {
                ui.horizontal(|ui| {
                    let (mut position, mut value) = (point.position, point.value);
                    let n = (i + 1).to_string();
                    int_field(ui, &tr_fmt("Position of point {n} (%)", &[("n", &n)]), &mut position, 0, 100);
                    int_field(ui, &tr_fmt("Value of point {n} (1/100 tone)", &[("n", &n)]), &mut value, min, max);
                    if Button::new(tr_fmt("Remove point {n}", &[("n", &n)])).show(ui).clicked() {
                        remove = Some(i);
                    }
                    if (position, value) != (point.position, point.value) {
                        edit = Some((i, position, value));
                    }
                });
            });
        }
        if let Some((index, position, value)) = edit {
            self.curve.move_point(index, position, value);
        }
        if let Some(index) = remove {
            self.curve.remove(index);
        }
        if Button::new(tr("Add point")).show(ui).clicked() {
            let last = self.curve.points.last().map_or(0, |p| p.position);
            self.curve.add((last + 10).min(100), 0);
        }
    }

    fn answer(&self, picked: usize) -> Vec<Action> {
        if picked != 0 {
            return Vec::new();
        }
        vec![Action::Run(self.command, json!({ "points": self.curve.arg() }))]
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn curve() -> Curve {
        Curve::new(&[BendPoint { position: 0, value: 0, vibrato: false }, BendPoint { position: 100, value: 100, vibrato: false }], 0, 300)
    }

    #[test]
    fn clicks_snap_to_the_grid_and_stay_in_range() {
        let c = curve();
        assert_eq!(c.snap(0.52, 0.5), (50, 150));
        assert_eq!(c.snap(-3.0, 9.0), (0, 300));
        let whammy = Curve::new(&[], -600, 300);
        assert_eq!(whammy.snap(1.0, 0.0), (100, -600));
    }

    #[test]
    fn added_and_moved_points_keep_the_order_and_the_selection() {
        let mut c = curve();
        let at = c.add(50, 200);
        assert_eq!((at, c.selected), (1, Some(1)));
        let moved = c.move_point(1, 100, 50);
        assert_eq!(moved, 2);
        let positions: Vec<i32> = c.points().iter().map(|p| p.position).collect();
        assert_eq!(positions, [0, 100, 100]);
        assert_eq!(c.arg(), "0:0,100:100,100:50");
        c.remove(2);
        assert_eq!(c.selected, Some(1));
        assert_eq!(c.peak(), 100);
    }

    #[test]
    fn values_are_clamped_and_the_argument_round_trips_the_engine_syntax() {
        let mut c = Curve::new(&[], -600, 300);
        c.add(10, -900);
        c.add(20, 900);
        assert_eq!(c.arg(), "10:-600,20:300");
        c.set(&[]);
        assert_eq!(c.arg(), "");
    }
}
