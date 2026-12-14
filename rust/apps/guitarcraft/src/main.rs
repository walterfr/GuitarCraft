//! GuitarCraft on the desktop: a score's pages, its tracks and playback through the default audio output.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod commands;
mod dialogs;
mod edit_palette;
mod files;
mod keymap;
mod panels;
mod score_view;
mod settings;
mod tools;
mod transport;

use craft_behavior::placement::Defaults;
use craft_ui::buttons::{Button, ToggleButton};
use craft_ui::contract::{Bind, BodyCx, Props as _, Show as _};
use craft_ui::popover::DropVeil;
use craft_ui::runtime::drag::OsFile;
use craft_ui::runtime::env::{RootEnv, WindowKey};
use craft_ui::runtime::frame::FrameInput;
use craft_ui::shell::app::{AppSpec, ShellApp};
use craft_ui::shell::embed::CloseDecision;
use craft_ui::shell::{AppShell, Slot, SlotSize};
use egui::Ui;
use guitarcraft_engine::Document;
use std::time::Duration;

const TITLE: &str = "GuitarCraft";
const WINDOW: [f32; 2] = [1200.0, 800.0];
/// Height of the bottom dock.
const DOCK_HEIGHT: f32 = 200.0;
const WINDOW_MIN: [f32; 2] = [640.0, 480.0];

/// What the window shows and plays.
#[derive(Default)]
struct State {
    /// The open score, its file name and its rendered pages for `track`.
    open: Option<Open>,
    /// The last problem, shown in the options bar until the next action.
    problem: Option<String>,
    commands: commands::Commands,
    dialogs: dialogs::Dialogs,
    /// The inspector, the bottom dock and the mixer.
    docks: panels::Docks,
    files: files::Files,
    /// Play/pause/seek/loop/tempo, the output and the backing track.
    transport: transport::Transport,
    tools: tools::Tools,
    tools_open: bool,
}

struct Open {
    name: String,
    /// Where the score was opened from or last saved to.
    path: Option<std::path::PathBuf>,
    doc: Document,
    track: usize,
    view: score_view::ScoreView,
}

impl State {
    fn open_bytes(&mut self, name: &str, bytes: &[u8]) {
        self.stop();
        match Document::from_bytes(bytes) {
            Ok(doc) => {
                let view = score_view::ScoreView::new(doc.score(), 0);
                self.docks.mix = panels::Mix::default();
                self.open = Some(Open { name: name.to_owned(), path: None, doc, track: 0, view });
                self.problem = None;
            }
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
        match (&file.bytes, &file.path) {
            (Some(bytes), _) => self.open_bytes(&file.name, bytes),
            (None, Some(path)) => self.request(files::Action::Path(path.clone())),
            (None, None) => self.problem = Some(format!("{}: the file has no content", file.name)),
        }
    }

    fn set_track(&mut self, track: usize) {
        self.stop();
        if let Some(open) = &mut self.open {
            open.doc.editor_mut().select_track(track);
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

    /// Seeks to the start of `bar` (0-based); the score view calls this when a bar is clicked.
    #[allow(dead_code)]
    fn seek_bar(&mut self, bar: i32) {
        if let Some(open) = &self.open
            && let Err(e) = self.transport.seek_bar(open.doc.score(), bar)
        {
            self.problem = Some(e);
        }
    }

    /// After a command ran: shows its problem, or clears the last one. The score view redraws itself when the score changed.
    fn sync(&mut self) {
        if self.commands.take_dirty() {
            self.problem = self.commands.error.take();
            // The player holds the sequence built when it started; an edit makes it stale.
            self.stop();
        }
    }

    /// Applies what a panel did: shows the track it picked. The score view redraws itself after an edit.
    fn apply(&mut self, out: panels::Outcome) {
        if let Some(track) = out.track {
            self.set_track(track);
        } else if out.edited {
            self.stop();
        }
    }

    fn stop(&mut self) {
        self.transport.stop();
    }

    /// The (bar, beat), both from 0, while playing or paused.
    fn playback_position(&self) -> Option<(i32, i32)> {
        if self.transport.active() { self.transport.position() } else { None }
    }

    /// "Bar 3, beat 2" while playing or paused.
    fn position(&self) -> Option<String> {
        if !self.transport.active() {
            return None;
        }
        let (bar, beat) = self.transport.position()?;
        Some(format!("Bar {}, beat {}", bar + 1, beat + 1))
    }
}

fn options_bar(ui: &mut Ui, _: &mut BodyCx<'_>, state: &mut State) {
    ui.horizontal(|ui| {
        state.file_menu(ui);
        if state.open.is_some() {
            state.prepare_audio();
        }
        if let Some(problem) = state.transport.show_bar(ui, state.open.as_ref().map(|o| o.doc.score())) {
            state.problem = Some(problem);
        }
        let mut tools_open = state.tools_open;
        ToggleButton::new("Tools", Bind::bound(&mut tools_open)).id_salt("tools").show(ui);
        state.tools_open = tools_open;
        if let Some(open) = &state.open {
            let tracks = open.doc.score().tracks.len();
            let track = open.track;
            if Button::new("Previous track").enabled(track > 0).show(ui).clicked() {
                state.set_track(track - 1);
            }
            if Button::new("Next track").enabled(track + 1 < tracks).show(ui).clicked() {
                state.set_track(track + 1);
            }
        }
        if let Some(open) = &mut state.open {
            view_controls(ui, &mut open.view);
        }
        let status = match (&state.problem, &state.open) {
            (Some(problem), _) => problem.clone(),
            (None, Some(open)) => {
                let track = open.doc.score().tracks.get(open.track).map_or_else(String::new, |t| t.name.clone());
                let position = state.position().map_or_else(String::new, |p| format!(" · {p}"));
                format!("{} · Track {}: {track}{position}", open.name, open.track + 1)
            }
            (None, None) => "Drop a score (.gp, .gp5, .gpx, .musicxml, …) on the window.".to_owned(),
        };
        ui.label(status);
        if state.open.is_some() {
            if Button::new("Inspector (F5)").show(ui).clicked() {
                state.docks.inspector = !state.docks.inspector;
            }
            if Button::new("Panels (F9)").show(ui).clicked() {
                state.docks.toggle(panels::DockTab::Fretboard);
            }
        }
    });
    // Temporary entry points until the keymap and menus open the dialogs (F4, Ctrl+G, Ctrl+L, ...).
    ui.horizontal_wrapped(|ui| {
        for kind in dialogs::Open::ALL {
            if Button::new(kind.label()).enabled(state.open.is_some()).show(ui).clicked() {
                dialogs::open(&mut state.dialogs, kind);
            }
        }
    });
}

/// Zoom and standard notation on or off.
fn view_controls(ui: &mut Ui, view: &mut score_view::ScoreView) {
    let zoom = view.zoom();
    if Button::new("Zoom out").enabled(zoom > score_view::ZOOM_MIN).show(ui).clicked() {
        view.zoom_out();
    }
    ui.label(format!("{:.0}%", zoom * 100.0));
    if Button::new("Zoom in").enabled(zoom < score_view::ZOOM_MAX).show(ui).clicked() {
        view.zoom_in();
    }
    let notation = if view.standard() { "Standard notation: on" } else { "Standard notation: off" };
    if Button::new(notation).show(ui).clicked() {
        view.toggle_standard();
    }
}

fn menu_slot(ui: &mut Ui, _: &mut BodyCx<'_>, state: &mut State) {
    if let Some(id) = commands::Commands::menu_bar(ui, state.open.as_ref().map(|o| &o.doc))
        && let Some(open) = &mut state.open
    {
        state.commands.dispatch(&mut open.doc, id);
        state.sync();
    }
}

fn palette_slot(ui: &mut Ui, _: &mut BodyCx<'_>, state: &mut State) {
    let request = state.open.as_ref().and_then(|open| edit_palette::show(ui, &open.doc));
    if let (Some(request), Some(open)) = (request, &mut state.open) {
        state.commands.exec(&mut open.doc, request.id, &request.args);
        state.sync();
    }
}

fn inspector_slot(ui: &mut Ui, _: &mut BodyCx<'_>, state: &mut State) {
    let Some(open) = &mut state.open else { return };
    let out = panels::show_inspector(ui, &mut open.doc);
    state.apply(out);
}

fn dock_slot(ui: &mut Ui, _: &mut BodyCx<'_>, state: &mut State) {
    let State { open, docks, .. } = state;
    let Some(open) = open else { return };
    ui.set_min_height(DOCK_HEIGHT);
    let out = docks.show_dock(ui, &mut open.doc);
    state.apply(out);
}

fn tools_panel(ui: &mut Ui, _: &mut BodyCx<'_>, state: &mut State) {
    egui::ScrollArea::vertical().show(ui, |ui| {
        if let Some(open) = &state.open {
            let bars = i32::try_from(open.doc.score().master_bars.len()).unwrap_or(i32::MAX);
            ui.collapsing("Transport", |ui| state.transport.show_panel(ui, bars));
        }
        state.tools.show(ui, &mut state.transport);
    });
}

fn body(ui: &mut Ui, cx: &mut BodyCx<'_>, state: &mut State) {
    let outcome = dialogs::show(cx, &mut state.dialogs, state.open.as_mut().map(|o| &mut o.doc));
    if outcome.problem.is_some() {
        state.problem = outcome.problem;
    }
    if outcome.changed {
        state.stop();
    }
    let playback = state.playback_position();
    if let Some(open) = &mut state.open {
        open.view.show(ui, open.doc.editor_mut(), playback);
    }
}

struct App {
    state: State,
}

impl ShellApp for App {
    fn frame_input(&mut self) -> FrameInput {
        FrameInput::new(RootEnv::default())
    }

    fn close_requested(&mut self) -> CloseDecision {
        self.state.close_requested()
    }

    fn ui(&mut self, ui: &mut Ui) {
        if self.state.playing() {
            ui.ctx().request_repaint_after(Duration::from_millis(100));
        }
        self.state.docks.handle_keys(ui);
        if self.state.docks.take_mix_changed() {
            let mix = self.state.docks.mix_state();
            self.state.transport.set_mix(mix);
        }
        // Space belongs to a focused control (a button presses itself with it) or text field; only free Space plays.
        let space_free = !ui.ctx().egui_wants_keyboard_input() && ui.memory(|m| m.focused().is_none());
        if space_free && ui.input(|i| i.key_pressed(egui::Key::Space)) && self.state.open.is_some() {
            self.state.toggle_play();
        }
        if let Some(open) = &mut self.state.open {
            self.state.commands.handle_keys(ui.ctx(), &mut open.doc);
            self.state.sync();
        }
        let title = self.state.window_title(TITLE);
        let dropped = DropVeil::new("Drop a score to open it")
            .show_with_files(ui, |ui, _| {
                AppShell::new(WindowKey::main())
                    .window_title(title.clone())
                    .top(Slot::new("menu").size(SlotSize::OptionsBar), |_| None, menu_slot)
                    .options_bar(true, |_| None, options_bar)
                    .start(Slot::new("palette").visible(self.state.commands.panel_open).size(SlotSize::RailWidth), |_| None, palette_slot)
                    .bottom(Slot::new("dock").size(SlotSize::Content).label("Panels").visible(self.state.docks.dock.is_some()), |_| None, dock_slot)
                    .end(
                        Slot::new("inspector").size(SlotSize::Content).label("Inspector").visible(self.state.docks.inspector),
                        |_| None,
                        inspector_slot,
                    )
                    .bottom(Slot::new("tools").visible(self.state.tools_open).size(SlotSize::Content), |_| None, tools_panel)
                    .body_label("Score")
                    .body(body)
                    .show(ui, &mut self.state);
            })
            .dropped
            .clone();
        if let Some(open) = &mut self.state.open {
            self.state.commands.overlays(ui, &mut open.doc);
            self.state.sync();
        }
        if let Some(file) = dropped.and_then(|files| files.files.into_iter().next()) {
            self.state.open_dropped(&file);
        }
        self.state.files_frame(ui);
    }
}

fn main() {
    let mut state = State::default();
    if let Some(path) = std::env::args_os().nth(1) {
        state.open_file(std::path::Path::new(&path));
    }
    let spec = AppSpec::new("guitarcraft", TITLE, Defaults::new(WINDOW, WINDOW_MIN));
    if let Err(error) = craft_ui::shell::app::run(spec, move |ctx| {
        state.files.attach(ctx);
        App { state }
    }) {
        eprintln!("{error}");
        std::process::exit(1);
    }
}
