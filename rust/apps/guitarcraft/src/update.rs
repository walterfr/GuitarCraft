//! In-app update check and self-update dialogs backed by `craft-update`.

use crate::i18n::tr_fmt;
use craft_ui::dialog::{DialogHost, DialogResult};
use craft_update::App;
use craft_update::stack_dialogs::{CheckChoice, UpdateCheckDialog, UpdatePromptDialog};
use craft_update::updater::{Action, Status, Updater, download_action};
use egui::{Ui, ViewportCommand};

/// 128 px PNG app icon shown in update dialogs.
pub const ICON_128_PNG: &[u8] = include_bytes!("../../../../assets/app-icon/hicolor/128x128/apps/com.guitarcraft.app.png");

/// GuitarCraft's app identity for `craft-update`.
pub static APP: App = App {
    id: "guitarcraft",
    name: "GuitarCraft",
    tagline: "Guitar tablature & score editor",
    repo: "walterfr/GuitarCraft",
    former_ids: &[],
    former_names: &[],
    icon_png: Some(ICON_128_PNG),
    accent: Some([0xE8, 0xA2, 0x3A]),
    developer: "GuitarCraft",
    bundle_id_override: Some("com.guitarcraft.app"),
};

/// Update checker state and the `DialogHost` that renders update dialogs.
pub struct UpdateState {
    updater: Updater,
    dialogs: DialogHost,
}

/// Words the updater's own messages (its prompt notes) in the interface language.
fn translate(text: &str, args: &[(&str, &str)]) -> String {
    tr_fmt(text, args)
}

impl Default for UpdateState {
    fn default() -> Self {
        Self { updater: Updater::new(&APP, env!("CARGO_PKG_VERSION")).with_translator(translate), dialogs: DialogHost::new() }
    }
}

impl UpdateState {
    /// Offline update state using a custom check source for tests.
    #[cfg(test)]
    pub fn with_source(source: craft_update::updater::CheckSource) -> Self {
        Self { updater: Updater::new(&APP, env!("CARGO_PKG_VERSION")).with_translator(translate).with_source(source), dialogs: DialogHost::new() }
    }

    /// Enables or disables network update checks.
    pub fn set_checks_enabled(&mut self, enabled: bool) {
        self.updater.set_checks_enabled(enabled);
    }

    /// Runs the quiet startup update check once and reads any previous install outcome.
    pub fn check_at_start(&mut self) {
        self.updater.check_at_start();
    }

    /// Starts a manual update check and opens the check-result dialog.
    pub fn check_now(&mut self) {
        self.updater.check_now();
        self.open_check_dialog();
    }

    /// Whether an update dialog is currently open or queued.
    pub fn is_open(&self) -> bool {
        !self.dialogs.is_empty()
    }

    /// Current status of the updater.
    #[cfg(test)]
    pub fn status(&self) -> &Status {
        self.updater.status()
    }

    /// Polls background update work, runs update dialogs, and handles actions.
    pub fn show(&mut self, ui: &mut Ui, can_start: bool) {
        self.updater.tick(ui.ctx());
        if matches!(self.updater.status(), Status::Updated(_) | Status::InstallFailed(_))
            && !self.dialogs.is_open::<UpdateCheckDialog>()
            && !self.dialogs.is_open::<UpdatePromptDialog>()
        {
            self.open_check_dialog();
        }
        let action = self.updater.run(&mut self.dialogs, can_start);
        handle_action(ui, action);
        if let Some(check) = self.dialogs.get_mut::<UpdateCheckDialog>() {
            check.set_status(self.updater.status().clone());
            check.set_installing(self.updater.is_installing());
            check.set_message(self.updater.status_message());
        }
        self.dialogs.run(ui);
        if let Some(result) = self.dialogs.take::<UpdateCheckDialog>() {
            self.handle_check_result(ui, result, can_start);
        }
    }

    fn open_check_dialog(&mut self) {
        let mut dialog = UpdateCheckDialog::new(env!("CARGO_PKG_VERSION"));
        dialog.set_app(&APP);
        dialog.set_status(self.updater.status().clone());
        let _ = self.dialogs.open_unless_open(dialog);
    }

    fn handle_check_result(&mut self, ui: &mut Ui, result: DialogResult<CheckChoice>, can_start: bool) {
        let Some(choice) = result.ok() else {
            self.updater.dismiss_status();
            return;
        };
        match choice {
            CheckChoice::Close => self.updater.dismiss_status(),
            CheckChoice::CheckNow | CheckChoice::CheckAgain => self.check_now(),
            CheckChoice::RestartToUpdate => {
                self.updater.restart_to_update();
                ui.ctx().request_repaint();
            }
            CheckChoice::Update => {
                self.updater.request_install(can_start);
                ui.ctx().request_repaint();
            }
            CheckChoice::Download => {
                if let Some(release) = self.updater.available() {
                    handle_action(ui, download_action(&APP, release));
                }
                self.updater.dismiss_status();
            }
            _ => self.updater.dismiss_status(),
        }
    }
}

fn handle_action(ui: &mut Ui, action: Action) {
    match action {
        Action::None => {}
        Action::OpenUrl(url) => ui.ctx().open_url(egui::OpenUrl::new_tab(url)),
        Action::Close => ui.ctx().send_viewport_cmd(ViewportCommand::Close),
        _ => {}
    }
}

#[cfg(test)]
mod tests {
    use super::{APP, ICON_128_PNG, UpdateState};
    use craft_ui::runtime::words::CommonWords;
    use craft_ui::testing::Fixture;
    use craft_update::updater::Status;
    use std::cell::RefCell;
    use std::rc::Rc;
    use std::sync::Arc;
    use std::time::{Duration, Instant};

    #[test]
    fn update_words_and_notes_are_worded_in_the_interface_language() {
        use crate::i18n::{LanguageChoice, set_thread_language};
        use craft_update::stack_dialogs::UpdateWords;
        set_thread_language(Some(LanguageChoice::PtBr));
        let words = crate::i18n::host().words().set::<UpdateWords>();
        assert_eq!(std::borrow::Cow::<str>::from(words.later.clone()), "Mais tarde");
        assert_eq!(words.up_to_date.fill(&[("app", "GuitarCraft"), ("running", "1.0")]), "O GuitarCraft 1.0 é a versão mais recente.");
        assert_eq!(
            super::translate("The update could not be installed: {reason}", &[("reason", "disk")]),
            "Não foi possível instalar a atualização: disk"
        );
        set_thread_language(Some(LanguageChoice::En));
        assert_eq!(super::translate("The update could not be installed: {reason}", &[("reason", "disk")]), "The update could not be installed: disk");
        set_thread_language(None);
    }

    #[test]
    fn app_metadata_matches_guitarcraft_identity() {
        assert_eq!(APP.id, "guitarcraft");
        assert_eq!(APP.name, "GuitarCraft");
        assert_eq!(APP.repo, "walterfr/GuitarCraft");
        assert_eq!(APP.bundle_id(), "com.guitarcraft.app");
        assert_eq!(APP.accent, Some([0xE8, 0xA2, 0x3A]));
        assert!(!ICON_128_PNG.is_empty());
    }

    #[test]
    fn offline_check_now_reaches_up_to_date_and_closes() {
        let state = Rc::new(RefCell::new(UpdateState::with_source(Arc::new(|| Ok(None)))));
        state.borrow_mut().check_now();
        assert!(state.borrow().is_open());
        assert_eq!(state.borrow().status(), &Status::Checking);

        let driven = Rc::clone(&state);
        let mut fixture = Fixture::new(move |ui| driven.borrow_mut().show(ui, true));
        let deadline = Instant::now() + Duration::from_secs(5);
        while *state.borrow().status() == Status::Checking && Instant::now() < deadline {
            std::thread::sleep(Duration::from_millis(10));
            fixture.idle(1);
        }
        assert_eq!(state.borrow().status(), &Status::UpToDate);
        assert!(state.borrow().is_open());

        let ok_label = CommonWords::default().ok.as_str().to_owned();
        let ok = fixture.by_label(&ok_label).expect("OK button on UpToDate dialog");
        fixture.click(&ok).settle();
        assert!(!state.borrow().is_open());
        assert_eq!(state.borrow().status(), &Status::Idle);
    }
}
