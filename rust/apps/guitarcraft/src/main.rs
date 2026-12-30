//! GuitarCraft on the desktop: a score's pages, its tracks and playback through the default audio output.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod commands;
mod dialogs;
mod edit_palette;
mod files;
mod fonts;
mod i18n;
mod keymap;
mod palette_marks;
mod panels;
mod print;
mod score_view;
mod settings;
mod studio_bar;
mod tabs;
mod tools;
mod transport;
#[cfg(test)]
mod ui_tests;
mod update;

use craft_behavior::placement::Defaults;
use craft_ui::contract::{BodyCx, Props as _, Show as _};
use craft_ui::menu::{MenuItem, MenuTitle};
use craft_ui::popover::DropVeil;
use craft_ui::runtime::access::{Politeness, announce};
use craft_ui::runtime::drag::OsFile;
use craft_ui::runtime::egui::style::EguiStyle;
use craft_ui::runtime::env::{Env, RootEnv, WindowKey};
use craft_ui::runtime::frame::FrameInput;
use craft_ui::shell::app::{AppSpec, ShellApp};
use craft_ui::shell::embed::CloseDecision;
use craft_ui::shell::{AppShell, Slot, SlotSize};
use egui::Ui;
use guitarcraft_engine::Document;
use std::cell::Cell;
use std::time::Duration;

const TITLE: &str = "GuitarCraft";
const WINDOW: [f32; 2] = [1440.0, 900.0];
/// Least height of the bottom dock with an instrument; the tracks page alone takes what its rows need.
const DOCK_HEIGHT: f32 = 200.0;
const PALETTE_WIDTH: f32 = 250.0;
const INSPECTOR_WIDTH: f32 = 296.0;
/// The window width from which both open with a score: they then leave it more than half of the window.
const SIDE_PANELS_FROM: f32 = 1160.0;
const WINDOW_MIN: [f32; 2] = [640.0, 480.0];

/// What the window shows and plays.
#[derive(Default)]
struct State {
    /// The score of the tab on the screen.
    open: Option<Open>,
    /// The tabs before and after it.
    before: Vec<Open>,
    after: Vec<Open>,
    /// The last tab's id; the first is 1.
    last_id: u64,
    /// The last problem, shown in the options bar until the next action.
    problem: Option<String>,
    commands: commands::Commands,
    dialogs: dialogs::Dialogs,
    /// The inspector, the bottom dock and the mix.
    docks: panels::Docks,
    files: files::Files,
    /// Score print dialog and background spooler state.
    print: print::PrintState,
    /// Self-update checker and prompt dialog host.
    update: update::UpdateState,
    /// Test/session language override so UI tests stay deterministic without overwriting user settings.
    lang_override: Option<i18n::LanguageChoice>,
    /// Play/pause/seek/loop/tempo, the output and the backing track.
    transport: transport::Transport,
    tools: tools::Tools,
    tools_open: bool,
    /// The cursor when the score last played: moved since, the instrument shows its notes and not the playhead's.
    played_at: Option<guitarcraft_edit::ScoreCursor>,
    /// For how many more frames the score asks for the focus after a window over it closed.
    focus_back: u8,
    /// Whether the palette, the inspector and the tracks were open in the last frame; none before a score is.
    panels_seen: Option<[bool; 3]>,
    /// Whether the window is dark, as the system is; the paper follows it.
    system_dark: bool,
    /// What the last frame showed, to speak what changed away from the focus.
    spoken: Option<Spoken>,
}

/// The states a shortcut or a background task can change while the focus is elsewhere.
#[derive(Default, PartialEq)]
struct Spoken {
    problem: Option<String>,
    /// Whether the editing palette, the inspector, the instrument, the tools and the tracks are open.
    open: [bool; 5],
    playing: bool,
}

struct Open {
    /// Names the tab.
    id: u64,
    name: String,
    /// Where the score was opened from or last saved to.
    path: Option<std::path::PathBuf>,
    doc: Document,
    track: usize,
    view: score_view::ScoreView,
    /// The user said not to save it, while other files are still asked about.
    discard: bool,
    /// What it keeps while another tab is shown.
    kept: Option<tabs::Kept>,
}

impl State {
    fn open_bytes(&mut self, name: &str, bytes: &[u8]) {
        match Document::from_bytes(bytes) {
            Ok(doc) => self.add_tab(name.to_owned(), None, doc),
            Err(e) => self.problem = Some(format!("Cannot open {name}: {e}")),
        }
    }

    fn open_path(&mut self, path: &std::path::Path) {
        let name = path.file_name().map_or_else(|| path.display().to_string(), |n| n.to_string_lossy().into_owned());
        match std::fs::read(path) {
            Ok(bytes) => self.open_bytes(&name, &bytes),
            Err(e) => self.problem = Some(format!("Cannot read {name}: {e}")),
        }
    }

    fn open_dropped(&mut self, file: &OsFile) {
        if let Some(path) = &file.path {
            self.handle_dropped_file(path);
            return;
        }
        let Some(bytes) = &file.bytes else {
            self.problem = Some(format!("{}: the file has no content", file.name));
            return;
        };
        match files::classify_dropped_path(std::path::Path::new(&file.name)) {
            Some(files::DropTarget::BackingTrack) => match crate::tools::decode_backing(&file.name, bytes) {
                Ok(backing) => {
                    self.transport.settings.backing = Some(backing);
                    self.transport.apply_live();
                    self.problem = None;
                }
                Err(e) => self.problem = Some(e),
            },
            Some(files::DropTarget::SoundFont) => {
                self.problem = Some(format!("{}: SoundFont must be dropped from a local file path", file.name));
            }
            _ => self.open_bytes(&file.name, bytes),
        }
    }

    fn set_track(&mut self, track: usize) {
        self.stop();
        if let Some(open) = &mut self.open {
            // Selecting a track drops the selection, so not when a panel already went there.
            if open.doc.editor().cursor().track_index != track {
                open.doc.editor_mut().select_track(track);
            }
            open.track = track;
            open.view.set_track(track);
        }
    }

    fn playing(&self) -> bool {
        self.transport.playing()
    }

    /// Before the output opens: the chosen SoundFont (cached once loaded) and the mixer go to the transport.
    fn prepare_audio(&mut self) {
        if self.transport.active() {
            return;
        }
        match self.files.soundfont() {
            Ok(font) => self.transport.font = font,
            Err(e) => {
                self.problem = Some(format!("{e}; playing with the built-in sound"));
                self.transport.font = None;
            }
        }
        self.transport.set_mix(self.docks.mix_state());
    }

    fn toggle_play(&mut self) {
        self.prepare_audio();
        let Some(open) = &self.open else { return };
        if let Err(e) = self.transport.toggle_play(open.doc.score()) {
            self.problem = Some(e);
        }
    }

    /// After a command ran: shows its problem, or clears the last one. The score view redraws itself when the score changed.
    fn sync(&mut self) {
        if self.commands.take_dirty() {
            self.problem = self.commands.error.take();
        }
        if self.commands.take_edited() {
            self.interrupt();
        }
        match self.commands.take_place() {
            Some(commands::EditPlace::Dialog(kind)) => dialogs::open(&mut self.dialogs, kind),
            Some(commands::EditPlace::Inspector) => self.docks.inspector = true,
            None => {}
        }
    }

    /// Applies what a panel did: shows the track it picked. The score view redraws itself after an edit.
    fn apply(&mut self, out: panels::Outcome) {
        if let Some(track) = out.track {
            self.set_track(track);
        } else if out.edited {
            self.interrupt();
        } else if out.effects
            && let Some(open) = &self.open
        {
            self.transport.set_track_fx(open.doc.score());
        }
    }

    /// Speaks the problem, the panels and the playback when they changed since the last frame.
    fn announce_changes(&mut self, ctx: &egui::Context) {
        let now = Spoken {
            problem: self.problem.clone(),
            open: [self.commands.panel_open, self.docks.inspector, self.docks.dock.is_some(), self.tools_open, self.docks.tracks_open],
            playing: self.playing(),
        };
        if let Some(before) = self.spoken.as_ref().filter(|before| **before != now) {
            if let Some(problem) = now.problem.as_ref().filter(|p| before.problem.as_ref() != Some(p)) {
                announce(ctx, i18n::tr_message(problem), Politeness::Assertive);
            }
            let names = ["Editing palette", "Inspector", "Panels", "Tools", "Tracks"];
            for ((name, was), is) in names.iter().zip(before.open).zip(now.open) {
                if was != is {
                    let text = if is { "{name} shown" } else { "{name} hidden" };
                    announce(ctx, i18n::tr_fmt(text, &[("name", &self.tr(name))]), Politeness::Polite);
                }
            }
            if before.playing != now.playing {
                announce(ctx, self.tr(if now.playing { "Playing" } else { "Paused" }), Politeness::Polite);
            }
        }
        self.spoken = Some(now);
    }

    fn language_choice(&self) -> i18n::LanguageChoice {
        self.lang_override.unwrap_or_else(|| i18n::LanguageChoice::from_pref(&self.files.prefs().language))
    }

    fn tr(&self, source: &str) -> String {
        i18n::tr_for(self.language_choice(), source)
    }

    fn dark_paper(&self) -> bool {
        self.files.prefs().paper.is_dark(self.system_dark)
    }

    /// Whether a window of the app lies over the score.
    fn covered(&self) -> bool {
        self.print.is_open() || self.update.is_open() || self.commands.palette_open()
    }

    fn stop(&mut self) {
        self.transport.stop();
    }

    /// The player holds the sequence built when it started; an edit makes it stale. Play then continues from the same place.
    fn interrupt(&mut self) {
        self.transport.interrupt();
    }

    fn run_view(&mut self, cmd: ViewCmd) {
        match cmd {
            ViewCmd::Track(track) => self.set_track(track),
            ViewCmd::Inspector => self.docks.inspector = !self.docks.inspector,
            ViewCmd::Panels if self.docks.dock_open() => self.docks.close_dock(),
            ViewCmd::Panels => self.docks.toggle(panels::DockTab::Fretboard),
            ViewCmd::Tools => self.tools_open = !self.tools_open,
            ViewCmd::ClearLoop => self.transport.set_loop(None),
            ViewCmd::Paper => {
                let system_dark = self.system_dark;
                self.change_prefs(|p| p.paper = p.paper.toggled(system_dark));
            }
            ViewCmd::Language(choice) => {
                self.lang_override = Some(choice);
                i18n::set_language(choice);
                self.change_prefs(|p| p.language = choice.as_pref().to_owned());
            }
            ViewCmd::Dialog(kind) => dialogs::open(&mut self.dialogs, kind),
            ViewCmd::CheckUpdates => self.update.check_now(),
            ViewCmd::ToggleAutoUpdates => {
                let enabled = !self.files.prefs().check_updates;
                self.change_prefs(|p| p.check_updates = enabled);
                self.update.set_checks_enabled(enabled);
            }
            ViewCmd::LoopSelection => {
                let bars = self.open.as_ref().and_then(|o| o.doc.editor().selection()).map(|s| (s.start().bar_index, s.end().bar_index));
                if let Some((from, to)) = bars {
                    let bar = |b: usize| i32::try_from(b).unwrap_or(i32::MAX);
                    self.transport.set_loop(Some((bar(from), bar(to))));
                }
            }
            ViewCmd::ZoomIn
            | ViewCmd::ZoomOut
            | ViewCmd::Standard
            | ViewCmd::ChordDiagrams
            | ViewCmd::Multirests
            | ViewCmd::AllTracks
            | ViewCmd::FocusTrack
            | ViewCmd::Horizontal
            | ViewCmd::DesignMode => {
                if let Some(open) = &mut self.open {
                    match cmd {
                        ViewCmd::ZoomIn => open.view.zoom_in(),
                        ViewCmd::ZoomOut => open.view.zoom_out(),
                        ViewCmd::Standard => open.view.toggle_standard(),
                        ViewCmd::ChordDiagrams => open.view.toggle_chord_diagrams(),
                        ViewCmd::Multirests => open.view.toggle_multirests(),
                        ViewCmd::AllTracks => open.view.toggle_all_tracks(),
                        ViewCmd::FocusTrack => open.view.toggle_focus_active_track(),
                        ViewCmd::Horizontal => open.view.toggle_horizontal_mode(),
                        _ => open.view.toggle_design_mode(),
                    }
                }
            }
        }
    }

    /// The bar and the beat of the current track, both from 0, while playing or paused.
    fn playback_position(&self) -> Option<(i32, i32)> {
        let editor = self.open.as_ref()?.doc.editor();
        self.transport.position(editor.score(), editor.cursor().track_index)
    }

    /// The (string, fret) of the current track's notes at the playhead, while playing or paused with the cursor left alone.
    fn sounding(&mut self) -> Option<Vec<(i32, i32)>> {
        let playing = self.playing();
        let open = self.open.as_ref()?;
        let cursor = open.doc.editor().cursor();
        if playing {
            self.played_at = Some(cursor);
        }
        if self.played_at != Some(cursor) {
            return None;
        }
        self.transport.notes_at_playhead(open.doc.score(), cursor.track_index)
    }

    /// The palette, inspector and dock draw a score, so opening one with none open starts a new score.
    fn score_for_panels(&mut self, ui: &Ui) {
        if self.open.is_none() && (self.commands.panel_open || self.docks.inspector || self.docks.dock_open()) {
            self.perform(files::Action::New);
            ui.ctx().request_repaint();
        }
    }

    fn main_panels(&self) -> [bool; 3] {
        [self.commands.panel_open, self.docks.inspector, self.docks.tracks_open]
    }

    /// Opens the panels around the first score as they were last left, or all of them where the window has the room; then
    /// remembers what the user opens and closes.
    fn arrange_panels(&mut self, window: f32) {
        if self.open.is_none() {
            return;
        }
        let now = self.main_panels();
        if self.panels_seen.is_none() {
            let sides = window >= SIDE_PANELS_FROM;
            let [palette, inspector, tracks] = self.files.prefs().panels.unwrap_or([true; 3]);
            self.commands.panel_open |= palette && sides;
            self.docks.inspector |= inspector && sides;
            self.docks.tracks_open |= tracks;
            // What the window shows from the start is not a change to speak.
            self.spoken = None;
        } else if self.panels_seen != Some(now) {
            self.change_prefs(|p| p.panels = Some(now));
        }
        self.panels_seen = Some(self.main_panels());
    }

    /// Moves the cursor to the start of `bar` (from 0), and the playhead with it.
    fn go_to_bar(&mut self, bar: usize) {
        let Some(open) = &mut self.open else { return };
        let string = open.doc.editor().cursor().string;
        open.doc.editor_mut().set_cursor(bar, 0, string);
        self.transport.seek(open.doc.score(), open.track, (bar, 0));
    }

    fn run_command(&mut self, id: &'static str) {
        if let Some(open) = &mut self.open {
            self.commands.exec(&mut open.doc, id, &serde_json::json!({}));
        }
        self.sync();
    }

    fn apply_studio_action(&mut self, action: studio_bar::StudioAction) {
        if action.problem.is_some() {
            self.problem = action.problem;
        }
        if action.toggle_palette {
            self.commands.panel_open = !self.commands.panel_open;
        }
        if action.toggle_inspector {
            self.docks.inspector = !self.docks.inspector;
        }
        if let Some(tab) = action.toggle_dock {
            self.docks.toggle(tab);
        }
        if action.toggle_tools {
            self.tools_open = !self.tools_open;
        }
        if action.open_command_palette {
            self.commands.open_palette();
        }
        if action.toggle_paper {
            self.run_view(ViewCmd::Paper);
        }
        if action.zoom_delta < 0 {
            self.run_view(ViewCmd::ZoomOut);
        } else if action.zoom_delta > 0 {
            self.run_view(ViewCmd::ZoomIn);
        }
        if action.undo {
            self.run_command("edit.undo");
        }
        if action.redo {
            self.run_command("edit.redo");
        }
        if action.print {
            self.run(files::Cmd::Print);
        }
        if action.toggle_play {
            self.toggle_play();
        }
        if let Some(bar) = action.go_to_bar {
            self.go_to_bar(bar);
        }
        match action.tab {
            Some(studio_bar::TabAsk::Show(id)) => {
                self.show_tab(id);
            }
            Some(studio_bar::TabAsk::Close(id)) => self.request(files::Action::CloseTab(id)),
            Some(studio_bar::TabAsk::New) => self.request(files::Action::New),
            None => {}
        }
    }

    /// What the toolbar shows of the open score, at the `playhead` while it plays.
    fn studio_info(&self, playhead: Option<(i32, i32)>) -> Option<studio_bar::StudioInfo<'_>> {
        let open = self.open.as_ref()?;
        let s = open.doc.score();
        let cursor = open.doc.editor().cursor();
        let from_0 = |n: i32| usize::try_from(n).unwrap_or(0);
        let (bar, beat) = playhead.map_or((cursor.bar_index, cursor.beat_index), |(bar, beat)| (from_0(bar), from_0(beat)));
        let track = s.tracks.get(open.track);
        // The strings of a drum track hold no pitch.
        let pitch = track.filter(|t| !t.is_percussion).and_then(|t| {
            let (string, fret) = panels::cursor_notes(&open.doc).into_iter().find(|(string, _)| *string == cursor.string)?;
            Some(t.strings.get(from_0(string).checked_sub(1)?)? + t.capo + fret)
        });
        Some(studio_bar::StudioInfo {
            track: format!("{}. {}", open.track + 1, track.map_or("", |t| t.name.as_str())),
            note: pitch.map(panels::note_name),
            bar,
            total_bars: s.master_bars.len(),
            beat,
            voice: cursor.voice_index,
            time_sig: s.master_bars.get(bar).map_or((4, 4), |mb| (mb.time_signature.numerator, mb.time_signature.denominator)),
            base_bpm: s.tempo,
            dark_paper: self.dark_paper(),
            zoom: open.view.zoom(),
            palette_open: self.commands.panel_open,
            inspector_open: self.docks.inspector,
            docks: panels::DockTab::ALL.into_iter().filter(|tab| self.docks.is_open(*tab)).collect(),
            tools_open: self.tools_open,
            history: (guitarcraft_engine::is_enabled(&open.doc, "edit.undo"), guitarcraft_engine::is_enabled(&open.doc, "edit.redo")),
            problem: self.problem.as_deref(),
        })
    }
}

fn studio_options_bar(ui: &mut Ui, _: &mut BodyCx<'_>, state: &mut State) {
    if state.open.is_some() {
        state.prepare_audio();
    }
    // The bar changes the transport while it shows the rest of the state.
    let position = state.playback_position().filter(|_| state.playing());
    let mut transport = std::mem::take(&mut state.transport);
    let action = studio_bar::show_studio_bar(ui, &mut transport, state.studio_info(position).as_ref());
    state.transport = transport;
    state.apply_studio_action(action);
}

fn document_strip(ui: &mut Ui, _: &mut BodyCx<'_>, state: &mut State) {
    let tabs: Vec<_> = state.documents().map(|o| studio_bar::file_tab(o.id, &o.name, o.path.as_deref(), o.doc.is_dirty())).collect();
    let Some(open) = &state.open else { return };
    let score = open.doc.score();
    let tuning = score.tracks.get(open.track).map_or_else(String::new, |t| studio_bar::tuning_badge(&t.strings, t.is_percussion));
    let action = studio_bar::show_document_strip(ui, (&tabs, open.id), &tuning, score, &mut state.transport);
    state.apply_studio_action(action);
}

/// What the View and Window menus picked.
#[derive(Clone, Copy)]
enum ViewCmd {
    ZoomIn,
    ZoomOut,
    Standard,
    ChordDiagrams,
    Multirests,
    AllTracks,
    FocusTrack,
    Horizontal,
    DesignMode,
    Track(usize),
    Inspector,
    Panels,
    Tools,
    LoopSelection,
    ClearLoop,
    Paper,
    Language(i18n::LanguageChoice),
    CheckUpdates,
    ToggleAutoUpdates,
    Dialog(dialogs::Open),
}

fn menu_item(ui: &mut Ui, picked: &Cell<Option<ViewCmd>>, label: impl Into<String>, shortcut: Option<&'static str>, enabled: bool, cmd: ViewCmd) {
    let mut item = MenuItem::new(label.into()).enabled(enabled);
    if let Some(shortcut) = shortcut {
        item = item.shortcut(shortcut);
    }
    if item.show(ui).ran {
        picked.set(Some(cmd));
    }
}

/// The shortcut each dialog opens with, if it has one.
fn dialog_shortcut(kind: dialogs::Open) -> Option<&'static str> {
    match kind {
        dialogs::Open::BarCheck => Some("F4"),
        dialogs::Open::GraceNote => Some("Ctrl+G"),
        dialogs::Open::Lyrics => Some("Ctrl+L"),
        _ => None,
    }
}

fn view_menu<'a>(state: &'a State, picked: &'a Cell<Option<ViewCmd>>) -> MenuTitle<'a> {
    let open = state.open.as_ref();
    let has = open.is_some();
    let (zoom, standard) = open.map_or((1.0, true), |o| (o.view.zoom(), o.view.standard()));
    let (chords, all_tracks, focus, horiz, design) = open.map_or((true, false, false, false, false), |o| {
        (o.view.show_chord_diagrams(), o.view.show_all_tracks(), o.view.focus_active_track(), o.view.horizontal_mode(), o.view.design_mode())
    });
    let multirests = open.is_some_and(|o| o.view.multirests());
    let (track, tracks) = open.map_or((0, 0), |o| (o.track, o.doc.score().tracks.len()));
    let selection = open.is_some_and(|o| o.doc.editor().selection().is_some());
    let dark = state.dark_paper();
    let (inspector, dock, tools) = (state.docks.inspector, state.docks.dock_open(), state.tools_open);
    MenuTitle::new(state.tr("View"), move |ui| {
        menu_item(ui, picked, state.tr("Zoom in"), None, has && zoom < score_view::ZOOM_MAX, ViewCmd::ZoomIn);
        menu_item(ui, picked, state.tr(if dark { "Light paper" } else { "Dark paper" }), None, true, ViewCmd::Paper);
        menu_item(ui, picked, state.tr("Zoom out"), None, has && zoom > score_view::ZOOM_MIN, ViewCmd::ZoomOut);
        menu_item(ui, picked, state.tr(if standard { "Hide standard notation" } else { "Show standard notation" }), None, has, ViewCmd::Standard);
        menu_item(ui, picked, state.tr(if chords { "Hide chord diagrams" } else { "Show chord diagrams" }), None, has, ViewCmd::ChordDiagrams);
        menu_item(ui, picked, state.tr(if multirests { "Show every bar" } else { "Group empty bars" }), None, has, ViewCmd::Multirests);
        menu_item(
            ui,
            picked,
            state.tr(if all_tracks { "Single-track view" } else { "Multi-track view" }),
            None,
            has && tracks > 1,
            ViewCmd::AllTracks,
        );
        menu_item(
            ui,
            picked,
            state.tr(if focus { "Unfocus active track" } else { "Focus active track" }),
            None,
            has && all_tracks,
            ViewCmd::FocusTrack,
        );
        menu_item(ui, picked, state.tr(if horiz { "Page view" } else { "Horizontal view" }), None, has, ViewCmd::Horizontal);
        menu_item(ui, picked, state.tr(if design { "Exit design mode" } else { "Design mode" }), None, has, ViewCmd::DesignMode);
        menu_item(ui, picked, state.tr("Previous track"), None, track > 0, ViewCmd::Track(track.saturating_sub(1)));
        menu_item(ui, picked, state.tr("Next track"), None, track + 1 < tracks, ViewCmd::Track(track + 1));
        menu_item(ui, picked, state.tr(if inspector { "Hide inspector" } else { "Show inspector" }), Some("F5"), has, ViewCmd::Inspector);
        menu_item(ui, picked, state.tr(if dock { "Hide panels" } else { "Show panels" }), Some("F9"), has, ViewCmd::Panels);
        menu_item(ui, picked, state.tr(if tools { "Hide tools" } else { "Show tools" }), None, true, ViewCmd::Tools);
        menu_item(ui, picked, state.tr("Loop the selected bars"), None, selection, ViewCmd::LoopSelection);
        menu_item(ui, picked, state.tr("Stop looping"), None, has, ViewCmd::ClearLoop);
    })
}

/// Enters full screen, or leaves it.
fn toggle_fullscreen(ctx: &egui::Context) {
    let on = ctx.input(|i| i.viewport().fullscreen.unwrap_or(false));
    ctx.send_viewport_cmd(egui::ViewportCommand::Fullscreen(!on));
}

fn menu_slot(ui: &mut Ui, _: &mut BodyCx<'_>, state: &mut State) {
    let picked = Cell::new(None);
    let file_picked = Cell::new(None);
    let fullscreen = ui.ctx().input(|i| i.viewport().fullscreen.unwrap_or(false));
    let fullscreen_picked = Cell::new(false);
    let has = state.open.is_some();
    let active_lang = state.language_choice();
    let view = view_menu(state, &picked);
    let window = MenuTitle::new(state.tr("Window"), |ui| {
        for kind in dialogs::Open::ALL {
            menu_item(ui, &picked, state.tr(kind.label()), dialog_shortcut(kind), has, ViewCmd::Dialog(kind));
        }
        let label = state.tr(if fullscreen { "Exit full screen" } else { "Full screen" });
        if MenuItem::new(label).shortcut("F11").show(ui).ran {
            fullscreen_picked.set(true);
        }
    });
    let language = MenuTitle::new(state.tr("Language"), |ui| {
        for choice in i18n::LanguageChoice::ALL {
            if MenuItem::new(state.tr(choice.label())).radio_mark(choice == active_lang).show(ui).ran {
                picked.set(Some(ViewCmd::Language(choice)));
            }
        }
    });
    let help = help_menu(state, &picked);
    let file = state.file_menu(&file_picked);
    if let Some(id) = commands::Commands::menu_bar(ui, state.open.as_ref().map(|o| &o.doc), file, vec![view, window, language, help])
        && let Some(open) = &mut state.open
    {
        state.commands.dispatch(&mut open.doc, id);
        state.sync();
    }
    if let Some(cmd) = picked.get() {
        state.run_view(cmd);
    }
    if let Some(cmd) = file_picked.take() {
        state.run(cmd);
    }
    if fullscreen_picked.get() {
        toggle_fullscreen(ui.ctx());
    }
}

fn help_menu<'a>(state: &'a State, picked: &'a Cell<Option<ViewCmd>>) -> MenuTitle<'a> {
    let auto_check = state.files.prefs().check_updates;
    MenuTitle::new(state.tr("Help"), move |ui| {
        menu_item(ui, picked, state.tr("Check for Updates…"), None, true, ViewCmd::CheckUpdates);
        if MenuItem::new(state.tr("Automatic Update Checks")).check(auto_check).show(ui).ran {
            picked.set(Some(ViewCmd::ToggleAutoUpdates));
        }
        menu_item(ui, picked, format!("{TITLE} v{}", env!("CARGO_PKG_VERSION")), None, false, ViewCmd::CheckUpdates);
    })
}

/// Lays a palette or inspector out in a column beside the score, at most a third of the window wide.
fn side_panel<R>(ui: &mut Ui, width: f32, add: impl FnOnce(&mut Ui) -> R) -> R {
    let width = width.min(ui.ctx().content_rect().width() / 3.0);
    let size = egui::vec2(width, ui.available_height());
    ui.allocate_ui_with_layout(size, egui::Layout::top_down(egui::Align::Min), |ui| {
        egui::Frame::new()
            .inner_margin(egui::Margin::symmetric(8, 4))
            .show(ui, |ui| {
                ui.set_width(width - 16.0);
                add(ui)
            })
            .inner
    })
    .inner
}

/// Keeps a bottom panel to at most 45 % of the window, so the score stays in sight.
fn limit_height(ui: &mut Ui) {
    ui.set_max_height(ui.ctx().content_rect().height() * 0.45);
}

fn palette_slot(ui: &mut Ui, _: &mut BodyCx<'_>, state: &mut State) {
    let outcome =
        state.open.as_ref().map(|open| side_panel(ui, PALETTE_WIDTH, |ui| ui.push_id(open.id, |ui| edit_palette::show(ui, &open.doc)).inner));
    let Some(outcome) = outcome else { return };
    if let (Some(request), Some(open)) = (outcome.request, &mut state.open) {
        state.commands.exec(&mut open.doc, request.id, &request.args);
        state.sync();
    }
    if let Some(kind) = outcome.dialog {
        dialogs::open(&mut state.dialogs, kind);
    }
}

fn inspector_slot(ui: &mut Ui, _: &mut BodyCx<'_>, state: &mut State) {
    let Some(open) = &mut state.open else { return };
    let mut tunings = state.files.prefs().custom_tunings.clone();
    let saved = tunings.clone();
    let out = side_panel(ui, INSPECTOR_WIDTH, |ui| ui.push_id(open.id, |ui| panels::show_inspector(ui, &mut open.doc, &mut tunings)).inner);
    state.apply(out);
    if tunings != saved {
        state.change_prefs(|p| p.custom_tunings = tunings);
    }
}

fn dock_slot(ui: &mut Ui, _: &mut BodyCx<'_>, state: &mut State) {
    let playback_bar = state.playback_position().map(|(b, _)| b);
    let loop_bars = state.transport.settings.loop_bars;
    let sounding = state.sounding();
    let State { open, docks, .. } = state;
    let Some(open) = open else { return };
    if docks.dock.is_some() && docks.tracks_open {
        ui.set_max_height(ui.ctx().content_rect().height() * 0.6);
    } else {
        limit_height(ui);
    }
    if docks.dock.is_some() {
        ui.set_min_height(DOCK_HEIGHT.min(ui.available_height()));
    }
    let out = docks.show_dock(ui, &mut open.doc, &mut open.view, (playback_bar, sounding), loop_bars);
    state.apply(out);
}

fn tools_panel(ui: &mut Ui, _: &mut BodyCx<'_>, state: &mut State) {
    limit_height(ui);
    egui::ScrollArea::vertical().show(ui, |ui| {
        if let Some(open) = &state.open {
            let bars = i32::try_from(open.doc.score().master_bars.len()).unwrap_or(i32::MAX);
            ui.collapsing(state.tr("Transport"), |ui| state.transport.show_panel(ui, bars));
        }
        state.tools.show(ui, &mut state.transport);
    });
    if state.tools.take_pick_backing() {
        state.pick_backing();
    }
}

fn body(ui: &mut Ui, cx: &mut BodyCx<'_>, state: &mut State) {
    let outcome = dialogs::show(cx, &mut state.dialogs, state.open.as_mut().map(|o| &mut o.doc));
    if outcome.problem.is_some() {
        state.problem = outcome.problem;
    }
    if outcome.changed {
        state.interrupt();
    }
    let playback = state.playback_position();
    let loop_bars = state.transport.settings.loop_bars;
    let dark_paper = state.dark_paper();
    let covered = state.covered();
    let Some(open) = &mut state.open else { return };
    open.view.set_dark(dark_paper);
    // A command or an undo may have moved, added or deleted the current track: the editor's cursor knows where it is.
    open.track = open.doc.editor().cursor().track_index;
    open.view.set_track(open.track);
    if covered || outcome.closed {
        state.focus_back = 3;
    } else if state.focus_back > 0 {
        // The closing window still covers the app for a frame, which drops a focus asked for under it.
        state.focus_back -= 1;
        open.view.claim_focus();
        ui.ctx().request_repaint();
    }
    let switched_track = ui.push_id(open.id, |ui| open.view.show(ui, open.doc.editor_mut(), playback, loop_bars)).inner;
    if let Some(sources) = open.view.take_renumbered() {
        state.docks.mix.follow(&sources);
    }
    // A click on a beat moves the playhead there, or where the next Play starts (Kotlin `onCellTap`: only with the palette closed).
    if let Some(place) = open.view.tapped()
        && (!state.commands.panel_open || state.transport.active())
    {
        state.transport.seek(open.doc.score(), open.track, place);
    }
    if let Some(track) = switched_track {
        state.set_track(track);
    }
}

struct App {
    state: State,
}

impl ShellApp for App {
    fn frame_input(&mut self) -> FrameInput {
        i18n::set_thread_language(Some(self.state.language_choice()));
        FrameInput::new(root_env()).host(i18n::host())
    }

    fn close_requested(&mut self) -> CloseDecision {
        self.state.close_requested()
    }

    fn ui(&mut self, ui: &mut Ui) {
        i18n::set_thread_language(Some(self.state.language_choice()));
        theme_text(ui);
        self.state.system_dark = ui.visuals().dark_mode;
        if self.state.playing() {
            ui.ctx().request_repaint_after(Duration::from_millis(50));
        }
        self.state.docks.handle_keys(ui);
        if ui.input(|i| keymap::fullscreen_pressed(&i.events)) {
            toggle_fullscreen(ui.ctx());
        }
        if self.state.docks.take_mix_changed() {
            let mix = self.state.docks.mix_state();
            self.state.transport.set_mix(mix);
        }
        // Space belongs to a focused control (a button presses itself with it) or text field; only free Space, or Space on
        // the score, plays.
        let space_free = score_view::keys_free(ui.ctx()) && !self.state.update.is_open();
        if space_free && ui.input(|i| i.key_pressed(egui::Key::Space)) && self.state.open.is_some() {
            self.state.toggle_play();
        }
        if self.state.open.is_some() && score_view::keys_free(ui.ctx()) {
            let dialog = ui.input_mut(|i| {
                if i.consume_key(egui::Modifiers::NONE, egui::Key::F4) {
                    Some(dialogs::Open::BarCheck)
                } else if i.consume_key(egui::Modifiers::COMMAND, egui::Key::G) {
                    Some(dialogs::Open::GraceNote)
                } else if i.consume_key(egui::Modifiers::COMMAND, egui::Key::L) {
                    Some(dialogs::Open::Lyrics)
                } else {
                    None
                }
            });
            if let Some(kind) = dialog {
                dialogs::open(&mut self.state.dialogs, kind);
            }
        }
        if let Some(open) = &mut self.state.open {
            self.state.commands.handle_keys(ui.ctx(), &mut open.doc);
            self.state.sync();
        }
        self.state.arrange_panels(ui.ctx().content_rect().width());
        let title = self.state.window_title(TITLE);
        let dropped = DropVeil::new(self.state.tr("Drop a score, SoundFont (.sf2), or backing track"))
            .show_with_files(ui, |ui, _| {
                AppShell::new(WindowKey::main())
                    .window_title(title.clone())
                    .top(Slot::new("menu").size(SlotSize::OptionsBar), |_| None, menu_slot)
                    .top(Slot::new("studio").size(SlotSize::Content), |_| None, studio_options_bar)
                    .top(Slot::new("document").visible(self.state.open.is_some()).size(SlotSize::Content), |_| None, document_strip)
                    .start(Slot::new("palette").visible(self.state.commands.panel_open).size(SlotSize::Content), |_| None, palette_slot)
                    .bottom(
                        Slot::new("dock").size(SlotSize::Content).label(self.state.tr("Panels")).visible(self.state.docks.dock_open()),
                        |_| None,
                        dock_slot,
                    )
                    .end(
                        Slot::new("inspector").size(SlotSize::Content).label(self.state.tr("Inspector")).visible(self.state.docks.inspector),
                        |_| None,
                        inspector_slot,
                    )
                    .bottom(Slot::new("tools").visible(self.state.tools_open).size(SlotSize::Content), |_| None, tools_panel)
                    .body_label(self.state.tr("Score"))
                    .body(body)
                    .show(ui, &mut self.state);
            })
            .dropped
            .clone();
        self.state.score_for_panels(ui);
        if let Some(open) = &mut self.state.open {
            self.state.commands.overlays(ui, &mut open.doc);
            self.state.sync();
        }
        if self.state.files_take_print_requested()
            && let Some(open) = &self.state.open
        {
            self.state.print.open_for_score(open.doc.score(), open.track, open.view.standard(), &open.name);
        }
        if let Some(status) = self.state.print.show(ui.ctx()) {
            self.state.problem = Some(status);
        }
        let can_start = !self.state.documents().any(|o| o.doc.is_dirty());
        self.state.update.show(ui, can_start);
        for file in dropped.into_iter().flat_map(|files| files.files) {
            self.state.open_dropped(&file);
        }
        self.state.files_frame(ui);
        self.state.announce_changes(ui.ctx());
    }
}

/// egui's own label colour is too faint on the theme's darker panels: plain labels take the theme's text colour.
fn theme_text(ui: &mut Ui) {
    let [r, g, b, a] = Env::of(ui).tokens.color.text.normal.0;
    let text = egui::Color32::from_rgba_unmultiplied(r, g, b, a);
    if ui.visuals().widgets.noninteractive.fg_stroke.color != text {
        ui.visuals_mut().widgets.noninteractive.fg_stroke.color = text;
        ui.ctx().style_mut_of(ui.ctx().theme(), |style| style.visuals.widgets.noninteractive.fg_stroke.color = text);
    }
}

/// The look of the window: craft's theme follows the OS's light or dark, and egui's own widgets follow the theme, so
/// text never lands on a surface of the other mode. Of craft's themes, Pro has neutral greys that are light on a light system
/// and dark on a dark one; its accent is the brand's amber.
fn root_env() -> RootEnv {
    let mut root = RootEnv::default();
    root.values.set(EguiStyle::Theme);
    // The theme's own look tells the shown tab apart by a shade that is hard to see on the dark window.
    root.values.set(craft_ui::tabs::DocumentTabLook::Underline);
    // Read, not named: the types of the mode and the theme are in a crate the app does not depend on.
    if let Ok(system) = serde_json::from_value("system".into()) {
        root.mode = system;
    }
    if let Ok(pro) = serde_json::from_value("craft.pro".into()) {
        root.set_theme(pro);
    }
    root.accent(Some(panels::AMBER.into()))
}

fn main() {
    let mut state = State::default();
    i18n::set_language(i18n::LanguageChoice::from_pref(&state.files.prefs().language));
    let auto_updates = state.files.prefs().check_updates;
    state.update.set_checks_enabled(auto_updates);
    if auto_updates {
        state.update.check_at_start();
    }
    for path in std::env::args_os().skip(1) {
        state.open_file(std::path::Path::new(&path));
    }
    let spec = AppSpec::new("guitarcraft", TITLE, Defaults::new(WINDOW, WINDOW_MIN)).icon(update::ICON_128_PNG);
    if let Err(error) = craft_ui::shell::app::run(spec, move |ctx| {
        fonts::install(ctx);
        state.files.attach(ctx);
        App { state }
    }) {
        eprintln!("{error}");
        std::process::exit(1);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn toggling_full_screen_enters_it_and_leaves_it() {
        let sent = |fullscreen: Option<bool>| {
            let mut raw = egui::RawInput::default();
            raw.viewports.insert(egui::ViewportId::ROOT, egui::ViewportInfo { fullscreen, ..Default::default() });
            let mut out = egui::Context::default().run_ui(raw, |ui| toggle_fullscreen(ui.ctx()));
            out.textures_delta.clear();
            let commands = out.viewport_output.get(&egui::ViewportId::ROOT).map(|v| v.commands.clone()).unwrap_or_default();
            commands.into_iter().filter(|c| matches!(c, egui::ViewportCommand::Fullscreen(_))).collect::<Vec<_>>()
        };
        assert_eq!(sent(Some(false)), [egui::ViewportCommand::Fullscreen(true)]);
        assert_eq!(sent(Some(true)), [egui::ViewportCommand::Fullscreen(false)]);
    }

    #[test]
    fn view_menu_loops_the_selected_bars_and_stops_looping() {
        let mut state = State::default();
        let bytes = include_bytes!("../../../../composeApp/src/desktopMain/resources/sample.gp");
        state.open_bytes("sample.gp", bytes);
        let Some(open) = &mut state.open else { panic!("sample did not open") };
        open.doc.editor_mut().extend_selection_to(2, 0);
        let picked = open.doc.editor().selection().map(|s| (s.start().bar_index, s.end().bar_index));
        state.run_view(ViewCmd::LoopSelection);
        let looped = state.transport.settings.loop_bars.map(|(a, b)| (a as usize, b as usize));
        assert_eq!(looped, picked);
        assert!(looped.is_some_and(|(a, b)| a < b), "the selection spans bars");
        state.run_view(ViewCmd::ClearLoop);
        assert_eq!(state.transport.settings.loop_bars, None);
    }

    #[test]
    fn view_menu_groups_empty_bars_on_the_open_score_only() {
        let mut state = State::default();
        state.run_view(ViewCmd::Multirests);
        let bytes = include_bytes!("../../../../composeApp/src/desktopMain/resources/sample.gp");
        state.open_bytes("sample.gp", bytes);
        assert!(state.open.as_ref().is_some_and(|o| !o.view.multirests()), "off as in the Kotlin app");
        state.run_view(ViewCmd::Multirests);
        assert!(state.open.as_ref().is_some_and(|o| o.view.multirests()));
        state.run_view(ViewCmd::Multirests);
        assert!(state.open.as_ref().is_some_and(|o| !o.view.multirests()));
    }
}
