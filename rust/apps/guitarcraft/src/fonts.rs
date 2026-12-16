//! Runtime opt-in loading of the SMuFL `Bravura.otf` music notation font from `CRAFT_FONTS_DIR`.
//!
//! Per Craft `standards/licences.md` (Fonts §2), the font bytes are never bundled in the Rust binary;
//! when `CRAFT_FONTS_DIR` is unset or invalid, the app runs normally with its built-in fonts.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

use std::io::Read as _;
use std::path::{Path, PathBuf};
use std::sync::Arc;

/// Environment variable pointing to the local `craft-fonts` checkout or font directory.
pub const CRAFT_FONTS_DIR_ENV: &str = "CRAFT_FONTS_DIR";

/// Font family and data key registered in `egui::FontDefinitions` when Bravura is loaded.
pub const BRAVURA_FAMILY: &str = "bravura";

/// Upper bound on font file size read from disk (8 MiB).
pub const MAX_FONT_BYTES: usize = 8 * 1024 * 1024;

/// Finds `Bravura.otf` inside `dir`, checking `bravura/Bravura.otf` before `Bravura.otf`.
pub fn find_bravura_in(dir: &Path) -> Option<PathBuf> {
    [dir.join("bravura").join("Bravura.otf"), dir.join("Bravura.otf")].into_iter().find(|path| path.is_file())
}

fn is_valid_sfnt_header(bytes: &[u8]) -> bool {
    bytes.get(..4).is_some_and(|magic| magic == b"OTTO" || magic == [0, 1, 0, 0])
}

/// Loads `Bravura.otf` from `dir`, returning `None` if missing, oversized, or not an OpenType/TrueType font.
pub fn load_bravura_from_dir(dir: &Path) -> Option<Vec<u8>> {
    if !dir.is_dir() {
        return None;
    }
    let path = find_bravura_in(dir)?;
    let len = std::fs::metadata(&path).ok()?.len();
    if len == 0 || len > MAX_FONT_BYTES as u64 {
        return None;
    }
    let file = std::fs::File::open(&path).ok()?;
    let mut bytes = Vec::new();
    file.take((MAX_FONT_BYTES + 1) as u64).read_to_end(&mut bytes).ok()?;
    if bytes.len() > MAX_FONT_BYTES || !is_valid_sfnt_header(&bytes) {
        return None;
    }
    Some(bytes)
}

/// Loads `Bravura.otf` from the directory named by `CRAFT_FONTS_DIR`, or returns `None` silently.
pub fn load_bravura_from_env() -> Option<Vec<u8>> {
    let dir = std::env::var_os(CRAFT_FONTS_DIR_ENV).filter(|value| !value.is_empty())?;
    load_bravura_from_dir(Path::new(&dir))
}

fn definitions_with_bravura(bytes: Vec<u8>) -> egui::FontDefinitions {
    let mut defs = egui::FontDefinitions::default();
    defs.font_data.insert(BRAVURA_FAMILY.to_owned(), Arc::new(egui::FontData::from_owned(bytes)));
    defs.families.insert(egui::FontFamily::Name(BRAVURA_FAMILY.into()), vec![BRAVURA_FAMILY.to_owned()]);
    defs.families.entry(egui::FontFamily::Proportional).or_default().push(BRAVURA_FAMILY.to_owned());
    defs
}

/// Installs preloaded Bravura font bytes into `ctx`, returning `true` when fonts were updated.
pub fn install_with_bytes(ctx: &egui::Context, bytes: Option<Vec<u8>>) -> bool {
    let Some(bytes) = bytes else {
        return false;
    };
    ctx.set_fonts(definitions_with_bravura(bytes));
    true
}

/// Installs `Bravura.otf` from `CRAFT_FONTS_DIR` into `ctx` when available, returning `true` if loaded.
pub fn install(ctx: &egui::Context) -> bool {
    install_with_bytes(ctx, load_bravura_from_env())
}

#[cfg(test)]
mod tests {
    use super::{
        BRAVURA_FAMILY, CRAFT_FONTS_DIR_ENV, MAX_FONT_BYTES, definitions_with_bravura, find_bravura_in, install_with_bytes, is_valid_sfnt_header,
        load_bravura_from_dir,
    };
    use std::fs::{self, File};
    use std::io::Write as _;
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicU64, Ordering};

    struct TempDir(PathBuf);

    impl TempDir {
        fn new(label: &str) -> Self {
            static NEXT: AtomicU64 = AtomicU64::new(0);
            let id = NEXT.fetch_add(1, Ordering::Relaxed);
            let path = std::env::temp_dir().join(format!("guitarcraft-fonts-{label}-{}-{id}", std::process::id()));
            let _ = fs::remove_dir_all(&path);
            fs::create_dir_all(&path).expect("create temp dir");
            Self(path)
        }
    }

    impl Drop for TempDir {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    #[test]
    fn find_bravura_in_prefers_nested_folder_and_ignores_directories() {
        let dir = TempDir::new("find");
        assert_eq!(find_bravura_in(&dir.0), None);

        let dir_as_file = dir.0.join("Bravura.otf");
        fs::create_dir(&dir_as_file).expect("create dir named Bravura.otf");
        assert_eq!(find_bravura_in(&dir.0), None);
        fs::remove_dir(&dir_as_file).expect("remove dir");

        let root_file = dir.0.join("Bravura.otf");
        fs::write(&root_file, b"OTTO\0\0").expect("write root Bravura.otf");
        assert_eq!(find_bravura_in(&dir.0), Some(root_file));

        let nested_dir = dir.0.join("bravura");
        fs::create_dir(&nested_dir).expect("create nested bravura dir");
        let nested_file = nested_dir.join("Bravura.otf");
        fs::write(&nested_file, b"OTTO\0\0").expect("write nested Bravura.otf");
        assert_eq!(find_bravura_in(&dir.0), Some(nested_file));
    }

    #[test]
    fn sfnt_header_validation_accepts_otto_and_ttf_and_rejects_others() {
        assert!(is_valid_sfnt_header(b"OTTO\0\x0c\0\0"));
        assert!(is_valid_sfnt_header(&[0, 1, 0, 0, 0, 0x0c, 0, 0]));
        assert!(!is_valid_sfnt_header(b""));
        assert!(!is_valid_sfnt_header(b"OTT"));
        assert!(!is_valid_sfnt_header(b"wOFF\0\0\0\0"));
    }

    #[test]
    fn load_bravura_from_dir_accepts_valid_headers_and_rejects_invalid_or_oversized() {
        assert_eq!(CRAFT_FONTS_DIR_ENV, "CRAFT_FONTS_DIR");

        let missing = std::env::temp_dir().join("guitarcraft-fonts-definitely-missing");
        assert_eq!(load_bravura_from_dir(&missing), None);

        let dir = TempDir::new("load");
        let nested = dir.0.join("bravura");
        fs::create_dir(&nested).expect("create nested dir");
        let font_path = nested.join("Bravura.otf");

        // Empty file rejected.
        fs::write(&font_path, b"").expect("write empty");
        assert_eq!(load_bravura_from_dir(&dir.0), None);

        // Invalid magic header rejected.
        fs::write(&font_path, b"NOTAFONT").expect("write bad header");
        assert_eq!(load_bravura_from_dir(&dir.0), None);

        // Valid CFF OpenType header accepted.
        let otto = b"OTTO\0\x0c\0\0".to_vec();
        fs::write(&font_path, &otto).expect("write OTTO");
        assert_eq!(load_bravura_from_dir(&dir.0), Some(otto));

        // Valid TrueType sfnt header accepted.
        let ttf = vec![0, 1, 0, 0, 0, 0x0c, 0, 0];
        fs::write(&font_path, &ttf).expect("write TTF");
        assert_eq!(load_bravura_from_dir(&dir.0), Some(ttf));

        // Exact MAX_FONT_BYTES accepted.
        {
            let mut f = File::create(&font_path).expect("create max-sized font");
            f.write_all(b"OTTO").expect("write header");
            f.set_len(MAX_FONT_BYTES as u64).expect("set exact max len");
        }
        let loaded_max = load_bravura_from_dir(&dir.0).expect("exact max font should load");
        assert_eq!(loaded_max.len(), MAX_FONT_BYTES);

        // Exceeding MAX_FONT_BYTES rejected.
        {
            let mut f = File::create(&font_path).expect("create oversized font");
            f.write_all(b"OTTO").expect("write header");
            f.set_len((MAX_FONT_BYTES + 1) as u64).expect("set oversized len");
        }
        assert_eq!(load_bravura_from_dir(&dir.0), None);
    }

    #[test]
    fn install_with_bytes_registers_bravura_family_and_proportional_fallback() {
        let ctx = egui::Context::default();
        assert!(!install_with_bytes(&ctx, None));

        let sample = b"OTTO\0\x0c\0\0".to_vec();
        let defs = definitions_with_bravura(sample.clone());
        assert!(defs.font_data.contains_key(BRAVURA_FAMILY));
        assert_eq!(defs.families.get(&egui::FontFamily::Name(BRAVURA_FAMILY.into())), Some(&vec![BRAVURA_FAMILY.to_owned()]));
        assert_eq!(defs.families.get(&egui::FontFamily::Proportional).and_then(|list| list.last()), Some(&BRAVURA_FAMILY.to_owned()));

        assert!(install_with_bytes(&ctx, Some(sample)));
    }
}
