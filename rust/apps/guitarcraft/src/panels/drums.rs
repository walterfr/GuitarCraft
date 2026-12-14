//! General MIDI drum pads: a click enters that drum on a drum track.

use super::Outcome;
use craft_ui::buttons::Button;
use craft_ui::contract::{Props as _, Show as _};
use egui::Ui;
use guitarcraft_engine::Document;
use guitarcraft_notation::percussion_piece;

const GROUPS: [(&str, &[i32]); 3] = [
    ("Cymbals and hi-hat", &[42, 44, 46, 49, 51, 53, 55, 57]),
    ("Snare and toms", &[37, 38, 40, 48, 47, 45, 41]),
    ("Kick and percussion", &[36, 35, 39, 54, 56]),
];

pub fn show(ui: &mut Ui, doc: &mut Document) -> Outcome {
    let c = doc.editor().cursor();
    let drum_track = doc.score().tracks.get(c.track_index).is_some_and(|t| t.is_percussion);
    if !drum_track {
        ui.label("Drum pads enter notes on a drum track: pick a track made for drums.");
    }
    let mut entered = None;
    for (title, pads) in GROUPS {
        ui.horizontal_wrapped(|ui| {
            ui.label(title);
            for &midi in pads {
                let piece = percussion_piece(midi);
                if Button::new(format!("{} ({midi})", piece.name)).enabled(drum_track).show(ui).clicked() {
                    entered = Some(midi);
                }
            }
        });
    }
    match entered {
        Some(midi) => {
            doc.editor_mut().set_midi_note_on_cursor(midi);
            Outcome { edited: true, track: None }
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
        d.editor_mut().set_midi_note_on_cursor(38);
        let beat = &d.score().tracks[1].bars[0].voices[0].beats[0];
        assert_eq!((beat.notes[0].string, beat.notes[0].fret), (1, 38));
    }
}
