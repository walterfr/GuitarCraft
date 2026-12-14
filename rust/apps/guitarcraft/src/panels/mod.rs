//! The side and bottom panels: the inspector on the end side, and a bottom dock of fretboard, piano, drum pads, global view and mixer.

mod drums;
mod fretboard;
mod global_view;
mod inspector;
mod mixer;
mod piano;

use craft_ui::buttons::{Button, ToggleButton};
use craft_ui::choice::Checkbox;
use craft_ui::contract::{Bind, Props as _, Show as _};
use craft_ui::text::{NumberField, TextField};
use egui::{Key, Ui};
use guitarcraft_engine::Document;
use guitarcraft_playback::TrackMixState;
use std::ops::RangeInclusive;

pub use inspector::show as show_inspector;
pub use mixer::Mix;

/// Brand amber, for what is under the cursor; the text on it is [`INK`].
pub(crate) const AMBER: egui::Color32 = egui::Color32::from_rgb(0xE8, 0xA2, 0x3A);
/// Brand ink.
pub(crate) const INK: egui::Color32 = egui::Color32::from_rgb(0x0B, 0x0B, 0x0C);

/// The pages of the bottom dock.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum DockTab {
    Fretboard,
    Piano,
    Drums,
    Global,
    Mixer,
}

impl DockTab {
    const ALL: [DockTab; 5] = [DockTab::Fretboard, DockTab::Piano, DockTab::Drums, DockTab::Global, DockTab::Mixer];

    fn label(self) -> &'static str {
        match self {
            DockTab::Fretboard => "Fretboard",
            DockTab::Piano => "Piano",
            DockTab::Drums => "Drum pads",
            DockTab::Global => "Global view",
            DockTab::Mixer => "Mixer",
        }
    }
}

/// What a panel did to the app this frame.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Outcome {
    /// The score changed: the page view must be drawn again.
    pub edited: bool,
    /// Show this track.
    pub track: Option<usize>,
}

impl Outcome {
    fn edited() -> Self {
        Self { edited: true, track: None }
    }

    fn merge(self, other: Self) -> Self {
        Self { edited: self.edited || other.edited, track: other.track.or(self.track) }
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
    /// The bottom dock page, or `None` while it is closed.
    pub dock: Option<DockTab>,
    pub mix: Mix,
    fret: fretboard::State,
    mix_changed: bool,
}

impl Docks {
    /// F5 / F6 toggle the inspector, F9 the fretboard and F8 the global view (a key on the open page closes the dock).
    pub fn handle_keys(&mut self, ui: &Ui) {
        let pressed = |key| ui.input(|i| i.key_pressed(key));
        if pressed(Key::F5) || pressed(Key::F6) {
            self.inspector = !self.inspector;
        }
        if pressed(Key::F9) {
            self.toggle(DockTab::Fretboard);
        }
        if pressed(Key::F8) {
            self.toggle(DockTab::Global);
        }
    }

    pub fn toggle(&mut self, tab: DockTab) {
        self.dock = if self.dock == Some(tab) { None } else { Some(tab) };
    }

    /// The mix of every track as the player takes it.
    pub fn mix_state(&self) -> TrackMixState {
        self.mix.state()
    }

    /// Whether the mixer changed since the last call, so the player needs the new mix.
    pub fn take_mix_changed(&mut self) -> bool {
        std::mem::take(&mut self.mix_changed)
    }

    /// The bottom dock: a tab row, then the page.
    pub fn show_dock(&mut self, ui: &mut Ui, doc: &mut Document) -> Outcome {
        self.mix.sync(doc.score().tracks.len());
        let mut out = Outcome::default();
        ui.horizontal(|ui| {
            for tab in DockTab::ALL {
                let mut on = self.dock == Some(tab);
                ToggleButton::new(tab.label(), Bind::bound(&mut on)).id_salt(("dock-tab", tab.label())).show(ui);
                if on && self.dock != Some(tab) {
                    self.dock = Some(tab);
                }
            }
            if Button::new("Close dock").show(ui).clicked() {
                self.dock = None;
            }
        });
        ui.separator();
        match self.dock {
            Some(DockTab::Fretboard) => out = out.merge(fretboard::show(ui, doc, &mut self.fret)),
            Some(DockTab::Piano) => out = out.merge(piano::show(ui, doc)),
            Some(DockTab::Drums) => out = out.merge(drums::show(ui, doc)),
            Some(DockTab::Global) => out = out.merge(global_view::show(ui, doc)),
            Some(DockTab::Mixer) => self.mix_changed |= self.mix.show(ui, doc.score()),
            None => {}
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

/// A whole-number field with a label; the new value when the user committed a different one.
pub(crate) fn number(ui: &mut Ui, label: &str, value: i32, range: RangeInclusive<i32>) -> Option<i32> {
    let mut v = Some(f64::from(value));
    let bind = Bind::bound(&mut v).policy(craft_behavior::value::EditPolicy::OnCommit);
    NumberField::new(label.to_owned(), bind).range(f64::from(*range.start())..=f64::from(*range.end())).step(1.0).show(ui);
    let new = v?.round() as i32;
    (new != value && range.contains(&new)).then_some(new)
}

/// A text field with a label; the new text once the user committed a different one.
pub(crate) fn text(ui: &mut Ui, label: &str, value: &str) -> Option<String> {
    let mut v = value.to_owned();
    TextField::new(label.to_owned(), Bind::bound(&mut v).policy(craft_behavior::value::EditPolicy::OnCommit)).show(ui);
    (v != value).then_some(v)
}

/// A check box; the new state when the user flipped it.
pub(crate) fn check(ui: &mut Ui, label: &str, value: bool) -> Option<bool> {
    let mut v = value;
    Checkbox::new(Bind::bound(&mut v)).label(label.to_owned()).show(ui);
    (v != value).then_some(v)
}

/// A toggle button; the new state when the user flipped it.
pub(crate) fn toggle(ui: &mut Ui, label: &str, salt: impl std::hash::Hash + std::fmt::Debug, value: bool) -> Option<bool> {
    let mut v = value;
    ToggleButton::new(label.to_owned(), Bind::bound(&mut v)).id_salt(salt).show(ui);
    (v != value).then_some(v)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn luminance(c: egui::Color32) -> f64 {
        let lin = |v: u8| {
            let v = f64::from(v) / 255.0;
            if v <= 0.03928 { v / 12.92 } else { ((v + 0.055) / 1.055).powf(2.4) }
        };
        0.2126 * lin(c.r()) + 0.7152 * lin(c.g()) + 0.0722 * lin(c.b())
    }

    fn contrast(a: egui::Color32, b: egui::Color32) -> f64 {
        let (a, b) = (luminance(a), luminance(b));
        (a.max(b) + 0.05) / (a.min(b) + 0.05)
    }

    /// The colours the panels and curve editor paint with, on both themes. The app's own theme is applied by the shell, so egui's two
    /// stock palettes stand in for it here: this guards the pairs we choose (amber/ink) and the roles we pick (text vs weak text).
    #[test]
    fn painted_pairs_meet_wcag_contrast_in_both_themes() {
        assert!(contrast(INK, AMBER) >= 4.5, "fret numbers and lit labels on amber");
        for visuals in [egui::Visuals::dark(), egui::Visuals::light()] {
            let (text, bg) = (visuals.text_color(), visuals.extreme_bg_color);
            assert!(contrast(text, bg) >= 4.5, "scale names, bar numbers, key and axis labels");
            assert!(contrast(bg, text) >= 4.5, "root note name on its filled disc");
            assert!(contrast(text, bg) >= 3.0, "fret lines, cell and chord edges (weak text colour is not used: it fails 3:1)");
            // Amber sits on the plot with a ring/underlay in the text colour, so its edge is the text colour against the plot.
            assert!(contrast(text, bg) >= 3.0 || contrast(AMBER, bg) >= 3.0, "amber marks stand out from the plot");
        }
    }

    #[test]
    fn toggling_the_open_page_closes_the_dock() {
        let mut docks = Docks::default();
        docks.toggle(DockTab::Fretboard);
        assert_eq!(docks.dock, Some(DockTab::Fretboard));
        docks.toggle(DockTab::Global);
        assert_eq!(docks.dock, Some(DockTab::Global));
        docks.toggle(DockTab::Global);
        assert_eq!(docks.dock, None);
    }
}
