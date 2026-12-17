//! Whole-window UI tests: the app's frame runs headless in craft-ui's test fixture (the same egui accessibility tree
//! `egui_kittest` reads, without a GPU), and the tests query controls by accessible label and role.

use crate::{App, State, dialogs, panels};
use craft_ui::runtime::access::Role;
use craft_ui::shell::app::ShellApp as _;
use craft_ui::testing::Fixture;
use egui::{Key, Modifiers, Vec2};
use guitarcraft_model::Duration;
use std::cell::RefCell;
use std::rc::Rc;

const SAMPLE: &[u8] = include_bytes!("../../../../composeApp/src/desktopMain/resources/sample.gp");

fn window(open_sample: bool) -> (Rc<RefCell<App>>, Fixture) {
    window_sized(open_sample, Vec2::new(1400.0, 900.0))
}

fn window_sized(open_sample: bool, size: Vec2) -> (Rc<RefCell<App>>, Fixture) {
    let mut state = State { lang_override: Some(crate::i18n::LanguageChoice::En), ..State::default() };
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
        ("Global view", panels::DockTab::Global, "Close dock"),
        ("Mixer", panels::DockTab::Mixer, "Solo"),
    ];
    for (tab_label, expected_tab, expected_control) in tabs {
        click_label(&mut fixture, tab_label);
        assert_eq!(app.borrow().state.docks.dock, Some(expected_tab));
        assert!(fixture.by_label(expected_control).is_some(), "{tab_label} shows {expected_control}");
    }

    click_label(&mut fixture, "Close dock");
    assert_eq!(app.borrow().state.docks.dock, None);
}

#[test]
fn view_menu_toggles_dark_paper_and_restores_preference() {
    let (app, mut fixture) = window(true);
    let initial = app.borrow().state.files.prefs().dark_paper;
    let first = if initial { "Light paper" } else { "Dark paper" };
    let second = if initial { "Dark paper" } else { "Light paper" };

    click_label(&mut fixture, "View");
    click_label(&mut fixture, first);
    assert_eq!(app.borrow().state.files.prefs().dark_paper, !initial);

    click_label(&mut fixture, "View");
    click_label(&mut fixture, second);
    assert_eq!(app.borrow().state.files.prefs().dark_paper, initial);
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
fn studio_toolbar_toggles_panels_and_track_chips_switch_track() {
    let (app, mut fixture) = window(true);
    assert!(!app.borrow().state.docks.inspector);
    click_label(&mut fixture, "Toggle Inspector");
    assert!(app.borrow().state.docks.inspector);

    click_label(&mut fixture, "Toggle Fretboard");
    assert_eq!(app.borrow().state.docks.dock, Some(panels::DockTab::Fretboard));

    assert_eq!(app.borrow().state.open.as_ref().map(|o| o.track), Some(0));
    click_label(&mut fixture, "2. Bass");
    assert_eq!(app.borrow().state.open.as_ref().map(|o| o.track), Some(1));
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

    assert!(fixture.by_label("Vozes e Histórico").is_some(), "Editing palette header translates");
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
            click_label(&mut fixture, "Toggle Mixer");
            let score = fixture.by_label("Score").expect("the score region").rect;
            assert!(score.width() > size.x / 2.0, "{key:?} at {size:?} leaves the score {score:?}");
            assert!(score.height() > size.y / 4.0, "the mixer at {size:?} leaves the score {score:?}");
        }
    }
}

#[test]
fn the_status_line_of_the_display_is_above_the_track_strip() {
    for width in [1400.0, 1200.0, 800.0] {
        let (_, fixture) = window_sized(true, Vec2::new(width, 900.0));
        let status = fixture.texts().iter().find(|t| t.text.starts_with("Bar 1/")).expect("the status line is painted");
        assert!(status.clip.contains_rect(status.rect), "{width}: {:?} is cut by {:?}", status.rect, status.clip);
        let strip = fixture.by_label("1. Lead Guitar").expect("the first track's chip").rect;
        assert!(status.rect.bottom() <= strip.top(), "{width}: {:?} runs into {strip:?}", status.rect);
        assert!(strip.top() - status.rect.bottom() >= 5.0, "{width}: the display's lower edge is cut by {strip:?}");
        assert!(strip.top() - status.rect.bottom() < strip.height(), "{width}: an empty band above {strip:?}");
        let last = fixture.by_label("Zoom in").expect("the last button of the bar").rect;
        assert!(last.right() <= width, "{width}: {last:?} is past the window's edge");
    }
}
