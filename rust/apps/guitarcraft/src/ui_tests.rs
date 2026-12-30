//! Whole-window UI tests: the app's frame runs headless in craft-ui's test fixture (the same egui accessibility tree
//! `egui_kittest` reads, without a GPU), and the tests query controls by accessible label and role.

use crate::{App, State, dialogs, panels};
use craft_ui::runtime::access::Role;
use craft_ui::shell::app::ShellApp as _;
use craft_ui::testing::Fixture;
use craft_ui::testing::focus::AccessActionKind;
use egui::{Key, Modifiers, Pos2, Vec2};
use guitarcraft_model::Duration;
use std::cell::RefCell;
use std::rc::Rc;

const SAMPLE: &[u8] = include_bytes!("../../../../composeApp/src/desktopMain/resources/sample.gp");

fn window(open_sample: bool) -> (Rc<RefCell<App>>, Fixture) {
    window_sized(open_sample, Vec2::new(1400.0, 900.0))
}

fn window_sized(open_sample: bool, size: Vec2) -> (Rc<RefCell<App>>, Fixture) {
    // The tests of one panel start with none open; `a_score_opens_with_the_panels_around_it` starts as a new user does.
    window_with_panels(open_sample, size, Some([false; 3]))
}

/// The window of a user who left the palette, the inspector and the tracks as `panels` says, or never touched them.
fn window_with_panels(open_sample: bool, size: Vec2, panels: Option<[bool; 3]>) -> (Rc<RefCell<App>>, Fixture) {
    let mut state = State { lang_override: Some(crate::i18n::LanguageChoice::En), ..State::default() };
    state.change_prefs(|p| p.panels = panels);
    if open_sample {
        state.open_bytes("sample.gp", SAMPLE);
        assert!(state.open.is_some(), "the sample opens: {:?}", state.problem);
    }
    let app = Rc::new(RefCell::new(App { state }));
    let shown = Rc::clone(&app);
    let mut fixture = Fixture::new(move |ui| shown.borrow_mut().ui(ui));
    fixture.room(size).settle();
    (app, fixture)
}

fn press(fixture: &mut Fixture, key: Key, modifiers: Modifiers) {
    fixture.key(key, modifiers).settle();
}

fn click_label(fixture: &mut Fixture, label: &str) {
    let target = fixture.by_label(label).unwrap_or_else(|| panic!("missing control {label:?}"));
    fixture.click(&target).settle();
}

fn dialog_open(fixture: &Fixture) -> bool {
    !fixture.by_role(Role::DIALOG).is_empty()
}

fn cursor_info(app: &Rc<RefCell<App>>) -> (usize, usize, Option<i32>, Option<Duration>) {
    let borrowed = app.borrow();
    let open = borrowed.state.open.as_ref().expect("open score");
    let c = open.doc.editor().cursor();
    let beat = open
        .doc
        .score()
        .tracks
        .get(c.track_index)
        .and_then(|t| t.bars.get(c.bar_index))
        .and_then(|b| b.voices.get(c.voice_index))
        .and_then(|v| v.beats.get(c.beat_index));
    let fret = beat.and_then(|b| b.notes.iter().find(|n| n.string == c.string)).map(|n| n.fret);
    (c.bar_index, c.voice_index, fret, beat.map(|b| b.duration))
}

fn current_track_grand_staff(app: &Rc<RefCell<App>>) -> bool {
    let borrowed = app.borrow();
    let open = borrowed.state.open.as_ref().expect("open score");
    open.doc.score().tracks[open.doc.editor().cursor().track_index].grand_staff
}

#[test]
fn the_sample_frame_runs_and_the_menu_bar_lists_edit_view_and_window() {
    let (app, fixture) = window(true);
    for menu in ["Edit", "View", "Window"] {
        assert!(fixture.by_label(menu).is_some(), "the menu bar has {menu}");
    }
    assert!(app.borrow().state.open.is_some());
}

#[test]
fn dialog_shortcuts_open_their_dialogs() {
    for (key, modifiers, kind) in [
        (Key::F4, Modifiers::NONE, dialogs::Open::BarCheck),
        (Key::L, Modifiers::COMMAND, dialogs::Open::Lyrics),
        (Key::G, Modifiers::COMMAND, dialogs::Open::GraceNote),
    ] {
        let (_, mut fixture) = window(true);
        assert!(!dialog_open(&fixture));
        press(&mut fixture, key, modifiers);
        assert!(dialog_open(&fixture), "{key:?} opens {}", kind.label());
        assert!(fixture.by_label(kind.label()).is_some() || !fixture.by_role(Role::DIALOG).is_empty());
    }
}

#[test]
fn f5_shows_the_inspector_and_f9_the_dock() {
    let (app, mut fixture) = window(true);
    assert!(!app.borrow().state.docks.inspector && app.borrow().state.docks.dock.is_none());
    press(&mut fixture, Key::F5, Modifiers::NONE);
    press(&mut fixture, Key::F9, Modifiers::NONE);
    assert!(app.borrow().state.docks.inspector, "F5 toggles the inspector");
    assert!(app.borrow().state.docks.dock.is_some(), "F9 opens the dock");
    assert!(fixture.by_label("Close dock").is_some(), "the dock renders its controls");
    assert!(fixture.by_label("Fretboard").is_some());
    press(&mut fixture, Key::F5, Modifiers::NONE);
    assert!(!app.borrow().state.docks.inspector, "F5 again hides it");
}

#[test]
fn mute_solo_and_volume_in_a_track_s_row_change_the_mix_state() {
    let (app, mut fixture) = window(true);
    press(&mut fixture, Key::F9, Modifiers::NONE);
    click_label(&mut fixture, "Tracks");
    assert!(app.borrow().state.docks.mix_state().muted_tracks.is_empty());
    click_label(&mut fixture, "Mute, Lead Guitar");
    assert!(app.borrow().state.docks.mix_state().muted_tracks.contains(&0), "track 1 is muted");
    click_label(&mut fixture, "Solo, Bass");
    assert!(app.borrow().state.docks.mix_state().solo_tracks.contains(&1), "track 2 is solo");
    let volume = fixture.by_label("Volume, Bass").expect("a volume slider");
    fixture.access(AccessActionKind::Focus, &volume).settle();
    press(&mut fixture, Key::ArrowLeft, Modifiers::NONE);
    assert!(app.borrow().state.docks.mix_state().track_volumes.get(&1).is_some_and(|v| *v < 1.0), "Left turns track 2 down");
}

#[test]
fn a_track_s_row_pans_and_equalizes_and_the_last_row_is_the_master() {
    let (app, mut fixture) = window(true);
    press(&mut fixture, Key::F8, Modifiers::NONE);
    let arrow = |fixture: &mut Fixture, label: &str, key: Key| {
        let control = fixture.by_label(label).unwrap_or_else(|| panic!("missing control {label:?}"));
        fixture.access(AccessActionKind::Focus, &control).settle();
        press(fixture, key, Modifiers::NONE);
    };
    arrow(&mut fixture, "Pan, Bass", Key::ArrowLeft);
    let mix = app.borrow().state.docks.mix_state();
    assert!(mix.pan(1) < 0.0 && mix.pan(0) == 0.0, "Left pans track 2 to the left");
    arrow(&mut fixture, "Volume, Master", Key::ArrowLeft);
    arrow(&mut fixture, "Pan, Master", Key::ArrowRight);
    let master = app.borrow().state.docks.mix_state().master;
    assert!(master.volume < 1.0 && master.balance > 0.0, "{master:?}");

    {
        let state = &mut app.borrow_mut().state;
        state.transport = crate::transport::Transport::headless(state.open.as_ref().expect("open score").doc.score());
    }
    click_label(&mut fixture, "Equalizer, Bass");
    // egui names a slider by the text beside it.
    let text = fixture.texts().iter().find(|t| t.text == "Low EQ (dB)").expect("the equaliser opens").rect;
    let slider = fixture.by_role(Role::SLIDER).into_iter().find(|s| s.rect.y_range().contains(text.center().y)).expect("a slider");
    fixture.access(AccessActionKind::Focus, &slider).settle();
    press(&mut fixture, Key::ArrowRight, Modifiers::NONE);
    let borrowed = app.borrow();
    let open = borrowed.state.open.as_ref().expect("open score");
    let low = |track: usize| open.doc.score().tracks[track].fx.low_db;
    assert!(low(1) > 0.0 && low(0) == 0.0, "the equaliser is of the row's track, not of the current one");
    assert!(borrowed.state.transport.active(), "the player goes on with the new sound");
}

#[test]
fn the_tab_strip_opens_shows_and_closes_files() {
    let (app, mut fixture) = window(true);
    let shown = |app: &Rc<RefCell<App>>| app.borrow().state.open.as_ref().map(|o| o.name.clone());
    let new = fixture.by_label("New score").expect("the button of a new score").rect;
    let beside = new.translate(egui::vec2(-new.width(), 0.0));
    let scroll_bar = |s: &egui::Shape| matches!(s, egui::Shape::Rect(r) if r.rect.width() < 5.0 && beside.intersects(r.rect));
    assert!(!fixture.frame_shapes().iter().any(scroll_bar), "the row is as high as its tabs, so they do not scroll");
    click_label(&mut fixture, "New score");
    assert_eq!(shown(&app).as_deref(), Some("Untitled.gp"));
    click_label(&mut fixture, "sample.gp");
    assert_eq!(shown(&app).as_deref(), Some("sample.gp"));
    press(&mut fixture, Key::Tab, Modifiers::COMMAND);
    assert_eq!(shown(&app).as_deref(), Some("Untitled.gp"), "Ctrl+Tab goes to the next");
    click_label(&mut fixture, "Close sample.gp");
    assert_eq!(app.borrow().state.documents().count(), 1);
    press(&mut fixture, Key::W, Modifiers::COMMAND);
    assert!(app.borrow().state.open.is_none(), "Ctrl+W closes the last one, and no panel starts another");
}

#[test]
fn the_mix_and_the_score_follow_a_track_that_is_moved_or_deleted() {
    let (app, mut fixture) = window(true);
    press(&mut fixture, Key::F9, Modifiers::NONE);
    click_label(&mut fixture, "Tracks");
    click_label(&mut fixture, "Mute, Lead Guitar");
    let run = |fixture: &mut Fixture, id: &str| {
        let mut borrowed = app.borrow_mut();
        let state = &mut borrowed.state;
        state.commands.exec(&mut state.open.as_mut().expect("open score").doc, id, &serde_json::json!({}));
        drop(borrowed);
        fixture.settle();
    };
    let muted = || app.borrow().state.docks.mix_state().muted_tracks.into_iter().collect::<Vec<_>>();
    let shown = || app.borrow().state.open.as_ref().map(|o| (o.track, o.view.track()));
    run(&mut fixture, "track.move_down");
    assert_eq!((muted(), shown()), (vec![1], Some((1, 1))), "the mute and the score go along");
    app.borrow_mut().state.set_track(0);
    run(&mut fixture, "track.delete");
    assert_eq!((muted(), shown()), (vec![0], Some((0, 0))), "a track above it was deleted");
    run(&mut fixture, "track.add");
    assert_eq!(muted(), [0], "a new track starts with its own mix");
    app.borrow_mut().state.set_track(0);
    run(&mut fixture, "track.delete");
    assert!(muted().is_empty(), "the mute goes with its track");
}

/// The current (track, bar) and the selected bars, first to last.
fn place(app: &Rc<RefCell<App>>) -> ((usize, usize), Option<(usize, usize)>) {
    let borrowed = app.borrow();
    let editor = borrowed.state.open.as_ref().expect("open score").doc.editor();
    let c = editor.cursor();
    ((c.track_index, c.bar_index), editor.selection().map(|s| (s.start().bar_index, s.end().bar_index)))
}

/// Where the track bar draws the cell of `bar` (from 1) of the track whose row is named `row`.
fn cell(fixture: &Fixture, row: &str, bar: usize) -> Pos2 {
    let column = fixture.by_label(&format!("Go to bar {bar}")).expect("the bar's number");
    let row = fixture.by_label(row).expect("the track's name");
    Pos2::new(column.center().x, row.center().y)
}

#[test]
fn clicks_in_the_track_bar_go_to_the_track_and_bar() {
    let (app, mut fixture) = window(true);
    press(&mut fixture, Key::F8, Modifiers::NONE);
    let third = cell(&fixture, "2 Bass", 3);
    fixture.click_at(third).settle();
    assert_eq!(place(&app), ((1, 2), None));
    assert_eq!(app.borrow().state.open.as_ref().map(|o| o.track), Some(1), "the score shows that track");
    click_label(&mut fixture, "1 Lead Guitar");
    assert_eq!(place(&app), ((0, 2), None), "a name keeps the bar");
    click_label(&mut fixture, "Go to bar 2");
    assert_eq!(place(&app), ((0, 1), None), "a number keeps the track");
}

#[test]
fn dragging_over_cells_selects_whole_bars_both_ways_and_a_double_click_one() {
    let (app, mut fixture) = window(true);
    press(&mut fixture, Key::F8, Modifiers::NONE);
    let (second, fourth) = (cell(&fixture, "2 Bass", 2), cell(&fixture, "2 Bass", 4));
    for (from, to) in [(second, fourth), (fourth, second)] {
        fixture.drag_at(from, to - from).settle();
        assert_eq!(place(&app).1, Some((1, 3)));
        let borrowed = app.borrow();
        let open = borrowed.state.open.as_ref().expect("open score");
        let s = open.doc.editor().selection().expect("a selection");
        let beats = open.doc.score().tracks[1].bars[3].voices[s.voice_index].beats.len();
        assert_eq!((s.track_index, s.start().beat_index, s.end().beat_index), (1, 0, beats - 1), "from the first beat to the last");
    }
    let lead = cell(&fixture, "1 Lead Guitar", 3);
    fixture.click_at(lead).click_at(lead).settle();
    assert_eq!((place(&app).0.0, place(&app).1), (0, Some((2, 2))));
}

#[test]
fn the_arrow_keys_move_in_the_grid_and_enter_goes_there() {
    let (app, mut fixture) = window(true);
    press(&mut fixture, Key::F8, Modifiers::NONE);
    let first = fixture.by_label("Lead Guitar, bar 1, has notes, current").expect("the current cell");
    fixture.access(AccessActionKind::Focus, &first).settle();
    press(&mut fixture, Key::ArrowDown, Modifiers::NONE);
    press(&mut fixture, Key::ArrowRight, Modifiers::NONE);
    assert_eq!(place(&app), ((0, 0), None), "moving does not go there yet");
    press(&mut fixture, Key::Enter, Modifiers::NONE);
    assert_eq!(place(&app), ((1, 1), None));
    press(&mut fixture, Key::ArrowRight, Modifiers::SHIFT);
    press(&mut fixture, Key::ArrowRight, Modifiers::SHIFT);
    assert_eq!(place(&app).1, Some((1, 3)));
}

#[test]
fn the_eyes_follow_the_current_track_or_hide_tracks_from_the_sheet() {
    let (app, mut fixture) = window(true);
    press(&mut fixture, Key::F8, Modifiers::NONE);
    click_label(&mut fixture, "Show in the score, Bass");
    assert_eq!(place(&app).0.0, 1, "in the single-track view the eye makes its track current");
    click_label(&mut fixture, "Multi-track view");
    let shown = |app: &Rc<RefCell<App>>| {
        let borrowed = app.borrow();
        let open = borrowed.state.open.as_ref().expect("open score");
        (0..open.doc.score().tracks.len()).filter(|t| open.view.shows_track(*t)).collect::<Vec<_>>()
    };
    let all = shown(&app);
    assert!(all.len() > 1);
    click_label(&mut fixture, "Show in the score, Bass");
    assert!(!shown(&app).contains(&1));
    assert!(shown(&app).contains(&place(&app).0.0), "the current track is one on the sheet");
    click_label(&mut fixture, "2 Bass");
    assert_eq!(shown(&app), all, "going to a hidden track shows it");
}

#[test]
fn the_tracks_page_is_as_high_as_its_rows() {
    let (_, mut fixture) = window(true);
    press(&mut fixture, Key::F8, Modifiers::NONE);
    let dock = fixture.by_label("Panels").expect("the dock").rect;
    let row = fixture.by_label("1 Lead Guitar").expect("a track row").rect;
    let last = fixture.by_label("2 Bass").expect("a track row").rect;
    assert!(dock.bottom() > last.bottom() + row.height(), "room for the section row");
    assert!(dock.height() < 200.0, "no empty band under two tracks: {dock:?}");
}

#[test]
fn every_dialog_opens_and_closes_with_escape() {
    for kind in dialogs::Open::ALL {
        let (app, mut fixture) = window(true);
        dialogs::open(&mut app.borrow_mut().state.dialogs, kind);
        fixture.idle(3).settle();
        assert!(dialog_open(&fixture) || app.borrow().state.problem.is_some(), "{} opens (or reports why not)", kind.label());
        press(&mut fixture, Key::Escape, Modifiers::NONE);
        assert!(!dialog_open(&fixture), "Escape closes {}", kind.label());
    }
}

#[test]
fn tab_walks_the_focus_through_the_options_bar_buttons() {
    let (_, mut fixture) = window(true);
    let mut seen = Vec::new();
    for _ in 0..12 {
        press(&mut fixture, Key::Tab, Modifiers::NONE);
        if let Some(focus) = fixture.focused()
            && let Some(target) = fixture.target(craft_ui::testing::access::NodeKey::of(focus))
            && let Some(name) = fixture.tree().name_of(target.node)
        {
            seen.push(name.to_owned());
        }
    }
    for wanted in ["Main menu", "Play"] {
        assert!(seen.iter().any(|n| n == wanted), "Tab reaches {wanted}: {seen:?}");
    }
}

#[test]
fn the_file_menu_opens_from_the_menu_bar_and_starts_a_score() {
    let (app, mut fixture) = window(true);
    click_label(&mut fixture, "File");
    for item in ["Open…", "Save", "Export…", "Print…", "Choose SoundFont…"] {
        assert!(fixture.by_label(item).is_some(), "the File menu has {item}");
    }
    click_label(&mut fixture, "New");
    assert_eq!(app.borrow().state.open.as_ref().map(|o| o.name.clone()).as_deref(), Some("Untitled.gp"));
}

type Opener = Box<dyn Fn(&Rc<RefCell<App>>, &mut Fixture)>;

/// Every window that opens over the score, and how: the dialogs of the menu, printing, the palette, the update check and the
/// form of each command that asks for something.
fn every_window() -> Vec<(String, Opener)> {
    let mut all: Vec<(String, Opener)> = Vec::new();
    for kind in dialogs::Open::ALL {
        all.push((
            kind.label().to_owned(),
            Box::new(move |_, fixture| {
                click_label(fixture, "Window");
                click_label(fixture, kind.label());
            }),
        ));
    }
    all.push(("Print".to_owned(), Box::new(|_, fixture| press(fixture, Key::P, Modifiers::COMMAND))));
    all.push(("Command palette".to_owned(), Box::new(|_, fixture| press(fixture, Key::E, Modifiers::COMMAND))));
    all.push((
        "Check for Updates".to_owned(),
        Box::new(|app, fixture| {
            app.borrow_mut().state.update = crate::update::UpdateState::with_source(std::sync::Arc::new(|| Ok(None)));
            click_label(fixture, "Help");
            click_label(fixture, "Check for Updates…");
            let deadline = std::time::Instant::now() + std::time::Duration::from_secs(5);
            while *app.borrow().state.update.status() == craft_update::updater::Status::Checking && std::time::Instant::now() < deadline {
                std::thread::sleep(std::time::Duration::from_millis(5));
                fixture.idle(1);
            }
        }),
    ));
    let (app, _) = window(true);
    let borrowed = app.borrow();
    let doc = &borrowed.state.open.as_ref().expect("open score").doc;
    for command in guitarcraft_engine::commands() {
        if guitarcraft_engine::is_enabled(doc, command.id) && crate::commands::opens_form(command) {
            all.push((
                command.id.to_owned(),
                Box::new(|app, _| {
                    let state = &mut app.borrow_mut().state;
                    state.commands.dispatch(&mut state.open.as_mut().expect("open score").doc, command.id);
                }),
            ));
        }
    }
    all
}

/// What a screen reader cannot tell among the controls of `fixture`, of those under `root` when given: no name, or, in one
/// window, the same name twice.
fn unnamed(fixture: &Fixture, root: Option<craft_ui::testing::access::NodeKey>) -> Vec<String> {
    let tree = fixture.tree();
    let captions: Vec<_> = tree.keys().into_iter().flat_map(|k| tree.labelled_by_key(k)).collect();
    let mut names = std::collections::HashSet::new();
    let mut wrong = Vec::new();
    for key in tree.keys().into_iter().filter(|k| root.is_none_or(|r| within(fixture, *k, r))) {
        let role = tree.role_of(key);
        let control = craft_ui::testing::access::is_interactive(tree, key)
            && ![Some(Role::LABEL), Some(Role::SCROLL_BAR)].contains(&role)
            && !captions.contains(&key);
        if !control && role != Some(Role::PROGRESS_INDICATOR) {
            continue;
        }
        match craft_ui::testing::access::name(tree, key) {
            None if tree.labelled_by_key(key).is_empty() => wrong.push(format!("{role:?} without a name at {:?}", tree.bounds_of(key))),
            // The title bar and the footer both close a dialog.
            Some("Close") => {}
            Some(said) if root.is_some() && !names.insert(said.to_owned()) => wrong.push(format!("two controls named {said:?}")),
            _ => {}
        }
    }
    wrong
}

/// Whether `node` is `ancestor` or inside it.
fn within(fixture: &Fixture, node: craft_ui::testing::access::NodeKey, ancestor: craft_ui::testing::access::NodeKey) -> bool {
    std::iter::successors(Some(node), |n| fixture.tree().parent_of_key(*n)).any(|n| n == ancestor)
}

#[test]
fn every_window_keeps_the_focus_names_its_controls_and_gives_the_focus_back() {
    let mut wrong = Vec::new();
    for (name, open) in every_window() {
        let (app, mut fixture) = window(true);
        open(&app, &mut fixture);
        fixture.idle(3).settle();
        let Some(dialog) = fixture.by_role(Role::DIALOG).first().map(|d| d.node) else {
            wrong.push(format!("{name}: did not open"));
            continue;
        };
        for step in 0..12 {
            let focus = fixture.tree().focused_key();
            if !within(&fixture, focus, dialog) {
                wrong.push(format!("{name}: focus outside after {step} Tab, on {:?}", fixture.tree().name_of(focus)));
            }
            press(&mut fixture, Key::Tab, Modifiers::NONE);
        }
        wrong.extend(unnamed(&fixture, Some(dialog)).into_iter().map(|w| format!("{name}: {w}")));
        press(&mut fixture, Key::Escape, Modifiers::NONE);
        fixture.idle(3).settle();
        let back = fixture.tree().name_of(fixture.tree().focused_key()).map(str::to_owned);
        if !back.as_ref().is_some_and(|b| b.starts_with("Bar 1, beat 1")) {
            wrong.push(format!("{name}: focus after closing on {back:?}"));
        }
    }
    assert!(wrong.is_empty(), "{wrong:#?}");
}

#[test]
fn one_escape_closes_a_window_from_any_of_its_controls() {
    let mut still_open = Vec::new();
    for (name, open) in every_window() {
        let mut stops = Vec::new();
        for tabs in 0..14 {
            let (app, mut fixture) = window(true);
            open(&app, &mut fixture);
            fixture.idle(3).settle();
            for _ in 0..tabs {
                press(&mut fixture, Key::Tab, Modifiers::NONE);
            }
            let stop = fixture.tree().focused_key();
            if stops.contains(&stop) {
                break;
            }
            stops.push(stop);
            press(&mut fixture, Key::Escape, Modifiers::NONE);
            if dialog_open(&fixture) {
                still_open.push(format!("{name} after {tabs} Tab"));
            }
        }
    }
    assert!(still_open.is_empty(), "{still_open:#?}");
}

#[test]
fn escape_in_an_open_list_of_a_form_closes_only_the_list() {
    let mut tried = 0;
    for command in guitarcraft_engine::commands() {
        let (app, mut fixture) = window(true);
        {
            let state = &mut app.borrow_mut().state;
            let doc = &mut state.open.as_mut().expect("open score").doc;
            if !guitarcraft_engine::is_enabled(doc, command.id) || !crate::commands::opens_form(command) {
                continue;
            }
            state.commands.dispatch(doc, command.id);
        }
        fixture.idle(3).settle();
        let Some(dialog) = fixture.by_role(Role::DIALOG).first().map(|d| d.node) else { continue };
        let Some(list) = fixture.by_role(Role::COMBO_BOX).into_iter().find(|c| within(&fixture, c.node, dialog)) else { continue };
        tried += 1;
        fixture.click(&list).settle();
        assert!(egui::Popup::is_any_open(fixture.ctx()), "{}: the list opens", command.id);
        press(&mut fixture, Key::Escape, Modifiers::NONE);
        fixture.idle(3).settle();
        assert!(!egui::Popup::is_any_open(fixture.ctx()) && dialog_open(&fixture), "{}: only the list closes", command.id);
        press(&mut fixture, Key::Escape, Modifiers::NONE);
        fixture.idle(3).settle();
        assert!(!dialog_open(&fixture), "{}: then the form", command.id);
    }
    assert!(tried > 0, "some form has a list");
}

#[test]
fn every_control_of_the_window_and_its_panels_has_a_name() {
    let mut wrong = Vec::new();
    let panels: [(&str, &[Key]); 5] =
        [("window", &[]), ("palette", &[Key::F2]), ("inspector", &[Key::F5]), ("tracks", &[Key::F8]), ("fretboard", &[Key::F9])];
    for (name, keys) in panels {
        let (_, mut fixture) = window_sized(true, Vec2::new(1400.0, 3000.0));
        for key in keys {
            press(&mut fixture, *key, Modifiers::NONE);
        }
        wrong.extend(unnamed(&fixture, None).into_iter().map(|w| format!("{name}: {w}")));
    }
    for (name, clicks) in
        [("piano", &["Toggle Piano"][..]), ("drums", &["Toggle Drum pads"]), ("tools", &["Toggle Tools", "Backing track", "Tuner", "Metronome"])]
    {
        let (_, mut fixture) = window_sized(true, Vec2::new(1400.0, 3000.0));
        for label in clicks {
            if fixture.by_label(label).is_none() {
                wrong.push(format!("{name}: no {label}"));
                continue;
            }
            click_label(&mut fixture, label);
        }
        wrong.extend(unnamed(&fixture, None).into_iter().map(|w| format!("{name}: {w}")));
    }
    assert!(wrong.is_empty(), "{wrong:#?}");
}

#[test]
fn chord_library_closes_with_one_escape() {
    let (app, mut fixture) = window(true);
    dialogs::open(&mut app.borrow_mut().state.dialogs, dialogs::Open::ChordLibrary);
    fixture.idle(3).settle();
    assert!(dialog_open(&fixture));
    press(&mut fixture, Key::Escape, Modifiers::NONE);
    assert!(!dialog_open(&fixture), "one Escape closes the chord library");
}

#[test]
fn editing_palette_switches_voices_v1_to_v4() {
    let (app, mut fixture) = window_sized(true, Vec2::new(1400.0, 1600.0));
    press(&mut fixture, Key::F2, Modifiers::NONE);
    assert!(app.borrow().state.commands.panel_open, "F2 opens the editing palette");
    for (label, expected_voice) in [("V2", 1), ("V3", 2), ("V4", 3), ("V1", 0)] {
        click_label(&mut fixture, label);
        assert_eq!(cursor_info(&app).1, expected_voice, "clicking {label} selects voice {expected_voice}");
    }
}

#[test]
fn the_screen_reader_gets_the_notes_of_every_drawn_voice() {
    let (app, mut fixture) = window(false);
    app.borrow_mut().state.open_bytes("voices.json", include_bytes!("../../../../fixtures/formats/json_voices.json"));
    fixture.settle();
    for label in ["Bar 1, beat 2, fret 3 on string 1", "Bar 1, voice 2, beat 2, fret 0 on string 5", "Bar 4, voice 3, beat 1, fret 3 on string 6"] {
        assert!(fixture.by_label(label).is_some(), "{label}");
    }
}

#[test]
fn entering_a_fret_and_palette_duration_undo_and_redo() {
    let (app, mut fixture) = window_sized(true, Vec2::new(1400.0, 1200.0));
    let (_, _, fret_before, dur_before) = cursor_info(&app);
    let (key, entered_fret) = if fret_before == Some(5) { (Key::Num7, 7) } else { (Key::Num5, 5) };
    press(&mut fixture, key, Modifiers::NONE);
    assert_eq!(cursor_info(&app).2, Some(entered_fret));
    press(&mut fixture, Key::Z, Modifiers::COMMAND);
    assert_eq!(cursor_info(&app).2, fret_before);
    press(&mut fixture, Key::Y, Modifiers::COMMAND);
    assert_eq!(cursor_info(&app).2, Some(entered_fret));

    press(&mut fixture, Key::F2, Modifiers::NONE);
    let (dur_label, target_dur) =
        if dur_before == Some(Duration::SixtyFourth) { ("1/32", Duration::ThirtySecond) } else { ("1/64", Duration::SixtyFourth) };
    click_label(&mut fixture, dur_label);
    assert_eq!(cursor_info(&app).3, Some(target_dur));
    click_label(&mut fixture, "Edit");
    click_label(&mut fixture, "Undo");
    assert_eq!(cursor_info(&app).3, dur_before);
    click_label(&mut fixture, "Edit");
    click_label(&mut fixture, "Redo");
    assert_eq!(cursor_info(&app).3, Some(target_dur));
}

#[test]
fn inspector_toggles_grand_staff_and_supports_undo() {
    let (app, mut fixture) = window_sized(true, Vec2::new(1400.0, 1600.0));
    press(&mut fixture, Key::F5, Modifiers::NONE);
    assert!(app.borrow().state.docks.inspector);
    click_label(&mut fixture, "Track tab");
    let before = current_track_grand_staff(&app);
    click_label(&mut fixture, "Grand staff (treble + bass)");
    assert_eq!(current_track_grand_staff(&app), !before);
    press(&mut fixture, Key::Z, Modifiers::COMMAND);
    assert_eq!(current_track_grand_staff(&app), before);
}

#[test]
fn palette_offers_frets_up_to_24_and_the_six_and_nine_tuplets() {
    let (app, mut fixture) = window_sized(true, Vec2::new(1400.0, 1600.0));
    press(&mut fixture, Key::F2, Modifiers::NONE);
    {
        let mut a = app.borrow_mut();
        let open = a.state.open.as_mut().expect("open score");
        let track = open.doc.editor().cursor().track_index;
        assert!(open.doc.score().tracks[track].fret_count >= 22);
    }
    click_label(&mut fixture, "21");
    assert_eq!(cursor_info(&app).2, Some(21), "fret buttons go past 12");
    click_label(&mut fixture, "Sextuplet");
    let tuplet = |app: &Rc<RefCell<App>>| {
        let b = app.borrow();
        let open = b.state.open.as_ref().expect("open score");
        let c = open.doc.editor().cursor();
        open.doc.score().tracks[c.track_index].bars[c.bar_index].voices[c.voice_index].beats[c.beat_index].tuplet.map(|t| (t.enters, t.times))
    };
    assert_eq!(tuplet(&app), Some((6, 4)));
    click_label(&mut fixture, "Nonuplet");
    assert_eq!(tuplet(&app), Some((9, 8)));
}

#[test]
fn a_saved_tuning_applies_to_the_track_and_can_be_deleted() {
    let (app, mut fixture) = window_sized(true, Vec2::new(1400.0, 2200.0));
    let wanted = vec![62, 57, 53, 48, 43, 38];
    app.borrow_mut().state.change_prefs(|p| crate::settings::save_tuning(&mut p.custom_tunings, "Mine", &wanted));
    press(&mut fixture, Key::F5, Modifiers::NONE);
    click_label(&mut fixture, "Track tab");
    let strings = |app: &Rc<RefCell<App>>| {
        let b = app.borrow();
        let open = b.state.open.as_ref().expect("open score");
        open.doc.score().tracks[open.doc.editor().cursor().track_index].strings.clone()
    };
    assert_ne!(strings(&app), wanted);
    click_label(&mut fixture, "Mine  D2 G2 C3 F3 A3 D4");
    assert_eq!(strings(&app), wanted);
    click_label(&mut fixture, "× Mine");
    assert!(app.borrow().state.files.prefs().custom_tunings.is_empty());
}

#[test]
fn every_bottom_dock_tab_opens_and_renders_without_error() {
    let (app, mut fixture) = window(true);
    press(&mut fixture, Key::F9, Modifiers::NONE);
    assert_eq!(app.borrow().state.docks.dock, Some(panels::DockTab::Fretboard));
    assert!(fixture.by_label("Enter note").is_some());
    assert!(fixture.by_label("Fretboard: click a fret to enter that note").is_some());

    click_label(&mut fixture, "Enter note");
    assert_eq!(cursor_info(&app).2, Some(0));

    let tabs = [
        ("Piano", panels::DockTab::Piano, "Enter pitch"),
        ("Drum pads", panels::DockTab::Drums, "Closed Hi-Hat (42)"),
        ("Tracks", panels::DockTab::Tracks, "Solo, Lead Guitar"),
    ];
    for (tab_label, expected_tab, expected_control) in tabs {
        click_label(&mut fixture, tab_label);
        assert!(app.borrow().state.docks.is_open(expected_tab));
        assert!(fixture.by_label(expected_control).is_some(), "{tab_label} shows {expected_control}");
    }

    assert!(fixture.by_label("Closed Hi-Hat (42)").is_some(), "the drum pads stay with the tracks");

    click_label(&mut fixture, "Close dock");
    assert!(!app.borrow().state.docks.dock_open());
}

#[test]
fn the_window_and_the_paper_follow_the_system_s_theme() {
    let (app, mut fixture) = window(true);
    app.borrow_mut().state.change_prefs(|p| p.paper = crate::settings::Paper::System);
    for dark in [true, false, true] {
        let mut root = crate::root_env();
        root.mode = serde_json::from_value(if dark { "dark" } else { "light" }.into()).expect("a mode");
        fixture.root(root).idle(2).settle();
        assert_eq!(app.borrow().state.dark_paper(), dark);
        let visuals = fixture.ctx().style_of(fixture.ctx().theme()).visuals.clone();
        assert_eq!(visuals.dark_mode, dark);
        for surface in [visuals.panel_fill, visuals.extreme_bg_color] {
            assert!(panels::contrast(visuals.text_color(), surface) >= 4.5, "text on {surface:?}, dark: {dark}");
        }
    }
}

#[test]
fn view_menu_toggles_dark_paper_and_restores_preference() {
    let (app, mut fixture) = window(true);
    let initial = app.borrow().state.dark_paper();
    let first = if initial { "Light paper" } else { "Dark paper" };
    let second = if initial { "Dark paper" } else { "Light paper" };

    click_label(&mut fixture, "View");
    click_label(&mut fixture, first);
    assert_eq!(app.borrow().state.dark_paper(), !initial);

    click_label(&mut fixture, "View");
    click_label(&mut fixture, second);
    assert_eq!(app.borrow().state.dark_paper(), initial);
}

#[test]
fn command_palette_opens_with_ctrl_e_and_jumps_to_bar() {
    let (app, mut fixture) = window(true);
    press(&mut fixture, Key::E, Modifiers::COMMAND);
    assert!(fixture.by_label("Command palette").is_some());
    fixture.type_text(">bar 2").settle();
    press(&mut fixture, Key::Enter, Modifiers::NONE);
    assert_eq!(cursor_info(&app).0, 1, "palette >bar 2 jumps to bar index 1");
    assert!(fixture.by_label("Command palette").is_none());

    press(&mut fixture, Key::E, Modifiers::COMMAND);
    assert!(fixture.by_label("Command palette").is_some());
    press(&mut fixture, Key::Escape, Modifiers::NONE);
    assert!(fixture.by_label("Command palette").is_none());
}

#[test]
fn key_modal_dialogs_open_cleanly_with_expected_controls() {
    let cases = [
        (dialogs::Open::BarCheck, "Bar check", "Close"),
        (dialogs::Open::ScaleFinder, "Scale finder", "Close"),
        (dialogs::Open::ChordLibrary, "Chord library", "Use chord"),
        (dialogs::Open::Lyrics, "Lyrics", "Add line"),
    ];
    for (kind, title, expected_control) in cases {
        let (app, mut fixture) = window(true);
        dialogs::open(&mut app.borrow_mut().state.dialogs, kind);
        fixture.idle(3).settle();
        assert!(dialog_open(&fixture), "{title} opens");
        assert!(fixture.by_label(title).is_some(), "dialog title {title} present");
        assert!(fixture.by_label(expected_control).is_some(), "{title} shows {expected_control}");
    }
}

#[test]
fn ctrl_p_opens_print_dialog_and_escape_closes_it() {
    let (app, mut fixture) = window(true);
    assert!(!app.borrow().state.print.is_open());
    press(&mut fixture, Key::P, Modifiers::COMMAND);
    assert!(app.borrow().state.print.is_open(), "Ctrl+P opens the print dialog");
    assert!(!app.borrow().state.print.pdf_bytes().is_empty(), "print PDF is rendered");
    assert!(fixture.by_label("A4").is_some());
    assert!(fixture.by_label("Letter").is_some());
    press(&mut fixture, Key::Escape, Modifiers::NONE);
    assert!(!app.borrow().state.print.is_open(), "Escape closes the print dialog");
}

#[test]
fn view_language_switches_to_portuguese_and_back_to_english() {
    let (app, mut fixture) = window(true);
    let initial_pref = app.borrow().state.files.prefs().language.clone();

    click_label(&mut fixture, "Language");
    click_label(&mut fixture, "Português (Brasil)");
    assert!(fixture.by_label("Exibir").is_some(), "View translates to Exibir");
    assert!(fixture.by_label("Janela").is_some(), "Window translates to Janela");
    assert!(fixture.by_label("Idioma").is_some(), "Language translates to Idioma");

    click_label(&mut fixture, "Idioma");
    click_label(&mut fixture, "Inglês");
    assert!(fixture.by_label("View").is_some(), "View switches back to English");
    assert!(fixture.by_label("Window").is_some(), "Window switches back to English");

    app.borrow_mut().state.change_prefs(|p| p.language = initial_pref);
}

#[test]
fn help_check_for_updates_opens_dialog_and_reports_up_to_date() {
    let (app, mut fixture) = window(true);
    app.borrow_mut().state.update = crate::update::UpdateState::with_source(std::sync::Arc::new(|| Ok(None)));

    click_label(&mut fixture, "Help");
    click_label(&mut fixture, "Check for Updates…");

    let deadline = std::time::Instant::now() + std::time::Duration::from_secs(5);
    while *app.borrow().state.update.status() == craft_update::updater::Status::Checking && std::time::Instant::now() < deadline {
        std::thread::sleep(std::time::Duration::from_millis(10));
        fixture.idle(1);
    }
    assert_eq!(app.borrow().state.update.status(), &craft_update::updater::Status::UpToDate);
    assert!(app.borrow().state.update.is_open(), "update dialog stays open showing UpToDate");

    let ok = craft_ui::runtime::words::CommonWords::default().ok.as_str().to_owned();
    click_label(&mut fixture, &ok);
    assert!(!app.borrow().state.update.is_open(), "OK closes the update check dialog");
}

#[test]
fn studio_toolbar_toggles_panels_and_the_track_bar_switches_and_adds_tracks() {
    let (app, mut fixture) = window(true);
    assert!(!app.borrow().state.docks.inspector);
    click_label(&mut fixture, "Toggle Inspector");
    assert!(app.borrow().state.docks.inspector);

    click_label(&mut fixture, "Toggle Fretboard");
    assert_eq!(app.borrow().state.docks.dock, Some(panels::DockTab::Fretboard));

    assert_eq!(app.borrow().state.open.as_ref().map(|o| o.track), Some(0));
    click_label(&mut fixture, "Toggle Tracks");
    click_label(&mut fixture, "2 Bass");
    assert_eq!(app.borrow().state.open.as_ref().map(|o| o.track), Some(1));
    click_label(&mut fixture, "+ Track");
    let borrowed = app.borrow();
    let open = borrowed.state.open.as_ref().expect("open score");
    assert_eq!((open.doc.score().tracks.len(), open.track), (3, 2), "the new track is the current one");
}

#[test]
fn editing_palette_applies_dynamics_and_appends_bar() {
    let (app, mut fixture) = window_sized(true, Vec2::new(1400.0, 2200.0));
    let bars_before = app.borrow().state.open.as_ref().map(|o| o.doc.score().master_bars.len());
    press(&mut fixture, Key::F2, Modifiers::NONE);
    click_label(&mut fixture, "ff");
    let dyn_now = app.borrow().state.open.as_ref().and_then(|o| o.doc.score().tracks[0].bars[0].voices[0].beats.first().map(|b| b.dynamic));
    assert_eq!(dyn_now, Some(111));

    click_label(&mut fixture, "+Bar");
    let bars_after = app.borrow().state.open.as_ref().map(|o| o.doc.score().master_bars.len());
    assert_eq!(bars_after, bars_before.map(|n| n + 1));
}

#[test]
fn inspector_switches_tabs_and_resets_track_fx() {
    let (app, mut fixture) = window_sized(true, Vec2::new(1400.0, 1600.0));
    press(&mut fixture, Key::F5, Modifiers::NONE);
    assert!(app.borrow().state.docks.inspector);
    assert!(fixture.by_label("Tempo (BPM)").is_some(), "Song tab starts active");
    click_label(&mut fixture, "Track tab");
    assert!(fixture.by_label("Reset FX").is_some(), "Track tab exposes Track FX");
    click_label(&mut fixture, "Song tab");
    assert!(fixture.by_label("Tempo (BPM)").is_some(), "Song tab restores song/bar properties");
}

#[test]
fn view_menu_toggles_score_canvas_modes() {
    let (app, mut fixture) = window(true);
    assert!(app.borrow().state.open.as_ref().is_some_and(|o| o.view.show_chord_diagrams()));
    click_label(&mut fixture, "View");
    click_label(&mut fixture, "Hide chord diagrams");
    assert!(app.borrow().state.open.as_ref().is_some_and(|o| !o.view.show_chord_diagrams()));

    click_label(&mut fixture, "View");
    click_label(&mut fixture, "Multi-track view");
    assert!(app.borrow().state.open.as_ref().is_some_and(|o| o.view.show_all_tracks()));

    click_label(&mut fixture, "View");
    click_label(&mut fixture, "Horizontal view");
    assert!(app.borrow().state.open.as_ref().is_some_and(|o| o.view.horizontal_mode()));

    click_label(&mut fixture, "View");
    click_label(&mut fixture, "Design mode");
    assert!(app.borrow().state.open.as_ref().is_some_and(|o| o.view.design_mode()));
}

#[test]
fn portuguese_language_translates_palette_and_inspector_headers() {
    let (app, mut fixture) = window_sized(true, Vec2::new(1400.0, 1600.0));
    let initial_pref = app.borrow().state.files.prefs().language.clone();

    click_label(&mut fixture, "Language");
    click_label(&mut fixture, "Português (Brasil)");
    press(&mut fixture, Key::F2, Modifiers::NONE);
    press(&mut fixture, Key::F5, Modifiers::NONE);

    assert!(fixture.by_label("Ligadura").is_some() && fixture.by_label("Tie").is_none(), "Editing palette names translate");
    assert!(fixture.by_label("Aba Música").is_some(), "Inspector Song tab translates");
    assert!(fixture.by_label("Aba Faixa").is_some(), "Inspector Track tab translates");

    click_label(&mut fixture, "Idioma");
    click_label(&mut fixture, "Inglês");
    app.borrow_mut().state.change_prefs(|p| p.language = initial_pref);
}

#[test]
fn toolbar_opens_the_fretboard_and_piano_at_any_width_with_or_without_a_score() {
    for width in [1400.0, 800.0] {
        for open_sample in [true, false] {
            for (button, board) in [
                ("Toggle Fretboard", "Fretboard: click a fret to enter that note"),
                ("Toggle Piano", "Piano keyboard: click a key to enter its pitch"),
            ] {
                let (_, mut fixture) = window_sized(open_sample, Vec2::new(width, 700.0));
                click_label(&mut fixture, button);
                let shown = fixture.by_label(board).and_then(|t| fixture.visible(&t));
                assert!(shown.is_some(), "{button} shows its panel (width {width}, score open: {open_sample})");
            }
        }
    }
}

#[test]
fn the_portuguese_palette_translates_its_toggles_and_keeps_the_note_values() {
    let (app, mut fixture) = window(true);
    app.borrow_mut().state.lang_override = Some(crate::i18n::LanguageChoice::PtBr);
    press(&mut fixture, Key::F2, Modifiers::NONE);
    assert!(fixture.by_label("Acidente").is_some() && fixture.by_label("Accidental").is_none());
    assert!(fixture.by_label("1/2").is_some(), "a half note is not a half-tone bend");
}

#[test]
fn side_and_bottom_panels_leave_room_for_the_score() {
    for size in [Vec2::new(1400.0, 900.0), Vec2::new(900.0, 640.0)] {
        for key in [Key::F2, Key::F5] {
            let (_, mut fixture) = window_sized(true, size);
            press(&mut fixture, key, Modifiers::NONE);
            click_label(&mut fixture, "Toggle Tracks");
            let score = fixture.by_label("Score").expect("the score region").rect;
            assert!(score.width() > size.x / 2.0, "{key:?} at {size:?} leaves the score {score:?}");
            assert!(score.height() > size.y / 4.0, "the tracks at {size:?} leaves the score {score:?}");
        }
    }
}

#[test]
fn the_status_line_of_the_display_is_above_the_document_strip() {
    for width in [1400.0, 1200.0, 800.0] {
        let (_, fixture) = window_sized(true, Vec2::new(width, 900.0));
        let status = fixture.texts().iter().find(|t| t.text.starts_with("Bar 1/")).expect("the status line is painted");
        assert!(status.clip.contains_rect(status.rect), "{width}: {:?} is cut by {:?}", status.rect, status.clip);
        let strip = fixture.by_label("sample.gp").expect("the file's tab").rect;
        assert!(status.rect.bottom() <= strip.top(), "{width}: {:?} runs into {strip:?}", status.rect);
        assert!(strip.top() - status.rect.bottom() >= 5.0, "{width}: the display's lower edge is cut by {strip:?}");
        assert!(strip.top() - status.rect.bottom() < strip.height(), "{width}: an empty band above {strip:?}");
        let last = fixture.by_label("Toggle Paper Theme").expect("the last button of the bar").rect;
        assert!(last.right() <= width, "{width}: {last:?} is past the window's edge");
    }
}

/// Whether some node of the accessibility tree, the live status node among them, says `text`.
fn tree_says(fixture: &Fixture, text: &str) -> bool {
    fixture.tree().update().nodes.iter().any(|(_, node)| format!("{node:?}").contains(text))
}

fn cursor_beat(app: &Rc<RefCell<App>>) -> (usize, usize) {
    let borrowed = app.borrow();
    let c = borrowed.state.open.as_ref().expect("open score").doc.editor().cursor();
    (c.bar_index, c.beat_index)
}

#[test]
fn the_arrows_and_the_digits_edit_the_score_while_it_has_the_focus() {
    let (app, mut fixture) = window(true);
    let start = cursor_beat(&app);
    for _ in 0..2 {
        press(&mut fixture, Key::ArrowRight, Modifiers::NONE);
    }
    assert!(cursor_beat(&app) > start, "the arrows move the cursor");
    press(&mut fixture, Key::ArrowDown, Modifiers::NONE);
    press(&mut fixture, Key::Num9, Modifiers::NONE);
    assert_eq!(cursor_info(&app).2, Some(9), "the digit enters a fret after the arrows");
    assert!(crate::score_view::keys_free(fixture.ctx()), "the arrows did not move the focus off the score");
}

#[test]
fn a_screen_reader_follows_the_cursor() {
    let (_, mut fixture) = window(true);
    let focused = |fixture: &Fixture| {
        let key = craft_ui::testing::access::focused_key(fixture.tree());
        (key, craft_ui::testing::access::name(fixture.tree(), key).unwrap_or_default().to_owned())
    };
    let (first, name) = focused(&fixture);
    assert!(name.starts_with("Bar 1, beat 1"), "the score just opened has the focus, not {name:?}");
    for beat in ["Bar 1, beat 2", "Bar 1, beat 3"] {
        let (before, _) = focused(&fixture);
        press(&mut fixture, Key::ArrowRight, Modifiers::NONE);
        let (key, name) = focused(&fixture);
        assert!(name.starts_with(beat), "{name:?}");
        assert!(key != before && key != first, "the focus goes to another node: only that is read");
    }
    fixture.key(Key::ArrowDown, Modifiers::NONE);
    fixture.idle(1);
    assert!(tree_says(&fixture, "\"String 2\""), "another string of the same beat is announced");
}

#[test]
fn arrows_in_consecutive_frames_stay_on_the_score() {
    let (app, mut fixture) = window(true);
    let start = cursor_beat(&app);
    for _ in 0..3 {
        fixture.frame(vec![craft_ui::testing::input::key_press(Key::ArrowRight, Modifiers::NONE)]);
    }
    fixture.settle();
    assert!(crate::score_view::keys_free(fixture.ctx()), "a held arrow moved the focus off the score");
    assert_eq!(cursor_beat(&app), (start.0, start.1 + 3), "every arrow moved the cursor");
}

#[test]
fn a_command_form_keeps_the_focus_until_it_closes_and_then_gives_it_back() {
    let (app, mut fixture) = window(true);
    let opener = fixture.by_label("Toggle Loop").expect("a studio button");
    fixture.access(AccessActionKind::Focus, &opener).settle();
    let before = craft_ui::testing::access::focused_key(fixture.tree());
    {
        let mut borrowed = app.borrow_mut();
        let state = &mut borrowed.state;
        state.commands.dispatch(&mut state.open.as_mut().expect("open score").doc, "navigate.select_voice");
    }
    fixture.idle(2).settle();
    assert!(dialog_open(&fixture), "the form is a dialog");
    let name = |fixture: &Fixture| {
        let key = craft_ui::testing::access::focused_key(fixture.tree());
        craft_ui::testing::access::name(fixture.tree(), key).map(str::to_owned)
    };
    let focused = craft_ui::testing::access::focused_key(fixture.tree());
    assert!(format!("{:?}", fixture.tree().role_of(focused)).contains("TextInput"), "the field has the focus");
    for _ in 0..6 {
        press(&mut fixture, Key::Tab, Modifiers::NONE);
        assert_ne!(name(&fixture).as_deref(), Some("Toggle Loop"), "Tab stays in the form");
    }
    press(&mut fixture, Key::Escape, Modifiers::NONE);
    fixture.idle(2).settle();
    assert!(!dialog_open(&fixture), "Escape closes the form");
    assert!(craft_ui::testing::access::focused_key(fixture.tree()) == before, "the focus is back where it was");
}

#[test]
fn a_panel_opened_by_its_shortcut_is_announced() {
    let (_, mut fixture) = window(true);
    assert!(!tree_says(&fixture, "Inspector shown"));
    fixture.key(Key::F5, Modifiers::NONE);
    fixture.idle(1);
    assert!(tree_says(&fixture, "Inspector shown"));
}

#[test]
fn the_tuning_buttons_say_which_string_they_change() {
    let (_, mut fixture) = window_sized(true, Vec2::new(1400.0, 1800.0));
    press(&mut fixture, Key::F5, Modifiers::NONE);
    click_label(&mut fixture, "Track tab");
    for name in ["String 1, lower", "String 6, higher", "Fewer strings", "More strings"] {
        assert!(fixture.by_label(name).is_some(), "{name}");
    }
}

/// The texts painted under `shape`, each with its colour and the colour of what is painted behind it.
fn painted_on(
    shape: &egui::Shape,
    clip: egui::Rect,
    fills: &mut Vec<(egui::Rect, egui::Color32)>,
    out: &mut Vec<(String, egui::Color32, egui::Color32)>,
) {
    use egui::{Color32, Shape};
    let over = |top: Color32, under: Color32| {
        let k = 1.0 - f32::from(top.a()) / 255.0;
        let mix = |t: u8, u: u8| (f32::from(t) + f32::from(u) * k).round().min(255.0) as u8;
        Color32::from_rgb(mix(top.r(), under.r()), mix(top.g(), under.g()), mix(top.b(), under.b()))
    };
    match shape {
        Shape::Vec(shapes) => shapes.iter().for_each(|s| painted_on(s, clip, fills, out)),
        Shape::Rect(r) if r.fill.a() > 0 && r.blur_width == 0.0 => fills.push((r.rect.intersect(clip), r.fill)),
        Shape::Text(t) => {
            let at = t.visual_bounding_rect().center();
            let Some(section) = t.galley.job.sections.first() else { return };
            if !clip.contains(at) || t.galley.text().trim().is_empty() {
                return;
            }
            let behind = fills.iter().filter(|(r, _)| r.contains(at)).fold(Color32::BLACK, |under, (_, fill)| over(*fill, under));
            let mut color = t.override_text_color.unwrap_or(section.format.color);
            if color == Color32::PLACEHOLDER {
                color = t.fallback_color;
            }
            out.push((t.galley.text().to_owned(), over(color.gamma_multiply(t.opacity_factor), behind), behind));
        }
        _ => {}
    }
}

#[test]
fn text_stays_readable_on_its_panel_in_the_light_and_the_dark_mode() {
    let ratio = |a: egui::Color32, b: egui::Color32| {
        let light = |c: egui::Color32| {
            let linear = |v: u8| {
                let v = f32::from(v) / 255.0;
                if v <= 0.04045 { v / 12.92 } else { ((v + 0.055) / 1.055).powf(2.4) }
            };
            0.2126 * linear(c.r()) + 0.7152 * linear(c.g()) + 0.0722 * linear(c.b())
        };
        (light(a).max(light(b)) + 0.05) / (light(a).min(light(b)) + 0.05)
    };
    for mode in ["light", "dark"] {
        for (keys, click) in [(Key::F2, None), (Key::F5, None), (Key::F8, None), (Key::F5, Some("Toggle Tools"))] {
            let (_, mut fixture) = window_sized(true, Vec2::new(1400.0, 1800.0));
            let mut root = crate::root_env();
            root.mode = serde_json::from_value(mode.into()).expect("a mode");
            fixture.root(root).idle(3).settle();
            press(&mut fixture, keys, Modifiers::NONE);
            if let Some(label) = click {
                click_label(&mut fixture, label);
            }
            fixture.idle(5).settle();
            let (mut fills, mut texts) = (Vec::new(), Vec::new());
            for (clip, shape) in fixture.frame_clipped_shapes() {
                painted_on(&shape, clip, &mut fills, &mut texts);
            }
            assert!(!texts.is_empty());
            for (text, color, behind) in &texts {
                assert!(ratio(*color, *behind) >= 4.5, "{mode} {keys:?} {click:?}: {text:?} is {color:?} on {behind:?}");
            }
        }
    }
}

#[test]
fn the_instrument_follows_the_playhead_until_the_cursor_moves() {
    let (app, mut fixture) = window(true);
    press(&mut fixture, Key::F9, Modifiers::NONE);
    press(&mut fixture, Key::F8, Modifiers::NONE);
    assert!(fixture.by_label("Enter note").is_some() && fixture.by_label("Solo, Bass").is_some(), "fretboard and tracks show together");
    {
        let state = &mut app.borrow_mut().state;
        assert_eq!(state.sounding(), None, "nothing plays");
        let open = state.open.as_ref().expect("open score");
        state.played_at = Some(open.doc.editor().cursor());
        state.transport = crate::transport::Transport::headless(open.doc.score());
        let first = state.sounding().expect("the notes at the playhead");
        assert_eq!(first, panels::cursor_notes(&state.open.as_ref().expect("open score").doc));
        state.transport.seek(state.open.as_ref().expect("open score").doc.score(), 0, (0, 1));
        assert!(state.sounding().is_some_and(|notes| !notes.is_empty() && notes != first), "the playhead moved on, the cursor did not");
    }
    press(&mut fixture, Key::ArrowRight, Modifiers::NONE);
    assert_eq!(app.borrow_mut().state.sounding(), None, "the cursor moved: its notes show");
}

fn open_panels(app: &Rc<RefCell<App>>) -> [bool; 3] {
    app.borrow().state.main_panels()
}

#[test]
fn a_score_opens_with_the_panels_around_it_and_they_stay_as_left() {
    let size = Vec2::new(1440.0, 900.0);
    let (app, mut fixture) = window_with_panels(true, size, None);
    assert_eq!(open_panels(&app), [true; 3], "a new user sees the palette, the inspector and the tracks");
    let rect = |name: &str| fixture.by_label(name).unwrap_or_else(|| panic!("no {name}")).rect;
    let (score, palette, inspector, tracks) = (rect("Score"), rect("V1"), rect("Song tab"), rect("1 Lead Guitar"));
    assert!(palette.right() <= score.left() && inspector.left() >= score.right(), "{palette:?} {score:?} {inspector:?}");
    assert!(tracks.top() >= score.bottom() && tracks.left() < score.left(), "the tracks run under all three: {tracks:?}");
    assert!(score.width() > size.x / 2.0 && score.height() > size.y / 2.0, "the score keeps most of the window: {score:?}");
    assert!(unnamed(&fixture, None).is_empty(), "{:?}", unnamed(&fixture, None));
    let titled = fixture.texts().iter().any(|t| t.text == "Greensleeves" && score.contains_rect(t.rect));
    assert!(titled, "the score starts at its title");

    press(&mut fixture, Key::F5, Modifiers::NONE);
    assert_eq!(app.borrow().state.files.prefs().panels, Some([true, false, true]), "what the user closes is remembered");
    let (narrow, _) = window_with_panels(true, Vec2::new(900.0, 640.0), None);
    assert_eq!(open_panels(&narrow), [false, false, true], "a narrow window keeps its room for the score");
    let (start, _) = window_with_panels(false, size, None);
    assert_eq!(open_panels(&start), [false; 3], "nothing to edit without a score");
}

#[test]
fn the_toolbar_goes_from_bar_to_bar_and_undoes() {
    let (app, mut fixture) = window(true);
    let last = app.borrow().state.open.as_ref().expect("open score").doc.score().master_bars.len() - 1;
    for (button, bar) in [("Next bar", 1), ("Previous bar", 0), ("Last bar", last), ("First bar", 0)] {
        click_label(&mut fixture, button);
        assert_eq!(cursor_beat(&app), (bar, 0), "{button}");
    }
    let before = cursor_info(&app).2;
    let other = if before == Some(5) { Key::Num7 } else { Key::Num5 };
    press(&mut fixture, Key::ArrowRight, Modifiers::NONE);
    press(&mut fixture, Key::ArrowLeft, Modifiers::NONE);
    press(&mut fixture, other, Modifiers::NONE);
    assert_ne!(cursor_info(&app).2, before);
    click_label(&mut fixture, "Undo edit");
    assert_eq!(cursor_info(&app).2, before);
}
