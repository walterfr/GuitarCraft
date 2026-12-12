//! MusicXML 4.0 (`<score-partwise>`) writer: standard notation plus tablature string and fret for every note.

use std::collections::HashMap;
use std::fmt::Write;

use guitarcraft_model::{
    Bar, BarDirection, BarlineStyle, Beat, BendPoint, Duration, ForcedAccidental, GraceNote, HarmonicType, MasterBar, MidiChannel, Note, Score,
    SlideType, TimeSignature, Track, lyric_syllables_by_beat,
};

use crate::round;

/// Appends a line. Writing to a `String` cannot fail.
macro_rules! line {
    ($out:expr, $($arg:tt)*) => { let _ = writeln!($out, $($arg)*); };
}

const DIVISIONS: i64 = 960;

/// Below middle C goes to the bass staff of a grand staff.
fn is_bass(pitch: i32) -> bool {
    pitch < 60
}

pub fn write_musicxml(score: &Score) -> String {
    let mut out = String::from("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<score-partwise version=\"4.0\">\n");
    work_and_identification(&mut out, score);
    part_list(&mut out, score);
    for (i, track) in score.tracks.iter().enumerate() {
        part(&mut out, score, track, i);
    }
    out.push_str("</score-partwise>\n");
    out
}

fn esc(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for c in s.chars() {
        match c {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            '\'' => out.push_str("&apos;"),
            c => out.push(c),
        }
    }
    out
}

fn work_and_identification(out: &mut String, score: &Score) {
    if !score.title.is_empty() {
        line!(out, "  <work>\n    <work-title>{}</work-title>\n  </work>", esc(&score.title));
    }
    if !score.subtitle.is_empty() {
        line!(out, "  <movement-title>{}</movement-title>", esc(&score.subtitle));
    }
    let creators = [("composer", &score.music), ("artist", &score.artist), ("lyricist", &score.words), ("arranger", &score.tab_author)];
    if creators.iter().all(|(_, v)| v.is_empty()) && score.copyright.is_empty() {
        return;
    }
    out.push_str("  <identification>\n");
    for (kind, value) in creators.iter().filter(|(_, v)| !v.is_empty()) {
        line!(out, "    <creator type=\"{kind}\">{}</creator>", esc(value));
    }
    if !score.copyright.is_empty() {
        line!(out, "    <rights>{}</rights>", esc(&score.copyright));
    }
    out.push_str("  </identification>\n");
}

fn midi_channel<'a>(score: &'a Score, track: &Track, i: usize) -> Option<&'a MidiChannel> {
    let at = |n: i32| usize::try_from(n).ok().and_then(|n| score.midi_channels.get(n));
    let by_channel = || at(track.channel - 1);
    if score.midi_channels.len() == 64 {
        at((track.port - 1).max(0) * 16 + track.channel - 1).or_else(by_channel)
    } else {
        score.midi_channels.get(i).or_else(by_channel)
    }
}

fn default_channel(i: usize) -> i32 {
    match i32::try_from(i % 15).unwrap_or(0) + 1 {
        c if c >= 10 => c + 1,
        c => c,
    }
}

fn part_name(track: &Track, i: usize) -> String {
    if track.name.trim().is_empty() { format!("Track {}", i + 1) } else { track.name.clone() }
}

fn part_list(out: &mut String, score: &Score) {
    out.push_str("  <part-list>\n");
    for (i, track) in score.tracks.iter().enumerate() {
        let id = format!("P{}", i + 1);
        let midi = midi_channel(score, track, i);
        let channel = if track.is_percussion {
            10
        } else if (1..=16).contains(&track.channel) && track.channel != 10 {
            track.channel
        } else {
            default_channel(i)
        };
        let program = if track.is_percussion { 1 } else { (midi.map_or(25, |m| m.instrument) + 1).clamp(1, 128) };
        let volume = round(f64::from(midi.map_or(100, |m| m.volume)) * 100.0 / 127.0).clamp(0, 100);
        let pan = round(f64::from(midi.map_or(64, |m| m.balance) - 64) * 90.0 / 63.0).clamp(-90, 90);
        let name = esc(&part_name(track, i));
        line!(out, "    <score-part id=\"{id}\">\n      <part-name>{name}</part-name>");
        line!(out, "      <score-instrument id=\"{id}-I1\">\n        <instrument-name>{name}</instrument-name>\n      </score-instrument>");
        line!(
            out,
            "      <midi-instrument id=\"{id}-I1\">\n        <midi-channel>{channel}</midi-channel>\n        <midi-program>{program}</midi-program>"
        );
        line!(out, "        <volume>{volume}</volume>\n        <pan>{pan}</pan>\n      </midi-instrument>\n    </score-part>");
    }
    out.push_str("  </part-list>\n");
}

fn bar_at(track: &Track, i: usize) -> Option<&Bar> {
    let index = i32::try_from(i).ok()?;
    track.bars.get(i).filter(|b| b.master_bar_index == index).or_else(|| track.bars.iter().find(|b| b.master_bar_index == index))
}

/// (bar, beat) -> (syllabic, text) for each lyrics line; a syllable after one ending in '-' goes on the same word.
fn lyric_maps(track: &Track) -> Vec<LyricMap<'_>> {
    track
        .lyrics
        .iter()
        .map(|line| {
            let mut in_word = false;
            lyric_syllables_by_beat(track, line)
                .into_iter()
                .map(|(at, syllable)| {
                    let begins = syllable.ends_with('-');
                    let syllabic = match (in_word, begins) {
                        (true, true) => "middle",
                        (true, false) => "end",
                        (false, true) => "begin",
                        (false, false) => "single",
                    };
                    in_word = begins;
                    (at, (syllabic, syllable.strip_suffix('-').unwrap_or(syllable)))
                })
                .collect()
        })
        .collect()
}

struct PartWriter<'a> {
    out: &'a mut String,
    track: &'a Track,
    measure_count: usize,
    staves: bool,
}

fn part(out: &mut String, score: &Score, track: &Track, track_index: usize) {
    line!(out, "  <part id=\"P{}\">", track_index + 1);
    let measure_count = score.master_bars.len().max(track.bars.len());
    let lyrics = lyric_maps(track);
    let mut previous: Option<(i32, TimeSignature, bool)> = None;
    let mut w = PartWriter { out, track, measure_count, staves: track.grand_staff && !track.is_percussion };
    for i in 0..measure_count {
        let default_bar = MasterBar { index: i32::try_from(i).unwrap_or(i32::MAX), ..MasterBar::default() };
        let master = score.master_bars.get(i).unwrap_or(&default_bar);
        line!(w.out, "    <measure number=\"{}\"{}>", i + 1, if i == 0 && master.is_anacrusis { " implicit=\"yes\"" } else { "" });
        if master.is_repeat_start || master.alternate_ending_mask != 0 {
            left_barline(w.out, master);
        }
        let attrs = (master.key_signature, master.time_signature, master.is_free_time);
        if i == 0 || previous != Some(attrs) {
            measure_attributes(w.out, i == 0, master, track);
            previous = Some(attrs);
        }
        if track_index == 0 {
            if i == 0 {
                let tempo = score.tempo.clamp(20, 400);
                line!(w.out, "      <direction placement=\"above\">\n        <direction-type>\n          <metronome>");
                line!(w.out, "            <beat-unit>quarter</beat-unit>\n            <per-minute>{tempo}</per-minute>\n          </metronome>");
                line!(w.out, "        </direction-type>\n        <sound tempo=\"{tempo}\" />\n      </direction>");
            }
            if let Some(marker) = master.marker.as_ref().filter(|m| !m.title.trim().is_empty()) {
                line!(
                    w.out,
                    "      <direction placement=\"above\">\n        <direction-type>\n          <rehearsal>{}</rehearsal>",
                    esc(&marker.title)
                );
                line!(w.out, "        </direction-type>\n      </direction>");
            }
            for &d in &master.directions {
                bar_direction(w.out, d);
            }
        }
        w.measure(i, master, bar_at(track, i), &lyrics);
        if master.repeat_count > 0 || master.end_barline() != BarlineStyle::Normal || master.alternate_ending_mask != 0 {
            right_barline(w.out, master);
        }
        w.out.push_str("    </measure>\n");
    }
    out.push_str("  </part>\n");
}

/// (bar, beat) -> (syllabic, text).
type LyricMap<'a> = HashMap<(usize, usize), (&'static str, &'a str)>;
type Lyrics<'a> = [LyricMap<'a>];

impl PartWriter<'_> {
    fn measure_rest(&mut self, time: TimeSignature, voice: usize, staff: u8) {
        line!(self.out, "      <note>\n        <rest measure=\"yes\" />\n        <duration>{}</duration>", nominal_bar_ticks(time));
        line!(self.out, "        <voice>{voice}</voice>");
        if self.staves {
            line!(self.out, "        <staff>{staff}</staff>");
        }
        self.out.push_str("      </note>\n");
    }

    fn pitch(&self, note: &Note) -> i32 {
        usize::try_from(note.string - 1)
            .ok()
            .and_then(|s| self.track.strings.get(s))
            .copied()
            .unwrap_or(60)
            .saturating_add(self.track.capo + note.fret)
            .clamp(0, 127)
    }

    fn measure(&mut self, index: usize, master: &MasterBar, bar: Option<&Bar>, lyrics: &Lyrics<'_>) {
        let voices: Vec<_> = bar
            .into_iter()
            .flat_map(|b| b.voices.iter().enumerate())
            .filter(|(v, voice)| *v == 0 || !voice.beats.iter().all(|b| b.is_empty))
            .collect();
        if voices.iter().all(|(_, voice)| voice.beats.is_empty()) {
            self.measure_rest(master.time_signature, 1, 1);
            return;
        }
        let mut previous_ticks = 0;
        for (emitted, (v, voice)) in voices.into_iter().enumerate() {
            if emitted > 0 && previous_ticks > 0 {
                line!(self.out, "      <backup><duration>{previous_ticks}</duration></backup>");
            }
            let pitches = || voice.beats.iter().flat_map(|b| &b.notes).map(|n| self.pitch(n));
            let rest_staff = if pitches().any(is_bass) && !pitches().any(|p| !is_bass(p)) { 2 } else { 1 };
            let mut ticks = 0;
            for (b, beat) in voice.beats.iter().enumerate() {
                let beat_ticks = beat_ticks(beat);
                if beat.is_empty {
                    if voice.beats.len() == 1 && v == 0 {
                        self.measure_rest(master.time_signature, v + 1, rest_staff);
                        ticks += nominal_bar_ticks(master.time_signature);
                    } else {
                        line!(self.out, "      <forward><duration>{beat_ticks}</duration></forward>");
                        ticks += beat_ticks;
                    }
                    continue;
                }
                if let Some(chord) = beat.chord_name.as_deref().filter(|c| !c.trim().is_empty()) {
                    harmony(self.out, chord);
                }
                if let Some(text) = beat.text.as_deref().filter(|t| !t.trim().is_empty()) {
                    line!(self.out, "      <direction placement=\"above\">\n        <direction-type>\n          <words>{}</words>", esc(text));
                    line!(self.out, "        </direction-type>\n      </direction>");
                }
                if beat.is_rest || beat.notes.is_empty() {
                    self.rest(beat, beat_ticks, v + 1, rest_staff);
                } else {
                    if !self.track.is_percussion {
                        for note in &beat.notes {
                            if let Some(grace) = &note.effects.grace_note {
                                self.grace(note, grace, v + 1);
                            }
                        }
                    }
                    for (n, note) in beat.notes.iter().enumerate() {
                        let tie_start = self.next_note_tied(index, v, b, note.string);
                        let syllables: Vec<Option<(&str, &str)>> =
                            if n == 0 && v == 0 { lyrics.iter().map(|line| line.get(&(index, b)).copied()).collect() } else { Vec::new() };
                        self.note(beat, note, n, &NoteContext { ticks: beat_ticks, voice: v + 1, tie_start, lyrics: &syllables });
                    }
                }
                ticks += beat_ticks;
            }
            previous_ticks = ticks;
        }
    }

    fn rest(&mut self, beat: &Beat, ticks: i64, voice: usize, staff: u8) {
        line!(self.out, "      <note>\n        <rest />\n        <duration>{ticks}</duration>\n        <voice>{voice}</voice>");
        line!(self.out, "        <type>{}</type>", xml_type(beat.duration));
        dots_and_tuplet(self.out, beat);
        if self.staves {
            line!(self.out, "        <staff>{staff}</staff>");
        }
        self.out.push_str("      </note>\n");
    }

    fn grace(&mut self, note: &Note, grace: &GraceNote, voice: usize) {
        let open = usize::try_from(note.string - 1).ok().and_then(|s| self.track.strings.get(s)).map_or(60, |p| p + self.track.capo);
        let pitch = (open + grace.fret).clamp(0, 127);
        let (step, alter, octave) = spelling(pitch);
        line!(
            self.out,
            "      <note>\n        <grace{} />\n        <pitch>\n          <step>{step}</step>",
            if grace.on_beat { "" } else { " slash=\"yes\"" }
        );
        if alter != 0 {
            line!(self.out, "          <alter>{alter}</alter>");
        }
        line!(
            self.out,
            "          <octave>{octave}</octave>\n        </pitch>\n        <voice>{voice}</voice>\n        <type>{}</type>",
            xml_type(grace.duration)
        );
        if self.staves {
            line!(self.out, "        <staff>{}</staff>", if is_bass(pitch) { 2 } else { 1 });
        }
        self.out.push_str("        <notations>\n");
        if grace.is_slide {
            self.out.push_str("          <slide type=\"start\" />\n");
        }
        line!(self.out, "          <technical>\n            <string>{}</string>\n            <fret>{}</fret>", note.string, grace.fret);
        if grace.is_hopo {
            self.out.push_str("            <hammer-on type=\"start\">H</hammer-on>\n");
        }
        self.out.push_str("          </technical>\n        </notations>\n      </note>\n");
    }

    fn note(&mut self, beat: &Beat, note: &Note, index: usize, ctx: &NoteContext<'_>) {
        self.out.push_str("      <note>\n");
        if index > 0 {
            self.out.push_str("        <chord />\n");
        }
        let pitch = if self.track.is_percussion {
            self.out.push_str(
                "        <unpitched>\n          <display-step>C</display-step>\n          <display-octave>5</display-octave>\n        </unpitched>\n",
            );
            None
        } else {
            let in_range = usize::try_from(note.string - 1).ok().and_then(|s| self.track.strings.get(s));
            let midi = in_range.map_or(60 + note.fret, |p| p + self.track.capo + note.fret).clamp(0, 127);
            let (step, alter, octave) = forced_spelling(midi, note.forced_accidental);
            line!(self.out, "        <pitch>\n          <step>{step}</step>");
            if alter != 0 {
                line!(self.out, "          <alter>{alter}</alter>");
            }
            line!(self.out, "          <octave>{octave}</octave>\n        </pitch>");
            Some(midi)
        };
        line!(self.out, "        <duration>{}</duration>", ctx.ticks);
        if note.is_tied {
            self.out.push_str("        <tie type=\"stop\" />\n");
        }
        if ctx.tie_start {
            self.out.push_str("        <tie type=\"start\" />\n");
        }
        line!(self.out, "        <voice>{}</voice>\n        <type>{}</type>", ctx.voice, xml_type(beat.duration));
        for _ in 0..beat.dot_count() {
            self.out.push_str("        <dot />\n");
        }
        if let Some(accidental) = accidental(note.forced_accidental).filter(|_| !self.track.is_percussion) {
            line!(self.out, "        <accidental>{accidental}</accidental>");
        }
        tuplet(self.out, beat);
        if note.is_dead {
            self.out.push_str("        <notehead>x</notehead>\n");
        } else if note.is_ghost {
            self.out.push_str("        <notehead parenthesis=\"yes\">normal</notehead>\n");
        }
        if let Some(pitch) = pitch.filter(|_| self.track.grand_staff) {
            line!(self.out, "        <staff>{}</staff>", if is_bass(pitch) { 2 } else { 1 });
        }
        self.notations(beat, note, index, ctx);
        for (i, syllable) in ctx.lyrics.iter().enumerate() {
            if let Some((syllabic, text)) = syllable {
                line!(
                    self.out,
                    "        <lyric number=\"{}\">\n          <syllabic>{syllabic}</syllabic>\n          <text>{}</text>\n        </lyric>",
                    i + 1,
                    esc(text)
                );
            }
        }
        self.out.push_str("      </note>\n");
    }

    fn notations(&mut self, beat: &Beat, note: &Note, index: usize, ctx: &NoteContext<'_>) {
        let fx = &note.effects;
        self.out.push_str("        <notations>\n");
        if note.is_tied {
            self.out.push_str("          <tied type=\"stop\" />\n");
        }
        if ctx.tie_start {
            self.out.push_str("          <tied type=\"start\" />\n");
        }
        if fx.slide_types.contains(&SlideType::Legato) {
            self.out.push_str("          <glissando type=\"start\" />\n");
        }
        if fx.slide_types.iter().any(|s| *s != SlideType::Legato) {
            self.out.push_str("          <slide type=\"start\" />\n");
        }
        if index == 0 && beat.effects.arpeggio {
            self.out.push_str("          <arpeggiate />\n");
        }
        if fx.staccato || fx.accent || fx.heavy_accent {
            self.out.push_str("          <articulations>\n");
            for (on, tag) in [(fx.staccato, "staccato"), (fx.accent, "accent"), (fx.heavy_accent, "strong-accent")] {
                if on {
                    line!(self.out, "            <{tag} />");
                }
            }
            self.out.push_str("          </articulations>\n");
        }
        if fx.vibrato {
            self.out.push_str("          <ornaments><wavy-line type=\"start\" /></ornaments>\n");
        }
        line!(self.out, "          <technical>\n            <string>{}</string>\n            <fret>{}</fret>", note.string, note.fret);
        if let Some(finger) = fx.left_finger {
            line!(self.out, "            <fingering>{}</fingering>", finger.symbol());
        }
        if let Some(finger) = fx.right_finger {
            line!(self.out, "            <pluck>{}</pluck>", finger.symbol());
        }
        bend(self.out, &fx.bend_points);
        if fx.hammer_on_pull_off {
            self.out.push_str("            <hammer-on type=\"start\">H</hammer-on>\n");
        }
        if let Some(harmonic) = fx.harmonic {
            line!(self.out, "            <harmonic>{}</harmonic>", harmonic_xml(harmonic));
        }
        if fx.palm_mute {
            self.out.push_str("            <palm-mute />\n");
        }
        if fx.let_ring {
            self.out.push_str("            <let-ring />\n");
        }
        self.out.push_str("          </technical>\n");
        if note.dynamic != 95 || beat.dynamic != 95 {
            line!(self.out, "          <dynamics><{} /></dynamics>", dynamic_tag(if note.dynamic > 0 { note.dynamic } else { beat.dynamic }));
        }
        self.out.push_str("        </notations>\n");
    }

    /// Whether the next played beat of this voice holds a note on `string` tied to this one.
    fn next_note_tied(&self, start_bar: usize, voice: usize, start_beat: usize, string: i32) -> bool {
        for bar_index in start_bar..self.measure_count {
            let Some(voice) = bar_at(self.track, bar_index).and_then(|b| b.voices.get(voice)) else { continue };
            let first = if bar_index == start_bar { start_beat + 1 } else { 0 };
            for beat in voice.beats.iter().skip(first).filter(|b| !b.is_empty) {
                if beat.is_rest {
                    return false;
                }
                if let Some(next) = beat.notes.iter().find(|n| n.string == string) {
                    return next.is_tied;
                }
            }
        }
        false
    }
}

struct NoteContext<'a> {
    ticks: i64,
    voice: usize,
    tie_start: bool,
    lyrics: &'a [Option<(&'a str, &'a str)>],
}

fn measure_attributes(out: &mut String, first: bool, master: &MasterBar, track: &Track) {
    out.push_str("      <attributes>\n");
    if first {
        line!(out, "        <divisions>{DIVISIONS}</divisions>");
    }
    line!(out, "        <key><fifths>{}</fifths></key>\n        <time>", master.key_signature);
    if master.is_free_time {
        out.push_str("          <senza-misura />\n");
    } else {
        let t = master.time_signature;
        line!(out, "          <beats>{}</beats>\n          <beat-type>{}</beat-type>", t.numerator, t.denominator);
    }
    out.push_str("        </time>\n");
    if first {
        clef(out, track);
    }
    out.push_str("      </attributes>\n");
}

fn clef(out: &mut String, track: &Track) {
    if track.is_percussion {
        out.push_str("        <clef><sign>percussion</sign><line>2</line></clef>\n");
    } else if track.grand_staff {
        out.push_str("        <staves>2</staves>\n        <clef number=\"1\"><sign>G</sign><line>2</line></clef>\n");
        out.push_str("        <clef number=\"2\"><sign>F</sign><line>4</line></clef>\n");
    } else if track.strings.is_empty() {
        out.push_str("        <clef><sign>G</sign><line>2</line></clef>\n");
    } else {
        line!(
            out,
            "        <clef><sign>TAB</sign><line>5</line></clef>\n        <staff-details>\n          <staff-lines>{}</staff-lines>",
            track.strings.len()
        );
        for (line, &midi) in track.strings.iter().rev().enumerate() {
            let (step, alter, octave) = spelling(midi);
            line!(out, "          <staff-tuning line=\"{}\">\n            <tuning-step>{step}</tuning-step>", line + 1);
            if alter != 0 {
                line!(out, "            <tuning-alter>{alter}</tuning-alter>");
            }
            line!(out, "            <tuning-octave>{octave}</tuning-octave>\n          </staff-tuning>");
        }
        if track.capo > 0 {
            line!(out, "          <capo>{}</capo>", track.capo);
        }
        out.push_str("        </staff-details>\n");
    }
}

fn endings(mask: i32) -> String {
    (1..=30).filter(|n| mask & (1 << (n - 1)) != 0).map(|n: i32| n.to_string()).collect::<Vec<_>>().join(", ")
}

fn left_barline(out: &mut String, master: &MasterBar) {
    out.push_str("      <barline location=\"left\">\n");
    if master.is_repeat_start {
        out.push_str("        <bar-style>heavy-light</bar-style>\n");
    }
    let numbers = endings(master.alternate_ending_mask);
    if !numbers.is_empty() {
        line!(out, "        <ending number=\"{numbers}\" type=\"start\" />");
    }
    if master.is_repeat_start {
        out.push_str("        <repeat direction=\"forward\" />\n");
    }
    out.push_str("      </barline>\n");
}

fn right_barline(out: &mut String, master: &MasterBar) {
    out.push_str("      <barline location=\"right\">\n");
    let style = match master.end_barline() {
        _ if master.repeat_count > 0 => Some("light-heavy"),
        BarlineStyle::Double => Some("light-light"),
        BarlineStyle::Final => Some("light-heavy"),
        BarlineStyle::Dashed => Some("dashed"),
        BarlineStyle::Invisible => Some("none"),
        BarlineStyle::Normal => None,
    };
    if let Some(style) = style {
        line!(out, "        <bar-style>{style}</bar-style>");
    }
    let numbers = endings(master.alternate_ending_mask);
    if !numbers.is_empty() {
        line!(out, "        <ending number=\"{numbers}\" type=\"{}\" />", if master.repeat_count > 0 { "stop" } else { "discontinue" });
    }
    if master.repeat_count > 0 {
        line!(out, "        <repeat direction=\"backward\" times=\"{}\" />", master.repeat_count.max(2));
    }
    out.push_str("      </barline>\n");
}

fn harmony(out: &mut String, chord: &str) {
    let chord = chord.trim();
    let mut chars = chord.chars();
    let Some(root) = chars.next().map(|c| c.to_ascii_uppercase()).filter(|c| ('A'..='G').contains(c)) else { return };
    let rest = chars.as_str();
    let (alter, suffix) = match rest.chars().next() {
        Some('#') => (1, &rest[1..]),
        Some('b') => (-1, &rest[1..]),
        _ => (0, rest),
    };
    let kind = match suffix {
        "" => "major",
        "m" => "minor",
        "7" => "dominant",
        "maj7" => "major-seventh",
        "m7" => "minor-seventh",
        "5" => "power",
        s if s.starts_with("dim") => "diminished",
        s if s.starts_with("aug") => "augmented",
        s if s.starts_with("sus4") => "suspended-fourth",
        s if s.starts_with("sus2") => "suspended-second",
        _ => "other",
    };
    line!(out, "      <harmony>\n        <root>\n          <root-step>{root}</root-step>");
    if alter != 0 {
        line!(out, "          <root-alter>{alter}</root-alter>");
    }
    line!(out, "        </root>\n        <kind text=\"{}\">{kind}</kind>\n      </harmony>", esc(suffix));
}

fn dots_and_tuplet(out: &mut String, beat: &Beat) {
    for _ in 0..beat.dot_count() {
        out.push_str("        <dot />\n");
    }
    tuplet(out, beat);
}

fn tuplet(out: &mut String, beat: &Beat) {
    if let Some(t) = beat.tuplet {
        line!(out, "        <time-modification>\n          <actual-notes>{}</actual-notes>", t.enters);
        line!(out, "          <normal-notes>{}</normal-notes>\n        </time-modification>", t.times);
    }
}

/// Direction words are what readers key on; the `<sound>` attributes follow the MusicXML spec.
fn bar_direction(out: &mut String, d: BarDirection) {
    let (kind, sound) = match d {
        BarDirection::Segno => ("<segno />", "segno=\"segno\""),
        BarDirection::Coda => ("<coda />", "coda=\"coda\""),
        BarDirection::ToCoda => ("<words>To Coda</words>", "tocoda=\"coda\""),
        BarDirection::Dc => ("<words>D.C.</words>", "dacapo=\"yes\""),
        BarDirection::DcAlFine => ("<words>D.C. al Fine</words>", "dacapo=\"yes\""),
        BarDirection::Ds => ("<words>D.S.</words>", "dalsegno=\"segno\""),
        BarDirection::DsAlCoda => ("<words>D.S. al Coda</words>", "dalsegno=\"segno\""),
        BarDirection::DsAlFine => ("<words>D.S. al Fine</words>", "dalsegno=\"segno\""),
        BarDirection::Fine => ("<words>Fine</words>", "fine=\"yes\""),
    };
    line!(
        out,
        "      <direction placement=\"above\">\n        <direction-type>{kind}</direction-type>\n        <sound {sound} />\n      </direction>"
    );
}

fn bend(out: &mut String, points: &[BendPoint]) {
    let (Some(first), Some(last)) = (points.first(), points.last()) else { return };
    // The first point of largest size.
    let peak = points.iter().fold(first, |peak, p| if p.value.abs() > peak.value.abs() { p } else { peak });
    if peak.value == 0 {
        return;
    }
    line!(out, "            <bend>\n              <bend-alter>{}</bend-alter>", bend_alter(peak.value));
    if first.value != 0 && first.value.abs() >= peak.value.abs() {
        out.push_str("              <pre-bend />\n");
    }
    if last.value == 0 {
        out.push_str("              <release />\n");
    }
    out.push_str("            </bend>\n");
}

/// Semitones from hundredths of a tone, with at most two decimals and no trailing zero.
fn bend_alter(value: i32) -> String {
    let hundredths = round(f64::from(value) * 100.0 / 50.0);
    if hundredths % 100 == 0 {
        return (hundredths / 100).to_string();
    }
    let sign = if hundredths < 0 { "-" } else { "" };
    let (whole, fraction) = (hundredths.unsigned_abs() / 100, hundredths.unsigned_abs() % 100);
    if fraction % 10 == 0 { format!("{sign}{whole}.{}", fraction / 10) } else { format!("{sign}{whole}.{fraction:02}") }
}

fn harmonic_xml(harmonic: HarmonicType) -> &'static str {
    match harmonic {
        HarmonicType::Natural => "<natural />",
        HarmonicType::Artificial => "<artificial />",
        HarmonicType::Tapped => "<artificial /><tap />",
        HarmonicType::Pinch => "<artificial /><pinch />",
        HarmonicType::Semi => "<artificial /><semi />",
    }
}

fn nominal_bar_ticks(time: TimeSignature) -> i64 {
    (DIVISIONS * 4 * i64::from(time.numerator.max(1)) / i64::from(time.denominator.max(1))).max(1)
}

fn beat_ticks(beat: &Beat) -> i64 {
    let mut ticks = DIVISIONS * 4 / i64::from(beat.duration.denominator().max(1));
    ticks = match beat.dot_count() {
        2 => ticks * 7 / 4,
        1 => ticks * 3 / 2,
        _ => ticks,
    };
    if let Some(t) = beat.tuplet.filter(|t| t.enters > 0 && t.times > 0) {
        ticks = ticks * i64::from(t.times) / i64::from(t.enters);
    }
    ticks.max(1)
}

fn xml_type(duration: Duration) -> &'static str {
    match duration {
        Duration::Whole => "whole",
        Duration::Half => "half",
        Duration::Quarter => "quarter",
        Duration::Eighth => "eighth",
        Duration::Sixteenth => "16th",
        Duration::ThirtySecond => "32nd",
        Duration::SixtyFourth => "64th",
    }
}

fn dynamic_tag(dynamic: i32) -> &'static str {
    match dynamic {
        ..=23 => "ppp",
        24..=39 => "pp",
        40..=55 => "p",
        56..=71 => "mp",
        72..=87 => "mf",
        88..=103 => "f",
        104..=119 => "ff",
        _ => "fff",
    }
}

fn accidental(forced: ForcedAccidental) -> Option<&'static str> {
    match forced {
        ForcedAccidental::Sharp => Some("sharp"),
        ForcedAccidental::Flat => Some("flat"),
        ForcedAccidental::Natural => Some("natural"),
        ForcedAccidental::None => None,
    }
}

/// Step, alter and octave, spelled with the forced accidental where it can be.
fn forced_spelling(midi: i32, forced: ForcedAccidental) -> (&'static str, i32, i32) {
    let midi = midi.clamp(0, 127);
    let octave = midi / 12 - 1;
    match (forced, midi % 12) {
        (ForcedAccidental::Sharp, 0) => ("B", 1, octave - 1),
        (ForcedAccidental::Sharp, 5) => ("E", 1, octave),
        (ForcedAccidental::Flat, 4) => ("F", -1, octave),
        (ForcedAccidental::Flat, 11) => ("C", -1, octave + 1),
        (ForcedAccidental::Flat, 1) => ("D", -1, octave),
        (ForcedAccidental::Flat, 3) => ("E", -1, octave),
        (ForcedAccidental::Flat, 6) => ("G", -1, octave),
        (ForcedAccidental::Flat, 8) => ("A", -1, octave),
        (ForcedAccidental::Flat, 10) => ("B", -1, octave),
        _ => spelling(midi),
    }
}

/// Step, alter and octave, spelled with sharps.
fn spelling(midi: i32) -> (&'static str, i32, i32) {
    let midi = midi.clamp(0, 127);
    let (step, alter) = [("C", 0), ("C", 1), ("D", 0), ("D", 1), ("E", 0), ("F", 0), ("F", 1), ("G", 0), ("G", 1), ("A", 0), ("A", 1), ("B", 0)]
        [usize::try_from(midi % 12).unwrap_or(0)];
    (step, alter, midi / 12 - 1)
}
