//! A piano from the low B of a five-string bass to the 24th fret of a guitar (B0-E6): the pitches that sound or are under the
//! cursor are lit, and a click enters that pitch.

use super::{AMBER, INK, Outcome, cursor_notes, fretboard};
use craft_ui::contract::Show as _;
use egui::{Align2, FontId, Pos2, Rect, Sense, Stroke, Ui, Vec2};
use guitarcraft_engine::Document;
use guitarcraft_model::theory::NOTE_NAMES;

const MIN_MIDI: i32 = 23;
const MAX_MIDI: i32 = 88;
const WHITE_WIDTH: f32 = 28.0;
const WHITE_HEIGHT: f32 = 96.0;
const BLACK_WIDTH: f32 = 18.0;
const BLACK_HEIGHT: f32 = 58.0;

fn is_black(midi: i32) -> bool {
    matches!(midi.rem_euclid(12), 1 | 3 | 6 | 8 | 10)
}

fn name(midi: i32) -> String {
    format!("{}{}", NOTE_NAMES[midi.rem_euclid(12) as usize], midi.div_euclid(12) - 1)
}

/// The key rectangle of `midi`, from the keyboard's top left corner.
fn key_rect(midi: i32) -> Rect {
    let whites_before = (MIN_MIDI..midi).filter(|&m| !is_black(m)).count() as f32;
    if is_black(midi) {
        let x = whites_before * WHITE_WIDTH - BLACK_WIDTH / 2.0;
        Rect::from_min_size(Pos2::new(x, 0.0), Vec2::new(BLACK_WIDTH, BLACK_HEIGHT))
    } else {
        Rect::from_min_size(Pos2::new(whites_before * WHITE_WIDTH, 0.0), Vec2::new(WHITE_WIDTH, WHITE_HEIGHT))
    }
}

/// The key under `at` (from the top left corner); black keys lie over the white ones.
fn hit(at: Pos2) -> Option<i32> {
    let keys = MIN_MIDI..=MAX_MIDI;
    keys.clone().filter(|&m| is_black(m)).chain(keys.filter(|&m| !is_black(m))).find(|&m| key_rect(m).contains(at))
}

pub fn show(ui: &mut Ui, doc: &mut Document, sounding: Option<Vec<(i32, i32)>>) -> Outcome {
    let track_index = doc.editor().cursor().track_index;
    let notes = sounding.unwrap_or_else(|| cursor_notes(doc));
    let lit: Vec<i32> =
        doc.score().tracks.get(track_index).map(|t| notes.iter().filter_map(|&(s, f)| fretboard::pitch(t, s, f)).collect()).unwrap_or_default();
    let mut entered = None;
    ui.horizontal(|ui| {
        ui.label(crate::i18n::tr("Piano: click a key to enter its pitch."));
        // The same entry without the mouse.
        let mut midi = ui.memory(|m| m.data.get_temp::<i32>(egui::Id::NULL.with("piano-midi"))).unwrap_or(60);
        if let Some(v) = super::number(ui, "MIDI pitch", midi, MIN_MIDI..=MAX_MIDI) {
            midi = v;
            ui.memory_mut(|m| m.data.insert_temp(egui::Id::NULL.with("piano-midi"), midi));
        }
        ui.label(name(midi));
        if craft_ui::buttons::Button::new(crate::i18n::tr("Enter pitch")).show(ui).clicked() {
            entered = Some(midi);
        }
    });
    let whites = (MIN_MIDI..=MAX_MIDI).filter(|&m| !is_black(m)).count() as f32;
    egui::ScrollArea::horizontal().auto_shrink([false, true]).show(ui, |ui| {
        // No Tab stop: a key press could not pick a key; the MIDI pitch field and its button do that.
        let (rect, response) = ui.allocate_exact_size(Vec2::new(whites * WHITE_WIDTH, WHITE_HEIGHT), Sense::CLICK);
        response
            .widget_info(|| egui::WidgetInfo::labeled(egui::Role::Image, true, crate::i18n::tr("Piano keyboard: click a key to enter its pitch")));
        let pitches: Vec<String> = lit.iter().map(|&m| name(m)).collect();
        ui.ctx().accesskit_node_builder(response.id, |node| node.set_description(pitches.join(", ")));
        if ui.is_rect_visible(rect) {
            paint(ui, rect, &lit);
        }
        if let Some(pos) = response.interact_pointer_pos().filter(|_| response.clicked()) {
            entered = hit((pos - rect.min).to_pos2()).or(entered);
        }
    });
    match entered {
        Some(midi) => {
            doc.editor_mut().set_midi_note_on_cursor(midi);
            Outcome { edited: true, ..Outcome::default() }
        }
        None => Outcome::default(),
    }
}

fn paint(ui: &Ui, rect: Rect, lit: &[i32]) {
    let painter = ui.painter_at(rect);
    let visuals = ui.visuals();
    let edge = Stroke::new(1.0, visuals.text_color());
    for black in [false, true] {
        for midi in (MIN_MIDI..=MAX_MIDI).filter(|&m| is_black(m) == black) {
            let r = key_rect(midi).translate(rect.min.to_vec2());
            let fill = match (lit.contains(&midi), black) {
                (true, _) => AMBER,
                (false, true) => visuals.text_color(),
                (false, false) => visuals.extreme_bg_color,
            };
            painter.rect(r, 0.0, fill, edge, egui::StrokeKind::Inside);
            // A lit key also carries a dot, so it is not colour alone.
            if lit.contains(&midi) {
                painter.circle_filled(r.center_top() + Vec2::new(0.0, 8.0), 3.0, INK);
            }
            // C keys carry their name so the octave is readable without colour.
            if !black && midi.rem_euclid(12) == 0 {
                painter.text(
                    r.center_bottom() - Vec2::new(0.0, 4.0),
                    Align2::CENTER_BOTTOM,
                    name(midi),
                    FontId::proportional(10.0),
                    if lit.contains(&midi) { INK } else { visuals.text_color() },
                );
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use guitarcraft_edit::ScoreEditor;

    #[test]
    fn a_click_on_a_key_gives_its_pitch_and_black_keys_win_where_they_overlap() {
        for midi in MIN_MIDI..=MAX_MIDI {
            let r = key_rect(midi);
            let probe = if is_black(midi) { r.center() } else { Pos2::new(r.center().x, WHITE_HEIGHT - 4.0) };
            assert_eq!(hit(probe), Some(midi), "{}", name(midi));
        }
        assert_eq!(name(60), "C4");
        assert_eq!(hit(Pos2::new(-5.0, 10.0)), None);
    }

    #[test]
    fn entering_a_pitch_picks_the_string_and_fret_that_play_it() {
        let mut d = Document::new(ScoreEditor::blank_score("t", 120, 1));
        d.editor_mut().set_midi_note_on_cursor(64);
        let track = &d.score().tracks[0];
        let n = &track.bars[0].voices[0].beats[0].notes[0];
        assert_eq!(fretboard::pitch(track, n.string, n.fret), Some(64));
    }
}
