//! The modal dialogs of the editor. Each one is a [`Body`]: what it shows, and the engine commands its buttons stand for. One host type,
//! [`Modal`], runs any body on the window's dialog host, so Enter confirms, Esc cancels and Tab walks every field.
//!
//! Wiring: [`open`] asks for a dialog; the window's body calls [`show`] each pass, which opens what was asked, collects what the dialogs
//! answered and runs it through the engine commands (so every change is one undo step). Nothing here edits the score directly.

mod automation;
mod bar_check;
mod bend;
mod chord_library;
mod curve;
mod grace;
mod lyrics;
mod scale_finder;
mod sections;
mod soundfont;
mod whammy;

use crate::i18n::{tr, tr_fmt};
use crate::panels::labelled;
use craft_ui::choice::Checkbox;
use craft_ui::contract::{Bind, BodyCx, FieldLayout, Props as _, Show as _, ShowContainer as _};
use craft_ui::dialog::{Dialog, DialogId, DialogResult, DialogStack, StackDialog, dialog_id};
use craft_ui::runtime::focus::Initial;
use craft_ui::sections::{DialogRole, FooterButton};
use craft_ui::shell::ShellDialogsCx as _;
use craft_ui::text::{NumberField, TextField};
use egui::Ui;
use guitarcraft_engine::{Document, run};
use guitarcraft_model::{Beat, Note};
use serde_json::Value;
use std::sync::{Arc, Mutex, PoisonError};

/// Which dialog to open.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Open {
    /// Bar duration check, rest fix and bar arranger (F4).
    BarCheck,
    ScaleFinder,
    ChordLibrary,
    BendCurve,
    WhammyBar,
    /// Grace note (Ctrl+G).
    GraceNote,
    /// Tempo, volume and pan change at the cursor beat.
    Automation,
    /// Section list with jump and marker editor.
    Sections,
    /// Lyrics of the current track (Ctrl+L).
    Lyrics,
    SoundFontGuide,
}

impl Open {
    /// Every dialog, for a menu or a command palette.
    pub const ALL: [Open; 10] = [
        Open::BarCheck,
        Open::ScaleFinder,
        Open::ChordLibrary,
        Open::BendCurve,
        Open::WhammyBar,
        Open::GraceNote,
        Open::Automation,
        Open::Sections,
        Open::Lyrics,
        Open::SoundFontGuide,
    ];

    pub fn label(self) -> &'static str {
        match self {
            Open::BarCheck => "Bar check",
            Open::ScaleFinder => "Scale finder",
            Open::ChordLibrary => "Chord library",
            Open::BendCurve => "Bend curve",
            Open::WhammyBar => "Whammy bar",
            Open::GraceNote => "Grace note",
            Open::Automation => "Tempo and mix change",
            Open::Sections => "Sections",
            Open::Lyrics => "Lyrics",
            Open::SoundFontGuide => "SoundFont",
        }
    }
}

/// What a dialog asks the app to do.
#[derive(Clone, Debug, PartialEq)]
pub enum Action {
    /// An engine command with its arguments.
    Run(&'static str, Value),
    /// The SoundFont dialog asks for the file picker (the app owns it).
    SoundFont(SoundFontRequest),
}

/// What the SoundFont dialog wants from the app.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SoundFontRequest {
    /// Show the file picker for a `.sf2` file.
    Choose,
    /// Forget the chosen file and use the built-in sound.
    UseDefault,
}

/// A footer button.
pub struct Btn {
    pub label: String,
    pub role: DialogRole,
    pub enabled: bool,
}

impl Btn {
    pub fn accept(label: String) -> Self {
        Btn { label, role: DialogRole::Accept, enabled: true }
    }

    pub fn cancel(label: String) -> Self {
        Btn { label, role: DialogRole::Cancel, enabled: true }
    }

    pub fn other(label: String) -> Self {
        Btn { label, role: DialogRole::Other, enabled: true }
    }

    #[must_use]
    pub fn enabled(mut self, on: bool) -> Self {
        self.enabled = on;
        self
    }
}

/// One dialog's content. It reads a snapshot of the score taken when it opened and never touches the document.
pub trait Body: Send {
    fn title(&self) -> String;

    /// The footer buttons, in the order [`answer`](Body::answer) counts them. The first accepting one answers Enter.
    fn buttons(&self) -> Vec<Btn> {
        vec![Btn::accept(tr("OK")), Btn::cancel(tr("Cancel"))]
    }

    /// Draws the dialog; actions pushed to `now` run at once while the dialog stays open (jump to a bar).
    fn ui(&mut self, ui: &mut Ui, now: &mut Vec<Action>);

    /// What the button `picked` (an index into [`buttons`](Body::buttons)) does.
    fn answer(&self, picked: usize) -> Vec<Action>;
}

/// The host entry for any [`Body`].
struct Modal {
    id: DialogId,
    body: Box<dyn Body>,
    open: bool,
    now: Arc<Mutex<Vec<Action>>>,
}

impl StackDialog for Modal {
    type Result = Vec<Action>;

    fn id(&self) -> DialogId {
        self.id
    }

    fn show(&mut self, ui: &mut Ui, _: &DialogStack) -> Option<DialogResult<Vec<Action>>> {
        let buttons = self.body.buttons();
        // With neither a field nor an accepting button to start on, the focus would stay in the window behind.
        let initial = if buttons.iter().any(|b| b.role == DialogRole::Accept) { Initial::FirstField } else { Initial::First };
        let buttons = buttons.into_iter().map(|b| FooterButton::new(b.label, b.role).enabled(b.enabled));
        let mut now = Vec::new();
        let body = &mut self.body;
        let shown = Dialog::new(body.title()).close_on_enter(true).buttons(buttons).initial_focus(initial).opened(Bind::bound(&mut self.open)).show(
            ui,
            |ui, cx| {
                body.ui(ui, &mut now);
                if take_escaped(ui) {
                    cx.request_close();
                }
            },
        );
        if !now.is_empty() {
            self.now.lock().unwrap_or_else(PoisonError::into_inner).append(&mut now);
        }
        shown.closed.map(|_| match shown.picked {
            Some(picked) => DialogResult::Ok(self.body.answer(picked)),
            None => DialogResult::Cancel,
        })
    }
}

/// The dialogs' state: what was asked, what they answered, and what the app tells them.
#[derive(Default)]
pub struct Dialogs {
    asked: Option<Open>,
    now: Arc<Mutex<Vec<Action>>>,
    /// The `.sf2` path in use, shown by the SoundFont dialog; the app keeps it up to date.
    pub soundfont_path: Option<String>,
    /// Set when the SoundFont dialog asks for the file picker or the default sound; the app takes it and acts.
    pub soundfont_request: Option<SoundFontRequest>,
    /// Whether a dialog is open; its answer goes to the score shown, so the score must stay.
    pub is_open: bool,
}

/// What [`show`] did to the document.
#[derive(Debug, Default, PartialEq, Eq)]
pub struct Outcome {
    /// The score or the cursor changed: redraw the pages.
    pub changed: bool,
    /// Why something could not open or run.
    pub problem: Option<String>,
    /// A dialog closed: the focus goes back to the score, unless another control had it.
    pub closed: bool,
}

/// Asks for a dialog; the next [`show`] opens it.
pub fn open(dialogs: &mut Dialogs, kind: Open) {
    dialogs.asked = Some(kind);
}

fn build(kind: Open, doc: &Document, dialogs: &Dialogs) -> Result<Box<dyn Body>, String> {
    match kind {
        Open::BarCheck => Ok(bar_check::open(doc)),
        Open::ScaleFinder => Ok(scale_finder::open(doc)),
        Open::ChordLibrary => chord_library::open(doc),
        Open::BendCurve => bend::open(doc),
        Open::WhammyBar => whammy::open(doc),
        Open::GraceNote => grace::open(doc),
        Open::Automation => automation::open(doc),
        Open::Sections => Ok(sections::open(doc)),
        Open::Lyrics => lyrics::open(doc),
        Open::SoundFontGuide => Ok(soundfont::open(dialogs.soundfont_path.clone())),
    }
}

/// Runs one pass of the dialogs: opens the one asked for, then applies what the open ones answered to `doc`. Call it from the window's body.
pub fn show(cx: &BodyCx<'_>, dialogs: &mut Dialogs, mut doc: Option<&mut Document>) -> Outcome {
    let mut outcome = Outcome::default();
    let Some(host) = cx.dialogs() else { return outcome };
    let opened = match (dialogs.asked.take(), &doc) {
        (Some(kind), Some(doc)) => match build(kind, doc, dialogs) {
            Ok(body) => Some(body),
            Err(problem) => {
                outcome.problem = Some(problem);
                None
            }
        },
        (Some(_), None) => {
            outcome.problem = Some("Open a score first".to_owned());
            None
        }
        (None, _) => None,
    };
    let now = Arc::clone(&dialogs.now);
    let answered = host.with(|host| {
        if let Some(body) = opened {
            // The host keeps one dialog of a type, so opening another replaces the first.
            host.open(Modal { id: dialog_id("guitarcraft.dialog"), body, open: true, now: Arc::clone(&now) });
        }
        let answered = host.take::<Modal>();
        dialogs.is_open = host.shows_modal();
        answered
    });
    outcome.closed = answered.is_some();
    let mut actions: Vec<Action> = std::mem::take(&mut *now.lock().unwrap_or_else(PoisonError::into_inner));
    actions.extend(answered.and_then(DialogResult::ok).unwrap_or_default());
    for action in actions {
        match action {
            Action::SoundFont(request) => dialogs.soundfont_request = Some(request),
            Action::Run(id, args) => {
                let Some(doc) = doc.as_deref_mut() else { continue };
                match run(doc, id, &args) {
                    Ok(()) => outcome.changed = true,
                    Err(problem) => outcome.problem = Some(problem),
                }
            }
        }
    }
    outcome
}

/// Whether the cursor stands on a note, and which.
pub(crate) fn note_under_cursor(doc: &Document) -> Option<&Note> {
    let string = doc.editor().cursor().string;
    beat_under_cursor(doc)?.notes.iter().find(|n| n.string == string)
}

pub(crate) fn beat_under_cursor(doc: &Document) -> Option<&Beat> {
    let c = doc.editor().cursor();
    doc.score().tracks.get(c.track_index)?.bars.get(c.bar_index)?.voices.get(c.voice_index)?.beats.get(c.beat_index)
}

/// `text` with its decimal point written the way the interface language writes it (`0.5` or `0,5`).
pub(crate) fn decimal(text: &str) -> String {
    match text.split_once('.') {
        Some((whole, frac)) => tr_fmt("{whole}.{frac}", &[("whole", whole), ("frac", frac)]),
        None => text.to_owned(),
    }
}

/// Set in the pass Escape is pressed on an egui control of a dialog.
fn escaped_key() -> egui::Id {
    egui::Id::unique("guitarcraft.dialog.escaped")
}

/// Lets Escape on this egui control close the dialog; by itself egui only drops the focus, and the dialog leaves the key to it.
pub(crate) fn escape_closes(control: &egui::Response) {
    if (control.has_focus() || control.lost_focus()) && control.ctx.input(|i| i.key_pressed(egui::Key::Escape)) {
        control.ctx.data_mut(|d| d.insert_temp(escaped_key(), true));
    }
}

/// Whether [`escape_closes`] saw an Escape in this pass.
pub(crate) fn take_escaped(ui: &Ui) -> bool {
    ui.data_mut(|d| d.remove_temp::<bool>(escaped_key())).is_some()
}

/// One choice of a row.
pub(crate) fn choice<T: PartialEq>(ui: &mut Ui, current: &mut T, value: T, label: String) {
    escape_closes(&ui.selectable_value(current, value, label));
}

/// A whole-number field named `label`, kept in `min..=max`.
pub(crate) fn int_field(ui: &mut Ui, label: &str, value: &mut i32, min: i32, max: i32) {
    let mut shown = Some(f64::from(*value));
    labelled(ui, label.to_owned(), FieldLayout::Beside, |ui| {
        NumberField::new(label.to_owned(), Bind::bound(&mut shown)).range(f64::from(min)..=f64::from(max)).show(ui)
    });
    if let Some(v) = shown {
        *value = (v.round() as i32).clamp(min, max);
    }
}

pub(crate) fn text_field(ui: &mut Ui, label: &str, value: &mut String) {
    labelled(ui, label.to_owned(), FieldLayout::Above, |ui| TextField::new(label.to_owned(), Bind::bound(value)).show(ui));
}

pub(crate) fn check(ui: &mut Ui, label: &str, value: &mut bool) {
    Checkbox::new(Bind::bound(value)).label(label.to_owned()).show(ui);
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::i18n::{LanguageChoice, tr_for};
    use guitarcraft_model::theory::SCALES;
    use guitarcraft_tuner::PRESETS as TUNINGS;

    /// Texts that reach `tr` through a variable or a table, which the catalog coverage test cannot see.
    fn table_texts() -> Vec<&'static str> {
        let mut texts: Vec<&'static str> = Open::ALL.iter().map(|o| o.label()).collect();
        texts.extend(bend::PRESETS.iter().chain(whammy::PRESETS).map(|(name, _)| *name));
        texts.extend(chord_library::ROOTS.iter().filter(|r| r.len() > 1));
        texts.extend(SCALES.iter().map(|s| s.name));
        texts.extend(TUNINGS.iter().map(|t| t.name));
        texts
    }

    #[test]
    fn every_table_text_has_a_catalog_row() {
        let (rows, problems) = craft_i18n::catalog::parse(include_str!("../../i18n/pt-BR.tsv"), craft_i18n::plural_forms("pt-BR"));
        assert!(problems.is_empty(), "{problems:?}");
        let missing: Vec<_> = table_texts().into_iter().filter(|t| !rows.iter().any(|r| r.context.is_empty() && r.source == *t)).collect();
        assert!(missing.is_empty(), "no pt-BR row for {missing:?}");
        // Words that differ between the languages really come out translated.
        assert_eq!(tr_for(LanguageChoice::PtBr, "Dorian"), "Dórico");
        assert_eq!(tr_for(LanguageChoice::En, "Dorian"), "Dorian");
    }

    #[test]
    fn decimals_follow_the_language() {
        crate::i18n::set_thread_language(Some(LanguageChoice::PtBr));
        assert_eq!((decimal("-0.25"), decimal("3")), ("-0,25".to_owned(), "3".to_owned()));
        crate::i18n::set_thread_language(Some(LanguageChoice::En));
        assert_eq!(decimal("-0.25"), "-0.25");
        crate::i18n::set_thread_language(None);
    }
}
