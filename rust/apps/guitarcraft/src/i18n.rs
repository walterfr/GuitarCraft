//! UI translations powered by `craft-i18n`, defaulting to the system locale when set to Automatic.

use craft_host::{AppInfo, Host};
use craft_i18n::{Embedded, I18n, Lang};
use std::sync::{Arc, OnceLock, PoisonError, RwLock};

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

fn engine() -> &'static Arc<I18n> {
    static ENGINE: OnceLock<Arc<I18n>> = OnceLock::new();
    ENGINE.get_or_init(|| {
        let (i18n, _problems) = I18n::new(EMBEDDED, &["pt-BR"]);
        Arc::new(i18n)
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

/// Translates `template` and fills its `{name}` placeholders, so a translation can move them.
pub fn tr_fmt(template: &str, args: &[(&str, &str)]) -> String {
    craft_i18n::fmt_plain(&tr(template), args)
}

/// Translates a finished English message from a lower layer (engine, reader) by its `@msg` template, falling back to `english`.
pub fn tr_message(english: &str) -> String {
    let i18n = engine();
    i18n.message(resolve_lang(active_language(), i18n), english)
}

/// The craft-ui host that words its widgets (OK, Cancel, search…) in the active language; a new one only when the language changes.
pub fn host() -> Arc<Host> {
    thread_local! {
        static HOST: std::cell::RefCell<Option<Arc<Host>>> = const { std::cell::RefCell::new(None) };
    }
    let i18n = engine();
    let lang = resolve_lang(active_language(), i18n);
    HOST.with_borrow_mut(|cached| match cached {
        Some(host) if host.lang() == lang => Arc::clone(host),
        _ => {
            let app = AppInfo { id: "guitarcraft", name: "GuitarCraft", version: env!("CARGO_PKG_VERSION") };
            Arc::clone(cached.insert(Arc::new(Host::builder(app).i18n(Arc::clone(i18n)).lang(lang).build())))
        }
    })
}

/// Whether the pt-BR catalog has a plain row for `source`.
#[cfg(test)]
pub(crate) fn has_pt_br(source: &str) -> bool {
    let i18n = engine();
    i18n.get(resolve_lang(LanguageChoice::PtBr, i18n), "", source).is_some()
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Mutex;

    static GLOBAL_LANG_LOCK: Mutex<()> = Mutex::new(());

    /// The string literals passed straight to `tr(` and `tr_fmt(` in the app's sources.
    fn translated_literals(dir: &std::path::Path, out: &mut Vec<(String, String)>) {
        for entry in std::fs::read_dir(dir).unwrap() {
            let path = entry.unwrap().path();
            if path.is_dir() {
                translated_literals(&path, out);
            } else if !path.ends_with("i18n.rs") && !path.ends_with("ui_tests.rs") {
                let text = std::fs::read_to_string(&path).unwrap();
                for call in ["tr(", "tr_fmt("] {
                    for after in text.split(call).skip(1) {
                        let literal = after.trim_start().strip_prefix('"').and_then(|rest| rest.split('"').next());
                        out.extend(literal.filter(|l| !l.contains('\\')).map(|l| (path.display().to_string(), l.to_owned())));
                    }
                }
            }
        }
    }

    #[test]
    fn pt_br_catalog_is_valid_and_covers_every_translated_literal() {
        let (entries, problems) = craft_i18n::catalog::parse(PT_BR_CATALOG, craft_i18n::plural_forms("pt-BR"));
        assert!(problems.is_empty(), "catalog problems: {problems:?}");
        assert!(engine().check_all().is_empty(), "engine problems: {:?}", engine().check_all());

        let mut literals = Vec::new();
        translated_literals(&std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("src"), &mut literals);
        assert!(!literals.is_empty());
        let missing: Vec<_> = literals.iter().filter(|(_, l)| !entries.iter().any(|e| e.context.is_empty() && e.source == *l)).collect();
        assert!(missing.is_empty(), "no pt-BR translation: {missing:#?}");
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
