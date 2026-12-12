//! Plain-text tablature, a few bars a line, with the header, bar numbers, repeats, chord names, palm mutes,
//! tuplets and fingerings around the string lines.
//!
//! Rows are kept as UTF-16 because the Kotlin app measures and places text in UTF-16 units.

use std::collections::HashMap;
use std::fmt::Write;

use guitarcraft_model::{Bar, BarlineStyle, Beat, MasterBar, Note, Score, SlideType, Track};
use guitarcraft_notation::{PercussionNoteHead, beat_ticks, percussion_piece, tuplet_spans};

const NOTE_NAMES: [&str; 12] = ["C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"];

/// The text tablature of a track (the first one when the index is out of range), `bars_per_line` bars a line.
pub fn write_ascii(score: &Score, track_index: usize, bars_per_line: usize) -> String {
    let track = score.tracks.get(track_index).or(score.tracks.first());
    let mut out = String::new();
    let title = kotlin_trim(&score.title);
    out.push_str(if title.is_empty() { "Untitled Score" } else { title });
    out.push('\n');
    for (label, value) in [("Artist", &score.artist), ("Album", &score.album)] {
        let value = kotlin_trim(value);
        if !value.is_empty() {
            let _ = writeln!(out, "{label}: {value}");
        }
    }
    let name = match track {
        Some(t) if kotlin_trim(&t.name).is_empty() => format!("Track {}", t.index + 1),
        Some(t) => kotlin_trim(&t.name).to_owned(),
        None => "No Track".to_owned(),
    };
    let _ = writeln!(out, "Track: {name}");
    let _ = writeln!(out, "Tempo: {} BPM", score.tempo);
    if let Some(t) = track {
        let _ = writeln!(out, "Tuning: {}", tuning(t));
        if !t.is_percussion && t.capo > 0 {
            let _ = writeln!(out, "Capo: {}", t.capo);
        }
    }
    out.push('\n');
    let Some(track) = track.filter(|t| !t.bars.is_empty()) else {
        out.push_str("(No bars to display)\n");
        return out;
    };

    let labels = line_labels(track);
    let width = labels.iter().map(String::len).max().unwrap_or(2);
    let labels: Vec<String> = labels.iter().map(|l| format!("{l:<width$}")).collect();
    let chunks: Vec<usize> = (0..track.bars.len()).step_by(bars_per_line.max(1)).collect();
    for (i, &start) in chunks.iter().enumerate() {
        let end = (start + bars_per_line.max(1)).min(track.bars.len());
        chunk(&mut out, score, track, start, end, &labels, width);
        if i + 1 < chunks.len() {
            out.push('\n');
        }
    }
    out
}

struct Cell {
    width: usize,
    tokens: HashMap<usize, String>,
    fingering: Option<String>,
    header: Option<String>,
    palm_mute: bool,
    tuplet: Option<i32>,
}

fn chunk(out: &mut String, score: &Score, track: &Track, start: usize, end: usize, labels: &[String], label_width: usize) {
    let lines = labels.len();
    let mut strings: Vec<Vec<u16>> = labels.iter().map(|l| l.encode_utf16().collect()).collect();
    let blank = || vec![u16::from(b' '); label_width];
    let (mut bar_row, mut chord_row, mut tech_row, mut finger_row) = (blank(), blank(), blank(), blank());
    let (mut has_chord, mut has_tech, mut has_finger) = (false, false, false);

    for bar_index in start..end {
        let master = master_bar(score, &track.bars[bar_index], bar_index);
        let prev = bar_index.checked_sub(1).map(|i| master_bar(score, &track.bars[i], i));
        let next_repeat_start = (bar_index + 1 < end) && master_bar(score, &track.bars[bar_index + 1], bar_index + 1).is_repeat_start;
        let beats: &[Beat] = track.bars[bar_index].voices.first().map_or(&[], |v| &v.beats);
        let tuplet_starts: HashMap<usize, i32> = tuplet_spans(beats).iter().map(|s| (s.start_beat_index, s.enters)).collect();
        let cells = cells(track, bar_index, beats, lines, &tuplet_starts);

        if bar_index == start {
            let left = if master.is_repeat_start { "||:" } else { "|" };
            strings.iter_mut().for_each(|row| row.extend(left.encode_utf16()));
        }
        let header_col = strings[0].len();
        place(&mut bar_row, header_col, &bar_header(bar_index, &master, prev.as_ref()));
        strings.iter_mut().for_each(|row| row.push(u16::from(b'-')));
        if cells.is_empty() {
            strings.iter_mut().for_each(|row| row.extend("--------".encode_utf16()));
        }
        for cell in &cells {
            let col = strings[0].len();
            if let Some(header) = cell.header.as_deref() {
                place(&mut chord_row, col, header);
                has_chord = true;
            }
            let tech: Vec<String> = cell.palm_mute.then(|| "P.M.".to_owned()).into_iter().chain(cell.tuplet.map(|n| format!("({n})"))).collect();
            if !tech.is_empty() {
                place(&mut tech_row, col, &tech.join(" "));
                has_tech = true;
            }
            if let Some(fingering) = cell.fingering.as_deref() {
                place(&mut finger_row, col, fingering);
                has_finger = true;
            }
            for (line, row) in strings.iter_mut().enumerate() {
                let token = cell.tokens.get(&line).map_or("", String::as_str);
                row.extend(token.encode_utf16());
                row.extend(std::iter::repeat_n(u16::from(b'-'), cell.width.saturating_sub(token.len())));
            }
        }
        if master.repeat_count > 1 {
            let label = format!("x{}", master.repeat_count);
            place(&mut bar_row, header_col.max(strings[0].len().saturating_sub(label.len())), &label);
        }
        let right = match (master.repeat_count > 0, next_repeat_start) {
            (true, true) => ":||:",
            (true, false) => ":||",
            (false, true) => "||:",
            _ if matches!(master.end_barline(), BarlineStyle::Double | BarlineStyle::Final) => "||",
            _ => "|",
        };
        strings.iter_mut().for_each(|row| row.extend(right.encode_utf16()));
    }

    let mut line = |row: &[u16], trim: bool| {
        let text = String::from_utf16_lossy(row);
        out.push_str(if trim { kotlin_trim_end(&text) } else { &text });
        out.push('\n');
    };
    line(&bar_row, true);
    if has_chord {
        line(&chord_row, true);
    }
    if has_tech {
        line(&tech_row, true);
    }
    for row in &strings {
        line(row, false);
    }
    if has_finger {
        line(&finger_row, true);
    }
}

fn cells(track: &Track, bar_index: usize, beats: &[Beat], lines: usize, tuplet_starts: &HashMap<usize, i32>) -> Vec<Cell> {
    beats
        .iter()
        .enumerate()
        .map(|(beat_index, beat)| {
            let min_width = match beat_ticks(beat) {
                3840.. => 10,
                1920.. => 6,
                960.. => 4,
                480.. => 3,
                _ => 2,
            };
            let mut tokens = HashMap::new();
            let mut fingerings: Vec<String> = Vec::new();
            if !beat.is_rest && !beat.is_empty {
                for note in &beat.notes {
                    if track.is_percussion {
                        let (line, token) = drum_token(note);
                        if line < lines {
                            tokens.entry(line).or_insert_with(|| token.to_owned());
                        }
                    } else if let Some(line) = usize::try_from(note.string - 1).ok().filter(|&l| l < lines) {
                        tokens.insert(line, note_token(track, bar_index, beat_index, beat, note));
                    }
                    let (left, right) = (note.effects.left_finger.map(|f| f.symbol()), note.effects.right_finger.map(|f| f.symbol()));
                    let part = match (left, right) {
                        (Some(l), Some(r)) => Some(format!("{l}/{r}")),
                        (l, r) => l.or(r).map(str::to_owned),
                    };
                    if let Some(part) = part.filter(|p| !fingerings.contains(p)) {
                        fingerings.push(part);
                    }
                }
            }
            let longest = tokens.values().map(String::len).max().unwrap_or(0);
            let tuplet = tuplet_starts
                .get(&beat_index)
                .copied()
                .or_else(|| beat.tuplet.filter(|t| tuplet_starts.is_empty() && t.enters > 1).map(|t| t.enters));
            Cell {
                width: min_width.max(longest + 1),
                tokens,
                fingering: (!fingerings.is_empty()).then(|| fingerings.join(",")),
                header: beat_header(beat),
                palm_mute: beat.notes.iter().any(|n| n.effects.palm_mute),
                tuplet,
            }
        })
        .collect()
}

fn beat_header(beat: &Beat) -> Option<String> {
    let chord = beat.chord_name.as_deref().map(kotlin_trim);
    let mut parts: Vec<String> = Vec::new();
    if let Some(chord) = chord.filter(|c| !c.is_empty()) {
        parts.push(chord.to_owned());
    }
    if let Some(bpm) = beat.automation.and_then(|a| a.tempo_bpm).filter(|&b| b > 0) {
        parts.push(format!("Q={bpm}"));
    }
    if let Some(text) = beat.text.as_deref().map(kotlin_trim).filter(|t| !t.is_empty() && Some(*t) != chord) {
        parts.push(text.to_owned());
    }
    (!parts.is_empty()).then(|| parts.join(" "))
}

fn bar_header(bar_index: usize, master: &MasterBar, prev: Option<&MasterBar>) -> String {
    let mut parts = vec![(bar_index + 1).to_string()];
    if master.is_free_time {
        parts.push("free time".to_owned());
    } else if bar_index == 0 || prev.is_some_and(|p| p.time_signature != master.time_signature) {
        parts.push(format!("{}/{}", master.time_signature.numerator, master.time_signature.denominator));
    }
    if let Some(title) = master.marker.as_ref().map(|m| kotlin_trim(&m.title)).filter(|t| !t.is_empty()) {
        parts.push(format!("[{title}]"));
    }
    let endings: Vec<String> = (1..=30).filter(|n| master.alternate_ending_mask & (1 << (n - 1)) != 0).map(|n| format!("{n}.")).collect();
    if !endings.is_empty() {
        parts.push(format!("({})", endings.join(",")));
    }
    parts.extend(master.directions.iter().map(|d| d.label().to_owned()));
    parts.join(" ")
}

fn note_token(track: &Track, bar_index: usize, beat_index: usize, beat: &Beat, note: &Note) -> String {
    let mut s = String::new();
    let next_lower = || next_note_on_string(track, bar_index, beat_index, note.string).is_some_and(|n| n.fret < note.fret);
    if let Some(grace) = note.effects.grace_note {
        let link = match (grace.is_hopo, grace.is_slide, grace.fret > note.fret) {
            (true, _, true) => "p",
            (true, _, false) => "h",
            (false, true, true) => "\\",
            (false, true, false) => "/",
            _ => "-",
        };
        let _ = write!(s, "g{}{link}", grace.fret);
    }
    if note.is_dead {
        s.push('x');
    } else if note.is_ghost {
        let _ = write!(s, "({})", note.fret);
    } else if note.effects.harmonic.is_some() {
        let _ = write!(s, "<{}>", note.fret);
    } else {
        let _ = write!(s, "{}", note.fret);
    }
    if !note.effects.bend_points.is_empty() {
        s.push('b');
    }
    if note.effects.hammer_on_pull_off {
        s.push(if next_lower() { 'p' } else { 'h' });
    }
    let slides = &note.effects.slide_types;
    if !slides.is_empty() {
        let down = if slides.contains(&SlideType::OutDown) || slides.contains(&SlideType::InAbove) {
            true
        } else if slides.contains(&SlideType::OutUp) || slides.contains(&SlideType::InBelow) {
            false
        } else {
            next_lower()
        };
        s.push(if down { '\\' } else { '/' });
    }
    if note.effects.vibrato || beat.effects.vibrato {
        s.push('~');
    }
    if note.is_tied {
        s.push('_');
    }
    s
}

/// Line (0 = cymbals at the top, 5 = bass drum) and symbol of a drum hit.
fn drum_token(note: &Note) -> (usize, &'static str) {
    match note.fret {
        35 | 36 => (5, "o"),
        41 | 43 | 45 => (4, "o"),
        38 | 40 => (3, if note.is_ghost { "(o)" } else { "o" }),
        37 | 39 => (3, "x"),
        47 | 48 | 50 => (2, "o"),
        42 | 51 | 59 => (1, "x"),
        44 => (1, "p"),
        46 => (1, "o"),
        53 | 54 | 56 => (1, "d"),
        49 | 52 | 55 | 57 => (0, "X"),
        midi => {
            let piece = percussion_piece(midi);
            let line = match piece.staff_step {
                6.. => 0,
                4.. => 1,
                2.. => 2,
                0.. => 3,
                -2.. => 4,
                _ => 5,
            };
            let cross = note.is_dead || matches!(piece.note_head, PercussionNoteHead::Cross | PercussionNoteHead::CircleCross);
            (line, if cross { "x" } else { "o" })
        }
    }
}

/// The note on that string in the next beat of the voice, which may be the first beat of the next bar.
fn next_note_on_string(track: &Track, bar_index: usize, beat_index: usize, string: i32) -> Option<&Note> {
    let first_voice = |bar: usize| track.bars.get(bar).and_then(|b| b.voices.first());
    let next = match first_voice(bar_index).and_then(|v| v.beats.get(beat_index + 1)) {
        Some(beat) => beat,
        None => first_voice(bar_index + 1)?.beats.first()?,
    };
    next.notes.iter().find(|n| n.string == string)
}

fn master_bar(score: &Score, bar: &Bar, bar_index: usize) -> MasterBar {
    usize::try_from(bar.master_bar_index)
        .ok()
        .and_then(|i| score.master_bars.get(i))
        .or_else(|| score.master_bars.get(bar_index))
        .cloned()
        .unwrap_or_else(|| MasterBar { index: i32::try_from(bar_index).unwrap_or(i32::MAX), ..MasterBar::default() })
}

fn line_labels(track: &Track) -> Vec<String> {
    if track.is_percussion {
        return ["CC", "HH", "HT", "SD", "LT", "BD"].map(str::to_owned).to_vec();
    }
    if track.strings.is_empty() {
        return ["E4", "B3", "G3", "D3", "A2", "E2"].map(str::to_owned).to_vec();
    }
    track.strings.iter().map(|&m| note_name(m)).collect()
}

fn tuning(track: &Track) -> String {
    if track.is_percussion {
        return "Percussion (Drum Kit)".to_owned();
    }
    if track.strings.is_empty() {
        return "Standard".to_owned();
    }
    let high_to_low: Vec<String> = track.strings.iter().map(|&m| note_name(m)).collect();
    let low_to_high: Vec<&str> = track.strings.iter().rev().map(|&m| pitch_class(m)).collect();
    format!("{} (low-to-high) / {} (high-to-low)", low_to_high.join(" "), high_to_low.join(" "))
}

fn pitch_class(midi: i32) -> &'static str {
    NOTE_NAMES[usize::try_from(midi.clamp(0, 127) % 12).unwrap_or(0)]
}

fn note_name(midi: i32) -> String {
    format!("{}{}", pitch_class(midi), midi.clamp(0, 127) / 12 - 1)
}

/// Writes `text` at the first free column from `col` on, one space after any text already there.
fn place(row: &mut Vec<u16>, col: usize, text: &str) {
    if text.is_empty() {
        return;
    }
    let space = u16::from(b' ');
    let mut col = col;
    while col < row.len() && row[col] != space {
        col += 1;
    }
    if col > 0 && col - 1 < row.len() && row[col - 1] != space {
        col += 1;
    }
    if row.len() < col {
        row.resize(col, space);
    }
    for unit in text.encode_utf16() {
        if col < row.len() {
            row[col] = unit;
        } else {
            row.push(unit);
        }
        col += 1;
    }
}

/// Kotlin's `Char.isWhitespace`: Rust's White_Space without U+0085, plus the separators U+001C..U+001F.
fn kotlin_space(c: char) -> bool {
    (c.is_whitespace() && c != '\u{85}') || ('\u{1C}'..='\u{1F}').contains(&c)
}

fn kotlin_trim(s: &str) -> &str {
    s.trim_matches(kotlin_space)
}

fn kotlin_trim_end(s: &str) -> &str {
    s.trim_end_matches(kotlin_space)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn text_goes_one_space_after_what_is_already_there() {
        let mut row: Vec<u16> = "  ab ".encode_utf16().collect();
        place(&mut row, 2, "cd");
        assert_eq!(String::from_utf16_lossy(&row), "  ab cd");
        place(&mut row, 0, "e");
        assert_eq!(String::from_utf16_lossy(&row), "e ab cd");
        assert_eq!(kotlin_trim("\u{1F} x\u{A0}"), "x");
        assert_eq!(kotlin_trim("\u{85}x"), "\u{85}x");
    }
}
