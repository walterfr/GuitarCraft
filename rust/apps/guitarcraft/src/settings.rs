//! What the app remembers between runs, kept by `craft-settings` in the platform's config folder.

use craft_settings::Settings;
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};

/// Recent files kept.
const MAX_RECENT: usize = 10;

fn default_true() -> bool {
    true
}

#[derive(Serialize, Deserialize, Clone, PartialEq, Debug)]
#[serde(default)]
pub struct Prefs {
    /// Most recent first.
    pub recent: Vec<PathBuf>,
    /// The SoundFont playback uses instead of the built-in plucked-string synth.
    pub soundfont: Option<PathBuf>,
    /// Whether the score pages show light paper (the default) or dark.
    pub dark_paper: bool,
    /// Preferred UI language (`""` for automatic, `"en"`, `"pt-BR"`).
    pub language: String,
    /// Whether GuitarCraft checks GitHub releases on startup.
    #[serde(default = "default_true")]
    pub check_updates: bool,
}

impl Default for Prefs {
    fn default() -> Self {
        Self { recent: Vec::new(), soundfont: None, dark_paper: false, language: String::new(), check_updates: true }
    }
}

impl Settings for Prefs {
    const APP_ID: &'static str = "guitarcraft";
    const SCHEMA_VERSION: u32 = 1;
}

impl Prefs {
    /// Moves `path` to the front of the recent files.
    pub fn remember(&mut self, path: &Path) {
        self.recent.retain(|p| p != path);
        self.recent.insert(0, path.to_path_buf());
        self.recent.truncate(MAX_RECENT);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use craft_settings::SettingsStore;

    #[test]
    fn remember_moves_to_front_without_duplicates_and_caps() {
        let mut prefs = Prefs::default();
        for n in 0..MAX_RECENT + 3 {
            prefs.remember(Path::new(&format!("score{n}.gp")));
        }
        prefs.remember(Path::new("score5.gp"));
        assert_eq!(prefs.recent.len(), MAX_RECENT);
        assert_eq!(prefs.recent[0], Path::new("score5.gp"));
        assert_eq!(prefs.recent.iter().filter(|p| p.as_path() == Path::new("score5.gp")).count(), 1);
    }

    #[test]
    fn prefs_survive_a_restart() {
        let dir = std::env::temp_dir().join(format!("guitarcraft-prefs-{}", std::process::id()));
        let wanted = Prefs {
            recent: vec!["a.gp".into(), "b.gp5".into()],
            soundfont: Some("sound.sf2".into()),
            dark_paper: true,
            language: "pt-BR".to_owned(),
            check_updates: false,
        };
        let (mut store, _) = SettingsStore::<Prefs>::open_at(&dir);
        store.set(wanted.clone());
        assert!(store.flush().is_ok());
        let (reopened, _) = SettingsStore::<Prefs>::open_at(&dir);
        assert_eq!(reopened.get(), &wanted);
        let _ = std::fs::remove_dir_all(&dir);
    }
}
