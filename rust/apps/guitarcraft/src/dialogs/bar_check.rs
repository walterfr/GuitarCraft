//! Bar duration check: the bars whose beats do not fill the time signature, with the two ways to fix them.

use super::{Action, Body, Btn};
use craft_ui::buttons::Button;
use craft_ui::contract::Show as _;
use egui::Ui;
use guitarcraft_edit::{BarDurationIssue, check_bar_durations};

/// Ticks in a beat, as the sequencer counts them.
const PPQ: i64 = 960;
use guitarcraft_engine::Document;
use serde_json::json;

struct BarCheck {
    issues: Vec<BarDurationIssue>,
}

pub fn open(doc: &Document) -> Box<dyn Body> {
    Box::new(BarCheck { issues: check_bar_durations(doc.score(), None) })
}

/// Ticks as beats with up to two decimals, signed: `+0.5`, `-1`.
fn beats(ticks: i64) -> String {
    let hundredths = (ticks * 100 + ticks.signum() * PPQ / 2) / PPQ;
    let (whole, rem) = (hundredths.abs() / 100, hundredths.abs() % 100);
    let sign = if hundredths < 0 { "-" } else { "" };
    match rem {
        0 => format!("{sign}{whole}"),
        r if r % 10 == 0 => format!("{sign}{whole}.{}", r / 10),
        r => format!("{sign}{whole}.{r:02}"),
    }
}

impl Body for BarCheck {
    fn title(&self) -> &'static str {
        "Bar check"
    }

    fn buttons(&self) -> Vec<Btn> {
        let fix = !self.issues.is_empty();
        vec![Btn::other("Complete or trim with rests").enabled(fix), Btn::other("Rearrange current track").enabled(fix), Btn::cancel("Close")]
    }

    fn ui(&mut self, ui: &mut Ui, now: &mut Vec<Action>) {
        ui.set_min_width(420.0);
        if self.issues.is_empty() {
            ui.label("Every bar has the exact length of its time signature.");
            return;
        }
        ui.label(format!("{} bars with the wrong length. Choose one to go to it.", self.issues.len()));
        egui::ScrollArea::vertical().max_height(300.0).show(ui, |ui| {
            for issue in &self.issues {
                let diff = issue.actual_ticks - issue.expected_ticks;
                let sign = if diff > 0 { "+" } else { "" };
                let kind = if diff > 0 { "too long" } else { "too short" };
                let label = format!(
                    "Track {} · Bar {} · Voice {}: {} of {} beats ({sign}{} beats, {kind})",
                    issue.track_index + 1,
                    issue.bar_index + 1,
                    issue.voice_index + 1,
                    beats(issue.actual_ticks),
                    beats(issue.expected_ticks),
                    beats(diff)
                );
                if Button::new(label).show(ui).clicked() {
                    now.push(Action::Run("navigate.select_track", json!({ "track": issue.track_index + 1 })));
                    now.push(Action::Run("navigate.go_to", json!({ "bar": issue.bar_index + 1 })));
                }
            }
        });
    }

    fn answer(&self, picked: usize) -> Vec<Action> {
        match picked {
            0 => vec![Action::Run("bar.complete_rests", json!({ "all_tracks": true }))],
            1 => vec![Action::Run("bar.arrange", json!({}))],
            _ => Vec::new(),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use guitarcraft_engine::{Document, is_enabled};

    #[test]
    fn beat_counts_read_as_beats() {
        assert_eq!((beats(PPQ), beats(PPQ / 2), beats(-PPQ / 4), beats(0)), ("1".into(), "0.5".into(), "-0.25".into(), "0".into()));
    }

    #[test]
    fn the_fix_is_one_undoable_command() {
        let mut doc = Document::new(guitarcraft_edit::ScoreEditor::blank_score("t", 120, 2));
        let _ = doc.editor_mut().delete_beat();
        let broken = check_bar_durations(doc.score(), None);
        assert!(!broken.is_empty(), "deleting the only beat of bar 1 leaves it short");
        let body = BarCheck { issues: broken };
        for action in body.answer(0) {
            let Action::Run(id, args) = action else { continue };
            guitarcraft_engine::run(&mut doc, id, &args).unwrap();
        }
        assert!(check_bar_durations(doc.score(), None).is_empty());
        assert!(is_enabled(&doc, "edit.undo"));
        guitarcraft_engine::run(&mut doc, "edit.undo", &json!({})).unwrap();
        assert!(!check_bar_durations(doc.score(), None).is_empty());
    }
}
