//! The score's pages for one track, drawn from the same display list the SVG and PDF exports write, with the editor
//! cursor, the selection and the playback position on top, mouse placement of the cursor and screen reader names.

use egui::epaint::{CircleShape, CubicBezierShape, PathShape, QuadraticBezierShape, RectShape};
use egui::{Align, Align2, Color32, FontId, Key, Modifiers, Pos2, Rect, Role, Sense, Shape, Stroke, StrokeKind, Ui, Vec2, WidgetInfo};
use guitarcraft_edit::{BeatSelection, ScoreCursor, ScoreEditor};
use guitarcraft_model::{Beat, Note, Score};
use guitarcraft_render::{Anchor, BarBox, Op, PageSize, render_with_map};

/// Gap between pages, in points.
const PAGE_GAP: f32 = 24.0;
/// Corners of a drawn ellipse.
const OVAL_STEPS: usize = 24;
/// How far below the baseline egui puts the bottom of a text row, per point of font size.
const BASELINE_DROP: f32 = 0.22;
/// Smallest and largest zoom, and the step of the buttons and keys.
pub const ZOOM_MIN: f32 = 0.6;
pub const ZOOM_MAX: f32 = 1.8;
const ZOOM_STEP: f32 = 0.1;
/// Brand amber (#E8A23A): the editor cursor and the selection.
const AMBER: Color32 = Color32::from_rgb(0xE8, 0xA2, 0x3A);

/// Brand ink (#0B0B0C) and paper (#EFE9DC): the dark paper's page and its notation.
const INK: u32 = 0x0B_0B0C;
const PAPER: u32 = 0xEF_E9DC;
/// The page of the light paper.
const LIGHT_PAGE: u32 = 0xFF_FFFF;

/// A beat and string the pointer is on.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Hit {
    bar: usize,
    beat: usize,
    string: i32,
}

/// The bar under a point (in points from the page's top left) with the nearest beat and string.
fn hit(bars: &[BarBox], x: f32, y: f32) -> Option<Hit> {
    let bar = bars.iter().find(|b| b.contains(x, y))?;
    Some(Hit { bar: bar.bar_index, beat: bar.beat_at(x)?, string: bar.string_at(y) })
}

fn clamp_zoom(zoom: f32) -> f32 {
    zoom.clamp(ZOOM_MIN, ZOOM_MAX)
}

/// What a screen reader says for a note.
fn note_label(bar: usize, beat: usize, note: &Note) -> String {
    let what = if note.is_dead { "dead note".to_owned() } else { format!("fret {}", note.fret) };
    let tied = if note.is_tied { ", tied" } else { "" };
    format!("Bar {}, beat {}, {what} on string {}{tied}", bar + 1, beat + 1, note.string)
}

/// What a screen reader says for a beat: its notes, or that it is a rest or empty.
fn beat_label(bar: usize, beat: usize, b: &Beat) -> String {
    let prefix = format!("Bar {}, beat {}", bar + 1, beat + 1);
    if b.is_rest {
        return format!("{prefix}, rest");
    }
    if b.is_empty || b.notes.is_empty() {
        return format!("{prefix}, empty");
    }
    let notes: Vec<String> = b
        .notes
        .iter()
        .map(|n| if n.is_dead { format!("dead note on string {}", n.string) } else { format!("fret {} on string {}", n.fret, n.string) })
        .collect();
    format!("{prefix}, {}", notes.join(", "))
}

struct Page {
    ops: Vec<Op>,
    bars: Vec<BarBox>,
}

/// A click on the score, to apply to the editor once the frame is drawn.
struct Click {
    hit: Hit,
    extend: bool,
}

pub struct ScoreView {
    pages: Vec<Page>,
    size: Vec2,
    /// What a screen reader says for each page.
    names: Vec<String>,
    track: usize,
    standard: bool,
    zoom: f32,
    /// Whether the pages are painted on ink instead of white.
    dark: bool,
    /// The score the pages were drawn from: they are drawn again only when it, the track or the options change.
    // ponytail: compared whole each frame; a revision counter on the editor would make this O(1).
    snapshot: Score,
    seen_cursor: Option<ScoreCursor>,
    seen_playback: Option<(i32, i32)>,
}

impl ScoreView {
    /// Track `track` of `score` with standard notation, on A4 pages at 100%.
    pub fn new(score: &Score, track: usize) -> Self {
        let mut view = ScoreView {
            pages: Vec::new(),
            size: Vec2::ZERO,
            names: Vec::new(),
            track,
            standard: true,
            zoom: 1.0,
            dark: false,
            snapshot: score.clone(),
            seen_cursor: None,
            seen_playback: None,
        };
        view.rebuild();
        view
    }

    fn rebuild(&mut self) {
        let (document, maps) = render_with_map(&self.snapshot, self.track, self.standard, PageSize::A4);
        self.size = Vec2::new(document.page_size.width_pt() as f32, document.page_size.height_pt() as f32);
        let track_name = self.snapshot.tracks.get(self.track).map_or("", |t| t.name.as_str());
        let count = document.pages.len();
        self.names = (1..=count).map(|n| format!("Page {n} of {count}, {track_name}")).collect();
        self.pages = document.pages.into_iter().zip(maps).map(|(ops, bars)| Page { ops, bars }).collect();
    }

    pub fn set_track(&mut self, track: usize) {
        if self.track != track {
            self.track = track;
            self.rebuild();
        }
    }

    pub fn standard(&self) -> bool {
        self.standard
    }

    pub fn set_dark(&mut self, dark: bool) {
        self.dark = dark;
    }

    pub fn toggle_standard(&mut self) {
        self.standard = !self.standard;
        self.rebuild();
    }

    pub fn zoom(&self) -> f32 {
        self.zoom
    }

    pub fn set_zoom(&mut self, zoom: f32) {
        self.zoom = clamp_zoom(zoom);
    }

    pub fn zoom_in(&mut self) {
        self.set_zoom(self.zoom + ZOOM_STEP);
    }

    pub fn zoom_out(&mut self) {
        self.set_zoom(self.zoom - ZOOM_STEP);
    }

    /// Ctrl +, Ctrl -, Ctrl 0 and Ctrl + wheel over the score.
    fn zoom_input(&mut self, ui: &Ui) {
        let (plus, minus, reset, wheel) = ui.input_mut(|i| {
            let plus = i.consume_key(Modifiers::COMMAND, Key::Plus) | i.consume_key(Modifiers::COMMAND, Key::Equals);
            (plus, i.consume_key(Modifiers::COMMAND, Key::Minus), i.consume_key(Modifiers::COMMAND, Key::Num0), i.zoom_delta())
        });
        if plus {
            self.zoom_in();
        } else if minus {
            self.zoom_out();
        } else if reset {
            self.set_zoom(1.0);
        } else if wheel != 1.0 && ui.rect_contains_pointer(ui.max_rect()) {
            self.set_zoom(self.zoom * wheel);
        }
    }

    /// Draws the score with the cursor and selection of `editor` and the playback position `(bar, beat)`, and moves the
    /// editor's cursor on a click (Shift extends the selection).
    pub fn show(&mut self, ui: &mut Ui, editor: &mut ScoreEditor, playback: Option<(i32, i32)>) {
        if self.snapshot != *editor.score() {
            self.snapshot = editor.score().clone();
            self.rebuild();
        }
        self.zoom_input(ui);
        let cursor = Some(editor.cursor()).filter(|c| c.track_index == self.track && c.voice_index == 0);
        let selection = editor.selection().filter(|s| s.track_index == self.track && s.voice_index == 0);
        let follow = playback.is_some() && playback != self.seen_playback;
        let moved = cursor != self.seen_cursor;
        let mut click = None;
        egui::ScrollArea::both().auto_shrink(false).show(ui, |ui| {
            ui.vertical_centered(|ui| {
                for index in 0..self.pages.len() {
                    click = self.page(ui, index, (cursor, selection, playback), follow, moved).or(click.take());
                }
            });
        });
        self.seen_playback = playback;
        self.seen_cursor = cursor;
        if let Some(Click { hit, extend }) = click {
            if extend {
                editor.extend_selection_to(hit.bar, hit.beat);
            } else {
                if editor.cursor().voice_index != 0 {
                    editor.select_voice(0);
                }
                editor.set_cursor(hit.bar, hit.beat, hit.string);
            }
        }
    }

    fn page(
        &self,
        ui: &mut Ui,
        index: usize,
        marks: (Option<ScoreCursor>, Option<BeatSelection>, Option<(i32, i32)>),
        follow: bool,
        moved: bool,
    ) -> Option<Click> {
        let (cursor, selection, playback) = marks;
        let page = &self.pages[index];
        let z = self.zoom;
        let (rect, response) = ui.allocate_exact_size(self.size * z, Sense::CLICK);
        response.widget_info(|| WidgetInfo::labeled(Role::Image, true, &self.names[index]));
        let mut click = None;
        if let Some(pos) = response.interact_pointer_pos().filter(|_| response.clicked()) {
            let p = (pos - rect.min) / z;
            click = hit(&page.bars, p.x, p.y).map(|hit| Click { hit, extend: ui.input(|i| i.modifiers.shift) });
        }
        if ui.is_rect_visible(rect) {
            let painter = ui.painter_at(rect);
            painter.rect_filled(rect, 0.0, color(if self.dark { INK } else { LIGHT_PAGE }));
            let paint = |op: &Op| if self.dark { dark_op(op) } else { op.clone() };
            for op in &page.ops {
                let op = &paint(op);
                match op {
                    Op::Text { x, baseline_y, text, font_size, color: c, anchor, .. } => {
                        let align = match anchor {
                            Anchor::Left => Align2::LEFT_BOTTOM,
                            Anchor::Center => Align2::CENTER_BOTTOM,
                            Anchor::Right => Align2::RIGHT_BOTTOM,
                        };
                        // egui places the bottom of the row; the baseline sits about a fifth of the size above it.
                        let pos = rect.min + Vec2::new(*x, baseline_y + font_size * BASELINE_DROP) * z;
                        painter.text(pos, align, text, FontId::proportional(font_size * z), color(*c));
                    }
                    _ => {
                        painter.add(shape(op, rect.min, z));
                    }
                }
            }
            self.overlays(ui, &painter, rect, page, (cursor, selection, playback));
            self.accessibility(ui, rect, page, cursor, moved);
        }
        let beat_rect =
            |bar: &BarBox, beat: usize| bar.beats.iter().find(|b| b.beat_index == beat).map(|b| beat_rect(bar, b.x, b.width, rect.min, z));
        let target =
            playback.filter(|_| follow).and_then(|(b, n)| bar_of(page, b).zip(usize::try_from(n).ok())).and_then(|(bar, n)| beat_rect(bar, n));
        let target = target.or_else(|| {
            cursor
                .filter(|_| moved && click.is_none())
                .and_then(|c| bar_of(page, i32::try_from(c.bar_index).ok()?).zip(Some(c.beat_index)))
                .and_then(|(bar, n)| beat_rect(bar, n))
        });
        if let Some(r) = target {
            ui.scroll_to_rect(r.expand(40.0), Some(Align::Center));
        }
        ui.add_space(PAGE_GAP);
        click
    }

    fn overlays(
        &self,
        ui: &Ui,
        painter: &egui::Painter,
        rect: Rect,
        page: &Page,
        marks: (Option<ScoreCursor>, Option<BeatSelection>, Option<(i32, i32)>),
    ) {
        let (cursor, selection, playback) = marks;
        let z = self.zoom;
        let playback_color = ui.visuals().selection.stroke.color;
        for bar in &page.bars {
            for beat in &bar.beats {
                let r = beat_rect(bar, beat.x, beat.width, rect.min, z);
                if selection.is_some_and(|s| s.contains(bar.bar_index, beat.beat_index)) {
                    painter.rect_filled(r, 2.0, AMBER.gamma_multiply(0.3));
                }
                if playback.is_some_and(|(b, n)| usize::try_from(b) == Ok(bar.bar_index) && usize::try_from(n) == Ok(beat.beat_index)) {
                    painter.rect_filled(r, 0.0, playback_color.gamma_multiply(0.18));
                    let x = rect.min.x + beat.center_x * z;
                    painter.line_segment([Pos2::new(x, r.top()), Pos2::new(x, r.bottom())], Stroke::new(2.0, playback_color));
                }
                if cursor.is_some_and(|c| c.bar_index == bar.bar_index && c.beat_index == beat.beat_index) {
                    painter.rect_stroke(r, 2.0, Stroke::new(1.5, AMBER), StrokeKind::Inside);
                    let y = rect.min.y + bar.string_y(cursor.map_or(1, |c| c.string)) * z;
                    painter.circle_stroke(Pos2::new(rect.min.x + beat.center_x * z, y), 6.0 * z, Stroke::new(2.0, AMBER));
                }
            }
        }
    }

    /// One screen reader node per bar, beat and note on screen. Only the beat under the cursor can take the keyboard
    /// focus, so Tab stops once on the score and the focus follows the cursor.
    fn accessibility(&self, ui: &mut Ui, rect: Rect, page: &Page, cursor: Option<ScoreCursor>, moved: bool) {
        let Some(track) = self.snapshot.tracks.get(self.track) else { return };
        let z = self.zoom;
        let cursor_id = ui.scope_id().with("score cursor");
        let nobody_has_focus = ui.memory(|m| m.focused().is_none_or(|f| f == cursor_id));
        for bar in &page.bars {
            let bar_rect = Rect::from_min_max(rect.min + Vec2::new(bar.x, bar.top) * z, rect.min + Vec2::new(bar.x + bar.width, bar.bottom) * z);
            if !ui.is_rect_visible(bar_rect) {
                continue;
            }
            let id = ui.scope_id().with(("bar", bar.bar_index));
            ui.interact(bar_rect, id, Sense::hover()).widget_info(|| WidgetInfo::labeled(Role::Group, true, format!("Bar {}", bar.bar_index + 1)));
            let beats = track.bars.get(bar.bar_index).and_then(|b| b.voices.first()).map_or(&[][..], |v| &v.beats[..]);
            for bb in &bar.beats {
                let Some(beat) = beats.get(bb.beat_index) else { continue };
                let r = beat_rect(bar, bb.x, bb.width, rect.min, z);
                let here = cursor.is_some_and(|c| c.bar_index == bar.bar_index && c.beat_index == bb.beat_index);
                let (id, sense) = if here {
                    (cursor_id, Sense::focusable_noninteractive())
                } else {
                    (ui.scope_id().with(("beat", bar.bar_index, bb.beat_index)), Sense::hover())
                };
                let response = ui.interact(r, id, sense);
                let label = beat_label(bar.bar_index, bb.beat_index, beat);
                response.widget_info(|| WidgetInfo::selected(Role::ListItem, true, here, &label));
                if here && moved && nobody_has_focus {
                    response.request_focus();
                }
                for note in &beat.notes {
                    let c = Pos2::new(rect.min.x + bb.center_x * z, rect.min.y + bar.string_y(note.string) * z);
                    let note_id = ui.scope_id().with(("note", bar.bar_index, bb.beat_index, note.string));
                    ui.interact(Rect::from_center_size(c, Vec2::new(8.0, bar.tab_line_spacing) * z), note_id, Sense::hover())
                        .widget_info(|| WidgetInfo::labeled(Role::Label, true, note_label(bar.bar_index, bb.beat_index, note)));
                }
            }
        }
    }
}

fn bar_of(page: &Page, bar_index: i32) -> Option<&BarBox> {
    page.bars.iter().find(|b| i32::try_from(b.bar_index) == Ok(bar_index))
}

fn beat_rect(bar: &BarBox, x: f32, width: f32, origin: Pos2, zoom: f32) -> Rect {
    Rect::from_min_max(origin + Vec2::new(x, bar.top) * zoom, origin + Vec2::new(x + width, bar.bottom) * zoom)
}

/// The display list's light-paper colours on ink: the lighter the colour, the nearer ink, the darker, the nearer paper.
fn dark_color(rgb: u32) -> u32 {
    let [_, r, g, b] = rgb.to_be_bytes();
    let lin = |c: u8| {
        let c = f32::from(c) / 255.0;
        if c <= 0.04045 { c / 12.92 } else { ((c + 0.055) / 1.055).powf(2.4) }
    };
    let t = (0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)).sqrt().clamp(0.0, 1.0);
    let mix = |p: u32, i: u32| ((p as f32) * (1.0 - t) + (i as f32) * t).round() as u32;
    let ch = |shift: u32| mix((PAPER >> shift) & 0xFF, (INK >> shift) & 0xFF) << shift;
    ch(16) | ch(8) | ch(0)
}

fn dark_op(op: &Op) -> Op {
    let stroke = |s: &Option<guitarcraft_render::Stroke>| s.map(|s| guitarcraft_render::Stroke { color: dark_color(s.color), ..s });
    let fill = |f: &Option<u32>| f.map(dark_color);
    let mut op = op.clone();
    match &mut op {
        Op::Rect { fill: f, stroke: s, .. } | Op::Circle { fill: f, stroke: s, .. } | Op::Oval { fill: f, stroke: s, .. } => {
            *f = fill(f);
            *s = stroke(s);
        }
        Op::Line { color, .. } | Op::Quad { color, .. } | Op::Cubic { color, .. } | Op::Text { color, .. } => *color = dark_color(*color),
    }
    op
}

fn color(rgb: u32) -> Color32 {
    let [_, r, g, b] = rgb.to_be_bytes();
    Color32::from_rgb(r, g, b)
}

fn stroke_of(s: Option<guitarcraft_render::Stroke>, zoom: f32) -> Stroke {
    s.map_or(Stroke::NONE, |s| Stroke::new(s.width * zoom, color(s.color)))
}

fn fill_of(fill: Option<u32>) -> Color32 {
    fill.map_or(Color32::TRANSPARENT, color)
}

fn oval(
    (origin, zoom): (Pos2, f32),
    (cx, cy, rx, ry, angle_deg): (f32, f32, f32, f32, f32),
    fill: Option<u32>,
    stroke: Option<guitarcraft_render::Stroke>,
) -> Shape {
    let (sin, cos) = angle_deg.to_radians().sin_cos();
    let points = (0..OVAL_STEPS)
        .map(|i| {
            let t = i as f32 / OVAL_STEPS as f32 * std::f32::consts::TAU;
            let (x, y) = (rx * t.cos(), ry * t.sin());
            origin + Vec2::new(cx + x * cos - y * sin, cy + x * sin + y * cos) * zoom
        })
        .collect();
    Shape::Path(PathShape { points, closed: true, fill: fill_of(fill), stroke: stroke_of(stroke, zoom).into() })
}

fn shape(op: &Op, origin: Pos2, zoom: f32) -> Shape {
    let at = |x: f32, y: f32| origin + Vec2::new(x, y) * zoom;
    let line = |c: u32, width: f32| Stroke::new(width * zoom, color(c));
    match *op {
        Op::Rect { x, y, width, height, fill, stroke } => RectShape::new(
            Rect::from_min_size(at(x, y), Vec2::new(width, height) * zoom),
            0.0,
            fill_of(fill),
            stroke_of(stroke, zoom),
            StrokeKind::Middle,
        )
        .into(),
        Op::Line { x1, y1, x2, y2, color: c, width } => Shape::line_segment([at(x1, y1), at(x2, y2)], line(c, width)),
        Op::Circle { cx, cy, radius, fill, stroke } => {
            CircleShape { center: at(cx, cy), radius: radius * zoom, fill: fill_of(fill), stroke: stroke_of(stroke, zoom) }.into()
        }
        Op::Oval { cx, cy, rx, ry, angle_deg, fill, stroke } => oval((origin, zoom), (cx, cy, rx, ry, angle_deg), fill, stroke),
        Op::Quad { x0, y0, cx, cy, x1, y1, color: c, width } => Shape::QuadraticBezier(QuadraticBezierShape::from_points_stroke(
            [at(x0, y0), at(cx, cy), at(x1, y1)],
            false,
            Color32::TRANSPARENT,
            line(c, width),
        )),
        Op::Cubic { x0, y0, c1x, c1y, c2x, c2y, x1, y1, color: c, width } => Shape::CubicBezier(CubicBezierShape::from_points_stroke(
            [at(x0, y0), at(c1x, c1y), at(c2x, c2y), at(x1, y1)],
            false,
            Color32::TRANSPARENT,
            line(c, width),
        )),
        Op::Text { .. } => Shape::Noop,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn contrast(a: u32, b: u32) -> f32 {
        let lum = |rgb: u32| {
            let [_, r, g, b] = rgb.to_be_bytes();
            let lin = |c: u8| {
                let c = f32::from(c) / 255.0;
                if c <= 0.04045 { c / 12.92 } else { ((c + 0.055) / 1.055).powf(2.4) }
            };
            0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
        };
        let (a, b) = (lum(a), lum(b));
        (a.max(b) + 0.05) / (a.min(b) + 0.05)
    }

    #[test]
    fn notation_is_readable_on_both_papers() {
        let text = guitarcraft_render::COLOR_TEXT;
        assert!(contrast(text, LIGHT_PAGE) >= 4.5);
        assert!(contrast(dark_color(text), INK) >= 4.5);
        assert!(contrast(dark_color(LIGHT_PAGE), INK) < 1.1, "white fills vanish into the page");
    }

    fn band() -> Score {
        guitarcraft_testkit::fixtures().into_iter().find(|f| f.name == "gp5_v510_band.gp5").unwrap().score
    }

    #[test]
    fn every_page_op_but_text_becomes_a_shape_at_the_page_origin() {
        let view = ScoreView::new(&band(), 0);
        assert!(!view.pages.is_empty() && view.size.x > 0.0 && view.size.y > 0.0);
        let origin = Pos2::new(1000.0, 2000.0);
        for op in view.pages.iter().flat_map(|p| &p.ops) {
            let shape = shape(op, origin, 1.0);
            if matches!(op, Op::Text { .. }) {
                assert!(matches!(shape, Shape::Noop));
            } else {
                let bounds = shape.visual_bounding_rect();
                assert!(bounds.min.x >= origin.x - 2.0 && bounds.min.y >= origin.y - 2.0, "{op:?} lies on the page: {bounds:?}");
            }
        }
        assert_eq!(color(0x12_34_56), Color32::from_rgb(0x12, 0x34, 0x56));
    }

    #[test]
    fn a_point_on_a_beat_and_string_hits_that_bar_beat_and_string() {
        let view = ScoreView::new(&band(), 0);
        let bars = &view.pages[0].bars;
        let bar = &bars[1];
        let beat = &bar.beats[bar.beats.len() - 1];
        let found = hit(bars, beat.center_x, bar.string_y(3) + 1.0);
        assert_eq!(found, Some(Hit { bar: bar.bar_index, beat: beat.beat_index, string: 3 }));
        assert_eq!(hit(bars, -50.0, -50.0), None);
    }

    #[test]
    fn zoom_stays_between_the_limits() {
        let mut view = ScoreView::new(&band(), 0);
        for _ in 0..30 {
            view.zoom_in();
        }
        assert_eq!(view.zoom(), ZOOM_MAX);
        for _ in 0..30 {
            view.zoom_out();
        }
        assert_eq!(view.zoom(), ZOOM_MIN);
        view.set_zoom(99.0);
        assert_eq!(view.zoom(), ZOOM_MAX);
    }

    #[test]
    fn toggling_standard_notation_draws_the_pages_again() {
        let mut view = ScoreView::new(&band(), 0);
        let with = view.pages[0].ops.len();
        view.toggle_standard();
        assert!(!view.standard() && view.pages[0].ops.len() < with);
    }

    #[test]
    fn screen_reader_names_give_bar_beat_fret_and_string() {
        let note = Note { string: 2, fret: 5, ..Note::default() };
        assert_eq!(note_label(2, 1, &note), "Bar 3, beat 2, fret 5 on string 2");
        let beat = Beat { notes: vec![note, Note { string: 3, fret: 7, ..Note::default() }], ..Beat::default() };
        assert_eq!(beat_label(2, 1, &beat), "Bar 3, beat 2, fret 5 on string 2, fret 7 on string 3");
        assert_eq!(beat_label(0, 0, &Beat { is_rest: true, ..Beat::default() }), "Bar 1, beat 1, rest");
    }
}
