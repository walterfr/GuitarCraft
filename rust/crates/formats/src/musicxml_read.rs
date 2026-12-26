//! MusicXML (`<score-partwise>`) and compressed `.mxl` reader.

use std::collections::{BTreeSet, HashMap};

use craft_xml::{El, Limits, Options, UnknownEntity};
use craft_zip::Archive;
use guitarcraft_model::{
    Bar, BarDirection, BarlineStyle, Beat, BeatEffects, BendPoint, Duration, ForcedAccidental, GraceNote, HarmonicType, LeftHandFinger, LyricLine,
    Marker, MasterBar, MidiChannel, Note, NoteEffects, RightHandFinger, Score, SlideType, TimeSignature, Track, Tuplet, Voice, lyric_text,
};

use crate::{Error, MAX_XML_BYTES, Result, ZIP_LIMITS, round};

const MARKER_COLOR: i32 = 0x60A5FA;
const MAX_FRET: i32 = 24;
const DEFAULT_GUITAR_STRINGS: [i32; 6] = [64, 59, 55, 50, 45, 40];
const BASS_STRINGS: [i32; 4] = [43, 38, 33, 28];
/// For parts that do not fit on a guitar or bass, such as a piano: keys 21 to 112, as for `.gp` files.
const WIDE_STRINGS: [i32; 10] = [88, 76, 67, 59, 52, 45, 40, 33, 28, 21];
const MAX_VOICES: usize = 4;

pub fn read_musicxml(bytes: &[u8]) -> Result<Score> {
    read_musicxml_counted(bytes).map(|(score, _)| score)
}

pub(crate) fn read_musicxml_counted(bytes: &[u8]) -> Result<(Score, usize)> {
    let root = parse(bytes)?;
    if root.name != "score-partwise" {
        return Err(Error::Unsupported(format!("expected <score-partwise>, got <{}>", root.name)));
    }
    let score = score_partwise(&root);
    let left_out = left_out(&root, &score);
    Ok((score, left_out))
}

/// The `<note>`s that are not rests, less the notes and grace notes of the score.
fn left_out(root: &El, score: &Score) -> usize {
    let measures = root.children("part").flat_map(|part| part.children("measure"));
    let written = measures.flat_map(|measure| measure.children("note")).filter(|note| note.child("rest").is_none()).count();
    let beats = score.tracks.iter().flat_map(|track| &track.bars).flat_map(|bar| &bar.voices).flat_map(|voice| &voice.beats);
    let kept = beats.flat_map(|beat| &beat.notes).map(|note| 1 + usize::from(note.effects.grace_note.is_some())).sum();
    written.saturating_sub(kept)
}

/// A `.mxl` archive: the rootfile named by `META-INF/container.xml`, else `score.xml` or `musicxml.xml`.
pub fn read_mxl(bytes: &[u8]) -> Result<Score> {
    read_mxl_counted(bytes).map(|(score, _)| score)
}

pub(crate) fn read_mxl_counted(bytes: &[u8]) -> Result<(Score, usize)> {
    let mut zip = Archive::open(bytes, ZIP_LIMITS)?;
    let names: Vec<String> = zip.names().map(Into::into).collect();
    let find =
        |wanted: &str| names.iter().find(|n| !n.ends_with('/') && n.replace('\\', "/").eq_ignore_ascii_case(&wanted.replace('\\', "/"))).cloned();
    let mut candidates = Vec::new();
    if let Some(name) = find("META-INF/container.xml") {
        let container = zip.read(&name, ZIP_LIMITS.max_total_bytes)?.ok_or(Error::Unsupported("unreadable container.xml".into()))?;
        let doc = parse(&container)?;
        let rootfile = doc.child("rootfiles").and_then(|el| el.child("rootfile")).or_else(|| doc.descendants().find(|el| el.name == "rootfile"));
        if let Some(path) = rootfile.and_then(|el| el.attr("full-path")).map(str::trim).filter(|p| !p.is_empty()) {
            candidates.push(path.to_owned());
            if let Some(relative) = path.strip_prefix('/') {
                candidates.push(relative.to_owned());
            }
        }
    }
    candidates.extend(["score.xml".to_owned(), "musicxml.xml".to_owned()]);
    for candidate in &candidates {
        if let Some(name) = find(candidate) {
            let entry = zip.read(&name, ZIP_LIMITS.max_total_bytes)?.ok_or(Error::Unsupported("unreadable MusicXML entry".into()))?;
            return read_musicxml_counted(&entry);
        }
    }
    Err(Error::Unsupported(format!("no MusicXML rootfile in .mxl archive (tried {})", candidates.join(", "))))
}

fn parse(bytes: &[u8]) -> Result<El> {
    let limits = Limits { max_input: MAX_XML_BYTES, max_nodes: 8_000_000, max_attrs_total: 8_000_000, ..Limits::DEFAULT };
    let options = Options { limits, unknown_entity: UnknownEntity::Literal, drop_blank_text: true, ..Options::default() };
    Ok(options.parse(bytes.strip_prefix(b"\xEF\xBB\xBF").unwrap_or(bytes))?)
}

/// The child's text, trimmed.
fn text(el: &El, child: &str) -> Option<String> {
    el.child(child).map(|c| c.text().trim().to_owned())
}

fn int(el: &El, child: &str) -> Option<i32> {
    text(el, child)?.parse().ok()
}

fn float(el: &El, child: &str) -> Option<f64> {
    text(el, child)?.parse().ok()
}

fn is_yes(el: &El, attr: &str) -> bool {
    el.attr(attr).is_some_and(|v| v.eq_ignore_ascii_case("yes"))
}

fn to_i32(n: usize) -> i32 {
    i32::try_from(n).unwrap_or(i32::MAX)
}

fn default_channel(index: usize) -> i32 {
    match to_i32(index % 15) + 1 {
        c if c >= 10 => c + 1,
        c => c,
    }
}

struct PartHeader {
    id: String,
    name: String,
    channel: i32,
    program: i32,
    volume: i32,
    balance: i32,
    is_percussion: bool,
}

struct MeasureMeta {
    time_signature: TimeSignature,
    key_signature: i32,
    is_repeat_start: bool,
    repeat_count: i32,
    alternate_ending_mask: i32,
    is_double_bar: bool,
    marker: Option<Marker>,
    initial_tempo: Option<i32>,
    directions: Vec<BarDirection>,
    is_free_time: bool,
    is_anacrusis: bool,
    barline: BarlineStyle,
}

struct ParsedPart {
    track: Track,
    midi_channel: MidiChannel,
    metas: Vec<MeasureMeta>,
}

struct PartState {
    divisions: i64,
    time_signature: TimeSignature,
    is_free_time: bool,
    key_signature: i32,
    strings: Vec<i32>,
    has_explicit_tuning: bool,
    /// The strings of a part that does not tell its own.
    default_strings: &'static [i32],
    /// Whether a note names its string or fret.
    has_tab: bool,
    /// Whether a note does not fit on the strings at its own pitch.
    has_misfit: bool,
    capo: i32,
    is_percussion: bool,
    transpose: i32,
    current_dynamic: i32,
    active_ending_mask: i32,
    last_used_string: Option<i32>,
    staves: i32,
    grand_staff: bool,
    has_multi_staff_notes: bool,
    /// Alter written earlier in the current measure, by step + octave.
    measure_alters: HashMap<String, i32>,
}

fn score_partwise(root: &El) -> Score {
    let work_title = root.child("work").and_then(|w| text(w, "work-title")).unwrap_or_default();
    let movement_title = text(root, "movement-title").unwrap_or_default();
    let identification = root.child("identification");
    let (mut artist, mut words, mut music, mut tab_author) = (String::new(), String::new(), String::new(), String::new());
    for creator in identification.into_iter().flat_map(|el| el.children("creator")) {
        let value = creator.text().trim().to_owned();
        if value.is_empty() {
            continue;
        }
        let slot = match creator.attr("type").unwrap_or_default().trim().to_lowercase().as_str() {
            "composer" => &mut music,
            "lyricist" => &mut words,
            "arranger" => &mut tab_author,
            "artist" | "performer" => &mut artist,
            _ => continue,
        };
        if slot.is_empty() {
            *slot = value;
        }
    }

    let headers = part_list(root.child("part-list"));
    let parts: Vec<ParsedPart> = root
        .children("part")
        .enumerate()
        .map(|(i, part)| {
            let id = part.attr("id").unwrap_or_default();
            let fallback = PartHeader {
                id: if id.is_empty() { format!("P{}", i + 1) } else { id.to_owned() },
                name: format!("Track {}", i + 1),
                channel: default_channel(i),
                program: 25,
                volume: 100,
                balance: 64,
                is_percussion: false,
            };
            // A repeated id: the last part-list entry wins.
            let header = headers.iter().rev().find(|h| h.id == id).or_else(|| headers.get(i)).unwrap_or(&fallback);
            parse_part(i, part, header)
        })
        .collect();

    let measure_count = parts.iter().map(|p| p.metas.len()).max().unwrap_or(0);
    let mut detected_tempo = None;
    let master_bars = (0..measure_count).map(|i| master_bar(i, &parts, &mut detected_tempo)).collect();
    let midi_channels = parts.iter().map(|p| p.midi_channel).collect();
    let tracks = parts
        .into_iter()
        .map(|p| {
            let mut track = p.track;
            for i in track.bars.len()..measure_count {
                track.bars.push(Bar { master_bar_index: to_i32(i), voices: Vec::new() });
            }
            track
        })
        .collect();

    Score {
        subtitle: if work_title.is_empty() { String::new() } else { movement_title.clone() },
        title: if work_title.is_empty() { movement_title } else { work_title },
        artist,
        words,
        music,
        copyright: identification.and_then(|el| text(el, "rights")).unwrap_or_default(),
        tab_author,
        tempo: detected_tempo.unwrap_or(120).clamp(20, 400),
        master_bars,
        tracks,
        midi_channels,
        ..Score::default()
    }
}

/// One master bar from the measure of that number in every part: the first part gives time and key.
fn master_bar(i: usize, parts: &[ParsedPart], detected_tempo: &mut Option<i32>) -> MasterBar {
    let mut bar = MasterBar { index: to_i32(i), ..MasterBar::default() };
    let mut first = true;
    for meta in parts.iter().filter_map(|p| p.metas.get(i)) {
        if first {
            bar.time_signature = meta.time_signature;
            bar.key_signature = meta.key_signature;
            first = false;
        }
        bar.is_repeat_start |= meta.is_repeat_start;
        bar.repeat_count = bar.repeat_count.max(meta.repeat_count);
        bar.alternate_ending_mask |= meta.alternate_ending_mask;
        bar.is_double_bar |= meta.is_double_bar;
        bar.is_free_time |= meta.is_free_time;
        bar.is_anacrusis |= meta.is_anacrusis;
        if bar.barline == BarlineStyle::Normal {
            bar.barline = meta.barline;
        }
        meta.directions.iter().for_each(|&d| bar.add_direction(d));
        if bar.marker.is_none() {
            bar.marker.clone_from(&meta.marker);
        }
        if detected_tempo.is_none() {
            *detected_tempo = meta.initial_tempo;
        }
    }
    bar
}

fn part_list(part_list: Option<&El>) -> Vec<PartHeader> {
    let mut out = Vec::new();
    for (i, part) in part_list.into_iter().flat_map(|el| el.children("score-part")).enumerate() {
        let name = [text(part, "part-name"), text(part, "part-abbreviation")]
            .into_iter()
            .flatten()
            .find(|s| !s.is_empty())
            .unwrap_or_else(|| format!("Track {}", i + 1));
        let midi = part.child("midi-instrument");
        let midi_channel = midi.and_then(|m| int(m, "midi-channel"));
        let is_percussion = midi_channel == Some(10) || midi.and_then(|m| m.child("midi-unpitched")).is_some();
        out.push(PartHeader {
            id: part.attr("id").unwrap_or_default().to_owned(),
            name,
            channel: midi_channel.map_or_else(|| if is_percussion { 10 } else { default_channel(i) }, |c| c.clamp(1, 16)),
            program: midi.and_then(|m| int(m, "midi-program")).map_or(25, |p| p.saturating_sub(1).clamp(0, 127)),
            volume: midi.and_then(|m| float(m, "volume")).map_or(100, |v| round(v * 127.0 / 100.0).clamp(0, 127)),
            balance: midi.and_then(|m| float(m, "pan")).map_or(64, |p| round(64.0 + p * 63.0 / 90.0).clamp(0, 127)),
            is_percussion,
        });
    }
    out
}

/// A part without a tuning or tab gets the first of our tunings that takes all its notes at their pitch.
fn parse_part(index: usize, part: &El, header: &PartHeader) -> ParsedPart {
    for strings in [&DEFAULT_GUITAR_STRINGS[..], &BASS_STRINGS] {
        let (parsed, fits) = parse_part_on(index, part, header, strings);
        if fits {
            return parsed;
        }
    }
    parse_part_on(index, part, header, &WIDE_STRINGS).0
}

/// The part, and whether the default strings fit it (or do not matter).
fn parse_part_on(index: usize, part: &El, header: &PartHeader, default_strings: &'static [i32]) -> (ParsedPart, bool) {
    let mut state = PartState {
        divisions: 1,
        time_signature: TimeSignature { numerator: 4, denominator: 4 },
        is_free_time: false,
        key_signature: 0,
        strings: Vec::new(),
        has_explicit_tuning: false,
        default_strings,
        has_tab: false,
        has_misfit: false,
        capo: 0,
        is_percussion: header.is_percussion,
        transpose: 0,
        current_dynamic: 95,
        active_ending_mask: 0,
        last_used_string: None,
        staves: 1,
        grand_staff: false,
        has_multi_staff_notes: false,
        measure_alters: HashMap::new(),
    };
    let measures: Vec<&El> = part.children("measure").collect();
    let (bars, metas) = measures.iter().enumerate().map(|(i, m)| MeasureReader::new(&mut state).read(i, m)).unzip();
    let strings = if state.has_explicit_tuning {
        state.strings.clone()
    } else if state.is_percussion {
        Vec::new()
    } else {
        default_strings.to_vec()
    };
    let fits = !state.has_misfit || state.has_tab || state.has_explicit_tuning || state.is_percussion;
    let parsed = ParsedPart {
        track: Track {
            index: to_i32(index),
            name: header.name.clone(),
            is_percussion: state.is_percussion,
            strings,
            capo: state.capo,
            channel: if state.is_percussion { 10 } else { header.channel },
            bars,
            lyrics: lyrics(&measures),
            grand_staff: state.grand_staff,
            ..Track::default()
        },
        midi_channel: MidiChannel {
            instrument: if state.is_percussion { 0 } else { header.program },
            volume: header.volume,
            balance: header.balance,
            chorus: 0,
            reverb: 0,
            phaser: 0,
            tremolo: 0,
        },
        metas,
    };
    (parsed, fits)
}

/// One line per `<lyric number>`, from the bar of its first syllable; `begin`/`middle` syllables join with '-'.
/// A note of the first voice without the lyric is a beat to skip.
fn lyrics(measures: &[&El]) -> Vec<LyricLine> {
    let mut lines: Vec<(String, usize, Vec<String>)> = Vec::new();
    let voice_of = |note: &El| (text(note, "staff"), text(note, "voice"));
    for (i, measure) in measures.iter().enumerate() {
        let voice = measure.child("note").map(voice_of);
        let mut beats = 0;
        for note in measure.children("note") {
            let mut sung = Vec::new();
            for lyric in note.children("lyric") {
                let syllable = text(lyric, "text").unwrap_or_default();
                if syllable.is_empty() {
                    continue;
                }
                let number = lyric.attr("number").unwrap_or("1");
                let at = lines.iter().position(|(n, ..)| n == number).unwrap_or_else(|| {
                    lines.push((number.to_owned(), i, vec![String::new(); beats]));
                    lines.len() - 1
                });
                let joined = matches!(text(lyric, "syllabic").as_deref(), Some("begin" | "middle"));
                lines[at].2.push(if joined { syllable + "-" } else { syllable });
                sung.push(at);
            }
            if Some(voice_of(note)) != voice || ["chord", "grace", "rest"].into_iter().any(|name| note.child(name).is_some()) {
                continue;
            }
            for (_, (.., line)) in lines.iter_mut().enumerate().filter(|(at, _)| !sung.contains(at)) {
                line.push(String::new());
            }
            beats += 1;
        }
    }
    lines.sort_by_key(|(n, ..)| n.parse::<i32>().unwrap_or(i32::MAX));
    let text = |line: Vec<String>| lyric_text(&line.iter().map(String::as_str).collect::<Vec<_>>());
    lines.into_iter().map(|(_, start, line)| LyricLine { start_bar: to_i32(start), text: text(line) }).collect()
}

struct VoiceAcc {
    key: String,
    beats: Vec<Beat>,
    end_tick: i64,
}

type BeatKey = (String, usize);

struct MeasureReader<'s> {
    state: &'s mut PartState,
    is_repeat_start: bool,
    repeat_count: i32,
    is_double_bar: bool,
    barline: BarlineStyle,
    ending_mask: i32,
    ending_stopped: bool,
    marker: Option<Marker>,
    first_tempo: Option<i32>,
    pending_text: Option<String>,
    pending_chord: Option<String>,
    directions: Vec<BarDirection>,
    pending_graces: Vec<(i32, GraceNote)>,
    beat_graces: Vec<(BeatKey, Vec<(i32, GraceNote)>)>,
    tick: i64,
    voices: Vec<VoiceAcc>,
    last_voice: String,
    last_staff: i32,
    last_acc: Option<String>,
    used_strings: HashMap<BeatKey, Vec<i32>>,
}

impl<'s> MeasureReader<'s> {
    fn new(state: &'s mut PartState) -> Self {
        let ending_mask = state.active_ending_mask;
        Self {
            state,
            is_repeat_start: false,
            repeat_count: 0,
            is_double_bar: false,
            barline: BarlineStyle::Normal,
            ending_mask,
            ending_stopped: false,
            marker: None,
            first_tempo: None,
            pending_text: None,
            pending_chord: None,
            directions: Vec::new(),
            pending_graces: Vec::new(),
            beat_graces: Vec::new(),
            tick: 0,
            voices: Vec::new(),
            last_voice: "1".into(),
            last_staff: 1,
            last_acc: None,
            used_strings: HashMap::new(),
        }
    }

    fn read(mut self, index: usize, measure: &El) -> (Bar, MeasureMeta) {
        self.state.measure_alters.clear();
        if measure.children("note").any(|n| int(n, "staff").unwrap_or(1) > 1) {
            self.state.has_multi_staff_notes = true;
        }
        for child in measure.elements() {
            match child.name.as_str() {
                "attributes" => attributes(child, self.state),
                "direction" => self.direction(child),
                "harmony" => {
                    if let Some(chord) = harmony(child) {
                        self.pending_chord = Some(chord);
                    }
                }
                "barline" => self.barline(child),
                "backup" => {
                    self.tick = (self.tick - i64::from(int(child, "duration").unwrap_or(0))).max(0);
                    self.last_acc = None;
                }
                "forward" => {
                    self.tick += i64::from(int(child, "duration").unwrap_or(0).max(0));
                    self.last_acc = None;
                }
                "note" if child.child("grace").is_some() => self.grace(child),
                "note" => self.note(child),
                _ => {}
            }
        }
        self.finish(index, measure)
    }

    fn multi_staff(&self) -> bool {
        self.state.staves >= 2 || self.state.has_multi_staff_notes
    }

    fn direction(&mut self, el: &El) {
        let d = direction(el, self.state);
        if self.first_tempo.is_none() {
            self.first_tempo = d.tempo;
        }
        if self.marker.is_none() {
            self.marker = d.rehearsal.map(|title| Marker { title, color_rgb: MARKER_COLOR });
        }
        if let Some(direction) = d.bar_direction.filter(|d| !self.directions.contains(d)) {
            self.directions.push(direction);
        }
        if d.words.is_some() {
            self.pending_text = d.words;
        }
    }

    fn barline(&mut self, el: &El) {
        let location = el.attr("location").unwrap_or_default().to_lowercase();
        let repeat = el.child("repeat");
        if let Some(repeat) = repeat {
            match repeat.attr("direction").unwrap_or_default().to_lowercase().as_str() {
                "forward" => self.is_repeat_start = true,
                "backward" => self.repeat_count = repeat.attr("times").and_then(|t| t.parse::<i32>().ok()).map_or(2, |t| t.max(2)),
                _ => {}
            }
        }
        if location != "left" {
            match text(el, "bar-style").map(|s| s.to_lowercase()).as_deref() {
                Some("light-light") => self.is_double_bar = true,
                Some("light-heavy") if repeat.is_none() => self.barline = BarlineStyle::Final,
                Some("dashed") => self.barline = BarlineStyle::Dashed,
                Some("none") => self.barline = BarlineStyle::Invisible,
                _ => {}
            }
        }
        if let Some(ending) = el.child("ending") {
            let mask = ending_mask(ending.attr("number"));
            match ending.attr("type").unwrap_or_default().to_lowercase().as_str() {
                "start" => {
                    self.ending_mask |= mask;
                    self.state.active_ending_mask = self.ending_mask;
                }
                "stop" | "discontinue" => {
                    self.ending_mask |= mask;
                    self.ending_stopped = true;
                }
                _ => {}
            }
        }
    }

    /// Grace notes wait for the next principal beat; they are attached at the end of the measure.
    fn grace(&mut self, el: &El) {
        let duration = xml_type(el).unwrap_or(Duration::ThirtySecond);
        let note = note(el, self.state, self.state.current_dynamic, &[]);
        if self.state.is_percussion {
            return;
        }
        let notations = el.child("notations");
        let slide = |name| has_start_or_unspecified(notations.into_iter().flat_map(|n| n.children(name)));
        let on_beat = !el.child("grace").and_then(|g| g.attr("slash")).is_some_and(|s| s.eq_ignore_ascii_case("yes"));
        self.pending_graces.push((
            note.string,
            GraceNote {
                fret: note.fret,
                duration,
                on_beat,
                is_slide: slide("slide") || slide("glissando"),
                is_hopo: note.effects.hammer_on_pull_off,
            },
        ));
    }

    fn voice_index(&mut self, key: &str) -> usize {
        match self.voices.iter().position(|v| v.key == key) {
            Some(at) => at,
            None => {
                self.voices.push(VoiceAcc { key: key.to_owned(), beats: Vec::new(), end_tick: 0 });
                self.voices.len() - 1
            }
        }
    }

    fn note(&mut self, el: &El) {
        let is_chord = el.child("chord").is_some();
        let voice = text(el, "voice").filter(|v| !v.is_empty()).unwrap_or_else(|| self.last_voice.clone());
        self.last_voice.clone_from(&voice);
        let staff = int(el, "staff").unwrap_or(if is_chord { self.last_staff } else { 1 });
        if !is_chord {
            self.last_staff = staff;
        }
        let acc_key = if self.multi_staff() { format!("{staff}:{voice}") } else { voice };
        let key = match &self.last_acc {
            Some(last) if is_chord && self.voices.iter().any(|v| &v.key == last && !v.beats.is_empty()) => last.clone(),
            _ => acc_key,
        };
        let v = self.voice_index(&key);
        let is_rest = el.child("rest").is_some();
        let notations = el.child("notations");

        if is_chord && !self.voices[v].beats.is_empty() {
            if is_rest {
                return;
            }
            let at = self.voices[v].beats.len() - 1;
            let prev = &self.voices[v].beats[at];
            let used = self.used_strings.entry((key, at)).or_insert_with(|| prev.notes.iter().map(|n| n.string).collect());
            let added = note(el, self.state, prev.dynamic, used);
            used.push(added.string);
            let beat = &mut self.voices[v].beats[at];
            beat.is_rest = false;
            beat.notes.push(added);
            beat.effects.arpeggio |= notations.and_then(|n| n.child("arpeggiate")).is_some();
            return;
        }

        if self.tick > self.voices[v].end_tick {
            let gap = self.tick - self.voices[v].end_tick;
            self.voices[v].beats.extend(gap_rests(gap, self.state.divisions));
            self.voices[v].end_tick = self.tick;
        }
        let duration_ticks = i64::from(int(el, "duration").unwrap_or(0));
        let tuplet = tuplet(el.child("time-modification"));
        let dots = el.children("dot").count();
        let measure_rest = el.child("rest").is_some_and(|r| is_yes(r, "measure"));
        let inferred = || infer_duration(duration_ticks, self.state.divisions, tuplet, self.state.time_signature, measure_rest);
        let (duration, dotted) = match el.child("type") {
            Some(_) => (xml_type(el).unwrap_or_else(|| inferred().0), dots >= 1),
            None => {
                let (d, dot) = inferred();
                (d, dots >= 1 || dot)
            }
        };
        let dynamic = notations.and_then(|n| dynamics(n.child("dynamics"))).unwrap_or(self.state.current_dynamic);
        let at = self.voices[v].beats.len();
        let notes = if is_rest {
            Vec::new()
        } else {
            let n = note(el, self.state, dynamic, &[]);
            self.used_strings.insert((key.clone(), at), vec![n.string]);
            vec![n]
        };
        let beat = Beat {
            duration,
            is_dotted: dotted && dots < 2,
            is_double_dotted: dots >= 2,
            tuplet,
            is_rest: is_rest || notes.is_empty(),
            text: self.pending_text.take(),
            chord_name: self.pending_chord.take(),
            dynamic,
            notes,
            effects: BeatEffects { arpeggio: notations.and_then(|n| n.child("arpeggiate")).is_some(), ..BeatEffects::default() },
            ..Beat::default()
        };
        if !self.pending_graces.is_empty() {
            self.beat_graces.push(((key.clone(), at), std::mem::take(&mut self.pending_graces)));
        }
        self.voices[v].beats.push(beat);
        self.last_acc = Some(key);
        self.tick += duration_ticks;
        self.voices[v].end_tick = self.tick;
    }

    fn finish(mut self, index: usize, measure: &El) -> (Bar, MeasureMeta) {
        // Graces go to the note on their string, else the first note; a rest drops them.
        for ((key, at), graces) in std::mem::take(&mut self.beat_graces) {
            let Some(beat) = self.voices.iter_mut().find(|v| v.key == key).and_then(|v| v.beats.get_mut(at)) else { continue };
            if beat.notes.is_empty() {
                continue;
            }
            for (string, grace) in graces {
                let n = beat.notes.iter().position(|n| n.string == string).unwrap_or(0);
                beat.notes[n].effects.grace_note = Some(grace);
            }
        }
        if self.ending_stopped {
            self.state.active_ending_mask = 0;
        }
        let number = |s: &str| s.parse::<i32>().unwrap_or(i32::MAX);
        if self.multi_staff() {
            self.voices.sort_by(|a, b| {
                let parts = |k: &str| {
                    let (staff, voice) = k.split_once(':').unwrap_or((k, ""));
                    (number(staff), number(voice))
                };
                parts(&a.key).cmp(&parts(&b.key)).then_with(|| a.key.cmp(&b.key))
            });
        } else {
            self.voices.sort_by(|a, b| number(&a.key).cmp(&number(&b.key)).then_with(|| a.key.cmp(&b.key)));
        }
        let voices = self.voices.into_iter().take(MAX_VOICES).map(|v| Voice { beats: v.beats }).collect();
        let meta = MeasureMeta {
            time_signature: self.state.time_signature,
            key_signature: self.state.key_signature,
            is_repeat_start: self.is_repeat_start,
            repeat_count: self.repeat_count,
            alternate_ending_mask: self.ending_mask,
            is_double_bar: self.is_double_bar,
            marker: self.marker,
            initial_tempo: self.first_tempo,
            directions: self.directions,
            is_free_time: self.state.is_free_time,
            is_anacrusis: index == 0 && measure.attr("implicit").is_some_and(|v| v.to_lowercase() == "yes"),
            barline: self.barline,
        };
        (Bar { master_bar_index: to_i32(index), voices }, meta)
    }
}

fn attributes(el: &El, state: &mut PartState) {
    if let Some(d) = int(el, "divisions").filter(|d| *d > 0) {
        state.divisions = i64::from(d);
    }
    if let Some(fifths) = el.child("key").and_then(|k| int(k, "fifths")) {
        state.key_signature = fifths;
    }
    if let Some(time) = el.child("time") {
        state.is_free_time = time.child("senza-misura").is_some();
        if let (Some(numerator), Some(denominator)) = (int(time, "beats"), int(time, "beat-type"))
            && numerator > 0
            && denominator > 0
        {
            state.time_signature = TimeSignature { numerator, denominator };
        }
    }
    if let Some(staves) = int(el, "staves").filter(|s| *s > 0) {
        state.staves = staves;
        state.grand_staff |= staves >= 2;
    }
    let (mut clef1, mut clef2) = (None, None);
    for clef in el.children("clef") {
        let sign = text(clef, "sign").map(|s| s.to_lowercase());
        if sign.as_deref() == Some("percussion") {
            state.is_percussion = true;
        }
        match clef.attr("number").map(str::trim) {
            Some("1") => clef1 = sign,
            Some("2") => clef2 = sign,
            _ => {}
        }
    }
    if clef1.as_deref() == Some("g") && clef2.as_deref() == Some("f") {
        state.grand_staff = true;
        state.staves = state.staves.max(2);
    }
    if let Some(details) = el.child("staff-details") {
        if let Some(capo) = int(details, "capo") {
            state.capo = capo.max(0);
        }
        let mut tuning: Vec<(i32, i32)> = details
            .children("staff-tuning")
            .filter_map(|st| {
                let line = st.attr("line")?.trim().parse().ok()?;
                let alter = float(st, "tuning-alter").map_or(0, round);
                let midi = pitch_to_midi(&text(st, "tuning-step")?, alter, int(st, "tuning-octave")?)?;
                Some((line, midi))
            })
            .collect();
        if !tuning.is_empty() {
            // Line 1 is the lowest string; the model holds strings high to low.
            tuning.sort_by_key(|(line, _)| std::cmp::Reverse(*line));
            state.strings = tuning.into_iter().map(|(_, midi)| midi).collect();
            state.has_explicit_tuning = true;
        }
    }
    if let Some(capo) = int(el, "capo") {
        state.capo = capo.max(0);
    }
    if let Some(transpose) = el.child("transpose") {
        state.transpose = int(transpose, "chromatic").unwrap_or(0).saturating_add(int(transpose, "octave-change").unwrap_or(0).saturating_mul(12));
    }
}

#[derive(Default)]
struct Direction {
    tempo: Option<i32>,
    rehearsal: Option<String>,
    words: Option<String>,
    bar_direction: Option<BarDirection>,
}

fn words_direction(text: &str) -> Option<BarDirection> {
    Some(match text.split_whitespace().collect::<Vec<_>>().join(" ").to_lowercase().as_str() {
        "to coda" => BarDirection::ToCoda,
        "d.c." | "da capo" => BarDirection::Dc,
        "d.c. al fine" | "da capo al fine" => BarDirection::DcAlFine,
        "d.c. al coda" | "da capo al coda" => BarDirection::DcAlCoda,
        "d.s." | "dal segno" => BarDirection::Ds,
        "d.s. al coda" | "dal segno al coda" => BarDirection::DsAlCoda,
        "d.s. al fine" | "dal segno al fine" => BarDirection::DsAlFine,
        "fine" => BarDirection::Fine,
        _ => return None,
    })
}

fn direction(el: &El, state: &mut PartState) -> Direction {
    let sound = el.child("sound");
    let mut d =
        Direction { tempo: sound.and_then(|s| s.attr("tempo")).and_then(|t| t.trim().parse::<f64>().ok()).map(round), ..Direction::default() };
    for dt in el.children("direction-type") {
        let metronome = dt.child("metronome");
        if let Some(m) = metronome
            && d.tempo.is_none()
            && let Some(per_minute) = float(m, "per-minute").filter(|p| *p > 0.0)
        {
            let unit = match text(m, "beat-unit").map(|u| u.to_lowercase()).as_deref() {
                Some("whole") => 4.0,
                Some("half") => 2.0,
                Some("eighth") => 0.5,
                Some("16th") => 0.25,
                _ => 1.0,
            };
            let dot = if m.child("beat-unit-dot").is_some() { 1.5 } else { 1.0 };
            d.tempo = Some(round(per_minute * unit * dot).clamp(20, 400));
        }
        if d.rehearsal.is_none() {
            d.rehearsal = text(dt, "rehearsal").filter(|r| !r.is_empty());
        }
        if let Some(words) = text(dt, "words").filter(|w| !w.is_empty())
            && d.words.is_none()
            && metronome.is_none()
        {
            match words_direction(&words) {
                Some(mapped) => d.bar_direction = d.bar_direction.or(Some(mapped)),
                None => d.words = Some(words),
            }
        }
        if d.bar_direction.is_none() {
            d.bar_direction = if dt.child("segno").is_some() {
                Some(BarDirection::Segno)
            } else if dt.child("coda").is_some() {
                Some(BarDirection::Coda)
            } else {
                None
            };
        }
        if let Some(dynamic) = dynamics(dt.child("dynamics")) {
            state.current_dynamic = dynamic;
        }
    }
    if d.bar_direction.is_none()
        && let Some(sound) = sound
    {
        let has = |name| sound.attr(name).is_some();
        d.bar_direction = match () {
            () if has("tocoda") => Some(BarDirection::ToCoda),
            () if is_yes(sound, "dacapo") => Some(BarDirection::Dc),
            () if has("dalsegno") => Some(BarDirection::Ds),
            () if has("fine") => Some(BarDirection::Fine),
            () if has("segno") => Some(BarDirection::Segno),
            () if has("coda") => Some(BarDirection::Coda),
            () => None,
        };
    }
    d
}

fn harmony(el: &El) -> Option<String> {
    let root = el.child("root")?;
    let step = text(root, "root-step").filter(|s| !s.is_empty())?;
    let alter = int(root, "root-alter").unwrap_or(0);
    let accidental = if alter > 0 { "#".repeat(alter.unsigned_abs() as usize) } else { "b".repeat(alter.unsigned_abs() as usize) };
    let kind = el.child("kind");
    let suffix = match kind.and_then(|k| k.attr("text")) {
        Some(written) => written.to_owned(),
        None => {
            let name = kind.map(|k| k.text().trim().to_owned()).unwrap_or_default();
            match name.to_lowercase().as_str() {
                "" | "major" => String::new(),
                "minor" => "m".into(),
                "dominant" => "7".into(),
                "major-seventh" => "maj7".into(),
                "minor-seventh" => "m7".into(),
                "diminished" => "dim".into(),
                "augmented" => "aug".into(),
                "suspended-fourth" => "sus4".into(),
                "suspended-second" => "sus2".into(),
                "power" => "5".into(),
                _ => name,
            }
        }
    };
    Some(format!("{step}{accidental}{suffix}"))
}

fn note(el: &El, state: &mut PartState, dynamic: i32, used_strings: &[i32]) -> Note {
    let notations = el.child("notations");
    let child = |name| notations.and_then(|n| n.child(name));
    let (technical, articulations, ornaments) = (child("technical"), child("articulations"), child("ornaments"));
    let tech_has = |name| technical.and_then(|t| t.child(name)).is_some();
    let art_has = |name| articulations.and_then(|a| a.child(name)).is_some();
    let both = |name| notations.into_iter().chain(technical).flat_map(move |el| el.children(name));

    let strings = if !state.strings.is_empty() {
        state.strings.clone()
    } else if state.is_percussion {
        Vec::new()
    } else {
        state.default_strings.to_vec()
    };
    let pitch = el.child("pitch");
    let sounding = if let Some(p) = pitch {
        let alter = float(p, "alter").map_or(0, round);
        text(p, "step")
            .zip(int(p, "octave"))
            .and_then(|(step, octave)| pitch_to_midi(&step, alter, octave))
            .map(|m| m.saturating_add(state.transpose))
    } else if let Some(u) = el.child("unpitched") {
        text(u, "display-step").zip(int(u, "display-octave")).and_then(|(step, octave)| pitch_to_midi(&step, 0, octave))
    } else {
        None
    };
    let forced_accidental = forced_accidental(el, pitch, state);
    let place =
        Placement { strings: &strings, capo: state.capo, is_percussion: state.is_percussion, used: used_strings, last: state.last_used_string };
    let (tab_string, tab_fret) = (technical.and_then(|t| int(t, "string")), technical.and_then(|t| int(t, "fret")));
    let (string, fret) = place.resolve(tab_string, tab_fret, sounding);
    state.has_tab |= tab_string.is_some() || tab_fret.is_some();
    let open = usize::try_from(string - 1).ok().and_then(|i| strings.get(i));
    state.has_misfit |= open.zip(sounding).is_some_and(|(open, sounding)| open.saturating_add(state.capo).saturating_add(fret) != sounding);
    state.last_used_string = Some(string);

    let stop = |t: &El| t.attr("type").is_some_and(|v| v.eq_ignore_ascii_case("stop"));
    let is_tied = el.children("tie").any(stop) || notations.into_iter().flat_map(|n| n.children("tied")).any(stop);
    let notehead = el.child("notehead");
    let finger = |name| technical.and_then(|t| text(t, name));
    let mut slide_types = BTreeSet::new();
    if has_start_or_unspecified(both("slide")) {
        slide_types.insert(SlideType::Shift);
    }
    if has_start_or_unspecified(both("glissando")) {
        slide_types.insert(SlideType::Legato);
    }
    Note {
        string,
        fret,
        is_tied,
        is_dead: notehead.is_some_and(|h| h.text().trim().to_lowercase() == "x") || tech_has("dead-note") || el.child("dead-note").is_some(),
        is_ghost: notehead.is_some_and(|h| is_yes(h, "parenthesis")) || el.child("ghost").is_some(),
        dynamic,
        effects: NoteEffects {
            bend_points: bend(technical.and_then(|t| t.child("bend"))),
            slide_types,
            harmonic: technical.and_then(|t| t.child("harmonic")).map(harmonic),
            vibrato: ornaments.and_then(|o| o.child("wavy-line")).is_some() || child("vibrato").is_some(),
            palm_mute: tech_has("palm-mute") || art_has("palm-mute"),
            let_ring: tech_has("let-ring"),
            hammer_on_pull_off: has_start_or_unspecified(technical.into_iter().flat_map(|t| t.children("hammer-on").chain(t.children("pull-off")))),
            staccato: art_has("staccato") || art_has("spiccato") || art_has("staccatissimo"),
            accent: art_has("accent"),
            heavy_accent: art_has("strong-accent"),
            left_finger: finger("fingering").and_then(|f| LeftHandFinger::ALL.into_iter().find(|h| h.symbol().eq_ignore_ascii_case(&f))),
            right_finger: finger("pluck").and_then(|f| RightHandFinger::ALL.into_iter().find(|h| h.symbol().eq_ignore_ascii_case(&f))),
            ..NoteEffects::default()
        },
        forced_accidental,
    }
}

/// A written accidental is forced only when the key signature and earlier accidentals of the same step and octave in the
/// measure do not imply it, or when it is marked cautionary, editorial or in parentheses. The note's alter always counts
/// for the rest of the measure.
fn forced_accidental(el: &El, pitch: Option<&El>, state: &mut PartState) -> ForcedAccidental {
    let Some(pitch) = pitch else { return ForcedAccidental::None };
    let (Some(step), Some(octave)) = (text(pitch, "step"), text(pitch, "octave")) else { return ForcedAccidental::None };
    let alter = float(pitch, "alter").map_or(0, round);
    let key = format!("{step}{octave}");
    let implied = state.measure_alters.get(&key).copied().unwrap_or_else(|| key_alter(&step, state.key_signature));
    state.measure_alters.insert(key, alter);
    let Some(accidental) = el.child("accidental") else { return ForcedAccidental::None };
    let (forced, written) = match accidental.text().trim() {
        "sharp" => (ForcedAccidental::Sharp, 1),
        "flat" => (ForcedAccidental::Flat, -1),
        "natural" => (ForcedAccidental::Natural, 0),
        _ => return ForcedAccidental::None,
    };
    let deliberate = ["cautionary", "editorial", "parentheses"].iter().any(|a| is_yes(accidental, a));
    if deliberate || written != implied { forced } else { ForcedAccidental::None }
}

fn key_alter(step: &str, fifths: i32) -> i32 {
    let Some(i) = "FCGDAEB".find(step).map(to_i32) else { return 0 };
    match fifths {
        f if f > 0 && i < f => 1,
        f if f < 0 && 6 - i < -f => -1,
        _ => 0,
    }
}

struct Placement<'a> {
    strings: &'a [i32],
    capo: i32,
    is_percussion: bool,
    used: &'a [i32],
    last: Option<i32>,
}

impl Placement<'_> {
    fn open(&self, string: i32) -> i32 {
        usize::try_from(string - 1).ok().and_then(|i| self.strings.get(i)).map_or(0, |p| p + self.capo)
    }

    fn count(&self) -> i32 {
        to_i32(self.strings.len())
    }

    /// String and fret: the written ones, else a free string that sounds the pitch at the lowest fret.
    fn resolve(&self, string: Option<i32>, fret: Option<i32>, sounding: Option<i32>) -> (i32, i32) {
        if let (Some(s), Some(f)) = (string, fret) {
            let s = if self.strings.is_empty() { s.max(1) } else { s.clamp(1, self.count()) };
            return (s, f.max(0));
        }
        if self.is_percussion {
            return (string.map_or(1, |s| s.max(1)), fret.or(sounding.map(|m| m.clamp(0, 127))).unwrap_or(36));
        }
        if self.strings.is_empty() {
            return (string.map_or(1, |s| s.max(1)), fret.unwrap_or(0));
        }
        if let (Some(s), Some(midi)) = (string, sounding) {
            let s = s.clamp(1, self.count());
            let computed = midi - self.open(s);
            if (0..=MAX_FRET).contains(&computed) {
                return (s, computed);
            }
        }
        if let (Some(f), Some(midi)) = (fret, sounding)
            && let Some(s) = (1..=self.count()).find(|s| !self.used.contains(s) && self.open(*s) + f == midi)
        {
            return (s, f);
        }
        let Some(midi) = sounding else { return (string.map_or(1, |s| s.clamp(1, self.count())), fret.unwrap_or(0)) };
        let candidates = |target: i32| -> Vec<(i32, i32)> {
            (1..=self.count())
                .filter(|s| !self.used.contains(s))
                .map(|s| (s, target - self.open(s)))
                .filter(|(_, f)| (0..=MAX_FRET).contains(f))
                .collect()
        };
        // Written pitch without <transpose>, or out of range: try other octaves.
        let found = [0, -12, 12, -24, 24].into_iter().map(|shift| candidates(midi + shift)).find(|c| !c.is_empty());
        if let Some(found) = found {
            let distance = |s: i32| self.last.map_or(s, |last| (s - last).abs());
            return found.into_iter().min_by_key(|&(s, f)| (f, distance(s))).unwrap_or((1, 0));
        }
        let mut free: Vec<i32> = (1..=self.count()).filter(|s| !self.used.contains(s)).collect();
        if free.is_empty() {
            free = (1..=self.count()).collect();
        }
        let best = free.into_iter().min_by_key(|s| (midi - self.open(*s)).abs()).unwrap_or(1);
        (best, (midi - self.open(best)).clamp(0, MAX_FRET))
    }
}

fn bend(el: Option<&El>) -> Vec<BendPoint> {
    let Some(el) = el else { return Vec::new() };
    let Some(alter) = float(el, "bend-alter") else { return Vec::new() };
    let value = round(alter * 50.0);
    if value == 0 {
        return Vec::new();
    }
    let point = |position, value| BendPoint { position, value, vibrato: false };
    match (el.child("pre-bend").is_some(), el.child("release").is_some()) {
        (true, true) => vec![point(0, value), point(50, value), point(100, 0)],
        (true, false) => vec![point(0, value), point(100, value)],
        (false, true) => vec![point(0, 0), point(40, value), point(80, 0), point(100, 0)],
        (false, false) => vec![point(0, 0), point(50, value), point(100, value)],
    }
}

fn harmonic(el: &El) -> HarmonicType {
    let text = el.text().trim().to_lowercase();
    let is = |name: &str| el.child(name).is_some() || text == name;
    match () {
        () if is("tap") => HarmonicType::Tapped,
        () if is("pinch") => HarmonicType::Pinch,
        () if is("semi") => HarmonicType::Semi,
        () if is("artificial") => HarmonicType::Artificial,
        () => HarmonicType::Natural,
    }
}

fn has_start_or_unspecified<'a>(mut els: impl Iterator<Item = &'a El>) -> bool {
    els.any(|el| el.attr("type").is_none_or(|t| t.trim().to_lowercase() != "stop"))
}

fn ending_mask(number: Option<&str>) -> i32 {
    number
        .into_iter()
        .flat_map(|n| n.split([',', ' ', ';']))
        .filter_map(|t| t.trim().parse::<i32>().ok())
        .filter(|n| (1..=30).contains(n))
        .fold(0, |mask, n| mask | (1 << (n - 1)))
}

fn tuplet(el: Option<&El>) -> Option<Tuplet> {
    let el = el?;
    let (enters, times) = (int(el, "actual-notes")?, int(el, "normal-notes")?);
    (enters > 0 && times > 0).then_some(Tuplet { enters, times })
}

fn dynamics(el: Option<&El>) -> Option<i32> {
    Some(match el?.elements().next()?.name.to_lowercase().as_str() {
        "ppp" | "pppp" => 15,
        "pp" => 31,
        "p" => 47,
        "mp" => 63,
        "mf" => 79,
        "f" => 95,
        "ff" | "fp" | "sf" | "sfz" | "fz" => 111,
        "fff" | "ffff" | "sffz" => 127,
        _ => return None,
    })
}

fn xml_type(note: &El) -> Option<Duration> {
    Some(match text(note, "type")?.to_lowercase().as_str() {
        "whole" | "breve" | "long" => Duration::Whole,
        "half" => Duration::Half,
        "quarter" => Duration::Quarter,
        "eighth" => Duration::Eighth,
        "16th" => Duration::Sixteenth,
        "32nd" => Duration::ThirtySecond,
        "64th" | "128th" => Duration::SixtyFourth,
        _ => return None,
    })
}

/// The duration (and dot) nearest to `ticks` when a note has no `<type>`.
fn infer_duration(ticks: i64, divisions: i64, tuplet: Option<Tuplet>, time: TimeSignature, measure_rest: bool) -> (Duration, bool) {
    if measure_rest && time.numerator == time.denominator {
        return (Duration::Whole, false);
    }
    let unscaled = match tuplet {
        Some(t) => ticks.saturating_mul(i64::from(t.enters)) / i64::from(t.times),
        None => ticks,
    };
    if unscaled <= 0 {
        return (Duration::Quarter, false);
    }
    let mut best = (Duration::Quarter, false, i64::MAX);
    for d in Duration::ALL {
        let plain = divisions.max(1) * 4 / i64::from(d.denominator());
        for (dotted, length) in [(false, plain), (true, plain * 3 / 2)] {
            let diff = (unscaled - length).abs();
            if diff < best.2 {
                best = (d, dotted, diff);
            }
        }
    }
    (best.0, best.1)
}

/// Rests that fill a gap left by `<forward>` or `<backup>`, longest first, at most 16.
fn gap_rests(mut gap: i64, divisions: i64) -> Vec<Beat> {
    let mut rests = Vec::new();
    while gap > 0 && rests.len() < 16 {
        let fit = Duration::ALL.into_iter().map(|d| (d, (divisions.max(1) * 4 / i64::from(d.denominator())).max(1))).find(|(_, ticks)| *ticks <= gap);
        let Some((duration, ticks)) = fit else {
            rests.push(Beat { duration: Duration::SixtyFourth, is_rest: true, ..Beat::default() });
            break;
        };
        rests.push(Beat { duration, is_rest: true, ..Beat::default() });
        gap -= ticks;
    }
    rests
}

fn pitch_to_midi(step: &str, alter: i32, octave: i32) -> Option<i32> {
    let base = match step.trim().to_uppercase().as_str() {
        "C" => 0,
        "D" => 2,
        "E" => 4,
        "F" => 5,
        "G" => 7,
        "A" => 9,
        "B" => 11,
        _ => return None,
    };
    Some(octave.saturating_add(1).saturating_mul(12).saturating_add(base).saturating_add(alter).clamp(0, 127))
}
