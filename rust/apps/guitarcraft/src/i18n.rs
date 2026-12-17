//! UI translations powered by `craft-i18n`, defaulting to the system locale when set to Automatic.

use craft_i18n::{Embedded, I18n, Lang};
use std::sync::{OnceLock, PoisonError, RwLock};

/// Embedded Brazilian Portuguese catalog (`pt-BR.tsv`).
const PT_BR_CATALOG: &str = include_str!("../i18n/pt-BR.tsv");

static EMBEDDED: &Embedded = &[("pt-BR", "", PT_BR_CATALOG)];
static LANGUAGE: RwLock<LanguageChoice> = RwLock::new(LanguageChoice::Auto);

thread_local! {
    static THREAD_LANG: std::cell::Cell<Option<LanguageChoice>> = const { std::cell::Cell::new(None) };
}

/// User-selectable interface language.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum LanguageChoice {
    #[default]
    Auto,
    En,
    PtBr,
}

impl LanguageChoice {
    /// All supported language choices in menu order.
    pub const ALL: [Self; 3] = [Self::Auto, Self::En, Self::PtBr];

    /// Parses a persisted preference value (`"en"`, `"pt-BR"` / `"pt"` / `"pt_BR"`, or `""` for automatic).
    pub fn from_pref(value: &str) -> Self {
        let trimmed = value.trim();
        if trimmed.eq_ignore_ascii_case("en") {
            Self::En
        } else if trimmed.eq_ignore_ascii_case("pt-br") || trimmed.eq_ignore_ascii_case("pt_br") || trimmed.eq_ignore_ascii_case("pt") {
            Self::PtBr
        } else {
            Self::Auto
        }
    }

    /// Serialized preference value for `Prefs::language`.
    pub fn as_pref(self) -> &'static str {
        match self {
            Self::Auto => "",
            Self::En => "en",
            Self::PtBr => "pt-BR",
        }
    }

    /// Display label for the View -> Language menu.
    pub fn label(self) -> &'static str {
        match self {
            Self::Auto => "Automatic",
            Self::En => "English",
            Self::PtBr => "Português (Brasil)",
        }
    }
}

fn engine() -> &'static I18n {
    static ENGINE: OnceLock<I18n> = OnceLock::new();
    ENGINE.get_or_init(|| {
        let (i18n, _problems) = I18n::new(EMBEDDED, &["pt-BR"]);
        i18n
    })
}

fn resolve_lang(choice: LanguageChoice, i18n: &I18n) -> Lang {
    match choice {
        LanguageChoice::Auto => i18n.system_lang(),
        LanguageChoice::En => Lang::EN,
        LanguageChoice::PtBr => i18n.from_code("pt-BR").unwrap_or(Lang::EN),
    }
}

/// Sets the active interface language.
pub fn set_language(choice: LanguageChoice) {
    *LANGUAGE.write().unwrap_or_else(PoisonError::into_inner) = choice;
}

/// Returns the global interface language choice.
pub fn language() -> LanguageChoice {
    *LANGUAGE.read().unwrap_or_else(PoisonError::into_inner)
}

/// Sets a thread-local language override (`None` falls back to the global language).
pub fn set_thread_language(choice: Option<LanguageChoice>) {
    THREAD_LANG.with(|lang| lang.set(choice));
}

/// Returns the active interface language for the current thread.
pub fn active_language() -> LanguageChoice {
    THREAD_LANG.with(|lang| lang.get()).unwrap_or_else(language)
}

/// Translates `source` for an explicit `choice`, falling back to `source`.
pub fn tr_for(choice: LanguageChoice, source: &str) -> String {
    let i18n = engine();
    let lang = resolve_lang(choice, i18n);
    i18n.t(lang, source).to_owned()
}

/// Translates `source` in the active language, falling back to `source`.
pub fn tr(source: &str) -> String {
    tr_for(active_language(), source)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Mutex;

    static GLOBAL_LANG_LOCK: Mutex<()> = Mutex::new(());

    #[test]
    fn pt_br_catalog_parses_cleanly_with_at_least_150_entries() {
        let (entries, problems) = craft_i18n::catalog::parse(PT_BR_CATALOG, craft_i18n::plural_forms("pt-BR"));
        assert!(problems.is_empty(), "catalog problems: {problems:?}");
        assert!(entries.len() >= 150, "expected >= 150 entries, got {}", entries.len());
        assert!(engine().check_all().is_empty(), "engine problems: {:?}", engine().check_all());
    }

    #[test]
    fn language_choice_pref_round_trip() {
        assert_eq!(LanguageChoice::from_pref(""), LanguageChoice::Auto);
        assert_eq!(LanguageChoice::from_pref("unknown"), LanguageChoice::Auto);
        assert_eq!(LanguageChoice::from_pref("en"), LanguageChoice::En);
        assert_eq!(LanguageChoice::from_pref("pt-BR"), LanguageChoice::PtBr);
        assert_eq!(LanguageChoice::from_pref("pt"), LanguageChoice::PtBr);
        assert_eq!(LanguageChoice::from_pref("pt_BR"), LanguageChoice::PtBr);

        assert_eq!(LanguageChoice::Auto.as_pref(), "");
        assert_eq!(LanguageChoice::En.as_pref(), "en");
        assert_eq!(LanguageChoice::PtBr.as_pref(), "pt-BR");

        assert_eq!(LanguageChoice::Auto.label(), "Automatic");
        assert_eq!(LanguageChoice::En.label(), "English");
        assert_eq!(LanguageChoice::PtBr.label(), "Português (Brasil)");
    }

    #[test]
    fn english_and_pt_br_translations_and_fallback() {
        let _guard = GLOBAL_LANG_LOCK.lock().unwrap_or_else(PoisonError::into_inner);
        let prev = language();

        set_language(LanguageChoice::En);
        assert_eq!(language(), LanguageChoice::En);
        assert_eq!(tr("View"), "View");
        assert_eq!(tr("File"), "File");
        assert_eq!(tr("Print…"), "Print…");
        assert_eq!(tr("Language"), "Language");
        assert_eq!(tr("Chord library"), "Chord library");
        assert_eq!(tr("Untranslated string"), "Untranslated string");

        set_language(LanguageChoice::PtBr);
        assert_eq!(language(), LanguageChoice::PtBr);
        assert_eq!(tr("View"), "Exibir");
        assert_eq!(tr("File"), "Arquivo");
        assert_eq!(tr("Print…"), "Imprimir…");
        assert_eq!(tr("Language"), "Idioma");
        assert_eq!(tr("Chord library"), "Biblioteca de acordes");
        assert_eq!(tr("Untranslated string"), "Untranslated string");

        set_language(prev);
    }

    #[test]
    fn thread_language_override_isolates_tr_without_mutating_global() {
        let _guard = GLOBAL_LANG_LOCK.lock().unwrap_or_else(PoisonError::into_inner);
        let prev = language();

        set_language(LanguageChoice::En);
        set_thread_language(Some(LanguageChoice::PtBr));
        assert_eq!(language(), LanguageChoice::En);
        assert_eq!(active_language(), LanguageChoice::PtBr);
        assert_eq!(tr("View"), "Exibir");
        assert_eq!(tr("Show chord diagrams"), "Mostrar diagramas de acordes");

        set_thread_language(None);
        assert_eq!(language(), LanguageChoice::En);
        assert_eq!(active_language(), LanguageChoice::En);
        assert_eq!(tr("View"), "View");

        set_language(prev);
    }
}
