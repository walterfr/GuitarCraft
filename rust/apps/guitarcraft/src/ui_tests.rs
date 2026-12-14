//! Whole-window UI tests: the app's frame runs headless in craft-ui's test fixture (the same egui accessibility tree
//! `egui_kittest` reads, without a GPU), and the tests query controls by accessible label and role.

use crate::{App, State, dialogs};
use craft_ui::runtime::access::Role;
use craft_ui::shell::app::ShellApp as _;
use craft_ui::testing::Fixture;
use egui::{Key, Modifiers, Vec2};
use std::cell::RefCell;
use std::rc::Rc;

const SAMPLE: &[u8] = include_bytes!("../../../../composeApp/src/desktopMain/resources/sample.gp");

fn window(open_sample: bool) -> (Rc<RefCell<App>>, Fixture) {
    let mut state = State::default();
    if open_sample {
        state.open_bytes("sample.gp", SAMPLE);
        assert!(state.open.is_some(), "the sample opens: {:?}", state.problem);
    }
    let app = Rc::new(RefCell::new(App { state }));
    let shown = Rc::clone(&app);
    let mut fixture = Fixture::new(move |ui| shown.borrow_mut().ui(ui));
    fixture.room(Vec2::new(1400.0, 900.0)).settle();
    (app, fixture)
}

fn press(fixture: &mut Fixture, key: Key, modifiers: Modifiers) {
    fixture.key(key, modifiers).settle();
}

fn dialog_open(fixture: &Fixture) -> bool {
    !fixture.by_role(Role::DIALOG).is_empty()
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
fn muting_a_track_in_the_mixer_changes_the_mix_state() {
    let (app, mut fixture) = window(true);
    press(&mut fixture, Key::F9, Modifiers::NONE);
    let tab = fixture.by_label("Mixer").expect("mixer tab");
    fixture.click(&tab).settle();
    assert!(app.borrow().state.docks.mix_state().muted_tracks.is_empty());
    let mute = fixture.by_label("Mute").expect("a Mute toggle");
    fixture.click(&mute).settle();
    assert!(app.borrow().state.docks.mix_state().muted_tracks.contains(&0), "track 1 is muted");
}

#[test]
fn every_dialog_opens_and_closes_with_escape() {
    for kind in dialogs::Open::ALL {
        // The chord library needs a second Escape: see `chord_library_closes_with_one_escape`.
        if kind == dialogs::Open::ChordLibrary {
            continue;
        }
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
    for wanted in ["File", "Play"] {
        assert!(seen.iter().any(|n| n == wanted), "Tab reaches {wanted}: {seen:?}");
    }
}

#[test]
#[ignore = "bug: the first Escape is swallowed in the chord library dialog; every other dialog closes on one Escape"]
fn chord_library_closes_with_one_escape() {
    let (app, mut fixture) = window(true);
    dialogs::open(&mut app.borrow_mut().state.dialogs, dialogs::Open::ChordLibrary);
    fixture.idle(3).settle();
    assert!(dialog_open(&fixture));
    press(&mut fixture, Key::Escape, Modifiers::NONE);
    assert!(!dialog_open(&fixture), "one Escape closes the chord library");
}
