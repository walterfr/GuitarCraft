//! The track bar: one row per track with its visibility, mute, solo, volume, pan and equaliser, then a cell per bar.
//! The header, the controls and the last row, with the master and the section names, stay put while the cells scroll.

use super::mixer::{Master, Mix, TrackMix};
use super::{AMBER, INK, Outcome, PAPER, contrast};
use crate::i18n::{tr, tr_fmt};
use crate::score_view::ScoreView;
use crate::studio_bar::{IconKind, icon_response};
use craft_ui::contract::{Bind, Props as _, Show as _, Sizing};
use craft_ui::value_drag::Slider;
use egui::{
    Align2, Color32, EventFilter, FontId, Id, Key, PointerButton, Pos2, Rect, Response, Role, Sense, Shape, Stroke, StrokeKind, Ui, UiBuilder, Vec2,
    WidgetInfo, pos2, vec2,
};
use guitarcraft_edit::ScoreEditor;
use guitarcraft_engine::Document;
use guitarcraft_model::{Bar, Score, Track, TrackFx};
use std::ops::Range;

/// Height of every row and width of a bar's column; a cell leaves a gap of one point to the next.
const ROW: f32 = 24.0;
/// Width of the controls left of the cells, and where each starts in it.
const LEFT: f32 = PAN_X + 2.0 * ROW + 6.0;
const STRIPE: f32 = 4.0;
const EYE_X: f32 = 130.0;
const MUTE_X: f32 = EYE_X + ROW + 1.0;
const SOLO_X: f32 = MUTE_X + ROW + 1.0;
const VOLUME_X: f32 = SOLO_X + ROW + 5.0;
const VOLUME_WIDTH: f32 = 86.0;
const PAN_X: f32 = VOLUME_X + VOLUME_WIDTH + 4.0;
const EQ_X: f32 = PAN_X + ROW + 1.0;
const MAX_VOLUME: i32 = 150;
/// The master only turns down: above its full level the sound would clip.
const MAX_MASTER: i32 = 100;
/// How far the pan goes each side, and what an arrow key moves it by.
const MAX_PAN: i32 = 100;
const PAN_STEP: i32 = 5;
/// Which way a knob points at the end of its range, from straight up.
const KNOB_TURN: f32 = 0.75 * std::f32::consts::PI;
/// A track colour whose brightest channel is below this is hard to tell from an empty cell.
const DARK_BELOW: u8 = 0x60;

const TRACK_PALETTE: [Color32; 8] = [
    Color32::from_rgb(0x4E, 0x9A, 0xD6),
    Color32::from_rgb(0x52, 0xB7, 0x88),
    Color32::from_rgb(0xE0, 0x6C, 0x75),
    Color32::from_rgb(0xA6, 0x7C, 0xD8),
    Color32::from_rgb(0x3E, 0xB4, 0xB0),
    Color32::from_rgb(0xD9, 0x77, 0x57),
    Color32::from_rgb(0x7B, 0xA0, 0x5B),
    Color32::from_rgb(0xC9, 0x8A, 0x3A),
];

/// Whether `bar` has a played note in any voice.
fn has_notes(bar: &Bar) -> bool {
    bar.voices.iter().flat_map(|v| &v.beats).any(|b| !b.is_rest && !b.is_empty && !b.notes.is_empty())
}

/// Whether 0-based `bar_index` falls inside `loop_bars` (0-based, either order).
fn in_loop_range(bar_index: usize, loop_bars: Option<(i32, i32)>) -> bool {
    let Some((a, b)) = loop_bars else { return false };
    let Ok(idx) = i32::try_from(bar_index) else { return false };
    idx >= a.min(b) && idx <= a.max(b)
}

/// The track's own colour, or the palette's for its index when it has none (black) or a dark one.
fn track_color(color_rgb: i32, index: usize) -> Color32 {
    let [_, r, g, b] = color_rgb.to_be_bytes();
    if r.max(g).max(b) < DARK_BELOW { TRACK_PALETTE[index % TRACK_PALETTE.len()] } else { Color32::from_rgb(r, g, b) }
}

/// Selects the whole bars between `a` and `b` (either order) of `track`, in the voice the editor lands in.
fn select_bars(editor: &mut ScoreEditor, track: usize, a: usize, b: usize) {
    editor.select_track(track);
    editor.set_cursor(a.min(b), 0, editor.cursor().string);
    editor.extend_selection_to(a.max(b), usize::MAX);
}

/// What the panel keeps between frames.
#[derive(Default)]
pub struct State {
    /// The (track, bar) of the grid's Tab stop.
    stop: (usize, usize),
    /// Where Shift+arrows extend the selection from.
    anchor: usize,
    /// The (track, bar) a mouse drag began on, and the bar it is at.
    drag: Option<(usize, usize, usize)>,
}

/// What the user asked for this frame.
#[derive(Clone, Copy)]
enum Ask {
    Track(usize),
    Bar(usize, usize),
    Bars(usize, usize, usize),
    ToggleShown(usize),
    ToggleAllTracks,
    AddTrack,
    Equalize(usize, TrackFx),
}

/// Where the rows and columns are this frame.
#[derive(Clone, Copy)]
struct Grid {
    /// Top left of the first track's first cell, wherever it has scrolled to.
    origin: Pos2,
    /// The panel on the screen.
    view: Rect,
    tracks: usize,
    bars: usize,
    id: Id,
}

impl Grid {
    /// The room of the cells: what the header, the section row and the controls leave.
    fn cells(&self) -> Rect {
        Rect::from_min_max(self.view.min + vec2(LEFT, ROW), pos2(self.view.right(), self.sections_top()))
    }

    /// The section row follows the last track, or stays at the bottom edge while tracks scroll under it.
    fn sections_top(&self) -> f32 {
        (self.origin.y + self.tracks as f32 * ROW).min(self.view.bottom() - ROW)
    }

    fn bar_left(&self, bar: usize) -> f32 {
        self.origin.x + bar as f32 * ROW
    }

    fn cell(&self, track: usize, bar: usize) -> Rect {
        Rect::from_min_size(pos2(self.bar_left(bar), self.origin.y + track as f32 * ROW), Vec2::splat(ROW - 1.0))
    }

    fn bar_at(&self, x: f32) -> usize {
        (((x - self.origin.x) / ROW).max(0.0) as usize).min(self.bars.saturating_sub(1))
    }

    fn cell_id(&self, track: usize, bar: usize) -> Id {
        self.id.with(("cell", track, bar))
    }

    fn visible_bars(&self) -> Range<usize> {
        if self.bars == 0 { 0..0 } else { self.bar_at(self.view.left() + LEFT)..self.bar_at(self.view.right()) + 1 }
    }

    /// Scrolls so that `rect` is clear of the parts that stay put.
    fn reveal(&self, ui: &Ui, rect: Rect) {
        ui.scroll_to_rect(Rect::from_min_max(rect.min - vec2(LEFT, ROW), rect.max + vec2(0.0, ROW)), None);
    }
}

/// A child of `ui` that paints and takes the pointer only inside `clip`.
fn clipped(ui: &mut Ui, clip: Rect) -> Ui {
    let mut child = ui.new_child(UiBuilder::new().max_rect(clip));
    child.set_clip_rect(clip.intersect(ui.clip_rect()));
    child
}

/// The panel's colour, `amount` of the way to the text's.
fn raised(ui: &Ui, amount: f32) -> Color32 {
    ui.visuals().panel_fill.lerp_to_gamma(ui.visuals().strong_text_color(), amount)
}

/// Text that stands back a little, still readable on the panel.
fn dim_text(ui: &Ui) -> Color32 {
    raised(ui, 0.75)
}

fn empty_cell(ui: &Ui) -> Color32 {
    raised(ui, 0.12)
}

fn focus_ring(ui: &Ui, response: &Response, rect: Rect) {
    if response.has_focus() {
        ui.painter().rect_stroke(rect, 2.0, Stroke::new(2.0, ui.visuals().strong_text_color()), StrokeKind::Inside);
    }
}

/// What the rows show of the rest of the app.
struct Shown<'a> {
    score: &'a Score,
    /// The current track, and the bar to mark: the playback's, or the cursor's while it is stopped.
    current: (usize, usize),
    /// The track of the selection, its first and its last bar.
    selected: Option<(usize, usize, usize)>,
    playback_bar: Option<i32>,
    loop_bars: Option<(i32, i32)>,
}

impl Shown<'_> {
    fn playing(&self, bar: usize) -> bool {
        self.playback_bar.is_some_and(|b| usize::try_from(b) == Ok(bar))
    }

    fn selects(&self, track: usize, bar: usize) -> bool {
        self.selected.is_some_and(|(t, from, to)| t == track && (from..=to).contains(&bar))
    }
}

/// Moves the Tab stop with the arrow keys while it has the focus; Shift+Left and Shift+Right select the bars on the way.
/// Returns whether the stop moved, and the selection to make.
fn grid_keys(ui: &Ui, grid: &Grid, state: &mut State, cursor: (usize, usize)) -> (bool, Option<Ask>) {
    let id = grid.cell_id(state.stop.0, state.stop.1);
    if !ui.memory(|m| m.has_focus(id)) {
        state.stop = cursor;
        state.anchor = cursor.1;
        return (false, None);
    }
    ui.memory_mut(|m| m.set_focus_lock_filter(id, EventFilter { horizontal_arrows: true, vertical_arrows: true, ..EventFilter::default() }));
    let (pressed, shift) = ui.input(|i| {
        let keys = [(Key::ArrowLeft, (0, -1)), (Key::ArrowRight, (0, 1)), (Key::ArrowUp, (-1, 0)), (Key::ArrowDown, (1, 0))];
        let plain = !i.modifiers.command && !i.modifiers.alt;
        (keys.into_iter().find(|(key, _)| plain && i.key_pressed(*key)).map(|(_, by)| by), i.modifiers.shift)
    });
    let Some((down, right)) = pressed.filter(|by| !shift || by.0 == 0) else { return (false, None) };
    let step = |at: usize, by: isize, count: usize| at.saturating_add_signed(by).min(count.saturating_sub(1));
    state.stop = (step(state.stop.0, down, grid.tracks), step(state.stop.1, right, grid.bars));
    if shift {
        return (true, Some(Ask::Bars(state.stop.0, state.anchor, state.stop.1)));
    }
    state.anchor = state.stop.1;
    (true, None)
}

struct CellFace {
    fill: Color32,
    filled: bool,
    here: bool,
    selected: bool,
    /// Whether the selection begins and whether it ends here.
    ends: (bool, bool),
}

/// Ink or paper, whichever stands out on `fill`.
fn mark_color(fill: Color32) -> Color32 {
    if contrast(INK, fill) >= contrast(PAPER, fill) { INK } else { PAPER }
}

fn paint_cell(ui: &Ui, rect: Rect, response: &Response, face: &CellFace) {
    let mut fill = face.fill;
    if face.selected {
        fill = fill.lerp_to_gamma(PAPER, 0.5);
    }
    if response.hovered() {
        fill = fill.lerp_to_gamma(Color32::WHITE, 0.25);
    }
    ui.painter().rect_filled(rect, 0.0, fill);
    if face.here {
        ui.painter().rect_filled(Rect::from_center_size(rect.center(), Vec2::splat(ROW * 0.5)), 3.0, mark_color(fill));
    }
    for (end, x) in [(face.ends.0, rect.left() + 1.0), (face.ends.1, rect.right() - 1.0)] {
        if end {
            ui.painter().vline(x, rect.y_range(), Stroke::new(2.0, mark_color(fill)));
        }
    }
    focus_ring(ui, response, rect);
}

fn cell_label(track: &str, bar: usize, face: &CellFace, looped: bool) -> String {
    let args = [("track", track), ("bar", &(bar + 1).to_string())];
    let mut label = if face.filled { tr_fmt("{track}, bar {bar}, has notes", &args) } else { tr_fmt("{track}, bar {bar}, empty", &args) };
    for (on, word) in [(face.here, tr("current")), (face.selected, tr("selected")), (looped, tr("looped"))] {
        if on {
            label = format!("{label}, {word}");
        }
    }
    label
}

/// The cells of one track in `color`. The one at the Tab `stop` is there even when it is scrolled out of sight. Returns the
/// cell that was clicked or dragged from, and what that asks.
fn track_cells(ui: &Ui, grid: &Grid, shown: &Shown<'_>, (t, track): (usize, &Track), (color, stop): (Color32, Option<usize>)) -> Option<(Ask, bool)> {
    let visible = grid.visible_bars();
    let mut ask = None;
    // A finger drags to scroll; only the mouse drags to select.
    let pointer = if ui.input(|i| i.any_touches()) { Sense::CLICK } else { Sense::CLICK | Sense::DRAG };
    for bar in visible.clone().chain(stop.filter(|b| !visible.contains(b))) {
        let rect = grid.cell(t, bar);
        let sense = if stop == Some(bar) { pointer | Sense::FOCUSABLE } else { pointer };
        let response = ui.interact(rect, grid.cell_id(t, bar), sense);
        let filled = track.bars.get(bar).is_some_and(has_notes);
        let fill = if filled { color } else { empty_cell(ui) };
        let ends = shown.selected.map_or((false, false), |(track, from, to)| (track == t && from == bar, track == t && to == bar));
        let face = CellFace { fill, filled, here: shown.current == (t, bar), selected: shown.selects(t, bar), ends };
        response.widget_info(|| {
            WidgetInfo::selected(
                Role::Button,
                true,
                face.here || face.selected,
                cell_label(&track.name, bar, &face, in_loop_range(bar, shown.loop_bars)),
            )
        });
        paint_cell(ui, rect, &response, &face);
        let dragged = response.drag_started_by(PointerButton::Primary);
        if dragged || response.double_clicked() {
            ask = Some((Ask::Bars(t, bar, bar), dragged));
        } else if response.clicked() {
            ask = Some((Ask::Bar(t, bar), false));
        }
    }
    ask
}

/// The lines over the cells: the loop and the playback position.
fn paint_grid_lines(ui: &Ui, grid: &Grid, shown: &Shown<'_>) {
    let painter = ui.painter();
    for bar in grid.visible_bars() {
        let (first, last) = (grid.cell(0, bar), grid.cell(grid.tracks.saturating_sub(1), bar));
        if in_loop_range(bar, shown.loop_bars) {
            for t in 0..grid.tracks {
                let line = grid.cell(t, bar).with_min_y(grid.cell(t, bar).bottom() - 3.0).expand2(vec2(0.5, 0.0));
                painter.rect_filled(line, 0.0, AMBER);
                painter.hline(line.x_range(), line.top(), Stroke::new(1.0, INK));
            }
        }
        if shown.playing(bar) {
            let line = Rect::from_min_max(first.min, pos2(first.left() + 2.5, last.bottom()));
            painter.rect(line, 0.0, AMBER, Stroke::new(1.0, INK), StrokeKind::Outside);
        }
    }
}

/// The grid: what was asked, by the pointer or the keys.
fn cells(ui: &Ui, grid: &Grid, shown: &Shown<'_>, state: &mut State, mix: &Mix) -> Option<Ask> {
    let (moved, mut ask) = grid_keys(ui, grid, state, shown.current);
    let mix = mix.state();
    let empty = empty_cell(ui);
    for (t, track) in shown.score.tracks.iter().enumerate() {
        let stop = (state.stop.0 == t).then_some(state.stop.1);
        if stop.is_none() && !grid.cells().y_range().intersects(grid.cell(t, 0).y_range()) {
            continue;
        }
        let mut color = track_color(track.color_rgb, t);
        if !i32::try_from(t).is_ok_and(|t| mix.is_audible(t)) {
            color = color.lerp_to_gamma(empty, 0.6);
        }
        if let Some((asked, dragged)) = track_cells(ui, grid, shown, (t, track), (color, stop)) {
            if let Ask::Bars(_, bar, _) = asked
                && dragged
            {
                state.drag = Some((t, bar, bar));
            }
            ask = Some(asked);
        }
    }
    let stop = grid.cell_id(state.stop.0, state.stop.1);
    if moved {
        ui.memory_mut(|m| m.request_focus(stop));
    }
    if moved || ui.ctx().read_response(stop).is_some_and(|r| r.gained_focus()) {
        grid.reveal(ui, grid.cell(state.stop.0, state.stop.1));
    }
    paint_grid_lines(ui, grid, shown);
    drag_on(ui, grid, state).or(ask)
}

/// A drag that goes on selects up to the bar under the pointer, wherever the pointer is.
fn drag_on(ui: &Ui, grid: &Grid, state: &mut State) -> Option<Ask> {
    let (t, from, at) = state.drag?;
    let Some(pos) = ui.input(|i| i.pointer.latest_pos().filter(|_| i.pointer.primary_down())) else {
        state.drag = None;
        return None;
    };
    let to = grid.bar_at(pos.x);
    grid.reveal(ui, grid.cell(t, to));
    state.drag = Some((t, from, to));
    (to != at).then_some(Ask::Bars(t, from, to))
}

/// The bar numbers: a click goes to that bar of the current track.
fn header_bars(ui: &Ui, grid: &Grid, shown: &Shown<'_>) -> Option<Ask> {
    let mut ask = None;
    let (track, mark) = shown.current;
    for bar in grid.visible_bars() {
        let rect = Rect::from_min_size(pos2(grid.bar_left(bar), grid.view.top()), Vec2::splat(ROW - 1.0));
        let response = ui.interact(rect, grid.id.with(("bar", bar)), Sense::CLICK);
        let label = || tr_fmt("Go to bar {n}", &[("n", &(bar + 1).to_string())]);
        response.widget_info(|| WidgetInfo::selected(Role::Button, true, bar == mark, label()));
        if in_loop_range(bar, shown.loop_bars) {
            ui.painter().rect_filled(rect.expand2(vec2(0.5, 0.0)), 0.0, AMBER.gamma_multiply(0.25));
        }
        if response.hovered() {
            ui.painter().rect_filled(rect, 2.0, raised(ui, 0.12));
        }
        if bar == mark {
            let (x, y) = (rect.center().x, rect.top() + 1.0);
            let edge = Stroke::new(1.0, ui.visuals().strong_text_color());
            ui.painter().add(Shape::convex_polygon(vec![pos2(x - 5.0, y), pos2(x + 5.0, y), pos2(x, y + 6.0)], AMBER, edge));
        }
        if response.clicked() {
            ask = Some(Ask::Bar(track, bar));
        }
    }
    // After the cells' marks, as a number may be wider than its cell: 1, 4, 8, 12...
    for bar in grid.visible_bars().filter(|b| *b == 0 || (b + 1).is_multiple_of(4)) {
        let at = pos2(grid.bar_left(bar) + (ROW - 1.0) / 2.0, grid.view.top() + ROW - 2.0);
        ui.painter().text(at, Align2::CENTER_BOTTOM, (bar + 1).to_string(), FontId::proportional(11.0), ui.visuals().strong_text_color());
    }
    ask
}

/// The section row: a name runs from its first bar to the next section; a click goes to the bar under the pointer.
fn section_strip(ui: &Ui, grid: &Grid, shown: &Shown<'_>) -> Option<Ask> {
    let mut ask = None;
    let named = shown.score.master_bars.iter().enumerate().filter_map(|(b, m)| Some((b, m.marker.as_ref()?.title.trim())));
    let mut spans: Vec<(usize, &str)> = named.filter(|(_, name)| !name.is_empty()).collect();
    if spans.first().is_none_or(|(bar, _)| *bar > 0) {
        spans.insert(0, (0, ""));
    }
    for (i, &(bar, name)) in spans.iter().enumerate() {
        let end = grid.view.right().max(grid.bar_left(grid.bars));
        let right = spans.get(i + 1).map_or(end, |(next, _)| grid.bar_left(*next));
        let rect = Rect::from_min_max(pos2(grid.bar_left(bar), grid.sections_top()), pos2(right, grid.sections_top() + ROW));
        let response = ui.interact(rect, grid.id.with(("section", bar)), Sense::CLICK);
        let n = (bar + 1).to_string();
        let label =
            if name.is_empty() { tr_fmt("Go to bar {n}", &[("n", &n)]) } else { tr_fmt("{section}, bar {n}", &[("section", name), ("n", &n)]) };
        response.widget_info(|| WidgetInfo::labeled(Role::Button, true, label.clone()));
        if response.clicked() {
            ask = Some(Ask::Bar(shown.current.0, response.interact_pointer_pos().map_or(bar, |p| grid.bar_at(p.x))));
        }
        if name.is_empty() {
            continue;
        }
        let painter = ui.painter().with_clip_rect(rect.intersect(ui.clip_rect()));
        let (x, y) = (rect.left() + 3.0, rect.top() + 6.0);
        painter.vline(x, y..=rect.bottom() - 5.0, Stroke::new(1.5, AMBER));
        painter.add(Shape::convex_polygon(vec![pos2(x, y), pos2(x + 8.0, y + 3.0), pos2(x, y + 6.0)], AMBER, Stroke::NONE));
        painter.text(pos2(x + 12.0, rect.center().y), Align2::LEFT_CENTER, name, FontId::proportional(12.0), ui.visuals().strong_text_color());
        response.on_hover_text(name);
    }
    ask
}

/// The number and name of a track: a click makes it the current one.
fn name_button(ui: &Ui, grid: &Grid, t: usize, track: &Track, current: bool) -> Response {
    let row = Rect::from_min_size(pos2(grid.view.left(), grid.cell(t, 0).top()), vec2(LEFT, ROW - 1.0));
    let rect = Rect::from_min_max(row.min + vec2(STRIPE, 0.0), pos2(row.left() + EYE_X - 2.0, row.bottom()));
    let response = ui.interact(rect, grid.id.with(("name", t)), Sense::click());
    response.widget_info(|| WidgetInfo::selected(Role::Button, true, current, format!("{} {}", t + 1, track.name)));
    let painter = ui.painter();
    if current {
        painter.rect_filled(row, 0.0, raised(ui, 0.16));
    } else if response.hovered() {
        painter.rect_filled(rect, 0.0, raised(ui, 0.08));
    }
    painter.rect_filled(row.with_max_x(row.left() + STRIPE), 0.0, track_color(track.color_rgb, t));
    let font = FontId::proportional(12.0);
    painter.text(pos2(rect.left() + 20.0, rect.center().y), Align2::RIGHT_CENTER, t + 1, font.clone(), ui.visuals().strong_text_color());
    let color = ui.visuals().strong_text_color();
    let mut job = egui::text::LayoutJob::simple_singleline(track.name.clone(), font, color);
    job.wrap = egui::text::TextWrapping::truncate_at_width(rect.width() - 28.0);
    let galley = painter.layout_job(job);
    let elided = galley.elided;
    painter.galley(pos2(rect.left() + 26.0, rect.center().y - galley.size().y / 2.0), galley, color);
    focus_ring(ui, &response, rect);
    if elided { response.on_hover_text(&track.name) } else { response }
}

/// An icon button of a row, at `at`.
fn row_button(ui: &mut Ui, at: Pos2, kind: IconKind, (label, tooltip): (&str, &str), on: Option<bool>) -> Response {
    let rect = Rect::from_min_size(at, Vec2::splat(ROW));
    ui.scope_builder(UiBuilder::new().max_rect(rect), |ui| icon_response(ui, kind, label, tooltip, on.unwrap_or(false), on.is_some())).inner
}

/// An icon button of a row that only acts; `lit` marks it.
fn icon_at(ui: &mut Ui, at: Pos2, kind: IconKind, (label, tooltip): (&str, &str), lit: bool) -> Response {
    let rect = Rect::from_min_size(at, Vec2::splat(ROW));
    ui.scope_builder(UiBuilder::new().max_rect(rect), |ui| icon_response(ui, kind, label, tooltip, lit, false)).inner
}

/// `row` tells the sliders of rows of one name apart.
fn volume_slider(ui: &mut Ui, at: Pos2, (row, label): (usize, &str), percent: &mut i32, max: i32) -> Response {
    let mut volume = f64::from(*percent);
    let rect = Rect::from_min_size(at, vec2(VOLUME_WIDTH, ROW - 1.0));
    let layout = egui::Layout::left_to_right(egui::Align::Center);
    let slider = ui.scope_builder(UiBuilder::new().max_rect(rect).layout(layout), |ui| {
        Slider::new(Bind::bound(&mut volume).reset(f64::from(TrackMix::default().volume)), 0.0..=f64::from(max))
            .id_salt(("volume", row))
            .label(label.to_owned())
            .value_text(format!("{percent} %"))
            .step(1.0)
            .sizing(Sizing::Fill)
            .show(ui)
            .response
    });
    *percent = volume.round() as i32;
    slider.inner
}

/// Where a pan of `percent` is, in words.
fn pan_text(percent: i32) -> String {
    let n = percent.abs().to_string();
    match percent {
        0 => tr("Centre"),
        ..0 => tr_fmt("{n} % left", &[("n", &n)]),
        _ => tr_fmt("{n} % right", &[("n", &n)]),
    }
}

/// The steps the arrow keys and a screen reader ask of the knob that has the focus, and the value a screen reader sets.
fn knob_keys(ui: &Ui, response: &Response) -> (i32, Option<i32>) {
    use egui::accesskit::{Action, ActionData};
    let focused = response.has_focus();
    if focused {
        let arrows = EventFilter { horizontal_arrows: true, vertical_arrows: true, ..EventFilter::default() };
        ui.memory_mut(|m| m.set_focus_lock_filter(response.id, arrows));
    }
    ui.input(|i| {
        let count = |keys: [Key; 2], action| {
            let pressed = if focused { keys.map(|key| i.num_presses(key)).iter().sum() } else { 0 };
            i32::try_from(pressed + i.num_accesskit_action_requests(response.id, action)).unwrap_or(0)
        };
        let up = count([Key::ArrowRight, Key::ArrowUp], Action::Increment);
        let down = count([Key::ArrowLeft, Key::ArrowDown], Action::Decrement);
        let set = i.accesskit_action_requests(response.id, Action::SetValue).filter_map(|request| match request.data {
            Some(ActionData::NumericValue(value)) => Some(value.round() as i32),
            _ => None,
        });
        (up - down, set.last())
    })
}

/// A knob from left to right: a drag right or up turns it right, a double click puts it back in the middle.
fn pan_knob(ui: &Ui, at: Pos2, (row, label): (usize, &str), pan: &mut i32) -> Response {
    let rect = Rect::from_min_size(at, Vec2::splat(ROW - 1.0));
    let response = ui.interact(rect, ui.scope_id().with(("pan", row)), Sense::click_and_drag());
    let (steps, set) = knob_keys(ui, &response);
    let mut value = set.unwrap_or(*pan + steps * PAN_STEP);
    if response.drag_started() {
        ui.data_mut(|d| d.insert_temp(response.id, *pan));
    }
    if let Some(moved) = response.total_drag_delta().filter(|_| response.dragged()) {
        value = ui.data(|d| d.get_temp(response.id)).unwrap_or(*pan) + (moved.x - moved.y).round() as i32;
    }
    if response.double_clicked() {
        value = 0;
    }
    *pan = value.clamp(-MAX_PAN, MAX_PAN);
    response.widget_info(|| WidgetInfo::slider(true, f64::from(*pan), label));
    ui.ctx().accesskit_node_builder(response.id, |node| {
        use egui::accesskit::Action;
        node.set_min_numeric_value(f64::from(-MAX_PAN));
        node.set_max_numeric_value(f64::from(MAX_PAN));
        node.set_numeric_value_step(f64::from(PAN_STEP));
        node.set_value(pan_text(*pan));
        [Action::SetValue, Action::Increment, Action::Decrement].into_iter().for_each(|action| node.add_action(action));
    });
    let (center, radius, line) = (rect.center(), ROW * 0.36, ui.visuals().strong_text_color());
    let fill = if response.hovered() || response.dragged() { raised(ui, 0.24) } else { raised(ui, 0.12) };
    ui.painter().circle(center, radius, fill, Stroke::new(1.0, dim_text(ui)));
    let (sin, cos) = (*pan as f32 / MAX_PAN as f32 * KNOB_TURN).sin_cos();
    let hand = vec2(sin, -cos);
    ui.painter().line_segment([center + hand * radius * 0.3, center + hand * radius], Stroke::new(2.0, line));
    focus_ring(ui, &response, rect);
    response.on_hover_text(format!("{label}: {}", pan_text(*pan)))
}

/// The last row's controls: the volume and the balance of all tracks together. Returns whether they changed.
fn master_controls(ui: &mut Ui, row: Rect, master: &mut Master) -> bool {
    let before = *master;
    let (name, at) = (tr("Master"), |x: f32| pos2(row.left() + x, row.top()));
    ui.painter().rect_filled(row, 0.0, raised(ui, 0.08));
    let color = ui.visuals().strong_text_color();
    ui.painter().text(row.left_center() + vec2(STRIPE + 6.0, 0.0), Align2::LEFT_CENTER, &name, FontId::proportional(12.0), color);
    volume_slider(ui, at(VOLUME_X), (usize::MAX, &format!("{}, {name}", tr("Volume"))), &mut master.volume, MAX_MASTER);
    pan_knob(ui, at(PAN_X), (usize::MAX, &format!("{}, {name}", tr("Pan"))), &mut master.balance);
    *master != before
}

/// The controls of one track. Returns what was asked and whether the mix changed.
fn track_controls(
    ui: &mut Ui,
    grid: &Grid,
    (t, track): (usize, &Track),
    (view, current): (&ScoreView, bool),
    mix: &mut TrackMix,
) -> (Option<Ask>, bool) {
    let before = *mix;
    // "Mute, Bass": the control, then whose it is.
    let named = |control: &str| format!("{control}, {}", track.name);
    let at = |x: f32| pos2(grid.view.left() + x, grid.cell(t, 0).top());
    let mut ask = None;
    let name = name_button(ui, grid, t, track, current);
    if name.clicked() {
        ask = Some(Ask::Track(t));
    }
    let show = tr("Show in the score");
    let last = view.show_all_tracks() && view.is_last_shown(t);
    let hint = if last { tr("The last shown track cannot be hidden") } else { show.clone() };
    let eye = row_button(ui, at(EYE_X), IconKind::Eye, (&named(&show), &hint), Some(view.shows_track(t)));
    if eye.clicked() {
        ask = Some(if view.show_all_tracks() { Ask::ToggleShown(t) } else { Ask::Track(t) });
    }
    let mute = row_button(ui, at(MUTE_X), IconKind::Letter('M'), (&named(&tr("Mute")), &tr("Mute")), Some(mix.muted));
    mix.muted ^= mute.clicked();
    let solo = row_button(ui, at(SOLO_X), IconKind::Letter('S'), (&named(&tr("Solo")), &tr("Solo")), Some(mix.solo));
    mix.solo ^= solo.clicked();
    let volume = volume_slider(ui, at(VOLUME_X), (t, &named(&tr("Volume"))), &mut mix.volume, MAX_VOLUME);
    let pan = pan_knob(ui, at(PAN_X), (t, &named(&tr("Pan"))), &mut mix.pan);
    let (eq, bands) = (tr("Equalizer"), [track.fx.low_db, track.fx.mid_db, track.fx.high_db]);
    let eq_button = icon_at(ui, at(EQ_X), IconKind::Equalizer, (&named(&eq), &eq), bands != [0.0; 3]);
    let popup = egui::Popup::from_toggle_button_response(&eq_button)
        .close_behavior(egui::PopupCloseBehavior::CloseOnClickOutside)
        .accessible_name(named(&eq))
        .show(|ui| {
            ui.strong(named(&eq));
            super::inspector::equalizer(ui, track.fx)
        });
    if let Some(fx) = popup.and_then(|shown| shown.inner) {
        ask = Some(Ask::Equalize(t, fx));
    }
    if [&name, &eye, &mute, &solo, &volume, &pan, &eq_button].iter().any(|r| r.gained_focus()) {
        grid.reveal(ui, Rect::from_min_size(at(LEFT), Vec2::splat(ROW)));
    }
    (ask, *mix != before)
}

/// The header's left part: how many tracks there are, and the switch between one and several on the score.
fn header_left(ui: &mut Ui, grid: &Grid, view: &ScoreView) -> Option<Ask> {
    let at = |x: f32| pos2(grid.view.left() + x, grid.view.top() + ROW / 2.0);
    let text = tr_fmt("Tracks ({n})", &[("n", &grid.tracks.to_string())]);
    ui.painter().text(at(STRIPE + 6.0), Align2::LEFT_CENTER, text, FontId::proportional(12.0), ui.visuals().strong_text_color());
    let middle = (ROW - 1.0) / 2.0;
    for (x, align, text) in [
        (VOLUME_X + 4.0, Align2::LEFT_CENTER, "Volume"),
        (PAN_X + middle, Align2::CENTER_CENTER, "Pan"),
        (EQ_X + middle, Align2::CENTER_CENTER, "Eq"),
    ] {
        ui.painter().text(at(x), align, tr(text), FontId::proportional(11.0), dim_text(ui));
    }
    let add = tr("+ Track");
    if row_button(ui, grid.view.min + vec2(EYE_X - ROW - 1.0, 0.0), IconKind::Plus, (&add, &add), None).clicked() {
        return Some(Ask::AddTrack);
    }
    if grid.tracks < 2 {
        return None;
    }
    let label = tr("Multi-track view");
    let switch = row_button(ui, grid.view.min + vec2(EYE_X, 0.0), IconKind::AllTracks, (&label, &label), Some(view.show_all_tracks()));
    switch.clicked().then_some(Ask::ToggleAllTracks)
}

fn apply(ask: Ask, doc: &mut Document, view: &mut ScoreView) -> Outcome {
    if matches!(ask, Ask::AddTrack) {
        let added = guitarcraft_engine::run(doc, "track.add", &serde_json::json!({})).is_ok();
        return Outcome { edited: added, track: added.then(|| doc.score().tracks.len().saturating_sub(1)), ..Outcome::default() };
    }
    if let Ask::Equalize(t, fx) = ask {
        doc.editor_mut().set_track_fx(t, fx);
        return Outcome { effects: true, ..Outcome::default() };
    }
    let editor = doc.editor_mut();
    let target = match ask {
        Ask::Track(t) => {
            editor.select_track(t);
            Some(t)
        }
        Ask::Bar(t, bar) => {
            editor.select_track(t);
            editor.set_cursor(bar, 0, editor.cursor().string);
            Some(t)
        }
        Ask::Bars(t, a, b) => {
            select_bars(editor, t, a, b);
            Some(t)
        }
        Ask::ToggleShown(t) => view.toggle_track_shown(t),
        Ask::AddTrack | Ask::Equalize(..) => None,
        Ask::ToggleAllTracks => {
            view.toggle_all_tracks();
            None
        }
    };
    // Going to a track stops the playback, so ask for it only when it is another one.
    Outcome { track: target.filter(|t| *t != view.track()), ..Outcome::default() }
}

/// The panel, with the playback's bar and the loop (from 0). Returns what it did and whether the mix changed.
pub fn show(
    ui: &mut Ui,
    (doc, view): (&mut Document, &mut ScoreView),
    mix: &mut Mix,
    state: &mut State,
    (playback_bar, loop_bars): (Option<i32>, Option<(i32, i32)>),
) -> (Outcome, bool) {
    let at = doc.editor().cursor();
    let selected = doc.editor().selection().map(|s| (s.track_index, s.start().bar_index, s.end().bar_index));
    let score = doc.score();
    let bar = playback_bar.and_then(|b| usize::try_from(b).ok()).unwrap_or(at.bar_index);
    let shown = Shown { score, current: (at.track_index, bar), selected, playback_bar, loop_bars };
    let (tracks, bars) = (score.tracks.len(), score.master_bars.len());
    let (mut ask, mut mixed) = (None, false);
    ui.spacing_mut().scroll = egui::style::ScrollStyle::solid();
    egui::ScrollArea::both().auto_shrink([false, true]).show_viewport(ui, |ui, viewport| {
        let min = ui.max_rect().min;
        ui.set_min_size(vec2(LEFT + bars as f32 * ROW, (tracks + 2) as f32 * ROW));
        let grid = Grid { origin: min + vec2(LEFT, ROW), view: viewport.translate(min.to_vec2()), tracks, bars, id: ui.scope_id().with("track bar") };
        let panel = grid.view;
        let row = |top: f32| Rect::from_min_size(pos2(panel.left(), top), vec2(panel.width(), ROW));
        let (header, sections) = (row(panel.top()), row(grid.sections_top()));
        let controls = Rect::from_min_max(header.left_bottom(), pos2(panel.left() + LEFT, sections.top()));
        let beside = |row: Rect| row.with_min_x(panel.left() + LEFT);

        ask = header_left(&mut clipped(ui, header.with_max_x(controls.right())), &grid, view);
        let mut left = clipped(ui, controls);
        for (t, (track, mix)) in score.tracks.iter().zip(mix.rows(tracks)).enumerate() {
            let (asked, changed) = track_controls(&mut left, &grid, (t, track), (view, shown.current.0 == t), mix);
            ask = asked.or(ask);
            mixed |= changed;
        }
        ask = cells(&clipped(ui, grid.cells()), &grid, &shown, state, mix).or(ask);
        ask = header_bars(&clipped(ui, beside(header)), &grid, &shown).or(ask);
        ask = section_strip(&clipped(ui, beside(sections)), &grid, &shown).or(ask);
        let left = sections.with_max_x(controls.right());
        mixed |= master_controls(&mut clipped(ui, left), left, &mut mix.master);
    });
    (ask.map_or_else(Outcome::default, |ask| apply(ask, doc, view)), mixed)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_bars_with_played_notes_count_as_filled() {
        let mut d = Document::new(ScoreEditor::blank_score("t", 120, 2));
        assert!(!has_notes(&d.score().tracks[0].bars[0]));
        d.editor_mut().set_fret(3);
        assert!(has_notes(&d.score().tracks[0].bars[0]) && !has_notes(&d.score().tracks[0].bars[1]));
    }

    #[test]
    fn the_loop_range_takes_its_ends_in_either_order() {
        assert!(!in_loop_range(0, None));
        assert!(!in_loop_range(0, Some((1, 2))));
        assert!(in_loop_range(1, Some((1, 2))));
        assert!(in_loop_range(2, Some((2, 1))));
        assert!(!in_loop_range(3, Some((2, 1))));
    }

    #[test]
    fn a_black_or_dark_track_colour_gives_way_to_the_palette() {
        assert_eq!(track_color(0, 9), TRACK_PALETTE[1], "black is no colour of its own, and the palette goes round");
        assert_eq!(track_color(0x20_205F, 1), TRACK_PALETTE[1]);
        assert_eq!(track_color(0x00_0060, 0), Color32::from_rgb(0, 0, 0x60), "one bright channel is enough");
    }
}
