//! The automation tools of `guitarcraft-cli mcp`; every path goes through the [`PathPolicy`].

use std::fs;

use craft_mcp_server::{Effect, Tools, check_arguments, object, string, text_result, tool};
use guitarcraft_engine::{Document, ExportOptions, export};
use guitarcraft_model::Score;
use serde::Serialize;
use serde_json::{Value, json};

use crate::path_policy::{PathPolicy, display};
use crate::steps::{command_list, run_steps};

/// Largest transposition the `transpose` tool accepts, in semitones (ten octaves either way).
const MAX_SEMITONES: i64 = 120;

pub struct AutomationTools {
    policy: PathPolicy,
}

impl AutomationTools {
    pub fn new(policy: PathPolicy) -> Self {
        Self { policy }
    }

    fn run(&self, name: &str, args: &Value) -> Result<String, String> {
        match name {
            "score_info" => score_info(self.load(string_arg(args, "path")?)?.score()),
            "convert" => {
                let doc = self.load(string_arg(args, "input")?)?;
                self.write(doc.score(), string_arg(args, "output")?, &export_options(args)?)
            }
            "transpose" => {
                let semitones = args["semitones"].as_i64().ok_or("Missing integer 'semitones'")?;
                let semitones = i32::try_from(semitones).ok().filter(|s| i64::from(*s).abs() <= MAX_SEMITONES);
                let semitones = semitones.ok_or_else(|| format!("'semitones' must be between -{MAX_SEMITONES} and {MAX_SEMITONES}"))?;
                let output = string_arg(args, "output")?;
                if !matches!(extension(output).as_str(), "gp" | "musicxml") {
                    return Err("transpose output must be .gp or .musicxml".into());
                }
                let mut doc = self.load(string_arg(args, "input")?)?;
                doc.editor_mut().transpose_score(semitones);
                self.write(doc.score(), output, &ExportOptions::default())
            }
            "list_commands" => serde_json::to_string(&command_list()).map_err(|e| e.to_string()),
            "edit" => {
                let output = string_arg(args, "output")?;
                let mut doc = self.load(string_arg(args, "input")?)?;
                let count = run_steps(&mut doc, &args["steps"])?;
                self.write(doc.score(), output, &ExportOptions::default()).map(|wrote| format!("Ran {count} command(s). {wrote}"))
            }
            _ => Err(format!("Unknown tool: {name}")),
        }
    }

    fn load(&self, raw: &str) -> Result<Document, String> {
        let path = self.policy.readable(raw)?;
        if !path.is_file() {
            return Err(format!("Not a file: {raw}"));
        }
        let bytes = fs::read(&path).map_err(|e| format!("Cannot read {raw}: {e}"))?;
        Document::from_bytes(&bytes)
    }

    fn write(&self, score: &Score, raw: &str, options: &ExportOptions) -> Result<String, String> {
        let bytes = export(score, &extension(raw), options)?;
        let path = self.policy.writable(raw)?;
        fs::write(&path, bytes).map_err(|e| format!("Cannot write {raw}: {e}"))?;
        Ok(format!("Wrote {}", display(&path)))
    }
}

impl Tools for AutomationTools {
    fn instructions(&self) -> String {
        "Inspect, convert and edit guitar tablature scores. Reads stay inside the read root, writes inside the write root; relative paths resolve against \
         the matching root and '..' is refused."
            .into()
    }

    fn list(&mut self) -> Vec<Value> {
        let (path, input, output) =
            (string("File inside the read root."), string("Score file inside the read root."), string("File inside the write root."));
        vec![
            tool(
                "score_info",
                "Score info",
                "Read a score file (.gp3 .gp4 .gp5 .gpx .gp .musicxml .xml .mxl .json) and return title, artist, tempo and tracks.",
                object(json!({"path": path}), &["path"]),
                Effect::ReadOnly,
            ),
            tool(
                "convert",
                "Convert score",
                "Convert a score. Output format from extension: .gp .musicxml .mid .wav .txt .svg .pdf .png. Optional: track (1-based, for .txt .svg .pdf .png), \
                 tabs_only (no standard notation in .svg .pdf .png), tempo (speed factor for .wav, 1 = written tempo).",
                object(
                    json!({"input": input, "output": output, "track": {"type": "integer", "minimum": 1}, "tabs_only": {"type": "boolean"},
                        "tempo": {"type": "number", "exclusiveMinimum": 0}}),
                    &["input", "output"],
                ),
                Effect::Files,
            ),
            tool(
                "transpose",
                "Transpose score",
                "Transpose all pitched tracks by semitones; output must be .gp or .musicxml.",
                object(
                    json!({"input": input, "output": output, "semitones": {"type": "integer", "description": "Semitones, positive up."}}),
                    &["input", "output", "semitones"],
                ),
                Effect::Files,
            ),
            tool(
                "list_commands",
                "List editing commands",
                "Every editing command the edit tool runs: id, label, menu, shortcut and typed parameters (positions are 1-based).",
                object(json!({}), &[]),
                Effect::ReadOnly,
            ),
            tool(
                "edit",
                "Edit score",
                "Run editing commands in order on a score and write the result (format from the output extension, as convert). Commands act at \
                 the cursor, which starts on the first beat of the first bar; navigate.go_to moves it. Stops at the first failing step and \
                 writes nothing then.",
                object(
                    json!({"input": input, "output": output, "steps": {"type": "array", "description": "Steps in order: {\"command\": id, \"args\": {...}}; ids from list_commands.", "items": {"type": "object", "properties": {"command": {"type": "string"}, "args": {"type": "object"}}, "required": ["command"]}}}),
                    &["input", "output", "steps"],
                ),
                Effect::Files,
            ),
        ]
    }

    fn call(&mut self, name: &str, args: &Value) -> Value {
        // The server checks arguments before calling; checking again keeps this safe for any caller.
        let checked = check_arguments(&self.list(), name, args).and_then(|()| self.run(name, args));
        match checked {
            Ok(text) => text_result(text, false),
            Err(message) => text_result(message, true),
        }
    }
}

/// The optional `track` (1-based), `tabs_only` and `tempo` (speed factor, `.wav`) arguments of `convert`.
fn export_options(args: &Value) -> Result<ExportOptions, String> {
    let mut options = ExportOptions::default();
    if let Some(track) = args.get("track").filter(|v| !v.is_null()) {
        let track = track.as_u64().filter(|t| *t >= 1).ok_or("'track' must be an integer of 1 or more")?;
        options.track = usize::try_from(track - 1).map_err(|_| "'track' is too large".to_owned())?;
    }
    if let Some(tabs_only) = args.get("tabs_only").filter(|v| !v.is_null()) {
        options.standard_notation = !tabs_only.as_bool().ok_or("'tabs_only' must be true or false")?;
    }
    if let Some(tempo) = args.get("tempo").filter(|v| !v.is_null()) {
        let tempo = tempo.as_f64().filter(|t| t.is_finite() && *t > 0.0).ok_or("'tempo' must be a positive number")?;
        options.tempo_scale = tempo as f32;
    }
    Ok(options)
}

fn string_arg<'a>(args: &'a Value, key: &str) -> Result<&'a str, String> {
    args[key].as_str().ok_or_else(|| format!("Missing string '{key}'"))
}

/// Lower-case text after the last dot, empty when there is none.
fn extension(path: &str) -> String {
    path.rsplit_once('.').map_or("", |(_, ext)| ext).to_lowercase()
}

#[derive(Serialize)]
struct TrackInfo<'a> {
    name: &'a str,
    #[serde(rename = "isPercussion")]
    is_percussion: bool,
    strings: usize,
    /// MIDI pitches, high to low.
    tuning: &'a [i32],
    bars: usize,
    notes: usize,
}

#[derive(Serialize)]
struct ScoreInfo<'a> {
    title: &'a str,
    artist: &'a str,
    tempo: i32,
    tracks: Vec<TrackInfo<'a>>,
}

/// The `score_info` JSON (field order as the Kotlin CLI printed it).
pub fn score_info(score: &Score) -> Result<String, String> {
    let tracks = score
        .tracks
        .iter()
        .map(|t| TrackInfo {
            name: &t.name,
            is_percussion: t.is_percussion,
            strings: t.strings.len(),
            tuning: &t.strings,
            bars: t.bars.len(),
            notes: t.bars.iter().flat_map(|b| &b.voices).flat_map(|v| &v.beats).map(|b| b.notes.len()).sum(),
        })
        .collect();
    serde_json::to_string(&ScoreInfo { title: &score.title, artist: &score.artist, tempo: score.tempo, tracks }).map_err(|e| e.to_string())
}
