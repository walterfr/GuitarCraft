//! The score's pages for one track or all of them, drawn from the same display list the SVG and PDF exports write, with the editor
//! cursor, the selection and the playback position on top, mouse placement of the cursor and screen reader names.

use egui::epaint::{CircleShape, CubicBezierShape, PathShape, QuadraticBezierShape, RectShape};
use egui::{Align, Align2, Color32, CursorIcon, FontId, Key, Modifiers, Pos2, Rect, Role, Sense, Shape, Stroke, StrokeKind, Ui, Vec2, WidgetInfo};
use guitarcraft_edit::{BeatSelection, ScoreCursor, ScoreEditor};
use guitarcraft_model::theory::{ChordDiagramShape, find_chord_diagram};
use guitarcraft_model::{Beat, MasterBar, Note, Score};
use guitarcraft_notation::legend_summary;
use guitarcraft_render::{Anchor, BarBox, Op, ScreenPage, ScreenView, TrackStrip, note_head, render_screen};

/// Gap between pages, in points.
const PAGE_GAP: f32 = 24.0;
/// Corners of a drawn ellipse.
const OVAL_STEPS: usize = 24;
/// How far below the baseline egui puts the bottom of a text row, per point of font size.
const BASELINE_DROP: f32 = 0.22;
/// Maximum unique chord diagrams shown in the header strip.
const MAX_CHORD_CARDS: usize = 12;
/// Fret rows drawn in each mini chord diagram.
const CHORD_ROWS: i32 = 5;
/// Size of one mini chord card in the header strip.
const CHORD_CARD_SIZE: Vec2 = Vec2::new(62.0, 74.0);
/// Width of the draggable right-barline hit target in Design mode.
const DESIGN_HANDLE_WIDTH: f32 = 8.0;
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

fn clamped_bar_width_scale(scale: f32) -> f32 {
    if scale.is_finite() { scale.clamp(MasterBar::MIN_WIDTH_SCALE, MasterBar::MAX_WIDTH_SCALE) } else { 1.0 }
}

/// Collects up to 12 unique resolved chord diagrams for `track_index` in order of first appearance.
fn collect_score_chords(score: &Score, track_index: usize) -> Vec<&'static ChordDiagramShape> {
    let Some(track) = score.tracks.get(track_index) else { return Vec::new() };
    let mut out: Vec<&'static ChordDiagramShape> = Vec::new();
    for bar in &track.bars {
        for voice in &bar.voices {
            for beat in &voice.beats {
                let Some(raw) = beat.chord_name.as_deref() else { continue };
                let name = raw.trim();
                if name.is_empty() {
                    continue;
                }
                if let Some(shape) = find_chord_diagram(name)
                    && !out.iter().any(|c| c.name == shape.name)
                {
                    out.push(shape);
                    if out.len() >= MAX_CHORD_CARDS {
                        return out;
                    }
                }
            }
        }
    }
    out
}

/// What a screen reader says for a note.
fn note_label(bar: usize, beat: usize, note: &Note) -> String {
    let text = crate::i18n::tr_fmt("{prefix}, {notes}", &[("prefix", &position_label(bar, beat)), ("notes", &note_text(note))]);
    if note.is_tied { crate::i18n::tr_fmt("{text}, tied", &[("text", &text)]) } else { text }
}

fn position_label(bar: usize, beat: usize) -> String {
    crate::i18n::tr_fmt("Bar {bar}, beat {beat}", &[("bar", &(bar + 1).to_string()), ("beat", &(beat + 1).to_string())])
}

fn note_text(n: &Note) -> String {
    let string = n.string.to_string();
    if n.is_dead {
        crate::i18n::tr_fmt("dead note on string {string}", &[("string", &string)])
    } else {
        crate::i18n::tr_fmt("fret {fret} on string {string}", &[("fret", &n.fret.to_string()), ("string", &string)])
    }
}

/// What a screen reader says for a beat: its notes, or that it is a rest or empty.
fn beat_label(bar: usize, beat: usize, b: &Beat) -> String {
    let prefix = position_label(bar, beat);
    if b.is_rest {
        return crate::i18n::tr_fmt("{prefix}, rest", &[("prefix", &prefix)]);
    }
    if b.is_empty || b.notes.is_empty() {
        return crate::i18n::tr_fmt("{prefix}, empty", &[("prefix", &prefix)]);
    }
    let notes: Vec<String> = b.notes.iter().map(note_text).collect();
    crate::i18n::tr_fmt("{prefix}, {notes}", &[("prefix", &prefix), ("notes", &notes.join(", "))])
}

#[derive(Clone, Copy)]
struct BarDrag {
    bar_index: usize,
    origin_scale: f32,
    preview_scale: f32,
    delta_x: f32,
}

struct DragState {
    active: Option<BarDrag>,
    committed: Option<(usize, f32)>,
}

#[derive(Clone, Copy)]
struct PageMarks {
    cursor: Option<ScoreCursor>,
    selection: Option<BeatSelection>,
    playback: Option<(i32, i32)>,
    follow: bool,
    moved: bool,
}

/// A click on the score, to apply to the editor once the frame is drawn.
struct Click {
    track_index: usize,
    hit: Hit,
    extend: bool,
}

pub struct ScoreView {
    pages: Vec<ScreenPage>,
    chords: Vec<&'static ChordDiagramShape>,
    track: usize,
    standard: bool,
    zoom: f32,
    /// Whether the pages are painted on ink instead of white.
    dark: bool,
    show_chord_diagrams: bool,
    show_all_tracks: bool,
    focus_active_track: bool,
    horizontal_mode: bool,
    design_mode: bool,
    drag_bar: Option<BarDrag>,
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
            chords: Vec::new(),
            track,
            standard: true,
            zoom: 1.0,
            dark: false,
            show_chord_diagrams: true,
            show_all_tracks: false,
            focus_active_track: false,
            horizontal_mode: false,
            design_mode: false,
            drag_bar: None,
            snapshot: score.clone(),
            seen_cursor: None,
            seen_playback: None,
        };
        view.rebuild();
        view
    }

    fn rebuild(&mut self) {
        let view = ScreenView { track: self.track, all_tracks: self.show_all_tracks, standard: self.standard, horizontal: self.horizontal_mode };
        self.pages = render_screen(&self.snapshot, view);
        self.chords = collect_score_chords(&self.snapshot, self.track);
    }

    /// What a screen reader says the pages show.
    fn shown(&self) -> String {
        if self.many_tracks() {
            return crate::i18n::tr("Multi-track view");
        }
        self.snapshot.tracks.get(self.track).map_or_else(String::new, |t| t.name.clone())
    }

    /// Whether the pages show every track.
    fn many_tracks(&self) -> bool {
        self.show_all_tracks && self.snapshot.tracks.len() > 1
    }

    pub fn set_track(&mut self, track: usize) {
        if self.track != track {
            self.track = track;
            self.drag_bar = None;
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

    pub fn show_chord_diagrams(&self) -> bool {
        self.show_chord_diagrams
    }

    pub fn toggle_chord_diagrams(&mut self) {
        self.show_chord_diagrams = !self.show_chord_diagrams;
    }

    pub fn show_all_tracks(&self) -> bool {
        self.show_all_tracks
    }

    pub fn toggle_all_tracks(&mut self) {
        self.show_all_tracks = !self.show_all_tracks;
        self.rebuild();
    }

    pub fn focus_active_track(&self) -> bool {
        self.focus_active_track
    }

    pub fn toggle_focus_active_track(&mut self) {
        self.focus_active_track = !self.focus_active_track;
    }

    pub fn horizontal_mode(&self) -> bool {
        self.horizontal_mode
    }

    pub fn toggle_horizontal_mode(&mut self) {
        self.horizontal_mode = !self.horizontal_mode;
        self.rebuild();
    }

    pub fn design_mode(&self) -> bool {
        self.design_mode
    }

    pub fn toggle_design_mode(&mut self) {
        self.design_mode = !self.design_mode;
        self.drag_bar = None;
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

    fn paint_chord_strip(&self, ui: &mut Ui) {
        if !self.show_chord_diagrams || self.chords.is_empty() {
            return;
        }
        egui::ScrollArea::horizontal().id_salt("score-chord-strip").auto_shrink([false, true]).show(ui, |ui| {
            ui.horizontal(|ui| {
                ui.add_space(8.0);
                for chord in &self.chords {
                    paint_mini_chord_diagram(ui, chord, self.dark);
                }
                ui.add_space(8.0);
            });
        });
        ui.add_space(4.0);
    }

    /// The drum staff's noteheads and what they stand for.
    fn paint_drum_legend(&self, ui: &mut Ui) {
        if !self.standard || !self.snapshot.tracks.get(self.track).is_some_and(|t| t.is_percussion) {
            return;
        }
        ui.horizontal_wrapped(|ui| {
            ui.add_space(8.0);
            ui.weak(crate::i18n::tr("Drums:"));
            let ink = ui.visuals().text_color();
            let [r, g, b, _] = ink.to_array();
            for piece in legend_summary() {
                let (rect, _) = ui.allocate_exact_size(Vec2::splat(14.0), Sense::hover());
                let c = rect.center();
                for op in note_head(piece.note_head, (0.0, 0.0), false, u32::from_be_bytes([0, r, g, b])) {
                    ui.painter().add(shape(&op, c, 1.2));
                }
                ui.label(crate::i18n::tr(&piece.short_label));
            }
        });
        ui.add_space(4.0);
    }

    /// Draws the score with the cursor and selection of `editor` and the playback position `(bar, beat)`, moves the
    /// editor's cursor on a click (Shift extends the selection), and returns `Some(track)` when clicking another track.
    pub fn show(&mut self, ui: &mut Ui, editor: &mut ScoreEditor, playback: Option<(i32, i32)>) -> Option<usize> {
        if self.snapshot != *editor.score() {
            self.snapshot = editor.score().clone();
            self.rebuild();
        }
        self.zoom_input(ui);
        self.paint_chord_strip(ui);
        self.paint_drum_legend(ui);
        let cursor = Some(editor.cursor()).filter(|c| c.track_index == self.track && c.voice_index == 0);
        let selection = editor.selection().filter(|s| s.track_index == self.track && s.voice_index == 0);
        let follow = playback.is_some() && playback != self.seen_playback;
        let moved = cursor != self.seen_cursor;
        let mut drag = DragState { active: self.drag_bar.take(), committed: None };
        let mut click = None;
        egui::ScrollArea::both().auto_shrink(false).show(ui, |ui| {
            let marks = PageMarks { cursor, selection, playback, follow, moved };
            let mut paint_all = |ui: &mut Ui| {
                // The systems of a multi-track score join into one sheet.
                let gap = if self.many_tracks() { 0.0 } else { PAGE_GAP };
                ui.spacing_mut().item_spacing.y = 0.0;
                for (index, page) in self.pages.iter().enumerate() {
                    click = self.page(ui, page, index, marks, &mut drag).or(click.take());
                    ui.add_space(gap);
                }
            };
            if self.horizontal_mode {
                ui.vertical(|ui| paint_all(ui));
            } else {
                ui.vertical_centered(|ui| paint_all(ui));
            }
        });
        self.drag_bar = drag.active;
        self.seen_playback = playback;
        self.seen_cursor = cursor;
        if let Some((bar_index, scale)) = drag.committed {
            editor.set_bar_width_scale(scale, Some(bar_index..=bar_index));
        }
        self.apply_click(editor, click)
    }

    fn apply_click(&mut self, editor: &mut ScoreEditor, click: Option<Click>) -> Option<usize> {
        let Click { track_index, hit, extend } = click?;
        if track_index != self.track {
            editor.select_track(track_index);
            if editor.cursor().voice_index != 0 {
                editor.select_voice(0);
            }
            editor.set_cursor(hit.bar, hit.beat, hit.string);
            self.set_track(track_index);
            return Some(track_index);
        }
        if extend {
            editor.extend_selection_to(hit.bar, hit.beat);
        } else {
            if editor.cursor().voice_index != 0 {
                editor.select_voice(0);
            }
            editor.set_cursor(hit.bar, hit.beat, hit.string);
        }
        None
    }

    fn page(&self, ui: &mut Ui, page: &ScreenPage, index: usize, marks: PageMarks, drag: &mut DragState) -> Option<Click> {
        let z = self.zoom;
        let (rect, response) = ui.allocate_exact_size(Vec2::new(page.width, page.height) * z, Sense::CLICK);
        response.widget_info(|| {
            let (n, count) = ((index + 1).to_string(), self.pages.len().to_string());
            WidgetInfo::labeled(
                Role::Image,
                true,
                crate::i18n::tr_fmt("Page {n} of {count}, {track}", &[("n", &n), ("count", &count), ("track", &self.shown())]),
            )
        });
        let mut click = None;
        if let Some(pos) = response.interact_pointer_pos().filter(|_| response.clicked()) {
            let p = (pos - rect.min) / z;
            let extend = ui.input(|i| i.modifiers.shift);
            click = page.strips.iter().find_map(|s| hit(&s.bars, p.x, p.y).map(|hit| Click { track_index: s.track_index, hit, extend }));
        }
        let active = page.strips.iter().find(|s| s.track_index == self.track);
        if ui.is_rect_visible(rect) {
            let painter = ui.painter_at(rect);
            self.paint_page(&painter, rect, page);
            if let Some(strip) = active {
                self.overlays(ui, &painter, rect, (page, strip), marks);
                if self.design_mode {
                    self.design_handles(ui, &painter, rect, strip, drag);
                }
                self.accessibility(ui, rect, strip, marks.cursor, marks.moved);
            }
        }
        if let Some(strip) = active {
            self.scroll_to_target(ui, rect, strip, marks, click.is_some());
        }
        click
    }

    fn paint_page(&self, painter: &egui::Painter, rect: Rect, page: &ScreenPage) {
        let z = self.zoom;
        painter.rect_filled(rect, 0.0, color(if self.dark { INK } else { LIGHT_PAGE }));
        let paint = |op: &Op| if self.dark { dark_op(op) } else { op.clone() };
        // A horizontal page is as wide as the score: skip what is off screen.
        let clip = painter.clip_rect();
        let seen = (clip.left() - rect.left()) / z..=(clip.right() - rect.left()) / z;
        for op in page.ops.iter().filter(|op| overlaps(op, &seen)) {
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
        if self.focus_active_track {
            let veil = if self.dark { color(INK).gamma_multiply(0.35) } else { Color32::WHITE.gamma_multiply(0.55) };
            for strip in page.strips.iter().filter(|s| s.track_index != self.track) {
                let band = Rect::from_x_y_ranges(rect.x_range(), rect.top() + strip.top * z..=rect.top() + strip.bottom * z);
                painter.rect_filled(band, 0.0, veil);
            }
        }
    }

    fn scroll_to_target(&self, ui: &Ui, rect: Rect, strip: &TrackStrip, marks: PageMarks, clicked: bool) {
        let z = self.zoom;
        let beat_rect =
            |bar: &BarBox, beat: usize| bar.beats.iter().find(|b| b.beat_index == beat).map(|b| beat_rect(bar, b.x, b.width, rect.min, z));
        let target = marks
            .playback
            .filter(|_| marks.follow)
            .and_then(|(b, n)| bar_of(strip, b).zip(usize::try_from(n).ok()))
            .and_then(|(bar, n)| beat_rect(bar, n));
        let target = target.or_else(|| {
            marks
                .cursor
                .filter(|_| marks.moved && !clicked)
                .and_then(|c| bar_of(strip, i32::try_from(c.bar_index).ok()?).zip(Some(c.beat_index)))
                .and_then(|(bar, n)| beat_rect(bar, n))
        });
        if let Some(r) = target {
            ui.scroll_to_rect(r.expand(40.0), Some(Align::Center));
        }
    }

    fn overlays(&self, ui: &Ui, painter: &egui::Painter, rect: Rect, (page, strip): (&ScreenPage, &TrackStrip), marks: PageMarks) {
        let z = self.zoom;
        let playback_color = ui.visuals().selection.stroke.color;
        for bar in &strip.bars {
            for beat in &bar.beats {
                let r = beat_rect(bar, beat.x, beat.width, rect.min, z);
                if marks.selection.is_some_and(|s| s.contains(bar.bar_index, beat.beat_index)) {
                    painter.rect_filled(r, 2.0, AMBER.gamma_multiply(0.3));
                }
                if marks.playback.is_some_and(|(b, n)| usize::try_from(b) == Ok(bar.bar_index) && usize::try_from(n) == Ok(beat.beat_index)) {
                    painter.rect_filled(r, 0.0, playback_color.gamma_multiply(0.18));
                    let x = rect.min.x + beat.center_x * z;
                    // The line runs through every track of the system.
                    let end = |s: Option<&TrackStrip>, y: fn(&BarBox) -> f32| s.and_then(|s| s.bars.first()).map_or(0.0, y);
                    let several = page.strips.len() > 1;
                    let top = if several { rect.min.y + end(page.strips.first(), |b| b.top) * z } else { r.top() };
                    let bottom = if several { rect.min.y + end(page.strips.last(), |b| b.bottom) * z } else { r.bottom() };
                    painter.line_segment([Pos2::new(x, top), Pos2::new(x, bottom)], Stroke::new(2.0, playback_color));
                }
                if marks.cursor.is_some_and(|c| c.bar_index == bar.bar_index && c.beat_index == beat.beat_index) {
                    painter.rect_stroke(r, 2.0, Stroke::new(1.5, AMBER), StrokeKind::Inside);
                    let y = rect.min.y + bar.string_y(marks.cursor.map_or(1, |c| c.string)) * z;
                    painter.circle_stroke(Pos2::new(rect.min.x + beat.center_x * z, y), 6.0 * z, Stroke::new(2.0, AMBER));
                }
            }
        }
    }

    fn design_handles(&self, ui: &mut Ui, painter: &egui::Painter, rect: Rect, strip: &TrackStrip, drag: &mut DragState) {
        let z = self.zoom;
        for bar in &strip.bars {
            let edge_x = rect.min.x + (bar.x + bar.width) * z;
            let y_top = rect.min.y + bar.top * z;
            let y_bot = rect.min.y + bar.bottom * z;
            let handle_rect =
                Rect::from_min_max(Pos2::new(edge_x - DESIGN_HANDLE_WIDTH * 0.5, y_top), Pos2::new(edge_x + DESIGN_HANDLE_WIDTH * 0.5, y_bot));
            let id = ui.scope_id().with(("design-bar", bar.bar_index));
            let response = ui.interact(handle_rect, id, Sense::drag()).on_hover_cursor(CursorIcon::ResizeHorizontal);
            response.widget_info(|| {
                WidgetInfo::labeled(Role::Slider, true, crate::i18n::tr_fmt("Resize bar {n}", &[("n", &(bar.bar_index + 1).to_string())]))
            });
            let line_color = if response.hovered() || response.dragged() { AMBER } else { AMBER.gamma_multiply(0.45) };
            painter.line_segment([Pos2::new(edge_x, y_top), Pos2::new(edge_x, y_bot)], Stroke::new(1.5, line_color));

            let origin_scale = self.snapshot.master_bars.get(bar.bar_index).map_or(1.0, |m| clamped_bar_width_scale(m.width_scale));
            let base_bar_width = (bar.width / origin_scale).max(24.0);
            if response.drag_started() {
                drag.active = Some(BarDrag { bar_index: bar.bar_index, origin_scale, preview_scale: origin_scale, delta_x: 0.0 });
            }
            if response.dragged()
                && let Some(active) = drag.active.as_mut().filter(|d| d.bar_index == bar.bar_index)
            {
                active.delta_x += response.drag_delta().x;
                active.preview_scale = clamped_bar_width_scale(active.origin_scale + active.delta_x / (base_bar_width * z));
            }
            if let Some(active) = drag.active.as_ref().filter(|d| d.bar_index == bar.bar_index) {
                let preview_x = rect.min.x + (bar.x + base_bar_width * active.preview_scale) * z;
                paint_bar_drag_preview(painter, rect, preview_x, (y_top, y_bot), active.preview_scale);
            }
            if response.drag_stopped()
                && let Some(finished) = drag.active.take_if(|d| d.bar_index == bar.bar_index)
            {
                drag.committed = Some((finished.bar_index, finished.preview_scale));
            }
        }
    }

    /// One screen reader node per bar, beat and note on screen. Only the beat under the cursor can take the keyboard
    /// focus, so Tab stops once on the score and the focus follows the cursor.
    fn accessibility(&self, ui: &mut Ui, rect: Rect, strip: &TrackStrip, cursor: Option<ScoreCursor>, moved: bool) {
        let Some(track) = self.snapshot.tracks.get(self.track) else { return };
        let z = self.zoom;
        let cursor_id = ui.scope_id().with("score cursor");
        let nobody_has_focus = ui.memory(|m| m.focused().is_none_or(|f| f == cursor_id));
        for bar in &strip.bars {
            let bar_rect = Rect::from_min_max(rect.min + Vec2::new(bar.x, bar.top) * z, rect.min + Vec2::new(bar.x + bar.width, bar.bottom) * z);
            if !ui.is_rect_visible(bar_rect) {
                continue;
            }
            let id = ui.scope_id().with(("bar", bar.bar_index));
            ui.interact(bar_rect, id, Sense::hover())
                .widget_info(|| WidgetInfo::labeled(Role::Group, true, crate::i18n::tr_fmt("Bar {n}", &[("n", &(bar.bar_index + 1).to_string())])));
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
                response.widget_info(|| WidgetInfo::selected(Role::ListItem, true, here, beat_label(bar.bar_index, bb.beat_index, beat)));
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

fn paint_mini_chord_diagram(ui: &mut Ui, chord: &ChordDiagramShape, dark: bool) {
    let (rect, response) = ui.allocate_exact_size(CHORD_CARD_SIZE, Sense::hover());
    response.widget_info(|| WidgetInfo::labeled(Role::Image, true, crate::i18n::tr_fmt("Chord {name}", &[("name", chord.name)])));
    if !ui.is_rect_visible(rect) {
        return;
    }
    let painter = ui.painter_at(rect);
    let bg = color(if dark { INK } else { LIGHT_PAGE });
    let fg = color(if dark { PAPER } else { INK });
    let border = if dark { AMBER.gamma_multiply(0.45) } else { color(INK).gamma_multiply(0.25) };
    let title_color = if dark { AMBER } else { color(INK) };
    painter.rect_filled(rect, 4.0, bg);
    painter.rect_stroke(rect, 4.0, Stroke::new(1.0, border), StrokeKind::Inside);
    painter.text(Pos2::new(rect.center().x, rect.top() + 3.0), Align2::CENTER_TOP, chord.name, FontId::proportional(11.0), title_color);

    let grid = Rect::from_min_max(Pos2::new(rect.left() + 14.0, rect.top() + 26.0), Pos2::new(rect.right() - 10.0, rect.bottom() - 6.0));
    let strings = chord.frets.len().max(2);
    let x = |s: usize| grid.left() + s as f32 / (strings - 1) as f32 * grid.width();
    let y = |row: i32| grid.top() + row as f32 / CHORD_ROWS as f32 * grid.height();
    let line = Stroke::new(1.0, fg);
    for s in 0..strings {
        painter.line_segment([Pos2::new(x(s), grid.top()), Pos2::new(x(s), grid.bottom())], line);
    }
    for row in 0..=CHORD_ROWS {
        let width = if row == 0 && chord.base_fret <= 1 { 2.5 } else { 1.0 };
        painter.line_segment([Pos2::new(grid.left(), y(row)), Pos2::new(grid.right(), y(row))], Stroke::new(width, fg));
    }
    if chord.base_fret > 1 {
        painter.text(Pos2::new(grid.left() - 3.0, y(0) + 4.0), Align2::RIGHT_CENTER, format!("{}", chord.base_fret), FontId::monospace(8.5), fg);
    }
    for (s, &fret) in chord.frets.iter().enumerate() {
        match fret {
            -1 => {
                painter.text(Pos2::new(x(s), grid.top() - 5.0), Align2::CENTER_CENTER, "x", FontId::monospace(8.5), fg);
            }
            0 => {
                painter.circle_stroke(Pos2::new(x(s), grid.top() - 5.0), 2.2, line);
            }
            f => {
                let row = (f - chord.base_fret).clamp(0, CHORD_ROWS - 1);
                painter.circle_filled(Pos2::new(x(s), (y(row) + y(row + 1)) * 0.5), 2.8, title_color);
            }
        }
    }
}

/// Whether the operation may paint between these x positions of its page.
fn overlaps(op: &Op, seen: &std::ops::RangeInclusive<f32>) -> bool {
    let (from, to) = match op {
        Op::Rect { x, width, .. } => (*x, x + width),
        Op::Line { x1, x2, .. } => (x1.min(*x2), x1.max(*x2)),
        Op::Circle { cx, radius, .. } => (cx - radius, cx + radius),
        Op::Oval { cx, rx, ry, .. } => (cx - rx.max(*ry), cx + rx.max(*ry)),
        Op::Quad { x0, cx, x1, .. } => (x0.min(*cx).min(*x1), x0.max(*cx).max(*x1)),
        Op::Cubic { x0, c1x, c2x, x1, .. } => (x0.min(*c1x).min(*c2x).min(*x1), x0.max(*c1x).max(*c2x).max(*x1)),
        Op::Text { x, text, font_size, .. } => {
            let reach = font_size * text.len() as f32;
            (x - reach, x + reach)
        }
    };
    to >= *seen.start() - 4.0 && from <= *seen.end() + 4.0
}

#[allow(clippy::cast_possible_truncation)]
fn paint_bar_drag_preview(painter: &egui::Painter, page_rect: Rect, preview_x: f32, (y_top, y_bot): (f32, f32), preview_scale: f32) {
    let mut y = y_top;
    while y < y_bot {
        let y_end = (y + 4.0).min(y_bot);
        painter.line_segment([Pos2::new(preview_x, y), Pos2::new(preview_x, y_end)], Stroke::new(2.0, AMBER));
        y += 7.0;
    }
    let pct = format!("{}%", (preview_scale * 100.0).round() as i32);
    let pill_center = Pos2::new(preview_x.clamp(page_rect.left() + 24.0, page_rect.right() - 24.0), (y_top - 12.0).max(page_rect.top() + 10.0));
    let pill_rect = Rect::from_center_size(pill_center, Vec2::new(44.0, 18.0));
    painter.rect_filled(pill_rect, 4.0, AMBER);
    painter.text(pill_center, Align2::CENTER_CENTER, pct, FontId::proportional(11.0), color(INK));
}

fn bar_of(strip: &TrackStrip, bar_index: i32) -> Option<&BarBox> {
    strip.bars.iter().find(|b| i32::try_from(b.bar_index) == Ok(bar_index))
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
        assert!(view.pages.iter().all(|p| p.width > 0.0 && p.height > 0.0) && !view.pages.is_empty());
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
        let bars = &view.pages[0].strips[0].bars;
        let bar = &bars[1];
        let beat = &bar.beats[bar.beats.len() - 1];
        let found = hit(bars, beat.center_x, bar.string_y(3) + 1.0);
        assert_eq!(found, Some(Hit { bar: bar.bar_index, beat: beat.beat_index, string: 3 }));
        assert_eq!(hit(bars, -50.0, -50.0), None);
    }

    #[test]
    fn clicking_another_track_of_the_sheet_moves_the_cursor_there() {
        let score = band();
        let mut editor = ScoreEditor::new(score.clone(), ScoreCursor::default());
        let mut view = ScoreView::new(&score, 0);
        view.toggle_all_tracks();
        let bar = view.pages[1].strips[2].bars[0].clone();
        let (x, y) = (bar.beats[0].center_x, bar.string_y(2));
        let strips = &view.pages[1].strips;
        let found: Vec<_> = strips.iter().filter_map(|s| Some((s.track_index, hit(&s.bars, x, y)?))).collect();
        assert_eq!(found.len(), 1, "no two tracks answer the same click");
        let (track_index, hit) = found[0];
        assert_eq!(view.apply_click(&mut editor, Some(Click { track_index, hit, extend: false })), Some(2));
        let c = editor.cursor();
        assert_eq!((c.track_index, c.bar_index, c.beat_index, c.string), (2, bar.bar_index, 0, 2));
        assert_eq!(view.pages[0].strips.len(), score.tracks.len(), "every track stays on the sheet");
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
        crate::i18n::set_thread_language(Some(crate::i18n::LanguageChoice::En));
        let note = Note { string: 2, fret: 5, ..Note::default() };
        assert_eq!(note_label(2, 1, &note), "Bar 3, beat 2, fret 5 on string 2");
        let beat = Beat { notes: vec![note, Note { string: 3, fret: 7, ..Note::default() }], ..Beat::default() };
        assert_eq!(beat_label(2, 1, &beat), "Bar 3, beat 2, fret 5 on string 2, fret 7 on string 3");
        assert_eq!(beat_label(0, 0, &Beat { is_rest: true, ..Beat::default() }), "Bar 1, beat 1, rest");
        crate::i18n::set_thread_language(Some(crate::i18n::LanguageChoice::PtBr));
        assert_eq!(
            note_label(2, 1, &Note { string: 2, fret: 5, is_tied: true, ..Note::default() }),
            "Compasso 3, tempo 2, casa 5 na corda 2, ligada"
        );
        crate::i18n::set_thread_language(None);
    }

    #[test]
    fn collect_score_chords_deduplicates_preserving_first_order() {
        let mut score = band();
        let names = [
            Some("  C  "),
            Some("UnknownChord"),
            Some("Am"),
            Some("c"),
            Some("G"),
            Some("   "),
            Some("Dm"),
            Some("Em"),
            Some("F"),
            Some("D"),
            Some("E"),
            Some("A"),
            Some("Bm"),
            Some("C7"),
            Some("D7"),
            Some("G7"),
        ];
        let bar = &mut score.tracks[0].bars[0];
        let beats = names.into_iter().map(|c| Beat { chord_name: c.map(str::to_owned), ..Beat::default() }).collect();
        bar.voices = vec![guitarcraft_model::Voice { beats }];
        for extra in &mut score.tracks[0].bars[1..] {
            extra.voices.clear();
        }
        let found: Vec<&str> = collect_score_chords(&score, 0).into_iter().map(|c| c.name).collect();
        assert_eq!(found, ["C", "Am", "G", "Dm", "Em", "F", "D", "E", "A", "Bm", "C7", "D7"]);
    }

    #[test]
    fn view_mode_toggles_flip_canvas_flags() {
        let mut view = ScoreView::new(&band(), 0);
        assert!(view.show_chord_diagrams());
        assert!(!view.show_all_tracks());
        assert!(!view.focus_active_track());
        assert!(!view.horizontal_mode());
        assert!(!view.design_mode());

        view.toggle_chord_diagrams();
        view.toggle_all_tracks();
        view.toggle_focus_active_track();
        view.toggle_horizontal_mode();
        view.toggle_design_mode();

        assert!(!view.show_chord_diagrams());
        assert!(view.show_all_tracks());
        assert!(view.focus_active_track());
        assert!(view.horizontal_mode());
        assert!(view.design_mode());
        assert_eq!(view.pages[0].strips.len(), band().tracks.len());

        view.toggle_all_tracks();
        assert!(!view.show_all_tracks());
        assert_eq!(view.pages[0].strips.len(), 1);
    }

    #[test]
    fn clamped_bar_width_scale_respects_master_bar_limits() {
        assert_eq!(clamped_bar_width_scale(0.1), MasterBar::MIN_WIDTH_SCALE);
        assert_eq!(clamped_bar_width_scale(10.0), MasterBar::MAX_WIDTH_SCALE);
        assert_eq!(clamped_bar_width_scale(1.25), 1.25);
        assert_eq!(clamped_bar_width_scale(f32::NAN), 1.0);
        assert_eq!(clamped_bar_width_scale(f32::INFINITY), 1.0);
    }
}
