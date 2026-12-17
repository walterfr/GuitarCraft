//! SoundFont guide: what a `.sf2` file is, which one is in use, and the two actions the app performs (the picker is the app's).

use super::{Action, Body, Btn, SoundFontRequest};
use crate::i18n::{tr, tr_fmt};
use egui::Ui;

struct SoundFont {
    path: Option<String>,
}

pub fn open(path: Option<String>) -> Box<dyn Body> {
    Box::new(SoundFont { path })
}

impl Body for SoundFont {
    fn title(&self) -> String {
        tr("SoundFont (.sf2)")
    }

    fn buttons(&self) -> Vec<Btn> {
        vec![Btn::accept(tr("Choose .sf2 file…")), Btn::other(tr("Use built-in sound")).enabled(self.path.is_some()), Btn::cancel(tr("Close"))]
    }

    fn ui(&mut self, ui: &mut Ui, _: &mut Vec<Action>) {
        ui.set_max_width(460.0);
        ui.label(match &self.path {
            Some(path) => tr_fmt("In use: {path}", &[("path", path)]),
            None => tr("In use: the built-in sound"),
        });
        ui.label(tr(
            "A SoundFont is a file of recorded instruments. Download a free General MIDI .sf2 with a licence that allows it, choose it here, and the playback uses it. The choice is remembered.",
        ));
    }

    fn answer(&self, picked: usize) -> Vec<Action> {
        match picked {
            0 => vec![Action::SoundFont(SoundFontRequest::Choose)],
            1 => vec![Action::SoundFont(SoundFontRequest::UseDefault)],
            _ => Vec::new(),
        }
    }
}
