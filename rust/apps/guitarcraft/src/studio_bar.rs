//! The toolbar with the display in its middle, the vector icon painter, the document strip and the backing-track waveform bar.

use crate::i18n::{tr, tr_fmt, tr_message};
use crate::panels::{AMBER, DockTab, INK};
use crate::transport::Transport;
use craft_ui::buttons::Button;
use craft_ui::contract::{Props as _, Show as _};
use craft_ui::tabs::{DocumentTab, DocumentTabs, DocumentTabsEvent};
use egui::{
    Align, Align2, Color32, CornerRadius, FontId, Frame, Label, Layout, Margin, Painter, Pos2, Rect, Response, RichText, Role, Sense, Slider, Stroke,
    StrokeKind, Ui, Vec2, WidgetInfo, pos2,
};
use guitarcraft_model::Score;
use guitarcraft_model::theory::NOTE_NAMES;
use std::path::Path;

const ICON_BTN_SIDE: f32 = 24.0;
const PLAY_SIDE: f32 = 36.0;
const GAP: f32 = 4.0;
/// Room between the bar and the edges of the window.
const EDGE: f32 = 8.0;
/// Room for a percentage between its two buttons.
const PERCENT_WIDTH: f32 = 40.0;
/// Room for the two lines of the display and its margins.
const BAR_HEIGHT: f32 = 52.0;
const DISPLAY_WIDTHS: std::ops::RangeInclusive<f32> = 200.0..=430.0;
const WAVEFORM_HEIGHT: f32 = 26.0;

/// Crisp vector icons drawn directly with [`egui::Painter`].
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum IconKind {
    Palette,
    Inspector,
    Undo,
    Redo,
    Print,
    Play,
    Pause,
    Stop,
    FirstBar,
    PreviousBar,
    NextBar,
    LastBar,
    Minus,
    Plus,
    Fretboard,
    Piano,
    Drums,
    Tracks,
    Tools,
    Search,
    Paper,
    Loop,
    Metronome,
    CountIn,
    ZoomIn,
    ZoomOut,
    Eye,
    AllTracks,
    Equalizer,
    /// The letter itself.
    Letter(char),
}

/// Snapshot of the open score, cursor, zoom, and panel visibility for the studio bar.
pub struct StudioInfo<'a> {
    /// The current track's number and name.
    pub track: String,
    /// The pitch of the note under the cursor.
    pub note: Option<String>,
    /// Zero-based active bar index: the playhead's while playing, else the cursor's.
    pub bar: usize,
    pub total_bars: usize,
    /// Zero-based active beat index.
    pub beat: usize,
    /// Zero-based active voice index.
    pub voice: usize,
    pub time_sig: (i32, i32),
    pub base_bpm: i32,
    pub dark_paper: bool,
    pub zoom: f32,
    pub palette_open: bool,
    pub inspector_open: bool,
    /// The open pages of the bottom dock.
    pub docks: Vec<DockTab>,
    pub tools_open: bool,
    /// Whether there is something to undo and to redo.
    pub history: (bool, bool),
    pub problem: Option<&'a str>,
}

/// What the tabs of the open files ask for.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TabAsk {
    Show(u64),
    Close(u64),
    New,
}

/// UI actions requested by the studio toolbar or the waveform strip.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct StudioAction {
    pub tab: Option<TabAsk>,
    pub toggle_palette: bool,
    pub toggle_inspector: bool,
    pub toggle_dock: Option<DockTab>,
    pub toggle_tools: bool,
    pub open_command_palette: bool,
    pub toggle_paper: bool,
    pub zoom_delta: i8,
    pub undo: bool,
    pub redo: bool,
    pub print: bool,
    pub toggle_play: bool,
    /// Go to this bar, from 0.
    pub go_to_bar: Option<usize>,
    pub problem: Option<String>,
}

/// Formats open string MIDI pitches (stored high-to-low) into a low-to-high tuning badge, or `"Drums"`.
pub fn tuning_badge(strings: &[i32], is_percussion: bool) -> String {
    if is_percussion {
        return tr("Drums");
    }
    strings.iter().rev().map(|&midi| NOTE_NAMES[midi.rem_euclid(12) as usize]).collect::<Vec<_>>().join(" ")
}

/// Formats row 2 of the display (`"Bar X/N · Beat Y · V1 · 4/4 · 120 BPM · 00:00 / 00:00"`).
pub fn format_lcd_status(info: &StudioInfo<'_>, effective_bpm: i32, time_text: &str) -> String {
    tr_fmt(
        "Bar {bar}/{total} · Beat {beat} · V{voice} · {numerator}/{denominator} · {bpm} BPM · {time}",
        &[
            ("bar", &(info.bar + 1).to_string()),
            ("total", &info.total_bars.max(1).to_string()),
            ("beat", &(info.beat + 1).to_string()),
            ("voice", &(info.voice + 1).to_string()),
            ("numerator", &info.time_sig.0.max(1).to_string()),
            ("denominator", &info.time_sig.1.max(1).to_string()),
            ("bpm", &effective_bpm.max(1).to_string()),
            ("time", time_text),
        ],
    )
}

/// The point at the fractions (`nx`, `ny`) of `rect`.
pub fn pt(rect: Rect, nx: f32, ny: f32) -> Pos2 {
    pos2(rect.left() + nx * rect.width(), rect.top() + ny * rect.height())
}

fn paint_panel_icon(painter: &Painter, r: Rect, kind: IconKind, stroke: Stroke, color: Color32) {
    match kind {
        IconKind::Palette | IconKind::Inspector | IconKind::Tracks => {
            let window = Rect::from_min_max(pt(r, 0.02, 0.1), pt(r, 0.98, 0.9));
            painter.rect_stroke(window, CornerRadius::same(2), stroke, StrokeKind::Inside);
            let (from, to) = match kind {
                IconKind::Palette => ((0.12, 0.22), (0.34, 0.78)),
                IconKind::Inspector => ((0.66, 0.22), (0.88, 0.78)),
                _ => ((0.12, 0.58), (0.88, 0.78)),
            };
            painter.rect_filled(Rect::from_min_max(pt(r, from.0, from.1), pt(r, to.0, to.1)), CornerRadius::ZERO, color);
        }
        IconKind::Fretboard => {
            for y in [0.22, 0.5, 0.78] {
                painter.line_segment([pt(r, 0.08, y), pt(r, 0.92, y)], stroke);
            }
            for x in [0.24, 0.56, 0.84] {
                painter.line_segment([pt(r, x, 0.14), pt(r, x, 0.86)], stroke);
            }
            painter.circle_filled(pt(r, 0.4, 0.5), 2.0, color);
        }
        IconKind::Piano => {
            let box_r = Rect::from_min_max(pt(r, 0.08, 0.15), pt(r, 0.92, 0.85));
            painter.rect_stroke(box_r, CornerRadius::same(1), stroke, StrokeKind::Inside);
            for x in [0.36, 0.64] {
                painter.line_segment([pt(r, x, 0.15), pt(r, x, 0.85)], stroke);
            }
            for bx in [0.27, 0.55] {
                let black = Rect::from_min_max(pt(r, bx, 0.15), pt(r, bx + 0.17, 0.55));
                painter.rect_filled(black, CornerRadius::ZERO, color);
            }
        }
        IconKind::Drums => {
            let body = Rect::from_min_max(pt(r, 0.16, 0.42), pt(r, 0.84, 0.86));
            painter.rect_stroke(body, CornerRadius::same(2), stroke, StrokeKind::Inside);
            painter.line_segment([pt(r, 0.18, 0.16), pt(r, 0.56, 0.42)], stroke);
            painter.line_segment([pt(r, 0.82, 0.16), pt(r, 0.44, 0.42)], stroke);
        }
        _ => {}
    }
}

fn paint_dock_and_view_icon(painter: &Painter, r: Rect, kind: IconKind, stroke: Stroke, color: Color32) {
    match kind {
        IconKind::Tools => {
            painter.line_segment([pt(r, 0.34, 0.14), pt(r, 0.34, 0.50)], stroke);
            painter.line_segment([pt(r, 0.66, 0.14), pt(r, 0.66, 0.50)], stroke);
            painter.line_segment([pt(r, 0.34, 0.50), pt(r, 0.66, 0.50)], stroke);
            painter.line_segment([pt(r, 0.50, 0.50), pt(r, 0.50, 0.88)], stroke);
        }
        IconKind::Paper => {
            let page = Rect::from_min_max(pt(r, 0.2, 0.12), pt(r, 0.8, 0.88));
            painter.rect_stroke(page, CornerRadius::same(1), stroke, StrokeKind::Inside);
            painter.line_segment([pt(r, 0.32, 0.38), pt(r, 0.68, 0.38)], stroke);
            painter.line_segment([pt(r, 0.32, 0.58), pt(r, 0.68, 0.58)], stroke);
        }
        IconKind::Search => {
            let c = pt(r, 0.42, 0.42);
            painter.circle_stroke(c, r.width() * 0.26, stroke);
            painter.line_segment([pt(r, 0.61, 0.61), pt(r, 0.86, 0.86)], Stroke::new(1.8, color));
        }
        _ => {}
    }
}

fn paint_transport_and_zoom_icon(painter: &Painter, r: Rect, kind: IconKind, stroke: Stroke) {
    match kind {
        IconKind::Loop => {
            painter.line_segment([pt(r, 0.16, 0.34), pt(r, 0.84, 0.34)], stroke);
            painter.line_segment([pt(r, 0.7, 0.20), pt(r, 0.84, 0.34)], stroke);
            painter.line_segment([pt(r, 0.7, 0.48), pt(r, 0.84, 0.34)], stroke);
            painter.line_segment([pt(r, 0.16, 0.68), pt(r, 0.84, 0.68)], stroke);
            painter.line_segment([pt(r, 0.3, 0.54), pt(r, 0.16, 0.68)], stroke);
            painter.line_segment([pt(r, 0.3, 0.82), pt(r, 0.16, 0.68)], stroke);
        }
        IconKind::Metronome => {
            painter.line_segment([pt(r, 0.22, 0.86), pt(r, 0.50, 0.14)], stroke);
            painter.line_segment([pt(r, 0.50, 0.14), pt(r, 0.78, 0.86)], stroke);
            painter.line_segment([pt(r, 0.22, 0.86), pt(r, 0.78, 0.86)], stroke);
            painter.line_segment([pt(r, 0.50, 0.76), pt(r, 0.76, 0.32)], stroke);
        }
        IconKind::CountIn => {
            painter.line_segment([pt(r, 0.38, 0.12), pt(r, 0.62, 0.12)], stroke);
            painter.circle_stroke(pt(r, 0.50, 0.56), r.width() * 0.32, stroke);
            painter.line_segment([pt(r, 0.50, 0.56), pt(r, 0.66, 0.40)], stroke);
        }
        IconKind::ZoomIn | IconKind::ZoomOut => {
            let c = pt(r, 0.43, 0.43);
            painter.circle_stroke(c, r.width() * 0.27, stroke);
            painter.line_segment([pt(r, 0.63, 0.63), pt(r, 0.86, 0.86)], Stroke::new(1.8, stroke.color));
            painter.line_segment([pt(r, 0.30, 0.43), pt(r, 0.56, 0.43)], stroke);
            if kind == IconKind::ZoomIn {
                painter.line_segment([pt(r, 0.43, 0.30), pt(r, 0.43, 0.56)], stroke);
            }
        }
        _ => {}
    }
}

fn paint_edit_and_play_icon(painter: &Painter, r: Rect, kind: IconKind, stroke: Stroke) {
    let color = stroke.color;
    let triangle = |tip: f32, back: f32| {
        painter.add(egui::Shape::convex_polygon(vec![pt(r, back, 0.12), pt(r, tip, 0.5), pt(r, back, 0.88)], color, Stroke::NONE));
    };
    let block = |x0: f32, y0: f32, x1: f32, y1: f32| {
        painter.rect_filled(Rect::from_min_max(pt(r, x0, y0), pt(r, x1, y1)), CornerRadius::ZERO, color);
    };
    match kind {
        IconKind::Undo | IconKind::Redo => {
            let x = |x: f32| if kind == IconKind::Undo { x } else { 1.0 - x };
            let turn = [pt(r, x(0.1), 0.35), pt(r, x(0.75), 0.25), pt(r, x(1.0), 0.55), pt(r, x(0.7), 0.88)];
            painter.add(egui::epaint::CubicBezierShape::from_points_stroke(turn, false, Color32::TRANSPARENT, stroke));
            painter.line_segment([pt(r, x(0.1), 0.35), pt(r, x(0.36), 0.1)], stroke);
            painter.line_segment([pt(r, x(0.1), 0.35), pt(r, x(0.38), 0.58)], stroke);
        }
        IconKind::Print => {
            painter.rect_stroke(Rect::from_min_max(pt(r, 0.05, 0.36), pt(r, 0.95, 0.76)), CornerRadius::same(2), stroke, StrokeKind::Inside);
            painter.rect_stroke(Rect::from_min_max(pt(r, 0.26, 0.05), pt(r, 0.74, 0.4)), CornerRadius::ZERO, stroke, StrokeKind::Inside);
            block(0.26, 0.6, 0.74, 0.96);
        }
        IconKind::Play => triangle(0.92, 0.22),
        IconKind::Pause => {
            block(0.22, 0.14, 0.42, 0.86);
            block(0.58, 0.14, 0.78, 0.86);
        }
        IconKind::Stop => block(0.2, 0.2, 0.8, 0.8),
        IconKind::PreviousBar => triangle(0.2, 0.8),
        IconKind::NextBar => triangle(0.8, 0.2),
        IconKind::FirstBar => {
            triangle(0.28, 0.88);
            block(0.1, 0.12, 0.22, 0.88);
        }
        IconKind::LastBar => {
            triangle(0.72, 0.12);
            block(0.78, 0.12, 0.9, 0.88);
        }
        IconKind::Minus | IconKind::Plus => {
            painter.line_segment([pt(r, 0.2, 0.5), pt(r, 0.8, 0.5)], stroke);
            if kind == IconKind::Plus {
                painter.line_segment([pt(r, 0.5, 0.2), pt(r, 0.5, 0.8)], stroke);
            }
        }
        _ => {}
    }
}

/// The icons of the track bar.
fn paint_track_icon(painter: &Painter, r: Rect, kind: IconKind, stroke: Stroke, color: Color32) {
    match kind {
        IconKind::Eye => {
            for lid in [0.06, 0.94] {
                let points = [pt(r, 0.0, 0.5), pt(r, 0.3, lid), pt(r, 0.7, lid), pt(r, 1.0, 0.5)];
                painter.add(egui::epaint::CubicBezierShape::from_points_stroke(points, false, Color32::TRANSPARENT, stroke));
            }
            painter.circle_filled(pt(r, 0.5, 0.5), r.width() * 0.15, color);
        }
        IconKind::Equalizer => {
            for (x, y) in [(0.18, 0.62), (0.5, 0.3), (0.82, 0.55)] {
                painter.line_segment([pt(r, x, 0.05), pt(r, x, 0.95)], stroke);
                painter.rect_filled(Rect::from_center_size(pt(r, x, y), Vec2::new(r.width() * 0.28, r.height() * 0.16)), CornerRadius::ZERO, color);
            }
        }
        IconKind::AllTracks => {
            for y in [0.12, 0.42, 0.72] {
                painter.rect_filled(Rect::from_min_max(pt(r, 0.2, y), pt(r, 0.95, y + 0.16)), CornerRadius::ZERO, color);
            }
            painter.line_segment([pt(r, 0.06, 0.12), pt(r, 0.06, 0.88)], stroke);
        }
        IconKind::Letter(letter) => {
            painter.text(r.center(), Align2::CENTER_CENTER, letter, FontId::proportional(13.0), color);
        }
        _ => {}
    }
}

/// Paints a crisp vector icon inside `rect`.
fn paint_icon(painter: &Painter, rect: Rect, kind: IconKind, color: Color32) {
    let r = rect.shrink(4.0);
    let stroke = Stroke::new(1.4, color);
    match kind {
        IconKind::Palette | IconKind::Inspector | IconKind::Tracks | IconKind::Fretboard | IconKind::Piano | IconKind::Drums => {
            paint_panel_icon(painter, r, kind, stroke, color);
        }
        IconKind::Tools | IconKind::Paper | IconKind::Search => paint_dock_and_view_icon(painter, r, kind, stroke, color),
        IconKind::Loop | IconKind::Metronome | IconKind::CountIn | IconKind::ZoomIn | IconKind::ZoomOut => {
            paint_transport_and_zoom_icon(painter, r, kind, stroke);
        }
        IconKind::Eye | IconKind::AllTracks | IconKind::Equalizer | IconKind::Letter(_) => paint_track_icon(painter, r, kind, stroke, color),
        _ => paint_edit_and_play_icon(painter, r, kind, stroke),
    }
}

fn icon_button(ui: &mut Ui, kind: IconKind, label: &str, tooltip: &str, active: bool, is_toggle: bool) -> bool {
    icon_response(ui, kind, label, tooltip, active, is_toggle).clicked()
}

/// A square button that only acts, dim while it cannot.
fn act_button(ui: &mut Ui, kind: IconKind, label: &str, enabled: bool) -> bool {
    icon_sized(ui, kind, (label, label), None, (ICON_BTN_SIDE, enabled)).clicked()
}

/// A square button with an icon; `label` is its accessible name.
pub fn icon_response(ui: &mut Ui, kind: IconKind, label: &str, tooltip: &str, active: bool, is_toggle: bool) -> Response {
    icon_sized(ui, kind, (label, tooltip), is_toggle.then_some(active), (ICON_BTN_SIDE, true))
}

/// An icon button `side` wide, `on` for a toggle. The play button is round and always lit.
fn icon_sized(ui: &mut Ui, kind: IconKind, (label, tooltip): (&str, &str), on: Option<bool>, (side, enabled): (f32, bool)) -> Response {
    let (rect, response) = ui.allocate_exact_size(Vec2::splat(side), if enabled { Sense::click() } else { Sense::hover() });
    response.widget_info(|| match on {
        Some(on) => WidgetInfo::selected(Role::Button, enabled, on, label),
        None => WidgetInfo::labeled(Role::Button, enabled, label),
    });
    let visuals = ui.visuals();
    let round = matches!(kind, IconKind::Play | IconKind::Pause);
    let corner = if round { side / 2.0 } else { 4.0 };
    let (fill, stroke, icon_color) = if on == Some(true) || (round && enabled) {
        (AMBER, Stroke::new(1.5, visuals.text_color()), INK)
    } else if !enabled {
        (Color32::TRANSPARENT, Stroke::NONE, visuals.weak_text_color())
    } else if response.hovered() || response.has_focus() {
        (visuals.widgets.hovered.bg_fill, visuals.widgets.hovered.bg_stroke, visuals.text_color())
    } else {
        (visuals.widgets.inactive.weak_bg_fill, visuals.widgets.inactive.bg_stroke, visuals.text_color())
    };
    ui.painter().rect(rect, corner, fill, stroke, StrokeKind::Inside);
    if response.has_focus() {
        ui.painter().rect_stroke(rect, corner, visuals.selection.stroke, StrokeKind::Outside);
    }
    paint_icon(ui.painter(), if round { rect.shrink(6.0) } else { rect }, kind, icon_color);
    response.on_hover_text(tooltip)
}

/// A percentage between its two buttons; -1 or 1 for the pressed one.
fn percent(ui: &mut Ui, value: f64, (less, less_kind): (&str, IconKind), (more, more_kind): (&str, IconKind)) -> i8 {
    let down = act_button(ui, less_kind, less, true);
    ui.add_sized([PERCENT_WIDTH, ICON_BTN_SIDE], Label::new(RichText::new(format!("{value:.0}%")).monospace().small()));
    let up = act_button(ui, more_kind, more, true);
    i8::from(up) - i8::from(down)
}

/// The panels at the left, the bottom and the right, then the page: zoom, undo, redo and print.
fn show_left_controls(ui: &mut Ui, info: Option<&StudioInfo<'_>>, action: &mut StudioAction) {
    if icon_button(ui, IconKind::Palette, &tr("Toggle Palette"), &tr("Editing palette (F2)"), info.is_some_and(|i| i.palette_open), true) {
        action.toggle_palette = true;
    }
    let tracks = info.is_some_and(|i| i.docks.contains(&DockTab::Tracks));
    if icon_button(ui, IconKind::Tracks, &tr("Toggle Tracks"), &tr("Tracks (F8)"), tracks, true) {
        action.toggle_dock = Some(DockTab::Tracks);
    }
    if icon_button(ui, IconKind::Inspector, &tr("Toggle Inspector"), &tr("Inspector (F5)"), info.is_some_and(|i| i.inspector_open), true) {
        action.toggle_inspector = true;
    }
    ui.add_space(GAP);
    let zoom = f64::from(info.map_or(1.0, |i| i.zoom)) * 100.0;
    action.zoom_delta = percent(ui, zoom, (&tr("Zoom out"), IconKind::ZoomOut), (&tr("Zoom in"), IconKind::ZoomIn));
    ui.add_space(GAP);
    let (undo, redo) = info.map_or((false, false), |i| i.history);
    action.undo = act_button(ui, IconKind::Undo, &tr("Undo edit"), undo);
    action.redo = act_button(ui, IconKind::Redo, &tr("Redo edit"), redo);
    action.print = act_button(ui, IconKind::Print, &tr("Print…"), info.is_some());
}
const LEFT_WIDTH: f32 = 8.0 * ICON_BTN_SIDE + PERCENT_WIDTH + 10.0 * GAP;

/// The transport, the display, the loop and the speed.
fn show_transport(ui: &mut Ui, transport: &mut Transport, info: Option<&StudioInfo<'_>>, display: f32, action: &mut StudioAction) {
    let (bar, last) = info.map_or((0, 0), |i| (i.bar, i.total_bars.saturating_sub(1)));
    let open = info.is_some();
    let mut to_bar = |ui: &mut Ui, kind, label: &str, enabled, target| {
        if act_button(ui, kind, label, enabled) {
            action.go_to_bar = Some(target);
        }
    };
    to_bar(ui, IconKind::FirstBar, &tr("First bar"), open, 0);
    to_bar(ui, IconKind::PreviousBar, &tr("Previous bar"), bar > 0, bar.saturating_sub(1));
    let (kind, label) = if transport.playing() { (IconKind::Pause, tr("Pause")) } else { (IconKind::Play, tr("Play")) };
    let play = icon_sized(ui, kind, (&label, &label), None, (PLAY_SIDE, open)).clicked();
    if act_button(ui, IconKind::Stop, &tr("Stop"), transport.active()) {
        transport.stop();
    }
    to_bar(ui, IconKind::NextBar, &tr("Next bar"), bar < last, bar + 1);
    to_bar(ui, IconKind::LastBar, &tr("Last bar"), open, last);
    action.toggle_play = play;
    ui.allocate_ui_with_layout(Vec2::new(display, BAR_HEIGHT), Layout::top_down(Align::Min), |ui| show_display(ui, transport, info));
    if icon_button(ui, IconKind::Loop, &tr("Toggle Loop"), &tr("Loop current bar"), transport.settings.loop_bars.is_some(), true) {
        transport.toggle_loop_at(i32::try_from(bar).unwrap_or(0));
    }
    ui.add_space(GAP);
    let faster = percent(ui, transport.tempo_pct(), (&tr("Slower"), IconKind::Minus), (&tr("Faster"), IconKind::Plus));
    if faster != 0 {
        transport.change_tempo_pct(f64::from(faster) * 5.0);
    }
}
/// Everything of the transport but its display.
const TRANSPORT_WIDTH: f32 = PLAY_SIDE + 8.0 * ICON_BTN_SIDE + PERCENT_WIDTH + 12.0 * GAP;

/// The display: the track with the metronome, the count-in and the note under the cursor; then where the score is.
fn show_display(ui: &mut Ui, transport: &mut Transport, info: Option<&StudioInfo<'_>>) {
    let (fill, stroke) = (ui.visuals().extreme_bg_color, ui.visuals().widgets.noninteractive.bg_stroke);
    Frame::new().fill(fill).stroke(stroke).corner_radius(CornerRadius::same(6)).inner_margin(Margin::symmetric(8, 3)).show(ui, |ui| {
        ui.set_width(ui.available_width());
        ui.spacing_mut().item_spacing.y = 2.0;
        ui.horizontal(|ui| {
            let track = info.map_or("GuitarCraft", |i| i.track.as_str());
            let room = (ui.available_width() - 2.0 * (ICON_BTN_SIDE + GAP) - NOTE_WIDTH).max(20.0);
            let name = Label::new(RichText::new(track).strong().color(ui.visuals().strong_text_color())).truncate();
            ui.allocate_ui_with_layout(Vec2::new(room, ICON_BTN_SIDE), Layout::left_to_right(Align::Center), |ui| {
                ui.set_width(room);
                ui.add(name);
            });
            if icon_button(ui, IconKind::Metronome, &tr("Toggle Metronome"), &tr("Metronome while playing"), transport.settings.metronome, true) {
                transport.toggle_metronome();
            }
            if icon_button(ui, IconKind::CountIn, &tr("Toggle Count-in"), &tr("Count-in before playback"), transport.settings.count_in, true) {
                transport.toggle_count_in();
            }
            if let Some(note) = info.and_then(|i| i.note.as_deref()) {
                ui.label(RichText::new(note).strong().color(ui.visuals().strong_text_color())).on_hover_text(tr("Note under the cursor"));
            }
        });
        if let Some(problem) = info.and_then(|i| i.problem) {
            ui.add(Label::new(RichText::new(tr_message(problem)).small().color(ui.visuals().error_fg_color)).truncate());
        } else if let Some(info) = info {
            let status = format_lcd_status(info, transport.effective_bpm(info.base_bpm), &transport.time_text());
            ui.add(Label::new(RichText::new(status).monospace().small().color(ui.visuals().text_color())).truncate());
        } else {
            ui.add(Label::new(RichText::new(tr("Drop a score (.gp, .gp5, .gpx, .musicxml, …) on the window.")).small()).truncate());
        }
    });
}
const NOTE_WIDTH: f32 = 34.0;

/// The instruments, the tools and the look.
fn show_right_toggles(ui: &mut Ui, info: Option<&StudioInfo<'_>>, action: &mut StudioAction) {
    let docks = [
        (IconKind::Fretboard, tr("Toggle Fretboard"), tr("Fretboard (F9)"), DockTab::Fretboard),
        (IconKind::Piano, tr("Toggle Piano"), tr("Piano keyboard"), DockTab::Piano),
        (IconKind::Drums, tr("Toggle Drum pads"), tr("Drum pads"), DockTab::Drums),
    ];
    for (kind, label, tip, tab) in docks {
        if icon_button(ui, kind, &label, &tip, info.is_some_and(|i| i.docks.contains(&tab)), true) {
            action.toggle_dock = Some(tab);
        }
    }
    if icon_button(ui, IconKind::Tools, &tr("Toggle Tools"), &tr("Audio tools & metronome"), info.is_some_and(|i| i.tools_open), true) {
        action.toggle_tools = true;
    }
    if icon_button(ui, IconKind::Search, &tr("Open Command Palette"), &tr("Command palette (Ctrl+E)"), false, false) {
        action.open_command_palette = true;
    }
    if icon_button(ui, IconKind::Paper, &tr("Toggle Paper Theme"), &tr("Toggle dark/light paper"), info.is_some_and(|i| i.dark_paper), true) {
        action.toggle_paper = true;
    }
}
const RIGHT_WIDTH: f32 = 6.0 * ICON_BTN_SIDE + 5.0 * GAP;

/// The toolbar: the panels and the page at the left, the transport in the middle, the instruments at the right; the middle
/// takes a row of its own in a window too narrow for all three.
pub fn show_studio_bar(ui: &mut Ui, transport: &mut Transport, info: Option<&StudioInfo<'_>>) -> StudioAction {
    let mut action = StudioAction::default();
    transport.follow_trainer();
    let width = ui.available_width() - 2.0 * EDGE;
    let beside = width - LEFT_WIDTH - RIGHT_WIDTH - TRANSPORT_WIDTH - 6.0 * GAP;
    let one_row = beside >= *DISPLAY_WIDTHS.start();
    let room = if one_row { beside } else { width - TRANSPORT_WIDTH };
    let display = room.clamp(*DISPLAY_WIDTHS.start(), *DISPLAY_WIDTHS.end());
    let (bar, _) =
        ui.allocate_exact_size(Vec2::new(width + 2.0 * EDGE, if one_row { BAR_HEIGHT } else { BAR_HEIGHT + ICON_BTN_SIDE + GAP }), Sense::hover());
    let bar = bar.shrink2(Vec2::new(EDGE, 0.0));
    let first = bar.with_max_y(bar.top() + if one_row { BAR_HEIGHT } else { ICON_BTN_SIDE });
    let middle = TRANSPORT_WIDTH + display;
    // In the middle of the window, or of what the sides leave when that would cover them.
    let x = (bar.center().x - middle / 2.0).min(bar.right() - RIGHT_WIDTH - 3.0 * GAP - middle).max(bar.left() + LEFT_WIDTH + 3.0 * GAP);
    let x = if one_row { x } else { bar.left() + ((width - middle) / 2.0).max(0.0) };
    let mut strip = |name: &str, rect: Rect, add: &mut dyn FnMut(&mut Ui)| {
        let layout = Layout::left_to_right(Align::Center);
        let mut part = ui.new_child(egui::UiBuilder::new().id_salt(name).max_rect(rect).layout(layout));
        part.spacing_mut().item_spacing.x = GAP;
        add(&mut part);
    };
    strip("page", first.with_max_x(bar.left() + LEFT_WIDTH), &mut |ui| show_left_controls(ui, info, &mut action));
    let middle = Rect::from_min_size(pos2(x, bar.bottom() - BAR_HEIGHT), Vec2::new(middle, BAR_HEIGHT));
    strip("transport", middle, &mut |ui| show_transport(ui, transport, info, display, &mut action));
    strip("instruments", first.with_min_x(bar.right() - RIGHT_WIDTH), &mut |ui| show_right_toggles(ui, info, &mut action));
    action
}

/// The tab of an open file, `changed` since it was saved.
pub fn file_tab(id: u64, name: &str, path: Option<&Path>, changed: bool) -> DocumentTab<u64> {
    let tab = DocumentTab::new(id, name.to_owned()).modified(changed).close_label(tr_fmt("Close {name}", &[("name", name)]));
    match path {
        Some(path) => tab.tooltip(path.display().to_string()),
        None => tab,
    }
}

/// The tabs of the open files, with a button for a new one and the current track's tuning at the right; then, when one is
/// loaded, the backing track's waveform.
pub fn show_document_strip(
    ui: &mut Ui,
    (tabs, shown): (&[DocumentTab<u64>], u64),
    tuning: &str,
    score: &Score,
    transport: &mut Transport,
) -> StudioAction {
    let mut action = StudioAction::default();
    // The strip's own `trailing` area would do, but its measuring pass drops the keyboard focus when the tuning changes.
    // A row lower than a tab would get a scroll bar.
    let row = Vec2::new(ui.available_width(), craft_ui::runtime::env::Env::of(ui).tokens.size.bar.tab.max(ICON_BTN_SIDE));
    ui.allocate_ui_with_layout(row, Layout::right_to_left(Align::Center), |ui| {
        ui.add_space(EDGE);
        ui.label(RichText::new(tuning).monospace().small().color(ui.visuals().text_color())).on_hover_text(tr("Tuning"));
        if act_button(ui, IconKind::Plus, &tr("New score"), true) {
            action.tab = Some(TabAsk::New);
        }
        let room = Vec2::new(ui.available_width(), ui.available_height());
        ui.allocate_ui_with_layout(room, Layout::left_to_right(Align::Center), |ui| {
            let strip = DocumentTabs::new(tr("Open files"), tabs).selected(shown).automation_key("files");
            for event in strip.show(ui).events {
                match event {
                    DocumentTabsEvent::Selected(id) | DocumentTabsEvent::Activated(id) | DocumentTabsEvent::Picked(id) => {
                        action.tab = Some(TabAsk::Show(id));
                    }
                    DocumentTabsEvent::CloseRequested(id) => action.tab = Some(TabAsk::Close(id)),
                    DocumentTabsEvent::EmptyDoubleClick => action.tab = Some(TabAsk::New),
                    _ => {}
                }
            }
        });
    });
    if transport.backing_state().is_some() {
        show_waveform_bar(ui, score, transport, &mut action);
    }
    action
}

fn paint_waveform(ui: &mut Ui, name: &str, peaks: &[f32], fraction: Option<f32>) -> Option<f32> {
    let width = ui.available_width().max(120.0);
    let (rect, mut response) = ui.allocate_exact_size(Vec2::new(width, WAVEFORM_HEIGHT), Sense::click_and_drag());
    let label = match fraction {
        Some(f) => tr_fmt("Backing track waveform for {name}, at {percent}%", &[("name", name), ("percent", &format!("{:.0}", f * 100.0))]),
        None => tr_fmt("Backing track waveform for {name}", &[("name", name)]),
    };
    // A slider: Left and Right seek in steps of a twentieth, as a click does anywhere.
    let at = fraction.unwrap_or(0.0);
    response.widget_info(|| WidgetInfo::slider(true, f64::from(at * 100.0), label.clone()));
    let mut step = None;
    if response.has_focus() {
        let arrows = egui::EventFilter { horizontal_arrows: true, ..egui::EventFilter::default() };
        ui.memory_mut(|m| m.set_focus_lock_filter(response.id, arrows));
        step = ui.input(|i| {
            let by = if i.key_pressed(egui::Key::ArrowRight) { 0.05 } else { -0.05 };
            (i.key_pressed(egui::Key::ArrowRight) || i.key_pressed(egui::Key::ArrowLeft)).then(|| (at + by).clamp(0.0, 1.0))
        });
        response = response.highlight();
    }
    let visuals = ui.visuals();
    let painter = ui.painter_at(rect);
    painter.rect(rect, CornerRadius::same(4), visuals.extreme_bg_color, visuals.widgets.noninteractive.bg_stroke, StrokeKind::Inside);
    let play_x = fraction.map(|f| rect.left() + f.clamp(0.0, 1.0) * rect.width());
    if peaks.is_empty() {
        let mid_y = rect.center().y;
        painter.line_segment([pos2(rect.left() + 2.0, mid_y), pos2(rect.right() - 2.0, mid_y)], Stroke::new(3.0, visuals.weak_text_color()));
        if let Some(px) = play_x {
            painter.line_segment([pos2(rect.left() + 2.0, mid_y), pos2(px, mid_y)], Stroke::new(3.0, AMBER));
        }
    } else {
        let count = peaks.len();
        let step = rect.width() / count as f32;
        let bar_w = (step * 0.68).clamp(1.2, 4.0);
        let max_half_h = (rect.height() * 0.42).max(2.0);
        for (i, &peak) in peaks.iter().enumerate() {
            let half_h = (1.5 + peak.clamp(0.0, 1.0) * (max_half_h - 1.5)).min(max_half_h);
            let x = rect.left() + (i as f32 + 0.5) * step;
            let played = play_x.is_some_and(|px| x <= px);
            let color = if played { AMBER } else { visuals.weak_text_color() };
            painter.line_segment([pos2(x, rect.center().y - half_h), pos2(x, rect.center().y + half_h)], Stroke::new(bar_w, color));
        }
    }
    if let Some(px) = play_x {
        painter.line_segment([pos2(px, rect.top() + 1.0), pos2(px, rect.bottom() - 1.0)], Stroke::new(2.0, AMBER));
    }
    if response.has_focus() {
        ui.painter().rect_stroke(rect, CornerRadius::same(4), ui.visuals().selection.stroke, StrokeKind::Outside);
    }
    if (response.clicked() || response.dragged())
        && let Some(pos) = response.interact_pointer_pos()
    {
        return Some(((pos.x - rect.left()) / rect.width().max(1.0)).clamp(0.0, 1.0));
    }
    step
}

fn show_waveform_bar(ui: &mut Ui, score: &Score, transport: &mut Transport, action: &mut StudioAction) {
    let fraction = transport.backing_fraction();
    let Some((name, mut volume, offset_ms)) = transport.backing_state().map(|b| (b.name.clone(), b.volume, b.offset_ms)) else {
        return;
    };
    ui.horizontal(|ui| {
        let fallback_name = tr("Backing Track");
        let display_name = if name.trim().is_empty() { fallback_name.as_str() } else { name.trim() };
        ui.add_sized([130.0, 20.0], Label::new(RichText::new(display_name).small()).truncate());
        let seek_frac = {
            let Some(b) = transport.backing_state() else { return };
            let wave_w = (ui.available_width() - 340.0).max(120.0);
            ui.allocate_ui(Vec2::new(wave_w, WAVEFORM_HEIGHT), |ui| paint_waveform(ui, display_name, &b.peaks, fraction)).inner
        };
        if let Some(frac) = seek_frac
            && let Err(err) = transport.seek_backing_fraction(score, frac)
        {
            action.problem = Some(err);
        }
        let prev_vol = volume;
        let slider = ui.add_sized([76.0, 18.0], Slider::new(&mut volume, 0.0..=1.0).show_value(false));
        ui.ctx().accesskit_node_builder(slider.id, |node| node.set_label(tr("Backing volume")));
        ui.label(RichText::new(format!("{:.0}%", volume * 100.0)).monospace().small());
        if (volume - prev_vol).abs() > f64::EPSILON
            && let Some(b) = &mut transport.settings.backing
        {
            b.volume = volume;
            transport.apply_live();
        }
        for (label, delta) in [("-50ms", -50.0), ("-10ms", -10.0)] {
            if Button::new(label).description(tr("Backing offset (ms)")).show(ui).clicked() {
                transport.nudge_backing_offset_ms(delta);
            }
        }
        if Button::new("0ms").description(tr("Backing offset (ms)")).show(ui).clicked() {
            transport.reset_backing_offset();
        }
        for (label, delta) in [("+10ms", 10.0), ("+50ms", 50.0)] {
            if Button::new(label).description(tr("Backing offset (ms)")).show(ui).clicked() {
                transport.nudge_backing_offset_ms(delta);
            }
        }
        let offset_label = if offset_ms.round() as i64 == 0 { "0ms".to_owned() } else { format!("{:+.0}ms", offset_ms) };
        ui.label(RichText::new(offset_label).monospace().small());
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tuning_badge_formats_standard_six_string_and_percussion() {
        crate::i18n::set_thread_language(Some(crate::i18n::LanguageChoice::En));
        assert_eq!(tuning_badge(&[64, 59, 55, 50, 45, 40], false), "E A D G B E");
        assert_eq!(tuning_badge(&[64, 59, 55, 50, 45, 38], false), "D A D G B E");
        assert_eq!(tuning_badge(&[], true), "Drums");
        assert_eq!(tuning_badge(&[64, 59, 55, 50, 45, 40], true), "Drums");
    }

    #[test]
    fn the_status_line_has_the_cursor_the_tempo_and_the_time() {
        crate::i18n::set_thread_language(Some(crate::i18n::LanguageChoice::En));
        let info = StudioInfo {
            track: "1. Lead".to_owned(),
            note: None,
            bar: 2,
            total_bars: 16,
            beat: 1,
            voice: 0,
            time_sig: (4, 4),
            base_bpm: 120,
            dark_paper: false,
            zoom: 1.0,
            palette_open: false,
            inspector_open: false,
            docks: Vec::new(),
            tools_open: false,
            history: (false, false),
            problem: None,
        };
        assert_eq!(format_lcd_status(&info, 90, "00:04 / 00:32"), "Bar 3/16 · Beat 2 · V1 · 4/4 · 90 BPM · 00:04 / 00:32");
    }
}
