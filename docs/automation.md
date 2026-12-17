# Automation (MCP) server

`guitarcraft-cli mcp` exposes a small [MCP](https://modelcontextprotocol.io) server on stdio (JSON-RPC 2.0, one JSON message per line) so an agent can inspect and convert scores. It only touches files inside two directories you choose.

There are two implementations of the same CLI: the Kotlin one (`:cli`, below) and the Rust one (`rust/apps/guitarcraft-cli`). The Rust binary has the same `mcp` tools and path rules, plus editing (the `list_commands` and `edit` tools) and the `info`, `convert`, `commands`, `edit` and `play` subcommands.

## Rust binary

```powershell
cd rust
cargo build -p guitarcraft-cli --release
# -> rust\target\release\guitarcraft-cli.exe
guitarcraft-cli dump-score song.gp5          # canonical JSON
guitarcraft-cli info song.gp5                # title, artist, tempo, tracks as JSON
guitarcraft-cli convert song.gp5 song.musicxml   # format from the output extension
guitarcraft-cli convert song.gp5 bass.pdf --track 2 --tabs-only   # Rust only; .wav takes --tempo <factor>
guitarcraft-cli commands                     # every editing command and its parameters, as JSON
guitarcraft-cli edit song.gp5 out.gp navigate.go_to bar=2 string=1 -- note.set_fret fret=9 -- bar.append
guitarcraft-cli play song.gp5 [font.sf2]      # default audio output; then audio-thread load and latency
guitarcraft-cli mcp --automation-read-root C:\scores --automation-write-root C:\scores-out
```

Writable formats: `.gp .musicxml .mid .wav .txt .svg .pdf` (`.wav` is 44.1 kHz stereo, every track audible, original tempo). `transpose` accepts at most 120 semitones either way. Bad usage prints the usage text to stderr and exits 2; other failures exit 1. Editing commands act at the cursor, which starts on the first beat of the first bar (`navigate.go_to` moves it); positions are 1-based. `edit` stops at the first failing step and writes nothing then. `info`, `convert` and `edit` (unlike `mcp`) read and write any path you give them.

## Install (Kotlin)

```powershell
.\gradlew.bat :cli:installDist
# -> cli\build\install\guitarcraft-cli\bin\guitarcraft-cli.bat
```

## Run

```powershell
guitarcraft-cli.bat mcp --automation-read-root C:\scores --automation-write-root C:\scores-out
```

Both roots are required and must be existing directories; otherwise usage is printed to stderr and the exit code is non-zero.

- Reads (`input`, `path`) must resolve inside the read root; writes (`output`) inside the write root. Relative paths are resolved against the matching root.
- Paths are resolved to real paths: `..` segments are refused and symlinks pointing outside a root are rejected. Missing directories under the write root are created. Existing files in the write root are overwritten.
- stdout carries protocol messages only. Policy violations come back as tool results with `isError: true`.

## Tools

| Tool | Arguments | Result |
|---|---|---|
| `score_info` | `path` | JSON text: title, artist, tempo, tracks (name, strings, tuning as MIDI pitches high to low, bars, notes) |
| `convert` | `input`, `output` | Writes the format given by the output extension: `.gp .musicxml .mid .txt .svg .pdf .wav` (Rust binary: the same, plus `.png`, and optional `track` (1-based, `.txt .svg .pdf .png`), `tabs_only` (`.svg .pdf .png`) and `tempo` (speed factor, `.wav`); a track that does not exist or a tempo that is not positive is an error) |
| `transpose` | `input`, `output`, `semitones` | Transposes all pitched tracks; output must be `.gp` or `.musicxml` |
| `list_commands` (Rust only) | none | JSON: every editing command with id, label, menu, shortcut and typed parameters |
| `edit` (Rust only) | `input`, `output`, `steps` | Runs `[{"command": id, "args": {...}}]` in order, then writes like `convert`; stops at the first failing step, naming it |

Inputs: `.gp3 .gp4 .gp5 .gpx .gp .musicxml .xml .mxl .json`.

## Example client config

```json
{
  "mcpServers": {
    "guitarcraft": {
      "command": "C:\path\to\guitarcraft-cli.bat",
      "args": ["mcp", "--automation-read-root", "C:\scores", "--automation-write-root", "C:\scores-out"]
    }
  }
}
```
