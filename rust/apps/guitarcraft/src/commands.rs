//! Editing from the keyboard, the menus and the command palette, all through the engine's command registry.

use crate::dialogs;
use crate::i18n::{tr, tr_fmt, tr_message};
use crate::keymap::{self, KeyAction};
use craft_ui::contract::{Bind, Props as _, Show as _, ShowContainer as _};
use craft_ui::dialog::Dialog;
use craft_ui::menu::{HelpEntry, MenuBar, MenuItem, MenuTitle, SearchIndex, SearchWords, Synonyms};
use craft_ui::patterns::panels::{CommandPalette, PaletteOutput};
use craft_ui::runtime::access::{Politeness, announce};
use craft_ui::runtime::commands::CommandRef;
use craft_ui::runtime::env::{Env, WordTemplate};
use craft_ui::sections::{DialogRole, FooterButton};
use egui::Ui;
use guitarcraft_edit::FretInputBuffer;
use guitarcraft_engine::{Command, Document, Param, ParamKind, command, commands, is_enabled, run};
use serde_json::{Value, json};
use std::cell::Cell;

/// The menus, in bar order, and the registry's `menu` names they hold.
const MENUS: &[&str] = &["Edit", "Track", "Bar", "Beat", "Note", "Effects", "Tools", "Navigate"];

/// A command that needs values before it can run, asked for in a small window.
struct Form {
    command: &'static Command,
    fields: Vec<Field>,
    error: Option<String>,
    /// Whether the window has been drawn, so its first field has been given the focus.
    shown: bool,
    /// What had the focus when the window opened, to give it back.
    opener: Option<egui::Id>,
}

struct Field {
    param: Param,
    text: String,
    on: bool,
}

impl Field {
    /// The parameter's description in the UI language, or its name when there is no translation.
    fn shown_name(&self) -> String {
        translated(self.param.description).unwrap_or_else(|| self.param.name.to_owned())
    }
}

/// `source` in the UI language, or `None` when it reads the same (English, or no translation).
fn translated(source: &str) -> Option<String> {
    Some(tr(source)).filter(|t| t != source)
}

/// A choice option as shown; the stored value stays the English token. A row `name: option` tells a bend's "half" from a note value's.
fn option_label(param: &Param, option: &str) -> String {
    translated(&format!("{}: {option}", param.name)).unwrap_or_else(|| tr(option))
}

impl Form {
    /// The required parameters only: the optional ones keep the engine's defaults.
    fn new(command: &'static Command) -> Self {
        let fields = command
            .params
            .iter()
            .filter(|p| p.required)
            .map(|p| Field {
                param: *p,
                text: if let ParamKind::Choice(options) = p.kind { options[0].to_owned() } else { String::new() },
                on: false,
            })
            .collect();
        Self { command, fields, error: None, shown: false, opener: None }
    }

    /// The JSON arguments the fields hold, or what is wrong with one.
    fn args(&self) -> Result<Value, String> {
        let mut map = serde_json::Map::new();
        for f in &self.fields {
            let value = match f.param.kind {
                ParamKind::Integer { .. } => {
                    json!(f.text.trim().parse::<i64>().map_err(|_| tr_fmt("{name}: enter a whole number", &[("name", &f.shown_name())]))?)
                }
                ParamKind::Number { .. } => {
                    json!(f.text.trim().parse::<f64>().map_err(|_| tr_fmt("{name}: enter a number", &[("name", &f.shown_name())]))?)
                }
                ParamKind::Boolean => json!(f.on),
                ParamKind::Text | ParamKind::Choice(_) => json!(f.text),
            };
            map.insert(f.param.name.to_owned(), value);
        }
        Ok(Value::Object(map))
    }

    /// Draws the window; true when the user pressed OK.
    fn show(&mut self, ui: &mut Ui) -> Option<bool> {
        // craft's dialog keeps the focus inside, closes on Escape and Enter and gives the focus back.
        let mut open = true;
        let first_frame = !std::mem::replace(&mut self.shown, true);
        if first_frame {
            self.opener = ui.memory(|m| m.focused());
        }
        let shown = Dialog::new(tr(self.command.label))
            .close_on_enter(true)
            .buttons([FooterButton::new(tr("OK"), DialogRole::Accept), FooterButton::new(tr("Cancel"), DialogRole::Cancel)])
            .opened(Bind::bound(&mut open))
            .show(ui, |ui, cx| {
                // Escape in the list of a choice closes only the list.
                let listing = egui::Popup::is_any_open(ui.ctx());
                for (i, f) in self.fields.iter_mut().enumerate() {
                    let label = ui.label(tr(f.param.description));
                    let field = match f.param.kind {
                        ParamKind::Boolean => {
                            let name = f.shown_name();
                            ui.checkbox(&mut f.on, name)
                        }
                        ParamKind::Choice(options) => {
                            let param = f.param;
                            let combo = egui::ComboBox::from_id_salt(param.name).selected_text(option_label(&param, &f.text));
                            let shown = combo.show_ui(ui, |ui| {
                                for option in options {
                                    ui.selectable_value(&mut f.text, (*option).to_owned(), option_label(&param, option));
                                }
                            });
                            shown.response.labelled_by(label.id)
                        }
                        _ => {
                            let hint = if translated(f.param.description).is_some() { "" } else { f.param.name };
                            ui.add(egui::TextEdit::singleline(&mut f.text).hint_text(hint)).labelled_by(label.id)
                        }
                    };
                    if i == 0 && first_frame {
                        field.request_focus();
                    }
                    dialogs::escape_closes(&field);
                }
                if dialogs::take_escaped(ui) && !listing {
                    cx.request_close();
                }
                if let Some(error) = &self.error {
                    ui.label(tr_message(error));
                }
            });
        shown.closed.map(|_| shown.picked == Some(0))
    }
}

/// The editing state of the window: palette, parameter form, two-digit fret buffer and the last problem.
#[derive(Default)]
pub struct Commands {
    palette_open: bool,
    recents: Vec<CommandRef>,
    form: Option<Form>,
    /// The focus to give back after a form, and for how many more frames to ask.
    give_back: Option<(egui::Id, u8)>,
    fret: FretInputBuffer,
    /// Whether the editing palette panel is shown (F2).
    pub panel_open: bool,
    /// The last command's problem, for the status line; cleared by the next command that works.
    pub error: Option<String>,
    dirty: bool,
    edited: bool,
    place: Option<EditPlace>,
}

/// Where the user sets the many optional values of a command. Run from a menu without them, it would change nothing or
/// clear what is there.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum EditPlace {
    Dialog(dialogs::Open),
    Inspector,
}

fn edit_place(id: &str) -> Option<EditPlace> {
    Some(match id {
        "note.set_bend_points" => EditPlace::Dialog(dialogs::Open::BendCurve),
        "beat.set_tremolo_bar" => EditPlace::Dialog(dialogs::Open::WhammyBar),
        "beat.set_automation" => EditPlace::Dialog(dialogs::Open::Automation),
        "note.set_grace" => EditPlace::Dialog(dialogs::Open::GraceNote),
        "song.update" | "bar.update" | "track.update" | "track.set_fx" => EditPlace::Inspector,
        _ => return None,
    })
}

/// Whether a command run from a menu asks for its required values in a form.
pub(crate) fn opens_form(command: &Command) -> bool {
    edit_place(command.id).is_none() && command.params.iter().any(|p| p.required)
}

/// Whether a command only moves the cursor, the selection or the clipboard, so a playing score stays up to date.
fn keeps_score(id: &str) -> bool {
    id != "navigate.select_voice" && (id.starts_with("navigate.") || id.starts_with("select.") || matches!(id, "edit.copy" | "bar.copy"))
}

impl Commands {
    /// Whether a command's form is open.
    pub fn form_open(&self) -> bool {
        self.form.is_some()
    }

    pub fn palette_open(&self) -> bool {
        self.palette_open
    }

    /// Opens the command palette overlay (`Ctrl+E` or Studio toolbar icon).
    pub fn open_palette(&mut self) {
        self.palette_open = true;
    }

    /// Runs the command `id`: now, or after its form when it has required parameters. Does nothing when it is not enabled.
    pub fn dispatch(&mut self, doc: &mut Document, id: &str) {
        let Some(cmd) = command(id) else { return };
        if !is_enabled(doc, id) {
            self.error = Some(tr_fmt("{command} is not available here", &[("command", &tr(cmd.label))]));
            self.dirty = true;
        } else if let Some(place) = edit_place(id) {
            self.place = Some(place);
        } else if opens_form(cmd) {
            self.form = Some(Form::new(cmd));
        } else {
            self.exec(doc, id, &json!({}));
        }
    }

    /// Runs `id` with `args`, keeping the error for the status line.
    pub fn exec(&mut self, doc: &mut Document, id: &str, args: &Value) {
        self.error = run(doc, id, args).err();
        self.dirty = true;
        self.edited |= !keeps_score(id);
    }

    /// Whether a command ran since the last call: the score view must be redrawn.
    pub fn take_dirty(&mut self) -> bool {
        std::mem::take(&mut self.dirty)
    }

    /// Whether a command that may change the score ran since the last call: a playing sequence is stale.
    pub fn take_edited(&mut self) -> bool {
        std::mem::take(&mut self.edited)
    }

    /// Where a picked command is edited, for the app to open.
    pub fn take_place(&mut self) -> Option<EditPlace> {
        self.place.take()
    }

    /// Applies this frame's key presses. Returns nothing: the keys act on `doc`, the palette and the panel flag.
    pub fn handle_keys(&mut self, ctx: &egui::Context, doc: &mut Document) {
        let (events, mods, now) = ctx.input(|i| (i.events.clone(), i.modifiers, i.time));
        let typing = !crate::score_view::keys_free(ctx) || self.form.is_some() || self.palette_open;
        for action in keymap::actions(&events, mods, typing, doc.editor().selection().is_some()) {
            match action {
                KeyAction::Command(id) => self.dispatch(doc, id),
                KeyAction::Digit(d) => self.digit(doc, d, (now * 1000.0) as i64),
                KeyAction::Palette => self.palette_open = !self.palette_open,
                KeyAction::TogglePanel => self.panel_open = !self.panel_open,
            }
        }
    }

    /// A digit key: the fret, or two digits typed within the buffer's window as one two-digit fret.
    pub fn digit(&mut self, doc: &mut Document, digit: u8, now_ms: i64) {
        let cursor = doc.editor().cursor();
        let max = doc.score().tracks.get(cursor.track_index).map_or(24, |t| t.fret_count);
        let fret = self.fret.on_digit(digit, now_ms, max, cursor);
        self.exec(doc, "note.set_fret", &json!({ "fret": fret }));
    }

    /// The menu bar with the registry's menus. Returns the command a row ran, to hand to [`dispatch`](Self::dispatch).
    /// The command menus, then the app's own `extra` menus.
    pub fn menu_bar<'a>(ui: &mut Ui, doc: Option<&'a Document>, file: MenuTitle<'a>, extra: Vec<MenuTitle<'a>>) -> Option<&'static str> {
        let picked = Cell::new(None);
        let mut titles: Vec<MenuTitle<'_>> = vec![file];
        titles.extend(MENUS.iter().map(|menu| {
            let picked = &picked;
            MenuTitle::new(tr(menu), move |ui| {
                for cmd in commands().iter().filter(|c| c.menu == *menu) {
                    let enabled = doc.is_some_and(|d| is_enabled(d, cmd.id));
                    let label = if edit_place(cmd.id).is_some() || cmd.params.iter().any(|p| p.required) {
                        format!("{}…", tr(cmd.label))
                    } else {
                        tr(cmd.label)
                    };
                    let mut item = MenuItem::new(label).enabled(enabled);
                    if let Some(shortcut) = cmd.shortcut {
                        item = item.shortcut(shortcut);
                    }
                    if item.show(ui).ran {
                        picked.set(Some(cmd.id));
                    }
                }
            })
        }));
        titles.extend(extra);
        MenuBar::new(tr("Main menu"), titles).show(ui);
        picked.get()
    }

    /// The command palette (when open) and the parameter form (when a command asked for one). Call once per frame, over the window.
    pub fn overlays(&mut self, ui: &mut Ui, doc: &mut Document) {
        if self.palette_open {
            let entries = palette_entries();
            let env = Env::of(ui);
            let view = env.view();
            let index = SearchIndex::new(&view, &entries, &Synonyms::of(&view.words::<SearchWords>()));
            let mut open = true;
            let out: PaletteOutput = CommandPalette::new(tr("Command palette"), &entries, &index, Bind::bound(&mut open))
                .recents(Bind::bound(&mut self.recents))
                .fallback(WordTemplate::new(tr("Run “{text}” (>bar N, or a chord name)")))
                .show(ui);
            self.palette_open = open && out.closed.is_none();
            if let Some(picked) = out.picked {
                self.dispatch(doc, &picked.id);
            }
            if let Some((id, args)) = out.fallback.as_deref().and_then(quick) {
                self.exec(doc, id, &args);
            }
        }
        if let Some(mut form) = self.form.take() {
            let answer = form.show(ui);
            let opener = form.opener;
            match answer {
                Some(true) => match form.args() {
                    Ok(args) => match run(doc, form.command.id, &args) {
                        Ok(()) => {
                            self.error = None;
                            self.dirty = true;
                            self.edited |= !keeps_score(form.command.id);
                        }
                        Err(e) => {
                            form.error = Some(e);
                            self.form = Some(form);
                        }
                    },
                    Err(e) => {
                        form.error = Some(e);
                        self.form = Some(form);
                    }
                },
                Some(false) => {}
                None => self.form = Some(form),
            }
            // Spoken once, when OK fails; the text stays in the window.
            if answer == Some(true)
                && let Some(error) = self.form.as_ref().and_then(|form| form.error.as_ref())
            {
                announce(ui.ctx(), tr_message(error), Politeness::Assertive);
            }
            if self.form.is_none() {
                self.give_back = opener.map(|id| (id, 3));
            }
        } else if let Some((opener, frames)) = self.give_back.take() {
            // The closing window still covers the app for a frame, which drops a focus asked for under it.
            ui.memory_mut(|m| m.request_focus(opener));
            ui.ctx().request_repaint();
            self.give_back = frames.checked_sub(1).map(|left| (opener, left)).filter(|_| frames > 0);
        }
    }
}

/// One palette entry per registry command, under its menu.
pub fn palette_entries() -> Vec<HelpEntry> {
    commands().iter().map(|c| HelpEntry::new(CommandRef::new(c.id), tr(c.label)).with_path([tr(c.menu)])).collect()
}

/// The palette's free-text rows: `>bar 12` jumps to a bar, any other text names a chord for the current beat.
fn quick(query: &str) -> Option<(&'static str, Value)> {
    let text = query.trim().trim_start_matches('>').trim();
    let mut words = text.split_whitespace();
    if words.next().is_some_and(|w| w.eq_ignore_ascii_case("bar"))
        && let Some(bar) = words.next().and_then(|n| n.parse::<i64>().ok())
    {
        return Some(("navigate.go_to", json!({ "bar": bar })));
    }
    (!text.is_empty()).then(|| ("beat.set_chord", json!({ "name": text })))
}

#[cfg(test)]
mod tests {
    use super::*;
    use guitarcraft_edit::ScoreEditor;

    fn doc() -> Document {
        Document::new(ScoreEditor::blank_score("t", 120, 3))
    }

    #[test]
    fn every_registry_command_is_in_the_palette_and_a_menu() {
        let entries = palette_entries();
        for c in commands() {
            assert!(entries.iter().any(|e| e.command().id == c.id), "{} missing from the palette", c.id);
            assert!(MENUS.contains(&c.menu), "{} is in menu {}, which the bar does not show", c.id, c.menu);
        }
    }

    #[test]
    fn commands_with_only_optional_values_open_their_editor_and_change_nothing() {
        for (id, _) in commands().iter().filter_map(|c| Some((c.id, edit_place(c.id)?))) {
            let mut d = doc();
            let mut ui = Commands::default();
            ui.exec(&mut d, "note.set_fret", &json!({ "fret": 5 }));
            ui.exec(&mut d, "note.set_bend_points", &json!({ "points": "0:0,12:100" }));
            let before = d.score().clone();
            let _ = ui.take_edited();
            ui.dispatch(&mut d, id);
            assert!(ui.take_place().is_some(), "{id} opens nothing: {:?}", ui.error);
            assert!(*d.score() == before && !ui.take_edited(), "{id} changed the score");
        }
    }

    #[test]
    fn moving_the_cursor_does_not_mark_the_score_edited() {
        let (mut d, mut ui) = (doc(), Commands::default());
        ui.dispatch(&mut d, "navigate.right");
        ui.dispatch(&mut d, "select.extend_right");
        assert!(ui.take_dirty() && !ui.take_edited());
        ui.exec(&mut d, "note.set_fret", &json!({ "fret": 5 }));
        assert!(ui.take_edited());
    }

    #[test]
    fn every_command_label_menu_and_form_text_has_a_pt_br_entry() {
        let mut missing = Vec::new();
        let mut need = |text: &str| {
            if !crate::i18n::has_pt_br(text) {
                missing.push(text.to_owned());
            }
        };
        for menu in MENUS {
            need(menu);
        }
        for c in commands() {
            need(c.label);
            for p in c.params.iter().filter(|p| p.required) {
                need(p.description);
                if let ParamKind::Choice(options) = p.kind {
                    // Single letters are finger names (p i m a c), the same in every language.
                    options.iter().filter(|o| o.len() > 1).for_each(|o| need(o));
                }
            }
        }
        missing.sort();
        missing.dedup();
        assert!(missing.is_empty(), "no pt-BR translation: {missing:#?}");
    }

    #[test]
    fn two_digits_in_the_window_make_one_fret_and_a_late_second_starts_over() {
        let (mut ui, mut d) = (Commands::default(), doc());
        ui.digit(&mut d, 1, 1000);
        ui.digit(&mut d, 2, 1300);
        assert_eq!(fret(&d), 12);
        ui.digit(&mut d, 3, 5000);
        assert_eq!(fret(&d), 3);
    }

    fn fret(d: &Document) -> i32 {
        let c = d.editor().cursor();
        d.score().tracks[c.track_index].bars[c.bar_index].voices[c.voice_index].beats[c.beat_index]
            .notes
            .iter()
            .find(|n| n.string == c.string)
            .map_or(-1, |n| n.fret)
    }

    #[test]
    fn quick_rows_parse_bar_jumps_and_chords() {
        assert_eq!(quick(">bar 2"), Some(("navigate.go_to", json!({ "bar": 2 }))));
        assert_eq!(quick("> Am7"), Some(("beat.set_chord", json!({ "name": "Am7" }))));
        assert_eq!(quick(" > "), None);
    }

    #[test]
    fn a_command_with_required_parameters_opens_a_form_and_one_without_runs() {
        let (mut ui, mut d) = (Commands::default(), doc());
        ui.dispatch(&mut d, "note.set_fret");
        assert!(ui.form.is_some());
        let mut form = ui.form.take().unwrap();
        form.fields[0].text = "5".into();
        run(&mut d, "note.set_fret", &form.args().unwrap()).unwrap();
        assert_eq!(fret(&d), 5);
        ui.dispatch(&mut d, "navigate.right");
        assert!(ui.form.is_none() && ui.error.is_none());
    }
}
