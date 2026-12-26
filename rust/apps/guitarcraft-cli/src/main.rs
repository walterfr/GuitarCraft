//! `guitarcraft-cli`: headless score commands and the automation (MCP) server.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod path_policy;
mod play;
mod steps;
mod tools;

use std::io::{BufRead, Write};
use std::path::Path;
use std::process::ExitCode;
use std::{env, fs, io};

use craft_mcp_server::{Info, Server};
use guitarcraft_engine::{Document, ExportOptions, export, export_left_out};
use path_policy::PathPolicy;
use steps::{command_list, run_steps, steps_from_words};
use tools::{AutomationTools, score_info};

const USAGE: &str = "Usage: guitarcraft-cli mcp --automation-read-root <dir> --automation-write-root <dir>
       guitarcraft-cli dump-score <file>
       guitarcraft-cli info <file>
       guitarcraft-cli convert <input> <output> [--track <n>] [--tabs-only] [--tempo <factor>]
       guitarcraft-cli commands
       guitarcraft-cli edit <input> <output> <command> [name=value]... [-- <command> [name=value]...]...
       guitarcraft-cli play <file> [<soundfont.sf2>]
       guitarcraft-cli --version

mcp: starts an MCP server on stdio. Both roots are required; no file outside them is ever read or written.
dump-score: prints the parsed score as canonical JSON.
info: prints title, artist, tempo and the tracks as JSON.
convert: writes the score in the format of the output extension (.gp .musicxml .mid .wav .txt .svg .pdf .png).
         --track (1-based, .txt .svg .pdf .png) picks the track, default 1; --tabs-only leaves out standard notation (.svg .pdf .png);
         --tempo is the .wav speed factor, 1 = written tempo. An unknown track or a tempo outside 0.25 to 3 is an error.
commands: prints every editing command with its parameters as JSON.
edit: runs editing commands in order, at the cursor (start of the first bar; navigate.go_to moves it), then writes like convert.
play: plays the score on the default audio output (a SoundFont if given, else the plucked-string synth), then prints
the audio thread's load and the output latency.";

const READ_ROOT: &str = "--automation-read-root";
const WRITE_ROOT: &str = "--automation-write-root";

fn main() -> ExitCode {
    let args: Vec<String> = env::args_os().skip(1).map(|a| a.to_string_lossy().into_owned()).collect();
    let code = run(&args, io::stdin().lock(), io::stdout().lock(), io::stderr().lock());
    ExitCode::from(code)
}

/// Runs one command; returns the exit code. stdout carries only the result or protocol messages.
fn run(args: &[String], stdin: impl BufRead, mut stdout: impl Write, mut stderr: impl Write) -> u8 {
    let args: Vec<&str> = args.iter().map(String::as_str).collect();
    let mut warnings = Vec::new();
    let w = &mut warnings;
    let outcome = match args.as_slice() {
        ["dump-score", file] => open(file, w).and_then(|doc| guitarcraft_model::dump_score(doc.score()).map_err(|e| e.to_string())),
        ["info", file] => open(file, w).and_then(|doc| score_info(&doc).map(|json| json + "\n")),
        ["convert", input, output, flags @ ..] if flags.first().is_none_or(|f| f.starts_with("--")) => {
            convert_options(flags).and_then(|o| open(input, w).and_then(|doc| convert(&doc, output, &o, w)))
        }
        ["commands"] => serde_json::to_string_pretty(&command_list()).map(|json| json + "\n").map_err(|e| e.to_string()),
        ["edit", input, output, words @ ..] if !words.is_empty() => edit(input, output, words, w),
        ["play", file] => open(file, w).and_then(|doc| play::play(&doc, None)),
        ["play", file, soundfont] => open(file, w).and_then(|doc| play::play(&doc, Some(soundfont))),
        ["--version" | "-V"] => Ok(format!("guitarcraft-cli {}\n", env!("CARGO_PKG_VERSION"))),
        ["mcp", options @ ..] => return mcp(options, stdin, stdout, &mut stderr),
        _ => return usage(&mut stderr, ""),
    };
    for warning in warnings {
        let _ = writeln!(stderr, "Warning: {warning}");
    }
    match outcome {
        Ok(text) => match stdout.write_all(text.as_bytes()).and_then(|()| stdout.flush()) {
            Ok(()) => 0,
            Err(e) => fail(&mut stderr, &e.to_string()),
        },
        Err(message) => fail(&mut stderr, &message),
    }
}

fn fail(stderr: &mut impl Write, message: &str) -> u8 {
    let _ = writeln!(stderr, "{message}");
    1
}

fn usage(stderr: &mut impl Write, problem: &str) -> u8 {
    let _ = writeln!(stderr, "{problem}{USAGE}");
    2
}

fn open(file: &str, warnings: &mut Vec<String>) -> Result<Document, String> {
    let bytes = fs::read(file).map_err(|e| format!("Cannot read {file}: {e}"))?;
    let doc = Document::from_bytes(&bytes).map_err(|e| format!("Cannot read {file}: {e}"))?;
    warnings.extend(tools::read_warning(&doc));
    Ok(doc)
}

fn convert(doc: &Document, output: &str, options: &ExportOptions, warnings: &mut Vec<String>) -> Result<String, String> {
    let extension = Path::new(output).extension().map(|e| e.to_string_lossy().to_lowercase()).unwrap_or_default();
    let bytes = export(doc.score(), &extension, options)?;
    fs::write(output, bytes).map_err(|e| format!("Cannot write {output}: {e}"))?;
    warnings.extend(tools::write_warning(export_left_out(doc.score(), &extension)));
    Ok(format!("Wrote {output}\n"))
}

fn convert_options(flags: &[&str]) -> Result<ExportOptions, String> {
    let mut options = ExportOptions::default();
    let mut rest = flags.iter();
    while let Some(&flag) = rest.next() {
        match flag {
            "--tabs-only" => options.standard_notation = false,
            "--track" | "--tempo" => {
                let value = rest.next().ok_or_else(|| format!("{flag} needs a value"))?;
                if flag == "--track" {
                    let track: usize =
                        value.parse().ok().filter(|t| *t >= 1).ok_or_else(|| format!("--track must be an integer of 1 or more, got {value}"))?;
                    options.track = track - 1;
                } else {
                    options.tempo_scale = value.parse().map_err(|_| format!("--tempo must be a number, got {value}"))?;
                }
            }
            _ => return Err(format!("Unknown convert option: {flag}")),
        }
    }
    Ok(options)
}

fn edit(input: &str, output: &str, words: &[&str], warnings: &mut Vec<String>) -> Result<String, String> {
    let steps = steps_from_words(words)?;
    let mut doc = open(input, warnings)?;
    run_steps(&mut doc, &steps)?;
    convert(&doc, output, &ExportOptions::default(), warnings)
}

fn mcp(options: &[&str], stdin: impl BufRead, stdout: impl Write, stderr: &mut impl Write) -> u8 {
    let (mut read, mut write) = (None, None);
    let mut rest = options.iter();
    while let Some(&key) = rest.next() {
        let slot = match key {
            READ_ROOT => &mut read,
            WRITE_ROOT => &mut write,
            _ => return usage(stderr, &format!("Unknown or incomplete option: {key}\n")),
        };
        match rest.next() {
            Some(&value) => *slot = Some(value),
            None => return usage(stderr, &format!("Unknown or incomplete option: {key}\n")),
        }
    }
    let policy = existing_dir(READ_ROOT, read)
        .and_then(|r| existing_dir(WRITE_ROOT, write).map(|w| (r, w)))
        .and_then(|(r, w)| PathPolicy::new(Path::new(r), Path::new(w)).map_err(|e| format!("{e}\n")));
    let policy = match policy {
        Ok(policy) => policy,
        Err(problem) => return usage(stderr, &problem),
    };
    let info = Info { name: "guitarcraft-cli", title: "GuitarCraft", version: env!("CARGO_PKG_VERSION"), max_line: 1 << 20 };
    let mut server = Server::new(info, AutomationTools::new(policy))
        .with_options(craft_mcp_server::Options { tool_errors_as_results: true, ..Default::default() });
    match server.serve(stdin, stdout) {
        Ok(()) => 0,
        Err(e) => fail(stderr, &e.to_string()),
    }
}

fn existing_dir<'a>(name: &str, value: Option<&'a str>) -> Result<&'a str, String> {
    value.filter(|d| Path::new(d).is_dir()).ok_or_else(|| format!("{name} is required and must be an existing directory\n"))
}

#[cfg(test)]
mod tests {
    use super::run;

    /// A bar with the given `<note>`s of five voices on one beat.
    fn musicxml(voices: usize) -> String {
        let note =
            |v| format!("<note><pitch><step>C</step><octave>4</octave></pitch><duration>4</duration><voice>{v}</voice><type>whole</type></note>");
        let notes: Vec<String> = (1..=voices).map(note).collect();
        let body = notes.join("<backup><duration>4</duration></backup>");
        format!(
            "<score-partwise><part-list><score-part id=\"P1\"><part-name>A</part-name></score-part></part-list><part id=\"P1\"><measure number=\"1\">{body}</measure></part></score-partwise>"
        )
    }

    #[test]
    fn notes_left_out_of_a_file_are_told_on_stderr_and_in_info() {
        let dir = std::env::temp_dir().join(format!("guitarcraft-left-out-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        for (voices, left_out) in [(4, false), (5, true)] {
            let file = dir.join(format!("{voices}.musicxml"));
            std::fs::write(&file, musicxml(voices)).unwrap();
            let args = ["info".to_owned(), file.to_string_lossy().into_owned()];
            let (mut stdout, mut stderr) = (Vec::new(), Vec::new());
            assert_eq!(run(&args, std::io::empty(), &mut stdout, &mut stderr), 0);
            let (stdout, stderr) = (String::from_utf8_lossy(&stdout), String::from_utf8_lossy(&stderr));
            assert_eq!(stdout.contains("\"notesLeftOut\":1"), left_out, "{stdout}");
            assert_eq!(stderr.contains("Warning: 1 note(s)"), left_out, "{stderr}");
        }
        std::fs::remove_dir_all(&dir).ok();
    }

    #[test]
    fn version_flag_prints_package_version() {
        let expected = format!("guitarcraft-cli {}\n", env!("CARGO_PKG_VERSION"));
        for flag in ["--version", "-V"] {
            let args = vec![flag.to_owned()];
            let mut stdout = Vec::new();
            let mut stderr = Vec::new();
            let code = run(&args, std::io::empty(), &mut stdout, &mut stderr);
            assert_eq!(code, 0, "{flag} exit code");
            assert!(stderr.is_empty(), "{flag} stderr: {}", String::from_utf8_lossy(&stderr));
            assert_eq!(String::from_utf8_lossy(&stdout), expected, "{flag} stdout");
        }
    }
}
