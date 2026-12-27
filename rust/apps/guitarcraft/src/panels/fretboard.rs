//! The fretboard: the notes that sound or are under the cursor, an optional scale overlay, and a click on a fret enters that note.

use super::{AMBER, INK, Outcome, ScaleOverlay, cursor_notes};
use craft_ui::buttons::Button;
use craft_ui::contract::Show as _;
use egui::{Align2, FontId, Pos2, Rect, Sense, Stroke, Ui, Vec2};
use guitarcraft_engine::Document;
use guitarcraft_model::theory::{NOTE_NAMES, SCALES, fret_in_scale};
use guitarcraft_model::{Score, Track};

const LEFT_PAD: f32 = 8.0;
/// The column of the open strings, left of the nut.
const OPEN_WIDTH: f32 = 34.0;
const FRET_WIDTH: f32 = 39.0;
const RIGHT_PAD: f32 = 14.0;
const TOP_PAD: f32 = 24.0;
const BOTTOM_PAD: f32 = 14.0;
const STRING_STEP: f32 = 22.0;
const DOT_RADIUS: f32 = 8.0;
/// Inlays on the dotted frets.
const INLAYS: [i32; 15] = [3, 5, 7, 9, 12, 15, 17, 19, 21, 24, 27, 29, 31, 33, 36];

/// What the fretboard keeps between frames: the scale overlay and the string and fret of the keyboard entry fields.
pub struct State {
    pub overlay: Option<ScaleOverlay>,
    string: i32,
    fret: i32,
}

impl Default for State {
    fn default() -> Self {
        Self { overlay: None, string: 1, fret: 0 }
    }
}

/// Where strings and frets lie on the drawn board, from its top left corner. String 1 is the top one.
#[derive(Clone, Copy)]
struct Geometry {
    strings: usize,
    frets: i32,
}

impl Geometry {
    fn of(track: &Track) -> Self {
        Self { strings: track.strings.len().max(1), frets: track.fret_count.clamp(12, 36) }
    }

    fn size(self) -> Vec2 {
        let width = LEFT_PAD + OPEN_WIDTH + FRET_WIDTH * self.frets as f32 + RIGHT_PAD;
        Vec2::new(width, TOP_PAD + STRING_STEP * (self.strings - 1) as f32 + BOTTOM_PAD)
    }

    fn nut_x(self) -> f32 {
        LEFT_PAD + OPEN_WIDTH
    }

    fn string_y(self, string: i32) -> f32 {
        TOP_PAD + STRING_STEP * (string - 1) as f32
    }

    fn fret_center_x(self, fret: i32) -> f32 {
        if fret == 0 { LEFT_PAD + OPEN_WIDTH / 2.0 } else { self.nut_x() + (fret as f32 - 0.5) * FRET_WIDTH }
    }

    /// The string (1-based) and fret under `at`, a point from the board's top left corner.
    fn hit(self, at: Vec2) -> (i32, i32) {
        let fret = if at.x < self.nut_x() { 0 } else { (((at.x - self.nut_x()) / FRET_WIDTH) as i32 + 1).clamp(1, self.frets) };
        let string = (((at.y - TOP_PAD) / STRING_STEP).round() as i32 + 1).clamp(1, self.strings as i32);
        (string, fret)
    }
}

/// The MIDI pitch of `fret` on `string` (1-based), or `None` when the track has no such string.
pub fn pitch(track: &Track, string: i32, fret: i32) -> Option<i32> {
    let open = track.strings.get(usize::try_from(string).ok()?.checked_sub(1)?)?;
    Some(open + track.capo + fret)
}

/// Enters `fret` on `string` at the cursor's beat.
pub fn enter_fret(doc: &mut Document, string: i32, fret: i32) {
    let editor = doc.editor_mut();
    let c = editor.cursor();
    editor.set_cursor(c.bar_index, c.beat_index, string);
    editor.set_fret(fret);
}

fn current_track(score: &Score, index: usize) -> Option<&Track> {
    score.tracks.get(index).filter(|t| !t.strings.is_empty() && !t.is_percussion)
}

pub fn show(ui: &mut Ui, doc: &mut Document, state: &mut State, sounding: Option<Vec<(i32, i32)>>) -> Outcome {
    let track_index = doc.editor().cursor().track_index;
    let Some(track) = current_track(doc.score(), track_index).cloned() else {
        ui.label(crate::i18n::tr("The fretboard needs a track with strings (not a drum track)."));
        return Outcome::default();
    };
    let geometry = Geometry::of(&track);
    let active = sounding.unwrap_or_else(|| cursor_notes(doc));
    let mut entered = None;
    ui.horizontal_wrapped(|ui| {
        ui.label(crate::i18n::tr_fmt("Fretboard ({track})", &[("track", &track.name)]));
        let mut on = state.overlay.is_some();
        if let Some(v) = super::check(ui, "Scale overlay", on) {
            on = v;
            state.overlay = on.then_some(ScaleOverlay { root: 4, scale: 0 });
        }
        if let Some(overlay) = &mut state.overlay {
            egui::ComboBox::from_label(crate::i18n::tr("Root")).selected_text(NOTE_NAMES[overlay.root as usize % 12]).show_ui(ui, |ui| {
                for (pc, name) in (0..).zip(NOTE_NAMES) {
                    ui.selectable_value(&mut overlay.root, pc, name);
                }
            });
            egui::ComboBox::from_label(crate::i18n::tr("Scale")).selected_text(crate::i18n::tr(SCALES[overlay.scale].name)).show_ui(ui, |ui| {
                for (i, scale) in SCALES.iter().enumerate() {
                    ui.selectable_value(&mut overlay.scale, i, crate::i18n::tr(scale.name));
                }
            });
        }
        // The same entry without the mouse.
        state.string = super::number(ui, "String", state.string, 1..=geometry.strings as i32).unwrap_or(state.string);
        state.fret = super::number(ui, "Fret", state.fret, 0..=geometry.frets).unwrap_or(state.fret);
        if Button::new(crate::i18n::tr("Enter note")).show(ui).clicked() {
            entered = Some((state.string, state.fret));
        }
    });
    egui::ScrollArea::horizontal().auto_shrink([false, true]).show(ui, |ui| {
        // No Tab stop: a key press could not pick a fret; the string and fret fields and their button do that.
        let (rect, response) = ui.allocate_exact_size(geometry.size(), Sense::CLICK);
        response.widget_info(|| egui::WidgetInfo::labeled(egui::Role::Image, true, crate::i18n::tr("Fretboard: click a fret to enter that note")));
        let notes: Vec<String> = active
            .iter()
            .map(|(string, fret)| {
                crate::i18n::tr_fmt("fret {fret} on string {string}", &[("fret", &fret.to_string()), ("string", &string.to_string())])
            })
            .collect();
        ui.ctx().accesskit_node_builder(response.id, |node| node.set_description(notes.join(", ")));
        paint(ui, rect, geometry, &track, &active, state.overlay);
        if let Some(pos) = response.interact_pointer_pos().filter(|_| response.clicked()) {
            entered = Some(geometry.hit(pos - rect.min));
        }
    });
    match entered {
        Some((string, fret)) => {
            enter_fret(doc, string, fret);
            Outcome::edited()
        }
        None => Outcome::default(),
    }
}

fn paint(ui: &Ui, rect: Rect, g: Geometry, track: &Track, active: &[(i32, i32)], overlay: Option<ScaleOverlay>) {
    if !ui.is_rect_visible(rect) {
        return;
    }
    let painter = ui.painter_at(rect);
    let visuals = ui.visuals();
    let ink = visuals.text_color();
    let bg = visuals.extreme_bg_color;
    let at = |x: f32, y: f32| rect.min + Vec2::new(x, y);
    let board_top = at(0.0, TOP_PAD - 8.0).y;
    let board_bottom = at(0.0, g.string_y(g.strings as i32) + 8.0).y;
    let right = rect.max.x - RIGHT_PAD;
    painter.rect_filled(
        Rect::from_min_max(Pos2::new(at(g.nut_x(), 0.0).x, board_top), Pos2::new(right, board_bottom)),
        0.0,
        visuals.extreme_bg_color,
    );
    for fret in 1..=g.frets {
        let x = at(g.nut_x() + fret as f32 * FRET_WIDTH, 0.0).x;
        painter.line_segment([Pos2::new(x, board_top), Pos2::new(x, board_bottom)], Stroke::new(1.0, ink));
        let centre = at(g.fret_center_x(fret), 0.0).x;
        painter.text(Pos2::new(centre, rect.min.y + 6.0), Align2::CENTER_CENTER, fret.to_string(), FontId::proportional(10.0), ink);
        if INLAYS.contains(&fret) {
            painter.circle_filled(Pos2::new(centre, (board_top + board_bottom) / 2.0), 3.0, ink);
        }
    }
    painter.line_segment([Pos2::new(at(g.nut_x(), 0.0).x, board_top), Pos2::new(at(g.nut_x(), 0.0).x, board_bottom)], Stroke::new(3.0, ink));
    for string in 1..=g.strings as i32 {
        let y = at(0.0, g.string_y(string)).y;
        painter.line_segment([Pos2::new(at(LEFT_PAD, 0.0).x, y), Pos2::new(right, y)], Stroke::new(1.0 + 0.2 * string as f32, ink));
    }
    if let Some(o) = overlay {
        let scale = &SCALES[o.scale.min(SCALES.len() - 1)];
        for (string, open) in (1..).zip(&track.strings) {
            for fret in 0..=g.frets {
                let open = open + track.capo;
                if fret_in_scale(open, fret, o.root, scale) {
                    let centre = at(g.fret_center_x(fret), g.string_y(string));
                    let root = (open + fret - o.root).rem_euclid(12) == 0;
                    let name = NOTE_NAMES[(open + fret).rem_euclid(12) as usize];
                    // The root is a filled disc and the other scale notes an outline, so it is not colour alone.
                    if root {
                        painter.circle_filled(centre, DOT_RADIUS - 2.0, ink);
                    } else {
                        painter.circle_stroke(centre, DOT_RADIUS - 2.0, Stroke::new(1.0, ink));
                    }
                    painter.text(centre, Align2::CENTER_CENTER, name, FontId::proportional(8.0), if root { bg } else { ink });
                }
            }
        }
    }
    for &(string, fret) in active {
        let centre = at(g.fret_center_x(fret.clamp(0, g.frets)), g.string_y(string.clamp(1, g.strings as i32)));
        painter.circle(centre, DOT_RADIUS, AMBER, Stroke::new(1.5, ink));
        painter.text(centre, Align2::CENTER_CENTER, fret.to_string(), FontId::proportional(10.0), INK);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use guitarcraft_edit::ScoreEditor;

    fn doc() -> Document {
        Document::new(ScoreEditor::blank_score("t", 120, 2))
    }

    #[test]
    fn a_click_maps_to_the_string_and_fret_drawn_there() {
        let g = Geometry { strings: 6, frets: 24 };
        for (string, fret) in [(1, 0), (1, 1), (3, 12), (6, 24), (4, 7)] {
            let centre = Vec2::new(g.fret_center_x(fret), g.string_y(string));
            assert_eq!(g.hit(centre), (string, fret));
        }
        // Past the last fret and below the last string stay on the board.
        assert_eq!(g.hit(Vec2::new(10_000.0, 10_000.0)), (6, 24));
    }

    #[test]
    fn clicking_a_fret_enters_the_note_it_names() {
        let mut d = doc();
        let g = Geometry { strings: 6, frets: 24 };
        let (string, fret) = g.hit(Vec2::new(g.fret_center_x(5), g.string_y(2)));
        enter_fret(&mut d, string, fret);
        let track = &d.score().tracks[0];
        let note = &track.bars[0].voices[0].beats[0].notes[0];
        assert_eq!((note.string, note.fret), (2, 5));
        assert_eq!(pitch(track, note.string, note.fret), Some(59 + 5));
        assert!(d.editor().can_undo());
    }
}
