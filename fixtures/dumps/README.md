# Score dumps

Reference output for the Rust port, generated from the fixtures in `core/src/jvmTest/kotlin/com/guitarcraft/fixtures/`.

- `SHA256SUMS.txt`: hash of each generated fixture file. The Rust generators must write the same bytes.
- `<fixture>.json`: the score the Kotlin readers return for that fixture, as printed by `guitarcraft-cli dump-score <file>`.
- `<sample>.json`: the same for each hand-written file in `fixtures/formats/`.
- `MUSICXML_SHA256SUMS.txt`: for each fixture, the hash of the MusicXML the Kotlin app saves from it (`<fixture>.musicxml`)
  and the hash of the dump of that MusicXML read back (`<fixture>.musicxml.json`).
- `GPIF_SHA256SUMS.txt`: hash of the `score.gpif` the app writes into a `.gp` file from every fixture and sample (`<name>.gpif`).
- `<fixture or sample>.layout.txt`: the notation layout of every track at system widths 920 and 400: systems, bars,
  beats, beams, tuplet brackets, staff positions and multi-bar rests. Floats are written as their IEEE bits in hex,
  so the Rust port must compute them exactly as the Kotlin engine does.
- `SVG_SHA256SUMS.txt`: hash of the SVG pages of every fixture and sample: each track on A4 with standard notation
  (`<name>.t<track>.svg`) and the first track on Letter as tablature only (`<name>.tab.svg`).
- `PDF_SHA256SUMS.txt`: the same pages as PDF.
- `TXT_SHA256SUMS.txt`: the text tablature of every track, 4 bars a line (`<name>.t<track>.txt`), and of the first track one bar a line (`<name>.bar.txt`).
- `MID_SHA256SUMS.txt`: hash of the Standard MIDI File (format 1) the app exports from every fixture and sample (`<name>.mid`).
- `WAV_SHA256SUMS.txt`: hash of the 44.1 kHz stereo WAV the app exports from every fixture and sample (`<name>.wav`), default mix and tempo.

`ScoreDumpTest` fails when these files no longer match the code. Regenerate with `GUITARCRAFT_WRITE_DUMPS=1` set
when running `:core:jvmTest`, and review the diff: it is a change in what the app reads.

## Format

UTF-8 JSON, LF line ends, newline at the end, no other white space except one newline before each object in an array.

- Every stored field of the model (`ScoreModel.kt`) is present, including defaults; keys are sorted. Computed properties are left out.
- Integers as is; `Float` fields with exactly 4 decimals (`1.0000`).
- Enums by constant name (`EIGHTH`); sets as arrays of names sorted alphabetically; absent values as `null`.
- Strings escape only `"`, `\` and characters below U+0020 (as `\u00xx`, lowercase hex).
