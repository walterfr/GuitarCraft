//! The score's pages for one track, drawn from the same display list the SVG and PDF exports write.

use egui::epaint::{CircleShape, CubicBezierShape, PathShape, QuadraticBezierShape, RectShape};
use egui::{Align2, Color32, FontId, Pos2, Rect, Sense, Shape, Stroke, StrokeKind, Ui, Vec2};
use guitarcraft_model::Score;
use guitarcraft_render::{Anchor, Op, PageSize, render};

/// Gap between pages, in points.
const PAGE_GAP: f32 = 24.0;
/// Corners of a drawn ellipse.
const OVAL_STEPS: usize = 24;
/// How far below the baseline egui puts the bottom of a text row, per point of font size.
const BASELINE_DROP: f32 = 0.22;

pub struct ScoreView {
    pages: Vec<Vec<Op>>,
    size: Vec2,
    /// What a screen reader says for each page.
    names: Vec<String>,
}

impl ScoreView {
    /// Track `track` of `score` with standard notation, on A4 pages.
    pub fn new(score: &Score, track: usize) -> Self {
        let document = render(score, track, true, PageSize::A4);
        let size = Vec2::new(document.page_size.width_pt() as f32, document.page_size.height_pt() as f32);
        let track_name = score.tracks.get(track).map_or("", |t| t.name.as_str());
        let count = document.pages.len();
        let names = (1..=count).map(|n| format!("Page {n} of {count}, {track_name}")).collect();
        ScoreView { pages: document.pages, size, names }
    }

    pub fn show(&self, ui: &mut Ui) {
        egui::ScrollArea::both().auto_shrink(false).show(ui, |ui| {
            ui.vertical_centered(|ui| {
                for (ops, name) in self.pages.iter().zip(&self.names) {
                    let (rect, response) = ui.allocate_exact_size(self.size, Sense::hover());
                    response.widget_info(|| egui::WidgetInfo::labeled(egui::Role::Image, true, name));
                    if ui.is_rect_visible(rect) {
                        let painter = ui.painter_at(rect);
                        painter.rect_filled(rect, 0.0, Color32::WHITE);
                        for op in ops {
                            match op {
                                Op::Text { x, baseline_y, text, font_size, color: c, anchor, .. } => {
                                    let align = match anchor {
                                        Anchor::Left => Align2::LEFT_BOTTOM,
                                        Anchor::Center => Align2::CENTER_BOTTOM,
                                        Anchor::Right => Align2::RIGHT_BOTTOM,
                                    };
                                    // egui places the bottom of the row; the baseline sits about a fifth of the size above it.
                                    let pos = rect.min + Vec2::new(*x, baseline_y + font_size * BASELINE_DROP);
                                    painter.text(pos, align, text, FontId::proportional(*font_size), color(*c));
                                }
                                _ => {
                                    painter.add(shape(op, rect.min));
                                }
                            }
                        }
                    }
                    ui.add_space(PAGE_GAP);
                }
            });
        });
    }
}

fn color(rgb: u32) -> Color32 {
    let [_, r, g, b] = rgb.to_be_bytes();
    Color32::from_rgb(r, g, b)
}

fn stroke_of(s: Option<guitarcraft_render::Stroke>) -> Stroke {
    s.map_or(Stroke::NONE, |s| Stroke::new(s.width, color(s.color)))
}

fn fill_of(fill: Option<u32>) -> Color32 {
    fill.map_or(Color32::TRANSPARENT, color)
}

fn oval(
    origin: Pos2,
    (cx, cy, rx, ry, angle_deg): (f32, f32, f32, f32, f32),
    fill: Option<u32>,
    stroke: Option<guitarcraft_render::Stroke>,
) -> Shape {
    let (sin, cos) = angle_deg.to_radians().sin_cos();
    let points = (0..OVAL_STEPS)
        .map(|i| {
            let t = i as f32 / OVAL_STEPS as f32 * std::f32::consts::TAU;
            let (x, y) = (rx * t.cos(), ry * t.sin());
            origin + Vec2::new(cx + x * cos - y * sin, cy + x * sin + y * cos)
        })
        .collect();
    Shape::Path(PathShape { points, closed: true, fill: fill_of(fill), stroke: stroke_of(stroke).into() })
}

fn shape(op: &Op, origin: Pos2) -> Shape {
    let at = |x: f32, y: f32| origin + Vec2::new(x, y);
    match *op {
        Op::Rect { x, y, width, height, fill, stroke } => {
            RectShape::new(Rect::from_min_size(at(x, y), Vec2::new(width, height)), 0.0, fill_of(fill), stroke_of(stroke), StrokeKind::Middle).into()
        }
        Op::Line { x1, y1, x2, y2, color: c, width } => Shape::line_segment([at(x1, y1), at(x2, y2)], Stroke::new(width, color(c))),
        Op::Circle { cx, cy, radius, fill, stroke } => {
            CircleShape { center: at(cx, cy), radius, fill: fill_of(fill), stroke: stroke_of(stroke) }.into()
        }
        Op::Oval { cx, cy, rx, ry, angle_deg, fill, stroke } => oval(origin, (cx, cy, rx, ry, angle_deg), fill, stroke),
        Op::Quad { x0, y0, cx, cy, x1, y1, color: c, width } => Shape::QuadraticBezier(QuadraticBezierShape::from_points_stroke(
            [at(x0, y0), at(cx, cy), at(x1, y1)],
            false,
            Color32::TRANSPARENT,
            Stroke::new(width, color(c)),
        )),
        Op::Cubic { x0, y0, c1x, c1y, c2x, c2y, x1, y1, color: c, width } => Shape::CubicBezier(CubicBezierShape::from_points_stroke(
            [at(x0, y0), at(c1x, c1y), at(c2x, c2y), at(x1, y1)],
            false,
            Color32::TRANSPARENT,
            Stroke::new(width, color(c)),
        )),
        Op::Text { .. } => Shape::Noop,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_page_op_but_text_becomes_a_shape_at_the_page_origin() {
        let score = guitarcraft_testkit::fixtures().into_iter().find(|f| f.name == "gp5_v510_band.gp5").unwrap().score;
        let view = ScoreView::new(&score, 0);
        assert!(!view.pages.is_empty() && view.size.x > 0.0 && view.size.y > 0.0);
        let origin = Pos2::new(1000.0, 2000.0);
        for op in view.pages.iter().flatten() {
            let shape = shape(op, origin);
            if matches!(op, Op::Text { .. }) {
                assert!(matches!(shape, Shape::Noop));
            } else {
                let bounds = shape.visual_bounding_rect();
                assert!(bounds.min.x >= origin.x - 2.0 && bounds.min.y >= origin.y - 2.0, "{op:?} lies on the page: {bounds:?}");
            }
        }
        assert_eq!(color(0x12_34_56), Color32::from_rgb(0x12, 0x34, 0x56));
    }
}
