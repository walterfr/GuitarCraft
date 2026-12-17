//! The global view: every track against every bar; a cell shows whether the bar has notes, density, loop range and playback bar.

use super::{AMBER, Outcome};
use egui::{Align2, Color32, FontId, Pos2, Rect, Sense, Stroke, StrokeKind, Ui, Vec2, WidgetInfo};
use guitarcraft_engine::Document;
use guitarcraft_model::{Bar, MasterBar, Track};

const CELL: Vec2 = Vec2::new(26.0, 20.0);
const NAME_WIDTH: f32 = 140.0;
const SWATCH_SIZE: Vec2 = Vec2::new(6.0, 14.0);
const MARKER_HEIGHT: f32 = 14.0;
const HEADER_HEIGHT: f32 = 15.0;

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

/// Count of non-rest, non-empty played notes across all voices in `bar`.
pub fn note_count(bar: &Bar) -> usize {
    bar.voices.iter().flat_map(|v| &v.beats).filter(|b| !b.is_rest && !b.is_empty).map(|b| b.notes.len()).sum()
}

/// Whether 0-based `bar_index` falls inside `loop_bars` (0-based, either order).
pub fn in_loop_range(bar_index: usize, loop_bars: Option<(i32, i32)>) -> bool {
    let Some((a, b)) = loop_bars else { return false };
    let Ok(idx) = i32::try_from(bar_index) else { return false };
    idx >= a.min(b) && idx <= a.max(b)
}

fn truncate_marker(title: &str) -> String {
    let trimmed = title.trim();
    let mut chars = trimmed.chars();
    let head: String = chars.by_ref().take(4).collect();
    if chars.next().is_some() { format!("{head}…") } else { head }
}

fn header_spacer(ui: &mut Ui, height: f32) {
    let width = SWATCH_SIZE.x + ui.spacing().item_spacing.x + NAME_WIDTH;
    ui.allocate_exact_size(Vec2::new(width, height), Sense::hover());
}

fn draw_marker_row(ui: &mut Ui, master_bars: &[MasterBar]) {
    ui.horizontal(|ui| {
        header_spacer(ui, MARKER_HEIGHT);
        for mb in master_bars {
            let (rect, _) = ui.allocate_exact_size(Vec2::new(CELL.x, MARKER_HEIGHT), Sense::hover());
            if let Some(marker) = &mb.marker
                && !marker.title.trim().is_empty()
            {
                let label = truncate_marker(&marker.title);
                ui.painter().text(rect.center(), Align2::CENTER_CENTER, label, FontId::proportional(8.5), AMBER);
            }
        }
    });
}

fn draw_bar_header(ui: &mut Ui, bar_count: usize, playback_bar: Option<i32>, loop_bars: Option<(i32, i32)>) {
    ui.horizontal(|ui| {
        header_spacer(ui, HEADER_HEIGHT);
        let text_color = ui.visuals().text_color();
        for b in 0..bar_count {
            let (rect, _) = ui.allocate_exact_size(Vec2::new(CELL.x, HEADER_HEIGHT), Sense::hover());
            let p = ui.painter();
            if in_loop_range(b, loop_bars) {
                p.rect_filled(rect.shrink(1.0), 2.0, AMBER.gamma_multiply(0.18));
            }
            let playing = playback_bar == Some(b as i32);
            if playing {
                p.rect_filled(Rect::from_min_size(rect.left_top(), Vec2::new(2.5, rect.height())), 0.5, AMBER);
            }
            let color = if playing { AMBER } else { text_color };
            p.text(rect.center(), Align2::CENTER_CENTER, (b + 1).to_string(), FontId::proportional(9.0), color);
        }
    });
}

fn draw_track_swatch(ui: &mut Ui, track_index: usize, active: bool) {
    let (rect, _) = ui.allocate_exact_size(SWATCH_SIZE, Sense::hover());
    let color = TRACK_PALETTE[track_index % TRACK_PALETTE.len()];
    let p = ui.painter();
    p.rect_filled(rect, 2.0, color);
    if active {
        p.rect_stroke(rect, 2.0, Stroke::new(1.5, AMBER), StrokeKind::Outside);
    }
}

struct CellVisual {
    here: bool,
    in_loop: bool,
    playing: bool,
    notes: usize,
}

fn draw_matrix_cell(ui: &mut Ui, track_name: &str, bar_index: usize, state: CellVisual) -> bool {
    let (rect, response) = ui.allocate_exact_size(CELL, Sense::click());
    let filled = state.notes > 0;
    response.widget_info(|| {
        let args = [("track", track_name), ("bar", &(bar_index + 1).to_string())];
        let label = if filled {
            crate::i18n::tr_fmt("{track}, bar {bar}, has notes", &args)
        } else {
            crate::i18n::tr_fmt("{track}, bar {bar}, empty", &args)
        };
        WidgetInfo::selected(egui::Role::Button, true, state.here, label)
    });
    let v = ui.visuals();
    let base_fill = if filled {
        v.selection.bg_fill
    } else if state.in_loop {
        v.faint_bg_color
    } else {
        v.extreme_bg_color
    };
    let edge = if state.here {
        Stroke::new(2.0, AMBER)
    } else if state.in_loop {
        Stroke::new(1.0, AMBER.gamma_multiply(0.55))
    } else {
        Stroke::new(1.0, v.text_color().gamma_multiply(0.55))
    };
    let p = ui.painter();
    p.rect(rect.shrink(1.0), 2.0, base_fill, edge, StrokeKind::Inside);
    if state.in_loop && filled {
        p.rect_filled(rect.shrink(2.0), 1.5, AMBER.gamma_multiply(0.14));
    }
    if response.has_focus() {
        p.rect_stroke(rect, 2.0, v.selection.stroke, StrokeKind::Outside);
    }
    if filled {
        let inner = rect.shrink(4.0);
        let density = (state.notes.clamp(1, 12) as f32) / 12.0;
        let bar_w = (inner.width() * (0.25 + 0.75 * density)).max(4.0);
        let bar_h = (inner.height() * (0.30 + 0.70 * density)).max(4.0);
        let bar_rect = Rect::from_min_size(Pos2::new(inner.left(), inner.bottom() - bar_h), Vec2::new(bar_w, bar_h));
        let bar_color = if state.here { AMBER } else { v.text_color().gamma_multiply(0.8) };
        p.rect_filled(bar_rect, 1.5, bar_color);
    }
    if state.playing {
        p.rect_filled(Rect::from_min_size(rect.left_top(), Vec2::new(2.5, rect.height())), 0.5, AMBER);
    }
    response.clicked()
}

fn draw_track_row(
    ui: &mut Ui,
    track_index: usize,
    track: &Track,
    cursor: (usize, usize),
    playback_bar: Option<i32>,
    loop_bars: Option<(i32, i32)>,
) -> Option<usize> {
    let mut clicked_bar = None;
    ui.horizontal(|ui| {
        draw_track_swatch(ui, track_index, cursor.0 == track_index);
        ui.add_sized([NAME_WIDTH, CELL.y], egui::Label::new(format!("{}. {}", track_index + 1, track.name)).truncate());
        for (b, bar) in track.bars.iter().enumerate() {
            let state = CellVisual {
                here: cursor.0 == track_index && cursor.1 == b,
                in_loop: in_loop_range(b, loop_bars),
                playing: playback_bar == Some(b as i32),
                notes: note_count(bar),
            };
            if draw_matrix_cell(ui, &track.name, b, state) {
                clicked_bar = Some(b);
            }
        }
    });
    clicked_bar
}

pub fn show_with_playback(ui: &mut Ui, doc: &mut Document, playback_bar: Option<i32>, loop_bars: Option<(i32, i32)>) -> Outcome {
    let cursor = doc.editor().cursor();
    let mut jump = None;
    egui::ScrollArea::both().auto_shrink([false, true]).show(ui, |ui| {
        let score = doc.score();
        draw_marker_row(ui, &score.master_bars);
        draw_bar_header(ui, score.master_bars.len(), playback_bar, loop_bars);
        for (t, track) in score.tracks.iter().enumerate() {
            if let Some(bar) = draw_track_row(ui, t, track, (cursor.track_index, cursor.bar_index), playback_bar, loop_bars) {
                jump = Some((t, bar));
            }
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
        assert_eq!(note_count(&d.score().tracks[0].bars[0]), 0);
        d.editor_mut().set_fret(3);
        assert!(note_count(&d.score().tracks[0].bars[0]) > 0 && note_count(&d.score().tracks[0].bars[1]) == 0);
    }

    #[test]
    fn note_count_and_in_loop_range_handle_chords_and_reversed_bounds() {
        let mut d = Document::new(ScoreEditor::blank_score("t", 120, 4));
        {
            let ed = d.editor_mut();
            ed.set_cursor(1, 0, 1);
            ed.set_fret(5);
            ed.set_cursor(1, 0, 2);
            ed.set_fret(7);
        }
        assert_eq!(note_count(&d.score().tracks[0].bars[0]), 0);
        assert_eq!(note_count(&d.score().tracks[0].bars[1]), 2);

        assert!(!in_loop_range(0, None));
        assert!(!in_loop_range(0, Some((1, 2))));
        assert!(in_loop_range(1, Some((1, 2))));
        assert!(in_loop_range(2, Some((2, 1))));
        assert!(!in_loop_range(3, Some((2, 1))));
    }
}
