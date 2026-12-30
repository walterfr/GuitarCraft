//! The score's pages for one track or all of them, drawn from the same display list the SVG and PDF exports write, with the editor
//! cursor, the selection and the playback position on top, mouse placement of the cursor and screen reader names.

use craft_ui::runtime::access::{Politeness, announce};
use egui::epaint::{CircleShape, CubicBezierShape, PathShape, QuadraticBezierShape, RectShape};
use egui::{
    Align, Align2, Color32, CursorIcon, FontId, Key, Modifiers, PointerButton, Pos2, Rect, Role, Sense, Shape, Stroke, StrokeKind, Ui, Vec2,
    WidgetInfo,
};
use guitarcraft_edit::{BeatSelection, ScoreCursor, ScoreEditor};
use guitarcraft_model::{Bar, Beat, Duration, MasterBar, Note, Score, Track};
use guitarcraft_notation::legend_summary;
use guitarcraft_render::{Anchor, BarBox, Op, ScreenPage, ScreenView, TrackStrip, note_head, render_screen};
use std::cell::Cell;
use std::cmp::Reverse;
use std::collections::BTreeSet;

/// Gap between pages, in points.
const PAGE_GAP: f32 = 24.0;
/// Corners of a drawn ellipse.
const OVAL_STEPS: usize = 24;
/// The thinnest line drawn, in points: thinner ones fade.
const HAIRLINE: f32 = 0.8;
/// How far below the baseline egui puts the bottom of a text row, per point of font size.
const BASELINE_DROP: f32 = 0.22;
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
/// The looped bars' colour on the dark and on the light paper.
const LOOP_DARK: u32 = 0x10_B981;
const LOOP_LIGHT: u32 = 0x05_9669;

/// The score's one keyboard stop, the beat under the editor cursor, as last drawn, and what a screen reader heard of it.
#[derive(Clone)]
struct CursorStop {
    id: egui::Id,
    said: String,
    string: i32,
}

fn cursor_stop_key() -> egui::Id {
    egui::Id::unique("guitarcraft score cursor")
}

fn cursor_stop(ctx: &egui::Context) -> Option<CursorStop> {
    ctx.data(|d| d.get_temp(cursor_stop_key()))
}

/// Whether nothing but the score has the keyboard focus, so the editing keys act.
pub fn keys_free(ctx: &egui::Context) -> bool {
    let stop = cursor_stop(ctx).map(|stop| stop.id);
    ctx.memory(|m| m.focused().is_none_or(|f| Some(f) == stop))
}

/// The colour of the playback line on the page: amber shows on ink, not on white, where ink does.
fn mark(dark: bool) -> Color32 {
    if dark { AMBER } else { color(INK) }
}

/// A beat and string the pointer is on.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Hit {
    bar: usize,
    /// Of the voice the editor is in there, or of voice 1 where that voice is not drawn.
    beat: usize,
    string: i32,
    /// The beat of voice 1 nearest to the pointer: playback counts in that voice.
    playback_beat: usize,
}

/// The beat of `voice` and the string of `bar` nearest to a point, in points from the page's top left.
fn hit(bar: &BarBox, voice: usize, x: f32, y: f32) -> Hit {
    // A bar with no beats, or a multi-bar rest, takes the cursor at its first beat.
    let beat = |voice| bar.beat_at(voice, x).unwrap_or(0);
    Hit { bar: bar.bar_index, beat: beat(voice), string: bar.string_at(y), playback_beat: beat(0) }
}

/// The voice the editor will be in once its cursor goes from `cursor` to bar `bar` of track `track`: the same one, or the
/// last of a bar that has fewer. Going to another track looks at the bar it was in first, as the editor does.
fn landing_voice(score: &Score, cursor: ScoreCursor, track: usize, bar: usize) -> usize {
    let bars = score.tracks.get(track).map_or(&[][..], |t| &t.bars);
    let clamp = |voice: usize, bar: Option<&Bar>| voice.min(bar.map_or(0, |b| b.voices.len().saturating_sub(1)));
    let voice = if track == cursor.track_index { cursor.voice_index } else { clamp(cursor.voice_index, bars.get(cursor.bar_index).or(bars.last())) };
    clamp(voice, bars.get(bar))
}

fn clamp_zoom(zoom: f32) -> f32 {
    zoom.clamp(ZOOM_MIN, ZOOM_MAX)
}

fn clamped_bar_width_scale(scale: f32) -> f32 {
    if scale.is_finite() { scale.clamp(MasterBar::MIN_WIDTH_SCALE, MasterBar::MAX_WIDTH_SCALE) } else { 1.0 }
}

/// What a screen reader says for a note.
fn note_label(bar: usize, voice: usize, beat: usize, note: &Note) -> String {
    let text = crate::i18n::tr_fmt("{prefix}, {notes}", &[("prefix", &position_label(bar, voice, beat)), ("notes", &note_text(note))]);
    if note.is_tied { crate::i18n::tr_fmt("{text}, tied", &[("text", &text)]) } else { text }
}

/// Voice 1 goes unnamed, as in a score with no other.
fn position_label(bar: usize, voice: usize, beat: usize) -> String {
    let (bar, beat) = ((bar + 1).to_string(), (beat + 1).to_string());
    if voice == 0 {
        return crate::i18n::tr_fmt("Bar {bar}, beat {beat}", &[("bar", &bar), ("beat", &beat)]);
    }
    crate::i18n::tr_fmt("Bar {bar}, voice {voice}, beat {beat}", &[("bar", &bar), ("voice", &(voice + 1).to_string()), ("beat", &beat)])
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
fn beat_label(bar: usize, voice: usize, beat: usize, b: &Beat) -> String {
    let prefix = position_label(bar, voice, beat);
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
    /// Where each page was drawn, from the top.
    pages: Vec<Rect>,
}

#[derive(Clone, Copy)]
struct PageMarks {
    cursor: Option<ScoreCursor>,
    selection: Option<BeatSelection>,
    playback: Option<(i32, i32)>,
    /// The looped bars, first to last.
    looped: Option<(usize, usize)>,
    follow: bool,
    moved: bool,
}

/// What a click or drag on the score asks of the editor.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Pointing {
    /// Put the cursor there, which is also where a drag starts.
    Place,
    /// Shift-click: extend the selection to there.
    Extend,
    /// The mouse dragged to there: extend the selection.
    DragTo,
}

/// A click on the score, to apply to the editor once the frame is drawn.
struct Click {
    track_index: usize,
    hit: Hit,
    pointing: Pointing,
}

/// The first and last of the looped bars, whichever order they were given in; none for a loop that ends before the score.
fn loop_span(loop_bars: Option<(i32, i32)>) -> Option<(usize, usize)> {
    let (a, b) = loop_bars?;
    let (first, last) = (a.min(b), a.max(b));
    usize::try_from(last).ok().map(|last| (usize::try_from(first).unwrap_or(0), last))
}

/// Whether any bar `bar` stands for (several for a multi-bar rest) is looped.
fn looped(bar: &BarBox, span: Option<(usize, usize)>) -> bool {
    span.is_some_and(|(first, last)| bar.bar_index <= last && bar.bar_index + bar.rest_bars.max(1) > first)
}

/// Where each track of `new` was in `old`; `None` for an added one. Content tells them apart: an edited track stays put.
fn track_sources(old: &[Track], new: &[Track]) -> Vec<Option<usize>> {
    let same = |a: &Track, b: &Track| a.name == b.name && a.strings == b.strings && a.bars == b.bars;
    let source = |(i, t): (usize, &Track)| {
        let here = old.get(i).is_some_and(|o| same(t, o)).then_some(i);
        here.or_else(|| old.iter().position(|o| same(t, o))).or_else(|| (old.len() == new.len()).then_some(i))
    };
    new.iter().enumerate().map(source).collect()
}

pub struct ScoreView {
    pages: Vec<ScreenPage>,
    track: usize,
    standard: bool,
    zoom: f32,
    /// Whether the pages are painted on ink instead of white.
    dark: bool,
    show_chord_diagrams: bool,
    multirests: bool,
    show_all_tracks: bool,
    /// Tracks left out of the multi-track view; never the active one.
    hidden: BTreeSet<usize>,
    focus_active_track: bool,
    horizontal_mode: bool,
    design_mode: bool,
    drag_bar: Option<BarDrag>,
    /// Whether the mouse is dragging a beat selection.
    selecting: bool,
    /// The bar and the beat of voice 1 of the last frame's plain click.
    tapped: Option<(usize, usize)>,
    /// Where the pages were drawn last, in screen points.
    page_rects: Vec<Rect>,
    /// The score the pages were drawn from: they are drawn again only when it, the track or the options change.
    // ponytail: compared whole each frame; a revision counter on the editor would make this O(1).
    snapshot: Score,
    /// Where each track was before tracks were added, deleted or moved, until the app takes it.
    renumbered: Option<Vec<Option<usize>>>,
    seen_cursor: Option<ScoreCursor>,
    /// Whether the beat under the cursor takes the keyboard focus once it is drawn: a scroll may bring it later.
    claims_focus: Cell<bool>,
    seen_playback: Option<(i32, i32)>,
}

impl ScoreView {
    /// Track `track` of `score` with standard notation, on A4 pages at 100%.
    pub fn new(score: &Score, track: usize) -> Self {
        let mut view = ScoreView {
            pages: Vec::new(),
            track,
            standard: true,
            zoom: 1.0,
            dark: false,
            show_chord_diagrams: true,
            multirests: false,
            show_all_tracks: false,
            hidden: BTreeSet::new(),
            focus_active_track: false,
            horizontal_mode: false,
            design_mode: false,
            drag_bar: None,
            selecting: false,
            tapped: None,
            page_rects: Vec::new(),
            snapshot: score.clone(),
            renumbered: None,
            seen_cursor: None,
            claims_focus: Cell::new(false),
            seen_playback: None,
        };
        view.rebuild();
        view
    }

    fn rebuild(&mut self) {
        let view = ScreenView {
            track: self.track,
            all_tracks: self.show_all_tracks,
            standard: self.standard,
            horizontal: self.horizontal_mode,
            multirests: self.multirests,
            chord_diagrams: self.show_chord_diagrams,
        };
        self.pages = render_screen(&self.snapshot, view, &self.hidden);
    }

    /// What a screen reader says the pages show.
    fn shown(&self) -> String {
        if self.many_tracks() {
            return crate::i18n::tr("Multi-track view");
        }
        self.snapshot.tracks.get(self.track).map_or_else(String::new, |t| t.name.clone())
    }

    /// Whether the pages show several tracks: all but the hidden ones.
    fn many_tracks(&self) -> bool {
        self.show_all_tracks && self.snapshot.tracks.len() > 1
    }

    /// The active track.
    pub fn track(&self) -> usize {
        self.track
    }

    /// Where each track was before the last [`Self::show`] found tracks added, deleted or moved.
    pub fn take_renumbered(&mut self) -> Option<Vec<Option<usize>>> {
        self.renumbered.take()
    }

    /// Makes `track` the active one, which shows it when it was hidden.
    pub fn set_track(&mut self, track: usize) {
        if self.hidden.remove(&track) || self.track != track {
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
        self.rebuild();
    }

    /// Whether runs of empty bars are drawn as one bar with their count (one track only).
    pub fn multirests(&self) -> bool {
        self.multirests
    }

    /// The bar and the beat of voice 1 (the one playback counts in) the last frame had a plain click on: not a drag, not a
    /// Shift-click.
    pub fn tapped(&self) -> Option<(usize, usize)> {
        self.tapped
    }

    pub fn toggle_multirests(&mut self) {
        self.multirests = !self.multirests;
        self.rebuild();
    }

    pub fn show_all_tracks(&self) -> bool {
        self.show_all_tracks
    }

    pub fn toggle_all_tracks(&mut self) {
        self.show_all_tracks = !self.show_all_tracks;
        self.rebuild();
    }

    /// Whether the pages show `track`.
    pub fn shows_track(&self, track: usize) -> bool {
        if self.many_tracks() { !self.hidden.contains(&track) } else { track == self.track }
    }

    /// Whether `track` is the only one the multi-track view still shows, so it cannot be hidden.
    pub fn is_last_shown(&self, track: usize) -> bool {
        self.shows_track(track) && self.hidden.len() + 1 >= self.snapshot.tracks.len()
    }

    /// Hides `track` from the multi-track view, or shows it again. The last one shown stays. Returns the nearest shown track
    /// (the next one before the previous one) to go to when the active one was hidden.
    pub fn toggle_track_shown(&mut self, track: usize) -> Option<usize> {
        if self.is_last_shown(track) {
            return None;
        }
        if !self.hidden.remove(&track) {
            self.hidden.insert(track);
        }
        self.rebuild();
        if self.shows_track(self.track) {
            return None;
        }
        (0..self.snapshot.tracks.len()).filter(|t| self.shows_track(*t)).min_by_key(|t| (t.abs_diff(track), Reverse(*t)))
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
                for op in note_head(piece.note_head, (0.0, 0.0), Duration::Quarter, u32::from_be_bytes([0, r, g, b])) {
                    ui.painter().add(shape(&op, c, 1.2));
                }
                ui.label(crate::i18n::tr(&piece.short_label));
            }
        });
        ui.add_space(4.0);
    }

    /// Draws the score with the cursor and selection of `editor`, the playback position `(bar, beat)` and the looped bars
    /// (from 0, either order), moves the editor's cursor on a click (Shift or a drag extends the selection), and returns
    /// `Some(track)` when clicking another track.
    pub fn show(&mut self, ui: &mut Ui, editor: &mut ScoreEditor, playback: Option<(i32, i32)>, loop_bars: Option<(i32, i32)>) -> Option<usize> {
        if self.snapshot != *editor.score() {
            let (old, new) = (&self.snapshot.tracks, &editor.score().tracks);
            let sources = track_sources(old, new);
            if old.len() != new.len() || sources.iter().enumerate().any(|(i, s)| *s != Some(i)) {
                self.hidden.clear();
                self.renumbered = Some(sources);
            }
            self.snapshot = editor.score().clone();
            self.rebuild();
        }
        self.zoom_input(ui);
        self.paint_drum_legend(ui);
        // The cursor and the selection are shown over the beats of the voice they are in, or of voice 1 where it is not drawn.
        let cursor = Some(editor.cursor()).filter(|c| c.track_index == self.track);
        let selection = editor.selection().filter(|s| s.track_index == self.track);
        let follow = playback.is_some() && playback != self.seen_playback;
        let moved = cursor != self.seen_cursor;
        self.claims_focus.set(keys_free(ui.ctx()) && (moved || self.claims_focus.get()));
        let mut drag = DragState { active: self.drag_bar.take(), committed: None, pages: Vec::new() };
        let mut click = None;
        egui::ScrollArea::both().auto_shrink(false).show(ui, |ui| {
            // A score just opened starts at its title, wherever the cursor would be in the middle of the view.
            let moved = moved && self.seen_cursor.is_some();
            let marks = PageMarks { cursor, selection, playback, looped: loop_span(loop_bars), follow, moved };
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
        // A drag goes on over the pages it started on or crossed to, until the button is up.
        if click.as_ref().is_some_and(|c| c.pointing == Pointing::Place) {
            self.selecting = ui.input(|i| i.pointer.primary_down());
        } else if self.selecting {
            self.selecting = ui.input(|i| i.pointer.primary_down());
            let pointer = ui.input(|i| i.pointer.latest_pos()).filter(|_| self.selecting);
            click = pointer.and_then(|pos| self.drag_target(&drag.pages, editor.cursor(), pos));
        }
        self.tapped = click.as_ref().filter(|c| !self.selecting && c.pointing == Pointing::Place).map(|c| (c.hit.bar, c.hit.playback_beat));
        self.drag_bar = drag.active;
        self.page_rects = drag.pages;
        self.seen_playback = playback;
        self.seen_cursor = cursor;
        if let Some((bar_index, scale)) = drag.committed {
            editor.set_bar_width_scale(scale, Some(bar_index..=bar_index));
        }
        self.apply_click(editor, click)
    }

    /// The beat of the active track under `pos` (in screen points) on the page it is over, for a drag that left where it began.
    fn drag_target(&self, pages: &[Rect], cursor: ScoreCursor, pos: Pos2) -> Option<Click> {
        let z = self.zoom;
        let (index, rect) = pages.iter().enumerate().find(|(_, r)| r.contains(pos)).or_else(|| {
            // Above or below the sheet the drag keeps to the nearest page.
            pages.iter().enumerate().min_by(|a, b| a.1.distance_to_pos(pos).total_cmp(&b.1.distance_to_pos(pos)))
        })?;
        let p = (pos - rect.min) / z;
        let strip = self.pages.get(index)?.strips.iter().find(|s| s.track_index == self.track)?;
        // Past the ends of the page the nearest bar is the one the drag is at.
        let bar = strip
            .bars
            .iter()
            .find(|b| b.contains(p.x, p.y))
            .or_else(|| strip.bars.iter().min_by(|a, b| a.distance(p.x, p.y).total_cmp(&b.distance(p.x, p.y))))?;
        let voice = landing_voice(&self.snapshot, cursor, self.track, bar.bar_index);
        Some(Click { track_index: self.track, hit: hit(bar, voice, p.x, p.y), pointing: Pointing::DragTo })
    }

    fn apply_click(&mut self, editor: &mut ScoreEditor, click: Option<Click>) -> Option<usize> {
        let Click { track_index, hit, pointing } = click?;
        // The editor stays in the voice it is in, as in the Kotlin app; its beat is clamped to that voice's.
        let other = track_index != self.track;
        if other {
            editor.select_track(track_index);
            self.set_track(track_index);
        }
        match pointing {
            Pointing::Place => editor.set_cursor(hit.bar, hit.beat, hit.string),
            Pointing::Extend | Pointing::DragTo => editor.extend_selection_to(hit.bar, hit.beat),
        }
        other.then_some(track_index)
    }

    fn page(&self, ui: &mut Ui, page: &ScreenPage, index: usize, marks: PageMarks, drag: &mut DragState) -> Option<Click> {
        let z = self.zoom;
        // A finger drags to scroll; only the mouse drags to select.
        let sense = if ui.input(|i| i.any_touches()) { Sense::CLICK } else { Sense::CLICK | Sense::DRAG };
        let (rect, response) = ui.allocate_exact_size(Vec2::new(page.width, page.height) * z, sense);
        drag.pages.push(rect);
        response.widget_info(|| {
            let (n, count) = ((index + 1).to_string(), self.pages.len().to_string());
            WidgetInfo::labeled(
                Role::Image,
                true,
                crate::i18n::tr_fmt("Page {n} of {count}, {track}", &[("n", &n), ("count", &count), ("track", &self.shown())]),
            )
        });
        let mut click = None;
        let at = |pos: Pos2, pointing| {
            let p = (pos - rect.min) / z;
            let (track_index, bar) = page.strips.iter().find_map(|s| Some((s.track_index, s.bars.iter().find(|b| b.contains(p.x, p.y))?)))?;
            let voice = landing_voice(&self.snapshot, marks.cursor.unwrap_or_default(), track_index, bar.bar_index);
            Some(Click { track_index, hit: hit(bar, voice, p.x, p.y), pointing })
        };
        if let Some(pos) = response.interact_pointer_pos().filter(|_| response.clicked()) {
            click = at(pos, if ui.input(|i| i.modifiers.shift) { Pointing::Extend } else { Pointing::Place });
        } else if response.drag_started_by(PointerButton::Primary) {
            // Where the button went down, not where the drag was noticed.
            click = ui.input(|i| i.pointer.press_origin()).and_then(|pos| at(pos, Pointing::Place));
        }
        let active = page.strips.iter().find(|s| s.track_index == self.track);
        if ui.is_rect_visible(rect) {
            let painter = ui.painter_at(rect);
            self.paint_page(&painter, rect, page);
            if let Some(strip) = active {
                self.overlays(&painter, rect, (page, strip), marks);
                if self.design_mode {
                    self.design_handles(ui, &painter, rect, strip, drag);
                }
                self.accessibility(ui, rect, strip, marks.cursor);
            }
        }
        if let Some(strip) = active {
            self.scroll_to_target(ui, rect, strip, marks, click.is_some() || self.selecting);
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
        // Inside a multi-bar rest the whole bar is the place.
        let beat_rect = |bar: &BarBox, voice: usize, beat: usize| {
            if bar.rest_bars > 1 {
                return Some(bar_rect(bar, rect.min, z));
            }
            bar.beats_of(voice).iter().find(|b| b.beat_index == beat).map(|b| beat_rect(bar, b.x, b.width, rect.min, z))
        };
        let target = marks
            .playback
            .filter(|_| marks.follow)
            .and_then(|(b, n)| bar_of(strip, b).zip(usize::try_from(n).ok()))
            .and_then(|(bar, n)| beat_rect(bar, 0, n));
        let target = target.or_else(|| {
            marks
                .cursor
                .filter(|_| marks.moved && !clicked)
                .and_then(|c| bar_of(strip, i32::try_from(c.bar_index).ok()?).zip(Some(c)))
                .and_then(|(bar, c)| beat_rect(bar, c.voice_index, c.beat_index))
        });
        if let Some(r) = target {
            ui.scroll_to_rect(r.expand(40.0), Some(Align::Center));
        }
    }

    fn overlays(&self, painter: &egui::Painter, rect: Rect, (page, strip): (&ScreenPage, &TrackStrip), marks: PageMarks) {
        let z = self.zoom;
        let playback_color = mark(self.dark);
        let several = page.strips.len() > 1;
        // The line runs through every track of the system.
        let end = |s: Option<&TrackStrip>, y: fn(&BarBox) -> f32| s.and_then(|s| s.bars.first()).map_or(0.0, y);
        let loop_color = color(if self.dark { LOOP_DARK } else { LOOP_LIGHT });
        for bar in &strip.bars {
            if looped(bar, marks.looped) {
                let (top, bottom) =
                    if several { (end(page.strips.first(), |b| b.top), end(page.strips.last(), |b| b.bottom)) } else { (bar.top, bar.bottom) };
                let (top, bottom) = (rect.min.y + top * z, rect.min.y + bottom * z);
                let x = Rect::from_x_y_ranges(rect.min.x + bar.x * z..=rect.min.x + (bar.x + bar.width) * z, top..=bottom);
                painter.rect_filled(x, 0.0, loop_color.gamma_multiply(0.10));
                painter.rect_filled(Rect::from_x_y_ranges(x.x_range(), top..=top + 2.5 * z), 0.0, loop_color.gamma_multiply(0.85));
            }
            if bar.rest_bars > 1 {
                // A multi-bar rest has no beats to follow: the playback fills the bar, there is no cursor and no selection.
                if marks.playback.is_some_and(|(b, _)| bar_of_playback(bar, b)) {
                    painter.rect_filled(bar_rect(bar, rect.min, z), 0.0, playback_color.gamma_multiply(0.18));
                }
                continue;
            }
            if let Some(s) = marks.selection {
                for beat in bar.beats_of(s.voice_index).iter().filter(|b| s.contains(bar.bar_index, b.beat_index)) {
                    painter.rect_filled(beat_rect(bar, beat.x, beat.width, rect.min, z), 2.0, AMBER.gamma_multiply(0.3));
                }
            }
            for beat in &bar.beats {
                if marks.playback.is_some_and(|(b, n)| usize::try_from(b) == Ok(bar.bar_index) && usize::try_from(n) == Ok(beat.beat_index)) {
                    let r = beat_rect(bar, beat.x, beat.width, rect.min, z);
                    painter.rect_filled(r, 0.0, playback_color.gamma_multiply(0.18));
                    let x = rect.min.x + beat.center_x * z;
                    let top = if several { rect.min.y + end(page.strips.first(), |b| b.top) * z } else { r.top() };
                    let bottom = if several { rect.min.y + end(page.strips.last(), |b| b.bottom) * z } else { r.bottom() };
                    painter.line_segment([Pos2::new(x, top), Pos2::new(x, bottom)], Stroke::new(2.0, playback_color));
                }
            }
            if let Some(c) = marks.cursor.filter(|c| c.bar_index == bar.bar_index)
                && let Some(beat) = bar.beats_of(c.voice_index).iter().find(|b| b.beat_index == c.beat_index)
            {
                let area = beat_rect(bar, beat.x, beat.width, rect.min, z);
                let y = rect.min.y + bar.string_y(c.string) * z;
                let (center, radius) = (Pos2::new(rect.min.x + beat.center_x * z, y), 7.5 * z);
                // On white paper amber alone is faint: ink under it carries the contrast.
                if !self.dark {
                    painter.rect_stroke(area, 2.0, Stroke::new(3.5, color(INK)), StrokeKind::Inside);
                    painter.circle_stroke(center, radius, Stroke::new(4.0, color(INK)));
                }
                painter.rect_stroke(area, 2.0, Stroke::new(1.5, AMBER), StrokeKind::Inside);
                painter.circle_stroke(center, radius, Stroke::new(2.0, AMBER));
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

    /// Takes the keyboard focus in the next frame it is free, so a screen reader is back on the score.
    pub fn claim_focus(&self) {
        self.claims_focus.set(true);
    }

    /// Moves the focus along with the cursor, which a screen reader follows, and announces what changes in the same beat.
    fn focus_cursor(&self, beat: &egui::Response, said: String, string: i32) {
        let ctx = &beat.ctx;
        let old = cursor_stop(ctx).filter(|old| old.id == beat.id);
        // The arrows move the score's cursor, not the focus, while the score has it: from the next frame on, for a held arrow.
        let arrows = egui::EventFilter { horizontal_arrows: true, vertical_arrows: true, ..egui::EventFilter::default() };
        if self.claims_focus.take() {
            ctx.memory_mut(|m| m.request_focus_with_filter(beat.id, arrows));
        }
        if beat.has_focus() {
            ctx.memory_mut(|m| m.set_focus_lock_filter(beat.id, arrows));
            if let Some(old) = old {
                if old.said != said {
                    announce(ctx, said.clone(), Politeness::Polite);
                } else if old.string != string {
                    announce(ctx, crate::i18n::tr_fmt("String {n}", &[("n", &string.to_string())]), Politeness::Polite);
                }
            }
        }
        ctx.data_mut(|d| d.insert_temp(cursor_stop_key(), CursorStop { id: beat.id, said, string }));
    }

    /// One screen reader node per bar, per beat of every drawn voice on screen, and per note of a chord. Only the beat under the
    /// cursor can take the keyboard focus, so Tab stops once on the score and the focus follows the cursor.
    fn accessibility(&self, ui: &mut Ui, rect: Rect, strip: &TrackStrip, cursor: Option<ScoreCursor>) {
        let Some(track) = self.snapshot.tracks.get(self.track) else { return };
        let z = self.zoom;
        for bar in &strip.bars {
            let bar_rect = Rect::from_min_max(rect.min + Vec2::new(bar.x, bar.top) * z, rect.min + Vec2::new(bar.x + bar.width, bar.bottom) * z);
            if !ui.is_rect_visible(bar_rect) {
                continue;
            }
            let id = ui.scope_id().with(("bar", bar.bar_index));
            ui.interact(bar_rect, id, Sense::hover())
                .widget_info(|| WidgetInfo::labeled(Role::Group, true, crate::i18n::tr_fmt("Bar {n}", &[("n", &(bar.bar_index + 1).to_string())])));
            let voices = track.bars.get(bar.bar_index).map_or(&[][..], |b| &b.voices);
            let drawn =
                std::iter::once(0).chain(bar.extra_voices.iter().map(|(v, _)| *v)).flat_map(|v| bar.beats_of(v).iter().map(move |bb| (v, bb)));
            for (voice, bb) in drawn {
                let Some(beat) = voices.get(voice).and_then(|v| v.beats.get(bb.beat_index)) else { continue };
                let r = beat_rect(bar, bb.x, bb.width, rect.min, z);
                let here =
                    cursor.is_some_and(|c| c.bar_index == bar.bar_index && bar.shown_voice(c.voice_index) == voice && c.beat_index == bb.beat_index);
                let id = ui.scope_id().with(("beat", bar.bar_index, voice, bb.beat_index));
                let response = ui.interact(r, id, if here { Sense::focusable_noninteractive() } else { Sense::hover() });
                response.widget_info(|| WidgetInfo::selected(Role::ListItem, true, here, beat_label(bar.bar_index, voice, bb.beat_index, beat)));
                if let Some(cursor) = cursor.filter(|_| here) {
                    self.focus_cursor(&response, beat_label(bar.bar_index, voice, bb.beat_index, beat), cursor.string);
                }
                // The beat already says its only note; a tie is said here alone.
                for note in beat.notes.iter().filter(|note| beat.notes.len() > 1 || note.is_tied) {
                    let c = Pos2::new(rect.min.x + bb.center_x * z, rect.min.y + bar.string_y(note.string) * z);
                    let note_id = ui.scope_id().with(("note", bar.bar_index, voice, bb.beat_index, note.string));
                    ui.interact(Rect::from_center_size(c, Vec2::new(8.0, bar.tab_line_spacing) * z), note_id, Sense::hover())
                        .widget_info(|| WidgetInfo::labeled(Role::Label, true, note_label(bar.bar_index, voice, bb.beat_index, note)));
                }
            }
        }
    }
}

/// Whether the operation may paint between these x positions of its page.
fn overlaps(op: &Op, seen: &std::ops::RangeInclusive<f32>) -> bool {
    let (from, to) = match op {
        Op::Rect { x, width, .. } => (*x, x + width),
        Op::Line { x1, x2, .. } | Op::Beam { x1, x2, .. } => (x1.min(*x2), x1.max(*x2)),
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

/// The bar of `strip` that shows bar `bar_index`: a multi-bar rest shows all the bars it stands for.
fn bar_of(strip: &TrackStrip, bar_index: i32) -> Option<&BarBox> {
    let index = usize::try_from(bar_index).ok()?;
    strip.bars.iter().find(|b| (b.bar_index..b.bar_index + b.rest_bars.max(1)).contains(&index))
}

/// Whether playback is in one of the bars `bar` stands for.
fn bar_of_playback(bar: &BarBox, playback_bar: i32) -> bool {
    usize::try_from(playback_bar).is_ok_and(|b| (bar.bar_index..bar.bar_index + bar.rest_bars.max(1)).contains(&b))
}

fn bar_rect(bar: &BarBox, origin: Pos2, zoom: f32) -> Rect {
    beat_rect(bar, bar.x, bar.width, origin, zoom)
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
        Op::Line { color, .. } | Op::Beam { color, .. } | Op::Quad { color, .. } | Op::Cubic { color, .. } | Op::Text { color, .. } => {
            *color = dark_color(*color);
        }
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
    // Staff lines are thinner than a pixel.
    let line = |c: u32, width: f32| Stroke::new((width * zoom).max(HAIRLINE), color(c));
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
        Op::Beam { x1, y1, x2, y2, color: c, width } => {
            let h = width / 2.0;
            Shape::convex_polygon(vec![at(x1, y1 - h), at(x2, y2 - h), at(x2, y2 + h), at(x1, y1 + h)], color(c), Stroke::NONE)
        }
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
        let found = hit(bar, 0, beat.center_x, bar.string_y(3) + 1.0);
        assert_eq!(found, Hit { bar: bar.bar_index, beat: beat.beat_index, string: 3, playback_beat: beat.beat_index });
        assert!(!bars.iter().any(|b| b.contains(-50.0, -50.0)), "a point off the page is on no bar");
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
        let found: Vec<_> = strips.iter().filter_map(|s| Some((s.track_index, hit(s.bars.iter().find(|b| b.contains(x, y))?, 0, x, y)))).collect();
        assert_eq!(found.len(), 1, "no two tracks answer the same click");
        let (track_index, hit) = found[0];
        assert_eq!(view.apply_click(&mut editor, Some(Click { track_index, hit, pointing: Pointing::Place })), Some(2));
        let c = editor.cursor();
        assert_eq!((c.track_index, c.bar_index, c.beat_index, c.string), (2, bar.bar_index, 0, 2));
        assert_eq!(view.pages[0].strips.len(), score.tracks.len(), "every track stays on the sheet");
        let extend = Click { track_index: 1, hit: Hit { bar: bar.bar_index + 1, ..hit }, pointing: Pointing::Extend };
        assert_eq!(view.apply_click(&mut editor, Some(extend)), Some(1));
        let s = editor.selection().expect("Shift+click on another track selects there");
        assert_eq!((s.track_index, s.start().bar_index, s.end().bar_index), (1, bar.bar_index, bar.bar_index + 1));
    }

    #[test]
    fn hiding_tracks_keeps_one_shown_and_the_active_one_on_the_pages() {
        let score = band();
        let mut editor = ScoreEditor::new(score.clone(), ScoreCursor::default());
        let mut view = ScoreView::new(&score, 1);
        assert!(view.shows_track(1) && !view.shows_track(0), "one track: only the active one is shown");
        view.toggle_all_tracks();
        assert!((0..5).all(|t| view.shows_track(t)));
        assert_eq!(view.toggle_track_shown(3), None);
        assert_eq!(view.toggle_track_shown(1), Some(2), "the next shown track takes over");
        view.set_track(2);
        for t in [0, 4] {
            assert_eq!(view.toggle_track_shown(t), None);
        }
        assert!(view.is_last_shown(2));
        assert_eq!(view.toggle_track_shown(2), None);
        let shown = |v: &ScoreView| v.pages[0].strips.iter().map(|s| s.track_index).collect::<Vec<_>>();
        assert_eq!(shown(&view), [2], "the last one stays");
        view.set_track(3);
        assert_eq!(shown(&view), [2, 3], "going to a hidden track shows it");

        // A note edit keeps the hidden tracks; moving, removing or adding a track shows them all.
        let mut harness = Harness::new();
        editor.select_track(3);
        editor.set_fret(1);
        harness.settle(&mut view, &mut editor, None);
        assert_eq!(shown(&view), [2, 3]);
        editor.move_current_track(1);
        harness.settle(&mut view, &mut editor, None);
        assert_eq!(shown(&view).len(), 5);
    }

    #[test]
    fn a_click_below_a_hidden_track_reaches_the_track_under_the_pointer() {
        let score = band();
        let mut editor = ScoreEditor::new(score.clone(), ScoreCursor::default());
        let mut view = ScoreView::new(&score, 0);
        view.toggle_all_tracks();
        view.toggle_track_shown(1);
        let mut harness = Harness::new();
        harness.settle(&mut view, &mut editor, None);
        let strip = view.pages[0].strips[1].clone();
        assert_eq!(strip.track_index, 2);
        let pos = view.page_rects[0].min + Vec2::new(strip.bars[1].beats[0].center_x, strip.bars[1].string_y(2)) * view.zoom();
        click_at(&mut harness, &mut view, &mut editor, pos);
        assert_eq!((view.track(), editor.cursor().track_index, editor.cursor().bar_index), (2, 2, 1));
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
        let ops = |v: &ScoreView| v.pages.iter().map(|p| p.ops.len()).sum::<usize>();
        let with = ops(&view);
        view.toggle_standard();
        assert!(!view.standard() && ops(&view) < with);
    }

    #[test]
    fn screen_reader_names_give_bar_beat_fret_and_string() {
        crate::i18n::set_thread_language(Some(crate::i18n::LanguageChoice::En));
        let note = Note { string: 2, fret: 5, ..Note::default() };
        assert_eq!(note_label(2, 0, 1, &note), "Bar 3, beat 2, fret 5 on string 2");
        let beat = Beat { notes: vec![note, Note { string: 3, fret: 7, ..Note::default() }], ..Beat::default() };
        assert_eq!(beat_label(2, 0, 1, &beat), "Bar 3, beat 2, fret 5 on string 2, fret 7 on string 3");
        assert_eq!(beat_label(0, 0, 0, &Beat { is_rest: true, ..Beat::default() }), "Bar 1, beat 1, rest");
        assert_eq!(note_label(2, 1, 0, &Note { string: 6, fret: 0, ..Note::default() }), "Bar 3, voice 2, beat 1, fret 0 on string 6");
        crate::i18n::set_thread_language(Some(crate::i18n::LanguageChoice::PtBr));
        assert_eq!(
            note_label(2, 0, 1, &Note { string: 2, fret: 5, is_tied: true, ..Note::default() }),
            "Compasso 3, tempo 2, casa 5 na corda 2, ligada"
        );
        crate::i18n::set_thread_language(None);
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

    /// One guitar track of `bars` bars, each a single rest unless listed in `plays`.
    fn sparse(bars: usize, plays: &[usize]) -> Score {
        use guitarcraft_model::{Bar, Track, Voice};
        let beat = |play: bool| {
            if play {
                Beat { notes: vec![Note { string: 1, fret: 3, ..Note::default() }], ..Beat::default() }
            } else {
                Beat { is_rest: true, ..Beat::default() }
            }
        };
        let master_bars = (0..bars).map(|i| MasterBar { index: i32::try_from(i).unwrap(), ..MasterBar::default() }).collect();
        let bars = (0..bars)
            .map(|i| Bar { master_bar_index: i32::try_from(i).unwrap(), voices: vec![Voice { beats: vec![beat(plays.contains(&i))] }] })
            .collect();
        Score { master_bars, tracks: vec![Track { strings: vec![64, 59, 55, 50, 45, 40], bars, ..Track::default() }], ..Score::default() }
    }

    /// Runs frames of the view in a headless egui context, the pointer going through `inputs` one frame each.
    struct Harness {
        ctx: egui::Context,
        time: f64,
    }

    impl Harness {
        fn new() -> Self {
            Harness { ctx: egui::Context::default(), time: 0.0 }
        }

        fn frame(&mut self, view: &mut ScoreView, editor: &mut ScoreEditor, events: Vec<egui::Event>, loop_bars: Option<(i32, i32)>) -> Vec<Shape> {
            self.time += 0.05;
            let input = egui::RawInput {
                screen_rect: Some(Rect::from_min_size(Pos2::ZERO, Vec2::new(1400.0, 1000.0))),
                time: Some(self.time),
                events,
                ..egui::RawInput::default()
            };
            let mut out = self.ctx.run_ui(input, |ui| {
                view.show(ui, editor, None, loop_bars);
            });
            out.textures_delta.clear();
            fn flat(shape: &Shape, out: &mut Vec<Shape>) {
                match shape {
                    Shape::Vec(v) => v.iter().for_each(|s| flat(s, out)),
                    s => out.push(s.clone()),
                }
            }
            let mut shapes = Vec::new();
            out.shapes.iter().for_each(|c| flat(&c.shape, &mut shapes));
            shapes
        }

        fn settle(&mut self, view: &mut ScoreView, editor: &mut ScoreEditor, loop_bars: Option<(i32, i32)>) -> Vec<Shape> {
            let mut shapes = Vec::new();
            for _ in 0..3 {
                shapes = self.frame(view, editor, Vec::new(), loop_bars);
            }
            shapes
        }
    }

    fn filled_with(shapes: &[Shape], fill: Color32) -> usize {
        shapes.iter().filter(|s| matches!(s, Shape::Rect(r) if r.fill == fill)).count()
    }

    #[test]
    fn the_looped_bars_are_highlighted_whichever_order_the_loop_was_given_in() {
        let score = sparse(6, &[0, 1, 2, 3, 4, 5]);
        let mut editor = ScoreEditor::new(score.clone(), ScoreCursor::default());
        let mut view = ScoreView::new(&score, 0);
        let mut harness = Harness::new();
        let wash = color(LOOP_LIGHT).gamma_multiply(0.10);
        assert_eq!(filled_with(&harness.settle(&mut view, &mut editor, None), wash), 0);
        assert_eq!(filled_with(&harness.settle(&mut view, &mut editor, Some((1, 2))), wash), 2);
        assert_eq!(filled_with(&harness.settle(&mut view, &mut editor, Some((4, 3))), wash), 2, "a loop from 4 back to 3 is bars 3 and 4");
        assert_eq!(loop_span(Some((-1, -1))), None);
        view.set_dark(true);
        assert_eq!(filled_with(&harness.settle(&mut view, &mut editor, Some((0, 0))), color(LOOP_DARK).gamma_multiply(0.10)), 1);
    }

    #[test]
    fn a_looped_bar_inside_a_multi_bar_rest_highlights_the_whole_rest() {
        let score = sparse(8, &[0, 7]);
        let mut view = ScoreView::new(&score, 0);
        view.toggle_multirests();
        let rest = view.pages[0].strips[0].bars.iter().find(|b| b.rest_bars > 1).unwrap();
        assert_eq!((rest.bar_index, rest.rest_bars), (1, 6));
        assert!(looped(rest, loop_span(Some((4, 4)))) && looped(rest, loop_span(Some((6, 9)))));
        assert!(!looped(rest, loop_span(Some((7, 7)))) && !looped(rest, loop_span(Some((0, 0)))));
    }

    #[test]
    fn a_multi_bar_rest_takes_clicks_and_playback_for_every_bar_it_stands_for() {
        let score = sparse(8, &[0, 7]);
        let mut view = ScoreView::new(&score, 0);
        let all = view.pages[0].strips[0].bars.len();
        view.toggle_multirests();
        assert!(view.multirests());
        let strip = &view.pages[0].strips[0];
        assert!(strip.bars.len() < all);
        let rest = strip.bars.iter().find(|b| b.rest_bars > 1).unwrap();
        let found = hit(rest, 0, rest.x + rest.width / 2.0, rest.string_y(2));
        assert_eq!(found, Hit { bar: 1, beat: 0, string: 2, playback_beat: 0 }, "the cursor goes to the rest's first bar");
        assert_eq!(bar_of(strip, 5).map(|b| b.bar_index), Some(1), "playback in the fifth bar shows on the rest");
        assert_eq!(bar_of(strip, 7).map(|b| b.bar_index), Some(7));
        view.toggle_multirests();
        assert!(view.pages[0].strips[0].bars.iter().all(|b| b.rest_bars == 1));
    }

    #[test]
    fn the_cursor_and_clicks_stay_in_the_voice_the_editor_is_in() {
        use guitarcraft_model::Voice;
        let mut score = band();
        for bar in &mut score.tracks[0].bars {
            bar.voices.resize(4, Voice { beats: Vec::new() });
            bar.voices[1].beats = bar.voices[0].beats.clone();
        }
        let mut editor = ScoreEditor::new(score.clone(), ScoreCursor::default());
        editor.select_voice(1);
        let mut view = ScoreView::new(&score, 0);
        let bar = view.pages[0].strips[0].bars[1].clone();
        let click = Click { track_index: 0, hit: Hit { bar: bar.bar_index, beat: 0, string: 2, playback_beat: 0 }, pointing: Pointing::Place };
        assert_eq!(view.apply_click(&mut editor, Some(click)), None);
        let c = editor.cursor();
        assert_eq!((c.voice_index, c.bar_index, c.beat_index, c.string), (1, bar.bar_index, 0, 2));
        let extend = Click { track_index: 0, hit: Hit { bar: bar.bar_index, beat: 1, string: 2, playback_beat: 1 }, pointing: Pointing::Extend };
        view.apply_click(&mut editor, Some(extend));
        assert!(editor.selection().is_some_and(|s| s.voice_index == 1), "the selection is in voice 2");

        let mut harness = Harness::new();
        let shapes = harness.settle(&mut view, &mut editor, None);
        let amber = |s: &Shape| matches!(s, Shape::Rect(r) if r.stroke.color == AMBER);
        assert!(shapes.iter().any(amber), "the cursor of voice 2 is on the score");
        assert!(filled_with(&shapes, AMBER.gamma_multiply(0.3)) > 0, "so is its selection");
    }

    #[test]
    fn dragging_the_mouse_over_beats_selects_them_and_a_plain_click_does_not() {
        let score = band();
        let mut editor = ScoreEditor::new(score.clone(), ScoreCursor::default());
        let mut view = ScoreView::new(&score, 0);
        let mut harness = Harness::new();
        harness.settle(&mut view, &mut editor, None);
        let (origin, z) = (view.page_rects[0].min, view.zoom());
        let bars = view.pages[0].strips[0].bars.clone();
        let point = |bar: usize, beat: usize| {
            let b = &bars[bar];
            origin + Vec2::new(b.beats[beat].center_x, b.string_y(2)) * z
        };
        let (from, to) = (point(0, 0), point(2, 1));
        let button = |pos, pressed| egui::Event::PointerButton { pos, button: PointerButton::Primary, pressed, modifiers: Modifiers::NONE };
        let frame = |harness: &mut Harness, view: &mut ScoreView, editor: &mut ScoreEditor, events| {
            harness.frame(view, editor, events, None);
        };

        // A click puts the cursor and selects nothing.
        frame(&mut harness, &mut view, &mut editor, vec![egui::Event::PointerMoved(to)]);
        frame(&mut harness, &mut view, &mut editor, vec![button(to, true)]);
        frame(&mut harness, &mut view, &mut editor, vec![button(to, false)]);
        assert!(editor.selection().is_none());
        assert_eq!(view.tapped(), Some((2, 1)), "a click asks playback to go there");
        assert_eq!((editor.cursor().bar_index, editor.cursor().beat_index), (2, 1));

        // Press on one beat, drag to another.
        frame(&mut harness, &mut view, &mut editor, vec![egui::Event::PointerMoved(from)]);
        frame(&mut harness, &mut view, &mut editor, vec![button(from, true)]);
        frame(&mut harness, &mut view, &mut editor, vec![egui::Event::PointerMoved(from + Vec2::new(12.0, 0.0))]);
        assert_eq!(view.tapped(), None, "a drag does not move playback");
        frame(&mut harness, &mut view, &mut editor, vec![egui::Event::PointerMoved(to)]);
        assert_eq!(view.tapped(), None);
        frame(&mut harness, &mut view, &mut editor, Vec::new());
        frame(&mut harness, &mut view, &mut editor, vec![button(to, false)]);
        let selection = editor.selection().expect("the drag selects");
        assert_eq!((selection.start().bar_index, selection.start().beat_index), (0, 0));
        assert_eq!((selection.end().bar_index, selection.end().beat_index), (2, 1));
        assert!(!view.selecting, "the button is up");
    }

    /// Bar 1: four quarters over two halves in voice 2. Bar 2: a whole note over eight eighths. Bar 6 has voice 1 only.
    fn four_voices() -> Score {
        let bytes = include_bytes!("../../../../fixtures/formats/json_voices.json");
        guitarcraft_engine::Document::from_bytes(bytes).unwrap().score().clone()
    }

    fn click_at(harness: &mut Harness, view: &mut ScoreView, editor: &mut ScoreEditor, pos: Pos2) {
        let button = |pressed| egui::Event::PointerButton { pos, button: PointerButton::Primary, pressed, modifiers: Modifiers::NONE };
        harness.frame(view, editor, vec![egui::Event::PointerMoved(pos)], None);
        harness.frame(view, editor, vec![button(true)], None);
        harness.frame(view, editor, vec![button(false)], None);
    }

    #[test]
    fn clicks_and_the_cursor_use_the_beats_of_the_voice_the_editor_is_in() {
        let score = four_voices();
        let mut editor = ScoreEditor::new(score.clone(), ScoreCursor::default());
        editor.select_voice(1);
        let mut view = ScoreView::new(&score, 0);
        let mut harness = Harness::new();
        harness.settle(&mut view, &mut editor, None);
        let (origin, z) = (view.page_rects[0].min, view.zoom());
        let bar = |view: &ScoreView, i: usize| view.pages[0].strips[0].bars[i].clone();
        let at = |bar: &BarBox, beat: &guitarcraft_render::BeatBox| origin + Vec2::new(beat.center_x, bar.string_y(5)) * z;
        let place = |e: &ScoreEditor| (e.cursor().voice_index, e.cursor().bar_index, e.cursor().beat_index);

        let first = bar(&view, 0);
        let half = first.beats_of(1)[1].clone();
        assert_ne!(half.center_x, first.beats[1].center_x, "the second half is not at the second quarter");
        click_at(&mut harness, &mut view, &mut editor, at(&first, &half));
        assert_eq!(place(&editor), (1, 0, 1));
        assert_eq!(view.tapped(), Some((0, 2)), "playback goes to the third quarter, where that half starts");
        let shapes = harness.settle(&mut view, &mut editor, None);
        let rings: Vec<f32> =
            shapes.iter().filter(|s| matches!(s, Shape::Circle(c) if c.stroke.color == AMBER)).map(|s| s.visual_bounding_rect().center().x).collect();
        assert!(rings.len() == 1 && (rings[0] - at(&first, &half).x).abs() < 1.0, "one cursor, on the half note: {rings:?}");

        let second = bar(&view, 1);
        let eighth = second.beats_of(1)[6].clone();
        click_at(&mut harness, &mut view, &mut editor, at(&second, &eighth));
        assert_eq!(place(&editor), (1, 1, 6), "a beat voice 1 does not have");
        let drag = view.drag_target(&view.page_rects, editor.cursor(), at(&second, &second.beats_of(1)[3]));
        view.apply_click(&mut editor, drag);
        let wash = AMBER.gamma_multiply(0.3);
        assert_eq!(filled_with(&harness.settle(&mut view, &mut editor, None), wash), 4, "the fourth to the seventh eighth");

        // A bar without voice 2 takes the beats of voice 1; it is the last bar of the last page.
        let last = view.pages.last().unwrap().strips[0].bars.last().unwrap();
        let origin = view.page_rects.last().unwrap().min;
        let pos = origin + Vec2::new(last.beats[3].center_x, last.string_y(5)) * z;
        let click = view.drag_target(&view.page_rects, editor.cursor(), pos).unwrap();
        assert_eq!((click.hit.bar, click.hit.beat), (5, 3));
    }

    #[test]
    fn a_click_on_another_track_counts_beats_in_the_voice_the_editor_lands_in() {
        let mut score = four_voices();
        let mut other = score.tracks[0].clone();
        other.bars[1].voices.truncate(1);
        score.tracks.push(other);
        // From voice 2 of bar 2, where the other track has voice 1 only, a click on its bar 1 is a click in voice 1.
        let mut editor = ScoreEditor::new(score.clone(), ScoreCursor { bar_index: 1, voice_index: 1, ..ScoreCursor::default() });
        let cursor = editor.cursor();
        editor.select_track(1);
        editor.set_cursor(0, 0, 1);
        assert_eq!(landing_voice(&score, cursor, 1, 0), editor.cursor().voice_index);
        assert_eq!(landing_voice(&score, cursor, 0, 0), 1);
    }

    #[test]
    fn dragging_a_design_handle_resizes_the_bar_and_selects_nothing() {
        let score = band();
        let mut editor = ScoreEditor::new(score.clone(), ScoreCursor::default());
        let mut view = ScoreView::new(&score, 0);
        view.toggle_design_mode();
        let mut harness = Harness::new();
        harness.settle(&mut view, &mut editor, None);
        let (origin, z) = (view.page_rects[0].min, view.zoom());
        let bar = view.pages[0].strips[0].bars[1].clone();
        let handle = origin + Vec2::new(bar.x + bar.width, (bar.top + bar.bottom) / 2.0) * z;
        let button = |pos, pressed| egui::Event::PointerButton { pos, button: PointerButton::Primary, pressed, modifiers: Modifiers::NONE };
        let before = editor.score().master_bars[bar.bar_index].width_scale;
        for events in [
            vec![egui::Event::PointerMoved(handle)],
            vec![button(handle, true)],
            vec![egui::Event::PointerMoved(handle + Vec2::new(14.0, 0.0))],
            vec![egui::Event::PointerMoved(handle + Vec2::new(40.0, 0.0))],
            vec![button(handle + Vec2::new(40.0, 0.0), false)],
        ] {
            harness.frame(&mut view, &mut editor, events, None);
        }
        harness.settle(&mut view, &mut editor, None);
        assert!(editor.selection().is_none(), "the handle took the drag");
        assert!(editor.score().master_bars[bar.bar_index].width_scale > before, "the bar is wider");
    }
}
