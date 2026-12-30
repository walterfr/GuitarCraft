//! The open files: the one on the screen is [`State::open`], the others wait in the order of their tabs, each with the mix, the
//! loop, the backing track and the playhead it was left with.

use crate::panels::Mix;
use crate::score_view::ScoreView;
use crate::transport::ScoreState;
use crate::{Open, State};
use guitarcraft_engine::Document;
use std::path::{Path, PathBuf};

/// What a file in the background keeps of the player and the track bar.
pub struct Kept {
    mix: Mix,
    playback: ScoreState,
}

/// Whether both paths are the same file.
fn same_file(a: &Path, b: &Path) -> bool {
    a == b || a.canonicalize().is_ok_and(|a| b.canonicalize().is_ok_and(|b| a == b))
}

impl State {
    /// Every open file, in the order of the tabs.
    pub(crate) fn documents(&self) -> impl Iterator<Item = &Open> {
        self.before.iter().chain(&self.open).chain(&self.after)
    }

    /// The tab of the file at `path`, if it is open.
    pub(crate) fn tab_of(&self, path: &Path) -> Option<u64> {
        self.documents().find(|o| o.path.as_deref().is_some_and(|p| same_file(p, path))).map(|o| o.id)
    }

    /// Opens a tab after the others and shows it.
    pub(crate) fn add_tab(&mut self, name: String, path: Option<PathBuf>, mut doc: Document) {
        if let Some(open) = &self.open {
            doc.share_clipboard(&open.doc);
        }
        self.last_id += 1;
        let view = ScoreView::new(doc.score(), 0);
        let open = Open { id: self.last_id, name, path, doc, track: 0, view, discard: false, kept: None };
        let mut all = self.take_tabs();
        all.push(open);
        let last = all.len() - 1;
        self.place_tabs(all, last);
    }

    /// Shows the tab `id`; false when there is none.
    pub(crate) fn show_tab(&mut self, id: u64) -> bool {
        let Some(at) = self.documents().position(|o| o.id == id) else { return false };
        if at != self.before.len() || self.open.is_none() {
            let all = self.take_tabs();
            self.place_tabs(all, at);
        }
        true
    }

    /// Shows the next tab or the one before, going round at the ends.
    pub(crate) fn step_tab(&mut self, forward: bool) {
        let ids: Vec<u64> = self.documents().map(|o| o.id).collect();
        let step = if forward { 1 } else { ids.len().saturating_sub(1) };
        if let Some(id) = ids.get((self.before.len() + step) % ids.len().max(1)) {
            self.show_tab(*id);
        }
    }

    /// Closes the tab `id` with whatever was not saved. The tab after it, or else the one before, takes its place.
    pub(crate) fn close_tab(&mut self, id: u64) {
        let Some(at) = self.documents().position(|o| o.id == id) else { return };
        let shown = self.before.len();
        let mut all = self.take_tabs();
        all.remove(at);
        let next = if at < shown { shown - 1 } else { shown.min(all.len().saturating_sub(1)) };
        self.place_tabs(all, next);
        if self.open.is_none() {
            // The panels draw a score, and would start a new one; they come back with the next.
            (self.commands.panel_open, self.docks.inspector, self.panels_seen) = (false, false, None);
            self.docks.close_dock();
        }
    }

    /// All tabs in order, the shown one with what it keeps in the background.
    fn take_tabs(&mut self) -> Vec<Open> {
        let mut all = std::mem::take(&mut self.before);
        if let Some(mut open) = self.open.take() {
            for other in all.iter_mut().chain(&mut self.after) {
                other.doc.share_clipboard(&open.doc);
            }
            open.kept = Some(Kept { mix: std::mem::take(&mut self.docks.mix), playback: self.transport.take_score_state() });
            all.push(open);
        }
        all.append(&mut self.after);
        all
    }

    /// Lays the tabs out again and shows the one at `at`.
    fn place_tabs(&mut self, mut all: Vec<Open>, at: usize) {
        self.after = all.split_off((at + 1).min(all.len()));
        self.open = all.pop();
        self.before = all;
        if let Some(kept) = self.open.as_mut().and_then(|open| open.kept.take()) {
            self.docks.mix = kept.mix;
            self.transport.set_score_state(kept.playback);
        }
        self.played_at = None;
        self.problem = None;
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use guitarcraft_edit::ScoreEditor;

    fn add(state: &mut State, name: &str) -> u64 {
        state.add_tab(name.to_owned(), None, Document::new(ScoreEditor::blank_score(name, 120, 4)));
        state.last_id
    }

    fn names(state: &State) -> Vec<&str> {
        state.documents().map(|o| o.name.as_str()).collect()
    }

    fn shown(state: &State) -> Option<&str> {
        state.open.as_ref().map(|o| o.name.as_str())
    }

    #[test]
    fn each_tab_keeps_its_mix_its_loop_and_its_edits() {
        let mut state = State::default();
        let a = add(&mut state, "a");
        state.docks.mix.rows(1)[0].muted = true;
        state.transport.set_loop(Some((1, 2)));
        state.open.as_mut().expect("open").doc.editor_mut().set_fret(5);
        let b = add(&mut state, "b");
        assert_eq!((names(&state), shown(&state)), (vec!["a", "b"], Some("b")));
        assert!(state.docks.mix_state().muted_tracks.is_empty() && state.transport.settings.loop_bars.is_none(), "a new tab starts afresh");
        assert!(state.show_tab(a));
        assert!(state.docks.mix_state().muted_tracks.contains(&0) && state.transport.settings.loop_bars == Some((1, 2)));
        assert!(state.open.as_ref().is_some_and(|o| o.doc.is_dirty()));
        assert_eq!(names(&state), ["a", "b"], "showing a tab leaves the order");
        assert!(state.show_tab(b) && !state.show_tab(99));
    }

    #[test]
    fn closing_a_tab_shows_its_neighbour_and_stepping_goes_round() {
        let mut state = State::default();
        let [a, b, c] = ["a", "b", "c"].map(|name| add(&mut state, name));
        state.step_tab(true);
        assert_eq!(shown(&state), Some("a"));
        state.step_tab(false);
        assert_eq!(shown(&state), Some("c"));
        state.close_tab(a);
        assert_eq!((names(&state), shown(&state)), (vec!["b", "c"], Some("c")), "closing another tab leaves this one shown");
        state.close_tab(c);
        assert_eq!(shown(&state), Some("b"));
        state.close_tab(b);
        assert!(state.open.is_none() && names(&state).is_empty());
        state.step_tab(true);
    }
}
