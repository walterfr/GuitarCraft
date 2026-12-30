//! What the app remembers between runs, kept by `craft-settings` in the platform's config folder.

use craft_settings::Settings;
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};

/// Recent files kept.
const MAX_RECENT: usize = 10;

fn default_true() -> bool {
    true
}

/// Most strings a saved tuning may have (the editor's limit).
const MAX_TUNING_STRINGS: usize = 10;

/// A tuning the user saved under a name, strings high to low as MIDI pitches.
#[derive(Serialize, Deserialize, Clone, PartialEq, Debug)]
pub struct SavedTuning {
    pub name: String,
    pub strings: Vec<i32>,
}

impl SavedTuning {
    /// Whether a hand-edited or damaged file left something the editor can use.
    fn is_usable(&self) -> bool {
        !self.name.trim().is_empty() && (1..=MAX_TUNING_STRINGS).contains(&self.strings.len()) && self.strings.iter().all(|p| (0..=127).contains(p))
    }
}

/// Reads the saved tunings one by one, dropping each that is malformed or out of range instead of failing the whole file.
fn lenient_tunings<'de, D: serde::Deserializer<'de>>(d: D) -> Result<Vec<SavedTuning>, D::Error> {
    let raw = serde_json::Value::deserialize(d)?;
    Ok(raw
        .as_array()
        .into_iter()
        .flatten()
        .cloned()
        .filter_map(|v| serde_json::from_value::<SavedTuning>(v).ok())
        .filter(SavedTuning::is_usable)
        .collect())
}

/// The paper of the score pages.
#[derive(Serialize, Clone, Copy, PartialEq, Eq, Debug, Default)]
#[serde(rename_all = "lowercase")]
pub enum Paper {
    /// Dark when the system is, light when it is not.
    #[default]
    System,
    Light,
    Dark,
}

impl Paper {
    pub fn is_dark(self, system_dark: bool) -> bool {
        match self {
            Self::System => system_dark,
            Self::Light => false,
            Self::Dark => true,
        }
    }

    /// The other paper than the one shown; the one the system would show means following it again.
    pub fn toggled(self, system_dark: bool) -> Self {
        match !self.is_dark(system_dark) {
            dark if dark == system_dark => Self::System,
            true => Self::Dark,
            false => Self::Light,
        }
    }
}

/// Also reads the `dark_paper` of older files: `true` was chosen, `false` was the default and follows the system.
fn lenient_paper<'de, D: serde::Deserializer<'de>>(d: D) -> Result<Paper, D::Error> {
    let raw = serde_json::Value::deserialize(d)?;
    Ok(match (raw.as_bool(), raw.as_str()) {
        (Some(true), _) | (_, Some("dark")) => Paper::Dark,
        (_, Some("light")) => Paper::Light,
        _ => Paper::System,
    })
}

#[derive(Serialize, Deserialize, Clone, PartialEq, Debug)]
#[serde(default)]
pub struct Prefs {
    /// Most recent first.
    pub recent: Vec<PathBuf>,
    /// The SoundFont playback uses instead of the built-in plucked-string synth.
    pub soundfont: Option<PathBuf>,
    #[serde(alias = "dark_paper", deserialize_with = "lenient_paper")]
    pub paper: Paper,
    /// Preferred UI language (`""` for automatic, `"en"`, `"pt-BR"`).
    pub language: String,
    /// Whether GuitarCraft checks GitHub releases on startup.
    #[serde(default = "default_true")]
    pub check_updates: bool,
    /// Tunings saved from the track inspector, in the order they were saved.
    #[serde(deserialize_with = "lenient_tunings")]
    pub custom_tunings: Vec<SavedTuning>,
    /// Whether the editing palette, the inspector and the tracks open with a score, as they were left; none until they are
    /// changed.
    pub panels: Option<[bool; 3]>,
}

impl Default for Prefs {
    fn default() -> Self {
        Self {
            recent: Vec::new(),
            soundfont: None,
            paper: Paper::System,
            language: String::new(),
            check_updates: true,
            custom_tunings: Vec::new(),
            panels: None,
        }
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

/// Saves `strings` under `name`, replacing a tuning of the same name; nothing when the name is blank or the strings unusable.
pub fn save_tuning(list: &mut Vec<SavedTuning>, name: &str, strings: &[i32]) {
    let tuning = SavedTuning { name: name.trim().to_owned(), strings: strings.to_vec() };
    if tuning.is_usable() {
        list.retain(|t| t.name != tuning.name);
        list.push(tuning);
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
            paper: Paper::Light,
            language: "pt-BR".to_owned(),
            check_updates: false,
            custom_tunings: vec![SavedTuning { name: "Open D".to_owned(), strings: vec![62, 57, 54, 50, 45, 38] }],
            panels: Some([true, false, true]),
        };
        let (mut store, _) = SettingsStore::<Prefs>::open_at(&dir);
        store.set(wanted.clone());
        assert!(store.flush().is_ok());
        let (reopened, _) = SettingsStore::<Prefs>::open_at(&dir);
        assert_eq!(reopened.get(), &wanted);
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn an_old_settings_file_loads_and_saving_a_tuning_replaces_the_same_name() {
        let old: Prefs = serde_json::from_str(r#"{"recent":["a.gp"],"dark_paper":true}"#).unwrap_or_default();
        assert!(old.paper == Paper::Dark && old.custom_tunings.is_empty());
        let mut list = Vec::new();
        save_tuning(&mut list, " Drop C ", &[60, 55, 51, 46, 41, 36]);
        save_tuning(&mut list, "Drop C", &[62, 57, 53, 48, 43, 38]);
        save_tuning(&mut list, "  ", &[60]);
        assert_eq!(list, vec![SavedTuning { name: "Drop C".to_owned(), strings: vec![62, 57, 53, 48, 43, 38] }]);
    }

    #[test]
    fn the_paper_follows_the_system_until_another_is_chosen() {
        let old: Prefs = serde_json::from_str(r#"{"dark_paper":false}"#).unwrap_or_default();
        assert_eq!(old.paper, Paper::System, "the old default was not a choice");
        for system_dark in [false, true] {
            assert_eq!(Paper::System.is_dark(system_dark), system_dark);
            let chosen = Paper::System.toggled(system_dark);
            assert!(chosen.is_dark(true) != system_dark && chosen.is_dark(false) != system_dark, "a chosen paper stays when the system changes");
            assert_eq!(chosen.toggled(system_dark), Paper::System);
        }
    }

    #[test]
    fn damaged_or_out_of_range_saved_tunings_are_ignored_not_fatal() {
        let json = r#"{"custom_tunings":[{"name":"ok","strings":[64,59]},{"name":"high","strings":[64,200]},{"name":"","strings":[40]},
            {"name":"none","strings":[]},{"name":"junk","strings":"x"},7,{"name":"long","strings":[1,2,3,4,5,6,7,8,9,10,11]}]}"#;
        let prefs: Prefs = serde_json::from_str(json).unwrap_or_default();
        assert_eq!(prefs.custom_tunings, vec![SavedTuning { name: "ok".to_owned(), strings: vec![64, 59] }]);
        let prefs: Prefs = serde_json::from_str(r#"{"custom_tunings":null,"dark_paper":true}"#).unwrap_or_default();
        assert!(prefs.paper == Paper::Dark && prefs.custom_tunings.is_empty(), "the other preferences survive");
    }
}
