//! General MIDI drum pads: custom-painted pad cards grouped by kit role; a click enters that drum on a drum track.

use super::{AMBER, INK, Outcome};
use egui::{Align2, Color32, FontId, Pos2, Rect, Role, Sense, Stroke, StrokeKind, Ui, Vec2, WidgetInfo};
use guitarcraft_engine::Document;
use guitarcraft_notation::percussion_piece;

const PAD_SIZE: Vec2 = Vec2::new(124.0, 38.0);
const CYMBAL_GOLD: Color32 = Color32::from_rgb(0xC9, 0x8A, 0x1E);
const SNARE_CORAL: Color32 = Color32::from_rgb(0xD9, 0x5B, 0x5B);
const KICK_CYAN: Color32 = Color32::from_rgb(0x2D, 0x8C, 0xBD);

const GROUPS: [(&str, Color32, &[i32]); 3] = [
    ("Cymbals & Hi-Hat", CYMBAL_GOLD, &[42, 44, 46, 49, 51, 53, 55, 57]),
    ("Snare & Toms", SNARE_CORAL, &[37, 38, 40, 48, 47, 45, 41]),
    ("Kick & Percussion", KICK_CYAN, &[36, 35, 39, 54, 56]),
];

fn kit_code(midi: i32) -> &'static str {
    match midi {
        42 => "CHH",
        44 => "PHH",
        46 => "OHH",
        49 => "CR",
        51 => "RD",
        53 => "RB",
        55 => "SP",
        57 => "C2",
        37 => "SS",
        38 => "SN",
        40 => "ES",
        48 => "HT",
        47 => "MT",
        45 => "LT",
        41 => "FT",
        36 => "BD",
        35 => "K2",
        39 => "CP",
        54 => "TM",
        56 => "CB",
        _ => "PRC",
    }
}

/// Drum MIDI notes present on the current cursor beat when the cursor is on a percussion track.
pub fn active_beat_drum_notes(doc: &Document) -> Vec<i32> {
    let c = doc.editor().cursor();
    let Some(track) = doc.score().tracks.get(c.track_index).filter(|t| t.is_percussion) else {
        return Vec::new();
    };
    track
        .bars
        .get(c.bar_index)
        .and_then(|b| b.voices.get(c.voice_index))
        .and_then(|v| v.beats.get(c.beat_index))
        .filter(|b| !b.is_rest && !b.is_empty)
        .map_or_else(Vec::new, |b| b.notes.iter().map(|n| n.fret).collect())
}

fn draw_pad(ui: &mut Ui, midi: i32, accent: Color32, drum_track: bool, lit: bool) -> bool {
    let piece = percussion_piece(midi);
    let sense = if drum_track { Sense::click() } else { Sense::hover() };
    let (rect, response) = ui.allocate_exact_size(PAD_SIZE, sense);
    // Selected: the drum is on the cursor's beat.
    response.widget_info(|| WidgetInfo::selected(Role::Button, drum_track, lit, format!("{} ({midi})", crate::i18n::tr(&piece.name))));

    if ui.is_rect_visible(rect) {
        let v = ui.visuals();
        let bg = if lit {
            AMBER
        } else if drum_track && response.hovered() {
            v.widgets.hovered.bg_fill
        } else {
            v.faint_bg_color
        };
        let border = if lit {
            // The text colour stands out on the panel in both themes, where amber alone is faint on a light one.
            Stroke::new(1.5, v.text_color())
        } else if drum_track && response.hovered() {
            Stroke::new(1.5, AMBER)
        } else {
            Stroke::new(1.0, v.text_color().gamma_multiply(0.35))
        };
        let p = ui.painter_at(rect);
        p.rect(rect, 4.0, bg, border, StrokeKind::Inside);

        let stripe = Rect::from_min_size(rect.min + Vec2::new(1.0, 1.0), Vec2::new(4.0, rect.height() - 2.0));
        p.rect_filled(stripe, 2.0, accent);

        let fg = if lit {
            INK
        } else if drum_track {
            v.text_color()
        } else {
            v.weak_text_color()
        };
        let badge_fg = if lit { INK } else { v.weak_text_color() };

        p.text(Pos2::new(rect.left() + 10.0, rect.top() + 11.0), Align2::LEFT_CENTER, kit_code(midi), FontId::proportional(11.0), fg);
        p.text(Pos2::new(rect.right() - 7.0, rect.top() + 11.0), Align2::RIGHT_CENTER, midi.to_string(), FontId::monospace(9.5), badge_fg);
        p.text(
            Pos2::new(rect.left() + 10.0, rect.bottom() - 10.0),
            Align2::LEFT_CENTER,
            crate::i18n::tr(&piece.name),
            FontId::proportional(10.0),
            fg,
        );

        if response.has_focus() {
            ui.painter().rect_stroke(rect, 4.0, v.selection.stroke, StrokeKind::Outside);
        }
    }

    drum_track && response.clicked()
}

pub fn show(ui: &mut Ui, doc: &mut Document, sounding: Option<Vec<(i32, i32)>>) -> Outcome {
    let c = doc.editor().cursor();
    let drum_track = doc.score().tracks.get(c.track_index).is_some_and(|t| t.is_percussion);
    if !drum_track {
        ui.label(crate::i18n::tr("Drum pads enter notes on a drum track: pick a track made for drums."));
    }
    let playing = sounding.filter(|_| drum_track).map(|notes| notes.iter().map(|n| n.1).collect());
    let active: Vec<i32> = playing.unwrap_or_else(|| active_beat_drum_notes(doc));
    let mut entered = None;
    egui::ScrollArea::vertical().auto_shrink([false, true]).show(ui, |ui| {
        for (title, accent, pads) in GROUPS {
            ui.horizontal_wrapped(|ui| {
                ui.add_sized([124.0, PAD_SIZE.y], egui::Label::new(crate::i18n::tr(title)));
                for &midi in pads {
                    if draw_pad(ui, midi, accent, drum_track, active.contains(&midi)) {
                        entered = Some(midi);
                    }
                }
            });
        }
    });
    match entered {
        Some(midi) => {
            doc.editor_mut().toggle_drum_on_cursor(midi);
            Outcome { edited: true, ..Outcome::default() }
        }
        None => Outcome::default(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use guitarcraft_edit::ScoreEditor;

    #[test]
    fn a_pad_enters_its_midi_note_on_a_drum_track() {
        let mut d = Document::new(ScoreEditor::blank_score("t", 120, 1));
        d.editor_mut().add_track("Drums", true, &[], 0);
        d.editor_mut().toggle_drum_on_cursor(38);
        let beat = &d.score().tracks[1].bars[0].voices[0].beats[0];
        assert_eq!((beat.notes[0].string, beat.notes[0].fret), (1, 38));
    }

    #[test]
    fn active_beat_drum_notes_reports_notes_only_on_drum_tracks() {
        let mut d = Document::new(ScoreEditor::blank_score("t", 120, 1));
        d.editor_mut().set_fret(5);
        assert!(active_beat_drum_notes(&d).is_empty(), "melodic track reports no drum notes");

        d.editor_mut().add_track("Drums", true, &[], 0);
        assert!(active_beat_drum_notes(&d).is_empty(), "empty drum beat reports no drum notes");

        d.editor_mut().toggle_drum_on_cursor(42);
        d.editor_mut().toggle_drum_on_cursor(36);
        assert_eq!(active_beat_drum_notes(&d), vec![42, 36]);
    }
}
