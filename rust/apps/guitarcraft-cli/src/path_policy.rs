//! Confines every file access to one read root and one write root (canonical real paths).
//!
//! On Windows `fs::canonicalize` returns verbatim paths (`\\?\C:\...`). Every path compared with a root goes through `canonicalize`
//! (the roots, the read target, the deepest existing ancestor of a write target), so both sides always carry the same prefix form;
//! [`display`] strips it for messages.

use std::fs;
use std::path::{Component, Path, PathBuf};

pub struct PathPolicy {
    read: PathBuf,
    write: PathBuf,
}

impl PathPolicy {
    pub fn new(read_root: &Path, write_root: &Path) -> Result<Self, String> {
        let real = |p: &Path| fs::canonicalize(p).map_err(|e| format!("Cannot resolve {}: {e}", p.display()));
        Ok(Self { read: real(read_root)?, write: real(write_root)? })
    }

    /// Existing path inside the read root.
    pub fn readable(&self, raw: &str) -> Result<PathBuf, String> {
        let real = fs::canonicalize(resolve(raw, &self.read)?).map_err(|e| format!("Cannot read {raw}: {e}"))?;
        if real.starts_with(&self.read) { Ok(real) } else { Err(format!("Path outside read root: {raw}")) }
    }

    /// File (existing or new) inside the write root; missing parent directories are created inside it.
    pub fn writable(&self, raw: &str) -> Result<PathBuf, String> {
        let outside = || format!("Path outside write root: {raw}");
        let target = resolve(raw, &self.write)?;
        // Follow links for the deepest existing ancestor (a dangling link counts as existing and fails to resolve), then re-append the tail.
        let mut existing = target.as_path();
        while fs::symlink_metadata(existing).is_err() {
            existing = existing.parent().ok_or_else(|| format!("Invalid path: {raw}"))?;
        }
        let tail = target.strip_prefix(existing).map_err(|_| format!("Invalid path: {raw}"))?;
        let mut real = fs::canonicalize(existing).map_err(|e| format!("Cannot write {raw}: {e}"))?;
        if !tail.as_os_str().is_empty() {
            real.push(tail); // joining an empty tail would add a trailing separator
        }
        let parent = real.parent().ok_or_else(outside)?;
        if !real.starts_with(&self.write) || real == self.write {
            return Err(outside());
        }
        fs::create_dir_all(parent).map_err(|e| format!("Cannot create {}: {e}", display(parent)))?;
        let real_parent = fs::canonicalize(parent).map_err(|e| format!("Cannot write {raw}: {e}"))?;
        if real_parent.starts_with(&self.write) { Ok(real) } else { Err(outside()) }
    }
}

fn resolve(raw: &str, root: &Path) -> Result<PathBuf, String> {
    if raw.trim().is_empty() || raw.contains('\0') {
        return Err("Invalid path".into());
    }
    let path = Path::new(raw);
    // Any ".." is refused outright: lexical normalisation can disagree with symlink resolution.
    if path.components().any(|c| c == Component::ParentDir) {
        return Err(format!("'..' not allowed in path: {raw}"));
    }
    // A drive-relative (`C:x`) or root-relative (`\x`) Windows path is neither absolute nor safe to join onto the root.
    let rooted_only = !path.is_absolute() && path.components().next().is_some_and(|c| matches!(c, Component::Prefix(_) | Component::RootDir));
    if rooted_only {
        return Err(format!("Invalid path: {raw}"));
    }
    Ok(if path.is_absolute() { path.to_path_buf() } else { root.join(path) })
}

/// The path without the Windows verbatim prefix, for messages.
pub fn display(path: &Path) -> String {
    let text = path.display().to_string();
    match text.strip_prefix(r"\\?\UNC\") {
        Some(rest) => format!(r"\\{rest}"),
        None => text.strip_prefix(r"\\?\").map_or(text.clone(), str::to_string),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    struct Dirs {
        tmp: PathBuf,
        read: PathBuf,
        write: PathBuf,
    }

    impl Dirs {
        fn new(tag: &str) -> Self {
            let tmp = std::env::temp_dir().join(format!("gc-policy-{tag}-{}", std::process::id()));
            let _ = fs::remove_dir_all(&tmp);
            let (read, write) = (tmp.join("in"), tmp.join("out"));
            fs::create_dir_all(&read).unwrap();
            fs::create_dir_all(&write).unwrap();
            fs::write(tmp.join("secret.gp"), b"x").unwrap();
            Self { tmp, read, write }
        }
        fn policy(&self) -> PathPolicy {
            PathPolicy::new(&self.read, &self.write).unwrap()
        }
    }

    impl Drop for Dirs {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.tmp);
        }
    }

    #[test]
    fn reads_outside_the_read_root_are_refused() {
        let d = Dirs::new("read");
        fs::write(d.read.join("ok.gp"), b"x").unwrap();
        fs::write(d.write.join("w.gp"), b"x").unwrap();
        let p = d.policy();
        assert!(p.readable("ok.gp").is_ok());
        assert!(p.readable(d.read.join("ok.gp").to_str().unwrap()).is_ok());
        assert!(p.readable("../secret.gp").unwrap_err().contains("'..'"));
        assert!(p.readable("sub/../../secret.gp").is_err());
        assert!(p.readable(d.tmp.join("secret.gp").to_str().unwrap()).unwrap_err().contains("outside read root"));
        // the write root is not readable either
        assert!(p.readable(d.write.join("w.gp").to_str().unwrap()).is_err());
        assert!(p.readable("").is_err() && p.readable("  ").is_err() && p.readable("a\0b").is_err());
    }

    #[test]
    fn writes_outside_the_write_root_are_refused() {
        let d = Dirs::new("write");
        let p = d.policy();
        let made = p.writable("new/dir/a.gp").unwrap();
        assert!(d.write.join("new/dir").is_dir());
        assert!(made.ends_with("a.gp"));
        assert!(p.writable("../evil.gp").is_err());
        assert!(p.writable("a/../../evil.gp").is_err());
        assert!(p.writable(d.tmp.join("evil.gp").to_str().unwrap()).unwrap_err().contains("outside write root"));
        assert!(p.writable(d.read.join("evil.gp").to_str().unwrap()).is_err());
        assert!(p.writable(d.write.to_str().unwrap()).is_err());
        // an outside path must be refused before any missing directory is created
        assert!(p.writable(d.tmp.join("newdir/x.gp").to_str().unwrap()).is_err());
        assert!(!d.tmp.join("evil.gp").exists() && !d.tmp.join("a").exists() && !d.tmp.join("newdir").exists());
    }

    #[test]
    fn a_sibling_directory_sharing_the_root_name_prefix_is_outside() {
        let d = Dirs::new("sibling");
        let sibling = d.tmp.join("out-evil");
        fs::create_dir_all(&sibling).unwrap();
        let p = d.policy();
        assert!(p.writable(sibling.join("x.gp").to_str().unwrap()).is_err());
    }

    #[cfg(windows)]
    #[test]
    fn windows_drive_and_root_relative_paths_are_refused() {
        let d = Dirs::new("drive");
        let p = d.policy();
        assert!(p.writable(r"C:evil.gp").is_err());
        assert!(p.writable(r"\evil.gp").is_err());
        assert!(p.readable(r"C:secret.gp").is_err());
    }

    #[test]
    fn display_strips_the_verbatim_prefix() {
        assert_eq!(display(Path::new(r"\\?\C:\a\b.gp")), r"C:\a\b.gp");
        assert_eq!(display(Path::new(r"\\?\UNC\srv\share\b.gp")), r"\\srv\share\b.gp");
        assert_eq!(display(Path::new("a/b.gp")), "a/b.gp");
    }

    #[test]
    fn symlinks_pointing_out_are_refused() {
        let d = Dirs::new("link");
        let outside = d.tmp.join("outside");
        fs::create_dir_all(&outside).unwrap();
        let link_file = link(&d.tmp.join("secret.gp"), &d.read.join("link.gp"));
        let link_dir = link(&outside, &d.write.join("linkdir"));
        if !(link_file && link_dir) {
            eprintln!("symlink creation not permitted here; skipping symlink case");
            return;
        }
        let p = d.policy();
        assert!(p.readable("link.gp").is_err());
        assert!(p.writable("linkdir/x.gp").is_err());
        assert!(p.writable("linkdir/deep/x.gp").is_err());
        assert_eq!(fs::read_dir(&outside).unwrap().count(), 0);
    }

    fn link(original: &Path, link: &Path) -> bool {
        #[cfg(windows)]
        let made =
            if original.is_dir() { std::os::windows::fs::symlink_dir(original, link) } else { std::os::windows::fs::symlink_file(original, link) };
        #[cfg(unix)]
        let made = std::os::unix::fs::symlink(original, link);
        made.is_ok()
    }
}
