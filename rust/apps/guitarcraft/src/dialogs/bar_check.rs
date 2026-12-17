//! Bar duration check: the bars whose beats do not fill the time signature, with the two ways to fix them.

use super::{Action, Body, Btn, decimal};
use crate::i18n::{tr, tr_fmt};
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
    decimal(&match rem {
        0 => format!("{sign}{whole}"),
        r if r % 10 == 0 => format!("{sign}{whole}.{}", r / 10),
        r => format!("{sign}{whole}.{r:02}"),
    })
}

impl Body for BarCheck {
    fn title(&self) -> String {
        tr("Bar check")
    }

    fn buttons(&self) -> Vec<Btn> {
        let fix = !self.issues.is_empty();
        vec![
            Btn::other(tr("Complete or trim with rests")).enabled(fix),
            Btn::other(tr("Rearrange current track")).enabled(fix),
            Btn::cancel(tr("Close")),
        ]
    }

    fn ui(&mut self, ui: &mut Ui, now: &mut Vec<Action>) {
        ui.set_min_width(420.0);
        if self.issues.is_empty() {
            ui.label(tr("Every bar has the exact length of its time signature."));
            return;
        }
        ui.label(tr_fmt("{count} bars with the wrong length. Choose one to go to it.", &[("count", &self.issues.len().to_string())]));
        egui::ScrollArea::vertical().max_height(300.0).show(ui, |ui| {
            for issue in &self.issues {
                let diff = issue.actual_ticks - issue.expected_ticks;
                let sign = if diff > 0 { "+" } else { "" };
                let kind = if diff > 0 { tr("too long") } else { tr("too short") };
                let (track, bar, voice) =
                    ((issue.track_index + 1).to_string(), (issue.bar_index + 1).to_string(), (issue.voice_index + 1).to_string());
                let (actual, expected, diff) = (beats(issue.actual_ticks), beats(issue.expected_ticks), format!("{sign}{}", beats(diff)));
                let label = tr_fmt(
                    "Track {track} · Bar {bar} · Voice {voice}: {actual} of {expected} beats ({diff} beats, {kind})",
                    &[
                        ("track", &track),
                        ("bar", &bar),
                        ("voice", &voice),
                        ("actual", &actual),
                        ("expected", &expected),
                        ("diff", &diff),
                        ("kind", &kind),
                    ],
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
        crate::i18n::set_thread_language(Some(crate::i18n::LanguageChoice::En));
        assert_eq!((beats(PPQ), beats(PPQ / 2), beats(-PPQ / 4), beats(0)), ("1".into(), "0.5".into(), "-0.25".into(), "0".into()));
    }

    #[test]
    fn beat_counts_use_the_decimal_comma_in_portuguese() {
        crate::i18n::set_thread_language(Some(crate::i18n::LanguageChoice::PtBr));
        assert_eq!((beats(PPQ / 2), beats(-PPQ / 4), beats(PPQ)), ("0,5".to_owned(), "-0,25".to_owned(), "1".to_owned()));
        crate::i18n::set_thread_language(None);
    }

    #[test]
    fn the_fix_is_one_undoable_command() {
        let mut doc = Document::new(guitarcraft_edit::ScoreEditor::blank_score("t", 120, 2));
        doc.editor_mut().delete_beat();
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
