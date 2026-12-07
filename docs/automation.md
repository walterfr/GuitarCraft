# Automation (MCP) server

`guitarcraft-cli mcp` exposes a small [MCP](https://modelcontextprotocol.io) server on stdio (JSON-RPC 2.0, one JSON message per line) so an agent can inspect and convert scores. It only touches files inside two directories you choose.

## Install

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
| `convert` | `input`, `output` | Writes the format given by the output extension: `.gp .musicxml .mid .txt .svg .pdf .wav` |
| `transpose` | `input`, `output`, `semitones` | Transposes all pitched tracks; output must be `.gp` or `.musicxml` |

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
