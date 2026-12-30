//! New, Open, Save, Save As, Export, recent files, the SoundFont choice and the unsaved-changes guard.
//!
//! Every file dialog and message box goes through `craft-dialogs`: a request is queued with its continuation ([`Then`]),
//! shown at the end of the frame and answered on a later one, so nothing blocks the event loop.

use crate::State;
use crate::i18n::{tr, tr_fmt};
use crate::settings::Prefs;
use craft_dialogs::{Answer, Dialogs, FileDialog, Message, MessageButtons, MessageLevel, MessageResult, Wake};
use craft_settings::{Location, SettingsStore};
use craft_sf2::SoundFont;
use craft_ui::contract::{Props as _, Show as _};
use craft_ui::menu::{MenuItem, MenuTitle};
use egui::{Context, Key, KeyboardShortcut, Modifiers, Ui, ViewportCommand};
use guitarcraft_edit::ScoreEditor;
use guitarcraft_engine::{Document, EXPORT_EXTENSIONS, ExportOptions, export, export_left_out};
use raw_window_handle::{DisplayHandle, HandleError, HasDisplayHandle, HasWindowHandle, WindowHandle};
use std::cell::Cell;
use std::path::{Path, PathBuf};
use std::sync::Arc;

/// Extensions `Document::from_bytes` reads.
const IMPORT_EXTENSIONS: &[&str] = &["gp3", "gp4", "gp5", "gpx", "gp", "musicxml", "xml", "mxl", "json"];
/// Extensions loaded as SoundFonts.
const SOUNDFONT_EXTENSIONS: &[&str] = &["sf2"];
/// Extensions loaded as backing tracks via `craft-audio`.
const BACKING_EXTENSIONS: &[&str] = &["wav", "flac", "ogg", "mp3", "aiff", "aif"];
/// The format Save writes.
const SAVE_EXTENSION: &str = "gp";

/// What a dropped file is routed to based on its extension.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum DropTarget {
    Score,
    SoundFont,
    BackingTrack,
}

/// Classifies a dropped file path by extension (case-insensitive).
pub fn classify_dropped_path(path: &Path) -> Option<DropTarget> {
    if extension_in(path, IMPORT_EXTENSIONS).is_some() {
        Some(DropTarget::Score)
    } else if extension_in(path, SOUNDFONT_EXTENSIONS).is_some() {
        Some(DropTarget::SoundFont)
    } else if extension_in(path, BACKING_EXTENSIONS).is_some() {
        Some(DropTarget::BackingTrack)
    } else {
        None
    }
}

/// What waits for the user's answer to a dialog.
pub enum Then {
    Open,
    /// Save under a new name, then go on with the action (if any).
    SaveAs(Option<Action>),
    Export,
    SoundFont,
    Backing,
    /// The Save / Don't save / Cancel question before `Action`.
    Guard(Action),
}

/// What opens a tab, or closes one or all and so waits for the guard.
#[derive(Clone)]
pub enum Action {
    New,
    Open,
    Path(PathBuf),
    /// Closes one tab.
    CloseTab(u64),
    /// Closes the window.
    Close,
}

/// What the File menu does.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Cmd {
    New,
    Open,
    Recent(usize),
    ClearRecent,
    Save,
    SaveAs,
    Export,
    Print,
    SoundFont,
    DefaultSound,
    CloseTab,
    /// The next tab, or the one before.
    StepTab(bool),
}

/// Dialogs, preferences and the loaded SoundFont.
pub struct Files {
    /// What waits for each dialog, with the tab it was asked for (0 with none open).
    dialogs: Dialogs<(u64, Then)>,
    prefs: SettingsStore<Prefs>,
    ctx: Option<Context>,
    /// The user answered the guard for closing the window.
    close_confirmed: bool,
    print_requested: bool,
    font: Option<(PathBuf, Arc<SoundFont>)>,
}

impl Default for Files {
    fn default() -> Self {
        Self {
            dialogs: Dialogs::new(Wake::none()),
            // Tests must not touch the settings of whoever runs them.
            prefs: SettingsStore::open(if cfg!(test) { Location::Memory } else { Location::Auto }).0,
            ctx: None,
            close_confirmed: false,
            print_requested: false,
            font: None,
        }
    }
}

impl Files {
    /// Wakes the event loop when a dialog answers.
    pub fn attach(&mut self, ctx: &Context) {
        let wake = ctx.clone();
        self.dialogs = Dialogs::new(Wake::new(move || wake.request_repaint()));
        self.ctx = Some(ctx.clone());
    }

    /// Consumes a pending File -> Print / Ctrl+P request.
    pub fn take_print_requested(&mut self) -> bool {
        std::mem::take(&mut self.print_requested)
    }

    pub fn prefs(&self) -> &Prefs {
        self.prefs.get()
    }

    fn change(&mut self, f: impl FnOnce(&mut Prefs)) -> Option<String> {
        self.prefs.update(f);
        self.prefs.flush().err().map(|e| format!("Cannot save settings: {e}"))
    }

    /// The SoundFont of the settings, loaded once per path. `Err` says why playback falls back to the plucked-string synth.
    pub fn soundfont(&mut self) -> Result<Option<Arc<SoundFont>>, String> {
        let Some(path) = self.prefs.get().soundfont.clone() else { return Ok(None) };
        if let Some((loaded, font)) = &self.font
            && *loaded == path
        {
            return Ok(Some(Arc::clone(font)));
        }
        let name = path.display();
        let bytes = std::fs::read(&path).map_err(|e| format!("Cannot read SoundFont {name}: {e}"))?;
        let font = Arc::new(craft_sf2::read(&bytes).map_err(|e| format!("Cannot use SoundFont {name}: {e}"))?);
        self.font = Some((path, Arc::clone(&font)));
        Ok(Some(font))
    }
}

/// The lower-case extension of `path` when it is one of `allowed`.
fn extension_in(path: &Path, allowed: &[&str]) -> Option<String> {
    let ext = path.extension()?.to_str()?.to_ascii_lowercase();
    allowed.contains(&ext.as_str()).then_some(ext)
}

/// `path` with `.gp` unless it already has it.
fn with_save_extension(path: PathBuf) -> PathBuf {
    if extension_in(&path, &[SAVE_EXTENSION]).is_some() { path } else { path.with_extension(SAVE_EXTENSION) }
}

/// Writes through a temporary file so a failure never leaves a half-written score.
fn write_file(path: &Path, bytes: &[u8]) -> Result<(), String> {
    let mut temp = path.as_os_str().to_owned();
    temp.push(".tmp");
    let temp = PathBuf::from(temp);
    std::fs::write(&temp, bytes).and_then(|()| std::fs::rename(&temp, path)).map_err(|e| {
        let _ = std::fs::remove_file(&temp);
        format!("Cannot write {}: {e}", path.display())
    })
}

/// What to tell after opening a file with notes the score does not hold.
fn left_out_on_open(count: usize) -> Option<String> {
    match count {
        0 => None,
        1 => Some(tr("1 note of this file was left out: GuitarCraft cannot hold it.")),
        _ => Some(tr_fmt("{count} notes of this file were left out: GuitarCraft cannot hold them.", &[("count", &count.to_string())])),
    }
}

/// What to tell after an export that does not write every note.
fn left_out_on_export(count: usize) -> Option<String> {
    match count {
        0 => None,
        1 => Some(tr("1 grace note of a drum track was left out of the MusicXML file.")),
        _ => Some(tr_fmt("{count} grace notes of drum tracks were left out of the MusicXML file.", &[("count", &count.to_string())])),
    }
}

/// A dialog parent for `show_pending` when the window handle is not reachable from `ShellApp::ui`: the dialogs show
/// unowned (modal on Windows and Linux; macOS needs a parent for Save and message sheets).
struct NoParent;

impl HasWindowHandle for NoParent {
    fn window_handle(&self) -> Result<WindowHandle<'_>, HandleError> {
        Err(HandleError::Unavailable)
    }
}

impl HasDisplayHandle for NoParent {
    fn display_handle(&self) -> Result<DisplayHandle<'_>, HandleError> {
        Err(HandleError::Unavailable)
    }
}

impl State {
    /// The window title: the file name, a `*` while there are unsaved changes.
    pub fn window_title(&self, app: &str) -> String {
        match &self.open {
            Some(open) => format!("{}{} — {app}", if open.doc.is_dirty() { "*" } else { "" }, open.name),
            None => app.to_owned(),
        }
    }

    /// The first tab with changes that are neither saved nor given up.
    fn unsaved(&self) -> Option<u64> {
        self.documents().find(|o| o.doc.is_dirty() && !o.discard).map(|o| o.id)
    }

    /// Shows a file dialog; its answer goes to the tab open now.
    fn ask(&mut self, dialog: FileDialog, then: Then) {
        self.files.dialogs.ask(dialog, (self.tab(), then));
    }

    fn tab(&self) -> u64 {
        self.open.as_ref().map_or(0, |o| o.id)
    }

    fn report<T>(&mut self, result: Result<T, String>) -> Option<T> {
        match result {
            Ok(value) => Some(value),
            Err(e) => {
                self.problem = Some(e);
                None
            }
        }
    }

    pub(crate) fn change_prefs(&mut self, f: impl FnOnce(&mut Prefs)) {
        if let Some(problem) = self.files.change(f) {
            self.problem = Some(problem);
        }
    }

    /// Consumes a pending print request triggered from the File menu or Ctrl+P.
    pub fn files_take_print_requested(&mut self) -> bool {
        self.files.take_print_requested()
    }

    /// Opens `path` and remembers it in the recent files.
    pub fn open_file(&mut self, path: &Path) {
        if let Some(id) = self.tab_of(path) {
            self.show_tab(id);
            return;
        }
        self.problem = None;
        self.open_path(path);
        if self.problem.is_none() {
            if let Some(open) = &mut self.open {
                open.path = Some(path.to_path_buf());
            }
            self.change_prefs(|p| p.remember(path));
            if self.problem.is_none() {
                self.problem = self.open.as_ref().and_then(|open| left_out_on_open(open.doc.left_out_notes()));
            }
        }
    }

    fn load_soundfont(&mut self, path: PathBuf) {
        self.problem = None;
        self.change_prefs(|p| p.soundfont = Some(path));
        self.stop();
        if let Err(e) = self.files.soundfont() {
            self.problem = Some(e);
        }
    }

    /// Asks for an audio file; a file that cannot be decoded shows its error and leaves the current backing track.
    pub fn pick_backing(&mut self) {
        let dialog = FileDialog::open().title(self.tr("Choose backing track")).filter(self.tr("Audio files"), BACKING_EXTENSIONS);
        self.ask(dialog, Then::Backing);
    }

    fn load_backing_track(&mut self, path: &Path) {
        let name = path.file_name().map_or_else(|| path.display().to_string(), |n| n.to_string_lossy().into_owned());
        match std::fs::read(path).map_err(|e| format!("Cannot read {name}: {e}")).and_then(|bytes| crate::tools::decode_backing(&name, &bytes)) {
            Ok(backing) => {
                self.transport.settings.backing = Some(backing);
                self.transport.apply_live();
                self.problem = None;
            }
            Err(e) => self.problem = Some(e),
        }
    }

    /// Routes a dropped file by extension: scores (each in a tab), SoundFonts, or backing tracks.
    pub fn handle_dropped_file(&mut self, path: &Path) {
        match classify_dropped_path(path) {
            Some(DropTarget::Score) => self.request(Action::Path(path.to_path_buf())),
            Some(DropTarget::SoundFont) => self.load_soundfont(path.to_path_buf()),
            Some(DropTarget::BackingTrack) => self.load_backing_track(path),
            None => {
                let name = path.file_name().map_or_else(|| path.display().to_string(), |n| n.to_string_lossy().into_owned());
                self.problem = Some(format!(
                    "Unsupported file {name}. Supported formats: scores (.gp3, .gp4, .gp5, .gpx, .gp, .musicxml, .xml, .mxl, .json), SoundFonts (.sf2), or backing tracks (.wav, .flac, .ogg, .mp3, .aiff, .aif)."
                ));
            }
        }
    }

    /// Does `action`, after the guard for each tab it would close with unsaved changes.
    pub fn request(&mut self, action: Action) {
        let unsaved = match action {
            Action::Close => self.unsaved(),
            Action::CloseTab(id) => self.documents().find(|o| o.id == id && o.doc.is_dirty() && !o.discard).map(|o| o.id),
            _ => None,
        };
        if let Some(id) = unsaved {
            self.show_tab(id);
            let name = self.open.as_ref().map_or_else(String::new, |o| o.name.clone());
            let message = Message {
                level: MessageLevel::Warning,
                title: self.tr("Unsaved changes"),
                description: tr_fmt("Save the changes to {name} before continuing?", &[("name", &name)]),
                buttons: MessageButtons::YesNoCancelCustom(self.tr("Save"), self.tr("Don't save"), self.tr("Cancel")),
            };
            self.files.dialogs.ask_message(message, (id, Then::Guard(action)));
        } else {
            self.perform(action);
        }
    }

    pub(crate) fn perform(&mut self, action: Action) {
        match action {
            Action::New => {
                let untitled = self.tr("Untitled");
                let doc = Document::new(ScoreEditor::blank_score(&untitled, 120, 4));
                let mut name = format!("{untitled}.{SAVE_EXTENSION}");
                let mut n = 2;
                while self.documents().any(|o| o.name == name) {
                    name = format!("{untitled} {n}.{SAVE_EXTENSION}");
                    n += 1;
                }
                self.add_tab(name, None, doc);
            }
            Action::Open => {
                let dir = self.files.prefs().recent.first().and_then(|p| p.parent()).map(Path::to_path_buf);
                let mut dialog = FileDialog::open().title(self.tr("Open score")).filter(self.tr("Scores"), IMPORT_EXTENSIONS);
                dialog.directory = dir;
                self.ask(dialog, Then::Open);
            }
            Action::Path(path) => self.open_file(&path),
            Action::CloseTab(id) => self.close_tab(id),
            Action::Close => {
                self.files.close_confirmed = true;
                if let Some(ctx) = &self.files.ctx {
                    ctx.send_viewport_cmd(ViewportCommand::Close);
                }
            }
        }
    }

    /// Whether the window may close now; otherwise the guard asks.
    pub fn close_requested(&mut self) -> craft_ui::shell::embed::CloseDecision {
        use craft_ui::shell::embed::CloseDecision;
        if self.unsaved().is_none() || self.files.close_confirmed {
            return CloseDecision::Close;
        }
        if !self.files.dialogs.is_open() && self.files.dialogs.queued() == 0 {
            self.request(Action::Close);
        }
        CloseDecision::Hold
    }

    /// Saves to the file the score came from when it is a `.gp`; otherwise asks for a name. `then` runs once it is saved.
    fn save(&mut self, then: Option<Action>) {
        let target = self.open.as_ref().and_then(|o| o.path.clone()).filter(|p| extension_in(p, &[SAVE_EXTENSION]).is_some());
        match target {
            Some(path) => self.write_score(&path, then),
            None => self.save_as(then),
        }
    }

    fn save_as(&mut self, then: Option<Action>) {
        let Some(open) = &self.open else { return };
        let stem = Path::new(&open.name).file_stem().map_or_else(|| "score".to_owned(), |s| s.to_string_lossy().into_owned());
        let (title, filter) = (self.tr("Save score"), self.tr("GuitarCraft score"));
        let mut dialog = FileDialog::save().title(title).filter(filter, &[SAVE_EXTENSION]).file_name(format!("{stem}.{SAVE_EXTENSION}"));
        dialog.directory = open.path.as_deref().and_then(Path::parent).map(Path::to_path_buf);
        self.ask(dialog, Then::SaveAs(then));
    }

    fn write_score(&mut self, path: &Path, then: Option<Action>) {
        if self.tab_of(path).is_some_and(|id| id != self.tab()) {
            let name = path.file_name().map_or_else(|| path.display().to_string(), |n| n.to_string_lossy().into_owned());
            self.keep_changes();
            self.problem = Some(tr_fmt("{name} is already open in another tab: close it there or choose another name.", &[("name", &name)]));
            return;
        }
        let Some(open) = &mut self.open else { return };
        let written = export(open.doc.score(), SAVE_EXTENSION, &ExportOptions::default()).and_then(|bytes| write_file(path, &bytes));
        if self.report(written).is_none() {
            self.keep_changes();
            return;
        }
        if let Some(open) = &mut self.open {
            open.doc.mark_saved();
            open.path = Some(path.to_path_buf());
            open.name = path.file_name().map_or_else(|| open.name.clone(), |n| n.to_string_lossy().into_owned());
        }
        self.problem = None;
        self.change_prefs(|p| p.remember(path));
        if let Some(action) = then {
            self.request(action);
        }
    }

    /// The user stayed: no tab gives its changes up any more.
    fn keep_changes(&mut self) {
        self.before.iter_mut().chain(&mut self.open).chain(&mut self.after).for_each(|o| o.discard = false);
    }

    fn export_as(&mut self) {
        let Some(open) = &self.open else { return };
        let stem = Path::new(&open.name).file_stem().map_or_else(|| "score".to_owned(), |s| s.to_string_lossy().into_owned());
        let mut dialog = FileDialog::save().title(self.tr("Export score")).file_name(format!("{stem}.{}", EXPORT_EXTENSIONS[0]));
        for ext in EXPORT_EXTENSIONS {
            dialog = dialog.filter(format!(".{ext}"), &[ext]);
        }
        self.ask(dialog, Then::Export);
    }

    fn write_export(&mut self, path: &Path, filter: Option<usize>) {
        let Some(open) = &self.open else { return };
        let ext = extension_in(path, EXPORT_EXTENSIONS).or_else(|| filter.and_then(|i| EXPORT_EXTENSIONS.get(i)).map(|e| (*e).to_owned()));
        let Some(ext) = ext else {
            self.problem = Some(format!("Cannot export {}: use one of .{}", path.display(), EXPORT_EXTENSIONS.join(" .")));
            return;
        };
        let target = if extension_in(path, EXPORT_EXTENSIONS).is_some() { path.to_path_buf() } else { path.with_extension(&ext) };
        let options = ExportOptions {
            track: open.track,
            standard_notation: open.view.standard(),
            mix: self.docks.mix_state(),
            tempo_scale: (self.transport.settings.tempo_pct / 100.0) as f32,
            ..ExportOptions::default()
        };
        let left_out = left_out_on_export(export_left_out(open.doc.score(), &ext));
        let written = export(open.doc.score(), &ext, &options).and_then(|bytes| write_file(&target, &bytes));
        if self.report(written).is_some() {
            let exported = format!("Exported {}", target.display());
            self.problem = Some(match left_out {
                Some(warning) => format!("{exported}. {warning}"),
                None => exported,
            });
        }
    }

    pub fn run(&mut self, cmd: Cmd) {
        match cmd {
            Cmd::New => self.request(Action::New),
            Cmd::Open => self.request(Action::Open),
            Cmd::Recent(i) => {
                if let Some(path) = self.files.prefs().recent.get(i).cloned() {
                    self.request(Action::Path(path));
                }
            }
            Cmd::ClearRecent => self.change_prefs(|p| p.recent.clear()),
            Cmd::Save => self.save(None),
            Cmd::SaveAs => self.save_as(None),
            Cmd::Export => self.export_as(),
            Cmd::Print => self.files.print_requested = true,
            Cmd::SoundFont => {
                let dialog = FileDialog::open().title(self.tr("Choose SoundFont")).filter(self.tr("SoundFont"), SOUNDFONT_EXTENSIONS);
                self.ask(dialog, Then::SoundFont);
            }
            Cmd::DefaultSound => {
                self.change_prefs(|p| p.soundfont = None);
                self.stop();
            }
            Cmd::CloseTab => self.request(Action::CloseTab(self.tab())),
            Cmd::StepTab(forward) => self.step_tab(forward),
        }
    }

    fn answer(&mut self, then: Then, answer: Answer) {
        let picked = match &answer {
            Answer::Paths(paths) => paths.first().map(|p| (p.clone(), None)),
            Answer::Saved { path, filter } => Some((path.clone(), *filter)),
            Answer::Unavailable(why) => {
                self.keep_changes();
                self.problem = Some(format!("Dialog unavailable: {why}"));
                return;
            }
            Answer::Message(result) => {
                if let Then::Guard(action) = then {
                    self.guard_answer(action, result);
                }
                return;
            }
            Answer::Cancelled => {
                self.keep_changes();
                None
            }
        };
        let Some((path, filter)) = picked else { return };
        match then {
            Then::Open => self.request(Action::Path(path)),
            Then::SaveAs(next) => self.write_score(&with_save_extension(path), next),
            Then::Export => self.write_export(&path, filter),
            Then::SoundFont => self.load_soundfont(path),
            Then::Backing => self.load_backing_track(&path),
            Then::Guard(_) => {}
        }
    }

    fn guard_answer(&mut self, action: Action, result: &MessageResult) {
        match result {
            MessageResult::Yes => self.save(Some(action)),
            MessageResult::Custom(label) if *label == self.tr("Save") => self.save(Some(action)),
            MessageResult::No => self.give_up(action),
            MessageResult::Custom(label) if *label == self.tr("Don't save") => self.give_up(action),
            _ => self.keep_changes(),
        }
    }

    /// Goes on with `action` without saving the tab it asked about; the next unsaved one, if any, is asked about in turn.
    fn give_up(&mut self, action: Action) {
        if let Some(open) = &mut self.open {
            open.discard = true;
        }
        self.request(action);
    }

    /// Ctrl+N / O / S / Shift+S / P / W and Ctrl+Tab. Not while a dialog is open.
    fn shortcuts(&mut self, ui: &Ui) {
        // A window over the score answers for the score under it.
        if self.files.dialogs.is_open() || self.dialogs.is_open || self.commands.form_open() || self.covered() {
            return;
        }
        let pressed = |ui: &Ui, mods, key| ui.input_mut(|i| i.consume_shortcut(&KeyboardShortcut::new(mods, key)));
        let save_as = pressed(ui, Modifiers::COMMAND | Modifiers::SHIFT, Key::S);
        let cmd = if save_as {
            Some(Cmd::SaveAs)
        } else if pressed(ui, Modifiers::COMMAND, Key::S) {
            Some(Cmd::Save)
        } else if pressed(ui, Modifiers::COMMAND, Key::N) {
            Some(Cmd::New)
        } else if pressed(ui, Modifiers::COMMAND, Key::O) {
            Some(Cmd::Open)
        } else if pressed(ui, Modifiers::COMMAND, Key::P) {
            Some(Cmd::Print)
        } else if pressed(ui, Modifiers::COMMAND, Key::W) {
            Some(Cmd::CloseTab)
        } else if pressed(ui, Modifiers::COMMAND | Modifiers::SHIFT, Key::Tab) {
            Some(Cmd::StepTab(false))
        } else if pressed(ui, Modifiers::COMMAND, Key::Tab) {
            Some(Cmd::StepTab(true))
        } else {
            None
        };
        if let Some(cmd) = cmd
            && (self.open.is_some() || matches!(cmd, Cmd::New | Cmd::Open))
        {
            self.run(cmd);
        }
    }

    /// The File menu; what it picked goes to `picked`, for [`Self::run`].
    pub fn file_menu<'a>(&self, picked: &'a Cell<Option<Cmd>>) -> MenuTitle<'a> {
        let open = self.open.is_some();
        let recent: Vec<String> = self
            .files
            .prefs()
            .recent
            .iter()
            .map(|path| path.file_name().map_or_else(|| path.display().to_string(), |n| n.to_string_lossy().into_owned()))
            .collect();
        let custom_sound = self.files.prefs().soundfont.is_some();
        MenuTitle::new(self.tr("File"), move |ui| {
            let item = |ui: &mut Ui, label: String, shortcut: Option<&'static str>, enabled: bool, cmd: Cmd| {
                let mut item = MenuItem::new(label).enabled(enabled);
                if let Some(shortcut) = shortcut {
                    item = item.shortcut(shortcut);
                }
                if item.show(ui).ran {
                    picked.set(Some(cmd));
                }
            };
            item(ui, tr("New"), Some("Ctrl+N"), true, Cmd::New);
            item(ui, tr("Open…"), Some("Ctrl+O"), true, Cmd::Open);
            item(ui, tr("Save"), Some("Ctrl+S"), open, Cmd::Save);
            item(ui, tr("Save As…"), Some("Ctrl+Shift+S"), open, Cmd::SaveAs);
            item(ui, tr("Export…"), None, open, Cmd::Export);
            item(ui, tr("Print…"), Some("Ctrl+P"), open, Cmd::Print);
            item(ui, tr("Close"), Some("Ctrl+W"), open, Cmd::CloseTab);
            ui.separator();
            if recent.is_empty() {
                item(ui, tr("No recent files"), None, false, Cmd::ClearRecent);
            }
            for (i, name) in recent.iter().enumerate() {
                item(ui, name.clone(), None, true, Cmd::Recent(i));
            }
            item(ui, tr("Clear recent files"), None, !recent.is_empty(), Cmd::ClearRecent);
            ui.separator();
            item(ui, tr("Choose SoundFont…"), None, true, Cmd::SoundFont);
            item(ui, tr("Use the built-in sound"), None, custom_sound, Cmd::DefaultSound);
        })
    }

    /// Each frame, last: shortcuts, the answers that came in, and the next dialog.
    pub fn files_frame(&mut self, ui: &Ui) {
        self.shortcuts(ui);
        for ((tab, then), answer) in self.files.dialogs.take_answers() {
            // The answer is for the tab that asked, whichever is shown by now; a tab closed since needs none.
            if tab == 0 || self.show_tab(tab) || matches!(then, Then::Open | Then::SoundFont) {
                self.answer(then, answer);
            }
        }
        self.files.dialogs.show_pending(None::<&NoParent>);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_export_extension_is_written_and_every_import_extension_is_listed_once() {
        let score = ScoreEditor::blank_score("t", 120, 1);
        for ext in EXPORT_EXTENSIONS {
            assert!(export(&score, ext, &ExportOptions::default()).is_ok_and(|b| !b.is_empty()), "{ext}");
            assert_eq!(extension_in(Path::new(&format!("a.{}", ext.to_uppercase())), EXPORT_EXTENSIONS).as_deref(), Some(*ext));
        }
        let mut seen = IMPORT_EXTENSIONS.to_vec();
        seen.sort_unstable();
        seen.dedup();
        assert_eq!(seen.len(), IMPORT_EXTENSIONS.len());
    }

    #[test]
    fn what_save_writes_opens_again() {
        let score = ScoreEditor::blank_score("t", 120, 2);
        let bytes = export(&score, SAVE_EXTENSION, &ExportOptions::default()).unwrap_or_default();
        assert!(Document::from_bytes(&bytes).is_ok_and(|d| d.score().master_bars.len() == 2));
    }

    #[test]
    fn save_as_forces_the_gp_extension() {
        assert_eq!(with_save_extension(PathBuf::from("x.gp5")), PathBuf::from("x.gp"));
        assert_eq!(with_save_extension(PathBuf::from("x.GP")), PathBuf::from("x.GP"));
        assert_eq!(with_save_extension(PathBuf::from("x")), PathBuf::from("x.gp"));
    }

    #[test]
    fn classify_dropped_path_recognizes_all_supported_extensions_case_insensitively() {
        for ext in IMPORT_EXTENSIONS {
            assert_eq!(classify_dropped_path(Path::new(&format!("song.{ext}"))), Some(DropTarget::Score), "{ext}");
            assert_eq!(classify_dropped_path(Path::new(&format!("SONG.{}", ext.to_uppercase()))), Some(DropTarget::Score), "UPPER {ext}");
        }
        for ext in SOUNDFONT_EXTENSIONS {
            assert_eq!(classify_dropped_path(Path::new(&format!("bank.{ext}"))), Some(DropTarget::SoundFont), "{ext}");
            assert_eq!(classify_dropped_path(Path::new(&format!("BANK.{}", ext.to_uppercase()))), Some(DropTarget::SoundFont), "UPPER {ext}");
        }
        assert_eq!(classify_dropped_path(Path::new("Mixed.Sf2")), Some(DropTarget::SoundFont));
        for ext in BACKING_EXTENSIONS {
            assert_eq!(classify_dropped_path(Path::new(&format!("track.{ext}"))), Some(DropTarget::BackingTrack), "{ext}");
            assert_eq!(classify_dropped_path(Path::new(&format!("TRACK.{}", ext.to_uppercase()))), Some(DropTarget::BackingTrack), "UPPER {ext}");
        }
    }

    #[test]
    fn classify_dropped_path_rejects_unsupported_and_extensionless_paths() {
        for path in ["notes.txt", "archive.zip", "score.pdf", "song.mid", "README", "folder/no_ext", ".hidden", ""] {
            assert_eq!(classify_dropped_path(Path::new(path)), None, "{path}");
        }
    }

    #[test]
    fn handle_dropped_file_reports_unsupported_and_leaves_dirty_scores_in_their_tab() {
        let mut state = State::default();
        state.handle_dropped_file(Path::new("notes.txt"));
        let err = state.problem.as_deref().unwrap_or("");
        assert!(err.contains("notes.txt") && err.contains(".gp5") && err.contains(".sf2") && err.contains(".wav"), "{err}");

        let bytes = include_bytes!("../../../../composeApp/src/desktopMain/resources/sample.gp");
        state.open_bytes("sample.gp", bytes);
        let open = state.open.as_mut().expect("sample opens");
        open.doc.editor_mut().set_fret(5);
        assert!(open.doc.is_dirty());

        state.handle_dropped_file(Path::new("missing.gp5"));
        assert!(state.problem.as_deref().is_some_and(|p| p.contains("missing.gp5")), "{:?}", state.problem);
        assert_eq!(state.open.as_ref().map(|o| o.name.as_str()), Some("sample.gp"));

        let dir = std::env::temp_dir().join(format!("guitarcraft-tabs-{}", std::process::id()));
        std::fs::create_dir_all(&dir).expect("temp dir");
        let other = dir.join("other.gp");
        std::fs::write(&other, bytes).expect("write score");
        state.handle_dropped_file(&other);
        assert_eq!(state.files.dialogs.queued(), 0, "nothing is lost, so nothing is asked");
        let tabs = |state: &State| state.documents().map(|o| (o.name.clone(), o.doc.is_dirty())).collect::<Vec<_>>();
        assert_eq!(tabs(&state), [("sample.gp".to_owned(), true), ("other.gp".to_owned(), false)]);
        state.show_tab(1);
        state.handle_dropped_file(&other);
        assert_eq!((tabs(&state).len(), state.tab()), (2, 2), "a file already open is shown, not opened twice");

        // Saving over a file that another tab holds would lose one of the two.
        state.show_tab(1);
        state.write_score(&other, None);
        assert!(state.problem.is_some() && state.open.as_ref().is_some_and(|o| o.doc.is_dirty()));
        assert_eq!(std::fs::read(&other).expect("read score"), bytes);
        std::fs::remove_dir_all(&dir).ok();
    }

    #[test]
    fn closing_asks_about_every_unsaved_tab_and_one_cancel_keeps_them_all() {
        use craft_ui::shell::embed::CloseDecision;
        let mut state = State::default();
        for _ in 0..3 {
            state.perform(Action::New);
        }
        for id in [1, 3] {
            state.show_tab(id);
            state.open.as_mut().expect("open").doc.editor_mut().set_fret(5);
        }
        assert!(matches!(state.close_requested(), CloseDecision::Hold));
        assert_eq!((state.files.dialogs.queued(), state.tab()), (1, 1), "the first unsaved tab is shown and asked about");
        state.guard_answer(Action::Close, &MessageResult::No);
        assert_eq!((state.files.dialogs.queued(), state.tab()), (2, 3), "then the next one");
        assert!(!state.files.close_confirmed);
        state.guard_answer(Action::Close, &MessageResult::Cancel);
        assert_eq!(state.unsaved(), Some(1), "a cancel asks about the first again next time");
        state.request(Action::Close);
        state.guard_answer(Action::Close, &MessageResult::No);
        assert!(state.tab() == 3 && !state.files.close_confirmed);
        state.guard_answer(Action::Close, &MessageResult::No);
        assert!(state.files.close_confirmed, "every tab was answered for");
    }

    #[test]
    fn a_clean_tab_closes_at_once_and_an_unsaved_one_after_the_answer() {
        let mut state = State::default();
        state.perform(Action::New);
        state.perform(Action::New);
        assert_eq!(state.documents().map(|o| o.name.clone()).collect::<std::collections::BTreeSet<_>>().len(), 2, "each has its own name");
        state.run(Cmd::CloseTab);
        assert_eq!(state.tab(), 1);
        state.open.as_mut().expect("open").doc.editor_mut().set_fret(5);
        state.run(Cmd::CloseTab);
        assert_eq!((state.files.dialogs.queued(), state.tab()), (1, 1));
        state.guard_answer(Action::CloseTab(1), &MessageResult::No);
        assert!(state.open.is_none());
    }

    #[test]
    fn a_picked_audio_file_becomes_the_backing_track_and_a_broken_one_keeps_it() {
        let dir = std::env::temp_dir().join(format!("guitarcraft-backing-{}", std::process::id()));
        std::fs::create_dir_all(&dir).expect("temp dir");
        let (good, bad) = (dir.join("good.wav"), dir.join("bad.wav"));
        let wav = guitarcraft_playback::render_wav(&ScoreEditor::blank_score("t", 120, 1), 8000, &Default::default(), 1.0);
        std::fs::write(&good, wav).expect("write wav");
        std::fs::write(&bad, b"not audio").expect("write junk");

        let mut state = State::default();
        state.answer(Then::Backing, Answer::Paths(vec![good]));
        assert_eq!(state.transport.backing_state().map(|b| b.name.as_str()), Some("good.wav"));
        assert_eq!(state.problem, None);
        state.answer(Then::Backing, Answer::Paths(vec![bad]));
        assert!(state.problem.as_deref().is_some_and(|p| p.contains("bad.wav")), "{:?}", state.problem);
        assert_eq!(state.transport.backing_state().map(|b| b.name.as_str()), Some("good.wav"), "the previous track stays");
        std::fs::remove_dir_all(&dir).ok();
        state.pick_backing();
        assert_eq!(state.files.dialogs.queued(), 1, "the picker is asked for");
    }

    #[test]
    fn opening_a_file_with_notes_left_out_says_how_many() {
        let dir = std::env::temp_dir().join(format!("guitarcraft-left-out-{}", std::process::id()));
        std::fs::create_dir_all(&dir).expect("temp dir");
        let note = r#"{"string": 1, "fret": 3}"#;
        let voice = format!(r#"{{"beats": [{{"duration": 4, "notes": [{note}]}}]}}"#);
        let open = |voices: usize| {
            let file = dir.join(format!("{voices}.json"));
            let voices = vec![voice.as_str(); voices].join(",");
            std::fs::write(&file, format!(r#"{{"measures": [{{"voices": [{voices}]}}]}}"#)).expect("write tab");
            let mut state = State::default();
            state.open_file(&file);
            assert!(state.open.is_some());
            state.problem
        };
        assert_eq!(open(4), None);
        assert!(open(5).is_some_and(|p| p.starts_with("1 note ") || p.starts_with("1 nota ")));
        assert!(open(6).is_some_and(|p| p.starts_with("2 ")));
        std::fs::remove_dir_all(&dir).ok();
    }

    #[test]
    fn tests_do_not_use_the_settings_of_the_user() {
        assert_eq!(Files::default().prefs.path(), None);
    }

    #[test]
    fn print_request_sets_and_takes_flag() {
        let mut state = State::default();
        assert!(!state.files_take_print_requested());
        state.run(Cmd::Print);
        assert!(state.files_take_print_requested());
        assert!(!state.files_take_print_requested());
    }
}
