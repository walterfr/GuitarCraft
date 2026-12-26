//! JSON tablature: GuitarCraft, Songsterr-style and generic single- or multi-track shapes.

use std::collections::{BTreeSet, HashSet};

use guitarcraft_model::{
    Bar, BeatEffects, BendPoint, BrushDirection, Duration, HarmonicType, Marker, MasterBar, MidiChannel, Note, NoteEffects, PickStroke, Score,
    SlideType, TimeSignature, Track, TripletFeel, Tuplet, Voice,
};
use serde_json::{Map, Number, Value};

use crate::{Error, Result, round};

type Obj = Map<String, Value>;

const MARKER_COLOR: i32 = 0x60A5FA;
const STANDARD_GUITAR_TUNING: [i32; 6] = [64, 59, 55, 50, 45, 40];
const MAX_VOICES: usize = 4;

struct TrackInput<'a> {
    track: &'a Obj,
    measures: Vec<&'a Obj>,
}

/// Reads a JSON tab. The shape is guessed from the keys present (`tracks`, `parts`, `measures`, `bars`, ...).
pub fn read_json_tab(bytes: &[u8]) -> Result<Score> {
    read_json_tab_counted(bytes).map(|(score, _)| score)
}

pub(crate) fn read_json_tab_counted(bytes: &[u8]) -> Result<(Score, usize)> {
    let bytes = bytes.strip_prefix(b"\xEF\xBB\xBF").unwrap_or(bytes);
    let root: Value = serde_json::from_slice(bytes).map_err(Error::Json)?;
    let empty = Obj::new();
    let (score_obj, inputs) = match &root {
        Value::Object(root) => {
            let unwrapped = root.get("score").and_then(Value::as_object).unwrap_or(root);
            let tracks = unwrapped.get("tracks").and_then(Value::as_array).or_else(|| unwrapped.get("parts").and_then(Value::as_array));
            let inputs = if let Some(tracks) = tracks {
                tracks.iter().filter_map(Value::as_object).map(input).collect()
            } else if unwrapped.contains_key("measures") || unwrapped.contains_key("bars") {
                vec![input(unwrapped)]
            } else {
                return Err(unsupported("JSON tab object without 'tracks', 'parts', 'measures' or 'bars'"));
            };
            (Some(unwrapped), inputs)
        }
        Value::Array(items) => {
            let objects: Vec<&Obj> = items.iter().filter_map(Value::as_object).collect();
            if objects.is_empty() {
                return Err(unsupported("JSON tab array is empty or holds no objects"));
            }
            let has = |keys: &[&str]| objects.iter().any(|o| keys.iter().any(|k| o.contains_key(*k)));
            let inputs = if has(&["measures", "bars", "tuning", "strings", "instrument"]) {
                objects.into_iter().map(input).collect()
            } else if has(&["voices", "beats", "signature", "timeSignature"]) {
                vec![TrackInput { track: &empty, measures: objects }]
            } else {
                return Err(unsupported("unrecognized top-level JSON tab array"));
            };
            (None, inputs)
        }
        _ => return Err(unsupported("expected a JSON object or array")),
    };
    if inputs.is_empty() {
        return Err(unsupported("no tracks in JSON tab"));
    }
    let score = score(score_obj, &inputs);
    // Voices past the fourth and the notes of rests are left out.
    let written: usize = inputs.iter().map(|input| note_strings(&input.measures).count()).sum();
    let beats = score.tracks.iter().flat_map(|track| &track.bars).flat_map(|bar| &bar.voices).flat_map(|voice| &voice.beats);
    let left_out = written.saturating_sub(beats.map(|beat| beat.notes.len()).sum());
    Ok((score, left_out))
}

fn unsupported(what: &str) -> Error {
    Error::Unsupported(what.into())
}

fn input(track: &Obj) -> TrackInput<'_> {
    let raw = track.get("measures").and_then(Value::as_array).or_else(|| track.get("bars").and_then(Value::as_array));
    TrackInput { track, measures: raw.into_iter().flatten().filter_map(Value::as_object).collect() }
}

fn score(score_obj: Option<&Obj>, inputs: &[TrackInput<'_>]) -> Score {
    let gp_durations = inputs.iter().flat_map(|t| &t.measures).flat_map(|m| beat_objects(m)).any(|b| matches!(int(b.get("duration")), Some(-2..=0)));
    let file_zero_based = inputs.iter().any(|t| has_zero_string(&t.measures));
    let explicit: Option<Vec<MasterBar>> = score_obj
        .and_then(|o| o.get("masterBars"))
        .and_then(Value::as_array)
        .map(|items| items.iter().enumerate().filter_map(|(i, v)| v.as_object().map(|o| explicit_master_bar(i, o))).collect());
    let bar_count = explicit.as_ref().map_or(0, Vec::len).max(inputs.iter().map(|t| t.measures.len()).max().unwrap_or(0));
    let master_bars = master_bars(bar_count, inputs, explicit.as_deref());

    let mut used_channels = HashSet::new();
    let mut tracks = Vec::new();
    let mut midi_channels = Vec::new();
    for (i, input) in inputs.iter().enumerate() {
        let meta = track_meta(i, input.track, &mut used_channels);
        let zero_based = zero_based_strings(&input.measures, meta.track.strings.len(), file_zero_based);
        let ctx = BeatContext { strings: meta.track.strings.len(), zero_based, gp_durations };
        let mut track = meta.track;
        track.bars = (0..master_bars.len())
            .map(|b| match input.measures.get(b) {
                Some(m) => Bar { master_bar_index: to_i32(b), voices: voices(m, &ctx) },
                None => Bar { master_bar_index: to_i32(b), voices: Vec::new() },
            })
            .collect();
        midi_channels.push(MidiChannel {
            instrument: if track.is_percussion { 0 } else { meta.program },
            volume: meta.volume,
            balance: meta.balance,
            chorus: 0,
            reverb: 0,
            phaser: 0,
            tremolo: 0,
        });
        tracks.push(track);
    }

    let text = |keys: &[&str]| score_obj.and_then(|o| first_str(o, keys)).unwrap_or_default().to_owned();
    Score {
        title: text(&["title", "name", "songName", "song"]),
        subtitle: text(&["subtitle", "subTitle"]),
        artist: text(&["artist", "author", "band"]),
        album: text(&["album"]),
        words: text(&["words", "lyricist"]),
        music: text(&["music", "composer"]),
        copyright: text(&["copyright"]),
        tab_author: text(&["tabAuthor", "tabber", "transcriber"]),
        instructions: text(&["instructions"]),
        notices: notices(score_obj.and_then(|o| o.get("notices"))),
        tempo: initial_tempo(score_obj, inputs),
        tempo_name: text(&["tempoName"]),
        master_bars,
        tracks,
        midi_channels,
    }
}

fn initial_tempo(score_obj: Option<&Obj>, inputs: &[TrackInput<'_>]) -> i32 {
    let of = |o: &Obj| tempo_value(o.get("tempo")).or_else(|| tempo_value(o.get("bpm")));
    score_obj.and_then(of).or_else(|| inputs.iter().flat_map(|t| &t.measures).find_map(|m| of(m))).map_or(120, |t| t.clamp(20, 400))
}

fn tempo_value(value: Option<&Value>) -> Option<i32> {
    let n = match value? {
        Value::Number(n) => n,
        Value::Object(o) => first_number(o, &["bpm", "tempo", "value"])?,
        _ => return None,
    };
    n.as_f64().map(round).filter(|t| *t > 0)
}

fn master_bars(count: usize, inputs: &[TrackInput<'_>], explicit: Option<&[MasterBar]>) -> Vec<MasterBar> {
    let mut out = Vec::with_capacity(count);
    let mut time = TimeSignature { numerator: 4, denominator: 4 };
    let mut key = 0;
    for b in 0..count {
        if let Some(bar) = explicit.and_then(|e| e.get(b)) {
            time = bar.time_signature;
            key = bar.key_signature;
            out.push(bar.clone());
            continue;
        }
        let mut bar = MasterBar { index: to_i32(b), ..MasterBar::default() };
        let (mut bar_time, mut bar_key) = (None, None);
        for m in inputs.iter().filter_map(|t| t.measures.get(b)) {
            bar_time = bar_time.or_else(|| time_signature(field(m, &["signature", "timeSignature", "time"])));
            bar_key = bar_key.or_else(|| key_signature(field(m, &["keySignature", "key", "accidentalCount"])));
            let repeat = m.get("repeat");
            bar.is_repeat_start = bar.is_repeat_start
                || first_bool(m, &["repeatStart", "isRepeatStart"]) == Some(true)
                || repeat.and_then(Value::as_str).is_some_and(|s| s.eq_ignore_ascii_case("start"))
                || repeat.and_then(Value::as_object).and_then(|o| first_bool(o, &["start"])) == Some(true);
            if bar.repeat_count == 0 {
                bar.repeat_count = repeat_count(m);
            }
            if bar.alternate_ending_mask == 0 {
                bar.alternate_ending_mask = alternate_ending_mask(m);
            }
            bar.is_double_bar = bar.is_double_bar || first_bool(m, &["doubleBar", "isDoubleBar"]) == Some(true);
            if bar.marker.is_none() {
                bar.marker = marker(field(m, &["marker", "section"]));
            }
            if bar.triplet_feel == TripletFeel::None {
                bar.triplet_feel = triplet_feel(m.get("tripletFeel"));
            }
        }
        time = bar_time.unwrap_or(time);
        key = bar_key.unwrap_or(key);
        bar.time_signature = time;
        bar.key_signature = key;
        out.push(bar);
    }
    out
}

fn explicit_master_bar(index: usize, o: &Obj) -> MasterBar {
    MasterBar {
        index: to_i32(index),
        time_signature: time_signature(field(o, &["timeSignature", "signature", "time"])).unwrap_or(TimeSignature { numerator: 4, denominator: 4 }),
        key_signature: key_signature(field(o, &["keySignature", "key", "accidentalCount"])).unwrap_or(0),
        is_repeat_start: first_bool(o, &["isRepeatStart", "repeatStart"]) == Some(true),
        repeat_count: repeat_count(o),
        alternate_ending_mask: alternate_ending_mask(o),
        is_double_bar: first_bool(o, &["isDoubleBar", "doubleBar"]) == Some(true),
        marker: marker(field(o, &["marker", "section"])),
        triplet_feel: triplet_feel(o.get("tripletFeel")),
        ..MasterBar::default()
    }
}

fn time_signature(value: Option<&Value>) -> Option<TimeSignature> {
    let (numerator, denominator) = match value? {
        Value::Array(a) => (int(a.first())?, int(a.get(1))?),
        Value::String(s) => {
            let (n, d) = s.trim().split_once('/')?;
            if d.contains('/') {
                return None;
            }
            (n.trim().parse().ok()?, d.trim().parse().ok()?)
        }
        Value::Object(o) => (first_int(o, &["numerator", "num"])?, first_int(o, &["denominator", "den"])?),
        _ => return None,
    };
    (numerator > 0 && denominator > 0).then_some(TimeSignature { numerator, denominator })
}

fn key_signature(value: Option<&Value>) -> Option<i32> {
    match value? {
        Value::Number(_) => int(value).map(|k| k.clamp(-7, 7)),
        Value::Object(o) => first_int(o, &["accidentalCount", "accidentals", "value"]).map(|k| k.clamp(-7, 7)),
        Value::String(s) => {
            let s = s.trim();
            s.parse::<i32>().ok().map(|k| k.clamp(-7, 7)).or_else(|| key_by_name(&s.to_lowercase()))
        }
        _ => None,
    }
}

fn key_by_name(name: &str) -> Option<i32> {
    const KEYS: [(&str, &str, i32); 15] = [
        ("c", "am", 0),
        ("g", "em", 1),
        ("d", "bm", 2),
        ("a", "f#m", 3),
        ("e", "c#m", 4),
        ("b", "g#m", 5),
        ("f#", "d#m", 6),
        ("c#", "a#m", 7),
        ("f", "dm", -1),
        ("bb", "gm", -2),
        ("eb", "cm", -3),
        ("ab", "fm", -4),
        ("db", "bbm", -5),
        ("gb", "ebm", -6),
        ("cb", "abm", -7),
    ];
    KEYS.iter().find(|(major, minor, _)| name == *major || name == *minor).map(|k| k.2)
}

fn repeat_count(m: &Obj) -> i32 {
    if let Some(n) = first_int(m, &["repeatCount"]).filter(|n| *n > 0) {
        return n;
    }
    match m.get("repeat") {
        Some(v @ Value::Number(_)) => int(Some(v)).unwrap_or(0).max(0),
        Some(Value::Bool(b)) => 2 * i32::from(*b),
        Some(Value::Object(o)) => match first_int(o, &["count"]).unwrap_or(0) {
            count if count > 0 => count,
            _ if first_bool(o, &["end"]) == Some(true) => 2,
            _ => 0,
        },
        _ => 0,
    }
}

fn ending_bit(n: i32) -> i32 {
    if (1..=30).contains(&n) { 1 << (n - 1) } else { 0 }
}

fn alternate_ending_mask(m: &Obj) -> i32 {
    if let Some(mask) = first_int(m, &["alternateEndingMask"]).filter(|n| *n > 0) {
        return mask;
    }
    match field(m, &["alternateEnding", "alternateEndings", "ending"]) {
        v @ Some(Value::Number(_)) => ending_bit(int(v).unwrap_or(0)),
        Some(Value::Array(a)) => a.iter().filter_map(|v| int(Some(v))).fold(0, |mask, n| mask | ending_bit(n)),
        Some(Value::String(s)) => s.split([',', ' ']).filter_map(|p| p.trim().parse().ok()).fold(0, |mask, n| mask | ending_bit(n)),
        _ => 0,
    }
}

fn marker(value: Option<&Value>) -> Option<Marker> {
    match value? {
        Value::String(s) => Some(s.trim()).filter(|t| !t.is_empty()).map(|t| Marker { title: t.into(), color_rgb: MARKER_COLOR }),
        Value::Object(o) => {
            let letter = first_str(o, &["letter"]).unwrap_or_default().trim();
            let text = first_str(o, &["text", "title", "name"]).unwrap_or_default().trim();
            let title = [letter, text].iter().filter(|s| !s.is_empty()).copied().collect::<Vec<_>>().join(" ");
            (!title.is_empty()).then(|| Marker { title, color_rgb: color(field(o, &["colorRgb", "color"]), MARKER_COLOR) })
        }
        _ => None,
    }
}

fn triplet_feel(value: Option<&Value>) -> TripletFeel {
    match value {
        Some(v @ Value::Number(_)) => match int(Some(v)) {
            Some(1) => TripletFeel::Eighth,
            Some(2) => TripletFeel::Sixteenth,
            _ => TripletFeel::None,
        },
        Some(Value::String(s)) => match s.trim().to_lowercase().as_str() {
            "8th" | "eighth" | "triplet8th" | "8" => TripletFeel::Eighth,
            "16th" | "sixteenth" | "triplet16th" | "16" => TripletFeel::Sixteenth,
            _ => TripletFeel::None,
        },
        _ => TripletFeel::None,
    }
}

struct TrackMeta {
    track: Track,
    program: i32,
    volume: i32,
    balance: i32,
}

fn track_meta(index: usize, t: &Obj, used_channels: &mut HashSet<i32>) -> TrackMeta {
    let instrument = t.get("instrument");
    let instrument_obj = instrument.and_then(Value::as_object);
    let instrument_name = instrument.and_then(Value::as_str).or_else(|| instrument_obj.and_then(|o| first_str(o, &["name", "type"])));
    let name = first_str(t, &["name", "title", "partName", "instrumentName"])
        .or_else(|| instrument_name.filter(|s| !s.trim().is_empty()))
        .map_or_else(|| format!("Track {}", index + 1), str::to_owned);
    let instrument_id = first_int(t, &["instrumentId"]).or_else(|| instrument_obj.and_then(|o| first_int(o, &["id"])));
    let raw_channel = first_int(t, &["channel"]);
    let tuning = tuning(field(t, &["tuning", "strings", "tuningPitches"]));

    let label = instrument_name.into_iter().chain([name.as_str()]).collect::<Vec<_>>().join(" ").to_lowercase();
    let is_percussion = first_bool(t, &["isPercussion", "percussion", "drums"]).unwrap_or_else(|| {
        instrument_id == Some(1024) || label.contains("drum") || label.contains("perc") || (raw_channel == Some(9) && tuning.is_empty())
    });
    let strings = if !tuning.is_empty() {
        tuning
    } else if is_percussion {
        vec![0; 6]
    } else {
        STANDARD_GUITAR_TUNING.to_vec()
    };
    let program = if is_percussion { 0 } else { program(t, instrument, instrument_id, instrument_name.unwrap_or(&name)) };
    let channel = allocate_channel(raw_channel, is_percussion, used_channels);
    let effect_channel = first_int(t, &["effectChannel"]).map_or_else(
        || {
            if is_percussion {
                10
            } else {
                match channel % 16 + 1 {
                    10 => 11,
                    c => c,
                }
            }
        },
        |c| c.clamp(1, 16),
    );
    TrackMeta {
        track: Track {
            index: to_i32(index),
            name,
            is_percussion,
            strings,
            capo: first_int(t, &["capo", "capoFret"]).unwrap_or(0).max(0),
            fret_count: first_int(t, &["fretCount", "frets"]).unwrap_or(24).clamp(1, 36),
            port: 1,
            channel,
            effect_channel,
            color_rgb: color(field(t, &["colorRgb", "color"]), 0),
            ..Track::default()
        },
        program,
        volume: first_int(t, &["volume"]).unwrap_or(100).clamp(0, 127),
        balance: first_int(t, &["balance", "pan"]).unwrap_or(64).clamp(0, 127),
    }
}

fn allocate_channel(requested: Option<i32>, is_percussion: bool, used: &mut HashSet<i32>) -> i32 {
    if is_percussion {
        used.insert(10);
        return 10;
    }
    if let Some(ch) = requested.filter(|c| (1..=16).contains(c) && *c != 10) {
        used.insert(ch);
        return ch;
    }
    (1..=16).find(|ch| *ch != 10 && used.insert(*ch)).unwrap_or(1)
}

fn program(t: &Obj, instrument: Option<&Value>, instrument_id: Option<i32>, label: &str) -> i32 {
    let explicit = first_int(t, &["program", "midiProgram"])
        .or_else(|| instrument.and_then(Value::as_object).and_then(|o| first_int(o, &["program", "midiProgram"])));
    let midi = |p: Option<i32>| p.filter(|p| (0..=127).contains(p));
    if let Some(p) = midi(explicit).or_else(|| midi(instrument_id)).or_else(|| midi(int(instrument))) {
        return p;
    }
    let label = label.to_lowercase();
    let has = |s: &str| label.contains(s);
    let by_name = [
        (has("distortion"), 30),
        (has("overdrive"), 29),
        (has("jazz"), 26),
        (has("clean"), 27),
        (has("muted"), 28),
        (has("nylon") || has("classical"), 24),
        (has("acoustic") || has("steel"), 25),
        (has("slap"), 36),
        (has("fretless"), 35),
        (has("pick") && has("bass"), 34),
        (has("synth") && has("bass"), 38),
        (has("bass"), 33),
        (has("piano"), 0),
        (has("organ"), 16),
        (has("violin"), 40),
        (has("cello"), 42),
        (has("string"), 48),
        (has("synth"), 80),
    ];
    by_name.iter().find(|(matched, _)| *matched).map_or(25, |(_, p)| *p)
}

fn tuning(value: Option<&Value>) -> Vec<i32> {
    let pitch = |v: &Value| match v {
        Value::Number(_) => int(Some(v)).map(|p| p.clamp(0, 127)),
        Value::String(s) => token_pitch(s.trim()),
        _ => None,
    };
    let pitches: Vec<i32> = match value {
        Some(Value::Array(a)) => a.iter().filter_map(pitch).collect(),
        Some(Value::Object(o)) => match o.get("pitches").and_then(Value::as_array).or_else(|| o.get("strings").and_then(Value::as_array)) {
            Some(a) => a.iter().filter_map(pitch).collect(),
            None => return Vec::new(),
        },
        Some(Value::String(s)) => {
            s.split(|c: char| c.is_whitespace() || c == ',').filter(|t| !t.is_empty()).filter_map(|t| token_pitch(t.trim())).collect()
        }
        _ => return Vec::new(),
    };
    // The model holds strings high to low.
    match (pitches.first(), pitches.last()) {
        (Some(first), Some(last)) if pitches.len() >= 2 && first < last => pitches.into_iter().rev().collect(),
        _ => pitches,
    }
}

fn token_pitch(token: &str) -> Option<i32> {
    token.parse::<i32>().ok().map(|p| p.clamp(0, 127)).or_else(|| note_name_pitch(token))
}

/// `E2`, `F#3`, `Bb`: letter, accidentals, octave (4 when left out).
fn note_name_pitch(token: &str) -> Option<i32> {
    let mut chars = token.chars();
    let base = match chars.next()?.to_ascii_uppercase() {
        'C' => 0,
        'D' => 2,
        'E' => 4,
        'F' => 5,
        'G' => 7,
        'A' => 9,
        'B' => 11,
        _ => return None,
    };
    let rest = chars.as_str();
    let octave_at = rest.find(|c| !matches!(c, '#' | '♯' | 'b' | '♭')).unwrap_or(rest.len());
    let accidental: i32 = rest[..octave_at].chars().map(|c| if matches!(c, '#' | '♯') { 1 } else { -1 }).sum();
    let octave = if octave_at < rest.len() { rest[octave_at..].parse::<i32>().ok()? } else { 4 };
    Some(octave.saturating_add(1).saturating_mul(12).saturating_add(base + accidental).clamp(0, 127))
}

fn beat_objects(m: &Obj) -> Vec<&Obj> {
    match m.get("voices").and_then(Value::as_array) {
        Some(voices) => voices.iter().filter_map(voice_beats).flatten().filter_map(Value::as_object).collect(),
        None => m.get("beats").and_then(Value::as_array).into_iter().flatten().filter_map(Value::as_object).collect(),
    }
}

fn voice_beats(voice: &Value) -> Option<&Vec<Value>> {
    match voice {
        Value::Object(o) => o.get("beats").and_then(Value::as_array),
        Value::Array(a) => Some(a),
        _ => None,
    }
}

fn note_strings<'a>(measures: &'a [&'a Obj]) -> impl Iterator<Item = Option<i32>> + 'a {
    measures
        .iter()
        .flat_map(|m| beat_objects(m))
        .flat_map(|b| b.get("notes").and_then(Value::as_array).into_iter().flatten())
        .map(|n| n.as_object().and_then(|n| first_int(n, &["string"])))
}

fn has_zero_string(measures: &[&Obj]) -> bool {
    note_strings(measures).any(|s| s == Some(0))
}

fn zero_based_strings(measures: &[&Obj], string_count: usize, file_zero_based: bool) -> bool {
    let (mut zero, mut top) = (false, false);
    for s in note_strings(measures).flatten() {
        zero |= s == 0;
        top |= string_count > 0 && usize::try_from(s).is_ok_and(|s| s == string_count);
    }
    zero || (file_zero_based && !top)
}

struct BeatContext {
    strings: usize,
    zero_based: bool,
    gp_durations: bool,
}

fn voices(m: &Obj, ctx: &BeatContext) -> Vec<Voice> {
    let beats = |list: &Vec<Value>| Voice { beats: list.iter().filter_map(Value::as_object).map(|b| beat(b, ctx)).collect() };
    match m.get("voices").and_then(Value::as_array) {
        Some(voices) => voices.iter().take(MAX_VOICES).filter_map(voice_beats).map(beats).collect(),
        None => m.get("beats").and_then(Value::as_array).map(beats).into_iter().collect(),
    }
}

fn beat(b: &Obj, ctx: &BeatContext) -> guitarcraft_model::Beat {
    let dynamic = dynamic(field(b, &["dynamic", "velocity"]), 95);
    let chord_name = match field(b, &["chord", "chordName"]) {
        Some(Value::String(s)) => Some(s.trim()),
        Some(Value::Object(o)) => first_str(o, &["text", "name"]).map(str::trim),
        _ => None,
    }
    .filter(|s| !s.is_empty())
    .map(str::to_owned);
    let flag = |keys: &[&str]| first_bool(b, keys) == Some(true);
    let effects = BeatEffects {
        vibrato: vibrato(b.get("vibrato")),
        fade_in: flag(&["fadeIn"]),
        slap: flag(&["slap"]),
        pop: flag(&["pop"]),
        tapping: flag(&["tapping", "tap"]),
        brush_direction: match direction(field(b, &["brush", "brushDirection"])) {
            Some(true) => BrushDirection::Up,
            Some(false) => BrushDirection::Down,
            None => BrushDirection::None,
        },
        arpeggio: flag(&["arpeggio"]),
        tremolo_bar: bend_points(field(b, &["tremoloBar", "whammy"])),
        has_rasgueado: flag(&["rasgueado", "hasRasgueado"]),
        pick_stroke: match direction(b.get("pickStroke")) {
            Some(true) => PickStroke::Up,
            Some(false) => PickStroke::Down,
            None => PickStroke::None,
        },
    };
    let is_empty = flag(&["empty", "isEmpty"]);
    let explicit_rest = flag(&["rest", "isRest"]);
    let shared = NoteDefaults { dynamic, palm_mute: flag(&["palmMute", "palmMuted", "pm"]), let_ring: flag(&["letRing"]) };
    let notes: Vec<Note> = if explicit_rest || is_empty {
        Vec::new()
    } else {
        b.get("notes").and_then(Value::as_array).into_iter().flatten().filter_map(Value::as_object).map(|n| note(n, ctx, &shared)).collect()
    };
    guitarcraft_model::Beat {
        duration: beat_duration(b, ctx.gp_durations),
        is_dotted: first_int(b, &["dots"]).unwrap_or(0) >= 1 || flag(&["dotted", "isDotted"]),
        tuplet: tuplet(b.get("tuplet")),
        is_rest: explicit_rest || (!is_empty && notes.is_empty()),
        is_empty,
        text: first_str(b, &["text", "freeText", "lyrics"]).map(str::trim).filter(|s| !s.is_empty()).map(str::to_owned),
        chord_name,
        dynamic,
        notes,
        effects,
        ..guitarcraft_model::Beat::default()
    }
}

/// `Some(true)` = up, `Some(false)` = down, from a string or `{ "direction": ... }`.
fn direction(value: Option<&Value>) -> Option<bool> {
    let text = match value? {
        Value::String(s) => s.as_str(),
        Value::Object(o) => first_str(o, &["direction"])?,
        _ => return None,
    };
    match text.trim().to_lowercase().as_str() {
        "up" => Some(true),
        "down" => Some(false),
        _ => None,
    }
}

fn beat_duration(b: &Obj, gp_durations: bool) -> Duration {
    if let Some(v) = first_int(b, &["gpValue", "gpDuration"]) {
        return Duration::from_gp_value(v);
    }
    if let Some(d) = field(b, &["type", "division", "denominator"]).and_then(|v| duration_value(v, false)) {
        return d;
    }
    field(b, &["duration", "noteValue", "value"]).and_then(|v| duration_value(v, gp_durations)).unwrap_or(Duration::Quarter)
}

fn duration_value(value: &Value, prefer_gp: bool) -> Option<Duration> {
    match value {
        Value::String(s) => {
            let s = s.trim().to_lowercase();
            if let Ok(n) = s.parse::<i32>() {
                return duration_int(n, prefer_gp);
            }
            Some(match s.as_str() {
                "whole" | "w" => Duration::Whole,
                "half" | "h" => Duration::Half,
                "quarter" | "q" => Duration::Quarter,
                "eighth" | "eight" | "8th" | "e" => Duration::Eighth,
                "16th" | "sixteenth" | "s" => Duration::Sixteenth,
                "32nd" | "thirtysecond" | "thirty_second" | "thirty-second" | "t" => Duration::ThirtySecond,
                "64th" | "sixtyfourth" | "sixty_fourth" | "sixty-fourth" => Duration::SixtyFourth,
                _ => return None,
            })
        }
        Value::Number(_) => int(Some(value)).and_then(|n| duration_int(n, prefer_gp)),
        _ => None,
    }
}

fn duration_int(n: i32, prefer_gp: bool) -> Option<Duration> {
    if prefer_gp && (-2..=4).contains(&n) {
        return Some(Duration::from_gp_value(n));
    }
    Some(match n {
        1 | -2 => Duration::Whole,
        2 | -1 => Duration::Half,
        4 | 0 => Duration::Quarter,
        8 => Duration::Eighth,
        16 => Duration::Sixteenth,
        32 => Duration::ThirtySecond,
        64 => Duration::SixtyFourth,
        _ => return None,
    })
}

fn tuplet(value: Option<&Value>) -> Option<Tuplet> {
    let (enters, times) = match value? {
        v @ Value::Number(_) => {
            let enters = int(Some(v))?;
            return (enters > 1).then(|| Tuplet { enters, times: default_tuplet_times(enters) });
        }
        Value::Object(o) => {
            let enters = first_int(o, &["enters", "numerator", "num"])?;
            (enters, first_int(o, &["times", "denominator", "den"]).unwrap_or_else(|| default_tuplet_times(enters)))
        }
        Value::Array(a) => {
            let enters = int(a.first())?;
            (enters, int(a.get(1)).unwrap_or_else(|| default_tuplet_times(enters)))
        }
        Value::String(s) => {
            let mut parts = s.trim().split([':', '/']);
            let enters = parts.next()?.trim().parse::<i32>().ok()?;
            let times = parts.next().and_then(|t| t.trim().parse().ok()).unwrap_or_else(|| default_tuplet_times(enters));
            if enters <= 1 {
                return None;
            }
            (enters, times)
        }
        _ => return None,
    };
    (enters > 0 && times > 0).then_some(Tuplet { enters, times })
}

fn default_tuplet_times(enters: i32) -> i32 {
    match enters {
        3 => 2,
        5..=7 => 4,
        9..=15 => 8,
        _ => {
            let mut pow = 1i32;
            while pow.saturating_mul(2) < enters {
                pow *= 2;
            }
            pow
        }
    }
}

struct NoteDefaults {
    dynamic: i32,
    palm_mute: bool,
    let_ring: bool,
}

fn note(n: &Obj, ctx: &BeatContext, beat: &NoteDefaults) -> Note {
    let raw_string = first_int(n, &["string"]).unwrap_or(if ctx.zero_based { 0 } else { 1 });
    let one_based = if ctx.zero_based { raw_string.saturating_add(1) } else { raw_string };
    let string = if ctx.strings > 0 { one_based.clamp(1, to_i32(ctx.strings)) } else { one_based.max(1) };

    let fret_value = field(n, &["fret", "element"]);
    let fret_text = fret_value.and_then(Value::as_str).map(str::trim);
    let raw_fret = fret_text.and_then(|t| t.parse::<i32>().ok()).or_else(|| int(fret_value));
    let dead_fret = fret_text.is_some_and(|t| t.eq_ignore_ascii_case("x")) || raw_fret.is_some_and(|f| f < 0);
    let flag = |keys: &[&str]| first_bool(n, keys) == Some(true);

    let is_tied = match field(n, &["tie", "isTied", "tied"]) {
        Some(Value::Bool(b)) => *b,
        Some(Value::String(s)) => matches!(s.trim().to_lowercase().as_str(), "true" | "stop" | "destination" | "end" | "yes"),
        Some(Value::Object(o)) => first_bool(o, &["destination", "isTied", "value"]).unwrap_or(true),
        _ => false,
    };
    let trill_fret = match field(n, &["trill", "trillFret"]) {
        v @ Some(Value::Number(_)) => int(v),
        Some(Value::Object(o)) => first_int(o, &["fret"]),
        _ => None,
    };
    let tremolo_picking = match n.get("tremoloPicking") {
        Some(Value::Bool(b)) => b.then_some(Duration::ThirtySecond),
        Some(v @ (Value::String(_) | Value::Number(_))) => duration_value(v, false),
        _ => None,
    };
    Note {
        string,
        fret: if dead_fret { 0 } else { raw_fret.unwrap_or(0).max(0) },
        is_tied,
        is_dead: dead_fret || flag(&["dead", "x", "isDead", "muted"]),
        is_ghost: flag(&["ghost", "isGhost"]),
        dynamic: dynamic(field(n, &["dynamic", "velocity"]), beat.dynamic),
        effects: NoteEffects {
            bend_points: bend_points(field(n, &["bend", "bendPoints"])),
            slide_types: slide_types(field(n, &["slide", "slides", "slideTypes"])),
            harmonic: harmonic(field(n, &["harmonic", "harmonicType"])),
            vibrato: vibrato(n.get("vibrato")),
            palm_mute: beat.palm_mute || flag(&["palmMute", "palmMuted", "pm"]),
            let_ring: beat.let_ring || flag(&["letRing"]),
            hammer_on_pull_off: flag(&["hammerOn", "pullOff", "hp", "hopo", "hammerOnPullOff"]),
            staccato: flag(&["staccato"]),
            accent: flag(&["accent", "accentuated"]),
            heavy_accent: flag(&["heavyAccent", "heavyAccentuated"]),
            trill_fret,
            tremolo_picking,
            ..NoteEffects::default()
        },
        ..Note::default()
    }
}

/// A bend held from the middle of the note.
fn held_bend(value: i32) -> Vec<BendPoint> {
    vec![
        BendPoint { position: 0, value: 0, vibrato: false },
        BendPoint { position: 50, value, vibrato: false },
        BendPoint { position: 100, value, vibrato: false },
    ]
}

fn bend_points(value: Option<&Value>) -> Vec<BendPoint> {
    match value {
        Some(Value::Array(a)) => a.iter().filter_map(Value::as_object).map(bend_point).collect(),
        Some(Value::Object(o)) => match o.get("points").and_then(Value::as_array) {
            Some(points) => points.iter().filter_map(Value::as_object).map(bend_point).collect(),
            None => bend_magnitude(o).map(held_bend).unwrap_or_default(),
        },
        Some(Value::Number(n)) => n.as_f64().map(|v| held_bend(scale_bend(v, true))).unwrap_or_default(),
        Some(Value::Bool(true)) => held_bend(100),
        _ => Vec::new(),
    }
}

fn bend_point(o: &Obj) -> BendPoint {
    BendPoint {
        position: first_number(o, &["position", "pos", "offset"]).and_then(Number::as_f64).map_or(0, round).clamp(0, 100),
        value: bend_magnitude(o).unwrap_or(0),
        vibrato: first_bool(o, &["vibrato"]) == Some(true),
    }
}

fn bend_magnitude(o: &Obj) -> Option<i32> {
    let number = |key| o.get(key).and_then(Value::as_number);
    if let Some(semitones) = number("semitones").and_then(Number::as_f64) {
        return Some(round(semitones * 50.0));
    }
    if let Some(tone) = number("tone").and_then(Number::as_f64) {
        return Some(scale_bend(tone, true));
    }
    let value = number("value")?;
    let raw = value.as_f64()?;
    Some(scale_bend(raw, value.is_f64() && raw.abs() <= 4.0))
}

/// Tones (up to 4) become hundredths; anything else is taken as hundredths already.
fn scale_bend(raw: f64, is_tone: bool) -> i32 {
    if raw == 0.0 {
        0
    } else if is_tone && raw.abs() <= 4.0 {
        round(raw * 100.0)
    } else {
        round(raw)
    }
}

fn slide_types(value: Option<&Value>) -> BTreeSet<SlideType> {
    match value {
        Some(Value::Bool(true)) => [SlideType::Shift].into(),
        Some(Value::String(s)) => slide(s).into_iter().collect(),
        Some(Value::Array(a)) => a.iter().filter_map(Value::as_str).filter_map(slide).collect(),
        v @ Some(Value::Number(_)) => {
            let mask = int(v).unwrap_or(0);
            [SlideType::Shift, SlideType::Legato, SlideType::OutDown, SlideType::OutUp, SlideType::InBelow, SlideType::InAbove]
                .into_iter()
                .enumerate()
                .filter(|(bit, _)| mask & (1 << bit) != 0)
                .map(|(_, s)| s)
                .collect()
        }
        _ => BTreeSet::new(),
    }
}

fn slide(raw: &str) -> Option<SlideType> {
    Some(match raw.trim().to_lowercase().as_str() {
        "shift" | "slide" | "s" => SlideType::Shift,
        "legato" | "l" => SlideType::Legato,
        "outdown" | "out_down" | "out-down" | "down" => SlideType::OutDown,
        "outup" | "out_up" | "out-up" | "up" => SlideType::OutUp,
        "inbelow" | "in_below" | "in-below" | "below" => SlideType::InBelow,
        "inabove" | "in_above" | "in-above" | "above" => SlideType::InAbove,
        _ => return None,
    })
}

fn harmonic(value: Option<&Value>) -> Option<HarmonicType> {
    match value? {
        Value::Bool(b) => b.then_some(HarmonicType::Natural),
        Value::String(s) => harmonic_name(s),
        Value::Object(o) => first_str(o, &["type", "harmonicType", "name"]).map_or(Some(HarmonicType::Natural), harmonic_name),
        _ => None,
    }
}

fn harmonic_name(raw: &str) -> Option<HarmonicType> {
    Some(match raw.trim().to_lowercase().as_str() {
        "artificial" | "ah" | "a" => HarmonicType::Artificial,
        "tap" | "tapped" | "th" | "t" => HarmonicType::Tapped,
        "pinch" | "ph" | "p" => HarmonicType::Pinch,
        "semi" | "sh" | "s" => HarmonicType::Semi,
        "none" | "" => return None,
        _ => HarmonicType::Natural,
    })
}

fn vibrato(value: Option<&Value>) -> bool {
    match value {
        Some(Value::Bool(b)) => *b,
        Some(Value::String(s)) => !matches!(s.trim().to_lowercase().as_str(), "" | "none" | "false" | "off"),
        v @ Some(Value::Number(_)) => int(v).unwrap_or(0) > 0,
        _ => false,
    }
}

fn dynamic(value: Option<&Value>, default: i32) -> i32 {
    match value {
        v @ Some(Value::Number(_)) => int(v).unwrap_or(default).clamp(1, 127),
        Some(Value::String(s)) => match s.trim().to_uppercase().as_str() {
            "PPP" => 15,
            "PP" => 31,
            "P" => 47,
            "MP" => 63,
            "MF" => 79,
            "F" => 95,
            "FF" => 111,
            "FFF" => 127,
            other => other.parse::<i32>().map_or(default, |d| d.clamp(1, 127)),
        },
        _ => default,
    }
}

fn color(value: Option<&Value>, default: i32) -> i32 {
    match value {
        v @ Some(Value::Number(_)) => int(v).unwrap_or(default),
        Some(Value::String(s)) => {
            let hex = s.trim();
            i32::from_str_radix(hex.strip_prefix('#').unwrap_or(hex), 16).unwrap_or(default)
        }
        Some(Value::Array(a)) => match (int(a.first()), int(a.get(1)), int(a.get(2))) {
            (Some(r), Some(g), Some(b)) => ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF),
            _ => default,
        },
        _ => default,
    }
}

fn notices(value: Option<&Value>) -> Vec<String> {
    let keep = |s: &str| Some(s.trim()).filter(|s| !s.is_empty()).map(str::to_owned);
    match value {
        Some(Value::Array(a)) => a.iter().filter_map(Value::as_str).filter_map(keep).collect(),
        Some(Value::String(s)) => s.split(['\r', '\n']).filter_map(keep).collect(),
        _ => Vec::new(),
    }
}

/// The first of `keys` present, even if its value is `null`.
fn field<'a>(o: &'a Obj, keys: &[&str]) -> Option<&'a Value> {
    keys.iter().find_map(|k| o.get(*k))
}

/// A JSON number as an `i32`, fractions cut toward zero; `None` when out of range.
fn int(value: Option<&Value>) -> Option<i32> {
    let n = value?.as_number()?;
    if let Some(i) = n.as_i64() {
        return i32::try_from(i).ok();
    }
    let d = n.as_f64()?;
    (d.is_finite() && d >= f64::from(i32::MIN) && d <= f64::from(i32::MAX)).then_some(d as i32)
}

fn first_str<'a>(o: &'a Obj, keys: &[&str]) -> Option<&'a str> {
    keys.iter().find_map(|k| o.get(*k).and_then(Value::as_str))
}

fn first_int(o: &Obj, keys: &[&str]) -> Option<i32> {
    keys.iter().find_map(|k| int(o.get(*k)))
}

fn first_number<'a>(o: &'a Obj, keys: &[&str]) -> Option<&'a Number> {
    keys.iter().find_map(|k| o.get(*k).and_then(Value::as_number))
}

fn first_bool(o: &Obj, keys: &[&str]) -> Option<bool> {
    keys.iter().find_map(|k| o.get(*k).and_then(Value::as_bool))
}

fn to_i32(n: usize) -> i32 {
    i32::try_from(n).unwrap_or(i32::MAX)
}
