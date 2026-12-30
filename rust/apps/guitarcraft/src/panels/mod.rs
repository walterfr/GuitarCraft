//! The side and bottom panels: the inspector on the end side, and a bottom dock of fretboard, piano, drum pads and tracks.

mod drums;
mod fretboard;
mod global_view;
mod inspector;
mod mixer;
mod piano;

use crate::score_view::ScoreView;
use craft_ui::buttons::{Button, ToggleButton};
use craft_ui::choice::Checkbox;
use craft_ui::contract::{Bind, FieldLayout, Props as _, Show as _, ShowContainer as _, Sizing};
use craft_ui::form::Field;
use craft_ui::text::{NumberField, TextField};
use egui::{Key, Ui};
use guitarcraft_engine::Document;
use guitarcraft_playback::TrackMixState;
use std::ops::RangeInclusive;

pub use inspector::{note_name, show as show_inspector};
pub use mixer::Mix;

/// Brand amber, for what is under the cursor; the text on it is [`INK`].
pub(crate) const AMBER: egui::Color32 = egui::Color32::from_rgb(0xE8, 0xA2, 0x3A);
/// Brand ink.
pub(crate) const INK: egui::Color32 = egui::Color32::from_rgb(0x0B, 0x0B, 0x0C);

/// Brand paper.
pub(crate) const PAPER: egui::Color32 = egui::Color32::from_rgb(0xEF, 0xE9, 0xDC);

fn luminance(c: egui::Color32) -> f64 {
    let lin = |v: u8| {
        let v = f64::from(v) / 255.0;
        if v <= 0.03928 { v / 12.92 } else { ((v + 0.055) / 1.055).powf(2.4) }
    };
    0.2126 * lin(c.r()) + 0.7152 * lin(c.g()) + 0.0722 * lin(c.b())
}

/// The WCAG contrast ratio of two colours.
pub(crate) fn contrast(a: egui::Color32, b: egui::Color32) -> f64 {
    let (a, b) = (luminance(a), luminance(b));
    (a.max(b) + 0.05) / (a.min(b) + 0.05)
}

/// What an instrument page leaves for the tracks under it: the header and a few rows, which scroll.
const TRACKS_ROOM: f32 = 110.0;

/// The pages of the bottom dock.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum DockTab {
    Fretboard,
    Piano,
    Drums,
    Tracks,
}

impl DockTab {
    pub const ALL: [DockTab; 4] = [DockTab::Fretboard, DockTab::Piano, DockTab::Drums, DockTab::Tracks];

    fn label(self) -> &'static str {
        match self {
            DockTab::Fretboard => "Fretboard",
            DockTab::Piano => "Piano",
            DockTab::Drums => "Drum pads",
            DockTab::Tracks => "Tracks",
        }
    }
}

/// What a panel did to the app this frame.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Outcome {
    /// The score changed: the page view must be drawn again.
    pub edited: bool,
    /// Only the effects of a track changed: a playing score takes them without stopping.
    pub effects: bool,
    /// Show this track.
    pub track: Option<usize>,
}

impl Outcome {
    fn edited() -> Self {
        Self { edited: true, ..Self::default() }
    }

    fn merge(self, other: Self) -> Self {
        Self { edited: self.edited || other.edited, effects: self.effects || other.effects, track: other.track.or(self.track) }
    }
}

/// The scale the fretboard marks, by catalog index and root pitch class.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ScaleOverlay {
    pub root: i32,
    pub scale: usize,
}

/// Which panels are open and the state they keep between frames.
#[derive(Default)]
pub struct Docks {
    /// The inspector on the end side (F5 / F6).
    pub inspector: bool,
    /// The instrument page of the bottom dock: fretboard, piano or drum pads.
    pub dock: Option<DockTab>,
    /// The tracks page, under the instrument.
    pub tracks_open: bool,
    pub mix: Mix,
    fret: fretboard::State,
    tracks: global_view::State,
    mix_changed: bool,
}

impl Docks {
    /// F5 / F6 toggle the inspector, F9 the fretboard and F8 the tracks (a key on an open page closes it).
    pub fn handle_keys(&mut self, ui: &Ui) {
        let pressed = |key| ui.input(|i| i.key_pressed(key));
        if pressed(Key::F5) || pressed(Key::F6) {
            self.inspector = !self.inspector;
        }
        if pressed(Key::F9) {
            self.toggle(DockTab::Fretboard);
        }
        if pressed(Key::F8) {
            self.toggle(DockTab::Tracks);
        }
    }

    pub fn toggle(&mut self, tab: DockTab) {
        if tab == DockTab::Tracks {
            self.tracks_open = !self.tracks_open;
        } else {
            self.dock = if self.dock == Some(tab) { None } else { Some(tab) };
        }
    }

    pub fn is_open(&self, tab: DockTab) -> bool {
        if tab == DockTab::Tracks { self.tracks_open } else { self.dock == Some(tab) }
    }

    /// Whether the bottom dock shows any page.
    pub fn dock_open(&self) -> bool {
        self.dock.is_some() || self.tracks_open
    }

    pub fn close_dock(&mut self) {
        (self.dock, self.tracks_open) = (None, false);
    }

    /// The mix of every track as the player takes it.
    pub fn mix_state(&self) -> TrackMixState {
        self.mix.state()
    }

    /// Whether the mix changed since the last call, so the player needs the new mix.
    pub fn take_mix_changed(&mut self) -> bool {
        std::mem::take(&mut self.mix_changed)
    }

    /// The bottom dock: a tab row, the instrument page and the tracks page, which marks the playback's bar and the looped bars.
    /// The instrument shows the notes `sounding` as (string, fret), or those under the cursor when nothing plays.
    pub fn show_dock(
        &mut self,
        ui: &mut Ui,
        doc: &mut Document,
        view: &mut ScoreView,
        (playback_bar, sounding): (Option<i32>, Option<Vec<(i32, i32)>>),
        loop_bars: Option<(i32, i32)>,
    ) -> Outcome {
        self.mix.sync(doc.score().tracks.len());
        let mut out = Outcome::default();
        // The tracks alone need no row of tabs: the toolbar has one button for each page.
        if self.dock.is_some() {
            ui.horizontal(|ui| {
                for tab in DockTab::ALL {
                    let mut on = self.is_open(tab);
                    ToggleButton::new(crate::i18n::tr(tab.label()), Bind::bound(&mut on)).id_salt(("dock-tab", tab.label())).show(ui);
                    if on != self.is_open(tab) {
                        self.toggle(tab);
                    }
                }
                if Button::new(crate::i18n::tr("Close dock")).show(ui).clicked() {
                    self.close_dock();
                }
            });
            ui.separator();
        }
        if let Some(page) = self.dock {
            let room = ui.available_height() - if self.tracks_open { TRACKS_ROOM } else { 0.0 };
            let done = ui.scope(|ui| {
                ui.set_max_height(room.max(0.0));
                match page {
                    DockTab::Fretboard => fretboard::show(ui, doc, &mut self.fret, sounding),
                    DockTab::Piano => piano::show(ui, doc, sounding),
                    DockTab::Drums => drums::show(ui, doc, sounding),
                    DockTab::Tracks => Outcome::default(),
                }
            });
            out = out.merge(done.inner);
        }
        if self.tracks_open {
            if self.dock.is_some() {
                ui.separator();
            }
            let (done, mixed) = global_view::show(ui, (doc, view), &mut self.mix, &mut self.tracks, (playback_bar, loop_bars));
            self.mix_changed |= mixed;
            out = out.merge(done);
        }
        out
    }
}

/// The (string, fret) of every note on the cursor's beat.
pub(crate) fn cursor_notes(doc: &Document) -> Vec<(i32, i32)> {
    let c = doc.editor().cursor();
    let beat = doc
        .score()
        .tracks
        .get(c.track_index)
        .and_then(|t| t.bars.get(c.bar_index))
        .and_then(|b| b.voices.get(c.voice_index))
        .and_then(|v| v.beats.get(c.beat_index));
    beat.map_or_else(Vec::new, |b| b.notes.iter().map(|n| (n.string, n.fret)).collect())
}

/// Shows `control` with its name visible beside or above it; the row is only as wide as both, so more can follow it.
pub(crate) fn labelled<R>(ui: &mut Ui, name: String, layout: FieldLayout, mut control: impl FnMut(&mut Ui) -> R) {
    Field::new(name).layout(layout).sizing(Sizing::Content).show(ui, |ui, _| control(ui));
}

/// A whole-number field with a label; the new value when the user committed a different one.
pub(crate) fn number(ui: &mut Ui, label: &str, value: i32, range: RangeInclusive<i32>) -> Option<i32> {
    let mut v = Some(f64::from(value));
    let name = crate::i18n::tr(label);
    labelled(ui, name.clone(), FieldLayout::Beside, |ui| {
        NumberField::new(name.clone(), Bind::bound(&mut v).policy(craft_behavior::value::EditPolicy::OnCommit))
            .range(f64::from(*range.start())..=f64::from(*range.end()))
            .step(1.0)
            .show(ui)
    });
    let new = v?.round() as i32;
    (new != value && range.contains(&new)).then_some(new)
}

/// A text field with a label; the new text once the user committed a different one.
pub(crate) fn text(ui: &mut Ui, label: &str, value: &str) -> Option<String> {
    let mut v = value.to_owned();
    let name = crate::i18n::tr(label);
    labelled(ui, name.clone(), FieldLayout::Above, |ui| {
        TextField::new(name.clone(), Bind::bound(&mut v).policy(craft_behavior::value::EditPolicy::OnCommit)).show(ui)
    });
    (v != value).then_some(v)
}

/// A check box; the new state when the user flipped it.
pub(crate) fn check(ui: &mut Ui, label: &str, value: bool) -> Option<bool> {
    let mut v = value;
    Checkbox::new(Bind::bound(&mut v)).label(crate::i18n::tr(label)).show(ui);
    (v != value).then_some(v)
}

/// A toggle button; the new state when the user flipped it.
pub(crate) fn toggle(ui: &mut Ui, label: &str, salt: impl std::hash::Hash + std::fmt::Debug, value: bool) -> Option<bool> {
    let mut v = value;
    ToggleButton::new(crate::i18n::tr(label), Bind::bound(&mut v)).id_salt(salt).show(ui);
    (v != value).then_some(v)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The colours the panels and curve editor paint with, on both themes. The app's own theme is applied by the shell, so egui's two
    /// stock palettes stand in for it here: this guards the pairs we choose (amber/ink) and the roles we pick (text vs weak text).
    #[test]
    fn painted_pairs_meet_wcag_contrast_in_both_themes() {
        assert!(contrast(INK, AMBER) >= 4.5, "fret numbers and lit labels on amber");
        for visuals in [egui::Visuals::dark(), egui::Visuals::light()] {
            assert!(contrast(visuals.text_color(), visuals.extreme_bg_color) >= 4.5, "labels, lines and rings use the text colour");
        }
    }

    /// Every English word the panels, palette and score view show reaches `tr` through a variable or a helper, so the
    /// literal check in `i18n.rs` cannot see it: look at every capitalised literal and every name taken from the model.
    #[test]
    fn every_displayed_text_of_the_panels_has_a_pt_br_row() {
        use crate::i18n::{LanguageChoice, tr_for};
        let (rows, problems) = craft_i18n::catalog::parse(include_str!("../../i18n/pt-BR.tsv"), craft_i18n::plural_forms("pt-BR"));
        assert!(problems.is_empty(), "{problems:?}");
        let has_row = |text: &str| rows.iter().any(|r| r.context.is_empty() && r.source == text);
        // Abbreviations (fingers, voices, dynamics, kit codes) have no lower case letters and stay as they are; a new track's
        // name is stored in the score, so it stays English too.
        let same_in_both = ["Track {}"];
        let sources = [
            include_str!("mod.rs"),
            include_str!("drums.rs"),
            include_str!("fretboard.rs"),
            include_str!("global_view.rs"),
            include_str!("inspector.rs"),
            include_str!("mixer.rs"),
            include_str!("piano.rs"),
            include_str!("../edit_palette.rs"),
            include_str!("../score_view.rs"),
        ];
        let mut missing = Vec::new();
        for source in sources {
            let code = source.split("#[cfg(test)]").next().unwrap_or_default();
            for line in code.lines().filter(|l| !l.trim_start().starts_with("//")) {
                for literal in line.split('"').skip(1).step_by(2) {
                    let named = literal.starts_with(|c: char| c.is_ascii_uppercase())
                        && literal.contains(|c: char| c.is_ascii_lowercase())
                        && !literal.contains(['.', '_']);
                    if named && !same_in_both.contains(&literal) && !has_row(literal) {
                        missing.push(literal.to_owned());
                    }
                }
            }
        }
        for scale in guitarcraft_model::theory::SCALES {
            missing.extend((!has_row(scale.name)).then(|| scale.name.to_owned()));
        }
        let tunings = guitarcraft_model::theory::TUNING_PRESETS.iter().map(|(name, _)| *name);
        for name in tunings.chain(guitarcraft_model::theory::GM_INSTRUMENTS.iter().map(|(_, name)| *name)) {
            missing.extend((!has_row(name)).then(|| name.to_owned()));
        }
        for midi in 35..=59 {
            let piece = guitarcraft_notation::percussion_piece(midi);
            if !piece.name.starts_with("Percussion") && !has_row(&piece.name) {
                missing.push(piece.name.to_string());
            }
        }
        missing.sort();
        missing.dedup();
        assert!(missing.is_empty(), "no pt-BR row for: {missing:#?}");
        assert_eq!(tr_for(LanguageChoice::PtBr, "Drum pads"), "Pads de bateria");
    }

    #[test]
    fn toggling_the_open_page_closes_the_dock() {
        let mut docks = Docks::default();
        docks.toggle(DockTab::Fretboard);
        assert_eq!(docks.dock, Some(DockTab::Fretboard));
        docks.toggle(DockTab::Tracks);
        assert!(docks.is_open(DockTab::Fretboard) && docks.is_open(DockTab::Tracks), "the tracks open beside an instrument");
        docks.toggle(DockTab::Piano);
        assert!(!docks.is_open(DockTab::Fretboard) && docks.is_open(DockTab::Tracks), "one instrument at a time");
        docks.toggle(DockTab::Tracks);
        docks.toggle(DockTab::Piano);
        assert!(!docks.dock_open());
    }
}
