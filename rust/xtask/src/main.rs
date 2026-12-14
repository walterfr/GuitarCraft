//! `cargo xtask <ci|layers>`: repository gates.

use std::path::Path;
use std::process::{Command, ExitCode};

/// Crate name (without `guitarcraft-`) → layer. A crate may depend only on its own layer or lower ones.
const LAYERS: &[(&str, u8)] = &[
    ("model", 1),
    ("tuner", 1),
    ("gp-format", 2),
    ("formats", 2),
    ("testkit", 2),
    ("playback", 2),
    ("audio-out", 3),
    ("notation", 3),
    ("render", 3),
    ("export", 4),
    ("edit", 4),
    ("engine", 5),
];
const UI_LAYER: u8 = 6;
const UI_CRATES: &[&str] = &["craft-ui", "egui", "eframe", "winit", "egui_kittest", "rfd"];
const EXEMPT: &[&str] = &["guitarcraft", "guitarcraft-cli", "xtask"];

fn cargo(args: &[&str]) -> Result<Command, String> {
    let root = Path::new(env!("CARGO_MANIFEST_DIR")).parent().ok_or("xtask has no parent directory")?;
    let mut command = Command::new(std::env::var("CARGO").unwrap_or_else(|_| "cargo".into()));
    command.args(args).current_dir(root);
    Ok(command)
}

fn run(args: &[&str]) -> Result<(), String> {
    println!("> cargo {}", args.join(" "));
    let status = cargo(args)?.status().map_err(|e| e.to_string())?;
    if status.success() { Ok(()) } else { Err(format!("cargo {} failed", args.join(" "))) }
}

fn layers() -> Result<(), String> {
    let out = cargo(&["metadata", "--format-version", "1", "--no-deps"])?.output().map_err(|e| e.to_string())?;
    if !out.status.success() {
        return Err(String::from_utf8_lossy(&out.stderr).into_owned());
    }
    let metadata: serde_json::Value = serde_json::from_slice(&out.stdout).map_err(|e| e.to_string())?;
    let problems = layer_problems(&metadata);
    if problems.is_empty() { Ok(()) } else { Err(problems.join("\n")) }
}

fn layer_problems(metadata: &serde_json::Value) -> Vec<String> {
    let layer_of = |name: &str| LAYERS.iter().find(|(n, _)| name.strip_prefix("guitarcraft-") == Some(n)).map(|(_, layer)| *layer);
    let mut problems = Vec::new();
    for package in metadata["packages"].as_array().into_iter().flatten() {
        let name = package["name"].as_str().unwrap_or_default();
        if EXEMPT.contains(&name) {
            continue;
        }
        let Some(layer) = layer_of(name) else {
            problems.push(format!("{name}: not registered in xtask LAYERS"));
            continue;
        };
        for dependency in package["dependencies"].as_array().into_iter().flatten().filter(|d| d["kind"] != "dev") {
            let dep = dependency["name"].as_str().unwrap_or_default();
            if UI_CRATES.contains(&dep) && layer < UI_LAYER {
                problems.push(format!("{name} (L{layer}) depends on UI crate {dep}"));
            }
            if layer_of(dep).is_some_and(|l| l > layer) {
                problems.push(format!("{name} (L{layer}) depends upward on {dep}"));
            }
        }
    }
    problems
}

fn ci() -> Result<(), String> {
    run(&["fmt", "--all", "--check"])?;
    run(&["clippy", "--workspace", "--all-targets", "--locked", "--", "-D", "warnings"])?;
    run(&["test", "--workspace", "--locked"])?;
    layers()
}

fn main() -> ExitCode {
    let result = match std::env::args().nth(1).as_deref() {
        Some("ci") => ci(),
        Some("layers") => layers(),
        _ => Err("usage: cargo xtask <ci|layers>".into()),
    };
    match result {
        Ok(()) => {
            println!("ok");
            ExitCode::SUCCESS
        }
        Err(e) => {
            eprintln!("{e}");
            ExitCode::FAILURE
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn layer_check_reports_unregistered_crates_and_ui_below_the_ui_layer() {
        let metadata = serde_json::json!({"packages": [
            {"name": "guitarcraft-model", "dependencies": [{"name": "egui", "kind": null}, {"name": "rfd", "kind": "dev"}]},
            {"name": "guitarcraft-unknown", "dependencies": []},
            {"name": "xtask", "dependencies": [{"name": "egui", "kind": null}]},
        ]});
        let problems = layer_problems(&metadata);
        assert_eq!(problems.len(), 2, "{problems:?}");
        assert!(problems[0].contains("egui") && problems[1].contains("guitarcraft-unknown"));
    }
}
