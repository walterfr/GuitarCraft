//! The keyboard of the editor: which key does what, as plain data so it can be tested without a window.

use egui::{Event, Key, Modifiers};

/// What a key press asks for.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum KeyAction {
    /// Run the engine command with this id.
    Command(&'static str),
    /// A digit key: part of a one or two digit fret.
    Digit(u8),
    /// Open the command palette.
    Palette,
    /// Show or hide the editing palette panel.
    TogglePanel,
}

fn digit(key: Key) -> Option<u8> {
    Some(match key {
        Key::Num0 => 0,
        Key::Num1 => 1,
        Key::Num2 => 2,
        Key::Num3 => 3,
        Key::Num4 => 4,
        Key::Num5 => 5,
        Key::Num6 => 6,
        Key::Num7 => 7,
        Key::Num8 => 8,
        Key::Num9 => 9,
        _ => return None,
    })
}

/// The action of `key` pressed with `mods`. `has_selection` decides what Delete and Backspace remove: the selected beats or the note.
pub fn map(key: Key, mods: Modifiers, has_selection: bool) -> Option<KeyAction> {
    use KeyAction::{Command, Palette, TogglePanel};
    let (ctrl, shift, alt) = (mods.command, mods.shift, mods.alt);
    let cmd = |id| Some(Command(id));
    match (key, ctrl, shift, alt) {
        (Key::E, true, false, false) => Some(Palette),
        (Key::F2, false, false, false) => Some(TogglePanel),
        (Key::Z, true, false, false) => cmd("edit.undo"),
        (Key::Y, true, false, false) => cmd("edit.redo"),
        (Key::Z, true, true, false) => cmd("edit.redo"),
        (Key::X, true, false, false) => cmd("edit.cut"),
        (Key::C, true, false, false) => cmd("edit.copy"),
        (Key::V, true, false, false) => cmd("edit.paste"),
        (Key::C, true, true, false) => cmd("bar.copy"),
        (Key::V, true, true, false) => cmd("bar.paste"),
        (Key::ArrowLeft, false, false, true) => cmd("navigate.previous_section"),
        (Key::ArrowRight, false, false, true) => cmd("navigate.next_section"),
        (Key::ArrowUp, false, false, true) => cmd("note.shift_string_up"),
        (Key::ArrowDown, false, false, true) => cmd("note.shift_string_down"),
        (Key::ArrowLeft, false, true, false) => cmd("select.extend_left"),
        (Key::ArrowRight, false, true, false) => cmd("select.extend_right"),
        (_, false, false, false) => plain(key, has_selection),
        _ => None,
    }
}

/// Keys with no modifier.
fn plain(key: Key, has_selection: bool) -> Option<KeyAction> {
    use KeyAction::Command;
    if let Some(d) = digit(key) {
        return Some(KeyAction::Digit(d));
    }
    let id = match key {
        Key::ArrowLeft => "navigate.left",
        Key::ArrowRight => "navigate.right",
        Key::ArrowUp => "navigate.up",
        Key::ArrowDown => "navigate.down",
        Key::Escape => "select.clear",
        Key::Delete | Key::Backspace if has_selection => "edit.delete_selection",
        Key::Delete | Key::Backspace => "note.delete",
        Key::Plus | Key::Equals => "beat.shorter",
        Key::Minus => "beat.longer",
        Key::Period => "beat.toggle_dot",
        Key::Comma => "beat.toggle_double_dot",
        Key::A => "note.cycle_accidental",
        Key::X => "note.toggle_dead",
        _ => return None,
    };
    Some(Command(id))
}

/// Whether F11 (full screen) was pressed. Nothing else counts, so keys typed into a text field never toggle it.
pub fn fullscreen_pressed(events: &[Event]) -> bool {
    events.iter().any(|e| matches!(e, Event::Key { key: Key::F11, pressed: true, modifiers, .. } if *modifiers == Modifiers::NONE))
}

/// The actions of this frame's `events`, in order. While a text field has focus (`typing`) only the palette and panel keys act, so typing
/// never edits the score. The platform may report Ctrl+C/X/V as clipboard events instead of keys; both ways give the same action once.
pub fn actions(events: &[Event], mods: Modifiers, typing: bool, has_selection: bool) -> Vec<KeyAction> {
    let mut out: Vec<KeyAction> = Vec::new();
    for event in events {
        let action = match event {
            Event::Key { key, pressed: true, modifiers, .. } => map(*key, *modifiers, has_selection),
            Event::Copy => map(Key::C, Modifiers { command: true, ..mods }, has_selection),
            Event::Cut => map(Key::X, Modifiers { command: true, ..mods }, has_selection),
            Event::Paste(_) => map(Key::V, Modifiers { command: true, ..mods }, has_selection),
            _ => None,
        };
        let allowed = !typing || matches!(action, Some(KeyAction::Palette | KeyAction::TogglePanel));
        let Some(action) = action.filter(|_| allowed) else { continue };
        let clipboard = matches!(event, Event::Copy | Event::Cut | Event::Paste(_));
        if !(clipboard && out.last() == Some(&action)) {
            out.push(action);
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    const NONE: Modifiers = Modifiers::NONE;
    const CTRL: Modifiers = Modifiers::COMMAND;

    fn press(key: Key, modifiers: Modifiers) -> Event {
        Event::Key { key, physical_key: None, pressed: true, repeat: false, modifiers }
    }

    #[test]
    fn every_mapped_command_exists_in_the_registry() {
        let all = [
            Key::ArrowLeft,
            Key::ArrowRight,
            Key::ArrowUp,
            Key::ArrowDown,
            Key::Delete,
            Key::Plus,
            Key::Minus,
            Key::Period,
            Key::Comma,
            Key::A,
            Key::X,
            Key::Escape,
        ];
        let mut ids = Vec::new();
        for key in all {
            ids.extend(map(key, NONE, false).into_iter().chain(map(key, NONE, true)));
            for mods in [CTRL, Modifiers::SHIFT, Modifiers::ALT, Modifiers::COMMAND | Modifiers::SHIFT] {
                ids.extend(map(key, mods, false));
            }
        }
        ids.extend(
            [Key::Z, Key::Y, Key::C, Key::V].into_iter().flat_map(|k| [map(k, CTRL, false), map(k, CTRL | Modifiers::SHIFT, false)]).flatten(),
        );
        for id in ids {
            if let KeyAction::Command(id) = id {
                assert!(guitarcraft_engine::command(id).is_some(), "{id} is not a registry command");
            }
        }
    }

    #[test]
    fn keys_match_the_documented_shortcuts() {
        assert_eq!(map(Key::Z, CTRL | Modifiers::SHIFT, false), Some(KeyAction::Command("edit.redo")));
        assert_eq!(map(Key::ArrowDown, Modifiers::ALT, false), Some(KeyAction::Command("note.shift_string_down")));
        assert_eq!(map(Key::ArrowRight, Modifiers::SHIFT, false), Some(KeyAction::Command("select.extend_right")));
        assert_eq!(map(Key::V, CTRL | Modifiers::SHIFT, false), Some(KeyAction::Command("bar.paste")));
        assert_eq!(map(Key::Delete, NONE, true), Some(KeyAction::Command("edit.delete_selection")));
        assert_eq!(map(Key::Delete, NONE, false), Some(KeyAction::Command("note.delete")));
        assert_eq!(map(Key::Num7, NONE, false), Some(KeyAction::Digit(7)));
        assert_eq!(map(Key::E, CTRL, false), Some(KeyAction::Palette));
    }

    #[test]
    fn only_a_bare_f11_press_asks_for_full_screen() {
        assert!(fullscreen_pressed(&[press(Key::F11, NONE)]));
        assert!(!fullscreen_pressed(&[press(Key::F11, CTRL), press(Key::F10, NONE), Event::Text("x".into())]));
        assert!(!fullscreen_pressed(&[Event::Key { key: Key::F11, physical_key: None, pressed: false, repeat: false, modifiers: NONE }]));
    }

    #[test]
    fn typing_blocks_editing_keys_but_not_the_palette() {
        let events = [press(Key::Num1, NONE), press(Key::ArrowLeft, NONE), press(Key::E, CTRL)];
        assert_eq!(actions(&events, NONE, true, false), [KeyAction::Palette]);
        assert_eq!(actions(&events, NONE, false, false).len(), 3);
    }

    #[test]
    fn a_clipboard_event_and_its_key_press_act_once() {
        let events = [press(Key::C, CTRL), Event::Copy];
        assert_eq!(actions(&events, CTRL, false, false), [KeyAction::Command("edit.copy")]);
        // Repeated digits are two entries, not one.
        assert_eq!(actions(&[press(Key::Num1, NONE), press(Key::Num1, NONE)], NONE, false, false).len(), 2);
    }
}
