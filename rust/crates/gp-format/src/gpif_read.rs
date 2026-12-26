//! GPIF XML reader: bars, voices, beats, notes and rhythms are flat lists that refer to each other by id.

use std::collections::{BTreeMap, HashMap, HashSet};
use std::str::FromStr;

use craft_xml::{El, Limits, Node, Options, UnknownEntity};
use guitarcraft_model::{
    Bar, BarDirection, BarlineStyle, Beat, BeatAutomation, BeatEffects, BendPoint, BrushDirection, Duration, ForcedAccidental, GraceNote,
    HarmonicType, LeftHandFinger, LyricLine, Marker, MasterBar, MidiChannel, Note, NoteEffects, PickStroke, RightHandFinger, Score, SlideType,
    TimeSignature, Track, TrackFx, TripletFeel, Tuplet, Voice, lyric_line, lyric_syllables_by_beat,
};

use crate::{Error, MAX_GPIF_BYTES, Result, gpif_drums, gpif_pitches};

/// The format stores no marker colour.
const MARKER_COLOR: i32 = 0x60A5FA;
const MAX_VOICES: usize = 4;
/// About the bytes of XML a score may be read from, each element counted every time it is referred to.
const REFERENCE_BUDGET: usize = 256 << 20;

type Position = (usize, usize);
/// The lyrics lines of each beat of the first voice.
type Sung = BTreeMap<Position, Vec<String>>;

pub fn read_gpif(bytes: &[u8]) -> Result<Score> {
    read_gpif_counted(bytes).map(|(score, _)| score)
}

/// [`read_gpif`], with the number of notes in the file that the score does not hold.
pub fn read_gpif_counted(bytes: &[u8]) -> Result<(Score, usize)> {
    let limits = Limits { max_input: MAX_GPIF_BYTES, max_nodes: 8_000_000, max_attrs_total: 8_000_000, ..Limits::DEFAULT };
    let options = Options { limits, unknown_entity: UnknownEntity::Literal, drop_blank_text: true, ..Options::default() };
    let root = options.parse(bytes)?;
    if root.name != "GPIF" {
        return Err(Error::Corrupt("not a GPIF document"));
    }

    let master_track = root.child("MasterTrack");
    let automations: Vec<_> = master_track.and_then(|el| el.child("Automations")).into_iter().flat_map(|el| el.children("Automation")).collect();
    let tempo = initial_tempo(&automations);
    let metas: Vec<_> = root.child("Tracks").into_iter().flat_map(|el| el.children("Track")).enumerate().map(track_meta).collect();
    let first_bars = root.child("MasterBars").and_then(|el| el.child("MasterBar")).and_then(|el| text(el, "Bars"));
    let metas = with_two_staves(metas, int_list(first_bars.as_deref()).len());
    let mut reader = Reader {
        bars: Index::new(&root, "Bars", "Bar"),
        voices: Index::new(&root, "Voices", "Voice"),
        beats: Index::new(&root, "Beats", "Beat"),
        notes: Index::new(&root, "Notes", "Note"),
        rhythms: Index::new(&root, "Rhythms", "Rhythm"),
        own_automation: HashSet::new(),
        left_out: 0,
        budget: REFERENCE_BUDGET,
    };

    let mut tracks: Vec<_> = metas.iter().map(|meta| meta.track.clone()).collect();
    let mut sung = vec![Sung::new(); tracks.len()];
    let mut master_bars = Vec::new();
    for (i, el) in root.child("MasterBars").into_iter().flat_map(|el| el.children("MasterBar")).enumerate() {
        let mut master = master_bar(i, el);
        let anacrusis = |el: &El| el.child("Anacrusis").is_some();
        master.is_anacrusis = i == 0 && (anacrusis(el) || master_track.is_some_and(anacrusis));
        master_bars.push(master);

        let mut ids = int_list(text(el, "Bars").as_deref()).into_iter();
        for ((track, meta), sung) in tracks.iter_mut().zip(&metas).zip(&mut sung) {
            // The bars of a two-staff (piano) track follow each other: they become the voices of one bar.
            // ponytail: voices past the fourth are left out and counted.
            let mut voices = Vec::new();
            let staves: Vec<_> = (0..meta.staff_count).map(|_| ids.next()).collect();
            // In our own files one of the two has the voices as they were.
            let own = staves.iter().find(|id| reader.has_own_voices(**id));
            for (staff, id) in own.map_or(&staves[..], std::slice::from_ref).iter().enumerate() {
                voices.extend(reader.bar(i, *id, meta, (staff == 0).then_some(&mut *sung))?);
            }
            reader.left_out += voices.drain(MAX_VOICES.min(voices.len())..).map(|voice| note_count(&voice.beats)).sum::<usize>();
            track.bars.push(Bar { master_bar_index: int(i), voices });
        }
    }
    for (track, sung) in tracks.iter_mut().zip(&sung) {
        let count = |track: &Track| track.bars.iter().flat_map(|bar| &bar.voices).map(|voice| note_count(&voice.beats)).sum::<usize>();
        let before = count(track);
        gpif_pitches::place(track);
        reader.left_out += before - count(track);
        track.lyrics = lyrics_on_beats(track, sung);
    }
    if let Some(track) = tracks.first_mut() {
        apply_automations(track, &master_automations(&automations, tempo), &reader.own_automation);
    }

    let info = root.child("Score");
    let info = |tag| info.and_then(|el| text(el, tag)).unwrap_or_default();
    let score = Score {
        title: info("Title"),
        subtitle: info("SubTitle"),
        artist: info("Artist"),
        album: info("Album"),
        words: info("Words"),
        music: info("Music"),
        copyright: info("Copyright"),
        tab_author: info("Tabber"),
        instructions: info("Instructions"),
        notices: info("Notices").lines().map(str::trim).filter(|line| !line.is_empty()).map(str::to_owned).collect(),
        tempo,
        tempo_name: String::new(),
        master_bars,
        tracks,
        midi_channels: metas.iter().map(|meta| midi_channel(meta.program)).collect(),
    };
    Ok((score, reader.left_out))
}

/// Notes and grace notes.
fn note_count(beats: &[Beat]) -> usize {
    beats.iter().flat_map(|beat| &beat.notes).map(|note| 1 + usize::from(note.effects.grace_note.is_some())).sum()
}

fn midi_channel(instrument: i32) -> MidiChannel {
    MidiChannel { instrument, volume: 100, balance: 64, chorus: 0, reverb: 0, phaser: 0, tremolo: 0 }
}

// ---------------------------------------------------------------- XML values

fn text(el: &El, child: &str) -> Option<String> {
    el.child(child).map(|el| el.text().trim().to_owned())
}

fn number<T: FromStr>(el: &El, child: &str) -> Option<T> {
    text(el, child)?.parse().ok()
}

fn attr<T: FromStr>(el: &El, name: &str) -> Option<T> {
    el.attr(name)?.parse().ok()
}

fn is_true(value: Option<&str>) -> bool {
    value.is_some_and(|v| v.eq_ignore_ascii_case("true"))
}

fn int_list(text: Option<&str>) -> Vec<i32> {
    text.unwrap_or_default().split_whitespace().filter_map(|t| t.parse().ok()).collect()
}

fn int(n: usize) -> i32 {
    i32::try_from(n).unwrap_or(i32::MAX)
}

/// Half rounds up, as in the Kotlin app.
fn round(value: &str) -> Option<i32> {
    value.parse::<f64>().ok().filter(|v| v.is_finite()).map(|v| (v + 0.5).floor() as i32)
}

/// `<Property name="…">` elements by name.
struct Properties<'a>(HashMap<&'a str, &'a El>);

impl<'a> Properties<'a> {
    fn new(parents: impl IntoIterator<Item = &'a El>) -> Self {
        let properties = parents.into_iter().filter_map(|el| el.child("Properties")).flat_map(|el| el.children("Property"));
        Self(properties.filter_map(|el| Some((el.attr("name")?, el))).collect())
    }

    fn get(&self, name: &str) -> Option<&'a El> {
        self.0.get(name).copied()
    }

    fn has(&self, name: &str) -> bool {
        self.0.contains_key(name)
    }

    fn text(&self, name: &str, child: &str) -> Option<String> {
        text(self.get(name)?, child)
    }

    fn int(&self, name: &str, child: &str) -> Option<i32> {
        number(self.get(name)?, child)
    }

    fn rounded(&self, name: &str) -> Option<i32> {
        round(&self.text(name, "Float")?)
    }
}

// ---------------------------------------------------------------- tempo and automations

fn initial_tempo(automations: &[&El]) -> i32 {
    let position = |el: &El| (number(el, "Bar").unwrap_or(i32::MAX), number(el, "Position").unwrap_or(f64::MAX));
    let tempos = automations.iter().filter(|el| text(el, "Type").as_deref() == Some("Tempo"));
    let first = tempos.min_by(|a, b| {
        let (a, b) = (position(a), position(b));
        a.0.cmp(&b.0).then(a.1.total_cmp(&b.1))
    });
    first.and_then(|el| text(el, "Value")).and_then(|value| tempo_value(&value)).unwrap_or(120)
}

/// `<beats per minute> <beat unit>`.
fn tempo_value(value: &str) -> Option<i32> {
    let mut parts = value.split_whitespace();
    let bpm: f64 = parts.next()?.parse().ok()?;
    let scale = match parts.next() {
        Some("1") => 0.5,
        Some("3") => 1.5,
        Some("4") => 2.0,
        Some("5") => 3.0,
        _ => 1.0,
    };
    (!bpm.is_nan()).then(|| (bpm * scale).round().clamp(20.0, 400.0) as i32)
}

fn master_automations(automations: &[&El], initial_tempo: i32) -> BTreeMap<Position, BeatAutomation> {
    let mut found: BTreeMap<Position, BeatAutomation> = BTreeMap::new();
    for el in automations {
        let Some(bar) = number::<i32>(el, "Bar").and_then(|n| usize::try_from(n).ok()) else { continue };
        let at = (bar, number::<f64>(el, "Position").unwrap_or(0.0) as usize);
        let value = text(el, "Value").unwrap_or_default();
        let level = || value.split_whitespace().next().and_then(round);
        let Some(kind) = text(el, "Type") else { continue };
        match kind.as_str() {
            "Tempo" => {
                if let Some(bpm) = tempo_value(&value).filter(|bpm| at != (0, 0) || *bpm != initial_tempo) {
                    found.entry(at).or_default().tempo_bpm = Some(bpm);
                }
            }
            "Volume" => {
                if let Some(volume) = level() {
                    found.entry(at).or_default().volume = Some(volume);
                }
            }
            "Pan" => {
                if let Some(balance) = level() {
                    found.entry(at).or_default().balance = Some(balance);
                }
            }
            _ => {}
        }
    }
    found
}

/// Puts the score's automations on the first voice of `track`, except where a beat of some track carries its own.
fn apply_automations(track: &mut Track, automations: &BTreeMap<Position, BeatAutomation>, own: &HashSet<Position>) {
    for (at, automation) in automations.iter().filter(|(at, _)| !own.contains(at)) {
        let voice = track.bars.get_mut(at.0).and_then(|bar| bar.voices.first_mut());
        if let Some(beat) = voice.and_then(|voice| voice.beats.get_mut(at.1)) {
            beat.automation.get_or_insert(*automation);
        }
    }
}

// ---------------------------------------------------------------- bars and tracks

fn master_bar(i: usize, el: &El) -> MasterBar {
    let time = text(el, "Time").unwrap_or_default();
    let time: Vec<&str> = time.split('/').collect();
    let (numerator, denominator) = match time[..] {
        [n, d] => (n.trim().parse().unwrap_or(4), d.trim().parse().unwrap_or(4)),
        _ => (4, 4),
    };
    let repeat = |name| el.child_attr("Repeat", name);
    let barline = text(el, "GcBarline").and_then(|name| match name.to_uppercase().as_str() {
        "NORMAL" => Some(BarlineStyle::Normal),
        "DOUBLE" => Some(BarlineStyle::Double),
        "FINAL" => Some(BarlineStyle::Final),
        "DASHED" => Some(BarlineStyle::Dashed),
        "INVISIBLE" => Some(BarlineStyle::Invisible),
        _ => None,
    });
    let title = el.child("Section").map(|section| {
        let parts = [text(section, "Letter"), text(section, "Text")];
        parts.into_iter().flatten().filter(|part| !part.is_empty()).collect::<Vec<_>>().join(" ")
    });
    MasterBar {
        index: int(i),
        time_signature: TimeSignature { numerator, denominator },
        key_signature: el.child("Key").and_then(|key| number(key, "AccidentalCount")).unwrap_or(0),
        is_repeat_start: is_true(repeat("start")),
        repeat_count: if is_true(repeat("end")) { repeat("count").and_then(|n| n.parse().ok()).unwrap_or(2) } else { 0 },
        alternate_ending_mask: int_list(text(el, "AlternateEndings").as_deref())
            .into_iter()
            .filter(|n| (1..=30).contains(n))
            .fold(0, |mask, n| mask | 1 << (n - 1)),
        is_double_bar: el.child("DoubleBar").is_some() || barline == Some(BarlineStyle::Double),
        marker: title.filter(|title| !title.is_empty()).map(|title| Marker { title, color_rgb: MARKER_COLOR }),
        triplet_feel: match text(el, "TripletFeel").as_deref() {
            Some("Triplet8th") => TripletFeel::Eighth,
            Some("Triplet16th") => TripletFeel::Sixteenth,
            _ => TripletFeel::None,
        },
        directions: el.child("Directions").map(directions).unwrap_or_default(),
        is_free_time: el.child("FreeTime").is_some(),
        is_anacrusis: false,
        barline: barline.unwrap_or_default(),
        width_scale: number(el, "GcBarWidth").filter(|w: &f32| w.is_finite()).map_or(1.0, |w| w.clamp(0.5, 3.0)),
    }
}

/// Targets first, then jumps, as the Kotlin app reads them.
fn directions(el: &El) -> Vec<BarDirection> {
    let direction = |el: &El| match (el.name.as_str(), el.text().trim().to_ascii_lowercase().as_str()) {
        ("Target", "segno") => Some(BarDirection::Segno),
        ("Target", "coda") => Some(BarDirection::Coda),
        ("Target", "fine") => Some(BarDirection::Fine),
        ("Jump", "dacoda" | "dadoppiacoda" | "tocoda") => Some(BarDirection::ToCoda),
        ("Jump", "dacapo") => Some(BarDirection::Dc),
        ("Jump", "dacapoalfine") => Some(BarDirection::DcAlFine),
        ("Jump", "dacapoalcoda") => Some(BarDirection::DcAlCoda),
        ("Jump", "dalsegno" | "dasegno") => Some(BarDirection::Ds),
        ("Jump", "dalsegnoalcoda" | "dasegnoalcoda") => Some(BarDirection::DsAlCoda),
        ("Jump", "dalsegnoalfine" | "dasegnoalfine") => Some(BarDirection::DsAlFine),
        _ => None,
    };
    let mut out: Vec<BarDirection> = Vec::new();
    for d in el.elements().filter(|e| e.name == "Target").chain(el.elements().filter(|e| e.name == "Jump")).filter_map(direction) {
        if !out.contains(&d) {
            out.push(d);
        }
    }
    out
}

struct TrackMeta {
    /// Without its bars.
    track: Track,
    staff_count: usize,
    program: i32,
    /// Chord id → name.
    chords: HashMap<String, String>,
    /// A piano in the form of version 6, which does not tell how many bars it has.
    is_piano: bool,
}

/// Pianos have two staves if the master bars have a bar more for each of them. Older GuitarCraft files have one.
fn with_two_staves(mut tracks: Vec<TrackMeta>, bar_count: usize) -> Vec<TrackMeta> {
    let pianos = tracks.iter().filter(|meta| meta.is_piano).count();
    if bar_count == tracks.iter().map(|meta| meta.staff_count).sum::<usize>() + pianos {
        for meta in tracks.iter_mut().filter(|meta| meta.is_piano) {
            meta.staff_count = 2;
            meta.track.grand_staff = true;
        }
    }
    tracks
}

fn track_meta((i, el): (usize, &El)) -> TrackMeta {
    let midi = el.child("GeneralMidi");
    // Files count channels from 0, the model from 1. Old GuitarCraft files count from 1; they are told by
    // their instrument set, which has no line count.
    let instrument_set = el.child("InstrumentSet");
    let first_channel = i32::from(instrument_set.is_none_or(|set| set.child("LineCount").is_some()));
    let channel = |name| [midi, el.child("MidiConnection")].into_iter().flatten().find_map(|el| number::<i32>(el, name));
    let file_channel = channel("PrimaryChannel").unwrap_or(int(i));
    let instrument = el.child_attr("Instrument", "ref").unwrap_or_default().to_ascii_lowercase();
    let set = instrument_set.and_then(|set| text(set, "Type")).unwrap_or_default().to_ascii_lowercase();
    let is_percussion = instrument == "drmkt"
        || instrument.contains("drum")
        || instrument.contains("perc")
        || matches!(set.as_str(), "drumkit" | "percussion")
        // The channel counts only when nothing names the instrument: melodic tracks may use any of them.
        || file_channel == 9 && instrument.is_empty() && set.is_empty();

    // Properties are under the track (version 6) or under its staves (version 7 on).
    let staves: Vec<&El> = el.child("Staves").into_iter().flat_map(|el| el.children("Staff")).collect();
    let staff_count = staves.len().max(1);
    let properties = Properties::new([el].into_iter().chain(staves.first().copied()));
    // Our drum tracks have their strings in GcTuning: Guitar Pro 8 crashes on a drum track with a tuning.
    let mut strings = int_list(properties.text("Tuning", "Pitches").or_else(|| text(el, "GcTuning")).as_deref());
    strings.reverse();

    let mut chords = HashMap::new();
    for name in ["DiagramWorkingSet", "ChordWorkingSet", "DiagramCollection", "ChordCollection"] {
        let items = properties.get(name).and_then(|el| el.child("Items"));
        for item in items.into_iter().flat_map(|el| el.children("Item")) {
            let name = item.attr("name").map(str::to_owned).or_else(|| text(item, "Name")).unwrap_or_default();
            if let Some(id) = item.attr("id").filter(|_| !name.is_empty()) {
                chords.insert(id.to_owned(), name);
            }
        }
    }

    let track = Track {
        index: int(i),
        name: text(el, "Name").unwrap_or_default(),
        is_percussion,
        strings,
        capo: properties.int("CapoFret", "Fret").unwrap_or(0),
        fret_count: properties.int("FretCount", "Number").unwrap_or(24),
        channel: file_channel.saturating_add(first_channel),
        effect_channel: channel("SecondaryChannel").map_or(2, |n| n.saturating_add(first_channel)),
        color_rgb: match int_list(text(el, "Color").as_deref())[..] {
            [r, g, b, ..] => (r & 0xFF) << 16 | (g & 0xFF) << 8 | b & 0xFF,
            _ => 0,
        },
        lyrics: el.child("Lyrics").into_iter().flat_map(|el| el.children("Line")).map(track_lyrics).collect(),
        fx: el.child("GcTrackFx").map(track_fx).unwrap_or_default(),
        grand_staff: el.child("GcGrandStaff").is_some() || staff_count == 2 && !is_percussion,
        ..Track::default()
    };
    let is_piano = staves.is_empty() && !is_percussion && (track.grand_staff || instrument.ends_with("-gs"));
    TrackMeta { track, staff_count, is_piano, program: midi.and_then(|el| number(el, "Program")).unwrap_or(25), chords }
}

fn track_lyrics(el: &El) -> LyricLine {
    // White space before the first syllable skips beats.
    let text = el.child("Text").map(|el| el.text().trim_end().to_owned()).unwrap_or_default();
    LyricLine { start_bar: number(el, "Offset").unwrap_or(0).max(0), text }
}

/// The lyrics lines of the track, where the beats hold other syllables than the text gives them, made from the beats.
fn lyrics_on_beats(track: &Track, sung: &Sung) -> Vec<LyricLine> {
    let count = sung.values().map(Vec::len).max().unwrap_or(0).max(track.lyrics.len());
    let empty = LyricLine { start_bar: 0, text: String::new() };
    let lines = (0..count).map(|i| {
        let line = track.lyrics.get(i).unwrap_or(&empty);
        let sung: Vec<_> = sung.iter().filter_map(|(at, lines)| Some((*at, lines.get(i)?.as_str()))).filter(|(_, s)| !s.is_empty()).collect();
        if sung.is_empty() || sung == lyric_syllables_by_beat(track, line) { line.clone() } else { lyric_line(track, &sung) }
    });
    lines.filter(|line| !line.text.trim().is_empty()).collect()
}

fn track_fx(el: &El) -> TrackFx {
    let value = |name| attr(el, name).filter(|v: &f32| v.is_finite()).unwrap_or(0.0);
    TrackFx { low_db: value("low"), mid_db: value("mid"), high_db: value("high"), drive: value("drive"), reverb: value("reverb") }
}

// ---------------------------------------------------------------- beats and notes

/// The elements of one list by id, each with what it costs to refer to it.
struct Index<'a>(HashMap<i32, (&'a El, usize)>);

impl<'a> Index<'a> {
    fn new(root: &'a El, list: &str, item: &'static str) -> Self {
        let items = root.child(list).into_iter().flat_map(|el| el.children(item));
        Self(items.filter_map(|el| Some((attr(el, "id")?, (el, cost(el))))).collect())
    }
}

fn cost(el: &El) -> usize {
    let own = |el: &El| {
        let attrs: usize = el.attrs.iter().map(|(name, value)| name.len() + value.len()).sum();
        let content: usize = el.children.iter().map(|node| if let Node::Text(text) = node { text.len() } else { 0 }).sum();
        el.name.len() + attrs + content
    };
    // The fixed part is for what the element becomes in memory.
    128 + own(el) + el.descendants().map(own).sum::<usize>()
}

struct Reader<'a> {
    bars: Index<'a>,
    voices: Index<'a>,
    beats: Index<'a>,
    notes: Index<'a>,
    rhythms: Index<'a>,
    /// Beats, of any track, with their own automation.
    own_automation: HashSet<Position>,
    /// Notes of the file that the score does not hold.
    left_out: usize,
    budget: usize,
}

impl<'a> Reader<'a> {
    fn charge(&mut self, cost: usize) -> Result<()> {
        self.budget = self.budget.checked_sub(cost).ok_or(Error::TooLarge)?;
        Ok(())
    }

    /// An element that is referred to. A few of them that refer to each other many times can stand for billions of notes.
    fn look_up(&mut self, list: impl Fn(&Self) -> &Index<'a>, id: i32) -> Result<Option<&'a El>> {
        let Some((el, cost)) = list(self).0.get(&id).copied() else { return Ok(None) };
        self.charge(cost)?;
        Ok(Some(el))
    }

    fn has_own_voices(&self, bar: Option<i32>) -> bool {
        bar.and_then(|id| self.bars.0.get(&id)).is_some_and(|(el, _)| el.child("GcVoices").is_some())
    }

    /// Puts the syllables of the first voice in `sung`.
    fn bar(&mut self, bar: usize, id: Option<i32>, meta: &TrackMeta, mut sung: Option<&mut Sung>) -> Result<Vec<Voice>> {
        self.charge(64)?;
        let Some(el) = id.map(|id| self.look_up(|r| &r.bars, id)).transpose()?.flatten() else { return Ok(Vec::new()) };
        let mut voices = Vec::new();
        for id in int_list(text(el, "GcVoices").or_else(|| text(el, "Voices")).as_deref()).into_iter().filter(|id| *id >= 0) {
            self.charge(64)?;
            let mut beats = Vec::new();
            let mut sung = sung.take();
            if let Some(el) = self.look_up(|r| &r.voices, id)? {
                let mut graces = Vec::new();
                for id in int_list(text(el, "Beats").as_deref()) {
                    let Some(el) = self.look_up(|r| &r.beats, id)? else { continue };
                    let mut beat = self.beat((bar, beats.len()), el, meta)?;
                    if let Some(kind) = text(el, "GraceNotes") {
                        // The model has one grace note a note: one that another follows is left out.
                        self.left_out += graces.len();
                        graces = grace_beat(&beat, kind.eq_ignore_ascii_case("OnBeat"));
                    } else {
                        if let (Some(sung), Some(lyrics)) = (&mut sung, el.child("Lyrics")) {
                            sung.insert((bar, beats.len()), lyrics.children("Line").map(|el| el.text().trim().to_owned()).collect());
                        }
                        self.left_out += add_grace_notes(&mut beat, std::mem::take(&mut graces));
                        beats.push(beat);
                    }
                }
                self.left_out += graces.len();
            }
            voices.push(Voice { beats });
        }
        Ok(voices)
    }

    fn beat(&mut self, at: Position, el: &'a El, meta: &TrackMeta) -> Result<Beat> {
        let rhythm = match el.child("Rhythm").and_then(|el| attr(el, "ref")) {
            Some(id) => self.look_up(|r| &r.rhythms, id)?,
            None => None,
        };
        let dots = rhythm.and_then(|el| el.child("AugmentationDot")).map_or(0, |el| attr(el, "count").unwrap_or(1));
        let tuplet = rhythm.and_then(|el| el.child("PrimaryTuplet"));
        let tuplet = tuplet.and_then(|el| Some(Tuplet { enters: attr(el, "num")?, times: attr(el, "den")? }));

        let dynamic = dynamic_value(text(el, "Dynamic").as_deref());
        let tremolo_picking = text(el, "Tremolo").and_then(|t| tremolo_duration(&t));
        let mut notes = Vec::new();
        for id in int_list(text(el, "GcNotes").or_else(|| text(el, "Notes")).as_deref()) {
            if let Some(el) = self.look_up(|r| &r.notes, id)? {
                notes.push(note(el, meta.track.strings.len(), dynamic, tremolo_picking));
            }
        }

        let chord_name = text(el, "Chord").filter(|chord| !chord.is_empty()).map(|chord| meta.chords.get(&chord).cloned().unwrap_or(chord));
        self.charge(chord_name.as_ref().map_or(0, String::len))?;
        let properties = Properties::new([el]);
        let automation = properties.get("BeatAutomation").map(|el| {
            self.own_automation.insert(at);
            BeatAutomation { tempo_bpm: number(el, "Tempo"), volume: number(el, "Volume"), balance: number(el, "Balance") }
        });
        Ok(Beat {
            duration: rhythm.map_or(Duration::Quarter, |el| note_value(text(el, "NoteValue").as_deref())),
            is_dotted: dots == 1,
            is_double_dotted: dots >= 2,
            tuplet: tuplet.filter(|t| t.enters > 0 && t.times > 0),
            is_rest: notes.is_empty(),
            is_empty: false,
            text: text(el, "FreeText").filter(|t| !t.is_empty()),
            chord_name,
            dynamic,
            notes,
            effects: beat_effects(el, &properties),
            automation: automation.filter(|a| *a != BeatAutomation::default()),
        })
    }
}

/// Grace notes are a beat of their own here. The model has one a note: the last before it.
fn grace_beat(beat: &Beat, on_beat: bool) -> Vec<(i32, GraceNote)> {
    let grace = |note: &Note| GraceNote {
        fret: note.fret,
        duration: beat.duration,
        on_beat,
        is_hopo: note.effects.hammer_on_pull_off,
        ..GraceNote::default()
    };
    beat.notes.iter().map(|note| (note.string, grace(note))).collect()
}

/// Puts each grace note (by string) on the note of its string, else on the first note. Our own `GraceNote` properties win.
/// Returns how many grace notes found no note of their own.
fn add_grace_notes(beat: &mut Beat, graces: Vec<(i32, GraceNote)>) -> usize {
    if beat.notes.iter().any(|note| note.effects.grace_note.is_some()) {
        return 0;
    }
    let mut left_out = 0;
    for (string, grace) in graces {
        let at = beat.notes.iter().position(|note| note.string == string).unwrap_or(0);
        if beat.notes.get_mut(at).is_none_or(|note| note.effects.grace_note.replace(grace).is_some()) {
            left_out += 1;
        }
    }
    left_out
}

fn beat_effects(el: &El, properties: &Properties<'_>) -> BeatEffects {
    let brush = properties.get("Brush").and_then(|el| text(el, "Direction").or_else(|| Some(el.elements().next()?.text().trim().to_owned())));
    let pick = properties.text("PickStroke", "Direction");
    let lower = |text: Option<String>| text.unwrap_or_default().to_ascii_lowercase();
    BeatEffects {
        vibrato: el.child("Vibrato").is_some(),
        fade_in: lower(text(el, "Fadding")) == "fadein",
        slap: properties.has("Slapped"),
        pop: properties.has("Popped"),
        tapping: properties.has("Tapped"),
        brush_direction: match lower(brush).as_str() {
            "down" => BrushDirection::Down,
            "up" => BrushDirection::Up,
            _ => BrushDirection::None,
        },
        arpeggio: properties.has("Arpeggio"),
        tremolo_bar: tremolo_bar(el, properties),
        has_rasgueado: properties.has("Rasgueado"),
        pick_stroke: match lower(pick).as_str() {
            "down" => PickStroke::Down,
            "up" => PickStroke::Up,
            _ => PickStroke::None,
        },
    }
}

fn tremolo_bar(el: &El, properties: &Properties<'_>) -> Vec<BendPoint> {
    let points = own_points(properties, "WhammyBarPoints");
    if !points.is_empty() {
        return points;
    }
    if let Some(whammy) = el.child("Whammy") {
        return curve(|name| {
            let (first, rest) = name.split_at(1);
            round(whammy.attr(&(first.to_ascii_lowercase() + rest))?)
        });
    }
    if ["WhammyBar", "WhammyBarOriginValue", "WhammyBarDestinationValue"].iter().any(|name| properties.has(name)) {
        return curve(|name| properties.rounded(&format!("WhammyBar{name}")));
    }
    Vec::new()
}

/// Our own properties with every point: `position,value,vibrato;…`.
fn own_points(properties: &Properties<'_>, name: &str) -> Vec<BendPoint> {
    properties.text(name, "Points").unwrap_or_default().split(';').filter_map(own_point).collect()
}

fn own_point(token: &str) -> Option<BendPoint> {
    let mut parts = token.trim().split(',');
    Some(BendPoint { position: parts.next()?.parse().ok()?, value: parts.next()?.parse().ok()?, vibrato: parts.next() == Some("1") })
}

/// Origin, up to two middle points with the same value, and destination.
fn curve(get: impl Fn(&str) -> Option<i32>) -> Vec<BendPoint> {
    let point = |position, value| BendPoint { position, value, vibrato: false };
    let mut points = vec![point(get("OriginOffset").unwrap_or(0), get("OriginValue").unwrap_or(0))];
    if let Some(value) = get("MiddleValue") {
        let first = get("MiddleOffset1");
        let second = get("MiddleOffset2").filter(|second| Some(*second) != first);
        points.extend(first.into_iter().chain(second).map(|position| point(position, value)));
    }
    points.push(point(get("DestinationOffset").unwrap_or(100), get("DestinationValue").unwrap_or(0)));
    points
}

/// Offsets go from 0 to 100, unlike the 0 to 60 of GP3 to GP5, and the bend stays at its last value.
fn bend(properties: &Properties<'_>) -> Vec<BendPoint> {
    if !properties.has("Bended") {
        return Vec::new();
    }
    let own = own_points(properties, "GcBendPoints");
    if !own.is_empty() {
        return own;
    }
    let mut points = curve(|name| properties.rounded(&format!("Bend{name}")));
    // Older GuitarCraft files have the points as the model has them. They are told by an origin offset written "0.0".
    if properties.text("BendOriginOffset", "Float").is_some_and(|offset| offset.ends_with(".0")) {
        return points;
    }
    if !properties.has("BendOriginValue") && !properties.has("BendDestinationValue") {
        return Vec::new();
    }
    let Some(end) = points.pop() else { return points };
    // A middle at or past the end is a default that is not part of the curve.
    let mut first = true;
    points.retain(|point| std::mem::take(&mut first) || point.position < end.position);
    points.push(end);
    // Without a point past 60 the positions would count as 0 to 60.
    if points.iter().all(|point| point.position <= 60) {
        points.push(BendPoint { position: 100, vibrato: false, ..end });
    }
    points
}

/// Wind and keyboard notes have a pitch in place of a string and fret: the octave from MIDI key 0 and the step in it.
fn pitch_only(properties: &Properties<'_>) -> Option<i32> {
    if ["String", "Fret", "Element"].iter().any(|name| properties.has(name)) {
        return None;
    }
    let octave = properties.int("Octave", "Number")?.clamp(0, 10);
    Some((octave * 12 + properties.int("Tone", "Step")?.clamp(0, 11)).min(127))
}

fn note(el: &El, string_count: usize, dynamic: i32, beat_tremolo: Option<Duration>) -> Note {
    let properties = Properties::new([el]);
    // Counted from the lowest string here, from the highest in the model.
    let from_lowest = properties.int("String", "String").unwrap_or(0);
    let strings = int(string_count);
    let string = if strings > 0 { strings.saturating_sub(from_lowest).clamp(1, strings) } else { from_lowest.saturating_add(1) };
    // The string and the drum key or fret of our own files.
    let own = el.child("GcDrum").or_else(|| el.child("GcFret"));
    let drum_key = || Some(gpif_drums::key_of(properties.int("Element", "Element")?, properties.int("Variation", "Variation").unwrap_or(0)));
    let pitch = pitch_only(&properties).filter(|_| own.is_none());
    let string = if pitch.is_some() { gpif_pitches::PITCH_ONLY } else { string };
    Note {
        string: own.and_then(|el| attr(el, "string")).map_or(string, |n: i32| n.clamp(1, if strings > 0 { strings } else { i32::MAX })),
        fret: own
            .and_then(|el| attr(el, "key").or_else(|| attr(el, "fret")))
            .or_else(|| properties.int("Fret", "Fret"))
            .or_else(drum_key)
            .or(pitch)
            .unwrap_or(0),
        is_tied: is_true(el.child_attr("Tie", "destination")),
        is_dead: properties.has("Muted"),
        is_ghost: el.child("AntiAccent").is_some(),
        dynamic,
        effects: note_effects(el, &properties, beat_tremolo),
        forced_accidental: match text(el, "Accidental").unwrap_or_default().to_ascii_lowercase().as_str() {
            "sharp" | "#" => ForcedAccidental::Sharp,
            "flat" | "b" => ForcedAccidental::Flat,
            "natural" | "n" => ForcedAccidental::Natural,
            _ => ForcedAccidental::None,
        },
    }
}

fn note_effects(el: &El, properties: &Properties<'_>, beat_tremolo: Option<Duration>) -> NoteEffects {
    let accent = number::<i32>(el, "Accent").unwrap_or(0);
    let slides = properties.int("Slide", "Flags").unwrap_or(0);
    let slide_types = [SlideType::Shift, SlideType::Legato, SlideType::OutDown, SlideType::OutUp, SlideType::InBelow, SlideType::InAbove];
    let tremolo = properties.text("TremoloPicking", "NoteValue").map(|t| note_value(Some(&t)));
    NoteEffects {
        bend_points: bend(properties),
        slide_types: slide_types.into_iter().enumerate().filter(|(bit, _)| slides >> bit & 1 != 0).map(|(_, slide)| slide).collect(),
        harmonic: match properties.text("HarmonicType", "HType").as_deref() {
            Some("Natural") => Some(HarmonicType::Natural),
            Some("Artificial") => Some(HarmonicType::Artificial),
            Some("Tap") => Some(HarmonicType::Tapped),
            Some("Pinch") => Some(HarmonicType::Pinch),
            Some("Semi") => Some(HarmonicType::Semi),
            _ => None,
        },
        vibrato: el.child("Vibrato").is_some(),
        palm_mute: properties.has("PalmMuted"),
        let_ring: el.child("LetRing").is_some(),
        hammer_on_pull_off: properties.has("HopoOrigin"),
        staccato: accent & 0x01 != 0,
        accent: accent & 0x08 != 0,
        heavy_accent: accent & 0x04 != 0,
        trill_fret: properties.int("Trill", "Fret"),
        tremolo_picking: tremolo.or(beat_tremolo),
        grace_note: properties.get("GraceNote").map(grace_note),
        left_finger: match text(el, "LeftFingering").unwrap_or_default().to_ascii_lowercase().as_str() {
            "p" | "t" | "thumb" => Some(LeftHandFinger::Thumb),
            "i" | "1" | "index" => Some(LeftHandFinger::Index),
            "m" | "2" | "middle" => Some(LeftHandFinger::Middle),
            "a" | "3" | "ring" => Some(LeftHandFinger::Ring),
            "c" | "4" | "pinky" => Some(LeftHandFinger::Pinky),
            _ => None,
        },
        right_finger: match text(el, "RightFingering").unwrap_or_default().to_ascii_lowercase().as_str() {
            "p" | "thumb" => Some(RightHandFinger::P),
            "i" | "index" => Some(RightHandFinger::I),
            "m" | "middle" => Some(RightHandFinger::M),
            "a" | "ring" => Some(RightHandFinger::A),
            "c" | "pinky" => Some(RightHandFinger::C),
            _ => None,
        },
    }
}

fn grace_note(el: &El) -> GraceNote {
    let duration = match text(el, "Duration") {
        Some(text) => text.parse().map_or_else(|_| note_value(Some(&text)), Duration::from_gp_value),
        None => Duration::Sixteenth,
    };
    let flag = |name| is_true(text(el, name).as_deref());
    GraceNote { fret: number(el, "Fret").unwrap_or(0), duration, on_beat: flag("OnBeat"), is_slide: flag("Slide"), is_hopo: flag("Hopo") }
}

fn tremolo_duration(text: &str) -> Option<Duration> {
    Some(match text {
        "1/1" | "Whole" => Duration::Whole,
        "1/2" | "Half" => Duration::Half,
        "1/4" | "Quarter" => Duration::Quarter,
        "1/8" | "Eighth" => Duration::Eighth,
        "1/16" | "16th" => Duration::Sixteenth,
        "1/32" | "32nd" => Duration::ThirtySecond,
        "1/64" | "64th" => Duration::SixtyFourth,
        _ => return None,
    })
}

fn note_value(text: Option<&str>) -> Duration {
    text.and_then(tremolo_duration).unwrap_or(Duration::Quarter)
}

fn dynamic_value(name: Option<&str>) -> i32 {
    match name {
        Some("PPP") => 15,
        Some("PP") => 31,
        Some("P") => 47,
        Some("MP") => 63,
        Some("MF") => 79,
        Some("FF") => 111,
        Some("FFF") => 127,
        _ => 95,
    }
}
