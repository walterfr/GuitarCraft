//! Runs the real `guitarcraft-cli` binary: the plain commands and the MCP server over real stdin/stdout pipes.

use std::fs;
use std::io::{BufRead, BufReader, Write};
use std::path::{Path, PathBuf};
use std::process::{Child, ChildStdin, ChildStdout, Command, Output, Stdio};

use guitarcraft_model::Score;
use serde_json::{Value, json};

const BIN: &str = env!("CARGO_BIN_EXE_guitarcraft-cli");

/// Unique temp tree with `in/` and `out/`, plus `secret.gp` and `in/song.gp` made from a generated fixture; removed on drop.
struct Sandbox {
    tmp: PathBuf,
    read: PathBuf,
    write: PathBuf,
    score: Score,
}

impl Sandbox {
    fn new(tag: &str) -> Self {
        let tmp = std::env::temp_dir().join(format!("gc-cli-it-{tag}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&tmp);
        let (read, write) = (tmp.join("in"), tmp.join("out"));
        fs::create_dir_all(&read).unwrap();
        fs::create_dir_all(&write).unwrap();
        let fixture = guitarcraft_testkit::fixtures().into_iter().find(|f| f.name == "gp5_v510_solo.gp5").unwrap();
        let gp = guitarcraft_gp_format::write_gp(&fixture.score).unwrap();
        fs::write(tmp.join("secret.gp"), &gp).unwrap();
        fs::write(read.join("song.gp"), &gp).unwrap();
        fs::write(tmp.join("song.gp5"), &fixture.bytes).unwrap();
        Self { tmp, read, write, score: fixture.score }
    }

    fn server(&self) -> Server {
        let mut child = Command::new(BIN)
            .args(["mcp", "--automation-read-root", self.read.to_str().unwrap(), "--automation-write-root", self.write.to_str().unwrap()])
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .spawn()
            .unwrap();
        let stdin = child.stdin.take();
        let stdout = BufReader::new(child.stdout.take().unwrap());
        Server { child, stdin, stdout, next_id: 1 }
    }
}

impl Drop for Sandbox {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.tmp);
    }
}

struct Server {
    child: Child,
    stdin: Option<ChildStdin>,
    stdout: BufReader<ChildStdout>,
    next_id: u64,
}

impl Server {
    fn send(&mut self, message: &Value) {
        let stdin = self.stdin.as_mut().unwrap();
        writeln!(stdin, "{message}").unwrap();
        stdin.flush().unwrap();
    }

    fn read(&mut self) -> Value {
        let mut line = String::new();
        assert!(self.stdout.read_line(&mut line).unwrap() > 0, "EOF on stdout");
        serde_json::from_str(&line).unwrap()
    }

    fn request(&mut self, method: &str, params: Value) -> Value {
        let id = self.next_id;
        self.next_id += 1;
        self.send(&json!({"jsonrpc": "2.0", "id": id, "method": method, "params": params}));
        let reply = self.read();
        assert_eq!(reply["id"], id);
        reply
    }

    fn call(&mut self, tool: &str, arguments: Value) -> Value {
        self.request("tools/call", json!({"name": tool, "arguments": arguments}))["result"].clone()
    }

    /// Closes stdin and returns the exit code and stderr.
    fn finish(mut self) -> (Option<i32>, String) {
        drop(self.stdin.take());
        let mut rest = String::new();
        assert_eq!(self.stdout.read_line(&mut rest).unwrap(), 0, "unexpected output after the last reply: {rest}");
        let out = self.child.wait_with_output().unwrap();
        (out.status.code(), String::from_utf8_lossy(&out.stderr).into_owned())
    }
}

fn cli(args: &[&str]) -> Output {
    Command::new(BIN).args(args).stdin(Stdio::null()).output().unwrap()
}

fn is_error(result: &Value) -> bool {
    result["isError"] == true
}

fn text(result: &Value) -> &str {
    result["content"][0]["text"].as_str().unwrap()
}

fn path(p: &Path) -> &str {
    p.to_str().unwrap()
}

fn first_pitch(score: &Score) -> i32 {
    let track = &score.tracks[0];
    let note = track.bars.iter().flat_map(|b| &b.voices).flat_map(|v| &v.beats).find_map(|b| b.notes.first()).unwrap();
    track.strings[usize::try_from(note.string - 1).unwrap()] + note.fret
}

fn load(file: &Path) -> Score {
    guitarcraft_formats::load(&fs::read(file).unwrap()).unwrap()
}

#[test]
fn mcp_session_initializes_lists_and_calls_every_tool() {
    let sb = Sandbox::new("session");
    let mut s = sb.server();
    let init = s.request("initialize", json!({"protocolVersion": "2025-06-18", "capabilities": {}, "clientInfo": {"name": "t", "version": "0"}}));
    assert_eq!(init["result"]["protocolVersion"], "2025-06-18");
    assert_eq!(init["result"]["serverInfo"]["name"], "guitarcraft-cli");
    s.send(&json!({"jsonrpc": "2.0", "method": "notifications/initialized"}));

    // the next reply is the one for tools/list: the notification got none
    let list = s.request("tools/list", json!({}));
    let names: Vec<&str> = list["result"]["tools"].as_array().unwrap().iter().map(|t| t["name"].as_str().unwrap()).collect();
    assert_eq!(names, ["score_info", "convert", "transpose", "list_commands", "edit"]);

    let info = s.call("score_info", json!({"path": "song.gp"}));
    assert!(!is_error(&info));
    let info: Value = serde_json::from_str(text(&info)).unwrap();
    assert_eq!(info["title"], sb.score.title.as_str());
    assert_eq!(info["tempo"], sb.score.tempo);
    assert_eq!(info["tracks"].as_array().unwrap().len(), sb.score.tracks.len());
    assert_eq!(info["tracks"][0]["tuning"], json!(sb.score.tracks[0].strings));

    for ext in ["musicxml", "txt", "svg", "pdf", "gp"] {
        let out = format!("converted.{ext}");
        let result = s.call("convert", json!({"input": "song.gp", "output": out}));
        assert!(!is_error(&result), "{ext}: {}", text(&result));
        assert!(fs::metadata(sb.write.join(&out)).unwrap().len() > 0, "{ext} output is empty");
    }
    assert!(text(&s.call("convert", json!({"input": "song.gp", "output": "x.musicxml"}))).starts_with("Wrote "));

    let up = s.call("transpose", json!({"input": "song.gp", "output": "up.gp", "semitones": 2}));
    assert!(!is_error(&up), "{}", text(&up));
    assert_eq!(first_pitch(&load(&sb.write.join("up.gp"))), first_pitch(&sb.score) + 2);

    let (code, stderr) = s.finish();
    assert_eq!(code, Some(0));
    assert!(stderr.is_empty(), "stderr: {stderr}");
}

#[test]
fn mcp_errors_are_tool_results() {
    let sb = Sandbox::new("errors");
    let mut s = sb.server();
    let cases = [
        ("convert", json!({"input": "song.gp", "output": "x.doc"}), "Unsupported output extension '.doc'"),
        ("convert", json!({"input": "song.gp", "output": "noext"}), "Unsupported output extension"),
        ("convert", json!({"input": "missing.gp", "output": "x.gp"}), "missing.gp"),
        ("convert", json!({"input": ".", "output": "x.gp"}), "Not a file"),
        ("transpose", json!({"input": "song.gp", "output": "x.txt", "semitones": 1}), "transpose output must be .gp or .musicxml"),
        ("transpose", json!({"input": "song.gp", "output": "x.gp", "semitones": 100_000}), "'semitones' must be between"),
        ("transpose", json!({"input": "song.gp", "output": "x.gp"}), "semitones"),
        ("convert", json!({"input": "song.gp"}), "output"),
        ("nope", json!({}), "unknown tool"),
    ];
    for (tool, args, expected) in cases {
        let result = s.call(tool, args.clone());
        assert!(is_error(&result), "{tool} {args}: expected an error result, got {result}");
        assert!(text(&result).contains(expected), "{tool} {args}: {}", text(&result));
    }
    let garbage = fs::write(sb.read.join("bad.gp5"), [0u8; 40]);
    assert!(garbage.is_ok());
    assert!(is_error(&s.call("score_info", json!({"path": "bad.gp5"}))));
    for name in ["x.doc", "x.txt", "x.gp"] {
        assert!(!sb.write.join(name).exists(), "{name} must not be created by a failed call");
    }

    // protocol errors stay protocol errors
    assert_eq!(s.request("nope", json!({}))["error"]["code"], -32601);
    s.send(&json!("not an object"));
    assert_eq!(s.read()["error"]["code"], -32600);
    writeln!(s.stdin.as_mut().unwrap(), "not json").unwrap();
    assert_eq!(s.read()["error"]["code"], -32700);
    let (code, stderr) = s.finish();
    assert_eq!((code, stderr.as_str()), (Some(0), ""));
}

#[test]
fn mcp_refuses_paths_outside_the_roots() {
    let sb = Sandbox::new("policy");
    let mut s = sb.server();
    let secret = path(&sb.tmp.join("secret.gp")).to_string();
    let outside_out = path(&sb.tmp.join("evil.gp")).to_string();
    let in_read_root = path(&sb.read.join("evil.gp")).to_string();
    let write_file = path(&sb.write.join("w.gp")).to_string();
    fs::write(&write_file, [1u8]).unwrap();

    let refused = [
        json!({"input": "../secret.gp", "output": "leaked.gp"}),
        json!({"input": "sub/../../secret.gp", "output": "leaked.gp"}),
        json!({"input": secret, "output": "leaked.gp"}),
        json!({"input": write_file, "output": "leaked.gp"}), // the write root is not readable
        json!({"input": "song.gp", "output": "../evil.gp"}),
        json!({"input": "song.gp", "output": "a/../../evil.gp"}),
        json!({"input": "song.gp", "output": outside_out}),
        json!({"input": "song.gp", "output": in_read_root}),
        json!({"input": "song.gp", "output": path(&sb.write)}), // the root itself
        json!({"input": "", "output": "leaked.gp"}),
    ];
    for args in refused {
        let result = s.call("convert", args.clone());
        assert!(is_error(&result), "{args} must be refused, got {result}");
    }
    let by_transpose = s.call("transpose", json!({"input": "../secret.gp", "output": "leaked.gp", "semitones": 1}));
    assert!(is_error(&by_transpose));
    assert!(is_error(&s.call("score_info", json!({"path": secret}))));
    assert!(is_error(&s.call("score_info", json!({"path": "../secret.gp"}))));

    for leaked in [sb.write.join("leaked.gp"), sb.tmp.join("evil.gp"), sb.tmp.join("a"), sb.read.join("evil.gp")] {
        assert!(!leaked.exists(), "{} was created", leaked.display());
    }
    // a legitimate nested write still works afterwards, creating its directories inside the write root
    let ok = s.call("convert", json!({"input": "song.gp", "output": "deep/er/out.gp"}));
    assert!(!is_error(&ok), "{}", text(&ok));
    assert!(sb.write.join("deep/er/out.gp").is_file());
    assert_eq!(s.finish().0, Some(0));
}

#[test]
fn mcp_refuses_a_symlink_that_leaves_the_roots() {
    let sb = Sandbox::new("symlink");
    let outside = sb.tmp.join("outside");
    fs::create_dir_all(&outside).unwrap();
    #[cfg(windows)]
    let made = std::os::windows::fs::symlink_dir(&outside, sb.write.join("linkdir"))
        .and(std::os::windows::fs::symlink_file(sb.tmp.join("secret.gp"), sb.read.join("link.gp")));
    #[cfg(unix)]
    let made = std::os::unix::fs::symlink(&outside, sb.write.join("linkdir"))
        .and(std::os::unix::fs::symlink(sb.tmp.join("secret.gp"), sb.read.join("link.gp")));
    if made.is_err() {
        eprintln!("symlink creation not permitted here; skipping symlink case");
        return;
    }
    let mut s = sb.server();
    assert!(is_error(&s.call("convert", json!({"input": "link.gp", "output": "x.gp"}))));
    assert!(is_error(&s.call("convert", json!({"input": "song.gp", "output": "linkdir/x.gp"}))));
    assert_eq!(fs::read_dir(&outside).unwrap().count(), 0);
    assert_eq!(s.finish().0, Some(0));
}

#[test]
fn mcp_needs_both_existing_roots() {
    let sb = Sandbox::new("roots");
    let (read, write) = (path(&sb.read), path(&sb.write));
    let missing_dir = sb.tmp.join("missing");
    let missing = path(&missing_dir);
    let bad: [&[&str]; 6] = [
        &["mcp"],
        &["mcp", "--automation-read-root", read],
        &["mcp", "--automation-write-root", write],
        &["mcp", "--automation-read-root", read, "--automation-write-root", missing],
        &["mcp", "--automation-read-root", read, "--automation-write-root"],
        &["mcp", "--automation-read-root", read, "--automation-write-root", write, "--other", "x"],
    ];
    for args in bad {
        let out = cli(args);
        assert_eq!(out.status.code(), Some(2), "{args:?}");
        assert!(out.stdout.is_empty());
        assert!(String::from_utf8_lossy(&out.stderr).contains("Usage"), "{args:?}");
    }
}

#[test]
fn usage_errors_exit_2_with_nothing_on_stdout() {
    for args in [&[][..], &["nope"], &["dump-score"], &["dump-score", "a", "b"], &["info"], &["convert", "a"], &["convert", "a", "b", "c"]] {
        let out = cli(args);
        assert_eq!(out.status.code(), Some(2), "{args:?}");
        assert!(out.stdout.is_empty(), "{args:?}");
        assert!(String::from_utf8_lossy(&out.stderr).contains("Usage: guitarcraft-cli"));
    }
}

#[test]
fn dump_score_prints_the_canonical_json_and_fails_without_output() {
    let sb = Sandbox::new("dump");
    let ok = cli(&["dump-score", path(&sb.tmp.join("song.gp5"))]);
    assert_eq!(ok.status.code(), Some(0));
    assert_eq!(String::from_utf8(ok.stdout).unwrap(), guitarcraft_model::dump_score(&load(&sb.tmp.join("song.gp5"))).unwrap());

    fs::write(sb.tmp.join("bad.gp5"), [0u8; 40]).unwrap();
    for file in [sb.tmp.join("bad.gp5"), sb.tmp.join("missing.gp5")] {
        let out = cli(&["dump-score", path(&file)]);
        assert_eq!(out.status.code(), Some(1));
        assert!(out.stdout.is_empty());
        assert!(String::from_utf8_lossy(&out.stderr).contains(path(&file)));
    }
}

#[test]
fn info_prints_the_score_summary() {
    let sb = Sandbox::new("info");
    let out = cli(&["info", path(&sb.tmp.join("song.gp5"))]);
    assert_eq!(out.status.code(), Some(0));
    let stdout = String::from_utf8(out.stdout).unwrap();
    let info: Value = serde_json::from_str(&stdout).unwrap();
    assert_eq!(info["title"], sb.score.title.as_str());
    assert_eq!(info["tracks"][0]["name"], sb.score.tracks[0].name.as_str());
    assert_eq!(info["tracks"][0]["strings"], sb.score.tracks[0].strings.len());
    assert_eq!(info["tracks"][0]["bars"], sb.score.tracks[0].bars.len());
    assert!(info["tracks"][0]["notes"].as_u64().unwrap() > 0);
    assert!(stdout.starts_with(r#"{"title":"#), "field order: {stdout}");
    assert_eq!(cli(&["info", path(&sb.tmp.join("missing.gp5"))]).status.code(), Some(1));
}

#[test]
fn convert_writes_the_format_of_the_output_extension() {
    let sb = Sandbox::new("convert");
    let input = path(&sb.tmp.join("song.gp5")).to_string();
    for ext in ["gp", "musicxml", "mid", "wav", "txt", "svg", "pdf"] {
        let target = sb.tmp.join(format!("c.{ext}"));
        let out = cli(&["convert", &input, path(&target)]);
        assert_eq!(out.status.code(), Some(0), "{ext}: {}", String::from_utf8_lossy(&out.stderr));
        assert!(fs::metadata(&target).unwrap().len() > 0);
    }
    assert_eq!(load(&sb.tmp.join("c.gp")).title, sb.score.title);
    let target = sb.tmp.join("n.doc");
    let out = cli(&["convert", &input, path(&target)]);
    assert_eq!(out.status.code(), Some(1));
    assert!(!target.exists(), "no fake .doc file");
    assert!(out.stdout.is_empty());
}

fn fret_at(score: &Score, bar: usize) -> i32 {
    score.tracks[0].bars[bar].voices[0].beats[0].notes.iter().find(|n| n.string == 1).map_or(-1, |n| n.fret)
}

#[test]
fn mcp_lists_commands_and_edits_in_steps() {
    let sb = Sandbox::new("edit");
    let mut s = sb.server();
    s.request("initialize", json!({"protocolVersion": "2025-06-18", "capabilities": {}, "clientInfo": {"name": "t", "version": "0"}}));
    let list: Value = serde_json::from_str(text(&s.call("list_commands", json!({})))).unwrap();
    assert!(list.as_array().unwrap().iter().any(|c| c["id"] == "note.set_fret"));

    let steps = json!([
        {"command": "navigate.go_to", "args": {"bar": 2, "string": 1}},
        {"command": "note.set_fret", "args": {"fret": 9}},
        {"command": "bar.append"},
    ]);
    let done = s.call("edit", json!({"input": "song.gp", "output": "edited/out.gp", "steps": steps}));
    assert!(!is_error(&done), "{}", text(&done));
    assert!(text(&done).starts_with("Ran 3 command(s). Wrote "));
    let edited = load(&sb.write.join("edited/out.gp"));
    assert_eq!(fret_at(&edited, 1), 9);
    assert_eq!(edited.master_bars.len(), sb.score.master_bars.len() + 1);

    let bad = s.call(
        "edit",
        json!({"input": "song.gp", "output": "bad.gp", "steps": [{"command": "bar.append"}, {"command": "note.set_fret", "args": {"fret": -1}}]}),
    );
    assert!(is_error(&bad) && text(&bad).starts_with("Step 2 (note.set_fret)"), "{}", text(&bad));
    assert!(!sb.write.join("bad.gp").exists(), "a failed edit must write nothing");
    let outside = s.call("edit", json!({"input": "song.gp", "output": "../x.gp", "steps": [{"command": "bar.append"}]}));
    assert!(is_error(&outside));
    assert_eq!(s.finish().0, Some(0));
}

#[test]
fn cli_edit_runs_steps_and_lists_commands() {
    let sb = Sandbox::new("cli-edit");
    let (input, output) = (sb.read.join("song.gp"), sb.write.join("out.musicxml"));
    let ok = cli(&["edit", path(&input), path(&output), "navigate.go_to", "bar=1", "string=1", "--", "note.set_fret", "fret=12"]);
    assert_eq!(ok.status.code(), Some(0), "{}", String::from_utf8_lossy(&ok.stderr));
    assert_eq!(fret_at(&load(&output), 0), 12);

    let bad = cli(&["edit", path(&input), path(&sb.write.join("bad.gp")), "note.set_fret", "fret=twelve"]);
    assert_eq!(bad.status.code(), Some(1));
    assert!(String::from_utf8_lossy(&bad.stderr).contains("'fret' must be a whole number"));
    assert!(!sb.write.join("bad.gp").exists());
    assert_eq!(cli(&["edit", path(&input), path(&output)]).status.code(), Some(2));

    let listed = cli(&["commands"]);
    assert_eq!(listed.status.code(), Some(0));
    let list: Value = serde_json::from_slice(&listed.stdout).unwrap();
    assert!(list.as_array().unwrap().len() > 90);
}

#[test]
fn cli_convert_checks_track_and_tempo_options() {
    let sb = Sandbox::new("cli-convert-options");
    let input = sb.read.join("song.gp");
    let out = sb.write.join("o.svg");
    let run = |extra: &[&str]| cli(&[&["convert", path(&input), path(&out)], extra].concat());
    assert_eq!(run(&["--track", "1", "--tabs-only"]).status.code(), Some(0));
    let missing = run(&["--track", "99"]);
    assert_eq!(missing.status.code(), Some(1));
    assert!(String::from_utf8_lossy(&missing.stderr).contains("Track 99 does not exist"));
    assert_eq!(run(&["--track", "0"]).status.code(), Some(1));
    let wav = sb.write.join("o.wav");
    let tempo = |t: &str| cli(&["convert", path(&input), path(&wav), "--tempo", t]).status.code();
    assert_eq!(tempo("0"), Some(1));
    assert_eq!(tempo("1.5"), Some(0));
}
