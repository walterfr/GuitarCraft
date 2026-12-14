//! GuitarCraft on the desktop: a score's pages, its tracks and playback through the default audio output.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod score_view;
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
use craft_ui::shell::{AppShell, Slot, SlotSize};
use egui::Ui;
use guitarcraft_engine::Document;
use std::time::Duration;

const TITLE: &str = "GuitarCraft";
const WINDOW: [f32; 2] = [1200.0, 800.0];
const WINDOW_MIN: [f32; 2] = [640.0, 480.0];

/// What the window shows and plays.
#[derive(Default)]
struct State {
    /// The open score, its file name and its rendered pages for `track`.
    open: Option<Open>,
    /// The last problem, shown in the options bar until the next action.
    problem: Option<String>,
    /// Play/pause/seek/loop/tempo, the output and the backing track.
    transport: transport::Transport,
    tools: tools::Tools,
    tools_open: bool,
}

struct Open {
    name: String,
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
                self.open = Some(Open { name: name.to_owned(), doc, track: 0, view });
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
            (None, Some(path)) => self.open_path(path),
            (None, None) => self.problem = Some(format!("{}: the file has no content", file.name)),
        }
    }

    fn set_track(&mut self, track: usize) {
        self.stop();
        if let Some(open) = &mut self.open {
            open.track = track;
            open.view = score_view::ScoreView::new(open.doc.score(), track);
        }
    }

    fn playing(&self) -> bool {
        self.transport.playing()
    }

    fn toggle_play(&mut self) {
        if let Some(open) = &self.open
            && let Err(e) = self.transport.toggle_play(open.doc.score())
        {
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

    fn stop(&mut self) {
        self.transport.stop();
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
    });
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

fn body(ui: &mut Ui, _: &mut BodyCx<'_>, state: &mut State) {
    if let Some(open) = &state.open {
        open.view.show(ui);
    }
}

struct App {
    state: State,
}

impl ShellApp for App {
    fn frame_input(&mut self) -> FrameInput {
        FrameInput::new(RootEnv::default())
    }

    fn ui(&mut self, ui: &mut Ui) {
        if self.state.playing() {
            ui.ctx().request_repaint_after(Duration::from_millis(100));
        }
        if ui.input(|i| i.key_pressed(egui::Key::Space)) && self.state.open.is_some() {
            self.state.toggle_play();
        }
        let title = self.state.open.as_ref().map_or_else(|| TITLE.to_owned(), |o| format!("{} — {TITLE}", o.name));
        let dropped = DropVeil::new("Drop a score to open it")
            .show_with_files(ui, |ui, _| {
                AppShell::new(WindowKey::main())
                    .window_title(title.clone())
                    .options_bar(true, |_| None, options_bar)
                    .bottom(Slot::new("tools").visible(self.state.tools_open).size(SlotSize::Content), |_| None, tools_panel)
                    .body_label("Score")
                    .body(body)
                    .show(ui, &mut self.state);
            })
            .dropped
            .clone();
        if let Some(file) = dropped.and_then(|files| files.files.into_iter().next()) {
            self.state.open_dropped(&file);
        }
    }
}

fn main() {
    let mut state = State::default();
    if let Some(path) = std::env::args_os().nth(1) {
        state.open_path(std::path::Path::new(&path));
    }
    let spec = AppSpec::new("guitarcraft", TITLE, Defaults::new(WINDOW, WINDOW_MIN));
    if let Err(error) = craft_ui::shell::app::run(spec, move |_| App { state }) {
        eprintln!("{error}");
        std::process::exit(1);
    }
}
